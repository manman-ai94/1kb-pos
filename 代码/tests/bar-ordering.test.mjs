// 点单、加单、出品、换桌、并台的测试。重点是钱：每张单的总额必须等于它每一样酒的金额之和。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setBatchUnmade } from './lib.mjs'

let ctx, A, B, staff
const t = {}
const p = {}
const o = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const open = async (who, tableId, guests = 2) => ok(await call('POST', '/bar/order/open', { ...who, body: { tableId, guests } }), '开台')
const place = (who, orderId, items, remark) => call('POST', '/bar/order/place', { ...who, body: { orderId, items, remark } })
const detail = async (who, id) => ok(await call('GET', '/bar/order/get', { ...who, query: { id } }), '取订单')
// 一张单的总额必须等于它每一样酒的金额之和，每一轮的金额也一样
const checkSum = (d) => {
  const items = d.batches.flatMap((b) => b.items)
  for (const i of items) assert.equal(i.amount, i.unitPrice * i.quantity, `${i.productName} 的金额应该等于单价乘数量`)
  for (const b of d.batches) assert.equal(b.amount, b.items.reduce((s, i) => s + i.amount, 0), `第 ${b.batchNo} 轮的金额应该等于这一轮各样酒之和`)
  assert.equal(d.amount, items.reduce((s, i) => s + i.amount, 0), '总额应该等于每一样酒的金额之和')
  assert.equal(d.itemCount, items.reduce((s, i) => s + i.quantity, 0))
}

