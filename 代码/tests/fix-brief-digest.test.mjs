// 整改简报以后（用户 2026-12-01 定的小事 6）：每日小结里让利那一句，反结账冲回的钱跟当天给出去的分开写。
// - 打折、减免、抹零、优惠四样各自分开：这一天结清给的、反结账冲回的分开数，同一样两边都有也不相抵
//   （比如"打折 6.80 元，反结账冲回打折 13.60 元"，原来先相抵写成"反结账冲回打折 6.80 元"）。
// - 团购优惠被反结账冲回也写"反结账冲回团购优惠 X 元"（原来不写）；给的照写"团购优惠 X 元"。
// - offAmount（四样正负相加）照旧等于交班单打折、减免、抹零、优惠四格之和；grouponOff 照旧等于交班单"团购优惠"那一格。
// 以前的日子不能真等：用 setShiftBizDate 把测试自己建的店的班次挪到昨天。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addGroupon, payGroupon, rid, setShiftBizDate, bizToday, addDays } from './lib.mjs'

const CASH = 3
const MEITUAN = 1, VOUCHER = 2

let ctx, R, G, K
const st = {}

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const digest = async (who, date) => ok(await get(who, '/bar/digest/get', date ? { date } : {}), '取小结')
const report = async (who) => ok(await get(who, '/bar/shift/current'), '取进行中的班').report
const cells = (r) => r.rateAmount + r.reduceAmount + r.wipeAmount + r.promoAmount
const pay = (who, orderId, amount) => post(who, '/bar/pay/pay', { orderId, method: CASH, amount, requestId: rid() })
const discount = (who, orderId, discountRate) => post(who, '/bar/pay/discount', { orderId, discountRate, reduceAmount: 0 })
const T = bizToday()
const Y = addDays(T, -1)

async function setup(shop) {
  const areaId = ok(await post(shop, '/bar/area/create', { name: '大厅' }), '建区域')
  const tables = ok(await post(shop, '/bar/table/batch-create', { areaId, prefix: 'D', start: 1, count: 8, seats: 4 }), '建桌台')
  const cat = ok(await post(shop, '/bar/category/create', { name: '酒水' }), '建分类')
  return { tables, gt: ok(await post(shop, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品') }
}
async function order(who, s, quantity) {
  const id = ok(await post(who, '/bar/order/open', { tableId: s.tables.shift(), guests: 2 }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId: s.gt, quantity }], requestId: rid() }), '点单')
  return id
}
// 昨晚开一班（营业日挪到昨天），做完 fn 交班
async function yesterday(shop, fn, cashCounted) {
  const shiftId = ok(await post(shop, '/bar/shift/open', {}), '开班')
  setShiftBizDate(shop, shiftId, Y)
  await fn()
  ok(await post(shop, '/bar/shift/close', { shiftId, cashCounted }), '交班')
}

before(async () => {
  ctx = await createShops(['R', 'G', 'K'], '小结冲回测试')
  ;({ R, G, K } = ctx.shops)
  await setModules(ctx.root, R, ['digest'])
  await setModules(ctx.root, G, ['digest'])
  await setModules(ctx.root, K, ['digest'])
  st.R = await setup(R)
  st.G = await setup(G)
  st.K = await setup(K)
})
after(async () => { await ctx.cleanup() })

