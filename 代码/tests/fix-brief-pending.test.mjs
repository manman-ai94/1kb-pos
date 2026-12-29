// 整改简报以后（用户 2026-12-01 定的第 5 件）：清台时没出品的轮次。
// 2026-12-09 用户定了取消"待出品"：下单就算出品（交给吧台，凭小票做），新的单上不会再有没出品的轮次（⓪）。
// 下面 ① 到 ⑦ 测的是 12-09 以前下的、没点过"出品"的老轮次：后端对它们的规矩照旧（体验环境里还有这样的单）。
// 这一份的 place 点完单用 setBatchUnmade 把这一轮改回没出品，造出老轮次。
// - 清台（清台、结清并清台、一键清台）以后，这张单上没出品的轮次从吧台待办里拿掉：店员工作台的待办（/pending-batches）、
//   桌台列表上的"几轮待出品"（pendingBatchCount，老板待办和桌台页顶上的"待出品 N 桌"按它数）都不再算。
// - 不记成已出品：这几轮的 made 不动；出品数照旧按点单数算（点了没退就算，不看出没出品，规矩 3c-1），清台前后数不变。
//   清台前桌台列表上照样是"1 轮待出品"（确认清台用）。
// - 不占桌的反结账中的单（清了台以后才反结账的）也不算；以前清了台的老单一样不再显示。
// - 例外：已结清没清台的桌上客人再点、接了新单，旧单上没出品的几轮照算（客人还坐着），桌号写客人现在坐的那张桌、
//   算进那一张的几轮待出品；那一张清了台才跟着拿掉。新单后来被并到别的桌上，跟着到那张桌。
// - 接出来的新单上点的全退掉、撤了台：退回接新单之前，旧单回到桌上（已结清没清台；换过桌的回到客人现在坐的那张桌），
//   旧单上没出品的照旧在待办里，清台时再提醒、再拿掉（BarOrderService.cancelOrder）。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid, setBatchUnmade } from './lib.mjs'

const CASH = 3

let ctx, A, jie
const p = {}
const tables = [] // [{ id, no }]

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }
const open = async (who, tableId) => ok(await post(who, '/bar/order/open', { tableId, guests: 2 }), '开台')
// 点单，回这一轮的编号；legacy（默认）把这一轮改回没出品，当成 12-09 以前的老轮次
const place = async (who, orderId, productId, quantity = 1, legacy = true) => {
  const batchId = ok(await post(who, '/bar/order/place', { orderId, items: [{ productId, quantity }], requestId: rid() }), '点单')
  if (legacy) setBatchUnmade(A, batchId)
  return batchId
}
const pay = async (who, orderId, amount, extra = {}) =>
  ok(await post(who, '/bar/pay/pay', { orderId, method: CASH, amount, requestId: rid(), ...extra }), '收现金')
const clear = async (who, orderId) => ok(await post(who, '/bar/order/clear', { orderId }), '清台')
const detail = async (who, id) => ok(await get(who, '/bar/order/get', { id }), '取订单')
const tableOrders = async (who) => ok(await get(who, '/bar/order/open-list'), '取桌台上的单')
const row = async (who, id) => (await tableOrders(who)).find((o) => o.id === id)
const onTable = async (who, tableId) => (await tableOrders(who)).filter((o) => o.tableId === tableId && o.onTable)
const pending = async (who) => ok(await get(who, '/bar/order/pending-batches'), '取待办')
const pendingIds = async (who) => (await pending(who)).map((b) => b.id)
const board = async () => ok(await get(A, '/bar/output/board', { range: 'today' }), '出品统计')
// 开一张桌、点一样酒，回 [单号, 这一轮的编号]
const orderWith = async (who, t, productId, quantity = 1) => {
  const id = await open(who, t.id)
  return [id, await place(who, id, productId, quantity)]
}

before(async () => {
  ctx = await createShops(['A'], '清台待办测试')
  ;({ A } = ctx.shops)
  ok(await post(A, '/bar/shop-setting/params', { postpayAllowCancel: true }), '允许全退后结单撤台')
  await setModules(ctx.root, A, ['output'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 20, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'P' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  p.old = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '古典', price: 7800 }), '建商品')
  // 阿杰是服务员，什么权限都没开：开台、点单、收款、清台、出品人人能做
  jie = await addStaff(A, '阿杰', {})
})
after(async () => { await ctx.cleanup() })

