"""A small binding to eSpeak NG, which turns text into phonemes. Only phonemes are used, never its robotic voice."""
from __future__ import annotations

import ctypes
import re
import sys
import threading
from functools import lru_cache

from ..errors import VocalForgeError

_lock = threading.Lock()
TIE = "^"


def _short(path: str) -> str:
    """eSpeak NG opens files with the ANSI functions of Windows, so folder names with other letters need the short form."""
    if sys.platform == "win32" and not path.isascii():
        buffer = ctypes.create_unicode_buffer(1024)
        if ctypes.windll.kernel32.GetShortPathNameW(path, buffer, 1024):
            return buffer.value
    return path


@lru_cache(1)
def _library():
    import espeakng_loader
    lib = ctypes.CDLL(espeakng_loader.get_library_path())
    lib.espeak_TextToPhonemes.restype = ctypes.c_char_p
    lib.espeak_TextToPhonemes.argtypes = [ctypes.POINTER(ctypes.c_char_p), ctypes.c_int, ctypes.c_int]
    lib.espeak_Initialize.argtypes = [ctypes.c_int, ctypes.c_int, ctypes.c_char_p, ctypes.c_int]
    lib.espeak_SetVoiceByName.argtypes = [ctypes.c_char_p]
    path = _short(espeakng_loader.get_data_path())
    if lib.espeak_Initialize(2, 0, path.encode("utf-8" if sys.platform != "win32" else "mbcs"), 0x8000) <= 0:
        raise VocalForgeError("The pronunciation component (eSpeak NG) could not start. Move VocalForge to a shorter folder path, such as C:\\VocalForge, and run SETUP.bat again.", 500, "espeak")
    return lib


def phonemize(text: str, voice: str, tie: str = "") -> str:
    """IPA with stress marks. With `tie`, the two letters of a diphthong or affricate are joined by that character."""
    mode = 0x02 | (0x80 | ord(tie) << 8 if tie else 0)
    with _lock:
        lib = _library()
        if lib.espeak_SetVoiceByName(voice.encode()) != 0:
            raise VocalForgeError(f"The pronunciation {voice} is not available.", 500, "espeak")
        pointer, out = ctypes.c_char_p(text.encode("utf-8")), []
        while pointer.value is not None:
            part = lib.espeak_TextToPhonemes(ctypes.byref(pointer), 1, mode)
            if part:
                out.append(part.decode("utf-8").strip())
    return re.sub(r"\([a-z-]+\)", "", " ".join(x for x in out if x))  # drops language switch marks such as (en)
