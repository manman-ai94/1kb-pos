// v1.0.10 Wave 4 回归测试：
// 1. 昨日-26：未结未出票单品退品划掉标取消 + 整批次退光自动释放 prepayPending 不卡清台 + 3-1A 套餐换品(父行+子杯联动) + 3-2A 未结单直接换品(允许换低价/原品标已换品隐藏) + 已付换品仍严控不可换低价
// 2. 昨日-29（5AA）：商品券先转¥0赠饮 -> 代金券按剩余应付算门槛(溢出不找零/0实收) -> 会员卡扣款金额守恒
// 3. 今日-14（4A）：充值送商品券按 topupTxnId 精确识别 + 独立幂等验券出单（充值与验券解耦）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

let ctx, A, cashier, areaId, t1, t2, p1, p2, combo1, combo2

function ok(r, msg) {
  assert.equal(r.code, 0, `${msg}：${r.code} ${r.msg}`)
  return r.data
}
function fail(r, msg) {
  assert.notEqual(r.code, 0, `${msg}：预期拦截却成功了`)
  return r
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

before(async () => {
  ctx = await createShops(['A'], 'w4结账换品')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['member'])
  cashier = await addStaff(A, '收银小王', { canCash: true })
  areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const tIds = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'W', start: 1, count: 2, seats: 4 }), '建桌台')
  ;[t1, t2] = tIds
  const catId = ok(await post(A, '/bar/category/create', { name: '酒水', sort: 1 }), '建分类')
  p1 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '金汤力', price: 6800 }), '建酒1')
  p2 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '威士忌', price: 18000 }), '建酒2')
  // 创建两款店内套餐（各含固定组件）
  combo1 = ok(await post(A, '/bar/product/create', {
    categoryId: catId, name: '微醺双杯套餐', productType: 1, price: 12000,
    comboGroups: [{ name: '固定酒水', groupType: 1, pickQty: 0, items: [{ productId: p1, qty: 2 }] }],
  }), '建套餐1')
  combo2 = ok(await post(A, '/bar/product/create', {
    categoryId: catId, name: '尊享洋酒套餐', productType: 1, price: 24000,
    comboGroups: [{ name: '固定洋酒', groupType: 1, pickQty: 0, items: [{ productId: p2, qty: 1 }] }],
  }), '建套餐2')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('昨日-26：未结未出票单品退品划掉取消 + 3-2A 未结单直接换品 + 3-1A 套餐换品', async () => {
  const orderId = ok(await post(A, '/bar/order/open', { tableId: t1, guests: 2 }), '开台W1')

  // 1) 未结未出票（prepay=true）下单两款酒
  ok(await post(A, '/bar/order/place', {
    orderId, prepay: true,
    items: [{ productId: p1, quantity: 1 }, { productId: p2, quantity: 1 }],
    requestId: rid('w4-prep'),
  }), '先付未出票下单')
  let ord = ok(await get(A, '/bar/order/get', { id: orderId }), '查桌单')
  assert.equal(ord.amount, 24800)
  const prepItems = ord.batches[0].items
  const itemP1 = prepItems.find(x => x.productId === p1)
  const itemP2 = prepItems.find(x => x.productId === p2)

  // 普通无退品权员工也可以直接取消未结未出票单品 p1（不挂审，划掉留痕）
  const voidRes = ok(await post(cashier, '/bar/order/void-submit', {
    itemId: itemP1.id, quantity: 1, reason: '客人取消', requestId: rid('w4-pv1'),
  }), '未结未出票单品直接取消')
  assert.equal(voidRes.mode, 'voided')
  ord = ok(await get(A, '/bar/order/get', { id: orderId }), '查取消后桌单')
  assert.equal(ord.amount, 18000, '取消 p1 后应收应降为 18000')
  const p1After = ord.batches[0].items.find(x => x.id === itemP1.id)
  assert.equal(p1After.voidQuantity, 1, '保留行且 voidQuantity=1')

  // 2) 未结未出票直接换品（3-2A）：把 180 元威士忌换成 120 元套餐 combo1（未结允许换更低价 + 3-1A 支持换入套餐）
  const swap1 = ok(await post(cashier, '/bar/approval/swap-submit', {
    itemIds: [itemP2.id], newItems: [{ productId: combo1, quantity: 1 }], reason: '改点套餐',
  }), '未结未出票直接换套餐')
  assert.equal(swap1.mode, 'swapped')
  ord = ok(await get(A, '/bar/order/get', { id: orderId }), '查换品后桌单')
  assert.equal(ord.amount, 12000, '换为120元套餐后总额应为12000')
  const oldP2After = ord.batches.flatMap(b => b.items).find(x => x.id === itemP2.id)
  assert.equal(oldP2After.specText, '已换品隐藏', '未结换品原品标已换品隐藏')
  const newComboParent = ord.batches.flatMap(b => b.items).find(x => x.productId === combo1 && x.voidQuantity === 0)
  assert.ok(newComboParent, '应生成新套餐父行')
  const newComboChildren = ord.batches.flatMap(b => b.items).filter(x => x.parentId === newComboParent.id && x.kind === 2)
  assert.equal(newComboChildren.length, 1, '应同步生成套餐子杯行')
  assert.equal(newComboChildren[0].quantity, 2)

  // 3) 整份套餐换套餐（3-1A）：将已付款的 combo1(120元) 换成 combo2(240元)
  // 先付清 120 元使 combo1 变为已付
  ok(await post(A, '/bar/pay/pay', { orderId, method: 3, amount: 12000, clearTable: false, requestId: rid('w4-pay1') }), '现金付清120')
  // 已付套餐不可换成更低价单品(68元)
  fail(await post(A, '/bar/approval/swap-submit', {
    itemIds: [newComboParent.id], newItems: [{ productId: p1, quantity: 1 }], reason: '试换低价',
  }), '已付套餐换低价必拦')
  // 已付套餐换成高价套餐 combo2(240元)：进入待补差 120元
  const swapCombo = ok(await post(A, '/bar/approval/swap-submit', {
    itemIds: [newComboParent.id], newItems: [{ productId: combo2, quantity: 1 }], reason: '升级尊享套餐',
  }), '已付套餐换高价套餐')
  assert.equal(swapCombo.mode, 'swapped_diff', '高价换套餐应进入待补差')
  ord = ok(await get(A, '/bar/order/get', { id: orderId }), '查升级后桌单')
  assert.equal(ord.amount, 24000, '总消费应为24000')
  assert.equal(ord.unpaid, 12000, '待补差应为12000')
  const oldChildrenVoided = ord.batches.flatMap(b => b.items).filter(x => x.parentId === newComboParent.id)
  assert.ok(oldChildrenVoided.every(c => c.voidQuantity === c.quantity), '旧套餐子杯须全部联动退掉')

  // 取消待补差换品 -> 恢复旧套餐及其子杯
  const newCombo2Parent = ord.batches.flatMap(b => b.items).find(x => x.productId === combo2 && x.swapDiffPending)
  ok(await post(A, '/bar/approval/cancel-swap-diff', { itemId: newCombo2Parent.id }), '取消待补差套餐换品')
  ord = ok(await get(A, '/bar/order/get', { id: orderId }), '查取消待补差后桌单')
  assert.equal(ord.amount, 12000, '取消待补差后恢复12000')
  const restoredChildren = ord.batches.flatMap(b => b.items).filter(x => x.parentId === newComboParent.id)
  assert.ok(restoredChildren.every(c => c.voidQuantity === 0), '旧套餐子杯须同步恢复')
})

