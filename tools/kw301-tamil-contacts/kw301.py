"""KW301 contact names -> Tamil. Commands: diagnose, backup, preview, apply, restore, vcf."""
import argparse
import csv
import json
import quopri
import re
import sys
from datetime import datetime
from pathlib import Path

import modem as m
from modem import Modem, PhoneError
from translit import to_tamil

DATA = Path(__file__).resolve().parent / "data"


def new_file(stem, ext):
    DATA.mkdir(exist_ok=True)
    return DATA / f"{stem}-{datetime.now():%Y%m%d-%H%M%S-%f}.{ext}"


def save_json(stem, obj):
    path = new_file(stem, "json")
    with open(path, "x", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, indent=2)
    return path


# ----------------------------------------------------------------- diagnose

def diagnose():
    """Read-only capability report. Contains no contact names or numbers."""
    functions = m.windows_functions()
    report = {"windows_functions": functions, "at": {}}
    if not functions:
        report["blocker"] = "Windows does not see 2ECC:3010 (cable, or USB mode on the phone)."
        return report
    try:
        dev = m.find_usb()
        report["usb_interfaces"] = (m.describe_usb(dev) if dev is not None
                                    else "not visible to libusb")
    except Exception as exc:
        report["usb_interfaces"] = f"descriptor read failed: {exc}"
    for fn in functions:
        if fn["interface"] in m.AT_INTERFACES:
            report["at"][f"MI_{fn['interface']:02X}"] = probe(fn)
    usable = [k for k, v in report["at"].items() if v.get("ME", {}).get("used")]
    if usable:
        report["result"] = f"Internal phonebook has entries via {', '.join(usable)}. Run backup."
    else:
        report["blocker"] = ("No AT interface exposed a non-empty ME (internal) phonebook; "
                             "see the 'at' section.")
    return report


def probe(fn):
    out = {}
    try:
        modem = Modem(m.open_transport(fn), timeout=3)
    except Exception as exc:
        return {"blocked": str(exc)}
    try:
        for cmd in ("AT", "ATI", "AT+CPBS=?", "AT+CPBS?", "AT+CPBR=?", "AT+CPBW=?",
                    "AT+CSCS=?", "AT+CSCS?"):
            _, lines, final = modem.command(cmd)
            # IMEI/IMSI-like digit runs are hidden so the report is safe to share
            out[cmd] = [re.sub(r"\d{14,}", "<hidden>", x) for x in lines] + [final]
        before = modem.storage_status()[0]
        for storage in modem.storages():
            if storage in ("ME", "SM"):
                try:
                    modem.select_storage(storage)
                    _, used, total = modem.storage_status()
                    out[storage] = {"used": used, "total": total}
                except PhoneError as exc:
                    out[storage] = {"error": str(exc)}
        modem.command(f'AT+CPBS="{before}"')
    except Exception as exc:
        out["stopped"] = str(exc)
    finally:
        modem.close()
    return out


def connect(storage):
    """Open the first AT interface that offers the requested storage with entries."""
    problems = []
    for fn in m.windows_functions():
        if fn["interface"] not in m.AT_INTERFACES:
            continue
        modem = None
        try:
            modem = Modem(m.open_transport(fn))
            modem.start(storage)
            if modem.storage_status()[1] == 0:
                raise PhoneError(f"storage {storage} is empty on this port")
            return modem
        except Exception as exc:
            problems.append(f"MI_{fn['interface']:02X}: {exc}")
            if modem:
                modem.close()
    raise PhoneError("no usable AT interface.\n  "
                     + "\n  ".join(problems or ["phone not detected by Windows"]))


# ------------------------------------------------------------ backup / plan

def make_backup(modem, storage):
    entries = modem.read_all()
    return {"storage": storage, "max_name": modem.limits()[3],
            "entries": [entries[i] for i in sorted(entries)]}


def make_plan(backup):
    rows = []
    for e in backup["entries"]:
        new, method = to_tamil(e["name"])
        action = "update"
        if new == e["name"]:
            action = "skip: nothing to convert"
        elif e["extra"]:
            action = "skip: has extra fields an update could lose"
        elif backup["max_name"] and len(new) > backup["max_name"]:
            action = f"skip: longer than {backup['max_name']} characters"
        rows.append({"index": e["index"], "number": e["number"], "old_name": e["name"],
                     "new_name": new, "method": method, "action": action})
    return rows


