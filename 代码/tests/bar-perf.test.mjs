// 业绩和提成的测试。重点：提成一分一分算得对；退款按比例扣回、不多扣；改规则不动已经算好的；别家店碰不到。
// 整改 A 以后业绩、提成都从结清记录算，按营业日落在哪一段；"本班"是进行中的那一班（这个文件里从头到尾是同一班）。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, BASE, bizToday } from './lib.mjs'

let ctx, A, B, zhou, jie, lead
const t = {}
const p = {}
const o = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const CASH = 3
// 新规则保存之后过一两秒才生效（见 BarPerfService.effectiveFrom），等它生效再接着做
const saveRule = async (rateBp, products) => {
  ok(await post(A, '/bar/perf/rule-save', { rateBp, products }), '保存提成规则')
  await sleep(2100)
}
const mine = async (who) => ok(await get(who, '/bar/perf/mine'), '取我的业绩提成')
const board = async (who, range = 'today') => ok(await get(who, '/bar/perf/board', { range }), '取业绩排行')
const line = (l) => [l.amount, l.orderCount, l.rateCommission, l.fixedCommission, l.fixedQuantity, l.clawback, l.commission]
// 开一张桌，按 [谁, 酒, 几份] 一轮一轮点，返回订单编号（v1.4.0 K2：多人同桌自动用辅助桌并台保留各人营销归属）
const orderOn = async (tableId, rounds) => {
  const firstWho = rounds[0][0]
  const id = ok(await post(firstWho, '/bar/order/open', { tableId, guests: 2, staffId: firstWho.userId }), '开台')
  for (const [who, productId, quantity] of rounds) {
    if (who.userId === firstWho.userId) {
      ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId, quantity }] }), '点单')
    } else {
      const tmpId = ok(await post(who, '/bar/order/open', { tableId: t.tmp, guests: 2, staffId: who.userId }), '开辅助桌')
      ok(await post(who, '/bar/order/place', { orderId: tmpId, items: [{ productId, quantity }] }), '点单')
      ok(await post(A, '/bar/order/merge', { fromId: tmpId, toId: id }), '并入主桌')
    }
  }
  return id
}
const items = async (id) => ok(await get(A, '/bar/order/get', { id }), '取订单').batches.flatMap((b) => b.items)
const payCash = async (orderId, amount) => ok(await post(zhou, '/bar/pay/pay', { orderId, method: CASH, amount }), '收现金')

before(async () => {
  ctx = await createShops(['A', 'B'], '提成测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 8, seats: 4 }), '建桌台')
  ids.forEach((id, i) => (t['a' + (i + 1)] = id))
  t.tmp = ids[7]
  const cat = ok(await post(A, '/bar/category/create', { name: '酒水' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  p.macallan = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '麦卡伦 12 年', price: 128000 }), '建商品')
  p.fries = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '薯条', price: 3800 }), '建商品')
  const bcat = ok(await post(B, '/bar/category/create', { name: '酒水' }), 'B 店建分类')
  p.bgt = ok(await post(B, '/bar/product/create', { categoryId: bcat, name: '金汤力', price: 6800 }), 'B 店建商品')
  // 小周能收款、打折、赠送、退款；阿杰什么权限都没有；店长只多两样：看营业数、看账和提成（只开一样的人看到什么，在 fix-b-split）
  zhou = await addStaff(A, '小周', { canVoid: true, canGift: true, discountFloor: 10, canRefund: true, canShift: true })
  jie = await addStaff(A, '阿杰', {})
  lead = await addStaff(A, '店长', { canSeeSales: true, canSeeBooks: true })
})
after(async () => { await ctx.cleanup() })

