// 0.9.11 第三批（L3 核心资金/并发/状态机）自动化测试：
// - Bug#1 结账页撤销团购验券（抵扣已点恢复待核销 / 扫码新挂自动作废 0 损耗 / 券码释放重核 / 权限与并发防双冲）
// - Bug#2 未结订单倒计时停止（现金呼叫 & 实收/核券永久清 prepay_expire_at）+ 取消前置检查整数分退款明细 + 手动取消原子撤回现金呼叫
// - #14   结账页撤销已结账收款（现金 / 微信 / 会员卡红冲恢复余额与待付，无退款权限拦截）
// - #12   已结清留桌允许拼台 + 拼台清台后复台归原桌（同拼台组/空桌回原桌；新客占桌生成 -复1 隔离）
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/v911-pm-batch3.test.mjs
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, addGroupon, setModules, rid, sql } from './lib.mjs'

const WX = 1
const CASH = 3
let ctx, A, manager, waiter, refundOnlyStaff, hall
const p = {}
const T = {}
let grouponSetId

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

async function openTable(who, tableId) {
  return ok(await post(who, '/bar/order/open', { tableId, guests: 2 }), '开台')
}

async function getOrder(id, who = A) {
  return ok(await get(who, '/bar/order/get', { id }), '查订单详情')
}

async function payInfo(orderId, who = A) {
  return ok(await get(who, '/bar/pay/info', { orderId }), '查结账信息')
}

before(async () => {
  ctx = await createShops(['A'], 'B3L3')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'output'])
  hall = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建大厅')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId: hall, prefix: 'B', start: 1, count: 10, seats: 4 }), '建桌')
  ids.forEach((id, i) => { T['B' + (i + 1)] = id })
  const cat = ok(await post(A, '/bar/category/create', { name: '精选酒水' }), '建分类')
  p.beer = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '精酿IPA', price: 6000, requestId: rid() }), '建精酿')
  p.gin = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 8000, requestId: rid() }), '建金汤力')
  grouponSetId = await addGroupon(A, {
    platform: 1,
    type: 1,
    name: '美团双人微醺套餐',
    price: 18800,
    contents: [{ qty: 2, productIds: [p.beer] }]
  })
  manager = await addStaff(A, '店长小周', { canVoid: true, canGift: true, canRefund: true, canShift: true, canSeeSales: true, canAdmin: true, canCash: true })
  waiter = await addStaff(A, '服务员阿明', { canVoid: false, canGift: true, canRefund: false, canCash: false })
  refundOnlyStaff = await addStaff(A, '仅退款无退单', { canVoid: false, canGift: false, canRefund: true, canCash: true })
  // 设未结自动取消时间为 15 分钟
  ok(await post(A, '/bar/shop/unpaid-cancel', { minutes: 15 }), '设置未结超时15分钟')
})

after(async () => {
  if (ctx) await ctx.cleanup()
})

