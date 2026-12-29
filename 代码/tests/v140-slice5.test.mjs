// v1.4.0 Slice 5 · 三大全新财务报表 E2E 回归（#12 每日营业汇总 + #13 促销报表 + #14 优惠汇总表）
// 覆盖：
//   1) #12 每日营业汇总表：默认近 7 天 / 90 天上限拦截 / 微信+支付宝+现金+美团+抖音+其他 6 渠道恒等 == 营业实收 /
//      营业额 == 营业实收 + 会员消费 / 收款总额 == 营业实收 + 会员实收 / 与 /bar/report/biz 0 分误差 / 签单未回隔离
//   2) #13 促销报表：剔除 prepayPending / 混合固定+比例提成 / 纯按杯退精准扣杯固定+退杯净额比例 /
//      非按杯部分退按 roundDiv(leftNet, origNet) 等比缩减 / 全退 0 分尾差归零 / 店主 0 提成 /
//      4 维筛选（时间段/桌台/人员/商品） / 按桌台含订单详情 / 按人员（个人 + bar_dept 两级部门树聚合降序） /
//      canSeeBooks 提成脱敏与 viewDeptIds 部门范围隔离
//   3) #14 优惠汇总表 & voucher_off 独立落库防双算：
//      bar_order_settle.voucher_off 与 reduce_off 彻底分离；同时使用手动减免+门店代金券 0 双算；
//      老单 voucher_off=0 兼容回退 Math.max(0, reduce_off - voucherSum) 0 双算；
//      三大桶（实体/代金券[门店代金券+团购代金券让利+自定义非实收券] / 折扣[手动打折+活动折扣+会员价] / 抹零[手动减免+抹零]）全覆盖恒等；
//      Tab 礼券：发券（充值赠券+手动发券 + 会员搜索）与核销（同单多券拉动消费严格去重）+ 非店主手机号脱敏与防前缀子串枚举
//   4) 权限白名单（rpt_daily / rpt_promo / rpt_discount 细权隔离）与双店 tenant 隔离
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import {
  call, createShops, barLogin, activateSession, enableCreditSign,
  addGroupon, payGroupon, setModules, sql, rid, bizToday, wipe,
} from './lib.mjs'

