// 整改 B 的测试：预设优惠按岗位用、有权限的员工建优惠（WP-B3）。
// 规矩：每条优惠勾上哪些岗位能用，存的是具体的岗位：新建时不传就是当时所有的岗位，以后新加的岗位不会自动加进来；
// 传 [] 是仅店主；店主都能用，没分岗位的人谁都用不了；结账页只列他能用的。
// 岗位开了"建优惠"的人能建、改、停用、删，但不能超过自己：打折不能比他的"最多优惠到"深，满减按刚好满额那一刻算，
// 送酒要他的岗位能赠送而且每班不限额；超过他的那条（比如店主建的 5 折）他只能看。
// 本月用了几次、让了多少是全店的营业数，只给店主和能看营业数的人。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, addPosition, clearPosition, setModules } from './lib.mjs'

let ctx, A, B
let tables = []
const s = {}
const pos = {}
const p = {}
const promo = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const MODULE_OFF = 1100009000, PERM_DENIED = 1100007000
const PROMO_BEYOND_FLOOR = 1100007021, PROMO_GIFT_DENIED = 1100007022, PROMO_ABOVE_ME = 1100007023
const PROMO_POSITION_DENIED = 1100007024, PROMO_POSITION_INVALID = 1100007025
const create = (who, body) => post(who, '/bar/promo/create', body)
const update = (who, body) => post(who, '/bar/promo/update', body)
const enable = (who, id, enabled) => post(who, '/bar/promo/enable', { id, enabled })
const list = async (who) => ok(await get(who, '/bar/promo/list'), '取全部优惠')
const find = async (who, name) => (await list(who)).find((x) => x.name === name)
const usable = async (who) => ok(await get(who, '/bar/promo/usable'), '取能用的优惠').map((x) => x.name)
const apply = (who, orderId, promoId) => post(who, '/bar/promo/apply', { orderId, promoId })
const sorted = (ids) => [...ids].sort((a, b) => a - b)
// 在一张空桌上开台、点一杯金汤力，返回订单编号
async function orderOn(who) {
  const id = ok(await post(who, '/bar/order/open', { tableId: tables.shift(), guests: 2 }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 1 }] }), '点单')
  return id
}