test('Bug#1a 撤销验券（抵扣已点团购）：保留商品并恢复待核销，券码释放可重核，幂等安全', async () => {
  const orderId = await openTable(A, T.B1)
  ok(await post(A, '/bar/order/place', {
    orderId,
    items: [{ grouponId: grouponSetId, quantity: 1 }, { productId: p.gin, quantity: 1 }],
    requestId: rid()
  }), '点团购+单点')

  const detail0 = await getOrder(orderId)
  const setItem = detail0.batches.flatMap((b) => b.items).find((it) => it.kind === 1)
  assert.ok(setItem, '找到已点团购行')

  const code = 'MT' + String(Date.now()).slice(-8) + 'A1'
  ok(await post(A, '/bar/order/groupon-scan-verify', {
    orderId,
    code,
    targetItemId: setItem.id,
    requestId: rid()
  }), '验券抵扣已点团购')

  let info = await payInfo(orderId)
  const gp = info.payments.find((x) => x.method === 4 && x.status === 1 && x.couponCode === code)
  assert.ok(gp, '核销记录已入账')
  assert.equal(info.setDue, 0, '团购待核归零')

  // 无退款权限店员严禁撤销
  const deny = await post(waiter, '/bar/pay/undo-groupon', { paymentId: gp.id, reason: '越权测试', requestId: rid() })
  assert.notEqual(deny.code, 0, '无退款权限应被拦')

  // 有退款权限撤销（带 requestId 幂等重试）
  const undoRid = rid()
  const u1 = ok(await post(manager, '/bar/pay/undo-groupon', { paymentId: gp.id, reason: '手误核错', requestId: undoRid }), '撤销抵扣型验券')
  assert.equal(u1.autoVoidedItem, false, '抵扣已点商品不应自动作废')
  const u2 = ok(await post(manager, '/bar/pay/undo-groupon', { paymentId: gp.id, reason: '手误核错', requestId: undoRid }), '同 requestId 重试幂等')
  assert.equal(u2.refundId, u1.refundId, '幂等返回同一笔退款 ID')

  // 商品保留且恢复待核销
  const detail1 = await getOrder(orderId)
  const setAfter = detail1.batches.flatMap((b) => b.items).find((it) => it.id === setItem.id)
  assert.ok(setAfter, '已点团购商品依然保留')
  assert.equal(setAfter.voidQuantity || 0, 0, '已点团购未被作废')
  assert.equal(setAfter.couponCount || 0, 0, '已核张数恢复为 0')

  info = await payInfo(orderId)
  assert.equal(info.setDue, 18800, '套餐待核恢复为 18800 分')

  // 同一个券码已释放可重新核销
  ok(await post(A, '/bar/order/groupon-scan-verify', {
    orderId,
    code,
    targetItemId: setItem.id,
    requestId: rid()
  }), '撤销后同一券码可重新核销')
})

test('Bug#1b & 1c 撤销验券（扫码新挂团购）：自动作废 0 损耗 + 并发防双冲', async () => {
  const orderId = await openTable(A, T.B2)
  ok(await post(A, '/bar/order/place', {
    orderId,
    items: [{ productId: p.gin, quantity: 1 }],
    requestId: rid()
  }), '先点单点')

  const code = 'DY' + String(Date.now()).slice(-8) + 'B2'
  const scanRes = ok(await post(A, '/bar/order/groupon-scan-verify', {
    orderId,
    code,
    grouponId: grouponSetId,
    requestId: rid()
  }), '扫码新挂团购')

  let info = await payInfo(orderId)
  assert.equal(info.total, 8000 + 18800, '合计含扫码新挂团购')
  const gp = info.payments.find((x) => x.method === 4 && x.couponCode === code)
  assert.ok(gp, '找到扫码新挂团购收款')

  // Opus 5.5 P1 防跑冒滴漏红线：仅有退款权但无退单权员工严禁撤销并自动作废已出票的扫码新挂团购
  const denyOnlyRefund = await post(refundOnlyStaff, '/bar/pay/undo-groupon', { paymentId: gp.id, reason: '越权作废', requestId: rid() })
  assert.notEqual(denyOnlyRefund.code, 0, '仅有退款权但无退单权应拦截扫码新挂撤销自动作废')

  // 8 并发不同 requestId 同时撤销同一笔，只允许成功 1 次
  const results = await Promise.all(
    Array.from({ length: 8 }, () => post(A, '/bar/pay/undo-groupon', { paymentId: gp.id, reason: '并发撤销', requestId: rid() }))
  )
  const wins = results.filter((r) => r.code === 0)
  assert.equal(wins.length, 1, `8 并发撤销只允许成功 1 次，实际 ${wins.length}`)
  assert.equal(wins[0].data.autoVoidedItem, true, '扫码新挂商品应自动作废')

  // 核对账务：总金额回到单点 8000，并写入出品后退风控留痕供老板查漏
  info = await payInfo(orderId)
  assert.equal(info.total, 8000, '自动作废后总金额精确回到 8000 分')
  assert.equal(info.grouponAmount, 0, 'grouponAmount 归零')
  assert.equal(info.setDue, 0, 'setDue 归零')
  assert.equal(info.normalDue, 8000, '单点应收仍为 8000 分')
  assert.equal((info.adjusts || []).length, 1, '已出票扫码新挂自动作废写入 1 条风控退单留痕')
  assert.equal(info.adjusts[0].afterMade, true, '风控退单留痕标明出品后退')

  const detail = await getOrder(orderId)
  const setRow = detail.batches.flatMap((b) => b.items).find((it) => it.id === scanRes.itemId)
  assert.equal(setRow.voidQuantity, setRow.quantity, '扫码新挂套餐行已作废')
})

