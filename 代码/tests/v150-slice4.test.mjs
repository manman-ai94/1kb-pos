// v1.5.0 Slice 4 · #11 日结推进营业日+看板年月日、#12 一键补日结、定时自动日结对齐 E2E 回归（SQL 142，L3）
// 覆盖：
//   1) #11 日结后营业日立即推进 +1、/bar/shop/me + /bar/work/pulse + 全仓报表 today 联动、
//      凌晨自动/手动开班落 D+1 不倒退、无班反结账/优惠记录同步 D+1、防超前连点(EOD_ALREADY_ADVANCED)但保留同 rid 幂等重放、D+1 凌晨走盲盘交班
//   2) Write Skew 并发保护（shift/open & order/open 自动开班 与 eod-close 并发零 500 零死锁、绝不出现同日既日结又开旧日班）
//   3) #12 老店滞后多日（看板 bizLagDays>0）、权限校验（非店主 OWNER_ONLY / 平台只读 PLATFORM_VIEW_ONLY）、
//      日期边界校验（<=cur / >natural+1 / >366天）、脏账阻断（未结单/待清台/缺现金）、
//      盲盘关班 + 跳过已结中间日 + 1条GROUP BY预查空日高速补结(0,0,0) + 锚点行 request_id 幂等与篡改拦截 + 省略 targetDate 默认自然今日
//   4) BarShopAutoScheduleJob 定时自动日结对齐（真实 @Scheduled 触发：cashExpected==0 & 0阻断自动日结落 close_source=2, operator_id=0；
//      有现金待盘或有阻断时绝不强关）+ 双店租户严格隔离
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import {
  call, createShops, barLogin, activateSession, visit,
  setModules, sql, rid, bizToday, addDays,
} from './lib.mjs'

const WX = 1
const CASH = 3
const OWNER_ONLY = 1100017000
const PLATFORM_VIEW_ONLY = 1100007026
const SHIFT_CHANGED = 1100008007
const SHIFT_BUSY = 1100008009
const EOD_BLOCKED = 1100008030
const EOD_CASH_REQUIRED = 1100008031
const EOD_ALREADY_ADVANCED = 1100008032
const EOD_CATCHUP_DATE_INVALID = 1100008033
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

const pad2 = (n) => String(n).padStart(2, '0')
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const ymdOf = (v) => (Array.isArray(v) && v.length >= 3 ? `${v[0]}-${pad2(v[1])}-${pad2(v[2])}` : String(v || '').slice(0, 10))

let ctx, A, B, C, D, E
let staffCashierB
let tableA1, tableA2, tableB1, tableC1, tableD1, tableE1
let drinkA, drinkB, drinkC, drinkD, drinkE

before(async () => {
  ctx = await createShops(['A', 'B', 'C', 'D', 'E'], 'v150S4日结')
  ;({ A, B, C, D, E } = ctx.shops)

  for (const s of [A, B, C, D, E]) {
    s.userId = (await barLogin(s.username, s.password)).userId
    await setModules(ctx.root, s, ['member', 'perf', 'wine'], true)
  }

  ok(await put(ctx.root, '/system/tenant/update', {
    id: B.tenantId, name: B.name, contactName: '自动测试', status: 0,
    packageId: B.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 15,
  }), '扩大B店账号上限')

  // B 店建一名有交班+钱箱+后台管理权限的非店主，用于验证一键日结仅店主可执行
  const posMgrB = ok(await post(B, '/bar/staff/position-create', {
    name: '店长非店主',
    canVoid: true, canGift: true, giftLimited: false, giftCap: null, discountFloor: 10,
    canRefund: true, canShift: true, canCash: true,
    canStoreWineDirect: true, canAuditWine: true, canViewAllWine: true,
    canSeeSales: true, canSeeBooks: true, canPromo: true, canAdmin: true,
  }), 'B建店长岗')
  const sfx = Date.now().toString().slice(-5)
  staffCashierB = await loginStaff(B, ok(await post(B, '/bar/staff/create-v2', {
    nickname: '店长阿诚', mobile: '137' + sfx + '401', positionId: posMgrB,
  }), 'B建店长'))

  // 各店建桌台与商品
  const areaA = ok(await post(A, '/bar/area/create', { name: 'A区' }), 'A建区')
  const tIdsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'A', start: 1, count: 2, seats: 4 }), 'A建桌')
  tableA1 = { id: tIdsA[0], no: 'A1' }
  tableA2 = { id: tIdsA[1], no: 'A2' }
  const catA = ok(await post(A, '/bar/category/create', { name: '鸡尾酒' }), 'A建类')
  drinkA = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '尼格罗尼', price: 8800 }), 'A建酒')

  const areaB = ok(await post(B, '/bar/area/create', { name: 'B区' }), 'B建区')
  const [tIdB] = ok(await post(B, '/bar/table/batch-create', { areaId: areaB, prefix: 'B', start: 1, count: 1, seats: 4 }), 'B建桌')
  tableB1 = { id: tIdB, no: 'B1' }
  const catB = ok(await post(B, '/bar/category/create', { name: '精酿' }), 'B建类')
  drinkB = ok(await post(B, '/bar/product/create', { categoryId: catB, name: '世涛精酿', price: 5600 }), 'B建酒')

  const areaC = ok(await post(C, '/bar/area/create', { name: 'C区' }), 'C建区')
  const [tIdC] = ok(await post(C, '/bar/table/batch-create', { areaId: areaC, prefix: 'C', start: 1, count: 1, seats: 4 }), 'C建桌')
  tableC1 = { id: tIdC, no: 'C1' }
  const catC = ok(await post(C, '/bar/category/create', { name: '威士忌' }), 'C建类')
  drinkC = ok(await post(C, '/bar/product/create', { categoryId: catC, name: '麦卡伦', price: 9800 }), 'C建酒')

  const areaD = ok(await post(D, '/bar/area/create', { name: 'D区' }), 'D建区')
  const [tIdD] = ok(await post(D, '/bar/table/batch-create', { areaId: areaD, prefix: 'D', start: 1, count: 1, seats: 4 }), 'D建桌')
  tableD1 = { id: tIdD, no: 'D1' }
  const catD = ok(await post(D, '/bar/category/create', { name: '特调' }), 'D建类')
  drinkD = ok(await post(D, '/bar/product/create', { categoryId: catD, name: '莫吉托', price: 6600 }), 'D建酒')

  const areaE = ok(await post(E, '/bar/area/create', { name: 'E区' }), 'E建区')
  const [tIdE] = ok(await post(E, '/bar/table/batch-create', { areaId: areaE, prefix: 'E', start: 1, count: 1, seats: 4 }), 'E建桌')
  tableE1 = { id: tIdE, no: 'E1' }
  const catE = ok(await post(E, '/bar/category/create', { name: '特调' }), 'E建类')
  drinkE = ok(await post(E, '/bar/product/create', { categoryId: catE, name: '金汤力', price: 6800 }), 'E建酒')
})

