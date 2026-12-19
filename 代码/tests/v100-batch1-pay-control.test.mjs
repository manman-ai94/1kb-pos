// 1.0.0 Batch 1：支付自主可控（一店一特约号动态路由 + 切通道老单原路退 + 客人真支付异步与弃单撤空台 + 孤儿单双端一键退 + 跳码预警 + 登录限流/短信白名单/安全自检）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { createHmac, randomBytes } from 'node:crypto'
import { BASE, call, createShops, addStaff, loadEnv, rid, sql } from './lib.mjs'

const WX = 1, CASH = 3, PERM_DENIED = 1100007000, PAYMENT_NOT_EXISTS = 1100005006
const KEY = loadEnv().BARPOS_PAY_MOCK_NOTIFY_KEY || ''

const PAY_ROUTE_SUB_MCH_REQUIRED = 1100051002
const PAY_ROUTE_SUB_MCH_TAKEN = 1100051003
const PAY_ORPHAN_ALREADY_REFUNDED = 1100051007
const PAY_PAYLOAD_MISMATCH = 1100051009
const AUTH_LOGIN_LOCKED = 1100051010
const SMS_SCENE_INVALID = 1100051011

let ctx, A, B, platform, waiter, manager
let pGt, pWhisky
const tablesA = []
const tablesB = []

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

const signOf = (ts, body) => createHmac('sha256', KEY).update(ts + '.' + body).digest('hex')
async function notify(channel, payload, configKey = null) {
  const body = JSON.stringify(payload)
  const ts = String(Math.floor(Date.now() / 1000))
  const path = configKey ? `/bar/pay/notify/${channel}/${configKey}` : `/bar/pay/notify/${channel}`
  const res = await fetch(BASE + path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Bar-Mock-Timestamp': ts, 'X-Bar-Mock-Sign': signOf(ts, body) },
    body,
  })
  const text = await res.text()
  let json = null
  try { json = JSON.parse(text) } catch {}
  return { status: res.status, json, text }
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'B1支付可控')
  ;({ A, B } = ctx.shops)
  platform = ctx.root
  const areaA = ok(await post(A, '/bar/area/create', { name: '主厅' }), '建区A')
  const idsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'A', start: 1, count: 12, seats: 4 }), '建桌A')
  const listA = ok(await get(A, '/bar/table/list'), '查桌A')
  idsA.forEach((id) => tablesA.push(listA.find((t) => t.id === id)))
  const catA = ok(await post(A, '/bar/category/create', { name: '经典' }), '建类A')
  pGt = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '金汤力', price: 6800 }), '建酒1')
  pWhisky = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '威士忌', price: 12800 }), '建酒2')
  waiter = await addStaff(A, '外场小张', {})
  manager = await addStaff(A, '退款店长', { canRefund: true, canAdmin: true })

  const areaB = ok(await post(B, '/bar/area/create', { name: '大厅B' }), '建区B')
  const idsB = ok(await post(B, '/bar/table/batch-create', { areaId: areaB, prefix: 'B', start: 1, count: 4, seats: 4 }), '建桌B')
  const listB = ok(await get(B, '/bar/table/list'), '查桌B')
  idsB.forEach((id) => tablesB.push(listB.find((t) => t.id === id)))
})

after(async () => {
  sql(`DELETE FROM bar_pay_merchant_route WHERE tenant_id IN (${A.tenantId}, ${B.tenantId})`)
  await ctx.cleanup()
})

