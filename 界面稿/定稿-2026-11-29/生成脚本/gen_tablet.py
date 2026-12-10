# -*- coding: utf-8 -*-
"""吧台平板版（横屏 1180x820，美化版的黑银加点缀色）：桌台、点单、结账、交班、工作台、存酒，共六张。
用法：python3 gen_tablet.py <画板文件夹>
"""
import io
import sys

OUT = sys.argv[1]
W, H = 1180, 820

SERIF = "font-family: 'Noto Serif SC', 'Songti SC', 'STSong', serif"
SANS = ("font-family: -apple-system, BlinkMacSystemFont, 'PingFang SC', 'HarmonyOS Sans SC', "
        "'MiSans', 'Microsoft YaHei', sans-serif")
IMG = {
    "gt": ("/_blob/55f0dd5f71ca2cc7208706e94de98d90", "56% 36%"),
    "negroni": ("/_blob/14b2c544878aa4df24a58b404ee67857", "50% 42%"),
    "oldfashioned": ("/_blob/cd34f9f8689d2212a3d2738508d8db19", "50% 56%"),
    "clover": ("/_blob/8fb242cc58497b4648d9b5cb04f44664", "50% 56%"),
    "mojito": ("/_blob/cf0db22c96ea65d19a36972acbc529e5", "50% 40%"),
    "espresso": ("/_blob/1a53dbb1331a62e852935950a8285644", "50% 52%"),
    "highball": ("/_blob/30c5045ea3f235a25d2634bdab9f99e6", "44% 60%"),
    "sour": ("/_blob/27d7cc8cb701c251e71fb4cfcf17afcc", "50% 68%"),
}
BG, SURF, TXT, TXT2, MUTE = "#09090A", "#141416", "#F3F3F5", "#B9B9C0", "#85858C"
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
<title>__TITLE__</title>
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
@keyframes vPulse{0%,100%{box-shadow:0 0 0 0 rgba(61,214,140,.5)}60%{box-shadow:0 0 0 6px rgba(61,214,140,0)}}
.v-pulse{animation:vPulse 2.4s infinite ease-out}
@media (prefers-reduced-motion:reduce){.v-pulse{animation:none}}
</style>
</helmet>
<div style="width: 1180px; height: 820px; box-sizing: border-box; position: relative; overflow: hidden; background: __BG__; color: __TXT__; __SANS__; -webkit-font-smoothing: antialiased">
"""
TAIL = """
</div>
</x-dc>
<script type="text/x-dc" data-dc-script data-props='{"$preview":{"width":1180,"height":820}}'>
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
    head = HEAD.replace("__TITLE__", title).replace("__BG__", BG).replace("__TXT__", TXT).replace("__SANS__", SANS)
    io.open(OUT + "/" + name, "w", encoding="utf-8").write(head + body + TAIL)


def dot(color, size=7, pulse=False):
    return ('<span aria-hidden="true"%s style="display: inline-block; flex: none; width: %dpx; height: %dpx; border-radius: %dpx; background: %s"></span>'
            % (' class="v-pulse"' if pulse else "", size, size, size, color))


def money(n, size, small, color=TXT, weight=600):
    return ('<span style="%s; font-weight: %d; color: %s"><span style="font-size: %dpx; margin-right: 2px">¥</span><span style="font-size: %dpx">%s</span></span>'
            % (SERIF, weight, color, small, size, n))


def thumb(key, size, radius=9):
    src, pos = IMG[key]
    return ('<img src="%s" alt="" style="width: %dpx; height: %dpx; flex: none; object-fit: cover; object-position: %s; border-radius: %dpx; background: #111111; display: block">'
            % (src, size, size, pos, radius))


ICONS = {
    "工作台": "M4 11l8-7 8 7v8a1 1 0 0 1-1 1h-4v-6h-6v6H5a1 1 0 0 1-1-1z",
    "桌台": "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z",
    "存酒": "M10 3h4v4l2 3v10a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1V10l2-3z",
    "交班": "M7 8h11l-3-3M17 16H6l3 3",
    "我的": "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4.5 20a7.5 7.5 0 0 1 15 0",
}


def rail(active):
    out = ('<nav style="position: absolute; left: 16px; top: 16px; bottom: 16px; width: 76px; box-sizing: border-box; border-radius: 26px; %s; '
           'padding: 16px 0; display: flex; flex-direction: column; align-items: center; gap: 8px">\n' % GLASS)
    out += ('<div aria-hidden="true" style="width: 44px; height: 44px; border-radius: 14px; %s; display: flex; align-items: center; justify-content: center; '
            '%s; font-size: 20px; font-weight: 700; margin-bottom: 14px">拾</div>\n' % (SILVER_BTN, SERIF))
    for it in ["工作台", "桌台", "存酒", "我的"]:
        on = it == active
        color = "#FFFFFF" if on else MUTE
        bg = "background: rgba(255, 255, 255, 0.12); " if on else ""
        out += ('<a href="#" class="tap" style="width: 60px; height: 60px; border-radius: 18px; %sdisplay: flex; flex-direction: column; align-items: center; '
                'justify-content: center; gap: 4px; font-size: 11px; line-height: 14px; font-weight: %d; color: %s"><svg aria-hidden="true" width="24" height="24" '
                'viewBox="0 0 24 24" fill="none" stroke="%s" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="%s"></path></svg>%s</a>\n'
                % (bg, 600 if on else 400, color, color, ICONS[it], it))
    out += ('<div style="margin-top: auto; width: 44px; height: 44px; border-radius: 22px; background: rgba(255, 255, 255, 0.08); border: 0.5px solid %s; display: flex; '
            'align-items: center; justify-content: center; %s; font-size: 16px; font-weight: 600; position: relative">周<span aria-hidden="true" class="v-pulse" '
            'style="position: absolute; right: 1px; bottom: 1px; width: 9px; height: 9px; border-radius: 5px; background: %s; border: 2px solid #1A1A1D"></span></div>\n'
            % (HAIR, SERIF, GREEN))
    return out + "</nav>\n"


def panel_open():
    return ('<aside style="position: absolute; right: 16px; top: 16px; bottom: 16px; width: 400px; box-sizing: border-box; border-radius: 24px; %s; '
            'padding: 26px 24px 24px; display: flex; flex-direction: column">\n' % CARD)


