@echo off
rem Offline isometric preview of the table. Reads the same TableParts geometry the
rem in-game renderer uses. Keep this file ASCII-only (cmd codepage).
cd /d "%~dp0"

if exist out-preview rmdir /s /q out-preview
mkdir out-preview

javac -encoding UTF-8 -sourcepath src\main\java -d out-preview src\main\java\mahjong\mc\layout\*.java tools\PreviewTable.java
if errorlevel 1 (
    echo BUILD FAILED
    exit /b 1
)

java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp out-preview PreviewTable
if errorlevel 1 exit /b 1
