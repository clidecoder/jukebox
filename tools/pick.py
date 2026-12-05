#!/usr/bin/env python3
"""Choose the presets "Fits the song" uses, from score-all.py's table.
Usage: pick.py SCORES.tsv OUT/match.tsv [COUNT]
Keeps presets that work, don't strobe, aren't near-black or near-still; ranks them by how much they answer
the beat (react, level) and how much of the screen they leave dark ("once you get too much going on the
screen it's just a mess"); writes the best COUNT ordered calm to wild by how much they move."""
import csv, sys

rows = [r for r in csv.DictReader(open(sys.argv[1]), delimiter="\t") if r["status"] == "ok"]
for r in rows:
    for k in ("react", "level", "motion", "busy", "fill", "bright", "sat", "strobe", "ms"):
        r[k] = float(r[k])
ok = [r for r in rows if r["strobe"] <= 0.03 and r["bright"] >= 8 and r["motion"] >= 0.4 and r["ms"] < 6 and r["fill"] <= 0.75]

def rank(key, rev=False):
    order = sorted(ok, key=lambda r: r[key], reverse=rev)
    for i, r in enumerate(order):
        r["rank_" + key] = i / max(1, len(order) - 1)

rank("react"); rank("level"); rank("fill", rev=True)
for r in ok:
    r["q"] = 0.45 * r["rank_react"] + 0.20 * r["rank_level"] + 0.35 * r["rank_fill"]
count = int(sys.argv[3]) if len(sys.argv) > 3 else 1200
best = sorted(ok, key=lambda r: -r["q"])[:count]
best.sort(key=lambda r: r["motion"])
with open(sys.argv[2], "w") as f:
    for r in best:
        f.write("%s\t%.2f\t%.2f\t%.2f\n" % (r["path"], r["motion"], r["react"], r["fill"]))
print(len(rows), "working,", len(ok), "eligible,", len(best), "chosen")
