// v1.6.0 Slice 3 全量端到端 + 资金/库存/业绩/权限安全红线回归测试
// #16 订单营业日筛选（默认当前营业日）+ 日结统一生成库存单据参数开关（含销售/反结/存取酒/回收）
// #17 历史营业日禁反结账/禁整单退款 + 点击订单修改营销和下单人实时联动业绩与提成
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { call, createShops, addStaff, setModules, rid, sql } from './lib.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const APP_SRC = path.resolve(__dirname, '../app/src')

const CASH = 3
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, p, body) => call('POST', p, { ...who, body })
const put = (who, p, body) => call('PUT', p, { ...who, body })
const get = (who, p, query) => call('GET', p, { ...who, query })

let ctx, A, B
const tablesA = []
let catWhisky, prodWhisky
let mkt1, mkt2, waiter1, waiter2, normalStaff
let histDay1, histOrderNormal, histOrderCredit, histTakeLogWineId

const nextTable = () => {
  const t = tablesA.shift()
  assert.ok(t, 'A 店测试桌台不够用')
  return t
}

async function openTable(who, tbl, extra = {}) {
  return ok(await post(who, '/bar/order/open', { tableId: tbl.id, guests: 2, requestId: rid('op'), ...extra }), `开台 ${tbl.no}`)
}

async function getWhiskyQty(who = A) {
  const ov = ok(await get(who, '/bar/stock/overview'), '查库存总览')
  const row = (ov.items || []).find((x) => x.productId === prodWhisky)
  return row ? Number(row.qty) : 0
}

function shiftDate(ymd, delta) {
  const [y, m, d] = ymd.split('-').map(Number)
  const dt = new Date(Date.UTC(y, m - 1, d + delta))
  const p = (n) => String(n).padStart(2, '0')
  return `${dt.getUTCFullYear()}-${p(dt.getUTCMonth() + 1)}-${p(dt.getUTCDate())}`
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'v160Slice3')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'perf', 'member', 'promo'], true)
  await setModules(ctx.root, B, ['wine', 'perf'], true)
  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: 'v160s3测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 30,
  }), '调A店账号上限')

  const areaA = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const idsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'S', start: 1, count: 16, seats: 4 }), '建桌台')
  const rowsA = ok(await get(A, '/bar/table/list'), '查桌台')
  for (const id of idsA) {
    const r = rowsA.find((x) => x.id === id)
    tablesA.push({ id, no: r.no || r.tableNo })
  }

  catWhisky = ok(await post(A, '/bar/category/create', { name: '威士忌', sort: 10 }), '建分类')
  prodWhisky = ok(await post(A, '/bar/product/create', {
    categoryId: catWhisky, name: '山崎12年', price: 10000, unitName: '支',
    manageStock: true, storagePolicy: 1, recycleCommFen: 500, commissionable: true, countOrderPerf: true,
  }), '建山崎威士忌(管控库存+可存酒+回收提成)')

  // 初始化提成规则：全店 10%（1000 bp）+ 服务员阶梯（>=0 5%）
  ok(await post(A, '/bar/perf/rule-save', {
    rateBp: 1000,
    topupRateBp: 0,
    waiterTiers: [{ minAmount: 0, maxAmount: null, rateBp: 500 }],
    products: [],
    groupons: [],
  }), '初始化全店提成规则')

  // 创建员工：两位营销、两位下单服务员、一名普通员工（无 canAdmin）
  const posCashierId = ok(await post(A, '/bar/staff/position-create', {
    name: '普通吧员',
    canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    canStoreWineDirect: true,
  }), '建普通吧员岗位')
  mkt1 = await addStaff(A, '营销甲', {}, posCashierId)
  mkt2 = await addStaff(A, '营销乙', {}, posCashierId)
  waiter1 = await addStaff(A, '服务员甲', {}, posCashierId)
  waiter2 = await addStaff(A, '服务员乙', {}, posCashierId)
  normalStaff = await addStaff(A, '普通员工丙', {}, posCashierId)

  // 开通店主挂账签单权（测历史未回款签单禁复台）
  const staffList = ok(await get(A, '/bar/staff/list'), '查员工列表')
  const ownerRow = staffList.find((x) => x.userId === A.userId)
  if (ownerRow) {
    await post(A, '/bar/staff/credit-sign-save', { userId: A.userId, enabled: true, capFen: 1000000 })
  }

  ok(await post(A, '/bar/shop/auto-clear-save', { autoClearAfterPay: false }), '默认关自动清台')

  // 采购入库 100 支山崎作为初始库存基线
  ok(await post(A, '/bar/stock/doc/create', {
    docType: 'CG',
    requestId: rid('cg'),
    approveImmediately: true,
    items: [{ productId: prodWhisky, qty: 100, unitPriceFen: 3000 }],
  }), '初始采购入库100支')
  assert.equal(await getWhiskyQty(), 100)
})

after(async () => {
  await ctx?.cleanup()
})

test('1) 前端静态契约回归：#16 营业日筛选置顶 + 日结生单参数开关 + #17 历史禁退禁反结与改归属弹层', () => {
  const ordersVue = fs.readFileSync(path.join(APP_SRC, 'v62/views/OrdersView.vue'), 'utf8')
  const panelIdx = ordersVue.indexOf('data-qa="orders-filter-panel"')
  const bizIdx = ordersVue.indexOf('data-qa="orders-filter-bizdate"')
  const tblIdx = ordersVue.indexOf('<view class="ord-flbl">桌台</view>')
  assert.ok(panelIdx > 0 && bizIdx > panelIdx && tblIdx > bizIdx, 'OrdersView 营业日筛选必须位于筛选展开最上方（桌台之上）')
  assert.ok(ordersVue.includes('orders-bizdate-picker') && ordersVue.includes('isHistoricalDay'), 'OrdersView 应支持日期选择与历史营业日识别')
  assert.ok(!/<svg[\s>]/i.test(ordersVue) && !/<Transition[\s>]/i.test(ordersVue), 'OrdersView 禁止内联 <svg>/<Transition>')

  const detailVue = fs.readFileSync(path.join(APP_SRC, 'v62/overlays/OrderDetailModal.vue'), 'utf8')
  assert.ok(detailVue.includes('isHistoricalOrder') && detailVue.includes('od-reopen-blocked') && detailVue.includes('od-refund-blocked'),
    'OrderDetailModal 历史营业日订单必须禁反结账与禁整单退款')
  assert.ok(detailVue.includes('od-edit-staff-btn') && detailVue.includes('od-edit-orderedby-btn') && detailVue.includes('od-attr-modal'),
    'OrderDetailModal 必须支持点击修改营销与下单人')
  assert.ok(!/<svg[\s>]/i.test(detailVue) && !/<Transition[\s>]/i.test(detailVue), 'OrderDetailModal 禁止内联 <svg>/<Transition>')

  const settingVue = fs.readFileSync(path.join(APP_SRC, 'sub-manage/shop-setting/index.vue'), 'utf8')
  assert.ok(settingVue.includes('autoStockDocOnDailyClose') && settingVue.includes('ss-auto-stock-eod'),
    '门店设置页必须提供日结自动生成库存单据开关')

  // L3 双盲审前端加固契约：state.orders 与历史 state.histOrders 彻底隔离 + 逻辑层可打开历史详情 + core 根状态声明 + 下单人走 promoterOptions + 刷新业绩缓存
  const liveOrdersTs = fs.readFileSync(path.join(APP_SRC, 'v62/live/orders.ts'), 'utf8')
  const logicOrdersTs = fs.readFileSync(path.join(APP_SRC, 'v62/logic/orders.ts'), 'utf8')
  const coreTs = fs.readFileSync(path.join(APP_SRC, 'v62/core.ts'), 'utf8')
  assert.ok(liveOrdersTs.includes('refreshOrdersForDate') && liveOrdersTs.includes('histOrders') && liveOrdersTs.includes('refreshMore') && liveOrdersTs.includes('refreshBossBooks'),
    'v62/live/orders.ts 必须隔离 state.histOrders 并在改归属后联动刷新 refreshMore / refreshBossBooks')
  assert.ok(logicOrdersTs.includes('histOrders'), 'v62/logic/orders.ts openOrderDetailModal 必须同时检索 state.histOrders')
  assert.ok(coreTs.includes('histOrders: []') && coreTs.includes('histOrdersLoading: false'), 'v62/core.ts 必须预声明 histOrders 响应式根键')
  assert.ok(detailVue.includes('promoterOptions') && detailVue.includes('attrStaffReady') && detailVue.includes('canEditOrderedBy'),
    'OrderDetailModal 改下单人必须读全店 promoterOptions、防员工表未就绪伪造ID并隐藏纯扫码单改入口')
})

