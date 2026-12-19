// 1.0.0 Batch 2（3A + 4C + 5A）：基础年费不免（最低¥2,000/年）+ 5天全功能试用不污染everOn + 到期存酒/老会员余额保护 + ¥60,000/月真实通道达标免次月（含扫码储值净额与跨月退款冲红 + 单店覆写 + 首月观察期）+ H5独立续期
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { createHmac, randomBytes } from 'node:crypto'
import { BASE, call, createShops, loadEnv, rid, sql } from './lib.mjs'

const WX = 1, CASH = 3
const MODULE_OFF = 1100009000
const SUB_BASE_FEE_TOO_LOW = 1100052002
const KEY = loadEnv().BARPOS_PAY_MOCK_NOTIFY_KEY || ''

let ctx, A, B, platform
let pGt, tA1, tA2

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
  return { status: res.status, text: await res.text() }
}

const isSixAm = (raw) => {
  const d = new Date(typeof raw === 'number' ? raw : Number(raw))
  return !Number.isNaN(d.getTime()) && d.getHours() === 6 && d.getMinutes() === 0
}
const ymd = (raw) => {
  const d = new Date(typeof raw === 'number' ? raw : Number(raw))
  const p = (v) => (v < 10 ? '0' + v : String(v))
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'B2订阅免单')
  ;({ A, B } = ctx.shops)
  platform = ctx.root
  const areaA = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区A')
  const idsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'S', start: 1, count: 4, seats: 4 }), '建桌A')
  const listA = ok(await get(A, '/bar/table/list'), '查桌A')
  tA1 = listA.find((t) => t.id === idsA[0])
  tA2 = listA.find((t) => t.id === idsA[1])
  const catA = ok(await post(A, '/bar/category/create', { name: '精选' }), '建类A')
  pGt = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '金汤力', price: 6800 }), '建酒A')
})

after(async () => {
  sql(`DELETE FROM bar_shop_sub WHERE tenant_id IN (${A.tenantId}, ${B.tenantId})`)
  sql(`DELETE FROM bar_shop_sub_bill WHERE tenant_id IN (${A.tenantId}, ${B.tenantId})`)
  sql(`DELETE FROM bar_pay_merchant_route WHERE tenant_id IN (${A.tenantId}, ${B.tenantId})`)
  sql(`DELETE FROM bar_pay_channel_txn WHERE tenant_id IN (${A.tenantId}, ${B.tenantId})`)
  // 恢复全局门槛默认值 6000000
  await post(platform, '/bar/sub/platform/global-threshold', { thresholdFen: 6000000 })
  await ctx.cleanup()
})

