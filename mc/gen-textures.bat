@echo off
rem Regenerate table textures into src\main\resources\assets\mahjong\textures\block\
rem Keep this file ASCII-only: cmd decodes .bat as the system codepage.
cd /d "%~dp0"

if not exist out-tools mkdir out-tools

javac -encoding UTF-8 -d out-tools tools\GenTableTextures.java
if errorlevel 1 (
    echo BUILD FAILED
    exit /b 1
)

java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp out-tools GenTableTextures
if errorlevel 1 exit /b 1
