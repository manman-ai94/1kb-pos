// 整改 D2：出品数量统计。重点：
// 能翻以前的日子、班次、周、月（不能翻到以后、往前最多 5 年）；赠送记在动手送的人头上，按优惠送的单独数出"含优惠"，
// 送了又退冲回原来送的人；出品后退照算、单列（每款酒、每个人都有，套餐按每份几杯折成杯）；客人自助那一行；别家店的班看不到。
// 出品后退要 D1（退单那一刻看这一轮出没出品）：联调时已接上（2026-12-01），原来"没接上就跳过"的判断已去掉。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, addGroupon, bizToday, addDays, currentShiftId, setBatchTime, setOrderedByNull, sql } from './lib.mjs'

let ctx, A, B, zhou, jie, lead
const p = {}
const t = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, `${what}：应该失败，实际成功了`)
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const OUTPUT_RANGE_INVALID = 1100013000
const OUTPUT_DATE_INVALID = 1100013040
const MEITUAN = 1
const SET = 1
const SELF_ORDER = 0
const board = async (query = {}) => ok(await get(lead, '/bar/output/board', query), '取出品统计')
// [名字, 出了几份, 其中送的, 出品后退的]
const rows = (list) => list.map((r) => [r.name, r.quantity, r.giftQuantity, r.voidMadeQuantity])
const open = async (who, tableId) => ok(await post(who, '/bar/order/open', { tableId, guests: 2 }), '开台')
const place = async (who, orderId, items) => ok(await post(who, '/bar/order/place', { orderId, items }), '点单')
const detail = async (id) => ok(await get(A, '/bar/order/get', { id }), '取订单')
// 一张单上最后一轮下单
const lastBatch = async (id) => (await detail(id)).batches.at(-1)
// 交掉进行中的这一班（下一次开台、点单会自动开下一班）。回交掉的那一班的编号
const closeShift = async () => {
  const id = await currentShiftId(zhou)
  if (id) ok(await post(zhou, '/bar/shift/close', { shiftId: id, cashCounted: 0 }), '交班')
  return id
}

before(async () => {
  ctx = await createShops(['A', 'B'], '整改D出品')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 8, seats: 4 }), '建桌台')
  ids.forEach((id, i) => (t['a' + (i + 1)] = id))
  const sign = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  const snack = ok(await post(A, '/bar/category/create', { name: '小食' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: sign, name: '金汤力', price: 6800 }), '建商品')
  p.mojito = ok(await post(A, '/bar/product/create', { categoryId: sign, name: '莫吉托', price: 6200 }), '建商品')
  p.nuts = ok(await post(A, '/bar/product/create', { categoryId: snack, name: '坚果', price: 3000 }), '建商品')
  // 小周能退单、赠送、交班；阿杰什么权限都没有；店长只能看营业数
  zhou = await addStaff(A, '小周', { canVoid: true, canGift: true, discountFloor: 10, canRefund: true, canShift: true })
  jie = await addStaff(A, '阿杰', {})
  lead = await addStaff(A, '店长', { canSeeSales: true })
  await setModules(ctx.root, A, ['output', 'promo'])
  t.owner = ok(await get(A, '/bar/shop/me'), '店主是谁')
})
after(async () => { await ctx.cleanup() })