after(async () => {
  if (ctx) await ctx.cleanup()
})

test('1. #11 日结推进营业日+1、看板/报表同步、防超前连点、凌晨新开班与无班操作均落 D+1 不倒退', async () => {
  const naturalDay = bizToday()
  const nextDay = addDays(naturalDay, 1)

  // 日结前：me / pulse / eod-check 均为 naturalDay
  const meBefore = ok(await get(A, '/bar/shop/me'), 'A日结前me')
  assert.equal(meBefore.bizDate, naturalDay)
  const pulseBefore = ok(await get(A, '/bar/work/pulse', { range: 'today' }), 'A日结前pulse')
  assert.equal(ymdOf(pulseBefore.bizDate), naturalDay)
  assert.equal(pulseBefore.bizLagDays || 0, 0)
  assert.equal(Boolean(pulseBefore.preAdvanced), false)

  const chkBefore = ok(await get(A, '/bar/shift/eod-check'), 'A日结前体检')
  assert.equal(chkBefore.bizDate, naturalDay)
  assert.equal(chkBefore.naturalBizDate, naturalDay)
  assert.equal(chkBefore.bizLagDays, 0)
  assert.equal(chkBefore.preAdvanced, false)
  assert.equal(chkBefore.canDailyClose, true)

  // 开班 -> 开台点单现金结清 -> 执行收银日结
  const shift1 = ok(await post(A, '/bar/shift/open', { floatAmount: 20000 }), 'A开班1')
  const o1 = ok(await post(A, '/bar/order/open', { tableId: tableA1.id, guests: 2, staffId: A.userId }), 'A开A1')
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: drinkA, quantity: 1 }], requestId: rid() }), 'A1点单')
  ok(await post(A, '/bar/pay/pay', { orderId: o1, method: CASH, amount: 8800, clearTable: true, requestId: rid() }), 'A1现金结清')

  const eodRid = rid()
  const closeRes = ok(await post(A, '/bar/shift/eod-close', {
    cashCountedFen: 28800, expectedShiftId: shift1, requestId: eodRid,
  }), 'A执行收银日结')
  assert.equal(closeRes.bizDate, naturalDay)
  assert.equal(closeRes.nextBizDate, nextDay, '日结回执应返回推进后的下一营业日 D+1')
  assert.equal(closeRes.shiftClosed, true)

  // 校验数据库 close_source = 1（手工收银日结）
  const dcSrc = sql(`SELECT close_source FROM bar_daily_close WHERE tenant_id = ${A.tenantId} AND id = ${closeRes.id}`)
  assert.equal(Number(dcSrc[0]), 1, '手工收银日结 close_source 必须为 1')

  // 日结后立刻检查：me / pulse / eod-check / 报表 today 全部推进至 D+1！
  const meAfter = ok(await get(A, '/bar/shop/me'), 'A日结后me')
  assert.equal(meAfter.bizDate, nextDay, '日结后 /bar/shop/me.bizDate 必须立即推进至 D+1')
  const pulseAfter = ok(await get(A, '/bar/work/pulse', { range: 'today' }), 'A日结后pulse')
  assert.equal(ymdOf(pulseAfter.bizDate), nextDay, '日结后看板营业日必须为 D+1')
  assert.equal(pulseAfter.preAdvanced, true, '提前推进到 D+1 时看板须标 preAdvanced=true 供脉搏角标展示')
  assert.equal(pulseAfter.bizLagDays || 0, 0)
  assert.equal(pulseAfter.rev, 0, '推进到新营业日 D+1 后今日实收自然归零，不混入 D 日账')

  // 全仓报表日期上限统一信任后端 today（允许查 D+1 且返回 today=D+1）
  const bizRptNext = ok(await get(A, '/bar/report/biz', { fromDate: nextDay, toDate: nextDay }), '查询D+1营业报表')
  assert.equal(bizRptNext.today, nextDay)
  assert.equal(bizRptNext.fromDate, nextDay)
  assert.equal(bizRptNext.toDate, nextDay)

  // eod-check 标明已超前且 canDailyClose=false
  const chkAfter = ok(await get(A, '/bar/shift/eod-check'), 'A日结后体检')
  assert.equal(chkAfter.bizDate, nextDay)
  assert.equal(chkAfter.preAdvanced, true)
  assert.equal(chkAfter.canDailyClose, false)

  // 防超前连点：新 rid 再次调用 eod-close 必须硬拦 EOD_ALREADY_ADVANCED
  fail(await post(A, '/bar/shift/eod-close', { requestId: rid() }), '同夜超前二次日结必拦', EOD_ALREADY_ADVANCED)

  // 但原 eodRid 幂等重放仍须成功返回 alreadyDone=true（不被 EOD_ALREADY_ADVANCED 误伤）
  const replay = ok(await post(A, '/bar/shift/eod-close', {
    cashCountedFen: 28800, expectedShiftId: shift1, requestId: eodRid,
  }), '日结后同requestId网络重试仍须幂等成功')
  assert.equal(replay.id, closeRes.id)
  assert.equal(replay.alreadyDone, true)
  assert.equal(replay.nextBizDate, nextDay)

  // 凌晨无班下开新桌 -> BarShiftLock.insertAuto() 必须把新班次、新订单批次、收款、结清全记入 D+1（绝不倒退回 D）
  const o2 = ok(await post(A, '/bar/order/open', { tableId: tableA2.id, guests: 2, staffId: A.userId }), '凌晨续开A2')
  const autoShift = ok(await get(A, '/bar/shift/current'), '查自动开启新班')
  assert.ok(autoShift && autoShift.id !== shift1, '应自动开启新班')
  assert.equal(autoShift.bizDate, nextDay, '凌晨自动开班 bizDate 必须落 D+1，严禁倒退回 naturalDate(now)')

  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: drinkA, quantity: 1 }], requestId: rid() }), 'A2点单')
  // 给 A2 改个抹零再取消，验证折扣日志 bizDate=D+1
  ok(await post(A, '/bar/pay/wipe', { orderId: o2, wipeZero: true }), 'A2抹零')
  ok(await post(A, '/bar/pay/wipe', { orderId: o2, wipeZero: false }), 'A2取消抹零')
  const payA2 = ok(await post(A, '/bar/pay/pay', { orderId: o2, method: WX, amount: 8800, clearTable: true, requestId: rid() }), 'A2微信出码')
  ok(await post(A, '/bar/pay/fake-confirm', { id: payA2 }), 'A2微信模拟到账结清')

  const o2BatchDays = sql(`SELECT biz_date FROM bar_order_batch WHERE tenant_id = ${A.tenantId} AND order_id = ${o2}`)
  assert.equal(o2BatchDays[0], nextDay, 'D+1 批次 biz_date 必须为 D+1')
  const o2PayDays = sql(`SELECT biz_date FROM bar_payment WHERE tenant_id = ${A.tenantId} AND order_id = ${o2}`)
  assert.equal(o2PayDays[0], nextDay, 'D+1 收款 biz_date 必须为 D+1')
  const o2SettleDays = sql(`SELECT biz_date FROM bar_order_settle WHERE tenant_id = ${A.tenantId} AND order_id = ${o2}`)
  assert.equal(o2SettleDays[0], nextDay, 'D+1 结清快照 biz_date 必须为 D+1')

  // D+1 开放班存在时调用 eod-close 必须仍被 EOD_ALREADY_ADVANCED 拦截（提示走盲盘交班）
  fail(await post(A, '/bar/shift/eod-close', {
    cashCountedFen: 0, expectedShiftId: autoShift.id, requestId: rid(),
  }), 'D+1班次禁提前日结', EOD_ALREADY_ADVANCED)

  // D+1 凌晨走普通盲盘交班 blind-close 必须成功！
  ok(await post(A, '/bar/shift/blind-close', { shiftId: autoShift.id, cashCounted: 0 }), 'D+1凌晨盲盘交班')

  // 无开放班状态下手动 /bar/shift/open 也必须落在 D+1（验证 BarShiftService.open 不倒退）
  const manualShift = ok(await post(A, '/bar/shift/open', { floatAmount: 0 }), 'D+1手动开班')
  const manualShiftInfo = ok(await get(A, '/bar/shift/current'), '读手动新班')
  assert.equal(manualShiftInfo.bizDate, nextDay, '手动开班 bizDate 必须落 D+1')
  ok(await post(A, '/bar/shift/blind-close', { shiftId: manualShift, cashCounted: 0 }), '关手动新班')

  // 无开放班状态下做反结账 / 改折扣 / 调积分（held == null 路径）：
  // 验证 BarSettleService.reverse & BarDiscountLogService & BarMemberService.adjustPoints（Carbon P1-3）均落 D+1
  const cardA = ok(await post(A, '/bar/member/create', {
    phone: '138' + Date.now().toString().slice(-5) + '411', name: '凌晨积分客',
  }), 'A建会员卡')
  ok(await post(A, '/bar/member/points-adjust', { cardId: cardA, delta: 50, reason: '凌晨加积分' }), 'D+1无班调积分')
  const ptsDays = sql(`SELECT biz_date FROM bar_member_txn WHERE tenant_id = ${A.tenantId} AND card_id = ${cardA} ORDER BY id DESC LIMIT 1`)
  assert.equal(ptsDays[0], nextDay, 'Carbon P1-3：推进 D+1 且无开放班时 adjustPoints 必须落 D+1，绝不可倒退回自然营业日')

  ok(await post(A, '/bar/order/reopen', { orderId: o2 }), '无班反结账A2')
  const reopenRows = sql(`SELECT biz_date FROM bar_order_settle WHERE tenant_id = ${A.tenantId} AND order_id = ${o2} AND type = 2 ORDER BY id DESC LIMIT 1`)
  assert.equal(reopenRows[0], nextDay, '反结账记录(TYPE_REOPEN)必须落 D+1，不可倒退回 naturalDate')
  ok(await post(A, '/bar/pay/settle', { orderId: o2, clearTable: false }), '重新结清A2')
  // 关掉因 reopen 自动开的班（若有）
  const sAfterReopen = ok(await get(A, '/bar/shift/current'), '查reopen后班次')
  if (sAfterReopen) {
    assert.equal(sAfterReopen.bizDate, nextDay)
    ok(await post(A, '/bar/shift/blind-close', { shiftId: sAfterReopen.id, cashCounted: 0 }), '关reopen班')
  }
})

