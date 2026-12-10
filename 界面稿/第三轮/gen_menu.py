# -*- coding: utf-8 -*-
"""生成第三轮的两张画板：R3_Menu.dc.html（酒单页）和 R3_Motion.dc.html（加购动效）。
两张用同一份页面，动效那张多了动画和一层演示用的面板。
用法：python3 gen_menu.py <画板文件夹>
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
    "highball": "/_blob/30c5045ea3f235a25d2634bdab9f99e6",
}

TAP = ('<span aria-hidden="true" class="%s" style="position: absolute; left: 50%%; top: 50%%; width: 44px; '
       'height: 44px; margin: -22px 0 0 -22px; box-sizing: border-box; border-radius: 22px; '
       'background: rgba(128, 128, 128, 0.42); border: 1px solid rgba(255, 255, 255, 0.75); opacity: 0; '
       'pointer-events: none"></span>')


def row(img, pos, name, en, desc, price, new=False, press=False):
    name_html = ('<div style="%s; font-size: 17px; line-height: 22px; font-weight: 600; letter-spacing: 0.02em">%s</div>'
                 % (SERIF, name))
    if new:
        name_html = ('<div style="display: flex; align-items: center; gap: 6px"><span style="%s; font-size: 17px; '
                     'line-height: 22px; font-weight: 600; letter-spacing: 0.02em">%s</span><span style="box-sizing: '
                     'border-box; height: 16px; padding: 0 4px; border: 1px solid #B5402E; border-radius: 4px; '
                     'font-size: 10px; line-height: 14px; color: #B5402E">新</span></div>' % (SERIF, name))
    cls = "tap m-press" if press else "tap"
    tap = (TAP % "m-tap1") if press else ""
    return """<div style="display: flex; gap: 14px; margin-bottom: 20px">
<img src="%s" alt="%s" style="width: 92px; height: 92px; flex: none; object-fit: cover; object-position: %s; border-radius: 6px; background: #111111; display: block">
<div style="flex: 1; min-width: 0; height: 92px; display: flex; flex-direction: column">
%s
<div style="margin-top: 3px; font-size: 10px; line-height: 14px; letter-spacing: 0.14em; color: #6B6B6B">%s</div>
<div style="margin-top: 4px; font-size: 12px; line-height: 16px; color: #6B6B6B; white-space: nowrap; overflow: hidden; text-overflow: ellipsis">%s</div>
<div style="margin-top: auto; display: flex; align-items: flex-end; justify-content: space-between">
<div style="%s; font-weight: 500; line-height: 24px"><span style="font-size: 12px; margin-right: 1px">¥</span><span style="font-size: 20px">%s</span></div>
<button type="button" class="%s" style="position: relative; width: 62px; height: 30px; border: 0; border-radius: 15px; background: #111111; color: #FFFFFF; font-family: inherit; font-size: 12px; font-weight: 500; letter-spacing: 0.04em; padding: 0; cursor: pointer">选规格%s</button>
</div>
</div>
</div>
""" % (IMG[img], name, pos, name_html, en, desc, SERIF, price, cls, tap)


def section(cn, en):
    return """<div style="height: 54px; display: flex; align-items: center; gap: 10px">
