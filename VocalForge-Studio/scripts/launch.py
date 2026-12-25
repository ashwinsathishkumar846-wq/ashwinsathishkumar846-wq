"""Starts VocalForge, waits until it is ready and opens the browser."""
import sys
import webbrowser

import control


def main() -> int:
    try:
        found = control.running()
        if found and found[1].get("version") != control.installed_version():
            print(" An older version of VocalForge is still running. Restarting it ...")
            control.stop()
            found = None
        if found:
            port = found[0]
            print(" VocalForge is already running.")
        else:
            print(" Starting VocalForge ...")
            port = control.start()
        status, page = control.call(port, "/", timeout=10)
        if status != 200 or b"VocalForge" not in page:
            raise RuntimeError("The server runs, but the interface files are missing. Extract the VocalForge ZIP file again.")
    except Exception as e:
        print(f"\n VocalForge could not start.\n {e}")
        return 1
    url = f"http://127.0.0.1:{port}/"
    print(f" Ready: {url}")
    if "--no-browser" not in sys.argv:
        if not webbrowser.open(url):
            print(" Open this address in your browser.")
    print(" VocalForge keeps running in the background. Use STOP_VOCALFORGE.bat to end it.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
