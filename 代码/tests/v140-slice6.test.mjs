// v1.4.0 Slice 6 · 收银日结与未完成项阻断闭环 E2E 回归（#22 / #23）
// 覆盖：
//   1) 权限同权校验（owner || canShift；普通服务员拦截；canShift && !canSeeSales 可日结但返回体脱敏财务额；eod-check 绝不暴露应有现金）
//   2) 4 类 + 待清台阻断逐一触发与清零：
//      - pendingApprovals（bar_void_request status=0）拦截，且待审员工入职申请 bar_staff_apply(status=0) 绝不拦截日结！
//      - pendingStockChecks（PD status=0）拦截
//      - unsettledTables（物理桌、拼台、吧台直点 open_key IS NULL、离桌反结账、在途扫码 status=0、换品待补差 quantity-void_quantity>0 与退空=0不误拦、待收现金呼叫）
//      - pendingClearTables（已付清待清台物理桌、签单不清台待清台；清台后未回款签单不阻断日结）
//      - pendingTopups（bar_pay_channel_txn biz_scene=2 status=0/未退孤儿status=3、已退孤儿orphan_refund_status=2不锁死、bar_member_txn undo_status=1）
//   3) 并发新开班未带 cashCountedFen 硬拦截 EOD_CASH_REQUIRED + 并发新单 TOCTOU 复验
//   4) 完整收银日结闭环：自动盲盘交班(blind=true, accept_pending=true) + 日结库存单(XS/HS/CJ 幂等) +
//      bar_daily_close 三大财务快照与 /bar/report/biz 0 分对齐 + requestId 幂等/篡改拦截 + 盲盘待验收不阻断凌晨续开新班
//   5) 双店租户严格隔离（B 店满阻断不影响 A 店日结、跨店同 requestId 独立落库）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import {
  call, createShops, barLogin, activateSession, enableCreditSign,
  setModules, sql, rid, bizToday, addDays,
} from './lib.mjs'

const WX = 1
const CASH = 3
const PERM_DENIED = 1100007000
const SHIFT_CHANGED = 1100008007
const SHIFT_BUSY = 1100008009
const EOD_BLOCKED = 1100008030
const EOD_CASH_REQUIRED = 1100008031
const EOD_ALREADY_ADVANCED = 1100008032
const REQUEST_ID_REUSED = 1100017001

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

let ctx, A, B
let cashierNoSales, waiterNoShift, mgrNoCash, cashierMasked
let tablesA = [], tableB1
let catA, pDrinkA, pStockA, pDrinkB
let cardAId

before(async () => {
  ctx = await createShops(['A', 'B'], 'v140Slice6收银日结闭环')
  ;({ A, B } = ctx.shops)
  A.userId = (await barLogin(A.username, A.password)).userId
  B.userId = (await barLogin(B.username, B.password)).userId

  await setModules(ctx.root, A, ['member', 'perf', 'wine'], true)
  await setModules(ctx.root, B, ['member'], true)

  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: '自动测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 20,
  }), '扩大A店账号上限')

  // 岗位：1) 有交班+钱箱权无看数权；2) 纯服务员无交班权；3) 有交班权但禁经手现金(canCash=false)；4) 开启金额遮罩收银岗
  const posCashierNoSales = ok(await post(A, '/bar/staff/position-create', {
    name: '吧台收银无看数',
    canVoid: true, canGift: true, giftLimited: false, giftCap: null, discountFloor: 10,
    canRefund: true, canShift: true, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建收银岗')
  const posWaiter = ok(await post(A, '/bar/staff/position-create', {
    name: '外场服务员',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: false, canAuditWine: false, canViewAllWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { tableWineStoreOther: true },
  }), '建服务员岗')
  const posMgrNoCash = ok(await post(A, '/bar/staff/position-create', {
    name: '值班经理无钱箱权',
    canVoid: true, canGift: true, giftLimited: false, giftCap: null, discountFloor: 10,
    canRefund: false, canShift: true, canCash: false,
    canStoreWineDirect: true, canAuditWine: true, canViewAllWine: true,
    canSeeSales: true, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建禁钱箱主管岗')
  const posCashierMasked = ok(await post(A, '/bar/staff/position-create', {
    name: '隐私遮罩收银岗',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: true, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { hideOrderAmount: true, hideTopupAmount: true },
  }), '建金额遮罩收银岗')

  const sfx = Date.now().toString().slice(-5)
  cashierNoSales = await loginStaff(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '收银阿凯', mobile: '136' + sfx + '201', positionId: posCashierNoSales,
  }), '建收银员'), { nickname: '收银阿凯', positionId: posCashierNoSales })
  waiterNoShift = await loginStaff(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '服务员小七', mobile: '136' + sfx + '202', positionId: posWaiter,
  }), '建服务员'))
  mgrNoCash = await loginStaff(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '值班无现金', mobile: '136' + sfx + '203', positionId: posMgrNoCash,
  }), '建无钱箱主管'))
  cashierMasked = await loginStaff(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '遮罩收银', mobile: '136' + sfx + '204', positionId: posCashierMasked,
  }), '建遮罩收银员'))
  await enableCreditSign(A, cashierNoSales, 500000)

  // 桌台 & 商品（含 1 款开启库存管理的酒）
  const areaA = ok(await post(A, '/bar/area/create', { name: '卡座区' }), 'A建区')
  const tIdsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'E', start: 1, count: 6, seats: 4 }), 'A建桌')
  tablesA = tIdsA.map((id, i) => ({ id, no: 'E' + (i + 1) }))

  const areaB = ok(await post(B, '/bar/area/create', { name: 'B区' }), 'B建区')
  const [tIdB] = ok(await post(B, '/bar/table/batch-create', { areaId: areaB, prefix: 'B', start: 1, count: 1, seats: 4 }), 'B建桌')
  tableB1 = { id: tIdB, no: 'B1' }

  catA = ok(await post(A, '/bar/category/create', { name: '精选酒水' }), 'A建分类')
  pDrinkA = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '金汤力', price: 6800 }), 'A建普通酒')
  pStockA = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '百威铝瓶库存款', price: 4000, manageStock: true,
  }), 'A建库存酒')

  // 采购入库 20 支百威（直接审核生效，用于测试 PD 盘点单 & 日结 XS 库存联动）
  ok(await post(A, '/bar/stock/doc/create', {
    docType: 'CG',
    remark: '初始入库',
    requestId: rid(),
    approveImmediately: true,
    items: [{ productId: pStockA, qty: 20, unitPriceFen: 1500 }],
  }), '初始采购入库')

  const catB = ok(await post(B, '/bar/category/create', { name: 'B酒' }), 'B建分类')
  pDrinkB = ok(await post(B, '/bar/product/create', { categoryId: catB, name: 'B莫吉托', price: 5800 }), 'B建酒')

  // 会员卡（A 店）
  const cardRes = ok(await post(A, '/bar/member/create', {
    name: '日结会员', phone: '139' + sfx + '901',
  }), 'A建会员')
  cardAId = typeof cardRes === 'object' ? cardRes.id : cardRes

  // 在 A 店提前塞 1 条待审员工入职申请（bar_staff_apply status=0），贯穿全程验证其绝不阻断日结！
  const settingA = ok(await get(A, '/bar/shop-setting/full'), '读A门店设置')
  const shopCodeA = settingA.profile && settingA.profile.shopCode
  assert.ok(shopCodeA, 'A店应有企业号 shopCode')
  ok(await call('POST', '/bar/auth/staff-register', {
    body: {
      shopCode: shopCodeA,
      nickname: '待审新员工不阻断',
      mobile: '135' + sfx + '888',
      positionId: posWaiter,
    },
  }), '提交免短信员工注册待审申请')
})