def write_plan(rows):
    path = new_file("plan", "csv")
    with open(path, "x", encoding="utf-8-sig", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0]))
        w.writeheader()
        w.writerows(rows)
    return path


def load_changes(plan_path, backup):
    """Take only index and new_name from the CSV; numbers come from the backup."""
    originals = {e["index"]: e for e in backup["entries"]}
    changes = {}
    with open(plan_path, encoding="utf-8-sig", newline="") as f:
        for row in csv.DictReader(f):
            if row["action"] != "update":
                continue
            i, new = int(row["index"]), row["new_name"].strip()
            if i not in originals or originals[i]["name"] != row["old_name"]:
                raise PhoneError(f"plan row {i} does not belong to this backup")
            if i in changes or not new:
                raise PhoneError(f"plan row {i} is duplicated or has an empty name")
            if originals[i]["extra"] or (backup["max_name"] and len(new) > backup["max_name"]):
                raise PhoneError(f"plan row {i} is not safe to update")
            changes[i] = new
    return changes


# ------------------------------------------------------------------- writes

def same(entry, original, name):
    return entry is not None and entry["name"] == name and all(
        entry[k] == original[k] for k in ("number", "type", "extra"))


def check_all(live, originals, names):
    """List indexes whose live entry differs from original number + expected name."""
    return sorted(i for i in live.keys() | originals.keys()
                  if i not in originals or not same(live.get(i), originals[i], names[i]))


def apply_changes(modem, backup, changes, confirm_first):
    """Update in place, verifying each entry. Any surprise stops the run."""
    originals = {e["index"]: e for e in backup["entries"]}
    live = modem.read_all()
    for i in live.keys() | originals.keys():
        if i not in originals or not (same(live.get(i), originals[i], originals[i]["name"])
                                      or same(live.get(i), originals[i], changes.get(i))):
            raise PhoneError(f"entry {i} changed since the backup; nothing written. "
                             "Make a new backup.")
    todo = [i for i in sorted(changes) if live[i]["name"] != changes[i]]
    modem.allow_writes = True
    try:
        for n, i in enumerate(todo):
            o = originals[i]
            if not same(modem.read_one(i), o, live[i]["name"]):
                raise PhoneError(f"entry {i} changed during the run; stopped before writing it")
            failure = None
            try:
                modem.update(i, o["number"], o["type"], changes[i])
            except PhoneError as exc:
                failure = str(exc)
            if not same(modem.read_one(i), o, changes[i]):
                if not same(modem.read_one(i), o, live[i]["name"]):
                    modem.update(i, o["number"], o["type"], live[i]["name"])
                ok = same(modem.read_one(i), o, live[i]["name"])
                raise PhoneError(
                    f"entry {i} did not verify ({failure or 'read-back differs'}); "
                    + ("the original is in place." if ok else
                       "AUTOMATIC ROLLBACK FAILED, check it on the phone against the backup."))
            print(f"  {n + 1}/{len(todo)} entry {i} verified")
            if n == 0 and modem.storage_status()[1] != len(originals):
                raise PhoneError("contact count changed after the first write; stopped")
            if n == 0 and len(todo) > 1 and not confirm_first(i, changes[i]):
                raise PhoneError("stopped after the first contact at your request")
    finally:
        modem.allow_writes = False
    names = {i: changes.get(i, o["name"]) for i, o in originals.items()}
    wrong = check_all(modem.read_all(), originals, names)
    if wrong:
        raise PhoneError(f"final verification failed for entries {wrong}")
    return len(todo)


def confirm_first(index, name):
    print(f"\nFirst contact written (entry {index}: {name}).\nOn the phone, check that it shows "
          "correctly, appears once, and kept its number, ringtone, photo and group.")
    return input("Type YES to continue with the rest: ").strip() == "YES"


# ---------------------------------------------------------------- vCard path

