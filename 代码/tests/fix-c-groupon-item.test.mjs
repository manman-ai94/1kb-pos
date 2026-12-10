// 整改 C1：团购项目（套餐、代金券）的建、改、停用、删，酒单上删酒时拦。
// 重点：金额按分存，内容和规格原样存取，摘要和原价对；填错的存不进；类型改不了；只有后台管理的人能改、人人能看、平台进店只能看；
// 停用以后点不了、结账面板里没有；删掉以后列表没有、旧单上照样显示名字；酒单上删一款在套餐里的酒被拦、说出是哪个套餐。
// ⑤ 要等点套餐（C2）、收团购券（C3）做好才跑得通。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, addGroupon, payGroupon, visit, sql } from './lib.mjs'

// 错误码（后端 ErrorCodeConstants）
const GROUPON_NOT_EXISTS = 1100030000
const GROUPON_INVALID = 1100030001
const GROUPON_NAME_DUPLICATE = 1100030002
const GROUPON_TOO_MANY = 1100030003
const GROUPON_DISABLED = 1100030004
const GROUPON_PRODUCT_IN_USE = 1100030007
const PLATFORM_VIEW_ONLY = 1100007026
// @PreAuthorize 没过（后台管理那道门）底座回 403
const FORBIDDEN = 403
const MEITUAN = 1
const DOUYIN = 2
const SET = 1
const VOUCHER = 2

let ctx, A, B
const p = {} // A 店的酒
const g = {} // A 店的团购项目
const t = {} // A 店的桌台

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const del = (who, path, query) => call('DELETE', path, { ...who, query })
const get = (who, path, query) => call('GET', path, { ...who, query })
const groupons = async (who) => ok(await get(who, '/bar/groupon/list'), '取团购项目')
const one = async (who, id) => (await groupons(who)).find((x) => x.id === id)
const create = (who, body) => post(who, '/bar/groupon/create', body)
const update = (who, body) => put(who, '/bar/groupon/update', body)
const enable = (who, id, enabled) => put(who, '/bar/groupon/update-enabled', { id, enabled })
const remove = (who, id) => del(who, '/bar/groupon/delete', { id })
const deleteProduct = (who, id) => del(who, '/bar/product/delete', { id })
const order = async (who, id) => ok(await get(who, '/bar/order/get', { id }), '取单')
const items = (detail) => detail.batches.flatMap((b) => b.items)

