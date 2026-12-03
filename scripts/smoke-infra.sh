#!/usr/bin/env bash
# Starts the local infrastructure services of docker-compose.yml (kafka, postgres, redis, kafka-ui;
# never the application services, so nothing is built) and checks that they behave as specified:
#   - Kafka: topic create -> produce -> consume on the container listener (kafka:29092)
#            and on the host listener (localhost:$KAFKA_PORT)
#   - PostgreSQL: each service role can use its own database and is refused on the others
#   - Redis: PING -> PONG on localhost:$REDIS_PORT
#   - Kafka UI: serves on localhost:$KAFKA_UI_PORT and shows the local cluster online
#
# Host-side checks run client tools in throwaway containers on the host network, so they go
# through the same localhost ports your applications use. Requires only Docker and curl.
#
# Usage: ./scripts/smoke-infra.sh [--down]
#   --down   stop the whole stack (keeping volumes) after the checks
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2

DOWN=false
for arg in "$@"; do
  case "$arg" in
    --down) DOWN=true ;;
    -h|--help) sed -n '2,16p' "$0"; exit 0 ;;
    *) echo "unknown option: $arg" >&2; exit 2 ;;
  esac
done

# Same settings docker compose uses: defaults, overridden by .env if present.
if [[ -f .env ]]; then
  set -a
  # shellcheck disable=SC1091
  . ./.env
  set +a
fi
KAFKA_PORT=${KAFKA_PORT:-9092}
POSTGRES_PORT=${POSTGRES_PORT:-5432}
REDIS_PORT=${REDIS_PORT:-6379}
KAFKA_UI_PORT=${KAFKA_UI_PORT:-8080}
BET_DB_PASSWORD=${BET_DB_PASSWORD:-bet}
WALLET_DB_PASSWORD=${WALLET_DB_PASSWORD:-wallet}
SETTLEMENT_DB_PASSWORD=${SETTLEMENT_DB_PASSWORD:-settlement}

# Client images: the same images the stack runs, read from docker-compose.yml.
image_of() { docker compose config --images "$1"; }
KAFKA_IMAGE=$(image_of kafka)
POSTGRES_IMAGE=$(image_of postgres)
REDIS_IMAGE=$(image_of redis)

KAFKA_BIN=/opt/kafka/bin
FAILED=0
PASSED=0

pass() { echo "  PASS  $1"; PASSED=$((PASSED + 1)); }
fail() {
  echo "  FAIL  $1"
  if [[ -n "${2:-}" ]]; then
    while IFS= read -r line; do echo "          $line"; done <<<"$2"
  fi
  FAILED=$((FAILED + 1))
}
# Kafka CLI tools print JVM class-data-sharing warnings on stderr; drop them from error output.
strip_noise() { grep -v '^\[[0-9.]*s\]\[.*\]\[cds\]' || true; }

# -i: the console producer reads the message from stdin.
host_kafka() { docker run --rm -i --network host "$KAFKA_IMAGE" "$@"; }
host_psql() { # <user> <password> <database> <sql>
  docker run --rm --network host -e PGPASSWORD="$2" -e PGCONNECT_TIMEOUT=5 "$POSTGRES_IMAGE" \
    psql --no-psqlrc -v ON_ERROR_STOP=1 -h localhost -p "$POSTGRES_PORT" -U "$1" -d "$3" -tA -c "$4"
}

INFRA_SERVICES=(kafka postgres redis kafka-ui)
echo "Starting infrastructure (docker compose up -d --wait ${INFRA_SERVICES[*]}) ..."
if ! docker compose up -d --wait "${INFRA_SERVICES[@]}"; then
  echo "FAIL  stack did not become healthy; see: docker compose ps / docker compose logs" >&2
  exit 1
fi

