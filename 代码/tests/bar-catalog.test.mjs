// 酒单和桌台的测试：数据规则对不对、两家店会不会串、店员能不能乱改。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff } from './lib.mjs'

let ctx, A, B
const made = {}

before(async () => {
  ctx = await createShops(['A', 'B'], '酒单测试')
  A = ctx.shops.A
  B = ctx.shops.B
})
after(async () => { await ctx.cleanup() })

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }

test('A 店建分类、商品、区域、桌台', async () => {
  made.categoryId = ok(await call('POST', '/bar/category/create', { ...A, body: { name: '招牌', sort: 1 } }), '建分类')
  made.productId = ok(await call('POST', '/bar/product/create', {
    ...A,
    body: {
      categoryId: made.categoryId, name: '金汤力', enName: 'GIN & TONIC', price: 6800, flavor: '清爽 · 微苦', tone: 1, strength: 2, sweetness: 2, freshness: 5,
      specs: [{ name: '冰量', options: [{ name: '正常冰' }, { name: '少冰' }] }, { name: '基酒', options: [{ name: '哥顿', priceDelta: 0 }, { name: '添加利', priceDelta: 1000 }] }]
    }
  }), '建商品')
  made.areaId = ok(await call('POST', '/bar/area/create', { ...A, body: { name: '大厅', sort: 1 } }), '建区域')
  made.tableId = ok(await call('POST', '/bar/table/create', { ...A, body: { areaId: made.areaId, no: 'A3', seats: 4 } }), '建桌台')
})

test('价格按"分"存整数，规格原样存取，没填加价的按 0 算', async () => {
  const p = ok(await call('GET', '/bar/product/get', { ...A, query: { id: made.productId } }), '取商品')
  assert.equal(p.price, 6800)
  assert.equal(p.specs.length, 2)
  assert.equal(p.specs[0].options[1].name, '少冰')
  assert.equal(p.specs[0].options[1].priceDelta, 0)
  assert.equal(p.specs[1].options[1].priceDelta, 1000)
})

test('价格不收负数，也不收带小数的数', async () => {
  const base = { categoryId: made.categoryId, name: '错价格' }
  const neg = await call('POST', '/bar/product/create', { ...A, body: { ...base, price: -1 } })
  assert.notEqual(neg.code, 0, '负数价格应该被拒绝')
  const dec = await call('POST', '/bar/product/create', { ...A, body: { ...base, price: 68.5 } })
  assert.notEqual(dec.code, 0, '带小数的价格应该被拒绝（金额一律用"分"的整数）')
  const none = await call('POST', '/bar/product/create', { ...A, body: { ...base } })
  assert.notEqual(none.code, 0, '没填价格应该被拒绝')
})

test('沽清之后，按状态能筛出来', async () => {
  ok(await call('PUT', '/bar/product/update-status', { ...A, body: { id: made.productId, status: 1 } }), '沽清')
  const page = ok(await call('GET', '/bar/product/page', { ...A, query: { pageNo: 1, pageSize: 20, status: 1 } }), '取列表')
  assert.ok(page.list.some((p) => p.id === made.productId))
  ok(await call('PUT', '/bar/product/update-status', { ...A, body: { id: made.productId, status: 0 } }), '恢复在售')
})

test('有商品的分类删不掉，有桌台的区域删不掉', async () => {
  assert.notEqual((await call('DELETE', '/bar/category/delete', { ...A, query: { id: made.categoryId } })).code, 0)
  assert.notEqual((await call('DELETE', '/bar/area/delete', { ...A, query: { id: made.areaId } })).code, 0)
})

test('同一家店桌号不能重复；批量新增撞号时一张都不建', async () => {
  const dup = await call('POST', '/bar/table/create', { ...A, body: { areaId: made.areaId, no: 'A3', seats: 2 } })
  assert.notEqual(dup.code, 0, '重复的桌号应该被拒绝')
  const batch = await call('POST', '/bar/table/batch-create', { ...A, body: { areaId: made.areaId, prefix: 'A', start: 1, count: 6, seats: 4 } })
  assert.notEqual(batch.code, 0, '批量里有一张撞号，整批应该失败')
  const list = ok(await call('GET', '/bar/table/list', A), '取桌台')
  assert.equal(list.length, 1, '撞号的那一批不应该留下任何桌台')
  const good = ok(await call('POST', '/bar/table/batch-create', { ...A, body: { areaId: made.areaId, prefix: 'B', start: 1, count: 6, seats: 1 } }), '批量建')
  assert.equal(good.length, 6)
  const after = ok(await call('GET', '/bar/table/list', A), '取桌台')
  assert.deepEqual(after.map((t) => t.no).sort(), ['A3', 'B1', 'B2', 'B3', 'B4', 'B5', 'B6'])
  assert.equal(new Set(after.map((t) => t.qrToken)).size, 7, '每张桌的桌码都不一样')
})

