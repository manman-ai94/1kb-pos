# -*- coding: utf-8 -*-
"""把第三轮的浅色画板（R3_*.dc.html）换成美化版的样子（黑银底加点缀色），生成 V2_*.dc.html。
酒单、桌台、老板首页三张是手工做的（gen_v2.py），这里不动它们，只处理其余十三张。
用法：python3 make_v2.py <画板文件夹>
"""
import glob
import io
import os
import re
import sys

DIR = sys.argv[1]
SKIP = {"R3_Menu.dc.html", "R3_StaffTables.dc.html", "R3_Boss.dc.html"}

BG, SURF, ELEV, BTN2 = "#09090A", "#141416", "#1C1C1F", "#2A2A2E"
LINE1, LINE2 = "#242427", "#3A3A3F"
TXT, TXT2, MUTE = "#F3F3F5", "#B9B9C0", "#85858C"
AMBER, GREEN, RED, BLUE, VIOLET = "#F2B544", "#3DD68C", "#FF6B57", "#5B9DFF", "#A98BFF"
SILVER = "background: linear-gradient(180deg, #FCFCFD 0%, #C4C6CD 100%)"
SILVER_BAR = "background: linear-gradient(90deg, #8A8C95, #F3F3F5)"
GLASS_BG = "rgba(38, 38, 42, 0.86)"
ICONS = {
    "今天": "M4 11l8-7 8 7v8a1 1 0 0 1-1 1h-4v-6h-6v6H5a1 1 0 0 1-1-1z",
    "记账": "M6 4h11a1 1 0 0 1 1 1v15H7a1 1 0 0 1-1-1zM9 9h6M9 13h6",
    "业绩": "M5 20v-8M12 20V5M19 20v-6",
    "我的": "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4.5 20a7.5 7.5 0 0 1 15 0",
    "桌台": "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z",
    "存酒": "M10 3h4v4l2 3v10a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1V10l2-3z",
    "交班": "M7 8h11l-3-3M17 16H6l3 3",
}


def dot(color):
    return ('<span aria-hidden="true" style="display: inline-block; width: 7px; height: 7px; border-radius: 7px; background: %s; margin-right: 7px; '
            'vertical-align: 1px"></span>' % color)


def nav_item(m):
    on = "background: #111111" in m.group(1)
    name = m.group(2)
    color = "#FFFFFF" if on else MUTE
    bg = "background: rgba(255, 255, 255, 0.12); " if on else ""
    return ('<a href="#" class="tap" style="width: 74px; height: 48px; border-radius: 24px; %sdisplay: flex; flex-direction: column; align-items: center; '
            'justify-content: center; gap: 3px; font-size: 10px; line-height: 12px; font-weight: %d; color: @KEEP@%s"><svg aria-hidden="true" width="22" height="22" '
            'viewBox="0 0 24 24" fill="none" stroke="%s" stroke-width="1.61" stroke-linecap="round" stroke-linejoin="round"><path d="%s"></path></svg>%s</a>'
            % (bg, 600 if on else 400, color, color, ICONS[name], name))