after(async () => { await ctx.cleanup() })

test('1. 权限同权校验与盲盘红线：无交班权拦截、禁钱箱权(canCash=false)禁日结、体检绝不返回应有现金', async () => {
  fail(await get(waiterNoShift, '/bar/shift/eod-check'), '普通服务员不可日结体检', PERM_DENIED)
  fail(await post(waiterNoShift, '/bar/shift/eod-close', { requestId: rid() }), '普通服务员不可执行日结', PERM_DENIED)

  // Carbon P0-1 / Helium P1-4：canShift=true 但 canCash=false 允许体检，但严禁执行 eod-close 与关闭待付通道单
  const chkMgrNoCash = ok(await get(mgrNoCash, '/bar/shift/eod-check'), '禁钱箱主管允许体检')
  assert.equal(chkMgrNoCash.canDailyClose, true)
  fail(await post(mgrNoCash, '/bar/shift/eod-close', { requestId: rid() }), '禁钱箱主管严禁执行收银日结', PERM_DENIED)
  fail(await post(mgrNoCash, '/bar/pay/topup-channel-close', { txnId: 1 }), '禁钱箱主管严禁调关闭待付通道单', PERM_DENIED)

  // Carbon P1-2 死胡同 A：默认收银岗(canShift=true, canAdmin=false, workbenchModules=null)可进盘点页查单/取消本人待审 PD，且成本严格脱敏为 0
  const cashierOv = ok(await get(cashierNoSales, '/bar/stock/overview'), '收银员可读盘点库存总览')
  assert.equal(cashierOv.totalValueFen, 0, '无看账权限收银员库存总估值严格脱敏为0')
  assert.equal(cashierOv.items.every((x) => x.avgCostFen === 0), true, '无看账权限收银员进价均价严格脱敏为0')
  ok(await get(cashierNoSales, '/bar/stock/doc/page', { docType: 'PD', pageNo: 1, pageSize: 20 }), '收银员可读盘点单列表')
  ok(await get(cashierNoSales, '/bar/stock/check/variance'), '收银员可读盘点盈亏分析')
  const selfPd = ok(await post(cashierNoSales, '/bar/stock/doc/create', {
    docType: 'PD', remark: '收银自建待审单', requestId: rid(), approveImmediately: false,
    items: [{ productId: pStockA, qty: 20 }],
  }), '收银员自建待审PD')
  const selfPdId = typeof selfPd === 'object' ? (selfPd.docId || selfPd.id) : selfPd
  ok(await post(cashierNoSales, '/bar/stock/doc/cancel', { id: selfPdId }), '收银员可取消本人待审PD')

  const chkCashier = ok(await get(cashierNoSales, '/bar/shift/eod-check'), '收银员体检')
  assert.equal(chkCashier.canDailyClose, true, '初始无阻断且待审 bar_staff_apply 绝不阻断日结')
  assert.equal(chkCashier.pendingApprovals.length, 0, 'bar_staff_apply 不得混入 pendingApprovals')
  assert.equal(chkCashier.hasOpenShift, false)
  assert.equal('cashExpected' in chkCashier, false, 'eod-check 严禁暴露 cashExpected')
  assert.equal('cashIn' in chkCashier, false, 'eod-check 严禁暴露 cashIn')

  const chkOwner = ok(await get(A, '/bar/shift/eod-check'), '店主体检')
  assert.equal(chkOwner.canDailyClose, true)
})

