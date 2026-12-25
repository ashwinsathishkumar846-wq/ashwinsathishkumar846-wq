"""
Developer tool: makes models/indic-tamil from the Tamil checkpoints that AI4Bharat published (MIT licence). Not needed to use VocalForge.

    1. Download https://github.com/AI4Bharat/Indic-TTS/releases/download/v1-checkpoints-release/ta.zip and extract it.
    2. pip install torch onnx onnxscript
    3. python scripts/convert_tamil.py EXTRACTED_TA_FOLDER

FastPitch (text to spectrogram) and HiFi-GAN (spectrogram to sound) become one ONNX file: characters in, sound out. The training
parts are left out. The weights are stored with 8 bits (FastPitch) and 16 bits (HiFi-GAN)
to save space, and are widened to 32 bits when the model is loaded, so all calculations keep full precision.
"""
import json
import math
import sys
from pathlib import Path

import numpy as np
import torch
import torch.nn.functional as F
from torch import nn

TARGET = Path(__file__).resolve().parents[1] / "models" / "indic-tamil"
LICENCE_NOTE = "Converted to ONNX for VocalForge Studio from AI4Bharat Indic-TTS, v1-checkpoints-release, ta.zip (sha256 9c443f2304df959db3e8ae308a6380cefb24084901551a9e77188a992cf578e5)."


class Attention(nn.Module):  # one head, the same weights as nn.MultiheadAttention
    def __init__(self, c):
        super().__init__()
        self.in_proj_weight, self.in_proj_bias, self.out_proj = nn.Parameter(torch.empty(3 * c, c)), nn.Parameter(torch.empty(3 * c)), nn.Linear(c, c)

    def forward(self, x):
        q, k, v = F.linear(x, self.in_proj_weight, self.in_proj_bias).chunk(3, -1)
        return self.out_proj(torch.softmax(q @ k.transpose(1, 2) / math.sqrt(x.shape[-1]), -1) @ v)


class Layer(nn.Module):
    def __init__(self, c, h):
        super().__init__()
        self.self_attn, self.norm1, self.norm2 = Attention(c), nn.LayerNorm(c), nn.LayerNorm(c)
        self.conv1, self.conv2 = nn.Conv1d(c, h, 3, padding=1), nn.Conv1d(h, c, 3, padding=1)

    def forward(self, x):
        x = self.norm1(x + 2 * self.self_attn(x))  # the original adds the attention twice, and was trained that way
        return self.norm2(x + self.conv2(F.relu(self.conv1(x.transpose(1, 2)))).transpose(1, 2))


class Layers(nn.Module):
    def __init__(self, c, h, n):
        super().__init__()
        self.fft_layers = nn.ModuleList(Layer(c, h) for _ in range(n))

    def forward(self, x):
        for layer in self.fft_layers:
            x = layer(x)
        return x


class Predictor(nn.Module):  # duration or pitch of each character
    def __init__(self, c, h):
        super().__init__()
        self.conv_1, self.conv_2 = nn.Conv1d(c, h, 3, padding=1), nn.Conv1d(h, h, 3, padding=1)
        self.norm_1, self.norm_2, self.linear_layer = nn.LayerNorm(h, eps=1e-4), nn.LayerNorm(h, eps=1e-4), nn.Conv1d(h, 1, 1)

    def forward(self, x):
        x = self.norm_1(F.relu(self.conv_1(x)).transpose(1, 2)).transpose(1, 2)
        return self.linear_layer(self.norm_2(F.relu(self.conv_2(x)).transpose(1, 2)).transpose(1, 2))


