// v1.6.0 Slice 4（#18 挂账状况全状态机 + #12 商品三合一导入页）端到端测试
// 覆盖：
// 1. #18 老板三大财务铁律：挂账回款不计当日营业实收 + 现金回款不计交班盲盘现金 + 签单当日算业绩不随审核/反审/撤销变动
// 2. #18 全状态机：未回款 → 回款登记(待审核) → 审核通过 → 反审 → 撤销原路退回 → 换方式重回款 → 幂等/权限/已回款锁单
// 3. #18 4维筛选（时间/签单人/桌台/回款方式）+ 顶部统计 + 挂账卡片订单明细 + hideOrderAmount 遮罩 + 双店跨租户隔离
// 4. #18 线上通道微信/支付宝回款（biz_scene=4）→ 通道回调入待审核 → 审核 → 反审 → 通道原路退款 → 再回款
// 5. #12 商品三合一导入：标准商品库勾选改价导入 + Excel 模板下载/预览/幂等提交 + AI 导入 + goods 模块权限 + 双店隔离
// 6. #18 原位全退冲回含未回款签单订单：签单业绩精确归零且不双扣现金退款 + 前端路由与视觉静态契约
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { createHmac } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { BASE, call, createShops, addStaff, enableCreditSign, setModules, loadEnv, sql, rid } from './lib.mjs'

