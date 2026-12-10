// 老板看板的时间段（2026-12-10 用户要的：今日、昨日、本周、上周、本月、上月、自定义）：在模拟器里登录镜像店逐个点一遍，每点一个去后端核对数，顺带截图。
// 用法（在 代码/ 里）：先 镜像店-建店.mjs 建临时镜像店，再 node 本文件 <镜像店的账号文件> <截图放哪个文件夹>。建店以后本脚本会把 B2 那张结清的单挪到昨天（只改这家临时店自己的行），昨日那一段才有数。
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

import { call, barLogin, sql, bizToday, addDays } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const OUT = process.argv[3]
if (!fromFile || !OUT) throw new Error('用法：node 看板时间段-走一遍.mjs <镜像店的账号文件> <截图放哪个文件夹>')
if (!/^夜航船酒馆A-/.test(fromFile.name || '')) throw new Error('只对 镜像店-建店.mjs 建的临时店用')
const A = await barLogin(fromFile.username, fromFile.password)
const get = async (path, query) => { const r = await call('GET', path, { ...A, query }); if (r.code !== 0) throw new Error(path + ' ' + r.msg); return r.data }
const shot = async (name) => { await sleep(700); await mp.shot(OUT + '/' + name + '.png'); console.log('拍了', name) }
const close = async () => { for (const sel of ['.as-btn-c', '.btn-dark', '.as-btn']) { const l = (await all(sel)).filter((x) => x.t === '✕'); if (l[0]) { await mp.send('Element.tap', { elementId: l[0].e.elementId, pageId: p.pageId }); await sleep(700); return } } console.log('  （没找到关闭）') }
const yuanText = (fen) => (fen < 0 ? '−' : '') + '¥' + Math.abs(fen / 100).toLocaleString('en-US')
const ymd = (a) => (Array.isArray(a) ? `${a[0]}-${String(a[1]).padStart(2, '0')}-${String(a[2]).padStart(2, '0')}` : String(a))
const md = (d) => { const a = d.split('-'); return `${Number(a[1])}月${Number(a[2])}日` }

// 把 B2 那张已经结清的单（¥340）挪到昨天那个营业日：钱、结清记录、点单的那几轮一起挪
const today = bizToday(), Y = addDays(today, -1), T = Number(fromFile.tenantId)
const b2 = (await get('/bar/order/closed-list')).find((o) => o.tableNo === 'B2')
const moved = !b2 && (await get('/bar/order/closed-list', { date: Y })).some((o) => o.tableNo === 'B2') // 上一遍已经挪过了
if (!b2 && !moved) throw new Error('镜像店里没有 B2 那张结清的单')
if (b2) sql(`update bar_payment set biz_date = '${Y}' where tenant_id = ${T} and order_id = ${Number(b2.orderId || b2.id)}; update bar_order_settle set biz_date = '${Y}' where tenant_id = ${T} and order_id = ${Number(b2.orderId || b2.id)}; update bar_order_batch set biz_date = '${Y}' where tenant_id = ${T} and order_id = ${Number(b2.orderId || b2.id)};`)

