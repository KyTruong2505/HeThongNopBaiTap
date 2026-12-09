#!/bin/sh
cd "$(dirname "$0")"
[ -f dist/client.jar ] || ./build.sh
exec java -jar dist/client.jar
