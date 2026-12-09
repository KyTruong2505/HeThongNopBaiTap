#!/bin/sh
# Biên dịch và đóng gói server.jar / client.jar vào thư mục dist/
set -e
cd "$(dirname "$0")"
rm -rf out dist
mkdir -p out dist
javac --release 17 -encoding UTF-8 -d out $(find src -name '*.java')
printf 'Main-Class: server.ServerMain\n' > out/server.mf
printf 'Main-Class: client.ClientMain\n' > out/client.mf
jar cfm dist/server.jar out/server.mf -C out common -C out server
jar cfm dist/client.jar out/client.mf -C out common -C out client
echo "Đã tạo dist/server.jar và dist/client.jar"
