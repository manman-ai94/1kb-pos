// 1.1.2 切片 2 全链路自动化测试：
// - #8  商品分类 3 开关（收银台销售 / 扫码点单 / 库存可见）AND 叠加拦截 + 分类重排 + 跨店隔离
// - #9/#10a-d 促销品属性 + 批量设置促销品/促销员/提成额与比例 + 批量设服务员单品提成
//             + 双轨提成引擎（服务员照拿 + 促销员固定/比例/组合独立算 + 反结账冲回 + 退款按行扣回 + 赠退隔离）
// - #16 安全漏洞修复：非店主即便勾选 canAdmin=true，未勾 approveStock 严禁审批出入库单；勾选后放行
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, B
let areaA, tableA1, qrTokenA1
let cat1Id, cat2Id, catBId
let prodPromoId, prodNormalId
let staffWaiter, staffPromoter, staffAdminNoStock, posAdminNoStock

before(async () => {
  ctx = await createShops(['A', 'B'], 'v112S2切片2')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['perf', 'member', 'wine'])
  await setModules(ctx.root, B, ['perf'])

  areaA = ok(await post(A, '/bar/area/create', { name: '卡座区', sort: 1 }), 'A建区')
  tableA1 = ok(await post(A, '/bar/table/create', { areaId: areaA, no: 'S01', seats: 6, sort: 1 }), 'A建桌S01')
  const tablesA = ok(await get(A, '/bar/table/list', { areaId: areaA }), '查桌台取二维码token')
  qrTokenA1 = tablesA.find((t) => t.id === tableA1)?.qrToken

  cat1Id = ok(await post(A, '/bar/category/create', { name: '香槟洋酒', sort: 10 }), 'A建分类1')
  cat2Id = ok(await post(A, '/bar/category/create', { name: '精酿特调', sort: 20 }), 'A建分类2')
  catBId = ok(await post(B, '/bar/category/create', { name: 'B店分类', sort: 10 }), 'B建分类')

  prodPromoId = ok(await post(A, '/bar/product/create', {
    categoryId: cat1Id, name: '黑桃A香槟', unitName: '支', price: 10000, status: 0, sort: 1, manageStock: true,
  }), '建促销测试酒')
  prodNormalId = ok(await post(A, '/bar/product/create', {
    categoryId: cat2Id, name: '招牌金汤力', unitName: '杯', price: 6000, status: 0, sort: 2, manageStock: true,
  }), '建普通测试酒')

  // 初始化门店提成规则（全店 5%，方便验证双轨与批量服务员单品提成）
  ok(await post(A, '/bar/perf/rule-save', {
    rateBp: 500, products: [], groupons: [], fromMonthStart: false,
  }), '初始化提成规则')

  const sfx = Date.now().toString().slice(-5)
  const posWaiter = ok(await post(A, '/bar/staff/position-create', {
    name: '服务员',
    canVoid: true, canGift: true, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: true, canShift: true, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: true, canSeeBooks: true, canPromo: false, canAdmin: false,
  }), '建服务员岗')
  staffWaiter = await addStaff(A, '服务员小王', {}, posWaiter)
  staffPromoter = await addStaff(A, '促销员小美', {}, posWaiter)

  // #16 关键角色：canAdmin=true 但 approveStock=false
  posAdminNoStock = ok(await post(A, '/bar/staff/position-create', {
    name: '店长无出入库审批',
    canVoid: true, canGift: true, giftLimited: false, giftCap: null, discountFloor: 50,
    canRefund: true, canShift: true, canCash: true,
    canStoreWineDirect: true, canAuditWine: true, canViewAllWine: true,
    canSeeSales: true, canSeeBooks: true, canPromo: true, canAdmin: true,
    extPerms: { approveStock: false, approveRecycle: false },
  }), '建无出入库审批店长岗')
  staffAdminNoStock = await addStaff(A, '店长阿强', {}, posAdminNoStock)
})

after(async () => {
  if (ctx) await ctx.cleanup()
})

