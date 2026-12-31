// 6.2 老板看板翻到过去（2026-12-10 用户要的）：昨日、上周、上月、自定义按天按周按月。
// /bar/work/pulse 多了 date（那一段里的任意一天）、back（再往前翻几段）；/bar/work/audit、/bar/order/range-log 能按一段营业日取。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, bizToday, addDays, rid, sql } from './lib.mjs'

let ctx, A, today, Y
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const ymd = (a) => (Array.isArray(a) ? `${a[0]}-${String(a[1]).padStart(2, '0')}-${String(a[2]).padStart(2, '0')}` : String(a))
const monday = (d) => { const x = new Date(d + 'T00:00:00Z'); const w = (x.getUTCDay() + 6) % 7; return addDays(d, -w) }
const DATE_INVALID = 1100013040

before(async () => {
  ctx = await createShops(['A'], '看板翻日期测试')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['ledger', 'perf', 'output'])
  today = bizToday(); Y = addDays(today, -1)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const [tableId] = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'K', start: 1, count: 1, seats: 2 }), '建桌台')
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  const gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  const orderId = ok(await post(A, '/bar/order/open', { tableId, guests: 2, staffId: A.userId }), '开台（顺带开班）')
  ok(await post(A, '/bar/order/place', { orderId, items: [{ productId: gt, quantity: 1 }], requestId: rid() }), '点单')
  ok(await post(A, '/bar/pay/pay', { orderId, method: 3, amount: 6800, requestId: rid() }), '收现金（结清）')
  // 把这一单的钱和结清记录挪到昨天那个营业日（班还是今天的，所以"今天"不变）
  const t = Number(A.tenantId)
  sql(`update bar_payment set biz_date = '${Y}' where tenant_id = ${t}; update bar_order_settle set biz_date = '${Y}' where tenant_id = ${t};`)
})
after(async () => { await ctx.cleanup() })

test('昨日：back=1 和直接给日期是同一段；今天是 0；走势标的都是钟点，没有"现在"；带出这一天每个人的业绩', async () => {
  const now = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '今日')
  assert.deepEqual([ymd(now.from), now.rev, now.orders], [today, 0, 0])
  const y1 = ok(await get(A, '/bar/work/pulse', { range: 'today', back: 1 }), '昨日')
  const y2 = ok(await get(A, '/bar/work/pulse', { range: 'day', date: Y }), '按天选昨天')
  for (const p of [y1, y2]) {
    assert.deepEqual([ymd(p.from), ymd(p.to), p.rev, p.orders], [Y, Y, 6800, 1])
    assert.ok(p.points.length >= 1 && p.points.every((x) => /^\d\d:00$/.test(x.label)), '点的名字：' + p.points.map((x) => x.label).join(' '))
    assert.equal(p.points[p.points.length - 1].rev, 6800, '最后一个点是这一天的累计')
    assert.equal(p.methods['3'], 6800)
    assert.deepEqual(p.staff.map((s) => s.amount), [6800], '业绩记在点单的人头上')
    assert.equal(p.nights ?? null, null, '战报用的数只有今天才带')
    assert.ok(Number.isInteger(p.expense), '开通了记账，带支出')
  }
})

