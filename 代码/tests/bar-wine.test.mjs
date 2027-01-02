// 模块开关和存酒取酒的测试。重点：没开通的店用不了；酒存进去、取出来每一步都对；别家店碰不到；关了还能查能取。
// 整改 E：余量改成"大概剩几成"（100 没开封，10–90 整十）；取酒要报对客人的完整手机号；模块关了只停新存。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules } from './lib.mjs'

let ctx, A, B, staff
const p = {}
const w = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const list = async (who, keyword) => ok(await get(who, '/bar/wine/list', keyword ? { keyword } : {}), '取存酒')
const one = async (who, id) => ok(await get(who, '/bar/wine/get', { id }), '取一瓶存酒')
const store = (who, body) => post(who, '/bar/wine/store', { customerName: '王先生', customerPhone: '13800006621', remain: 100, count: 1, locker: 'A-3', days: 30, ...body })
// 取酒要报客人的完整手机号（王先生的，赵先生的另传）
const take = (who, id, remainAfter, customerPhone = '13800006621') => post(who, '/bar/wine/take', { id, remainAfter, customerPhone })
const MODULE_OFF = 1100009000

before(async () => {
  ctx = await createShops(['A', 'B'], '存酒测试')
  ;({ A, B } = ctx.shops)
  const cat = ok(await post(A, '/bar/category/create', { name: '威士忌' }), '建分类')
  p.macallan = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '麦卡伦 12 年', price: 128000, picUrl: '/demo/x.jpg' }), '建商品')
  // 存酒、取酒不用特别的权限，什么都没开的员工也能做
  staff = await addStaff(A, '小周', { extPerms: { tableWineStoreOther: true } })
})
after(async () => { await ctx.cleanup() })

test('模块默认没开：没开通的店用不了存酒；只有平台能开关', async () => {
  fail(await get(A, '/bar/wine/list'), '还没开通，查不了')
  fail(await store(A, { productName: '野格' }), '还没开通，存不了')
  assert.deepEqual(ok(await get(A, '/bar/shop/me'), '取我是谁').modules, [])
  fail(await post(A, '/bar/module/set', { tenantId: A.tenantId, module: 'wine', enabled: true }), '店主不能给自己开模块')
  fail(await post(staff, '/bar/module/set', { tenantId: A.tenantId, module: 'wine', enabled: true }), '员工更不能')
  fail(await post(ctx.root, '/bar/module/set', { tenantId: A.tenantId, module: 'nothing', enabled: true }), '没有这个模块')
  fail(await post(ctx.root, '/bar/module/set', { tenantId: 99999999, module: 'wine', enabled: true }), '没有这家店')
  await setModules(ctx.root, A, ['wine'])
  await setModules(ctx.root, A, ['wine'])
  assert.deepEqual(ok(await get(A, '/bar/shop/me'), '取我是谁').modules, ['wine'])
  assert.deepEqual(ok(await get(staff, '/bar/shop/me'), '员工取我是谁').modules, ['wine'])
  const mods = ok(await get(A, '/bar/module/list'), '取模块')
  assert.deepEqual(mods.filter((m) => m.enabled).map((m) => m.module), ['wine'])
  assert.ok(mods.length >= 6)
  assert.deepEqual(ok(await get(ctx.root, '/bar/module/shop-list', { tenantId: A.tenantId }), '平台看这家店的模块'), ['wine'])
  assert.equal((await list(A)).storedCount, 0)
  // 给 A 店开了，B 店还是没有
  fail(await get(B, '/bar/wine/list'), 'B 店没开通')
  assert.deepEqual(ok(await get(B, '/bar/shop/me'), 'B 店取我是谁').modules, [])
})

