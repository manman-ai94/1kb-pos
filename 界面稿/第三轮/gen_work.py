# -*- coding: utf-8 -*-
"""商家端合并（店员和老板用同一个应用）：画两张工作台，并把各页的底部导航换成按身份的版本。
注意：这个脚本要最后跑。它会先跑 gen_v2.py（重新生成酒单、桌台、旧的老板首页），
再用老板版工作台盖掉 V2_Boss.dc.html，最后改所有 V2_ 画板的底部导航。
如果之后又跑了 gen_v2_rest.py，要再跑一遍这个脚本。
用法：python3 gen_work.py <画板文件夹>
"""
import glob
import io
import os
import re
import sys

exec(io.open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "gen_v2.py"), encoding="utf-8").read())

LINE = "0.5px solid rgba(255, 255, 255, 0.08)"
ICONS["工作台"] = ICONS["今天"]
STAFF = ["工作台", "桌台", "存酒", "我的"]
BOSS = ["工作台", "桌台", "记账", "业绩", "我的"]
CHEV = f'<svg aria-hidden="true" width="7" height="12" viewBox="0 0 7 12" fill="none" stroke="{MUTE}" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" style="margin-left: 8px; flex: none"><path d="M1 1l5 5-5 5"></path></svg>'


def nav2(items, active):
    w = 74 if len(items) <= 4 else 60
    out = (f'<nav style="position: absolute; left: 30px; right: 30px; bottom: 26px; height: 64px; box-sizing: border-box; border-radius: 32px; {GLASS}; '
           'padding: 0 8px; display: flex; align-items: center; justify-content: space-between">\n')
    for it in items:
        on = it == active
        color = "#FFFFFF" if on else MUTE
        bg = "background: rgba(255, 255, 255, 0.12); " if on else ""
        out += (f'<a href="#" class="tap" style="width: {w}px; height: 48px; border-radius: 24px; {bg}display: flex; flex-direction: column; align-items: center; '
                f'justify-content: center; gap: 3px; font-size: 10px; line-height: 12px; font-weight: {600 if on else 400}; color: {color}"><svg aria-hidden="true" width="22" height="22" '
                f'viewBox="0 0 24 24" fill="none" stroke="{color}" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="{ICONS[it]}"></path></svg>{it}</a>\n')
    return out + "</nav>\n"


def card(inner, mt=12, pad="16px 18px"):
    return f'<div style="margin-top: {mt}px; border-radius: 20px; {CARD}; padding: {pad}">{inner}</div>\n'


def label(text):
    return f'<span style="font-size: 12px; line-height: 16px; letter-spacing: 0.12em; color: {MUTE}">{text}</span>'


