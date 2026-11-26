#!/bin/sh
# Logic layer self-test: pure Java, zero Minecraft dependency.
# Only these four packages are compiled, WITHOUT the Forge/MC classpath on purpose:
# if anyone ever adds "import net.minecraft..." under them, this build fails.
cd "$(dirname "$0")" || exit 1

rm -rf out-logic && mkdir -p out-logic
find src/main/java/mahjong/core src/main/java/mahjong/ai src/main/java/mahjong/game src/main/java/mahjong/test -name "*.java" > sources-logic.txt

javac -encoding UTF-8 -d out-logic @sources-logic.txt || exit 1

echo
echo "===== rule engine ====="
java -cp out-logic mahjong.test.SelfTest || exit 1

echo
echo "===== AI ====="
java -cp out-logic mahjong.test.AiTest || exit 1

echo
echo "===== table ====="
java -cp out-logic mahjong.test.TableTest || exit 1

