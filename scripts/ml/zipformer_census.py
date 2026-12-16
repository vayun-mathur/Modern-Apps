#!/usr/bin/env python3
"""Stage-B census & .maml tensor inventory generator for the Rewind Zipformer port.

Inspects the pinned sherpa-onnx streaming Zipformer en-20M INT8 exports
(`encoder.int8.onnx`, `decoder.onnx`, `joiner.int8.onnx`), classifies every ONNX
node (weight-bearing ops, foldable quant/shape scaffolding, runtime forward ops)
and every initializer with zero unaccounted entries, and emits the ordered `.maml`
tensor inventory that Stage B/C (`maml_convert.py` + `nets::zipformer`) consume.

Usage:
  /tmp/rewind-venv/bin/python scripts/ml/zipformer_census.py /tmp/rewind-models/encoder.int8.onnx
  /tmp/rewind-venv/bin/python scripts/ml/zipformer_census.py --model-dir /tmp/rewind-models
  /tmp/rewind-venv/bin/python scripts/ml/zipformer_census.py --model-dir /tmp/rewind-models \
      --emit-inventory scripts/ml/zipformer_inventory.json
  /tmp/rewind-venv/bin/python scripts/ml/zipformer_census.py --model-dir /tmp/rewind-models \
      --check-inventory scripts/ml/zipformer_inventory.json
"""

import argparse
from collections import Counter, defaultdict
import hashlib
import json
import os
import sys

import numpy as np
import onnx
from onnx import numpy_helper

# Container layout constants mirroring `scripts/ml/maml_convert.py`.
HEADER_BYTES = 64
TENSOR_ENTRY_BYTES = 32
ALIGNMENT = 16

# Architecture constants pinned from the sherpa-onnx Zipformer en-20M export.
STACK_DOWNSAMPLES = (1, 2, 4, 8, 2)
STACK_LEFT_CONTEXT = (64, 32, 16, 8, 32)
LAYERS_PER_STACK = 2
STEM_OUT_FRAMES = 16  # T=39 -> conv.0 (37) -> conv.3 s=2 (18) -> conv.6 s=1 (16)
PE_CENTER = 4999
D_MODEL = 256
FFN_DIM = 768
ATTN_HEADS = 8
POS_HEAD_DIM = 4
QUERY_HEAD_DIM = 24
VALUE_HEAD_DIM = 12
CNN_KERNEL = 31
ENCODER_OUT_DIM = 512
VOCAB_SIZE = 500
CONTEXT_SIZE = 2

# Proposed graph IDs (next free IDs after `modnet = 27` in `weights.rs` / `maml_convert.py`).
PROPOSED_GRAPH_IDS = {
    "zipformer_encoder": 28,
    "zipformer_decoder": 29,
    "zipformer_joiner": 30,
}


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def align_up(n, alignment=ALIGNMENT):
    return (n + alignment - 1) & ~(alignment - 1)


def maml_tensor_bytes(shape, dtype):
    elems = 1
    for d in shape:
        elems *= d
    if dtype == "f16":
        return elems * 2
    if dtype == "i8":
        return elems
    raise ValueError(f"unsupported dtype: {dtype}")


def estimated_maml_bytes(tensors):
    data = 0
    for t in tensors:
        data = align_up(data + maml_tensor_bytes(t["maml_shape"], t["maml_dtype"]))
    return HEADER_BYTES + len(tensors) * TENSOR_ENTRY_BYTES + data


def shape_of_vi(vi):
    return [d.dim_param if d.dim_param else d.dim_value for d in vi.type.tensor_type.shape.dim]


def dtype_name(dt):
    return onnx.TensorProto.DataType.Name(dt)


def per_channel_int8_cosine(weight):
    flat = weight.reshape(weight.shape[0], -1).astype(np.float64)
    amax = np.max(np.abs(flat), axis=1)
    scale = np.where(amax > 0, amax / 127.0, 1.0)
    q = np.clip(np.round(flat / scale[:, None]), -127, 127)
    recon = q * np.float16(scale).astype(np.float64)[:, None]
    denom = float(np.linalg.norm(flat) * np.linalg.norm(recon))
    return float(np.sum(flat * recon) / denom) if denom > 0 else 1.0


def basic_census(path):
    model = onnx.load(path)
    g = model.graph
    ops = Counter(node.op_type for node in g.node)
    init_dtypes = Counter(dtype_name(i.data_type) for i in g.initializer)
    return {
        "file": os.path.basename(path),
        "sha256": sha256_file(path),
        "bytes": os.path.getsize(path),
        "ir_version": model.ir_version,
        "metadata": {kv.key: kv.value for kv in model.metadata_props},
        "inputs": [
            {
                "name": vi.name,
                "dtype": dtype_name(vi.type.tensor_type.elem_type),
                "shape": shape_of_vi(vi),
            }
            for vi in g.input
        ],
        "outputs": [
            {
                "name": vi.name,
                "dtype": dtype_name(vi.type.tensor_type.elem_type),
                "shape": shape_of_vi(vi),
            }
            for vi in g.output
        ],
        "node_count": len(g.node),
        "initializer_count": len(g.initializer),
        "initializer_dtypes": dict(sorted(init_dtypes.items())),
        "ops": dict(ops.most_common()),
    }


