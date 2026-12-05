#!/bin/bash
# Make assets/milk.zip, the visuals packed in the APK: every fifth preset of tools/match.tsv (the ones
# tools/pick.py chose from the "Cream of the Crop" MilkDrop pack, calm to wild), a match.tsv listing them,
# and the MilkDrop texture pack. Bump Milk.BUNDLE afterwards.
# The whole pack (9,795 presets) can go on a phone instead: see README, "More visuals".
set -euo pipefail
cd "$(dirname "$0")"
SRC=${MILK_SRC:-~/src}
[ -d "$SRC/presets-cotc" ] || git clone --depth 1 https://github.com/projectM-visualizer/presets-cream-of-the-crop.git "$SRC/presets-cotc"
[ -d "$SRC/milk-textures" ] || git clone --depth 1 https://github.com/projectM-visualizer/presets-milkdrop-texture-pack.git "$SRC/milk-textures"
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/presets" "$T/textures"
awk 'NR % 5 == 1' ../tools/match.tsv > "$T/match.tsv"
cut -f1 "$T/match.tsv" | while IFS= read -r f; do mkdir -p "$T/presets/$(dirname "$f")"; cp "$SRC/presets-cotc/$f" "$T/presets/$f"; done
find "$SRC/milk-textures" -type f \( -iname '*.jpg' -o -iname '*.png' -o -iname '*.bmp' -o -iname '*.tga' -o -iname '*.dds' \) -exec cp {} "$T/textures/" \;
rm -f ../assets/milk.zip && (cd "$T" && zip -qr9 - match.tsv presets textures) > ../assets/milk.zip
echo "$(find "$T/presets" -name '*.milk' | wc -l) presets, $(ls "$T/textures" | wc -l) textures, $(du -h ../assets/milk.zip | cut -f1)"
