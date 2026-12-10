# -*- coding: utf-8 -*-
"""平台后台（我们自己用，电脑 1440x900，美化版的黑银加点缀色）：总览、店铺、模块、图片库、酒单模板。
先跑一遍 gen_admin.py 拿到它的零件（按钮、表格、卡片），再画平台后台的五页。
用法：python3 gen_platform.py <画板文件夹>
"""
import io
import os
import sys

here = os.path.dirname(os.path.abspath(__file__))
exec(compile(io.open(os.path.join(here, "gen_admin.py"), encoding="utf-8").read(), "gen_admin.py", "exec"))

PNAV = [("总览", "M4 11l8-7 8 7v8a1 1 0 0 1-1 1h-4v-6h-6v6H5a1 1 0 0 1-1-1z"), ("店铺", "M4 9l1.5-5h13L20 9M5 9v11h14V9M4 9h16M10 20v-6h4v6"),
        ("模块", "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM16.5 13v7M13 16.5h7"), ("图片库", "M4 5h16v14H4zM4 16l4.5-4.5 4 4 2.5-2.5L20 17M15.5 9.5a1 1 0 1 0 .01 0"),
        ("酒单模板", "M5 6h14M5 12h14M5 18h9")]


def psidebar(active):
    out = (f'<nav style="position: absolute; left: 16px; top: 16px; bottom: 16px; width: 212px; box-sizing: border-box; border-radius: 24px; {GLASS}; padding: 22px 14px; display: flex; flex-direction: column; gap: 4px">\n'
           f'<div style="display: flex; align-items: center; gap: 12px; padding: 0 8px 18px"><span aria-hidden="true" style="width: 40px; height: 40px; border-radius: 12px; {SILVER_BTN}; display: flex; align-items: center; '
           f'justify-content: center; {SERIF}; font-size: 18px; font-weight: 700">台</span><div><div style="{SERIF}; font-size: 17px; font-weight: 600; letter-spacing: 0.06em; color: #FFFFFF">酒吧收银</div>'
           f'<div style="margin-top: 2px; font-size: 12px; color: {MUTE}">平台后台</div></div></div>\n')
    for name, path in PNAV:
        on = name == active
        color = "#FFFFFF" if on else TXT2
        bg = "background: rgba(255, 255, 255, 0.12); " if on else ""
        out += (f'<a href="#" class="tap" style="height: 44px; border-radius: 14px; {bg}display: flex; align-items: center; gap: 12px; padding: 0 12px; font-size: 15px; font-weight: {600 if on else 400}; color: {color}">'
                f'<svg aria-hidden="true" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="{color if on else MUTE}" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="{path}"></path></svg>{name}</a>\n')
    out += (f'<div style="margin-top: auto; display: flex; align-items: center; gap: 10px; padding: 12px 8px 0; border-top: {LINE}"><span aria-hidden="true" style="width: 36px; height: 36px; border-radius: 18px; background: rgba(255, 255, 255, 0.08); '
            f'display: flex; align-items: center; justify-content: center; {SERIF}; font-size: 15px; font-weight: 600">管</span><div><div style="font-size: 14px; font-weight: 600">管理员</div><div style="font-size: 12px; color: {MUTE}">平台运营</div></div></div>\n')
    return out + "</nav>\n"


CHEV = ('<svg aria-hidden="true" width="7" height="12" viewBox="0 0 7 12" fill="none" stroke="#85858C" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" '
        'style="margin-left: 8px"><path d="M1 1l5 5-5 5"></path></svg>')


# ---------- 总览 ----------
def trend(vals, w, h):
    lo, hi = min(vals), max(vals)
    pts = [(i * w / (len(vals) - 1), h - 6 - (v - lo) / (hi - lo) * (h - 16)) for i, v in enumerate(vals)]
    line = " ".join(f"{x:.1f},{y:.1f}" for x, y in pts)
    lx, ly = pts[-1]
    return (f'<svg role="img" aria-label="近 30 天流水走势" width="{w}" height="{h}" viewBox="0 0 {w} {h}" style="display: block; overflow: visible"><defs><linearGradient id="tg" x1="0" y1="0" x2="0" y2="1">'
            f'<stop offset="0" stop-color="#FFFFFF" stop-opacity="0.2"></stop><stop offset="1" stop-color="#FFFFFF" stop-opacity="0"></stop></linearGradient></defs>'
            f'<polygon points="0,{h} {line} {w},{h}" fill="url(#tg)"></polygon><polyline points="{line}" fill="none" stroke="#E6E7EB" stroke-width="2" stroke-linejoin="round" stroke-linecap="round"></polyline>'
            f'<circle cx="{lx:.1f}" cy="{ly:.1f}" r="4" fill="#FFFFFF"></circle></svg>')


