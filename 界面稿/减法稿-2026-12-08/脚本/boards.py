# 对照图：每一张讲一处改动，左边"改前"的真截图、右边"改后"，下面几句话。由 build.py boards 调用。
import os, re, subprocess

CSS = '''
html, body { margin: 0; background: #0b0b0c; }
body { width: 900px; font-family: -apple-system, 'PingFang SC', sans-serif; color: #f3f3f5; -webkit-font-smoothing: antialiased; -webkit-print-color-adjust: exact; print-color-adjust: exact; }
.bd { box-sizing: border-box; width: 900px; padding: 56px 44px 56px; background: #0b0b0c; }
.kicker { font-size: 23px; line-height: 30px; color: #85858c; }
h1 { margin: 10px 0 0; font: 600 56px/70px 'Songti SC', 'STSong', serif; letter-spacing: 0.04em; color: #fff; }
.sum { margin-top: 12px; font-size: 30px; line-height: 44px; color: #b9b9c0; }
.sum b { color: #fff; font-weight: 600; }
.pair { margin-top: 36px; display: flex; gap: 28px; justify-content: center; align-items: flex-start; }
.pair.is-3 { gap: 22px; }
.tag { height: 40px; display: flex; align-items: center; gap: 10px; font-size: 25px; color: #85858c; margin-bottom: 14px; white-space: nowrap; }
.tag .d { width: 10px; height: 10px; border-radius: 5px; background: #55575e; flex: none; }
.tag.is-after { color: #f3f3f5; font-weight: 600; }
.tag.is-after .d { background: #3dd68c; }
.tag.is-gone { color: #ff6b57; }
.tag.is-gone .d { background: #ff6b57; }
.ph { width: 390px; border-radius: 44px; overflow: hidden; border: 1px solid #2c2c30; background: #000; }
.ph img { display: block; width: 100%; aspect-ratio: 375 / 812; }
.is-3 .ph { width: 256px; border-radius: 30px; }
.ph.is-gone { opacity: 0.42; }
.notes { margin-top: 34px; }
.n { display: flex; gap: 16px; font-size: 29px; line-height: 43px; color: #d9d9de; padding: 9px 0; }
.n i { flex: none; width: 38px; height: 38px; margin-top: 3px; border-radius: 19px; background: rgba(255, 255, 255, 0.1); font: normal 600 21px/38px -apple-system, sans-serif; text-align: center; color: #fff; }
.cost { margin-top: 20px; padding: 18px 24px; border-radius: 20px; background: rgba(242, 181, 68, 0.1); border: 1px solid rgba(242, 181, 68, 0.35); font-size: 27px; line-height: 40px; color: #f2b544; }
.strip-lab { margin-top: 36px; font-size: 25px; line-height: 34px; color: #85858c; }
.strip-lab b { color: #fff; font-weight: 600; }
.strip { margin-top: 12px; display: flex; flex-wrap: wrap; gap: 10px 8px; align-items: center; }
.st { height: 50px; padding: 0 18px; border-radius: 25px; border: 1px solid rgba(255, 255, 255, 0.18); background: rgba(255, 255, 255, 0.05); display: flex; align-items: center; font-size: 25px; color: #d9d9de; white-space: nowrap; }
.st b { margin-right: 9px; font-weight: 600; font-size: 21px; color: #85858c; }
.st.is-new b { color: rgba(11, 11, 12, 0.55); }
.st.is-cut b { color: #ff6b57; }
.strip-note { margin-top: 14px; font-size: 23px; line-height: 34px; color: #85858c; }
.st.is-cut { border-color: rgba(255, 107, 87, 0.5); background: rgba(255, 107, 87, 0.1); color: #ff6b57; text-decoration: line-through; }
.st.is-new { border-color: transparent; background: linear-gradient(180deg, #fcfcfd 0%, #c4c6cd 100%); color: #0b0b0c; font-weight: 600; }
.st.is-guest { border-style: dashed; color: #85858c; }
.ar { font-size: 20px; color: #55575e; }
.h2 { margin-top: 44px; font: 600 34px/46px 'Songti SC', 'STSong', serif; letter-spacing: 0.04em; color: #fff; }
.q { margin-top: 22px; padding: 26px 28px; border-radius: 24px; background: linear-gradient(180deg, #1e1e21 0%, #151517 100%); border: 1px solid rgba(255, 255, 255, 0.09); }
.q-t { font: 600 34px/46px 'Songti SC', 'STSong', serif; color: #fff; }
.q-p { margin-top: 12px; font-size: 28px; line-height: 43px; color: #b9b9c0; }
.q-p b { color: #fff; font-weight: 600; }
.q-r { margin-top: 16px; padding-top: 16px; border-top: 1px solid rgba(255, 255, 255, 0.08); font-size: 28px; line-height: 43px; color: #f3f3f5; }
.foot { margin-top: 40px; font-size: 21px; line-height: 28px; color: #55575e; }
@page { size: 900px 1740px; margin: 0; }
.pdf .bd { height: 1740px; page-break-after: always; overflow: hidden; }
'''