def silver_btn(text, flex=True, w=0):
    size = "flex: 1" if flex else "width: %dpx" % w
    return ('<button type="button" class="tap" style="%s; height: 56px; border: 0; border-radius: 28px; %s; font-family: inherit; font-size: 17px; font-weight: 600; '
            'letter-spacing: 0.04em; padding: 0; cursor: pointer; box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.9), 0 2px 8px rgba(0, 0, 0, 0.35)">%s</button>' % (size, SILVER_BTN, text))


def ghost_btn(text, w):
    return ('<button type="button" class="tap" style="width: %dpx; height: 56px; box-sizing: border-box; border: 1px solid rgba(255, 255, 255, 0.26); border-radius: 28px; '
            'background: rgba(255, 255, 255, 0.05); color: %s; font-family: inherit; font-size: 16px; font-weight: 500; padding: 0; cursor: pointer">%s</button>' % (w, TXT, text))


# ---------- 桌台页 ----------
def stat(color, label, value_html):
    lead = dot(color) if color else ""
    return ('<div style="flex: 1"><div style="display: flex; align-items: center; gap: 7px; font-size: 12px; line-height: 16px; letter-spacing: 0.06em; color: %s">%s%s</div>'
            '<div style="margin-top: 5px; line-height: 28px">%s</div></div>' % (MUTE, lead, label, value_html))


def num(n):
    return '<span style="%s; font-size: 22px; font-weight: 600; color: %s">%s</span>' % (SERIF, TXT, n)


def tile(no, color=None, amount=None, since="", tag="", selected=False):
    ring = "; box-shadow: 0 0 0 2px #F3F3F5" if selected else ""
    if color is None:
        return ('<a href="#" class="tap" style="position: relative; height: 120px; box-sizing: border-box; border-radius: 18px; background: #18181B; border: 0.5px solid %s; '
                'padding: 14px; display: flex; flex-direction: column"><span style="%s; font-size: 22px; line-height: 26px; font-weight: 600; color: %s">%s</span>'
                '<span style="margin-top: auto; font-size: 12px; line-height: 16px; color: %s">空</span></a>\n' % (HAIR, SERIF, TXT2, no, MUTE))
    tag_html = ""
    if tag:
        tag_html = ('<span style="position: absolute; right: 10px; top: 13px; height: 20px; padding: 0 8px; border-radius: 10px; background: %s; color: #0B0B0C; '
                    'font-size: 11px; line-height: 20px; font-weight: 700">%s</span>' % (color, tag))
    return ('<a href="#" class="tap" style="position: relative; height: 120px; box-sizing: border-box; border-radius: 18px; background: linear-gradient(180deg, rgba(%s, 0.24) 0%%, '
            'rgba(%s, 0.07) 100%%); border: 0.5px solid rgba(%s, 0.55); padding: 14px; display: flex; flex-direction: column%s"><span style="%s; font-size: 22px; line-height: 26px; '
            'font-weight: 600; color: #FFFFFF">%s</span><span style="margin-top: 3px; font-size: 12px; line-height: 16px; color: rgba(255, 255, 255, 0.62)">%s</span>'
            '<span style="margin-top: auto; line-height: 22px">%s</span>%s</a>\n'
            % (RGB[color], RGB[color], RGB[color], ring, SERIF, no, since, money(amount, 18, 12, "#FFFFFF"), tag_html))


def tabs(items, active):
    out = '<div style="height: 46px; display: flex; align-items: center; gap: 30px; padding: 0 6px">\n'
    for it in items:
        if it == active:
            out += ('<a href="#" class="tap" style="position: relative; height: 46px; display: flex; align-items: center; font-size: 16px; font-weight: 600; color: #FFFFFF">%s'
                    '<span aria-hidden="true" style="position: absolute; left: 0; right: 0; bottom: 6px; height: 2px; border-radius: 1px; background: linear-gradient(90deg, #FFFFFF, #9A9CA5)"></span></a>\n' % it)
        else:
            out += '<a href="#" class="tap" style="height: 46px; display: flex; align-items: center; font-size: 16px; color: %s">%s</a>\n' % (MUTE, it)
    return out + "</div>\n"


def item(key, name, qty, amount):
    pic = thumb(key, 42) if key else ('<span aria-hidden="true" style="width: 42px; height: 42px; flex: none; border-radius: 9px; background: rgba(255, 255, 255, 0.06); '
                                      'border: 0.5px solid %s; display: flex; align-items: center; justify-content: center; %s; font-size: 15px; color: %s">%s</span>' % (HAIR, SERIF, TXT2, name[0]))
    return ('<div style="height: 58px; display: flex; align-items: center; gap: 12px">%s<span style="%s; font-size: 16px; font-weight: 600">%s</span>'
            '<span style="font-size: 13px; color: %s">× %s</span><span style="margin-left: auto">%s</span></div>\n' % (pic, SERIF, name, MUTE, qty, money(amount, 16, 11, TXT, 500)))


grid = (tile("A1") + tile("A2") + tile("A3", RED, "386", "1 小时 12 分", "新单", True) + tile("A4")
        + tile("A5", AMBER, "520", "48 分钟") + tile("A6") + tile("B1") + tile("B2", AMBER, "240", "25 分钟")
        + tile("B3", GREEN, "68", "已付 · 扫码", "待出酒") + tile("B4") + tile("B5") + tile("B6")
        + tile("C1") + tile("C2") + tile("C3") + tile("C4"))
main = ('<main style="position: absolute; left: 116px; top: 16px; bottom: 16px; width: 624px">\n'
        + '<div style="height: 64px; display: flex; align-items: center; gap: 16px"><span style="%s; font-size: 30px; line-height: 38px; font-weight: 600; letter-spacing: 0.08em; color: #FFFFFF">桌台</span>' % SERIF
        + '<span style="font-size: 14px; color: %s">拾光小酒馆 · 11月29日 周日</span></div>\n' % MUTE
        + '<div style="height: 80px; box-sizing: border-box; border-radius: 20px; %s; padding: 0 22px; display: flex; align-items: center">%s%s%s%s</div>\n'
        % (CARD, stat(AMBER, "在座", num("3")), stat(GREEN, "待出酒", num("1")), stat(None, "空桌", num("12")), stat(None, "还没结", money("1,146", 22, 13)))
        + '<div style="margin-top: 8px">' + tabs(["全部", "大厅", "吧台", "露台"], "全部") + '</div>\n'
        + '<div style="margin-top: 6px; display: grid; grid-template-columns: repeat(4, 1fr); gap: 12px">\n' + grid + '</div>\n</main>\n')
