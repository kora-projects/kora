# sourced by every script: W is the work directory on the Linux file system, the sources are copied there
# because jars read from /mnt/c make the measured startup slower
S=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
APP_SRC=$(cd "$S/.." && pwd)
FAKES_SRC=$(cd "$S/../../kora-aot-fakes" && pwd)
W=${KORA_AOT_HOME:-$HOME/kora-aot}
FAKES_BIN=$W/kora-fakes
LIBS=$W/app/build/libs-all
mkdir -p "$W/out"

app_classpath() {
  (cd "$LIBS" && ls kora-aot-app*.jar; ls *.jar | grep -v kora-aot-app) | sed "s|^|$LIBS/|" | paste -sd:
}
