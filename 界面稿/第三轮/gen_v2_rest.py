# -*- coding: utf-8 -*-
"""美化版其余十三张手机画板（按手工那三张的水平重做，不再是换色）。
零件沿用 gen_v2.py，所以先把它跑一遍（会顺带重新生成它那三张，内容不变）。
用法：python3 gen_v2_rest.py <画板文件夹>
"""
import io
import os
import random
import sys

exec(io.open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "gen_v2.py"), encoding="utf-8").read())

IMG["sour"] = ("/_blob/27d7cc8cb701c251e71fb4cfcf17afcc", "50% 68%")
IMG["espresso"] = ("/_blob/1a53dbb1331a62e852935950a8285644", "50% 52%")
LINE = "0.5px solid rgba(255, 255, 255, 0.08)"
SHADES = ["#F3F3F5", "#C4C6CD", "#9A9CA5", "#74767E", "#55575E", "#3D3E44"]


def thumb(key, size, radius=10):
    src, pos = IMG[key]
    return (f'<img src="{src}" alt="" style="width: {size}px; height: {size}px; flex: none; object-fit: cover; object-position: {pos}; '
            f'border-radius: {radius}px; background: #111111; display: block">')


def card(inner, mt=12, pad="16px 18px"):
    return f'<div style="margin-top: {mt}px; border-radius: 20px; {CARD}; padding: {pad}">{inner}</div>\n'


def label(text, mt=0):
    return f'<div style="margin-top: {mt}px; font-size: 12px; line-height: 16px; letter-spacing: 0.12em; color: {MUTE}">{text}</div>'


def kv(k, v, h=44, top=False):
    border = f"border-top: {LINE}; " if top else ""
    return f'<div style="{border}height: {h}px; display: flex; align-items: center; font-size: 15px; color: {TXT2}"><span>{k}</span><span style="margin-left: auto">{v}</span></div>'


def silver(text, mt=14, h=54):
    return (f'<button type="button" class="tap" style="margin-top: {mt}px; width: 100%; height: {h}px; border: 0; border-radius: {h // 2}px; {SILVER_BTN}; '
            f'font-family: inherit; font-size: 16px; font-weight: 600; letter-spacing: 0.06em; padding: 0; cursor: pointer; '
            f'box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.9), 0 2px 8px rgba(0, 0, 0, 0.35)">{text}</button>\n')


def ghost(text):
    return (f'<button type="button" class="tap" style="flex: none; height: 34px; box-sizing: border-box; padding: 0 16px; border: 1px solid rgba(255, 255, 255, 0.26); '
            f'border-radius: 17px; background: rgba(255, 255, 255, 0.05); color: {TXT}; font-family: inherit; font-size: 13px; cursor: pointer; white-space: nowrap">{text}</button>')


def small_silver(text):
    return (f'<button type="button" class="tap" style="height: 34px; padding: 0 16px; border: 0; border-radius: 17px; {SILVER_BTN}; font-family: inherit; '
            f'font-size: 14px; font-weight: 600; letter-spacing: 0.04em; cursor: pointer">{text}</button>')


def backlink(text):
    return ('<a href="#" class="tap" style="display: flex; align-items: center; gap: 6px"><svg aria-hidden="true" width="7" height="12" viewBox="0 0 7 12" fill="none" '
            f'stroke="rgba(255,255,255,0.6)" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"><path d="M6 1L1 6l5 5"></path></svg>{text}</a>')


def glassbar(left, btn, cls=""):
    c = f' class="{cls}"' if cls else ""
    return (f'<div{c} style="position: absolute; left: 16px; right: 16px; bottom: 28px; height: 60px; box-sizing: border-box; border-radius: 30px; {GLASS}; '
            f'padding: 0 8px 0 22px; display: flex; align-items: center">{left}<button type="button" class="tap" style="margin-left: auto; height: 44px; border: 0; '
            f'border-radius: 22px; {SILVER_BTN}; font-family: inherit; font-size: 15px; font-weight: 600; letter-spacing: 0.08em; padding: 0 24px; cursor: pointer; '
            f'box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.9), 0 2px 8px rgba(0, 0, 0, 0.35)">{btn}</button></div>\n')


def big(n, size=52, small=20):
    return (f'<div style="margin-top: 4px; display: flex; align-items: flex-end"><span style="{SERIF}; font-size: {small}px; line-height: {int(size * 0.72)}px; font-weight: 600; '
            f'color: {TXT2}; margin-right: 5px">¥</span><span style="{SERIF}; font-size: {size}px; line-height: {size + 6}px; font-weight: 600; letter-spacing: -0.01em; {SILVER_TXT}">{n}</span></div>')


def sbar(pct, w="100%"):
    return (f'<div aria-hidden="true" style="width: {w}; height: 3px; border-radius: 2px; background: rgba(255, 255, 255, 0.08)"><div style="width: {pct}%; height: 3px; '
            'border-radius: 2px; background: linear-gradient(90deg, #8A8C95, #F3F3F5)"></div></div>')


MINUS = ('<button type="button" aria-label="减一杯" class="tap" style="width: 30px; height: 30px; box-sizing: border-box; border: 1px solid rgba(255, 255, 255, 0.26); border-radius: 15px; '
         'background: transparent; padding: 0; display: flex; align-items: center; justify-content: center; cursor: pointer"><svg aria-hidden="true" width="12" height="12" '
         'viewBox="0 0 12 12" stroke="#F3F3F5" stroke-width="1.6" stroke-linecap="round"><path d="M2 6h8"></path></svg></button>')
PLUS = ('<button type="button" aria-label="加一杯" class="tap" style="width: 30px; height: 30px; border: 0; border-radius: 15px; background: #F3F3F5; padding: 0; display: flex; '
        'align-items: center; justify-content: center; cursor: pointer"><svg aria-hidden="true" width="12" height="12" viewBox="0 0 12 12" stroke="#0B0B0C" stroke-width="1.8" '
        'stroke-linecap="round"><path d="M2 6h8M6 2v8"></path></svg></button>')