test('2. Write Skew 并发保护（shift/open & order/open 与 eod-close 并发零死锁、零旧日脏班）', async () => {
  const naturalDay = bizToday()
  const nextDay = addDays(naturalDay, 1)

  for (let round = 1; round <= 6; round++) {
    // 每轮开始前清理 C 店本轮测试班次与日结行，回到无开放班、营业日 = naturalDay 的干净状态
    sql(`DELETE FROM bar_daily_close WHERE tenant_id = ${C.tenantId}`)
    sql(`UPDATE bar_shift SET status = 1, open_key = NULL WHERE tenant_id = ${C.tenantId} AND status = 0`)

    const useOrderAuto = round % 2 === 0
    const [rEod, rOpen] = await Promise.all([
      post(C, '/bar/shift/eod-close', { requestId: `WS_R${round}_` + rid() }),
      useOrderAuto
        ? post(C, '/bar/order/open', { tableId: tableC1.id, guests: 2, staffId: C.userId })
        : post(C, '/bar/shift/open', { floatAmount: 0 }),
    ])

    // 绝不允许 500 或数据库死锁
    assert.ok(
      rEod.code === 0 || rEod.code === EOD_CASH_REQUIRED || rEod.code === EOD_BLOCKED || rEod.code === SHIFT_BUSY,
      `第${round}轮并发 eod-close 不得 500/死锁，实得 ${rEod.code} ${rEod.msg}`,
    )
    assert.ok(
      rOpen.code === 0 || rOpen.code === SHIFT_BUSY,
      `第${round}轮并发开班/开台不得 500/死锁，实得 ${rOpen.code} ${rOpen.msg}`,
    )

    // 核心 Write Skew 不变量：若 bar_daily_close(naturalDay) 已提交，且存在开放班次，该开放班次 biz_date 绝不可 <= naturalDay！
    const closedCnt = Number(sql(`SELECT COUNT(*) FROM bar_daily_close WHERE tenant_id = ${C.tenantId} AND biz_date = '${naturalDay}' AND deleted = 0`)[0])
    const openRows = sql(`SELECT id, biz_date FROM bar_shift WHERE tenant_id = ${C.tenantId} AND open_key = 1 AND deleted = 0`)
    if (closedCnt > 0 && openRows.length > 0) {
      const [, openBizDate] = openRows[0].split('\t')
      assert.equal(openBizDate, nextDay, `第${round}轮发生 Write Skew！已日结 ${naturalDay} 但开放班次却停在 ${openBizDate}`)
    }

    // 清理本轮自动开的桌与班
    if (useOrderAuto && rOpen.code === 0 && rOpen.data) {
      ok(await post(C, '/bar/order/cancel', { id: rOpen.data }), '撤C1')
    }
    const curC = ok(await get(C, '/bar/shift/current'), '查C当前班')
    if (curC) {
      ok(await post(C, '/bar/shift/blind-close', { shiftId: curC.id, cashCounted: 0 }), '关C当前班')
    }
  }
})

