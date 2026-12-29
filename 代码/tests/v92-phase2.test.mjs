// 0.9.2 Phase 2 (#6)：退品/换品按权限免审 + 退品/退款权限分离控制 + 低消桌已付直接退品并退款
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, rid } from './lib.mjs'

const CASH = 3
let ctx, A, waiter, voidOnlyMgr, fullMgr
let p100, p200, p300
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const nextTable = () => { const t = tables.shift(); assert.ok(t, '桌台不够'); return t }

before(async () => {
  ctx = await createShops(['A'], 'v92_phase2')
  ;({ A } = ctx.shops)
  const area = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId: area, prefix: 'V', start: 1, count: 10, seats: 4 }), '建桌')
  ids.forEach((id, i) => tables.push({ id, no: 'V' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '洋酒' }), '建分类')
  p100 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力100', price: 10000 }), '建100')
  p200 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '威士忌200', price: 20000 }), '建200')
  p300 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '尊尼300', price: 30000 }), '建300')
  waiter = await addStaff(A, '无权服务员', { canVoid: false, canRefund: false, canCash: true })
  voidOnlyMgr = await addStaff(A, '只退品主管', { canVoid: true, canRefund: false, canCash: true })
  fullMgr = await addStaff(A, '退品退款店长', { canVoid: true, canRefund: true, canCash: true })
})
after(async () => { await ctx.cleanup() })

test('#6-1 退品/退款权限三分流：无权挂审 / 仅退品权直接退留给吧台退款 / 退品+退款权确认一步退款', async () => {
  // 1) 无权服务员 -> 挂审 pending
  const t1 = nextTable()
  const o1 = ok(await post(waiter, '/bar/order/open', { tableId: t1.id, guests: 2 }), '开V1')
  ok(await post(waiter, '/bar/order/place', { orderId: o1, items: [{ productId: p100, quantity: 1 }], requestId: rid() }), '点100')
  const it1 = ok(await get(waiter, '/bar/order/get', { id: o1 }), '查V1').batches[0].items[0]
  const rWaiter = ok(await post(waiter, '/bar/order/void-submit', { itemId: it1.id, quantity: 1, reason: '点错了', autoRefund: true }), '无权提审')
  assert.equal(rWaiter.mode, 'pending', '无退品权必须挂审')

  // 2) 仅退品权（无退款权）-> 直接退品 voided，不自动退款，留 overpaid=20000 给吧台退
  const t2 = nextTable()
  const o2 = ok(await post(voidOnlyMgr, '/bar/order/open', { tableId: t2.id, guests: 2 }), '开V2')
  ok(await post(voidOnlyMgr, '/bar/order/place', { orderId: o2, items: [{ productId: p200, quantity: 1 }], requestId: rid() }), '点200')
  const it2 = ok(await get(voidOnlyMgr, '/bar/order/get', { id: o2 }), '查V2').batches[0].items[0]
  ok(await post(voidOnlyMgr, '/bar/pay/pay-items', { orderId: o2, method: CASH, itemIds: [it2.id], requestId: rid() }), '现金付200')
  const rVoidOnly = ok(await post(voidOnlyMgr, '/bar/order/void-submit', {
    itemId: it2.id, quantity: 1, reason: '酒水售罄', autoRefund: true, requestId: rid(),
  }), '仅退品权直接退')
  assert.equal(rVoidOnly.mode, 'voided', '无退款权即使传 autoRefund 也只能退品不退款')
  assert.equal(rVoidOnly.refundedAmount, 0)
  const d2 = ok(await get(A, '/bar/order/get', { id: o2 }), '查V2待退')
  assert.equal(d2.overpaid, 20000, '已付款项保留待吧台退款')

  // 3) 同时具备退品+退款权 -> 一步直接退品并原路退款 voided_refunded
  const t3 = nextTable()
  const o3 = ok(await post(fullMgr, '/bar/order/open', { tableId: t3.id, guests: 2 }), '开V3')
  ok(await post(fullMgr, '/bar/order/place', { orderId: o3, items: [{ productId: p200, quantity: 1 }], requestId: rid() }), '点200')
  const it3 = ok(await get(fullMgr, '/bar/order/get', { id: o3 }), '查V3').batches[0].items[0]
  ok(await post(fullMgr, '/bar/pay/pay-items', { orderId: o3, method: CASH, itemIds: [it3.id], requestId: rid() }), '现金付200')
  const rFull = ok(await post(fullMgr, '/bar/order/void-submit', {
    itemId: it3.id, quantity: 1, reason: '客人点错', autoRefund: true, requestId: rid(),
  }), '退品+退款一步完成')
  assert.equal(rFull.mode, 'voided_refunded', '具备双权限确认后应直接退品并退款')
  assert.equal(rFull.refundedAmount, 20000, '应原路退回 200 元')
  const d3 = ok(await get(fullMgr, '/bar/order/get', { id: o3 }), '查V3')
  assert.equal(d3.overpaid, 0, '退清后无残留待退')
  ok(await post(A, '/bar/shop-setting/params', { postpayAllowCancel: true }), '允许全退后结单撤台')
  ok(await post(fullMgr, '/bar/order/cancel', { id: o3 }), '一步退清后直接可撤台')
})

