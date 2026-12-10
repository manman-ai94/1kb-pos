# 把 6.2 这一轮的说明、图、新界面源码、文档和整个项目的 zip 摆进一个暂存文件夹，查一遍有没有密码，再拷进谷歌云盘的同步文件夹。
# 用法：python3 pack62.py stage   只摆好、查密码
#       python3 pack62.py push    把暂存文件夹拷进谷歌云盘（先 stage 过、查过没问题）
import os, sys, re, io, glob, shutil, zipfile, fnmatch

ROOT = '/Users/man/酒吧收银系统'
NAME = '1Kb酒吧收银-给Gemini-2026-12-10'
STAGE = '/private/tmp/claude-501/s/782216274170/scratchpad/' + NAME
ZIPNAME = '1Kb酒吧收银-整个项目-2026-12-10.zip'

# ---- 不进包的 ----
SKIP_DIRS = {'.git', '.claude', 'node_modules', 'target', 'dist', 'unpackage', '.idea', '.vscode', '__pycache__'}
SKIP_TOP = {'备份', '数据库备份'}
SKIP_FILES = {
    '代码/.env.local', '代码/.env.tiyan', '代码/本机测试账号.md', '代码/体验环境账号.md', '代码/给何吉的留言.txt',
}
SKIP_PAT = ['*.jar', '*.log', '*.sql.gz', '.DS_Store', 'shop.json']

def wanted(rel):
    parts = rel.split('/')
    if parts[0] in SKIP_TOP: return False
    if any(p in SKIP_DIRS for p in parts[:-1]): return False
    if rel in SKIP_FILES: return False
    if rel.startswith('代码/logs/'): return False
    if any(fnmatch.fnmatch(parts[-1], p) for p in SKIP_PAT): return False
    return True

def project_files():
    out = []
    for d, dirs, files in os.walk(ROOT):
        rel_d = os.path.relpath(d, ROOT)
        dirs[:] = [x for x in dirs if x not in SKIP_DIRS and not (rel_d == '.' and x in SKIP_TOP)]
        for f in files:
            rel = os.path.normpath(os.path.join(rel_d, f))
            p = os.path.join(d, f)
            if os.path.islink(p) or not os.path.isfile(p): continue
            if wanted(rel): out.append(rel)
    return sorted(out)

# ---- 要查的密码：只取值、不显示 ----
def secrets():
    vals = {}
    for f, label in [('代码/体验环境账号.md', '体验环境账号的密码'), ('代码/本机测试账号.md', '本机测试账号的密码')]:
        try:
            for l in io.open(os.path.join(ROOT, f), encoding='utf-8'):
                if l.startswith('|'):
                    c = [x.strip() for x in l.split('|')]
                    if len(c) > 3 and c[3] and c[3] not in ('密码', '---') and len(c[3]) >= 6: vals[c[3]] = label
        except FileNotFoundError: pass
    for f in ['代码/.env.local', '代码/.env.tiyan']:
        try:
            for l in io.open(os.path.join(ROOT, f), encoding='utf-8'):
                m = re.match(r'\s*([A-Z0-9_]+)\s*=\s*(.+?)\s*$', l)
                if m and re.search(r'PASSWORD|SECRET|TOKEN|KEY', m.group(1)) and len(m.group(2)) >= 6 and m.group(2) not in ('0', '1', 'true', 'false'):
                    vals[m.group(2).strip('"\'')] = f + ' 里的 ' + m.group(1)
        except FileNotFoundError: pass
    return vals

PATTERNS = [
    (re.compile(r'[A-Za-z0-9._-]{3,}@(outlook|hotmail|gmail|qq|163|126|icloud)\.com'), '像邮箱的'),
    (re.compile(r'BEGIN (OPENSSH|RSA|EC) PRIVATE KEY'), '私钥'),
    (re.compile(r'mp\.weixin\.qq\.com[^\s"\']*token=\d{6,}'), '小程序后台的页面令牌'),
]
TEXT_EXT = {'.md', '.txt', '.json', '.js', '.mjs', '.ts', '.vue', '.java', '.xml', '.yaml', '.yml', '.sql', '.sh', '.py', '.html', '.css', '.scss', '.env', '.properties', '.csv', '.svg', '.conf', '.cnf', ''}

def scan(paths, base):
    vals = secrets()
    hits = []
    n = 0
    for rel in paths:
        p = os.path.join(base, rel)
        ext = os.path.splitext(rel)[1].lower()
        if ext not in TEXT_EXT and not os.path.basename(rel).startswith('.env') and os.path.basename(rel) not in ('Caddyfile.pos',): continue
        try:
            if os.path.getsize(p) > 30 * 1024 * 1024: continue
            s = io.open(p, encoding='utf-8', errors='ignore').read()
        except Exception: continue
        n += 1
        for v, label in vals.items():
            if v in s: hits.append((label, rel, s.count(v)))
        for rx, label in PATTERNS:
            if rx.search(s): hits.append((label, rel, len(rx.findall(s))))
    return n, hits, len(vals)

def copy(src, dst):
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    shutil.copy2(src, dst)

def copytree(src, dst):
    for d, dirs, files in os.walk(src):
        dirs[:] = [x for x in dirs if x not in SKIP_DIRS]
        for f in files:
            if f == '.DS_Store': continue
            sp = os.path.join(d, f)
            copy(sp, os.path.join(dst, os.path.relpath(sp, src)))

