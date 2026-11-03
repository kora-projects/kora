#!/usr/bin/env bash
# time until kora-fakes is ready, and until the real containers are ready from a stopped state
source "$(dirname "$0")/env.sh"
docker stop aot-pg aot-redis aot-kafka aot-cassandra aot-minio >/dev/null
START=$(date +%s%N)
$FAKES_BIN > "$W/out/fakes-cost.log" 2>&1 &
FAKES=$!
until grep -q "kora-fakes ready" "$W/out/fakes-cost.log"; do sleep 0.005; done
echo "kora-fakes ready in $(( ($(date +%s%N)-START)/1000000 ))ms, RSS $(grep VmRSS /proc/$FAKES/status | awk '{print $2/1024 "MB"}')"
kill $FAKES; sleep 0.5
START=$(date +%s%N)
bash "$S/deps-wait.sh" >/dev/null
echo "real containers ready in $(( ($(date +%s%N)-START)/1000000 ))ms"
docker stats --no-stream --format '{{.Name}} {{.MemUsage}}' | grep aot