def classify_encoder_nodes(model):
    """Classify every single node of `encoder.int8.onnx` into disjoint semantic buckets."""
    g = model.graph
    inits = {i.name: numpy_helper.to_array(i) for i in g.initializer}
    val_kind = {}
    for vi in g.input:
        val_kind[vi.name] = "int_len" if vi.name.startswith("cached_len_") else "float"
    for name, arr in inits.items():
        val_kind[name] = "int_shape" if arr.dtype in (np.int64, np.int32) else "weight"

    bucket_counts = Counter()
    bucket_ops = defaultdict(Counter)
    for n in g.node:
        op = n.op_type
        in_kinds = [val_kind.get(i, "?") for i in n.input]

        if op == "DynamicQuantizeLinear":
            cat = "fold_quant_scaffolding"
            val_kind[n.output[0]] = "quant"
            val_kind[n.output[1]] = "q_scale"
            val_kind[n.output[2]] = "quant"
        elif op == "MatMulInteger":
            cat = "weight_linear_int8"
            val_kind[n.output[0]] = "q_acc"
        elif op == "Cast" and in_kinds == ["q_acc"]:
            cat = "fold_quant_scaffolding"
            val_kind[n.output[0]] = "q_acc_f"
        elif op == "Mul" and ("q_scale" in in_kinds or "q_acc_f" in in_kinds):
            cat = "fold_quant_scaffolding"
            val_kind[n.output[0]] = (
                "q_scale" if "q_scale" in in_kinds and "q_acc_f" not in in_kinds else "float"
            )
        elif op == "Conv":
            cat = "weight_conv"
            val_kind[n.output[0]] = "float"
        elif op in ("Shape", "Div", "Neg"):
            cat = "fold_shape_scaffolding"
            val_kind[n.output[0]] = "int_shape"
        elif op in ("Range", "Tile", "Equal", "Where"):
            cat = "fold_shape_or_index_scaffolding"
            val_kind[n.output[0]] = "int_shape"
        elif op == "Gather":
            if in_kinds[0] == "int_shape":
                cat = "fold_shape_scaffolding"
                val_kind[n.output[0]] = "int_shape"
            else:
                cat = "runtime_cache_routing"
                val_kind[n.output[0]] = in_kinds[0]
        elif op == "Unsqueeze":
            if in_kinds[0] == "int_shape":
                cat = "fold_shape_scaffolding"
                val_kind[n.output[0]] = "int_shape"
            elif in_kinds[0] == "int_len":
                cat = "runtime_pooling_or_cache_len"
                val_kind[n.output[0]] = "int_len"
            else:
                cat = "runtime_layout_or_cache"
                val_kind[n.output[0]] = "float"
        elif op == "Concat":
            if all(k == "int_shape" for k in in_kinds):
                cat = "fold_shape_scaffolding"
                val_kind[n.output[0]] = "int_shape"
            elif all(k == "int_len" for k in in_kinds):
                cat = "runtime_cache_routing"
                val_kind[n.output[0]] = "int_len"
            else:
                cat = "runtime_cache_routing"
                val_kind[n.output[0]] = "float"
        elif op == "Reshape":
            if in_kinds[0] == "int_shape":
                cat = "fold_shape_scaffolding"
                val_kind[n.output[0]] = "int_shape"
            else:
                cat = "fold_layout_reshape_transpose"
                val_kind[n.output[0]] = "float"
        elif op == "Transpose":
            cat = "fold_layout_reshape_transpose"
            val_kind[n.output[0]] = "float"
        elif op in ("Cast", "CumSum", "Reciprocal"):
            cat = "runtime_pooling_avg"
            val_kind[n.output[0]] = "float"
        elif op == "Add":
            if all(k == "int_shape" for k in in_kinds):
                cat = "fold_shape_or_index_scaffolding"
                val_kind[n.output[0]] = "int_shape"
            elif "int_len" in in_kinds:
                cat = "runtime_pooling_or_cache_len"
                val_kind[n.output[0]] = "int_len"
            elif any(i in inits and inits[i].ndim == 1 for i in n.input):
                cat = "weight_linear_bias"
                val_kind[n.output[0]] = "float"
            elif any(i in inits and inits[i].ndim == 3 for i in n.input):
                cat = "weight_upsample_bias"
                val_kind[n.output[0]] = "float"
            elif any(i in inits and inits[i].size == 1 for i in n.input):
                cat = "weight_basicnorm_eps"
                val_kind[n.output[0]] = "float"
            else:
                cat = "runtime_residual_or_attn_add"
                val_kind[n.output[0]] = "float"
        elif op == "Sub":
            if all(k == "int_shape" for k in in_kinds):
                cat = "fold_shape_or_index_scaffolding"
                val_kind[n.output[0]] = "int_shape"
            elif any(i in inits and float(inits[i]) == 1.0 for i in n.input):
                cat = "runtime_activation_doubleswish"
                val_kind[n.output[0]] = "float"
            else:
                cat = "runtime_bypass_math"
                val_kind[n.output[0]] = "float"
        elif op == "Mul":
            if all(k == "int_shape" for k in in_kinds):
                cat = "fold_shape_scaffolding"
                val_kind[n.output[0]] = "int_shape"
            elif any(i in inits and inits[i].shape == (D_MODEL,) for i in n.input):
                cat = "weight_downsample_query"
                val_kind[n.output[0]] = "float"
            elif any(i in inits and inits[i].size == 1 for i in n.input):
                cat = "weight_bypass_or_combiner_scale"
                val_kind[n.output[0]] = "float"
            else:
                cat = "runtime_elementwise_act_norm_pool"
                val_kind[n.output[0]] = "float"
        elif op == "Slice":
            if n.input[0] == "onnx::Slice_459":
                cat = "fold_static_pe_slice"
                val_kind[n.output[0]] = "float"
            else:
                cat = "runtime_slice_qkv_or_cache"
                val_kind[n.output[0]] = "float"
        elif op in ("MatMul", "Softmax", "GatherElements"):
            cat = "runtime_attn_or_downsample_core"
            val_kind[n.output[0]] = "float"
        elif op in ("Sigmoid", "Split"):
            cat = "runtime_activation_doubleswish_or_glu"
            for o in n.output:
                val_kind[o] = "float"
        elif op in ("ReduceMean", "Pow"):
            cat = "runtime_basicnorm_math"
            val_kind[n.output[0]] = "float"
        elif op == "ReduceSum":
            cat = "runtime_downsample_pool"
            val_kind[n.output[0]] = "float"
        elif op == "Expand":
            cat = "runtime_upsample_expand"
            val_kind[n.output[0]] = "float"
        else:
            raise AssertionError(f"Unclassified ONNX op in encoder: {op} ({n.name})")

        bucket_counts[cat] += 1
        bucket_ops[cat][op] += 1

    assert sum(bucket_counts.values()) == len(g.node)
    return {
        cat: {"count": cnt, "ops": dict(sorted(bucket_ops[cat].items()))}
        for cat, cnt in bucket_counts.most_common()
    }