before(async () => {
  ctx = await createShops(['A', 'B'], '团购项目测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  ;[t.a1] = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 1, seats: 4 }), '建桌台')
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  const snack = ok(await post(A, '/bar/category/create', { name: '小食' }), '建分类')
  const product = (body) => post(A, '/bar/product/create', body)
  p.gt = ok(await product({ categoryId: cat, name: '金汤力', price: 6800, specs: [{ name: '冰量', options: [{ name: '正常冰' }, { name: '少冰' }] }] }), '建金汤力')
  p.mojito = ok(await product({ categoryId: cat, name: '莫吉托', price: 6200 }), '建莫吉托')
  p.oldf = ok(await product({ categoryId: cat, name: '古典', price: 7800 }), '建古典')
  p.nuts = ok(await product({ categoryId: snack, name: '盐烤坚果', price: 3200 }), '建盐烤坚果')
  // 酒单上用规格分"单杯""整瓶"（规矩清单 3b-7 允许这样建）
  p.macallan = ok(await product({ categoryId: cat, name: '麦卡伦 12 年', price: 8800, specs: [{ name: '规格', options: [{ name: '单杯', priceDelta: 0 }, { name: '整瓶', priceDelta: 90000 }] }] }), '建麦卡伦')
  p.cat = cat
})
after(async () => { await ctx.cleanup() })

test('① 店主建套餐（固定的一组带"整瓶"规格、任选的一组）和代金券：金额按分存，内容和规格原样存取，摘要和原价对', async () => {
  g.set = await addGroupon(A, { platform: MEITUAN, type: SET, name: '双人特调', price: 9900, contents: [{ qty: 1, productIds: [p.gt] }, { qty: 1, productIds: [p.mojito] }, { qty: 1, productIds: [p.nuts] }] })
  g.whisky = await addGroupon(A, {
    platform: DOUYIN, type: SET, name: '威士忌之夜', price: 98800, sort: 1,
    contents: [{ qty: 1, productIds: [p.macallan], specs: [{ group: '规格', option: '整瓶' }] }, { qty: 2, productIds: [p.gt, p.mojito, p.oldf] }]
  })
  // 代金券传了内容也不存
  g.voucher = await addGroupon(A, { platform: MEITUAN, type: VOUCHER, name: '58 代 100', price: 5800, face: 10000, contents: [{ qty: 1, productIds: [p.gt] }] })

  const list = await groupons(A)
  assert.deepEqual(list.map((x) => x.name), ['双人特调', '58 代 100', '威士忌之夜'], '按平台、排序、编号排')
  const [set, voucher, whisky] = list
  assert.deepEqual([set.platform, set.type, set.price, set.face ?? null, set.enabled, set.sort], [MEITUAN, SET, 9900, null, true, 0], '套餐：团购价按分存，不传启用就是启用着的')
  assert.deepEqual(set.contents, [
    { qty: 1, productIds: [p.gt], names: ['金汤力'], specs: [] },
    { qty: 1, productIds: [p.mojito], names: ['莫吉托'], specs: [] },
    { qty: 1, productIds: [p.nuts], names: ['盐烤坚果'], specs: [] }
  ], '固定的三组，酒名照酒单抄下来')
  assert.equal(set.text, '金汤力 · 莫吉托 · 盐烤坚果')
  assert.deepEqual([set.listMin, set.listMax], [16200, 16200], '原价 = 68 + 62 + 32（金汤力的冰量不加价）')

  assert.deepEqual(whisky.contents, [
    { qty: 1, productIds: [p.macallan], names: ['麦卡伦 12 年'], specs: [{ group: '规格', option: '整瓶' }] },
    { qty: 2, productIds: [p.gt, p.mojito, p.oldf], names: ['金汤力', '莫吉托', '古典'], specs: [] }
  ], '固定的一组带着"整瓶"，任选的一组三款')
  assert.equal(whisky.text, '麦卡伦 12 年 整瓶 · 任选 2 杯')
  assert.deepEqual([whisky.listMin, whisky.listMax], [98800 + 2 * 6200, 98800 + 2 * 7800], '整瓶 = 88 + 900；任选 2 杯最低两杯莫吉托、最高两杯古典')

  assert.deepEqual([voucher.platform, voucher.type, voucher.price, voucher.face, voucher.contents, voucher.text], [MEITUAN, VOUCHER, 5800, 10000, [], '58 代 100'])
  assert.deepEqual([voucher.listMin ?? null, voucher.listMax ?? null], [null, null], '代金券没有原价')
  const row = sql(`select price, face, contents is null, enabled + 0, deleted + 0 from bar_groupon where id = ${Number(g.voucher)} and tenant_id = ${Number(A.tenantId)}`)
  assert.deepEqual(row, ['5800\t10000\t1\t1\t0'], '库里按分存，代金券的内容是空的')

  // 原价按现在的酒单价算：古典涨到 88，任选的最高跟着变；团购价不变
  ok(await put(A, '/bar/product/update', { id: p.oldf, categoryId: p.cat, name: '古典', price: 8800 }), '古典涨价')
  const after = await one(A, g.whisky)
  assert.deepEqual([after.price, after.listMin, after.listMax], [98800, 98800 + 2 * 6200, 98800 + 2 * 8800])
})

test('② 填错的存不进：带小数、负数、0 元、券面比售价低、空内容、一组 0 杯或 21 杯、任选重复、不存在的酒、酒没有的规格、给任选的组指定规格、名称超长、同平台重名', async () => {
  const before = (await groupons(A)).length
  const set = (change) => ({ platform: MEITUAN, type: SET, name: '错的套餐', price: 9900, contents: [{ qty: 1, productIds: [p.gt] }], ...change })
  const voucher = (change) => ({ platform: MEITUAN, type: VOUCHER, name: '错的代金券', price: 5800, face: 10000, ...change })
  const decimals = [
    ['团购价带小数', set({ price: 99.5 })],
    ['券面带小数', voucher({ face: 100.5 })],
    ['杯数带小数', set({ contents: [{ qty: 1.5, productIds: [p.gt] }] })]
  ]
  for (const [what, body] of decimals) assert.notEqual((await create(A, body)).code, 0, `${what}应该被拒（金额、数量一律整数）`)
  const invalid = [
    ['团购价是负数', set({ price: -100 }), '团购价要大于 0'],
    ['团购价是 0', set({ price: 0 }), '团购价要大于 0'],
    ['售价是 0', voucher({ price: 0 }), '售价要大于 0'],
    ['团购价超过 10 万元', set({ price: 10_000_001 }), '团购价最多 10 万元'],
    ['没填券面', voucher({ face: undefined }), '请填券面'],
    ['券面比售价低', voucher({ face: 5000 }), '券面不能比售价低'],
    ['没有内容', set({ contents: undefined }), '套餐里至少要有一组酒'],
    ['内容是空的', set({ contents: [] }), '套餐里至少要有一组酒'],
    ['一组 0 杯', set({ contents: [{ qty: 0, productIds: [p.gt] }] }), '每组 1 到 20 杯'],
    ['一组 21 杯', set({ contents: [{ qty: 21, productIds: [p.gt] }] }), '每组 1 到 20 杯'],
    ['一组没选酒', set({ contents: [{ qty: 1, productIds: [] }] }), '每组至少选一款酒'],
    ['11 组', set({ contents: Array.from({ length: 11 }, () => ({ qty: 1, productIds: [p.gt] })) }), '套餐最多 10 组'],
    ['任选重复', set({ contents: [{ qty: 2, productIds: [p.gt, p.mojito, p.gt] }] }), '同一组里 金汤力 选了两次'],
    ['不存在的酒', set({ contents: [{ qty: 1, productIds: [987654321] }] }), '有的酒已经不在酒单上了，刷新后再试'],
    ['酒没有的规格', set({ contents: [{ qty: 1, productIds: [p.macallan], specs: [{ group: '规格', option: '一扎' }] }] }), '麦卡伦 12 年 没有这个规格：一扎'],
    ['酒没有的规格组', set({ contents: [{ qty: 1, productIds: [p.mojito], specs: [{ group: '冰量', option: '少冰' }] }] }), '莫吉托 没有这个规格：少冰'],
    ['同一组规格选两个', set({ contents: [{ qty: 1, productIds: [p.macallan], specs: [{ group: '规格', option: '整瓶' }, { group: '规格', option: '单杯' }] }] }), '麦卡伦 12 年 的「规格」只能选一个'],
    ['给任选的组指定规格', set({ contents: [{ qty: 2, productIds: [p.gt, p.mojito], specs: [{ group: '冰量', option: '少冰' }] }] }), '任选的组不能指定规格'],
    ['名称是空的', set({ name: '  ' }), '名称填 1 到 16 个字'],
    ['名称超长', set({ name: '一二三四五六七八九十一二三四五六七' }), '名称填 1 到 16 个字'],
    ['没选平台', set({ platform: undefined }), '请选美团还是抖音'],
    ['平台不对', set({ platform: 3 }), '请选美团还是抖音'],
    ['类型不对', set({ type: 3 }), '请选套餐还是代金券']
  ]
  for (const [what, body, msg] of invalid) {
    const r = await create(A, body)
    failWith(r, GROUPON_INVALID, what)
    assert.equal(r.msg, msg, `${what}的提示`)
  }
  // 同平台重名（名字前后的空格去掉再比）；不同平台可以同名
  const dup = await create(A, set({ name: ' 双人特调 ' }))
  failWith(dup, GROUPON_NAME_DUPLICATE, '美团上重名')
  assert.equal(dup.msg, '美团上已经有同名的团购项目')
  failWith(await create(A, set({ name: '　双人特调　' })), GROUPON_NAME_DUPLICATE, '前后是全角空格的也算重名')
  failWith(await create(A, voucher({ name: '双人特调' })), GROUPON_NAME_DUPLICATE, '同平台的代金券跟套餐也不能同名')
  assert.equal((await groupons(A)).length, before, '填错的一条都没存进去')
  g.douyinSet = ok(await create(A, set({ platform: DOUYIN, name: '双人特调' })), '抖音上可以叫同一个名字')
  ok(await remove(A, g.douyinSet), '删掉抖音的双人特调')
  // 上限本身能存：一组 20 杯、名称 16 个字、任选一组 20 款（21 款不行）
  ok(await remove(A, ok(await create(A, set({ name: '二十杯', contents: [{ qty: 20, productIds: [p.gt] }] })), '一组 20 杯')), '删掉')
  ok(await remove(A, ok(await create(A, set({ name: '一二三四五六七八九十一二三四五六' })), '名称 16 个字')), '删掉')
  const many = [p.gt, p.mojito, p.oldf, p.nuts, p.macallan]
  for (let i = 1; many.length < 21; i++) many.push(ok(await post(A, '/bar/product/create', { categoryId: p.cat, name: `试酒${i}`, price: 1000 }), `建试酒${i}`))
  const r21 = await create(A, set({ name: '二十一款', contents: [{ qty: 1, productIds: many }] }))
  failWith(r21, GROUPON_INVALID, '任选 21 款')
  assert.equal(r21.msg, '任选一组最多 20 款')
  ok(await remove(A, ok(await create(A, set({ name: '二十款', contents: [{ qty: 1, productIds: many.slice(0, 20) }] })), '任选 20 款')), '删掉')
  for (const id of many.slice(5)) ok(await del(A, '/bar/product/delete', { id }), '删掉试酒')
})

test('② 一家店最多 100 个：停用的也算，删掉的不算', async () => {
  const ids = []
  for (let i = 1; i <= 100; i++) ids.push(ok(await create(B, { platform: MEITUAN, type: VOUCHER, name: `代金券${i}`, price: 1000, face: 2000 }), `B 店建第 ${i} 个`))
  const full = { platform: DOUYIN, type: VOUCHER, name: '第 101 个', price: 1000, face: 2000 }
  failWith(await create(B, full), GROUPON_TOO_MANY, '第 101 个')
  ok(await enable(B, ids[0], false), '停用一个')
  failWith(await create(B, full), GROUPON_TOO_MANY, '停用的也算')
  ok(await remove(B, ids[0]), '删掉一个')
  ok(await create(B, full), '删掉的不算，又能建了')
  failWith(await create(B, { ...full, name: '第 102 个' }), GROUPON_TOO_MANY, '又满了')
})

test('③ 类型改不了；别的整条覆盖，启用、排序不传就不变', async () => {
  const r = await update(A, { id: g.set, platform: MEITUAN, type: VOUCHER, name: '双人特调', price: 5800, face: 10000 })
  failWith(r, GROUPON_INVALID, '套餐改成代金券')
  assert.equal(r.msg, '建好以后不能改类型，删了重建')
  failWith(await update(A, { id: g.voucher, platform: MEITUAN, type: SET, name: '58 代 100', price: 9900, contents: [{ qty: 1, productIds: [p.gt] }] }), GROUPON_INVALID, '代金券改成套餐')

  ok(await enable(A, g.set, false), '先停用')
  ok(await update(A, { id: g.set, platform: DOUYIN, name: '双人特调 Plus', price: 10800, contents: [{ qty: 2, productIds: [p.gt] }, { qty: 1, productIds: [p.nuts] }] }), '不传类型，改平台、名称、团购价、内容')
  let x = await one(A, g.set)
  assert.deepEqual([x.type, x.platform, x.name, x.price, x.text, x.enabled, x.sort], [SET, DOUYIN, '双人特调 Plus', 10800, '金汤力 × 2 · 盐烤坚果', false, 0], '启用、排序没传就不变')
  // 改回原来的样子（后面几条还要用），这次带上启用和排序
  ok(await update(A, { id: g.set, platform: MEITUAN, type: SET, name: '双人特调', price: 9900, enabled: true, sort: 0, contents: [{ qty: 1, productIds: [p.gt] }, { qty: 1, productIds: [p.mojito] }, { qty: 1, productIds: [p.nuts] }] }), '改回来')
  x = await one(A, g.set)
  assert.deepEqual([x.platform, x.name, x.price, x.enabled, x.text], [MEITUAN, '双人特调', 9900, true, '金汤力 · 莫吉托 · 盐烤坚果'])

  ok(await update(A, { id: g.voucher, platform: MEITUAN, name: '58 代 100', price: 5800, face: 12000, contents: [{ qty: 1, productIds: [p.gt] }] }), '代金券改券面')
  x = await one(A, g.voucher)
  assert.deepEqual([x.face, x.contents, x.text], [12000, [], '58 代 120'], '代金券还是没有内容')
  ok(await update(A, { id: g.voucher, platform: MEITUAN, name: '58 代 100', price: 5800, face: 10000 }), '改回来')

  failWith(await update(A, { id: 987654321, platform: MEITUAN, type: SET, name: '不存在', price: 100, contents: [{ qty: 1, productIds: [p.gt] }] }), GROUPON_NOT_EXISTS, '改一个不存在的')
  failWith(await enable(A, 987654321, false), GROUPON_NOT_EXISTS, '停用一个不存在的')
  failWith(await remove(A, 987654321), GROUPON_NOT_EXISTS, '删一个不存在的')
})

test('④ 没开"后台管理"的店员建不了、改不了、停不了、删不了，但能看列表；开了的店长能；平台进店只能看', async () => {
  const jie = await addStaff(A, '阿杰', {})
  const list = await groupons(jie)
  assert.ok(list.some((x) => x.id === g.set) && list.some((x) => x.id === g.voucher), '店员看得到列表（点单页、结账页要用）')
  const body = { platform: MEITUAN, type: VOUCHER, name: '阿杰建的', price: 1000, face: 2000 }
  failWith(await create(jie, body), FORBIDDEN, '阿杰建')
  failWith(await update(jie, { id: g.voucher, platform: MEITUAN, name: '被阿杰改了', price: 1, face: 1 }), FORBIDDEN, '阿杰改')
  failWith(await enable(jie, g.voucher, false), FORBIDDEN, '阿杰停用')
  failWith(await remove(jie, g.voucher), FORBIDDEN, '阿杰删')

  const laowang = await addStaff(A, '老王', { canAdmin: true })
  const mine = ok(await create(laowang, { ...body, name: '老王建的' }), '开了后台管理的店长建')
  ok(await update(laowang, { id: mine, platform: DOUYIN, name: '老王改的', price: 1500, face: 3000 }), '店长改')
  ok(await enable(laowang, mine, false), '店长停用')
  ok(await remove(laowang, mine), '店长删')

  const v = visit(ctx.root, A)
  assert.ok(ok(await get(v, '/bar/groupon/list'), '平台进店看列表').some((x) => x.id === g.set), '平台进店看得到')
  failWith(await create(v, { ...body, name: '平台建的' }), PLATFORM_VIEW_ONLY, '平台进店建')
  failWith(await update(v, { id: g.voucher, platform: MEITUAN, name: '平台改的', price: 1, face: 1 }), PLATFORM_VIEW_ONLY, '平台进店改')
  failWith(await enable(v, g.voucher, false), PLATFORM_VIEW_ONLY, '平台进店停用')
  failWith(await remove(v, g.voucher), PLATFORM_VIEW_ONLY, '平台进店删')

  const x = await one(A, g.voucher)
  assert.deepEqual([x.name, x.price, x.face, x.enabled], ['58 代 100', 5800, 10000, true], '代金券原样')
  assert.ok(!(await groupons(A)).some((y) => ['阿杰建的', '平台建的', '老王改的'].includes(y.name)), '一条都没多')
})

test('⑤ 停用以后点不了、结账面板里没有；删掉以后列表没有，旧单上照样显示名字', async () => {
  const happy = await addGroupon(A, { platform: MEITUAN, type: SET, name: '欢乐时光', price: 9800, contents: [{ qty: 2, productIds: [p.gt] }] })
  const coupon = await addGroupon(A, { platform: DOUYIN, type: VOUCHER, name: '30 代 50', price: 3000, face: 5000 })
  const id = ok(await post(A, '/bar/order/open', { tableId: t.a1, guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId: id, items: [{ grouponId: happy, quantity: 1 }, { productId: p.mojito, quantity: 1 }] }), '点一份欢乐时光、一杯莫吉托')

  ok(await enable(A, happy, false), '停用欢乐时光')
  ok(await enable(A, coupon, false), '停用 30 代 50')
  const list = await groupons(A)
  assert.deepEqual([list.find((x) => x.id === happy).enabled, list.find((x) => x.id === coupon).enabled], [false, false], '列表里还在，标着停用（点单页、结账面板只列启用的）')
  failWith(await post(A, '/bar/order/place', { orderId: id, items: [{ grouponId: happy, quantity: 1 }] }), GROUPON_DISABLED, '停用的套餐点不了')
  failWith(await payGroupon(A, { orderId: id, type: VOUCHER, grouponId: coupon, count: 1 }), GROUPON_DISABLED, '停用的代金券记不了')
  ok(await enable(A, happy, true), '再启用')
  ok(await post(A, '/bar/order/place', { orderId: id, items: [{ grouponId: happy, quantity: 1 }] }), '启用了又能点')

  ok(await remove(A, happy), '删掉欢乐时光')
  ok(await remove(A, coupon), '删掉 30 代 50')
  const ids = (await groupons(A)).map((x) => x.id)
  assert.ok(!ids.includes(happy) && !ids.includes(coupon), '删掉的列表里没有')
  failWith(await post(A, '/bar/order/place', { orderId: id, items: [{ grouponId: happy, quantity: 1 }] }), GROUPON_NOT_EXISTS, '删掉的套餐点不了')
  const sets = items(await order(A, id)).filter((x) => x.kind === 1)
  assert.equal(sets.length, 2, '单上两轮各一行套餐')
  for (const x of sets) {
    assert.deepEqual([x.productName, x.grouponId, x.grouponPlatform, x.unitPrice, x.productId], ['欢乐时光', happy, MEITUAN, 9800, 0], '旧单上照样显示名字和平台')
  }
})

test('⑥ 酒单上删一款在套餐里的酒被拦，说出是哪个套餐（停用的也算）；沽清、下架不拦；套餐删了以后能删', async () => {
  const r = await deleteProduct(A, p.mojito)
  failWith(r, GROUPON_PRODUCT_IN_USE, '删莫吉托')
  assert.equal(r.msg, '莫吉托 在团购套餐「双人特调」「威士忌之夜」里，先从套餐里去掉再删', '在两个套餐里，两个都说出来')

  ok(await put(A, '/bar/product/update-status', { id: p.nuts, status: 2 }), '下架盐烤坚果不拦')
  ok(await post(A, '/bar/product/sold-out', { id: p.gt, soldOut: true }), '沽清金汤力不拦')
  ok(await post(A, '/bar/product/sold-out', { id: p.gt, soldOut: false }), '恢复在售')
  ok(await put(A, '/bar/product/update-status', { id: p.nuts, status: 0 }), '上架')

  const nuts = await deleteProduct(A, p.nuts)
  failWith(nuts, GROUPON_PRODUCT_IN_USE, '删盐烤坚果')
  assert.equal(nuts.msg, '盐烤坚果 在团购套餐「双人特调」里，先从套餐里去掉再删')
  ok(await enable(A, g.set, false), '停用双人特调')
  failWith(await deleteProduct(A, p.nuts), GROUPON_PRODUCT_IN_USE, '停用的套餐也算')
  ok(await remove(A, g.set), '删掉双人特调')
  ok(await deleteProduct(A, p.nuts), '套餐删了以后能删盐烤坚果')
  failWith(await deleteProduct(A, p.mojito), GROUPON_PRODUCT_IN_USE, '莫吉托还在威士忌之夜里')

  // 从套餐里去掉以后能删
  ok(await update(A, { id: g.whisky, platform: DOUYIN, name: '威士忌之夜', price: 98800, contents: [{ qty: 1, productIds: [p.macallan], specs: [{ group: '规格', option: '整瓶' }] }, { qty: 2, productIds: [p.gt, p.oldf] }] }), '威士忌之夜去掉莫吉托')
  ok(await deleteProduct(A, p.mojito), '去掉以后能删莫吉托')
  const whisky = await one(A, g.whisky)
  assert.deepEqual([whisky.text, whisky.contents[1].names], ['麦卡伦 12 年 整瓶 · 任选 2 杯', ['金汤力', '古典']], '别的套餐不受影响')
})
