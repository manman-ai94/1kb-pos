// v1.5.0 Slice 3 · 开台单号支付详情 + 桌台状况 3 层重构 + 会员交易记录精修（#1、#2、#5；K5，零改表，L3）
// 先红后绿 E2E：
//   1) #1 纯代金券抵清（关自动清台留桌 + 清台后 closed-list）：payDetails / paidMethodSummary 精准展示「代金券」与券码，
//      且严守财务红线（营业实收/看板/methodBreakdown 可退实收恒为 0）
//   2) #1 混合支付（代金券 + 微信 + 会员卡本赠拆分 + 结后部分退款）+ 同单按品独立付 vs 整单付 + hideOrderAmount 脱敏防泄密
//   3) #2 桌台状况 3 层重构：在座主显当前开台消费额(hasCurrentOpen / currentOpenConsumeAmount) + 翻台当日累计 +
//      takeOver 链合并为单轮账单 + 搭台子单独立标注 + 6 渠道必齐（微信/支付宝/现金/验券[团购+代金券]/会员本金/会员赠送）+
//      自定义支付方式 + 第 3 层 batches 按品付/整单合付标注 + 全店/逐账单 0 分恒等式 + 历史日 hasCurrentOpen=false + 双店隔离
//   4) #5 会员交易记录精修：仅 TYPE_SPEND 拼 itemsSummary，严格过滤 chargedQty = qty - voidQty - giftQty > 0
//      （彻底屏蔽手动赠品、开台例送、会员商品券、全退品），按品刷卡仅取 payment.markItems 对应商品并返回 paidItemIds，
//      productName 搜索同步对齐有效消费商品，双店隔离
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, addGroupon, payGroupon, setModules, sql, rid, bizToday } from './lib.mjs'

const WX = 1
const ALI = 2
const CASH = 3
const CUSTOM = 90

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, B
let cashierA, mktA, waiter1, waiter2, hideOrdStaffA
let areaA, tablesA = []
let tableB1
let catA, pWhisky, pSoda, pBeer, pOpenGift, pCouponDrink, gMeituanA, customPmIdA
let memberCardId, memberPhone

const nextTable = () => {
  const t = tablesA.shift()
  assert.ok(t, 'A 店测试桌台不足')
  return t
}

async function createVoucherTpl(faceValue, maxPerTable = 5, name = '门店代金券') {
  return ok(await post(A, '/bar/member/coupon-template-save', {
    name, couponType: 2, totalStock: 100, faceValue,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 0, thresholdAmount: 0, maxPerTable,
    allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), `建代金券模板 ${name}`)
}

async function createProductCouponTpl(productId, name = '会员赠饮券') {
  return ok(await post(A, '/bar/member/coupon-template-save', {
    name, couponType: 1, totalStock: 100, productId, quantity: 1,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    maxPerTable: 5, allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), `建商品券模板 ${name}`)
}

async function issueCoupons(tplId, qty = 1) {
  ok(await post(A, '/bar/member/coupon-issue', {
    cardIds: [memberCardId], items: [{ templateId: tplId, quantity: qty }], requestId: rid('iss'),
  }), '派发礼券')
  const list = ok(await get(A, '/bar/member/coupons', { phone: memberPhone }), '查会员礼券')
  return list.filter((c) => c.templateId === tplId && c.status === 0).slice(0, qty)
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'v150Slice3报表支付会员')
  ;({ A, B } = ctx.shops)

  await setModules(ctx.root, A, ['member', 'perf', 'promo', 'wine'], true)
  await setModules(ctx.root, B, ['member', 'perf'], true)

  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: '自动测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 25,
  }), '扩大A店账号上限')

  areaA = ok(await post(A, '/bar/area/create', { name: '主大厅' }), 'A建区域')
  const tIdsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'S', start: 1, count: 16, seats: 4 }), 'A建桌台')
  const rowsA = ok(await get(A, '/bar/table/list'), 'A查桌台')
  for (const id of tIdsA) {
    const r = rowsA.find((x) => x.id === id)
    tablesA.push({ id, no: r.no || r.tableNo })
  }

  const areaB = ok(await post(B, '/bar/area/create', { name: 'B大厅' }), 'B建区域')
  const [tIdB] = ok(await post(B, '/bar/table/batch-create', { areaId: areaB, prefix: 'B', start: 1, count: 2, seats: 4 }), 'B建桌台')
  tableB1 = { id: tIdB, no: 'B1' }

  catA = ok(await post(A, '/bar/category/create', { name: '酒水' }), 'A建分类')
  pWhisky = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '威士忌纯饮', price: 10000 }), '建威士忌100')
  pSoda = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '苏打水特调', price: 5000 }), '建苏打水50')
  pBeer = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '精酿扎啤', price: 6000 }), '建精酿60')
  pOpenGift = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '开台例送果盘', price: 3800 }), '建开台例送果盘')
  pCouponDrink = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '礼券特调鸡尾酒', price: 8800 }), '建礼券特调')

  gMeituanA = await addGroupon(A, {
    platform: 1, type: 1, name: '美团微醺套餐', price: 8800,
    contents: [{ qty: 1, productIds: [pBeer] }],
  })

  customPmIdA = ok(await post(A, '/bar/pay-method/create', {
    name: 'POS刷卡', perfRatio: 100, countInRev: true, allowRefund: true, posOrderOn: true, posTopupOn: true,
  }), 'A建POS刷卡')

  // B 店隔离数据
  const catB = ok(await post(B, '/bar/category/create', { name: 'B酒水' }), 'B建分类')
  const pB = ok(await post(B, '/bar/product/create', { categoryId: catB, name: 'B隔离香槟', price: 12000 }), 'B建商品')
  const oB = ok(await post(B, '/bar/order/open', { tableId: tableB1.id, guests: 2 }), 'B开台')
  ok(await post(B, '/bar/order/place', { orderId: oB, items: [{ productId: pB, quantity: 1 }], requestId: rid() }), 'B点单')
  ok(await post(B, '/bar/pay/pay', { orderId: oB, method: CASH, amount: 12000, clearTable: true, requestId: rid() }), 'B现金结清')

  cashierA = await addStaff(A, '收银小赵', {
    canShift: true, canRefund: true, canVoid: true, canGift: true, canCash: true, canSeeSales: true, canSeeBooks: true, discountFloor: 10,
  })
  mktA = await addStaff(A, '营销小美', { canSeeSales: true, canCash: true })
  waiter1 = await addStaff(A, '点单小周', { canCash: true, canGift: true })
  waiter2 = await addStaff(A, '点单阿凯', { canCash: true })
  hideOrdStaffA = await addStaff(A, '隐额员工', {
    canCash: true,
    extPerms: { hideOrderAmount: true, hideTableCardAmount: true, workbenchModules: ['member_txn'] },
  })

  memberPhone = '139' + String(Date.now()).slice(-8)
  ok(await post(A, '/bar/member/topup', {
    phone: memberPhone, name: '会员老陈', principal: 30000, gift: 10000, payMethod: WX, requestId: rid('tp'),
  }), '建测试会员卡(本300赠100)')
  memberCardId = ok(await get(A, '/bar/member/find', { phone: memberPhone }), '查测试会员卡').id

  // 默认关闭付款后自动清台，便于验证留桌与手工清台
  ok(await post(A, '/bar/shop/setting-save', { floatAmount: 0, autoClearAfterPay: false }), '关自动清台')
})

after(async () => {
  await ctx?.cleanup()
})

