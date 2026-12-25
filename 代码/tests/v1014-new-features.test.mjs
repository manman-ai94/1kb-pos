// 1.0.14 新增 5 项全栈回归测试：
// - #1 仅点单（吧台直点 quick-place / quick-cancel）：table_id=0, open_key=NULL，不占物理桌，并发直点，requestId 幂等，禁桌台操作，收完即结清
// - #2 活动折扣手动选择 + 自动参与折扣展示（PayInfo.promoAuto/promoRuleText/canTouchPromo）与收银员一键撤销防重挂（auto_promo_revoked=1）
// - #3 新增套餐默认单位「套」落库回显
// - #5 套餐单选组（groupType=3，N选K种，各自设置出品数量 qty>=1 + isDefault）：建单校验、默认展开、忽略前端篡改 qty、估清余量不足/defaultSoldOut/available、幂等指纹、商品券核销
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, rid, addStaff } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, cashier
let catId, t1
let prodA, prodB, prodC, prodFixed, comboProd
let skuA, skuB, skuC, skuFixed, pickGroupId

before(async () => {
  ctx = await createShops(['A'], 'v1014新增5项回归')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'promo', 'wine'])
  cashier = await addStaff(A, '吧台小王', { canCash: true, canVoid: false, canAdmin: false })

  const areaId = ok(await post(A, '/bar/area/create', { name: '吧台区' }), '建区域')
  const tids = ok(await post(A, '/bar/table/batch-create', {
    areaId, prefix: 'B', start: 1, end: 2, seats: 4,
  }), '建桌台')
  const tables = ok(await get(A, '/bar/table/list', { areaId }), '查桌台')
  t1 = tables.find((x) => x.id === tids[0])

  catId = ok(await post(A, '/bar/category/create', { name: '洋酒特调', sort: 1 }), '建分类')

  const createSingle = async (name, priceFen) => {
    const id = ok(await post(A, '/bar/product/create', {
      categoryId: catId, name, price: priceFen,
      skus: [{ name: '支', price: priceFen, isDefault: true, sellable: true }],
    }), `建单品 ${name}`)
    const page = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '查商品')
    const hit = (page.list || []).find((p) => p.id === id)
    return { id, skuId: hit.skus[0].id }
  }
  const rA = await createSingle('黑方威士忌', 28000)
  const rB = await createSingle('野格利口酒', 18000)
  const rC = await createSingle('百威精酿', 5000)
  const rF = await createSingle('果盘', 6800)
  prodA = rA.id; skuA = rA.skuId
  prodB = rB.id; skuB = rB.skuId
  prodC = rC.id; skuC = rC.skuId
  prodFixed = rF.id; skuFixed = rF.skuId

  // #3 + #5：建套餐，单位为「套」，含固定组 + 单选组（3 选 2 种，各自设定出品数量：黑方×1默认、野格×2默认、百威×6备选）
  comboProd = ok(await post(A, '/bar/product/create', {
    categoryId: catId,
    productType: 1,
    name: '微醺双拼套餐',
    unitName: '套',
    price: 58800,
    skus: [{ name: '套', price: 58800, isDefault: true, sellable: true }],
    comboGroups: [
      {
        name: '固定小吃',
        groupType: 1,
        pickQty: 0,
        items: [{ productId: prodFixed, skuId: skuFixed, qty: 1 }],
      },
      {
        name: '洋酒三选二',
        groupType: 3,
        pickQty: 2,
        items: [
          { productId: prodA, skuId: skuA, qty: 1, isDefault: true },
          { productId: prodB, skuId: skuB, qty: 2, isDefault: true },
          { productId: prodC, skuId: skuC, qty: 6, isDefault: false },
        ],
      },
    ],
  }), '建单选组套餐')

  const page = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '查套餐详情')
  const combo = (page.list || []).find((p) => p.id === comboProd)
  assert.equal(combo.unitName, '套', '#3 套餐单位应持久化为「套」')
  assert.equal(combo.skus[0].name, '套', '#3 套餐默认规格单位应为「套」')
  const pg = combo.comboGroups.find((g) => g.groupType === 3)
  assert.ok(pg, '#5 应返回 groupType=3 单选组')
  assert.equal(pg.pickQty, 2)
  pickGroupId = pg.id
})

after(async () => {
  await ctx?.cleanup()
})

