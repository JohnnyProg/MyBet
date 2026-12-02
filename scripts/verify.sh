#!/usr/bin/env bash
# Runs every check the CI workflow runs. Green here means green in CI.
#   1. docker-compose.yml is valid
#   2. full Maven build with all tests (./mvnw verify)
# Does not need the infrastructure stack running.
#
# Usage: ./scripts/verify.sh [extra Maven arguments, e.g. -pl bet-service -am]
set -euo pipefail

cd "$(dirname "$0")/.." || exit 2

echo "==> Validating docker-compose.yml"
docker compose config --quiet
echo "    OK"

echo "==> Building and testing (./mvnw verify)"
./mvnw -B -ntp verify "$@"
