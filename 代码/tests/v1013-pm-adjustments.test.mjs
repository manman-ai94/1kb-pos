// 1.0.13 产品经理 15 项调整核心后端回归测试：
// - #1 & #14：自动参与折扣停用即刻回收（仅未结开放自动单，跳过手动折扣与部分已付单，支持级联次优自动活动）；LocalDate 按 yyyy-MM-dd 序列化
// - #3（1A）：非店主通过 phoneSource="wine:<id>" 盲发取酒短信验证码并 smartTake 取酒（严禁泄露完整手机号，严禁跨号混取）
// - #4：会员卡结账扣款在 /bar/member/txns 消费流水里携带 tableNo
// - #5/#6/#10：商品券返回 items 明细、含可选套餐换品 itemPicks 批量原子核销（不触发 ¥0 自动活动、库存不足整批回滚）、批量代金券 maxPerTable / confirmOverflow / actualOff==0 防烧券
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, rid, addStaff } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, waiter
let catId, t1, t2, t3, t4
let prodA, prodB, prodC, prodWine, comboProd
let skuA, skuB, skuC, comboSwapGroupId

before(async () => {
  ctx = await createShops(['A'], 'v1013PM15项回归')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'promo', 'wine'])
  waiter = await addStaff(A, '收银小美', { canCash: true, canVoid: false, canAdmin: false })

  // 建 1 个区域 + 4 张桌台 + 1 个分类
  const areaId = ok(await post(A, '/bar/area/create', { name: '卡座区' }), '建区域')
  const tids = ok(await post(A, '/bar/table/batch-create', {
    areaId, prefix: 'T', start: 1, end: 4, seats: 4,
  }), '批量建4张桌台')
  const tables = ok(await get(A, '/bar/table/list', { areaId }), '查桌台')
  t1 = tables.find((x) => x.id === tids[0])
  t2 = tables.find((x) => x.id === tids[1])
  t3 = tables.find((x) => x.id === tids[2])
  t4 = tables.find((x) => x.id === tids[3])

  catId = ok(await post(A, '/bar/category/create', { name: '精选酒水', sort: 1 }), '建分类')

  const createProd = async (name, priceFen, storagePolicy = 1) => {
    const id = ok(await post(A, '/bar/product/create', {
      categoryId: catId, name, price: priceFen, storagePolicy, storageDays: 30,
      skus: [{ name: '份', price: priceFen, isDefault: true, sellable: true }],
    }), `建商品 ${name}`)
    const page = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 100 }), '查商品列表')
    const hit = (page.list || []).find((p) => p.id === id)
    return { id, skuId: hit.skus[0].id, prod: hit }
  }

  const pA = await createProd('精酿IPA', 6800)
  const pB = await createProd('可乐', 2000)
  const pC = await createProd('雪碧', 2000)
  const pW = await createProd('麦卡伦12年', 98000, 1)
  prodA = pA.id; skuA = pA.skuId
  prodB = pB.id; skuB = pB.skuId
  prodC = pC.id; skuC = pC.skuId
  prodWine = pW.id

  // 创建含「固定商品 + 换品组」的店内可选套餐
  comboProd = ok(await post(A, '/bar/product/create', {
    categoryId: catId, productType: 1, name: '双人微醺可选套餐', price: 12800,
    skus: [{ name: '套', price: 12800, isDefault: true, sellable: true }],
    comboGroups: [
      { groupType: 1, name: '固定酒水', pickQty: 1, items: [{ productId: prodA, skuId: skuA, qty: 1 }] },
      {
        groupType: 2, name: '软饮二选一', pickQty: 1,
        items: [
          { productId: prodB, skuId: skuB, qty: 1 },
          { productId: prodC, skuId: skuC, qty: 0 },
        ],
      },
    ],
  }), '建可选套餐')

  const comboObj = ok(await get(A, '/bar/product/get', { id: comboProd }), '重查商品含套餐')
  assert.ok(comboObj && comboObj.productType === 1 && Array.isArray(comboObj.comboGroups), '套餐应带 comboGroups')
  const swapG = comboObj.comboGroups.find((g) => g.groupType === 2)
  assert.ok(swapG && swapG.id, '应存在换品组')
  comboSwapGroupId = swapG.id
})

after(async () => { if (ctx) await ctx.cleanup() })

