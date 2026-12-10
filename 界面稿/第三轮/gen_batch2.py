# -*- coding: utf-8 -*-
"""第二批八张画板：客人端（确认下单、付款成功、我的存酒）、服务员端（出收款码、存酒、交班）、老板端（业绩、功能开通）。
外壳和零件沿用 gen_staff_boss.py，所以先把它跑一遍（会顺带重新生成它那五张，内容不变）。
用法：python3 gen_batch2.py <画板文件夹>
"""
import io
import os
import random
import sys

exec(io.open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "gen_staff_boss.py"), encoding="utf-8").read())

INK2 = "#4A4A4A"
WX = """<div aria-hidden="true" style="position: absolute; right: 12px; top: 50px; width: 87px; height: 32px; box-sizing: border-box; border: 0.5px solid rgba(255, 255, 255, 0.3); border-radius: 16px; background: rgba(255, 255, 255, 0.06); display: flex; align-items: center; justify-content: space-evenly">
<svg width="18" height="6" viewBox="0 0 18 6" fill="#FFFFFF"><circle cx="2.5" cy="3" r="1.6"></circle><circle cx="9" cy="3" r="2.2"></circle><circle cx="15.5" cy="3" r="1.6"></circle></svg>
<span style="width: 0.5px; height: 18px; background: rgba(255, 255, 255, 0.3)"></span>
<svg width="18" height="18" viewBox="0 0 18 18" fill="none" stroke="#FFFFFF" stroke-width="2"><circle cx="9" cy="9" r="6.5"></circle><circle cx="9" cy="9" r="2" fill="#FFFFFF" stroke="none"></circle></svg>
</div>
"""


def wrap(inner):
    return '<div style="position: absolute; left: 0; top: 0; width: 390px; height: 844px">\n' + inner + '</div>'


def backlink(text):
    return ('<a href="#" class="tap" style="display: flex; align-items: center; gap: 6px; color: rgba(255, 255, 255, 0.62)">'
            '<svg aria-hidden="true" width="7" height="12" viewBox="0 0 7 12" fill="none" stroke="rgba(255,255,255,0.62)" stroke-width="1.5" '
            'stroke-linecap="round" stroke-linejoin="round"><path d="M6 1L1 6l5 5"></path></svg>%s</a>' % text)


def darkbar(left_html, btn):
    return ('<div style="position: absolute; left: 16px; right: 16px; bottom: 28px; height: 58px; box-sizing: border-box; border-radius: 29px; %s; '
            'padding: 0 8px 0 24px; display: flex; align-items: center; color: #FFFFFF">%s<button type="button" class="tap" style="margin-left: auto; '
            'height: 42px; border: 0; border-radius: 21px; background: #FFFFFF; color: #111111; font-family: inherit; font-size: 15px; font-weight: 600; '
            'letter-spacing: 0.08em; padding: 0 24px; cursor: pointer">%s</button></div>\n' % (DARKGLASS, left_html, btn))


def blackbtn(text, mt=0):
    return ('<button type="button" class="tap" style="margin-top: %dpx; width: 100%%; height: 54px; border: 0; border-radius: 27px; background: #111111; '
            'color: #FFFFFF; font-family: inherit; font-size: 16px; font-weight: 600; letter-spacing: 0.06em; padding: 0; cursor: pointer">%s</button>\n' % (mt, text))


def capsule(text, dark=True):
    if dark:
        return ('<button type="button" class="tap" style="flex: none; height: 34px; padding: 0 18px; border: 0; border-radius: 17px; background: #111111; '
                'color: #FFFFFF; font-family: inherit; font-size: 13px; font-weight: 600; letter-spacing: 0.04em; cursor: pointer; white-space: nowrap">%s</button>' % text)
    return ('<button type="button" class="tap" style="flex: none; height: 34px; padding: 0 16px; border: 1px solid #DCDCDC; border-radius: 17px; background: #FFFFFF; '
            'color: #111111; font-family: inherit; font-size: 13px; letter-spacing: 0.04em; cursor: pointer; white-space: nowrap">%s</button>' % text)


def whitebtn(text):
    return ('<button type="button" class="tap" style="height: 34px; padding: 0 16px; border: 0; border-radius: 17px; background: #FFFFFF; color: #111111; '
            'font-family: inherit; font-size: 14px; font-weight: 600; letter-spacing: 0.04em; cursor: pointer">%s</button>' % text)