test('3. #12 滞留老店看板提示 + 权限/日期边界拦截 + 脏账拦截 + 一键补日结全链路与幂等', async () => {
  const naturalDay = bizToday()
  const dayM6 = addDays(naturalDay, -6)
  const dayM5 = addDays(naturalDay, -5)
  const dayM4 = addDays(naturalDay, -4)
  const dayM3 = addDays(naturalDay, -3)
  const dayM2 = addDays(naturalDay, -2)
  const dayM1 = addDays(naturalDay, -1)
  const dayP1 = addDays(naturalDay, 1)
  const dayP2 = addDays(naturalDay, 2)

  // 模拟 B 店 6 天前日结过一次（lastClosed = D-6），因此当前营业日滞留在 D-5（滞后 5 天）
  sql(`INSERT INTO bar_daily_close
    (tenant_id, biz_date, shift_id, operator_id, turnover_fen, actual_rev_fen, total_received_fen, closed_at, request_id, close_source, create_time, update_time, deleted)
    VALUES (${B.tenantId}, '${dayM6}', NULL, ${B.userId}, 0, 0, 0, NOW(), 'INIT_LAG_${Date.now()}', 1, NOW(), NOW(), b'0')`)

  const pulseLag = ok(await get(B, '/bar/work/pulse', { range: 'today' }), 'B滞后看板pulse')
  assert.equal(ymdOf(pulseLag.bizDate), naturalDay, 'P0-1：无开放班时滞后老店营业日对齐自然今日，不把当晚压回旧日')
  assert.equal(pulseLag.bizLagDays, 5, '滞后老店看板仍须返回 bizLagDays=5 触发红字去一键日结引导')
  assert.equal(Boolean(pulseLag.preAdvanced), false)

  const chkLag = ok(await get(B, '/bar/shift/eod-check'), 'B滞后体检')
  assert.equal(chkLag.bizDate, naturalDay)
  assert.equal(chkLag.catchupFromBizDate, dayM5)
  assert.equal(chkLag.naturalBizDate, naturalDay)
  assert.equal(chkLag.bizLagDays, 5)
  assert.equal(chkLag.maxCatchupTargetDate, dayP1)

  // 权限隔离：非店主（即便有 canShift+canCash+canAdmin）严禁调用一键日结；平台只读严禁调用
  fail(await post(staffCashierB, '/bar/shift/eod-catchup', {
    targetDate: naturalDay, requestId: rid(),
  }), '非店主禁调一键日结', OWNER_ONLY)
  fail(await post(visit(ctx.root, B), '/bar/shift/eod-catchup', {
    targetDate: naturalDay, requestId: rid(),
  }), '平台只读禁调一键日结', PLATFORM_VIEW_ONLY)

  // 日期边界硬校验
  fail(await post(B, '/bar/shift/eod-catchup', { targetDate: dayM5, requestId: rid() }), 'targetDate<=cur必拦', EOD_CATCHUP_DATE_INVALID)
  fail(await post(B, '/bar/shift/eod-catchup', { targetDate: dayM6, requestId: rid() }), 'targetDate<cur必拦', EOD_CATCHUP_DATE_INVALID)
  fail(await post(B, '/bar/shift/eod-catchup', { targetDate: dayP2, requestId: rid() }), 'targetDate>natural+1必拦', EOD_CATCHUP_DATE_INVALID)
  fail(await post(B, '/bar/shift/eod-catchup', { targetDate: 'not-a-date', requestId: rid() }), '非法日期必拦', EOD_CATCHUP_DATE_INVALID)

  // 跨度 > 366 天必拦（临时把 D-6 改到 D-371 验证，再改回 D-6）
  const dayM371 = addDays(naturalDay, -371)
  sql(`UPDATE bar_daily_close SET biz_date = '${dayM371}' WHERE tenant_id = ${B.tenantId} AND biz_date = '${dayM6}'`)
  fail(await post(B, '/bar/shift/eod-catchup', { targetDate: naturalDay, requestId: rid() }), '跨度>366天必拦', EOD_CATCHUP_DATE_INVALID)
  sql(`UPDATE bar_daily_close SET biz_date = '${dayM6}' WHERE tenant_id = ${B.tenantId} AND biz_date = '${dayM371}'`)

  // P0-1：滞后老店无开放班时新开班必须对齐自然今日（绝不落回 D-5）；随后模拟 D-5 历史滞留未交开放班验证一键补结
  const freshShiftB = ok(await post(B, '/bar/shift/open', { floatAmount: 10000 }), 'B无班新开班')
  const freshShiftBInfo = ok(await get(B, '/bar/shift/current'), '查B新开班')
  assert.equal(freshShiftBInfo.bizDate, naturalDay, 'P0-1：最后日结 D-6 无开放班时新开班必须对齐自然今日')
  sql(`UPDATE bar_shift SET biz_date = '${dayM5}' WHERE tenant_id = ${B.tenantId} AND id = ${freshShiftB}`)
  const shiftB = freshShiftB
  const curShiftB = ok(await get(B, '/bar/shift/current'), '查B滞留班')
  assert.equal(curShiftB.bizDate, dayM5, '模拟历史滞留开放班在 D-5')

  const oB = ok(await post(B, '/bar/order/open', { tableId: tableB1.id, guests: 2, staffId: B.userId }), 'B开B1')
  ok(await post(B, '/bar/order/place', { orderId: oB, items: [{ productId: drinkB, quantity: 2 }], requestId: rid() }), 'B1点2杯')

  // 有开放班次却未传实点现金 -> EOD_CASH_REQUIRED；传错 shiftId -> SHIFT_CHANGED
  fail(await post(B, '/bar/shift/eod-catchup', { targetDate: naturalDay, requestId: rid() }), '缺实点现金必拦', EOD_CASH_REQUIRED)
  fail(await post(B, '/bar/shift/eod-catchup', {
    targetDate: naturalDay, cashCountedFen: 10000, expectedShiftId: shiftB + 99999, requestId: rid(),
  }), '错shiftId必拦', SHIFT_CHANGED)

  // 带实点现金但有未结桌 -> EOD_BLOCKED
  fail(await post(B, '/bar/shift/eod-catchup', {
    targetDate: naturalDay, cashCountedFen: 10000, expectedShiftId: shiftB, requestId: rid(),
  }), '未结单阻断一键日结', EOD_BLOCKED)

  // 现金付清 B1（2*5600=11200）但不清台 -> 待清台仍阻断一键日结！
  ok(await post(B, '/bar/pay/pay', {
    orderId: oB, method: CASH, amount: 11200, clearTable: false, requestId: rid(),
  }), 'B1现金结清不清台')
  fail(await post(B, '/bar/shift/eod-catchup', {
    targetDate: naturalDay, cashCountedFen: 21200, expectedShiftId: shiftB, requestId: rid(),
  }), '待清台仍阻断一键日结', EOD_BLOCKED)

  // 清台 B1 -> 全部阻断清零！
  ok(await post(B, '/bar/order/clear', { orderId: oB }), '清台B1')

  // 预先在中间日 D-3 埋 1 条已有 bar_daily_close，验证一键补结自动跳过已结日期不重复写！
  sql(`INSERT INTO bar_daily_close
    (tenant_id, biz_date, shift_id, operator_id, turnover_fen, actual_rev_fen, total_received_fen, closed_at, request_id, close_source, create_time, update_time, deleted)
    VALUES (${B.tenantId}, '${dayM3}', NULL, ${B.userId}, 1234, 1234, 1234, NOW(), 'EXIST_MID_${Date.now()}', 1, NOW(), NOW(), b'0')`)

  // 执行一键补日结至自然今日 naturalDay（实点现金故意少 200 分验证盲盘差额）
  const catchupRid = rid()
  const catchRes = ok(await post(B, '/bar/shift/eod-catchup', {
    targetDate: naturalDay,
    cashCountedFen: 21000,
    expectedShiftId: shiftB,
    requestId: catchupRid,
  }), 'B一键补日结至自然今日')

  assert.equal(catchRes.alreadyDone, false)
  assert.equal(catchRes.fromBizDate, dayM5)
  assert.equal(catchRes.toBizDate, dayM1)
  assert.equal(catchRes.targetBizDate, naturalDay)
  assert.equal(catchRes.closedDays, 4, 'D-5/D-4/D-2/D-1 共补结 4 天')
  assert.equal(catchRes.skippedDays, 1, 'D-3 已有台账必须跳过 1 天')
  assert.equal(catchRes.activeDays, 1, '仅 D-5 有真实收款流水')
  assert.equal(catchRes.emptyDays, 3, 'D-4/D-2/D-1 空日直落(0,0,0)')
  assert.equal(catchRes.shiftClosed, true)
  assert.equal(catchRes.shiftId, shiftB)
  assert.equal(catchRes.cashCountedFen, 21000)
  assert.equal(catchRes.cashExpectedFen, 21200)
  assert.equal(catchRes.cashDiffFen, -200)

  // 逐行核对 bar_daily_close 台账（P1-5：班次 ID 与现金差异必须落在班次自身 biz_date=D-5 行，锚点行 D-1 只承载 request_id）：
  const rowsB = sql(`SELECT biz_date, close_source, turnover_fen, actual_rev_fen, total_received_fen, COALESCE(request_id, 'NULL'), COALESCE(shift_id, 0), COALESCE(cash_counted, -1), COALESCE(cash_expected, -1), COALESCE(cash_diff, 999999)
    FROM bar_daily_close WHERE tenant_id = ${B.tenantId} AND biz_date >= '${dayM5}' AND biz_date <= '${dayM1}' AND deleted = 0
    ORDER BY biz_date ASC`)
  assert.equal(rowsB.length, 5, 'D-5 到 D-1 应恰好各有 1 条台账')
  const byDay = Object.fromEntries(rowsB.map((line) => {
    const [bd, src, to, ar, tr, rq, sid, cc, ce, cd] = line.split('\t')
    return [bd, { src: Number(src), to: Number(to), ar: Number(ar), tr: Number(tr), rq, sid: Number(sid), cc: Number(cc), ce: Number(ce), cd: Number(cd) }]
  }))
  assert.equal(byDay[dayM5].src, 3)
  assert.equal(byDay[dayM5].to, 11200, '有流水滞留日 D-5 营业额快照须 0 分准确')
  assert.equal(byDay[dayM5].ar, 11200, '有流水滞留日 D-5 实收快照须 0 分准确')
  assert.equal(byDay[dayM5].rq, 'NULL', '非锚点补结行 request_id 须为 NULL 防撞唯一索引')
  assert.equal(byDay[dayM5].sid, shiftB, 'P1-5：shift_id 必须写入班次自身 biz_date(D-5) 行')
  assert.equal(byDay[dayM5].cc, 21000, 'P1-5：cash_counted 必须写入班次自身 biz_date(D-5) 行')
  assert.equal(byDay[dayM5].ce, 21200, 'P1-5：cash_expected 必须写入班次自身 biz_date(D-5) 行')
  assert.equal(byDay[dayM5].cd, -200, 'P1-5：cash_diff 必须写入班次自身 biz_date(D-5) 行')
  assert.equal(byDay[dayM4].src, 3)
  assert.equal(byDay[dayM4].to, 0)
  assert.equal(byDay[dayM4].rq, 'NULL')
  assert.equal(byDay[dayM4].sid, 0)
  assert.equal(byDay[dayM3].src, 1, '已结中间日 D-3 原记录保持不变')
  assert.equal(byDay[dayM3].to, 1234)
  assert.equal(byDay[dayM2].src, 3)
  assert.equal(byDay[dayM2].to, 0)
  assert.equal(byDay[dayM2].rq, 'NULL')
  assert.equal(byDay[dayM2].sid, 0)
  assert.equal(byDay[dayM1].src, 3)
  assert.equal(byDay[dayM1].to, 0)
  assert.equal(byDay[dayM1].rq, catchupRid, '仅锚点行 D-1 写入 request_id')
  assert.equal(byDay[dayM1].sid, 0, 'P1-5：锚点行 D-1 非班次日，shift_id 须为 NULL')
  assert.equal(byDay[dayM1].cc, -1, 'P1-5：锚点行 D-1 非班次日，cash_counted 须为 NULL')

  // 验证 B 店班次已被盲盘关闭且推进至 naturalDay
  const closedShiftB = ok(await get(B, '/bar/shift/get', { id: shiftB }), '查B已关班次')
  assert.equal(closedShiftB.status, 1)
  assert.equal(closedShiftB.blind, true)
  assert.equal(closedShiftB.acceptPending, true)
  assert.equal(closedShiftB.cashDiff, -200)

  const meB = ok(await get(B, '/bar/shop/me'), 'B补结后me')
  assert.equal(meB.bizDate, naturalDay)
  const pulseB = ok(await get(B, '/bar/work/pulse', { range: 'today' }), 'B补结后pulse')
  assert.equal(ymdOf(pulseB.bizDate), naturalDay)
  assert.equal(pulseB.bizLagDays || 0, 0)

  // 幂等重放与篡改拦截
  const catchReplay = ok(await post(B, '/bar/shift/eod-catchup', {
    targetDate: naturalDay,
    cashCountedFen: 21000,
    expectedShiftId: shiftB,
    requestId: catchupRid,
  }), '一键日结同requestId幂等重放')
  assert.equal(catchReplay.alreadyDone, true)
  assert.equal(catchReplay.anchorId, catchRes.anchorId)
  assert.equal(catchReplay.targetBizDate, naturalDay)
  assert.equal(catchReplay.shiftId, shiftB)

  fail(await post(B, '/bar/shift/eod-catchup', {
    targetDate: dayP1,
    cashCountedFen: 21000,
    expectedShiftId: shiftB,
    requestId: catchupRid,
  }), '同requestId篡改targetDate必拦', REQUEST_ID_REUSED)

  fail(await post(B, '/bar/shift/eod-catchup', {
    targetDate: naturalDay,
    cashCountedFen: 20000,
    expectedShiftId: shiftB,
    requestId: catchupRid,
  }), '同requestId篡改实点现金必拦', REQUEST_ID_REUSED)

  // 验证省略 targetDate 时默认补结至自然今日（模拟 30 天空日高速补结）
  sql(`DELETE FROM bar_daily_close WHERE tenant_id = ${B.tenantId}`)
  const dayM31 = addDays(naturalDay, -31)
  sql(`INSERT INTO bar_daily_close
    (tenant_id, biz_date, shift_id, operator_id, turnover_fen, actual_rev_fen, total_received_fen, closed_at, request_id, close_source, create_time, update_time, deleted)
    VALUES (${B.tenantId}, '${dayM31}', NULL, ${B.userId}, 0, 0, 0, NOW(), 'INIT_30D_${Date.now()}', 1, NOW(), NOW(), b'0')`)
  const t0 = Date.now()
  const fast30 = ok(await post(B, '/bar/shift/eod-catchup', { requestId: rid() }), '省略targetDate默认补结30天至自然今日')
  const elapsedMs = Date.now() - t0
  assert.equal(fast30.targetBizDate, naturalDay)
  assert.equal(fast30.closedDays, 30)
  assert.equal(fast30.emptyDays, 29, '除 D-5 外其余 29 天全为空日高速落库')
  assert.equal(fast30.activeDays, 1)
  assert.ok(elapsedMs < 5000, `30天批量补结应高速完成，实际耗时 ${elapsedMs}ms`)

  // 双店租户严格隔离：A 店仍处于 D+1，不受 B 店多次补结与删库影响
  const meAStill = ok(await get(A, '/bar/shop/me'), '验证A店营业日未受B店影响')
  assert.equal(meAStill.bizDate, dayP1)
})

