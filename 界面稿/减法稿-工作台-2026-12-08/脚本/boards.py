# 对照图：每一张讲一处改动，左边"改前"的真截图、右边"改后"，下面几句话。由 build.py boards 调用。
# 图上写的几个数（几屏高）是从 改前/量的结果*.json、改后/量的结果.json 里读的，不是手打的。
import json, os, re, subprocess

CSS = '''
html, body { margin: 0; background: #0b0b0c; }
body { width: 900px; font-family: -apple-system, 'PingFang SC', sans-serif; color: #f3f3f5; -webkit-font-smoothing: antialiased; -webkit-print-color-adjust: exact; print-color-adjust: exact; }
.bd { box-sizing: border-box; width: 900px; padding: 56px 44px 56px; background: #0b0b0c; }
.kicker { font-size: 23px; line-height: 30px; color: #85858c; }
h1 { margin: 10px 0 0; font: 600 56px/70px 'Songti SC', 'STSong', serif; letter-spacing: 0.04em; color: #fff; }
.sum { margin-top: 12px; font-size: 30px; line-height: 44px; color: #b9b9c0; }
.sum b { color: #fff; font-weight: 600; white-space: nowrap; }
.pair { margin-top: 36px; display: flex; gap: 28px; justify-content: center; align-items: flex-start; }
.pair.is-3 { gap: 22px; }
.tag { height: 40px; display: flex; align-items: center; gap: 10px; font-size: 25px; color: #85858c; margin-bottom: 14px; white-space: nowrap; }
.is-3 .tag { font-size: 22px; }
.tag .d { width: 10px; height: 10px; border-radius: 5px; background: #55575e; flex: none; }
.tag.is-after { color: #f3f3f5; font-weight: 600; }
.tag.is-after .d { background: #3dd68c; }
.tag.is-now .d { background: #f3f3f5; }
.ph { width: 390px; border-radius: 44px; overflow: hidden; border: 1px solid #2c2c30; background: #000; }
.ph img { display: block; width: 100%; aspect-ratio: 390 / 844; }
.is-3 .ph { width: 256px; border-radius: 30px; }
/* 总览：两张从头到尾的长图并排，中间一条虚线标出第一屏到哪 */
.longs { margin-top: 36px; position: relative; display: flex; gap: 36px; justify-content: center; align-items: flex-start; }
.longs .ph { width: 260px; border-radius: 30px; }
.longs .ph img { aspect-ratio: auto; }
.fold { position: absolute; left: 0; right: 0; border-top: 2px dashed rgba(242, 181, 68, 0.75); }
.fold span { position: absolute; right: 0; bottom: 8px; font-size: 20px; line-height: 26px; color: #f2b544; }
.stats { margin-top: 30px; display: grid; grid-template-columns: repeat(4, 1fr); gap: 12px; }
.stat { padding: 18px 16px 20px; border-radius: 20px; background: linear-gradient(180deg, #1e1e21 0%, #151517 100%); border: 1px solid rgba(255, 255, 255, 0.09); }
.stat-l { font-size: 21px; line-height: 28px; color: #85858c; }
.stat-v { margin-top: 8px; font: 600 31px/40px 'Songti SC', 'STSong', serif; color: #fff; white-space: nowrap; }
.stat-v s { text-decoration: none; font-weight: 400; color: #85858c; }
.stat-v i { font-style: normal; font-size: 20px; margin: 0 5px; color: #55575e; }
.stat-v small { font: 400 20px -apple-system, 'PingFang SC', sans-serif; margin-left: 4px; color: #b9b9c0; }
.notes { margin-top: 34px; }
.n { display: flex; gap: 16px; font-size: 29px; line-height: 43px; color: #d9d9de; padding: 9px 0; }
.n i { flex: none; width: 38px; height: 38px; margin-top: 3px; border-radius: 19px; background: rgba(255, 255, 255, 0.1); font: normal 600 21px/38px -apple-system, sans-serif; text-align: center; color: #fff; }
.cost { margin-top: 20px; padding: 18px 24px; border-radius: 20px; background: rgba(242, 181, 68, 0.1); border: 1px solid rgba(242, 181, 68, 0.35); font-size: 27px; line-height: 40px; color: #f2b544; }
.strip-note { margin-top: 22px; font-size: 23px; line-height: 34px; color: #85858c; }
.h2 { margin-top: 44px; font: 600 34px/46px 'Songti SC', 'STSong', serif; letter-spacing: 0.04em; color: #fff; }
.q { margin-top: 26px; padding: 26px 28px; border-radius: 24px; background: linear-gradient(180deg, #1e1e21 0%, #151517 100%); border: 1px solid rgba(255, 255, 255, 0.09); }
.q-t { font: 600 34px/46px 'Songti SC', 'STSong', serif; color: #fff; }
.q-p { margin-top: 12px; font-size: 28px; line-height: 43px; color: #b9b9c0; }
.q-r { margin-top: 16px; padding-top: 16px; border-top: 1px solid rgba(255, 255, 255, 0.08); font-size: 28px; line-height: 43px; color: #f3f3f5; }
.pdf .bd { page-break-after: always; overflow: hidden; }
'''