def _find_mmi_bias(node, inits, consumers):
    """Follow `MatMulInteger -> Cast -> Mul -> Add(1D f32 init)` to locate optional bias."""
    cast_nodes = consumers[node.output[0]]
    assert len(cast_nodes) == 1 and cast_nodes[0].op_type == "Cast", node.name
    mul_nodes = consumers[cast_nodes[0].output[0]]
    assert len(mul_nodes) == 1 and mul_nodes[0].op_type == "Mul", node.name
    for cn in consumers[mul_nodes[0].output[0]]:
        if cn.op_type == "Add":
            for inp in cn.input:
                if inp in inits and inits[inp].dtype == np.float32 and inits[inp].ndim == 1:
                    return inp, cn.name
    return None, None


def build_encoder_inventory(path):
    """Extract the exact 525-tensor ordered `.maml` table for `zipformer_encoder`."""
    model = onnx.load(path)
    g = model.graph
    inits = {i.name: numpy_helper.to_array(i) for i in g.initializer}
    consumers = defaultdict(list)
    for n in g.node:
        for inp in n.input:
            consumers[inp].append(n)
    by_name = {n.name: n for n in g.node}

    accounted_inits = set()

    # 1. Integer shape/index scaffolding initializers (all 51 int64/int32).
    shape_inits = sorted(k for k, a in inits.items() if a.dtype in (np.int64, np.int32))
    assert len(shape_inits) == 51, len(shape_inits)
    accounted_inits.update(shape_inits)

    # 2. Hardcoded activation/norm scalar constants (`1.0` DoubleSwish, `-0.5` BasicNorm Pow).
    assert float(inits["ortshared_5_1_0"]) == 1.0
    assert float(inits["ortshared_4_1_0"]) == -0.5
    accounted_inits.update(["ortshared_5_1_0", "ortshared_4_1_0"])

    # 3. Pre-index key weighted node families in topological order.
    mmi_nodes = [n for n in g.node if n.op_type == "MatMulInteger"]
    conv_nodes = [n for n in g.node if n.op_type == "Conv"]
    assert len(mmi_nodes) == 122, len(mmi_nodes)
    assert len(conv_nodes) == 63, len(conv_nodes)

    # Verify every MatMulInteger is symmetric int8 (zp == 0) with scalar f32 scale.
    scale_min, scale_max, max_scale_fp16_rel = float("inf"), 0.0, 0.0
    for n in mmi_nodes:
        w_name, zp_name = n.input[1], n.input[3]
        s_name = w_name.replace("_quantized", "_scale")
        assert inits[w_name].dtype == np.int8, w_name
        assert inits[zp_name].dtype == np.int8 and int(inits[zp_name]) == 0, zp_name
        s = float(inits[s_name])
        scale_min = min(scale_min, s)
        scale_max = max(scale_max, s)
        max_scale_fp16_rel = max(max_scale_fp16_rel, abs(float(np.float16(s)) - s) / abs(s))

    def mmi_by_name(node_name):
        n = by_name[node_name]
        assert n.op_type == "MatMulInteger", node_name
        return n

    def conv_by_name(node_name):
        n = by_name[node_name]
        assert n.op_type == "Conv", node_name
        return n

    def scalar_init_of(node_name):
        n = by_name[node_name]
        found = [i for i in n.input if i in inits and inits[i].size == 1]
        assert len(found) == 1, f"{node_name}: {found}"
        accounted_inits.add(found[0])
        return found[0], float(inits[found[0]])

    def tensor_init_of(node_name):
        n = by_name[node_name]
        found = [i for i in n.input if i in inits]
        assert len(found) == 1, f"{node_name}: {found}"
        accounted_inits.add(found[0])
        return found[0], inits[found[0]]

    tensors = []

    def add_tensor(slot, maml_shape, maml_dtype, source_node, source_inits, transform, notes=""):
        tensors.append(
            {
                "index": len(tensors),
                "slot": slot,
                "maml_shape": list(maml_shape),
                "maml_dtype": maml_dtype,
                "bytes": maml_tensor_bytes(maml_shape, maml_dtype),
                "source_node": source_node,
                "source_inits": list(source_inits),
                "transform": transform,
                "notes": notes,
            }
        )

    def emit_mmi_triple(slot, node_name, expect_in, expect_out, expect_biased):
        n = mmi_by_name(node_name)
        w_name, zp_name = n.input[1], n.input[3]
        s_name = w_name.replace("_quantized", "_scale")
        w = inits[w_name]
        assert list(w.shape) == [expect_in, expect_out], f"{node_name}: {list(w.shape)}"
        b_name, b_node = _find_mmi_bias(n, inits, consumers)
        assert (b_name is not None) == expect_biased, f"{node_name}: bias={b_name}"
        accounted_inits.update([w_name, s_name, zp_name])
        if b_name is not None:
            accounted_inits.add(b_name)
        add_tensor(
            f"{slot}.weight",
            [expect_out, expect_in, 1, 1],
            "i8",
            node_name,
            [w_name, zp_name],
            "transpose_to_conv1x1_verbatim_i8",
            "symmetric int8 (zp=0) transposed [in,out]->[out,in,1,1]",
        )
        add_tensor(
            f"{slot}.scale",
            [expect_out],
            "f16",
            node_name,
            [s_name],
            "broadcast_scalar_scale_to_per_channel_f16",
            f"scalar={float(inits[s_name]):.6g}",
        )
        if b_name is not None:
            add_tensor(
                f"{slot}.bias",
                [expect_out],
                "f16",
                b_node,
                [b_name],
                "cast_f32_to_f16",
            )
        else:
            add_tensor(
                f"{slot}.bias",
                [expect_out],
                "f16",
                node_name,
                [],
                "synthesise_zero_bias_f16",
                "bias-free projection; shaders always add bias",
            )

    def emit_fp16_conv_pair(slot, node_name, expect_w_shape, lift_1d=False):
        n = conv_by_name(node_name)
        w_name, b_name = n.input[1], n.input[2]
        w, b = inits[w_name], inits[b_name]
        assert list(w.shape) == list(expect_w_shape), f"{node_name}: {list(w.shape)}"
        assert list(b.shape) == [expect_w_shape[0]]
        accounted_inits.update([w_name, b_name])
        out_shape = (
            [expect_w_shape[0], expect_w_shape[1], 1, expect_w_shape[2]]
            if lift_1d
            else list(expect_w_shape)
        )
        add_tensor(
            f"{slot}.weight",
            out_shape,
            "f16",
            node_name,
            [w_name],
            "lift_1d_to_2d_f16" if lift_1d else "cast_f32_to_f16",
        )
        add_tensor(f"{slot}.bias", [expect_w_shape[0]], "f16", node_name, [b_name], "cast_f32_to_f16")

    pw_worst_cos = 1.0

    def emit_int8_pointwise_triple(slot, node_name, expect_out, expect_in, swap_glu_halves=False):
        nonlocal pw_worst_cos
        n = conv_by_name(node_name)
        w_name, b_name = n.input[1], n.input[2]
        w, b = inits[w_name], inits[b_name]
        assert list(w.shape) == [expect_out, expect_in, 1], f"{node_name}: {list(w.shape)}"
        assert list(b.shape) == [expect_out]
        accounted_inits.update([w_name, b_name])
        pw_worst_cos = min(pw_worst_cos, per_channel_int8_cosine(w))
        w_xform = (
            "swap_glu_halves_lift_1d_quantise_per_channel_i8"
            if swap_glu_halves
            else "lift_1d_quantise_per_channel_i8"
        )
        b_xform = "swap_glu_halves_cast_f32_to_f16" if swap_glu_halves else "cast_f32_to_f16"
        note = "swap [up|gate]->[gate|up] for Builder::gated_activate(Act::Sigmoid)" if swap_glu_halves else ""
        add_tensor(f"{slot}.weight", [expect_out, expect_in, 1, 1], "i8", node_name, [w_name], w_xform, note)
        add_tensor(f"{slot}.scale", [expect_out], "f16", node_name, [w_name], "per_channel_int8_scale_f16")
        add_tensor(f"{slot}.bias", [expect_out], "f16", node_name, [b_name], b_xform, note)

    # --- Section 0: Shared / host-read scalar tables + stem (13 tensors: t0..t12) ---
    add_tensor(
        "basic_norm.ones",
        [D_MODEL],
        "f16",
        "synthesised",
        [],
        "synthesise_ones_f16",
        "shared unity gain for Builder::rms_norm (BasicNorm has no gamma)",
    )

    norm_nodes = ["/norm_final/Add"] + [f"/norm_final_{i}/Add" for i in range(1, 10)]
    norm_inits, norm_vals = zip(*(scalar_init_of(nn) for nn in norm_nodes))
    add_tensor(
        "basic_norm.eps",
        [10],
        "f16",
        "/norm_final*/Add",
        norm_inits,
        "pack_host_read_scalars_f16",
        f"exp(log_eps) per layer, range=[{min(norm_vals):.4f}, {max(norm_vals):.4f}]",
    )

    bypass_nodes = [f"/Mul_{10 + 11 * i}" for i in range(10)]
    bypass_inits, bypass_vals = zip(*(scalar_init_of(bn) for bn in bypass_nodes))
    add_tensor(
        "bypass.scales",
        [10],
        "f16",
        "/Mul_{10,21,...,109}",
        bypass_inits,
        "pack_host_read_scalars_f16",
        f"BypassModule scales per layer, range=[{min(bypass_vals):.4f}, {max(bypass_vals):.4f}]",
    )

    combiner_pairs = [
        ("/out_combiner/Mul", "/out_combiner/Mul_1"),
        ("/out_combiner_1/Mul", "/out_combiner_1/Mul_1"),
        ("/out_combiner_2/Mul", "/out_combiner_2/Mul_1"),
        ("/skip_modules.4/Mul", "/skip_modules.4/Mul_1"),
        ("/out_combiner_3/Mul", "/out_combiner_3/Mul_1"),
    ]
    comb_inits = []
    for a_node, b_node in combiner_pairs:
        a_i, a_v = scalar_init_of(a_node)
        b_i, b_v = scalar_init_of(b_node)
        assert abs((a_v + b_v) - 1.0) < 1e-6, (a_node, a_v, b_v)
        comb_inits.extend([a_i, b_i])
    add_tensor(
        "combiner.scales",
        [5, 2],
        "f16",
        "/out_combiner*/Mul + /skip_modules.4/Mul",
        comb_inits,
        "pack_host_read_scalars_f16",
        "(a, b) combiner pairs for stacks 1..3, skip 1->4, stack 4 (each a+b=1)",
    )

    emit_fp16_conv_pair("stem.conv0", "/encoder_embed/conv/conv.0/Conv", [8, 1, 3, 3])
    emit_fp16_conv_pair("stem.conv3", "/encoder_embed/conv/conv.3/Conv", [32, 8, 3, 3])
    emit_fp16_conv_pair("stem.conv6", "/encoder_embed/conv/conv.6/Conv", [128, 32, 3, 3])
    emit_mmi_triple("stem.out", "/encoder_embed/out/MatMul_quant", 2432, D_MODEL, expect_biased=True)

    # --- Section 1: 5 Zipformer stacks (10 layers * 50 tensors + 4 downsample + 4 upsample) ---
    assert "onnx::Slice_459" in inits and list(inits["onnx::Slice_459"].shape) == [1, 9999, D_MODEL]
    accounted_inits.add("onnx::Slice_459")

    # Attention output projection MatMulInteger node names in topological order (layer 0..9).
    attn_out_nodes = [f"/MatMul_{3 + 5 * i}_quant" for i in range(10)]
    ds_nodes = [None, "/downsample/Mul", "/downsample_1/Mul", "/downsample_2/Mul", "/downsample_3/Mul"]
    us_nodes = [None, "/upsample/Add", "/upsample_1/Add", "/upsample_2/Add", "/upsample_3/Add"]

    for s in range(len(STACK_DOWNSAMPLES)):
        ds = STACK_DOWNSAMPLES[s]
        lctx = STACK_LEFT_CONTEXT[s]
        t_chunk = (STEM_OUT_FRAMES + ds - 1) // ds
        pe_start = PE_CENTER - (t_chunk + lctx) + 1
        pe_end = PE_CENTER + t_chunk
        pe_len = pe_end - pe_start

        if s > 0:
            q_init, q_arr = tensor_init_of(ds_nodes[s])
            assert list(q_arr.shape) == [D_MODEL]
            add_tensor(
                f"stack.{s}.downsample.query",
                [D_MODEL],
                "f16",
                ds_nodes[s],
                [q_init],
                "cast_f32_to_f16",
                f"SimpleDownsample factor={ds}, T={STEM_OUT_FRAMES}->{t_chunk}",
            )

        for l in range(LAYERS_PER_STACK):
            g_idx = s * LAYERS_PER_STACK + l
            suf = "" if g_idx == 0 else f"_{g_idx}"
            c1 = 2 * g_idx
            c2 = 2 * g_idx + 1
            c1_suf = "" if c1 == 0 else f"_{c1}"
            c2_suf = f"_{c2}"
            prefix = f"stack.{s}.layer.{l}"

            emit_mmi_triple(f"{prefix}.ffn1.in_proj", f"/feed_forward1/in_proj{suf}/MatMul_quant", D_MODEL, FFN_DIM, True)
            emit_mmi_triple(f"{prefix}.ffn1.out_proj", f"/feed_forward1/out_proj{suf}/MatMul_quant", FFN_DIM, D_MODEL, True)
            emit_mmi_triple(f"{prefix}.pooling.proj", f"/proj{suf}/MatMul_quant", D_MODEL, D_MODEL, False)
            emit_mmi_triple(f"{prefix}.self_attn.in_proj", f"/in_proj{suf}/MatMul_quant", D_MODEL, 512, True)

            # Fold static `pe[pe_start:pe_end] @ (linear_pos.weight * linear_pos.scale)` into fp16 [8, 4, L].
            lp_name = f"/linear_pos{suf}/MatMul_quant"
            lp = mmi_by_name(lp_name)
            lp_w, lp_zp = lp.input[1], lp.input[3]
            lp_s = lp_w.replace("_quantized", "_scale")
            assert list(inits[lp_w].shape) == [D_MODEL, ATTN_HEADS * POS_HEAD_DIM]
            accounted_inits.update([lp_w, lp_s, lp_zp])
            add_tensor(
                f"{prefix}.self_attn.pos_emb",
                [ATTN_HEADS, POS_HEAD_DIM, pe_len],
                "f16",
                lp_name,
                ["onnx::Slice_459", lp_w, lp_s, lp_zp],
                "fold_pe_linear_pos_fp64_to_f16",
                f"pe[{pe_start}:{pe_end}] @ (W_i8 * scale), transposed to [8,4,{pe_len}]",
            )

            emit_mmi_triple(f"{prefix}.self_attn.out_proj", attn_out_nodes[g_idx], 96, D_MODEL, True)
            emit_int8_pointwise_triple(
                f"{prefix}.conv1.pw1", f"/pointwise_conv1{c1_suf}/Conv", 512, D_MODEL, swap_glu_halves=True
            )
            emit_fp16_conv_pair(
                f"{prefix}.conv1.dw", f"/depthwise_conv{c1_suf}/Conv", [D_MODEL, 1, CNN_KERNEL], lift_1d=True
            )
            emit_int8_pointwise_triple(f"{prefix}.conv1.pw2", f"/pointwise_conv2{c1_suf}/Conv", D_MODEL, D_MODEL)

            emit_mmi_triple(f"{prefix}.ffn2.in_proj", f"/feed_forward2/in_proj{suf}/MatMul_quant", D_MODEL, FFN_DIM, True)
            emit_mmi_triple(f"{prefix}.ffn2.out_proj", f"/feed_forward2/out_proj{suf}/MatMul_quant", FFN_DIM, D_MODEL, True)
            emit_mmi_triple(f"{prefix}.self_attn.in_proj2", f"/in_proj2{suf}/MatMul_quant", D_MODEL, 96, False)
            emit_mmi_triple(f"{prefix}.self_attn.out_proj2", f"/out_proj2{suf}/MatMul_quant", 96, D_MODEL, True)
            emit_int8_pointwise_triple(
                f"{prefix}.conv2.pw1", f"/pointwise_conv1{c2_suf}/Conv", 512, D_MODEL, swap_glu_halves=True
            )
            emit_fp16_conv_pair(
                f"{prefix}.conv2.dw", f"/depthwise_conv{c2_suf}/Conv", [D_MODEL, 1, CNN_KERNEL], lift_1d=True
            )
            emit_int8_pointwise_triple(f"{prefix}.conv2.pw2", f"/pointwise_conv2{c2_suf}/Conv", D_MODEL, D_MODEL)

            emit_mmi_triple(f"{prefix}.ffn3.in_proj", f"/feed_forward3/in_proj{suf}/MatMul_quant", D_MODEL, FFN_DIM, True)
            emit_mmi_triple(f"{prefix}.ffn3.out_proj", f"/feed_forward3/out_proj{suf}/MatMul_quant", FFN_DIM, D_MODEL, True)

        if s > 0:
            ub_init, ub_arr = tensor_init_of(us_nodes[s])
            assert list(ub_arr.shape) == [ds, 1, D_MODEL]
            add_tensor(
                f"stack.{s}.upsample.bias",
                [ds, 1, D_MODEL],
                "f16",
                us_nodes[s],
                [ub_init],
                "cast_f32_to_f16",
                f"SimpleUpsample factor={ds}, T={t_chunk}->{STEM_OUT_FRAMES}",
            )

    # --- Section 2: Output downsample + encoder_proj (4 tensors) ---
    ds_out_init, ds_out_arr = tensor_init_of("/downsample_output/Mul")
    assert list(ds_out_arr.shape) == [D_MODEL]
    add_tensor(
        "downsample_output.query",
        [D_MODEL],
        "f16",
        "/downsample_output/Mul",
        [ds_out_init],
        "cast_f32_to_f16",
        "SimpleDownsample factor=2, T=16->8",
    )
    emit_mmi_triple("encoder_proj", "/encoder_proj/MatMul_quant", D_MODEL, ENCODER_OUT_DIM, expect_biased=True)

    # Assert 100% initializer coverage!
    missing = sorted(set(inits) - accounted_inits)
    extra = sorted(accounted_inits - set(inits))
    assert not missing and not extra, f"initializer coverage mismatch: missing={missing}, extra={extra}"
    assert len(tensors) == 525, len(tensors)

    census = basic_census(path)
    census["node_classification"] = classify_encoder_nodes(model)
    census["proposed_graph_id"] = PROPOSED_GRAPH_IDS["zipformer_encoder"]
    census["maml_tensor_count"] = len(tensors)
    census["estimated_maml_bytes"] = estimated_maml_bytes(tensors)
    census["verification"] = {
        "initializers_total": len(inits),
        "initializers_accounted": len(accounted_inits),
        "initializers_shape_scaffolding": len(shape_inits),
        "mmi_zero_points_all_zero": True,
        "mmi_scale_range": [scale_min, scale_max],
        "mmi_scale_max_fp16_rel_err": max_scale_fp16_rel,
        "pointwise_conv_worst_int8_cosine": pw_worst_cos,
    }
    census["tensors"] = tensors
    return census


