#!/bin/bash
# 把 12-06 的面板走查整套重跑一遍：建临时店 → 各段 → 删临时店。连本机后端，演示店不动。
cd "$(dirname "$0")"
echo "开始 $(date '+%H:%M:%S')"
node shop-setup.mjs || { echo "建临时店失败"; exit 1; }
for f in A1 A2 A3 A4 A5 B1 B2 B3 C1 D0 D1 D2 E1 F1 G1 G2 G3 G4 G5; do
  echo "---- flow$f $(date '+%H:%M:%S') ----"
  node "flow$f.mjs" 2>&1 | tail -60 | cut -c1-400
  echo "(flow$f 退出码 ${PIPESTATUS[0]})"
done
echo "---- 删临时店 $(date '+%H:%M:%S') ----"
node shop-del.mjs
echo "结束 $(date '+%H:%M:%S')"
