// 0.9.0 Phase 4（2026-12-15）：
// #3/#11 老板看板扩展模块：
// - 桌台排行（按桌台整体消费额降序）
// - 酒水销售排行（带分类 ID/名称，扣减赠送与退品）
// - 出品状况（单品出品数量 = 销售数量 + 赠送数量，忽略退品）
// - 营销赠送金额（按营销汇总 + 商品明细下钻，且送了又退准确冲减）
// - 服务员点单业绩排行（按 orderedBy 独立于营销归属）
// - 自定义看板模块勾选显隐持久化（/bar/shop/dashboard-cards-save）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, rid } from './lib.mjs'

let ctx, A, marketer, waiter1, waiter2
let t1, t2, cat1, cat2, pCocktail, pBottle
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

before(async () => {
  ctx = await createShops(['A'], 'v90-Phase4')
  ;({ A } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'D', start: 1, count: 4, seats: 4 }), '建桌台')
  t1 = { id: ids[0], no: 'D1' }
  t2 = { id: ids[1], no: 'D2' }
  cat1 = ok(await post(A, '/bar/category/create', { name: '特调' }), '建分类1')
  cat2 = ok(await post(A, '/bar/category/create', { name: '整瓶' }), '建分类2')
  pCocktail = ok(await post(A, '/bar/product/create', { categoryId: cat1, name: '桂花尼格罗尼', price: 8000 }), '80元特调')
  pBottle = ok(await post(A, '/bar/product/create', { categoryId: cat2, name: '麦卡伦12年', price: 100000 }), '1000元整瓶')
  marketer = await addStaff(A, '营销阿杰', { canCash: true, canGift: true, giftCap: 50000 })
  waiter1 = await addStaff(A, '服务员小陈', { canCash: true, canGift: true, giftCap: 50000 })
  waiter2 = await addStaff(A, '服务员林夕', { canCash: true })
})
after(async () => { await ctx.cleanup() })

