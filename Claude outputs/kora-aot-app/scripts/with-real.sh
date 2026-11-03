#!/usr/bin/env bash
# usage: with-real.sh [--fresh-db] <command...> -- runs the command with the environment of real.env against the real
# containers of deps-up.sh; --fresh-db drops every table first so migrations run again
source "$(dirname "$0")/real.env"
if [ "$1" = "--fresh-db" ]; then
  shift
  docker exec aot-pg psql -q -U postgres -c "DROP SCHEMA IF EXISTS app CASCADE; DROP SCHEMA public CASCADE; CREATE SCHEMA public;" >/dev/null 2>&1
fi
"$@"