test('① 今天给了打折 6.80，又反结账冲回昨天的打折 13.60：两边分开写，不相抵；offAmount 照旧等于交班单四格之和', async () => {
  // 昨晚：一单 9 折（136 让 13.60）
  let a1
  await yesterday(R, async () => {
    a1 = await order(R, st.R, 2)
    ok(await discount(R, a1, 90), '9 折')
    ok(await pay(R, a1, 12240), '收齐')
  }, 12240)
  assert.ok((await digest(R, Y)).lines.includes('打折 13.60 元。'))
  // 今天：一单 9 折（68 让 6.80）；反结账昨天那单、取消打折、补收 13.60
  const a2 = await order(R, st.R, 1)
  ok(await discount(R, a2, 90), '9 折')
  ok(await pay(R, a2, 6120), '收齐')
  ok(await post(R, '/bar/order/reopen', { orderId: a1 }), '反结账')
  ok(await discount(R, a1, 100), '取消打折')
  ok(await pay(R, a1, 1360), '补收')
  const d = await digest(R, T)
  const r = await report(R)
  assert.equal(r.rateAmount, 680 - 1360, '交班单打折那一格：给的 6.80 减冲回的 13.60')
  assert.deepEqual([d.offAmount, cells(r)], [-680, -680], 'offAmount 照旧等于交班单四格之和')
  assert.ok(d.lines.includes('打折 6.80 元，反结账冲回打折 13.60 元。'), d.lines.join(' / '))
  assert.ok(!d.lines.some((l) => l.includes('反结账冲回打折 6.80')), '不再先相抵')
})

test('② 团购优惠被反结账冲回也写："反结账冲回团购优惠 42 元"；grouponOff 照旧等于交班单那一格', async () => {
  const voucher = await addGroupon(G, { platform: MEITUAN, type: VOUCHER, name: '58 代 100', price: 5800, face: 10000 })
  // 昨晚：一单 136 用一张"58 代 100"（团购优惠 42），单点还差的 36 收现金
  let o, v
  await yesterday(G, async () => {
    o = await order(G, st.G, 2)
    v = ok(await payGroupon(G, { orderId: o, type: VOUCHER, grouponId: voucher, count: 1 }), '记一张代金券')
    ok(await pay(G, o, 3600), '收齐')
  }, 3600)
  assert.ok((await digest(G, Y)).lines.includes('团购优惠 42 元。'))
  // 今天：反结账，那张券收错了退掉，136 全收现金
  ok(await post(G, '/bar/order/reopen', { orderId: o }), '反结账')
  ok(await post(G, '/bar/pay/refund', { paymentId: v, amount: 5800, reason: '券收错了', requestId: rid() }), '退券')
  ok(await pay(G, o, 10000), '补收现金')
  const d = await digest(G, T)
  const r = await report(G)
  assert.deepEqual([d.grouponOff, r.grouponOffAmount], [-4200, -4200], 'grouponOff 照旧等于交班单那一格')
  assert.ok(d.lines.includes('反结账冲回团购优惠 42 元，退款 58 元。'), d.lines.join(' / '))
  assert.equal(d.hasData, true)
})

test('③ 同一天结清、反结账、再结清：打折和团购优惠都是给的、冲回的两边照写，不相抵', async () => {
  const voucher = await addGroupon(K, { platform: MEITUAN, type: VOUCHER, name: '58 代 100', price: 5800, face: 10000 })
  // 136 打 9 折是 122.40（让 13.60），一张"58 代 100"（团购优惠 42），单点还差 22.40 收现金
  const o = await order(K, st.K, 2)
  ok(await discount(K, o, 90), '9 折')
  ok(await payGroupon(K, { orderId: o, type: VOUCHER, grouponId: voucher, count: 1 }), '记一张代金券')
  ok(await pay(K, o, 2240), '收齐')
  ok(await post(K, '/bar/order/reopen', { orderId: o }), '反结账')
  ok(await post(K, '/bar/pay/settle', { orderId: o }), '什么都不改，再结清')
  const d = await digest(K, T)
  const r = await report(K)
  assert.deepEqual([d.offAmount, cells(r), d.grouponOff, r.grouponOffAmount], [1360, 1360, 4200, 4200], '两样的净数跟交班单一样')
  assert.ok(d.lines.includes('打折 27.20 元，反结账冲回打折 13.60 元，团购优惠 84 元，反结账冲回团购优惠 42 元。'), d.lines.join(' / '))
})
