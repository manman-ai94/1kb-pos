// 整改 D 的测试：并台的两个口子（WP-D1）。
// 规矩：被并走的那张打过折、收过钱、用着预设优惠（打折、满减）的照旧不能并（先取消）；
// 两张单都用过预设优惠（挂着打折满减，或者有按优惠送的酒，按明细查）不能并；
// 并进打过手动折扣的单，要并的人自己就能给这个折扣（店主、或者折扣是他给的、或者照他的岗位查得过；空单上的折扣也照样查）；
// 并进用着预设优惠的单，要能动这条优惠（店主、点"用"的人、岗位能用这一条的人，按单上存的样子查，优惠删了、模块关了照样查）。
// ② 里"并完不能再用别的优惠"、④ 里按单上存的岗位名单查，要等 D3（预设优惠按明细查、用的时候存样子）。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules } from './lib.mjs'

let ctx, A, lead, zhou, jie
let tables = []
const p = {}
const promo = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const ORDER_MERGE_DIRTY = 1100004009
const ORDER_MERGE_PROMO = 1100004040
const ORDER_MERGE_DISCOUNT = 1100004041
const ORDER_MERGE_PROMO_DENIED = 1100004042
const PROMO_ONE_PER_ORDER = 1100015007

const discount = (who, orderId, discountRate, reduceAmount = 0) => post(who, '/bar/pay/discount', { orderId, discountRate, reduceAmount })
const apply = (who, orderId, promoId) => post(who, '/bar/promo/apply', { orderId, promoId })
const merge = (who, fromId, toId) => post(who, '/bar/order/merge', { fromId, toId })
const info = async (orderId) => ok(await get(A, '/bar/pay/info', { orderId }), '取账')
// 开一张桌点几杯金汤力，回 { id, tableNo }
const order = async (who, quantity = 1) => {
  const id = ok(await post(who, '/bar/order/open', { tableId: tables.shift(), guests: 2 }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity }] }), '点单')
  return { id, tableNo: (await info(id)).tableNo }
}

before(async () => {
  ctx = await createShops(['A'], '并台测试')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['promo'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 30, seats: 4 }), '建桌台')
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  // 店长最多 7 折；小周最多 9 折；阿杰有岗位但什么都没开
  lead = await addStaff(A, '店长老王', { discountFloor: 70 })
  zhou = await addStaff(A, '小周', { discountFloor: 90 })
  jie = await addStaff(A, '阿杰', {})
  // 送酒的只有店主能用；熟客 9 折小周的岗位能用（阿杰的不能）
  promo.gift = ok(await post(A, '/bar/promo/create', { name: '生日赠饮', type: 3, giftProductId: p.gt }), '建送酒的优惠')
  promo.vip = ok(await post(A, '/bar/promo/create', { name: '熟客 9 折', type: 1, rate: 90, positionIds: [zhou.positionId] }), '建熟客 9 折')
})
after(async () => { await ctx.cleanup() })

test('① 两张单都用过优惠不能并：一张送过酒、一张挂着打折；两张都送过酒', async () => {
  const from = await order(A)
  ok(await apply(A, from.id, promo.gift), '这桌用生日赠饮')
  const to = await order(A, 2)
  ok(await apply(A, to.id, promo.vip), '那桌用熟客 9 折')
  const r = await merge(A, from.id, to.id)
  failWith(r, ORDER_MERGE_PROMO, '店主也不能并')
  assert.equal(r.msg, `${from.tableNo} 和 ${to.tableNo} 都用过优惠`)
  const other = await order(A)
  ok(await apply(A, other.id, promo.gift), '再一桌也用生日赠饮')
  failWith(await merge(A, from.id, other.id), ORDER_MERGE_PROMO, '两张都送过酒')
  assert.equal((await info(from.id)).status, 0, '没并成，两张都还在')
})

test('② 用过送酒的桌能并到干净的桌：送酒跟着那杯酒过去，并完的单算用过优惠，不能再用别的', async () => {
  const from = await order(A)
  ok(await apply(A, from.id, promo.gift), '用生日赠饮')
  const to = await order(A)
  ok(await merge(A, from.id, to.id), '并到干净的桌')
  const i = await info(to.id)
  assert.deepEqual([i.total, i.payable], [6800, 6800], '送的那杯跟过来，还是送的（不收钱）')
  assert.deepEqual([i.giftPromo && i.giftPromo.name, i.giftPromo && i.giftPromo.productName], ['生日赠饮', '金汤力'], '结账页认得出用过送酒的优惠')
  failWith(await apply(A, to.id, promo.vip), PROMO_ONE_PER_ORDER, '不能再用打折（一张单一条，按明细查）')
})