def build_decoder_inventory(path):
    """Extract the exact 5-tensor ordered `.maml` table for `zipformer_decoder`."""
    model = onnx.load(path)
    g = model.graph
    inits = {i.name: numpy_helper.to_array(i) for i in g.initializer}
    assert set(inits) == {
        "decoder.embedding.weight",
        "decoder.conv.weight",
        "decoder_proj.weight",
        "decoder_proj.bias",
    }
    assert list(inits["decoder.embedding.weight"].shape) == [VOCAB_SIZE, ENCODER_OUT_DIM]
    assert list(inits["decoder.conv.weight"].shape) == [ENCODER_OUT_DIM, 4, CONTEXT_SIZE]
    assert list(inits["decoder_proj.weight"].shape) == [ENCODER_OUT_DIM, ENCODER_OUT_DIM]
    assert list(inits["decoder_proj.bias"].shape) == [ENCODER_OUT_DIM]

    tensors = [
        {
            "index": 0,
            "slot": "decoder.embedding.weight",
            "maml_shape": [VOCAB_SIZE, ENCODER_OUT_DIM],
            "maml_dtype": "f16",
            "bytes": maml_tensor_bytes([VOCAB_SIZE, ENCODER_OUT_DIM], "f16"),
            "source_node": "/decoder/embedding/Gather",
            "source_inits": ["decoder.embedding.weight"],
            "transform": "cast_f32_to_f16",
            "notes": "host-read embedding table for context_size=2",
        },
        {
            "index": 1,
            "slot": "decoder.conv.weight",
            "maml_shape": [ENCODER_OUT_DIM, 4, 1, CONTEXT_SIZE],
            "maml_dtype": "f16",
            "bytes": maml_tensor_bytes([ENCODER_OUT_DIM, 4, 1, CONTEXT_SIZE], "f16"),
            "source_node": "/decoder/conv/Conv",
            "source_inits": ["decoder.conv.weight"],
            "transform": "lift_1d_to_2d_f16",
            "notes": "group=128, k=[1,2], s=[1,1], p=[0,0,0,0]",
        },
        {
            "index": 2,
            "slot": "decoder.conv.bias",
            "maml_shape": [ENCODER_OUT_DIM],
            "maml_dtype": "f16",
            "bytes": maml_tensor_bytes([ENCODER_OUT_DIM], "f16"),
            "source_node": "/decoder/conv/Conv",
            "source_inits": [],
            "transform": "synthesise_zero_bias_f16",
            "notes": "bias-free depthwise-grouped conv",
        },
        {
            "index": 3,
            "slot": "decoder_proj.weight",
            "maml_shape": [ENCODER_OUT_DIM, ENCODER_OUT_DIM, 1, 1],
            "maml_dtype": "f16",
            "bytes": maml_tensor_bytes([ENCODER_OUT_DIM, ENCODER_OUT_DIM, 1, 1], "f16"),
            "source_node": "/decoder_proj/Gemm",
            "source_inits": ["decoder_proj.weight"],
            "transform": "reshape_gemm_transb1_to_conv1x1_f16",
            "notes": "Gemm transB=1 already stores [out,in]",
        },
        {
            "index": 4,
            "slot": "decoder_proj.bias",
            "maml_shape": [ENCODER_OUT_DIM],
            "maml_dtype": "f16",
            "bytes": maml_tensor_bytes([ENCODER_OUT_DIM], "f16"),
            "source_node": "/decoder_proj/Gemm",
            "source_inits": ["decoder_proj.bias"],
            "transform": "cast_f32_to_f16",
            "notes": "",
        },
    ]
    census = basic_census(path)
    census["node_classification"] = {
        "weight_embed": {"count": 1, "ops": {"Gather": 1}},
        "weight_conv": {"count": 1, "ops": {"Conv": 1}},
        "weight_gemm": {"count": 1, "ops": {"Gemm": 1}},
        "runtime_activation": {"count": 1, "ops": {"Relu": 1}},
        "fold_layout_or_scaffolding": {"count": 5, "ops": {"Cast": 1, "Constant": 1, "Squeeze": 1, "Transpose": 2}},
    }
    census["proposed_graph_id"] = PROPOSED_GRAPH_IDS["zipformer_decoder"]
    census["maml_tensor_count"] = len(tensors)
    census["estimated_maml_bytes"] = estimated_maml_bytes(tensors)
    census["verification"] = {
        "initializers_total": len(inits),
        "initializers_accounted": len(inits),
        "initializers_shape_scaffolding": 0,
    }
    census["tensors"] = tensors
    return census


