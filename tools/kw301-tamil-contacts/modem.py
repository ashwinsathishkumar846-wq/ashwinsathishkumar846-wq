"""USB discovery, transports and a deliberately restricted AT phonebook client."""
import json
import re
import subprocess
import time

VID, PID = 0x2ECC, 0x3010
AT_INTERFACES = (2, 8)  # MI_04 is diagnostics and is never opened


class PhoneError(Exception):
    pass


# ---------------------------------------------------------------- discovery

def windows_functions():
    """PnP view of the phone: driver service, problem code and COM port."""
    script = (
        "[Console]::OutputEncoding=[Text.Encoding]::UTF8;"
        "$r=@(Get-PnpDevice -PresentOnly | Where-Object "
        f"{{$_.InstanceId -like '*VID_{VID:04X}&PID_{PID:04X}*'}} | ForEach-Object {{"
        "$p=@{}; Get-PnpDeviceProperty -InstanceId $_.InstanceId -KeyName "
        "DEVPKEY_Device_Service,DEVPKEY_Device_ProblemCode,DEVPKEY_Device_CompatibleIds "
        "-ErrorAction SilentlyContinue | ForEach-Object {$p[$_.KeyName]=$_.Data};"
        "[pscustomobject]@{id=$_.InstanceId;name=$_.FriendlyName;status=\"$($_.Status)\";"
        "cls=$_.Class;service=$p['DEVPKEY_Device_Service'];"
        "problem=$p['DEVPKEY_Device_ProblemCode'];"
        "compatible=@($p['DEVPKEY_Device_CompatibleIds'])}});"
        "ConvertTo-Json -InputObject $r -Depth 4 -Compress")
    run = subprocess.run(["powershell", "-NoProfile", "-Command", script],
                         capture_output=True, timeout=90)
    if run.returncode:
        raise PhoneError("Windows device query failed: "
                         + run.stderr.decode("utf-8", "replace").strip())
    return parse_functions(run.stdout.decode("utf-8", "replace"))


def parse_functions(text):
    result = []
    for d in json.loads(text.strip() or "[]"):
        mi = re.search(r"&MI_([0-9A-F]{2})", d["id"], re.I)
        com = re.search(r"\((COM\d+)\)", d.get("name") or "")
        result.append({
            "interface": int(mi.group(1), 16) if mi else None,
            "name": d.get("name"), "class": d.get("cls"), "status": d.get("status"),
            "driver": d.get("service"), "problem_code": d.get("problem"),
            "compatible_ids": d.get("compatible"), "com_port": com.group(1) if com else None})
    return result


def find_usb():
    import libusb_package
    import usb.core
    return usb.core.find(idVendor=VID, idProduct=PID,
                         backend=libusb_package.get_libusb1_backend())


def describe_usb(dev):
    """Descriptors only. libusb can normally read these with no driver bound."""
    kinds = {0: "control", 1: "isochronous", 2: "bulk", 3: "interrupt"}
    return [{"interface": i.bInterfaceNumber, "alt": i.bAlternateSetting,
             "class": f"{i.bInterfaceClass:02X}/{i.bInterfaceSubClass:02X}/{i.bInterfaceProtocol:02X}",
             "endpoints": [{"address": f"0x{e.bEndpointAddress:02X}",
                            "direction": "IN" if e.bEndpointAddress & 0x80 else "OUT",
                            "type": kinds[e.bmAttributes & 3],
                            "max_packet": e.wMaxPacketSize} for e in i]}
            for cfg in dev for i in cfg]


def bulk_pair(interfaces, number):
    """Find the bulk IN/OUT pair of an AT function.

    A CDC function keeps them on the next interface (class 0A), so look there too.
    """
    for i in interfaces:
        n = i["interface"]
        if n != number and not (n == number + 1 and i["class"].startswith("0A/")):
            continue
        bulk = {e["direction"]: int(e["address"], 16)
                for e in i["endpoints"] if e["type"] == "bulk"}
        if len(bulk) == 2:
            return n, i["alt"], bulk["IN"], bulk["OUT"]
    return None


# --------------------------------------------------------------- transports

class SerialTransport:
    def __init__(self, port):
        import serial
        try:
            self.port = serial.Serial(port, 115200, timeout=0.1, write_timeout=3)
        except serial.SerialException as exc:
            raise PhoneError(f"cannot open {port}: {exc}") from exc

    def write(self, data):
        self.port.write(data)

    def read(self):
        return self.port.read(4096)

    def close(self):
        self.port.close()