CLOSE = ('<button type="button" aria-label="关闭" class="tap" style="width: 34px; height: 34px; border: 0; border-radius: 17px; background: rgba(255, 255, 255, 0.09); padding: 0; '
         'display: flex; align-items: center; justify-content: center; cursor: pointer"><svg aria-hidden="true" width="12" height="12" viewBox="0 0 12 12" fill="none" '
         'stroke="#F3F3F5" stroke-width="1.6" stroke-linecap="round"><path d="M1.5 1.5l9 9M10.5 1.5l-9 9"></path></svg></button>')


def stepper(q):
    return f'<span style="display: flex; align-items: center">{MINUS}<span style="width: 30px; text-align: center; {SERIF}; font-size: 16px; font-weight: 600">{q}</span>{PLUS}</span>'


def sheet(inner, top=66, peek="桌台"):
    return (f'<div aria-hidden="true" style="position: absolute; left: 14px; right: 14px; top: {top - 44}px; height: 120px; border-radius: 18px 18px 0 0; background: #151517">'
            f'<div style="position: absolute; left: 20px; top: 12px; {SERIF}; font-size: 18px; font-weight: 600; letter-spacing: 0.08em; color: rgba(255, 255, 255, 0.3)">{peek}</div></div>\n'
            f'<section style="position: absolute; left: 0; right: 0; top: {top}px; bottom: 0; background: {SURF}; border-radius: 22px 22px 0 0; '
            f'border-top: 0.5px solid rgba(255, 255, 255, 0.14); overflow: hidden">\n{inner}</section>')


GRAB = '<div aria-hidden="true" style="position: absolute; left: 50%; top: 8px; width: 36px; height: 5px; margin-left: -18px; border-radius: 3px; background: rgba(255, 255, 255, 0.28)"></div>\n'


# ================= 客人端 =================
# ---- 单品面板 ----
def meter(name, n):
    dots = "".join(f'<span style="width: 6px; height: 6px; border-radius: 3px; background: {"#F3F3F5" if i < n else "rgba(255, 255, 255, 0.16)"}"></span>' for i in range(5))
    return f'<div style="flex: 1"><div style="font-size: 11px; line-height: 14px; color: {MUTE}">{name}</div><div style="margin-top: 7px; display: flex; gap: 5px">{dots}</div></div>'


def opt(text, on=False, extra=""):
    if on:
        return (f'<button type="button" class="tap" style="height: 38px; padding: 0 20px; border: 1px solid rgba(255, 255, 255, 0.8); border-radius: 19px; background: rgba(255, 255, 255, 0.12); '
                f'color: #FFFFFF; font-family: inherit; font-size: 14px; font-weight: 600; cursor: pointer">{text}</button>')
    return (f'<button type="button" class="tap" style="height: 38px; padding: 0 16px; border: 1px solid rgba(255, 255, 255, 0.16); border-radius: 19px; background: transparent; '
            f'color: {TXT2}; font-family: inherit; font-size: 14px; cursor: pointer">{text}{extra}</button>')


src, pos = IMG["gt"]
inner = (f'<img src="{src}" alt="金汤力" style="width: 390px; height: 244px; object-fit: cover; object-position: 50% 34%; display: block; background: #111111">\n' + GRAB
         + f'<div style="position: absolute; right: 14px; top: 14px">{CLOSE}</div>\n'
         + '<div style="padding: 20px 22px 0">'
         + f'<div style="display: flex; align-items: center; gap: 10px"><span style="{SERIF}; font-size: 28px; line-height: 36px; font-weight: 600; letter-spacing: 0.06em; color: #FFFFFF">金汤力</span>'
         + f'<span style="height: 20px; padding: 0 8px; border-radius: 10px; background: rgba({RGB[AMBER]}, 0.16); font-size: 11px; line-height: 20px; font-weight: 600; color: {AMBER}">招牌</span></div>'
         + f'<div style="margin-top: 5px; font-size: 11px; line-height: 14px; letter-spacing: 0.22em; color: {MUTE}">GIN &amp; TONIC</div>'
         + f'<div style="margin-top: 10px; display: flex; align-items: center; gap: 8px; font-size: 14px; line-height: 22px; color: {TXT2}">{dot(GREEN, 6)}清爽 · 微苦，伦敦干金酒配汤力水和迷迭香</div>'
         + f'<div style="margin-top: 16px; border-radius: 16px; {CARD}; padding: 12px 16px; display: flex; gap: 14px">{meter("酒感", 3)}{meter("甜度", 2)}{meter("清爽", 4)}</div>'
         + label("冰量", 18) + f'<div style="margin-top: 9px; display: flex; gap: 10px">{opt("正常冰", True)}{opt("少冰")}{opt("去冰")}</div>'
         + label("金酒", 16) + f'<div style="margin-top: 9px; display: flex; gap: 10px">{opt("基础款", True)}{opt("花香款", extra=f" <span style=&quot;color: {MUTE}&quot;>+¥20</span>")}{opt("草本款", extra=f" <span style=&quot;color: {MUTE}&quot;>+¥30</span>")}</div>'
         + '</div>\n'
         + glassbar(f'<span style="{SERIF}; font-weight: 600; line-height: 30px"><span style="font-size: 13px; margin-right: 2px; color: {TXT2}">¥</span><span style="font-size: 26px; {SILVER_TXT}">68</span></span>'
                    f'<span style="margin-left: 18px">{stepper(1)}</span>', "加入购物车"))
write("V2_Sheet.dc.html", "美化版：客人端单品面板", sheet(inner, 84, "拾光小酒馆").replace("&quot;", '"'))


