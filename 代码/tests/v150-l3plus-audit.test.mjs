// v1.5.0 L3+ 守门审计缺陷全量 E2E + 前端逻辑回归测试
// 覆盖：
//   - P0-1：营业日对齐自然日（最后日结 45 天前新开班/自动开班落自然今日；凌晨提前推进 D+1 不倒退；漏结一晚次晚不并账；中间缺口日 catchup 补齐+幂等重放）
//   - P1-2：改批次下单人权限收紧（普通员工改已结单 PERM_DENIED、本人改 OPEN 单成功 + op_log 写入受影响点单业绩金额）
//   - P1-3：充值转单/改人与"无班日结"并发/提交后防 RR 写偏斜（eod-close 提交后转单或改人必拒）
//   - P1-4：今日充值三路走索引拆查合并（当营业日 + 跨日 undo_status=1 + 跨日在桌单，去重按 id 倒序）
//   - P1-5：带开放班一键补结 3 天 → shift_id/cash_* 落在首日（班次自身 bizDate），锚点行仅写 request_id，同 rid 重放 alreadyDone=true
//   - UX-1：TableTopupVO 返回 bizDate/mutable/immutableReason（当营业日未结=true，跨日/已日结=false 且带原因）
//   - UX-2：代金券抵清留桌（STATUS_OPEN + settled_mark）open-list 返回 clearReady=true；空开台/加新酒返回 clearReady=false
//   - UX-4：memberRid 按 `${cardId}:${amountFen}:${p}:${g}` 指纹防重放错号（同拆扣复用、改手填拆分自动轮换）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import {
  call, createShops, addStaff, setModules, sql, rid, bizToday, addDays,
} from './lib.mjs'
import { ridKeeper, buildMemberPayRidSig } from '../app/src/utils/rid.ts'

