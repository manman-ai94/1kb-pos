# -*- coding: utf-8 -*-
"""美化版（黑银底加点缀色）三张关键画板：客人端酒单、服务员端桌台、老板首页。
用法：python3 gen_v2.py <画板文件夹>
"""
import io
import sys

OUT = sys.argv[1]

SERIF = "font-family: 'Noto Serif SC', 'Songti SC', 'STSong', serif"
SANS = ("font-family: -apple-system, BlinkMacSystemFont, 'PingFang SC', 'HarmonyOS Sans SC', "
        "'MiSans', 'Microsoft YaHei', sans-serif")
IMG = {
    "gt": ("/_blob/55f0dd5f71ca2cc7208706e94de98d90", "56% 36%"),
    "negroni": ("/_blob/14b2c544878aa4df24a58b404ee67857", "50% 42%"),
    "oldfashioned": ("/_blob/cd34f9f8689d2212a3d2738508d8db19", "50% 56%"),
    "clover": ("/_blob/8fb242cc58497b4648d9b5cb04f44664", "50% 56%"),
    "mojito": ("/_blob/cf0db22c96ea65d19a36972acbc529e5", "50% 40%"),
    "highball": ("/_blob/30c5045ea3f235a25d2634bdab9f99e6", "44% 60%"),
}
BG = "#09090A"
SURF = "#141416"
TXT = "#F3F3F5"
TXT2 = "#B9B9C0"
MUTE = "#85858C"
HAIR = "rgba(255, 255, 255, 0.08)"
AMBER, GREEN, RED, BLUE, VIOLET = "#F2B544", "#3DD68C", "#FF6B57", "#5B9DFF", "#A98BFF"
RGB = {AMBER: "242, 181, 68", GREEN: "61, 214, 140", RED: "255, 107, 87", BLUE: "91, 157, 255", VIOLET: "169, 139, 255"}
CARD = "background: linear-gradient(180deg, #1E1E21 0%, #151517 100%); border: 0.5px solid rgba(255, 255, 255, 0.09)"
SILVER_BTN = "background: linear-gradient(180deg, #FCFCFD 0%, #C4C6CD 100%); color: #0B0B0C"
SILVER_TXT = ("background: linear-gradient(180deg, #FFFFFF 25%, #A2A4AD 100%); -webkit-background-clip: text; "
              "background-clip: text; color: transparent")
GLASS = ("background: rgba(38, 38, 42, 0.86); -webkit-backdrop-filter: blur(22px) saturate(160%); backdrop-filter: blur(22px) saturate(160%); "
         "border: 0.5px solid rgba(255, 255, 255, 0.12); box-shadow: 0 14px 36px rgba(0, 0, 0, 0.5), 0 2px 6px rgba(0, 0, 0, 0.3)")

HEAD = """<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<title>%s</title>
<script src="./support.js"></script>
</head>
<body>
<x-dc>
<helmet>
<link href="https://fonts.googleapis.com/css2?family=Noto+Serif+SC:wght@400;500;600;700&amp;display=swap" rel="stylesheet">
<style>
body{margin:0}
a{color:inherit;text-decoration:none}
.tap{transition:opacity .12s ease}
.tap:active{opacity:.6}
@keyframes vPulse{0%%,100%%{box-shadow:0 0 0 0 rgba(61,214,140,.5)}60%%{box-shadow:0 0 0 6px rgba(61,214,140,0)}}
.v-pulse{animation:vPulse 2.4s infinite ease-out}
@media (prefers-reduced-motion:reduce){.v-pulse{animation:none}}
</style>
</helmet>
<div style="width: 390px; height: 844px; box-sizing: border-box; position: relative; overflow: hidden; background: %s; color: %s; %s; -webkit-font-smoothing: antialiased">
"""
TAIL = """
</div>
</x-dc>
<script type="text/x-dc" data-dc-script data-props='{"$preview":{"width":390,"height":844}}'>
class Component extends DCLogic {
renderVals() {
return {};
}
}
</script>
</body>
</html>
"""


def write(name, title, body):
    io.open(OUT + "/" + name, "w", encoding="utf-8").write(HEAD % (title, BG, TXT, SANS) + body + TAIL)


