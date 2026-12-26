// 1.1.2 切片 1 全链路自动化测试：
// - #2a 批量加台支持前导 0（padWidth）+ 排除数字匹配补零后桌号
// - #2b 桌台改号/改区/删台空台硬拦截（在座消费/未结单/未核销预订均拦截，空台放行）+ 双店隔离
// - #2c 批量打包桌台码 ZIP（有效 PK ZIP 头、PNG 条目匹配、跨店桌台拦截）
// - #4  订单与已结单明细透传商品 unitName 与 isCombo 标记
// - #7  单次批量核销多张系统商品券只生成 1 个 BarOrderBatchDO，同时保留每张券 1:1 usedItemId 与单张退券能力
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, rid, BASE } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const del = (who, path, query) => call('DELETE', path, { ...who, query })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, B
let area1, area2, areaB
let tableB1
let catId, prodBottleId, prodComboId

before(async () => {
  ctx = await createShops(['A', 'B'], 'v112S1切片1')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'wine'])
  await setModules(ctx.root, B, ['member'])

  area1 = ok(await post(A, '/bar/area/create', { name: '大厅区', sort: 1 }), 'A建区1')
  area2 = ok(await post(A, '/bar/area/create', { name: '卡座区', sort: 2 }), 'A建区2')
  areaB = ok(await post(B, '/bar/area/create', { name: 'B店区', sort: 1 }), 'B建区')
  tableB1 = ok(await post(B, '/bar/table/create', { areaId: areaB, no: 'B01', seats: 4, sort: 1 }), 'B建桌')

  catId = ok(await post(A, '/bar/category/create', { name: '精酿啤酒', sort: 1 }), 'A建分类')
  prodBottleId = ok(await post(A, '/bar/product/create', {
    categoryId: catId, name: '科罗娜', unitName: '打', price: 18000, status: 0, sort: 1,
  }), 'A建单品自定义单位')
  prodComboId = ok(await post(A, '/bar/product/create', {
    categoryId: catId, name: '微醺双人套餐', productType: 1, unitName: '套', price: 28800, status: 0, sort: 2,
    comboGroups: [{
      name: '主酒水', groupType: 1, pickQty: 0, sort: 1,
      items: [{ productId: prodBottleId, qty: 1, isDefault: true, sort: 1 }],
    }],
  }), 'A建店内套餐')
})

after(async () => {
  if (ctx) await ctx.cleanup()
})

test('#2a 批量加台支持前导 0 补零且排除数字生效', async () => {
  const ids = ok(await post(A, '/bar/table/batch-create', {
    areaId: area1, prefix: 'V', start: 1, end: 5, padWidth: 2, excludeDigits: '4', seats: 4, minSpend: 50000,
  }), '前导0批量加台')
  assert.equal(ids.length, 4, '01..05 排除 4 应生成 4 张桌台')
  const list = ok(await get(A, '/bar/table/list', { areaId: area1 }), '查区域1桌台')
  const nos = list.filter((t) => ids.includes(t.id)).map((t) => t.no)
  assert.deepEqual(nos, ['V01', 'V02', 'V03', 'V05'])
})

