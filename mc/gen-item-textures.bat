@echo off
rem Regenerate the three 16x16 item icons (pixel art, no anti-aliasing) into
rem src\main\resources\assets\mahjong\textures\item\*.png, plus docs\items-preview.png.
rem The generator writes pixels directly (no Graphics2D shapes), so the art is stable
rem across machines. Keep this file ASCII-only: cmd decodes .bat as the codepage.
cd /d "%~dp0"

if exist out-items rmdir /s /q out-items
mkdir out-items

javac -encoding UTF-8 -d out-items tools\GenItemTextures.java
if errorlevel 1 (
    echo BUILD FAILED
    exit /b 1
)

java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -Djava.awt.headless=true -cp out-items GenItemTextures
if errorlevel 1 exit /b 1