test('#8 商品分类 3 开关（收银台/扫码/库存）AND 叠加与重排、跨店隔离', async () => {
  // 1) 重排分类顺序：把 cat2 排到 cat1 前面
  ok(await post(A, '/bar/category/reorder', [cat2Id, cat1Id]), '分类重排')
  const catsAfter = ok(await get(A, '/bar/category/list'), '查重排后分类')
  assert.deepEqual(catsAfter.map((c) => c.id), [cat2Id, cat1Id])

  // Helium P1-3：编辑/改名分类不传 sort 时严禁把 sort 归零破坏排序
  ok(await put(A, '/bar/category/update', { id: cat1Id, name: '香槟洋酒' }), '不传sort改名分类')
  const catsAfterRename = ok(await get(A, '/bar/category/list'), '查改名后排序未漂移')
  assert.deepEqual(catsAfterRename.map((c) => c.id), [cat2Id, cat1Id])
  assert.equal(catsAfterRename.find((c) => c.id === cat1Id)?.sort, 20, '不传sort改名必须保留原sort=20')

  // 跨店分类重排必须拦截
  fail(await post(A, '/bar/category/reorder', [catBId]), '跨店分类重排应拦截')

  // 2) 关闭 cat1 allowSale（但 allowQrOrder=true）：收银台下单拦截，客人菜单也必须隐藏（Helium P1-2）
  ok(await put(A, '/bar/category/update', {
    id: cat1Id, name: '香槟洋酒',
    allowSale: false, allowQrOrder: true, manageStockVisible: true,
  }), '关分类收银台销售')
  if (qrTokenA1) {
    const gMenuNoSale = ok(await get({}, '/bar/guest/menu', { t: qrTokenA1 }), '关收银销售查客人菜单')
    assert.equal((gMenuNoSale.categories || []).some((c) => c.id === cat1Id), false, 'allowSale=false 分类不得出现在客人菜单')
    assert.equal((gMenuNoSale.products || []).some((p) => p.id === prodPromoId), false, 'allowSale=false 分类商品不得出现在客人菜单')
  }
  const oid = ok(await post(A, '/bar/order/open', { tableId: tableA1, guests: 2 }), '开台测分类闸门')
  fail(await post(A, '/bar/order/place', {
    orderId: oid, items: [{ productId: prodPromoId, quantity: 1 }], requestId: rid(),
  }), '分类关收银销售后点单应拦截')
  const pCheck = ok(await get(A, '/bar/product/get', { id: prodPromoId }), '查单品开关未覆写')
  assert.equal(pCheck.allowSale, true, '分类开关不应覆写单品 allowSale')

  // 恢复 allowSale，仅关 allowQrOrder：收银台可点，客人扫码菜单隐藏
  ok(await put(A, '/bar/category/update', {
    id: cat1Id, name: '香槟洋酒', sort: 20,
    allowSale: true, allowQrOrder: false, manageStockVisible: true,
  }), '开收银关扫码')
  if (qrTokenA1) {
    const gMenu = ok(await get({}, '/bar/guest/menu', { t: qrTokenA1 }), '客人扫码查菜单')
    const gCats = (gMenu.categories || []).map((c) => c.id)
    const gProds = (gMenu.products || []).map((p) => p.id)
    assert.equal(gCats.includes(cat1Id), false, '关扫码的分类不应对客人展示')
    assert.equal(gProds.includes(prodPromoId), false, '关扫码分类下商品不应对客人展示')
    assert.equal(gProds.includes(prodNormalId), true, '正常分类商品应对客人展示')
  }

  // 3) 关 manageStockVisible：库存总览不可见且建入库单拦截，不覆写单品 manageStock；恢复后重新可见
  ok(await put(A, '/bar/category/update', {
    id: cat1Id, name: '香槟洋酒', sort: 20,
    allowSale: true, allowQrOrder: true, manageStockVisible: false,
  }), '关分类库存可见')
  const ovHidden = ok(await get(A, '/bar/stock/overview'), '查隐藏后库存总览')
  assert.equal(ovHidden.items.some((x) => x.productId === prodPromoId), false, '分类关库存可见后商品不应进库存总览')
  fail(await post(A, '/bar/stock/doc/create', {
    docType: 'CG', items: [{ productId: prodPromoId, qty: 2, unitPriceFen: 3000 }],
  }), '分类关库存可见后建采购单应拦截')

  // 恢复全开并撤台
  ok(await put(A, '/bar/category/update', {
    id: cat1Id, name: '香槟洋酒', sort: 20,
    allowSale: true, allowQrOrder: true, manageStockVisible: true,
  }), '恢复分类三开关全开')
  const ovRestored = ok(await get(A, '/bar/stock/overview'), '查恢复后库存总览')
  assert.equal(ovRestored.items.some((x) => x.productId === prodPromoId), true, '恢复后商品重现库存总览')
  ok(await post(A, '/bar/order/cancel', { id: oid }), '撤台恢复空台')
})