test('2) #16 默认关开关不自动生单 + 开开关后营业中/反结退品/存取酒/普通交班均不生单，日结一次性统一幂等汇总生单', async () => {
  // 先校验参数默认关闭（autoStockDocOnDailyClose=false）
  const initFull = ok(await get(A, '/bar/shop-setting/full'), '查默认门店设置')
  assert.equal(initFull.params.autoStockDocOnDailyClose, false, 'autoStockDocOnDailyClose 默认必须关闭')

  // ---------- 阶段 A（D-2）：参数关闭状态下做一轮完整营业 + 日结 -> 0 自动库存单 ----------
  const s0 = ok(await post(A, '/bar/shift/open', { floatAmount: 0 }), '开D-2班次')
  const curShift0 = ok(await get(A, '/bar/shift/current'), '查当前班次')
  const day0 = curShift0.bizDate
  // 把班次与营业日往回拨 2 天，确保连续跑 D-2、D-1、D 三天日结均不触发防超前
  const dayM2 = shiftDate(day0, -2)
  const dayM1 = shiftDate(day0, -1)
  sql(`UPDATE bar_shift SET biz_date = '${dayM2}' WHERE tenant_id = ${A.tenantId} AND id = ${s0}`)

  const t0 = nextTable()
  const o0 = await openTable(A, t0)
  ok(await post(A, '/bar/order/place', { orderId: o0, items: [{ productId: prodWhisky, quantity: 2 }], requestId: rid('p0') }), 'D-2下单2支')
  ok(await post(A, '/bar/pay/pay', { orderId: o0, method: CASH, amount: 20000, clearTable: true, requestId: rid('pay0') }), 'D-2现金结清')
  assert.equal(await getWhiskyQty(), 100, '参数关闭：结账瞬间不生成XS，库存仍100')

  // D-2 执行日结（参数关闭）-> 不自动生成任何库存单
  ok(await post(A, '/bar/shift/eod-close', { expectedShiftId: s0, cashCountedFen: 20000, requestId: rid('eod0') }), 'D-2日结(参数关)')
  assert.equal(await getWhiskyQty(), 100, '参数关闭日结后：库存严守100，不自动生单')
  const xsAfterD0 = ok(await get(A, '/bar/stock/doc/page', { docType: 'XS', pageNo: 1, pageSize: 20 }), '查XS单')
  assert.equal(xsAfterD0.total, 0, '参数关闭日结后 XS 单数必须为 0')

  // ---------- 阶段 B（D-1）：打开总开关 autoStockDocOnDailyClose=true ----------
  ok(await post(A, '/bar/shop-setting/params', { autoStockDocOnDailyClose: true }), '开启日结自动生成库存单据开关')
  const afterOn = ok(await get(A, '/bar/shop-setting/full'), '复查参数开关')
  assert.equal(afterOn.params.autoStockDocOnDailyClose, true)

  const s1 = ok(await post(A, '/bar/shift/open', { floatAmount: 0 }), '开D-1早班')
  sql(`UPDATE bar_shift SET biz_date = '${dayM1}' WHERE tenant_id = ${A.tenantId} AND id = ${s1}`)
  const s1Info = ok(await get(A, '/bar/shift/current'), '查D-1早班营业日')
  assert.equal(s1Info.bizDate, dayM1, 'D-1早班营业日应为 D-1')
  histDay1 = dayM1

  // 1) D-1 订单1（给 #17 留作历史单验证改营销与下单人）：营销=mkt1，下单人=waiter1，买 3 支 -> 结清 -> 反结账退 1 支 -> 重结 2 支（¥200）
  const t1 = nextTable()
  const o1 = await openTable(waiter1, t1, { staffId: mkt1.userId })
  ok(await post(waiter1, '/bar/order/place', { orderId: o1, items: [{ productId: prodWhisky, quantity: 3 }], requestId: rid('p1') }), 'D-1下单3支')
  ok(await post(A, '/bar/pay/pay', { orderId: o1, method: CASH, amount: 30000, clearTable: false, requestId: rid('pay1a') }), 'D-1现金结清3支')
  assert.equal(await getWhiskyQty(), 100, '开开关营业中：结账后不立即扣库存')

  // 当前营业日反结账 + 退品 1 支 + 退多收 ¥100 + 重结（净卖 2 支 ¥200）
  ok(await post(A, '/bar/order/reopen', { orderId: o1 }), 'D-1当日反结账')
  const o1Det = ok(await get(A, '/bar/order/get', { id: o1 }), '查o1明细')
  const o1ItemId = o1Det.batches[0].items[0].id
  ok(await post(A, '/bar/order/void-item', { itemId: o1ItemId, quantity: 1, reason: '少喝1支', requestId: rid('v1') }), '反结账退品1支')
  const o1Pay = ok(await get(A, '/bar/pay/info', { orderId: o1 }), '查o1收款')
  ok(await post(A, '/bar/pay/refund', { paymentId: o1Pay.payments[0].id, amount: 10000, reason: '退1支差价', requestId: rid('rf1') }), '退多收100元')
  ok(await post(A, '/bar/pay/settle', { orderId: o1 }), '重结2支(¥200)')
  ok(await post(A, '/bar/order/clear', { orderId: o1 }), '清台o1')
  histOrderNormal = o1

  // 核心断言：反结账+退品+重结全程 0 张 XS、0 张 TL，库存仍为 100！
  assert.equal(await getWhiskyQty(), 100, '当前营业日反结账退品重结后库存仍为100，绝不立即生单')
  assert.equal(ok(await get(A, '/bar/stock/doc/page', { docType: 'XS', pageNo: 1, pageSize: 20 }), '查XS').total, 0)
  assert.equal(ok(await get(A, '/bar/stock/doc/page', { docType: 'TL', pageNo: 1, pageSize: 20 }), '查TL').total, 0)

  // 2) D-1 订单2（未回款签单 1 支，给 #17 测历史未回款签单禁复台；净销量再 +1）
  const t2 = nextTable()
  const o2 = await openTable(A, t2, { staffId: mkt1.userId })
  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: prodWhisky, quantity: 1 }], requestId: rid('p2') }), 'D-1签单下单1支')
  ok(await post(A, '/bar/pay/credit-sign', { orderId: o2, creditStaffUserId: A.userId, signer: '王总', clearTable: false, requestId: rid('cs2') }), 'D-1挂账留桌')
  ok(await post(A, '/bar/order/clear', { orderId: o2 }), 'v1.7.0 #6：挂账永不自动清台，手动清台后再日结')
  histOrderCredit = o2

  // 3) 存取酒：存 2 支整支山崎 -> 取 1 支整支 -> 再取 1 支整支并当日撤销取酒（净：CJ=+2, QJ=-1, 同日撤取抵消！）
  const stored = ok(await post(A, '/bar/wine/store', {
    productId: prodWhisky, customerName: '张总', customerPhone: '13800138800', remain: 100, count: 2, days: 30, requestId: rid('ws1'),
  }), 'D-1存2支整支')
  const [wId1, wId2] = stored
  histTakeLogWineId = wId1
  assert.equal(await getWhiskyQty(), 100, '存酒瞬间不立即生成CJ')
  ok(await post(A, '/bar/wine/take', { id: wId1, customerPhone: '13800138800', remainAfter: 0, requestId: rid('wt1') }), 'D-1取走第1支整支')
  assert.equal(await getWhiskyQty(), 100, '取酒瞬间不立即生成QJ')
  ok(await post(A, '/bar/wine/take', { id: wId2, customerPhone: '13800138800', remainAfter: 0, requestId: rid('wt2') }), 'D-1取走第2支整支')
  const w2Detail = ok(await get(A, '/bar/wine/get', { id: wId2 }), '查第2支取酒日志')
  const w2TakeLog = (w2Detail.logs || []).find((x) => x.type === 2)
  assert.ok(w2TakeLog, '应找到第2支取酒日志')
  ok(await post(A, '/bar/wine/undo-take', { id: wId2, logId: w2TakeLog.id }), 'D-1当日撤销第2支取酒')
  assert.equal(await getWhiskyQty(), 100, '当日取酒并撤取不立即生成QJ/UQJ')

  // 4) 登记回收 1 支并审核（不手工入库，交由日结统一生 HS）
  const rc = ok(await post(mkt1, '/bar/wine-recycle/submit', {
    tableId: t1.id, tableNo: t1.no, requestId: rid('rc1'),
    items: [{ productId: prodWhisky, qty: 1 }],
  }), '登记回收1支')
  ok(await post(A, '/bar/wine-recycle/approve', { id: rc.id }), '审核通过回收单')

  // 5) 普通交班（早班 close）不是日结 -> 仍不生成任何自动库存单！
  ok(await post(A, '/bar/shift/close', { shiftId: s1, cashCounted: 20000 }), 'D-1早班普通交班')
  assert.equal(await getWhiskyQty(), 100, '普通交班不是日结，严禁提前生成库存单')
  assert.equal(ok(await get(A, '/bar/stock/doc/page', { docType: 'XS', pageNo: 1, pageSize: 20 }), '普通交班后查XS').total, 0)
  assert.equal(ok(await get(A, '/bar/stock/doc/page', { docType: 'CJ', pageNo: 1, pageSize: 20 }), '普通交班后查CJ').total, 0)
  assert.equal(ok(await get(A, '/bar/stock/doc/page', { docType: 'QJ', pageNo: 1, pageSize: 20 }), '普通交班后查QJ').total, 0)

  // 6) 开晚班 S2 再卖 1 支现金结清（全天净销售 = o1(2) + o2签单(1) + o3(1) = 4 支）
  const s2 = ok(await post(A, '/bar/shift/open', { floatAmount: 0 }), '开D-1晚班')
  sql(`UPDATE bar_shift SET biz_date = '${dayM1}' WHERE tenant_id = ${A.tenantId} AND id = ${s2}`)
  const t3 = nextTable()
  const o3 = await openTable(A, t3, { staffId: mkt1.userId })
  ok(await post(A, '/bar/order/place', { orderId: o3, items: [{ productId: prodWhisky, quantity: 1 }], requestId: rid('p3') }), 'D-1晚班下单1支')
  ok(await post(A, '/bar/pay/pay', { orderId: o3, method: CASH, amount: 10000, clearTable: true, requestId: rid('pay3') }), 'D-1晚班现金结清')

  // 7) 执行 D-1 日结（eod-close）-> 一次性统一生成 XS(-4)、CJ(+2)、QJ(-1)、HS(+1)，净变动 -2 -> 库存 = 98！
  const eodRid1 = rid('eod1')
  ok(await post(A, '/bar/shift/eod-close', { expectedShiftId: s2, cashCountedFen: 10000, requestId: eodRid1 }), 'D-1执行日结')
  assert.equal(await getWhiskyQty(), 98, '日结统一汇总：100 - XS(4) + CJ(2) - QJ(1) + HS(1) = 98')

  // 核对各类日结单据 biz_date 与 systemAuto 标识
  const xsList = ok(await get(A, '/bar/stock/doc/page', { docType: 'XS', pageNo: 1, pageSize: 20 }), '查日结XS').list
  const cjList = ok(await get(A, '/bar/stock/doc/page', { docType: 'CJ', pageNo: 1, pageSize: 20 }), '查日结CJ').list
  const qjList = ok(await get(A, '/bar/stock/doc/page', { docType: 'QJ', pageNo: 1, pageSize: 20 }), '查日结QJ').list
  const hsList = ok(await get(A, '/bar/stock/doc/page', { docType: 'HS', pageNo: 1, pageSize: 20 }), '查日结HS').list
  assert.equal(xsList.length, 1)
  assert.equal(xsList[0].bizDate, dayM1)
  assert.equal(xsList[0].items[0].baseQty, 4, '全天净销量必须合并早晚两班+反结退品净额=4')
  assert.equal(xsList[0].systemAuto, true)
  assert.equal(cjList.length, 1)
  assert.equal(cjList[0].items[0].baseQty, 2, '日结CJ=2支')
  assert.equal(qjList.length, 1)
  assert.equal(qjList[0].items[0].baseQty, 1, '日结QJ=1支（同日撤取的第2支自然抵消）')
  assert.equal(hsList.length, 1)
  assert.equal(hsList[0].items[0].baseQty, 1, '日结HS=1支')

  // 系统日结自动单严禁手工反审，手工建单严禁占用 EOD: 前缀
  const unappBlocked = await post(A, '/bar/stock/doc/unapprove', { id: xsList[0].id })
  assert.notEqual(unappBlocked.code, 0, '日结系统自动XS单严禁手工反审')
  const badEodRid = await post(A, '/bar/stock/doc/create', {
    docType: 'TL', requestId: 'EOD:TL:2099-01-01', items: [{ productId: prodWhisky, qty: 1 }],
  })
  assert.notEqual(badEodRid.code, 0, '手工建单严禁占用系统保留前缀 EOD:')

  // 同 rid 幂等重放 eod-close：库存严守 98，单据零重复
  const replay = ok(await post(A, '/bar/shift/eod-close', { expectedShiftId: s2, cashCountedFen: 10000, requestId: eodRid1 }), '幂等重放D-1日结')
  assert.equal(replay.alreadyDone, true)
  assert.equal(await getWhiskyQty(), 98)
})

