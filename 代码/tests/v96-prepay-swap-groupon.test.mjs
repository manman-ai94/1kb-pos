// 0.9.6 四大核心功能（交接单 0.9.6）全链路自动化测试：
// #4  先付后出票未结批次（place prepay=true -> 未结不进出品/看板 -> 付清原子出票；手动取消 + 资金锁防误撤；超时参数设置权限与懒扫自动取消）
// #7  多商品换品（1 换多 / 多换多，低价拦截、平价直通、高价补差仅首行带 swapDiffAmount 且按品付清全组释放、撤销补差恢复全部原品、老单品参数兼容）
// #16 结账页团购验券直抵已点待验券套餐（不重复挂单、自动释放先付未结批次、防 1K 会员券串抵、防重券码）
// #17 团购已核销券码展示（在座单 / 订单详情 / 已结清历史单均完整返回 couponCodes）
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/v96-prepay-swap-groupon.test.mjs
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, addGroupon, setModules, rid, sql } from './lib.mjs'

const WX = 1
const CASH = 3
let ctx, A, B, manager, waiter, hall
const p = {}
const T = {}
let grouponSetId

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

async function openTable(who, tableId) {
  return ok(await post(who, '/bar/order/open', { tableId, guests: 2 }), '开台')
}

async function getOrder(id, who = A) {
  return ok(await get(who, '/bar/order/get', { id }), '查订单详情')
}

before(async () => {
  ctx = await createShops(['A', 'B'], '0.9.6 重头功能测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'output'])
  hall = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建大厅')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId: hall, prefix: 'V', start: 1, count: 10, seats: 4 }), '建桌')
  ids.forEach((id, i) => { T['V' + (i + 1)] = id })
  const cat = ok(await post(A, '/bar/category/create', { name: '精选酒水' }), '建分类')
  p.a30 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '苏打水', price: 3000, requestId: rid() }), '建苏打水')
  p.b60 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '精酿IPA', price: 6000, requestId: rid() }), '建精酿')
  p.c80 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 8000, requestId: rid() }), '建金汤力')
  p.d90 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '单一麦芽', price: 9000, requestId: rid() }), '建麦芽')
  p.e100 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '蓝带干邑', price: 10000, requestId: rid() }), '建干邑')
  grouponSetId = await addGroupon(A, {
    platform: 1, // 美团
    type: 1,     // 套餐
    name: '美团双人微醺套餐',
    price: 18800,
    contents: [{ qty: 2, productIds: [p.b60] }]
  })
  manager = await addStaff(A, '店长阿强', { canVoid: true, canGift: true, canRefund: true, canShift: true, canSeeSales: true, canAdmin: true, canCash: true })
  waiter = await addStaff(A, '服务员小李', { canVoid: false, canGift: true, canCash: false })
})

after(async () => {
  await ctx.cleanup()
})

