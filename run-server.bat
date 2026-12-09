@echo off
cd /d "%~dp0"
chcp 65001 >nul
if not exist dist\server.jar call build.bat
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -jar dist\server.jar %*
