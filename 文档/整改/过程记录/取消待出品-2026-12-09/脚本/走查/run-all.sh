#!/bin/bash
# 把面板走查整套跑一遍：建临时店 → 各段 → 删临时店。连本机后端，演示店不动。
# 2026-12-08 新导航以后：B1 B2 B3 C1 D0 D1 D2 E1 H2 照新的入口改过，J1 J2 是新加的两段（要接在 H2 后面）。
# K1 也是新加的：把"收一桌的钱"实际点一遍数下数（店主 9 下、店员 8 下），放最后。
# 2026-12-09 取消"待出品"以后拷到这里改了：A2 A5 D1 E1 F1 G1 G5 H1 H2 J1 K1 里点"出品"、待出品清单、清台点两下的地方换成新规矩下该看到的
# （下单就算出品、清台一下、退单面板默认"已出品"能点成"未出品"）；K1 变成店主 8 下、店员 7 下。
cd "$(dirname "$0")"
echo "开始 $(date '+%H:%M:%S')"
node shop-setup.mjs || { echo "建临时店失败"; exit 1; }
# 每段开头清一下模拟器给这个小程序存的文件（只清 file 这一类：没存成的截图、模拟器自己的日志；登录状态不动）。
# 不清的话截图攒到十几 MB 以后，模拟器就报 saveFile:fail exceeded the maximum size of the file storage limit
CLI=/Applications/wechatwebdevtools.app/Contents/MacOS/cli
PROJ=/Users/man/酒吧收银系统/代码/app/dist/build/mp-weixin
for f in A1 A2 A3 A4 A5 B1 B2 B3 C1 D0 D1 D2 E1 F1 G1 G2 G3 G4 G5 H1 H2 J1 J2 K1; do
  "$CLI" cache --clean file --project "$PROJ" > /dev/null 2>&1 || echo "（清模拟器的文件没成，接着跑）"
  echo "---- flow$f $(date '+%H:%M:%S') ----"
  node "flow$f.mjs" 2>&1 | tail -60 | cut -c1-400
  echo "(flow$f 退出码 ${PIPESTATUS[0]})"
done
echo "---- 删临时店 $(date '+%H:%M:%S') ----"
node shop-del.mjs
echo "结束 $(date '+%H:%M:%S')"
