// v1.0.2 工作台待清台总览与一键清台、预订编辑与取消定金、存酒入库审核并入管理审批、今日订单补字段与复台/全退 回归测试
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

const WX = 1, CASH = 3
let ctx, A, waiter, manager, salesman
const p = {}
const T = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

before(async () => {
  ctx = await createShops(['A'], 'v102工作台预订审批订单测试')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['wine'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '卡座区' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'Q', start: 1, count: 8, seats: 4 }), '建桌台')
  ids.forEach((id, i) => { T['Q' + (i + 1)] = id })
  const cat = ok(await post(A, '/bar/category/create', { name: '洋酒' }), '建分类')
  p.whisky = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '山崎12年', price: 158000 }), '建威士忌')
  p.beer = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '精酿白啤', price: 6800 }), '建啤酒')
  waiter = await addStaff(A, '外场小吴', { canCash: false, canVoid: false, canAdmin: false, extPerms: { tableWineStoreOther: true } })
  manager = await addStaff(A, '店长老陈', { canCash: true, canVoid: true, canAdmin: true, canRefund: true, extPerms: { tableWineStoreOther: true } })
  salesman = await addStaff(A, '营销阿敏', { canCash: true })
})

after(async () => { if (ctx) await ctx.cleanup() })

test('#1/#7 工作台待清台总览(clear-board)与逐桌一键清台(clear-batch)：区分可清台与拼台未结/挂审阻塞，部分成功零误清', async () => {
  // Q1：已结清无阻塞 -> 可清台
  const o1 = ok(await post(A, '/bar/order/open', { tableId: T.Q1, guests: 2 }), '开台Q1')
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), 'Q1点单')
  ok(await post(A, '/bar/pay/pay', { orderId: o1, method: CASH, amount: 6800, clearTable: false, requestId: rid() }), 'Q1结清不清台')

  // Q2：拼台主单已结清，但拼1仍在消费 -> 整桌进阻塞区，严禁一键清台误清
  const o2Main = ok(await post(A, '/bar/order/open', { tableId: T.Q2, guests: 2 }), '开台Q2主单')
  const o2Sub = ok(await post(A, '/bar/order/sub-open', { id: o2Main, guests: 2 }), '开台Q2拼1')
  ok(await post(A, '/bar/order/place', { orderId: o2Main, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), 'Q2主单点单')
  ok(await post(A, '/bar/order/place', { orderId: o2Sub, items: [{ productId: p.beer, quantity: 2 }], requestId: rid() }), 'Q2拼1点单')
  ok(await post(A, '/bar/pay/pay', { orderId: o2Main, method: CASH, amount: 6800, clearTable: false, requestId: rid() }), 'Q2主单结清')

  // Q3：有挂审退品 -> 进阻塞区 blockType=approval
  const o3 = ok(await post(A, '/bar/order/open', { tableId: T.Q3, guests: 2 }), '开台Q3')
  ok(await post(A, '/bar/order/place', { orderId: o3, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), 'Q3点单')
  const o3Detail = ok(await get(A, '/bar/order/get', { id: o3 }), '查Q3明细')
  const itemId3 = o3Detail.batches[0].items[0].id
  ok(await post(waiter, '/bar/order/void-submit', { itemId: itemId3, quantity: 1, reason: '客人点错' }), 'Q3外场提交退品挂审')

  const board = ok(await get(A, '/bar/order/clear-board'), '拉取待清台总览')
  assert.ok(board.clearable.some((x) => x.tableId === T.Q1 && x.tableNo === 'Q1'), 'Q1 必须在可清台区')
  const q2Block = board.blocked.find((x) => x.tableId === T.Q2)
  assert.ok(q2Block && q2Block.blockType === 'order' && q2Block.unpaidAmount === 13600, 'Q2 必须在阻塞区且精确返回拼台未结金额')
  const q3Block = board.blocked.find((x) => x.tableId === T.Q3)
  assert.ok(q3Block && q3Block.blockType === 'approval' && q3Block.pendingApprovalCount === 1, 'Q3 必须在阻塞区标待审核')

  // 一键清台同时传 Q1/Q2/Q3 -> 必须部分成功：只清 Q1，跳过 Q2 与 Q3 并返回明确原因
  const batchRes = ok(await post(waiter, '/bar/order/clear-batch', { tableIds: [T.Q1, T.Q2, T.Q3] }), '一键批量清台')
  assert.equal(batchRes.clearedTables, 1, '只清掉真正可清的 Q1')
  assert.deepEqual(batchRes.clearedTableNos, ['Q1'])
  assert.equal(batchRes.skipped.length, 2, 'Q2 与 Q3 必须被安全跳过')
  assert.ok(batchRes.skipped.some((x) => x.tableNo === 'Q2'), '跳过名单包含 Q2')
  assert.ok(batchRes.skipped.some((x) => x.tableNo === 'Q3'), '跳过名单包含 Q3')

  // 重复点击已空的 Q1 幂等返回 0 不报错
  const batchAgain = ok(await post(waiter, '/bar/order/clear-batch', { tableIds: [T.Q1] }), '重复清台幂等')
  assert.equal(batchAgain.clearedTables, 0)
  assert.equal(batchAgain.skipped.length, 0)
})