def dot(color, size=7, pulse=False):
    return ('<span aria-hidden="true"%s style="display: inline-block; flex: none; width: %dpx; height: %dpx; border-radius: %dpx; background: %s"></span>'
            % (' class="v-pulse"' if pulse else "", size, size, size, color))


def money(n, size, small, color=TXT, weight=600):
    return ('<span style="%s; font-weight: %d; color: %s"><span style="font-size: %dpx; margin-right: 2px">¥</span><span style="font-size: %dpx">%s</span></span>'
            % (SERIF, weight, color, small, size, n))


def band(small, title, right):
    return """<div style="position: absolute; left: 20px; top: 56px; font-size: 15px; line-height: 20px; color: rgba(255, 255, 255, 0.6)">%s</div>
<div style="position: absolute; left: 20px; right: 20px; top: 98px; display: flex; align-items: center; justify-content: space-between">
<span style="%s; font-size: 26px; line-height: 34px; font-weight: 600; letter-spacing: 0.08em; color: #FFFFFF">%s</span>%s</div>
""" % (small, SERIF, title, right)


def chip(inner):
    return ('<div style="box-sizing: border-box; height: 26px; padding: 0 11px; border: 0.5px solid rgba(255, 255, 255, 0.28); border-radius: 13px; '
            'background: rgba(255, 255, 255, 0.05); font-size: 12px; line-height: 25px; color: #FFFFFF; letter-spacing: 0.04em; display: flex; '
            'align-items: center; gap: 7px; white-space: nowrap">%s</div>' % inner)


PANEL = ('<div style="position: absolute; left: 0; right: 0; top: 152px; bottom: 0; background: %s; border-radius: 22px 22px 0 0; '
         'border-top: 0.5px solid rgba(255, 255, 255, 0.14); overflow: hidden">\n' % SURF)

ICONS = {
    "今天": "M4 11l8-7 8 7v8a1 1 0 0 1-1 1h-4v-6h-6v6H5a1 1 0 0 1-1-1z",
    "记账": "M6 4h11a1 1 0 0 1 1 1v15H7a1 1 0 0 1-1-1zM9 9h6M9 13h6",
    "业绩": "M5 20v-8M12 20V5M19 20v-6",
    "我的": "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4.5 20a7.5 7.5 0 0 1 15 0",
    "桌台": "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z",
    "存酒": "M10 3h4v4l2 3v10a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1V10l2-3z",
    "交班": "M7 8h11l-3-3M17 16H6l3 3",
}


def nav(items, active):
    out = ('<nav style="position: absolute; left: 30px; right: 30px; bottom: 26px; height: 64px; box-sizing: border-box; border-radius: 32px; %s; '
           'padding: 0 8px; display: flex; align-items: center; justify-content: space-between">\n' % GLASS)
    for it in items:
        on = it == active
        color = "#FFFFFF" if on else MUTE
        bg = "background: rgba(255, 255, 255, 0.12); " if on else ""
        out += ('<a href="#" class="tap" style="width: 74px; height: 48px; border-radius: 24px; %sdisplay: flex; flex-direction: column; align-items: center; '
                'justify-content: center; gap: 3px; font-size: 10px; line-height: 12px; font-weight: %d; color: %s"><svg aria-hidden="true" width="22" height="22" '
                'viewBox="0 0 24 24" fill="none" stroke="%s" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="%s"></path></svg>%s</a>\n'
                % (bg, 600 if on else 400, color, color, ICONS[it], it))
    return out + "</nav>\n"


def wrap(inner):
    return '<div style="position: absolute; left: 0; top: 0; width: 390px; height: 844px">\n' + inner + '</div>'