test('#2b 桌台改号/改区/删台严格校验空台（在座/预订均拦截，空台放行）', async () => {
  const tid = ok(await post(A, '/bar/table/create', { areaId: area1, no: 'T01', seats: 4, minSpend: 0 }), '建测试桌T01')

  // 1) 开台在座：改桌号、改区域、删台均应拦截
  const oid = ok(await post(A, '/bar/order/open', { tableId: tid, guests: 2 }), '开台T01')
  const rRenameBusy = await put(A, '/bar/table/update', { id: tid, areaId: area1, no: 'T01X', seats: 4, minSpend: 0 })
  fail(rRenameBusy, '在座改桌号')
  assert.match(String(rRenameBusy.msg || ''), /空台/)

  const rAreaBusy = await put(A, '/bar/table/update', { id: tid, areaId: area2, no: 'T01', seats: 4, minSpend: 0 })
  fail(rAreaBusy, '在座改区域')

  const rDelBusy = await del(A, '/bar/table/delete', { id: tid })
  fail(rDelBusy, '在座删桌台')

  // 仅改人数/低消在座仍允许
  ok(await put(A, '/bar/table/update', { id: tid, areaId: area1, no: 'T01', seats: 6, minSpend: 80000 }), '在座仅改人数与低消')

  // 2) 撤台变空台后：有未核销预订仍应拦截改号/删台
  ok(await post(A, '/bar/order/cancel', { id: oid }), '撤台恢复空台')
  const resId = ok(await post(A, '/bar/reserve/create', {
    tableId: tid, name: '王先生', phone: '13800138001',
    guests: 4, arriveTime: '21:00', deposit: 0, requestId: rid(),
  }), '建预订锁台')
  const rDelRes = await del(A, '/bar/table/delete', { id: tid })
  fail(rDelRes, '有未核销预订删桌台')
  assert.match(String(rDelRes.msg || ''), /预订/)

  // 取消预订后真正空台：改号、改区域、删除全部放行
  ok(await post(A, '/bar/reserve/cancel', { id: resId, forfeit: false }), '取消预订')
  ok(await put(A, '/bar/table/update', { id: tid, areaId: area2, no: 'T01-NEW', seats: 6, minSpend: 80000 }), '空台改号改区')
  const afterEdit = ok(await get(A, '/bar/table/get', { id: tid }), '查改后桌台')
  assert.equal(afterEdit.no, 'T01-NEW')
  assert.equal(afterEdit.areaId, area2)
  ok(await del(A, '/bar/table/delete', { id: tid }), '空台删除')
})

test('#2c 桌台码 ZIP 打包接口返回合法 ZIP 且隔离跨店桌台', async () => {
  const list = ok(await get(A, '/bar/table/list', { areaId: area1 }), '查区域1桌台')
  const pickIds = list.slice(0, 2).map((t) => t.id)
  assert.ok(pickIds.length >= 2)

  const resp = await fetch(`${BASE}/bar/table/qr-zip?ids=${pickIds.join(',')}`, {
    headers: { Authorization: `Bearer ${A.token}`, 'tenant-id': String(A.tenantId) },
  })
  assert.equal(resp.status, 200, `ZIP 下载 HTTP 状态应为 200，实际 ${resp.status}`)
  assert.match(resp.headers.get('content-type') || '', /application\/zip/)
  const buf = Buffer.from(await resp.arrayBuffer())
  assert.ok(buf.length > 500, 'ZIP 字节大小异常偏小')
  assert.equal(buf[0], 0x50, 'ZIP 魔数 P')
  assert.equal(buf[1], 0x4b, 'ZIP 魔数 K')
  // 验证 ZIP 内含至少 2 个 .png 文件名条目
  const rawStr = buf.toString('latin1')
  const pngMatches = rawStr.match(/\.png/g) || []
  assert.ok(pngMatches.length >= 2, `ZIP 内应含至少 2 个 PNG 条目，实际 ${pngMatches.length}`)

  // 跨店桌台拦截（A 试图打包 B 的桌台）
  const crossResp = await fetch(`${BASE}/bar/table/qr-zip?ids=${tableB1}`, {
    headers: { Authorization: `Bearer ${A.token}`, 'tenant-id': String(A.tenantId) },
  })
  const crossJson = await crossResp.json().catch(() => null)
  assert.ok(!crossResp.ok || (crossJson && crossJson.code !== 0), '跨店打包桌台码应被拦截')
})

