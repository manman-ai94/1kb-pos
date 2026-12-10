# -*- coding: utf-8 -*-
"""生成服务员端三张（桌台、点单、结账）和老板端两张（首页、记账）画板。
用法：python3 gen_staff_boss.py <画板文件夹>
"""
import io
import sys

OUT = sys.argv[1]

SERIF = "font-family: 'Noto Serif SC', 'Songti SC', 'STSong', serif"
SANS = ("font-family: -apple-system, BlinkMacSystemFont, 'PingFang SC', 'HarmonyOS Sans SC', "
        "'MiSans', 'Microsoft YaHei', sans-serif")
IMG = {
    "gt": "/_blob/55f0dd5f71ca2cc7208706e94de98d90",
    "negroni": "/_blob/14b2c544878aa4df24a58b404ee67857",
    "oldfashioned": "/_blob/cd34f9f8689d2212a3d2738508d8db19",
    "clover": "/_blob/8fb242cc58497b4648d9b5cb04f44664",
    "mojito": "/_blob/cf0db22c96ea65d19a36972acbc529e5",
    "espresso": "/_blob/1a53dbb1331a62e852935950a8285644",
    "highball": "/_blob/30c5045ea3f235a25d2634bdab9f99e6",
    "sour": "/_blob/27d7cc8cb701c251e71fb4cfcf17afcc",
}
POS = {"gt": "56% 36%", "negroni": "50% 42%", "oldfashioned": "50% 56%", "clover": "50% 56%",
       "mojito": "50% 40%", "espresso": "50% 52%", "highball": "44% 60%", "sour": "50% 68%"}
GRAY = "#6B6B6B"
LINE = "#EDEDED"
RED = "#B5402E"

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
</style>
</helmet>
<div style="width: 390px; height: 844px; box-sizing: border-box; position: relative; overflow: hidden; background: %s; color: #111111; %s; -webkit-font-smoothing: antialiased">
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


def write(name, title, body, bg="#121212"):
    io.open(OUT + "/" + name, "w", encoding="utf-8").write(HEAD % (title, bg, SANS) + body + TAIL)


def band(small, title, right="", sub=""):
    sub_html = ('<span style="margin-left: 12px; font-size: 13px; line-height: 18px; color: rgba(255, 255, 255, 0.62)">%s</span>' % sub) if sub else ""
    return """<div style="position: absolute; left: 20px; top: 56px; font-size: 15px; line-height: 20px; color: rgba(255, 255, 255, 0.62)">%s</div>
<div style="position: absolute; left: 20px; right: 20px; top: 98px; display: flex; align-items: center; justify-content: space-between">
<div style="display: flex; align-items: baseline"><span style="%s; font-size: 26px; line-height: 34px; font-weight: 600; letter-spacing: 0.08em; color: #FFFFFF">%s</span>%s</div>
%s
</div>
""" % (small, SERIF, title, sub_html, right)


def chip(text):
    return ('<div style="box-sizing: border-box; height: 26px; padding: 0 11px; border: 0.5px solid rgba(255, 255, 255, 0.5); '
            'border-radius: 13px; font-size: 12px; line-height: 25px; color: #FFFFFF; letter-spacing: 0.04em; white-space: nowrap">%s</div>' % text)


PANEL = '<div style="position: absolute; left: 0; right: 0; top: 152px; bottom: 0; background: #FFFFFF; border-radius: 20px 20px 0 0; overflow: hidden">\n'
GLASS = ("background: rgba(255, 255, 255, 0.86); -webkit-backdrop-filter: blur(20px) saturate(160%); "
         "backdrop-filter: blur(20px) saturate(160%); border: 0.5px solid rgba(0, 0, 0, 0.08); "
         "box-shadow: 0 12px 32px rgba(0, 0, 0, 0.12), 0 2px 6px rgba(0, 0, 0, 0.06)")