test('3) #16 跨日撤销取酒于当日日结生成 EOD:UQJ 精确冲回 + 订单营业日筛选 90 天窗口校验', async () => {
  // 当前营业日为 day0（即 D-1 的次日）。验证按 date=histDay1 查询历史订单
  const histRows = ok(await get(A, '/bar/order/closed-list', { date: histDay1 }), '按营业日查D-1历史订单')
  const hitNormal = histRows.find((r) => r.id === histOrderNormal && r.kind === 'settle' && !r.reopened)
  const hitCredit = histRows.find((r) => r.id === histOrderCredit && r.kind === 'settle' && !r.reopened)
  assert.ok(hitNormal, '按营业日筛选应精确查到 D-1 普通已结订单')
  assert.ok(hitCredit, '按营业日筛选应精确查到 D-1 未回款签单订单')
  assert.equal(hitNormal.bizDate, histDay1)
  assert.equal(hitNormal.isCurrentBizDay, false, '历史营业日订单必须标记 isCurrentBizDay=false')
  assert.equal(hitNormal.canReopenTable, false, '历史营业日订单 canReopenTable 必须为 false')
  assert.ok(String(hitNormal.reopenBlockReason || '').includes('历史营业日'))
  assert.equal(hitNormal.canRefundAll, false, '历史营业日订单 canRefundAll 必须为 false')
  assert.ok(String(hitNormal.refundBlockReason || '').includes('历史营业日'))
  assert.equal(hitNormal.canEditAttribution, true, '店主查历史已结单应允许修改营销与下单人')

  // 超出 90 天或未来日期必须被拒
  const tooOld = await get(A, '/bar/order/closed-list', { date: shiftDate(histDay1, -95) })
  assert.notEqual(tooOld.code, 0, '超过 90 天前的营业日筛选必须被拒')
  const futureDay = await get(A, '/bar/order/closed-list', { date: shiftDate(histDay1, 10) })
  assert.notEqual(futureDay.code, 0, '未来营业日筛选必须被拒')
  // 15 天前（突破原 7 天限制，90 天内）应合法放行返回空数组
  const day15 = ok(await get(A, '/bar/order/closed-list', { date: shiftDate(histDay1, -15) }), '15天前营业日合法查询')
  assert.ok(Array.isArray(day15))

  // 跨日撤销 D-1 已产生 EOD:QJ 扣减的那 1 支取酒 -> 撤销瞬间库存仍 98，D 日结后生成 EOD:UQJ (+1) 回到 99！
  const w1Detail = ok(await get(A, '/bar/wine/get', { id: histTakeLogWineId }), '查第1支取酒日志')
  const w1Take = (w1Detail.logs || []).find((x) => x.type === 2 && !x.undone)
  assert.ok(w1Take, '应找到 D-1 的有效取酒日志')
  ok(await post(A, '/bar/wine/undo-take', { id: histTakeLogWineId, logId: w1Take.id }), '跨日撤销D-1取酒')
  assert.equal(await getWhiskyQty(), 98, '跨日撤销取酒瞬间不立即生单，库存仍98')

  // 执行 D 日结 -> 自动生成 EOD:UQJ (+1) -> 库存回到 99
  ok(await post(A, '/bar/shift/eod-close', { requestId: rid('eod2') }), '执行D日结')
  assert.equal(await getWhiskyQty(), 99, 'D日结自动生成跨日撤销取酒冲回单(+1)，库存从98精确回到99')
  const tlDocs = ok(await get(A, '/bar/stock/doc/page', { docType: 'TL', pageNo: 1, pageSize: 20 }), '查TL单').list
  assert.ok(tlDocs.some((d) => String(d.docNo || '').includes('EODUQJ') && d.systemAuto), '应生成系统自动 EODUQJ 冲回单')
})