test('#4 预订编辑与取消定金：非店主编辑绝不覆写 11 位真手机号(P0-4)、换桌安全、无定金禁没收、有定金区分退/没收', async () => {
  const fullPhone = '13899887766'
  const r1 = ok(await post(A, '/bar/reserve/create', {
    tableId: T.Q4, name: '周先生', phone: fullPhone, guests: 4, arriveTime: '21:30',
    deposit: 0, staffId: salesman.userId, remark: '老客', requestId: rid()
  }), '建无定金预订')

  // 外场看列表只拿尾号不拿全号
  const wList = ok(await get(waiter, '/bar/reserve/list'), '外场查预订')
  const wRow = wList.find((x) => x.id === r1)
  assert.equal(wRow.phone, null, 'P0-4 非店主绝不下发完整手机号')
  assert.equal(wRow.phoneTail, '7766')

  // 外场编辑称呼、人数、到店时间、备注并换桌到 Q5（未勾 updatePhone）
  ok(await post(waiter, '/bar/reserve/update', {
    id: r1, name: '周总', guests: 6, arriveTime: '22:00', remark: '加冰桶', targetTableId: T.Q5
  }), '外场编辑并换桌')

  // 店主查回来确认 11 位真手机号与原营销归属分毫未损且换桌生效
  const oList = ok(await get(A, '/bar/reserve/list'), '店主查预订')
  const oRow = oList.find((x) => x.id === r1)
  assert.equal(oRow.tableId, T.Q5, '换桌到 Q5 成功')
  assert.equal(oRow.name, '周总')
  assert.equal(oRow.guests, 6)
  assert.equal(oRow.arriveTime, '22:00')
  assert.equal(oRow.staffId, salesman.userId, '未传 updateStaff 时原营销归属绝不可被清空')
  assert.equal(oRow.phone, fullPhone, '未传 updatePhone 时原 11 位真手机号绝不可被覆盖')

  // 无定金预订严禁没收定金
  const forfeitZero = await post(A, '/bar/reserve/cancel', { id: r1, forfeit: true })
  assert.equal(forfeitZero.code, 1100039011, '无定金预订走 forfeit=true 必须被拦截')
  ok(await post(waiter, '/bar/reserve/cancel', { id: r1, forfeit: false }), '无定金正常取消')

  // 有定金预订：无收银权不能没收定金，店主可没收
  const r2 = ok(await post(A, '/bar/reserve/create', {
    tableId: T.Q4, name: '陈女士', guests: 2, arriveTime: '22:30',
    deposit: 20000, method: WX, requestId: rid()
  }), '建200元定金预订')
  const noCashForfeit = await post(waiter, '/bar/reserve/cancel', { id: r2, forfeit: true })
  assert.notEqual(noCashForfeit.code, 0, '无收银权不可没收定金')
  ok(await post(A, '/bar/reserve/cancel', { id: r2, forfeit: true }), '店主没收定金取消成功')
  // P2-#6：没收定金记成的离桌单，直接调 /bar/order/reopen-table 必须被接口级拦截
  const closedAfterForfeit = ok(await get(A, '/bar/order/closed-list'), '查没收定金单')
  const forfeitOrder = closedAfterForfeit.find((x) => x.reserveKind === 2 && x.kind === 'settle')
  assert.ok(forfeitOrder && forfeitOrder.canReopenTable === false, '没收定金单列表标记不可复台')
  const tryReopenForfeit = await post(A, '/bar/order/reopen-table', { orderId: forfeitOrder.id, tableId: T.Q4 })
  assert.equal(tryReopenForfeit.code, 1100004046, '没收定金单必须被接口级拦截复台')
})

