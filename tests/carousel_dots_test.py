#!/usr/bin/env python3
"""The carousel's dots on the home screen (CarouselDots.java): every step to the next photo moves the highlight one dot on, or to the
first dot of the next page. Needs javac; without it, skipped.   Run: python3 tests/carousel_dots_test.py"""
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
if not shutil.which("javac"):
    print("SKIP carousel dots: no javac here")
    sys.exit(0)
with tempfile.TemporaryDirectory() as tmp:
    subprocess.run(["javac", "-encoding", "UTF-8", "-d", tmp, str(ROOT / "android/launcher/src/main/java/sa/bayti/home/CarouselDots.java"),
                    str(ROOT / "tests/CarouselDotsRun.java")], check=True)
    out = subprocess.run(["java", "-cp", tmp, "sa.bayti.home.CarouselDotsRun"], check=True, capture_output=True, text=True).stdout
at = {}
for line in out.splitlines():
    n, i, first, count = map(int, line.split())
    at[n, i] = (i - first, count)
failed = 0


def check(name, bad):
    global failed
    print(("PASS " if not bad else "FAIL ") + name + ("" if not bad else f"  -> {bad[:5]}"))
    failed += bool(bad)


check("the photo shown always has a dot, 12 dots at most", [k for k, (pos, count) in at.items() if not 0 <= pos < count <= 12])
check("up to 12 photos: a dot each", [k for k, v in at.items() if k[0] <= 12 and v != (k[1], k[0])])
check("the next photo: the next dot, or the first of a new page", [
    (n, i) for (n, i), (pos, count) in at.items() if i + 1 < n and at[n, i + 1][0] != (pos + 1 if pos + 1 < count else 0)])
check("more than 12 photos: no page with a single dot", [k for k, (_, count) in at.items() if k[0] > 12 and count < 2])
sys.exit(1 if failed else 0)