test('4) #17 历史营业日订单硬拦截：普通已结单与未回款签单均严禁反结账、复台与整单退款', async () => {
  const r1 = await post(A, '/bar/order/reopen', { orderId: histOrderNormal })
  assert.equal(r1.code, 1100059078, '历史普通已结单 /reopen 必须拦截 ORDER_HISTORY_REOPEN_FORBIDDEN(1100059078)')

  const r2 = await post(A, '/bar/order/reopen-table', { orderId: histOrderNormal })
  assert.equal(r2.code, 1100059078, '历史普通已结单 /reopen-table 必须拦截 ORDER_HISTORY_REOPEN_FORBIDDEN(1100059078)')

  const r3 = await post(A, '/bar/pay/refund-all', { orderId: histOrderNormal, reason: '试图退历史单', requestId: rid('rfh1') })
  assert.equal(r3.code, 1100059079, '历史普通已结单 /refund-all 必须拦截 ORDER_HISTORY_REFUND_FORBIDDEN(1100059079)')

  const r4 = await post(A, '/bar/order/reopen-table', { orderId: histOrderCredit })
  assert.equal(r4.code, 1100059078, '历史未回款签单 /reopen-table 必须同样拦截 ORDER_HISTORY_REOPEN_FORBIDDEN(1100059078)')

  const r5 = await post(A, '/bar/pay/refund-all', { orderId: histOrderCredit, reason: '试图全退历史签单', requestId: rid('rfh2') })
  assert.equal(r5.code, 1100059079, '历史未回款签单 /refund-all 必须拦截 ORDER_HISTORY_REFUND_FORBIDDEN(1100059079)')
})

