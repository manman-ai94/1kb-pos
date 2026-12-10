// 整改 B 的测试：赠送每班上限（WP-B3）。
// 规矩：岗位上设"每班赠送"（按原价，不设是不限）。每人每班各算各的：手动送出去、还没被退掉的不能超过它；
// 送了又退额度回来（按净数），送在上一班、退在这一班不加回本班；预设优惠送的、店主送的不算；交班后新的一班从 0 算。
// 数记在员工自己那一行上、锁住读，几张单同时送也不会一起超。退到送出去的那几份时，退单记录拆成几条，
// 操作编号只写在第一条上，重试只做一次。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, addPosition, setModules, quota, rid, sql, currentShiftId, setShiftBizDate, bizToday, addDays } from './lib.mjs'

let ctx, A, B
const s = {}
const pos = {}
const p = {}
const t = {}
const tables = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const GIFT_CAP_EXCEEDED = 1100007020, REQUEST_ID_REUSED = 1100017001, ADJUST_ITEM_NOT_EXISTS = 1100006000

// 在一张空桌上开台、点一样酒，返回 { id, itemId }。桌台按顺序从这家店的桌台里拿
async function orderOn(who, productId, quantity, shop = A) {
  const tableId = tables[shop.tenantId].shift()
  const id = ok(await post(who, '/bar/order/open', { tableId, guests: 2 }), '开台')
  const batchId = ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId, quantity }] }), '点单')
  const d = ok(await get(who, '/bar/order/get', { id }), '取订单')
  return { id, itemId: d.batches.find((b) => b.id === batchId).items[0].id }
}
const gift = (who, itemId, quantity = 1, requestId) => post(who, '/bar/order/gift-item', { itemId, quantity, reason: '熟客', requestId })
const voidItem = (who, itemId, quantity, requestId) => post(who, '/bar/order/void-item', { itemId, quantity, reason: '客人不要了', requestId })
const detail = async (shop, orderId) => ok(await get(shop, '/bar/order/get', { id: orderId }), '取订单')
const itemOf = async (o, shop = A) => (await detail(shop, o.id)).batches.flatMap((b) => b.items).find((i) => i.id === o.itemId)
// 额度里的三个数：上限、这一班送了多少、还能送多少
const q3 = async (who) => { const q = await quota(who); return [q.cap, q.used, q.left] }
const used = async (who) => (await quota(who)).used
// 岗位接口是整条覆盖、所有字段必填：没写的开关都是关的、不能优惠；giftCap 给了数就是限额
const fullPosition = (name, perms = {}) => ({
  name, canVoid: false, canGift: false, discountFloor: 100, canRefund: false, canShift: false,
  canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  giftLimited: perms.giftCap != null, giftCap: null, ...perms
})
// 这张单上的退单赠送记录，按编号排。拆记录的几栏（退的是不是送的、退的哪一条、串到哪一条）接口上不回，直接查库
function logsOf(shop, orderId) {
  return sql(`select id, type, quantity, amount, from_gift + 0, ifnull(ref_id, 0), ifnull(split_of, 0), ifnull(request_id, '-'), operated_by
    from bar_order_adjust where tenant_id = ${Number(shop.tenantId)} and order_id = ${Number(orderId)} and deleted = 0 order by id`)
    .map((line) => {
      const [id, type, quantity, amount, fromGift, refId, splitOf, requestId, by] = line.split('\t')
      return { id: Number(id), type: Number(type), quantity: Number(quantity), amount: Number(amount), fromGift: Number(fromGift),
        refId: Number(refId), splitOf: Number(splitOf), requestId: requestId === '-' ? null : requestId, by: Number(by) }
    })
}

