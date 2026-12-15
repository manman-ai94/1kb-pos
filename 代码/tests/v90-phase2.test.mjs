// 0.9.0 Phase 2（2026-12-15）：
// #5 按职位勾选可赠送商品（bar_position.gift_product_ids）+ 赠送点单单事务接口（/bar/order/place-gift）+ 异常回滚不留孤儿单；
// #7 团购券核销后的套餐退品走审批，审批通过后本系统自动冲退团购券并退套餐，且可正常清台。
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, rid } from './lib.mjs'

let ctx, A, waiter, mgr
const tables = []
let p1, p2, grouponId
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const nextTable = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }

before(async () => {
  ctx = await createShops(['A'], 'v90-Phase2')
  ;({ A } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'G', start: 1, count: 6, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'G' + (i + 1) }))
  const catId = ok(await post(A, '/bar/category/create', { name: '特调' }), '建分类')
  p1 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '桂花尼格罗尼', price: 10000 }), '酒1-100元')
  p2 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '麦卡伦12年', price: 15000, canStore: true }), '酒2-150元可存')
  grouponId = ok(await post(A, '/bar/groupon/create', {
    platform: 1, type: 1, name: '美团双人微醺套', price: 9900,
    contents: [{ qty: 2, productIds: [p1] }],
  }), '建团购套餐')
  waiter = await addStaff(A, '外场阿杰', { canCash: true, canGift: true, giftCap: 20000 })
  mgr = await addStaff(A, '店长林夕', { canCash: true, canVoid: true, canRefund: true, canAdmin: true })
})
after(async () => { await ctx.cleanup() })

