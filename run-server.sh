#!/bin/sh
cd "$(dirname "$0")"
[ -f dist/server.jar ] || ./build.sh
exec java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -jar dist/server.jar "$@"