test('模块默认没开；规则只有店主能改，填错的存不进去', async () => {
  fail(await get(A, '/bar/perf/rule'), '还没开通，看不了规则')
  fail(await get(jie, '/bar/perf/mine'), '还没开通，看不了提成')
  fail(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: [] }), '还没开通，存不了')
  await setModules(ctx.root, A, ['perf'])
  assert.deepEqual(ok(await get(A, '/bar/perf/rule'), '取规则'), { rateBp: 0, topupRateBp: 500, waiterTiers: [], effectiveFrom: null, effectiveDate: null, products: [], groupons: [], canBackdate: false, backdated: false },
    '从没设过：比例是 0，没有指定酒款，没有团购套餐；本月还没结过单，不能选"本月已结的单也算"（0.6.4：会员充值的提成比例默认 5%）')
  const good = [{ productId: p.macallan, amount: 3000 }, { productId: p.fries, amount: 0 }]
  fail(await post(zhou, '/bar/perf/rule-save', { rateBp: 500, products: good }), '员工不能改规则')
  fail(await post(lead, '/bar/perf/rule-save', { rateBp: 500, products: good }), '能看营业数和账也不能改规则')
  fail(await post(A, '/bar/perf/rule-save', { rateBp: -1, products: [] }), '比例不能是负数')
  fail(await post(A, '/bar/perf/rule-save', { rateBp: 10001, products: [] }), '比例不能超过 100%')
  fail(await post(A, '/bar/perf/rule-save', { rateBp: 5.5, products: [] }), '比例不能带小数')
  fail(await post(A, '/bar/perf/rule-save', { products: [] }), '比例要填')
  fail(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: [{ productId: p.gt, amount: -1 }] }), '每份提成不能是负数')
  fail(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: [{ productId: p.gt, amount: 30.5 }] }), '每份提成不能带小数')
  fail(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: [{ productId: p.gt, amount: 1000001 }] }), '每份提成太大')
  fail(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: [{ productId: p.gt, amount: 100 }, { productId: p.gt, amount: 200 }] }), '同一款酒不能设两次')
  fail(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: [{ productId: 99999999, amount: 100 }] }), '酒单上没有这款')
  fail(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: [{ productId: p.bgt, amount: 100 }] }), '不能把别家店的酒设成指定酒款')
  assert.equal(ok(await get(A, '/bar/perf/rule'), '取规则').effectiveFrom, null, '上面那些都没存进去')
  // 全店 5%；麦卡伦每瓶提 30 元；薯条不算提成
  await saveRule(500, good)
  const rule = ok(await get(A, '/bar/perf/rule'), '取规则')
  assert.equal(rule.rateBp, 500)
  assert.deepEqual(rule.products.map((x) => [x.name, x.price, x.amount, x.removed, x.monthQuantity, x.monthCommission]),
    [['麦卡伦 12 年', 128000, 3000, false, 0, 0], ['薯条', 3800, 0, false, 0, 0]])
  // 员工也能看规则（要知道自己的提成是怎么算的），但看不到全店卖了多少
  const seen = ok(await get(jie, '/bar/perf/rule'), '员工取规则')
  assert.deepEqual(seen.products.map((x) => [x.name, x.amount, x.monthQuantity, x.monthCommission]), [['麦卡伦 12 年', 3000, null, null], ['薯条', 0, null, null]])
})

test('结清才算：按比例的和指定酒款的分开算，各人算各人的；打折按折后的算', async () => {
  // 阿杰点 2 杯金汤力、1 瓶麦卡伦；小周点 1 杯金汤力、1 份薯条。合计 1522 元
  o.first = await orderOn(t.a1, [[jie, p.gt, 2], [jie, p.macallan, 1], [zhou, p.gt, 1], [zhou, p.fries, 1]])
  assert.deepEqual(line((await mine(jie)).today), [0, 0, 0, 0, 0, 0, 0], '挂着没结的单不算')
  ok(await post(zhou, '/bar/pay/discount', { orderId: o.first, discountRate: 90, reduceAmount: 0, wipeZero: false }), '9 折')
  o.firstPayment = await payCash(o.first, 136980)
  // 阿杰：业绩 1274.4。金汤力那 122.4 按 5% 是 6.12；麦卡伦 1 瓶 30 元。提成 36.12
  let m = await mine(jie)
  assert.deepEqual(line(m.today), [127440, 1, 612, 3000, 1, 0, 3612])
  assert.deepEqual(line(m.month), line(m.today))
  assert.deepEqual(line(m.shift), line(m.today), '本班跟今天一样：都在同一班里')
  assert.deepEqual([m.rateBp, m.fixedCount], [500, 2])
  // 小周：业绩 95.4。金汤力那 61.2 按 5% 是 3.06；薯条设的是 0，不算。提成 3.06
  m = await mine(zhou)
  assert.deepEqual(line(m.today), [9540, 1, 306, 0, 0, 0, 306])
  assert.deepEqual(line(m.shift), line(m.today))
  // 跟工作台上的业绩是同一个数
  assert.equal(ok(await get(jie, '/bar/work/mine'), '工作台上我的业绩').amount, 127440)
  assert.equal(ok(await get(zhou, '/bar/work/mine'), '工作台上我的业绩').amount, 9540)
  // 排行：业绩高的在前，合计对得上
  fail(await get(jie, '/bar/perf/board'), '没有"看营业数"的人看不了排行')
  const b = await board(lead)
  assert.deepEqual(b.list.map((l) => [l.name, l.amount, l.commission, l.selfOrder]), [['阿杰', 127440, 3612, false], ['小周', 9540, 306, false]])
  assert.deepEqual(line(b.total), [136980, 2, 918, 3000, 1, 0, 3918])
  assert.deepEqual(line((await board(A, 'week')).total), line(b.total))
  assert.deepEqual(line((await board(A, 'month')).total), line(b.total))
  fail(await get(A, '/bar/perf/board', { range: 'year' }), '只有今天、本周、本月')
  // 指定酒款本月卖了几份、提了多少
  const rule = ok(await get(A, '/bar/perf/rule'), '取规则')
  assert.deepEqual(rule.products.map((x) => [x.name, x.monthQuantity, x.monthCommission]), [['麦卡伦 12 年', 1, 3000], ['薯条', 1, 0]])
})