test('#5 存酒入库审核并入管理审批：受开关与 canAdmin 权限控制、未审不可取、退款拦待审存酒、通过入柜/驳回释放名额', async () => {
  // 无管理权外场不能开关存酒入库审核
  const denyToggle = await post(waiter, '/bar/wine/audit-setting', { auditRequired: true })
  assert.notEqual(denyToggle.code, 0, '非管理员不能开启存酒审核')
  ok(await post(manager, '/bar/wine/audit-setting', { auditRequired: true }), '店长开启存酒入库审核')

  // 开 Q6 点 1 瓶威士忌并结清，外场从单上存酒 -> 进入 STATUS_PENDING_AUDIT(3)
  const o6 = ok(await post(A, '/bar/order/open', { tableId: T.Q6, guests: 2 }), '开台Q6')
  ok(await post(A, '/bar/order/place', { orderId: o6, items: [{ productId: p.whisky, quantity: 1 }], requestId: rid() }), 'Q6点威士忌')
  const p6 = ok(await post(A, '/bar/pay/pay', { orderId: o6, method: WX, amount: 158000, clearTable: true, requestId: rid() }), 'Q6发起微信付款')
  ok(await post(A, '/bar/pay/fake-confirm', { id: p6 }), 'Q6确认微信到账并结清')

  const [wPendingOrder] = ok(await post(waiter, '/bar/wine/store', {
    orderId: o6, productId: p.whisky, customerName: '马先生', customerPhone: '13711223344',
    remain: 80, count: 1, locker: 'B08', requestId: rid()
  }), '外场单上存酒待审')
  const [wPendingWalk] = ok(await post(waiter, '/bar/wine/store', {
    productName: '自带路易十三', customerName: '赵女士', customerPhone: '13711225566',
    remain: 100, count: 1, locker: 'B09', requestId: rid()
  }), '外场吧台直接存酒待审')

  // 未审核前绝不可出现在在柜列表中，也不可提前取酒
  const cabinetBefore = ok(await get(A, '/bar/wine/list'), '查在柜列表')
  assert.ok(!cabinetBefore.list.some((x) => x.id === wPendingOrder || x.id === wPendingWalk), '待审存酒不可进入在柜列表')
  const tryTake = await post(A, '/bar/wine/take', { id: wPendingWalk, customerPhone: '13711225566', remainAfter: 0, requestId: rid() })
  assert.notEqual(tryTake.code, 0, '待审存酒严禁提前取酒')

  // 原单有待审存酒时原位全退必须被拦截，防退钱后误点同意白送存酒
  const tryRefund = await post(A, '/bar/pay/refund-all', { orderId: o6, reason: '测试退全款', requestId: rid() })
  assert.notEqual(tryRefund.code, 0, '订单关联待审存酒时必须拦截全退')

  // 管理审批接口应正确汇总 wineCount 且只回脱敏尾号
  const sumMgr = ok(await get(manager, '/bar/approval/summary'), '店长查审批角标')
  assert.equal(sumMgr.wineCount, 2)
  assert.equal(sumMgr.wineAuditRequired, true)
  assert.equal(sumMgr.canAuditWine, true)

  const wineList = ok(await get(manager, '/bar/approval/list', { tab: 'pending', reqType: 4 }), '店长查待审存酒列表')
  assert.equal(wineList.length, 2)
  assert.equal(wineList.find((x) => x.id === wPendingWalk).winePhoneTail, '5566')

  // 普通外场无权审批
  const waiterReview = await post(waiter, '/bar/approval/review', { requestId: wPendingWalk, reqType: 4, approve: true })
  assert.notEqual(waiterReview.code, 0, '普通店员不可审核存酒入库')

  // 店长通过 wPendingWalk -> 正式入柜可取，重复审批回 1100011030（无错误码撞号）
  ok(await post(manager, '/bar/approval/review', { requestId: wPendingWalk, reqType: 4, approve: true, note: '已核对瓶身' }), '店长同意入库')
  const dupReview = await post(manager, '/bar/approval/review', { requestId: wPendingWalk, reqType: 4, approve: true })
  assert.equal(dupReview.code, 1100011030, '重复审批待审存酒应返回独立错误码 1100011030')
  const cabinetAfter = ok(await get(A, '/bar/wine/list'), '审核通过后查在柜列表')
  assert.ok(cabinetAfter.list.some((x) => x.id === wPendingWalk), '同意后应正式入柜')

  // 店长驳回单上存酒 wPendingOrder -> 释放订单退款拦阻，全退立即放行
  ok(await post(manager, '/bar/approval/review', { requestId: wPendingOrder, reqType: 4, approve: false, note: '未实际存酒' }), '店长驳回入库')
  ok(await post(A, '/bar/pay/refund-all', { orderId: o6, reason: '驳回存酒后全退', requestId: rid() }), '驳回待审存酒后订单可正常全退')

  // 审核历史应包含刚才两条记录
  const hist = ok(await get(manager, '/bar/approval/list', { tab: 'history' }), '查审批历史')
  assert.ok(hist.some((x) => x.reqType === 4 && x.id === wPendingWalk && x.status === 1), '历史包含已通过存酒')
  assert.ok(hist.some((x) => x.reqType === 4 && x.id === wPendingOrder && x.status === 2), '历史包含已驳回存酒')

  // 管理员亲自存酒免审直入柜；关闭开关后外场恢复直入柜
  const [wMgr] = ok(await post(manager, '/bar/wine/store', {
    productName: '店长直存麦卡伦', customerName: '孙总', customerPhone: '13900001122', remain: 100, count: 1, requestId: rid()
  }), '店长免审直存')
  assert.ok(ok(await get(A, '/bar/wine/list'), '查在柜').list.some((x) => x.id === wMgr), '管理员存酒免审直入柜')
  ok(await post(manager, '/bar/wine/audit-setting', { auditRequired: false }), '关闭存酒入库审核')
})

