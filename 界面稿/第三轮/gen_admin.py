# -*- coding: utf-8 -*-
"""店铺后台（电脑上用，1440x900，美化版的黑银加点缀色）：酒单、导入酒单的核对页、桌台。
用法：python3 gen_admin.py <画板文件夹>
"""
import io
import random
import sys

OUT = sys.argv[1]
SERIF = "font-family: 'Noto Serif SC', 'Songti SC', 'STSong', serif"
SANS = ("font-family: -apple-system, BlinkMacSystemFont, 'PingFang SC', 'HarmonyOS Sans SC', "
        "'MiSans', 'Microsoft YaHei', sans-serif")
IMG = {
    "gt": ("/_blob/55f0dd5f71ca2cc7208706e94de98d90", "56% 36%"), "negroni": ("/_blob/14b2c544878aa4df24a58b404ee67857", "50% 42%"),
    "oldfashioned": ("/_blob/cd34f9f8689d2212a3d2738508d8db19", "50% 56%"), "clover": ("/_blob/8fb242cc58497b4648d9b5cb04f44664", "50% 56%"),
    "mojito": ("/_blob/cf0db22c96ea65d19a36972acbc529e5", "50% 40%"), "espresso": ("/_blob/1a53dbb1331a62e852935950a8285644", "50% 52%"),
    "highball": ("/_blob/30c5045ea3f235a25d2634bdab9f99e6", "44% 60%"), "sour": ("/_blob/27d7cc8cb701c251e71fb4cfcf17afcc", "50% 68%"),
}
BG, TXT, TXT2, MUTE = "#09090A", "#F3F3F5", "#B9B9C0", "#85858C"
HAIR = "rgba(255, 255, 255, 0.08)"
LINE = "0.5px solid rgba(255, 255, 255, 0.08)"
AMBER, GREEN, RED, BLUE, VIOLET = "#F2B544", "#3DD68C", "#FF6B57", "#5B9DFF", "#A98BFF"
RGB = {AMBER: "242, 181, 68", GREEN: "61, 214, 140", RED: "255, 107, 87"}
CARD = "background: linear-gradient(180deg, #1E1E21 0%, #151517 100%); border: 0.5px solid rgba(255, 255, 255, 0.09)"
SILVER_BTN = "background: linear-gradient(180deg, #FCFCFD 0%, #C4C6CD 100%); color: #0B0B0C"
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
</style>
</helmet>
<div style="width: 1440px; height: 900px; box-sizing: border-box; position: relative; overflow: hidden; background: __BG__; color: __TXT__; __SANS__; -webkit-font-smoothing: antialiased">
"""
TAIL = """
</div>
</x-dc>
<script type="text/x-dc" data-dc-script data-props='{"$preview":{"width":1440,"height":900}}'>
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


def dot(color, size=7):
    return f'<span aria-hidden="true" style="display: inline-block; flex: none; width: {size}px; height: {size}px; border-radius: {size}px; background: {color}"></span>'


def money(n, size=16, small=11, color=TXT, weight=500):
    return f'<span style="{SERIF}; font-weight: {weight}; color: {color}"><span style="font-size: {small}px; margin-right: 2px">¥</span><span style="font-size: {size}px">{n}</span></span>'


def thumb(key, size=44):
    src, pos = IMG[key]
    return f'<img src="{src}" alt="" style="width: {size}px; height: {size}px; flex: none; object-fit: cover; object-position: {pos}; border-radius: 10px; background: #111111; display: block">'


def blank(ch, size=44):
    return (f'<span aria-hidden="true" style="width: {size}px; height: {size}px; flex: none; box-sizing: border-box; border-radius: 10px; background: rgba(255, 255, 255, 0.05); '
            f'border: 1px dashed rgba(255, 255, 255, 0.28); display: flex; align-items: center; justify-content: center; {SERIF}; font-size: 15px; color: {MUTE}">{ch}</span>')


def silver(text, w=0):
    width = f"width: {w}px; " if w else "padding: 0 22px; "
    return (f'<button type="button" class="tap" style="{width}height: 42px; border: 0; border-radius: 21px; {SILVER_BTN}; font-family: inherit; font-size: 14px; font-weight: 600; '
            f'letter-spacing: 0.04em; cursor: pointer; box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.9), 0 2px 8px rgba(0, 0, 0, 0.35)">{text}</button>')


def ghost(text, h=42):
    return (f'<button type="button" class="tap" style="height: {h}px; box-sizing: border-box; padding: 0 {18 if h > 34 else 14}px; border: 1px solid rgba(255, 255, 255, 0.24); border-radius: {h // 2}px; '
            f'background: rgba(255, 255, 255, 0.05); color: {TXT}; font-family: inherit; font-size: {14 if h > 34 else 13}px; cursor: pointer; white-space: nowrap">{text}</button>')


def chip(text, on=False):
    if on:
        return f'<a href="#" class="tap" style="height: 34px; padding: 0 16px; border-radius: 17px; {SILVER_BTN}; display: flex; align-items: center; font-size: 14px; font-weight: 600">{text}</a>'
    return (f'<a href="#" class="tap" style="height: 34px; box-sizing: border-box; padding: 0 15px; border-radius: 17px; border: 0.5px solid rgba(255, 255, 255, 0.16); background: rgba(255, 255, 255, 0.04); '
            f'display: flex; align-items: center; font-size: 14px; color: {TXT2}">{text}</a>')


def lab(text):
    return f'<span style="font-size: 12px; line-height: 16px; letter-spacing: 0.12em; color: {MUTE}">{text}</span>'


def state(color, text):
    return f'<span style="display: flex; align-items: center; gap: 7px; font-size: 13px; color: {color if color == RED or color == AMBER else TXT2}">{dot(color)}{text}</span>'