side = (panel_open()
        + '<div style="display: flex; align-items: center"><span style="%s; font-size: 36px; line-height: 44px; font-weight: 600; color: #FFFFFF">A3</span>' % SERIF
        + '<span style="margin-left: 14px; font-size: 14px; line-height: 20px; color: %s">2 人 · 1 小时 12 分<br>20:30 开台 · 小周</span>' % MUTE
        + '<a href="#" class="tap" style="margin-left: auto; font-size: 14px; color: %s">换桌 · 并单</a></div>\n' % TXT2
        + '<div style="margin-top: 18px; border-radius: 16px; background: linear-gradient(180deg, rgba(%s, 0.2), rgba(%s, 0.06)); border: 0.5px solid rgba(%s, 0.5); padding: 12px 14px; display: flex; align-items: center; gap: 12px">' % (RGB[RED], RGB[RED], RGB[RED])
        + '%s<div style="flex: 1; min-width: 0"><div style="font-size: 14px; font-weight: 600; color: #FFFFFF">客人刚扫码点了 1 杯</div><div style="margin-top: 2px; font-size: 12px; color: rgba(255, 255, 255, 0.66)">莫吉托 × 1 · 已付 ¥62</div></div>' % thumb("mojito", 40)
        + '<button type="button" class="tap" style="height: 34px; padding: 0 16px; border: 0; border-radius: 17px; background: %s; color: #0B0B0C; font-family: inherit; font-size: 13px; font-weight: 700; cursor: pointer">出酒了</button></div>\n' % RED
        + '<div style="margin-top: 18px; font-size: 12px; line-height: 16px; letter-spacing: 0.12em; color: %s">已经点的</div>\n' % MUTE
        + '<div style="margin-top: 4px">' + item("gt", "金汤力", "2", "136") + item("oldfashioned", "古典", "2", "156") + item("clover", "三叶草俱乐部", "1", "72") + item(None, "盐烤坚果", "1", "22") + '</div>\n'
        + '<div style="margin-top: auto; border-top: 0.5px solid %s; padding-top: 16px; display: flex; align-items: flex-end"><span style="font-size: 13px; line-height: 18px; letter-spacing: 0.08em; color: %s; padding-bottom: 8px">还没结</span>' % (HAIR, MUTE)
        + '<span style="margin-left: auto; %s; font-weight: 600"><span style="font-size: 18px; margin-right: 3px; color: %s">¥</span><span style="font-size: 40px; line-height: 46px; %s">386</span></span></div>\n' % (SERIF, TXT2, SILVER_TXT)
        + '<div style="margin-top: 16px; display: flex; gap: 12px">' + ghost_btn("加单", 112) + silver_btn("结账 ¥386") + '</div>\n</aside>\n')
write("V2_PadTables.dc.html", "美化版：吧台平板桌台页", rail("桌台") + main + side)


# ---------- 点单页 ----------
def chip(text, on=False):
    if on:
        return ('<a href="#" class="tap" style="height: 38px; padding: 0 20px; border-radius: 19px; %s; display: flex; align-items: center; font-size: 15px; font-weight: 600">%s</a>' % (SILVER_BTN, text))
    return ('<a href="#" class="tap" style="height: 38px; box-sizing: border-box; padding: 0 18px; border-radius: 19px; border: 0.5px solid rgba(255, 255, 255, 0.16); background: rgba(255, 255, 255, 0.04); '
            'display: flex; align-items: center; font-size: 15px; color: %s">%s</a>' % (TXT2, text))


PLUS = ('<button type="button" aria-label="加一杯" class="tap" style="width: 36px; height: 36px; border: 0; border-radius: 18px; background: #F3F3F5; padding: 0; display: flex; '
        'align-items: center; justify-content: center; cursor: pointer"><svg aria-hidden="true" width="14" height="14" viewBox="0 0 12 12" stroke="#0B0B0C" stroke-width="1.8" '
        'stroke-linecap="round"><path d="M2 6h8M6 2v8"></path></svg></button>')
MINUS = ('<button type="button" aria-label="减一杯" class="tap" style="width: 36px; height: 36px; box-sizing: border-box; border: 1px solid rgba(255, 255, 255, 0.26); border-radius: 18px; '
         'background: transparent; padding: 0; display: flex; align-items: center; justify-content: center; cursor: pointer"><svg aria-hidden="true" width="14" height="14" '
         'viewBox="0 0 12 12" stroke="#F3F3F5" stroke-width="1.6" stroke-linecap="round"><path d="M2 6h8"></path></svg></button>')


def card(key, name, color, flavor, price, qty=0):
    src, pos = IMG[key]
    ctl = PLUS
    ring = ""
    if qty:
        ctl = MINUS + '<span style="width: 30px; text-align: center; %s; font-size: 18px; font-weight: 600">%d</span>' % (SERIF, qty) + PLUS
        ring = "; box-shadow: 0 0 0 1.5px rgba(243, 243, 245, 0.85)"
    return ('<div style="border-radius: 18px; %s; overflow: hidden%s"><img src="%s" alt="%s" style="width: 100%%; height: 124px; object-fit: cover; object-position: %s; display: block; background: #111111">'
            '<div style="padding: 12px 14px 14px"><div style="%s; font-size: 17px; line-height: 22px; font-weight: 600; white-space: nowrap">%s</div>'
            '<div style="margin-top: 4px; display: flex; align-items: center; gap: 7px; font-size: 12px; line-height: 16px; color: %s">%s%s</div>'
            '<div style="margin-top: 10px; display: flex; align-items: center; justify-content: space-between"><span style="line-height: 26px">%s</span>'
            '<span style="display: flex; align-items: center">%s</span></div></div></div>\n'
            % (CARD, ring, src, name, pos, SERIF, name, TXT2, dot(color, 6), flavor, money(price, 20, 12, TXT, 500), ctl))


def oitem(key, name, note, qty, amount):
    note_html = ('<div style="margin-top: 2px; font-size: 12px; color: %s">%s</div>' % (MUTE, note)) if note else ""
    return ('<div style="height: 66px; display: flex; align-items: center; gap: 12px">%s<div style="flex: 1; min-width: 0"><div style="%s; font-size: 16px; font-weight: 600">%s</div>%s</div>'
            '<span style="font-size: 14px; color: %s">× %s</span><span style="width: 62px; text-align: right">%s</span></div>\n' % (thumb(key, 42), SERIF, name, note_html, TXT2, qty, money(amount, 16, 11, TXT, 500)))


