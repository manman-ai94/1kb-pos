// 0.9.0 Phase 1（2026-12-15）：
// #1 撤销的充值订单保留在 today-topups 返回并带 undone=true（前端灰化划杠且不计入充值汇总）；
// #2 赠送的商品退品走审批流（审 → 同意 → voidGiftQuantity 递增，保留在赠送页签灰化划杠）并自动退回本班赠送额度。
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid } from './lib.mjs'

let ctx, A, waiter
const tables = []
let p1
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const nextTable = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }

before(async () => {
  ctx = await createShops(['A'], 'v90-Phase1')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['member'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 6, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'P' + (i + 1) }))
  const catId = ok(await post(A, '/bar/category/create', { name: '特调' }), '建分类')
  p1 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '桂花尼格罗尼', price: 10000 }), '酒1-100元')
  waiter = await addStaff(A, '营销阿杰', { canCash: true, canGift: true, giftCap: 20000 })
})
after(async () => { await ctx.cleanup() })

test('#1 撤销的充值单在 today-topups 保留并返回 undone=true', async () => {
  const txnId = ok(await post(A, '/bar/member/topup', {
    phone: '13988881111', name: '林先生', principal: 50000, gift: 5000,
    payMethod: 1, tableNo: 'P1', requestId: rid(),
  }), 'P1 充值 500')

  const beforeUndo = ok(await get(A, '/bar/member/today-topups', { tableNo: 'P1' }), '查充值前')
  assert.equal(beforeUndo.length, 1)
  assert.equal(beforeUndo[0].undone, false)

  ok(await post(A, '/bar/member/topup-undo', { txnId, reason: '充错了', requestId: rid() }), '撤销充值')
  const afterUndo = ok(await get(A, '/bar/member/today-topups', { tableNo: 'P1' }), '查撤销后')
  assert.equal(afterUndo.length, 1, '撤销充值单必须保留留痕')
  assert.equal(afterUndo[0].id, txnId)
  assert.equal(afterUndo[0].undone, true, '必须标 undone=true 供前端灰杠展示')
})

test('#2 赠品退品走审批：同意后 voidGiftQuantity=1 留在赠送页签灰杠，且自动退回员工本班赠送额度', async () => {
  const t = nextTable()
  const orderId = ok(await post(waiter, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(waiter, '/bar/order/place', { orderId, items: [{ productId: p1, quantity: 2 }], requestId: rid() }), '点2杯共200')
  const d1 = ok(await get(waiter, '/bar/order/get', { id: orderId }), '查单1')
  const item = d1.batches[0].items[0]

  // 员工赠送 1 杯（消耗 100 元额度，200 额度剩 100）
  ok(await post(waiter, '/bar/order/gift-item', { itemId: item.id, quantity: 1, reason: '熟客招待', requestId: rid() }), '赠送1杯')
  const q1 = ok(await get(waiter, '/bar/order/gift-quota'), '查赠送后额度')
  assert.equal(q1.used, 10000, '已用赠送额度 100 元')
  assert.equal(q1.left, 10000, '剩余赠送额度 100 元')

  // 申请退掉赠送的 1 杯（part='gift'）-> 落审 pending
  const sub = ok(await post(waiter, '/bar/order/void-submit', {
    itemId: item.id, quantity: 1, part: 'gift', reason: '客人不要赠饮了', requestId: rid(),
  }), '提交退赠品审批')
  assert.equal(sub.mode, 'pending')

  // 老板审核同意
  ok(await post(A, '/bar/order/void-approve', { requestId: sub.requestId, approve: true }), '老板审核同意退赠品')

  const d2 = ok(await get(A, '/bar/order/get', { id: orderId }), '查单2')
  const refreshed = d2.batches[0].items[0]
  assert.equal(refreshed.giftQuantity, 0, '有效赠品份数归 0')
  assert.equal(refreshed.voidQuantity, 1, '总退品份数为 1')
  assert.equal(refreshed.voidGiftQuantity, 1, 'voidGiftQuantity 必须记为 1，确保留在赠送页签灰杠')
  assert.equal(refreshed.amount, 10000, '剩余 1 杯正价消费 100 元不受影响')

  // 员工本班赠送额度必须自动退回
  const q2 = ok(await get(waiter, '/bar/order/gift-quota'), '查退赠品后额度')
  assert.equal(q2.used, 0, '退掉赠品后已用赠送额度自动退回至 0')
  assert.equal(q2.left, 20000, '剩余赠送额度自动恢复满额 200 元')
})