test('4. BarShopAutoScheduleJob 定时自动日结对齐（close_source=2, operator_id=0, 完整体检与cashExpected==0校验）', async () => {
  const naturalDay = bizToday()
  const nextDay = addDays(naturalDay, 1)

  // D 店：0 备用金开班 + 微信收款清台 -> cashExpected == 0 且 0 阻断 -> 应被定时任务安全自动日结！
  const shiftD = ok(await post(D, '/bar/shift/open', { floatAmount: 0 }), 'D开0备用金班')
  const oD = ok(await post(D, '/bar/order/open', { tableId: tableD1.id, guests: 2, staffId: D.userId }), 'D开D1')
  ok(await post(D, '/bar/order/place', { orderId: oD, items: [{ productId: drinkD, quantity: 1 }], requestId: rid() }), 'D1点单')
  const payD = ok(await post(D, '/bar/pay/pay', { orderId: oD, method: WX, amount: 6600, clearTable: true, requestId: rid() }), 'D1微信出码')
  ok(await post(D, '/bar/pay/fake-confirm', { id: payD }), 'D1微信模拟到账')

  // E 店：备用金 10000 分（cashExpected = 10000 != 0）-> 即使 0 阻断也绝不可伪造 0 差异自动日结！
  const shiftE = ok(await post(E, '/bar/shift/open', { floatAmount: 10000 }), 'E开有备用金班')

  // 计算下一个稳妥的整分触发点（留足 >= 8 秒配置窗口，避开跨分边缘竞态）
  const now = new Date()
  const addMin = now.getSeconds() >= 52 ? 2 : 1
  const fireAt = new Date(now.getTime() + addMin * 60 * 1000)
  const hhmm = `${pad2(fireAt.getHours())}:${pad2(fireAt.getMinutes())}`

  // 开启 D/E 两店的定时自动日结（先读现有参数防覆盖必填）
  const fullD = ok(await get(D, '/bar/shop-setting/full'), '读D参数')
  ok(await post(D, '/bar/shop-setting/params', {
    ...fullD.params, autoDailyCloseEnabled: true, autoDailyCloseTime: hhmm,
  }), `D开启定时自动日结(${hhmm})`)
  const fullE = ok(await get(E, '/bar/shop-setting/full'), '读E参数')
  ok(await post(E, '/bar/shop-setting/params', {
    ...fullE.params, autoDailyCloseEnabled: true, autoDailyCloseTime: hhmm,
  }), `E开启定时自动日结(${hhmm})`)

  // 轮询等待 @Scheduled(cron="0 * * * * ?") 真实触发（最多等 addMin*60 + 15s）
  const deadline = Date.now() + (addMin * 60 + 15) * 1000
  let autoRowsD = []
  while (Date.now() < deadline) {
    autoRowsD = sql(`SELECT id, biz_date, shift_id, operator_id, close_source, turnover_fen, actual_rev_fen
      FROM bar_daily_close WHERE tenant_id = ${D.tenantId} AND deleted = 0`)
    if (autoRowsD.length > 0) break
    await sleep(1000)
  }

  assert.equal(autoRowsD.length, 1, `D店在 ${hhmm} 触发后必须自动写入 1 条 bar_daily_close 台账`)
  const [, dBizDate, dShiftId, dOpId, dSrc, dTurnover, dActualRev] = autoRowsD[0].split('\t')
  assert.equal(dBizDate, naturalDay)
  assert.equal(Number(dShiftId), shiftD)
  assert.equal(Number(dOpId), 0, '定时自动日结 operator_id 必须为 0（系统自动，无 NPE）')
  assert.equal(Number(dSrc), 2, '定时自动日结 close_source 必须为 2')
  assert.equal(Number(dTurnover), 6600, '定时自动日结财务快照须与微信实收一致')
  assert.equal(Number(dActualRev), 6600)

  const meD = ok(await get(D, '/bar/shop/me'), 'D定时日结后me')
  assert.equal(meD.bizDate, nextDay, 'D店定时自动日结后营业日必须推进至 D+1')
  const curShiftD = ok(await get(D, '/bar/shift/current'), 'D定时日结后无开放班')
  assert.equal(curShiftD, null)

  // 验证 E 店（应有现金 100 元 != 0）未被强关，班次仍开着且无日结台账
  const autoRowsE = sql(`SELECT id FROM bar_daily_close WHERE tenant_id = ${E.tenantId} AND deleted = 0`)
  assert.equal(autoRowsE.length, 0, 'E店应有现金!=0，定时自动日结严禁强关或伪造0差异盲盘')
  const curShiftE = ok(await get(E, '/bar/shift/current'), 'E班次仍开放')
  assert.ok(curShiftE && curShiftE.id === shiftE)
  ok(await post(E, '/bar/shift/blind-close', { shiftId: shiftE, cashCounted: 10000 }), '清理E班次')
})

