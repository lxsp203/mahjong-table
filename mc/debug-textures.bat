@echo off
rem Temporary: paint the three table textures solid colours so a screenshot shows
rem which face uses which texture. Run gen-textures.bat afterwards to restore.
rem Keep this file ASCII-only (cmd codepage).
cd /d "%~dp0"

if not exist out-tools mkdir out-tools

javac -encoding UTF-8 -d out-tools tools\DebugTextures.java
if errorlevel 1 exit /b 1

java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp out-tools DebugTextures
if errorlevel 1 exit /b 1