test('#1 & #14：日期按 yyyy-MM-dd 序列化 + 自动折扣停用即刻撤销并级联（不误伤手动折扣与已部分收款单）', async () => {
  const startDate = '2026-01-01'
  const endDate = '2030-12-31'

  // 建两条自动参与折扣：9 折（更优）与 95 折（次优）
  const promo90 = ok(await post(A, '/bar/promo/create', {
    name: '全场9折自动活动', type: 1, rate: 90,
    validStartDate: startDate, validEndDate: endDate,
    allowCashier: true, allowScan: true, autoApplyCashier: true, autoApplyScan: true, enabled: true,
  }), '建9折自动活动')

  const promo95 = ok(await post(A, '/bar/promo/create', {
    name: '全场95折备用自动活动', type: 1, rate: 95,
    validStartDate: startDate, validEndDate: endDate,
    allowCashier: true, allowScan: true, autoApplyCashier: true, autoApplyScan: true, enabled: true,
  }), '建95折自动活动')

  // #14：验证列表返回的日期为 yyyy-MM-dd 字符串，而非 Jackson [y, m, d] 数组
  const promos = ok(await get(A, '/bar/promo/list'), '查活动列表')
  const p90 = promos.find((x) => x.id === promo90)
  assert.equal(typeof p90.validStartDate, 'string', 'validStartDate 必须为字符串')
  assert.equal(p90.validStartDate, startDate)
  assert.equal(p90.validEndDate, endDate)

  // 桌 1：开放未付单，自动命中 9 折（68.00 * 90% = 61.20，优惠 6.80 元 = 680 分）
  const o1 = ok(await post(A, '/bar/order/open', { tableId: t1.id, guests: 2 }), '开桌1')
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: prodA, skuId: skuA, quantity: 1 }], requestId: rid('p1') }), '桌1下单')
  let pay1 = ok(await get(A, '/bar/pay/info', { orderId: o1 }), '查桌1账单')
  assert.equal(pay1.promoId, promo90, '应自动命中9折活动')
  assert.equal(pay1.promoOff, 680, '9折优惠应为680分(6.80元)')
  assert.equal(pay1.normalDue, 6120, '应付应为6120分(61.20元)')

  // 桌 2：已有部分现金收款（10 元），停用活动时不得改动其已锁优惠
  const o2 = ok(await post(A, '/bar/order/open', { tableId: t2.id, guests: 2 }), '开桌2')
  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: prodA, skuId: skuA, quantity: 1 }], requestId: rid('p2') }), '桌2下单')
  ok(await post(A, '/bar/pay/pay', { orderId: o2, method: 3, amount: 1000, clearTable: false, requestId: rid('c2') }), '桌2先收10元现金')

  // 停用 9 折活动 -> 桌 1 立即撤销 9 折并自动级联到 95 折（6800 * 5% = 340 分），桌 2 保持原 9 折不动
  ok(await post(A, '/bar/promo/enable', { id: promo90, enabled: false }), '停用9折活动')

  pay1 = ok(await get(A, '/bar/pay/info', { orderId: o1 }), '停用9折后查桌1')
  assert.equal(pay1.promoId, promo95, '桌1应自动级联至95折活动')
  assert.equal(pay1.promoOff, 340, '95折优惠应为340分')

  const pay2 = ok(await get(A, '/bar/pay/info', { orderId: o2 }), '停用9折后查桌2')
  assert.equal(pay2.promoId, promo90, '已部分收款的桌2应保持原优惠不被回收')

  // 再停用 95 折活动 -> 桌 1 自动折扣完全清空（恢复原价 6800 分）
  ok(await post(A, '/bar/promo/enable', { id: promo95, enabled: false }), '停用95折活动')
  pay1 = ok(await get(A, '/bar/pay/info', { orderId: o1 }), '停用95折后查桌1')
  assert.equal(pay1.promoId, null, '所有自动活动停用后桌1应无活动')
  assert.equal(pay1.promoOff, 0)
  assert.equal(pay1.normalDue, 6800)

  // 清理桌 1 桌 2
  ok(await post(A, '/bar/pay/pay', { orderId: o1, method: 3, amount: 6800, clearTable: true, requestId: rid('clr1') }), '结清桌1')
  ok(await post(A, '/bar/pay/pay', { orderId: o2, method: 3, amount: 5120, clearTable: true, requestId: rid('clr2') }), '结清桌2')
})