test('#6 今日订单(closed-list)补齐营销/下单人/下单时间/分通道可退明细/可复台判定 + 订单详情复台', async () => {
  const o7 = ok(await post(waiter, '/bar/order/open', { tableId: T.Q7, guests: 3, staffId: salesman.userId }), '外场帮营销开Q7')
  ok(await post(waiter, '/bar/order/place', { orderId: o7, items: [{ productId: p.beer, quantity: 3 }], requestId: rid() }), 'Q7点单204元')
  const p7 = ok(await post(A, '/bar/pay/pay', { orderId: o7, method: WX, amount: 10000, clearTable: false, requestId: rid() }), '微信发起100')
  ok(await post(A, '/bar/pay/fake-confirm', { id: p7 }), '微信确认100到账')
  ok(await post(A, '/bar/pay/pay', { orderId: o7, method: CASH, amount: 10400, clearTable: true, requestId: rid() }), '现金付104并清台')

  const closed = ok(await get(A, '/bar/order/closed-list'), '拉取今日订单')
  const row = closed.find((x) => x.id === o7 && x.kind === 'settle')
  assert.ok(row, '今日订单必须包含 Q7')
  assert.equal(row.tableId, T.Q7, '补齐物理 tableId')
  assert.equal(row.staffName, '营销阿敏', '营销字段与下单人清晰分离')
  assert.equal(row.openedByName, '外场小吴', '下单人准确为外场小吴')
  assert.ok(row.openedAt, '必须返回下单时间 openedAt 供排序')
  assert.equal(row.canReopenTable, true, '本班未退款清台单可复台')
  assert.equal(row.methodBreakdown.length, 2, '混合支付精确拆出2条渠道明细')
  assert.equal(row.methodBreakdown.find((m) => m.method === WX).refundableAmount, 10000)
  assert.equal(row.methodBreakdown.find((m) => m.method === CASH).refundableAmount, 10400)

  // 从今日订单直接调复台
  const rt = ok(await post(A, '/bar/order/reopen-table', { orderId: o7, tableId: row.tableId }), '今日订单直接复台')
  assert.equal(rt.tableNo, 'Q7', '空原桌直接复回 Q7')
  // 再次结清后全退，核验 closed-list 标不可复台
  ok(await post(A, '/bar/pay/settle', { orderId: o7, clearTable: true }), '复台后重新结清清台')
  ok(await post(A, '/bar/pay/refund-all', { orderId: o7, reason: '全退测试', requestId: rid() }), '原位全退冲回')
  const closedAfter = ok(await get(A, '/bar/order/closed-list'), '全退后查今日订单')
  const rowAfter = closedAfter.find((x) => x.id === o7 && x.kind === 'settle' && !x.reopened)
  assert.equal(rowAfter.canReopenTable, false, '全退冲回单绝不可复台')
  assert.equal(rowAfter.reopenBlockReason, '已全退冲回')
})