test('#1 仅点单模式：quick-place 不占物理桌、并发直点、幂等防重、禁桌台操作、quick-cancel 退回改单与全款即结清', async () => {
  const reqId = rid('qp1')
  const q1 = ok(await post(cashier, '/bar/order/quick-place', {
    items: [{ productId: prodA, skuId: skuA, quantity: 1 }],
    requestId: reqId,
  }), '直点下单1')
  assert.ok(q1.orderId > 0)
  assert.ok(String(q1.tableNo).startsWith('直点#'), `直点桌号应为直点#xxx，实际 ${q1.tableNo}`)

  // 同 requestId 幂等重试返回同一单号
  const q1Retry = ok(await post(cashier, '/bar/order/quick-place', {
    items: [{ productId: prodA, skuId: skuA, quantity: 1 }],
    requestId: reqId,
  }), '直点同参重试')
  assert.equal(q1Retry.orderId, q1.orderId)
  assert.equal(q1Retry.batchId, q1.batchId)

  // 同 requestId 篡改明细必报 REQUEST_ID_REUSED
  fail(await post(cashier, '/bar/order/quick-place', {
    items: [{ productId: prodB, skuId: skuB, quantity: 1 }],
    requestId: reqId,
  }), '直点同rid改品应拦截')

  // 并发第二张直点单互不冲突且不占任何物理桌台
  const q2 = ok(await post(cashier, '/bar/order/quick-place', {
    items: [{ productId: prodB, skuId: skuB, quantity: 1 }],
    requestId: rid('qp2'),
  }), '直点下单2')
  assert.notEqual(q2.orderId, q1.orderId)

  // 直点单严禁换桌、并台、复台
  fail(await post(A, '/bar/order/move', { orderId: q1.orderId, tableId: t1.id }), '直点单禁换桌')
  fail(await post(A, '/bar/order/merge', { fromId: q1.orderId, toId: q2.orderId }), '直点单禁并台')

  // 物理桌台列表里不应出现占桌记录
  const openOrders = ok(await get(A, '/bar/order/open-list'), '查在座订单')
  const foundQ1 = openOrders.find((o) => o.id === q1.orderId)
  assert.ok(foundQ1, '进行中的直点单应在订单列表中可见（供待收款展示）')
  assert.equal(foundQ1.onTable, false, '直点单不占物理桌')

  // q2 走返回改单 quick-cancel，单据作废释放
  ok(await post(cashier, '/bar/order/quick-cancel', { id: q2.orderId }), '直点返回改单撤单')
  const q2Detail = ok(await get(A, '/bar/order/get', { id: q2.orderId }), '查已撤直点单')
  assert.equal(q2Detail.status, 2, '撤单后应为 STATUS_CANCELED')

  // q1 现金全款付清，直接结清（status=1），不占待清台
  const pInfo = ok(await get(cashier, '/bar/pay/info', { orderId: q1.orderId }), '查直点单结账信息')
  assert.equal(pInfo.onTable, false)
  assert.equal(pInfo.payable, 28000)
  ok(await post(cashier, '/bar/pay/pay', {
    orderId: q1.orderId, method: 3, amount: pInfo.payable, clearTable: false, requestId: rid('qpay'),
  }), '直点单收现')
  const pAfter = ok(await get(cashier, '/bar/pay/info', { orderId: q1.orderId }), '查结清后信息')
  assert.equal(pAfter.status, 1, '直点单付清应立即结清')

  // 直点单已结清后仍禁止复台到物理桌
  fail(await post(A, '/bar/order/reopen-table', { orderId: q1.orderId, tableId: t1.id }), '直点单禁复台')
})