test('1. #1 纯代金券抵清（留桌 & 清台后 closed-list）：payDetails/paidMethodSummary 显「代金券」与券码，且营业实收与可退实收恒为 0', async () => {
  const pulse0 = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '初始看板实收')
  const t = nextTable()
  const oid = ok(await post(cashierA, '/bar/order/open', { tableId: t.id, guests: 2, staffId: mktA.id }), '开台S1')
  ok(await post(waiter1, '/bar/order/place', {
    orderId: oid, items: [{ productId: pWhisky, quantity: 1 }], requestId: rid(),
  }), '点100元威士忌')

  const tpl100 = await createVoucherTpl(10000, 5, '百元全场代金券')
  const [vc] = await issueCoupons(tpl100, 1)
  ok(await post(cashierA, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: oid, codes: [vc.code], confirmOverflow: false,
  }), '核销100元代金券全抵')

  // 1a) 在桌留桌态：/get 与 /open-details 均带出 payDetails 与 paidMethodSummary='代金券'
  const det = ok(await get(cashierA, '/bar/order/get', { id: oid }), '查留桌订单详情')
  assert.equal(det.voucherOff, 10000, 'order.voucherOff 应为 10000')
  assert.equal(det.paySummary, '代金券', '纯代金券抵清 order.paySummary 应为「代金券」')
  assert.ok(Array.isArray(det.payDetails) && det.payDetails.length === 1, '纯代金券 payDetails 应有 1 条')
  assert.equal(det.payDetails[0].voucher, true)
  assert.equal(det.payDetails[0].label, '代金券')
  assert.equal(det.payDetails[0].amount, 10000)
  assert.deepEqual(det.payDetails[0].codes, [vc.code])

  const b0 = det.batches[0]
  assert.equal(b0.paidMethodSummary, '代金券', '纯代金券留桌批次 paidMethodSummary 应为「代金券」')
  assert.ok(Array.isArray(b0.payDetails) && b0.payDetails.length === 1, '批次 payDetails 应含代金券行')
  assert.equal(b0.payDetails[0].voucher, true)
  assert.equal(b0.payDetails[0].amount, 10000)
  assert.deepEqual(b0.payDetails[0].codes, [vc.code])

  const openDetails = ok(await get(cashierA, '/bar/order/open-details'), '查 open-details')
  const hitOpen = openDetails.find((x) => x.id === oid)
  assert.ok(hitOpen, 'open-details 应包含留桌单')
  assert.equal(hitOpen.paySummary, '代金券')
  assert.equal(hitOpen.batches[0].paidMethodSummary, '代金券')
  assert.equal(hitOpen.payDetails[0].amount, 10000)

  // 1b) 清台正式结清后查 /closed-list：显「代金券」但财务实收恒 0
  ok(await post(cashierA, '/bar/order/clear', { orderId: oid }), '清台结清纯代金券单')
  const closed = ok(await get(cashierA, '/bar/order/closed-list'), '查今日已结列表')
  const row = closed.find((x) => x.id === oid && x.kind === 'settle')
  assert.ok(row, 'closed-list 应包含纯代金券结清单')
  assert.equal(row.payAmount, 0, '财务红线：纯代金券结清 payAmount=0')
  assert.equal(row.amount, 0, '财务红线：纯代金券结清 amount=0')
  assert.equal(row.voucherOff, 10000, 'closed-list 应透传 voucherOff=10000')
  assert.deepEqual(row.methodNames, ['代金券'], '纯代金券 methodNames 应为 [代金券]，不再是空/未收款')
  assert.ok(Array.isArray(row.payDetails) && row.payDetails.length === 1, 'closed-list 应含 payDetails')
  assert.equal(row.payDetails[0].voucher, true)
  assert.equal(row.payDetails[0].amount, 10000)
  assert.deepEqual(row.payDetails[0].codes, [vc.code])
  assert.equal((row.methodBreakdown || []).length, 0, '财务红线：代金券不可混入可退实收 methodBreakdown')

  // 核查看板与营业报表实收严格 0 增长
  const pulse1 = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '纯代金券后看板实收')
  assert.equal(pulse1.rev, pulse0.rev, '财务红线：门店代金券绝不计入营业实收')
})