test('5) #17 修改历史已结订单的营销归属与下单人：业绩与提成全链路实时重算 + 权限/跨租户硬隔离 + 审计留痕', async () => {
  const histMonth = histDay1.slice(0, 7)
  // 1) 修改前查 D-1 所属月度营销提成表 & 服务员点单业绩表
  const perfBefore = ok(await get(A, '/bar/perf/month', { month: histMonth }), '查改前营销业绩提成表')
  const mkt1Before = (perfBefore.list || []).find((r) => r.userId === mkt1.userId)
  const mkt2Before = (perfBefore.list || []).find((r) => r.userId === mkt2.userId)
  // v1.6.0 #18 老板A2：签单下单当天即算业绩，故 D-1 全部归 mkt1 的计提单：o1(¥200) + o2签单(¥100) + o3(¥100) = ¥400
  assert.equal(mkt1Before.amount, 40000, '改前 mkt1 业绩应为 40000 分（o1 20000 + o2签单 10000 + o3 10000）')
  assert.equal(mkt1Before.commission, 4000, '改前 mkt1 提成应为 4000 分（10%）')
  assert.equal(mkt2Before ? mkt2Before.amount : 0, 0, '改前 mkt2 业绩应为 0')

  const waiterBefore = ok(await get(A, '/bar/report/waiter-perf', { fromDate: histDay1, toDate: histDay1 }), '查改前服务员点单业绩')
  const w1Before = (waiterBefore.list || []).find((r) => r.staffId === waiter1.userId)
  const w2Before = (waiterBefore.list || []).find((r) => r.staffId === waiter2.userId)
  assert.equal(w1Before.amount, 20000, '改前 waiter1 点单业绩应为 20000 分（o1）')
  assert.equal(w1Before.totalCommission, 1000, '改前 waiter1 阶梯提成应为 1000 分（5%）')
  assert.equal(w2Before ? w2Before.amount : 0, 0, '改前 waiter2 点单业绩应为 0')

  // 2) 权限与租户安全拦截
  const deniedNormal = await post(normalStaff, '/bar/order/update-attribution', {
    orderId: histOrderNormal, updateStaff: true, staffId: mkt2.userId,
  })
  assert.notEqual(deniedNormal.code, 0, '普通员工无权修改已结订单营销归属')

  const deniedCrossShop = await post(B, '/bar/order/update-attribution', {
    orderId: histOrderNormal, updateStaff: true, staffId: B.userId,
  })
  assert.notEqual(deniedCrossShop.code, 0, 'B 店店主不得跨租户修改 A 店订单归属')

  const deniedCrossStaff = await post(A, '/bar/order/update-attribution', {
    orderId: histOrderNormal, updateStaff: true, staffId: B.userId,
  })
  assert.notEqual(deniedCrossStaff.code, 0, '严禁将 A 店订单业绩划转给 B 店跨租户员工')

  const deniedReadOnly = await call('POST', '/bar/order/update-attribution', {
    ...ctx.root,
    headers: { 'visit-tenant-id': String(A.tenantId) },
    body: { orderId: histOrderNormal, updateStaff: true, staffId: mkt2.userId },
  })
  assert.notEqual(deniedReadOnly.code, 0, '平台只读进店严禁修改订单营销/下单人')

  // 3) 店主将历史订单 o1（¥200）营销 mkt1 → mkt2，下单人 waiter1 → waiter2
  ok(await post(A, '/bar/order/update-attribution', {
    orderId: histOrderNormal,
    updateStaff: true, staffId: mkt2.userId,
    updateOrderedBy: true, orderedBy: waiter2.userId,
  }), '店主修改历史已结单营销与下单人')

  // 4) 核对订单列表显示实时刷新
  const rowsAfter = ok(await get(A, '/bar/order/closed-list', { date: histDay1 }), '复查D-1订单列表')
  const o1After = rowsAfter.find((r) => r.id === histOrderNormal && r.kind === 'settle' && !r.reopened)
  assert.equal(o1After.staffId, mkt2.userId)
  assert.equal(o1After.staffName, '营销乙')
  assert.equal(o1After.openedBy, waiter2.userId)
  assert.equal(o1After.openedByName, '服务员乙')

  // 5) 核对营销业绩与提成表精确划转（mkt1: 40000→20000，mkt2: 0→20000，总额严格守恒 40000）
  const perfAfter = ok(await get(A, '/bar/perf/month', { month: histMonth }), '复查营销业绩提成表')
  const mkt1After = (perfAfter.list || []).find((r) => r.userId === mkt1.userId)
  const mkt2After = (perfAfter.list || []).find((r) => r.userId === mkt2.userId)
  assert.equal(mkt1After.amount, 20000, '改后 mkt1 业绩精确减 20000 剩余 20000 分（o2+o3）')
  assert.equal(mkt1After.commission, 2000, '改后 mkt1 提成精确减至 2000 分')
  assert.equal(mkt2After.amount, 20000, '改后 mkt2 业绩精确增至 20000 分（o1）')
  assert.equal(mkt2After.commission, 2000, '改后 mkt2 提成精确增至 2000 分')

  // 6) 核对服务员点单业绩精确划转（waiter1: 20000→0，waiter2: 0→20000）
  const waiterAfter = ok(await get(A, '/bar/report/waiter-perf', { fromDate: histDay1, toDate: histDay1 }), '复查服务员点单业绩')
  const w1After = (waiterAfter.list || []).find((r) => r.staffId === waiter1.userId)
  const w2After = (waiterAfter.list || []).find((r) => r.staffId === waiter2.userId)
  assert.equal(w1After ? w1After.amount : 0, 0, '改后 waiter1 点单业绩应归零')
  assert.equal(w2After.amount, 20000, '改后 waiter2 点单业绩应精确变为 20000 分')
  assert.equal(w2After.totalCommission, 1000, '改后 waiter2 阶梯提成应精确变为 1000 分')

  // 7) 将营销改为自来客（staffId: null），mkt2 业绩归零，同时 waiter2 点单业绩不受任何影响！
  ok(await post(A, '/bar/order/update-attribution', {
    orderId: histOrderNormal, updateStaff: true, staffId: null,
  }), '将历史单营销改为自来客')
  const perfWalkIn = ok(await get(A, '/bar/perf/month', { month: histMonth }), '复查改自来客后营销表')
  const mkt2WalkIn = (perfWalkIn.list || []).find((r) => r.userId === mkt2.userId)
  assert.equal(mkt2WalkIn ? mkt2WalkIn.amount : 0, 0, '改自来客后 mkt2 业绩应归零')
  const waiterWalkIn = ok(await get(A, '/bar/report/waiter-perf', { fromDate: histDay1, toDate: histDay1 }), '复查改自来客后服务员点单业绩')
  const w2WalkIn = (waiterWalkIn.list || []).find((r) => r.staffId === waiter2.userId)
  assert.equal(w2WalkIn.amount, 20000, '改营销为自来客绝不得污染服务员 waiter2 点单业绩')

  // 8) 核对操作审计日志留痕
  const logs = ok(await get(A, '/bar/staff/op-log', { pageNo: 1, pageSize: 20 }), '查员工操作审计日志')
  assert.ok((logs.list || []).some((x) => String(x.summary || '').includes('改已结单') && String(x.summary || '').includes('营销乙')),
    '修改已结单营销与下单人必须落入员工操作审计日志')
})