test('单独新增的桌台排在这个区域最后；改桌台不给排序时排序不变', async () => {
  // 上一条批量建了 B1 到 B6（按号排 1 到 6）。以前单独新增的排序当成 0，后台加的 C5 排到了 C1 前面
  const id = ok(await call('POST', '/bar/table/create', { ...A, body: { areaId: made.areaId, no: 'B7', seats: 2 } }), '单独建 B7')
  const list = ok(await call('GET', '/bar/table/list', A), '取桌台')
  assert.equal(list.at(-1).no, 'B7', '单独新增的排在这个区域最后')
  const sort = list.at(-1).sort
  assert.ok(sort > Math.max(...list.slice(0, -1).map((t) => t.sort)), '排序比这个区域里别的桌都大')
  ok(await call('PUT', '/bar/table/update', { ...A, body: { id, areaId: made.areaId, no: 'B7', seats: 3, status: 0 } }), '改座位数')
  const got = ok(await call('GET', '/bar/table/get', { ...A, query: { id } }), '取 B7')
  assert.equal(got.seats, 3)
  assert.equal(got.sort, sort, '改的时候没给排序，排序不变')
  ok(await call('DELETE', '/bar/table/delete', { ...A, query: { id } }), '删 B7')
})

test('B 店的列表里没有 A 店的分类、商品、区域、桌台', async () => {
  assert.equal(ok(await call('GET', '/bar/category/list', B), '取分类').length, 0)
  assert.equal(ok(await call('GET', '/bar/product/page', { ...B, query: { pageNo: 1, pageSize: 50 } }), '取商品').list.length, 0)
  assert.equal(ok(await call('GET', '/bar/area/list', B), '取区域').length, 0)
  assert.equal(ok(await call('GET', '/bar/table/list', B), '取桌台').length, 0)
})

test('B 店按编号查不到、改不了、删不了 A 店的数据', async () => {
  const p = await call('GET', '/bar/product/get', { ...B, query: { id: made.productId } })
  assert.ok(!(p.code === 0 && p.data), 'B 店不应该按编号查到 A 店的商品')
  const t = await call('GET', '/bar/table/get', { ...B, query: { id: made.tableId } })
  assert.ok(!(t.code === 0 && t.data), 'B 店不应该按编号查到 A 店的桌台')
  const bCategory = ok(await call('POST', '/bar/category/create', { ...B, body: { name: '招牌' } }), 'B 店建分类')
  const attempts = [
    ['PUT', '/bar/product/update', { body: { id: made.productId, categoryId: bCategory, name: '被改了', price: 1 } }],
    ['PUT', '/bar/product/update-status', { body: { id: made.productId, status: 2 } }],
    ['DELETE', '/bar/product/delete', { query: { id: made.productId } }],
    ['PUT', '/bar/category/update', { body: { id: made.categoryId, name: '被改了' } }],
    ['DELETE', '/bar/category/delete', { query: { id: made.categoryId } }],
    ['PUT', '/bar/table/update', { body: { id: made.tableId, areaId: made.areaId, no: 'X1', seats: 9 } }],
    ['PUT', '/bar/table/update-status', { body: { id: made.tableId, status: 1 } }],
    ['DELETE', '/bar/table/delete', { query: { id: made.tableId } }],
    ['PUT', '/bar/area/update', { body: { id: made.areaId, name: '被改了' } }],
    ['DELETE', '/bar/area/delete', { query: { id: made.areaId } }],
    ['POST', '/bar/product/create', { body: { categoryId: made.categoryId, name: '挂到别家分类下', price: 100 } }],
    ['POST', '/bar/table/create', { body: { areaId: made.areaId, no: 'Z9', seats: 2 } }]
  ]
  for (const [method, path, extra] of attempts) {
    const r = await call(method, path, { ...B, ...extra })
    assert.notEqual(r.code, 0, `B 店不应该能对 A 店的数据做这件事：${method} ${path}`)
  }
  const still = ok(await call('GET', '/bar/product/get', { ...A, query: { id: made.productId } }), 'A 店取商品')
  assert.equal(still.name, '金汤力')
  assert.equal(still.price, 6800)
  assert.equal(still.status, 0)
  const table = ok(await call('GET', '/bar/table/get', { ...A, query: { id: made.tableId } }), 'A 店取桌台')
  assert.equal(table.no, 'A3')
  assert.equal(table.status, 0)
})

test('两家店可以用同一个桌号、同一个分类名', async () => {
  const areaB = ok(await call('POST', '/bar/area/create', { ...B, body: { name: '大厅' } }), 'B 店建区域')
  ok(await call('POST', '/bar/table/create', { ...B, body: { areaId: areaB, no: 'A3', seats: 4 } }), 'B 店建 A3')
})

test('店员能看，不能改', async () => {
  // 员工页加一个店员，岗位什么都没开（"店铺"套餐里没有底座的建账号权限，小事 8 起不走底座的接口）
  const staff = await addStaff(A, '测试店员')
  assert.ok(ok(await call('GET', '/bar/category/list', staff), '店员看分类').length >= 1)
  assert.ok(ok(await call('GET', '/bar/table/list', staff), '店员看桌台').length >= 1)
  const writes = [
    ['POST', '/bar/category/create', { body: { name: '店员加的' } }],
    ['POST', '/bar/product/create', { body: { categoryId: made.categoryId, name: '店员加的', price: 100 } }],
    ['PUT', '/bar/product/update-status', { body: { id: made.productId, status: 2 } }],
    ['DELETE', '/bar/product/delete', { query: { id: made.productId } }],
    ['POST', '/bar/table/create', { body: { areaId: made.areaId, no: 'S1', seats: 2 } }],
    ['DELETE', '/bar/table/delete', { query: { id: made.tableId } }]
  ]
  for (const [method, path, extra] of writes) {
    const r = await call(method, path, { ...staff, ...extra })
    assert.notEqual(r.code, 0, `店员不应该能做这件事：${method} ${path}`)
  }
})
