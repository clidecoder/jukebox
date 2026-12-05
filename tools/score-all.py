#!/usr/bin/env python3
"""Score every preset with ./score, in parallel, surviving presets that crash or hang it.
Usage: score-all.py PRESET_DIR OUT.tsv [JOBS]     (paths in OUT.tsv are relative to PRESET_DIR)"""
import os, select, subprocess, sys, tempfile
from concurrent.futures import ThreadPoolExecutor

root, out, jobs = sys.argv[1].rstrip("/"), sys.argv[2], int(sys.argv[3]) if len(sys.argv) > 3 else 6
here = os.path.dirname(os.path.abspath(__file__))
presets = sorted(os.path.join(d, f) for d, _, fs in os.walk(root) for f in fs
                 if f.lower().endswith(".milk") and "/!" not in d)

def shard(i):
    mine, rows, start = presets[i::jobs], [], 0
    with tempfile.NamedTemporaryFile("w", suffix=".txt", delete=False) as lf:
        lf.write("\n".join(mine) + "\n")
    while start < len(mine):
        p = subprocess.Popen([os.path.join(here, "score"), lf.name, str(start)], stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        at, buf = start, b""
        while True:   # a preset that takes over 60 s is hung
            ready, _, _ = select.select([p.stderr], [], [], 60)
            chunk = os.read(p.stderr.fileno(), 65536) if ready else b""
            if not chunk:
                break
            buf += chunk
            marks = [l for l in buf.split(b"\n")[:-1] if l.startswith(b"@")]
            if marks: at = int(marks[-1][1:])
            buf = buf.split(b"\n")[-1]
        p.kill()
        done = [l for l in p.stdout.read().decode("utf-8", "replace").split("\n") if l.count("\t") >= 1]
        rows += done
        p.wait()
        if start + len(done) >= len(mine): break
        at = max(at, start + len(done))
        rows.append(mine[at] + "\tcrash")      # the one it was on when it died
        start = at + 1
    os.unlink(lf.name)
    return rows

with ThreadPoolExecutor(jobs) as ex:
    rows = [r for rs in ex.map(shard, range(jobs)) for r in rs]
rows.sort()
with open(out, "w") as f:
    f.write("path\tstatus\treact\tlevel\tmotion\tbusy\tfill\tbright\tsat\tstrobe\tms\n")
    for r in rows:
        f.write(r[len(root) + 1:] + "\n")
print(len(rows), "of", len(presets), "scored ->", out)
