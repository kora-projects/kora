#!/usr/bin/env bash
# usage: timings.sh <run label...> -- per-component start times from the first run log of each label
source "$(dirname "$0")/env.sh"
for r in "$@"; do
  echo "== $r"
  grep -E "started in|applied in|initialized in" "$W/out/run-$r/app-1.log" \
    | sed -E 's/^[0-9-]+ ([0-9:.]+) [A-Z]+ +\[[^]]+\] ([a-z]+\.)*/\1 /' | cut -c1-150
done