KICK = '1Kb · 减法稿 · 老板工作台 · 2026-12-08'
PDF_NAME = '1Kb-减法稿-老板工作台.pdf'


def run(b):
    BEFORE, AFTER, BOARD, BSRC = b.BEFORE, b.AFTER, b.BOARD, b.BSRC
    os.makedirs(BSRC, exist_ok=True)
    bf = lambda n: b.url(f'{BEFORE}/{n}.png')
    af = lambda n: b.url(f'{AFTER}/{n}.png')
    # 几屏高：改前是模拟器里量的，改后是拼出来的静态页量的
    H = b.H
    before_h = json.load(open(f'{BEFORE}/量的结果.json', encoding='utf8'))[0]['pageH']
    before_closed_h = json.load(open(f'{BEFORE}/量的结果-打烊以后.json', encoding='utf8'))[0]['pageH']
    after = json.load(open(f'{AFTER}/量的结果.json', encoding='utf8'))['heights']
    after_h, after_closed_h = after['A9-整页'], after['C9-打烊以后-整页']
    scr = lambda h: f'{h / H:.2f}'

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
        tag = {'': 'tag', 'after': 'tag is-after', 'now': 'tag is-now'}[kind]
        return f'<div><div class="{tag}"><span class="d"></span>{cq(label)}</div><div class="ph"><img src="{src}"></div></div>'

    def notes(items):
        return '<div class="notes">' + ''.join(f'<div class="n"><i>{k + 1}</i><div>{cq(t)}</div></div>' for k, t in enumerate(items)) + '</div>'

    def board(title, summary, body, n, total, style=''):
        return f'<div class="bd"{style}><div class="kicker">{KICK} · {n} / {total}</div><h1>{cq(title)}</h1><div class="sum">{cq(summary)}</div>{body}</div>'

    def stat(label, was, now, unit=''):
        return f'<div class="stat"><div class="stat-l">{label}</div><div class="stat-v"><s>{was}</s><i>→</i>{now}<small>{unit}</small></div></div>'

    LONG_W = 260
    fold_top = 54 + round(H * LONG_W / b.W)  # 小标签那一行高 54，下面才是图

    B = []
    B.append(('1-总览', '老板工作台',
              f'登录后的第一屏。现在从头划到底要 <b>{scr(before_h)} 屏</b>，改后 <b>{scr(after_h)} 屏</b>；钱和待办都在第一屏。样子不变，数怎么算不变。',
              '<div class="longs">' + phone(bf('整页-营业中'), '改前 · 从头到尾') + phone(af('A9-整页'), '改后 · 从头到尾', 'after')
              + f'<div class="fold" style="top: {fold_top}px"><span>第一屏到这里</span></div></div>'
              + '<div class="stats">' + stat('从头到尾', scr(before_h), scr(after_h), '屏') + stat('分成几块', '9', '4', '块') + stat('页面上的数', '44', '19', '个') + stat('能点的样子', '7', '2', '种') + '</div>'
              + '<div class="h2">改了五处</div>'
              + notes(['钱：实收、今日支出、今日结余，三张卡片合成一张', '待办：从第二屏提到钱的下面', '小结：只露第一句，点开看全文',
                       '收款方式、赠送退单退款、出品、本班：各收成一行，点开还是原来那一块', '店员业绩：这一页不放了，底下导航的"业绩"里就是它'])
              + '<div class="h2">没动的</div><div class="sum" style="margin-top: 10px">黑银的样子、每个数怎么算、谁能看什么；店员看到的那一版工作台、平板横屏。</div>'
              + '<div class="strip-note">“改前”是在微信开发者工具的模拟器里用临时测试店实拍的；“改后”是用应用自己的样式拼出来的图，还没做成能点的。</div>'))

    B.append(('2-钱和待办', '① 钱和待办', '第一屏只放两件事：今晚的钱，要处理的事。',
              '<div class="pair">' + phone(bf('B0'), '改前 · 第一屏') + phone(af('A0-第一屏'), '改后 · 第一屏', 'after') + '</div>'
              + notes(['实收、今日支出、今日结余合成一张卡片，实收的数字放大一号', '待办原来在第二屏，要划过小结和收款方式才看到；现在紧跟在钱下面',
                       '走势留着，矮了一半', '待办那几行一个字没改'])))

    B.append(('3-小结', '② 小结', '平时只露第一句，点开看全文。',
              '<div class="pair is-3">' + phone(bf('B0'), '改前') + phone(af('A1-划到底'), '改后 · 平时一行', 'after') + phone(af('A2-点开小结'), '改后 · 点开', 'after') + '</div>'
              + notes(['现在它占了第一屏的下半截，把待办挤到了第二屏', '营业的时候它写的是昨天的事。挪到待办下面，不跟今天的数挨在一起',
                       '点开还是原来那几句，翻前一天、后一天的箭头也在里面'])
              + '<div class="cost">代价：第二句往后，要点一下才看到。</div>'))

    B.append(('4-其余收成一列', '③ 其余的收成一列', '收款方式、赠送退单退款、出品、本班，四块变四行；上面加一行"今日订单"。',
              '<div class="pair is-3">' + phone(bf('B1'), '改前 · 第二屏') + phone(bf('B3'), '改前 · 划到底') + phone(af('A1-划到底'), '改后 · 划到底', 'after') + '</div>'
              + notes(['一行留一个最要紧的数，点了才看细的', '赠送、退单、退款三个数留在行上；有出品后退的，"退单"前面亮一个红点', '收款方式留一条比例条',
                       '"交班"按钮变成"本班"那一行，点了一样进交班页', '"今日订单"原来是"店员业绩"标题右边的一行小字，现在单独一行'])
              + '<div class="cost">代价：收款方式的明细、谁出品后退的、优惠用了几次，都要多点一下。</div>'))

    B.append(('5-点开', '③ 点开还是原来那一块', '从底下滑出来，有多少内容就多高。',
              '<div class="pair">' + phone(af('A3-点开收款方式'), '改后 · 点"收款方式"', 'after') + phone(af('A4-点开赠送退单退款'), '改后 · 点"赠送 退单 退款"', 'after') + '</div>'
              + notes(['收款方式：比例条、每种收了多少，跟现在那张卡片一样', '赠送、退单、退款：三格、谁出品后退的、优惠用了几次，跟现在一样；三格点了照旧进今日订单里对应的那一段',
                       '今日订单、出品、本班三行，点了直接进现在就有的那一页'])))

    B.append(('6-店员业绩', '④ 店员业绩', '这一页不放了。底下导航的"业绩"里就是这张排行，还能切本周、本月。',
              '<div class="pair">' + phone(bf('B2'), '改前 · 工作台上的这一块') + phone(bf('P1-业绩'), '底下导航"业绩" · 现在就有', 'now') + '</div>'
              + notes(['同一张排行现在有两份：工作台上一份，"业绩"页一份', '看得到这一版工作台的人，都看得到"业绩"页', '打烊后的小结里也有一句"谁卖得最多"'])
              + '<div class="q"><div class="q-t">要你定：店员业绩还放不放在工作台上</div>'
              '<div class="q-p">建议不放。</div>'
              '<div class="q-r">想留的话，收成一行“店员业绩　小周最多 ¥1,734”，放在“今日订单”下面，点了进“业绩”页。</div></div>'))

    B.append(('7-打烊以后', '打烊以后', f'交了班再打开：钱、待办、今天的小结，一屏看完。从头到尾 <b>{scr(before_closed_h)} 屏 → {scr(after_closed_h)} 屏</b>。',
              '<div class="pair is-3">' + phone(bf('C0'), '改前 · 第一屏') + phone(af('C0-打烊以后-第一屏'), '改后 · 第一屏', 'after') + phone(af('C2-打烊以后-点开小结'), '改后 · 点开小结', 'after') + '</div>'
              + notes(['现在打烊后小结有五句，把这一页别处的数又写了一遍：收了多少、花了多少、出了几份、谁卖得最多、送了退了多少', '改后小结只露一句，点开看全文',
                       '"本班"那一行写"未开班"，点了照旧进交班页',
                       '露出来的这一句跟上面的实收是同一个数。小结的句子这一版没改写'])))

    B.append(('8-代价和没动的', '代价和没动的', '省下来的地方，都是把"一眼看到"换成了"点一下看到"。列在这里，你们看值不值。',
              '<div class="h2">要多点一下才看到的</div>'
              + notes(['收款方式每种收了多少', '谁出品后退了几份、优惠用了几次', '小结第二句往后', '每个店员卖了多少（点底下的"业绩"）', '出品下面那行小字：哪款最多、送了几份'])
              + '<div class="h2">没动的</div><div class="sum" style="margin-top: 10px">黑银的样子、每个数怎么算、谁能看什么、待办那几行、今天 / 本周 / 本月的切换。</div>'
              + '<div class="h2">这一版没碰的</div><div class="sum" style="margin-top: 10px">店员看到的那一版工作台、平板横屏、记账页、业绩页、今日订单页。</div>'
              + '<div class="h2">点头以后</div><div class="sum" style="margin-top: 10px">跟上次一样：只改手机上的排法，平板照原来；改完在模拟器里走一遍、截图给你看，再问要不要传到体验版。</div>'))

    total = len(B)
    head = lambda extra='': '<!doctype html><html><head><meta charset="utf-8"><style>' + CSS + extra + '</style></head>'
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
