#!/bin/bash
# 打"连体验环境"的小程序包：给何吉体验、上传到微信用的就是这一份（app/dist/tiyan/mp-weixin）。
# 用法（在 代码/ 里）：bash scripts/build-mp-tiyan.sh
# （2026-12-08 加了一条核对：包里不许有 ??、?. 这两种新写法，开发者工具上传时不认，第一次上传就是被它拦的。）
# 做三件事：
#   1. 编译（--mode tiyan，接口地址读 app/.env.tiyan）；输出到单独的文件夹，不冲掉开发者工具平时开着的那份（dist/build/mp-weixin，连本机后端）
#   2. 把这一份的"域名校验"打开：开发者工具的模拟器就跟真手机一样，只放行小程序后台登记过的域名。
#      manifest.json 里是关着的（本机那份连的是 http://127.0.0.1，要关着），所以每次编译完在这里改编译出来的这一份。
#      这个开关只管开发者工具的模拟器，不影响传上去的包：真手机上一律校验
#   3. 核对：AppID、接口地址、包里没有本机地址、包有多大（主包上限 2 MB，这里按文件的实际字节数算，最后以开发者工具上传时报的为准）
# 上传不在这里做：上传是把代码发到微信的服务器，每次都要先问用户（见 说明.md"怎么在微信开发者工具里跑小程序"）。
set -euo pipefail
cd "$(dirname "$0")/../app"
OUT=dist/tiyan/mp-weixin

node node_modules/@dcloudio/vite-plugin-uni/bin/uni.js build -p mp-weixin --mode tiyan --outDir "$OUT" 2>&1 | grep -v "新版本" | tail -3

python3 - "$OUT" .env.tiyan <<'PY'
import io, json, os, re, sys

out, env_file = sys.argv[1], sys.argv[2]

# 接口地址：照 .env.tiyan 里写的核对
want = None
for line in io.open(env_file, encoding='utf-8'):
    m = re.match(r'\s*VITE_API_BASE\s*=\s*(\S+)', line)
    if m:
        want = m.group(1)
if not want:
    sys.exit('app/.env.tiyan 里没有 VITE_API_BASE')

# 打开域名校验（只改编译出来的这一份）
cfg = os.path.join(out, 'project.config.json')
s = io.open(cfg, encoding='utf-8').read()
s2, n = re.subn(r'("urlCheck"\s*:\s*)false', r'\1true', s)
if n:
    io.open(cfg, 'w', encoding='utf-8').write(s2)
    s = s2
if not re.search(r'"urlCheck"\s*:\s*true', s):
    sys.exit('project.config.json 里没找到 urlCheck，域名校验没打开')
appid = re.search(r'"appid"\s*:\s*"([^"]*)"', s).group(1)
es6 = re.search(r'"es6"\s*:\s*(true|false)', s).group(1)

# 包里的接口地址、有没有本机地址、有多大（按微信官方分包规则分别核算主包与各分包体积）
app_json_path = os.path.join(out, 'app.json')
sub_roots = []
if os.path.exists(app_json_path):
    aj = json.loads(io.open(app_json_path, encoding='utf-8').read())
    for sp in aj.get('subPackages', aj.get('subpackages', [])):
        r = str(sp.get('root', '')).strip('/')
        if r:
            sub_roots.append(r)

total = main_bytes = demo = files = 0
sub_bytes = {r: 0 for r in sub_roots}
has_api = False
local_hits = []
new_syntax = []
dom_hits = []
for root, _, names in os.walk(out):
    rel_dir = os.path.relpath(root, out)
    hit_sub = next((sr for sr in sub_roots if rel_dir == sr or rel_dir.startswith(sr + '/')), None)
    for name in names:
        p = os.path.join(root, name)
        b = os.path.getsize(p)
        total += b
        if hit_sub:
            sub_bytes[hit_sub] += b
        else:
            main_bytes += b
        files += 1
        if '/static/demo' in root:
            demo += b
        if name.endswith('.js'):
            t = io.open(p, encoding='utf-8', errors='ignore').read()
            if want in t:
                has_api = True
            if '127.0.0.1:48080' in t or 'localhost:48080' in t:
                local_hits.append(p)
            # ?? 和 ?.（后面不是数字，免得把 a?.5:b 这种三元写法算进来）
            n_new = len(re.findall(r'\?\?', t)) + len(re.findall(r'\?\.(?!\d)', t))
            if n_new:
                new_syntax.append('%s（%d 处）' % (os.path.relpath(p, out), n_new))
            rel = os.path.relpath(p, out)
            if rel != 'common/vendor.js':
                n_dom = len(re.findall(r'\bdocument\.|\bnew\s+Image\s*\(', t))
                if n_dom:
                    dom_hits.append('%s（%d 处）' % (rel, n_dom))

problems = []
if not has_api:
    problems.append('包里没找到体验环境的接口地址 ' + want)
if local_hits:
    problems.append('包里有本机地址：' + '、'.join(local_hits))
if es6 != 'false':
    problems.append('es6 没关（开着会让开发者工具把压缩过的代码再转一遍，页面报错）')
if new_syntax:
    problems.append('包里有开发者工具上传时不认的新写法（??、?.）：' + '、'.join(new_syntax)
                    + '。看 app/vite.config.ts 的 build.target')
if dom_hits:
    problems.append('小程序产物残留浏览器 DOM 写法（document. / new Image(）：' + '、'.join(dom_hits))
if main_bytes > 2 * 1024 * 1024:
    problems.append('主包超过 2 MB 了（%.2f MB）' % (main_bytes / 1024 / 1024))
for sr, sb in sub_bytes.items():
    if sb > 2 * 1024 * 1024:
        problems.append('分包 %s 超过 2 MB 了（%.2f MB）' % (sr, sb / 1024 / 1024))
if total > 20 * 1024 * 1024:
    problems.append('总包超过 20 MB 了（%.2f MB）' % (total / 1024 / 1024))

print('AppID      ', appid)
print('接口地址   ', want)
print('域名校验   ', '开着（模拟器跟真手机一样只放行后台登记过的域名）')
print('新写法     ', '没有 ??、?.（开发者工具上传时会查）' if not new_syntax else '有，见下面')
sub_desc = ' + '.join('%s %.2f MB' % (sr, sb / 1024 / 1024) for sr, sb in sub_bytes.items())
if sub_desc:
    print('包的大小   ', '总 %.2f MB（主包 %.2f MB + 分包 %s），%d 个文件，其中演示照片 %.2f MB（单包上限 2 MB）' % (total / 1024 / 1024, main_bytes / 1024 / 1024, sub_desc, files, demo / 1024 / 1024))
else:
    print('包的大小   ', '%.2f MB，%d 个文件，其中演示照片 %.2f MB（主包上限 2 MB）' % (total / 1024 / 1024, files, demo / 1024 / 1024))
if problems:
    print('\n有问题：')
    for x in problems:
        print('  - ' + x)
    sys.exit(1)
print('核对过了：', os.path.abspath(out))
PY
