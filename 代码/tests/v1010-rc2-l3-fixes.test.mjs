// 1.0.10-rc2 L3 红队终审闭环回归测试：覆盖 P0-1/P0-2/P0-3 与 P1-1~P1-8 核心后端红线
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, rid, addStaff } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body, query) => call('POST', path, { ...who, body, query })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, cashier, areaId, tables, catId, prod1, prod2, prodHigh

before(async () => {
  ctx = await createShops(['A'], 'v1010Rc2红队闭环')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'member', 'promo'])
  // 开一个收银员（有经手现金、无退单权）用于验证 P0-1 / P0-2 / P1-8
  cashier = await addStaff(A, '收银小王', { canCash: true, canVoid: false, canAdmin: false })

  areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'R', start: 1, count: 6, seats: 4 }), '建桌台')
  catId = ok(await post(A, '/bar/category/create', { name: '洋酒', sort: 1 }), '建分类')
  prod1 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '百威特饮', price: 5000 }), '建商品1')
  prod2 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '科罗娜特饮', price: 6000 }), '建商品2')
  prodHigh = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '黑牌威士忌', price: 20000 }), '建高价商品')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('P0-1 & P1-2：混单已部分收款时未出票直取消严禁打穿超付拦截；未结未出票取消不污染退单损耗并关现金呼叫', async () => {
  // 开班以便检查当日 day-log 退单损耗
  ok(await post(A, '/bar/shift/open', { openingCash: 10000, requestId: rid('sh-open') }), '开班')

  // 场景 A：混单超付拦截（桌 1 先收 80 元部分款 + 落 1 笔未出票 prepay=true 50 元，再由无退单权收银员尝试退掉未出票品把应收打负）
  const oid1 = ok(await post(A, '/bar/order/open', { tableId: tables[0], guests: 2 }), '开桌1')
  ok(await post(A, '/bar/order/place', { orderId: oid1, items: [{ productId: prod1, quantity: 1 }], requestId: rid('p01-a') }), '先点1份50元')
  // 先部分收款 80 元（实际用 2 份 100 元中的 80 元? 1 份 50 元不能收 80，所以先点 2 份正常 + 1 份未出票再收 120 元）
  ok(await post(A, '/bar/order/place', { orderId: oid1, items: [{ productId: prod1, quantity: 1 }], requestId: rid('p01-a2') }), '再点1份50元共100元')
  ok(await post(A, '/bar/order/place', { orderId: oid1, items: [{ productId: prod1, quantity: 1 }], prepay: true, requestId: rid('p01-b') }), '再点1份未出票50元共150元')
  // 部分收款 120 元（> 正常单 100 元，剩 30 元应收）
  ok(await post(A, '/bar/pay/pay', { orderId: oid1, method: 3, amount: 12000, clearTable: false, requestId: rid('p01-pay') }), '部分收现金120元')
  const d1 = ok(await get(A, '/bar/order/get', { id: oid1 }), '拉桌1详情')
  const prepayBatch = d1.batches.find((b) => b.prepayPending)
  assert.ok(prepayBatch && prepayBatch.items.length > 0, '应有未出票批次')
  const prepayItemId = prepayBatch.items[0].id
  // 无退单权收银员直取消这 50 元预付品 -> 退后总价 100 < 已付 120，必须被 allowOverpaid=false 拦截！
  fail(await post(cashier, '/bar/order/void-submit', {
    itemId: prepayItemId, quantity: 1, reason: '混单试图打穿超付', requestId: rid('p01-v1'),
  }), '混单已收120元时退50元未出票品必须被拦截')

  // 场景 B：纯未出票单（含 KIND_CASH 呼叫）由无权收银员直取消 -> 应成功、不写 bar_order_adjust 退单损耗、关闭现金呼叫
  const oid2 = ok(await post(A, '/bar/order/open', { tableId: tables[1], guests: 2 }), '开桌2')
  ok(await post(A, '/bar/order/place', { orderId: oid2, items: [{ productId: prod2, quantity: 1 }], prepay: true, requestId: rid('p12-a') }), '点未出票60元')
  ok(await post(cashier, '/bar/pay/call-cashier', { orderId: oid2, amount: 6000 }), '发起待收现金呼叫')
  const d2 = ok(await get(A, '/bar/order/get', { id: oid2 }), '拉桌2详情')
  const item2 = d2.batches[0].items[0]
  ok(await post(cashier, '/bar/order/void-submit', {
    itemId: item2.id, quantity: 1, reason: '客人不要了', requestId: rid('p12-v2'),
  }), '纯未出票单取消应放行')

  const dayLog = ok(await get(A, '/bar/order/day-log'), '拉当日日志')
  const polluted = (dayLog.voids || []).some((v) => v.productName === '科罗娜特饮')
  assert.equal(polluted, false, '未结未出票取消绝不可写入退单损耗')
  const cashCalls = ok(await get(A, '/bar/pay/cash-calls'), '拉待收现金呼叫列表')
  const staleCash = (cashCalls || []).some((e) => e.orderId === oid2)
  assert.equal(staleCash, false, '整批未出票退光后待收现金事件必须同步关闭')
})