test('存酒：开过的记大概剩几成，一次一瓶；没开封的可以一次存好几瓶', async () => {
  const [id] = ok(await store(staff, { productId: p.macallan, remain: 50 }), '存一瓶开过的')
  const three = ok(await store(staff, { productName: '山崎 12 年', remain: 100, count: 3, customerName: '赵先生', customerPhone: '13900007788', days: 90 }), '存三瓶没开的')
  assert.equal(three.length, 3)
  const wine = await one(staff, id)
  assert.deepEqual([wine.productName, wine.picUrl, wine.remain, wine.locker, wine.status, wine.daysLeft, wine.storedByName], ['麦卡伦 12 年', '/demo/x.jpg', 50, 'A-3', 0, 30, '小周'])
  assert.deepEqual(wine.logs.map((l) => [l.type, l.remainAfter, l.operatedByName]), [[1, 50, '小周']])
  fail(await store(staff, { productName: '野格', remain: 55 }), '剩多少只有那几档')
  fail(await store(staff, { productName: '野格', remain: 50, count: 2 }), '开过的一次只能存一瓶')
  // 1.1.4 #1：多打啤酒单次存酒上限放宽至 99 瓶，100 瓶仍必须拦下
  fail(await store(staff, { productName: '野格', count: 100 }), '一次最多 99 瓶')
  fail(await store(staff, { productName: '野格', count: 1.5 }), '不能存半瓶')
  fail(await store(staff, { productName: '野格', customerPhone: '1380000' }), '手机号要 11 位')
  fail(await store(staff, { productName: '野格', customerName: ' ' }), '要有称呼')
  fail(await store(staff, { productName: ' ' }), '要有酒名')
  fail(await store(staff, { productId: 99999999 }), '酒单上没有这款')
  fail(await store(staff, { productName: '野格', days: 0 }), '至少存 1 天')
  assert.equal(ok(await get(staff, '/bar/shift/current'), '取当前的班'), null, '存酒不动钱，没开班时存酒不替人开班')
  const all = await list(staff)
  assert.deepEqual([all.storedCount, all.soonCount, all.expiredCount, all.list.length], [4, 0, 0, 4])
  assert.equal(all.list[0].id, id, '快到期的排前面')
  // 按手机号后四位、按称呼找
  assert.deepEqual((await list(staff, '6621')).list.map((x) => x.id), [id])
  assert.equal((await list(staff, '赵')).list.length, 3)
  assert.equal((await list(staff, '6621')).storedCount, 4, '上面的总数不跟着搜索变')
  assert.equal((await list(staff, '没有这个人')).list.length, 0)
  w.opened = id
  w.sealed = three
})

test('取酒：可以只取一部分，剩的接着存；每一步都留记录', async () => {
  fail(await take(staff, w.opened, 50), '取完得比原来少')
  fail(await take(staff, w.opened, 80), '不能越取越多')
  fail(await take(staff, w.opened, 45), '剩多少只有那几档')
  fail(await post(staff, '/bar/wine/take', { id: w.opened, remainAfter: 30 }), '不报手机号取不了')
  ok(await take(staff, w.opened, 30), '喝了一些，还剩 3 成')
  ok(await take(A, w.opened, 0), '店主把剩下的取完')
  // 取完以后店员按编号就取不到了，店主取得到
  fail(await get(staff, '/bar/wine/get', { id: w.opened }), '店员看不到取完的')
  const wine = await one(A, w.opened)
  assert.deepEqual([wine.remain, wine.status], [0, 1])
  assert.deepEqual(wine.logs.map((l) => [l.type, l.remainAfter]), [[2, 0], [2, 30], [1, 50]], '记录从新到旧')
  assert.equal(wine.logs[1].operatedByName, '小周')
  fail(await take(staff, w.opened, 0), '取完的不能再取')
  assert.ok(!(await list(staff)).list.some((x) => x.id === w.opened), '取完的不在名单里')
  // 没开封的可以直接取走，也可以开了喝一些再存回去
  ok(await take(staff, w.sealed[0], 80, '13900007788'), '开了，还剩 8 成')
  assert.equal((await list(staff)).storedCount, 3)
})

test('六个人同时取同一瓶，只成功一个', async () => {
  const results = await Promise.all(Array.from({ length: 6 }, () => take(staff, w.sealed[1], 0, '13900007788')))
  assert.equal(results.filter((r) => r.code === 0).length, 1)
  assert.equal((await one(A, w.sealed[1])).logs.filter((l) => l.type === 2).length, 1, '取酒的记录只有一条')
})