test('1A 路由与防二清：真实通道必填 sub_mch_id；同一通道特约号禁止跨店共用；门店热切通道后历史单按原快照原路退款', async () => {
  // 真实聚合通道不填 sub_mch_id 必须拦截
  const badReal = await post(platform, '/bar/pay/platform/route-save', {
    tenantId: A.tenantId, routeScene: 0, channelCode: 'agg_primary', configKey: 'default', status: 1,
  })
  assert.equal(badReal.code, PAY_ROUTE_SUB_MCH_REQUIRED)

  // A 绑定 mock + sub_mch_id=SUB_A_1
  const subA1 = 'SUB_A1_' + randomBytes(4).toString('hex')
  ok(await post(platform, '/bar/pay/platform/route-save', {
    tenantId: A.tenantId, routeScene: 0, channelCode: 'mock', configKey: 'default', subMchId: subA1, status: 1, remark: '主通道测试',
  }), '绑A主通道')

  // B 试图复用同一通道同一 sub_mch_id 必须拦截防串户
  const dupB = await post(platform, '/bar/pay/platform/route-save', {
    tenantId: B.tenantId, routeScene: 0, channelCode: 'mock', configKey: 'default', subMchId: subA1, status: 1,
  })
  assert.equal(dupB.code, PAY_ROUTE_SUB_MCH_TAKEN)

  // A 在 mock 下单支付
  const t1 = tablesA.shift()
  const o1 = ok(await post(A, '/bar/order/open', { tableId: t1.id, guests: 2 }), '开台1')
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: pGt, quantity: 1 }], requestId: rid() }), '点单1')
  const p1 = ok(await post(A, '/bar/pay/pay', { orderId: o1, method: WX, amount: 6800, requestId: rid() }), '出码1')
  const co1 = ok(await post(A, '/bar/pay/channel-order', { id: p1 }), '下单1')
  assert.equal(co1.channel, 'mock')
  assert.equal(co1.subMchId, subA1)

  // 回调带错 subMchId 必须拒收不入账
  const badNotify = await notify('mock', { payNo: co1.payNo, channelTradeNo: 'T_BAD', amount: 6800, status: 'SUCCESS', method: WX, subMchId: 'WRONG_SUB' }, 'default')
  assert.equal(badNotify.status, 400)
  assert.equal(badNotify.json.message, 'SUB_MCH_MISMATCH')
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId: o1 }), '查账1').paid, 0)

  // 回调带正确 subMchId 成功入账
  const goodNotify = await notify('mock', { payNo: co1.payNo, channelTradeNo: 'T_GOOD1', amount: 6800, status: 'SUCCESS', method: WX, subMchId: subA1 }, 'default')
  assert.equal(goodNotify.status, 200)
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId: o1 }), '查账1后').paid, 6800)

  // 平台将 A 门店热切换到备用通道 mock_backup + 新 sub_mch_id
  const subA2 = 'SUB_A2_' + randomBytes(4).toString('hex')
  ok(await post(platform, '/bar/pay/platform/route-save', {
    tenantId: A.tenantId, routeScene: 0, channelCode: 'mock_backup', configKey: 'default', subMchId: subA2, status: 1, remark: '切换压底价通道',
  }), '切换A到备用通道')

  // 新单走 mock_backup + subA2
  const t2 = tablesA.shift()
  const o2 = ok(await post(A, '/bar/order/open', { tableId: t2.id, guests: 2 }), '开台2')
  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: pGt, quantity: 1 }], requestId: rid() }), '点单2')
  const p2 = ok(await post(A, '/bar/pay/pay', { orderId: o2, method: WX, amount: 6800, requestId: rid() }), '出码2')
  const co2 = ok(await post(A, '/bar/pay/channel-order', { id: p2 }), '下单2')
  assert.equal(co2.channel, 'mock_backup')
  assert.equal(co2.subMchId, subA2)

  // 老单 o1（原 mock 通道）在切完新通道后依然可以按原快照通道顺利原路退款！
  ok(await post(A, '/bar/pay/refund', { paymentId: p1, amount: 6800, reason: '切通道后老单原路退', requestId: rid() }), '老单原路退款')
  const txns1 = ok(await get(A, '/bar/pay/channel-txns', { paymentId: p1 }), '查老单流水')
  const refTxn = txns1.find((x) => x.kind === 2)
  assert.ok(refTxn, '应有退款通道流水')
  assert.equal(refTxn.channel, 'mock', '老单退款仍走原通道 mock')
  assert.equal(refTxn.subMchId, subA1, '老单退款仍走原特约商户号快照')
  assert.equal(refTxn.status, 12)
})