WEEK = [1.0, 0.78, 0.8, 0.86, 0.92, 1.2, 1.3]  # 周日、周一……周六
vals = [(400 + 2.5 * i) * WEEK[(i - 29) % 7] for i in range(30)]


def kpi(label, value_html, sub, color=None):
    lead = dot(color) if color else ""
    return (f'<div style="box-sizing: border-box; border-radius: 22px; {CARD}; padding: 20px 22px; display: flex; flex-direction: column"><div style="display: flex; align-items: center; gap: 7px">{lead}{lab(label)}</div>'
            f'<div style="margin-top: 10px; line-height: 40px">{value_html}</div><div style="margin-top: auto; font-size: 13px; color: {MUTE}">{sub}</div></div>')


def bigmoney(n, unit=""):
    u = f'<span style="font-size: 16px; margin-left: 4px; color: {TXT2}">{unit}</span>' if unit else ""
    return f'<span style="{SERIF}; font-weight: 600; color: #FFFFFF"><span style="font-size: 16px; margin-right: 3px; color: {TXT2}">¥</span><span style="font-size: 32px">{n}</span>{u}</span>'


def todo(color, title, sub, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    return (f'<a href="#" class="tap" style="{border}height: 64px; display: flex; align-items: center; gap: 12px">{dot(color, 8)}<div style="flex: 1; min-width: 0"><div style="font-size: 15px; line-height: 20px; font-weight: 600; color: #FFFFFF">{title}</div>'
            f'<div style="margin-top: 2px; font-size: 12px; line-height: 16px; color: {MUTE}">{sub}</div></div><span style="font-size: 13px; color: {TXT2}">查看</span>{CHEV}</a>')


def rank(i, name, city, amount, pct, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    return (f'<div style="{border}height: 52px; display: flex; align-items: center; gap: 14px"><span style="width: 18px; {SERIF}; font-size: 15px; color: {MUTE}">{i}</span>'
            f'<span style="width: 190px"><span style="{SERIF}; font-size: 16px; font-weight: 600; color: #FFFFFF">{name}</span><span style="margin-left: 8px; font-size: 12px; color: {MUTE}">{city}</span></span>'
            f'<span style="flex: 1; height: 6px; border-radius: 3px; background: rgba(255, 255, 255, 0.07)"><span style="display: block; width: {pct}%; height: 6px; border-radius: 3px; background: linear-gradient(90deg, #8A8C95, #E6E7EB)"></span></span>'
            f'<span style="width: 96px; text-align: right">{money(amount)}</span></div>')


hero = (f'<section style="width: 668px; height: 300px; box-sizing: border-box; border-radius: 24px; {CARD}; padding: 22px 26px; display: flex; flex-direction: column"><div style="display: flex; align-items: center">{lab("今日流水")}'
        f'<span style="margin-left: auto; display: flex; align-items: center; gap: 7px; font-size: 13px; color: {GREEN}">{dot(GREEN)}较上周日 +8%</span></div>'
        f'<div style="margin-top: 6px; display: flex; align-items: flex-end"><span style="{SERIF}; font-size: 24px; line-height: 50px; font-weight: 600; color: {TXT2}; margin-right: 6px">¥</span>'
        f'<span style="display: inline-block; {SERIF}; font-size: 64px; line-height: 72px; font-weight: 600; {SILVER_TXT}">482,600</span></div>'
        f'<div style="margin-top: auto">{trend(vals, 616, 110)}</div>'
        f'<div style="margin-top: 8px; display: flex; justify-content: space-between; font-size: 11px; color: {MUTE}"><span>10-31</span><span>11-29</span></div></section>')
kpis = ('<div style="flex: 1; display: grid; grid-template-columns: 1fr 1fr; grid-auto-rows: 1fr; gap: 12px">'
        + kpi("本月流水", bigmoney("1,286", "万"), "128 家店") + kpi("本月分润", bigmoney("25,720"), "较上月 +12%", GREEN)
        + kpi("模块收入", bigmoney("1,850"), "本月新开 37 个") + kpi("今晚营业", f'<span style="{SERIF}; font-size: 32px; font-weight: 600; color: #FFFFFF">96</span><span style="margin-left: 6px; font-size: 14px; color: {MUTE}">/ 128 家</span>', "待开通收款 3 家", AMBER)
        + '</div>')
todos = (f'<section style="width: 440px; box-sizing: border-box; border-radius: 22px; {CARD}; padding: 20px 22px 6px"><div style="display: flex; align-items: center">{lab("待办")}'
         f'<span style="margin-left: 8px; height: 18px; min-width: 18px; box-sizing: border-box; padding: 0 5px; border-radius: 9px; background: rgba({RGB[RED]}, 0.18); color: {RED}; font-size: 11px; line-height: 18px; font-weight: 700; text-align: center">3</span></div>'
         f'<div style="margin-top: 6px">' + todo(AMBER, "待开通收款 3 家", "巷子里、北门酒馆、一隅") + todo(RED, "模块 7 天内到期 5 个", "涉及 3 家店") + todo(RED, "待补图 12 款", "烟熏古典、桂花金汤力等", True) + '</div></section>')
ranks = (f'<section style="flex: 1; box-sizing: border-box; border-radius: 22px; {CARD}; padding: 20px 22px 6px">{lab("今日流水排行")}<div style="margin-top: 6px">'
         + rank(1, "夜航船", "成都", "14,860", 100) + rank(2, "山丘酒馆", "重庆", "12,430", 84) + rank(3, "十二席", "长沙", "11,980", 81)
         + rank(4, "白日梦酒馆", "杭州", "9,640", 65) + rank(5, "慢半拍", "广州", "8,720", 59, True) + '</div></section>')
body = (psidebar("总览") + MAIN + header("总览", "11月29日 周日", "") + f'<div style="margin-top: 16px; display: flex; gap: 12px">{hero}{kpis}</div>\n'
        + f'<div style="margin-top: 16px; display: flex; gap: 12px">{todos}{ranks}</div>\n</main>\n')
write("V2_PlatHome.dc.html", "美化版：平台后台总览", body)

# ---------- 店铺 ----------
HCOLS = "grid-template-columns: 2fr 1fr 0.8fr 1.1fr 1.2fr"


def shoprow(name, city, boss, mods, flow, st, sel=False, off=False, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    bg = "background: rgba(255, 255, 255, 0.06); box-shadow: inset 2px 0 0 #F3F3F5; " if sel else ""
    op = "opacity: 0.45; " if off else ""
    return (f'<a href="#" class="tap" style="{border}{bg}display: grid; {HCOLS}; align-items: center; height: 64px; padding: 0 22px; font-size: 14px; color: {TXT2}">'
            f'<span style="{op}"><span style="{SERIF}; font-size: 16px; font-weight: 600; color: #FFFFFF">{name}</span><span style="margin-left: 8px; font-size: 12px; color: {MUTE}">{city}</span></span>'
            f'<span style="{op}">{boss}</span><span style="{op}">{mods} / 6</span><span style="{op}">{money(flow) if flow else NONE}</span>{st}</a>\n')


ok = state(GREEN, "正常")
shops = (f'<div style="position: absolute; left: 0; right: 376px; top: 138px; border-radius: 22px; {CARD}; overflow: hidden">\n' + th(HCOLS, ["店铺", "老板", "模块", "本月流水", "状态"])
         + shoprow("二楼酒馆", "成都", "陈老板", 3, "168,400", ok, sel=True) + shoprow("夜航船", "成都", "刘老板", 6, "402,300", ok)
         + shoprow("山丘酒馆", "重庆", "唐老板", 5, "356,800", ok) + shoprow("十二席", "长沙", "罗老板", 4, "331,200", ok)
         + shoprow("白日梦酒馆", "杭州", "沈老板", 2, "258,900", ok) + shoprow("慢半拍", "广州", "梁老板", 1, "214,600", ok)
         + shoprow("巷子里", "成都", "吴老板", 0, "", state(AMBER, "待开通收款")) + shoprow("半山小馆", "昆明", "杨老板", 2, "", state(MUTE, "已停用"), off=True)
         + PAGER.replace("第 1 / 6 页", "第 1 / 16 页").replace(">6</a>", ">16</a>") + '</div>\n')


def modrow(name, note, on, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    return (f'<div style="{border}height: 46px; display: flex; align-items: center; font-size: 14px; color: {"#FFFFFF" if on else TXT2}"><span>{name}</span>'
            f'<span style="margin-left: auto; margin-right: 12px; font-size: 12px; color: {MUTE}">{note}</span>{sw(on)}</div>')


sside = (ASIDE + f'<div style="display: flex; align-items: baseline; gap: 12px"><span style="{SERIF}; font-size: 30px; font-weight: 600; color: #FFFFFF">二楼酒馆</span><span style="font-size: 14px; color: {MUTE}">成都 · 武侯区</span></div>'
         + f'<div style="margin-top: 12px">{frow("老板", "陈老板 · 138 **** 2046")}{frow("入驻", "2026-10-18")}{frow("收款", state(GREEN, "已开通"))}{frow("本月流水", money("168,400"))}</div>'
         + f'<div style="margin-top: 22px">{lab("模块 3 / 6")}</div><div style="margin-top: 4px">'
         + modrow("存酒取酒", "2027-11 到期", True) + modrow("业绩和提成", "2027-11 到期", True) + modrow("记账", "2027-11 到期", True)
         + modrow("每日经营小结", "未开通", False) + modrow("出品数量统计", "未开通", False) + modrow("预设优惠", "未开通", False, True) + '</div>'
         + f'<div style="margin-top: auto; display: flex; gap: 10px">{ghost("停用店铺")}<span style="flex: 1; display: flex">{ghost("编辑").replace("box-sizing: border-box; ", "box-sizing: border-box; width: 100%; ")}</span></div></aside>\n')
body = (psidebar("店铺") + MAIN + header("店铺", "128 家 · 正常 121 · 待开通收款 3 · 已停用 4", silver("新建店铺"))
        + '<div style="margin-right: 376px; display: flex; align-items: center; gap: 10px">' + chip("全部 128", True) + chip("正常") + chip("待开通收款 3") + chip("已停用") + SEARCH.replace("搜索商品", "店名、老板、手机号").replace("width: 240px", "width: 220px") + '</div>\n'
        + shops + sside + '</main>\n')
write("V2_PlatShops.dc.html", "美化版：平台后台店铺", body)

# ---------- 模块 ----------
MCOLS = "grid-template-columns: 2.4fr 0.9fr 1.8fr 0.9fr 1fr 0.5fr"


def mrow(name, desc, n, new, income, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    icon = (f'<span aria-hidden="true" style="width: 40px; height: 40px; flex: none; border-radius: 12px; background: rgba(255, 255, 255, 0.07); border: 0.5px solid rgba(255, 255, 255, 0.1); display: flex; align-items: center; justify-content: center">'
            f'<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="{TXT}" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="{MICON[name]}"></path></svg></span>')
    bar = (f'<span style="display: flex; align-items: center; gap: 12px"><span style="width: 30px; {SERIF}; font-size: 16px; color: #FFFFFF">{n}</span><span style="width: 150px; height: 6px; border-radius: 3px; background: rgba(255, 255, 255, 0.07)">'
           f'<span style="display: block; width: {round(n * 100 / 128)}%; height: 6px; border-radius: 3px; background: linear-gradient(90deg, #8A8C95, #E6E7EB)"></span></span></span>')
    return (f'<div style="{border}display: grid; {MCOLS}; align-items: center; height: 64px; padding: 0 22px; font-size: 14px; color: {TXT2}"><span style="display: flex; align-items: center; gap: 14px">{icon}<span>'
            f'<span style="display: block; {SERIF}; font-size: 16px; font-weight: 600; color: #FFFFFF">{name}</span><span style="display: block; margin-top: 2px; font-size: 12px; color: {MUTE}">{desc}</span></span></span>'
            f'<span>¥50 / 年</span>{bar}<span style="color: {GREEN}">+{new}</span><span>{money(income)}</span>{sw(True)}</div>\n')


OCOLS = "grid-template-columns: 1fr 1.4fr 1.4fr 0.8fr 1fr"


def orow(t, shop, mod, due, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    return (f'<div style="{border}display: grid; {OCOLS}; align-items: center; height: 52px; padding: 0 22px; font-size: 14px; color: {TXT2}"><span>{t}</span><span style="color: #FFFFFF">{shop}</span><span>{mod}</span>'
            f'<span>{money("50")}</span><span>{due} 到期</span></div>\n')


mtable = (f'<div style="margin-top: 16px; border-radius: 22px; {CARD}; overflow: hidden">\n' + th(MCOLS, ["模块", "价格", "开通店铺", "本月新开", "本月收入", "上架"])
          + mrow("存酒取酒", "存取登记、到期提醒", 86, 9, "450") + mrow("业绩和提成", "员工业绩、提成核算", 74, 8, "400") + mrow("记账", "收支记录、月度结余", 61, 6, "300")
          + mrow("每日经营小结", "营业数据每日推送", 48, 7, "350") + mrow("出品数量统计", "单品销量统计", 33, 4, "200") + mrow("预设优惠", "折扣方案一键套用", 29, 3, "150", True) + '</div>\n')
otable = (f'<div style="margin-top: 20px; border-radius: 22px; {CARD}; overflow: hidden">\n'
          f'<div style="height: 52px; display: flex; align-items: center; padding: 0 22px; border-bottom: {LINE}">{lab("最近开通")}<a href="#" class="tap" style="margin-left: auto; display: flex; align-items: center; font-size: 13px; color: {TXT2}">全部{CHEV}</a></div>\n'
          + orow("11-29 21:14", "夜航船", "预设优惠", "2027-11-29") + orow("11-29 16:02", "白日梦酒馆", "记账", "2027-11-29")
          + orow("11-28 23:40", "十二席", "每日经营小结", "2027-11-28") + orow("11-28 19:25", "慢半拍", "存酒取酒", "2027-11-28", True) + '</div>\n')
body = psidebar("模块") + MAIN + header("模块", "6 个 · 本月新开 37 个 · 本月收入 ¥1,850", ghost("导出")) + mtable + otable + '</main>\n'
write("V2_PlatModules.dc.html", "美化版：平台后台模块", body)


# ---------- 图片库 ----------
def pcard(key, name, alias, used):
    src, pos = IMG[key]
    return (f'<div style="border-radius: 18px; {CARD}; overflow: hidden"><img src="{src}" alt="{name}" style="width: 100%; aspect-ratio: 1 / 1; object-fit: cover; object-position: {pos}; display: block; background: #111111">'
            f'<div style="padding: 12px 14px 14px"><div style="display: flex; align-items: baseline"><span style="{SERIF}; font-size: 16px; font-weight: 600; color: #FFFFFF">{name}</span>'
            f'<span style="margin-left: auto; font-size: 12px; color: {MUTE}">{used} 家</span></div>'
            f'<div style="margin-top: 4px; font-size: 12px; color: {MUTE}; white-space: nowrap; overflow: hidden; text-overflow: ellipsis">{alias}</div></div></div>\n')


def need(name, n, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    return (f'<div style="{border}height: 64px; display: flex; align-items: center; gap: 14px">{blank(name[0])}<div style="flex: 1"><div style="{SERIF}; font-size: 16px; font-weight: 600; color: #FFFFFF">{name}</div>'
            f'<div style="margin-top: 2px; font-size: 12px; color: {MUTE}">{n} 家在用</div></div>{link("上传")}</div>')


pgrid = ('<div style="position: absolute; left: 0; right: 376px; top: 138px; display: grid; grid-template-columns: repeat(4, 1fr); gap: 14px">\n'
         + pcard("gt", "金汤力", "Gin Tonic · GT · 金汤尼", 112) + pcard("mojito", "莫吉托", "Mojito · 莫西多", 104) + pcard("oldfashioned", "古典", "Old Fashioned · 古典鸡尾酒", 96)
         + pcard("highball", "威士忌嗨棒", "Highball · 嗨棒 · 角嗨", 93) + pcard("negroni", "尼格罗尼", "Negroni · 内格罗尼", 87) + pcard("espresso", "浓缩马天尼", "Espresso Martini · 咖啡马天尼", 78)
         + pcard("sour", "威士忌酸", "Whiskey Sour · 威士忌酸酒", 66) + pcard("clover", "三叶草俱乐部", "Clover Club", 41) + '</div>\n')
pside = (ASIDE + f'<div style="display: flex; align-items: baseline; gap: 12px"><span style="{SERIF}; font-size: 30px; font-weight: 600; color: #FFFFFF">待补图</span><span style="font-size: 14px; color: {AMBER}">12 款</span></div>'
         + f'<div style="margin-top: 4px; font-size: 13px; color: {MUTE}">店铺导入时未匹配</div><div style="margin-top: 12px">'
         + need("烟熏古典", 9) + need("桂花金汤力", 7) + need("荔枝马天尼", 6) + need("青梅嗨棒", 5) + need("热红酒", 5) + need("热托蒂", 4, True) + '</div>'
         + f'<a href="#" class="tap" style="margin-top: 14px; display: flex; align-items: center; font-size: 13px; color: {TXT2}">其余 6 款{CHEV}</a></aside>\n')
body = (psidebar("图片库") + MAIN + header("图片库", "1,240 张 · 待补图 12 款", silver("上传图片"))
        + '<div style="margin-right: 376px; display: flex; align-items: center; gap: 10px">' + chip("全部", True) + chip("鸡尾酒") + chip("威士忌") + chip("精酿") + chip("葡萄酒") + chip("无酒精") + chip("小食")
        + SEARCH.replace("搜索商品", "酒名或别名").replace("width: 240px", "width: 180px") + '</div>\n' + pgrid + pside + '</main>\n')
write("V2_PlatPhotos.dc.html", "美化版：平台后台图片库", body)


# ---------- 酒单模板 ----------
def tplcard(name, n, cats, used, keys, sel=False):
    ring = "; box-shadow: 0 0 0 2px #F3F3F5" if sel else ""
    strip = "".join(f'<img src="{IMG[k][0]}" alt="" style="flex: 1; min-width: 0; height: 196px; object-fit: cover; object-position: {IMG[k][1]}; display: block; background: #111111">' for k in keys)
    return (f'<a href="#" class="tap" style="display: block; border-radius: 22px; {CARD}; overflow: hidden{ring}"><div style="display: flex; gap: 2px">{strip}</div>'
            f'<div style="padding: 18px 20px 20px"><div style="{SERIF}; font-size: 22px; font-weight: 600; color: #FFFFFF">{name}</div><div style="margin-top: 6px; display: flex; font-size: 13px; color: {TXT2}">'
            f'<span>{n} 款 · {cats} 个分类</span><span style="margin-left: auto; color: {MUTE}">{used} 家在用</span></div></div></a>\n')


def titem(key, name, spec, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    return (f'<div style="{border}height: 52px; display: flex; align-items: center; gap: 12px">{thumb(key, 36)}<span style="{SERIF}; font-size: 15px; font-weight: 600; color: #FFFFFF">{name}</span>'
            f'<span style="margin-left: auto; font-size: 13px; color: {MUTE}">{spec}</span></div>')


tgrid = ('<div style="position: absolute; left: 0; right: 376px; top: 88px; display: grid; grid-template-columns: repeat(2, 1fr); gap: 16px">\n'
         + tplcard("清吧基础款", 32, 6, 58, ["gt", "negroni", "mojito", "oldfashioned"], sel=True) + tplcard("鸡尾酒吧", 40, 7, 32, ["clover", "espresso", "sour", "negroni"])
         + tplcard("威士忌吧", 46, 5, 21, ["oldfashioned", "highball", "sour"]) + tplcard("小酒馆精简款", 18, 4, 17, ["mojito", "highball", "gt"]) + '</div>\n')
tside = (ASIDE + f'<div style="display: flex; align-items: baseline; gap: 12px"><span style="{SERIF}; font-size: 30px; font-weight: 600; color: #FFFFFF">清吧基础款</span><span style="font-size: 14px; color: {MUTE}">32 款</span></div>'
         + f'<div style="margin-top: 20px">{lab("招牌 · 8")}</div><div style="margin-top: 2px">' + titem("gt", "金汤力", "冰量 · 基酒") + titem("negroni", "尼格罗尼", "冰量") + titem("oldfashioned", "古典", "冰量 · 基酒") + titem("clover", "三叶草俱乐部", "无", True) + '</div>'
         + f'<div style="margin-top: 18px">{lab("经典 · 10")}</div><div style="margin-top: 2px">' + titem("mojito", "莫吉托", "冰量") + titem("highball", "威士忌嗨棒", "基酒") + titem("sour", "威士忌酸", "冰量") + titem("espresso", "浓缩马天尼", "无", True) + '</div>'
         + f'<a href="#" class="tap" style="margin-top: 14px; display: flex; align-items: center; font-size: 13px; color: {TXT2}">其余 4 个分类{CHEV}</a>'
         + f'<div style="margin-top: auto; display: flex">{ghost("编辑").replace("box-sizing: border-box; ", "box-sizing: border-box; width: 100%; ")}</div></aside>\n')
body = psidebar("酒单模板") + MAIN + header("酒单模板", "4 套 · 128 家在用", silver("新建模板")) + tgrid + tside + '</main>\n'
write("V2_PlatTemplates.dc.html", "美化版：平台后台酒单模板", body)
print("platform ok")