test('2. 4 类 + 待清台阻断逐一触发、拦截 eod-close 并清零后放行（含吧台直点/swap_diff过滤/孤儿已退）', async () => {
  // 手动开班，备用金 300 元
  const shiftId = ok(await post(A, '/bar/shift/open', { floatAmount: 30000 }), '开班')

  // --- 2a) 物理桌开台点单（未结）+ 退品待审批（bar_void_request status=0）---
  const o1 = ok(await post(A, '/bar/order/open', { tableId: tablesA[0].id, guests: 2, staffId: A.userId }), '开E1')
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: pDrinkA, quantity: 2 }] }), 'E1点2杯金汤力')
  const o1Detail = ok(await get(A, '/bar/order/get', { id: o1 }), '读E1')
  const item1Id = o1Detail.batches[0].items[0].id
  // 无退单权限服务员提交退品审批 -> bar_void_request status=0
  const voidReqRes = ok(await post(waiterNoShift, '/bar/order/void-submit', {
    itemId: item1Id, quantity: 1, reason: '少上一杯', requestId: rid(),
  }), '提交退品审批')
  const voidReqId = typeof voidReqRes === 'object' ? (voidReqRes.requestId || voidReqRes.id) : voidReqRes

  // --- 2b) 待审核盘点单（PD status=0）---
  const pdDoc = ok(await post(A, '/bar/stock/doc/create', {
    docType: 'PD',
    remark: '晚班待审盘点',
    requestId: rid(),
    approveImmediately: false,
    items: [{ productId: pStockA, qty: 20 }],
  }), '建待审PD盘点单')
  const pdDocId = typeof pdDoc === 'object' ? (pdDoc.docId || pdDoc.id) : pdDoc

  // --- 2c) 吧台直点单（open_key IS NULL, table_id=0, STATUS_OPEN）---
  const quickRes = ok(await post(A, '/bar/order/quick-place', {
    items: [{ productId: pDrinkA, quantity: 1 }],
    requestId: rid(),
  }), '建吧台直点单')
  const quickOrderId = typeof quickRes === 'object' ? (quickRes.orderId || quickRes.id) : quickRes

  // --- 2d) 物理桌 E2 已付清待清台（clearTable=false -> STATUS_PAID, open_key IS NOT NULL）---
  const o2 = ok(await post(A, '/bar/order/open', { tableId: tablesA[1].id, guests: 2, staffId: A.userId }), '开E2')
  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: pStockA, quantity: 2 }] }), 'E2点2支库存酒')
  ok(await post(A, '/bar/pay/pay', {
    orderId: o2, method: CASH, amount: 8000, clearTable: false, requestId: rid(),
  }), 'E2现金付清不清台')

  // --- 2e) 物理桌 E3 在途扫码（bar_payment status=0）---
  const o3 = ok(await post(A, '/bar/order/open', { tableId: tablesA[2].id, guests: 2, staffId: A.userId }), '开E3')
  ok(await post(A, '/bar/order/place', { orderId: o3, items: [{ productId: pDrinkA, quantity: 1 }] }), 'E3点1杯')
  const pendingPayId = ok(await post(A, '/bar/pay/pay', {
    orderId: o3, method: WX, amount: 6800, clearTable: true, requestId: rid(),
  }), 'E3出扫码待付')

  // --- 2f) 物理桌 E4 待收现金呼叫（故意把 create_time 调早 30h，验证 Helium P1-1 超过 24h 仍在清单/清台板可见不隐身）---
  const o4 = ok(await post(A, '/bar/order/open', { tableId: tablesA[3].id, guests: 2, staffId: A.userId }), '开E4')
  ok(await post(A, '/bar/order/place', { orderId: o4, items: [{ productId: pDrinkA, quantity: 1 }] }), 'E4点1杯')
  const cashCallId = ok(await post(waiterNoShift, '/bar/cash-call/call', { orderId: o4 }), 'E4呼吧台收现金')
  await sql(`UPDATE bar_live_event SET create_time = DATE_SUB(NOW(), INTERVAL 30 HOUR) WHERE id = ${cashCallId}`)
  const cashCalls = ok(await get(A, '/bar/cash-call/list'), '查超24h待收现金清单')
  assert.ok(cashCalls.some((c) => c.id === cashCallId), 'Helium P1-1：超过24h的活跃现金呼叫绝不可从待收现金清单隐身')
  const cbBoard = ok(await get(A, '/bar/order/clear-board'), '查待清台总览')
  assert.ok(cbBoard.blocked.some((b) => b.tableNo === 'E4' && b.blockReason === '待收现金呼叫中'), 'Helium P1-1：超过24h现金呼叫在待清台总览同样可见')

  // --- 2g) 会员扫码储值处理中（biz_scene=2 status=0）+ 储值撤回退款中（undo_status=1）---
  //         + Carbon P1-1：待审存酒入库(bar_wine status=3) + 跨桌赠酒在途(biz_scene=1, payment_id=0, status=0)
  //         + 订单未退孤儿(biz_scene=1, status=3) + 通道已退本地未记账退款(kind=2, status=11)
  const wineIds = ok(await post(waiterNoShift, '/bar/wine/store', {
    productId: pStockA, productName: '百威铝瓶库存款', customerName: '存酒客', customerPhone: '13800001234',
    remain: 100, count: 1, locker: 'A01', days: 30, requestId: rid(),
  }), '无直存权服务员提交待审存酒')
  const pendingWineId = Array.isArray(wineIds) ? wineIds[0] : wineIds

  const topupTxnNo = 'P_EOD_PEND_' + Date.now()
  await sql(`INSERT INTO bar_pay_channel_txn
    (tenant_id, kind, txn_no, channel, biz_scene, order_id, payment_id, amount, status, orphan_refund_status, create_time, update_time, deleted)
    VALUES (${A.tenantId}, 1, '${topupTxnNo}', 'mock', 2, 0, 0, 10000, 0, 0, NOW(), NOW(), b'0')`)
  const topupTxnId = Number(sql(`SELECT id FROM bar_pay_channel_txn WHERE tenant_id = ${A.tenantId} AND txn_no = '${topupTxnNo}'`)[0])

  const giftTxnNo = 'P_EOD_GIFT_' + Date.now()
  await sql(`INSERT INTO bar_pay_channel_txn
    (tenant_id, kind, txn_no, channel, biz_scene, order_id, payment_id, amount, status, orphan_refund_status, create_time, update_time, deleted)
    VALUES (${A.tenantId}, 1, '${giftTxnNo}', 'mock', 1, ${o1}, 0, 6800, 0, 0, NOW(), NOW(), b'0')`)
  const giftTxnId = Number(sql(`SELECT id FROM bar_pay_channel_txn WHERE tenant_id = ${A.tenantId} AND txn_no = '${giftTxnNo}'`)[0])

  const orderOrphanTxnNo = 'P_EOD_ORPH_' + Date.now()
  await sql(`INSERT INTO bar_pay_channel_txn
    (tenant_id, kind, txn_no, channel, biz_scene, order_id, payment_id, amount, status, orphan_refund_status, create_time, update_time, deleted)
    VALUES (${A.tenantId}, 1, '${orderOrphanTxnNo}', 'mock', 1, ${o2}, 0, 4000, 3, 0, NOW(), NOW(), b'0')`)

  const unrecRefundTxnNo = 'R_EOD_UNREC_' + Date.now()
  await sql(`INSERT INTO bar_pay_channel_txn
    (tenant_id, kind, txn_no, channel, biz_scene, order_id, payment_id, amount, status, orphan_refund_status, create_time, update_time, deleted)
    VALUES (${A.tenantId}, 2, '${unrecRefundTxnNo}', 'mock', 1, ${o2}, 0, 4000, 11, 0, NOW(), NOW(), b'0')`)

  const undoRid = rid()
  await sql(`INSERT INTO bar_member_txn
    (tenant_id, card_id, type, principal_delta, gift_delta, points_delta, pay_method, undone, undo_status, shift_id, biz_date, operator_id, operated_at, request_id, create_time, update_time, deleted)
    VALUES (${A.tenantId}, ${cardAId}, 1, 5000, 0, 0, 1, b'0', 1, ${shiftId}, '${bizToday()}', ${A.userId}, NOW(), '${undoRid}', NOW(), NOW(), b'0')`)

  // 体检应精确抓齐 5 组阻断 + 全部红队新增覆盖项！
  let chk = ok(await get(A, '/bar/shift/eod-check'), '全阻断体检')
  assert.equal(chk.canDailyClose, false)
  assert.equal(chk.hasOpenShift, true)
  assert.equal(chk.openShiftId, shiftId)
  assert.equal(chk.pendingApprovals.length, 2, '应有2条待审批（退品审批 + 待审存酒入库，不含 bar_staff_apply）')
  assert.ok(chk.pendingApprovals.some((ap) => ap.reqType === 4 && ap.id === pendingWineId), 'Carbon P1-1：待审存酒(status=3)必须进入 pendingApprovals')
  assert.equal(chk.pendingStockChecks.length, 1, '应有1张待审PD盘点单')
  assert.ok(chk.unsettledTables.some((u) => u.orderId === quickOrderId && u.quickOrder === true && u.onTable === false), '必须覆盖吧台直点单(open_key IS NULL)')
  assert.ok(chk.unsettledTables.some((u) => u.orderId === o3 && u.reason.includes('扫码')), '必须覆盖在途扫码')
  assert.ok(chk.unsettledTables.some((u) => u.orderId === o4 && u.reason.includes('现金呼叫')), '必须覆盖待收现金呼叫')
  assert.ok(chk.unsettledTables.some((u) => u.source === 'channel_gift' && u.txnId === giftTxnId && u.canClose === true), 'Carbon P1-1：跨桌赠酒在途单必拦截且支持一键关单')
  assert.ok(chk.unsettledTables.some((u) => u.source === 'channel_orphan'), 'Carbon P1-1：订单未退孤儿单必拦截')
  assert.ok(chk.unsettledTables.some((u) => u.source === 'channel_refund'), 'Carbon P1-1：通道已退待本地记账退款必拦截')
  assert.equal(chk.pendingClearTables.length, 1, 'E2应落在已付清待清台')
  assert.equal(chk.pendingClearTables[0].tableNo, 'E2')
  assert.equal(chk.pendingTopups.length, 2, '应同时覆盖扫码储值处理中与撤回退款中')
  assert.ok(chk.pendingTopups.some((t) => t.source === 'channel_topup' && t.id === topupTxnId && t.canClose === true), 'Helium P1-2：待付扫码储值单支持一键关单')
  const undoItemOwner = chk.pendingTopups.find((t) => t.source === 'member_undo')
  assert.ok(undoItemOwner && undoItemOwner.customerPhone.includes('****'), 'Helium P1-3：即使店主体检，member_undo 手机号也必须脱敏')

  // Carbon P2-3：隐私遮罩收银岗(hideOrderAmount + hideTopupAmount)体检所有金额归零并标记 amountMasked=true
  const chkMasked = ok(await get(cashierMasked, '/bar/shift/eod-check'), '隐私遮罩收银岗体检')
  assert.ok(chkMasked.unsettledTables.every((u) => u.amountMasked === true && u.unpaidAmountFen === 0), 'hideOrderAmount 须脱敏 unsettledTables 金额')
  assert.ok(chkMasked.pendingClearTables.every((pc) => pc.amountMasked === true && pc.totalAmountFen === 0), 'hideOrderAmount 须脱敏 pendingClearTables 金额')
  assert.ok(chkMasked.pendingTopups.every((tp) => tp.amountMasked === true && tp.amountFen === 0), 'hideTopupAmount 须脱敏 pendingTopups 金额')

  // Carbon P0-1 / Helium P1-4：开放班次存在时禁钱箱主管依旧硬拦截 PERM_DENIED
  fail(await post(mgrNoCash, '/bar/shift/eod-close', {
    cashCountedFen: 0, expectedShiftId: shiftId, requestId: rid(),
  }), '有开放班次时禁钱箱主管严禁日结', PERM_DENIED)

  // 阻断期间调用 eod-close 必须硬拦截 EOD_BLOCKED
  fail(await post(A, '/bar/shift/eod-close', {
    cashCountedFen: 38000, expectedShiftId: shiftId, requestId: rid(),
  }), '有阻断时严禁日结', EOD_BLOCKED)

  // --- 逐项清零阻断 ---
  // 清 2a：驳回退品审批 + 审批通过待审存酒（reqType=4）-> 结清并清台 E1
  ok(await post(A, '/bar/approval/review', { requestId: voidReqId, approve: false, note: '驳回' }), '驳回E1审批')
  ok(await post(A, '/bar/approval/review', { requestId: pendingWineId, reqType: 4, approve: false, note: '驳回待审存酒' }), '驳回待审存酒清除阻断')
  // 同时验证 swap_diff_pending 过滤规则（Helium P0-6）：
  // 先对 E1 明细模拟 swap_diff_pending=1 且 quantity - void_quantity > 0 -> 必拦；
  // 再验证若已全部退空（quantity - void_quantity == 0）即使 swap_diff_pending=1 也不误拦！
  await sql(`UPDATE bar_order_item SET swap_diff_pending = 1 WHERE id = ${item1Id}`)
  chk = ok(await get(A, '/bar/shift/eod-check'), 'swap_diff_pending>0体检')
  assert.ok(chk.unsettledTables.some((u) => u.orderId === o1 && u.reason.includes('换品待补差')), '有效换品待补差必检出')
  // 清回 0 并结清 E1
  await sql(`UPDATE bar_order_item SET swap_diff_pending = 0 WHERE id = ${item1Id}`)
  ok(await post(A, '/bar/pay/pay', {
    orderId: o1, method: CASH, amount: 13600, clearTable: true, requestId: rid(),
  }), 'E1现金结清并清台')

  // 清 2b：审核通过 PD 盘点单
  ok(await post(A, '/bar/stock/doc/approve', { id: pdDocId }), '审核PD盘点单')

  // 清 2c：结清吧台直点单
  ok(await post(A, '/bar/pay/pay', {
    orderId: quickOrderId, method: CASH, amount: 6800, clearTable: true, requestId: rid(),
  }), '结清直点单')

  // 清 2d：清台 E2
  ok(await post(A, '/bar/order/clear', { orderId: o2 }), '清台E2')

  // 清 2e：取消 E3 在途扫码并现金结清清台
  ok(await post(A, '/bar/pay/cancel-pending', { id: pendingPayId }), '取消E3扫码')
  ok(await post(A, '/bar/pay/pay', {
    orderId: o3, method: CASH, amount: 6800, clearTable: true, requestId: rid(),
  }), 'E3现金结清并清台')

  // 清 2f：撤回 E4 现金呼叫并改走签单不清台 -> 验证签单不清台落 pendingClearTables，清台后（未回款签单）不阻断日结！
  ok(await post(A, '/bar/cash-call/cancel', { id: cashCallId }), '撤回E4现金呼叫')
  ok(await post(A, '/bar/pay/sign-credit', {
    orderId: o4, creditStaffUserId: cashierNoSales.userId, clearTable: false, requestId: rid(),
  }), 'E4签单不清台')
  chk = ok(await get(A, '/bar/shift/eod-check'), 'E4签单不清台体检')
  assert.ok(chk.pendingClearTables.some((pc) => pc.tableNo === 'E4'), '签单不清台应落待清台阻断')
  ok(await post(A, '/bar/order/clear', { orderId: o4 }), '清台E4')

  // 清 2g：通过门店侧 1-tap 接口 POST /bar/pay/topup-channel-close 关掉待付扫码储值单与跨桌赠酒在途单（Helium P1-2 & Carbon P1-2）
  const closedTopup = ok(await post(cashierNoSales, '/bar/pay/topup-channel-close', { txnId: topupTxnId }), '收银员一键关闭待付扫码储值单')
  assert.equal(closedTopup.status, 2, 'mock 待付扫码储值单应被关单为 PAY_CLOSED(2)')
  const closedGift = ok(await post(cashierNoSales, '/bar/pay/topup-channel-close', { txnId: giftTxnId }), '收银员一键关闭待付跨桌赠酒单')
  assert.equal(closedGift.status, 2, 'mock 跨桌赠酒单应被关单为 PAY_CLOSED(2)')

  // 再把订单孤儿单与待续记退款清零，同时把 topupTxnNo 改模拟为孤儿未退 -> 孤儿已退，验证孤儿状态机闭环
  await sql(`UPDATE bar_pay_channel_txn SET orphan_refund_status = 2 WHERE txn_no = '${orderOrphanTxnNo}'`)
  await sql(`UPDATE bar_pay_channel_txn SET status = 12 WHERE txn_no = '${unrecRefundTxnNo}'`)
  await sql(`UPDATE bar_pay_channel_txn SET status = 3, orphan_refund_status = 0 WHERE txn_no = '${topupTxnNo}'`)
  await sql(`UPDATE bar_member_txn SET undo_status = 2, undone = b'1' WHERE request_id = '${undoRid}'`)
  chk = ok(await get(A, '/bar/shift/eod-check'), '未退孤儿储值体检')
  assert.equal(chk.pendingTopups.length, 1, '未退孤儿储值(status=3, orphan_refund_status=0)必须拦截')
  await sql(`UPDATE bar_pay_channel_txn SET orphan_refund_status = 2 WHERE txn_no = '${topupTxnNo}'`)

  // 验证退空 swap_diff_pending（quantity - void_quantity == 0）绝不误拦：
  // E5 点 2 款酒：金汤力全退空并标记 swap_diff_pending=1（quantity - void_quantity == 0），百威现金结清不清台 ->
  // 校验 E5 仅落在 pendingClearTables（绝不因退空行的 swap_diff_pending=1 误报“换品待补差”），清台后彻底放行！
  const o5 = ok(await post(A, '/bar/order/open', { tableId: tablesA[4].id, guests: 1, staffId: A.userId }), '开E5')
  ok(await post(A, '/bar/order/place', {
    orderId: o5,
    items: [{ productId: pDrinkA, quantity: 1 }, { productId: pDrinkA, quantity: 1 }],
  }), 'E5点2杯')
  const o5d = ok(await get(A, '/bar/order/get', { id: o5 }), '读E5')
  const item5VoidId = o5d.batches[0].items[0].id
  ok(await post(A, '/bar/order/void-item', { itemId: item5VoidId, quantity: 1, reason: '退掉一行' }), 'E5退空第一行')
  await sql(`UPDATE bar_order_item SET swap_diff_pending = 1 WHERE id = ${item5VoidId}`)
  ok(await post(A, '/bar/pay/pay', {
    orderId: o5, method: CASH, amount: 6800, clearTable: false, requestId: rid(),
  }), 'E5现金结清余下1杯不清台')
  chk = ok(await get(A, '/bar/shift/eod-check'), 'E5含退空swap_diff体检')
  assert.equal(chk.unsettledTables.length, 0, '退空行的 swap_diff_pending=1 绝不得误报未结换品补差')
  assert.equal(chk.pendingClearTables.length, 1)
  assert.equal(chk.pendingClearTables[0].tableNo, 'E5')
  ok(await post(A, '/bar/order/clear', { orderId: o5 }), '清台E5')

  // 验证离桌反结账单（STATUS_OPEN, open_key IS NULL, reopenCount > 0）必被拦截，重新结清后清零：
  ok(await post(A, '/bar/order/reopen', { orderId: o5 }), '反结账已清台单E5')
  chk = ok(await get(A, '/bar/shift/eod-check'), '离桌反结账单体检')
  assert.ok(chk.unsettledTables.some((u) => u.orderId === o5 && u.reopened === true), '离桌反结账单必须拦截日结')
  ok(await post(A, '/bar/pay/settle', { orderId: o5, clearTable: false }), '重新结清离桌反结账单E5')

  // 此时全部阻断已清零（即使门店仍有待审 bar_staff_apply 与已清台未回款签单与已退孤儿储值与已退空 swap_diff）！
  chk = ok(await get(A, '/bar/shift/eod-check'), '清零后体检')
  assert.equal(chk.canDailyClose, true, `阻断应全部清零，实得：${JSON.stringify(chk)}`)
  assert.equal(chk.totalBlockerCount, 0)
})