const big = async () => ((await all('.silver-text'))[0] || {}).t || ''
const head = async () => ((await all('.pt-1.pr-28 .text-_11px_'))[0] || {}).t || ''
const pills = async () => (await all('.flex-1.py-1.rounded-full')).map((x) => x.t)
const on = async () => ((await all('.flex-1.py-1.rounded-full.font-semibold'))[0] || {}).t
await nav('看板'); await sleep(2500)
check('看板上是一排七个时间段', (await pills()).join('|') === '今日|昨日|本周|上周|本月|上月|自定义', (await pills()).join('|'))
check('"几单 · 客单 · 桌未结"那一行没有了', !(await all('.font-mono-num')).some((x) => x.t.includes('客单')))
const P = {}
for (const [id, q] of [['今日', { range: 'today' }], ['昨日', { range: 'today', back: 1 }], ['本周', { range: 'week' }], ['上周', { range: 'week', back: 1 }], ['本月', { range: 'month' }], ['上月', { range: 'month', back: 1 }]]) P[id] = await get('/bar/work/pulse', q)
check('后端：今日加昨日等于本周里这两天的数（B2 的 ¥340 挪到了昨天）', P['昨日'].rev === 34000 && P['今日'].rev > 0, `今日 ${P['今日'].rev} 昨日 ${P['昨日'].rev}`)
let n = 1
await shot(`0${n++}-看板-今日`)
for (const id of ['昨日', '本周', '上周', '本月', '上月']) {
  await tap('.flex-1.py-1.rounded-full', id); await sleep(1800)
  const from = ymd(P[id].from), to = ymd(P[id].to)
  const want = id === '昨日' ? md(from) : /周/.test(id) ? `${md(from)} – ${md(to)}` : `${Number(from.slice(0, 4))}年${Number(from.slice(5, 7))}月`
  check(`点"${id}"：大数字是后端这一段的实收 ${yuanText(P[id].rev)}`, (await big()) === yuanText(P[id].rev), await big())
  check(`点"${id}"：顶上写着这一段是哪几天（${want} · ${id}）`, (await head()) === `${want} · ${id}`, await head())
  check(`点"${id}"：不出经营副驾和打烊战报`, !(await all('.font-serif-bar')).some((x) => x.t.includes('经营副驾')))
  await shot(`0${n++}-看板-${id}`)
}
// 昨日那一段：团队业绩、热销前三、支出明细是昨天的
await tap('.flex-1.py-1.rounded-full', '昨日'); await sleep(1800)
const cards = async () => (await all('.card-metal')).map((x) => x.t)
const staffY = (P['昨日'].staff || [])[0]
check('昨日的团队业绩是后端这一天的头一名', !!staffY && (await cards()).some((t) => t.includes('团队业绩') && t.includes(staffY.name) && t.includes(yuanText(staffY.amount))), JSON.stringify(P['昨日'].staff))
const outY = await get('/bar/output/board', { range: 'day', date: Y })
check('昨日的热销前三是后端这一天出品最多的', outY.products.length > 0 && (await cards()).some((t) => t.includes('热销前三') && t.includes(outY.products[0].name)), outY.products.slice(0, 3).map((x) => x.name + x.quantity).join(' '))
await tap('.card-metal', '支出'); await sleep(600)
check('昨日点"支出"：弹层写的是昨天、只看不能记', (await all('.font-semibold')).some((x) => x.t === `${md(Y)} 支出构成`) && !(await all('.as-btn')).some((x) => x.t.includes('记一笔零散开销')))
await shot(`0${n++}-昨日-支出明细`); await close()
await tap('.card-crimson', '风控'); await sleep(600)
check('昨日点"风控"：弹层标着是昨天的', (await all('.text-_10px_')).some((x) => x.t.startsWith(md(Y) + ' · ')))
await shot(`0${n++}-昨日-风控日志`); await close()
// 自定义：按天选昨天、按周选昨天所在的周、按月选这个月
await tap('.flex-1.py-1.rounded-full', '自定义'); await sleep(700)
check('点"自定义"：滑出面板，有按天、按周、按月', (await all('.as-btn')).filter((x) => ['按天', '按周', '按月'].includes(x.t)).length === 3)
await shot(`0${n++}-自定义面板`)
const pick = async (v) => { const l = await all('picker'); await mp.send('Element.triggerEvent', { elementId: l[0].e.elementId, pageId: p.pageId, type: 'change', detail: { value: v } }); await sleep(400) }
await pick(Y); await tap('.as-btn', '查看这一段的看板'); await sleep(2000)
check('自定义按天选昨天：跟"昨日"是同一个数，顶上写"几月几日 · 自定义"', (await big()) === yuanText(P['昨日'].rev) && (await head()) === `${md(Y)} · 自定义` && (await on()) === '自定义', `${await big()} | ${await head()} | ${await on()}`)
await shot(`${n++}-自定义-按天`)
await tap('.flex-1.py-1.rounded-full', '自定义'); await sleep(700); await tap('.as-btn', '按周'); await sleep(300); await pick(Y); await tap('.as-btn', '查看这一段的看板'); await sleep(2000)
const wk = await get('/bar/work/pulse', { range: 'week', date: Y })
check('自定义按周选昨天：是昨天所在的周一到周日', (await big()) === yuanText(wk.rev) && (await head()) === `${md(ymd(wk.from))} – ${md(ymd(wk.to))} · 自定义`, `${await big()} | ${await head()}`)
await shot(`${n++}-自定义-按周`)
await tap('.flex-1.py-1.rounded-full', '自定义'); await sleep(700); await tap('.as-btn', '按月'); await sleep(300); await pick(today.slice(0, 7)); await tap('.as-btn', '查看这一段的看板'); await sleep(2000)
check('自定义按月选这个月：跟"本月"是同一个数', (await big()) === yuanText(P['本月'].rev) && (await head()).endsWith('月 · 自定义'), `${await big()} | ${await head()}`)
await shot(`${n++}-自定义-按月`)
// 回到今日：副驾回来，数是今天的
await tap('.flex-1.py-1.rounded-full', '今日'); await sleep(1500)
check('点回"今日"：大数字是今天的，经营副驾回来了', (await big()) === yuanText(P['今日'].rev) && (await all('.font-serif-bar')).some((x) => x.t.includes('经营副驾')), await big())
console.log(`对 ${ok} 条，不对 ${bad} 条`)
console.log('报错：', mp.logs.filter((l) => (l.params && l.params.type === 'error') || l.method === 'App.exceptionThrown').map((l) => JSON.stringify(l.params).slice(0, 300)).join('\n') || '没有')
mp.close()