test('P0-2 & P1-8：非店主按 orderId 查卡必须脱敏；支持 cardId 发验证码与按 topupTxnId/cardId 查券含 allowCashier', async () => {
  const phone = '13900139988'
  const cardId = ok(await post(A, '/bar/member/create', { phone, name: 'VIP客人' }), '建会员卡')
  const oid = ok(await post(A, '/bar/order/open', { tableId: tables[2], guests: 2, reservePhone: phone }), '带手机号开台')

  // 非店主按 orderId 查卡：手机号必须脱敏为 ****9988
  const masked = ok(await get(cashier, '/bar/member/find', { orderId: oid }), '收银员按单查卡')
  assert.ok(masked, '应查到会员卡')
  assert.equal(masked.phone, '****9988', '非店主严禁拿到 11 位明文手机号')

  // 店主按 orderId 查卡：返回完整号
  const ownerCard = ok(await get(A, '/bar/member/find', { orderId: oid }), '店主按单查卡')
  assert.equal(ownerCard.phone, phone)

  // P1-8：非店主无明文号时直传 cardId 发验证码必须成功
  const sms = ok(await post(cashier, '/bar/member/sms-send', { cardId, scene: 'member_pay' }), '按cardId发验证码')
  assert.ok(sms && sms.expiresIn > 0, '按cardId发验证码应成功')

  // P1-8：新建禁收银核销的商品券模板（allowCashier=false）并发放，验证 /coupons?cardId=... 返回 allowCashier=false
  const tplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '仅扫码核销赠饮', couponType: 1, totalStock: 100,
    items: [{ productId: prod1, quantity: 1 }],
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    allowScan: true, allowWaiter: true, allowCashier: false, enabled: true,
  }), '建allowCashier=false模板')
  ok(await post(A, '/bar/member/coupon-issue', {
    cardId, items: [{ templateId: tplId, quantity: 1 }], requestId: rid('p18-iss'),
  }), '发券')
  const cs = ok(await get(cashier, '/bar/member/coupons', { cardId }), '按cardId查券')
  const hit = cs.find((x) => x.templateId === tplId)
  assert.ok(hit, '按cardId应查到刚发的券')
  assert.equal(hit.allowCashier, false, 'coupons 接口必须返回模板 allowCashier 字段')
})