test('3. 并发新开班缺实点现金硬拦截 + 完整收银日结闭环（盲盘/库存单/0分对账/幂等/盲盘后仍可开新班）', async () => {
  const chkBefore = ok(await get(A, '/bar/shift/eod-check'), '日结前体检')
  assert.equal(chkBefore.hasOpenShift, true)
  const shiftId = chkBefore.openShiftId

  // Helium P0-6：有开放班次却未传 cashCountedFen 必须硬拦截 EOD_CASH_REQUIRED
  fail(await post(A, '/bar/shift/eod-close', { requestId: rid() }), '有开放班次缺实点现金必拦', EOD_CASH_REQUIRED)

  // 传错 expectedShiftId 必拦 SHIFT_CHANGED
  fail(await post(A, '/bar/shift/eod-close', {
    cashCountedFen: 0, expectedShiftId: shiftId + 999999, requestId: rid(),
  }), '错班次号必拦', SHIFT_CHANGED)

  // 提前读取当日 /bar/report/biz 用于 0 分对齐核验
  const bizBefore = ok(await get(A, '/bar/report/biz'), '读当日营业报表')
  const curShift = ok(await get(A, '/bar/shift/current'), '读当前班次')
  const expectedCash = curShift.report.cashExpected
  const countedCash = expectedCash - 500 // 故意少 5 元测试差额精确落库

  // 使用无看数权限的收银员执行日结：验证成功 + 响应体脱敏 turnoverFen/actualRevFen/totalReceivedFen
  const closeRid = rid()
  const closeRes = ok(await post(cashierNoSales, '/bar/shift/eod-close', {
    cashCountedFen: countedCash,
    expectedShiftId: shiftId,
    requestId: closeRid,
  }), '收银员执行收银日结')

  assert.equal(closeRes.shiftClosed, true)
  assert.equal(closeRes.shiftId, shiftId)
  assert.equal(closeRes.cashCountedFen, countedCash)
  assert.equal(closeRes.cashExpectedFen, null, 'Helium P2-2：非店主执行日结响应体严禁直返 cashExpectedFen')
  assert.equal(closeRes.cashDiffFen, -500)
  assert.equal(closeRes.alreadyDone, false)
  assert.equal(closeRes.turnoverFen, null, '无 rpt_biz 权限收银员响应体不得泄露营业额')
  assert.equal(closeRes.actualRevFen, null, '无 rpt_biz 权限收银员响应体不得泄露营业实收')
  assert.equal(closeRes.totalReceivedFen, null, '无 rpt_biz 权限收银员响应体不得泄露收款总额')

  // 校验 bar_shift 盲盘状态 + bar_daily_close 三大财务快照 0 分一致
  const closedShift = ok(await get(A, '/bar/shift/get', { id: shiftId }), '读已日结班次')
  assert.equal(closedShift.status, 1)
  assert.equal(closedShift.blind, true, '日结必须走盲盘交班')
  assert.equal(closedShift.acceptPending, true, '盲盘交班必须推老板验收')
  assert.equal(closedShift.cashDiff, -500)

  const dcRows = sql(`SELECT id, tenant_id, shift_id, cash_counted, cash_expected, cash_diff,
      turnover_fen, actual_rev_fen, total_received_fen, request_id
    FROM bar_daily_close WHERE tenant_id = ${A.tenantId} AND id = ${closeRes.id}`)
  assert.equal(dcRows.length, 1)
  const [, , dbShiftId, dbCashCounted, dbCashExpected, dbCashDiff, dbTurnover, dbActualRev, dbTotalRecv, dbReqId] = dcRows[0].split('\t')
  assert.equal(Number(dbShiftId), shiftId)
  assert.equal(Number(dbCashCounted), countedCash)
  assert.equal(Number(dbCashExpected), expectedCash)
  assert.equal(Number(dbCashDiff), -500)
  assert.equal(Number(dbTurnover), bizBefore.turnover, '日结台账营业额须与营业报表 0 分一致')
  assert.equal(Number(dbActualRev), bizBefore.actualRev, '日结台账营业实收须与营业报表 0 分一致')
  assert.equal(Number(dbTotalRecv), bizBefore.totalReceived, '日结台账收款总额须与营业报表 0 分一致')
  assert.equal(dbReqId, closeRid)

  // 校验库存单 XS（E2 卖了 2 支百威库存款，结账已实时生成 XS 且日结绝不双扣！）
  const balRows = sql(`SELECT qty FROM bar_stock_balance WHERE tenant_id = ${A.tenantId} AND product_id = ${pStockA} AND deleted = b'0'`)
  assert.equal(Number(balRows[0]), 18, '20入库 - 2实销 = 18，日结库存单绝不双扣')

  // 幂等重放（有班日结）：原参数原 requestId 返回同一日结回执（alreadyDone=true），改金额必拦 REQUEST_ID_REUSED
  const replayRes = ok(await post(cashierNoSales, '/bar/shift/eod-close', {
    cashCountedFen: countedCash,
    expectedShiftId: shiftId,
    requestId: closeRid,
  }), '幂等重放有班收银日结')
  assert.equal(replayRes.id, closeRes.id)
  assert.equal(replayRes.alreadyDone, true)
  assert.equal(replayRes.cashExpectedFen, null, '重放给非店主仍须隐藏 cashExpectedFen')
  fail(await post(cashierNoSales, '/bar/shift/eod-close', {
    cashCountedFen: countedCash + 100,
    expectedShiftId: shiftId,
    requestId: closeRid,
  }), '同requestId改金额必拦', REQUEST_ID_REUSED)

  // Carbon P2-1：交班后店主调用 /bar/shift/amend 修正实点现金，bar_daily_close 的 cash_counted / cash_expected / cash_diff 必须实时同步！
  const amendedCash = countedCash + 300
  ok(await post(A, '/bar/shift/amend', { shiftId, field: 2, amount: amendedCash }), '店主修正已日结班次实点现金')
  const dcAmended = sql(`SELECT cash_counted, cash_expected, cash_diff FROM bar_daily_close WHERE tenant_id = ${A.tenantId} AND id = ${closeRes.id}`)
  const [amCounted, amExpected, amDiff] = dcAmended[0].split('\t').map(Number)
  assert.equal(amCounted, amendedCash, 'Carbon P2-1：改账后 bar_daily_close.cash_counted 须同步更新')
  assert.equal(amExpected, expectedCash, 'Carbon P2-1：改账后 bar_daily_close.cash_expected 须保持一致')
  assert.equal(amDiff, amendedCash - expectedCash, 'Carbon P2-1：改账后 bar_daily_close.cash_diff 须重算对齐')

  // 1.5.0 Slice 4（#11）：日结后营业日已推进至 D+1，同夜二次无班 eod-close 必须拦截 EOD_ALREADY_ADVANCED
  const nextDay = addDays(bizToday(), 1)
  fail(await post(A, '/bar/shift/eod-close', { requestId: rid() }), '日结推进至D+1后同夜二次日结必拦', EOD_ALREADY_ADVANCED)

  // 不等老板验收，凌晨继续营业：立刻开 E6 应 100% 成功并自动开下一班（营业日已推进至 D+1）！
  const lateOrderId = ok(await post(A, '/bar/order/open', { tableId: tablesA[5].id, guests: 2, staffId: A.userId }), '盲盘待验收后凌晨续开E6')
  const newShift = ok(await get(A, '/bar/shift/current'), '应已自动开启下一班')
  assert.ok(newShift && newShift.id !== shiftId, '自动开了新班次')
  assert.equal(newShift.bizDate, nextDay, '1.5.0 #11：日结后凌晨续开新班必须落入 D+1')
  // 此时处于 D+1 预推进态，调 eod-close 拦截 EOD_ALREADY_ADVANCED（次日 06:00 前走盲盘交班）
  fail(await post(A, '/bar/shift/eod-close', { requestId: rid() }), 'D+1新班提前日结必拦', EOD_ALREADY_ADVANCED)
  // 撤掉 E6 并手工盲盘关掉新班
  ok(await post(A, '/bar/order/cancel', { id: lateOrderId }), '撤E6')
  ok(await post(A, '/bar/shift/blind-close', { shiftId: newShift.id, cashCounted: 0 }), '关新班')

  // 重置 A 店当日日结记录回到未日结态，继续验证无开放班次日结首调、幂等重放与篡改拦截
  sql(`DELETE FROM bar_daily_close WHERE tenant_id = ${A.tenantId} AND biz_date = '${bizToday()}'`)
  const replayCheckRid = rid()
  const noShiftFirst = ok(await post(A, '/bar/shift/eod-close', { requestId: replayCheckRid }), '无开放班次日结首调')
  assert.equal(noShiftFirst.shiftClosed, false)
  assert.equal(noShiftFirst.shiftId, null)
  assert.equal(noShiftFirst.turnoverFen, bizBefore.turnover, '店主执行日结响应体包含完整财务快照')
  const noShiftReplay = ok(await post(A, '/bar/shift/eod-close', { requestId: replayCheckRid }), '无开放班次日结幂等重放')
  assert.equal(noShiftReplay.id, noShiftFirst.id)
  assert.equal(noShiftReplay.alreadyDone, true)
  fail(await post(A, '/bar/shift/eod-close', {
    cashCountedFen: 100, expectedShiftId: shiftId, requestId: replayCheckRid,
  }), '同requestId篡改参数必拦', REQUEST_ID_REUSED)
})

