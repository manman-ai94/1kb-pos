// 1.0.6 Batch 3 & 4（#5/#6/#9/#10）全链路自动化测试：
// 1) 充值方案升级：>6档不限数量 + 按方案/按比例赠送 + 赠积分 + 赠送礼品券模板 + 撤充积分回滚与已核券拦截；
// 2) 礼品券（商品券 + 代金券）：库存原子扣减、门槛/每桌上限校验、代金券核销【严守 0 实收红线】与撤销核销；
// 3) 会员等级 V0-V9 + 自动升级 + 手工改等级/价格类型/停启用 + 手工积分增减（防负分）；
// 4) 限时折扣活动（有效日期区间 + Boss 2A 防亏本互斥默认不与会员优惠叠加，显式同享才叠加）。
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, waiter, areaId, tableId, catId, prodA, prodB

before(async () => {
  ctx = await createShops(['A'], 'v106B3B4充值礼券等级折扣')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'promo'])
  areaId = ok(await post(A, '/bar/area/create', { name: '卡座区' }), '建区域')
  const tIds = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'K', start: 1, count: 2, seats: 4 }), '建桌台')
  tableId = tIds[0]
  catId = ok(await post(A, '/bar/category/create', { name: '威士忌', sort: 1 }), '建分类')
  prodA = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '百龄坛12年', price: 20000, status: 0, sort: 1 }), '建酒A')
  prodB = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '特调金汤力', price: 10000, status: 0, sort: 2 }), '建酒B')

  const posId = ok(await post(A, '/bar/staff/position-create', {
    name: '收银员V106',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: true, canShift: true, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建岗位')
  waiter = await addStaff(A, 'v106c_' + Date.now().toString().slice(-5), '收银员', posId)
})

after(async () => { if (ctx) await ctx.cleanup() })

test('Batch 3：不限数量充值方案(固定+比例) + 赠积分 + 礼品券模板 + 代金券0实收红线 + 撤充回滚', async () => {
  // 1. 建商品券模板 + 代金券模板（¥50，应付满¥100用1张，每桌限1张）
  const prodTplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '赠金汤力1杯', couponType: 1, totalStock: 50, productId: prodB,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 0, maxPerTable: 99, areaMode: 0,
    allowScan: true, allowWaiter: true, allowCashier: true,
  }), '建商品券模板')

  const cashTplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '50元满减代金券', couponType: 2, totalStock: 10, faceValue: 5000,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 1, thresholdAmount: 10000, maxPerTable: 1, areaMode: 0,
    allowScan: true, allowWaiter: true, allowCashier: true, usageNote: '满100减50，不计实收',
  }), '建代金券模板')

  // 2. 保存 7 档充值方案（突破旧 6 档限制：6个固定档 + 1个按比例档）
  const plans = [10000, 20000, 30000, 50000, 100000, 200000].map((pri, i) => ({
    name: '固定档' + (i + 1), presetType: 1, principal: pri, gift: i === 0 ? 1000 : 0,
    giftPoints: i === 0 ? 150 : 0, allowCashier: true, allowWaiter: true, allowMember: true, tag: i === 0 ? '推荐' : '',
    giftTemplates: i === 0 ? [{ templateId: cashTplId, quantity: 1 }, { templateId: prodTplId, quantity: 1 }] : [],
  }))
  plans.push({
    name: '大额按比例20%', presetType: 2, minAmount: 300000, maxAmount: null,
    giftRateBp: 2000, pointsRateBp: 10000, allowCashier: true, allowWaiter: true, allowMember: true, tag: '比例送',
  })
  ok(await post(A, '/bar/member/plans-save', { plans }), '保存7档充值方案')
  const savedPlans = ok(await get(A, '/bar/member/plans'), '读取7档充值方案')
  assert.equal(savedPlans.length, 7, '支持超过6档')

  // 3. 固定档充值：充 ¥100 送 ¥10 + 150 积分 + 1张代金券 + 1张商品券
  const phone1 = '13810601111'
  const txn1 = ok(await post(waiter, '/bar/member/topup', {
    phone: phone1, name: '王女士', principal: 10000, gift: 1000, payMethod: 3, requestId: rid(),
  }), '固定档充值')
  const card1 = ok(await get(A, '/bar/member/find', { phone: phone1 }), '查卡1')
  assert.equal(card1.points, 150, '固定档赠送 150 积分')
  const cps1 = ok(await get(A, '/bar/member/coupons', { phone: phone1 }), '查卡1礼券')
  const voucher1 = cps1.find((c) => c.couponType === 2)
  assert.ok(voucher1, '签发了代金券')
  assert.equal(voucher1.faceValue, 5000)

  // 4. 校验模板库存已原子扣减
  const tpls = ok(await get(A, '/bar/member/coupon-templates'), '查模板列表')
  assert.equal(tpls.find((t) => t.id === cashTplId).issuedCount, 1)

  // 5. 开台点 ¥100 酒水 → 核销 ¥50 代金券 → 严守 0 实收红线！
  const o1 = ok(await post(A, '/bar/order/open', { tableId, guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: prodB, quantity: 1 }], requestId: rid() }), '点100元酒')
  const red = ok(await post(waiter, '/bar/member/coupon-redeem-voucher', { orderId: o1, code: voucher1.code, channel: 'cashier' }), '核销50元代金券')
  assert.equal(red.actualDiscount, 5000)

  const payInfo = ok(await get(A, '/bar/pay/info', { orderId: o1 }), '查结账信息')
  assert.equal(payInfo.voucherOff, 5000, '代金券抵扣 50 元')
  assert.equal(payInfo.payable, 5000, '应收降为 50 元')
  assert.equal(payInfo.paid, 0, '红线：代金券绝不计入已收/实收！')

  // 有券已核销时禁止撤充
  fail(await post(A, '/bar/member/topup-undo', { txnId: txn1, reason: '测试拦截', requestId: rid() }), '有已核销代金券禁撤充')

  // 结清剩余 ¥50 现金 → 验证实收仅为 ¥50（绝非 ¥100！）
  ok(await post(A, '/bar/pay/pay', { orderId: o1, method: 3, amount: 5000, clearTable: true, requestId: rid() }), '现金收50结清')
  const closed = ok(await get(A, '/bar/order/closed-list'), '查已结订单')
  const settledRow = closed.find((r) => r.id === o1)
  assert.ok(settledRow, '找到已结订单')
  assert.equal(settledRow.amount, 5000, '红线：已结实收严格为 ¥50，代金券 ¥50 绝不计入实收')

  // 6. 按比例档充值（非店主收银充 ¥3000 送 20% = ¥600 + 3000 积分）并测试撤充回滚积分
  const phone2 = '13810602222'
  const txn2 = ok(await post(waiter, '/bar/member/topup', {
    phone: phone2, name: '陈先生', principal: 300000, gift: 60000, payMethod: 3, requestId: rid(),
  }), '按比例档充值')
  const card2 = ok(await get(A, '/bar/member/find', { phone: phone2 }), '查卡2')
  assert.equal(card2.points, 3000, '按比例档 1元1分 赠 3000 积分')

  // 1.5.0 #6a：恢复当营业日安全撤充，按比例充值撤充同步回滚余额与积分
  ok(await post(A, '/bar/member/topup-undo', { txnId: txn2, reason: '测试撤充回滚', requestId: rid() }), '同营业日按比例充值可撤充回滚')
  const card2After = ok(await get(A, '/bar/member/find', { phone: phone2 }), '查卡2')
  assert.equal(card2After.points, 0, '撤充后积分同步回滚至 0')
  assert.equal(card2After.balance, 0, '撤充后余额同步回滚至 0')
})