test('P0-3：商品上下架仅改 bar_product.status，严禁复活曾单独停用的子规格', async () => {
  const pid = ok(await post(A, '/bar/product/create', {
    categoryId: catId, name: '多规格威士忌', price: 10000,
    skus: [
      { name: '单杯', price: 10000, isDefault: true, sellable: true },
      { name: '废弃低价杯', price: 1000, isDefault: false, sellable: true },
    ],
  }), '新建双规格商品')
  const beforeUpd = ok(await get(A, '/bar/product/get', { id: pid }), '读取初始双规格')
  const keepSku = beforeUpd.skus.find((s) => s.name === '单杯')
  assert.ok(keepSku, '应有单杯规格')
  // 编辑商品移除「废弃低价杯」，使其在 bar_product_sku 中被软停用（status=2）
  ok(await put(A, '/bar/product/update', {
    id: pid, categoryId: catId, name: '多规格威士忌', price: 10000,
    skus: [{ id: keepSku.id, name: '单杯', price: 10000, isDefault: true, sellable: true }],
  }), '软停用废弃低价杯')

  // 批量下架 -> 批量恢复上架
  ok(await post(A, '/bar/product/batch-update', { productIds: [pid], status: 2 }), '批量下架')
  ok(await post(A, '/bar/product/batch-update', { productIds: [pid], status: 0 }), '批量恢复上架')

  const detail = ok(await get(A, '/bar/product/get', { id: pid }), '读取商品详情')
  const revived = (detail.skus || []).find((s) => s.name === '废弃低价杯')
  assert.equal(revived, undefined, '商品恢复上架后绝不可复活曾停用的子规格')
  assert.equal((detail.skus || []).length, 1, '应仅保留在售的 1 个规格')
})

test('P1-1 & P1-7：并发同 rid 手动发券幂等不误报冲突；2B 多品券第 2 项同样标「券」', async () => {
  const phone = '13900137766'
  const cardId = ok(await post(A, '/bar/member/create', { phone, name: '多品券客人' }), '建会员卡')
  const tplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '双酒打包礼券', couponType: 1, totalStock: 100,
    items: [{ productId: prod1, quantity: 1 }, { productId: prod2, quantity: 1 }],
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), '建2B双品模板')

  // P1-1：并发两个相同 requestId 发券
  const sameRid = rid('p11-conc')
  const [r1, r2] = await Promise.all([
    post(A, '/bar/member/coupon-issue', { cardId, items: [{ templateId: tplId, quantity: 1 }], requestId: sameRid }),
    post(A, '/bar/member/coupon-issue', { cardId, items: [{ templateId: tplId, quantity: 1 }], requestId: sameRid }),
  ])
  assert.equal(r1.code, 0, `并发发券1应成功: ${r1.msg}`)
  assert.equal(r2.code, 0, `并发发券2应幂等成功不误报冲突: ${r2.msg}`)

  const coupons = ok(await get(A, '/bar/member/coupons', { phone }), '查发出的券')
  const myCoupons = coupons.filter((c) => c.templateId === tplId)
  assert.equal(myCoupons.length, 1, '并发同 rid 只能发出 1 张券')

  // P1-7：核销双品券 -> 订单内两件商品均须标 memberCoupon=true
  const oid = ok(await post(A, '/bar/order/open', { tableId: tables[3], guests: 2 }), '开桌4')
  ok(await post(A, '/bar/order/groupon-scan-verify', { orderId: oid, code: myCoupons[0].code, requestId: rid('p17-ver') }), '核销双品券')
  const detail = ok(await get(A, '/bar/order/get', { id: oid }), '拉桌4详情')
  const allItems = detail.batches.flatMap((b) => b.items)
  const tagged = allItems.filter((it) => it.memberCoupon && it.memberCouponCode === myCoupons[0].code)
  assert.equal(tagged.length, 2, '2B 双品商品券核销后两件商品都必须标 memberCoupon=true 且带券码')
})

