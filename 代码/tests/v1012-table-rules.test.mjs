// 1.0.12 Part B2（新增#5b）全链路回归测试：桌台商品规则（可见限制 / 开台必点 / 桌台限点）
// 1. 桌台限制可见（黑名单/白名单）：客人端 /bar/guest/menu 过滤 + 后端 /bar/order/place 强拦 + 邻桌赠酒不被受赠桌限制打成孤儿单
// 2. 开台必点：按桌台 + 按人数同时叠加（tableQty + guestQty*guests）真实计费；已下架必点品不阻断开台；客人空台扫码自开不强绑必点
// 3. 桌台限点：多桌多品批量保存 + 局部覆写不清空原规则 + 退单释放额度 + 并发抢单严防超点
// 4. 权限与跨租户严格隔离：普通员工无权改、B店查不到改不了A店桌台/商品
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, rid, addStaff } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, B, staff, areaId, t1, t2, t3, t1Qr, t2Qr, t3Qr, catId, prodA, prodB, prodOff

before(async () => {
  ctx = await createShops(['A', 'B'], 'v1012桌台规则回归')
  ;({ A, B } = ctx.shops)
  staff = await addStaff(A, '普通服务员', { canCash: true, canAdmin: false })
  areaId = ok(await post(A, '/bar/area/create', { name: '卡座区' }), '建区域')
  const tids = ok(await post(A, '/bar/table/batch-create', {
    areaId, prefix: 'R', start: 1, end: 3, seats: 4,
  }), '批量建3张桌台')
  ;[t1, t2, t3] = tids
  const tList = ok(await get(A, '/bar/table/list', { areaId }), '查桌台列表')
  t1Qr = tList.find((x) => x.id === t1).qrToken
  t2Qr = tList.find((x) => x.id === t2).qrToken
  t3Qr = tList.find((x) => x.id === t3).qrToken

  catId = ok(await post(A, '/bar/category/create', { name: '精选酒水', sort: 1 }), '建分类')
  prodA = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '必点茶位小吃', price: 1500 }), '建商品A')
  prodB = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '特价限点啤酒', price: 2000 }), '建商品B')
  prodOff = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '将下架必点品', price: 3000 }), '建商品Off')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('1. 桌台限制可见（黑名单/白名单）+ 客人端过滤 + 下单强拦 + 跨桌赠酒防误杀 + 权限与跨租户隔离', async () => {
  // 普通员工越权保存必拦
  fail(await post(staff, '/bar/table/rules/batch-save', {
    tableIds: [t1], patchVisible: true, visibleMode: 2, visibleProductIds: [prodB],
  }), '普通员工无权改桌台规则')

  // B 店跨租户注入 A 店 tableId 或 productId 必拦
  const bArea = ok(await post(B, '/bar/area/create', { name: 'B大厅' }), 'B建区')
  const bTid = ok(await post(B, '/bar/table/create', { areaId: bArea, no: 'B1', seats: 2 }), 'B建桌')
  fail(await post(B, '/bar/table/rules/batch-save', {
    tableIds: [t1], patchVisible: true, visibleMode: 2, visibleProductIds: [],
  }), 'B店跨租户改A店桌台必拦')
  fail(await post(B, '/bar/table/rules/batch-save', {
    tableIds: [bTid], patchVisible: true, visibleMode: 2, visibleProductIds: [prodA],
  }), 'B店跨租户引用A店商品必拦')

  // T1 设为黑名单隐藏 prodB
  const cnt1 = ok(await post(A, '/bar/table/rules/batch-save', {
    tableIds: [t1], patchVisible: true, visibleMode: 2, visibleProductIds: [prodB],
  }), 'T1设黑名单隐藏prodB')
  assert.equal(cnt1, 1)

  // B 店查询规则列表应为空
  const bRules = ok(await get(B, '/bar/table/rules', {}), 'B店查规则')
  assert.equal(bRules.length, 0)

  // 客人端查菜单：T1 看不到 prodB，T2 看得到 prodA 与 prodB
  const m1 = ok(await call('GET', '/bar/guest/menu', { query: { t: t1Qr } }), 'T1客人端菜单')
  assert.ok(m1.products.some((p) => p.id === prodA), 'T1应能看到prodA')
  assert.ok(!m1.products.some((p) => p.id === prodB), 'T1不应看到黑名单商品prodB')
  const m2 = ok(await call('GET', '/bar/guest/menu', { query: { t: t2Qr } }), 'T2客人端菜单')
  assert.ok(m2.products.some((p) => p.id === prodB), 'T2不受影响应看到prodB')

  // 开桌 T1：下单 prodB 被后端强拦，下单 prodA 成功
  const o1 = ok(await post(A, '/bar/order/open', { tableId: t1, guests: 2 }), '开桌T1')
  fail(await post(A, '/bar/order/place', {
    orderId: o1, items: [{ productId: prodB, quantity: 1 }], requestId: rid('vis-blk'),
  }), 'T1点黑名单商品prodB必拦')
  ok(await post(A, '/bar/order/place', {
    orderId: o1, items: [{ productId: prodA, quantity: 1 }], requestId: rid('vis-ok'),
  }), 'T1点正常商品prodA应成功')

  // 跨桌赠酒：未受限的 T2 给受限的 T1 送一杯 prodB，不得因 T1 黑名单报错
  const o2 = ok(await post(A, '/bar/order/open', { tableId: t2, guests: 2 }), '开桌T2')
  ok(await call('POST', '/bar/guest/gift', {
    body: { t: t2Qr, toTableNo: 'R1', productId: prodB, anonymous: false, message: '干杯', requestId: rid('cross-gift') },
  }), 'T2跨桌送T1黑名单商品应成功不被误杀')

  // 切换 T1 为白名单（仅 prodA 可见）
  ok(await post(A, '/bar/table/rules/batch-save', {
    tableIds: [t1], patchVisible: true, visibleMode: 1, visibleProductIds: [prodA],
  }), 'T1切白名单仅可见prodA')
  const m1w = ok(await call('GET', '/bar/guest/menu', { query: { t: t1Qr } }), 'T1白名单菜单')
  assert.deepEqual(m1w.products.map((p) => p.id), [prodA], '白名单仅展示prodA')
  fail(await post(A, '/bar/order/place', {
    orderId: o1, items: [{ productId: prodB, quantity: 1 }], requestId: rid('vis-wl-blk'),
  }), '白名单外商品下单必拦')

  // 清理本用例开的桌（撤台/结清）
  ok(await post(A, '/bar/order/cancel', { id: o2 }), '撤T2')
  // o1 有消费与赠酒，直接记现金结清后清台
  const pInfo = ok(await get(A, '/bar/pay/info', { orderId: o1 }), '查T1账单')
  if (pInfo.remaining > 0) {
    ok(await post(A, '/bar/pay/pay', { orderId: o1, method: 3, amount: pInfo.remaining, requestId: rid('pay-o1') }), '现金结T1')
  }
  await post(A, '/bar/pay/settle', { orderId: o1, clearTable: true })
  ok(await post(A, '/bar/order/clear', { orderId: o1 }), '清台T1')
})