test('#3/#11 看板 5 大模块数据口径校验（桌台排行/酒水排行/出品状况/营销赠送明细/服务员点单排行）与模块勾选持久化', async () => {
  // D1 桌：归属营销阿杰，由服务员小陈点 1 瓶麦卡伦(1000元) + 3 杯特调(240元)；
  // 然后退掉 1 杯特调(不计出品/销售)，再由营销阿杰赠掉 1 杯特调(80元)；最终 D1 有效：麦卡伦 1 售(1000元)、特调 1 售(80元) + 1 赠(80元)
  const o1 = ok(await post(waiter1, '/bar/order/open', { tableId: t1.id, guests: 4, staffId: marketer.userId }), '开D1')
  ok(await post(waiter1, '/bar/order/place', {
    orderId: o1,
    items: [{ productId: pBottle, quantity: 1 }, { productId: pCocktail, quantity: 3 }],
    requestId: rid(),
  }), '小陈给D1点单')
  const d1 = ok(await get(A, '/bar/order/get', { id: o1 }), '查D1')
  const itemCock = d1.batches[0].items.find((i) => i.productId === pCocktail)
  // 老板直接退 1 杯特调（不计出品也不计销售）
  ok(await post(A, '/bar/order/void-item', { itemId: itemCock.id, quantity: 1, reason: '点多了', requestId: rid() }), '退1杯特调')
  // 营销阿杰赠送 1 杯特调（80元）
  ok(await post(marketer, '/bar/order/gift-item', { itemId: itemCock.id, quantity: 1, reason: '熟客招待', requestId: rid() }), '阿杰赠1杯特调')

  // D2 桌：由服务员林夕点 2 杯特调(160元)，另由小陈赠 1 杯特调(80元)后再退掉（验证送了又退不计入营销赠送金额）
  const o2 = ok(await post(waiter2, '/bar/order/open', { tableId: t2.id, guests: 2 }), '开D2')
  ok(await post(waiter2, '/bar/order/place', {
    orderId: o2, items: [{ productId: pCocktail, quantity: 2 }], requestId: rid(),
  }), '林夕给D2点2杯特调')
  ok(await post(waiter1, '/bar/order/place-gift', {
    orderId: o2, items: [{ productId: pCocktail, quantity: 1 }], reason: '测试赠后退', requestId: rid(),
  }), '小陈赠1杯')
  const d2 = ok(await get(A, '/bar/order/get', { id: o2 }), '查D2')
  const giftedRow = d2.batches.flatMap((b) => b.items).find((i) => i.giftQuantity === 1)
  ok(await post(A, '/bar/order/void-item', { itemId: giftedRow.id, quantity: 1, part: 'gift', reason: '不要了', requestId: rid() }), '退掉小陈那杯赠饮')

  const cards = ok(await get(A, '/bar/work/dashboard-cards', { range: 'today' }), '拉看板扩展卡片')

  // 1) 桌台排行：D1 = 1080元 排第一，D2 = 160元 排第二
  assert.equal(cards.tableRank.length, 2)
  assert.equal(cards.tableRank[0].tableNo, 'D1')
  assert.equal(cards.tableRank[0].totalAmount, 108000)
  assert.equal(cards.tableRank[1].tableNo, 'D2')
  assert.equal(cards.tableRank[1].totalAmount, 16000)

  // 2) 酒水销售排行（带分类）：麦卡伦 1000元(1份) 排第一，特调 240元(D1的1份+D2的2份=3份) 排第二
  const bottleSales = cards.productSalesRank.find((x) => x.productId === pBottle)
  const cockSales = cards.productSalesRank.find((x) => x.productId === pCocktail)
  assert.equal(bottleSales.categoryId, cat2)
  assert.equal(bottleSales.soldQty, 1)
  assert.equal(bottleSales.soldAmount, 100000)
  assert.equal(cockSales.categoryId, cat1)
  assert.equal(cockSales.soldQty, 3, '特调净销售应为 3 杯（不含退品与赠品）')
  assert.equal(cockSales.soldAmount, 24000)

  // 3) 出品状况（售 + 赠，退品不管）：特调 售3 + 赠1 = 出品4；麦卡伦 售1 + 赠0 = 出品1
  const cockOut = cards.outputStatus.find((x) => x.productId === pCocktail)
  assert.equal(cockOut.soldQty, 3)
  assert.equal(cockOut.giftQty, 1)
  assert.equal(cockOut.outputQty, 4, '出品数量必须精确等于 销售(3) + 赠送(1) = 4，忽略退品')

  // 4) 营销赠送金额 + 商品明细：只有阿杰 1 条 80元（小陈赠了又退的自动冲减为 0 不计入）
  assert.equal(cards.staffGifts.length, 1, '送了又退的赠品不得计入营销赠送金额')
  assert.equal(cards.staffGifts[0].staffId, marketer.userId)
  assert.equal(cards.staffGifts[0].totalAmount, 8000)
  assert.equal(cards.staffGifts[0].items.length, 1)
  assert.equal(cards.staffGifts[0].items[0].productName, '桂花尼格罗尼')
  assert.equal(cards.staffGifts[0].items[0].tableNo, 'D1')

  // 5) 服务员点单业绩排行（按 orderedBy，独立于 D1 的营销阿杰）：小陈 1080元 排第一，林夕 160元 排第二
  assert.equal(cards.waiterOrderRank.length, 2)
  assert.equal(cards.waiterOrderRank[0].staffId, waiter1.userId, 'D1由小陈点单，点单业绩应归小陈而非营销阿杰')
  assert.equal(cards.waiterOrderRank[0].amount, 108000)
  assert.equal(cards.waiterOrderRank[1].staffId, waiter2.userId)
  assert.equal(cards.waiterOrderRank[1].amount, 16000)

  // 6) 自定义看板模块勾选持久化
  assert.equal(cards.visibleCards, null, '默认 null 表示全部显示')
  const customList = ['hero', 'approval', 'table_team', 'staff_gift']
  ok(await post(A, '/bar/shop/dashboard-cards-save', { cards: customList }), '保存自定义看板模块')
  const cards2 = ok(await get(A, '/bar/work/dashboard-cards', { range: 'today' }), '再拉看板验证配置持久化')
  assert.deepEqual(cards2.visibleCards, customList)
  const setting = ok(await get(A, '/bar/shop/setting'), '查门店设置验证同步返回')
  assert.deepEqual(setting.dashboardCards, customList)
})