test('① 能翻以前：按天看昨天有、今天没有；按周、按月（上个月）；交班后按班看上一班，前后班的编号对', async () => {
  const today = bizToday()
  const yesterday = addDays(today, -1)
  const firstOfMonth = today.slice(0, 8) + '01'
  const lastMonthDay = addDays(firstOfMonth, -20)
  const lastMonth = lastMonthDay.slice(0, 7)
  // 阿杰点两杯金汤力（这一轮挪到昨天），再点一杯莫吉托（这一轮挪到上个月）
  const id = await open(jie, t.a1)
  await place(jie, id, [{ productId: p.gt, quantity: 2 }])
  const b1 = await lastBatch(id)
  await place(jie, id, [{ productId: p.mojito, quantity: 1 }])
  const b2 = await lastBatch(id)
  t.shift1 = await currentShiftId(zhou)
  setBatchTime(A, b1.id, `${yesterday} 20:00`, yesterday)
  setBatchTime(A, b2.id, `${lastMonthDay} 20:00`, lastMonthDay)

  let b = await board({ range: 'day' })
  assert.deepEqual([b.range, b.fromDate, b.toDate, b.quantity], ['day', today, today, 0], '今天：一份都没有')
  b = await board({ range: 'today' })
  assert.deepEqual([b.range, b.quantity], ['day', 0], '老的 today 当 day')
  b = await board({ range: 'day', date: yesterday })
  assert.deepEqual([b.fromDate, b.toDate, b.quantity, rows(b.products)], [yesterday, yesterday, 2, [['金汤力', 2, 0, 0]]], '昨天：两杯金汤力')
  // 按周：昨天所在那一周（周一到周日，这一周只算到今天）
  b = await board({ range: 'week', date: yesterday })
  const [y, m, d] = yesterday.split('-').map(Number)
  const monday = addDays(yesterday, -((new Date(y, m - 1, d).getDay() + 6) % 7))
  const sunday = addDays(monday, 6)
  assert.deepEqual([b.fromDate, b.toDate, b.quantity], [monday, sunday < today ? sunday : today, 2])
  // 按月：上个月有那一杯莫吉托（昨天在上个月的话，两杯金汤力也在）
  const yesterdayInLastMonth = yesterday.slice(0, 7) === lastMonth
  b = await board({ range: 'month', month: lastMonth })
  assert.deepEqual([b.fromDate.slice(0, 7), b.quantity], [lastMonth, 1 + (yesterdayInLastMonth ? 2 : 0)])
  b = await board({ range: 'month' })
  assert.deepEqual([b.fromDate, b.toDate, b.quantity], [firstOfMonth, today, yesterdayInLastMonth ? 0 : 2], '本月：1 号到今天')

  // 按班：交了班，现在没有进行中的班：空的，前一班就是刚交的那一班
  await closeShift()
  b = await board({ range: 'shift' })
  assert.deepEqual([b.shiftId ?? null, b.from ?? null, b.quantity, b.prevShiftId, b.nextShiftId ?? null], [null, null, 0, t.shift1, null])
  // 翻到上一班：那一班下单的都在（按下单的班次数，不管营业日挪到了哪天）
  b = await board({ range: 'shift', shiftId: t.shift1 })
  assert.deepEqual([b.shiftId, b.quantity, b.prevShiftId ?? null, b.nextShiftId ?? null], [t.shift1, 3, null, null])
  assert.match(b.shiftText, /^\d{1,2}月\d{1,2}日 \d{2}:\d{2}–/, '写着这一班的日子和起止')
  assert.ok(b.from > 0, '从这一班开班算起')
  // 再开一班：前后班的编号接得上
  const id2 = await open(jie, t.a2)
  await place(jie, id2, [{ productId: p.nuts, quantity: 1 }])
  t.shift2 = await currentShiftId(zhou)
  b = await board({ range: 'shift' })
  assert.deepEqual([b.shiftId, b.quantity, b.prevShiftId, b.nextShiftId ?? null], [t.shift2, 1, t.shift1, null], '本班')
  assert.match(b.shiftText, /开班$/, '还开着的写几点开班')
  b = await board({ range: 'shift', shiftId: t.shift1 })
  assert.equal(b.nextShiftId, t.shift2, '上一班的后一班就是本班')
})

test('② 赠送记在动手送的人头上；按优惠送的单独数出"含优惠"；送了又退的冲回原来送的人', async () => {
  await closeShift()
  // 阿杰点两杯金汤力（自动开一班）；小周手动送一杯；店主用"生日赠饮"再送一杯
  const id = await open(jie, t.a3)
  await place(jie, id, [{ productId: p.gt, quantity: 2 }])
  const item = (await detail(id)).batches.flatMap((x) => x.items)[0]
  ok(await post(zhou, '/bar/order/gift-item', { itemId: item.id, quantity: 1, reason: '熟客' }), '小周送一杯')
  const promo = ok(await post(A, '/bar/promo/create', { name: '生日赠饮', type: 3, giftProductId: p.gt }), '建送酒的优惠')
  ok(await post(A, '/bar/promo/apply', { orderId: id, promoId: promo }), '店主用生日赠饮')
  const ownerName = t.owner.nickname
  let b = await board({ range: 'shift' })
  assert.deepEqual([b.quantity, b.giftQuantity, b.promoGiftQuantity], [2, 2, 1], '两杯都是送的，其中一杯按优惠送的')
  assert.deepEqual(rows(b.products), [['金汤力', 2, 2, 0]])
  assert.deepEqual(rows(b.staff), [['阿杰', 2, 0, 0], [ownerName, 0, 1, 0], ['小周', 0, 1, 0]],
    '份数记在点的人头上，"赠"记在动手送的人头上（按优惠送的就是点"用"的店主）')
  // 退掉一杯（两杯都是送的，退的是最近送的那杯：店主按优惠送的那杯）：送了又退只算一次，冲回店主
  ok(await post(zhou, '/bar/order/void-item', { itemId: item.id, quantity: 1, reason: '客人不要了', notMade: true }), '退一杯（还没做，点成"未出品"）')
  b = await board({ range: 'shift' })
  assert.deepEqual([b.quantity, b.giftQuantity, b.promoGiftQuantity], [1, 1, 0])
  assert.deepEqual(rows(b.staff), [['阿杰', 1, 0, 0], ['小周', 0, 1, 0]], '店主那一行冲平了，不列')
})