# ---------- 老板首页 ----------
def spark(vals, w=318, h=64):
    mx = max(vals) * 1.08
    pts = [(i * w / (len(vals) - 1), h - v / mx * (h - 6)) for i, v in enumerate(vals)]
    d = "M%.1f %.1f" % pts[0]
    for i in range(len(pts) - 1):
        p0 = pts[i - 1] if i else pts[i]
        p1, p2 = pts[i], pts[i + 1]
        p3 = pts[i + 2] if i + 2 < len(pts) else p2
        c1 = (p1[0] + (p2[0] - p0[0]) / 6, p1[1] + (p2[1] - p0[1]) / 6)
        c2 = (p2[0] - (p3[0] - p1[0]) / 6, p2[1] - (p3[1] - p1[1]) / 6)
        d += " C%.1f %.1f %.1f %.1f %.1f %.1f" % (c1[0], c1[1], c2[0], c2[1], p2[0], p2[1])
    ex, ey = pts[-1]
    return ('<svg aria-hidden="true" width="%d" height="%d" viewBox="0 -4 %d %d" style="display: block; overflow: visible">'
            '<defs><linearGradient id="sf" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#FFFFFF" stop-opacity="0.2"></stop>'
            '<stop offset="1" stop-color="#FFFFFF" stop-opacity="0"></stop></linearGradient>'
            '<linearGradient id="sl" x1="0" y1="0" x2="1" y2="0"><stop offset="0" stop-color="#7C7E87"></stop><stop offset="1" stop-color="#FFFFFF"></stop></linearGradient></defs>'
            '<path d="%s L%.1f %d L0 %d Z" fill="url(#sf)"></path><path d="%s" fill="none" stroke="url(#sl)" stroke-width="2" stroke-linecap="round"></path>'
            '<circle cx="%.1f" cy="%.1f" r="8" fill="%s" fill-opacity="0.22"></circle><circle cx="%.1f" cy="%.1f" r="3.5" fill="%s"></circle></svg>'
            % (w, h + 8, w, h + 8, d, ex, h, h, d, ex, ey, AMBER, ex, ey, AMBER))


def seg(pct, color):
    return '<div style="width: %d%%; height: 8px; border-radius: 4px; background: %s"></div>' % (pct, color)


def legend(color, name, amount):
    return ('<div style="display: flex; align-items: center; gap: 8px; height: 26px">%s<span style="font-size: 13px; color: %s">%s</span>'
            '<span style="margin-left: auto">%s</span></div>' % (dot(color), TXT2, name, money(amount, 14, 10, TXT, 500)))


def mini(color, label, amount):
    return ('<div style="flex: 1; box-sizing: border-box; height: 78px; border-radius: 18px; %s; padding: 14px 16px"><div style="display: flex; align-items: center; gap: 7px; '
            'font-size: 12px; line-height: 16px; letter-spacing: 0.06em; color: %s">%s%s</div><div style="margin-top: 6px; line-height: 28px">%s</div></div>'
            % (CARD, MUTE, dot(color), label, money(amount, 22, 13)))


def best(rank, key, name, cups, amount, pct):
    src, pos = IMG[key]
    return ('<div style="height: 54px; display: flex; align-items: center"><span style="width: 18px; %s; font-size: 14px; font-weight: 600; color: %s">%d</span>'
            '<img src="%s" alt="%s" style="width: 38px; height: 38px; flex: none; object-fit: cover; object-position: %s; border-radius: 9px; background: #111111; display: block">'
            '<div style="margin-left: 12px; flex: 1; min-width: 0"><div style="display: flex; align-items: baseline"><span style="%s; font-size: 15px; font-weight: 600">%s</span>'
            '<span style="margin-left: 8px; font-size: 12px; color: %s">%s 杯</span><span style="margin-left: auto">%s</span></div>'
            '<div style="margin-top: 7px; height: 3px; border-radius: 2px; background: rgba(255, 255, 255, 0.08)"><div style="width: %d%%; height: 3px; border-radius: 2px; '
            'background: linear-gradient(90deg, #8A8C95, #F3F3F5)"></div></div></div></div>\n'
            % (SERIF, MUTE, rank, src, name, pos, SERIF, name, MUTE, cups, money(amount, 14, 10, TXT, 500), pct))


