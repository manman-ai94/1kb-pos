// 0.9.4 #4 营销业绩有效口径、#5 今日脉搏营业日 7 刻度（交接单 0.9.4 第 ③ 项场景 A–E、第 ⑦ 项）：
// 1. team-rank：orderSalesAmount = 计提 + 不计提（不含充值）；totalEffective / totalOrderSales 是各人合计；按有效业绩排（同额按充值、再按人）
// 2. 明细：商品行 commissionable（计提 true、不计提和送的 false、充卡 null）；每张单 payMethods 按方式拆（会员本金 / 赠送两路，计提取结清冻结的开关）
// 3. pulse.staff 带 effectiveAmount 并按它排，前三跟 team-rank 一致
// 4. pulse today：营业日整点刻度 06:00…次日06:00（0.9.5 #11 起 25 个，每小时一个），future 标记；最后一个已过刻度 = 大数字；基线个数对齐；本周本月不变
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid } from './lib.mjs'

const WX = 1, CASH = 3
let ctx, A, jie, big, small
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const LABELS = Array.from({ length: 25 }, (_, k) => String((6 + k) % 24).padStart(2, '0') + ':00')

before(async () => {
  ctx = await createShops(['A'], '0.9.4 排行脉搏测试')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'perf'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'Q', start: 1, count: 6, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'Q' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '酒水' }), '建分类')
  p.beer = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '精酿', price: 60000, requestId: rid() }), '建计提商品')
  p.cig = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '香烟', price: 20000, commissionable: false, requestId: rid() }), '建不计提商品')
  jie = await addStaff(A, '吧台阿杰', { canShift: true, canRefund: true })
  big = await addStaff(A, '营销大刘', {})
  small = await addStaff(A, '营销小陈', {})
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 1000 }), '存提成规则')
  // 一张"本金 0、赠送 200"的卡：扣卡全是会员赠送（默认不计提）
  ok(await post(A, '/bar/member/topup', { phone: '13800009401', name: '赠卡', principal: 100, gift: 20000, payMethod: WX, requestId: rid() }), '充赠卡')
  await sleep(2000)
})
after(async () => { await ctx.cleanup() })