test('#9/#10a-d 促销品批量配置 + 批量服务员单品提成 + 双轨提成引擎（结清/部分退款/反结账/赠送隔离）', async () => {
  // Helium P1-1：非店主 canAdmin=true 严禁篡改促销提成额/比例，仅店主可改
  fail(await post(staffAdminNoStock, '/bar/product/batch-promo', {
    productIds: [prodPromoId],
    isPromoItem: true,
    promoStaffIds: [staffAdminNoStock.userId],
    promoCommMode: 3,
    promoCommAmount: 100000,
    promoCommRateBp: 5000,
  }), '非店主 canAdmin 改促销提成应拦截')
  // 非店主仅切换促销品标记与名单（不动提成）允许正常操作
  ok(await post(staffAdminNoStock, '/bar/product/batch-promo', {
    productIds: [prodPromoId],
    isPromoItem: true,
    promoStaffIds: [staffPromoter.userId],
  }), '非店主仅更新促销品标记与名单放行')

  // Helium R2 P1-2：/bar/order/promoter-options 返回本店全部启用员工，含促销员
  const promoOpts = ok(await get(staffWaiter, '/bar/order/promoter-options'), '查促销员候选名单')
  assert.ok(promoOpts.some((x) => x.id === staffPromoter.userId), '促销员候选名单应包含在职促销员')

  // Helium R2 P2-4：省略 promoCommMode 且传不匹配提成字段应显式报错，绝不静默归零
  fail(await post(A, '/bar/product/batch-promo', {
    productIds: [prodNormalId],
    promoCommRateBp: 500,
  }), '省略 promoCommMode 传不匹配比例字段应拦截')

  // 1) 店主批量设置促销品：prodPromoId 设为促销品，指定促销员 staffPromoter，固定 ¥10(1000分)/份 + 5%(500bp)
  const cnt = ok(await post(A, '/bar/product/batch-promo', {
    productIds: [prodPromoId],
    isPromoItem: true,
    promoStaffIds: [staffPromoter.userId],
    promoCommMode: 3,
    promoCommAmount: 1000,
    promoCommRateBp: 500,
  }), '批量设置促销品')
  assert.equal(cnt, 1)

  // 同时通过批量接口给服务员设置该单品固定提成 ¥5(500分)/份（验证 #10d 与双轨）
  ok(await post(A, '/bar/product/batch-update', {
    productIds: [prodPromoId],
    commissionMode: 1,
    commissionAmount: 500,
  }), '批量设置服务员单品提成')

  // 等 2.2s 让新版提成规则 effectiveFrom 生效
  await new Promise((r) => setTimeout(r, 2200))

  const pDetail = ok(await get(A, '/bar/product/get', { id: prodPromoId }), '查促销品详情')
  assert.equal(pDetail.isPromoItem, true)
  assert.deepEqual(pDetail.promoStaffIds, [staffPromoter.userId])
  assert.equal(pDetail.promoCommMode, 3)
  assert.equal(pDetail.promoCommAmount, 1000)
  assert.equal(pDetail.promoCommRateBp, 500)
  assert.equal(pDetail.commissionMode, 1)
  assert.equal(pDetail.commissionAmount, 500)

  // 2) 开台点单校验：非促销品传 promoterId 拦截；非指定促销员传 promoterId 拦截
  const oid1 = ok(await post(staffWaiter, '/bar/order/open', { tableId: tableA1, guests: 4, staffId: staffWaiter.userId }), '服务员开台S01')
  fail(await post(staffWaiter, '/bar/order/place', {
    orderId: oid1, items: [{ productId: prodNormalId, quantity: 1, promoterId: staffPromoter.userId }], requestId: rid(),
  }), '非促销品传促销员应拦截')
  fail(await post(staffWaiter, '/bar/order/place', {
    orderId: oid1, items: [{ productId: prodPromoId, quantity: 1, promoterId: staffWaiter.userId }], requestId: rid(),
  }), '不在指定促销员名单应拦截')

  // 3) 正常点单：服务员点 3 支黑桃A（单价 10000 分），指定促销员 staffPromoter，其中赠送 1 支 -> 仅 2 支实收（20000 分）
  ok(await post(staffWaiter, '/bar/order/place', {
    orderId: oid1,
    items: [{ productId: prodPromoId, quantity: 3, promoterId: staffPromoter.userId }],
    requestId: rid(),
  }), '服务员点促销品')
  const det1 = ok(await get(staffWaiter, '/bar/order/get', { id: oid1 }), '查订单明细回显促销员')
  const item1 = det1.batches[0].items[0]
  assert.equal(item1.promoterId, staffPromoter.userId)
  assert.equal(item1.promoterName, '促销员小美')

  // 赠 1 支，剩 2 支收费 = 20000 分
  ok(await post(staffWaiter, '/bar/order/gift-item', {
    itemId: item1.id, quantity: 1, reason: '熟客赠送', requestId: rid(),
  }), '赠送1支促销品')

  // 现金结清 20000 分（收齐自动结清）并清台
  ok(await post(staffWaiter, '/bar/pay/pay', {
    orderId: oid1, method: 3, amount: 20000, requestId: rid(),
  }), '现金收款200元')
  ok(await post(staffWaiter, '/bar/order/clear', { orderId: oid1 }), '清台')

  // 4) 核对双轨提成：
  //    - 服务员：照拿 2 * 500 = 1000 分，业绩 20000 分
  //    - 促销员：固定 2 * 1000 = 2000 + 比例 round(20000 * 500 / 10000) = 1000 => 3000 分，promoQuantity = 2，业绩 0（不重复计店总业绩）
  const board1 = ok(await get(A, '/bar/perf/board', { range: 'today' }), '查今日业绩排行')
  assert.equal(board1.total.amount, 20000, '总业绩绝不可被促销员重复累加')
  const waiterLine = board1.list.find((l) => l.userId === staffWaiter.userId)
  const promoLine = board1.list.find((l) => l.userId === staffPromoter.userId)
  assert.ok(waiterLine, '服务员应在排行中')
  assert.ok(promoLine, '促销员应在排行中')
  assert.equal(waiterLine.amount, 20000)
  assert.equal(waiterLine.fixedCommission, 1000)
  assert.equal(waiterLine.commission, 1000, '服务员原有提成照拿不受影响')
  assert.equal(promoLine.amount, 0, '促销员不重复计营业额')
  assert.equal(promoLine.promoQuantity, 2)
  assert.equal(promoLine.promoCommission, 3000)
  assert.equal(promoLine.commission, 3000)

  const promoMyLines = ok(await get(staffPromoter, '/bar/perf/mine-lines'), '查促销员本人提成明细')
  const pSaleRow = promoMyLines.find((x) => x.kind === 'promo_sale')
  assert.ok(pSaleRow, '促销员明细应含 promo_sale 行')
  assert.equal(pSaleRow.commission, 3000)
  assert.equal(pSaleRow.quantity, 2)

  // 5) 结清后部分退款 50%（10000 分）：服务员扣回 500 分，促销员扣回 1500 分
  const payInfo = ok(await get(A, '/bar/pay/info', { orderId: oid1 }), '查支付单号')
  const pId = payInfo.payments[0].id
  ok(await post(A, '/bar/pay/refund', {
    paymentId: pId, amount: 10000, reason: '部分退款验证双轨扣回', requestId: rid(),
  }), '结清后部分退款100元')

  const boardAfterRef = ok(await get(A, '/bar/perf/board', { range: 'today' }), '查部分退款后排行')
  const wAfter = boardAfterRef.list.find((l) => l.userId === staffWaiter.userId)
  const pAfter = boardAfterRef.list.find((l) => l.userId === staffPromoter.userId)
  assert.equal(wAfter.clawback, 500, '服务员退款扣回500分')
  assert.equal(wAfter.commission, 500)
  assert.equal(pAfter.clawback, 1500, '促销员退款按比例扣回1500分')
  assert.equal(pAfter.commission, 1500)

  // 6) 反结账冲回验证：另开一单点 1 支黑桃A 结清后反结账，促销员提成与份数原样冲回
  const oid2 = ok(await post(staffWaiter, '/bar/order/open', { tableId: tableA1, guests: 2, staffId: staffWaiter.userId }), '开台测反结账')
  ok(await post(staffWaiter, '/bar/order/place', {
    orderId: oid2,
    items: [{ productId: prodPromoId, quantity: 1, promoterId: staffPromoter.userId }],
    requestId: rid(),
  }), '点1支黑桃A')
  ok(await post(staffWaiter, '/bar/pay/pay', { orderId: oid2, method: 3, amount: 10000, requestId: rid() }), '收100元自动结清')
  ok(await post(staffWaiter, '/bar/order/clear', { orderId: oid2 }), '清台oid2')

  const boardBeforeReopen = ok(await get(A, '/bar/perf/board', { range: 'today' }), '反结账前排行')
  const pBeforeReopen = boardBeforeReopen.list.find((l) => l.userId === staffPromoter.userId)
  assert.equal(pBeforeReopen.promoQuantity, 3)
  assert.equal(pBeforeReopen.commission, 3000) // 1500 + 1500

  ok(await post(A, '/bar/order/reopen', { orderId: oid2 }), '反结账oid2')
  const boardAfterReopen = ok(await get(A, '/bar/perf/board', { range: 'today' }), '反结账后排行')
  const pAfterReopen = boardAfterReopen.list.find((l) => l.userId === staffPromoter.userId)
  assert.equal(pAfterReopen.promoQuantity, 2, '反结账后促销份数还原')
  assert.equal(pAfterReopen.reopenCommission, 1500, '反结账冲回促销提成1500分')
  assert.equal(pAfterReopen.commission, 1500, '反结账后净促销提成还原')
})

