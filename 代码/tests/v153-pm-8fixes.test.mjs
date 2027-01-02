// v1.5.3 PM 8 项修复与升级 E2E 回归测试：
// #1a 未开付款后自动清台时，签单与团购/代金券验券（单桌+拼台）均不自动清台
// #1b 已结未回款签单复台保持「已结签单」（STATUS_PAID + credit_amount>0），支持显式撤签、加单续开（-复N不停用）与一键清台
// #2 勾选未结订单（prepayPending）商品可选择赠送（整批转出 / 部分商品拆批出票 / 单行部分数量拆行幂等 / 超额赠审批 / 已取消仍拦截）
// #3 会员按比例扣余额（deductMode=3）默认本金向上进位到整元，并严格钳位至 [minPrincipal, maxPrincipal]
// #4 订单 1 代金券结账、订单 2 微信结账（含按品标已付与整单付两条路径），各批次独立展示各自结算方式，0 串台
// #5 会员充值撤销：同卡只要持有足够未用未过期同款券即可撤销（原笔不足时替代扣回），扣减赠金与相应券；不足时仍拦截；三阶段通道撤充解冻/终结正常
// #6 优惠汇总表：充值赠送券（模板+旧方案）与在桌未结清代金券实时体现且 0 双算；推进营业日后仍精确按 biz_date / used_biz_date 对齐
// #7 复台桌台若无新增订单，在一键清台（clear-board / clear-batch）中可一键清掉并停用 -复N 临时桌；有新增订单则拦截
// #8 商品状况（goods-sales output 态 + dashboard-cards outputStatus）出品数量后返回商品主单位 unitName
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, enableCreditSign, setModules, sql, rid } from './lib.mjs'