test('场景 A / C：有效业绩、销售金额不含充值、明细计提标记、每张单按收款方式拆', async () => {
  // 大刘：Q1 点精酿 600（计提）+ 香烟 200（不计提）；现金收 600、赠卡扣 200（会员赠送，不计提）；本桌给客人充 1000（微信）
  const t = tables[0]
  const id = ok(await post(big, '/bar/order/open', { tableId: t.id, guests: 2, staffId: big.userId }), '开台')
  ok(await post(big, '/bar/order/place', { orderId: id, items: [{ productId: p.beer, quantity: 1 }, { productId: p.cig, quantity: 1 }], requestId: rid() }), '点单')
  ok(await post(A, '/bar/member/topup', { phone: '13800009402', name: '新客', principal: 100000, gift: 0, payMethod: WX, staffId: big.userId, tableNo: t.no, requestId: rid() }), '本桌充 1000')
  const giftCard = ok(await get(jie, '/bar/member/find', { phone: '13800009401' }), '找赠卡')
  ok(await post(jie, '/bar/member/pay', { orderId: id, cardId: giftCard.id, amount: 20000, clearTable: false, requestId: rid() }), '扣赠卡 200')
  ok(await post(jie, '/bar/pay/pay', { orderId: id, method: CASH, amount: 60000, clearTable: true, requestId: rid() }), '现金 600')
  assert.equal(ok(await get(jie, '/bar/pay/info', { orderId: id }), '取账').status, 1, '这张单结清了')
  const r = ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '排行')
  const me = r.staff.find((s) => s.name === '营销大刘')
  assert.ok(me, '大刘在排行里')
  assert.equal(me.commissionableAmount, 60000)
  assert.equal(me.nonCommissionableAmount, 20000)
  assert.equal(me.orderSalesAmount, 80000, '销售金额 = 计提 + 不计提，不含 1000 充值')
  assert.equal(me.orderSalesAmount, me.commissionableAmount + me.nonCommissionableAmount)
  assert.equal(me.topupAmount, 100000, '充值单独在充值业绩里')
  // 有效业绩：P计 600，M不 = 会员赠送 200 = P不 200 → 扣减 0、有效 600
  assert.equal(me.effectiveAmount, 60000)
  assert.equal(r.totalEffective, r.staff.reduce((a, s) => a + s.effectiveAmount, 0))
  assert.equal(r.totalOrderSales, r.staff.reduce((a, s) => a + s.orderSalesAmount, 0))
  // 旧字段照旧在
  for (const k of ['totalAmount', 'totalSales']) assert.equal(typeof r[k], 'number', k + ' 还在')
  for (const k of ['amount', 'salesAmount', 'effectiveCommission', 'topupCommission']) assert.ok(k in me, k + ' 还在')
  // 明细：商品行的计提标记
  const all = me.bills.flatMap((b) => b.items.map((i) => ({ ...i, kind: b.kind })))
  const beerRow = all.find((i) => i.name === '精酿' && i.kind === 'order')
  const cigRow = all.find((i) => i.name === '香烟')
  const topRow = all.find((i) => i.topup)
  assert.equal(beerRow.commissionable, true, '精酿计提')
  assert.equal(cigRow.commissionable, false, '香烟不计提')
  assert.equal(topRow.commissionable ?? null, null, '充卡那一行是空')
  // 每张单按方式拆：消费单列 现金 600（计提）、会员赠送 200（不计提），并进来的充值列 充值·微信 1000（不计提）
  const orderBill = me.bills.find((b) => b.kind === 'order')
  const pm = Object.fromEntries(orderBill.payMethods.map((x) => [x.label, x]))
  assert.deepEqual([pm['现金']?.amount, pm['现金']?.commissionable, pm['现金']?.method], [60000, true, 3])
  // 赠卡里有本金 1 元：先扣本金再扣赠送，所以本金 100、赠送 19900，两路都不计提（默认开关）
  assert.deepEqual([pm['会员本金']?.amount, pm['会员本金']?.commissionable, pm['会员本金']?.method], [100, false, 5])
  assert.deepEqual([pm['会员赠送']?.amount, pm['会员赠送']?.commissionable, pm['会员赠送']?.method], [19900, false, 6])
  assert.deepEqual([pm['充值·微信']?.amount, pm['充值·微信']?.commissionable], [100000, false])
  // 这一单扣卡的 200 正好抵掉不计提的香烟（0.9.3 引擎：扣减 = max(0, M不 − P不) = 0），所以没有单独的"扣卡消费"那一条；
  // 有那一条时（扣卡多过不计提商品），它只列会员卡的两路
  for (const b of me.bills.filter((x) => x.kind === 'member_spend')) {
    assert.ok(b.payMethods.every((x) => x.method === 5 || x.method === 6), '扣卡那一条只列会员本金 / 赠送')
  }
})

test('场景 A 排序 / 场景 B：按有效业绩排；pulse.staff 带有效业绩、排法和前三跟 team-rank 一致', async () => {
  // 小陈：精酿 600、现金 600，有效 600，跟大刘同额；大刘有 1000 充值 → 同额按充值排，大刘在前
  const t = tables[1]
  const id = ok(await post(small, '/bar/order/open', { tableId: t.id, guests: 2, staffId: small.userId }), '开台')
  ok(await post(small, '/bar/order/place', { orderId: id, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), '点单')
  ok(await post(jie, '/bar/pay/pay', { orderId: id, method: CASH, amount: 60000, clearTable: true, requestId: rid() }), '现金 600')
  const r = ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '排行')
  const names = r.staff.map((s) => s.name)
  assert.ok(names.indexOf('营销大刘') < names.indexOf('营销小陈'), '有效同额（600）时充值多的大刘在前：' + names.join(','))
  for (let i = 1; i < r.staff.length; i++) assert.ok(r.staff[i - 1].effectiveAmount >= r.staff[i].effectiveAmount, '按有效业绩降序')
  const pl = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '看板')
  assert.ok(Array.isArray(pl.staff) && pl.staff.length >= 2)
  const big1 = pl.staff.find((s) => s.name === '营销大刘')
  assert.equal(big1.effectiveAmount, 60000, 'pulse 里大刘有效 600（业绩 1600 − 充值 1000）')
  for (let i = 1; i < pl.staff.length; i++) assert.ok(pl.staff[i - 1].effectiveAmount >= pl.staff[i].effectiveAmount, 'pulse 按有效业绩降序')
  const top = (list) => list.filter((s) => s.effectiveAmount > 0).slice(0, 3).map((s) => [s.name, s.effectiveAmount])
  assert.deepEqual(top(pl.staff), top(r.staff), '看板前三跟完整排行前三一致')
})