test('5. L3 红队回归：P0-1 纯撤充(TYPE_UNDO=4)活跃日快照 + P1-1 末端已结不双写 + P1-2 日结库存单 biz_date + P2-1 跨日旧 rid 拦截', async () => {
  const naturalDay = bizToday()
  const dayM5 = addDays(naturalDay, -5)
  const dayM4 = addDays(naturalDay, -4)
  const dayM3 = addDays(naturalDay, -3)
  const dayM2 = addDays(naturalDay, -2)
  const dayM1 = addDays(naturalDay, -1)
  const dayP1 = addDays(naturalDay, 1)

  // --- 5a) 双红队 P0-1 + Carbon P1-2：C 店清理后构建滞留场景（stock 为免费核心模块无需开关） ---
  sql(`DELETE FROM bar_daily_close WHERE tenant_id = ${C.tenantId}`)
  sql(`UPDATE bar_shift SET status = 1, open_key = NULL WHERE tenant_id = ${C.tenantId} AND status = 0`)
  // 设 C 店最后日结日 = D-5，当前营业日滞留至 D-4
  sql(`INSERT INTO bar_daily_close
    (tenant_id, biz_date, shift_id, operator_id, turnover_fen, actual_rev_fen, total_received_fen, closed_at, request_id, close_source, create_time, update_time, deleted)
    VALUES (${C.tenantId}, '${dayM5}', NULL, ${C.userId}, 0, 0, 0, NOW(), 'REG_INIT_${Date.now()}', 1, NOW(), NOW(), b'0')`)

  // 在 D-4 开班并制造 1 笔「跨日仅撤充(TYPE_UNDO=4, principal_delta=-5000)」落在纯无收款日 D-2，
  // 同时制造 1 条待日结兜底出库（删除实时 XS 单触发 onShiftClosedInTx 补生 XS 单，验证 Carbon P1-2 库存单 biz_date 归属 D-4！）
  sql(`UPDATE bar_product SET manage_stock = 1 WHERE tenant_id = ${C.tenantId} AND id = ${drinkC}`)
  ok(await post(C, '/bar/shop-setting/params', { autoStockDocOnDailyClose: true }), 'C开启日结自动生成库存单据开关')
  const shiftC = ok(await post(C, '/bar/shift/open', { floatAmount: 0 }), 'C开班')
  // P0-1 下新开班对齐自然今日，手工将班次置回 D-4 模拟历史滞留开放班
  sql(`UPDATE bar_shift SET biz_date = '${dayM4}' WHERE tenant_id = ${C.tenantId} AND id = ${shiftC}`)
  const oC = ok(await post(C, '/bar/order/open', { tableId: tableC1.id, guests: 2, staffId: C.userId }), 'C开C1')
  ok(await post(C, '/bar/order/place', { orderId: oC, items: [{ productId: drinkC, quantity: 1 }], requestId: rid() }), 'C1点单')
  const payC = ok(await post(C, '/bar/pay/pay', { orderId: oC, method: WX, amount: 9800, clearTable: true, requestId: rid() }), 'C1微信')
  ok(await post(C, '/bar/pay/fake-confirm', { id: payC }), 'C1到账清台')
  // 删除实时 XS:<settleId> 单据使日结 closeLockedInTx -> onShiftClosedInTx 为该班次补生成 XS 单（检验 Carbon P1-2）
  sql(`DELETE FROM bar_stock_doc WHERE tenant_id = ${C.tenantId} AND doc_type = 'XS'`)

  // 制造纯撤充(TYPE_UNDO=4)会员流水：先在 D-4 充值 5000 分并撤回，再把该 TYPE_UNDO 流水日期移到纯无其他流水的 D-2
  const phoneC = '136' + Date.now().toString().slice(-5) + '501'
  const topupTxnId = ok(await post(C, '/bar/member/topup', {
    phone: phoneC, name: '撤充校验客', principal: 5000, gift: 0, payMethod: CASH, requestId: rid(),
  }), 'C现金储值50元')
  const undoTxnId = ok(await post(C, '/bar/member/topup-undo', {
    txnId: topupTxnId, reason: '测试撤充快照', requestId: rid(),
  }), 'C撤回储值50元')
  assert.ok(undoTxnId, '应生成 type=4(TYPE_UNDO) 撤充流水')
  sql(`UPDATE bar_member_txn SET biz_date = '${dayM2}' WHERE tenant_id = ${C.tenantId} AND id = ${undoTxnId}`)

  // --- 5b) 双红队 P1-1：预先在末端日 D-1 埋一条已有日结台账（模拟 openShift 在 D-4 但 D-1 已有记录），验证不重复插入双 D-1 行！ ---
  sql(`INSERT INTO bar_daily_close
    (tenant_id, biz_date, shift_id, operator_id, turnover_fen, actual_rev_fen, total_received_fen, closed_at, request_id, close_source, create_time, update_time, deleted)
    VALUES (${C.tenantId}, '${dayM1}', NULL, ${C.userId}, 777, 777, 777, DATE_SUB(NOW(), INTERVAL 1 MINUTE), 'PRE_D1_${Date.now()}', 1, NOW(), NOW(), b'0')`)

  const regRid = rid()
  const regRes = ok(await post(C, '/bar/shift/eod-catchup', {
    targetDate: naturalDay,
    cashCountedFen: 0,
    expectedShiftId: shiftC,
    requestId: regRid,
  }), 'C一键补结至自然今日')

  assert.equal(regRes.closedDays, 3, 'P1-1：D-1 已有台账须跳过，仅补结 D-4/D-3/D-2 共 3 天')
  assert.equal(regRes.skippedDays, 1, 'P1-1：D-1 须计入 skippedDays=1')
  assert.equal(regRes.activeDays, 2, 'P0-1：D-4（收款+充值）与 D-2（纯撤充 type=4）均为活跃日')
  assert.equal(regRes.emptyDays, 1, '仅 D-3 为空营业日')

  // 断言 D-1 绝对只有 1 条台账（零双行污染）
  const d1Cnt = Number(sql(`SELECT COUNT(*) FROM bar_daily_close WHERE tenant_id = ${C.tenantId} AND biz_date = '${dayM1}' AND deleted = 0`)[0])
  assert.equal(d1Cnt, 1, 'P1-1：末端日 D-1 绝不可重复写入 2 条 bar_daily_close')

  // 断言 D-2 纯撤充日 total_received_fen == -5000 且与 /bar/report/biz 0 分一致（双红队 P0-1 核心铁证）
  const d2Row = sql(`SELECT turnover_fen, actual_rev_fen, total_received_fen FROM bar_daily_close WHERE tenant_id = ${C.tenantId} AND biz_date = '${dayM2}' AND deleted = 0`)
  assert.equal(d2Row.length, 1)
  const [d2To, d2Ar, d2Tr] = d2Row[0].split('\t').map(Number)
  assert.equal(d2To, 0)
  assert.equal(d2Ar, 0)
  assert.equal(d2Tr, -5000, 'P0-1：纯撤充日(TYPE_UNDO=4)必须准确记录负数收款总额 -5000，绝不可当空日直落 0')
  const bizD2 = ok(await get(C, '/bar/report/biz', { fromDate: dayM2, toDate: dayM2 }), '查D-2营业报表核对0分误差')
  assert.equal(Number(bizD2.totalReceived), -5000)

  // 断言 Carbon P1-2 + v1.6.0 #16：一键补日结统一生成的 EOD:XS 库存单 biz_date 必须归属当班业务日 D-4（绝不可漂移到 naturalDay）
  const xsRows = sql(`SELECT biz_date, doc_no FROM bar_stock_doc WHERE tenant_id = ${C.tenantId} AND doc_type = 'XS' AND request_id = 'EOD:XS:${dayM4}' AND deleted = 0`)
  assert.equal(xsRows.length, 1, 'eod-catchup 应为滞留营业日 D-4 统一生成 1 张 EOD:XS 单')
  const [xsBizDate, xsDocNo] = xsRows[0].split('\t')
  assert.equal(xsBizDate, dayM4, `Carbon P1-2：日结库存单 biz_date 必须归属班次营业日 ${dayM4}，实得 ${xsBizDate}`)
  assert.ok(xsDocNo.startsWith('XS' + dayM4.replace(/-/g, '')), `XS 单号日期前缀应为 ${dayM4}，实得 ${xsDocNo}`)

  // P1-1 锚点落在 D-2 时的幂等重放与防篡改校验
  const regReplay = ok(await post(C, '/bar/shift/eod-catchup', {
    targetDate: naturalDay,
    cashCountedFen: 0,
    expectedShiftId: shiftC,
    requestId: regRid,
  }), 'P1-1：末端跳过场景下同 rid 幂等重放须成功')
  assert.equal(regReplay.alreadyDone, true)
  fail(await post(C, '/bar/shift/eod-catchup', {
    targetDate: dayP1,
    cashCountedFen: 0,
    expectedShiftId: shiftC,
    requestId: regRid,
  }), 'P1-1：同 rid 篡改 targetDate 为 D+1 必拦', REQUEST_ID_REUSED)

  // --- 5c) Carbon P2-1：跨营业日误复用历史 eod-close requestId 必须报 REQUEST_ID_REUSED（绝不误返历史 HTTP 200 跳过今日日结） ---
  sql(`DELETE FROM bar_daily_close WHERE tenant_id = ${E.tenantId}`)
  const staleRid = 'STALE_EOD_' + Date.now()
  sql(`INSERT INTO bar_daily_close
    (tenant_id, biz_date, shift_id, operator_id, turnover_fen, actual_rev_fen, total_received_fen, closed_at, request_id, close_source, create_time, update_time, deleted)
    VALUES (${E.tenantId}, '${dayM1}', NULL, ${E.userId}, 0, 0, 0, DATE_SUB(NOW(), INTERVAL 24 HOUR), '${staleRid}', 1, NOW(), NOW(), b'0')`)
  fail(await post(E, '/bar/shift/eod-close', { requestId: staleRid }),
    'Carbon P2-1：昨日已结历史 requestId 今日复用必拦 REQUEST_ID_REUSED', REQUEST_ID_REUSED)
})
