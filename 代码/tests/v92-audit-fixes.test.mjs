// 0.9.2 Opus 5.5 红队审计 P0/P1 全覆盖回归测试
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid } from './lib.mjs'

const WX = 1
const CASH = 3
let ctx, A, waiter, voidOnly, fullStaff
let p100, p200, gSet
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const nextTable = () => { const t = tables.shift(); assert.ok(t, '桌台不够'); return t }

before(async () => {
  ctx = await createShops(['A'], 'v92_audit')
  ;({ A } = ctx.shops)
  const area = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId: area, prefix: 'R', start: 1, count: 12, seats: 4 }), '建桌')
  ids.forEach((id, i) => tables.push({ id, no: 'R' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p100 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '单杯100', price: 10000 }), '建100')
  p200 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '双杯200', price: 20000 }), '建200')
  gSet = ok(await post(A, '/bar/groupon/create', {
    name: '美团双人套餐',
    platform: 1,
    type: 1,
    price: 19800,
    contents: [{ productIds: [p100], qty: 2 }],
  }), '建唯一团购套餐')
  waiter = await addStaff(A, '普通外场', { canCash: false })
  voidOnly = await addStaff(A, '仅退品员', { canCash: false, canVoid: true, giftCap: 10000 })
  fullStaff = await addStaff(A, '收银主管', { canCash: true, canVoid: true, canRefund: true, canGift: true, giftCap: 10000 })
  await setModules(ctx.root, A, ['member', 'perf'])
})
after(async () => { await ctx.cleanup() })

test('P0-1 直退幂等：同 requestId 连续提交两次只退 1 杯、只退 1 次款', async () => {
  const t = nextTable()
  const o = ok(await post(fullStaff, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(fullStaff, '/bar/order/place', { orderId: o, items: [{ productId: p100, quantity: 3 }], requestId: rid() }), '点3杯')
  const it = ok(await get(fullStaff, '/bar/order/get', { id: o }), '查单').batches[0].items[0]
  // 先预付 300 元（不结清留 open，允许退 1 杯）
  ok(await post(fullStaff, '/bar/pay/pay', { orderId: o, method: CASH, amount: 25000, clearTable: false, requestId: rid() }), '先付250')

  const sameRid = rid()
  const r1 = ok(await post(fullStaff, '/bar/order/void-submit', {
    itemId: it.id, quantity: 1, reason: '少上一杯', requestId: sameRid, autoRefund: true,
  }), '首次退1杯')
  const r2 = ok(await post(fullStaff, '/bar/order/void-submit', {
    itemId: it.id, quantity: 1, reason: '少上一杯', requestId: sameRid, autoRefund: true,
  }), '重复提交同requestId')
  assert.equal(r1.requestId, r2.requestId, '幂等重放必须返回同一请求 ID')
  assert.equal(r1.refundedAmount, r2.refundedAmount, '幂等重放退款额一致')
  const after = ok(await get(fullStaff, '/bar/order/get', { id: o }), '查退后')
  assert.equal(after.batches[0].items[0].voidQuantity, 1, '绝不能重复退成2杯')
  const info = ok(await get(fullStaff, '/bar/pay/info', { orderId: o }), '查余款')
  assert.equal(info.paid, 20000, '只退了超收的 50 元，绝不能双倍退款')
})

test('P0-2 & P0-3 8折单直退按折后实付封顶，且拦截跨单 paymentId 与超额 refundSplits', async () => {
  const t1 = nextTable()
  const t2 = nextTable()
  const o1 = ok(await post(A, '/bar/order/open', { tableId: t1.id, guests: 2 }), '开R2')
  const o2 = ok(await post(A, '/bar/order/open', { tableId: t2.id, guests: 2 }), '开R3')
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: p100, quantity: 1 }, { productId: p200, quantity: 1 }], requestId: rid() }), 'R2点300')
  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: p200, quantity: 1 }], requestId: rid() }), 'R3点200')
  // R3 付 200
  const pOtherId = ok(await post(A, '/bar/pay/pay', { orderId: o2, method: CASH, amount: 20000, clearTable: false, requestId: rid() }), 'R3付200')
  // R2 打 8 折（300 -> 240）并收现金 240 留桌
  ok(await post(A, '/bar/pay/discount', { orderId: o1, discountRate: 80, reduceAmount: 0, reason: '老客8折' }), 'R2打8折')
  const pSelfId = ok(await post(A, '/bar/pay/pay', { orderId: o1, method: CASH, amount: 24000, clearTable: false, requestId: rid() }), 'R2付240留桌')

  const items1 = ok(await get(A, '/bar/order/get', { id: o1 }), '查R2').batches[0].items
  const it100 = items1.find((x) => x.productId === p100)
  const it200 = items1.find((x) => x.productId === p200)

  // P0-3a：试图在 R2 退品里传 R3 的 paymentId -> 必须拦截
  const crossBad = await post(A, '/bar/order/void-submit', {
    itemId: it100.id, quantity: 1, reason: '测试跨单', requestId: rid(), autoRefund: true,
    refundSplits: [{ paymentId: pOtherId, amount: 8000 }],
  })
  assert.notEqual(crossBad.code, 0, '严禁退品借道退别的单的收款流水')

  // P0-3b：试图按原价 100 退款（8折实付仅 80） -> 必须拦截
  const overBad = await post(A, '/bar/order/void-submit', {
    itemId: it100.id, quantity: 1, reason: '测试超额', requestId: rid(), autoRefund: true,
    refundSplits: [{ paymentId: pSelfId, amount: 10000 }],
  })
  assert.notEqual(overBad.code, 0, '8折单退100元酒传100元splits必须被折后上限拦截')

  // P0-2：正常直退 autoRefund=true -> 后端精准按折后实付退 80 元（不是 100 元！），且自动恢复已结清态
  const good = ok(await post(A, '/bar/order/void-submit', {
    itemId: it100.id, quantity: 1, reason: '8折退单杯', requestId: rid(), autoRefund: true,
  }), '8折单正常直退')
  assert.equal(good.mode, 'voided_refunded')
  assert.equal(good.refundedAmount, 8000, '8折单退原价100的酒，实退必须精准等于折后80元')
  const info1 = ok(await get(A, '/bar/pay/info', { orderId: o1 }), '查R2退后')
  assert.equal(info1.payable, 16000)
  assert.equal(info1.paid, 16000)
  assert.equal(info1.status, 1, 'P1-4：退完配平自动恢复已结清态')
  assert.ok(it200.id)
})