test('Bug#2a 现金呼叫永久停未结倒计时 + 手动取消原子撤回现金呼叫', async () => {
  const orderId = await openTable(A, T.B3)
  const batchId = ok(await post(waiter, '/bar/order/place', {
    orderId,
    items: [{ productId: p.beer, quantity: 2 }],
    prepay: true,
    requestId: rid()
  }), '先付未结下单')

  let detail = await getOrder(orderId)
  let b = detail.batches.find((x) => x.id === batchId)
  assert.ok(b.prepayExpireAt, '刚下单时存在自动取消倒计时')

  // 外场呼叫吧台收现金 -> 应立即清空 prepayExpireAt
  const callId = ok(await post(waiter, '/bar/pay/call-cashier', { orderId }), '呼叫吧台收现金')
  assert.ok(callId, '生成现金呼叫')

  detail = await getOrder(orderId)
  b = detail.batches.find((x) => x.id === batchId)
  assert.equal(b.prepayExpireAt, null, '现金呼叫后 prepayExpireAt 立即清空停表')

  // 即使强制把库里 prepay_expire_at 改成过去时间，懒扫自动取消也会守住现金呼叫并清空
  await sql(`UPDATE bar_order_batch SET prepay_expire_at = NOW() - INTERVAL 5 MINUTE WHERE id = ${batchId}`)
  detail = await getOrder(orderId)
  b = detail.batches.find((x) => x.id === batchId)
  assert.equal(b.prepayCanceled, false, '有现金呼叫时定时/懒扫绝不自动取消')
  assert.equal(b.prepayExpireAt, null, '防御守卫再次清空 prepayExpireAt')

  // 前置检查：可取消且标记 hasCashCall=true
  const chk = ok(await get(A, '/bar/order/prepay-cancel-check', { batchId }), '前置检查')
  assert.equal(chk.canCancel, true)
  assert.equal(chk.hasCashCall, true)
  assert.equal(chk.hasPaid, false)

  // 手动取消未结批次 -> 原子撤回开放中的现金呼叫
  ok(await post(A, '/bar/order/cancel-prepay-batch', { batchId }), '手动取消未结批次')
  const calls = ok(await get(A, '/bar/pay/cash-calls'), '查待收现金清单')
  assert.equal(calls.some((c) => c.id === callId), false, '未结批次取消后，对应待收现金呼叫已原子撤回')
})

