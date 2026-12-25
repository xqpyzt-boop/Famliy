#!/usr/bin/env bash
# Tests the migrations on a throwaway database.
# Uses the standard PG* variables (PGHOST, PGUSER, PGPASSWORD) to reach a PostgreSQL 15+ server.
set -euo pipefail
cd "$(dirname "$0")/.."

db="famliy_test_$$"
createdb "$db"
trap 'dropdb --if-exists "$db"; psql -q -d postgres -c "drop role if exists anon, authenticated" || true' EXIT

psql -q -v ON_ERROR_STOP=1 -d "$db" -f tests/00_supabase_stub.sql
for migration in supabase/migrations/*.sql; do
    psql -q -v ON_ERROR_STOP=1 -d "$db" -f "$migration"
done
psql -q -v ON_ERROR_STOP=1 -d "$db" -o /dev/null -f tests/10_backend_test.sql 2>&1 | sed -E 's/^psql:[^ ]+ (NOTICE|ERROR): +/\1 /'
echo "backend tests passed"
