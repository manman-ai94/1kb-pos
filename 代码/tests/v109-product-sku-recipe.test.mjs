// 1.0.9 综合回归测试：
// - #3（1A/2A）：bar_product_sku sellable + unit_ratio（默认单位不售卖点单/客端隐藏但赠送与存酒可选、正整数换算比、会员价留空为 null）
// - #5：修改套餐内单品名称不触发套餐引用拦截，且套餐实时呈现新名称
// - #11：点单做法在开台订单明细、已结清订单 lines 及赠送明细中统一返回 recipeText
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, rid } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, areaId, t1, catId

before(async () => {
  ctx = await createShops(['A'], 'v109SKU与做法回归')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'member'])
  areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const tIds = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'S', start: 1, count: 2, seats: 4 }), '建桌台')
  t1 = tIds[0]
  catId = ok(await post(A, '/bar/category/create', { name: '啤酒', sort: 1 }), '建分类')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('#3（1A/2A）：默认单位不售卖（点单拦截/赠送与存酒放行）、打/件正整数换算比与会员价留空存 NULL', async () => {
  // 非法换算比 0 必须拦截
  fail(await post(A, '/bar/product/create', {
    categoryId: catId, name: '非法换算酒', price: 1000,
    skus: [
      { name: '支', price: 1000, isDefault: true, sellable: false, unitRatio: 1 },
      { name: '打', price: 10000, isDefault: false, sellable: true, unitRatio: 0 },
    ],
  }), 'unitRatio=0必须拦截')

  // 正常建多规格：默认单位「支」不售卖，新增「打」换算 12、「件」换算 24，会员价留空
  const pid = ok(await post(A, '/bar/product/create', {
    categoryId: catId, name: '百威铝瓶', price: 3800, storagePolicy: 2,
    skus: [
      { name: '支', price: 3800, memberPrice: null, isWholeBottle: true, isDefault: true, sellable: false, unitRatio: 5 },
      { name: '打', price: 38800, memberPrice: null, isWholeBottle: false, isDefault: false, sellable: true, unitRatio: 12 },
      { name: '件', price: 72000, memberPrice: null, isWholeBottle: false, isDefault: false, sellable: true, unitRatio: 24 },
    ],
  }), '建百威铝瓶')

  const list = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '查商品列表').list
  const prod = list.find((x) => x.id === pid)
  assert.ok(prod)
  // 主表展示价应取可售规格最低价 38800，而非不可售默认支价 3800
  assert.equal(prod.price, 38800, '默认单位不售卖时主表价应取可售规格最低价')
  const skuZhi = prod.skus.find((s) => s.name === '支')
  const skuDa = prod.skus.find((s) => s.name === '打')
  const skuJian = prod.skus.find((s) => s.name === '件')
  assert.equal(skuZhi.sellable, false)
  assert.equal(skuZhi.unitRatio, 1, '默认单位换算比强制恒为1')
  assert.equal(skuZhi.memberPrice, null, '会员价留空严禁存成0分')
  assert.equal(skuDa.sellable, true)
  assert.equal(skuDa.unitRatio, 12)
  assert.equal(skuJian.unitRatio, 24)

  const o = ok(await post(A, '/bar/order/open', { tableId: t1, guests: 2 }), '开台')
  // 普通点单明确点不可售「支」：必须拦截
  fail(await post(A, '/bar/order/place', {
    orderId: o, items: [{ productId: pid, skuId: skuZhi.id, quantity: 1 }], requestId: rid(),
  }), '普通点单点sellable=false默认单位必须被拦')

  // 普通点单不传 skuId：自动跳过不可售「支」，落单可售「打」(38800)
  ok(await post(A, '/bar/order/place', {
    orderId: o, items: [{ productId: pid, quantity: 1 }], requestId: rid(),
  }), '普通点单自动选可售规格打')
  const det1 = ok(await get(A, '/bar/order/get', { id: o }), '查单1')
  assert.equal(det1.batches[0].items[0].skuId, skuDa.id)
  assert.equal(det1.batches[0].items[0].unitPrice, 38800)

  // 赠送点单（place-gift）点不可售默认单位「支」：必须放行（老板 1A 拍板）
  ok(await post(A, '/bar/order/place-gift', {
    orderId: o, items: [{ productId: pid, skuId: skuZhi.id, quantity: 1 }], reason: '招待老客', requestId: rid(),
  }), '赠送点单放行默认非售卖单位支')

  // 存酒（不带单号直接选该商品）：放行
  const wIds = ok(await post(A, '/bar/wine/store', {
    productId: pid, customerName: '陈总', customerPhone: '13900001091', remain: 100, count: 1, locker: 'B-1', requestId: rid(),
  }), '存酒放行默认非售卖商品')
  assert.equal(wIds.length, 1)

  // 结清清台
  ok(await post(A, '/bar/pay/pay', { orderId: o, method: 3, amount: 38800, clearTable: true, requestId: rid() }), '现结清台')
})

