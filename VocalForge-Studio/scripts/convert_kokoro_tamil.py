"""
Developer tool: makes models/kokoro-tamil from Kokoro-82M-Tamil (Apache 2.0, by ragunath-ravi). Not needed to use VocalForge.

    1. Download config.json, kokoro_tamil_kmodel.pth and voices/*.pt from https://huggingface.co/ragunath-ravi/Kokoro-82M-Tamil
    2. pip install torch onnx transformers loguru huggingface_hub attrs, then pip install --no-deps kokoro
    3. python scripts/convert_kokoro_tamil.py DOWNLOADED_FOLDER

The network is the unchanged Kokoro of its authors, with the Tamil weights. Large weights are stored with 8 bits (one scale for each
output channel), small ones and those that shape the rhythm with 16. They are widened to 32 bits when the model is loaded, so all calculations keep full precision.
"""
import importlib.util
import sys
import types
from pathlib import Path

import numpy as np
import torch

TARGET = Path(__file__).resolve().parents[1] / "models" / "kokoro-tamil"


class Speaker(torch.nn.Module):
    """KModel.forward_with_tokens for one text. Sounds are repeated with plain arithmetic, because OpenVINO cannot read an exported repeat_interleave."""

    def __init__(self, model):
        super().__init__()
        self.model = model

    def forward(self, tokens, style, speed):
        m, p = self.model, self.model.predictor
        lengths = torch.full((1,), tokens.shape[1], dtype=torch.long)
        mask = torch.zeros_like(tokens, dtype=torch.bool)
        rhythm, colour = style[:, 128:], style[:, :128]
        d = p.text_encoder(m.bert_encoder(m.bert(tokens, attention_mask=(~mask).int())).transpose(-1, -2), rhythm, lengths, mask)
        frames = torch.round(torch.sigmoid(p.duration_proj(p.lstm(d)[0])).sum(-1) / speed).clamp(min=1)[0]
        ends = torch.cumsum(frames, 0)
        place = torch.arange(ends[-1].to(torch.int64), dtype=torch.float32)
        sound = (place[:, None] >= ends[None]).to(torch.int64).sum(1)  # which sound each frame belongs to
        pitch, energy = p.F0Ntrain(d.transpose(-1, -2)[:, :, sound], rhythm)
        return m.decoder(m.text_encoder(tokens, lengths, mask)[:, :, sound], pitch, energy, colour).reshape(-1)


NOISE = 30011, 9  # samples of noise that are stored (more than a second) for each harmonic


def simplify() -> None:
    """
    Some steps of the package do not survive the export for every runtime. The breath noise in the voice comes from a random generator:
    here it is stored once, so the same text always sounds the same. And texts are sorted by length, which does nothing for a single one.
    Normalisation is written out, as in the ONNX files of the English Kokoro.
    """
    from kokoro import istftnet
    table = torch.from_numpy(np.random.default_rng(1).standard_normal((1, *NOISE)).astype(np.float32))

    def source(self, f0):
        waves = self._f02sine(f0 * torch.arange(1, self.dim + 1, dtype=torch.float32)) * self.sine_amp
        voiced = self._f02uv(f0)
        noise = (voiced * self.noise_std + (1 - voiced) * self.sine_amp / 3) * table[:, torch.arange(f0.shape[1]) % NOISE[0]]
        return waves * voiced + noise, voiced, noise

    def phase(self, f0):
        turns = istftnet.F.interpolate(((f0 / self.sampling_rate) % 1).transpose(1, 2), scale_factor=1 / self.upsample_scale, mode="linear")
        return torch.sin(istftnet.F.interpolate(torch.cumsum(turns, 2) * 2 * torch.pi * self.upsample_scale, scale_factor=self.upsample_scale, mode="linear").transpose(1, 2))

    def normalise(self, x, style):
        scale, offset = self.fc(style)[:, :, None].chunk(2, 1)
        x = x - x.mean(2, keepdim=True)
        return (1 + scale) * x / torch.sqrt((x * x).mean(2, keepdim=True) + self.norm.eps) + offset

    istftnet.SineGen.forward, istftnet.SineGen._f02sine, istftnet.AdaIN1d.forward = source, phase, normalise
    torch.nn.utils.rnn.pack_padded_sequence = lambda x, *a, **k: x
    torch.nn.utils.rnn.pad_packed_sequence = lambda x, *a, **k: (x, None)


