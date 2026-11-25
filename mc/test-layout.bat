@echo off
rem 布局自检：纯 Java，零 Minecraft 依赖，秒级跑完。
rem 改 TableGeom 里任何一个数字之后，先跑这个。
cd /d "%~dp0"

if exist out-layout rmdir /s /q out-layout
mkdir out-layout

javac -encoding UTF-8 -d out-layout src\main\java\mahjong\mc\layout\*.java
if errorlevel 1 (
    echo BUILD FAILED
    exit /b 1
)

echo.
java -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp out-layout mahjong.mc.layout.LayoutTest
if errorlevel 1 exit /b 1