test('2A 孤儿单双端提醒与安全一键原路退回（防并发双退、无权店员403、不污染 bar_refund）', async () => {
  const t = tablesA.shift()
  const o = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台孤儿')
  ok(await post(A, '/bar/order/place', { orderId: o, items: [{ productId: pGt, quantity: 1 }], requestId: rid() }), '点单孤儿')
  const p = ok(await post(A, '/bar/pay/pay', { orderId: o, method: WX, amount: 6800, requestId: rid() }), '出码孤儿')
  const co = ok(await post(A, '/bar/pay/channel-order', { id: p }), '下单孤儿')
  // 店员先取消这笔扫码收款，之后通道延迟推来了已支付通知 → 形成孤儿单
  ok(await post(A, '/bar/pay/cancel-pending', { id: p }), '取消待付')
  const late = await notify(co.channel, { payNo: co.payNo, channelTradeNo: 'T_ORPHAN_1', amount: 6800, status: 'SUCCESS', method: WX, subMchId: co.subMchId })
  assert.equal(late.status, 200)

  // 门店老板/店长工作台和平台双端都能看到这笔孤儿单，无权店员被拦
  assert.equal((await get(waiter, '/bar/pay/orphans')).code, PERM_DENIED)
  const meBoss = ok(await get(A, '/bar/shop/me'), '老板me')
  assert.ok(meBoss.orphanCount >= 1, '老板 /bar/shop/me 应携带待处理孤儿单计数')
  const shopOrphans = ok(await get(manager, '/bar/pay/orphans', { onlyPending: true }), '店长看孤儿单')
  const hit = shopOrphans.find((x) => x.txnNo === co.payNo)
  assert.ok(hit, '门店孤儿单列表应包含该笔流水')
  assert.equal(hit.tableNo, t.no)
  const platOrphans = ok(await get(platform, '/bar/pay/platform/orphans', { tenantId: A.tenantId }), '平台看孤儿单')
  assert.ok(platOrphans.some((x) => x.id === hit.id), '平台孤儿单告警列表应同步包含')

  // 无退款权店员严禁点退
  assert.equal((await post(waiter, '/bar/pay/orphan-refund', { payTxnId: hit.id, reason: '越权退' })).code, PERM_DENIED)

  // 店长二次确认后一键原路退回
  const refRes = ok(await post(manager, '/bar/pay/orphan-refund', { payTxnId: hit.id, reason: '核实未补记，一键原路退回', requestId: rid() }), '孤儿一键退')
  assert.match(refRes.refundTxnNo, /^R[0-9A-F]{26}$/)
  assert.equal(refRes.amount, 6800)

  // 重复点击必须被拦截防双退
  const again = await post(platform, '/bar/pay/platform/orphan-refund', { payTxnId: hit.id, reason: '重复退' })
  assert.equal(again.code, PAY_ORPHAN_ALREADY_REFUNDED)

  // 校验不污染 bar_refund（本地未入账则不产生虚假门店退款扣业绩）
  const localRefunds = sql(`SELECT COUNT(*) FROM bar_refund WHERE payment_id = ${p} AND deleted = 0`)
  assert.equal(Number(localRefunds), 0)
  // 门店待处理孤儿单列表清零该笔
  const left = ok(await get(A, '/bar/pay/orphans', { onlyPending: true }), '退后查孤儿')
  assert.ok(!left.some((x) => x.id === hit.id))
})