cards = (card("gt", "金汤力", GREEN, "清爽 · 微苦", "68", 1) + card("negroni", "尼格罗尼", RED, "苦甜 · 草本", "78") + card("oldfashioned", "古典", AMBER, "浓烈 · 橙香", "78", 2)
         + card("clover", "三叶草俱乐部", VIOLET, "果香 · 绵密", "72") + card("mojito", "莫吉托", GREEN, "清爽 · 薄荷", "62") + card("highball", "威士忌嗨棒", BLUE, "清爽 · 气泡", "58")
         + card("sour", "威士忌酸", AMBER, "酸甜 · 顺口", "68") + card("espresso", "浓缩马天尼", VIOLET, "咖啡 · 微甜", "72"))
main = ('<main style="position: absolute; left: 116px; top: 16px; bottom: 0; width: 624px; overflow: hidden">\n'
        + '<div style="height: 64px; display: flex; align-items: center; gap: 14px"><a href="#" class="tap" aria-label="回到桌台" style="width: 40px; height: 40px; border-radius: 20px; background: rgba(255, 255, 255, 0.07); '
          'border: 0.5px solid %s; display: flex; align-items: center; justify-content: center"><svg aria-hidden="true" width="9" height="15" viewBox="0 0 7 12" fill="none" stroke="#F3F3F5" stroke-width="1.5" '
          'stroke-linecap="round" stroke-linejoin="round"><path d="M6 1L1 6l5 5"></path></svg></a>' % HAIR
        + '<span style="%s; font-size: 30px; line-height: 38px; font-weight: 600; letter-spacing: 0.04em; color: #FFFFFF">A3 点单</span>' % SERIF
        + '<span style="font-size: 14px; color: %s">2 人 · 已点 ¥386</span></div>\n' % MUTE
        + '<div style="margin-top: 6px; display: flex; gap: 10px">' + chip("招牌", True) + chip("经典") + chip("威士忌") + chip("精酿") + chip("葡萄酒") + chip("无酒精") + chip("小食") + '</div>\n'
        + '<div style="margin-top: 18px; display: grid; grid-template-columns: repeat(3, 1fr); gap: 14px">\n' + cards + '</div>\n</main>\n')
side = (panel_open()
        + '<div style="display: flex; align-items: baseline"><span style="%s; font-size: 26px; line-height: 34px; font-weight: 600; color: #FFFFFF">这一次点的</span>' % SERIF
        + '<span style="margin-left: 12px; font-size: 14px; color: %s">3 杯</span><a href="#" class="tap" style="margin-left: auto; font-size: 14px; color: %s">清空</a></div>\n' % (MUTE, TXT2)
        + '<div style="margin-top: 14px">' + oitem("gt", "金汤力", "少冰", "1", "68") + oitem("oldfashioned", "古典", "", "2", "156") + '</div>\n'
        + '<a href="#" class="tap" style="margin-top: 10px; height: 48px; box-sizing: border-box; border-radius: 14px; border: 0.5px dashed rgba(255, 255, 255, 0.22); display: flex; align-items: center; '
          'padding: 0 14px; font-size: 14px; color: %s">给吧台留句话，比如"先上金汤力"</a>\n' % MUTE
        + '<div style="margin-top: auto; border-top: 0.5px solid %s; padding-top: 16px; display: flex; align-items: flex-end"><span style="font-size: 13px; line-height: 18px; letter-spacing: 0.08em; color: %s; padding-bottom: 8px">这一次</span>' % (HAIR, MUTE)
        + '<span style="margin-left: auto; %s; font-weight: 600"><span style="font-size: 18px; margin-right: 3px; color: %s">¥</span><span style="font-size: 40px; line-height: 46px; %s">224</span></span></div>\n' % (SERIF, TXT2, SILVER_TXT)
        + '<div style="margin-top: 16px; display: flex; gap: 12px">' + ghost_btn("下单并收款", 138) + silver_btn("下单 ¥224") + '</div>\n</aside>\n')
write("V2_PadOrder.dc.html", "美化版：吧台平板点单页", rail("桌台") + main + side)
# ---------- 结账页（左边账单，右边收款码） ----------
import random

LINE = "0.5px solid rgba(255, 255, 255, 0.08)"
BACK = ('<a href="#" class="tap" aria-label="返回" style="width: 40px; height: 40px; border-radius: 20px; background: rgba(255, 255, 255, 0.07); '
        'border: 0.5px solid %s; display: flex; align-items: center; justify-content: center"><svg aria-hidden="true" width="9" height="15" viewBox="0 0 7 12" fill="none" stroke="#F3F3F5" stroke-width="1.5" '
        'stroke-linecap="round" stroke-linejoin="round"><path d="M6 1L1 6l5 5"></path></svg></a>' % HAIR)


def fake_qr(size=25, m=8):
    rnd = random.Random(11)
    g = [[rnd.random() < 0.47 for _ in range(size)] for _ in range(size)]
    for r0, c0 in [(0, 0), (0, size - 7), (size - 7, 0)]:
        for r in range(-1, 8):
            for c in range(-1, 8):
                if 0 <= r0 + r < size and 0 <= c0 + c < size:
                    g[r0 + r][c0 + c] = False
        for r in range(7):
            for c in range(7):
                g[r0 + r][c0 + c] = r in (0, 6) or c in (0, 6) or (2 <= r <= 4 and 2 <= c <= 4)
    rects = "".join('<rect x="%d" y="%d" width="%d" height="%d"></rect>' % (c * m, r * m, m, m) for r in range(size) for c in range(size) if g[r][c])
    px = size * m
    return '<svg role="img" aria-label="收款码（示意）" width="%d" height="%d" viewBox="0 0 %d %d" fill="#111111" shape-rendering="crispEdges">%s</svg>' % (px, px, px, px, rects)


def box(inner, mt=12, pad="16px 22px"):
    return '<div style="margin-top: %dpx; border-radius: 20px; %s; padding: %s">%s</div>\n' % (mt, CARD, pad, inner)


def lab(text):
    return '<span style="font-size: 12px; line-height: 16px; letter-spacing: 0.12em; color: %s">%s</span>' % (MUTE, text)


