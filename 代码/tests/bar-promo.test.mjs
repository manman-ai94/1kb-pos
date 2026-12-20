// 预设优惠的测试。重点：三种方式的钱算得对；单上的东西变了自动重算；一张单只能用一条；别家店碰不到。
// 整改 D 起：预设优惠让的钱不再写进手动折扣、减免，单独记在 promoOff（state() 里第四个数）；满减不够门槛了还挂着（封顶），
// 不自动去掉；手动改折扣要先确认才换掉预设优惠；时段看每一轮的下单时间（细的在 fix-d-happy-hour、fix-d-promo）。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules } from './lib.mjs'

let ctx, A, B, zhou, jie
const t = {}
const p = {}
const c = {}
const promo = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const info = async (orderId) => ok(await get(jie, '/bar/pay/info', { orderId }), '取这张单的账')
// [合计, 手动折扣, 手动减免, 预设优惠让的, 应收, 预设优惠的名字]
const state = async (orderId) => { const i = await info(orderId); return [i.total, i.discountRate, i.reduceAmount, i.promoOff, i.payable, i.promoName] }
const PAY_REPLACES_PROMO = 1100005040
const PROMO_NOT_QUALIFIED = 1100015006
const create = (who, body) => post(who, '/bar/promo/create', body)
const apply = (who, orderId, promoId) => post(who, '/bar/promo/apply', { orderId, promoId })
const list = async (who) => ok(await get(who, '/bar/promo/list'), '取优惠')
// 开一张桌，按 [酒, 几份] 点一轮，返回订单编号
const orderOn = async (tableId, lines) => {
  const id = ok(await post(jie, '/bar/order/open', { tableId, guests: 2 }), '开台')
  ok(await post(jie, '/bar/order/place', { orderId: id, items: lines.map(([productId, quantity]) => ({ productId, quantity })) }), '点单')
  return id
}
const place = async (orderId, productId, quantity) => ok(await post(jie, '/bar/order/place', { orderId, items: [{ productId, quantity }] }), '加单')
const items = async (orderId) => ok(await get(jie, '/bar/order/get', { id: orderId }), '取订单').batches.flatMap((b) => b.items)
// 离现在 offset 个钟头的时间，写成 19:00 这样
const clock = (offset) => { const d = new Date(Date.now() + offset * 3600 * 1000); return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}` }

before(async () => {
  ctx = await createShops(['A', 'B'], '优惠测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 6, seats: 4 }), '建桌台')
  ids.forEach((id, i) => (t['a' + (i + 1)] = id))
  c.sign = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  c.snack = ok(await post(A, '/bar/category/create', { name: '小食' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: c.sign, name: '金汤力', price: 6800 }), '建商品')
  p.negroni = ok(await post(A, '/bar/product/create', { categoryId: c.sign, name: '尼格罗尼', price: 7800 }), '建商品')
  p.fries = ok(await post(A, '/bar/product/create', { categoryId: c.snack, name: '薯条', price: 3800 }), '建商品')
  c.b = ok(await post(B, '/bar/category/create', { name: '招牌' }), 'B 店建分类')
  p.bgt = ok(await post(B, '/bar/product/create', { categoryId: c.b, name: '金汤力', price: 6800 }), 'B 店建商品')
  // 小周能退单，但岗位不能打折、不能赠送；阿杰什么权限都没有
  zhou = await addStaff(A, '小周', { canVoid: true })
  jie = await addStaff(A, '阿杰', {})
})
after(async () => { await ctx.cleanup() })

test('模块默认没开；建、改、删只有店主能做；填错的存不进去', async () => {
  fail(await get(A, '/bar/promo/list'), '还没开通，看不了')
  await setModules(ctx.root, A, ['promo'])
  assert.equal((await list(A)).length, 0)
  const nine = { name: '熟客 9 折', type: 1, rate: 90 }
  fail(await create(zhou, nine), '员工不能建优惠')
  fail(await get(zhou, '/bar/promo/list'), '员工也看不了全部优惠和用了多少')
  fail(await create(A, { ...nine, name: ' ' }), '要有名称')
  fail(await create(A, { ...nine, name: '名'.repeat(13) }), '名称最多 12 个字')
  fail(await create(A, { ...nine, type: 9 }), '没有这种方式')
  fail(await create(A, { ...nine, rate: 5 }), '最低 1 折')
  fail(await create(A, { ...nine, rate: 100 }), '不打折不算优惠')
  fail(await create(A, { ...nine, rate: 85.5 }), '折扣不能带小数')
  fail(await create(A, { ...nine, categoryIds: [c.b] }), '不能用别家店的分类')
  fail(await create(A, { name: '满减', type: 2, threshold: 30000, reduce: 30001 }), '减的不能比满的多')
  fail(await create(A, { name: '满减', type: 2, threshold: 0, reduce: 0 }), '满多少要填')
  fail(await create(A, { name: '赠饮', type: 3 }), '要选送哪款酒')
  fail(await create(A, { name: '赠饮', type: 3, giftProductId: p.bgt }), '不能送别家店的酒')
  fail(await create(A, { ...nine, days: [8] }), '没有星期八')
  fail(await create(A, { ...nine, startTime: '19:00' }), '时段要成对填')
  fail(await create(A, { ...nine, startTime: '19:00', endTime: '19:00' }), '开始和结束不能一样')
  fail(await create(A, { ...nine, startTime: '25:00', endTime: '26:00' }), '没有 25 点')
  assert.equal((await list(A)).length, 0, '上面那些都没存进去')

  promo.happy = ok(await create(A, { name: '欢乐时光', type: 1, rate: 80, categoryIds: [c.sign] }), '招牌 8 折')
  promo.nine = ok(await create(A, nine), '整单 9 折')
  promo.full = ok(await create(A, { name: '满 300 减 30', type: 2, threshold: 30000, reduce: 3000 }), '满减')
  promo.gift = ok(await create(A, { name: '生日赠饮', type: 3, giftProductId: p.gt }), '送金汤力')
  // 两条带时段的：一条现在不在时段里，一条现在正在时段里（跨不跨半夜都算得对）
  const later = [clock(2), clock(3)]
  const around = [clock(-1), clock(1)]
  promo.later = ok(await create(A, { name: '晚点才有', type: 1, rate: 50, startTime: later[0], endTime: later[1] }), '两小时后才开始')
  promo.now = ok(await create(A, { name: '现在正好', type: 1, rate: 70, days: [7, 1, 2, 3, 4, 5, 6], startTime: around[0], endTime: around[1] }), '现在在时段里')
  fail(await create(A, nine), '不能重名')
  let all = await list(A)
  assert.deepEqual(all.map((x) => [x.name, x.ruleText, x.timeText, x.scopeText, x.enabled, x.monthCount, x.monthAmount]), [
    ['欢乐时光', '8 折', '不限', '招牌', true, 0, 0],
    ['熟客 9 折', '9 折', '不限', '整单', true, 0, 0],
    ['满 300 减 30', '满 300 减 30', '不限', '', true, 0, 0],
    ['生日赠饮', '送金汤力 1 杯', '不限', '', true, 0, 0],
    ['晚点才有', '5 折', `每天 ${later[0]}–${later[1]}`, '整单', true, 0, 0],
    ['现在正好', '7 折', `每天 ${around[0]}–${around[1]}`, '整单', true, 0, 0]
  ])
  assert.deepEqual(all.find((x) => x.name === '现在正好').days, [], '七天全选就是每天')
  // 改：换成 8.8 折、只有周五周六，再改回来
  ok(await post(A, '/bar/promo/update', { id: promo.nine, name: '熟客 9 折', type: 1, rate: 88, days: [6, 5] }), '改')
  all = await list(A)
  assert.deepEqual([all[1].ruleText, all[1].timeText, all[1].days], ['8.8 折', '周五、周六', [5, 6]])
  ok(await post(A, '/bar/promo/update', { id: promo.nine, ...nine, days: [] }), '改回来')
  fail(await post(zhou, '/bar/promo/update', { id: promo.nine, ...nine }), '员工不能改')
  fail(await post(A, '/bar/promo/update', { id: promo.nine, ...nine, name: '欢乐时光' }), '改成重名的不行')
  // 结账时能选的：启用着的都列出来（时段不看现在：过了时段照样能点，只给时段里下单的那几轮打折）。不带单号没有状态
  let usable = ok(await get(jie, '/bar/promo/usable'), '员工取能用的优惠')
  assert.deepEqual(usable.map((x) => [x.name, x.state ?? null]), [['欢乐时光', null], ['熟客 9 折', null], ['满 300 减 30', null], ['生日赠饮', null], ['晚点才有', null], ['现在正好', null]])
  fail(await post(zhou, '/bar/promo/enable', { id: promo.now, enabled: false }), '员工不能停用')
  ok(await post(A, '/bar/promo/enable', { id: promo.now, enabled: false }), '停用')
  usable = ok(await get(jie, '/bar/promo/usable'), '员工取能用的优惠')
  assert.ok(!usable.some((x) => x.name === '现在正好'), '停用的不在里面')
})

test('打折：没有折扣权限的店员也能用预设优惠；可以换、可以取消；时段里没点过酒、停用的用不了', async () => {
  // 2 杯金汤力（招牌）、1 份薯条（小食），合计 174
  t.o1 = await orderOn(t.a1, [[p.gt, 2], [p.fries, 1]])
  fail(await post(jie, '/bar/pay/discount', { orderId: t.o1, discountRate: 90, reduceAmount: 0 }), '阿杰的岗位不能手动打折')
  ok(await apply(jie, t.o1, promo.nine), '但是能用店主建好的 9 折')
  // 9 折让的 17.40 记在预设优惠上，手动折扣还是"不打折"
  assert.deepEqual(await state(t.o1), [17400, 100, 0, 1740, 15660, '熟客 9 折'])
  fail(await apply(jie, t.o1, promo.full), '174 不满 300，用不了满减')
  assert.deepEqual(await state(t.o1), [17400, 100, 0, 1740, 15660, '熟客 9 折'], '没用上的不影响原来的')
  // 换成只对招牌打 8 折：金汤力 136 打 8 折少收 27.2，薯条照原价
  ok(await apply(jie, t.o1, promo.happy), '换一条')
  assert.deepEqual(await state(t.o1), [17400, 100, 0, 2720, 14680, '欢乐时光'])
  ok(await post(jie, '/bar/promo/remove', { orderId: t.o1 }), '取消')
  assert.deepEqual(await state(t.o1), [17400, 100, 0, 0, 17400, null])
  ok(await post(jie, '/bar/promo/remove', { orderId: t.o1 }), '没用优惠时点取消也没事')
  // 两小时后才开始的那条：单上的酒都是刚点的，不在它的时段里
  const r = await apply(jie, t.o1, promo.later)
  assert.equal(r.code, PROMO_NOT_QUALIFIED, `时段里没点过酒的用不了：${r.code} ${r.msg}`)
  assert.match(r.msg, /^没有 \d\d:\d\d–\d\d:\d\d 点的酒$/)
  fail(await apply(jie, t.o1, promo.now), '停用的用不了')
  fail(await apply(jie, t.o1, 99999999), '没有这条优惠')
  assert.deepEqual(await state(t.o1), [17400, 100, 0, 0, 17400, null])
})

test('用上之后单上的东西变了：自动按新的合计重算；不够条件了还挂着、让 0 元；手动打折要先确认，确认了把预设优惠换掉', async () => {
  ok(await apply(jie, t.o1, promo.happy), '招牌 8 折')
  // 加 1 杯尼格罗尼（招牌）：招牌一共 214，少收 42.8
  await place(t.o1, p.negroni, 1)
  assert.deepEqual(await state(t.o1), [25200, 100, 0, 4280, 20920, '欢乐时光'])
  // 退 1 杯金汤力：招牌剩 146，少收 29.2
  const gt = (await items(t.o1)).find((i) => i.productId === p.gt)
  ok(await post(zhou, '/bar/order/void-item', { itemId: gt.id, quantity: 1, reason: '点错了' }), '退一杯')
  assert.deepEqual(await state(t.o1), [18400, 100, 0, 2920, 15480, '欢乐时光'])
  // 换满减：再加 2 杯金汤力凑到 320
  ok(await post(jie, '/bar/promo/remove', { orderId: t.o1 }), '取消')
  await place(t.o1, p.gt, 2)
  ok(await apply(jie, t.o1, promo.full), '满 300 减 30')
  assert.deepEqual(await state(t.o1), [32000, 100, 0, 3000, 29000, '满 300 减 30'])
  // 退到不满 300：满减还挂着、让 0 元（252 不到"门槛 − 减额"270，封顶也不减）
  const gt2 = (await items(t.o1)).filter((i) => i.productId === p.gt).pop()
  ok(await post(zhou, '/bar/order/void-item', { itemId: gt2.id, quantity: 1, reason: '不要了' }), '再退一杯')
  assert.deepEqual(await state(t.o1), [25200, 100, 0, 0, 25200, '满 300 减 30'])
  // 打折满减之间直接换：整单 9 折，加了单还是 9 折
  ok(await apply(jie, t.o1, promo.nine), '整单 9 折')
  await place(t.o1, p.fries, 1)
  assert.deepEqual(await state(t.o1), [29000, 100, 0, 2900, 26100, '熟客 9 折'])
  // 店主手动改成 9.5 折：先报要替换，确认了才把预设优惠换掉
  const r = await post(A, '/bar/pay/discount', { orderId: t.o1, discountRate: 95, reduceAmount: 0 })
  assert.equal(r.code, PAY_REPLACES_PROMO, `用着预设优惠时改手动折扣要先确认：${r.code} ${r.msg}`)
  assert.deepEqual(await state(t.o1), [29000, 100, 0, 2900, 26100, '熟客 9 折'], '没确认就没换')
  ok(await post(A, '/bar/pay/discount', { orderId: t.o1, discountRate: 95, reduceAmount: 0, confirmReplace: true }), '店主确认换成手动 9.5 折')
  assert.deepEqual(await state(t.o1), [29000, 95, 0, 0, 27550, null])
})

test('送一杯指定的酒：要先点在单上；一张单只能用一条优惠；六个人同时点只送出一杯', async () => {
  t.o2 = await orderOn(t.a2, [[p.negroni, 1]])
  fail(await apply(jie, t.o2, promo.gift), '单上没有金汤力，送不了')
  await place(t.o2, p.gt, 2)
  ok(await apply(jie, t.o2, promo.gift), '阿杰的岗位不能手动赠送，但能用店主建好的赠饮')
  const gt = (await items(t.o2)).find((i) => i.productId === p.gt)
  assert.deepEqual([gt.quantity, gt.giftQuantity], [2, 1], '两杯里送了一杯')
  assert.deepEqual(await state(t.o2), [14600, 100, 0, 0, 14600, null], '送的那杯不收钱，不占单上的优惠位置')
  fail(await apply(jie, t.o2, promo.gift), '送过了，不能再送')
  fail(await apply(jie, t.o2, promo.nine), '送过酒的单也不能再打折')
  // 反过来：打过折的单不能再送
  t.o3 = await orderOn(t.a3, [[p.gt, 1]])
  ok(await apply(jie, t.o3, promo.nine), '9 折')
  fail(await apply(jie, t.o3, promo.gift), '打过折的单不能再送')
  assert.deepEqual(await state(t.o3), [6800, 100, 0, 680, 6120, '熟客 9 折'])
  // 六个人同时点同一条赠饮
  t.o4 = await orderOn(t.a4, [[p.gt, 3]])
  const results = await Promise.all(Array.from({ length: 6 }, () => apply(jie, t.o4, promo.gift)))
  assert.equal(results.filter((r) => r.code === 0).length, 1)
  assert.equal((await items(t.o4))[0].giftQuantity, 1, '只送出一杯')
})

test('收过钱的单，打折和满减不能再用、再换、再取消', async () => {
  t.o5 = await orderOn(t.a5, [[p.gt, 2]])
  ok(await apply(jie, t.o5, promo.nine), '9 折')
  ok(await post(jie, '/bar/pay/pay', { orderId: t.o5, method: 3, amount: 5000 }), '先收现金 50')
  fail(await apply(jie, t.o5, promo.happy), '收过钱了不能换')
  fail(await post(jie, '/bar/promo/remove', { orderId: t.o5 }), '也不能取消')
  assert.deepEqual(await state(t.o5), [13600, 100, 0, 1360, 12240, '熟客 9 折'])
  ok(await post(jie, '/bar/pay/pay', { orderId: t.o5, method: 3, amount: 7240 }), '收齐')
  assert.equal((await info(t.o5)).status, 1)
  fail(await apply(jie, t.o5, promo.happy), '结清的单更不能动')
})

test('用了多少次、让了多少钱：打折和满减等结清才算，送酒当场就算', async () => {
  ok(await post(jie, '/bar/pay/pay', { orderId: t.o3, method: 3, amount: 6120 }), '第三桌结清')
  const all = await list(A)
  const usage = Object.fromEntries(all.map((x) => [x.name, [x.monthCount, x.monthAmount]]))
  // 9 折结清了两张：136 让 13.6，68 让 6.8。第一桌用过 9 折但后来被手动打折顶掉了，又没结，不算
  assert.deepEqual(usage['熟客 9 折'], [2, 2040])
  assert.deepEqual(usage['生日赠饮'], [2, 13600], '两张单各送出一杯 68 的')
  assert.deepEqual([usage['欢乐时光'], usage['满 300 减 30']], [[0, 0], [0, 0]])
  // 删掉一条：列表里没了，也用不了了
  fail(await post(zhou, '/bar/promo/delete', { id: promo.later }), '员工不能删')
  ok(await post(A, '/bar/promo/delete', { id: promo.later }), '店主删')
  fail(await post(A, '/bar/promo/delete', { id: promo.later }), '删过的不能再删')
  assert.equal((await list(A)).length, 5)
})

test('别家店碰不到；关掉模块用不了，再开回来优惠还在', async () => {
  await setModules(ctx.root, B, ['promo'])
  assert.equal((await list(B)).length, 0, 'B 店看不到 A 店的优惠')
  fail(await post(B, '/bar/promo/delete', { id: promo.nine }), 'B 店删不了 A 店的优惠')
  fail(await post(B, '/bar/promo/enable', { id: promo.nine, enabled: false }), 'B 店停不了 A 店的优惠')
  fail(await apply(B, t.o1, promo.nine), 'B 店碰不到 A 店的单')
  await setModules(ctx.root, A, ['promo'], false)
  fail(await apply(jie, t.o2, promo.nine), '关了就用不了')
  fail(await get(jie, '/bar/promo/usable'), '关了就看不了')
  assert.deepEqual(await state(t.o1), [29000, 95, 0, 0, 27550, null], '结账这些核心照常用')
  await setModules(ctx.root, A, ['promo'])
  assert.equal((await list(A)).length, 5, '再开回来，优惠还在')
})