const WX = 1
const ALI = 2
const CASH = 3
const MEMBER = 5
const CUSTOM = 90
const PERM_DENIED = 1100007000
const OUTPUT_DATE_INVALID = 1100013040

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what, code) => {
  if (code != null) assert.equal(r.code, code, `${what}期望错误码 ${code}，实得 ${r.code} ${r.msg}`)
  else assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`)
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

const loginStaff = async (shop, createRes, extra = {}) => {
  const uname = createRes.username || createRes.mobile
  const r = await barLogin(uname, createRes.initPassword, shop.tenantId)
  const act = await activateSession({ token: r.token, tenantId: shop.tenantId, userId: r.userId }, createRes.initPassword)
  return { token: act.token, tenantId: shop.tenantId, userId: r.userId, id: r.userId, username: uname, ...extra }
}

const payExact = async (who, orderId, method, amount, { clearTable = true, payMethodId = undefined, cardId = undefined } = {}) => {
  if (method === MEMBER) {
    return ok(await post(who, '/bar/member/pay', {
      orderId, cardId, amount, clearTable, requestId: rid(),
    }), '会员卡收款')
  }
  const body = { orderId, method, amount, clearTable, requestId: rid() }
  if (payMethodId != null) body.payMethodId = payMethodId
  const payId = ok(await post(who, '/bar/pay/pay', body), '收款')
  if (method === WX || method === ALI) {
    ok(await post(who, '/bar/pay/fake-confirm', { id: payId, method }), '模拟到账')
  }
  return payId
}

const payRemaining = async (who, orderId, method, opts = {}) => {
  const info = ok(await get(who, '/bar/pay/info', { orderId }), '取账单')
  const due = info.normalDue != null ? info.normalDue : (info.payable - info.paid)
  assert.ok(due > 0, `应收应大于 0，实得 ${JSON.stringify(info)}`)
  return payExact(who, orderId, method, due, opts)
}

function shiftDay(ymd, delta) {
  const [y, m, d] = ymd.split('-').map(Number)
  const dt = new Date(Date.UTC(y, m - 1, d + delta))
  return dt.toISOString().slice(0, 10)
}

let ctx, A, B
let deptRootId, deptMktId, deptGroup1Id, deptGroup2Id
let staffP1, staffP2, staffDept1NoBooks, staffDailyOnly, staffDiscountOnly, staffNoPerm
let tablesA = [], tableB1
let catA, pPromoA, pNormalA, pMemberA, pBeerB
let gMtSetA, gDyVoucherA, pmCustomRevA, pmNonRevVoucherA
let card1Id, card2Id, prodTplId, voucherTplId
let promoActivityId
let orderLegacyCompatId, orderNewSplitId, orderMultiCouponId, orderRefundCupId, orderRefundProrateId, orderRefundFullId
let expectedTodayActualRev = 0

before(async () => {
  ctx = await createShops(['A', 'B'], 'v140Slice5三大财务报表')
  ;({ A, B } = ctx.shops)
  A.userId = (await barLogin(A.username, A.password)).userId
  B.userId = (await barLogin(B.username, B.password)).userId

  await setModules(ctx.root, A, ['member', 'perf', 'promo'], true)
  await setModules(ctx.root, B, ['member', 'perf'], true)

  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: '自动测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 25,
  }), '扩大A店账号上限')

  // 1) 部门树：总经办 -> 营销总部 -> 营销一组 / 营销二组
  const tree = ok(await get(A, '/bar/dept/tree'), '初始化部门树')
  deptRootId = tree[0].id
  deptMktId = ok(await post(A, '/bar/dept/create', {
    name: '营销总部', parentId: deptRootId, sort: 1, canBook: true, commissionEnabled: true,
  }), '建营销总部')
  deptGroup1Id = ok(await post(A, '/bar/dept/create', {
    name: '营销一组', parentId: deptMktId, sort: 1, canBook: true, commissionEnabled: true,
  }), '建营销一组')
  deptGroup2Id = ok(await post(A, '/bar/dept/create', {
    name: '营销二组', parentId: deptMktId, sort: 2, canBook: true, commissionEnabled: true,
  }), '建营销二组')

  // 2) 岗位与员工
  const posCashier = ok(await post(A, '/bar/staff/position-create', {
    name: '收银促销员',
    canVoid: true, canGift: true, giftLimited: false, giftCap: null, discountFloor: 10,
    canRefund: true, canShift: true, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建收银促销员岗')

  const posDept1NoBooks = ok(await post(A, '/bar/staff/position-create', {
    name: '一组组长无看账',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: false, canAuditWine: false, canViewAllWine: false,
    canSeeSales: true, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { boardVisible: true, boardShowBizData: true, workbenchModules: ['rpt_promo'] },
  }), '建一组组长岗')

  const posDailyOnly = ok(await post(A, '/bar/staff/position-create', {
    name: '仅每日汇总岗',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: false, canAuditWine: false, canViewAllWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { boardVisible: true, boardShowBizData: true, workbenchModules: ['rpt_daily'] },
  }), '建仅每日汇总岗')

  const posDiscountOnly = ok(await post(A, '/bar/staff/position-create', {
    name: '仅优惠汇总岗',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: false, canAuditWine: false, canViewAllWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { boardVisible: true, boardShowBizData: true, workbenchModules: ['rpt_discount'] },
  }), '建仅优惠汇总岗')

  const posNoPerm = ok(await post(A, '/bar/staff/position-create', {
    name: '纯服务员无报表',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: false, canAuditWine: false, canViewAllWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建无报表岗')

  const sfx = Date.now().toString().slice(-5)
  staffP1 = await loginStaff(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '一组促销阿明', mobile: '137' + sfx + '101', positionId: posCashier, deptId: deptGroup1Id,
  }), '建阿明'), { nickname: '一组促销阿明', positionId: posCashier })
  staffP2 = await loginStaff(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '二组促销小雅', mobile: '137' + sfx + '102', positionId: posCashier, deptId: deptGroup2Id,
  }), '建小雅'))
  await enableCreditSign(A, staffP1, 500000)
  staffDept1NoBooks = await loginStaff(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '一组长无看账', mobile: '137' + sfx + '103', positionId: posDept1NoBooks, deptId: deptGroup1Id,
    viewDeptIds: [deptGroup1Id],
  }), '建一组长'))
  staffDailyOnly = await loginStaff(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '日汇总员', mobile: '137' + sfx + '104', positionId: posDailyOnly, deptId: deptRootId,
  }), '建日汇总员'))
  staffDiscountOnly = await loginStaff(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '优惠表员', mobile: '137' + sfx + '105', positionId: posDiscountOnly, deptId: deptRootId,
  }), '建优惠表员'))
  staffNoPerm = await loginStaff(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '无报表员', mobile: '137' + sfx + '106', positionId: posNoPerm, deptId: deptRootId,
  }), '建无报表员'))

  // 3) 区域、桌台、分类、商品（促销品 + 普通品 + 会员价商品）
  const areaA = ok(await post(A, '/bar/area/create', { name: '主卡区' }), 'A建区')
  const tIdsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'S', start: 1, count: 14, seats: 6 }), 'A建14桌')
  tablesA = tIdsA.map((id, i) => ({ id, no: 'S' + (i + 1) }))

  const areaB = ok(await post(B, '/bar/area/create', { name: 'B区' }), 'B建区')
  const [tIdB] = ok(await post(B, '/bar/table/batch-create', { areaId: areaB, prefix: 'B', start: 1, count: 2, seats: 4 }), 'B建桌')
  tableB1 = { id: tIdB, no: 'B1' }

  catA = ok(await post(A, '/bar/category/create', { name: '主打洋酒' }), 'A建分类')
  pPromoA = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '黑桃A香槟促销装', price: 10000,
  }), 'A建促销品')
  pNormalA = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '经典金汤力', price: 10000,
  }), 'A建普通品')
  pMemberA = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '精选单一麦芽', price: 10000,
    skus: [
      { name: '标准杯', unitName: '杯', price: 10000, memberPrice: 8500, unitRatio: 1, isDefault: true, sellable: true, status: 0, sort: 0 },
    ],
  }), 'A建会员价商品')

  // 批量设为促销品：允许 A(店主)、staffP1、staffP2，固定 1000 分/杯 + 5%(500bp)
  ok(await post(A, '/bar/product/batch-promo', {
    productIds: [pPromoA],
    isPromoItem: true,
    promoStaffIds: [A.userId, staffP1.userId, staffP2.userId],
    promoCommMode: 3,
    promoCommAmount: 1000,
    promoCommRateBp: 500,
  }), '设黑桃A为促销品')

  // 自定义支付方式：POS 刷卡（计入实收）+ 实体招待券（不计实收 countInRev=false）
  pmCustomRevA = ok(await post(A, '/bar/pay-method/create', {
    name: 'POS刷卡', perfRatio: 100, countInRev: true, allowRefund: true, posOrderOn: true, posTopupOn: true,
  }), '建POS刷卡')
  pmNonRevVoucherA = ok(await post(A, '/bar/pay-method/create', {
    name: '实体招待券', perfRatio: 0, countInRev: false, allowRefund: true, posOrderOn: true, posTopupOn: false,
  }), '建不计实收招待券')

  // 团购：美团套餐券 + 抖音代金券（售价 7000 抵 10000，团购让利 3000）
  gMtSetA = await addGroupon(A, {
    platform: 1, type: 1, name: '美团双人微醺套', price: 8800,
    contents: [{ qty: 2, productIds: [pNormalA] }],
  })
  gDyVoucherA = await addGroupon(A, {
    platform: 2, type: 2, name: '抖音100元代金券', price: 7000, face: 10000,
  })

  // 活动折扣：仅对经典金汤力满 100 减 15（1500 分），与精选单一麦芽的会员价差 1500 分彻底分杯不互斥
  promoActivityId = ok(await post(A, '/bar/promo/create', {
    name: '开业满百减十五',
    type: 2,
    threshold: 10000,
    reduce: 1500,
    productIds: [pNormalA],
    allowCashier: true,
    allowScan: false,
    autoApplyCashier: false,
    autoApplyScan: false,
    stackWithMember: true,
    stackWithPromo: false,
  }), '建满减活动')

  // 会员卡 + 礼券模板（商品券 + 20元门店代金券）+ 充值赠券 + 手动发券
  prodTplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '赠饮金汤力券', couponType: 1, productId: pNormalA, productName: '经典金汤力',
    totalStock: 100, validMode: 2, validDays: 30, thresholdMode: 0, maxPerTable: 5,
    allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), '建商品券模板')
  voucherTplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '20元门店代金券', couponType: 2, faceValue: 2000,
    totalStock: 100, validMode: 2, validDays: 30, thresholdMode: 0, maxPerTable: 5,
    allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), '建代金券模板')

  // 会员 1：林小晨（手机号 13800123456），通过储值附赠 1 张商品券 + 手动发 3 张 20元代金券
  ok(await post(A, '/bar/member/plans-save', {
    plans: [{
      name: '充300送50赠酒券', presetType: 1, principal: 30000, gift: 5000, giftPoints: 300,
      allowCashier: true, allowWaiter: true, allowMember: true, tag: '推荐',
      giftTemplates: [{ templateId: prodTplId, quantity: 1 }],
    }],
  }), '保存充赠方案')
  ok(await post(A, '/bar/member/topup', {
    phone: '13800123456', name: '林小晨', principal: 30000, gift: 5000, payMethod: WX, requestId: rid(),
  }), '林小晨充值300(微信)')
  card1Id = ok(await get(A, '/bar/member/find', { phone: '13800123456' }), '查林小晨卡').id
  ok(await post(A, '/bar/member/coupon-issue', {
    cardId: card1Id, items: [{ templateId: voucherTplId, quantity: 3 }], reason: '测试发券', requestId: rid(),
  }), '手动给林小晨发3张20元代金券')

  // 会员 2：陈大卫（手机号 13900654321），仅手动发 1 张未核销商品券
  card2Id = ok(await post(A, '/bar/member/create', {
    phone: '13900654321', name: '陈大卫',
  }), '建陈大卫会员卡')
  ok(await post(A, '/bar/member/coupon-issue', {
    cardId: card2Id, items: [{ templateId: prodTplId, quantity: 1 }], reason: '老客关怀', requestId: rid(),
  }), '手动给陈大卫发1张商品券')

  // B 店隔离数据：独立促销品、普通单、会员与发券
  const catB = ok(await post(B, '/bar/category/create', { name: 'B类' }), 'B建分类')
  pBeerB = ok(await post(B, '/bar/product/create', { categoryId: catB, name: 'B店独家促销酒', price: 25000 }), 'B建酒')
  ok(await post(B, '/bar/product/batch-promo', {
    productIds: [pBeerB], isPromoItem: true, promoStaffIds: [B.userId], promoCommMode: 1, promoCommAmount: 2000, promoCommRateBp: 0,
  }), 'B设促销品')
  const oB = ok(await post(B, '/bar/order/open', { tableId: tableB1.id, guests: 2 }), 'B开台')
  ok(await post(B, '/bar/order/place', { orderId: oB, items: [{ productId: pBeerB, quantity: 2, promoterId: B.userId }], requestId: rid() }), 'B点单')
  ok(await post(B, '/bar/pay/discount', { orderId: oB, discountRate: 90, reduceAmount: 0 }), 'B打9折')
  await payRemaining(B, oB, CASH, { clearTable: true })
  const tplB = ok(await post(B, '/bar/member/coupon-template-save', {
    name: 'B店专属券', couponType: 2, faceValue: 1000, totalStock: 10, validMode: 2, validDays: 10,
    thresholdMode: 0, maxPerTable: 2, allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), 'B建券模板')
  const cardB = ok(await post(B, '/bar/member/create', { phone: '13611119999', name: 'B店隔离客' }), 'B建会员')
  ok(await post(B, '/bar/member/coupon-issue', { cardId: cardB, items: [{ templateId: tplB, quantity: 1 }], reason: 'B发券', requestId: rid() }), 'B发券')

  // =========================================================================
  // 构造 A 店全量业务单据（同时覆盖 #12 / #13 / #14 全路径与退款冲减）
  // =========================================================================

  // 订单 1（S1）：促销员 staffP1(营销一组) 3 杯促销酒 = 30000 分，微信结清，然后【纯按杯退 1 杯(10000 分)】
  // -> 净实收微信 20000；促销净额 20000，固定 2*1000=2000，比例 20000*5%=1000，总提成 3000
  orderRefundCupId = ok(await post(A, '/bar/order/open', { tableId: tablesA[0].id, guests: 3 }), '开S1')
  ok(await post(A, '/bar/order/place', {
    orderId: orderRefundCupId, items: [{ productId: pPromoA, quantity: 3, promoterId: staffP1.userId }], requestId: rid(),
  }), 'S1点3杯促销酒')
  const pay1 = await payRemaining(A, orderRefundCupId, WX, { clearTable: true })
  const det1 = ok(await get(A, '/bar/order/get', { id: orderRefundCupId }), '查S1明细')
  const item1Id = det1.batches[0].items[0].id
  ok(await post(A, '/bar/pay/refund', {
    paymentId: pay1, amount: 10000, reason: '纯按杯退1杯', shareMode: 1,
    items: [{ itemId: item1Id, quantity: 1 }], requestId: rid(),
  }), 'S1按杯退1杯')

  // 订单 2（S2）：促销员 staffP2(营销二组) 3 杯促销酒 = 30000 分，支付宝结清，然后【非按杯按比例退 15000 分(50%)】
  // -> 净实收支付宝 15000；促销净额 15000，固定 roundDiv(3000*15000, 30000)=1500，比例 15000*5%=750，总提成 2250
  orderRefundProrateId = ok(await post(A, '/bar/order/open', { tableId: tablesA[1].id, guests: 2 }), '开S2')
  ok(await post(A, '/bar/order/place', {
    orderId: orderRefundProrateId, items: [{ productId: pPromoA, quantity: 3, promoterId: staffP2.userId }], requestId: rid(),
  }), 'S2点3杯促销酒')
  const pay2 = await payRemaining(A, orderRefundProrateId, ALI, { clearTable: true })
  ok(await post(A, '/bar/pay/refund', {
    paymentId: pay2, amount: 15000, reason: '按比例部分退50%', shareMode: 2, requestId: rid(),
  }), 'S2按比例退15000')

  // 订单 3（S3）：促销员 staffP1 2 杯促销酒 = 20000 分，现金结清，然后【全额退款 20000 分】-> 0 分尾差归零！
  orderRefundFullId = ok(await post(A, '/bar/order/open', { tableId: tablesA[2].id, guests: 2 }), '开S3')
  ok(await post(A, '/bar/order/place', {
    orderId: orderRefundFullId, items: [{ productId: pPromoA, quantity: 2, promoterId: staffP1.userId }], requestId: rid(),
  }), 'S3点2杯促销酒')
  const pay3 = await payRemaining(A, orderRefundFullId, CASH, { clearTable: true })
  ok(await post(A, '/bar/pay/refund', {
    paymentId: pay3, amount: 20000, reason: '全额退款归零', shareMode: 2, requestId: rid(),
  }), 'S3全额退款')

  // 订单 4（S4）：店主 A 自己做促销员 1 杯促销酒(10000 分) + 手动打 8 折(rateOff=2000) + 手动抹零(wipeOff=0)，在桌现金结清 8000 分
  // -> 店主促销销售额 8000，提成严格为 0；手动打折让利 2000
  const o4 = ok(await post(A, '/bar/order/open', { tableId: tablesA[3].id, guests: 2 }), '开S4')
  ok(await post(A, '/bar/order/place', {
    orderId: o4, items: [{ productId: pPromoA, quantity: 1, promoterId: A.userId }], requestId: rid(),
  }), 'S4店主促销1杯')
  ok(await post(A, '/bar/pay/discount', { orderId: o4, discountRate: 80, reduceAmount: 0 }), 'S4手动8折')
  await payRemaining(A, o4, CASH, { clearTable: true })

  // 订单 5（S5）：在桌未结单（staffP1 1 杯促销酒 = 10000 分，不结账）+ 模拟 1 笔 prepayPending 批次（应被促销报表剔除）
  const o5 = ok(await post(A, '/bar/order/open', { tableId: tablesA[4].id, guests: 2 }), '开S5')
  ok(await post(A, '/bar/order/place', {
    orderId: o5, items: [{ productId: pPromoA, quantity: 1, promoterId: staffP1.userId }], requestId: rid(),
  }), 'S5正常在桌促销1杯')
  const prepayBatchId = ok(await post(A, '/bar/order/place', {
    orderId: o5, items: [{ productId: pPromoA, quantity: 2, promoterId: staffP2.userId }], requestId: rid(),
  }), 'S5第二批模拟先结未付')
  sql(`UPDATE bar_order_batch SET prepay_pending = 1 WHERE id = ${prepayBatchId}`)

  // 订单 6（S6）：#14b 新单 voucher_off 独立列防双算 + 同单多礼券核销拉动消费去重！
  // 点 2 杯普通酒(20000) + 手动减免 1000 + 核销林小晨 1 张商品券(¥0) + 1 张 20元门店代金券(2000)
  // 应付 = 20000 - 1000 - 2000 = 17000，用会员卡扣 7000 + POS刷卡(自定义实收) 10000 结清！
  const coupons1 = ok(await get(A, '/bar/member/coupons', { phone: '13800123456' }), '查林小晨券')
  const prodCp1 = coupons1.find((c) => c.couponType === 1 && c.status === 0)
  const vchCps = coupons1.filter((c) => c.couponType === 2 && c.status === 0)
  assert.ok(prodCp1 && vchCps.length >= 3, '林小晨应有 1 商品券 + 3 代金券')

  orderMultiCouponId = ok(await post(A, '/bar/order/open', { tableId: tablesA[5].id, guests: 2 }), '开S6')
  orderNewSplitId = orderMultiCouponId
  ok(await post(A, '/bar/order/place', {
    orderId: orderMultiCouponId, items: [{ productId: pNormalA, quantity: 2 }], requestId: rid(),
  }), 'S6点2杯普通酒')
  ok(await post(A, '/bar/pay/discount', { orderId: orderMultiCouponId, discountRate: 100, reduceAmount: 1000 }), 'S6手动减免10元')
  ok(await post(A, '/bar/order/groupon-scan-verify', {
    orderId: orderMultiCouponId, code: prodCp1.code, codes: [prodCp1.code], requestId: rid(),
  }), 'S6核销1张商品券')
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: orderMultiCouponId, codes: [vchCps[0].code], channel: 'cashier', confirmOverflow: true,
  }), 'S6核销1张20元代金券')
  await payExact(A, orderMultiCouponId, MEMBER, 7000, { clearTable: false, cardId: card1Id })
  await payExact(A, orderMultiCouponId, CUSTOM, 10000, { clearTable: true, payMethodId: pmCustomRevA })

  // 订单 7（S7）：模拟历史老单（voucher_off=0 混存进 reduce_off=3000，实际为手动减免 1000 + 20元代金券 2000），验证老单回退 0 双算
  orderLegacyCompatId = ok(await post(A, '/bar/order/open', { tableId: tablesA[6].id, guests: 2 }), '开S7')
  ok(await post(A, '/bar/order/place', {
    orderId: orderLegacyCompatId, items: [{ productId: pNormalA, quantity: 1 }], requestId: rid(),
  }), 'S7点1杯普通酒(10000)')
  ok(await post(A, '/bar/pay/discount', { orderId: orderLegacyCompatId, discountRate: 100, reduceAmount: 1000 }), 'S7手动减免1000')
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: orderLegacyCompatId, codes: [vchCps[1].code], channel: 'cashier', confirmOverflow: true,
  }), 'S7核销1张20元代金券')
  await payRemaining(A, orderLegacyCompatId, CASH, { clearTable: true })
  // 模拟老版结清行：把 voucher_off 置 0 且合并回 reduce_off=3000，验证优惠汇总表老单兼容回退不双算！
  sql(`UPDATE bar_order_settle SET reduce_off = 3000, voucher_off = 0 WHERE order_id = ${orderLegacyCompatId} AND type = 1`)

  // 订单 8（S8）：覆盖 团购套餐(美团 8800) + 抖音代金券(实收 7000，让利 3000) + 活动满减(1500) + 会员价(1500) + 手动抹零(30) + 自定义不计实收券(5000)
  // 单点：1杯会员价酒(原10000, 会员价8500 -> memberPriceOff=1500) + 1杯普通酒(10000) -> 单点合计 20000
  // 加活动满百减十五 -> promoOff=1500 -> 单点余 17000
  // 加抖音代金券(7000抵10000 -> grouponOff=3000) -> 实付抖音 7000，余单点待付 7000
  // 再加 1 份美团套餐(8800)，美团券核销 8800
  // 剩余单点待付 7000：用自定义不计实收「实体招待券」付 5000 + 现金付 2000 结清！
  const o8 = ok(await post(A, '/bar/order/open', { tableId: tablesA[7].id, guests: 4 }), '开S8')
  ok(await post(A, '/bar/order/place', {
    orderId: o8,
    items: [
      { productId: pMemberA, quantity: 1 },
      { productId: pNormalA, quantity: 1 },
      { grouponId: gMtSetA, quantity: 1 },
    ],
    requestId: rid(),
  }), 'S8点会员价酒+普通酒+美团套餐')
  const det8 = ok(await get(A, '/bar/order/get', { id: o8 }), '查S8明细')
  const setItem8 = det8.batches.flatMap((b) => b.items).find((it) => it.grouponId === gMtSetA)
  ok(await post(A, '/bar/member/apply-price', { orderId: o8, cardId: card1Id }), 'S8启用会员价')
  ok(await post(A, '/bar/promo/apply', { orderId: o8, promoId: promoActivityId }), 'S8应用满减活动')
  ok(await payGroupon(A, { orderId: o8, type: 1, itemId: setItem8.id, count: 1, codes: ['MT-S5-001'] }), 'S8验美团套餐券')
  ok(await payGroupon(A, { orderId: o8, type: 2, grouponId: gDyVoucherA, count: 1, codes: ['DY-S5-001'] }), 'S8验抖音代金券')
  await payExact(A, o8, CUSTOM, 5000, { clearTable: false, payMethodId: pmNonRevVoucherA })
  await payRemaining(A, o8, CASH, { clearTable: true })

  // 订单 9（S9）：手动抹零测试（1杯 10050 -> 手动抹零 wipeOff=50，现金 10000 结清）
  const pOdd = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '零头特饮', price: 10050 }), '建零头商品')
  const o9 = ok(await post(A, '/bar/order/open', { tableId: tablesA[8].id, guests: 1 }), '开S9')
  ok(await post(A, '/bar/order/place', { orderId: o9, items: [{ productId: pOdd, quantity: 1 }], requestId: rid() }), 'S9点零头酒')
  ok(await wipe(A, o9, true), 'S9手动抹零')
  await payRemaining(A, o9, CASH, { clearTable: true })

  // 订单 10（S10）：签单未回款（10000 分），验证不污染每日汇总实收、单数与优惠汇总
  const o10 = ok(await post(A, '/bar/order/open', { tableId: tablesA[9].id, guests: 2 }), '开S10签单')
  ok(await post(A, '/bar/order/place', { orderId: o10, items: [{ productId: pNormalA, quantity: 1 }], requestId: rid() }), 'S10点酒')
  ok(await post(A, '/bar/pay/sign-credit', {
    orderId: o10, creditStaffUserId: staffP1.userId, remark: '测试挂账未回', clearTable: true, requestId: rid(),
  }), 'S10签单挂账')

  // 计算今日预期营业实收：
  // S1微信20000 + S2支付宝15000 + S3现金0 + S4现金8000 + S6POS刷卡10000 + S7现金7000 + S8(美团8800+抖音7000+现金2000) + S9现金10000
  // = 20000 + 15000 + 8000 + 10000 + 7000 + 17800 + 10000 = 87800 分（不含实体招待券5000、会员扣卡7000、签单10000）
  expectedTodayActualRev = 87800
})

after(async () => {
  if (ctx) await ctx.cleanup()
})

test('1. #12 每日营业汇总表：默认近 7 天、90 天上限拦截、6 渠道恒等与 bizReport 0 分误差', async () => {
  const today = bizToday()
  // 默认近 7 天
  const defRes = ok(await get(A, '/bar/report/daily-summary'), '默认查每日营业汇总')
  assert.equal(defRes.today, today)
  assert.equal(defRes.toDate, today)
  assert.equal(defRes.fromDate, shiftDay(today, -6))
  assert.equal(defRes.days.length, 7, '默认返回 7 个营业日')
  assert.equal(defRes.days[0].bizDate, today, '按营业日倒序排列，今日在首行')

  // 90 天（含首尾：today-89 ~ today）放行；91 天（today-90 ~ today）拦截
  const maxOk = ok(await get(A, '/bar/report/daily-summary', { fromDate: shiftDay(today, -89), toDate: today }), '恰好90天放行')
  assert.equal(maxOk.days.length, 90)
  fail(await get(A, '/bar/report/daily-summary', { fromDate: shiftDay(today, -90), toDate: today }), '超90天应拦', OUTPUT_DATE_INVALID)

  // 核对今日行 6 渠道与核心三大恒等式
  const d0 = defRes.days[0]
  assert.equal(d0.wxRev, 20000, '微信净实收 200 元')
  assert.equal(d0.aliRev, 15000, '支付宝净实收 150 元')
  assert.equal(d0.cashRev, 27000, '现金净实收 80+70+20+100=270 元')
  assert.equal(d0.meituanRev, 8800, '美团实收 88 元')
  assert.equal(d0.douyinRev, 7000, '抖音实收 70 元')
  assert.equal(d0.otherRev, 10000, '其他(POS刷卡)实收 100 元')
  assert.equal(d0.wxRev + d0.aliRev + d0.cashRev + d0.meituanRev + d0.douyinRev + d0.otherRev, d0.actualRev, '6渠道之和 === 营业实收')
  assert.equal(d0.actualRev, expectedTodayActualRev, '今日营业实收 878 元')
  assert.equal(d0.cardTopup, 30000, '会员实收（净充值本金）300 元')
  assert.equal(d0.memberSpend, 7000, '会员消费 70 元')
  assert.equal(d0.turnover, d0.actualRev + d0.memberSpend, '营业额 === 营业实收 + 会员消费')
  assert.equal(d0.totalReceived, d0.actualRev + d0.cardTopup, '收款总额 === 营业实收 + 会员实收')
  assert.equal(d0.nonRevAmount, 5000, '实体招待券单列非实收 50 元，不进营业实收')

  // 与营业报表 /bar/report/biz 逐项 0 分误差对账
  const biz = ok(await get(A, '/bar/report/biz', { fromDate: today, toDate: today }), '查今日营业报表')
  assert.equal(d0.actualRev, biz.actualRev, '与 bizReport actualRev 0 分误差')
  assert.equal(d0.turnover, biz.turnover, '与 bizReport turnover 0 分误差')
  assert.equal(d0.cardTopup, biz.cardTopup, '与 bizReport cardTopup 0 分误差')
  assert.equal(d0.memberSpend, biz.memberSpend, '与 bizReport memberSpend 0 分误差')
  assert.equal(d0.totalReceived, biz.totalReceived, '与 bizReport totalReceived 0 分误差')
  assert.equal(d0.nonRevAmount, biz.nonRevAmount, '与 bizReport nonRevAmount 0 分误差')
  assert.equal(d0.orderCount, biz.orderCount, '与 bizReport orderCount 一致（剔除签单未回）')

  // 区间汇总行恒等于各日加总
  assert.equal(defRes.summary.actualRev, defRes.days.reduce((s, r) => s + r.actualRev, 0))
  assert.equal(defRes.summary.turnover, defRes.days.reduce((s, r) => s + r.turnover, 0))
  assert.equal(defRes.summary.totalReceived, defRes.days.reduce((s, r) => s + r.totalReceived, 0))
})

test('2. #13 促销报表：退款冲减公式、剔除 prepayPending、4 维筛选与 bar_dept 部门树展开', async () => {
  const today = bizToday()
  const r = ok(await get(A, '/bar/report/promo', { fromDate: today, toDate: today }), '店主查促销报表')
  assert.equal(r.showCommission, true)
  // 预期有效促销行：
  // S1(staffP1, 已结按杯退1杯): 净额 20000, 固定 2000, 比例 1000, 总提成 3000
  // S2(staffP2, 已结按比例退50%): 净额 15000, 固定 1500, 比例 750, 总提成 2250
  // S3(staffP1, 全额退): 0 (彻底清零 0 分尾差)
  // S4(店主A, 8折): 净额 8000, 店主提成 0
  // S5(staffP1, 在桌1杯有效；prepayPending 2杯已剔除): 净额 10000, 固定 1000, 比例 500, 总提成 1500
  // 合计：总促销额 = 20000 + 15000 + 8000 + 10000 = 53000；总固定 = 4500；总比例 = 2250；总提成 = 6750
  assert.equal(r.totalPromoAmount, 53000, '总促销金额精确 530 元（已扣按杯退/比例退/全退并剔除 prepayPending）')
  assert.equal(r.totalFixedCommission, 4500, '总固定提成 45 元')
  assert.equal(r.totalRateCommission, 2250, '总比例提成 22.5 元')
  assert.equal(r.totalCommission, 6750, '总提成 67.5 元')

  // 验证按人员排序（降序：staffP1 30000 > staffP2 15000 > 店主 8000）
  assert.equal(r.staffList.length, 3)
  assert.equal(r.staffList[0].staffId, staffP1.userId)
  assert.equal(r.staffList[0].promoAmount, 30000)
  assert.equal(r.staffList[0].fixedCommission, 3000)
  assert.equal(r.staffList[0].rateCommission, 1500)
  assert.equal(r.staffList[0].totalCommission, 4500)
  assert.equal(r.staffList[1].staffId, staffP2.userId)
  assert.equal(r.staffList[1].promoAmount, 15000)
  assert.equal(r.staffList[1].fixedCommission, 1500)
  assert.equal(r.staffList[1].rateCommission, 750)
  assert.equal(r.staffList[1].totalCommission, 2250)
  assert.equal(r.staffList[2].staffId, A.userId)
  assert.equal(r.staffList[2].promoAmount, 8000)
  assert.equal(r.staffList[2].totalCommission, 0, '店主促销提成严格为 0')

  // 验证按桌台：S3 全退桌不应出现；S1/S2/S5/S4 按促销额降序且带订单详情 orders
  assert.ok(!r.tables.some((t) => t.tableNo === 'S3'), '全额退款桌 S3 应归零退出')
  assert.equal(r.tables[0].tableNo, 'S1')
  assert.equal(r.tables[0].promoAmount, 20000)
  assert.ok(Array.isArray(r.tables[0].orders) && r.tables[0].orders.length === 1, '按桌台应附订单详情供点击查看')

  // 验证团队按 bar_dept 树展开：营销总部汇总 营销一组(30000) + 营销二组(15000) = 45000，且子部门一组排在二组前
  const mktNode = r.teamTree.find((n) => n.deptId === deptMktId)
  const g1Node = r.teamTree.find((n) => n.deptId === deptGroup1Id)
  const g2Node = r.teamTree.find((n) => n.deptId === deptGroup2Id)
  assert.ok(mktNode && g1Node && g2Node, 'bar_dept 多级树节点完整')
  assert.equal(mktNode.promoAmount, 45000, '父部门营销总部应聚合子部门促销总额 450 元')
  assert.equal(mktNode.totalCommission, 6750, '父部门营销总部应聚合子部门总提成 67.5 元')
  assert.equal(g1Node.promoAmount, 30000)
  assert.equal(g2Node.promoAmount, 15000)
  assert.ok(r.teamTree.indexOf(g1Node) < r.teamTree.indexOf(g2Node), '同层子部门按促销金额降序')
  assert.ok(g1Node.ancestorIds.includes(deptMktId), '子部门携带祖先链便于树形折叠')

  // 4 维筛选验证：桌台 S2 + 人员 staffP2 + 商品 pPromoA
  const rFilter = ok(await get(A, '/bar/report/promo', {
    fromDate: today, toDate: today, tableNo: 'S2', staffId: staffP2.userId, productId: pPromoA,
  }), '4维筛选促销报表')
  assert.equal(rFilter.totalPromoAmount, 15000)
  assert.equal(rFilter.totalCommission, 2250)
  assert.equal(rFilter.tables.length, 1)
  assert.equal(rFilter.tables[0].tableNo, 'S2')
  assert.ok(rFilter.tableOptions.includes('S1') && rFilter.tableOptions.includes('S2'), '筛选后下拉选项仍保留全量授权项')

  // 部门范围 viewDeptIds + canSeeBooks=false 提成脱敏
  const rScoped = ok(await get(staffDept1NoBooks, '/bar/report/promo', { fromDate: today, toDate: today }), '一组长查促销报表')
  assert.equal(rScoped.deptRestricted, true)
  assert.equal(rScoped.showCommission, false)
  assert.equal(rScoped.totalCommission, null, '无 canSeeBooks 总提成必须 null 脱敏')
  assert.equal(rScoped.totalFixedCommission, null)
  assert.equal(rScoped.totalRateCommission, null)
  assert.equal(rScoped.totalPromoAmount, 30000, '仅能看到授权的营销一组(staffP1=30000)，看不到二组与店主')
  assert.equal(rScoped.staffList.length, 1)
  assert.equal(rScoped.staffList[0].staffId, staffP1.userId)
  assert.equal(rScoped.staffList[0].totalCommission, null)
  assert.ok(!rScoped.staffOptions.some((o) => o.id === staffP2.userId), '下拉候选也绝不泄露未授权人员')
})

test('3. #14 优惠汇总表：voucher_off 独立落库 + 老单回退 0 双算 + 三大桶恒等 + 礼券发核与脱敏防枚举', async () => {
  const today = bizToday()
  // 3a) 验证新单 S6 在 bar_order_settle 中 voucher_off 与 reduce_off 彻底分离落库
  const settleLine = sql(`SELECT reduce_off, voucher_off FROM bar_order_settle WHERE order_id = ${orderNewSplitId} AND type = 1 LIMIT 1`)[0].trim()
  const [dbReduceOff, dbVoucherOff] = settleLine.split('\t').map(Number)
  assert.equal(dbReduceOff, 1000, '新单 reduce_off 仅存手动减免 1000 分')
  assert.equal(dbVoucherOff, 2000, '新单 voucher_off 独立存门店代金券 2000 分')

  // 3b) 调用优惠汇总表核算三大桶：
  // 桶 1 实体/代金券：
  //   - 门店代金券：S6(新单 voucher_off=2000) + S7(模拟老单 reduce_off=3000/voucher_off=0 -> 兼容回退 2000) = 4000
  //   - 团购代金券让利：S8 抖音代金券让利 = 3000
  //   - 自定义非实收券：S8 实体招待券 = 5000
  //   -> voucherTotal = 4000 + 3000 + 5000 = 12000
  // 桶 2 折扣优惠：
  //   - 手动打折：S4 8折 = 2000
  //   - 活动折扣：S8 满百减十五 = 1500
  //   - 会员价：S8 会员价差 = 1500
  //   -> discountTotal = 2000 + 1500 + 1500 = 5000
  // 桶 3 抹零/减免：
  //   - 手动减免：S6(1000) + S7(老单 3000 - 2000 = 1000) = 2000（0 双算！）
  //   - 手动抹零：S9(50)
  //   -> wipeTotal = 2050
  // 总优惠 = 12000 + 5000 + 2050 = 19050
  const d = ok(await get(A, '/bar/report/discount', { fromDate: today, toDate: today }), '店主查优惠汇总表')
  assert.equal(d.voucherTotal, 12000, '实体/代金券优惠合计 120 元（门店40+团购30+招待券50）')
  assert.equal(d.discountTotal, 5000, '折扣优惠合计 50 元（手动打折20+活动15+会员价15）')
  assert.equal(d.wipeTotal, 2050, '抹零/手动减免合计 20.5 元（S6减免10+S7老单剥离后减免10+S9抹零0.5，0双算）')
  assert.equal(d.totalDiscountAmount, d.voucherTotal + d.discountTotal + d.wipeTotal, '总优惠严格等于三桶之和')
  assert.equal(d.voucherItems.reduce((s, x) => s + x.amount, 0), d.voucherTotal)
  assert.equal(d.discountItems.reduce((s, x) => s + x.amount, 0), d.discountTotal)
  assert.equal(d.wipeItems.reduce((s, x) => s + x.amount, 0), d.wipeTotal)

  // 来源标签完备性校验
  const vTags = new Set(d.voucherItems.map((x) => x.sourceTag))
  assert.ok(vTags.has('门店代金券') && vTags.has('团购代金券') && vTags.has('自定义非实收券'), '桶1三来源标签齐全')
  const dTags = new Set(d.discountItems.map((x) => x.sourceTag))
  assert.ok(dTags.has('手动打折') && dTags.has('活动折扣') && dTags.has('会员价'), '桶2三来源标签齐全')
  const wTags = new Set(d.wipeItems.map((x) => x.sourceTag))
  assert.ok(wTags.has('手动减免') && wTags.has('手动抹零'), '桶3标签齐全')

  // 与 bizReport.discountAmount + nonRevAmount 0 分误差闭环
  const biz = ok(await get(A, '/bar/report/biz', { fromDate: today, toDate: today }), '查营业报表对账总优惠')
  assert.equal(biz.voucherOff, 2000, 'bizReport 独立呈现新单 voucherOff=2000')
  assert.equal(d.totalDiscountAmount, biz.discountAmount + biz.nonRevAmount, '优惠汇总总额 === biz.discountAmount + biz.nonRevAmount')

  // 3c) Tab 礼券：发券（林小晨 1 充值赠券 + 3 手动发券；陈大卫 1 手动发券 = 共 5 张）
  assert.equal(d.couponIssuedCount, 5, '共发 5 张礼券')
  assert.equal(d.couponIssuedTopupCount, 1, '充值赠券 1 张')
  assert.equal(d.couponIssuedManualCount, 4, '手动发券 4 张')
  assert.equal(d.issuedMembers.length, 2)
  const lin = d.issuedMembers.find((m) => m.cardId === card1Id)
  assert.ok(lin)
  assert.equal(lin.phone, '13800123456', '店主可见完整手机号')
  assert.equal(lin.usedCount, 3, '林小晨核销了 1 商品券 + 2 代金券 = 3 张')
  assert.equal(lin.unusedCount, 1, '林小晨剩余 1 张未核销代金券')
  assert.equal(lin.usedCoupons.length, 3)
  assert.equal(lin.unusedCoupons.length, 1)

  // 3d) Tab 礼券：核销与拉动消费去重！
  // S6 核销 2 张券（1商品券 + 1代金券），S6 净消费 17000（只算 1 次，绝不算 34000！）
  // S7 核销 1 张代金券，S7 净消费 7000
  // 总核销张数 = 3，总拉动消费 = 17000 + 7000 = 24000
  assert.equal(d.couponRedeemCount, 3, '礼券核销总张数 3 张')
  assert.equal(d.couponDrivenConsumeAmount, 24000, '同单多券拉动消费严格去重：17000 + 7000 = 24000')
  assert.equal(d.redeemedOrders.length, 2)
  const s6Red = d.redeemedOrders.find((o) => o.orderId === orderMultiCouponId)
  assert.ok(s6Red && s6Red.couponCount === 2 && s6Red.orderConsumeAmount === 17000)

  // 3e) 非店主手机号脱敏与防前缀子串枚举（Carbon P0-3 红线）
  const dStaff = ok(await get(staffDiscountOnly, '/bar/report/discount', { fromDate: today, toDate: today }), '非店主查优惠汇总')
  assert.equal(dStaff.phoneMasked, true)
  const linMasked = dStaff.issuedMembers.find((m) => m.cardId === card1Id)
  assert.equal(linMasked.phone, '****3456', '非店主手机号严密脱敏仅留后 4 位')
  // 传前 7 位子串 1380012 应搜不到（防子串枚举）
  const enumTry = ok(await get(staffDiscountOnly, '/bar/report/discount', {
    fromDate: today, toDate: today, keyword: '1380012',
  }), '非店主用前7位号段枚举')
  assert.equal(enumTry.issuedMembers.length, 0, '非店主不可通过前7位子串枚举完整手机号')
  // 传后 4 位 3456 或姓名「林小晨」可正常搜出
  const tailTry = ok(await get(staffDiscountOnly, '/bar/report/discount', {
    fromDate: today, toDate: today, keyword: '3456',
  }), '非店主按后4位尾号筛选')
  assert.equal(tailTry.issuedMembers.length, 1)
  assert.equal(tailTry.issuedMembers[0].cardId, card1Id)
  // 店主按完整手机号前段可正常搜出
  const ownerSearch = ok(await get(A, '/bar/report/discount', {
    fromDate: today, toDate: today, keyword: '1380012',
  }), '店主按手机号搜索')
  assert.equal(ownerSearch.issuedMembers.length, 1)
})

test('4. 权限白名单隔离与双店 tenant 隔离回归', async () => {
  const today = bizToday()
  // 4a) 仅开 rpt_daily 白名单：只能调 /daily-summary，调 /promo 与 /discount 均拒
  ok(await get(staffDailyOnly, '/bar/report/daily-summary'), '仅 rpt_daily 放行每日汇总')
  fail(await get(staffDailyOnly, '/bar/report/promo', { fromDate: today, toDate: today }), '仅 rpt_daily 应拦促销报表', PERM_DENIED)
  fail(await get(staffDailyOnly, '/bar/report/discount', { fromDate: today, toDate: today }), '仅 rpt_daily 应拦优惠汇总', PERM_DENIED)

  // 4b) 仅开 rpt_discount 白名单：不能调 /daily-summary 与 /promo
  fail(await get(staffDiscountOnly, '/bar/report/daily-summary'), '仅 rpt_discount 应拦每日汇总', PERM_DENIED)
  fail(await get(staffDiscountOnly, '/bar/report/promo', { fromDate: today, toDate: today }), '仅 rpt_discount 应拦促销报表', PERM_DENIED)

  // 4c) 无报表权限普通员工全拦
  fail(await get(staffNoPerm, '/bar/report/daily-summary'), '无权拦每日汇总', PERM_DENIED)
  fail(await get(staffNoPerm, '/bar/report/promo'), '无权拦促销报表', PERM_DENIED)
  fail(await get(staffNoPerm, '/bar/report/discount'), '无权拦优惠汇总', PERM_DENIED)

  // 4d) 双店 tenant 隔离：B 店三大报表绝不见 A 店数据，A 店也绝不见 B 店数据
  const bDaily = ok(await get(B, '/bar/report/daily-summary', { fromDate: today, toDate: today }), 'B店每日汇总')
  assert.equal(bDaily.days[0].actualRev, 45000, 'B店仅见自家 50000*0.9=45000 现金实收')
  const bPromo = ok(await get(B, '/bar/report/promo', { fromDate: today, toDate: today }), 'B店促销报表')
  assert.equal(bPromo.totalPromoAmount, 45000, 'B店仅见自家促销酒')
  assert.ok(!bPromo.tables.some((t) => t.tableNo.startsWith('S')), 'B店绝不见A店桌台')
  const bDisc = ok(await get(B, '/bar/report/discount', { fromDate: today, toDate: today }), 'B店优惠汇总')
  assert.equal(bDisc.discountTotal, 5000, 'B店仅见自家9折5000分优惠')
  assert.equal(bDisc.couponIssuedCount, 1, 'B店仅见自家1张发券')
  assert.ok(!bDisc.issuedMembers.some((m) => m.memberName === '林小晨'), 'B店绝不见A店会员')

  const aPromo = ok(await get(A, '/bar/report/promo', { fromDate: today, toDate: today }), 'A店促销再核隔离')
  assert.ok(!aPromo.tables.some((t) => t.tableNo === 'B1'), 'A店绝不见B店桌台')
  const aDisc = ok(await get(A, '/bar/report/discount', { fromDate: today, toDate: today }), 'A店优惠再核隔离')
  assert.ok(!aDisc.issuedMembers.some((m) => m.memberName === 'B店隔离客'), 'A店绝不见B店会员')
})

test('5. L3 双红队专项修复回归：交班单恒等、K1/不计提对齐、hideOrderAmount 脱敏、非店主券码脱敏、冻结列不可变与 count_in_rev=NULL 对账', async () => {
  const today = bizToday()

  // 5a) P0-1 交班单 voucherAmount/voucherCount 与 discountAmount 恒等（防止前端 isOldReport 误判为老交班单）
  const curShift = ok(await get(A, '/bar/shift/current'), '查当前进行中交班单')
  assert.ok(curShift && curShift.report, '应存在当前交班单报告')
  const sr = curShift.report
  assert.equal(sr.voucherAmount, 2000, '交班单应独立统计新单 S6 代金券 2000 分')
  assert.equal(sr.voucherCount, 1, '交班单代金券单数应为 1')
  assert.equal(
    sr.rateAmount + sr.reduceAmount + (sr.voucherAmount || 0) + sr.wipeAmount + (sr.promoOffAmount || 0) + (sr.memberPriceAmount || 0),
    sr.discountAmount,
    '交班单六项让利之和必须严格等于 discountAmount（isOldReport === false）',
  )

  // 5b) Helium P1-4：非店主查 #14 优惠汇总时券码严格脱敏仅留后 4 位（****XXXX），店主可见完整券码
  const dOwner = ok(await get(A, '/bar/report/discount', { fromDate: today, toDate: today }), '店主查券码')
  const dNonOwner = ok(await get(staffDiscountOnly, '/bar/report/discount', { fromDate: today, toDate: today }), '非店主查券码')
  const ownerLin = dOwner.issuedMembers.find((m) => m.cardId === card1Id)
  const staffLin = dNonOwner.issuedMembers.find((m) => m.cardId === card1Id)
  assert.ok(ownerLin && staffLin)
  assert.ok(ownerLin.usedCoupons.every((c) => c.code && !c.code.startsWith('****')), '店主可见完整已核销券码')
  assert.ok(ownerLin.unusedCoupons.every((c) => c.code && !c.code.startsWith('****')), '店主可见完整未核销券码')
  assert.ok(staffLin.usedCoupons.every((c) => c.code && c.code.startsWith('****')), '非店主已核销券码必须脱敏 ****XXXX')
  assert.ok(staffLin.unusedCoupons.every((c) => c.code && c.code.startsWith('****')), '非店主未核销券码必须脱敏 ****XXXX')
  assert.ok(
    dNonOwner.redeemedOrders.every((ord) => ord.coupons.every((c) => c.code && c.code.startsWith('****'))),
    '非店主核销订单列表内券码必须脱敏 ****XXXX',
  )

  // 5c) Carbon P1-3 & Helium P1-5：#14 优惠汇总严守纯冻结列，不依赖 live bar_member_coupon 漂移
  //     即使把 S7（老单 reduce_amount=1000, reduce_off=3000, voucher_off=0）关联礼券解绑，S7 仍稳态归为 2000 门店代金券 + 1000 手动减免
  sql(`UPDATE bar_member_coupon SET used_order_id = NULL WHERE used_order_id = ${orderLegacyCompatId}`)
  const dAfterDetach = ok(await get(A, '/bar/report/discount', { fromDate: today, toDate: today }), '解绑老单礼券后重查优惠汇总')
  assert.equal(dAfterDetach.voucherTotal, 12000, '老单即使礼券解绑，冻结列仍准确还原 2000 门店代金券，总券优惠 12000 不漂移')
  assert.equal(dAfterDetach.wipeTotal, 2050, '老单即使礼券解绑，手动减免仍为 1000，抹零/减免总计 2050 不漂移')

  // 5d) Carbon P0-2 & Helium P1-2：#13 促销报表严格对齐 K1 支付计提比例与商品 commissionable 开关
  //   - S11：staffP1 卖 1 杯 pPromoA(10000)，100% 会员卡扣款（K1=0）-> promoAmount=10000，总提成=0
  const o11 = ok(await post(A, '/bar/order/open', { tableId: tablesA[10].id, guests: 2 }), '开S11会员卡全付促销')
  ok(await post(A, '/bar/order/place', {
    orderId: o11, items: [{ productId: pPromoA, quantity: 1, promoterId: staffP1.userId }], requestId: rid(),
  }), 'S11点1杯促销酒')
  await payExact(A, o11, MEMBER, 10000, { clearTable: true, cardId: card1Id })
  const rS11 = ok(await get(A, '/bar/report/promo', { fromDate: today, toDate: today, tableNo: 'S11' }), '查S11促销报表')
  assert.equal(rS11.totalPromoAmount, 10000, 'S11 促销净额 100 元')
  assert.equal(rS11.totalFixedCommission, 0, 'S11 全会员卡扣款(K1=0)固定提成必须为 0')
  assert.equal(rS11.totalRateCommission, 0, 'S11 全会员卡扣款(K1=0)比例提成必须为 0')
  assert.equal(rS11.totalCommission, 0, 'S11 全会员卡扣款(K1=0)总提成必须为 0')

  //   - S12：commissionable=false 促销品，现金全付 10000 -> promoAmount=10000，总提成=0
  const pPromoNoCommA = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '不计提促销特饮', price: 10000, commissionable: false,
  }), '建不计提促销品')
  ok(await post(A, '/bar/product/batch-promo', {
    productIds: [pPromoNoCommA], isPromoItem: true, promoStaffIds: [staffP1.userId],
    promoCommMode: 3, promoCommAmount: 1000, promoCommRateBp: 500,
  }), '设不计提品为促销品')
  const o12 = ok(await post(A, '/bar/order/open', { tableId: tablesA[11].id, guests: 1 }), '开S12不计提促销')
  ok(await post(A, '/bar/order/place', {
    orderId: o12, items: [{ productId: pPromoNoCommA, quantity: 1, promoterId: staffP1.userId }], requestId: rid(),
  }), 'S12点不计提促销酒')
  await payRemaining(A, o12, CASH, { clearTable: true })
  const rS12 = ok(await get(A, '/bar/report/promo', { fromDate: today, toDate: today, tableNo: 'S12' }), '查S12不计提促销报表')
  assert.equal(rS12.totalPromoAmount, 10000, 'S12 促销额 100 元')
  assert.equal(rS12.totalCommission, 0, 'S12 商品不计提，促销提成必须为 0')

  //   - S13：50% 现金(K1=100%) + 50% 实体招待券(perfRatio=0) 混合结账 1 杯 pPromoA(10000) -> 计提基数 5000 -> 固定 500 + 比例 250 = 750
  const o13 = ok(await post(A, '/bar/order/open', { tableId: tablesA[12].id, guests: 2 }), '开S13混合K1促销')
  ok(await post(A, '/bar/order/place', {
    orderId: o13, items: [{ productId: pPromoA, quantity: 1, promoterId: staffP1.userId }], requestId: rid(),
  }), 'S13点1杯促销酒')
  await payExact(A, o13, CUSTOM, 5000, { clearTable: false, payMethodId: pmNonRevVoucherA })
  await payExact(A, o13, CASH, 5000, { clearTable: true })
  const rS13 = ok(await get(A, '/bar/report/promo', { fromDate: today, toDate: today, tableNo: 'S13' }), '查S13混合K1促销报表')
  assert.equal(rS13.totalPromoAmount, 10000, 'S13 促销额 100 元')
  assert.equal(rS13.totalFixedCommission, 500, 'S13 50% K1 固定提成应为 500 分')
  assert.equal(rS13.totalRateCommission, 250, 'S13 50% K1 比例提成应为 250 分')
  assert.equal(rS13.totalCommission, 750, 'S13 50% K1 总提成应为 750 分')

  // 5e) Carbon P1-2 & Helium P2-5：hideOrderAmount 岗位在 #13/#14 与 /bar/order/get 全面脱敏 + maxRangeDays 下发
  const posHideAmt = ok(await post(A, '/bar/staff/position-create', {
    name: '隐单额报表岗',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: false, canAuditWine: false, canViewAllWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { boardVisible: true, boardShowBizData: true, hideOrderAmount: true, workbenchModules: ['rpt_promo', 'rpt_discount'] },
  }), '建隐藏订单额报表岗')
  const staffHideAmt = await loginStaff(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '隐额审表员', mobile: '137' + Date.now().toString().slice(-5) + '199', positionId: posHideAmt, deptId: deptRootId,
  }), '建隐额审表员'))
  const pMasked = ok(await get(staffHideAmt, '/bar/report/promo', { fromDate: today, toDate: today }), '隐额员查促销报表')
  assert.equal(pMasked.orderAmountMasked, true, '#13 应返回 orderAmountMasked=true')
  assert.ok(pMasked.maxRangeDays > 0, '#13 应返回有效 maxRangeDays')
  assert.ok(pMasked.tables.length > 0 && pMasked.tables.every((t) =>
    t.orders.every((o) =>
      o.consumeAmount === 0 && o.paidAmount === 0 && o.pendingPayAmount === 0
      && o.paidBreakdown.length === 0 && o.items.every((it) => it.amount === 0)),
  ), '#13 桌台订单金额/明细必须全部清零脱敏')
  const dMasked = ok(await get(staffHideAmt, '/bar/report/discount', { fromDate: today, toDate: today }), '隐额员查优惠汇总')
  assert.equal(dMasked.orderAmountMasked, true, '#14 应返回 orderAmountMasked=true')
  assert.ok(dMasked.maxRangeDays > 0, '#14 应返回有效 maxRangeDays')
  assert.equal(dMasked.couponDrivenConsumeAmount, 0, '#14 拉动消费总额必须脱敏归 0')
  assert.ok(dMasked.redeemedOrders.every((o) => o.orderConsumeAmount === 0), '#14 核销单拉动消费必须脱敏归 0')
  const ordDetMasked = ok(await get(staffHideAmt, '/bar/order/get', { id: orderMultiCouponId }), '隐额员查订单详情')
  assert.equal(ordDetMasked.amountMasked, true, '/bar/order/get 应返回 amountMasked=true')
  assert.equal(ordDetMasked.amount, 0)
  assert.equal(ordDetMasked.payable, 0)

  // 5f) Helium P1-3 & P2-2：非实收券退款（含 pay_method_id=NULL 历史回退原收款）下 #12 / #6 / #14 三表 0 分误差对账
  const o14 = ok(await post(A, '/bar/order/open', { tableId: tablesA[13].id, guests: 2 }), '开S14测试非实收退款')
  ok(await post(A, '/bar/order/place', {
    orderId: o14, items: [{ productId: pNormalA, quantity: 1 }], requestId: rid(),
  }), 'S14点1杯')
  const nonRevPay14 = await payExact(A, o14, CUSTOM, 5000, { clearTable: false, payMethodId: pmNonRevVoucherA })
  await payExact(A, o14, CASH, 5000, { clearTable: true })
  const refId14 = ok(await post(A, '/bar/pay/refund', {
    paymentId: nonRevPay14, amount: 2000, reason: '非实收券退20', shareMode: 2, requestId: rid(),
  }), 'S14退非实收券20元')
  // 模拟老退款未填 pay_method_id 但 count_in_rev=0，验证 #12/#6/#14 均回退原收款口径，三表 0 分误差
  sql(`UPDATE bar_refund SET pay_method_id = NULL WHERE id = ${refId14}`)
  const dailyAfterNullRef = ok(await get(A, '/bar/report/daily-summary', { fromDate: today, toDate: today }), '非实收退款后查每日汇总')
  const bizAfterNullRef = ok(await get(A, '/bar/report/biz', { fromDate: today, toDate: today }), '非实收退款后查营业报表')
  const discAfterNullRef = ok(await get(A, '/bar/report/discount', { fromDate: today, toDate: today }), '非实收退款后查优惠汇总')
  assert.equal(dailyAfterNullRef.days[0].actualRev, bizAfterNullRef.actualRev, '非实收退款后 #12 与 #6 actualRev 必须 0 分误差')
  assert.equal(dailyAfterNullRef.days[0].nonRevAmount, bizAfterNullRef.nonRevAmount, '非实收退款后 #12 与 #6 nonRevAmount 必须 0 分误差')
  assert.equal(dailyAfterNullRef.days[0].nonRevAmount, 13000, '非实收净额应为 S8(5000)+S13(5000)+S14(5000-2000)=13000')
  assert.equal(discAfterNullRef.totalDiscountAmount, bizAfterNullRef.discountAmount + bizAfterNullRef.nonRevAmount, '非实收退款(pay_method_id=NULL)后 #14 总优惠 === #6 discountAmount + nonRevAmount')
})
