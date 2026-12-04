#!/usr/bin/env bash
# Validates the observability configuration without starting anything (called by verify.sh):
#   1. every Grafana dashboard in infra/grafana/dashboards/*.json is valid JSON (a broken file is named)
#   2. infra/prometheus/prometheus.yml passes `promtool check config`, run from the same
#      prom/prometheus image docker-compose.yml pins (so CI and the stack agree on the version)
# Needs python3 and Docker.
#
# Usage: ./scripts/check-observability.sh
set -euo pipefail

cd "$(dirname "$0")/.." || exit 2

echo "==> Grafana dashboards (infra/grafana/dashboards/*.json)"
shopt -s nullglob
dashboards=(infra/grafana/dashboards/*.json)
if (( ${#dashboards[@]} == 0 )); then
  echo "    no dashboard JSON found in infra/grafana/dashboards" >&2
  exit 1
fi
failed=0
for f in "${dashboards[@]}"; do
  if ! error=$(python3 -m json.tool "$f" 2>&1 >/dev/null); then
    echo "    INVALID JSON: $f: $error" >&2
    failed=1
  fi
done
(( failed == 0 )) || exit 1
echo "    OK (${#dashboards[@]} file(s))"

echo "==> Prometheus configuration (promtool check config)"
image=$(grep -Eo 'prom/prometheus:[^[:space:]"]+' docker-compose.yml | head -1)
if [[ -z "$image" ]]; then
  echo "    no prom/prometheus image found in docker-compose.yml" >&2
  exit 1
fi
docker run --rm --entrypoint promtool \
  -v "$PWD/infra/prometheus/prometheus.yml:/etc/prometheus/prometheus.yml:ro" \
  "$image" check config /etc/prometheus/prometheus.yml
echo "    OK ($image)"