test('#4 订单详情与已结单透传单品 unitName 与套餐 isCombo/unitName', async () => {
  const tid = ok(await post(A, '/bar/table/create', { areaId: area2, no: 'U01', seats: 4 }), '建桌U01')
  const oid = ok(await post(A, '/bar/order/open', { tableId: tid, guests: 2 }), '开台U01')
  ok(await post(A, '/bar/order/place', {
    orderId: oid,
    requestId: rid('u4'),
    items: [
      { productId: prodBottleId, quantity: 1 },
      { productId: prodComboId, quantity: 1 },
    ],
  }), '下单单品与套餐')

  const detail = ok(await get(A, '/bar/order/get', { id: oid }), '查订单详情')
  const items = detail.batches.flatMap((b) => b.items).filter((i) => i.kind !== 2)
  const bottleRow = items.find((i) => i.productId === prodBottleId)
  const comboRow = items.find((i) => i.productId === prodComboId)
  assert.equal(bottleRow.unitName, '打', '单品明细应透传自定义单位「打」')
  assert.equal(comboRow.isCombo, true, '套餐明细应标记 isCombo=true')
  assert.equal(comboRow.unitName, '套', '套餐明细应透传单位「套」')

  // 现金结清后验证 closed-list 的 ClosedLine 也透传 unitName / isCombo
  ok(await post(A, '/bar/pay/pay', { orderId: oid, method: 3, amount: 46800, clearTable: true, requestId: rid() }), '现金结清')
  const closed = ok(await get(A, '/bar/order/closed-list'), '查今日已结单')
  const hit = closed.find((x) => x.id === oid)
  assert.ok(hit, '应找到已结单')
  const clBottle = hit.lines.find((l) => l.name === '科罗娜')
  const clCombo = hit.lines.find((l) => l.name === '微醺双人套餐')
  assert.equal(clBottle.unitName, '打')
  assert.equal(clCombo.unitName, '套')
  assert.equal(clCombo.isCombo, true)

  // P1-1 回归：多规格商品（默认 SKU「瓶」、次 SKU「杯」）点次 SKU 必须透传「杯」而非默认「瓶」；默认「份」套餐置 null 统一兜底「套」
  const prodWhiskyId = ok(await post(A, '/bar/product/create', {
    categoryId: catId, name: '麦卡伦12年', unitName: '瓶', price: 128000, status: 0, sort: 3,
    skus: [
      { name: '瓶', unitName: '瓶', price: 128000, isDefault: true, isWholeBottle: true, unitRatio: 1, sellable: true, status: 0, sort: 1 },
      { name: '杯', unitName: '杯', price: 10000, isDefault: false, isWholeBottle: false, unitRatio: 1, sellable: true, status: 0, sort: 2 },
    ],
  }), '建多规格威士忌')
  const wDetail = ok(await get(A, '/bar/product/get', { id: prodWhiskyId }), '查威士忌规格')
  const cupSkuId = wDetail.skus.find((s) => s.name === '杯').id
  const prodDefComboId = ok(await post(A, '/bar/product/create', {
    categoryId: catId, name: '默认单位套餐', productType: 1, unitName: '份', price: 19900, status: 0, sort: 4,
    comboGroups: [{
      name: '酒水', groupType: 1, pickQty: 0, sort: 1,
      items: [{ productId: prodBottleId, qty: 1, isDefault: true, sort: 1 }],
    }],
  }), '建默认份单位套餐')
  const tid2 = ok(await post(A, '/bar/table/create', { areaId: area2, no: 'U02', seats: 4 }), '建桌U02')
  const oid2 = ok(await post(A, '/bar/order/open', { tableId: tid2, guests: 2 }), '开台U02')
  ok(await post(A, '/bar/order/place', {
    orderId: oid2, requestId: rid(),
    items: [
      { productId: prodWhiskyId, skuId: cupSkuId, quantity: 1 },
      { productId: prodDefComboId, quantity: 1 },
    ],
  }), '下单多规格次SKU与默认份套餐')
  const d2 = ok(await get(A, '/bar/order/get', { id: oid2 }), '查U02详情')
  const items2 = d2.batches.flatMap((b) => b.items).filter((i) => i.kind !== 2)
  assert.equal(items2.find((i) => i.productId === prodWhiskyId).unitName, '杯', '多规格次 SKU 应透传「杯」而非默认「瓶」')
  assert.equal(items2.find((i) => i.productId === prodDefComboId).unitName, null, '默认「份」套餐 unitName 应为 null 交给前端统一兜底「套」')
  ok(await post(A, '/bar/pay/pay', { orderId: oid2, method: 3, amount: 29900, clearTable: true, requestId: rid() }), 'U02结清')
  const closed2 = ok(await get(A, '/bar/order/closed-list'), '查U02已结单')
  const hit2 = closed2.find((x) => x.id === oid2)
  assert.equal(hit2.lines.find((l) => l.name === '麦卡伦12年').unitName, '杯')
  assert.equal(hit2.lines.find((l) => l.name === '默认单位套餐').isCombo, true)
})

