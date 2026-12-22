#!/bin/bash
# Offline checks for the README download badge updater.
#
#   bash .github/download-stats/test.sh
set -euo pipefail
cd "$(dirname "$0")/../.."
python3 -m unittest discover -s .github/download-stats -p 'test_*.py' -v