def build_joiner_inventory(path):
    """Extract the exact 3-tensor ordered `.maml` table for `zipformer_joiner`."""
    model = onnx.load(path)
    g = model.graph
    inits = {i.name: numpy_helper.to_array(i) for i in g.initializer}
    assert set(inits) == {
        "output_linear.weight_quantized",
        "output_linear.weight_scale",
        "output_linear.weight_zero_point",
        "output_linear.bias",
    }
    w = inits["output_linear.weight_quantized"]
    zp = inits["output_linear.weight_zero_point"]
    s = float(inits["output_linear.weight_scale"])
    assert w.dtype == np.int8 and list(w.shape) == [ENCODER_OUT_DIM, VOCAB_SIZE]
    assert zp.dtype == np.int8 and int(zp) == 0
    assert list(inits["output_linear.bias"].shape) == [VOCAB_SIZE]

    tensors = [
        {
            "index": 0,
            "slot": "output_linear.weight",
            "maml_shape": [VOCAB_SIZE, ENCODER_OUT_DIM, 1, 1],
            "maml_dtype": "i8",
            "bytes": maml_tensor_bytes([VOCAB_SIZE, ENCODER_OUT_DIM, 1, 1], "i8"),
            "source_node": "/output_linear/Gemm_MatMul_quant",
            "source_inits": ["output_linear.weight_quantized", "output_linear.weight_zero_point"],
            "transform": "transpose_to_conv1x1_verbatim_i8",
            "notes": "symmetric int8 (zp=0) transposed [512,500]->[500,512,1,1]",
        },
        {
            "index": 1,
            "slot": "output_linear.scale",
            "maml_shape": [VOCAB_SIZE],
            "maml_dtype": "f16",
            "bytes": maml_tensor_bytes([VOCAB_SIZE], "f16"),
            "source_node": "/output_linear/Gemm_MatMul_quant",
            "source_inits": ["output_linear.weight_scale"],
            "transform": "broadcast_scalar_scale_to_per_channel_f16",
            "notes": f"scalar={s:.8g}",
        },
        {
            "index": 2,
            "slot": "output_linear.bias",
            "maml_shape": [VOCAB_SIZE],
            "maml_dtype": "f16",
            "bytes": maml_tensor_bytes([VOCAB_SIZE], "f16"),
            "source_node": "/output_linear/Gemm_Add",
            "source_inits": ["output_linear.bias"],
            "transform": "cast_f32_to_f16",
            "notes": "",
        },
    ]
    census = basic_census(path)
    census["node_classification"] = {
        "weight_linear_int8": {"count": 1, "ops": {"MatMulInteger": 1}},
        "weight_linear_bias": {"count": 1, "ops": {"Add": 1}},
        "runtime_joiner_core": {"count": 2, "ops": {"Add": 1, "Tanh": 1}},
        "fold_quant_scaffolding": {
            "count": 4,
            "ops": {"Cast": 1, "DynamicQuantizeLinear": 1, "Mul": 2},
        },
    }
    census["proposed_graph_id"] = PROPOSED_GRAPH_IDS["zipformer_joiner"]
    census["maml_tensor_count"] = len(tensors)
    census["estimated_maml_bytes"] = estimated_maml_bytes(tensors)
    census["verification"] = {
        "initializers_total": len(inits),
        "initializers_accounted": len(inits),
        "initializers_shape_scaffolding": 0,
        "mmi_zero_points_all_zero": True,
        "mmi_scale": s,
        "mmi_scale_fp16_rel_err": abs(float(np.float16(s)) - s) / abs(s),
    }
    census["tensors"] = tensors
    return census