DARKGLASS = ("background: rgba(18, 18, 18, 0.88); -webkit-backdrop-filter: blur(20px) saturate(160%); "
             "backdrop-filter: blur(20px) saturate(160%); "
             "box-shadow: 0 12px 32px rgba(0, 0, 0, 0.22), 0 2px 6px rgba(0, 0, 0, 0.14)")


def nav(items, active):
    out = ('<nav style="position: absolute; left: 40px; right: 40px; bottom: 28px; height: 58px; box-sizing: border-box; '
           'border-radius: 29px; %s; padding: 0 7px; display: flex; align-items: center; justify-content: space-between">\n' % GLASS)
    for it in items:
        if it == active:
            out += ('<a href="#" class="tap" style="height: 44px; width: 74px; border-radius: 22px; background: #111111; display: flex; '
                    'align-items: center; justify-content: center; font-size: 15px; font-weight: 600; color: #FFFFFF">%s</a>\n' % it)
        else:
            out += ('<a href="#" class="tap" style="height: 44px; width: 74px; display: flex; align-items: center; justify-content: center; '
                    'font-size: 15px; color: %s">%s</a>\n' % (GRAY, it))
    return out + "</nav>\n"


def tabs(items, active, pad="0"):
    out = '<div style="height: 50px; display: flex; align-items: center; gap: 26px; padding: %s; border-bottom: 1px solid %s">\n' % (pad, LINE)
    for it in items:
        if it == active:
            out += ('<a href="#" class="tap" style="position: relative; height: 50px; display: flex; align-items: center; font-size: 15px; '
                    'font-weight: 600; color: #111111">%s<span aria-hidden="true" style="position: absolute; left: 0; right: 0; bottom: -1px; '
                    'height: 2px; background: #111111"></span></a>\n' % it)
        else:
            out += ('<a href="#" class="tap" style="height: 50px; display: flex; align-items: center; font-size: 15px; color: %s">%s</a>\n' % (GRAY, it))
    return out + "</div>\n"


def money(n, size, small, weight=600, color="#111111"):
    return ('<span style="%s; font-weight: %d; color: %s"><span style="font-size: %dpx; margin-right: 2px">¥</span>'
            '<span style="font-size: %dpx">%s</span></span>' % (SERIF, weight, color, small, size, n))


CHEV = ('<svg aria-hidden="true" width="7" height="12" viewBox="0 0 7 12" fill="none" stroke="%s" stroke-width="1.4" '
        'stroke-linecap="round" stroke-linejoin="round" style="margin-left: 10px; flex: none"><path d="M1 1l5 5-5 5"></path></svg>')


def thumb(key, size, alt=""):
    return ('<img src="%s" alt="%s" style="width: %dpx; height: %dpx; flex: none; object-fit: cover; object-position: %s; '
            'border-radius: 6px; background: #111111; display: block">' % (IMG[key], alt, size, size, POS[key]))


# ---------- 服务员端：桌台 ----------
def tile(no, amount=None, since=None, tag=None):
    if amount is None:
        return ('<a href="#" class="tap" style="position: relative; height: 100px; box-sizing: border-box; border-radius: 12px; background: #F5F5F5; '
                'padding: 12px; display: flex; flex-direction: column"><span style="%s; font-size: 20px; line-height: 24px; font-weight: 600; '
                'color: #111111">%s</span><span style="margin-top: auto; font-size: 12px; line-height: 16px; color: %s">空</span></a>\n' % (SERIF, no, GRAY))
    tag_html = ""
    if tag:
        tag_html = ('<span style="position: absolute; right: 8px; top: 10px; height: 18px; padding: 0 7px; border-radius: 9px; background: %s; '
                    'color: #FFFFFF; font-size: 10px; line-height: 18px; font-weight: 600">%s</span>' % (RED, tag))
    return ('<a href="#" class="tap" style="position: relative; height: 100px; box-sizing: border-box; border-radius: 12px; background: #121212; '
            'padding: 12px; display: flex; flex-direction: column; color: #FFFFFF"><span style="%s; font-size: 20px; line-height: 24px; '
            'font-weight: 600">%s</span><span style="margin-top: 2px; font-size: 11px; line-height: 14px; color: rgba(255, 255, 255, 0.62)">%s</span>'
            '<span style="margin-top: auto; line-height: 20px">%s</span>%s</a>\n'
            % (SERIF, no, since, money(amount, 16, 11, 600, "#FFFFFF"), tag_html))


