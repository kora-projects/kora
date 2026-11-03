#!/usr/bin/env bash
# Trains one cache against kora-fakes alone with no environment at all (F: every address is a placeholder of the
# training config) and one against real containers with real.env (R), both on an already migrated database like a
# production start, then measures startup against the real containers without a cache, with F and with R.
# Zeebe, OTLP and the gRPC service have no container here, kora-fakes serves them in the R runs too.
set -u
source "$(dirname "$0")/env.sh"
RUNS=${RUNS:-5}
STATE=$W/out/pg-state.json
ONLY_GRPC_HTTP="-pg= -cql= -redis= -s3= -kafka=0"

docker stop aot-pg aot-redis aot-kafka aot-cassandra aot-minio >/dev/null 2>&1
rm -f "$STATE"
FAKES_FLAGS="-pg-state=$STATE" bash "$S/train.sh" F-migrate >/dev/null || exit 1
FAKES_FLAGS="-pg-state=$STATE" bash "$S/train.sh" F || exit 1

bash "$S/deps-wait.sh"
bash "$S/with-real.sh" --fresh-db true
FAKES_FLAGS="$ONLY_GRPC_HTTP" bash "$S/with-real.sh" bash "$S/train.sh" R-migrate >/dev/null
FAKES_FLAGS="$ONLY_GRPC_HTTP" bash "$S/with-real.sh" bash "$S/train.sh" R

export FAKES_FLAGS="$ONLY_GRPC_HTTP"
bash "$S/with-real.sh" bash "$S/with-fakes.sh" bash "$S/run.sh" real-none none "$RUNS"
bash "$S/with-real.sh" bash "$S/with-fakes.sh" bash "$S/run.sh" real-F "$W/out/F/app.aot" "$RUNS"
bash "$S/with-real.sh" bash "$S/with-fakes.sh" bash "$S/run.sh" real-R "$W/out/R/app.aot" "$RUNS"
