// v1.5.0 Slice 1 · P0 线上急修与下单人纠偏（#8、#10、#7；K1/K2/K4 + P0-1~P0-7 / P1-1~P1-3 / P1-8）
// 先红后绿 E2E：零改表（复用 SQL 138 settled_mark），覆盖全场景、边界防线与双店隔离
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, sql, rid, currentShiftId } from './lib.mjs'

const WX = 1, CASH = 3

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what, code) => {
  if (code != null) assert.equal(r.code, code, `${what}期望错误码 ${code}，实得 ${r.code} ${r.msg}`)
  else assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`)
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, B
let ownerAId
let mkt1, mkt2, waiter1, waiter2, adminStaff, disabledStaff, bStaff
let catA, prodNormal, prodSmall, prodStock
let memberCardId, memberPhone
const tablesA = []
let tableB1

const nextTable = () => {
  const t = tablesA.shift()
  assert.ok(t, 'A 店测试桌台不够用了')
  return t
}

async function createVoucherTpl(faceValue, maxPerTable = 5, name = '测试代金券') {
  return ok(await post(A, '/bar/member/coupon-template-save', {
    name, couponType: 2, totalStock: 100, faceValue,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 0, thresholdAmount: 0, maxPerTable,
    allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), '建代金券模板')
}

async function createProductCouponTpl(productId, name = '测试商品券') {
  return ok(await post(A, '/bar/member/coupon-template-save', {
    name, couponType: 1, totalStock: 100, productId, quantity: 1,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    maxPerTable: 5, allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), '建商品券模板')
}

async function issueCouponCodes(tplId, qty = 1) {
  ok(await post(A, '/bar/member/coupon-issue', {
    cardIds: [memberCardId], items: [{ templateId: tplId, quantity: qty }], requestId: rid('iss'),
  }), '派发券')
  const list = ok(await get(A, '/bar/member/coupons', { phone: memberPhone }), '查会员券')
  return list.filter((c) => c.templateId === tplId && c.status === 0).slice(0, qty)
}

function getStockQty(productId) {
  const rows = sql(`select qty from bar_stock_balance where tenant_id = ${Number(A.tenantId)} and product_id = ${Number(productId)} and deleted = 0`)
  return rows.length ? Number(rows[0]) : 0
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'v150Slice1')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'perf', 'promo', 'wine'], true)
  await setModules(ctx.root, B, ['member', 'perf'], true)

  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: '自动测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 30,
  }), '调A店账号上限')

  ownerAId = ok(await get(A, '/bar/staff/list'), 'A员工列表').find((u) => u.owner).userId

  const areaA = ok(await post(A, '/bar/area/create', { name: '大厅' }), 'A建区域')
  const idsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'V', start: 1, count: 35, seats: 4 }), 'A建桌台')
  const tableRowsA = ok(await get(A, '/bar/table/list'), 'A查桌台')
  for (const id of idsA) {
    const row = tableRowsA.find((x) => x.id === id)
    tablesA.push({ id, no: row.tableNo, qrToken: row.qrToken })
  }

  const areaB = ok(await post(B, '/bar/area/create', { name: 'B大厅' }), 'B建区域')
  const idsB = ok(await post(B, '/bar/table/batch-create', { areaId: areaB, prefix: 'B', start: 1, count: 2, seats: 4 }), 'B建桌台')
  tableB1 = { id: idsB[0], no: 'B1' }

  catA = ok(await post(A, '/bar/category/create', { name: '酒水' }), 'A建分类')
  prodNormal = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '威士忌纯饮', price: 10000 }), '建100元商品')
  prodSmall = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '苏打水', price: 5000 }), '建50元商品')
  prodStock = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '麦卡伦12年', price: 5000, manageStock: true }), '建库存商品50元')

  ok(await post(A, '/bar/stock/doc/create', {
    docType: 'CG', remark: 'v150Slice1初始化', requestId: rid('stkin'), approveImmediately: true,
    items: [{ productId: prodStock, qty: 30, unitPriceFen: 2000 }],
  }), '采购入库30支')
  assert.equal(getStockQty(prodStock), 30, '初始库存应为30')

  mkt1 = await addStaff(A, '营销小美', { canSeeSales: true })
  mkt2 = await addStaff(A, '营销阿强', { canSeeSales: true })
  waiter1 = await addStaff(A, '服务员小周', { canCash: false, canRefund: false, canGift: true })
  waiter2 = await addStaff(A, '服务员小李', { canCash: false, canRefund: false })
  adminStaff = await addStaff(A, '店长老王', { canAdmin: true, canCash: true, canRefund: true, canShift: true, canSeeSales: true })
  disabledStaff = await addStaff(A, '离职员工', { canCash: false })
  ok(await post(A, '/bar/staff/status', { userId: disabledStaff.id, status: 1 }), '停用离职员工')
  bStaff = await addStaff(B, 'B店服务员', { canCash: true })

  ok(await post(A, '/bar/perf/rule-save', { rateBp: 1000, products: [] }), '保存提成规则')

  memberPhone = '138' + String(Date.now()).slice(-8)
  ok(await post(A, '/bar/member/topup', {
    phone: memberPhone, name: '测试会员', principal: 10000, gift: 0, payMethod: WX, requestId: rid('mc'),
  }), '建会员卡')
  memberCardId = ok(await get(A, '/bar/member/find', { phone: memberPhone }), '查会员卡').id
})

after(async () => {
  await ctx?.cleanup()
})

test('1) #8a K1+P0-4+P0-2：关自动清台时代金券抵清保 STATUS_OPEN 留桌(keptOpenSettled=true)，可编辑、同主单加单、旧验券不消失，清台兼容', async () => {
  const rev0 = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '实收基线').rev
  const t = nextTable()
  const oid = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2, staffId: mkt1.userId }), '开台')
  ok(await post(A, '/bar/order/place', { orderId: oid, items: [{ productId: prodNormal, quantity: 1 }], requestId: rid() }), '第1轮点100')

  const tpl100 = await createVoucherTpl(10000, 5, '100元全抵券')
  const [vc1] = await issueCouponCodes(tpl100, 1)
  const r1 = ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: oid, codes: [vc1.code], confirmOverflow: false,
  }), '关自动清台核销100元抵清')

  assert.equal(r1.autoSettled, false, 'autoClearAfterPay=false 且占物理桌必须返回 autoSettled=false')
  assert.equal(r1.keptOpenSettled, true, '必须返回 keptOpenSettled=true')

  const det1 = ok(await get(A, '/bar/order/get', { id: oid }), '查留桌详情')
  assert.equal(det1.status, 0, '保持 STATUS_OPEN 在桌')
  assert.equal(det1.onTable, true)
  assert.equal(det1.batches[0].settledMark, true, '第1轮有效批次标 settled_mark=1')
  assert.equal(det1.batches[0].items[0].paidMark, false, '绝不污染 item.paidMark')

  // 编辑桌台信息（含人数、备注、客人名、营销）必须不报错
  ok(await post(A, '/bar/order/update-open-info', {
    orderId: oid, guests: 4, customerName: '张先生', remark: '加冰', updateStaff: true, staffId: mkt2.userId,
  }), '验券留桌后编辑桌台不报错')

  // 返回点单加新酒：仍在同一主单 oid 下，不切走成翻台历史单，旧验券单与第1轮批次不消失
  ok(await post(A, '/bar/order/place', { orderId: oid, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '返回点单加50')
  const det2 = ok(await get(A, '/bar/order/get', { id: oid }), '查加单后详情')
  assert.equal(det2.id, oid, '仍在同一主单下')
  assert.equal(det2.status, 0)
  assert.equal(det2.batches.length, 2, '旧验券批次与新加批次同在主单下')
  assert.equal(det2.batches[0].settledMark, true, '第1轮保持 settledMark=true')
  assert.equal(det2.batches[1].settledMark, false, '第2轮新加批次为后结 settledMark=false')
  const pi2 = ok(await get(A, '/bar/pay/info', { orderId: oid }), '查加单后payInfo')
  assert.equal(pi2.voucherOff, 10000, '旧代金券抵扣额不消失')
  assert.equal(pi2.remaining, 5000, '仅需再付新加的50元')

  // 现金结清剩余50并清台
  ok(await post(A, '/bar/pay/pay', { orderId: oid, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '补付50并清台')
  assert.equal(ok(await get(A, '/bar/work/pulse', { range: 'today' }), '实收仅+50').rev, rev0 + 5000)

  // 纯代金券抵清留桌单直接点 clearOrder / clearSettled 统一结清离桌
  const t2 = nextTable()
  const oid2 = ok(await post(A, '/bar/order/open', { tableId: t2.id, guests: 2 }), '开台2')
  ok(await post(A, '/bar/order/place', { orderId: oid2, items: [{ productId: prodNormal, quantity: 1 }], requestId: rid() }), '点100')
  const [vc2] = await issueCouponCodes(tpl100, 1)
  const r2 = ok(await post(A, '/bar/member/coupon-redeem-voucher', { orderId: oid2, code: vc2.code }), '单张抵清留桌')
  assert.equal(r2.autoSettled, false)
  assert.equal(r2.keptOpenSettled, true)
  ok(await post(A, '/bar/order/clear', { orderId: oid2 }), 'clearOrder 兼容 STATUS_OPEN 验券抵清留桌单')
  const det2After = ok(await get(A, '/bar/order/get', { id: oid2 }), '清台后详情')
  assert.equal(det2After.status, 1, 'clearOrder 内部先 settle 转为 STATUS_PAID')
  assert.equal(det2After.onTable, false, '已离桌')

  // clear-all (clearSettled) 同样兼容 STATUS_OPEN 验券抵清留桌单
  const t3 = nextTable()
  const oid3 = ok(await post(A, '/bar/order/open', { tableId: t3.id, guests: 2 }), '开台3')
  ok(await post(A, '/bar/order/place', { orderId: oid3, items: [{ productId: prodNormal, quantity: 1 }], requestId: rid() }), '点100')
  const [vc3] = await issueCouponCodes(tpl100, 1)
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oid3, codes: [vc3.code], confirmOverflow: false }), '券抵清3')
  const clearedAll = ok(await post(A, '/bar/order/clear-all', { orderIds: [oid3] }), 'clear-all 清理验券留桌单')
  assert.equal(clearedAll, 1)
  assert.equal(ok(await get(A, '/bar/order/get', { id: oid3 }), '查3').status, 1)

  // 吧台直点（quickOrder）即使关自动清台也立即结清（autoSettled=true, keptOpenSettled=false）
  const qRes = ok(await post(A, '/bar/order/quick-place', { items: [{ productId: prodNormal, quantity: 1 }], requestId: rid() }), '吧台直点100')
  const [vc4] = await issueCouponCodes(tpl100, 1)
  const rq = ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: qRes.orderId, codes: [vc4.code], confirmOverflow: false }), '直点单券抵清')
  assert.equal(rq.autoSettled, true, '吧台直点应直接结清')
  assert.equal(rq.keptOpenSettled, false)
  assert.equal(ok(await get(A, '/bar/order/get', { id: qRes.orderId }), '直点单状态').status, 1)
})

test('2) #8b P0-1+P1-2：溢出面值只缩不扩绝不吃进后续加酒 + unredeemVoucher 保护独立按品已付批次', async () => {
  // P0-1：¥100 点单用 ¥150 券（溢出 ¥50 作废，实抵 ¥100）-> 加新酒 ¥100（2×50）-> 退 1 杯 ¥50 触发 recheckVouchersAfterChange
  const t = nextTable()
  const oid = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台测只缩不扩')
  ok(await post(A, '/bar/order/place', { orderId: oid, items: [{ productId: prodNormal, quantity: 1 }], requestId: rid() }), '第1轮点100')
  const tpl150 = await createVoucherTpl(15000, 5, '150元溢出券')
  const [vc150] = await issueCouponCodes(tpl150, 1)
  const rv = ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: oid, codes: [vc150.code], confirmOverflow: true,
  }), '150元券抵100(溢出50作废)')
  assert.equal(rv.totalActualDiscount, 10000)
  assert.equal(rv.keptOpenSettled, true)

  // 加新酒 2×50=100
  ok(await post(A, '/bar/order/place', { orderId: oid, items: [{ productId: prodSmall, quantity: 2 }], requestId: rid() }), '加2杯50')
  const detAdd = ok(await get(A, '/bar/order/get', { id: oid }), '查加单详情')
  const item2Id = detAdd.batches[1].items[0].id
  // 退1杯50触发 recheckVouchersAfterChange（此时单点折前合计150，绝不可把原已作废的50溢出面值复活吃进新酒！）
  ok(await post(A, '/bar/order/void-item', { itemId: item2Id, quantity: 1, reason: '退1杯测溢出', requestId: rid() }), '退1杯50')
  const piAfter = ok(await get(A, '/bar/pay/info', { orderId: oid }), '查退品后payInfo')
  assert.equal(piAfter.voucherOff, 10000, 'P0-1 硬锁：已作废溢出面值绝不可复活扩抵！')
  assert.equal(piAfter.remaining, 5000, '剩余应付必须仍为 ¥50')
  ok(await post(A, '/bar/pay/pay', { orderId: oid, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '收尾结清')

  // P1-2：Batch 1 独立按品已付(paidMark=true)，Batch 2 由代金券抵清(keptOpenSettled) -> 撤券恢复欠款仅复位 Batch 2 的 settled_mark
  const t2 = nextTable()
  const oid2 = ok(await post(A, '/bar/order/open', { tableId: t2.id, guests: 2 }), '开台测P1-2')
  ok(await post(A, '/bar/order/place', { orderId: oid2, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), 'B1点50')
  const b1ItemId = ok(await get(A, '/bar/order/get', { id: oid2 }), '查B1').batches[0].items[0].id
  ok(await post(A, '/bar/pay/pay-items', { orderId: oid2, method: CASH, itemIds: [b1ItemId], requestId: rid() }), 'B1按品现金付清')
  ok(await post(A, '/bar/order/place', { orderId: oid2, items: [{ productId: prodNormal, quantity: 1 }], requestId: rid() }), 'B2点100')
  const tpl100 = await createVoucherTpl(10000, 5, '100元测撤券')
  const [vc100] = await issueCouponCodes(tpl100, 1)
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oid2, codes: [vc100.code], confirmOverflow: false }), '券抵B2归零')
  let d2 = ok(await get(A, '/bar/order/get', { id: oid2 }), '撤券前详情')
  assert.equal(d2.batches[0].settledMark, true)
  assert.equal(d2.batches[1].settledMark, true)
  assert.equal(d2.batches[0].items[0].paidMark, true)

  ok(await post(A, '/bar/member/coupon-unredeem-voucher', { orderId: oid2, couponId: vc100.id }), '撤销B2代金券')
  d2 = ok(await get(A, '/bar/order/get', { id: oid2 }), '撤券后详情')
  assert.equal(d2.batches[0].settledMark, true, 'P1-2 硬锁：独立按品已付批次 B1 绝不可被误复位 settledMark')
  assert.equal(d2.batches[1].settledMark, false, '未按品付批次 B2 恢复欠款后 settledMark 复位 false')
  ok(await post(A, '/bar/pay/pay', { orderId: oid2, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '收尾2')
})

test('3) #8c P0-3：STATUS_PAID && open_key!=null 编辑白名单硬锁（仅放行人数/客名/尾号/手机/备注，硬拦营销/低消实质变更）', async () => {
  const t = nextTable()
  const oid = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2, staffId: mkt1.userId, minSpend: 10000 }), '开台低消100')
  ok(await post(A, '/bar/order/place', { orderId: oid, items: [{ productId: prodNormal, quantity: 1 }], requestId: rid() }), '点100')
  ok(await post(A, '/bar/pay/pay', { orderId: oid, method: CASH, amount: 10000, clearTable: false, requestId: rid() }), '结清留桌')

  // 白名单字段全部允许修改（且传未变化的 staffId/minSpend 也放行）
  ok(await post(A, '/bar/order/update-open-info', {
    orderId: oid, guests: 5, customerName: '李总', customerTail: '8899', reservePhone: '13911118899',
    remark: 'VIP留座', updateStaff: true, staffId: mkt1.userId, minSpend: 10000,
  }), '已结留桌单改白名单字段成功')
  const openRow = ok(await get(A, '/bar/order/open-list'), '查在桌列表').find((x) => x.id === oid)
  assert.ok(openRow, '已结留桌单应在 open-list 中')
  assert.equal(openRow.guests, 5)
  assert.equal(openRow.customerName, '李总')
  assert.equal(openRow.remark, 'VIP留座')

  // 改营销实质变化 -> 硬拦
  const rStaff = await post(A, '/bar/order/update-open-info', {
    orderId: oid, updateStaff: true, staffId: mkt2.userId,
  })
  fail(rStaff, '已结留桌单改营销必须拦截')
  assert.ok(String(rStaff.msg || '').includes('复台'), `错误信息应提示先复台，实得：${rStaff.msg}`)

  // 改回自来客(staffId=null)也是实质变化 -> 硬拦
  fail(await post(A, '/bar/order/update-open-info', {
    orderId: oid, updateStaff: true, staffId: null,
  }), '已结留桌单改回自来客必须拦截')

  // 改低消实质变化 -> 硬拦
  const rMin = await post(A, '/bar/order/update-open-info', {
    orderId: oid, minSpend: 5000,
  })
  fail(rMin, '已结留桌单改低消必须拦截')
  assert.ok(String(rMin.msg || '').includes('复台'), `错误信息应提示先复台，实得：${rMin.msg}`)

  // 清台离桌后（open_key == null），白名单字段也不再放行
  ok(await post(A, '/bar/order/clear', { orderId: oid }), '清台离桌')
  fail(await post(A, '/bar/order/update-open-info', {
    orderId: oid, guests: 6, remark: '离桌改备注',
  }), '已清台离桌单禁止编辑')
})

test('4) #10a K2+P0-5+P0-7：唯一共享清台判定覆盖 4 类死角（全代金券/全减免/纯手赠/纯商品券走settle保XS；全退光含已退清走撤台且放行postpayAllowCancel=false）', async () => {
  assert.equal(ok(await get(A, '/bar/shop-setting/full'), '查参数').params.postpayAllowCancel, false)
  const stk0 = getStockQty(prodStock)

  // (1) 全代金券抵清留桌（STATUS_OPEN，带库存商品 1 支）
  const tVoucher = nextTable()
  const oVoucher = ok(await post(A, '/bar/order/open', { tableId: tVoucher.id, guests: 2 }), '开券桌')
  ok(await post(A, '/bar/order/place', { orderId: oVoucher, items: [{ productId: prodStock, quantity: 1 }], requestId: rid() }), '券桌点库存酒')
  const tpl50 = await createVoucherTpl(5000, 5, '50元券')
  const [vc50] = await issueCouponCodes(tpl50, 1)
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oVoucher, codes: [vc50.code], confirmOverflow: false }), '券抵清')

  // (2) 全手动减免归零（STATUS_OPEN，带库存商品 1 支）
  const tReduce = nextTable()
  const oReduce = ok(await post(A, '/bar/order/open', { tableId: tReduce.id, guests: 2 }), '开全减免桌')
  ok(await post(A, '/bar/order/place', { orderId: oReduce, items: [{ productId: prodStock, quantity: 1 }], requestId: rid() }), '全减免点库存酒')
  ok(await post(A, '/bar/pay/discount', { orderId: oReduce, discountRate: 100, reduceAmount: 5000 }), '全额减免50归零')

  // (3) 纯手动赠品 0 元桌（带库存商品 1 支）
  const tGift = nextTable()
  const oGift = ok(await post(A, '/bar/order/open', { tableId: tGift.id, guests: 2 }), '开纯手赠桌')
  ok(await post(A, '/bar/order/place-gift', { orderId: oGift, items: [{ productId: prodStock, quantity: 1 }], requestId: rid() }), '纯手赠库存酒')

  // (4) 纯会员商品券 0 元桌（带库存商品 1 支）
  const tProdCpn = nextTable()
  const oProdCpn = ok(await post(A, '/bar/order/open', { tableId: tProdCpn.id, guests: 2 }), '开纯商品券桌')
  const tplProd = await createProductCouponTpl(prodStock, '麦卡伦商品券')
  const [pc1] = await issueCouponCodes(tplProd, 1)
  ok(await post(A, '/bar/order/groupon-scan-verify', { orderId: oProdCpn, code: pc1.code, requestId: rid() }), '核销商品券')

  // (5) 点单并按品付清后再全退品并原路退清钱（paid=5000, refund=5000, nonOpenGiftLiveQty=0）
  const tVoidPaid = nextTable()
  const oVoidPaid = ok(await post(A, '/bar/order/open', { tableId: tVoidPaid.id, guests: 2 }), '开付后全退清桌')
  ok(await post(A, '/bar/order/place', { orderId: oVoidPaid, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '点50')
  const vpItemId = ok(await get(A, '/bar/order/get', { id: oVoidPaid }), '查项').batches[0].items[0].id
  const vpPayId = ok(await post(A, '/bar/pay/pay-items', { orderId: oVoidPaid, method: CASH, itemIds: [vpItemId], requestId: rid() }), '按品现金付50')
  ok(await post(A, '/bar/order/void-submit', { itemId: vpItemId, quantity: 1, reason: '全退', autoRefund: false, requestId: rid() }), '退品')
  ok(await post(A, '/bar/pay/refund', { paymentId: vpPayId, amount: 5000, reason: '退清现金', requestId: rid() }), '退清50现金')

  // (6) 后结全退光 0 欠款桌（postpayAllowCancel=false 时手动 cancel 仍拦，但待清台/日结必须归入可清台不锁死）
  const tVoidUnpaid = nextTable()
  const oVoidUnpaid = ok(await post(A, '/bar/order/open', { tableId: tVoidUnpaid.id, guests: 2 }), '开后结全退桌')
  ok(await post(A, '/bar/order/place', { orderId: oVoidUnpaid, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '点后结50')
  const vuItemId = ok(await get(A, '/bar/order/get', { id: oVoidUnpaid }), '查项').batches[0].items[0].id
  ok(await post(A, '/bar/order/void-item', { itemId: vuItemId, quantity: 1, reason: '退光', requestId: rid() }), '退光后结')
  fail(await post(A, '/bar/order/cancel', { id: oVoidUnpaid }), '手动直接撤台仍遵守 postpayAllowCancel=false')

  const allSixTids = [tVoucher.id, tReduce.id, tGift.id, tProdCpn.id, tVoidPaid.id, tVoidUnpaid.id]

  // 1) getClearBoard 与 eod-check 必须 100% 同步将 6 桌归入可清台 / pendingClearTables，0 误报进 blocked / unsettledTables
  const board = ok(await get(A, '/bar/order/clear-board'), '查待清台总览')
  for (const tid of allSixTids) {
    assert.ok(board.clearable.some((x) => x.tableId === tid), `桌台 ${tid} 必须在 clearable`)
    assert.ok(!board.blocked.some((x) => x.tableId === tid), `桌台 ${tid} 绝不可误报在 blocked`)
  }
  const eod = ok(await get(A, '/bar/shift/eod-check'), '查日结体检')
  for (const tid of allSixTids) {
    assert.ok(eod.pendingClearTables.some((x) => x.tableId === tid), `eodCheck 桌台 ${tid} 必须在 pendingClearTables`)
    assert.ok(!eod.unsettledTables.some((x) => x.tableId === tid), `eodCheck 桌台 ${tid} 绝不可误报在 unsettledTables`)
  }

  // 2) clear-batch 一键清掉 6 桌：前 4 桌走 settle() 扣 4 支库存 XS；后 2 桌走撤台 STATUS_CANCELED 且不写 bar_order_settle
  const batchRes = ok(await post(A, '/bar/order/clear-batch', { tableIds: allSixTids }), '一键清台6桌')
  assert.equal(batchRes.clearedTables, 6, `应清 6 桌，实清 ${batchRes.clearedTables}，跳过：${JSON.stringify(batchRes.skipped)}`)

  for (const oid of [oVoucher, oReduce, oGift, oProdCpn]) {
    const d = ok(await get(A, '/bar/order/get', { id: oid }), `查结清态 ${oid}`)
    assert.equal(d.status, 1, `分支A订单 ${oid} 必须为 STATUS_PAID`)
    assert.equal(d.onTable, false)
    // v1.6.0 #16：结清写入精确库存快照（日结时统一生 XS），营业中绝不提前扣减库存
    const snap = sql(`select stock_snapshot_json from bar_order_settle where tenant_id = ${Number(A.tenantId)} and order_id = ${Number(oid)} and type = 1 and deleted = 0`)[0]
    assert.equal(JSON.parse(snap)[String(prodStock)], 1, `分支A订单 ${oid} 必须固化 1 支库存快照供日结 XS 扣减`)
  }
  assert.equal(getStockQty(prodStock), stk0, 'v1.6.0 #16 营业中结清不提前扣库存，待日结统一生 XS')

  for (const oid of [oVoidPaid, oVoidUnpaid]) {
    const d = ok(await get(A, '/bar/order/get', { id: oid }), `查撤台态 ${oid}`)
    assert.equal(d.status, 2, `分支B全退桌 ${oid} 必须为 STATUS_CANCELED`)
    assert.equal(d.onTable, false)
    const settleCnt = sql(`select count(*) from bar_order_settle where tenant_id = ${Number(A.tenantId)} and order_id = ${Number(oid)} and deleted = 0`)[0]
    assert.equal(Number(settleCnt), 0, `分支B全退桌 ${oid} 严禁写 bar_order_settle 拉低客单价`)
  }
})

test('5) #10b P0-6：无开放班次下清理纯赠品 / 纯优惠 0 现金流桌绝不自动开班（防日结触发 EOD_CASH_REQUIRED）', async () => {
  const stk0 = getStockQty(prodStock)
  const tG1 = nextTable()
  const oG1 = ok(await post(A, '/bar/order/open', { tableId: tG1.id, guests: 2 }), '开纯赠品桌1')
  ok(await post(A, '/bar/order/place-gift', { orderId: oG1, items: [{ productId: prodStock, quantity: 1 }], requestId: rid() }), '手赠1支库存酒')

  const tG2 = nextTable()
  const oG2 = ok(await post(A, '/bar/order/open', { tableId: tG2.id, guests: 2 }), '开纯全减免桌2')
  ok(await post(A, '/bar/order/place', { orderId: oG2, items: [{ productId: prodStock, quantity: 1 }], requestId: rid() }), '点1支库存酒')
  ok(await post(A, '/bar/pay/discount', { orderId: oG2, discountRate: 100, reduceAmount: 5000 }), '全额减免归零')

  // 先交班使门店处于「无开放班次」状态（模拟打烊后交完班准备日结，桌上残留纯赠品/纯优惠0现金流待清台）
  const openSid = await currentShiftId(A)
  if (openSid) {
    ok(await post(A, '/bar/shift/close', { shiftId: openSid, cashCounted: 0 }), '先关当前班')
  }
  assert.equal(await currentShiftId(A), null, '前置条件：当前无开放班次')

  // 无班状态下通过 clear-batch + clearOrder 清台
  const res = ok(await post(A, '/bar/order/clear-batch', { tableIds: [tG1.id] }), '无班批量清纯赠品桌')
  assert.equal(res.clearedTables, 1)
  ok(await post(A, '/bar/order/clear', { orderId: oG2 }), '无班单桌清纯全减免桌')

  // 核心断言：绝未自动开新班！v1.6.0 #16 下结清行保留库存快照供日结统一生 XS，营业中不提前扣库存！
  assert.equal(await currentShiftId(A), null, 'P0-6 硬锁：0 现金流清台严禁自动开班！')
  assert.equal(getStockQty(prodStock), stk0, 'v1.6.0 #16 营业中0现金流清台不提前扣库存，留待日结统一生XS')
  const sRows = sql(`select shift_id, biz_date, stock_snapshot_json from bar_order_settle where tenant_id = ${Number(A.tenantId)} and order_id in (${Number(oG1)}, ${Number(oG2)}) and deleted = 0`)
  assert.equal(sRows.length, 2, '应写入 2 条 bar_order_settle')
  for (const row of sRows) {
    const [sid, bdate, snap] = row.split('\t')
    assert.equal(sid, 'NULL', '无班 0 现金流结清 shift_id 应为 NULL')
    assert.ok(/^\d{4}-\d{2}-\d{2}$/.test(bdate), `biz_date 应由 bizDayService.today() 填充，实得 ${bdate}`)
    assert.equal(JSON.parse(snap)[String(prodStock)], 1, '0现金流结清行必须固化 1 支库存快照')
  }
  const eod = ok(await get(A, '/bar/shift/eod-check'), '无班清完查eodCheck')
  assert.equal(eod.hasOpenShift, false, 'eod-check 确认未凭空开出空班')
})

test('6) #7 K4+P1-8：POST /bar/order/batch/update-ordered-by 白名单、防抢单权限、不污染营销/item.ordered_by、点单业绩联动与双店隔离', async () => {
  const t = nextTable()
  const oid = ok(await post(waiter1, '/bar/order/open', { tableId: t.id, guests: 2, staffId: mkt1.userId }), '服务员帮小美开台')
  const bConsume = ok(await post(waiter1, '/bar/order/place', { orderId: oid, items: [{ productId: prodNormal, quantity: 1 }], requestId: rid() }), '小周下消费批次')
  const bGift = ok(await post(waiter1, '/bar/order/place-gift', { orderId: oid, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '小周下赠送批次')

  // 1) 防抢点单业绩：普通员工 waiter2 试图把 waiter1 名下批次改成自己 -> 必须拦截
  fail(await post(waiter2, '/bar/order/batch/update-ordered-by', { batchId: bConsume, orderedBy: waiter2.userId }), '普通员工改他人名下批次必须拦截')

  // 2) 本人把自己的批次改给同事 waiter2 -> 允许
  ok(await post(waiter1, '/bar/order/batch/update-ordered-by', { batchId: bConsume, orderedBy: waiter2.userId }), '本人改自己批次下单人放行')
  let det = ok(await get(A, '/bar/order/get', { id: oid }), '查改后批次')
  const bc1 = det.batches.find((b) => b.id === bConsume)
  assert.equal(bc1.orderedBy, waiter2.userId)
  assert.equal(bc1.orderedByName, '服务员小李')

  // 3) 管理员 / 店主改他人名下消费与赠送批次 -> 允许
  ok(await post(adminStaff, '/bar/order/batch/update-ordered-by', { batchId: bGift, orderedBy: waiter2.userId }), '店长改他人赠送批次放行')

  // 4) 核心不污染断言：bar_order.staff_id 与 bar_order_item.ordered_by 必须仍为 mkt1，绝不被改写！
  const dbOrderStaff = sql(`select staff_id from bar_order where id = ${Number(oid)}`)[0]
  assert.equal(Number(dbOrderStaff), mkt1.userId, 'bar_order.staff_id 绝不可被改写')
  const dbItemOwners = sql(`select ordered_by from bar_order_item where batch_id = ${Number(bConsume)} and deleted = 0`)
  assert.ok(dbItemOwners.length > 0 && dbItemOwners.every((x) => Number(x) === mkt1.userId), 'bar_order_item.ordered_by 绝不可被改写')

  // 5) 审计日志 bar_staff_op_log 落痕（异步 afterCommit 稍候检查）
  await new Promise((r) => setTimeout(r, 250))
  const logCnt = sql(`select count(*) from bar_staff_op_log where tenant_id = ${Number(A.tenantId)} and target_id in (${Number(bConsume)}, ${Number(bGift)}) and deleted = 0`)[0]
  assert.ok(Number(logCnt) >= 2, `审计日志应至少记录 2 条，实得 ${logCnt}`)

  // 6) 结清留桌（STATUS_PAID && open_key!=null 且未日结）：仍允许改下单人，且点单业绩同步归新下单人，营销业绩仍归 mkt1
  ok(await post(A, '/bar/pay/pay', { orderId: oid, method: CASH, amount: 10000, clearTable: false, requestId: rid() }), '结清留桌')
  ok(await post(A, '/bar/order/batch/update-ordered-by', { batchId: bConsume, orderedBy: waiter1.userId }), '已结未清台未日结允许店主改下单人')
  const waiterPerf = ok(await get(A, '/bar/perf/waiter-summary', { range: 'today' }), '查点单业绩')
  const w1Amt = ((waiterPerf.list || []).find((x) => x.staffId === waiter1.userId) || { amount: 0 }).amount
  assert.ok(w1Amt >= 10000, `小周点单业绩应含 ¥100，实得 ${w1Amt}`)
  const teamRank = ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '查营销业绩')
  const m1Amt = (teamRank.staff.find((s) => s.name === '营销小美') || { amount: 0 }).amount
  assert.ok(m1Amt >= 10000, `营销小美营销业绩不受改下单人污染，实得 ${m1Amt}`)

  // 7) 离职员工 / 跨店员工 / 跨店越权操作全部拦截
  fail(await post(A, '/bar/order/batch/update-ordered-by', { batchId: bConsume, orderedBy: disabledStaff.userId }), '停用员工拦截')
  fail(await post(A, '/bar/order/batch/update-ordered-by', { batchId: bConsume, orderedBy: bStaff.userId }), '跨店员工拦截')
  fail(await post(B, '/bar/order/batch/update-ordered-by', { batchId: bConsume, orderedBy: bStaff.userId }), 'B店越权改A店批次拦截')

  // 8) 已清台离桌（STATUS_PAID && open_key==null）硬拦
  ok(await post(A, '/bar/order/clear', { orderId: oid }), '清台离桌')
  fail(await post(A, '/bar/order/batch/update-ordered-by', { batchId: bConsume, orderedBy: waiter2.userId }), '已清台单硬拦')

  // 9) prepayCanceled 批次硬拦
  const tPre = nextTable()
  const oPre = ok(await post(A, '/bar/order/open', { tableId: tPre.id, guests: 2 }), '开先付桌')
  const bPre = ok(await post(A, '/bar/order/place', { orderId: oPre, items: [{ productId: prodSmall, quantity: 1 }], prepay: true, requestId: rid() }), '下先付批次')
  ok(await post(A, '/bar/order/cancel-prepay-batch', { batchId: bPre }), '取消先付批次')
  fail(await post(A, '/bar/order/batch/update-ordered-by', { batchId: bPre, orderedBy: waiter1.userId }), '已取消先付批次硬拦')
  ok(await post(A, '/bar/order/cancel', { id: oPre }), '清理空桌')

  // 10) selfOrder==true（客人扫码自助下单）批次硬拦
  const tQr = nextTable()
  const qrRes = ok(await call('POST', '/bar/guest/order', {
    body: { t: tQr.qrToken, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid('qr') },
  }), '客人扫码下单')
  const qrOid = qrRes?.orderId || ok(await get(A, '/bar/order/open-list'), '查扫码单').find((o) => o.tableId === tQr.id)?.id
  const qrDet = ok(await get(A, '/bar/order/get', { id: qrOid }), '查扫码单详情')
  const bQr = qrDet.batches[0].id
  assert.equal(qrDet.batches[0].selfOrder, true)
  fail(await post(A, '/bar/order/batch/update-ordered-by', { batchId: bQr, orderedBy: waiter1.userId }), '客人自助扫码批次硬拦')
  const qrPi = ok(await get(A, '/bar/pay/info', { orderId: qrOid }), '查扫码单应付')
  if (qrPi.remaining > 0) ok(await post(A, '/bar/pay/pay', { orderId: qrOid, method: CASH, amount: qrPi.remaining, clearTable: true, requestId: rid() }), '结清扫码单')
  else ok(await post(A, '/bar/pay/settle', { orderId: qrOid, clearTable: true }), '0元结清扫码单')

  // 11) 已日结营业日的在桌已结单硬拦（在隔离 B 店测，不污染 A 店）
  const oB = ok(await post(B, '/bar/order/open', { tableId: tableB1.id, guests: 2 }), 'B开台')
  const bB = ok(await post(B, '/bar/order/place', { orderId: oB, items: [{ productId: ok(await post(B, '/bar/product/create', { categoryId: ok(await post(B, '/bar/category/create', { name: 'B酒' }), 'B分类'), name: 'B啤酒', price: 3000 }), 'B商品'), quantity: 1 }], requestId: rid() }), 'B点单')
  // B 店先做一次当营业日日结（先结清清台日结后再把单放回 onTable 模拟跨日结残留，或直接写一条当日 bar_daily_close 台账）
  ok(await post(B, '/bar/pay/pay', { orderId: oB, method: CASH, amount: 3000, clearTable: false, requestId: rid() }), 'B结清留桌')
  const bBizDate = sql(`select biz_date from bar_order_batch where id = ${Number(bB)}`)[0]
  sql(`insert into bar_daily_close(tenant_id, biz_date, closed_at, operator_id, request_id, creator, updater, deleted) values (${Number(B.tenantId)}, '${bBizDate}', now(), 1, '${rid('eod')}', '1', '1', 0)`)
  fail(await post(B, '/bar/order/batch/update-ordered-by', { batchId: bB, orderedBy: bStaff.userId }), '已日结营业日批次硬拦')
  ok(await post(B, '/bar/order/clear', { orderId: oB }), 'B清台收尾')
})

test('7) L3 红队回归 #8：满减券退品失格自动复位 settled_mark + 换品不伪造 paidMark 撤券可按品买单 + 动态会员价重验代金券防套利', async () => {
  ok(await post(A, '/bar/shop/setting-save', { floatAmount: 0, autoClearAfterPay: false }), '确保关自动清台')

  // --- 路径 A（Carbon P0-2）：满 100 减 100 券抵清留桌 -> 退掉 1 杯 50 跌破门槛 -> 自动退券且 settled_mark 复位，可按品买单 ---
  const tplFull100 = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '满100减100门槛券', couponType: 2, totalStock: 100, faceValue: 10000,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 1, thresholdAmount: 10000, maxPerTable: 2,
    allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), '建满100减100券')
  const [cpFull] = await issueCouponCodes(tplFull100, 1)

  const tA = nextTable()
  const oA = ok(await post(A, '/bar/order/open', { tableId: tA.id, guests: 2 }), '开桌A测满减失格复位')
  ok(await post(A, '/bar/order/place', { orderId: oA, items: [{ productId: prodSmall, quantity: 2 }], requestId: rid() }), '点2杯50=100')
  const rA = ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oA, codes: [cpFull.code], confirmOverflow: true }), '核销满100减100抵清留桌')
  assert.equal(rA.keptOpenSettled, true)
  let detA = ok(await get(A, '/bar/order/get', { id: oA }), '查抵清后明细')
  assert.equal(detA.batches[0].settledMark, true)
  const itemA = detA.batches[0].items[0]

  // 退掉 1 杯 -> 跌破满 100 门槛，自动退券，remaining=5000，settled_mark 必须复位为 false，且按品买单不得报 SPLIT_ITEMS_INVALID
  ok(await post(A, '/bar/order/void-item', { itemId: itemA.id, quantity: 1, reason: '少喝一杯' }), '退掉1杯触发满减失格')
  detA = ok(await get(A, '/bar/order/get', { id: oA }), '退品后查明细')
  assert.equal(detA.batches[0].settledMark, false, 'Carbon P0-2 路径 A：自动退券恢复欠款后 batch.settledMark 必须复位为 false')
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId: oA }), '查退品后账单').remaining, 5000)
  ok(await post(A, '/bar/pay/pay-items', { orderId: oA, itemIds: [itemA.id], method: CASH, requestId: rid() }), '复位后按品买单必须成功')
  ok(await post(A, '/bar/order/clear', { orderId: oA }), '清台收尾A')

  // --- 路径 B（Helium P1-1 + Carbon P0-2）：代金券抵清留桌 + 换品（平价 & 待补差释放）-> 撤券后 settled_mark & paidMark 全部复位，可按品买单 ---
  const prodSmall2 = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '同价柠檬水', price: 5000 }), '建同价50元商品')
  const tpl150 = await createVoucherTpl(15000, 5, '150无门槛券')
  const [cp150a, cp150b] = await issueCouponCodes(tpl150, 2)

  // B1: 高价换品待补差 -> 用代金券抵清释放（markPaid=false）-> 撤券 -> 可按品买单
  const tB1 = nextTable()
  const oB1 = ok(await post(A, '/bar/order/open', { tableId: tB1.id, guests: 2 }), '开桌B1测待补差释放撤券')
  ok(await post(A, '/bar/order/place', { orderId: oB1, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '点1杯50')
  const tpl50 = await createVoucherTpl(5000, 5, '50无门槛券')
  const [cp50a, cp50b] = await issueCouponCodes(tpl50, 2)
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oB1, codes: [cp50a.code], confirmOverflow: true }), '50券抵清留桌')
  let detB1 = ok(await get(A, '/bar/order/get', { id: oB1 }), '查B1')
  const oldItB1 = detB1.batches[0].items[0]
  // 高价换品 50 -> 100（待补差 50）
  ok(await post(A, '/bar/approval/swap-submit', {
    itemIds: [oldItB1.id], newItems: [{ productId: prodNormal, quantity: 1 }], reason: '升档威士忌', requestId: rid('sw1'),
  }), '高价换品待补差')
  // 用第 2 张 50 券抵清补差（keptOpenSettled 释放 swapDiffPending 但不伪造 paidMark=true）
  const rB1 = ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oB1, codes: [cp50b.code], confirmOverflow: true }), '第2张券抵清补差')
  assert.equal(rB1.keptOpenSettled, true)
  // 撤掉第 2 张券 -> 欠款恢复 50，换品新批次 settledMark=false 且 item.paidMark=false，可正常按品买单
  ok(await post(A, '/bar/member/coupon-unredeem-voucher', { orderId: oB1, couponId: cp50b.id }), '撤销第2张代金券')
  detB1 = ok(await get(A, '/bar/order/get', { id: oB1 }), '撤券后查B1')
  const newSwapBatchB1 = detB1.batches.find((b) => b.items.some((i) => i.productId === prodNormal && i.quantity > i.voidQuantity))
  assert.ok(newSwapBatchB1, '应找到换品新批次')
  assert.equal(newSwapBatchB1.settledMark, false, 'Helium P1-1：撤券后换品批次 settledMark 必须复位为 false')
  const newSwapItemB1 = newSwapBatchB1.items.find((i) => i.productId === prodNormal)
  assert.equal(Boolean(newSwapItemB1.paidMark), false, 'Helium P1-1：代金券留桌释放待补差绝不伪造 item.paidMark=true')
  ok(await post(A, '/bar/pay/pay-items', { orderId: oB1, itemIds: [newSwapItemB1.id], method: CASH, requestId: rid() }), '撤券后可正常按品买单')
  ok(await post(A, '/bar/order/clear', { orderId: oB1 }), '清台收尾B1')

  // B2: 纯代金券留桌单平价换品 -> 不伪造 paidMark=true -> 撤券后可按品买单
  const tB2 = nextTable()
  const oB2 = ok(await post(A, '/bar/order/open', { tableId: tB2.id, guests: 2 }), '开桌B2测平价换品撤券')
  ok(await post(A, '/bar/order/place', { orderId: oB2, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '点50')
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oB2, codes: [cp150a.code], confirmOverflow: true }), '券抵清留桌')
  let detB2 = ok(await get(A, '/bar/order/get', { id: oB2 }), '查B2')
  ok(await post(A, '/bar/approval/swap-submit', {
    itemIds: [detB2.batches[0].items[0].id], newItems: [{ productId: prodSmall2, quantity: 1 }], reason: '平价换柠檬水', requestId: rid('sw2'),
  }), '纯代金券留桌平价换品')
  ok(await post(A, '/bar/member/coupon-unredeem-voucher', { orderId: oB2, couponId: cp150a.id }), '撤券恢复欠款')
  detB2 = ok(await get(A, '/bar/order/get', { id: oB2 }), '撤券后查B2')
  const flatBatch = detB2.batches.find((b) => b.items.some((i) => i.productId === prodSmall2 && i.quantity > i.voidQuantity))
  assert.equal(flatBatch.settledMark, false, 'Carbon P0-2 路径 B：平价换品撤券后 settledMark 必须复位为 false')
  const flatItem = flatBatch.items.find((i) => i.productId === prodSmall2)
  assert.equal(Boolean(flatItem.paidMark), false, 'Carbon P0-2 路径 B：纯代金券留桌平价换品绝不伪造 item.paidMark=true')
  ok(await post(A, '/bar/pay/pay-items', { orderId: oB2, itemIds: [flatItem.id], method: CASH, requestId: rid() }), '平价换品撤券后按品买单成功')
  ok(await post(A, '/bar/order/clear', { orderId: oB2 }), '清台收尾B2')

  // --- 路径 C（Carbon P1-3）：动态会员价降价后必须重验门店代金券门槛与封顶额 ---
  const prodVip = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '会员特调', price: 10000,
    skus: [{ name: '杯', price: 10000, memberPrice: 6000, isDefault: true }],
  }), '建原价100会员价60商品')
  const tplFull100Off50 = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '满100减50券', couponType: 2, totalStock: 100, faceValue: 5000,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 1, thresholdAmount: 10000, maxPerTable: 2,
    allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), '建满100减50券')
  const [cpTh50] = await issueCouponCodes(tplFull100Off50, 1)

  const tC1 = nextTable()
  const oC1 = ok(await post(A, '/bar/order/open', { tableId: tC1.id, guests: 2 }), '开桌C1测会员价触发满减失格')
  ok(await post(A, '/bar/order/place', { orderId: oC1, items: [{ productId: prodVip, quantity: 1 }], requestId: rid() }), '点1杯100(会员60)')
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oC1, codes: [cpTh50.code], confirmOverflow: false }), '原价100核销满100减50')
  ok(await post(A, '/bar/member/apply-price', { orderId: oC1, cardId: memberCardId }), '绑定会员卡启用会员价60')
  const piC1 = ok(await get(A, '/bar/pay/info', { orderId: oC1 }), '查会员价后账单')
  assert.equal(piC1.voucherOff, 0, 'Carbon P1-3：启用会员价跌破满100门槛，满减券必须自动退回（voucherOff=0）')
  assert.equal(piC1.remaining, 6000, '应付应为会员价 ¥60，绝不可违规叠加满减只付 ¥10')
  ok(await post(A, '/bar/pay/pay', { orderId: oC1, method: CASH, amount: 6000, clearTable: true, requestId: rid() }), '结清收尾C1')

  // 无门槛券 150 抵原价 100 留桌 -> 启会员价 60 -> 券实抵缩水至 60 -> 再加点 50，新酒不得吃掉缩水差额
  const tC2 = nextTable()
  const oC2 = ok(await post(A, '/bar/order/open', { tableId: tC2.id, guests: 2 }), '开桌C2测会员价收缩券上限')
  ok(await post(A, '/bar/order/place', { orderId: oC2, items: [{ productId: prodVip, quantity: 1 }], requestId: rid() }), '点1杯100(会员60)')
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oC2, codes: [cp150b.code], confirmOverflow: true }), '核销150券实抵100留桌')
  ok(await post(A, '/bar/member/apply-price', { orderId: oC2, cardId: memberCardId }), '启会员价60')
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId: oC2 }), '查缩水后账单').voucherOff, 6000, 'Carbon P1-3：无门槛券实抵应同步收缩至 6000 分')
  ok(await post(A, '/bar/order/place', { orderId: oC2, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '再加点50酒水')
  const piC2 = ok(await get(A, '/bar/pay/info', { orderId: oC2 }), '查加酒后账单')
  assert.equal(piC2.voucherOff, 6000, '收缩后新加酒水绝不可把原 4000 分溢出吃回来')
  assert.equal(piC2.remaining, 5000, '新加50酒水必须全额待付')
  ok(await post(A, '/bar/pay/pay', { orderId: oC2, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '结清收尾C2')

  // --- 路径 D（Carbon P1-R2）：混合批次单（Batch 1 现金按品实收 + Batch 2 代金券抵清留桌）对 Batch 2 平价换品与取消换品后撤券，Batch 1 保已付、Batch 2 新品绝不残留 paidMark=true ---
  const tMix = nextTable()
  const oMix = ok(await post(A, '/bar/order/open', { tableId: tMix.id, guests: 2 }), '开桌Mix测混合批次换品撤券')
  ok(await post(A, '/bar/order/place', { orderId: oMix, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '批1点50')
  let detMix = ok(await get(A, '/bar/order/get', { id: oMix }), '查Mix批1')
  const mixIt1 = detMix.batches[0].items[0]
  ok(await post(A, '/bar/pay/pay-items', { orderId: oMix, itemIds: [mixIt1.id], method: CASH, requestId: rid() }), '批1按品现金实收50')
  ok(await post(A, '/bar/order/place', { orderId: oMix, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '批2加点50')
  const [cpMix50] = await issueCouponCodes(tpl50, 1)
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oMix, codes: [cpMix50.code], confirmOverflow: false }), '批2用50代金券抵清留桌')
  detMix = ok(await get(A, '/bar/order/get', { id: oMix }), '查Mix抵清后')
  const mixIt2 = detMix.batches[1].items[0]
  // 先测批2高价换品再取消换品（cancelPendingSwap 绝不可因批1有现金实收而伪造批2 paidMark=true）
  ok(await post(A, '/bar/approval/swap-submit', {
    itemIds: [mixIt2.id], newItems: [{ productId: prodNormal, quantity: 1 }], reason: '先试升档', requestId: rid('swm1'),
  }), '批2高价换品')
  detMix = ok(await get(A, '/bar/order/get', { id: oMix }), '查升档新品')
  const swDiffItem = detMix.batches.flatMap((b) => b.items).find((i) => i.swapDiffPending)
  ok(await post(A, '/bar/approval/cancel-swap-diff', { itemId: swDiffItem.id }), '取消批2高价换品')
  detMix = ok(await get(A, '/bar/order/get', { id: oMix }), '查取消换品后批2')
  assert.equal(Boolean(detMix.batches[1].items.find((i) => i.id === mixIt2.id).paidMark), false, 'Carbon P1-R2：取消批2换品不得因批1实收而伪造批2 paidMark=true')
  // 再测批2平价换品 -> 撤券 -> 批1保持已付、批2新品 settledMark=false & paidMark=false 且可正常按品买单
  ok(await post(A, '/bar/approval/swap-submit', {
    itemIds: [mixIt2.id], newItems: [{ productId: prodSmall2, quantity: 1 }], reason: '批2平价换柠檬水', requestId: rid('swm2'),
  }), '批2平价换品')
  ok(await post(A, '/bar/member/coupon-unredeem-voucher', { orderId: oMix, couponId: cpMix50.id }), '撤销批2代金券')
  detMix = ok(await get(A, '/bar/order/get', { id: oMix }), '撤券后查Mix')
  assert.equal(detMix.batches[0].settledMark, true, '批1真实按品实收保持 settledMark=true')
  assert.equal(detMix.batches[0].items[0].paidMark, true, '批1真实按品实收保持 paidMark=true')
  const mixSwapBatch = detMix.batches.find((b) => b.items.some((i) => i.productId === prodSmall2 && i.quantity > i.voidQuantity))
  assert.equal(mixSwapBatch.settledMark, false, 'Carbon P1-R2：撤券后混合单批2换品批次 settledMark=false')
  const mixSwapItem = mixSwapBatch.items.find((i) => i.productId === prodSmall2)
  assert.equal(Boolean(mixSwapItem.paidMark), false, 'Carbon P1-R2：混合单批2平价换品撤券后绝不残留 paidMark=true')
  ok(await post(A, '/bar/pay/pay-items', { orderId: oMix, itemIds: [mixSwapItem.id], method: CASH, requestId: rid() }), '混合单批2新品撤券后按品买单成功')
  ok(await post(A, '/bar/order/clear', { orderId: oMix }), '清台收尾Mix')

  // --- 路径 E（Carbon P1-R1）：postpayAllowCancel=false 时 /bar/pay/settle(clearTable=true) 同样拦截同桌未结后结账兄弟单 ---
  ok(await post(A, '/bar/shop-setting/params', { postpayAllowCancel: false }), '关后结撤台开关')
  const tSib = nextTable()
  const oSibMain = ok(await post(A, '/bar/order/open', { tableId: tSib.id, guests: 2 }), '开拼台主单')
  const oSibSub = ok(await post(A, '/bar/order/sub-open', { id: oSibMain, guests: 2 }), '开拼台子单')
  ok(await post(A, '/bar/order/place', { orderId: oSibMain, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '主单点50')
  ok(await post(A, '/bar/order/place', { orderId: oSibSub, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '子单点50未付')
  const sibMainIt = ok(await get(A, '/bar/order/get', { id: oSibMain }), '查主单').batches[0].items[0]
  ok(await post(A, '/bar/pay/pay-items', { orderId: oSibMain, itemIds: [sibMainIt.id], method: CASH, requestId: rid() }), '主单按品付清')
  fail(await post(A, '/bar/pay/settle', { orderId: oSibMain, clearTable: true }), 'Carbon P1-R1：同桌有未结后结子单时 settle(clearTable=true) 同样必须拦截')
  ok(await post(A, '/bar/pay/pay', { orderId: oSibSub, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '结清子单')
  ok(await post(A, '/bar/order/clear', { orderId: oSibMain }), '清台主单收尾')
})

test('8) L3 红队回归 #10：VIP 未免低消全退拦截 + 无参 clear-all 不误撤新开空桌/不开班 + 直点0元纯赠日结拦截 + 同桌多单升序预锁扣库存', async () => {
  // 1) Carbon P1-2a：包厢带未免低消 ¥2000，点小吃后全退光（postpayAllowCancel=false）-> 普通服务员调 /clear 必须被拒，clear-board 进 blocked
  ok(await post(A, '/bar/shop-setting/params', { postpayAllowCancel: false }), '关闭后结撤台开关')
  const tVip = nextTable()
  const oVip = ok(await post(A, '/bar/order/open', { tableId: tVip.id, guests: 4, minSpend: 200000 }), '开2000低消VIP包厢')
  ok(await post(A, '/bar/order/place', { orderId: oVip, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), 'VIP点50小吃')
  const vipIt = ok(await get(A, '/bar/order/get', { id: oVip }), '查VIP明细').batches[0].items[0]
  ok(await post(A, '/bar/order/void-item', { itemId: vipIt.id, quantity: 1, reason: '退小吃' }), '退光小吃')
  fail(await post(waiter1, '/bar/order/clear', { orderId: oVip }), 'Carbon P1-2：未免低消 VIP 包厢全退后绝不可无权清台逃低消')
  const boardVip = ok(await get(A, '/bar/order/clear-board'), '查VIP包厢看板')
  assert.ok(!boardVip.clearable.some((x) => x.tableId === tVip.id), '未免低消VIP退空包厢不得进入可清台')
  assert.ok(boardVip.blocked.some((x) => x.tableId === tVip.id), '未免低消VIP退空包厢必须留在阻塞区')
  // 管理员免除低消后即可正常清台
  ok(await post(A, '/bar/pay/min-waive', { orderId: oVip, waived: true }), '店主免除低消')
  ok(await post(A, '/bar/order/clear', { orderId: oVip }), '免低消后正常清台')

  // 2) Carbon P1-2b：无参 POST /bar/order/clear-all（交班页一键清已结清桌）绝不可误撤新开空桌，且无班时绝不自动开班
  const tFreshEmpty = nextTable()
  const oFreshEmpty = ok(await post(A, '/bar/order/open', { tableId: tFreshEmpty.id, guests: 2 }), '刚迎客开空桌')
  const tPaidItem = nextTable()
  const oPaidItem = ok(await post(A, '/bar/order/open', { tableId: tPaidItem.id, guests: 2 }), '按品已付留桌')
  ok(await post(A, '/bar/order/place', { orderId: oPaidItem, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '点1杯50')
  const itPaid = ok(await get(A, '/bar/order/get', { id: oPaidItem }), '查明细').batches[0].items[0]
  ok(await post(A, '/bar/pay/pay-items', { orderId: oPaidItem, itemIds: [itPaid.id], method: CASH, requestId: rid() }), '按品付清留桌')
  const curS = await currentShiftId(A)
  if (curS) ok(await post(A, '/bar/shift/close', { shiftId: curS, cashCounted: 0 }), '交班使当前无班')
  assert.equal(await currentShiftId(A), null)
  const autoCleared = ok(await post(A, '/bar/order/clear-all', {}), '无参交班一键清已结清桌')
  assert.equal(autoCleared, 0, 'Carbon P1-2：无参 clear-all 绝不误撤新开空桌，也不替有资金流留桌单自动开班')
  assert.equal(await currentShiftId(A), null, '无参 clear-all 严格不开班')
  assert.equal(ok(await get(A, '/bar/order/get', { id: oFreshEmpty }), '新开空桌仍在座').onTable, true)
  ok(await post(A, '/bar/order/cancel', { id: oFreshEmpty }), '撤掉测试空桌')
  ok(await post(A, '/bar/order/clear', { orderId: oPaidItem }), '清掉测试按品付清单')

  // 3) Helium P1-2：吧台直点 0 元纯商品券单必须在 eod-check 中被 3b 分支拦截，防止跳过日结漏扣库存 XS
  const qRes = ok(await post(A, '/bar/order/quick-place', {
    items: [{ productId: prodSmall, quantity: 1 }], requestId: rid('qp'),
  }), '吧台直点建单')
  const qOid = qRes.orderId
  const qPreBatchId = ok(await get(A, '/bar/order/get', { id: qOid }), '查直点初始批次').batches[0].id
  const tplQProd = await createProductCouponTpl(prodStock, '直点商品券')
  const [cpQProd] = await issueCouponCodes(tplQProd, 1)
  ok(await post(A, '/bar/order/groupon-scan-verify', { orderId: qOid, code: cpQProd.code, requestId: rid('qpc') }), '直点单核销商品券')
  ok(await post(A, '/bar/order/cancel-prepay-batch', { batchId: qPreBatchId }), '取消原未结先付批次使直点单成0元纯商品券单')
  const eodQuick = ok(await get(A, '/bar/shift/eod-check'), '查直点0元单日结体检')
  assert.ok((eodQuick.unsettledTables || []).some((x) => x.orderId === qOid), 'Helium P1-2：直点0元纯商品券单必须被 eod-check 3b 拦截防漏扣 XS')
  ok(await post(A, '/bar/pay/settle', { orderId: qOid, clearTable: true }), '结清收尾直点0元单')

  // 4) Carbon P0-1：同物理桌两张拼台 SETTLE_AND_CLEAR 单（O1 纯赠高 productId，O2 按品已付低 productId），无班下 clear-batch 正常按锁序结清并双扣库存
  const prodStockHigh = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '高ID库存酒', price: 5000, manageStock: true }), '建高ID库存商品')
  assert.ok(prodStockHigh > prodStock, '确保 prodStockHigh > prodStock')
  ok(await post(A, '/bar/stock/doc/create', {
    docType: 'CG', remark: '高ID入库', requestId: rid('stkin-h'), approveImmediately: true,
    items: [{ productId: prodStockHigh, qty: 10, unitPriceFen: 2000 }],
  }), '高ID库存入库10支')
  const stkLow0 = getStockQty(prodStock)
  const stkHigh0 = getStockQty(prodStockHigh)
  const tSplit = nextTable()
  const oS1 = ok(await post(A, '/bar/order/open', { tableId: tSplit.id, guests: 2 }), '开拼台主单O1')
  const oS2 = ok(await post(A, '/bar/order/sub-open', { id: oS1, guests: 2 }), '开拼台子单O2')
  ok(await post(A, '/bar/order/place-gift', { orderId: oS1, items: [{ productId: prodStockHigh, quantity: 1 }], requestId: rid() }), 'O1纯赠高ID库存酒')
  ok(await post(A, '/bar/order/place', { orderId: oS2, items: [{ productId: prodStock, quantity: 1 }], requestId: rid() }), 'O2点低ID库存酒')
  const itS2 = ok(await get(A, '/bar/order/get', { id: oS2 }), '查O2明细').batches[0].items[0]
  ok(await post(A, '/bar/pay/pay-items', { orderId: oS2, itemIds: [itS2.id], method: CASH, requestId: rid() }), 'O2按品现金付清')
  const curS2 = await currentShiftId(A)
  if (curS2) ok(await post(A, '/bar/shift/close', { shiftId: curS2, cashCounted: 0 }), '交班使当前无班')
  const splitClr = ok(await post(A, '/bar/order/clear-batch', { tableIds: [tSplit.id] }), '无班批量清同桌双SETTLE拼台')
  assert.equal(splitClr.clearedTables, 1)
  assert.equal(splitClr.clearedOrders, 2)
  // v1.6.0 #16：开启日结生单开关后执行当日日结，一次性校验 Test 4(4) + Test 5(2) + Test 8 直点(1) + Test 8 拼台O2(1) = 8 支低ID 与 O1(1) 支高ID 精准统一扣减！
  ok(await post(A, '/bar/shop-setting/params', { autoStockDocOnDailyClose: true }), '开启日结自动生成库存单据')
  const curS3 = await currentShiftId(A)
  ok(await post(A, '/bar/shift/eod-close', curS3 ? { expectedShiftId: curS3, cashCountedFen: 0, requestId: rid('eods1') } : { requestId: rid('eods1') }), '执行日结统一生XS单')
  assert.equal(getStockQty(prodStockHigh), stkHigh0 - 1, '日结统一 XS：O1 高ID库存酒须精准扣减1支')
  assert.equal(getStockQty(prodStock), stkLow0 - 8, '日结统一 XS：全天 8 支低ID库存酒（4+2+1+1）须一次性精准扣减')
})