class ResBlock(nn.Module):
    def __init__(self, c, k, dilations):
        super().__init__()
        self.convs1 = nn.ModuleList(nn.Conv1d(c, c, k, dilation=d, padding=d * (k - 1) // 2) for d in dilations)
        self.convs2 = nn.ModuleList(nn.Conv1d(c, c, k, padding=(k - 1) // 2) for _ in dilations)

    def forward(self, x):
        for a, b in zip(self.convs1, self.convs2):
            x = x + b(F.leaky_relu(a(F.leaky_relu(x, 0.1)), 0.1))
        return x


class Vocoder(nn.Module):
    def __init__(self, p, mels):
        super().__init__()
        c, self.kinds = p["upsample_initial_channel"], len(p["resblock_kernel_sizes"])
        self.conv_pre = nn.Conv1d(mels, c, 7, padding=3)
        self.ups, self.resblocks = nn.ModuleList(), nn.ModuleList()
        for u, k in zip(p["upsample_factors"], p["upsample_kernel_sizes"]):
            self.ups.append(nn.ConvTranspose1d(c, c // 2, k, u, padding=(k - u) // 2))
            c //= 2
            self.resblocks.extend(ResBlock(c, rk, d) for rk, d in zip(p["resblock_kernel_sizes"], p["resblock_dilation_sizes"]))
        self.conv_post = nn.Conv1d(c, 1, 7, padding=3)

    def forward(self, mel):
        x = self.conv_pre(torch.cat([mel[:, :, :1]] * 5 + [mel] + [mel[:, :, -1:]] * 5, 2))
        for i, up in enumerate(self.ups):
            x = up(F.leaky_relu(x, 0.1))
            x = sum(self.resblocks[i * self.kinds + j](x) for j in range(self.kinds)) / self.kinds
        return torch.tanh(self.conv_post(F.leaky_relu(x)))


class Speaker(nn.Module):
    def __init__(self, config, vocoder_config):
        super().__init__()
        a = config["model_args"]
        c, h = a["hidden_channels"], a["encoder_params"]["hidden_channels_ffn"]
        self.emb, self.emb_g, self.channels = nn.Embedding(a["num_chars"], c), nn.Embedding(a["num_speakers"], c), c
        self.encoder, self.decoder = Layers(c, h, a["encoder_params"]["num_layers"]), Layers(c, h, a["decoder_params"]["num_layers"])
        self.postnet = nn.Conv1d(c, a["out_channels"], 1)
        self.duration_predictor, self.pitch_predictor = Predictor(c, a["duration_predictor_hidden_channels"]), Predictor(c, a["pitch_predictor_hidden_channels"])
        self.pitch_emb = nn.Conv1d(1, c, a["pitch_embedding_kernel_size"], padding=a["pitch_embedding_kernel_size"] // 2)
        self.register_buffer("pe", torch.zeros(1, c, 5000))  # positions, for at most 5000 frames (58 s) in one go
        self.vocoder = Vocoder(vocoder_config["generator_model_params"], a["out_channels"])

    def mel(self, ids, sid, length_scale):
        x = self.encoder(self.emb(ids)) + self.emb_g(sid)[:, None]
        t = x.transpose(1, 2)
        frames = torch.round(torch.clamp((torch.exp(self.duration_predictor(t)[0, 0]) - 1) * length_scale, min=1.0))
        x = x + self.pitch_emb(self.pitch_predictor(t)).transpose(1, 2)
        ends = torch.cumsum(frames, 0)
        place = torch.arange(ends[-1].to(torch.int64), dtype=torch.float32)
        x = x[:, (place[:, None] >= ends[None]).to(torch.int64).sum(1)]  # repeats each character for its number of frames
        x = x * math.sqrt(self.channels) + self.pe[:, :, :x.shape[1]].transpose(1, 2)
        return self.postnet(self.decoder(x).transpose(1, 2))

    def forward(self, ids, sid, length_scale):
        return self.vocoder(self.mel(ids, sid, length_scale)).reshape(-1)


def load(folder: Path) -> tuple[Speaker, dict]:
    config, vocoder = (json.loads((folder / n / "config.json").read_text(encoding="utf-8")) for n in ("fastpitch", "hifigan"))
    model = Speaker(config, vocoder).eval()
    read = lambda n: torch.load(folder / n / "best_model.pth", map_location="cpu", weights_only=False)["model"]  # official files, checked by hash
    state = {}
    for k, v in read("fastpitch").items():
        for a, b in (("encoder.encoder.", "encoder."), ("decoder.decoder.transformer_block.", "decoder."), ("decoder.decoder.postnet.", "postnet."), ("pos_encoder.pe", "pe")):
            k = b + k[len(a):] if k.startswith(a) else k
        for n in ("norm_1", "norm_2"):
            k = k.replace("_predictor.proj.", "_predictor.linear_layer.").replace(f"{n}.gamma", f"{n}.weight").replace(f"{n}.beta", f"{n}.bias")
        if not k.startswith("aligner."):
            state[k] = v.reshape(-1) if "predictor.norm" in k else v
    g = {k.removeprefix("model_g."): v for k, v in read("hifigan").items() if k.startswith("model_g.")}
    for k, v in g.items():
        if k.endswith("weight_g"):
            w = g[k[:-1] + "v"]
            state["vocoder." + k[:-2]] = w * (v / w.norm(dim=(1, 2), keepdim=True))  # weight normalisation, worked out once
        elif not k.endswith("weight_v"):
            state["vocoder." + k] = v
    model.load_state_dict(state)
    return model, config


def shrink(path: Path) -> None:
    """Stores large weights with 8 bits (one scale for each output channel) and the others with 16. They become 32 bits again when loaded."""
    import onnx
    from onnx import TensorProto, helper, numpy_helper
    m = onnx.load(path)
    casts = []
    for t in list(m.graph.initializer):
        if t.data_type != TensorProto.FLOAT or np.prod(t.dims) <= 64:
            continue
        value, name = numpy_helper.to_array(t), t.name
        if value.ndim > 1 and value.size > 50_000 and "vocoder" not in name and value.shape != (1, 512, 5000):
            axis = 1 if value.ndim == 2 else 0  # one scale per output channel
            scale = np.abs(value).max(axis=tuple(i for i in range(value.ndim) if i != axis), keepdims=True).astype(np.float32) / 127
            scale[scale == 0] = 1
            m.graph.initializer.append(numpy_helper.from_array(scale, name + "_scale"))
            t.CopyFrom(numpy_helper.from_array(np.round(value / scale).astype(np.int8), name + "_8"))
            casts += [helper.make_node("Cast", [name + "_8"], [name + "_f"], to=TensorProto.FLOAT), helper.make_node("Mul", [name + "_f", name + "_scale"], [name])]
        else:
            t.CopyFrom(numpy_helper.from_array(value.astype(np.float16), name + "_16"))
            casts.append(helper.make_node("Cast", [name + "_16"], [name], to=TensorProto.FLOAT))
    nodes = casts + list(m.graph.node)
    del m.graph.node[:]
    m.graph.node.extend(nodes)
    onnx.checker.check_model(m)
    onnx.save(m, path)


def main(folder: Path) -> None:
    model, config = load(folder)
    c = config["characters"]
    symbols = [c["pad"], *c["punctuations"], *c["characters"], c["blank"]]
    if len(symbols) != config["model_args"]["num_chars"]:
        raise SystemExit("The character table does not fit the model.")
    TARGET.mkdir(parents=True, exist_ok=True)
    path = TARGET / "tamil.onnx"
    with torch.no_grad():
        torch.onnx.export(model, (torch.randint(20, 60, (1, 40)), torch.tensor([0]), torch.tensor([1.0])), str(path), dynamo=False, opset_version=17, do_constant_folding=True,
                          input_names=["ids", "sid", "length_scale"], output_names=["audio"], dynamic_axes={"ids": {1: "characters"}, "audio": {0: "samples"}})
    shrink(path)
    table = {s: i for i, s in enumerate(symbols)}  # a later duplicate wins, as in the original
    (TARGET / "tamil.json").write_text(json.dumps({"sample_rate": config["audio"]["sample_rate"], "speakers": {"female": 0, "male": 1}, "symbols": table}, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\n")
    print(LICENCE_NOTE, path, path.stat().st_size)


if __name__ == "__main__":
    main(Path(sys.argv[1]))