def todo(color, title, sub, action, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    return (f'<a href="#" class="tap" style="{border}height: 56px; display: flex; align-items: center; gap: 12px">{dot(color, 8)}<div style="flex: 1; min-width: 0">'
            f'<div style="font-size: 15px; line-height: 20px; font-weight: 600; color: #FFFFFF">{title}</div><div style="margin-top: 2px; font-size: 12px; line-height: 16px; color: {MUTE}">{sub}</div></div>'
            f'<span style="font-size: 13px; color: {TXT2}; white-space: nowrap">{action}</span>{CHEV}</a>')


def count(n):
    return (f'<span style="margin-left: 8px; height: 18px; min-width: 18px; box-sizing: border-box; padding: 0 5px; border-radius: 9px; background: rgba({RGB[RED]}, 0.18); '
            f'color: {RED}; font-size: 11px; line-height: 18px; font-weight: 700; text-align: center">{n}</span>')


def quick(path, text):
    return (f'<a href="#" class="tap" style="flex: 1; height: 78px; box-sizing: border-box; border-radius: 18px; {CARD}; display: flex; flex-direction: column; align-items: center; '
            f'justify-content: center; gap: 8px; font-size: 13px; color: {TXT}"><svg aria-hidden="true" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="#F3F3F5" '
            f'stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="{path}"></path></svg>{text}</a>')


def avatar(ch):
    return (f'<span aria-hidden="true" style="width: 38px; height: 38px; flex: none; border-radius: 19px; background: rgba(255, 255, 255, 0.07); border: 0.5px solid {HAIR}; display: flex; '
            f'align-items: center; justify-content: center; {SERIF}; font-size: 15px; font-weight: 600">{ch}</span>')


# ---------- 店员版工作台 ----------
cells = [None, None, RED, None, AMBER, None, None, AMBER, GREEN, None, None, None]
minimap = "".join(f'<span style="flex: 1; height: 16px; border-radius: 5px; background: {c if c else "rgba(255, 255, 255, 0.08)"}"></span>' for c in cells)
todo_card = card(f'<div style="display: flex; align-items: center">{label("要处理的")}{count(3)}</div><div style="margin-top: 6px">'
                 + todo(RED, "A3 有新单", "莫吉托 × 1 · 客人已付", "去出酒") + todo(GREEN, "B3 待出酒", "金汤力 × 1 · 扫码已付", "去出酒")
                 + todo(RED, "2 瓶存酒快到期", "最近的一瓶 3 天后到期", "去看", True) + '</div>', 14, "16px 18px 4px")
quicks = ('<div style="margin-top: 12px; display: flex; gap: 12px">'
          + quick("M5 5h14v14H5zM12 8.5v7M8.5 12h7", "开台点单") + quick("M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h2v2h-2zM18 18h2v2h-2zM18 14h2M14 18h2", "收款")
          + quick("M10 3h4v4l2 3v10a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1V10l2-3z", "登记存酒") + '</div>\n')
tables_card = card(f'<div style="display: flex; align-items: center">{label("桌台")}<a href="#" class="tap" style="margin-left: auto; display: flex; align-items: center; font-size: 13px; color: {TXT2}">去桌台{CHEV}</a></div>'
                   f'<div style="margin-top: 12px; display: flex">{stat(AMBER, "在座", num("3"))}{stat(None, "空桌", num("9"))}{stat(None, "还没结", money("1,146", 22, 13))}</div>'
                   f'<div style="margin-top: 14px; display: flex; gap: 5px">{minimap}</div>', 12, "16px 18px")
mine_card = card(f'<div style="display: flex; align-items: center">{label("我这一班")}<button type="button" class="tap" style="margin-left: auto; height: 30px; box-sizing: border-box; padding: 0 14px; '
                 f'border: 1px solid rgba(255, 255, 255, 0.26); border-radius: 15px; background: rgba(255, 255, 255, 0.05); color: {TXT}; font-family: inherit; font-size: 13px; cursor: pointer">交班</button></div>'
                 f'<div style="margin-top: 6px; display: flex; align-items: flex-end"><span style="{SERIF}; font-size: 16px; line-height: 30px; font-weight: 600; color: {TXT2}; margin-right: 4px">¥</span>'
                 f'<span style="{SERIF}; font-size: 36px; line-height: 42px; font-weight: 600; {SILVER_TXT}">2,860</span>'
                 f'<span style="margin: 0 0 8px auto; font-size: 13px; color: {TXT2}">20 单 · 提成 <span style="color: #FFFFFF; font-weight: 600">¥143</span></span></div>', 12, "14px 18px 14px")
body = wrap(band("拾光小酒馆 · 11月29日 周日", "晚上好，小周", chip(dot(GREEN, 6, True) + "当班中 · 18:00 起")) + PANEL + '<div style="padding: 0 16px">\n'
            + todo_card + quicks + tables_card + mine_card + '</div>\n</div>\n' + nav2(STAFF, "工作台"))
write("V2_WorkStaff.dc.html", "美化版：店员的工作台", body)

# ---------- 老板版工作台（盖掉原来的老板首页） ----------
boss_todo = card(f'<div style="display: flex; align-items: center">{label("要处理的")}{count(3)}</div><div style="margin-top: 6px">'
                 + todo(AMBER, "3 桌还没结", "A3、A5、B2", money("1,146", 16, 11, TXT, 500)) + todo(RED, "2 瓶存酒快到期", "最近的一瓶 3 天后到期", "去看")
                 + todo(RED, "12 月的固定开销还没填", "房租、工资、水电", "去填", True) + '</div>', 12, "16px 18px 4px")


def duty(ch, name, since, amount, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    return (f'<div style="{border}height: 56px; display: flex; align-items: center; gap: 12px">{avatar(ch)}<div style="flex: 1"><div style="font-size: 15px; line-height: 20px; font-weight: 600; color: #FFFFFF">{name}</div>'
            f'<div style="margin-top: 2px; display: flex; align-items: center; gap: 6px; font-size: 12px; line-height: 16px; color: {MUTE}">{dot(GREEN, 6)}{since}</div></div>'
            f'<span style="font-size: 12px; color: {MUTE}; margin-right: 8px">卖了</span>{money(amount, 16, 11, TXT, 500)}</div>')


duty_card = card(f'{label("谁在班上")}<div style="margin-top: 4px">' + duty("周", "小周", "18:00 起", "2,860") + duty("杰", "阿杰", "19:30 起", "2,140", True) + '</div>', 12, "16px 18px 4px")
body = wrap(band("11月29日 周日", "拾光小酒馆", chip(dot(GREEN, 6, True) + "营业中")) + PANEL + '<div style="padding: 0 16px">\n'
            + hero + boss_todo + tiles + duty_card + split + '</div>\n</div>\n' + nav2(BOSS, "工作台"))
write("V2_Boss.dc.html", "美化版：老板的工作台", body)

# ---------- 把其余各页的底部导航换成按身份的版本 ----------
ROLE = {
    "V2_StaffTables.dc.html": (STAFF, "桌台"), "V2_StaffWine.dc.html": (STAFF, "存酒"), "V2_StaffShift.dc.html": (STAFF, "工作台"),
    "V2_BossLedger.dc.html": (BOSS, "记账"), "V2_BossStaff.dc.html": (BOSS, "业绩"), "V2_BossModules.dc.html": (BOSS, "我的"),
}
pat = re.compile(r'<nav style="position: absolute; left: 30px; right: 30px; bottom: 26px;.*?</nav>\n?', re.S)
for name, (items, active) in ROLE.items():
    p = os.path.join(OUT, name)
    html = io.open(p, encoding="utf-8").read()
    new, n = pat.subn(lambda m: nav2(items, active), html)
    assert n == 1, (name, n)
    io.open(p, "w", encoding="utf-8").write(new)
    print("nav", name, active)
print("work ok")