test('#2 结账页手动选活动折扣 + 自动参与折扣展示与收银员撤销防重挂', async () => {
  // 建两条活动：1) 仅店主岗位权限(positionIds=[])的自动参与 8.5 折；2) 全岗位可用的手动 9 折
  const autoPromoId = ok(await post(A, '/bar/promo/create', {
    name: '自动85折', type: 1, rate: 85,
    allowCashier: true, allowScan: false,
    autoApplyCashier: true, autoApplyScan: false,
    positionIds: [], enabled: true,
  }), '建自动85折活动')
  const manualPromoId = ok(await post(A, '/bar/promo/create', {
    name: '手动9折', type: 1, rate: 90,
    allowCashier: true, allowScan: true,
    autoApplyCashier: false, autoApplyScan: false,
    enabled: true,
  }), '建手动9折活动')

  const oid = ok(await post(A, '/bar/order/open', { tableId: t1.id, guests: 2 }), '开台T1')
  ok(await post(cashier, '/bar/order/place', {
    orderId: oid,
    items: [{ productId: prodA, skuId: skuA, quantity: 1 }],
    requestId: rid('p2a'),
  }), '点单命中自动85折')

  // PayInfo 明确返回 promoAuto=true、promoRuleText='8.5 折'、且有收银权员工 canTouchPromo=true
  const info1 = ok(await get(cashier, '/bar/pay/info', { orderId: oid }), '收银员查PayInfo')
  assert.equal(info1.promoId, autoPromoId)
  assert.equal(info1.promoAuto, true, '自动参与活动必须标 promoAuto=true')
  assert.equal(info1.promoRuleText, '8.5 折')
  assert.equal(info1.promoRate, 85)
  assert.equal(info1.canTouchPromo, true, '有收银权员工应允许撤销系统自动参与的折扣')
  assert.equal(info1.promoOff, 4200, '280元85折优惠42元')

  // /bar/promo/usable?orderId= 中当前生效条应标 state='on' & auto=true
  const usable1 = ok(await get(cashier, '/bar/promo/usable', { orderId: oid }), '查可用活动')
  const activeRow = usable1.find((x) => x.id === autoPromoId)
  assert.ok(activeRow && activeRow.state === 'on' && activeRow.auto === true && activeRow.canTouch === true)

  // 收银员一键撤销自动参与折扣
  ok(await post(cashier, '/bar/promo/remove', { orderId: oid }), '收银员撤销自动折扣')
  const info2 = ok(await get(cashier, '/bar/pay/info', { orderId: oid }), '撤销后查PayInfo')
  assert.equal(info2.promoId, null)
  assert.equal(info2.promoOff, 0)
  assert.equal(info2.autoPromoRevoked, true, '撤销后 autoPromoRevoked 必须为 true')

  // 后续继续加单（触发 onTotalChanged），绝不能又把自动 8.5 折偷偷挂回来！
  ok(await post(cashier, '/bar/order/place', {
    orderId: oid,
    items: [{ productId: prodB, skuId: skuB, quantity: 1 }],
    requestId: rid('p2b'),
  }), '撤销后加单')
  const info3 = ok(await get(cashier, '/bar/pay/info', { orderId: oid }), '加单后查PayInfo')
  assert.equal(info3.promoId, null, '人工撤销自动折扣后，再加单严禁自动重挂')
  assert.equal(info3.promoOff, 0)

  // 手动选择「手动9折」活动
  ok(await post(cashier, '/bar/promo/apply', { orderId: oid, promoId: manualPromoId }), '收银员手动选9折')
  const info4 = ok(await get(cashier, '/bar/pay/info', { orderId: oid }), '手选9折后查PayInfo')
  assert.equal(info4.promoId, manualPromoId)
  assert.equal(info4.promoAuto, false, '手选活动 promoAuto=false')
  assert.equal(info4.promoRuleText, '9 折')
  assert.equal(info4.promoOff, 4600, '(280+180)*10%=46元')

  // 清理：停用活动并结清清台
  ok(await post(A, '/bar/promo/enable', { id: autoPromoId, enabled: false }), '停用自动85折')
  ok(await post(A, '/bar/promo/enable', { id: manualPromoId, enabled: false }), '停用手动9折')
  ok(await post(cashier, '/bar/pay/pay', {
    orderId: oid, method: 3, amount: info4.payable, clearTable: true, requestId: rid('p2pay'),
  }), '结清T1')
})