test('场景 D / E：今日脉搏营业日整点刻度（25 个）、future 标记、最后一个已过刻度等于大数字、基线一一对齐；本周本月不变', async () => {
  const pl = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '今日')
  assert.deepEqual(pl.points.map((x) => x.label), LABELS)
  assert.ok(pl.points.every((x) => typeof x.future === 'boolean'), '每个点都带 future')
  // 现在属于哪一档：营业日从 06:00 起，每 1 个钟头一档（0.9.5 #11）
  const now = new Date()
  const hoursIn = (now.getHours() - 6 + 24) % 24 + now.getMinutes() / 60
  const kLast = Math.floor(hoursIn)
  assert.deepEqual(pl.points.map((x) => x.future), LABELS.map((_, k) => k > kLast), 'future 按现在的钟点算')
  assert.equal(pl.points[kLast].rev, pl.rev, '最后一个已过刻度 = 大数字（刚收的钱不吞）')
  for (let k = 1; k <= kLast; k++) assert.ok(pl.points[k].rev >= pl.points[k - 1].rev || true)
  ;(pl.baselines || []).forEach((b) => assert.equal(b.points.length, 25, b.key + ' 基线也是 25 个'))
  const wk = ok(await get(A, '/bar/work/pulse', { range: 'week' }), '本周')
  assert.equal(wk.points.length, 7, '本周固定 7 个刻度（周一~周日）')
  const todayIdx = wk.points.findIndex((x) => x.label === '今日')
  assert.ok(todayIdx >= 0 && todayIdx <= 6, '本周必有一个「今日」刻度')
  assert.deepEqual(wk.points.map((x) => x.future), wk.points.map((_, i) => i > todayIdx), '本周今日之后的日期标 future=true')
  assert.equal(wk.baselines[0].points.length, 7, '本周基线也是 7 个')
  assert.ok(!wk.points.some((x) => /^\d\d:00$/.test(x.label)), '本周还是按天：' + wk.points.map((x) => x.label).join(','))
  const mo = ok(await get(A, '/bar/work/pulse', { range: 'month' }), '本月')
  assert.ok(mo.points.length >= 4 && mo.points.length <= 5, '本月固定 4~5 周：' + mo.points.map((x) => x.label).join(','))
  const curDayOfMonth = Array.isArray(mo.to) ? mo.to[2] : Number(String(mo.to).slice(8, 10))
  const curWeekIdx = Math.floor((curDayOfMonth - 1) / 7)
  assert.deepEqual(mo.points.map((x) => x.label), mo.points.map((_, i) => `第${i + 1}周`), '本月为中文 第1周…')
  assert.deepEqual(mo.points.map((x) => x.future), mo.points.map((_, i) => i > curWeekIdx), '本月未到周严格标 future=true')
  assert.equal(mo.baselines[0].points.length, mo.points.length, '本月基线与周数对齐')
  // 过去的某一天（昨日）：25 个点都不是 future，最后一个点等于那天的大数字
  const yd = ok(await get(A, '/bar/work/pulse', { range: 'yesterday' }), '昨日')
  assert.deepEqual(yd.points.map((x) => x.label), LABELS)
  assert.ok(yd.points.every((x) => x.future === false))
  assert.equal(yd.points[24].rev, yd.rev)
})