hero = ('<div style="margin-top: 14px; border-radius: 22px; %s; padding: 18px 18px 12px">' % CARD
        + '<div style="display: flex; align-items: center; font-size: 12px; line-height: 16px"><span style="letter-spacing: 0.12em; color: %s">今日实收</span>' % MUTE
        + '<span style="margin-left: auto; display: flex; gap: 14px"><a href="#" class="tap" style="font-weight: 600; color: #FFFFFF">今天</a>'
          '<a href="#" class="tap" style="color: %s">本周</a><a href="#" class="tap" style="color: %s">本月</a></span></div>' % (MUTE, MUTE)
        + '<div style="margin-top: 6px; display: flex; align-items: flex-end"><span style="%s; font-size: 22px; line-height: 44px; font-weight: 600; color: %s; margin-right: 5px">¥</span>' % (SERIF, TXT2)
        + '<span style="%s; font-size: 58px; line-height: 64px; font-weight: 600; letter-spacing: -0.01em; %s">6,280</span>' % (SERIF, SILVER_TXT)
        + '<span style="margin: 0 0 12px auto; height: 24px; padding: 0 10px; border-radius: 12px; background: rgba(%s, 0.14); color: %s; font-size: 12px; line-height: 24px; '
          'font-weight: 600; white-space: nowrap">↑ 12%% 比上周日</span></div>' % (RGB[GREEN], GREEN)
        + '<div style="margin-top: 8px">%s</div>' % spark([8, 20, 46, 88, 150, 205, 236, 262])
        + '<div style="margin-top: 4px; display: flex; justify-content: space-between; font-size: 10px; line-height: 14px; color: %s"><span>18:00</span><span>20:00</span><span>22:00</span><span style="color: %s">现在</span></div>' % (MUTE, AMBER)
        + '</div>\n')
split = ('<div style="margin-top: 12px; border-radius: 20px; %s; padding: 16px 18px 12px"><div style="font-size: 12px; line-height: 16px; letter-spacing: 0.12em; color: %s">钱从哪来</div>' % (CARD, MUTE)
         + '<div style="margin-top: 12px; display: flex; gap: 3px">%s%s%s%s</div>' % (seg(63, GREEN), seg(24, BLUE), seg(10, AMBER), seg(3, VIOLET))
         + '<div style="margin-top: 10px; display: grid; grid-template-columns: 1fr 1fr; column-gap: 24px">%s%s%s%s</div></div>\n'
         % (legend(GREEN, "微信", "3,960"), legend(BLUE, "支付宝", "1,480"), legend(AMBER, "现金", "620"), legend(VIOLET, "团购券", "220")))
tiles = '<div style="margin-top: 12px; display: flex; gap: 12px">%s%s</div>\n' % (mini(RED, "花了", "2,150"), mini(GREEN, "还剩", "4,130"))
unpaid = ('<a href="#" class="tap" style="margin-top: 12px; height: 56px; box-sizing: border-box; border-radius: 18px; %s; padding: 0 16px; display: flex; align-items: center; gap: 9px">%s'
          '<span style="font-size: 15px">还没结</span><span style="font-size: 13px; color: %s">3 桌</span><span style="margin-left: auto">%s</span>'
          '<svg aria-hidden="true" width="7" height="12" viewBox="0 0 7 12" fill="none" stroke="%s" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" style="margin-left: 8px"><path d="M1 1l5 5-5 5"></path></svg></a>\n'
          % (CARD, dot(AMBER), MUTE, money("1,146", 18, 12, TXT, 500), TXT2))
bests = ('<div style="margin-top: 18px; padding: 0 4px"><div style="display: flex; font-size: 12px; line-height: 16px; letter-spacing: 0.12em; color: %s"><span>卖得最好</span>'
         '<a href="#" class="tap" style="margin-left: auto; letter-spacing: 0">全部</a></div><div style="margin-top: 6px">%s%s</div></div>\n'
         % (MUTE, best(1, "gt", "金汤力", "23", "1,564", 100), best(2, "oldfashioned", "古典", "15", "1,170", 75)))
body = wrap(band("11月29日 周日", "拾光小酒馆", chip(dot(GREEN, 6, True) + "营业中")) + PANEL + '<div style="padding: 0 16px">\n'
            + hero + split + tiles + unpaid + bests + '</div>\n</div>\n' + nav(["今天", "记账", "业绩", "我的"], "今天"))
write("V2_Boss.dc.html", "美化版：老板首页", body)