def network(folder: Path):
    # Only the network is needed. The package itself would also load its English pronunciation tools.
    package = types.ModuleType("kokoro")
    package.__path__ = list(importlib.util.find_spec("kokoro").submodule_search_locations)
    sys.modules["kokoro"] = package
    from kokoro.model import KModel
    simplify()

    weights, read = folder / "kokoro_tamil_kmodel.pth", torch.load
    torch.load = lambda *a, **k: {}  # the package skips weights whose names it does not know, so they are loaded strictly below
    model = KModel(repo_id="hexgrad/Kokoro-82M", config=str(folder / "config.json"), model=str(weights), disable_complex=True).eval()
    torch.load = read
    for part, values in torch.load(weights, map_location="cpu", weights_only=True).items():
        named = {k.removeprefix("module.").replace("parametrizations.weight.original0", "weight_g").replace("parametrizations.weight.original1", "weight_v"): v for k, v in values.items()}
        module = getattr(model, part)
        fixed = {k: v for k, v in module.state_dict().items() if k not in named}
        # The package gives its normalisation layers a scale of 1 and an offset of 0, only so that they can be exported.
        missing = [k for k, v in fixed.items() if not (k.endswith(("norm.weight", "norm.bias")) and bool((v == (1 if k.endswith("weight") else 0)).all())) and ".stft." not in k and not k.endswith("position_ids")]
        if missing:
            raise SystemExit(f"{part}: these weights are missing: {missing[:5]}")
        module.load_state_dict({**fixed, **named}, strict=True)
    return Speaker(model).eval()


def shrink(path: Path) -> None:
    import onnx
    from onnx import TensorProto, helper, numpy_helper
    m = onnx.load(path)
    casts = []

    def store(t, name):
        value = numpy_helper.to_array(t)
        if value.ndim > 1 and value.size > 20_000 and name not in precise:
            axis = 1 if value.ndim == 2 and name not in gemm else 0
            scale = np.abs(value).max(axis=tuple(i for i in range(value.ndim) if i != axis), keepdims=True).astype(np.float32) / 127
            scale[scale == 0] = 1
            casts.extend([helper.make_node("Cast", [name + "_8"], [name + "_f"], to=TensorProto.FLOAT), helper.make_node("Mul", [name + "_f", name + "_scale"], [name])])
            return [numpy_helper.from_array(np.round(value / scale).astype(np.int8), name + "_8"), numpy_helper.from_array(scale, name + "_scale")]
        casts.append(helper.make_node("Cast", [name + "_16"], [name], to=TensorProto.FLOAT))
        return [numpy_helper.from_array(value.astype(np.float16), name + "_16")]

    gemm = {n.input[1] for n in m.graph.node if n.op_type == "Gemm"}  # these weights are the other way round, outputs first
    # 16 bits for the parts that decide the rhythm. Lookup tables too: OpenVINO 2026.5 crashes when they have 8.
    rhythm = [n for n in m.graph.node if n.op_type in ("Gather", "LSTM") or n.name.startswith(("/bert", "/duration_proj"))]
    precise = {i for n in rhythm for i in n.input}
    kept, nodes = [], []
    for t in m.graph.initializer:
        kept += store(t, t.name) if t.data_type == TensorProto.FLOAT and np.prod(t.dims) > 64 else [t]
    for n in m.graph.node:
        t = n.attribute[0].t if n.op_type == "Constant" and n.attribute[0].name == "value" else None
        if t is not None and t.data_type == TensorProto.FLOAT and np.prod(t.dims) > 1000:
            kept += store(t, n.output[0])
        else:
            nodes.append(n)
    kept = [onnx.TensorProto.FromString(t.SerializeToString()) for t in kept]
    nodes = casts + [onnx.NodeProto.FromString(n.SerializeToString()) for n in nodes]
    del m.graph.initializer[:], m.graph.node[:]
    m.graph.initializer.extend(kept)
    m.graph.node.extend(nodes)
    onnx.checker.check_model(m)
    onnx.save(m, path)


def main(folder: Path) -> None:
    TARGET.mkdir(parents=True, exist_ok=True)
    voices = {g: torch.load(folder / "voices" / f"ta_{g}.pt", map_location="cpu", weights_only=True).numpy().astype(np.float32) for g in ("female", "male")}
    np.savez(TARGET / "voices.npz", **voices)
    path, tokens = TARGET / "kokoro-tamil.onnx", torch.tensor([[0, *([50, 156, 43, 102] * 12), 0]])
    with torch.no_grad():
        torch.onnx.export(network(folder), (tokens, torch.from_numpy(voices["female"][48]), torch.tensor([1.0])), str(path), dynamo=False, opset_version=17, do_constant_folding=True,
                          input_names=["tokens", "style", "speed"], output_names=["audio"], dynamic_axes={"tokens": {1: "sequence_length"}, "audio": {0: "audio_length"}})
    if "--full" not in sys.argv:
        shrink(path)
    print(path, path.stat().st_size)


if __name__ == "__main__":
    main(Path(sys.argv[1]))
