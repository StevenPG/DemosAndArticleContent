#!/usr/bin/env bash
# What one claim costs before and after 50,000 finished jobs, while another session holds a snapshot open.
set -euo pipefail
PSQL="docker exec -i jobqueue-postgres psql -U demo -X -v ON_ERROR_STOP=1 -qAt"

claim() {
  $PSQL <<'SQL' | sed 's/^ *//' | awk '/Index Scan using job_run_at/ {print; f=1} /Buffers/ && f {print "  " $0; f=0}'
SET enable_seqscan = off; -- the clean table is so small that a sequential scan would win
BEGIN;
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF)
SELECT id FROM job WHERE run_at <= now() AND attempts < max_attempts
ORDER BY run_at, id LIMIT 1 FOR UPDATE SKIP LOCKED;
ROLLBACK;
SQL
}

$PSQL -c "TRUNCATE job"
echo "== one waiting job, clean table"
$PSQL -c "INSERT INTO job (payload) VALUES ('{}')" -c "VACUUM ANALYZE job"
claim

# The holder reads an unrelated table and then sits in its transaction.
$PSQL -c "SET application_name = 'holder'" -c "BEGIN ISOLATION LEVEL REPEATABLE READ" \
  -c "SELECT count(*) FROM orders" -c "SELECT pg_sleep(600)" > /dev/null 2>&1 &
sleep 2
$PSQL -c "INSERT INTO job (payload, run_at) SELECT '{}', now() - interval '1 hour' FROM generate_series(1, 50000)" \
      -c "DELETE FROM job WHERE run_at < now() - interval '30 minutes'" -c "VACUUM job"
echo "== 50,000 finished jobs later, vacuumed, snapshot still held"
claim

$PSQL -c "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE application_name = 'holder'" > /dev/null
wait || true
$PSQL -c "VACUUM job"
echo "== snapshot released, vacuumed again"
claim
$PSQL -c "TRUNCATE job"