echo
echo "Kafka"
kafka_round_trip() { # <label> <bootstrap> <runner: container|host>
  local label=$1 bootstrap=$2 runner=$3
  local topic
  topic="smoke-test-${runner}-$(date +%s)-$RANDOM"
  local message="betstream-smoke-$RANDOM$RANDOM"
  local run out
  if [[ $runner == container ]]; then run=(docker compose exec -T kafka); else run=(host_kafka); fi

  if ! out=$("${run[@]}" "$KAFKA_BIN/kafka-topics.sh" --bootstrap-server "$bootstrap" \
      --create --topic "$topic" --partitions 1 --replication-factor 1 2>&1); then
    fail "$label: create topic" "$(strip_noise <<<"$out")"; return
  fi
  if ! out=$(echo "$message" | "${run[@]}" "$KAFKA_BIN/kafka-console-producer.sh" \
      --bootstrap-server "$bootstrap" --topic "$topic" 2>&1); then
    fail "$label: produce" "$(strip_noise <<<"$out")"
  else
    out=$("${run[@]}" "$KAFKA_BIN/kafka-console-consumer.sh" --bootstrap-server "$bootstrap" \
      --topic "$topic" --from-beginning --max-messages 1 --timeout-ms 30000 2>/dev/null)
    if [[ "$out" == "$message" ]]; then
      pass "$label: create topic -> produce -> consume"
    else
      fail "$label: consumed message differs" "expected: $message"$'\n'"got:      ${out:-<nothing>}"
    fi
  fi
  "${run[@]}" "$KAFKA_BIN/kafka-topics.sh" --bootstrap-server "$bootstrap" \
    --delete --topic "$topic" >/dev/null 2>&1 || true
}
kafka_round_trip "container listener kafka:29092" kafka:29092 container
kafka_round_trip "host listener localhost:$KAFKA_PORT" "localhost:$KAFKA_PORT" host

echo
echo "PostgreSQL (localhost:$POSTGRES_PORT)"
declare -A PASSWORDS=([bet]=$BET_DB_PASSWORD [wallet]=$WALLET_DB_PASSWORD [settlement]=$SETTLEMENT_DB_PASSWORD)
SERVICES=(bet wallet settlement)
for role in "${SERVICES[@]}"; do
  db="${role}_db"
  sql="CREATE TABLE smoke_check (id int); DROP TABLE smoke_check; SELECT current_user || '@' || current_database();"
  # psql also prints the CREATE/DROP command tags; the SELECT result is the last line.
  if out=$(host_psql "$role" "${PASSWORDS[$role]}" "$db" "$sql" 2>&1) && [[ "$(tail -n1 <<<"$out")" == "$role@$db" ]]; then
    pass "role $role can connect to $db and create a table"
  else
    fail "role $role cannot use its own database $db" "$out"
  fi
  for other in "${SERVICES[@]}"; do
    [[ "$other" == "$role" ]] && continue
    if out=$(host_psql "$role" "${PASSWORDS[$role]}" "${other}_db" "SELECT 1" 2>&1); then
      fail "role $role can connect to ${other}_db (must be refused)"
    elif grep -q "permission denied for database" <<<"$out"; then
      pass "role $role is refused on ${other}_db"
    else
      fail "role $role on ${other}_db failed for an unexpected reason" "$out"
    fi
  done
done

echo
echo "Redis (localhost:$REDIS_PORT)"
if out=$(docker run --rm --network host "$REDIS_IMAGE" redis-cli -h localhost -p "$REDIS_PORT" ping 2>&1) \
    && [[ "$out" == "PONG" ]]; then
  pass "PING -> PONG"
else
  fail "PING did not return PONG" "$out"
fi

echo
echo "Kafka UI (http://localhost:$KAFKA_UI_PORT)"
ui_ok=false
for _ in $(seq 1 30); do
  if clusters=$(curl -sf "http://localhost:$KAFKA_UI_PORT/api/clusters") \
      && grep -q '"name":"local"' <<<"$clusters" && grep -q '"status":"ONLINE"' <<<"$clusters"; then
    ui_ok=true; break
  fi
  sleep 2
done
if $ui_ok; then
  pass "cluster 'local' listed as ONLINE"
else
  fail "cluster 'local' not listed as ONLINE" "${clusters:-<no response>}"
fi

echo
if $DOWN; then
  echo "Stopping stack (volumes kept) ..."
  docker compose down
fi

echo "Result: $PASSED passed, $FAILED failed"
[[ $FAILED -eq 0 ]]
