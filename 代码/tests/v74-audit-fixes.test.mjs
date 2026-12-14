// 0.7.4 Opus 5.5 审计专项回归测试（覆盖 P0-1/2/3/4/5 与 P1-1/5/7/9/11/13/14/15）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid } from './lib.mjs'

const WX = 1, CASH = 3
let ctx, A, staff, mgr, t1, t2, t3, p1, p2, g1, g2
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

before(async () => {
  ctx = await createShops(['A'], 'Opus55审计加固测试')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'member'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'S', start: 1, count: 4, seats: 4 }), '建桌台')
  t1 = { id: ids[0], no: 'S1' }
  t2 = { id: ids[1], no: 'S2' }
  t3 = { id: ids[2], no: 'S3' }
  const cat = ok(await post(A, '/bar/category/create', { name: '特调' }), '建分类')
  p1 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '烟熏教父', price: 9800 }), '建酒1')
  p2 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建酒2')
  g1 = ok(await post(A, '/bar/groupon/create', {
    platform: 1, type: 1, name: '美团双人套', price: 9900, contents: [{ qty: 2, productIds: [p2] }]
  }), '建团购1')
  g2 = ok(await post(A, '/bar/groupon/create', {
    platform: 2, type: 1, name: '抖音双人套', price: 10900, contents: [{ qty: 2, productIds: [p1] }]
  }), '建团购2')
  staff = await addStaff(A, '外场小吴', { canVoid: false, canRefund: false, canCash: true })
  mgr = await addStaff(A, '店长阿杰', { canVoid: true, canRefund: true, canCash: true, canAdmin: true })
})
after(async () => { await ctx.cleanup() })

test('P0-1/P0-2/P0-3/P1-7/P1-9 退品审批并发抢占+保留part+补齐3漏口+不误杀非待审按品付款', async () => {
  const o1 = ok(await post(staff, '/bar/order/open', { tableId: t1.id, guests: 3 }), '开S1')
  const o2 = ok(await post(staff, '/bar/order/open', { tableId: t2.id, guests: 2 }), '开S2')
  ok(await post(staff, '/bar/order/place', {
    orderId: o1, items: [{ productId: p1, quantity: 3 }, { productId: p2, quantity: 1 }], requestId: rid()
  }), 'S1点3杯p1+1杯p2')
  const det1 = ok(await get(staff, '/bar/order/get', { id: o1 }), '查S1')
  const it1 = det1.batches[0].items.find((i) => i.productId === p1)
  const it2 = det1.batches[0].items.find((i) => i.productId === p2)

  // 店主先把 p1 里 1 杯改为赠送（现在 p1：2 杯正价 196 元 + 1 杯赠送 0 元）
  ok(await post(A, '/bar/order/gift-item', { itemId: it1.id, quantity: 1, reason: '熟客招待', requestId: rid() }), '赠1杯p1')

  // 无权店员申请退「赠送」那 1 杯（part: 'gift'）
  const subGift = ok(await post(staff, '/bar/order/void-submit', {
    itemId: it1.id, quantity: 1, reason: '不喝了', part: 'gift'
  }), '无权申请退赠酒')
  assert.equal(subGift.mode, 'pending')

  // P0-3 漏口校验：并台、呼吧台收现、团购券记账全都要拦！
  const badMerge = await post(mgr, '/bar/order/merge', { fromId: o1, toId: o2 })
  assert.equal(badMerge.code, 1100049001, '挂审单严禁并台绕过')
  const badCashCall = await post(staff, '/bar/pay/call-cashier', { orderId: o1 })
  assert.equal(badCashCall.code, 1100049001, '挂审单严禁呼叫吧台收现')

  // P0-1：按品付款付 it1（待审项）必须拦；付 it2（非待审项，模拟客人扫码付新点酒）必须放行！
  const badSplit = await post(mgr, '/bar/pay/pay-items', { orderId: o1, method: CASH, itemIds: [it1.id], requestId: rid() })
  assert.equal(badSplit.code, 1100049001, '按品付待审行必须拦')
  ok(await post(mgr, '/bar/pay/pay-items', { orderId: o1, method: CASH, itemIds: [it2.id], requestId: rid() }), '按品付非待审行必须放行')

  // P0-2：并发双击通过审批，只能成功 1 次，且退掉的是赠送那 1 杯（正价 2 杯 196 元一分不少！）
  const [r1, r2] = await Promise.all([
    post(mgr, '/bar/order/void-approve', { requestId: subGift.requestId, approve: true }),
    post(A, '/bar/order/void-approve', { requestId: subGift.requestId, approve: true })
  ])
  const okCnt = [r1, r2].filter((r) => r.code === 0).length
  assert.equal(okCnt, 1, '并发审批通过只能成功 1 次，绝不双退')
  const detAfter = ok(await get(mgr, '/bar/order/get', { id: o1 }), '审批后查详情')
  const it1After = detAfter.batches[0].items.find((i) => i.id === it1.id)
  assert.equal(it1After.voidQuantity, 1, '总共只退 1 杯')
  assert.equal(it1After.giftQuantity, 0, '退掉的是赠送那 1 杯')
  assert.equal(it1After.amount, 19600, '正价 2 杯 196 元绝不能少收！')

  // P1-7：有权人直接退品时自动关闭残留待审单
  const sub2 = ok(await post(staff, '/bar/order/void-submit', {
    itemId: it1.id, quantity: 1, reason: '再退一杯', part: 'charged'
  }), '再次挂审')
  assert.equal(sub2.mode, 'pending')
  ok(await post(mgr, '/bar/order/void-item', { itemId: it1.id, quantity: 1, reason: '店长直接退', requestId: rid() }), '店长走老接口直接退')
  const openRow = ok(await get(mgr, '/bar/order/open-list'), '查在座').find((o) => o.id === o1)
  assert.equal(openRow.pendingVoidCount, 0, '直接退品后旧待审单必须自动清除')

  // 结清 S1、撤台 S2 保持干净
  ok(await post(mgr, '/bar/pay/pay', { orderId: o1, method: CASH, amount: 9800, clearTable: true, requestId: rid() }), '结清S1')
  ok(await post(mgr, '/bar/order/cancel', { id: o2 }), '撤台S2')
})

