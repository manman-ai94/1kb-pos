// 0.8.0 Hydrogen XHigh 独立审计整改专项回归测试（P0-1 ~ P0-6 + P1-2 + P1-4）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid } from './lib.mjs'

let ctx, A, cashier, waiter
const tables = []
let p1, p2
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const nextTable = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }

before(async () => {
  ctx = await createShops(['A'], 'v80-Audit')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'wine'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'U', start: 1, count: 10, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'U' + (i + 1) }))
  const catId = ok(await post(A, '/bar/category/create', { name: '洋酒' }), '建分类')
  p1 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '尊尼黑牌', price: 10000 }), '酒1-100')
  p2 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '麦卡伦12年', price: 20000 }), '酒2-200')
  cashier = await addStaff(A, '收银员', { canCash: true, discountFloor: 90 })
  waiter = await addStaff(A, '外场小陈', { canCash: false })
})
after(async () => { await ctx.cleanup() })

test('P0-1 组合扫码中途取消待付释放锁定，且后续改用支付宝只收余款不重收', async () => {
  const t = nextTable()
  const orderId = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId, items: [{ productId: p2, quantity: 1 }], requestId: rid() }), '点200')
  const d1 = ok(await get(A, '/bar/order/get', { id: orderId }), '查单1')
  const item = d1.batches[0].items[0]

  // 现金 80 + 微信 120
  const mix = ok(await post(A, '/bar/pay/pay-items-mixed', {
    orderId, itemIds: [item.id], cashAmount: 8000, otherMethod: 1, requestId: rid(),
  }), '现金80+微信120')
  assert.equal(mix.scanAmount, 12000)

  // 中途取消微信待付
  ok(await post(A, '/bar/pay/cancel-pending', { id: mix.scanPaymentId }), '取消待付微信')

  // 改用支付宝按单付清余款 -> 只能收 120 元（绝不重收 200 元！）
  const aliPayId = ok(await post(A, '/bar/pay/pay-items', {
    orderId, method: 2, itemIds: [item.id], requestId: rid(),
  }), '支付宝付余款')
  ok(await post(A, '/bar/pay/fake-confirm', { id: aliPayId, method: 2 }), '模拟支付宝到账')

  const info = ok(await get(A, '/bar/pay/info', { orderId }), '查账')
  assert.equal(info.paid, 20000, '总实收精确 200 元')
  assert.equal(info.normalDue, 0)
  const d2 = ok(await get(A, '/bar/order/get', { id: orderId }), '查单2')
  assert.equal(d2.batches[0].items[0].paidMark, true)
  assert.equal(d2.batches[0].items[0].paidMethod, 'cash+ali', '回显现金+支付宝')
})

test('P0-2 主单并入同桌拼台子单自动提拔子单占住 open_key，禁止同桌重复开台', async () => {
  const t = nextTable()
  const mainId = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开主单')
  ok(await post(A, '/bar/order/place', { orderId: mainId, items: [{ productId: p1, quantity: 1 }], requestId: rid() }), '主单点100')
  const subId = ok(await post(A, '/bar/order/sub-open', { id: mainId, guests: 2 }), '开拼台子单')
  ok(await post(A, '/bar/order/place', { orderId: subId, items: [{ productId: p2, quantity: 1 }], requestId: rid() }), '子单点200')

  // 主单直接并入同桌拼台子单
  ok(await post(A, '/bar/order/merge', { fromId: mainId, toId: subId }), '主单并入同桌子单')

  // 此时 subId 必须已被提拔占住该桌 open_key，任何人在同一桌重复开台必须被拒
  const dupOpen = await post(A, '/bar/order/open', { tableId: t.id, guests: 2 })
  assert.notEqual(dupOpen.code, 0, '子单占主位后严禁同桌重复开台')

  const list = ok(await get(A, '/bar/order/open-list'), '查在座')
  const onT = list.filter((x) => x.tableId === t.id)
  assert.equal(onT.length, 1)
  assert.equal(onT[0].id, subId)
  assert.equal(onT[0].subNo, 0, '子单已升为主单 subNo=0')
})