KICK = '1Kb · 减法稿 · 2026-12-08'


def run(b):
    BEFORE, AFTER, BOARD, BSRC = b.BEFORE, b.AFTER, b.BOARD, b.BSRC
    os.makedirs(BSRC, exist_ok=True)
    bf = lambda n: b.url(f'{BEFORE}/{n}.png')
    af = lambda n: b.url(f'{AFTER}/{n}.png')

    def cq(t):
        # 直引号成对换成中文引号（只用在给人看的字上，不碰标签里的属性）
        out, open_ = '', True
        for ch in t:
            if ch == '"':
                out += '“' if open_ else '”'
                open_ = not open_
            else:
                out += ch
        return out

    def phone(src, label, kind=''):
        tag = {'': 'tag', 'after': 'tag is-after', 'gone': 'tag is-gone'}[kind]
        return f'<div><div class="{tag}"><span class="d"></span>{cq(label)}</div><div class="ph{" is-gone" if kind == "gone" else ""}"><img src="{src}"></div></div>'

    def notes(items):
        return '<div class="notes">' + ''.join(f'<div class="n"><i>{k + 1}</i><div>{cq(t)}</div></div>' for k, t in enumerate(items)) + '</div>'

    def board(title, summary, body, n, total):
        return f'<div class="bd"><div class="kicker">{KICK} · {n} / {total}</div><h1>{cq(title)}</h1><div class="sum">{cq(summary)}</div>{body}</div>'

    def strip(steps):
        h, k = '<div class="strip">', 0
        for name, kind in steps:
            if kind != 'guest':
                k += 1
            num = '' if kind == 'guest' else f'<b>{k}</b>'
            h += f'<span class="st{" is-" + kind if kind else ""}">{num}{name}</span>'
        return h + '</div>'

    before_steps = [('桌台', ''), ('点桌', ''), ('开台', 'cut'), ('点单', 'cut'), ('选酒', ''), ('下单', ''), ('出品', ''), ('结账', ''), ('收款', 'cut'), ('收款码', ''), ('客人扫码', 'guest'), ('清台', '')]
    after_steps = [('桌台', ''), ('点桌', ''), ('开台点单', 'new'), ('选酒', ''), ('下单', ''), ('出品', ''), ('结账', ''), ('收款码', ''), ('客人扫码', 'guest'), ('清台', '')]

    B = []
    B.append(('1-总览', '收一桌的钱', '开台、点单、收款、清台。现在点 <b>11 下</b>，改后 <b>9 下</b>；样子不变，钱怎么算不变。',
              '<div class="strip-lab">改前 <b>11 下</b></div>' + strip(before_steps)
              + '<div class="strip-lab">改后 <b>9 下</b></div>' + strip(after_steps)
              + '<div class="strip-note">不点“出品”的话，清台要点两下，数是一样的。虚线那一步是客人做的，不算。</div>'
              + '<div class="h2">改了五处</div>'
              + notes(['开台和点单合成一下', '桌台面板：同一个金额只写一次', '结账页：能点的 14 个 → 7 个', '收款码、现金：从结账页一下就到', '底部导航：6 个 → 5 个'])
              + '<div class="h2">没动的</div><div class="sum" style="margin-top: 10px">黑银的样子、钱怎么算、谁能打折退款、点单页。</div>'))

    B.append(('2-开台', '① 开台', '开台和点单合成一下，中间那一屏不用了。',
              '<div class="pair is-3">' + phone(bf('03-空桌面板'), '改前') + phone(bf('04-已开台-还没点单'), '改前 · 不用了', 'gone') + phone(af('S1-空桌面板'), '改后', 'after') + '</div>'
              + notes(['按钮写"开台点单"，点了直接进点单页', '开了台没点单就退出来，还是中间那一屏'])))

    B.append(('3-下单以后', '② 下单以后', '同一个金额、时间、名字只写一次，面板不留空白。',
              '<div class="pair">' + phone(bf('07-下单后回到桌台'), '改前') + phone(af('S3-桌台面板'), '改后', 'after') + '</div>'
              + notes(['"还差 ¥72"那一行拿掉，金额写在"结账"按钮上', '开台时间和开台的人，下面那一轮已经写了，上面不再写', '面板有多少内容就多高，不留半屏空白；按钮贴着底，一个没少'])))

    B.append(('4-结账页', '③ 结账页', '这一屏能点的 <b>14 个 → 7 个</b>，收款少点一下。',
              '<div class="pair">' + phone(bf('08b-结账页-有预设优惠'), '改前') + phone(af('S4-结账页'), '改后', 'after') + '</div>'
              + notes(['优惠、折扣、减免收成一行"优惠"，点开才出现', '应收只写一次，固定在底下', '现金、团购券、收款码直接摆出来，不用先点"收款"', '"本次收"的输入框收进"分开收"，平时默认收全款'])
              + '<div class="cost">代价：打折的单比现在多点一下（先点“优惠”）。</div>'))

    B.append(('5-结账页-优惠', '③ 结账页 · 点开"优惠"', '还是现在这三排，一样没少。',
              '<div class="pair">' + phone(af('S4b-优惠面板'), '改后 · 点开"优惠"', 'after') + phone(af('S4c-结账页-打了折'), '改后 · 用上以后', 'after') + '</div>'
              + notes(['点一条就用上，面板自己收起', '用上以后，这一行写优惠名和让了多少，底下划掉原价'])))

    B.append(('6-收款码', '④ 收款码', '从结账页一下就到，不用先过"收款"面板。',
              '<div class="pair is-3">' + phone(bf('09-收款面板'), '改前 · 不用了', 'gone') + phone(bf('10-收款码'), '改前') + phone(af('S5-收款码'), '改后', 'after') + '</div>'
              + notes(['"请顾客扫码支付"那行字拿掉', '"模拟顾客已付"只有体验环境有，真店里没有'])))

    B.append(('7-现金', '④ 现金', '三下变两下，面板只有一层。',
              '<div class="pair">' + phone(bf('22-现金确认'), '改前') + phone(af('S6-现金确认'), '改后', 'after') + '</div>'
              + notes(['改前：收款、现金、确认收款；改后：现金、确认收款', '收全款时不再重复写"还差 ¥68"'])))

    B.append(('8-导航', '⑤ 底部导航', '6 个 → 5 个，"我的"挪到右上角的头像。',
              '<div class="pair">' + phone(bf('02-桌台'), '改前') + phone(af('S0-桌台'), '改后', 'after') + '</div>'
              + notes(['店员是 4 个 → 3 个', '"我的"里只有改密码、退出登录，平时用不到'])))

    B.append(('9-要定的', '要定的两件', '这两件会碰到已经定过的规矩，稿子里没改，等你们定。',
              '<div class="q"><div class="q-t">一、“出品”要不要点</div>'
              '<div class="q-p">现在每一轮都有“出品”按钮；没点就清台，要多点一下确认。一个人又点单又调酒的小店，这一下是多的。</div>'
              '<div class="q-r">建议：门店设置里加一个开关。关掉以后不出“出品”和“待出品”，清台不多问，收一桌 <b>9 下 → 8 下</b>。默认开着，照现在。</div></div>'
              '<div class="q"><div class="q-t">二、收款码是不是一张码</div>'
              '<div class="q-p">问何吉：通道出的码，微信、支付宝是不是都能扫？</div>'
              '<div class="q-r">是的话，收款码那一屏上面的“微信 / 支付宝”切换拿掉。</div></div>'
              '<div class="h2">这一版没碰的</div><div class="sum" style="margin-top: 10px">老板工作台（登录后的第一屏）、点单页、存酒、记账、业绩。下一轮先看老板工作台。</div>'))

    total = len(B)
    head = '<!doctype html><html><head><meta charset="utf-8"><style>' + CSS + '</style></head>'
    measure = '<script>addEventListener("load", () => { document.title = "H=" + Math.ceil(document.querySelector(".bd").getBoundingClientRect().height) })</script>'
    all_html = ''
    for k, (name, title, summary, body) in enumerate(B):
        one = board(title, summary, body, k + 1, total)
        all_html += one
        html = f'{BSRC}/{name}.html'
        open(html, 'w', encoding='utf8').write(head + '<body>' + one + measure + '</body></html>')
        r = subprocess.run([b.CHROME, '--headless=new', '--disable-gpu', '--hide-scrollbars', '--window-size=900,1200', '--virtual-time-budget=3000', '--allow-file-access-from-files', '--dump-dom', b.url(html)], capture_output=True, text=True)
        m = re.search(r'<title>H=(\d+)</title>', r.stdout)
        if not m:
            raise SystemExit('量不到高度：' + name + ' ' + r.stderr[-300:])
        h = int(m.group(1))
        png = f'{BOARD}/{name}.png'
        if os.path.exists(png):
            os.remove(png)
        b.shot(html, png, 900, h)
        print('出图', name, h)
    # 一份 PDF，方便整份转发
    html = f'{BSRC}/全部.html'
    open(html, 'w', encoding='utf8').write(head + '<body class="pdf">' + all_html + '</body></html>')
    pdf = f'{BOARD}/1Kb-减法稿-收一桌的钱.pdf'
    if os.path.exists(pdf):
        os.remove(pdf)
    r = subprocess.run([b.CHROME, '--headless=new', '--disable-gpu', '--no-pdf-header-footer', '--virtual-time-budget=4000', '--allow-file-access-from-files', f'--print-to-pdf={pdf}', b.url(html)], capture_output=True, text=True)
    print('PDF', '出了' if os.path.exists(pdf) else '没出来：' + r.stderr[-300:])
