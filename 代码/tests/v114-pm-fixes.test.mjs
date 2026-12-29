// v1.1.4 产品经理 10 项核心后端与并发/资金/库存/存酒回归测试：
// #1：1 打 = 12 支多规格换算 -> 订单明细下发 unitRatio=12、存酒按 12 支计容与防超存、存 1 支即拦退 1 打、
//     多打（2 打=24 支）一次存酒放宽至 99 支、结账瞬间实时 XS 扣 12 支、反结账即时 TL(RXS) 冲回 +12 支（系统单禁手工反审）、
//     交班日结绝不双扣 XS、跨班反结账退 1 打重结净扣精确、多租户严格隔离；
// #9：新店全店提成规则未初始化 -> /bar/perf/rule 返回 effectiveFrom=null -> 从商品页直接设单品提成拦截 1100012041 ->
//     通过 /bar/perf/rule-save 初始化全店 0% 规则后 -> 商品页与批量设单品固定提成立即放行。
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, rid } from './lib.mjs'

let ctx, A, B
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}本应失败却成功`); return r }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let areaA, t1, t2, catBeer, prodBeerId, skuBottleId, skuDozenId

before(async () => {
  ctx = await createShops(['A', 'B'], 'v114多打存酒库存与提成初始化')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'perf', 'member'])

  areaA = ok(await post(A, '/bar/area/create', { name: '散台区' }), '建区域')
  const tids = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'T', start: 1, count: 2, seats: 4 }), '建桌台')
  ;[t1, t2] = tids

  catBeer = ok(await post(A, '/bar/category/create', { name: '瓶装啤酒' }), '建分类')
  // 创建多规格啤酒：默认单位「支」(ratio=1)，新增规格「打」(ratio=12)
  prodBeerId = ok(await post(A, '/bar/product/create', {
    categoryId: catBeer,
    name: '青岛纯生',
    price: 2000,
    costPrice: 800,
    manageStock: true,
    storagePolicy: 1, // 仅整支可存
    storageDays: 30,
    status: 0,
    skus: [
      { name: '支', unitName: '支', price: 2000, isDefault: true, isWholeBottle: true, sellable: true, unitRatio: 1 },
      { name: '打', unitName: '打', price: 20000, isDefault: false, isWholeBottle: true, sellable: true, unitRatio: 12 },
    ],
  }), '建多规格啤酒')

  const detail = ok(await get(A, '/bar/product/get', { id: prodBeerId }), '查啤酒详情')
  skuBottleId = detail.skus.find((s) => s.name === '支').id
  skuDozenId = detail.skus.find((s) => s.name === '打').id
  assert.ok(skuBottleId && skuDozenId, '应查到支/打两个 SKU')

  // 先采购入库 100 支（初始账面 = 100 支）
  ok(await post(A, '/bar/stock/doc/create', {
    docType: 'CG',
    requestId: rid(),
    approveImmediately: true,
    items: [{ productId: prodBeerId, skuId: skuBottleId, qty: 100, unitPriceFen: 800 }],
  }), '采购入库100支')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('1) #1 点 1 打啤酒：订单明细返回 unitRatio=12 + 存酒可存 12 支 + 超存拦下 + 存 1 支即拦退 1 打 + 结账实时 XS 扣 12 支', async () => {
  const shiftId = ok(await post(A, '/bar/shift/open', { openingCash: 0 }), '开班S1')

  const ordId = ok(await post(A, '/bar/order/open', { tableId: t1, guests: 4 }), '开台T1')
  ok(await post(A, '/bar/order/place', {
    orderId: ordId,
    requestId: rid(),
    items: [{ productId: prodBeerId, skuId: skuDozenId, quantity: 1 }],
  }), 'T1点1打啤酒')

  // 1.1 订单详情明细必须下发 unitRatio = 12
  const ordDetail = ok(await get(A, '/bar/order/get', { id: ordId }), '查T1订单详情')
  const beerLine = ordDetail.batches.flatMap((b) => b.items).find((it) => it.productId === prodBeerId)
  assert.ok(beerLine, '应找到啤酒明细行')
  assert.equal(beerLine.quantity, 1)
  assert.equal(beerLine.unitRatio, 12, '1打规格订单明细必须下发 unitRatio=12')

  // 1.2 存酒选品接口 /bar/wine/order-items 必须按 12 支返回可存上限
  const oi = ok(await get(A, '/bar/wine/order-items', { orderId: ordId }), '查单上可存酒')
  const wp = oi.products.find((p) => p.productId === prodBeerId)
  assert.ok(wp, '订单可存酒应包含啤酒')
  assert.equal(wp.quantity, 12, '1打啤酒可存上限必须为 12 支而非 1 支')
  assert.equal(wp.stored, 0)

  // 1.3 从本单先存 5 支整瓶 -> 成功；再试存 8 支（合计 13 > 12）-> 必须拦截；补存 7 支（合计 12）-> 成功
  const batch5 = ok(await post(A, '/bar/wine/store-batch', {
    orderId: ordId,
    customerName: '刘总',
    customerPhone: '13800138114',
    requestId: rid(),
    items: [{ productId: prodBeerId, productName: '青岛纯生', specText: beerLine.specText, fromOrder: true, count: 5, remain: 100 }],
  }), '从1打订单先存5支')
  assert.equal(batch5.length, 5)

  fail(await post(A, '/bar/wine/store-batch', {
    orderId: ordId,
    customerName: '刘总',
    customerPhone: '13800138114',
    requestId: rid(),
    items: [{ productId: prodBeerId, productName: '青岛纯生', specText: beerLine.specText, fromOrder: true, count: 8, remain: 100 }],
  }), '再存8支超过12支上限必须拦截')

  const batch7 = ok(await post(A, '/bar/wine/store-batch', {
    orderId: ordId,
    customerName: '刘总',
    customerPhone: '13800138114',
    requestId: rid(),
    items: [{ productId: prodBeerId, productName: '青岛纯生', specText: beerLine.specText, fromOrder: true, count: 7, remain: 100 }],
  }), '再补存剩余7支凑满12支')
  assert.equal(batch7.length, 7)

  // 1.4 已存酒时尝试退这 1 打 -> 必须被存酒防漏校验拦截！
  const voidBlocked = fail(await post(A, '/bar/order/void-item', {
    itemId: beerLine.id,
    quantity: 1,
    reason: '误点',
    requestId: rid(),
  }), '已存酒的1打啤酒禁止退单')
  assert.ok(String(voidBlocked.msg || '').includes('存着酒'), `应提示存着酒，实得：${voidBlocked.msg}`)

  // 1.5 结账前库存仍为 100；结账瞬间立即触发 XS 扣减 12 支 -> 实时变成 88 支（不等交班！）
  const beforePayQty = ok(await get(A, '/bar/stock/overview'), '结账前查库存').items.find((x) => x.productId === prodBeerId).qty
  assert.equal(beforePayQty, 100)

  const payInfo = ok(await get(A, '/bar/pay/info', { orderId: ordId }), '查待付')
  ok(await post(A, '/bar/pay/pay', { orderId: ordId, method: 3, amount: payInfo.remaining, requestId: rid() }), '现金结清1打')
  await post(A, '/bar/order/clear', { orderId: ordId })

  const afterPayQty = ok(await get(A, '/bar/stock/overview'), '结账后立刻查库存').items.find((x) => x.productId === prodBeerId).qty
  assert.equal(afterPayQty, 88, '点 1 打结账瞬间库存必须实时扣减 12 支（100 -> 88）')

  // 1.6 交班日结绝不可二次扣减 XS（余额仍严格保持 88）
  ok(await post(A, '/bar/shift/close', { shiftId, cashCounted: payInfo.remaining }), 'S1交班日结')
  const afterCloseQty = ok(await get(A, '/bar/stock/overview'), '交班日结后查库存').items.find((x) => x.productId === prodBeerId).qty
  assert.equal(afterCloseQty, 88, '交班日结对已实时扣减的 XS 必须幂等跳过，严禁双扣')

  // 多租户隔离：B 店看不到 A 店库存与 XS 单据
  const bOv = ok(await get(B, '/bar/stock/overview'), 'B店查库存')
  assert.equal(bOv.items.some((x) => x.productId === prodBeerId), false)
  const bDocs = ok(await get(B, '/bar/stock/doc/page', { docType: 'XS', pageNo: 1, pageSize: 20 }), 'B店查XS单据')
  assert.equal(bDocs.total, 0)
})

test('2) #1 点 2 打（24 支）一次全存突破原 20 瓶上限 + 跨班反结账即时 TL(RXS) 冲回 +24 支 + 退 1 打重结净扣 12 支', async () => {
  const shift2 = ok(await post(A, '/bar/shift/open', { openingCash: 0 }), '开班S2')
  const qtyStart = ok(await get(A, '/bar/stock/overview'), 'S2前库存').items.find((x) => x.productId === prodBeerId).qty
  assert.equal(qtyStart, 88)

  const ord2 = ok(await post(A, '/bar/order/open', { tableId: t2, guests: 6 }), '开台T2')
  ok(await post(A, '/bar/order/place', {
    orderId: ord2,
    requestId: rid(),
    items: [{ productId: prodBeerId, skuId: skuDozenId, quantity: 2 }],
  }), 'T2点2打（24支）')

  const ord2Detail = ok(await get(A, '/bar/order/get', { id: ord2 }), '查T2订单')
  const line2 = ord2Detail.batches.flatMap((b) => b.items).find((it) => it.productId === prodBeerId)
  assert.equal(line2.unitRatio, 12)

  // 一次存入 24 支（大于历史 20 瓶上限）-> 必须成功！
  const stored24 = ok(await post(A, '/bar/wine/store-batch', {
    orderId: ord2,
    customerName: '周总',
    customerPhone: '13900139114',
    requestId: rid(),
    items: [{ productId: prodBeerId, productName: '青岛纯生', specText: line2.specText, fromOrder: true, count: 24, remain: 100 }],
  }), '2打啤酒一次存入24支')
  assert.equal(stored24.length, 24)

  // 先作废全部 24 支以便后面测退 1 打反结账
  for (const wid of stored24) {
    ok(await post(A, '/bar/wine/void', { id: wid, reason: '测试退单前作废' }), `作废存酒#${wid}`)
  }

  const pay2 = ok(await get(A, '/bar/pay/info', { orderId: ord2 }), '查T2待付')
  const payId2 = ok(await post(A, '/bar/pay/pay', { orderId: ord2, method: 3, amount: pay2.remaining, requestId: rid() }), 'T2现金结清2打')
  await post(A, '/bar/order/clear', { orderId: ord2 })

  // 结清 2 打瞬间实时扣 24 支：88 - 24 = 64
  assert.equal(ok(await get(A, '/bar/stock/overview'), '结清2打后实时库存').items.find((x) => x.productId === prodBeerId).qty, 64)

  ok(await post(A, '/bar/shift/close', { shiftId: shift2, cashCounted: pay2.remaining }), '关班S2')
  assert.equal(ok(await get(A, '/bar/stock/overview'), 'S2关班后不双扣').items.find((x) => x.productId === prodBeerId).qty, 64)

  // S3 跨班反结账 -> 瞬间触发 RXS TL 单冲回 +24（64 -> 88）
  const shift3 = ok(await post(A, '/bar/shift/open', { openingCash: 100000 }), '开班S3')
  ok(await post(A, '/bar/order/reopen', { orderId: ord2 }), 'S3跨班反结账')
  assert.equal(ok(await get(A, '/bar/stock/overview'), '反结账瞬间实时冲回+24').items.find((x) => x.productId === prodBeerId).qty, 88)

  // 确认生成的 RXS TL 单标为 systemAuto=true 且严禁手工反审
  const tlPage = ok(await get(A, '/bar/stock/doc/page', { docType: 'TL', pageNo: 1, pageSize: 20 }), '查TL单')
  const rxsDoc = tlPage.list.find((d) => String(d.remark || '').includes('反结账销售冲回'))
  assert.ok(rxsDoc, '应存在反结账实时冲回 TL 单')
  assert.equal(rxsDoc.systemAuto, true, '反结账冲回 TL 必须标记 systemAuto=true')
  fail(await post(A, '/bar/stock/doc/unapprove', { id: rxsDoc.id }), '系统自动 RXS TL 单严禁手工反审')

  // 退 1 打 -> 退差价 -> 重新结清 -> 瞬间实时扣 12 支（88 -> 76）-> 关班 S3 仍精确为 76
  ok(await post(A, '/bar/order/void-item', { itemId: line2.id, quantity: 1, reason: '少喝1打', requestId: rid() }), '反结后退1打')
  const infoAfterVoid = ok(await get(A, '/bar/pay/info', { orderId: ord2 }), '查退1打后账单')
  const overpaid = Math.max(0, (infoAfterVoid.paid || 0) - (infoAfterVoid.payable || 0))
  if (overpaid > 0) {
    ok(await post(A, '/bar/pay/refund', { paymentId: payId2, amount: overpaid, reason: '退1打差价', requestId: rid() }), '退1打差价')
  }
  ok(await post(A, '/bar/pay/settle', { orderId: ord2 }), '重新结清剩余1打')
  assert.equal(ok(await get(A, '/bar/stock/overview'), '重结剩余1打后实时库存').items.find((x) => x.productId === prodBeerId).qty, 76)

  ok(await post(A, '/bar/shift/close', { shiftId: shift3, cashCounted: Math.max(0, 100000 - overpaid) }), '关班S3')
  assert.equal(ok(await get(A, '/bar/stock/overview'), 'S3关班后最终库存精确76').items.find((x) => x.productId === prodBeerId).qty, 76)
})