def build_full_inventory(model_dir):
    enc = build_encoder_inventory(os.path.join(model_dir, "encoder.int8.onnx"))
    dec = build_decoder_inventory(os.path.join(model_dir, "decoder.onnx"))
    joi = build_joiner_inventory(os.path.join(model_dir, "joiner.int8.onnx"))
    return {
        "model": "sherpa-onnx-streaming-zipformer-en-20M-2023-02-17 (INT8)",
        "architecture": {
            "feature_dim": 80,
            "chunk_frames": 39,
            "decode_chunk_len": 32,
            "stem_out_frames": STEM_OUT_FRAMES,
            "encoder_out_frames": 8,
            "encoder_stacks": len(STACK_DOWNSAMPLES),
            "layers_per_stack": LAYERS_PER_STACK,
            "downsampling_factors": list(STACK_DOWNSAMPLES),
            "left_context_len": list(STACK_LEFT_CONTEXT),
            "d_model": D_MODEL,
            "ffn_dim": FFN_DIM,
            "attn_heads": ATTN_HEADS,
            "query_head_dim": QUERY_HEAD_DIM,
            "value_head_dim": VALUE_HEAD_DIM,
            "pos_head_dim": POS_HEAD_DIM,
            "cnn_module_kernel": CNN_KERNEL,
            "encoder_dim": ENCODER_OUT_DIM,
            "vocab_size": VOCAB_SIZE,
            "context_size": CONTEXT_SIZE,
        },
        "summary": {
            "total_onnx_bytes": enc["bytes"] + dec["bytes"] + joi["bytes"],
            "total_estimated_maml_bytes": (
                enc["estimated_maml_bytes"]
                + dec["estimated_maml_bytes"]
                + joi["estimated_maml_bytes"]
            ),
            "total_onnx_nodes": enc["node_count"] + dec["node_count"] + joi["node_count"],
            "total_onnx_initializers": (
                enc["initializer_count"] + dec["initializer_count"] + joi["initializer_count"]
            ),
            "total_maml_tensors": (
                enc["maml_tensor_count"] + dec["maml_tensor_count"] + joi["maml_tensor_count"]
            ),
        },
        "graphs": {
            "zipformer_encoder": enc,
            "zipformer_decoder": dec,
            "zipformer_joiner": joi,
        },
    }


