#!/usr/bin/env bash
# Repeats the tests and the main Postgres benchmarks on another Postgres image. Takes about 15 minutes.
# Deletes the containers and their data first, and leaves the new ones running.
# Usage: scripts/other_postgres.sh postgres:19 results/postgres-19
set -euo pipefail
cd "$(dirname "$0")/.."
export PG_IMAGE=$1
OUT=$2
JAR=build/libs/postgres-job-queue-spring-boot-0.0.1-SNAPSHOT.jar
mkdir -p "$OUT"
rm -f "$OUT"/raw-*.csv

docker compose down -v
docker compose up -d --wait
{
  docker exec jobqueue-postgres postgres --version
  docker exec jobqueue-postgres psql -U demo -Atc \
    "SELECT name || '=' || current_setting(name) FROM pg_settings WHERE name IN ('fsync','synchronous_commit','shared_buffers','autovacuum_vacuum_scale_factor','autovacuum_vacuum_cost_limit','shared_preload_libraries') ORDER BY 1"
} > "$OUT/environment.txt"
./gradlew test | grep -E 'PASSED|FAILED|SKIPPED|after rollback|BUILD' | sed 's/^ *//' > "$OUT/tests.txt"

java -Xmx2g -jar "$JAR" --bench=drain --only=handwritten,handwritten-batch50,db-scheduler --reps=3 --out="$OUT/raw-drain.csv" > /dev/null 2>&1
for c in handwritten handwritten-batch50; do
  java -Xmx2g -jar "$JAR" --bench=sustained --only=$c --label=$c-held --rate=1000 --seconds=180 --hold=30-105 \
    --out="$OUT/raw-sustained.csv" > /dev/null 2>&1
done