before(async () => {
  ctx = await createShops(['A', 'B'], '点单测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await call('POST', '/bar/area/create', { ...A, body: { name: '大厅' } }), '建区域')
  ;[t.a1, t.a2, t.a3, t.a4, t.a5] = ok(await call('POST', '/bar/table/batch-create', { ...A, body: { areaId, prefix: 'A', start: 1, count: 5, seats: 4 } }), '建桌台')
  ok(await call('PUT', '/bar/table/update-status', { ...A, body: { id: t.a5, status: 1 } }), '停用 A5')
  const cat = ok(await call('POST', '/bar/category/create', { ...A, body: { name: '招牌' } }), '建分类')
  const mk = async (who, body) => ok(await call('POST', '/bar/product/create', { ...who, body }), '建商品')
  p.gt = await mk(A, { categoryId: cat, name: '金汤力', price: 6800, picUrl: '/demo/gt.jpg', specs: [{ name: '冰量', options: [{ name: '正常冰' }, { name: '少冰' }] }, { name: '基酒', options: [{ name: '哥顿', priceDelta: 0 }, { name: '添加利', priceDelta: 1000 }] }] })
  p.old = await mk(A, { categoryId: cat, name: '古典', price: 7800 })
  p.out = await mk(A, { categoryId: cat, name: '沽清的酒', price: 5000, status: 1 })
  p.off = await mk(A, { categoryId: cat, name: '下架的酒', price: 5000, status: 2 })
  const areaB = ok(await call('POST', '/bar/area/create', { ...B, body: { name: '大厅' } }), 'B 店建区域')
  t.b1 = ok(await call('POST', '/bar/table/create', { ...B, body: { areaId: areaB, no: 'A1', seats: 2 } }), 'B 店建桌台')
  const catB = ok(await call('POST', '/bar/category/create', { ...B, body: { name: '招牌' } }), 'B 店建分类')
  p.b = await mk(B, { categoryId: catB, name: 'B 店的酒', price: 100 })
  // 一个普通店员：员工页加的，岗位什么都没开（"店铺"套餐里没有底座的建账号权限，小事 8 起不走底座的接口）
  staff = await addStaff(A, '小周')
  o.a1 = await open(staff, t.a1)
})
after(async () => { await ctx.cleanup() })

test('点单：价格由后端按酒单算，规格加价算进去，没选的规格按第一个算', async () => {
  const r = await place(staff, o.a1, [
    { productId: p.gt, quantity: 2, specs: [{ group: '冰量', option: '少冰' }, { group: '基酒', option: '添加利' }], unitPrice: 1, amount: 1, price: 1 },
    { productId: p.old, quantity: 1 }
  ], '先上金汤力')
  ok(r, '下单')
  const d = await detail(staff, o.a1)
  checkSum(d)
  assert.equal(d.amount, (6800 + 1000) * 2 + 7800, '前端乱传的价格不应该被采用')
  assert.equal(d.batches.length, 1)
  const b = d.batches[0]
  assert.equal(b.batchNo, 1)
  assert.equal(b.remark, '先上金汤力')
  assert.equal(b.made, true, '2026-12-09 起下单就算出品（交给吧台，凭小票做）')
  assert.equal(b.orderedByName, '小周', '要记下是谁点的，业绩记在他名下')
  const gt = b.items.find((i) => i.productId === p.gt)
  assert.equal(gt.unitPrice, 7800)
  assert.equal(gt.specText, '少冰 · 添加利')
  assert.equal(gt.productName, '金汤力')
  const plain = ok(await place(staff, o.a1, [{ productId: p.gt, quantity: 1 }]), '不选规格下单')
  const d2 = await detail(staff, o.a1)
  const def = d2.batches.find((x) => x.id === plain).items[0]
  assert.equal(def.unitPrice, 6800)
  assert.equal(def.specText, '正常冰 · 哥顿')
  checkSum(d2)
})

test('店员看得到别人开的台、别人点的酒是谁经手的', async () => {
  const mine = await open(A, t.a4, 1) // 店主开的台
  ok(await place(A, mine, [{ productId: p.old, quantity: 1 }]), '店主点单')
  const seenByStaff = await detail(staff, mine)
  assert.equal(seenByStaff.openedByName, '自动测试', '店员应该看得到是谁开的台')
  assert.equal(seenByStaff.batches[0].orderedByName, '自动测试', '店员应该看得到是谁点的')
  const row = ok(await call('GET', '/bar/order/open-list', staff), '店员取进行中的单').find((x) => x.id === mine)
  assert.equal(row.openedByName, '自动测试')
  assert.ok(!ok(await call('GET', '/bar/order/pending-batches', staff), '店员取待出品').some((b) => b.orderId === mine), '下单就算出品，不在待出品里')
})

test('加单：加在同一张单上，轮次接着排，总额跟着涨；桌台列表上的金额一致', async () => {
  const before = await detail(staff, o.a1)
  ok(await place(A, o.a1, [{ productId: p.old, quantity: 3 }]), '加单')
  const d = await detail(staff, o.a1)
  checkSum(d)
  assert.equal(d.amount, before.amount + 7800 * 3)
  assert.deepEqual(d.batches.map((b) => b.batchNo), [1, 2, 3])
  const row = ok(await call('GET', '/bar/order/open-list', staff), '取进行中的单').find((x) => x.id === o.a1)
  assert.equal(row.amount, d.amount)
  assert.equal(row.itemCount, d.itemCount)
  assert.equal(row.pendingBatchCount, 0, '下单就算出品，0 轮待出品')
})

test('改了酒单的价格，已经点的不变，新点的按新价格', async () => {
  const before = await detail(staff, o.a1)
  ok(await call('PUT', '/bar/product/update', { ...A, body: { id: p.old, categoryId: (await call('GET', '/bar/category/list', A)).data[0].id, name: '古典（改名）', price: 9900 } }), '改价')
  const same = await detail(staff, o.a1)
  assert.equal(same.amount, before.amount, '改价不应该动到已经点的单')
  assert.ok(same.batches.flatMap((b) => b.items).some((i) => i.productName === '古典'), '旧单上还是当时的名字')
  ok(await place(staff, o.a1, [{ productId: p.old, quantity: 1 }]), '改价后再点')
  const d = await detail(staff, o.a1)
  checkSum(d)
  assert.equal(d.amount, before.amount + 9900)
})

test('这些都点不了：沽清的、下架的、别家店的、不存在的酒，没有的规格，不对的数量，空单', async () => {
  const bad = [
    [{ productId: p.out, quantity: 1 }], [{ productId: p.off, quantity: 1 }], [{ productId: p.b, quantity: 1 }], [{ productId: 99999999, quantity: 1 }],
    [{ productId: p.gt, quantity: 1, specs: [{ group: '冰量', option: '加冰加冰' }] }], [{ productId: p.gt, quantity: 1, specs: [{ group: '甜度', option: '半糖' }] }],
    [{ productId: p.old, quantity: 1, specs: [{ group: '冰量', option: '少冰' }] }],
    [{ productId: p.gt, quantity: 0 }], [{ productId: p.gt, quantity: 100000 }], [{ productId: p.gt, quantity: 1.5 }], [{ productId: p.gt, quantity: -1 }], [{ productId: p.gt }], []
  ]
  const before = await detail(staff, o.a1)
  for (const items of bad) fail(await place(staff, o.a1, items), `这样不应该能下单：${JSON.stringify(items)}`)
  // 一轮里有一样不对，整轮都不算
  fail(await place(staff, o.a1, [{ productId: p.gt, quantity: 1 }, { productId: p.out, quantity: 1 }]), '一轮里有沽清的酒，整轮应该失败')
  const d = await detail(staff, o.a1)
  assert.equal(d.amount, before.amount, '失败的下单不应该留下任何东西')
  assert.equal(d.batches.length, before.batches.length)
})

test('十个人同时往同一张单上加酒，一分钱都不差', async () => {
  const before = await detail(staff, o.a1)
  const results = await Promise.all(Array.from({ length: 10 }, (_, i) => place(i % 2 ? staff : A, o.a1, [{ productId: p.gt, quantity: 1 }])))
  results.forEach((r) => ok(r, '同时下单'))
  const d = await detail(staff, o.a1)
  checkSum(d)
  assert.equal(d.amount, before.amount + 6800 * 10)
  assert.equal(new Set(d.batches.map((b) => b.batchNo)).size, d.batches.length, '轮次的编号不应该重复')
})

test('点过酒的单不能撤台', async () => {
  fail(await call('POST', '/bar/order/cancel', { ...staff, body: { id: o.a1 } }), '点过酒的单不应该能撤台')
})

test('出品：下单就算出品、不在待出品里；12-09 以前没出品的老轮次照旧在待出品里，点了出品就不在了', async () => {
  const first = (await detail(staff, o.a1)).batches[0]
  assert.equal(first.made, true)
  assert.ok(!ok(await call('GET', '/bar/order/pending-batches', staff), '取待出品').some((b) => b.orderId === o.a1), '下单就算出品')
  ok(await call('POST', '/bar/order/batch-made', { ...staff, body: { id: first.id } }), '已出品的再点"出品"也不报错（老版本的商家端还会点）')
  // 老轮次：库里改回没出品
  setBatchUnmade(A, first.id)
  const pending = ok(await call('GET', '/bar/order/pending-batches', staff), '取待出品')
  const mine = pending.filter((b) => b.orderId === o.a1)
  assert.equal(mine.length, 1)
  assert.equal(mine[0].tableNo, 'A1')
  assert.ok(mine[0].items.length >= 1)
  ok(await call('POST', '/bar/order/batch-made', { ...staff, body: { id: mine[0].id } }), '出品')
  ok(await call('POST', '/bar/order/batch-made', { ...staff, body: { id: mine[0].id } }), '重复点出品也不报错')
  const after2 = ok(await call('GET', '/bar/order/pending-batches', staff), '取待出品')
  assert.ok(!after2.some((b) => b.id === mine[0].id))
  assert.equal((await detail(staff, o.a1)).batches.find((b) => b.id === mine[0].id).made, true)
})

test('换桌：挪到空桌上，原来的桌空出来；有人的桌、停用的桌、别家店的桌挪不过去', async () => {
  o.a2 = await open(staff, t.a2)
  for (const tableId of [t.a2, t.a5, t.b1, 99999999]) fail(await call('POST', '/bar/order/move', { ...staff, body: { orderId: o.a1, tableId } }), `不应该能换到这张桌：${tableId}`)
  const before = await detail(staff, o.a1)
  ok(await call('POST', '/bar/order/move', { ...staff, body: { orderId: o.a1, tableId: t.a3 } }), '换桌')
  const d = await detail(staff, o.a1)
  assert.equal(d.tableId, t.a3)
  assert.equal(d.tableNo, 'A3')
  assert.equal(d.amount, before.amount, '换桌不应该动到钱')
  checkSum(d)
  ok(await call('POST', '/bar/order/cancel', { ...staff, body: { id: await open(staff, t.a1) } }), 'A1 空出来了，能再开台再撤台')
})

test('并台：两张单的酒合到一张上，钱一分不差，被并走的那张桌空出来', async () => {
  ok(await place(staff, o.a2, [{ productId: p.gt, quantity: 2 }], '并台前点的'), 'A2 点单')
  const from = await detail(staff, o.a2)
  const to = await detail(staff, o.a1)
  fail(await call('POST', '/bar/order/merge', { ...staff, body: { fromId: o.a1, toId: o.a1 } }), '不应该能并到自己身上')
  ok(await call('POST', '/bar/order/merge', { ...staff, body: { fromId: o.a2, toId: o.a1 } }), '并台')
  const d = await detail(staff, o.a1)
  checkSum(d)
  assert.equal(d.amount, to.amount + from.amount)
  assert.equal(d.batches.length, to.batches.length + from.batches.length)
  assert.equal(new Set(d.batches.map((b) => b.batchNo)).size, d.batches.length, '并过来的轮次编号不应该跟原来的重')
  assert.equal(d.guests, to.guests + from.guests)
  const gone = await detail(staff, o.a2)
  assert.equal(gone.status, 3)
  assert.equal(gone.batches.length, 0)
  const openNow = ok(await call('GET', '/bar/order/open-list', staff), '取进行中的单')
  assert.ok(!openNow.some((x) => x.id === o.a2), '被并走的单不应该还在进行中')
  fail(await place(staff, o.a2, [{ productId: p.gt, quantity: 1 }]), '被并走的单不应该还能点酒')
  fail(await call('POST', '/bar/order/merge', { ...staff, body: { fromId: o.a2, toId: o.a1 } }), '被并走的单不应该能再并一次')
  o.a2b = await open(staff, t.a2)
})

test('B 店碰不到 A 店的单：看不到、点不了、出不了品、换不了桌、并不了台', async () => {
  const ob = await open(B, t.b1)
  const d = await call('GET', '/bar/order/get', { ...B, query: { id: o.a1 } })
  assert.ok(!(d.code === 0 && d.data), 'B 店不应该看到 A 店的单')
  assert.equal(ok(await call('GET', '/bar/order/pending-batches', B), 'B 店取待出品').length, 0)
  const before = await detail(staff, o.a1)
  const pendingA = ok(await call('GET', '/bar/order/pending-batches', staff), 'A 店取待出品')
  setBatchUnmade(A, before.batches[0].id) // 老轮次（没出品）：B 店照样出不了它的品
  const attempts = [
    ['/bar/order/place', { orderId: o.a1, items: [{ productId: p.b, quantity: 1 }] }],
    ['/bar/order/place', { orderId: ob, items: [{ productId: p.gt, quantity: 1 }] }],
    ['/bar/order/batch-made', { id: before.batches[0].id }],
    ['/bar/order/move', { orderId: o.a1, tableId: t.b1 }],
    ['/bar/order/move', { orderId: ob, tableId: t.a4 }],
    ['/bar/order/merge', { fromId: o.a1, toId: ob }],
    ['/bar/order/merge', { fromId: ob, toId: o.a1 }],
    ['/bar/order/cancel', { id: o.a2b }]
  ]
  for (const [path, body] of attempts) fail(await call('POST', path, { ...B, body }), `B 店不应该能这样做：${path} ${JSON.stringify(body)}`)
  const same = await detail(staff, o.a1)
  assert.equal(same.amount, before.amount)
  assert.equal(same.tableId, before.tableId)
  assert.equal(ok(await call('GET', '/bar/order/pending-batches', staff), 'A 店取待出品').length, pendingA.length + 1, 'A 店待出品的不应该被 B 店动到')
  assert.equal((await detail(staff, o.a1)).batches[0].made, false, 'B 店没把 A 店那一轮出品掉')
})