NAV = [("酒单", "M5 6h14M5 12h14M5 18h9"), ("桌台", "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z"),
       ("员工", "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4.5 20a7.5 7.5 0 0 1 15 0"), ("优惠", "M6 18L18 6M8 7.5a1.5 1.5 0 1 0 .01 0M16 15.5a1.5 1.5 0 1 0 .01 0"),
       ("提成规则", "M5 20v-8M12 20V5M19 20v-6"), ("功能开通", "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM16.5 13v7M13 16.5h7"),
       ("门店设置", "M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM4 12h2M18 12h2M12 4v2M12 18v2"), ("操作日志", "M12 7v5l3 2M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18z")]


def sidebar(active):
    out = (f'<nav style="position: absolute; left: 16px; top: 16px; bottom: 16px; width: 212px; box-sizing: border-box; border-radius: 24px; {GLASS}; padding: 22px 14px; display: flex; flex-direction: column; gap: 4px">\n'
           f'<div style="display: flex; align-items: center; gap: 12px; padding: 0 8px 18px"><span aria-hidden="true" style="width: 40px; height: 40px; border-radius: 12px; {SILVER_BTN}; display: flex; align-items: center; '
           f'justify-content: center; {SERIF}; font-size: 18px; font-weight: 700">二</span><div><div style="{SERIF}; font-size: 17px; font-weight: 600; letter-spacing: 0.06em; color: #FFFFFF">二楼酒馆</div>'
           f'<div style="margin-top: 2px; font-size: 12px; color: {MUTE}">店铺后台</div></div></div>\n')
    for name, path in NAV:
        on = name == active
        color = "#FFFFFF" if on else TXT2
        bg = "background: rgba(255, 255, 255, 0.12); " if on else ""
        out += (f'<a href="#" class="tap" style="height: 44px; border-radius: 14px; {bg}display: flex; align-items: center; gap: 12px; padding: 0 12px; font-size: 15px; font-weight: {600 if on else 400}; color: {color}">'
                f'<svg aria-hidden="true" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="{color if on else MUTE}" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="{path}"></path></svg>{name}</a>\n')
    out += (f'<div style="margin-top: auto; display: flex; align-items: center; gap: 10px; padding: 12px 8px 0; border-top: {LINE}"><span aria-hidden="true" style="width: 36px; height: 36px; border-radius: 18px; background: rgba(255, 255, 255, 0.08); '
            f'display: flex; align-items: center; justify-content: center; {SERIF}; font-size: 15px; font-weight: 600">陈</span><div><div style="font-size: 14px; font-weight: 600">陈老板</div><div style="font-size: 12px; color: {MUTE}">店主</div></div></div>\n')
    return out + "</nav>\n"


def header(title, sub, right):
    return (f'<div style="height: 72px; display: flex; align-items: center; gap: 16px"><span style="{SERIF}; font-size: 32px; line-height: 40px; font-weight: 600; letter-spacing: 0.08em; color: #FFFFFF">{title}</span>'
            f'<span style="font-size: 14px; color: {MUTE}">{sub}</span><span style="margin-left: auto; display: flex; gap: 10px">{right}</span></div>\n')


MAIN = '<main style="position: absolute; left: 252px; right: 24px; top: 16px; bottom: 16px">\n'
SEARCH = (f'<div style="margin-left: auto; width: 240px; height: 36px; box-sizing: border-box; border-radius: 18px; background: rgba(255, 255, 255, 0.06); border: 0.5px solid {HAIR}; display: flex; align-items: center; padding: 0 14px; '
          f'gap: 8px; font-size: 13px; color: {MUTE}"><svg aria-hidden="true" width="14" height="14" viewBox="0 0 16 16" fill="none" stroke="{MUTE}" stroke-width="1.5" stroke-linecap="round"><circle cx="7" cy="7" r="5"></circle>'
          '<path d="M11 11l3.5 3.5"></path></svg>搜索商品</div>')

# ---------- 酒单 ----------
COLS = "grid-template-columns: 2.4fr 1fr 1.6fr 0.9fr 0.9fr 1fr 0.8fr"


def th(cols, names):
    cells = "".join(f'<span>{n}</span>' for n in names)
    return f'<div style="display: grid; {cols}; align-items: center; height: 44px; padding: 0 22px; font-size: 12px; letter-spacing: 0.08em; color: {MUTE}; border-bottom: {LINE}">{cells}</div>\n'