test('#4a 先付后出票主链路：prepay=true 不进出品与看板，付清后原子释放出票', async () => {
  const orderId = await openTable(A, T.V1)
  const batchId = ok(await post(waiter, '/bar/order/place', {
    orderId,
    items: [{ productId: p.b60, quantity: 2 }],
    prepay: true,
    requestId: rid()
  }), '先付下单')

  let detail = await getOrder(orderId)
  const b = detail.batches.find((x) => x.id === batchId)
  assert.ok(b, '批次存在')
  assert.equal(b.prepayPending, true, '未结待付标记为 true')
  assert.equal(b.prepayCanceled, false)
  assert.equal(b.made, false, '未付清不得出票')
  assert.ok(b.prepayExpireAt != null && b.prepayExpireAt > Date.now(), '默认 10 分钟内有效倒计时')
  assert.equal(b.items[0].held, true, '商品行处于挂起待付状态')

  // 未付清前：不得进待出品列表、不得进出品看板、不得进老板看板排行、不可手动标出品或叫起
  const pendingBatches = ok(await get(A, '/bar/order/pending-batches'), '待出品')
  assert.ok(!pendingBatches.some((x) => x.batchId === batchId), '未结批次不进吧台待出品')
  const outputBoard = ok(await get(A, '/bar/output/board', { range: 'day' }), '出品看板')
  assert.equal(outputBoard.products.length, 0, '未结批次不计入出品看板')
  const cards = ok(await get(A, '/bar/work/dashboard-cards', { range: 'today' }), '老板看板卡片')
  assert.equal(cards.productSalesRank.length, 0, '未结批次不计入酒水销售排行')
  assert.equal(cards.outputStatus.length, 0, '未结批次不计入商品出品排行')

  assert.notEqual((await post(A, '/bar/order/batch-made', { batchId })).code, 0, '未付清禁止手动标出品')
  assert.notEqual((await post(A, '/bar/order/item-fire', { itemId: b.items[0].id })).code, 0, '未付清禁止叫起')

  // 按品分账付清该未结批次 -> 原子释放为已出票
  ok(await post(A, '/bar/pay/pay-items', {
    orderId,
    method: CASH,
    itemIds: [b.items[0].id],
    requestId: rid()
  }), '按品现结未结批次')

  detail = await getOrder(orderId)
  const bAfter = detail.batches.find((x) => x.id === batchId)
  assert.equal(bAfter.prepayPending, false, '付清后解除未结待付状态')
  assert.equal(bAfter.made, true, '付清后自动出吧台票')
  assert.equal(bAfter.prepayExpireAt ?? null, null, '付清后清除到期时间')
  assert.equal(bAfter.items[0].held, false, '付清后解除挂起')
  assert.equal(bAfter.items[0].paidMark, true)

  // 付清后立刻进入出品看板与老板看板
  const outputAfter = ok(await get(A, '/bar/output/board', { range: 'day' }), '付清后出品看板')
  const ipaRow = outputAfter.products.find((x) => x.name === '精酿IPA')
  assert.ok(ipaRow && ipaRow.quantity === 2, '付清后计入出品看板 2 份')
  const cardsAfter = ok(await get(A, '/bar/work/dashboard-cards', { range: 'today' }), '付清后老板看板')
  assert.ok(cardsAfter.outputStatus.some((x) => x.name === '精酿IPA' && x.outputQty === 2), '付清后计入老板看板出品排行')

  ok(await post(A, '/bar/pay/settle', { orderId, clearTable: true }), '结清清台')
})

test('#4b 未结批次手动取消与资金守门（零损无退品记录、拦普通后结、拦待扫码、拦已付、拦跨店）', async () => {
  const orderId = await openTable(A, T.V2)
  // 普通后结批次
  const postBatchId = ok(await post(A, '/bar/order/place', {
    orderId,
    items: [{ productId: p.a30, quantity: 1 }],
    prepay: false,
    requestId: rid()
  }), '普通后结下单')
  // 先付未结批次
  const prepayBatchId = ok(await post(A, '/bar/order/place', {
    orderId,
    items: [{ productId: p.c80, quantity: 1 }],
    prepay: true,
    requestId: rid()
  }), '先付未结下单')

  // 1) 普通后结批次不允许走取消未结
  const rPost = await post(A, '/bar/order/cancel-prepay-batch', { batchId: postBatchId })
  assert.equal(rPost.code, 1100050011, '普通后结批次拒绝取消未结')

  // 2) 跨店隔离：B 店不能取消 A 店的未结批次
  const rCross = await post(B, '/bar/order/cancel-prepay-batch', { batchId: prepayBatchId })
  assert.notEqual(rCross.code, 0, '跨店禁止取消未结批次')

  // 3) 有待支付扫码单时禁止取消未结批次
  const pendingPayId = ok(await post(A, '/bar/pay/pay', {
    orderId,
    method: WX,
    amount: 8000,
    clearTable: false,
    requestId: rid()
  }), '出微信待扫收款码')
  const rWithPending = await post(A, '/bar/order/cancel-prepay-batch', { batchId: prepayBatchId })
  assert.equal(rWithPending.code, 1100005005, '有待扫码支付时拦取消未结（PAY_HAS_PENDING）')
  ok(await post(A, '/bar/pay/cancel-pending', { id: pendingPayId }), '取消待扫收款码')

  // 4) 有整单超额已付（撤销后 normalDue < 0）时禁止取消未结批次
  const overPayId = ok(await post(A, '/bar/pay/pay', {
    orderId,
    method: CASH,
    amount: 5000, // 普通后结只有 3000，已付 5000 覆盖了未结批次里的 2000
    clearTable: false,
    requestId: rid()
  }), '整单部分现结 50 元')
  const rOver = await post(A, '/bar/order/cancel-prepay-batch', { batchId: prepayBatchId })
  assert.equal(rOver.code, 1100050012, '撤销会导致实收大于应收时拦取消未结')
  ok(await post(A, '/bar/pay/refund', { paymentId: overPayId, amount: 5000, reason: '测试退回', requestId: rid() }), '退回 50 元')

  // 5) 干净未结批次可手动取消：总价回落到 3000，不写退品损耗记录，已取消批次不可转单
  ok(await post(waiter, '/bar/order/cancel-prepay-batch', { batchId: prepayBatchId }), '服务员手动取消未结批次')
  const detail = await getOrder(orderId)
  const cb = detail.batches.find((x) => x.id === prepayBatchId)
  assert.equal(cb.prepayPending, false)
  assert.equal(cb.prepayCanceled, true)
  assert.equal(cb.items[0].voidQuantity, 1)
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId }), '取消后查账').total, 3000, '总价精确扣回 8000 只剩后结 3000')

  const adjCount = sql(`select count(*) from bar_order_adjust where tenant_id = ${Number(A.tenantId)} and order_id = ${Number(orderId)} and deleted = 0;`)[0]
  assert.equal(Number(adjCount), 0, '取消未结批次不产生退品损耗流水')

  const otherOrderId = await openTable(A, T.V3)
  const rTransfer = await post(A, '/bar/order/transfer-batch', { batchId: prepayBatchId, toTableId: T.V3 })
  assert.notEqual(rTransfer.code, 0, '已取消的未结批次禁止转单')
  ok(await post(A, '/bar/order/cancel', { id: otherOrderId }), '撤空台 V3')

  // 结清 V2
  ok(await post(A, '/bar/pay/pay', { orderId, method: CASH, amount: 3000, clearTable: true, requestId: rid() }), '结清 V2')
})