test('#5 按职位配置可赠送商品 + place-gift 原子校验（允许/禁止/超额回滚不留孤儿单）', async () => {
  const positions = ok(await get(A, '/bar/staff/position-list'), '查岗位')
  const wPos = positions.find((p) => p.id === waiter.positionId)
  assert.ok(wPos, '应能查到员工岗位')
  assert.equal(wPos.giftProductIds, null, '默认 null 表示全店可赠')

  // 限制该岗位只能赠送 p1
  ok(await post(A, '/bar/staff/position-gift-products', { id: waiter.positionId, productIds: [p1] }), '配置岗位仅可赠p1')
  const meWaiter = ok(await get(waiter, '/bar/shop/me'), '员工查/me')
  assert.deepEqual(meWaiter.perms.giftProductIds, [p1], '/me 应下发该岗位可赠送商品白名单')

  const t = nextTable()
  const orderId = ok(await post(waiter, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')

  // 1) 赠送允许的 p1（100元 <= 200额度）-> 成功
  ok(await post(waiter, '/bar/order/place-gift', {
    orderId, items: [{ productId: p1, quantity: 1 }], reason: '熟客招待', requestId: rid(),
  }), '赠送允许的商品p1')
  const d1 = ok(await get(waiter, '/bar/order/get', { id: orderId }), '查单1')
  assert.equal(d1.batches.length, 1)
  assert.equal(d1.batches[0].items[0].giftQuantity, 1)
  assert.equal(d1.batches[0].items[0].amount, 0, '赠送商品应收必须为 0')
  const q1 = ok(await get(waiter, '/bar/order/gift-quota'), '查额度1')
  assert.equal(q1.used, 10000)
  assert.equal(q1.left, 10000)

  // 2) 赠送不在白名单内的 p2 -> 拦截且单事务回滚，不留孤儿未赠行
  const denied = await post(waiter, '/bar/order/place-gift', {
    orderId, items: [{ productId: p2, quantity: 1 }], reason: '越权赠酒', requestId: rid(),
  })
  assert.notEqual(denied.code, 0, '不在白名单内的商品不得通过 place-gift 赠送')
  const d2 = ok(await get(waiter, '/bar/order/get', { id: orderId }), '查单2')
  assert.equal(d2.batches.length, 1, 'place-gift 拦截回滚后不得残留孤儿批次')

  // 3) 赠送允许的 p1 但超额（2杯=200元 > 剩余100元）-> 拦截且回滚不留孤儿行
  const over = await post(waiter, '/bar/order/place-gift', {
    orderId, items: [{ productId: p1, quantity: 2 }], reason: '超额赠酒', requestId: rid(),
  })
  assert.notEqual(over.code, 0, '超额赠酒必须拦截')
  const d3 = ok(await get(waiter, '/bar/order/get', { id: orderId }), '查单3')
  assert.equal(d3.batches.length, 1, '超额回滚后不得残留孤儿未赠批次')

  // 4) 对已点单上的非白名单 p2 调 gift-item 改赠 -> 同样必须拦截
  ok(await post(waiter, '/bar/order/place', {
    orderId, items: [{ productId: p2, quantity: 1 }], requestId: rid(),
  }), '正常点1瓶p2')
  const d4 = ok(await get(waiter, '/bar/order/get', { id: orderId }), '查单4')
  const p2Item = d4.batches.flatMap((b) => b.items).find((i) => i.productId === p2)
  const deniedGiftExisting = await post(waiter, '/bar/order/gift-item', {
    itemId: p2Item.id, quantity: 1, reason: '改赠非白名单酒', requestId: rid(),
  })
  assert.notEqual(deniedGiftExisting.code, 0, 'gift-item 对非白名单酒也必须拦截')

  // 5) 恢复全店可赠（productIds: null），并切到店主不限额验证
  ok(await post(A, '/bar/staff/position-gift-products', { id: waiter.positionId, productIds: null }), '恢复全店可赠')
  const meWaiter2 = ok(await get(waiter, '/bar/shop/me'), '恢复后再查/me')
  assert.equal(meWaiter2.perms.giftProductIds, null, '恢复全店可赠后 giftProductIds 应为 null')
})

test('#7 已核销团购券套餐退品审批通过后自动冲退团购券并退套餐，桌台可正常清台', async () => {
  const t = nextTable()
  const orderId = ok(await post(waiter, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台G2')

  // 扫码核销团购套餐（99元）
  ok(await post(waiter, '/bar/order/groupon-scan-verify', {
    orderId, code: 'MT202612150007', grouponId, requestId: rid(),
  }), '扫码核销团购套餐')

  const det1 = ok(await get(waiter, '/bar/order/get', { id: orderId }), '核销后查单')
  const setItem = det1.batches.flatMap((b) => b.items).find((i) => i.kind === 1)
  assert.ok(setItem, '应存在团购套餐行')
  assert.equal(setItem.couponCount, 1, '应有 1 张在用团购券')

  // 提交退品审批
  const sub = ok(await post(waiter, '/bar/order/void-submit', {
    itemId: setItem.id, quantity: 1, reason: '客人选错团购套餐', requestId: rid(),
  }), '提交团购套餐退品审批')
  assert.equal(sub.mode, 'pending')

  // 店长审批同意 -> 同一事务自动冲退团购券 + 退掉套餐与子杯
  ok(await post(mgr, '/bar/order/void-approve', {
    requestId: sub.requestId, approve: true,
  }), '店长同意团购套餐退品')

  const det2 = ok(await get(mgr, '/bar/order/get', { id: orderId }), '审批后查单')
  const setAfter = det2.batches.flatMap((b) => b.items).find((i) => i.id === setItem.id)
  assert.equal(setAfter.voidQuantity, 1, '套餐行应已退 1 份')
  assert.equal(setAfter.couponCount, 0, '在用团购券应已自动冲退归 0')

  const payInfo = ok(await get(mgr, '/bar/pay/info', { orderId }), '查账单')
  assert.equal(payInfo.payable, 0, '退完后应收应为 0')
  assert.equal(payInfo.paid, 0, '自动冲退团购券后净实收应为 0，无待退挂账')
  assert.equal(payInfo.refunded, 9900, '应记录 99 元团购券冲退流水')

  // 应可直接结清清台（不再被「有券不能退 / 有待退金额」卡死）
  ok(await post(mgr, '/bar/pay/settle', { orderId, clearTable: true }), '退券后正常清台')
})
