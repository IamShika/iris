#!/bin/sh
# Reassembles a split APK that was uploaded in parts to _incoming/.
#
# On the machine holding the APK (61 MB, upload limit 16 MB):
#   Linux/macOS:  split -b 15000000 BlackmagicCamera.apk bm.apk.part-
#   Windows 7zip: 7z a -v15m bm.apk.parts.zip BlackmagicCamera.apk   (upload the .001/.002... files)
#
# Upload every part here, then run this script. It joins them, checks the zip
# structure, and prints what is inside.
set -e
cd "$(dirname "$0")/.."
IN=_incoming
OUT=$IN/blackmagic-camera.apk

count=$(find "$IN" -maxdepth 1 -type f \( -name '*.part-*' -o -name '*.part.*' -o -name '*.00[0-9]' \) | wc -l)
echo "parts found: $count"
[ "$count" -gt 0 ] || { echo "nothing to join in $IN/"; exit 1; }

# Sort by part name so the order matches how they were split.
find "$IN" -maxdepth 1 -type f \( -name '*.part-*' -o -name '*.part.*' -o -name '*.00[0-9]' \) | sort | while read -r f; do
  echo "  + $f"
  cat "$f"
done > "$OUT"

echo "joined: $OUT"
ls -l "$OUT"
echo "--- zip integrity ---"
unzip -t "$OUT" >/dev/null && echo "OK: valid zip/apk container"
echo "--- contents summary ---"
unzip -l "$OUT" | awk '{print}' | head -40
echo "--- size by top-level dir ---"
unzip -l "$OUT" | awk 'NR>3 {n=$4; split(n,a,"/"); if ($4!="") s[a[1]]+=$1} END {for (k in s) printf "%-20s %10.1f MB\n", k, s[k]/1048576}'