const WX = 1
const CASH = 3
const PERM_DENIED = 1100007000
const REQUEST_ID_REUSED = 1100017001

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what, code) => {
  if (code != null) assert.equal(r.code, code, `${what}期望错误码 ${code}，实得 ${r.code} ${r.msg}`)
  else assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`)
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, B, C
let waiterA1, waiterA2, adminA
let tableA1, tableA2, tableB1, tableB2, tableC1
let drinkA, drinkB, drinkC

before(async () => {
  ctx = await createShops(['A', 'B', 'C'], 'v150L3P')
  ;({ A, B, C } = ctx.shops)
  for (const s of [A, B, C]) {
    await setModules(ctx.root, s, ['member', 'perf', 'promo'], true)
    ok(await put(ctx.root, '/system/tenant/update', {
      id: s.tenantId, name: s.name, contactName: '自动测试', status: 0,
      packageId: s.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 15,
    }), '扩充账号上限')
  }

  waiterA1 = await addStaff(A, '服务员甲', { canCash: false, canAdmin: false })
  waiterA2 = await addStaff(A, '服务员乙', { canCash: false, canAdmin: false })
  adminA = await addStaff(A, '管理员丙', { canCash: true, canAdmin: true, canShift: true, canRefund: true })

  const areaA = ok(await post(A, '/bar/area/create', { name: 'A区' }), 'A建区')
  const tIdsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'L', start: 1, count: 2, seats: 4 }), 'A建桌')
  tableA1 = { id: tIdsA[0], no: 'L1' }
  tableA2 = { id: tIdsA[1], no: 'L2' }
  const catA = ok(await post(A, '/bar/category/create', { name: '调酒' }), 'A建类')
  drinkA = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '老式鸡尾酒', price: 8800 }), 'A建酒')

  const areaB = ok(await post(B, '/bar/area/create', { name: 'B区' }), 'B建区')
  const tIdsB = ok(await post(B, '/bar/table/batch-create', { areaId: areaB, prefix: 'M', start: 1, count: 2, seats: 4 }), 'B建桌')
  tableB1 = { id: tIdsB[0], no: 'M1' }
  tableB2 = { id: tIdsB[1], no: 'M2' }
  const catB = ok(await post(B, '/bar/category/create', { name: '啤酒' }), 'B建类')
  drinkB = ok(await post(B, '/bar/product/create', { categoryId: catB, name: '比利时白啤', price: 5000 }), 'B建酒')

  const areaC = ok(await post(C, '/bar/area/create', { name: 'C区' }), 'C建区')
  const [tIdC] = ok(await post(C, '/bar/table/batch-create', { areaId: areaC, prefix: 'N', start: 1, count: 1, seats: 4 }), 'C建桌')
  tableC1 = { id: tIdC, no: 'N1' }
  const catC = ok(await post(C, '/bar/category/create', { name: '烈酒' }), 'C建类')
  drinkC = ok(await post(C, '/bar/product/create', { categoryId: catC, name: '金汤力', price: 6000 }), 'C建酒')
})

after(async () => {
  if (ctx) await ctx.cleanup()
})

test('1. P0-1：滞后 45 天老店新开班对齐自然日 + 中间日缺台账 catchup 补齐与幂等重放', async () => {
  const naturalDay = bizToday()
  const dayM45 = addDays(naturalDay, -45)
  const dayM44 = addDays(naturalDay, -44)

  // 模拟 A 店最后一次日结在 45 天前（类似 11-15 -> 12-30）
  sql(`DELETE FROM bar_daily_close WHERE tenant_id = ${A.tenantId}`)
  sql(`INSERT INTO bar_daily_close
    (tenant_id, biz_date, shift_id, operator_id, turnover_fen, actual_rev_fen, total_received_fen, closed_at, request_id, close_source, create_time, update_time, deleted)
    VALUES (${A.tenantId}, '${dayM45}', NULL, ${A.userId}, 0, 0, 0, NOW(), 'P01_OLD_${Date.now()}', 1, NOW(), NOW(), b'0')`)

  // 看板 & eod-check：今日对齐 naturalDay，但仍告警滞后 44 天且 catchupFromBizDate = D-44
  const pulse = ok(await get(A, '/bar/work/pulse', { range: 'today' }), 'A查滞后看板')
  assert.equal(pulse.bizLagDays, 44, '看板须继续显示滞后 44 天')
  const chk = ok(await get(A, '/bar/shift/eod-check'), 'A查滞后体检')
  assert.equal(chk.bizDate, naturalDay)
  assert.equal(chk.catchupFromBizDate, dayM44)
  assert.equal(chk.bizLagDays, 44)

  // 无开放班下直接开台触发自动开班 -> bizDate 必须落 naturalDay（绝不落回 D-44）
  const oAuto = ok(await post(A, '/bar/order/open', { tableId: tableA1.id, guests: 2, staffId: A.userId }), 'A自动开班开台')
  const autoShift = ok(await get(A, '/bar/shift/current'), '查自动开班')
  assert.equal(autoShift.bizDate, naturalDay, 'P0-1：滞后 45 天老店自动开班必须落自然今日')
  ok(await post(A, '/bar/order/cancel', { id: oAuto }), '撤A1')
  ok(await post(A, '/bar/shift/blind-close', { shiftId: autoShift.id, cashCounted: 0 }), '盲盘关自动班')

  // 手动开班也必须落 naturalDay
  const manShift = ok(await post(A, '/bar/shift/open', { floatAmount: 0 }), 'A手动开班')
  const manInfo = ok(await get(A, '/bar/shift/current'), '查手动开班')
  assert.equal(manInfo.bizDate, naturalDay, 'P0-1：手动开班必须落自然今日')
  ok(await post(A, '/bar/shift/blind-close', { shiftId: manShift, cashCounted: 0 }), '关手动班')

  // 构造中间日缺台账场景：D-4 已结、D-3 漏结、D-2 已结、D-1 漏结 -> catchup 补齐 D-3 与 D-1 并跳过 D-2
  const dayM4 = addDays(naturalDay, -4)
  const dayM3 = addDays(naturalDay, -3)
  const dayM2 = addDays(naturalDay, -2)
  const dayM1 = addDays(naturalDay, -1)
  sql(`DELETE FROM bar_daily_close WHERE tenant_id = ${A.tenantId}`)
  sql(`INSERT INTO bar_daily_close
    (tenant_id, biz_date, shift_id, operator_id, turnover_fen, actual_rev_fen, total_received_fen, closed_at, request_id, close_source, create_time, update_time, deleted)
    VALUES
    (${A.tenantId}, '${dayM4}', NULL, ${A.userId}, 0, 0, 0, DATE_SUB(NOW(), INTERVAL 4 DAY), 'HOLE_D4_${Date.now()}', 1, NOW(), NOW(), b'0'),
    (${A.tenantId}, '${dayM2}', NULL, ${A.userId}, 555, 555, 555, DATE_SUB(NOW(), INTERVAL 2 DAY), 'HOLE_D2_${Date.now()}', 1, NOW(), NOW(), b'0')`)

  const chkHole = ok(await get(A, '/bar/shift/eod-check'), '中间缺口体检')
  assert.equal(chkHole.catchupFromBizDate, dayM3)
  assert.equal(chkHole.bizLagDays, 2, 'D-3 和 D-1 共缺 2 天台账')

  const holeRid = rid('hole')
  const holeRes = ok(await post(A, '/bar/shift/eod-catchup', { targetDate: naturalDay, requestId: holeRid }), '中间缺口一键补齐')
  assert.equal(holeRes.closedDays, 2, '仅补 D-3 与 D-1 共 2 天')
  assert.equal(holeRes.skippedDays, 1, '跳过已存在的 D-2')

  const chkClean = ok(await get(A, '/bar/shift/eod-check'), '补齐后复检')
  assert.equal(chkClean.bizLagDays, 0, '缺口补齐后滞后天数归零')

  // 同 rid 幂等重放一致
  const holeReplay = ok(await post(A, '/bar/shift/eod-catchup', { targetDate: naturalDay, requestId: holeRid }), '中间缺口同rid重放')
  assert.equal(holeReplay.alreadyDone, true)
  assert.equal(holeReplay.anchorId, holeRes.anchorId)

  // P1-A：滞后 > 366 天老店（400 天前有台账）在今晚做 1 次正常日结后，历史 399 天缺口绝不可被清零！
  const dayM400 = addDays(naturalDay, -400)
  const dayM399 = addDays(naturalDay, -399)
  sql(`DELETE FROM bar_daily_close WHERE tenant_id = ${A.tenantId}`)
  sql(`INSERT INTO bar_daily_close
    (tenant_id, biz_date, shift_id, operator_id, turnover_fen, actual_rev_fen, total_received_fen, closed_at, request_id, close_source, create_time, update_time, deleted)
    VALUES
    (${A.tenantId}, '${dayM400}', NULL, ${A.userId}, 0, 0, 0, DATE_SUB(NOW(), INTERVAL 400 DAY), 'P1A_OLD_${Date.now()}', 1, NOW(), NOW(), b'0'),
    (${A.tenantId}, '${naturalDay}', NULL, ${A.userId}, 0, 0, 0, NOW(), 'P1A_NOW_${Date.now()}', 1, NOW(), NOW(), b'0')`)
  const chk400 = ok(await get(A, '/bar/shift/eod-check'), 'P1-A超366天历史缺口复检')
  assert.equal(chk400.catchupFromBizDate, dayM399, 'P1-A：超 366 天老店今晚做 1 次日结后，catchupFrom 仍须锁定 D-399')
  assert.equal(chk400.bizLagDays, 399, 'P1-A：历史 399 天缺口绝不可蒸发')

  // P1-D：昨晚漏结 + 今晚已开班（openShift.bizDate = naturalDay）-> 仅补结至 naturalDay 不关闭今晚开放班次！
  sql(`DELETE FROM bar_daily_close WHERE tenant_id = ${A.tenantId}`)
  sql(`INSERT INTO bar_daily_close
    (tenant_id, biz_date, shift_id, operator_id, turnover_fen, actual_rev_fen, total_received_fen, closed_at, request_id, close_source, create_time, update_time, deleted)
    VALUES (${A.tenantId}, '${dayM2}', NULL, ${A.userId}, 0, 0, 0, DATE_SUB(NOW(), INTERVAL 2 DAY), 'P1D_INIT_${Date.now()}', 1, NOW(), NOW(), b'0')`)
  const tonightShift = ok(await post(A, '/bar/shift/open', { floatAmount: 5000 }), 'P1-D今夜开班')
  const histOnly = ok(await post(A, '/bar/shift/eod-catchup', {
    targetDate: naturalDay, requestId: rid('p1dhist'),
  }), 'P1-D营业中仅补结昨日不关今晚班')
  assert.equal(histOnly.closedDays, 1)
  assert.equal(histOnly.shiftClosed, false, 'P1-D：targetDate <= openShift.bizDate 绝不关闭今晚开放班')
  const stillOpen = ok(await get(A, '/bar/shift/current'), '查今晚班仍在营业')
  assert.equal(stillOpen && stillOpen.id, tonightShift, '今晚班次必须保持开放')
  ok(await post(A, '/bar/shift/blind-close', { shiftId: tonightShift, cashCounted: 5000 }), '关P1-D测试班')
})

test('2. P1-2：改批次下单人权限收紧（普通员工禁改已结单 PERM_DENIED，本人改 OPEN 单成功且 op_log 记业绩额）', async () => {
  const o1 = ok(await post(waiterA1, '/bar/order/open', { tableId: tableA1.id, guests: 2, staffId: waiterA1.id }), '服务员甲开L1')
  ok(await post(waiterA1, '/bar/order/place', {
    orderId: o1, items: [{ productId: drinkA, quantity: 2 }], requestId: rid('p12'),
  }), '甲点2杯88元')
  const detail = ok(await get(A, '/bar/order/get', { id: o1 }), '查L1详情')
  const batchId = detail.batches[0].id

  // 普通员工本人改 OPEN 单成功
  ok(await post(waiterA1, '/bar/order/batch/update-ordered-by', {
    batchId, orderedBy: waiterA2.id,
  }), '本人改OPEN单批次下单人应成功')

  // 核验 op_log 写入受影响的业绩金额（2 * 88 = ¥176）
  const logs = sql(`SELECT summary FROM bar_staff_op_log WHERE tenant_id = ${A.tenantId} AND target_id = ${batchId} ORDER BY id DESC LIMIT 1`)
  assert.equal(logs.length, 1)
  assert.ok(logs[0].includes('¥176'), `op_log 须记录受影响的点单业绩金额 ¥176，实得：${logs[0]}`)

  // 结清留桌（STATUS_PAID, open_key != null）
  ok(await post(adminA, '/bar/pay/pay', {
    orderId: o1, method: CASH, amount: 17600, clearTable: false, requestId: rid('p12pay'),
  }), '现金结清L1留桌')

  // 无 canAdmin 的员工（此时 waiterA2 是该批次本人）改已结单 -> 必须报 PERM_DENIED
  fail(await post(waiterA2, '/bar/order/batch/update-ordered-by', {
    batchId, orderedBy: waiterA1.id,
  }), '普通员工改本人已结单批次必拦', PERM_DENIED)

  // 具备 canAdmin 的管理员改已结单 -> 成功
  ok(await post(adminA, '/bar/order/batch/update-ordered-by', {
    batchId, orderedBy: waiterA1.id,
  }), '管理员改已结单批次成功')

  ok(await post(A, '/bar/order/clear', { orderId: o1 }), '清台L1')

  // P1-E：默认不自动清台留桌下，按品已付（paid_mark=true）的 STATUS_OPEN 批次同样必须拦截普通员工！
  const fullA = ok(await get(A, '/bar/shop-setting/full'), '读A参数')
  ok(await post(A, '/bar/shop-setting/params', { ...fullA.params, autoClearAfterPay: false }), 'A关闭自动清台')
  const o2 = ok(await post(waiterA1, '/bar/order/open', { tableId: tableA2.id, guests: 2, staffId: waiterA1.id }), '甲开L2')
  ok(await post(waiterA1, '/bar/order/place', {
    orderId: o2, items: [{ productId: drinkA, quantity: 1 }], requestId: rid('p1e'),
  }), '甲点L2一杯')
  const d2 = ok(await get(A, '/bar/order/get', { id: o2 }), '读L2详情')
  const b2Id = d2.batches[0].id
  const item2Id = d2.batches[0].items[0].id
  const cardA = ok(await post(A, '/bar/member/create', {
    phone: '136' + Date.now().toString().slice(-5) + '301', name: '留桌卡客',
  }), 'A建卡')
  ok(await post(A, '/bar/member/topup', {
    cardId: cardA, principal: 10000, gift: 0, payMethod: WX, requestId: rid('p1etp'),
  }), 'A卡充100')
  ok(await post(adminA, '/bar/member/pay', {
    orderId: o2, cardId: cardA, amount: 8800, clearTable: false, itemIds: [item2Id], requestId: rid('p1emp'),
  }), '按品会员卡付清L2留桌(STATUS_OPEN)')
  const d2After = ok(await get(A, '/bar/order/get', { id: o2 }), '复读L2状态')
  assert.equal(d2After.status, 0, '按品付清留桌后订单仍为 STATUS_OPEN')
  fail(await post(waiterA1, '/bar/order/batch/update-ordered-by', {
    batchId: b2Id, orderedBy: waiterA2.id,
  }), 'P1-E：默认留桌已付批次（STATUS_OPEN + paid_mark=true）普通员工必拦', PERM_DENIED)
  ok(await post(adminA, '/bar/order/batch/update-ordered-by', {
    batchId: b2Id, orderedBy: waiterA2.id,
  }), '管理员可改留桌已付批次下单人')
  ok(await post(A, '/bar/order/clear', { orderId: o2 }), '清台L2')
})

test('3. P1-3 + P1-4 + UX-1：充值转单/改人防无班日结写偏斜 + 今日充值三路索引合并 + TableTopupVO 可操作态', async () => {
  const naturalDay = bizToday()
  const yesterday = addDays(naturalDay, -1)

  const o1 = ok(await post(B, '/bar/order/open', { tableId: tableB1.id, guests: 2, staffId: B.userId }), 'B开M1')
  const o2 = ok(await post(B, '/bar/order/open', { tableId: tableB2.id, guests: 2, staffId: B.userId }), 'B开M2')

  // 1) 在 M1 充值一笔（当营业日未日结）
  const phone1 = '139' + Date.now().toString().slice(-5) + '101'
  const txnToday = ok(await post(B, '/bar/member/topup', {
    phone: phone1, name: '今日充客', principal: 10000, gift: 0, payMethod: WX,
    tableNo: tableB1.no, tableOrderId: o1, requestId: rid('tp1'),
  }), 'M1充值100')

  // 2) 构造跨营业日在桌充值单（关联在桌订单 o1，biz_date 改成昨天）
  const phone2 = '139' + Date.now().toString().slice(-5) + '102'
  const txnOldOnTable = ok(await post(B, '/bar/member/topup', {
    phone: phone2, name: '通宵跨日客', principal: 20000, gift: 0, payMethod: WX,
    tableNo: tableB1.no, tableOrderId: o1, requestId: rid('tp2'),
  }), 'M1跨日充值200')
  sql(`UPDATE bar_member_txn SET biz_date = '${yesterday}' WHERE tenant_id = ${B.tenantId} AND id = ${txnOldOnTable}`)

  // 3) 构造跨日无桌但 undo_status=1 退款中充值单（测 P1-4 三路合并）
  const phone3 = '139' + Date.now().toString().slice(-5) + '103'
  const txnUndoing = ok(await post(B, '/bar/member/topup', {
    phone: phone3, name: '退款中客', principal: 30000, gift: 0, payMethod: WX,
    requestId: rid('tp3'),
  }), '散充300')
  sql(`UPDATE bar_member_txn SET biz_date = '${yesterday}', undo_status = 1 WHERE tenant_id = ${B.tenantId} AND id = ${txnUndoing}`)

  // P1-4 + UX-1：校验 today-topups 返回三路合集、去重按 id 倒序，并带 bizDate/mutable/immutableReason
  const list = ok(await get(B, '/bar/member/today-topups'), '查B今日充值三路合集')
  const ids = list.map((x) => x.id)
  assert.ok(ids.includes(txnToday), '应包含当营业日充值单')
  assert.ok(ids.includes(txnOldOnTable), '应包含跨日在桌单关联充值')
  assert.ok(ids.includes(txnUndoing), '应包含跨日 undo_status=1 充值')
  assert.equal(ids.length, new Set(ids).size, '三路合并结果不可重复')
  for (let i = 1; i < ids.length; i++) {
    assert.ok(ids[i - 1] > ids[i], '必须按 id 倒序排列')
  }

  const voToday = list.find((x) => x.id === txnToday)
  assert.equal(voToday.bizDate, naturalDay)
  assert.equal(voToday.mutable, true, 'UX-1：当营业日未日结充值单 mutable 必须为 true')
  assert.equal(voToday.immutableReason, null)

  const voOld = list.find((x) => x.id === txnOldOnTable)
  assert.equal(voOld.bizDate, yesterday)
  assert.equal(voOld.mutable, false, 'UX-1：跨营业日充值单 mutable 必须为 false')
  assert.ok(voOld.immutableReason && voOld.immutableReason.includes(yesterday), 'UX-1：须返回不可操作原因')

  // 清理测试用的 undo_status=1 和桌台，再建一笔无桌散充测试 P1-3（无班日结 vs 并发改人/转单）
  sql(`UPDATE bar_member_txn SET undo_status = 0 WHERE tenant_id = ${B.tenantId} AND id = ${txnUndoing}`)
  ok(await post(B, '/bar/order/cancel', { id: o1 }), '撤M1')
  ok(await post(B, '/bar/order/cancel', { id: o2 }), '撤M2')
  const curShiftB = ok(await get(B, '/bar/shift/current'), '查B班次')
  if (curShiftB) {
    ok(await post(B, '/bar/shift/blind-close', { shiftId: curShiftB.id, cashCounted: 0 }), '关B班次进入无班态')
  }
  const staffB2 = await addStaff(B, 'B店收银乙', { canCash: true, canAdmin: true })

  // P1-3 并发验证 1：无班状态下并发触发 eod-close 与 update-staff -> 双向结果与 DB 状态严守不变量（零 500/死锁）
  const [rEod, rUpd] = await Promise.all([
    post(B, '/bar/shift/eod-close', { requestId: rid('p13eod') }),
    post(B, '/bar/member/topup/update-staff', { txnId: txnToday, operatorId: staffB2.id }),
  ])
  assert.equal(rEod.code, 0, `无班日结应成功，实得：${rEod.code} ${rEod.msg}`)
  const dbOpAfter = Number(sql(`SELECT operator_id FROM bar_member_txn WHERE tenant_id = ${B.tenantId} AND id = ${txnToday}`)[0])
  if (rUpd.code === 0) {
    assert.equal(dbOpAfter, staffB2.id, '若并发改人先于日结拿到 EOD 锁成功，DB 应为新下单人')
  } else {
    assert.notEqual(rUpd.code, 500, '并发改人被日结拦截不得报 500')
    assert.notEqual(dbOpAfter, staffB2.id, '并发改人被拒时 DB 绝不可被篡改')
  }

  // eod-close 提交后，再执行改人或转单（即使开了新桌）都必须被拒！
  fail(await post(B, '/bar/member/topup/update-staff', {
    txnId: txnToday, staffId: staffB2.id,
  }), 'P1-3：eod-close 提交后修改已日结充值单人员必拒')

  const oNew = ok(await post(B, '/bar/order/open', { tableId: tableB2.id, guests: 2, staffId: B.userId }), 'B日结后开新桌M2')
  fail(await post(B, '/bar/member/topup/transfer-table', {
    txnId: txnToday, targetOrderId: oNew,
  }), 'P1-3：eod-close 提交后对已日结充值单转单必拒')

  // P1-3 并发验证 2：新开班退回未日结态，并发触发 eod-close 与 transfer-table -> 零死锁、零 500、状态一致
  ok(await post(B, '/bar/order/cancel', { id: oNew }), '撤新桌M2')
  const postShiftB = ok(await get(B, '/bar/shift/current'), '查新班')
  if (postShiftB) {
    ok(await post(B, '/bar/shift/blind-close', { shiftId: postShiftB.id, cashCounted: 0 }), '关新班')
  }
  sql(`DELETE FROM bar_daily_close WHERE tenant_id = ${B.tenantId} AND biz_date = '${naturalDay}'`)
  const oRace = ok(await post(B, '/bar/order/open', { tableId: tableB2.id, guests: 2, staffId: B.userId }), 'B并发转单开桌M2')
  const raceShift = ok(await get(B, '/bar/shift/current'), '查并发班')
  if (raceShift) {
    // 先清台撤桌再测无班日结 vs 转单：这里直接把 oRace 留桌看 eod-close 与 transfer-table 并发零死锁
    const [rEod2, rTrf2] = await Promise.all([
      post(B, '/bar/shift/eod-close', { cashCountedFen: 0, expectedShiftId: raceShift.id, requestId: rid('p13eod2') }),
      post(B, '/bar/member/topup/transfer-table', { txnId: txnToday, targetOrderId: oRace }),
    ])
    assert.notEqual(rEod2.code, 500, `并发 eod-close 不得 500/死锁，实得 ${rEod2.code} ${rEod2.msg}`)
    assert.notEqual(rTrf2.code, 500, `并发 transfer-table 不得 500/死锁，实得 ${rTrf2.code} ${rTrf2.msg}`)
    ok(await post(B, '/bar/order/cancel', { id: oRace }), '撤并发桌M2')
    const sRem = ok(await get(B, '/bar/shift/current'), '查残余班')
    if (sRem) ok(await post(B, '/bar/shift/blind-close', { shiftId: sRem.id, cashCounted: 0 }), '关残余班')
  }
})

test('4. P1-5：带开放班补结 3 天 → 现金字段落首日（班次 bizDate），同 rid 重放 alreadyDone=true 且数据恒等', async () => {
  const naturalDay = bizToday()
  const dayM4 = addDays(naturalDay, -4)
  const dayM3 = addDays(naturalDay, -3)
  const dayM2 = addDays(naturalDay, -2)
  const dayM1 = addDays(naturalDay, -1)

  sql(`DELETE FROM bar_daily_close WHERE tenant_id = ${C.tenantId}`)
  sql(`INSERT INTO bar_daily_close
    (tenant_id, biz_date, shift_id, operator_id, turnover_fen, actual_rev_fen, total_received_fen, closed_at, request_id, close_source, create_time, update_time, deleted)
    VALUES (${C.tenantId}, '${dayM4}', NULL, ${C.userId}, 0, 0, 0, NOW(), 'P15_INIT_${Date.now()}', 1, NOW(), NOW(), b'0')`)

  // 开班（备用金 10000 分），置回 D-3 模拟 3 天前开放班，再现金收款 6000 分 -> cashExpected = 16000 分
  const shiftC = ok(await post(C, '/bar/shift/open', { floatAmount: 10000 }), 'C开班')
  sql(`UPDATE bar_shift SET biz_date = '${dayM3}' WHERE tenant_id = ${C.tenantId} AND id = ${shiftC}`)
  const oC = ok(await post(C, '/bar/order/open', { tableId: tableC1.id, guests: 2, staffId: C.userId }), 'C开N1')
  ok(await post(C, '/bar/order/place', {
    orderId: oC, items: [{ productId: drinkC, quantity: 1 }], requestId: rid('p15ord'),
  }), 'N1点60元酒')
  ok(await post(C, '/bar/pay/pay', {
    orderId: oC, method: CASH, amount: 6000, clearTable: true, requestId: rid('p15pay'),
  }), 'N1现金结清清台')

  // 实点现金 15700 分（差额 -300 分），一键补结 3 天 [D-3, D-2, D-1] -> targetDate = naturalDay
  const p15Rid = rid('p15')
  const res = ok(await post(C, '/bar/shift/eod-catchup', {
    targetDate: naturalDay, cashCountedFen: 15700, expectedShiftId: shiftC, requestId: p15Rid,
  }), 'C带开放班补结3天')
  assert.equal(res.closedDays, 3)
  assert.equal(res.shiftId, shiftC)
  assert.equal(res.cashCountedFen, 15700)
  assert.equal(res.cashExpectedFen, 16000)
  assert.equal(res.cashDiffFen, -300)

  const rows = sql(`SELECT biz_date, COALESCE(shift_id, 0), COALESCE(cash_counted, -1), COALESCE(cash_expected, -1), COALESCE(cash_diff, 999999), COALESCE(request_id, 'NULL')
    FROM bar_daily_close WHERE tenant_id = ${C.tenantId} AND biz_date IN ('${dayM3}', '${dayM2}', '${dayM1}') AND deleted = 0 ORDER BY biz_date ASC`)
  assert.equal(rows.length, 3)
  const [r1, r2, r3] = rows.map((line) => {
    const [bd, sid, cc, ce, cd, rq] = line.split('\t')
    return { bd, sid: Number(sid), cc: Number(cc), ce: Number(ce), cd: Number(cd), rq }
  })

  // 首日 D-3：班次 ID + 现金三字段全部落在此行
  assert.equal(r1.bd, dayM3)
  assert.equal(r1.sid, shiftC, 'P1-5：shift_id 必须落在首日 D-3')
  assert.equal(r1.cc, 15700)
  assert.equal(r1.ce, 16000)
  assert.equal(r1.cd, -300)
  assert.equal(r1.rq, 'NULL')

  // 中间日 D-2：全空
  assert.equal(r2.bd, dayM2)
  assert.equal(r2.sid, 0)
  assert.equal(r2.cc, -1)
  assert.equal(r2.rq, 'NULL')

  // 锚点日 D-1：仅写 request_id，不写班次和现金字段
  assert.equal(r3.bd, dayM1)
  assert.equal(r3.sid, 0, 'P1-5：锚点日 D-1 不得写班次现金差异')
  assert.equal(r3.cc, -1)
  assert.equal(r3.rq, p15Rid)

  // 同 rid 重放返回 alreadyDone=true 且班次现金字段恒等
  const replay = ok(await post(C, '/bar/shift/eod-catchup', {
    targetDate: naturalDay, cashCountedFen: 15700, expectedShiftId: shiftC, requestId: p15Rid,
  }), 'P1-5同rid重放')
  assert.equal(replay.alreadyDone, true)
  assert.equal(replay.shiftId, shiftC)
  assert.equal(replay.shiftClosed, true)
  assert.equal(replay.cashCountedFen, 15700)
  assert.equal(replay.cashExpectedFen, 16000)
  assert.equal(replay.cashDiffFen, -300)

  // 篡改实点现金必须拒
  fail(await post(C, '/bar/shift/eod-catchup', {
    targetDate: naturalDay, cashCountedFen: 16000, expectedShiftId: shiftC, requestId: p15Rid,
  }), 'P1-5同rid篡改现金必拦', REQUEST_ID_REUSED)
})

test('5. UX-2：代金券抵清留桌（STATUS_OPEN）open-list 返回 clearReady=true；空开台/续单返回 false', async () => {
  // 关闭付款后自动清台
  const fullC = ok(await get(C, '/bar/shop-setting/full'), '读C参数')
  ok(await post(C, '/bar/shop-setting/params', { ...fullC.params, autoClearAfterPay: false }), '关闭自动清台')

  // 创建 100 元代金券模板并给会员发券
  const tplId = ok(await post(C, '/bar/member/coupon-template-save', {
    name: 'UX2满抵百元券', couponType: 2, totalStock: 100, faceValue: 10000,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 7,
    thresholdMode: 0, thresholdAmount: 0, maxPerTable: 5,
    allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), '建百元代金券模板')
  const phone = '135' + Date.now().toString().slice(-5) + '202'
  const cardId = ok(await post(C, '/bar/member/create', { phone, name: '代金券客' }), '建会员卡')
  ok(await post(C, '/bar/member/coupon-issue', {
    cardIds: [cardId], items: [{ templateId: tplId, quantity: 1 }], requestId: rid('ux2iss'),
  }), '发代金券')
  const coupons = ok(await get(C, '/bar/member/coupons', { phone }), '查券码').filter((c) => c.templateId === tplId && c.status === 0)
  assert.ok(coupons.length >= 1)
  const voucherCode = coupons[0].code

  // 1) 刚开空台 -> clearReady 必须为 false（防空台变 pending_clear 或误自动撤台）
  const oV = ok(await post(C, '/bar/order/open', { tableId: tableC1.id, guests: 2, staffId: C.userId }), 'C开空台N1')
  let openList = ok(await get(C, '/bar/order/open-list'), '空台查open-list')
  let row = openList.find((x) => x.id === oV)
  assert.equal(row.status, 0)
  assert.equal(row.settled, false)
  assert.equal(row.clearReady, false, '空开台 clearReady 必须为 false')

  // 2) 点 1 杯 60 元 -> 未付清 clearReady 仍为 false
  ok(await post(C, '/bar/order/place', {
    orderId: oV, items: [{ productId: drinkC, quantity: 1 }], requestId: rid('ux2p1'),
  }), 'N1点60元酒')
  openList = ok(await get(C, '/bar/order/open-list'), '未付查open-list')
  row = openList.find((x) => x.id === oV)
  assert.equal(row.clearReady, false)

  // 3) 核销 100 元代金券全额抵清留桌（STATUS_OPEN, unpaid=0, batch.settled_mark=true）-> clearReady 必须为 true！
  const redeemRes = ok(await post(C, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: oV, codes: [voucherCode], confirmOverflow: true,
  }), '核销百元代金券抵清留桌')
  assert.equal(redeemRes.keptOpenSettled, true)

  openList = ok(await get(C, '/bar/order/open-list'), '代金券抵清留桌后查open-list')
  row = openList.find((x) => x.id === oV)
  assert.equal(row.status, 0, '留桌态仍为 STATUS_OPEN')
  assert.equal(row.settled, false)
  assert.equal(row.unpaid, 0)
  assert.equal(row.clearReady, true, 'UX-2：代金券抵清留桌后 open-list.clearReady 必须为 true 供地图标 pending_clear')

  // 4) 续单再加 1 杯 -> 有新欠款，clearReady 必须翻回 false！
  ok(await post(C, '/bar/order/place', {
    orderId: oV, items: [{ productId: drinkC, quantity: 1 }], requestId: rid('ux2p2'),
  }), 'N1续单60元')
  openList = ok(await get(C, '/bar/order/open-list'), '续单后查open-list')
  row = openList.find((x) => x.id === oV)
  assert.equal(row.clearReady, false, '续单产生新欠款后 clearReady 必须翻回 false')

  // 清理
  ok(await post(C, '/bar/pay/pay', {
    orderId: oV, method: CASH, amount: 6000, clearTable: true, requestId: rid('ux2clr'),
  }), '结清N1')
})

test('6. UX-4（实导真实 TS 函数）：memberRid 指纹覆盖 orderId/cardId/amountFen/本赠拆分/keepOpenItems 防撞号', async () => {
  // 直接导入并运行真实 utils/rid.ts 的 ridKeeper 与 buildMemberPayRidSig（杜绝静态字符串假通过）
  const keeper = ridKeeper()

  const sig1 = buildMemberPayRidSig(1001, 8, 10000, 6000, 4000, false, [501, 502])
  const r1 = keeper.get(sig1)
  assert.ok(r1.length > 10)
  // 1) 同订单、同拆分、同按品勾选（顺序打乱也归一化）超时重试 -> 必须沿用同一 rid
  const sig1Same = buildMemberPayRidSig(1001, 8, 10000, 6000, 4000, false, [502, 501])
  assert.equal(keeper.get(sig1Same), r1, '同参数超时重试必须沿用同一 rid')

  // 2) 改手填本金/赠金拆分 -> 必须轮换新 rid
  const sig2 = buildMemberPayRidSig(1001, 8, 10000, 7000, 3000, false, [501, 502])
  const r2 = keeper.get(sig2)
  assert.notEqual(r2, r1, '改手填本赠拆分后必须轮换新 rid')

  // 3) P2-A：切到另一张桌（orderId 变化）用同卡同金额同拆分 -> 必须轮换新 rid，绝不跨桌撞 REQUEST_ID_REUSED
  const sig3 = buildMemberPayRidSig(1002, 8, 10000, 7000, 3000, false, [501, 502])
  const r3 = keeper.get(sig3)
  assert.notEqual(r3, r2, 'P2-A：切桌(orderId变更)必须轮换新 rid')

  // 4) P2-A：按品分账换勾选明细（keepOpenItems 变化）同卡同额 -> 必须轮换新 rid
  const sig4 = buildMemberPayRidSig(1002, 8, 10000, 7000, 3000, false, [503])
  const r4 = keeper.get(sig4)
  assert.notEqual(r4, r3, 'P2-A：按品分账换明细(keepOpenItems变更)必须轮换新 rid')

  // 5) done() 后重算新号
  keeper.done()
  const r5 = keeper.get(sig4)
  assert.notEqual(r5, r4, 'done() 后必须生成新 rid')
})