test('#7 单次批量核销多张系统商品券只生成 1 个订单批次，且保留单张退券与幂等重放', async () => {
  const tid = ok(await post(A, '/bar/table/create', { areaId: area2, no: 'C01', seats: 4 }), '建桌C01')
  const oid = ok(await post(A, '/bar/order/open', { tableId: tid, guests: 2 }), '开台C01')

  const tplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '赠科罗娜券', couponType: 1, totalStock: 100,
    productId: prodBottleId,
    items: [{ productId: prodBottleId, productName: '科罗娜', quantity: 1 }],
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    maxPerTable: 10, allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), '建商品券模板')
  const cardId = ok(await post(A, '/bar/member/create', {
    name: '测试会员', phone: '13900139007',
  }), '建会员卡')
  ok(await post(A, '/bar/member/coupon-issue', {
    cardIds: [cardId], items: [{ templateId: tplId, quantity: 3 }], requestId: rid(),
  }), '手工发3张券')
  const coupons = ok(await get(A, '/bar/member/coupons', { phone: '13900139007' }), '查会员券')
  const codes = coupons.filter((c) => c.status === 0).slice(0, 3).map((c) => c.code)
  assert.equal(codes.length, 3)

  // 一次验券操作核销 3 张券
  const verifyRid = rid()
  ok(await post(A, '/bar/order/groupon-scan-verify', {
    orderId: oid, code: codes[0], codes, requestId: verifyRid,
  }), '一次核销3张系统券')

  // 幂等重放同 requestId 必须原样成功且不新增批次
  ok(await post(A, '/bar/order/groupon-scan-verify', {
    orderId: oid, code: codes[0], codes, requestId: verifyRid,
  }), '幂等重放3张系统券')

  const detail = ok(await get(A, '/bar/order/get', { id: oid }), '查订单详情')
  assert.equal(detail.batches.length, 1, '一次验券操作应只生成 1 个订单批次')
  const batchItems = detail.batches[0].items.filter((i) => i.kind !== 2)
  assert.equal(batchItems.length, 3, '该批次内保留 3 条一对一绑定 usedItemId 的明细行')
  assert.ok(batchItems.every((i) => i.memberCoupon === true), '每条均标 memberCoupon=true')

  // 单退其中 1 张券：剩余 2 张仍有效且不受影响
  ok(await post(A, '/bar/order/void-submit', {
    itemId: batchItems[0].id, quantity: 1, reason: '客人少喝一打', requestId: rid(),
  }), '单退其中1张券')
  const detailAfter = ok(await get(A, '/bar/order/get', { id: oid }), '退1张后查详情')
  const afterItems = detailAfter.batches[0].items.filter((i) => i.kind !== 2)
  const activeCnt = afterItems.filter((i) => (i.quantity - (i.voidQuantity || 0)) > 0).length
  const voidCnt = afterItems.filter((i) => (i.voidQuantity || 0) > 0).length
  assert.equal(activeCnt, 2, '剩余 2 张券应仍有效')
  assert.equal(voidCnt, 1, '仅退掉 1 张券')
})