test('上周、上月、按周按月选：周是周一到周日，月是自然月，没过完的只算到今天', async () => {
  const lw = ok(await get(A, '/bar/work/pulse', { range: 'week', back: 1 }), '上周')
  const lwMon = addDays(monday(today), -7)
  assert.deepEqual([ymd(lw.from), ymd(lw.to)], [lwMon, addDays(lwMon, 6)])
  assert.deepEqual(lw.points.map((p) => p.label), ['周一', '周二', '周三', '周四', '周五', '周六', '周日'])
  assert.ok(lw.points.every((p) => p.future === false), '上周全部日期都不是 future')
  assert.equal(lw.rev, Y >= lwMon && Y <= addDays(lwMon, 6) ? 6800 : 0)
  // 按周选：给昨天，看的是昨天所在的那一周；这一周要是今天也在里面，只算到今天
  const wk = ok(await get(A, '/bar/work/pulse', { range: 'week', date: Y }), '昨天所在的周')
  const wkMon = monday(Y), wkSun = addDays(wkMon, 6)
  assert.deepEqual([ymd(wk.from), ymd(wk.to), wk.rev], [wkMon, wkSun > today ? today : wkSun, 6800])
  assert.equal(wk.points.length, 7, '任意一周都返回 7 天完整刻度')
  const lm = ok(await get(A, '/bar/work/pulse', { range: 'month', back: 1 }), '上月')
  const firstThis = today.slice(0, 8) + '01', lastPrev = addDays(firstThis, -1), firstPrev = lastPrev.slice(0, 8) + '01'
  assert.deepEqual([ymd(lm.from), ymd(lm.to)], [firstPrev, lastPrev])
  assert.ok(lm.points.length >= 4 && lm.points.every((p, i) => p.label === '第' + (i + 1) + '周' && p.future === false), '上月按周画（中文 第N周）：' + lm.points.map((p) => p.label).join(' '))
  assert.equal(lm.rev, Y <= lastPrev ? 6800 : 0)
  const mo = ok(await get(A, '/bar/work/pulse', { range: 'month', date: Y }), '昨天所在的月')
  assert.deepEqual([ymd(mo.from), mo.rev], [Y.slice(0, 8) + '01', 6800])
  assert.equal(lm.points.reduce((s, p) => s + p.rev, 0), lm.rev, '每一周加起来等于这个月')
})

test('不能翻到以后；日期写错、往回翻的数是负的都报"日期不对"', async () => {
  assert.equal((await get(A, '/bar/work/pulse', { range: 'day', date: addDays(today, 1) })).code, DATE_INVALID)
  assert.equal((await get(A, '/bar/work/pulse', { range: 'day', date: '12-09' })).code, DATE_INVALID)
  assert.equal((await get(A, '/bar/work/pulse', { range: 'week', back: -1 })).code, DATE_INVALID)
})

test('风控日志按一段营业日取：要能看营业数，最多 62 天', async () => {
  const log = ok(await get(A, '/bar/order/range-log', { from: Y, to: today }), '退赠退款')
  assert.ok(Array.isArray(log.adjusts) && Array.isArray(log.refunds))
  assert.ok(Array.isArray(ok(await get(A, '/bar/work/audit', { from: Y, to: today }), '另外几样')))
  assert.ok(Array.isArray(ok(await get(A, '/bar/work/audit'), '不带日期照旧是今天')))
  assert.equal((await get(A, '/bar/order/range-log', { from: addDays(today, -70), to: today })).code, DATE_INVALID)
  assert.equal((await get(A, '/bar/work/audit', { from: today, to: Y })).code, DATE_INVALID, '头比尾晚')
  // 有交班权限、看不了营业数的人：今天的照旧能看，翻到过去不行
  const s = await addStaff(A, '只能交班', { canShift: true })
  assert.equal((await get(s, '/bar/work/audit')).code, 0)
  assert.notEqual((await get(s, '/bar/work/audit', { from: Y, to: today })).code, 0)
  assert.notEqual((await get(s, '/bar/order/range-log', { from: Y, to: today })).code, 0)
})