def bill(key, name, qty, unit, amount, last=False):
    border = "" if last else "border-bottom: %s; " % LINE
    pic = thumb(key, 40) if key else ('<span aria-hidden="true" style="width: 40px; height: 40px; flex: none; border-radius: 9px; background: rgba(255, 255, 255, 0.06); border: 0.5px solid %s; '
                                      'display: flex; align-items: center; justify-content: center; %s; font-size: 15px; color: %s">%s</span>' % (HAIR, SERIF, TXT2, name[0]))
    return ('<div style="%sheight: 60px; display: flex; align-items: center; gap: 14px">%s<span style="%s; font-size: 17px; font-weight: 600; color: #FFFFFF">%s</span>'
            '<span style="margin-left: auto; width: 70px; text-align: right; font-size: 14px; color: %s">¥%s</span><span style="width: 50px; text-align: right; font-size: 14px; color: %s">× %s</span>'
            '<span style="width: 90px; text-align: right">%s</span></div>' % (border, pic, SERIF, name, MUTE, unit, TXT2, qty, money(amount, 18, 12, TXT, 500)))


def kv(k, v, h=44, top=False):
    border = "border-top: %s; " % LINE if top else ""
    return '<div style="%sheight: %dpx; display: flex; align-items: center; font-size: 15px; color: %s"><span>%s</span><span style="margin-left: auto">%s</span></div>' % (border, h, TXT2, k, v)


main = ('<main style="position: absolute; left: 116px; top: 16px; bottom: 16px; width: 624px">\n'
        + '<div style="height: 64px; display: flex; align-items: center; gap: 14px">' + BACK
        + '<span style="%s; font-size: 30px; line-height: 38px; font-weight: 600; letter-spacing: 0.04em; color: #FFFFFF">A3 结账</span>' % SERIF
        + '<span style="font-size: 14px; color: %s">2 人 · 1 小时 12 分 · 小周</span></div>\n' % MUTE
        + box(bill("gt", "金汤力", "2", "68", "136") + bill("oldfashioned", "古典", "2", "78", "156") + bill("clover", "三叶草俱乐部", "1", "72", "72") + bill(None, "盐烤坚果", "1", "22", "22", True), 6, "4px 22px")
        + box('<div style="display: flex; align-items: center; gap: 12px">' + lab("折扣") + '<span style="margin-left: 10px; display: flex; gap: 10px">' + chip("无", True) + chip("熟客 9 折") + chip("生日 8 折") + chip("抹零") + '</span></div>', 12, "14px 22px")
        + box(kv("合计", money("386", 16, 11, TXT, 500), 40) + kv("折扣", '<span style="%s; font-size: 16px; color: %s">− ¥0</span>' % (SERIF, TXT2), 40)
              + kv('<span style="color: #FFFFFF; font-weight: 600">应收</span>', money("386", 24, 14), 56, True), 12, "6px 22px 2px")
        + '</main>\n')
side = (panel_open()
        + '<div style="text-align: center">' + lab("A3 桌 · 应收") + '</div>'
        + '<div style="margin-top: 2px; display: flex; justify-content: center; align-items: flex-end"><span style="%s; font-size: 20px; line-height: 44px; font-weight: 600; color: %s; margin-right: 5px">¥</span>' % (SERIF, TXT2)
        + '<span style="%s; font-size: 60px; line-height: 66px; font-weight: 600; %s">386</span></div>' % (SERIF, SILVER_TXT)
        + '<div style="margin: 16px auto 0; width: 244px; height: 244px; border-radius: 24px; background: #FFFFFF; display: flex; align-items: center; justify-content: center; box-shadow: 0 16px 40px rgba(0, 0, 0, 0.5)">%s</div>' % fake_qr()
        + '<div style="margin-top: 18px; display: flex; justify-content: center; gap: 18px; font-size: 14px; color: %s"><span style="display: flex; align-items: center; gap: 7px">%s微信</span><span style="display: flex; align-items: center; gap: 7px">%s支付宝</span></div>' % (TXT2, dot(GREEN), dot(BLUE))
        + '<div style="margin-top: 10px; text-align: center; font-size: 17px; line-height: 24px; font-weight: 600; color: #FFFFFF">请顾客扫码支付</div>'
        + '<div style="margin: 12px auto 0; width: 150px; height: 38px; border-radius: 19px; background: rgba(%s, 0.12); border: 0.5px solid rgba(%s, 0.4); display: flex; align-items: center; justify-content: center; gap: 8px; font-size: 13px; color: %s">%s等待支付</div>' % (RGB[AMBER], RGB[AMBER], AMBER, dot(AMBER, 7))
        + '<div style="margin-top: auto; display: flex; gap: 10px">' + ghost_btn("现金", 110) + ghost_btn("团购核销", 122) + ghost_btn("存酒", 100) + '</div>\n</aside>\n')
write("V2_PadPay.dc.html", "美化版：吧台平板结账页", rail("桌台") + main + side)

# ---------- 交班页（左边本班收入，右边现金盘点） ----------
def leg(color, name, amount):
    return ('<div style="flex: 1"><div style="display: flex; align-items: center; gap: 7px; font-size: 13px; color: %s">%s%s</div><div style="margin-top: 4px">%s</div></div>'
            % (TXT2, dot(color), name, money(amount, 20, 12, TXT, 500)))


def seg(pct, color):
    return '<div style="width: %d%%; height: 10px; border-radius: 5px; background: %s"></div>' % (pct, color)


def small(color, label_text, value_html, sub):
    lead = dot(color) if color else ""
    return ('<div style="flex: 1; box-sizing: border-box; border-radius: 20px; %s; padding: 16px 22px"><div style="display: flex; align-items: center; gap: 7px; font-size: 12px; letter-spacing: 0.08em; color: %s">%s%s</div>'
            '<div style="margin-top: 6px; line-height: 32px">%s</div><div style="margin-top: 2px; font-size: 12px; color: %s">%s</div></div>' % (CARD, MUTE, lead, label_text, value_html, MUTE, sub))


