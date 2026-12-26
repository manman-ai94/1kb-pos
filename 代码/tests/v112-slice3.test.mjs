// 1.1.2 切片 3（#11 商品管理库存供应商与进价 + #12 库存流水按单据类型/单据时间筛选与批量设进价 + #13 单据时间与盘点盈亏分析筛选）全链路测试
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, B
let catWhiskyId, catBeerId, catBId
let supAId, supBId
let prodWhiskyId, prodBeerId, prodBId
let staffPlain, staffClerk, staffBooksOnly, staffApprover

before(async () => {
  ctx = await createShops(['A', 'B'], 'v112S3库存进阶')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'member'])
  await setModules(ctx.root, B, ['wine', 'member'])

  catWhiskyId = ok(await post(A, '/bar/category/create', { name: '单一麦芽', sort: 1 }), 'A建威士忌分类')
  catBeerId = ok(await post(A, '/bar/category/create', { name: '精酿啤酒', sort: 2 }), 'A建啤酒分类')
  catBId = ok(await post(B, '/bar/category/create', { name: 'B店洋酒', sort: 1 }), 'B建分类')

  supAId = ok(await post(A, '/bar/stock/supplier/save', { name: '顺丰酒水供应链', phone: '13800138000' }), 'A建供应商')
  supBId = ok(await post(B, '/bar/stock/supplier/save', { name: 'B店独家酒商' }), 'B建供应商')

  prodWhiskyId = ok(await post(A, '/bar/product/create', {
    categoryId: catWhiskyId, name: '麦卡伦12年', price: 98000, status: 0, sort: 1,
    manageStock: true, supplierId: supAId, costPrice: 35000, stockWarnQty: 12, recycleCommFen: 500,
  }), 'A建麦卡伦带供应商与进价')

  prodBeerId = ok(await post(A, '/bar/product/create', {
    categoryId: catBeerId, name: '鹅岛IPA', price: 4500, status: 0, sort: 2,
    manageStock: true, costPrice: 1200, stockWarnQty: 20, recycleCommFen: 200,
  }), 'A建精酿')

  prodBId = ok(await post(B, '/bar/product/create', {
    categoryId: catBId, name: 'B店轩尼诗', price: 128000, status: 0, sort: 1,
    manageStock: true, supplierId: supBId, costPrice: 55000,
  }), 'B建轩尼诗')

  const sfx = Date.now().toString().slice(-5)
  const posPlain = ok(await post(A, '/bar/staff/position-create', {
    name: '普通服务员',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建普通岗')
  staffPlain = await addStaff(A, 's3pl_' + sfx, '服务员甲', posPlain)

  const posClerk = ok(await post(A, '/bar/staff/position-create', {
    name: '仓管文员',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { workbenchModules: ['stock', 'stock_in', 'stock_out'], approveStock: false },
  }), '建仓管文员岗')
  staffClerk = await addStaff(A, 's3ck_' + sfx, '仓管丙', posClerk)

  const posBooks = ok(await post(A, '/bar/staff/position-create', {
    name: '只读财务',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: false,
    canStoreWineDirect: false, canAuditWine: false, canViewAllWine: true,
    canSeeSales: true, canSeeBooks: true, canPromo: false, canAdmin: false,
    extPerms: { approveStock: false },
  }), '建只读财务岗')
  staffBooksOnly = await addStaff(A, 's3bk_' + sfx, '财务丁', posBooks)

  const posApprover = ok(await post(A, '/bar/staff/position-create', {
    name: '库管主管',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: true, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: true, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { approveStock: true },
  }), '建库管主管岗')
  staffApprover = await addStaff(A, 's3ap_' + sfx, '库管主管乙', posApprover)
})

after(async () => {
  if (ctx) await ctx.cleanup()
})

test('1) #11 商品管理库存供应商/进价/跨租户隔离与关闭管库存自动清空供应商', async () => {
  const detail = ok(await get(A, '/bar/product/get', { id: prodWhiskyId }), '查商品详情')
  assert.equal(detail.supplierId, supAId)
  assert.equal(detail.supplierName, '顺丰酒水供应链')
  assert.equal(detail.costPrice, 35000)
  assert.equal(detail.stockWarnQty, 12)
  assert.equal(detail.recycleCommFen, 500)

  // 库存总览：店主可见 costPriceFen、supplierName 与 canSeeCost=true
  const ovOwner = ok(await get(A, '/bar/stock/overview'), '店主查库存总览')
  assert.equal(ovOwner.canSeeCost, true)
  const wRow = ovOwner.items.find((x) => x.productId === prodWhiskyId)
  assert.ok(wRow)
  assert.equal(wRow.costPriceFen, 35000)
  assert.equal(wRow.supplierId, supAId)
  assert.equal(wRow.supplierName, '顺丰酒水供应链')

  // 无成本权仓管文员查库存总览：隐藏成本价，canSeeCost=false
  const ovClerk = ok(await get(staffClerk, '/bar/stock/overview'), '文员查库存总览')
  assert.equal(ovClerk.canSeeCost, false)
  const wRowClerk = ovClerk.items.find((x) => x.productId === prodWhiskyId)
  assert.equal(wRowClerk.costPriceFen, 0)
  assert.equal(wRowClerk.avgCostFen, 0)
  assert.equal(ovClerk.totalValueFen, 0)

  // 跨租户绑定 B 店供应商必须拒绝
  fail(await put(A, '/bar/product/update', {
    id: prodWhiskyId, categoryId: catWhiskyId, name: '麦卡伦12年', price: 98000,
    manageStock: true, supplierId: supBId,
  }), '跨租户供应商应被拒')

  // clearSupplierId=true 显式清空供应商
  ok(await put(A, '/bar/product/update', {
    id: prodWhiskyId, categoryId: catWhiskyId, name: '麦卡伦12年', price: 98000,
    manageStock: true, clearSupplierId: true,
  }), '清空供应商')
  const cleared = ok(await get(A, '/bar/product/get', { id: prodWhiskyId }), '验证已清空')
  assert.equal(cleared.supplierId, null)
  assert.equal(cleared.supplierName, null)

  // 重绑后关闭管理库存 -> 自动清空供应商
  ok(await put(A, '/bar/product/update', {
    id: prodWhiskyId, categoryId: catWhiskyId, name: '麦卡伦12年', price: 98000,
    manageStock: true, supplierId: supAId,
  }), '重绑供应商')
  ok(await put(A, '/bar/product/update', {
    id: prodWhiskyId, categoryId: catWhiskyId, name: '麦卡伦12年', price: 98000,
    manageStock: false,
  }), '关闭管理库存')
  const offDetail = ok(await get(A, '/bar/product/get', { id: prodWhiskyId }), '验证关闭管库存清空供应商')
  assert.equal(offDetail.manageStock, false)
  assert.equal(offDetail.supplierId, null)

  // 恢复开启管理库存并绑定供应商供后续测试
  ok(await put(A, '/bar/product/update', {
    id: prodWhiskyId, categoryId: catWhiskyId, name: '麦卡伦12年', price: 98000,
    manageStock: true, supplierId: supAId,
  }), '恢复管理库存')
})

test('2) #12d/#13c 批量设进价权限门禁、并发落库与跨租户防篡改', async () => {
  // 仅 canSeeBooks 只读财务：可见成本（canSeeCost=true），但不可批量改价（canEditCost=false 且写接口被拒）
  const ovBooks = ok(await get(staffBooksOnly, '/bar/stock/overview'), '财务查库存总览')
  assert.equal(ovBooks.canSeeCost, true, '只读财务应可看成本')
  assert.equal(ovBooks.canEditCost, false, '只读财务严禁修改进价')
  fail(await post(staffBooksOnly, '/bar/product/batch-cost', {
    items: [{ productId: prodWhiskyId, costPriceFen: 100 }],
  }), '仅 canSeeBooks 不可批量设进价')

  // 无成本权员工调用必须被拒
  fail(await post(staffPlain, '/bar/product/batch-cost', {
    items: [{ productId: prodWhiskyId, costPriceFen: 100 }],
  }), '普通服务员不可批量设进价')
  fail(await post(staffClerk, '/bar/product/batch-cost', {
    items: [{ productId: prodWhiskyId, costPriceFen: 100 }],
  }), '无成本权仓管文员不可批量设进价')

  // 店主批量设置 A 店商品进价，同时夹带 B 店商品 ID（必须只更新 A 店，B 店零篡改）
  const cnt = ok(await post(A, '/bar/product/batch-cost', {
    items: [
      { productId: prodWhiskyId, costPriceFen: 42000 },
      { productId: prodBeerId, costPriceFen: 1850 },
      { productId: prodBId, costPriceFen: 1 },
    ],
  }), '店主批量设进价')
  assert.equal(cnt, 2, '仅应命中本租户 2 款商品')

  const pW = ok(await get(A, '/bar/product/get', { id: prodWhiskyId }), '查麦卡伦新进价')
  const pBeer = ok(await get(A, '/bar/product/get', { id: prodBeerId }), '查精酿新进价')
  const pB = ok(await get(B, '/bar/product/get', { id: prodBId }), '查B店商品进价未变')
  assert.equal(pW.costPrice, 42000)
  assert.equal(pBeer.costPrice, 1850)
  assert.equal(pB.costPrice, 55000, '跨租户商品进价绝不可被篡改')

  // 有库存审核权（approveStock）的库管主管也可批量设进价
  const cnt2 = ok(await post(staffApprover, '/bar/product/batch-cost', {
    items: [{ productId: prodWhiskyId, costPriceFen: 40000 }],
  }), '库管主管批量设进价')
  assert.equal(cnt2, 1)
  const pW2 = ok(await get(A, '/bar/product/get', { id: prodWhiskyId }), '查库管主管修改后的进价')
  assert.equal(pW2.costPrice, 40000)
})

test('3) #13b 单据时间与操作时间落库 + #12c 流水按单据类型和回溯单据时间精准筛选', async () => {
  // 采购入库 CG（回溯单据时间 2026-12-10 14:30）
  const cg = ok(await post(A, '/bar/stock/doc/create', {
    docType: 'CG',
    supplierId: supAId,
    docTime: '2026-12-10 14:30:00',
    remark: '历史补录采购单',
    requestId: rid(),
    approveImmediately: true,
    items: [
      { productId: prodWhiskyId, qty: 10, unitPriceFen: 40000 },
      { productId: prodBeerId, qty: 10, unitPriceFen: 1850 },
    ],
  }), '建回溯采购单CG')
  assert.equal(cg.status, 1)

  // 退货出库 TH（回溯单据时间 2026-12-20 18:45）
  const th = ok(await post(A, '/bar/stock/doc/create', {
    docType: 'TH',
    supplierId: supAId,
    docTime: '2026-12-20 18:45',
    remark: '部分退货',
    requestId: rid(),
    approveImmediately: true,
    items: [{ productId: prodWhiskyId, qty: 3, unitPriceFen: 40000 }],
  }), '建回溯退货单TH')
  assert.equal(th.status, 1)

  // 单据分页需同时返回 docTime（单据时间）与 createTime（操作时间）
  const inPage = ok(await get(A, '/bar/stock/doc/page', { direction: 1 }), '查入库单分页')
  const cgDoc = inPage.list.find((d) => d.id === cg.id)
  assert.ok(cgDoc && cgDoc.docTime && cgDoc.createTime, '入库单需同时带 docTime 与 createTime')
  const cgDt = new Date(cgDoc.docTime)
  const cgYmd = `${cgDt.getFullYear()}-${String(cgDt.getMonth() + 1).padStart(2, '0')}-${String(cgDt.getDate()).padStart(2, '0')}`
  assert.equal(cgYmd, '2026-12-10', `CG docTime 应为 2026-12-10，实得 ${cgDoc.docTime} (${cgYmd})`)

  // 流水全部：按单据时间 doc_time DESC 倒序（12-20 TH 在前，12-10 CG 在后）
  const lgAll = ok(await get(A, '/bar/stock/ledger', { productId: prodWhiskyId }), '查全部流水')
  assert.equal(lgAll.total, 2)
  assert.ok(lgAll.list.every((x) => x.docTime && x.operatedAt), '每条流水都应有 docTime 与 operatedAt')
  assert.equal(lgAll.list[0].docType, 'TH', '流水应按 doc_time DESC 倒序排列（12-20 TH 排在 12-10 CG 前）')
  assert.equal(lgAll.list[1].docType, 'CG')

  // 软删临时供应商必须同步清空已绑定商品的 supplier_id，不能导致商品后续无法保存
  const tmpSupId = ok(await post(A, '/bar/stock/supplier/save', { name: '待删临时商' }), '建临时供应商')
  ok(await put(A, '/bar/product/update', {
    id: prodBeerId, categoryId: catBeerId, name: '鹅岛IPA', price: 4500,
    manageStock: true, supplierId: tmpSupId,
  }), '鹅岛绑定临时供应商')
  ok(await post(A, '/bar/stock/supplier/delete', { id: tmpSupId }), '删除临时供应商')
  const beerAfterDel = ok(await get(A, '/bar/product/get', { id: prodBeerId }), '查删除供应商后的商品')
  assert.equal(beerAfterDel.supplierId, null, '删除供应商后商品 supplierId 须自动清空')
  ok(await put(A, '/bar/product/update', {
    id: prodBeerId, categoryId: catBeerId, name: '鹅岛IPA', price: 4600,
    manageStock: true,
  }), '删除供应商后更新商品应顺利保存')

  // 按单据类型筛选
  const lgCg = ok(await get(A, '/bar/stock/ledger', { productId: prodWhiskyId, docType: 'CG' }), '按CG筛选')
  assert.equal(lgCg.total, 1)
  assert.equal(lgCg.list[0].docType, 'CG')

  const lgTh = ok(await get(A, '/bar/stock/ledger', { productId: prodWhiskyId, docType: 'TH' }), '按TH筛选')
  assert.equal(lgTh.total, 1)
  assert.equal(lgTh.list[0].docType, 'TH')

  // 按回溯单据时间筛选（精确命中 12-10 的 CG，不包含 12-20 的 TH）
  const lgDate1 = ok(await get(A, '/bar/stock/ledger', {
    productId: prodWhiskyId, fromDate: '2026-12-10', toDate: '2026-12-10',
  }), '按单据时间12-10筛选')
  assert.equal(lgDate1.total, 1)
  assert.equal(lgDate1.list[0].docType, 'CG')

  const lgDate2 = ok(await get(A, '/bar/stock/ledger', {
    productId: prodWhiskyId, fromDate: '2026-12-20', toDate: '2026-12-20',
  }), '按单据时间12-20筛选')
  assert.equal(lgDate2.total, 1)
  assert.equal(lgDate2.list[0].docType, 'TH')

  // 起止日期倒挂返回空
  const lgEmpty = ok(await get(A, '/bar/stock/ledger', {
    productId: prodWhiskyId, fromDate: '2026-12-25', toDate: '2026-12-20',
  }), '起止倒挂返回空')
  assert.equal(lgEmpty.total, 0)
})

test('4) #13d 盘点盈亏分析支持盘亏/盘盈与左侧分类组合筛选', async () => {
  // 当前账面：麦卡伦(catWhiskyId) = 7，鹅岛(catBeerId) = 10
  // 实盘：麦卡伦 = 5（盘亏 -2），鹅岛 = 13（盘盈 +3）
  const pd = ok(await post(A, '/bar/stock/doc/create', {
    docType: 'PD',
    docTime: '2026-12-25 23:00',
    remark: '切片3盈亏筛选验证盘点',
    requestId: rid(),
    approveImmediately: true,
    items: [
      { productId: prodWhiskyId, qty: 5 },
      { productId: prodBeerId, qty: 13 },
    ],
  }), '创建并审核PD盘点单')
  assert.equal(pd.status, 1)

  const vAll = ok(await get(A, '/bar/stock/check/variance', { docId: pd.id }), '查全部盈亏')
  assert.equal(vAll.rows.length, 2)
  assert.equal(vAll.totalLossQty, 2)
  assert.equal(vAll.totalGainQty, 3)
  assert.ok(vAll.rows.every((r) => r.categoryId && r.categoryName), '盈亏行应携带 categoryId/categoryName')

  const vLoss = ok(await get(A, '/bar/stock/check/variance', { docId: pd.id, varianceType: 'loss' }), '只看盘亏')
  assert.equal(vLoss.rows.length, 1)
  assert.equal(vLoss.rows[0].productId, prodWhiskyId)
  assert.equal(vLoss.rows[0].diffQty, -2)
  assert.equal(vLoss.totalLossQty, 2)
  assert.equal(vLoss.totalGainQty, 0)

  const vGain = ok(await get(A, '/bar/stock/check/variance', { docId: pd.id, varianceType: 'gain' }), '只看盘盈')
  assert.equal(vGain.rows.length, 1)
  assert.equal(vGain.rows[0].productId, prodBeerId)
  assert.equal(vGain.rows[0].diffQty, 3)
  assert.equal(vGain.totalGainQty, 3)
  assert.equal(vGain.totalLossQty, 0)

  const vCatBeer = ok(await get(A, '/bar/stock/check/variance', { docId: pd.id, categoryId: catBeerId }), '按精酿分类筛选')
  assert.equal(vCatBeer.rows.length, 1)
  assert.equal(vCatBeer.rows[0].productId, prodBeerId)

  const vCatBeerLoss = ok(await get(A, '/bar/stock/check/variance', {
    docId: pd.id, categoryId: catBeerId, varianceType: 'loss',
  }), '精酿分类+盘亏应为空')
  assert.equal(vCatBeerLoss.rows.length, 0)
  assert.equal(vCatBeerLoss.totalLossQty, 0)
  assert.equal(vCatBeerLoss.totalGainQty, 0)
})