test('6) #16 多日 eod-catchup 精确分日生单且不误冲补结前已撤取酒 + #17 按轮次 batchId 修改下单人与扫码自助轮次拦截', async () => {
  // ---------- 6A) 用 B 店验多日 eod-catchup（D-2 销售2支+存1取1，D-1 补结前撤销D-2取酒+销售1支 -> 一键补日结） ----------
  const areaB = ok(await post(B, '/bar/area/create', { name: 'B区' }), 'B建区域')
  const tblIdsB = ok(await post(B, '/bar/table/batch-create', { areaId: areaB, prefix: 'B', start: 1, count: 4, seats: 4 }), 'B建桌台')
  const catB = ok(await post(B, '/bar/category/create', { name: 'B酒水', sort: 1 }), 'B建分类')
  const prodB = ok(await post(B, '/bar/product/create', {
    categoryId: catB, name: '麦卡伦12年', price: 10000, unitName: '支',
    manageStock: true, storagePolicy: 1, commissionable: true, countOrderPerf: true,
  }), 'B建酒水')
  ok(await post(B, '/bar/stock/doc/create', {
    docType: 'CG', requestId: rid('bcg'), approveImmediately: true,
    items: [{ productId: prodB, qty: 50, unitPriceFen: 3000 }],
  }), 'B初始采购50支')
  ok(await post(B, '/bar/shop-setting/params', { autoStockDocOnDailyClose: true }), 'B开启日结自动生成库存单据')

  const getBQty = async () => {
    const ov = ok(await get(B, '/bar/stock/overview'), 'B查库存')
    const row = (ov.items || []).find((x) => x.productId === prodB)
    return row ? Number(row.qty) : 0
  }

  const bs0 = ok(await post(B, '/bar/shift/open', { floatAmount: 0 }), 'B开D-3基线班')
  const bToday = ok(await get(B, '/bar/shift/current'), 'B查当前班').bizDate
  const bM3 = shiftDate(bToday, -3)
  const bM2 = shiftDate(bToday, -2)
  const bM1 = shiftDate(bToday, -1)
  sql(`UPDATE bar_shift SET biz_date = '${bM3}' WHERE tenant_id = ${B.tenantId} AND id = ${bs0}`)
  ok(await post(B, '/bar/shift/eod-close', { expectedShiftId: bs0, cashCountedFen: 0, requestId: rid('beod0') }), 'B日结D-3建立日结锚点')

  const bs1 = ok(await post(B, '/bar/shift/open', { floatAmount: 0 }), 'B开D-2班')
  sql(`UPDATE bar_shift SET biz_date = '${bM2}' WHERE tenant_id = ${B.tenantId} AND id = ${bs1}`)

  const bo1 = ok(await post(B, '/bar/order/open', { tableId: tblIdsB[0], guests: 2, requestId: rid('bop1') }), 'B开台1')
  ok(await post(B, '/bar/order/place', { orderId: bo1, items: [{ productId: prodB, quantity: 2 }], requestId: rid('bp1') }), 'B-D-2下单2支')
  ok(await post(B, '/bar/pay/pay', { orderId: bo1, method: CASH, amount: 20000, clearTable: true, requestId: rid('bpay1') }), 'B-D-2现金结清')
  const [bw1] = ok(await post(B, '/bar/wine/store', {
    productId: prodB, customerName: '李总', customerPhone: '13900139900', remain: 100, count: 1, days: 30, requestId: rid('bws1'),
  }), 'B-D-2存1支整支')
  ok(await post(B, '/bar/wine/take', { id: bw1, customerPhone: '13900139900', remainAfter: 0, requestId: rid('bwt1') }), 'B-D-2取走该整支')
  ok(await post(B, '/bar/shift/close', { shiftId: bs1, cashCounted: 20000 }), 'B-D-2普通交班（未日结）')
  assert.equal(await getBQty(), 50, 'B-D-2未日结库存保持50')

  // B-D-1 开班，在补日结前先撤销 D-2 的取酒 + 卖 1 支
  const bs2 = ok(await post(B, '/bar/shift/open', { floatAmount: 0 }), 'B开D-1班')
  sql(`UPDATE bar_shift SET biz_date = '${bM1}' WHERE tenant_id = ${B.tenantId} AND id = ${bs2}`)
  const bw1Det = ok(await get(B, '/bar/wine/get', { id: bw1 }), 'B查取酒日志')
  const bw1Take = (bw1Det.logs || []).find((x) => x.type === 2 && !x.undone)
  ok(await post(B, '/bar/wine/undo-take', { id: bw1, logId: bw1Take.id }), 'B-D-1补日结前撤销D-2取酒')
  const bo2 = ok(await post(B, '/bar/order/open', { tableId: tblIdsB[1], guests: 2, requestId: rid('bop2') }), 'B开台2')
  ok(await post(B, '/bar/order/place', { orderId: bo2, items: [{ productId: prodB, quantity: 1 }], requestId: rid('bp2') }), 'B-D-1下单1支')
  ok(await post(B, '/bar/pay/pay', { orderId: bo2, method: CASH, amount: 10000, clearTable: true, requestId: rid('bpay2') }), 'B-D-1现金结清')
  ok(await post(B, '/bar/shift/close', { shiftId: bs2, cashCounted: 10000 }), 'B-D-1普通交班')
  assert.equal(await getBQty(), 50, 'B补日结前库存仍为50')

  // B 一键补日结推进至 bToday（一次补结 D-2 与 D-1）：净变动 = -XS(2) -XS(1) +CJ(1) +0(QJ已被撤) +0(无幽灵UQJ) = -2 -> 48！
  ok(await post(B, '/bar/shift/eod-catchup', { targetDate: bToday, requestId: rid('bcu1') }), 'B一键补日结')
  assert.equal(await getBQty(), 48, '多日补日结必须分日精确扣减且严禁对未扣过QJ的撤取生成幽灵+1 UQJ（50-2-1+1=48）')
  const bXs = ok(await get(B, '/bar/stock/doc/page', { docType: 'XS', pageNo: 1, pageSize: 20 }), 'B查XS').list
  assert.equal(bXs.length, 2, '补日结应按业务营业日精确生成 D-2 与 D-1 两张 XS 单')
  assert.ok(bXs.some((d) => d.bizDate === bM2 && d.items[0].baseQty === 2))
  assert.ok(bXs.some((d) => d.bizDate === bM1 && d.items[0].baseQty === 1))
  const bQj = ok(await get(B, '/bar/stock/doc/page', { docType: 'QJ', pageNo: 1, pageSize: 20 }), 'B查QJ').list
  const bTl = ok(await get(B, '/bar/stock/doc/page', { docType: 'TL', pageNo: 1, pageSize: 20 }), 'B查TL').list
  assert.equal(bQj.length, 0, '补结前已撤销的取酒不生成 QJ')
  assert.equal(bTl.length, 0, '未产生过 QJ 扣减的撤销取酒严禁生成幽灵 UQJ')

  // ---------- 6B) A 店多轮次单：按 batchId 单轮改下单人 + 扫码自助轮次硬拦截 ----------
  const tMulti = nextTable()
  const oMulti = await openTable(waiter1, tMulti, { staffId: mkt1.userId })
  ok(await post(waiter1, '/bar/order/place', { orderId: oMulti, items: [{ productId: prodWhisky, quantity: 1 }], requestId: rid('pm1') }), '第1轮waiter1下单1支')
  ok(await post(waiter2, '/bar/order/place', { orderId: oMulti, items: [{ productId: prodWhisky, quantity: 2 }], requestId: rid('pm2') }), '第2轮waiter2下单2支')
  ok(await post(A, '/bar/pay/pay', { orderId: oMulti, method: CASH, amount: 30000, clearTable: true, requestId: rid('paym') }), '多轮次单结清')

  const detMulti = ok(await get(A, '/bar/order/get', { id: oMulti }), '查多轮次单明细')
  assert.equal(detMulti.batches.length, 2)
  const batch1Id = detMulti.batches[0].id
  const batch2Id = detMulti.batches[1].id
  const curBiz = detMulti.bizDate || ok(await get(A, '/bar/shift/current'), '查A当前营业日').bizDate

  // 仅修改第 2 轮下单人 waiter2 -> waiter1（第 1 轮不受影响）
  ok(await post(A, '/bar/order/update-attribution', {
    orderId: oMulti, updateOrderedBy: true, batchId: batch2Id, orderedBy: waiter1.userId,
  }), '单轮修改第2轮下单人')
  const wPerfCur = ok(await get(A, '/bar/report/waiter-perf', { fromDate: curBiz, toDate: curBiz }), '查当日服务员点单业绩')
  const w1Cur = (wPerfCur.list || []).find((r) => r.staffId === waiter1.userId)
  const w2Cur = (wPerfCur.list || []).find((r) => r.staffId === waiter2.userId)
  assert.equal(w1Cur.amount, 30000, '单轮改第2轮后 waiter1 合并两轮点单业绩=30000')
  assert.equal(w2Cur ? w2Cur.amount : 0, 0, '单轮改第2轮后 waiter2 点单业绩归零')

  // 将第 1 轮模拟标为顾客扫码自助轮次（self_order=1），再指定该 batchId 修改必须被拦截！
  sql(`UPDATE bar_order_batch SET self_order = 1 WHERE tenant_id = ${A.tenantId} AND id = ${batch1Id}`)
  const selfOrderDenied = await post(A, '/bar/order/update-attribution', {
    orderId: oMulti, updateOrderedBy: true, batchId: batch1Id, orderedBy: waiter2.userId,
  })
  assert.notEqual(selfOrderDenied.code, 0, '顾客扫码自助下单轮次严禁改为员工下单人')
})