# ---------- 服务员端桌台 ----------
def stat(color, label, value_html):
    lead = dot(color) if color else ""
    return ('<div style="flex: 1"><div style="display: flex; align-items: center; gap: 7px; font-size: 12px; line-height: 16px; letter-spacing: 0.06em; color: %s">%s%s</div>'
            '<div style="margin-top: 5px; line-height: 28px">%s</div></div>' % (MUTE, lead, label, value_html))


def tile(no, color=None, amount=None, since="", tag=""):
    if color is None:
        return ('<a href="#" class="tap" style="position: relative; height: 102px; box-sizing: border-box; border-radius: 16px; background: #18181B; border: 0.5px solid %s; '
                'padding: 12px; display: flex; flex-direction: column"><span style="%s; font-size: 20px; line-height: 24px; font-weight: 600; color: %s">%s</span>'
                '<span style="margin-top: auto; font-size: 12px; line-height: 16px; color: %s">空</span></a>\n' % (HAIR, SERIF, TXT2, no, MUTE))
    tag_html = ""
    if tag:
        tag_html = ('<span style="position: absolute; right: 9px; top: 11px; height: 18px; padding: 0 7px; border-radius: 9px; background: %s; color: #0B0B0C; '
                    'font-size: 10px; line-height: 18px; font-weight: 700">%s</span>' % (color, tag))
    return ('<a href="#" class="tap" style="position: relative; height: 102px; box-sizing: border-box; border-radius: 16px; background: linear-gradient(180deg, rgba(%s, 0.24) 0%%, '
            'rgba(%s, 0.07) 100%%); border: 0.5px solid rgba(%s, 0.55); padding: 12px; display: flex; flex-direction: column"><span style="%s; font-size: 20px; line-height: 24px; '
            'font-weight: 600; color: #FFFFFF">%s</span><span style="margin-top: 2px; font-size: 11px; line-height: 14px; color: rgba(255, 255, 255, 0.62)">%s</span>'
            '<span style="margin-top: auto; line-height: 20px">%s</span>%s</a>\n'
            % (RGB[color], RGB[color], RGB[color], SERIF, no, since, money(amount, 16, 11, "#FFFFFF"), tag_html))


def tabs(items, active):
    out = '<div style="margin-top: 6px; height: 46px; display: flex; align-items: center; gap: 26px; padding: 0 6px">\n'
    for it in items:
        if it == active:
            out += ('<a href="#" class="tap" style="position: relative; height: 46px; display: flex; align-items: center; font-size: 15px; font-weight: 600; color: #FFFFFF">%s'
                    '<span aria-hidden="true" style="position: absolute; left: 0; right: 0; bottom: 6px; height: 2px; border-radius: 1px; background: linear-gradient(90deg, #FFFFFF, #9A9CA5)"></span></a>\n' % it)
        else:
            out += '<a href="#" class="tap" style="height: 46px; display: flex; align-items: center; font-size: 15px; color: %s">%s</a>\n' % (MUTE, it)
    return out + "</div>\n"


def num(n):
    return '<span style="%s; font-size: 22px; font-weight: 600; color: %s">%s</span>' % (SERIF, TXT, n)


grid = (tile("A1") + tile("A2") + tile("A3", RED, "386", "1 小时 12 分", "新单") + tile("A4") + tile("A5", AMBER, "520", "48 分钟") + tile("A6")
        + tile("B1") + tile("B2", AMBER, "240", "25 分钟") + tile("B3", GREEN, "68", "已付 · 扫码", "待出酒") + tile("B4") + tile("C1") + tile("C2"))
body = wrap(band("拾光小酒馆", "桌台", chip(dot(GREEN, 6, True) + "小周 · 当班中")) + PANEL + '<div style="padding: 0 16px">\n'
            + '<div style="margin-top: 14px; height: 80px; box-sizing: border-box; border-radius: 20px; %s; padding: 0 18px; display: flex; align-items: center">%s%s%s</div>\n'
            % (CARD, stat(AMBER, "在座", num("3")), stat(GREEN, "待出酒", num("1")), stat(None, "还没结", money("1,146", 22, 13)))
            + tabs(["全部", "大厅", "吧台", "露台"], "全部")
            + '<div style="margin-top: 6px; display: grid; grid-template-columns: repeat(3, 1fr); gap: 10px">\n' + grid + '</div>\n'
            + '</div>\n</div>\n' + nav(["桌台", "存酒", "交班", "我的"], "桌台"))
