// 0.9.9 第 1 批 P0 必杀级修复专项回归测试（P0-1 ~ P0-9）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid, sql } from './lib.mjs'

let ctx, A, cashier, waiter
const tables = []
let pSmall, p100, p200, p300
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const nextTable = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }

before(async () => {
  ctx = await createShops(['A'], 'v99-P0')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'wine'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 20, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'P' + (i + 1) }))
  const catId = ok(await post(A, '/bar/category/create', { name: '精选酒水' }), '建分类')
  pSmall = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '苏打水', price: 1000 }), '小额10元')
  p100 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '尊尼黑牌', price: 10000 }), '酒100')
  p200 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '麦卡伦12年', price: 20000 }), '酒200')
  p300 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '响威士忌', price: 30000 }), '酒300')
  cashier = await addStaff(A, '无折收银', { canCash: true, discountFloor: 100, canRefund: false })
  waiter = await addStaff(A, '外场小陈', { canCash: false, discountFloor: 100, canRefund: false })
})
after(async () => { await ctx.cleanup() })

test('P0-1 setWipeAmount 禁止无权叠在他人折扣上，禁止小额单抹成近乎免单，正常小额抹零照常放行', async () => {
  // 场景 A：老板打 8 折，无折扣权收银员企图叠抹 ¥9.99 -> 必拦
  const t1 = nextTable()
  const o1 = ok(await post(A, '/bar/order/open', { tableId: t1.id, guests: 2 }), '开台1')
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: p100, quantity: 1 }], requestId: rid() }), '点100')
  ok(await post(A, '/bar/pay/discount', { orderId: o1, discountRate: 80, reduceAmount: 0, wipeZero: false }), '老板打8折')
  const rStack = await post(cashier, '/bar/pay/wipe-amount', { orderId: o1, amount: 999 })
  assert.notEqual(rStack.code, 0, '无权员工不得在老板折扣上叠加小额抹零')

  // 场景 B：¥10 订单无折扣权收银员企图抹 ¥9.99（99.9% off）-> 必拦
  const t2 = nextTable()
  const o2 = ok(await post(A, '/bar/order/open', { tableId: t2.id, guests: 1 }), '开台2')
  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: pSmall, quantity: 1 }], requestId: rid() }), '点10元')
  const rFree = await post(cashier, '/bar/pay/wipe-amount', { orderId: o2, amount: 999 })
  assert.notEqual(rFree.code, 0, '小额订单抹超20%必须过折扣底线')

  // 对照：¥100 订单抹 ¥8（8% <= 20% 且 < ¥10，无比例折扣）-> 正常放行；随后退品到仅剩 ¥10 时，autoLower 自动将抹零压回 <= ¥2（20%）
  const t3 = nextTable()
  const o3 = ok(await post(A, '/bar/order/open', { tableId: t3.id, guests: 2 }), '开台3')
  ok(await post(A, '/bar/order/place', { orderId: o3, items: [{ productId: p100, quantity: 1 }, { productId: pSmall, quantity: 1 }], requestId: rid() }), '点100+10')
  ok(await post(cashier, '/bar/pay/wipe-amount', { orderId: o3, amount: 900 }), '常规小额抹零9元允许')
  const d3 = ok(await get(A, '/bar/order/get', { id: o3 }), '查单3')
  const bigItem = d3.batches[0].items.find((i) => i.productId === p100).id
  ok(await post(A, '/bar/order/void-item', { itemId: bigItem, quantity: 1, reason: '防先抹零再退品绕过' }), '退掉100元酒')
  const info3 = ok(await get(A, '/bar/pay/info', { orderId: o3 }), '退品后查账')
  assert.ok(info3.reduceAmount <= 200, `先抹零再退品后抹零必须被 autoLower 压回 <=200 分，实际=${info3.reduceAmount}`)
})

test('P0-2 待审批退品期间严禁抹零导致自动结清关单', async () => {
  const t = nextTable()
  const o = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId: o, items: [{ productId: p100, quantity: 1 }], requestId: rid() }), '点100')
  ok(await post(A, '/bar/pay/pay', { orderId: o, method: 3, amount: 9500, clearTable: false, requestId: rid() }), '先收95')
  const detail = ok(await get(A, '/bar/order/get', { id: o }), '查单')
  const itemId = detail.batches[0].items[0].id
  // 无退品权服务员提交退品审批 -> STATUS_PENDING
  const sub = ok(await post(waiter, '/bar/order/void-submit', { itemId, quantity: 1, reason: '上错了', requestId: rid() }), '挂审退品')
  assert.equal(sub.mode, 'pending')

  const rWipe = await post(A, '/bar/pay/wipe-amount', { orderId: o, amount: 500 })
  assert.notEqual(rWipe.code, 0, '存在待审退品时严禁抹零')
  const afterOrder = ok(await get(A, '/bar/order/get', { id: o }), '查单确认未关单')
  assert.equal(afterOrder.status, 0, '订单必须保持进行中')
})