main = ('<main style="position: absolute; left: 116px; top: 16px; bottom: 16px; width: 624px">\n'
        + '<div style="height: 64px; display: flex; align-items: center; gap: 16px"><span style="%s; font-size: 30px; line-height: 38px; font-weight: 600; letter-spacing: 0.08em; color: #FFFFFF">交班</span>' % SERIF
        + '<span style="font-size: 14px; color: %s">11月29日 周日 · 小周 · 18:00 开班</span></div>\n' % MUTE
        + box(lab("本班实收") + '<div style="margin-top: 4px; display: flex; align-items: flex-end"><span style="%s; font-size: 24px; line-height: 50px; font-weight: 600; color: %s; margin-right: 6px">¥</span>' % (SERIF, TXT2)
              + '<span style="%s; font-size: 64px; line-height: 72px; font-weight: 600; letter-spacing: -0.01em; %s">6,280</span></div>' % (SERIF, SILVER_TXT)
              + '<div style="margin-top: 16px; display: flex; gap: 4px">%s%s%s%s</div>' % (seg(63, GREEN), seg(24, BLUE), seg(10, AMBER), seg(3, VIOLET))
              + '<div style="margin-top: 16px; display: flex; gap: 12px">%s%s%s%s</div>' % (leg(GREEN, "微信", "3,960"), leg(BLUE, "支付宝", "1,480"), leg(AMBER, "现金", "620"), leg(VIOLET, "团购券", "220")), 6, "20px 22px 20px")
        + '<div style="margin-top: 12px; display: flex; gap: 12px">'
        + small(None, "订单", '<span style="%s; font-size: 26px; font-weight: 600">42</span><span style="margin-left: 4px; font-size: 13px; color: %s">单</span>' % (SERIF, MUTE), "退款 0 单")
        + small(AMBER, "未结", money("1,146", 26, 14), "3 桌，交班后转下一班")
        + small(None, "折扣和赠送", money("60", 26, 14), "2 单")
        + '</div>\n</main>\n')
side = (panel_open()
        + '<div style="display: flex; align-items: baseline"><span style="%s; font-size: 26px; line-height: 34px; font-weight: 600; color: #FFFFFF">现金盘点</span></div>\n' % SERIF
        + '<div style="margin-top: 12px">' + kv("备用金", money("500", 16, 11, TXT, 500), 46) + kv("现金收入", money("620", 16, 11, TXT, 500), 46)
        + kv('现金支出<span style="margin-left: 8px; font-size: 12px; color: %s">买冰块</span>' % MUTE, '<span style="%s; font-size: 16px; font-weight: 500; color: %s">− ¥80</span>' % (SERIF, RED), 46)
        + kv('<span style="color: #FFFFFF; font-weight: 600">应有现金</span>', money("1,040", 24, 14), 60, True) + '</div>\n'
        + '<div style="margin-top: 10px">' + lab("实点现金") + '</div>'
        + '<div style="margin-top: 8px; height: 60px; box-sizing: border-box; border-radius: 16px; background: rgba(255, 255, 255, 0.05); border: 1px solid rgba(255, 255, 255, 0.3); display: flex; align-items: center; padding: 0 18px">'
        + '<span style="%s; font-size: 16px; color: %s; margin-right: 4px">¥</span><span style="%s; font-size: 28px; font-weight: 600; color: #FFFFFF">1,040</span>' % (SERIF, TXT2, SERIF)
        + '<span style="margin-left: auto; height: 24px; padding: 0 10px; border-radius: 12px; background: rgba(%s, 0.16); color: %s; font-size: 12px; line-height: 24px; font-weight: 600; display: flex; align-items: center; gap: 6px">%s一致</span></div>\n' % (RGB[GREEN], GREEN, dot(GREEN, 6))
        + '<div style="margin-top: auto; text-align: center; font-size: 12px; line-height: 18px; color: %s">交班后本班数据锁定</div>' % MUTE
        + '<div style="margin-top: 12px; display: flex">' + silver_btn("交班") + '</div>\n</aside>\n')
write("V2_PadShift.dc.html", "美化版：吧台平板交班页", rail("工作台") + main + side)

# ====================== 第三批：工作台（店员）、存酒 ======================
CHEV = ('<svg aria-hidden="true" width="7" height="12" viewBox="0 0 7 12" fill="none" stroke="#85858C" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" '
        'style="margin-left: 8px"><path d="M1 1l5 5-5 5"></path></svg>')


def pill(text, h=40):
    return (f'<button type="button" class="tap" style="height: {h}px; box-sizing: border-box; padding: 0 {18 if h > 36 else 14}px; border: 1px solid rgba(255, 255, 255, 0.26); border-radius: {h // 2}px; '
            f'background: rgba(255, 255, 255, 0.05); color: {TXT}; font-family: inherit; font-size: {14 if h > 36 else 13}px; cursor: pointer; white-space: nowrap">{text}</button>')


def count(n):
    return (f'<span style="margin-left: 10px; height: 20px; min-width: 20px; box-sizing: border-box; padding: 0 6px; border-radius: 10px; background: rgba({RGB[RED]}, 0.18); '
            f'color: {RED}; font-size: 12px; line-height: 20px; font-weight: 700; text-align: center">{n}</span>')


def quick(path, text):
    return (f'<a href="#" class="tap" style="flex: 1; height: 124px; box-sizing: border-box; border-radius: 20px; {CARD}; display: flex; flex-direction: column; align-items: center; '
            f'justify-content: center; gap: 12px; font-size: 15px; color: {TXT}"><svg aria-hidden="true" width="30" height="30" viewBox="0 0 24 24" fill="none" stroke="#F3F3F5" '
            f'stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="{path}"></path></svg>{text}</a>')


def mini(no, color=None):
    if color:
        return (f'<a href="#" class="tap" style="height: 60px; border-radius: 12px; background: linear-gradient(180deg, rgba({RGB[color]}, 0.3), rgba({RGB[color]}, 0.1)); border: 0.5px solid rgba({RGB[color]}, 0.55); '
                f'display: flex; align-items: center; justify-content: center; {SERIF}; font-size: 16px; font-weight: 600; color: #FFFFFF">{no}</a>')
    return (f'<a href="#" class="tap" style="height: 60px; border-radius: 12px; background: rgba(255, 255, 255, 0.05); border: 0.5px solid {HAIR}; display: flex; align-items: center; justify-content: center; '
            f'{SERIF}; font-size: 16px; color: {MUTE}">{no}</a>')


def area(name, tiles):
    return (f'<div style="display: grid; grid-template-columns: 44px repeat(6, 1fr); gap: 8px; align-items: center"><span style="font-size: 12px; letter-spacing: 0.08em; color: {MUTE}">{name}</span>{tiles}</div>')


