"""Build F16 GGML from efwkjn/whisper-ja-760M or whisper-ja-51M (requires NumPy).

Usage: python tools/convert_whisper_ja_760m.py HF_SNAPSHOT mel_filters.npz OUTPUT.bin
Then use whisper.cpp's whisper-quantize INPUT.bin OUTPUT-q4_0.bin q4_0.
"""

import argparse
import json
import struct
from pathlib import Path

import numpy as np

VOCAB_SIZE = 51866
PRUNED = b"[YOGURT_PRUNED]"
LAYERS = {
    "self_attn": "attn", "encoder_attn": "cross_attn",
    "self_attn_layer_norm": "attn_ln", "encoder_attn_layer_norm": "cross_attn_ln",
    "fc1": "mlp.0", "fc2": "mlp.2", "final_layer_norm": "mlp_ln",
    "q_proj": "query", "k_proj": "key", "v_proj": "value", "out_proj": "out",
}


def tensor_name(source):
    name = source.removeprefix("model.")
    if ".layers." in name:
        return ".".join(LAYERS.get(part, part) for part in name.replace(".layers.", ".blocks.").split("."))
    return name.replace("encoder.layer_norm.", "encoder.ln_post.").replace(
        "decoder.layer_norm.", "decoder.ln.").replace("embed_positions.weight", "positional_embedding").replace(
        "embed_tokens.weight", "token_embedding.weight")


def byte_decoder():
    # Inverse of Whisper's byte-level BPE encoding.
    visible = list(range(33, 127)) + list(range(161, 173)) + list(range(174, 256))
    hidden = [i for i in range(256) if i not in visible]
    return {**{chr(i): i for i in visible}, **{chr(256 + n): i for n, i in enumerate(hidden)}}


def convert(source, filters, dest):
    config = json.loads((source / "config.json").read_text())
    generation = json.loads((source / "generation_config.json").read_text())
    mapping = np.loadtxt(source / "mapping.txt", dtype=np.int32)
    assert len(mapping) == config["vocab_size"] == 10240 and np.all(np.diff(mapping) > 0)
    # The dense v3 layout must match whisper.cpp's built-in task and timestamp IDs.
    assert mapping[generation["eos_token_id"]] == 50257
    assert mapping[generation["lang_to_id"]["<|ja|>"]] == 50266
    assert mapping[generation["task_to_id"]["transcribe"]] == 50360
    np.testing.assert_array_equal(mapping[generation["no_timestamps_token_id"] + 1:], np.arange(50365, VOCAB_SIZE))
    vocab = json.loads((source / "vocab.json").read_text())
    assert len(vocab) == generation["eos_token_id"] == 8631
    tokens = [PRUNED] * 50257
    decoder = byte_decoder()
    for token, compact_id in vocab.items():
        tokens[mapping[compact_id]] = bytes(decoder[c] for c in token)
    weights = source / "model.safetensors"
    with weights.open("rb") as stream:
        header_len, = struct.unpack("<Q", stream.read(8))
        tensors = json.loads(stream.read(header_len))
    tensors.pop("__metadata__", None)
    with dest.open("wb") as out:
        def integers(*values):
            out.write(struct.pack(f"<{len(values)}i", *values))

        integers(0x67676D6C, VOCAB_SIZE, config["max_source_positions"], config["d_model"],
                 config["encoder_attention_heads"], config["encoder_layers"], config["max_target_positions"],
                 config["d_model"], config["decoder_attention_heads"], config["decoder_layers"], config["num_mel_bins"], 1)
        with np.load(filters) as data:
            mel = data[f"mel_{config['num_mel_bins']}"].astype("<f4")
            integers(*mel.shape)
            mel.tofile(out)
        integers(len(tokens))
        for token in tokens:
            integers(len(token))
            out.write(token)
        for source_name, meta in tensors.items():
            assert source_name.startswith("model.") and meta["dtype"] == "F16", source_name
            name = tensor_name(source_name)
            data = np.memmap(weights, dtype="<f2", mode="r", shape=tuple(meta["shape"]),
                             offset=8 + header_len + meta["data_offsets"][0])
            if name == "decoder.token_embedding.weight":
                expanded = np.zeros((VOCAB_SIZE, data.shape[1]), dtype="<f2")
                expanded[mapping] = data
                np.testing.assert_array_equal(expanded[mapping], data)
                data = expanded
            if name in {"encoder.conv1.bias", "encoder.conv2.bias"}:
                data = data.reshape(-1, 1)
            fp32 = data.ndim == 1 or name.endswith("positional_embedding") or name in {"encoder.conv1.bias", "encoder.conv2.bias"}
            integers(data.ndim, len(name), 0 if fp32 else 1, *reversed(data.shape))
            out.write(name.encode("ascii"))
            data.astype("<f4" if fp32 else "<f2", copy=False).tofile(out)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for argument in ("source", "filters", "output"):
        parser.add_argument(argument, type=Path)
    args = parser.parse_args()
    convert(args.source, args.filters, args.output)
