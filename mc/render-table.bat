@echo off
rem Offline render of the mahjong table: real atlas textures + perspective camera
rem + per-pixel z-buffer + soft shadow. Geometry and UVs are the ones the game
rem renderer uses (TableParts / TileAtlas / table_atlas.png).
rem Keep this file ASCII-only (cmd codepage).
cd /d "%~dp0"

if exist out-render rmdir /s /q out-render
mkdir out-render

javac -encoding UTF-8 -sourcepath src\main\java -d out-render src\main\java\mahjong\mc\layout\*.java tools\RenderTable.java
if errorlevel 1 (
    echo BUILD FAILED
    exit /b 1
)

rem optional first arg = output dir (default: docs)
java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp out-render RenderTable %*
if errorlevel 1 exit /b 1
