// 0.8.0 Phase 2（2026-12-14）：
// #5 退品统一审批流（含老板）→ 审核同意不自动退款产生待退金额 → 组合结账手动分渠道原路退款 → 正常清台/撤台；
// #4 充值撤销（余额足够可撤、不足拦截）；
// #11 批量多选酒水入柜（默认整支）。
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid } from './lib.mjs'

let ctx, A, cashier, waiter
const tables = []
let p1, p2
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const nextTable = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }

before(async () => {
  ctx = await createShops(['A'], 'v80-Phase2')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'wine'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'Q', start: 1, count: 10, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'Q' + (i + 1) }))
  const catId = ok(await post(A, '/bar/category/create', { name: '洋酒' }), '建分类')
  p1 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '尊尼获加黑牌', price: 10000 }), '酒1-100元')
  p2 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '麦卡伦12年', price: 20000 }), '酒2-200元')
  cashier = await addStaff(A, '收银店长', { canCash: true, canRefund: true, canVoid: true, canShift: true })
  waiter = await addStaff(A, '普通服务员', {})
})
after(async () => { await ctx.cleanup() })

test('#5 老板自己点退品也须走「退品→审→同意→手动分渠道原路退款→清台」完整闭环', async () => {
  const t = nextTable()
  const orderId = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId, items: [{ productId: p1, quantity: 1 }, { productId: p2, quantity: 1 }], requestId: rid() }), '点2瓶共300')
  const d1 = ok(await get(A, '/bar/order/get', { id: orderId }), '查单1')
  const item1 = d1.batches[0].items.find((x) => x.productId === p1)
  const item2 = d1.batches[0].items.find((x) => x.productId === p2)

  // 组合按单付款：现金 100 + 微信 200（全部标已付，桌仍在座）
  const mix = ok(await post(A, '/bar/pay/pay-items-mixed', {
    orderId, itemIds: [item1.id, item2.id], cashAmount: 10000, otherMethod: 1, requestId: rid(),
  }), '组合支付300')
  ok(await post(A, '/bar/pay/fake-confirm', { id: mix.scanPaymentId, method: 1 }), '模拟微信到账')

  // 老板自己提交退品（麦卡伦200元）-> 必须落 pending（标「审」），不能直接退掉
  const sub = ok(await post(A, '/bar/order/void-submit', {
    itemId: item2.id, quantity: 1, reason: '客人换酒', requestId: rid(),
  }), '老板提交退品')
  assert.equal(sub.mode, 'pending', '老板也须走退品审核流程')
  assert.ok(sub.requestId)

  // 老板审核同意 -> 商品标退，不自动退款，产生 overpaid = 20000
  ok(await post(A, '/bar/order/void-approve', { requestId: sub.requestId, approve: true }), '老板审核同意')
  const d2 = ok(await get(A, '/bar/order/get', { id: orderId }), '查单2')
  assert.equal(d2.overpaid, 20000, '审核同意后必须暴露待退金额 200 元')
  assert.equal(d2.batches[0].items.find((x) => x.id === item2.id).voidQuantity, 1)

  // 待退金额未退清时，清台必须拦截
  const blockedSettle = await post(A, '/bar/pay/settle', { orderId, clearTable: true })
  assert.notEqual(blockedSettle.code, 0, '存在待退金额不得清台')

  // 手动按组合渠道分别原路退款：现金退 50 元 + 微信退 150 元 = 200 元
  ok(await post(A, '/bar/pay/refund', { paymentId: mix.cashPaymentId, amount: 5000, reason: '退品退现金', requestId: rid() }), '退现金50')
  ok(await post(A, '/bar/pay/refund', { paymentId: mix.scanPaymentId, amount: 15000, reason: '退品退微信', requestId: rid() }), '退微信150')

  const d3 = ok(await get(A, '/bar/order/get', { id: orderId }), '查单3')
  assert.equal(d3.overpaid, 0, '分渠道退清后 overpaid 必须归 0')

  // 现在可正常清台
  ok(await post(A, '/bar/pay/settle', { orderId, clearTable: true }), '退清后顺利清台')
})

test('#5 全退并手动全额退款后，撤台清台畅通不卡死', async () => {
  const t = nextTable()
  const orderId = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId, items: [{ productId: p1, quantity: 1 }], requestId: rid() }), '点100')
  const d1 = ok(await get(A, '/bar/order/get', { id: orderId }), '查单')
  const item1 = d1.batches[0].items[0]
  const payId = ok(await post(A, '/bar/pay/pay-items', { orderId, method: 3, itemIds: [item1.id], requestId: rid() }), '现金付100')

  const sub = ok(await post(A, '/bar/order/void-submit', { itemId: item1.id, quantity: 1, reason: '点错了', requestId: rid() }), '提审')
  ok(await post(A, '/bar/order/void-approve', { requestId: sub.requestId, approve: true }), '同意')
  ok(await post(A, '/bar/pay/refund', { paymentId: payId, amount: 10000, reason: '原路退现金', requestId: rid() }), '退回100')
  ok(await post(A, '/bar/order/cancel', { id: orderId }), '全退全退钱后顺利撤台')
})

test('#4 充值余额足够可撤销，已消费余额不足拦截撤销', async () => {
  const t = nextTable()
  const phone = '13900139001'
  const txn1 = ok(await post(cashier, '/bar/member/topup', {
    phone, name: '测试会员', principal: 50000, gift: 5000, payMethod: 3, tableNo: t.no, requestId: rid(),
  }), '充值500送50')
  ok(await post(cashier, '/bar/member/topup-undo', { txnId: txn1, reason: '充错了', requestId: rid() }), '未消费允许撤销')
  const afterUndo = ok(await get(cashier, '/bar/member/find', { phone }), '查卡')
  assert.equal(afterUndo.balance, 0)

  // 再充 200 并消费 100，余额只剩 100 < 200，必须拦截撤销
  const txn2 = ok(await post(cashier, '/bar/member/topup', {
    phone, principal: 20000, gift: 0, payMethod: 1, tableNo: t.no, requestId: rid(),
  }), '再充200')
  const orderId = ok(await post(cashier, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(cashier, '/bar/order/place', { orderId, items: [{ productId: p1, quantity: 1 }], requestId: rid() }), '消费100')
  const sms = ok(await post(cashier, '/bar/member/sms-send', { scene: 'member_pay', phone }), '发码')
  ok(await post(cashier, '/bar/member/pay', { orderId, cardId: afterUndo.id, amount: 10000, smsCode: sms.mockCode, clearTable: true, requestId: rid() }), '扣卡100')
  const failUndo = await post(cashier, '/bar/member/topup-undo', { txnId: txn2, reason: '想撤', requestId: rid() })
  assert.notEqual(failUndo.code, 0, '余额不足时禁止撤销充值')
})

test('#11 批量存酒：从酒水单多选商品单事务入柜（默认整支）', async () => {
  const phone = '13800138999'
  const ids = ok(await post(waiter, '/bar/wine/store-batch', {
    customerPhone: phone,
    customerName: '林先生',
    items: [
      { productId: p1, count: 2 },
      { productId: p2, count: 1 },
    ],
    requestId: rid(),
  }), '批量存酒2款共3支')
  assert.equal(ids.length, 3, '应生成 3 条存酒记录')
  const list = ok(await get(A, '/bar/wine/list', { keyword: phone }), '查存酒')
  assert.equal(list.list.length, 3)
  assert.equal(list.list.every((w) => w.remain === 100), true, '默认整支 100%')
})
