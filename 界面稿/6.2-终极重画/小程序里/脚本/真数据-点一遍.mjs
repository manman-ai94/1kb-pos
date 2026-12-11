// 在模拟器里对着本机后端、用临时测试店，把 6.2 真数据页已经接上的那一段用真的"点"走一遍，每一步去后端核对。
// 现在接上的：桌台页、开台、点单、落单、结账（折扣、抹零、分开收、现金、收款码模拟到账）、清台。
// 用法（在 代码/ 里，开发者工具开着 dist/build/mp-weixin、自动化端口 9420）：node <本文件> <放账号的临时文件>
import { readFileSync, readdirSync } from 'node:fs'
import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'
import { call, login, barLogin, pwd } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const shop = JSON.parse(readFileSync(process.argv[2], 'utf8'))
const O = '/Users/man/酒吧收银系统/界面稿/6.2-终极重画/小程序里/'
const A = { tenantId: shop.tenantId, token: await login(shop.tenantId, shop.username, shop.password) }
const api = async (path, query) => { const r = await call('GET', path, { ...A, query }); if (r.code !== 0) throw new Error(path + ' ' + r.msg); return r.data }

const V = '/Users/man/酒吧收银系统/代码/app/src/v62/'
const names = (d) => readdirSync(V + d).filter((f) => f.endsWith('.vue')).map((f) => f.slice(0, -4))
const TAGS = [...names('').map((n) => 'v62\\/' + n), ...names('views').map((n) => 'v62\\/views\\/' + n), ...names('overlays').map((n) => 'v62\\/overlays\\/' + n)]
const mp = await connect(9420)
await mp.go('/pages/login/index'); await sleep(1500)
console.log('登录后到', await mp.loginWith(shop.username, shop.password))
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
// 6.3 结清的单直接离桌：桌上找不到了就到今日订单里找这张桌最新结的那一张
const doneOf = async (no) => { const r = (await api('/bar/order/closed-list')).find((x) => x.tableNo === no); return r ? { id: r.id, settled: true, payAmount: r.payAmount } : undefined }
const nav = (label) => tap('.flex-1.py-2.rounded-full', label)
// 带 --only-staff：只跑最后"店员账号"那一段（要先完整跑过一遍，临时店里有数据）
const ONLY_STAFF = process.argv.includes('--only-staff')
// 带 --only-reserve：只在 A1（要是空台）上把"预订锁台"点开、填好、截一张图，锁上再退定金释台（临时店要在）
if (process.argv.includes('--only-reserve')) {
  await nav('桌台'); await sleep(600)
  const free = ((await all('.k63-tbl-card')).map((x) => x.t).find((t) => t.includes('空台')) || '').slice(0, 2)
  if (!free) throw new Error('临时店里没有空台了')
  await tap('.k63-tbl-card', free); await tap('.flex.items-center.gap-1', '预订锁台'); await sleep(400)
  await type(1, '陈小姐')
  const pk = await all('picker'); await mp.send('Element.triggerEvent', { elementId: pk[0].e.elementId, pageId: p.pageId, type: 'change', detail: { value: '23:30' } }); await sleep(400)
  await type(2, 200); await sleep(300)
  await mp.shot(O + '真-31-空台面板-预订锁台.png')
  await tap('.as-btn', '确认锁台'); await sleep(1200)
  check('锁上了', (await api('/bar/reserve/list')).some((r) => r.tableNo === free))
  await tap('.k63-tbl-card', free); await tap('.as-btn', '退回定金并释台'); await sleep(1200)
  check('退定金释台：后端没有锁着的预订了，这张桌是空台', (await api('/bar/reserve/list')).length === 0 && (await all('.k63-tbl-card')).some((x) => x.t.startsWith(free) && x.t.includes('空台')))
  await mp.shot(O + '真-35-退定金释台以后.png')
  console.log(`对 ${ok} 条，不对 ${bad} 条`); process.exit(0)
}
if (!ONLY_STAFF) {

const navs = (await all('.flex-1.py-2.rounded-full')).map((x) => x.t)
check('店主在手机上是老板版四格，进来落在看板', navs.join('/') === '看板/桌台/订单/更多', navs.join('/'))
await mp.shot(O + '真-00-看板-开张前.png')
await nav('桌台')
const tiles = (await all('.k63-tbl-card')).map((x) => x.t)
check('桌台页出了 6 张真桌', tiles.length === 6 && ['A1', 'A2', 'A3', 'A4', 'B1', 'B2'].every((n) => tiles.some((t) => t.startsWith(n))), tiles.join(' | '))
check('没有原型的演示数据（没有 T1、V1，没有 ¥1,328）', !tiles.some((t) => /T1|V1|1,328/.test(t)))
await mp.shot(O + '真-01-桌台.png')
await tap('.k63-tbl-card', 'A2');   check('点 A2：出开台面板', (await all('.as-btn')).some((x) => x.t === '开台并点单'))
await tap('.as-btn', '开台并点单')
let o = await orderOf('A2');          check('点"开台并点单"：后端 A2 有一张进行中的单、2 人', !!o && o.status === 0 && o.guests === 2, o ? '单号 ' + o.id : '')
const cats = (await all('.as-btn')).map((x) => x.t).filter((t) => ['特调', '整瓶', '小食', '团购'].includes(t))
await mp.shot(O + '真-02-点单.png')
const plus = (await all('.as-btn-c')).filter((x) => x.t === '+')
check('点单页是真酒单（特调下 3 款）', plus.length === 3, '加号 ' + plus.length + ' 个')
await tap('.as-btn-c', '+', 0); await tap('.as-btn-c', '+', 0); await tap('.as-btn-c', '+', 1)
await tap('.as-btn', '落单并出吧台票'); await sleep(800)
o = await orderOf('A2')
const d = await api('/bar/order/get', { id: o.id })
const lines = d.batches.flatMap((b) => b.items).map((i) => i.productName + '×' + i.quantity + (i.specText ? '(' + i.specText + ')' : ''))
check('落单：后端这张单 2 行共 3 份、合计 ¥254.00', o.itemCount === 3 && o.amount === 25400 && lines.length === 2, lines.join('，') + '  合计 ' + o.amount)
await mp.shot(O + '真-03-桌台详情.png')
const btn = (await all('.as-btn')).map((x) => x.t).find((t) => t.startsWith('去结账'))
check('桌台详情上"去结账"写的是后端的应收 ¥254', btn === '去结账 · ¥254', btn || '')
const info = async () => api('/bar/pay/info', { orderId: o.id })
const due = async () => ((await all('.silver-text')).map((x) => x.t).find((t) => t.startsWith('¥')) || '')
await tap('.as-btn', '去结账')
check('结账页"本笔应收"是后端的应收 ¥254', (await due()) === '¥254', await due())
await tap('.as-btn', '9折'); let pi = await info()
check('点"9折"：后端折扣 90、应收 ¥228.60，页面跟着变', pi.discountRate === 90 && pi.payable === 22860 && (await due()) === '¥228.60', '后端应收 ' + pi.payable + ' 页面 ' + (await due()))
await mp.shot(O + '真-04-结账-9折.png')
await tap('.as-btn', '抹零'); pi = await info()
check('点"抹零"：后端抹零开了、应收 ¥228.00', pi.wipeZero === true && pi.payable === 22800 && (await due()) === '¥228', '后端应收 ' + pi.payable + ' 页面 ' + (await due()))
await tap('.as-btn', '抹零'); await tap('.as-btn', '无'); pi = await info()
check('取消抹零、点"无"：回到 ¥254', pi.discountRate === 100 && !pi.wipeZero && pi.payable === 25400 && (await due()) === '¥254', '后端应收 ' + pi.payable + ' 页面 ' + (await due()))
await tap('.as-btn', '先收一部分'); await tap('.as-btn', '先收现金'); pi = await info()
check('分开收先收现金：后端记了一笔现金、还差的跟着少', pi.paid > 0 && pi.remaining === 25400 - pi.paid && pi.status === 0, '已收 ' + pi.paid + ' 还差 ' + pi.remaining)
const left = '¥' + (pi.remaining / 100)
check('结账页应收变成还差的数', (await due()) === left, (await due()) + ' 应该是 ' + left)
await mp.shot(O + '真-05-结账-收过一部分.png')
await tap('.as-btn', '收款码'); await mp.shot(O + '真-06-收款码.png')
await tap('.as-btn', '模拟客人已扫码到账'); await sleep(1500); pi = await info()
check('收款码模拟到账：后端这张单结清了、收齐 ¥254', pi.status === 1 && pi.paid === 25400 && pi.remaining === 0, '状态 ' + pi.status + ' 已收 ' + pi.paid)
const tile = (await all('.k63-tbl-card')).map((x) => x.t).find((t) => t.startsWith('A2')) || ''
check('回到桌台页，A2 直接回到空台（6.3 没有待清台）', tile.includes('空台') && !tile.includes('待清台'), tile)
await mp.shot(O + '真-07-结清回空台.png')
await sleep(300) /* 6.3 结清直接回空台，不用再点清台（原来这里清 A2） */
check('确认清台：后端 A2 上没有单了，页面 A2 回到空台', !(await orderOf('A2')) && ((await all('.k63-tbl-card')).map((x) => x.t).find((t) => t.startsWith('A2')) || '').includes('空台'))
// ---- 再收一桌只用现金的（B1，1 杯烟熏教父 ¥98），到订单页原位处理 ----
await tap('.k63-tbl-card', 'B1'); await tap('.as-btn', '开台并点单')
await tap('.as-btn-c', '+', 2); await tap('.as-btn', '落单并出吧台票'); await sleep(600)
await tap('.as-btn', '去结账'); await tap('.as-btn', '现金'); await sleep(1200)
const b1 = (await orderOf('B1')) || (await doneOf('B1'))
check('B1 现金收齐：后端已结清 ¥98', !!b1 && b1.settled && b1.payAmount === 9800, b1 ? '应收 ' + b1.payAmount : '')
await sleep(300) /* 6.3 结清直接回空台，不用再点清台（原来这里清 B1） */
await nav('订单'); await sleep(800)
const rows = (await all('.card-metal')).map((x) => x.t)
check('订单页两行：B1 现金 ¥98、A2 混合支付 ¥254', rows.length === 2 && /^B1\s*现金/.test(rows[0]) && rows[0].endsWith('¥98') && /^A2\s*混合支付/.test(rows[1]) && rows[1].endsWith('¥254'), rows.join(' | '))
await mp.shot(O + '真-08-订单.png')
await tap('.card-metal', 'B1'); await mp.shot(O + '真-09-订单详情.png')
await tap('.as-btn', '微信支付'); await sleep(600)
let bi = await api('/bar/pay/info', { orderId: b1.id })
check('原位改收款方式：后端这一笔从现金改成了微信', bi.payments.filter((x) => x.status === 1)[0].method === 1, '方式 ' + bi.payments.filter((x) => x.status === 1)[0].method)
check('订单页那一行跟着变成微信支付', (await all('.card-metal')).some((x) => /^B1\s*微信支付/.test(x.t)))
await tap('.as-btn', '原位全退冲回'); await sleep(900)
bi = await api('/bar/pay/info', { orderId: b1.id })
check('原位全退：后端全退了、单子仍是已结清', bi.status === 1 && bi.refunded === 9800 && bi.paid === 0, '退了 ' + bi.refunded)
const rows2 = (await all('.card-metal')).map((x) => x.t)
check('订单页 B1 那一行标了"已冲回"', rows2.some((t) => t.startsWith('B1') && t.includes('已冲回')), rows2.join(' | '))
await mp.shot(O + '真-10-订单-冲回后.png')
// ---- 看板 ----
await nav('看板'); await sleep(2500)
const pulse = await api('/bar/work/pulse', { range: 'today' })
const big = '¥' + ((await all('.k63-hero-fig')).map((x) => x.t)[0] || '').replace(/\s+/g, '') // 0.6.2：¥ 和数字拆成两个并排的字了
const gross = pulse.rev + (pulse.giftAmount || 0) + (pulse.discountAmount || 0)
check('后端今晚实收 ¥254；看板大数字是营业额（实收加赠送加优惠）', pulse.rev === 25400 && big === '¥' + (gross / 100).toLocaleString('en-US'), '后端实收 ' + pulse.rev + ' 营业额 ' + gross + ' 页面 ' + big)
const sumMethods = Object.values(pulse.methods).reduce((s, v) => s + v, 0)
check('后端各渠道加起来等于实收', sumMethods === pulse.rev, JSON.stringify(pulse.methods))
await mp.shot(O + '真-11-看板.png')
// ---- 桌上的事（A3）：负责员工、熟客尾号、挂起、叫起、催单、再来一杯、赠酒、退品、待买单、转台、并台 ----
await nav('桌台'); await sleep(800)
await tap('.k63-tbl-card', 'A3'); await tap('.as-btn', '阿杰'); await type(0, '8842'); await tap('.as-btn', '开台并点单')
let a3 = await orderOf('A3')
check('开台带负责员工和尾号：后端记了阿杰、8842、第 1 次来', !!a3 && a3.staffName === '阿杰' && a3.customerTail === '8842' && a3.visitNo === 1, a3 ? [a3.staffName, a3.customerTail, a3.visitNo].join(' ') : '')
await tap('.cursor-pointer', '迷迭香金汤力'); await tap('.as-btn', '立即出'); await tap('.as-btn', '加入本轮')
await tap('.as-btn-c', '+', 2); await tap('.as-btn', '落单并出吧台票'); await sleep(600)
const its = async (id) => (await api('/bar/order/get', { id })).batches.flatMap((b) => b.items)
let li = await its(a3.id)
check('挂起下单：后端迷迭香金汤力是挂起的，烟熏教父不是', li.find((i) => i.productName === '迷迭香金汤力').held === true && li.find((i) => i.productName === '烟熏教父').held === false)
check('桌台详情上那一行标着"稍后上"', (await all('.py-3.cursor-pointer')).some((x) => x.t.includes('迷迭香金汤力') && x.t.includes('稍后上')))
await mp.shot(O + '真-16-桌台详情-挂起.png')
const row = (name) => tap('.py-3.cursor-pointer', name)
await row('迷迭香金汤力'); await tap('.as-btn', '叫起出品'); li = await its(a3.id)
check('叫起：后端不再挂起', li.find((i) => i.productName === '迷迭香金汤力').held === false)
await row('烟熏教父'); await tap('.as-btn', '催单'); li = await its(a3.id)
check('催单：后端记了催的时间', !!li.find((i) => i.productName === '烟熏教父').rushedAt)
await row('烟熏教父'); await tap('.as-btn', '+1 再来一杯'); li = await its(a3.id)
check('再来一杯：后端多了一轮 1 杯烟熏教父', li.filter((i) => i.productName === '烟熏教父').length === 2, li.map((i) => i.productName + '×' + i.quantity).join('，'))
await row('迷迭香金汤力'); await tap('.as-btn', '赠酒'); li = await its(a3.id)
check('赠酒：后端迷迭香金汤力送掉了 1 杯', li.find((i) => i.productName === '迷迭香金汤力').giftQuantity === 1)
await row('烟熏教父'); await tap('.as-btn', '退品'); await tap('.btn-dark', '点错了'); li = await its(a3.id)
check('退品：后端退掉了 1 杯烟熏教父、原因"点错了"', li.filter((i) => i.productName === '烟熏教父').reduce((s, i) => s + i.voidQuantity, 0) === 1)
a3 = await orderOf('A3')
check('这桌现在应收 ¥98（2 杯烟熏教父退 1 杯、金汤力送了）', a3.payable === 9800, '应收 ' + a3.payable)
await tap('.as-btn', '•••').catch(() => tap('.as-btn', '···')); await tap('.as-btn', '打预结单'); await sleep(500)
a3 = await orderOf('A3')
check('待买单：后端标上了（6.3 的桌台卡片上不再写待买单）', a3.precheck === true)
await mp.shot(O + '真-17-桌台-待买单.png')
await tap('.k63-tbl-card', 'A3'); await tap('.as-btn', '•••').catch(() => tap('.as-btn', '···')); await tap('.as-btn', '转台'); await tap('.as-btn', 'A4'); await sleep(600)
check('转台：后端这张单到了 A4', !(await orderOf('A3')) && (await orderOf('A4')).id === a3.id)
await tap('.as-btn-c', '✕').catch(() => {}); await mp.evalApp(function () { return 1 })
await nav('桌台'); await tap('.k63-tbl-card', 'A1'); await tap('.as-btn', '开台并点单'); await tap('.as-btn-c', '+', 0); await tap('.as-btn', '落单并出吧台票'); await sleep(500)
await tap('.as-btn', '•••').catch(() => tap('.as-btn', '···')); await tap('.as-btn', '并台'); await tap('.as-btn', 'A4'); await sleep(600)
const a4 = await orderOf('A4')
check('并台：A1 并进了 A4，A4 应收 ¥186', !(await orderOf('A1')) && a4.payable === 18600, 'A4 应收 ' + (a4 && a4.payable))
await tap('.as-btn', '去结账'); await tap('.as-btn', '现金'); await sleep(1200)
await sleep(300) /* 6.3 结清直接回空台，不用再点清台（原来这里清 A4） */
const perf = (await api('/bar/work/boss')).staff
check('业绩：A3 那桌的 ¥98 算在负责员工阿杰名下', (perf.find((x) => x.name === '阿杰') || {}).amount === 9800, JSON.stringify(perf.map((x) => [x.name, x.amount])))
// ---- 按品分账（A1：1 杯桂花尼格罗尼 ¥88、1 杯烟熏教父 ¥98，各付各的）----
await nav('桌台'); await sleep(600)
await tap('.k63-tbl-card', 'A1'); await tap('.as-btn', '开台并点单'); await tap('.as-btn-c', '+', 0); await tap('.as-btn-c', '+', 2); await tap('.as-btn', '落单并出吧台票'); await sleep(500)
const s1 = await orderOf('A1')
await tap('.as-btn', '去结账'); await tap('.as-btn', '按品分账'); await sleep(400)
await tap('.cursor-pointer', '烟熏教父'); await sleep(400)
check('按品分账勾了烟熏教父：本笔应收 ¥98', (await due()) === '¥98', await due())
await mp.shot(O + '真-20-按品分账.png')
await tap('.as-btn', '现金'); await sleep(1500)
let s1i = await api('/bar/pay/info', { orderId: s1.id }); let s1items = await its(s1.id)
check('付掉烟熏教父：后端收了 ¥98、这一行标了已付、单子还开着', s1i.paid === 9800 && s1i.status === 0 && s1items.find((i) => i.productName === '烟熏教父').paidMark === true && !s1items.find((i) => i.productName === '桂花尼格罗尼').paidMark)
check('回到桌台详情：烟熏教父标着已付，去结账写剩下的 ¥88', (await all('.py-3.cursor-pointer')).some((x) => x.t.includes('烟熏教父') && x.t.includes('已付')) && (await all('.as-btn')).some((x) => x.t === '去结账 · ¥88'))
await tap('.as-btn', '去结账'); await tap('.as-btn', '收款码'); await tap('.as-btn', '模拟客人已扫码到账'); await sleep(1500)
s1i = await api('/bar/pay/info', { orderId: s1.id })
check('剩下的扫码付掉：后端结清、收齐 ¥186', s1i.status === 1 && s1i.paid === 18600)
await sleep(300) /* 6.3 结清直接回空台，不用再点清台（原来这里清 A1） */
// ---- 团购套餐（A1：1 份双人微醺特调套餐 ¥128、1 杯烟熏教父 ¥98）----
await nav('桌台'); await sleep(600)
await tap('.k63-tbl-card', 'A1'); await tap('.as-btn', '开台并点单'); await tap('.as-btn-c', '+', 2)
await tap('.as-btn', '团购'); await sleep(400); await tap('.as-btn-c', '+', 0); await tap('.as-btn', '落单并出吧台票'); await sleep(500)
const g1 = await orderOf('A1'); let g1i = await api('/bar/pay/info', { orderId: g1.id })
check('点了一份团购套餐加一杯单点：后端合计 ¥226，套餐待收券 ¥128', g1i.total === 22600 && g1i.setDue === 12800, '合计 ' + g1i.total + ' 套餐待收 ' + g1i.setDue)
await tap('.as-btn', '去结账'); await sleep(500); await mp.shot(O + '真-21-结账-团购.png')
check('结账页单点应收 ¥98，提示先核销团购券', (await due()) === '¥98' && (await all('.card-crimson')).some((x) => x.t.includes('¥128')))
await tap('.as-btn', '核销团购券'); await sleep(1200); g1i = await api('/bar/pay/info', { orderId: g1.id })
check('记团购券：后端这份套餐收了券 ¥128，还差单点的 ¥98', g1i.setDue === 0 && g1i.grouponPaid === 12800 && g1i.remaining === 9800)
check('收了团购券以后结账页应收还是 ¥98，没有多出"本单已分开实收"那一行', (await due()) === '¥98' && !(await all('.flex.justify-between')).some((x) => x.t.includes('已分开实收')), await due())
await tap('.as-btn', '现金'); await sleep(1200); g1i = await api('/bar/pay/info', { orderId: g1.id })
check('再收现金 ¥98：后端结清', g1i.status === 1 && g1i.remaining === 0)
await sleep(300) /* 6.3 结清直接回空台，不用再点清台（原来这里清 A1） */
// ---- 低消和联台（A1 低消 ¥500 点了 ¥88；A2 点了 ¥78；两桌联台一起结）----
await nav('桌台'); await sleep(600)
await tap('.k63-tbl-card', 'A1'); await tap('.flex.items-center.gap-1', '更多'); await tap('.as-btn', '¥500'); await tap('.as-btn', '开台并点单')
await tap('.as-btn', '特调'); await sleep(300) // 点单页停在上一桌看的那一类（团购），先切回特调
await tap('.as-btn-c', '+', 0); await tap('.as-btn', '落单并出吧台票'); await sleep(500)
let m1 = await orderOf('A1')
check('开台带低消：后端低消 ¥500、现在补差 ¥412', m1.minSpend === 50000 && m1.minDiff === 41200, '低消 ' + m1.minSpend + ' 补差 ' + m1.minDiff)
check('桌台详情"去结账"写的是单上的酒 ¥88（补差结账时才加）', (await all('.as-btn')).some((x) => x.t === '去结账 · ¥88'))
await mp.shot(O + '真-22-桌台详情-低消.png')
await nav('桌台'); await tap('.k63-tbl-card', 'A2'); await tap('.as-btn', '开台并点单'); await tap('.as-btn-c', '+', 1); await tap('.as-btn', '落单并出吧台票'); await sleep(500)
await nav('桌台'); await tap('.k63-tbl-card', 'A1'); await tap('.as-btn', '•••'); await tap('.as-btn', '联台'); await tap('.as-btn', 'A2'); await sleep(700)
m1 = await orderOf('A1'); const m2 = await orderOf('A2')
check('联台：后端 A1、A2 互相联着', m1.linkedTableNo === 'A2' && m2.linkedTableNo === 'A1')
await tap('.as-btn', '去结账'); await sleep(700)
check('联台一起结：应收 = A1 的 ¥500（含补差）+ A2 的 ¥78', (await due()) === '¥578', await due())
await mp.shot(O + '真-23-结账-联台低消.png')
await tap('.as-btn', '免补'); await sleep(900)
check('免低消：后端免了，应收变成 ¥166', (await api('/bar/pay/info', { orderId: m1.id })).minWaived === true && (await due()) === '¥166', await due())
await tap('.as-btn', '现金'); await sleep(1800)
const [e1, e2] = [await api('/bar/pay/info', { orderId: m1.id }), await api('/bar/pay/info', { orderId: m2.id })]
check('一起收现金：后端两张单都结清了，各记各的（¥88、¥78）', e1.status === 1 && e2.status === 1 && e1.paid === 8800 && e2.paid === 7800)
await nav('桌台'); await sleep(300) /* 6.3 结清直接回空台，不用再点清台（原来这里清 A1） */; await sleep(300) /* 6.3 结清直接回空台，不用再点清台（原来这里清 A2） */
// ---- 搭台（B1：主单 1 杯桂花尼格罗尼 ¥88，搭台子单 1 杯迷迭香金汤力 ¥78，各结各的）----
await nav('桌台'); await sleep(600)
await tap('.k63-tbl-card', 'B1'); await tap('.as-btn', '开台并点单'); await tap('.as-btn-c', '+', 0); await tap('.as-btn', '落单并出吧台票'); await sleep(500)
await tap('.as-btn', '•••'); await tap('.as-btn', '新增搭台子单'); await sleep(800)
const onB1 = async () => (await api('/bar/order/open-list')).filter((o) => o.tableNo === 'B1' && o.onTable)
let subs = await onB1()
check('新增搭台子单：后端 B1 上有两张单（主单、第 1 张子单）', subs.length === 2 && subs.map((o) => o.subNo).sort().join() === '0,1', JSON.stringify(subs.map((o) => [o.subNo, o.amount])))
await tap('.as-btn', '加单'); await tap('.as-btn-c', '+', 1); await tap('.as-btn', '落单并出吧台票'); await sleep(600)
subs = await onB1()
check('在子单上加单：后端子单 ¥78、主单 ¥88', subs.find((o) => o.subNo === 1).amount === 7800 && subs.find((o) => o.subNo === 0).amount === 8800, JSON.stringify(subs.map((o) => [o.subNo, o.amount])))
check('桌台详情上有两张子单的切换，停在搭台 #1', (await all('.as-btn')).some((x) => x.t.startsWith('主单')) && (await all('.as-btn')).some((x) => x.t.startsWith('搭台 #1')) && (await all('.as-btn')).some((x) => x.t === '去结账 · ¥78'))
await mp.shot(O + '真-24-搭台.png')
await tap('.as-btn', '去结账'); await tap('.as-btn', '现金'); await sleep(1500)
subs = await onB1()
check('结清子单：后端子单离桌，主单还在座（桌子没进待清台）', subs.length === 1 && subs[0].subNo === 0 && !subs[0].settled, JSON.stringify(subs.map((o) => [o.subNo, o.settled])))
check('回到桌台详情，只剩主单 ¥88', (await all('.as-btn')).some((x) => x.t === '去结账 · ¥88'))
await tap('.as-btn', '去结账'); await tap('.as-btn', '现金'); await sleep(1500)
subs = await onB1()
check('再结清主单：B1 桌上没有单了，直接回空台', subs.length === 0, JSON.stringify(subs.map((o) => [o.subNo, o.settled])))
await sleep(300) /* 6.3 结清直接回空台，不用再点清台（原来这里清 B1） */
// ---- 预订锁台和定金（A1）----
await nav('桌台'); await sleep(600)
const pickTime = async (v) => { const l = await all('picker'); await mp.send('Element.triggerEvent', { elementId: l[1].e.elementId, pageId: p.pageId, type: 'change', detail: { value: v } }); await sleep(400) }
const reserveA1 = async (deposit) => {
  await tap('.k63-tbl-card', 'A1'); await tap('.flex.items-center.gap-1', '预订锁台'); await sleep(400)
  await type(1, '陈小姐'); await pickTime('23:30'); await type(2, deposit); await sleep(300)
  if (deposit === 200) await mp.shot(O + '真-31-空台面板-预订锁台.png')
  await tap('.as-btn', '确认锁台'); await sleep(1200)
}
const revR0 = (await api('/bar/work/pulse', { range: 'today' })).rev
await reserveA1(200)
let rs = await api('/bar/reserve/list')
check('空台面板里新建预订：后端 A1 锁上了（陈小姐、23:30、定金 ¥200），实收没变', rs.length === 1 && rs[0].tableNo === 'A1' && rs[0].name === '陈小姐' && rs[0].arriveTime === '23:30' && rs[0].deposit === 20000 && (await api('/bar/work/pulse', { range: 'today' })).rev === revR0, JSON.stringify(rs.map((r) => [r.tableNo, r.name, r.arriveTime, r.deposit])))
const rt = (await all('.k63-tbl-card')).map((x) => x.t).find((t) => t.startsWith('A1')) || ''
check('桌台页 A1 是预订卡片：23:30、陈小姐、定金 ¥200', rt.includes('23:30') && rt.includes('陈小姐') && rt.includes('定金 ¥200'), rt)
await mp.shot(O + '真-32-锁台.png')
await tap('.k63-tbl-card', 'A1'); await sleep(500); await mp.shot(O + '真-33-锁台面板.png')
await tap('.as-btn', '客人到店'); await sleep(1500)
const ra = await orderOf('A1')
check('客人到店开台：后端 A1 开了单、定金 ¥200 记成了一笔收款、实收这时多了 ¥200', !!ra && ra.depositAmount === 20000 && ra.paid === 20000 && (await api('/bar/work/pulse', { range: 'today' })).rev === revR0 + 20000)
await tap('.as-btn', '加单'); await tap('.as-btn-c', '+', 0); await tap('.as-btn', '落单并出吧台票'); await sleep(600)
await tap('.as-btn', '去结账'); await sleep(700)
const coText = (await all('.card-metal')).map((x) => x.t).join(' ')
check('结账页写着定金抵消 −¥200、定金超出消费要退 ¥112，应收 ¥0', coText.includes('预订预收定金抵消') && coText.includes('−¥200') && coText.includes('¥112') && (await due()) === '¥0', (await due()))
await mp.shot(O + '真-34-结账-定金.png')
await tap('.as-btn', '现金'); await sleep(1500)
const rai = await api('/bar/pay/info', { orderId: ra.id })
check('结清并退余款：后端结清、实收 ¥88、退回 ¥112', rai.status === 1 && rai.paid === 8800 && rai.refunded === 11200, '已收 ' + rai.paid + ' 退 ' + rai.refunded)
await sleep(300) /* 6.3 结清直接回空台，不用再点清台（原来这里清 A1） */; await sleep(600)
const revR1 = (await api('/bar/work/pulse', { range: 'today' })).rev
await reserveA1(100)
await tap('.k63-tbl-card', 'A1'); await tap('.as-btn', '爽约没收定金'); await sleep(1500)
check('爽约没收：后端 A1 空出来了、没收的 ¥100 算进今天的实收', (await api('/bar/reserve/list')).length === 0 && !(await orderOf('A1')) && (await api('/bar/work/pulse', { range: 'today' })).rev === revR1 + 10000)
await nav('订单'); await sleep(900)
check('订单页有一行 A1 没收定金 ¥100', (await all('.card-metal')).some((x) => x.t.startsWith('A1') && x.t.includes('没收定金') && x.t.endsWith('¥100')), (await all('.card-metal')).map((x) => x.t)[0])
// ---- 签单挂账（B2，1 杯迷迭香金汤力 ¥78）----
await nav('桌台'); await sleep(600)
await tap('.k63-tbl-card', 'B2'); await tap('.as-btn', '开台并点单'); await tap('.as-btn-c', '+', 1); await tap('.as-btn', '落单并出吧台票'); await sleep(500)
const rev0 = (await api('/bar/work/pulse', { range: 'today' })).rev
const cnt0 = (await api('/bar/work/pulse', { range: 'today' })).orders
const perfSum = async () => (await api('/bar/work/boss')).staff.reduce((s, x) => s + x.amount, 0)
const perf0 = await perfSum()
await tap('.as-btn', '去结账'); await tap('.as-btn', '签单'); await sleep(600); await mp.shot(O + '真-18-签单选人.png')
await tap('.btn-dark', '老板本人'); await sleep(1200)
const b2 = (await orderOf('B2')) || (await doneOf('B2')); const b2i = await api('/bar/pay/info', { orderId: b2.id })
check('签单：后端这张单结清了、签了 ¥78、没有收款', b2.settled && b2i.credit === 7800 && b2i.paid === 0, '签 ' + b2i.credit + ' 收 ' + b2i.paid)
check('签单不算实收：今晚实收没变', (await api('/bar/work/pulse', { range: 'today' })).rev === rev0)
check('签单没回款：不算单数、不算业绩', (await api('/bar/work/pulse', { range: 'today' })).orders === cnt0 && (await perfSum()) === perf0)
check('签完单 B2 直接回空台', (await all('.k63-tbl-card')).some((x) => x.t.startsWith('B2') && x.t.includes('空台')), ((await all('.k63-tbl-card')).map((x) => x.t).find((t) => t.startsWith('B2')) || ''))
await sleep(300) /* 6.3 结清直接回空台，不用再点清台（原来这里清 B2） */
await nav('订单'); await sleep(800)
check('订单页 B2 那一行写着签单挂账', (await all('.card-metal')).some((x) => x.t.startsWith('B2') && x.t.includes('签单')), (await all('.card-metal')).map((x) => x.t)[0])
await nav('更多'); await sleep(2500)
check('更多页老板经营账本里"签单未回"写 ¥78（0.6.1 从看板挪过来的）', (await all('.card-metal')).some((x) => x.t.includes('签单未回') && x.t.includes('¥78')))
await tap('.card-metal', '签单未回'); await sleep(600); await mp.shot(O + '真-19-签单账本.png')
await tap('.as-btn', '现金'); await sleep(300)   // 回款收的是现金
await tap('.as-btn', '核销'); await sleep(2500)
const tabsNow = await api('/bar/pay/credit-list')
check('回款：后端这笔签单回了款，今晚实收多了 ¥78', tabsNow[0].settled === true && (await api('/bar/work/pulse', { range: 'today' })).rev === rev0 + 7800)
check('回款选的是现金：后端这一笔记在现金上', (await api('/bar/pay/info', { orderId: b2.id })).payments.some((x) => x.method === 3 && x.amount === 7800))
check('回款这一刻：单数加一，这张单的业绩算进来', (await api('/bar/work/pulse', { range: 'today' })).orders === cnt0 + 1 && (await perfSum()) === perf0 + 7800, '业绩 ' + (await perfSum()) + '，原来 ' + perf0)
await tap('.as-btn-c', '✕').catch(() => {}); await mp.evalApp(function () { return 1 })
// ---- 更多页老板经营账本里改固定开销日摊（每天 ¥100）（0.6.1 从看板挪过来的）----
await nav('更多'); await sleep(2500)
await tap('.card-metal', '今日支出'); await sleep(700); await type(0, 100); await tap('.as-btn', '更新'); await sleep(2500)
const nowD = new Date(); const ym = nowD.getFullYear() + '-' + String(nowD.getMonth() + 1).padStart(2, '0'); const daysIn = new Date(nowD.getFullYear(), nowD.getMonth() + 1, 0).getDate()
const fx = await api('/bar/ledger/fixed', { month: ym })
check('改固定开销日摊为 ¥100：后端这个月固定开销合计 = 100 × 这个月的天数', fx.rent + fx.salary + fx.utility + fx.other === 10000 * daysIn, '合计 ' + (fx.rent + fx.salary + fx.utility + fx.other) + '，应该 ' + 10000 * daysIn)
check('更多页"今日支出"那一格跟着变（含今天摊的 ¥100）', (await all('.card-metal')).some((x) => x.t.includes('今日支出') && /¥1\d\d|¥100/.test(x.t)), ((await all('.card-metal')).find((x) => x.t.includes('今日支出')) || {}).t)
// ---- 更多：记一笔、存酒柜、盲盘交班、老板验收 ----
await nav('更多'); await sleep(1500)
await mp.shot(O + '真-12-更多.png')
await tap('.card-metal', '记一笔零散现金支出'); await type(0, 30); await type(1, '冰块两袋'); await tap('.as-btn', '保存')
let cur = await api('/bar/shift/current')
check('记一笔：后端这一班多了一笔现金支出 ¥30', (cur.expenses || []).some((e) => e.amount === 3000 && e.note === '冰块两袋'), JSON.stringify((cur.expenses || []).map((e) => e.amount)))
check('"更多"页上本班现金写 ¥30', (await all('.card-metal')).some((x) => x.t.includes('记一笔') && x.t.includes('¥30')))
await tap('.card-metal', '数字酒柜'); await sleep(800)
await tap('.border-dashed', '登记存酒'); await type(0, '麦卡伦 12 年双桶'); await type(1, '林先生'); await type(2, '13800138842'); await type(3, '加苏打水'); await type(4, 6); await tap('.as-btn', '确认入柜'); await sleep(600)
let wines = (await api('/bar/wine/list')).list
check('登记存酒：后端多了一瓶，剩 6 成', wines.length === 1 && wines[0].productName === '麦卡伦 12 年双桶' && wines[0].remain === 60 && wines[0].phoneTail === '8842', JSON.stringify(wines.map((w) => [w.productName, w.remain])))
check('登记存酒时填的口味备注记进了熟客小抄', (await api('/bar/customer/notes')).some((n) => n.tail === '8842' && n.name === '林先生' && n.pref === '加苏打水'))
await mp.shot(O + '真-13-酒柜.png')
await tap('.as-btn', '麦卡伦'); await type(0, '13800138842')
check('黑卡上写着口味，能选取完还剩几成（1 到 5 成，先选着 4 成）', (await all('.card-crimson')).some((x) => x.t.includes('加苏打水')) && (await all('.as-btn')).filter((x) => /^\d 成$/.test(x.t)).length === 5 && (await all('.btn-silver')).some((x) => x.t === '4 成'), (await all('.as-btn')).map((x) => x.t).join('|').slice(0, 120))
await tap('.as-btn', '3 成'); await tap('.as-btn', '取酒留余量'); await sleep(600)
wines = (await api('/bar/wine/list')).list
check('取酒留余量选了剩 3 成：后端这一瓶从 6 成变 3 成', wines.length === 1 && wines[0].remain === 30, '剩 ' + (wines[0] && wines[0].remain))
await tap('.as-btn', '麦卡伦'); await type(0, '13900000000'); await tap('.as-btn', '全部取完'); await sleep(600)
check('手机号报错：取不了，提示照后端的话', (await all('#toast-bar')).some((x) => x.t.includes('手机号')) && (await api('/bar/wine/list')).list[0].remain === 30, ((await all('#toast-bar'))[0] || {}).t)
await mp.evalApp(function () { return 1 })
await tap('.as-btn-c', '✕').catch(() => {})
await tap('.as-btn-c', '‹').catch(() => {})
await sleep(500); await nav('更多'); await sleep(1200)
await tap('.card-metal', '交班盲盘对账'); await sleep(600)
const sheet = (await all('.sheet-up')).map((x) => x.t).join(' ')
check('盲盘面板：写着备用金、现金支出 ¥30，没有"演示参考值"、没有应有现金', sheet.includes('−¥30') && !sheet.includes('演示参考值') && !sheet.includes('应有现金 ¥'), sheet.slice(0, 120))
await mp.shot(O + '真-14-盲盘交班.png')
const rep = (await api('/bar/shift/current')).report
await type(0, rep.cashExpected / 100 - 5); await tap('.as-btn', '确认交班并推送老板验收'); await sleep(1200)
const bl = await api('/bar/shift/blind-info')
check('盲盘交班：后端这一班交了、交班单等验收，差额 −¥5', bl.shiftId === null && !!bl.pendingId && (await api('/bar/shift/pending-accept')).cashDiff === -500, '应有 ' + rep.cashExpected)
check('提示条写着差额', (await all('#toast-bar')).some((x) => x.t.includes('现金差额 −¥5')), ((await all('#toast-bar'))[0] || {}).t)
await nav('桌台'); await sleep(800)
await tap('.k63-tbl-card', 'A1'); await tap('.as-btn', '仅开台'); await sleep(1200)
const a1s = await orderOf('A1')
const blMid = await api('/bar/shift/blind-info')
check('没验收也照常开台：A1 开了，后端自动开了下一班，上一班的交班单还等着验收', !!a1s && !!blMid.shiftId && blMid.shiftId !== bl.pendingId && blMid.pendingId === bl.pendingId)
// 这张空单只是为了验"没验收也能开台"，用接口撤掉，后面的步骤还要用 A1
if (a1s) await call('POST', '/bar/order/cancel', { ...A, body: { id: a1s.id } })
await tap('.as-btn-c', '✕').catch(() => {}); await mp.evalApp(function () { return 1 })
await nav('更多'); await sleep(2000)
check('更多页老板经营账本里写着有交班单待验收', (await all('.card-crimson')).some((x) => x.t.includes('有交班盲盘单待验收')))
await tap('.card-crimson', '风控'); await sleep(600); await mp.shot(O + '真-15-待验收.png')
await tap('.as-btn', '老板确认验收'); await sleep(1500)
const bl2 = await api('/bar/shift/blind-info')
check('老板验收：只是签字，待验收消掉了，开着的还是刚才那一班', bl2.pendingId === null && bl2.shiftId === blMid.shiftId)
await tap('.as-btn-c', '✕').catch(() => {}); await mp.evalApp(function () { return 1 })
// ---- 客人端和顶部任务（B2：开台时填熟客尾号 8842，名下有刚才存的那瓶麦卡伦）----
await nav('桌台'); await sleep(800)
await tap('.k63-tbl-card', 'B2'); await type(0, '8842'); await sleep(600)
check('开台填尾号 8842：带出了林先生存的麦卡伦', (await all('.card-crimson')).some((x) => x.t.includes('林先生') && x.t.includes('麦卡伦')), ((await all('.card-crimson'))[0] || {}).t)
await mp.shot(O + '真-25-开台-熟客尾号.png')
await tap('.as-btn', '顺手取酒'); await sleep(300)
await tap('.as-btn', '仅开台'); await sleep(1500)
const b2x = await orderOf('B2')
const used = (await api('/bar/wine/list')).list[0]
check('开台顺手取酒：后端那瓶麦卡伦标成在 B2 饮用中', used.inUseTableNo === 'B2' && used.inUseOrderId === b2x.id)
await tap('.k63-tbl-card', 'B2'); await sleep(700)
check('B2 的桌台详情里多一行"取存酒 · 麦卡伦"', (await all('.py-3.cursor-pointer')).some((x) => x.t.includes('取存酒 · 麦卡伦')))
await mp.shot(O + '真-25b-顺手取酒.png')
await nav('桌台'); await sleep(600)
check('后端 B2 记了尾号和称呼', !!b2x && b2x.customerTail === '8842' && b2x.customerName === '林先生')
// 再开一张 A1（等会儿客人从 B2 请 A1 喝一杯）
await tap('.k63-tbl-card', 'A1'); await tap('.as-btn', '仅开台'); await sleep(800)
const token = (await api('/bar/table/list')).find((t) => t.no === 'B2').qrToken
await goPage('/pages/guest/index?t=' + token)
const gtexts = (await all('.font-serif-bar')).map((x) => x.t)
check('客人扫 B2 的码：看到店名和真酒单', gtexts.some((t) => t.startsWith('小程序走查店')) && gtexts.includes('桂花尼格罗尼') && gtexts.includes('迷迭香金汤力'), gtexts.slice(0, 4).join(' | '))
await mp.shot(O + '真-26-客人端-酒单.png')
// 客人自己点一杯（本机开着模拟到账：点了当场算付了）
await tap('.w-8.h-8.rounded-full.btn-silver', '+', 1); await sleep(400); await tap('.as-btn', '微信支付'); await sleep(2500)
const gB2 = await orderOf('B2'); const gItems = (await api('/bar/order/get', { id: gB2.id })).batches.flatMap((b) => b.items)
check('客人自己点了一杯迷迭香金汤力：后端进了 B2 的单、当场标已付、单子没自动结清', gItems.length === 1 && gItems[0].productName === '迷迭香金汤力' && gItems[0].paidMark === true && gB2.paid === 7800 && gB2.status === 0, JSON.stringify(gItems.map((i) => [i.productName, i.paidMark])))
check('客人端出了付款成功的票', (await all('.as-btn')).some((x) => x.t === '收好票根'))
await mp.shot(O + '真-26b-客人端-付款成功.png')
await tap('.as-btn', '收好票根'); await sleep(500)
// 请邻桌喝一杯：B2 送 A1 一杯（默认第一款桂花尼格罗尼 ¥88）
await tap('.card-metal', '请邻桌喝'); await sleep(700); await mp.shot(O + '真-26c-客人端-请邻桌.png')
await tap('.as-btn', '微信支付'); await sleep(2500)
const a1g = await orderOf('A1'); const a1items = (await api('/bar/order/get', { id: a1g.id })).batches.flatMap((b) => b.items)
check('请邻桌喝一杯：后端 A1 的单上多了一杯"来自 B2 桌"的、钱是 B2 付的、A1 自己不用出钱', a1items.length === 1 && a1items[0].crossFrom === 'B2 桌' && a1items[0].paidMark === true && a1g.paid === 8800 && a1g.unpaid === 0, JSON.stringify(a1items.map((i) => [i.productName, i.crossFrom])))
await tap('.as-btn', '返回酒单'); await sleep(400)
await tap('.as-btn', '呼叫服务'); await tap('.as-btn', '需要加冰块'); await sleep(900)
let evs = await api('/bar/live/list')
check('客人呼叫服务：后端顶部任务多了一条', evs.some((e) => e.kind === 'call' && e.title === 'B2 呼叫服务 · 需要加冰块'), JSON.stringify(evs.map((e) => e.title)))
await tap('.as-btn', '我的存酒'); await sleep(600); await mp.shot(O + '真-27-客人端-存酒黑卡.png')
await tap('.as-btn', '今晚开这瓶'); await sleep(900)
evs = await api('/bar/live/list')
check('客人申请取存酒：后端顶部任务多了一条', evs.some((e) => e.kind === 'wine' && e.title.includes('B2 申请取存酒') && e.title.includes('麦卡伦')), JSON.stringify(evs.map((e) => e.title)))
await goPage('/pages/live62/index'); await nav('桌台'); await sleep(1200)
const banner = async () => ((await all('.mx-5.mt-2.rounded-full'))[0] || {}).t || ''
check('熟桌扫码加单不在桌台页顶上占地方（0.6.1）', !(await banner()).includes('扫码加单'), await banner())
await tap('.k63-tbl-card', 'B2'); await sleep(1000)
check('点开 B2：客人扫码点的那一杯标着已付', (await all('.py-3.cursor-pointer')).some((x) => x.t.includes('迷迭香金汤力') && x.t.includes('已付')))
await tap('.as-btn-c', '✕').catch(() => {}); await nav('桌台'); await sleep(900)
check('顶上那一条极细的任务是跨桌赠酒、我来送', (await banner()).includes('跨桌赠酒') && (await banner()).includes('我来送'), await banner())
await tap('.mx-5.mt-2.rounded-full', '跨桌赠酒'); await sleep(1200)
check('点"我来送"：直达 A1 的桌台详情，那一行写着来自 B2 桌', (await all('.py-3.cursor-pointer')).some((x) => x.t.includes('桂花尼格罗尼') && x.t.includes('来自 B2 桌')))
await mp.shot(O + '真-28b-跨桌赠酒-送达.png')
await tap('.py-3.cursor-pointer', '桂花尼格罗尼'); await tap('.as-btn', '拒收原路退'); await sleep(1200)
const a1after = await orderOf('A1')
check('邻桌婉拒：后端这一杯退掉了、钱原路退回（A1 的单回到空的）', a1after.amount === 0 && a1after.paid === 0 && (await all('#toast-bar')).some((x) => x.t.includes('¥88 已原路退回')), '合计 ' + a1after.amount + ' 已收 ' + a1after.paid)
await nav('桌台'); await sleep(900)
check('店员桌台页顶上出了任务条：B2 呼叫服务、我来送', (await banner()).includes('B2 呼叫服务') && (await banner()).includes('我来送'), await banner())
await mp.shot(O + '真-28-顶部任务.png')
await tap('.mx-5.mt-2.rounded-full', 'B2 呼叫服务'); await sleep(1200)
evs = await api('/bar/live/list')
check('点"我来送"：这一条认领掉了，直达 B2 的桌台详情', !evs.some((e) => e.kind === 'call') && (await all('.font-display')).some((x) => x.t === 'B2'))
await tap('.w-8.h-8.rounded-full', '✕').catch(() => {}); await mp.evalApp(function () { return 1 }); await nav('桌台'); await sleep(800)
check('下一条是申请取存酒、我来取', (await banner()).includes('申请取存酒') && (await banner()).includes('我来取'), await banner())
await tap('.mx-5.mt-2.rounded-full', '申请取存酒'); await sleep(1500)
check('点"我来取"：认领掉了，直达那瓶酒的黑卡（要输手机号核验）', (await api('/bar/live/list')).length === 0 && (await all('.as-btn')).some((x) => x.t === '全部取完'))
await mp.shot(O + '真-29-我来取-酒柜黑卡.png')
}
// ---- 换成店员阿杰登录（能退单、能赠送，没有退款和交班权限）：看到的是店员版，没权限的事后端拦得住 ----
// 新建的员工第一次登录要先设新密码（定好的规矩）：这里先用接口替他改掉，再到界面上登录
const staffPass = 'Walk' + shop.tenantId + 'x9' // 临时店的临时密码，店删了就没了；写成定死的，这一段重跑时还登得上
const first = await barLogin(shop.staffUser, shop.staffPass).catch(() => null)
if (first) await pwd(first, shop.staffPass, staffPass)
await mp.go('/pages/login/index'); await sleep(1500)
await mp.loginWith(shop.staffUser, staffPass)
// 登录完先到老首页、再转到新界面：等它转完
for (let i = 0; i < 16 && (await mp.page()).path !== 'pages/live62/index'; i++) await sleep(500)
await sleep(2500); p = await mp.page()
check('店员登录后直接到新界面', p.path === 'pages/live62/index', p.path)
const navs2 = (await all('.flex-1.py-2.rounded-full')).map((x) => x.t)
check('店员是三格"桌台 / 订单 / 更多"，进来落在桌台', navs2.join('/') === '桌台/订单/更多' && (await all('.k63-tbl-card')).length === 6, navs2.join('/'))
await mp.shot(O + '真-30-店员版-桌台.png')
await nav('订单'); await sleep(900)
await tap('.card-metal', 'A2'); await sleep(500); await tap('.as-btn', '原位全退冲回'); await sleep(900)
check('店员没有退款权限：原位全退被后端拦下，提示里说了权限', (await all('#toast-bar')).some((x) => /权限|退款/.test(x.t)), ((await all('#toast-bar'))[0] || {}).t)
await nav('更多'); await sleep(1200)
check('"更多"页顶上写着阿杰 · 当班店员', (await all('.text-base.font-semibold')).some((x) => x.t.includes('阿杰') && x.t.includes('当班店员')))
await tap('.card-metal', '实时单品提成明细'); await sleep(900)
await mp.shot(O + '真-31-店员版-提成明细.png')
const myLines = (await call('GET', '/bar/perf/mine-lines', { tenantId: shop.tenantId, token: (await barLogin(shop.staffUser, staffPass)).token })).data
check('提成明细页的行数跟后端一样', (await all('.card-metal')).length === myLines.length, '后端 ' + myLines.length + ' 行，页面 ' + (await all('.card-metal')).length + ' 行')
console.log('对 ' + ok + ' 条，不对 ' + bad + ' 条')
mp.close()