test('P1-3 & P1-4：待补差取消换品不超卖估清；默认子杯估清的套餐换品提交即拦截', async () => {
  // 设 prod1 限量估清 5 份
  const p1Info = ok(await get(A, '/bar/product/get', { id: prod1 }), '拉prod1详情')
  const p1SkuId = p1Info.skus[0].id
  ok(await post(A, '/bar/soldout/set', { skuId: p1SkuId, mode: 2, qty: 5 }), '设prod1限量5份')

  // 开桌5，点 2 份 prod1（剩 3 份）并结清这 2 份
  const oid = ok(await post(A, '/bar/order/open', { tableId: tables[4], guests: 2 }), '开桌5')
  ok(await post(A, '/bar/order/place', { orderId: oid, items: [{ productId: prod1, quantity: 2 }], requestId: rid('p13-pl') }), '点2份prod1')
  let d = ok(await get(A, '/bar/order/get', { id: oid }), '拉桌5详情')
  const item1 = d.batches[0].items[0]
  ok(await post(A, '/bar/pay/pay', { orderId: oid, method: 3, amount: 10000, itemIds: [item1.id], clearTable: false, requestId: rid('p13-pay') }), '按品付清prod1')

  // 店主把已付 2 份 prod1（100元）换成 1 份 prodHigh（200元）-> 进入待补差（needDiffPay=true）
  const swapRes = ok(await post(A, '/bar/approval/swap-submit', {
    itemIds: [item1.id],
    newItems: [{ productId: prodHigh, quantity: 1 }], reason: '升级威士忌',
  }), '提交升价换品进待补差')
  assert.equal(swapRes.mode, 'swapped_diff', '升价换品应进入待补差')
  d = ok(await get(A, '/bar/order/get', { id: oid }), '查升价换品后桌单')
  const pendingNew = d.batches.flatMap((b) => b.items).find((x) => x.productId === prodHigh && x.swapDiffPending)
  assert.ok(pendingNew, '应生成待补差新行')
  // 取消待补差换品 -> prod1 估清余量应仍为 3（绝不可因为挂起前提前回补变成 5 致超卖！）
  ok(await post(A, '/bar/approval/cancel-swap-diff', { itemId: pendingNew.id }), '取消待补差换品')
  const p1After = ok(await get(A, '/bar/product/get', { id: prod1 }), '查商品估清余量')
  assert.equal(p1After.skus[0].remainQty, 3, '取消待补差换品后原品估清余量必须仍为 3，绝不提前回补致超卖')

  // P1-4：建套餐包含 prod2，将 prod2 估清 -> 提交换入该套餐必须立即拦截
  const comboId = ok(await post(A, '/bar/product/create', {
    categoryId: catId, name: '双饮套餐', productType: 1, price: 15000,
    comboGroups: [{ name: '固定酒水', groupType: 1, pickQty: 0, items: [{ productId: prod2, qty: 1 }] }],
  }), '建店内套餐')
  const p2Info = ok(await get(A, '/bar/product/get', { id: prod2 }), '拉prod2详情')
  ok(await post(A, '/bar/soldout/set', { skuId: p2Info.skus[0].id, mode: 1 }), '估清prod2')
  fail(await post(A, '/bar/approval/swap-submit', {
    itemIds: [item1.id],
    newItems: [{ productId: comboId, quantity: 1 }], reason: '换估清套餐',
  }), '默认子杯已估清的套餐必须在 submitSwap 阶段立即拦截')

  // 清理估清
  ok(await post(A, '/bar/soldout/clear-all', {}), '清估清')
})