before(async () => {
  ctx = await createShops(['A', 'B'], '赠送额度测试')
  ;({ A, B } = ctx.shops)
  for (const [shop, count] of [[A, 30], [B, 3]]) {
    const areaId = ok(await post(shop, '/bar/area/create', { name: '大厅' }), '建区域')
    tables[shop.tenantId] = ok(await post(shop, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count, seats: 4 }), '建桌台')
  }
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  p.old = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '古典', price: 7800 }), '建商品')
  p.snack = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '薯条', price: 1000 }), '建商品')
  const bcat = ok(await post(B, '/bar/category/create', { name: '招牌' }), 'B 店建分类')
  p.bgt = ok(await post(B, '/bar/product/create', { categoryId: bcat, name: '金汤力', price: 6800 }), 'B 店建商品')
  // 调酒师每班 100 元；不限额的；每班 200 元的；店长每班 500 元；外场不限额
  pos.bar = await addPosition(A, '调酒师', { canVoid: true, canGift: true, giftCap: 10000 })
  pos.free = await addPosition(A, '不限额', { canVoid: true, canGift: true })
  pos.two = await addPosition(A, '限两百', { canGift: true, giftCap: 20000 })
  pos.lead = await addPosition(A, '店长', { canVoid: true, canGift: true, giftCap: 50000 })
  pos.out = await addPosition(A, '外场', { canGift: true })
  s.zhou = await addStaff(A, '小周', {}, pos.bar)
  s.wu = await addStaff(A, '小吴', {}, pos.bar)
  s.li = await addStaff(A, '小李', {}, pos.free)
  s.wang = await addStaff(A, '小王', {}, pos.two)
  s.lead = await addStaff(A, '老王', {}, pos.lead)
  s.he = await addStaff(A, '小何', {}, pos.out)
  pos.b = await addPosition(B, '调酒师', { canGift: true, giftCap: 10000 })
  s.b = await addStaff(B, '小周', {}, pos.b)
})
after(async () => { await ctx.cleanup() })

test('① 调酒师每班限 100 元：送一杯 68 行，额度是"上限 100、送了 68、还能送 32"；再送一杯 68 就超了，账一点没动', async () => {
  const o = await orderOn(s.zhou, p.gt, 2)
  ok(await gift(s.zhou, o.itemId), '送一杯 68')
  const q = await quota(s.zhou)
  assert.deepEqual([q.cap, q.used, q.left, q.bizDate, q.overdue], [10000, 6800, 3200, bizToday(), false])
  const r = await gift(s.zhou, o.itemId)
  failWith(r, GIFT_CAP_EXCEEDED, '再送一杯 68')
  assert.match(r.msg, /可赠 32 元/, '告诉他还能送多少')
  const it = await itemOf(o)
  assert.deepEqual([it.giftQuantity, it.amount, (await detail(A, o.id)).amount], [1, 6800, 6800], '账没动')
  assert.equal(logsOf(A, o.id).length, 1, '没有多出记录')
  assert.deepEqual(await q3(s.zhou), [10000, 6800, 3200], '额度也没动')
  // 赠送计数只改员工那一行上的两栏，他的岗位还在（拿新对象 updateById 会把岗位清空）
  assert.deepEqual(sql(`select position_id from bar_staff where tenant_id = ${Number(A.tenantId)} and user_id = ${Number(s.zhou.userId)}`), [String(pos.bar)])
})

test('② 同岗位的另一个人从 0 算起，各算各的', async () => {
  assert.deepEqual(await q3(s.wu), [10000, 0, 10000])
  t.wuGift = await orderOn(s.wu, p.gt, 1)
  ok(await gift(s.wu, t.wuGift.itemId), '小吴送一杯')
  assert.deepEqual(await q3(s.wu), [10000, 6800, 3200])
  assert.deepEqual(await q3(s.zhou), [10000, 6800, 3200], '小周的不受影响')
})

test('③ 预设优惠"生日赠饮"照样能送，不算进额度；店主随便送，不受限也不记', async () => {
  await setModules(ctx.root, A, ['promo'])
  const promo = ok(await post(A, '/bar/promo/create', { name: '生日赠饮', type: 3, giftProductId: p.gt }), '建送酒的优惠')
  const o = await orderOn(s.zhou, p.gt, 1)
  ok(await post(s.zhou, '/bar/promo/apply', { orderId: o.id, promoId: promo }), '小周用生日赠饮（额度只剩 32 也能送 68 的）')
  assert.equal((await itemOf(o)).giftQuantity, 1, '送出去了')
  assert.deepEqual(await q3(s.zhou), [10000, 6800, 3200], '预设优惠送的不算')
  const big = await orderOn(A, p.gt, 5)
  ok(await gift(A, big.itemId, 5), '店主一次送五杯')
  const q = await quota(A)
  assert.deepEqual([q.cap, q.used, q.left, q.bizDate], [null, 0, null, bizToday()], '店主不受限，也不记')
})

