from .kokoro_engine import KokoroEngine
from .melo_engine import MeloEngine
from .piper_engine import PiperEngine

ENGINES = {cls.ID: cls for cls in (KokoroEngine, PiperEngine, MeloEngine)}
VOICES = {v.id: v for cls in ENGINES.values() for v in cls.voices()}
DEFAULT_ENGINE = KokoroEngine.ID
