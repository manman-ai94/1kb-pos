// 0.6.9 接真支付前的资金安全与并发拆雷（先校后退、原位全退事务外逐笔退、改收款方式拦通道、取消先关单、单行退/婉拒赠酒空跑后退、通知门卫 413/429）。
//
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/v69-pay-safety.test.mjs
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { createHmac, randomBytes } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { resolve, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'
import { BASE, call, createShops, addStaff, setModules, loadEnv, rid, sql } from './lib.mjs'

const HERE = dirname(fileURLToPath(import.meta.url))
const WX = 1, ALI = 2, CASH = 3, FORBIDDEN = 403
const PAY_HAS_PENDING = 1100005005, PAYMENT_NOT_PENDING = 1100005007
const REFUND_AMOUNT_INVALID = 1100006005, REFUND_ITEMS_TOO_MUCH = 1100006042, REFUND_ITEMS_NOT_SETTLED = 1100006043
const PERM_DENIED = 1100007000
const INPLACE_METHOD_CHANNEL = 1100031005
const SPLIT_ITEM_USE_REFUND = 1100034005
const TXN_NOT_EXISTS = 1100047007, REFUND_OPEN = 1100047011, REFUND_FAILED = 1100047012, REFUND_UNKNOWN = 1100047013
const REFUND_BUSY = 1100047016, REFUND_REASON = 1100047017, REFUND_ALL_PARTIAL = 1100047018
const CANCEL_PAID = 1100047019, CLOSE_UNKNOWN = 1100047020, CANCEL_PAID_STUCK = 1100047021
// 通道流水状态（BarPayChannelTxnDO）
const PAY_PENDING = 0, PAY_PAID = 1, PAY_CLOSED = 2, PAY_ORPHAN = 3
const TXN_REFUND_PENDING = 10, TXN_REFUND_RECORDED = 12, TXN_REFUND_FAILED = 13

const KEY = loadEnv().BARPOS_PAY_MOCK_NOTIFY_KEY || ''

let ctx, A, B, wai, refundOnly, fullStaff
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const info = async (who, orderId) => ok(await get(who, '/bar/pay/info', { orderId }), '取账')
const txns = async (who, paymentId) => ok(await get(who, '/bar/pay/channel-txns', { paymentId }), '取通道流水')
const stats = async (payNo, who = A) => ok(await get(who, '/bar/pay/channel-mock-debug', { payNo }), '读探头计数')
const plan = async (payNo, op, mode, extra = {}, who = A) =>
  ok(await post(who, '/bar/pay/channel-mock-debug', { payNo, op, mode, ...extra }), '安排探头岔路')

const takeTable = () => {
  const t = tables.shift()
  assert.ok(t, '测试桌台不够用了')
  return t
}

const seat = async (n = 1, extraItems = []) => {
  const t = takeTable()
  const id = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  const items = [...(n > 0 ? [{ productId: p.gt, quantity: n }] : []), ...extraItems]
  if (items.length) {
    ok(await post(A, '/bar/order/place', { orderId: id, items, requestId: rid() }), '点单')
  }
  return { t, id }
}

const scan = async (orderId, amount, clearTable = false) => {
  const payId = ok(await post(A, '/bar/pay/pay', { orderId, method: WX, amount, clearTable, requestId: rid() }), '出码')
  const o = ok(await post(A, '/bar/pay/channel-order', { id: payId }), '通道下单')
  return { payId, payNo: o.payNo }
}

const signOf = (ts, body, key = KEY) => createHmac('sha256', key).update(ts + '.' + body).digest('hex')
async function notify(payload, opts = {}) {
  const body = opts.body != null ? opts.body : JSON.stringify(payload)
  const ts = String(opts.ts != null ? opts.ts : Math.floor(Date.now() / 1000))
  const headers = {
    'Content-Type': 'application/json',
    'X-Bar-Mock-Timestamp': ts,
    'X-Bar-Mock-Sign': signOf(ts, body),
    ...(opts.headers || {})
  }
  const res = await fetch(BASE + '/bar/pay/notify/mock', { method: 'POST', headers, body })
  const text = await res.text()
  let json = null
  try { json = JSON.parse(text) } catch { /* 纯文本（413/429）保留 text */ }
  return { status: res.status, headers: res.headers, json, text }
}
const paidBody = (payNo, amount, more = {}) => ({
  payNo,
  channelTradeNo: 'MOCK' + randomBytes(6).toString('hex'),
  amount,
  status: 'SUCCESS',
  method: WX,
  ...more
})

const scanPaid = async (orderId, amount, clearTable = false) => {
  const s = await scan(orderId, amount, clearTable)
  const r = await notify(paidBody(s.payNo, amount))
  assert.equal(r.status, 200, '模拟通道通知入账失败：' + r.text)
  return s
}

before(async () => {
  assert.ok(KEY.length >= 32, '代码/.env.local 里要有 BARPOS_PAY_MOCK_NOTIFY_KEY（至少 32 个字符）')
  ctx = await createShops(['A', 'B'], '069资金安全')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine'], true)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'S', start: 1, count: 30, seats: 4 }), '建桌台')
  const list = ok(await get(A, '/bar/table/list'), '取桌台')
  ids.forEach((id) => tables.push(list.find((x) => x.id === id)))
  const cat = ok(await post(A, '/bar/category/create', { name: '威士忌与特调' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建单杯')
  p.mac = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '麦卡伦12年', price: 128000, storagePolicy: 2 }), '建整瓶')
  p.set = ok(await post(A, '/bar/groupon/create', {
    platform: 1, name: '双人微醺套餐', type: 1, price: 9900,
    contents: [{ qty: 1, productIds: [p.mac] }]
  }), '建团购套餐')
  wai = await addStaff(A, '外场阿杰', {})
  refundOnly = await addStaff(A, '仅退款收银', { canRefund: true, canCash: true })
  fullStaff = await addStaff(A, '全权店长', { canRefund: true, canVoid: true, canCash: true, canAdmin: true })
})
after(async () => { if (ctx) await ctx.cleanup() })

test('探头源码死规矩与租户隔离：只许 local 生效，外场 403，别家店碰不到；channel-info 带出限流与大小上限', async () => {
  const probeSrc = readFileSync(resolve(HERE, '../backend/yudao-module-bar/src/main/java/cn/iocoder/yudao/module/bar/service/paychannel/BarPayChannelMockProbe.java'), 'utf8')
  const ctrlSrc = readFileSync(resolve(HERE, '../backend/yudao-module-bar/src/main/java/cn/iocoder/yudao/module/bar/controller/admin/pay/BarPayChannelMockDebugController.java'), 'utf8')
  assert.match(probeSrc, /static\s+final\s+String\[\]\s+PROBE_PROFILES\s*=\s*\{\s*"local"\s*\}\s*;/, 'PROBE_PROFILES 只许有 local 一个')
  assert.match(ctrlSrc, /@Profile\(\s*"local"\s*\)/, '调试控制器必须带 @Profile("local")')
  assert.equal((ctrlSrc.match(/@PreAuthorize\(\s*BarRoles\.ADMIN\s*\)/g) || []).length, 2, '探头读写接口都要后台管理权限')

  const chInfo = ok(await get(A, '/bar/pay/channel-info'), '看通道配置')
  assert.equal(chInfo.notifyMaxBytes, 65536)
  assert.ok(chInfo.notifyRatePerMin > 0)

  const { id } = await seat(1)
  const { payId, payNo } = await scan(id, 6800)
  assert.equal((await call('GET', '/bar/pay/channel-mock-debug', { tenantId: A.tenantId, query: { payNo } })).code, 401)
  assert.equal((await get(wai, '/bar/pay/channel-mock-debug', { payNo })).code, FORBIDDEN)
  assert.equal((await post(wai, '/bar/pay/channel-mock-debug', { payNo, op: 'close', mode: 'unknown' })).code, FORBIDDEN)
  assert.equal((await get(B, '/bar/pay/channel-mock-debug', { payNo })).code, TXN_NOT_EXISTS, 'B 店看不到 A 店流水探头')
  assert.equal((await post(B, '/bar/pay/channel-mock-debug', { payNo, op: 'close', mode: 'unknown' })).code, TXN_NOT_EXISTS, 'B 店安排不了 A 店流水')
  const st = await stats(payNo, fullStaff)
  assert.deepEqual([st.createCalls, st.refundCalls, st.closeCalls, st.inTxCalls], [1, 0, 0, 0])
  ok(await post(A, '/bar/pay/cancel-pending', { id: payId }), '收尾取消')
})

test('先校后退：本地会拦的退款（待支付未决、未结清勾杯、原因不合规、超额、勾杯超值、存酒未作废）通道一次都不调', async () => {
  // 1) 未结清的单：付了一半（68 元），校验四类本地拦截都不碰通道
  const { id } = await seat(2)
  const paid1 = await scanPaid(id, 6800)
  const items = ok(await get(A, '/bar/order/get', { id }), '取单').batches.flatMap((b) => b.items)

  // a. 原因空、超 50 字（控制器 @Valid 直接拦回 400，通道不调）
  assert.equal((await post(A, '/bar/pay/refund', { paymentId: paid1.payId, amount: 1000, reason: '   ', requestId: rid() })).code, 400)
  assert.equal((await post(A, '/bar/pay/refund', { paymentId: paid1.payId, amount: 1000, reason: '退'.repeat(51), requestId: rid() })).code, 400)
  // b. 未结清按杯退
  assert.equal((await post(A, '/bar/pay/refund', {
    paymentId: paid1.payId, amount: 1000, reason: '未结勾杯', requestId: rid(),
    lines: [{ itemId: items[0].id, quantity: 1 }]
  })).code, REFUND_ITEMS_NOT_SETTLED)
  // c. 超额退
  assert.equal((await post(A, '/bar/pay/refund', { paymentId: paid1.payId, amount: 6801, reason: '超额', requestId: rid() })).code, REFUND_AMOUNT_INVALID)
  // d. 另一笔扫码等待支付时退钱
  const pend = await scan(id, 6800)
  assert.equal((await post(A, '/bar/pay/refund', { paymentId: paid1.payId, amount: 1000, reason: '有待支付', requestId: rid() })).code, PAY_HAS_PENDING)
  assert.deepEqual(await stats(paid1.payNo), { createCalls: 1, refundCalls: 0, closeCalls: 0, queryCalls: 0, inTxCalls: 0 }, '未结清四类拦截：通道 0 次退款调用')

  // 让第二笔到账结清（这里另配一整瓶麦卡伦单独测存酒拦截）
  ok(await post(A, '/bar/pay/cancel-pending', { id: pend.payId }), '取消待支付')
  await scanPaid(id, 6800, true)

  // 2) 已结清的单：从单上存了整瓶麦卡伦未作废 → 按杯退满被拦，通道 0 调用；作废后再退，通道调 1 次且不在事务里
  const s2 = await seat(0, [{ productId: p.mac, quantity: 1 }])
  const macPay = await scanPaid(s2.id, 128000, true)
  const macItem = ok(await get(A, '/bar/order/get', { id: s2.id }), '取麦卡伦单').batches.flatMap((b) => b.items)[0]
  const [wineId] = ok(await post(A, '/bar/wine/store', {
    customerName: '林先生', customerPhone: '13800138069', orderId: s2.id, productId: p.mac, remain: 80, count: 1, days: 30, requestId: rid()
  }), '从单上存酒')

  // a. 按杯退超杯值
  assert.equal((await post(A, '/bar/pay/refund', {
    paymentId: macPay.payId, amount: 128001, reason: '超额', requestId: rid(),
    lines: [{ itemId: macItem.id, quantity: 1 }]
  })).code, REFUND_AMOUNT_INVALID)
  // b. 存酒未作废时按杯退满整瓶
  const blocked = await post(A, '/bar/pay/refund', {
    paymentId: macPay.payId, amount: 128000, reason: '客人退整瓶', requestId: rid(),
    lines: [{ itemId: macItem.id, quantity: 1 }]
  })
  assert.notEqual(blocked.code, 0, '存酒未作废必须拦下')
  assert.equal((await stats(macPay.payNo)).refundCalls, 0, '存酒拦下时通道一次都没被调')

  // 店主作废存酒后再退：一次成，且 inTxCalls === 0
  ok(await post(A, '/bar/wine/void', { id: wineId, reason: '退单作废存酒' }), '店主作废存酒')
  ok(await post(A, '/bar/pay/refund', {
    paymentId: macPay.payId, amount: 128000, reason: '客人退整瓶', requestId: rid(),
    lines: [{ itemId: macItem.id, quantity: 1 }]
  }), '作废存酒后按杯退')
  const st2 = await stats(macPay.payNo)
  assert.deepEqual([st2.refundCalls, st2.inTxCalls], [1, 0], '通道退款 1 次且不在数据库事务里')
})

test('通道退款失败、没回话续退、并发 calling_until 租约防双退', async () => {
  const { id } = await seat(2)
  const { payId, payNo } = await scanPaid(id, 13600, true)

  // 1) 通道明确说没退成：记 REFUND_FAILED，本地已收一分不动
  await plan(payNo, 'refund', 'fail')
  assert.equal((await post(A, '/bar/pay/refund', { paymentId: payId, amount: 3600, reason: '通道失败', requestId: rid(), prorate: true })).code, REFUND_FAILED)
  assert.equal((await info(A, id)).paid, 13600)
  assert.equal((await txns(A, payId)).find((x) => x.kind === 2).status, TXN_REFUND_FAILED)

  // 2) 通道没回话（unknown）：留着 REFUND_PENDING 并放开租约；换金额被拦且不调通道；原金额再点复用同一退款流水号退成
  await plan(payNo, 'refund', 'unknown')
  assert.equal((await post(A, '/bar/pay/refund', { paymentId: payId, amount: 3600, reason: '第一次超时', requestId: rid(), prorate: true })).code, REFUND_UNKNOWN)
  let list = (await txns(A, payId)).filter((x) => x.kind === 2 && x.status !== TXN_REFUND_FAILED)
  assert.equal(list.length, 1)
  assert.equal(list[0].status, TXN_REFUND_PENDING)
  const pendingTxnNo = list[0].txnNo
  const callsAfterUnknown = (await stats(payNo)).refundCalls

  assert.equal((await post(A, '/bar/pay/refund', { paymentId: payId, amount: 2000, reason: '换个金额', requestId: rid(), prorate: true })).code, REFUND_OPEN)
  assert.equal((await stats(payNo)).refundCalls, callsAfterUnknown, '有未决退款时换金额不碰通道')

  ok(await post(A, '/bar/pay/refund', { paymentId: payId, amount: 3600, reason: '原金额续退', requestId: rid(), prorate: true }), '原金额续退')
  list = (await txns(A, payId)).filter((x) => x.kind === 2 && x.status !== TXN_REFUND_FAILED)
  assert.deepEqual(list.map((x) => [x.txnNo, x.status, x.amount]), [[pendingTxnNo, TXN_REFUND_RECORDED, 3600]], '复用同一条退款流水完结')
  assert.equal((await info(A, id)).paid, 10000)

  // 3) 两个人同时点同一笔退款（第一个慢 600ms）：第二个被 calling_until 租约挡回 REFUND_BUSY，通道只调 1 次
  const beforeBusyCalls = (await stats(payNo)).refundCalls
  await plan(payNo, 'refund', 'delay', { delayMs: 600 })
  const [r1, r2] = await Promise.all([
    post(A, '/bar/pay/refund', { paymentId: payId, amount: 5000, reason: '并发退A', requestId: rid(), prorate: true }),
    new Promise((res) => setTimeout(res, 80)).then(() =>
      post(fullStaff, '/bar/pay/refund', { paymentId: payId, amount: 5000, reason: '并发退B', requestId: rid(), prorate: true }))
  ])
  const codes = [r1.code, r2.code].sort((a, b) => a - b)
  assert.deepEqual(codes, [0, REFUND_BUSY], `一个退成、一个被租约拦下：${r1.code}(${r1.msg}) / ${r2.code}(${r2.msg})`)
  const afterSt = await stats(payNo)
  assert.equal(afterSt.refundCalls - beforeBusyCalls, 1, '并发退款通道只被调了 1 次')
  assert.equal(afterSt.inTxCalls, 0, '全程 0 次事务内调通道')
  assert.equal((await info(A, id)).paid, 5000)
})

test('原位全退：整单先校防半截卡死；通道在事务外逐笔退，中途失败报已退明细，再点接着退完并作废未回款签单', async () => {
  // 1) 整单先校（含多张团购套餐券累计扣杯）：通道付了 68 元 + 2 份团购套餐（2 张券、共 2 瓶麦卡伦，存了 1 瓶没作废）
  //    旧逐笔只读校验每张券各算 2-1=1>=1 会漏放，空跑回滚事务能累加前一张券已退瓶数并直接拦下，通道 0 调用！
  const mix = await seat(1)
  const setBatch = ok(await post(A, '/bar/order/place', { orderId: mix.id, items: [{ grouponId: p.set, quantity: 2 }], requestId: rid() }), '点2份团购套餐')
  assert.ok(setBatch)
  const setLine = (await info(A, mix.id)).sets[0]
  ok(await post(A, '/bar/pay/groupon', {
    orderId: mix.id, type: 1, itemId: setLine.itemId, grouponId: p.set, platform: 1, count: 2, codes: ['9988776651', '9988776652'], requestId: rid()
  }), '核销2张套餐券')
  const mixScan = await scanPaid(mix.id, 6800, true)
  const [mixWine] = ok(await post(A, '/bar/wine/store', {
    customerName: '周女士', customerPhone: '13900139069', orderId: mix.id, productId: p.mac, remain: 90, count: 1, days: 30, requestId: rid()
  }), '2份套餐里只存了1瓶酒')
  const blockedAll = await post(A, '/bar/pay/refund-all', { orderId: mix.id, reason: '原位全退冲回', requestId: rid() })
  assert.notEqual(blockedAll.code, 0, '2张套餐券累计退完会碰着存着的那1瓶酒，整单不许退')
  assert.equal((await post(A, '/bar/pay/refund-all', { orderId: mix.id, reason: '超'.repeat(51), requestId: rid() })).code, REFUND_REASON, '原位全退原因超 50 字直接拦下')
  assert.equal((await stats(mixScan.payNo)).refundCalls, 0, '整单空跑先校拦下：前面那笔通道款 0 次调用')
  ok(await post(A, '/bar/wine/void', { id: mixWine, reason: '作废再全退' }), '作废存酒')
  assert.equal(ok(await post(A, '/bar/pay/refund-all', { orderId: mix.id, reason: '原位全退冲回', requestId: rid() }), '作废后整单全退'), 26600)
  assert.deepEqual([(await stats(mixScan.payNo)).refundCalls, (await stats(mixScan.payNo)).inTxCalls], [1, 0])

  // 2) 多笔通道 + 现金 + 签单（合计 3 杯金汤力 = 204 元：通道A 68 + 通道B 68 + 现金 40 + 签单 28）
  const multi = await seat(3)
  const chA = await scanPaid(multi.id, 6800)
  const chB = await scanPaid(multi.id, 6800)
  ok(await post(A, '/bar/pay/pay', { orderId: multi.id, method: CASH, amount: 4000, requestId: rid() }), '收现金 40')
  ok(await post(A, '/bar/pay/credit-sign', { orderId: multi.id, creditStaffUserId: A.userId, note: '挂尾款', clearTable: true, requestId: rid() }), '签单 28 并清台')
  assert.deepEqual([(await info(A, multi.id)).status, (await info(A, multi.id)).paid, (await info(A, multi.id)).credit], [1, 17600, 2800])

  // 安排第 2 笔通道第一次失败
  await plan(chB.payNo, 'refund', 'fail')
  const rAll = rid()
  const partial = await post(A, '/bar/pay/refund-all', { orderId: multi.id, reason: '原位全退冲回', requestId: rAll })
  assert.equal(partial.code, REFUND_ALL_PARTIAL, partial.msg)
  assert.match(partial.msg, /已退 1 笔共 68 元；68 元那一笔没退成/)
  // 此时 chA 已退 6800，chB 和现金未退，签单也还没作废
  let cur = await info(A, multi.id)
  assert.deepEqual([cur.paid, cur.refunded, cur.credit], [10800, 6800, 2800])

  // 用同一个 requestId 再点一次：chA 不再调通道，chB 退成、现金退成、签单作废
  const rest = ok(await post(A, '/bar/pay/refund-all', { orderId: multi.id, reason: '原位全退冲回', requestId: rAll }), '再点一次接着退完')
  assert.equal(rest, 10800, '第二次把剩下的 68 + 40 退完')
  cur = await info(A, multi.id)
  assert.deepEqual([cur.status, cur.paid, cur.refunded, cur.credit], [1, 0, 17600, 0], '全部冲回、未回款签单已作废')
  const [stA, stB] = [await stats(chA.payNo), await stats(chB.payNo)]
  assert.deepEqual([stA.refundCalls, stA.inTxCalls], [1, 0], '第 1 笔通道只调过 1 次且不在事务里')
  assert.deepEqual([stB.refundCalls, stB.inTxCalls], [2, 0], '第 2 笔通道 1 次失败 + 1 次成功，全程不在事务里')
  assert.equal(ok(await post(A, '/bar/pay/refund-all', { orderId: multi.id, reason: '原位全退冲回', requestId: rAll }), '第三次幂等'), 0)

  // 校验今日订单列表：混付签单原位全退后，作废签单绝不能变成已回款或假实收（amount === 0, credit === 0, creditRepaid === false, voidedCredit === 2800）
  const multiRow = ok(await get(A, '/bar/order/closed-list'), '查今日订单').find((r) => r.id === multi.id && r.kind === 'settle')
  assert.deepEqual([multiRow.amount, multiRow.refundAmount, multiRow.voidedCredit, multiRow.credit, multiRow.creditRepaid], [0, 17600, 2800, 0, false])

  // 纯签单原位全退冲回：今日订单同样 amount === 0、creditRepaid === false、voidedCredit === 6800，且禁止反结账（canReopen === false）
  const pureCredit = await seat(1)
  ok(await post(A, '/bar/pay/credit-sign', { orderId: pureCredit.id, creditStaffUserId: A.userId, note: '纯挂账', clearTable: true, requestId: rid() }), '纯签单结清')
  assert.equal(ok(await post(A, '/bar/pay/refund-all', { orderId: pureCredit.id, reason: '纯签单作废', requestId: rid() }), '纯签单原位冲回'), 0)
  const pureRow = ok(await get(A, '/bar/order/closed-list'), '查纯签单行').find((r) => r.id === pureCredit.id && r.kind === 'settle')
  assert.deepEqual([pureRow.amount, pureRow.refundAmount, pureRow.voidedCredit, pureRow.credit, pureRow.creditRepaid], [0, 0, 6800, 0, false])
  assert.equal((await info(A, pureCredit.id)).canReopen, false, '已作废签单的订单不可反结账')
  assert.equal((await post(A, '/bar/order/reopen', { orderId: pureCredit.id })).code, 1100004017, '反结账接口同样拦截已作废纯签单')
})

test('原位改收款方式：走通道入账的扫码款与含扫码的混合单严禁改方式；纯现金单照旧可修正（1.0.4 1B）', async () => {
  const { id } = await seat(2)
  const chPay = await scanPaid(id, 6800)
  const cashId = ok(await post(A, '/bar/pay/pay', { orderId: id, method: CASH, amount: 6800, clearTable: true, requestId: rid() }), '现金收齐清台')

  assert.equal((await post(A, '/bar/pay/change-method', { paymentId: chPay.payId, method: CASH, requestId: rid() })).code, INPLACE_METHOD_CHANNEL)
  assert.equal((await post(A, '/bar/pay/change-method', { paymentId: chPay.payId, method: ALI, requestId: rid() })).code, INPLACE_METHOD_CHANNEL)
  assert.equal((await info(A, id)).payments.find((x) => x.id === chPay.payId).method, WX, '通道入账那笔方式丝毫未变')
  assert.equal((await post(A, '/bar/pay/change-method', { paymentId: cashId, method: ALI, requestId: rid() })).code, 1100031002, '含扫码的混合支付单，其现金分笔亦严禁直接改方式')

  // 纯现金单照旧允许原位修正
  const pure = await seat(1)
  const pureCashId = ok(await post(A, '/bar/pay/pay', { orderId: pure.id, method: CASH, amount: 6800, clearTable: true, requestId: rid() }), '纯现金收齐清台')
  ok(await post(A, '/bar/pay/change-method', { paymentId: pureCashId, method: ALI, requestId: rid() }), '纯现金单照常能改')
  assert.equal((await info(A, pure.id)).payments.find((x) => x.id === pureCashId).method, ALI)
})

test('取消等待支付先联动通道关单：正常关单、客人其实已付自动转入账、通道已付但单子已结转待人工、通道没回话不取消', async () => {
  // 1) 正常关单：不在事务里调 close，流水标 PAY_CLOSED，本地标已取消
  const s1 = await seat(1)
  const c1 = await scan(s1.id, 6800)
  ok(await post(A, '/bar/pay/cancel-pending', { id: c1.payId }), '正常取消')
  assert.deepEqual([(await stats(c1.payNo)).closeCalls, (await stats(c1.payNo)).inTxCalls], [1, 0])
  assert.equal((await txns(A, c1.payId))[0].status, PAY_CLOSED)
  assert.equal((await info(A, s1.id)).payments.find((x) => x.id === c1.payId).status, 2)
  assert.equal((await post(A, '/bar/pay/cancel-pending', { id: c1.payId })).code, PAYMENT_NOT_PENDING)
  assert.equal((await stats(c1.payNo)).closeCalls, 1, '已取消的再点不再碰通道')

  // 2) 通道没回话（unknown）→ 报 CLOSE_UNKNOWN，本地不取消；过会儿再点正常关掉
  const c2 = await scan(s1.id, 6800)
  await plan(c2.payNo, 'close', 'unknown')
  assert.equal((await post(A, '/bar/pay/cancel-pending', { id: c2.payId })).code, CLOSE_UNKNOWN)
  assert.equal((await info(A, s1.id)).payments.find((x) => x.id === c2.payId).status, 0, '通道没回话时本地仍留着等待支付')
  assert.equal((await txns(A, c2.payId))[0].status, PAY_PENDING)
  ok(await post(A, '/bar/pay/cancel-pending', { id: c2.payId }), '通道恢复后再取消')
  assert.deepEqual([(await stats(c2.payNo)).closeCalls, (await stats(c2.payNo)).inTxCalls], [2, 0])

  // 3) 关单时通道说客人已经付了（paid）→ 自动转入账并收齐结清，报 PAY_CHANNEL_CANCEL_PAID
  const c3 = await scan(s1.id, 6800, true)
  await plan(c3.payNo, 'close', 'paid')
  assert.equal((await post(A, '/bar/pay/cancel-pending', { id: c3.payId })).code, CANCEL_PAID)
  const i1 = await info(A, s1.id)
  assert.deepEqual([i1.status, i1.paid, i1.payments.find((x) => x.id === c3.payId).status], [1, 6800, 1], '没有误取消，自动入账结清了')
  assert.equal((await txns(A, c3.payId))[0].status, PAY_PAID)
  assert.equal((await stats(c3.payNo)).inTxCalls, 0)

  // 4) 关单时通道说已付，但这张单已经结束入不了账 → 记成 PAY_ORPHAN 待人工，报 CANCEL_PAID_STUCK
  const s2 = await seat(2)
  const c5 = await scan(s2.id, 10000)
  sql(`update bar_order set status = 1, open_key = NULL where tenant_id = ${Number(A.tenantId)} and id = ${Number(s2.id)}`)
  await plan(c5.payNo, 'close', 'paid')
  assert.equal((await post(A, '/bar/pay/cancel-pending', { id: c5.payId })).code, CANCEL_PAID_STUCK)
  assert.equal((await txns(A, c5.payId))[0].status, PAY_ORPHAN, '入不了账时落 PAY_ORPHAN 等人工原路退')
})

test('按品分账已付单行原路退（refundPaidItem）与邻桌婉拒赠酒（declineGift）：先空跑本地再调通道，0 事务内调用', async () => {
  const { t: t1, id } = await seat(2)
  const items = ok(await get(A, '/bar/order/get', { id }), '取单').batches.flatMap((b) => b.items)
  // 先拆成两行各 1 杯：再加 1 杯方便单退一行
  ok(await post(A, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '再加 1 杯')
  const allItems = ok(await get(A, '/bar/order/get', { id }), '重取单').batches.flatMap((b) => b.items)
  const targetItem = allItems[allItems.length - 1]

  // 1) 按品分账出扫码单 → 通道下单 → 到账通知入账（标 paidMark = true 且有通道流水）
  const splitPayId = ok(await post(A, '/bar/pay/pay-items', {
    orderId: id, method: WX, itemIds: [targetItem.id], requestId: rid()
  }), '按品分账出码')
  const splitOrder = ok(await post(A, '/bar/pay/channel-order', { id: splitPayId }), '分账通道下单')
  assert.equal((await notify(paidBody(splitOrder.payNo, 6800))).status, 200)

  // a. 只有退款权限、没有退单权限的人调 /bar/pay/refund-item → 拦在最前面，通道 0 调用
  assert.equal((await post(refundOnly, '/bar/pay/refund-item', { itemId: targetItem.id, reason: '想退品' })).code, PERM_DENIED)
  // b. 单上挂一笔未决待支付扫码 → 空跑本地 voidItem / refund 拦下，通道 0 调用！
  const blocker = await scan(id, 6800)
  assert.equal((await post(fullStaff, '/bar/pay/refund-item', { itemId: targetItem.id, reason: '有待支付时退单行' })).code, PAY_HAS_PENDING)
  // c. 退款原因超 50 字 → 控制器拦回 400，通道 0 调用！已付行走普通不退钱退单也被拦下
  ok(await post(A, '/bar/pay/cancel-pending', { id: blocker.payId }), '取消挡路的待支付')
  assert.equal((await post(fullStaff, '/bar/order/void-item', { itemId: targetItem.id, quantity: 1, reason: '误走普通退品', requestId: rid() })).code, SPLIT_ITEM_USE_REFUND)
  assert.equal((await post(fullStaff, '/bar/pay/refund-item', { itemId: targetItem.id, reason: '超'.repeat(51) })).code, 400)
  assert.equal((await stats(splitOrder.payNo)).refundCalls, 0, '三次本地拦截，通道一次都没被调')

  // d. 双权限店长正常原路退：钱退回、行作废、0 次事务内调通道
  assert.equal(ok(await post(fullStaff, '/bar/pay/refund-item', { itemId: targetItem.id, reason: '客人改主意' }), '单行原路退'), 6800)
  assert.deepEqual([(await stats(splitOrder.payNo)).refundCalls, (await stats(splitOrder.payNo)).inTxCalls], [1, 0])

  // e. 两行酒合付一笔通道款（136 元）时，并发两次退同一行：严格只退 1 次（68 元），绝不误退第二行酒的那 68 元
  ok(await post(A, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '补第1行单杯')
  ok(await post(A, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '补第2行单杯')
  const tailTwo = ok(await get(A, '/bar/order/get', { id }), '取两行单杯').batches.flatMap((b) => b.items).slice(-2)
  const pairPayId = ok(await post(A, '/bar/pay/pay-items', {
    orderId: id, method: WX, itemIds: [tailTwo[0].id, tailTwo[1].id], requestId: rid()
  }), '两行合付一笔出码')
  const pairOrder = ok(await post(A, '/bar/pay/channel-order', { id: pairPayId }), '两行合付通道下单')
  assert.equal((await notify(paidBody(pairOrder.payNo, 13600))).status, 200)
  await plan(pairOrder.payNo, 'refund', 'delay', { delayMs: 250 })
  const [cr1, cr2] = await Promise.all([
    post(A, '/bar/pay/refund-item', { itemId: tailTwo[0].id, reason: '并发退同一行A' }),
    post(fullStaff, '/bar/pay/refund-item', { itemId: tailTwo[0].id, reason: '并发退同一行B' })
  ])
  assert.ok(cr1.code === 0 || cr2.code === 0, '至少一次退成')
  assert.deepEqual([(await stats(pairOrder.payNo)).refundCalls, (await stats(pairOrder.payNo)).inTxCalls], [1, 0], '两行合付并发退同一行：通道只退 1 次')
  assert.equal((await info(A, id)).payments.find((x) => x.id === pairPayId).refundedAmount, 6800, '只退了第 1 行的 68 元，第 2 行的 68 元完好')

  // 2) 跨桌赠酒走通道收款后邻桌婉拒：普通外场无权限可点，空跑拦截时不调通道，正常婉拒时 0 事务内调用
  const { t: fromTable } = await seat(1)
  ok(await call('POST', '/bar/guest/gift', {
    body: { t: fromTable.qrToken, toTableNo: t1.no, productId: p.gt, message: '请喝一杯', requestId: rid() }
  }), '邻桌送一杯')
  const giftItem = ok(await get(A, '/bar/order/get', { id }), '取受赠单').batches.flatMap((b) => b.items).find((x) => x.crossFrom)
  const giftPay = (await info(A, id)).payments.find((x) => x.status === 1 && x.id !== splitPayId && x.id !== pairPayId)
  // 给这笔赠酒收款挂上一条已入账的模拟通道流水，真实验证 declineGift 走通道退款时的空跑与事务外调用
  const giftPayNo = 'P' + randomBytes(13).toString('hex').toUpperCase()
  sql(`insert into bar_pay_channel_txn (kind, txn_no, channel, order_id, payment_id, pay_once, amount, status, channel_trade_no, tenant_id)
       values (1, '${giftPayNo}', 'mock', ${Number(id)}, ${Number(giftPay.id)}, ${Number(giftPay.id)}, 6800, ${PAY_PAID}, 'MOCKGIFT1', ${Number(A.tenantId)})`)

  // 受赠桌挂着待支付扫码时点婉拒 → 空跑阶段拦下，通道 0 调用
  const blockGift = await scan(id, 6800)
  assert.equal((await post(wai, '/bar/live/gift-decline', { id: giftItem.id })).code, PAY_HAS_PENDING)
  assert.equal((await stats(giftPayNo)).refundCalls, 0, '婉拒被本地拦下时通道 0 次调用')
  ok(await post(A, '/bar/pay/cancel-pending', { id: blockGift.payId }), '取消挡路待支付')

  // 正常婉拒：外场阿杰（0 权限）一键退回，refundCalls === 1 且 inTxCalls === 0
  assert.equal(ok(await post(wai, '/bar/live/gift-decline', { id: giftItem.id }), '外场婉拒赠酒'), 6800)
  assert.deepEqual([(await stats(giftPayNo)).refundCalls, (await stats(giftPayNo)).inTxCalls], [1, 0])

  // 3) 整单 85 折下两行 ¥68 单点酒水（另挂 1 份未核销团购套餐使单子保持未结清），按品分账合付两杯单点走通道（实收 11560 分 = ¥115.60）：
  //    单退第 1 杯精确退 5780 分（不多退原价 ¥68、单点 normalDue 保持 0 死账），再单退第 2 杯精确退剩余 5780 分
  const discSeat = await seat(0, [{ grouponId: p.set, quantity: 1 }])
  ok(await post(A, '/bar/order/place', { orderId: discSeat.id, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '折扣单第1杯')
  ok(await post(A, '/bar/order/place', { orderId: discSeat.id, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '折扣单第2杯')
  ok(await post(A, '/bar/pay/discount', { orderId: discSeat.id, discountRate: 85, reduceAmount: 0 }), '单点部分打85折')
  const discItems = ok(await get(A, '/bar/order/get', { id: discSeat.id }), '取折扣单').batches.flatMap((b) => b.items).filter((x) => !x.kind)
  const discPayId = ok(await post(A, '/bar/pay/pay-items', {
    orderId: discSeat.id, method: WX, itemIds: [discItems[0].id, discItems[1].id], requestId: rid()
  }), '85折两杯单点合付出码')
  const discOrder = ok(await post(A, '/bar/pay/channel-order', { id: discPayId }), '85折通道下单')
  assert.equal(discOrder.amount, 11560, '85 折两杯实收 115.60 元')
  assert.equal((await notify(paidBody(discOrder.payNo, 11560))).status, 200)
  assert.equal(ok(await post(fullStaff, '/bar/pay/refund-item', { itemId: discItems[0].id, reason: '退第1杯' }), '85折单退首杯'), 5780)
  const afterFirst = await info(A, discSeat.id)
  assert.deepEqual([afterFirst.normalDue, afterFirst.paid, afterFirst.setDue], [0, 5780, 9900], '剩第2杯已付清，单点 0 死账差额')
  assert.equal(ok(await post(fullStaff, '/bar/pay/refund-item', { itemId: discItems[1].id, reason: '退第2杯' }), '85折单退次杯'), 5780)
  const afterSecond = await info(A, discSeat.id)
  assert.deepEqual([afterSecond.normalDue, afterSecond.paid, afterSecond.refunded, afterSecond.setDue], [0, 0, 11560, 9900])
  assert.deepEqual([(await stats(discOrder.payNo)).refundCalls, (await stats(discOrder.payNo)).inTxCalls], [2, 0])

  // 4) 受赠桌带低消（200 元，自己点 1 杯 68 元 = 补差 132 元）且收到 2 杯邻桌赠酒时，两人并发对第 1 杯点婉拒：
  //    cross_amount 精确保持剩下一杯的 6800 分（不会多扣成 0），受赠桌低消补差仍是 132 元
  const minTb = takeTable()
  const minOid = ok(await post(A, '/bar/order/open', { tableId: minTb.id, guests: 2, minSpend: 20000 }), '带低消开台')
  ok(await post(A, '/bar/order/place', { orderId: minOid, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '受赠桌自点1杯')
  ok(await call('POST', '/bar/guest/gift', { body: { t: fromTable.qrToken, toTableNo: minTb.no, productId: p.gt, message: '赠1', requestId: rid() } }), '送第1杯')
  ok(await call('POST', '/bar/guest/gift', { body: { t: fromTable.qrToken, toTableNo: minTb.no, productId: p.gt, message: '赠2', requestId: rid() } }), '送第2杯')
  const twoGifts = ok(await get(A, '/bar/order/get', { id: minOid }), '取两杯赠酒').batches.flatMap((b) => b.items).filter((x) => x.crossFrom)
  const [gd1, gd2] = await Promise.all([
    post(wai, '/bar/live/gift-decline', { id: twoGifts[0].id }),
    post(fullStaff, '/bar/live/gift-decline', { id: twoGifts[0].id })
  ])
  assert.ok((gd1.code === 0) !== (gd2.code === 0), '并发婉拒同一杯严格一成一拒')
  assert.equal((await info(A, minOid)).minDiff, 13200, '剩下的第2杯赠酒仍不计入受赠桌低消，补差严守 132 元')
})

test('到账通知入口门卫（BarPayNotifyGuard）：超 64KB 直接 413；单 IP 超频回 429 带 Retry-After 且不误伤别的 IP', async () => {
  // 1) 超过 64 KB（65537 字节）直接回 413 PAYLOAD_TOO_LARGE
  const huge = '{"pad":"' + 'x'.repeat(65600) + '"}'
  const r413 = await notify(null, { body: huge, headers: { 'X-Forwarded-For': '198.51.100.13' } })
  assert.equal(r413.status, 413)
  assert.equal(r413.text, 'PAYLOAD_TOO_LARGE')

  // 2) 用独立测试 IP（203.0.113.<随机>）打满限流阈值，验证 429 + Retry-After，且不影响正常 IP 入账
  const chInfo = ok(await get(A, '/bar/pay/channel-info'), '读限流阈值')
  const limit = chInfo.notifyRatePerMin
  if (limit > 0 && limit <= 300) {
    const floodIp = `203.0.113.${10 + Math.floor(Math.random() * 200)}`
    // 分批并发打满 limit + 2 次（跨分钟边界时自动重来一轮，避免整分切换偶发抖动）
    let hit429 = null
    for (let attempt = 0; attempt < 2 && !hit429; attempt++) {
      const ip = attempt === 0 ? floodIp : `203.0.113.${211 + attempt}`
      const total = limit + 3
      const batch = []
      for (let i = 0; i < total; i++) {
        batch.push(fetch(BASE + '/bar/pay/notify/mock', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', 'X-Forwarded-For': ip },
          body: '{}'
        }))
      }
      const resps = await Promise.all(batch)
      hit429 = resps.find((r) => r.status === 429) || null
    }
    assert.ok(hit429, `单 IP 连打 ${limit + 3} 次应该触发 429`)
    assert.equal(await hit429.text(), 'TOO_MANY_REQUESTS')
    const retryAfter = Number(hit429.headers.get('retry-after'))
    assert.ok(retryAfter >= 1 && retryAfter <= 60, '429 带合法的 Retry-After 秒数：' + retryAfter)

    // 换正常 IP 发真实到账通知：丝毫不受影响，照常 200 入账
    const { id } = await seat(1)
    const s = await scan(id, 6800)
    const okNotify = await notify(paidBody(s.payNo, 6800), { headers: { 'X-Forwarded-For': '198.51.100.88' } })
    assert.equal(okNotify.status, 200)
    assert.equal((await info(A, id)).paid, 6800)
  }
})
