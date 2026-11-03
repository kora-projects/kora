#!/usr/bin/env bash
# usage: with-fakes.sh <command...> -- runs the command while kora-fakes listens on the default ports
source "$(dirname "$0")/env.sh"
$FAKES_BIN -cql-keyspaces=aot ${FAKES_FLAGS:-} > "$W/out/fakes-bg.log" 2>&1 &
FAKES=$!
for i in $(seq 1 50); do grep -q "kora-fakes ready" "$W/out/fakes-bg.log" && break; sleep 0.1; done
if ! kill -0 $FAKES 2>/dev/null; then
  echo "kora-fakes did not start:"; cat "$W/out/fakes-bg.log"; exit 1
fi
"$@"
kill $FAKES