def label(text, mt):
    return '<div style="margin-top: %dpx; font-size: 12px; line-height: 16px; letter-spacing: 0.12em; color: %s">%s</div>\n' % (mt, GRAY, text)


def bigmoney(n, size, mt=2):
    return ('<div style="margin-top: %dpx; display: flex; align-items: flex-start; %s; font-weight: 600"><span style="font-size: %dpx; line-height: %dpx; '
            'margin: %dpx 5px 0 0">¥</span><span style="font-size: %dpx; line-height: %dpx; letter-spacing: -0.01em">%s</span></div>\n'
            % (mt, SERIF, int(size * 0.38), int(size * 0.5), int(size * 0.2), size, size + 8, n))


def bar(pct, color="#111111"):
    return ('<div aria-hidden="true" style="height: 3px; border-radius: 2px; background: #F0F0F0"><div style="width: %d%%; height: 3px; border-radius: 2px; '
            'background: %s"></div></div>' % (pct, color))


def kv(k, v_html, h=44, strong=False):
    return ('<div style="height: %dpx; display: flex; align-items: center; font-size: %dpx; color: %s"><span>%s</span><span style="margin-left: auto">%s</span></div>\n'
            % (h, 15, "#111111" if strong else INK2, k, v_html))


# ---------- 客人端：确认下单 ----------
def crow(key, name, spec, price, qty):
    return ('<div style="height: 96px; display: flex; align-items: center; gap: 14px; border-bottom: 1px solid %s">%s<div style="flex: 1; min-width: 0">'
            '<div style="%s; font-size: 17px; line-height: 22px; font-weight: 600">%s</div><div style="margin-top: 3px; font-size: 12px; line-height: 16px; color: %s">%s</div>'
            '<div style="margin-top: 5px; line-height: 20px">%s</div></div><div style="display: flex; align-items: center">%s'
            '<span style="width: 30px; text-align: center; %s; font-size: 16px; font-weight: 600">%d</span>%s</div></div>\n'
            % (LINE, thumb(key, 64, name), SERIF, name, GRAY, spec, money(price, 16, 11, 500), MINUS, SERIF, qty, PLUS))


body = wrap(band(backlink("酒单"), "确认下单", chip("A3 桌")) + WX + PANEL + '<div style="padding: 6px 20px 0">\n'
            + crow("gt", "金汤力", "正常冰 · 基础款", "68", 1) + crow("negroni", "尼格罗尼", "正常冰", "78", 1)
            + '<a href="#" class="tap" style="height: 58px; display: flex; align-items: center; border-bottom: 1px solid %s; font-size: 15px"><span>备注</span>'
              '<span style="margin-left: auto; font-size: 14px; color: %s">口味、忌口，写给调酒师</span>%s</a>\n' % (LINE, GRAY, CHEV % "#9A9A9A")
            + kv("一共 2 件", money("146", 20, 13), 64, True)
            + '<div style="font-size: 13px; line-height: 20px; color: %s">付款后吧台马上开始做，做好送到 A3 桌。</div>\n' % GRAY
            + '</div>\n</div>\n'
            + darkbar('<span style="line-height: 30px">%s</span>' % money("146", 23, 13, 600, "#FFFFFF"), "微信支付"))
write("R3_Cart.dc.html", "第三轮：客人端确认下单", body)

# ---------- 客人端：付款成功 ----------
check = ('<div aria-hidden="true" style="width: 56px; height: 56px; border-radius: 28px; background: #111111; display: flex; align-items: center; justify-content: center">'
         '<svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="#FFFFFF" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M5 12.5l4.5 4.5L19 7.5"></path></svg></div>\n')