test('P0-5 无退款权外场严禁转出已付款/已结清订单', async () => {
  const t1 = nextTable()
  const t2 = nextTable()
  const o1 = ok(await post(A, '/bar/order/open', { tableId: t1.id, guests: 2, staffId: A.userId }), '开R4')
  const o2 = ok(await post(waiter, '/bar/order/open', { tableId: t2.id, guests: 2, staffId: waiter.userId }), '外场开R5')
  const b1 = ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: p200, quantity: 1 }], requestId: rid() }), 'R4点200')
  ok(await post(A, '/bar/pay/pay', { orderId: o1, method: CASH, amount: 20000, clearTable: false, requestId: rid() }), 'R4结清留桌')

  const bad = await post(waiter, '/bar/order/transfer-batch', { batchId: b1, targetOrderId: o2 })
  assert.notEqual(bad.code, 0, '无退款/反结账权的普通店员严禁私转已付款订单抢业绩')
})

test('P0-7 + P0-8 + FE-P0-3 商品券退品不刷赠额、无权/4位尾号禁查券、无效1K券码绝不回落成团购实收', async () => {
  // 配置送券档位
  ok(await post(A, '/bar/member/presets-save', {
    presets: [{ principal: 100000, gift: 0, tag: '送酒', giftCoupons: [{ productId: p100, quantity: 1, validDays: 30 }] }],
  }), '配赠券档位')
  const phone = '13977778888'
  ok(await post(fullStaff, '/bar/member/topup', {
    phone, name: '周总', principal: 100000, gift: 0, payMethod: WX, requestId: rid(),
  }), '充值发券')

  // P0-8：普通外场无收银权禁查券；收银员用4位尾号查返回空，用11位手机号查成功
  const noPerm = await get(waiter, '/bar/member/coupons', { phone })
  assert.notEqual(noPerm.code, 0, '无收银权限员工禁止查会员商品券')
  const tailList = ok(await get(fullStaff, '/bar/member/coupons', { phone: '8888' }), '4位尾号查询')
  assert.equal(tailList.length, 0, '严禁通过4位尾号枚举他人核销码')
  const fullList = ok(await get(fullStaff, '/bar/member/coupons', { phone }), '11位手机号精确查券')
  assert.equal(fullList.length, 1)
  const code = fullList[0].code

  // 开台
  const t = nextTable()
  const o = ok(await post(fullStaff, '/bar/order/open', { tableId: t.id, guests: 2 }), '开R6')

  // FE P0-3：输入不存在的 1K 券码（哪怕门店只有 1 个团购套餐），必须报券不存在，绝不回落记成虚假团购营收！
  const bad1k = await post(fullStaff, '/bar/order/groupon-scan-verify', { orderId: o, code: '1KNOTEXIST', requestId: rid() })
  assert.equal(bad1k.code, 1100049030, '无效 1K 券码必须报系统商品券不存在，严禁回落团购')
  const checkAfterBad = ok(await get(fullStaff, '/bar/order/get', { id: o }), '查单确认无假团购')
  assert.equal(checkAfterBad.amount, 0)
  assert.equal(checkAfterBad.batches.length, 0)

  // P0-7：fullStaff 先手动送 1 杯 100（花满 100 元赠额上限），再核销券（免额），再退掉券商品 -> 赠额必须仍满 100 元，绝不能被退券回补出额外额度！
  ok(await post(fullStaff, '/bar/order/place', { orderId: o, items: [{ productId: p100, quantity: 2 }], requestId: rid() }), '点2杯100')
  const paidIt = ok(await get(fullStaff, '/bar/order/get', { id: o }), '查单').batches[0].items[0]
  ok(await post(fullStaff, '/bar/order/gift-item', { itemId: paidIt.id, quantity: 1, reason: '花满赠额', requestId: rid() }), '手动送1杯占满100额度')
  const scanRes = ok(await post(fullStaff, '/bar/order/groupon-scan-verify', { orderId: o, code, requestId: rid() }), '核销系统商品券')
  ok(await post(fullStaff, '/bar/order/void-submit', { itemId: scanRes.itemId, quantity: 1, part: 'gift', reason: '客人不要退券酒', requestId: rid() }), '退掉券核销的商品')
  // 再次尝试手动送第 2 杯 -> 若赠额被错误回补就会成功，正确行为必须报超额拦截！
  const overGift = await post(fullStaff, '/bar/order/gift-item', { itemId: paidIt.id, quantity: 1, reason: '试图白嫖回补额度', requestId: rid() })
  assert.notEqual(overGift.code, 0, '退掉商品券赠品绝不可回补员工本班赠送额度')
})