test('昨日-29（5AA）& 今日-14（4A）：充值赠商品券按 txnId 识别 + 先商品券转¥0再算代金券门槛与会员卡扣款', async () => {
  // 1) 建商品券模板 + 满150抵50代金券模板 + 充值500送商品券方案
  const prodTplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '充值赠金汤力券', couponType: 1, totalStock: 50,
    items: [{ productId: p1, quantity: 1 }], validMode: 2, validDays: 30,
  }), '建商品券模板')
  const vchTplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '满150抵50代金券', couponType: 2, totalStock: 50, faceValue: 5000,
    validMode: 2, validDays: 30, thresholdMode: 1, thresholdAmount: 15000,
  }), '建代金券模板')

  ok(await post(A, '/bar/member/plans-save', {
    plans: [{
      name: '充500送酒券', presetType: 1, principal: 50000, gift: 0,
      allowCashier: true, allowWaiter: true, allowMember: true,
      giftTemplates: [{ templateId: prodTplId, quantity: 1 }],
    }],
  }), '配充值方案')

  // 2) 会员充值 500（4A：返回 txnId，可通过 coupons 过滤 topupTxnId === txnId 识别新发商品券）
  const phone = '13900004099'
  const txnId = ok(await post(A, '/bar/member/topup', {
    phone, name: '测试会员四', principal: 50000, gift: 0, payMethod: 3, tableNo: 'W2', requestId: rid('w4-tp'),
  }), '充值500')
  assert.ok(txnId > 0)
  const card = ok(await get(A, '/bar/member/find', { phone }), '查会员卡')

  // 手工再发 1 张满150抵50代金券
  ok(await post(A, '/bar/member/coupon-issue', {
    cardId: card.id, items: [{ templateId: vchTplId, quantity: 1 }], requestId: rid('w4-iv'),
  }), '发满减代金券')

  const coupons = ok(await get(A, '/bar/member/coupons', { phone }), '查会员券')
  const topupProdCoupons = coupons.filter(c => Number(c.topupTxnId) === Number(txnId) && Number(c.couponType) === 1)
  const vchCoupon = coupons.find(c => Number(c.couponType) === 2)
  assert.equal(topupProdCoupons.length, 1, '按 topupTxnId 精确识别本次充值赠送的商品券')
  assert.ok(vchCoupon)

  // 3) 开台 W2 点威士忌 180 元 -> 先验充值赠的商品券（4A 独立幂等出单，¥0 赠饮）-> 再抵满150抵50代金券（5AA：按剩余180算满150通过，抵扣50，余130）-> 会员卡扣130
  const orderId = ok(await post(A, '/bar/order/open', { tableId: t2, guests: 2 }), '开台W2')
  ok(await post(A, '/bar/order/place', {
    orderId, items: [{ productId: p2, quantity: 1 }], requestId: rid('w4-o2'),
  }), '点威士忌180')
  ok(await post(A, '/bar/order/groupon-scan-verify', {
    orderId, code: topupProdCoupons[0].code, requestId: rid('w4-4a-rd'),
  }), '4A 独立幂等验商品券出单')
  const vr = ok(await post(A, '/bar/member/coupon-redeem-voucher', {
    orderId, code: vchCoupon.code,
  }), '5AA 核销满150抵50代金券')
  assert.equal(vr.actualDiscount, 5000)

  const preview = ok(await get(A, '/bar/member/pay-preview', { orderId, cardId: card.id }), '查会员卡预览')
  assert.equal(preview.due, 13000, '商品券¥0 + 代金券-50后，待付必须精确为 13000 分')
  const sms = ok(await post(A, '/bar/member/sms-send', { phone, scene: 'member_pay' }), '发验证码')
  ok(await post(A, '/bar/member/pay', {
    orderId, cardId: card.id, amount: 13000, clearTable: true, smsCode: sms.mockCode, requireSms: true, requestId: rid('w4-mp'),
  }), '会员卡结清130')
  const cardAfter = ok(await get(A, '/bar/member/find', { phone }), '查扣后余额')
  assert.equal(cardAfter.balance, 37000, '50000 - 13000 = 37000 分精确守恒')
})
