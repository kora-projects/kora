#!/usr/bin/env bash
# creates the real dependencies on the default ports and waits until each one is ready;
# Zeebe, the OTLP collector and the gRPC service of the application have no container, kora-fakes serves them
set -u
source "$(dirname "$0")/env.sh"
docker rm -f aot-pg aot-redis aot-kafka aot-cassandra aot-minio >/dev/null 2>&1
docker run -d --name aot-pg -p 5432:5432 -e POSTGRES_PASSWORD=postgres postgres:17-alpine >/dev/null
docker run -d --name aot-redis -p 6379:6379 redis:7-alpine >/dev/null
docker run -d --name aot-kafka -p 9092:9092 apache/kafka-native:4.4.0 >/dev/null
docker run -d --name aot-cassandra -p 9042:9042 -e MAX_HEAP_SIZE=512M -e HEAP_NEWSIZE=128M \
  -e CASSANDRA_AUTHENTICATOR=PasswordAuthenticator cassandra:4.1 >/dev/null
docker run -d --name aot-minio -p 9000:9000 -e MINIO_ROOT_USER=minio -e MINIO_ROOT_PASSWORD=minio123 \
  pgsty/minio:RELEASE.2026-08-04T00-00-00Z server /data >/dev/null
for i in $(seq 1 180); do
  docker exec aot-cassandra cqlsh -u cassandra -p cassandra -e "CREATE KEYSPACE IF NOT EXISTS aot WITH replication = {'class':'SimpleStrategy','replication_factor':1}" >/dev/null 2>&1 && break
  sleep 2
done
until curl -sf http://127.0.0.1:9000/minio/health/live >/dev/null; do sleep 1; done
docker exec aot-minio mkdir -p /data/bucket
bash "$S/deps-wait.sh"
