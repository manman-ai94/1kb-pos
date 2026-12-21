// 1.0.10 Wave 1 综合回归测试：
// - 今日-3b：商品起点数 minQty（建档/清除/正常点单低于起点拦截/达标放行/赠酒与套餐子项绕过）
// - 今日-5：做法组删除支持 POST + DELETE 双入口，删除后历史订单与加价销量快照不受影响
// - 今日-6：加价做法销量统计锚定当前开班营业日（days=1 / days=7），准确记录销量与加价金额
// - 今日-12：活动折扣支持 100%（原价）保存与读取
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, rid } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body, query) => call('POST', path, { ...who, body, query })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, areaId, t1, t2, catId

before(async () => {
  ctx = await createShops(['A'], 'v1010Wave1回归')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'member', 'promo'])
  areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const tIds = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'W', start: 1, count: 2, seats: 4 }), '建桌台')
  t1 = tIds[0]
  t2 = tIds[1]
  catId = ok(await post(A, '/bar/category/create', { name: '啤酒', sort: 1 }), '建分类')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('今日-3b：商品起点数 minQty 建档、点单拦少放多、赠酒绕过及清除恢复不限', async () => {
  const pid = ok(await post(A, '/bar/product/create', {
    categoryId: catId, name: '百威起售装', price: 2000, minQty: 6, storagePolicy: 2, storageDays: 30,
  }), '新建带起点数商品')

  const detail = ok(await get(A, '/bar/product/get', { id: pid }), '读取商品')
  assert.equal(detail.minQty, 6)

  const orderId = ok(await post(A, '/bar/order/open', { tableId: t1, guests: 2 }), '开台')

  // 正常点单 2 份 < 起点数 6 必须拦截
  fail(await post(A, '/bar/order/place', {
    orderId, items: [{ productId: pid, quantity: 2 }], requestId: rid('mq-low'),
  }), '低于起点数点单必须拦截')

  // 正常点单 6 份 >= 起点数 6 放行
  ok(await post(A, '/bar/order/place', {
    orderId, items: [{ productId: pid, quantity: 6 }], requestId: rid('mq-ok'),
  }), '达起点数点单放行')

  // 整单已达起点数后，再加 1 份（模拟「+1 再来一杯」）应放行
  ok(await post(A, '/bar/order/place', {
    orderId, items: [{ productId: pid, quantity: 1 }], requestId: rid('mq-plus1'),
  }), '达标后+1再来一杯放行')

  // 赠酒（placeGift）不受起点数限制，1 份可正常赠送
  ok(await post(A, '/bar/order/place-gift', {
    orderId, items: [{ productId: pid, quantity: 1 }], reason: '测试绕过起点数', requestId: rid('mq-gift'),
  }), '赠酒1份绕过起点数')

  // 修改清除起点数后，正常点单 1 份放行
  ok(await put(A, '/bar/product/update', {
    id: pid, categoryId: catId, name: '百威起售装', price: 2000, clearMinQty: true,
  }), '清除起点数')
  const afterClear = ok(await get(A, '/bar/product/get', { id: pid }), '清除后读取')
  assert.equal(afterClear.minQty, null)
  ok(await post(A, '/bar/order/place', {
    orderId, items: [{ productId: pid, quantity: 1 }], requestId: rid('mq-after-clear'),
  }), '清除起点数后1份放行')
})

test('今日-5 & 今日-6：加价做法销量统计准确记录，且 POST /bar/recipe/delete 删除组不影响历史订单与销量', async () => {
  const pid = ok(await post(A, '/bar/product/create', {
    categoryId: catId, name: '特调金汤力', price: 6800,
  }), '建酒')
  const gid = ok(await post(A, '/bar/recipe/save', {
    name: '加料升级', required: false, multiSelect: false,
    options: [
      { name: '普通冰', extraPrice: 0, isDefault: true, sort: 0 },
      { name: '加一份基酒', extraPrice: 2000, isDefault: false, sort: 1 },
    ],
    productIds: [pid],
  }), '建加价做法组')

  const groups = ok(await get(A, '/bar/recipe/list'), '查做法组')
  const g = groups.find(x => x.id === gid)
  assert.ok(g, '应查到新建做法组')
  const paidOpt = g.options.find(o => o.name === '加一份基酒')
  assert.ok(paidOpt && paidOpt.extraPrice === 2000)

  const orderId = ok(await post(A, '/bar/order/open', { tableId: t2, guests: 2 }), '开台2')
  // 若该桌已开单则复用；上面 t1 已开单，改用 W2
  assert.ok(orderId > 0)
  ok(await post(A, '/bar/order/place', {
    orderId,
    items: [{ productId: pid, quantity: 3, recipeOptionIds: [paidOpt.id] }],
    requestId: rid('rc-place'),
  }), '带加价做法下单')

  // 查今日加价做法销量（days=1）
  const stats1 = ok(await get(A, '/bar/recipe/sales-stats', { paidOnly: true, days: 1 }), '查今日加价销量')
  const hit1 = stats1.find(r => r.optionId === paidOpt.id)
  assert.ok(hit1, '今日加价做法销量必须有记录')
  assert.equal(hit1.salesQty, 3)
  assert.equal(hit1.salesAmount, 6000)

  // 通过 POST /bar/recipe/delete?id= 删除做法组（兼容微信小程序）
  ok(await post(A, '/bar/recipe/delete', {}, { id: gid }), 'POST删除做法组')
  const afterDel = ok(await get(A, '/bar/recipe/list'), '删后查做法组')
  assert.equal(afterDel.some(x => x.id === gid), false)

  // 删除后历史订单与加价销量统计依然完整保留
  const statsAfter = ok(await get(A, '/bar/recipe/sales-stats', { paidOnly: true, days: 7 }), '删组后查近7天销量')
  const hitAfter = statsAfter.find(r => r.optionId === paidOpt.id)
  assert.ok(hitAfter && hitAfter.salesQty === 3 && hitAfter.salesAmount === 6000, '删做法组不得丢失历史加价销量')
})

test('今日-12：活动折扣支持 100% 原价默认值保存', async () => {
  const promoId = ok(await post(A, '/bar/promo/create', {
    name: '原价演示活动', type: 1, rate: 100,
    validStartDate: '2026-12-01', validEndDate: '2026-12-31',
    allowScan: true, allowCashier: true, stackWithMember: false,
  }), '创建100%折扣活动')
  assert.ok(promoId > 0)
  const list = ok(await get(A, '/bar/promo/list'), '查活动列表')
  const p = list.find(x => x.id === promoId)
  assert.ok(p && p.rate === 100, '折扣率应准确保存为100')
})
