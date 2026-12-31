// v1.5.0 Slice 2 · 会员扣款策略重构 + 桌台充值订单闭环（#3、#4、#6a/b/c/d；K3/K4 + P1-4~P1-7）
// 先红后绿 E2E：SQL 141（bar_member_level.deduct_mode + bar_member_txn.table_order_id）
// 覆盖：3种扣款顺序 × 四桶限卡矩阵、手填拆扣与越界拦截、幂等指纹校验、giveBack 等比差分0分尾差与联动 BarEffectivePerf、
// manualConsume 遵循等级顺序、安全受控桌台撤充（双权/同营业日/跨班/跨日拦截/日结拦截/通道19参&跨日续退）、
// 跨开台时间充值转单、moveOrder/mergeOrder 迁移充值单、改下单人/改业绩归属权限隔离、双店隔离。
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { createHmac } from 'node:crypto'
import { BASE, call, createShops, addStaff, setModules, loadEnv, sql, rid } from './lib.mjs'

const WX = 1, ALI = 2, CASH = 3, MEMBER = 5
const PERM_DENIED = 1100007000
const REQUEST_ID_REUSED = 1100017001
const KEY = loadEnv().BARPOS_PAY_MOCK_NOTIFY_KEY || ''

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what, code) => {
  if (code != null) assert.equal(r.code, code, `${what}期望错误码 ${code}，实得 ${r.code} ${r.msg}`)
  else assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`)
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

const signOf = (ts, body) => createHmac('sha256', KEY).update(ts + '.' + body).digest('hex')
async function notify(channel, payload, configKey = 'default') {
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

let ctx, A, B, platform
let ownerAId
let cashierOnly, refundOnly, dualCashier, adminStaff, waiterPlain, disabledStaff, bStaff
let catA, pB0, pB1, pB2, pB3, catB, pBShop
const tablesA = []
let tableB1

const nextTable = () => {
  const t = tablesA.shift()
  assert.ok(t, 'A 店测试桌台不够用')
  return t
}

async function openTable(who, tbl, staffId) {
  const body = { tableId: tbl.id, guests: 2, requestId: rid('op') }
  if (staffId != null) body.staffId = staffId
  return ok(await post(who, '/bar/order/open', body), `开台 ${tbl.no}`)
}

async function addItem(who, orderId, productId, quantity = 1) {
  ok(await post(who, '/bar/order/place', {
    orderId, items: [{ productId, quantity }], requestId: rid('add'),
  }), '加酒')
}

async function createFundedCard(phone, name, principal, gift, levelCode = 'V0') {
  ok(await post(A, '/bar/member/topup', {
    phone, name, principal, gift, payMethod: WX, requestId: rid('tp'),
  }), `建卡充 ${phone}`)
  const c = ok(await get(A, '/bar/member/find', { phone }), '查卡')
  if (levelCode !== 'V0') {
    ok(await post(A, '/bar/member/card-update', { cardId: c.id, levelCode }), `升卡至 ${levelCode}`)
  }
  return ok(await get(A, '/bar/member/find', { phone }), '复查卡')
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'v150Slice2')
  ;({ A, B } = ctx.shops)
  platform = ctx.root
  await setModules(ctx.root, A, ['member', 'perf', 'promo'], true)
  await setModules(ctx.root, B, ['member', 'perf'], true)

  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: '自动测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 30,
  }), '调A店账号上限')

  ownerAId = ok(await get(A, '/bar/staff/list'), 'A员工列表').find((u) => u.owner).userId

  const areaA = ok(await post(A, '/bar/area/create', { name: '主区' }), 'A建区域')
  const idsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'M', start: 1, count: 35, seats: 4 }), 'A建桌台')
  const tableRowsA = ok(await get(A, '/bar/table/list'), 'A查桌台')
  for (const id of idsA) {
    const row = tableRowsA.find((x) => x.id === id)
    tablesA.push({ id, no: row.no || row.tableNo })
  }

  const areaB = ok(await post(B, '/bar/area/create', { name: 'B区' }), 'B建区域')
  const idsB = ok(await post(B, '/bar/table/batch-create', { areaId: areaB, prefix: 'B', start: 1, count: 2, seats: 4 }), 'B建桌台')
  tableB1 = { id: idsB[0], no: 'B1' }

  catA = ok(await post(A, '/bar/category/create', { name: '酒水' }), 'A建分类')
  // B0=0全卡, B1=1仅本金, B2=2仅赠金, B3=3禁会员卡
  pB0 = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '全卡威士忌', price: 10000, memberPayPolicy: 0 }), '建B0商品100')
  pB1 = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '仅本金香槟', price: 10000, memberPayPolicy: 1 }), '建B1商品100')
  pB2 = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '仅赠金小吃', price: 10000, memberPayPolicy: 2 }), '建B2商品100')
  pB3 = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '禁卡特调', price: 10000, memberPayPolicy: 3 }), '建B3商品100')

  catB = ok(await post(B, '/bar/category/create', { name: 'B酒水' }), 'B建分类')
  pBShop = ok(await post(B, '/bar/product/create', { categoryId: catB, name: 'B啤酒', price: 5000 }), 'B建商品')

  cashierOnly = await addStaff(A, '收银小陈', { canCash: true, canRefund: false, canAdmin: false })
  refundOnly = await addStaff(A, '退款小赵', { canCash: false, canRefund: true, canAdmin: false })
  dualCashier = await addStaff(A, '双权吧台', { canCash: true, canRefund: true, canAdmin: false, canShift: true })
  adminStaff = await addStaff(A, '店长阿杰', { canAdmin: true, canCash: true, canRefund: true, canShift: true, canSeeSales: true })
  waiterPlain = await addStaff(A, '普通服务员', { canCash: false, canRefund: false, canAdmin: false })
  disabledStaff = await addStaff(A, '离职小吴', { canCash: true })
  ok(await post(A, '/bar/staff/status', { userId: disabledStaff.id, status: 1 }), '停用离职员工')
  bStaff = await addStaff(B, 'B店收银', { canCash: true, canRefund: true, canAdmin: true })

  ok(await post(A, '/bar/perf/rule-save', { rateBp: 1000, products: [] }), '保存提成规则')

  // 配置 3 档等级：V0=1优先本金, V1=2优先赠金, V2=3按实时余额比例
  ok(await post(A, '/bar/member/levels-save', {
    levels: [
      { levelCode: 'V0', name: '普通会员', sort: 0, upgradeMode: 0, upgradeThreshold: 0, priceType: 0, discountRate: 100, deductMode: 1, enabled: true },
      { levelCode: 'V1', name: '优先赠金卡', sort: 1, upgradeMode: 0, upgradeThreshold: 100000, priceType: 0, discountRate: 100, deductMode: 2, enabled: true },
      { levelCode: 'V2', name: '比例扣款卡', sort: 2, upgradeMode: 0, upgradeThreshold: 300000, priceType: 0, discountRate: 100, deductMode: 3, enabled: true },
    ],
  }), '配置V0/V1/V2扣款顺序')
})

after(async () => {
  sql(`DELETE FROM bar_daily_close WHERE tenant_id IN (${A.tenantId}, ${B.tenantId})`)
  sql(`DELETE FROM bar_pay_merchant_route WHERE tenant_id IN (${A.tenantId}, ${B.tenantId})`)
  sql(`DELETE FROM bar_pay_channel_txn WHERE tenant_id IN (${A.tenantId}, ${B.tenantId})`)
  await ctx?.cleanup()
})

test('1) #3 会员等级 deductMode 读写校验 + 3 种扣款顺序 × 四桶限卡矩阵 + preview(amount) + manualConsume', async () => {
  // 1a. 等级列表读回 deductMode，非法值拦截
  const lvs = ok(await get(A, '/bar/member/levels'), '读等级列表')
  assert.equal(lvs.find((x) => x.levelCode === 'V0').deductMode, 1)
  assert.equal(lvs.find((x) => x.levelCode === 'V1').deductMode, 2)
  assert.equal(lvs.find((x) => x.levelCode === 'V2').deductMode, 3)

  fail(await post(A, '/bar/member/levels-save', {
    levels: [{ levelCode: 'V0', name: '坏配置', sort: 0, upgradeMode: 0, upgradeThreshold: 0, priceType: 0, discountRate: 100, deductMode: 4, enabled: true }],
  }), 'deductMode=4 必须拦截')
  fail(await post(A, '/bar/member/levels-save', {
    levels: [{ levelCode: 'V0', name: '坏配置0', sort: 0, upgradeMode: 0, upgradeThreshold: 0, priceType: 0, discountRate: 100, deductMode: 0, enabled: true }],
  }), 'deductMode=0 必须拦截')

  // 1b. 四桶混单（B0=100 + B1=100 + B2=100 + B3=100 -> 整单400，maxAll=300, capP=200, capG=200）
  // 建 3 张卡（每张初始本金 30000、赠金 60000 -> 比例 1:2）
  const cV0 = await createFundedCard('13815020001', '优先本金客', 30000, 60000, 'V0')
  const cV1 = await createFundedCard('13815020002', '优先赠金客', 30000, 60000, 'V1')
  const cV2 = await createFundedCard('13815020003', '比例扣款客', 30000, 60000, 'V2')

  // --- V0（deductMode=1 优先本金）---
  const ord0 = await openTable(A, nextTable(), ownerAId)
  await addItem(A, ord0, pB0, 1); await addItem(A, ord0, pB1, 1); await addItem(A, ord0, pB2, 1); await addItem(A, ord0, pB3, 1)
  // 默认 amount=maxPayable=30000 -> pMin=10000, pMax=20000; mode=1 -> (20000, 10000)
  const pv0 = ok(await get(A, '/bar/member/pay-preview', { orderId: ord0, cardId: cV0.id }), 'V0整单预览')
  assert.equal(pv0.deductMode, 1)
  assert.equal(pv0.maxPayable, 30000)
  assert.equal(pv0.minPrincipal, 10000)
  assert.equal(pv0.maxPrincipal, 20000)
  assert.equal(pv0.defaultFromPrincipal, 20000)
  assert.equal(pv0.defaultFromGift, 10000)
  // 部分金额 amount=15000 -> pMin=0, pMax=15000; mode=1 -> (15000, 0)
  const pv0Part = ok(await get(A, '/bar/member/pay-preview', { orderId: ord0, cardId: cV0.id, amount: 15000 }), 'V0部分预览')
  assert.equal(pv0Part.minPrincipal, 0)
  assert.equal(pv0Part.maxPrincipal, 15000)
  assert.equal(pv0Part.defaultFromPrincipal, 15000)
  assert.equal(pv0Part.defaultFromGift, 0)
  ok(await post(A, '/bar/member/pay', { orderId: ord0, cardId: cV0.id, amount: 30000, requestId: rid('p0') }), 'V0自动扣300')
  const cV0After = ok(await get(A, '/bar/member/find', { phone: '13815020001' }), '查V0余')
  assert.deepEqual([cV0After.principalBalance, cV0After.giftBalance], [10000, 50000], 'V0 应扣本金200+赠金100')

  // --- V1（deductMode=2 优先赠金，受 B1 约束不可突破 pMin=10000）---
  const ord1 = await openTable(A, nextTable(), ownerAId)
  await addItem(A, ord1, pB0, 1); await addItem(A, ord1, pB1, 1); await addItem(A, ord1, pB2, 1); await addItem(A, ord1, pB3, 1)
  const pv1 = ok(await get(A, '/bar/member/pay-preview', { orderId: ord1, cardId: cV1.id }), 'V1整单预览')
  assert.equal(pv1.deductMode, 2)
  assert.equal(pv1.minPrincipal, 10000)
  assert.equal(pv1.maxPrincipal, 20000)
  assert.equal(pv1.defaultFromPrincipal, 10000, 'V1 优先赠金但不突破 B1 底线 pMin=10000')
  assert.equal(pv1.defaultFromGift, 20000)
  // 超限预览 amount=35000 (> maxPayable=30000) 返回 rejectReason
  const pv1Over = ok(await get(A, '/bar/member/pay-preview', { orderId: ord1, cardId: cV1.id, amount: 35000 }), 'V1超限预览')
  assert.ok(pv1Over.rejectReason, '超过 maxPayable 预览应返回拒绝原因')
  assert.equal(pv1Over.defaultFromPrincipal, 0)
  ok(await post(A, '/bar/member/pay', { orderId: ord1, cardId: cV1.id, amount: 30000, requestId: rid('p1') }), 'V1自动扣300')
  const cV1After = ok(await get(A, '/bar/member/find', { phone: '13815020002' }), '查V1余')
  assert.deepEqual([cV1After.principalBalance, cV1After.giftBalance], [20000, 40000], 'V1 应扣本金100+赠金200')

  // --- V2（deductMode=3 按实时余额比例 30000:60000 = 1:2；1.5.3 #3 默认向上进位到整元）---
  const ord2 = await openTable(A, nextTable(), ownerAId)
  await addItem(A, ord2, pB0, 2) // 20000 全卡 -> pMin=0, pMax=20000
  // 20000 * 30000 / 90000 = 6666.67 -> 进位到整元 6700 本金, 13300 赠金
  const pv2 = ok(await get(A, '/bar/member/pay-preview', { orderId: ord2, cardId: cV2.id }), 'V2比例预览')
  assert.equal(pv2.deductMode, 3)
  assert.equal(pv2.defaultFromPrincipal, 6700)
  assert.equal(pv2.defaultFromGift, 13300)
  ok(await post(A, '/bar/member/pay', { orderId: ord2, cardId: cV2.id, amount: 20000, requestId: rid('p2') }), 'V2比例扣200')
  const cV2After = ok(await get(A, '/bar/member/find', { phone: '13815020003' }), '查V2余')
  assert.deepEqual([cV2After.principalBalance, cV2After.giftBalance], [30000 - 6700, 60000 - 13300])

  // 1c. manualConsume 遵循卡等级 deductMode（V1 优先赠金、V2 按余额比例进位整元）
  const cMc1 = await createFundedCard('13815020004', '手工优先赠金', 10000, 10000, 'V1')
  ok(await post(A, '/bar/member/manual-consume', { cardId: cMc1.id, amount: 6000, reason: 'V1手工扣', requestId: rid('mc1') }), 'V1手工扣60')
  const cMc1After = ok(await get(A, '/bar/member/find', { phone: '13815020004' }), '查V1手工后')
  assert.deepEqual([cMc1After.principalBalance, cMc1After.giftBalance], [10000, 4000], 'V1 manualConsume 必须优先扣赠金')

  const cMc2 = await createFundedCard('13815020005', '手工比例扣', 10000, 20000, 'V2')
  ok(await post(A, '/bar/member/manual-consume', { cardId: cMc2.id, amount: 10000, reason: 'V2手工扣', requestId: rid('mc2') }), 'V2手工扣100')
  const cMc2After = ok(await get(A, '/bar/member/find', { phone: '13815020005' }), '查V2手工后')
  assert.deepEqual([cMc2After.principalBalance, cMc2After.giftBalance], [10000 - 3400, 20000 - 6600], 'V2 manualConsume 必须按比例进位整元扣')
})

test('2) #4 手填扣本金/扣赠金（整单 + 按品）与越界拦截 + 幂等指纹核对 (fromP, fromG)', async () => {
  const card = await createFundedCard('13815020010', '手填拆扣客', 50000, 50000, 'V0')
  // 混单：B0(100) + B1(100) + B2(100) -> target=30000, pMin=10000, pMax=20000
  const ord = await openTable(A, nextTable(), ownerAId)
  await addItem(A, ord, pB0, 1); await addItem(A, ord, pB1, 1); await addItem(A, ord, pB2, 1)

  // 越界拦截测试
  fail(await post(A, '/bar/member/pay', { orderId: ord, cardId: card.id, amount: 30000, fromPrincipal: 15000, fromGift: 10000, requestId: rid('bad1') }), '和不等amount拦截')
  fail(await post(A, '/bar/member/pay', { orderId: ord, cardId: card.id, amount: 30000, fromPrincipal: -100, fromGift: 30100, requestId: rid('bad2') }), '负数拦截')
  fail(await post(A, '/bar/member/pay', { orderId: ord, cardId: card.id, amount: 30000, fromPrincipal: 5000, fromGift: 25000, requestId: rid('bad3') }), '低于pMin(B1底线)拦截')
  fail(await post(A, '/bar/member/pay', { orderId: ord, cardId: card.id, amount: 30000, fromPrincipal: 25000, fromGift: 5000, requestId: rid('bad4') }), '超过pMax(B2上限)拦截')

  // 合法手填 (14000, 16000) 处于 [10000, 20000] 内
  const payRid1 = rid('manpay')
  const payId1 = ok(await post(A, '/bar/member/pay', {
    orderId: ord, cardId: card.id, amount: 30000, fromPrincipal: 14000, fromGift: 16000, requestId: payRid1,
  }), '手填拆扣整单')
  const cAfter1 = ok(await get(A, '/bar/member/find', { phone: '13815020010' }), '查手填后余')
  assert.deepEqual([cAfter1.principalBalance, cAfter1.giftBalance], [36000, 34000])

  // 同 rid 相同 (fromPrincipal, fromGift) 幂等重放成功；篡改拆扣必报 REQUEST_ID_REUSED
  const payIdReplay = ok(await post(A, '/bar/member/pay', {
    orderId: ord, cardId: card.id, amount: 30000, fromPrincipal: 14000, fromGift: 16000, requestId: payRid1,
  }), '同rid同拆扣重放')
  assert.equal(payIdReplay, payId1)
  fail(await post(A, '/bar/member/pay', {
    orderId: ord, cardId: card.id, amount: 30000, fromPrincipal: 15000, fromGift: 15000, requestId: payRid1,
  }), '同rid篡改拆扣必拦截', REQUEST_ID_REUSED)

  // 按品 payMemberItems 手填拆扣 + 单传 fromGift 自动补全 + 幂等指纹核对
  const ordItem = await openTable(A, nextTable(), ownerAId)
  await addItem(A, ordItem, pB0, 1); await addItem(A, ordItem, pB0, 1)
  const detail = ok(await get(A, '/bar/order/get', { id: ordItem }), '查按品单')
  const itemIds = detail.batches.flatMap((b) => b.items).map((i) => i.id)
  const itemRid = rid('itempay')
  const itemPayId = ok(await post(A, '/bar/member/pay', {
    orderId: ordItem, cardId: card.id, amount: 20000, itemIds, fromGift: 13000, requestId: itemRid,
  }), '按品单传fromGift自动补全fromPrincipal=7000')
  const cAfter2 = ok(await get(A, '/bar/member/find', { phone: '13815020010' }), '查按品后余')
  assert.deepEqual([cAfter2.principalBalance, cAfter2.giftBalance], [29000, 21000])
  assert.equal(ok(await post(A, '/bar/member/pay', {
    orderId: ordItem, cardId: card.id, amount: 20000, itemIds, fromPrincipal: 7000, fromGift: 13000, requestId: itemRid,
  }), '按品同rid等价重放'), itemPayId)
  fail(await post(A, '/bar/member/pay', {
    orderId: ordItem, cardId: card.id, amount: 20000, itemIds, fromPrincipal: 8000, fromGift: 12000, requestId: itemRid,
  }), '按品同rid篡改拆扣必拦截', REQUEST_ID_REUSED)
})

test('3) #4 giveBack 多次部分退款累计等比差分 0 分尾差 + 保留 principalFirst=true + 联动 BarEffectivePerf', async () => {
  // 开启「会员本金计提、赠金不计提」测试联动 BarEffectivePerf
  ok(await post(A, '/bar/shop/pay-commission', {
    wx: true, ali: true, cash: true, groupon: true, memberPrincipal: true, memberGift: false,
  }), '开会员本金计提/赠金不计提')

  const card = await createFundedCard('13815020020', '等比退款客', 20000, 30000, 'V0')
  const ord = await openTable(A, nextTable(), adminStaff.id)
  await addItem(A, ord, pB0, 3) // 300元
  // 手填扣本金 10000 + 赠金 20000（1:2 不可整除比例），结清订单
  const payId = ok(await post(A, '/bar/member/pay', {
    orderId: ord, cardId: card.id, amount: 30000, fromPrincipal: 10000, fromGift: 20000, clearTable: true, requestId: rid('gbp'),
  }), '扣卡100本+200赠结清')
  const c0 = ok(await get(A, '/bar/member/find', { phone: '13815020020' }), '扣后余额')
  assert.deepEqual([c0.principalBalance, c0.giftBalance], [10000, 10000])

  // 连续 3 次部分退款各 10000 分（100 元）：预期累计等比差分 (3333,6667) + (3334,6666) + (3333,6667) = (10000, 20000) 零尾差！
  ok(await post(A, '/bar/pay/refund', { paymentId: payId, amount: 10000, reason: '退1', requestId: rid('r1') }), '第1次退100')
  const c1 = ok(await get(A, '/bar/member/find', { phone: '13815020020' }), '退1后')
  assert.deepEqual([c1.principalBalance - c0.principalBalance, c1.giftBalance - c0.giftBalance], [3333, 6667], '第1次应等比退 3333本+6667赠')

  // 复核 TYPE_BACK 联动 BarEffectivePerf：初始有效业绩 10000（仅本金计提），退1后剩余本金 6667 -> 剩余有效业绩 6667
  const perfMid = ok(await get(A, '/bar/perf/board', { range: 'today' }), '查业绩看板')
  const adminPerfMid = (perfMid.list || []).find((s) => s.userId === adminStaff.id)
  assert.ok(adminPerfMid, '应查到店长业绩行')
  assert.equal(adminPerfMid.amount, 6667, '退1次等比后剩余有效业绩必须精准等于剩余本金 6667')

  ok(await post(A, '/bar/pay/refund', { paymentId: payId, amount: 10000, reason: '退2', requestId: rid('r2') }), '第2次退100')
  const c2 = ok(await get(A, '/bar/member/find', { phone: '13815020020' }), '退2后')
  assert.deepEqual([c2.principalBalance - c1.principalBalance, c2.giftBalance - c1.giftBalance], [3334, 6666], '第2次累计差分应退 3334本+6666赠')

  ok(await post(A, '/bar/pay/refund', { paymentId: payId, amount: 10000, reason: '退3', requestId: rid('r3') }), '第3次退100')
  const c3 = ok(await get(A, '/bar/member/find', { phone: '13815020020' }), '退3后')
  assert.deepEqual([c3.principalBalance - c2.principalBalance, c3.giftBalance - c2.giftBalance], [3333, 6667], '第3次累计差分应退 3333本+6667赠')
  assert.deepEqual([c3.principalBalance, c3.giftBalance], [20000, 30000], '全退后 0 分尾差完美归位')

  // 校验结清前 principalFirst=true 原语义保留（解 B1 桶约束）
  const ordB1 = await openTable(A, nextTable(), ownerAId)
  await addItem(A, ordB1, pB1, 1); await addItem(A, ordB1, pB2, 1) // B1=100, B2=100
  const payB1 = ok(await post(A, '/bar/member/pay', {
    orderId: ordB1, cardId: card.id, amount: 15000, fromPrincipal: 10000, fromGift: 5000, requestId: rid('pf'),
  }), '结清前部分扣150')
  const cb0 = ok(await get(A, '/bar/member/find', { phone: '13815020020' }), 'B1扣后')
  ok(await post(A, '/bar/pay/refund', {
    paymentId: payB1, amount: 5000, principalFirst: true, reason: '优先退本金解B1', requestId: rid('pfr'),
  }), '显式principalFirst=true退50')
  const cb1 = ok(await get(A, '/bar/member/find', { phone: '13815020020' }), 'principalFirst退后')
  assert.deepEqual([cb1.principalBalance - cb0.principalBalance, cb1.giftBalance - cb0.giftBalance], [5000, 0], 'principalFirst=true 必须优先全退本金')

  // 恢复默认支付方式计提
  ok(await post(A, '/bar/shop/pay-commission', {
    wx: true, ali: true, cash: true, groupon: true, memberPrincipal: false, memberGift: false,
  }), '恢复默认计提')
})

test('4) #6a 桌台撤销充值恢复（双权校验 / 同营业日 / 跨班扣当班现金+审计 / 跨日拦截 / 日结拦截 / 通道19参&undo_status=1跨日续退）', async () => {
  const t1 = nextTable()
  const ord1 = await openTable(A, t1, adminStaff.id)
  const phone = '13815020030'
  const txnId = ok(await post(A, '/bar/member/topup', {
    phone, name: '撤充测试客', principal: 20000, gift: 2000, payMethod: CASH,
    staffId: adminStaff.id, tableNo: t1.no, tableOrderId: ord1, requestId: rid('tu1'),
  }), '现金在桌充200送20')

  // 无退款权收银 / 无现金权退款员 / 普通服务员 均拦截 PERM_DENIED
  fail(await post(cashierOnly, '/bar/member/topup-undo', { txnId, reason: '越权1', requestId: rid('u1') }), '仅canCash禁撤充', PERM_DENIED)
  fail(await post(refundOnly, '/bar/member/topup-undo', { txnId, reason: '越权2', requestId: rid('u2') }), '仅canRefund禁撤充', PERM_DENIED)
  fail(await post(waiterPlain, '/bar/member/topup-undo', { txnId, reason: '越权3', requestId: rid('u3') }), '无双权禁撤充', PERM_DENIED)

  // 交班跨班（同营业日）后再由双权吧台撤销：允许撤销且扣当班现金、写审计日志、TYPE_UNDO 保留 payMethodId/payMethodName/tableOrderId
  const curShift1 = ok(await get(A, '/bar/shift/current'), '查当前班1')
  const shift1Id = curShift1.id
  ok(await post(dualCashier, '/bar/shift/blind-close', {
    shiftId: shift1Id, cashCounted: curShift1.report.cashExpected, requestId: rid('bc1'),
  }), '盲盘交班')
  // 盲盘交班后直接跨班撤充（自动开班2并从当班现金减扣200）
  const undoId = ok(await post(dualCashier, '/bar/member/topup-undo', {
    txnId, reason: '跨班同日充错撤销', requestId: rid('uok'),
  }), '双权吧台跨班同日撤充成功')
  const cAfter = ok(await get(A, '/bar/member/find', { phone }), '撤后查卡')
  assert.deepEqual([cAfter.principalBalance, cAfter.giftBalance], [0, 0])
  const shift2After = ok(await get(A, '/bar/shift/current'), '班2现金应减200')
  assert.notEqual(shift2After.id, shift1Id)
  assert.equal(shift2After.report.cashTopup, -20000, '跨班撤充应从当班现金减扣')
  const undoRow = sql(`SELECT pay_method_id, pay_method_name, table_order_id FROM bar_member_txn WHERE id = ${undoId}`)[0]
  assert.ok(undoRow && !undoRow.startsWith('NULL'), 'TYPE_UNDO 应保留 pay_method_id/name/table_order_id: ' + undoRow)
  assert.ok(undoRow.includes(String(ord1)), 'TYPE_UNDO 必须保留 table_order_id: ' + undoRow)
  const opLogs = sql(`SELECT summary FROM bar_staff_op_log WHERE tenant_id = ${A.tenantId} AND target_id = ${txnId}`)
  assert.ok(opLogs.length > 0 && opLogs.some((s) => s.includes('跨班')), '跨班撤充必须落审计日志')

  // 跨营业日（昨天）新发起撤充被硬拦
  const txnOld = ok(await post(A, '/bar/member/topup', {
    phone, name: '撤充测试客', principal: 10000, gift: 0, payMethod: WX, tableOrderId: ord1, requestId: rid('tuOld'),
  }), '再充100模拟跨日')
  sql(`UPDATE bar_member_txn SET biz_date = DATE_SUB(biz_date, INTERVAL 1 DAY) WHERE id = ${txnOld}`)
  fail(await post(A, '/bar/member/topup-undo', { txnId: txnOld, reason: '跨日撤充', requestId: rid('uOld') }), '跨营业日撤充必拦截')

  // 通道扫码储值（mock channel）写入 table_order_id + 通道撤充 Step 3 20参保留 + undo_status=1 跨日续退放行！
  const chOrder = ok(await post(A, '/bar/member/topup-channel-create', {
    phone: '13815020031', name: '通道充客', principal: 15000, gift: 1500, payMethod: WX,
    staffId: adminStaff.id, tableNo: t1.no, tableOrderId: ord1, requestId: rid('ch1'),
  }), '通道扫码充下单')
  const chCb = await notify(chOrder.channel, {
    payNo: chOrder.payNo, channelTradeNo: 'T_S2_CH1', amount: 15000, status: 'SUCCESS', method: WX,
  }, 'default')
  assert.equal(chCb.status, 200)
  const chCard = ok(await get(A, '/bar/member/find', { phone: '13815020031' }), '查通道充卡')
  const chTxn = ok(await get(A, '/bar/member/txns', { cardId: chCard.id }), '查通道充流水').find((x) => x.type === 1)
  const chDb = sql(`SELECT table_order_id, pay_method_id, pay_method_name FROM bar_member_txn WHERE id = ${chTxn.id}`)[0]
  assert.ok(chDb.includes(String(ord1)), '通道充值必须落 table_order_id: ' + chDb)
  // 正常通道撤充 Step 3 必须保留 pay_method_id / pay_method_name / table_order_id
  const chUndoId = ok(await post(A, '/bar/member/topup-undo', {
    txnId: chTxn.id, reason: '通道正常撤充', requestId: rid('chu1'),
  }), '通道正常撤充')
  const chUndoDb = sql(`SELECT pay_method_id, pay_method_name, table_order_id FROM bar_member_txn WHERE id = ${chUndoId}`)[0]
  assert.ok(!chUndoDb.startsWith('NULL') && chUndoDb.includes(String(ord1)), '通道撤充 Step 3 必须19+参保留 payMethodId/Name/tableOrderId: ' + chUndoDb)

  // 模拟通道 undo_status=1 跨 06:00 续退（biz_date=昨天且已日结）：不得被跨日/日结拦截！
  const chOrder2 = ok(await post(A, '/bar/member/topup-channel-create', {
    phone: '13815020032', name: '跨日续退客', principal: 12000, gift: 0, payMethod: WX,
    tableOrderId: ord1, requestId: rid('ch2'),
  }), '通道扫码充2')
  assert.equal((await notify(chOrder2.channel, {
    payNo: chOrder2.payNo, channelTradeNo: 'T_S2_CH2', amount: 12000, status: 'SUCCESS', method: WX,
  }, 'default')).status, 200)
  const chCard2 = ok(await get(A, '/bar/member/find', { phone: '13815020032' }), '查通道充卡2')
  const chTxn2 = ok(await get(A, '/bar/member/txns', { cardId: chCard2.id }), '查通道充流水2').find((x) => x.type === 1)
  // 模拟 Step 1 已预扣余额并置 undo_status=1 + 跨日 biz_date=昨天
  sql(`UPDATE bar_member_card SET principal_balance = 0, total_topup = 0 WHERE id = ${chCard2.id}`)
  sql(`UPDATE bar_member_txn SET undo_status = 1, undo_rid = 'resume-s2-${chTxn2.id}', biz_date = DATE_SUB(biz_date, INTERVAL 1 DAY) WHERE id = ${chTxn2.id}`)
  const resumedUndoId = ok(await post(A, '/bar/member/topup-undo', {
    txnId: chTxn2.id, reason: '跨日续退', requestId: rid('chu2'),
  }), 'undo_status=1 跨日续退必须放行完成')
  assert.ok(resumedUndoId > 0)

  // 同营业日但已日结（插入 bar_daily_close 记录）新发起撤充被硬拦
  const txnClosedDay = ok(await post(A, '/bar/member/topup', {
    phone, name: '撤充测试客', principal: 10000, gift: 0, payMethod: WX, tableOrderId: ord1, requestId: rid('tuCd'),
  }), '充100测日结锁')
  const bizD = String(sql(`SELECT biz_date FROM bar_member_txn WHERE id = ${txnClosedDay}`)[0]).trim()
  sql(`INSERT INTO bar_daily_close (tenant_id, biz_date, operator_id, turnover_fen, actual_rev_fen, total_received_fen, closed_at, request_id)
       VALUES (${A.tenantId}, '${bizD}', ${ownerAId}, 0, 0, 0, NOW(), '${rid('eod')}')`)
  fail(await post(A, '/bar/member/topup-undo', { txnId: txnClosedDay, reason: '已日结撤充', requestId: rid('uCd') }), '已日结营业日禁撤充')
  // 清理模拟的日结记录，避免影响后续用例
  sql(`DELETE FROM bar_daily_close WHERE tenant_id = ${A.tenantId}`)
})

test('5) #6b 充值关联在桌订单 + 跨开台时间转单 + moveOrder/mergeOrder 迁移 + 防翻台/拼台串单', async () => {
  const t1 = nextTable()
  const t2 = nextTable()
  const t3 = nextTable()
  const t4 = nextTable()

  const ord1 = await openTable(A, t1, adminStaff.id)
  const phone = '13815020040'
  const txnId = ok(await post(A, '/bar/member/topup', {
    phone, name: '转单测试客', principal: 30000, gift: 3000, payMethod: WX,
    staffId: adminStaff.id, tableNo: t1.no, tableOrderId: ord1, requestId: rid('tr1'),
  }), 'A1桌充值300')

  // 校验 today-topups 返回 tableOrderId / operatorId / operatorName / staffId / staffName
  const tt0 = ok(await get(A, '/bar/member/today-topups'), '查当日充值单').find((x) => x.id === txnId)
  assert.ok(tt0)
  assert.equal(tt0.tableOrderId, ord1)
  assert.equal(tt0.tableNo, t1.no)
  assert.equal(tt0.operatorId, ownerAId)
  assert.ok(tt0.operatorName)
  assert.equal(tt0.staffId, adminStaff.id)

  // 把该充值单的 operated_at 往前拨 10 分钟，再新开 t2（模拟“跨开台时间”：充值时间早于目标桌开台时间）
  sql(`UPDATE bar_member_txn SET operated_at = DATE_SUB(NOW(), INTERVAL 10 MINUTE) WHERE id = ${txnId}`)
  const ord2 = await openTable(A, t2, adminStaff.id)

  // 充值转单到 t2（ord2）
  ok(await post(A, '/bar/member/topup/transfer-table', { txnId, targetOrderId: ord2 }), '跨开台时间充值转单至t2')
  const tt1 = ok(await get(A, '/bar/member/today-topups'), '查转单后').find((x) => x.id === txnId)
  assert.equal(tt1.tableOrderId, ord2)
  assert.equal(tt1.tableNo, t2.no)
  // 订单详情 /bar/order/get 在 ord2 下必须包含该跨开台时间转入的充值单，且 ord1 不再包含
  const dOrd1 = ok(await get(A, '/bar/order/get', { id: ord1 }), '查ord1详情')
  const dOrd2 = ok(await get(A, '/bar/order/get', { id: ord2 }), '查ord2详情')
  assert.ok(!(dOrd1.topups || []).some((x) => x.txnId === txnId), 'ord1 不应再显示已转走的充值单')
  assert.ok((dOrd2.topups || []).some((x) => x.txnId === txnId), 'ord2 必须显示跨开台时间转入的充值单')

  // 支持转入 STATUS_PAID && open_key != null（已付未清留桌单）
  const ordPaid = await openTable(A, t3, adminStaff.id)
  await addItem(A, ordPaid, pB0, 1)
  ok(await post(A, '/bar/pay/pay', { orderId: ordPaid, method: CASH, amount: 10000, clearTable: false, requestId: rid('po') }), 't3现金付清留桌')
  ok(await post(A, '/bar/member/topup/transfer-table', { txnId, targetOrderId: ordPaid }), '转单至已付未清留桌单应成功')
  assert.equal(ok(await get(A, '/bar/member/today-topups'), '查t3').find((x) => x.id === txnId).tableOrderId, ordPaid)

  // moveOrder（换桌）与 mergeOrder（并台）自动迁移 table_order_id / table_no
  ok(await post(A, '/bar/member/topup/transfer-table', { txnId, targetOrderId: ord2 }), '转回ord2测换桌')
  ok(await post(A, '/bar/order/move', { orderId: ord2, tableId: t4.id }), 'ord2换桌到t4')
  const ttMoved = ok(await get(A, '/bar/member/today-topups'), '查换桌后').find((x) => x.id === txnId)
  assert.equal(ttMoved.tableOrderId, ord2)
  assert.equal(ttMoved.tableNo, t4.no, 'moveOrder 必须同步更新充值单 tableNo')

  // mergeOrder：把 ord2（在t4）并入 ord1（在t1）
  ok(await post(A, '/bar/order/merge', { fromId: ord2, toId: ord1 }), 'ord2并入ord1')
  const ttMerged = ok(await get(A, '/bar/member/today-topups'), '查并台后').find((x) => x.id === txnId)
  assert.equal(ttMerged.tableOrderId, ord1, 'mergeOrder 必须把 tableOrderId 迁至目标主单')
  assert.equal(ttMerged.tableNo, t1.no, 'mergeOrder 必须同步更新 tableNo')

  // 翻台/拼台隔离：t1 开拼台子单 subOrd，subOrd 的详情绝对不可串显示绑定在主单 ord1 的充值单！
  const subOrd = ok(await post(A, '/bar/order/sub-open', { id: ord1, guests: 2 }), 't1开拼台子单')
  const dSub = ok(await get(A, '/bar/order/get', { id: subOrd }), '查拼台子单详情')
  assert.ok(!(dSub.topups || []).some((x) => x.txnId === txnId), '拼台子单绝不可串显示主单充值记录')

  // 转单拦截：已清台单、已撤销单、无现金权员工均拦截
  ok(await post(A, '/bar/order/clear', { orderId: ordPaid }), '清台t3')
  fail(await post(A, '/bar/member/topup/transfer-table', { txnId, targetOrderId: ordPaid }), '转入已清台单必拦截')
  fail(await post(waiterPlain, '/bar/member/topup/transfer-table', { txnId, targetOrderId: subOrd }), '无canCash禁充值转单', PERM_DENIED)
})

test('6) #6c/#6d 充值改下单人/改业绩归属权限隔离 + 业绩联动 + 双店隔离', async () => {
  const t1 = nextTable()
  const ord1 = await openTable(A, t1, adminStaff.id)
  const txnId = ok(await post(cashierOnly, '/bar/member/topup', {
    phone: '13815020050', name: '改人测试客', principal: 25000, gift: 0, payMethod: WX,
    staffId: adminStaff.id, tableNo: t1.no, tableOrderId: ord1, requestId: rid('us1'),
  }), '收银员充250')

  // 普通收银员（canCash=true, canAdmin=false）可改下单人 operatorId，但禁改业绩归属 staffId 防抢单！
  ok(await post(cashierOnly, '/bar/member/topup/update-staff', {
    txnId, operatorId: dualCashier.id,
  }), 'canCash可改充值下单人')
  const afterOp = ok(await get(A, '/bar/member/today-topups'), '查改下单人后').find((x) => x.id === txnId)
  assert.equal(afterOp.operatorId, dualCashier.id)
  assert.equal(afterOp.staffId, adminStaff.id, '改下单人绝不误改业绩归属')

  fail(await post(cashierOnly, '/bar/member/topup/update-staff', {
    txnId, staffId: cashierOnly.id,
  }), '普通收银员禁改充值业绩归属防抢单', PERM_DENIED)
  fail(await post(waiterPlain, '/bar/member/topup/update-staff', {
    txnId, operatorId: waiterPlain.id,
  }), '无现金无管理权禁改下单人', PERM_DENIED)

  // 店长（canAdmin=true）可改业绩归属 staffId，且同步写审计日志与业绩排行联动
  ok(await post(adminStaff, '/bar/member/topup/update-staff', {
    txnId, staffId: dualCashier.id,
  }), '店长可改充值业绩归属')
  const afterSt = ok(await get(A, '/bar/member/today-topups'), '查改业绩归属后').find((x) => x.id === txnId)
  assert.equal(afterSt.staffId, dualCashier.id)
  const logs = sql(`SELECT summary FROM bar_staff_op_log WHERE tenant_id = ${A.tenantId} AND target_id = ${txnId}`)
  assert.ok(logs.length >= 2, '改下单人与改业绩归属均须落审计日志')

  // 离职员工 & 跨店员工拦截
  fail(await post(A, '/bar/member/topup/update-staff', { txnId, operatorId: disabledStaff.id }), '离职员工不可设为下单人')
  fail(await post(A, '/bar/member/topup/update-staff', { txnId, staffId: bStaff.id }), '他店员工不可设为业绩归属')

  // 双店隔离：B 店尝试撤充/转单/改人 A 店充值单，或 A 店将充值单转给 B 店订单，均须拦截
  const ordB = await openTable(B, tableB1, bStaff.id)
  fail(await post(B, '/bar/member/topup-undo', { txnId, reason: '跨店撤充', requestId: rid('xb1') }), 'B店禁撤A店充值')
  fail(await post(B, '/bar/member/topup/transfer-table', { txnId, targetOrderId: ordB }), 'B店禁转A店充值')
  fail(await post(A, '/bar/member/topup/transfer-table', { txnId, targetOrderId: ordB }), 'A店禁将充值转入B店桌')
  fail(await post(B, '/bar/member/topup/update-staff', { txnId, operatorId: bStaff.id }), 'B店禁改A店充值人')

  // 已撤销充值单禁止改人与转单
  ok(await post(A, '/bar/member/topup-undo', { txnId, reason: '测试终态拦截', requestId: rid('uend') }), '撤销充值单')
  fail(await post(A, '/bar/member/topup/update-staff', { txnId, operatorId: ownerAId }), '已撤销充值单禁改人')
  fail(await post(A, '/bar/member/topup/transfer-table', { txnId, targetOrderId: ord1 }), '已撤销充值单禁转单')
})

test('7) L3 双红队回归：Carbon P0-2 反结账refTxnId绑定 / Helium P1-1 staff_id=NULL防抢单 / Helium P1-2 B2优先退赠破局 / Carbon P1-2 隐私遮罩 / P1-3 跨日undo_status=1与6跳并台 / P1-4&P1-5 拼台重试与防碰撞', async () => {
  // 7a) Carbon P0-2：结清前部分退 R0 + 结清 S1 后再退 R1 & R2，全部 TYPE_BACK 精确绑定 ref_txn_id=bar_refund.id，回放与业绩 0 分漂移
  ok(await post(A, '/bar/shop/pay-commission', {
    wx: true, ali: true, cash: true, groupon: true, memberPrincipal: true, memberGift: false,
  }), '配置会员本金计提/赠金不计提')
  const cardReopen = await createFundedCard('13899502701', '精准绑定卡', 100000, 100000, 'V0')
  const tReopen = nextTable()
  const ordReopen = await openTable(A, tReopen, waiterPlain.id)
  await addItem(A, ordReopen, pB0, 11) // 1100 元（先付 1000 处于未结清态）
  const payReopen = ok(await post(A, '/bar/member/pay', {
    orderId: ordReopen, cardId: cardReopen.id, amount: 100000,
    fromPrincipal: 50000, fromGift: 50000, clearTable: false, requestId: rid('ropay'),
  }), '会员卡 500P+500G 预付1000')
  // 结清前先退 R0 = 200（等比 100P+100G），净收 800（400P+400G）
  const r0Id = ok(await post(A, '/bar/pay/refund', {
    orderId: ordReopen, paymentId: payReopen, amount: 20000, reason: '结清前退200', requestId: rid('ror0'),
  }), '结清前退 200')
  // 退掉 3 杯让应收降到 800 元（净付 800 == 应收 800 自动结清为 S1）
  const detRe = ok(await get(A, '/bar/order/get', { id: ordReopen }), '查单明细')
  const b0ReItem = detRe.batches.flatMap((b) => b.items)[0]
  ok(await post(A, '/bar/order/void-item', { itemId: b0ReItem.id, quantity: 3, reason: '改单降额至800自动结清' }), '退3杯自动结清S1')
  // 结清 S1 后对同一会员卡收款连退 R1 = 400 与 R2 = 400
  const r1Id = ok(await post(A, '/bar/pay/refund', {
    orderId: ordReopen, paymentId: payReopen, amount: 40000, reason: 'S1后首退400', prorate: true, requestId: rid('ror1'),
  }), 'S1 后退 400')
  const r2Id = ok(await post(A, '/bar/pay/refund', {
    orderId: ordReopen, paymentId: payReopen, amount: 40000, reason: 'S1后二退400', prorate: true, requestId: rid('ror2'),
  }), 'S1 后二退 400')
  const backRows = sql(`select ref_txn_id, principal_delta, gift_delta from bar_member_txn where payment_id=${Number(payReopen)} and type=3 order by id asc`)
    .map((l) => String(l).split('\t').map(Number))
  assert.deepEqual(
    backRows,
    [[Number(r0Id), 10000, 10000], [Number(r1Id), 20000, 20000], [Number(r2Id), 20000, 20000]],
    'TYPE_BACK 必须精准绑定 ref_txn_id=bar_refund.id 且按比例退回 0 尾差',
  )
  // 还原默认计提开关
  ok(await post(A, '/bar/shop/pay-commission', {
    wx: true, ali: true, cash: true, groupon: true, memberPrincipal: false, memberGift: false,
  }), '恢复默认计提开关')

  // 7b) Helium P1-2：deductMode=2（V1优先赠金）混单 B0+B1+B2 扣 (100P, 200G) 后退 B2，结清前 principalFirst=null 退 100 自动走 GIFT_FIRST 破局
  const cardB2 = await createFundedCard('13899502702', '优先赠金破局卡', 30000, 30000, 'V1')
  const tB2 = nextTable()
  const ordB2 = await openTable(A, tB2, waiterPlain.id)
  await addItem(A, ordB2, pB0, 1) // 100
  await addItem(A, ordB2, pB1, 1) // 100 仅本金
  await addItem(A, ordB2, pB2, 1) // 100 仅赠金
  const payB2 = ok(await post(A, '/bar/member/pay', {
    orderId: ordB2, cardId: cardB2.id, amount: 30000, clearTable: false, requestId: rid('b2pay'),
  }), 'V2优先赠金付300(实扣100P+200G)')
  const spendB2 = String(sql(`select principal_delta, gift_delta from bar_member_txn where payment_id=${Number(payB2)} and type=2`)[0])
    .split('\t').map(Number)
  assert.deepEqual(spendB2, [-10000, -20000], 'V2 优先赠金实扣应为 (100P, 200G)')
  // 反结账后，模拟已扣 200G 超当前 maxG=100（如 B2 品项转仅本金桶：maxP=300, maxG=100, used=(100P, 200G)）
  ok(await post(A, '/bar/order/reopen', { orderId: ordB2, reason: '测B2超限破局' }), '反结账')
  sql(`update bar_order_item set member_pay_policy = 1 where order_id = ${Number(ordB2)} and product_id = ${Number(pB2)}`)
  // 默认 principalFirst=null 退 100：必须自动选择 GIFT_FIRST (0P, 100G) 解除 B2 超限
  ok(await post(A, '/bar/pay/refund', {
    orderId: ordB2, paymentId: payB2, amount: 10000, reason: '自动破局退100', requestId: rid('b2ref'),
  }), '结清前退100自动走GIFT_FIRST破局')
  const backB2 = String(sql(`select principal_delta, gift_delta from bar_member_txn where payment_id=${Number(payB2)} and type=3`)[0])
    .split('\t').map(Number)
  assert.deepEqual(backB2, [0, 10000], 'Helium P1-2：应自动选择 GIFT_FIRST 退 (0P, 100G) 解除 B2 桶约束')
  // 验证解除约束后不再锁死，可正常继续扣卡结清剩余 100
  ok(await post(A, '/bar/member/pay', {
    orderId: ordB2, cardId: cardB2.id, amount: 10000, clearTable: true, requestId: rid('b2pay2'),
  }), '解约束后继续扣卡结清不锁死')

  // 7c) Helium P1-1 + Carbon P2-1：staff_id IS NULL 历史充值单，仅 canCash 改 operatorId 须锚定原 operatorId 为 staff_id 防抢单
  const tNullSt = nextTable()
  const ordNullSt = await openTable(A, tNullSt, waiterPlain.id)
  const txnNullSt = ok(await post(A, '/bar/member/topup', {
    phone: '13899502703', name: '空归属老单', principal: 25000, gift: 0, payMethod: WX,
    staffId: waiterPlain.id, tableOrderId: ordNullSt, requestId: rid('nst'),
  }), '创建待测充值单')
  sql(`update bar_member_txn set staff_id = NULL, operator_id = ${Number(waiterPlain.id)} where id = ${Number(txnNullSt)}`)
  ok(await post(cashierOnly, '/bar/member/topup/update-staff', {
    txnId: txnNullSt, operatorId: cashierOnly.id,
  }), '仅canCash收银改下单人')
  const [afterOp, afterSt] = String(sql(`select operator_id, staff_id from bar_member_txn where id = ${Number(txnNullSt)}`)[0]).split('\t').map(Number)
  assert.equal(afterOp, Number(cashierOnly.id), 'operator_id 更新为收银员')
  assert.equal(afterSt, Number(waiterPlain.id), '原 staff_id=NULL 必须自动锚定为原 operator_id，绝不被改下单人抢占业绩')

  // 7d) Carbon P1-2：hideTopupAmount=true, hideOrderAmount=false 岗位查 today-topups 与 op-log 均须遮罩充值金额
  const maskStaff = await addStaff(A, '遮罩主管', {
    canCash: true, canAdmin: true, extPerms: { hideTopupAmount: true, hideOrderAmount: false },
  })
  // 先做一次充值转单写 op-log（同时验证 Carbon P2-1 拼台转单日志含 -拼1）
  const subOrdNull = ok(await post(A, '/bar/order/sub-open', { id: ordNullSt, guests: 1 }), '开同桌拼1单')
  ok(await post(A, '/bar/member/topup/transfer-table', { txnId: txnNullSt, targetOrderId: subOrdNull }), '主单转至同桌拼1')
  const rawOpSummary = String(sql(`select summary from bar_staff_op_log where target_id = ${Number(txnNullSt)} order by id desc limit 1`)[0] || '')
  assert.ok(rawOpSummary.includes('-拼1'), `拼台转单日志应区分 -拼1，实得：${rawOpSummary}`)
  const maskedTopups = ok(await get(maskStaff, '/bar/member/today-topups'), '遮罩岗位查 today-topups')
  const hitMasked = maskedTopups.find((x) => x.id === txnNullSt)
  assert.ok(hitMasked, '遮罩岗位应能看到充值单行')
  assert.equal(hitMasked.principalDelta, 0, 'hideTopupAmount 必须将 today-topups principalDelta 置 0')
  assert.equal(hitMasked.giftDelta, 0, 'hideTopupAmount 必须将 today-topups giftDelta 置 0')
  assert.equal(hitMasked.amountMasked, true, 'hideTopupAmount 必须下发 amountMasked=true')
  // 给 maskStaff 自己做一次转单使其操作日志在自己可见范围内，校验 op-log 金额脱敏
  ok(await post(maskStaff, '/bar/member/topup/transfer-table', { txnId: txnNullSt, targetOrderId: ordNullSt }), '遮罩主管本人转单')
  const maskLogs = ok(await get(maskStaff, '/bar/staff/op-log', { operatorId: maskStaff.id, pageNo: 1, pageSize: 20 }), '查本人操作日志')
  const topupLog = (maskLogs.list || []).find((x) => x.targetId === txnNullSt)
  assert.ok(topupLog, '应查到转单操作日志')
  assert.ok(!/¥\s*[0-9]/.test(topupLog.summary) && topupLog.summary.includes('¥--'), `hideTopupAmount 岗位操作日志严禁露出明文金额，实得：${topupLog.summary}`)

  // 7e) Helium P1-3 + Carbon P1-3：昨日 undo_status=1 与跨 06:00 在桌单充值均须出现在 today-topups
  sql(`update bar_member_txn set biz_date = date_sub(biz_date, interval 1 day), undo_status = 1 where id = ${Number(txnNullSt)}`)
  const crossDayList = ok(await get(A, '/bar/member/today-topups'), '跨日查 today-topups')
  assert.ok(crossDayList.some((x) => x.id === txnNullSt && x.undoStatus === 1), '昨日 undo_status=1 必须在 today-topups 中可见以供续退')
  sql(`update bar_member_txn set undo_status = 0 where id = ${Number(txnNullSt)}`)
  const overnightOnTableList = ok(await get(A, '/bar/member/today-topups'), '通宵在桌单查 today-topups')
  assert.ok(overnightOnTableList.some((x) => x.id === txnNullSt), '昨日开台仍在桌的订单关联充值单必须在 today-topups 中可见')
  // 恢复 biz_date 避免污染后续
  sql(`update bar_member_txn set biz_date = curdate() where id = ${Number(txnNullSt)}`)

  // 7f) Helium P1-5 + Carbon P1-4：拼台子单仅传 tableNo="Mx-拼1" 同 rid 重试成功；翻台/换方式复用 rid 拦截；显式 tableOrderId 清台后重试仍幂等
  const tSplit = nextTable()
  const ordSplitMain = await openTable(A, tSplit, waiterPlain.id)
  const ordSplitSub = ok(await post(A, '/bar/order/sub-open', { id: ordSplitMain, guests: 1 }), '开拼1子单')
  const splitRid = rid('spret')
  const spTxn1 = ok(await post(A, '/bar/member/topup', {
    phone: '13899502704', name: '拼台重试客', principal: 10000, gift: 0, payMethod: WX,
    staffId: waiterPlain.id, tableNo: `${tSplit.no}-拼1`, requestId: splitRid,
  }), '拼台子单首充(仅传tableNo)')
  const spTxn2 = ok(await post(A, '/bar/member/topup', {
    phone: '13899502704', name: '拼台重试客', principal: 10000, gift: 0, payMethod: WX,
    staffId: waiterPlain.id, tableNo: `${tSplit.no}-拼1`, requestId: splitRid,
  }), '拼台子单同rid弱网重试必须幂等成功')
  assert.equal(spTxn2, spTxn1, '同 rid 拼台重试应返回原流水 ID')
  // 改支付方式复用 rid 拦截
  fail(await post(A, '/bar/member/topup', {
    phone: '13899502704', name: '拼台重试客', principal: 10000, gift: 0, payMethod: CASH,
    staffId: waiterPlain.id, tableNo: `${tSplit.no}-拼1`, requestId: splitRid,
  }), '改支付方式复用 rid 必拦截', REQUEST_ID_REUSED)
  // 清台翻台后：旧 rid 传 tableOrderId=null, tableNo=Mx 必拦截；而显式传原 tableOrderId=ordSplitSub 重试仍幂等返回
  ok(await post(A, '/bar/order/clear', { orderId: ordSplitSub }), '清拼1子单')
  ok(await post(A, '/bar/order/clear', { orderId: ordSplitMain }), '清主单')
  await openTable(A, tSplit, waiterPlain.id) // 翻台开新单
  fail(await post(A, '/bar/member/topup', {
    phone: '13899502704', name: '拼台重试客', principal: 10000, gift: 0, payMethod: WX,
    staffId: waiterPlain.id, tableNo: tSplit.no, requestId: splitRid,
  }), '翻台后同 tableNo 传 tableOrderId=null 复用旧 rid 必拦截', REQUEST_ID_REUSED)
  const spTxnAfterClear = ok(await post(A, '/bar/member/topup', {
    phone: '13899502704', name: '拼台重试客', principal: 10000, gift: 0, payMethod: WX,
    staffId: waiterPlain.id, tableNo: tSplit.no, tableOrderId: ordSplitSub, requestId: splitRid,
  }), '显式带原 tableOrderId 清台后弱网重试仍应幂等返回')
  assert.equal(spTxnAfterClear, spTxn1, '清台后显式 tableOrderId 重试返回原流水 ID')

  // 7g) Carbon P1-3 + Helium P2-1：6 跳并台链回调精准落最终活单；跨租户脏 tableOrderId 清 null 不脏写
  const hopTables = Array.from({ length: 7 }, () => nextTable())
  const hopOrders = []
  for (const ht of hopTables) hopOrders.push(await openTable(A, ht, waiterPlain.id))
  const ch6 = ok(await post(A, '/bar/member/topup-channel-create', {
    phone: '13899502705', name: '六跳并台客', principal: 20000, gift: 0,
    payMethod: WX, staffId: waiterPlain.id, tableNo: hopTables[0].no, tableOrderId: hopOrders[0], requestId: rid('ch6'),
  }), '发起6跳并台前扫码充值')
  // 连续并台 6 次：0->1->2->3->4->5->6
  for (let i = 0; i < 6; i++) {
    ok(await post(A, '/bar/order/merge', { fromId: hopOrders[i], toId: hopOrders[i + 1] }), `并台跳 ${i + 1}`)
  }
  const n6 = await notify(ch6.channel, {
    payNo: ch6.payNo, channelTradeNo: 'MOCK6-' + Date.now(), amount: 20000, status: 'SUCCESS', method: WX,
  }, 'default')
  assert.equal(n6.status, 200, '6跳并台回调200')
  const [bound6Oid, bound6Tno] = String(sql(`select table_order_id, table_no from bar_member_txn where channel_txn_no='${ch6.payNo}' and type=1`)[0]).split('\t')
  assert.equal(Number(bound6Oid), Number(hopOrders[6]), '6 跳并台链回调必须落到最终活单 hopOrders[6]')
  assert.equal(bound6Tno, hopTables[6].no, '6 跳并台链 table_no 同步落到最终活桌')

  // 7h) Helium P2-3：pay-preview 显式传 amount <= 0 返回明确提示
  const pZero = ok(await get(A, '/bar/member/pay-preview', { orderId: hopOrders[6], cardId: cardB2.id, amount: 0 }), 'preview amount=0')
  assert.equal(pZero.rejectReason, '扣款金额须大于 0', '显式 amount=0 应提示扣款金额须大于 0')
})
