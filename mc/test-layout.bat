@echo off
rem Layout self-test: pure Java, zero Minecraft dependency, runs in about a second.
rem Run this after changing any number in TableGeom.
rem Keep this file ASCII-only: cmd decodes .bat as the system codepage.
cd /d "%~dp0"

if exist out-layout rmdir /s /q out-layout
mkdir out-layout

rem -sourcepath: LayoutTest / HandOrder import mahjong.core.Tile, which is not in
rem mc\layout. Without it javac can't find the source and this script fails.
javac -encoding UTF-8 -sourcepath src\main\java -d out-layout src\main\java\mahjong\mc\layout\*.java
if errorlevel 1 (
    echo BUILD FAILED
    exit /b 1
)

echo.
java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp out-layout mahjong.mc.layout.LayoutTest
if errorlevel 1 exit /b 1