test('送的、退的不算份数；整单免单的不算提成', async () => {
  // 3 瓶麦卡伦：送 1 瓶、退 1 瓶，只收 1 瓶的钱
  o.second = await orderOn(t.a2, [[jie, p.macallan, 3]])
  const [item] = await items(o.second)
  ok(await post(zhou, '/bar/order/gift-item', { itemId: item.id, quantity: 1, reason: '熟客' }), '送一瓶')
  ok(await post(zhou, '/bar/order/void-item', { itemId: item.id, quantity: 1, reason: '点错了' }), '退一瓶')
  await payCash(o.second, 128000)
  let m = await mine(jie)
  assert.deepEqual(line(m.today), [127440 + 128000, 2, 612, 6000, 2, 0, 6612], '只多了 1 瓶的 30 元')
  // 整单免单：1 瓶麦卡伦 1 杯金汤力，全免。业绩是 0，提成也是 0（指定酒款也不算）
  const free = await orderOn(t.a3, [[jie, p.macallan, 1], [jie, p.gt, 1]])
  ok(await post(A, '/bar/pay/discount', { orderId: free, discountRate: 100, reduceAmount: 134800, wipeZero: false }), '全免')
  ok(await post(A, '/bar/pay/settle', { orderId: free }), '结清')
  m = await mine(jie)
  assert.deepEqual(line(m.today), [255440, 3, 612, 6000, 2, 0, 6612], '单数多了一张，钱一分没多')
  assert.deepEqual(line(m.shift), line(m.today))
  assert.equal(ok(await get(jie, '/bar/work/mine'), '工作台上我的业绩').amount, 255440)
})

test('结清之后退款：退掉几成，提成扣回几成；分两次全退完，正好全扣回，不多扣', async () => {
  // 第一张单（阿杰 1274.4 提 36.12，小周 95.4 提 3.06）先退一成
  ok(await post(zhou, '/bar/pay/refund', { paymentId: o.firstPayment, amount: 13698, reason: '客人不满意' }), '退一成')
  let m = await mine(jie)
  assert.deepEqual(line(m.today), [255440 - 12744, 3, 612, 6000, 2, 361, 6612 - 361], '36.12 的一成，四舍五入是 3.61')
  assert.deepEqual([m.today.grossAmount, m.today.refundAmount], [255440, 12744])
  m = await mine(zhou)
  assert.deepEqual(line(m.today), [9540 - 954, 1, 306, 0, 0, 31, 275], '3.06 的一成，四舍五入是 0.31')
  // 再把剩下的全退掉
  ok(await post(zhou, '/bar/pay/refund', { paymentId: o.firstPayment, amount: 136980 - 13698, reason: '整单退' }), '全退')
  m = await mine(jie)
  assert.deepEqual(line(m.today), [128000, 3, 612, 6000, 2, 3612, 3000], '第一张单的 36.12 正好全扣回，只剩第二张单的 30 元')
  m = await mine(zhou)
  assert.deepEqual(line(m.today), [0, 1, 306, 0, 0, 306, 0])
  assert.deepEqual(line(m.shift), line(m.today), '本班的退款扣回也一样')
  assert.equal(ok(await get(jie, '/bar/work/mine'), '工作台上我的业绩').amount, 128000)
  assert.equal(ok(await get(zhou, '/bar/work/mine'), '工作台上我的业绩').amount, 0)
})