def print_single_census(path):
    c = basic_census(path)
    print(f"nodes={c['node_count']} initializers={c['initializer_count']}")
    for op, count in c["ops"].items():
        print(f"{op} {count}")


def print_full_summary(inv):
    s = inv["summary"]
    print(
        f"{inv['model']}\n"
        f"ONNX total: {s['total_onnx_nodes']} nodes, {s['total_onnx_initializers']} initializers, "
        f"{s['total_onnx_bytes']:,} bytes\n"
        f"MAML total: {s['total_maml_tensors']} tensors, "
        f"~{s['total_estimated_maml_bytes']:,} bytes "
        f"({s['total_estimated_maml_bytes'] / s['total_onnx_bytes'] * 100:.1f}% of ONNX)"
    )
    for name, g in inv["graphs"].items():
        print(
            f"\n[{name}] graph_id={g['proposed_graph_id']} ({g['file']}, {g['bytes']:,} B -> "
            f"~{g['estimated_maml_bytes']:,} B, {g['maml_tensor_count']} tensors)"
        )
        print(f"  nodes={g['node_count']} initializers={g['initializer_count']} dtypes={g['initializer_dtypes']}")
        for cat, info in g["node_classification"].items():
            ops_str = ", ".join(f"{k}:{v}" for k, v in info["ops"].items())
            print(f"    {info['count']:4d}  {cat:36s}  [{ops_str}]")


