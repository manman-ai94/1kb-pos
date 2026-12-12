// 0.6.8 支付通道的适配层（BarPayChannelService）和微信小程序码（BarWxCodeService）。
//
// 支付通道（默认是模拟通道 mock，真通道 real 只有骨架）：
// - 一笔扫码收款：出码（/bar/pay/pay）→ 通道下单（/bar/pay/channel-order）→ 通道打到账通知（POST /bar/pay/notify/mock，不用登录）→ 入账。
// - 到账通知：验签不过被拒、不入账；同一笔同时来 5 次只入一次账；金额不符被拒并记在流水上；不认识的流水号被拒；
//   不带登录打得进来，但不验签什么都做不了；通知里写别家店没用（店只从本地流水上取）。
// - 店员已经取消了、通道却说到账了：流水记成"待人工"，不入账。
// - 原路退款：通道收的钱退款时多一条退款流水（带退款流水号），同一个操作编号重试不会多出一条；
//   "通道已退、本地没记上"的那一条，同样金额再点一次接着记，换个金额被拦。点"模拟客人已扫码"到账的钱照原来的退，不走通道。
// - 两家店互相看不到、动不了对方的通道流水。
// 微信小程序码：没配置时回 mode none 带原因；外场 403；别家店的桌台被拒；桌码是 32 位十六进制（放得进 scene）。
//
// 模拟通道的到账通知入口要本机 代码/.env.local 里有 BARPOS_PAY_MOCK_NOTIFY_KEY（随机生成的测试密钥，后端和这里读同一个）才开。
//
// 另有几条要"第二个后端"才测得到（配成真通道 real、不配测试密钥、小程序码指到这里起的假微信）：平常跳过。
// 起法写在 代码/说明.md"支付通道和微信小程序码"那一节；起好以后带上 BARPOS_ALT_API=http://127.0.0.1:48081/admin-api 再跑这个文件。
//
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { createHmac, randomBytes } from 'node:crypto'
import { createServer } from 'node:http'
import { BASE, call, createShops, addStaff, loadEnv, rid, sql } from './lib.mjs'

const WX = 1, CASH = 3, FORBIDDEN = 403
const PAYMENT_NOT_EXISTS = 1100005006, PAYMENT_NOT_PENDING = 1100005007, REFUND_AMOUNT_INVALID = 1100006005
const TABLE_NOT_EXISTS = 1100003000
const NOT_CONFIGURED = 1100047001, TXN_NOT_EXISTS = 1100047007, NOT_SCAN = 1100047010, REFUND_OPEN = 1100047011
// 通道流水的状态（BarPayChannelTxnDO）
const PAY_PENDING = 0, PAY_PAID = 1, PAY_CLOSED = 2, PAY_ORPHAN = 3, REFUND_CHANNEL_DONE = 11, REFUND_RECORDED = 12

const KEY = loadEnv().BARPOS_PAY_MOCK_NOTIFY_KEY || ''
const ALT = process.env.BARPOS_ALT_API || ''
const ALT_WX_PORT = Number(process.env.BARPOS_ALT_WX_PORT || 48999)

let ctx, A, B, wai, admin
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const info = async (who, orderId) => ok(await get(who, '/bar/pay/info', { orderId }), '取账')
const txns = async (who, paymentId) => ok(await get(who, '/bar/pay/channel-txns', { paymentId }), '取通道流水')

// 开一张台、点 n 杯金汤力（一杯 68 元）
const seat = async (n = 1) => {
  const t = tables.shift()
  const id = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: n }], requestId: rid() }), '点单')
  return { t, id }
}
// 出码（记一笔等待支付的扫码收款），再在通道下单。回 { payId, payNo }
const scan = async (orderId, amount) => {
  const payId = ok(await post(A, '/bar/pay/pay', { orderId, method: WX, amount, requestId: rid() }), '出码')
  const o = ok(await post(A, '/bar/pay/channel-order', { id: payId }), '通道下单')
  return { payId, payNo: o.payNo, order: o }
}

