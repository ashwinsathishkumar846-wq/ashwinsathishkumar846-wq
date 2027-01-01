"""Tests against a simulated modem. They say nothing about the real phone."""
import json
import re

import pytest

import kw301
import modem as m
from translit import to_tamil


class FakePhone:
    """Minimal 27.007 phonebook; flags emulate firmware quirks."""

    def __init__(self, ucs2_numbers=False, range_fails=False, used_delta=0,
                 drop_last_char=False, storages='"SM","ME"', reject=False):
        self.__dict__.update(locals())
        self.book = {1: ("+919000000001", 145, "Suresh"), 2: ("9000000002", 129, "Amma"),
                     25: ("121", 129, "அப்பா")}
        self.out, self.storage, self.charset, self.log = b"", "SM", "IRA", []

    def read(self):
        d, self.out = self.out, b""
        return d

    def close(self):
        pass

    def entry(self, i):
        n, t, name = self.book[i]
        n = m.encode(n) if self.ucs2_numbers else n
        return f'+CPBR: {i},"{n}",{t},"{m.encode(name)}"'

    def write(self, data):
        cmd = data.decode().strip()
        self.log.append(cmd)
        body, ok = [], True
        if cmd == "AT+CPBS=?":
            body = [f"+CPBS: ({self.storages})"]
        elif cmd == "AT+CPBS?":
            used = len(self.book) + self.used_delta if self.storage == "ME" else 0
            body = [f'+CPBS: "{self.storage}",{used},50']
        elif cmd.startswith("AT+CPBS="):
            self.storage = cmd[9:11]
        elif cmd == "AT+CSCS?":
            body = [f'+CSCS: "{self.charset}"']
        elif cmd.startswith('AT+CSCS="'):
            self.charset = cmd[9:-1]
        elif cmd == "AT+CPBR=?":
            body = ["+CPBR: (1-50),40,20"]
        elif cmd.startswith("AT+CPBR="):
            r = [int(x) for x in cmd[8:].split(",")]
            hits = [i for i in sorted(self.book) if r[0] <= i <= r[-1]]
            ok = bool(hits) and not (self.range_fails and len(r) == 2)
            body = [self.entry(i) for i in hits] if ok else []
        elif w := re.fullmatch(r'AT\+CPBW=(\d+),"(.*?)",(\d+),"(.*?)"', cmd):
            if self.reject:
                ok = False
            else:
                num = m.decode(w[2]) if self.ucs2_numbers else w[2]
                name = m.decode(w[4])
                if self.drop_last_char and not name.isascii():
                    name = name[:-1]
                self.book[int(w[1])] = (num, int(w[3]), name)
        self.out += (cmd + "\r\r\n" + "".join(f"{b}\r\n" for b in ["RING", *body])
                     + ("OK" if ok else "+CME ERROR: 22") + "\r\n").encode()


def session(phone):
    modem = m.Modem(phone, timeout=1)
    modem.start("ME")
    return modem


def prepared(phone, tmp_path, monkeypatch):
    monkeypatch.setattr(kw301, "DATA", tmp_path)
    modem = session(phone)
    backup = kw301.make_backup(modem, "ME")
    return modem, backup, kw301.load_changes(kw301.write_plan(kw301.make_plan(backup)), backup)


@pytest.mark.parametrize("quirks", [{}, {"ucs2_numbers": True}, {"range_fails": True}])
def test_round_trip_and_resume(quirks, tmp_path, monkeypatch):
    phone = FakePhone(**quirks)
    before = dict(phone.book)
    modem, backup, changes = prepared(phone, tmp_path, monkeypatch)
    assert kw301.apply_changes(modem, backup, changes, lambda *_: True) == 2
    assert {i: e[:2] for i, e in phone.book.items()} == {i: e[:2] for i, e in before.items()}
    assert [e[2] for e in phone.book.values()] == ["சுரேஷ்", "அம்மா", "அப்பா"]
    assert kw301.apply_changes(modem, backup, changes, lambda *_: True) == 0
    modem.close()
    assert (phone.storage, phone.charset) == ("SM", "IRA")


@pytest.mark.parametrize("quirk", ["drop_last_char", "reject"])
def test_bad_write_stops_with_original_in_place(quirk, tmp_path, monkeypatch):
    phone = FakePhone(**{quirk: True})
    before = dict(phone.book)
    modem, backup, changes = prepared(phone, tmp_path, monkeypatch)
    with pytest.raises(m.PhoneError, match="original is in place"):
        kw301.apply_changes(modem, backup, changes, lambda *_: True)
    assert phone.book == before


def test_declining_first_contact_stops(tmp_path, monkeypatch):
    phone = FakePhone()
    modem, backup, changes = prepared(phone, tmp_path, monkeypatch)
    with pytest.raises(m.PhoneError, match="your request"):
        kw301.apply_changes(modem, backup, changes, lambda *_: False)
    assert phone.book[2][2] == "Amma"