test('0.6.0 看板多带的数：yesterday 这一档、对比基线跟点一个对一个、近几期、赠送和优惠、每人单数', async () => {
  const y = ok(await get(A, '/bar/work/pulse', { range: 'yesterday' }), 'yesterday')
  assert.deepEqual([ymd(y.from), y.rev], [Y, 6800], 'yesterday 就是今天往前翻一天')
  assert.equal(y.baselines.length, 1, '过去的一天只有一条基线（上周同一个星期几）')
  assert.equal(y.baselines[0].key, 'default')
  assert.match(y.baselines[0].shortName, /^上周[一二三四五六日]$/)
  assert.equal(y.baselines[0].points.length, y.points.length, '基线跟点一个对一个')
  assert.deepEqual([y.recent.length, y.recent[6]], [7, 6800], '近 7 天，最后一个是这一天')
  assert.deepEqual([y.giftAmount, y.giftCount, y.discountAmount], [0, 0, 0])
  assert.deepEqual(y.staff.map((s) => [s.amount, s.orderCount]), [[6800, 1]])
  const t = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '今日')
  // 今天有开着的班：两条基线（昨日此时、上周同一个星期几此时），昨日那一条最后一个点是昨天到这一刻为止收的
  assert.deepEqual(t.baselines.map((b) => b.key), ['yesterday', 'lastWeekDay'])
  assert.ok(t.baselines.every((b) => b.points.length === t.points.length))
  assert.equal(t.recent[5], 6800, '近 7 天里倒数第二个是昨天')
  const w = ok(await get(A, '/bar/work/pulse', { range: 'week' }), '本周')
  assert.deepEqual([w.baselines[0].shortName, w.baselines[0].points.length, w.recent.length], ['上周同期', w.points.length, 5])
  const m = ok(await get(A, '/bar/work/pulse', { range: 'month' }), '本月')
  assert.deepEqual([m.baselines[0].shortName, m.baselines[0].points.length, m.recent.length], ['上月同期', m.points.length, 4])
})

test('0.9.4 今天的走势固定是营业日 7 刻度 06:00–次日06:00（原 0.6.2"最少 5 个整点、末尾叫现在"改了）；字体文件不用登录就能取、带跨域头', async () => {
  const p = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '今天')
  // 0.9.5 #11：营业日 25 个整点 06:00、07:00 …… 次日 06:00（0.9.4 是 7 个刻度）
  assert.deepEqual(p.points.map((x) => x.label), Array.from({ length: 25 }, (_, k) => String((6 + k) % 24).padStart(2, '0') + ':00'))
  assert.equal(p.points[0].future, false, '06:00 开日那一刻一定已经过了')
  assert.equal(p.points[p.points.length - 1].future, true, '次日 06:00 一定还没到')
  const kNow = p.points.reduce((acc, x, i) => (x.future ? acc : i), 0)
  assert.equal(p.points[kNow].rev, p.rev, '最后一个已过的刻度等于大数字')
  ;(p.baselines || []).forEach((b) => assert.equal(b.points.length, p.points.length, '基线跟点一个对一个'))
  const base = (process.env.BARPOS_API || 'http://127.0.0.1:48080/admin-api')
  const r = await fetch(base + '/bar/font/Outfit-Medium.woff2')
  assert.equal(r.status, 200)
  assert.match(r.headers.get('content-type') || '', /^font\/woff2/)
  assert.equal(r.headers.get('access-control-allow-origin'), '*')
  assert.equal((await fetch(base + '/bar/font/application.yaml')).status, 404, '名单以外的名字不发')
  // 带来源的请求（小程序页面发的就带）：跨域头有且只有一个。两个的话内核按不允许处理，字体加载不上
  const r2 = await fetch(base + '/bar/font/Outfit-Regular.woff2', { headers: { Origin: 'https://servicewechat.com' } })
  assert.equal(r2.status, 200)
  assert.equal(r2.headers.get('access-control-allow-origin'), 'https://servicewechat.com', '只有一个头时取到的就是它；两个会拼成逗号隔开的一串')
  // 过去没营业的一天：0.9.4 起也是营业日 7 刻度，都是 0、都不是 future（原来是 20:00–00:00 五个整点）
  const old = ok(await get(A, '/bar/work/pulse', { range: 'today', date: addDays(today, -40) }), '40 天前')
  assert.deepEqual(old.points.map((x) => [x.label, x.rev, x.future]), Array.from({ length: 25 }, (_, k) => String((6 + k) % 24).padStart(2, '0') + ':00').map((l) => [l, 0, false]))
})