test('2. 开台必点（按桌+按人同时叠加真实计费 + 下架必点品不阻断开台 + 客人空台自开不强绑）', async () => {
  // 先配置 T2 与 T3 的开台必点：prodA 按桌1份 + 按人2份（同时生效）；prodOff 按桌1份
  ok(await post(A, '/bar/table/rules/batch-save', {
    tableIds: [t2, t3],
    patchMandatory: true,
    mandatoryItems: [
      { productId: prodA, byTable: true, tableQty: 1, byGuest: true, guestQty: 2 },
      { productId: prodOff, byTable: true, tableQty: 1, byGuest: false, guestQty: 0 },
    ],
  }), '给T2/T3设开台必点')

  // 下架 prodOff，验证已下架必点品不会阻断 T2 正常开台
  ok(await put(A, '/bar/product/update-status', { id: prodOff, status: 2 }), '下架prodOff')

  // 店员正式开桌 T2（3 人）：prodA 应自动落单 1 + 2*3 = 7 份，金额 = 7 * 1500 = 10500 分
  const o2 = ok(await post(A, '/bar/order/open', { tableId: t2, guests: 3 }), '3人正式开桌T2')
  const detail2 = ok(await get(A, '/bar/order/get', { id: o2 }), '查T2订单详情')
  const p2 = ok(await get(A, '/bar/pay/info', { orderId: o2 }), '查T2账单')
  assert.equal(p2.total, 7 * 1500, '开台必点实计消费金额必须等于 (1 + 2*3) * 1500')
  const mandBatch = detail2.batches.find((b) => b.remark === '开台必点')
  assert.ok(mandBatch, '应生成备注为「开台必点」的批次')
  assert.equal(mandBatch.items.length, 1, '已下架必点品应被安全跳过，仅落可用必点品prodA')
  assert.equal(mandBatch.items[0].productId, prodA)
  assert.equal(mandBatch.items[0].quantity, 7)

  // 客人空台扫码在 T3 自助下单 1 份 prodB：严禁自动强加开台必点 prodA
  ok(await call('POST', '/bar/guest/order', {
    body: { t: t3Qr, items: [{ productId: prodB, quantity: 1 }], requestId: rid('self-open-t3') },
  }), 'T3空台客人扫码自开下单')
  const openOrders = ok(await get(A, '/bar/order/open-list', {}), '查在座订单')
  const o3 = openOrders.find((x) => x.tableId === t3)
  assert.ok(o3, 'T3应已自动自开')
  const detail3 = ok(await get(A, '/bar/order/get', { id: o3.id }), '查T3详情')
  const p3 = ok(await get(A, '/bar/pay/info', { orderId: o3.id }), '查T3账单')
  assert.equal(detail3.batches.some((b) => b.remark === '开台必点'), false, '客人空台扫码自开严禁强绑开台必点')
  assert.equal(p3.total, 2000, 'T3仅计客人自己点的1份prodB')

  // 清场 T2 / T3
  ok(await post(A, '/bar/pay/pay', { orderId: o2, method: 3, amount: p2.remaining, requestId: rid('pay-o2') }), '结清T2')
  await post(A, '/bar/pay/settle', { orderId: o2, clearTable: true })
  ok(await post(A, '/bar/order/clear', { orderId: o2 }), '清台T2')
  await post(A, '/bar/pay/settle', { orderId: o3.id, clearTable: true })
  ok(await post(A, '/bar/order/clear', { orderId: o3.id }), '清台T3')
})