test('③ 并进店长打了 8 折的单：服务员、调酒师不行，店长本人、店主能；并进来的酒也打 8 折', async () => {
  const to = await order(lead)
  ok(await discount(lead, to.id, 80), '店长打 8 折')
  const from = await order(jie)
  const r = await merge(jie, from.id, to.id)
  failWith(r, ORDER_MERGE_DISCOUNT, '服务员不能并')
  assert.equal(r.msg, `${to.tableNo} 有 8 折 · 需相应权限`)
  failWith(await merge(zhou, from.id, to.id), ORDER_MERGE_DISCOUNT, '调酒师最多 9 折，也不能')
  ok(await merge(lead, from.id, to.id), '店长本人能并')
  let i = await info(to.id)
  assert.deepEqual([i.total, i.discountRate, i.payable], [13600, 80, 10880], '并进来的酒也打 8 折')
  const more = await order(jie)
  ok(await merge(A, more.id, to.id), '店主能并')
  i = await info(to.id)
  assert.deepEqual([i.total, i.payable], [20400, 16320])
  // 没打折的单之间照旧谁都能并
  const a = await order(jie)
  const b = await order(jie)
  ok(await merge(jie, a.id, b.id), '干净的单之间照旧能并')
})

test('④ 并进用着预设优惠的单：岗位不能用这一条的人不行；优惠删了、模块关了照样拦', async () => {
  const to = await order(A, 2)
  ok(await apply(A, to.id, promo.vip), '店主用熟客 9 折')
  const from = await order(jie)
  const r = await merge(jie, from.id, to.id)
  failWith(r, ORDER_MERGE_PROMO_DENIED, '阿杰的岗位不能用这一条')
  assert.equal(r.msg, `${to.tableNo} 用着「熟客 9 折」 · 需相应权限`)
  ok(await merge(zhou, from.id, to.id), '小周的岗位能用这一条，能并')
  assert.deepEqual([(await info(to.id)).total, (await info(to.id)).promoName], [20400, '熟客 9 折'])
  // 把这条优惠删了、模块关了：单上存着用的那一刻的样子，照样按存下的岗位拦
  ok(await post(A, '/bar/promo/delete', { id: promo.vip }), '删掉熟客 9 折')
  await setModules(ctx.root, A, ['promo'], false)
  try {
    const later = await order(jie)
    failWith(await merge(jie, later.id, to.id), ORDER_MERGE_PROMO_DENIED, '优惠删了、模块关了，照样拦')
  } finally {
    await setModules(ctx.root, A, ['promo'])
  }
  promo.vip = ok(await post(A, '/bar/promo/create', { name: '熟客 9 折', type: 1, rate: 90, positionIds: [zhou.positionId] }), '重新建熟客 9 折')
})

test('⑤ 被并走的那张用着打折、满减的预设优惠，照旧要先取消才能并', async () => {
  const from = await order(A)
  ok(await apply(A, from.id, promo.vip), '用熟客 9 折')
  const to = await order(A)
  failWith(await merge(A, from.id, to.id), ORDER_MERGE_DIRTY, '先取消')
  ok(await post(A, '/bar/promo/remove', { orderId: from.id }), '取消')
  ok(await merge(A, from.id, to.id), '取消了就能并')
})

test('⑥ 并进空单上的折扣也要有那个权限：店主在还没点酒的单上打 5 折、或者减免以后酒全退光，小周（最多 9 折）都不能把别的桌并进来（核对时补的）', async () => {
  // 原来只比"并进来以后不低于合计 × 9 成"，空单的合计是 0，什么折扣都放过去，并进来的酒全按它算
  const to = ok(await post(A, '/bar/order/open', { tableId: tables.shift(), guests: 2 }), '开台，还没点酒')
  const toNo = (await info(to)).tableNo
  ok(await discount(A, to, 50), '店主在空单上打 5 折')
  const from = await order(zhou)
  const r = await merge(zhou, from.id, to)
  failWith(r, ORDER_MERGE_DISCOUNT, '小周不能并进 5 折的空单')
  assert.equal(r.msg, `${toNo} 有 5 折 · 需相应权限`)
  assert.equal((await info(from.id)).status, 0, '没并成')
  ok(await merge(A, from.id, to), '店主能并')
  assert.deepEqual([(await info(to)).total, (await info(to)).payable], [6800, 3400], '并进来的酒按 5 折')
  // 店主减了 20 元，酒全退光：店主给的减免不自动降，留在空单上
  const to2 = await order(A)
  ok(await discount(A, to2.id, 100, 2000), '店主减 20')
  const item = ok(await get(A, '/bar/order/get', { id: to2.id }), '取订单').batches[0].items[0].id
  ok(await post(A, '/bar/order/void-item', { itemId: item, quantity: 1, reason: '点错了' }), '全退光')
  assert.deepEqual([(await info(to2.id)).total, (await info(to2.id)).reduceAmount], [0, 2000])
  const from2 = await order(zhou)
  const r2 = await merge(zhou, from2.id, to2.id)
  failWith(r2, ORDER_MERGE_DISCOUNT, '小周不能借空单上留着的减免')
  assert.equal(r2.msg, `${to2.tableNo} 有减 ¥20 · 需相应权限`)
  // 按并进去的那张单查（方案 3.0.5：我自己就能在这张单上给出这个折扣）：单点部分是 0 还减 20，店长（最多 7 折）也给不出
  failWith(await merge(lead, from2.id, to2.id), ORDER_MERGE_DISCOUNT, '店长也不行')
  ok(await merge(A, from2.id, to2.id), '店主能并')
  assert.deepEqual([(await info(to2.id)).total, (await info(to2.id)).payable], [6800, 4800], '并进来的酒减 20')
})