test('Bug#2b 微信/团购入账停倒计时 + 取消弹窗返回精确整数分退款明细', async () => {
  const orderId = await openTable(A, T.B4)
  const batchId = ok(await post(A, '/bar/order/place', {
    orderId,
    items: [{ grouponId: grouponSetId, quantity: 1 }, { productId: p.gin, quantity: 2 }],
    prepay: true,
    requestId: rid()
  }), '先付下单含团购+单点')

  let detail = await getOrder(orderId)
  let b = detail.batches.find((x) => x.id === batchId)
  assert.ok(b.prepayExpireAt, '刚下单存在倒计时')
  const setItem = b.items.find((x) => x.kind === 1)

  // 1) 核销团购券（仍剩单点未付）-> 永久停倒计时
  const code = 'MT' + String(Date.now()).slice(-8) + 'B4'
  ok(await post(A, '/bar/order/groupon-scan-verify', {
    orderId,
    code,
    targetItemId: setItem.id,
    requestId: rid()
  }), '核销团购')

  detail = await getOrder(orderId)
  b = detail.batches.find((x) => x.id === batchId)
  assert.equal(b.prepayPending, true, '单点未付完仍处于未结状态')
  assert.equal(b.prepayExpireAt, null, '团购核销后倒计时立即停止')

  // 2) 再微信部分收 50 元
  const wxPayId = ok(await post(A, '/bar/pay/pay', { orderId, method: WX, amount: 5000, requestId: rid() }), '微信部分收款')
  ok(await post(A, '/bar/pay/fake-confirm', { id: wxPayId, method: WX }), '模拟微信到账')

  // 3) 取消前置检查必须拦截并返回精确整数分退款明细
  const chk = ok(await get(A, '/bar/order/prepay-cancel-check', { batchId }), '取消前置检查')
  assert.equal(chk.canCancel, false, '有已付/已核时不可直接取消')
  assert.equal(chk.hasPaid, true)
  const wxLine = chk.refundLines.find((x) => x.method === WX)
  const gpLine = chk.refundLines.find((x) => x.method === 4)
  assert.equal(wxLine?.amount, 5000, '微信需退 5000 分')
  assert.equal(gpLine?.amount, 18800, '团购券需撤销 18800 分')
  assert.ok(gpLine?.couponCodes?.includes(code), '返回对应券码')
  assert.equal(chk.totalRefundAmount, 23800, '合计需撤销 23800 分')

  // 直接调取消应报错
  const blocked = await post(A, '/bar/order/cancel-prepay-batch', { batchId })
  assert.notEqual(blocked.code, 0, '未撤销收款前后端强制拦取消')

  // 4) 先撤销微信与团购券 -> 前置检查变可取消 -> 取消成功
  const info = await payInfo(orderId)
  const gpPay = info.payments.find((x) => x.method === 4 && x.couponCode === code)
  ok(await post(A, '/bar/pay/refund', { paymentId: wxPayId, amount: 5000, reason: '结账页撤销微信', requestId: rid() }), '撤销微信')
  ok(await post(A, '/bar/pay/undo-groupon', { paymentId: gpPay.id, reason: '结账页撤销验券', requestId: rid() }), '撤销验券')

  const chkAfter = ok(await get(A, '/bar/order/prepay-cancel-check', { batchId }), '撤销后再次检查')
  assert.equal(chkAfter.canCancel, true, '撤销完全部已结记录后允许取消')
  ok(await post(A, '/bar/order/cancel-prepay-batch', { batchId }), '取消未结批次成功')
})

test('Bug#2c Helium回归：unrelated后结部分收款不误算进未结团购批退款明细', async () => {
  const orderId = await openTable(A, T.B9)
  // 批次 1：普通后结 160 元，并先收 50 元现金（未标项）
  ok(await post(A, '/bar/order/place', { orderId, items: [{ productId: p.gin, quantity: 2 }], requestId: rid() }), '后结单点160')
  ok(await post(A, '/bar/pay/pay', { orderId, method: CASH, amount: 5000, requestId: rid() }), '先收50现金')
  // 批次 2：先付未结含团购 188 + 单点 60
  const batch2 = ok(await post(A, '/bar/order/place', {
    orderId,
    items: [{ grouponId: grouponSetId, quantity: 1 }, { productId: p.beer, quantity: 1 }],
    prepay: true,
    requestId: rid()
  }), '未结批次2')
  const detail = await getOrder(orderId)
  const setItem = detail.batches.find((b) => b.id === batch2).items.find((x) => x.kind === 1)
  const code = 'MT' + String(Date.now()).slice(-8) + 'B9'
  ok(await post(A, '/bar/order/groupon-scan-verify', { orderId, code, targetItemId: setItem.id, requestId: rid() }), '核销批次2团购')

  // 取消批次 2 检查：后结还剩 110 未付，绝不应把批次 1 的 50 元现金误算进批次 2 的退款明细
  const chk = ok(await get(A, '/bar/order/prepay-cancel-check', { batchId: batch2 }), '检查批次2')
  assert.equal(chk.canCancel, false)
  assert.equal(chk.refundLines.length, 1, '仅应列出批次2自己的团购券，不误拉无关现金')
  assert.equal(chk.refundLines[0].method, 4)
  assert.equal(chk.totalRefundAmount, 18800)
})

