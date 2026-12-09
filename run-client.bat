@echo off
cd /d "%~dp0"
if not exist dist\client.jar call build.bat
start javaw -jar dist\client.jar
