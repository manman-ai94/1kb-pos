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

test('1.0.12 Part B1（新增#5c）：批量新增桌台支持起止号、前后缀、排除数字(4,7)、人数与低消，撞号原子回滚', async () => {
  const ids = ok(await post(A, '/bar/table/batch-create', {
    areaId, prefix: 'K', suffix: '座', start: 1, end: 10, excludeDigits: '4,7', seats: 2, minSpend: 80000,
  }), '批量建台排除4与7')
  assert.equal(ids.length, 8, '1..10 跳过 4 和 7 应正好生成 8 张')
  const list = ok(await get(A, '/bar/table/list', { areaId }), '查区域桌台')
  const nos = list.filter((t) => ids.includes(t.id)).map((t) => t.no)
  assert.deepEqual(nos, ['K1座', 'K2座', 'K3座', 'K5座', 'K6座', 'K8座', 'K9座', 'K10座'])
  const k1 = list.find((t) => t.no === 'K1座')
  assert.equal(k1.seats, 2)
  assert.equal(k1.minSpend, 80000)

  // 含已存在桌号 K10座 的批量请求必须整批回滚（不创建 K11座）
  fail(await post(A, '/bar/table/batch-create', {
    areaId, prefix: 'K', suffix: '座', start: 10, end: 12, excludeDigits: '', seats: 2, minSpend: 0,
  }), '撞号整批回滚')
  const listAfter = ok(await get(A, '/bar/table/list', { areaId }), '回滚后查桌台')
  assert.equal(listAfter.some((t) => t.no === 'K11座'), false, '撞号回滚不得残留新桌')
})

test('1.0.12-rc2 回归：P2-2 setSkuSoldout 回包合并规则时段 + P2-3 批量建台 count 分支应用 excludeDigits', async () => {
  const outStart = hhmmShift(120)
  const outEnd = hhmmShift(180)
  const ridRule = ok(await post(A, '/bar/soldout/window-rules/save', {
    name: 'rc2回包合并验证', windows: [{ start: outStart, end: outEnd }], categoryIds: [catB], productIds: [],
  }), '建分类B非可售时段规则')
  const prods = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '查B1 SKU').list
  const skuB1 = prods.find((x) => x.id === prodB1).skus[0].id
  const setResp = ok(await post(A, '/bar/soldout/set', { skuId: skuB1, mode: 0 }), '调setSkuSoldout恢复正常估清')
  assert.equal(setResp.soldOut, true, 'P2-2：命中分类非可售时段规则时，setSkuSoldout回包必须仍为soldOut=true')
  assert.equal(setResp.reason, 'WINDOW', 'P2-2：回包原因必须为WINDOW')
  ok(await post(A, '/bar/soldout/window-rules/delete', { id: ridRule }), '清理规则')

  // P2-3：旧 count 分支传 excludeDigits:"4,7" 也应跳过 4 与 7
  const cIds = ok(await post(A, '/bar/table/batch-create', {
    areaId, prefix: 'C', start: 1, count: 6, excludeDigits: '4,7', seats: 2,
  }), 'count分支带excludeDigits建6桌')
  assert.equal(cIds.length, 6)
  const tList = ok(await get(A, '/bar/table/list', { areaId }), '查桌台')
  const nos = cIds.map((id) => tList.find((t) => t.id === id).no)
  assert.deepEqual(nos, ['C1', 'C2', 'C3', 'C5', 'C6', 'C8'], 'count分支必须同步跳过含4和7的序号')
})