def stat(label, value_html):
    return ('<div style="flex: 1"><div style="font-size: 12px; line-height: 16px; letter-spacing: 0.08em; color: %s">%s</div>'
            '<div style="margin-top: 4px; line-height: 28px">%s</div></div>\n' % (GRAY, label, value_html))


def num(n, size=22):
    return '<span style="%s; font-size: %dpx; font-weight: 600">%s</span>' % (SERIF, size, n)


tables = (tile("A1") + tile("A2") + tile("A3", "386", "1 小时 12 分", "新单") + tile("A4") + tile("A5", "520", "48 分钟")
          + tile("A6") + tile("B1") + tile("B2", "240", "25 分钟") + tile("B3") + tile("B4") + tile("C1") + tile("C2"))
body = ('<div style="position: absolute; left: 0; top: 0; width: 390px; height: 844px">\n'
        + band("拾光小酒馆", "桌台", chip("小周 · 当班中"))
        + PANEL
        + '<div style="padding: 0 16px">\n'
        + '<div style="height: 78px; display: flex; align-items: center; padding: 0 6px">\n'
        + stat("在座", num("3")) + stat("空桌", num("9")) + stat("还没结", money("1,146", 22, 13))
        + '</div>\n'
        + tabs(["全部", "大厅", "吧台", "露台"], "全部", "0 6px")
        + '<div style="margin-top: 14px; display: grid; grid-template-columns: repeat(3, 1fr); gap: 10px">\n' + tables + '</div>\n'
        + '</div>\n</div>\n'
        + nav(["桌台", "存酒", "交班", "我的"], "桌台")
        + '</div>')
write("R3_StaffTables.dc.html", "第三轮：服务员端桌台", body)


# ---------- 服务员端：点单 ----------
MINUS = ('<button type="button" aria-label="减一杯" class="tap" style="width: 30px; height: 30px; box-sizing: border-box; border: 1px solid #DCDCDC; '
         'border-radius: 15px; background: #FFFFFF; padding: 0; display: flex; align-items: center; justify-content: center; cursor: pointer">'
         '<svg aria-hidden="true" width="12" height="12" viewBox="0 0 12 12" stroke="#111111" stroke-width="1.5" stroke-linecap="round"><path d="M2 6h8"></path></svg></button>')
PLUS = ('<button type="button" aria-label="加一杯" class="tap" style="width: 30px; height: 30px; border: 0; border-radius: 15px; background: #111111; '
        'padding: 0; display: flex; align-items: center; justify-content: center; cursor: pointer">'
        '<svg aria-hidden="true" width="12" height="12" viewBox="0 0 12 12" stroke="#FFFFFF" stroke-width="1.6" stroke-linecap="round"><path d="M2 6h8M6 2v8"></path></svg></button>')


def orow(key, name, price, qty=0):
    ctl = PLUS
    if qty:
        ctl = MINUS + '<span style="width: 28px; text-align: center; %s; font-size: 16px; font-weight: 600">%d</span>' % (SERIF, qty) + PLUS
    return ('<div style="height: 68px; display: flex; align-items: center; gap: 12px">%s<div style="flex: 1; min-width: 0">'
            '<div style="%s; font-size: 16px; line-height: 22px; font-weight: 600; white-space: nowrap">%s</div>'
            '<div style="margin-top: 2px; line-height: 18px">%s</div></div><div style="display: flex; align-items: center">%s</div></div>\n'
            % (thumb(key, 48, name), SERIF, name, money(price, 14, 11, 500, "#4A4A4A"), ctl))