body = wrap(band("拾光小酒馆", "已下单", chip("A3 桌")) + WX + PANEL + '<div style="padding: 40px 22px 0">\n' + check
            + '<div style="margin-top: 20px; %s; font-size: 28px; line-height: 36px; font-weight: 600; letter-spacing: 0.06em">付款成功</div>\n' % SERIF
            + '<div style="margin-top: 8px; font-size: 15px; line-height: 24px; color: %s">调酒师已经收到，做好送到 A3 桌。</div>\n' % INK2
            + '<div style="margin-top: 30px; border-top: 1px solid #111111; padding-top: 6px">\n'
            + line("金汤力", "1", "68") + line("尼格罗尼", "1", "78")
            + '<div style="margin-top: 6px; border-top: 1px solid %s">\n' % LINE + kv("实付", money("146", 20, 13), 56, True) + '</div>\n'
            + '<div style="border-top: 1px solid %s; padding-top: 12px; font-size: 13px; line-height: 24px; color: %s"><div style="display: flex"><span>下单时间</span>'
              '<span style="margin-left: auto">今天 21:42</span></div><div style="display: flex"><span>单号尾号</span><span style="margin-left: auto">0316</span></div></div>\n' % (LINE, GRAY)
            + '</div>\n' + blackbtn("继续点酒", 34)
            + '<a href="#" class="tap" style="margin-top: 18px; display: block; text-align: center; font-size: 14px; line-height: 20px; color: #111111; '
              'text-decoration: underline; text-underline-offset: 4px">看我的存酒</a>\n'
            + '</div>\n</div>\n')
write("R3_Paid.dc.html", "第三轮：客人端付款成功", body)


# ---------- 客人端：我的存酒 ----------
def wrow(name, left, pct, due, warn=False):
    return ('<div style="padding: 20px 0 18px; border-bottom: 1px solid %s"><div style="display: flex; align-items: center"><span style="%s; font-size: 19px; '
            'line-height: 26px; font-weight: 600; letter-spacing: 0.02em">%s</span><span style="margin-left: auto; display: flex">%s</span></div>'
            '<div style="margin-top: 14px">%s</div><div style="margin-top: 10px; display: flex; font-size: 13px; line-height: 18px"><span>%s</span>'
            '<span style="margin-left: auto; color: %s">%s</span></div></div>\n'
            % (LINE, SERIF, name, capsule("给店员看", False), bar(pct), left, RED if warn else GRAY, due))


tabs2 = ('<span style="display: flex; align-items: center; gap: 12px"><a href="#" class="tap" style="color: rgba(255, 255, 255, 0.62)">酒单</a>'
         '<span aria-hidden="true" style="width: 1px; height: 12px; background: rgba(255, 255, 255, 0.28)"></span>'
         '<a href="#" class="tap" style="font-weight: 600; color: #FFFFFF">存酒</a></span>')
body = wrap(band(tabs2, "我的存酒", chip("2 瓶")) + WX + PANEL + '<div style="padding: 4px 22px 0">\n'
            + wrow("麦卡伦 12 年", "剩约半瓶", 50, "12 月 12 日到期") + wrow("野格", "剩约三分之一", 33, "3 天后到期", True)
            + '<div style="margin-top: 18px; font-size: 13px; line-height: 20px; color: %s">到店报手机号，或者把这一页给店员看，就能取酒。</div>\n' % GRAY
            + '</div>\n</div>\n')
write("R3_MyWine.dc.html", "第三轮：客人端我的存酒", body)


# ---------- 服务员端：出收款码 ----------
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
    rects = "".join('<rect x="%d" y="%d" width="%d" height="%d"></rect>' % (c * m, r * m, m, m)
                    for r in range(size) for c in range(size) if g[r][c])
    px = size * m
    return '<svg role="img" aria-label="收款码（示意）" width="%d" height="%d" viewBox="0 0 %d %d" fill="#111111" shape-rendering="crispEdges">%s</svg>' % (px, px, px, px, rects)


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
          '<a href="#" class="tap" style="font-size: 14px; line-height: 20px; color: #111111; text-decoration: underline; text-underline-offset: 4px">换个收款方式</a></div>\n'
        + '<div style="margin-top: 22px; text-align: center; font-size: 13px; line-height: 18px; letter-spacing: 0.1em; color: %s">A3 桌 · 应收</div>\n' % GRAY
        + '<div style="margin-top: 2px; display: flex; justify-content: center; align-items: flex-start; %s; font-weight: 600"><span style="font-size: 20px; '
          'line-height: 28px; margin: 12px 5px 0 0">¥</span><span style="font-size: 52px; line-height: 60px; letter-spacing: -0.01em">386</span></div>\n' % SERIF
        + '<div style="margin: 22px auto 0; width: 248px; height: 248px; box-sizing: border-box; border: 1px solid %s; border-radius: 20px; display: flex; '
          'align-items: center; justify-content: center">%s</div>\n' % (LINE, fake_qr())
        + '<div style="margin-top: 24px; text-align: center; font-size: 16px; line-height: 22px; font-weight: 600">请客人用微信或支付宝扫码</div>\n'
        + '<div style="margin-top: 10px; display: flex; align-items: center; justify-content: center; gap: 8px; font-size: 13px; line-height: 18px; color: %s">'
          '<span aria-hidden="true" style="width: 6px; height: 6px; border-radius: 3px; background: %s"></span>等待付款，到账后这一桌自动结清</div>\n' % (GRAY, RED)
        + '</div>\n</section>')