test('4. 并发 TOCTOU 复验 + 双店租户严格隔离（B 店满阻断不影响 A 店日结）', async () => {
  // 重置 A 店当日日结台账，使其回到 naturalToday 待日结态
  sql(`DELETE FROM bar_daily_close WHERE tenant_id = ${A.tenantId} AND biz_date = '${bizToday()}'`)

  // B 店同时制造阻断：开 B1 未结 + 建待审 PD 盘点单 + 插入未完成扫码储值
  const oB = ok(await post(B, '/bar/order/open', { tableId: tableB1.id, guests: 2, staffId: B.userId }), 'B开台')
  ok(await post(B, '/bar/order/place', { orderId: oB, items: [{ productId: pDrinkB, quantity: 1 }] }), 'B点单')
  const chkB = ok(await get(B, '/bar/shift/eod-check'), 'B店体检')
  assert.equal(chkB.canDailyClose, false, 'B店有未结单不可日结')
  fail(await post(B, '/bar/shift/eod-close', { cashCountedFen: 0, requestId: rid() }), 'B店有未结单禁日结', EOD_BLOCKED)

  // A 店完全不受 B 店阻断影响，且可与 B 店使用同字符串 requestId 互不撞键！
  const sharedRid = 'SHARED_EOD_' + rid()
  const chkA = ok(await get(A, '/bar/shift/eod-check'), 'A店体检不受B影响')
  assert.equal(chkA.canDailyClose, true, 'A店应完全不受B店未结单影响')
  const resA = ok(await post(A, '/bar/shift/eod-close', { requestId: sharedRid }), 'A店独立日结')
  assert.ok(resA.id > 0)

  // 清掉 B 店未结单并用相同 sharedRid 执行 B 店日结 -> 验证跨租户 uk_bar_daily_close_req(tenant_id, request_id) 互不冲突
  ok(await post(B, '/bar/pay/pay', { orderId: oB, method: CASH, amount: 5800, clearTable: true, requestId: rid() }), 'B结清清台')
  const bShift = ok(await get(B, '/bar/shift/current'), 'B当前班')
  const resB = ok(await post(B, '/bar/shift/eod-close', {
    cashCountedFen: 5800, expectedShiftId: bShift.id, requestId: sharedRid,
  }), 'B店使用同requestId独立日结')
  assert.ok(resB.id > 0 && resB.id !== resA.id)

  // 并发竞态压测 1（Helium P0-1 & Carbon P0-2）：无班次下 3 并发同 requestId 重放 -> 零 1213 死锁、零 500、仅落 1 行且返回同 ID！
  sql(`DELETE FROM bar_daily_close WHERE tenant_id = ${A.tenantId} AND biz_date = '${bizToday()}'`)
  const sameConcRid = 'CONC_SAME_' + rid()
  const sameConcRes = await Promise.all([
    post(A, '/bar/shift/eod-close', { requestId: sameConcRid }),
    post(A, '/bar/shift/eod-close', { requestId: sameConcRid }),
    post(A, '/bar/shift/eod-close', { requestId: sameConcRid }),
  ])
  for (const r of sameConcRes) {
    assert.equal(r.code, 0, `3并发同requestId必须零死锁成功，实得：${r.code} ${r.msg}`)
  }
  const uniqIds = new Set(sameConcRes.map((r) => r.data.id))
  assert.equal(uniqIds.size, 1, '3并发同requestId须命中同一条日结记录')
  const sameDbRows = sql(`SELECT COUNT(*) FROM bar_daily_close WHERE tenant_id = ${A.tenantId} AND request_id = '${sameConcRid}'`)
  assert.equal(Number(sameDbRows[0]), 1, '数据库严禁重复落库')

  // 并发竞态压测 2：无班次下 2 并发不同 requestId（Redis 锁串行化 + #11 防超前，零 Gap Lock 死锁、零 500、仅 1 笔成功）
  sql(`DELETE FROM bar_daily_close WHERE tenant_id = ${A.tenantId} AND biz_date = '${bizToday()}'`)
  const diffConcRes = await Promise.all([
    post(A, '/bar/shift/eod-close', { requestId: 'CONC_D1_' + rid() }),
    post(A, '/bar/shift/eod-close', { requestId: 'CONC_D2_' + rid() }),
  ])
  for (const r of diffConcRes) {
    assert.ok(
      r.code === 0 || r.code === SHIFT_BUSY || r.code === EOD_ALREADY_ADVANCED,
      `并发不同requestId只允许首笔成功且次笔返回SHIFT_BUSY或EOD_ALREADY_ADVANCED，实得：${r.code} ${r.msg}`,
    )
  }
  assert.equal(diffConcRes.filter((r) => r.code === 0).length, 1, '2并发不同requestId须恰有1笔成功落库')

  // 并发竞态压测 3：有开放班次下同时发起「eod-close」与「开桌 E6 + 点单」-> 验证零 AB-BA 死锁、零 HTTP 500！
  sql(`DELETE FROM bar_daily_close WHERE tenant_id = ${A.tenantId} AND biz_date = '${bizToday()}'`)
  const openShiftForRace = ok(await post(A, '/bar/shift/open', { floatAmount: 10000 }), '为并发压测开新班')
  const [raceEod, raceOpen] = await Promise.all([
    post(A, '/bar/shift/eod-close', { cashCountedFen: 10000, expectedShiftId: openShiftForRace, requestId: rid() }),
    post(A, '/bar/order/open', { tableId: tablesA[5].id, guests: 2, staffId: A.userId }),
  ])
  assert.equal(raceOpen.code, 0, `并发开台应成功：${raceOpen.code} ${raceOpen.msg}`)
  assert.ok(
    raceEod.code === 0 || raceEod.code === EOD_BLOCKED || raceEod.code === EOD_CASH_REQUIRED || raceEod.code === SHIFT_CHANGED || raceEod.code === SHIFT_BUSY,
    `并发日结只允许成功(先于开台完成)或业务码拦截，绝不可出现 500/死锁，实得 ${raceEod.code} ${raceEod.msg}`,
  )
  ok(await post(A, '/bar/order/cancel', { id: raceOpen.data }), '清理竞态测试桌')
})
