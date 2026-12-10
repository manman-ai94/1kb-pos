// 给 Gemini 复验用的补图（2026-12-10）：在模拟器里登录镜像店，把修过的和上次漏截的商家端 9 屏、客人端 8 屏截下来。
// 镜像店是临时的（镜像店-建店.mjs 建的），所以这里会真点、真改：客人端要先让邻桌送一杯、自己点一杯付掉，才截得到赠饮和票根。
// 只开页面、开面板，不点任何会写数据的按钮。密码从 代码/本机测试账号.md 读，不打印。
// 用法（在 代码/ 里，开发者工具开着 dist/build/mp-weixin、自动化端口 9420）：node <本文件> [账号，默认 erlou]
import { readFileSync, readdirSync } from 'node:fs'
import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'
// 第一个参数是账号名（本机演示店的）；给的是 .json 文件就读里面的账号（镜像店-建店.mjs、真数据-建店.mjs 存的那种），截图名字前面是"镜像-"
const arg = process.argv[2] || 'erlou'
const fromFile = arg.endsWith('.json') ? JSON.parse(readFileSync(arg, 'utf8')) : null
const who = fromFile ? '镜像' : arg
const row = fromFile ? [, , fromFile.username, fromFile.password] : readFileSync('/Users/man/酒吧收银系统/代码/本机测试账号.md', 'utf8').split('\n').filter((l) => l.startsWith('|')).map((l) => l.split('|').map((s) => s.trim())).find((r) => r[2] === who)
const O = '/Users/man/酒吧收银系统/界面稿/6.2-终极重画/小程序里/' + (fromFile ? '镜像店/' : '演示店/') + who + '-'
const api = null
const V = '/Users/man/酒吧收银系统/代码/app/src/v62/'
const names = (d) => readdirSync(V + d).filter((f) => f.endsWith('.vue')).map((f) => f.slice(0, -4))
const TAGS = [...names('').map((n) => 'v62\\/' + n), ...names('views').map((n) => 'v62\\/views\\/' + n), ...names('overlays').map((n) => 'v62\\/overlays\\/' + n)]
const mp = await connect(9420)
await mp.go('/pages/login/index'); await sleep(1500)
console.log('登录后到', await mp.loginWith(row[2], row[3]))
await mp.go('/pages/live62/index'); await sleep(3500)
let p = await mp.page()
// 换了页面（客人端和店员端来回切）以后，要重新认一下现在是哪一页
const goPage = async (url) => { await mp.go(url); await sleep(3500); p = await mp.page() }
async function scopes() {
  const out = []; let layer = [null]
  for (let depth = 0; depth < 5 && layer.length; depth++) {
    const next = []
    for (const r of layer) for (const tag of TAGS) {
      const l = r ? (await mp.send('Element.getElements', { elementId: r.elementId, pageId: p.pageId, nodeId: r.nodeId, selector: tag })).elements
                  : (await mp.send('Page.getElements', { selector: tag, pageId: p.pageId })).elements
      for (const e of l) { out.push(e); next.push(e) }
    }
    layer = next
  }
  return out
}
const textOf = async (e) => ((await mp.send('Element.getDOMProperties', { elementId: e.elementId, pageId: p.pageId, names: ['innerText'] })).properties[0] || '').replace(/\s+/g, ' ').trim()
async function all(selector) {
  const out = []
  for (const r of await scopes()) for (const e of (await mp.send('Element.getElements', { elementId: r.elementId, pageId: p.pageId, nodeId: r.nodeId, selector })).elements) out.push({ e, t: await textOf(e) })
  return out
}
async function tap(selector, text, nth = 0) {
  const l = (await all(selector)).filter((x) => x.t.includes(text))
  if (!l[nth]) throw new Error('找不到 ' + selector + ' 写着 ' + text)
  await mp.send('Element.tap', { elementId: l[nth].e.elementId, pageId: p.pageId }); await sleep(1600); return l[nth].t
}
async function type(nth, value) {
  const l = await all('input')
  if (!l[nth]) throw new Error('找不到第 ' + nth + ' 个输入框，共 ' + l.length)
  await mp.send('Element.callFunction', { elementId: l[nth].e.elementId, pageId: p.pageId, functionName: 'input.input', args: [String(value)] }); await sleep(300)
}
let ok = 0, bad = 0
const check = (label, good, extra = '') => { good ? ok++ : bad++; console.log((good ? '对  ' : '不对 ') + label + (extra ? '  ' + extra : '')) }
const orderOf = async (no) => (await api('/bar/order/open-list')).find((o) => o.tableNo === no && o.onTable)
const nav = (label) => tap('.flex-1.py-2.rounded-full', label)

import { call, barLogin, loadEnv, login } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const OUT = process.argv[3]
if (!fromFile || !OUT) throw new Error('用法：node 镜像店-补图.mjs <镜像店的账号文件> <截图放哪个文件夹>')
const A = await barLogin(fromFile.username, fromFile.password)
const get = async (path, query) => { const r = await call('GET', path, { ...A, query }); if (r.code !== 0) throw new Error(path + ' ' + r.msg); return r.data }
const shot = async (name) => { await sleep(700); await mp.shot(OUT + '/' + name + '.png'); console.log('拍了', name) }
const close = async () => { for (const sel of ['.as-btn-c', '.btn-dark', '.as-btn']) { const l = (await all(sel)).filter((x) => x.t === '✕'); if (l[0]) { await mp.send('Element.tap', { elementId: l[0].e.elementId, pageId: p.pageId }); await sleep(700); return } } console.log('  （没找到关闭）') }
const back = async () => { for (const sel of ['.as-btn-c', '.rounded-full', '.btn-dark']) { const l = (await all(sel)).filter((x) => x.t === '‹'); if (l[0]) { await mp.send('Element.tap', { elementId: l[0].e.elementId, pageId: p.pageId }); await sleep(900); return } } console.log('  （没找到返回）') }
const pick = async (idx, v) => { const l = await all('picker'); await mp.send('Element.triggerEvent', { elementId: l[idx].e.elementId, pageId: p.pageId, type: 'change', detail: { value: v } }); await sleep(400) }