test('#6-2 低消包厢已付清留桌直接退品并原路退款 -> 严格按低消封顶只退超额并自动重结；有权限换品免审直生效', async () => {
  // 低消 1000（用 300 模拟），点 100 + 100 + 200 = 400 并现金结清留桌
  const t4 = nextTable()
  const o4 = ok(await post(A, '/bar/order/open', { tableId: t4.id, guests: 4, minSpend: 30000 }), '开低消300包厢')
  ok(await post(A, '/bar/order/place', {
    orderId: o4, items: [{ productId: p100, quantity: 2 }, { productId: p200, quantity: 1 }], requestId: rid(),
  }), '点200+200=400')
  ok(await post(A, '/bar/pay/pay', { orderId: o4, method: CASH, amount: 40000, clearTable: false, requestId: rid() }), '付清400留桌')
  const d4 = ok(await get(A, '/bar/order/get', { id: o4 }), '查V4')
  assert.equal(d4.status, 1, '已结清留桌')
  const it200 = d4.batches[0].items.find((x) => x.productId === p200)

  // 老板直退 200 酒水：酒水剩 200 + 低消差 100 = 应付 300，最多只退 100（绝不退破低消底线 300！）并自动恢复已结清
  const rBox = ok(await post(A, '/bar/order/void-submit', {
    itemId: it200.id, quantity: 1, reason: '客人换酒', autoRefund: true, requestId: rid(),
  }), '低消包厢退200并直退')
  assert.equal(rBox.mode, 'voided_refunded')
  assert.equal(rBox.refundedAmount, 10000, '低消300包厢付400退200，按低消封顶严格只退超额 100')
  const info4 = ok(await get(A, '/bar/pay/info', { orderId: o4 }), '查V4应付')
  assert.equal(info4.status, 1, '退完超额100后实付300=酒水200+低消差100，自动恢复已结清态')
  assert.equal(info4.minDiff, 10000, '低消差额精确 100')
  assert.equal(info4.remaining, 0, '不欠费也不漏退')

  // 有权限高价换品免审直接进入待补差 swapped_diff
  const t5 = nextTable()
  const o5 = ok(await post(fullMgr, '/bar/order/open', { tableId: t5.id, guests: 2 }), '开V5')
  ok(await post(fullMgr, '/bar/order/place', { orderId: o5, items: [{ productId: p200, quantity: 1 }], requestId: rid() }), '点200')
  const it5 = ok(await get(fullMgr, '/bar/order/get', { id: o5 }), '查V5').batches[0].items[0]
  ok(await post(fullMgr, '/bar/pay/pay-items', { orderId: o5, method: CASH, itemIds: [it5.id], requestId: rid() }), '付200')
  const sw = ok(await post(fullMgr, '/bar/approval/swap-submit', {
    itemId: it5.id, newProductId: p300, newQuantity: 1, reason: '升级整瓶酒水',
  }), '有权限直接高价换品')
  assert.equal(sw.mode, 'swapped_diff', '免审批直接进入待补差')
  const d5 = ok(await get(fullMgr, '/bar/order/get', { id: o5 }), '查V5新品')
  const newItem = d5.batches.flatMap((b) => b.items).find((x) => x.productId === p300)
  assert.equal(newItem.swapDiffPending, true)
  assert.equal(newItem.swapDiffAmount, 10000)
})