const WX = 1, CASH = 3
const PERM_DENIED = 1100007000
const REQUEST_ID_REUSED = 1100017001
const CREDIT_ALREADY_AUDITED = 1100059081
const CREDIT_NOT_AUDITED = 1100059082
const CREDIT_REVOKE_REQUIRES_UNAUDIT = 1100059083
const CREDIT_REPAID_ORDER_LOCKED = 1100059086
const KEY = loadEnv().BARPOS_PAY_MOCK_NOTIFY_KEY || ''

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what, code) => {
  if (code != null) assert.equal(r.code, code, `${what}期望错误码 ${code}，实得 ${r.code} ${r.msg}`)
  else assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`)
  return r
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

const signOf = (ts, body) => createHmac('sha256', KEY).update(ts + '.' + body).digest('hex')
async function notifyMock(payload, configKey = 'default') {
  const body = JSON.stringify(payload)
  const ts = String(Math.floor(Date.now() / 1000))
  const path = configKey ? `/bar/pay/notify/mock/${configKey}` : '/bar/pay/notify/mock'
  const res = await fetch(BASE + path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Bar-Mock-Timestamp': ts, 'X-Bar-Mock-Sign': signOf(ts, body) },
    body,
  })
  return { status: res.status, text: await res.text() }
}

let ctx, A, B
let waiter, wang, cashier, maskedViewer, goodsStaff
let customPmId
let pGt, pWhisky
const tables = []
const nextTable = () => { const t = tables.shift(); assert.ok(t, '桌台不够'); return t }

const pulseRev = async () => ok(await get(A, '/bar/work/pulse', { range: 'today' }), '看板实收').rev
const bossPerfSum = async () => ok(await get(A, '/bar/work/boss'), '老板业绩').staff.reduce((s, x) => s + (x.amount || 0), 0)
const shiftCash = async () => ok(await get(A, '/bar/shift/current'), '当前班').report.cash
const bizActualRev = async () => ok(await get(A, '/bar/report/biz', {}), '营业汇总').actualRev

async function openAndOrder(who, tbl, qty = 2) {
  const oid = ok(await post(who, '/bar/order/open', { tableId: tbl.id, guests: 2, staffId: who.userId }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: oid, items: [{ productId: pGt, quantity: qty }], requestId: rid('pl') }), '点单')
  return oid
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'v160Slice4测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['perf'])
  const area = ok(await post(A, '/bar/area/create', { name: '卡座区' }), '建区域')
  const tids = ok(await post(A, '/bar/table/batch-create', { areaId: area, prefix: 'S', start: 1, count: 12, seats: 4 }), '建桌')
  tids.forEach((id, i) => tables.push({ id, no: 'S' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '鸡尾酒' }), '建分类')
  pGt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建金汤力')
  pWhisky = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '威士忌单杯', price: 12000 }), '建威士忌')

  waiter = await addStaff(A, '普通服务员', { canCash: true })
  wang = await addStaff(A, '王总营销', { canCash: true })
  await enableCreditSign(A, wang, 20000)
  cashier = await addStaff(A, '收银主管', { canCash: true, canShift: true, canRefund: true })
  await enableCreditSign(A, cashier, 50000)
  maskedViewer = await addStaff(A, '遮罩查看员', {
    canShift: true,
    extPerms: { hideOrderAmount: true, workbenchModules: ['credit_tabs'] },
  })
  goodsStaff = await addStaff(A, '商品专员', {
    extPerms: { workbenchModules: ['goods'] },
  })

  customPmId = ok(await post(A, '/bar/pay-method/create', {
    name: '对公转账',
    countInRev: true,
    perfRatio: 100,
    allowRefund: true,
    enabled: true,
    scenes: ['pos_order'],
  }), '建自定义支付方式对公转账')
  ok(await post(A, '/bar/shift/open', { floatAmount: 50000 }), '开测试班')
})

after(async () => { await ctx.cleanup() })

test('1) #18 挂账全状态机 + 老板三大铁律（不进营业实收 / 不进盲盘现金 / 签单当日即算业绩且审核撤销不动）', async () => {
  const rev0 = await pulseRev()
  const biz0 = await bizActualRev()
  const cash0 = await shiftCash()
  const perf0 = await bossPerfSum()

  const tbl = nextTable()
  const oid = await openAndOrder(wang, tbl, 2) // ¥136 (13600分)
  ok(await post(wang, '/bar/pay/pay', { orderId: oid, method: CASH, amount: 3600, requestId: rid('p1') }), '先收36现金')
  const tabId = ok(await post(wang, '/bar/pay/credit-sign', {
    orderId: oid, creditStaffUserId: wang.userId, note: '熟客卡座挂账', clearTable: true, requestId: rid('cs1'),
  }), '签单100')

  // 老板铁律校验：签单后现金 36 进实收与盲盘，签单 100 不进实收与盲盘，但整单 136 业绩当即计入签单当日！
  assert.equal(await pulseRev(), rev0 + 3600, '签单100不得进入看板实收')
  assert.equal(await bizActualRev(), biz0 + 3600, '签单100不得进入营业汇总实收')
  assert.equal(await shiftCash(), cash0 + 3600, '签单100不得进入交班盲盘现金')
  assert.equal(await bossPerfSum(), perf0 + 13600, '老板A2：签单下单当天即算整单业绩13600分')

  // 校验挂账状况与详情（含订单明细）
  const st0 = ok(await get(A, '/bar/pay/credit-status', {}), '查挂账状况')
  const card0 = st0.list.find((x) => x.id === tabId)
  assert.ok(card0 && card0.stageCode === 'unpaid' && card0.amount === 10000 && card0.repaidAmount === 0)
  const det0 = ok(await get(A, '/bar/pay/credit-detail', { id: tabId }), '查挂账详情')
  assert.equal(det0.order.orderId, oid)
  assert.equal(det0.order.items.length, 1)
  assert.equal(det0.order.items[0].productName, '金汤力')
  assert.equal(det0.order.payments.length, 1)

  // 核查王总在途额度占用 10000
  const cap1 = ok(await get(A, '/bar/pay/credit-eligible-staff'), '查额度1').find((s) => s.userId === wang.userId)
  assert.equal(cap1.creditInFlight, 10000)

  // 第 1 步：收银主管用【现金】登记回款（附幂等校验）
  const repRid = rid('rep1')
  fail(await post(waiter, '/bar/pay/credit-repay', { id: tabId, method: CASH, requestId: rid('nop') }), '无交班权服务员禁回款')
  ok(await post(cashier, '/bar/pay/credit-repay', { id: tabId, method: CASH, requestId: repRid }), '现金回款登记')
  ok(await post(cashier, '/bar/pay/credit-repay', { id: tabId, method: CASH, requestId: repRid }), '同rid回款幂等重放')
  fail(await post(cashier, '/bar/pay/credit-repay', { id: tabId, method: WX, requestId: repRid }), '同rid不同方式必拦', REQUEST_ID_REUSED)

  // 铁律再验：现金回款 100 后，当日营业实收、营业汇总、交班盲盘现金、员工当日业绩全部 0 变动！
  assert.equal(await pulseRev(), rev0 + 3600, '铁律1：挂账回款绝不进入当天看板营业实收')
  assert.equal(await bizActualRev(), biz0 + 3600, '铁律1：挂账回款绝不进入营业汇总实收')
  assert.equal(await shiftCash(), cash0 + 3600, '铁律A1：挂账现金回款绝不进入交班盲盘应有现金')
  assert.equal(await bossPerfSum(), perf0 + 13600, '铁律A2：回款不补第二条settle，业绩保持13600不动')

  // 回款后释放王总在途额度为 0，且锁定原订单禁反结账与原位全退
  const cap2 = ok(await get(A, '/bar/pay/credit-eligible-staff'), '查额度2').find((s) => s.userId === wang.userId)
  assert.equal(cap2.creditInFlight, 0)
  fail(await post(A, '/bar/order/reopen', { orderId: oid }), '已回款挂账单必须拦截反结账', CREDIT_REPAID_ORDER_LOCKED)
  fail(await post(A, '/bar/pay/refund-all', { orderId: oid, reason: '测试', requestId: rid('ra') }), '已回款挂账单必须拦截原位全退', CREDIT_REPAID_ORDER_LOCKED)

  const det1 = ok(await get(A, '/bar/pay/credit-detail', { id: tabId }), '查待审核详情')
  assert.equal(det1.tab.stageCode, 'pending_audit')
  assert.equal(det1.tab.repaidPayMethodName, '现金')
  assert.equal(det1.tab.repaidAmount, 10000)

  // 第 2 步：审核通过（仅店主/管理员可审）
  fail(await post(cashier, '/bar/pay/credit-audit', { id: tabId, requestId: rid('au0') }), '无后台管理权收银员不可审核', PERM_DENIED)
  fail(await post(A, '/bar/pay/credit-unaudit', { id: tabId, reason: '未审反审', requestId: rid('un0') }), '未审核不可反审', CREDIT_NOT_AUDITED)
  const audRid = rid('aud1')
  ok(await post(A, '/bar/pay/credit-audit', { id: tabId, requestId: audRid }), '店主审核通过')
  ok(await post(A, '/bar/pay/credit-audit', { id: tabId, requestId: audRid }), '审核幂等重放')
  fail(await post(A, '/bar/pay/credit-audit', { id: tabId, requestId: rid('aud2') }), '已审核不可重复审核', CREDIT_ALREADY_AUDITED)

  // 已审核状态严禁直接撤销原路退回（必须先反审！）
  fail(await post(A, '/bar/pay/credit-repay-revoke', { id: tabId, reason: '跳过反审直撤', requestId: rid('rv0') }), '未反审禁撤销回款', CREDIT_REVOKE_REQUIRES_UNAUDIT)

  // 第 3 步：反审（已审核 → 待审核）
  ok(await post(A, '/bar/pay/credit-unaudit', { id: tabId, reason: '客人改走对公转账', requestId: rid('un1') }), '店主反审')
  const det2 = ok(await get(A, '/bar/pay/credit-detail', { id: tabId }), '查反审后详情')
  assert.equal(det2.tab.stageCode, 'pending_audit')
  assert.equal(det2.tab.unauditReason, '客人改走对公转账')

  // 第 4 步：反审后撤销原路退回（待审核 → 未回款）
  ok(await post(cashier, '/bar/pay/credit-repay-revoke', { id: tabId, reason: '原路退回现金重收', requestId: rid('rv1') }), '撤销回款原路退回')
  const det3 = ok(await get(A, '/bar/pay/credit-detail', { id: tabId }), '查撤销后详情')
  assert.equal(det3.tab.stageCode, 'unpaid')
  assert.equal(det3.tab.repaidAmount, 0)
  assert.equal(det3.tab.repaidPayMethodName, null)
  assert.equal(det3.logs.length, 4, '应完整保留 4 条审计流水（回款/审核/反审/撤销）')
  assert.equal(det3.logs[0].action, 4)

  // 撤销后王总在途额度对称恢复为 10000，且三大财务指标依旧 0 波动
  const cap3 = ok(await get(A, '/bar/pay/credit-eligible-staff'), '查额度3').find((s) => s.userId === wang.userId)
  assert.equal(cap3.creditInFlight, 10000, '撤销回款后应恢复挂账员工在途额度')
  assert.equal(await pulseRev(), rev0 + 3600)
  assert.equal(await shiftCash(), cash0 + 3600)
  assert.equal(await bossPerfSum(), perf0 + 13600)

  // 第 5 步：重新选择【自定义支付方式：对公转账】再次回款并审核
  ok(await post(cashier, '/bar/pay/credit-repay', { id: tabId, method: 90, payMethodId: customPmId, requestId: rid('rep2') }), '改用对公转账重新回款')
  ok(await post(A, '/bar/pay/credit-audit', { id: tabId, requestId: rid('aud3') }), '再次审核通过')
  const det4 = ok(await get(A, '/bar/pay/credit-detail', { id: tabId }), '查重回款后详情')
  assert.equal(det4.tab.stageCode, 'audited')
  assert.equal(det4.tab.repaidPayMethodName, '对公转账')
  assert.equal(det4.tab.repaidAmount, 10000)
  assert.equal(det4.logs.length, 6)
})

test('2) #18 4维筛选（时间/签单人/桌台/回款方式）+ 顶部统计 + 金额遮罩与双店跨租户隔离', async () => {
  const t2 = nextTable()
  const o2 = await openAndOrder(cashier, t2, 1) // ¥68
  const tab2 = ok(await post(cashier, '/bar/pay/credit-sign', {
    orderId: o2, creditStaffUserId: cashier.userId, note: '第二笔未回', clearTable: true, requestId: rid('cs2'),
  }), '签单2')

  // 按签单人筛选
  const byCashier = ok(await get(A, '/bar/pay/credit-status', { creditStaffId: cashier.userId }), '按签单人筛')
  assert.equal(byCashier.list.length, 1)
  assert.equal(byCashier.list[0].id, tab2)
  assert.equal(byCashier.summary.unpaidAmount, 6800)

  // 按桌台筛选
  const byTbl = ok(await get(A, '/bar/pay/credit-status', { tableNo: t2.no }), '按桌台筛')
  assert.equal(byTbl.list.length, 1)
  assert.equal(byTbl.list[0].tableNo, t2.no)

  // 按回款方式筛选（对公转账 vs 未回款）
  const byCustom = ok(await get(A, '/bar/pay/credit-status', { payMethodKey: 'pm:' + customPmId }), '按对公转账筛')
  assert.equal(byCustom.list.length, 1)
  assert.equal(byCustom.list[0].repaidPayMethodName, '对公转账')
  assert.equal(byCustom.summary.auditedAmount, 10000)

  const byUnpaid = ok(await get(A, '/bar/pay/credit-status', { payMethodKey: 'unpaid' }), '按未回款筛')
  assert.ok(byUnpaid.list.some((x) => x.id === tab2) && byUnpaid.list.every((x) => x.stageCode === 'unpaid'))

  // 按时间筛选（未来日期应返回 0 条）
  const byFuture = ok(await get(A, '/bar/pay/credit-status', { fromDate: '2099-01-01', toDate: '2099-01-31' }), '未来日期筛')
  assert.equal(byFuture.list.length, 0)
  assert.equal(byFuture.summary.totalAmount, 0)

  // 金额遮罩员工（hideOrderAmount=true）：统计/卡片/详情金额全部脱敏归 0
  const maskedStatus = ok(await get(maskedViewer, '/bar/pay/credit-status', {}), '遮罩员查列表')
  assert.equal(maskedStatus.amountMasked, true)
  assert.equal(maskedStatus.summary.totalAmount, 0)
  assert.ok(maskedStatus.list.every((x) => x.amount === 0 && x.repaidAmount === 0))
  const maskedDet = ok(await get(maskedViewer, '/bar/pay/credit-detail', { id: tab2 }), '遮罩员查详情')
  assert.equal(maskedDet.amountMasked, true)
  assert.equal(maskedDet.tab.amount, 0)
  assert.equal(maskedDet.order.totalAmount, 0)

  // 双店隔离：B 店看不到也改不了 A 店挂账
  const bList = ok(await get(B, '/bar/pay/credit-status', {}), 'B店查挂账')
  assert.equal(bList.list.length, 0)
  fail(await get(B, '/bar/pay/credit-detail', { id: tab2 }), 'B店禁看A店挂账详情')
  fail(await post(B, '/bar/pay/credit-audit', { id: tab2, requestId: rid('ba') }), 'B店禁审A店挂账')
})

test('3) #18 线上微信通道挂账回款（biz_scene=4）→ 回调待审核 → 审核 → 反审 → 通道原路退款撤销 → 重回款', async () => {
  const rev0 = await pulseRev()
  const cash0 = await shiftCash()
  const perf0 = await bossPerfSum()

  const t3 = nextTable()
  const o3 = await openAndOrder(wang, t3, 1) // ¥68
  const tab3 = ok(await post(wang, '/bar/pay/credit-sign', {
    orderId: o3, creditStaffUserId: wang.userId, note: '通道回款测试', clearTable: true, requestId: rid('cs3'),
  }), '签单3')

  assert.equal(await bossPerfSum(), perf0 + 6800, '签单3当日计业绩6800')
  const chOrder = ok(await post(cashier, '/bar/pay/credit-repay-channel', {
    id: tab3, method: WX, requestId: rid('crc1'),
  }), '创建线上通道挂账回款码')
  assert.ok(chOrder.payNo && chOrder.amount === 6800)

  // 触发模拟微信通道到账回调
  const cb = await notifyMock({
    payNo: chOrder.payNo, channelTradeNo: 'T_CR_WX_01', amount: 6800, status: 'SUCCESS', method: WX,
  })
  assert.equal(cb.status, 200, '通道回调应返回200: ' + cb.text)

  const detAfterPay = ok(await get(A, '/bar/pay/credit-detail', { id: tab3 }), '查通道到账后详情')
  assert.equal(detAfterPay.tab.stageCode, 'pending_audit')
  assert.equal(detAfterPay.tab.channelRepay, true)
  assert.equal(detAfterPay.tab.repaidAmount, 6800)
  // 铁律：线上通道回款同样不进当日营业实收、不进盲盘现金、不改签单当日业绩
  assert.equal(await pulseRev(), rev0, '线上通道挂账回款绝不进入当日营业实收')
  assert.equal(await shiftCash(), cash0, '线上通道挂账回款绝不进入交班现金')
  assert.equal(await bossPerfSum(), perf0 + 6800, '线上通道挂账回款不重算业绩')

  // 审核 → 反审 → 撤销触发线上通道原路退款
  ok(await post(A, '/bar/pay/credit-audit', { id: tab3, requestId: rid('cra1') }), '审核通道回款')
  ok(await post(A, '/bar/pay/credit-unaudit', { id: tab3, reason: '通道回款反审', requestId: rid('cru1') }), '反审通道回款')
  ok(await post(A, '/bar/pay/credit-repay-revoke', { id: tab3, reason: '通道原路退回重收', requestId: rid('crr1') }), '通道原路退回撤销')

  const detAfterRevoke = ok(await get(A, '/bar/pay/credit-detail', { id: tab3 }), '查通道退回后详情')
  assert.equal(detAfterRevoke.tab.stageCode, 'unpaid')
  assert.ok(detAfterRevoke.logs[0].refundChannelTxnNo, '撤销流水必须留痕通道退款流水号 refundChannelTxnNo')

  // 核查 bar_pay_channel_txn 中已记录 REFUND_RECORDED(12)
  const refRows = sql(`SELECT status, amount FROM bar_pay_channel_txn WHERE tenant_id = ${A.tenantId} AND pay_txn_no = '${chOrder.payNo}' AND kind = 2`)
  assert.ok(refRows.length === 1 && refRows[0].includes('12') && refRows[0].includes('6800'), '通道表必须记录 REFUND_RECORDED(12): ' + JSON.stringify(refRows))

  // 原路退回后可再次用现金回款并审核
  ok(await post(cashier, '/bar/pay/credit-repay', { id: tab3, method: CASH, requestId: rid('crre') }), '退回后改现金回款')
  ok(await post(A, '/bar/pay/credit-audit', { id: tab3, requestId: rid('cra2') }), '改现金后审核通过')
})

test('4) #12 商品三合一导入（标准商品库勾选导入 + Excel模板/预览/提交 + AI导入 + goods权限与双店隔离）', async () => {
  // 4.1 标准商品库：普通无权服务员拦截，goods 模块专员放行
  fail(await get(waiter, '/bar/product/standard-catalog'), '无goods权限员工禁止访问标准库')
  const catResp = ok(await get(goodsStaff, '/bar/product/standard-catalog'), 'goods专员读取标准商品库')
  assert.ok(catResp.categories.length >= 6 && catResp.totalCount >= 40, '内置标准库应含完整酒吧分类与商品')
  const allStd = catResp.categories.flatMap((c) => c.items)
  const gtStd = allStd.find((x) => x.name === '金汤力')
  const budStd = allStd.find((x) => x.name === '百威铝瓶')
  const macStd = allStd.find((x) => x.name === '麦卡伦12年双桶')
  assert.ok(gtStd && gtStd.existsInShop === true, '店内已有的「金汤力」必须自动标 existsInShop=true')
  assert.ok(budStd && budStd.existsInShop === false && macStd && macStd.existsInShop === false)

  // 勾选 2 款新商品（含自定义改价）+ 1 款店内已有同名商品 -> 导入 2 跳过 1
  const impRes = ok(await post(goodsStaff, '/bar/product/standard-catalog/import', {
    items: [
      { code: budStd.code, priceFen: 5500 },
      { code: macStd.code, priceFen: 148000 },
      { code: gtStd.code, priceFen: 6800 },
    ],
  }), '商品库勾选导入')
  assert.equal(impRes.createdProducts, 2)
  assert.equal(impRes.skippedDuplicates, 1)
  assert.ok(impRes.createdCategories >= 2)

  // 校验改价生效 + 重新读取标准库已标注 existsInShop=true + B 店不受影响
  const pageA = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '查A店商品')
  const budRow = pageA.list.find((x) => x.name === '百威铝瓶')
  assert.ok(budRow && budRow.price === 5500, '商品库改价5500分应精确落库')
  const catResp2 = ok(await get(goodsStaff, '/bar/product/standard-catalog'), '重查A店标准库')
  assert.equal(catResp2.categories.flatMap((c) => c.items).find((x) => x.code === budStd.code).existsInShop, true)
  const catRespB = ok(await get(B, '/bar/product/standard-catalog'), '查B店标准库')
  assert.equal(catRespB.categories.flatMap((c) => c.items).find((x) => x.code === budStd.code).existsInShop, false, '双店标准库存在标记必须严格隔离')

  // 4.2 Excel 模板下载 + 上传预览 + 幂等提交（goods 专员也可操作）
  const tplRes = await fetch(BASE + '/bar/excel/menu/template', {
    headers: { Authorization: 'Bearer ' + goodsStaff.token, 'tenant-id': String(A.tenantId) },
  })
  assert.equal(tplRes.status, 200, '下载酒单Excel模板应返回200')
  const tplBuf = Buffer.from(await tplRes.arrayBuffer())
  assert.equal(tplBuf[0], 0x50)
  assert.equal(tplBuf[1], 0x4b, 'Excel模板必须是合法 .xlsx ZIP 二进制')

  const fd = new FormData()
  fd.append('file', new Blob([tplBuf], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }), 'menu-template.xlsx')
  const preHttp = await fetch(BASE + '/bar/excel/menu/preview', {
    method: 'POST',
    headers: { Authorization: 'Bearer ' + goodsStaff.token, 'tenant-id': String(A.tenantId) },
    body: fd,
  })
  const preJson = await preHttp.json()
  assert.equal(preJson.code, 0, 'Excel预览应成功: ' + JSON.stringify(preJson))
  assert.equal(preJson.data.errorCount, 0)
  assert.ok(preJson.data.totalRows >= 3)
  // 麦卡伦12年双桶 刚从标准库导过，Excel 预览应自动标 SKIP，百威冰啤(2规格)标 VALID
  const validRows = preJson.data.rows.filter((r) => r.status === 'VALID').map((r) => r.data)
  assert.ok(validRows.length >= 2)
  const xlRid = rid('xlm')
  const xlCommit = ok(await post(goodsStaff, '/bar/excel/menu/commit', { requestId: xlRid, rows: validRows }), 'Excel提交导入')
  assert.ok(xlCommit.importedCount >= 1)
  const xlReplay = ok(await post(goodsStaff, '/bar/excel/menu/commit', { requestId: xlRid, rows: validRows }), 'Excel幂等重放')
  assert.equal(xlReplay.idempotentReplay, true)

  // 4.3 AI 文字/拍照预览与确认导入（goods 专员放行，普通服务员拦截）
  fail(await post(waiter, '/bar/onboarding/menu-preview', { rawText: '特调 88' }), '普通服务员禁调AI导入')
  const aiPre = ok(await post(goodsStaff, '/bar/onboarding/menu-preview', { rawText: '【特调】\n午夜蓝调 98\n金汤力 68' }), 'AI预览')
  assert.ok(aiPre.items.length >= 2)
  const aiConf = ok(await post(goodsStaff, '/bar/onboarding/menu-confirm', {
    items: aiPre.items.map((it) => ({ categoryName: it.categoryName, name: it.name, priceFen: it.priceFen, canStore: it.canStore })),
  }), 'AI确认导入')
  assert.equal(aiConf.createdProducts, 1, '新增午夜蓝调 1 款，跳过同名金汤力')
  assert.equal(aiConf.skippedDuplicates, 1)
})

test('5) #18 原位全退冲回含未回款签单（现金+签单混结）：签单业绩精准归零且不双扣现金退款', async () => {
  const rev0 = await pulseRev()
  const perf0 = await bossPerfSum()
  const t4 = nextTable()
  const o4 = await openAndOrder(wang, t4, 2) // ¥136
  ok(await post(wang, '/bar/pay/pay', { orderId: o4, method: CASH, amount: 3600, requestId: rid('p4') }), '先收36现金')
  const tab4 = ok(await post(wang, '/bar/pay/credit-sign', {
    orderId: o4, creditStaffUserId: wang.userId, note: '待全退签单', clearTable: true, requestId: rid('cs4'),
  }), '签单100')
  assert.equal(await pulseRev(), rev0 + 3600)
  assert.equal(await bossPerfSum(), perf0 + 13600)

  const refunded = ok(await post(A, '/bar/pay/refund-all', { orderId: o4, reason: '测试全退作废签单', requestId: rid('ra4') }), '原位全退')
  assert.equal(refunded, 3600, '只退真实收到的3600现金')
  assert.equal(await pulseRev(), rev0, '全退后看板实收归零回基线')
  assert.equal(await bossPerfSum(), perf0, '全退作废签单后当日业绩必须精准归零（绝不残留10000也不双扣成-3600）')
  const st = ok(await get(A, '/bar/pay/credit-status', {}), '查挂账状况')
  assert.ok(!st.list.some((x) => x.id === tab4), '作废签单不得出现在挂账状况列表')
})

test('6) 前端静态契约：分包路由、跳转入口、改名「挂账状况」与禁用标签门禁', async () => {
  const root = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..')
  const pagesJson = readFileSync(resolve(root, '代码/app/src/pages.json'), 'utf8')
  assert.ok(pagesJson.includes('menu-import/index'), 'pages.json 必须注册 sub-shop/menu-import/index')
  assert.ok(pagesJson.includes('credit/index'), 'pages.json 必须注册 sub-report/credit/index')

  const shopMenu = readFileSync(resolve(root, '代码/app/src/sub-shop/views/ShopMenuView.vue'), 'utf8')
  assert.ok(shopMenu.includes('/sub-shop/menu-import/index'), 'ShopMenuView AI导入必须跳新聚合页')

  const bossLogic = readFileSync(resolve(root, '代码/app/src/v62/logic/boss.ts'), 'utf8')
  assert.ok(bossLogic.includes('/sub-report/credit/index'), 'openCreditTabsModal live模式必须跳独立挂账状况页')

  // v1.7.0 #7 已移除工作台老板账本卡片，挂账状况入口统一收口在工作台目录 registry.ts
  const wbReg = readFileSync(resolve(root, '代码/app/src/v62/workbench/registry.ts'), 'utf8')
  assert.ok(wbReg.includes("id: 'credit_tabs'") && wbReg.includes("name: '挂账状况'"), '工作台目录入口必须保持命名为「挂账状况」')

  for (const rel of ['代码/app/src/sub-report/credit/index.vue', '代码/app/src/sub-shop/menu-import/index.vue']) {
    const src = readFileSync(resolve(root, rel), 'utf8')
    assert.ok(!src.includes('<svg') && !src.includes('<Transition') && !src.includes('uni.showModal'),
      `${rel} 严禁包含 <svg>、<Transition> 或 uni.showModal`)
  }
  const creditSrc = readFileSync(resolve(root, '代码/app/src/sub-report/credit/index.vue'), 'utf8')
  assert.ok(creditSrc.includes('qrcode-generator') && creditSrc.includes('#FFFFFF') && creditSrc.includes('cs-qr-white'),
    '挂账状况页线上通道收款码必须生成纯白底二维码')
  assert.ok(creditSrc.includes('isMoneyMasked') && creditSrc.includes('accessDenied') && creditSrc.includes('view.ownOrPhone'),
    '挂账状况页必须接入公用平板锁屏守卫与本机金额隐私开关')
  assert.ok(!creditSrc.includes('detail.order.payments.map('), '挂账状况页模板禁止 WXML 箭头函数 map 表达式')
  const miSrc = readFileSync(resolve(root, '代码/app/src/sub-shop/menu-import/index.vue'), 'utf8')
  assert.ok(miSrc.includes('toggleAllAiItems') && miSrc.includes('accessDenied') && miSrc.includes('downloadMenuExcelTemplateMp'),
    '商品三合一导入页必须包含 toggleAllAiItems、goods 权限门禁与小程序安全下载')
})

// 构造最小合法 ZIP 工具（供 UTF-16LE XXE 负向安全测试）
function buildMinimalZip(entries) {
  const crcTable = new Uint32Array(256)
  for (let i = 0; i < 256; i++) {
    let c = i
    for (let k = 0; k < 8; k++) c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1)
    crcTable[i] = c >>> 0
  }
  const crc32 = (buf) => {
    let c = 0xffffffff
    for (const b of buf) c = crcTable[(c ^ b) & 0xff] ^ (c >>> 8)
    return (c ^ 0xffffffff) >>> 0
  }
  const locals = []
  const centrals = []
  let offset = 0
  for (const { name, data } of entries) {
    const nb = Buffer.from(name, 'utf8')
    const crc = crc32(data)
    const lh = Buffer.alloc(30)
    lh.writeUInt32LE(0x04034b50, 0)
    lh.writeUInt16LE(20, 4)
    lh.writeUInt32LE(crc, 14)
    lh.writeUInt32LE(data.length, 18)
    lh.writeUInt32LE(data.length, 22)
    lh.writeUInt16LE(nb.length, 26)
    locals.push(lh, nb, data)
    const ch = Buffer.alloc(46)
    ch.writeUInt32LE(0x02014b50, 0)
    ch.writeUInt16LE(20, 4)
    ch.writeUInt16LE(20, 6)
    ch.writeUInt32LE(crc, 16)
    ch.writeUInt32LE(data.length, 20)
    ch.writeUInt32LE(data.length, 24)
    ch.writeUInt16LE(nb.length, 28)
    ch.writeUInt32LE(offset, 42)
    centrals.push(ch, nb)
    offset += lh.length + nb.length + data.length
  }
  const cd = Buffer.concat(centrals)
  const eocd = Buffer.alloc(22)
  eocd.writeUInt32LE(0x06054b50, 0)
  eocd.writeUInt16LE(entries.length, 8)
  eocd.writeUInt16LE(entries.length, 10)
  eocd.writeUInt32LE(cd.length, 12)
  eocd.writeUInt32LE(offset, 16)
  return Buffer.concat([...locals, cd, eocd])
}

test('7) L3 双盲审安全回归：混合通道+已回款全退0出款拦截 / 缺失流水fail-closed / EOD阻断 / 统计不归零 / 白名单与XXE防护', async () => {
  const PAY_CHANNEL_REFUND_FAILED = 1100047012
  const INPLACE_METHOD_INVALID = 1100031002
  const EXCEL_FILE_INVALID = 1100057010

  // 7.1 P0-1 + P1-2 + P1-5：真通道微信实付 + 已回款挂账混合单 -> closed-list 禁用按钮；refund-all / refund / change-method 均拦截且 0 通道退款！
  const t5 = nextTable()
  const o5 = await openAndOrder(wang, t5, 2) // ¥136
  const payId5 = ok(await post(wang, '/bar/pay/pay', { orderId: o5, method: WX, amount: 3600, requestId: rid('p5wx') }), '开通道扫码待付36')
  const chOrd5 = ok(await post(wang, '/bar/pay/channel-order', { id: payId5 }), '下通道支付单')
  const cb5 = await notifyMock({ payNo: chOrd5.payNo, channelTradeNo: 'T_MIX_WX_05', amount: 3600, status: 'SUCCESS', method: WX })
  assert.equal(cb5.status, 200)
  const tab5 = ok(await post(wang, '/bar/pay/credit-sign', {
    orderId: o5, creditStaffUserId: wang.userId, note: '通道+挂账混结', clearTable: true, requestId: rid('cs5'),
  }), '混结签单100')
  ok(await post(cashier, '/bar/pay/credit-repay', { id: tab5, method: CASH, requestId: rid('rep5') }), '挂账现金回款')

  const closedList = ok(await get(A, '/bar/order/closed-list', {}), '查已结列表')
  const row5 = closedList.find((x) => x.id === o5 && x.kind === 'settle')
  assert.ok(row5, '混结单应在已结列表中')
  assert.equal(row5.canRefundAll, false, 'P0-1：含已回款挂账单 closed-list 必须置 canRefundAll=false')
  assert.equal(row5.canReopenTable, false, 'P0-1：含已回款挂账单 closed-list 必须置 canReopenTable=false')
  assert.ok(String(row5.refundBlockReason || '').includes('挂账已回款'))

  fail(await post(A, '/bar/pay/refund-all', { orderId: o5, reason: '混结强退', requestId: rid('ra5') }),
    'P0-1：混结通道+已回款挂账整单退款必拦', CREDIT_REPAID_ORDER_LOCKED)
  fail(await post(A, '/bar/pay/refund', { paymentId: payId5, amount: 3600, reason: '单笔强退', requestId: rid('r5s') }),
    'P1-2：含已回款挂账单单笔退款必拦', CREDIT_REPAID_ORDER_LOCKED)
  // 关键验证：bar_pay_channel_txn 中针对该笔通道收款 0 条退款流水（绝未先退真钱后回滚！）
  const badChRef = sql(`SELECT id FROM bar_pay_channel_txn WHERE tenant_id = ${A.tenantId} AND pay_txn_no = '${chOrd5.payNo}' AND kind = 2`)
  assert.equal(badChRef.length, 0, 'P0-1铁律：拦截时严禁触碰外部支付通道产生退款流水')

  // P1-5：现金+已回款挂账混结单禁止 change-method；reopen-candidates 排除含已回款挂账单
  const t6 = nextTable()
  const o6 = await openAndOrder(wang, t6, 2)
  const payId6 = ok(await post(wang, '/bar/pay/pay', { orderId: o6, method: CASH, amount: 3600, requestId: rid('p6c') }), '收36现金')
  const tab6 = ok(await post(wang, '/bar/pay/credit-sign', {
    orderId: o6, creditStaffUserId: wang.userId, note: '改方式测试', clearTable: true, requestId: rid('cs6'),
  }), '签单6')
  ok(await post(cashier, '/bar/pay/credit-repay', { id: tab6, method: CASH, requestId: rid('rep6') }), '挂账6回款')
  fail(await post(A, '/bar/pay/change-method', { paymentId: payId6, method: 90, payMethodId: customPmId, requestId: rid('cm6') }),
    'P1-5：含已回款挂账混结单禁止原位改支付方式', INPLACE_METHOD_INVALID)
  const cands = ok(await get(A, '/bar/order/reopen-candidates', { tableId: t6.id }), '查复台候选')
  assert.ok(!cands.some((x) => x.id === o6), 'P1-5：reopen-candidates 必须排除含已回款挂账订单')

  // 7.2 P0-2：缺失原通道支付流水时 revokeRepay 必须 fail-closed（绝不静默恢复未回款）且自动解冻
  const t7 = nextTable()
  const o7 = await openAndOrder(wang, t7, 1) // ¥68
  const tab7 = ok(await post(wang, '/bar/pay/credit-sign', {
    orderId: o7, creditStaffUserId: wang.userId, note: '空票据fail-closed测试', clearTable: true, requestId: rid('cs7'),
  }), '签单7')
  ok(await post(cashier, '/bar/pay/credit-repay', { id: tab7, method: CASH, requestId: rid('rep7') }), '回款7')
  // 模拟脏数据：强写一个不存在的 repaid_channel_txn_no
  sql(`UPDATE bar_credit_tab SET repaid_channel_txn_no = 'P_MISSING_TXN_999' WHERE tenant_id = ${A.tenantId} AND id = ${tab7}`)
  fail(await post(cashier, '/bar/pay/credit-repay-revoke', { id: tab7, reason: '测试缺失流水', requestId: rid('rv7m') }),
    'P0-2：原线上回款流水缺失时必须 fail-closed 拒退', PAY_CHANNEL_REFUND_FAILED)
  const det7 = ok(await get(A, '/bar/pay/credit-detail', { id: tab7 }), '查tab7状态')
  assert.equal(det7.tab.stageCode, 'pending_audit', 'P0-2：fail-closed 后挂账必须仍为已回款待审核，绝不可静默变未回款')
  assert.equal(det7.tab.repayRevokeProcessing, false, 'P0-2：确定性失败后必须自动解冻 repayRevokeProcessing')
  // 清理脏标记以不影响后续
  sql(`UPDATE bar_credit_tab SET repaid_channel_txn_no = NULL WHERE tenant_id = ${A.tenantId} AND id = ${tab7}`)

  // 7.3 P1-1：BIZ_CREDIT_REPAY=4 在途回款码阻断日结体检，且支持主动 syncOrClosePendingTopup 解除
  const t8 = nextTable()
  const o8 = await openAndOrder(wang, t8, 1)
  const tab8 = ok(await post(wang, '/bar/pay/credit-sign', {
    orderId: o8, creditStaffUserId: wang.userId, note: 'EOD在途码测试', clearTable: true, requestId: rid('cs8'),
  }), '签单8')
  const pendCh = ok(await post(cashier, '/bar/pay/credit-repay-channel', { id: tab8, method: WX, requestId: rid('crpend') }), '出在途回款码')
  const eod = ok(await get(A, '/bar/shift/eod-check', {}), '查日结体检')
  const hitPend = (eod.pendingTopups || []).find((x) => x.txnNo === pendCh.payNo)
  assert.ok(hitPend && String(hitPend.statusText || '').includes('挂账线上回款'), 'P1-1：日结体检必须拦住 BIZ_CREDIT_REPAY 在途码')
  assert.equal(eod.canDailyClose, false)
  // 清理挂起在途码
  ok(await post(A, '/bar/pay/topup-channel-close', { txnId: hitPend.id }), '关掉在途挂账回款码')

  // P1-1：核查 BarPayChannelTxnMapper 含 biz_scene=4 通道净额（用新的一笔真实通道回款不撤销来核验防跳码分子纳入 biz_scene=4）
  const chOrd8 = ok(await post(cashier, '/bar/pay/credit-repay-channel', { id: tab8, method: WX, requestId: rid('cr8ok') }), '出通道回款码8')
  const cb8 = await notifyMock({ payNo: chOrd8.payNo, channelTradeNo: 'T_CR_WX_08', amount: 6800, status: 'SUCCESS', method: WX })
  assert.equal(cb8.status, 200)
  const ratioRes = ok(await get(ctx.root, '/bar/pay/platform/channel-ratio', { days: 1, tenantId: A.tenantId, includeMock: true }), '查平台通道占比含mock')
  const shopRow = Array.isArray(ratioRes) ? ratioRes.find((x) => Number(x.tenantId) === Number(A.tenantId))
    : (ratioRes && ratioRes.shops ? ratioRes.shops.find((x) => Number(x.tenantId) === Number(A.tenantId)) : null)
  if (shopRow && shopRow.channelNetFen != null) {
    assert.ok(shopRow.channelNetFen >= 3600 + 6800, `P1-1：通道净实收(${shopRow.channelNetFen})必须同时计入订单通道款(3600)与挂账通道回款(6800)`)
  }

  // 7.4 P1-7：credit-status 按 statusFilter 筛选时，顶部 summary 仍保留全阶段汇总
  const stFiltered = ok(await get(A, '/bar/pay/credit-status', { statusFilter: 'unpaid' }), '仅筛未回款')
  assert.ok(stFiltered.list.every((x) => x.stageCode === 'unpaid'), '列表仅含未回款')
  assert.ok(stFiltered.summary.auditedAmount >= 10000, 'P1-7：切换 statusFilter=unpaid 时顶部 summary.auditedAmount 不得归零')
  assert.ok(stFiltered.summary.pendingAuditAmount >= 10000, 'P1-7：顶部 summary.pendingAuditAmount 同样保留')

  // 7.5 P1-3 + P1-4 + P2-3：显式白名单不含 goods 的 canAdmin 员工禁调 Excel 导表与标准库；普通 goods 员工不可见进价；分类名大小写不敏感不冲突
  const noGoodsAdmin = await addStaff(A, '无商品权管理岗', {
    canAdmin: true,
    extPerms: { workbenchModules: ['soldout'] },
  })
  const stdDenied = fail(await get(noGoodsAdmin, '/bar/product/standard-catalog'), '显式白名单不含goods禁读标准库')
  assert.ok([403, PERM_DENIED].includes(stdDenied.code), `应返回403或PERM_DENIED，实得 ${stdDenied.code}`)
  fail(await post(noGoodsAdmin, '/bar/excel/menu/commit', { requestId: rid('ng1'), rows: [] }), 'P1-3：白名单不含goods的canAdmin禁调Excel酒单导入', PERM_DENIED)

  const catForGoods = ok(await get(goodsStaff, '/bar/product/standard-catalog'), 'goods专员读库')
  assert.ok(catForGoods.categories.flatMap((c) => c.items).every((x) => x.costPriceFen == null),
    'P2-3：无进价查看权的 goods 专员不应收到 costPriceFen 明文')

  ok(await post(A, '/bar/category/create', { name: 'craftbeer' }), '建小写分类craftbeer')
  const ciRes = ok(await post(goodsStaff, '/bar/product/standard-catalog/import', {
    items: [{ categoryName: 'CraftBeer', name: '精酿大小写测试IPA', unitName: '瓶', priceFen: 4200 }],
  }), 'P1-4：大小写不同但同名的既有分类不得抛CATEGORY_NAME_DUPLICATE')
  assert.equal(ciRes.createdProducts, 1)
  assert.equal(ciRes.createdCategories, 0, '应复用既有小写分类而非重创建')

  // 7.6 P1-5：BarExcelSecurity 拦截 UTF-16LE 编码 <!DOCTYPE XXE 恶意 .xlsx
  const xxeXml = Buffer.concat([
    Buffer.from([0xff, 0xfe]),
    Buffer.from('<?xml version="1.0" encoding="UTF-16LE"?><!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><workbook/>', 'utf16le'),
  ])
  const xxeZip = buildMinimalZip([{ name: 'xl/workbook.xml', data: xxeXml }])
  const fdXxe = new FormData()
  fdXxe.append('file', new Blob([xxeZip], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }), 'xxe-utf16.xlsx')
  const xxeResp = await fetch(BASE + '/bar/excel/menu/preview', {
    method: 'POST',
    headers: { Authorization: 'Bearer ' + goodsStaff.token, 'tenant-id': String(A.tenantId) },
    body: fdXxe,
  })
  const xxeJson = await xxeResp.json()
  assert.equal(xxeJson.code, EXCEL_FILE_INVALID, 'P1-5：UTF-16LE <!DOCTYPE 恶意 xlsx 必须被 BarExcelSecurity 拦截: ' + JSON.stringify(xxeJson))
})