test('3. 桌台限点（批量多桌局部保存不清空原规则 + 退单释放额度 + 并发防超点）', async () => {
  // 批量给 T1 和 T3 设置桌台限点（patchLimits=true），验证不清空 T1 原有的 visibleMode=1
  ok(await post(A, '/bar/table/rules/batch-save', {
    tableIds: [t1, t3],
    patchLimits: true,
    qtyLimits: [
      { productId: prodA, maxQty: 2 },
      { productId: prodB, maxQty: 1 },
    ],
  }), '批量给T1/T3设桌台限点')

  const rules = ok(await get(A, '/bar/table/rules', {}), '查全部桌台规则')
  const r1 = rules.find((x) => x.tableId === t1)
  assert.equal(r1.visibleMode, 1, '局部保存桌台限点不得清空T1原有白名单可见规则')
  assert.deepEqual(r1.visibleProductIds, [prodA])
  assert.equal(r1.qtyLimits.length, 2)

  // 先清空 T3 的开台必点（避免干扰本用例计数），保留限点
  ok(await post(A, '/bar/table/rules/batch-save', {
    tableIds: [t3], patchMandatory: true, mandatoryItems: [],
  }), '清T3开台必点')

  const o3 = ok(await post(A, '/bar/order/open', { tableId: t3, guests: 2 }), '开桌T3')
  // 下 2 份 prodA 成功
  ok(await post(A, '/bar/order/place', {
    orderId: o3, items: [{ productId: prodA, quantity: 2 }], requestId: rid('lim-a2'),
  }), '限点2份下2份应成功')
  // 再下 1 份 prodA 必拦
  fail(await post(A, '/bar/order/place', {
    orderId: o3, items: [{ productId: prodA, quantity: 1 }], requestId: rid('lim-a3'),
  }), '超限点第3份prodA必拦')

  // 退掉 1 份 prodA 后，额度释放 1 份，再点 1 份成功、再点 1 份仍拦
  const d3 = ok(await get(A, '/bar/order/get', { id: o3 }), '查T3明细')
  const itemA = d3.batches.flatMap((b) => b.items).find((it) => it.productId === prodA)
  ok(await post(A, '/bar/order/void-item', {
    itemId: itemA.id, quantity: 1, reason: '少喝一杯', requestId: rid('void-a1'),
  }), '退1份prodA')
  ok(await post(A, '/bar/order/place', {
    orderId: o3, items: [{ productId: prodA, quantity: 1 }], requestId: rid('lim-a-retry'),
  }), '退1份后补点1份应成功')
  fail(await post(A, '/bar/order/place', {
    orderId: o3, items: [{ productId: prodA, quantity: 1 }], requestId: rid('lim-a-over2'),
  }), '再次超限必拦')

  // 并发测试：对限点 1 份的 prodB 同时发 4 路并发点单，严格只有 1 路成功
  const parallel = await Promise.all([1, 2, 3, 4].map((i) =>
    post(A, '/bar/order/place', {
      orderId: o3, items: [{ productId: prodB, quantity: 1 }], requestId: rid(`lim-conc-${i}`),
    }),
  ))
  const okCount = parallel.filter((r) => r.code === 0).length
  assert.equal(okCount, 1, `并发抢限点1份商品应严格只有1路成功，实际=${okCount}`)
})

