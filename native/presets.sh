#!/bin/bash
# Make assets/milk.zip, the visuals packed in the APK: 25 presets from each folder of the
# "Cream of the Crop" MilkDrop pack (the same ones every time) and the MilkDrop texture pack.
# The whole pack (9,795 presets) can go on a phone instead: see README, "More visuals".
set -euo pipefail
cd "$(dirname "$0")"
SRC=${MILK_SRC:-~/src}
[ -d "$SRC/presets-cotc" ] || git clone --depth 1 https://github.com/projectM-visualizer/presets-cream-of-the-crop.git "$SRC/presets-cotc"
[ -d "$SRC/milk-textures" ] || git clone --depth 1 https://github.com/projectM-visualizer/presets-milkdrop-texture-pack.git "$SRC/milk-textures"
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
mkdir -p "$T/presets" "$T/textures"
for d in "$SRC"/presets-cotc/*/; do
    name=$(basename "$d"); case "$name" in '!'*) continue;; esac
    mkdir -p "$T/presets/$name"
    find "$d" -name '*.milk' | sort | shuf -n 25 --random-source=<(yes) | while read -r f; do cp "$f" "$T/presets/$name/"; done
done
find "$SRC/milk-textures" -type f \( -iname '*.jpg' -o -iname '*.png' -o -iname '*.bmp' -o -iname '*.tga' -o -iname '*.dds' \) -exec cp {} "$T/textures/" \;
rm -f ../assets/milk.zip && (cd "$T" && zip -qr9 - presets textures) > ../assets/milk.zip
echo "$(find "$T/presets" -name '*.milk' | wc -l) presets, $(ls "$T/textures" | wc -l) textures, $(du -h ../assets/milk.zip | cut -f1)"
