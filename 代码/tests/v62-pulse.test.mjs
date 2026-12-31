// 6.2 老板看板（/bar/work/pulse）：本周从上个月最后几天算起时也要出数。
// 2026-12-09 自查查出来的：记账那边一段营业日不能跨月，本周跨了月整个接口报 500，看板就整块空掉。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, currentShiftId, setShiftBizDate, rid, sql } from './lib.mjs'

let ctx, A
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

before(async () => {
  ctx = await createShops(['A'], '看板跨月测试')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['ledger'])
})
after(async () => { await ctx.cleanup() })

test('本周跨月（周一在上个月）：今晚、本周、本月三段都出数，本周的支出是两个月各自那几天加起来', async () => {
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const [tableId] = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'K', start: 1, count: 1, seats: 2 }), '建桌台')
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  const gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  const orderId = ok(await post(A, '/bar/order/open', { tableId, guests: 2 }), '开台（顺带开班）')
  // 把这一班的营业日挪到 2026-12-01（周二）：这一周的周一是 11 月 30 日
  setShiftBizDate(A, await currentShiftId(A), '2026-12-01')
  ok(await post(A, '/bar/order/place', { orderId, items: [{ productId: gt, quantity: 1 }], requestId: rid() }), '点单')
  ok(await post(A, '/bar/pay/pay', { orderId, method: 3, amount: 6800, requestId: rid() }), '收现金')
  const today = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '今晚')
  const week = ok(await get(A, '/bar/work/pulse', { range: 'week' }), '本周')
  const month = ok(await get(A, '/bar/work/pulse', { range: 'month' }), '本月')
  assert.deepEqual([week.from, week.to], [[2026, 11, 30], [2026, 12, 1]], '本周是 11-30 到 12-01')
  assert.deepEqual([today.rev, week.rev, month.rev], [6800, 6800, 6800])
  // 1.5.1：本周固定给齐 周一~周日 7 个刻度（未到日子 future=true，基线与刻度 7 对 7 对齐）
  assert.deepEqual(
    week.points.map((p) => [p.label, p.future]),
    [['周一', false], ['今日', false], ['周三', true], ['周四', true], ['周五', true], ['周六', true], ['周日', true]],
  )
  assert.equal(week.points.reduce((s, p) => s + p.rev, 0), week.rev, '本周未来点为 0，全部加总仍等于本周实收')
  assert.equal(week.baselines[0].points.length, 7, '本周对比上周基线也固定 7 天')
  assert.ok(Number.isInteger(week.expense) && week.expense >= today.expense, `本周的支出 ${week.expense} 不比今晚的 ${today.expense} 少`)
  // 本月：固定给齐当月全部周段（第1周~第5周），未到周 future=true，末尾不接"本月"合计点
  assert.deepEqual(
    month.points.map((p) => [p.label, p.future]),
    [['第1周', false], ['第2周', true], ['第3周', true], ['第4周', true], ['第5周', true]],
  )
  assert.equal(month.points.reduce((s, p) => s + p.rev, 0), month.rev, '本月未来周为 0，全部加总仍等于本月实收')
  assert.equal(month.baselines[0].points.length, 5, '本月对比上月基线与本月周数一一对齐')
  // 战报用的两个数：营业过几个晚上、今晚最晚一张单几点结的
  assert.equal(today.nights, 1)
  assert.ok(today.lastSettleAt, '结过单了，有最晚一张单的时刻')
  assert.equal(today.staleDays ?? null, null, '这一班刚开，没跨天')
  // 这一班开了三天没交：横轴按天标，告诉前端跨了几天
  sql(`update bar_shift set opened_at = date_sub(now(), interval 3 day) where tenant_id = ${Number(A.tenantId)} and id = ${Number(await currentShiftId(A))}`)
  const stale = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '跨天的今晚')
  assert.equal(stale.staleDays, 3)
  // 0.9.4 起跨天没交班也按当前营业日 7 刻度画；比今天 06:00 还早进的钱算进第一个点起步，最后一个已过的刻度等于大数字
  assert.deepEqual(stale.points.map((p) => p.label), Array.from({ length: 25 }, (_, k) => String((6 + k) % 24).padStart(2, '0') + ':00'))
  const kNow = stale.points.reduce((acc, x, i) => (x.future ? acc : i), 0)
  assert.equal(stale.points[kNow].rev, 6800)
})