// 照模拟通道的规矩签名：HMAC-SHA256(测试密钥, 时间戳 + "." + 原文)，十六进制小写
const signOf = (ts, body, key = KEY) => createHmac('sha256', key).update(ts + '.' + body).digest('hex')
// 打一条到账通知：不带登录、不带店铺编号。opts 可以换掉时间戳、签名、原文、多带的头。回 { status, json, text }
async function notifyAt(base, channel, payload, opts = {}) {
  const body = opts.body != null ? opts.body : JSON.stringify(payload)
  const ts = String(opts.ts != null ? opts.ts : Math.floor(Date.now() / 1000))
  const headers = { 'Content-Type': 'application/json', ...(opts.headers || {}) }
  if (!opts.noSign) {
    headers['X-Bar-Mock-Timestamp'] = ts
    headers['X-Bar-Mock-Sign'] = opts.sign != null ? opts.sign : signOf(opts.signTs != null ? String(opts.signTs) : ts, opts.signBody != null ? opts.signBody : body)
  }
  const res = await fetch(base + '/bar/pay/notify/' + channel, { method: 'POST', headers, body })
  const text = await res.text()
  let json = null
  try { json = JSON.parse(text) } catch { /* 不是 JSON 就留着原文 */ }
  return { status: res.status, json, text }
}
const notify = (payload, opts) => notifyAt(BASE, 'mock', payload, opts)
const paidBody = (payNo, amount, more = {}) => ({ payNo, channelTradeNo: 'MOCK' + randomBytes(6).toString('hex'), amount, status: 'SUCCESS', method: WX, ...more })