test('P0-3 免低消拦截在途扫码；已付齐商品后免低消自动结清不留0欠款僵尸开台', async () => {
  const t = nextTable()
  const o = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2, minSpend: 50000 }), '开低消500桌')
  ok(await post(A, '/bar/order/place', { orderId: o, items: [{ productId: p300, quantity: 1 }], requestId: rid() }), '点300')
  // 出 500 微信待付码
  const scanPayId = ok(await post(A, '/bar/pay/pay', { orderId: o, method: 1, amount: 50000, clearTable: false, requestId: rid() }), '出微信500码')
  const rPendingWaive = await post(A, '/bar/pay/min-waive', { orderId: o, waived: true })
  assert.notEqual(rPendingWaive.code, 0, '有在途扫码时严禁免低消')

  // 取消待付扫码，实收 300 现金（因低消仍欠 200），再免低消 -> 立即结清
  ok(await post(A, '/bar/pay/cancel-pending', { id: scanPayId }), '取消待付码')
  ok(await post(A, '/bar/pay/pay', { orderId: o, method: 3, amount: 30000, clearTable: false, requestId: rid() }), '收300现金')
  ok(await post(A, '/bar/pay/min-waive', { orderId: o, waived: true }), '免低消')
  const d = ok(await get(A, '/bar/order/get', { id: o }), '查单')
  assert.equal(d.status, 1, '已付齐实消费后免低消必须自动结清，不可滞留0欠款开台')
})

test('P0-4 搭台多单反结账重结不得重复收取低消补差', async () => {
  const t = nextTable()
  const oA = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2, minSpend: 100000 }), '主单A低消1000')
  ok(await post(A, '/bar/order/place', { orderId: oA, items: [{ productId: p200, quantity: 1 }], requestId: rid() }), 'A点200')
  const oB = ok(await post(A, '/bar/order/sub-open', { id: oA }), '开搭台子单B')
  ok(await post(A, '/bar/order/place', { orderId: oB, items: [{ productId: p300, quantity: 1 }], requestId: rid() }), 'B点300')

  // 先结 A（还有 B 未结 -> A 低消补差 0）
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId: oA }), 'A账单').minDiff, 0)
  ok(await post(A, '/bar/pay/pay', { orderId: oA, method: 3, amount: 20000, clearTable: false, requestId: rid() }), '结清A-200')

  // 后结 B（最后一张 -> B 补差 500，总共 800）
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId: oB }), 'B账单').minDiff, 50000)
  ok(await post(A, '/bar/pay/pay', { orderId: oB, method: 3, amount: 80000, clearTable: true, requestId: rid() }), '结清B-800')

  // 反结账 A：B 已冻结并付了 500 低消补差，A 重结不得再收 500
  ok(await post(A, '/bar/order/reopen', { orderId: oA, reason: '核对账单' }), '反结A')
  const infoA = ok(await get(A, '/bar/pay/info', { orderId: oA }), '反结后A账单')
  assert.equal(infoA.minDiff, 0, 'B已付完低消补差，反结A不得重复收低消')
  ok(await post(A, '/bar/pay/settle', { orderId: oA, clearTable: false }), 'A直接重结成功')
})

test('P0-5 搭台最后两张单并发结清：整组锁串行化，绝不双双逃低消', async () => {
  const t = nextTable()
  const oA = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2, minSpend: 100000 }), '主单A低消1000')
  ok(await post(A, '/bar/order/place', { orderId: oA, items: [{ productId: p200, quantity: 1 }], requestId: rid() }), 'A点200')
  const oB = ok(await post(A, '/bar/order/sub-open', { id: oA }), '开搭台子单B')
  ok(await post(A, '/bar/order/place', { orderId: oB, items: [{ productId: p300, quantity: 1 }], requestId: rid() }), 'B点300')

  const itemA = ok(await get(A, '/bar/order/get', { id: oA }), '查A').batches[0].items[0].id
  const itemB = ok(await get(A, '/bar/order/get', { id: oB }), '查B').batches[0].items[0].id
  // 各自按品分账付清自己的酒水（均保持 STATUS_OPEN）
  ok(await post(A, '/bar/pay/pay-items', { orderId: oA, method: 3, itemIds: [itemA], requestId: rid() }), 'A按品付200')
  ok(await post(A, '/bar/pay/pay-items', { orderId: oB, method: 3, itemIds: [itemB], requestId: rid() }), 'B按品付300')

  // 并发同时对 A 和 B 点结清：必须恰有一张成功（minDiff=0），另一张被拦截（差 500 低消）
  const [rA, rB] = await Promise.all([
    post(A, '/bar/pay/settle', { orderId: oA, clearTable: false }),
    post(A, '/bar/pay/settle', { orderId: oB, clearTable: false }),
  ])
  const okCount = [rA, rB].filter((r) => r.code === 0).length
  assert.equal(okCount, 1, `并发结清最后两单只能有一张免补差成功，实际: A=${rA.code}(${rA.msg}), B=${rB.code}(${rB.msg})`)
  const remainOrderId = rA.code === 0 ? oB : oA
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId: remainOrderId }), '余单查账').minDiff, 50000, '后结单必须承担500低消补差')
})

