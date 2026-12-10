# 新导航完整稿的对照图（七张）和一份 PDF。由 full.py 调用（python3 full.py 或 python3 full.py boards）。
# 图上写的"几屏"是从上一版 改前/量的结果*.json（模拟器里量的）和这一版 改后/量的结果.json（静态页上量的）里读的，不是手打的。
# "更多里每一行什么时候出来"那张表，照 代码/app/src/pages/home/index.vue（NAV、perfOn、ledgerShown、outputShown）
# 和 utils/session.ts（view.sales、view.books）现在的条件写的，一条没改。
import json, os, re, subprocess
import boards, ia_boards, ia

CSS_MORE = ia_boards.CSS_MORE + '''
/* 从头到尾的整页：照图自己的高度 */
.ph.is-tall img { aspect-ratio: auto; }
.pair.is-3 .ph.is-cut { border-radius: 30px 30px 0 0; }
.h2 + .pair, .h2 + .longs { margin-top: 20px; }
.h2 + .lis { margin-top: 12px; }
.h2 + .map { margin-top: 18px; }
.map.is-rule .map-r .w { max-width: 500px; color: #b9b9c0; }
.map.is-rule .map-r .f { flex: none; width: 300px; }
.map.is-rule .map-r .w { flex: 1; text-align: left; white-space: normal; }
.cost + .strip-note { margin-top: 16px; }
'''

KICK = '1Kb · 新导航 · 完整稿 · 2026-12-08'
PDF_NAME = '1Kb-新导航-完整稿.pdf'