// 临时店的名字带一串随机尾巴（夜航船酒馆A-xxxx），客人端顶上和战报上会折成两行、跟原型对不上：
// 截图这一会儿把店名改成原型里的"夜航船酒馆"，截完（哪怕中途出错）改回去，删店脚本才认得它。
const env = loadEnv()
const rootId = (await call('GET', '/system/tenant/get-id-by-name', { query: { name: env.BARPOS_ADMIN_TENANT } })).data
const root = { tenantId: rootId, token: await login(rootId, env.BARPOS_ADMIN_USER, env.BARPOS_ADMIN_PASSWORD) }
const T = (await call('GET', '/system/tenant/get', { ...root, query: { id: fromFile.tenantId } })).data
if (!T || !T.name.startsWith('夜航船酒馆A-')) throw new Error('这不是镜像店-建店.mjs 建的临时店，不动它：' + (T && T.name))
const rename = async (name) => { const r = await call('PUT', '/system/tenant/update', { ...root, body: { ...T, name } }); console.log('店名改成', name, '→', r.code, r.msg || ''); return r.code === 0 }
await rename('夜航船酒馆')
try {
// ---------- 商家端 9 屏 ----------
await nav('看板'); await sleep(2500); await shot('01-看板-今晚')
await tap('.card-metal', '支出'); await shot('02-支出明细'); await close()
await tap('.card-crimson', '风控'); await shot('03-风控日志'); await close()
await tap('.as-btn', '本周'); await sleep(600); await shot('04-看板-本周')
await tap('.as-btn', '本月'); await sleep(600); await shot('05-看板-本月')
await tap('.as-btn', '今日')
await nav('更多'); await sleep(1200)
await tap('.card-metal', '数字酒柜'); await sleep(900); await shot('06-数字酒柜'); await back()
await nav('桌台'); await sleep(900)
await tap('.rounded-_18px_', 'A1'); await sleep(600); await tap('.as-btn', '去结账'); await sleep(900); await shot('07-结账页-A1'); await back(); await close()
await tap('.rounded-_18px_', 'A2'); await sleep(500); await tap('.flex.items-center.gap-1', '预订锁台'); await sleep(400)
await type(1, '王先生'); await pick(1, '21:30'); await type(2, 300); await sleep(300); await shot('08-预订锁台表单'); await close()
await tap('.rounded-_18px_', 'A4'); await sleep(600); await shot('09-A4锁台弹窗'); await close()

// ---------- 客人端 8 屏（坐在 A1 的林先生）----------
const tables = await get('/bar/table/list')
const tok = (no) => tables.find((t) => t.no === no).qrToken
const neg = (await get('/bar/product/page', { pageNo: 1, pageSize: 50 })).list.find((x) => x.name === '桂花尼格罗尼').id
// B1 的客人请 A1 喝一杯（这样 A1 的"本桌已点"里有一行邻桌赠饮）
const g = await call('POST', '/bar/guest/gift', { body: { t: tok('B1'), toTableNo: 'A1', productId: neg, anonymous: false, message: '这杯算我的，今晚开心', requestId: 'shot-' + Date.now() } })
console.log('B1 请 A1 喝一杯：', g.code, g.msg || '')
await goPage('/pages/guest/index?t=' + tok('A1')); await sleep(1500)
await shot('10-客人-酒单首页')
const drinks = await all('.cursor-pointer'); const first = drinks.find((x) => x.t.includes('桂花尼格罗尼')) || drinks[0]
await mp.send('Element.tap', { elementId: first.e.elementId, pageId: p.pageId }); await shot('11-客人-酒款风味规格'); await close()
await tap('.card-crimson', '帮我选一杯'); await shot('12-客人-选酒雷达'); await close()
await tap('.as-btn', '本桌已点'); await sleep(900); await shot('13-客人-本桌已点'); await close()
await tap('.as-btn', '我的存酒'); await sleep(700); await shot('14-客人-我的存酒黑卡'); await close()
await tap('.as-btn', '呼叫服务'); await sleep(600); await shot('15-客人-呼叫服务'); await close()
await tap('.w-8.h-8.rounded-full.btn-silver', '+', 1); await sleep(400); await tap('.as-btn', '微信支付'); await sleep(2500); await shot('16-客人-微醺票根')
await tap('.as-btn', '收好票根').catch(() => {}); await sleep(500)
await tap('.card-metal', '请邻桌喝'); await sleep(800); await shot('17-客人-请邻桌喝一杯'); await close()
await goPage('/pages/live62/index')
} finally { await rename(T.name) }
console.log('报错：', mp.logs.filter((l) => (l.params && l.params.type === 'error') || l.method === 'App.exceptionThrown').map((l) => JSON.stringify(l.params).slice(0, 300)).join('\n') || '没有')
mp.close()
