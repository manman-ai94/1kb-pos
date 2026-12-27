// v1.0.5 Batch 2 商品估清并发防超卖与时段品全链路测试
// 覆盖：手动/数量/关闭估清 + 多规格独立估清 + 20并发抢最后3瓶零超卖 + AB-BA升序锁零死锁
//      + 7A先付取消/未出品退单自动回补 + 已出品退单默认不回补(店长勾选才补) + epoch防幽灵库存
//      + 换品扣减与撤销待补差回补 + 时段品正向可售窗口(含跨午夜) + 批量估清与一键取消 + 跨06:00自动复原 + 多租户权限隔离
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

let ctx, A, B
const catA = {}
const T = []
let waiterA
let qrToken0 = ''

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

function fmtHHMM(date) {
  return `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`
}

function sqlExec(sql) {
  execFileSync('bash', ['-lc', `. 代码/scripts/env.sh && export MYSQL_PWD="$BARPOS_DB_PASSWORD" && mysql -u"$BARPOS_DB_USER" "$BARPOS_DB_NAME" -e "${sql.replace(/"/g, '\\"')}"`], {
    cwd: '/Users/man/酒吧收银系统',
    stdio: 'pipe',
  })
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'v105估清Batch2测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'perf', 'member'])
  catA.whisky = ok(await post(A, '/bar/category/create', { name: '洋酒' }), '建洋酒分类')
  catA.beer = ok(await post(A, '/bar/category/create', { name: '精酿' }), '建精酿分类')
  const areaA = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'S', start: 1, count: 24, seats: 4 }), '建24张桌')
  ids.forEach((id) => T.push(id))
  const tables = ok(await get(A, '/bar/table/list'), '查桌台列表')
  qrToken0 = tables.find((x) => x.id === T[0]).qrToken
  waiterA = await addStaff(A, '估清测试服务员', '服务员')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('1) 手动估清 / 数量估清 / 关闭估清 + 多规格独立估清 + 客人端余量同步 + 权限与跨店隔离', async () => {
  const pid = ok(await post(A, '/bar/product/create', {
    categoryId: catA.whisky, name: '山崎18年', price: 18800,
    skus: [
      { name: '单杯', price: 18800, isDefault: true },
      { name: '整支', price: 388000, isWholeBottle: true },
    ],
  }), '建多规格山崎18年')
  const det0 = ok(await get(A, '/bar/product/get', { id: pid }), '查初始SKU')
  const glassSku = det0.skus.find((x) => x.name === '单杯')
  const bottleSku = det0.skus.find((x) => x.name === '整支')

  // 服务员可以单品标今日估清（暗场秒止损），但不可批量估清/一键取消/改时段品
  ok(await post(waiterA, '/bar/soldout/set', { skuId: glassSku.id, mode: 1 }), '服务员标单杯今日估清')
  const deniedBatch = await post(waiterA, '/bar/soldout/batch-set', { skuIds: [glassSku.id], mode: 1 })
  assert.notEqual(deniedBatch.code, 0, '服务员严禁批量估清')
  const deniedClear = await post(waiterA, '/bar/soldout/clear-all', {})
  assert.notEqual(deniedClear.code, 0, '服务员严禁一键取消全店估清')
  const deniedWin = await post(waiterA, '/bar/soldout/set', { skuId: glassSku.id, windowMode: 1, windows: [{ start: '20:00', end: '02:00' }] })
  assert.notEqual(deniedWin.code, 0, '服务员严禁修改时段品配置')

  // B 店严禁跨店修改 A 店 SKU 估清
  const crossB = await post(B, '/bar/soldout/set', { skuId: bottleSku.id, mode: 1 })
  assert.notEqual(crossB.code, 0, 'B店严禁跨店操作A店估清')

  // 单杯已估清，但整支仍可下单（多规格独立！）
  const o1 = ok(await post(A, '/bar/order/open', { tableId: T[0], guests: 2 }), '开S1')
  const badGlass = await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: pid, skuId: glassSku.id, quantity: 1 }], requestId: rid() })
  assert.equal(badGlass.code, 1100004005, '已手动估清的单杯不可下单')

  // 整支设数量估清=3，客人端同步显示余量
  ok(await post(A, '/bar/soldout/set', { skuId: bottleSku.id, mode: 2, qty: 3 }), '整支设限量3')
  const det1 = ok(await get(A, '/bar/product/get', { id: pid }), '查限量后状态')
  const b1 = det1.skus.find((x) => x.id === bottleSku.id)
  assert.equal(b1.soldOutMode, 2)
  assert.equal(b1.remainQty, 3)
  assert.equal(b1.initQty, 3)
  assert.equal(b1.effectiveSoldOut, false)

  const gMenu = ok(await call('GET', '/bar/guest/menu', { query: { t: qrToken0 } }), '客人端查菜单')
  const gProd = gMenu.products.find((x) => x.id === pid)
  assert.ok(gProd, '客人端可见该商品')
  const gBottle = gProd.skus.find((x) => x.id === bottleSku.id)
  assert.equal(gBottle.remainQty, 3, '客人端同步展示剩余3份')
  assert.equal(gBottle.soldOut, false)
  assert.equal(gProd.skus.find((x) => x.id === glassSku.id).soldOut, true, '客人端单杯显示售罄')

  // 下单2瓶 -> 剩1瓶；再点2瓶拦截(1100001004)；再点1瓶成功且归0售罄
  const retryId = rid()
  const bId1 = ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: pid, skuId: bottleSku.id, quantity: 2 }], requestId: retryId }), '点2瓶')
  // 同 requestId 重试绝不双扣！
  const bId1Retry = ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: pid, skuId: bottleSku.id, quantity: 2 }], requestId: retryId }), '同requestId重试')
  assert.equal(bId1Retry, bId1)
  assert.equal(ok(await get(A, '/bar/product/get', { id: pid }), '查扣减后余量').skus.find((x) => x.id === bottleSku.id).remainQty, 1, '重试绝不可双扣')

  const over = await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: pid, skuId: bottleSku.id, quantity: 2 }], requestId: rid() })
  assert.equal(over.code, 1100001004, '超余量必须报 PRODUCT_SOLDOUT_INSUFFICIENT')

  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: pid, skuId: bottleSku.id, quantity: 1 }], requestId: rid() }), '点最后1瓶')
  const detZero = ok(await get(A, '/bar/product/get', { id: pid }), '查归零状态')
  const bZero = detZero.skus.find((x) => x.id === bottleSku.id)
  assert.equal(bZero.remainQty, 0)
  assert.equal(bZero.effectiveSoldOut, true)
  assert.equal(bZero.soldOutReason, 'QTY_ZERO')
  assert.equal(detZero.status, 1, '全部SKU估清时商品汇总status=1')

  // 关闭估清 -> 恢复正常在售
  ok(await post(A, '/bar/soldout/set', { skuId: bottleSku.id, mode: 0 }), '关闭整支估清')
  const detRestored = ok(await get(A, '/bar/product/get', { id: pid }), '查恢复状态')
  assert.equal(detRestored.status, 0)
  assert.equal(detRestored.skus.find((x) => x.id === bottleSku.id).remainQty, null)
})

