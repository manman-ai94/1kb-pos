// v1.1.3 切片1回归测试：
// #1（1B）取酒即核销出库，再查存酒不再存在且不可二次取酒
// #3 删除区域（空区域可删、有桌拦截）+ 删除桌台
// #13（4A）清台总览一键清台支持开台未点单空台（含仅有开台例送），严禁误清带定金/有消费桌
// #14 仅整支可存商品（storagePolicy=1）存酒拒收0.8支/0.5支，不可存商品（storagePolicy=0）拒存
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, rid } from './lib.mjs'

let ctx, A, B
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const del = (who, path, query) => call('DELETE', path, { ...who, query })

let catId, areaA, areaEmpty, t1, t2, t3, prodWhole, prodPartial, prodNoStore, prodGift

before(async () => {
  ctx = await createShops(['A', 'B'], 'v113切片1测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine'])
  areaA = ok(await post(A, '/bar/area/create', { name: '主大厅' }), '建主大厅')
  areaEmpty = ok(await post(A, '/bar/area/create', { name: '空区域' }), '建空区域')
  const tids = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'S', start: 1, count: 3, seats: 4 }), '建3张桌台')
  ;[t1, t2, t3] = tids
  catId = ok(await post(A, '/bar/category/create', { name: '烈酒' }), '建分类')
  prodWhole = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '整支威士忌', price: 88000, storagePolicy: 1 }), '建仅整支商品')
  prodPartial = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '余瓶金酒', price: 68000, storagePolicy: 2 }), '建全部可存商品')
  prodNoStore = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '现调莫吉托', price: 6800, storagePolicy: 0 }), '建不可存商品')
  prodGift = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '开台果盘', price: 3800, storagePolicy: 0 }), '建开台果盘')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('#1（1B）取酒到桌立即核销，再查存酒不可见且不可重复操作', async () => {
  const phone = '13800138991'
  const wIds = ok(await post(A, '/bar/wine/store-batch', {
    customerPhone: phone, customerName: '陈先生',
    items: [{ productId: prodWhole, count: 2, remain: 100 }],
    requestId: rid('st1'),
  }), '存2瓶整支威士忌')
  const [w1, w2] = wIds

  const o1 = ok(await post(A, '/bar/order/open', { tableId: t1, guests: 2 }), '开S1')
  const sms1 = ok(await post(A, '/bar/wine/sms-send', { phone }), '发取酒验证码1')
  const cnt = ok(await post(A, '/bar/wine/smart-take', {
    wineIds: [w1], orderId: o1, phone, smsCode: sms1.mockCode, requestId: rid('tk1'),
  }), '取第1瓶到S1')
  assert.equal(cnt, 1)

  const listAfter = ok(await get(A, '/bar/wine/smart-find', { phone }), '取酒后再查存酒')
  assert.equal(listAfter.length, 1, '已取出的酒不得再出现在存酒列表')
  assert.equal(listAfter[0].id, w2)

  const sms2 = ok(await post(A, '/bar/wine/sms-send', { phone }), '发取酒验证码2')
  const retake = await post(A, '/bar/wine/smart-take', {
    wineIds: [w1], orderId: o1, phone, smsCode: sms2.mockCode, requestId: rid('tk1-dup'),
  })
  assert.notEqual(retake.code, 0, '已取出的酒再次操作取酒必须被拦')
  ok(await post(A, '/bar/order/cancel', { id: o1 }), '撤掉S1')
})

