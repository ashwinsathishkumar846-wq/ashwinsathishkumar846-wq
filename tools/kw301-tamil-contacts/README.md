# KW301 contacts to Tamil

Renames contacts on a JioBharat A1 / Karbonn KW301 (USB `2ECC:3010`) into Tamil
over its USB AT port. **Tested only against a simulated modem so far**, not a real phone.

## Run (Windows, Python 3.10+, in this folder)

```bash
py -m pip install -r requirements.txt
```
```bash
py kw301.py diagnose
```

`diagnose` is read-only and its report contains no contacts. Continue only if it
says the internal phonebook has entries:

```bash
py kw301.py backup
```
```bash
py kw301.py preview data\backup-....json
```
```bash
py kw301.py apply data\backup-....json data\plan-....csv
```

`preview` writes nothing to the phone. In the plan CSV you may edit `new_name`, or
change `action` from `update` to `skip`. Phone numbers always come from the backup,
never the CSV. `restore` takes the same arguments as `apply` and puts the old names back.

## If diagnose says "no usable driver"

Windows has no driver for the AT function. Either:

1. Install a signed ASR modem/serial driver from the phone or module vendor, if you
   can find a trustworthy one. MI_02 then appears as a COM port.
2. Use [Zadig](https://zadig.akeo.ie): Options > List All Devices, pick
   **Mobile AT Interface (Interface 2)**, check the USB ID is `2ECC 3010`, choose
   WinUSB, install. Repeat for Interface 8 only if 2 does not answer. Never pick the
   Diag interface or the "Composite Parent". Undo: Device Manager > Uninstall device,
   tick "remove the driver", replug.

## If the AT port has no internal contacts

`ME` may be missing, empty, or separate from the Contacts app. The tool stops then.
If the phone can export contacts to a `.vcf`, `py kw301.py vcf contacts.vcf` converts
the names offline. Importing that file may create duplicates, so test one contact first.

## Safety

- Only MI_02 and MI_08 are opened; MI_04 (diagnostics) is refused in code.
- Commands are allow-listed. The delete form of `AT+CPBW` cannot be sent.
- A backup is refused unless the entry count matches the phone's own count.
- Each write is read back. A mismatch rolls that entry back and stops.
- After the first contact the tool waits while you check it on the phone. AT cannot
  show data such as photos or ringtones, so look for those.
- `data/` holds private contacts and is git-ignored.