test('7) L3 双红队终审回归：大小写前缀/EOD:HS反审拦截 + 历史单单笔退/撤签/签单回款洗白硬拦截 + 部门隔离/禁提成部门 + 全settle同步 + 破封与改酒款精准冲回', async () => {
  // 7.1 Helium P0-3 + P1-6：小写伪造 eod:/qj: 前缀必拦，日结 EOD:HS 标 systemAuto=true 且禁手工反审
  for (const forged of ['eod:xs:2099-01-01', 'Eod:Cj:2099-01-01', 'qj:forged123', 'xs:999']) {
    const blocked = await post(A, '/bar/stock/doc/create', {
      docType: 'TL', requestId: forged, items: [{ productId: prodWhisky, qty: 1 }],
    })
    assert.notEqual(blocked.code, 0, `小写/混写系统保留前缀 ${forged} 必须拦截`)
  }
  const hsDocs = ok(await get(A, '/bar/stock/doc/page', { docType: 'HS', pageNo: 1, pageSize: 20 }), '查日结HS').list
  const eodHs = hsDocs.find((d) => String(d.docNo || '').includes('EOD'))
  assert.ok(eodHs && eodHs.systemAuto === true, '日结自动 EOD:HS 必须标 systemAuto=true')
  const unappHs = await post(A, '/bar/stock/doc/unapprove', { id: eodHs.id })
  assert.notEqual(unappHs.code, 0, '日结自动 EOD:HS 严禁手工反审')

  // 7.2 Helium P0-4 + Carbon P0-2：单笔 /bar/pay/refund 严禁绕过历史营业日禁退红线
  const histPayInfo = ok(await get(A, '/bar/pay/info', { orderId: histOrderNormal }), '查历史单支付')
  const histPayId = histPayInfo.payments[0].id
  const singleRefBlocked = await post(A, '/bar/pay/refund', {
    paymentId: histPayId, amount: 10000, reason: '试图单笔退历史单', requestId: rid('rfhs'),
  })
  assert.equal(singleRefBlocked.code, 1100059079, '历史营业日已结单单笔 /pay/refund 必拦 ORDER_HISTORY_REFUND_FORBIDDEN(1100059079)')

  // 7.3 Carbon P0-1 + v1.6.0 #18：历史签单（D-1 histOrderCredit）在今日回款后，不补插今日 settle 行，原历史行仍保持 isCurrentBizDay=false 且严禁反结账/退款！
  const creditTabs = ok(await get(A, '/bar/pay/credit-list', { status: 0 }), '查未回款签单列表')
  const histTab = (Array.isArray(creditTabs) ? creditTabs : (creditTabs.list || [])).find((x) => x.orderId === histOrderCredit)
  assert.ok(histTab, '应查到 D-1 历史未回款签单')
  ok(await post(A, '/bar/pay/credit-repay', { id: histTab.id, method: CASH, requestId: rid('rep_h') }), '今日回款D-1历史签单')
  const histListAfterRepay = ok(await get(A, '/bar/order/closed-list', { date: histDay1 }), '查D-1历史订单列表中的该签单行')
  const repayRow = histListAfterRepay.find((r) => r.id === histOrderCredit && r.kind === 'settle' && !r.reopened)
  assert.ok(repayRow && repayRow.creditRepaid === true, 'D-1历史订单列表应标示该签单已回款')
  assert.equal(repayRow.isCurrentBizDay, false, 'Carbon P0-1：历史签单回款后必须保持 isCurrentBizDay=false')
  assert.equal(repayRow.canReopenTable, false, 'Carbon P0-1：历史签单今日回款后严禁开放复台/反结账')
  assert.equal(repayRow.canRefundAll, false, 'Carbon P0-1：历史签单今日回款后严禁开放整单退款')
  assert.equal((await post(A, '/bar/order/reopen', { orderId: histOrderCredit })).code, 1100059086, '已回款历史签单 /reopen 必拦')
  assert.equal((await post(A, '/bar/pay/refund-all', { orderId: histOrderCredit, reason: '洗白退', requestId: rid('rfhc') })).code, 1100059079, '已回款历史签单 /refund-all 必拦历史锁 1100059079')
  // 即使撤销回款恢复未回款，历史签单仍受历史营业日硬锁
  ok(await post(A, '/bar/pay/credit-repay-revoke', { id: histTab.id, reason: '测试撤销复核历史锁', requestId: rid('revh') }), '撤销历史签单回款')
  assert.equal((await post(A, '/bar/order/reopen', { orderId: histOrderCredit })).code, 1100059078, '历史签单撤销回款后 /reopen 仍必拦 1100059078')
  assert.equal((await post(A, '/bar/pay/refund-all', { orderId: histOrderCredit, reason: '洗白退2', requestId: rid('rfhc2') })).code, 1100059079, '历史签单撤销回款后 /refund-all 仍必拦 1100059079')

  // 7.4 Helium P1-5 + Carbon P1-2：部门主管 view_dept_ids 跨部门拦截 + 禁提成部门员工禁作营销但可作下单人
  const deptA = ok(await post(A, '/bar/dept/create', { name: '营销一部', commissionEnabled: true }), '建营销一部')
  const deptB = ok(await post(A, '/bar/dept/create', { name: '营销二部', commissionEnabled: true }), '建营销二部')
  const deptBar = ok(await post(A, '/bar/dept/create', { name: '吧台服务部', commissionEnabled: false }), '建禁营销提成吧台部')
  const posDeptMgr = ok(await post(A, '/bar/staff/position-create', {
    name: '一部主管', canVoid: true, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: true, canShift: false, canCash: true, canSeeSales: true, canSeeBooks: false,
    canPromo: false, canAdmin: true, viewDeptIds: [deptA],
  }), '建一部主管岗')
  const posNormal = ok(await post(A, '/bar/staff/position-create', {
    name: '普通岗2', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false,
    canPromo: false, canAdmin: false,
  }), '建普通岗2')
  const mgrA = await addStaff(A, '一部主管甲', {}, posDeptMgr)
  const staffDeptA = await addStaff(A, '一部营销', {}, posNormal)
  const staffDeptB = await addStaff(A, '二部营销', {}, posNormal)
  const staffBar = await addStaff(A, '吧台服务员', {}, posNormal)
  ok(await post(A, '/bar/staff/update-v2', { userId: mgrA.userId, nickname: '一部主管甲', positionId: posDeptMgr, deptId: deptA, viewDeptIds: [deptA], viewDeptIdsProvided: true }), '绑定主管到一部并限管辖一部')
  ok(await post(A, '/bar/staff/update-v2', { userId: staffDeptA.userId, nickname: '一部营销', positionId: posNormal, deptId: deptA }), '绑定一部员工')
  ok(await post(A, '/bar/staff/update-v2', { userId: staffDeptB.userId, nickname: '二部营销', positionId: posNormal, deptId: deptB }), '绑定二部员工')
  ok(await post(A, '/bar/staff/update-v2', { userId: staffBar.userId, nickname: '吧台服务员', positionId: posNormal, deptId: deptBar }), '绑定吧台禁提成部员工')

  // 把 histOrderNormal 归到二部员工，验证一部主管严禁越权篡改二部订单
  ok(await post(A, '/bar/order/update-attribution', { orderId: histOrderNormal, updateStaff: true, staffId: staffDeptB.userId }), '店主设归属为二部')
  const crossDeptDenied = await post(mgrA, '/bar/order/update-attribution', {
    orderId: histOrderNormal, updateStaff: true, staffId: staffDeptA.userId,
  })
  assert.notEqual(crossDeptDenied.code, 0, '一部主管严禁跨部门篡改二部订单营销归属')

  // 禁营销提成部门员工：严禁设为营销归属，但允许设为下单人！
  const disabledMktDenied = await post(A, '/bar/order/update-attribution', {
    orderId: histOrderNormal, updateStaff: true, staffId: staffBar.userId,
  })
  assert.notEqual(disabledMktDenied.code, 0, '关闭营销提成部门的员工严禁设为营销归属')
  ok(await post(A, '/bar/order/update-attribution', {
    orderId: histOrderNormal, updateOrderedBy: true, orderedBy: staffBar.userId,
  }), '关闭营销提成部门的吧台/服务员允许设为下单人')

  // 7.5 Carbon P0-4：曾发生跨班反结账（S1 -> V1 -> S2）的订单修改营销后，全部 settle 镜像同步更新，原营销绝不留负业绩幽灵！
  ok(await post(A, '/bar/order/update-attribution', { orderId: histOrderNormal, updateStaff: true, staffId: mkt2.userId }), '将曾反结重结单o1营销改回mkt2')
  const o1SettleOrderedBys = sql(`SELECT DISTINCT JSON_EXTRACT(items, '$[0].orderedBy') FROM bar_order_settle WHERE tenant_id = ${A.tenantId} AND order_id = ${histOrderNormal} AND deleted = 0`)
  assert.deepEqual(o1SettleOrderedBys.map(Number), [mkt2.userId], 'Carbon P0-4：S1/V1/S2 全部结清与冲红镜像行必须同步改为 mkt2，绝不留旧营销负业绩')

  // 7.6 Helium P1-1 / P1-4 + Carbon P0-3：开关关闭时存的酒（无 CJ）在开开关后取出不虚扣 QJ + 撤取后改酒款按 product_id_snap 精准冲回原酒！
  const prodWhiskyB = ok(await post(A, '/bar/product/create', {
    categoryId: catWhisky, name: '响Harmony', price: 12000, unitName: '支',
    manageStock: true, storagePolicy: 2,
  }), '建第2款管控威士忌(允许余瓶)')
  ok(await post(A, '/bar/stock/doc/create', {
    docType: 'CG', requestId: rid('cgb'), approveImmediately: true,
    items: [{ productId: prodWhiskyB, qty: 20, unitPriceFen: 4000 }],
  }), '响采购20支')

  // D-2(用 B 店空闲基线太远，直接用 A 店新的一天? A 店已结到 today，不能超前日结，用独立新租户验证最干净！)
  const ctx2 = await createShops(['C'], 'v160L3Wine')
  try {
    const C = ctx2.shops.C
    await setModules(ctx2.root, C, ['wine'], true)
    const catC = ok(await post(C, '/bar/category/create', { name: '洋酒', sort: 1 }), 'C建分类')
    const pA = ok(await post(C, '/bar/product/create', { categoryId: catC, name: '酒A', price: 10000, manageStock: true, storagePolicy: 2 }), 'C建酒A')
    const pB = ok(await post(C, '/bar/product/create', { categoryId: catC, name: '酒B', price: 10000, manageStock: true, storagePolicy: 2 }), 'C建酒B')
    ok(await post(C, '/bar/stock/doc/create', {
      docType: 'CG', requestId: rid('ccg'), approveImmediately: true,
      items: [{ productId: pA, qty: 10, unitPriceFen: 3000 }, { productId: pB, qty: 10, unitPriceFen: 3000 }],
    }), 'C初始采购A=10,B=10')
    const qOf = async (pid) => (ok(await get(C, '/bar/stock/overview'), 'C查库存').items.find((x) => x.productId === pid) || { qty: 0 }).qty

    // Day -2：开关关闭状态下存 1 支酒A（wOff，无 CJ）；然后打开开关，存 2 支酒A（wBreak、wEdit）-> 日结前关开关？不：
    // 先在 Day -2（开关关）存 wOff -> 日结 Day -2（无 CJ）
    const cs0 = ok(await post(C, '/bar/shift/open', { floatAmount: 0 }), 'C开D-2')
    const cNow = ok(await get(C, '/bar/shift/current'), 'C查日').bizDate
    const cM2 = shiftDate(cNow, -2)
    const cM1 = shiftDate(cNow, -1)
    sql(`UPDATE bar_shift SET biz_date = '${cM2}' WHERE tenant_id = ${C.tenantId} AND id = ${cs0}`)
    const [wOff] = ok(await post(C, '/bar/wine/store', {
      productId: pA, customerName: '关开关客', customerPhone: '13500135001', remain: 100, count: 1, days: 30, requestId: rid('woff'),
    }), '关开关存wOff')
    // 即使手动篡改模拟老店遗留 auto_stock_in=1，因为从未生成过 CJ，后续取酒也绝不虚扣 QJ！
    sql(`UPDATE bar_wine SET auto_stock_in = 1 WHERE tenant_id = ${C.tenantId} AND id = ${wOff}`)
    ok(await post(C, '/bar/shift/eod-close', { expectedShiftId: cs0, cashCountedFen: 0, requestId: rid('ceod0') }), 'C日结D-2(关开关)')
    assert.equal(await qOf(pA), 10)

    // Day -1：开启开关，存 wBreak(100%)、wEdit(100%)；破封取 wBreak(100->50)；整支取 wEdit(100->0)；同时取走 wOff(100->0) -> 日结 D-1！
    ok(await post(C, '/bar/shop-setting/params', { autoStockDocOnDailyClose: true }), 'C开开关')
    const cs1 = ok(await post(C, '/bar/shift/open', { floatAmount: 0 }), 'C开D-1')
    sql(`UPDATE bar_shift SET biz_date = '${cM1}' WHERE tenant_id = ${C.tenantId} AND id = ${cs1}`)
    const [wBreak, wEdit] = ok(await post(C, '/bar/wine/store', {
      productId: pA, customerName: '破封改酒客', customerPhone: '13500135002', remain: 100, count: 2, days: 30, requestId: rid('wbe'),
    }), 'D-1开开关存2支酒A')
    ok(await post(C, '/bar/wine/take', { id: wOff, customerPhone: '13500135001', remainAfter: 0, requestId: rid('twoff') }), '取走从未入CJ的wOff')
    ok(await post(C, '/bar/wine/take', { id: wBreak, customerPhone: '13500135002', remainAfter: 50, requestId: rid('twbrk') }), '破封取走wBreak(100->50)')
    ok(await post(C, '/bar/wine/take', { id: wEdit, customerPhone: '13500135002', remainAfter: 0, requestId: rid('twedt') }), '整支取走wEdit(100->0)')
    ok(await post(C, '/bar/shift/eod-close', { expectedShiftId: cs1, cashCountedFen: 0, requestId: rid('ceod1') }), 'C日结D-1')
    // 精确核算：10 + CJ(2: wBreak+wEdit) - QJ(2: wBreak破封+wEdit整支; wOff从未入CJ绝不虚扣!) = 10！
    assert.equal(await qOf(pA), 10, 'Carbon P0-3/Helium P1-1：wOff未入CJ绝不虚扣，wBreak(100->50)破封对称扣QJ -> 10+2-2=10')

    // Day 0：取完 wBreak 余下的 50->0（绝不二次扣QJ!）；撤销昨日 wEdit 取酒，并在日结前把 wEdit 改酒款为 pB！-> 日结 Day 0！
    ok(await post(C, '/bar/wine/take', { id: wBreak, customerPhone: '13500135002', remainAfter: 0, requestId: rid('twbrk2') }), '取完wBreak余瓶(50->0)')
    const wEditDet = ok(await get(C, '/bar/wine/get', { id: wEdit }), '查wEdit日志')
    const wEditTake = (wEditDet.logs || []).find((l) => l.type === 2 && !l.undone)
    ok(await post(C, '/bar/wine/undo-take', { id: wEdit, logId: wEditTake.id }), '跨日撤销wEdit取酒')
    ok(await post(C, '/bar/wine/edit', { id: wEdit, productId: pB }), '日结前把wEdit酒款改为酒B')
    ok(await post(C, '/bar/shift/eod-close', { requestId: rid('ceod2') }), 'C日结Day0')
    // 精确核算：wBreak(50->0)不二次扣QJ；wEdit跨日撤取按 product_id_snap 精准冲回酒A(+1 -> 11)，酒B严守10绝不凭空+1！
    assert.equal(await qOf(pA), 11, 'Helium P1-4：撤取后改酒款必须按原 product_id_snap 冲回酒A(10->11)')
    assert.equal(await qOf(pB), 10, 'Helium P1-4：被改成的酒B严禁凭空+1，保持10')
  } finally {
    await ctx2.cleanup()
  }
})