const WX = 1, CASH = 3, MEMBER = 5
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what, code) => {
  if (code != null) assert.equal(r.code, code, `${what}期望错误码 ${code}，实得 ${r.code} ${r.msg}`)
  else assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`)
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, B
let ownerAId, creditStaff, limitedWaiter
let catA, pBeer, pWhisky, pCup, pCombo, gSetId, gVoucherId
const tablesA = []
let tableB1

const nextTable = () => {
  const t = tablesA.shift()
  assert.ok(t, 'A 店测试桌台不够用')
  return t
}

async function openTable(who, tbl) {
  return ok(await post(who, '/bar/order/open', { tableId: tbl.id, guests: 2, requestId: rid('op') }), `开台 ${tbl.no}`)
}

async function createVoucherTpl(faceValue, name, maxPerTable = 5) {
  return ok(await post(A, '/bar/member/coupon-template-save', {
    name, couponType: 2, totalStock: 200, faceValue,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 0, thresholdAmount: 0, maxPerTable,
    allowCashier: true, allowWaiter: true, allowScan: true, enabled: true,
  }), `建代金券模板 ${name}`)
}

async function createProductCouponTpl(productId, name) {
  return ok(await post(A, '/bar/member/coupon-template-save', {
    name, couponType: 1, totalStock: 200, productId, quantity: 1,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    maxPerTable: 5, allowCashier: true, allowWaiter: true, allowScan: true, enabled: true,
  }), `建商品券模板 ${name}`)
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'v153Pm8Fixes')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'perf', 'promo'], true)
  await setModules(ctx.root, B, ['member'], true)

  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: 'v153测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 30,
  }), '调A店账号上限')

  ownerAId = ok(await get(A, '/bar/staff/list'), 'A员工列表').find((u) => u.owner).userId

  const areaA = ok(await post(A, '/bar/area/create', { name: '大厅' }), 'A建区域')
  const idsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'P', start: 1, count: 50, seats: 4 }), 'A建桌台')
  const rowsA = ok(await get(A, '/bar/table/list'), 'A查桌台')
  for (const id of idsA) {
    const r = rowsA.find((x) => x.id === id)
    tablesA.push({ id, no: r.no || r.tableNo })
  }
  const areaB = ok(await post(B, '/bar/area/create', { name: 'B区' }), 'B建区域')
  const idsB = ok(await post(B, '/bar/table/batch-create', { areaId: areaB, prefix: 'B', start: 1, count: 2, seats: 4 }), 'B建桌台')
  tableB1 = { id: idsB[0], no: 'B1' }

  catA = ok(await post(A, '/bar/category/create', { name: '精酿与洋酒' }), '建分类')
  // 商品 A：主单位「瓶」+ 副规格「打」(unitRatio=12)
  pBeer = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '科罗娜精酿', price: 5000, unitName: '瓶',
    skus: [
      { name: '单瓶', unitName: '瓶', price: 5000, isDefault: true, unitRatio: 1, sellable: true },
      { name: '一打', unitName: '打', price: 50000, isDefault: false, unitRatio: 12, sellable: true },
    ],
  }), '建多规格瓶装酒')
  pWhisky = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '百龄坛12年', price: 8000, unitName: '支',
  }), '建支装酒')
  pCup = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '莫吉托特调', price: 6000, unitName: '杯',
  }), '建杯装酒')
  // 团购套餐与团购代金券
  gSetId = ok(await post(A, '/bar/groupon/create', {
    name: '双人畅饮团购套', platform: 1, type: 1, price: 9800,
    contents: [{ qty: 2, productIds: [pBeer] }],
  }), '建团购套餐')
  gVoucherId = ok(await post(A, '/bar/groupon/create', {
    name: '50抵100团购券', platform: 1, type: 2, price: 5000, face: 10000,
  }), '建团购代金券')

  creditStaff = await addStaff(A, '挂账主管老王', { canCash: true, canRefund: true })
  await enableCreditSign(A, creditStaff, 500000)
  limitedWaiter = await addStaff(A, '小赠额服务员', { canCash: true, canGift: true, giftCap: 5000 })

  // 默认关闭付款后自动清台
  ok(await post(A, '/bar/shop/auto-clear-save', { autoClearAfterPay: false }), '确保默认关闭自动清台')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('1) #1a 未开自动清台时，签单与验券（单桌+拼台）均不自动清台；开启时才自动清台', async () => {
  // 1a. 单桌签单（不传 clearTable 与传 clearTable=false）均不自动清台
  const t1 = nextTable()
  const o1 = await openTable(A, t1)
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), '点1瓶')
  ok(await post(A, '/bar/pay/credit-sign', {
    orderId: o1, creditStaffUserId: creditStaff.id, requestId: rid(),
  }), '未传clearTable签单（应读门店autoClearAfterPay=false）')
  assert.notEqual(sql(`select ifnull(open_key,'NULL') from bar_order where id = ${Number(o1)}`)[0], 'NULL', '单桌签单未开自动清台必须留桌')
  assert.equal(sql(`select status from bar_order where id = ${Number(o1)}`)[0], '1', '签单后为 STATUS_PAID')
  ok(await post(A, '/bar/order/clear', { orderId: o1 }), '手动清台收尾')

  // 1b. 拼台（主单 + 拼1）签单 clearTable=false：子单签单不自动离桌、主单签单也不自动离桌
  const t2 = nextTable()
  const o2Main = await openTable(A, t2)
  const o2Sub = ok(await post(A, '/bar/order/sub-open', { id: o2Main, guests: 2 }), '开拼1')
  ok(await post(A, '/bar/order/place', { orderId: o2Main, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), '主单点酒')
  ok(await post(A, '/bar/order/place', { orderId: o2Sub, items: [{ productId: pWhisky, quantity: 1 }], requestId: rid() }), '拼1点酒')
  ok(await post(A, '/bar/pay/credit-sign', {
    orderId: o2Sub, creditStaffUserId: creditStaff.id, clearTable: false, requestId: rid(),
  }), '拼1签单clearTable=false')
  assert.notEqual(sql(`select ifnull(open_key,'NULL') from bar_order where id = ${Number(o2Sub)}`)[0], 'NULL', '拼1签单关自动清台绝不可自动离桌')
  ok(await post(A, '/bar/pay/credit-sign', {
    orderId: o2Main, creditStaffUserId: creditStaff.id, clearTable: false, requestId: rid(),
  }), '主单签单clearTable=false')
  assert.notEqual(sql(`select ifnull(open_key,'NULL') from bar_order where id = ${Number(o2Main)}`)[0], 'NULL', '主单签单关自动清台绝不可自动离桌')
  ok(await post(A, '/bar/order/clear-batch', { tableIds: [t2.id] }), '一键清台收尾拼台')

  // 1c. 单桌与拼台团购套餐验券（clearTable=false / 不传）：均不自动清台
  const t3 = nextTable()
  const o3Main = await openTable(A, t3)
  const o3Sub = ok(await post(A, '/bar/order/sub-open', { id: o3Main, guests: 2 }), '开拼1验团购')
  ok(await post(A, '/bar/order/place', { orderId: o3Main, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), '主单留座')
  ok(await post(A, '/bar/order/place', { orderId: o3Sub, items: [{ grouponId: gSetId, quantity: 1 }], requestId: rid() }), '拼1点团购套')
  const gItem = ok(await get(A, '/bar/order/get', { id: o3Sub }), '查拼1团购行').batches[0].items.find((x) => x.kind === 1)
  ok(await post(A, '/bar/pay/groupon', {
    orderId: o3Sub, type: 1, itemId: gItem.id, count: 1, clearTable: false, requestId: rid(),
  }), '拼1团购套餐验券clearTable=false')
  assert.notEqual(sql(`select ifnull(open_key,'NULL') from bar_order where id = ${Number(o3Sub)}`)[0], 'NULL', '拼1团购验券关自动清台绝不可自动离桌')
  ok(await post(A, '/bar/pay/pay', { orderId: o3Main, method: CASH, amount: 5000, clearTable: false, requestId: rid() }), '主单结清')
  ok(await post(A, '/bar/order/clear-batch', { tableIds: [t3.id] }), '清台收尾')

  // 1d. 开启 autoClearAfterPay=true 后：v1.7.0 #6 挂账永不自动清台（仍留桌），团购验券自动清台
  ok(await post(A, '/bar/shop/auto-clear-save', { autoClearAfterPay: true }), '开启自动清台')
  try {
    const t4 = nextTable()
    const o4 = await openTable(A, t4)
    ok(await post(A, '/bar/order/place', { orderId: o4, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), '点1瓶')
    ok(await post(A, '/bar/pay/credit-sign', {
      orderId: o4, creditStaffUserId: creditStaff.id, requestId: rid(),
    }), '开启自动清台后挂账仍强制留桌不清台')
    assert.notEqual(sql(`select ifnull(open_key,'NULL') from bar_order where id = ${Number(o4)}`)[0], 'NULL', 'v1.7.0 #6: 开启自动清台时挂账也必须永不自动离桌')
    ok(await post(A, '/bar/order/clear', { orderId: o4 }), '手动清台挂账桌')
    assert.equal(sql(`select ifnull(open_key,'NULL') from bar_order where id = ${Number(o4)}`)[0], 'NULL', '手动清台后正常离桌')
  } finally {
    ok(await post(A, '/bar/shop/auto-clear-save', { autoClearAfterPay: false }), '恢复关闭自动清台')
  }
})

test('2) #1b 复台后签单订单保持「已结签单」；支持显式撤签、临时桌加单不断桌、一键清台', async () => {
  const t = nextTable()
  const o1 = await openTable(A, t)
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: pWhisky, quantity: 1 }], requestId: rid() }), '点1支80')
  const tabId = ok(await post(A, '/bar/pay/credit-sign', {
    orderId: o1, creditStaffUserId: creditStaff.id, clearTable: false, requestId: rid(),
  }), '挂账80')
  ok(await post(A, '/bar/order/clear', { orderId: o1 }), '手动清台挂账桌以便后续测复台')

  // 原桌被新客占用 -> 复台至 -复1
  const occ = await openTable(A, t)
  const ro = ok(await post(A, '/bar/order/reopen-table', { orderId: o1, tableId: t.id }), '签单复台至-复1')
  assert.equal(ro.spawnedTemp, true)
  assert.ok(ro.tableNo.endsWith('-复1'))
  const det = ok(await get(A, '/bar/order/get', { id: o1 }), '查复台后签单详情')
  const pi = ok(await get(A, '/bar/pay/info', { orderId: o1 }), '查复台后payInfo')
  assert.equal(det.status, 1, '复台后签单必须保持 STATUS_PAID（已结签单），绝不可变后结 STATUS_OPEN')
  assert.equal(pi.credit, 8000, '复台后保留 creditAmount=8000')
  assert.equal(det.batches[0].settledMark, true, '批次保持 settledMark=true')
  assert.equal(sql(`select status from bar_credit_tab where id = ${Number(tabId)}`)[0], '0', '签单账本保持 STATUS_UNPAID')

  // 在 -复1 上继续加单 -> takeOver 必须保持 -复1 临时桌为 ENABLED，旧签单离桌、新单接管
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), '复台签单上加新酒')
  const tblStatus = sql(`select status from bar_table where id = ${Number(ro.tableId)}`)[0]
  assert.equal(tblStatus, '0', 'takeOver 续点新单时，-复1 临时桌绝不可被提前停用')
  const nextOid = Number(sql(`select next_order_id from bar_order where id = ${Number(o1)}`)[0])
  assert.ok(nextOid > 0, '旧签单应记录 next_order_id')
  assert.notEqual(sql(`select ifnull(open_key,'NULL') from bar_order where id = ${nextOid}`)[0], 'NULL', '新续单占在 -复1 上')
  ok(await post(A, '/bar/pay/pay', { orderId: nextOid, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '结清新续单')
  assert.equal(sql(`select status from bar_table where id = ${Number(ro.tableId)}`)[0], '1', '新续单清台后 -复1 临时桌自动停用')

  // 再次复台原签单 -> 不加单 -> 可在一键清台一键清掉！
  const ro2 = ok(await post(A, '/bar/order/reopen-table', { orderId: o1, tableId: t.id }), '再次复台签单')
  const board = ok(await get(A, '/bar/order/clear-board'), '查待清台')
  assert.ok(board.clearable.some((x) => x.tableId === ro2.tableId), '无新单的复台签单桌应出现在可清台')
  const cb = ok(await post(A, '/bar/order/clear-batch', { tableIds: [ro2.tableId] }), '一键清台清掉复台签单')
  assert.equal(cb.clearedTables, 1)
  assert.equal(sql(`select status from bar_table where id = ${Number(ro2.tableId)}`)[0], '1', '一键清台后 -复1 临时桌自动停用')

  ok(await post(A, '/bar/order/cancel', { id: occ }), '撤占位空台')
})

test('3) #2 勾选未结订单（prepayPending）商品可赠送：整批转出 / 拆批出票 / 单行部分拆行 / 超额赠审批', async () => {
  // 3a. 单品未结批次整批赠送 -> 原批次直接转 prepayPending=false, made=true, held=false
  const t1 = nextTable()
  const o1 = await openTable(A, t1)
  ok(await post(A, '/bar/order/place', {
    orderId: o1, items: [{ productId: pBeer, quantity: 1 }], prepay: true, requestId: rid(),
  }), '先付未结下1瓶')
  let d1 = ok(await get(A, '/bar/order/get', { id: o1 }), '查未结批次')
  assert.equal(d1.batches[0].prepayPending, true)
  const item1 = d1.batches[0].items[0]
  ok(await post(A, '/bar/order/gift-items', { itemIds: [item1.id], reason: '老板赠饮', requestId: rid() }), '勾选未结商品赠送')
  d1 = ok(await get(A, '/bar/order/get', { id: o1 }), '赠送后查单')
  assert.equal(d1.batches.length, 1, '全批赠光直接原位转出不裂批')
  assert.equal(d1.batches[0].prepayPending, false, 'prepayPending 应转 false')
  assert.equal(d1.batches[0].made, true, '应立即标记已出品 made=true')
  assert.equal(d1.batches[0].items[0].held, false, '应立即解除挂起 held=false')
  assert.equal(d1.batches[0].items[0].giftQuantity, 1)
  assert.equal(d1.batches[0].items[0].amount, 0)
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId: o1 }), '查payInfo').total, 0)
  ok(await post(A, '/bar/order/clear', { orderId: o1 }), '纯赠品0元桌清台')

  // 3b. 多品未结批次 [啤酒, 威士忌] 仅勾选啤酒赠送 -> 啤酒拆入独立 made=true 批次，威士忌保留在原 prepayPending=true 批次
  const t2 = nextTable()
  const o2 = await openTable(A, t2)
  ok(await post(A, '/bar/order/place', {
    orderId: o2, items: [{ productId: pBeer, quantity: 1 }, { productId: pWhisky, quantity: 1 }], prepay: true, requestId: rid(),
  }), '先付未结下2品')
  let d2 = ok(await get(A, '/bar/order/get', { id: o2 }), '查2品未结批次')
  const beerItem = d2.batches[0].items.find((x) => x.productId === pBeer)
  const whiskyItem = d2.batches[0].items.find((x) => x.productId === pWhisky)
  ok(await post(A, '/bar/order/gift-items', { itemIds: [beerItem.id], reason: '仅赠啤酒', requestId: rid() }), '仅勾选啤酒赠送')
  d2 = ok(await get(A, '/bar/order/get', { id: o2 }), '拆批后查单')
  assert.equal(d2.batches.length, 2, '应拆出独立赠饮批次')
  const origB = d2.batches.find((b) => b.id === d2.batches[0].id)
  const giftB = d2.batches.find((b) => b.id !== origB.id)
  assert.equal(origB.prepayPending, true, '原批次剩余威士忌保持 prepayPending=true')
  assert.equal(origB.made, false, '原批次保持未出品')
  assert.equal(origB.items.length, 1)
  assert.equal(origB.items[0].id, whiskyItem.id)
  assert.equal(origB.items[0].held, true, '未付威士忌保持挂起')
  assert.equal(giftB.prepayPending, false, '拆出赠饮批次 prepayPending=false')
  assert.equal(giftB.made, true, '拆出赠饮批次立即 made=true')
  assert.equal(giftB.items.length, 1)
  assert.equal(giftB.items[0].id, beerItem.id)
  assert.equal(giftB.items[0].held, false, '被赠啤酒立即解除挂起')
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId: o2 }), '查payInfo2').total, 8000, '订单应付仅剩威士忌 8000')
  ok(await post(A, '/bar/pay/pay', { orderId: o2, method: CASH, amount: 8000, clearTable: true, requestId: rid() }), '付清剩余威士忌清台')

  // 3c. 单行部分数量赠送（3杯赠1杯）+ 同 requestId 幂等重放
  const t3 = nextTable()
  const o3 = await openTable(A, t3)
  ok(await post(A, '/bar/order/place', {
    orderId: o3, items: [{ productId: pCup, quantity: 3 }], prepay: true, requestId: rid(),
  }), '先付未结下3杯莫吉托')
  let d3 = ok(await get(A, '/bar/order/get', { id: o3 }), '查3杯未结单')
  const cupItem = d3.batches[0].items[0]
  const partRid = rid('partgift')
  ok(await post(A, '/bar/order/gift-item', { itemId: cupItem.id, quantity: 1, reason: '试喝1杯', requestId: partRid }), '单行部分赠1杯')
  // 同 requestId 幂等重放不重复赠送
  ok(await post(A, '/bar/order/gift-item', { itemId: cupItem.id, quantity: 1, reason: '试喝1杯', requestId: partRid }), '同requestId幂等重试')
  d3 = ok(await get(A, '/bar/order/get', { id: o3 }), '部分拆行后查单')
  assert.equal(d3.batches.length, 2, '部分改赠应拆为 2 批（2杯未付 + 1杯已出品赠饮）')
  assert.equal(ok(await get(A, '/bar/pay/info', { orderId: o3 }), '查payInfo3').total, 12000, '剩余2杯应付 12000')
  ok(await post(A, '/bar/pay/pay', { orderId: o3, method: CASH, amount: 12000, clearTable: true, requestId: rid() }), '结清收尾')

  // 3d. 未结商品超额赠送审批（员工限额 50，赠 80 威士忌走审批通过后立刻释放出品）
  const t4 = nextTable()
  const o4 = await openTable(A, t4)
  ok(await post(A, '/bar/order/place', {
    orderId: o4, items: [{ productId: pWhisky, quantity: 1 }], prepay: true, requestId: rid(),
  }), '先付未结下80威士忌')
  const wItem4 = ok(await get(A, '/bar/order/get', { id: o4 }), '查单').batches[0].items[0]
  fail(await post(limitedWaiter, '/bar/order/gift-items', { itemIds: [wItem4.id], reason: '超额赠', requestId: rid() }), '超额直接赠应拦截')
  const ogReq = ok(await post(limitedWaiter, '/bar/approval/over-gift-submit', {
    orderId: o4, itemIds: [wItem4.id], reason: '老客申请超额赠',
  }), '未结商品提交超额赠送审批')
  ok(await post(A, '/bar/approval/review', { requestId: ogReq.requestId, approve: true, note: '批准' }), '店主批准未结商品超额赠')
  const d4 = ok(await get(A, '/bar/order/get', { id: o4 }), '审批通过后查单')
  assert.equal(d4.batches[0].prepayPending, false)
  assert.equal(d4.batches[0].made, true)
  assert.equal(d4.batches[0].items[0].giftQuantity, 1)
  ok(await post(A, '/bar/order/clear', { orderId: o4 }), '清台收尾')
})

test('4) #3 会员按比例扣余额默认向上进位到整元（含整元不变、上限钳位与手填覆盖）', async () => {
  // 配置等级 V1 为 deductMode=3（按比例）
  ok(await post(A, '/bar/member/levels-save', {
    levels: [
      { levelCode: 'V0', name: '普通会员', sort: 0, upgradeMode: 0, upgradeThreshold: 0, priceType: 0, discountRate: 100, deductMode: 1, enabled: true },
      { levelCode: 'V1', name: '按比例等级', sort: 1, upgradeMode: 0, upgradeThreshold: 100000, priceType: 0, discountRate: 100, deductMode: 3, enabled: true },
    ],
  }), '将V1设为按比例扣款(deductMode=3)')

  // 会员卡 1：本金 10000（100元）、赠金 20000（200元），比例 1:2
  const phone1 = '13800153001'
  ok(await post(A, '/bar/member/topup', { phone: phone1, name: '比例测试王', principal: 10000, gift: 20000, payMethod: WX, requestId: rid() }), '充值100送200')
  const card1 = ok(await get(A, '/bar/member/find', { phone: phone1 }), '查卡1')
  ok(await post(A, '/bar/member/card-update', { cardId: card1.id, levelCode: 'V1' }), '设为比例等级')

  const t = nextTable()
  const oid = await openTable(A, t)
  // 下 2 瓶 50 = 100 元（10000 分）：idealP = 3333.33 -> 进位整元 3400 分，赠金 6600 分
  ok(await post(A, '/bar/order/place', { orderId: oid, items: [{ productId: pBeer, quantity: 2 }], requestId: rid() }), '点100元')
  const pv100 = ok(await get(A, '/bar/member/pay-preview', { orderId: oid, cardId: card1.id }), '试算100元')
  assert.equal(pv100.deductMode, 3)
  assert.equal(pv100.defaultFromPrincipal, 3400, '100元按1:2比例 ideal=33.33元，默认须进位到整元 3400 分')
  assert.equal(pv100.defaultFromGift, 6600, '对应赠金 6600 分')

  // 部分金额 5000 分（50元）：idealP = 1666.67 -> 进位整元 1700 分，赠金 3300 分
  const pv50 = ok(await get(A, '/bar/member/pay-preview', { orderId: oid, cardId: card1.id, amount: 5000 }), '试算50元')
  assert.equal(pv50.defaultFromPrincipal, 1700)
  assert.equal(pv50.defaultFromGift, 3300)

  // 整元刚好整除：9000 分（90元），idealP = 3000 -> 仍为 3000 分（不额外多进1元）
  const pv90 = ok(await get(A, '/bar/member/pay-preview', { orderId: oid, cardId: card1.id, amount: 9000 }), '试算90元整除')
  assert.equal(pv90.defaultFromPrincipal, 3000)
  assert.equal(pv90.defaultFromGift, 6000)

  // 实际扣款不传手填拆扣 -> 落地实扣 3400 本金 + 6600 赠金
  ok(await post(A, '/bar/member/pay', { orderId: oid, cardId: card1.id, amount: 10000, clearTable: true, requestId: rid() }), '实际按默认拆扣付款')
  const card1After = ok(await get(A, '/bar/member/find', { phone: phone1 }), '扣后查卡1')
  assert.equal(card1After.principalBalance, 10000 - 3400)
  assert.equal(card1After.giftBalance, 20000 - 6600)

  // 钳位校验：本金 1050 分（10.50元）、赠金 2000 分（20元），消费 3000 分（30元）-> idealP=1033 -> ceil=1100，但 pMax=1050 -> 钳位到 1050
  const phone2 = '13800153002'
  ok(await post(A, '/bar/member/topup', { phone: phone2, name: '钳位测试李', principal: 1050, gift: 2000, payMethod: WX, requestId: rid() }), '充10.5送20')
  const card2 = ok(await get(A, '/bar/member/find', { phone: phone2 }), '查卡2')
  ok(await post(A, '/bar/member/card-update', { cardId: card2.id, levelCode: 'V1' }), '卡2设比例等级')
  const t2 = nextTable()
  const o2 = await openTable(A, t2)
  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), '点50元')
  const pvClamp = ok(await get(A, '/bar/member/pay-preview', { orderId: o2, cardId: card2.id, amount: 3000 }), '试算上限钳位')
  assert.equal(pvClamp.defaultFromPrincipal, 1050, '进位超本金余额时须钳位至 pMax=1050')
  assert.equal(pvClamp.defaultFromGift, 1950)
  ok(await post(A, '/bar/pay/pay', { orderId: o2, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '收尾')
})

test('5) #4 订单1用代金券结账、订单2用微信结账，各订单分别展示各自结算方式（payItems 与 wholePay 双路径）', async () => {
  const tpl50 = await createVoucherTpl(5000, '50元直抵代金券')
  const phone = '13800153005'
  ok(await post(A, '/bar/member/topup', { phone, name: '分批验券客', principal: 10000, gift: 0, payMethod: WX, requestId: rid() }), '建卡')
  const card = ok(await get(A, '/bar/member/find', { phone }), '查卡')
  ok(await post(A, '/bar/member/coupon-issue', {
    cardId: card.id, items: [{ templateId: tpl50, quantity: 3 }], reason: '测试发券', requestId: rid(),
  }), '发3张50代金券')
  const issued = ok(await get(A, '/bar/member/coupons', { phone }), '查刚发3张50代金券')
  assert.equal(issued.length, 3)

  // 路径 A：订单1代金券抵清留桌 + 订单2按品微信结账（payItems）
  const tA = nextTable()
  const oA = await openTable(A, tA)
  ok(await post(A, '/bar/order/place', { orderId: oA, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), '订单1点50啤酒')
  const vResA = ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: oA, codes: [issued[0].code], confirmOverflow: false,
  }), '订单1核销50元代金券')
  assert.equal(vResA.keptOpenSettled, true)
  ok(await post(A, '/bar/order/place', { orderId: oA, items: [{ productId: pWhisky, quantity: 1 }], requestId: rid() }), '订单2点80威士忌')
  let detA = ok(await get(A, '/bar/order/get', { id: oA }), '查2批次单')
  const batch1A = detA.batches[0]
  const batch2A = detA.batches[1]
  const wxPayItemId = ok(await post(A, '/bar/pay/pay-items', {
    orderId: oA, method: WX, itemIds: [batch2A.items[0].id], requestId: rid(),
  }), '订单2按品微信付')
  ok(await post(A, '/bar/pay/fake-confirm', { id: wxPayItemId, method: WX }), '确认微信到账')
  detA = ok(await get(A, '/bar/order/get', { id: oA }), '路径A结后查单')
  const b1A = detA.batches.find((b) => b.id === batch1A.id)
  const b2A = detA.batches.find((b) => b.id === batch2A.id)
  assert.equal(b1A.paidMethodSummary, '代金券', `路径A订单1应仅显「代金券」，实得 ${b1A.paidMethodSummary}`)
  assert.equal(b2A.paidMethodSummary, '微信支付', `路径A订单2应仅显「微信支付」，实得 ${b2A.paidMethodSummary}`)
  assert.ok(!b2A.payDetails.some((d) => d.voucher), '路径A订单2 payDetails 不得混入订单1代金券')
  ok(await post(A, '/bar/order/clear', { orderId: oA }), '清台收尾A')

  // 路径 B：订单1代金券抵清留桌 + 订单2整单微信付（wholePay，markItems=null，关单 STATUS_PAID）
  const tB = nextTable()
  const oB = await openTable(A, tB)
  ok(await post(A, '/bar/order/place', { orderId: oB, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), '订单1点50')
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: oB, codes: [issued[1].code], confirmOverflow: false,
  }), '订单1代金券抵清')
  ok(await post(A, '/bar/order/place', { orderId: oB, items: [{ productId: pWhisky, quantity: 1 }], requestId: rid() }), '订单2点80')
  const wxWholeId = ok(await post(A, '/bar/pay/pay', {
    orderId: oB, method: WX, amount: 8000, clearTable: false, requestId: rid(),
  }), '订单2整单微信付80')
  ok(await post(A, '/bar/pay/fake-confirm', { id: wxWholeId, method: WX }), '确认整单微信到账')
  const detB = ok(await get(A, '/bar/order/get', { id: oB }), '路径B结后查单')
  assert.equal(detB.status, 1)
  assert.equal(detB.batches[0].paidMethodSummary, '代金券', `路径B订单1应仅显「代金券」，实得 ${detB.batches[0].paidMethodSummary}`)
  assert.equal(detB.batches[1].paidMethodSummary, '微信支付', `路径B订单2应仅显「微信支付」，实得 ${detB.batches[1].paidMethodSummary}`)
  assert.ok(!detB.batches[0].payDetails.some((d) => d.label && d.label.includes('微信')), '路径B订单1不得混入订单2微信')
  assert.ok(!detB.batches[1].payDetails.some((d) => d.voucher), '路径B订单2不得混入订单1代金券')
  ok(await post(A, '/bar/order/clear', { orderId: oB }), '清台收尾B')

  // 路径 C：同一批次部分代金券(50) + 微信(30) 混合结 -> 仍正确显示「代金券+微信支付」
  const tC = nextTable()
  const oC = await openTable(A, tC)
  ok(await post(A, '/bar/order/place', { orderId: oC, items: [{ productId: pWhisky, quantity: 1 }], requestId: rid() }), '单批80威士忌')
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: oC, codes: [issued[2].code], confirmOverflow: false,
  }), '核销50代金券')
  const wxPartId = ok(await post(A, '/bar/pay/pay', {
    orderId: oC, method: WX, amount: 3000, clearTable: false, requestId: rid(),
  }), '微信补余款30')
  ok(await post(A, '/bar/pay/fake-confirm', { id: wxPartId, method: WX }), '确认补款30')
  const detC = ok(await get(A, '/bar/order/get', { id: oC }), '路径C查单')
  assert.equal(detC.batches[0].paidMethodSummary, '代金券+微信支付', '同批混合付须保持「代金券+微信支付」')
  ok(await post(A, '/bar/order/clear', { orderId: oC }), '清台收尾C')
})

test('6) #5 会员充值撤销：同卡只要持有足够未用同款券即可撤销并扣回赠金与券；券不足仍拦截', async () => {
  const tplProd = await createProductCouponTpl(pBeer, '充值赠科罗娜券')
  // 保存充值方案：充 10000 送 2000 + 2 张商品券；以及充 5000 送 1000 + 1 张同款商品券
  ok(await post(A, '/bar/member/plans-save', {
    plans: [
      {
        name: '充100送20+2券', presetType: 1, principal: 10000, gift: 2000,
        giftTemplates: [{ templateId: tplProd, quantity: 2 }],
      },
      {
        name: '充50送10+1券', presetType: 1, principal: 5000, gift: 1000,
        giftTemplates: [{ templateId: tplProd, quantity: 1 }],
      },
    ],
  }), '保存带同款赠券的2档充值方案')
  const plans = ok(await get(A, '/bar/member/plans'), '查充值方案')
  const plan2 = plans.find((p) => p.principal === 10000)
  const plan1 = plans.find((p) => p.principal === 5000)

  const phone = '13800153006'
  const txn1 = ok(await post(A, '/bar/member/topup', {
    phone, name: '替代券撤充客', principal: 10000, gift: 2000, payMethod: CASH, presetId: plan2.id, requestId: rid(),
  }), '第一笔充值(发2券)')
  const txn2 = ok(await post(A, '/bar/member/topup', {
    phone, name: '替代券撤充客', principal: 5000, gift: 1000, payMethod: CASH, presetId: plan1.id, requestId: rid(),
  }), '第二笔充值(发1券)')

  let coupons = ok(await get(A, '/bar/member/coupons', { phone }), '查3张可用券')
  assert.equal(coupons.length, 3)
  const fromTxn1 = coupons.filter((c) => c.topupTxnId === txn1)
  assert.equal(fromTxn1.length, 2)

  // 核销来自 txn1 的第 1 张券（此时卡里还有 2 张未用同款券：1 张来自 txn1，1 张来自 txn2）
  const t = nextTable()
  const oid = await openTable(A, t)
  ok(await post(A, '/bar/order/groupon-scan-verify', {
    orderId: oid, code: fromTxn1[0].code, requestId: rid(),
  }), '核销txn1的第1张券')

  // 撤销 txn1（需扣回本金10000、赠金2000、2张同款券）-> 应成功！扣回原笔剩下1张 + 同卡替代1张
  ok(await post(A, '/bar/member/topup-undo', { txnId: txn1, reason: '客户退充', requestId: rid() }), '同卡有足够未用券时撤销txn1应成功')
  const cardAfter = ok(await get(A, '/bar/member/find', { phone }), '撤后查卡')
  assert.equal(cardAfter.principalBalance, 5000, '本金减 10000 剩 5000')
  assert.equal(cardAfter.giftBalance, 1000, '赠金减 2000 剩 1000')
  const leftUnused = ok(await get(A, '/bar/member/coupons', { phone }), '撤后查剩余可用券')
  assert.equal(leftUnused.length, 0, '2张未用券（原笔1+替代1）须全部扣回作废')
  const voidedCount = Number(sql(`select count(*) from bar_member_coupon where voided_by_undo_txn_id = ${Number(txn1)} and status = 2`)[0])
  assert.equal(voidedCount, 2, '应精确有 2 张券标记 voided_by_undo_txn_id = txn1 且 status=2')

  // 再尝试撤销 txn2（需 1 张同款券，但卡里已 0 张可用券）-> 必须拦截！
  fail(await post(A, '/bar/member/topup-undo', { txnId: txn2, reason: '二次撤充无券', requestId: rid() }), '卡里已无足够可用券时撤txn2必须拦截')

  // 过期替代券防御：把一张手工发的同模板券改成已过期，不能替代未过期券撤充 txn2
  ok(await post(A, '/bar/member/coupon-issue', {
    cardId: cardAfter.id, items: [{ templateId: tplProd, quantity: 1 }], reason: '补券测过期', requestId: rid(),
  }), '补发1张手工券')
  const manualList = ok(await get(A, '/bar/member/coupons', { phone }), '查刚补发手工券')
  assert.equal(manualList.length, 1)
  sql(`update bar_member_coupon set expire_date = '2020-01-01' where id = ${Number(manualList[0].id)}`)
  fail(await post(A, '/bar/member/topup-undo', { txnId: txn2, reason: '过期券不可替代', requestId: rid() }), '过期券绝不可作为替代券撤销充值')

  ok(await post(A, '/bar/order/clear', { orderId: oid }), '清台收尾')
})

test('7) #6 优惠汇总表完整体现充值赠送券与在桌代金券且0双算（含推进营业日与双店隔离）', async () => {
  const tplV = await createVoucherTpl(4000, '40元充值赠代金券')
  ok(await post(A, '/bar/member/plans-save', {
    plans: [{
      name: '充200赠40代金券', presetType: 1, principal: 20000, gift: 0,
      giftTemplates: [{ templateId: tplV, quantity: 2 }],
      giftCoupons: [{ productId: pCup, productName: '莫吉托特调', quantity: 1, validDays: 30 }],
    }],
  }), '保存含模板代金券+旧商品券的充值方案')
  const plan = ok(await get(A, '/bar/member/plans'), '查方案')[0]
  const phone = '13800153007'
  const rBefore = ok(await get(A, '/bar/report/discount'), '充值前查优惠汇总表')

  ok(await post(A, '/bar/member/topup', {
    phone, name: '报表赠券客', principal: 20000, gift: 0, payMethod: WX, presetId: plan.id, requestId: rid(),
  }), '充值发2代金券+1旧商品券')

  const rAfterTopup = ok(await get(A, '/bar/report/discount'), '充值后查优惠汇总表')
  assert.equal(rAfterTopup.couponIssuedCount - rBefore.couponIssuedCount, 3, '发券总数须精确 +3（2模板代金券+1旧商品券）')
  assert.equal(rAfterTopup.couponIssuedTopupCount - rBefore.couponIssuedTopupCount, 3, '充值赠券数须精确 +3（旧商品券 issue_source 补齐为 1）')
  assert.ok(rAfterTopup.issuedMembers.some((m) => m.memberName === '报表赠券客' && m.topupIssuedCount >= 3), '会员发券明细须包含该会员的 3 张充值赠券')

  // 在桌核销 1 张 40 元充值赠代金券（关自动清台保持 STATUS_OPEN），未清台前优惠汇总表 Tab 折扣就必须立即可见！
  const coupons = ok(await get(A, '/bar/member/coupons', { phone }), '查券')
  const vCode = coupons.find((c) => c.couponType === 2).code
  const t = nextTable()
  const oid = await openTable(A, t)
  ok(await post(A, '/bar/order/place', { orderId: oid, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), '点50啤酒')
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oid, codes: [vCode], confirmOverflow: false }), '核销40元充值赠代金券')

  const rOpen = ok(await get(A, '/bar/report/discount'), '未结清时查优惠汇总表')
  assert.equal(rOpen.voucherTotal - rAfterTopup.voucherTotal, 4000, '在桌未结清时 Tab 折扣实体/代金券须立即可见 +4000')
  assert.ok(rOpen.voucherItems.some((x) => x.orderId === oid && x.amount === 4000), 'voucherItems 须包含在桌核券单')
  assert.equal(rOpen.couponRedeemCount - rAfterTopup.couponRedeemCount, 1, '礼券验券张数 +1')

  // 补齐余款 10 元并结清离桌 -> voucherTotal 严格不变（0 双算！）
  ok(await post(A, '/bar/pay/pay', { orderId: oid, method: CASH, amount: 1000, clearTable: true, requestId: rid() }), '补余款10元结清')
  const rSettled = ok(await get(A, '/bar/report/discount'), '结清后再查优惠汇总表')
  assert.equal(rSettled.voucherTotal, rOpen.voucherTotal, '结清后 voucherTotal 严格不变（0 双算）')
  assert.equal(rSettled.voucherItems.filter((x) => x.orderId === oid).length, 1, '同一订单在 voucherItems 中严格仅出现 1 条')

  // 模拟营业日与自然时间跨日偏移（create_time / used_at 为今日自然时间，biz_date / used_biz_date 为前一日营业日）：须按 biz_date / used_biz_date 精确命中！
  const prevDay = sql(`select date_sub('${rSettled.today}', interval 1 day)`)[0]
  sql(`update bar_member_coupon set biz_date = '${prevDay}', used_biz_date = '${prevDay}' where code = '${vCode}'`)
  const rPrev = ok(await get(A, '/bar/report/discount', { fromDate: prevDay, toDate: prevDay }), '按跨自然日biz_date查优惠汇总表')
  assert.ok(rPrev.couponIssuedTopupCount >= 1, '自然时间不在该日窗口时，仍须按 biz_date 精确查到充值赠券')
  assert.ok(rPrev.couponRedeemCount >= 1, '自然时间不在该日窗口时，仍须按 used_biz_date 精确查到核销记录')

  // 双店租户隔离：B 店看不到 A 店的优惠汇总表赠券数据
  const rB = ok(await get(B, '/bar/report/discount', { fromDate: prevDay, toDate: prevDay }), 'B店查优惠汇总表')
  assert.equal(rB.couponIssuedCount, 0, 'B店严禁看到A店发券')
  assert.equal(rB.couponRedeemCount, 0, 'B店严禁看到A店核销')
})

test('8) #7 无新增订单的复台桌台可一键清台（有新增单拦截）+ #8 商品状况出品数量返回商品主单位', async () => {
  // #7a：普通已结单复台后无新增订单 -> clear-board 可清 + clear-batch 一键清掉且停用 -复1 + 实收不变
  const rev0 = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '复台前实收').rev
  const t1 = nextTable()
  const o1 = await openTable(A, t1)
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), '点50')
  ok(await post(A, '/bar/pay/pay', { orderId: o1, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '现金结清离桌')
  const occ1 = await openTable(A, t1)
  const ro1 = ok(await post(A, '/bar/order/reopen-table', { orderId: o1, tableId: t1.id }), '复台至-复1')
  assert.equal(ro1.spawnedTemp, true)

  let board = ok(await get(A, '/bar/order/clear-board'), '无新增单复台查待清台')
  assert.ok(board.clearable.some((x) => x.tableId === ro1.tableId), '#7 无新增单的复台桌台必须出现在可清台')
  const cb1 = ok(await post(A, '/bar/order/clear-batch', { tableIds: [ro1.tableId] }), '一键清台清掉无新单复台桌')
  assert.equal(cb1.clearedTables, 1)
  assert.equal(sql(`select status from bar_order where id = ${Number(o1)}`)[0], '1', '一键清台后重新结清 STATUS_PAID')
  assert.equal(sql(`select status from bar_table where id = ${Number(ro1.tableId)}`)[0], '1', '临时桌 -复1 自动停用')
  assert.equal(ok(await get(A, '/bar/work/pulse', { range: 'today' }), '一键清台后实收').rev, rev0 + 5000, '复台再一键清台后实收严格精准不双计')
  ok(await post(A, '/bar/order/cancel', { id: occ1 }), '撤占位空台')

  // #7b：复台后新增了订单 -> 必须在阻塞区，一键清台拦截！
  const t2 = nextTable()
  const o2 = await openTable(A, t2)
  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), '点50')
  ok(await post(A, '/bar/pay/pay', { orderId: o2, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '结清离桌')
  const ro2 = ok(await post(A, '/bar/order/reopen-table', { orderId: o2, tableId: t2.id }), '复台回原桌')
  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: pCup, quantity: 1 }], requestId: rid() }), '复台后新增1杯莫吉托')
  board = ok(await get(A, '/bar/order/clear-board'), '有新增单复台查待清台')
  assert.ok(!board.clearable.some((x) => x.tableId === ro2.tableId), '复台后新增订单不可进可清台')
  const cb2 = ok(await post(A, '/bar/order/clear-batch', { tableIds: [ro2.tableId] }), '尝试一键清台')
  assert.equal(cb2.clearedTables, 0, '复台后新增订单必须被一键清台跳过')
  ok(await post(A, '/bar/pay/pay', { orderId: o2, method: CASH, amount: 6000, clearTable: true, requestId: rid() }), '补付60收尾')

  // #8：商品状况（goods-sales output 态 + dashboard-cards outputStatus）返回商品主单位 unitName
  const beerObj = ok(await get(A, '/bar/product/get', { id: pBeer }), '查商品含SKU')
  const dozenSku = (beerObj.skus || []).find((s) => s.unitRatio === 12)
  assert.ok(dozenSku, '应存在一打(unitRatio=12)SKU')
  const gsOutBefore = ok(await get(A, '/bar/report/goods-sales', { mode: 'output' }), '下单前商品状况出品态')
  const beerBeforeQty = (gsOutBefore.items.find((x) => x.productId === pBeer) || {}).totalQty || 0
  const dashBefore = ok(await get(A, '/bar/work/dashboard-cards', { range: 'today' }), '下单前看板卡片')
  const dBeerBeforeQty = ((dashBefore.outputStatus || []).find((x) => x.productId === pBeer) || {}).outputQty || 0
  const t3 = nextTable()
  const o3 = await openTable(A, t3)
  ok(await post(A, '/bar/order/place', {
    orderId: o3,
    items: [
      { productId: pBeer, skuId: dozenSku.id, quantity: 1 }, // 1 打 = 12 瓶
      { productId: pCup, quantity: 2 },                      // 2 杯
    ],
    requestId: rid(),
  }), '点1打瓶装酒+2杯特调')
  ok(await post(A, '/bar/pay/pay', { orderId: o3, method: CASH, amount: 62000, clearTable: true, requestId: rid() }), '结清')

  const gsOut = ok(await get(A, '/bar/report/goods-sales', { mode: 'output' }), '查商品状况出品态')
  const beerRow = gsOut.items.find((x) => x.productId === pBeer)
  const cupRow = gsOut.items.find((x) => x.productId === pCup)
  const whiskyRow = gsOut.items.find((x) => x.productId === pWhisky)
  assert.ok(beerRow && beerRow.unitName === '瓶', `科罗娜主单位应为「瓶」，实得 ${beerRow && beerRow.unitName}`)
  assert.equal(beerRow.totalQty - beerBeforeQty, 12, `1打换算后商品状况出品增量须精确 +12 瓶，实得 ${beerRow.totalQty - beerBeforeQty}`)
  assert.ok(cupRow && cupRow.unitName === '杯', `莫吉托主单位应为「杯」，实得 ${cupRow && cupRow.unitName}`)
  assert.ok(whiskyRow && whiskyRow.unitName === '支', `百龄坛主单位应为「支」，实得 ${whiskyRow && whiskyRow.unitName}`)

  const dash = ok(await get(A, '/bar/work/dashboard-cards', { range: 'today' }), '查看板卡片')
  const dBeer = (dash.outputStatus || []).find((x) => x.productId === pBeer)
  const dCup = (dash.outputStatus || []).find((x) => x.productId === pCup)
  assert.equal(dBeer && dBeer.unitName, '瓶', '看板出品状况科罗娜须返回主单位「瓶」')
  assert.equal((dBeer ? dBeer.outputQty : 0) - dBeerBeforeQty, 12, `看板出品状况须按 unitRatio=12 换算精确 +12 瓶，实得 ${(dBeer ? dBeer.outputQty : 0) - dBeerBeforeQty}`)
  assert.equal(dCup && dCup.unitName, '杯', '看板出品状况莫吉托须返回主单位「杯」')
})

test('9) L3 红队审计回归（P0-2 模板改价防套利、P1-3 拼台复台清 sitId、P1-4 低消单批与打折隔离、P1-5 撤充废券去虚增、P1-6 挂审拦改赠/呼现拆行迁ID/拼台留桌、P2-3 严格进位边界）', async () => {
  // (A) Carbon P0-2：模板改面值（200 -> 20）后，严禁拿 20 元同模板新券替代抵销已核销的 200 元旧券撤充！
  const tplArb = await createVoucherTpl(20000, '200改20防套利券')
  ok(await post(A, '/bar/member/plans-save', {
    plans: [{
      name: '充300赠200防套利券', presetType: 1, principal: 30000, gift: 0,
      giftTemplates: [{ templateId: tplArb, quantity: 1 }],
    }],
  }), '保存防套利充值方案')
  const arbPlan = ok(await get(A, '/bar/member/plans'), '查防套利方案')[0]
  const arbPhone = '13800153009'
  const arbTxn1 = ok(await post(A, '/bar/member/topup', {
    phone: arbPhone, name: '套利测试员', principal: 30000, gift: 0, payMethod: CASH, presetId: arbPlan.id, requestId: rid(),
  }), '充值获200元券')
  const arbCard = ok(await get(A, '/bar/member/find', { phone: arbPhone }), '查套利测试卡')
  const c200 = ok(await get(A, '/bar/member/coupons', { phone: arbPhone }), '查200元券')[0]
  // 核销该 200 元券
  const tArb = nextTable()
  const oArb = await openTable(A, tArb)
  ok(await post(A, '/bar/order/place', { orderId: oArb, items: [{ productId: pBeer, quantity: 4 }], requestId: rid() }), '点200元酒')
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oArb, codes: [c200.code], confirmOverflow: false }), '核销200元券')
  // 店主把原模板面值改成 20 元，再发一张同模板 20 元新券
  ok(await post(A, '/bar/member/coupon-template-save', {
    id: tplArb, name: '200改20防套利券', couponType: 2, totalStock: 200, faceValue: 2000,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 0, thresholdAmount: 0, maxPerTable: 5,
    allowCashier: true, allowWaiter: true, allowScan: true, enabled: true,
  }), '将模板面值由200改为20')
  ok(await post(A, '/bar/member/coupon-issue', {
    cardId: arbCard.id, items: [{ templateId: tplArb, quantity: 1 }], reason: '补发20元券', requestId: rid(),
  }), '同卡补发20元同模板新券')
  fail(await post(A, '/bar/member/topup-undo', { txnId: arbTxn1, reason: '以小抵大套利撤充', requestId: rid() }),
    'Carbon P0-2：面值从200改为20的同模板新券绝不可替代200元旧券撤充')
  ok(await post(A, '/bar/order/clear', { orderId: oArb }), '清台收尾arb')

  // (B) Carbon P1-5：撤充作废的赠券不得虚增优惠汇总表发券统计
  const discBefore = ok(await get(A, '/bar/report/discount'), '撤充前基准优惠汇总')
  const tplVoidChk = await createProductCouponTpl(pCup, '撤充去虚增测试券')
  ok(await post(A, '/bar/member/plans-save', {
    plans: [{
      name: '充100赠2张测撤充', presetType: 1, principal: 10000, gift: 0,
      giftTemplates: [{ templateId: tplVoidChk, quantity: 2 }],
    }],
  }), '保存撤充测报表方案')
  const vcPlan = ok(await get(A, '/bar/member/plans'), '查撤充方案')[0]
  const vcPhone = '13800153010'
  const vcTxn = ok(await post(A, '/bar/member/topup', {
    phone: vcPhone, name: '撤充废券客', principal: 10000, gift: 0, payMethod: CASH, presetId: vcPlan.id, requestId: rid(),
  }), '充100发2券')
  const discAfterTopup = ok(await get(A, '/bar/report/discount'), '发券后优惠汇总')
  assert.equal(discAfterTopup.couponIssuedCount - discBefore.couponIssuedCount, 2)
  ok(await post(A, '/bar/member/topup-undo', { txnId: vcTxn, reason: '立即撤销', requestId: rid() }), '撤销刚充的100元')
  const discAfterUndo = ok(await get(A, '/bar/report/discount'), '撤充后优惠汇总')
  assert.equal(discAfterUndo.couponIssuedCount, discBefore.couponIssuedCount, 'Carbon P1-5：撤充作废券不得虚增发券统计')

  // (C) Carbon/Helium P1-4a：低消单批桌（点50，低消200，核50代金券 + 微信补150低消差）不得吞掉微信实收
  const tplLow = await createVoucherTpl(5000, '低消单批50券')
  const tplDisc = await createVoucherTpl(10000, '打折隔离100券')
  ok(await post(A, '/bar/member/coupon-issue', {
    cardId: arbCard.id,
    items: [{ templateId: tplLow, quantity: 1 }, { templateId: tplDisc, quantity: 1 }],
    reason: 'P1-4测试券', requestId: rid(),
  }), '发低消券与打折隔离券')
  const arbCoupons = ok(await get(A, '/bar/member/coupons', { phone: arbPhone }), '查P1-4券')
  const lowCode = arbCoupons.find((c) => c.templateId === tplLow).code
  const discCode = arbCoupons.find((c) => c.templateId === tplDisc).code

  const tMin = nextTable()
  const oMin = ok(await post(A, '/bar/order/open', { tableId: tMin.id, guests: 2, minSpend: 20000, requestId: rid('op') }), '开200低消桌')
  ok(await post(A, '/bar/order/place', { orderId: oMin, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), '单批点50')
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oMin, codes: [lowCode], confirmOverflow: false }), '核50代金券')
  const wxMin = ok(await post(A, '/bar/pay/pay', { orderId: oMin, method: WX, amount: 15000, clearTable: false, requestId: rid() }), '微信补150低消差')
  ok(await post(A, '/bar/pay/fake-confirm', { id: wxMin, method: WX }), '确认微信150')
  const detMin = ok(await get(A, '/bar/order/get', { id: oMin }), '查低消单批详情')
  assert.ok(detMin.batches[0].paidMethodSummary.includes('代金券') && detMin.batches[0].paidMethodSummary.includes('微信'),
    `Carbon P1-4：低消单批不得吞掉微信实收，实得 ${detMin.batches[0].paidMethodSummary}`)
  ok(await post(A, '/bar/order/clear', { orderId: oMin }), '清低消桌')

  // (D) Carbon/Helium P1-4b：整单 8 折，B1 点 100（折后80）代金券抵清，B2 点 50（折后40）整单微信结 -> B1 仅显「代金券」，B2 仅显「微信支付」
  const tDisc = nextTable()
  const oDisc = await openTable(A, tDisc)
  ok(await post(A, '/bar/order/place', { orderId: oDisc, items: [{ productId: pBeer, quantity: 2 }], requestId: rid() }), 'B1点100')
  ok(await post(A, '/bar/pay/discount', { orderId: oDisc, discountRate: 80, reduceAmount: 0 }), '整单打8折')
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oDisc, codes: [discCode], confirmOverflow: true }), 'B1用100券抵清折后80')
  ok(await post(A, '/bar/order/place', { orderId: oDisc, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), 'B2点50(折后40)')
  const wxDisc = ok(await post(A, '/bar/pay/pay', { orderId: oDisc, method: WX, amount: 4000, clearTable: false, requestId: rid() }), 'B2整单微信付40')
  ok(await post(A, '/bar/pay/fake-confirm', { id: wxDisc, method: WX }), '确认微信40')
  const detDisc = ok(await get(A, '/bar/order/get', { id: oDisc }), '查打折隔离单')
  assert.equal(detDisc.batches[0].paidMethodSummary, '代金券', `P1-4 打折单 B1 须仅显「代金券」，实得 ${detDisc.batches[0].paidMethodSummary}`)
  assert.equal(detDisc.batches[1].paidMethodSummary, '微信支付', `P1-4 打折单 B2 须仅显「微信支付」，实得 ${detDisc.batches[1].paidMethodSummary}`)
  ok(await post(A, '/bar/order/clear', { orderId: oDisc }), '清打折单')

  // (E) Carbon P1-3 + v1.0.4 P1-4 兼顾：拼台子单复台生成 -复1 保留 sit_id（主桌低消计账不失真），同时无新增单的 -复1 不受原物理桌低消未达标阻塞一键清台
  const tShareMin = nextTable()
  const oShareMain = ok(await post(A, '/bar/order/open', { tableId: tShareMin.id, guests: 2, minSpend: 100000, requestId: rid('op') }), '开1000低消主单')
  ok(await post(A, '/bar/order/place', { orderId: oShareMain, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), '主单点50')
  const oShareSub = ok(await post(A, '/bar/order/sub-open', { id: oShareMain, guests: 2 }), '开拼台子单')
  ok(await post(A, '/bar/order/place', { orderId: oShareSub, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), '子单点50')
  ok(await post(A, '/bar/pay/pay', { orderId: oShareSub, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '子单结清离桌')
  const roSub = ok(await post(A, '/bar/order/reopen-table', { orderId: oShareSub, tableId: tShareMin.id }), '子单复台生成-复1')
  assert.equal(roSub.spawnedTemp, true)
  // 单桌清台（POST /bar/order/clear）同样可清掉无新增单的 -复1（与 clear-batch 同口径）
  ok(await post(A, '/bar/order/clear', { orderId: oShareSub }), 'Carbon 终审补齐：单桌清台 clearOrder 须放行无新增单 -复1')
  // 再次复台至 -复1 后验证 clear-batch 一键清台也放行
  const roSub2 = ok(await post(A, '/bar/order/reopen-table', { orderId: oShareSub, tableId: tShareMin.id }), '二次复台生成-复1')
  const cbSub = ok(await post(A, '/bar/order/clear-batch', { tableIds: [roSub2.tableId] }), '无新增单的拼台复台桌必须能一键清台')
  assert.equal(cbSub.clearedTables, 1, 'Carbon P1-3：原桌低消未达标绝不可阻塞 -复1 一键清台')
  // 复核主桌原低消计账不失真（1000 - 50 - 50 = 900 低消差，不把子单已消费50丢掉！）
  const mainAfterSubClear = ok(await get(A, '/bar/pay/info', { orderId: oShareMain }), '清-复1后查主单低消')
  assert.equal(mainAfterSubClear.minDiff, 90000, '原桌低消计账须保留子单已消费的50元（低消差应为900而非950）')
  ok(await post(A, '/bar/pay/min-waive', { orderId: oShareMain, waived: true }), '免低消收尾')
  ok(await post(A, '/bar/pay/pay', { orderId: oShareMain, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '主单结清收尾')

  // (F) Carbon P1-6 & Helium P2-3：挂超额赠审批期间禁直接改赠；未结批呼现后部分改赠须同步迁移 cash_items 到 remain.id；拼台子单前批已付+后批未结赠完在关自动清台下不离桌
  const tGift = nextTable()
  const oGift = await openTable(A, tGift)
  ok(await post(A, '/bar/order/place', { orderId: oGift, items: [{ productId: pWhisky, quantity: 2 }], prepay: true, requestId: rid() }), '未结批点2支80威士忌')
  const giftIt = ok(await get(A, '/bar/order/get', { id: oGift }), '查未结威士忌').batches[0].items[0]
  const ogRes = ok(await post(limitedWaiter, '/bar/approval/over-gift-submit', { orderId: oGift, itemIds: [giftIt.id], reason: '测试挂审拦直接改赠' }), '提超额赠挂审')
  const ogReqId = typeof ogRes === 'object' ? (ogRes.id || ogRes.requestId) : ogRes
  fail(await post(A, '/bar/order/gift-item', { itemId: giftIt.id, quantity: 1, reason: '绕审部分改赠', requestId: rid() }),
    'Carbon P1-6：存在待审超额赠审批时严禁直接改赠该明细')
  ok(await post(A, '/bar/approval/review', { requestId: ogReqId, reqType: 3, approve: false, note: '撤审测呼现拆行' }), '驳回挂审')
  // 按品呼吧台收现，随后部分改赠 1 支 -> bar_live_event.cash_items 必须更新为新拆出的 remain.id
  ok(await post(A, '/bar/cash-call/call', { orderId: oGift, itemIds: [giftIt.id], amount: 16000, requestId: rid() }), '按品呼现')
  ok(await post(A, '/bar/order/gift-item', { itemId: giftIt.id, quantity: 1, reason: '呼现后部分赠1支', requestId: rid() }), '部分改赠1支')
  const detAfterSplit = ok(await get(A, '/bar/order/get', { id: oGift }), '拆行后查单')
  const remainIt = detAfterSplit.batches.find((b) => b.prepayPending).items[0]
  assert.notEqual(remainIt.id, giftIt.id, '未付余量应落在新拆兄弟行')
  const cashItemsAfter = sql(`select cash_items from bar_live_event where order_id = ${Number(oGift)} and kind = 'cash' and status = 0 order by id desc limit 1`)[0]
  assert.equal(String(cashItemsAfter), String(remainIt.id), `Helium P2-3/Carbon P1-6：呼现事件 cash_items 须迁移至新未付行 ${remainIt.id}，实得 ${cashItemsAfter}`)
  ok(await post(A, '/bar/order/cancel-prepay-batch', { batchId: detAfterSplit.batches.find((b) => b.prepayPending).id }), '取消未结批收尾')
  ok(await post(A, '/bar/order/clear', { orderId: oGift }), '清台收尾gift')

  // 拼台子单（关自动清台）：第1批按品付清，第2批未结全赠 -> 子单须留在桌上（open_key 不空）
  const tSplitGift = nextTable()
  const oSGMain = await openTable(A, tSplitGift)
  ok(await post(A, '/bar/order/place', { orderId: oSGMain, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), '主单点1瓶')
  const oSGSub = ok(await post(A, '/bar/order/sub-open', { id: oSGMain, guests: 2 }), '开拼台子单')
  ok(await post(A, '/bar/order/place', { orderId: oSGSub, items: [{ productId: pBeer, quantity: 1 }], requestId: rid() }), '子单第1批点50')
  const subItem1 = ok(await get(A, '/bar/order/get', { id: oSGSub }), '查子单1批').batches[0].items[0]
  ok(await post(A, '/bar/pay/pay-items', { orderId: oSGSub, method: CASH, itemIds: [subItem1.id], requestId: rid() }), '子单第1批按品现金付')
  ok(await post(A, '/bar/order/place', { orderId: oSGSub, items: [{ productId: pCup, quantity: 1 }], prepay: true, requestId: rid() }), '子单第2批未结先付')
  const subItem2 = ok(await get(A, '/bar/order/get', { id: oSGSub }), '查子单2批').batches.find((b) => b.prepayPending).items[0]
  ok(await post(A, '/bar/order/gift-items', { itemIds: [subItem2.id], reason: '拼台子单赠末批', requestId: rid() }), '勾选赠送子单未结末批')
  const sgSubDet = ok(await get(A, '/bar/order/get', { id: oSGSub }), '赠后查子单')
  assert.equal(sgSubDet.onTable, true, 'Carbon P1-6：关自动清台下拼台子单赠送末批归零不得自动踢离桌面')
  ok(await post(A, '/bar/pay/pay', { orderId: oSGMain, method: CASH, amount: 5000, clearTable: true, requestId: rid() }), '主单收尾')
  ok(await post(A, '/bar/order/clear', { orderId: oSGSub }), '手清子单')

  // (G) Carbon P2-3：严格一次向上取整到整元边界（target=10000, P=10001, G=89999 -> 精确 1000.1 分 = 10.001 元 -> 须进为 1100 分而非 1000 分）
  const edgePhone = '13800153011'
  ok(await post(A, '/bar/member/topup', { phone: edgePhone, name: '边界进位客', principal: 10001, gift: 89999, payMethod: WX, requestId: rid() }), '充100.01送899.99')
  const edgeCard = ok(await get(A, '/bar/member/find', { phone: edgePhone }), '查边界卡')
  ok(await post(A, '/bar/member/card-update', { cardId: edgeCard.id, levelCode: 'V1' }), '设比例等级V1')
  const tEdge = nextTable()
  const oEdge = await openTable(A, tEdge)
  ok(await post(A, '/bar/order/place', { orderId: oEdge, items: [{ productId: pBeer, quantity: 2 }], requestId: rid() }), '点100元')
  const pvEdge = ok(await get(A, '/bar/member/pay-preview', { orderId: oEdge, cardId: edgeCard.id }), '边界比例试算')
  assert.equal(pvEdge.defaultFromPrincipal, 1100, 'Carbon P2-3：精确比例 10.001 元须一次进位到整元 1100 分')
  assert.equal(pvEdge.defaultFromGift, 8900)
  ok(await post(A, '/bar/pay/pay', { orderId: oEdge, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), '结清收尾')
})