test('1.5.1 周一/月初全周期刻度与上周同期基线对齐（周一仅首点非未来，基线 7 天完整且精确对应上周周一/周二）', async () => {
  const tId = Number(A.tenantId)
  // 再造一笔收款，分别放到上周一(2026-12-21)和上周二(2026-12-22)，把当前营业日拨到周一(2026-12-28)
  const areas = ok(await get(A, '/bar/area/list'), '查区域')
  const [tableId2] = ok(await post(A, '/bar/table/batch-create', { areaId: areas[0].id, prefix: 'M', start: 1, count: 1, seats: 2 }), '建测试桌')
  const cats = ok(await get(A, '/bar/category/list'), '查分类')
  const p2 = ok(await post(A, '/bar/product/create', { categoryId: cats[0].id, name: '威士忌酸', price: 5000 }), '建商品2')
  const o2 = ok(await post(A, '/bar/order/open', { tableId: tableId2, guests: 1 }), '开台2')
  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: p2, quantity: 1 }], requestId: rid() }), '点单2')
  ok(await post(A, '/bar/pay/pay', { orderId: o2, method: 3, amount: 5000, clearTable: true, requestId: rid() }), '收现金50')
  // 把第一笔 6800 放到 2026-12-21（上周一），第二笔 5000 放到 2026-12-22（上周二）
  sql(`update bar_payment set biz_date = '2026-12-21' where tenant_id = ${tId} and amount = 6800`)
  sql(`update bar_payment set biz_date = '2026-12-22' where tenant_id = ${tId} and amount = 5000`)
  setShiftBizDate(A, await currentShiftId(A), '2026-12-28')

  const monWk = ok(await get(A, '/bar/work/pulse', { range: 'week' }), '周一查本周')
  assert.deepEqual([monWk.from, monWk.to], [[2026, 12, 28], [2026, 12, 28]])
  assert.equal(monWk.rev, 0)
  assert.deepEqual(
    monWk.points.map((p) => [p.label, p.future]),
    [['今日', false], ['周二', true], ['周三', true], ['周四', true], ['周五', true], ['周六', true], ['周日', true]],
  )
  assert.deepEqual(monWk.baselines[0].points, [6800, 5000, 0, 0, 0, 0, 0], '上周同期基线 7 天完整且精准落位周一 6800 / 周二 5000')
  assert.equal(monWk.points.reduce((s, p) => s + p.rev, 0), monWk.rev, '周一查本周时未来点为 0，加总仍等于本周实收')
  // 公平对比口径校验：周一（仅索引 0 非未来）只加总上周一 6800，绝不把上周二 5000 算进对比值
  const monLastReal = monWk.points.reduce((acc, p, i) => (p.future ? acc : i), 0)
  const monBaseFair = monWk.baselines[0].points.slice(0, monLastReal + 1).reduce((s, v) => s + v, 0)
  assert.equal(monBaseFair, 6800)
  // 平年 2 月（28 天）应固定为 4 周：第1周~第4周，全部非未来，且基线长度对齐为 4
  const febMo = ok(await get(A, '/bar/work/pulse', { range: 'month', date: '2026-02-10' }), '平年2月')
  assert.deepEqual(
    febMo.points.map((p) => [p.label, p.future]),
    [['第1周', false], ['第2周', false], ['第3周', false], ['第4周', false]],
  )
  assert.equal(febMo.baselines[0].points.length, 4, '平年 2 月基线长度对齐为 4')
  // 闰年 2 月（29 天）应固定为 5 周：第1周~第5周，全部非未来，且基线长度对齐为 5
  const leapFebMo = ok(await get(A, '/bar/work/pulse', { range: 'month', date: '2024-02-10' }), '闰年2月')
  assert.deepEqual(
    leapFebMo.points.map((p) => [p.label, p.future]),
    [['第1周', false], ['第2周', false], ['第3周', false], ['第4周', false], ['第5周', false]],
  )
  assert.equal(leapFebMo.baselines[0].points.length, 5, '闰年 2 月基线长度对齐为 5')
})