<span style="%s; font-size: 18px; line-height: 24px; font-weight: 600; letter-spacing: 0.06em">%s</span>
<span style="font-size: 10px; line-height: 14px; letter-spacing: 0.22em; color: #6B6B6B">%s</span>
</div>
""" % (SERIF, cn, en)


def cat(name, active=False):
    if active:
        return ('<a href="#" class="tap" style="position: relative; height: 54px; padding-left: 20px; display: flex; '
                'align-items: center; font-size: 14px; font-weight: 600; color: #111111">%s<span aria-hidden="true" '
                'style="position: absolute; right: -1px; top: 18px; width: 2px; height: 18px; border-radius: 1px; '
                'background: #111111"></span></a>\n' % name)
    return ('<a href="#" class="tap" style="height: 54px; padding-left: 20px; display: flex; align-items: center; '
            'font-size: 14px; color: #6B6B6B">%s</a>\n' % name)


MOTION_CSS = """@keyframes mTap1{0%,7%{opacity:0;transform:scale(.5)}9%{opacity:1;transform:scale(1)}11.5%{opacity:1;transform:scale(.82)}14.5%,100%{opacity:0;transform:scale(1.25)}}
.m-tap1{animation:mTap1 8s infinite ease-out}
@keyframes mPress{0%,10%{transform:scale(1)}11.5%{transform:scale(.92)}14%,100%{transform:scale(1)}}
.m-press{animation:mPress 8s infinite ease-out}
@keyframes mPage{0%,12%{transform:scale(1);border-radius:0}18%,36%{transform:scale(.93);border-radius:18px}42.5%,100%{transform:scale(1);border-radius:0}}
.m-page{animation:mPage 8s infinite cubic-bezier(.32,.72,0,1)}
@keyframes mDim{0%,12%{opacity:0}18%,36%{opacity:1}42%,100%{opacity:0}}
.m-dim{animation:mDim 8s infinite ease-out}
@keyframes mSheet{0%,12%{transform:translateY(104%)}18.5%,36%{transform:translateY(0)}42.5%,100%{transform:translateY(104%)}}
.m-sheet{animation:mSheet 8s infinite cubic-bezier(.32,.72,0,1)}
@keyframes mTap2{0%,30%{opacity:0;transform:scale(.5)}32%{opacity:1;transform:scale(1)}34.5%{opacity:1;transform:scale(.82)}37.5%,100%{opacity:0;transform:scale(1.25)}}
.m-tap2{animation:mTap2 8s infinite ease-out}
@keyframes mAdd{0%,33%{transform:scale(1)}34.5%{transform:scale(.95)}37%,100%{transform:scale(1)}}
.m-add{animation:mAdd 8s infinite ease-out}
@keyframes mFlyX{0%,36.9%{transform:translateX(0);opacity:0}37%{transform:translateX(0);opacity:1}45.6%{transform:translateX(-243px);opacity:1}46.2%,100%{transform:translateX(-243px);opacity:0}}
.m-flyx{animation:mFlyX 8s infinite linear}
@keyframes mFlyY{0%,37%{transform:translateY(0) scale(1);animation-timing-function:cubic-bezier(.15,.6,.35,1)}40.8%{transform:translateY(-128px) scale(.86);animation-timing-function:cubic-bezier(.55,0,.85,.45)}46%,100%{transform:translateY(1px) scale(.38)}}
.m-flyy{animation:mFlyY 8s infinite}
@keyframes mBar{0%,45.6%{transform:scale(1)}47.2%{transform:scale(1.05)}49.4%{transform:scale(.985)}51.5%,100%{transform:scale(1)}}
.m-bar{animation:mBar 8s infinite ease-in-out}
@keyframes mBadge{0%,45.8%{transform:scale(1)}47.4%{transform:scale(1.55)}50%,100%{transform:scale(1)}}
.m-badge{animation:mBadge 8s infinite ease-out}
@keyframes mBadgeRoll{0%,45.8%{transform:translateY(0)}47.4%,95%{transform:translateY(-16px)}98%,100%{transform:translateY(0)}}
.m-badge-roll{animation:mBadgeRoll 8s infinite}
@keyframes mTotalRoll{0%,46%{transform:translateY(0)}51%,95%{transform:translateY(-30px)}98%,100%{transform:translateY(0)}}
.m-total-roll{animation:mTotalRoll 8s infinite cubic-bezier(.2,.8,.2,1)}
@media (prefers-reduced-motion:reduce){.m-tap1,.m-press,.m-page,.m-dim,.m-sheet,.m-tap2,.m-add,.m-flyx,.m-flyy,.m-bar,.m-badge,.m-badge-roll,.m-total-roll{animation:none}}"""

MOTION_LAYER = """<div aria-hidden="true" class="m-dim" style="position: absolute; left: 0; top: 0; width: 390px; height: 844px; background: rgba(0, 0, 0, 0.42); opacity: 0; pointer-events: none"></div>

