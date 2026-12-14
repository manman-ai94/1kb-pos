// 0.8.0 Phase 1（2026-12-14）：批量赠送原子额度校验、按单付款渠道回显（含现金/混合）、按单现金+扫码组合付、自定义抹零金额。
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, rid } from './lib.mjs'

let ctx, A, cashier, limitedGifter
const tables = []
let p1, p2, p3
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const nextTable = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }

before(async () => {
  ctx = await createShops(['A'], 'v80-Phase1')
  ;({ A } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 10, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'P' + (i + 1) }))
  const catId = ok(await post(A, '/bar/category/create', { name: '特调' }), '建分类')
  p1 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '金汤力', price: 6800 }), '酒1')
  p2 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '莫吉托', price: 8800 }), '酒2')
  p3 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '尼格罗尼', price: 11200 }), '酒3')
  cashier = await addStaff(A, '收银小美', { canCash: true, canGift: true, canShift: true, discountFloor: 100 })
  limitedGifter = await addStaff(A, '限额员工', { canGift: true, giftCap: 10000 }) // 本班最多送 100 元
})
after(async () => { await ctx.cleanup() })

test('#2 批量赠送多商品：超额原子回滚，额度内一次性全赠成功', async () => {
  const t = nextTable()
  const orderId = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId, items: [{ productId: p1, quantity: 1 }, { productId: p2, quantity: 1 }], requestId: rid() }), '点2杯')
  const detail = ok(await get(A, '/bar/order/get', { id: orderId }), '查单')
  const iids = detail.batches[0].items.map((x) => x.id)
  assert.equal(iids.length, 2)

  // 限额 100 元的员工同时赠 68 + 88 = 156 元 -> 必须整批回滚（0 杯被赠）
  const failRes = await post(limitedGifter, '/bar/order/gift-items', { itemIds: iids, reason: '超额批量赠', requestId: rid() })
  assert.notEqual(failRes.code, 0, '超额批量赠送必须失败')
  const afterFail = ok(await get(A, '/bar/order/get', { id: orderId }), '失败后查单')
  assert.equal(afterFail.batches[0].items.every((x) => (x.giftQuantity || 0) === 0), true, '超额必须整批回滚不留半赠')

  // 不限额收银员批量赠 2 杯 -> 全赠成功，应付变 0
  ok(await post(cashier, '/bar/order/gift-items', { itemIds: iids, reason: '批量赠', requestId: rid() }), '批量赠成功')
  const afterOk = ok(await get(A, '/bar/order/get', { id: orderId }), '成功后查单')
  assert.equal(afterOk.batches[0].items.every((x) => x.giftQuantity === 1), true)
  assert.equal(afterOk.payable, 0)
})

test('#3 & #6 按单现金支付返回 cash；按单现金+微信组合付返回 cash+wx', async () => {
  const t = nextTable()
  const orderId = ok(await post(cashier, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(cashier, '/bar/order/place', { orderId, items: [{ productId: p1, quantity: 1 }], requestId: rid() }), '批1-68元')
  ok(await post(cashier, '/bar/order/place', { orderId, items: [{ productId: p2, quantity: 1 }, { productId: p3, quantity: 1 }], requestId: rid() }), '批2-200元')
  const d1 = ok(await get(cashier, '/bar/order/get', { id: orderId }), '查单1')
  const b1Ids = d1.batches[0].items.map((x) => x.id)
  const b2Ids = d1.batches[1].items.map((x) => x.id)

  // 批1 用现金按单付 -> paidMethod 必须是 'cash'
  ok(await post(cashier, '/bar/pay/pay-items', { orderId, method: 3, itemIds: b1Ids, requestId: rid() }), '批1现金付')
  const d2 = ok(await get(cashier, '/bar/order/get', { id: orderId }), '查单2')
  assert.equal(d2.batches[0].items[0].paidMark, true)
  assert.equal(d2.batches[0].items[0].paidMethod, 'cash', '现金支付必须返回 cash，绝不回落微信')

  // 批2 用现金 80 元 + 微信 120 元组合付 -> 扫码确认后 paidMethod 必须是 'cash+wx'
  const mix = ok(await post(cashier, '/bar/pay/pay-items-mixed', { orderId, itemIds: b2Ids, cashAmount: 8000, otherMethod: 1, requestId: rid() }), '批2现金+微信')
  assert.equal(mix.scanAmount, 12000)
  ok(await post(cashier, '/bar/pay/fake-confirm', { id: mix.scanPaymentId, method: 1 }), '模拟微信到账')
  const d3 = ok(await get(cashier, '/bar/order/get', { id: orderId }), '查单3')
  assert.equal(d3.batches[1].items[0].paidMark, true)
  assert.equal(d3.batches[1].items[0].paidMethod, 'cash+wx')
  assert.equal(d3.batches[1].items[1].paidMethod, 'cash+wx')
  assert.equal(d3.unpaid, 0)
})

test('#7 自定义抹零金额：常规抹零（<10元）不卡折扣底线，大额抹零校验权限，0取消抹零', async () => {
  const t = nextTable()
  const orderId = ok(await post(cashier, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(cashier, '/bar/order/place', { orderId, items: [{ productId: p1, quantity: 1 }], requestId: rid() }), '点68元')

  // 无折扣权限收银员抹零 8 元（个位数）-> 允许
  ok(await post(cashier, '/bar/pay/wipe-amount', { orderId, amount: 800 }), '抹零8元')
  const info1 = ok(await get(cashier, '/bar/pay/info', { orderId }), '抹零后账单')
  assert.equal(info1.reduceAmount, 800)
  assert.equal(info1.normalDue, 6000)

  // 无折扣权限收银员抹零 20 元 -> 必须被折扣底线拦截
  const bigWipe = await post(cashier, '/bar/pay/wipe-amount', { orderId, amount: 2000 })
  assert.notEqual(bigWipe.code, 0, '无折扣权限不得大额抹零')

  // 老板可大额抹零 18 元，且支持 0 取消抹零
  ok(await post(A, '/bar/pay/wipe-amount', { orderId, amount: 1800 }), '老板抹零18元')
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId }), '老板抹零后').normalDue, 5000)
  ok(await post(A, '/bar/pay/wipe-amount', { orderId, amount: 0 }), '取消抹零')
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId }), '取消抹零后').normalDue, 6800)
})