test('2) 20并发抢最后3瓶零超卖 + AB-BA升序锁零死锁压测', async () => {
  const scarceId = ok(await post(A, '/bar/product/create', { categoryId: catA.whisky, name: '稀缺响30年', price: 99900 }), '建稀缺酒')
  const skuAId = ok(await post(A, '/bar/product/create', { categoryId: catA.beer, name: '联锁精酿A', price: 5800 }), '建A')
  const skuBId = ok(await post(A, '/bar/product/create', { categoryId: catA.beer, name: '联锁精酿B', price: 6800 }), '建B')
  const scarceSku = ok(await get(A, '/bar/product/get', { id: scarceId }), '查稀缺SKU').skus[0].id
  const skuA = ok(await get(A, '/bar/product/get', { id: skuAId }), '查ASku').skus[0].id
  const skuB = ok(await get(A, '/bar/product/get', { id: skuBId }), '查BSku').skus[0].id

  ok(await post(A, '/bar/soldout/set', { skuId: scarceSku, mode: 2, qty: 3 }), '稀缺酒设限量3')
  // 开 20 张桌并发抢这 3 瓶
  const orders20 = []
  for (let i = 1; i <= 20; i++) {
    orders20.push(ok(await post(A, '/bar/order/open', { tableId: T[i], guests: 2 }), `开S${i + 1}`))
  }
  const results = await Promise.all(orders20.map((oid) =>
    post(A, '/bar/order/place', { orderId: oid, items: [{ productId: scarceId, skuId: scarceSku, quantity: 1 }], requestId: rid() }),
  ))
  const okCount = results.filter((r) => r.code === 0).length
  const err500 = results.filter((r) => r.code !== 0 && r.code !== 1100001004 && r.code !== 1100004005)
  assert.equal(err500.length, 0, `不应出现500/死锁，异常：${JSON.stringify(err500)}`)
  assert.equal(okCount, 3, `20并发抢3瓶必须恰好成功3笔，实际：${okCount}`)
  const remAfter = ok(await get(A, '/bar/product/get', { id: scarceId }), '查抢完余量').skus[0].remainQty
  assert.equal(remAfter, 0, '抢完后剩余份数必须精准为0')

  // AB-BA 升序锁压测：10 路点 [A, B] + 10 路同时点 [B, A]，限量各 10
  ok(await post(A, '/bar/soldout/set', { skuId: skuA, mode: 2, qty: 10 }), 'A设限量10')
  ok(await post(A, '/bar/soldout/set', { skuId: skuB, mode: 2, qty: 10 }), 'B设限量10')
  const abResults = await Promise.all(orders20.map((oid, idx) => {
    const pair = idx % 2 === 0
      ? [{ productId: skuAId, skuId: skuA, quantity: 1 }, { productId: skuBId, skuId: skuB, quantity: 1 }]
      : [{ productId: skuBId, skuId: skuB, quantity: 1 }, { productId: skuAId, skuId: skuA, quantity: 1 }]
    return post(A, '/bar/order/place', { orderId: oid, items: pair, requestId: rid() })
  }))
  const abOk = abResults.filter((r) => r.code === 0).length
  const abBad = abResults.filter((r) => r.code !== 0 && r.code !== 1100001004 && r.code !== 1100004005)
  assert.equal(abBad.length, 0, `AB-BA并发不应有死锁或500：${JSON.stringify(abBad)}`)
  assert.equal(abOk, 10, `20并发双品抢10组应恰好成功10组，实际：${abOk}`)
  assert.equal(ok(await get(A, '/bar/product/get', { id: skuAId }), '查A余量').skus[0].remainQty, 0)
  assert.equal(ok(await get(A, '/bar/product/get', { id: skuBId }), '查B余量').skus[0].remainQty, 0)
})