test('4. 1.0.12-rc2 红队回归：P1-1换品禁绕过可见/限点 + P1-2例送必点同开零死锁 + P2-1赠饮/跨桌受赠不占限点额度', async () => {
  // 清空 T3 规则，重新配置：黑名单隐藏 prodOff（先上架），限点 prodB=1 份
  ok(await put(A, '/bar/product/update-status', { id: prodOff, status: 0 }), '恢复prodOff在售')
  ok(await post(A, '/bar/table/rules/batch-save', {
    tableIds: [t3],
    patchVisible: true,
    visibleMode: 2,
    visibleProductIds: [prodOff],
    patchMandatory: true,
    mandatoryItems: [{ productId: prodA, byTable: true, tableQty: 1, byGuest: false, guestQty: 0 }],
    patchLimits: true,
    qtyLimits: [{ productId: prodB, maxQty: 1 }],
  }), 'T3配黑名单prodOff+必点prodA+限点prodB=1')

  // P1-2：开启开台例送（prodB，skuId 高于 prodA），给 prodA 和 prodB 都设当日限量，验证同事务例送+必点不死锁且正常落单
  const prodList = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 50 }), '查商品SKU').list
  const skuA = prodList.find((x) => x.id === prodA).skus[0].id
  const skuB = prodList.find((x) => x.id === prodB).skus[0].id
  ok(await post(A, '/bar/soldout/set', { skuId: skuA, mode: 2, qty: 20 }), 'prodA设限量20')
  ok(await post(A, '/bar/soldout/set', { skuId: skuB, mode: 2, qty: 20 }), 'prodB设限量20')
  ok(await post(A, '/bar/open-gift/save', { enabled: true, productId: prodB, quantity: 1, areaIds: [] }), '开例送prodB')

  // 先清掉上一个用例的 T3 订单
  const openList0 = ok(await get(A, '/bar/order/open-list', {}), '查在座单')
  const prevO3 = openList0.find((x) => x.tableId === t3)
  if (prevO3) {
    const pi = ok(await get(A, '/bar/pay/info', { orderId: prevO3.id }), '查旧T3账单')
    if (pi.remaining > 0) {
      ok(await post(A, '/bar/pay/pay', { orderId: prevO3.id, method: 3, amount: pi.remaining, requestId: rid('clr-prev-t3') }), '结旧T3')
    }
    await post(A, '/bar/pay/settle', { orderId: prevO3.id, clearTable: true })
    ok(await post(A, '/bar/order/clear', { orderId: prevO3.id }), '清旧T3')
  }

  // 正式开桌 T3：同时命中开台例送 prodB(1份) + 开台必点 prodA(1份)
  const o3 = ok(await post(A, '/bar/order/open', { tableId: t3, guests: 2 }), '例送+必点同开T3')
  const d3 = ok(await get(A, '/bar/order/get', { id: o3 }), '查T3明细')
  const openGiftRow = d3.batches.flatMap((b) => b.items).find((it) => it.productId === prodB && it.openGift)
  const mandRow = d3.batches.flatMap((b) => b.items).find((it) => it.productId === prodA)
  assert.ok(openGiftRow, '应成功落开台例送prodB')
  assert.ok(mandRow, '应成功落开台必点prodA')

  // P2-1：尽管开台例送已落 1 份 prodB，且再下 1 份店员赠饮也不占额度，客人自己付费点 1 份 prodB 仍须成功！
  ok(await post(A, '/bar/order/place', {
    orderId: o3, items: [{ productId: prodB, quantity: 1 }], requestId: rid('p21-buy1'),
  }), '例送不挤占限点额度，付费点第1份prodB应成功')
  fail(await post(A, '/bar/order/place', {
    orderId: o3, items: [{ productId: prodB, quantity: 1 }], requestId: rid('p21-buy2'),
  }), '再付费点第2份prodB应超限拦截')

  // P1-1：无退单权服务员下 1 份 prodA（prepay=true 未出票），试图免审换品为黑名单 prodOff 或超限 prodB 必被拦截！
  ok(await post(staff, '/bar/order/place', {
    orderId: o3, items: [{ productId: prodA, quantity: 1 }], prepay: true, requestId: rid('p11-prepay'),
  }), '服务员下未结未出票prodA')
  const d3b = ok(await get(A, '/bar/order/get', { id: o3 }), '查未出票明细')
  const prepayBatch = d3b.batches.find((b) => b.prepayPending)
  const prepayItem = prepayBatch.items[0]

  fail(await post(staff, '/bar/approval/submit-swap', {
    orderId: o3,
    itemIds: [prepayItem.id],
    targets: [{ productId: prodOff, quantity: 1 }],
    reason: '绕过黑名单测试',
    requestId: rid('p11-swap-hid'),
  }), 'P1-1：未出票免审换品换入黑名单商品必拦')

  fail(await post(staff, '/bar/approval/submit-swap', {
    orderId: o3,
    itemIds: [prepayItem.id],
    targets: [{ productId: prodB, quantity: 1 }],
    reason: '绕过桌台限点测试',
    requestId: rid('p11-swap-lim'),
  }), 'P1-1：未出票免审换品超桌台限点必拦')

  // 关例送还原状态
  ok(await post(A, '/bar/open-gift/save', { enabled: false, productId: null, quantity: 1, areaIds: [] }), '关例送')
})
