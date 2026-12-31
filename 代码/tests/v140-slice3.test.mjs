// v1.4.0 Slice 3 · 收银、验券、后结、复台、营销业绩与签单闭环（#3、#4、#5、#6、#20、#21；K1/K2/K3 + Helium P0/P1/P2 硬锁）
// 10 组双店资金与状态机 E2E：复用 SQL 138，不新增表/列
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, enableCreditSign, addGroupon, setModules, sql, rid } from './lib.mjs'

const WX = 1, ALI = 2, CASH = 3
const CREDIT_STAFF_REQUIRED = 1100033001
const CREDIT_REVOKED_OR_INVALID = 1100033005
const ORDER_ALREADY_CLAIMED = 1100032005

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what, code) => {
  if (code != null) assert.equal(r.code, code, `${what}期望错误码 ${code}，实得 ${r.code} ${r.msg}`)
  else assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`)
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, B
let ownerAId, ownerBId
let mkt1, mkt2, waiter1, cashierNoCredit, creditStaff1, disabledStaff, bStaff
let catA, prodNormal, prodStock, prodSmall, grouponSetId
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

async function issueVoucherCodes(tplId, qty = 1) {
  ok(await post(A, '/bar/member/coupon-issue', {
    cardIds: [memberCardId], items: [{ templateId: tplId, quantity: qty }], requestId: rid('iss'),
  }), '派发代金券')
  const list = ok(await get(A, '/bar/member/coupons', { phone: memberPhone }), '查会员券')
  return list.filter((c) => c.templateId === tplId && c.status === 0).slice(0, qty)
}

async function getStockQty(productId) {
  const rows = sql(`select qty from bar_stock_balance where tenant_id = ${Number(A.tenantId)} and product_id = ${Number(productId)} and deleted = 0`)
  return rows.length ? Number(rows[0]) : 0
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'v140Slice3收银闭环')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'perf', 'promo', 'wine'], true)
  await setModules(ctx.root, B, ['member', 'perf'], true)

  // 扩大 A 店账号名额
  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: '自动测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 30,
  }), '调A店账号上限')

  ownerAId = ok(await get(A, '/bar/staff/list'), 'A员工列表').find((u) => u.owner).userId
  ownerBId = ok(await get(B, '/bar/staff/list'), 'B员工列表').find((u) => u.owner).userId

  // 建区域与 34 张测试桌台（A）+ 2 张（B）
  const areaA = ok(await post(A, '/bar/area/create', { name: '大厅' }), 'A建区域')
  const idsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'S', start: 1, count: 34, seats: 4 }), 'A建桌台')
  const tableRowsA = ok(await get(A, '/bar/table/list'), 'A查桌台列表')
  for (const id of idsA) {
    const row = tableRowsA.find((x) => x.id === id)
    tablesA.push({ id, no: row.tableNo, qrToken: row.qrToken })
  }

  const areaB = ok(await post(B, '/bar/area/create', { name: 'B大厅' }), 'B建区域')
  const idsB = ok(await post(B, '/bar/table/batch-create', { areaId: areaB, prefix: 'B', start: 1, count: 2, seats: 4 }), 'B建桌台')
  tableB1 = { id: idsB[0], no: 'B1' }

  // 建分类与商品（含库存商品 + 团购套餐）
  catA = ok(await post(A, '/bar/category/create', { name: '精选酒水' }), 'A建分类')
  prodNormal = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '威士忌纯饮', price: 10000 }), '建100元商品')
  prodSmall = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '苏打水', price: 5000 }), '建50元商品')
  prodStock = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '麦卡伦12年', price: 5000, manageStock: true }), '建库存商品50元')

  // 初始化库存 10 支（直接采购入库）
  ok(await post(A, '/bar/stock/doc/create', {
    docType: 'CG', remark: 'Slice3初始化', requestId: rid('stkin'), approveImmediately: true,
    items: [{ productId: prodStock, qty: 10, unitPriceFen: 2000 }],
  }), '采购入库10支')
  assert.equal(await getStockQty(prodStock), 10, '初始库存应为10')

  const g = await addGroupon(A, { type: 1, platform: 1, name: '美团双人微醺套餐', price: 8800, contents: [{ qty: 1, productIds: [prodSmall] }] })
  grouponSetId = typeof g === 'object' ? g.id : g

  // 建员工角色
  mkt1 = await addStaff(A, '营销小美', { canSeeSales: true })
  mkt2 = await addStaff(A, '营销阿强', { canSeeSales: true })
  waiter1 = await addStaff(A, '服务员小周', { canCash: false, canRefund: false })
  cashierNoCredit = await addStaff(A, '收银员小陈', { canCash: true, canRefund: true, canShift: true, canSeeSales: true })
  creditStaff1 = await addStaff(A, '挂账经理老赵', { canCash: true, canRefund: true, canShift: true })
  await enableCreditSign(A, creditStaff1, 20000) // ¥200 额度
  disabledStaff = await addStaff(A, '离职挂账员', { canCash: true })
  await enableCreditSign(A, disabledStaff, 50000)
  ok(await post(A, '/bar/staff/status', { userId: disabledStaff.id, status: 1 }), '停用离职挂账员')
  bStaff = await addStaff(B, 'B店挂账员', { canCash: true, canRefund: true })
  await enableCreditSign(B, bStaff, 50000)

  // 开提成规则（全店 10% + 充值 5%）
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 1000, products: [] }), '保存提成规则')

  // 建会员卡供发券
  memberPhone = '139' + String(Date.now()).slice(-8)
  const topupCard = ok(await post(A, '/bar/member/topup', {
    phone: memberPhone, name: '测试熟客', principal: 10000, gift: 0, payMethod: WX, requestId: rid('mc'),
  }), '建会员卡')
  assert.ok(topupCard)
  memberCardId = ok(await get(A, '/bar/member/find', { phone: memberPhone }), '查会员卡').id
})

after(async () => {
  await ctx?.cleanup()
})

test('1) #3 & P0-1：验券后结清默认不清台 + settled_mark 不污染 item.paid_mark / 按品语义', async () => {
  const t = nextTable()
  const oid = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2, staffId: mkt1.userId }), '开台')
  ok(await post(A, '/bar/order/place', {
    orderId: oid,
    items: [
      { productId: prodNormal, quantity: 1 },
      { grouponId: grouponSetId, quantity: 1 },
    ],
    requestId: rid(),
  }), '点单品+团购')

  // 先核销团购券
  const det0 = ok(await get(A, '/bar/order/get', { id: oid }), '验券前详情')
  const grpItem0 = det0.batches[0].items.find((x) => x.grouponId)
  const normItem0 = det0.batches[0].items.find((x) => !x.grouponId)
  ok(await post(A, '/bar/order/groupon-scan-verify', {
    orderId: oid, grouponId: grouponSetId, code: 'MT' + rid().slice(-10),
    targetItemId: grpItem0.id, requestId: rid(),
  }), '核销团购券')

  const det1 = ok(await get(A, '/bar/order/get', { id: oid }), '验券后详情')
  const grpItem1 = det1.batches[0].items.find((x) => x.id === grpItem0.id)
  const normItem1 = det1.batches[0].items.find((x) => x.id === normItem0.id)
  assert.equal(grpItem1.couponCount, 1, '团购行核销后 couponCount=1')
  assert.equal(normItem1.paidMark, false, '单品行未付 paidMark=false')
  assert.equal(det1.batches[0].settledMark, false, '整单未结清 settledMark=false')

  // 现金结清剩余 ¥100，默认 clearTable=false 不清台
  ok(await post(A, '/bar/pay/pay', {
    orderId: oid, method: CASH, amount: 10000, clearTable: false, requestId: rid(),
  }), '现金结清不清台')

  const det2 = ok(await get(A, '/bar/order/get', { id: oid }), '结清后详情')
  assert.equal(det2.status, 1, '订单已结清')
  assert.equal(det2.onTable, true, '默认不清台，仍在桌上')
  assert.equal(det2.batches[0].settledMark, true, '批次 settledMark 置 true')
  assert.equal(det2.batches[0].unpaidAmount, 0, '批次未付金额归 0')
  const normItem2 = det2.batches[0].items.find((x) => x.id === normItem0.id)
  assert.equal(normItem2.paidMark, false, 'P0-1 硬锁：严禁复用 item.paid_mark 标整单已结！')

  // 手动清台离桌
  ok(await post(A, '/bar/order/clear', { orderId: oid }), '手动清台')
  const openAfter = ok(await get(A, '/bar/order/open-list'), '清台后在桌列表')
  assert.ok(!openAfter.some((o) => o.id === oid), '清台后离开在桌列表')
})

test('2) #4a & P0-1：后结批次 settled_mark 复台保持已结、新加批次后结；撤款/撤券产生欠款复位 settled_mark=0', async () => {
  const t = nextTable()
  const oid = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2, staffId: mkt1.userId }), '开台')
  ok(await post(A, '/bar/order/place', { orderId: oid, items: [{ productId: prodNormal, quantity: 1 }], requestId: rid() }), '第1轮点100')
  const payRes = ok(await post(A, '/bar/pay/pay', { orderId: oid, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '结清并清台')
  const payId = typeof payRes === 'number' ? payRes : ok(await get(A, '/bar/pay/info', { orderId: oid }), '查收款').payments[0].id

  // 复台回原桌（走真实物理桌复台接口 /bar/order/reopen-table）
  const ro1 = ok(await post(A, '/bar/order/reopen-table', { orderId: oid, tableId: t.id }), '复台回原桌')
  assert.equal(ro1.spawnedTemp, false, '原桌空闲时应复台回原桌')
  assert.equal(ro1.tableId, t.id)
  // 新加第2轮后结 ¥50
  ok(await post(A, '/bar/order/place', { orderId: oid, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '第2轮加点50')

  const detReopen = ok(await get(A, '/bar/order/get', { id: oid }), '复台加单详情')
  assert.equal(detReopen.batches.length, 2)
  assert.equal(detReopen.batches[0].settledMark, true, '复台原批次保持 settledMark=true')
  assert.equal(detReopen.batches[0].items[0].paidMark, false, '原批次商品 paidMark 仍为 false')
  assert.equal(detReopen.batches[1].settledMark, false, '新加批次 settledMark=false（显示后结）')

  // 撤销第1笔现金收款 -> remaining>0，原批次 settledMark 必须复位 false
  ok(await post(A, '/bar/pay/refund', { paymentId: payId, amount: 10000, reason: '撤款测试', requestId: rid() }), '撤销现金收款')
  const detAfterRefund = ok(await get(A, '/bar/order/get', { id: oid }), '撤款后详情')
  assert.equal(detAfterRefund.batches[0].settledMark, false, '撤款产生欠款后 settledMark 必须复位 false')

  // 1.5.0 #8（K1 + P0-4）：关自动清台且占物理桌时，150 元代金券抵清归零保持 STATUS_OPEN 留桌（keptOpenSettled=true），有效批次标 settledMark=true；撤券产生欠款后复位 false
  const tpl150 = await createVoucherTpl(15000, 5, '150元全抵券')
  const [vc] = await issueVoucherCodes(tpl150, 1)
  const vRes = ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: oid, codes: [vc.code], confirmOverflow: false,
  }), '150元券抵清保持留桌')
  assert.equal(vRes.autoSettled, false, 'autoClearAfterPay=false 留桌不自动关单')
  assert.equal(vRes.keptOpenSettled, true, '必须返回 keptOpenSettled=true')
  const detAfterV = ok(await get(A, '/bar/order/get', { id: oid }), '券抵清后详情')
  assert.equal(detAfterV.status, 0, '保持 STATUS_OPEN 在桌')
  assert.equal(detAfterV.batches[0].settledMark, true)
  assert.equal(detAfterV.batches[1].settledMark, true)

  // 直接在桌撤销该代金券（无需先清台再复台）-> 恢复欠款后 settledMark 复位 false
  ok(await post(A, '/bar/member/coupon-unredeem-voucher', { orderId: oid, couponId: vc.id }), '撤回代金券')
  const detAfterUnv = ok(await get(A, '/bar/order/get', { id: oid }), '撤券后详情')
  assert.equal(detAfterUnv.batches[0].settledMark, false, '撤券产生欠款后 settledMark 复位 false')
  assert.equal(detAfterUnv.batches[1].settledMark, false)

  // 结清收尾
  ok(await post(A, '/bar/pay/pay', { orderId: oid, method: CASH, amount: 15000, clearTable: true, requestId: rid() }), '结清收尾')
})

test('3) #4b & P1-1：代金券抵清归零自动结账（默认不清台、autoSettled=true、部分抵扣不结、autoClear=true 自动清台、团购原语义不变）', async () => {
  const rev0 = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '实收基线').rev
  const t = nextTable()
  const oid = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2, staffId: mkt1.userId }), '开台')
  ok(await post(A, '/bar/order/place', { orderId: oid, items: [{ productId: prodNormal, quantity: 1 }], requestId: rid() }), '点100')

  const tpl40 = await createVoucherTpl(4000, 5, '40元券')
  const tpl80 = await createVoucherTpl(8000, 5, '80元券')
  const [v40] = await issueVoucherCodes(tpl40, 1)
  const [v80] = await issueVoucherCodes(tpl80, 1)

  // 部分抵扣 40 元 -> 剩余 60 元，绝不自动结账
  const r1 = ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: oid, codes: [v40.code], confirmOverflow: false,
  }), '核销40元部分抵扣')
  assert.equal(r1.autoSettled, false, '部分抵扣不应自动结账')
  assert.equal(ok(await get(A, '/bar/order/get', { id: oid }), '查部分抵扣态').status, 0)

  // 1.5.0 #8（K1 + P0-4）：再核销 80 元（溢出 20 元需 confirmOverflow=true）-> 关自动清台且占物理桌时保 STATUS_OPEN 留桌（keptOpenSettled=true），clearOrder 统一结清离桌
  const r2 = ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: oid, codes: [v80.code], confirmOverflow: true,
  }), '核销80元抵清归零')
  assert.equal(r2.autoSettled, false, 'autoClearAfterPay=false 留桌必须返回 autoSettled=false')
  assert.equal(r2.keptOpenSettled, true, '必须返回 keptOpenSettled=true')
  const det = ok(await get(A, '/bar/order/get', { id: oid }), '查留桌抵清态')
  assert.equal(det.status, 0, '保持 STATUS_OPEN 留在桌上')
  assert.equal(det.onTable, true, 'autoClearAfterPay=false 时不清台')
  assert.equal(det.batches[0].settledMark, true, '批次 settledMark=true')
  assert.equal(det.batches[0].items[0].paidMark, false, 'item.paidMark 保持 false')
  assert.equal(ok(await get(A, '/bar/work/pulse', { range: 'today' }), '查实收').rev, rev0, '纯代金券抵清不计入实收')
  ok(await post(A, '/bar/order/clear', { orderId: oid }), '清台（兼容 STATUS_OPEN 验券留桌单）')
  assert.equal(ok(await get(A, '/bar/order/get', { id: oid }), '清台后已结清').status, 1)

  // 开启 autoClearAfterPay=true，代金券抵清归零自动清台
  ok(await post(A, '/bar/shop-setting/params', { autoClearAfterPay: true }), '开启自动清台')
  try {
    const t2 = nextTable()
    const oid2 = ok(await post(A, '/bar/order/open', { tableId: t2.id, guests: 2 }), '开台2')
    ok(await post(A, '/bar/order/place', { orderId: oid2, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '点50')
    const tpl50 = await createVoucherTpl(5000, 5, '50元正好券')
    const [v50] = await issueVoucherCodes(tpl50, 1)
    const r3 = ok(await post(A, '/bar/member/coupon-redeem-voucher', { orderId: oid2, code: v50.code }), '单张恰好抵清')
    assert.equal(r3.autoSettled, true)
    const det2 = ok(await get(A, '/bar/order/get', { id: oid2 }), '查自动清台态')
    assert.equal(det2.status, 1)
    assert.equal(det2.onTable, false, 'autoClearAfterPay=true 应自动清台')
  } finally {
    ok(await post(A, '/bar/shop-setting/params', { autoClearAfterPay: false }), '恢复默认不清台')
  }

  // 验证团购核销保持 payGrouponKeepOpen 原语义（未自动关单）
  const t3 = nextTable()
  const oid3 = ok(await post(A, '/bar/order/open', { tableId: t3.id, guests: 2 }), '开台3')
  ok(await post(A, '/bar/order/place', { orderId: oid3, items: [{ grouponId: grouponSetId, quantity: 1 }], requestId: rid() }), '仅点团购')
  const det3a = ok(await get(A, '/bar/order/get', { id: oid3 }), '查团购单')
  ok(await post(A, '/bar/order/groupon-scan-verify', {
    orderId: oid3, grouponId: grouponSetId, code: 'MT' + rid().slice(-10),
    targetItemId: det3a.batches[0].items[0].id, requestId: rid(),
  }), '核销团购')
  assert.equal(ok(await get(A, '/bar/order/get', { id: oid3 }), '核销团购后保持在桌未关单').status, 0, '团购验券保持 payGrouponKeepOpen 语义不变')
  ok(await post(A, '/bar/pay/settle', { orderId: oid3, clearTable: true }), '结清收尾')
})

test('4) #4c：postpayAllowCancel 默认 false 在撤台 / 单桌清台 / 批量清台一致拦截 + 纯空台仍可撤 + 开关切换生效', async () => {
  const full = ok(await get(A, '/bar/shop-setting/full'), '查门店参数')
  assert.equal(full.params.postpayAllowCancel, false, '新店 postpayAllowCancel 默认必须为 false')

  // 纯空开台（无任何后结批次）允许直接撤台
  const tEmpty = nextTable()
  const emptyOid = ok(await post(A, '/bar/order/open', { tableId: tEmpty.id, guests: 2 }), '纯空开台')
  ok(await post(A, '/bar/order/cancel', { id: emptyOid }), '纯空开台允许撤台')

  // 1.5.0 #10（K2）：点了后结批次后全退光 -> 手动直接 /bar/order/cancel 仍受 postpayAllowCancel=false 拦截；
  // 但待清台总览 / 批量清台放行已退空 0 欠款桌（不锁死待清台与日结）
  const tPost = nextTable()
  const postOid = ok(await post(A, '/bar/order/open', { tableId: tPost.id, guests: 2 }), '开后结台')
  ok(await post(A, '/bar/order/place', { orderId: postOid, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '点后结50')
  const itemId = ok(await get(A, '/bar/order/get', { id: postOid }), '查项').batches[0].items[0].id
  ok(await post(A, '/bar/order/void-item', { itemId, quantity: 1, reason: '不要了', requestId: rid() }), '退光商品')

  fail(await post(A, '/bar/order/cancel', { id: postOid }), 'postpayAllowCancel=false 拦截有后结记录直接撤台')
  const board0 = ok(await get(A, '/bar/order/clear-board'), '查批量清台看板')
  assert.ok(board0.clearable.some((x) => x.tableId === tPost.id), 'v1.5.0 #10：已退空 0 欠款桌归入 clearable 不误报未结算')
  assert.ok(!board0.blocked.some((x) => x.tableId === tPost.id), 'v1.5.0 #10：已退空 0 欠款桌绝不滞留 blocked')

  // 拼台场景：子单1已结留桌后再拼子单2下后结单 -> postpayAllowCancel=false 时拦截单桌清台子单1
  const tSplit = nextTable()
  const sub1 = ok(await post(A, '/bar/order/open', { tableId: tSplit.id, guests: 2 }), '拼台子单1')
  ok(await post(A, '/bar/order/place', { orderId: sub1, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '子单1点50')
  ok(await post(A, '/bar/pay/pay', { orderId: sub1, method: CASH, amount: 5000, clearTable: false, requestId: rid() }), '子单1结清留桌')
  const sub2 = ok(await post(A, '/bar/order/sub-open', { id: sub1, guests: 2 }), '已结留桌再拼子单2')
  ok(await post(A, '/bar/order/place', { orderId: sub2, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '子单2点后结50')
  fail(await post(A, '/bar/order/clear', { orderId: sub1 }), '同桌存在未结后结拼台子单时拦清台')
  ok(await post(A, '/bar/pay/pay', { orderId: sub2, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '子单2结清')
  ok(await post(A, '/bar/order/clear', { orderId: sub1 }), '无未结后结后允许清台')

  // 打开开关后允许直接撤台
  ok(await post(A, '/bar/shop-setting/params', { postpayAllowCancel: true }), '开启 postpayAllowCancel')
  try {
    const board1 = ok(await get(A, '/bar/order/clear-board'), '开开关后查清台看板')
    assert.ok(board1.clearable.some((x) => x.tableId === tPost.id), '开启后清台看板允许清台')
    ok(await post(A, '/bar/order/cancel', { id: postOid }), '开启后允许直接撤台')
  } finally {
    ok(await post(A, '/bar/shop-setting/params', { postpayAllowCancel: false }), '恢复默认 false')
  }
})

test('5) #5：复台改营销同步刷新营销业绩（含改回自来客），0 污染服务员点单业绩', async () => {
  const rank = async () => ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '营销业绩')
  const waiterPerf = async () => ok(await get(A, '/bar/perf/waiter-summary', { range: 'today' }), '点单业绩')
  const amtOf = (r, name) => (r.staff.find((s) => s.name === name) || { amount: 0 }).amount
  const waiterAmtOf = (w, uid) => ((w.list || []).find((x) => x.staffId === uid) || { amount: 0 }).amount

  const [m1_0, m2_0, self_0] = [amtOf(await rank(), '营销小美'), amtOf(await rank(), '营销阿强'), amtOf(await rank(), '自来客')]
  const w0 = waiterAmtOf(await waiterPerf(), waiter1.userId)

  const t = nextTable()
  const oid = ok(await post(waiter1, '/bar/order/open', { tableId: t.id, guests: 2, staffId: mkt1.userId }), '服务员帮小美开台')
  ok(await post(waiter1, '/bar/order/place', { orderId: oid, items: [{ productId: prodNormal, quantity: 1 }], requestId: rid() }), '服务员点单100')
  ok(await post(A, '/bar/pay/pay', { orderId: oid, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '结清并清台')

  assert.equal(amtOf(await rank(), '营销小美'), m1_0 + 10000, '初结归小美')
  assert.equal(amtOf(await rank(), '营销阿强'), m2_0)
  assert.equal(waiterAmtOf(await waiterPerf(), waiter1.userId), w0 + 10000, '点单业绩归服务员小周')

  // 复台 -> 改营销为阿强 -> 0元重结
  ok(await post(A, '/bar/order/reopen-table', { orderId: oid, tableId: t.id }), '复台改营销')
  ok(await post(A, '/bar/order/update-open-info', { orderId: oid, updateStaff: true, staffId: mkt2.userId }), '改营销为阿强')
  ok(await post(A, '/bar/pay/settle', { orderId: oid, clearTable: true }), '重结清台')

  const rAfter1 = await rank()
  assert.equal(amtOf(rAfter1, '营销小美'), m1_0, '小美业绩应扣回')
  assert.equal(amtOf(rAfter1, '营销阿强'), m2_0 + 10000, '阿强业绩应同步增加')
  assert.equal(waiterAmtOf(await waiterPerf(), waiter1.userId), w0 + 10000, '服务员点单业绩 0 污染')
  const det1 = ok(await get(A, '/bar/order/get', { id: oid }), '查batch下单人')
  assert.equal(det1.batches[0].orderedByName, '服务员小周', 'batch.orderedBy 不得被营销改写')

  // 再次复台 -> 改回自来客（updateStaff=true, staffId=null）-> 重结
  ok(await post(A, '/bar/order/reopen-table', { orderId: oid, tableId: t.id }), '二次复台')
  ok(await post(A, '/bar/order/update-open-info', { orderId: oid, updateStaff: true, staffId: null }), '改回自来客')
  ok(await post(A, '/bar/pay/settle', { orderId: oid, clearTable: true }), '重结清台')

  const rAfter2 = await rank()
  assert.equal(amtOf(rAfter2, '营销阿强'), m2_0, '阿强业绩扣回')
  assert.equal(amtOf(rAfter2, '自来客'), self_0 + 10000, '业绩迁入自来客')
  assert.equal(waiterAmtOf(await waiterPerf(), waiter1.userId), w0 + 10000, '服务员点单业绩依然 0 污染')
})

test('6) #6a & P1-2：今日总订台（营销带台开台 + 预订到店去重 + 未到店预订 + 拼台同 sitId 去重 + 复台不重算 + 翻台正常计 + 退订不计）', async () => {
  const bookedOf = async (name) => {
    const r = ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '业绩排行')
    return (r.staff.find((s) => s.name === name) || { bookedTables: 0 }).bookedTables
  }
  const base = await bookedOf('营销阿强')

  // 1) 营销阿强直接带台开台 + 同桌拼台（同 sitId 去重 = +1）
  const t1 = nextTable()
  const o1 = ok(await post(A, '/bar/order/open', { tableId: t1.id, guests: 2, staffId: mkt2.userId }), '带台开台T1')
  const o1Sub = ok(await post(A, '/bar/order/sub-open', { id: o1, guests: 2 }), '拼台子单同sitId')
  assert.equal(await bookedOf('营销阿强'), base + 1, '带台开台+拼台去重计 1 桌')

  // 2) 结清清台再复台 -> 不重算（仍 +1）
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), 'T1点单')
  ok(await post(A, '/bar/order/cancel', { id: o1Sub }), '撤空拼台子单')
  ok(await post(A, '/bar/pay/pay', { orderId: o1, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), 'T1结清清台')
  ok(await post(A, '/bar/order/reopen-table', { orderId: o1, tableId: t1.id }), 'T1复台')
  assert.equal(await bookedOf('营销阿强'), base + 1, '复台绝不重复计订台')
  ok(await post(A, '/bar/pay/settle', { orderId: o1, clearTable: true }), 'T1重结清台')

  // 3) T1 翻台（新 sitId 开台）-> 正常 +1（共 +2）
  const o1Turn = ok(await post(A, '/bar/order/open', { tableId: t1.id, guests: 3, staffId: mkt2.userId }), 'T1翻台')
  assert.equal(await bookedOf('营销阿强'), base + 2, '翻台新客正常计 +1')
  ok(await post(A, '/bar/order/cancel', { id: o1Turn }), '撤回测试翻台')
  assert.equal(await bookedOf('营销阿强'), base + 1, '已取消空台不计订台')

  // 翻台实消费留存（+2）
  const o1Turn2 = ok(await post(A, '/bar/order/open', { tableId: t1.id, guests: 3, staffId: mkt2.userId }), 'T1实翻台')
  ok(await post(A, '/bar/order/place', { orderId: o1Turn2, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), 'T1翻台点单')
  ok(await post(A, '/bar/pay/pay', { orderId: o1Turn2, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), 'T1翻台结清')
  assert.equal(await bookedOf('营销阿强'), base + 2, '实翻台正常计 +2')

  // 4) 预订到店（reservation + arrival order -> 去重仅 +1，共 +3）
  const t2 = nextTable()
  const r1 = ok(await post(A, '/bar/reserve/create', {
    tableId: t2.id, name: '陈先生', phone: '13800001111', guests: 4,
    staffId: mkt2.userId, arriveTime: '21:30', deposit: 0, requestId: rid(),
  }), '建预订1')
  assert.equal(await bookedOf('营销阿强'), base + 3, '未到店锁定预订即计 +1')
  const arrOid = ok(await post(A, '/bar/reserve/arrive', { id: r1 }), '预订1到店开台')
  assert.equal(await bookedOf('营销阿强'), base + 3, '预订到店后按 orderId 去重，严禁重复计数')
  ok(await post(A, '/bar/order/cancel', { id: arrOid }), '取消测试到店空单')

  // 5) 未到店锁定预订（+1）+ 已取消预订（不计）
  const t3 = nextTable()
  const r2 = ok(await post(A, '/bar/reserve/create', {
    tableId: t3.id, name: '王女士', phone: '13800002222', guests: 2,
    staffId: mkt2.userId, arriveTime: '22:00', deposit: 0, requestId: rid(),
  }), '建未到店预订2')
  const t4 = nextTable()
  const r3 = ok(await post(A, '/bar/reserve/create', {
    tableId: t4.id, name: '退订客', phone: '13800003333', guests: 2,
    staffId: mkt2.userId, arriveTime: '22:30', deposit: 0, requestId: rid(),
  }), '建待退订预订3')
  ok(await post(A, '/bar/reserve/cancel', { id: r3, forfeit: false }), '取消预订3')
  assert.ok(r2)
  assert.equal(await bookedOf('营销阿强'), base + 3, 'arrOid已取消+r2锁定+r3退订：精准口径一致')
  ok(await post(A, '/bar/reserve/cancel', { id: r2, forfeit: false }), '清理预订2')
})

test('7) #6b：自来客独立行（无营销不归下单人、无提成、计入总额、老板看板Top3排除0L）+ claim 仅限客人自开台', async () => {
  const t = nextTable()
  // 无营销开台（selfOpened=false），服务员点单
  const oid = ok(await post(waiter1, '/bar/order/open', { tableId: t.id, guests: 2 }), '服务员开无营销散客桌')
  // claim() 仅限客人扫码自开台 -> 必须拦截普通自来客桌！
  fail(await post(mkt1, '/bar/order/claim', { id: oid }), '普通自来客桌禁止认领', ORDER_ALREADY_CLAIMED)

  ok(await post(waiter1, '/bar/order/place', { orderId: oid, items: [{ productId: prodNormal, quantity: 1 }], requestId: rid() }), '服务员为散客点单100')
  ok(await post(A, '/bar/pay/pay', { orderId: oid, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '结清散客单')

  const r = ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '查营销业绩')
  const walkIn = r.staff.find((s) => s.userId === 0)
  assert.ok(walkIn, '营销业绩必须包含自来客独立行')
  assert.equal(walkIn.name, '自来客')
  assert.equal(walkIn.effectiveCommission, 0, '自来客无有效业绩提成')
  assert.equal(walkIn.topupCommission, 0, '自来客无充值提成')
  assert.equal(walkIn.bookedTables, 0, '自来客无订台数')
  assert.equal(r.staff[r.staff.length - 1].userId, 0, '自来客行固定排在所有真员工之后')
  assert.ok(!r.staff.some((s) => s.name === '服务员小周' && s.amount > 0), '无营销单绝不归入下单服务员营销业绩')
  assert.equal(r.totalAmount, r.staff.reduce((s, x) => s + x.amount, 0), '自来客必须计入门店总业绩')

  // 老板看板首页 Top3 排除自来客（0L）
  const pulse = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '老板看板')
  assert.ok(!(pulse.staff || []).some((s) => s.userId === 0 || s.name === '自来客'), '老板看板首页 Top3 不含自来客')

  // 客人自助扫码空台开单（selfOpened=true）-> claim() 允许认领
  const tQr = nextTable()
  const qrRes = ok(await call('POST', '/bar/guest/order', {
    body: { t: tQr.qrToken, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid('qr') },
  }), '客人扫码自开台')
  const qrOid = qrRes?.orderId || ok(await get(A, '/bar/order/open-list'), '查扫码开单').find((o) => o.tableId === tQr.id)?.id
  assert.ok(qrOid, '应找到客人扫码自开的订单')
  ok(await post(mkt1, '/bar/order/claim', { id: qrOid }), '客人扫码自开台允许认领')
  const qrDet = ok(await get(A, '/bar/order/get', { id: qrOid }), '查认领后订单')
  assert.equal(qrDet.staffId, mkt1.userId)
  // 客人扫码开单若走先付模拟支付已清或仍待付，按剩余应付结清收尾
  const qrPi = ok(await get(A, '/bar/pay/info', { orderId: qrOid }), '查扫码单应付')
  if (qrPi.remaining > 0) {
    ok(await post(A, '/bar/pay/pay', { orderId: qrOid, method: CASH, amount: qrPi.remaining, clearTable: true, requestId: rid() }), '结清扫码单')
  } else {
    ok(await post(A, '/bar/pay/settle', { orderId: qrOid, clearTable: true }), '0元结清扫码单')
  }
})

test('8) #21 & P2-3/P2-6：签单员工额度模型（可选名单/操作员免配额/扣挂账人额度/幂等校员工/超额停用跨店拦截/三出口释放）', async () => {
  // 1) 可选挂账员工名单：仅在职且开通（含店主免限），不含离职、不含无挂账权限、不含B店员工
  const elig = ok(await get(cashierNoCredit, '/bar/pay/credit-eligible-staff'), '查可签单员工')
  const ownerRow = elig.find((x) => x.userId === ownerAId)
  const csRow = elig.find((x) => x.userId === creditStaff1.userId)
  assert.ok(ownerRow && ownerRow.owner && ownerRow.unlimited, '店主在可选名单且免限额')
  assert.ok(csRow && csRow.creditSignCap === 20000 && csRow.creditLeft === 20000, '老赵额度 200 元')
  assert.ok(!elig.some((x) => x.userId === disabledStaff.userId), '停用员工不在名单')
  assert.ok(!elig.some((x) => x.userId === cashierNoCredit.userId), '未开挂账的收银员不在名单')
  assert.ok(!elig.some((x) => x.userId === bStaff.userId), '跨店员工不在名单')

  // 2) 收银员（本人未开挂账额度）选挂账经理老赵签单 ¥150 -> 成功，扣老赵额度，signer 强制落老赵姓名
  const t1 = nextTable()
  const o1 = ok(await post(A, '/bar/order/open', { tableId: t1.id, guests: 2 }), '开台签单1')
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: prodNormal, quantity: 1 }, { productId: prodSmall, quantity: 1 }], requestId: rid() }), '点150')

  // 缺 creditStaffUserId 拦截
  fail(await post(cashierNoCredit, '/bar/pay/credit-sign', { orderId: o1, signer: '随便写', requestId: rid() }), '缺creditStaffUserId', CREDIT_STAFF_REQUIRED)
  // 选停用/未开通/跨店员工拦截
  fail(await post(cashierNoCredit, '/bar/pay/credit-sign', { orderId: o1, creditStaffUserId: disabledStaff.userId, requestId: rid() }), '选停用员工拦截')
  fail(await post(cashierNoCredit, '/bar/pay/credit-sign', { orderId: o1, creditStaffUserId: cashierNoCredit.userId, requestId: rid() }), '选未开通挂账员工拦截')
  fail(await post(cashierNoCredit, '/bar/pay/credit-sign', { orderId: o1, creditStaffUserId: bStaff.userId, requestId: rid() }), '选跨店员工拦截')

  const signReq = rid('cs')
  const tab1 = ok(await post(cashierNoCredit, '/bar/pay/credit-sign', {
    orderId: o1, creditStaffUserId: creditStaff1.userId, signer: '前端乱传名', clearTable: true, requestId: signReq,
  }), '收银员代选老赵签150')
  // 同 requestId + 同 creditStaffUserId 幂等返回同 tabId；换 creditStaffUserId 必须拦！
  assert.equal(ok(await post(cashierNoCredit, '/bar/pay/credit-sign', {
    orderId: o1, creditStaffUserId: creditStaff1.userId, clearTable: true, requestId: signReq,
  }), '幂等重放同员工'), tab1)
  fail(await post(cashierNoCredit, '/bar/pay/credit-sign', {
    orderId: o1, creditStaffUserId: ownerAId, clearTable: true, requestId: signReq,
  }), '同requestId换挂账员工必须拦')

  const listAfter1 = ok(await get(A, '/bar/pay/credit-list'), '签单台账')
  const tab1Row = listAfter1.find((x) => x.id === tab1)
  assert.equal(tab1Row.creditStaffId, creditStaff1.userId, '落库 creditStaffId 正确')
  assert.equal(tab1Row.signer, '挂账经理老赵', 'signer 强制取后端权威员工姓名')
  assert.equal(tab1Row.signedByName, '收银员小陈', 'signedBy 保留实际操作收银员')

  // 老赵剩余额度仅 ¥50 -> 再签 ¥100 必须超额拦截；改选店主免限则放行！
  const t2 = nextTable()
  const o2 = ok(await post(A, '/bar/order/open', { tableId: t2.id, guests: 2 }), '开台签单2')
  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: prodNormal, quantity: 1 }], requestId: rid() }), '点100')
  fail(await post(cashierNoCredit, '/bar/pay/credit-sign', {
    orderId: o2, creditStaffUserId: creditStaff1.userId, clearTable: true, requestId: rid(),
  }), '老赵剩余50签100超额拦截')
  const ownerTab = ok(await post(cashierNoCredit, '/bar/pay/credit-sign', {
    orderId: o2, creditStaffUserId: ownerAId, clearTable: true, requestId: rid(),
  }), '店主免限额放行')
  ok(await post(A, '/bar/pay/credit-repay', { id: ownerTab, method: WX, requestId: rid() }), '回款店主单')

  // 出口1：repayCredit 释放老赵额度
  ok(await post(A, '/bar/pay/credit-repay', { id: tab1, method: WX, requestId: rid() }), '回款释放老赵额度')
  let csQuota = ok(await get(A, '/bar/pay/credit-eligible-staff'), '查释放后额度').find((x) => x.userId === creditStaff1.userId)
  assert.equal(csQuota.creditLeft, 20000, 'repayCredit 必须按 creditStaffId 释放全额')

  // 出口2：refundAllLocal 释放老赵额度
  const t3 = nextTable()
  const o3 = ok(await post(A, '/bar/order/open', { tableId: t3.id, guests: 2 }), '开台签单3')
  ok(await post(A, '/bar/order/place', { orderId: o3, items: [{ productId: prodNormal, quantity: 1 }], requestId: rid() }), '点100')
  ok(await post(cashierNoCredit, '/bar/pay/credit-sign', {
    orderId: o3, creditStaffUserId: creditStaff1.userId, clearTable: true, requestId: rid(),
  }), '签100测全退释放')
  ok(await post(A, '/bar/pay/refund-all', { orderId: o3, reason: '全退测试', requestId: rid() }), '原位全退作废签单')
  csQuota = ok(await get(A, '/bar/pay/credit-eligible-staff'), '全退后额度').find((x) => x.userId === creditStaff1.userId)
  assert.equal(csQuota.creditLeft, 20000, 'refundAll 必须按 creditStaffId 释放额度')
})

test('9) #20 & P0-2/P0-3：签单默认不清台 + 在桌撤销签单 revoke-credit（释额/冲红/回补库存/恢复待结/重结不双扣）', async () => {
  const stk0 = await getStockQty(prodStock)
  const rev0 = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '实收基线').rev
  const t = nextTable()
  const oid = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2, staffId: mkt1.userId }), '开台在桌签单')
  ok(await post(A, '/bar/order/place', { orderId: oid, items: [{ productId: prodStock, quantity: 2 }], requestId: rid() }), '点2支库存酒100元')

  // 在桌签单（clearTable=false）
  const tabId = ok(await post(cashierNoCredit, '/bar/pay/credit-sign', {
    orderId: oid, creditStaffUserId: creditStaff1.userId, clearTable: false, requestId: rid(),
  }), '在桌签单不清台')

  const detSigned = ok(await get(A, '/bar/order/get', { id: oid }), '签单后在桌详情')
  assert.equal(detSigned.status, 1)
  assert.equal(detSigned.onTable, true, '签单默认不清台，仍在桌上')
  assert.equal(await getStockQty(prodStock), stk0 - 2, '签单结清应扣减库存 2 支')

  // /bar/pay/info 携带 credit 与 creditTabs 明细
  const piSigned = ok(await get(A, '/bar/pay/info', { orderId: oid }), '查payInfo含creditTabs')
  assert.equal(piSigned.credit, 10000)
  assert.equal(piSigned.creditTabs.length, 1)
  assert.equal(piSigned.creditTabs[0].id, tabId)
  assert.equal(piSigned.creditTabs[0].creditStaffId, creditStaff1.userId)

  // 无退款权限服务员撤签必须拦
  fail(await post(waiter1, '/bar/pay/revoke-credit', { orderId: oid, tabId, reason: '越权撤签' }), '无退款权撤签拦截')

  // 出口3：有退款权限在桌撤销签单
  ok(await post(cashierNoCredit, '/bar/pay/revoke-credit', { orderId: oid, tabId, reason: '客人改用现金' }), '在桌撤销签单')

  // 校验四项恢复：台账消失 + 额度释放 + 库存回补 + 订单恢复 STATUS_OPEN && creditAmount==0
  assert.ok(!ok(await get(A, '/bar/pay/credit-list'), '撤签后台账').some((x) => x.id === tabId), 'STATUS_REVOKED 不在台账')
  const tabStatus = sql(`select status from bar_credit_tab where id = ${Number(tabId)}`)[0]
  assert.equal(tabStatus, '3', 'bar_credit_tab.status 必须为 STATUS_REVOKED(3)')
  const csQuota = ok(await get(A, '/bar/pay/credit-eligible-staff'), '撤签后额度').find((x) => x.userId === creditStaff1.userId)
  assert.equal(csQuota.creditLeft, 20000, '撤签必须释放老赵额度')
  assert.equal(await getStockQty(prodStock), stk0, '撤签必须回补库存 2 支（XS->TL）')

  const detRevoked = ok(await get(A, '/bar/order/get', { id: oid }), '撤签后订单态')
  const piRevoked = ok(await get(A, '/bar/pay/info', { orderId: oid }), '撤签后payInfo')
  assert.equal(detRevoked.status, 0, '恢复 STATUS_OPEN')
  assert.equal(piRevoked.credit, 0, 'P0-2 硬锁：严禁 STATUS_OPEN && credit_amount > 0')
  assert.equal(sql(`select credit_amount from bar_order where id = ${Number(oid)}`)[0], '0', 'DB credit_amount 严格归 0')
  assert.equal(detRevoked.batches[0].settledMark, false, '撤签后 settledMark 复位 false')

  // 重复撤签或对已撤签单回款均拦截
  fail(await post(cashierNoCredit, '/bar/pay/revoke-credit', { orderId: oid, tabId }), '重复撤签拦截')
  fail(await post(A, '/bar/pay/credit-repay', { id: tabId, method: CASH, requestId: rid() }), '已撤签单禁止回款', CREDIT_REVOKED_OR_INVALID)

  // 改现金重结 -> 库存仅扣一次（stk0 - 2），实收 +100，可正常复台
  ok(await post(A, '/bar/pay/pay', { orderId: oid, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '改现金重结')
  assert.equal(await getStockQty(prodStock), stk0 - 2, '重结库存精准扣 2 支，绝不双扣')
  assert.equal(ok(await get(A, '/bar/work/pulse', { range: 'today' }), '实收+100').rev, rev0 + 10000)
})

test('10) #20 & P0-2/P0-3：离桌签单复台原子撤销 + 并发 repay vs reopen 互斥 + STATUS_VOID 仍拦复台 + 双店隔离', async () => {
  const stk0 = await getStockQty(prodStock)
  const t = nextTable()
  const oid = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2, staffId: mkt1.userId }), '开台离桌签单')
  ok(await post(A, '/bar/order/place', { orderId: oid, items: [{ productId: prodStock, quantity: 2 }], requestId: rid() }), '点2支库存酒')
  const tabId = ok(await post(cashierNoCredit, '/bar/pay/credit-sign', {
    orderId: oid, creditStaffUserId: creditStaff1.userId, clearTable: true, requestId: rid(),
  }), '签单并清台')

  // closed-list 与 reopen-candidates 均放行且标明签单信息
  const closedRow = ok(await get(A, '/bar/order/closed-list'), '查今日订单').find((r) => r.id === oid)
  assert.equal(closedRow.canReopenTable, true, '未回款离桌签单必须允许复台')
  const cands = ok(await get(A, '/bar/order/reopen-candidates', { tableId: t.id }), '查复台候选')
  const cand = cands.find((c) => c.orderId === oid)
  assert.ok(cand && cand.hasUnpaidCredit && cand.creditAmount === 10000 && cand.creditSigner === '挂账经理老赵')

  // 1.5.3 #1：离桌未回款签单复台 -> 保持 STATUS_PAID + credit_amount > 0（已结签单）挂回原桌，不自动撤销签单；点「撤销签单」再显式撤签
  const roCredit = ok(await post(A, '/bar/order/reopen-table', { orderId: oid, tableId: t.id }), '离桌签单复台回原桌')
  assert.equal(roCredit.spawnedTemp, false, '原桌空闲时应复台回原桌')
  assert.ok(sql(`select open_key from bar_order where id = ${Number(oid)}`)[0], '复台后必须恢复非空 open_key')
  const detReopen = ok(await get(A, '/bar/order/get', { id: oid }), '复台后详情')
  const piReopen = ok(await get(A, '/bar/pay/info', { orderId: oid }), '复台后payInfo')
  assert.equal(detReopen.status, 1, '1.5.3 #1：未回款签单复台后应保持 STATUS_PAID（已结签单）')
  assert.equal(piReopen.credit, 10000, '1.5.3 #1：复台后保留已结签单金额 10000')
  assert.equal(sql(`select credit_amount from bar_order where id = ${Number(oid)}`)[0], '10000', 'DB credit_amount 保留 10000')
  assert.equal(sql(`select status from bar_credit_tab where id = ${Number(tabId)}`)[0], '0', '复台保持 STATUS_UNPAID')
  // 在桌显式撤销签单 -> 原子置 STATUS_REVOKED、回补库存、释放挂账人额度并恢复 STATUS_OPEN
  ok(await post(cashierNoCredit, '/bar/pay/revoke-credit', { orderId: oid, tabId, reason: '复台后显式撤签' }), '复台在桌显式撤销签单')
  const detAfterRevoke = ok(await get(A, '/bar/order/get', { id: oid }), '撤签后详情')
  const piAfterRevoke = ok(await get(A, '/bar/pay/info', { orderId: oid }), '撤签后payInfo')
  assert.equal(detAfterRevoke.status, 0)
  assert.equal(piAfterRevoke.credit, 0, '撤签后 credit_amount 严格归 0')
  assert.equal(sql(`select credit_amount from bar_order where id = ${Number(oid)}`)[0], '0', 'DB credit_amount 严格归 0')
  assert.equal(sql(`select status from bar_credit_tab where id = ${Number(tabId)}`)[0], '3', '显式撤签置 STATUS_REVOKED')
  assert.equal(await getStockQty(prodStock), stk0, '撤签同步回补库存')
  const csQuota = ok(await get(A, '/bar/pay/credit-eligible-staff'), '撤签后查老赵额度').find((x) => x.userId === creditStaff1.userId)
  assert.equal(csQuota.creditLeft, 20000, '撤签同步释放挂账额度')

  // 重结清台 -> 验证 STATUS_REVOKED 历史不污染本单后续再次复台
  ok(await post(A, '/bar/pay/pay', { orderId: oid, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '复台后现金结清')
  const cands2 = ok(await get(A, '/bar/order/reopen-candidates', { tableId: t.id }), '再次查复台候选')
  assert.ok(cands2.some((c) => c.orderId === oid && !c.hasUnpaidCredit), '含历史 STATUS_REVOKED 的重结单仍可正常复台')

  // 并发互斥测试 1（在桌）：repayCredit vs revoke-credit 同时打向同一在桌签单 -> 严格仅 1 胜
  const tRaceOn = nextTable()
  const oRaceOn = ok(await post(A, '/bar/order/open', { tableId: tRaceOn.id, guests: 2 }), '开台测在桌并发')
  ok(await post(A, '/bar/order/place', { orderId: oRaceOn, items: [{ productId: prodStock, quantity: 1 }], requestId: rid() }), '点1支库存酒50')
  const tabRaceOn = ok(await post(cashierNoCredit, '/bar/pay/credit-sign', {
    orderId: oRaceOn, creditStaffUserId: creditStaff1.userId, clearTable: false, requestId: rid(),
  }), '签50留桌')
  const [rOnRepay, rOnRevoke] = await Promise.all([
    post(A, '/bar/pay/credit-repay', { id: tabRaceOn, method: WX, requestId: rid() }),
    post(cashierNoCredit, '/bar/pay/revoke-credit', { orderId: oRaceOn, tabId: tabRaceOn, reason: '并发撤签' }),
  ])
  assert.equal([rOnRepay.code === 0, rOnRevoke.code === 0].filter(Boolean).length, 1,
    `repayCredit 与 revokeCredit 必须严格互斥（仅1胜），实得 repay=${rOnRepay.code} revoke=${rOnRevoke.code}`)
  assert.equal(sql(`select credit_amount from bar_order where id = ${Number(oRaceOn)}`)[0], '0', '在桌并发后 credit_amount 必须归 0')
  const quotaAfterOnRace = ok(await get(A, '/bar/pay/credit-eligible-staff'), '查并发后额度').find((x) => x.userId === creditStaff1.userId)
  assert.equal(quotaAfterOnRace.creditLeft, 20000, '在桌并发后老赵额度精准恢复 20000（绝不双释）')
  if (rOnRevoke.code === 0) {
    ok(await post(A, '/bar/pay/pay', { orderId: oRaceOn, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '在桌撤签胜出后结清')
  } else {
    ok(await post(A, '/bar/order/clear', { orderId: oRaceOn }), '在桌回款胜出后清台')
  }

  // 并发串行测试 2（离桌）：repayCredit vs reopen-table 同时打向同一离桌签单
  // 1.5.3 #1：
  // - 若 reopen-table 先抢锁：保持 STATUS_PAID + STATUS_UNPAID 挂回原桌，紧随其后的 repayCredit 合法回款并置 STATUS_REPAID(1)；
  // - 若 repayCredit 先抢锁：回款写 S_repaid(credit_pending=0)，随后 reopen-table 读到新鲜快照走反结账冲红 S_repaid（严禁误冲 S_credit）；
  // 两种串行顺序下均不得双释额度、双扣库存或双记实收！
  const stkBeforeRace = await getStockQty(prodStock)
  const revBeforeRace = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '并发前实收').rev
  const tRace = nextTable()
  const oRace = ok(await post(A, '/bar/order/open', { tableId: tRace.id, guests: 2 }), '开台测离桌并发')
  ok(await post(A, '/bar/order/place', { orderId: oRace, items: [{ productId: prodStock, quantity: 1 }], requestId: rid() }), '点1支库存酒50')
  const tabRace = ok(await post(cashierNoCredit, '/bar/pay/credit-sign', {
    orderId: oRace, creditStaffUserId: creditStaff1.userId, clearTable: true, requestId: rid(),
  }), '签50离桌')
  const [resRepay, resReopen] = await Promise.all([
    post(A, '/bar/pay/credit-repay', { id: tabRace, method: WX, requestId: rid() }),
    post(A, '/bar/order/reopen-table', { orderId: oRace, tableId: tRace.id }),
  ])
  assert.ok(resReopen.code === 0, `离桌 reopen-table 无论先后锁序均应合法完成，实得 ${resReopen.code} ${resReopen.msg}`)
  assert.ok(resRepay.code === 0, `1.5.3 #1 复台保留已结签单态下 repayCredit 无论先后均应合法回款，实得 ${resRepay.code} ${resRepay.msg}`)
  const piRace = ok(await get(A, '/bar/pay/info', { orderId: oRace }), '查并发后单态')
  assert.equal(piRace.credit, 0, '并发后回款完成 creditAmount 归 0')
  assert.equal(sql(`select credit_amount from bar_order where id = ${Number(oRace)}`)[0], '0')
  const quotaAfterOffRace = ok(await get(A, '/bar/pay/credit-eligible-staff'), '查离桌并发后额度').find((x) => x.userId === creditStaff1.userId)
  assert.equal(quotaAfterOffRace.creditLeft, 20000, '离桌并发后老赵额度精准为 20000（绝不双释）')
  const tabRaceStatus = sql(`select status from bar_credit_tab where id = ${Number(tabRace)}`)[0]
  assert.equal(tabRaceStatus, '1', '两种锁序下 tab 均应已回款 STATUS_REPAID(1)')
  if (piRace.status === 0) {
    // repayCredit 先赢 -> reopen-table 冲红的是 credit_pending=0 的 S_repaid！
    assert.equal(piRace.remaining, 0, 'repay 先赢后已实收 50，remaining=0')
    assert.equal(sql(`select cast(credit_pending as unsigned) from bar_order_settle where order_id = ${Number(oRace)} and type = 2 order by id desc limit 1`)[0], '0',
      'MVCC 新鲜快照硬锁：repay 先赢后 reopen 必须冲红 S_repaid(credit_pending=0)，绝不可误冲 S_credit！')
    ok(await post(A, '/bar/pay/settle', { orderId: oRace, clearTable: true }), '已回款复台单0元重结清台')
  } else {
    // reopen-table 先赢 -> 保持 STATUS_PAID 挂回原桌，repayCredit 紧随回款完成，直接清台收尾
    assert.equal(piRace.status, 1)
    ok(await post(A, '/bar/order/clear', { orderId: oRace }), '已结签单复台回款后直接清台')
  }
  assert.equal(await getStockQty(prodStock), stkBeforeRace - 1, '离桌并发重结后库存精准扣 1 支（绝不双扣）')
  assert.equal(ok(await get(A, '/bar/work/pulse', { range: 'today' }), '并发重结后实收').rev, revBeforeRace + 5000, '离桌并发重结后实收精准 +5000（绝不双记）')

  // STATUS_VOID=2（原位全退作废签单）仍然严禁复台！
  const tVoid = nextTable()
  const oVoid = ok(await post(A, '/bar/order/open', { tableId: tVoid.id, guests: 2 }), '开台测VOID禁复台')
  ok(await post(A, '/bar/order/place', { orderId: oVoid, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '点50')
  ok(await post(cashierNoCredit, '/bar/pay/credit-sign', {
    orderId: oVoid, creditStaffUserId: creditStaff1.userId, clearTable: true, requestId: rid(),
  }), '签50')
  ok(await post(A, '/bar/pay/refund-all', { orderId: oVoid, reason: '全退置VOID', requestId: rid() }), '原位全退')
  fail(await post(A, '/bar/order/reopen', { orderId: oVoid }), 'STATUS_VOID(2) 仍严禁复台')
  const voidCands = ok(await get(A, '/bar/order/reopen-candidates', { tableId: tVoid.id }), 'VOID单复台候选')
  assert.ok(!voidCands.some((c) => c.orderId === oVoid), 'VOID单不得出现在复台候选列表')

  // 双店租户隔离：B 店无法撤销/查/复台 A 店单据与签单
  const tIso = nextTable()
  const oIso = ok(await post(A, '/bar/order/open', { tableId: tIso.id, guests: 2 }), 'A开台隔离测试')
  ok(await post(A, '/bar/order/place', { orderId: oIso, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '点50')
  const tabIso = ok(await post(cashierNoCredit, '/bar/pay/credit-sign', {
    orderId: oIso, creditStaffUserId: creditStaff1.userId, clearTable: false, requestId: rid(),
  }), 'A签单')
  fail(await post(B, '/bar/pay/revoke-credit', { orderId: oIso, tabId: tabIso }), 'B店不可撤A店签单')
  fail(await post(B, '/bar/order/reopen', { orderId: oIso }), 'B店不可复台A店订单')
  const eligB = ok(await get(B, '/bar/pay/credit-eligible-staff'), 'B店可签单员工')
  assert.ok(!eligB.some((x) => x.userId === creditStaff1.userId || x.userId === ownerAId), 'B店不可见A店可签单员工')
  ok(await post(cashierNoCredit, '/bar/pay/revoke-credit', { orderId: oIso, tabId: tabIso }), 'A店正常撤签收尾')
  ok(await post(A, '/bar/pay/pay', { orderId: oIso, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), 'A店结清收尾')
})

test('11) L3 双红队对抗回归：Carbon P0-1/P1-1/P1-2/P1-4/P1-5 + Helium P1-1/P1-2/P1-3/P1-4 全链路守卫', async () => {
  // === 11A · Carbon P0-1：已清台离桌签单严禁调用 revoke-credit（防幽灵隐身 open_key=NULL 订单），必须走 reopen-table（含原桌被占生成 -复1 临时桌）===
  const stk0 = await getStockQty(prodStock)
  const tGhost = nextTable()
  const oGhost = ok(await post(A, '/bar/order/open', { tableId: tGhost.id, guests: 2, staffId: mkt1.userId }), '开台测P0-1')
  ok(await post(A, '/bar/order/place', { orderId: oGhost, items: [{ productId: prodStock, quantity: 1 }], requestId: rid() }), '点1支库存酒50')
  const tabGhost = ok(await post(cashierNoCredit, '/bar/pay/credit-sign', {
    orderId: oGhost, creditStaffUserId: creditStaff1.userId, clearTable: true, requestId: rid(),
  }), '签单并清台离桌')
  assert.equal(sql(`select ifnull(open_key,'NULL') from bar_order where id = ${Number(oGhost)}`)[0], 'NULL', '清台后 open_key=NULL')
  fail(await post(cashierNoCredit, '/bar/pay/revoke-credit', { orderId: oGhost, tabId: tabGhost, reason: '越过复台撤离桌签单' }), 'Carbon P0-1：离桌签单禁止直接 revoke-credit')
  assert.equal(sql(`select status from bar_order where id = ${Number(oGhost)}`)[0], '1', '被拦截后订单保持 STATUS_PAID')
  assert.equal(sql(`select credit_amount from bar_order where id = ${Number(oGhost)}`)[0], '5000', '被拦截后 credit_amount 未篡改')

  // 原桌被新客占用 -> 调 reopen-table 自动生成 -复1 临时桌并保持已结签单态 + 恢复 open_key；随后在临时桌显式撤销签单回补库存
  const oOccupier = ok(await post(A, '/bar/order/open', { tableId: tGhost.id, guests: 2 }), '新客占原桌')
  const roTemp = ok(await post(A, '/bar/order/reopen-table', { orderId: oGhost, tableId: tGhost.id }), '原桌占用时离桌签单复台')
  assert.equal(roTemp.spawnedTemp, true, '原桌被占应生成临时复台桌')
  assert.ok(String(roTemp.tableNo).includes('-复'), `应生成 -复 临时桌，实得 ${roTemp.tableNo}`)
  assert.notEqual(sql(`select ifnull(open_key,'NULL') from bar_order where id = ${Number(oGhost)}`)[0], 'NULL', '复台至临时桌必须拥有有效 open_key')
  assert.equal(sql(`select status from bar_order where id = ${Number(oGhost)}`)[0], '1', '1.5.3 #1：临时桌复台保持 STATUS_PAID（已结签单）')
  assert.equal(sql(`select credit_amount from bar_order where id = ${Number(oGhost)}`)[0], '5000', '1.5.3 #1：临时桌复台保持 credit_amount=5000')
  ok(await post(cashierNoCredit, '/bar/pay/revoke-credit', { orderId: oGhost, tabId: tabGhost, reason: '临时桌显式撤签' }), '临时桌复台后显式撤签')
  assert.equal(sql(`select credit_amount from bar_order where id = ${Number(oGhost)}`)[0], '0', '显式撤签归零 credit_amount')
  assert.equal(await getStockQty(prodStock), stk0, '临时桌显式撤签同步回补库存')
  ok(await post(A, '/bar/pay/pay', { orderId: oGhost, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '临时复台桌结清收尾')
  ok(await post(A, '/bar/order/cancel', { id: oOccupier }), '撤掉占位空台')

  // === 11B · Carbon P1-1：存在待审批退品时禁止核销代金券（防绕过审批自动关单/自动清台）===
  const tPend = nextTable()
  const oPend = ok(await post(A, '/bar/order/open', { tableId: tPend.id, guests: 2 }), '开台测P1-1')
  ok(await post(A, '/bar/order/place', { orderId: oPend, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '点50')
  const pendItemId = ok(await get(A, '/bar/order/get', { id: oPend }), '查明细').batches[0].items[0].id
  const voidSub = ok(await post(waiter1, '/bar/order/void-submit', { itemId: pendItemId, quantity: 1, reason: '客诉挂审', requestId: rid() }), '无退品权服务员挂退品审')
  assert.equal(voidSub.mode, 'pending', '应进入 pending 审批态')
  const tplP11 = await createVoucherTpl(5000, 5, '50元审批守卫券')
  const [vP11] = await issueVoucherCodes(tplP11, 1)
  fail(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oPend, codes: [vP11.code], confirmOverflow: false }), 'Carbon P1-1：有待审退品时严禁代金券核销关单')
  // 驳回挂审后再核销应正常抵清保持留桌（v1.5.0 #8 K1）
  ok(await post(A, '/bar/approval/review', { requestId: voidSub.requestId, approve: false, note: '驳回后核券' }), '驳回挂审')
  const rP11 = ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oPend, codes: [vP11.code], confirmOverflow: false }), '无挂审后核销成功')
  assert.equal(rP11.autoSettled, false)
  assert.equal(rP11.keptOpenSettled, true)
  ok(await post(A, '/bar/order/clear', { orderId: oPend }), '清台收尾')

  // === 11C · Carbon P1-2：复台已结批次（settled_mark=1, paid_mark=0）禁止按品分账，换品按已付对待 ===
  const tSet = nextTable()
  const oSet = ok(await post(A, '/bar/order/open', { tableId: tSet.id, guests: 2 }), '开台测P1-2')
  ok(await post(A, '/bar/order/place', { orderId: oSet, items: [{ productId: prodNormal, quantity: 1 }], requestId: rid() }), 'Batch1点100')
  ok(await post(A, '/bar/pay/pay', { orderId: oSet, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '结清清台')
  ok(await post(A, '/bar/order/reopen-table', { orderId: oSet, tableId: tSet.id }), '复台')
  ok(await post(A, '/bar/order/place', { orderId: oSet, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), 'Batch2加点50')
  const detSet = ok(await get(A, '/bar/order/get', { id: oSet }), '查复台明细')
  const b1Item = detSet.batches[0].items[0]
  assert.equal(detSet.batches[0].settledMark, true)
  assert.equal(b1Item.paidMark, false)
  // 禁止对已结批次发起按品分账与会员卡按品分账，且绝不污染 item.paid_mark
  fail(await post(A, '/bar/pay/pay-items', { orderId: oSet, method: CASH, itemIds: [b1Item.id], requestId: rid() }), 'Carbon P1-2：禁止对 settled_mark=1 批次按品分账')
  fail(await post(A, '/bar/member/pay', { orderId: oSet, cardId: memberCardId, itemIds: [b1Item.id], amount: 5000, requestId: rid() }), 'Carbon P2-1：禁止对 settled_mark=1 批次发起会员卡按品分账')
  assert.equal(sql(`select cast(paid_mark as unsigned) from bar_order_item where id = ${Number(b1Item.id)}`)[0], '0', '被拦后 item.paid_mark 仍为 0')
  // 对已结批次尝试低价换品（¥100 -> ¥50）必须按已付商品规则拦截（禁止高换低）
  fail(await post(A, '/bar/approval/swap-submit', { itemId: b1Item.id, newProductId: prodSmall, newQuantity: 1, reason: '低价换已结批' }), 'Carbon P1-2：settled_mark=1 批次换品必须按已付商品拦截高换低')
  ok(await post(A, '/bar/pay/pay', { orderId: oSet, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '补结Batch2收尾')

  // === 11D · Helium P1-2 / Carbon P1-4：换品审批严守 K2 双字段隔离（自来客不归申请人营销，batch.ordered_by 保留原下单人）===
  // (a) 自来客桌（staffId=null），waiter1 点 ¥50，mkt1 提换品 ¥100，店主审批通过 -> newItem.ordered_by=NULL 且 newBatch.ordered_by=waiter1
  const tSwapWalk = nextTable()
  const oSwapWalk = ok(await post(waiter1, '/bar/order/open', { tableId: tSwapWalk.id, guests: 2 }), '自来客桌开台')
  ok(await post(waiter1, '/bar/order/place', { orderId: oSwapWalk, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), 'waiter1点50')
  const swWalkOldId = ok(await get(A, '/bar/order/get', { id: oSwapWalk }), '查自来客旧品').batches[0].items[0].id
  const swWalkSub = ok(await post(mkt1, '/bar/approval/swap-submit', { itemId: swWalkOldId, newProductId: prodNormal, newQuantity: 1, reason: '换高价酒' }), 'mkt1提自来客换品')
  ok(await post(A, '/bar/approval/review', { requestId: swWalkSub.requestId, approve: true, note: '同意' }), '店主同意自来客换品')
  const detSwWalk = ok(await get(A, '/bar/order/get', { id: oSwapWalk }), '查换品后自来客单')
  const newWalkBatch = detSwWalk.batches[detSwWalk.batches.length - 1]
  const newWalkItem = newWalkBatch.items[0]
  assert.equal(sql(`select ifnull(ordered_by, 'NULL') from bar_order_item where id = ${Number(newWalkItem.id)}`)[0], 'NULL', 'Helium P1-2：自来客换品新明细 ordered_by 必须为 NULL（严禁吞进申请人营销）')
  assert.equal(sql(`select ordered_by from bar_order_batch where id = ${Number(newWalkBatch.id)}`)[0], String(waiter1.userId), 'Helium P1-2：换品新批次 ordered_by 保留原下单人 waiter1')
  ok(await post(A, '/bar/pay/pay', { orderId: oSwapWalk, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '自来客换品单结清')

  // (b) 营销桌（staffId=mkt2），waiter1 点 ¥50，mkt1 提换品 ¥100，店主审批通过 -> newItem.ordered_by=mkt2 且 newBatch.ordered_by=waiter1
  const tSwapMkt = nextTable()
  const oSwapMkt = ok(await post(waiter1, '/bar/order/open', { tableId: tSwapMkt.id, guests: 2, staffId: mkt2.userId }), '营销桌开台')
  ok(await post(waiter1, '/bar/order/place', { orderId: oSwapMkt, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), 'waiter1点50')
  const swMktOldId = ok(await get(A, '/bar/order/get', { id: oSwapMkt }), '查营销旧品').batches[0].items[0].id
  const swMktSub = ok(await post(mkt1, '/bar/approval/swap-submit', { itemId: swMktOldId, newProductId: prodNormal, newQuantity: 1, reason: '换高价酒' }), 'mkt1提营销桌换品')
  ok(await post(A, '/bar/approval/review', { requestId: swMktSub.requestId, approve: true, note: '同意' }), '店主同意营销桌换品')
  const detSwMkt = ok(await get(A, '/bar/order/get', { id: oSwapMkt }), '查换品后营销单')
  const newMktBatch = detSwMkt.batches[detSwMkt.batches.length - 1]
  const newMktItem = newMktBatch.items[0]
  assert.equal(sql(`select ordered_by from bar_order_item where id = ${Number(newMktItem.id)}`)[0], String(mkt2.userId), '营销桌换品新明细归属原营销 mkt2')
  assert.equal(sql(`select ordered_by from bar_order_batch where id = ${Number(newMktBatch.id)}`)[0], String(waiter1.userId), '营销桌换品新批次保留原下单人 waiter1')
  ok(await post(A, '/bar/pay/pay', { orderId: oSwapMkt, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '营销桌换品单结清')

  // === 11E · Helium P1-1 / Carbon P1-5：bookedTables 排除没收定金、到店改自来客不回退、takeOver 续单不双计 ===
  const bookedOfMkt1 = async () => {
    const r = ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '查营销排行')
    return (r.staff.find((s) => s.userId === mkt1.userId) || { bookedTables: 0 }).bookedTables
  }
  const bk0 = await bookedOfMkt1()
  // (1) 没收定金预订不计 bookedTables
  const tForf = nextTable()
  const rForf = ok(await post(A, '/bar/reserve/create', {
    tableId: tForf.id, name: '放鸽子客', phone: '13811112222', guests: 2,
    staffId: mkt1.userId, arriveTime: '22:00', deposit: 5000, method: WX, requestId: rid(),
  }), '建含定金预订')
  ok(await post(A, '/bar/reserve/cancel', { id: rForf, forfeit: true }), '没收定金取消预订')
  assert.equal(await bookedOfMkt1(), bk0, 'Helium P1-1：没收定金预订绝不计入 bookedTables')

  // (2) 预订到店后将营销改为自来客（staffId=null）-> 绝不回退用预订 staffId 计数
  const tArrWalk = nextTable()
  const rArr = ok(await post(A, '/bar/reserve/create', {
    tableId: tArrWalk.id, name: '到店转自来客', phone: '13822223333', guests: 2,
    staffId: mkt1.userId, arriveTime: '22:10', deposit: 0, requestId: rid(),
  }), '建预订待到店')
  const oArr = ok(await post(A, '/bar/reserve/arrive', { id: rArr }), '到店开台')
  assert.equal(await bookedOfMkt1(), bk0 + 1, '到店初始归 mkt1 +1')
  ok(await post(A, '/bar/order/update-open-info', { orderId: oArr, updateStaff: true, staffId: null }), '改为自来客')
  assert.equal(await bookedOfMkt1(), bk0, 'Helium P1-1：到店改为自来客后绝不回退计入原预订营销')
  ok(await post(A, '/bar/order/cancel', { id: oArr }), '清理空台')

  // (3) 结清留桌后同客续点 takeOver 生成接续单 -> 同坐席仅计 1 桌，绝不双计
  const tTake = nextTable()
  const oTake1 = ok(await post(A, '/bar/order/open', { tableId: tTake.id, guests: 2, staffId: mkt1.userId }), '开台测takeOver')
  ok(await post(A, '/bar/order/place', { orderId: oTake1, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '第1单点50')
  ok(await post(A, '/bar/pay/pay', { orderId: oTake1, method: CASH, amount: 5000, clearTable: false, requestId: rid() }), '结清留桌')
  ok(await post(A, '/bar/order/place', { orderId: oTake1, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '同客留桌续点触发takeOver')
  assert.equal(await bookedOfMkt1(), bk0 + 1, 'Carbon P1-5：takeOver 接续单与原单属同坐席，bookedTables 仅计 1 桌')
  const oTake2 = ok(await get(A, '/bar/order/open-list'), '查续单').find((o) => o.tableId === tTake.id && o.id !== oTake1)
  assert.ok(oTake2, '应生成 takeOver 接续单')
  ok(await post(A, '/bar/pay/pay', { orderId: oTake2.id, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '结清续单收尾')

  // === 11F · Helium P1-3：非管理员员工禁止通过 update-open-info 抢占普通自来客桌 ===
  const tWalkLock = nextTable()
  const oWalkLock = ok(await post(waiter1, '/bar/order/open', { tableId: tWalkLock.id, guests: 2 }), '普通自来客开台')
  fail(await post(mkt1, '/bar/order/update-open-info', { orderId: oWalkLock, updateStaff: true, staffId: mkt1.userId }), 'Helium P1-3：非管理员禁止通过 update-open-info 抢占普通自来客桌', ORDER_ALREADY_CLAIMED)
  ok(await post(A, '/bar/order/update-open-info', { orderId: oWalkLock, updateStaff: true, staffId: mkt1.userId }), '店主可正常修改普通自来客桌营销')
  ok(await post(A, '/bar/order/cancel', { id: oWalkLock }), '清理测试桌')

  // === 11G · Helium P1-4：白名单开通 credit_tabs 且开启 hideOrderAmount 的非店主查签单台账金额必须脱敏归 0 ===
  const maskedCreditStaff = await addStaff(A, '签单遮罩员', {
    canSeeSales: false,
    canShift: false,
    extPerms: { hideOrderAmount: true, workbenchModules: ['credit_tabs'] },
  })
  const tMask = nextTable()
  const oMask = ok(await post(A, '/bar/order/open', { tableId: tMask.id, guests: 2 }), '开台签单测遮罩')
  ok(await post(A, '/bar/order/place', { orderId: oMask, items: [{ productId: prodSmall, quantity: 1 }], requestId: rid() }), '点50')
  const tabMask = ok(await post(cashierNoCredit, '/bar/pay/credit-sign', {
    orderId: oMask, creditStaffUserId: creditStaff1.userId, clearTable: true, requestId: rid(),
  }), '签50测遮罩')
  const maskedList = ok(await get(maskedCreditStaff, '/bar/pay/credit-list'), '白名单遮罩员查签单台账')
  const maskedHit = maskedList.find((x) => x.id === tabMask)
  assert.ok(maskedHit, '白名单员工可查看签单台账')
  assert.equal(maskedHit.amount, 0, 'Helium P1-4：hideOrderAmount=true 员工查签单台账金额必须脱敏归 0')
  const ownerHit = ok(await get(A, '/bar/pay/credit-list'), '店主查签单台账').find((x) => x.id === tabMask)
  assert.equal(ownerHit.amount, 5000, '店主仍可见完整签单金额 5000')
  ok(await post(A, '/bar/pay/credit-repay', { id: tabMask, method: WX, requestId: rid() }), '回款清理')
})
