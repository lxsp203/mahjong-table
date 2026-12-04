@echo off
rem Regenerate table textures into src\main\resources\assets\mahjong\textures\block\
rem The zone layout comes from mahjong.mc.layout.TableGeom, so the texture and the
rem tile layout can never drift apart. Keep this file ASCII-only (cmd codepage).
cd /d "%~dp0"

if exist out-tools rmdir /s /q out-tools
mkdir out-tools

javac -encoding UTF-8 -sourcepath src\main\java -d out-tools src\main\java\mahjong\mc\layout\*.java tools\GenTableTextures.java tools\TileArt.java
if errorlevel 1 (
    echo BUILD FAILED
    exit /b 1
)

java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp out-tools GenTableTextures
if errorlevel 1 exit /b 1
