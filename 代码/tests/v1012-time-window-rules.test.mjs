// 1.0.12 Part A（新增#3）回归测试：独立「时段品」规则表 bar_time_window_rule
// 1. 绑定分类后，该分类下现有商品与【以后新增的商品】均自动按此时段可售（时段外读菜单标 WINDOW、下单强拦）
// 2. 批量绑定具体商品、SKU 独立时段覆盖规则、停用/删除规则立即解除限制
// 3. 非管理员不可增删改、跨租户严格隔离
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, rid, addStaff } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

function hhmmShift(deltaMin) {
  const d = new Date(Date.now() + deltaMin * 60000)
  const p = (n) => String(n).padStart(2, '0')
  return `${p(d.getHours())}:${p(d.getMinutes())}`
}

let ctx, A, B, staff, areaId, tables, catA, catB, prodA1, prodB1

before(async () => {
  ctx = await createShops(['A', 'B'], 'v1012时段品回归')
  ;({ A, B } = ctx.shops)
  staff = await addStaff(A, '普通服务员', { canCash: true, canAdmin: false })
  areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'W', start: 1, count: 2, seats: 4 }), '建桌台')
  catA = ok(await post(A, '/bar/category/create', { name: '午夜小吃', sort: 1 }), '建分类A')
  catB = ok(await post(A, '/bar/category/create', { name: '特调鸡尾酒', sort: 2 }), '建分类B')
  prodA1 = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '现烤鸡翅', price: 3800 }), '建商品A1')
  prodB1 = ok(await post(A, '/bar/product/create', { categoryId: catB, name: '金汤力', price: 6800 }), '建商品B1')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('时段品绑定分类自动覆盖现有与未来新增商品 + 下单强拦 + 停用恢复 + 跨租户与权限隔离', async () => {
  // 构造一个当前必然不在其中的 1 小时窗口：[now+120m, now+180m]
  const outStart = hhmmShift(120)
  const outEnd = hhmmShift(180)
  // 普通员工无权建规则
  fail(await post(staff, '/bar/soldout/window-rules/save', {
    name: '员工越权建时段', windows: [{ start: outStart, end: outEnd }], categoryIds: [catA],
  }), '普通员工建时段规则必拦')

  // 店主新建规则绑定分类 A
  const ruleId = ok(await post(A, '/bar/soldout/window-rules/save', {
    name: '午夜专属档', windows: [{ start: outStart, end: outEnd }], categoryIds: [catA], productIds: [],
  }), '建分类A时段规则')
  assert.ok(ruleId > 0)

  // 规则生效后，再往分类 A 新增一款全新商品 prodA2（检验"以后新增此分类的商品都按时段可售"）
  const prodA2 = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '新上烤肠', price: 2800 }), '新增分类A未来新品')

  // 查菜单：prodA1 和刚新建的 prodA2 均应为 WINDOW 不可售，prodB1 正常可售
  const prods = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '查商品列表').list
  const pA1 = prods.find((x) => x.id === prodA1)
  const pA2 = prods.find((x) => x.id === prodA2)
  const pB1 = prods.find((x) => x.id === prodB1)
  assert.equal(pA1.skus[0].effectiveSoldOut, true)
  assert.equal(pA1.skus[0].soldOutReason, 'WINDOW')
  assert.equal(pA2.skus[0].effectiveSoldOut, true, '规则建立后新增到绑定分类的商品必须自动按时段估清')
  assert.equal(pA2.skus[0].soldOutReason, 'WINDOW')
  assert.equal(pB1.skus[0].effectiveSoldOut, false)

  // 开桌下单：prodA2（无 bar_sku_soldout 行）下单必须被 deductForItemsInTx 强拦！
  const oid = ok(await post(A, '/bar/order/open', { tableId: tables[0], guests: 2 }), '开桌W1')
  fail(await post(A, '/bar/order/place', {
    orderId: oid, items: [{ productId: prodA2, quantity: 1 }], requestId: rid('tw-blk'),
  }), '非可售时段下分类A新品必拦')

  // B 店跨租户查不到、改不了、删不了 A 店规则
  const bList = ok(await get(B, '/bar/soldout/window-rules', {}), 'B店查规则应为空')
  assert.equal(bList.length, 0)
  fail(await post(B, '/bar/soldout/window-rules/toggle', { id: ruleId, enabled: false }), 'B店停用A店规则必拦')
  fail(await post(B, '/bar/soldout/window-rules/delete', { id: ruleId }), 'B店删除A店规则必拦')

  // 停用规则后，prodA2 立即恢复可下单
  ok(await post(A, '/bar/soldout/window-rules/toggle', { id: ruleId, enabled: false }), '停用规则')
  ok(await post(A, '/bar/order/place', {
    orderId: oid, items: [{ productId: prodA2, quantity: 1 }], requestId: rid('tw-ok'),
  }), '停用规则后分类A新品立即恢复可下单')

  // 批量绑定具体商品 B1 到包含当前时刻的窗口 [now-60m, now+60m] -> 正常可下单
  const inStart = hhmmShift(-60)
  const inEnd = hhmmShift(60)
  const ruleB = ok(await post(A, '/bar/soldout/window-rules/save', {
    name: '全晚鸡尾酒', windows: [{ start: inStart, end: inEnd }], categoryIds: [], productIds: [prodB1],
  }), '建商品B1在售时段规则')
  ok(await post(A, '/bar/order/place', {
    orderId: oid, items: [{ productId: prodB1, quantity: 1 }], requestId: rid('tw-b1'),
  }), '当前处于可售时段内可正常下单')

  // 删除规则
  ok(await post(A, '/bar/soldout/window-rules/delete', { id: ruleB }), '删除规则B')
  ok(await post(A, '/bar/soldout/window-rules/delete', { id: ruleId }), '删除规则A')
  assert.equal(ok(await get(A, '/bar/soldout/window-rules', {}), '删后列表为空').length, 0)
})