def prow(key, name, en, cat, spec, price, sold, on=True, new=False, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    tag = f'<span style="margin-left: 8px; height: 16px; padding: 0 5px; border-radius: 8px; background: rgba({RGB[RED]}, 0.16); font-size: 10px; line-height: 16px; font-weight: 600; color: {RED}">新</span>' if new else ""
    st = state(GREEN, "在售") if on else state(RED, "沽清")
    return (f'<div style="{border}display: grid; {COLS}; align-items: center; height: 68px; padding: 0 22px; font-size: 14px; color: {TXT2}">'
            f'<span style="display: flex; align-items: center; gap: 14px">{thumb(key)}<span><span style="display: flex; align-items: center"><span style="{SERIF}; font-size: 16px; font-weight: 600; color: #FFFFFF">{name}</span>{tag}</span>'
            f'<span style="display: block; margin-top: 2px; font-size: 11px; letter-spacing: 0.1em; color: {MUTE}">{en}</span></span></span>'
            f'<span>{cat}</span><span>{spec}</span><span>{money(price)}</span><span>{sold}</span>{st}<a href="#" class="tap" style="color: {TXT}; text-decoration: underline; text-underline-offset: 4px">编辑</a></div>\n')


def pg(text, on=False):
    bg = "background: rgba(255, 255, 255, 0.14); color: #FFFFFF; font-weight: 600" if on else f"color: {TXT2}"
    return f'<a href="#" class="tap" style="width: 32px; height: 32px; border-radius: 16px; {bg}; display: flex; align-items: center; justify-content: center; font-size: 13px">{text}</a>'


PAGER = (f'<div style="height: 56px; display: flex; align-items: center; padding: 0 22px; font-size: 13px; color: {MUTE}"><span>第 1 / 6 页</span>'
         f'<span style="margin-left: auto; display: flex; align-items: center; gap: 6px">{pg("‹")}{pg("1", True)}{pg("2")}{pg("3")}<span style="padding: 0 4px">…</span>{pg("6")}{pg("›")}</span></div>\n')


table = (f'<div style="margin-top: 16px; border-radius: 22px; {CARD}; overflow: hidden">\n' + th(COLS, ["商品", "分类", "规格", "价格", "今日销量", "状态", "操作"])
         + prow("gt", "金汤力", "GIN &amp; TONIC", "招牌", "冰量 · 基酒", "68", "23") + prow("negroni", "尼格罗尼", "NEGRONI", "招牌", "冰量", "78", "12")
         + prow("oldfashioned", "古典", "OLD FASHIONED", "招牌", "冰量 · 基酒", "78", "15") + prow("clover", "三叶草俱乐部", "CLOVER CLUB", "招牌", "无", "72", "6", new=True)
         + prow("mojito", "莫吉托", "MOJITO", "经典", "冰量", "62", "9") + prow("highball", "威士忌嗨棒", "HIGHBALL", "经典", "基酒", "58", "7")
         + prow("sour", "威士忌酸", "WHISKEY SOUR", "经典", "冰量", "68", "4", on=False) + prow("espresso", "浓缩马天尼", "ESPRESSO MARTINI", "经典", "无", "72", "5")
         + PAGER + '</div>\n')
body = (sidebar("酒单") + MAIN + header("酒单", "48 款 · 在售 45 · 沽清 3", ghost("新增商品") + silver("导入酒单"))
        + '<div style="display: flex; align-items: center; gap: 10px">' + chip("全部", True) + chip("招牌") + chip("经典") + chip("威士忌") + chip("精酿") + chip("葡萄酒") + chip("无酒精") + chip("小食") + SEARCH + '</div>\n'
        + table + '</main>\n')
write("V2_AdminMenu.dc.html", "美化版：店铺后台酒单", body)

# ---------- 导入酒单：核对 ----------
ICOLS = "grid-template-columns: 0.7fr 2fr 1.1fr 1fr 1.6fr"


def step(n, text, st):
    if st == "done":
        b = f'<span style="width: 22px; height: 22px; border-radius: 11px; background: {GREEN}; display: flex; align-items: center; justify-content: center"><svg aria-hidden="true" width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="#0B0B0C" stroke-width="4" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12.5l4.5 4.5L19 7.5"></path></svg></span>'
        c = TXT2
    elif st == "now":
        b = f'<span style="width: 22px; height: 22px; border-radius: 11px; {SILVER_BTN}; display: flex; align-items: center; justify-content: center; font-size: 12px; font-weight: 700">{n}</span>'
        c = "#FFFFFF"
    else:
        b = f'<span style="width: 22px; height: 22px; box-sizing: border-box; border-radius: 11px; border: 1px solid rgba(255, 255, 255, 0.24); display: flex; align-items: center; justify-content: center; font-size: 12px; color: {MUTE}">{n}</span>'
        c = MUTE
    return f'<span style="display: flex; align-items: center; gap: 8px; font-size: 14px; font-weight: {600 if st == "now" else 400}; color: {c}">{b}{text}</span>'


def field(text, w, warn=False):
    border = f"1px solid rgba({RGB[AMBER]}, 0.7)" if warn else "0.5px solid rgba(255, 255, 255, 0.14)"
    return (f'<span style="display: inline-flex; align-items: center; width: {w}px; height: 34px; box-sizing: border-box; padding: 0 12px; border-radius: 10px; background: rgba(255, 255, 255, 0.05); border: {border}; '
            f'font-size: 14px; color: {TXT if text else MUTE}">{text if text else "请填写"}</span>')


def irow(pic, name, cat, price, st, warn="", last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    bg = f"background: rgba({RGB[AMBER]}, 0.06); " if warn else ""
    status = state(AMBER, warn) if warn else state(GREEN, st)
    price_html = field("¥ " + price if price else "", 92, not price)
    return (f'<div style="{border}{bg}display: grid; {ICOLS}; align-items: center; height: 60px; padding: 0 22px">{pic}<span style="{SERIF}; font-size: 16px; font-weight: 600; color: #FFFFFF">{name}</span>'
            f'<span>{field(cat, 100, cat == "")}</span><span>{price_html}</span>{status}</div>\n')


steps = f'<span style="display: flex; align-items: center; gap: 14px">{step(1, "上传", "done")}<span style="width: 28px; height: 1px; background: rgba(255, 255, 255, 0.2)"></span>{step(2, "核对", "now")}<span style="width: 28px; height: 1px; background: rgba(255, 255, 255, 0.2)"></span>{step(3, "完成", "todo")}</span>'
src_card = (f'<aside style="position: absolute; left: 0; top: 88px; width: 300px; box-sizing: border-box; border-radius: 22px; {CARD}; padding: 20px">'
            + lab("来源") + f'<div style="margin-top: 12px; display: flex; align-items: center; gap: 12px"><span aria-hidden="true" style="width: 44px; height: 52px; border-radius: 8px; background: rgba({RGB[GREEN]}, 0.14); border: 0.5px solid rgba({RGB[GREEN]}, 0.45); '
            f'display: flex; align-items: center; justify-content: center; font-size: 11px; font-weight: 700; color: {GREEN}">XLS</span><div><div style="font-size: 15px; font-weight: 600; color: #FFFFFF">酒单 2026 冬.xlsx</div>'
            f'<div style="margin-top: 3px; font-size: 12px; color: {MUTE}">26 行 · 刚刚上传</div></div></div>'
            + f'<div style="margin-top: 18px; border-top: {LINE}; padding-top: 16px">' + lab("识别结果")
            + f'<div style="margin-top: 12px; display: flex; gap: 20px"><div><div style="{SERIF}; font-size: 30px; font-weight: 600; color: #FFFFFF">26</div><div style="font-size: 12px; color: {MUTE}">共识别</div></div>'
            f'<div><div style="{SERIF}; font-size: 30px; font-weight: 600; color: #FFFFFF">23</div><div style="display: flex; align-items: center; gap: 6px; font-size: 12px; color: {MUTE}">{dot(GREEN, 6)}已配图</div></div>'
            f'<div><div style="{SERIF}; font-size: 30px; font-weight: 600; color: {AMBER}">3</div><div style="display: flex; align-items: center; gap: 6px; font-size: 12px; color: {MUTE}">{dot(AMBER, 6)}待确认</div></div></div></div>'
            + f'<div style="margin-top: 18px; border-top: {LINE}; padding-top: 16px; display: flex; gap: 10px">{ghost("重新上传", 34)}{ghost("改用拍照", 34)}</div></aside>\n')
itable = (f'<div style="position: absolute; left: 320px; right: 0; top: 88px; border-radius: 22px; {CARD}; overflow: hidden">\n' + th(ICOLS, ["配图", "名称", "分类", "价格", "状态"])
          + irow(blank("长"), "长岛冰茶", "经典", "", "", "价格未识别") + irow(blank("特"), "冬日特调", "招牌", "88", "", "未匹配到图片") + irow(thumb("highball"), "威士忌嗨棒", "", "58", "", "分类待确认")
          + irow(thumb("gt"), "金汤力", "招牌", "68", "已配图") + irow(thumb("negroni"), "尼格罗尼", "招牌", "78", "已配图") + irow(thumb("oldfashioned"), "古典", "招牌", "78", "已配图")
          + irow(thumb("clover"), "三叶草俱乐部", "招牌", "72", "已配图") + irow(thumb("mojito"), "莫吉托", "经典", "62", "已配图") + irow(thumb("sour"), "威士忌酸", "经典", "68", "已配图")
          + irow(thumb("espresso"), "浓缩马天尼", "经典", "72", "已配图", last=True) + '</div>\n')
bar = (f'<div style="position: absolute; left: 320px; right: 0; bottom: 8px; height: 64px; box-sizing: border-box; border-radius: 32px; {GLASS}; padding: 0 10px 0 26px; display: flex; align-items: center; gap: 12px">'
       f'<span style="font-size: 15px; color: #FFFFFF; font-weight: 600">共 26 款</span><span style="display: flex; align-items: center; gap: 7px; font-size: 14px; color: {AMBER}">{dot(AMBER)}3 款待确认</span>'
       f'<span style="margin-left: auto; display: flex; gap: 10px">{ghost("取消")}{silver("确认导入", 140)}</span></div>\n')
body = (sidebar("酒单") + MAIN + header("导入酒单", "核对无误后生效", steps) + src_card + itable + bar + '</main>\n')
write("V2_AdminImport.dc.html", "美化版：店铺后台导入酒单", body)


# ---------- 桌台 ----------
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
    rects = "".join(f'<rect x="{c * m}" y="{r * m}" width="{m}" height="{m}"></rect>' for r in range(size) for c in range(size) if g[r][c])
    px = size * m
    return f'<svg role="img" aria-label="桌码（示意）" width="{px}" height="{px}" viewBox="0 0 {px} {px}" fill="#111111" shape-rendering="crispEdges">{rects}</svg>'


QRI = f'<svg aria-hidden="true" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="{MUTE}" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h2v2h-2zM18 18h2v2h-2zM18 14h2M14 18h2"></path></svg>'


def tcard(no, area, seats, sel=False, off=False):
    ring = "; box-shadow: 0 0 0 2px #F3F3F5" if sel else ""
    op = "opacity: 0.45; " if off else ""
    st = state(MUTE, "已停用") if off else state(GREEN, "启用中")
    return (f'<a href="#" class="tap" style="{op}height: 150px; box-sizing: border-box; border-radius: 20px; {CARD}; padding: 16px 18px; display: flex; flex-direction: column{ring}">'
            f'<span style="display: flex; align-items: center"><span style="{SERIF}; font-size: 30px; line-height: 36px; font-weight: 600; color: #FFFFFF">{no}</span><span style="margin-left: auto">{QRI}</span></span>'
            f'<span style="margin-top: 6px; font-size: 13px; color: {TXT2}">{area} · {seats} 人</span><span style="margin-top: auto">{st}</span></a>\n')


cards = "".join(tcard(f"A{i}", "大厅", 4, sel=(i == 3)) for i in range(1, 7)) + "".join(tcard(f"B{i}", "吧台", 1) for i in range(1, 7)) + "".join(tcard(f"C{i}", "露台", 4, off=(i == 4)) for i in range(1, 5))
grid = f'<div style="position: absolute; left: 0; right: 376px; top: 138px; display: grid; grid-template-columns: repeat(4, 1fr); gap: 12px">\n{cards}</div>\n'


def frow(k, v):
    return f'<div style="height: 46px; display: flex; align-items: center; border-bottom: {LINE}; font-size: 14px; color: {TXT2}"><span>{k}</span><span style="margin-left: auto; color: #FFFFFF">{v}</span></div>'


side = (f'<aside style="position: absolute; right: 0; top: 88px; bottom: 0; width: 352px; box-sizing: border-box; border-radius: 24px; {CARD}; padding: 24px; display: flex; flex-direction: column">'
        f'<div style="display: flex; align-items: baseline; gap: 12px"><span style="{SERIF}; font-size: 34px; font-weight: 600; color: #FFFFFF">A3</span><span style="font-size: 14px; color: {MUTE}">大厅 · 4 人</span></div>'
        f'<div style="margin: 18px auto 0; width: 232px; height: 232px; border-radius: 22px; background: #FFFFFF; display: flex; align-items: center; justify-content: center; box-shadow: 0 16px 40px rgba(0, 0, 0, 0.5)">{fake_qr()}</div>'
        f'<div style="margin-top: 12px; text-align: center; font-size: 13px; color: {MUTE}">顾客微信扫码点单</div>'
        f'<div style="margin-top: 14px">{frow("桌号", "A3")}{frow("区域", "大厅")}{frow("座位数", "4")}</div>'
        f'<div style="margin-top: auto; display: flex; gap: 10px">{ghost("停用")}{ghost("打印")}<span style="flex: 1; display: flex">{silver("下载桌码").replace("padding: 0 22px; ", "width: 100%; ")}</span></div></aside>\n')
body = (sidebar("桌台") + MAIN + header("桌台", "16 桌 · 3 个区域", ghost("批量新增") + ghost("下载全部桌码") + silver("新增桌台"))
        + '<div style="display: flex; align-items: center; gap: 10px">' + chip("全部 16", True) + chip("大厅 6") + chip("吧台 6") + chip("露台 4") + '</div>\n'
        + grid + side + '</main>\n')
write("V2_AdminTables.dc.html", "美化版：店铺后台桌台", body)

# ====================== 第二批：员工、优惠、提成规则、功能开通、门店设置、操作日志 ======================
NONE = f'<span style="color: {MUTE}">—</span>'
ASIDE = f'<aside style="position: absolute; right: 0; top: 88px; bottom: 0; width: 352px; box-sizing: border-box; border-radius: 24px; {CARD}; padding: 24px; display: flex; flex-direction: column">'


def avatar(ch, size=40):
    return (f'<span aria-hidden="true" style="width: {size}px; height: {size}px; flex: none; border-radius: {size // 2}px; background: rgba(255, 255, 255, 0.08); border: 0.5px solid rgba(255, 255, 255, 0.12); '
            f'display: flex; align-items: center; justify-content: center; {SERIF}; font-size: {size * 2 // 5}px; font-weight: 600; color: #FFFFFF">{ch}</span>')


def link(text):
    return f'<a href="#" class="tap" style="font-size: 14px; color: {TXT}; text-decoration: underline; text-underline-offset: 4px">{text}</a>'


def sw(on):
    bg = GREEN if on else "rgba(255, 255, 255, 0.16)"
    return (f'<span role="switch" aria-checked="{"true" if on else "false"}" style="position: relative; display: inline-block; width: 40px; height: 24px; flex: none; border-radius: 12px; background: {bg}">'
            f'<span style="position: absolute; top: 2px; left: {18 if on else 2}px; width: 20px; height: 20px; border-radius: 10px; background: #FFFFFF; box-shadow: 0 1px 3px rgba(0, 0, 0, 0.4)"></span></span>')


def tag(text):
    return f'<span style="margin-left: 8px; height: 18px; padding: 0 7px; border-radius: 9px; background: rgba(255, 255, 255, 0.09); font-size: 11px; line-height: 18px; color: {TXT2}; white-space: nowrap">{text}</span>'


def big(n, label, pre=""):
    p = f'<span style="font-size: 16px; margin-right: 3px">{pre}</span>' if pre else ""
    return f'<div><div style="{SERIF}; font-size: 30px; line-height: 36px; font-weight: 600; color: #FFFFFF">{p}{n}</div><div style="margin-top: 2px; font-size: 12px; color: {MUTE}">{label}</div></div>'


# ---------- 员工 ----------
SCOLS = "grid-template-columns: 2.2fr 0.9fr 1.1fr 1.1fr 1.3fr 1fr 0.7fr"


def srow(ch, name, phone, role, sales, comm, seen, st, act="编辑", warn=False, off=False, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    bg = f"background: rgba({RGB[AMBER]}, 0.06); " if warn else ""
    op = "opacity: 0.45; " if off else ""
    m1 = money(sales) if sales else NONE
    m2 = money(comm) if comm else NONE
    return (f'<div style="{border}{bg}display: grid; {SCOLS}; align-items: center; height: 68px; padding: 0 22px; font-size: 14px; color: {TXT2}">'
            f'<span style="{op}display: flex; align-items: center; gap: 14px">{avatar(ch)}<span><span style="display: block; {SERIF}; font-size: 16px; font-weight: 600; color: #FFFFFF">{name}</span>'
            f'<span style="display: block; margin-top: 2px; font-size: 12px; color: {MUTE}">{phone}</span></span></span>'
            f'<span style="{op}">{role}</span><span style="{op}">{m1}</span><span style="{op}">{m2}</span><span style="{op}">{seen}</span>{st}{link(act)}</div>\n')


on_duty = f'<span style="display: flex; align-items: center; gap: 7px; color: {AMBER}">{dot(AMBER)}当班中</span>'
stable = (f'<div style="margin-top: 16px; border-radius: 22px; {CARD}; overflow: hidden">\n' + th(SCOLS, ["员工", "身份", "本月业绩", "本月提成", "最近登录", "状态", "操作"])
          + srow("林", "林然", "微信扫码加入 · 刚刚", "—", "", "", "—", state(AMBER, "待确认"), act="通过", warn=True)
          + srow("陈", "陈老板", "138 **** 2046", "店主", "", "", "今天 18:55", state(GREEN, "在职"))
          + srow("周", "小周", "186 **** 7315", "店员", "38,460", "1,923", on_duty, state(GREEN, "在职"))
          + srow("杰", "阿杰", "159 **** 0862", "店员", "29,120", "1,456", on_duty, state(GREEN, "在职"))
          + srow("雨", "小雨", "177 **** 4409", "店员", "12,680", "634", "11-27 23:40", state(GREEN, "在职"))
          + srow("刘", "大刘", "135 **** 9921", "店员", "", "", "10-08 01:12", state(MUTE, "已停用"), act="启用", off=True, last=True)
          + '</div>\n')
PCOLS = "grid-template-columns: 1.4fr repeat(8, 1fr)"
YES = f'<svg aria-hidden="true" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="{GREEN}" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12.5l4.5 4.5L19 7.5"></path></svg>'
NOPE = '<span style="color: rgba(255, 255, 255, 0.28)">—</span>'


def perm(role, n, flags, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    cells = "".join(f'<span style="display: flex; justify-content: center">{YES if f else NOPE}</span>' for f in flags)
    return (f'<div style="{border}display: grid; {PCOLS}; align-items: center; height: 56px; padding: 0 22px"><span style="display: flex; align-items: baseline; gap: 10px"><span style="{SERIF}; font-size: 16px; font-weight: 600; color: #FFFFFF">{role}</span>'
            f'<span style="font-size: 12px; color: {MUTE}">{n} 人</span></span>{cells}</div>\n')


phead = "".join(f'<span style="text-align: center">{x}</span>' for x in ["桌台", "点单结账", "存酒", "交班", "个人业绩", "全员业绩", "记账", "功能开通"])
matrix = (f'<div style="margin-top: 20px; border-radius: 22px; {CARD}; overflow: hidden">\n'
          f'<div style="display: grid; {PCOLS}; align-items: center; height: 44px; padding: 0 22px; font-size: 12px; letter-spacing: 0.08em; color: {MUTE}; border-bottom: {LINE}"><span>身份权限</span>{phead}</div>\n'
          + perm("店员", 3, [1, 1, 1, 1, 1, 0, 0, 0]) + perm("店主", 1, [1, 1, 1, 1, 1, 1, 1, 1], last=True) + '</div>\n')
body = sidebar("员工") + MAIN + header("员工", "6 人 · 在职 4 · 待确认 1", silver("添加员工")) + stable + matrix + '</main>\n'
write("V2_AdminStaff.dc.html", "美化版：店铺后台员工", body)

# ---------- 优惠 ----------
DCOLS = "grid-template-columns: 1.7fr 1.2fr 1.4fr 0.8fr 0.9fr 0.6fr"


def drow(name, how, when, used, cut, on=True, sel=False, auto=False, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    bg = "background: rgba(255, 255, 255, 0.06); box-shadow: inset 2px 0 0 #F3F3F5; " if sel else ""
    op = "" if on else "opacity: 0.45; "
    cutv = money(cut) if cut else NONE
    return (f'<div style="{border}{bg}display: grid; {DCOLS}; align-items: center; height: 68px; padding: 0 22px; font-size: 14px; color: {TXT2}">'
            f'<span style="{op}display: flex; align-items: center"><span style="{SERIF}; font-size: 16px; font-weight: 600; color: #FFFFFF">{name}</span>{tag("自动") if auto else ""}</span>'
            f'<span style="{op}">{how}</span><span style="{op}">{when}</span><span style="{op}">{used}</span><span style="{op}">{cutv}</span>{sw(on)}</div>\n')


dtable = (f'<div style="position: absolute; left: 0; right: 376px; top: 88px; border-radius: 22px; {CARD}; overflow: hidden">\n' + th(DCOLS, ["名称", "方式", "时段", "本月使用", "本月让利", "启用"])
          + drow("欢乐时光", "8 折", "每天 19:00–21:00", "86 次", "1,204", sel=True, auto=True) + drow("熟客 9 折", "9 折", "不限", "41 次", "612")
          + drow("满 300 减 30", "满减", "不限", "17 次", "510") + drow("生日赠饮", "送金汤力 1 杯", "不限", "6 次", "408")
          + drow("学生 85 折", "8.5 折", "周日至周四", "—", "", on=False, last=True) + '</div>\n')
dside = (ASIDE + f'<div style="display: flex; align-items: baseline; gap: 12px"><span style="{SERIF}; font-size: 30px; font-weight: 600; color: #FFFFFF">欢乐时光</span><span style="font-size: 14px; color: {MUTE}">8 折</span></div>'
         + f'<div style="margin-top: 20px; padding: 18px 0; border-top: {LINE}; border-bottom: {LINE}; display: flex; gap: 44px">{big("86", "本月使用")}{big("1,204", "本月让利", "¥")}</div>'
         + f'<div style="margin-top: 6px">{frow("方式", "8 折")}{frow("适用", "招牌、经典")}{frow("时段", "每天 19:00–21:00")}{frow("生效", "小程序下单自动")}{frow("同单叠加", "否")}</div>'
         + f'<div style="margin-top: auto; display: flex; gap: 10px">{ghost("停用")}<span style="flex: 1; display: flex">{ghost("编辑").replace("box-sizing: border-box; ", "box-sizing: border-box; width: 100%; ")}</span></div></aside>\n')
body = sidebar("优惠") + MAIN + header("优惠", "5 条 · 启用 4 · 本月让利 ¥2,734", silver("新增优惠")) + dtable + dside + '</main>\n'
write("V2_AdminDiscount.dc.html", "美化版：店铺后台优惠", body)

# ---------- 提成规则 ----------
SILVER_TXT = "background: linear-gradient(180deg, #FFFFFF 0%, #A9ACB5 100%); -webkit-background-clip: text; background-clip: text; -webkit-text-fill-color: transparent; color: transparent"
CCOLS = "grid-template-columns: 2.2fr 1fr 1.1fr 0.9fr 1fr 0.6fr"


def rnd(sym, name):
    return (f'<a href="#" class="tap" aria-label="{name}" style="width: 44px; height: 44px; box-sizing: border-box; border-radius: 22px; border: 1px solid rgba(255, 255, 255, 0.24); background: rgba(255, 255, 255, 0.05); '
            f'display: flex; align-items: center; justify-content: center; font-size: 22px; color: {TXT}">{sym}</a>')


def rule(text):
    return f'<div style="height: 42px; display: flex; align-items: center; gap: 10px; font-size: 14px; color: {TXT2}">{dot("rgba(255, 255, 255, 0.4)", 5)}{text}</div>'


def crow(name, spec, price, per, sold, total, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    return (f'<div style="{border}display: grid; {CCOLS}; align-items: center; height: 68px; padding: 0 22px; font-size: 14px; color: {TXT2}">'
            f'<span><span style="display: block; {SERIF}; font-size: 16px; font-weight: 600; color: #FFFFFF">{name}</span><span style="display: block; margin-top: 2px; font-size: 12px; color: {MUTE}">{spec}</span></span>'
            f'<span>{money(price)}</span><span>{field("¥ " + per, 92)}</span><span>{sold}</span><span>{money(total)}</span>{link("移除")}</div>\n')


cleft = (f'<section style="position: absolute; left: 0; top: 88px; width: 380px; box-sizing: border-box; border-radius: 24px; {CARD}; padding: 24px">' + lab("统一比例")
         + f'<div style="margin-top: 22px; display: flex; align-items: center; justify-content: space-between">{rnd("−", "减少")}<span style="display: inline-flex; align-items: baseline; {SERIF}; font-weight: 600; {SILVER_TXT}">'
         f'<span style="font-size: 96px; line-height: 104px">5</span><span style="font-size: 36px; margin-left: 4px">%</span></span>{rnd("+", "增加")}</div>'
         + f'<div style="margin-top: 8px; text-align: center; font-size: 13px; color: {MUTE}">个人业绩 × 比例</div>'
         + f'<div style="margin-top: 28px; border-top: {LINE}; padding-top: 20px">' + lab("计算口径")
         + f'<div style="margin-top: 8px">{rule("结账实收计入")}{rule("折扣按折后金额")}{rule("赠送、免单不计")}{rule("退款由原店员扣回")}{rule("扫码点单不计个人业绩")}</div></div></section>\n')
cright = (f'<section style="position: absolute; left: 400px; right: 0; top: 88px; border-radius: 22px; {CARD}; overflow: hidden">\n'
          f'<div style="height: 64px; display: flex; align-items: center; padding: 0 22px; border-bottom: {LINE}">{lab("指定酒款")}<span style="margin-left: 12px; font-size: 13px; color: {MUTE}">固定金额优先</span>'
          f'<span style="margin-left: auto">{ghost("添加酒款", 34)}</span></div>\n' + th(CCOLS, ["酒款", "售价", "每份提成", "本月售出", "本月提成", "操作"])
          + crow("麦卡伦 12 年", "700ml · 整瓶", "1,280", "30", "6", "180") + crow("百富 12 年双桶", "700ml · 整瓶", "980", "30", "4", "120")
          + crow("白州 1973", "700ml · 整瓶", "1,480", "40", "1", "40") + crow("獭祭 45", "720ml · 整瓶", "680", "20", "3", "60", last=True) + '</section>\n')
body = sidebar("提成规则") + MAIN + header("提成规则", "统一比例 5% · 指定酒款 4 款", silver("保存")) + cleft + cright + '</main>\n'
write("V2_AdminCommission.dc.html", "美化版：店铺后台提成规则", body)

# ---------- 功能开通 ----------
MICON = {"存酒取酒": "M10 3h4v4l2 3v10a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1V10l2-3z", "业绩和提成": "M5 20v-8M12 20V5M19 20v-6", "记账": "M6 4h12v16H6zM9 9h6M9 13h6",
         "每日经营小结": "M7 4h8l3 3v13H7zM10 12h5M10 16h5", "出品数量统计": "M12 3a9 9 0 1 0 9 9h-9zM15 3.6A7.5 7.5 0 0 1 20.4 9H15z",
         "预设优惠": "M6 18L18 6M8 7.5a1.5 1.5 0 1 0 .01 0M16 15.5a1.5 1.5 0 1 0 .01 0"}


def mcard(name, desc, on):
    icon = (f'<span aria-hidden="true" style="width: 48px; height: 48px; flex: none; border-radius: 14px; background: rgba(255, 255, 255, 0.07); border: 0.5px solid rgba(255, 255, 255, 0.1); display: flex; align-items: center; justify-content: center">'
            f'<svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="{TXT if on else TXT2}" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"><path d="{MICON[name]}"></path></svg></span>')
    if on:
        foot = f'{state(GREEN, "已开通")}<span style="font-size: 13px; color: {MUTE}">2027-11 到期</span>'
    else:
        foot = f'<span>{money("50", 22, 13)}<span style="margin-left: 5px; font-size: 13px; color: {MUTE}">/ 年</span></span>{ghost("开通", 34)}'
    return (f'<div style="height: 156px; box-sizing: border-box; border-radius: 22px; {CARD}; padding: 22px; display: flex; flex-direction: column"><div style="display: flex; align-items: center; gap: 14px">{icon}'
            f'<div><div style="{SERIF}; font-size: 18px; font-weight: 600; color: #FFFFFF">{name}</div><div style="margin-top: 3px; font-size: 13px; color: {TXT2}">{desc}</div></div></div>'
            f'<div style="margin-top: auto; display: flex; align-items: center; justify-content: space-between">{foot}</div></div>\n')


incl = "".join(f'<span style="height: 30px; padding: 0 13px; border-radius: 15px; background: rgba(255, 255, 255, 0.06); display: flex; align-items: center; font-size: 13px; color: {TXT2}">{x}</span>'
               for x in ["酒单", "桌台", "点单", "收款", "扫码点单", "交班"])
base = (f'<div style="margin-top: 16px; height: 96px; box-sizing: border-box; border-radius: 22px; {CARD}; padding: 0 24px; display: flex; align-items: center; gap: 16px">'
        f'<span style="{SERIF}; font-size: 22px; font-weight: 600; color: #FFFFFF">基础版</span>{state(GREEN, "免费")}<span style="margin-left: auto; display: flex; gap: 8px">{incl}</span></div>\n')
GRID3 = '<div style="margin-top: 12px; display: grid; grid-template-columns: repeat(3, 1fr); gap: 16px">\n'
body = (sidebar("功能开通") + MAIN + header("功能开通", "已开通 3 · 可开通 3", silver("全部开通 · ¥150 / 年")) + base
        + f'<div style="margin-top: 28px">{lab("已开通")}</div>\n' + GRID3 + mcard("存酒取酒", "存取登记、到期提醒", True) + mcard("业绩和提成", "员工业绩、提成核算", True) + mcard("记账", "收支记录、月度结余", True) + '</div>\n'
        + f'<div style="margin-top: 28px">{lab("可开通")}</div>\n' + GRID3 + mcard("每日经营小结", "营业数据每日推送", False) + mcard("出品数量统计", "单品销量统计", False) + mcard("预设优惠", "折扣方案一键套用", False) + '</div>\n'
        + '</main>\n')
write("V2_AdminModules.dc.html", "美化版：店铺后台功能开通", body)


# ---------- 门店设置 ----------
def inp(k, v, flex=""):
    grow = f"flex: {flex}; " if flex else ""
    return (f'<label style="{grow}display: block; margin-top: 18px"><span style="display: block; font-size: 12px; letter-spacing: 0.08em; color: {MUTE}">{k}</span>'
            f'<span style="margin-top: 8px; display: flex; align-items: center; height: 46px; box-sizing: border-box; padding: 0 14px; border-radius: 12px; background: rgba(255, 255, 255, 0.05); border: 0.5px solid rgba(255, 255, 255, 0.14); '
            f'font-size: 15px; color: {TXT}">{v}</span></label>')


def box(inner):
    return f'<section style="box-sizing: border-box; border-radius: 22px; {CARD}; padding: 22px 24px">{inner}</section>\n'


logo = (f'<div style="margin-top: 16px; display: flex; align-items: center; gap: 16px"><span aria-hidden="true" style="width: 64px; height: 64px; border-radius: 18px; {SILVER_BTN}; display: flex; align-items: center; justify-content: center; '
        f'{SERIF}; font-size: 28px; font-weight: 700">二</span>{ghost("更换", 34)}</div>')
sleft = (f'<section style="position: absolute; left: 0; top: 88px; width: 600px; box-sizing: border-box; border-radius: 24px; {CARD}; padding: 24px">' + lab("门店资料") + logo
         + inp("店名", "二楼酒馆") + inp("地址", "成都市武侯区玉林西路 88 号 2 楼")
         + f'<div style="display: flex; gap: 14px">{inp("电话", "028-8555 0127", "1")}{inp("营业时间", "19:00 – 次日 02:00", "1")}</div></section>\n')
day = box(f'<div style="display: flex; align-items: center">{lab("营业日")}<span style="margin-left: auto">{field("06:00", 92)}</span></div>'
          f'<div style="margin-top: 10px; font-size: 13px; color: {MUTE}">06:00 前计入前一日</div>')
pay = box(lab("收款") + f'<div style="margin-top: 6px">{frow("状态", state(GREEN, "已开通"))}{frow("方式", "微信支付、支付宝")}{frow("结算账户", "招商银行 · 尾号 3306")}</div>')
prt = box(f'<div style="display: flex; align-items: center">{lab("小票打印机")}<span style="margin-left: auto">{ghost("添加", 34)}</span></div>'
          f'<div style="margin-top: 14px; height: 46px; display: flex; align-items: center; font-size: 14px; color: #FFFFFF">吧台 · 飞鹅云打印机<span style="margin-left: auto">{state(GREEN, "在线")}</span></div>')
sright = f'<div style="position: absolute; left: 620px; right: 0; top: 88px; display: flex; flex-direction: column; gap: 16px">\n{day}{pay}{prt}</div>\n'
body = sidebar("门店设置") + MAIN + header("门店设置", "", silver("保存")) + sleft + sright + '</main>\n'
write("V2_AdminSettings.dc.html", "美化版：店铺后台门店设置", body)

# ---------- 操作日志 ----------
LCOLS = "grid-template-columns: 0.7fr 0.9fr 0.8fr 3.2fr 0.7fr 0.9fr"


def lrow(t, who, kind, text, table="", amt="", red=False, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    k = state(RED, kind) if red else f'<span style="display: flex; align-items: center; gap: 7px">{dot("rgba(255, 255, 255, 0.3)")}{kind}</span>'
    a = f'<span style="{SERIF}; font-size: 15px; color: {RED if red else TXT}">{amt}</span>' if amt else NONE
    return (f'<div style="{border}display: grid; {LCOLS}; align-items: center; height: 56px; padding: 0 22px; font-size: 14px; color: {TXT2}">'
            f'<span style="{SERIF}; font-size: 15px; color: #FFFFFF">{t}</span><span>{who}</span>{k}<span style="color: {TXT}">{text}</span><span>{table if table else NONE}</span>{a}</div>\n')


datep = (f'<span style="margin-left: auto; height: 36px; box-sizing: border-box; padding: 0 2px; border-radius: 18px; background: rgba(255, 255, 255, 0.06); border: 0.5px solid {HAIR}; display: flex; align-items: center; '
         f'font-size: 13px; color: {TXT}">{pg("‹")}<span style="padding: 0 6px">11-29 周日</span>{pg("›")}</span>')
ltable = (f'<div style="margin-top: 16px; border-radius: 22px; {CARD}; overflow: hidden">\n' + th(LCOLS, ["时间", "操作人", "类型", "内容", "桌台", "金额"])
          + lrow("23:12", "小周", "退款", "莫吉托 × 1 · 出品有误", "A5", "− ¥62", red=True) + lrow("22:48", "阿杰", "沽清", "威士忌酸")
          + lrow("22:05", "小周", "赠送", "盐烤坚果 × 1 · 熟客", "A3", "¥22") + lrow("21:40", "阿杰", "优惠", "熟客 9 折", "B2", "− ¥24")
          + lrow("21:15", "小周", "换桌", "A2 → A5", "A5") + lrow("20:02", "阿杰", "存酒", "麦卡伦 12 年 · 剩余约 1/2 · 王先生")
          + lrow("19:20", "陈老板", "改价", "浓缩马天尼 ¥68 → ¥72") + lrow("19:02", "小周", "接班", "备用金 ¥500")
          + lrow("18:58", "陈老板", "员工", "大刘 · 停用") + lrow("18:55", "陈老板", "登录", "店铺后台 · 电脑")
          + PAGER.replace("第 1 / 6 页", "第 1 / 4 页").replace(">6</a>", ">4</a>") + '</div>\n')
body = (sidebar("操作日志") + MAIN + header("操作日志", "今天 37 条", ghost("导出"))
        + '<div style="display: flex; align-items: center; gap: 10px">' + chip("全部", True) + chip("退款") + chip("赠送") + chip("优惠") + chip("改价") + chip("沽清") + chip("交班") + chip("登录") + datep + '</div>\n'
        + ltable + '</main>\n')
write("V2_AdminLog.dc.html", "美化版：店铺后台操作日志", body)
print("admin ok")
