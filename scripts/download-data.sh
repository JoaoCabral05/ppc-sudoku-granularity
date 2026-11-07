#!/usr/bin/env bash
# Downloads the puzzle datasets into data/raw/ and checks their SHA-256.
# The raw data is not stored in git (too large); this script makes the study reproducible.
# Usage (from the project root, Git Bash or Linux): bash scripts/download-data.sh
set -euo pipefail
cd "$(dirname "$0")/.."
RAW=data/raw
mkdir -p "$RAW/tdoku" "$RAW/sudoku-extreme" "$RAW/norvig"

fetch() { # url, destination
  if [ ! -f "$2" ]; then echo "Downloading $2"; curl -fL --retry 3 -o "$2" "$1"; fi
}
fetch https://github.com/t-dillon/tdoku/raw/master/data.zip "$RAW/tdoku/data.zip"
fetch https://huggingface.co/datasets/sapientinc/sudoku-extreme/resolve/main/test.csv "$RAW/sudoku-extreme/test.csv"
fetch https://norvig.com/top95.txt "$RAW/norvig/top95.txt"
fetch https://norvig.com/hardest.txt "$RAW/norvig/hardest.txt"

# Checksums of the files used in the study (downloaded 07/11/2026).
( cd "$RAW" && sha256sum -c - <<'EOF'
9be0601c721ac4e702e3fe097576f025fcb99b216aabfe9dbea37cac43e6bc4f  tdoku/data.zip
a2fd52aea23d331d5b4ee723c856236e838a9fb9a70e66f4e0e0cf26c338c6a8  sudoku-extreme/test.csv
b16eff35fbe41fb7b122f21c5c6ba30b85861b47946d33257070df1a69cddd36  norvig/top95.txt
398e1e5df4f50723078e3b510e00ea7eb9e104c521a9a186b4c20cd066c0459f  norvig/hardest.txt
EOF
)

if [ ! -d "$RAW/tdoku/data" ]; then unzip -q "$RAW/tdoku/data.zip" -d "$RAW/tdoku"; fi
echo "Done. Datasets are in $RAW (see data/README.md)."
