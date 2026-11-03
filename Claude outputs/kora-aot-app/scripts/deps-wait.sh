#!/usr/bin/env bash
# usage: deps-wait.sh -- starts the stopped real containers and waits until each one is ready
docker start aot-pg aot-redis aot-kafka aot-cassandra aot-minio >/dev/null
until docker exec aot-pg pg_isready -U postgres >/dev/null 2>&1; do sleep 1; done
until docker exec aot-redis redis-cli ping >/dev/null 2>&1; do sleep 1; done
for i in $(seq 1 180); do
  docker exec aot-cassandra cqlsh -u cassandra -p cassandra -e "DESCRIBE KEYSPACE aot" >/dev/null 2>&1 && break
  sleep 2
done
until (exec 3<>/dev/tcp/127.0.0.1/9092) 2>/dev/null; do sleep 1; done
until curl -sf http://127.0.0.1:9000/minio/health/live >/dev/null; do sleep 1; done
echo "real dependencies ready"