test('2. #1 混合支付（代金券 + 微信 + 会员卡本赠拆分 + 结后部分退）+ 按品独立付 + hideOrderAmount 脱敏防泄密', async () => {
  const t = nextTable()
  const oid = ok(await post(cashierA, '/bar/order/open', { tableId: t.id, guests: 3, staffId: mktA.id }), '开台S2')
  // 2 份威士忌 = ¥200
  ok(await post(waiter1, '/bar/order/place', {
    orderId: oid, items: [{ productId: pWhisky, quantity: 2 }], requestId: rid(),
  }), '点200元')

  // 核销 40 元代金券 + 微信 60 + 会员卡 100（手填本金 70 + 赠金 30）
  const tpl40 = await createVoucherTpl(4000, 5, '40元立减券')
  const [vc40] = await issueCoupons(tpl40, 1)
  ok(await post(cashierA, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: oid, codes: [vc40.code], confirmOverflow: false,
  }), '核销40元代金券')
  const wxPayId = ok(await post(cashierA, '/bar/pay/pay', {
    orderId: oid, method: WX, amount: 6000, clearTable: false, requestId: rid(),
  }), '微信收60')
  ok(await post(cashierA, '/bar/pay/fake-confirm', { id: wxPayId, method: WX }), '确认微信60')
  const memPayId = ok(await post(cashierA, '/bar/member/pay', {
    orderId: oid, cardId: memberCardId, amount: 10000, fromPrincipal: 7000, fromGift: 3000, clearTable: true, requestId: rid(),
  }), '会员卡手填70本+30赠结清')

  // 结后退款：微信退 10 元（剩 50）、会员卡退 20 元（等比退本金 14 + 赠金 6 -> 净扣本金 56 + 赠金 24 = 80）
  ok(await post(cashierA, '/bar/pay/refund', {
    orderId: oid, paymentId: wxPayId, amount: 1000, reason: '微信退10', shareMode: 2, requestId: rid(),
  }), '微信退10')
  ok(await post(cashierA, '/bar/pay/refund', {
    orderId: oid, paymentId: memPayId, amount: 2000, reason: '会员卡退20', shareMode: 2, requestId: rid(),
  }), '会员卡退20')

  const det = ok(await get(cashierA, '/bar/order/get', { id: oid }), '查混合付详情')
  assert.equal(det.voucherOff, 4000)
  assert.ok(det.paySummary.includes('代金券') && det.paySummary.includes('微信') && det.paySummary.includes('会员卡'),
    `混合付 paySummary 应含代金券/微信/会员卡，实得：${det.paySummary}`)
  const dVoucher = det.payDetails.find((x) => x.voucher)
  const dWx = det.payDetails.find((x) => x.method === WX)
  const dMem = det.payDetails.find((x) => x.memberCard)
  assert.ok(dVoucher && dVoucher.amount === 4000 && dVoucher.codes.includes(vc40.code), '代金券行应精准 4000 且带券码')
  assert.ok(dWx && dWx.amount === 5000 && dWx.paidAmount === 6000 && dWx.refundedAmount === 1000, '微信净额应为 5000')
  assert.ok(dMem && dMem.amount === 8000 && dMem.memberPrincipal === 5600 && dMem.memberGift === 2400,
    `会员卡净扣本赠应为 5600/2400，实得 ${JSON.stringify(dMem)}`)

  const closed = ok(await get(cashierA, '/bar/order/closed-list'), '查混合付 closed-list')
  const crow = closed.find((x) => x.id === oid && x.kind === 'settle')
  assert.ok(crow && crow.voucherOff === 4000)
  assert.ok(crow.methodNames.includes('代金券')
    && crow.methodNames.some((n) => n.includes('微信'))
    && crow.methodNames.includes('会员卡'), `closed-list methodNames 应含代金券/微信/会员卡，实得 ${JSON.stringify(crow.methodNames)}`)
  const cMem = crow.payDetails.find((x) => x.memberCard)
  assert.ok(cMem && cMem.memberPrincipal === 5600 && cMem.memberGift === 2400, 'closed-list 会员卡也应精准拆本赠')

  // 2b) 按品独立付 + 整单付双批次测试
  const tSplit = nextTable()
  const oSplit = ok(await post(cashierA, '/bar/order/open', { tableId: tSplit.id, guests: 2 }), '开分批台')
  ok(await post(waiter1, '/bar/order/place', { orderId: oSplit, items: [{ productId: pSoda, quantity: 1 }], requestId: rid() }), '第1轮苏打水50')
  const detS0 = ok(await get(cashierA, '/bar/order/get', { id: oSplit }), '查第1轮明细')
  const item1Id = detS0.batches[0].items[0].id
  const wxItemPay = ok(await post(cashierA, '/bar/pay/pay-items', {
    orderId: oSplit, method: WX, itemIds: [item1Id], requestId: rid(),
  }), '第1轮按品微信付50')
  ok(await post(cashierA, '/bar/pay/fake-confirm', { id: wxItemPay, method: WX }), '确认按品微信50')
  ok(await post(waiter2, '/bar/order/place', { orderId: oSplit, items: [{ productId: pWhisky, quantity: 1 }], requestId: rid() }), '第2轮威士忌100')
  ok(await post(cashierA, '/bar/pay/pay', { orderId: oSplit, method: CASH, amount: 10000, clearTable: false, requestId: rid() }), '第2轮余款现金100结清')

  const detSplit = ok(await get(cashierA, '/bar/order/get', { id: oSplit }), '查双批次详情')
  const b1 = detSplit.batches.find((b) => b.batchNo === 1)
  const b2 = detSplit.batches.find((b) => b.batchNo === 2)
  assert.ok(b1.paidMethodSummary && b1.paidMethodSummary.includes('微信'), `按品独立付第1轮应显微信，实得 ${b1.paidMethodSummary}`)
  assert.equal(b1.wholeOrderPay, false)
  assert.equal(b1.payDetails.length, 1)
  assert.equal(b1.payDetails[0].method, WX)
  assert.equal(b1.payDetails[0].amount, 5000)
  assert.equal(b2.paidMethodSummary, '现金', '第2轮整单余款现金付应显现金')
  assert.equal(b2.payDetails.some((x) => x.method === CASH && x.amount === 10000), true)

  // 2c) hideOrderAmount 员工不可通过 payDetails / voucherOff 泄密
  const maskedDet = ok(await get(hideOrdStaffA, '/bar/order/get', { id: oid }), '隐额员工查详情')
  assert.equal(maskedDet.amountMasked, true)
  assert.equal(maskedDet.voucherOff, 0, 'hideOrderAmount 员工 voucherOff 必须归零')
  assert.equal((maskedDet.payDetails || []).length, 0, 'hideOrderAmount 员工 order.payDetails 必须清空')
  assert.ok(maskedDet.batches.every((b) => (b.payDetails || []).length === 0), 'hideOrderAmount 员工 batch.payDetails 必须清空')
  const maskedClosed = ok(await get(hideOrdStaffA, '/bar/order/closed-list'), '隐额员工查 closed-list')
  const mCrow = maskedClosed.find((x) => x.id === oid && x.kind === 'settle')
  assert.ok(mCrow && mCrow.amountMasked === true && mCrow.voucherOff === 0 && (mCrow.payDetails || []).length === 0,
    'hideOrderAmount 员工 closed-list payDetails 与 voucherOff 必须脱敏')

  ok(await post(cashierA, '/bar/order/clear', { orderId: oSplit }), '清分批台')
})