test('改规则只影响之后结的单：已经算好的提成不变，退款扣回也按当初那一版', async () => {
  const before = line((await mine(jie)).today)
  // 改成全店 10%，不设指定酒款
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 1000, products: [] }), '改规则')
  assert.deepEqual(line((await mine(jie)).today), before, '刚改完，之前的提成没变')
  await sleep(2100)
  assert.deepEqual(line((await mine(jie)).today), before, '过一会儿再看，之前的提成还是没变')
  // 新结的单按新规则：1 瓶麦卡伦 1 杯金汤力，1348 元的 10% 是 134.8
  o.third = await orderOn(t.a4, [[jie, p.macallan, 1], [jie, p.gt, 1]])
  o.thirdPayment = await payCash(o.third, 134800)
  let m = await mine(jie)
  assert.deepEqual(line(m.today), [128000 + 134800, 4, 612 + 13480, 6000, 2, 3612, 3000 + 13480])
  // 第二张单是按旧规则给的 30 元，现在全退：扣回的是 30 元，不是新规则的 10%
  const info = ok(await get(A, '/bar/pay/info', { orderId: o.second }), '取第二张单的收款')
  ok(await post(zhou, '/bar/pay/refund', { paymentId: info.payments[0].id, amount: 128000, reason: '酒有问题' }), '第二张单全退')
  m = await mine(jie)
  assert.deepEqual(line(m.today), [134800, 4, 612 + 13480, 6000, 2, 3612 + 3000, 13480])
  const rule = ok(await get(A, '/bar/perf/rule'), '取规则')
  assert.deepEqual([rule.rateBp, rule.products.length], [1000, 0])
})

test('月度提成表：每个人一行，合计对得上，退款扣回有明细；能导出成表格', async () => {
  fail(await get(jie, '/bar/perf/month'), '没有"看账和提成"的人看不了提成表')
  fail(await get(A, '/bar/perf/month', { month: '2026-13' }), '月份填错')
  fail(await get(A, '/bar/perf/month', { month: '2999-01' }), '还没到的月份')
  const m = ok(await get(lead, '/bar/perf/month'), '取本月提成表')
  assert.equal(m.current, true)
  // 本月按营业日：1 号到今天
  const today = bizToday()
  assert.deepEqual([m.month, m.fromDate, m.toDate], [today.slice(0, 7), today.slice(0, 8) + '01', today])
  // 列全员（整改 D）：这个月没卖的店长也有一行，全是 0，排在最后
  assert.deepEqual(m.list.map((l) => [l.name, ...line(l)]), [
    ['阿杰', 134800, 4, 612 + 13480, 6000, 2, 6612, 13480],
    ['小周', 0, 1, 306, 0, 0, 306, 0],
    ['店长', 0, 0, 0, 0, 0, 0, 0]
  ])
  assert.deepEqual(m.list.map((l) => l.owner), [false, false, false], '店主这个月没卖，不列')
  assert.deepEqual(line(m.total), [134800, 5, 918 + 13480, 6000, 2, 6918, 13480])
  assert.deepEqual([m.total.grossAmount, m.total.refundAmount], [136980 + 128000 + 134800, 136980 + 128000])
  assert.deepEqual([m.total.reopenCount, m.total.reopenAmount, m.total.reopenCommission], [0, 0, 0], '没有反结账，冲回的几栏都是 0')
  // 扣回的明细：第一张单两次退款各两个人，第二张单一次退款一个人
  assert.deepEqual(m.deductions.map((d) => [d.kind, d.name, d.tableNo, d.amount, d.commission, d.reason]), [
    ['refund', '阿杰', 'A1', 12744, 361, '客人不满意'], ['refund', '小周', 'A1', 954, 31, '客人不满意'],
    ['refund', '阿杰', 'A1', 127440 - 12744, 3612 - 361, '整单退'], ['refund', '小周', 'A1', 9540 - 954, 306 - 31, '整单退'],
    ['refund', '阿杰', 'A2', 128000, 3000, '酒有问题']
  ])
  assert.equal(m.deductions.reduce((s, d) => s + d.commission, 0), m.total.clawback, '明细加起来等于合计')
  // 上个月（营业日）没开张：一行都没有；过完的月份是整月
  const [y, mo] = today.split('-').map(Number)
  const last = new Date(y, mo - 2, 1)
  const lastMonth = `${last.getFullYear()}-${String(last.getMonth() + 1).padStart(2, '0')}`
  const lastDay = `${lastMonth}-${String(new Date(y, mo - 1, 0).getDate()).padStart(2, '0')}`
  const empty = ok(await get(A, '/bar/perf/month', { month: lastMonth }), '取上个月提成表')
  assert.deepEqual([empty.month, empty.current, empty.list.length, empty.deductions.length, empty.total.commission], [lastMonth, false, 0, 0, 0])
  assert.deepEqual([empty.fromDate, empty.toDate], [lastMonth + '-01', lastDay])
  // 导出
  const download = (who) => fetch(BASE + '/bar/perf/month-export', { headers: { Authorization: 'Bearer ' + who.token, 'tenant-id': String(who.tenantId) } })
  let res = await download(lead)
  assert.equal(res.status, 200)
  assert.match(res.headers.get('content-type'), /spreadsheetml/)
  assert.match(res.headers.get('content-disposition'), /attachment/)
  const bytes = Buffer.from(await res.arrayBuffer())
  assert.equal(bytes.subarray(0, 2).toString(), 'PK', '是一个表格文件')
  assert.ok(bytes.length > 2000)
  res = await download(jie)
  assert.notEqual((await res.json()).code, 0, '没有权限的人导不出来')
})

