#!/usr/bin/env bash
# usage: bash tests/test.sh   (PORT=xxxx to change the port)
BIN=${1:-$(dirname "$0")/wserver.sh}
PORT=${PORT:-8003}
URL=localhost:$PORT
DIR=$(mktemp -d)
FAIL=0
PID=
trap 'kill $PID 2>/dev/null; rm -rf "$DIR"' EXIT

echo hello > "$DIR/small.txt"
head -c 20000000 /dev/urandom > "$DIR/big.bin"
for i in 1 2 3 4 5 6; do head -c 30000 /dev/urandom > "$DIR/f$i"; done

start() {
    [ -n "$PID" ] && { kill $PID; wait $PID 2>/dev/null; }
    "$BIN" -d "$DIR" -p $PORT "$@" & PID=$!
    for _ in $(seq 50); do (exec 3<>/dev/tcp/127.0.0.1/$PORT) 2>/dev/null && break; sleep 0.1; done
    sleep 0.2
}
check() { if [ "$2" = "$3" ]; then echo "ok   $1"; else echo "FAIL $1: expected $2, got $3"; FAIL=1; fi; }
st() { curl -s -o /dev/null -w "%{http_code}" "$@"; }
stat_of() { curl -s $URL/stats | awk -v k="$1:" '$1==k {print $2}'; }

start -t 4 -b 8 -c 1024
check "existing file" 200 "$(st $URL/small.txt)"
check "missing file"  404 "$(st $URL/nofile.txt)"
check "dot-dot"       403 "$(st --path-as-is $URL/../x)"
check "POST"          501 "$(st -X POST $URL/small.txt)"
check "POST + body"   501 "$(head -c 100000 "$DIR/big.bin" | st -X POST --data-binary @- $URL/stats)"
check "cached file"   200 "$(st $URL/small.txt)"
check "cache hits"    1 "$(stat_of cache_hits)"
check "cache misses"  1 "$(stat_of cache_misses)"
check "spin bad"      400 "$(st "$URL/spin?ms=-1")"
check "spin text"     400 "$(st "$URL/spin?ms=abc")"
check "spin ok"       200 "$(st "$URL/spin?ms=10")"
check "big file intact" "$(md5sum < "$DIR/big.bin")" "$(curl -s $URL/big.bin | md5sum)"

start -t 8 -b 16 -c 100
bad=$(for i in $(seq 300); do echo $((i % 6 + 1)); done |
      xargs -P 30 -I{} sh -c "curl -s $URL/f{} | cmp -s - $DIR/f{} || echo x; curl -s -o /dev/null $URL/stats" | wc -l)
check "300 concurrent downloads with eviction" 0 "$bad"
[ "$(stat_of cache_evictions)" -gt 0 ] && echo "ok   evictions happen" || { echo "FAIL no eviction"; FAIL=1; }

for t in 1 4; do
    start -t $t -b 8
    begin=$(date +%s%N); W=
    for i in 1 2 3 4; do curl -s -o /dev/null "$URL/spin?ms=1000" & W="$W $!"; done
    wait $W
    secs=$(( ($(date +%s%N) - begin + 500000000) / 1000000000 ))
    check "4 spins with -t $t (seconds)" $((4 / t)) $secs
done

start -t 1 -b 8 -s SFF
curl -s -o /dev/null "$URL/spin?ms=1000" & A=$!; sleep 0.2
(curl -s -o /dev/null $URL/big.bin; date +%s%N > "$DIR/t_big") & B=$!; sleep 0.2
(curl -s -o /dev/null $URL/small.txt; date +%s%N > "$DIR/t_small") & C=$!
wait $A $B $C
first=$([ "$(cat "$DIR/t_small")" -lt "$(cat "$DIR/t_big")" ] && echo small || echo big)
check "SFF serves the small file first" small $first

for args in "-t 0" "-b 0" "-p 80" "-s XYZ" "-c -1" "-t abc"; do
    timeout 10 "$BIN" $args >/dev/null 2>&1; rc=$?
    check "rejects $args" 1 $rc
done
exit $FAIL