def convert_vcf(data):
    """Convert N/FN in a vCard export; every other line is passed through."""
    lines = data.decode("utf-8-sig").replace("\r\n", "\n").split("\n")
    out, i, v21 = [], 0, False
    while i < len(lines):
        line = lines[i]
        i += 1
        if line.upper().startswith("VERSION:"):
            v21 = line.strip().endswith("2.1")
        head, colon, value = line.partition(":")
        if not colon or not re.fullmatch(r"(N|FN)(;.*)?", head, re.I):
            out.append(line)
            continue
        qp = "QUOTED-PRINTABLE" in head.upper()
        while i < len(lines) and ((qp and value.endswith("="))
                                  or lines[i].startswith((" ", "\t"))):
            value = value[:-1] + lines[i] if qp and value.endswith("=") else value + lines[i][1:]
            i += 1
        if qp:
            value = quopri.decodestring(value.encode()).decode("utf-8")
        value = ";".join(to_tamil(x)[0] for x in value.split(";"))
        prop = head.split(";")[0]
        if v21:
            coded = "".join(f"={b:02X}" for b in value.encode()).replace("=3B", ";")
            out.append(f"{prop};CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:{coded}")
        else:
            out.append(f"{prop}:{value}")
    return "\r\n".join(out).encode("utf-8")


# ---------------------------------------------------------------------- CLI

def main(argv=None):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    p = argparse.ArgumentParser(description=__doc__)
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("diagnose", help="read-only USB and AT capability report")
    b = sub.add_parser("backup", help="read and save all internal contacts")
    b.add_argument("--storage", default="ME", choices=["ME", "SM"])
    s = sub.add_parser("preview", help="dry run: write the old -> Tamil plan as CSV")
    s.add_argument("backup")
    a = sub.add_parser("apply", help="write the reviewed plan to the phone")
    a.add_argument("backup")
    a.add_argument("plan")
    r = sub.add_parser("restore", help="put the original names back")
    r.add_argument("backup")
    r.add_argument("plan")
    v = sub.add_parser("vcf", help="convert a .vcf exported by the phone (no USB needed)")
    v.add_argument("file")
    args = p.parse_args(argv)

    if args.cmd == "diagnose":
        report = diagnose()
        print(json.dumps(report, ensure_ascii=False, indent=2))
        print("\nSaved:", save_json("diagnose", report))
        return
    if args.cmd == "vcf":
        out = new_file("tamil", "vcf")
        out.write_bytes(convert_vcf(Path(args.file).read_bytes()))
        print("Saved:", out)
        return
    if args.cmd == "backup":
        modem = connect(args.storage)
        try:
            backup = make_backup(modem, args.storage)
        finally:
            modem.close()
        print(f"{len(backup['entries'])} contacts saved:", save_json("backup", backup))
        return

    backup = json.loads(Path(args.backup).read_text(encoding="utf-8"))
    if args.cmd == "preview":
        rows = make_plan(backup)
        if not rows:
            raise PhoneError("the backup holds no contacts")
        for x in rows:
            print(f"{x['index']:>4}  {x['old_name']} -> {x['new_name']}  "
                  f"[{x['method']}; {x['action']}]")
        print("\nDry run only. Rows marked 'rules' are guesses worth checking.")
        print("Saved:", write_plan(rows))
        return

    changes = load_changes(args.plan, backup)
    if args.cmd == "restore":
        # Treat the Tamil names as the starting point and the originals as the target.
        old = {e["index"]: e["name"] for e in backup["entries"]}
        for e in backup["entries"]:
            e["name"] = changes.get(e["index"], e["name"])
        changes = {i: old[i] for i in changes if old[i]}
    print(f"{len(changes)} names to write to storage {backup['storage']}.")
    if input("Type YES to start: ").strip() != "YES":
        print("Nothing written.")
        return
    modem = connect(backup["storage"])
    try:
        done = apply_changes(modem, backup, changes, confirm_first)
    finally:
        modem.close()
    print(f"Done: {done} updated; all numbers and names verified.")


if __name__ == "__main__":
    try:
        main()
    except (PhoneError, OSError) as error:
        sys.exit(f"STOPPED: {error}")