write("V2_StaffTables.dc.html", "美化版：服务员端桌台", body)


# ---------- 客人端酒单 ----------
WX = """<div aria-hidden="true" style="position: absolute; right: 12px; top: 50px; width: 87px; height: 32px; box-sizing: border-box; border: 0.5px solid rgba(255, 255, 255, 0.3); border-radius: 16px; background: rgba(255, 255, 255, 0.06); display: flex; align-items: center; justify-content: space-evenly">
<svg width="18" height="6" viewBox="0 0 18 6" fill="#FFFFFF"><circle cx="2.5" cy="3" r="1.6"></circle><circle cx="9" cy="3" r="2.2"></circle><circle cx="15.5" cy="3" r="1.6"></circle></svg>
<span style="width: 0.5px; height: 18px; background: rgba(255, 255, 255, 0.3)"></span>
<svg width="18" height="18" viewBox="0 0 18 18" fill="none" stroke="#FFFFFF" stroke-width="2"><circle cx="9" cy="9" r="6.5"></circle><circle cx="9" cy="9" r="2" fill="#FFFFFF" stroke="none"></circle></svg>
</div>
"""


def row(key, name, en, color, flavor, price, new=False):
    src, pos = IMG[key]
    tag = ""
    if new:
        tag = ('<span style="box-sizing: border-box; height: 16px; padding: 0 5px; border-radius: 8px; background: rgba(%s, 0.16); font-size: 10px; line-height: 16px; '
               'font-weight: 600; color: %s">新</span>' % (RGB[RED], RED))
    return """<div style="display: flex; gap: 14px; margin-bottom: 20px">
<img src="%s" alt="%s" style="width: 92px; height: 92px; flex: none; box-sizing: border-box; object-fit: cover; object-position: %s; border-radius: 12px; border: 0.5px solid rgba(255, 255, 255, 0.1); background: #111111; display: block">
<div style="flex: 1; min-width: 0; height: 92px; display: flex; flex-direction: column">
<div style="display: flex; align-items: center; gap: 6px"><span style="%s; font-size: 17px; line-height: 22px; font-weight: 600; letter-spacing: 0.02em; color: %s">%s</span>%s</div>
<div style="margin-top: 3px; font-size: 10px; line-height: 14px; letter-spacing: 0.14em; color: %s">%s</div>
<div style="margin-top: 5px; display: flex; align-items: center; gap: 7px; font-size: 12px; line-height: 16px; color: %s">%s%s</div>
<div style="margin-top: auto; display: flex; align-items: flex-end; justify-content: space-between">
<span style="line-height: 24px">%s</span>
<button type="button" class="tap" style="width: 62px; height: 30px; box-sizing: border-box; border: 1px solid rgba(255, 255, 255, 0.26); border-radius: 15px; background: rgba(255, 255, 255, 0.05); color: %s; font-family: inherit; font-size: 12px; font-weight: 500; letter-spacing: 0.04em; padding: 0; cursor: pointer">选规格</button>
</div>
</div>
</div>
""" % (src, name, pos, SERIF, TXT, name, tag, MUTE, en, TXT2, dot(color, 6), flavor, money(price, 20, 12, TXT, 500), TXT)


def sec(cn, en):
    return ('<div style="height: 54px; display: flex; align-items: center; gap: 10px"><span style="%s; font-size: 18px; line-height: 24px; font-weight: 600; letter-spacing: 0.06em">%s</span>'
            '<span style="font-size: 10px; line-height: 14px; letter-spacing: 0.22em; color: %s">%s</span></div>\n' % (SERIF, cn, MUTE, en))