test('P0-6 按品分账呼叫现金带金额：拒绝部分金额，全额必须走 payItems 标已付防重收', async () => {
  const t = nextTable()
  const o = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId: o, items: [{ productId: p100, quantity: 1 }, { productId: p200, quantity: 1 }], requestId: rid() }), '点两杯')
  const items = ok(await get(A, '/bar/order/get', { id: o }), '查单').batches[0].items
  const item100 = items.find((i) => i.productId === p100).id

  // 按品传小于总额的部分金额 -> 必拒
  const rPart = await post(waiter, '/bar/cash-call/call', { orderId: o, amount: 4000, itemIds: [item100], requestId: rid() })
  assert.notEqual(rPart.code, 0, '按品分账呼现金禁止传小于该批金额的零散数')

  // 按品传全额 amount === target -> 吧台确认必须走 payItems 标 paidMark=true
  const ev = ok(await post(waiter, '/bar/cash-call/call', { orderId: o, amount: 10000, itemIds: [item100], requestId: rid() }), '按品全额呼现金')
  assert.equal(ok(await post(A, '/bar/cash-call/confirm', { id: ev, expectedAmount: 10000, requestId: rid() }), '吧台确认'), 10000)

  const afterItems = ok(await get(A, '/bar/order/get', { id: o }), '查单后').batches[0].items
  assert.equal(afterItems.find((i) => i.id === item100).paidMark, true, '必须标记 paidMark=true')

  // 再次对同一品项呼叫 -> 必须拒绝（防重收）
  const rDup = await post(waiter, '/bar/cash-call/call', { orderId: o, itemIds: [item100], requestId: rid() })
  assert.notEqual(rDup.code, 0, '已付品项再次呼叫现金必须拒绝')
})

test('P0-7 未结清整单收款后转单批次会搬迁实收款，无反结/退款权员工必须被拦截', async () => {
  const t1 = nextTable()
  const t2 = nextTable()
  const o1 = ok(await post(A, '/bar/order/open', { tableId: t1.id, guests: 2 }), '开桌1')
  const o2 = ok(await post(A, '/bar/order/open', { tableId: t2.id, guests: 2 }), '开桌2')
  const b1 = ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: p100, quantity: 1 }], requestId: rid() }), '批1-100')
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: p100, quantity: 1 }], requestId: rid() }), '批2-100')
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: p100, quantity: 1 }], requestId: rid() }), '批3-100')
  // 整单收 250 元现金（markItems=null，paidMark=false，单仍 STATUS_OPEN，转走批1后余单仅 200 元将触发搬迁 50 元实收）
  ok(await post(A, '/bar/pay/pay', { orderId: o1, method: 3, amount: 25000, clearTable: false, requestId: rid() }), '整单收250')

  const rDeny = await post(cashier, '/bar/order/transfer-batch', { batchId: b1, targetOrderId: o2 })
  assert.notEqual(rDeny.code, 0, '无反结/退款权员工不得通过转单批次搬迁实收款')

  // 老板具备权限 -> 转单成功且 50 元随批1迁到目标桌
  ok(await post(A, '/bar/order/transfer-batch', { batchId: b1, targetOrderId: o2 }), '老板转单带钱')
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId: o2 }), '目标桌已收').paid, 5000)
})

