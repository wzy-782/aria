#!/usr/bin/env bash
set -euo pipefail

EVAL_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUTPUT_DIR="$(cd "$EVAL_DIR/.." && pwd)"
export PYTHONDONTWRITEBYTECODE=1

python3 -c 'import sys; assert sys.version_info >= (3, 10), f"Need Python >=3.10, got {sys.version}"'

if [[ $# -gt 0 && "$1" != "--strict-stage2" ]]; then
  exec python3 "$EVAL_DIR/validator.py" "$@"
fi

STRICT_STAGE2=false
if [[ "${1:-}" == "--strict-stage2" ]]; then
  STRICT_STAGE2=true
fi

echo "=== [1/4] Running unit tests (stdlib unittest) ==="
python3 -m unittest discover -s "$EVAL_DIR" -p "test_*.py" -v

echo ""
echo "=== [2/4] Validating frozen specimen output/example.json ==="
python3 "$EVAL_DIR/validator.py" validate-example "$OUTPUT_DIR/example.json"

echo ""
echo "=== [3/4] Validating adversarial & contrast fixtures (fixtures/manifest.json) ==="
python3 "$EVAL_DIR/validator.py" validate-fixtures "$EVAL_DIR/fixtures/manifest.json"

echo ""
echo "=== [4/4] Scanning track and integrated datasets under output/ ==="
FOUND_TRACK=false
for track in loot player facts; do
  cases_dir="$OUTPUT_DIR/$track/cases"
  oracle_dir="$OUTPUT_DIR/$track/oracle"
  if [[ -d "$cases_dir" && -d "$oracle_dir" ]] && compgen -G "$cases_dir/*.json" > /dev/null; then
    FOUND_TRACK=true
    echo "--- Track: $track ---"
    python3 "$EVAL_DIR/validator.py" validate-dataset --cases-dir "$cases_dir" --oracle-dir "$oracle_dir"
  fi
done

if [[ -d "$OUTPUT_DIR/cases" && -d "$OUTPUT_DIR/oracle" ]] && compgen -G "$OUTPUT_DIR/cases/*.json" > /dev/null; then
  FOUND_TRACK=true
  echo "--- Integrated output/cases + output/oracle ---"
  if [[ "$STRICT_STAGE2" == true ]]; then
    python3 "$EVAL_DIR/validator.py" validate-dataset \
      --cases-dir "$OUTPUT_DIR/cases" \
      --oracle-dir "$OUTPUT_DIR/oracle" \
      --expected-case-count 24 \
      --min-multiturn 6 \
      --min-en-equiv 4 \
      --min-ref-reply 4
  else
    python3 "$EVAL_DIR/validator.py" validate-dataset \
      --cases-dir "$OUTPUT_DIR/cases" \
      --oracle-dir "$OUTPUT_DIR/oracle"
  fi
elif [[ "$STRICT_STAGE2" == true ]]; then
  echo "ERROR: --strict-stage2 requested, but output/cases and output/oracle are not populated yet." >&2
  exit 1
fi

if [[ "$FOUND_TRACK" == false ]]; then
  echo "(No pilot/full cases found yet under output/{loot,player,facts,cases}/; pilot/dataset check skipped.)"
fi

echo ""
echo "ALL VALIDATION CHECKS PASSED."