def qcard(color, pic, title, sub, action):
    if color:
        shell = f"background: linear-gradient(180deg, rgba({RGB[color]}, 0.2), rgba({RGB[color]}, 0.06)); border: 0.5px solid rgba({RGB[color]}, 0.5)"
        btn = (f'<button type="button" class="tap" style="height: 36px; padding: 0 18px; border: 0; border-radius: 18px; background: {color}; color: #0B0B0C; font-family: inherit; font-size: 14px; '
               f'font-weight: 700; cursor: pointer">{action}</button>')
    else:
        shell = f"background: rgba(255, 255, 255, 0.05); border: 0.5px solid {HAIR}"
        btn = pill(action, 36)
    return (f'<div style="margin-top: 12px; border-radius: 18px; {shell}; padding: 14px; display: flex; align-items: center; gap: 12px">{pic}<div style="flex: 1; min-width: 0">'
            f'<div style="font-size: 16px; line-height: 22px; font-weight: 600; color: #FFFFFF">{title}</div><div style="margin-top: 2px; font-size: 13px; line-height: 18px; color: rgba(255, 255, 255, 0.66)">{sub}</div></div>{btn}</div>\n')


mine = (f'<div style="flex: 1; box-sizing: border-box; height: 180px; border-radius: 20px; {CARD}; padding: 20px 22px">{lab("我的业绩")}'
        f'<div style="margin-top: 12px; display: flex; align-items: flex-end"><span style="{SERIF}; font-size: 20px; line-height: 44px; font-weight: 600; color: {TXT2}; margin-right: 5px">¥</span>'
        f'<span style="{SERIF}; font-size: 56px; line-height: 64px; font-weight: 600; {SILVER_TXT}">2,860</span></div>'
        f'<div style="margin-top: 12px; font-size: 14px; color: {TXT2}">20 单 · 提成 <span style="color: #FFFFFF; font-weight: 600">¥143</span></div></div>')
shift = (f'<div style="flex: 1; box-sizing: border-box; height: 180px; border-radius: 20px; {CARD}; padding: 20px 22px; display: flex; flex-direction: column"><div style="display: flex; align-items: center">{lab("本班")}'
         f'<span style="margin-left: 10px; font-size: 12px; color: {MUTE}">18:00 开班</span><span style="margin-left: auto">{pill("交班", 34)}</span></div>'
         f'<div style="margin-top: auto; display: flex">{stat(None, "实收", money("6,280", 22, 13))}{stat(None, "订单", num("42"))}{stat(AMBER, "未结", money("1,146", 22, 13))}</div></div>')
legend = (f'<span style="margin-left: 18px; display: flex; gap: 18px; font-size: 13px; color: {TXT2}"><span style="display: flex; align-items: center; gap: 6px">{dot(AMBER, 6)}已开台 3</span>'
          f'<span style="display: flex; align-items: center; gap: 6px">{dot(GREEN, 6)}待出品 1</span><span>空闲 12</span></span>')
floor = (area("大厅", mini("A1") + mini("A2") + mini("A3", RED) + mini("A4") + mini("A5", AMBER) + mini("A6"))
         + area("吧台", mini("B1") + mini("B2", AMBER) + mini("B3", GREEN) + mini("B4") + mini("B5") + mini("B6"))
         + area("露台", mini("C1") + mini("C2") + mini("C3") + mini("C4")))
tables_card = box(f'<div style="display: flex; align-items: center">{lab("桌台")}{legend}<a href="#" class="tap" style="margin-left: auto; display: flex; align-items: center; font-size: 13px; color: {TXT2}">全部{CHEV}</a></div>'
                  f'<div style="margin-top: 16px; display: flex; flex-direction: column; gap: 8px">{floor}</div>', 12, "18px 22px 20px")
main = ('<main style="position: absolute; left: 116px; top: 16px; bottom: 16px; width: 624px">\n'
        + f'<div style="height: 64px; display: flex; align-items: center; gap: 16px"><span style="{SERIF}; font-size: 30px; line-height: 38px; font-weight: 600; letter-spacing: 0.08em; color: #FFFFFF">工作台</span>'
          f'<span style="font-size: 14px; color: {MUTE}">二楼酒馆 · 11月29日 周日</span>'
          f'<span style="margin-left: auto; height: 32px; padding: 0 14px; border-radius: 16px; background: rgba(255, 255, 255, 0.07); border: 0.5px solid {HAIR}; display: flex; align-items: center; gap: 8px; '
          f'font-size: 13px; color: {TXT}">{dot(GREEN, 7, True)}小周 · 当班中</span></div>\n'
        + f'<div style="margin-top: 6px; display: flex; gap: 12px">{mine}{shift}</div>\n'
        + '<div style="margin-top: 12px; display: flex; gap: 12px">'
        + quick("M5 5h14v14H5zM12 8.5v7M8.5 12h7", "开台点单") + quick("M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h2v2h-2zM18 18h2v2h-2zM18 14h2M14 18h2", "收款")
        + quick("M10 3h4v4l2 3v10a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1V10l2-3z", "存酒") + '</div>\n'
        + tables_card + '</main>\n')
wine_pic = (f'<span aria-hidden="true" style="width: 44px; height: 44px; flex: none; border-radius: 9px; background: rgba(255, 255, 255, 0.06); border: 0.5px solid {HAIR}; display: flex; align-items: center; justify-content: center">'
            f'<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="{TXT2}" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="M10 3h4v4l2 3v10a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1V10l2-3z"></path></svg>{dot(RED, 7).replace("display: inline-block", "display: block; position: absolute; margin: -30px 0 0 34px")}</span>')
side = (panel_open()
        + f'<div style="display: flex; align-items: center"><span style="{SERIF}; font-size: 26px; line-height: 34px; font-weight: 600; color: #FFFFFF">待办</span>{count(3)}</div>\n'
        + '<div style="margin-top: 4px">'
        + qcard(RED, thumb("mojito", 44), "A3 新订单", "莫吉托 × 1 · 已付款", "出品")
        + qcard(GREEN, thumb("gt", 44), "B3 待出品", "金汤力 × 1 · 扫码单", "出品")
        + qcard(None, wine_pic, "存酒即将到期 2 瓶", "最早 3 天后到期", "查看")
        + '</div>\n</aside>\n')
write("V2_PadWork.dc.html", "美化版：吧台平板工作台", rail("工作台") + main + side)