test('#14 结账页撤销已结账收款（现金/会员卡红冲退回余额，无权拦截）', async () => {
  const orderId = await openTable(A, T.B5)
  ok(await post(A, '/bar/order/place', {
    orderId,
    items: [{ productId: p.gin, quantity: 3 }], // 24000 分
    requestId: rid()
  }), '点单 240 元')

  // 建会员卡并充值 200 元
  const phone = '13800138555'
  ok(await post(A, '/bar/member/topup', { phone, name: '林先生', principal: 20000, gift: 0, payMethod: CASH, requestId: rid() }), '充 200 元')
  const card0 = ok(await get(A, '/bar/member/find', { phone }), '查会员卡')
  const cardId = card0.id

  // 先收现金 60 元 + 会员卡扣 100 元
  const cashPayId = ok(await post(A, '/bar/pay/pay', { orderId, method: CASH, amount: 6000, requestId: rid() }), '收现金 60 元')
  const memPayId = ok(await post(A, '/bar/member/pay', { orderId, cardId, amount: 10000, requestId: rid() }), '会员卡扣 100 元')

  let info = await payInfo(orderId)
  assert.equal(info.normalDue, 8000, '剩余 80 元')

  // 无退款权限店员不可撤销
  const deny = await post(waiter, '/bar/pay/refund', { paymentId: cashPayId, amount: 6000, reason: '越权撤现', requestId: rid() })
  assert.notEqual(deny.code, 0, '无退款权限不可撤销现金收款')

  // 老板撤销现金 + 会员卡
  ok(await post(A, '/bar/pay/refund', { paymentId: cashPayId, amount: 6000, reason: '结账页撤销现金', requestId: rid() }), '撤销现金 60 元')
  ok(await post(A, '/bar/pay/refund', { paymentId: memPayId, amount: 10000, reason: '结账页撤销会员卡', requestId: rid() }), '撤销会员卡 100 元')

  info = await payInfo(orderId)
  assert.equal(info.normalDue, 24000, '撤销后待付恢复全额 24000 分')
  const card = ok(await get(A, '/bar/member/find', { phone }), '查撤销后会员卡')
  assert.equal(card.balance, 20000, '会员卡余额完整退回 20000 分')
})