before(async () => {
  ctx = await createShops(['A', 'B'], '通道测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'C', start: 1, count: 20, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'C' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  wai = await addStaff(A, '外场小陈', {})
  admin = await addStaff(A, '店长老王', { canAdmin: true })
})
after(async () => { await ctx.cleanup() })

test('本机的准备：模拟通道的测试密钥配了（没配的话下面打通知的几条都测不了）', () => {
  assert.ok(KEY.length >= 32, '代码/.env.local 里要有 BARPOS_PAY_MOCK_NOTIFY_KEY（至少 32 个字符的随机串），加了以后重启后端')
})

test('默认是模拟通道；真通道没配置时说得出缺哪几个变量（只有变量名）；看通道状态要后台管理', async () => {
  const i = ok(await get(A, '/bar/pay/channel-info'), '看通道')
  assert.deepEqual([i.channel, i.ready, i.reason, i.notifyOpen], ['mock', true, null, true])
  const real = i.channels.find((c) => c.code === 'real')
  assert.deepEqual([real.active, real.ready, real.notifyOpen, real.notifyPath], [false, false, false, '/admin-api/bar/pay/notify/real'])
  for (const name of ['BARPOS_PAY_MCH_ID', 'BARPOS_PAY_KEY', 'BARPOS_PAY_GATEWAY', 'BARPOS_PAY_NOTIFY_URL']) {
    assert.ok(real.reason.includes(name), `真通道没配置的原因里应该点出 ${name}：${real.reason}`)
  }
  assert.ok(!JSON.stringify(i).includes(KEY), '通道状态里不能带出测试密钥')
  assert.equal(ok(await get(admin, '/bar/pay/channel-info'), '店长看通道').channel, 'mock')
  assert.equal((await get(wai, '/bar/pay/channel-info')).code, FORBIDDEN)
  assert.equal((await get(wai, '/bar/pay/channel-txns', { paymentId: 1 })).code, FORBIDDEN)
})

test('整条路：出码 → 通道下单 → 到账通知 → 入账、收齐结清；下单再调一次还是同一个流水号', async () => {
  const { id } = await seat(1)
  const { payId, payNo, order } = await scan(id, 6800)
  assert.match(payNo, /^P[0-9A-F]{26}$/, '支付流水号是 P 加 26 位随机十六进制')
  assert.deepEqual([order.channel, order.amount, order.kind, order.codeContent], ['mock', 6800, 'mock', 'mock://pay/' + payNo])
  const again = ok(await post(wai, '/bar/pay/channel-order', { id: payId }), '再下一次单')
  assert.deepEqual([again.payNo, again.codeContent], [payNo, order.codeContent], '同一笔收款只有一条通道流水')
  // 同一笔收款五个人同时下单（另开一桌，这一笔之前没下过单）：拿到的是同一个流水号，库里只有一条
  const other = await seat(1)
  const fresh = ok(await post(A, '/bar/pay/pay', { orderId: other.id, method: WX, amount: 6800, requestId: rid() }), '出码')
  const five = await Promise.all([1, 2, 3, 4, 5].map(() => post(A, '/bar/pay/channel-order', { id: fresh })))
  assert.deepEqual(five.map((r) => r.code), [0, 0, 0, 0, 0], five.map((r) => r.msg).join(' | '))
  assert.equal(new Set(five.map((r) => r.data.payNo)).size, 1, '五次拿到同一个支付流水号')
  assert.equal((await txns(A, fresh)).length, 1)
  ok(await post(A, '/bar/pay/cancel-pending', { id: fresh }), '取消')
  assert.equal((await info(A, id)).paid, 0, '通知没来之前没入账')
  const body = paidBody(payNo, 6800)
  const r = await notify(body)
  assert.deepEqual([r.status, r.json], [200, { code: 'SUCCESS' }])
  const i = await info(A, id)
  assert.deepEqual([i.status, i.paid, i.payments.map((x) => [x.id, x.method, x.amount, x.status])], [1, 6800, [[payId, WX, 6800, 1]]], '入账、收齐自动结清')
  const [t] = await txns(A, payId)
  assert.deepEqual([t.kind, t.txnNo, t.channel, t.amount, t.status, t.channelTradeNo, t.notifyCount, t.note],
    [1, payNo, 'mock', 6800, PAY_PAID, body.channelTradeNo, 1, null])
  // 到账以后再下单：这笔已经不是等待支付了
  assert.equal((await post(A, '/bar/pay/channel-order', { id: payId })).code, PAYMENT_NOT_PENDING)
})

test('验签不过：被拒、不入账、流水上一次都不记（错签名、不带签名、过期的时间戳、改过的原文、别的密钥）', async () => {
  const { id } = await seat(1)
  const { payId, payNo } = await scan(id, 6800)
  const body = paidBody(payNo, 6800)
  const raw = JSON.stringify(body)
  const old = Math.floor(Date.now() / 1000) - 3600
  const tries = [
    ['错签名', await notify(body, { sign: 'a'.repeat(64) })],
    ['不带签名', await notify(body, { noSign: true })],
    ['一小时前的时间戳（签名本身是对的）', await notify(body, { ts: old })],
    ['时间戳写的是现在、签的是一小时前', await notify(body, { signTs: old })],
    ['签完以后把金额改小了', await notify(null, { body: raw.replace('6800', '1'), signBody: raw })],
    ['拿别的密钥签的', await notify(body, { sign: signOf(String(Math.floor(Date.now() / 1000)), raw, 'x'.repeat(64)) })],
    ['空的原文', await notify(null, { body: '' })]
  ]
  for (const [what, r] of tries) {
    assert.equal(r.status, 400, what + '：应该被拒，回的是 ' + r.status + ' ' + r.text)
    assert.equal(r.json && r.json.code, 'FAIL', what)
  }
  assert.deepEqual(tries.slice(0, 6).map(([, r]) => r.json.message), Array(6).fill('SIGN_INVALID'))
  const i = await info(A, id)
  assert.deepEqual([i.status, i.paid, i.payments.find((x) => x.id === payId).status], [0, 0, 0], '一分没入账，这笔还在等待支付')
  const [t] = await txns(A, payId)
  assert.deepEqual([t.status, t.notifyCount, t.channelTradeNo, t.note], [PAY_PENDING, 0, null, null], '验签没过的不碰流水')
  // 签名对了、内容不像样（没有流水号）：也拒
  const bad = await notify({ amount: 6800, status: 'SUCCESS', channelTradeNo: 'x' })
  assert.deepEqual([bad.status, bad.json.message], [400, 'NOTIFY_INVALID'])
})

test('同一笔到账通知同时来 5 次：只入一次账；之后再来也一样', async () => {
  const { id } = await seat(2)
  const { payId, payNo } = await scan(id, 6800)
  const body = paidBody(payNo, 6800)
  const rs = await Promise.all([1, 2, 3, 4, 5].map(() => notify(body)))
  assert.deepEqual(rs.map((r) => r.status), [200, 200, 200, 200, 200], '5 次都回"收到了"：' + rs.map((r) => r.text).join(' | '))
  let i = await info(A, id)
  assert.deepEqual([i.status, i.paid, i.payments.length, i.payments[0].amount], [0, 6800, 1, 6800], '只入了一次：已收 68，不是 340；单子还差 68 没结清')
  let [t] = await txns(A, payId)
  assert.deepEqual([t.status, t.notifyCount], [PAY_PAID, 5], '5 次通知都记了数')
  assert.equal((await notify(body)).status, 200, '过一会儿通道又发一次')
  i = await info(A, id)
  ;[t] = await txns(A, payId)
  assert.deepEqual([i.paid, t.status, t.notifyCount], [6800, PAY_PAID, 6])
  assert.equal(Number(sql(`select count(*) from bar_payment where tenant_id = ${A.tenantId} and order_id = ${id} and status = 1 and deleted = 0`)[0]), 1, '库里也只有一笔已收')
})

test('金额不符：被拒、不入账、原因记在流水上；之后金额对的那一条照常入账', async () => {
  const { id } = await seat(1)
  const { payId, payNo } = await scan(id, 6800)
  for (const amount of [6801, 1, 68]) {
    const r = await notify(paidBody(payNo, amount))
    assert.deepEqual([r.status, r.json.message], [400, 'AMOUNT_MISMATCH'], `通道说 ${amount} 分`)
  }
  let [t] = await txns(A, payId)
  assert.deepEqual([t.status, t.notifyCount], [PAY_PENDING, 3])
  assert.match(t.note, /金额不符/)
  assert.equal((await info(A, id)).paid, 0)
  assert.equal((await notify(paidBody(payNo, 6800))).status, 200)
  ;[t] = await txns(A, payId)
  assert.deepEqual([t.status, t.note, (await info(A, id)).paid], [PAY_PAID, null, 6800])
})

test('不认识的流水号被拒', async () => {
  const r = await notify(paidBody('P' + randomBytes(13).toString('hex').toUpperCase(), 6800))
  assert.deepEqual([r.status, r.json.message], [400, 'TXN_NOT_FOUND'])
})

test('到账通知入口：不带登录打得进来，但不验签什么都做不了；不认识的通道、没配置的真通道一律 404', async () => {
  // 不带登录凭证、不带店铺编号：没有被登录那道门拦（不是 401、不是"没传店铺编号"），进到了验签那一步
  const res = await fetch(BASE + '/bar/pay/notify/mock', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}' })
  assert.equal(res.status, 400)
  assert.deepEqual(await res.json(), { code: 'FAIL', message: 'SIGN_INVALID' })
  const none = await notifyAt(BASE, 'nosuch', { a: 1 })
  assert.deepEqual([none.status, none.text], [404, 'FAIL'])
  const real = await notifyAt(BASE, 'real', paidBody('P123', 100))
  assert.deepEqual([real.status, real.text], [404, 'FAIL'], '真通道没配置，通知入口是关的')
  // 别的要登录的通道接口没有跟着放开
  assert.equal((await call('POST', '/bar/pay/channel-order', { tenantId: A.tenantId, body: { id: 1 } })).code, 401)
  assert.equal((await call('GET', '/bar/pay/channel-info', { tenantId: A.tenantId })).code, 401)
})

test('只有等待支付的扫码收款能在通道下单；模拟通道查单查不出新东西', async () => {
  const { id } = await seat(2)
  const cash = ok(await post(A, '/bar/pay/pay', { orderId: id, method: CASH, amount: 1000, requestId: rid() }), '收现金')
  assert.equal((await post(A, '/bar/pay/channel-order', { id: cash })).code, NOT_SCAN)
  assert.equal((await post(A, '/bar/pay/channel-order', { id: 999999999 })).code, PAYMENT_NOT_EXISTS)
  assert.equal((await post(A, '/bar/pay/channel-sync', { id: cash })).code, TXN_NOT_EXISTS)
  const { payId } = await scan(id, 2000)
  const s = ok(await post(A, '/bar/pay/channel-sync', { id: payId }), '查单')
  assert.deepEqual([s.status, s.notifyCount], [PAY_PENDING, 0])
  assert.equal((await info(A, id)).paid, 1000, '查单没有凭空入账')
  ok(await post(A, '/bar/pay/cancel-pending', { id: payId }), '取消')
})

test('店员取消了这一笔，通道却说到账了：不入账，流水记成"待人工"；通道说关了：只记状态', async () => {
  const { id } = await seat(1)
  const a = await scan(id, 6800)
  ok(await post(A, '/bar/pay/cancel-pending', { id: a.payId }), '取消')
  const r = await notify(paidBody(a.payNo, 6800))
  assert.equal(r.status, 200, '回"收到了"，免得通道一直重发：' + r.text)
  let [t] = await txns(A, a.payId)
  assert.equal(t.status, PAY_ORPHAN)
  assert.match(t.note, /本地入不了账/)
  let i = await info(A, id)
  assert.deepEqual([i.paid, i.payments.find((x) => x.id === a.payId).status], [0, 2], '没入账，这笔还是已取消')
  assert.equal((await notify(paidBody(a.payNo, 6800))).status, 200)
  assert.equal((await txns(A, a.payId))[0].status, PAY_ORPHAN, '再来还是待人工')
  // 通道说这一单关了
  const b = await scan(id, 6800)
  assert.equal((await notify(paidBody(b.payNo, 6800, { status: 'CLOSED' }))).status, 200)
  ;[t] = await txns(A, b.payId)
  i = await info(A, id)
  assert.deepEqual([t.status, i.paid, i.payments.find((x) => x.id === b.payId).status], [PAY_CLOSED, 0, 0], '本地那笔还在等待支付，由店员取消')
  // 关了以后通道又说付了（以最后到账为准）：照常入账
  assert.equal((await notify(paidBody(b.payNo, 6800))).status, 200)
  assert.deepEqual([(await txns(A, b.payId))[0].status, (await info(A, id)).paid], [PAY_PAID, 6800])
})

test('原路退款：通道收的钱多一条退款流水；同一个操作编号重试不多退；退超了不碰通道；模拟到账的钱照原来的退', async () => {
  const { id } = await seat(2)
  const { payId, payNo } = await scan(id, 6800)
  assert.equal((await notify(paidBody(payNo, 6800))).status, 200)
  const r1 = rid()
  const refund1 = ok(await post(A, '/bar/pay/refund', { paymentId: payId, amount: 3000, reason: '收错了', requestId: r1 }), '退 30')
  let list = await txns(A, payId)
  assert.equal(list.length, 2)
  assert.match(list[1].txnNo, /^R[0-9A-F]{26}$/, '退款流水号是 R 加 26 位随机十六进制')
  assert.deepEqual([list[1].kind, list[1].payTxnNo, list[1].channel, list[1].amount, list[1].status, list[1].refundId],
    [2, payNo, 'mock', 3000, REFUND_RECORDED, refund1])
  assert.ok(list[1].channelTradeNo, '通道的退款流水号记下了')
  // 退款流水号不能当支付流水号用：拿它打到账通知，不认
  const asPay = await notify(paidBody(list[1].txnNo, 3000))
  assert.deepEqual([asPay.status, asPay.json.message], [400, 'TXN_NOT_FOUND'])
  // 同一个操作编号再点一次（回话丢了）：原样回上次那笔，不多一条流水、不多退
  assert.equal(ok(await post(A, '/bar/pay/refund', { paymentId: payId, amount: 3000, reason: '收错了', requestId: r1 }), '重试'), refund1)
  assert.equal((await txns(A, payId)).length, 2)
  assert.equal((await info(A, id)).paid, 3800)
  // 退超了：本地报"最多能退"，通道那边一条都不多
  assert.equal((await post(A, '/bar/pay/refund', { paymentId: payId, amount: 3801, reason: '多退', requestId: rid() })).code, REFUND_AMOUNT_INVALID)
  assert.equal((await txns(A, payId)).length, 2)
  // 再退一笔：又一条
  const refund2 = ok(await post(A, '/bar/pay/refund', { paymentId: payId, amount: 800, reason: '再退一点', requestId: rid() }), '退 8')
  list = await txns(A, payId)
  assert.deepEqual(list.slice(1).map((x) => [x.amount, x.status, x.refundId]), [[3000, REFUND_RECORDED, refund1], [800, REFUND_RECORDED, refund2]])
  assert.equal((await info(A, id)).paid, 3000)
  // 点"模拟客人已扫码"到账的钱（没走通道通知）：照原来的退，没有通道流水
  const fake = ok(await post(A, '/bar/pay/pay', { orderId: id, method: WX, amount: 1000, requestId: rid() }), '出码')
  ok(await post(A, '/bar/pay/fake-confirm', { id: fake, method: WX }), '模拟到账')
  ok(await post(A, '/bar/pay/refund', { paymentId: fake, amount: 500, reason: '收错了', requestId: rid() }), '退模拟到账的钱')
  assert.deepEqual(await txns(A, fake), [])
})

test('通道已经退了、本地没记上的那一条：换个金额被拦，同样金额再点一次接着记，不再多一条', async () => {
  const { id } = await seat(2)
  const { payId, payNo } = await scan(id, 6800)
  assert.equal((await notify(paidBody(payNo, 6800))).status, 200)
  // 造出"通道退了 5 元、本地那一下没成"的样子：只能直接往库里放一条（真发生是通道回了话、本地事务回滚）
  const [pay] = await txns(A, payId)
  const refundNo = 'R' + randomBytes(13).toString('hex').toUpperCase()
  sql(`insert into bar_pay_channel_txn (kind, txn_no, pay_txn_no, channel, order_id, payment_id, amount, status, channel_trade_no, tenant_id)
       values (2, '${refundNo}', '${pay.txnNo}', 'mock', ${Number(id)}, ${Number(payId)}, 500, ${REFUND_CHANNEL_DONE}, 'mockrefund-x', ${Number(A.tenantId)})`)
  const other = await post(A, '/bar/pay/refund', { paymentId: payId, amount: 700, reason: '换个数', requestId: rid() })
  assert.equal(other.code, REFUND_OPEN, '有一笔没了结的：' + other.msg)
  assert.match(other.msg, /5 元/)
  assert.equal((await info(A, id)).paid, 6800, '一分没退')
  const refundId = ok(await post(A, '/bar/pay/refund', { paymentId: payId, amount: 500, reason: '接着记', requestId: rid() }), '同样金额再点')
  const list = await txns(A, payId)
  assert.deepEqual(list.slice(1).map((x) => [x.txnNo, x.amount, x.status, x.refundId]), [[refundNo, 500, REFUND_RECORDED, refundId]], '接着那一条，没有多出一条')
  assert.equal((await info(A, id)).paid, 6300)
})

test('两家店隔离：别家店下不了单、查不了单、看不到流水；通知里写别家店没用，钱只进流水所在的那家店', async () => {
  const { id } = await seat(1)
  const payId = ok(await post(A, '/bar/pay/pay', { orderId: id, method: WX, amount: 6800, requestId: rid() }), '出码')
  assert.equal((await post(B, '/bar/pay/channel-order', { id: payId })).code, PAYMENT_NOT_EXISTS, 'B 店拿 A 店的收款下不了单')
  const o = ok(await post(A, '/bar/pay/channel-order', { id: payId }), '通道下单')
  assert.equal((await post(B, '/bar/pay/channel-sync', { id: payId })).code, TXN_NOT_EXISTS)
  assert.deepEqual(ok(await get(B, '/bar/pay/channel-txns', { paymentId: payId }), 'B 店看流水'), [])
  assert.deepEqual(ok(await get(B, '/bar/pay/channel-txns', { orderId: id }), 'B 店按单看流水'), [])
  // 通知里夹着 B 店的店铺编号、带着 B 店的请求头：都不看
  const r = await notify(paidBody(o.payNo, 6800, { tenantId: B.tenantId, tenant_id: B.tenantId }), { headers: { 'tenant-id': String(B.tenantId) } })
  assert.equal(r.status, 200, r.text)
  assert.deepEqual([(await info(A, id)).paid, (await txns(A, payId))[0].status], [6800, PAY_PAID])
  assert.equal(Number(sql(`select count(*) from bar_payment where tenant_id = ${B.tenantId}`)[0]), 0, 'B 店一笔收款都没有')
  assert.equal(Number(sql(`select count(*) from bar_pay_channel_txn where tenant_id = ${B.tenantId}`)[0]), 0, 'B 店一条通道流水都没有')
  assert.notEqual((await post(B, '/bar/pay/refund', { paymentId: payId, amount: 100, reason: '别家店来退', requestId: rid() })).code, 0)
  assert.equal((await txns(A, payId)).length, 1, 'B 店的退款没有碰到 A 店的流水')
})

// ========== 微信小程序码 ==========

test('小程序码：没配置时回 mode none 带原因（接口照样成功）；三栏都在；店长也能取', async () => {
  const t = tables[tables.length - 1]
  const r = await get(A, '/bar/table/qr-image', { id: t.id })
  assert.equal(r.code, 0)
  if (process.env.BARPOS_WX_APPID) return // 这台机器真配了小程序的：下面"没配置"的样子看不到
  assert.deepEqual(r.data, { mode: 'none', base64: null, reason: '还没配置微信小程序码' })
  assert.deepEqual(Object.keys(r.data).sort(), ['base64', 'mode', 'reason'], '跟前端约好的三栏，空的也回 null')
  assert.equal(ok(await get(admin, '/bar/table/qr-image', { id: t.id }), '店长取').mode, 'none')
})

test('小程序码：外场 403；别家店的桌台、不存在的桌台被拒；桌码是 32 位十六进制，放得进小程序码的 scene', async () => {
  const t = tables[tables.length - 1]
  assert.equal((await get(wai, '/bar/table/qr-image', { id: t.id })).code, FORBIDDEN)
  assert.equal((await call('GET', '/bar/table/qr-image', { tenantId: A.tenantId, query: { id: t.id } })).code, 401, '不登录取不了')
  assert.equal((await get(B, '/bar/table/qr-image', { id: t.id })).code, TABLE_NOT_EXISTS, 'B 店拿 A 店的桌台编号')
  assert.equal((await get(A, '/bar/table/qr-image', { id: 999999999 })).code, TABLE_NOT_EXISTS)
  const all = ok(await get(A, '/bar/table/list'), '桌台列表')
  assert.equal(all.length, 20)
  for (const x of all) assert.match(x.qrToken, /^[0-9a-f]{32}$/, '微信规定 scene 最多 32 个可见字符')
  assert.equal(new Set(all.map((x) => x.qrToken)).size, 20)
})

// ========== 要第二个后端才测得到的（平常跳过，起法见 代码/说明.md） ==========
// 第二个后端：同一个库，配成 BARPOS_PAY_CHANNEL=real（商户号那四样不填）、不带 BARPOS_PAY_MOCK_NOTIFY_KEY、开着模拟到账，
// BARPOS_WX_APPID / BARPOS_WX_APPSECRET 填假的、BARPOS_WX_ENV_VERSION=trial、BARPOS_WX_API_BASE=http://127.0.0.1:48999（这里起的假微信）。
const altCall = async (method, path, { token, tenantId, body, query } = {}) => {
  const url = new URL(ALT + path)
  for (const [k, v] of Object.entries(query || {})) url.searchParams.set(k, String(v))
  const headers = { 'Content-Type': 'application/json' }
  if (token) headers.Authorization = 'Bearer ' + token
  if (tenantId != null) headers['tenant-id'] = String(tenantId)
  const res = await fetch(url, { method, headers, body: body ? JSON.stringify(body) : undefined })
  return res.json().catch(() => ({ code: -1, msg: '返回的不是 JSON，HTTP ' + res.status }))
}

test('第二个后端 · 配成真通道但没填配置：起得来；出码走通道时报清楚的错、点出缺哪几个变量；不登记流水；原来的模拟到账照常', { skip: !ALT }, async () => {
  const i = ok(await altCall('GET', '/bar/pay/channel-info', A), '看通道')
  assert.deepEqual([i.channel, i.ready, i.notifyOpen], ['real', false, false])
  assert.match(i.reason, /缺 BARPOS_PAY_MCH_ID、BARPOS_PAY_KEY、BARPOS_PAY_GATEWAY、BARPOS_PAY_NOTIFY_URL/)
  const { id } = await seat(1)
  const payId = ok(await altCall('POST', '/bar/pay/pay', { ...A, body: { orderId: id, method: WX, amount: 6800, requestId: rid() } }), '出码')
  const r = await altCall('POST', '/bar/pay/channel-order', { ...A, body: { id: payId } })
  assert.equal(r.code, NOT_CONFIGURED)
  assert.equal(r.msg, '真支付通道还没配置好：缺 BARPOS_PAY_MCH_ID、BARPOS_PAY_KEY、BARPOS_PAY_GATEWAY、BARPOS_PAY_NOTIFY_URL')
  assert.deepEqual(ok(await altCall('GET', '/bar/pay/channel-txns', { ...A, query: { paymentId: payId } }), '流水'), [], '通道用不了就不登记')
  // 真通道的通知入口：没配置是关的
  const n = await notifyAt(ALT, 'real', paidBody('P123', 100))
  assert.deepEqual([n.status, n.text], [404, 'FAIL'])
  // 原来的模拟到账、退款不受影响
  ok(await altCall('POST', '/bar/pay/fake-confirm', { ...A, body: { id: payId, method: WX } }), '模拟到账')
  ok(await altCall('POST', '/bar/pay/refund', { ...A, body: { paymentId: payId, amount: 100, reason: '收错了', requestId: rid() } }), '退款')
  assert.equal((await info(A, id)).paid, 6700)
})

test('第二个后端 · 没配测试密钥：模拟通道的到账通知入口是关的（签名对也没用）', { skip: !ALT }, async () => {
  const r = await notifyAt(ALT, 'mock', paidBody('P123', 100))
  assert.deepEqual([r.status, r.json], [404, { code: 'FAIL', message: 'NOTIFY_OFF' }])
})

test('第二个后端 · 小程序码指到假微信：回图片的 base64；scene 是桌码、页面和版本对；凭据只拿一次；凭据失效重拿；微信报错回 none', { skip: !ALT }, async () => {
  const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==', 'base64')
  const seen = { tokenCalls: 0, codeCalls: [], next: null, tokens: [] }
  const server = createServer((req, res) => {
    let raw = ''
    req.on('data', (c) => { raw += c })
    req.on('end', () => {
      const url = new URL(req.url, 'http://x')
      if (url.pathname === '/cgi-bin/stable_token') {
        seen.tokenCalls++
        const token = 'faketoken-' + seen.tokenCalls
        seen.tokens.push(token)
        res.setHeader('Content-Type', 'application/json')
        return res.end(JSON.stringify({ access_token: token, expires_in: 7200 }))
      }
      if (url.pathname === '/wxa/getwxacodeunlimit') {
        seen.codeCalls.push({ token: url.searchParams.get('access_token'), body: JSON.parse(raw) })
        if (seen.next) {
          const err = seen.next
          seen.next = null
          res.setHeader('Content-Type', 'application/json')
          return res.end(JSON.stringify(err))
        }
        res.setHeader('Content-Type', 'image/png')
        return res.end(PNG)
      }
      res.statusCode = 404
      res.end()
    })
  })
  await new Promise((resolve) => server.listen(ALT_WX_PORT, '127.0.0.1', resolve))
  try {
    const all = ok(await get(A, '/bar/table/list'), '桌台列表')
    const [t1, t2, t3] = all
    const a = ok(await altCall('GET', '/bar/table/qr-image', { ...A, query: { id: t1.id } }), '取小程序码')
    assert.deepEqual([a.mode, a.reason], ['wxacode', null])
    assert.ok(Buffer.from(a.base64, 'base64').equals(PNG), '回的就是微信给的那张图')
    const first = seen.codeCalls[0]
    assert.deepEqual(first.body, { scene: t1.qrToken, page: 'pages/guest/index', check_path: false, env_version: 'trial' })
    assert.ok(seen.tokens.includes(first.token))
    const before = seen.tokenCalls
    ok(await altCall('GET', '/bar/table/qr-image', { ...A, query: { id: t2.id } }), '再取一张')
    assert.equal(seen.tokenCalls, before, '凭据还没过期，不重拿')
    assert.equal(seen.codeCalls.at(-1).body.scene, t2.qrToken)
    // 微信说凭据失效了：重拿一次再试，这一次成
    seen.next = { errcode: 40001, errmsg: 'invalid credential' }
    const c = ok(await altCall('GET', '/bar/table/qr-image', { ...A, query: { id: t3.id } }), '凭据失效后再取')
    assert.equal(c.mode, 'wxacode')
    assert.equal(seen.tokenCalls, before + 1, '重拿了一次凭据')
    assert.notEqual(seen.codeCalls.at(-1).token, seen.codeCalls.at(-2).token, '用新凭据重试的')
    // 微信报别的错：回 none 带一句人话，话里没有凭据
    seen.next = { errcode: 41030, errmsg: 'invalid page rid: xxx' }
    const d = ok(await altCall('GET', '/bar/table/qr-image', { ...A, query: { id: t1.id } }), '微信报错')
    assert.deepEqual([d.mode, d.base64], ['none', null])
    assert.match(d.reason, /客人点单页/)
    for (const token of seen.tokens) assert.ok(!d.reason.includes(token))
    // 权限、隔离在这个后端上一样
    assert.equal((await altCall('GET', '/bar/table/qr-image', { ...wai, query: { id: t1.id } })).code, FORBIDDEN)
    assert.equal((await altCall('GET', '/bar/table/qr-image', { ...B, query: { id: t1.id } })).code, TABLE_NOT_EXISTS)
  } finally {
    await new Promise((resolve) => server.close(resolve))
  }
})