test('客人扫码端真支付异步闭环：空台下单(mp openid防换人) → 到账回调释放出票与任务；弃单超时补偿自动撤空台；跨桌赠酒到账前不污染邻桌', async () => {
  // 1. 空台客人扫码下单（A 门店当前路由是 mock_backup + subA2，自动走异步通道闭环）
  const tGuest = tablesA.shift()
  const r1 = ok(await post({ auth: false }, '/bar/guest/order', {
    t: tGuest.qrToken,
    items: [{ productId: pGt, quantity: 1 }],
    requestId: rid(),
    wxCode: 'mock_openid:guest_alpha_001',
  }), '客人异步下单')
  assert.equal(r1.paid, false, '真支付下单时不应提前标已付')
  assert.equal(r1.payKind, 'mp')
  assert.ok(r1.payParams && r1.payParams.package, '应返回小程序拉起支付参数')
  assert.ok(r1.paymentId && r1.payNo)

  // 付款前：客人端账单隐藏未付 prepayPending 且未结金额不虚高，顶部任务不能提前刷出“吧台已出单”
  const billBefore = ok(await get({ auth: false }, '/bar/guest/bill', { t: tGuest.qrToken }), '付前查账')
  assert.equal(billBefore.lines.length, 0, '未付前不污染本桌已点')
  assert.equal(billBefore.unpaid, 0, '未付前不虚涨本桌待付金额')
  const liveBefore = ok(await get(A, '/bar/live/list'), '付前顶部任务')
  assert.ok(!liveBefore.some((e) => e.tableNo === tGuest.no && e.kind === 'qr_empty'), '未付前严禁发空台扫码已出单任务')

  // 防跨桌越权 IDOR：用别桌桌码查本桌支付状态必须拒掉
  const tOther = tablesA[0]
  const idor = await get({ auth: false }, '/bar/guest/pay-status', { t: tOther.qrToken, paymentId: r1.paymentId })
  assert.equal(idor.code, PAYMENT_NOT_EXISTS, '严禁跨桌码偷窥别桌支付状态')

  // 换另一个客人 openid 复用同一 paymentId 下单必须拒绝防串单
  const hijack = await post(A, '/bar/pay/channel-order', { id: r1.paymentId, guestId: 'guest_beta_002' })
  assert.equal(hijack.code, PAY_PAYLOAD_MISMATCH)

  // 通道回调到账
  const paidRes = await notify(r1.channel, { payNo: r1.payNo, channelTradeNo: 'T_GUEST_1', amount: 6800, status: 'SUCCESS', method: WX })
  assert.equal(paidRes.status, 200)
  const st = ok(await get({ auth: false }, '/bar/guest/pay-status', { t: tGuest.qrToken, paymentId: r1.paymentId }), '轮询状态')
  assert.equal(st.paid, true)
  const billAfter = ok(await get({ auth: false }, '/bar/guest/bill', { t: tGuest.qrToken }), '付后查账')
  assert.equal(billAfter.lines.length, 1)
  assert.equal(billAfter.lines[0].paid, true)
  const liveAfter = ok(await get(A, '/bar/live/list'), '付后顶部任务')
  assert.ok(liveAfter.some((e) => e.tableNo === tGuest.no && e.kind === 'qr_empty'), '到账后才触发空台待认领任务')

  // 2. 客人空台弃单 + 补偿扫描：通道返回 CLOSED 后自动取消本地支付、取消未结批次、并原子撤掉幽灵空台！
  const tGhost = tablesA.shift()
  const rGhost = ok(await post({ auth: false }, '/bar/guest/order', {
    t: tGhost.qrToken,
    items: [{ productId: pGt, quantity: 1 }],
    requestId: rid(),
    wxCode: 'mock_openid:ghost_001',
  }), '客人弃单下单')
  assert.equal(rGhost.paid, false)
  // 安排通道查单返回 closed 并触发补偿扫描（forceAll=true 绕过首次 30s 退避）
  ok(await post(A, '/bar/pay/channel-mock-debug', { payNo: rGhost.payNo, op: 'query', mode: 'closed', times: 1 }), '安排查单closed')
  ok(await call('POST', '/bar/pay/platform/sync-sweep', { ...platform, query: { forceAll: true } }), '触发补偿扫描')
  const openAfterSweep = ok(await get(A, '/bar/order/open-list'), '查在座单')
  assert.ok(!openAfterSweep.some((o) => o.tableId === tGhost.id), '客人弃单补偿关单后，幽灵空台必须自动释放！')

  // 3. 跨桌赠酒独立意图（Helium P0-#3）：未付前绝不往受赠桌写任何批次/明细/待付单，不锁受赠桌结账，到账回调后才原子落单生效
  const tTarget = tablesA.shift()
  const oTarget = ok(await post(A, '/bar/order/open', { tableId: tTarget.id, guests: 2 }), '开受赠桌')
  ok(await post(A, '/bar/order/place', { orderId: oTarget, items: [{ productId: pGt, quantity: 1 }], requestId: rid() }), '受赠桌点单')
  const gRes = ok(await post({ auth: false }, '/bar/guest/gift', {
    t: tGuest.qrToken, toTableNo: tTarget.no, productId: pWhisky, anonymous: false, message: '敬一杯', requestId: rid(),
    wxCode: 'mock_openid:gift_sender_1',
  }), '跨桌赠酒下单')
  assert.equal(gRes.paid, false)
  assert.equal(gRes.paymentId, null, '跨桌赠酒独立意图未付前不得往受赠桌建 bar_payment')
  assert.ok(gRes.payNo)
  const crossBefore = Number(sql(`SELECT cross_amount FROM bar_order WHERE id = ${oTarget}`))
  assert.equal(crossBefore, 0, '赠酒未付前绝不能提前累加受赠桌 cross_amount')
  const targetBillBefore = ok(await get({ auth: false }, '/bar/guest/bill', { t: tTarget.qrToken }), '受赠桌付前账单')
  assert.equal(targetBillBefore.lines.length, 1, '赠酒未付前受赠桌账单不应看到幽灵赠饮')
  assert.equal(targetBillBefore.unpaid, 6800, '赠酒未付前绝不能虚涨受赠桌待付余额')
  // 受赠桌码也不能越权查送酒方的支付意图；混传自己 paymentId + 别桌 payNo 也必须拦截（Helium P1-1）
  const giftIdor = await get({ auth: false }, '/bar/guest/pay-status', { t: tTarget.qrToken, payNo: gRes.payNo })
  assert.equal(giftIdor.code, PAYMENT_NOT_EXISTS)
  const mixedIdor = await get({ auth: false }, '/bar/guest/pay-status', { t: tGuest.qrToken, paymentId: r1.paymentId, payNo: gRes.payNo })
  assert.equal(mixedIdor.code, PAYMENT_NOT_EXISTS, '严禁混传 paymentId 与无关 payNo 绕过属主校验')

  // 同一赠酒 rid 换了商品必须拦截防错付（Helium P1-2）
  const sameGiftRid = rid()
  ok(await post({ auth: false }, '/bar/guest/gift', {
    t: tGuest.qrToken, toTableNo: tTarget.no, productId: pGt, anonymous: false, message: '原品', requestId: sameGiftRid,
    wxCode: 'mock_openid:gift_sender_rid',
  }), '首次赠酒意图')
  const tamperedGift = await post({ auth: false }, '/bar/guest/gift', {
    t: tGuest.qrToken, toTableNo: tTarget.no, productId: pWhisky, anonymous: false, message: '改价商品', requestId: sameGiftRid,
    wxCode: 'mock_openid:gift_sender_rid',
  })
  assert.equal(tamperedGift.code, 1100017001, '赠酒复用 rid 变更商品必须报 REQUEST_ID_REUSED')

  const gNotify = await notify(gRes.channel, { payNo: gRes.payNo, channelTradeNo: 'T_GIFT_1', amount: 12800, status: 'SUCCESS', method: WX })
  assert.equal(gNotify.status, 200)
  const gSt = ok(await get({ auth: false }, '/bar/guest/pay-status', { t: tGuest.qrToken, payNo: gRes.payNo }), '按payNo查赠酒状态')
  assert.equal(gSt.paid, true)
  const crossAfter = Number(sql(`SELECT cross_amount FROM bar_order WHERE id = ${oTarget}`))
  assert.equal(crossAfter, 12800, '到账回调后原子累加 cross_amount')
  const targetBillAfter = ok(await get({ auth: false }, '/bar/guest/bill', { t: tTarget.qrToken }), '受赠桌付后账单')
  assert.equal(targetBillAfter.lines.length, 2, '到账后受赠桌账单展示赠饮')
  const liveGift = ok(await get(A, '/bar/live/list'), '赠酒顶部任务')
  assert.ok(liveGift.some((e) => e.tableNo === tTarget.no && e.kind === 'gift'), '到账后才触发跨桌赠酒任务')

  // 4. 跨桌赠酒不锁受赠桌结账：在赠酒未付期间受赠桌直接现金结清离场，随后赠酒到账自动转孤儿单，绝不报错锁死受赠桌！
  const gRes2 = ok(await post({ auth: false }, '/bar/guest/gift', {
    t: tGuest.qrToken, toTableNo: tTarget.no, productId: pWhisky, anonymous: true, message: '再来一杯', requestId: rid(),
    wxCode: 'mock_openid:gift_sender_2',
  }), '第二杯跨桌赠酒意图')
  assert.equal(gRes2.paid, false)
  // 受赠桌此时完全无 pending 锁，可以瞬间结清清台！
  ok(await post(A, '/bar/pay/pay', { orderId: oTarget, method: CASH, amount: 6800, clearTable: true, requestId: rid() }), '受赠桌无阻结清')
  const gNotify2 = await notify(gRes2.channel, { payNo: gRes2.payNo, channelTradeNo: 'T_GIFT_ORPHAN', amount: 12800, status: 'SUCCESS', method: WX })
  assert.equal(gNotify2.status, 200)
  const gSt2 = ok(await get({ auth: false }, '/bar/guest/pay-status', { t: tGuest.qrToken, payNo: gRes2.payNo }), '查迟到赠酒状态')
  assert.equal(gSt2.orphan, true, '受赠桌已结清后迟到赠酒必须自动转孤儿单待原路退回')
})

