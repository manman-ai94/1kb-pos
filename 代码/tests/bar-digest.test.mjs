// 每日经营小结的测试。重点：每一句话里的数都对得上；开通了哪些模块就写哪些；关店了才给今天的；别家店看不到。
// 整改 A 以后一天按营业日算（营业日跟着班走的测试在 bar-bizday）。
// 整改 B 以后：看小结要"看营业数"，账的那两句只给"看账和提成"的人，"谁卖得最多"要开通业绩和提成（只开一样的人看到什么，在 fix-b-split）。
// 整改 E 以后：支出那句后面接本月累计；"平时"按记账天数平均；"全店送了几份"；没结的单带金额、关店后写"关店时"（收尾时从"桌"改成"单"，跟交班单一样）；
// 送退那句前面加让利（几句的细处在 fix-e-digest）。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, currentShiftId } from './lib.mjs'

let ctx, A, B, zhou, jie, lead
const t = {}
const p = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const digest = async (who, date) => ok(await get(who, '/bar/digest/get', date ? { date } : {}), '取小结')

// 营业日从早上 6 点算起：现在往前推 6 个钟头，落在哪天就是哪天
const biz = new Date(Date.now() - 6 * 3600 * 1000)
const Y = biz.getFullYear(), M = biz.getMonth(), D = biz.getDate()
const DAYS = new Date(Y, M + 1, 0).getDate()
const pad = (n) => String(n).padStart(2, '0')
const dateOf = (offset) => { const d = new Date(Y, M, D + offset); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}` }
// 跟后端一样的写法：整数不带小数，带千位的逗号
const yuan = (fen) => { const v = Math.abs(fen); const whole = Math.floor(v / 100).toLocaleString('en-US'); return (fen < 0 ? '−' : '') + (v % 100 === 0 ? whole : `${whole}.${pad(v % 100)}`) }
const RENT = 3000000
const rentToday = Math.floor((RENT * D) / DAYS) - Math.floor((RENT * (D - 1)) / DAYS)
const orderOn = async (who, tableId, productId, quantity) => {
  const id = ok(await post(who, '/bar/order/open', { tableId, guests: 2, staffId: who.userId }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId, quantity }] }), '点单')
  return id
}

before(async () => {
  ctx = await createShops(['A', 'B'], '小结测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 5, seats: 4 }), '建桌台')
  ids.forEach((id, i) => (t['a' + (i + 1)] = id))
  const cat = ok(await post(A, '/bar/category/create', { name: '酒水' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  p.mojito = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '莫吉托', price: 6200 }), '建商品')
  p.negroni = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '尼格罗尼', price: 7800 }), '建商品')
  zhou = await addStaff(A, '小周', { canGift: true, canRefund: true, canShift: true })
  jie = await addStaff(A, '阿杰', {})
  lead = await addStaff(A, '店长', { canSeeSales: true, canSeeBooks: true })
})
after(async () => { await ctx.cleanup() })

test('模块默认没开；要能看营业数；还没关店时给的是昨天的，没有营业记录就照实说', async () => {
  fail(await get(A, '/bar/digest/get'), '还没开通，看不了')
  await setModules(ctx.root, A, ['digest'])
  fail(await get(jie, '/bar/digest/get'), '没有"看营业数"的人看不了')
  const d = await digest(lead)
  assert.deepEqual([d.daysAgo, d.today, d.hasData, d.lines, d.income, d.orderCount, d.expense, d.balance], [1, false, false, ['这一天没有营业记录。'], 0, 0, null, null])
  fail(await get(lead, '/bar/digest/get', { date: dateOf(1) }), '明天的还没有')
  fail(await get(lead, '/bar/digest/get', { date: dateOf(-61) }), '太久以前的不给看')
  assert.equal((await digest(lead, dateOf(-60))).hasData, false)
})

test('一晚的生意写成几句话，每个数都对；只开通了小结时，不写支出、出品，也不写谁卖得最多', async () => {
  // 阿杰：3 杯金汤力，送 1 杯，收 136。小周：2 杯莫吉托，收 124，又退了 20。还有一桌没结
  const o1 = await orderOn(jie, t.a1, p.gt, 3)
  const item = ok(await get(jie, '/bar/order/get', { id: o1 }), '取订单').batches[0].items[0]
  ok(await post(zhou, '/bar/order/gift-item', { itemId: item.id, quantity: 1, reason: '熟客' }), '送一杯')
  ok(await post(zhou, '/bar/pay/pay', { orderId: o1, method: 3, amount: 13600 }), '收现金 136')
  const o2 = await orderOn(zhou, t.a2, p.mojito, 2)
  const pay2 = ok(await post(zhou, '/bar/pay/pay', { orderId: o2, method: 3, amount: 12400 }), '收现金 124')
  ok(await post(zhou, '/bar/pay/refund', { paymentId: pay2, amount: 2000, reason: '客人不满意' }), '退 20')
  await orderOn(jie, t.a3, p.negroni, 1)
  const d = await digest(lead, dateOf(0))
  assert.deepEqual([d.today, d.daysAgo, d.hasData, d.income, d.orderCount, d.expense, d.balance], [true, 0, true, 24000, 2, null, null])
  assert.deepEqual(d.lines, [
    '收了 240 元，结了 2 单，平均一单 120 元。',
    '赠送 68 元，退款 20 元。',
    '还有 1 单没结，共 78 元。'
  ], '"谁卖得最多"收进了业绩和提成模块，没开通不写')
})

test('开通了记账、出品统计、业绩和提成之后多出几句；哪一类开销比平时高，要记了一个星期以上的账才比', async () => {
  await setModules(ctx.root, A, ['ledger', 'output', 'perf'])
  ok(await post(A, '/bar/ledger/fixed-save', { month: dateOf(0).slice(0, 7), rent: RENT, salary: 0, utility: 0, other: 0 }), '填房租 3 万')
  ok(await post(jie, '/bar/ledger/expense-add', { amount: 152000, category: 1, note: '酒水进货' }), '进货 1520')
  let d = await digest(lead, dateOf(0))
  const expense = rentToday + 152000
  // 这个月今天才开始收钱（第一笔收款就在今天），房租从今天摊起：本月累计跟今天一样，同一个数不说两遍（monthBalance 照填）
  assert.deepEqual([d.income, d.expense, d.balance, d.monthBalance], [24000, expense, 24000 - expense, 24000 - expense])
  assert.deepEqual(d.lines, [
    '收了 240 元，结了 2 单，平均一单 120 元。',
    `花了 ${yuan(expense)} 元（其中摊到这一天的房租工资水电 ${yuan(rentToday)} 元），这一天亏 ${yuan(expense - 24000)} 元。`,
    '出了 6 份，金汤力最多（3 份），全店送了 1 份。',
    '阿杰卖得最多，136 元。',
    '赠送 68 元，退款 20 元。',
    '还有 1 单没结，共 78 元。'
  ], '刚开始记账，没有"平时"可比，不说哪一类高')
  // 补记 10 天前的一笔进货 300 元：记账从 10 天前开始，"平时"按这 10 天平均，每天 30 元；今天 1520 元就算高了
  ok(await post(A, '/bar/ledger/expense-add', { amount: 30000, category: 1, date: dateOf(-10) }), '补记 10 天前的进货')
  d = await digest(lead, dateOf(0))
  assert.equal(d.lines[2], '进货花了 1,520 元，比平时高（近 10 天平均每天 30 元）。')
  assert.equal(d.lines.length, 7)
  // 10 天前那一天：只有一笔开销，也算有记录
  const old = await digest(lead, dateOf(-10))
  assert.deepEqual([old.hasData, old.income, old.daysAgo], [true, 0, 10])
  assert.ok(old.lines[0].startsWith('收了 0 元。'))
})

test('关店了才给今天的小结；又开了班就还是给昨天的', async () => {
  assert.equal((await digest(lead)).daysAgo, 1, '班还开着，给的是昨天的')
  ok(await post(zhou, '/bar/shift/close', { shiftId: await currentShiftId(zhou), cashCounted: 24000 }), '交班')
  const d = await digest(lead)
  assert.deepEqual([d.daysAgo, d.today, d.income], [0, true, 24000], '关店了，给今天的')
  assert.ok(d.dateText.includes('月') && d.dateText.includes('周'))
  // 尼格罗尼那桌交班时还挂着：写的是交班单里存下的"关店时"
  assert.equal(d.lines[d.lines.length - 1], '关店时还有 1 单没结，共 78 元。')
  assert.deepEqual([d.unpaidCount, d.unpaidAmount, d.unpaidAtClose], [1, 7800, true])
  await orderOn(jie, t.a4, p.gt, 1)
  assert.equal((await digest(lead)).daysAgo, 1, '又开了班，还是给昨天的')
})

test('别家店看不到；关掉模块用不了', async () => {
  await setModules(ctx.root, B, ['digest'])
  const b = await digest(B, dateOf(0))
  assert.deepEqual([b.hasData, b.income, b.lines], [false, 0, ['这一天没有营业记录。']], 'B 店看不到 A 店的生意')
  await setModules(ctx.root, A, ['digest'], false)
  fail(await get(lead, '/bar/digest/get'), '关了就看不了')
  ok(await get(lead, '/bar/work/boss'), '老板的工作台照常')
  await setModules(ctx.root, A, ['digest'])
  assert.equal((await digest(lead, dateOf(0))).income, 24000)
})

test('送、退那一句跟老板工作台同一个算法：送了又退只算一次（算退单），按优惠送的不算赠送、算在前面的"优惠"里（整改 D 核对时补的）', async () => {
  // 原来是把这一天的退单赠送记录直接加起来：送了又退的那杯在赠送、退单里各算一遍，按优惠送的也算成赠送
  await setModules(ctx.root, A, ['promo'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '露台' }), '建区域')
  const [c1, c2] = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'C', start: 1, count: 2, seats: 4 }), '建桌台')
  // 两杯尼格罗尼，小周送了一杯，客人走时两杯都退了：赠送 0、退单 156
  const o = await orderOn(jie, c1, p.negroni, 2)
  const item = ok(await get(jie, '/bar/order/get', { id: o }), '取订单').batches[0].items[0]
  ok(await post(zhou, '/bar/order/gift-item', { itemId: item.id, quantity: 1, reason: '熟客' }), '送一杯')
  ok(await post(A, '/bar/order/void-item', { itemId: item.id, quantity: 2, reason: '客人不要了' }), '两杯都退')
  // 另一桌用"生日赠饮"送一杯金汤力：算在优惠里，不算赠送
  const birthday = ok(await post(A, '/bar/promo/create', { name: '生日赠饮', type: 3, giftProductId: p.gt }), '建送酒的优惠')
  const o2 = await orderOn(jie, c2, p.gt, 1)
  ok(await post(A, '/bar/promo/apply', { orderId: o2, promoId: birthday }), '用生日赠饮')
  const boss = ok(await get(lead, '/bar/work/boss'), '老板工作台')
  assert.deepEqual([boss.giftAmount, boss.voidAmount, boss.refundAmount, boss.promoAmount], [6800, 15600, 2000, 6800], '工作台：赠送只有第二个测试里手动送的那杯')
  const d = await digest(lead, dateOf(0))
  // 生日赠饮送的那杯金汤力算在"优惠"里（跟工作台"优惠"那一行同一个数），整改 E 起写在送退前面
  assert.ok(d.lines.includes('优惠 68 元，赠送 68 元，退单 156 元，退款 20 元。'), '小结跟工作台一样：' + d.lines.join(' | '))
  assert.equal(d.offAmount, boss.promoAmount)
})