test('#5 套餐单选组（N选K种，各自出品数量）：校验、默认展开、防篡改qty、估清降级、幂等指纹与商品券核销', async () => {
  // 1) 非法建单校验：默认勾数 != pickQty 必拦
  fail(await post(A, '/bar/product/create', {
    categoryId: catId, productType: 1, name: '坏套餐', price: 10000,
    skus: [{ name: '套', price: 10000, isDefault: true, sellable: true }],
    comboGroups: [{
      name: '坏单选组', groupType: 3, pickQty: 2,
      items: [
        { productId: prodA, skuId: skuA, qty: 1, isDefault: true },
        { productId: prodB, skuId: skuB, qty: 2, isDefault: false },
      ],
    }],
  }), '单选组默认种数不等于pickQty必拦')

  const oid = ok(await post(A, '/bar/order/open', { tableId: t1.id, guests: 2 }), '开台测单选组')

  // 2) 一指默认直下（不传 comboPicks）：展开固定果盘×1 + 默认黑方×1 + 默认野格×2
  ok(await post(A, '/bar/order/place', {
    orderId: oid,
    items: [{ productId: comboProd, quantity: 1 }],
    requestId: rid('c5def'),
  }), '默认直下单选组套餐')
  const d1 = ok(await get(A, '/bar/order/get', { id: oid }), '查默认展开明细')
  const cups1 = d1.batches[0].items.filter((x) => x.kind === 2)
  const map1 = Object.fromEntries(cups1.map((c) => [c.skuId, c.quantity]))
  assert.equal(map1[skuFixed], 1)
  assert.equal(map1[skuA], 1, '默认选黑方×1')
  assert.equal(map1[skuB], 2, '默认选野格×2')
  assert.equal(map1[skuC], undefined, '未默认选百威')

  // 3) 自定义选品（选黑方 + 百威），且前端故意篡改 qty=99：后端必须彻底忽略前端 qty，严格按库内 黑方×1 + 百威×6 出品！
  const custRid = rid('c5cust')
  const customPicks = [{ groupId: pickGroupId, items: [{ skuId: skuA, qty: 99 }, { skuId: skuC, qty: 1 }] }]
  ok(await post(A, '/bar/order/place', {
    orderId: oid,
    items: [{ productId: comboProd, quantity: 1, comboPicks: customPicks }],
    requestId: custRid,
  }), '自定义单选组选品')
  const d2 = ok(await get(A, '/bar/order/get', { id: oid }), '查自定义展开明细')
  const cups2 = d2.batches[1].items.filter((x) => x.kind === 2)
  const map2 = Object.fromEntries(cups2.map((c) => [c.skuId, c.quantity]))
  assert.equal(map2[skuA], 1, '后端必须忽略前端篡改的99，按库内配置黑方×1')
  assert.equal(map2[skuC], 6, '后端必须按库内配置百威×6')
  assert.equal(map2[skuB], undefined)

  // 4) 幂等重放（含忽略前端 qty）：同 skuId 重试成功；换选 skuB 同 rid 必报 REQUEST_ID_REUSED
  ok(await post(A, '/bar/order/place', {
    orderId: oid,
    items: [{ productId: comboProd, quantity: 1, comboPicks: [{ groupId: pickGroupId, items: [{ skuId: skuA, qty: 1 }, { skuId: skuC, qty: 6 }] }] }],
    requestId: custRid,
  }), '单选组同选品幂等重放')
  fail(await post(A, '/bar/order/place', {
    orderId: oid,
    items: [{ productId: comboProd, quantity: 1, comboPicks: [{ groupId: pickGroupId, items: [{ skuId: skuA, qty: 1 }, { skuId: skuB, qty: 2 }] }] }],
    requestId: custRid,
  }), '单选组改选不同种同rid必拦截')

  // 5) 选品数量不是 K=2 种必拦截
  fail(await post(A, '/bar/order/place', {
    orderId: oid,
    items: [{ productId: comboProd, quantity: 1, comboPicks: [{ groupId: pickGroupId, items: [{ skuId: skuA, qty: 1 }] }] }],
    requestId: rid('c5bad1'),
  }), '单选组只选1种(<K=2)必拦')

  // 6) 估清余量不足检验：把默认项野格（需2支）限量设为仅剩 1 支 -> 野格不可选、套餐仍可售(A+C=2种>=K)、但 defaultSoldOut=true！
  ok(await post(A, '/bar/soldout/set', { skuId: skuB, mode: 2, qty: 1 }), '野格限量1支(<所需2支)')
  const pageSold = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '查限量后套餐态')
  const cMeta1 = (pageSold.list || []).find((p) => p.id === comboProd)
  assert.equal(cMeta1.comboAvailable, true, 'A+C 仍有 2 种可售，套餐应可售')
  assert.equal(cMeta1.comboDefaultSoldOut, true, '默认项野格仅剩1<2，必须标 defaultSoldOut=true')
  const pg1 = cMeta1.comboGroups.find((g) => g.id === pickGroupId)
  const itemB = pg1.items.find((x) => x.skuId === skuB)
  assert.equal(itemB.soldOut, true, '单选组单项余量不足自身qty须标soldOut')

  // 再把百威估清 -> 仅剩 1 种(A) < K=2 -> 整套不可售！
  ok(await post(A, '/bar/soldout/set', { skuId: skuC, mode: 1 }), '百威估清')
  const pageSold2 = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '查全缺后套餐态')
  const cMeta2 = (pageSold2.list || []).find((p) => p.id === comboProd)
  assert.equal(cMeta2.comboAvailable, false, '仅剩1种<K=2，套餐必须不可售')

  // 恢复估清，测试商品券核销绑定此单选组套餐
  ok(await post(A, '/bar/soldout/clear-all', {}), '一键解除估清')
  const cardId = ok(await post(A, '/bar/member/create', { phone: '13900001414', name: '测试会员14' }), '建会员')
  const tplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '单选套餐券', couponType: 1, totalStock: 100,
    productId: comboProd, productName: '微醺双拼套餐',
    validMode: 2, validDays: 30, allowCashier: true, allowWaiter: true, allowScan: true, enabled: true,
  }), '建套餐商品券模板')
  const issued = ok(await post(A, '/bar/member/coupon-issue', {
    cardId, items: [{ templateId: tplId, quantity: 1 }], requestId: rid('iss14'),
  }), '发套餐券')
  const cList = ok(await get(A, '/bar/member/coupons', { phone: '13900001414' }), '查会员券')
  assert.ok(cList.length >= 1)
  const code = cList[0].code
  ok(await post(A, '/bar/order/groupon-scan-verify', {
    orderId: oid,
    code,
    codes: [code],
    itemPicks: [{ itemIndex: 0, productId: comboProd, comboPicks: [{ groupId: pickGroupId, items: [{ skuId: skuB, qty: 2 }, { skuId: skuC, qty: 6 }] }] }],
    requestId: rid('red14'),
  }), '核销单选组套餐商品券')

  const d3 = ok(await get(A, '/bar/order/get', { id: oid }), '查券核销明细')
  const couponBatch = d3.batches[d3.batches.length - 1]
  const cups3 = couponBatch.items.filter((x) => x.kind === 2)
  const map3 = Object.fromEntries(cups3.map((c) => [c.skuId, c.quantity]))
  assert.equal(map3[skuFixed], 1)
  assert.equal(map3[skuB], 2, '券核销选野格×2')
  assert.equal(map3[skuC], 6, '券核销选百威×6')
  assert.equal(map3[skuA], undefined)
})

