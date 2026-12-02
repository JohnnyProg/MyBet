#!/usr/bin/env bash
# Creates one database per service, each owned by its own login role:
#   bet -> bet_db, wallet -> wallet_db, settlement -> settlement_db
# CONNECT is revoked from PUBLIC, so a service role can only connect to its own database.
#
# Runs once, via /docker-entrypoint-initdb.d, when the postgres data volume is empty.
# To re-run it: docker compose down -v && docker compose up -d
set -euo pipefail

create_service_database() {
  local role=$1 password=$2
  local database="${role}_db"

  # Values are passed as psql variables (:"identifier" / :'literal') so they are quoted safely.
  psql --no-psqlrc -v ON_ERROR_STOP=1 \
    --username "$POSTGRES_USER" --dbname postgres \
    -v role="$role" -v password="$password" -v database="$database" <<'EOSQL'
CREATE ROLE :"role" LOGIN PASSWORD :'password';
CREATE DATABASE :"database" OWNER :"role";
REVOKE CONNECT, TEMPORARY ON DATABASE :"database" FROM PUBLIC;
EOSQL
  echo "created database ${database} owned by role ${role}"
}

create_service_database bet        "${BET_DB_PASSWORD:?BET_DB_PASSWORD must be set}"
create_service_database wallet     "${WALLET_DB_PASSWORD:?WALLET_DB_PASSWORD must be set}"
create_service_database settlement "${SETTLEMENT_DB_PASSWORD:?SETTLEMENT_DB_PASSWORD must be set}"
