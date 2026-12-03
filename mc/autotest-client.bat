@echo off
rem Client-side automatic acceptance: launch the client on the dev world, auto-sit,
rem auto-play and click the input layer through real buttons (no human clicks).
rem Requires run\saves\shotworld (the dev world used by DevAutoShot). Takes ~1.5 minutes.
rem The client writes run\autotest-client-report.txt and stops itself.
rem Keep this file ASCII-only: cmd decodes .bat as the system codepage.
cd /d "%~dp0"

if not exist run\saves\shotworld (
    echo run\saves\shotworld missing - create it once with runClient --args="--quickPlaySingleplayer shotworld"
    exit /b 1
)

rem E1 restores the previous seat from the test world on startup. This test wants a
rem clean "sit down" path, so drop the saved tables/pending data first (test world only).
if exist run\saves\shotworld\data\mahjong_tables.dat del run\saves\shotworld\data\mahjong_tables.dat
if exist run\saves\shotworld\data\mahjong_pending.dat del run\saves\shotworld\data\mahjong_pending.dat

> run\.shot echo dev
> run\.idle echo dev
> run\.click echo dev
del run\autotest-client-report.txt 2>nul

call gradlew.bat runClient --args="--quickPlaySingleplayer shotworld" --console=plain
set CODE=%errorlevel%

del run\.shot 2>nul
del run\.idle 2>nul
del run\.click 2>nul

echo.
echo ===== client autotest report =====
if exist run\autotest-client-report.txt (
    type run\autotest-client-report.txt
) else (
    echo report missing - the client harness did not run
    exit /b 1
)
exit /b %CODE%
