#!/usr/bin/env python3
"""Exports FireRedVAD (non-streaming 16 kHz DFSMN) weights and CMVN stats for the app's Kotlin port.

Reads the ONNX graph (`app/src/test/resources/vad/fireredvad_vad.onnx`) and Kaldi binary CMVN
(`app/src/test/resources/vad/firered_cmvn.ark`) without requiring the `onnx` Python package,
and writes `app/src/main/assets/vad/firered_vad_16k.bin` as:

    - CMVN means [80] and inverse stds [80] as little-endian float32 (640 bytes)
    - Model weights (588,417 elements) as little-endian float16 (1,176,834 bytes),
      with Linear matrices transposed to [out, in] row-major for contiguous dot products:
        fc1.weight [256, 80], fc1.bias [256]
        fc2.weight [128, 256], fc2.bias [128]
        fsmn1.lookback [128, 20], fsmn1.lookahead [128, 20]
        for each of 7 DFSMN blocks (fsmns.0 .. fsmns.6):
            fc1.weight [256, 128], fc1.bias [256]
            fc2.weight [128, 256]
            lookback [128, 20], lookahead [128, 20]
        dnns.0.weight [256, 128], dnns.0.bias [256]
        out.weight [1, 256], out.bias [1]
"""
import math
import struct
import sys
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parent.parent
MODEL = ROOT / "app/src/test/resources/vad/fireredvad_vad.onnx"
CMVN = ROOT / "app/src/test/resources/vad/firered_cmvn.ark"
OUT = ROOT / "app/src/main/assets/vad/firered_vad_16k.bin"


def read_varint(buf: bytes, pos: int):
    res, shift = 0, 0
    while True:
        b = buf[pos]
        pos += 1
        res |= (b & 0x7F) << shift
        if not (b & 0x80):
            return res, pos
        shift += 7


def parse_msg(buf: bytes):
    pos, n = 0, len(buf)
    fields = {}
    while pos < n:
        tag, pos = read_varint(buf, pos)
        fn, wt = tag >> 3, tag & 7
        if wt == 0:
            val, pos = read_varint(buf, pos)
        elif wt == 1:
            val = buf[pos : pos + 8]
            pos += 8
        elif wt == 2:
            ln, pos = read_varint(buf, pos)
            val = buf[pos : pos + ln]
            pos += ln
        elif wt == 5:
            val = buf[pos : pos + 4]
            pos += 4
        else:
            raise ValueError(f"Unexpected wire type {wt}")
        fields.setdefault(fn, []).append(val)
    return fields


def load_onnx_tensors(path: Path):
    model = parse_msg(path.read_bytes())
    graph = parse_msg(model[7][0])
    tensors = {}
    for init in graph.get(5, []):
        m = parse_msg(init)
        name = m[8][0].decode()
        dims = tuple(m.get(1, []))
        dtype = m.get(2, [0])[0]
        assert dtype == 1, f"{name}: expected float32 (1), got {dtype}"
        if 9 in m:
            arr = np.frombuffer(m[9][0], dtype="<f4").reshape(dims)
        else:
            raw = b"".join(m.get(4, []))
            arr = np.frombuffer(raw, dtype="<f4").reshape(dims)
        tensors[name] = arr.copy()
    # Map each MatMul's weight tensor by its node output path so we don't depend on onnx::MatMul_NNN ids.
    by_output = {}
    for node in graph.get(1, []):
        m = parse_msg(node)
        op = m[4][0].decode()
        if op == "MatMul":
            ins = [x.decode() for x in m.get(1, [])]
            outs = [x.decode() for x in m.get(2, [])]
            if ins[1] in tensors:
                by_output[outs[0]] = tensors[ins[1]]
    return tensors, by_output


def load_cmvn(path: Path):
    raw = path.read_bytes()
    idx = raw.find(b"\x00B")
    assert idx >= 0, "not a Kaldi binary matrix"
    pos = idx + 2
    kind = raw[pos : pos + 3]
    pos += 3
    assert raw[pos] == 4
    rows = struct.unpack("<i", raw[pos + 1 : pos + 5])[0]
    pos += 5
    assert raw[pos] == 4
    cols = struct.unpack("<i", raw[pos + 1 : pos + 5])[0]
    pos += 5
    assert rows == 2 and cols == 81, f"unexpected CMVN shape ({rows}, {cols})"
    fmt = "<f8" if kind.startswith(b"DM") else "<f4"
    mat = np.frombuffer(raw[pos:], dtype=fmt, count=rows * cols).reshape(rows, cols)
    count = float(mat[0, 80])
    means = np.empty(80, dtype="<f4")
    istds = np.empty(80, dtype="<f4")
    for d in range(80):
        mean = float(mat[0, d]) / count
        var = max((float(mat[1, d]) / count) - mean * mean, 1e-20)
        means[d] = mean
        istds[d] = 1.0 / math.sqrt(var)
    return means, istds


def main():
    tensors, matmuls = load_onnx_tensors(MODEL)
    means, istds = load_cmvn(CMVN)

    parts = []

    def add_linear(matmul_out: str, in_dim: int, out_dim: int, bias_name: str | None = None):
        w = matmuls[matmul_out]
        assert w.shape == (in_dim, out_dim), f"{matmul_out}: {w.shape} != {(in_dim, out_dim)}"
        # Store transposed as [out_dim, in_dim] row-major for contiguous dot products.
        parts.append(np.ascontiguousarray(w.T, dtype="<f2").ravel())
        if bias_name is not None:
            b = tensors[bias_name]
            assert b.shape == (out_dim,), f"{bias_name}: {b.shape} != {(out_dim,)}"
            parts.append(b.astype("<f2").ravel())

    def add_fsmn(prefix: str):
        for kind in ("lookback_filter", "lookahead_filter"):
            w = tensors[f"{prefix}.{kind}.weight"]
            assert w.shape == (128, 1, 20), f"{prefix}.{kind}: {w.shape}"
            parts.append(w.reshape(128, 20).astype("<f2").ravel())

    add_linear("/m/dfsmn/fc1/fc1.0/MatMul_output_0", 80, 256, "m.dfsmn.fc1.0.bias")
    add_linear("/m/dfsmn/fc2/fc2.0/MatMul_output_0", 256, 128, "m.dfsmn.fc2.0.bias")
    add_fsmn("m.dfsmn.fsmn1")
    for i in range(7):
        add_linear(f"/m/dfsmn/fsmns.{i}/fc1/fc1.0/MatMul_output_0", 128, 256, f"m.dfsmn.fsmns.{i}.fc1.0.bias")
        add_linear(f"/m/dfsmn/fsmns.{i}/fc2/MatMul_output_0", 256, 128, None)
        add_fsmn(f"m.dfsmn.fsmns.{i}.fsmn")
    add_linear("/m/dfsmn/dnns/dnns.0/MatMul_output_0", 128, 256, "m.dfsmn.dnns.0.bias")
    add_linear("/m/out/MatMul_output_0", 256, 1, "m.out.bias")

    weights_f16 = np.concatenate(parts)
    assert weights_f16.size == 588417, f"unexpected count {weights_f16.size}"
    cmvn_f32 = np.concatenate([means, istds]).astype("<f4")
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_bytes(cmvn_f32.tobytes() + weights_f16.tobytes())
    print(f"{OUT.relative_to(ROOT)}: {cmvn_f32.size} f32 CMVN + {weights_f16.size} f16 weights = {OUT.stat().st_size} bytes")


if __name__ == "__main__":
    sys.exit(main())
