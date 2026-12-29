// v1.3.0 Slice 4（服务员阶梯提成 + 商品服务员单品固定提成批量设置 #4 a~c）L3 资金专项 E2E 测试
// 覆盖：
//   1) 阶梯边界/重叠/倒序/非末档无上限/超限/比例越界校验 + 权限拦截 + 未初始化拦截 + 双店隔离
//   2) Helium P0-4 字段 100% 透传防清空（batchSaveWaiterFixed / product update / rule-save 不传 tiers / 兼容老 mode=2）
//   3) K3 全额累进边界（9999->0%, 10000->3%, 19999->3%, 20000->5%, 50000->8%）+ 单品固定提成叠加 + countOrderPerf/commissionable 过滤 + 店主不计提成
//   4) Helium P0-4 双轨隔离（营销 team-rank 归桌台负责营销、服务员 waiter-summary/dashboard-cards 归 batch.orderedBy；月度提成/mine-lines 零污染）
//   5) 整单折扣/抹零净额对齐 + 改规则固定提成不倒算历史旧单 + 按杯退款降档 + 按比例部分退款 + 原位全退归零 + 签单未回款隔离/回款补记 + 无看账权隐藏提成
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, barLogin, enableCreditSign, setModules, rid, sql } from './lib.mjs'

const FORBIDDEN = 403
const CASH = 3
const COMMISSION_PRODUCT_NOT_EXISTS = 1100012001
const COMMISSION_PRODUCT_DUPLICATE = 1100012002
const COMMISSION_AMOUNT_INVALID = 1100012003
const COMMISSION_RULE_NOT_INIT = 1100012041
const COMMISSION_OWNER_ONLY = 1100012042
const COMMISSION_TIER_INVALID = 1100012043

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, code, what) => {
  if (code != null) assert.equal(r.code, code, `${what}期望错误码 ${code}，实得 ${r.code} ${r.msg}`)
  else assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`)
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

let ctx, A, B
let cashier, manager, salesOnly, marketer, w1, w2, w3, w4, w5, w6, w7, w8, w9, w10, w11
let catA, catB
let p100, p50, p1, pFixed, pLegacyRate, pNoOrderPerf, pCig, pOnlyWaiter, pB
let grouponSetId
const tablesA = []
const nextTableA = () => { const t = tablesA.shift(); assert.ok(t, 'A 店桌台不够'); return t }

const openAndPlace = async (waiter, items, { staffId = null, discountRate = null, reduceAmount = null, wipeZero = false } = {}) => {
  const t = nextTableA()
  const oid = ok(await post(waiter, '/bar/order/open', { tableId: t.id, guests: 2, staffId: staffId || undefined }), '开台 ' + t.no)
  ok(await post(waiter, '/bar/order/place', { orderId: oid, items, requestId: rid() }), '点单')
  if (discountRate != null || reduceAmount != null) {
    ok(await post(A, '/bar/pay/discount', {
      orderId: oid,
      discountRate: discountRate == null ? 100 : discountRate,
      reduceAmount: reduceAmount == null ? 0 : reduceAmount,
    }), '设整单优惠')
  }
  if (wipeZero) {
    ok(await post(A, '/bar/pay/wipe', { orderId: oid, wipeZero: true }), '设抹零')
  }
  return { oid, table: t }
}

const settleCash = async (oid, clearTable = true) => {
  const info = ok(await get(cashier, '/bar/pay/info', { orderId: oid }), '取账单')
  const due = info.normalDue != null ? info.normalDue : (info.payable - info.paid)
  assert.ok(due > 0, '应收须大于 0，实得：' + JSON.stringify({ normalDue: info.normalDue, payable: info.payable, paid: info.paid }))
  const payId = ok(await post(cashier, '/bar/pay/pay', { orderId: oid, method: CASH, amount: due, clearTable, requestId: rid() }), '现金结清')
  return { payId, payAmount: info.payable }
}

const waiterRow = async (who, staffId) => {
  const sum = ok(await get(who, '/bar/perf/waiter-summary'), '查服务员阶梯汇总')
  return sum.list.find((r) => r.staffId === staffId) || null
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'Slice4服务员阶梯提成测试')
  ;({ A, B } = ctx.shops)
  A.userId = (await barLogin(A.username, A.password)).userId
  // 调高 A 店账号上限便于建多位独立测试服务员
  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: '自动测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 40,
  }), '调A店账号上限')

  const areaA = ok(await post(A, '/bar/area/create', { name: '大厅' }), 'A建区域')
  const tIds = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'T', start: 1, count: 45, seats: 4 }), 'A建45桌')
  tIds.forEach((id, i) => tablesA.push({ id, no: 'T' + (i + 1) }))

  catA = ok(await post(A, '/bar/category/create', { name: '精选酒水' }), 'A建分类')
  p100 = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '百元特调', price: 10000 }), '建p100')
  p50 = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '精酿50', price: 5000 }), '建p50')
  p1 = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '一分测试酒', price: 1 }), '建p1')
  pFixed = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '高提威士忌', price: 10000 }), '建pFixed')
  pLegacyRate = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '旧比例红酒', price: 10000 }), '建pLegacyRate')
  pNoOrderPerf = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '不计点单小吃', price: 10000, countOrderPerf: false, countMktPerf: true }), '建pNoOrderPerf')
  pCig = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '香烟', price: 4000, commissionable: false }), '建pCig')
  pOnlyWaiter = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '仅点单业绩啤酒', price: 10000, countOrderPerf: true, countMktPerf: false }), '建pOnlyWaiter')

  catB = ok(await post(B, '/bar/category/create', { name: 'B酒水' }), 'B建分类')
  pB = ok(await post(B, '/bar/product/create', { categoryId: catB, name: 'B店啤酒', price: 8000 }), 'B建商品')

  grouponSetId = ok(await post(A, '/bar/groupon/create', {
    platform: 1, type: 1, name: '美团双人餐', price: 12000,
    contents: [{ qty: 2, productIds: [p50] }],
  }), '建团购套餐')

  cashier = await addStaff(A, '吧台阿杰', { canShift: true, canRefund: true, canVoid: true, canGift: true, canCash: true })
  await enableCreditSign(A, cashier)
  manager = await addStaff(A, '店长老王', { canAdmin: true, canSeeSales: true, canSeeBooks: true })
  salesOnly = await addStaff(A, '主管小赵', { canSeeSales: true, canSeeBooks: false })
  marketer = await addStaff(A, '营销阿明', {})
  w1 = await addStaff(A, '服务员边界1', {})
  w2 = await addStaff(A, '服务员双轨2', {})
  w3 = await addStaff(A, '服务员退款3', {})
  w4 = await addStaff(A, '服务员全退4', {})
  w5 = await addStaff(A, '服务员签单5', {})
  w6 = await addStaff(A, '服务员折扣6', {})
  w7 = await addStaff(A, '服务员K1扣卡7', {})
  w8 = await addStaff(A, '服务员双开关8', {})
  w9 = await addStaff(A, '服务员先付9', {})
  w10 = await addStaff(A, '服务员混退10', {})
  w11 = await addStaff(A, '服务员签单反结11', {})
})

after(async () => { await ctx.cleanup() })

test('1) 权限门控、未开通/未初始化拦截、阶梯边界/重叠校验与双店隔离', async () => {
  // perf 模块未开通时全部拦截
  fail(await get(A, '/bar/perf/waiter-summary'), 1100009000, '未开通perf查waiter-summary拦截')
  fail(await post(A, '/bar/perf/waiter-fixed-batch', { items: [{ productId: pFixed, amount: 1500 }] }), 1100009000, '未开通perf设单品固定拦截')

  await setModules(ctx.root, A, ['perf'])
  await setModules(ctx.root, B, ['perf'])

  // 初始规则为空：waiterTiers 返回 []，直接调 batch 拦截 COMMISSION_RULE_NOT_INIT
  const r0 = ok(await get(A, '/bar/perf/rule'), 'A初始规则')
  assert.deepEqual(r0.waiterTiers, [], '初始阶梯为空数组')
  fail(await post(A, '/bar/perf/waiter-fixed-batch', { items: [{ productId: pFixed, amount: 1500 }] }), COMMISSION_RULE_NOT_INIT, '未初始化规则禁直接批量设固定提成')

  // 非店主（店长/服务员）严禁修改阶梯或批量单品固定提成
  fail(await post(manager, '/bar/perf/rule-save', { rateBp: 0, waiterTiers: [{ minAmount: 0, maxAmount: null, rateBp: 300 }], products: [] }), FORBIDDEN, '店长禁改阶梯')
  fail(await post(w1, '/bar/perf/waiter-fixed-batch', { items: [{ productId: pFixed, amount: 1500 }] }), FORBIDDEN, '服务员禁设单品固定')
  fail(await post(manager, '/bar/perf/waiter-fixed-batch', { items: [{ productId: pFixed, amount: 1500 }] }), FORBIDDEN, '店长禁设单品固定')

  // 阶梯严格校验：负起算 / max<=min / rateBp<0 或 >5000 / 非末档max=null / 未严格递增 / 区间重叠 / >20档
  const badTiersList = [
    ['负数起算', [{ minAmount: -1, maxAmount: 10000, rateBp: 300 }]],
    ['max等于min', [{ minAmount: 10000, maxAmount: 10000, rateBp: 300 }]],
    ['max小于min', [{ minAmount: 20000, maxAmount: 10000, rateBp: 300 }]],
    ['比例为负', [{ minAmount: 0, maxAmount: 10000, rateBp: -1 }]],
    ['比例超50%', [{ minAmount: 0, maxAmount: 10000, rateBp: 5001 }]],
    ['中间档无上限', [{ minAmount: 0, maxAmount: null, rateBp: 300 }, { minAmount: 10000, maxAmount: null, rateBp: 500 }]],
    ['倒序起算', [{ minAmount: 20000, maxAmount: 30000, rateBp: 500 }, { minAmount: 10000, maxAmount: 20000, rateBp: 300 }]],
    ['区间重叠1分', [{ minAmount: 0, maxAmount: 10000, rateBp: 300 }, { minAmount: 9999, maxAmount: 20000, rateBp: 500 }]],
    ['超过20档', Array.from({ length: 21 }, (_, i) => ({ minAmount: i * 10000, maxAmount: (i + 1) * 10000, rateBp: 100 }))],
  ]
  for (const [label, badTiers] of badTiersList) {
    fail(await post(A, '/bar/perf/rule-save', { rateBp: 0, waiterTiers: badTiers, products: [] }), COMMISSION_TIER_INVALID, '非法阶梯-' + label)
  }

  // 正常初始化：全店营销默认 10%（测双轨兼容），充卡 8%，老规则 mode=2 占 pLegacyRate=10%，团购套餐 500，服务员阶梯 3 档
  const tiers3 = [
    { minAmount: 10000, maxAmount: 20000, rateBp: 300 }, // ¥100 ~ ¥200 (不含): 3%
    { minAmount: 20000, maxAmount: 50000, rateBp: 500 }, // ¥200 ~ ¥500 (不含): 5%
    { minAmount: 50000, maxAmount: null, rateBp: 800 },  // ¥500 以上: 8%
  ]
  ok(await post(A, '/bar/perf/rule-save', {
    rateBp: 1000,
    topupRateBp: 800,
    waiterTiers: tiers3,
    products: [{ productId: pLegacyRate, mode: 2, rateBp: 1000 }],
    groupons: [{ grouponId: grouponSetId, amount: 500 }],
  }), 'A初始化含3档阶梯规则')

  const r1 = ok(await get(A, '/bar/perf/rule'), '回读A规则')
  assert.deepEqual(r1.waiterTiers, tiers3, '回读3档阶梯完全一致')
  assert.equal(r1.topupRateBp, 800)
  assert.equal(r1.products.length, 1)
  assert.equal(r1.products[0].mode, 2)
  assert.equal(r1.groupons.length, 1)

  // 双店隔离：B 店完全看不到 A 店阶梯与规则
  const rb = ok(await get(B, '/bar/perf/rule'), '回读B规则')
  assert.deepEqual(rb.waiterTiers, [], 'B店阶梯不受A店影响')
  assert.equal(rb.topupRateBp, 500)
})

test('2) Helium P0-4 字段透传防清空 + 批量设/清服务员单品固定提成校验', async () => {
  // 批量接口非法入参校验
  fail(await post(A, '/bar/perf/waiter-fixed-batch', { items: [{ productId: pFixed, amount: -100 }] }), COMMISSION_AMOUNT_INVALID, '负金额拦截')
  fail(await post(A, '/bar/perf/waiter-fixed-batch', { items: [{ productId: pFixed, amount: 1000001 }] }), COMMISSION_AMOUNT_INVALID, '超1万元拦截')
  fail(await post(A, '/bar/perf/waiter-fixed-batch', { items: [{ productId: pFixed, amount: 500 }, { productId: pFixed, amount: 800 }] }), COMMISSION_PRODUCT_DUPLICATE, '重复商品拦截')
  fail(await post(A, '/bar/perf/waiter-fixed-batch', { items: [{ productId: pB, amount: 500 }] }), COMMISSION_PRODUCT_NOT_EXISTS, '跨店商品设置拦截')
  fail(await post(A, '/bar/perf/waiter-fixed-batch', { items: [{ productId: pB, amount: null }] }), COMMISSION_PRODUCT_NOT_EXISTS, '跨店商品清除探测拦截')

  // 批量设置 pFixed=1500(¥15) 和 p50=200(¥2)
  const cnt = ok(await post(A, '/bar/perf/waiter-fixed-batch', {
    items: [
      { productId: pFixed, amount: 1500 },
      { productId: p50, amount: 200 },
    ],
  }), '批量设单品固定提成')
  assert.equal(cnt, 2)

  // 核验：waiterTiers / topupRateBp / groupons / 老 mode=2(pLegacyRate) 全部 100% 透传未丢失！
  let r = ok(await get(A, '/bar/perf/rule'), '批量设后回读规则')
  assert.equal(r.waiterTiers.length, 3, 'waiterTiers 100% 保留')
  assert.equal(r.rateBp, 1000, 'rateBp 保留')
  assert.equal(r.topupRateBp, 800, 'topupRateBp 保留')
  assert.equal(r.groupons.length, 1, 'groupons 保留')
  const prodMap = Object.fromEntries(r.products.map((x) => [x.productId, x]))
  assert.equal(prodMap[pFixed].mode, 1)
  assert.equal(prodMap[pFixed].amount, 1500)
  assert.equal(prodMap[p50].mode, 1)
  assert.equal(prodMap[p50].amount, 200)
  assert.equal(prodMap[pLegacyRate].mode, 2, '历史 mode=2 商品完好保留')
  assert.equal(prodMap[pLegacyRate].rateBp, 1000)

  // 清除 p50 的固定提成（amount: null），保留 pFixed 与 waiterTiers
  ok(await post(A, '/bar/perf/waiter-fixed-batch', { items: [{ productId: p50, amount: null }] }), '清除p50固定提成')
  r = ok(await get(A, '/bar/perf/rule'), '清除后回读规则')
  assert.equal(r.waiterTiers.length, 3, '清除后 waiterTiers 仍保留')
  assert.equal(r.products.some((x) => x.productId === p50), false, 'p50 已清除')
  assert.equal(r.products.find((x) => x.productId === pFixed).amount, 1500)

  // 老路径 /bar/product/update 改单品属性 & 提成，也不得清空 waiterTiers
  const p50Get = ok(await get(A, '/bar/product/get', { id: p50 }), '取p50')
  ok(await put(A, '/bar/product/update', { ...p50Get, commissionMode: 1, commissionAmount: 100 }), '商品编辑写固定提成')
  r = ok(await get(A, '/bar/perf/rule'), '商品编辑后回读规则')
  assert.equal(r.waiterTiers.length, 3, '商品编辑 upsertProductCommissions 严禁清空 waiterTiers')
  // 清回 p50
  ok(await post(A, '/bar/perf/waiter-fixed-batch', { items: [{ productId: p50, amount: 0 }] }), 'amount=0 同步清除p50')
  r = ok(await get(A, '/bar/perf/rule'), 'amount=0 清除后回读')
  assert.equal(r.products.some((x) => x.productId === p50), false)

  // 老客户端调 /bar/perf/rule-save 不传 waiterTiers 时，严禁清空 waiterTiers！
  ok(await post(A, '/bar/perf/rule-save', {
    rateBp: 1000,
    topupRateBp: 800,
    products: r.products.map((x) => ({ productId: x.productId, mode: x.mode, amount: x.amount, rateBp: x.rateBp })),
    groupons: r.groupons.map((g) => ({ grouponId: g.grouponId, amount: g.amount })),
  }), '不传waiterTiers保存规则')
  r = ok(await get(A, '/bar/perf/rule'), '不传waiterTiers后回读')
  assert.equal(r.waiterTiers.length, 3, '不传 waiterTiers 必须透传上一版不清空')

  // 等新规则生效（effectiveFrom 往后推 1~2s）
  await sleep(2200)
})

test('3) K3 全额累进精确边界 + 单品计入叠加 + mode=2兼容 + 不计提过滤 + 店主不计提成', async () => {
  // (a) 边界 9999 分（¥99.99）：点 p100(10000) 减免 1 分 -> 9999 分，未达 10000 档，命中 0%
  const o1 = await openAndPlace(w1, [{ productId: p100, quantity: 1 }], { reduceAmount: 1 })
  await settleCash(o1.oid)
  let rw = await waiterRow(A, w1.userId)
  assert.equal(rw.commissionableAmount, 9999)
  assert.equal(rw.matchedTierRateBp, 0, '9999分未达10000分档')
  assert.equal(rw.tierCommission, 0)
  assert.equal(rw.fixedCommission, 0)
  assert.equal(rw.totalCommission, 0)

  // (b) 边界 10000 分（加 1 分 p1）：恰好命中档 1 [10000, 20000) -> 300 bp (3%)，全额累进 = 300 分
  const o2 = await openAndPlace(w1, [{ productId: p1, quantity: 1 }])
  await settleCash(o2.oid)
  rw = await waiterRow(A, w1.userId)
  assert.equal(rw.commissionableAmount, 10000)
  assert.equal(rw.matchedTierRateBp, 300, '恰好10000分命中档1(3%)')
  assert.equal(rw.tierCommission, 300)
  assert.equal(rw.totalCommission, 300)

  // (c) 边界 19999 分（再加 p100 减免 1 分 = 9999 分）：仍在档 1，roundDiv(19999 * 300, 10000) = 600 分
  const o3 = await openAndPlace(w1, [{ productId: p100, quantity: 1 }], { reduceAmount: 1 })
  await settleCash(o3.oid)
  rw = await waiterRow(A, w1.userId)
  assert.equal(rw.commissionableAmount, 19999)
  assert.equal(rw.matchedTierRateBp, 300, '19999分仍在档1(右开不含20000)')
  assert.equal(rw.tierCommission, 600, 'roundDiv(19999*300, 10000) = 600分')

  // (d) 跃升档 2 + 单品计入且叠加（K3）：加 p1(1分) + pFixed(10000分，固定提成1500分) + pNoOrderPerf(10000) + pCig(4000) + pLegacyRate(10000, mode=2)
  // 计提基数 = 19999 + 1 + 10000(pFixed) + 10000(pLegacyRate) = 40000 分 -> 命中档 2 [20000, 50000) = 500 bp (5%)
  // 不计提 = 10000(pNoOrderPerf) + 4000(pCig) = 14000 分
  // 业绩提成 = 40000 * 5% = 2000 分；固定提成 = 1500 分（pLegacyRate mode=2 不崩且固定提成为0）；总提成 = 3500 分！
  const o4 = await openAndPlace(w1, [
    { productId: p1, quantity: 1 },
    { productId: pFixed, quantity: 1 },
    { productId: pNoOrderPerf, quantity: 1 },
    { productId: pCig, quantity: 1 },
    { productId: pLegacyRate, quantity: 1 },
  ])
  await settleCash(o4.oid)
  rw = await waiterRow(A, w1.userId)
  assert.equal(rw.commissionableAmount, 40000, '单品固定商品与旧mode=2商品均计入计提基数，不计点单/不计提商品排除')
  assert.equal(rw.nonCommissionableAmount, 14000, 'pNoOrderPerf(10000) + pCig(4000) = 14000')
  assert.equal(rw.amount, 54000, '总金额 = 计提 + 不计提')
  assert.equal(rw.matchedTierRateBp, 500, '40000分命中档2(5%)')
  assert.equal(rw.tierCommission, 2000, '全额累进 40000 * 5% = 2000分')
  assert.equal(rw.fixedCommission, 1500, '叠加单品固定提成 1500分')
  assert.equal(rw.totalCommission, 3500, '总提成 = 业绩提成2000 + 固定提成1500 = 3500分')

  // (e) 跃升末档 [50000, +∞) = 800 bp (8%)：再点 pFixed × 1 (10000分) -> 计提=50000分 -> 8% = 4000 + 固定3000 = 7000分
  const o5 = await openAndPlace(w1, [{ productId: pFixed, quantity: 1 }])
  await settleCash(o5.oid)
  rw = await waiterRow(A, w1.userId)
  assert.equal(rw.commissionableAmount, 50000)
  assert.equal(rw.matchedTierRateBp, 800, '恰好50000分命中末档(8%)')
  assert.equal(rw.tierCommission, 4000)
  assert.equal(rw.fixedCommission, 3000)
  assert.equal(rw.totalCommission, 7000)

  // (f) 看板 /bar/work/dashboard-cards 同步返回一致的阶梯提成数据
  const cards = ok(await get(A, '/bar/work/dashboard-cards', { range: 'today' }), '看板卡片')
  const cw = cards.waiterOrderRank.find((x) => x.staffId === w1.userId)
  assert.ok(cw, '看板服务员排行含w1')
  assert.equal(cw.commissionableAmount, 50000)
  assert.equal(cw.matchedTierRateBp, 800)
  assert.equal(cw.tierCommission, 4000)
  assert.equal(cw.fixedCommission, 3000)
  assert.equal(cw.totalCommission, 7000)

  // (g) 店主不计提成：店主自己点 pFixed × 6 (60000分) 结清，业绩照算，提成全为 0
  const oOwner = await openAndPlace(A, [{ productId: pFixed, quantity: 6 }])
  await settleCash(oOwner.oid)
  const rOwner = await waiterRow(A, A.userId)
  assert.equal(rOwner.owner, true)
  assert.equal(rOwner.commissionableAmount, 60000)
  assert.equal(rOwner.matchedTierRateBp, 0)
  assert.equal(rOwner.tierCommission, 0)
  assert.equal(rOwner.fixedCommission, 0)
  assert.equal(rOwner.totalCommission, 0)
})

test('4) Helium P0-4 双轨隔离：桌台营销 vs 实际点单服务员 + 月度营销提成不受阶梯污染', async () => {
  // 桌台绑定营销 marketer，但由服务员 w2 实际点单 p100 × 2 (20000分)
  const o = await openAndPlace(w2, [{ productId: p100, quantity: 2 }], { staffId: marketer.userId })
  await settleCash(o.oid)

  // 服务员阶梯业绩归 w2（batch.orderedBy），不归 marketer！
  const rw2 = await waiterRow(A, w2.userId)
  assert.equal(rw2.commissionableAmount, 20000)
  assert.equal(rw2.matchedTierRateBp, 500)
  assert.equal(rw2.tierCommission, 1000)
  assert.equal(await waiterRow(A, marketer.userId), null, '营销员没亲自点单，不出现在服务员点单业绩中')

  // 营销业绩排行 team-rank 归 marketer（it.orderedBy = table.staffId），且按全店旧营销规则 10% = 2000 分（不受服务员 5% 阶梯干扰）
  const rk = ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '营销排行')
  const rm = rk.staff.find((s) => s.userId === marketer.userId)
  assert.ok(rm, '营销排行归 marketer')
  assert.equal(rm.effectiveAmount, 20000)
  assert.equal(rm.effectiveCommission, 2000, '营销提成保持原 10% 口径，与服务员阶梯严格双轨隔离')
})

test('5) 退款降档（按杯退 & 按比例退 & 原位全退）+ 改固定提成不倒算旧账 + 整单折扣抹零 + 签单隔离 + 权限遮罩', async () => {
  // (a) 退款降档（按杯退）：w3 点 pFixed × 2 (20000分，命中档2 5% = 1000 + 固定3000 = 4000分)
  const o3 = await openAndPlace(w3, [{ productId: pFixed, quantity: 2 }])
  const s3 = await settleCash(o3.oid, false)
  let rw3 = await waiterRow(A, w3.userId)
  assert.equal(rw3.commissionableAmount, 20000)
  assert.equal(rw3.matchedTierRateBp, 500)
  assert.equal(rw3.tierCommission, 1000)
  assert.equal(rw3.fixedCommission, 3000)
  assert.equal(rw3.totalCommission, 4000)

  // 结清后把 pFixed 固定提成从 ¥15 涨到 ¥30：历史已结清订单 s3 必须锁定为 ¥15，绝不倒算旧账！
  ok(await post(A, '/bar/perf/waiter-fixed-batch', { items: [{ productId: pFixed, amount: 3000 }] }), 'pFixed涨至30元')
  rw3 = await waiterRow(A, w3.userId)
  assert.equal(rw3.fixedCommission, 3000, '改单品固定提成绝不倒算历史已结清旧账（仍为 2×1500=3000）')

  // 结清后按杯退 1 份 pFixed（退 10000 分）：
  // 净计提业绩 20000 -> 10000，触发退款降档 5%(500bp) -> 3%(300bp)！
  // 业绩提成 = 10000 * 3% = 300 分；净售份数 2 -> 1，固定提成 = 1 * 1500 = 1500 分；总提成 = 1800 分！
  const det3 = ok(await get(cashier, '/bar/order/get', { id: o3.oid }), '取o3明细')
  const fixedItemId = det3.batches[0].items.find((x) => x.productId === pFixed).id
  ok(await post(cashier, '/bar/pay/refund', {
    paymentId: s3.payId, amount: 10000, reason: '退1杯威士忌',
    lines: [{ itemId: fixedItemId, quantity: 1 }], requestId: rid(),
  }), '按杯退1份pFixed')
  rw3 = await waiterRow(A, w3.userId)
  assert.equal(rw3.commissionableAmount, 10000)
  assert.equal(rw3.matchedTierRateBp, 300, '退款后跌回10000分档，实时降档为3%')
  assert.equal(rw3.tierCommission, 300)
  assert.equal(rw3.fixedCommission, 1500, '剩余1份按结清冻结规则1500分')
  assert.equal(rw3.totalCommission, 1800)

  // (b) 按比例部分退款 & 原位全退归零：等 2.2s 让 ¥30 固定提成生效后给 w4 结一单（pFixed × 2 = 20000分，固定提成 2×3000=6000分）
  await sleep(2200)
  const o4 = await openAndPlace(w4, [{ productId: pFixed, quantity: 2 }])
  const s4 = await settleCash(o4.oid, false)
  let rw4 = await waiterRow(A, w4.userId)
  assert.equal(rw4.matchedTierRateBp, 500)
  assert.equal(rw4.tierCommission, 1000)
  assert.equal(rw4.fixedCommission, 6000, '新单按新版3000分/份计算')
  assert.equal(rw4.totalCommission, 7000)

  // 按比例退一半（10000 分）：计提降到 10000（降档 3% = 300 分），固定提成等比减半（3000 分），总提成 3300 分
  ok(await post(cashier, '/bar/pay/refund', {
    paymentId: s4.payId, amount: 10000, reason: '半价补偿', prorate: true, requestId: rid(),
  }), '按比例退一半')
  rw4 = await waiterRow(A, w4.userId)
  assert.equal(rw4.commissionableAmount, 10000)
  assert.equal(rw4.matchedTierRateBp, 300, '按比例退款实时降档为3%')
  assert.equal(rw4.tierCommission, 300)
  assert.equal(rw4.fixedCommission, 3000, '按比例退款等比扣回固定提成')
  assert.equal(rw4.totalCommission, 3300)

  // 原位全退剩余金额：计提业绩、阶梯提成、固定提成全部归零（从 list 移出进入 zeroList）
  ok(await post(cashier, '/bar/pay/refund-all', { orderId: o4.oid, reason: '整单全退', requestId: rid() }), '原位全退')
  assert.equal(await waiterRow(A, w4.userId), null, '原位全退后业绩与提成全部归0')

  // (c) 签单未回款彻底隔离，回款当日补记
  const o5 = await openAndPlace(w5, [{ productId: p100, quantity: 2 }])
  const tabId = ok(await post(cashier, '/bar/pay/credit-sign', { orderId: o5.oid, creditStaffUserId: cashier.userId, requestId: rid() }), '签单200')
  assert.equal(await waiterRow(A, w5.userId), null, '签单未回款严禁计入服务员业绩与阶梯提成')
  const tabs = ok(await get(cashier, '/bar/pay/credit-list'), '查签单列表')
  const realTabId = tabs.find((x) => x.orderId === o5.oid)?.id ?? tabId
  ok(await post(cashier, '/bar/pay/credit-repay', { id: realTabId, method: CASH, requestId: rid() }), '签单回款')
  const rw5 = await waiterRow(A, w5.userId)
  assert.equal(rw5.commissionableAmount, 20000, '签单回款后立即计入服务员业绩')
  assert.equal(rw5.matchedTierRateBp, 500)
  assert.equal(rw5.tierCommission, 1000)

  // (d) 整单 8 折 + 抹零对齐净额：p100 × 2 + p50 × 1 = ¥250，8 折 = ¥200 (20000分)，减免 150 分 = ¥198.50，抹零 = ¥198 (19800分) -> 落档 1 (3%)
  const o6 = await openAndPlace(w6, [{ productId: p100, quantity: 2 }, { productId: p50, quantity: 1 }], { discountRate: 80, reduceAmount: 150, wipeZero: true })
  await settleCash(o6.oid)
  const rw6 = await waiterRow(A, w6.userId)
  assert.equal(rw6.commissionableAmount, 19800, '整单8折+减免+抹零净额精准等于19800分')
  assert.equal(rw6.matchedTierRateBp, 300, '折后19800分命中档1(3%)而非折前25000分档2')
  assert.equal(rw6.tierCommission, 594, 'roundDiv(19800*300, 10000) = 594分')

  // (e) 无看账权（只有 canSeeSales，无 canSeeBooks）：看得到业绩，提成字段全部隐藏为 null
  const sumMasked = ok(await get(salesOnly, '/bar/perf/waiter-summary'), '无看账权查waiter-summary')
  const maskedW1 = sumMasked.list.find((r) => r.staffId === w1.userId)
  assert.equal(maskedW1.commissionableAmount, 50000)
  assert.equal(maskedW1.matchedTierRateBp, null, '无看账权隐藏命中阶梯比例')
  assert.equal(maskedW1.tierCommission, null, '无看账权隐藏阶梯提成')
  assert.equal(maskedW1.fixedCommission, null, '无看账权隐藏固定提成')
  assert.equal(maskedW1.totalCommission, null, '无看账权隐藏总提成')
  assert.equal(sumMasked.total.totalCommission, null, '汇总行同步隐藏提成')

  const cardsMasked = ok(await get(salesOnly, '/bar/work/dashboard-cards', { range: 'today' }), '无看账权查看板卡片')
  const maskedCardW1 = cardsMasked.waiterOrderRank.find((r) => r.staffId === w1.userId)
  assert.equal(maskedCardW1.commissionableAmount, 50000)
  assert.equal(maskedCardW1.matchedTierRateBp, null)
  assert.equal(maskedCardW1.tierCommission, null)
  assert.equal(maskedCardW1.fixedCommission, null)
  assert.equal(maskedCardW1.totalCommission, null)

  // (f) 非法日期范围拦截
  fail(await get(A, '/bar/perf/waiter-summary', { fromDate: '2026-12-27', toDate: '2026-12-20' }), 1100012005, '起止倒挂拦截')
  fail(await get(A, '/bar/perf/waiter-summary', { fromDate: 'bad-date' }), 1100012005, '非法日期格式拦截')
})

test('6) L3 回归：Carbon P0-1 K1 支付方式 perfRatio/会员卡0%扣减与退款冲回 + Carbon P1-3 双开关独立 + Helium P1-3 不计提禁发固定提成', async () => {
  // 开通 A 店会员模块并建卡（本金1000+赠金1000，默认 perfRatio=0% / memberGiftPerfRatio=0%）+ 自定义 50% 占比方式
  await setModules(ctx.root, A, ['perf', 'member'])
  const phone = '138' + String(Date.now()).slice(-8)
  ok(await post(A, '/bar/member/topup', { phone, name: 'K1测试卡', principal: 100000, gift: 100000, payMethod: CASH, requestId: rid() }), '充卡')
  const card = ok(await get(cashier, '/bar/member/find', { phone }), '找卡')
  const pm50Id = ok(await post(A, '/bar/pay-method/create', {
    name: '半计提联名卡', perfRatio: 50, allowRefund: true, countInRev: true, posOrderOn: true, posTopupOn: false,
  }), '建50%支付方式')
  // 注意：给 pNoOrderPerf（countOrderPerf=false）也误配单品固定提成 1000，验 Helium P1-3 不发固定提成
  ok(await post(A, '/bar/perf/waiter-fixed-batch', {
    items: [
      { productId: pFixed, amount: 1500 },
      { productId: pNoOrderPerf, amount: 1000 },
    ],
  }), '重设pFixed=1500且给pNoOrderPerf设1000')
  await sleep(2200)

  // (a) 100% 刷会员卡（0%计提）买 pFixed(¥100, 固定¥15)：严禁重复计提与赠金套现！
  const oCard = await openAndPlace(w7, [{ productId: pFixed, quantity: 1 }])
  ok(await post(cashier, '/bar/member/pay', { orderId: oCard.oid, cardId: card.id, amount: 10000, clearTable: true, requestId: rid() }), '全额刷卡结清')
  let rw7 = await waiterRow(A, w7.userId)
  assert.equal(rw7.amount, 10000)
  assert.equal(rw7.commissionableAmount, 0, '会员卡默认0%计提，严禁计入阶梯基数')
  assert.equal(rw7.nonCommissionableAmount, 10000)
  assert.equal(rw7.tierCommission, 0)
  assert.equal(rw7.fixedCommission, 0, '0%支付方式下固定提成按K1折算为0')
  assert.equal(rw7.totalCommission, 0)

  // (b) 混付 ¥50 现金(100%) + ¥50 会员卡(0%) 买 pFixed(¥100, 固定¥15)：有效计提=5000，固定提成按K1折算=750；退会员卡50后有效不变，再退现金50后全归0
  const oMix = await openAndPlace(w7, [{ productId: pFixed, quantity: 1 }])
  const mixCardPay = ok(await post(cashier, '/bar/member/pay', { orderId: oMix.oid, cardId: card.id, amount: 5000, clearTable: false, requestId: rid() }), '混付扣卡50')
  const mixCashPay = ok(await post(cashier, '/bar/pay/pay', { orderId: oMix.oid, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '混付现金50')
  rw7 = await waiterRow(A, w7.userId)
  assert.equal(rw7.commissionableAmount, 5000, '混付50现金+50卡，有效计提仅5000')
  assert.equal(rw7.fixedCommission, 750, '单品固定提成按有效占比折算为750分')
  ok(await post(cashier, '/bar/pay/refund', { paymentId: mixCardPay, amount: 5000, reason: '退卡部分', prorate: true, requestId: rid() }), '退回会员卡50')
  rw7 = await waiterRow(A, w7.userId)
  assert.equal(rw7.commissionableAmount, 5000, '退回0%会员卡不扣现金有效业绩')
  assert.equal(rw7.fixedCommission, 750)
  ok(await post(cashier, '/bar/pay/refund', { paymentId: mixCashPay, amount: 5000, reason: '退现金部分', prorate: true, requestId: rid() }), '退回现金50')
  rw7 = await waiterRow(A, w7.userId)
  assert.equal(rw7.commissionableAmount, 0, '现金部分全退后该单有效业绩归0')
  assert.equal(rw7.fixedCommission, 0)

  // (c) 自定义 perfRatio=50% 支付方式买 pFixed × 2 (¥200, 固定¥15×2=¥30)：有效=10000 -> 命中档1(3%)=300，固定折半=1500，总提成=1800
  const o50 = await openAndPlace(w7, [{ productId: pFixed, quantity: 2 }])
  ok(await post(cashier, '/bar/pay/pay', { orderId: o50.oid, method: 90, payMethodId: pm50Id, amount: 20000, clearTable: true, requestId: rid() }), '50%自定义方式结清')
  rw7 = await waiterRow(A, w7.userId)
  assert.equal(rw7.commissionableAmount, 10000, '50%支付方式计提基数=10000分')
  assert.equal(rw7.matchedTierRateBp, 300)
  assert.equal(rw7.tierCommission, 300)
  assert.equal(rw7.fixedCommission, 1500, '50%支付方式单品固定提成等比折半为1500分')
  assert.equal(rw7.totalCommission, 1800)

  // (d) Carbon P1-3 双业绩开关独立（countOrderPerf=true, countMktPerf=false）+ Helium P1-3 不计点单业绩商品禁发固定提成
  const o8 = await openAndPlace(w8, [
    { productId: pOnlyWaiter, quantity: 1 },
    { productId: pNoOrderPerf, quantity: 1 },
  ], { staffId: w8.userId })
  await settleCash(o8.oid)
  const rw8 = await waiterRow(A, w8.userId)
  assert.equal(rw8.commissionableAmount, 10000, '仅点单业绩商品计入服务员阶梯基数，不被countMktPerf=false误杀')
  assert.equal(rw8.nonCommissionableAmount, 10000, 'pNoOrderPerf归入不计提')
  assert.equal(rw8.matchedTierRateBp, 300)
  assert.equal(rw8.tierCommission, 300)
  assert.equal(rw8.fixedCommission, 0, 'Helium P1-3：countOrderPerf=false商品即使误设固定提成也绝不发放')
  assert.equal(rw8.totalCommission, 300)
  // 核验营销侧 team-rank：pOnlyWaiter(countMktPerf=false) 不计营销，pNoOrderPerf(countMktPerf=true) 计营销 10000
  const rk8 = ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '查营销排行双开关')
  const m8 = rk8.staff.find((s) => s.userId === w8.userId)
  assert.equal(m8.effectiveAmount, 10000, '营销侧严格按countMktPerf仅计pNoOrderPerf=10000')
})

test('7) L3 回归：Carbon P0-2 仅新单绝不倒算 + 历史已封账区间改阶梯不漂移 + rule-save 空参数锁内透传与防NPE + Helium P1-7 perf关闭门控', async () => {
  // 在完全未初始化规则的 B 店搭建测试环境
  const areaB = ok(await post(B, '/bar/area/create', { name: 'B厅' }), 'B建区域')
  const bTables = ok(await post(B, '/bar/table/batch-create', { areaId: areaB, prefix: 'B', start: 1, count: 5, seats: 4 }), 'B建5桌')
  const wB = await addStaff(B, 'B服务员', {})
  const bCashier = await addStaff(B, 'B收银', { canShift: true, canRefund: true, canCash: true })

  // 先关闭 B 店 perf 模块，验 Helium P1-7：看板 waiterOrderRank 提成字段必须为 null
  await setModules(ctx.root, B, ['perf'], false)
  const oB0 = ok(await post(wB, '/bar/order/open', { tableId: bTables[0], guests: 2 }), 'B开桌0')
  ok(await post(wB, '/bar/order/place', { orderId: oB0, items: [{ productId: pB, quantity: 2 }], requestId: rid() }), 'B点单0(160元)')
  ok(await post(bCashier, '/bar/pay/pay', { orderId: oB0, method: CASH, amount: 16000, clearTable: true, requestId: rid() }), 'B结清0')
  const bCardsOff = ok(await get(B, '/bar/work/dashboard-cards', { range: 'today' }), 'B关perf查看板')
  const bRowOff = bCardsOff.waiterOrderRank.find((x) => x.staffId === wB.userId)
  assert.equal(bRowOff.amount, 16000)
  assert.equal(bRowOff.tierCommission, null, 'Helium P1-7：未开通perf模块时看板不返回提成数字')
  assert.equal(bRowOff.fixedCommission, null)
  assert.equal(bRowOff.totalCommission, null)

  // 重新开启 B 店 perf，选 fromMonthStart=false（仅新单）初始化 5% 阶梯 + pB 单品固定提成 1000
  await setModules(ctx.root, B, ['perf'])
  ok(await post(B, '/bar/perf/rule-save', {
    rateBp: 0,
    topupRateBp: 500,
    waiterTiers: [{ minAmount: 8000, maxAmount: null, rateBp: 500 }],
    products: [{ productId: pB, mode: 1, amount: 1000 }],
    fromMonthStart: false,
  }), 'B首次仅新单初始化')
  await sleep(2200)

  // Carbon P0-2(A)：初始化前已结旧单 oB0（settleRule == null）绝不被倒算阶梯或固定提成！
  let rB = await waiterRow(B, wB.userId)
  assert.equal(rB.amount, 16000)
  assert.equal(rB.commissionableAmount, 0, '仅新单初始化前已结旧单绝不进入阶梯计提基数')
  assert.equal(rB.nonCommissionableAmount, 16000)
  assert.equal(rB.matchedTierRateBp, 0)
  assert.equal(rB.tierCommission, 0)
  assert.equal(rB.fixedCommission, 0)
  assert.equal(rB.totalCommission, 0)

  // 规则生效后再结一笔 oB1 (pB × 1 = 8000分)：只按 oB1 核算 8000 * 5% = 400 + 固定 1000 = 1400
  const oB1 = ok(await post(wB, '/bar/order/open', { tableId: bTables[1], guests: 2 }), 'B开桌1')
  ok(await post(wB, '/bar/order/place', { orderId: oB1, items: [{ productId: pB, quantity: 1 }], requestId: rid() }), 'B点单1(80元)')
  ok(await post(bCashier, '/bar/pay/pay', { orderId: oB1, method: CASH, amount: 8000, clearTable: true, requestId: rid() }), 'B结清1')
  rB = await waiterRow(B, wB.userId)
  assert.equal(rB.amount, 24000)
  assert.equal(rB.commissionableAmount, 8000, '仅新单oB1计入计提，oB0不虚增档位基数')
  assert.equal(rB.matchedTierRateBp, 500)
  assert.equal(rB.tierCommission, 400)
  assert.equal(rB.fixedCommission, 1000)
  assert.equal(rB.totalCommission, 1400)

  // Carbon P0-2(B)：历史已封账营业日（昨日）被锁在当时规则版本 v1(5%)，今日改新规则 v2(20%) 后回查昨日绝不倒算漂移！
  const todayStr = ok(await get(B, '/bar/perf/waiter-summary'), '取B今日').fromDate
  const dObj = new Date(todayStr + 'T12:00:00Z')
  dObj.setUTCDate(dObj.getUTCDate() - 1)
  const yestStr = dObj.toISOString().slice(0, 10)
  // 将 v1 规则与 oB1 结清记录平移到昨日营业日
  await sql(`UPDATE bar_commission_rule SET effective_from = '${yestStr} 18:00:00' WHERE tenant_id = ${B.tenantId}`)
  await sql(`UPDATE bar_order_settle SET biz_date = '${yestStr}', rule_at = '${yestStr} 21:00:00', operated_at = '${yestStr} 21:00:00' WHERE tenant_id = ${B.tenantId} AND order_id = ${oB1}`)

  // 今日保存新规则 v2：阶梯大幅调高为 20% (2000bp)，且不传 products/groupons（顺带验 Carbon P1-5 锁内原子保留！）
  ok(await post(B, '/bar/perf/rule-save', {
    rateBp: 0,
    topupRateBp: 500,
    waiterTiers: [{ minAmount: 8000, maxAmount: null, rateBp: 2000 }],
  }), 'B今日改规则v2(20%)且不传products')
  const rBAfterV2 = ok(await get(B, '/bar/perf/rule'), 'B回读v2规则')
  assert.equal(rBAfterV2.products.length, 1, 'Carbon P1-5：不传products时锁内原子保留原有单品固定提成')
  assert.equal(rBAfterV2.products[0].amount, 1000)
  // 畸形 null 元素防 500 NPE
  fail(await post(B, '/bar/perf/rule-save', { rateBp: 0, products: [null] }), COMMISSION_AMOUNT_INVALID, 'products含null不报500')
  fail(await post(B, '/bar/perf/rule-save', { rateBp: 0, groupons: [null] }), 1100030040, 'groupons含null不报500')
  await sleep(2200)

  // 回查昨日已封账区间：仍按 v1(5%) 核算 = 400 + 1000 = 1400，严禁被今日 v2(20%) 倒算为 1600 + 1000！
  const yestSum = ok(await get(B, '/bar/perf/waiter-summary', { fromDate: yestStr, toDate: yestStr }), '回查昨日区间')
  const yestRow = yestSum.list.find((r) => r.staffId === wB.userId)
  assert.ok(yestRow, '昨日记录存在')
  assert.equal(yestRow.commissionableAmount, 8000)
  assert.equal(yestRow.matchedTierRateBp, 500, 'Carbon P0-2：回查已封账昨日区间仍锁定昨日v1(5%)，绝不被今日v2(20%)倒算')
  assert.equal(yestRow.tierCommission, 400)
  assert.equal(yestRow.fixedCommission, 1000)
  assert.equal(yestRow.totalCommission, 1400)
})

test('8) L3 回归：Helium P0-1 在桌单 prepayPending 防虚增 + Carbon P1-1 混合整杯退与半杯补偿退 + Helium P1-2 签单回款后反结账不消失', async () => {
  // (a) Helium P0-1 / Carbon P1-2：在桌未结单混有 prepayPending=true 未付批次（¥500），绝不把未付金额错摊给服务员 w9（只点了 ¥100）
  const o9 = await openAndPlace(w9, [{ productId: p100, quantity: 1 }])
  // 模拟客人扫码先付未付款批次：新增一批次 prepay_pending=1 并像 BarOrderService:1989 一样累加 order.total_amount
  ok(await post(w9, '/bar/order/place', { orderId: o9.oid, items: [{ productId: p100, quantity: 5 }], requestId: rid() }), '模拟第2批次500元')
  await sql(`UPDATE bar_order_batch SET prepay_pending = 1, self_order = 1 WHERE order_id = ${o9.oid} AND id = (SELECT max_id FROM (SELECT MAX(id) AS max_id FROM bar_order_batch WHERE order_id = ${o9.oid}) tmp)`)
  const rw9 = await waiterRow(A, w9.userId)
  assert.equal(rw9.amount, 10000, 'Helium P0-1：未付prepayPending批次金额严禁错摊给在桌服务员')
  assert.equal(rw9.commissionableAmount, 10000)
  assert.equal(rw9.matchedTierRateBp, 300, '按真实¥100命中档1(3%)，绝不虚高跳到¥600档3(8%)')

  // (b) Carbon P1-1：2 瓶 pFixed(¥100×2=¥200, 固定¥15/瓶=¥30) 结清 -> 第1笔按杯全退1瓶(¥100) + 第2笔按杯部分补偿退第2瓶(¥90，剩¥10)
  // 净实收 ¥10 (1000分)，固定提成应按净额比 roundDiv(3000 * 1000, 20000) = 150 分（绝非 1500 分！）
  const o10 = await openAndPlace(w10, [{ productId: pFixed, quantity: 2 }])
  const s10 = await settleCash(o10.oid)
  const ord10 = ok(await get(cashier, '/bar/order/get', { id: o10.oid }), '取o10明细')
  const fixedItem10 = ord10.batches.flatMap((b) => b.items).find((it) => it.productId === pFixed)
  ok(await post(cashier, '/bar/pay/refund', {
    paymentId: s10.payId, amount: 10000, reason: '退第1瓶',
    lines: [{ itemId: fixedItem10.id, quantity: 1 }], requestId: rid(),
  }), '按杯全退第1瓶')
  ok(await post(cashier, '/bar/pay/refund', {
    paymentId: s10.payId, amount: 9000, reason: '第2瓶瑕疵补偿90',
    lines: [{ itemId: fixedItem10.id, quantity: 1 }], requestId: rid(),
  }), '按杯部分补偿退第2瓶90元')
  const rw10 = await waiterRow(A, w10.userId)
  assert.equal(rw10.commissionableAmount, 1000)
  assert.equal(rw10.fixedCommission, 150, 'Carbon P1-1：整杯退+半杯补偿退组合按净实收等比折算固定提成=150分，杜绝多发1500分')

  // (c) Helium P1-2：签单结清 -> 现金回款 -> 反结账回在桌态（未重结），订单在服务员业绩中绝不凭空消失！
  const o11 = await openAndPlace(w11, [{ productId: p100, quantity: 2 }])
  const tab11 = ok(await post(cashier, '/bar/pay/credit-sign', { orderId: o11.oid, creditStaffUserId: cashier.userId, requestId: rid() }), '签单200')
  assert.equal(await waiterRow(A, w11.userId), null, '签单未回款不计入')
  const list11 = ok(await get(cashier, '/bar/pay/credit-list'), '查签单')
  const realTab11 = list11.find((x) => x.orderId === o11.oid)?.id ?? tab11
  ok(await post(cashier, '/bar/pay/credit-repay', { id: realTab11, method: CASH, requestId: rid() }), '签单回款')
  assert.equal((await waiterRow(A, w11.userId)).commissionableAmount, 20000, '回款后计入20000')
  ok(await post(A, '/bar/order/reopen', { orderId: o11.oid }), '回款后店主反结账')
  const rw11Reopen = await waiterRow(A, w11.userId)
  assert.ok(rw11Reopen, 'Helium P1-2：签单回款后反结账回在桌态，订单绝不凭空消失')
  assert.equal(rw11Reopen.commissionableAmount, 20000, '反结账回到在桌态仍准确统计20000')
})