test('P1-5 & P1-6：txn-query 按套餐子杯名检索不漏单；删等级后办卡与改级必须拦截悬空等级', async () => {
  // P1-6：保存 V0/V1/V2，删除 V2，再尝试 create/card-update 指向 V2 均应报错
  ok(await post(A, '/bar/member/levels-save', {
    levels: [
      { levelCode: 'V0', name: '普通', sort: 0, upgradeMode: 0, upgradeThreshold: 0, priceType: 0, discountRate: 100, enabled: true },
      { levelCode: 'V1', name: '银卡', sort: 1, upgradeMode: 1, upgradeThreshold: 50000, priceType: 1, discountRate: 95, enabled: true },
      { levelCode: 'V2', name: '金卡', sort: 2, upgradeMode: 1, upgradeThreshold: 100000, priceType: 1, discountRate: 90, enabled: true },
    ],
  }), '保存三级会员等级')
  ok(await post(A, '/bar/member/level-delete', { levelCode: 'V2' }), '删除V2等级')
  fail(await post(A, '/bar/member/create', { phone: '13900135544', name: '悬空测试', levelCode: 'V2' }), '已删等级办卡必须拦截')

  const phone = '13900134433'
  const cardId = ok(await post(A, '/bar/member/create', { phone, name: '查单会员', levelCode: 'V0' }), '建V0卡')
  fail(await post(A, '/bar/member/card-update', { cardId, levelCode: 'V2' }), '已删等级改级必须拦截')

  // P1-5：建带子杯 prod2 的套餐，会员卡结账后用子杯名「科罗娜特饮」查 txn-query 必须命中！
  ok(await post(A, '/bar/member/topup', { cardId, principal: 50000, payMethod: 1, requestId: rid('p15-tp') }), '会员充值500元')
  const comboId = ok(await post(A, '/bar/product/create', {
    categoryId: catId, name: '尊享双杯组', productType: 1, price: 12000,
    comboGroups: [{ name: '固定酒水', groupType: 1, pickQty: 0, items: [{ productId: prod2, qty: 1 }] }],
  }), '建查单套餐')
  const oid = ok(await post(A, '/bar/order/open', { tableId: tables[5], guests: 2 }), '开桌6')
  ok(await post(A, '/bar/order/place', { orderId: oid, items: [{ productId: comboId, quantity: 1 }], requestId: rid('p15-pl') }), '点套餐')
  ok(await post(A, '/bar/member/pay', { orderId: oid, cardId, amount: 12000, requestId: rid('p15-pay') }), '会员卡结账')

  const rowsByChild = ok(await get(A, '/bar/member/txn-query', { productName: '科罗娜特饮' }), '按套餐子杯名查交易记录')
  assert.ok(rowsByChild.some((r) => r.orderId === oid), '按套餐子杯名搜索必须命中该会员消费单')
  const rowsByParent = ok(await get(A, '/bar/member/txn-query', { productName: '尊享双杯组' }), '按套餐父名查交易记录')
  assert.ok(rowsByParent.some((r) => r.orderId === oid), '按套餐父名搜索必须命中该会员消费单')
})

