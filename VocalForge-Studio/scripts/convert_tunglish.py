"""
Developer tool: makes models/indic-tamil/tunglish_*.onnx from IndicXlit, AI4Bharat's model that writes Roman letters in Indian scripts
(MIT licence). Only Tamil is kept. Not needed to use VocalForge.

    1. Download https://github.com/AI4Bharat/IndicXlit/releases/download/v1.0/indicxlit-en-indic-v1.0.zip and extract it.
    2. pip install torch onnx onnxscript
    3. python scripts/convert_tunglish.py EXTRACTED_FOLDER
"""
import json
import math
import sys
from pathlib import Path

import torch
import torch.nn.functional as F
from convert_tamil import TARGET, shrink
from torch import nn


class Attention(nn.Module):
    def __init__(self, c, heads):
        super().__init__()
        self.heads, self.k_proj, self.v_proj, self.q_proj, self.out_proj = heads, nn.Linear(c, c), nn.Linear(c, c), nn.Linear(c, c), nn.Linear(c, c)

    def forward(self, x, memory, mask=None):
        split = lambda t: t.reshape(t.shape[0], -1, self.heads, t.shape[-1] // self.heads).transpose(1, 2)
        q, k, v = split(self.q_proj(x)), split(self.k_proj(memory)), split(self.v_proj(memory))
        w = q @ k.transpose(2, 3) / math.sqrt(q.shape[-1])
        w = torch.softmax(w if mask is None else w + mask, -1)
        return self.out_proj((w @ v).transpose(1, 2).reshape(x.shape))


class Layer(nn.Module):
    def __init__(self, c, h, heads, decoder):
        super().__init__()
        self.self_attn, self.self_attn_layer_norm, self.fc1, self.fc2, self.final_layer_norm = Attention(c, heads), nn.LayerNorm(c), nn.Linear(c, h), nn.Linear(h, c), nn.LayerNorm(c)
        if decoder:
            self.encoder_attn, self.encoder_attn_layer_norm = Attention(c, heads), nn.LayerNorm(c)

    def forward(self, x, memory=None, mask=None):
        y = self.self_attn_layer_norm(x)
        x = x + self.self_attn(y, y, mask)
        if memory is not None:
            x = x + self.encoder_attn(self.encoder_attn_layer_norm(x), memory)
        return x + self.fc2(F.gelu(self.fc1(self.final_layer_norm(x))))


class Side(nn.Module):
    def __init__(self, vocabulary, c, h, heads, layers, decoder):
        super().__init__()
        self.embed_tokens, self.layernorm_embedding, self.layer_norm = nn.Embedding(vocabulary, c), nn.LayerNorm(c), nn.LayerNorm(c)
        self.layers = nn.ModuleList(Layer(c, h, heads, decoder) for _ in range(layers))
        if decoder:
            self.output_projection = nn.Linear(c, vocabulary, bias=False)
        angle = torch.arange(130)[:, None] * torch.exp(torch.arange(c // 2) * -(math.log(10000) / (c // 2 - 1)))[None]
        self.register_buffer("positions", torch.cat([torch.sin(angle), torch.cos(angle)], 1)[2:], persistent=False)  # fairseq counts from 2

    def embed(self, ids):
        return self.layernorm_embedding(self.embed_tokens(ids) * math.sqrt(self.positions.shape[1]) + self.positions[: ids.shape[1]])


class Encoder(Side):
    def forward(self, ids):
        x = self.embed(ids)
        for layer in self.layers:
            x = layer(x)
        return self.layer_norm(x)


class Decoder(Side):
    def forward(self, ids, memory):
        n = ids.shape[1]
        mask = torch.triu(torch.full((128, 128), -1e4), 1)[:n, :n]
        x = self.embed(ids)
        for layer in self.layers:
            x = layer(x, memory, mask)
        return torch.log_softmax(self.output_projection(self.layer_norm(x[:, -1])), -1)


def main(folder: Path) -> None:
    saved = torch.load(folder / "transformer" / "indicxlit.pt", map_location="cpu", weights_only=False)
    a, state = saved["args"] or saved["cfg"]["model"], saved["model"]
    read = lambda n: [line.split()[0] for line in (folder / "corpus-bin" / n).read_text(encoding="utf-8").splitlines()]
    languages = "en as bn brx gom gu hi kn ks mai ml mni mr ne or pa sa sd si ta te ur".split()  # the order in the authors' lang_list.txt
    tables = [["<s>", "<pad>", "</s>", "<unk>", *read(n), *(f"__{x}__" for x in languages)] for n in ("dict.en.txt", "dict.ta.txt")]
    sides = {}
    for name, cls, table in (("encoder", Encoder, tables[0]), ("decoder", Decoder, tables[1])):
        weights = {k[len(name) + 1:]: v for k, v in state.items() if k.startswith(name + ".") and not k.endswith((".version", "_float_tensor"))}
        sides[name] = cls(len(table), a.encoder_embed_dim, a.encoder_ffn_embed_dim, a.encoder_attention_heads, a.encoder_layers, name == "decoder").eval()
        sides[name].load_state_dict(weights)
    ids = torch.randint(4, 20, (2, 7))
    with torch.no_grad():
        memory = sides["encoder"](ids)
        for name, args, inputs in (("encoder", (ids,), ["ids"]), ("decoder", (ids[:, :5], memory), ["ids", "memory"])):
            path = TARGET / f"tunglish_{name}.onnx"
            torch.onnx.export(sides[name], args, str(path), dynamo=False, opset_version=17, input_names=inputs, output_names=["out"], dynamic_axes={i: {0: "words", 1: i + "_length"} for i in inputs})
            shrink(path)
            print(path, path.stat().st_size)
    keep = {i: s for i, s in enumerate(tables[1]) if "\u0b80" <= s <= "\u0bff"}
    (TARGET / "tunglish.json").write_text(json.dumps({"roman": {s: i for i, s in enumerate(tables[0]) if len(s) == 1}, "language": tables[0].index("__ta__"), "tamil": keep, "end": 2}, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