<section aria-hidden="true" class="m-sheet" style="position: absolute; left: 0; right: 0; bottom: 0; height: 496px; background: #FFFFFF; border-radius: 22px 22px 0 0; overflow: hidden; transform: translateY(104%%); pointer-events: none">
<img src="%(of)s" alt="" style="width: 390px; height: 250px; object-fit: cover; object-position: 50%% 58%%; display: block; background: #111111">
<div style="position: absolute; left: 50%%; top: 8px; width: 36px; height: 5px; margin-left: -18px; border-radius: 3px; background: rgba(255, 255, 255, 0.6)"></div>
<div style="padding: 22px 22px 0">
<div style="%(serif)s; font-size: 26px; line-height: 34px; font-weight: 600; letter-spacing: 0.06em">古典</div>
<div style="margin-top: 6px; font-size: 11px; line-height: 14px; letter-spacing: 0.22em; color: #6B6B6B">OLD FASHIONED</div>
<div style="margin-top: 12px; font-size: 14px; line-height: 22px; color: #4A4A4A">波本威士忌，苦精，一片橙皮。</div>
</div>
<div style="position: absolute; left: 22px; right: 20px; bottom: 34px; height: 48px; display: flex; align-items: center">
<div style="display: flex; align-items: flex-end; %(serif)s; font-weight: 600"><span style="font-size: 14px; line-height: 28px; margin-right: 2px">¥</span><span style="font-size: 28px; line-height: 34px">78</span></div>
<div class="m-add" style="position: relative; margin-left: auto; width: 150px; height: 48px; border-radius: 24px; background: #111111; color: #FFFFFF; font-size: 15px; line-height: 48px; font-weight: 500; letter-spacing: 0.06em; text-align: center">加入购物车%(tap2)s</div>
</div>
</section>

<div aria-hidden="true" class="m-flyx" style="position: absolute; left: 275px; top: 766px; width: 40px; height: 40px; opacity: 0; pointer-events: none"><img class="m-flyy" src="%(of)s" alt="" style="width: 40px; height: 40px; border-radius: 20px; object-fit: cover; object-position: 50%% 58%%; display: block; box-shadow: 0 6px 16px rgba(0, 0, 0, 0.28)"></div>""" % {
    "of": IMG["oldfashioned"], "serif": SERIF, "tap2": TAP % "m-tap2"}


def page(title, css, layer):
    rows1 = (row("gt", "56% 36%", "金汤力", "GIN &amp; TONIC", "金酒 · 汤力水 · 迷迭香", "68")
             + row("negroni", "50% 42%", "尼格罗尼", "NEGRONI", "金酒 · 金巴利 · 甜味美思", "78")
             + row("oldfashioned", "50% 56%", "古典", "OLD FASHIONED", "波本 · 苦精 · 橙皮", "78", press=True)
             + row("clover", "50% 56%", "三叶草俱乐部", "CLOVER CLUB", "金酒 · 覆盆子 · 蛋白", "72", new=True))
    rows2 = (row("mojito", "50% 40%", "莫吉托", "MOJITO", "朗姆 · 薄荷 · 青柠", "62")
             + row("highball", "44% 60%", "威士忌嗨棒", "HIGHBALL", "威士忌 · 苏打水", "58"))
    cats = (cat("招牌", True) + cat("经典") + cat("威士忌") + cat("精酿") + cat("葡萄酒") + cat("无酒精") + cat("小食"))
    return """<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<title>%(title)s</title>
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
%(css)s
</style>
</helmet>
<div style="width: 390px; height: 844px; box-sizing: border-box; position: relative; overflow: hidden; background: #000000; color: #111111; %(sans)s; -webkit-font-smoothing: antialiased">

<div class="m-page" style="position: absolute; left: 0; top: 0; width: 390px; height: 844px; background: #121212; overflow: hidden">

<div style="position: absolute; left: 20px; top: 56px; display: flex; align-items: center; gap: 12px">
<a href="#" class="tap" style="font-size: 15px; line-height: 20px; font-weight: 600; color: #FFFFFF">酒单</a>
<span aria-hidden="true" style="width: 1px; height: 12px; background: rgba(255, 255, 255, 0.28)"></span>
<a href="#" class="tap" style="font-size: 15px; line-height: 20px; color: rgba(255, 255, 255, 0.62)">存酒</a>
</div>

<div aria-hidden="true" style="position: absolute; right: 12px; top: 50px; width: 87px; height: 32px; box-sizing: border-box; border: 0.5px solid rgba(255, 255, 255, 0.3); border-radius: 16px; background: rgba(255, 255, 255, 0.06); display: flex; align-items: center; justify-content: space-evenly">
<svg width="18" height="6" viewBox="0 0 18 6" fill="#FFFFFF"><circle cx="2.5" cy="3" r="1.6"></circle><circle cx="9" cy="3" r="2.2"></circle><circle cx="15.5" cy="3" r="1.6"></circle></svg>
<span style="width: 0.5px; height: 18px; background: rgba(255, 255, 255, 0.3)"></span>
<svg width="18" height="18" viewBox="0 0 18 18" fill="none" stroke="#FFFFFF" stroke-width="2"><circle cx="9" cy="9" r="6.5"></circle><circle cx="9" cy="9" r="2" fill="#FFFFFF" stroke="none"></circle></svg>
</div>