def cat(name, active=False):
    if active:
        return ('<a href="#" class="tap" style="position: relative; height: 54px; padding-left: 20px; display: flex; align-items: center; font-size: 14px; font-weight: 600; '
                'color: #FFFFFF">%s<span aria-hidden="true" style="position: absolute; right: -1px; top: 18px; width: 2px; height: 18px; border-radius: 1px; '
                'background: linear-gradient(180deg, #FFFFFF, #9A9CA5)"></span></a>\n' % name)
    return '<a href="#" class="tap" style="height: 54px; padding-left: 20px; display: flex; align-items: center; font-size: 14px; color: %s">%s</a>\n' % (MUTE, name)


tabs2 = ('<span style="display: flex; align-items: center; gap: 12px"><a href="#" class="tap" style="font-weight: 600; color: #FFFFFF">酒单</a>'
         '<span aria-hidden="true" style="width: 1px; height: 12px; background: rgba(255, 255, 255, 0.28)"></span><a href="#" class="tap">存酒</a></span>')
rows = (sec("招牌", "SIGNATURE") + row("gt", "金汤力", "GIN &amp; TONIC", GREEN, "清爽 · 微苦", "68") + row("negroni", "尼格罗尼", "NEGRONI", RED, "苦甜 · 草本", "78")
        + row("oldfashioned", "古典", "OLD FASHIONED", AMBER, "浓烈 · 橙香", "78") + row("clover", "三叶草俱乐部", "CLOVER CLUB", VIOLET, "果香 · 绵密", "72", True)
        + sec("经典", "CLASSICS") + row("mojito", "莫吉托", "MOJITO", GREEN, "清爽 · 薄荷", "62") + row("highball", "威士忌嗨棒", "HIGHBALL", BLUE, "清爽 · 气泡", "58"))
cats = cat("招牌", True) + cat("经典") + cat("威士忌") + cat("精酿") + cat("葡萄酒") + cat("无酒精") + cat("小食")
cart = ('<div style="position: absolute; left: 16px; right: 16px; bottom: 28px; height: 60px; box-sizing: border-box; border-radius: 30px; %s; padding: 0 8px 0 22px; display: flex; align-items: center">' % GLASS
        + '<a href="#" aria-label="购物车，2 件" class="tap" style="position: relative; width: 28px; height: 28px; display: block"><svg aria-hidden="true" width="28" height="28" viewBox="0 0 28 28" '
          'fill="none" stroke="#FFFFFF" stroke-width="1.5" stroke-linejoin="round"><path d="M6 10h16l-1.2 13H7.2L6 10z"></path><path d="M10.5 12.5V8.2a3.5 3.5 0 0 1 7 0v4.3" stroke-linecap="round"></path></svg>'
          '<span style="position: absolute; right: -7px; top: -4px; width: 16px; height: 16px; border-radius: 8px; background: %s; color: #0B0B0C; font-size: 10px; line-height: 16px; font-weight: 700; text-align: center">2</span></a>' % RED
        + '<span style="margin-left: 20px; %s; font-weight: 600; line-height: 30px"><span style="font-size: 13px; margin-right: 2px; color: %s">¥</span><span style="font-size: 24px; %s">146</span></span>' % (SERIF, TXT2, SILVER_TXT)
        + '<button type="button" class="tap" style="margin-left: auto; width: 108px; height: 44px; border: 0; border-radius: 22px; %s; font-family: inherit; font-size: 15px; font-weight: 600; '
          'letter-spacing: 0.08em; padding: 0; cursor: pointer; box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.9), 0 2px 8px rgba(0, 0, 0, 0.35)">去结算</button></div>\n' % SILVER_BTN)
body = wrap(band(tabs2, "拾光小酒馆", chip("A3 桌")) + WX + PANEL
            + '<nav style="position: absolute; left: 0; top: 0; bottom: 0; width: 84px; box-sizing: border-box; border-right: 0.5px solid %s; padding-top: 8px; display: flex; flex-direction: column">\n' % HAIR
            + cats + '</nav>\n<main style="position: absolute; left: 84px; right: 0; top: 0; bottom: 0; box-sizing: border-box; padding: 2px 16px 0; overflow: hidden">\n'
            + rows + '</main>\n</div>\n' + cart)
write("V2_Menu.dc.html", "美化版：客人端酒单", body)
print("v2 ok")