def run(b):
    BEFORE, AFTER, BOARD, BSRC = b.BEFORE, b.AFTER, b.BOARD, b.BSRC
    os.makedirs(BSRC, exist_ok=True)
    bf = lambda n: b.url(f'{BEFORE}/{n}.png')
    af = lambda n: b.url(f'{AFTER}/{n}.png')
    L, G, H = ia.LAST[0], ia.GROUPS, b.H
    now_h = json.load(open(f'{BEFORE}/量的结果.json', encoding='utf8'))[0]['pageH']
    now_closed_h = json.load(open(f'{BEFORE}/量的结果-打烊以后.json', encoding='utf8'))[0]['pageH']
    hs = json.load(open(f'{AFTER}/量的结果.json', encoding='utf8'))['heights']
    k_h, kc_h = hs['K9-看板-整页'], hs['K8-看板-打烊以后-整页']
    scr = lambda h: f'{h / H:.2f}'

    def cq(t):
        out, open_ = '', True
        for ch in t:
            if ch == '"':
                out += '“' if open_ else '”'
                open_ = not open_
            else:
                out += ch
        return out

    def phone(src, label, kind='after', cut=False, tall=False):
        tag = {'': 'tag', 'after': 'tag is-after', 'now': 'tag is-now'}[kind]
        cls = 'ph' + (' is-cut' if cut else '') + (' is-tall' if tall else '')
        return f'<div><div class="{tag}"><span class="d"></span>{cq(label)}</div><div class="{cls}"><img src="{src}"></div></div>'

    def notes(items):
        return '<div class="notes">' + ''.join(f'<div class="n"><i>{k + 1}</i><div>{cq(t)}</div></div>' for k, t in enumerate(items)) + '</div>'

    def lis(items):
        return '<div class="lis">' + ''.join(f'<div class="li">{cq(t)}</div>' for t in items) + '</div>'

    def bar(label, small, items, on=0):
        cells = ''.join(f'<span class="{"on" if k == on else ""}">{t}</span>' for k, t in enumerate(items))
        return f'<div class="bar"><div class="bar-l">{label}<small>{small}</small></div><div><div class="bar-p">{cells}</div></div></div>'

    def h2(t, small=''):
        return f'<div class="h2">{cq(t)}' + (f'<small>{cq(small)}</small>' if small else '') + '</div>'

    def pair(*phones, three=False):
        return f'<div class="pair{" is-3" if three else ""}">' + ''.join(phones) + '</div>'

    def cost(t):
        return f'<div class="cost">{cq(t)}</div>'

    def small_note(t):
        return f'<div class="strip-note">{cq(t)}</div>'

    def para(t):
        return f'<div class="sum" style="margin-top: 10px">{cq(t)}</div>'

    def rule_card(title, sub, rows):
        h = f'<div class="map is-rule"><div class="map-h"><b>{cq(title)}</b><span>{cq(sub)}</span></div>'
        for f, w in rows:
            h += f'<div class="map-r"><div class="f">{cq(f)}</div><div class="w">{cq(w)}</div></div>'
        return h + '</div>'

    def board(title, summary, body, n, total):
        return f'<div class="bd"><div class="kicker">{KICK} · {n} / {total}</div><h1>{cq(title)}</h1><div class="sum">{cq(summary)}</div>{body}</div>'

    LONG_W = 260
    fold_top = 54 + round(H * LONG_W / b.W)   # 小标签那一行高 54，下面才是图

    B = []

    # ---------- 1 ----------
    B.append(('1-新导航', '新导航',
              f'底下的格数定死。店员三格：<b>桌台</b>、<b>订单</b>、<b>{L}</b>；能看营业数的人前面多一格<b>看板</b>。每一页里面的东西不动，只动它放在哪。',
              '<div class="bars">'
              + bar('老板 · 现在', '五格', ['工作台', '桌台', '存酒', '记账', '业绩'])
              + bar('老板 · 以后', '四格', ['看板', '桌台', '订单', L])
              + bar('店员 · 现在', '三格', ['工作台', '桌台', '存酒'])
              + bar('店员 · 以后', '三格', ['桌台', '订单', L])
              + '</div>'
              + h2('老板', '岗位开了"看营业数"的人')
              + pair(phone(af('K0-看板-第一屏'), '看板 · 进来落在这'), phone(af('Z0-老板-桌台'), '桌台'))
              + pair(phone(af('D0-老板-订单'), '订单'), phone(af('M0-老板-更多'), L))
              + h2('店员')
              + pair(phone(af('Z1-店员-桌台'), '桌台 · 进来落在这'), phone(af('D1-店员-订单'), '订单'), phone(af('M1-店员-更多'), L), three=True)
              + notes(['两版只差一格"看板"：老板进来先看钱，店员进来就是桌台',
                       '"订单"顶替了"存酒"：今晚结清的单都在这，查单、退款、反结账从这里进',
                       f'"{L}"装其余的：最上面是自己，下面分{G[0]}、{G[1]}、{G[2]}三组',
                       f'"工作台"这个名字不用了。右上角的头像也不要了，并进"{L}"最上面'])
              + small_note(f'桌台是模拟器里的真截图，只换了底下那一条、去了头像、"待出品"那个数后面加了一个小箭头。看板、订单、{L}是用应用自己的样式拼出来的图，上面的数照临时测试店的接口和真截图写。都还没做成能点的。')))

    # ---------- 2 ----------
    B.append(('2-看板', '看板',
              f'老板进来落在这一页。只放<b>钱</b>、<b>待办</b>、<b>小结</b>，和最下面两行。从头到尾 <b>{scr(now_h)} 屏 → {scr(k_h)} 屏</b>。',
              '<div class="longs">' + phone(bf('整页-营业中'), '现在的工作台 · 从头到尾', '') + phone(af('K9-看板-整页'), '看板 · 从头到尾')
              + f'<div class="fold" style="top: {fold_top}px"><span>第一屏到这里</span></div></div>'
              + notes(['钱：实收、今日支出、今日结余在一张卡片上。点"记账"进记账页',
                       '待办紧跟在钱下面，行照现在：未结、待出品、存酒到期，还有没交的班、反结账中的单、没填的固定开销',
                       '小结只露第一句，点开看全文',
                       '最下面两行：赠送 退单 退款、收款方式。点开还是原来那一块',
                       f'今日订单、店员业绩、出品、本班不在这一页了：订单在底下，其余在"{L}"'])
              + h2('点开')
              + pair(phone(af('K2-看板-点开小结'), '点"小结"'), phone(af('K3-看板-点开收款方式'), '点"收款方式"'), phone(af('K4-看板-点开赠送退单退款'), '点"赠送 退单 退款"'), three=True)
              + h2('打烊以后', f'从头到尾 {scr(now_closed_h)} 屏 → {scr(kc_h)} 屏')
              + pair(phone(bf('C0'), '现在 · 交了班再打开', ''), phone(af('K5-看板-打烊以后'), '看板 · 交了班再打开'))
              + cost('代价：收款方式每种收了多少、谁出品后退的、小结第二句往后，都从一眼看到变成点一下看到。')))

    # ---------- 3 ----------
    B.append(('3-桌台', '桌台',
              '店员没有"工作台"了，进来就是桌台。开台、点单、收款，都从点一张桌开始。',
              pair(phone(bf('S0'), '现在 · 店员进来的第一屏', ''), phone(af('Z1-店员-桌台'), '以后 · 店员进来的第一屏'))
              + h2('待出品的清单', '原来摆在工作台最上面')
              + pair(phone(af('Z1-店员-桌台-记号'), '点顶上"待出品"那个数'), phone(af('Z2-店员-桌台-待出品'), '从底下滑出清单'))
              + notes(['工作台上的四个按钮："开台点单""收款"本来就是跳到桌台，不要了；"记一笔""沽清"进了"' + L + '"',
                       '待出品的清单：点"待出品"那个数打开。一行一轮：桌号、酒、等了多久、"出品"',
                       '有待出品的桌照旧亮红标，点开那张桌也能出品',
                       '老板的桌台页是同一页，只是底下多一格"看板"'])
              + cost('代价：待出品的清单原来一进来就看得到，现在要点一下。')))

    # ---------- 4 ----------
    B.append(('4-订单', '订单',
              '就是现在的"今日订单"，从工作台上的一行小字提到底下，顶替"存酒"。里面的东西没动。',
              pair(phone(af('X1-改前-今日订单的入口'), '现在 · 入口是这行小字', ''), phone(af('D1-店员-订单'), '以后 · 店员'), phone(af('D0-老板-订单'), '以后 · 老板'), three=True)
              + notes(['今晚结清的单都在这，往前能翻 7 天。点一张进结账页，退款、反结账在那里',
                       '能看营业数的人多两样：右上角写今晚几单、多少钱；一排"订单、退单、赠送、退款"。有交班权限的店员也有这一排',
                       '没结的单不在这，还在桌台上',
                       '点的次数没少，省的是找：它一直在底下'])
              + small_note('"现在"那张是店员工作台划到第二屏的真截图。老板的入口也在工作台第二屏往后，"店员业绩"标题右边的一行小字。')))

    # ---------- 5 ----------
    B.append(('5-更多', L,
              '现在"我的"那一页长出来的。最上面是自己，下面分三组，每一行右边写着现在的状态。',
              pair(phone(bf('T9-老板-我的'), '现在 · "我的"，点右上角的头像进', ''), phone(af('M9-老板-更多-整页'), f'以后 · 老板的"{L}"', tall=True))
              + h2('店员')
              + pair(phone(af('M1-店员-更多'), f'店员的"{L}"'), phone(af('M2-我的'), '点最上面的名片'), phone(af('M3-我的业绩'), '点"本班业绩"那一行'), three=True)
              + notes([f'{G[0]}：交班、沽清、记一笔。每班都要碰的',
                       f'{G[1]}：存酒。以后的会员、预订也放这',
                       f'{G[2]}：记账、业绩、出品。岗位有权限才看得到这一组',
                       '点最上面的名片：改密码、退出登录',
                       '店员的名片下面多一行"本班业绩"，点开是本月业绩、本月提成、提成规则（原来在工作台上）',
                       '以后加功能，只在这里多一行，底下不动'])))

    # ---------- 6 ----------
    B.append(('6-从更多点进去', f'从"{L}"点进去',
              f'存酒、记账、业绩原来各占底下一格，现在从"{L}"点进去：顶上一个返回，底下没有导航，里面跟现在一样。',
              pair(phone(bf('T8-老板-存酒'), '现在 · 存酒占底下一格', ''), phone(af('E1-存酒-点进去'), '以后 · 存酒'))
              + pair(phone(af('E2-记账-点进去'), '以后 · 记账', cut=True), phone(af('E3-业绩-点进去'), '以后 · 业绩', cut=True))
              + h2('交班、沽清、出品', '现在就是点进去的页，没动')
              + pair(phone(bf('T5-店员-交班'), '交班', 'now'), phone(bf('T4-沽清'), '沽清', 'now'), phone(bf('P7-出品'), '出品', 'now'), three=True)
              + h2('留着的近路')
              + lis(['点单页里的"沽清"', '结账页、已结清的桌上的"存酒"', '记账页里的"记一笔"', '看板上钱那张卡片，点"记账"', '看板待办里的"存酒即将到期"，点了进存酒'])
              + cost('代价：存酒、记账、业绩从点一下变成点两下。从单上存酒的近路没动，远的是取酒。')
              + small_note('存酒那张：顶上是画的，往下是这一页现在的真截图。记账、业绩两张只截到现在的导航上面为止，再往下跟现在一样。"记一笔"还是从底下滑出的那块面板，没画。')))

    # ---------- 7 ----------
    B.append(('7-谁看得到什么', '谁看得到什么',
              '底下几格只看一件事：岗位开没开"看营业数"。开了四格，没开三格。店里开通多少功能，底下都不变。',
              pair(phone(af('V1-更多-没开增值功能的店'), '增值功能全没开的店'), phone(af('V2-更多-只能看账的人'), '只开了"看账和提成"'), phone(af('V3-更多-能看营业数看不了账'), '能看营业数、看不了账'), three=True)
              + rule_card(f'"{L}"里每一行什么时候出来', '条件照现在，一条没改', [
                  ('交班、沽清', '人人有'),
                  ('记一笔', '店里开通了记账'),
                  ('存酒', '店里开通了存酒'),
                  ('记账', '开通了记账，岗位能看账和提成'),
                  ('业绩', '开通了业绩和提成，岗位能看营业数'),
                  ('出品', '开通了出品统计，岗位能看营业数'),
                  ('名片下面的"本班业绩"', '开通了业绩和提成，看不了营业数的人')])
              + h2('代价')
              + notes([f'存酒、记账、业绩：从点一下变成点两下（{L} → 那一行）',
                       '店员：待出品的清单、记一笔、沽清、我的业绩，都比现在多点一下',
                       f'动的比前两版大：首页、订单、{L}三处都要改，改完整套重新走查',
                       '用熟了的人要重新找。现在只有你和何吉在用，这时候挪代价最小'])
              + h2('顺带画上的两处')
              + lis(['底下那一条后面垫一层渐隐，内容到它跟前就淡掉（上一版稿子就有）', '往下划时，顶上状态栏后面也垫一层。现在内容会从时间、电量底下穿过去'])
              + h2('没动的')
              + para('每一页里面的东西、钱的规矩、谁能看什么、黑银的样子；电脑上的店铺后台。')
              + h2('这一版没画的')
              + lis(['平板横屏：先照现在，还是左边那条竖导航', '没开通记账、小结的店的看板：照现在，少"今日支出、今日结余"那一行、少小结那一张', '存酒关着（以前开过）的店：照现在，"存酒"那一行留着，页面只读',
                     f'"{L}"那一格上要不要亮红点（有没交的班、有快到期的存酒时）：没加', '"记一笔""提成规则"两块面板：照现在'])
              + h2('点头以后')
              + para('照前两次的办法：只改手机上的排法，平板照原来；改完在模拟器里整套走一遍、截图给你看，再问要不要传到体验版。设计规范里"底部导航最多五项"那一条跟着改。')))

    total = len(B)
    head = lambda extra='': '<!doctype html><html><head><meta charset="utf-8"><style>' + boards.CSS + CSS_MORE + extra + '</style></head>'
    measure = '<script>addEventListener("load", () => { document.title = "H=" + Math.ceil(document.querySelector(".bd").getBoundingClientRect().height) })</script>'
    heights = []
    for k, (name, title, summary, body) in enumerate(B):
        one = board(title, summary, body, k + 1, total)
        html = f'{BSRC}/{name}.html'
        open(html, 'w', encoding='utf8').write(head() + '<body>' + one + measure + '</body></html>')
        r = subprocess.run([b.CHROME, '--headless=new', '--disable-gpu', '--hide-scrollbars', '--window-size=900,1200', '--virtual-time-budget=3000', '--allow-file-access-from-files', '--dump-dom', b.url(html)], capture_output=True, text=True)
        m = re.search(r'<title>H=(\d+)</title>', r.stdout)
        if not m:
            raise SystemExit('量不到高度：' + name + ' ' + r.stderr[-300:])
        h = int(m.group(1))
        heights.append(h)
        b.shot(html, f'{BOARD}/{name}.png', 900, h)
        print('出图', name, h)
    # 一份 PDF，方便整份转发：一张对照图一页，每页照这一张的高度
    pages = ''.join(f'@page p{k} {{ size: 900px {h}px; margin: 0; }} .pdf .bd.p{k} {{ page: p{k}; height: {h}px; }}\n' for k, h in enumerate(heights))
    all_html = ''.join(board(title, summary, body, k + 1, total).replace('<div class="bd">', f'<div class="bd p{k}">', 1) for k, (name, title, summary, body) in enumerate(B))
    html = f'{BSRC}/全部.html'
    open(html, 'w', encoding='utf8').write(head(pages) + '<body class="pdf">' + all_html + '</body></html>')
    pdf = f'{BOARD}/{PDF_NAME}'
    if os.path.exists(pdf):
        os.remove(pdf)
    r = subprocess.run([b.CHROME, '--headless=new', '--disable-gpu', '--no-pdf-header-footer', '--virtual-time-budget=4000', '--allow-file-access-from-files', f'--print-to-pdf={pdf}', b.url(html)], capture_output=True, text=True)
    print('PDF', '出了' if os.path.exists(pdf) else '没出来：' + r.stderr[-300:])