test('#4c 超时自动取消参数权限 + 到期懒扫自动取消（有待扫码单保护不误删）', async () => {
  // 1) 参数校验与权限
  assert.notEqual((await post(waiter, '/bar/shop/unpaid-cancel', { minutes: 5 })).code, 0, '无后台管理权限员工不可改自动取消分钟')
  assert.notEqual((await post(A, '/bar/shop/unpaid-cancel', { minutes: -1 })).code, 0, '负数分钟报错')
  assert.notEqual((await post(A, '/bar/shop/unpaid-cancel', { minutes: 121 })).code, 0, '超过 120 分钟报错')

  // 0 关闭自动取消 -> 下单不写入 prepayExpireAt
  ok(await post(manager, '/bar/shop/unpaid-cancel', { minutes: 0 }), '有管理权员工设为 0 关闭')
  assert.equal(ok(await get(A, '/bar/shop/me'), 'shop me').unpaidCancelMinutes, 0)
  assert.equal(ok(await get(A, '/bar/shop/setting'), 'shop setting').unpaidCancelMinutes, 0)

  const oZero = await openTable(A, T.V4)
  const bNoExpire = ok(await post(A, '/bar/order/place', {
    orderId: oZero,
    items: [{ productId: p.a30, quantity: 1 }],
    prepay: true,
    requestId: rid()
  }), '关闭自动取消后下单')
  const dZero = await getOrder(oZero)
  assert.equal(dZero.batches.find((x) => x.id === bNoExpire).prepayExpireAt ?? null, null, 'minutes=0 时不设到期时间')
  ok(await post(A, '/bar/order/cancel-prepay-batch', { batchId: bNoExpire }), '取消测试批次')
  ok(await post(A, '/bar/order/cancel', { id: oZero }), '撤空台 V4')

  // 2) 恢复 5 分钟 -> 模拟两笔到期批次（一笔纯未付、一笔正在等扫码）
  ok(await post(A, '/bar/shop/unpaid-cancel', { minutes: 5 }), '设为 5 分钟')
  assert.equal(ok(await get(A, '/bar/shop/me'), 'shop me').unpaidCancelMinutes, 5)

  const oExp1 = await openTable(A, T.V5)
  const bExp1 = ok(await post(A, '/bar/order/place', {
    orderId: oExp1,
    items: [{ productId: p.b60, quantity: 1 }],
    prepay: true,
    requestId: rid()
  }), 'V5 先付下单')

  const oExp2 = await openTable(A, T.V6)
  const bExp2 = ok(await post(A, '/bar/order/place', {
    orderId: oExp2,
    items: [{ productId: p.b60, quantity: 1 }],
    prepay: true,
    requestId: rid()
  }), 'V6 先付下单')
  const pendingWx = ok(await post(A, '/bar/pay/pay', {
    orderId: oExp2,
    method: WX,
    amount: 6000,
    clearTable: false,
    requestId: rid()
  }), 'V6 出微信待扫码')

  // 将两笔批次到期时间回拨 2 分钟
  sql(`update bar_order_batch set prepay_expire_at = date_sub(now(), interval 2 minute) where tenant_id = ${Number(A.tenantId)} and id in (${Number(bExp1)}, ${Number(bExp2)});`)

  // 调用 open-list 触发同租户懒扫
  const opens = ok(await get(A, '/bar/order/open-list'), '打开桌台触发到期懒扫')
  const d1 = await getOrder(oExp1)
  const d2 = await getOrder(oExp2)
  assert.equal(d1.batches.find((x) => x.id === bExp1).prepayCanceled, true, 'V5 纯未付到期已自动取消')
  assert.equal(d1.batches.find((x) => x.id === bExp1).prepayPending, false)
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId: oExp1 }), 'V5 查账').total, 0, 'V5 总价回 0')
  assert.equal(opens.find((o) => o.id === oExp1).amount ?? opens.find((o) => o.id === oExp1).payable ?? 0, 0, 'open-list 同步反映已自动取消')

  // V6 有待扫码单，必须受保护不被误取消！
  assert.equal(d2.batches.find((x) => x.id === bExp2).prepayCanceled, false, 'V6 有待扫码支付保护不误取消')
  assert.equal(d2.batches.find((x) => x.id === bExp2).prepayPending, true)

  // 清理 V5、V6
  ok(await post(A, '/bar/order/cancel', { id: oExp1 }), '撤 V5')
  ok(await post(A, '/bar/pay/cancel-pending', { id: pendingWx }), '取消 V6 待扫码')
  ok(await post(A, '/bar/order/cancel-prepay-batch', { batchId: bExp2 }), '取消 V6 未结批次')
  ok(await post(A, '/bar/order/cancel', { id: oExp2 }), '撤 V6')
})

