// 0.8.0 Phase 4（2026-12-14）：
// #13 点账单金额分别付款支持会员卡扣款（全额标「会员卡已付」+ 自定义部分扣款留余款继续付）；
// #14 门店开关「付款后自动清台」默认关闭（false），店主可切换、非店主无权改、/bar/shop/me 与 /setting 如实回显。
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid } from './lib.mjs'

let ctx, A, waiter
const tables = []
let p1, p2
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const nextTable = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }

before(async () => {
  ctx = await createShops(['A'], 'v80-Phase4')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['member'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'M', start: 1, count: 8, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'M' + (i + 1) }))
  const catId = ok(await post(A, '/bar/category/create', { name: '特调' }), '建分类')
  p1 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '桂花尼格罗尼', price: 10000 }), '酒1-100元')
  p2 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '烟熏教父', price: 20000 }), '酒2-200元')
  waiter = await addStaff(A, '普通店员', { canCash: true })
})
after(async () => { await ctx.cleanup() })

test('#13 按单会员卡全额扣款：标 paidMark=true 与 paidMethod=card，且不默认清台保留在座', async () => {
  const t = nextTable()
  const phone = '13911112222'
  ok(await post(A, '/bar/member/topup', { phone, name: '张总', principal: 50000, gift: 0, payMethod: 1, requestId: rid() }), '充值500')
  const card = ok(await get(A, '/bar/member/find', { phone }), '查卡')

  const orderId = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId, items: [{ productId: p1, quantity: 1 }], requestId: rid() }), '第1单100')
  ok(await post(A, '/bar/order/place', { orderId, items: [{ productId: p2, quantity: 1 }], requestId: rid() }), '第2单200')
  const d1 = ok(await get(A, '/bar/order/get', { id: orderId }), '查单1')
  const item1 = d1.batches[0].items[0]

  // 发验证码并按第 1 单全额扣会员卡 100 元
  const sms = ok(await post(A, '/bar/member/sms-send', { phone, scene: 'member_pay' }), '发验证码')
  const reqId = rid()
  const payId = ok(await post(A, '/bar/member/pay', {
    orderId, cardId: card.id, amount: 10000, itemIds: [item1.id], smsCode: sms.mockCode, requireSms: true, requestId: reqId,
  }), '按单会员卡全额扣100')
  assert.ok(payId > 0)

  // 同 requestId 重试应原样幂等返回，不重复扣款
  const retryId = ok(await post(A, '/bar/member/pay', {
    orderId, cardId: card.id, amount: 10000, itemIds: [item1.id], smsCode: sms.mockCode, requireSms: true, requestId: reqId,
  }), '幂等重试')
  assert.equal(retryId, payId)

  const d2 = ok(await get(A, '/bar/order/get', { id: orderId }), '查单2')
  assert.equal(d2.status, 0, '单笔扣完不默认清台，订单仍在座')
  const refreshedItem1 = d2.batches[0].items[0]
  assert.equal(refreshedItem1.paidMark, true, '第1单商品必须标 paidMark=true')
  assert.equal(refreshedItem1.paidMethod, 'card', '第1单商品必须回显会员卡渠道 card')
  assert.equal(d2.batches[1].items[0].paidMark, false, '第2单仍未付')

  const cardAfter = ok(await get(A, '/bar/member/find', { phone }), '查卡余额')
  assert.equal(cardAfter.balance, 40000, '卡余额精确扣掉 100 元')
})

test('#13 按单会员卡自定义部分扣款：先扣部分金额，余款用现金结清后整单标已付且留桌', async () => {
  const t = nextTable()
  const phone = '13911113333'
  ok(await post(A, '/bar/member/topup', { phone, name: '李总', principal: 50000, gift: 0, payMethod: 1, requestId: rid() }), '充值500')
  const card = ok(await get(A, '/bar/member/find', { phone }), '查卡')

  const orderId = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId, items: [{ productId: p2, quantity: 1 }], requestId: rid() }), '点200')
  const d1 = ok(await get(A, '/bar/order/get', { id: orderId }), '查单1')
  const item = d1.batches[0].items[0]

  // 超额扣款应被拦截
  const smsBad = ok(await post(A, '/bar/member/sms-send', { phone, scene: 'member_pay' }), '发验证码0')
  const over = await post(A, '/bar/member/pay', {
    orderId, cardId: card.id, amount: 25000, itemIds: [item.id], smsCode: smsBad.mockCode, requireSms: true, requestId: rid(),
  })
  assert.notEqual(over.code, 0, '超出待付金额必须拦截')

  // 自定义只扣 80 元（总待付 200 元）
  const sms1 = ok(await post(A, '/bar/member/sms-send', { phone, scene: 'member_pay' }), '发验证码1')
  ok(await post(A, '/bar/member/pay', {
    orderId, cardId: card.id, amount: 8000, itemIds: [item.id], smsCode: sms1.mockCode, requireSms: true, requestId: rid(),
  }), '自定义扣卡80元')

  const info1 = ok(await get(A, '/bar/pay/info', { orderId }), '查账1')
  assert.equal(info1.normalDue, 12000, '扣完 80 后还差 120 元')
  const d2 = ok(await get(A, '/bar/order/get', { id: orderId }), '查单2')
  assert.equal(d2.batches[0].items[0].paidMark, false, '部分扣款时商品尚未全额付清')

  // 余款 120 元用现金按单结清（保留在座）
  ok(await post(A, '/bar/pay/pay-items', { orderId, method: 3, itemIds: [item.id], requestId: rid() }), '余款120现金付清')
  const info2 = ok(await get(A, '/bar/pay/info', { orderId }), '查账2')
  assert.equal(info2.normalDue, 0, '余款付清后 normalDue 归 0')
  assert.equal(info2.status, 0, '订单保留在座未自动清台')

  const cardAfter = ok(await get(A, '/bar/member/find', { phone }), '查卡余额')
  assert.equal(cardAfter.balance, 42000, '会员卡只扣了自定义的 80 元')
})

test('#14 门店开关 autoClearAfterPay：默认关闭、店主可切换、非店主拒绝', async () => {
  const me0 = ok(await get(A, '/bar/shop/me'), '查me默认')
  assert.equal(me0.autoClearAfterPay, false, '默认必须关闭自动清台')
  const set0 = ok(await get(A, '/bar/shop/setting'), '查setting默认')
  assert.equal(set0.autoClearAfterPay, false)

  // 普通店员无权修改
  const denied = await post(waiter, '/bar/shop/auto-clear-save', { autoClearAfterPay: true })
  assert.notEqual(denied.code, 0, '非店主不得修改自动清台开关')

  // 店主开启
  ok(await post(A, '/bar/shop/auto-clear-save', { autoClearAfterPay: true }), '店主开启自动清台')
  const me1 = ok(await get(A, '/bar/shop/me'), '查me开启后')
  assert.equal(me1.autoClearAfterPay, true)

  // 店主恢复关闭
  ok(await post(A, '/bar/shop/auto-clear-save', { autoClearAfterPay: false }), '店主关闭自动清台')
  const me2 = ok(await get(A, '/bar/shop/me'), '查me关闭后')
  assert.equal(me2.autoClearAfterPay, false)
})