class UsbTransport:
    def __init__(self, number):
        import usb.core
        import usb.util
        self.usb = usb
        self.dev = find_usb()
        if self.dev is None:
            raise PhoneError("phone not visible to libusb")
        found = bulk_pair(describe_usb(self.dev), number)
        if not found:
            raise PhoneError(f"MI_{number:02X} has no bulk IN/OUT endpoint pair")
        self.iface, alt, self.ep_in, self.ep_out = found
        try:
            usb.util.claim_interface(self.dev, self.iface)
            if alt:
                self.dev.set_interface_altsetting(self.iface, alt)
        except (usb.core.USBError, NotImplementedError) as exc:
            usb.util.dispose_resources(self.dev)
            raise PhoneError(f"cannot claim MI_{number:02X} (WinUSB not bound?): {exc}") from exc
        try:  # standard CDC "terminal ready"; harmless if unsupported
            self.dev.ctrl_transfer(0x21, 0x22, 3, number, None, 500)
        except usb.core.USBError:
            pass

    def write(self, data):
        self.dev.write(self.ep_out, data, 3000)

    def read(self):
        try:
            return bytes(self.dev.read(self.ep_in, 4096, 100))
        except self.usb.core.USBTimeoutError:
            return b""

    def close(self):
        self.usb.util.dispose_resources(self.dev)


def open_transport(function):
    """Open one AT function using whichever driver Windows has bound to it."""
    if function["interface"] not in AT_INTERFACES:
        raise PhoneError("refusing to open a non-AT interface")
    if function["com_port"]:
        return SerialTransport(function["com_port"])
    if (function["driver"] or "").lower() == "winusb":
        return UsbTransport(function["interface"])
    raise PhoneError(f"no usable driver (driver={function['driver']}, "
                     f"problem code={function['problem_code']})")


# ---------------------------------------------------------------- AT client

READ_ONLY = re.compile(
    r'AT|ATI|AT\+CMEE=1|AT\+CSCS(=\?|\?|="[\w-]+")|AT\+CPBS(=\?|\?|="\w\w")'
    r'|AT\+CPBR(=\?|=\d+(,\d+)?)|AT\+CPBW=\?')
# Index, number, type and text are all mandatory: AT+CPBW=<n> alone would delete.
UPDATE = re.compile(r'AT\+CPBW=\d+,"[0-9A-Fa-f+*#pPwW,]*",\d+,"(?:[0-9A-F]{4})+"')
UCS2_NUMBER = re.compile(r"(?:00(?:2[0-9A-F]|3[0-9]|[57]0|[57]7))+", re.I)


def split_fields(text):
    """Split AT parameters into (value, was_quoted) pairs."""
    return [(m.group(1), True) if m.group(1) is not None else (m.group(2).strip(), False)
            for m in re.finditer(r'(?:^|,)\s*(?:"([^"]*)"|([^,]*))', text)]


def encode(text):
    return text.encode("utf-16-be").hex().upper()


def decode(text):
    try:
        return bytes.fromhex(text).decode("utf-16-be").rstrip("\uffff\0")
    except ValueError as exc:
        raise PhoneError("phone returned a name that is not valid UCS2") from exc


