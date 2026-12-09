@echo off
rem Bien dich va dong goi server.jar / client.jar vao thu muc dist\
cd /d "%~dp0"
if exist out rmdir /s /q out
if exist dist rmdir /s /q dist
mkdir out dist
dir /s /b src\*.java > out\sources.txt
javac --release 17 -encoding UTF-8 -d out @out\sources.txt || exit /b 1
echo Main-Class: server.ServerMain> out\server.mf
echo Main-Class: client.ClientMain> out\client.mf
jar cfm dist\server.jar out\server.mf -C out common -C out server
jar cfm dist\client.jar out\client.mf -C out common -C out client
echo Da tao dist\server.jar va dist\client.jar