test('3) 7A条件回补：先付取消自动补 + 未出品退单自动补 + 已出品退单默认不补(勾才补) + epoch防幽灵库存 + 换品扣补', async () => {
  const pid = ok(await post(A, '/bar/product/create', { categoryId: catA.whisky, name: '限量麦卡伦', price: 20000 }), '建限量麦卡伦')
  const beerId = ok(await post(A, '/bar/product/create', { categoryId: catA.beer, name: '普通扎啤', price: 10000 }), '建普通扎啤')
  const skuId = ok(await get(A, '/bar/product/get', { id: pid }), '查限量SKU').skus[0].id
  const remOf = async () => ok(await get(A, '/bar/product/get', { id: pid }), '查余量').skus[0].remainQty

  ok(await post(A, '/bar/soldout/set', { skuId, mode: 2, qty: 5 }), '设限量5')
  const o21 = ok(await post(A, '/bar/order/open', { tableId: T[21], guests: 2 }), '开S22')

  // 3a) 先付未结批次取消 -> 自动回补
  const prepayBid = ok(await post(A, '/bar/order/place', { orderId: o21, items: [{ productId: pid, skuId, quantity: 2 }], prepay: true, requestId: rid() }), '先付点2')
  assert.equal(await remOf(), 3, '先付落单即扣2剩3')
  ok(await post(A, '/bar/order/cancel-prepay-batch', { batchId: prepayBid }), '取消未结先付批次')
  assert.equal(await remOf(), 5, '取消先付自动回补至5')

  // 3b) 未出品退单(notMade=true) -> 自动回补；已出品退单(默认) -> 不回补；已出品带 restoreSoldout=true -> 回补
  ok(await post(A, '/bar/order/place', { orderId: o21, items: [{ productId: pid, skuId, quantity: 3 }], requestId: rid() }), '后结点3')
  assert.equal(await remOf(), 2, '扣3剩2')
  const itemRow = ok(await get(A, '/bar/order/get', { id: o21 }), '查单明细').batches.find((b) => !b.prepayCanceled).items[0]

  ok(await post(A, '/bar/order/void-item', { itemId: itemRow.id, quantity: 1, reason: '还没做先退', notMade: true, requestId: rid() }), '未出品退1')
  assert.equal(await remOf(), 3, '未出品退单自动回补至3')

  ok(await post(A, '/bar/order/void-item', { itemId: itemRow.id, quantity: 1, reason: '打翻了', requestId: rid() }), '已出品默认退1')
  assert.equal(await remOf(), 3, '7A红线：已出品退单默认绝不回补，保持3')

  ok(await post(A, '/bar/order/void-item', { itemId: itemRow.id, quantity: 1, reason: '整瓶未开封退回', restoreSoldout: true, requestId: rid() }), '已出品店长勾选回补退1')
  assert.equal(await remOf(), 4, '已出品显式勾选 restoreSoldout=true 精准回补至4')

  // 3c) epoch 防幽灵库存：下单扣2剩2 -> 店长重设限量10(epoch++) -> 再退老单并勾回补 -> 严禁顶成12！
  ok(await post(A, '/bar/order/place', { orderId: o21, items: [{ productId: pid, skuId, quantity: 2 }], requestId: rid() }), '老epoch点2')
  assert.equal(await remOf(), 2)
  const oldBatches = ok(await get(A, '/bar/order/get', { id: o21 }), '查老epoch明细').batches
  const oldEpochItem = oldBatches[oldBatches.length - 1].items[0]

  ok(await post(A, '/bar/soldout/set', { skuId, mode: 2, qty: 10 }), '店长重设限量10(epoch递增)')
  assert.equal(await remOf(), 10)
  ok(await post(A, '/bar/order/void-item', { itemId: oldEpochItem.id, quantity: 2, reason: '退老单', restoreSoldout: true, requestId: rid() }), '退老epoch单并尝试回补')
  assert.equal(await remOf(), 10, '跨epoch退单严禁加回幽灵库存，仍为10')

  // 3d) 换品扣减 + 撤销高价换品待补差自动回补
  const o22 = ok(await post(A, '/bar/order/open', { tableId: T[22], guests: 2 }), '开S23')
  ok(await post(A, '/bar/order/place', { orderId: o22, items: [{ productId: beerId, quantity: 1 }], requestId: rid() }), 'S23点100元扎啤')
  const beerItemId = ok(await get(A, '/bar/order/get', { id: o22 }), '查S23明细').batches[0].items[0].id
  ok(await post(A, '/bar/pay/pay', { orderId: o22, method: 3, amount: 10000, clearTable: false, requestId: rid() }), 'S23付齐100')
  ok(await post(A, '/bar/soldout/set', { skuId, mode: 2, qty: 2 }), '麦卡伦设限量2')
  const sw = ok(await post(A, '/bar/approval/swap-submit', { itemId: beerItemId, newProductId: pid, newQuantity: 1, reason: '换限量麦卡伦' }), '高价换限量麦卡伦')
  assert.equal(sw.mode, 'swapped_diff')
  assert.equal(await remOf(), 1, '换入限量新品必须原子扣减余量至1')
  const swapNewItem = ok(await get(A, '/bar/order/get', { id: o22 }), '查换品新品').batches
    .flatMap((b) => b.items).find((x) => x.swapDiffPending)
  ok(await post(A, '/bar/approval/cancel-swap-diff', { itemId: swapNewItem.id }), '撤销待补差换品')
  assert.equal(await remOf(), 2, '撤销未出品换品待补差必须自动回补至2')
})