test('⓪ 2026-12-09 起下单就算出品：不进待办，桌台列表上 0 轮待出品，结清了直接清台', async () => {
  const t = table()
  const id = await open(jie, t.id)
  const batchId = await place(jie, id, p.gt, 1, false)
  assert.equal((await detail(jie, id)).batches[0].made, true, '下单就记成已出品')
  assert.ok(!(await pendingIds(jie)).includes(batchId), '不在待办里')
  assert.equal((await row(jie, id)).pendingBatchCount, 0)
  await pay(jie, id, 6800)
  assert.deepEqual([(await row(jie, id)).settled, (await row(jie, id)).pendingBatchCount], [true, 0], '已结清：清台不用再确认')
  await clear(jie, id)
  assert.ok(!(await row(jie, id)))
})

test('① 清台以后没出品的那一轮从待办里拿掉；不记成出品，出品统计不变；清台前桌台列表上照样是 1 轮待出品', async () => {
  const t = table()
  const [id, batchId] = await orderWith(jie, t, p.gt)
  await pay(jie, id, 6800)
  assert.ok((await pendingIds(jie)).includes(batchId), '先付后喝：结清了还在待办里')
  const r = await row(jie, id)
  assert.deepEqual([r.settled, r.onTable, r.pendingBatchCount], [true, true, 1], '清台前"1 轮待出品 · 确认清台"照留')
  const before = await board()
  await clear(jie, id)
  assert.ok(!(await pendingIds(jie)).includes(batchId), '清了台，这一轮不在待办里了')
  assert.ok(!(await row(jie, id)), '清了台不在桌台上，"待出品 N 桌"也不算它')
  const d = await detail(jie, id)
  assert.deepEqual([d.onTable, d.pendingBatchCount, d.batches[0].made], [false, 0, false], '单上那一轮没记成出品，不占桌的单几轮待出品是 0')
  const after2 = await board()
  assert.deepEqual([after2.quantity, after2.products.map((x) => [x.name, x.quantity])], [before.quantity, before.products.map((x) => [x.name, x.quantity])],
    '出品统计不变（照旧按点单记录数）')
  // 还能点"出品"（不管单子占不占桌），点了照常记
  ok(await post(jie, '/bar/order/batch-made', { id: batchId }), '清了台的单上那一轮照样能点出品')
  assert.equal((await detail(jie, id)).batches[0].made, true)
})

test('② 结清并清台（现金、0 元单）：没出品的轮次一样拿掉', async () => {
  const [cash, b1] = await orderWith(jie, table(), p.gt)
  await pay(jie, cash, 6800, { clearTable: true })
  assert.ok(!(await pendingIds(jie)).includes(b1), '现金结清并清台')
  const [free, b2] = await orderWith(jie, table(), p.gt)
  ok(await post(A, '/bar/pay/discount', { orderId: free, discountRate: 100, reduceAmount: 6800 }), '全免')
  ok(await post(jie, '/bar/pay/settle', { orderId: free, clearTable: true }), '0 元单结清并清台')
  assert.ok(!(await pendingIds(jie)).includes(b2), '0 元单结清并清台')
  // 只结清不清台：照样在待办里
  const [stay, b3] = await orderWith(jie, table(), p.gt)
  await pay(jie, stay, 6800)
  assert.ok((await pendingIds(jie)).includes(b3), '只结清没清台，照样在待办里')
  ok(await post(jie, '/bar/order/batch-made', { id: b3 }), '出品')
  await clear(jie, stay)
})

test('③ 清了台以后才反结账的单：不占桌，没出品的轮次照样不在待办里，桌台列表上是 0 轮', async () => {
  const t = table()
  const [id, batchId] = await orderWith(jie, t, p.gt)
  await pay(jie, id, 6800)
  await clear(jie, id)
  const fresh = await open(jie, t.id)
  ok(await post(A, '/bar/order/reopen', { orderId: id }), '店主反结账已经清了台的单')
  const r = await row(jie, id)
  assert.deepEqual([r.reopened, r.onTable, r.pendingBatchCount], [true, false, 0], '反结账中、不占桌：0 轮待出品')
  assert.ok(!(await pendingIds(jie)).includes(batchId), '不在待办里')
  ok(await post(A, '/bar/pay/settle', { orderId: id }), '重新结清')
  ok(await post(jie, '/bar/order/cancel', { id: fresh }), '撤掉新开的台')
})

