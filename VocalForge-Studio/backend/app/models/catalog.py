"""The models VocalForge can download. Every file has a pinned SHA-256, so a changed or damaged download is refused."""
from __future__ import annotations

from dataclasses import dataclass, field

_KOKORO = "https://github.com/thewh1teagle/kokoro-onnx/releases/download/model-files-v1.0/"
_SHERPA = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/"


@dataclass(frozen=True)
class Download:
    url: str
    sha256: str
    size: int
    archive_folder: str = ""  # set when the download is a .tar.bz2


@dataclass(frozen=True)
class ModelInfo:
    id: str
    name: str
    version: str
    publisher: str
    homepage: str
    summary: str
    downloads: tuple[Download, ...]
    files: dict[str, tuple[int, str]] = field(default_factory=dict)  # name: (size, SHA-256) after installation
    recommended: bool = False
    bundled: bool = False  # comes with VocalForge instead of being downloaded

    @property
    def download_size(self) -> int:
        return sum(d.size for d in self.downloads)

    @property
    def disk_size(self) -> int:
        return sum(size for size, _ in self.files.values())


MODELS = {m.id: m for m in (
    ModelInfo("kokoro", "Kokoro-82M", "1.0 (ONNX, 32-bit)", "hexgrad; ONNX conversion by thewh1teagle", "https://github.com/hexgrad/kokoro", "The main narration model, for American and British English.", (
        Download(_KOKORO + "kokoro-v1.0.onnx", "7d5df8ecf7d4b1878015a32686053fd0eebe2bc377234608764cc0ef3636a6c5", 325532387),
        Download(_KOKORO + "voices-v1.0.bin", "bca610b8308e8d99f32e6fe4197e7ec01679264efed0cac9140fe9c29f1fbf7d", 28214398),
    ), {
        "kokoro-v1.0.onnx": (325532387, "7d5df8ecf7d4b1878015a32686053fd0eebe2bc377234608764cc0ef3636a6c5"),
        "voices-v1.0.bin": (28214398, "bca610b8308e8d99f32e6fe4197e7ec01679264efed0cac9140fe9c29f1fbf7d"),
    }, recommended=True),
    ModelInfo("piper-vctk", "Piper VCTK", "medium (ONNX)", "Rhasspy Piper; package by k2-fsa", "https://github.com/rhasspy/piper", "Fast voices with documented accents, among them Australian men.", (
        Download(_SHERPA + "vits-piper-en_GB-vctk-medium.tar.bz2", "abafd35bdab0a72a3c6b947228ae3cccdf3624db83313c77d1abb5cbc75e1f64", 80488085, "vits-piper-en_GB-vctk-medium"),
    ), {
        "MODEL_CARD": (326, "53ec6b1fd90d9125d5bebac55261efd27f7e8d6dc962f605a5b5f796df2ec7fb"),
        "en_GB-vctk-medium.onnx": (76952891, "589b35f4acb05410179f0e46f34c2749634dde801b1e2883717782b100b6e9d5"),
        "en_GB-vctk-medium.onnx.json": (6637, "7f85e6391ed0f7f46e4abd19345929a16be931a0c9945086f96692dce2087fa8"),
    }),
    ModelInfo("melo-en", "MeloTTS English", "v2 (ONNX)", "MyShell.ai; ONNX conversion by k2-fsa", "https://github.com/myshell-ai/MeloTTS", "Adds an Australian female voice.", (
        Download(_SHERPA + "vits-melo-tts-en.tar.bz2", "adba56fceb700e58f024f947b61b1a90532a4bff57f334b9372a8855d194b057", 162757948, "vits-melo-tts-en"),
    ), {
        "LICENSE": (1053, "88a50e5a02bbc2a5c2f084dc19da751aa97b1690f5fda76cd8005c8634d1ca70"),
        "lexicon.txt": (4814824, "d9180223df27dc6addafbcc2a4236388ebd170d22df89ac7008a24448d37906b"),
        "model.onnx": (170604201, "5f72fbbc4105b008de8141049c0535b7a99a527ddb80fcbc0c0ac8a046997544"),
        "tokens.txt": (1440, "96026b19956133d23b7048c0e75466d061f31dea4e848315689259876b531376"),
    }),
    ModelInfo("kokoro-tamil", "Kokoro Tamil", "82M (ONNX)", "ragunath-ravi, from Kokoro-82M by hexgrad; ONNX conversion for VocalForge", "https://huggingface.co/ragunath-ravi/Kokoro-82M-Tamil", "The most natural Tamil here: a female and a male speaker, in modern and traditional style. Reads Tamil script and Tunglish.", (), {
        "LICENSE.txt": (11980, "c727ebf277747182236e3330644a7763732bcf0530ec9d80d45a73f16e821026"),
        "kokoro-tamil.onnx": (100149887, "edba8b9e142b31cb94d6b7e0ede58886450a940fe0779436ea1d1662b3cb9aa9"),
        "voices.npz": (1044986, "3b39a2ef1fe7785e37d39b63889729f44ddf1e18ecbea0a8d5cd844ed6df264d"),
    }, bundled=True),
    ModelInfo("indic-tamil", "Indic-TTS Tamil", "v1 (ONNX)", "AI4Bharat, IIT Madras; ONNX conversion for VocalForge", "https://github.com/AI4Bharat/Indic-TTS", "Tamil from India: a female and a male speaker, in traditional and modern style. Reads Tamil script and Tunglish.", (), {
        "LICENSE.txt": (1506, "56934edf1e324ccc9b9a2554404090ff147dc1858f59d2325ee0d7e765b85547"),
        "tamil.json": (892, "84dc68132776dc77ce214a9ebd2f3a4c9255f3e2bb3e373b1177799eac31ae1c"),
        "tamil.onnx": (85147484, "3caebf62fe6742dfa3f063380e9cf6acd8e3edac1b5510deadf4e1de1605b036"),
        "tunglish.json": (916, "4f85468b1e4707047df5d20e7f8cda7e6dbf2128bbdbfd6c1e2c4045e2ba30e6"),
        "tunglish_decoder.onnx": (7239568, "318d78a63ce2a25aa41616ee72611767560e6e0e4804513b0f259805978c9f55"),
        "tunglish_encoder.onnx": (5076260, "09796daea023354ec00a775e4418599a1a89ada514254ba96394018b2b2d5cd5"),
    }, bundled=True),
)}