class Modem:
    def __init__(self, transport, timeout=5):
        self.t, self.timeout, self.allow_writes = transport, timeout, False
        self.ucs2_numbers = False
        self.original = {}

    def command(self, cmd):
        """Send one allow-listed command; return (ok, lines, final_line)."""
        if not READ_ONLY.fullmatch(cmd) and not (self.allow_writes and UPDATE.fullmatch(cmd)):
            raise PhoneError("blocked a command that is not on the allow-list")
        while self.t.read():  # drop stale/unsolicited data
            pass
        self.t.write(cmd.encode("ascii") + b"\r")
        buf, end = b"", time.monotonic() + self.timeout
        while time.monotonic() < end:
            buf += self.t.read()
            # only consider complete lines
            lines = [x.strip() for x in
                     buf[:buf.rfind(b"\n") + 1].decode("latin-1").splitlines()]
            lines = [x for x in lines if x and x != cmd]
            for n, line in enumerate(lines):
                if line == "OK":
                    return True, lines[:n], line
                if line == "ERROR" or line.startswith("+CME ERROR"):
                    return False, lines[:n], line
        raise PhoneError(f"no reply to {cmd.split('=')[0]} within {self.timeout}s")

    def query(self, cmd, prefix):
        ok, lines, final = self.command(cmd)
        hits = [x[len(prefix):].strip() for x in lines if x.startswith(prefix)]
        if not ok or not hits:
            raise PhoneError(f"{cmd} not supported ({final})")
        return hits[0]

    def storages(self):
        return re.findall(r'"(\w\w)"', self.query("AT+CPBS=?", "+CPBS:"))

    def storage_status(self):
        """Return (storage, used, total); counts are None if not reported."""
        f = [v for v, _ in split_fields(self.query("AT+CPBS?", "+CPBS:"))]
        nums = [int(x) for x in f[1:3] if x.isdigit()]
        name = decode(f[0]) if len(f[0]) == 8 else f[0]
        return (name, *(nums if len(nums) == 2 else (None, None)))

    def select_storage(self, storage):
        if not self.command(f'AT+CPBS="{storage}"')[0]:
            raise PhoneError(f"phone refused storage {storage}")
        if self.storage_status()[0] != storage:
            raise PhoneError(f"phone did not switch to storage {storage}")

    def limits(self):
        """Return (first, last, max_number_length, max_name_length)."""
        text = self.query("AT+CPBR=?", "+CPBR:")
        m = re.match(r"\((\d+)(?:-(\d+))?\)(?:,(\d+))?(?:,(\d+))?", text.replace(" ", ""))
        if not m:
            raise PhoneError(f"unrecognised AT+CPBR=? reply: {text}")
        first, last, number, name = (int(x) if x else None for x in m.groups())
        return first, last or first, number, name

    def start(self, storage):
        """Select storage and UCS2, remembering the session settings."""
        self.command("AT+CMEE=1")
        self.original["charset"] = split_fields(self.query("AT+CSCS?", "+CSCS:"))[0][0]
        self.original["storage"] = self.storage_status()[0]
        if storage not in self.storages():
            raise PhoneError(f"storage {storage} is not offered; internal contacts "
                             "are not reachable through this AT port")
        self.select_storage(storage)
        if not self.command('AT+CSCS="UCS2"')[0]:
            raise PhoneError("UCS2 is not supported, so Tamil names cannot be used")

    def close(self):
        self.allow_writes = False
        try:
            if self.original:
                self.command(f'AT+CSCS="{self.original["charset"]}"')
                if "storage" in self.original:
                    self.command(f'AT+CPBS="{self.original["storage"]}"')
        except Exception:
            pass  # session settings only; the phone resets them on reconnect
        finally:
            self.t.close()

    def _parse(self, lines):
        out = {}
        for line in lines:
            if not line.startswith("+CPBR:"):
                continue
            f = split_fields(line[6:])
            if len(f) < 4 or not f[0][0].isdigit():
                raise PhoneError("unrecognised phonebook entry format")
            out[int(f[0][0])] = {
                "index": int(f[0][0]), "number": f[1][0], "type": int(f[2][0] or 129),
                "name": decode(f[3][0]), "extra": [v for v, quoted in f[4:] if quoted and v]}
        return out

    def _fix_numbers(self, entries):
        if self.ucs2_numbers:
            for e in entries.values():
                e["number"] = decode(e["number"])
        return entries

    def read_all(self):
        """Read every entry and check the total against the phone's own count."""
        first, last, _, _ = self.limits()
        entries = {}
        for lo in range(first, last + 1, 20):
            hi = min(lo + 19, last)
            ok, lines, _ = self.command(f"AT+CPBR={lo},{hi}")
            if ok:
                entries.update(self._parse(lines))
                continue
            for i in range(lo, hi + 1):  # some firmwares fail a range with gaps
                ok, lines, _ = self.command(f"AT+CPBR={i}")
                if ok:
                    entries.update(self._parse(lines))
        numbers = [e["number"] for e in entries.values() if e["number"]]
        self.ucs2_numbers = bool(numbers) and all(UCS2_NUMBER.fullmatch(n) for n in numbers)
        self._fix_numbers(entries)
        used = self.storage_status()[1]
        if used is None:
            raise PhoneError("phone does not report how many contacts it holds, "
                             "so a complete backup cannot be proven")
        if used != len(entries):
            raise PhoneError(f"phone reports {used} contacts but {len(entries)} were readable")
        return entries

    def read_one(self, index):
        ok, lines, _ = self.command(f"AT+CPBR={index}")
        return self._fix_numbers(self._parse(lines)).get(index) if ok else None

    def update(self, index, number, kind, name):
        if not name:
            raise PhoneError("refusing to write an empty name")
        num = encode(number) if self.ucs2_numbers else number
        ok, _, final = self.command(f'AT+CPBW={index},"{num}",{kind},"{encode(name)}"')
        if not ok:
            raise PhoneError(f"phone rejected the update of entry {index}: {final}")