test('P0-5 setWipeAmount 严禁越权改他人减免，大额抹零维护 manualFloor', async () => {
  const t = nextTable()
  const orderId = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId, items: [{ productId: p2, quantity: 1 }], requestId: rid() }), '点200')

  // 老板抹零 50 元（5000 分）
  ok(await post(A, '/bar/pay/wipe-amount', { orderId, amount: 5000 }), '老板抹零50')

  // 权限更低的收银员传 amount=100（1元）企图篡改老板的减免 -> 必须拦截
  const tampered = await post(cashier, '/bar/pay/wipe-amount', { orderId, amount: 100 })
  assert.notEqual(tampered.code, 0, '低权限员工不得改写老板的减免')

  // 老板自己改为 0 取消成功
  ok(await post(A, '/bar/pay/wipe-amount', { orderId, amount: 0 }), '老板取消抹零')
})

test('P0-6 同桌多单时对 Batch1 会员卡部分扣款 60 元：Batch1 余款精确 40 元，现金付清后保留组合渠道 mix', async () => {
  const t = nextTable()
  const phone = '13922223333'
  ok(await post(A, '/bar/member/topup', { phone, name: '周总', principal: 50000, gift: 0, payMethod: 1, requestId: rid() }), '充值500')
  const card = ok(await get(A, '/bar/member/find', { phone }), '查卡')

  const orderId = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId, items: [{ productId: p1, quantity: 1 }], requestId: rid() }), 'Batch1-100')
  ok(await post(A, '/bar/order/place', { orderId, items: [{ productId: p1, quantity: 1 }], requestId: rid() }), 'Batch2-100')
  const d1 = ok(await get(A, '/bar/order/get', { id: orderId }), '查单1')
  const item1 = d1.batches[0].items[0]
  const item2 = d1.batches[1].items[0]

  // 对 Batch1 自定义会员卡部分扣 60 元
  const sms = ok(await post(A, '/bar/member/sms-send', { phone, scene: 'member_pay' }), '发验证码')
  ok(await post(A, '/bar/member/pay', {
    orderId, cardId: card.id, amount: 6000, itemIds: [item1.id], smsCode: sms.mockCode, requireSms: true, requestId: rid(),
  }), 'Batch1会员卡部分扣60')

  // 对 Batch1 剩余金额用现金按单付清 -> 必须只收 40 元（绝不重收 100 元侵占 Batch2！）
  ok(await post(A, '/bar/pay/pay-items', { orderId, method: 3, itemIds: [item1.id], requestId: rid() }), 'Batch1现金付余款40')

  const info = ok(await get(A, '/bar/pay/info', { orderId }), '查账')
  assert.equal(info.paid, 10000, 'Batch1 实收精确 100 元（60卡+40现）')
  assert.equal(info.normalDue, 10000, 'Batch2 仍待付精确 100 元')
  const d2 = ok(await get(A, '/bar/order/get', { id: orderId }), '查单2')
  assert.equal(d2.batches[0].items[0].paidMark, true)
  assert.equal(d2.batches[0].items[0].paidMethod, 'mix', '必须保留会员卡+现金组合渠道标识')
  assert.equal(d2.batches[1].items[0].paidMark, false, 'Batch2 未被误标已付')
})

test('P1-2 拼台非法手机号拦截 & P1-4 批量存酒校验 productId 与绑定 orderId 防超存', async () => {
  const t = nextTable()
  const orderId = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  const badSub = await post(A, '/bar/order/sub-open', { id: orderId, reservePhone: '12345' })
  assert.notEqual(badSub.code, 0, '拼台非法手机号必须报错')

  ok(await post(A, '/bar/order/place', { orderId, items: [{ productId: p2, quantity: 1 }], requestId: rid() }), '点1瓶麦卡伦')

  // 缺 productId 手输酒名拦截
  const noPid = await post(A, '/bar/wine/store-batch', {
    customerPhone: '13955556666',
    items: [{ productName: '随便手输酒', count: 1 }],
    requestId: rid(),
  })
  assert.notEqual(noPid.code, 0, '禁无 productId 手输酒名')

  // 绑定 orderId 超存（点了1瓶要存2瓶）拦截
  const overStore = await post(A, '/bar/wine/store-batch', {
    orderId,
    customerPhone: '13955556666',
    items: [{ productId: p2, fromOrder: true, count: 2 }],
    requestId: rid(),
  })
  assert.notEqual(overStore.code, 0, '绑定订单时不得超存')

  // 正常存 1 瓶成功并带上来源桌号
  const storedIds = ok(await post(A, '/bar/wine/store-batch', {
    orderId,
    customerPhone: '13955556666',
    items: [{ productId: p2, fromOrder: true, count: 1 }],
    requestId: rid(),
  }), '正常关联桌台存1瓶')
  assert.equal(storedIds.length, 1)
  const w = ok(await get(A, '/bar/wine/get', { id: storedIds[0] }), '查存酒详情')
  assert.equal(w.tableNo, t.no, '存酒记录必须绑定来源桌号')
})