test('P1-2 在座已结清台无权外场提审退品，老板审批通过可正常重开并退品', async () => {
  const t = nextTable()
  const o = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开R7')
  ok(await post(A, '/bar/order/place', { orderId: o, items: [{ productId: p100, quantity: 1 }], requestId: rid() }), '点100')
  ok(await post(A, '/bar/pay/pay', { orderId: o, method: CASH, amount: 10000, clearTable: false, requestId: rid() }), '结清留桌')
  const it = ok(await get(A, '/bar/order/get', { id: o }), '查单').batches[0].items[0]
  const sub = ok(await post(waiter, '/bar/order/void-submit', { itemId: it.id, quantity: 1, reason: '无权挂审', requestId: rid() }), '外场挂审')
  assert.equal(sub.mode, 'pending')
  // 老板审批通过 -> 自动重开并退品，绝不报 ORDER_NOT_OPEN！
  ok(await post(A, '/bar/order/void-approve', { requestId: sub.requestId, approve: true }), '老板同意在座已结清台挂审')
  const after = ok(await get(A, '/bar/order/get', { id: o }), '查退后')
  assert.equal(after.batches[0].items[0].voidQuantity, 1)
  assert.equal(after.status, 0, '重开退品后多付100等待退款')
})

test('P0-2 包厢低消1000消费1200已付1200直退300：按低消封顶只退200且自动重结（绝不漏退100）', async () => {
  const t = nextTable()
  const o = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 6, minSpend: 100000 }), '开低消1000包厢')
  ok(await post(A, '/bar/order/place', {
    orderId: o,
    items: [{ productId: p200, quantity: 4 }, { productId: p100, quantity: 1 }],
    requestId: rid(),
  }), '点900')
  ok(await post(A, '/bar/order/place', {
    orderId: o,
    items: [{ productId: p100, quantity: 3 }],
    requestId: rid(),
  }), '再点300共1200')
  const pId = ok(await post(A, '/bar/pay/pay', { orderId: o, method: CASH, amount: 120000, clearTable: false, requestId: rid() }), '付清1200留桌')
  const d0 = ok(await get(A, '/bar/order/get', { id: o }), '查单')
  const it300 = d0.batches[1].items[0]

  // 试图按原价 300 传 splits -> 必须被含低消上限（最多退 200）拦截！
  const badOver = await post(A, '/bar/order/void-submit', {
    itemId: it300.id, quantity: 3, reason: '试图退破低消', autoRefund: true, requestId: rid(),
    refundSplits: [{ paymentId: pId, amount: 30000 }],
  })
  assert.notEqual(badOver.code, 0, '低消1000包厢付1200退300，绝不可退300破低消底线')

  // 正常直退 -> 精准只退 200，剩余 900酒水 + 100低消差 = 1000，自动恢复已结清态！
  const res = ok(await post(A, '/bar/order/void-submit', {
    itemId: it300.id, quantity: 3, reason: '正常直退300', autoRefund: true, requestId: rid(),
  }), '低消包厢正常直退')
  assert.equal(res.mode, 'voided_refunded')
  assert.equal(res.refundedAmount, 20000, '严格只退超低消的 200 元')
  const info = ok(await get(A, '/bar/pay/info', { orderId: o }), '查退后账目')
  assert.equal(info.paid, 100000)
  assert.equal(info.minDiff, 10000)
  assert.equal(info.remaining, 0)
  assert.equal(info.status, 1, 'P1-1：含低消差但还差=0，自动恢复已结清态')
})