def sec(cn, en):
    return ('<div style="height: 46px; display: flex; align-items: center; gap: 10px"><span style="%s; font-size: 16px; line-height: 22px; '
            'font-weight: 600; letter-spacing: 0.06em">%s</span><span style="font-size: 10px; line-height: 14px; letter-spacing: 0.22em; color: %s">%s</span></div>\n'
            % (SERIF, cn, GRAY, en))


def cat(name, active=False):
    if active:
        return ('<a href="#" class="tap" style="position: relative; height: 54px; padding-left: 20px; display: flex; align-items: center; font-size: 14px; '
                'font-weight: 600; color: #111111">%s<span aria-hidden="true" style="position: absolute; right: -1px; top: 18px; width: 2px; height: 18px; '
                'border-radius: 1px; background: #111111"></span></a>\n' % name)
    return '<a href="#" class="tap" style="height: 54px; padding-left: 20px; display: flex; align-items: center; font-size: 14px; color: %s">%s</a>\n' % (GRAY, name)


back = ('<a href="#" class="tap" style="display: flex; align-items: center; gap: 6px; color: rgba(255, 255, 255, 0.62)">'
        '<svg aria-hidden="true" width="7" height="12" viewBox="0 0 7 12" fill="none" stroke="rgba(255,255,255,0.62)" stroke-width="1.5" '
        'stroke-linecap="round" stroke-linejoin="round"><path d="M6 1L1 6l5 5"></path></svg>桌台</a>')
rows = (sec("招牌", "SIGNATURE") + orow("gt", "金汤力", "68", 1) + orow("negroni", "尼格罗尼", "78") + orow("oldfashioned", "古典", "78", 2)
        + orow("clover", "三叶草俱乐部", "72")
        + sec("经典", "CLASSICS") + orow("mojito", "莫吉托", "62") + orow("highball", "威士忌嗨棒", "58") + orow("sour", "威士忌酸", "68")
        + orow("espresso", "浓缩马天尼", "72"))
cats = cat("招牌", True) + cat("经典") + cat("威士忌") + cat("精酿") + cat("葡萄酒") + cat("无酒精") + cat("小食")
body = ('<div style="position: absolute; left: 0; top: 0; width: 390px; height: 844px">\n'
        + band(back, "A3", chip("已点 ¥386"), "2 人 · 1 小时 12 分")
        + PANEL
        + '<nav style="position: absolute; left: 0; top: 0; bottom: 0; width: 84px; box-sizing: border-box; border-right: 1px solid #F0F0F0; '
          'padding-top: 4px; display: flex; flex-direction: column">\n' + cats + '</nav>\n'
        + '<main style="position: absolute; left: 84px; right: 0; top: 0; bottom: 0; box-sizing: border-box; padding: 0 16px; overflow: hidden">\n'
        + rows + '</main>\n</div>\n'
        + '<div style="position: absolute; left: 16px; right: 16px; bottom: 28px; height: 58px; box-sizing: border-box; border-radius: 29px; %s; '
          'padding: 0 8px 0 24px; display: flex; align-items: center; color: #FFFFFF">' % DARKGLASS
        + '<span style="line-height: 30px">%s</span>' % money("224", 23, 13, 600, "#FFFFFF")
        + '<span style="margin-left: 12px; font-size: 13px; line-height: 18px; color: rgba(255, 255, 255, 0.62)">本次 3 杯</span>'
        + '<button type="button" class="tap" style="margin-left: auto; width: 104px; height: 42px; border: 0; border-radius: 21px; background: #FFFFFF; '
          'color: #111111; font-family: inherit; font-size: 15px; font-weight: 600; letter-spacing: 0.08em; padding: 0; cursor: pointer">下单</button></div>\n'
        + '</div>')
