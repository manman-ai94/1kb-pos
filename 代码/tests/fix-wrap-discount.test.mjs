// 收尾（总核对查出来的）：改手动折扣时"改浅"那一支，折扣本身也要查"最多优惠到几折"。
// 原来只有改深（这一次应收不比原来多）才查；改浅那一支连折扣本身都不看。可折扣存在单上是个比例，之后点的酒照样按它打：
// 把别人留下的减免 50 换成 5.5 折，这一刻应收变多了，算改浅被放过；之后加的酒全按 5.5 折打，绕开了自己的"最多优惠到"。
// 要动别人留下的减免，得先过"撤别人的"那一关（比的是给的人现在的岗位），所以出在给减免的人被调岗、降了权限以后。
// 现在：改浅时折扣本身比原来深、又比自己的"最多优惠到"深，照样报（店主和"不限"的除外）；减免改少的那部分照旧不查。
// 正常的改浅（撤掉、改回"无"、把折扣改浅、减免改小、换成不超过自己权限的折扣）照旧能做。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, addPosition } from './lib.mjs'

const PERM_DENIED = 1100007000
const PERM_DISCOUNT_FLOOR = 1100007001

let ctx, A
let tables = []
let hundred = 0
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const discount = (who, orderId, discountRate, reduceAmount = 0) => post(who, '/bar/pay/discount', { orderId, discountRate, reduceAmount })
const info = async (orderId) => ok(await get(A, '/bar/pay/info', { orderId }), '取账')
// 岗位的十样全写上（接口是整条覆盖），只改"最多优惠到"
const NONE = { canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100, canRefund: false, canShift: false, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false }
const setFloor = async (id, name, discountFloor) =>
  ok(await post(A, '/bar/staff/position-update', { id, name, ...NONE, discountFloor }), `店主把「${name}」改成最多 ${discountFloor / 10} 折`)
// 开一张桌、点 n 份 100 元的酒，回单号
const orderOf = async (who, n = 1) => {
  const id = ok(await post(who, '/bar/order/open', { tableId: tables.shift(), guests: 2 }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId: hundred, quantity: n }] }), '点单')
  return id
}
const addMore = async (who, orderId, n = 1) => ok(await post(who, '/bar/order/place', { orderId, items: [{ productId: hundred, quantity: n }] }), '加单')

before(async () => {
  ctx = await createShops(['A'], '改浅查折扣测试')
  ;({ A } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'Z', start: 1, count: 12, seats: 4 }), '建桌台')
  const cat = ok(await post(A, '/bar/category/create', { name: '酒水' }), '建分类')
  hundred = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '百元酒', price: 10000 }), '建商品')
})
after(async () => { await ctx.cleanup() })

test('① 经理给的减免 50，经理降成最多 9 折以后：最多 9 折的服务员不能把它换成 5.5 折；正常的改浅照样能做', async () => {
  const jiaPos = await addPosition(A, '经理甲岗', { discountFloor: 50 })
  const jia = await addStaff(A, '经理甲', {}, jiaPos)
  const yi = await addStaff(A, '服务员乙', { discountFloor: 90 })
  const o = await orderOf(jia)
  ok(await discount(jia, o, 100, 5000), '经理甲减免 50')
  await setFloor(jiaPos, '经理甲岗', 90)
  failWith(await discount(yi, o, 55, 5000), PERM_DISCOUNT_FLOOR, '改深：5.5 折、减免还是 50')
  const r = await discount(yi, o, 55, 0)
  failWith(r, PERM_DISCOUNT_FLOOR, '改浅（应收 50 → 55），可折扣本身 5.5 折比他的 9 折深')
  assert.equal(r.msg, '你的岗位最多只能优惠到 9 折')
  let i = await info(o)
  assert.deepEqual([i.discountRate, i.reduceAmount, i.payable], [100, 5000, 5000], '单上没变')
  // 正常的改浅：换成不超过自己权限的 9 折（应收 50 → 90）
  ok(await discount(yi, o, 90, 0), '换成 9 折')
  await addMore(jia, o)
  i = await info(o)
  assert.deepEqual([i.discountRate, i.payable], [90, 18000], '之后加的酒按 9 折打')
  // 撤掉、改回"无"
  ok(await discount(yi, o, 100, 0), '改回无')
})

test('② 给减免的人后来被改成"不能优惠"：什么折扣都不能给的人，也不能把他的减免换成折扣', async () => {
  const dingPos = await addPosition(A, '经理丁岗', { discountFloor: 50 })
  const ding = await addStaff(A, '经理丁', {}, dingPos)
  const bing = await addStaff(A, '服务员丙', {})
  const o = await orderOf(ding)
  ok(await discount(ding, o, 100, 5000), '经理丁减免 50')
  await setFloor(dingPos, '经理丁岗', 100)
  const r = await discount(bing, o, 55, 0)
  failWith(r, PERM_DENIED, '不能优惠的人改成 5.5 折')
  assert.equal(r.msg, '你的岗位不能打折和减免')
  // 他还是能把减免撤掉（撤别人的那一关：他的"不能优惠"不比丁现在的松）
  ok(await discount(bing, o, 100, 0), '撤掉减免')
})

test('③ 自己给的减免、自己被降成最多 9 折以后，也不能换成 5.5 折；"不限"的人照样能', async () => {
  const wuPos = await addPosition(A, '经理戊岗', { discountFloor: 50 })
  const wu = await addStaff(A, '经理戊', {}, wuPos)
  const free = await addStaff(A, '不限', { discountFloor: 10 })
  const o = await orderOf(wu)
  ok(await discount(wu, o, 100, 5000), '经理戊减免 50')
  await setFloor(wuPos, '经理戊岗', 90)
  failWith(await discount(wu, o, 55, 0), PERM_DISCOUNT_FLOOR, '自己换成 5.5 折')
  ok(await discount(free, o, 55, 0), '"不限"的人换成 5.5 折')
  assert.deepEqual([(await info(o)).discountRate, (await info(o)).payable], [55, 5500])
})