test('3) #9 新店提成规则未初始化识别 + 初始化全店规则后商品单品固定提成畅通', async () => {
  // 新店从未保存过规则：/bar/perf/rule 返回 effectiveFrom=null
  const rule0 = ok(await get(A, '/bar/perf/rule'), '新店查提成规则')
  assert.equal(rule0.effectiveFrom, null, '未初始化门店 effectiveFrom 必须为 null')

  // 未初始化前，直接从商品批量页设单品固定提成 -> 拦截 1100012041
  const blocked = fail(await post(A, '/bar/product/batch-update', {
    productIds: [prodBeerId],
    commissionMode: 1,
    commissionAmount: 1000,
  }), '未初始化全店规则前设单品提成必须拦截')
  assert.equal(blocked.code, 1100012041)

  // 店主在「提成规则」页一键初始化全店规则（即使全店酒水比例保持 0% 也允许初始化！）
  ok(await post(A, '/bar/perf/rule-save', {
    rateBp: 0,
    topupRateBp: 500,
    products: [],
    groupons: [],
  }), '初始化全店0%提成规则')

  const rule1 = ok(await get(A, '/bar/perf/rule'), '初始化后重查规则')
  assert.ok(rule1.effectiveFrom, '初始化后 effectiveFrom 必须非空')
  assert.equal(rule1.rateBp, 0)

  // 初始化完成后，批量设服务员单品固定提成 10 元/份 -> 立刻成功并落入最新规则
  const cnt = ok(await post(A, '/bar/product/batch-update', {
    productIds: [prodBeerId],
    commissionMode: 1,
    commissionAmount: 1000,
  }), '初始化后设单品固定提成')
  assert.equal(cnt, 1)

  const rule2 = ok(await get(A, '/bar/perf/rule'), '查单品固定提成写入结果')
  const hit = (rule2.products || []).find((p) => p.productId === prodBeerId)
  assert.ok(hit && hit.amount === 1000, '单品固定提成 1000 分必须成功写入新版规则')
})