write("R3_StaffOrder.dc.html", "第三轮：服务员端点单", body)


# ---------- 服务员端：结账 ----------
def line(name, qty, amount):
    return ('<div style="height: 38px; display: flex; align-items: center; font-size: 14px; color: #4A4A4A"><span>%s</span>'
            '<span style="margin-left: 8px; color: %s">× %s</span><span style="margin-left: auto">%s</span></div>\n'
            % (name, GRAY, qty, money(amount, 15, 11, 500, "#111111")))


def method(name, sub=""):
    sub_html = ('<span style="margin-left: 10px; font-size: 13px; color: %s">%s</span>' % (GRAY, sub)) if sub else ""
    return ('<a href="#" class="tap" style="height: 56px; display: flex; align-items: center; border-bottom: 1px solid %s; font-size: 16px; color: #111111">'
            '<span>%s</span>%s<span style="margin-left: auto; display: flex">%s</span></a>\n' % (LINE, name, sub_html, CHEV % "#9A9A9A"))


body = ('<div aria-hidden="true" style="position: absolute; left: 14px; right: 14px; top: 22px; height: 120px; border-radius: 18px 18px 0 0; background: #1A1A1A">'
        '<div style="position: absolute; left: 20px; top: 20px; %s; font-size: 20px; line-height: 28px; font-weight: 600; letter-spacing: 0.08em; '
        'color: rgba(255, 255, 255, 0.36)">桌台</div></div>\n' % SERIF
        + '<section style="position: absolute; left: 0; right: 0; top: 66px; bottom: 0; background: #FFFFFF; border-radius: 22px 22px 0 0; overflow: hidden">\n'
        + '<div aria-hidden="true" style="position: absolute; left: 50%; top: 8px; width: 36px; height: 5px; margin-left: -18px; border-radius: 3px; background: #DCDCDC"></div>\n'
        + '<div style="padding: 0 22px">\n'
        + '<div style="margin-top: 26px; display: flex; align-items: center; justify-content: space-between">'
          '<button type="button" aria-label="关闭" class="tap" style="width: 34px; height: 34px; border: 0; border-radius: 17px; background: #F2F2F2; padding: 0; '
          'display: flex; align-items: center; justify-content: center; cursor: pointer"><svg aria-hidden="true" width="12" height="12" viewBox="0 0 12 12" '
          'fill="none" stroke="#111111" stroke-width="1.6" stroke-linecap="round"><path d="M1.5 1.5l9 9M10.5 1.5l-9 9"></path></svg></button>'
          '<a href="#" class="tap" style="font-size: 14px; line-height: 20px; color: #111111; text-decoration: underline; text-underline-offset: 4px">打折 · 抹零</a></div>\n'
        + '<div style="margin-top: 26px; font-size: 13px; line-height: 18px; letter-spacing: 0.1em; color: %s">A3 桌 · 应收</div>\n' % GRAY
        + '<div style="margin-top: 4px; display: flex; align-items: flex-start; %s; font-weight: 600"><span style="font-size: 26px; line-height: 36px; '
          'margin: 14px 6px 0 0">¥</span><span style="font-size: 76px; line-height: 84px; letter-spacing: -0.01em">386</span></div>\n' % SERIF
        + '<div style="margin-top: 14px; border-top: 1px solid %s; border-bottom: 1px solid %s; padding: 6px 0">\n' % (LINE, LINE)
        + line("金汤力", "2", "136") + line("古典", "2", "156") + line("三叶草俱乐部", "1", "72") + line("盐烤坚果", "1", "22")
        + '</div>\n'
        + '<button type="button" class="tap" style="margin-top: 22px; width: 100%; height: 56px; border: 0; border-radius: 28px; background: #111111; color: #FFFFFF; '
          'font-family: inherit; font-size: 17px; font-weight: 600; letter-spacing: 0.06em; padding: 0; cursor: pointer">出收款码'
          '<span style="margin-left: 10px; font-size: 13px; font-weight: 400; letter-spacing: 0.02em; color: rgba(255, 255, 255, 0.62)">微信 · 支付宝</span></button>\n'
        + '<div style="margin-top: 10px">\n' + method("现金") + method("团购券") + method("登记存酒", "没喝完的酒") + '</div>\n'
        + '</div>\n</section>')