test('快到期的单独数出来；延期和作废只有店主能做', async () => {
  const [soon] = ok(await store(staff, { productName: '野格', remain: 30, days: 3 }), '存一瓶 3 天后到期的')
  const all = await list(staff)
  assert.equal(all.soonCount, 1)
  assert.equal(all.list[0].id, soon)
  assert.equal(all.list[0].daysLeft, 3)
  fail(await post(staff, '/bar/wine/extend', { id: soon, days: 30 }), '员工不能延期')
  fail(await post(staff, '/bar/wine/void', { id: soon, reason: '过期没人取' }), '员工不能作废')
  fail(await post(A, '/bar/wine/extend', { id: soon, days: 0 }), '至少延 1 天')
  ok(await post(A, '/bar/wine/extend', { id: soon, days: 30 }), '店主延 30 天')
  let wine = await one(staff, soon)
  assert.equal(wine.daysLeft, 33)
  assert.deepEqual([wine.logs[0].type, wine.logs[0].remainAfter], [3, 30])
  assert.ok(wine.logs[0].note.startsWith('延到 '), '延期的记录里写着延到哪天')
  assert.equal((await list(staff)).soonCount, 0)
  fail(await post(A, '/bar/wine/void', { id: soon, reason: ' ' }), '作废要写原因')
  ok(await post(A, '/bar/wine/void', { id: soon, reason: '客人说不要了' }), '店主作废')
  wine = await one(A, soon)
  assert.deepEqual([wine.status, wine.logs[0].type, wine.logs[0].note], [2, 4, '客人说不要了'])
  fail(await take(staff, soon, 0), '作废的不能取')
  fail(await post(A, '/bar/wine/extend', { id: soon, days: 30 }), '作废的不能延期')
  assert.ok(!(await list(staff)).list.some((x) => x.id === soon))
})

test('别家店碰不到：看不到、取不走、改不了别家的存酒', async () => {
  await setModules(ctx.root, B, ['wine'])
  const id = w.sealed[2]
  assert.equal((await list(B)).storedCount, 0, 'B 店的名单是空的')
  fail(await get(B, '/bar/wine/get', { id }), 'B 店看不到 A 店的酒')
  fail(await take(B, id, 0, '13900007788'), 'B 店报对了手机号也取不走 A 店的酒')
  fail(await post(B, '/bar/wine/extend', { id, days: 30 }), 'B 店不能给 A 店的酒延期')
  fail(await post(B, '/bar/wine/void', { id, reason: '捣乱' }), 'B 店不能作废 A 店的酒')
  fail(await store(B, { productId: p.macallan }), 'B 店不能用 A 店的酒单')
  const wine = await one(staff, id)
  assert.deepEqual([wine.remain, wine.status, wine.logs.length], [100, 0, 1])
})

test('关掉模块：还能查能取（客人的酒），不能新存；再开回来照常', async () => {
  const before = (await list(staff)).storedCount
  await setModules(ctx.root, A, ['wine'], false)
  const off = await list(staff)
  assert.deepEqual([off.storedCount, off.readonly], [before, true], '关了照样查得到，名单标着只读')
  ok(await get(staff, '/bar/wine/get', { id: w.sealed[2] }), '关了照样看详情')
  const r = await store(staff, { productName: '野格' })
  assert.equal(r.code, MODULE_OFF, `关了不能新存：${r.code} ${r.msg}`)
  ok(await take(staff, w.sealed[2], 50, '13900007788'), '关了照样取（还是要报对手机号）')
  ok(await get(staff, '/bar/order/open-list'), '关掉存酒，点单结账这些核心照常用')
  await setModules(ctx.root, A, ['wine'])
  const on = await list(staff)
  assert.deepEqual([on.storedCount, on.readonly], [before, false], '再开回来，酒一瓶没少')
  ok(await store(staff, { productName: '野格' }), '再开回来能新存')
})
