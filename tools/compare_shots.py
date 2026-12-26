"""Compares harness screenshots of two runs: python tools/compare_shots.py RUN_A RUN_B"""
import pathlib
import sys

import numpy as np
from PIL import Image

a, b = (pathlib.Path(p) / "out" for p in sys.argv[1:3])
for path in sorted(a.glob("*.png")):
    x, y = (np.asarray(Image.open(p / path.name).convert("RGB"), dtype=int) for p in (a, b))
    d = np.abs(x - y)
    print(f"{path.stem:14} mean {d.mean():6.2f}   pixels off by more than 16: {(d.max(axis=2) > 16).mean() * 100:5.2f} %")
