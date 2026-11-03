#!/usr/bin/env bash
# copies kora-aot-fakes and kora-aot-app into the work directory, builds the kora-fakes binary and the application jars
set -e
source "$(dirname "$0")/env.sh"
KORA_REPO=$(cd "$APP_SRC/../.." && pwd)
export PATH="$HOME/go-sdk/bin:$PATH"

mkdir -p "$W/fakes" "$W/app"
rsync -a --delete "$FAKES_SRC/" "$W/fakes/"
(cd "$W/fakes" && go mod tidy && go vet ./... && CGO_ENABLED=0 go build -o "$FAKES_BIN" .)
echo "kora-fakes: $(du -h "$FAKES_BIN" | cut -f1)"

rsync -a --delete --exclude build --exclude .gradle --exclude gradle --exclude gradlew --exclude scripts "$APP_SRC/" "$W/app/"
cd "$W/app"
if [ ! -f gradlew ]; then
  cp "$KORA_REPO/gradlew" .
  mkdir -p gradle/wrapper
  cp "$KORA_REPO"/gradle/wrapper/gradle-wrapper.* gradle/wrapper/
  sed -i 's/\r$//' gradlew
  chmod +x gradlew
fi
./gradlew --console=plain -q jar copyLibs
echo "application: $(ls "$LIBS" | wc -l) jars"