test('别家店碰不到：看不到别家的规则、业绩、提成表', async () => {
  await setModules(ctx.root, B, ['perf'])
  assert.deepEqual(ok(await get(B, '/bar/perf/rule'), 'B 店取规则'), { rateBp: 0, topupRateBp: 500, waiterTiers: [], effectiveFrom: null, effectiveDate: null, products: [], groupons: [], canBackdate: false, backdated: false })
  assert.equal((await board(B, 'month')).list.length, 0)
  const m = ok(await get(B, '/bar/perf/month'), 'B 店取提成表')
  assert.deepEqual([m.list.length, m.deductions.length], [0, 0])
  ok(await post(B, '/bar/perf/rule-save', { rateBp: 800, products: [{ productId: p.bgt, amount: 500 }] }), 'B 店存自己的规则')
  assert.equal(ok(await get(A, '/bar/perf/rule'), 'A 店取规则').rateBp, 1000, 'B 店改规则不影响 A 店')
})

test('关掉模块：提成、工作台上我的业绩看不了，但规则还在、交班单上每个人的业绩照常；再开回来接着用', async () => {
  await setModules(ctx.root, A, ['perf'], false)
  fail(await get(jie, '/bar/perf/mine'), '关了就看不了提成')
  fail(await get(A, '/bar/perf/board'), '关了就看不了排行')
  fail(await post(A, '/bar/perf/rule-save', { rateBp: 0, products: [] }), '关了就改不了规则')
  // "每人卖了多少"收进了业绩和提成模块（整改 B）：工作台上我的业绩跟着关；交班单上的照有（这个文件从头到尾是同一班）
  assert.equal((await get(jie, '/bar/work/mine')).code, 1100009000, '关了工作台上我的业绩也用不了')
  const boss = ok(await get(A, '/bar/work/boss'), '老板的工作台照常')
  assert.deepEqual(boss.staff, [], '只是每个人的业绩不显示')
  const shift = ok(await get(A, '/bar/shift/current'), '取本班')
  assert.equal(shift.report.staff.find((x) => x.name === '阿杰').amount, 134800, '交班单上每个人的业绩照常')
  await setModules(ctx.root, A, ['perf'])
  assert.equal(ok(await get(A, '/bar/perf/rule'), '取规则').rateBp, 1000, '再开回来，规则还在')
  assert.equal((await mine(jie)).today.commission, 13480)
  assert.equal(ok(await get(jie, '/bar/work/mine'), '工作台上我的业绩').amount, 134800, '再开回来，工作台上的业绩也回来了')
})