test('P0-8 主单转走后仅剩已结未清台子单时，子单接管物理桌主位防止重复开台', async () => {
  const t1 = nextTable()
  const t2 = nextTable()
  const oMain = ok(await post(A, '/bar/order/open', { tableId: t1.id, guests: 2 }), '开主单')
  ok(await post(A, '/bar/order/place', { orderId: oMain, items: [{ productId: p100, quantity: 1 }], requestId: rid() }), '主单点100')
  const oSub = ok(await post(A, '/bar/order/sub-open', { id: oMain }), '开子单')
  ok(await post(A, '/bar/order/place', { orderId: oSub, items: [{ productId: p100, quantity: 1 }], requestId: rid() }), '子单点100')

  // 构造「主单 OPEN + 子单 PAID 且仍在桌（open_key 未清）」边界场景
  sql(`update bar_order set status = 1 where id = ${Number(oSub)};`)

  ok(await post(A, '/bar/order/move', { orderId: oMain, tableId: t2.id }), '主单移到t2')
  const dupOpen = await post(A, '/bar/order/open', { tableId: t1.id, guests: 1 })
  assert.notEqual(dupOpen.code, 0, '原桌尚有已结未清台子单在座，严禁重复开台')
})

test('P0-9 并台与转批次均严禁搬走先付未结（prepayPending）批次', async () => {
  const t1 = nextTable()
  const t2 = nextTable()
  const o1 = ok(await post(A, '/bar/order/open', { tableId: t1.id, guests: 2 }), '开桌1')
  const o2 = ok(await post(A, '/bar/order/open', { tableId: t2.id, guests: 2 }), '开桌2')
  const prepayBatchId = ok(await post(A, '/bar/order/place', {
    orderId: o1,
    items: [{ productId: p100, quantity: 1 }],
    prepay: true,
    requestId: rid(),
  }), '下先付未结批次')

  const rTransfer = await post(A, '/bar/order/transfer-batch', { batchId: prepayBatchId, targetOrderId: o2 })
  assert.notEqual(rTransfer.code, 0, 'transferBatch 必须拦截 prepayPending 批次')

  const rMerge = await post(A, '/bar/order/merge', { fromId: o1, toId: o2 })
  assert.notEqual(rMerge.code, 0, 'mergeOrder 必须拦截含 prepayPending 批次的源单')
})

test('Opus红队P1：搭台最后两单并发退掉各自最后一杯未付酒水，整组锁串行化绝不双双自动结清逃低消', async () => {
  const t = nextTable()
  const oA = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2, minSpend: 100000 }), '主单A低消1000')
  ok(await post(A, '/bar/order/place', { orderId: oA, items: [{ productId: p200, quantity: 1 }, { productId: p100, quantity: 1 }], requestId: rid() }), 'A点200+100')
  const oB = ok(await post(A, '/bar/order/sub-open', { id: oA }), '开搭台子单B')
  ok(await post(A, '/bar/order/place', { orderId: oB, items: [{ productId: p300, quantity: 1 }, { productId: p100, quantity: 1 }], requestId: rid() }), 'B点300+100')

  const itemsA = ok(await get(A, '/bar/order/get', { id: oA }), '查A').batches[0].items
  const itemsB = ok(await get(A, '/bar/order/get', { id: oB }), '查B').batches[0].items
  const paidA = itemsA.find((i) => i.productId === p200).id
  const unpaidA = itemsA.find((i) => i.productId === p100).id
  const paidB = itemsB.find((i) => i.productId === p300).id
  const unpaidB = itemsB.find((i) => i.productId === p100).id
  // 各自按品付掉已点酒水（A付200，B付300；总低消1000，若两单同时退掉各自100未付酒水，总消费仅500仍差500低消）
  ok(await post(A, '/bar/pay/pay-items', { orderId: oA, method: 3, itemIds: [paidA], requestId: rid() }), 'A付200')
  ok(await post(A, '/bar/pay/pay-items', { orderId: oB, method: 3, itemIds: [paidB], requestId: rid() }), 'B付300')

  // 并发退掉 A 和 B 各自最后一杯未付的 100 元酒：最多只能有一单自动结清（另一单因承担 500 低消必须保持 STATUS_OPEN！）
  const [vA, vB] = await Promise.all([
    post(A, '/bar/order/void-item', { itemId: unpaidA, quantity: 1, reason: '并发退A' }),
    post(A, '/bar/order/void-item', { itemId: unpaidB, quantity: 1, reason: '并发退B' }),
  ])
  assert.equal(vA.code, 0, `退A应成功：${vA.msg}`)
  assert.equal(vB.code, 0, `退B应成功：${vB.msg}`)
  const dA = ok(await get(A, '/bar/order/get', { id: oA }), '退后查A')
  const dB = ok(await get(A, '/bar/order/get', { id: oB }), '退后查B')
  const closedCount = [dA, dB].filter((d) => d.status === 1).length
  assert.equal(closedCount, 1, `并发退最后未付酒只能有一单自动结清，绝不能两单同时逃低消！实际 A.status=${dA.status}, B.status=${dB.status}`)
  const openId = dA.status === 0 ? oA : oB
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId: openId }), '余单低消').minDiff, 50000, '留下未结单必须补齐500低消')
})