write("R3_StaffQR.dc.html", "第三轮：服务员端出收款码", body, "#000000")


# ---------- 服务员端：存酒 ----------
def srow(name, who, state, warn=False):
    return ('<div style="height: 88px; display: flex; align-items: center; border-bottom: 1px solid %s"><div style="flex: 1; min-width: 0"><div style="%s; '
            'font-size: 17px; line-height: 22px; font-weight: 600">%s</div><div style="margin-top: 3px; font-size: 13px; line-height: 18px; color: %s">%s</div>'
            '<div style="margin-top: 2px; font-size: 12px; line-height: 16px; color: %s">%s</div></div>%s</div>\n'
            % (LINE, SERIF, name, INK2, who, RED if warn else GRAY, state, capsule("取酒")))


search = ('<div style="margin-top: 18px; height: 44px; border-radius: 22px; background: #F5F5F5; display: flex; align-items: center; padding: 0 16px; gap: 10px; '
          'font-size: 14px; color: %s"><svg aria-hidden="true" width="16" height="16" viewBox="0 0 16 16" fill="none" stroke="#6B6B6B" stroke-width="1.5" '
          'stroke-linecap="round"><circle cx="7" cy="7" r="5"></circle><path d="M11 11l3.5 3.5"></path></svg>手机号后四位或姓名</div>\n' % GRAY)
body = wrap(band("拾光小酒馆", "存酒", whitebtn("登记存酒")) + PANEL + '<div style="padding: 0 20px">\n' + search + label("寄存中 18 瓶", 18)
            + '<div style="margin-top: 4px">\n'
            + srow("麦卡伦 12 年", "王先生 · 尾号 6621", "剩约半瓶 · 12 月 12 日到期") + srow("野格", "王先生 · 尾号 6621", "剩约三分之一 · 3 天后到期", True)
            + srow("百龄坛 12 年", "李女士 · 尾号 0935", "剩约大半瓶 · 12 月 20 日到期") + srow("添加利金酒", "陈先生 · 尾号 4410", "剩约四分之一 · 12 月 26 日到期")
            + srow("山崎 12 年", "赵先生 · 尾号 7788", "整瓶没开 · 12 月 28 日到期")
            + '</div>\n</div>\n</div>\n' + nav(["桌台", "存酒", "交班", "我的"], "存酒"))
write("R3_StaffWine.dc.html", "第三轮：服务员端存酒", body)

# ---------- 服务员端：交班 ----------
body = wrap(band("11月29日 · 小周", "交班", chip("18:00 开班")) + PANEL + '<div style="padding: 0 22px">\n'
            + label("这一班收了", 20) + bigmoney("6,280", 56)
            + '<div style="margin-top: 12px; border-top: 1px solid #111111">\n<div style="display: flex; border-bottom: 1px solid %s">\n' % LINE
            + cell(money("3,960", 20, 12), "微信") + cell(money("1,480", 20, 12), "支付宝", True) + '</div>\n'
            + '<div style="display: flex; border-bottom: 1px solid %s">\n' % LINE
            + cell(money("620", 20, 12), "现金") + cell(money("220", 20, 12), "团购券", True) + '</div>\n</div>\n'
            + head("钱箱里的现金")
            + kv("开班备用金", money("500", 15, 11, 500), 40) + kv("现金收入", money("620", 15, 11, 500), 40)
            + kv('现金支出<span style="margin-left: 8px; font-size: 12px; color: %s">买冰块</span>' % GRAY, '<span style="%s; font-size: 15px; font-weight: 500">− ¥80</span>' % SERIF, 40)
            + '<div style="border-top: 1px solid %s">\n' % LINE + kv("应该有", money("1,040", 20, 13), 52, True) + '</div>\n'
            + blackbtn("确认交班", 8)
            + '<div style="margin-top: 10px; text-align: center; font-size: 12px; line-height: 18px; color: %s">交班后这一班就锁定，只有老板能改。</div>\n' % GRAY
            + '</div>\n</div>\n' + nav(["桌台", "存酒", "交班", "我的"], "交班"))