test('3A：双轨年费校验（直客轨>=0免费收银，年费买断轨最低¥2,000硬拦截）；5天试用全开且绝不污染 bar_shop_module；到期锁 AI 与新增，但放行在存存酒与正余额老会员卡', async () => {
  // 1. 年费开户包/买断轨低于 ¥2,000 必须拦截；直客轨负数拦截、0元基础免费放行
  const badAnnualFee = await post(platform, '/bar/sub/platform/init-trial', {
    tenantId: A.tenantId,
    planType: 'ANNUAL_BUYOUT',
    baseAnnualFeeFen: 199999,
  })
  assert.equal(badAnnualFee.code, SUB_BASE_FEE_TOO_LOW, '年费买断轨不可低于 2000 元')
  const negDirectFee = await post(platform, '/bar/sub/platform/init-trial', {
    tenantId: A.tenantId,
    planType: 'TRIAL_MONTHLY_WAIVE',
    baseAnnualFeeFen: -1,
  })
  assert.equal(negDirectFee.code, 1100052009, '直客轨基础年费不可为负数')

  // 2. 初始化直客轨 5 天全功能试用（baseAnnualFeeFen=0 免费收银，2026-10-15 月中注册观察期顺延至 2026-11）
  const subA = ok(await post(platform, '/bar/sub/platform/init-trial', {
    tenantId: A.tenantId,
    registeredAt: '2026-10-15T20:00:00',
    baseAnnualFeeFen: 0,
    planType: 'TRIAL_MONTHLY_WAIVE',
  }), '初始化A直客免费收银+5天试用')
  assert.equal(subA.baseAnnualFeeFen, 0, '直客轨支持基础收银 0 元免费')
  assert.equal(subA.graceUntilMonth, '2026-11', '月中注册应顺延首个完整自然月观察期')
  assert.ok(isSixAm(subA.trialEndAt), '试用到期必须对齐 06:00 营业日切点')

  // 切换至年费买断轨但未同步抬高年费至 >=200000 必须被拦截
  const badSwitch = await post(platform, '/bar/sub/platform/save', {
    tenantId: A.tenantId,
    planType: 'ANNUAL_BUYOUT',
  })
  assert.equal(badSwitch.code, SUB_BASE_FEE_TOO_LOW, '0元直客切年费买断轨须同步配齐 >=200000 年费')

  // 试用期间把到期时间调到未来 5 天以确认全部模块动态解锁，且 bar_shop_module 0 行污染
  const futureTrial = new Date(Date.now() + 5 * 86400 * 1000).toISOString().slice(0, 10) + 'T06:00:00'
  ok(await post(platform, '/bar/sub/platform/save', { tenantId: A.tenantId, trialEndAt: futureTrial }), '设置活跃试用')
  const modRows = Number(sql(`SELECT COUNT(*) FROM bar_shop_module WHERE tenant_id = ${A.tenantId} AND deleted = 0`))
  assert.equal(modRows, 0, '5天试用严禁往 bar_shop_module 预插行污染 everOn')

  const meTrial = ok(await get(A, '/bar/shop/me'), '试用期me')
  assert.ok(meTrial.modules.includes('ai') && meTrial.modules.includes('wine') && meTrial.modules.includes('member'), '试用期动态全开8大模块')
  ok(await get(A, '/bar/ai/brief'), '试用期AI简报畅通')

  // Helium P1-6：平台显式关停商业门店 ai 模块必须立即生效拦截，恢复后重开
  ok(await post(platform, '/bar/module/set', { tenantId: A.tenantId, module: 'ai', enabled: false }), '平台显式关ai')
  assert.equal((await get(A, '/bar/ai/brief')).code, MODULE_OFF, '平台显式关停优先于试用期解锁')
  sql(`DELETE FROM bar_shop_module WHERE tenant_id = ${A.tenantId} AND module = 'ai'`)
  ok(await get(A, '/bar/ai/brief'), '删掉显式关停后恢复试用期解锁')

  // 试用期内：存一瓶酒 + 建一张 500 元会员卡
  const wineId = ok(await post(A, '/bar/wine/store', { productName: '麦卡伦12年', customerName: '陈先生', customerPhone: '13800138801', remain: 100, count: 1, requestId: rid() }), '试用期存酒')[0]
  const topupTxnId = ok(await post(A, '/bar/member/topup', { phone: '13800138801', name: '陈先生', principal: 50000, gift: 0, payMethod: CASH, requestId: rid() }), '试用期线下充卡')
  const card = ok(await get(A, '/bar/member/find', { phone: '13800138801' }), '查卡')

  // 3. 把试用到期时间回拨至过去（模拟 5 天试用结束未付费且未达标）
  ok(await post(platform, '/bar/sub/platform/save', { tenantId: A.tenantId, trialEndAt: '2026-01-01T06:00:00' }), '试用到期')
  const meExp = ok(await get(A, '/bar/shop/me'), '到期me')
  assert.ok(!meExp.modules.includes('ai') && !meExp.modules.includes('member') && !meExp.modules.includes('wine'), '到期后AI和增值模块关闭')
  assert.ok(meExp.modulesOff.includes('wine'), '有在存酒时 wine 进入 modulesOff 保留只读取酒入口')
  assert.equal(meExp.memberBalanceGrace, true, '有正余额老卡时开启 memberBalanceGrace')

  // 到期拦截：AI 简报、AI 问数、新存酒、新充卡全部报 MODULE_OFF
  assert.equal((await get(A, '/bar/ai/brief')).code, MODULE_OFF, '到期锁 AI 简报')
  assert.equal((await post(A, '/bar/ai/ask', { q: '今天实收多少' })).code, MODULE_OFF, '到期锁 AI 问数')
  assert.equal((await post(A, '/bar/wine/store', { productName: '新酒', customerName: '王', customerPhone: '13800138802', remain: 100, count: 1, requestId: rid() })).code, MODULE_OFF, '到期禁新存酒')
  assert.equal((await post(A, '/bar/member/topup', { phone: '13800138802', name: '新客', principal: 10000, payMethod: CASH, requestId: rid() })).code, MODULE_OFF, '到期禁新充卡')

  // 到期保护（3A）：老存酒照常可查可取；有正余额老会员卡照常可查、可扣卡消费、可退卡
  const wines = ok(await get(A, '/bar/wine/list'), '到期查存酒')
  assert.equal(wines.readonly, true)
  assert.ok(wines.list.some((w) => w.id === wineId))
  ok(await post(A, '/bar/wine/take', { id: wineId, remainAfter: 0, customerPhone: '13800138801', requestId: rid() }), '到期取老存酒')

  assert.equal(ok(await get(A, '/bar/member/find', { phone: '13800138801' }), '到期查老卡').principalBalance, 50000)
  const o1 = ok(await post(A, '/bar/order/open', { tableId: tA1.id, guests: 2 }), '开台扣老卡')
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: pGt, quantity: 1 }], requestId: rid() }), '点单')
  ok(await post(A, '/bar/member/pay', { orderId: o1, cardId: card.id, amount: 6800, clearTable: true, requestId: rid() }), '到期老会员扣卡消费')
  assert.equal(ok(await get(A, '/bar/member/find', { phone: '13800138801' }), '扣后余额').principalBalance, 43200)
  assert.ok(topupTxnId > 0)
})