def test_changed_phonebook_writes_nothing(tmp_path, monkeypatch):
    phone = FakePhone()
    modem, backup, changes = prepared(phone, tmp_path, monkeypatch)
    phone.book[2] = ("9999999999", 129, "Amma")
    with pytest.raises(m.PhoneError, match="nothing written"):
        kw301.apply_changes(modem, backup, changes, lambda *_: True)
    assert not [c for c in phone.log if c.startswith("AT+CPBW")]


def test_restore_via_cli(tmp_path, monkeypatch):
    phone = FakePhone()
    before = dict(phone.book)
    modem, backup, changes = prepared(phone, tmp_path, monkeypatch)
    path = kw301.save_json("backup", backup)
    plan = next(tmp_path.glob("plan*.csv"))
    monkeypatch.setattr(kw301, "connect", lambda s: session(phone))
    monkeypatch.setattr("builtins.input", lambda *_: "YES")
    kw301.main(["apply", str(path), str(plan)])
    assert phone.book != before
    kw301.main(["restore", str(path), str(plan)])
    assert phone.book == before


def test_incomplete_read_and_missing_storage_are_refused():
    with pytest.raises(m.PhoneError, match="reports 4 contacts but 3"):
        session(FakePhone(used_delta=1)).read_all()
    with pytest.raises(m.PhoneError, match="not offered"):
        session(FakePhone(storages='"SM"'))


@pytest.mark.parametrize("cmd", ["AT+CPBW=1", 'AT+CPBW=1,"1",129,""', "AT+CFUN=1", "ATZ",
                                 'AT+CPBW=1,"1",129,"0041"\rAT+CFUN=1'])
def test_dangerous_commands_blocked_even_when_writing(cmd):
    modem = m.Modem(FakePhone())
    modem.allow_writes = True
    with pytest.raises(m.PhoneError, match="allow-list"):
        modem.command(cmd)


def test_updates_blocked_unless_enabled():
    with pytest.raises(m.PhoneError, match="allow-list"):
        m.Modem(FakePhone()).update(1, "121", 129, "x")


def test_windows_parsing_and_diag_refused():
    fns = m.parse_functions(json.dumps([
        {"id": r"USB\VID_2ECC&PID_3010&MI_02\X", "name": "ASR Modem (COM9)", "service": "s"},
        {"id": r"USB\VID_2ECC&PID_3010&MI_04\X", "name": "Diag (COM8)"},
        {"id": r"USB\VID_2ECC&PID_3010&MI_08\X", "name": "Mobile AT Interface", "problem": 28}]))
    assert [(f["interface"], f["com_port"]) for f in fns] == [(2, "COM9"), (4, "COM8"), (8, None)]
    with pytest.raises(m.PhoneError, match="non-AT"):
        m.open_transport(fns[1])
    with pytest.raises(m.PhoneError, match="problem code=28"):
        m.open_transport(fns[2])


def test_bulk_pair_handles_cdc_but_never_strays_into_diag():
    eps = [{"address": "0x81", "direction": "IN", "type": "bulk"},
           {"address": "0x01", "direction": "OUT", "type": "bulk"}]
    control = {"interface": 2, "alt": 0, "class": "02/02/01", "endpoints": []}
    data = {"interface": 3, "alt": 0, "class": "0A/00/00", "endpoints": eps}
    diag = {"interface": 4, "alt": 0, "class": "FF/00/00", "endpoints": eps}
    assert m.bulk_pair([control, data, diag], 2) == (3, 0, 0x81, 0x01)
    assert m.bulk_pair([control, diag], 2) is None


@pytest.mark.parametrize("name,expected", [
    ("Suresh", "சுரேஷ்"), ("K Ravi", "கே ரவி"), ("Amma 2", "அம்மா 2"), ("SBI", "எஸ்பிஐ"),
    ("Malathi", "மலதி"), ("Nithin", "நிதின்"), ("அம்மா", "அம்மா"), ("a@b.in", "a@b.in")])
def test_names(name, expected):
    assert to_tamil(name)[0] == expected


def test_vcf_changes_only_names():
    v3 = "BEGIN:VCARD\r\nVERSION:3.0\r\nN:;Ravi;;;\r\nFN:Ravi\r\nTEL:+919000000001\r\nEND:VCARD\r\n"
    assert kw301.convert_vcf(v3.encode()).decode() == v3.replace("Ravi", "ரவி")
    v2 = v3.replace("3.0", "2.1")
    once = kw301.convert_vcf(v2.encode())
    assert b"N;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:;=E0" in once and b"TEL:+919000000001" in once
    assert kw301.convert_vcf(once) == once