test('④ 已结清的桌上客人再点、接了新单：旧单上没出品的照算，算在这张桌上；再接一次也一样；换了桌跟着走；新单清台才一起拿掉', async () => {
  const t1 = table()
  const t2 = table()
  const [old, b1] = await orderWith(jie, t1, p.gt)
  await pay(jie, old, 6800)
  const b2 = await place(jie, old, p.old) // 接了一张新单
  const [fresh] = await onTable(jie, t1.id)
  assert.notEqual(fresh.id, old, '接了一张新单')
  let list = await pending(jie)
  assert.deepEqual([b1, b2].map((b) => list.some((x) => x.id === b)), [true, true], '旧单上没出品的那一轮还在待办里')
  assert.equal(list.find((x) => x.id === b1).tableNo, t1.no)
  assert.equal(list.find((x) => x.id === b1).orderId, old, '这一轮还是旧单上的（钱在旧单上，没挪）')
  assert.equal(fresh.pendingBatchCount, 2, '算进新单的几轮待出品：清新单这张桌时提醒"2 轮待出品"')
  assert.equal((await detail(jie, fresh.id)).pendingBatchCount, 2)
  assert.equal((await detail(jie, old)).pendingBatchCount, 0, '旧单不占桌，0 轮')
  assert.ok(!(await row(jie, old)), '旧单不在桌台上')
  // 新单也先付了，客人又点：再接一张
  await pay(jie, fresh.id, 7800)
  const b3 = await place(jie, fresh.id, p.gt)
  const [third] = await onTable(jie, t1.id)
  assert.notEqual(third.id, fresh.id)
  assert.equal(third.pendingBatchCount, 3, '接了两次：三轮都算在现在这一张上')
  // 换桌：旧单上的那几轮桌号跟着写客人现在坐的那张桌
  ok(await post(jie, '/bar/order/move', { orderId: third.id, tableId: t2.id }), '换桌')
  list = await pending(jie)
  assert.deepEqual([b1, b2, b3].map((b) => list.find((x) => x.id === b)?.tableNo), [t2.no, t2.no, t2.no], '桌号写客人现在坐的那张桌')
  // 旧单上的那一轮照样能点出品
  ok(await post(jie, '/bar/order/batch-made', { id: b1 }), '出品旧单上的那一轮')
  assert.ok(!(await pendingIds(jie)).includes(b1))
  assert.equal((await row(jie, third.id)).pendingBatchCount, 2)
  // 现在这一张结清并清台：剩下的两轮一起拿掉
  await pay(jie, third.id, 6800, { clearTable: true })
  const ids = await pendingIds(jie)
  assert.deepEqual([b2, b3].map((b) => ids.includes(b)), [false, false], '客人走了，这几轮一起拿掉')
  assert.equal((await onTable(jie, t2.id)).length, 0)
})

test('⑤ 接了新单以后新单被并到别的桌上：旧单上没出品的那一轮跟着到那张桌', async () => {
  const t1 = table()
  const t2 = table()
  const [x, bx] = await orderWith(jie, t1, p.gt)
  await pay(jie, x, 6800)
  const by = await place(jie, x, p.old) // 接了一张新单 y
  const [y] = await onTable(jie, t1.id)
  const [z, bz] = await orderWith(jie, t2, p.gt)
  ok(await post(jie, '/bar/order/merge', { fromId: y.id, toId: z }), '新单并到 t2 那桌')
  const list = await pending(jie)
  assert.deepEqual([bx, by, bz].map((b) => list.find((q) => q.id === b)?.tableNo), [t2.no, t2.no, t2.no], '三轮都写 t2')
  assert.equal((await row(jie, z)).pendingBatchCount, 3)
  for (const b of [bx, by, bz]) ok(await post(jie, '/bar/order/batch-made', { id: b }), '出品')
  assert.equal((await row(jie, z)).pendingBatchCount, 0)
  // z 上是自己的一杯金汤力加并过来的一杯古典（x 那一杯在 x 上，早就结清了）
  await pay(jie, z, 6800 + 7800, { clearTable: true })
})