test('4C：真实通道月净流水达标免单（默认¥60,000 + 单店覆写¥80,000 + 含扫码储值净额 + 跨月退款负结转 + 首月观察期 + 幂等 + 防未来月考核）', async () => {
  // 给 B 店初始化订阅（2026-08-01 注册无跨月观察期）并测试单店覆写门槛 = 80,000 元
  const subB = ok(await post(platform, '/bar/sub/platform/init-trial', {
    tenantId: B.tenantId,
    registeredAt: '2026-08-01T12:00:00',
    baseAnnualFeeFen: 200000,
    planType: 'TRIAL_MONTHLY_WAIVE',
  }), '初始化B')
  assert.equal(subB.graceUntilMonth, '2026-08')
  assert.equal(ok(await get(platform, '/bar/sub/platform/global-threshold'), '全局默认门槛'), 6000000)

  // Helium P1-8：严禁提前考核当月或未来月份
  const futureWaiver = await post(platform, '/bar/sub/platform/run-waiver', { tenantId: B.tenantId, billingMonth: '2027-06' })
  assert.equal(futureWaiver.code, 1100052006, '未来月份考核必须被拒')

  // 造 2026-08 流水：
  // - mock 通道 10,000,000 分（10万元）→ 必须严格剔除！
  // - 真实通道 agg_primary 订单实收 4,500,000 分（¥45,000）+ 真实通道扫码储值 biz_scene=2 实收 2,000,000 分（¥20,000）= ¥65,000
  const txMock = 'P_MOCK_' + randomBytes(6).toString('hex')
  const txOrd = 'P_REAL_ORD_' + randomBytes(6).toString('hex')
  const txMem = 'P_REAL_MEM_' + randomBytes(6).toString('hex')
  sql(`INSERT INTO bar_pay_channel_txn (kind, txn_no, channel, config_key, sub_mch_id, biz_scene, order_id, payment_id, amount, status, done_at, tenant_id)
       VALUES (1, '${txMock}', 'mock', 'default', NULL, 1, 0, 0, 10000000, 1, '2026-08-15 22:00:00', ${B.tenantId}),
              (1, '${txOrd}', 'agg_primary', 'default', 'SUB_B_1', 1, 0, 0, 4500000, 1, '2026-08-15 22:00:00', ${B.tenantId}),
              (1, '${txMem}', 'agg_primary', 'default', 'SUB_B_1', 2, 0, 0, 2000000, 1, '2026-08-18 23:00:00', ${B.tenantId})`)

  // 先把 B 店单店门槛覆写为 80,000 元（8,000,000 分）：¥65,000 < ¥80,000 → 2026-08 不免单，出 ¥99 待付账单！
  ok(await post(platform, '/bar/sub/platform/save', { tenantId: B.tenantId, monthlyThresholdFen: 8000000 }), 'B单店覆写8万门槛')
  const billAug = ok(await post(platform, '/bar/sub/platform/run-waiver', { tenantId: B.tenantId, billingMonth: '2026-08' }), '考核2026-08')
  assert.equal(billAug.channelOrderNetFen, 4500000, '真实订单净实收 45,000（剔除 mock 10 万）')
  assert.equal(billAug.memberTopupNetFen, 2000000, '真实扫码储值净额 20,000 计入达标流水')
  assert.equal(billAug.effectiveNetFen, 6500000)
  assert.equal(billAug.thresholdFen, 8000000)
  assert.equal(billAug.payStatus, 0, '6.5 万低于单店覆写 8 万门槛，未免单')
  assert.equal(billAug.amountFen, 9900)

  // 重复跑 2026-08 必须幂等返回同一张账单
  const billAugAgain = ok(await post(platform, '/bar/sub/platform/run-waiver', { tenantId: B.tenantId, billingMonth: '2026-08' }), '幂等重跑2026-08')
  assert.equal(billAugAgain.id, billAug.id)

  // 2026-09：清掉 B 单店覆写（回归全局 60,000 元），并模拟 2026-09 发生跨月大额原路退款 -¥10,000（净额为负滚账冲红！）
  ok(await post(platform, '/bar/sub/platform/save', { tenantId: B.tenantId, clearThresholdOverride: true }), 'B回归全局6万门槛')
  const txRefSep = 'R_REAL_SEP_' + randomBytes(6).toString('hex')
  sql(`INSERT INTO bar_pay_channel_txn (kind, txn_no, pay_txn_no, channel, config_key, sub_mch_id, biz_scene, order_id, payment_id, amount, status, done_at, tenant_id)
       VALUES (2, '${txRefSep}', '${txMem}', 'agg_primary', 'default', 'SUB_B_1', 2, 0, 0, 1000000, 12, '2026-09-05 21:00:00', ${B.tenantId})`)
  const billSep = ok(await post(platform, '/bar/sub/platform/run-waiver', { tenantId: B.tenantId, billingMonth: '2026-09' }), '考核2026-09跨月退款')
  assert.equal(billSep.effectiveNetFen, -1000000, '跨月退款使 9 月净额为 -10,000 元')
  assert.equal(billSep.payStatus, 0)

  // 2026-10：10 月真实通道净实收 ¥65,000，扣减 9 月滚转冲红 -¥10,000 后有效净流水 = ¥55,000 < ¥60,000 → 不免单！
  const txOct1 = 'P_REAL_OCT1_' + randomBytes(6).toString('hex')
  sql(`INSERT INTO bar_pay_channel_txn (kind, txn_no, channel, config_key, sub_mch_id, biz_scene, order_id, payment_id, amount, status, done_at, tenant_id)
       VALUES (1, '${txOct1}', 'agg_primary', 'default', 'SUB_B_1', 1, 0, 0, 6500000, 1, '2026-10-10 22:00:00', ${B.tenantId})`)
  const billOct = ok(await post(platform, '/bar/sub/platform/run-waiver', { tenantId: B.tenantId, billingMonth: '2026-10' }), '考核2026-10冲红')
  assert.equal(billOct.carryInFen, -1000000, '上月负额自动滚入 10 月冲红')
  assert.equal(billOct.effectiveNetFen, 5500000, '65,000 - 10,000 = 55,000 < 60,000')
  assert.equal(billOct.payStatus, 0)

  // 2026-11：真实订单 ¥40,000 + 真实扫码储值 ¥22,000 = ¥62,000 >= ¥60,000 → 自动免单，覆盖至 2027-01-04 06:00:00（彻底消除1~3号断服窗口！）
  const txNov1 = 'P_REAL_NOV1_' + randomBytes(6).toString('hex')
  const txNov2 = 'P_REAL_NOV2_' + randomBytes(6).toString('hex')
  sql(`INSERT INTO bar_pay_channel_txn (kind, txn_no, channel, config_key, sub_mch_id, biz_scene, order_id, payment_id, amount, status, done_at, tenant_id)
       VALUES (1, '${txNov1}', 'agg_primary', 'default', 'SUB_B_1', 1, 0, 0, 4000000, 1, '2026-11-12 22:00:00', ${B.tenantId}),
              (1, '${txNov2}', 'agg_primary', 'default', 'SUB_B_1', 2, 0, 0, 2200000, 1, '2026-11-18 22:00:00', ${B.tenantId})`)
  const billNov = ok(await post(platform, '/bar/sub/platform/run-waiver', { tenantId: B.tenantId, billingMonth: '2026-11' }), '考核2026-11达标免单')
  assert.equal(billNov.payStatus, 2, '6.2 万达标自动免单')
  assert.equal(billNov.amountFen, 0)
  assert.equal(ymd(billNov.periodEndAt), '2027-01-04', '免单覆盖延至次次月4号，彻底消除1~3号断服空窗')
  assert.ok(isSixAm(billNov.periodEndAt), '免单覆盖次月对齐 06:00')

  // A 店在 2026-10-15 注册（graceUntilMonth=2026-11），即使 2026-10 真实通道为 0，观察期也自动免单顺延！
  const billAGrace = ok(await post(platform, '/bar/sub/platform/run-waiver', { tenantId: A.tenantId, billingMonth: '2026-10' }), 'A店首月观察期免单')
  assert.equal(billAGrace.payStatus, 2, '注册当月不满整月应触发观察期自动顺延免单')
  assert.equal(billAGrace.amountFen, 0)

  // Opus P2-5：已预付 AI 至 2027-05-01 06:00 的 A 店，2026-11（已过观察期）达标免单时必须在现有到期日基础上顺延 +1 个月至 2027-06-01 06:00
  ok(await post(platform, '/bar/sub/platform/save', { tenantId: A.tenantId, aiExpireAt: '2027-05-01T06:00:00' }), 'A预付AI至2027-05-01')
  const txANov = 'P_REAL_ANOV_' + randomBytes(6).toString('hex')
  sql(`INSERT INTO bar_pay_channel_txn (kind, txn_no, channel, config_key, sub_mch_id, biz_scene, order_id, payment_id, amount, status, done_at, tenant_id)
       VALUES (1, '${txANov}', 'agg_primary', 'default', 'SUB_A_1', 1, 0, 0, 6200000, 1, '2026-11-10 22:00:00', ${A.tenantId})`)
  const billANov = ok(await post(platform, '/bar/sub/platform/run-waiver', { tenantId: A.tenantId, billingMonth: '2026-11' }), 'A预付店11月达标顺延')
  assert.equal(billANov.payStatus, 2)
  const stA = ok(await get(A, '/bar/sub/status'), '查A顺延后到期日')
  assert.equal(ymd(stA.aiExpireAt), '2027-06-01', '预付 AI 门店达标免单必须在原到期日基础上顺延 1 个月')
})