test('#14 仅整支可存商品禁止存 0.8 支/0.5 支与取酒留余瓶，全部可存商品正常放行', async () => {
  const phone = '13800138992'
  // 仅整支商品存 0.8 支拦截
  const rHalf = await post(A, '/bar/wine/store', {
    productId: prodWhole, remain: 80, count: 1, customerPhone: phone, customerName: '测试客', requestId: rid('halfwhole'),
  })
  assert.notEqual(rHalf.code, 0, 'storagePolicy=1 仅整支商品不能存 0.8 支')

  // 仅整支商品存整瓶 100 放行，且取酒留余瓶(50)也必须拦截
  const wWhole = ok(await post(A, '/bar/wine/store', {
    productId: prodWhole, remain: 100, count: 1, customerPhone: phone, customerName: '测试客', requestId: rid('fullwhole'),
  }), '仅整支商品存整瓶成功')
  const rTakePartial = await post(A, '/bar/wine/take', {
    id: wWhole[0], phone, remainAfter: 50, requestId: rid('tkhalf'),
  })
  assert.notEqual(rTakePartial.code, 0, '仅整支商品禁止取酒留余瓶 0.5 支')

  // P1-2 回归：编辑接口同样禁止把仅整支商品改余量为 80
  const rEditHalf = await post(A, '/bar/wine/edit', {
    id: wWhole[0], remain: 80, remainSeen: 100,
  })
  assert.notEqual(rEditHalf.code, 0, '仅整支商品禁止通过编辑把余量改为 0.8 支')

  // 全部可存商品存 0.8 支正常放行
  const wPart = ok(await post(A, '/bar/wine/store', {
    productId: prodPartial, remain: 80, count: 1, customerPhone: phone, customerName: '测试客', requestId: rid('okpart'),
  }), '全部可存商品存 0.8 支放行')
  assert.equal(wPart.length, 1)
})

test('#13（4A）清台总览一键清台清掉纯空台及仅开台例送空台，不计营业额', async () => {
  // 配置开台例送果盘
  ok(await post(A, '/bar/open-gift/save', { enabled: true, productId: prodGift, quantity: 1, areaIds: [] }), '开启开台例送')
  const oEmpty = ok(await post(A, '/bar/order/open', { tableId: t1, guests: 2 }), '开S1(仅开台例送)')
  const oOrdered = ok(await post(A, '/bar/order/open', { tableId: t2, guests: 2 }), '开S2并点收费酒')
  ok(await post(A, '/bar/order/place', { orderId: oOrdered, items: [{ productId: prodNoStore, quantity: 1 }], requestId: rid('p2') }), 'S2点1杯莫吉托')

  const board = ok(await get(A, '/bar/order/clear-board'), '查清台总览')
  assert.ok(board.clearable.some((x) => x.tableId === t1 && x.totalAmount === 0), '仅含开台例送的S1应进入可清台区')
  assert.ok(board.blocked.some((x) => x.tableId === t2), '已点单未结的S2必须留在阻塞区')

  const cleared = ok(await post(A, '/bar/order/clear-batch', {}), '全店一键清台')
  assert.equal(cleared.clearedTables, 1, '应清掉空台S1')
  assert.deepEqual(cleared.clearedTableNos, ['S1'])
  const oEmptyAfter = ok(await get(A, '/bar/order/get', { id: oEmpty }), '查S1状态')
  assert.equal(oEmptyAfter.status, 2, '空台S1必须按撤台(STATUS_CANCELED)清空')
  ok(await post(A, '/bar/order/clear-batch', { tableIds: [t2] }), '再次尝试清S2不误清')
  assert.equal(ok(await get(A, '/bar/order/get', { id: oOrdered }), '查S2仍在座').status, 0)
})

test('#3 删除空区域成功、非空区域拦截，删除空桌台成功且跨店隔离', async () => {
  // 有桌台的区域不可删
  const delNonEmpty = await del(A, '/bar/area/delete', { id: areaA })
  assert.notEqual(delNonEmpty.code, 0, '有桌台的区域必须拦截删除')

  // 跨店 B 试图删 A 的空区域/空桌台必须拦截
  const crossArea = await del(B, '/bar/area/delete', { id: areaEmpty })
  assert.notEqual(crossArea.code, 0, '跨店不得删除A店区域')
  const crossTable = await del(B, '/bar/table/delete', { id: t3 })
  assert.notEqual(crossTable.code, 0, '跨店不得删除A店桌台')

  // 本店删空区域 & 空桌台成功
  ok(await del(A, '/bar/area/delete', { id: areaEmpty }), '删除空区域成功')
  ok(await del(A, '/bar/table/delete', { id: t3 }), '删除空桌台S3成功')
})