test('③ 出品后退：出品照算、单列，每款酒、每个人都有（记在动手退的人头上）；套餐按每份几杯折成杯；点成"未出品"的不算', async () => {
  await closeShift()
  // 阿杰点两杯金汤力（下单就算出品），小周退一杯：出品照算两杯，其中出品后退一杯
  const id = await open(jie, t.a4)
  await place(jie, id, [{ productId: p.gt, quantity: 2 }])
  const b1 = await lastBatch(id)
  ok(await post(zhou, '/bar/order/void-item', { itemId: b1.items[0].id, quantity: 1, reason: '洒了' }), '出品后退一杯')
  // 阿杰再点一杯莫吉托，还没做就退了（退单面板点成"未出品"）：不算出品，也不算出品后退
  await place(jie, id, [{ productId: p.mojito, quantity: 1 }])
  const b2 = await lastBatch(id)
  ok(await post(zhou, '/bar/order/void-item', { itemId: b2.items[0].id, quantity: 1, reason: '点错了', notMade: true }), '还没做就退')
  let b = await board({ range: 'shift' })
  assert.deepEqual([b.quantity, b.voidMadeQuantity], [2, 1])
  assert.deepEqual(rows(b.products), [['金汤力', 2, 0, 1]])
  assert.deepEqual(rows(b.staff), [['阿杰', 2, 0, 0], ['小周', 0, 0, 1]], '出品后退挂在动手退的小周那一行')
  // 套餐：一份双人特调（金汤力、坚果各一杯），整份退（默认算做了）：下面每杯都记出品后退，小周那一行折成 2 杯
  const setId = await addGroupon(A, { platform: MEITUAN, type: SET, name: '双人特调', price: 9900, contents: [{ qty: 1, productIds: [p.gt] }, { qty: 1, productIds: [p.nuts] }] })
  await place(jie, id, [{ grouponId: setId, quantity: 1 }])
  const b3 = await lastBatch(id)
  const setRow = b3.items.find((x) => x.kind === 1)
  ok(await post(zhou, '/bar/order/void-item', { itemId: setRow.id, quantity: 1, reason: '客人走了' }), '出品后退一份套餐')
  b = await board({ range: 'shift' })
  assert.deepEqual([b.quantity, b.voidMadeQuantity], [4, 3], '套餐里两杯照算出品，都是出品后退')
  assert.deepEqual(rows(b.products), [['金汤力', 3, 0, 2], ['坚果', 1, 0, 1]], '套餐那一行不算份数，杯照单点的数')
  assert.deepEqual(rows(b.staff), [['阿杰', 4, 0, 0], ['小周', 0, 0, 3]])
})

test('④ 客人自助：点单人是空的那一行叫"客人自助"', async () => {
  await closeShift()
  const id = await open(jie, t.a5)
  await place(jie, id, [{ productId: p.mojito, quantity: 3 }])
  const item = (await detail(id)).batches.flatMap((x) => x.items)[0]
  setOrderedByNull(A, item.id)
  const b = await board({ range: 'shift' })
  assert.deepEqual(b.staff.map((x) => [x.id, x.name, x.quantity, x.selfOrder]), [[SELF_ORDER, '客人自助', 3, true]])
})

test('⑤ 翻到以后、5 年以前、写错的报"日期不对"；没有这种范围报"时间范围不对"；别家店拿 A 店的班号看不到 A 店的数', async () => {
  const today = bizToday()
  const [y, m] = today.split('-').map(Number)
  const nextMonth = m === 12 ? `${y + 1}-01` : `${y}-${String(m + 1).padStart(2, '0')}`
  failWith(await get(lead, '/bar/output/board', { range: 'day', date: addDays(today, 1) }), OUTPUT_DATE_INVALID, '明天')
  failWith(await get(lead, '/bar/output/board', { range: 'week', date: addDays(today, 1) }), OUTPUT_DATE_INVALID, '明天所在那一周')
  failWith(await get(lead, '/bar/output/board', { range: 'day', date: addDays(today, -366 * 6) }), OUTPUT_DATE_INVALID, '6 年前')
  failWith(await get(lead, '/bar/output/board', { range: 'day', date: '2026-13-01' }), OUTPUT_DATE_INVALID, '写错的日期')
  failWith(await get(lead, '/bar/output/board', { range: 'month', month: nextMonth }), OUTPUT_DATE_INVALID, '下个月')
  failWith(await get(lead, '/bar/output/board', { range: 'month', month: `${y - 6}-01` }), OUTPUT_DATE_INVALID, '6 年前的月份')
  failWith(await get(lead, '/bar/output/board', { range: 'year' }), OUTPUT_RANGE_INVALID, '没有按年')
  ok(await get(lead, '/bar/output/board', { range: 'day', date: addDays(today, -365 * 4) }), '4 年前的能翻')
  // B 店拿 A 店的班号：要么报错，要么看到的不是 A 店那一班
  await setModules(ctx.root, B, ['output'])
  const r = await get(B, '/bar/output/board', { range: 'shift', shiftId: t.shift1 })
  if (r.code === 0) {
    assert.notEqual(r.data.shiftId, t.shift1, 'B 店看到的不是 A 店那一班')
    assert.equal(r.data.quantity, 0)
  } else {
    fail(r, 'B 店拿 A 店的班号')
  }
  const own = ok(await get(B, '/bar/output/board', { range: 'month' }), 'B 店本月')
  assert.deepEqual([own.quantity, own.staff.length], [0, 0], 'B 店看不到 A 店出了多少')
})
