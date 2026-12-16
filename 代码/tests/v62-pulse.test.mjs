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
  assert.deepEqual(week.points.map((p) => p.label), ['周一', '今日'])
  assert.ok(Number.isInteger(week.expense) && week.expense >= today.expense, `本周的支出 ${week.expense} 不比今晚的 ${today.expense} 少`)
  // 本月：只画每一周，末尾不再接一个"本月"的合计点（Gemini 拍板：那个点让线的末端直冲上去）
  assert.deepEqual(month.points.map((p) => p.label), ['W1'])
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