test('1A 防跳码预警（通道实收 ÷ 系统已结总额）+ 生产安全自检 + 登录双维限流锁号与短信解锁 + 短信场景白名单', async () => {
  // 1. B 门店全部用现金结清（0 通道实收），验证平台防跳码监控比例统计与标黄预警
  const tb = tablesB.shift()
  const ob = ok(await post(B, '/bar/order/open', { tableId: tb.id, guests: 2 }), 'B开台')
  const catB = ok(await post(B, '/bar/category/create', { name: '精酿' }), 'B建类')
  const prodB = ok(await post(B, '/bar/product/create', { categoryId: catB, name: 'IPA', price: 10000 }), 'B建酒')
  ok(await post(B, '/bar/order/place', { orderId: ob, items: [{ productId: prodB, quantity: 2 }], requestId: rid() }), 'B点单')
  ok(await post(B, '/bar/pay/pay', { orderId: ob, method: CASH, amount: 20000, clearTable: true, requestId: rid() }), 'B纯现金结清')

  const ratioList = ok(await get(platform, '/bar/pay/platform/channel-ratio', { days: 7, warnPct: 30, minLowDays: 1, tenantId: B.tenantId }), '查跳码预警')
  assert.equal(ratioList.length, 1)
  assert.equal(ratioList[0].settledTotalFen, 20000)
  assert.equal(ratioList[0].channelNetFen, 0)
  assert.equal(ratioList[0].ratioPct, 0)
  assert.equal(ratioList[0].warn, true, '纯现金0通道占比应触发标黄预警')

  // 2. 生产安全自检接口（本机模式报告 fakePay=true 等项）
  const sec = ok(await get(platform, '/bar/pay/platform/security-check'), '安全自检')
  assert.equal(sec.prodProfile, false)
  assert.equal(sec.fakePay, true)
  assert.ok(Array.isArray(sec.failures) && sec.failures.length > 0)

  // 3. 短信验证码场景白名单（防任意 scene 绕过限频轰炸）
  const badScene = await post(A, '/bar/member/sms-send', { phone: '13800138000', scene: 'evil_random_scene_999' })
  assert.equal(badScene.code, SMS_SCENE_INVALID)

  // 4. 登录失败双维限流锁号：同账号从 IP1 输错 5 次被锁，但不影响 IP2 正常营业登录，且店主手机号短信可秒解 IP1
  const ownerPhone = '13911112222'
  sql(`UPDATE system_tenant SET contact_mobile = '${ownerPhone}' WHERE id = ${B.tenantId}`)
  const ip1 = '10.99.1.' + (Math.floor(Math.random() * 200) + 10)
  const ip2 = '10.99.2.' + (Math.floor(Math.random() * 200) + 10)
  for (let i = 0; i < 5; i++) {
    const failRes = await fetch(BASE + '/bar/auth/login', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Forwarded-For': ip1 },
      body: JSON.stringify({ username: B.username, password: 'wrong_password_' + i }),
    }).then((r) => r.json())
    assert.notEqual(failRes.code, 0)
  }
  // 第 6 次从 IP1 被锁
  const locked = await fetch(BASE + '/bar/auth/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Forwarded-For': ip1 },
    body: JSON.stringify({ username: B.username, password: B.password }),
  }).then((r) => r.json())
  assert.equal(locked.code, AUTH_LOGIN_LOCKED, '同账号同IP连续错5次应触发锁定')

  // 从另一台收银机 IP2 正常登录必须不受影响！
  const okIp2 = await fetch(BASE + '/bar/auth/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Forwarded-For': ip2 },
    body: JSON.stringify({ username: B.username, password: B.password }),
  }).then((r) => r.json())
  assert.equal(okIp2.code, 0, '其他正常收银机 IP 不应被远程脚本反杀锁死')

  // 店主短信验证码秒解 IP1
  const unlockSms = await fetch(BASE + '/bar/auth/unlock-sms-send', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Forwarded-For': ip1 },
    body: JSON.stringify({ phone: ownerPhone }),
  }).then((r) => r.json())
  assert.equal(unlockSms.code, 0)
  assert.ok(unlockSms.data && unlockSms.data.mockCode)
  const unlockRes = await fetch(BASE + '/bar/auth/unlock-by-sms', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Forwarded-For': ip1 },
    body: JSON.stringify({ username: B.username, phone: ownerPhone, code: unlockSms.data.mockCode }),
  }).then((r) => r.json())
  assert.equal(unlockRes.code, 0)

  const okIp1After = await fetch(BASE + '/bar/auth/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Forwarded-For': ip1 },
    body: JSON.stringify({ username: B.username, password: B.password }),
  }).then((r) => r.json())
  assert.equal(okIp1After.code, 0, '短信解锁后 IP1 应立刻恢复登录')
})