test('rc3 复核闭环：void-item 未出票同 rid 重试防双退 + 补差付清回补原未出品估清 + 跨卡并发充值/改级零死锁', async () => {
  // 1) P1-2 残余：/bar/order/void-item 对 quantity=2 的 prepay=true 单品同 requestId 重试 2 次，只能退 1 份绝不双退
  const tVoid = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'Z', start: 1, count: 2, seats: 4 }), '建rc3测试桌')
  const oidV = ok(await post(A, '/bar/order/open', { tableId: tVoid[0], guests: 2 }), '开桌Z1')
  ok(await post(A, '/bar/order/place', { orderId: oidV, prepay: true, items: [{ productId: prod1, quantity: 2 }], requestId: rid('rc3-pl') }), '点2份未出票prod1')
  let dV = ok(await get(A, '/bar/order/get', { id: oidV }), '拉Z1详情')
  const vItem = dV.batches[0].items[0]
  const sameVoidRid = rid('rc3-vr')
  ok(await post(A, '/bar/order/void-item', { itemId: vItem.id, quantity: 1, reason: '客人减1份', requestId: sameVoidRid }), '第1次void-item')
  ok(await post(A, '/bar/order/void-item', { itemId: vItem.id, quantity: 1, reason: '客人减1份', requestId: sameVoidRid }), '同rid重试void-item必须幂等')
  dV = ok(await get(A, '/bar/order/get', { id: oidV }), '复查Z1详情')
  assert.equal(dV.batches[0].items[0].voidQuantity, 1, '同 rid 重试 void-item 绝不可双退成 2 份')

  // 2) P1-3 残余：等叫(held=true)已付限量商品换高价商品进待补差，客人付清补差款后原未出品估清必须回补（不永久吞库存）
  const p1Info = ok(await get(A, '/bar/product/get', { id: prod1 }), '拉prod1详情')
  const p1SkuId = p1Info.skus[0].id
  ok(await post(A, '/bar/soldout/set', { skuId: p1SkuId, mode: 2, qty: 5 }), '设prod1限量5份')
  const oidS = ok(await post(A, '/bar/order/open', { tableId: tVoid[1], guests: 2 }), '开桌Z2')
  ok(await post(A, '/bar/order/place', { orderId: oidS, items: [{ productId: prod1, quantity: 2, hold: true }], requestId: rid('rc3-hs') }), '点2份等叫prod1(余3)')
  assert.equal(ok(await get(A, '/bar/product/get', { id: prod1 }), '下单后余量').skus[0].remainQty, 3)
  let dS = ok(await get(A, '/bar/order/get', { id: oidS }), '拉Z2详情')
  const heldItem = dS.batches[0].items[0]
  ok(await post(A, '/bar/pay/pay', { orderId: oidS, method: 3, amount: 10000, itemIds: [heldItem.id], clearTable: false, requestId: rid('rc3-hp') }), '按品付清2份等叫prod1')
  const sw = ok(await post(A, '/bar/approval/swap-submit', {
    itemIds: [heldItem.id], newItems: [{ productId: prodHigh, quantity: 1 }], reason: '补差升威士忌',
  }), '升价换品进待补差')
  assert.equal(sw.mode, 'swapped_diff')
  // 待补差挂起时余量仍为 3（防取消超卖）
  assert.equal(ok(await get(A, '/bar/product/get', { id: prod1 }), '挂起期余量').skus[0].remainQty, 3)
  // 客人付清 100 元补差款 -> 原等叫未出品的 2 份 prod1 估清必须回补至 5！
  ok(await post(A, '/bar/pay/pay', { orderId: oidS, method: 3, amount: 10000, clearTable: false, requestId: rid('rc3-dp') }), '付清100元补差款')
  assert.equal(ok(await get(A, '/bar/product/get', { id: prod1 }), '补差付清后余量').skus[0].remainQty, 5, '补差付清后原未出品/等叫限量商品估清必须回补')
  ok(await post(A, '/bar/soldout/clear-all', {}), '清估清')

  // 3) 新 P1 死锁回归：双卡并发充值(触发 evaluateAutoUpgrade 共享锁) + 改级(lockAndFindByCode 共享锁) 全部零死锁成功
  const c1 = ok(await post(A, '/bar/member/create', { phone: '13900131111', name: '并发卡1', levelCode: 'V0' }), '建卡1')
  const c2 = ok(await post(A, '/bar/member/create', { phone: '13900132222', name: '并发卡2', levelCode: 'V0' }), '建卡2')
  const resAll = await Promise.all([
    post(A, '/bar/member/topup', { cardId: c1, principal: 60000, payMethod: 1, requestId: rid('rc3-c1') }),
    post(A, '/bar/member/topup', { cardId: c2, principal: 60000, payMethod: 1, requestId: rid('rc3-c2') }),
    post(A, '/bar/member/card-update', { cardId: c1, levelCode: 'V1' }),
    post(A, '/bar/member/card-update', { cardId: c2, levelCode: 'V1' }),
  ])
  for (const r of resAll) {
    assert.equal(r.code, 0, `共享锁并发充值/改级不应死锁报错: ${r.code} ${r.msg}`)
  }
})