test('4) 时段品正向可售窗口(含跨午夜) + 批量估清/一键取消保留时段 + 跨06:00营业日自动复原', async () => {
  const pWin = ok(await post(A, '/bar/product/create', { categoryId: catA.whisky, name: '午夜限定特调', price: 9800 }), '建时段品')
  const p2 = ok(await post(A, '/bar/product/create', { categoryId: catA.beer, name: '批量测试酒', price: 4800 }), '建批量酒')
  const winSku = ok(await get(A, '/bar/product/get', { id: pWin }), '查时段品SKU').skus[0].id
  const sku2 = ok(await get(A, '/bar/product/get', { id: p2 }), '查批量SKU').skus[0].id

  // 构造明确不包含当前时刻的 1 小时可售窗口：[now+2h, now+3h)
  const now = new Date()
  const outStart = fmtHHMM(new Date(now.getTime() + 2 * 3600 * 1000))
  const outEnd = fmtHHMM(new Date(now.getTime() + 3 * 3600 * 1000))
  const stOut = ok(await post(A, '/bar/soldout/set', {
    skuId: winSku, windowMode: 1, windows: [{ start: outStart, end: outEnd }],
  }), '设非当前时段可售窗口')
  assert.equal(stOut.soldOut, true)
  assert.equal(stOut.reason, 'WINDOW')
  assert.ok(stOut.windowText.includes(outStart) && stOut.windowText.includes(outEnd))

  const o23 = ok(await post(A, '/bar/order/open', { tableId: T[23], guests: 2 }), '开S24')
  const blockedWin = await post(A, '/bar/order/place', { orderId: o23, items: [{ productId: pWin, skuId: winSku, quantity: 1 }], requestId: rid() })
  assert.equal(blockedWin.code, 1100001005, '不在可售时段必须报 PRODUCT_SOLDOUT_WINDOW')

  // 构造包含当前时刻的跨时段/当前窗口：[now-1h, now+1h)
  const inStart = fmtHHMM(new Date(now.getTime() - 3600 * 1000))
  const inEnd = fmtHHMM(new Date(now.getTime() + 3600 * 1000))
  const stIn = ok(await post(A, '/bar/soldout/set', {
    skuId: winSku, windowMode: 1, windows: [{ start: inStart, end: inEnd }],
  }), '设包含当前时刻的可售窗口')
  assert.equal(stIn.soldOut, false)
  ok(await post(A, '/bar/order/place', { orderId: o23, items: [{ productId: pWin, skuId: winSku, quantity: 1 }], requestId: rid() }), '在可售时段内正常下单')

  // 批量估清 + 一键取消估清（必须保留时段品配置！）
  const cnt = ok(await post(A, '/bar/soldout/batch-set', { skuIds: [winSku, sku2], mode: 1 }), '批量标估清2项')
  assert.equal(cnt, 2)
  assert.equal(ok(await get(A, '/bar/product/get', { id: p2 }), '查批量估清状态').status, 1)

  const cleared = ok(await post(A, '/bar/soldout/clear-all', {}), '一键取消当日估清')
  assert.ok(cleared >= 2, `至少应清除2项，实际：${cleared}`)
  const pWinAfterClear = ok(await get(A, '/bar/product/get', { id: pWin }), '查一键取消后时段品')
  assert.equal(pWinAfterClear.skus[0].soldOutMode, 0, '当日手动估清已清空')
  assert.equal(pWinAfterClear.skus[0].windowMode, 1, '一键取消估清必须保留时段品规则不动')

  // 跨 06:00 营业日自动复原验证：把 sku2 的 biz_day 拨到昨天，读接口与下单应自动视作正常在售
  ok(await post(A, '/bar/soldout/set', { skuId: sku2, mode: 1 }), '给sku2标当日估清')
  assert.equal(ok(await get(A, '/bar/product/get', { id: p2 }), '当日应已估清').status, 1)
  sqlExec(`UPDATE bar_sku_soldout SET biz_day = DATE_SUB(biz_day, INTERVAL 1 DAY) WHERE sku_id = ${sku2}`)
  const p2NextDay = ok(await get(A, '/bar/product/get', { id: p2 }), '次日06:00后应自动复原')
  assert.equal(p2NextDay.status, 0, '跨营业日后当日估清自动解除，无需cron')
  assert.equal(p2NextDay.skus[0].effectiveSoldOut, false)
  ok(await post(A, '/bar/order/place', { orderId: o23, items: [{ productId: p2, skuId: sku2, quantity: 1 }], requestId: rid() }), '次日06:00自动复原后可直接下单')
})