def main():
    ap = argparse.ArgumentParser(description="Stage-B census & .maml inventory for Zipformer.")
    ap.add_argument("onnx_path", nargs="?", help="single ONNX file for basic op census")
    ap.add_argument("--model-dir", default="/tmp/rewind-models", help="dir with encoder/decoder/joiner ONNX")
    ap.add_argument("--emit-inventory", help="write deterministic .maml tensor inventory JSON here")
    ap.add_argument("--check-inventory", help="verify generated inventory matches JSON on disk")
    args = ap.parse_args()

    if args.onnx_path and not (args.emit_inventory or args.check_inventory):
        print_single_census(args.onnx_path)
        return

    inv = build_full_inventory(args.model_dir)
    rendered = json.dumps(inv, indent=2) + "\n"

    if args.emit_inventory:
        with open(args.emit_inventory, "w", encoding="utf-8") as f:
            f.write(rendered)
        print(f"wrote {args.emit_inventory} ({len(rendered):,} bytes)")
    if args.check_inventory:
        with open(args.check_inventory, "r", encoding="utf-8") as f:
            want = f.read()
        if want != rendered:
            sys.exit(f"inventory mismatch against {args.check_inventory}; regenerate with --emit-inventory")
        print(f"inventory OK: {args.check_inventory}")
    if not args.emit_inventory and not args.check_inventory:
        print_full_summary(inv)


if __name__ == "__main__":
    main()