write("R3_StaffPay.dc.html", "第三轮：服务员端结账", body, "#000000")


# ---------- 老板端：首页 ----------
def cell(value_html, label, right=False):
    pad = "padding-left: 20px" if right else ""
    return ('<div style="flex: 1; height: 76px; box-sizing: border-box; padding-top: 14px; %s"><div style="line-height: 28px">%s</div>'
            '<div style="margin-top: 2px; font-size: 12px; line-height: 16px; letter-spacing: 0.06em; color: %s">%s</div></div>\n' % (pad, value_html, GRAY, label))


def best(rank, key, name, cups, amount):
    return ('<div style="height: 50px; display: flex; align-items: center"><span style="width: 20px; %s; font-size: 15px; font-weight: 600; color: %s">%d</span>'
            '%s<span style="margin-left: 12px; %s; font-size: 15px; font-weight: 600">%s</span>'
            '<span style="margin-left: auto; font-size: 13px; color: %s">%s 杯</span><span style="width: 76px; text-align: right">%s</span></div>\n'
            % (SERIF, GRAY, rank, thumb(key, 36, name), SERIF, name, GRAY, cups, money(amount, 15, 11, 500)))


def head(label, more=""):
    more_html = ('<a href="#" class="tap" style="margin-left: auto; font-size: 12px; color: %s">%s</a>' % (GRAY, more)) if more else ""
    return ('<div style="height: 44px; display: flex; align-items: flex-end; padding-bottom: 8px; box-sizing: border-box">'
            '<span style="font-size: 12px; line-height: 16px; letter-spacing: 0.12em; color: %s">%s</span>%s</div>\n' % (GRAY, label, more_html))


open_dot = ('<div style="box-sizing: border-box; height: 26px; padding: 0 11px 0 9px; border: 0.5px solid rgba(255, 255, 255, 0.5); border-radius: 13px; '
            'font-size: 12px; line-height: 25px; color: #FFFFFF; letter-spacing: 0.04em; display: flex; align-items: center; gap: 6px">'
            '<span aria-hidden="true" style="width: 6px; height: 6px; border-radius: 3px; background: #FFFFFF"></span>营业中</div>')
body = ('<div style="position: absolute; left: 0; top: 0; width: 390px; height: 844px">\n'
        + band("11月29日 周日", "拾光小酒馆", open_dot)
        + PANEL + '<div style="padding: 0 22px">\n'
        + tabs(["今天", "本周", "本月"], "今天")
        + '<div style="margin-top: 16px; font-size: 12px; line-height: 16px; letter-spacing: 0.12em; color: %s">实收</div>\n' % GRAY
        + '<div style="margin-top: 2px; display: flex; align-items: flex-start; %s; font-weight: 600"><span style="font-size: 24px; line-height: 32px; '
          'margin: 12px 5px 0 0">¥</span><span style="font-size: 64px; line-height: 72px; letter-spacing: -0.01em">6,280</span></div>\n' % SERIF
        + '<div style="margin-top: 4px; %s; font-size: 15px; line-height: 24px; color: #4A4A4A">比上周日多收一成，金汤力卖得最好。</div>\n' % SERIF
        + '<div style="margin-top: 16px; border-top: 1px solid #111111">\n'
        + '<div style="display: flex; border-bottom: 1px solid %s">\n' % LINE
        + cell(money("2,150", 22, 13), "花了") + cell(money("4,130", 22, 13, 700), "还剩", True) + '</div>\n'
        + '<div style="display: flex; border-bottom: 1px solid %s">\n' % LINE
        + cell(num("42") + '<span style="margin-left: 4px; font-size: 13px; color: %s">单</span>' % GRAY, "一共开了") + cell(money("150", 22, 13), "平均每单", True) + '</div>\n'
        + '</div>\n'
        + '<a href="#" class="tap" style="height: 56px; display: flex; align-items: center; border-bottom: 1px solid %s"><span style="font-size: 15px">还没结</span>'
          '<span style="margin-left: 10px; font-size: 13px; color: %s">3 桌</span><span style="margin-left: auto">%s</span>%s</a>\n'
          % (LINE, GRAY, money("1,146", 18, 12, 500), CHEV % "#111111")
        + head("卖得最好", "全部")
        + best(1, "gt", "金汤力", "23", "1,564") + best(2, "oldfashioned", "古典", "15", "1,170") + best(3, "negroni", "尼格罗尼", "12", "936")
        + '</div>\n</div>\n'
        + nav(["今天", "记账", "业绩", "我的"], "今天")
        + '</div>')