def stage():
    if os.path.exists(STAGE): sys.exit('暂存文件夹已经在了，先看一眼再说：' + STAGE)
    os.makedirs(STAGE)
    R = lambda *a: os.path.join(ROOT, *a)
    S = lambda *a: os.path.join(STAGE, *a)
    # 说明
    copy(R('文档/给Gemini-6.2这一轮改了什么-2026-12-10.md'), S('这一轮改了什么-详细.md'))
    copy('/Users/man/酒吧收银系统/文档/给Gemini-先看我-2026-12-10.md', S('先看我.md'))
    # 1 并排看
    G = R('界面稿/6.2-终极重画')
    for f in sorted(glob.glob(G + '/并排对比/*.jpg') + glob.glob(G + '/并排对比/*.png')):
        copy(f, S('1-原型和小程序并排看', '原型对我们的代码（原型的演示数据，网页版）', os.path.basename(f)))
    for f in sorted(glob.glob(G + '/小程序里/镜像店/*.png')):
        copy(f, S('1-原型和小程序并排看', '小程序连真后端（镜像店，模拟器）', os.path.basename(f)))
    for f in sorted(glob.glob(G + '/小程序里/真-3[1-5]*.png')):
        copy(f, S('1-原型和小程序并排看', '预订锁台（真数据，模拟器）', os.path.basename(f)))
    # 2 源码
    A = R('代码/app/src')
    copytree(A + '/v62', S('2-新界面的源码', 'v62'))
    copytree(A + '/pages/live62', S('2-新界面的源码', 'pages', 'live62'))
    copytree(A + '/pages/guest', S('2-新界面的源码', 'pages', 'guest'))
    copy(A + '/api/bar.ts', S('2-新界面的源码', 'api', 'bar.ts'))
    copy(A + '/styles/tw62.css', S('2-新界面的源码', 'styles', 'tw62.css'))
    copy(G + '/工具/make_tw.py', S('2-新界面的源码', '生成样式的脚本-make_tw.py'))
    copy(G + '/小程序里/脚本/镜像店-建店.mjs', S('2-新界面的源码', '照原型数据造店的脚本-镜像店-建店.mjs'))
    B = R('代码/backend/yudao-module-bar/src/main/java/cn/iocoder/yudao/module/bar/service')
    for n in ['BarReservationService', 'BarGuestService', 'BarLiveService', 'BarPayService', 'BarOrderService', 'BarShiftService', 'BarStatsService']:
        copy(os.path.join(B, n + '.java'), S('2-新界面的源码', '后端的几个服务', n + '.java'))
    for f in sorted(glob.glob(R('代码/backend/sql/bar/0[567]*.sql'))):
        if os.path.basename(f) >= '058': copy(f, S('2-新界面的源码', '这一轮的建表脚本', os.path.basename(f)))
    # 3 文档
    copy(G + '/1kb_handoff_for_opus.md', S('3-文档', 'Gemini 的交接文档-1kb_handoff_for_opus.md'))
    copy(G + '/1kb_pos_redesign_studio.html', S('3-文档', 'Gemini 的原型-1kb_pos_redesign_studio.html'))
    copy(R('文档/整改/6.2-新定的规矩-待你核对.md'), S('3-文档', '替用户定的规矩（67 条，待核对）.md'))
    copy(R('文档/整改/进度记录.md'), S('3-文档', '进度记录（全部，6.2 在最后）.md'))
    copy(R('文档/06-设计规范.md'), S('3-文档', '06-设计规范.md'))
    copy(R('文档/02-系统设计.md'), S('3-文档', '02-系统设计.md'))
    copy(A + '/v62/搬运规矩.md', S('3-文档', '原样搬的规矩-搬运规矩.md'))
    copy(G + '/并排对比/量/说明.md', S('3-文档', '怎么跟原型逐项比对.md'))
    # 整个项目的 zip（文件名按 UTF-8 存）
    files = project_files()
    with zipfile.ZipFile(S(ZIPNAME), 'w', zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for rel in files: z.write(os.path.join(ROOT, rel), '酒吧收银系统/' + rel)
    bad = zipfile.ZipFile(S(ZIPNAME)).testzip()
    print('zip：', len(files), '个文件，', round(os.path.getsize(S(ZIPNAME)) / 1048576, 1), 'MB，解压测试', '完好' if bad is None else '坏了：' + bad)
    # 查密码：项目那一份、暂存文件夹里另拷的那几份
    n1, h1, nv = scan(files, ROOT)
    staged = [os.path.relpath(os.path.join(d, f), STAGE) for d, _, fs in os.walk(STAGE) for f in fs if f != ZIPNAME]
    n2, h2, _ = scan(staged, STAGE)
    print('要查的密码一共', nv, '个；项目那一份查了', n1, '个文本文件，另拷的查了', n2, '个')
    for label, rel, c in h1: print('  【项目】', label, '｜', rel, '｜', c, '处')
    for label, rel, c in h2: print('  【另拷的】', label, '｜', rel, '｜', c, '处')
    if not h1 and not h2: print('  一个都没有')
    print('暂存文件夹里：', len(staged) + 1, '个文件')

def push():
    cands = glob.glob(os.path.expanduser('~/Library/CloudStorage/GoogleDrive-*/我的云端硬盘'))
    if len(cands) != 1: sys.exit('谷歌云盘的同步文件夹不是正好一个')
    dst = os.path.join(cands[0], NAME)
    if os.path.exists(dst): sys.exit('云盘里已经有同名的文件夹，不覆盖')
    shutil.copytree(STAGE, dst)
    n = sum(len(fs) for _, _, fs in os.walk(dst))
    z = os.path.join(dst, ZIPNAME)
    print('拷进去了：', n, '个文件；zip', os.path.getsize(z), '字节，跟暂存的', '一样' if os.path.getsize(z) == os.path.getsize(os.path.join(STAGE, ZIPNAME)) else '不一样')

if __name__ == '__main__':
    {'stage': stage, 'push': push}[sys.argv[1]]()