test('#3（1A）：非店主通过 wine:<id> 盲发短信验证码并 smartTake 取酒（防泄号、防跨号混取）', async () => {
  // 存入两位不同客人的酒
  const w1Ids = ok(await post(A, '/bar/wine/store-batch', {
    customerPhone: '13800138111', customerName: '张总',
    items: [{ productId: prodWine, count: 2, remain: 100 }],
    requestId: rid('w1'),
  }), '存客人1两瓶酒')
  const w2Ids = ok(await post(A, '/bar/wine/store-batch', {
    customerPhone: '13800138222', customerName: '王总',
    items: [{ productId: prodWine, count: 1, remain: 100 }],
    requestId: rid('w2'),
  }), '存客人2一瓶酒')
  const w1 = Array.isArray(w1Ids) ? w1Ids[0] : w1Ids
  const w2 = Array.isArray(w2Ids) ? w2Ids[0] : w2Ids

  // 非店主收银员盲发短信（仅传 phoneSource="wine:<w1>"，无需前端持有完整 11 位手机号）
  const smsRes = ok(await post(waiter, '/bar/wine/sms-send', { phoneSource: `wine:${w1}` }), '非店主盲发取酒码')
  assert.ok(smsRes && /^\d{6}$/.test(String(smsRes.mockCode || '')), '应返回 6 位测试验证码')

  // 企图拿客人1的验证码去取客人2的酒 -> 必须被拒绝
  fail(await post(waiter, '/bar/wine/smart-take', {
    phoneSource: `wine:${w1}`, smsCode: smsRes.mockCode,
    wineIds: [w2], requestId: rid('tk-bad'),
  }), '跨客人混取酒必须拦截')

  // 正常用 blind phoneSource + smsCode 取出客人1的第 1 瓶酒，且验证同 requestId 弱网重试幂等放行（Helium B3）
  const takeRid1 = rid('tk-ok')
  const taken = ok(await post(waiter, '/bar/wine/smart-take', {
    phoneSource: `wine:${w1}`, smsCode: smsRes.mockCode,
    wineIds: [w1], remainAfter: 0, requestId: takeRid1,
  }), '盲发验证码取酒成功')
  assert.equal(taken, 1)

  const takenReplay = ok(await post(waiter, '/bar/wine/smart-take', {
    phoneSource: `wine:${w1}`, smsCode: smsRes.mockCode,
    wineIds: [w1], remainAfter: 0, requestId: takeRid1,
  }), '整瓶取完后同 requestId 弱网重试必须幂等返回 1')
  assert.equal(takenReplay, 1)

  // 1.0.13-rc2 P2-4：整瓶取完（remainAfter=0）后同 requestId 改为取到某桌（remainAfter=null）必须抛 REQUEST_ID_REUSED
  const oTake = ok(await post(A, '/bar/order/open', { tableId: t1.id, guests: 2 }), '开桌验证取酒重放变更')
  fail(await post(waiter, '/bar/wine/smart-take', {
    phoneSource: `wine:${w1}`, smsCode: smsRes.mockCode,
    wineIds: [w1], orderId: oTake, remainAfter: null, requestId: takeRid1,
  }), '同 requestId 从取完切换为取到桌必须拦截')
  ok(await post(A, '/bar/order/cancel', { id: oTake }), '撤掉临时桌')
})

test('#4：会员卡扣款消费后，/bar/member/txns 返回对应 tableNo', async () => {
  const cardId = ok(await post(A, '/bar/member/create', { phone: '13900139555', name: '李会员' }), '建会员卡')
  ok(await post(A, '/bar/member/topup', {
    phone: '13900139555', principal: 50000, gift: 0, payMethod: 1, requestId: rid('tp4'),
  }), '会员储值500元')

  const o3 = ok(await post(A, '/bar/order/open', { tableId: t3.id, guests: 2 }), '开桌3')
  ok(await post(A, '/bar/order/place', { orderId: o3, items: [{ productId: prodA, skuId: skuA, quantity: 1 }], requestId: rid('p3') }), '桌3下单')
  const sms = ok(await post(A, '/bar/member/sms-send', { cardId, scene: 'member_pay' }), '发会员扣款验证码')
  ok(await post(A, '/bar/member/pay', {
    orderId: o3, cardId, amount: 6800, clearTable: true, smsCode: sms.mockCode, requireSms: true, requestId: rid('mp3'),
  }), '会员卡结清桌3')

  const txns = ok(await get(A, '/bar/member/txns', { cardId }), '查会员流水')
  const spendTx = txns.find((x) => x.type === 2 && x.orderId === o3)
  assert.ok(spendTx, '应找到本次消费流水')
  assert.equal(spendTx.tableNo, t3.no || t3.tableNo, '消费流水必须携带桌台号')
})