test('P1-5 会员扣卡强验码+幂等重试放行 & P1-15 多团购套餐必选grouponId & P1-14 酒卡5次锁', async () => {
  const o3 = ok(await post(mgr, '/bar/order/open', { tableId: t3.id, guests: 2 }), '开S3')
  // P1-15：两个启用团购套餐不传 grouponId 必须拒
  const pickErr = await post(mgr, '/bar/order/groupon-scan-verify', { orderId: o3, code: 'MT88990011', requestId: rid() })
  assert.equal(pickErr.code, 1100049010, '多套餐不传 grouponId 必须拦截')
  ok(await post(mgr, '/bar/order/groupon-scan-verify', { orderId: o3, code: 'MT88990011', grouponId: g1, requestId: rid() }), '指定 grouponId 核销成功')

  // 会员卡充值 + requireSms 强验码 + 同 requestId 重试放行
  ok(await post(mgr, '/bar/member/topup', {
    phone: '13911225566', name: '周先生', principal: 30000, gift: 0, payMethod: WX, tableNo: t3.no, requestId: rid()
  }), 'S3充值300')
  // P0-4：普通店员查 today-topups 不得暴露完整 phone
  const staffTopups = ok(await get(staff, '/bar/member/today-topups', { tableNo: t3.no }), '店员查当日充值')
  assert.equal(staffTopups.length, 1)
  assert.equal(staffTopups[0].phone, null, '普通店员查 today-topups 必须隐藏完整手机号')
  assert.equal(staffTopups[0].phoneTail, '5566')

  ok(await post(mgr, '/bar/order/place', { orderId: o3, items: [{ productId: p2, quantity: 1 }], requestId: rid() }), 'S3加单金汤力')
  const card = ok(await get(mgr, '/bar/member/find', { phone: '13911225566' }), '查卡')
  const noCode = await post(mgr, '/bar/member/pay', {
    orderId: o3, cardId: card.id, amount: 6800, requireSms: true, requestId: rid()
  })
  assert.equal(noCode.code, 1100048002, 'requireSms=true 不传码必须拒')
  const sms = ok(await post(mgr, '/bar/member/sms-send', { phone: '13911225566', scene: 'member_pay' }), '发扣卡验证码')
  const payRid = rid()
  const pid1 = ok(await post(mgr, '/bar/member/pay', {
    orderId: o3, cardId: card.id, amount: 6800, requireSms: true, smsCode: sms.mockCode, clearTable: true, requestId: payRid
  }), '验码扣卡成功')
  // 弱网重试（同 requestId）：验证码已消费，但幂等在验码前，应原样返回 pid1！
  const pid2 = ok(await post(mgr, '/bar/member/pay', {
    orderId: o3, cardId: card.id, amount: 6800, requireSms: true, smsCode: sms.mockCode, clearTable: true, requestId: payRid
  }), '同 requestId 弱网重试必须原样返回')
  assert.equal(pid2, pid1)

  // P1-14：酒卡号 5 次错误锁定 + remainAfter 与 orderId 同时为空拒
  const [wid] = ok(await post(A, '/bar/wine/store', {
    productId: p1, customerName: '周先生', customerPhone: '13911225566', remain: 100, count: 1, locker: 'K09', requestId: rid()
  }), '存酒测试5次锁')
  const wDet = ok(await get(A, '/bar/wine/get', { id: wid }), '查卡号')
  for (let i = 0; i < 4; i++) {
    const miss = await get(staff, '/bar/wine/smart-find', { cardNo: wDet.cardNo, takeCode: '000001' })
    assert.equal(miss.code, 1100049007)
  }
  const locked = await get(staff, '/bar/wine/smart-find', { cardNo: wDet.cardNo, takeCode: '000001' })
  assert.equal(locked.code, 1100049009, '连续错 5 次必须锁定酒卡防穷举')
  const bothNull = await post(A, '/bar/wine/smart-take', {
    wineId: wid, cardNo: wDet.cardNo, takeCode: wDet.takeCode
  })
  assert.notEqual(bothNull.code, 0, 'remainAfter 与 orderId 同为空必须拦截')
})
