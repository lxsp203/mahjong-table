#!/bin/sh
# 编译并运行全部自检。需要 JDK 17+。
cd "$(dirname "$0")" || exit 1

rm -rf out && mkdir -p out
find src -name '*.java' > sources.txt

javac -encoding UTF-8 -d out @sources.txt || exit 1

echo
echo "===== rule engine ====="
java -cp out mahjong.test.SelfTest || exit 1

echo
echo "===== AI ====="
java -cp out mahjong.test.AiTest || exit 1

echo
echo "===== table ====="
java -cp out mahjong.test.TableTest || exit 1