test('5) 审计回归：P0-1多规格客人端价与余量一致 + P1-1已出品回补需管理权 + P1-2编辑时段品不固化status=1 + P1-3团购套餐扣限量 + P1-4开台例送撤台回补', async () => {
  // P0-1：默认SKU1(¥68)限量归0 + SKU2(¥1280)限量4 -> 客人端价格须同步切到128000、defaultAvailSkuId=sku2、绝不可显示remainQty=0
  const pMulti = ok(await post(A, '/bar/product/create', {
    categoryId: catA.whisky, name: '双规麦卡伦', price: 6800,
    skus: [
      { name: '单杯', price: 6800, isDefault: true },
      { name: '整支', price: 128000, isWholeBottle: true },
    ],
  }), '建双规麦卡伦')
  const mSkus = ok(await get(A, '/bar/product/get', { id: pMulti }), '查双规SKU').skus
  const mSku1 = mSkus.find((x) => x.name === '单杯').id
  const mSku2 = mSkus.find((x) => x.name === '整支').id
  ok(await post(A, '/bar/soldout/set', { skuId: mSku1, mode: 1 }), '单杯估清')
  ok(await post(A, '/bar/soldout/set', { skuId: mSku2, mode: 2, qty: 4 }), '整支限量4')

  const gMenu = ok(await call('GET', '/bar/guest/menu', { query: { t: qrToken0 } }), '查客人端双规菜单')
  const gRow = gMenu.products.find((x) => x.id === pMulti)
  assert.equal(gRow.soldOut, false)
  assert.equal(gRow.price, 128000, '默认SKU估清时客人端必须展示实际可售SKU售价128000，绝不可展示6800实扣128000')
  assert.equal(gRow.defaultAvailSkuId, mSku2, '必须返回实际可售SKU编号供客人端锁定提交')
  assert.equal(gRow.remainQty, 4, '余量应取可售SKU的4而非已售罄默认SKU的0')

  const sRow = ok(await get(A, '/bar/product/get', { id: pMulti }), '查商家端双规状态')
  assert.equal(sRow.remainQty, 4, '商家端商品汇总余量须取可售SKU而非已售罄SKU')

  // P1-1：仅有 canVoid 但无 canAdmin 的员工，对已出品退单传 restoreSoldout=true 必须报权限不足
  const voidPos = ok(await post(A, '/bar/staff/position-create', {
    name: '仅退品岗', canVoid: true, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: false, canStoreWineDirect: true, canAuditWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建仅退品无管理权岗')
  const vu = `vo${Date.now().toString(36).slice(-4)}${Math.floor(Math.random() * 900 + 100)}`
  ok(await post(A, '/bar/staff/create', { nickname: '仅退品员', username: vu, password: 'Test1234', positionId: voidPos }), '建仅退品员')
  const vLogin = ok(await call('POST', '/bar/auth/login', { body: { username: vu, password: 'Test1234' } }), '仅退品员登录')
  const vChanged = ok(await call('POST', '/bar/auth/password', { tenantId: A.tenantId, token: vLogin.accessToken, body: { oldPassword: 'Test1234', newPassword: 'Test1234New' } }), '仅退品员首登改密')
  const voider = { token: vChanged.accessToken, tenantId: A.tenantId }

  const areaReg = ok(await post(A, '/bar/area/create', { name: '回归区' }), '建回归区')
  const [tReg] = ok(await post(A, '/bar/table/batch-create', { areaId: areaReg, prefix: 'R', start: 1, count: 1, seats: 4 }), '建R1')
  const oReg = ok(await post(A, '/bar/order/open', { tableId: tReg, guests: 2 }), '开回归测试桌')
  ok(await post(A, '/bar/order/place', { orderId: oReg, items: [{ productId: pMulti, skuId: mSku2, quantity: 1 }], requestId: rid() }), '点1瓶整支')
  const regItem = ok(await get(A, '/bar/order/get', { id: oReg }), '查明细').batches[0].items[0]
  const badRestore = await post(voider, '/bar/order/void-item', { itemId: regItem.id, quantity: 1, reason: '尝试越权回补', restoreSoldout: true, requestId: rid() })
  assert.notEqual(badRestore.code, 0, '无管理权员工严禁传 restoreSoldout=true 强制回补已出品库存')
  ok(await post(A, '/bar/order/void-item', { itemId: regItem.id, quantity: 1, reason: '店长确认整瓶未开封退回', restoreSoldout: true, requestId: rid() }), '店主可勾选回补')
  assert.equal(ok(await get(A, '/bar/product/get', { id: pMulti }), '核对店主回补回4').skus.find((x) => x.id === mSku2).remainQty, 4)

  // P1-2：非售卖时段编辑时段品并新增第2个SKU，绝不可把虚拟 status=1 写死进库锁死新SKU
  const pTimed = ok(await post(A, '/bar/product/create', { categoryId: catA.whisky, name: '限时测试酒', price: 8800 }), '建限时测试酒')
  const tSku1 = ok(await get(A, '/bar/product/get', { id: pTimed }), '查限时SKU1').skus[0].id
  const now = new Date()
  ok(await post(A, '/bar/soldout/set', {
    skuId: tSku1, windowMode: 1,
    windows: [{ start: fmtHHMM(new Date(now.getTime() + 2 * 3600 * 1000)), end: fmtHHMM(new Date(now.getTime() + 3 * 3600 * 1000)) }],
  }), '设非当前时段')
  const fetched = ok(await get(A, '/bar/product/get', { id: pTimed }), '读取带虚拟status=1的限时品')
  assert.equal(fetched.status, 1)
  ok(await call('PUT', '/bar/product/update', {
    ...A,
    body: {
      id: pTimed, categoryId: catA.whisky, name: '限时测试酒', price: 8800, status: fetched.status,
      skus: [
        { id: tSku1, name: '份', price: 8800, isDefault: true, status: 1 },
        { name: '整瓶', price: 68800, isDefault: false, isWholeBottle: true },
      ],
    },
  }), '带虚拟status=1编辑并新增整瓶SKU')
  const afterEdit = ok(await get(A, '/bar/product/get', { id: pTimed }), '查编辑后新SKU状态')
  const newBottle = afterEdit.skus.find((x) => x.name === '整瓶')
  assert.equal(newBottle.status, 0, '新增SKU绝不可继承虚拟估清态status=1被永久锁死')
  assert.equal(newBottle.effectiveSoldOut, false)

  // P1-3：团购套餐含限量商品，下单必须扣减余量且不可超卖
  const pG = ok(await post(A, '/bar/product/create', { categoryId: catA.beer, name: '团购限量酒', price: 5000 }), '建团购限量酒')
  const gSkuId = ok(await get(A, '/bar/product/get', { id: pG }), '查团购SKU').skus[0].id
  const grpId = ok(await post(A, '/bar/groupon/create', {
    platform: 1, type: 1, name: '双瓶限量套餐', price: 8800, enabled: true,
    contents: [{ productIds: [pG], qty: 2 }],
  }), '建含2瓶限量酒的团购套餐')
  ok(await post(A, '/bar/soldout/set', { skuId: gSkuId, mode: 2, qty: 3 }), '团购酒设限量3瓶')
  const badGrp = await post(A, '/bar/order/place', { orderId: oReg, items: [{ grouponId: grpId, quantity: 2 }], requestId: rid() })
  assert.equal(badGrp.code, 1100001004, '2套需4瓶 > 剩3瓶，团购套餐绝不可击穿限量')
  ok(await post(A, '/bar/order/place', { orderId: oReg, items: [{ grouponId: grpId, quantity: 1 }], requestId: rid() }), '1套需2瓶应成功')
  assert.equal(ok(await get(A, '/bar/product/get', { id: pG }), '查团购扣减后余量').skus[0].remainQty, 1, '团购下单后余量精准扣为1')

  // P1-4：开台例送扣减限量后，误开台撤台必须自动回补
  const pGift = ok(await post(A, '/bar/product/create', { categoryId: catA.beer, name: '限量例送果盘', price: 3800 }), '建例送果盘')
  const giftSkuId = ok(await get(A, '/bar/product/get', { id: pGift }), '查例送SKU').skus[0].id
  ok(await post(A, '/bar/open-gift/save', { enabled: true, productId: pGift, quantity: 1, areaIds: [] }), '开启开台例送')
  ok(await post(A, '/bar/soldout/set', { skuId: giftSkuId, mode: 2, qty: 3 }), '例送果盘设限量3')
  const areaCancel = ok(await post(A, '/bar/area/create', { name: '撤台区' }), '建撤台区')
  const [tCancel] = ok(await post(A, '/bar/table/batch-create', { areaId: areaCancel, prefix: 'C', start: 1, count: 1, seats: 4 }), '建C1')
  const oCancel = ok(await post(A, '/bar/order/open', { tableId: tCancel, guests: 2 }), '开C1触发例送')
  assert.equal(ok(await get(A, '/bar/product/get', { id: pGift }), '开台例送扣为2').skus[0].remainQty, 2)
  ok(await post(A, '/bar/order/cancel', { id: oCancel }), '误开台立即撤台')
  assert.equal(ok(await get(A, '/bar/product/get', { id: pGift }), '撤台后自动回补例送限量回3').skus[0].remainQty, 3)
})