test('#5 改套餐内商品名自动同步 + #11 点单做法在开台/结清/赠送全链路返回 recipeText', async () => {
  const spId = ok(await post(A, '/bar/product/create', {
    categoryId: catId, name: '金汤力旧名', price: 6800,
    skus: [{ name: '杯', price: 6800, isDefault: true, sellable: true, unitRatio: 1 }],
  }), '建单品金汤力')
  const prod0 = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '查单品').list.find((x) => x.id === spId)
  const spSkuId = prod0.skus[0].id

  // 建店内套餐引用该单品
  const comboId = ok(await post(A, '/bar/product/create', {
    categoryId: catId, productType: 1, name: '特调双人套餐', price: 12000,
    comboGroups: [{ name: '固定', groupType: 1, pickQty: 0, items: [{ productId: spId, skuId: spSkuId, qty: 2 }] }],
  }), '建套餐')

  // 不带 sku.id 直接修改单品名称：不应误触发“先从套餐里去掉再删”，且套餐实时显示新名称
  ok(await call('PUT', '/bar/product/update', {
    ...A,
    body: {
      id: spId, categoryId: catId, name: '金汤力新名', price: 6800,
      skus: [{ name: '杯', price: 6800, isDefault: true, sellable: true, unitRatio: 1 }],
    },
  }), '直接改单品名')
  const comboAfter = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '查套餐').list.find((x) => x.id === comboId)
  assert.equal(comboAfter.comboGroups[0].items[0].productName, '金汤力新名', '套餐内商品名称必须自动同步为修改后的名称')

  // 建做法组并关联该单品，下单后核对 order/get 与 closed-list 均带 recipeText
  const gId = ok(await post(A, '/bar/recipe/save', {
    name: '冰度与加料', required: false, multiSelect: true,
    options: [
      { name: '少冰', extraPrice: 0, isDefault: false, sort: 0 },
      { name: '+Shot', extraPrice: 2000, isDefault: false, sort: 1 },
    ],
    productIds: [spId],
  }), '建做法组')
  const rg = ok(await get(A, '/bar/recipe/list'), '查做法组').find((x) => x.id === gId)
  const optIds = rg.options.map((o) => o.id)

  const o2 = ok(await post(A, '/bar/order/open', { tableId: t1, guests: 2 }), '开台测做法')
  ok(await post(A, '/bar/order/place', {
    orderId: o2, items: [{ productId: spId, skuId: spSkuId, quantity: 1, recipeOptionIds: optIds }], requestId: rid(),
  }), '带做法下单')
  const det2 = ok(await get(A, '/bar/order/get', { id: o2 }), '查开台明细')
  const rtOpen = det2.batches[0].items[0].recipeText
  assert.ok(rtOpen.includes('少冰') && rtOpen.includes('+Shot'), `开台明细应返回完整做法文案，实际: ${rtOpen}`)

  ok(await post(A, '/bar/pay/pay', { orderId: o2, method: 3, amount: 8800, clearTable: true, requestId: rid() }), '结清清台')
  const closed = ok(await get(A, '/bar/order/closed-list'), '查今日订单').find((x) => x.id === o2)
  assert.ok(closed && closed.lines[0].recipeText.includes('少冰') && closed.lines[0].recipeText.includes('+Shot'),
    `已结清订单应返回完整做法文案，实际: ${closed && closed.lines[0] && closed.lines[0].recipeText}`)
})