test('#16 安全漏洞修复：非店主 canAdmin=true 但未勾 approveStock 严禁审批出入库，勾选后放行', async () => {
  // 1) 检查库存总览权限标识：canApproveStock 必须为 false
  const ov = ok(await get(staffAdminNoStock, '/bar/stock/overview'), '无审批权店长查库存总览')
  assert.equal(ov.canApproveStock, false, '非店主未勾 approveStock 时 canApproveStock 必须为 false')

  // 2) 创建采购入库草稿（即便传 approveImmediately=true 也只能存待审草稿）
  const doc = ok(await post(staffAdminNoStock, '/bar/stock/doc/create', {
    docType: 'CG',
    approveImmediately: true,
    items: [{ productId: prodNormalId, qty: 10, unitPriceFen: 2000 }],
    requestId: rid(),
  }), '建采购入库草稿')
  assert.equal(doc.status, 0, '无审批权时即使传 approveImmediately=true 也必须停在待审态')

  // 3) 直接调审批接口必须硬拦截
  fail(await post(staffAdminNoStock, '/bar/stock/doc/approve', { id: doc.id }), '未勾 approveStock 调审批接口必须拦截')

  // 4) 店主给该岗位勾选 approveStock=true 后，同一账号立即可以审批通过
  ok(await post(A, '/bar/staff/position-update', {
    id: posAdminNoStock,
    name: '店长含出入库审批',
    canVoid: true, canGift: true, giftLimited: false, giftCap: null, discountFloor: 50,
    canRefund: true, canShift: true, canCash: true,
    canStoreWineDirect: true, canAuditWine: true, canViewAllWine: true,
    canSeeSales: true, canSeeBooks: true, canPromo: true, canAdmin: true,
    extPerms: { approveStock: true, approveRecycle: false },
  }), '店主勾选 approveStock')
  const ov2 = ok(await get(staffAdminNoStock, '/bar/stock/overview'), '勾选后再查库存总览')
  assert.equal(ov2.canApproveStock, true)
  const approved = ok(await post(staffAdminNoStock, '/bar/stock/doc/approve', { id: doc.id }), '勾选 approveStock 后审批入库单')
  assert.equal(approved, true)
})