test('P0-3 默认不自动清台下 pending_clear 必须返回 open-details 完整明细，且支持手动清台', async () => {
  const t = nextTable()
  const orderId = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(A, '/bar/order/place', { orderId, items: [{ productId: p1, quantity: 1 }], requestId: rid() }), '点100')
  // clearTable=false 结清，进入 STATUS_PAID + on_table=true（pending_clear）
  ok(await post(A, '/bar/pay/pay', { orderId, method: 3, amount: 10000, clearTable: false, requestId: rid() }), '现金结清留桌')

  const details = ok(await get(A, '/bar/order/open-details'), '取在桌全量详情')
  const hit = details.find((d) => d.id === orderId)
  assert.ok(hit, 'pending_clear 订单必须出现在 open-details 里，不能被过滤掉')
  assert.equal(hit.settled, true)
  assert.equal(hit.batches.length, 1, 'pending_clear 必须带回完整商品轮次明细')

  // 手动清台应顺畅放空桌台
  ok(await post(A, '/bar/order/clear', { orderId }), '手动清台')
  const after = ok(await get(A, '/bar/order/open-list'), '查清台后')
  assert.equal(after.some((o) => o.id === orderId), false, '清台后桌台恢复空台')
})

test('P0-4 低消桌已付全退品：审核通过不自动关单 → 免低消暴露 overpaid → 手动原路退款 → 顺利撤台', async () => {
  const t = nextTable()
  const orderId = ok(await post(A, '/bar/order/open', { tableId: t.id, guests: 2, minSpend: 20000 }), '开低消200桌')
  ok(await post(A, '/bar/order/place', { orderId, items: [{ productId: p2, quantity: 1 }], requestId: rid() }), '点200酒')
  const d1 = ok(await get(A, '/bar/order/get', { id: orderId }), '查单1')
  const item = d1.batches[0].items[0]
  // 按单现金付清 200 元（保留 STATUS_OPEN）
  const payId = ok(await post(A, '/bar/pay/pay-items', { orderId, method: 3, itemIds: [item.id], requestId: rid() }), '付清200')

  // 0.9.2 #6 老板直接退品免审批 -> 虽有低消 200 补齐 remaining=0，但因 allowOverpaid=true 绝不可自动关成 STATUS_PAID
  const sub = ok(await post(A, '/bar/order/void-submit', { itemId: item.id, quantity: 1, reason: '客人临时离开', requestId: rid() }), '直接全退')
  assert.equal(sub.mode, 'voided')

  const d2 = ok(await get(A, '/bar/order/get', { id: orderId }), '查单2')
  assert.equal(d2.status, 0, '低消桌全退后必须保持 STATUS_OPEN，严禁自动关单锁死')
  assert.equal(d2.overpaid, 0, '未免低消前低消占用已付')

  // 免除低消 -> 立即暴露 200 元待退金额
  ok(await post(A, '/bar/pay/min-waive', { orderId, waived: true }), '免除低消')
  const d3 = ok(await get(A, '/bar/order/get', { id: orderId }), '查单3')
  assert.equal(d3.overpaid, 20000, '免低消后立即暴露 overpaid=200 元')

  // 手动原路退回 200 元现金 -> 撤台彻底闭环
  ok(await post(A, '/bar/pay/refund', { paymentId: payId, amount: 20000, reason: '全退原路退现金', requestId: rid() }), '原路退200')
  ok(await post(A, '/bar/shop-setting/params', { postpayAllowCancel: true }), '允许全退后结单撤台')
  ok(await post(A, '/bar/order/cancel', { id: orderId }), '退清后顺利撤台')
})

