#!/usr/bin/env bash
# Builds BrickPlay GB (an original Game Boy, DMG, 32 KB ROM) into build-gb/BrickPlay.gb.
# Usage: GBDK_HOME=/path/to/gbdk ./gb/build_gb.sh      (GBDK-2020 4.x: https://github.com/gbdk-2020/gbdk-2020)
set -euo pipefail
cd "$(dirname "$0")"
GBDK="${GBDK_HOME:?Set GBDK_HOME to your GBDK-2020 folder}"
python3 gen_assets.py > /dev/null
mkdir -p ../build-gb
"$GBDK/bin/lcc" -Wm-yn"BRICKPLAY GB" -o ../build-gb/BrickPlay.gb main.c
echo "Built build-gb/BrickPlay.gb ($(stat -c %s ../build-gb/BrickPlay.gb) bytes)"