test('v1.0.3 Carbon 红队回归：退空单禁审存酒入柜 + 折扣免差结清释放换品待补差可清台 + 预订同尾号不降级 11 位号', async () => {
  // 1) P1-#2b：单上待审存酒后，若原单按金额手工全退，审批员点「同意入柜」必须被拦（1100011032），只许点「驳回」
  ok(await post(A, '/bar/wine/audit-setting', { auditRequired: true }), '开启存酒入库审核')
  const o8 = ok(await post(A, '/bar/order/open', { tableId: T.Q8, guests: 2 }), '开台Q8')
  ok(await post(A, '/bar/order/place', { orderId: o8, items: [{ productId: p.whisky, quantity: 1 }], requestId: rid() }), 'Q8点威士忌')
  const payId = ok(await post(A, '/bar/pay/pay', { orderId: o8, method: CASH, amount: 158000, clearTable: true, requestId: rid() }), 'Q8现金结清清台')
  const [wRefunded] = ok(await post(waiter, '/bar/wine/store', {
    orderId: o8, productId: p.whisky, customerName: '退单客', customerPhone: '13611223344', remain: 100, count: 1, requestId: rid()
  }), '外场提交单上存酒待审')
  // 1.0.8 必改 14（P0）：单上有待审存酒时，按金额手工全退必须直接被存酒钩子拦下（1100011025），彻底防先退钱再白嫖
  const tryRefund = await post(A, '/bar/pay/refund', { orderId: o8, paymentId: payId, amount: 158000, reason: '手工按金额全退', requestId: rid() })
  assert.equal(tryRefund.code, 1100011025, '单上有待审存酒时手工按金额全退必须先驳回待审存酒再退')
  ok(await post(manager, '/bar/approval/review', { requestId: wRefunded, reqType: 4, approve: false, note: '驳回后才可全退' }), '驳回待审存酒成功')
  ok(await post(A, '/bar/pay/refund', { orderId: o8, paymentId: payId, amount: 158000, reason: '驳回后手工按金额全退', requestId: rid() }), '驳回待审存酒后手工全退成功')
  const tryStoreAfterRefund = await post(waiter, '/bar/wine/store', {
    orderId: o8, productId: p.whisky, customerName: '退单客', customerPhone: '13611223344', remain: 100, count: 1, requestId: rid()
  })
  assert.equal(tryStoreAfterRefund.code, 1100011010, '全退单严禁再次提交单上存酒')
  ok(await post(A, '/bar/wine/audit-setting', { auditRequired: false }), '恢复关闭存酒入库审核')

  // 2) P1-#3：换品待补差后通过「退他项/调账使欠款归零自动结清（走 BarPayService.close）」，必须释放 swapDiffPending，待清台可正常清台
  const oSwap = ok(await post(A, '/bar/order/open', { tableId: T.Q8, guests: 2 }), '再开Q8测换品自动结清')
  const catExtra = ok(await post(A, '/bar/category/create', { name: '特调' }), '建特调分类')
  const p136 = ok(await post(A, '/bar/product/create', { categoryId: catExtra, name: '双倍金汤力', price: 13600 }), '建136元酒')
  ok(await post(A, '/bar/order/place', { orderId: oSwap, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), '点1杯白啤68元')
  ok(await post(A, '/bar/order/place', { orderId: oSwap, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), '再点1杯白啤68元')
  const detSwap = ok(await get(A, '/bar/order/get', { id: oSwap }), '查Q8明细')
  const item1 = detSwap.batches[0].items[0]
  const item2 = detSwap.batches[1].items[0]
  // 先对第一杯白啤分账付 68 元，再加收 68 元现金（累计实收 136 元）
  ok(await post(A, '/bar/pay/pay-items', { orderId: oSwap, method: CASH, itemIds: [item1.id], requestId: rid() }), '按品付清第一杯白啤')
  // 把第一杯白啤换购 136 元特调（产生 68 元待补差，整单应收变 204 元、实收 68 元）
  const sw = ok(await post(manager, '/bar/approval/swap-submit', {
    itemId: item1.id, newProductId: p136, newQuantity: 1, reason: '升级特调'
  }), '店长免审直接换品产生待补差')
  assert.equal(sw.mode, 'swapped_diff')
  // 未结清且有换品待补差时，待清台必须拦截
  const boardBlocked = ok(await get(A, '/bar/order/clear-board'), '换品待补差未付清时查待清台')
  assert.ok(boardBlocked.blocked.some((x) => x.tableId === T.Q8), '未结清换品待补差必须进阻塞区')
  // 退掉第二杯未付白啤 68 元 -> 现只需补 68 元；用一般现金收 68 元，或先多收现金再退他项：这里测先收 68 元现金（不带 itemIds）再退第二杯触发 afterTotalChanged -> close()
  ok(await post(A, '/bar/pay/pay', { orderId: oSwap, method: CASH, amount: 6800, clearTable: false, requestId: rid() }), '收一般现金68元(不按品)')
  ok(await post(A, '/bar/order/void-item', { itemId: item2.id, quantity: 1, reason: '退第二杯白啤使欠款归零触发close' }), '退第二杯触发afterTotalChanged自动结清')
  const detAfterClose = ok(await get(A, '/bar/order/get', { id: oSwap }), '查自动结清后明细')
  assert.equal(detAfterClose.status, 1, '欠款归零后订单已自动结清')
  const swappedNew = detAfterClose.batches.flatMap((b) => b.items).find((x) => x.productId === p136)
  assert.equal(swappedNew.swapDiffPending, false, 'BarPayService.close 必须统一释放 swapDiffPending')
  const boardAfterSwap = ok(await get(A, '/bar/order/clear-board'), '自动结清后查待清台总览')
  assert.ok(boardAfterSwap.clearable.some((x) => x.tableId === T.Q8), '自动结清释放 swapDiffPending 后必须进入可清台')
  const batchSwap = ok(await post(A, '/bar/order/clear-batch', { tableIds: [T.Q8] }), '一键清台Q8')
  assert.equal(batchSwap.clearedTables, 1, '一键清台应成功清台')

  // 3) P2-#3：预订库中已有 11 位真手机号，店员传 updatePhone=true 但手输相同后 4 位尾号时保留原 11 位号不降级
  const resId = ok(await post(A, '/bar/reserve/create', {
    tableId: T.Q8, name: '林总', phone: '13899887766', guests: 3, arriveTime: '22:00'
  }), '创建11位手机号预订')
  ok(await post(A, '/bar/reserve/update', {
    id: resId, name: '林总VIP', updatePhone: true, phone: '7766'
  }), '传相同后4位尾号编辑预订')
  const resList = ok(await get(A, '/bar/reserve/list'), '店主查预订核验完整号未降级')
  const foundRes = resList.find((x) => x.id === resId)
  assert.equal(foundRes.phone, '13899887766', '相同4位尾号编辑绝不可降级覆盖原11位完整手机号')
  ok(await post(A, '/bar/reserve/cancel', { id: resId, forfeit: false }), '清理测试预订')
})