test('④ 交班后，新的一班从 0 算起', async () => {
  t.shift1 = await currentShiftId(A)
  ok(await post(A, '/bar/shift/close', { shiftId: t.shift1, cashCounted: 0 }), '店主交班')
  let q = await quota(s.zhou)
  assert.deepEqual([q.cap, q.used, q.left, q.bizDate, q.overdue], [10000, 0, 10000, null, false], '没有进行中的班：这一班还没送过')
  const o = await orderOn(s.zhou, p.gt, 1)
  assert.notEqual(await currentShiftId(A), t.shift1, '开台时自动开了新的一班')
  ok(await gift(s.zhou, o.itemId), '新的一班送一杯 68')
  q = await quota(s.zhou)
  assert.deepEqual([q.cap, q.used, q.left, q.bizDate], [10000, 6800, 3200, bizToday()])
})

test('⑤ 不限额就是不限：连送三杯都行，送了多少照记；店主这时给他设成每班 100 元，下一杯就送不了（这一班已经送的照算）', async () => {
  const o = await orderOn(s.li, p.gt, 4)
  for (let i = 1; i <= 3; i++) ok(await gift(s.li, o.itemId), `不限额，送第 ${i} 杯`)
  assert.deepEqual(await q3(s.li), [null, 20400, null])
  ok(await post(A, '/bar/staff/position-update', { id: pos.free, ...fullPosition('不限额', { canVoid: true, canGift: true, giftCap: 10000 }) }), '店主改成每班 100 元')
  assert.deepEqual(await q3(s.li), [10000, 20400, 0])
  const r = await gift(s.li, o.itemId)
  failWith(r, GIFT_CAP_EXCEEDED, '这一班已经送了 204')
  assert.match(r.msg, /可赠 0 元/)
  assert.equal((await itemOf(o)).giftQuantity, 3)
})

test('⑥ 送了又退，额度回来：点 2 杯古典、送 1 杯、两杯都退；退单记录拆成两条，加起来不变；同一个操作编号再发只做一次，换了份数报错', async () => {
  const before = await used(s.lead)
  const o = await orderOn(s.lead, p.old, 2)
  ok(await gift(s.lead, o.itemId), '店长送一杯古典')
  assert.equal(await used(s.lead), before + 7800)
  const r1 = rid()
  ok(await voidItem(s.lead, o.itemId, 2, r1), '两杯都退')
  assert.equal(await used(s.lead), before, '送的那杯退了，额度回到送之前')
  let it = await itemOf(o)
  assert.deepEqual([it.voidQuantity, it.giftQuantity, it.amount], [2, 0, 0])
  const logs = logsOf(A, o.id)
  assert.equal(logs.length, 3, '一条赠送、两条退单')
  const [g, v1, v2] = logs
  assert.deepEqual([g.type, g.quantity, g.amount], [2, 1, 7800], '赠送那一条')
  assert.deepEqual([v1.type, v1.quantity, v1.amount, v1.fromGift, v1.refId, v1.splitOf, v1.requestId], [1, 1, 7800, 0, 0, 0, r1], '退收钱的那一条，带着操作编号')
  assert.deepEqual([v2.type, v2.quantity, v2.amount, v2.fromGift, v2.refId, v2.splitOf, v2.requestId], [1, 1, 7800, 1, g.id, v1.id, null], '退送出去的那一条：指向那条赠送，串到第一条，不带编号')
  // 连点、重试：同一个编号再发，原样返回，不多退、额度也不再动
  const again = await Promise.all([voidItem(s.lead, o.itemId, 2, r1), voidItem(s.lead, o.itemId, 2, r1)])
  again.forEach((r) => ok(r, '同一个编号再发'))
  assert.equal(logsOf(A, o.id).length, 3, '没有多出记录')
  it = await itemOf(o)
  assert.deepEqual([it.voidQuantity, it.giftQuantity], [2, 0])
  assert.equal(await used(s.lead), before)
  failWith(await voidItem(s.lead, o.itemId, 1, r1), REQUEST_ID_REUSED, '同一个编号换了份数')
  // 今天的明细里，这张单的两条退单加起来就是 2 杯、156 元；每一条带着"退的是不是送的""串到哪一条"，界面按它合回一行（一次退单）
  const byId = (a, b) => a.id - b.id
  const lines = ok(await get(A, '/bar/order/day-log'), '取今天的明细').adjusts.filter((x) => x.orderId === o.id && x.type === 1).sort(byId)
  assert.deepEqual([lines.length, lines.reduce((a, x) => a + x.quantity, 0), lines.reduce((a, x) => a + x.amount, 0)], [2, 2, 15600])
  assert.deepEqual(lines.map((x) => [x.id, x.fromGift, x.splitOf]), [[v1.id, false, null], [v2.id, true, v1.id]], '今日订单的明细')
  // 交班单（进行中的这一班现算）、结账页的明细也一样
  const report = ok(await get(A, '/bar/shift/current'), '店主取本班').report
  const inReport = report.adjusts.filter((x) => x.orderId === o.id && x.type === 1).sort(byId)
  assert.deepEqual(inReport.map((x) => [x.id, x.quantity, x.fromGift, x.splitOf]), [[v1.id, 1, false, null], [v2.id, 1, true, v1.id]], '交班单的明细')
  const payInfo = ok(await get(A, '/bar/pay/info', { orderId: o.id }), '取结账页')
  const inPay = payInfo.adjusts.filter((x) => x.type === 1).sort(byId)
  assert.deepEqual(inPay.map((x) => [x.id, x.fromGift, x.splitOf]), [[v1.id, false, null], [v2.id, true, v1.id]], '结账页的明细')
})