test('5A & 4C 闭环：独立 H5 自助续期（平台主商户 config_key=platform）+ 真实通道扫码储值与撤销原路退回', async () => {
  // 1. 先让 A 店到期，随后通过独立 H5 自助续期 ¥99/月
  ok(await post(platform, '/bar/sub/platform/save', {
    tenantId: A.tenantId, trialEndAt: '2026-01-01T06:00:00', aiExpireAt: '2026-01-01T06:00:00',
  }), 'A设为已到期')
  assert.equal((await get(A, '/bar/ai/brief')).code, MODULE_OFF)

  const coRid = rid()
  const co = ok(await post(A, '/bar/sub/checkout', { kind: 1, periods: 1, requestId: coRid }), 'H5创建AI月订账单')
  assert.equal(co.amountFen, 9900)
  assert.equal(co.paid, false)
  assert.ok(co.payNo)
  // Helium P1-5：同 rid 改期数重放必须报 REQUEST_ID_REUSED 防少付多得
  const tamperedCheckout = await post(A, '/bar/sub/checkout', { kind: 1, periods: 2, requestId: coRid })
  assert.equal(tamperedCheckout.code, 1100017001, '同 rid 变更期数必须拦截')

  // 回调走平台主商户配置组 /notify/mock/platform
  const paidRes = await notify(co.channel, { payNo: co.payNo, channelTradeNo: 'T_SAAS_1', amount: 9900, status: 'SUCCESS', method: WX }, 'platform')
  assert.equal(paidRes.status, 200)
  const bst = ok(await get(A, '/bar/sub/bill-status', { billId: co.billId }), '查账单状态')
  assert.equal(bst.paid, true)
  assert.ok(isSixAm(bst.periodEndAt), '续期到期时间对齐 06:00')

  // 续期到账后 AI 管家与会员模块即刻解锁！
  ok(await get(A, '/bar/ai/brief'), 'H5续期到账后AI立即解锁')

  // 2. 真实通道扫码会员储值（biz_scene=2）→ 回调入卡带 channel_txn_no → 撤销储值触发通道原路退回（kind=2, biz_scene=2）
  const memCo = ok(await post(A, '/bar/member/topup-channel-create', {
    phone: '13900139999', name: '扫码储值客', principal: 30000, gift: 3000, payMethod: WX, requestId: rid(),
  }), '发起扫码储值下单')
  assert.ok(memCo.payNo)
  assert.equal(memCo.amount, 30000)

  const memPaid = await notify(memCo.channel, { payNo: memCo.payNo, channelTradeNo: 'T_MEM_TOPUP_1', amount: 30000, status: 'SUCCESS', method: WX }, 'default')
  assert.equal(memPaid.status, 200)
  const card = ok(await get(A, '/bar/member/find', { phone: '13900139999' }), '查扫码储值卡')
  assert.equal(card.principalBalance, 30000)
  assert.equal(card.giftBalance, 3000)
  const txns = ok(await get(A, '/bar/member/txns', { cardId: card.id }), '查会员流水')
  const topupRow = txns.find((x) => x.type === 1)
  assert.ok(topupRow)
  const chTxnNo = String(sql(`SELECT channel_txn_no FROM bar_member_txn WHERE id = ${topupRow.id}`)).trim()
  assert.equal(chTxnNo, memCo.payNo, '扫码储值必须记录 channel_txn_no')

  // 撤销这笔扫码储值 → 必须在事务外原路退回通道资金（kind=2, biz_scene=2, status=12），持久化 undo_rid 且幂等重放安全
  const undoRid = rid()
  const undoId1 = ok(await post(A, '/bar/member/topup-undo', { txnId: topupRow.id, reason: '客人充错原路退回', requestId: undoRid }), '撤销扫码储值')
  const undoId2 = ok(await post(A, '/bar/member/topup-undo', { txnId: topupRow.id, reason: '客人充错原路退回', requestId: undoRid }), '同rid幂等重放撤销')
  assert.equal(undoId2, undoId1, '同 rid 幂等重放必须返回同一撤销流水号')
  const refCnt = Number(sql(`SELECT COUNT(*) FROM bar_pay_channel_txn WHERE pay_txn_no = '${memCo.payNo}' AND kind = 2 AND biz_scene = 2 AND status = 12 AND amount = 30000`))
  assert.equal(refCnt, 1, '撤销扫码储值必须记一笔 biz_scene=2 原路退款流水自动冲减达标净流水')
  const savedUndoRid = String(sql(`SELECT undo_rid FROM bar_member_txn WHERE id = ${topupRow.id}`)).trim()
  assert.equal(savedUndoRid, undoRid, '撤回流水必须持久化首笔锁定幂等号 undo_rid')
  const txnsAfterUndo = ok(await get(A, '/bar/member/txns', { cardId: card.id }), '撤后查流水')
  assert.equal(txnsAfterUndo.find((x) => x.id === topupRow.id)?.undoStatus, 2, 'TxnVO 必须透出 undoStatus=2')
  assert.equal(ok(await get(A, '/bar/member/find', { phone: '13900139999' }), '撤后余额').balance, 0)

  // 3. 平台人工补录年费买断方案（ANNUAL_BUYOUT）与最低年费 ¥2,000 校验
  const badBaseRenew = await post(platform, '/bar/sub/platform/manual-renew', {
    tenantId: A.tenantId, kind: 2, periods: 1, amountFen: 150000, requestId: rid(),
  })
  assert.equal(badBaseRenew.code, SUB_BASE_FEE_TOO_LOW)
  const buyoutBill = ok(await post(platform, '/bar/sub/platform/manual-renew', {
    tenantId: A.tenantId, kind: 3, periods: 1, amountFen: 98000, remark: '对公买断一年增值包', requestId: rid(),
  }), '对公买断增值包')
  assert.equal(buyoutBill.payStatus, 1)
  const stAfter = ok(await get(A, '/bar/sub/status'), '买断后状态')
  assert.equal(stAfter.planType, 'ANNUAL_BUYOUT')
  assert.equal(stAfter.aiActive, true)
})