before(async () => {
  ctx = await createShops(['A', 'B'], '优惠岗位测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 30, seats: 4 }), '建桌台')
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  // 店长、服务员什么都没开；领班能建优惠、最多 9 折、不能赠送；吧长能建优惠、能赠送但每班限 100 元；
  // 主管能建优惠、能赠送不限额；经理能建优惠、能看营业数
  pos.lead = await addPosition(A, '店长', {})
  pos.waiter = await addPosition(A, '服务员', {})
  pos.maker = await addPosition(A, '领班', { canPromo: true, discountFloor: 90 })
  pos.capped = await addPosition(A, '吧长', { canPromo: true, canGift: true, giftCap: 10000, discountFloor: 90 })
  pos.free = await addPosition(A, '主管', { canPromo: true, canGift: true, discountFloor: 90 })
  pos.sales = await addPosition(A, '经理', { canPromo: true, canSeeSales: true, discountFloor: 90 })
  s.lead = await addStaff(A, '老王', {}, pos.lead)
  s.jie = await addStaff(A, '阿杰', {}, pos.waiter)
  s.maker = await addStaff(A, '小林', {}, pos.maker)
  s.capped = await addStaff(A, '小周', {}, pos.capped)
  s.free = await addStaff(A, '小何', {}, pos.free)
  s.sales = await addStaff(A, '老李', {}, pos.sales)
  pos.b = await addPosition(B, '店长', {})
})
after(async () => { await ctx.cleanup() })

test('⑦ 模块没开通：看全部、建、取岗位选项、取能用的，都不行', async () => {
  failWith(await get(A, '/bar/promo/list'), MODULE_OFF, '店主看全部')
  failWith(await create(A, { name: '熟客 9 折', type: 1, rate: 90 }), MODULE_OFF, '店主建')
  failWith(await create(s.maker, { name: '熟客 9 折', type: 1, rate: 90 }), MODULE_OFF, '建优惠的人建')
  failWith(await get(s.maker, '/bar/promo/position-options'), MODULE_OFF, '取岗位选项')
  failWith(await get(s.jie, '/bar/promo/usable'), MODULE_OFF, '取能用的')
  await setModules(ctx.root, A, ['promo'])
})

test('① 店主建"老板朋友 5 折"只勾店长：服务员的结账页上没有、硬用报错；店长、店主能用', async () => {
  promo.friend = ok(await create(A, { name: '老板朋友 5 折', type: 1, rate: 50, positionIds: [pos.lead] }), '只给店长')
  assert.ok(!(await usable(s.jie)).includes('老板朋友 5 折'), '阿杰的结账页上没有这一条')
  failWith(await apply(s.jie, await orderOn(s.jie), promo.friend), PROMO_POSITION_DENIED, '阿杰硬用')
  assert.ok((await usable(s.lead)).includes('老板朋友 5 折'), '店长的结账页上有')
  ok(await apply(s.lead, await orderOn(s.lead), promo.friend), '店长能用（他的岗位不能打折也能用）')
  ok(await apply(A, await orderOn(A), promo.friend), '店主能用')
  const f = await find(A, '老板朋友 5 折')
  assert.deepEqual([f.positionIds, f.positionText], [[pos.lead], '店长'])
})

test('② 不传岗位就勾上当时所有的岗位；之后新加的岗位用不了，勾上以后能用；传 [] 是仅店主；没分岗位的人谁都用不了', async () => {
  promo.nine = ok(await create(A, { name: '熟客 9 折', type: 1, rate: 90 }), '不传岗位')
  let nine = await find(A, '熟客 9 折')
  assert.deepEqual([sorted(nine.positionIds), nine.positionText],
    [sorted([pos.lead, pos.waiter, pos.maker, pos.capped, pos.free, pos.sales]), '全部岗位'])
  assert.ok((await usable(s.jie)).includes('熟客 9 折'), '有岗位的都能用')
  ok(await apply(s.jie, await orderOn(s.jie), promo.nine), '阿杰能用')
  // 之后新加的岗位不会自动加进来
  pos.newbie = await addPosition(A, '实习', {})
  s.newbie = await addStaff(A, '小新', {}, pos.newbie)
  assert.ok(!(await usable(s.newbie)).includes('熟客 9 折'), '新岗位的结账页上没有')
  failWith(await apply(s.newbie, await orderOn(s.newbie), promo.nine), PROMO_POSITION_DENIED, '新岗位用不了')
  nine = await find(A, '熟客 9 折')
  assert.equal(nine.positionText, '店长、服务员、领班、吧长、主管、经理', '多了一个没勾的岗位，不再是"全部岗位"')
  ok(await update(A, { id: promo.nine, name: '熟客 9 折', type: 1, rate: 90, positionIds: [...nine.positionIds, pos.newbie] }), '在优惠里勾上新岗位')
  assert.ok((await usable(s.newbie)).includes('熟客 9 折'))
  ok(await apply(s.newbie, await orderOn(s.newbie), promo.nine), '勾上以后能用')
  assert.equal((await find(A, '熟客 9 折')).positionText, '全部岗位')
  // 一个都不勾：仅店主
  promo.owner = ok(await create(A, { name: '店主专用', type: 1, rate: 95, positionIds: [] }), '一个都不勾')
  const own = await find(A, '店主专用')
  assert.deepEqual([own.positionIds, own.positionText], [[], '仅店主'])
  assert.ok(!(await usable(s.lead)).includes('店主专用'))
  failWith(await apply(s.lead, await orderOn(s.lead), promo.owner), PROMO_POSITION_DENIED, '店长也用不了')
  ok(await apply(A, await orderOn(A), promo.owner), '店主能用')
  // 没分岗位的人：一条都用不了（以前店主用底座接口直接建的账号就是这样；"店铺"套餐里没有底座的建账号权限以后造不出来了，
  // 小事 8 起先在员工页加一个服务员，再在库里把他的岗位清成空）
  const nopos = await addStaff(A, '没岗位', {}, pos.waiter)
  clearPosition(A, nopos.id)
  assert.deepEqual(await usable(nopos), [], '结账页上一条都没有')
  failWith(await apply(nopos, await orderOn(nopos), promo.nine), PROMO_POSITION_DENIED, '"全部岗位"的也用不了')
})

test('③ 勾别家店的岗位、删掉的岗位存不进；勾重复的只存一个', async () => {
  failWith(await create(A, { name: '串店', type: 1, rate: 90, positionIds: [pos.b] }), PROMO_POSITION_INVALID, '勾 B 店的岗位')
  failWith(await update(A, { id: promo.friend, name: '老板朋友 5 折', type: 1, rate: 50, positionIds: [pos.lead, pos.b] }), PROMO_POSITION_INVALID, '改的时候勾 B 店的岗位')
  const gone = await addPosition(A, '临时', {})
  ok(await post(A, '/bar/staff/position-delete', { id: gone }), '删掉一个岗位')
  failWith(await create(A, { name: '临时工', type: 1, rate: 90, positionIds: [gone] }), PROMO_POSITION_INVALID, '勾删掉的岗位')
  assert.equal(await find(A, '串店'), undefined, '没存进去')
  assert.deepEqual((await find(A, '老板朋友 5 折')).positionIds, [pos.lead], '改失败了，原来勾的不变')
  promo.twice = ok(await create(A, { name: '重复勾', type: 1, rate: 95, positionIds: [pos.lead, pos.lead, pos.waiter] }), '勾重复的')
  assert.deepEqual(sorted((await find(A, '重复勾')).positionIds), sorted([pos.lead, pos.waiter]))
  // 一下子塞几千个编号进来：先拦下，不拿去查库
  const many = Array.from({ length: 5000 }, (_, i) => pos.lead + i)
  const r = await create(A, { name: '塞满岗位', type: 1, rate: 90, positionIds: many })
  assert.notEqual(r.code, 0, '岗位编号太多')
  assert.match(r.msg || '', /适用岗位最多 100 个/)
  assert.equal(await find(A, '塞满岗位'), undefined, '没存进去')
})

test('④ 建优惠的人（最多 9 折、不能赠送）：建的、改的不能超过自己；店主的 5 折他只能看，熟客 9 折他能停能开', async () => {
  ok(await create(s.maker, { name: '领班 9 折', type: 1, rate: 90 }), '9 折行')
  failWith(await create(s.maker, { name: '领班 8 折', type: 1, rate: 80 }), PROMO_BEYOND_FLOOR, '8 折比他深')
  ok(await create(s.maker, { name: '满 300 减 30', type: 2, threshold: 30000, reduce: 3000 }), '满 300 减 30 刚好是 9 折')
  failWith(await create(s.maker, { name: '满 100 减 20', type: 2, threshold: 10000, reduce: 2000 }), PROMO_BEYOND_FLOOR, '满 100 减 20 是 8 折')
  failWith(await create(s.maker, { name: '领班送一杯', type: 3, giftProductId: p.gt }), PROMO_GIFT_DENIED, '他不能赠送')
  // 店主建的 5 折超过他：改、停、删都不行（改浅了也不行，原来那条就超了）
  failWith(await update(s.maker, { id: promo.friend, name: '老板朋友 5 折', type: 1, rate: 50 }), PROMO_ABOVE_ME, '改')
  failWith(await update(s.maker, { id: promo.friend, name: '老板朋友 9 折', type: 1, rate: 90 }), PROMO_ABOVE_ME, '改成 9 折')
  failWith(await enable(s.maker, promo.friend, false), PROMO_ABOVE_ME, '停用')
  failWith(await post(s.maker, '/bar/promo/delete', { id: promo.friend }), PROMO_ABOVE_ME, '删')
  const f = await find(A, '老板朋友 5 折')
  assert.deepEqual([f.rate, f.enabled], [50, true], '一点没变')
  // 店主建的熟客 9 折不超过他：能停、能开、能改勾哪些岗位
  ok(await enable(s.maker, promo.nine, false), '能停')
  ok(await enable(s.maker, promo.nine, true), '能开')
  const nine = await find(s.maker, '熟客 9 折')
  ok(await update(s.maker, { id: promo.nine, name: '熟客 9 折', type: 1, rate: 90, positionIds: nine.positionIds.filter((id) => id !== pos.waiter) }), '能改勾哪些岗位')
  assert.ok(!(await usable(s.jie)).includes('熟客 9 折'), '服务员不勾了')
  // 自己建的改深了也不行
  const mine = (await find(s.maker, '领班 9 折')).id
  failWith(await update(s.maker, { id: mine, name: '领班 9 折', type: 1, rate: 85 }), PROMO_BEYOND_FLOOR, '改成 8.5 折')
  // 列表里能不能改，跟上面对得上；店主样样能改
  const editable = Object.fromEntries((await list(s.maker)).map((x) => [x.name, x.editable]))
  assert.deepEqual(
    ['老板朋友 5 折', '熟客 9 折', '店主专用', '重复勾', '领班 9 折', '满 300 减 30'].map((n) => editable[n]),
    [false, true, true, true, true, true], '超过他的那条不能改；店主建的、没超过他的能改')
  assert.ok((await list(A)).every((x) => x.editable === true), '店主样样能改')
  // 没开建优惠的人：看不了全部、建不了、改不了
  failWith(await get(s.jie, '/bar/promo/list'), PERM_DENIED, '阿杰看全部')
  failWith(await create(s.jie, { name: '阿杰的', type: 1, rate: 95 }), PERM_DENIED, '阿杰建')
  failWith(await enable(s.jie, promo.nine, false), PERM_DENIED, '阿杰停用')
})

test('⑤ 能赠送但每班有上限的人建不了送酒的优惠；每班不限额的能建', async () => {
  failWith(await create(s.capped, { name: '吧长送一杯', type: 3, giftProductId: p.gt }), PROMO_GIFT_DENIED, '每班限 100 元的')
  ok(await create(s.free, { name: '主管送一杯', type: 3, giftProductId: p.gt }), '每班不限额的')
  ok(await create(s.capped, { name: '吧长 9 折', type: 1, rate: 90 }), '打折他照样能建')
})

test('⑥ "适用岗位"的选项只回本店的岗位；没开建优惠的人取不了', async () => {
  const opts = ok(await get(s.maker, '/bar/promo/position-options'), '建优惠的人取')
  assert.deepEqual(sorted(opts.map((x) => x.id)),
    sorted([pos.lead, pos.waiter, pos.maker, pos.capped, pos.free, pos.sales, pos.newbie]), '本店现有的岗位，没有 B 店的、没有删掉的')
  assert.equal(opts.find((x) => x.id === pos.lead).name, '店长')
  failWith(await get(s.jie, '/bar/promo/position-options'), PERM_DENIED, '阿杰取不了')
  await setModules(ctx.root, B, ['promo'])
  assert.deepEqual(ok(await get(B, '/bar/promo/position-options'), 'B 店店主取').map((x) => x.id), [pos.b], 'B 店只有自己的')
})

test('⑧ 本月用了几次、让了多少：只开了建优惠的人看到的是空；店主、能看营业数的有数', async () => {
  const id = await orderOn(s.lead)
  ok(await apply(s.lead, id, promo.nine), '用熟客 9 折')
  ok(await post(s.lead, '/bar/pay/pay', { orderId: id, method: 3, amount: 6120 }), '收现金结清')
  const row = async (who) => { const x = await find(who, '熟客 9 折'); return [x.monthCount, x.monthAmount] }
  assert.deepEqual(await row(A), [1, 680], '店主有数')
  assert.deepEqual(await row(s.sales), [1, 680], '能看营业数的有数')
  assert.deepEqual(await row(s.maker), [null, null], '只开了建优惠的看不到')
  assert.ok((await list(s.maker)).every((x) => x.monthCount == null && x.monthAmount == null), '哪一条都看不到')
})

test('⑨ 改优惠时不传岗位，原来勾的不变', async () => {
  ok(await update(A, { id: promo.friend, name: '老板朋友 5 折', type: 1, rate: 55 }), '只改折扣')
  const f = await find(A, '老板朋友 5 折')
  assert.deepEqual([f.rate, f.positionIds, f.positionText], [55, [pos.lead], '店长'])
})

test('⑦ 模块关掉：用、改、停、删、取选项都不行；再开回来，勾的岗位还在', async () => {
  await setModules(ctx.root, A, ['promo'], false)
  failWith(await apply(s.lead, await orderOn(s.lead), promo.friend), MODULE_OFF, '用')
  failWith(await update(A, { id: promo.friend, name: '老板朋友 5 折', type: 1, rate: 50 }), MODULE_OFF, '改')
  failWith(await enable(A, promo.friend, false), MODULE_OFF, '停用')
  failWith(await post(A, '/bar/promo/delete', { id: promo.friend }), MODULE_OFF, '删')
  failWith(await get(s.maker, '/bar/promo/position-options'), MODULE_OFF, '取岗位选项')
  failWith(await get(s.maker, '/bar/promo/list'), MODULE_OFF, '看全部')
  await setModules(ctx.root, A, ['promo'])
  const f = await find(A, '老板朋友 5 折')
  assert.deepEqual([f.rate, f.enabled, f.positionIds], [55, true, [pos.lead]], '再开回来还在')
})
