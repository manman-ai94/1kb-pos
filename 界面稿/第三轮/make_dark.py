# -*- coding: utf-8 -*-
"""把第三轮的浅色画板（R3_*.dc.html）换一套颜色，生成深色版（D_*.dc.html）。
只换颜色，不动版式。颜色的规矩：炭黑底、暖白字、金色只给主按钮和重点。
用法：python3 make_dark.py <画板文件夹>
"""
import glob
import io
import os
import re
import sys

DIR = sys.argv[1]

GOLD = "#E0C27C"   # 金色：主按钮、选中的线、比例条
BG = "#0B0B0C"     # 最底下的颜色、顶部的带子
SURF = "#18181A"   # 内容区、面板
ELEV = "#232325"   # 空桌、输入框
BTN2 = "#2E2E31"   # 次要按钮
LINE1 = "#2A2A2D"  # 细线
LINE2 = "#3A3A3D"  # 线框
TXT = "#F0EFEC"    # 主要文字（暖白）
TXT2 = "#C9C8C4"   # 次要文字
GRAYD = "#9B9A97"  # 最淡的文字
REDD = "#E0705C"   # 朱砂红在深色上要亮一点才看得清
WARM = "#E9E4D8"   # 在座的桌：暖白色块
INK = "#111111"


def fix_style(s):
    if "background: #111111" in s and "object-fit" not in s:
        if "border: 1px solid #111111" in s and "height: 38px" in s:          # 选中的选项
            s = (s.replace("border: 1px solid #111111", "border: 1px solid " + GOLD)
                  .replace("background: #111111", "background: rgba(224, 194, 124, 0.14)").replace("color: #FFFFFF", "color: " + GOLD))
        elif re.search(r"(?:^|; )height: (46|48|54|56)px", s):                # 主按钮、对勾圆
            s = s.replace("background: #111111", "background: " + GOLD).replace("color: #FFFFFF", "color: @INK@")
        elif "width: 74px" in s:                                               # 导航里选中的那一项
            s = s.replace("background: #111111", "background: rgba(255, 255, 255, 0.16)")
        elif re.search(r"(?:^|; )height: (2|3|18)px", s):                      # 选中的线、比例条
            s = s.replace("background: #111111", "background: " + GOLD)
        else:                                                                  # 小按钮
            s = s.replace("background: #111111", "background: " + BTN2)
    if "background: #FFFFFF" in s and "width: 6px" not in s:
        if "border: 0" in s:                                                   # 深色条上的白按钮 -> 金色主按钮
            s = s.replace("background: #FFFFFF", "background: " + GOLD).replace("color: #111111", "color: @INK@")
        elif "border: 1px solid #DCDCDC" in s:                                 # 线框按钮
            s = s.replace("background: #FFFFFF", "background: transparent")
        elif "border: 1px solid #111111" in s:
            s = s.replace("background: #FFFFFF", "background: transparent").replace("border: 1px solid #111111", "border: 1px solid " + TXT)
        else:                                                                  # 内容区、面板
            s = s.replace("background: #FFFFFF", "background: " + SURF)
    if "width: 248px; height: 248px" in s:                                     # 收款码必须是白底
        s += "; background: @WHITE@"
    s = s.replace("color: #111111", "color: " + TXT).replace("color: #4A4A4A", "color: " + TXT2).replace("color: #6B6B6B", "color: " + GRAYD)
    s = s.replace("border-top: 1px solid #111111", "border-top: 1px solid #77767A")
    s = s.replace("#EDEDED", LINE1).replace("#F0F0F0", LINE1).replace("#DCDCDC", LINE2)
    s = s.replace("background: #F5F5F5", "background: " + ELEV).replace("background: #F2F2F2", "background: " + BTN2)
    s = s.replace("#B5402E", REDD)
    s = s.replace("rgba(18, 18, 18, 0.88)", "rgba(52, 52, 55, 0.9)")
    s = s.replace("rgba(255, 255, 255, 0.86)", "rgba(44, 44, 47, 0.88)").replace("0.5px solid rgba(0, 0, 0, 0.08)", "0.5px solid rgba(255, 255, 255, 0.1)")
    s = s.replace("background: #121212", "background: " + BG)
    return s


def tile(m):
    t = m.group(0)
    t = t.replace("background: #121212", "background: @WARM@").replace("color: #FFFFFF", "color: @INK@")
    t = t.replace("rgba(255, 255, 255, 0.62)", "rgba(17, 17, 17, 0.6)")
    return t.replace("background: #B5402E; color: @INK@", "background: #B5402E; color: #FFFFFF")


for path in sorted(glob.glob(os.path.join(DIR, "R3_*.dc.html"))):
    html = io.open(path, encoding="utf-8").read()
    html = re.sub(r'<a href="#" class="tap" style="[^"]*border-radius: 12px; background: #121212;.*?</a>', tile, html, flags=re.S)
    # 金色按钮里的小字和对勾要换成深色
    html = html.replace("letter-spacing: 0.02em; color: rgba(255, 255, 255, 0.62)", "letter-spacing: 0.02em; color: rgba(17, 17, 17, 0.62)")
    html = html.replace('stroke="#FFFFFF" stroke-width="2.2"', 'stroke="#111111" stroke-width="2.2"')
    html = re.sub(r'style="([^"]*)"', lambda m: 'style="%s"' % fix_style(m.group(1)), html)
    html = html.replace('stroke="#111111" stroke-width="1.5"', 'stroke="%s" stroke-width="1.5"' % TXT)
    html = html.replace('stroke="#111111" stroke-width="1.6"', 'stroke="%s" stroke-width="1.6"' % TXT)
    html = html.replace('stroke="#111111" stroke-width="1.4"', 'stroke="%s" stroke-width="1.4"' % TXT)
    html = html.replace("@INK@", INK).replace("@WARM@", WARM).replace("@WHITE@", "#FFFFFF")
    html = re.sub(r"<title>第三轮：(.*?)</title>", r"<title>第三轮深色：\1</title>", html)
    out = os.path.join(DIR, "D_" + os.path.basename(path)[3:])
    io.open(out, "w", encoding="utf-8").write(html)
    print(os.path.basename(out))