test('4) Helium L3 红队回归：P0-1 并发结账零死锁 + P0-2 签单回款后再反结账绝不双扣 + P2-1 整批存酒总量≤99 + P2-2 禁手工占用系统前缀', async () => {
  // P2-2：手工建单严禁使用 XS:/RXS:/UQJ:/CJW:/HS: 保留前缀
  for (const badRid of ['XS:999999', 'RXS:999999', 'UQJ:999999', 'CJW:999999']) {
    fail(await post(A, '/bar/stock/doc/create', {
      docType: 'TL',
      requestId: badRid,
      items: [{ productId: prodBeerId, qty: 1 }],
    }), `手工单禁止使用保留前缀 ${badRid}`)
  }

  // P2-1：批量存酒跨项总瓶数超 99 必须拦下（防 20×99=1980 瓶锁死事务）
  fail(await post(A, '/bar/wine/store-batch', {
    customerName: '大户',
    customerPhone: '13800138999',
    requestId: rid(),
    items: [
      { productId: prodBeerId, productName: '青岛纯生', count: 60, remain: 100 },
      { productId: prodBeerId, productName: '青岛纯生', count: 40, remain: 100 },
    ],
  }), '批量存酒总瓶数超过99必须拦截')

  // P0-1：3 桌并发结账实时 XS，严禁 uk_bsd_no/uk_bsd_req 间隙锁 1213 死锁，且库存精准扣 3×12=36 支
  const shift4 = ok(await post(A, '/bar/shift/open', { openingCash: 0 }), '开班S4测并发结账与签单回款反结')
  const extraTids = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'P', start: 1, count: 3, seats: 4 }), '建3张并发测试桌')
  const qtyBeforeConc = ok(await get(A, '/bar/stock/overview'), '并发前库存').items.find((x) => x.productId === prodBeerId).qty

  const concOrders = []
  for (const tid of extraTids) {
    const oid = ok(await post(A, '/bar/order/open', { tableId: tid, guests: 2 }), `开台${tid}`)
    ok(await post(A, '/bar/order/place', {
      orderId: oid,
      requestId: rid(),
      items: [{ productId: prodBeerId, skuId: skuDozenId, quantity: 1 }],
    }), `下单1打(${tid})`)
    const info = ok(await get(A, '/bar/pay/info', { orderId: oid }), `查待付(${tid})`)
    concOrders.push({ oid, amt: info.remaining })
  }
  const payResults = await Promise.all(
    concOrders.map((c) => post(A, '/bar/pay/pay', { orderId: c.oid, method: 3, amount: c.amt, clearTable: true, requestId: rid() })),
  )
  for (const pr of payResults) {
    assert.equal(pr.code, 0, `并发结账不得死锁报错：${pr.code} ${pr.msg}`)
  }
  const qtyAfterConc = ok(await get(A, '/bar/stock/overview'), '3桌并发结账后库存').items.find((x) => x.productId === prodBeerId).qty
  assert.equal(qtyAfterConc, qtyBeforeConc - 36, '3 桌并发各结 1 打必须精准扣减 36 支且零死锁')

  // P0-2：签单挂账结清(-12) -> 回款结清(不双扣) -> 反结账(必须精准回溯签单原始 XS 冲回 +12) -> 再结清(-12) -> 累计净扣严格 -12（绝不是 -24！）
  const qtyBeforeCredit = qtyAfterConc
  const cOrd = ok(await post(A, '/bar/order/open', { tableId: extraTids[0], guests: 2 }), '开台测签单回款反结')
  ok(await post(A, '/bar/order/place', {
    orderId: cOrd,
    requestId: rid(),
    items: [{ productId: prodBeerId, skuId: skuDozenId, quantity: 1 }],
  }), '签单桌点1打')
  const cInfo = ok(await get(A, '/bar/pay/info', { orderId: cOrd }), '查签单桌待付')
  const tabId = ok(await post(A, '/bar/pay/credit-sign', {
    orderId: cOrd,
    creditStaffUserId: A.userId,
    note: '熟客挂账',
    clearTable: true,
    requestId: rid(),
  }), '全额签单结清')
  assert.ok(tabId > 0, '签单应返回签单编号')
  assert.equal(
    ok(await get(A, '/bar/stock/overview'), '签单结清后实时XS-12').items.find((x) => x.productId === prodBeerId).qty,
    qtyBeforeCredit - 12,
  )

  ok(await post(A, '/bar/pay/credit-repay', { id: tabId, method: 3, requestId: rid() }), '签单现金回款')
  assert.equal(
    ok(await get(A, '/bar/stock/overview'), '签单回款绝不重复扣XS').items.find((x) => x.productId === prodBeerId).qty,
    qtyBeforeCredit - 12,
  )

  // 反结账已回款订单 -> 必须精准冲回原签单扣掉的 +12！
  ok(await post(A, '/bar/order/reopen', { orderId: cOrd }), '已回款签单反结账')
  assert.equal(
    ok(await get(A, '/bar/stock/overview'), '已回款签单反结账必须精准冲回+12').items.find((x) => x.productId === prodBeerId).qty,
    qtyBeforeCredit,
    'P0-2 签单回款后反结账必须回溯原 creditPending 结清行冲回库存，严禁漏冲！',
  )

  // 重新结清 -> 净扣 -12；关班后仍精准维持 -12（绝不是 -24！）
  ok(await post(A, '/bar/pay/settle', { orderId: cOrd }), '反结后重结')
  assert.equal(
    ok(await get(A, '/bar/stock/overview'), '重结后净扣12支').items.find((x) => x.productId === prodBeerId).qty,
    qtyBeforeCredit - 12,
  )
  const concCash = concOrders.reduce((s, c) => s + c.amt, 0) + cInfo.remaining
  ok(await post(A, '/bar/shift/close', { shiftId: shift4, cashCounted: concCash }), '关班S4')
  assert.equal(
    ok(await get(A, '/bar/stock/overview'), '关班后最终库存严禁双扣').items.find((x) => x.productId === prodBeerId).qty,
    qtyBeforeCredit - 12,
  )
})
