// 0.9.0 Phase 3（2026-12-15）：
// #4 独立管理审批中心（退品/换品/超额赠送/审核记录 4 栏 + 超额赠送审批通过豁免额度限制且记在申请人名下）
// #9 已付款商品换品审批（未付款禁换、低价禁换、平价直出票不产生退款、高价挂起待补差付清后自动出票、支持反悔取消待补差）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, rid } from './lib.mjs'

const CASH = 3
let ctx, A, waiter, mgr
const tables = []
let p88, p88b, p150, p50
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const nextTable = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }

before(async () => {
  ctx = await createShops(['A'], 'v90-Phase3')
  ;({ A } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'S', start: 1, count: 6, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'S' + (i + 1) }))
  const catId = ok(await post(A, '/bar/category/create', { name: '特调' }), '建分类')
  p50 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '苏打特饮50', price: 5000 }), '50元酒')
  p88 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '桂花尼格罗尼88', price: 8800 }), '88元酒A')
  p88b = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '烟熏教父88', price: 8800 }), '88元酒B')
  p150 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '麦卡伦单杯150', price: 15000 }), '150元酒')
  waiter = await addStaff(A, '营销阿杰', { canCash: true, canGift: true, giftCap: 5000 }) // 额度 50 元
  mgr = await addStaff(A, '店长林夕', { canCash: true, canVoid: true, canRefund: true, canAdmin: true })
})
after(async () => { await ctx.cleanup() })

