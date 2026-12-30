#!/usr/bin/env bash
# Runs every benchmark, strictly one after another. Takes about two and a half hours.
# Usage: scripts/run_all.sh [repeats] [output directory]
set -euo pipefail
cd "$(dirname "$0")/.."
REPS=${1:-3}
OUT=${2:-results}
JAR=build/libs/postgres-job-queue-spring-boot-0.0.1-SNAPSHOT.jar
mkdir -p "$OUT"
rm -f "$OUT"/raw-*.csv

bench() { java -Xmx2g -jar "$JAR" "$@" --reps="$REPS" >> "$OUT/bench.log" 2>&1; }
steal() { awk '/^cpu / {print $9, $2+$3+$4+$5+$6+$7+$8+$9}' /proc/stat 2>/dev/null || echo "0 1"; }

: > "$OUT/bench.log"
read -r steal0 total0 <<< "$(steal)"
{
  date -u +"Started %F %T UTC"
  grep -m1 'model name' /proc/cpuinfo || true
  echo "CPUs: $(nproc), memory: $(awk '/MemTotal/ {printf "%.1f GB", $2/1048576}' /proc/meminfo)"
  uname -sr
  java -version 2>&1 | grep -i 'openjdk version'
  docker exec jobqueue-postgres postgres --version
  docker exec -u postgres jobqueue-postgres sh -c 'cd "$PGDATA" && pg_test_fsync -s 2; rm -f pg_test_fsync.out' | awk '/ops\/sec/ && /fdatasync/ && !seen++'
  docker exec jobqueue-postgres psql -U demo -Atc \
    "SELECT name || '=' || current_setting(name) FROM pg_settings WHERE name IN ('fsync','synchronous_commit','full_page_writes','shared_buffers','max_wal_size','autovacuum_naptime','autovacuum_vacuum_scale_factor') ORDER BY 1"
} > "$OUT/environment.txt"

bench --bench=enqueue --out="$OUT/raw-enqueue.csv"
bench --bench=drain --out="$OUT/raw-drain.csv"
bench --bench=slow-jobs --out="$OUT/raw-slow-jobs.csv"
bench --bench=latency --out="$OUT/raw-latency.csv"

# 1,000 jobs/s for three minutes. "held" runs have another session sit on a snapshot from second 30 to second 105.
sustained() { bench --bench=sustained --rate=1000 --seconds=180 --rep="$rep" --out="$OUT/raw-sustained.csv" "$@"; }
for rep in $(seq "$REPS"); do
  sustained --only=handwritten --label=handwritten
  sustained --only=handwritten --label=handwritten-tuned-autovacuum --tuned
  sustained --only=pgmq --label=pgmq
  sustained --only=db-scheduler --label=db-scheduler
  sustained --only=kafka --label=kafka
  sustained --only=handwritten --label=handwritten-held --hold=30-105
  sustained --only=handwritten-batch50 --label=handwritten-batch50-held --hold=30-105
  sustained --only=pgmq --label=pgmq-held --hold=30-105
  sustained --only=db-scheduler --label=db-scheduler-held --hold=30-105
done

python3 scripts/crash_test.py "$REPS" > "$OUT/crash.md"

read -r steal1 total1 <<< "$(steal)"
{
  date -u +"Finished %F %T UTC"
  awk -v s=$((steal1 - steal0)) -v t=$((total1 - total0)) 'BEGIN {printf "CPU time stolen by the hypervisor: %.2f%%\n", 100 * s / t}'
} >> "$OUT/environment.txt"
python3 scripts/report.py "$OUT" > "$OUT/results.md"