// 接出来的新单上点的全退掉、撤了台：退回接新单之前，旧单回到桌上（已结清没清台），旧单上没出品的照旧在待办里，清台时再提醒、再拿掉
const voidAll = async (orderId) => {
  const d = await detail(A, orderId)
  for (const b of d.batches) {
    for (const it of b.items) {
      const left = it.quantity - (it.voidQuantity || 0)
      if (left > 0) ok(await post(A, '/bar/order/void-item', { itemId: it.id, quantity: left, reason: '客人不要了', requestId: rid() }), '退单')
    }
  }
}

test('⑥ 接了新单、点的全退掉又撤台：旧单回到桌上，还是已结清没清台，没出品的那一轮照旧在待办里；清台时才拿掉', async () => {
  const t = table()
  const [old, b1] = await orderWith(jie, t, p.gt)
  await pay(jie, old, 6800)
  const b2 = await place(jie, old, p.old) // 客人再点，接了一张新单
  const [fresh] = await onTable(jie, t.id)
  assert.notEqual(fresh.id, old)
  await voidAll(fresh.id) // 客人不要了
  ok(await post(jie, '/bar/order/cancel', { id: fresh.id }), '服务员撤台')
  const back = await onTable(jie, t.id)
  assert.deepEqual(back.map((o) => [o.id, o.settled, o.pendingBatchCount]), [[old, true, 1]], '旧单回到桌上：已结清、没清台，1 轮待出品')
  const list = await pending(jie)
  assert.equal(list.find((x) => x.id === b1)?.tableNo, t.no, '旧单上收了钱、没出品的那一轮还在待办里')
  assert.ok(!list.some((x) => x.id === b2), '退光的那一轮不在待办里')
  assert.equal((await detail(jie, fresh.id)).status, 2, '新单是撤台')
  const r = await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 })
  assert.equal(r.code, 1100004010, `桌上还挂着已结清的旧单，直接开台被拦（"${t.no} 已结清，先清台"）：${r.code} ${r.msg}`)
  // 客人又点：照样从这张已结清的单接新单，旧单那一轮跟着算
  const b3 = await place(jie, old, p.gt)
  const [again] = await onTable(jie, t.id)
  assert.notEqual(again.id, old)
  assert.equal(again.pendingBatchCount, 2, '旧单那一轮加新点的一轮')
  ok(await post(jie, '/bar/order/batch-made', { id: b3 }), '新点的那一轮出品')
  await pay(jie, again.id, 6800, { clearTable: true })
  assert.ok(!(await pendingIds(jie)).includes(b1), '结清并清台以后，旧单那一轮跟着拿掉')
  assert.equal((await onTable(jie, t.id)).length, 0)
})

test('⑦ 接了新单又换了桌，再撤台：旧单回到客人现在坐的那张桌；没接过新单的撤台照旧空出来', async () => {
  const t1 = table()
  const t2 = table()
  const [old, b1] = await orderWith(jie, t1, p.gt)
  await pay(jie, old, 6800)
  await place(jie, old, p.old)
  const [fresh] = await onTable(jie, t1.id)
  ok(await post(jie, '/bar/order/move', { orderId: fresh.id, tableId: t2.id }), '换桌')
  await voidAll(fresh.id)
  ok(await post(jie, '/bar/order/cancel', { id: fresh.id }), '撤台')
  assert.equal((await onTable(jie, t1.id)).length, 0, '原来那张桌空着')
  const back = await onTable(jie, t2.id)
  assert.deepEqual(back.map((o) => [o.id, o.tableNo, o.settled, o.pendingBatchCount]), [[old, t2.no, true, 1]], '旧单回到客人现在坐的那张桌')
  assert.equal((await pending(jie)).find((x) => x.id === b1)?.tableNo, t2.no)
  await clear(jie, old)
  assert.ok(!(await pendingIds(jie)).includes(b1), '清了台才拿掉')
  // 普通开台、点了又全退掉的撤台：照旧空出来
  const [plain] = await orderWith(jie, t1, p.gt)
  await voidAll(plain)
  ok(await post(jie, '/bar/order/cancel', { id: plain }), '撤台')
  assert.equal((await onTable(jie, t1.id)).length, 0)
})