test('#7 多商品换品：低价拦、1 换多平价直通、多换多高价待审与撤销恢复、按品补差全组释放、旧单品入参兼容', async () => {
  const orderId = await openTable(A, T.V7)
  ok(await post(A, '/bar/order/place', {
    orderId,
    items: [
      { productId: p.b60, quantity: 1 }, // 6000
      { productId: p.d90, quantity: 1 }  // 9000
    ],
    requestId: rid()
  }), '点两样酒')
  let detail = await getOrder(orderId)
  const itemB60 = detail.batches[0].items.find((x) => x.productId === p.b60)
  const itemD90 = detail.batches[0].items.find((x) => x.productId === p.d90)
  ok(await post(A, '/bar/pay/pay-items', {
    orderId,
    method: CASH,
    itemIds: [itemB60.id, itemD90.id],
    requestId: rid()
  }), '先按品付清两样（共 15000）')

  // 1) 低价拦截：15000 换成 6000+8000=14000 拒绝
  const rLow = await post(A, '/bar/approval/swap-submit', {
    itemIds: [itemB60.id, itemD90.id],
    newItems: [{ productId: p.b60, quantity: 1 }, { productId: p.c80, quantity: 1 }],
    reason: '换低价测试'
  })
  assert.notEqual(rLow.code, 0, '新总价小于原总价必须拦截')

  // 2) 1 换多平价直通（店长有退品权）：6000 换成 2 份 3000 苏打水（自动合并同品数量为 2）
  const rEven = ok(await post(manager, '/bar/approval/swap-submit', {
    itemIds: [itemB60.id],
    newItems: [{ productId: p.a30, quantity: 1 }, { productId: p.a30, quantity: 1 }],
    reason: '口味换两杯苏打水'
  }), '1 换 2 平价直通')
  assert.equal(rEven.mode, 'swapped', '有退品权平价直接通过')

  detail = await getOrder(orderId)
  const allItems1 = detail.batches.flatMap((b) => b.items)
  assert.equal(allItems1.find((x) => x.id === itemB60.id).voidQuantity, 1, '原品精酿已退')
  const newSoda = allItems1.find((x) => x.productId === p.a30 && x.voidQuantity === 0)
  assert.ok(newSoda && newSoda.quantity === 2, '合并生成 2 份苏打水新品行')
  assert.ok(newSoda.paidMark && !newSoda.swapDiffPending, '平价新品直接标已付且非待补差')

  // 3) 多换多高价待审（服务员无退品权）：[苏打水x2=6000, 麦芽9000]=15000 -> [金汤力8000, 干邑10000]=18000（2 个不同新品行，差价 3000）
  const rHighWait = ok(await post(waiter, '/bar/approval/swap-submit', {
    itemIds: [newSoda.id, itemD90.id],
    newItems: [
      { productId: p.c80, quantity: 1 },
      { productId: p.e100, quantity: 1 }
    ],
    reason: '升级金汤力与干邑'
  }), '服务员提交多换多高价换品')
  assert.equal(rHighWait.mode, 'pending', '无退品权进入待审')

  // 待审期间：全部 2 个原品都带 pendingReqType=swap 且不可重复换品
  detail = await getOrder(orderId)
  const lockedIds = [newSoda.id, itemD90.id]
  for (const lid of lockedIds) {
    const it = detail.batches.flatMap((b) => b.items).find((x) => x.id === lid)
    assert.equal(it.pendingReqType, 2, `原品 ${lid} 处于换品待审`)
  }
  const rDupSwap = await post(A, '/bar/approval/swap-submit', {
    itemIds: [itemD90.id],
    newItems: [{ productId: p.e100, quantity: 1 }],
    reason: '重复提交'
  })
  assert.notEqual(rDupSwap.code, 0, '已被待审锁定的原品禁止重复提交换品')

  // 审批列表返回结构化 swapOldItems / swapNewItems
  const apList = ok(await get(A, '/bar/approval/list', { status: 0, type: 'swap' }), '审批列表')
  const apRow = apList.find((x) => x.id === rHighWait.requestId)
  assert.ok(apRow, '审批单在待审列表中')
  assert.equal(apRow.swapOldItems.length, 2, '包含 2 条原品快照')
  assert.equal(apRow.swapNewItems.length, 2, '包含 2 条新品快照')
  assert.equal(apRow.swapDiffAmount, 3000)

  // 店主通过审批 -> 原 2 品全退，新 2 品创建且仅首行带 swapDiffAmount=3000、次行=0
  ok(await post(A, '/bar/approval/review', { requestId: rHighWait.requestId, approve: true }), '通过多换多换品')
  detail = await getOrder(orderId)
  const swapNew1 = detail.batches.flatMap((b) => b.items).filter((x) => x.swapRequestId === rHighWait.requestId)
  assert.equal(swapNew1.length, 2, '新生成 2 行待补差商品')
  assert.ok(swapNew1.every((x) => x.swapDiffPending && x.held && !x.paidMark), '2 行均处于待补差挂起')
  const diffAmounts = swapNew1.map((x) => x.swapDiffAmount).sort((a, b) => b - a)
  assert.deepEqual(diffAmounts, [3000, 0], '仅首行挂载差价 3000，副行 0 防叠加翻倍')
  const payInfo1 = ok(await get(A, '/bar/pay/info', { orderId }), '查待补差应付')
  assert.equal(payInfo1.normalDue, 3000, '整单精确待付 3000')

  // 4) 撤销待补差换品（故意传副行 swapDiffAmount=0 的 ID）：原子作废全部 2 行新品并恢复全部 2 行原品！
  const zeroRow = swapNew1.find((x) => x.swapDiffAmount === 0)
  ok(await post(A, '/bar/approval/cancel-swap-diff', { itemId: zeroRow.id }), '撤销多品换品补差')
  detail = await getOrder(orderId)
  const allAfterCancel = detail.batches.flatMap((b) => b.items)
  for (const nid of swapNew1.map((x) => x.id)) {
    const row = allAfterCancel.find((x) => x.id === nid)
    assert.equal(row.voidQuantity, 1, '全部新品行已作废')
    assert.equal(row.swapDiffPending, false)
  }
  for (const lid of lockedIds) {
    const row = allAfterCancel.find((x) => x.id === lid)
    assert.equal(row.voidQuantity, 0, '全部原品已恢复')
    assert.equal(row.paidMark, true, '原品已付标记恢复')
  }
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId }), '撤销后查账').normalDue, 0, '撤销后欠款归 0')

  // 5) 再次直通多换多高价换品 -> 同时传全部 2 行新品 ID 走 pay-items，验证精确扣 3000（绝不把副行按 10000 算！）且全组释放出票
  const rHighDirect = ok(await post(A, '/bar/approval/swap-submit', {
    itemIds: [newSoda.id, itemD90.id],
    newItems: [
      { productId: p.c80, quantity: 1 },
      { productId: p.e100, quantity: 1 }
    ],
    reason: '直接升级金汤力与干邑'
  }), '店主直通多换多高价')
  assert.equal(rHighDirect.mode, 'swapped_diff')
  detail = await getOrder(orderId)
  const swapNew2 = detail.batches.flatMap((b) => b.items).filter((x) => x.swapRequestId === rHighDirect.requestId)
  assert.equal(swapNew2.length, 2)

  // 再往同桌加一杯普通未付酒（6000），专门检验 pay-items 传 [new0, new1] 时不会因为 normalDue=9000 而多收副行 10000！
  ok(await post(A, '/bar/order/place', { orderId, items: [{ productId: p.b60, quantity: 1 }], requestId: rid() }), '同桌加一杯普通后结精酿')
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId }), '含加酒待付').normalDue, 9000)

  const diffPayId = ok(await post(A, '/bar/pay/pay-items', {
    orderId,
    method: CASH,
    itemIds: swapNew2.map((x) => x.id),
    requestId: rid()
  }), '按品补清多商品换品差价')
  assert.ok(diffPayId)
  // 关键金额红线：只收了 3000，剩余应正好是后加精酿的 6000！
  const infoAfterDiff = ok(await get(A, '/bar/pay/info', { orderId }), '补差后待付')
  assert.equal(infoAfterDiff.normalDue, 6000, '补差精确收 3000，副行绝对不能多收 10000')
  detail = await getOrder(orderId)
  const swapNew2After = detail.batches.flatMap((b) => b.items).filter((x) => x.swapRequestId === rHighDirect.requestId)
  assert.ok(swapNew2After.every((x) => x.paidMark && !x.swapDiffPending && !x.held), '补差后两行新品全部解除挂起并标已付')
  const swapBatch = detail.batches.find((b) => b.items.some((x) => x.id === swapNew2After[0].id))
  assert.equal(swapBatch.made, true, '补差后批次自动出吧台票')

  // 6) 老单品参数兼容测试（itemId + newProductId + newQuantity）
  const extraBeer = detail.batches.flatMap((b) => b.items).find((x) => x.productId === p.b60 && x.voidQuantity === 0)
  ok(await post(A, '/bar/pay/pay-items', { orderId, method: CASH, itemIds: [extraBeer.id], requestId: rid() }), '付清精酿')
  const rLegacy = ok(await post(A, '/bar/approval/swap-submit', {
    itemId: extraBeer.id,
    newProductId: p.b60,
    newQuantity: 1,
    reason: '老单品参数兼容'
  }), '老单品入参换品')
  assert.equal(rLegacy.mode, 'swapped')
  ok(await post(A, '/bar/pay/settle', { orderId, clearTable: true }), '结清 V7')
})

