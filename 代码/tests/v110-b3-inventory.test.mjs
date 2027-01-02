// 1.1.0 Batch 3（酒水进销存五件套全量闭环：库存/采购/出库/盘点/回收酒水 + 日结 XS·CJ·HS 与取酒 QJ）全链路自动化测试
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid, sql, bizToday, addDays } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, B
let areaId, tableA1, catWineId, catSnackId
let prodWhiskyId, prodWhiskyBoxSkuId, prodBeerId, prodSnackId
let staffPlain, staffClerk, staffApprover

before(async () => {
  ctx = await createShops(['A', 'B'], 'v110B3进销存五件套')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'member'])
  await setModules(ctx.root, B, ['wine', 'member'])

  areaId = ok(await post(A, '/bar/area/create', { name: '卡座区', sort: 1 }), '建区')
  tableA1 = ok(await post(A, '/bar/table/create', { areaId, no: 'K1', seats: 6, sort: 1 }), '建桌K1')

  catWineId = ok(await post(A, '/bar/category/create', { name: '威士忌洋酒', sort: 1 }), '建酒水分类')
  catSnackId = ok(await post(A, '/bar/category/create', { name: '小吃果盘', sort: 2 }), '建小吃分类')

  // 酒水1（管库存=默认1，含 支[ratio=1] 和 打[ratio=12] 两规格，预警=15，回收提成=500分=5元）
  prodWhiskyId = ok(await post(A, '/bar/product/create', {
    categoryId: catWineId, name: '山崎12年', price: 88000, status: 0, sort: 1,
    stockWarnQty: 15, recycleCommFen: 500, storagePolicy: 2,
    skus: [
      { name: '支', unitName: '支', price: 88000, isDefault: true, isWholeBottle: true, unitRatio: 1, sellable: true, status: 0, sort: 1 },
      { name: '打', unitName: '打', price: 960000, isDefault: false, isWholeBottle: false, unitRatio: 12, sellable: true, status: 0, sort: 2 },
    ],
  }), '建威士忌多规格')
  const prodWDetail = ok(await get(A, '/bar/product/get', { id: prodWhiskyId }), '查威士忌详情')
  assert.equal(prodWDetail.manageStock, true, '酒水类默认开启 manageStock=true')
  prodWhiskyBoxSkuId = prodWDetail.skus.find((s) => s.unitRatio === 12).id

  // 酒水2（管库存=1，预警=10，回收提成=300分=3元）
  prodBeerId = ok(await post(A, '/bar/product/create', {
    categoryId: catWineId, name: '精酿IPA', price: 4800, status: 0, sort: 2,
    stockWarnQty: 10, recycleCommFen: 300, storagePolicy: 2,
  }), '建精酿啤酒')

  // 小吃（按分类「小吃果盘」自动默认 manageStock=false）
  prodSnackId = ok(await post(A, '/bar/product/create', {
    categoryId: catSnackId, name: '脆骨鸡米花', price: 3800, status: 0, sort: 1,
  }), '建小吃')
  const prodSDetail = ok(await get(A, '/bar/product/get', { id: prodSnackId }), '查小吃详情')
  assert.equal(prodSDetail.manageStock, false, '小吃分类默认 manageStock=false')

  // 员工：无审核权普通服务员 + 有库存与回收审核权店长
  const sfx = Date.now().toString().slice(-5)
  const posPlain = ok(await post(A, '/bar/staff/position-create', {
    name: '普通服务员',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建普通岗')
  staffPlain = await addStaff(A, 'b3pl_' + sfx, '服务员甲', posPlain)

  const posClerk = ok(await post(A, '/bar/staff/position-create', {
    name: '仓管文员',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    workbenchModules: undefined,
    extPerms: { workbenchModules: ['stock', 'stock_in', 'stock_out'], approveStock: false, approveRecycle: false },
  }), '建仓管文员岗')
  staffClerk = await addStaff(A, 'b3ck_' + sfx, '仓管丙', posClerk)

  const posApp = ok(await post(A, '/bar/staff/position-create', {
    name: '库管主管',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: true, canCash: true,
    canStoreWineDirect: true, canAuditWine: true, canViewAllWine: true,
    canSeeSales: true, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { approveStock: true, approveRecycle: true },
  }), '建库管岗')
  staffApprover = await addStaff(A, 'b3ap_' + sfx, '库管乙', posApp)
})

after(async () => {
  if (ctx) await ctx.cleanup()
})

test('1) manage_stock=0 不可见与硬拦截 + 默认总库房自动预置 + 采购/出库 11 前缀、多规格折算与双审核并发锁', async () => {
  const whs = ok(await get(A, '/bar/stock/warehouses'), '查库房列表')
  assert.ok(whs.length >= 1 && whs[0].name === '默认总库房', '自动静默预置默认总库房')

  const ov0 = ok(await get(A, '/bar/stock/overview'), '查库存总览')
  assert.equal(ov0.items.some((x) => x.productId === prodSnackId), false, 'manage_stock=0 商品严禁出现在库存总览')
  assert.equal(ov0.items.some((x) => x.productId === prodWhiskyId), true)

  // 对 manage_stock=0 的小吃建入库单必须硬拦截
  fail(await post(A, '/bar/stock/doc/create', {
    docType: 'CG',
    items: [{ productId: prodSnackId, qty: 10, unitPriceFen: 1000 }],
  }), 'manage_stock=0 商品建采购单应拦截')

  // 无审核权的仓管文员提交采购入库单（2 打山崎12年 = 24 支，总价 120000 分 -> 反算单价 60000 分/打），即便传 approveImmediately=true 也只能存待审！
  const cgRes = ok(await post(staffClerk, '/bar/stock/doc/create', {
    docType: 'CG',
    requestId: rid(),
    approveImmediately: true,
    items: [{ productId: prodWhiskyId, skuId: prodWhiskyBoxSkuId, qty: 2, totalPriceFen: 120000 }],
  }), '仓管文员建CG待审单')
  assert.ok(cgRes.docNo.startsWith('CG'), `单号应以 CG 开头，实得 ${cgRes.docNo}`)
  assert.equal(cgRes.status, 0, '无审核权提交必须停在 status=0 待审核')

  // 未审核单据绝不改动库存！
  const ovBefore = ok(await get(A, '/bar/stock/overview'), '审核前查库存')
  assert.equal(ovBefore.items.find((x) => x.productId === prodWhiskyId).qty, 0, '未审核单据绝不可改库存')

  // 仓管文员自己审核必被拦
  fail(await post(staffClerk, '/bar/stock/doc/approve', { id: cgRes.id }), '无审核权审核必拦截')

  // 并发 5 个请求同时审核同一张 CG 单 -> 有且仅有 1 次成功，库存严格 +24（2 打 × 12），绝不加双倍！
  const appResults = await Promise.all(
    Array.from({ length: 5 }, () => post(staffApprover, '/bar/stock/doc/approve', { id: cgRes.id })),
  )
  assert.equal(appResults.filter((r) => r.code === 0).length, 1, '并发审核同一单据有且仅有 1 次成功')

  const ovAfter = ok(await get(A, '/bar/stock/overview'), '审核后查库存')
  const wRow = ovAfter.items.find((x) => x.productId === prodWhiskyId)
  assert.equal(wRow.qty, 24, '2 打 × 12 = 24 支')
  assert.equal(wRow.avgCostFen, 5000, '120000分 / 24支 = 5000分/支')

  // 测试反审 -> 冲回 0，再重审 -> 回到 24
  ok(await post(staffApprover, '/bar/stock/doc/unapprove', { id: cgRes.id }), '反审CG单')
  assert.equal(ok(await get(A, '/bar/stock/overview'), '反审后查库存').items.find((x) => x.productId === prodWhiskyId).qty, 0)
  ok(await post(staffApprover, '/bar/stock/doc/approve', { id: cgRes.id }), '重审CG单')
  assert.equal(ok(await get(A, '/bar/stock/overview'), '重审后查库存').items.find((x) => x.productId === prodWhiskyId).qty, 24)

  // 报损出库 BS 立刻审核扣 4 支 -> 剩 20；领用出库 LY 扣 10 支（让精酿成负库存 -10！）
  const bsRes = ok(await post(A, '/bar/stock/doc/create', {
    docType: 'BS', requestId: rid(), approveImmediately: true,
    items: [{ productId: prodWhiskyId, qty: 4 }],
  }), '建BS报损单')
  assert.ok(bsRes.docNo.startsWith('BS'))
  assert.equal(bsRes.status, 1)

  const lyRes = ok(await post(A, '/bar/stock/doc/create', {
    docType: 'LY', requestId: rid(), approveImmediately: true,
    items: [{ productId: prodBeerId, qty: 10 }],
  }), '建LY领用单将精酿扣至-10')
  assert.ok(lyRes.docNo.startsWith('LY'))

  // 负库存一键看 & 预警一键看 & 流水穿透 & 一键进货草稿
  const negOv = ok(await get(A, '/bar/stock/overview', { onlyNegative: 'true' }), '负库存一键看')
  assert.equal(negOv.items.length, 1)
  assert.equal(negOv.items[0].productId, prodBeerId)
  assert.equal(negOv.items[0].qty, -10)

  const warnOv = ok(await get(A, '/bar/stock/overview', { onlyWarn: 'true' }), '预警一键看')
  assert.ok(warnOv.items.some((x) => x.productId === prodBeerId))

  const restock = ok(await post(A, '/bar/stock/restock-from-warn', { requestId: rid() }), '一键进货草稿')
  assert.ok(restock.docNo.startsWith('CG'))
  assert.equal(restock.status, 0, '一键进货默认生成待审核草稿')
  ok(await post(A, '/bar/stock/doc/cancel', { id: restock.id }), '作废草稿')

  const ledger = ok(await get(A, '/bar/stock/ledger', { productId: prodWhiskyId }), '穿透查威士忌流水')
  assert.ok(ledger.total >= 4, '应含审核/反审/重审/报损全量流水')
})

test('2) 盘点单 PD 阻塞交班日结硬拦截 + 审核校准 + 盘亏盘盈自动分析表', async () => {
  // 开一班准备测日结拦截
  const shiftId = ok(await post(A, '/bar/shift/open', { openingCash: 10000 }), '开班')

  // 录入实盘：山崎12年当前账面 20，实盘 18（盘亏 -2）-> 仅存待审
  const pdRes = ok(await post(A, '/bar/stock/doc/create', {
    docType: 'PD', requestId: rid(), approveImmediately: false,
    items: [{ productId: prodWhiskyId, qty: 18 }],
  }), '建待审PD盘点单')
  assert.ok(pdRes.docNo.startsWith('PD'))
  assert.equal(pdRes.status, 0)

  // 存在待审 PD 盘点单时，收银员日结交班必须硬拦截！
  const closeBlocked = await post(A, '/bar/shift/close', { shiftId, cashCounted: 10000 })
  assert.notEqual(closeBlocked.code, 0, '存在待审盘点单时必须拦截交班日结')
  assert.ok(String(closeBlocked.msg || '').includes('盘点'), `拦截提示应提及盘点，实得：${closeBlocked.msg}`)

  // 审核 PD 单 -> 库存直接校准为 18（账面 20 -> 实盘 18，差量 -2）
  ok(await post(A, '/bar/stock/doc/approve', { id: pdRes.id }), '审核PD盘点单')
  const ov = ok(await get(A, '/bar/stock/overview'), '盘点后查库存')
  assert.equal(ov.items.find((x) => x.productId === prodWhiskyId).qty, 18)

  // 查盘亏盘盈自动分析表
  const vr = ok(await get(A, '/bar/stock/check/variance', { docId: pdRes.id }), '查盘亏盘盈分析')
  assert.equal(vr.totalLossQty, 2)
  assert.equal(vr.rows.length, 1)
  assert.equal(vr.rows[0].bookQty, 20)
  assert.equal(vr.rows[0].actualQty, 18)
  assert.equal(vr.rows[0].diffQty, -2)
  assert.equal(vr.rows[0].costDiffFen, -10000, '-2 支 × 5000 分均价 = -10000 分')

  // 审核完盘点单后，交班日结恢复畅通！
  ok(await post(A, '/bar/shift/close', { shiftId, cashCounted: 10000 }), '审核PD后交班畅通')
})

test('3) 回收酒水闭环（提成/审核/反审硬防虚增）+ 手动 HS 与日结 HS 零双入 + 日结统一 XS/CJ/QJ + 多租户隔离', async () => {
  // v1.6.0 #16：开启日结自动生成库存单据开关（覆盖 XS/TL/CJ/QJ/HS）
  ok(await post(A, '/bar/shop-setting/params', { autoStockDocOnDailyClose: true }), '开启日结自动生成库存单据开关')

  const dayM5 = addDays(bizToday(), -5)
  const shiftId = ok(await post(A, '/bar/shift/open', { openingCash: 10000 }), '新开班D-5')
  sql(`UPDATE bar_shift SET biz_date = '${dayM5}' WHERE tenant_id = ${A.tenantId} AND id = ${shiftId}`)

  // A) 回收酒水：普通员工提交 2 瓶山崎(提成 2*500=1000分) + 3 瓶精酿(提成 3*300=900分) -> 状态=0 待审
  const rc1 = ok(await post(staffPlain, '/bar/wine-recycle/submit', {
    tableId: tableA1, remark: '未开封回库', requestId: rid(),
    items: [
      { productId: prodWhiskyId, qty: 2 },
      { productId: prodBeerId, qty: 3 },
    ],
  }), '普通员工提交回收单')
  assert.equal(rc1.status, 0, '无回收审核权提交为待审')
  assert.equal(rc1.totalCommFen, 1900)

  // 普通员工自己审核被拦
  fail(await post(staffPlain, '/bar/wine-recycle/approve', { id: rc1.id }), '无权审核回收单应拦截')
  // 库管审核通过
  ok(await post(staffApprover, '/bar/wine-recycle/approve', { id: rc1.id }), '库管审核回收单')

  // 普通员工看自己提成汇总
  const myList = ok(await get(staffPlain, '/bar/wine-recycle/list'), '普通员工查自己提成')
  assert.equal(myList.myApprovedCommFen, 1900)
  const rcRow = myList.list.find((x) => x.id === rc1.id)
  const whiskyRcItem = rcRow.items.find((x) => x.productId === prodWhiskyId)
  const beerRcItem = rcRow.items.find((x) => x.productId === prodBeerId)

  // 方式① 手动仅勾选山崎 2 瓶生成 HS 入库单 -> 山崎库存 18 + 2 = 20；精酿暂不入库留给日结统一入！
  const hsManual = ok(await post(staffApprover, '/bar/wine-recycle/stock-in', {
    recycleItemIds: [whiskyRcItem.id], requestId: rid(),
  }), '手动勾选山崎HS入库')
  assert.ok(hsManual.docNo.startsWith('HS'))
  assert.equal(ok(await get(A, '/bar/stock/overview'), '手动HS后查库存').items.find((x) => x.productId === prodWhiskyId).qty, 20)

  // 重复手动入库同一明细必拦截！
  fail(await post(staffApprover, '/bar/wine-recycle/stock-in', {
    recycleItemIds: [whiskyRcItem.id], requestId: rid(),
  }), '已入库回收明细不得重复HS入库')

  // 已生成 HS 入库单时直接反审回收单必硬拦截（防止库存虚增）！
  fail(await post(staffApprover, '/bar/wine-recycle/unapprove', { id: rc1.id }), '已生成HS入库单时禁止直接反审回收单')

  // B) 营业点单销售 + 存整支酒 + 取整支酒（触发实时 QJ 出库）
  const ordId = ok(await post(A, '/bar/order/open', { tableId: tableA1, guests: 2 }), '开台K1')
  // 卖 3 支山崎12年（后续日结 XS 扣 3）+ 2 份小吃（不管理库存，不进 XS）
  ok(await post(A, '/bar/order/place', {
    orderId: ordId, requestId: rid(),
    items: [
      { productId: prodWhiskyId, quantity: 3 },
      { productId: prodSnackId, quantity: 2 },
    ],
  }), 'K1下单')
  const payInfo = ok(await get(A, '/bar/pay/info', { orderId: ordId }), '查K1待付')
  ok(await post(A, '/bar/pay/pay', { orderId: ordId, method: 3, amount: payInfo.remaining, requestId: rid() }), 'K1现金结清')
  await post(A, '/bar/order/clear', { orderId: ordId })

  // 存 2 支整支山崎（1 支留着给日结 CJ +2，另 1 支当场整支取出触发 QJ -1）
  const storeRes = ok(await post(A, '/bar/wine/store', {
    productId: prodWhiskyId, customerName: '陈总', customerPhone: '13800138888',
    remain: 100, count: 2, days: 30,
  }), '存2支整支山崎')
  const wineId1 = Array.isArray(storeRes) ? storeRes[0] : storeRes
  // 整支取出 1 支 -> v1.6.0 #16 营业中不提前生 XS/QJ/CJ 单，库存仍保持 20
  ok(await post(A, '/bar/wine/take', { id: wineId1, customerPhone: '13800138888', remainAfter: 0, requestId: rid() }), '整支取出1支')
  assert.equal(ok(await get(A, '/bar/stock/overview'), '营业中不提前扣库存').items.find((x) => x.productId === prodWhiskyId).qty, 20)

  // C) 先普通交班（不生单），再执行 D-5 日结 -> 统一一次性生成：
  //   - XS（销售 -3）
  //   - CJ（本营业日存入 2 支整支山崎 +2）
  //   - QJ（本营业日取出 1 支整支山崎 -1）
  //   - HS（剩余未入库的精酿回收 3 瓶 +3；绝不再把已手动入库的山崎 2 瓶重入！）
  //   最终预期：山崎 = 20 - 3 + 2 - 1 = 18；精酿 = -10 + 3 = -7
  ok(await post(A, '/bar/shift/close', { shiftId, cashCounted: 10000 + payInfo.remaining }), '普通交班不提前生单')
  assert.equal(ok(await get(A, '/bar/stock/overview'), '普通交班后库存不变').items.find((x) => x.productId === prodWhiskyId).qty, 20)
  const s3Eod = ok(await post(A, '/bar/shift/open', { openingCash: 0 }), '开D-5日结收口班')
  sql(`UPDATE bar_shift SET biz_date = '${dayM5}' WHERE tenant_id = ${A.tenantId} AND id = ${s3Eod}`)
  ok(await post(A, '/bar/shift/eod-close', { expectedShiftId: s3Eod, cashCountedFen: 0, requestId: rid('eod3') }), '执行D-5日结统一生成XS/CJ/QJ/HS')

  const ovFinal = ok(await get(A, '/bar/stock/overview'), '日结后查最终库存')
  assert.equal(ovFinal.items.find((x) => x.productId === prodWhiskyId).qty, 18, '山崎应为 20 - 3(日结XS) - 1(日结QJ) + 2(日结CJ) = 18（绝无 HS/XS 双扣双入！）')
  assert.equal(ovFinal.items.find((x) => x.productId === prodBeerId).qty, -7, '精酿应为 -10 + 3(日结HS) = -7')

  // 确认 XS / CJ / QJ / HS 四种联动单据全部可查且前缀严格独立
  const allDocs = ok(await get(A, '/bar/stock/doc/page', { pageNo: 1, pageSize: 50 }), '查全部单据')
  const prefixes = new Set(allDocs.list.map((d) => d.docType))
  for (const px of ['CG', 'BS', 'LY', 'PD', 'HS', 'QJ', 'XS', 'CJ']) {
    assert.ok(prefixes.has(px), `单据列表应包含严格前缀 ${px}`)
  }

  // 多租户严格隔离：B 店看不到 A 店库存、单据、回收单，且不能审核/反审 A 店单据
  const bOv = ok(await get(B, '/bar/stock/overview'), 'B店查库存')
  assert.equal(bOv.items.some((x) => x.productId === prodWhiskyId), false)
  const bDocs = ok(await get(B, '/bar/stock/doc/page', { pageNo: 1, pageSize: 50 }), 'B店查单据')
  assert.equal(bDocs.total, 0)
  fail(await post(B, '/bar/stock/doc/unapprove', { id: hsManual.id }), 'B店反审A店单据应拦截')
  const bRc = ok(await get(B, '/bar/wine-recycle/list'), 'B店查回收')
  assert.equal(bRc.list.length, 0)
})

test('4) Helium 回归红线：权限与成本隔离 + HS反审禁重审 + 跨班反结净额防XS双扣 + 撤销取酒回补库存 + CG反审回滚均价', async () => {
  // 4.1 P1-5：无库存权普通服务员拦截库存/供应商/盘点接口，仅允许轻量 /wine-recycle/products（无进价成本泄漏）
  fail(await get(staffPlain, '/bar/stock/overview'), '普通服务员查库存总览必拦截')
  fail(await get(staffPlain, '/bar/stock/suppliers'), '普通服务员查供应商必拦截')
  fail(await post(staffPlain, '/bar/stock/doc/create', {
    docType: 'CG', requestId: rid(), items: [{ productId: prodWhiskyId, qty: 1 }],
  }), '普通服务员建CG单必拦截')
  fail(await post(staffPlain, '/bar/stock/doc/create', {
    docType: 'PD', requestId: rid(), items: [{ productId: prodWhiskyId, qty: 18 }],
  }), '普通服务员建PD单必拦截')
  const rcProds = ok(await get(staffPlain, '/bar/wine-recycle/products'), '普通服务员查回收酒品清单')
  assert.ok(rcProds.some((p) => p.productId === prodWhiskyId))
  assert.equal('avgCostFen' in rcProds[0], false, '回收清单不得泄漏成本价')

  // 仓管文员（无 canSeeBooks/canAdmin）看库存时成本与总估值严格脱敏为 0，且不可建 PD 盘点单阻塞交班
  const clerkOv = ok(await get(staffClerk, '/bar/stock/overview'), '仓管文员查库存总览')
  assert.equal(clerkOv.totalValueFen, 0, '无看账权限不可见总估值')
  assert.equal(clerkOv.items.every((x) => x.avgCostFen === 0), true, '无看账权限不可见单品成本均价')
  fail(await post(staffClerk, '/bar/stock/doc/create', {
    docType: 'PD', requestId: rid(), items: [{ productId: prodWhiskyId, qty: 18 }],
  }), '无审核/交班权限不得建PD阻塞交班')

  // 4.2 P0-2：HS 入库单反审后直接作废(status=2)不可重审，防止对已释放的回收单双入库存
  const beerBeforeHs = ok(await get(A, '/bar/stock/overview'), '查HS前精酿').items.find((x) => x.productId === prodBeerId).qty
  const rc2 = ok(await post(staffApprover, '/bar/wine-recycle/submit', {
    requestId: rid(), items: [{ productId: prodBeerId, qty: 2 }],
  }), '库管提交回收单直审')
  assert.equal(rc2.status, 1)
  const rc2List = ok(await get(staffApprover, '/bar/wine-recycle/list'), '查rc2明细')
  const rc2ItemId = rc2List.list.find((r) => r.id === rc2.id).items[0].id
  const hs2 = ok(await post(staffApprover, '/bar/wine-recycle/stock-in', {
    recycleItemIds: [rc2ItemId], requestId: rid(),
  }), '手动生成HS2')
  assert.equal(ok(await get(A, '/bar/stock/overview'), 'HS2后精酿').items.find((x) => x.productId === prodBeerId).qty, beerBeforeHs + 2)
  ok(await post(staffApprover, '/bar/stock/doc/unapprove', { id: hs2.id }), '反审HS2')
  assert.equal(ok(await get(A, '/bar/stock/overview'), '反审HS2后精酿归位').items.find((x) => x.productId === prodBeerId).qty, beerBeforeHs)
  const hs2Row = ok(await get(A, '/bar/stock/doc/page', { docType: 'HS', pageNo: 1, pageSize: 20 }), '查HS列表').list.find((d) => d.id === hs2.id)
  assert.equal(hs2Row.status, 2, 'HS反审后必须直接变为 status=2 已作废，不得回退待审')
  fail(await post(staffApprover, '/bar/stock/doc/approve', { id: hs2.id }), '已反审作废的HS单严禁重审双入')
  // 清理 rc2：反审并作废，避免影响后续日结自动 HS
  ok(await post(staffApprover, '/bar/wine-recycle/unapprove', { id: rc2.id }), 'HS反审后回收单可反审')
  ok(await post(staffApprover, '/bar/wine-recycle/cancel', { id: rc2.id }), '作废rc2')

  // 4.3 P1-8 + v1.6.0 #16：无班次存整支(D-4) + 取出 -> D-4 日结统一 CJ(+1)+QJ(-1) 净 0 -> 次日 D-3 跨日撤销取酒 -> D-3 日结 EOD:UQJ(+1) -> D-2 再取 QJ(-1) 严格对称！
  const dayM4 = addDays(bizToday(), -4)
  const dayM3 = addDays(bizToday(), -3)
  const dayM2 = addDays(bizToday(), -2)
  const wBeforeUndo = ok(await get(A, '/bar/stock/overview'), '查取酒前山崎').items.find((x) => x.productId === prodWhiskyId).qty
  // D-4 无班次存 1 支并取走
  const stIds = ok(await post(A, '/bar/wine/store', {
    productId: prodWhiskyId, customerName: '王总', customerPhone: '13900139999', remain: 100, count: 1, days: 30,
  }), '无班次存1支测对称CJ与撤销取酒')
  const wId = Array.isArray(stIds) ? stIds[0] : stIds
  ok(await post(A, '/bar/wine/take', { id: wId, customerPhone: '13900139999', remainAfter: 0, requestId: rid() }), '整支取出')
  sql(`UPDATE bar_wine_log SET biz_date = '${dayM4}' WHERE tenant_id = ${A.tenantId} AND wine_id = ${wId}`)
  const sD4 = ok(await post(A, '/bar/shift/open', { openingCash: 0 }), '开D-4空班对齐营业日')
  sql(`UPDATE bar_shift SET biz_date = '${dayM4}' WHERE tenant_id = ${A.tenantId} AND id = ${sD4}`)
  ok(await post(A, '/bar/shift/eod-close', { expectedShiftId: sD4, cashCountedFen: 0, requestId: rid('eod4a') }), 'D-4日结统一CJ(+1)+QJ(-1)')
  assert.equal(ok(await get(A, '/bar/stock/overview'), 'D-4日结后CJ+1/QJ-1严格归位').items.find((x) => x.productId === prodWhiskyId).qty, wBeforeUndo)

  // D-3 跨日撤销取酒 -> D-3 日结生成 EOD:UQJ(+1) 精确回补 +1
  const sD3 = ok(await post(A, '/bar/shift/open', { openingCash: 0 }), '开D-3班')
  sql(`UPDATE bar_shift SET biz_date = '${dayM3}' WHERE tenant_id = ${A.tenantId} AND id = ${sD3}`)
  const wDetail = ok(await get(A, '/bar/wine/get', { id: wId }), '查酒详情拿取酒logId')
  const takeLog = wDetail.logs.find((l) => l.type === 2 || String(l.note || '').includes('取')) || wDetail.logs[0]
  ok(await post(A, '/bar/wine/undo-take', { id: wId, logId: takeLog.id }), '店主跨日撤销取酒')
  ok(await post(A, '/bar/shift/eod-close', { expectedShiftId: sD3, cashCountedFen: 0, requestId: rid('eod4b') }), 'D-3日结生成EOD:UQJ(+1)')
  assert.equal(ok(await get(A, '/bar/stock/overview'), 'D-3跨日撤销取酒日结回补+1').items.find((x) => x.productId === prodWhiskyId).qty, wBeforeUndo + 1)

  // D-2 二次取出 + 4.4 同营业日跨班反结账退 1 支 -> D-2 日结统一 QJ(-1) 与 XS(-1)，净变动 -2（回到 wBeforeUndo - 1）！
  const s1 = ok(await post(A, '/bar/shift/open', { openingCash: 10000 }), '开班S1(D-2)')
  sql(`UPDATE bar_shift SET biz_date = '${dayM2}' WHERE tenant_id = ${A.tenantId} AND id = ${s1}`)
  ok(await post(A, '/bar/wine/take', { id: wId, customerPhone: '13900139999', remainAfter: 0, requestId: rid() }), 'D-2二次取出')
  const ord2 = ok(await post(A, '/bar/order/open', { tableId: tableA1, guests: 2 }), '开台测反结')
  ok(await post(A, '/bar/order/place', {
    orderId: ord2, requestId: rid(), items: [{ productId: prodWhiskyId, quantity: 2 }],
  }), '点2支山崎')
  const pay2 = ok(await get(A, '/bar/pay/info', { orderId: ord2 }), '查待付')
  const payId2 = ok(await post(A, '/bar/pay/pay', { orderId: ord2, method: 3, amount: pay2.remaining, requestId: rid() }), '现金结清')
  await post(A, '/bar/order/clear', { orderId: ord2 })
  ok(await post(A, '/bar/shift/close', { shiftId: s1, cashCounted: 10000 + pay2.remaining }), 'S1普通交班')

  // S2 同营业日跨班反结账：退 1 支山崎 -> 退差价 -> 重新结清 -> D-2 日结统一净扣 XS(-1) + QJ(-1)
  const s2 = ok(await post(A, '/bar/shift/open', { openingCash: 10000 }), '开班S2(D-2)')
  sql(`UPDATE bar_shift SET biz_date = '${dayM2}' WHERE tenant_id = ${A.tenantId} AND id = ${s2}`)
  ok(await post(A, '/bar/order/reopen', { orderId: ord2 }), 'S2同营业日跨班反结账')
  const ord2Detail = ok(await get(A, '/bar/order/get', { id: ord2 }), '查反结单明细')
  const allItems = (ord2Detail.batches || []).flatMap((b) => b.items || [])
  const itemWhisky = allItems.find((it) => it.productId === prodWhiskyId)
  ok(await post(A, '/bar/order/void-item', { itemId: itemWhisky.id, quantity: 1, reason: '少喝1支', requestId: rid() }), '退1支山崎')
  const afterVoidInfo = ok(await get(A, '/bar/pay/info', { orderId: ord2 }), '查退1支后账单')
  const overpaid = Math.max(0, (afterVoidInfo.paid || 0) - (afterVoidInfo.payable || 0))
  if (overpaid > 0) {
    ok(await post(A, '/bar/pay/refund', { paymentId: payId2, amount: overpaid, reason: '反结退差价', requestId: rid() }), '退差价')
  }
  ok(await post(A, '/bar/pay/settle', { orderId: ord2 }), '反结重新结清')
  ok(await post(A, '/bar/shift/eod-close', { expectedShiftId: s2, cashCountedFen: Math.max(0, 10000 - overpaid), requestId: rid('eod4c') }), 'D-2日结净额统一生单')
  assert.equal(
    ok(await get(A, '/bar/stock/overview'), 'D-2日结跨班反结退1支+二次取酒').items.find((x) => x.productId === prodWhiskyId).qty,
    wBeforeUndo - 1,
    '跨班反结账退1支+二次取酒后最终库存严格为 wBeforeUndo - 1（绝无 XS 双扣！）',
  )

  // 4.5 P2-15 & 二轮 P1-5：同一采购单 CG 包含同款商品多行时，反审必须逆序还原最初 avgCostFen（而非中间均价）
  const wRowBeforeCg = ok(await get(A, '/bar/stock/overview'), '查CG前均价').items.find((x) => x.productId === prodWhiskyId)
  const oldAvg = wRowBeforeCg.avgCostFen
  assert.equal(oldAvg, 5000)
  const cgHighRid = rid()
  const cgHigh = ok(await post(staffApprover, '/bar/stock/doc/create', {
    docType: 'CG', requestId: cgHighRid, approveImmediately: true,
    items: [
      { productId: prodWhiskyId, qty: 6, unitPriceFen: 12000 },
      { productId: prodWhiskyId, qty: 4, unitPriceFen: 18000 },
    ],
  }), '多行高价采购拉高均价')
  const wRowAfterCg = ok(await get(A, '/bar/stock/overview'), '多行高价CG后查均价').items.find((x) => x.productId === prodWhiskyId)
  assert.ok(wRowAfterCg.avgCostFen > oldAvg, `均价应升高，原 ${oldAvg} 现 ${wRowAfterCg.avgCostFen}`)
  // 二轮 P1-3：无成本权限的仓管文员分页查单据，items[].beforeAvgCostFen 必须脱敏为 null
  const clerkDocs = ok(await get(staffClerk, '/bar/stock/doc/page', { direction: 1, pageNo: 1, pageSize: 20 }), '仓管文员查入库单')
  const clerkCg = clerkDocs.list.find((d) => d.id === cgHigh.id)
  assert.ok(clerkCg, '仓管文员可见CG单')
  assert.equal(clerkCg.totalAmountFen, 0)
  assert.equal(clerkCg.items.every((it) => it.unitPriceFen === 0 && it.totalPriceFen === 0 && it.beforeAvgCostFen == null), true, '无成本权限不得泄漏 beforeAvgCostFen')
  ok(await post(staffApprover, '/bar/stock/doc/unapprove', { id: cgHigh.id }), '反审多行高价CG')
  const wRowRolled = ok(await get(A, '/bar/stock/overview'), '反审CG后查均价').items.find((x) => x.productId === prodWhiskyId)
  assert.equal(wRowRolled.avgCostFen, oldAvg, '多行同品CG反审必须精确恢复最初移动加权均价 5000')
  ok(await post(staffApprover, '/bar/stock/doc/cancel', { id: cgHigh.id }), '作废高价CG')

  // 4.6 二轮 P1-4：系统自动生成的 TL 单据（日结跨日撤销取酒 EOD:UQJ）必须标 systemAuto=true 且禁止手工反审
  const tlDocs = ok(await get(A, '/bar/stock/doc/page', { docType: 'TL', pageNo: 1, pageSize: 20 }), '查TL单')
  assert.ok(tlDocs.list.length >= 1, '应存在跨日撤销取酒自动生成的 EOD:UQJ TL单')
  for (const td of tlDocs.list) {
    assert.equal(td.systemAuto, true, `系统自动TL单 ${td.docNo} 必须标 systemAuto=true`)
    fail(await post(staffApprover, '/bar/stock/doc/unapprove', { id: td.id }), `系统自动TL单 ${td.docNo} 严禁手工反审`)
  }

  // 4.7 二轮 P1-1：stockInManual 复用已有非 HS 单的 requestId 必抛 REQUEST_ID_REUSED 且绝不误盖 in_doc_id
  const rc3 = ok(await post(staffApprover, '/bar/wine-recycle/submit', {
    requestId: rid(), items: [{ productId: prodBeerId, qty: 1 }],
  }), '建rc3测rid复用')
  const rc3ItemId = ok(await get(staffApprover, '/bar/wine-recycle/list'), '查rc3').list.find((r) => r.id === rc3.id).items[0].id
  fail(await post(staffApprover, '/bar/wine-recycle/stock-in', {
    recycleItemIds: [rc3ItemId], requestId: cgHighRid,
  }), 'stockInManual 复用 CG 单 requestId 必拦')
  const rc3AfterBad = ok(await get(staffApprover, '/bar/wine-recycle/list'), '核验rc3未被误标已入库').list.find((r) => r.id === rc3.id).items[0]
  assert.equal(rc3AfterBad.inDocId, null, '失败复用绝不可把 in_doc_id 盖到无关单据')
  // 同 rid 重复提交相同明细应幂等成功；用同一 HS rid 传不同明细必拦
  const hs3Rid = rid()
  const hs3a = ok(await post(staffApprover, '/bar/wine-recycle/stock-in', { recycleItemIds: [rc3ItemId], requestId: hs3Rid }), '正常HS入库rc3')
  const hs3b = ok(await post(staffApprover, '/bar/wine-recycle/stock-in', { recycleItemIds: [rc3ItemId], requestId: hs3Rid }), '同rid同明细幂等重放')
  assert.equal(hs3b.id, hs3a.id)
})

test('5) L3 红队终审回归：P1-1 存酒快照对称防双扣 + P1-3 CG反审LIFO + P1-5 costPrice 脱敏 + P2-3 PD挂起期出入库不丢失', async () => {
  // 5.1 L3 P1-1：关闭开关期间存整支酒并取出，日结绝不触发 QJ(-1) 双扣库存（即便取酒前刚打开开关也不失配！）
  const dayM1 = addDays(bizToday(), -1)
  ok(await post(A, '/bar/shop-setting/params', { autoStockDocOnDailyClose: false, wineAutoStockIn: false }), '确保关闭日结自动生单开关')
  const wBeforeOff = ok(await get(A, '/bar/stock/overview'), '关开关前山崎').items.find((x) => x.productId === prodWhiskyId).qty
  const sD1 = ok(await post(A, '/bar/shift/open', { openingCash: 0 }), '开D-1班')
  sql(`UPDATE bar_shift SET biz_date = '${dayM1}' WHERE tenant_id = ${A.tenantId} AND id = ${sD1}`)
  const stOffIds = ok(await post(A, '/bar/wine/store', {
    productId: prodWhiskyId, customerName: '赵总', customerPhone: '13700137777', remain: 100, count: 1, days: 30,
  }), '关开关时存1支山崎')
  const wOffId = Array.isArray(stOffIds) ? stOffIds[0] : stOffIds
  // 模拟切开开关再取酒并日结 -> 该瓶快照 auto_stock_in=false，日结绝不扣 QJ(-1)
  ok(await post(A, '/bar/shop-setting/params', { autoStockDocOnDailyClose: true }), '取酒前切开日结自动生单开关')
  ok(await post(A, '/bar/wine/take', { id: wOffId, customerPhone: '13700137777', remainAfter: 0, requestId: rid() }), '取出关开关期存的酒')
  ok(await post(A, '/bar/shift/eod-close', { expectedShiftId: sD1, cashCountedFen: 0, requestId: rid('eod5a') }), 'D-1日结验证快照对称')
  assert.equal(
    ok(await get(A, '/bar/stock/overview'), '关开关期存酒取出并日结后库存不变').items.find((x) => x.productId === prodWhiskyId).qty,
    wBeforeOff,
    'L3 P1-1 关开关期间存入的酒取出后日结严禁生成 QJ 双扣库存',
  )
  ok(await post(A, '/bar/shop-setting/params', { autoStockDocOnDailyClose: false, wineAutoStockIn: false }), '恢复关闭开关')

  // 5.2 L3 P1-3：CG1 -> CG2 连续采购同商品 -> 反审 CG1 必被 LIFO 硬拦，先反审 CG2 后再反审 CG1 才放行并精确还原均价
  const oldAvg = ok(await get(A, '/bar/stock/overview'), 'LIFO前均价').items.find((x) => x.productId === prodWhiskyId).avgCostFen
  const cg1 = ok(await post(staffApprover, '/bar/stock/doc/create', {
    docType: 'CG', requestId: rid(), approveImmediately: true,
    items: [{ productId: prodWhiskyId, qty: 2, unitPriceFen: 10000 }],
  }), '采购CG1')
  const cg2 = ok(await post(staffApprover, '/bar/stock/doc/create', {
    docType: 'CG', requestId: rid(), approveImmediately: true,
    items: [{ productId: prodWhiskyId, qty: 2, unitPriceFen: 20000 }],
  }), '采购CG2')
  fail(await post(staffApprover, '/bar/stock/doc/unapprove', { id: cg1.id }), 'L3 P1-3 存在更晚已审CG2时严禁反审CG1抹掉均价')
  ok(await post(staffApprover, '/bar/stock/doc/unapprove', { id: cg2.id }), '先逆序反审CG2')
  ok(await post(staffApprover, '/bar/stock/doc/unapprove', { id: cg1.id }), '再反审CG1放行')
  assert.equal(ok(await get(A, '/bar/stock/overview'), '逆序反审后均价恢复').items.find((x) => x.productId === prodWhiskyId).avgCostFen, oldAvg)
  ok(await post(staffApprover, '/bar/stock/doc/cancel', { id: cg2.id }), '作废CG2')
  ok(await post(staffApprover, '/bar/stock/doc/cancel', { id: cg1.id }), '作废CG1')

  // 5.3 L3 P1-5：/bar/product/get 与 /page 对无成本权员工脱敏 costPrice=null，店主可见真实 costPrice
  const prodCostId = ok(await post(A, '/bar/product/create', {
    categoryId: catWineId, name: '成本保密单麦', price: 68000, costPrice: 22000, status: 0, sort: 9,
  }), '店主建带成本价商品')
  assert.equal(ok(await get(A, '/bar/product/get', { id: prodCostId }), '店主查商品').costPrice, 22000)
  assert.equal(ok(await get(staffPlain, '/bar/product/get', { id: prodCostId }), '普通员工查商品').costPrice, null, 'L3 P1-5 无成本权限不得读取 costPrice')
  const plainPage = ok(await get(staffPlain, '/bar/product/page', { pageNo: 1, pageSize: 100, status: 0 }), '普通员工分页查商品')
  const hitInPage = plainPage.list.find((x) => x.id === prodCostId)
  assert.ok(hitInPage && hitInPage.costPrice == null, 'L3 P1-5 /product/page 必须脱敏 costPrice')

  // 5.4 L3 P2-3：待审 PD 盘点单建单时固化账面快照 -> 盘点挂起期间审核合法 CG(+5) -> 再审核 PD(盘亏-1) -> 最终净变化 = +5 - 1 = +4，绝不吞掉挂起期采购！
  const wBeforePd = ok(await get(A, '/bar/stock/overview'), 'PD前山崎').items.find((x) => x.productId === prodWhiskyId).qty
  const pdSnap = ok(await post(staffApprover, '/bar/stock/doc/create', {
    docType: 'PD', requestId: rid(), approveImmediately: false,
    items: [{ productId: prodWhiskyId, qty: wBeforePd - 1 }],
  }), '建待审PD快照盘亏-1')
  const cgMid = ok(await post(staffApprover, '/bar/stock/doc/create', {
    docType: 'CG', requestId: rid(), approveImmediately: true,
    items: [{ productId: prodWhiskyId, qty: 5, unitPriceFen: oldAvg }],
  }), 'PD挂起期合法采购+5')
  ok(await post(staffApprover, '/bar/stock/doc/approve', { id: pdSnap.id }), '审核PD叠加盘亏-1')
  assert.equal(
    ok(await get(A, '/bar/stock/overview'), 'PD审核后应保留挂起期CG+5并叠加盘亏-1').items.find((x) => x.productId === prodWhiskyId).qty,
    wBeforePd + 5 - 1,
    'L3 P2-3 PD 审核严禁直接覆写吞掉盘点挂起期合法采购',
  )
  // 清理还原（反审并作废）
  ok(await post(staffApprover, '/bar/stock/doc/unapprove', { id: pdSnap.id }), '反审pdSnap')
  ok(await post(staffApprover, '/bar/stock/doc/cancel', { id: pdSnap.id }), '作废pdSnap')
  ok(await post(staffApprover, '/bar/stock/doc/unapprove', { id: cgMid.id }), '反审cgMid')
  ok(await post(staffApprover, '/bar/stock/doc/cancel', { id: cgMid.id }), '作废cgMid')

  // 5.5 L3 rc3 P2 + v1.6.0 #16：跨班存酒审批边界——班次 A 提交待审整支存酒 -> 班次 B 审核通过 -> 当日日结统一补入 CJ(+1)！
  ok(await post(A, '/bar/shop-setting/params', { autoStockDocOnDailyClose: true }), '开启日结自动生成库存单据测跨班审批')
  ok(await post(A, '/bar/wine/audit-setting', { auditRequired: true }), '开启存酒入库审核')
  const posNeedAudit = ok(await post(A, '/bar/staff/position-create', {
    name: '需审存酒岗',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: false,
    canStoreWineDirect: false, canAuditWine: false, canViewAllWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { tableWineStoreOther: true },
  }), '建需审存酒岗')
  const staffNeedAudit = await addStaff(A, 'b3wa_' + Date.now().toString().slice(-5), '存酒待审员', posNeedAudit)
  const wBeforeCross = ok(await get(A, '/bar/stock/overview'), '跨班存酒前山崎').items.find((x) => x.productId === prodWhiskyId).qty
  const sA = ok(await post(A, '/bar/shift/open', { openingCash: 10000 }), '开班次A')
  const pendIds = ok(await post(staffNeedAudit, '/bar/wine/store', {
    productId: prodWhiskyId, customerName: '跨班客', customerPhone: '13600136666', remain: 100, count: 1, days: 30,
  }), '班次A提交待审整支存酒')
  const pendWineId = Array.isArray(pendIds) ? pendIds[0] : pendIds
  ok(await post(A, '/bar/shift/close', { shiftId: sA, cashCounted: 10000 }), '关班次A（待审不得入CJ）')
  assert.equal(ok(await get(A, '/bar/stock/overview'), '班次A关班后未入CJ').items.find((x) => x.productId === prodWhiskyId).qty, wBeforeCross)

  const sB = ok(await post(A, '/bar/shift/open', { openingCash: 10000 }), '开班次B')
  ok(await post(A, '/bar/approval/review', { requestId: pendWineId, reqType: 4, approve: true, note: '班次B通过入柜' }), '班次B审核通过存酒')
  ok(await post(A, '/bar/shift/eod-close', { expectedShiftId: sB, cashCountedFen: 10000, requestId: rid('eod5b') }), '当日日结统一补入CJ +1')
  assert.equal(ok(await get(A, '/bar/stock/overview'), '当日日结后CJ精准+1').items.find((x) => x.productId === prodWhiskyId).qty, wBeforeCross + 1)

  ok(await post(A, '/bar/wine/audit-setting', { auditRequired: false }), '还原存酒入库审核开关')
  ok(await post(A, '/bar/shop-setting/params', { autoStockDocOnDailyClose: false, wineAutoStockIn: false }), '还原开关')
})
