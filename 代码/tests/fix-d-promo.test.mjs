// 整改 D 的测试：预设优惠（WP-D3）。
// 规矩（见 BarPromoService 开头）：
// - 打折、满减能限定范围（分类、某一款酒），只看单点的酒，不碰团购套餐；按每样酒算让多少，记在每样酒上（promoOff）。
// - 满减不够门槛了封顶：应收最多是"门槛 − 减额"，退了酒应收只会变少；用上以后不自动去掉，加回门槛以上自动又减满。
// - 用的那一刻存一份样子（含能用的岗位），老板之后改了、删了都不影响这张单。
// - 酒单上删掉的分类、酒款：读的时候标"已删除"，保存时只去掉原来就有的并说一声；全删光了存不进；送的酒删了存不进、用不了。
// - 结账页每一条带在这张单上的样子（on、gifted、ok、no、blocked）；打折满减之间直接换；送酒和打折满减互斥。
// - 别人用的优惠：店主、本人、岗位能用这一条的人能取消、换掉；按存下的岗位查，删了优惠、关了模块照样查。
// - 用了几次、让了多少：打折满减按结清记录（反结账冲掉、让 0 元的不算），送酒按赠送记录（送了又退的钱冲掉、次数不减）。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, addPosition, setModules, addGroupon, payGroupon, setBatchTime, bizToday, sql, rid } from './lib.mjs'

let ctx, A, B
let tables = []
const s = {}
const pos = {}
const p = {}
const c = {}
const g = {}
const promo = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const PROMO_INVALID = 1100015001
const PROMO_DISABLED = 1100015004
const PROMO_NOT_QUALIFIED = 1100015006
const PROMO_ONE_PER_ORDER = 1100015007
const PROMO_REPLACES_MANUAL = 1100015040
const PROMO_REMOVE_DENIED = 1100015041
const PROMO_SCOPE_EMPTY = 1100015042
const PROMO_GIFT_PRODUCT_GONE = 1100015043
const PAY_DISCOUNT_NOT_YOURS = 1100005041
const CASH = 3

const L = (productId, quantity = 1) => ({ productId, quantity })
const open = async (who = A) => ok(await post(who, '/bar/order/open', { tableId: tables.shift(), guests: 2 }), '开台')
// 点一轮，回这一轮的编号
const place = async (who, orderId, items) => ok(await post(who, '/bar/order/place', { orderId, items }), '点单')
const info = async (orderId) => ok(await get(A, '/bar/pay/info', { orderId }), '取账')
const money = async (orderId) => { const i = await info(orderId); return [i.total, i.promoOff, i.payable, i.promoName] }
const rows = async (orderId) => ok(await get(A, '/bar/order/get', { id: orderId }), '取订单').batches.flatMap((b) => b.items)
const create = async (body) => ok(await post(A, '/bar/promo/create', body), '建优惠 ' + body.name)
const update = (body) => post(A, '/bar/promo/update', body)
const apply = (who, orderId, promoId, confirmReplace) => post(who, '/bar/promo/apply', { orderId, promoId, confirmReplace })
const remove = (who, orderId) => post(who, '/bar/promo/remove', { orderId })
const list = async () => ok(await get(A, '/bar/promo/list'), '取优惠')
const find = async (name) => (await list()).find((x) => x.name === name)
const usable = async (who, orderId) => ok(await get(who, '/bar/promo/usable', { orderId }), '取能用的优惠')
const view = async (who, orderId) => Object.fromEntries((await usable(who, orderId)).map((x) => [x.id, x]))
const st = (x) => x && [x.state, x.off ?? null, x.hint ?? null]
const voidItem = (who, itemId, quantity = 1, part) =>
  post(who, '/bar/order/void-item', { itemId, quantity, reason: '不要了', part, requestId: rid() })
const pay = (who, orderId, amount) => post(who, '/bar/pay/pay', { orderId, method: CASH, amount, requestId: rid() })
const charged = (i) => i.quantity - i.voidQuantity - i.giftQuantity