test('#16 & #17 结账页团购验券直抵已点待核套餐 + 自动释放先付批次 + 全链路返回已核销券码', async () => {
  const orderId = await openTable(A, T.V8)
  const batchId = ok(await post(A, '/bar/order/place', {
    orderId,
    items: [{ grouponId: grouponSetId, quantity: 1 }],
    prepay: true,
    requestId: rid()
  }), '先付下单团购套餐')

  let detail = await getOrder(orderId)
  const setItem = detail.batches[0].items.find((x) => x.kind === 1)
  assert.ok(setItem, '存在团购套餐主行')
  assert.equal(detail.batches[0].prepayPending, true, '核券前处于未结待付')
  assert.deepEqual(setItem.couponCodes || [], [], '核券前无券码')
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId }), '核券前查账').setDue, 18800)

  // 1) 会员赠品券（1K 开头）禁止传 targetItemId 抵扣团购套餐
  const rMemberCode = await post(A, '/bar/order/groupon-scan-verify', {
    orderId,
    code: '1K-TEST-0001',
    targetItemId: setItem.id,
    requestId: rid()
  })
  assert.equal(rMemberCode.code, 1100050013, '1K 会员券禁止抵扣团购套餐')

  // 2) 跨店隔离：B 店不能抵扣 A 店的团购行
  const rCrossG = await post(B, '/bar/order/groupon-scan-verify', {
    orderId,
    code: 'MT-9600-CROSS',
    targetItemId: setItem.id,
    requestId: rid()
  })
  assert.notEqual(rCrossG.code, 0, '跨店禁止验券抵扣')

  // 3) 结账页传 targetItemId 验券直抵已点团购套餐（不重复新增套餐行，自动释放先付批次）
  const code = 'MT-9600-8899'
  const rVerify = ok(await post(A, '/bar/order/groupon-scan-verify', {
    orderId,
    code,
    platform: 1,
    grouponId: grouponSetId,
    targetItemId: setItem.id,
    requestId: rid()
  }), '扫码直抵已点团购套餐')
  assert.equal(rVerify.itemId, setItem.id, '直接返回被抵扣的原套餐行 ID')
  assert.equal(rVerify.kind, 'groupon_offset')

  // 4) 重复券码二次抵扣必须拦截
  const rDupCode = await post(A, '/bar/order/groupon-scan-verify', {
    orderId,
    code,
    platform: 1,
    grouponId: grouponSetId,
    targetItemId: setItem.id,
    requestId: rid()
  })
  assert.notEqual(rDupCode.code, 0, '同券码或已核满套餐拒绝重复抵扣')

  // 5) 核验无重复套餐行、setDue 归 0、先付未结批次自动释放出票、open-list 和 get 均返回 couponCodes
  detail = await getOrder(orderId)
  const setItems = detail.batches.flatMap((b) => b.items).filter((x) => x.kind === 1)
  assert.equal(setItems.length, 1, '未重复挂新团购套餐')
  assert.deepEqual(setItems[0].couponCodes, [code], 'get 返回已核销券码')
  assert.equal(detail.batches.find((b) => b.id === batchId).prepayPending, false, '核券后先付批次自动解除未结')
  assert.equal(detail.batches.find((b) => b.id === batchId).made, true, '核券后先付批次自动出吧台票')
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId }), '核券后查账').setDue, 0, '套餐欠券归 0')

  const openDetails = ok(await get(A, '/bar/order/open-details'), '在座单详情列表')
  const openSet = openDetails.find((o) => o.id === orderId).batches.flatMap((b) => b.items).find((x) => x.id === setItem.id)
  assert.deepEqual(openSet.couponCodes, [code], 'open-details 同步返回已核销券码')

  // 6) 结清清台后，历史订单详情仍完整返回 couponCodes
  ok(await post(A, '/bar/pay/settle', { orderId, clearTable: true }), '结清清台 V8')
  const closedDetail = await getOrder(orderId)
  const closedSet = closedDetail.batches.flatMap((b) => b.items).find((x) => x.id === setItem.id)
  assert.deepEqual(closedSet.couponCodes, [code], '已结清历史单详情仍展示已核销券码')
})