<div style="position: absolute; left: 20px; right: 20px; top: 98px; display: flex; align-items: center; justify-content: space-between">
<div style="%(serif)s; font-size: 26px; line-height: 34px; font-weight: 600; letter-spacing: 0.08em; color: #FFFFFF">拾光小酒馆</div>
<div style="box-sizing: border-box; height: 26px; padding: 0 11px; border: 0.5px solid rgba(255, 255, 255, 0.5); border-radius: 13px; font-size: 12px; line-height: 25px; color: #FFFFFF; letter-spacing: 0.04em">A3 桌</div>
</div>

<div style="position: absolute; left: 0; right: 0; top: 152px; bottom: 0; background: #FFFFFF; border-radius: 20px 20px 0 0; overflow: hidden">
<nav style="position: absolute; left: 0; top: 0; bottom: 0; width: 84px; box-sizing: border-box; border-right: 1px solid #F0F0F0; padding-top: 8px; display: flex; flex-direction: column">
%(cats)s</nav>
<main style="position: absolute; left: 84px; right: 0; top: 0; bottom: 0; box-sizing: border-box; padding: 2px 16px 0; overflow: hidden">
%(s1)s%(rows1)s%(s2)s%(rows2)s</main>
</div>

</div>

<div class="m-bar" style="position: absolute; left: 16px; right: 16px; bottom: 28px; height: 58px; box-sizing: border-box; border-radius: 29px; background: rgba(18, 18, 18, 0.88); -webkit-backdrop-filter: blur(20px) saturate(160%%); backdrop-filter: blur(20px) saturate(160%%); box-shadow: 0 12px 32px rgba(0, 0, 0, 0.22), 0 2px 6px rgba(0, 0, 0, 0.14); padding: 0 8px 0 22px; display: flex; align-items: center">
<a href="#" aria-label="购物车，2 件" class="tap" style="position: relative; width: 28px; height: 28px; display: block">
<svg aria-hidden="true" width="28" height="28" viewBox="0 0 28 28" fill="none" stroke="#FFFFFF" stroke-width="1.5" stroke-linejoin="round"><path d="M6 10h16l-1.2 13H7.2L6 10z"></path><path d="M10.5 12.5V8.2a3.5 3.5 0 0 1 7 0v4.3" stroke-linecap="round"></path></svg>
<span class="m-badge" style="position: absolute; right: -7px; top: -4px; width: 16px; height: 16px; border-radius: 8px; background: #B5402E; color: #FFFFFF; font-size: 10px; line-height: 16px; font-weight: 600; text-align: center; overflow: hidden"><span class="m-badge-roll" style="display: block"><span style="display: block; height: 16px">2</span><span style="display: block; height: 16px">3</span></span></span>
</a>
<div style="margin-left: 20px; display: flex; align-items: flex-end; color: #FFFFFF; %(serif)s; font-weight: 600">
<span style="font-size: 13px; line-height: 26px; margin-right: 2px">¥</span>
<span style="display: block; height: 30px; overflow: hidden; font-size: 23px; line-height: 30px"><span class="m-total-roll" style="display: block"><span style="display: block; height: 30px">146</span><span style="display: block; height: 30px">224</span></span></span>
</div>
<button type="button" class="tap" style="margin-left: auto; width: 104px; height: 42px; border: 0; border-radius: 21px; background: #FFFFFF; color: #111111; font-family: inherit; font-size: 15px; font-weight: 600; letter-spacing: 0.08em; padding: 0; cursor: pointer">去结算</button>
</div>

%(layer)s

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
""" % {"title": title, "css": css, "layer": layer, "sans": SANS, "serif": SERIF, "cats": cats,
       "s1": section("招牌", "SIGNATURE"), "rows1": rows1, "s2": section("经典", "CLASSICS"), "rows2": rows2}


io.open(OUT + "/R3_Menu.dc.html", "w", encoding="utf-8").write(page("第三轮：客人端酒单页", "", ""))
io.open(OUT + "/R3_Motion.dc.html", "w", encoding="utf-8").write(page("第三轮：加购动效", MOTION_CSS, MOTION_LAYER))
print("ok")