before(async () => {
  ctx = await createShops(['A', 'B'], '预设优惠测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['promo'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 30, seats: 4 }), '建桌台')
  c.sign = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  c.craft = ok(await post(A, '/bar/category/create', { name: '精酿' }), '建分类')
  c.snack = ok(await post(A, '/bar/category/create', { name: '小食' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: c.sign, name: '金汤力', price: 6800 }), '建商品')
  p.negroni = ok(await post(A, '/bar/product/create', { categoryId: c.sign, name: '尼格罗尼', price: 7800 }), '建商品')
  p.ipa = ok(await post(A, '/bar/product/create', { categoryId: c.craft, name: '精酿 IPA', price: 4500 }), '建商品')
  p.fries = ok(await post(A, '/bar/product/create', { categoryId: c.snack, name: '薯条', price: 3800 }), '建商品')
  p.nuts = ok(await post(A, '/bar/product/create', { categoryId: c.snack, name: '坚果', price: 2000 }), '建商品')
  p.lemon = ok(await post(A, '/bar/product/create', { categoryId: c.snack, name: '柠檬水', price: 1800 }), '建商品')
  c.b = ok(await post(B, '/bar/category/create', { name: '招牌' }), 'B 店建分类')
  g.duo = await addGroupon(A, { platform: 1, type: 1, name: '双人特调', price: 9900, contents: [{ qty: 1, productIds: [p.gt] }, { qty: 1, productIds: [p.negroni] }] })
  // 店长能退单赠送、最多 7 折；调酒师能退单、最多 9 折；服务员什么都没开。岗位先建好，后面建的优惠不传岗位就是三个岗位都能用
  pos.lead = await addPosition(A, '店长', { canVoid: true, canGift: true, discountFloor: 70 })
  pos.bar = await addPosition(A, '调酒师', { canVoid: true, discountFloor: 90 })
  pos.waiter = await addPosition(A, '服务员', {})
  s.lead = await addStaff(A, '老王', {}, pos.lead)
  s.zhou = await addStaff(A, '小周', {}, pos.bar)
  s.jie = await addStaff(A, '阿杰', {}, pos.waiter)
})
after(async () => { await ctx.cleanup() })

test('① 限定某一款酒："只有金汤力 8 折"；满减限范围"精酿满 200 减 20"按范围里的合计；有套餐的单不碰套餐', async () => {
  promo.gt8 = await create({ name: '金汤力 8 折', type: 1, rate: 80, productIds: [p.gt] })
  const o1 = await open()
  await place(A, o1, [L(p.gt), L(p.negroni), L(p.fries)])
  ok(await apply(A, o1, promo.gt8), '用金汤力 8 折')
  assert.deepEqual(await money(o1), [18400, 1360, 17040, '金汤力 8 折'])
  const r1 = await rows(o1)
  assert.deepEqual([p.gt, p.negroni, p.fries].map((id) => r1.find((i) => i.productId === id).promoOff), [1360, 0, 0], '只有金汤力让钱')
  const f = await find('金汤力 8 折')
  assert.deepEqual([f.categoryIds, f.productIds, f.scopeText, f.removedText], [[], [p.gt], '金汤力', null])

  promo.craft = await create({ name: '精酿满 200 减 20', type: 2, threshold: 20000, reduce: 2000, categoryIds: [c.craft] })
  const o2 = await open()
  await place(A, o2, [L(p.ipa, 4), L(p.gt)])
  const r = await apply(A, o2, promo.craft)
  failWith(r, PROMO_NOT_QUALIFIED, '合计 248，可精酿只有 180')
  assert.equal(r.msg, '还差 ¥20 才满 200')
  await place(A, o2, [L(p.ipa)])
  ok(await apply(A, o2, promo.craft), '精酿 225 够了')
  assert.deepEqual(await money(o2), [29300, 2000, 27300, '精酿满 200 减 20'])
  const r2 = await rows(o2)
  assert.deepEqual(r2.filter((i) => i.productId === p.ipa).map((i) => i.promoOff), [1600, 400], '减的 20 只摊在精酿上')
  assert.equal(r2.find((i) => i.productId === p.gt).promoOff, 0)
  assert.equal((await find('精酿满 200 减 20')).scopeText, '精酿', '限了范围的满减也写范围')

  // 有套餐的单：只打单点的那杯金汤力，套餐那一行和套餐里的杯（里面也有金汤力）一律不碰
  const o3 = await open()
  await place(A, o3, [{ grouponId: g.duo, quantity: 1 }, L(p.gt)])
  ok(await apply(A, o3, promo.gt8), '金汤力 8 折')
  const r3 = await rows(o3)
  assert.deepEqual(r3.filter((i) => i.kind !== 0).map((i) => i.promoOff), [0, 0, 0], '套餐那一行、套餐里的两杯都是 0')
  assert.equal(r3.find((i) => i.kind === 0).promoOff, 1360)
  assert.deepEqual(await money(o3), [16700, 1360, 15340, '金汤力 8 折'])
  // 只有套餐的单：整单打折也没有可打的
  promo.nine = await create({ name: '熟客 9 折', type: 1, rate: 90 })
  const o4 = await open()
  await place(A, o4, [{ grouponId: g.duo, quantity: 1 }])
  const r4 = await apply(A, o4, promo.nine)
  failWith(r4, PROMO_NOT_QUALIFIED, '只有套餐')
  assert.equal(r4.msg, '团购套餐不参加优惠')
})

test('② 满减不够门槛了封顶：退了酒应收只会变少；收过一部分钱再退也一样；用上以后不自动去掉，加回门槛以上又减满', async () => {
  promo.full = await create({ name: '满 300 减 30', type: 2, threshold: 30000, reduce: 3000 })
  // 金汤力 4 杯 272、坚果 20、柠檬水 18：合计 310，应收 280
  const o = await open()
  await place(A, o, [L(p.gt, 4), L(p.nuts), L(p.lemon)])
  ok(await apply(A, o, promo.full), '满 300 减 30')
  assert.deepEqual(await money(o), [31000, 3000, 28000, '满 300 减 30'])
  ok(await pay(A, o, 5000), '先收 50 现金')
  const item = async (productId) => (await rows(o)).find((i) => i.productId === productId && charged(i) > 0)
  // 退一份坚果 20：合计 290 不满 300，应收封顶在 270（还减 20），不会变成 290
  ok(await voidItem(A, (await item(p.nuts)).id), '退坚果')
  assert.deepEqual(await money(o), [29000, 2000, 27000, '满 300 减 30'])
  // 再退一杯金汤力 68：合计 222，不减，应收 222；优惠照样挂着，结账页写还差多少
  ok(await voidItem(A, (await item(p.gt)).id), '退一杯金汤力')
  assert.deepEqual(await money(o), [22200, 0, 22200, '满 300 减 30'])
  const on = (await view(A, o))[promo.full]
  assert.deepEqual([...st(on), on.canTouch], ['on', 0, '还差 ¥78 才满 300', true])
  // 加两杯金汤力：合计 358，又减满 30
  await place(A, o, [L(p.gt, 2)])
  assert.deepEqual(await money(o), [35800, 3000, 32800, '满 300 减 30'])
  // 一杯一杯往下退：应收从来不变多
  let last = 32800
  const seen = []
  for (const productId of [p.lemon, p.gt, p.gt, p.gt]) {
    ok(await voidItem(A, (await item(productId)).id), '退一杯')
    const [, , payable] = await money(o)
    assert.ok(payable <= last, `退了酒应收不该变多：${last} → ${payable}`)
    seen.push(payable)
    last = payable
  }
  assert.deepEqual(seen, [31000, 27000, 20400, 13600], '340 减 30；272 封顶 270；204、136 不减')
})

test('③ 用的那一刻存一份样子：老板改了、删了这条，正在用的单照旧按原样算、名字照旧；存进去读回来一个字不差', async () => {
  promo.snap = await create({ name: '熟客专享', type: 1, rate: 90, categoryIds: [c.sign], productIds: [p.fries] })
  const o = await open()
  await place(A, o, [L(p.gt, 2), L(p.nuts)])
  ok(await apply(A, o, promo.snap), '用熟客专享')
  // 招牌 136 打 9 折，坚果不在范围里
  assert.deepEqual(await money(o), [15600, 1360, 14240, '熟客专享'])
  const scope = [{ kind: 1, id: c.sign, name: '招牌' }, { kind: 2, id: p.fries, name: '薯条' }]
  const tenant = Number(A.tenantId)
  assert.deepEqual(JSON.parse(sql(`select scope from bar_promo where id = ${Number(promo.snap)} and tenant_id = ${tenant}`)[0]), scope,
    '优惠的范围存进去、读回来一样')
  const rule = JSON.parse(sql(`select promo_rule from bar_order where id = ${Number(o)} and tenant_id = ${tenant}`)[0])
  const sorted = (ids) => [...ids].sort((a, b) => a - b)
  assert.deepEqual([rule.type, rule.rate, rule.scope, sorted(rule.positionIds)], [1, 90, scope, sorted([pos.lead, pos.bar, pos.waiter])],
    '单上存的样子带范围和能用的岗位')
  // 老板改成 8 折、改名、只给金汤力：这张单加单时照旧按 9 折、原来的范围算，名字照旧
  ok(await update({ id: promo.snap, name: '熟客新版', type: 1, rate: 80, productIds: [p.gt] }), '改优惠')
  await place(A, o, [L(p.fries)])
  // 招牌 136 + 薯条 38 打 9 折：17.40
  assert.deepEqual(await money(o), [19400, 1740, 17660, '熟客专享'])
  // 删了这条：退一杯金汤力，照旧按原样算
  ok(await post(A, '/bar/promo/delete', { id: promo.snap }), '删优惠')
  ok(await voidItem(A, (await rows(o)).find((i) => i.productId === p.gt).id), '退一杯金汤力')
  // 招牌 68 + 薯条 38 打 9 折：10.60
  assert.deepEqual(await money(o), [12600, 1060, 11540, '熟客专享'])
  // 结账页上照样列着它，按存下的样子写
  const on = (await view(A, o))[promo.snap]
  assert.deepEqual([on.state, on.name, on.ruleText, on.scopeText, on.off], ['on', '熟客专享', '9 折', '招牌、薯条', 1060])
})

test('④ 酒单上删掉的分类、酒款：列表上标已删除；保存时只去掉原来就有的、回给页面；全删光了存不进；别家店的照旧存不进；送的酒删了存不进、用不了', async () => {
  const season = ok(await post(A, '/bar/category/create', { name: '季节' }), '建一个空分类')
  const special = ok(await post(A, '/bar/product/create', { categoryId: c.sign, name: '季节特调', price: 8800 }), '建商品')
  const id = await create({ name: '季节 8 折', type: 1, rate: 80, categoryIds: [season], productIds: [p.gt, special] })
  ok(await call('DELETE', '/bar/category/delete', { ...A, query: { id: season } }), '删分类')
  ok(await call('DELETE', '/bar/product/delete', { ...A, query: { id: special } }), '删酒')
  let f = await find('季节 8 折')
  assert.deepEqual([f.categoryIds, f.productIds, f.scopeText, f.removedText],
    [[season], [p.gt, special], '季节（已删除）、金汤力、季节特调（已删除）', '季节、季节特调已删除'])
  assert.deepEqual(f.scope.map((x) => x.name), ['季节', '金汤力', '季节特调'], '删掉的那几项叫什么，用保存时的名字')
  // 原样存一遍：删掉的两项自动去掉，回给页面说一声
  const saved = ok(await update({ id, name: '季节 8 折', type: 1, rate: 80, categoryIds: [season], productIds: [p.gt, special] }), '原样保存')
  assert.deepEqual(saved.dropped, ['季节', '季节特调'])
  f = await find('季节 8 折')
  assert.deepEqual([f.categoryIds, f.productIds, f.scopeText, f.removedText], [[], [p.gt], '金汤力', null])
  // 新传一个别家店的分类、一个查不到的酒：照旧存不进
  failWith(await update({ id, name: '季节 8 折', type: 1, rate: 80, categoryIds: [c.b], productIds: [p.gt] }), PROMO_INVALID, '别家店的分类')
  failWith(await update({ id, name: '季节 8 折', type: 1, rate: 80, productIds: [p.gt, 99999999] }), PROMO_INVALID, '查不到的酒')
  failWith(await post(A, '/bar/promo/create', { name: '串店', type: 2, threshold: 10000, reduce: 1000, categoryIds: [c.b] }), PROMO_INVALID, '新建时用别家店的分类')
  // 范围里只剩删掉的：存不进，不会悄悄变成整单；拿掉以后能改成整单
  const limited = ok(await post(A, '/bar/category/create', { name: '限定' }), '建分类')
  const only = await create({ name: '限定 9 折', type: 1, rate: 90, categoryIds: [limited] })
  ok(await call('DELETE', '/bar/category/delete', { ...A, query: { id: limited } }), '删分类')
  failWith(await update({ id: only, name: '限定 9 折', type: 1, rate: 90, categoryIds: [limited] }), PROMO_SCOPE_EMPTY, '全删光了')
  assert.deepEqual((await find('限定 9 折')).categoryIds, [limited], '没存进去，原来的不变')
  ok(await update({ id: only, name: '限定 9 折', type: 1, rate: 90 }), '拿掉删掉的那项，改成整单')
  assert.equal((await find('限定 9 折')).scopeText, '整单')
  // 送的那款酒删了：列表上写已删除；存不进；单上点过的照样送不了
  const chef = ok(await post(A, '/bar/product/create', { categoryId: c.sign, name: '店长特调', price: 9800 }), '建商品')
  const gift = await create({ name: '送特调', type: 3, giftProductId: chef })
  const o = await open()
  await place(A, o, [L(chef)])
  ok(await call('DELETE', '/bar/product/delete', { ...A, query: { id: chef } }), '删酒')
  assert.equal((await find('送特调')).removedText, '店长特调已删除')
  failWith(await update({ id: gift, name: '送特调', type: 3, giftProductId: chef }), PROMO_GIFT_PRODUCT_GONE, '送的酒删了')
  failWith(await apply(A, o, gift), PROMO_GIFT_PRODUCT_GONE, '用不了')
  assert.equal((await view(A, o))[gift].hint, '要送的酒已删除')
})

test('⑤ 满减的减额等于门槛存不进；新建时选停用，结账页上没有', async () => {
  failWith(await post(A, '/bar/promo/create', { name: '满百免百', type: 2, threshold: 10000, reduce: 10000 }), PROMO_INVALID, '减额等于门槛')
  ok(await post(A, '/bar/promo/create', { name: '满百减 99.99', type: 2, threshold: 10000, reduce: 9999 }), '比门槛少一分能存')
  const later = await create({ name: '先建好', type: 1, rate: 85, enabled: false })
  assert.equal((await find('先建好')).enabled, false, '新建时选了停用')
  assert.equal((await find('满百减 99.99')).enabled, true, '不填是启用')
  assert.ok(!ok(await get(s.jie, '/bar/promo/usable'), '取能用的').some((x) => x.id === later), '停用的不在结账页上')
  const o = await open()
  await place(A, o, [L(p.gt)])
  failWith(await apply(A, o, later), PROMO_DISABLED, '停用的用不了')
})

test('⑥ 结账页每一条的样子：能用、差多少、范围里没酒、时段里没酒、用着、已送、送酒和打折互斥；打折之间直接换；用着一条我的岗位不能用的也列着', async () => {
  promo.owner = await create({ name: '店主 7 折', type: 1, rate: 70, positionIds: [] })
  promo.evening = await create({ name: '晚场 8 折', type: 1, rate: 80, categoryIds: [c.sign], startTime: '19:00', endTime: '21:00' })
  promo.bday = await create({ name: '生日赠饮', type: 3, giftProductId: p.gt })
  // 阿杰开台，22:30 点了金汤力 2 杯、薯条 1 份：合计 174
  const o = await open(s.jie)
  setBatchTime(A, await place(s.jie, o, [L(p.gt, 2), L(p.fries)]), `${bizToday()} 22:30`)
  let v = await view(s.jie, o)
  assert.deepEqual(st(v[promo.nine]), ['ok', 1740, null], '整单 9 折：用上让 17.40')
  assert.deepEqual(st(v[promo.gt8]), ['ok', 2720, null], '金汤力 8 折：用上让 27.20')
  assert.deepEqual(st(v[promo.full]), ['no', null, '还差 ¥126 才满 300'], '满减差多少')
  assert.deepEqual(st(v[promo.craft]), ['no', null, '没有精酿'], '范围里没酒')
  assert.deepEqual(st(v[promo.evening]), ['no', null, '没有 19:00–21:00 点的招牌'], '时段里没酒')
  assert.deepEqual(st(v[promo.bday]), ['ok', 6800, null], '送一杯金汤力')
  assert.equal(v[promo.owner], undefined, '阿杰的岗位不能用"店主 7 折"，不列')
  assert.deepEqual([v[promo.evening].timeText, v[promo.evening].scopeText, v[promo.evening].ruleText], ['每天 19:00–21:00', '招牌', '8 折'])
  // 阿杰用熟客 9 折：它亮着、他能取消；送酒的就不能用了；别的打折能直接换
  ok(await apply(s.jie, o, promo.nine), '阿杰用熟客 9 折')
  v = await view(s.jie, o)
  assert.deepEqual([...st(v[promo.nine]), v[promo.nine].canTouch], ['on', 1740, null, true])
  assert.deepEqual(st(v[promo.bday]), ['blocked', null, '已用「熟客 9 折」'])
  assert.deepEqual(st(v[promo.gt8]), ['ok', 2720, null], '打折之间能直接换')
  // 店主直接换成"店主 7 折"：阿杰的结账页上照样列着它，可他动不了
  ok(await apply(A, o, promo.owner), '店主直接换')
  v = await view(s.jie, o)
  assert.deepEqual([...st(v[promo.owner]), v[promo.owner].canTouch], ['on', 5220, null, false])
  assert.equal(v[promo.nine].state, 'ok')
  failWith(await remove(s.jie, o), PROMO_REMOVE_DENIED, '阿杰取消不了')
  failWith(await apply(s.jie, o, promo.nine), PROMO_REMOVE_DENIED, '阿杰也换不掉')
  assert.deepEqual(await money(o), [17400, 5220, 12180, '店主 7 折'])
  // 送过酒的单：那一条写已送，打折满减都不能用，也不能再送
  const o2 = await open(s.jie)
  await place(s.jie, o2, [L(p.gt)])
  ok(await apply(s.jie, o2, promo.bday), '阿杰用生日赠饮')
  v = await view(s.jie, o2)
  assert.deepEqual(st(v[promo.bday]), ['gifted', 6800, null])
  assert.deepEqual(st(v[promo.nine]), ['blocked', null, '已用「生日赠饮」'])
  failWith(await apply(s.jie, o2, promo.nine), PROMO_ONE_PER_ORDER, '送过酒的单不能再打折')
  failWith(await apply(s.jie, o2, promo.bday), PROMO_ONE_PER_ORDER, '也不能再送')
})

test('⑦ 取消、换掉别人用的优惠：本人、店主、岗位能用这一条的人能，别人不能；删了这条、关了模块，照样按存下的岗位查', async () => {
  promo.lead85 = await create({ name: '店长 85 折', type: 1, rate: 85, positionIds: [pos.lead, pos.bar] })
  // 小周用的：阿杰（岗位不在里面）取消不了、也换不掉；老王（岗位在里面）能取消
  const o1 = await open(s.zhou)
  await place(s.zhou, o1, [L(p.gt)])
  ok(await apply(s.zhou, o1, promo.lead85), '小周用')
  const denied = await remove(s.jie, o1)
  failWith(denied, PROMO_REMOVE_DENIED, '阿杰取消')
  assert.equal(denied.msg, '小周用的优惠 · 需相应权限')
  failWith(await apply(s.jie, o1, promo.nine), PROMO_REMOVE_DENIED, '阿杰换成熟客 9 折')
  ok(await remove(s.lead, o1), '老王能取消')
  // 本人、店主能
  ok(await apply(s.zhou, o1, promo.lead85), '小周再用')
  ok(await remove(s.zhou, o1), '小周自己能取消')
  ok(await apply(s.zhou, o1, promo.lead85), '小周再用')
  ok(await apply(A, o1, promo.nine), '店主能直接换成熟客 9 折')
  assert.deepEqual(await money(o1), [6800, 680, 6120, '熟客 9 折'])
  // 删了这条：照样按用的时候存下的岗位查
  const o2 = await open(s.zhou)
  await place(s.zhou, o2, [L(p.gt)])
  ok(await apply(s.zhou, o2, promo.lead85), '小周用')
  ok(await post(A, '/bar/promo/delete', { id: promo.lead85 }), '删了这条')
  failWith(await remove(s.jie, o2), PROMO_REMOVE_DENIED, '阿杰照样取消不了')
  ok(await remove(s.lead, o2), '老王照样能取消')
  // 关了模块：拿手动折扣去换（核心那条路）照样按存下的岗位查
  promo.lead85b = await create({ name: '店长 85 折二', type: 1, rate: 85, positionIds: [pos.lead, pos.bar] })
  const o3 = await open(s.zhou)
  await place(s.zhou, o3, [L(p.gt)])
  ok(await apply(s.zhou, o3, promo.lead85b), '小周用')
  await setModules(ctx.root, A, ['promo'], false)
  const replace = (who) => post(who, '/bar/pay/discount', { orderId: o3, discountRate: 100, reduceAmount: 0, confirmReplace: true })
  failWith(await replace(s.jie), PROMO_REMOVE_DENIED, '阿杰拿"无"去换')
  assert.deepEqual(await money(o3), [6800, 1020, 5780, '店长 85 折二'], '没换成')
  ok(await replace(s.lead), '老王能拿"无"把它换掉')
  assert.deepEqual(await money(o3), [6800, 0, 6800, null])
  await setModules(ctx.root, A, ['promo'])
})

test('⑧ 用了几次、让了多少：今天、本周、本月；挂着让 0 元的不算；送了又退的次数不减、钱冲掉；反结账再结清只算一次', async () => {
  const u9 = await create({ name: '用量 9 折', type: 1, rate: 90 })
  const uFull = await create({ name: '用量满减', type: 2, threshold: 10000, reduce: 1000 })
  const uGift = await create({ name: '用量赠饮', type: 3, giftProductId: p.gt })
  // 9 折结清一张：136 让 13.60
  const o1 = await open()
  await place(A, o1, [L(p.gt, 2)])
  ok(await apply(A, o1, u9), '9 折')
  ok(await pay(A, o1, 12240), '收齐')
  // 满减挂着、退到让 0 元再结清：不算一次
  const o2 = await open()
  await place(A, o2, [L(p.gt), L(p.fries)])
  ok(await apply(A, o2, uFull), '满 100 减 10')
  ok(await voidItem(A, (await rows(o2)).find((i) => i.productId === p.fries).id), '退薯条')
  assert.deepEqual(await money(o2), [6800, 0, 6800, '用量满减'])
  ok(await pay(A, o2, 6800), '收齐')
  // 送了又退：次数不减、钱冲掉
  const o3 = await open()
  await place(A, o3, [L(p.gt, 2)])
  ok(await apply(A, o3, uGift), '送一杯')
  ok(await voidItem(A, (await rows(o3))[0].id, 1, 'gift'), '退掉送的那杯')
  // 反结账再结清：只算一次
  const o4 = await open()
  await place(A, o4, [L(p.gt)])
  ok(await apply(A, o4, u9), '9 折')
  ok(await pay(A, o4, 6120), '收齐')
  const usage = async (range) => ok(await get(A, '/bar/promo/usage', { range }), '取用量 ' + range)
  const lineOf = (u, id) => { const l = u.list.find((x) => x.promoId === id); return l && [l.name, l.ruleText, l.count, l.amount] }
  assert.deepEqual(lineOf(await usage('today'), u9), ['用量 9 折', '9 折', 2, 2040])
  ok(await post(A, '/bar/order/reopen', { orderId: o4 }), '反结账')
  assert.deepEqual(lineOf(await usage('today'), u9), ['用量 9 折', '9 折', 1, 1360], '反结账中那一次冲掉了')
  ok(await post(A, '/bar/pay/settle', { orderId: o4 }), '再结清')
  for (const range of ['today', 'week', 'month']) {
    const u = await usage(range)
    assert.deepEqual(lineOf(u, u9), ['用量 9 折', '9 折', 2, 2040], range + '：两张单，反结账再结清只算一次')
    assert.deepEqual(lineOf(u, uGift), ['用量赠饮', '送金汤力 1 杯', 1, 0], range + '：送了又退，次数不减、钱冲掉')
    assert.equal(lineOf(u, uFull), undefined, range + '：挂着让 0 元的不算')
    assert.deepEqual([u.count, u.amount], [u.list.reduce((x, l) => x + l.count, 0), u.list.reduce((x, l) => x + l.amount, 0)], '合计等于每一条加起来')
    const amounts = u.list.map((l) => l.amount)
    assert.deepEqual(amounts, [...amounts].sort((a, b) => b - a), '让得多的在前')
  }
  const month = Object.fromEntries((await list()).map((x) => [x.id, [x.monthCount, x.monthAmount]]))
  assert.deepEqual([month[u9], month[uFull], month[uGift]], [[2, 2040], [0, 0], [1, 0]], '优惠页的本月用量是同一个数')
  // 用量要能看营业数：服务员看不了
  assert.notEqual((await get(s.jie, '/bar/promo/usage', { range: 'today' })).code, 0, '阿杰看不了')
  failWith(await get(A, '/bar/promo/usage', { range: 'year' }), PROMO_INVALID, '只能是今天、本周、本月')
})

test('⑩ 单上有手动折扣时用预设优惠：先看别人给的能不能动，能动才报要替换（带换完的应收）；确认了才换，只记一条"互相换掉"', async () => {
  const o = await open()
  await place(A, o, [L(p.gt, 2)])
  ok(await post(s.lead, '/bar/pay/discount', { orderId: o, discountRate: 80, reduceAmount: 0 }), '老王打 8 折')
  // 小周最多 9 折，比老王（最多 7 折）浅：换不掉老王给的折扣，直接说是谁给的，不先问要不要换
  // （核对 D 第 2 轮：原来先出"替换老王的 8 折"，点了确认才被拦）
  const notYours = await apply(s.zhou, o, promo.nine)
  failWith(notYours, PAY_DISCOUNT_NOT_YOURS, '小周用熟客 9 折')
  assert.equal(notYours.msg, '老王给的折扣')
  failWith(await apply(s.zhou, o, promo.nine, true), PAY_DISCOUNT_NOT_YOURS, '带了确认也一样')
  assert.deepEqual(await money(o), [13600, 0, 10880, null], '没换成')
  // 老王自己换：先报要替换，写清换掉谁给的什么、换完以后的应收（136 打 9 折）
  const r = await apply(s.lead, o, promo.nine)
  failWith(r, PROMO_REPLACES_MANUAL, '老王换自己的：先确认')
  assert.equal(r.msg, '替换老王的 8 折 · 应收 ¥122.40')
  ok(await apply(s.lead, o, promo.nine, true), '确认换')
  const i = await info(o)
  assert.deepEqual([i.discountRate, i.reduceAmount, i.rateBy, i.promoOff, i.payable, i.promoName], [100, 0, null, 1360, 12240, '熟客 9 折'])
  assert.deepEqual(i.logs.slice(0, 2).map((l) => [l.action, l.text]), [[6, '8 折 → 熟客 9 折'], [1, '打折 无 → 8 折']],
    '换的那一下只记一条"互相换掉"')
})

test('⑨ 别家店：看不到 A 店的用量、优惠记录、结账页的优惠，也取消不了', async () => {
  await setModules(ctx.root, B, ['promo'])
  const u = ok(await get(B, '/bar/promo/usage', { range: 'month' }), 'B 店取用量')
  assert.deepEqual([u.count, u.amount, u.list], [0, 0, []])
  assert.deepEqual(ok(await get(B, '/bar/promo/list'), 'B 店取优惠'), [])
  const a = await open()
  await place(A, a, [L(p.gt)])
  ok(await apply(A, a, promo.nine), '用熟客 9 折')
  assert.ok((await info(a)).logs.some((l) => l.action === 4), 'A 店自己看得到优惠记录')
  assert.notEqual((await get(B, '/bar/pay/info', { orderId: a })).code, 0, 'B 店看不到 A 店单上的优惠记录')
  assert.notEqual((await get(B, '/bar/promo/usable', { orderId: a })).code, 0, 'B 店取不到 A 店单上的优惠')
  assert.notEqual((await remove(B, a)).code, 0, 'B 店取消不了')
  assert.notEqual((await apply(B, a, promo.nine)).code, 0, 'B 店用不了')
  assert.deepEqual(await money(a), [6800, 680, 6120, '熟客 9 折'], 'A 店的单一分没动')
})

test('⑪ 用着预设优惠的单上记代金券：代金券抵多少按减掉预设优惠以后的单点应收算，正好收齐自动结清（联调时补的）', async () => {
  // 100 元的单用整单 9 折（应收 90），记一张"58 代 100"：代金券只能抵 90（不是 100），团购优惠 32，应收 58，正好收齐。
  // 算单点应收时漏了预设优惠让的，代金券会抵到 100、应收 48，单子卡在"多收了 10 元"结不了
  const keg = ok(await post(A, '/bar/product/create', { categoryId: c.craft, name: '精酿扎啤', price: 10000 }), '建商品')
  const v = await addGroupon(A, { platform: 1, type: 2, name: '58 代 100', price: 5800, face: 10000 })
  const id = await open()
  await place(A, id, [L(keg)])
  ok(await apply(A, id, promo.nine), '用熟客 9 折')
  assert.deepEqual(await money(id), [10000, 1000, 9000, '熟客 9 折'])
  ok(await payGroupon(A, { orderId: id, type: 2, grouponId: v, count: 1 }), '记一张代金券')
  const i = await info(id)
  const coupon = i.payments.find((x) => x.method === 4)
  assert.deepEqual([coupon.amount, coupon.couponOffset, i.grouponOff, i.payable, i.paid, i.status], [5800, 9000, 3200, 5800, 5800, 1],
    '抵 90、团购优惠 32、应收 58，自动结清')
})

test('⑫ 用着分类优惠时，营业中把单上的一款酒从酒单上删了：再退别的、加单，那几杯原来让的钱照旧在，退了酒应收只会变少（核对时补的）', async () => {
  // 原来重算时按"这款酒现在属于哪个分类"认范围，查分类会跳过删掉的酒：删了以后它不在范围里，让的钱整笔没了，退了一份坚果应收反而多 236
  const bottle = ok(await post(A, '/bar/product/create', { categoryId: c.sign, name: '招牌整瓶', price: 128000 }), '建商品')
  const signEight = await create({ name: '招牌 8 折', type: 1, rate: 80, categoryIds: [c.sign] })
  const o = await open()
  await place(A, o, [L(bottle), L(p.nuts)])
  ok(await apply(A, o, signEight), '用招牌 8 折')
  // 招牌整瓶 1280 打 8 折让 256，坚果不在范围里：应收 1044
  assert.deepEqual(await money(o), [130000, 25600, 104400, '招牌 8 折'])
  ok(await call('DELETE', '/bar/product/delete', { ...A, query: { id: bottle } }), '把招牌整瓶从酒单上删了（后端不拦）')
  ok(await voidItem(A, (await rows(o)).find((i) => i.productId === p.nuts).id), '退掉坚果')
  assert.deepEqual(await money(o), [128000, 25600, 102400, '招牌 8 折'], '让的 256 照旧在，应收只少了坚果的 20')
  assert.equal((await rows(o)).find((i) => i.productId === bottle).promoOff, 25600, '那一瓶上记着的让利没变')
  await place(A, o, [L(p.gt)])
  // 再点一杯金汤力（招牌）：68 也打 8 折，加上整瓶的 256 一共让 269.60
  assert.deepEqual(await money(o), [134800, 26960, 107840, '招牌 8 折'], '加单照样重算，删掉的那款还在范围里')
})

test('⑬ 没存样子的老单（补老数据之前用上的）：照"名单空着只有店主能用"，只有店主和点"用"的那个人能取消（核对时改的）', async () => {
  // 原来没存样子的单按"全部岗位"算，有岗位的谁都能取消、换掉；老数据现在都补了样子（047），这里拿库改出一张没样子的单来测兜底
  const old = await create({ name: '老单 9 折', type: 1, rate: 90 }) // 不传岗位：三个岗位都能用
  const o = await open(s.zhou)
  await place(s.zhou, o, [L(p.gt, 2)])
  const noRule = () => sql(`update bar_order set promo_rule = null where id = ${Number(o)} and tenant_id = ${Number(A.tenantId)}`)
  ok(await apply(s.zhou, o, old), '小周用')
  noRule()
  failWith(await remove(s.lead, o), PROMO_REMOVE_DENIED, '老王的岗位在这条优惠的名单里，可单上没存样子：不能取消')
  assert.equal((await view(s.lead, o))[old].canTouch, false, '结账页上也是动不了')
  ok(await remove(s.zhou, o), '小周本人能取消')
  ok(await apply(s.zhou, o, old), '小周再用')
  noRule()
  ok(await remove(A, o), '店主能取消')
  assert.deepEqual(await money(o), [13600, 0, 13600, null])
})
