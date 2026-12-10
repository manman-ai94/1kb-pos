// 整改简报以后（用户 2026-12-01 定的小事 4）：后台酒单页超过 200 款也要全部显示。
// 后端的商品列表（/bar/product/page）一页最多 200 款（底座 PageParam 定的上限，没改）：超过的往后翻页取，
// 店铺后台照 admin-web/src/api/bar 的 getAllProducts 一页一页取完。这里核对后端这边：翻页取得全、不重不漏，一页超过 200 款报错。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops } from './lib.mjs'

let ctx, A, B
const ids = []
const COUNT = 205

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const page = (who, pageNo, pageSize) => call('GET', '/bar/product/page', { ...who, query: { pageNo, pageSize } })

before(async () => {
  ctx = await createShops(['A', 'B'], '大酒单测试')
  ;({ A, B } = ctx.shops)
  const cat = ok(await call('POST', '/bar/category/create', { ...A, body: { name: '威士忌' } }), '建分类')
  // 一次并发 10 款，205 款不用等太久
  for (let i = 0; i < COUNT; i += 10) {
    const batch = []
    for (let k = i; k < Math.min(COUNT, i + 10); k++) {
      batch.push(call('POST', '/bar/product/create', { ...A, body: { categoryId: cat, name: `酒款 ${String(k + 1).padStart(3, '0')}`, price: 1000 + k } }))
    }
    for (const r of await Promise.all(batch)) ids.push(ok(r, '建商品'))
  }
})
after(async () => { await ctx.cleanup() })

test('205 款：第一页 200 款、第二页 5 款，总数 205；两页合起来一款不少、不重复', async () => {
  const p1 = ok(await page(A, 1, 200), '第一页')
  const p2 = ok(await page(A, 2, 200), '第二页')
  assert.deepEqual([p1.list.length, p2.list.length, p1.total, p2.total], [200, 5, COUNT, COUNT])
  const got = [...p1.list, ...p2.list].map((x) => x.id)
  assert.equal(new Set(got).size, COUNT, '不重复')
  assert.deepEqual([...got].sort((a, b) => a - b), [...ids].sort((a, b) => a - b), '一款不少')
  // 别家店看不到
  assert.equal(ok(await page(B, 1, 200), 'B 店取').total, 0)
})

test('一页最多 200 款：要 201 款报错（店铺后台一页一页取）', async () => {
  assert.notEqual((await page(A, 1, 201)).code, 0)
})