test('⑦ 同一个人在 5 张单上同时各送一杯 68、每班上限 200：正好成功 2 次', async () => {
  const orders = []
  for (let i = 0; i < 5; i++) orders.push(await orderOn(s.wang, p.gt, 1))
  const results = await Promise.all(orders.map((o) => gift(s.wang, o.itemId)))
  assert.equal(results.filter((r) => r.code === 0).length, 2, '68 × 2 = 136 没超，第三杯就超了')
  results.filter((r) => r.code !== 0).forEach((r) => failWith(r, GIFT_CAP_EXCEEDED, '没送成的'))
  let gifted = 0
  for (const o of orders) gifted += (await itemOf(o)).giftQuantity
  assert.equal(gifted, 2, '真送出去的也只有两杯')
  assert.deepEqual(await q3(s.wang), [20000, 13600, 6400])
})

test('⑧ B 店的人额度不受 A 店影响；两家店送不了对方的酒', async () => {
  const zhouBefore = await q3(s.zhou)
  assert.deepEqual(await q3(s.b), [10000, 0, 10000], 'B 店的人从 0 算起')
  const o = await orderOn(s.b, p.bgt, 2, B)
  ok(await gift(s.b, o.itemId), 'B 店送一杯')
  assert.deepEqual(await q3(s.b), [10000, 6800, 3200])
  assert.deepEqual(await q3(s.zhou), zhouBefore, 'A 店小周的额度不变')
  const a = await orderOn(s.zhou, p.gt, 1)
  failWith(await gift(s.b, a.itemId), ADJUST_ITEM_NOT_EXISTS, 'B 店的人送不了 A 店的酒')
  failWith(await gift(s.zhou, o.itemId), ADJUST_ITEM_NOT_EXISTS, 'A 店的人送不了 B 店的酒')
  assert.deepEqual([await q3(s.b), await q3(s.zhou)], [[10000, 6800, 3200], zhouBefore])
  assert.equal((await itemOf(o, B)).giftQuantity, 1)
})

test('⑨ 送在上一班（已经交了）、退在这一班：这一班的额度不变', async () => {
  const o = await orderOn(s.wu, p.gt, 1)
  ok(await gift(s.wu, o.itemId), '小吴这一班送一杯')
  assert.deepEqual(await q3(s.wu), [10000, 6800, 3200])
  ok(await voidItem(s.lead, t.wuGift.itemId, 1), '店长把小吴上一班送的那杯退掉')
  assert.deepEqual(await q3(s.wu), [10000, 6800, 3200], '上一班的事，这一班的额度不加回')
  const [g, v] = logsOf(A, t.wuGift.id)
  assert.deepEqual([g.type, v.type, v.quantity, v.fromGift, v.refId], [2, 1, 1, 1, g.id], '记着退的是上一班那条赠送')
})

test('⑩ 两个不同的人同时在不同的单上各送几杯：都成功，互不卡住', async () => {
  const mine = []
  const his = []
  for (let i = 0; i < 3; i++) {
    mine.push(await orderOn(s.lead, p.gt, 1))
    his.push(await orderOn(s.he, p.gt, 1))
  }
  const before = await used(s.lead)
  const results = await Promise.all([...mine.map((o) => gift(s.lead, o.itemId)), ...his.map((o) => gift(s.he, o.itemId))])
  results.forEach((r) => ok(r, '同时送'))
  assert.equal(await used(s.lead), before + 3 * 6800)
  assert.deepEqual(await q3(s.he), [null, 3 * 6800, null])
})