test('红队审计回归：P0-1 未结批禁退/改赠/催单；P1-1 队头跳过不饥饿；P1-2 多品换品挂审拦次批转单；P1-3 定金覆盖直出票', async () => {
  // P0-1: prepayPending 批次严禁退品、改赠、退品审批、超额赠送审批、催单
  const o1 = await openTable(A, T.V9)
  const b1 = ok(await post(waiter, '/bar/order/place', {
    orderId: o1,
    items: [{ productId: p.e100, quantity: 1 }],
    prepay: true,
    requestId: rid()
  }), 'V9 先付下单干邑')
  const it1 = (await getOrder(o1)).batches.find((b) => b.id === b1).items[0]
  assert.equal((await post(A, '/bar/order/gift-item', { itemId: it1.id, quantity: 1, reason: '改赠测试', requestId: rid() })).code, 1100050014, '未结批禁直接改赠')
  assert.equal((await post(A, '/bar/order/void-item', { itemId: it1.id, quantity: 1, reason: '退品测试', requestId: rid() })).code, 1100050014, '未结批禁直接退品')
  assert.equal((await post(waiter, '/bar/order/void-submit', { itemId: it1.id, quantity: 1, reason: '退品审批测试' })).code, 1100050014, '未结批禁提退品审批')
  assert.equal((await post(waiter, '/bar/approval/over-gift-submit', { orderId: o1, itemIds: [it1.id], reason: '超额赠测试' })).code, 1100050014, '未结批禁提超额赠审批')
  assert.equal((await post(A, '/bar/order/item-rush', { id: it1.id })).code, 1100050014, '未结批禁催单')

  // P1-1: V9 有待扫码单且过期，V10 在后无支付且过期 -> 触发懒扫时 V9 顺延不误撤、V10 照常自动取消不饥饿
  const wxPending = ok(await post(A, '/bar/pay/pay', {
    orderId: o1,
    method: WX,
    amount: 10000,
    clearTable: false,
    requestId: rid()
  }), 'V9 挂待扫码')
  const o2 = await openTable(A, T.V10)
  const b2 = ok(await post(waiter, '/bar/order/place', {
    orderId: o2,
    items: [{ productId: p.b60, quantity: 1 }],
    prepay: true,
    requestId: rid()
  }), 'V10 先付下单精酿')
  sql(`update bar_order_batch set prepay_expire_at = date_sub(now(), interval 3 minute) where tenant_id = ${Number(A.tenantId)} and id in (${Number(b1)}, ${Number(b2)});`)
  ok(await get(A, '/bar/order/open-details'), 'open-details 触发懒扫')
  const d1 = await getOrder(o1)
  const d2 = await getOrder(o2)
  const b1After = d1.batches.find((b) => b.id === b1)
  assert.equal(b1After.prepayCanceled, false, 'V9 有待扫码不取消')
  assert.ok(b1After.prepayExpireAt > Date.now(), 'V9 到期时间顺延让出队头')
  assert.equal(d2.batches.find((b) => b.id === b2).prepayCanceled, true, 'V10 未被队头阻塞，正常自动取消')

  ok(await post(A, '/bar/pay/cancel-pending', { id: wxPending }), '撤 V9 待扫码')
  ok(await post(A, '/bar/order/cancel-prepay-batch', { batchId: b1 }), '撤 V9 未结批')
  ok(await post(A, '/bar/order/cancel', { id: o1 }), '撤 V9')
  ok(await post(A, '/bar/order/cancel', { id: o2 }), '撤 V10')

  // P1-2: 多原品换品挂审覆盖第 1 轮 A 与第 2 轮 B -> 第 2 轮禁止被 transfer-batch 转走
  const oSwap = await openTable(A, T.V9)
  const swapB1 = ok(await post(A, '/bar/order/place', { orderId: oSwap, items: [{ productId: p.b60, quantity: 1 }], requestId: rid() }), '第 1 轮')
  const swapB2 = ok(await post(A, '/bar/order/place', { orderId: oSwap, items: [{ productId: p.d90, quantity: 1 }], requestId: rid() }), '第 2 轮')
  const dSwap = await getOrder(oSwap)
  const itemA = dSwap.batches.find((b) => b.id === swapB1).items[0]
  const itemB = dSwap.batches.find((b) => b.id === swapB2).items[0]
  ok(await post(A, '/bar/pay/pay-items', { orderId: oSwap, method: CASH, itemIds: [itemA.id, itemB.id], requestId: rid() }), '两轮均付清')
  const req = ok(await post(waiter, '/bar/approval/swap-submit', {
    itemIds: [itemA.id, itemB.id],
    newItems: [{ productId: p.c80, quantity: 1 }, { productId: p.e100, quantity: 1 }],
    reason: '跨轮多品换品'
  }), '提交跨轮多品换品待审')
  assert.equal(req.mode, 'pending')
  const rTransferB2 = await post(A, '/bar/order/transfer-batch', { batchId: swapB2, targetTableId: T.V10 })
  assert.notEqual(rTransferB2.code, 0, '处于多品换品 extra_json 挂审中的第 2 轮禁止被转单')
  ok(await post(A, '/bar/approval/review', { requestId: req.requestId, approve: false, note: '测试驳回' }), '驳回释放')
  ok(await post(A, '/bar/pay/settle', { orderId: oSwap, clearTable: true }), '结清 V9')

  // P1-3: 预订定金覆盖整单应付时，prepay=true 同事务立即释放出票（绝不挂起待自动取消）
  const rsvId = ok(await post(A, '/bar/reserve/create', {
    tableId: T.V10,
    name: '定金客',
    guests: 2,
    arriveTime: '21:00',
    deposit: 20000,
    method: WX,
    requestId: rid()
  }), '建带 200 元定金预订')
  const oDep = ok(await post(A, '/bar/reserve/arrive', { id: rsvId }), '预订到店开台')
  const bDep = ok(await post(waiter, '/bar/order/place', {
    orderId: oDep,
    items: [{ productId: p.b60, quantity: 1 }], // 60 元 < 200 元定金
    prepay: true,
    requestId: rid()
  }), '定金桌先付下单')
  const dDep = await getOrder(oDep)
  const depBatch = dDep.batches.find((b) => b.id === bDep)
  assert.equal(depBatch.prepayPending, false, '定金已覆盖，不再挂起未结待付')
  assert.equal(depBatch.made, true, '定金已覆盖，同事务自动出票')
  assert.equal(depBatch.prepayExpireAt ?? null, null, '定金已覆盖，无自动取消倒计时')
  ok(await post(A, '/bar/pay/settle-deposit', { orderId: oDep, clearTable: true }), '定金多退结清清台 V10')
})