# ---------- 存酒页（左边名单，右边这一瓶的详情） ----------
def bottle(pct, k=1.0):
    w, h, neck_w, neck_h = int(30 * k), int(64 * k), int(10 * k), int(14 * k)
    body_h = h - neck_h
    fill = int((body_h - 4) * pct / 100)
    r1, r2 = int(8 * k), int(6 * k)
    return (f'<span aria-hidden="true" style="position: relative; width: {w}px; height: {h}px; flex: none; display: block"><span style="position: absolute; left: {(w - neck_w) // 2}px; top: 0; width: {neck_w}px; '
            f'height: {neck_h}px; box-sizing: border-box; border-radius: 2px 2px 0 0; border: 1px solid rgba(255, 255, 255, 0.4); border-bottom: 0"></span><span style="position: absolute; left: 0; top: {neck_h}px; '
            f'width: {w}px; height: {body_h}px; box-sizing: border-box; border-radius: {r1}px {r1}px {r2}px {r2}px; border: 1px solid rgba(255, 255, 255, 0.4); overflow: hidden"><span style="position: absolute; left: 0; '
            f'right: 0; bottom: 0; height: {fill}px; background: linear-gradient(180deg, #D9DBE1, #8A8C95)"></span></span></span>')


def wrow(name, who, left, due_text, pct, warn=False, sel=False, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    bg = "background: rgba(255, 255, 255, 0.06); box-shadow: inset 2px 0 0 #F3F3F5; " if sel else ""
    c = RED if warn else GREEN
    return (f'<a href="#" class="tap" style="{border}{bg}height: 86px; display: flex; align-items: center; gap: 16px; padding: 0 22px">{bottle(pct)}<div style="flex: 1; min-width: 0">'
            f'<div style="{SERIF}; font-size: 18px; line-height: 24px; font-weight: 600; color: #FFFFFF">{name}</div><div style="margin-top: 3px; font-size: 13px; line-height: 18px; color: {TXT2}">{who}</div></div>'
            f'<span style="width: 104px; font-size: 14px; color: {TXT2}">{left}</span>'
            f'<span style="width: 124px; display: flex; align-items: center; justify-content: flex-end; gap: 7px; font-size: 14px; color: {c if warn else TXT2}">{dot(c, 6)}{due_text}</span></a>\n')


def rec(t, what, who, last=False):
    line = "" if last else '<span aria-hidden="true" style="position: absolute; left: 3px; top: 20px; bottom: -14px; width: 1px; background: rgba(255, 255, 255, 0.16)"></span>'
    return (f'<div style="position: relative; margin-top: 14px; padding-left: 22px"><span aria-hidden="true" style="position: absolute; left: 0; top: 7px; width: 7px; height: 7px; border-radius: 4px; '
            f'background: rgba(255, 255, 255, 0.5)"></span>{line}<div style="font-size: 15px; line-height: 20px; color: #FFFFFF">{what}</div>'
            f'<div style="margin-top: 2px; font-size: 12px; line-height: 16px; color: {MUTE}">{t} · {who}</div></div>')


def val(text):
    return f'<span style="color: #FFFFFF">{text}</span>'


search = (f'<div style="flex: 1; height: 46px; box-sizing: border-box; border-radius: 23px; background: rgba(255, 255, 255, 0.06); border: 0.5px solid {HAIR}; display: flex; align-items: center; padding: 0 18px; '
          f'gap: 10px; font-size: 15px; color: {MUTE}"><svg aria-hidden="true" width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="{MUTE}" stroke-width="1.5" stroke-linecap="round"><circle cx="7" cy="7" r="5"></circle>'
          '<path d="M11 11l3.5 3.5"></path></svg>手机号后四位或姓名</div>')
wlist = (f'<div style="margin-top: 14px; border-radius: 20px; {CARD}; overflow: hidden">\n'
         + wrow("麦卡伦 12 年", "王先生 · 尾号 6621", "剩余约 1/2", "12-12 到期", 50, sel=True) + wrow("野格", "王先生 · 尾号 6621", "剩余约 1/3", "3 天后到期", 33, warn=True)
         + wrow("百龄坛 12 年", "李女士 · 尾号 0935", "剩余约 3/4", "12-20 到期", 72) + wrow("添加利金酒", "陈先生 · 尾号 4410", "剩余约 1/4", "5 天后到期", 25, warn=True)
         + wrow("山崎 12 年", "赵先生 · 尾号 7788", "未开封", "12-28 到期", 100) + wrow("格兰菲迪 15 年", "周先生 · 尾号 2051", "剩余约 2/3", "01-05 到期", 66)
         + wrow("响 和风醇韵", "孙女士 · 尾号 3318", "未开封", "01-10 到期", 100, last=True) + '</div>\n')
main = ('<main style="position: absolute; left: 116px; top: 16px; bottom: 16px; width: 624px">\n'
        + f'<div style="height: 64px; display: flex; align-items: center; gap: 16px"><span style="{SERIF}; font-size: 30px; line-height: 38px; font-weight: 600; letter-spacing: 0.08em; color: #FFFFFF">存酒</span>'
          f'<span style="font-size: 14px; color: {MUTE}">在存 18 瓶 · 即将到期 2 瓶</span><span style="margin-left: auto">{pill("新增存酒")}</span></div>\n'
        + f'<div style="margin-top: 6px; display: flex; align-items: center; gap: 10px">{search}' + chip("全部", True) + chip("即将到期") + '</div>\n'
        + wlist + '</main>\n')
side = (panel_open()
        + f'<div style="display: flex; align-items: center; gap: 22px">{bottle(50, 1.9)}<div><div style="{SERIF}; font-size: 28px; line-height: 36px; font-weight: 600; color: #FFFFFF">麦卡伦 12 年</div>'
          f'<div style="margin-top: 4px; font-size: 14px; color: {TXT2}">王先生 · 尾号 6621</div>'
          f'<div style="margin-top: 14px; display: inline-flex; align-items: center; height: 28px; padding: 0 12px; border-radius: 14px; background: rgba(255, 255, 255, 0.08); font-size: 13px; color: {TXT}">剩余约 1/2</div></div></div>\n'
        + '<div style="margin-top: 22px">' + kv("存入", val("11-12"), 46, True)
        + kv("到期", f'<span style="display: flex; align-items: center; gap: 7px; color: #FFFFFF">{dot(GREEN, 6)}12-12</span>', 46, True) + kv("经手", val("小周"), 46, True) + '</div>\n'
        + f'<div style="margin-top: 14px; border-top: {LINE}; padding-top: 18px">{lab("记录")}</div>'
        + rec("11-29 20:02", "取酒 · 剩余约 1/2", "阿杰") + rec("11-12 21:30", "存入 · 未开封", "小周", True)
        + '<div style="margin-top: auto; display: flex">' + silver_btn("取酒") + '</div>\n</aside>\n')
write("V2_PadWine.dc.html", "美化版：吧台平板存酒页", rail("存酒") + main + side)
print("pad ok")
