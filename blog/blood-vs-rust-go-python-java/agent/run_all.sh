#!/bin/sh
# run_all.sh MODEL REPS [JOBS] [TASKS]: every arm x task x repeat, in a shuffled but fixed order. Finished runs are skipped.
# THIS SPENDS MONEY OR USAGE. Run the pilot first: ./run_all.sh MODEL 1 3 sheet
cd "$(dirname "$0")"
for r in $(seq 1 "$2"); do for t in ${4:-sheet sweep logtop}; do for a in blood blood-skill rust go python java; do
  echo "--task $t --arm $a --rep $r"
done; done; done | shuf --random-source=PROMPT.txt | xargs -P "${3:-3}" -L 1 python3 run_agent.py --model "$1" --out "${AGENT_OUT:-raw}"
