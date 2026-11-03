#!/usr/bin/env bash
# usage: train.sh <label> [extra jvm flags...]
# starts kora-fakes (unless NO_FAKES=1), runs the application with -Dkora.aot.training=true and writes
# out/<label>/{app.aot,app.log,fakes.log}; FAKES_FLAGS adds flags to kora-fakes, e.g. -cql= to drop Cassandra
set -u
source "$(dirname "$0")/env.sh"
LABEL=$1; shift
OUT=$W/out/$LABEL
rm -rf "$OUT"; mkdir -p "$OUT"
CP=$(app_classpath)

if [ "${NO_FAKES:-}" != "1" ]; then
  $FAKES_BIN -v -cql-keyspaces=aot ${FAKES_FLAGS:-} > "$OUT/fakes.log" 2>&1 &
  FAKES=$!
  for i in $(seq 1 50); do grep -q "kora-fakes ready" "$OUT/fakes.log" && break; sleep 0.1; done
  if ! kill -0 $FAKES 2>/dev/null; then
    echo "### $LABEL kora-fakes did not start:"; cat "$OUT/fakes.log"; exit 1
  fi
fi

START=$(date +%s%3N)
timeout 180 java -XX:AOTCacheOutput="$OUT/app.aot" -Dkora.aot.training=true "$@" -cp "$CP" aot.Application > "$OUT/app.log" 2>&1
RC=$?
END=$(date +%s%3N)

[ -n "${FAKES:-}" ] && kill $FAKES
echo "### $LABEL rc=$RC took=$((END-START))ms aot=$(du -h "$OUT/app.aot" 2>/dev/null | cut -f1)"
grep -E "AOT training|initialized in" "$OUT/app.log" | cut -c1-300