# ---- 确认下单 ----
def crow(key, name, spec, price, q, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    return (f'<div style="{border}height: 92px; display: flex; align-items: center; gap: 14px">{thumb(key, 64, 12)}<div style="flex: 1; min-width: 0">'
            f'<div style="{SERIF}; font-size: 17px; line-height: 22px; font-weight: 600">{name}</div><div style="margin-top: 3px; font-size: 12px; line-height: 16px; color: {MUTE}">{spec}</div>'
            f'<div style="margin-top: 5px; line-height: 20px">{money(price, 16, 11, TXT, 500)}</div></div>{stepper(q)}</div>')


chev = f'<svg aria-hidden="true" width="7" height="12" viewBox="0 0 7 12" fill="none" stroke="{MUTE}" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" style="margin-left: 10px"><path d="M1 1l5 5-5 5"></path></svg>'
body = wrap(band(backlink("酒单"), "确认下单", chip("A3 桌")) + WX + PANEL + '<div style="padding: 0 16px">\n'
            + card(crow("gt", "金汤力", "正常冰 · 基础款", "68", 1) + crow("negroni", "尼格罗尼", "正常冰", "78", 1, True), 14, "2px 16px")
            + card(f'<a href="#" class="tap" style="height: 52px; display: flex; align-items: center; font-size: 15px"><span>备注</span><span style="margin-left: auto; font-size: 14px; color: {MUTE}">口味、忌口，写给调酒师</span>{chev}</a>', 12, "0 16px")
            + card(kv("一共 2 件", money("146", 20, 13)) + f'<div style="border-top: {LINE}; padding: 12px 0 14px; display: flex; align-items: center; gap: 8px; font-size: 13px; line-height: 18px; color: {TXT2}">{dot(AMBER, 6)}付款后吧台马上开始做，做好送到 A3 桌</div>', 12, "2px 16px 0")
            + '</div>\n</div>\n'
            + glassbar(f'<span style="{SERIF}; font-weight: 600; line-height: 30px"><span style="font-size: 13px; margin-right: 2px; color: {TXT2}">¥</span><span style="font-size: 24px; {SILVER_TXT}">146</span></span>'
                       f'<span style="margin-left: 12px; font-size: 13px; color: {MUTE}">2 件</span>', "微信支付"))
write("V2_Cart.dc.html", "美化版：客人端确认下单", body)


# ---- 付款成功 ----
def step(color, text, state):
    if state == "done":
        d = f'<span style="width: 20px; height: 20px; border-radius: 10px; background: {color}; display: flex; align-items: center; justify-content: center"><svg aria-hidden="true" width="10" height="10" viewBox="0 0 24 24" fill="none" stroke="#0B0B0C" stroke-width="4" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12.5l4.5 4.5L19 7.5"></path></svg></span>'
        tc = TXT
    elif state == "now":
        d = f'<span style="width: 20px; height: 20px; border-radius: 10px; background: rgba({RGB[color]}, 0.22); display: flex; align-items: center; justify-content: center"><span style="width: 8px; height: 8px; border-radius: 4px; background: {color}"></span></span>'
        tc = TXT
    else:
        d = '<span style="width: 20px; height: 20px; box-sizing: border-box; border-radius: 10px; border: 1.5px solid rgba(255, 255, 255, 0.2)"></span>'
        tc = MUTE
    return f'<div style="display: flex; flex-direction: column; align-items: center; gap: 8px; width: 64px">{d}<span style="font-size: 12px; line-height: 16px; color: {tc}; white-space: nowrap">{text}</span></div>'


def link_line(on):
    return f'<span aria-hidden="true" style="flex: 1; height: 2px; margin-top: 9px; border-radius: 1px; background: {"linear-gradient(90deg, " + GREEN + ", " + AMBER + ")" if on else "rgba(255, 255, 255, 0.12)"}"></span>'


def line(name, q, amount):
    return f'<div style="height: 40px; display: flex; align-items: center; font-size: 14px; color: {TXT2}"><span>{name}</span><span style="margin-left: 8px; color: {MUTE}">× {q}</span><span style="margin-left: auto">{money(amount, 15, 11, TXT, 500)}</span></div>'


body = wrap(band("拾光小酒馆", "已下单", chip("A3 桌")) + WX + PANEL + '<div style="padding: 30px 16px 0">\n'
            + f'<div style="display: flex; align-items: center; gap: 16px; padding: 0 6px"><span aria-hidden="true" style="width: 60px; height: 60px; flex: none; border-radius: 30px; background: rgba({RGB[GREEN]}, 0.16); '
              f'border: 0.5px solid rgba({RGB[GREEN]}, 0.5); display: flex; align-items: center; justify-content: center"><svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="{GREEN}" stroke-width="2.4" '
              f'stroke-linecap="round" stroke-linejoin="round"><path d="M5 12.5l4.5 4.5L19 7.5"></path></svg></span><div><div style="{SERIF}; font-size: 26px; line-height: 34px; font-weight: 600; letter-spacing: 0.06em; color: #FFFFFF">付款成功</div>'
              f'<div style="margin-top: 2px; font-size: 14px; line-height: 20px; color: {TXT2}">调酒师已经收到你的单</div></div></div>\n'
            + card(f'<div style="display: flex; align-items: flex-start">{step(GREEN, "已付款", "done")}{link_line(True)}{step(AMBER, "调酒中", "now")}{link_line(False)}{step(MUTE, "送到 A3", "todo")}</div>', 22, "18px 14px 16px")
            + card(line("金汤力", "1", "68") + line("尼格罗尼", "1", "78") + kv('<span style="color: #FFFFFF">实付</span>', money("146", 20, 13), 52, True)
                   + f'<div style="border-top: {LINE}; padding: 10px 0 12px; font-size: 12px; line-height: 22px; color: {MUTE}"><div style="display: flex"><span>下单时间</span><span style="margin-left: auto">今天 21:42</span></div>'
                     '<div style="display: flex"><span>单号尾号</span><span style="margin-left: auto">0316</span></div></div>', 12, "4px 16px 0")
            + '<div style="padding: 0 2px">' + silver("继续点酒", 18)
            + f'<a href="#" class="tap" style="margin-top: 16px; display: block; text-align: center; font-size: 14px; line-height: 20px; color: {TXT2}; text-decoration: underline; text-underline-offset: 4px">看我的存酒</a></div>\n'
            + '</div>\n</div>\n')
write("V2_Paid.dc.html", "美化版：客人端付款成功", body)


# ---- 存酒用的酒瓶 ----
def bottle(pct):
    fill = int(46 * pct / 100)
    return (f'<span aria-hidden="true" style="position: relative; width: 30px; height: 64px; flex: none; display: block"><span style="position: absolute; left: 10px; top: 0; width: 10px; height: 14px; '
            f'border-radius: 2px 2px 0 0; border: 1px solid rgba(255, 255, 255, 0.4); border-bottom: 0"></span><span style="position: absolute; left: 0; top: 14px; width: 30px; height: 50px; box-sizing: border-box; '
            f'border-radius: 8px 8px 6px 6px; border: 1px solid rgba(255, 255, 255, 0.4); overflow: hidden"><span style="position: absolute; left: 0; right: 0; bottom: 0; height: {fill}px; '
            f'background: linear-gradient(180deg, #D9DBE1, #8A8C95)"></span></span></span>')


def due(text, warn=False):
    c = RED if warn else GREEN
    return f'<span style="display: flex; align-items: center; gap: 7px; font-size: 12px; line-height: 16px; color: {c if warn else TXT2}">{dot(c, 6)}{text}</span>'


tabs3 = ('<span style="display: flex; align-items: center; gap: 12px"><a href="#" class="tap">酒单</a><span aria-hidden="true" style="width: 1px; height: 12px; background: rgba(255, 255, 255, 0.28)"></span>'
         '<a href="#" class="tap" style="font-weight: 600; color: #FFFFFF">存酒</a></span>')


def wcard(name, left, pct, d, warn=False):
    return card(f'<div style="display: flex; align-items: center; gap: 16px">{bottle(pct)}<div style="flex: 1; min-width: 0"><div style="{SERIF}; font-size: 19px; line-height: 26px; font-weight: 600; color: #FFFFFF">{name}</div>'
                f'<div style="margin-top: 2px; font-size: 13px; line-height: 18px; color: {TXT2}">{left}</div><div style="margin-top: 8px">{due(d, warn)}</div></div>{ghost("给店员看")}</div>', 12, "16px 16px 16px 20px")


body = wrap(band(tabs3, "我的存酒", chip("2 瓶")) + WX + PANEL + '<div style="padding: 2px 16px 0">\n'
            + wcard("麦卡伦 12 年", "剩约半瓶", 50, "12 月 12 日到期") + wcard("野格", "剩约三分之一", 33, "3 天后到期", True)
            + f'<div style="margin-top: 16px; padding: 0 6px; font-size: 13px; line-height: 20px; color: {MUTE}">到店报手机号，或者把这一页给店员看，就能取酒。</div>\n</div>\n</div>\n')
write("V2_MyWine.dc.html", "美化版：客人端我的存酒", body)

# ---- 加购动效 ----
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
TAPDOT = ('<span aria-hidden="true" class="%s" style="position: absolute; left: 50%%; top: 50%%; width: 44px; height: 44px; margin: -22px 0 0 -22px; box-sizing: border-box; border-radius: 22px; '
          'background: rgba(160, 160, 160, 0.42); border: 1px solid rgba(255, 255, 255, 0.75); opacity: 0; pointer-events: none"></span>')
of_row = row("oldfashioned", "古典", "OLD FASHIONED", AMBER, "浓烈 · 橙香", "78")
of_row = of_row.replace('class="tap" style="width: 62px', 'class="tap m-press" style="position: relative; width: 62px').replace("选规格</button>", "选规格" + (TAPDOT % "m-tap1") + "</button>")
m_rows = (sec("招牌", "SIGNATURE") + row("gt", "金汤力", "GIN &amp; TONIC", GREEN, "清爽 · 微苦", "68") + row("negroni", "尼格罗尼", "NEGRONI", RED, "苦甜 · 草本", "78") + of_row
          + row("clover", "三叶草俱乐部", "CLOVER CLUB", VIOLET, "果香 · 绵密", "72", True) + sec("经典", "CLASSICS") + row("mojito", "莫吉托", "MOJITO", GREEN, "清爽 · 薄荷", "62")
          + row("highball", "威士忌嗨棒", "HIGHBALL", BLUE, "清爽 · 气泡", "58"))
m_cart = (f'<div class="m-bar" style="position: absolute; left: 16px; right: 16px; bottom: 28px; height: 60px; box-sizing: border-box; border-radius: 30px; {GLASS}; padding: 0 8px 0 22px; display: flex; align-items: center">'
          '<span style="position: relative; width: 28px; height: 28px; display: block"><svg aria-hidden="true" width="28" height="28" viewBox="0 0 28 28" fill="none" stroke="#FFFFFF" stroke-width="1.5" '
          'stroke-linejoin="round"><path d="M6 10h16l-1.2 13H7.2L6 10z"></path><path d="M10.5 12.5V8.2a3.5 3.5 0 0 1 7 0v4.3" stroke-linecap="round"></path></svg>'
          f'<span class="m-badge" style="position: absolute; right: -7px; top: -4px; width: 16px; height: 16px; border-radius: 8px; background: {RED}; color: #0B0B0C; font-size: 10px; line-height: 16px; '
          'font-weight: 700; text-align: center; overflow: hidden"><span class="m-badge-roll" style="display: block"><span style="display: block; height: 16px">2</span><span style="display: block; height: 16px">3</span></span></span></span>'
          f'<span style="margin-left: 20px; display: flex; align-items: flex-end; {SERIF}; font-weight: 600"><span style="font-size: 13px; line-height: 26px; margin-right: 2px; color: {TXT2}">¥</span>'
          '<span style="display: block; height: 30px; overflow: hidden; font-size: 24px; line-height: 30px; color: #FFFFFF"><span class="m-total-roll" style="display: block"><span style="display: block; height: 30px">146</span>'
          '<span style="display: block; height: 30px">224</span></span></span></span>'
          f'<span style="margin-left: auto; width: 108px; height: 44px; border-radius: 22px; {SILVER_BTN}; font-size: 15px; line-height: 44px; font-weight: 600; letter-spacing: 0.08em; text-align: center">去结算</span></div>\n')
osrc, opos = IMG["oldfashioned"]
m_layer = ('<div aria-hidden="true" class="m-dim" style="position: absolute; left: 0; top: 0; width: 390px; height: 844px; background: rgba(0, 0, 0, 0.5); opacity: 0; pointer-events: none"></div>\n'
           f'<section aria-hidden="true" class="m-sheet" style="position: absolute; left: 0; right: 0; bottom: 0; height: 496px; background: {SURF}; border-radius: 22px 22px 0 0; border-top: 0.5px solid rgba(255, 255, 255, 0.14); '
           'overflow: hidden; transform: translateY(104%); pointer-events: none">'
           f'<img src="{osrc}" alt="" style="width: 390px; height: 250px; object-fit: cover; object-position: 50% 58%; display: block; background: #111111">' + GRAB
           + f'<div style="padding: 20px 22px 0"><div style="{SERIF}; font-size: 26px; line-height: 34px; font-weight: 600; letter-spacing: 0.06em; color: #FFFFFF">古典</div>'
           + f'<div style="margin-top: 5px; font-size: 11px; line-height: 14px; letter-spacing: 0.22em; color: {MUTE}">OLD FASHIONED</div>'
           + f'<div style="margin-top: 10px; display: flex; align-items: center; gap: 8px; font-size: 14px; line-height: 22px; color: {TXT2}">{dot(AMBER, 6)}浓烈 · 橙香，波本威士忌加苦精</div></div>'
           + f'<div style="position: absolute; left: 22px; right: 20px; bottom: 34px; height: 48px; display: flex; align-items: center"><span style="{SERIF}; font-weight: 600"><span style="font-size: 14px; margin-right: 2px; color: {TXT2}">¥</span>'
           + f'<span style="font-size: 28px; {SILVER_TXT}">78</span></span><div class="m-add" style="position: relative; margin-left: auto; width: 150px; height: 48px; border-radius: 24px; {SILVER_BTN}; font-size: 15px; line-height: 48px; '
           + 'font-weight: 600; letter-spacing: 0.06em; text-align: center">加入购物车' + (TAPDOT % "m-tap2") + '</div></div></section>\n'
           + f'<div aria-hidden="true" class="m-flyx" style="position: absolute; left: 275px; top: 766px; width: 40px; height: 40px; opacity: 0; pointer-events: none"><img class="m-flyy" src="{osrc}" alt="" '
             'style="width: 40px; height: 40px; border-radius: 20px; object-fit: cover; object-position: 50% 58%; display: block; box-shadow: 0 6px 16px rgba(0, 0, 0, 0.5)"></div>\n')
m_page = (f'<div class="m-page" style="position: absolute; left: 0; top: 0; width: 390px; height: 844px; background: {BG}; overflow: hidden">\n' + band(tabs2, "拾光小酒馆", chip("A3 桌")) + WX + PANEL
          + f'<nav style="position: absolute; left: 0; top: 0; bottom: 0; width: 84px; box-sizing: border-box; border-right: 0.5px solid {HAIR}; padding-top: 8px; display: flex; flex-direction: column">\n' + cats
          + '</nav>\n<main style="position: absolute; left: 84px; right: 0; top: 0; bottom: 0; box-sizing: border-box; padding: 2px 16px 0; overflow: hidden">\n' + m_rows + '</main>\n</div>\n</div>\n')
html = (HEAD % ("美化版：加购动效", "#000000", TXT, SANS)).replace("</style>", MOTION_CSS + "\n</style>") + m_page + m_cart + m_layer + TAIL
io.open(OUT + "/V2_Motion.dc.html", "w", encoding="utf-8").write(html)

# ================= 服务员端 =================
STAFF = ["桌台", "存酒", "交班", "我的"]


# ---- 点单 ----
def orow(key, name, price, q=0):
    ctl = stepper(q) if q else PLUS
    return (f'<div style="height: 68px; display: flex; align-items: center; gap: 12px">{thumb(key, 48)}<div style="flex: 1; min-width: 0"><div style="{SERIF}; font-size: 16px; line-height: 22px; font-weight: 600; '
            f'white-space: nowrap; color: {"#FFFFFF" if q else TXT}">{name}</div><div style="margin-top: 2px; line-height: 18px">{money(price, 14, 11, TXT2, 500)}</div></div>{ctl}</div>\n')


def sec2(cn, en):
    return (f'<div style="height: 46px; display: flex; align-items: center; gap: 10px"><span style="{SERIF}; font-size: 16px; line-height: 22px; font-weight: 600; letter-spacing: 0.06em">{cn}</span>'
            f'<span style="font-size: 10px; line-height: 14px; letter-spacing: 0.22em; color: {MUTE}">{en}</span></div>\n')


orows = (sec2("招牌", "SIGNATURE") + orow("gt", "金汤力", "68", 1) + orow("negroni", "尼格罗尼", "78") + orow("oldfashioned", "古典", "78", 2) + orow("clover", "三叶草俱乐部", "72")
         + sec2("经典", "CLASSICS") + orow("mojito", "莫吉托", "62") + orow("highball", "威士忌嗨棒", "58") + orow("sour", "威士忌酸", "68") + orow("espresso", "浓缩马天尼", "72"))
title = f'A3<span style="margin-left: 12px; {SANS}; font-size: 13px; font-weight: 400; letter-spacing: 0; color: rgba(255, 255, 255, 0.6)">2 人 · 1 小时 12 分</span>'
body = wrap(band(backlink("桌台"), title, chip("已点 ¥386")) + PANEL
            + f'<nav style="position: absolute; left: 0; top: 0; bottom: 0; width: 84px; box-sizing: border-box; border-right: 0.5px solid {HAIR}; padding-top: 4px; display: flex; flex-direction: column">\n' + cats
            + '</nav>\n<main style="position: absolute; left: 84px; right: 0; top: 0; bottom: 0; box-sizing: border-box; padding: 0 16px; overflow: hidden">\n' + orows + '</main>\n</div>\n'
            + glassbar(f'<span style="{SERIF}; font-weight: 600; line-height: 30px"><span style="font-size: 13px; margin-right: 2px; color: {TXT2}">¥</span><span style="font-size: 24px; {SILVER_TXT}">224</span></span>'
                       f'<span style="margin-left: 12px; font-size: 13px; color: {MUTE}">本次 3 杯</span>', "下单"))
write("V2_StaffOrder.dc.html", "美化版：服务员端点单", body)


# ---- 结账 ----
def method(color, name, sub="", last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    s = f'<span style="margin-left: 10px; font-size: 13px; color: {MUTE}">{sub}</span>' if sub else ""
    return f'<a href="#" class="tap" style="{border}height: 54px; display: flex; align-items: center; gap: 10px; font-size: 16px">{dot(color)}<span>{name}</span>{s}<span style="margin-left: auto; display: flex">{chev}</span></a>'


def sheet_top(link):
    return (f'<div style="margin-top: 26px; display: flex; align-items: center; justify-content: space-between">{CLOSE}<a href="#" class="tap" style="font-size: 14px; line-height: 20px; color: {TXT2}; '
            f'text-decoration: underline; text-underline-offset: 4px">{link}</a></div>\n')


pay_btn = (f'<button type="button" class="tap" style="margin-top: 16px; width: 100%; height: 58px; border: 0; border-radius: 29px; {SILVER_BTN}; font-family: inherit; font-size: 17px; font-weight: 600; letter-spacing: 0.06em; '
           f'padding: 0; cursor: pointer; display: flex; align-items: center; justify-content: center; gap: 12px; box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.9), 0 2px 8px rgba(0, 0, 0, 0.35)">出收款码'
           f'<span style="display: flex; align-items: center; gap: 6px; font-size: 13px; font-weight: 500; letter-spacing: 0">{dot("#1FA35B", 7)}微信{dot("#2F6FE0", 7)}支付宝</span></button>\n')
inner = (GRAB + '<div style="padding: 0 16px">\n<div style="padding: 0 6px">' + sheet_top("打折 · 抹零")
         + f'<div style="margin-top: 22px; font-size: 13px; line-height: 18px; letter-spacing: 0.1em; color: {MUTE}">A3 桌 · 应收</div>' + big("386", 72, 26) + '</div>\n'
         + card(line("金汤力", "2", "136") + line("古典", "2", "156") + line("三叶草俱乐部", "1", "72") + line("盐烤坚果", "1", "22"), 14, "6px 16px")
         + pay_btn
         + card(method(AMBER, "现金") + method(VIOLET, "团购券") + method(MUTE, "登记存酒", "没喝完的酒", True), 14, "0 16px")
         + '</div>\n')
write("V2_StaffPay.dc.html", "美化版：服务员端结账", sheet(inner))


# ---- 出收款码 ----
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
    return f'<svg role="img" aria-label="收款码（示意）" width="{px}" height="{px}" viewBox="0 0 {px} {px}" fill="#111111" shape-rendering="crispEdges">{rects}</svg>'


inner = (GRAB + '<div style="padding: 0 22px">\n' + sheet_top("换个收款方式")
         + f'<div style="margin-top: 20px; text-align: center; font-size: 13px; line-height: 18px; letter-spacing: 0.1em; color: {MUTE}">A3 桌 · 应收</div>'
         + f'<div style="margin-top: 2px; display: flex; justify-content: center; align-items: flex-end"><span style="{SERIF}; font-size: 20px; line-height: 40px; font-weight: 600; color: {TXT2}; margin-right: 5px">¥</span>'
         + f'<span style="{SERIF}; font-size: 54px; line-height: 60px; font-weight: 600; {SILVER_TXT}">386</span></div>'
         + f'<div style="margin: 20px auto 0; width: 252px; height: 252px; border-radius: 24px; background: #FFFFFF; display: flex; align-items: center; justify-content: center; box-shadow: 0 16px 40px rgba(0, 0, 0, 0.5)">{fake_qr()}</div>'
         + f'<div style="margin-top: 22px; display: flex; justify-content: center; gap: 18px; font-size: 14px; color: {TXT2}"><span style="display: flex; align-items: center; gap: 7px">{dot(GREEN)}微信</span>'
         + f'<span style="display: flex; align-items: center; gap: 7px">{dot(BLUE)}支付宝</span></div>'
         + '<div style="margin-top: 12px; text-align: center; font-size: 17px; line-height: 24px; font-weight: 600; color: #FFFFFF">请客人扫这个码</div>'
         + f'<div style="margin: 14px auto 0; width: 244px; height: 40px; border-radius: 20px; background: rgba({RGB[AMBER]}, 0.12); border: 0.5px solid rgba({RGB[AMBER]}, 0.4); display: flex; align-items: center; '
         + f'justify-content: center; gap: 8px; font-size: 13px; color: {AMBER}">{dot(AMBER, 7)}等待付款，到账后这一桌自动结清</div>'
         + '</div>\n')
write("V2_StaffQR.dc.html", "美化版：服务员端出收款码", sheet(inner))


# ---- 存酒 ----
def srow(name, who, state, pct, warn=False, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    c = RED if warn else MUTE
    return (f'<div style="{border}height: 86px; display: flex; align-items: center; gap: 14px">{bottle(pct)}<div style="flex: 1; min-width: 0"><div style="{SERIF}; font-size: 17px; line-height: 22px; font-weight: 600; color: #FFFFFF">{name}</div>'
            f'<div style="margin-top: 3px; font-size: 13px; line-height: 18px; color: {TXT2}">{who}</div><div style="margin-top: 3px; display: flex; align-items: center; gap: 6px; font-size: 12px; line-height: 16px; color: {c}">'
            f'{dot(RED, 6) if warn else ""}{state}</div></div>{ghost("取酒")}</div>')


search = (f'<div style="margin-top: 14px; height: 46px; box-sizing: border-box; border-radius: 23px; background: rgba(255, 255, 255, 0.06); border: 0.5px solid {HAIR}; display: flex; align-items: center; padding: 0 18px; '
          f'gap: 10px; font-size: 14px; color: {MUTE}"><svg aria-hidden="true" width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="{MUTE}" stroke-width="1.5" stroke-linecap="round"><circle cx="7" cy="7" r="5"></circle>'
          '<path d="M11 11l3.5 3.5"></path></svg>手机号后四位或姓名</div>\n')
body = wrap(band("拾光小酒馆", "存酒", small_silver("登记存酒")) + PANEL + '<div style="padding: 0 16px">\n' + search
            + f'<div style="margin-top: 16px; padding: 0 6px; display: flex; align-items: center; gap: 14px">{label("寄存中 18 瓶")}<span style="display: flex; align-items: center; gap: 6px; font-size: 12px; color: {RED}">{dot(RED, 6)}2 瓶快到期</span></div>'
            + card(srow("麦卡伦 12 年", "王先生 · 尾号 6621", "剩约半瓶 · 12 月 12 日到期", 50) + srow("野格", "王先生 · 尾号 6621", "剩约三分之一 · 3 天后到期", 33, True)
                   + srow("百龄坛 12 年", "李女士 · 尾号 0935", "剩约大半瓶 · 12 月 20 日到期", 72) + srow("添加利金酒", "陈先生 · 尾号 4410", "剩约四分之一 · 5 天后到期", 25, True)
                   + srow("山崎 12 年", "赵先生 · 尾号 7788", "整瓶没开 · 12 月 28 日到期", 100, False, True), 10, "0 16px 0 18px")
            + '</div>\n</div>\n' + nav(STAFF, "存酒"))
write("V2_StaffWine.dc.html", "美化版：服务员端存酒", body)

# ---- 交班 ----
hero = card(label("这一班收了") + big("6,280", 52, 20)
            + f'<div style="margin-top: 12px; display: flex; gap: 3px">{seg(63, GREEN)}{seg(24, BLUE)}{seg(10, AMBER)}{seg(3, VIOLET)}</div>'
            + f'<div style="margin-top: 10px; display: grid; grid-template-columns: 1fr 1fr; column-gap: 24px">{legend(GREEN, "微信", "3,960")}{legend(BLUE, "支付宝", "1,480")}{legend(AMBER, "现金", "620")}{legend(VIOLET, "团购券", "220")}</div>', 14, "16px 18px 10px")
cash = card(label("钱箱里的现金") + f'<div style="margin-top: 4px">' + kv("开班备用金", money("500", 15, 11, TXT, 500), 40) + kv("现金收入", money("620", 15, 11, TXT, 500), 40)
            + kv(f'现金支出<span style="margin-left: 8px; font-size: 12px; color: {MUTE}">买冰块</span>', f'<span style="{SERIF}; font-size: 15px; font-weight: 500; color: {RED}">− ¥80</span>', 40)
            + kv('<span style="color: #FFFFFF">应该有</span>', money("1,040", 22, 13), 52, True) + '</div>', 12, "16px 18px 4px")
body = wrap(band("11月29日 · 小周", "交班", chip(dot(GREEN, 6, True) + "18:00 开班")) + PANEL + '<div style="padding: 0 16px">\n' + hero + cash
            + '<div style="padding: 0 2px">' + silver("确认交班", 14)
            + f'<div style="margin-top: 10px; text-align: center; font-size: 12px; line-height: 18px; color: {MUTE}">交班后这一班就锁定，只有老板能改。</div></div>\n'
            + '</div>\n</div>\n' + nav(STAFF, "交班"))
write("V2_StaffShift.dc.html", "美化版：服务员端交班", body)

# ================= 老板端 =================
BOSS = ["今天", "记账", "业绩", "我的"]


# ---- 记账 ----
def crow2(i, name, sub, amount, pct, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    return (f'<div style="{border}height: 46px; display: flex; align-items: center; gap: 10px">{dot(SHADES[i], 8)}<span style="font-size: 15px">{name}</span><span style="font-size: 12px; color: {MUTE}">{sub}</span>'
            f'<span style="margin-left: auto">{money(amount, 16, 11, TXT, 500)}</span><span style="width: 36px; text-align: right; font-size: 12px; color: {MUTE}">{pct}%</span></div>')


costs = [("工资", "每月固定", "36,000", 41), ("房租", "每月固定", "30,000", 34), ("进货", "12 笔", "15,200", 17), ("水电", "每月固定", "3,800", 4), ("零散", "9 笔", "1,600", 2), ("手续费", "自动记", "1,200", 2)]
segs = "".join(f'<div style="flex: {p}; min-width: 5px; height: 8px; border-radius: 4px; background: {SHADES[i]}"></div>' for i, (_, _, _, p) in enumerate(costs))
hero = card(label("这个月还剩") + big("38,600", 52, 20)
            + f'<div style="margin-top: 14px; border-top: {LINE}; padding-top: 12px; display: flex"><div style="flex: 1"><div style="display: flex; align-items: center; gap: 7px; font-size: 12px; color: {MUTE}">{dot(GREEN)}收进来</div>'
            + f'<div style="margin-top: 4px">{money("126,400", 20, 12)}</div></div><div style="flex: 1"><div style="display: flex; align-items: center; gap: 7px; font-size: 12px; color: {MUTE}">{dot(RED)}花出去</div>'
            + f'<div style="margin-top: 4px">{money("87,800", 20, 12)}</div></div></div>', 14, "16px 18px")
where = card(label("花在哪了") + f'<div style="margin-top: 12px; display: flex; gap: 3px">{segs}</div><div style="margin-top: 6px">'
             + "".join(crow2(i, n, s, a, p, i == len(costs) - 1) for i, (n, s, a, p) in enumerate(costs)) + '</div>', 12, "16px 18px 2px")
body = wrap(band("2026 年 11 月", "记账", small_silver("记一笔")) + PANEL + '<div style="padding: 0 16px">\n' + hero + where + '</div>\n</div>\n' + nav(BOSS, "记账"))
write("V2_BossLedger.dc.html", "美化版：老板端记账", body)


# ---- 业绩 ----
def prow(rank, initial, name, sub, amount, pct, tail, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    return (f'<div style="{border}padding: 14px 0 13px"><div style="display: flex; align-items: center"><span style="width: 18px; {SERIF}; font-size: 14px; font-weight: 600; color: {MUTE}">{rank}</span>'
            f'<span aria-hidden="true" style="width: 40px; height: 40px; flex: none; border-radius: 20px; background: rgba(255, 255, 255, 0.07); border: 0.5px solid {HAIR}; display: flex; align-items: center; justify-content: center; '
            f'{SERIF}; font-size: 16px; font-weight: 600">{initial}</span><div style="margin-left: 12px"><div style="font-size: 16px; line-height: 22px; font-weight: 600; color: #FFFFFF">{name}</div>'
            f'<div style="font-size: 12px; line-height: 16px; color: {MUTE}">{sub}</div></div><span style="margin-left: auto">{money(amount, 20, 13)}</span></div>'
            f'<div style="margin: 11px 0 0 70px">{sbar(pct)}</div><div style="margin: 7px 0 0 70px; font-size: 12px; line-height: 16px; color: {MUTE}">{tail}</div></div>')


period = (f'<div style="margin-top: 14px; display: flex; align-items: center; padding: 0 6px; font-size: 13px"><span style="letter-spacing: 0.12em; font-size: 12px; color: {MUTE}">谁卖了多少</span>'
          f'<span style="margin-left: auto; display: flex; gap: 14px"><a href="#" class="tap" style="font-weight: 600; color: #FFFFFF">今天</a><a href="#" class="tap" style="color: {MUTE}">本周</a><a href="#" class="tap" style="color: {MUTE}">本月</a></span></div>')
body = wrap(band("11月29日 周日", "业绩", "") + PANEL + '<div style="padding: 0 16px">\n'
            + f'<div style="margin-top: 14px; display: flex; gap: 12px">{mini(GREEN, "今天卖了", "6,280")}{mini(TXT2, "今天提成", "250")}</div>\n' + period
            + card(prow(1, "周", "小周", "20 单", "2,860", 100, f'提成 <span style="color: {TXT}">¥143</span>') + prow(2, "杰", "阿杰", "13 单", "2,140", 75, f'提成 <span style="color: {TXT}">¥107</span>')
                   + prow(3, "码", "客人扫码", "9 单", "1,280", 45, "不算个人业绩，没有提成", True), 10, "2px 18px")
            + card(label("提成怎么算") + f'<div style="margin-top: 2px">' + kv("酒水", f'<span style="color: {TXT}">卖出金额的 5%</span>', 38) + kv("指定酒款", f'<span style="color: {TXT}">每瓶固定 ¥30</span>', 38)
                   + kv("退款", f'<span style="color: {TXT}">从原来的店员扣回</span>', 38) + '</div>', 12, "14px 18px 6px")
            + '</div>\n</div>\n' + nav(BOSS, "业绩"))
write("V2_BossStaff.dc.html", "美化版：老板端业绩", body)

# ---- 功能开通 ----
GLYPH = {
    "存酒取酒": "M10 3h4v4l2 3v10a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1V10l2-3z",
    "业绩和提成": "M5 20v-8M12 20V5M19 20v-6",
    "记账": "M6 4h11a1 1 0 0 1 1 1v15H7a1 1 0 0 1-1-1zM9 9h6M9 13h6",
    "每日经营小结": "M4 17l5-6 4 3 7-9",
    "出品数量统计": "M6 4h12l-2 8a4 4 0 0 1-8 0zM12 16v4M9 20h6",
    "预设优惠": "M6 18L18 6M8 7.5a1.5 1.5 0 1 0 .01 0M16 15.5a1.5 1.5 0 1 0 .01 0",
}


def mrow(name, desc, right, on, last=False):
    border = "" if last else f"border-bottom: {LINE}; "
    stroke = "#F3F3F5" if on else MUTE
    return (f'<div style="{border}height: 68px; display: flex; align-items: center; gap: 14px"><span aria-hidden="true" style="width: 40px; height: 40px; flex: none; border-radius: 12px; background: rgba(255, 255, 255, 0.07); '
            f'border: 0.5px solid {HAIR}; display: flex; align-items: center; justify-content: center"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="{stroke}" stroke-width="1.6" stroke-linecap="round" '
            f'stroke-linejoin="round"><path d="{GLYPH[name]}"></path></svg></span><div style="flex: 1; min-width: 0"><div style="font-size: 16px; line-height: 22px; font-weight: 600; color: {"#FFFFFF" if on else TXT}">{name}</div>'
            f'<div style="margin-top: 2px; font-size: 12px; line-height: 16px; color: {MUTE}; white-space: nowrap; overflow: hidden; text-overflow: ellipsis">{desc}</div></div>{right}</div>')


opened = f'<span style="display: flex; align-items: center; gap: 6px; font-size: 12px; color: {TXT2}; white-space: nowrap">{dot(GREEN, 6)}已开通</span>'
body = wrap(band("拾光小酒馆", "功能", chip("基础版 · 免费")) + PANEL + '<div style="padding: 0 16px">\n'
            + f'<div style="margin-top: 18px; padding: 0 6px">{label("已经开通 · 用到 2027 年 11 月")}</div>'
            + card(mrow("存酒取酒", "帮客人存酒、取酒，快到期会提醒", opened, True) + mrow("业绩和提成", "每个店员卖了多少、该拿多少", opened, True)
                   + mrow("记账", "房租、工资、进货记清楚", opened, True, True), 8, "0 16px")
            + f'<div style="margin-top: 18px; padding: 0 6px">{label("还可以开通")}</div>'
            + card(mrow("每日经营小结", "每天一句话，告诉你生意怎么样", ghost("¥50 / 年"), False) + mrow("出品数量统计", "每款酒今天出了多少杯", ghost("¥50 / 年"), False)
                   + mrow("预设优惠", "结账时点一下就打折", ghost("¥50 / 年"), False, True), 8, "0 16px")
            + '</div>\n</div>\n' + nav(BOSS, "我的"))
write("V2_BossModules.dc.html", "美化版：老板端功能开通", body)
print("v2 rest ok")
