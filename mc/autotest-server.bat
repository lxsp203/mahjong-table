@echo off
rem Server-side automatic acceptance: place a table, seat 4 mock players, play 3 hands
rem (including a 33b kick) and write run-autotest\autotest-report.txt. No client needed.
rem Takes about 3 minutes; the server stops itself when done.
rem Keep this file ASCII-only: cmd decodes .bat as the system codepage.
cd /d "%~dp0"

if not exist run-autotest mkdir run-autotest
> run-autotest\eula.txt echo eula=true
> run-autotest\server.properties echo level-type=minecraft\:flat
>> run-autotest\server.properties echo level-name=world
>> run-autotest\server.properties echo online-mode=false
>> run-autotest\server.properties echo max-tick-time=-1
>> run-autotest\server.properties echo sync-chunk-writes=false
> run-autotest\.autotest-dev echo autotest

call gradlew.bat runServer -PrunDir=run-autotest --args="--nogui" --console=plain
set CODE=%errorlevel%

echo.
echo ===== autotest report =====
if exist run-autotest\autotest-report.txt (
    type run-autotest\autotest-report.txt
) else (
    echo report missing - the harness did not run
    exit /b 1
)
exit /b %CODE%
