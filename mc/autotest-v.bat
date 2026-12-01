@echo off
rem V-group scenario runner (real client window). Usage: autotest-v.bat afk^|late
rem   afk  : sit and do nothing -> 15s discard timeout -> kicked + refund (V4)
rem   late : demo hand already running -> sit -> queue -> seated next hand (V3)
rem Requires run\saves\shotworld. Opens a client window; takes ~1-2 minutes.
rem Keep this file ASCII-only: cmd decodes .bat as the system codepage.
cd /d "%~dp0"

set SCENARIO=%1
if "%SCENARIO%"=="" (
    echo usage: autotest-v.bat afk^|late
    exit /b 2
)
if not exist run\saves\shotworld (
    echo run\saves\shotworld missing - create it once with runClient --args="--quickPlaySingleplayer shotworld"
    exit /b 1
)
if not exist run mkdir run

rem clean every dev flag that could change the scenario
del run\.vtest-afk 2>nul
del run\.vtest-late 2>nul
del run\.demo 2>nul
del run\.click 2>nul
del run\.idle 2>nul
del run\.map 2>nul
del run\.sit 2>nul
del run\vtest-report.txt 2>nul

> run\.shot echo dev
> run\.vtest-%SCENARIO% echo dev

call gradlew.bat runClient --args="--quickPlaySingleplayer shotworld" --console=plain
set CODE=%errorlevel%

del run\.shot 2>nul
del run\.demo 2>nul
del run\.vtest-afk 2>nul
del run\.vtest-late 2>nul

echo.
echo ===== V report =====
if exist run\vtest-report.txt (
    type run\vtest-report.txt
) else (
    echo report missing - the V harness did not run
    exit /b 1
)
exit /b %CODE%