test('#5/#6/#10：商品券含可选套餐换品批量核销（防估清半批、防误挂¥0活动）+ 批量代金券防烧券与溢价确认', async () => {
  const phone = '13900139666'
  const cardId = ok(await post(A, '/bar/member/create', { phone, name: '券测试客' }), '建券测试会员')

  // 1) 建关联可选套餐的商品券模板，发 3 张
  const prodTplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '双人微醺套餐券', couponType: 1, totalStock: 100,
    productId: comboProd,
    items: [{ productId: comboProd, productName: '双人微醺可选套餐', quantity: 1 }],
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    maxPerTable: 5, allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), '建可选套餐商品券模板')

  ok(await post(A, '/bar/member/coupon-issue', {
    cardIds: [cardId], items: [{ templateId: prodTplId, quantity: 3 }], requestId: rid('iss-p'),
  }), '发3张套餐券')

  const allCp1 = ok(await get(A, '/bar/member/coupons', { phone }), '查会员券包')
  const prodCps = allCp1.filter((c) => c.templateId === prodTplId && c.status === 0)
  assert.equal(prodCps.length, 3)
  assert.ok(Array.isArray(prodCps[0].items) && prodCps[0].items.length === 1, '#5 券接口必须返回 items 明细')

  // 开启一条自动折扣，验证商品券核销绝不触发 ¥0 自动活动污染订单
  const autoP = ok(await post(A, '/bar/promo/create', {
    name: '核券防污染9折', type: 1, rate: 90,
    allowCashier: true, allowScan: true, autoApplyCashier: true, autoApplyScan: true, enabled: true,
  }), '建防污染自动活动')

  const o4 = ok(await post(A, '/bar/order/open', { tableId: t4.id, guests: 2 }), '开桌4')

  // #6 + #10：批量核销 2 张套餐券，把换品组从默认可乐(skuB)换成雪碧(skuC)，并验证同 requestId 幂等重放（Helium B4）
  const batchProdRid = rid('red-p2')
  const batchRes = ok(await post(A, '/bar/order/groupon-scan-verify', {
    orderId: o4,
    code: prodCps[0].code,
    codes: [prodCps[0].code, prodCps[1].code],
    itemPicks: [{
      itemIndex: 0,
      productId: comboProd,
      comboPicks: [{ groupId: comboSwapGroupId, items: [{ skuId: skuC, qty: 1 }] }],
    }],
    requestId: batchProdRid,
  }), '批量核销2张可选套餐券')
  assert.equal(batchRes.kind, 'member_coupon')
  assert.ok(String(batchRes.grouponName || '').includes('×2张'), '批量核销结果应标注 ×2张')

  // 同 requestId 弱网重放必须幂等返回，不报已核销也不多出新菜品
  const batchReplay = ok(await post(A, '/bar/order/groupon-scan-verify', {
    orderId: o4,
    code: prodCps[0].code,
    codes: [prodCps[0].code, prodCps[1].code],
    itemPicks: [{
      itemIndex: 0,
      productId: comboProd,
      comboPicks: [{ groupId: comboSwapGroupId, items: [{ skuId: skuC, qty: 1 }] }],
    }],
    requestId: batchProdRid,
  }), '批量商品券核销弱网同 requestId 幂等重放')
  assert.equal(batchReplay.kind, 'member_coupon')

  // 1.0.13-rc2 P1-1：同 requestId 换核销另一张未用券（prodCps[2]）必须抛 REQUEST_ID_REUSED，严禁双核销
  fail(await post(A, '/bar/order/groupon-scan-verify', {
    orderId: o4,
    code: prodCps[2].code,
    codes: [prodCps[2].code],
    requestId: batchProdRid,
  }), '同 requestId 换券必须拦截防双核销')

  // 1.0.13-rc2 P1-1：同 requestId 改选 itemPicks（把雪碧 skuC 改回可乐 skuB）必须抛 REQUEST_ID_REUSED，严禁静默吞参
  fail(await post(A, '/bar/order/groupon-scan-verify', {
    orderId: o4,
    code: prodCps[0].code,
    codes: [prodCps[0].code, prodCps[1].code],
    itemPicks: [{
      itemIndex: 0,
      productId: comboProd,
      comboPicks: [{ groupId: comboSwapGroupId, items: [{ skuId: skuB, qty: 1 }] }],
    }],
    requestId: batchProdRid,
  }), '同 requestId 改选换品子杯必须拦截防静默吞参')

  // 核查 prodCps[2] 依然未被误核销
  const leftProdCps = ok(await get(A, '/bar/member/coupons', { phone }), '复查剩余商品券')
    .filter((c) => c.id === prodCps[2].id && c.status === 0)
  assert.equal(leftProdCps.length, 1, '换券拦截后 prodCps[2] 必须保持未使用')

  // 核查订单详情：生成 2 条独立套餐父行 + 子杯均为雪碧(prodC)而非默认可乐(prodB)，且未挂载 0 元自动活动
  const detail4 = ok(await get(A, '/bar/order/get', { id: o4 }), '查桌4详情')
  const flatItems = (detail4.batches || []).flatMap((b) => b.items || [])
  const comboParents = flatItems.filter((it) => it.productId === comboProd && it.kind !== 2)
  const spriteChildren = flatItems.filter((it) => it.kind === 2 && it.productId === prodC)
  const cokeChildren = flatItems.filter((it) => it.kind === 2 && it.productId === prodB)
  assert.equal(comboParents.length, 2, '2张券应生成2条独立套餐行支持单独退券')
  assert.equal(spriteChildren.length, 2, '2张券均应按自定义换品生成雪碧子杯')
  assert.equal(cokeChildren.length, 0, '不应生成默认可乐子杯')

  const pay4Before = ok(await get(A, '/bar/pay/info', { orderId: o4 }), '核券后查账单')
  assert.equal(pay4Before.promoId, null, '纯0元商品券核销绝不应挂载自动活动')

  // 停用防污染活动，进入批量代金券测试
  ok(await post(A, '/bar/promo/enable', { id: autoP, enabled: false }), '停用防污染活动')

  // 桌 4 点 1 份精酿IPA（68元）+ 1 份可乐（20元）= 88 元（8800分）
  ok(await post(A, '/bar/order/place', {
    orderId: o4,
    items: [
      { productId: prodA, skuId: skuA, quantity: 1 },
      { productId: prodB, skuId: skuB, quantity: 1 },
    ],
    requestId: rid('p4-norm'),
  }), '桌4下88元正价单')

  // 建 50 元代金券模板（每桌限用 2 张），发 3 张
  const vTplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '50元代金券', couponType: 2, totalStock: 100, faceValue: 5000,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 0, thresholdAmount: 0, maxPerTable: 2,
    allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), '建50元代金券模板')
  ok(await post(A, '/bar/member/coupon-issue', {
    cardIds: [cardId], items: [{ templateId: vTplId, quantity: 3 }], requestId: rid('iss-v'),
  }), '发3张50元代金券')

  const vCps = ok(await get(A, '/bar/member/coupons', { phone }), '查代金券').filter((c) => c.templateId === vTplId && c.status === 0)
  assert.equal(vCps.length, 3)

  // 一次核销 3 张超过 maxPerTable=2 -> 必须整批拦截
  fail(await post(A, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: o4, codes: vCps.map((x) => x.code), confirmOverflow: true,
  }), '超过每桌限用张数必须拦截')

  // 一次核销 2 张（面值 100 元 > 应付 88 元），未传 confirmOverflow=true -> 必须拦截要求确认
  fail(await post(A, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: o4, codes: [vCps[0].code, vCps[1].code], confirmOverflow: false,
  }), '代金券总面值超出应付且未确认必须拦截')

  // 传 confirmOverflow=true -> 原子核销 2 张成功，实抵 8800 分，待付归零
  const vRes = ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: o4, codes: [vCps[0].code, vCps[1].code], confirmOverflow: true,
  }), '确认溢价后批量核销2张代金券')
  assert.equal(vRes.count, 2)
  assert.equal(vRes.totalActualDiscount, 8800, '实抵应精确等于应付 8800 分')
  // 1.5.0 #8（K1）：默认关闭自动清台且物理桌在座时，代金券抵清保持 STATUS_OPEN 留桌（autoSettled=false, keptOpenSettled=true）
  assert.equal(vRes.autoSettled, false, 'v1.5.0 K1：关闭自动清台时代金券抵清保持留桌不自动结清切走')
  assert.equal(vRes.keptOpenSettled, true, 'v1.5.0 K1：返回 keptOpenSettled=true')

  // 此时本单待付已归零，再尝试用另一模板代金券强核 -> 必须拦截防烧券
  const vTpl2 = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '20元额外券', couponType: 2, totalStock: 100, faceValue: 2000,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 0, thresholdAmount: 0, maxPerTable: 5,
    allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), '建20元额外代金券模板')
  ok(await post(A, '/bar/member/coupon-issue', {
    cardIds: [cardId], items: [{ templateId: vTpl2, quantity: 1 }], requestId: rid('iss-v2'),
  }), '发1张20元券')
  const extraV = ok(await get(A, '/bar/member/coupons', { phone }), '查额外券').find((c) => c.templateId === vTpl2 && c.status === 0)
  fail(await post(A, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: o4, codes: [extraV.code], confirmOverflow: true,
  }), '已自动结清时再核代金券必须拦截防烧券')

  // 清台桌 4（已自动结清）
  ok(await post(A, '/bar/order/clear', { orderId: o4 }), '清台桌4')
})

