#!/usr/bin/env bash
# usage: diff.sh [run A] [run B] -- classes loaded outside the cache in two measured runs, grouped by package prefix
source "$(dirname "$0")/env.sh"
A=${1:-real-F}; B=${2:-real-R}
miss() { grep "source:" "$W/out/run-$1/classes.txt" | grep -v "shared objects file" | awk '{print $2}' | sed -E 's/\$\$Lambda.*|\$[0-9]+$//' | sort -u; }
miss "$A" > "$W/out/miss-$A"; miss "$B" > "$W/out/miss-$B"
echo "only missing with $A: $(comm -23 "$W/out/miss-$A" "$W/out/miss-$B" | wc -l)"
comm -23 "$W/out/miss-$A" "$W/out/miss-$B" | grep -v -E '\$\$|/0x|Proxy' | awk -F. '{print $1"."$2"."$3"."$4}' | sort | uniq -c | sort -rn | head -15
echo "only missing with $B: $(comm -13 "$W/out/miss-$A" "$W/out/miss-$B" | wc -l)"
comm -13 "$W/out/miss-$A" "$W/out/miss-$B" | grep -v -E '\$\$|/0x|Proxy' | awk -F. '{print $1"."$2"."$3"."$4}' | sort | uniq -c | sort -rn | head -15
echo "missing in both: $(comm -12 "$W/out/miss-$A" "$W/out/miss-$B" | wc -l)"
