@echo off
rem Regenerate the GUI atlas into src\main\resources\assets\mahjong\textures\gui\ui.png
rem Coordinates come from mahjong.mc.layout.UiAtlas and colours from UiTheme, so the
rem generator and UiKit can never drift apart.
rem -sourcepath lets javac pull in mahjong.core.Tile (HandOrder / Layout need it) without
rem listing every file. Keep this file ASCII-only.
cd /d "%~dp0"

if exist out-ui rmdir /s /q out-ui
mkdir out-ui

javac -encoding UTF-8 -sourcepath src\main\java -d out-ui src\main\java\mahjong\mc\layout\*.java tools\GenUiTextures.java
if errorlevel 1 (
    echo BUILD FAILED
    exit /b 1
)

java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp out-ui GenUiTextures
if errorlevel 1 exit /b 1
