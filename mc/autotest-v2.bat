@echo off
rem V2: real disconnect / reconnect against a dedicated server.
rem   1) starts runServer in run-v2 (offline, flat, port 25565, .autoplay-dev + .v2-kick + .v2-table)
rem   2) waits for "Done ("
rem   3) starts the client with .vtest-reconnect: it sits, waits for a running hand,
rem      asks the server to kick it (/mahjong vkick), then reconnects 3 seconds later
rem   4) writes run\vtest-report.txt; then the server is stopped with .v2-stop
rem Requires a desktop (opens a client window). Takes ~2-3 minutes the first time.
rem Keep this file ASCII-only: cmd decodes .bat as the system codepage.
cd /d "%~dp0"

if not exist run-v2 mkdir run-v2
> run-v2\eula.txt echo eula=true
> run-v2\server.properties echo level-type=minecraft\:flat
>> run-v2\server.properties echo level-name=world
>> run-v2\server.properties echo online-mode=false
>> run-v2\server.properties echo max-tick-time=-1
>> run-v2\server.properties echo sync-chunk-writes=false
>> run-v2\server.properties echo server-port=25565
>> run-v2\server.properties echo view-distance=8
>> run-v2\server.properties echo simulation-distance=8
>> run-v2\server.properties echo spawn-protection=0
> run-v2\.autoplay-dev echo dev
> run-v2\.v2-kick echo dev
> run-v2\.v2-table echo dev
del run-v2\.v2-stop 2>nul
del run-v2\vtest-report.txt 2>nul
del run-v2-server.log 2>nul

rem fresh world: the table is placed by the server (.v2-table), old saves would only add noise
if exist run-v2\world rmdir /s /q run-v2\world

start "mahjong-v2-server" cmd /c "gradlew.bat runServer -PrunDir=run-v2 --args=--nogui --console=plain > run-v2-server.log 2>&1"

set /a tries=0
:wait_server
findstr /C:"Done (" run-v2-server.log >nul 2>nul
if not errorlevel 1 goto server_ready
set /a tries+=1
if %tries% geq 180 (
    echo server did not start in 180s - see run-v2-server.log
    > run-v2\.v2-stop echo dev
    exit /b 1
)
rem note: timeout(1) fails when stdin is redirected, so use ping as the sleep
ping -n 2 127.0.0.1 >nul
goto wait_server

:server_ready
echo server is up, starting client...
del run\.vtest-afk 2>nul
del run\.vtest-late 2>nul
del run\.click 2>nul
del run\.idle 2>nul
del run\.map 2>nul
del run\.sit 2>nul
del run\vtest-report.txt 2>nul
> run\.shot echo dev
> run\.vtest-reconnect echo dev

call gradlew.bat runClient --args="--quickPlayMultiplayer 127.0.0.1:25565" --console=plain
set CODE=%errorlevel%

rem ask the server to stop, then give it time to save and exit
> run-v2\.v2-stop echo dev
ping -n 21 127.0.0.1 >nul

del run\.shot 2>nul
del run\.vtest-reconnect 2>nul
del run-v2\.v2-kick 2>nul
del run-v2\.v2-table 2>nul

echo.
echo ===== V2 report =====
if exist run\vtest-report.txt (
    type run\vtest-report.txt
) else (
    echo report missing - the V2 harness did not run
    exit /b 1
)
exit /b %CODE%
