#!/usr/bin/env python3
"""Stage-B census for the Zipformer port: op counts + initializer inventory of the encoder ONNX.
Run: /tmp/rewind-venv/bin/python scripts/ml/zipformer_census.py /tmp/rewind-models/encoder.int8.onnx
"""
import sys
from collections import Counter

def main(path):
    import onnx
    model = onnx.load(path)
    ops = Counter(node.op_type for node in model.graph.node)
    print(f"nodes={sum(ops.values())} initializers={len(model.graph.initializer)}")
    for op, count in ops.most_common():
        print(f"{op} {count}")

if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "/tmp/rewind-models/encoder.int8.onnx")
