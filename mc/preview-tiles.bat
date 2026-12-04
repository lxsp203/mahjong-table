@echo off
rem Offline preview of table + tiles (flat colours, no textures).
rem Keep this file ASCII-only: cmd decodes .bat as the system codepage.
cd /d "%~dp0"

if exist out-tiles rmdir /s /q out-tiles
mkdir out-tiles

javac -encoding UTF-8 -sourcepath src\main\java -d out-tiles src\main\java\mahjong\mc\layout\*.java tools\PreviewTiles.java
if errorlevel 1 (
    echo BUILD FAILED
    exit /b 1
)

java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp out-tiles PreviewTiles
if errorlevel 1 exit /b 1