write("R3_Boss.dc.html", "第三轮：老板首页", body)


# ---------- 老板端：记账 ----------
def cost(name, sub, amount, pct):
    return ('<div style="height: 62px; box-sizing: border-box; padding-top: 11px; border-bottom: 1px solid %s"><div style="display: flex; align-items: baseline">'
            '<span style="font-size: 15px; line-height: 22px">%s</span><span style="margin-left: 10px; font-size: 12px; color: %s">%s</span>'
            '<span style="margin-left: auto">%s</span></div><div aria-hidden="true" style="margin-top: 9px; height: 3px; border-radius: 2px; background: #F0F0F0">'
            '<div style="width: %d%%; height: 3px; border-radius: 2px; background: #111111"></div></div></div>\n'
            % (LINE, name, GRAY, sub, money(amount, 17, 12, 500), pct))


add_btn = ('<button type="button" class="tap" style="height: 34px; padding: 0 16px; border: 0; border-radius: 17px; background: #FFFFFF; color: #111111; '
           'font-family: inherit; font-size: 14px; font-weight: 600; letter-spacing: 0.04em; cursor: pointer">记一笔</button>')
body = ('<div style="position: absolute; left: 0; top: 0; width: 390px; height: 844px">\n'
        + band("2026 年 11 月", "记账", add_btn)
        + PANEL + '<div style="padding: 0 22px">\n'
        + '<div style="margin-top: 22px; font-size: 12px; line-height: 16px; letter-spacing: 0.12em; color: %s">这个月还剩</div>\n' % GRAY
        + '<div style="margin-top: 2px; display: flex; align-items: flex-start; %s; font-weight: 600"><span style="font-size: 22px; line-height: 30px; '
          'margin: 10px 5px 0 0">¥</span><span style="font-size: 56px; line-height: 64px; letter-spacing: -0.01em">38,600</span></div>\n' % SERIF
        + '<div style="margin-top: 14px; display: flex; border-top: 1px solid #111111; border-bottom: 1px solid %s">\n' % LINE
        + cell(money("126,400", 20, 12), "收进来") + cell(money("87,800", 20, 12), "花出去", True) + '</div>\n'
        + head("花在哪了")
        + cost("工资", "每月固定", "36,000", 41) + cost("房租", "每月固定", "30,000", 34) + cost("进货", "12 笔", "15,200", 17)
        + cost("水电", "每月固定", "3,800", 4) + cost("零散", "9 笔", "1,600", 2) + cost("手续费", "自动记", "1,200", 1)
        + '</div>\n</div>\n'
        + nav(["今天", "记账", "业绩", "我的"], "记账")
        + '</div>')
write("R3_BossLedger.dc.html", "第三轮：老板端记账", body)
print("ok")