test('3. #2 桌台状况 3 层重构：在座主显当前开台 + 翻台累计 + takeOver 合并 + 搭台独立 + 6 渠道精确本赠拆解 + 0 分恒等式 + 历史日', async () => {
  const t = nextTable()
  // === 第 1 轮（开台 -> 结清留桌 -> takeOver 续点 -> 结清并清台）===
  const o1 = ok(await post(cashierA, '/bar/order/open', { tableId: t.id, guests: 4, staffId: mktA.id }), '开第1轮')
  ok(await post(waiter1, '/bar/order/place', {
    orderId: o1,
    items: [{ grouponId: gMeituanA, quantity: 1 }, { productId: pWhisky, quantity: 1 }], // 美团88 + 威士忌100
    requestId: rid(),
  }), '第1轮首单')
  const det1 = ok(await get(cashierA, '/bar/order/get', { id: o1 }), '查第1轮明细')
  const gItem1 = det1.batches[0].items.find((i) => i.grouponId === gMeituanA)
  ok(await payGroupon(cashierA, { orderId: o1, type: 1, itemId: gItem1.id, count: 1, codes: ['MT-S3-001'] }), '验美团券88')
  ok(await post(cashierA, '/bar/pay/pay', { orderId: o1, method: CASH, amount: 6000, clearTable: false, requestId: rid() }), '现金60')
  const aliPay1 = ok(await post(cashierA, '/bar/pay/pay', { orderId: o1, method: ALI, amount: 4000, clearTable: false, requestId: rid() }), '支付宝40结清留桌')
  ok(await post(cashierA, '/bar/pay/fake-confirm', { id: aliPay1, method: ALI }), '确认支付宝40')

  // 同客不走继续加单（触发 takeOver 续点，属于同一轮开台）
  ok(await post(waiter2, '/bar/order/place', {
    orderId: o1, items: [{ productId: pWhisky, quantity: 1 }], requestId: rid(),
  }), '同客续点威士忌100')
  const openAfterTake = ok(await get(cashierA, '/bar/order/open-list'), '查续点后在桌单')
  const o1Next = openAfterTake.find((x) => x.tableId === t.id && x.status === 0)
  assert.ok(o1Next && o1Next.id !== o1, '应生成 takeOver 续点新单')
  const tpl30 = await createVoucherTpl(3000, 5, '30元续点代金券')
  const [vc30] = await issueCoupons(tpl30, 1)
  ok(await post(cashierA, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: o1Next.id, codes: [vc30.code], confirmOverflow: false,
  }), '续点单核销30元代金券')
  ok(await post(cashierA, '/bar/member/pay', {
    orderId: o1Next.id, cardId: memberCardId, amount: 7000, fromPrincipal: 5000, fromGift: 2000, clearTable: true, requestId: rid(),
  }), '续点单会员卡50本+20赠结清并清台')

  // === 第 2 轮（仍在座！）+ 搭台 #1（已结清离桌）===
  const o2 = ok(await post(cashierA, '/bar/order/open', { tableId: t.id, guests: 2, staffId: mktA.id }), '开第2轮在座')
  ok(await post(waiter1, '/bar/order/place', {
    orderId: o2, items: [{ productId: pSoda, quantity: 1 }], requestId: rid(),
  }), '第2轮第1次下单50')
  const det2a = ok(await get(cashierA, '/bar/order/get', { id: o2 }), '查第2轮第1次')
  const sodaItem2 = det2a.batches[0].items[0].id
  const wxItem2 = ok(await post(cashierA, '/bar/pay/pay-items', {
    orderId: o2, method: WX, itemIds: [sodaItem2], requestId: rid(),
  }), '第2轮第1次按品微信50')
  ok(await post(cashierA, '/bar/pay/fake-confirm', { id: wxItem2, method: WX }), '确认微信50')
  ok(await post(waiter2, '/bar/order/place', {
    orderId: o2, items: [{ productId: pWhisky, quantity: 1 }], requestId: rid(),
  }), '第2轮第2次下单100后结未付')

  // 搭台子单 #1：点 60 元，POS刷卡结清并清子单
  const oSub = ok(await post(cashierA, '/bar/order/sub-open', { id: o2, guests: 2 }), '开搭台#1')
  ok(await post(waiter1, '/bar/order/place', {
    orderId: oSub, items: [{ productId: pBeer, quantity: 1 }], requestId: rid(),
  }), '搭台#1点60元精酿')
  ok(await post(cashierA, '/bar/pay/pay', {
    orderId: oSub, method: CUSTOM, payMethodId: customPmIdA, amount: 6000, clearTable: true, requestId: rid(),
  }), '搭台#1 POS刷卡60结清离桌')

  const rep = ok(await get(A, '/bar/report/table-status'), '查桌台状况3层')
  const row = rep.tables.find((x) => x.tableNo === t.no)
  assert.ok(row, `应包含桌台 ${t.no}`)

  // 第 1 层断言：在座主显当前开台(15000)，当日累计(25800 + 15000 + 6000 = 46800)
  assert.equal(row.hasCurrentOpen, true, '第2轮主单仍在座 -> hasCurrentOpen=true')
  assert.equal(row.currentOpenConsumeAmount, 15000, '当前开台消费额应仅含在座主单 15000（不含第1轮已清台与已离桌搭台）')
  assert.equal(row.totalConsumeAmount, 46800, '当日累计消费额应为 25800 + 15000 + 6000 = 46800')
  assert.equal(row.turnoverCount, 1, '第1轮takeOver合并为1轮 + 第2轮 = 翻台1次')

  // 第 2 层断言：bills 共 3 张（第1轮主单、第2轮主单、搭台#1）
  assert.ok(Array.isArray(row.bills) && row.bills.length === 3, `应有 3 张账单，实得 ${row.bills?.length}`)
  const bill1 = row.bills.find((b) => !b.subBill && b.orderIds.includes(o1))
  const bill2 = row.bills.find((b) => !b.subBill && b.orderIds.includes(o2))
  const billSub = row.bills.find((b) => b.subBill && b.orderIds.includes(oSub))
  assert.ok(bill1 && bill2 && billSub, '应精确拆出第1轮主单、第2轮主单、搭台#1')

  // 第 1 轮主单合并了 o1 + o1Next，6 渠道严格齐备且精确
  assert.ok(bill1.orderIds.includes(o1) && bill1.orderIds.includes(o1Next.id), 'takeOver 链应合并为同一张账单')
  assert.equal(bill1.onTable, false)
  assert.equal(bill1.settled, true)
  assert.equal(bill1.wechatAmount, 0)
  assert.equal(bill1.alipayAmount, 4000)
  assert.equal(bill1.cashAmount, 6000)
  assert.equal(bill1.grouponAmount, 8800)
  assert.equal(bill1.voucherOffAmount, 3000)
  assert.equal(bill1.couponAmount, 11800, '验券总额 = 团购8800 + 代金券3000 = 11800')
  assert.equal(bill1.memberPrincipalAmount, 5000, '会员本金精确拆出 5000')
  assert.equal(bill1.memberGiftAmount, 2000, '会员赠送精确拆出 2000')
  assert.equal(bill1.otherAmount, 0)
  assert.equal(bill1.paidAmount, 25800, '实付总额 = 4000+6000+8800+5000+2000 = 25800（绝不含代金券3000）')
  assert.equal(bill1.batches.length, 2, '第1轮账单应含 2 次下单批次')
  // 第 3 层断言：第1轮第2批（整单代金券+会员卡合付）应标注整单合付
  const b1Second = bill1.batches.find((b) => b.orderId === o1Next.id)
  assert.ok(b1Second && b1Second.payMode === 'whole_order' && b1Second.payText.includes('整单合付'),
    `续点整单合付批次应标整单合付，实得 ${JSON.stringify(b1Second)}`)

  // 第 2 轮主单（在座）：第1批按品微信付，第2批后结未付
  assert.equal(bill2.onTable, true)
  assert.equal(bill2.settled, false)
  assert.equal(bill2.consumeAmount, 15000)
  assert.equal(bill2.wechatAmount, 5000)
  assert.equal(bill2.pendingPayAmount, 10000)
  assert.equal(bill2.batches.length, 2)
  const b2ItemPaid = bill2.batches.find((b) => b.batchNo === 1)
  const b2Unpaid = bill2.batches.find((b) => b.batchNo === 2)
  assert.equal(b2ItemPaid.payMode, 'item_paid', '按品微信付应标 item_paid')
  assert.ok(b2ItemPaid.payText.includes('微信'), `按品付 payText 应含微信，实得 ${b2ItemPaid.payText}`)
  assert.equal(b2Unpaid.payMode, 'unpaid')
  assert.equal(b2Unpaid.payText, '后结未付')

  // 搭台 #1 独立标注 + 自定义 POS 刷卡
  assert.equal(billSub.subBill, true)
  assert.equal(billSub.subNo, 1)
  assert.equal(billSub.onTable, false)
  assert.equal(billSub.otherAmount, 6000)
  assert.ok(billSub.otherChannels.some((c) => c.label.includes('POS刷卡') && c.amount === 6000))

  // 全店 3 层 0 分恒等式校验
  for (const tb of rep.tables) {
    const sumConsume = tb.bills.reduce((s, b) => s + b.consumeAmount, 0)
    const sumPaid = tb.bills.reduce((s, b) => s + b.paidAmount, 0)
    const sumOpen = tb.bills.filter((b) => b.onTable).reduce((s, b) => s + b.consumeAmount, 0)
    assert.equal(sumConsume, tb.totalConsumeAmount, `${tb.tableNo} bills.consumeAmount 之和 === totalConsumeAmount`)
    assert.equal(sumPaid, tb.paidAmount, `${tb.tableNo} bills.paidAmount 之和 === paidAmount`)
    assert.equal(sumOpen, tb.currentOpenConsumeAmount, `${tb.tableNo} 在座账单之和 === currentOpenConsumeAmount`)
    assert.equal(tb.hasCurrentOpen, tb.bills.some((b) => b.onTable))
    for (const b of tb.bills) {
      const chPaidSum = b.wechatAmount + b.alipayAmount + b.cashAmount + b.grouponAmount
        + b.memberPrincipalAmount + b.memberGiftAmount + b.otherAmount
      assert.equal(chPaidSum, b.paidAmount, `${tb.tableNo}#${b.billKey} 实付渠道之和 === bill.paidAmount`)
      assert.equal(b.couponAmount, b.grouponAmount + b.voucherOffAmount, `${tb.tableNo}#${b.billKey} couponAmount === groupon + voucherOff`)
    }
  }
  assert.ok(!rep.tables.some((x) => x.tableNo === 'B1'), '双店隔离：B1 不可渗入 A 店桌台状况')

  // 历史日查询：hasCurrentOpen 恒为 false，currentOpenConsumeAmount 恒为 0
  const todayStr = bizToday()
  const dt = new Date(todayStr + 'T12:00:00Z')
  dt.setUTCDate(dt.getUTCDate() - 1)
  const yestStr = dt.toISOString().slice(0, 10)
  // 将一张新建并结清的测试单批次改为昨日营业日模拟历史日
  const tHist = nextTable()
  const oHist = ok(await post(cashierA, '/bar/order/open', { tableId: tHist.id, guests: 2 }), '开历史模拟桌')
  ok(await post(waiter1, '/bar/order/place', { orderId: oHist, items: [{ productId: pSoda, quantity: 1 }], requestId: rid() }), '历史模拟下单')
  sql(`update bar_order_batch set biz_date = '${yestStr}' where order_id = ${Number(oHist)} and tenant_id = ${Number(A.tenantId)}`)
  const repYest = ok(await get(A, '/bar/report/table-status', { date: yestStr }), '查昨日桌台状况')
  const rowHist = repYest.tables.find((x) => x.tableNo === tHist.no)
  assert.ok(rowHist, '昨日桌台状况应含历史单')
  assert.equal(rowHist.hasCurrentOpen, false, '历史日严禁判为当前在座')
  assert.equal(rowHist.currentOpenConsumeAmount, 0, '历史日 currentOpenConsumeAmount 恒为 0')
  assert.equal(rowHist.totalConsumeAmount, 5000)

  // 清理测试遗留在座单
  ok(await post(cashierA, '/bar/pay/pay', { orderId: o2, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '清第2轮在座单')
  ok(await post(cashierA, '/bar/pay/pay', { orderId: oHist, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '清历史模拟单')
})

test('4. #5 会员交易记录精修：仅 TYPE_SPEND 拼 itemsSummary，过滤赠品/例送/会员券/退品，按品刷卡仅取对应商品', async () => {
  // 配置开台例送规则，验证开台例送不进入会员交易记录消费摘要
  const t = nextTable()
  const o = ok(await post(cashierA, '/bar/order/open', { tableId: t.id, guests: 2, staffId: mktA.id }), '开S5会员精修桌')
  // 下单：威士忌×2（后赠1份 -> 仅1份收费）、苏打水×2（后全退 -> 0收费）、精酿×3（全收费）
  ok(await post(waiter1, '/bar/order/place', {
    orderId: o,
    items: [
      { productId: pWhisky, quantity: 2 },
      { productId: pSoda, quantity: 2 },
      { productId: pBeer, quantity: 3 },
    ],
    requestId: rid(),
  }), '点正价+待赠+待退商品')
  // 手动插入一行 open_gift=1 模拟开台例送（0元赠品）
  ok(await post(cashierA, '/bar/order/place-gift', {
    orderId: o, items: [{ productId: pOpenGift, quantity: 1 }], requestId: rid(),
  }), '落例送果盘')
  // 核销会员商品券（¥0 赠饮）
  const prodCouponTpl = await createProductCouponTpl(pCouponDrink, '鸡尾酒商品券')
  const [pc] = await issueCoupons(prodCouponTpl, 1)
  ok(await post(cashierA, '/bar/order/groupon-scan-verify', {
    orderId: o, code: pc.code, requestId: rid(),
  }), '核销会员商品券')

  const det0 = ok(await get(cashierA, '/bar/order/get', { id: o }), '查S5明细')
  const allItems = det0.batches.flatMap((b) => b.items)
  const itemWhisky = allItems.find((i) => i.productId === pWhisky)
  const itemSoda = allItems.find((i) => i.productId === pSoda)
  const itemBeer = allItems.find((i) => i.productId === pBeer)
  const itemOpenGift = allItems.find((i) => i.productId === pOpenGift)
  // 将果盘标为 open_gift=1 验证开台例送剔除
  sql(`update bar_order_item set open_gift = b'1' where id = ${Number(itemOpenGift.id)} and tenant_id = ${Number(A.tenantId)}`)
  // 威士忌送 1 份（剩 1 份收费 ¥100），苏打水全退 2 份（0 收费）
  ok(await post(cashierA, '/bar/order/gift-item', { itemId: itemWhisky.id, quantity: 1, reason: '熟客送1杯', requestId: rid() }), '赠1份威士忌')
  ok(await post(cashierA, '/bar/order/void-item', { itemId: itemSoda.id, quantity: 2, reason: '不要苏打水', requestId: rid() }), '全退苏打水')

  // 4a) 按品刷会员卡：仅付 itemWhisky（1 份收费 ¥100）
  const memItemPayId = ok(await post(cashierA, '/bar/member/pay', {
    orderId: o, cardId: memberCardId, itemIds: [itemWhisky.id], amount: 10000, requestId: rid(),
  }), '按品会员卡付威士忌100')
  assert.ok(memItemPayId > 0)

  // 4b) 整单余款刷会员卡（仅剩精酿×3 = ¥180）
  // 先补充一点会员卡余额确保足够
  const topupId = ok(await post(cashierA, '/bar/member/topup', {
    phone: memberPhone, name: '会员老陈', principal: 20000, gift: 0, payMethod: CASH, tableNo: t.no, tableOrderId: o, requestId: rid(),
  }), '桌台补充200')
  const memWholePayId = ok(await post(cashierA, '/bar/member/pay', {
    orderId: o, cardId: memberCardId, amount: 18000, clearTable: true, requestId: rid(),
  }), '整单余款会员卡付180结清')
  // 结后退 20 元回卡（产生 TYPE_BACK 记录）
  ok(await post(cashierA, '/bar/pay/refund', {
    orderId: o, paymentId: memWholePayId, amount: 2000, reason: '退回卡20', shareMode: 2, requestId: rid(),
  }), '退20元回卡')

  const rows = ok(await get(A, '/bar/member/txn-query', { tableNo: t.no }), '查S5桌会员交易记录')
  const rowItemSpend = rows.find((r) => r.type === 2 && Math.abs((r.principalDelta || 0) + (r.giftDelta || 0)) === 10000)
  const rowWholeSpend = rows.find((r) => r.type === 2 && Math.abs((r.principalDelta || 0) + (r.giftDelta || 0)) === 18000)
  const rowBack = rows.find((r) => r.type === 3)
  const rowTopup = rows.find((r) => r.id === topupId)

  assert.ok(rowItemSpend && rowWholeSpend && rowBack && rowTopup, '应查到按品扣卡/整单扣卡/退回卡/充值共4条记录')

  // 按品刷卡：严格只包含 markItems 命中的威士忌×1（非×2，不含精酿/苏打水/果盘/礼券特调）
  assert.equal(rowItemSpend.itemsSummary, '威士忌纯饮×1', `按品刷卡 itemsSummary 必须精确为「威士忌纯饮×1」，实得：${rowItemSpend.itemsSummary}`)
  assert.deepEqual(rowItemSpend.paidItemIds, [itemWhisky.id], '按品刷卡应返回 paidItemIds=[itemWhisky.id]')

  // 整单余款扣卡：自动排除同单已被按品刷卡买断的 itemWhisky，仅含余款商品精酿×3；严禁出现苏打水、例送果盘、礼券特调
  assert.equal(rowWholeSpend.itemsSummary, '精酿扎啤×3',
    `整单余款扣卡 itemsSummary 应排除已按品买断项并仅含「精酿扎啤×3」，实得：${rowWholeSpend.itemsSummary}`)
  assert.deepEqual(rowWholeSpend.paidItemIds, [itemBeer.id], '整单余款扣卡应透传余款 paidItemIds=[itemBeer.id]')
  assert.ok(!rowWholeSpend.itemsSummary.includes('苏打水'), '全退商品严禁出现在 itemsSummary')
  assert.ok(!rowWholeSpend.itemsSummary.includes('果盘'), '开台例送严禁出现在 itemsSummary')
  assert.ok(!rowWholeSpend.itemsSummary.includes('礼券特调'), '会员商品券严禁出现在 itemsSummary')

  // 非 TYPE_SPEND（TYPE_BACK / TYPE_TOPUP）严禁拼 itemsSummary；TYPE_BACK 同步透传 paidItemIds 供前端详情精滤
  assert.equal(rowBack.itemsSummary, null, 'TYPE_BACK 退回卡记录 itemsSummary 必须为 null')
  assert.deepEqual(rowBack.paidItemIds, [itemBeer.id], 'TYPE_BACK 应透传对应商品 paidItemIds')
  assert.equal(rowTopup.itemsSummary, null, 'TYPE_TOPUP 充值记录 itemsSummary 必须为 null')

  // 按商品名筛选同步遵守有效消费商品与 markItems 过滤
  const hitVoidedProd = ok(await get(A, '/bar/member/txn-query', { tableNo: t.no, productName: '苏打水' }), '搜全退商品')
  assert.equal(hitVoidedProd.length, 0, '全退商品不应搜出任何会员消费记录')
  const hitGiftProd = ok(await get(A, '/bar/member/txn-query', { tableNo: t.no, productName: '礼券特调' }), '搜商品券赠饮')
  assert.equal(hitGiftProd.length, 0, '纯商品券赠饮不应搜出任何会员消费记录')
  const hitBeer = ok(await get(A, '/bar/member/txn-query', { tableNo: t.no, productName: '精酿' }), '搜精酿')
  assert.equal(hitBeer.length, 1, '搜精酿仅应命中整单扣卡那笔，不命中只付了威士忌的按品刷卡与退回卡')
  assert.equal(hitBeer[0].id, rowWholeSpend.id)
})

test('5. Carbon P0-1 回归：纯代金券结清单原位全退拦截在柜存酒 + 释放代金券 + fullReversed/禁复台 + 桌台状况踢除', async () => {
  const t = nextTable()
  const oid = ok(await post(cashierA, '/bar/order/open', { tableId: t.id, guests: 2, staffId: mktA.id }), '开纯券全退桌')
  ok(await post(waiter1, '/bar/order/place', {
    orderId: oid, items: [{ productId: pWhisky, quantity: 1 }], requestId: rid(),
  }), '点威士忌100')

  // 关联本单存酒 1 瓶
  const [wineId] = ok(await post(cashierA, '/bar/wine/store', {
    customerName: '老陈', customerPhone: memberPhone, orderId: oid, productId: pWhisky,
    remain: 100, count: 1, days: 30, requestId: rid(),
  }), '本单存酒1瓶')

  // 纯代金券 100% 抵清并清台
  const tpl100 = await createVoucherTpl(10000, 5, '纯券冲回百元券')
  const [vc] = await issueCoupons(tpl100, 1)
  ok(await post(cashierA, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: oid, codes: [vc.code], confirmOverflow: false,
  }), '核销百元券全抵')
  ok(await post(cashierA, '/bar/order/clear', { orderId: oid }), '清台结清纯代金券单')

  // 有在柜存酒时，纯代金券单调用 refund-all 必须被存酒防薅钩子硬拦截！
  const blocked = await post(cashierA, '/bar/pay/refund-all', {
    orderId: oid, reason: '纯券全退测试', requestId: rid(),
  })
  assert.notEqual(blocked.code, 0, '纯代金券单关联在柜存酒时 refund-all 严禁放行')

  // 店主作废存酒后，再次原位全退成功并释放代金券回会员券包
  ok(await post(A, '/bar/wine/void', { id: wineId, reason: '全退前先作废存酒' }), '店主作废存酒')
  const refunded = ok(await post(cashierA, '/bar/pay/refund-all', {
    orderId: oid, reason: '纯券全退释放', requestId: rid(),
  }), '无存酒后纯代金券单原位全退')
  assert.equal(refunded, 0, '纯代金券原位全退不涉实收，返回 0 分')

  // 代金券必须恢复 UNUSED (status=0)
  const couponsAfter = ok(await get(A, '/bar/member/coupons', { phone: memberPhone }), '查释放后代金券')
  const releasedVc = couponsAfter.find((c) => c.code === vc.code)
  assert.ok(releasedVc && releasedVc.status === 0, '原位全退后门店代金券应退回会员券包(status=0)')

  // closed-list 必须显 fullReversed=true、canReopenTable=false、methodNames=['代金券']、voucherOff=0
  const closed = ok(await get(cashierA, '/bar/order/closed-list'), '查纯券全退后 closed-list')
  const row = closed.find((x) => x.id === oid && x.kind === 'settle')
  assert.ok(row, 'closed-list 仍留痕该纯券单')
  assert.equal(row.fullReversed, true, '纯代金券全退后 fullReversed 必须为 true')
  assert.equal(row.canReopenTable, false, '纯代金券全退后严禁复台')
  assert.equal(row.voucherOff, 0, '释放后当前有效 voucherOff 应为 0')
  assert.deepEqual(row.methodNames, ['代金券'], '全退留痕仍保留「代金券」标签而非未收款')

  // 直接调 /bar/order/reopen-table 必须被服务端拦截
  const reopenAttempt = await post(A, '/bar/order/reopen-table', { orderId: oid })
  assert.notEqual(reopenAttempt.code, 0, '纯代金券已原位全退单直接调 reopen-table 必须被后端拦截')

  // 桌台状况报表应将该已全退纯券单视为 fullyRefunded 剔除
  const rep = ok(await get(A, '/bar/report/table-status'), '查纯券全退后桌台状况')
  assert.ok(!rep.tables.some((x) => x.tableNo === t.no), `全退纯券单所在桌 ${t.no} 不应再计入桌台状况`)
})

test('6. Carbon P0-2 & Helium P1-3 回归：桌台状况 hideOrderAmount 脱敏防排序侧信道 + 混合单单通道全退后 methodNames/payDetails 一致', async () => {
  // 6a) 建带 rpt_table + hideOrderAmount 员工，验证桌台状况三层全脱敏且不按消费额排序泄露
  const tLow = nextTable()
  const tHigh = nextTable()
  const oLow = ok(await post(cashierA, '/bar/order/open', { tableId: tLow.id, guests: 2 }), '开低消费桌')
  ok(await post(waiter1, '/bar/order/place', { orderId: oLow, items: [{ productId: pSoda, quantity: 1 }], requestId: rid() }), '点50')
  ok(await post(cashierA, '/bar/pay/pay', { orderId: oLow, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '现金50结清')

  const oHigh = ok(await post(cashierA, '/bar/order/open', { tableId: tHigh.id, guests: 2 }), '开高消费桌')
  ok(await post(waiter1, '/bar/order/place', { orderId: oHigh, items: [{ productId: pWhisky, quantity: 4 }], requestId: rid() }), '点400')
  ok(await post(cashierA, '/bar/pay/pay', { orderId: oHigh, method: CASH, amount: 40000, clearTable: true, requestId: rid() }), '现金400结清')

  const hideTblStaff = await addStaff(A, '隐额看桌台', {
    canCash: true, canSeeSales: true,
    extPerms: { hideOrderAmount: true, workbenchModules: ['rpt_table'] },
  })
  const maskedRep = ok(await get(hideTblStaff, '/bar/report/table-status'), '隐额员工查桌台状况')
  assert.equal(maskedRep.amountMasked, true, '隐额员工 table-status 必须标 amountMasked=true')
  assert.equal(maskedRep.summary.totalConsumeAmount, 0)
  assert.equal(maskedRep.summary.paidAmount, 0)
  assert.equal(maskedRep.summary.pendingPayAmount, 0)
  for (const area of maskedRep.areas) {
    assert.equal(area.summary.totalConsumeAmount, 0)
    assert.equal(area.summary.paidAmount, 0)
  }
  for (const tb of maskedRep.tables) {
    assert.equal(tb.totalConsumeAmount, 0)
    assert.equal(tb.currentOpenConsumeAmount, 0)
    assert.equal(tb.paidAmount, 0)
    assert.equal(tb.paidBreakdown.length, 0)
    for (const b of tb.bills) {
      assert.equal(b.consumeAmount, 0)
      assert.equal(b.paidAmount, 0)
      assert.equal(b.wechatAmount, 0)
      assert.equal(b.cashAmount, 0)
      assert.equal(b.couponAmount, 0)
      assert.equal(b.memberPrincipalAmount, 0)
      assert.equal(b.memberGiftAmount, 0)
      assert.equal(b.otherAmount, 0)
      assert.equal(b.otherChannels.length, 0)
      for (const bt of b.batches) {
        assert.equal(bt.amount, 0)
        assert.equal(bt.payChannels.length, 0)
        for (const it of bt.items) assert.equal(it.amount, 0)
      }
    }
  }
  // 排序侧信道校验：两张单轮桌 tLow(桌号小、金额低) 在脱敏态按桌号自然升序排在 tHigh(桌号大、金额高) 前面
  const idxLow = maskedRep.tables.findIndex((x) => x.tableNo === tLow.no)
  const idxHigh = maskedRep.tables.findIndex((x) => x.tableNo === tHigh.no)
  assert.ok(idxLow >= 0 && idxHigh >= 0 && idxLow < idxHigh,
    `脱敏态不得按消费额排序泄露高低（tLow=${tLow.no}@${idxLow}, tHigh=${tHigh.no}@${idxHigh}）`)

  // 6b) Helium P1-3 / Carbon P1-5：混合单（代金券40 + 微信60 + 现金100）微信全退后 methodNames/methods 与 payDetails 严格一致
  const tMix = nextTable()
  const oMix = ok(await post(cashierA, '/bar/order/open', { tableId: tMix.id, guests: 2 }), '开混合单通道全退桌')
  ok(await post(waiter1, '/bar/order/place', { orderId: oMix, items: [{ productId: pWhisky, quantity: 2 }], requestId: rid() }), '点200')
  const tpl40 = await createVoucherTpl(4000, 5, '40元混付全退券')
  const [vc40] = await issueCoupons(tpl40, 1)
  ok(await post(cashierA, '/bar/member/coupon-redeem-voucher-batch', { orderId: oMix, codes: [vc40.code], confirmOverflow: false }), '核销40券')
  const wxId = ok(await post(cashierA, '/bar/pay/pay', { orderId: oMix, method: WX, amount: 6000, clearTable: false, requestId: rid() }), '微信60')
  ok(await post(cashierA, '/bar/pay/fake-confirm', { id: wxId, method: WX }), '确认微信60')
  ok(await post(cashierA, '/bar/pay/pay', { orderId: oMix, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '现金100结清')

  // 将微信 60 整笔退光（现金 100 与代金券 40 仍在）
  ok(await post(cashierA, '/bar/pay/refund', { orderId: oMix, paymentId: wxId, amount: 6000, reason: '微信单通道全退', shareMode: 2, requestId: rid() }), '退光微信60')
  const closed = ok(await get(cashierA, '/bar/order/closed-list'), '查单通道全退后 closed-list')
  const crow = closed.find((x) => x.id === oMix && x.kind === 'settle')
  assert.ok(crow, '应查到混合单')
  assert.equal(crow.fullReversed, false)
  assert.deepEqual(crow.methods, [CASH], `微信全退后 methods 应仅剩 [CASH]，实得 ${JSON.stringify(crow.methods)}`)
  assert.deepEqual(crow.methodNames, ['代金券', '现金'], `微信全退后 methodNames 应与 payDetails 一致为 ['代金券','现金']，实得 ${JSON.stringify(crow.methodNames)}`)
  assert.equal(crow.payDetails.some((d) => d.method === WX), false, '微信全退后 payDetails 不应含微信行')
})

test('7. Helium P1-1 & Carbon P1-2/P1-3 回归：跨批按品分账精准按占比拆额 + K1 纯券留桌已结态 + 0批次低消在座桌入表', async () => {
  // 7a) 跨批按品分账：第1批50 + 第2批100 合并一笔 pay-items(CASH 150)，第3批60 未付
  const tCross = nextTable()
  const oCross = ok(await post(cashierA, '/bar/order/open', { tableId: tCross.id, guests: 2 }), '开跨批分账桌')
  ok(await post(waiter1, '/bar/order/place', { orderId: oCross, items: [{ productId: pSoda, quantity: 1 }], requestId: rid() }), '第1批50')
  ok(await post(waiter1, '/bar/order/place', { orderId: oCross, items: [{ productId: pWhisky, quantity: 1 }], requestId: rid() }), '第2批100')
  ok(await post(waiter2, '/bar/order/place', { orderId: oCross, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), '第3批60')
  const det0 = ok(await get(cashierA, '/bar/order/get', { id: oCross }), '查3批明细')
  const id1 = det0.batches.find((b) => b.batchNo === 1).items[0].id
  const id2 = det0.batches.find((b) => b.batchNo === 2).items[0].id
  ok(await post(cashierA, '/bar/pay/pay-items', { orderId: oCross, method: CASH, itemIds: [id1, id2], requestId: rid() }), '跨批现金按品付150')

  const detCross = ok(await get(cashierA, '/bar/order/get', { id: oCross }), '查跨批详情')
  const cb1 = detCross.batches.find((b) => b.batchNo === 1)
  const cb2 = detCross.batches.find((b) => b.batchNo === 2)
  const cb3 = detCross.batches.find((b) => b.batchNo === 3)
  assert.equal(cb1.payDetails.length, 1)
  assert.equal(cb1.payDetails[0].amount, 5000, '跨批按品付第1批 payDetails 必须按占比拆为 5000，而非整笔 15000')
  assert.equal(cb2.payDetails.length, 1)
  assert.equal(cb2.payDetails[0].amount, 10000, '跨批按品付第2批 payDetails 必须按占比拆为 10000，而非整笔 15000')
  assert.equal(cb3.payDetails.length, 0, '第3批未付应无 payDetails')

  // 7b) K1 纯代金券抵清留桌（STATUS_OPEN, settled_mark=1）
  const tK1 = nextTable()
  const oK1 = ok(await post(cashierA, '/bar/order/open', { tableId: tK1.id, guests: 2 }), '开K1纯券留桌')
  ok(await post(waiter1, '/bar/order/place', { orderId: oK1, items: [{ productId: pWhisky, quantity: 1 }], requestId: rid() }), '点100')
  const tplK1 = await createVoucherTpl(10000, 5, 'K1留桌百元券')
  const [vcK1] = await issueCoupons(tplK1, 1)
  ok(await post(cashierA, '/bar/member/coupon-redeem-voucher-batch', { orderId: oK1, codes: [vcK1.code], confirmOverflow: false }), 'K1纯券抵清留桌')

  // 7c) 0 批次在座低消桌（仅开台未点单但有低消）
  const tZero = nextTable()
  sql(`update bar_table set min_spend = 20000 where id = ${Number(tZero.id)} and tenant_id = ${Number(A.tenantId)}`)
  const oZero = ok(await post(cashierA, '/bar/order/open', { tableId: tZero.id, guests: 2 }), '开0批次低消桌')

  const rep = ok(await get(A, '/bar/report/table-status'), '查桌台状况校验7a/7b/7c')

  // 校验 7a：跨批按品分账第1/2批必须标 item_paid 且拆额精准，绝不误判 unpaid
  const rowCross = rep.tables.find((x) => x.tableNo === tCross.no)
  assert.ok(rowCross, '应查到跨批分账桌')
  const tbBatches = rowCross.bills[0].batches
  const rb1 = tbBatches.find((b) => b.batchNo === 1)
  const rb2 = tbBatches.find((b) => b.batchNo === 2)
  const rb3 = tbBatches.find((b) => b.batchNo === 3)
  assert.equal(rb1.payMode, 'item_paid', '跨批按品付第1批必须为 item_paid')
  assert.equal(rb1.payChannels[0].amount, 5000, '跨批第1批渠道额应为 5000')
  assert.equal(rb2.payMode, 'item_paid', '跨批按品付第2批必须为 item_paid')
  assert.equal(rb2.payChannels[0].amount, 10000, '跨批第2批渠道额应为 10000')
  assert.equal(rb3.payMode, 'unpaid', '第3批未付应为 unpaid')
  assert.equal(rb3.payText, '后结未付')

  // 校验 7b：K1 纯券留桌判为已结（settled=true、已结未清台、代金券抵清）
  const rowK1 = rep.tables.find((x) => x.tableNo === tK1.no)
  assert.ok(rowK1, '应查到K1纯券留桌')
  assert.equal(rowK1.hasCurrentOpen, true)
  assert.equal(rowK1.settled, true, 'K1 纯代金券抵清留桌应判为已结')
  assert.equal(rowK1.bills[0].settled, true)
  assert.equal(rowK1.bills[0].statusText, '已结未清台')
  assert.equal(rowK1.bills[0].batches[0].payMode, 'whole_order')
  assert.equal(rowK1.bills[0].batches[0].payText, '代金券抵清')

  // 校验 7c：0 批次在座低消桌纳入今日 table-status
  const rowZero = rep.tables.find((x) => x.tableNo === tZero.no)
  assert.ok(rowZero, '0批次在座低消桌必须纳入今日 table-status')
  assert.equal(rowZero.hasCurrentOpen, true)
  assert.equal(rowZero.pendingPayAmount, 20000)

  // 清理在座测试桌
  ok(await post(cashierA, '/bar/pay/pay', { orderId: oCross, method: CASH, amount: 6000, clearTable: true, requestId: rid() }), '清跨批桌')
  ok(await post(cashierA, '/bar/order/clear', { orderId: oK1 }), '清K1桌')
  ok(await post(cashierA, '/bar/order/cancel', { id: oZero }), '撤0批次低消桌')
})

test('8. Carbon P1-4 & Helium P1-2 回归：会员交易记录严踢团购套餐(KIND_SET) + 按品刷卡全退后 paidItemIds 返回空数组而非 null', async () => {
  // 8a) 同单含团购套餐(KIND_SET) + 正常商品，会员卡消费严禁将团购套餐混入 itemsSummary
  const tGrp = nextTable()
  const oGrp = ok(await post(cashierA, '/bar/order/open', { tableId: tGrp.id, guests: 2 }), '开团购+会员桌')
  ok(await post(waiter1, '/bar/order/place', {
    orderId: oGrp,
    items: [{ grouponId: gMeituanA, quantity: 1 }, { productId: pWhisky, quantity: 1 }],
    requestId: rid(),
  }), '点团购88+威士忌100')
  const detG = ok(await get(cashierA, '/bar/order/get', { id: oGrp }), '查团购单明细')
  const gItem = detG.batches[0].items.find((i) => i.grouponId === gMeituanA)
  const wItem = detG.batches[0].items.find((i) => i.productId === pWhisky)
  ok(await payGroupon(cashierA, { orderId: oGrp, type: 1, itemId: gItem.id, count: 1, codes: ['MT-S3-P14'] }), '核销团购券')
  ok(await post(A, '/bar/member/topup', { phone: memberPhone, name: '会员老陈', principal: 30000, gift: 0, payMethod: CASH, requestId: rid() }), '补余额300')
  ok(await post(cashierA, '/bar/member/pay', { orderId: oGrp, cardId: memberCardId, amount: 10000, clearTable: true, requestId: rid() }), '会员卡结清100')

  const grpTxns = ok(await get(A, '/bar/member/txn-query', { tableNo: tGrp.no }), '查团购+会员桌交易记录')
  const grpSpend = grpTxns.find((r) => r.type === 2)
  assert.ok(grpSpend, '应查到会员消费记录')
  assert.equal(grpSpend.itemsSummary, '威士忌纯饮×1', `KIND_SET 团购套餐绝不可进入 itemsSummary，实得：${grpSpend.itemsSummary}`)
  assert.ok(!grpSpend.itemsSummary.includes('美团'), 'itemsSummary 不应含团购套餐名')

  // 8b) Helium P1-2：按品刷会员卡后将该商品全退 -> TYPE_SPEND 的 paidItemIds 必须为 []（空数组而非 null），防前端详情回退显示同单其他无关商品
  const tVoidItem = nextTable()
  const oVoidItem = ok(await post(cashierA, '/bar/order/open', { tableId: tVoidItem.id, guests: 2 }), '开按品全退桌')
  ok(await post(waiter1, '/bar/order/place', {
    orderId: oVoidItem,
    items: [{ productId: pSoda, quantity: 1 }, { productId: pWhisky, quantity: 1 }],
    requestId: rid(),
  }), '点苏打水50+威士忌100')
  const detV = ok(await get(cashierA, '/bar/order/get', { id: oVoidItem }), '查按品全退明细')
  const vSoda = detV.batches[0].items.find((i) => i.productId === pSoda)
  const memSodaPayId = ok(await post(cashierA, '/bar/member/pay', {
    orderId: oVoidItem, cardId: memberCardId, itemIds: [vSoda.id], amount: 5000, requestId: rid(),
  }), '按品刷卡付苏打水50')
  // 全退苏打水并一步原路退款回卡
  ok(await post(cashierA, '/bar/order/void-submit', { itemId: vSoda.id, quantity: 1, reason: '退苏打水', autoRefund: true, requestId: rid() }), '退苏打水并原路退回卡')
  // 同单另一商品威士忌现金结清
  ok(await post(cashierA, '/bar/pay/pay', { orderId: oVoidItem, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '威士忌现金100结清')

  const voidTxns = ok(await get(A, '/bar/member/txn-query', { tableNo: tVoidItem.no }), '查按品全退桌交易记录')
  const voidSpend = voidTxns.find((r) => r.type === 2)
  const voidBack = voidTxns.find((r) => r.type === 3)
  assert.ok(voidSpend && voidBack, '应查到按品扣卡与退回卡记录')
  assert.equal(voidSpend.itemsSummary, null, '按品刷卡商品全退后 itemsSummary 应为 null')
  assert.ok(Array.isArray(voidSpend.paidItemIds) && voidSpend.paidItemIds.length === 0,
    `按品刷卡商品全退后 paidItemIds 必须为空数组 [] 而非 null，实得：${JSON.stringify(voidSpend.paidItemIds)}`)
  assert.ok(Array.isArray(voidBack.paidItemIds) && voidBack.paidItemIds.length === 0,
    `按品退回卡商品全退后 paidItemIds 必须为空数组 [] 而非 null，实得：${JSON.stringify(voidBack.paidItemIds)}`)
})
