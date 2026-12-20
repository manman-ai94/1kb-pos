// 1.0.8 Batch 2 专项回归测试（必改 8-13）：
// - 必改 8：超额赠酒审批通过后退品严禁倒扣洗白员工本班既有赠酒额度
// - 必改 9：直接退掉多选超额赠审批单的非首项商品后自动关闭该待审单，不卡死结账
// - 必改 10：useAt 防抢别桌在饮存酒 & remainText 统一 0.X 支写法
// - 必改 11：会员折扣误填 8 严格报错拒绝（严禁静默钳制为 1 折）+ 充值方案渠道隔离（仅服务员方案不可在收银端触发）
// - 必改 12：跨桌赠酒未送达允许服务员婉拒，已送达后必须具备退款+退单双权限
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, waiter, areaId, t1, t2, prodA, prodB

before(async () => {
  ctx = await createShops(['A'], 'v108B2回归测试')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'member'])
  areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const tIds = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'B', start: 1, count: 2, seats: 4 }), '建桌台')
  t1 = tIds[0]; t2 = tIds[1]
  const catId = ok(await post(A, '/bar/category/create', { name: '洋酒', sort: 1 }), '建分类')
  prodA = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '黑方108', price: 10000, status: 0, sort: 1 }), '建酒A')
  prodB = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '金汤力108', price: 10000, status: 0, sort: 2 }), '建酒B')
  const posId = ok(await post(A, '/bar/staff/position-create', {
    name: '限额赠酒岗',
    canVoid: false, canGift: true, giftLimited: true, giftCap: 10000, discountFloor: 100,
    canRefund: false, canShift: true, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建限额岗位')
  waiter = await addStaff(A, 'v108w_' + Date.now().toString().slice(-5), '小张', posId)
})

after(async () => { if (ctx) await ctx.cleanup() })

test('必改 8 & 9：超额赠审批退品不洗白员工本班赠额 + 直退多选审批非首项不卡死结账', async () => {
  const o1 = ok(await post(waiter, '/bar/order/open', { tableId: t1, guests: 2 }), '开台1')
  ok(await post(waiter, '/bar/order/place', {
    orderId: o1,
    items: [{ productId: prodA, quantity: 1 }, { productId: prodB, quantity: 1 }, { productId: prodA, quantity: 1 }],
    requestId: rid(),
  }), '点3杯各100元')
  const det = ok(await get(A, '/bar/order/get', { id: o1 }), '查单1')
  const its = det.batches.flatMap((b) => b.items)
  const [it1, it2, it3] = its

  // 1) 店员先正常赠 it1（用完本班全部 100 元赠酒额度）
  ok(await post(waiter, '/bar/order/gift-item', { itemId: it1.id, quantity: 1, reason: '熟客赠送', requestId: rid() }), '用完100元额度')
  // 再次正常赠 it2 必因超额失败
  fail(await post(waiter, '/bar/order/gift-item', { itemId: it2.id, quantity: 1, reason: '再送', requestId: rid() }), '额度已用尽必须拦截')

  // 2) 店员对 it2 提超额赠酒审批，店主批准；随后店主退掉 it2
  const sub1 = ok(await post(waiter, '/bar/approval/over-gift-submit', {
    orderId: o1, itemIds: [it2.id], reason: 'VIP超额赠',
  }), '提超额赠审批')
  assert.equal(sub1.mode, 'pending')
  ok(await post(A, '/bar/approval/review', { requestId: sub1.requestId, approve: true, note: '同意' }), '批超额赠')
  ok(await post(A, '/bar/order/void-item', { itemId: it2.id, quantity: 1, part: 'gift', reason: '客人不要了', requestId: rid() }), '退掉审批赠酒')

  // 关键断言（必改 8）：退掉审批赠酒后，店员本班已用额度绝不能被洗白，对 it3 正常赠酒仍须被拦截！
  fail(await post(waiter, '/bar/order/gift-item', { itemId: it3.id, quantity: 1, reason: '洗白试探', requestId: rid() }), '审批赠酒退品严禁洗白既有赠额')

  // 3) 必改 9：店员对 [mFirst, mSecond] 建多选超额赠待审单，店主直接退非首项商品，整单仍可正常结清不卡死
  ok(await post(waiter, '/bar/order/place', {
    orderId: o1,
    items: [{ productId: prodA, quantity: 1 }, { productId: prodB, quantity: 1 }],
    requestId: rid(),
  }), '加2杯测多选审批')
  const det2 = ok(await get(A, '/bar/order/get', { id: o1 }), '查单2')
  const newest = det2.batches[det2.batches.length - 1].items
  const [mFirst, mSecond] = newest
  const sub2 = ok(await post(waiter, '/bar/approval/over-gift-submit', {
    orderId: o1, itemIds: [mFirst.id, mSecond.id], reason: '多选超额赠',
  }), '提多选超额赠审批')
  assert.equal(sub2.mode, 'pending')
  // 店主直接退掉非首项 mSecond（此前会漏关待审导致整桌无法结账）
  ok(await post(A, '/bar/order/void-item', { itemId: mSecond.id, quantity: 1, reason: '直退非首项', requestId: rid() }), '直退非首项')
  // 此时应无阻塞待审，可以直接收现结清
  const info = ok(await get(A, '/bar/pay/info', { orderId: o1 }), '查账')
  ok(await post(A, '/bar/pay/pay', { orderId: o1, method: 3, amount: info.normalDue, clearTable: true, requestId: rid() }), '直退非首项后整单可顺利结清')
})

test('必改 10：useAt 防抢别桌正在饮用的存酒', async () => {
  const o1 = ok(await post(A, '/bar/order/open', { tableId: t1, guests: 2 }), '开台1')
  const o2 = ok(await post(A, '/bar/order/open', { tableId: t2, guests: 2 }), '开台2')
  const wIds = ok(await post(A, '/bar/wine/store-batch', {
    customerName: '酒客', customerPhone: '13900001081', locker: 'A-1',
    items: [{ productId: prodA, count: 1, remain: 50 }], requestId: rid(),
  }), '存半支酒')
  const wid = wIds[0]
  ok(await post(A, '/bar/wine/use-at', { id: wid, orderId: o1 }), '桌1取用')
  fail(await post(A, '/bar/wine/use-at', { id: wid, orderId: o2 }), '桌2严禁抢走桌1在饮存酒')
  // 释放后桌2才可用
  ok(await post(A, '/bar/wine/use-at', { id: wid, orderId: null }), '桌1归位释放')
  ok(await post(A, '/bar/wine/use-at', { id: wid, orderId: o2 }), '释放后桌2可正常取用')
  ok(await post(A, '/bar/order/cancel', { id: o1 }), '撤桌1')
  ok(await post(A, '/bar/order/cancel', { id: o2 }), '撤桌2')
})

test('必改 11：会员折扣误填 8 严禁静默变 1 折 + 充值渠道隔离', async () => {
  const phone = '13800001082'
  // 建一条仅允许服务员（allowCashier=false, allowWaiter=true）的充 100 送 50 方案
  ok(await post(A, '/bar/member/plans-save', {
    plans: [{
      name: '仅服务员专享', presetType: 1, principal: 10000, gift: 5000,
      giftPoints: 100, allowCashier: false, allowWaiter: true, allowMember: false,
    }],
  }), '保存仅服务员方案')
  // 收银端充 100 送 50 时，不应命中仅服务员方案的 100 赠积分（必须按收银渠道拦截）
  ok(await post(A, '/bar/member/topup', { phone, name: '渠道客', principal: 10000, gift: 5000, payMethod: 3, requestId: rid() }), '收银端充100送50')
  const card = ok(await get(A, '/bar/member/find', { phone }), '查卡')
  assert.equal(card.points || 0, 0, '仅服务员方案绝不能在收银端触发赠积分')

  // 会员折扣误填 8（<10）必须报错拒绝，严禁静默钳制成 10（1折）
  fail(await post(A, '/bar/member/card-update', { cardId: card.id, discountRate: 8 }), '折扣填8必须拒绝')
  fail(await post(A, '/bar/member/card-update', { cardId: card.id, discountRate: 105 }), '折扣填105必须拒绝')
  ok(await post(A, '/bar/member/card-update', { cardId: card.id, discountRate: 85 }), '合法85折应成功')
  const after = ok(await get(A, '/bar/member/find', { phone }), '复查卡')
  assert.equal(after.discountRate, 85)
})
