// 整改简报以后（用户 2026-12-01 定的第 4 件、第 3 件）。
// 第 4 件：桌台格子、换桌并台选桌面板上写应收，不写合计。桌台列表（/open-list）、单的详情（/get）每张单多回 payable：
//   打折、减免、预设优惠、抹零、团购优惠都扣掉以后客人要付的，跟结账页（/bar/pay/info 的 payable）同一个算法；
//   已结清的是结清时记下的应收（跟 payAmount 一样）。amount 照旧是合计。
// 第 3 件：结账页"团购核销"改叫"团购券"（系统只记下券，不去平台核销）：收款接口收到团购券时报"请点「团购券」来记"。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addGroupon, payGroupon, wipe, rid } from './lib.mjs'

const CASH = 3, GROUPON = 4
const MEITUAN = 1, VOUCHER = 2
const GROUPON_USE_PANEL = 1100030020

let ctx, A
const p = {}
const tables = []
let fullCut = 0 // 满 100 减 10
let voucher = 0 // 58 代 100

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const id = tables.shift(); assert.ok(id, '桌台不够用了'); return id }
const info = async (orderId) => ok(await get(A, '/bar/pay/info', { orderId }), '取账')
const row = async (id) => ok(await get(A, '/bar/order/open-list'), '取桌台上的单').find((o) => o.id === id)
const detail = async (id) => ok(await get(A, '/bar/order/get', { id }), '取订单')
// 开一张桌，点几样（[[酒, 几份], ...]），回单号
const order = async (lines) => {
  const id = ok(await post(A, '/bar/order/open', { tableId: table(), guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId: id, items: lines.map(([productId, quantity]) => ({ productId, quantity })), requestId: rid() }), '点单')
  return id
}
// 桌台列表、单的详情上的应收跟结账页一样；合计照旧
const same = async (id, payable, what) => {
  const i = await info(id)
  const r = await row(id)
  const d = await detail(id)
  assert.equal(i.payable, payable, `${what}：结账页的应收`)
  assert.deepEqual([r.payable, d.payable], [payable, payable], `${what}：桌台列表、单的详情写应收，跟结账页一样`)
  assert.deepEqual([r.amount, d.amount], [i.total, i.total], `${what}：amount 照旧是合计`)
}

before(async () => {
  ctx = await createShops(['A'], '桌台应收测试')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['promo'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables.push(...ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'Y', start: 1, count: 12, seats: 4 }), '建桌台'))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  p.odd = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '零头酒', price: 6850 }), '建商品')
  fullCut = ok(await post(A, '/bar/promo/create', { name: '满 100 减 10', type: 2, threshold: 10000, reduce: 1000 }), '建满减')
  voucher = await addGroupon(A, { platform: MEITUAN, type: VOUCHER, name: '58 代 100', price: 5800, face: 10000 })
})
after(async () => { await ctx.cleanup() })

test('第 4 件 ① 开着的桌：打折加减免、抹零、满减、代金券，桌台列表和单的详情上的应收跟结账页一样；没优惠的应收就是合计', async () => {
  const plain = await order([[p.gt, 1]])
  await same(plain, 6800, '没优惠')
  // 9 折再减 5 元：136 × 0.9 − 5 = 117.40
  const rate = await order([[p.gt, 2]])
  ok(await post(A, '/bar/pay/discount', { orderId: rate, discountRate: 90, reduceAmount: 500 }), '9 折减 5 元')
  await same(rate, 11740, '打折加减免')
  // 抹零：68.50 抹成 68
  const odd = await order([[p.odd, 1]])
  ok(await wipe(A, odd, true), '抹零')
  await same(odd, 6800, '抹零')
  // 满 100 减 10：136 − 10 = 126
  const cut = await order([[p.gt, 2]])
  ok(await post(A, '/bar/promo/apply', { orderId: cut, promoId: fullCut }), '用满减')
  await same(cut, 12600, '满减')
  // 一张"58 代 100"：团购优惠 42，136 − 42 = 94；还差 94 − 58 = 36
  const v = await order([[p.gt, 2]])
  ok(await payGroupon(A, { orderId: v, type: VOUCHER, grouponId: voucher, count: 1 }), '记一张代金券')
  await same(v, 9400, '代金券')
  assert.equal((await row(v)).unpaid, 3600, '还差照旧')
})

test('第 4 件 ② 已结清的写结清时记下的应收（跟 payAmount 一样）；反结账中的照现在的样子算', async () => {
  const id = await order([[p.gt, 2]])
  ok(await post(A, '/bar/pay/discount', { orderId: id, discountRate: 90, reduceAmount: 0 }), '9 折')
  ok(await post(A, '/bar/pay/pay', { orderId: id, method: CASH, amount: 12240, requestId: rid() }), '收齐')
  let r = await row(id)
  assert.deepEqual([r.settled, r.payable, r.payAmount], [true, 12240, 12240], '已结清：应收就是结清时的')
  await same(id, 12240, '已结清')
  ok(await post(A, '/bar/order/reopen', { orderId: id }), '反结账')
  ok(await post(A, '/bar/pay/discount', { orderId: id, discountRate: 80, reduceAmount: 0 }), '改成 8 折')
  r = await row(id)
  assert.deepEqual([r.reopened, r.payable, r.payAmount ?? null], [true, 10880, null], '反结账中：照现在的 8 折算')
  await same(id, 10880, '反结账中')
})

test('第 3 件：收款接口收到团购券，报"请点「团购券」来记"', async () => {
  const id = await order([[p.gt, 1]])
  const res = await post(A, '/bar/pay/pay', { orderId: id, method: GROUPON, amount: 6800, requestId: rid() })
  failWith(res, GROUPON_USE_PANEL, '/bar/pay/pay 用 4')
  assert.equal(res.msg, '请点「团购券」来记')
  assert.ok(!res.msg.includes('核销'), '不再说"核销"')
})