test('Opus 5.5 红队回归（P1-1 + P1-2）：退款 PROCESSING 挂起由补偿查单确认才消孤儿告警；孤儿单失败后门店禁自助重试防双退', async () => {
  ok(await post(platform, '/bar/pay/platform/route-save', {
    tenantId: A.tenantId, routeScene: 0, channelCode: 'mock', configKey: 'default', status: 1,
  }), '确保A回到mock通道')
  // 构造一笔 A 店孤儿单（已付但本地已取消）
  const tOp = tablesA.shift()
  const o = ok(await post(A, '/bar/order/open', { tableId: tOp.id, guests: 2 }), '开台建孤儿1')
  ok(await post(A, '/bar/order/place', { orderId: o, items: [{ productId: pGt, quantity: 1 }], requestId: rid() }), '点酒')
  const p = ok(await post(A, '/bar/pay/pay', { orderId: o, method: WX, amount: 6800, requestId: rid() }), '创扫码待付')
  const co = ok(await post(A, '/bar/pay/channel-order', { id: p }), '通道下单')
  ok(await post(A, '/bar/pay/cancel-pending', { id: p }), '取消本地待付')
  const n1 = await notify('mock', { payNo: co.payNo, channelTradeNo: 'T_OPUS_P11_' + Date.now(), amount: 6800, status: 'SUCCESS', method: WX })
  assert.equal(n1.status, 200)
  const orphanRow = ok(await get(A, '/bar/pay/orphans'), '查孤儿1').find((x) => x.txnNo === co.payNo)
  assert.ok(orphanRow, '应出现孤儿单')

  // P1-1：安排 mock 通道退款返回 PENDING (PROCESSING) → 严禁当场消警，须返回未知并排入补偿查退款队列
  ok(await post(A, '/bar/pay/channel-mock-debug', { payNo: co.payNo, op: 'refund', mode: 'pending', times: 1 }), '设退款处理中')
  const pendingRes = await post(A, '/bar/pay/orphan-refund', { payTxnId: orphanRow.id, reason: '处理中测试', requestId: 'op-p11-' + orphanRow.id })
  assert.equal(pendingRes.code, 1100047013, '退款返回 PROCESSING 必须按未知挂起，严禁当场标已退')
  const stillOrphan = ok(await get(A, '/bar/pay/orphans'), '处理中时孤儿告警必须仍在').find((x) => x.id === orphanRow.id)
  assert.ok(stillOrphan && stillOrphan.orphanRefundStatus === 1, '孤儿单应保持退款处理中(1)而非已退成(2)')
  const refRow1 = String(sql(`SELECT txn_no FROM bar_pay_channel_txn WHERE pay_txn_no = '${co.payNo}' AND kind = 3 AND status = 10 LIMIT 1`)).trim()
  assert.ok(refRow1.startsWith('R'), '退款单应留在 REFUND_PENDING(10) 且锁住同一退款单号')

  // Opus P1-N1：先连续 3 次查退款均返回 PENDING，验证 query_count 真实递增且 next_query_at 指数后推（不再死循环每30秒打爆通道）
  for (let i = 1; i <= 3; i++) {
    sql(`UPDATE bar_pay_channel_txn SET next_query_at = NOW() - INTERVAL 1 MINUTE WHERE pay_txn_no = '${co.payNo}' AND kind = 3`)
    ok(await call('POST', '/bar/pay/platform/sync-sweep', { ...platform, query: { forceAll: true } }), `退款查单退避第${i}次`)
    const qCnt = Number(sql(`SELECT query_count FROM bar_pay_channel_txn WHERE pay_txn_no = '${co.payNo}' AND kind = 3 LIMIT 1`))
    assert.equal(qCnt, i, `第 ${i} 次退款查单仍为 PENDING 时 query_count 必须递增到 ${i}`)
    const futureOk = Number(sql(`SELECT CASE WHEN next_query_at > NOW() THEN 1 ELSE 0 END FROM bar_pay_channel_txn WHERE pay_txn_no = '${co.payNo}' AND kind = 3 LIMIT 1`))
    assert.equal(futureOk, 1, `第 ${i} 次退款查单后 next_query_at 必须向未来退避`)
  }

  // 把 next_query_at 调到期，安排 queryRefund 返回 success，手动触发补偿任务 → 自动完成退款并消警（不换新退款号）
  sql(`UPDATE bar_pay_channel_txn SET next_query_at = NOW() - INTERVAL 1 MINUTE WHERE pay_txn_no = '${co.payNo}' AND kind = 3`)
  ok(await post(A, '/bar/pay/channel-mock-debug', { payNo: co.payNo, op: 'refund_query', mode: 'success', times: 1 }), '设退款查单成功')
  ok(await call('POST', '/bar/pay/platform/sync-sweep', { ...platform, query: { forceAll: true } }), '触发补偿查退款')
  const doneOrphan = ok(await get(A, '/bar/pay/orphans', { onlyPending: true }), '查待处理孤儿').find((x) => x.id === orphanRow.id)
  assert.equal(doneOrphan, undefined, 'queryRefund 明确返回 SUCCESS 后孤儿单应正式消警')
  const refCnt = Number(sql(`SELECT COUNT(*) FROM bar_pay_channel_txn WHERE pay_txn_no = '${co.payNo}' AND kind = 3`))
  assert.equal(refCnt, 1, '全程只建一笔退款单，绝不双退')

  // P1-2：第二笔孤儿单，首次退款明确失败后，门店侧严禁自助换号重试，必须由平台核查带新 requestId 处理
  const p2 = ok(await post(A, '/bar/pay/pay', { orderId: o, method: WX, amount: 6800, requestId: rid() }), '创扫码2')
  const co2 = ok(await post(A, '/bar/pay/channel-order', { id: p2 }), '通道下单2')
  ok(await post(A, '/bar/pay/cancel-pending', { id: p2 }), '取消本地待付2')
  assert.equal((await notify('mock', { payNo: co2.payNo, channelTradeNo: 'T_OPUS_P12_' + Date.now(), amount: 6800, status: 'SUCCESS', method: WX })).status, 200)
  const orp2 = ok(await get(A, '/bar/pay/orphans'), '查孤儿2').find((x) => x.txnNo === co2.payNo)
  assert.ok(orp2)

  ok(await post(A, '/bar/pay/channel-mock-debug', { payNo: co2.payNo, op: 'refund', mode: 'fail', times: 1 }), '设孤儿2首次退款失败')
  const failRid = 'op-p12-fail-' + orp2.id
  const rFail = await post(A, '/bar/pay/orphan-refund', { payTxnId: orp2.id, reason: '首次失败', requestId: failRid })
  assert.equal(rFail.code, 1100047012)

  // 门店侧再次点重试必须被硬拦（防双退）
  const shopRetry = await post(A, '/bar/pay/orphan-refund', { payTxnId: orp2.id, reason: '门店重试', requestId: 'op-p12-shop2-' + orp2.id })
  assert.equal(shopRetry.code, 1100047012, '失败后门店侧严禁自助换号重退')
  // 平台用旧失败 rid 重放被拦，换新 rid 人工确认可成功退回
  const platSameRid = await post(platform, '/bar/pay/platform/orphan-refund', { payTxnId: orp2.id, reason: '平台旧号', requestId: failRid })
  assert.equal(platSameRid.code, 1100017001, '平台重放失败 rid 必须拦截')
  const platOk = ok(await post(platform, '/bar/pay/platform/orphan-refund', { payTxnId: orp2.id, reason: '平台人工核查重退', requestId: 'op-p12-plat-' + orp2.id }), '平台新号退回')
  assert.equal(platOk.amount, 6800)
})