test('#9 换品红线：未付款禁换、低价禁换；平价换品审批通过直出新品票且不产生退款', async () => {
  const t = nextTable()
  const orderId = ok(await post(waiter, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台S1')
  ok(await post(waiter, '/bar/order/place', { orderId, items: [{ productId: p88, quantity: 1 }], requestId: rid() }), '点88元酒')
  const d1 = ok(await get(waiter, '/bar/order/get', { id: orderId }), '查单1')
  const item = d1.batches[0].items[0]

  // 1) 1.0.10 昨日-26（3-2A）：无退品权服务员对已出票未付款商品换品须走换品审批（先挂审再驳回，继续后续已付换品用例）
  const unpaidSwap = ok(await post(waiter, '/bar/approval/swap-submit', {
    itemId: item.id, newProductId: p88b, newQuantity: 1, reason: '想换口味',
  }), '未付款已出票商品换品挂审')
  assert.equal(unpaidSwap.mode, 'pending', '无权服务员换已出票未付商品须挂审')
  ok(await post(mgr, '/bar/approval/review', { requestId: unpaidSwap.requestId, approve: false, note: '先驳回测已付换品' }), '驳回未付换品')

  // 2) 按品现金付款该商品（paidMark=true）
  ok(await post(waiter, '/bar/pay/pay-items', { orderId, method: CASH, itemIds: [item.id], requestId: rid() }), '现金按品付88')

  // 3) 换低价 50 元 -> 必须拦截（金额不足无法换品）
  const lowSwap = await post(waiter, '/bar/approval/swap-submit', {
    itemId: item.id, newProductId: p50, newQuantity: 1, reason: '换便宜酒',
  })
  assert.equal(lowSwap.code, 1100049012, '低价换品必须严格拦截')

  // 4) 换平价 88 元 -> 落待审（reqType=2）
  const sub = ok(await post(waiter, '/bar/approval/swap-submit', {
    itemId: item.id, newProductId: p88b, newQuantity: 1, reason: '客人换烟熏教父',
  }), '提交平价换品审批')
  assert.equal(sub.mode, 'pending')

  const sum = ok(await get(mgr, '/bar/approval/summary'), '查待审角标')
  assert.equal(sum.swapCount, 1)

  // 5) 店长审批同意 -> 原品退掉 + 新品直出票（paidMark=true, held=false, swapDiffPending=false）
  ok(await post(mgr, '/bar/approval/review', { requestId: sub.requestId, approve: true }), '同意平价换品')
  const d2 = ok(await get(mgr, '/bar/order/get', { id: orderId }), '换品后查单')
  const allItems = d2.batches.flatMap((b) => b.items)
  const oldRow = allItems.find((i) => i.id === item.id)
  const newRow = allItems.find((i) => i.productId === p88b)
  assert.equal(oldRow.voidQuantity, 1, '原商品应已退')
  assert.ok(newRow, '应生成换购新品行')
  assert.equal(newRow.paidMark, true, '平价换品新品应标已付')
  assert.equal(newRow.held, false, '平价换品应直接出吧台票不挂起')
  assert.equal(newRow.swapDiffPending, false)

  const pi = ok(await get(mgr, '/bar/pay/info', { orderId }), '查账单')
  assert.equal(pi.payable, 8800)
  assert.equal(pi.paid, 8800)
  assert.equal(pi.remaining, 0, '平价换品差价为 0，无待付无待退')
  assert.equal(pi.refunded, 0, '平价换品不产生退款')

  ok(await post(mgr, '/bar/pay/settle', { orderId, clearTable: true }), '清台S1')
})

test('#9 高价换品补差闭环：同意后挂起待补差 -> 精准补差后自动解除挂起出票；支持反悔取消待补差', async () => {
  // === 场景 A：补差付清自动出票（含同桌另有一杯未付 50 元酒，检验按品补差只收 62 元差价不误收 150 元！）===
  const t2 = nextTable()
  const orderId = ok(await post(waiter, '/bar/order/open', { tableId: t2.id, guests: 2 }), '开台S2')
  ok(await post(waiter, '/bar/order/place', {
    orderId, items: [{ productId: p88, quantity: 1 }, { productId: p50, quantity: 1 }], requestId: rid(),
  }), '点88+50')
  const d1 = ok(await get(waiter, '/bar/order/get', { id: orderId }), '查单S2')
  const item88 = d1.batches[0].items.find((i) => i.productId === p88)
  const item50 = d1.batches[0].items.find((i) => i.productId === p50)
  ok(await post(waiter, '/bar/pay/pay-items', { orderId, method: CASH, itemIds: [item88.id], requestId: rid() }), '先付88')

  const sub = ok(await post(waiter, '/bar/approval/swap-submit', {
    itemId: item88.id, newProductId: p150, newQuantity: 1, reason: '升级麦卡伦',
  }), '提交高价换品(88->150,补差62)')
  ok(await post(mgr, '/bar/approval/review', { requestId: sub.requestId, approve: true }), '同意高价换品')

  const d2 = ok(await get(mgr, '/bar/order/get', { id: orderId }), '同意后查单S2')
  const swapNew = d2.batches.flatMap((b) => b.items).find((i) => i.productId === p150)
  assert.ok(swapNew)
  assert.equal(swapNew.swapDiffPending, true, '高价换品同意后应处于待补差状态')
  assert.equal(swapNew.held, true, '待补差期间应挂起不出吧台票')
  assert.equal(swapNew.swapDiffAmount, 6200, '待补差额精确为 6200 分')

  // 按品支付该待补差项 -> 必须只收 6200 分差价（而非 15000 分），且付清后自动解除挂起出票！
  ok(await post(waiter, '/bar/pay/pay-items', { orderId, method: CASH, itemIds: [swapNew.id], requestId: rid() }), '付清62元补差')
  const d3 = ok(await get(mgr, '/bar/order/get', { id: orderId }), '补差后查单S2')
  const swapReleased = d3.batches.flatMap((b) => b.items).find((i) => i.id === swapNew.id)
  assert.equal(swapReleased.swapDiffPending, false, '补差付清后清除待补差标记')
  assert.equal(swapReleased.held, false, '补差付清后自动解除挂起出吧台票')
  assert.equal(swapReleased.paidMark, true)

  const pi = ok(await get(mgr, '/bar/pay/info', { orderId }), '补差后查账')
  assert.equal(pi.paid, 15000, '累计实收应为 88 + 62 = 150 元')
  assert.equal(pi.remaining, 5000, '同桌未付的 50 元酒仍待付 50 元，一分不差')

  // === 场景 B：反悔取消待补差，无痕恢复原已付款商品 ===
  const t3 = nextTable()
  const oid3 = ok(await post(waiter, '/bar/order/open', { tableId: t3.id, guests: 2 }), '开台S3')
  ok(await post(waiter, '/bar/order/place', { orderId: oid3, items: [{ productId: p88, quantity: 1 }], requestId: rid() }), '点88')
  const s3Item = ok(await get(waiter, '/bar/order/get', { id: oid3 }), '查单S3').batches[0].items[0]
  ok(await post(waiter, '/bar/pay/pay-items', { orderId: oid3, method: CASH, itemIds: [s3Item.id], requestId: rid() }), '付88')
  const sub3 = ok(await post(waiter, '/bar/approval/swap-submit', {
    itemId: s3Item.id, newProductId: p150, newQuantity: 1, reason: '换150',
  }), '提换品S3')
  ok(await post(mgr, '/bar/approval/review', { requestId: sub3.requestId, approve: true }), '同意S3')
  const new3 = ok(await get(mgr, '/bar/order/get', { id: oid3 }), '查S3新品').batches.flatMap((b) => b.items).find((i) => i.productId === p150)

  ok(await post(mgr, '/bar/approval/cancel-swap-diff', { itemId: new3.id }), '取消待补差')
  const d3After = ok(await get(mgr, '/bar/order/get', { id: oid3 }), '取消后查S3')
  const origRestored = d3After.batches.flatMap((b) => b.items).find((i) => i.id === s3Item.id)
  const newCanceled = d3After.batches.flatMap((b) => b.items).find((i) => i.id === new3.id)
  assert.equal(origRestored.voidQuantity, 0, '原商品恢复正常')
  assert.equal(origRestored.paidMark, true, '原商品恢复已付状态')
  assert.equal(newCanceled.voidQuantity, 1, '待补差新品已作废')
  const pi3 = ok(await get(mgr, '/bar/pay/info', { orderId: oid3 }), '取消后查账S3')
  assert.equal(pi3.payable, 8800)
  assert.equal(pi3.remaining, 0)
})

test('#4 独立管理审批中心：超额赠送提交审批 -> 同意后豁免额度生效；审核记录完整可查', async () => {
  const t4 = nextTable()
  const orderId = ok(await post(waiter, '/bar/order/open', { tableId: t4.id, guests: 2 }), '开台S4')

  // 员工额度仅 50 元，直接 place-gift 150 元会被拦截
  const direct = await post(waiter, '/bar/order/place-gift', {
    orderId, items: [{ productId: p150, quantity: 1 }], reason: '大客户招待', requestId: rid(),
  })
  assert.notEqual(direct.code, 0, '直接赠送150元应超额被拦')

  // 转交超额赠送审批
  const sub = ok(await post(waiter, '/bar/approval/over-gift-submit', {
    orderId, items: [{ productId: p150, quantity: 1 }], reason: 'VIP老客生日送一杯',
  }), '提交超额赠送审批')
  assert.equal(sub.mode, 'pending')

  const pendingList = ok(await get(mgr, '/bar/approval/list', { tab: 'pending', reqType: 3 }), '查超额赠送待审')
  assert.equal(pendingList.length, 1)
  assert.equal(pendingList[0].overGiftAmount, 15000)

  // 老板同意超额赠送 -> 自动落单并转赠，应收为 0
  ok(await post(A, '/bar/approval/review', { requestId: sub.requestId, approve: true, note: '熟客准予' }), '老板同意超额赠送')
  const d4 = ok(await get(A, '/bar/order/get', { id: orderId }), '查单S4')
  const gifted = d4.batches.flatMap((b) => b.items).find((i) => i.productId === p150)
  assert.ok(gifted, '超额赠送同意后应自动落单生成商品行')
  assert.equal(gifted.giftQuantity, 1)
  assert.equal(gifted.amount, 0, '赠品应收必须为 0')

  // 审核记录页签必须能查到刚审批的记录
  const history = ok(await get(A, '/bar/approval/list', { tab: 'history' }), '查审核记录')
  assert.ok(history.length >= 3, '审核记录应包含前面的换品与超额赠送审批历史')
  const ogRec = history.find((x) => x.id === sub.requestId)
  assert.ok(ogRec)
  assert.equal(ogRec.status, 1)
  assert.equal(ogRec.reviewNote, '熟客准予')
})