test('⑪ 小周送、店长退：冲回的是小周的额度，店长的不变', async () => {
  const o = await orderOn(s.zhou, p.snack, 1)
  const zhouBefore = await used(s.zhou)
  const leadBefore = await used(s.lead)
  ok(await gift(s.zhou, o.itemId), '小周送一份薯条')
  assert.equal(await used(s.zhou), zhouBefore + 1000)
  ok(await voidItem(s.lead, o.itemId, 1), '店长把它退掉')
  assert.equal(await used(s.zhou), zhouBefore, '小周的额度回来')
  assert.equal(await used(s.lead), leadBefore, '店长的不变')
})

test('⑫ 一样酒先后两个人各送一份，退掉一份送的：冲回的是后送的那个人', async () => {
  const o = await orderOn(s.zhou, p.snack, 3)
  const zhouBefore = await used(s.zhou)
  const leadBefore = await used(s.lead)
  ok(await gift(s.zhou, o.itemId), '小周先送一份')
  ok(await gift(s.lead, o.itemId), '店长后送一份')
  ok(await voidItem(A, o.itemId, 2), '店主退两份：一份收钱的、一份送的')
  assert.equal(await used(s.lead), leadBefore, '后送的店长额度回来')
  assert.equal(await used(s.zhou), zhouBefore + 1000, '先送的小周不变')
  const it = await itemOf(o)
  assert.deepEqual([it.voidQuantity, it.giftQuantity, it.amount], [2, 1, 0])
  const logs = logsOf(A, o.id)
  const leadGift = logs.find((x) => x.type === 2 && x.by === s.lead.userId)
  const voids = logs.filter((x) => x.type === 1)
  assert.deepEqual(voids.map((x) => [x.quantity, x.amount, x.fromGift, x.refId, x.splitOf]), [[1, 1000, 0, 0, 0], [1, 1000, 1, leadGift.id, voids[0].id]])
})

test('⑬ 这一班过了第二天早上 6 点还没交：额度接口回"未交班"和这一班的营业日', async () => {
  const yesterday = addDays(bizToday(), -1)
  setShiftBizDate(A, await currentShiftId(A), yesterday)
  const q = await quota(s.zhou)
  assert.deepEqual([q.bizDate, q.overdue, q.cap], [yesterday, true, 10000])
  assert.ok(q.used > 0, '额度还是这一班的（几晚合用）')
})

test('⑭ 老数据对不上账（整改 B 之前的退单退掉过送的那一份、没记是哪一条）：再退送的那一份，记成"不知道是哪一条"，不冲回谁的额度', async () => {
  // 店主先送一份（G1），小何后送一份（G2）；再造一条整改 B 之前那样的退单：一次退 2 份（1 份收钱的、1 份送的），没记退的是哪一条
  const o = await orderOn(A, p.old, 3)
  ok(await gift(A, o.itemId), '店主送一份')
  ok(await gift(s.he, o.itemId), '小何送一份')
  ok(await voidItem(A, o.itemId, 2), '退 2 份')
  const [, , v1, v2] = logsOf(A, o.id)
  assert.deepEqual([v1.fromGift, v2.fromGift, v2.splitOf], [0, 1, v1.id], '现在的写法：拆成两条')
  // 改成老样子：一条退单 2 份、没记退的是哪一条（老数据都是这样）；小何的额度照迁移的规矩按送出去的算（毛数）
  sql(`update bar_order_adjust set quantity = 2, amount = 15600 where id = ${v1.id} and tenant_id = ${Number(A.tenantId)};
       update bar_order_adjust set deleted = b'1' where id = ${v2.id} and tenant_id = ${Number(A.tenantId)};
       update bar_staff set gift_used = gift_used + 7800 where user_id = ${Number(s.he.userId)} and tenant_id = ${Number(A.tenantId)};`)
  const heBefore = await used(s.he)
  let it = await itemOf(o)
  assert.deepEqual([it.voidQuantity, it.giftQuantity], [2, 1], '还送着 1 份')
  // 再退剩下送着的那一份：两条赠送看着都还在，加起来 2 份，跟送着的 1 份对不上，分不清是哪一条
  ok(await voidItem(A, o.itemId, 1, rid()), '退最后送着的那一份')
  const last = logsOf(A, o.id).at(-1)
  assert.deepEqual([last.type, last.quantity, last.amount, last.fromGift, last.refId, last.splitOf], [1, 1, 7800, 1, 0, 0], '记成退的是送的、不知道是哪一条')
  assert.equal(await used(s.he), heBefore, '不冲回谁的额度（不会把最近那条当成退掉的，冲给小何）')
  it = await itemOf(o)
  assert.deepEqual([it.voidQuantity, it.giftQuantity, it.amount], [3, 0, 0])
})
