@echo off
rem Logic layer self-test: pure Java, zero Minecraft dependency, about 20 seconds.
rem Only these packages are compiled, WITHOUT the Forge/MC classpath on purpose:
rem if anyone ever adds "import net.minecraft..." under them, this build fails.
rem Keep this file ASCII-only: cmd decodes .bat as the system codepage.
cd /d "%~dp0"

if exist out-logic rmdir /s /q out-logic
mkdir out-logic
if exist sources-logic.txt del sources-logic.txt

for %%d in (core ai game economy test) do dir /s /b src\main\java\mahjong\%%d\*.java >> sources-logic.txt

javac -encoding UTF-8 -d out-logic @sources-logic.txt
if errorlevel 1 (
    echo BUILD FAILED
    exit /b 1
)

echo.
echo ===== rule engine =====
java -Dstdout.encoding=UTF-8 -cp out-logic mahjong.test.SelfTest
if errorlevel 1 exit /b 1

echo.
echo ===== AI =====
java -Dstdout.encoding=UTF-8 -cp out-logic mahjong.test.AiTest
if errorlevel 1 exit /b 1

echo.
echo ===== table =====
java -Dstdout.encoding=UTF-8 -cp out-logic mahjong.test.TableTest
if errorlevel 1 exit /b 1

echo.
echo ===== wallet =====
java -Dstdout.encoding=UTF-8 -cp out-logic mahjong.test.WalletTest
if errorlevel 1 exit /b 1

echo.
echo ===== driver =====
java -Dstdout.encoding=UTF-8 -cp out-logic mahjong.test.TableDriverTest
if errorlevel 1 exit /b 1