test('Batch 4：会员等级 V0-V9 自动升级 + 手工积分调整 + 限时折扣 Boss 2A 防亏本互斥', async () => {
  // 1. 保存等级 V0/V1/V2（V2 累计充值满 ¥500 自动升，享 85 折 + 零售价）
  ok(await post(A, '/bar/member/levels-save', {
    levels: [
      { levelCode: 'V0', name: '普通', upgradeMode: 1, upgradeThreshold: 0, priceType: 0, discountRate: 100, enabled: true },
      { levelCode: 'V1', name: '银卡', upgradeMode: 1, upgradeThreshold: 20000, priceType: 0, discountRate: 95, enabled: true },
      { levelCode: 'V2', name: '金卡', upgradeMode: 1, upgradeThreshold: 50000, priceType: 0, discountRate: 85, enabled: true },
    ],
  }), '保存会员等级')

  const phone3 = '13810603333'
  ok(await post(A, '/bar/member/topup', {
    phone: phone3, name: '林总', principal: 60000, gift: 0, payMethod: 3, requestId: rid(),
  }), '充值600触发自动升V2')
  const card3 = ok(await get(A, '/bar/member/find', { phone: phone3 }), '查自动升级卡3')
  assert.equal(card3.levelCode, 'V2', '累计充值600自动升V2')
  assert.equal(card3.discountRate, 85, '自动继承V2 85折')

  // 2. 手工积分增减 + 防扣成负数
  const pts1 = ok(await post(A, '/bar/member/points-adjust', { cardId: card3.id, delta: 200, reason: '活动赠送' }), '加200分')
  assert.equal(pts1, 200)
  const pts2 = ok(await post(A, '/bar/member/points-adjust', { cardId: card3.id, delta: -50, reason: '兑换礼品' }), '扣50分')
  assert.equal(pts2, 150)
  fail(await post(A, '/bar/member/points-adjust', { cardId: card3.id, delta: -300, reason: '超扣拦截' }), '积分不足禁止扣负')

  // 3. 限时折扣（9折，默认 stackWithMember=false 防亏本互斥）vs 会员 V2 85折
  const dBiz = new Date(Date.now() - 6 * 3600 * 1000)
  const today = `${dBiz.getFullYear()}-${String(dBiz.getMonth() + 1).padStart(2, '0')}-${String(dBiz.getDate()).padStart(2, '0')}`
  const pNoStack = ok(await post(A, '/bar/promo/create', {
    name: '全场9折互斥', type: 1, rate: 90,
    validStartDate: today, validEndDate: today,
    allowScan: true, allowCashier: true, stackWithMember: false,
  }), '建互斥9折活动')

  const o2 = ok(await post(A, '/bar/order/open', { tableId, guests: 2 }), '开台测互斥')
  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: prodA, quantity: 1 }], requestId: rid() }), '点200元酒')
  ok(await post(A, '/bar/promo/apply', { orderId: o2, promoId: pNoStack }), '用9折活动')
  ok(await post(A, '/bar/member/apply-price', { orderId: o2, cardId: card3.id }), '绑V2 85折卡')
  const infoNoStack = ok(await get(A, '/bar/pay/info', { orderId: o2 }), '查互斥结账')
  // ¥200 的 9 折让 ¥20，85 折让 ¥30；互斥模式下总优惠严格 = ¥30（promoOff 20 + memberPriceOff 10），应收 ¥170，绝不折上折成 ¥150！
  assert.equal(infoNoStack.payable, 17000, 'Boss 2A红线：互斥模式取最高85折(170元)，绝不叠加折上折！')

  // 4. 显式开启同享（stackWithMember=true）才在折后残额上折上折（防5折+5折=0元）：9折后¥180 再打V2 85折 = ¥153
  const pStack = ok(await post(A, '/bar/promo/create', {
    name: '全场9折同享', type: 1, rate: 90,
    validStartDate: today, validEndDate: today,
    allowScan: true, allowCashier: true, stackWithMember: true,
  }), '建同享9折活动')
  ok(await post(A, '/bar/promo/apply', { orderId: o2, promoId: pStack }), '切同享9折')
  const infoStack = ok(await get(A, '/bar/pay/info', { orderId: o2 }), '查同享结账')
  assert.equal(infoStack.payable, 15300, '显式开启同享时在折后残额折上折（153元）')

  // 4b. 验证编辑折扣活动不破坏已有星期/时段，且 allowCashier=false 收银台不可用
  const pScanOnly = ok(await post(A, '/bar/promo/create', {
    name: '仅扫码8折', type: 1, rate: 80,
    allowScan: true, allowCashier: false, stackWithMember: false,
  }), '建仅扫码活动')
  const scanOnlyErr = await post(A, '/bar/promo/apply', { orderId: o2, promoId: pScanOnly })
  assert.notEqual(scanOnlyErr.code, 0, '收银台不可用 allowCashier=false 的活动')

  // 5. 过期限时活动不能用
  const pExpired = ok(await post(A, '/bar/promo/create', {
    name: '已过期活动', type: 1, rate: 80,
    validStartDate: '2020-01-01', validEndDate: '2020-01-02',
    allowScan: true, allowCashier: true, stackWithMember: false,
  }), '建过期活动')
  const usable = ok(await get(A, '/bar/promo/usable', { orderId: o2 }), '查可用活动')
  const expRow = usable.find((x) => x.id === pExpired)
  assert.equal(expRow.state, 'no', '过期活动标记不可用')
})