test('Helium审计回归：直点单禁作废非先付批次、closed-list禁复台、并台不冻结目标自动折扣、部分收款usableFor锁撤销、跨组同SKU估清检测', async () => {
  // 1) 直点单含非先付已出品批次时，cancelQuickOrder 必须拦截并保持订单开放
  const qRes = ok(await post(A, '/bar/order/quick-place', {
    items: [{ productId: prodA, skuId: skuA, quantity: 1 }],
    requestId: rid('qreg1'),
  }), '建直点单测非先付保护')
  ok(await post(A, '/bar/order/place', {
    orderId: qRes.orderId,
    items: [{ productId: prodB, skuId: skuB, quantity: 1 }],
    requestId: rid('qreg1_norm'),
  }), '直点单追加普通已出品批次')
  fail(await post(A, '/bar/order/quick-cancel', { id: qRes.orderId }), '直点单含非先付已出品批次必拦quick-cancel')
  const qInfoAfter = ok(await get(A, '/bar/pay/info', { orderId: qRes.orderId }), '拦截后直点单仍开放')
  assert.equal(qInfoAfter.status, 0)
  // 结清后 closed-list 必须返回 canReopenTable=false
  ok(await post(A, '/bar/pay/pay', { orderId: qRes.orderId, method: 3, amount: qInfoAfter.normalDue, clearTable: false, requestId: rid('qreg1_pay') }), '现金结清直点单')
  const closed = ok(await get(A, '/bar/order/closed-list', {}), '查今日已结列表')
  const qClosed = (Array.isArray(closed) ? closed : (closed.list || [])).find((x) => x.id === qRes.orderId)
  assert.ok(qClosed, '今日已结列表含直点单')
  assert.equal(qClosed.canReopenTable, false, '直点单不可复台')

  // 2) 并台传播 autoPromoRevoked 不得冻结目标桌已有自动折扣，且部分收款后 usableFor.canTouch 必为 false
  const promoId = ok(await post(A, '/bar/promo/create', {
    name: '并台自动8折', type: 1, rate: 80, autoApplyCashier: true, allowCashier: true, enabled: true,
  }), '建自动8折活动')
  const t2 = ok(await post(A, '/bar/table/create', { areaId: t1.areaId, no: 'Q14-2', seats: 4 }), '建桌Q14-2')
  const t3 = ok(await post(A, '/bar/table/create', { areaId: t1.areaId, no: 'Q14-3', seats: 4 }), '建桌Q14-3')
  const oTo = ok(await post(A, '/bar/order/open', { tableId: t2, guests: 2 }), '开目标桌Q14-2')
  const oFrom = ok(await post(A, '/bar/order/open', { tableId: t3, guests: 2 }), '开来源桌Q14-3')
  ok(await post(A, '/bar/order/place', { orderId: oTo, items: [{ productId: prodA, skuId: skuA, quantity: 1 }], requestId: rid('mto') }), '目标桌点280')
  ok(await post(A, '/bar/order/place', { orderId: oFrom, items: [{ productId: prodA, skuId: skuA, quantity: 1 }], requestId: rid('mfr') }), '来源桌点280')
  ok(await post(A, '/bar/promo/remove', { orderId: oFrom }), '来源桌人工撤销自动折扣')
  ok(await post(A, '/bar/order/merge', { fromId: oFrom, toId: oTo }), '已撤销桌并入挂自动折目标桌')
  const mergedInfo = ok(await get(A, '/bar/pay/info', { orderId: oTo }), '查并台后目标桌结账态')
  assert.equal(mergedInfo.promoId, promoId, '目标桌自动折扣仍在')
  assert.equal(mergedInfo.promoOff, 11200, '并台后560元应重算为8折减112元，不得冻结在56元')
  assert.equal(mergedInfo.autoPromoRevoked, false, '有活动目标桌不得被来源桌覆写autoPromoRevoked')
  // 部分收款后 PayInfo.canTouchPromo 必为 false 且返回 promoLockedReason（同时 usableFor.canTouch 保持原有权限语义）
  ok(await post(A, '/bar/pay/pay', { orderId: oTo, method: 3, amount: 1000, clearTable: false, requestId: rid('mpart') }), '目标桌部分收现10元')
  const partPayInfo = ok(await get(A, '/bar/pay/info', { orderId: oTo }), '查部分收款后结账信息')
  assert.equal(partPayInfo.canTouchPromo, false, '部分收款后PayInfo.canTouchPromo必为false')
  assert.ok(partPayInfo.promoLockedReason, '部分收款后应返回锁定原因')
  // 停用该活动清理环境
  ok(await post(A, '/bar/promo/enable', { id: promoId, enabled: false }), '停用测试活动')

  // 3) 跨两个单选组共享同一限量 SKU 时，hydrateCombos 必须识别不可售死锁
  const dupComboId = ok(await post(A, '/bar/product/create', {
    categoryId: catId, productType: 1, name: '双单选同SKU套餐', price: 12000,
    skus: [{ name: '套', price: 12000, isDefault: true, sellable: true }],
    comboGroups: [
      { name: '组1', groupType: 3, pickQty: 1, items: [{ productId: prodA, skuId: skuA, qty: 2, isDefault: true }] },
      { name: '组2', groupType: 3, pickQty: 1, items: [{ productId: prodA, skuId: skuA, qty: 2, isDefault: true }] },
    ],
  }), '建跨组同SKU套餐')
  ok(await post(A, '/bar/soldout/set', { skuId: skuA, mode: 2, qty: 2 }), 'SKU_A限量2(<2+2=4)')
  const pageDup = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '查跨组共享限量态')
  const dupMeta = (pageDup.list || []).find((p) => p.id === dupComboId)
  assert.equal(dupMeta.comboAvailable, false, '两组均唯一依赖SKU_A×2且总余量2<4，必须标comboAvailable=false')
  ok(await post(A, '/bar/soldout/clear-all', {}), '解除测试估清')

  // 4) L3 终审回归（v1.0.14-rc2）：
  // 4a) quickPlace 5 位编号 + 改备注同 requestId 重放必拦
  const qRemRid = rid('qrem')
  const qRem = ok(await post(A, '/bar/order/quick-place', {
    items: [{ productId: prodA, skuId: skuA, quantity: 1 }],
    remark: '少冰',
    requestId: qRemRid,
  }), '建带备注直点单')
  assert.match(qRem.tableNo, /^直点#\d{5}$/, '直点单号应为5位编号')
  ok(await post(A, '/bar/order/quick-place', {
    items: [{ productId: prodA, skuId: skuA, quantity: 1 }],
    remark: '少冰',
    requestId: qRemRid,
  }), '同备注同rid重放通过')
  fail(await post(A, '/bar/order/quick-place', {
    items: [{ productId: prodA, skuId: skuA, quantity: 1 }],
    remark: '多冰',
    requestId: qRemRid,
  }), '改备注同rid重放必报REQUEST_ID_REUSED')

  // 4b) 限区域代金券(areaMode=1)可在直点单核销，且随后 cancelQuickOrder 按锁序正常释券回补估清并撤单
  const vCardId = ok(await post(A, '/bar/member/create', { phone: '13900001415', name: '限区券会员' }), '建限区券会员')
  const vTplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '限区50代金券', couponType: 2, faceValue: 5000, totalStock: 100,
    areaMode: 1, areaIds: [t1.areaId],
    validMode: 2, validDays: 30, allowCashier: true, allowWaiter: true, allowScan: true, enabled: true,
  }), '建限区代金券模板')
  ok(await post(A, '/bar/member/coupon-issue', {
    cardId: vCardId, items: [{ templateId: vTplId, quantity: 1 }], requestId: rid('iss_area'),
  }), '发限区代金券')
  const vList = ok(await get(A, '/bar/member/coupons', { phone: '13900001415' }), '查限区券')
  assert.ok(vList.length >= 1)
  ok(await post(A, '/bar/member/coupon-redeem-voucher', { orderId: qRem.orderId, code: vList[0].code }), '限区代金券应在直点单可核销')
  ok(await post(A, '/bar/order/quick-cancel', { id: qRem.orderId }), '已核券直点单quick-cancel按锁序安全释券撤单')
  const vAfter = ok(await get(A, '/bar/member/coupons', { phone: '13900001415' }), '查撤单后券状态')
  assert.equal(vAfter[0].status, 0, '撤单后代金券必须恢复未使用')

  // 4c) 单选组 qty <= 0 必拦截
  const oidPick0 = ok(await post(A, '/bar/order/open', { tableId: t3, guests: 2 }), '开台测单选组qty=0')
  fail(await post(A, '/bar/order/place', {
    orderId: oidPick0,
    items: [{ productId: comboProd, quantity: 1, comboPicks: [{ groupId: pickGroupId, items: [{ skuId: skuA, qty: 1 }, { skuId: skuB, qty: 0 }] }] }],
    requestId: rid('pick0'),
  }), '单选组传入qty=0必拦截')
  ok(await post(A, '/bar/order/cancel', { id: oidPick0 }), '撤空台')

  // 4d) 纯 API 改套餐 unitName 不传 skus 时同步更新默认 SKU 名称，空 skus 新增套餐默认单位为「套」
  const apiComboId = ok(await post(A, '/bar/product/create', {
    categoryId: catId, productType: 1, name: '纯API无SKU套餐', price: 9900,
    comboGroups: [{ name: '固定', groupType: 1, pickQty: 0, items: [{ productId: prodFixed, skuId: skuFixed, qty: 1 }] }],
  }), '空skus新增套餐')
  const pInit = (ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '查新建套餐').list || []).find((p) => p.id === apiComboId)
  assert.equal(pInit.skus[0].name, '套', '空skus新增套餐默认SKU单位应为套')
  ok(await call('PUT', '/bar/product/update', { ...A, body: { id: apiComboId, categoryId: catId, name: '纯API无SKU套餐', price: 9900, unitName: '组' } }), '纯API仅改套餐unitName')
  const pUpd = (ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '查改单位后套餐').list || []).find((p) => p.id === apiComboId)
  assert.equal(pUpd.skus[0].name, '组', '纯API改unitName应同步默认SKU名称')
})
