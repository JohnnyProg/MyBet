#!/usr/bin/env bash
# Checks the observability stack against a running full stack (docker compose up -d --build --wait):
#   - Prometheus scrapes all four services (up == 1) and has betstream_bets_placed_total
#   - Grafana is healthy and its Prometheus and Tempo datasources answer
#   - one bet, posted with a known traceparent, becomes ACCEPTED and shows in Tempo as ONE trace
#     with spans of bet-service, wallet-service and settlement-service
# Starts nothing and changes nothing but a new wallet and one bet. Requires curl and python3.
#
# Usage: ./scripts/smoke-observability.sh
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2

case "${1:-}" in
  -h|--help) sed -n '2,10p' "$0"; exit 0 ;;
  "") ;;
  *) echo "unknown option: $1" >&2; exit 2 ;;
esac

# Same settings docker compose uses: defaults, overridden by .env if present.
if [[ -f .env ]]; then
  set -a
  # shellcheck disable=SC1091
  . ./.env
  set +a
fi
BET=localhost:${BET_SERVICE_PORT:-8082}
WALLET=localhost:${WALLET_SERVICE_PORT:-8083}
PROMETHEUS=localhost:${PROMETHEUS_PORT:-9090}
TEMPO=localhost:${TEMPO_PORT:-3200}
GRAFANA=localhost:${GRAFANA_PORT:-3030}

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
# json <python expression over d> < document
json() { python3 -c "import json,sys; d=json.load(sys.stdin); print($1)"; }
uuid() { python3 -c 'import uuid; print(uuid.uuid4())'; }

echo "Prometheus ($PROMETHEUS)"
up=$(curl -sf "$PROMETHEUS/api/v1/query?query=up" \
  | json "' '.join(sorted(r['metric']['job'] for r in d['data']['result'] if r['value'][1] == '1'))" 2>&1)
if [[ "$up" == "bet-service odds-feed settlement-service wallet-service" ]]; then
  pass "all four services scraped (up == 1)"
else
  fail "services scraped with up == 1: expected all four" "${up:-no answer}"
fi
placed=$(curl -sf "$PROMETHEUS/api/v1/query?query=betstream_bets_placed_total" \
  | json "len(d['data']['result'])" 2>&1)
if [[ "$placed" =~ ^[1-9] ]]; then
  pass "betstream_bets_placed_total present"
else
  fail "betstream_bets_placed_total not found" "$placed"
fi

echo "Grafana ($GRAFANA)"
for uid in prometheus tempo; do
  health=$(curl -s "$GRAFANA/api/datasources/uid/$uid/health" | json "d.get('status')" 2>&1)
  if [[ "$health" == "OK" ]]; then pass "datasource '$uid' OK"; else fail "datasource '$uid'" "$health"; fi
done
if curl -sf "$GRAFANA/api/dashboards/uid/betstream" >/dev/null; then
  pass "dashboard 'BetStream' provisioned"
else
  fail "dashboard 'BetStream' (uid betstream) not found"
fi

echo "Trace of one bet (bet-service $BET, wallet-service $WALLET, Tempo $TEMPO)"
trace_id=$(python3 -c 'import secrets; print(secrets.token_hex(16))')
user=$(uuid)
curl -sf -X POST "$WALLET/wallets/$user/deposits" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $(uuid)" -d '{"amount":100}' >/dev/null || fail "deposit for a new wallet"

# A match that is open for betting, with its current price for selection "1".
market=""
for _ in $(seq 1 30); do
  for match in $(curl -sf "$BET/matches" \
      | json "' '.join(m['id'] for m in d if m['status'] in ('SCHEDULED', 'STARTED'))" 2>/dev/null); do
    price=$(curl -sf "$BET/matches/$match/odds" | json "d['odds']['1']" 2>/dev/null) && market="$match $price" && break
  done
  [[ -n "$market" ]] && break
  sleep 2
done
if [[ -z "$market" ]]; then
  fail "no match open for betting within 60 s (is odds-feed running?)"
else
  read -r match price <<<"$market"
  response=$(curl -s -w '\n%{http_code}' -X POST "$BET/bets" -H 'Content-Type: application/json' \
    -H "X-User-Id: $user" -H "Idempotency-Key: $(uuid)" \
    -H "traceparent: 00-$trace_id-b7ad6b7169203331-01" \
    -d "{\"matchId\":\"$match\",\"selection\":\"1\",\"stake\":10,\"expectedOdds\":$price}")
  code=${response##*$'\n'}
  bet_id=$(echo "${response%$'\n'*}" | json "d['betId']" 2>/dev/null)
  if [[ "$code" == 202 && -n "$bet_id" ]]; then
    pass "POST /bets with traceparent $trace_id -> 202"
    status=""
    for _ in $(seq 1 30); do
      status=$(curl -sf "$BET/bets/$bet_id" | json "d['status']" 2>/dev/null)
      [[ "$status" != "PENDING" ]] && break
      sleep 1
    done
    if [[ "$status" == "ACCEPTED" ]]; then pass "bet $bet_id ACCEPTED"; else fail "bet $bet_id not ACCEPTED" "${status:-no answer}"; fi

    services=""
    for _ in $(seq 1 30); do
      services=$(curl -sf "$TEMPO/api/traces/$trace_id" | json "' '.join(sorted({a['value']['stringValue']
        for b in d.get('batches', []) for a in b['resource']['attributes'] if a['key'] == 'service.name'}))" 2>/dev/null)
      [[ "$services" == "bet-service settlement-service wallet-service" ]] && break
      sleep 2
    done
    if [[ "$services" == "bet-service settlement-service wallet-service" ]]; then
      pass "trace $trace_id in Tempo spans bet-service, wallet-service, settlement-service"
    else
      fail "trace $trace_id in Tempo: expected spans of three services" "found: ${services:-no trace}"
    fi
  else
    fail "POST /bets -> $code" "${response%$'\n'*}"
  fi
fi

echo
echo "Result: $PASSED passed, $FAILED failed"
[[ -n "${trace_id:-}" ]] && echo "Trace: Grafana -> Explore -> Tempo -> TraceQL: $trace_id (http://$GRAFANA/explore)"
(( FAILED == 0 ))