test('1.0.13-rc2 P1-2 & P2-1：扫码批次换品继承 selfOrder 严防跨渠道自动折扣泄漏/误撤 + 活动改差/加单自动比优', async () => {
  // 1) P1-2：建「仅收银台自动参与 8 折」活动
  const pCashier80 = ok(await post(A, '/bar/promo/create', {
    name: '仅收银自动8折', type: 1, rate: 80,
    allowCashier: true, allowScan: true, autoApplyCashier: true, autoApplyScan: false, enabled: true,
  }), '建仅收银自动8折')

  // 客人扫 t2 桌贴自助点单 1 份可乐(20元) -> 扫码批次(selfOrder=true)，严禁触发仅收银台 8 折
  ok(await call('POST', '/bar/guest/order', {
    body: { t: t2.qrToken, items: [{ productId: prodB, skuId: skuB, quantity: 1 }], requestId: rid('g-ord') },
  }), '客人扫码点单')
  const openList = ok(await get(A, '/bar/order/open-list', {}), '查在座订单')
  const oScan = openList.find((x) => x.tableId === t2.id).id
  let payScan = ok(await get(A, '/bar/pay/info', { orderId: oScan }), '查扫码单账单')
  assert.equal(payScan.promoId, null, '扫码单不应触发仅收银台自动8折')

  // 对扫码批次商品发起换品（换雪碧 prodC）-> 新批次必须继承 selfOrder=true，且依然不泄漏收银台 8 折
  const dScan = ok(await get(A, '/bar/order/get', { id: oScan }), '查扫码单明细')
  const scanItem = (dScan.batches || []).flatMap((b) => b.items || []).find((it) => it.productId === prodB && it.kind !== 2)
  ok(await post(A, '/bar/approval/swap-submit', {
    itemIds: [scanItem.id],
    newItems: [{ productId: prodC, quantity: 1 }],
    reason: '换雪碧',
    requestId: rid('sw-scan'),
  }), '扫码单换品')
  const dScanAfter = ok(await get(A, '/bar/order/get', { id: oScan }), '查换品后扫码单明细')
  const swapBatch = (dScanAfter.batches || []).find((b) => (b.items || []).some((it) => it.productId === prodC && it.kind !== 2))
  assert.ok(swapBatch && swapBatch.selfOrder === true, 'P1-2：扫码批次换品生成的新批次必须继承 selfOrder=true')
  payScan = ok(await get(A, '/bar/pay/info', { orderId: oScan }), '换品后查扫码单账单')
  assert.equal(payScan.promoId, null, 'P1-2：扫码批次换品后绝不泄漏仅收银台自动8折')
  ok(await post(A, '/bar/pay/settle', { orderId: oScan, clearTable: true }), '结清扫码测试单')

  // 2) P2-1：未收款开放单在活动改差/加单时，必须与其他生效自动活动重新全局比优
  const pCashier90 = ok(await post(A, '/bar/promo/create', {
    name: '收银自动9折备用', type: 1, rate: 90,
    allowCashier: true, allowScan: true, autoApplyCashier: true, autoApplyScan: false, enabled: true,
  }), '建收银自动9折备用')
  const oBest = ok(await post(A, '/bar/order/open', { tableId: t1.id, guests: 2 }), '开桌1测比优')
  ok(await post(A, '/bar/order/place', {
    orderId: oBest, items: [{ productId: prodA, skuId: skuA, quantity: 1 }], requestId: rid('p-best1'),
  }), '桌1收银下单68元')
  let payBest = ok(await get(A, '/bar/pay/info', { orderId: oBest }), '查比优账单')
  assert.equal(payBest.promoId, pCashier80, '应优先命中优惠更高的8折(1360分)')
  assert.equal(payBest.promoOff, 1360)

  // 把 8 折活动改差为 95 折（340分 < 9折 680分）-> P2-1 应自动重选更优的 9 折活动
  ok(await post(A, '/bar/promo/update', {
    id: pCashier80, name: '仅收银自动8折', type: 1, rate: 95,
    allowCashier: true, allowScan: true, autoApplyCashier: true, autoApplyScan: false,
  }), '将原8折活动改差为95折')
  payBest = ok(await get(A, '/bar/pay/info', { orderId: oBest }), '活动改差后自动切优复查')
  assert.equal(payBest.promoId, pCashier90, 'P2-1：活动改差后应自动切向更优的收银自动9折(680分)')
  assert.equal(payBest.promoOff, 680)

  // 再把原活动改回 75 折（1700分 > 680分），在桌1加单 1 份可乐(20元)触发 onTotalChanged -> 应自动比优切回 75 折（8800*25%=2200分）
  ok(await post(A, '/bar/promo/update', {
    id: pCashier80, name: '仅收银自动8折', type: 1, rate: 75,
    allowCashier: true, allowScan: true, autoApplyCashier: true, autoApplyScan: false,
  }), '将原活动改回75折')
  ok(await post(A, '/bar/order/place', {
    orderId: oBest, items: [{ productId: prodB, skuId: skuB, quantity: 1 }], requestId: rid('p-best2'),
  }), '桌1加单可乐触发全局比优')
  payBest = ok(await get(A, '/bar/pay/info', { orderId: oBest }), '加单后全局比优复查')
  assert.equal(payBest.promoId, pCashier80, 'P2-1：加单触发 onTotalChanged 应自动重选更优的75折活动')
  assert.equal(payBest.promoOff, 2200)

  // 1.0.13-rc3 L3 P1 回归：两条同 75 折活动切换时，校验 DB 明细 promoOff 之和必须严格等于 order.promoOff（严防 clearPromo 清 DB 未清内存致 writeItems 跳过）
  const pCashier75b = ok(await post(A, '/bar/promo/create', {
    name: '同档75折切换校验', type: 1, rate: 75,
    allowCashier: true, allowScan: true, autoApplyCashier: true, autoApplyScan: false, enabled: true,
  }), '建同档75折备用活动')
  ok(await post(A, '/bar/promo/enable', { id: pCashier80, enabled: false }), '停用原75折触发同额切换')
  payBest = ok(await get(A, '/bar/pay/info', { orderId: oBest }), '同额切换后查账单')
  assert.equal(payBest.promoId, pCashier75b, '应切换至备用75折活动')
  assert.equal(payBest.promoOff, 2200)
  const dBest = ok(await get(A, '/bar/order/get', { id: oBest }), '查同额切换后订单明细')
  const itemPromoSum = (dBest.batches || []).flatMap((b) => b.items || []).reduce((s, it) => s + (it.promoOff || 0), 0)
  assert.equal(itemPromoSum, payBest.promoOff, 'rc3 P1：切换同额自动活动后 SUM(bar_order_item.promo_off) 必须严格等于 order.promo_off')

  // 清理活动与订单
  ok(await post(A, '/bar/promo/enable', { id: pCashier75b, enabled: false }), '停用备用75折')
  ok(await post(A, '/bar/promo/enable', { id: pCashier90, enabled: false }), '停用活动2')
  ok(await post(A, '/bar/pay/pay', { orderId: oBest, method: 3, amount: 8800, clearTable: true, requestId: rid('clr-best') }), '结清比优单')
})