test('#12a 已结清未清台在座桌台允许拼台', async () => {
  const mainId = await openTable(A, T.B6)
  ok(await post(A, '/bar/order/place', { orderId: mainId, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), '点单 60 元')
  // 结清但不清台（STATUS_PAID + openKey != null）
  ok(await post(A, '/bar/pay/pay', { orderId: mainId, method: CASH, amount: 6000, clearTable: false, requestId: rid() }), '现金结清留桌')
  const mainOrder = await getOrder(mainId)
  assert.equal(mainOrder.status, 1, '主单已结清')
  assert.ok(mainOrder.onTable !== false, '主单仍在座未清台')

  // 已结清留桌状态直接拼台！
  const subId = ok(await post(A, '/bar/order/sub-open', { id: mainId, guests: 2 }), '已结清留桌桌台拼台')
  assert.ok(subId > 0, '成功创建拼台子单')
  const subOrder = await getOrder(subId)
  assert.equal(subOrder.status, 0, '拼台子单为进行中状态')
  assert.equal(subOrder.tableNo, 'B6', '归属原物理桌台 B6')
})

test('#12b 拼台清台后复台（1.0.4 3B）：空桌回原桌；原桌有人（含同拼台组或新客）一律按顺序生成 -复1', async () => {
  // 场景 1：B7 开台 -> 拼出 B7-拼1 -> B7-拼1 结清清台 -> 原桌仍有主单在座，1.0.4 3B 一律生成 B7-复1
  const mainId = await openTable(A, T.B7)
  const subId = ok(await post(A, '/bar/order/sub-open', { id: mainId, guests: 2 }), 'B7 拼台')
  ok(await post(A, '/bar/order/place', { orderId: subId, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), '拼台点单')
  ok(await post(A, '/bar/pay/pay', { orderId: subId, method: CASH, amount: 6000, clearTable: true, requestId: rid() }), '拼台结清离桌')

  // 复台候选归在原物理桌 B7 下
  const cands = ok(await get(A, '/bar/order/reopen-candidates', { tableId: T.B7 }), '查 B7 复台候选')
  assert.ok(cands.some((c) => c.orderId === subId), '清台后的拼台订单出现在原桌 B7 复台列表中')

  // 场景 1：原桌有人（含同拼台主单在座）-> 1.0.4 3B 一律按顺序生成 B7-复1
  const r1 = ok(await post(A, '/bar/order/reopen-table', { orderId: subId, tableId: T.B7 }), '原桌有拼台在座复台')
  assert.equal(r1.spawnedTemp, true, '原桌非空时生成独立临时复台桌')
  assert.equal(r1.tableNo, 'B7-复1', '按顺序命名为 B7-复1')

  // 场景 2：全部结清清台后，在空桌 B7 复台原拼台单 -> 直接落回 B7 主位
  ok(await post(A, '/bar/pay/settle', { orderId: subId, clearTable: true }), '拼台单重新结清离桌')
  ok(await post(A, '/bar/order/place', { orderId: mainId, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), '主单点单')
  ok(await post(A, '/bar/pay/pay', { orderId: mainId, method: CASH, amount: 6000, clearTable: true, requestId: rid() }), '主单结清清台')

  const r2 = ok(await post(A, '/bar/order/reopen-table', { orderId: subId, tableId: T.B7 }), '空桌复台原拼台单')
  assert.equal(r2.spawnedTemp, false, '空桌复台不生成临时桌')
  assert.equal(r2.tableNo, 'B7', '落回 B7 主位')

  // 场景 3：新客人占桌（不同 sitId）-> 复台老客单必须生成隔离临时桌 B8-复1 保护新客
  const oldMain = await openTable(A, T.B8)
  const oldSub = ok(await post(A, '/bar/order/sub-open', { id: oldMain, guests: 2 }), 'B8 拼台')
  ok(await post(A, '/bar/order/place', { orderId: oldSub, items: [{ productId: p.gin, quantity: 1 }], requestId: rid() }), '老拼台点单')
  ok(await post(A, '/bar/pay/pay', { orderId: oldSub, method: CASH, amount: 8000, clearTable: true, requestId: rid() }), '老拼台结清')
  ok(await post(A, '/bar/order/cancel', { id: oldMain }), '老主单撤台腾桌')

  // 全新客人开台占住 B8
  const newGuestOrder = await openTable(A, T.B8)
  assert.ok(newGuestOrder > 0)

  // 此时复台老客人的 oldSub -> 必须生成 B8-复1 隔离，绝不混入新客人
  const r3 = ok(await post(A, '/bar/order/reopen-table', { orderId: oldSub, tableId: T.B8 }), '新客占桌时复台老拼台单')
  assert.equal(r3.spawnedTemp, true, '新客占桌时必须生成独立临时复台')
  assert.equal(r3.tableNo, 'B8-复1', '生成 B8-复1 隔离保护新客')
})
