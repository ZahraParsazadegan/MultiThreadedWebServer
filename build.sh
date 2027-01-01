#!/usr/bin/env bash
set -e
cd "$(dirname "$0")"
rm -rf out
javac -Xlint:all --release 21 -d out src/*.java
jar --create --file wserver.jar --main-class WServer -C out .