def fix_style(s):
    if "@KEEP@" in s:
        return s.replace("@KEEP@", "")
    if "left: 40px; right: 40px; bottom: 28px; height: 58px" in s:                # 底部导航的外壳
        s = s.replace("left: 40px; right: 40px; bottom: 28px; height: 58px", "left: 30px; right: 30px; bottom: 26px; height: 64px").replace("border-radius: 29px", "border-radius: 32px")
    if "background: #111111" in s and "object-fit" not in s:
        if "border: 1px solid #111111" in s and "height: 38px" in s:               # 选中的选项
            s = (s.replace("border: 1px solid #111111", "border: 1px solid rgba(255, 255, 255, 0.75)")
                  .replace("background: #111111", "background: rgba(255, 255, 255, 0.12)"))
        elif "border-radius: 28px; background: #111111" in s and "width: 56px" in s:  # 付款成功的对勾
            s = s.replace("background: #111111", "background: " + GREEN)
        elif re.search(r"(?:^|; )height: (46|48|54|56)px", s):                      # 主按钮
            s = s.replace("background: #111111", SILVER).replace("color: #FFFFFF", "color: @INK@")
        elif "width: 62px" in s:                                                    # 选规格
            s = s.replace("background: #111111", "background: rgba(255, 255, 255, 0.05)").replace("border: 0", "border: 1px solid rgba(255, 255, 255, 0.26)")
        elif "width: 30px; height: 30px" in s:                                      # 加号
            s = s.replace("background: #111111", "background: " + TXT)
        elif re.search(r"(?:^|; )height: 3px", s):                                  # 比例条
            s = s.replace("background: #111111", SILVER_BAR)
        elif re.search(r"(?:^|; )height: (2|18)px", s):                             # 选中的线
            s = s.replace("background: #111111", "background: " + TXT)
        else:                                                                       # 小按钮
            s = s.replace("background: #111111", "background: " + BTN2)
    if "background: #FFFFFF" in s and "width: 6px" not in s:
        if "border: 0" in s:                                                        # 深色条上的白按钮 -> 银色主按钮
            s = s.replace("background: #FFFFFF", SILVER).replace("color: #111111", "color: @INK@")
        elif "border: 1px solid #DCDCDC" in s:
            s = s.replace("background: #FFFFFF", "background: transparent")
        elif "border: 1px solid #111111" in s:
            s = s.replace("background: #FFFFFF", "background: transparent").replace("border: 1px solid #111111", "border: 1px solid " + TXT)
        else:                                                                       # 内容区、面板
            s = s.replace("background: #FFFFFF", "background: " + SURF)
            if "20px 20px 0 0" in s or "22px 22px 0 0" in s:
                s += "; border-top: 0.5px solid rgba(255, 255, 255, 0.14)"
    if "width: 248px; height: 248px" in s:                                          # 收款码必须是白底
        s += "; background: @WHITE@"
    s = s.replace("color: #111111", "color: " + TXT).replace("color: #4A4A4A", "color: " + TXT2).replace("color: #6B6B6B", "color: " + MUTE)
    s = s.replace("border-top: 1px solid #111111", "border-top: 1px solid #6A6A70")
    s = s.replace("#EDEDED", LINE1).replace("#F0F0F0", LINE1).replace("#DCDCDC", LINE2)
    s = s.replace("background: #F5F5F5", "background: " + ELEV).replace("background: #F2F2F2", "background: " + BTN2)
    s = s.replace("#B5402E", RED)
    if "rgba(18, 18, 18, 0.88)" in s:
        s = s.replace("rgba(18, 18, 18, 0.88)", GLASS_BG) + "; border: 0.5px solid rgba(255, 255, 255, 0.12)"
    s = s.replace("rgba(255, 255, 255, 0.86)", GLASS_BG).replace("0.5px solid rgba(0, 0, 0, 0.08)", "0.5px solid rgba(255, 255, 255, 0.12)")
    s = s.replace("background: #121212", "background: " + BG)
    return s


for path in sorted(glob.glob(os.path.join(DIR, "R3_*.dc.html"))):
    base = os.path.basename(path)
    if base in SKIP:
        continue
    html = io.open(path, encoding="utf-8").read()
    # 导航配图标
    html = re.sub(r'<a href="#" class="tap" style="height: 44px; width: 74px;([^"]*)">(今天|记账|业绩|我的|桌台|存酒|交班)</a>', nav_item, html)
    # 银色按钮里的小字、对勾、加号换成深色
    html = html.replace("letter-spacing: 0.02em; color: rgba(255, 255, 255, 0.62)", "letter-spacing: 0.02em; color: rgba(17, 17, 17, 0.62)")
    html = html.replace('stroke="#FFFFFF" stroke-width="2.2"', 'stroke="#0B0B0C" stroke-width="2.2"')
    html = html.replace('stroke="#FFFFFF" stroke-width="1.6" stroke-linecap="round"><path d="M2 6h8M6 2v8">', 'stroke="#0B0B0C" stroke-width="1.8" stroke-linecap="round"><path d="M2 6h8M6 2v8">')
    html = re.sub(r'style="([^"]*)"', lambda m: 'style="%s"' % fix_style(m.group(1)), html)
    for w in ("1.5", "1.6", "1.4"):
        html = html.replace('stroke="#111111" stroke-width="%s"' % w, 'stroke="%s" stroke-width="%s"' % (TXT, w))
    # 点缀色：收款方式、收进来和花出去
    for label, color in (("微信", GREEN), ("支付宝", BLUE), ("现金", AMBER), ("团购券", VIOLET), ("收进来", GREEN), ("花出去", RED)):
        html = html.replace('">%s</div>' % label, '">%s%s</div>' % (dot(color), label))
    html = html.replace("@INK@", "#0B0B0C").replace("@WHITE@", "#FFFFFF")
    html = re.sub(r"<title>第三轮：(.*?)</title>", r"<title>美化版：\1</title>", html)
    out = os.path.join(DIR, "V2_" + base[3:])
    io.open(out, "w", encoding="utf-8").write(html)
    print(os.path.basename(out))