write("R3_StaffShift.dc.html", "第三轮：服务员端交班", body)


# ---------- 老板端：业绩 ----------
def prow(initial, name, sub, amount, pct, tail):
    return ('<div style="padding: 18px 0 16px; border-bottom: 1px solid %s"><div style="display: flex; align-items: center"><span aria-hidden="true" style="width: 40px; '
            'height: 40px; flex: none; border-radius: 20px; background: #F5F5F5; display: flex; align-items: center; justify-content: center; %s; font-size: 16px; '
            'font-weight: 600">%s</span><div style="margin-left: 12px"><div style="font-size: 16px; line-height: 22px; font-weight: 600">%s</div>'
            '<div style="font-size: 12px; line-height: 16px; color: %s">%s</div></div><span style="margin-left: auto">%s</span></div>'
            '<div style="margin: 12px 0 0 52px">%s</div><div style="margin: 8px 0 0 52px; font-size: 12px; line-height: 16px; color: %s">%s</div></div>\n'
            % (LINE, SERIF, initial, name, GRAY, sub, money(amount, 20, 13), bar(pct), GRAY, tail))


body = wrap(band("11月29日 周日", "业绩", chip("今天提成 ¥250")) + PANEL + '<div style="padding: 0 22px">\n' + tabs(["今天", "本周", "本月"], "今天")
            + prow("周", "小周", "20 单", "2,860", 46, "提成 ¥143") + prow("杰", "阿杰", "13 单", "2,140", 34, "提成 ¥107")
            + prow("码", "客人扫码", "9 单", "1,280", 20, "不算个人业绩，没有提成")
            + head("提成怎么算", "修改")
            + kv("酒水", "卖出金额的 5%", 40) + kv("指定酒款", "每瓶固定 ¥30", 40) + kv("退款", "从原来的店员扣回", 40)
            + '</div>\n</div>\n' + nav(["今天", "记账", "业绩", "我的"], "业绩"))
write("R3_BossStaff.dc.html", "第三轮：老板端业绩", body)


# ---------- 老板端：功能开通 ----------
def mrow(name, desc, right):
    return ('<div style="height: 68px; display: flex; align-items: center; border-bottom: 1px solid %s"><div style="flex: 1; min-width: 0"><div style="font-size: 16px; '
            'line-height: 22px; font-weight: 600">%s</div><div style="margin-top: 2px; font-size: 12px; line-height: 16px; color: %s">%s</div></div>%s</div>\n'
            % (LINE, name, GRAY, desc, right))


until = '<span style="font-size: 12px; color: %s; white-space: nowrap">用到 2027 年 11 月</span>' % GRAY
body = wrap(band("拾光小酒馆", "功能", chip("基础版 · 免费")) + PANEL + '<div style="padding: 0 22px">\n'
            + head("已经开通")
            + mrow("存酒取酒", "帮客人存酒、取酒，快到期会提醒", until) + mrow("业绩和提成", "每个店员卖了多少、该拿多少", until)
            + mrow("记账", "房租、工资、进货记清楚，算出还剩多少", until)
            + head("还可以开通")
            + mrow("每日经营小结", "每天一句话，告诉你生意怎么样", capsule("¥50 / 年")) + mrow("出品数量统计", "每款酒今天出了多少杯", capsule("¥50 / 年"))
            + mrow("预设优惠", "结账时点一下就打折", capsule("¥50 / 年"))
            + '</div>\n</div>\n' + nav(["今天", "记账", "业绩", "我的"], "我的"))
write("R3_BossModules.dc.html", "第三轮：老板端功能开通", body)
print("batch2 ok")
