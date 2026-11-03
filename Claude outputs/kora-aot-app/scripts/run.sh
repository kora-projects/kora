#!/usr/bin/env bash
# usage: run.sh <label> <aot cache path|none> [runs]
# starts the application until init completes (-Dkora.aot.training=true exits right after init) against whatever
# listens on the default ports, prints init/JVM times of each run and the class sources of one extra logged run
set -u
source "$(dirname "$0")/env.sh"
LABEL=$1; CACHE=$2; RUNS=${3:-5}
OUT=$W/out/run-$LABEL
rm -rf "$OUT"; mkdir -p "$OUT"
CP=$(app_classpath)
AOT=()
[ "$CACHE" != "none" ] && AOT=(-XX:AOTCache="$CACHE" -Xlog:aot=error)
FLAGS=(-Dkora.aot.training=true -Dliquibase.analytics.enabled=false)

for i in $(seq 1 "$RUNS"); do
  START=$(date +%s%N)
  timeout 180 java "${AOT[@]}" "${FLAGS[@]}" -cp "$CP" aot.Application > "$OUT/app-$i.log" 2>&1
  RC=$?
  END=$(date +%s%N)
  INIT=$(grep -oE "initialized in [0-9]+ms \(JVM running for [0-9.]+s\)" "$OUT/app-$i.log")
  echo "$LABEL run $i rc=$RC wall=$(( (END-START)/1000000 ))ms $INIT"
done

timeout 180 java "${AOT[@]}" "${FLAGS[@]}" -Xlog:class+load:file="$OUT/classes.txt" -cp "$CP" aot.Application > "$OUT/app-classes.log" 2>&1
TOTAL=$(grep -c "source:" "$OUT/classes.txt")
SHARED=$(grep -c "source: shared objects file" "$OUT/classes.txt")
echo "$LABEL classes: total=$TOTAL from_cache=$SHARED not_cached=$((TOTAL-SHARED))"
