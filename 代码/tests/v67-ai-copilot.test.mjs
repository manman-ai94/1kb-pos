// 0.6.7 AI 经营副驾的后端引擎（/bar/ai/brief、/bar/ai/ask），这一轮只有接口、没有界面。一条一条守住：
// 1. 不编造：空店的简报每一项都是 0 或者 null 带 reason（没开存酒、没人设赠送上限），结论写"没有可比的数"。
// 2. 简报 brief：造出确定的数据以后，隐形漏水六项（退单、免低消、赠酒占比、改收款方式、挂起超时、空坐）、
//    四大待办（存酒待唤醒、签单没回款、在座待收、待验收的交班单）、三句结论（对昨日此时、昨日全天、上周同一个星期几此时）
//    的每个数都精确对得上，而且跟看板（/bar/work/pulse、/bar/work/boss）、交班单是同一个数。
// 3. 口语问数 ask：八类问法各至少两种说法，金额和条数精确；时间词（今天、昨日、本周、上周、本月、本班）认得对；
//    认不出来的回 ok=false、intent=unknown 并列出能问什么；模块没开通如实说；每次不超过 500 毫秒。
// 4. 要"看营业数"：外场服务员、没登录的调不了；两家店各算各的。
// 5. 没有开着的班：本班的数是 null；问本班应有现金答不了；问本班赠酒按今天算并说明。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, enableCreditSign, setModules, rid, sql, bizToday, addDays } from './lib.mjs'

const WX = 1, ALI = 2, CASH = 3
const DENIED = 1100007000
const GT = 6800, NG = 7800

let ctx, A, B, C, boss, jie, xi, wai, hall, box, today
const p = {}
const halls = [], boxes = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const hallT = () => { const t = halls.shift(); assert.ok(t, '大厅的桌不够用了'); return t }
const boxT = () => { const t = boxes.shift(); assert.ok(t, '包厢的桌不够用了'); return t }
const open = async (who = jie, t = hallT(), extra = {}) => ok(await post(who, '/bar/order/open', { tableId: t.id, guests: 2, staffId: who.userId, ...extra }), '开台')
const place = async (id, productId, quantity, who = jie, hold = false) => ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId, quantity, hold }], requestId: rid() }), '点单')
// 收款：现金当场到账；微信、支付宝是扫码，等客人付（本机用"模拟到账"点一下）。回这一笔收款的编号
const pay = async (id, method, amount, who = jie) => {
  const paymentId = ok(await post(who, '/bar/pay/pay', { orderId: id, method, amount, clearTable: true, requestId: rid() }), '收款')
  if (method !== CASH) ok(await post(who, '/bar/pay/fake-confirm', { id: paymentId, method }), '客人扫码付了')
  return paymentId
}
const itemsOf = async (id) => ok(await get(jie, '/bar/order/get', { id }), '取单').batches.flatMap((b) => b.items)
const brief = async (who = A) => ok(await get(who, '/bar/ai/brief'), '简报')
// 问一句：顺手量一下用了多久（每次都不能超过 500 毫秒）
const ask = async (q, who = A) => {
  const t0 = Date.now()
  const r = await post(who, '/bar/ai/ask', { q })
  const ms = Date.now() - t0
  assert.ok(ms < 500, `「${q}」用了 ${ms} 毫秒，超过 500`)
  return ok(r, '问：' + q)
}
const rows = (a) => (a.rows || []).map((r) => [r.label, r.value])
const pulse = async (query = { range: 'today' }) => ok(await get(A, '/bar/work/pulse', query), '看板')
// 把一张单的钱、结清记录、下单记录挪到某个营业日、某一刻（造"昨天""上周"的数，不用真等）。只改测试自己建的店
const moveOrder = (orderId, bizDate, hoursAgo) => {
  const at = `date_sub(now(), interval ${Number(hoursAgo)} hour)`
  const where = `tenant_id = ${Number(A.tenantId)} and order_id = ${Number(orderId)}`
  sql(`update bar_payment set biz_date = '${bizDate}', paid_at = ${at} where ${where};
       update bar_order_settle set biz_date = '${bizDate}', operated_at = ${at} where ${where};
       update bar_order_batch set biz_date = '${bizDate}', ordered_at = ${at} where ${where};`)
}
// 营业日 d 在不在 from 到 to 之间
const within = (d, from, to) => d >= from && d <= to
const monday = (d) => { const x = new Date(d + 'T12:00:00'); return addDays(d, -((x.getDay() + 6) % 7)) }

before(async () => {
  ctx = await createShops(['A', 'B', 'C'], '经营副驾测试')
  ;({ A, B, C } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'perf', 'wine', 'output'])
  await setModules(ctx.root, B, ['member', 'perf', 'wine'])
  // C 店什么模块都不开，也不加员工：测"空店"和"没开通"
  hall = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  box = ok(await post(A, '/bar/area/create', { name: '包厢' }), '建区域')
  ok(await post(A, '/bar/table/batch-create', { areaId: hall, prefix: 'H', start: 1, count: 40, seats: 4 }), '建大厅的桌')
  ok(await post(A, '/bar/table/batch-create', { areaId: box, prefix: 'K', start: 1, count: 6, seats: 8 }), '建包厢的桌')
  for (const t of ok(await get(A, '/bar/table/list'), '桌台')) (t.areaId === box ? boxes : halls).push(t)
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: GT }), '建商品')
  p.ng = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '尼格罗尼', price: NG }), '建商品')
  p.fp = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '果盘', price: 8800 }), '建商品')
  // 店长：能送、不限额；阿杰：收银，每班最多送 500；林夕：每班最多送 300；外场小陈：什么都没开
  boss = await addStaff(A, '店长老周', { canVoid: true, canGift: true, discountFloor: 70, canRefund: true, canShift: true, canSeeSales: true, canPromo: true, canAdmin: true })
  jie = await addStaff(A, '阿杰', { canShift: true, canRefund: true, canVoid: true, canGift: true, giftCap: 50000 })
  await enableCreditSign(A, jie)
  xi = await addStaff(A, '林夕', { canGift: true, giftCap: 30000 })
  await enableCreditSign(A, xi)
  wai = await addStaff(A, '外场小陈', {})
  today = bizToday()
})
after(async () => { await ctx.cleanup() })

test('空店：简报每一项是 0 或者 null 带原因，结论写"没有可比的数"；问数都是 0；没开通的如实说', async () => {
  const b = await brief(C)
  assert.deepEqual([b.bizDate, b.shiftOpen, b.shiftId], [today, false, null])
  assert.deepEqual(b.leaks.voids, { count: 0, quantity: 0, amount: 0, canceledOrders: 0, shift: null })
  assert.deepEqual(b.leaks.waivedMinSpend, { count: 0, amount: 0, tables: [], shift: null })
  assert.deepEqual(b.leaks.gifts, { usedAmount: 0, capAmount: null, ratio: null, cappedStaff: 0, uncappedStaff: 0, reason: '没有岗位设每班赠送上限，算不出占比', shift: null }, '没人设上限：额度和占比是 null，不拿 0 充数')
  assert.deepEqual(b.leaks.payMethodChanges, { count: 0, amount: 0, shift: null })
  assert.deepEqual(b.leaks.heldOver20m, { count: 0, items: [] })
  assert.deepEqual(b.leaks.idleTables, [])
  assert.deepEqual(b.todos.wineWake, { customers: null, bottles: null, reason: '存酒取酒模块没开通' })
  assert.deepEqual(b.todos.creditUnpaid, { count: 0, amount: 0 })
  assert.deepEqual(b.todos.unpaidTables, { count: 0, amount: 0, cashCalls: 0 })
  assert.deepEqual(b.todos.shiftsToVerify, { count: 0 })
  assert.deepEqual(b.conclusions.map((c) => [c.key, c.today, c.base, c.diff]), [['vsYesterdaySameTime', 0, null, null], ['vsYesterdayFull', 0, null, null], ['vsLastWeekSameTime', 0, null, null]])
  assert.equal(b.conclusions[0].text, '今日实收 ¥0；昨日此时没有可比的数')
  assert.equal(b.conclusions[1].text, '今日实收 ¥0；昨日全天没有可比的数')
  assert.match(b.conclusions[2].text, /^今日实收 ¥0；上周[一二三四五六日]此时没有可比的数$/)
  // 问数：有数的回 0，不乱编；没开通的模块如实说
  let a = await ask('今天实收多少', C)
  assert.deepEqual([a.intent, a.ok, a.amount, a.count, rows(a), a.answer], ['revenue', true, 0, 0, [], '今天实收 ¥0，结了 0 单。'])
  a = await ask('还有多少签单没收', C)
  assert.deepEqual([a.intent, a.ok, a.amount, a.count, a.answer, a.range], ['creditUnpaid', true, 0, 0, '现在没有没回款的签单。', null])
  a = await ask('今天充了多少会员卡', C)
  assert.deepEqual([a.intent, a.ok, a.amount, a.count, a.rows, a.reason, a.answer], ['memberTopup', false, null, null, null, 'module_off', '会员储值模块没开通，这个问题答不了。'])
  a = await ask('谁卖得最多', C)
  assert.deepEqual([a.intent, a.ok, a.amount, a.reason, a.answer], ['topSeller', false, null, 'module_off', '业绩和提成模块没开通，这个问题答不了。'])
  a = await ask('本班应有多少现金', C)
  assert.deepEqual([a.intent, a.ok, a.amount, a.reason, a.answer], ['shiftCash', false, null, 'no_open_shift', '现在没有开着的班，没有应有现金这个数。'])
  a = await ask('哪款酒卖得最好', C)
  assert.deepEqual([a.intent, a.ok, a.amount, a.count, rows(a), a.answer], ['bestProduct', true, null, 0, [], '今天还没有卖出去的酒。'])
  a = await ask('今晚订了哪几桌', C)
  assert.deepEqual([a.intent, a.ok, a.amount, a.count, rows(a), a.answer], ['reservations', true, 0, 0, [], '今晚还没有订台。'])
  a = await ask('本班赠了多少钱酒', C)
  assert.deepEqual([a.intent, a.ok, a.amount, a.count, a.answer], ['gifts', true, 0, 0, '现在没有开着的班，按今天算：今天手动赠送 0 份，按原价 ¥0。'])
})

test('越权：要看营业数。外场服务员、收银（没开看营业数）、没登录的都调不了；店长、店主可以', async () => {
  for (const who of [wai, jie, xi]) {
    assert.equal((await get(who, '/bar/ai/brief')).code, DENIED)
    assert.equal((await post(who, '/bar/ai/ask', { q: '今天实收多少' })).code, DENIED)
  }
  assert.equal((await get({ tenantId: A.tenantId }, '/bar/ai/brief')).code, 401)
  assert.equal((await post({ tenantId: A.tenantId }, '/bar/ai/ask', { q: '今天实收多少' })).code, 401)
  ok(await get(boss, '/bar/ai/brief'), '店长（开了看营业数）看简报')
  assert.equal((await ask('今天实收多少', boss)).intent, 'revenue')
  // 问题不能是空的、不能太长
  for (const q of ['', '   ', undefined, '问'.repeat(101)]) assert.equal((await post(A, '/bar/ai/ask', { q })).code, 1100046001, '问题 ' + q)
})

test('造数：昨天两张（一张在此时之前、一张之后）、上周同一天一张，再是今天的一整套', async () => {
  // —— 先做三张单、交班，再把它们挪到昨天和上周 ——
  const o1 = await open(jie); await place(o1, p.gt, 1); await pay(o1, WX, GT)            // 昨天，此时之前：微信 68（阿杰）
  const o2 = await open(jie); await place(o2, p.ng, 1); await pay(o2, CASH, NG)          // 昨天，此时之后：现金 78（阿杰）
  const o3 = await open(xi); await place(o3, p.gt, 2, xi); await pay(o3, ALI, GT * 2, xi) // 上周同一天，此时之前：支付宝 136（林夕）
  const s1 = ok(await get(A, '/bar/shift/current'), '当前班').id
  ok(await post(A, '/bar/shift/close', { shiftId: s1, cashCounted: NG }), '交班')
  moveOrder(o1, addDays(today, -1), 25)
  moveOrder(o2, addDays(today, -1), 23)
  moveOrder(o3, addDays(today, -7), 24 * 7 + 1)
  sql(`update bar_shift set biz_date = '${addDays(today, -1)}', opened_at = date_sub(opened_at, interval 26 hour), closed_at = date_sub(closed_at, interval 22 hour) where tenant_id = ${Number(A.tenantId)} and id = ${Number(s1)}`)
  assert.equal(ok(await get(A, '/bar/shift/current'), '现在没有班') ?? null, null)

  // —— 今天（这里起自动开出新的一班）——
  // 实收四笔：t1 现金 204（阿杰，待会儿改成支付宝，符合 1.0.4 1B 仅纯现金单可改方式）、t2 现金 156（林夕）、签单回款 微信 68、免低消那桌 现金 68
  const t1 = await open(jie); await place(t1, p.gt, 3); p.t1pay = await pay(t1, CASH, GT * 3)
  const t2 = await open(xi); await place(t2, p.ng, 2, xi); await pay(t2, CASH, NG * 2, xi)
  // 签单三笔：阿杰 68、阿杰 78 没回款；阿杰另一笔 68 回了款（微信）
  const c1 = await open(jie); await place(c1, p.gt, 1); ok(await post(jie, '/bar/pay/credit-sign', { orderId: c1, creditStaffUserId: jie.userId, requestId: rid() }), '签单')
  const c2 = await open(jie); await place(c2, p.ng, 1); ok(await post(jie, '/bar/pay/credit-sign', { orderId: c2, creditStaffUserId: xi.userId, requestId: rid() }), '签单')
  const c3 = await open(jie); await place(c3, p.gt, 1)
  const tab3 = ok(await post(jie, '/bar/pay/credit-sign', { orderId: c3, creditStaffUserId: jie.userId, requestId: rid() }), '签单')
  ok(await post(A, '/bar/pay/credit-repay', { id: tab3, method: WX, requestId: rid() }), '回款')
  // 会员充值：微信 1000 送 100、现金 500（v1.1.3 2A：充值流水不可撤回）
  ok(await post(jie, '/bar/member/topup', { phone: '13800006711', name: '陈总', principal: 100000, gift: 10000, payMethod: WX, requestId: rid() }), '充值')
  ok(await post(jie, '/bar/member/topup', { phone: '13800006712', name: '周女士', principal: 50000, gift: 0, payMethod: CASH, requestId: rid() }), '充值')
  // 赠送：阿杰送 1 杯金汤力（68）、店长送 1 杯尼格罗尼（78）。两桌各剩 1 杯没结
  const g1 = await open(jie); await place(g1, p.gt, 2)
  ok(await post(jie, '/bar/order/gift-item', { itemId: (await itemsOf(g1))[0].id, quantity: 1, reason: '熟客', requestId: rid() }), '阿杰送')
  const g2 = await open(jie); await place(g2, p.ng, 2)
  ok(await post(boss, '/bar/order/gift-item', { itemId: (await itemsOf(g2))[0].id, quantity: 1, reason: '老板的朋友', requestId: rid() }), '店长送')
  // 退单三笔：1 杯金汤力、2 杯尼格罗尼（一笔）、1 杯金汤力退完撤台（整单作废一张）
  const v1 = await open(jie); await place(v1, p.gt, 2)
  ok(await post(jie, '/bar/order/void-item', { itemId: (await itemsOf(v1))[0].id, quantity: 1, reason: '点错了', requestId: rid() }), '退 1 杯')
  const v2 = await open(jie); await place(v2, p.ng, 3)
  ok(await post(jie, '/bar/order/void-item', { itemId: (await itemsOf(v2))[0].id, quantity: 2, reason: '客人走了', requestId: rid() }), '退 2 杯')
  const v3 = await open(jie); await place(v3, p.gt, 1)
  ok(await post(jie, '/bar/order/void-item', { itemId: (await itemsOf(v3))[0].id, quantity: 1, reason: '不要了', requestId: rid() }), '退 1 杯')
  ok(await post(A, '/bar/shop-setting/params', { postpayAllowCancel: true }), '允许全退后结单撤台')
  ok(await post(jie, '/bar/order/cancel', { id: v3 }), '撤台')
  // 免低消两桌：w1 低消 500、消费 68、免了、结清（现金 68）；w2 低消 300、消费 78、免了、还坐着
  const w1 = await open(jie, hallT(), { minSpend: 50000 }); await place(w1, p.gt, 1)
  ok(await post(boss, '/bar/pay/min-waive', { orderId: w1, waived: true }), '免低消')
  await pay(w1, CASH, GT)
  const w2 = await open(jie, hallT(), { minSpend: 30000 }); await place(w2, p.ng, 1)
  ok(await post(boss, '/bar/pay/min-waive', { orderId: w2, waived: true }), '免低消')
  // 定了低消、没免的一桌：不算免低消（低消 200，消费 78，补差 122）
  const m1 = await open(jie, hallT(), { minSpend: 20000 }); await place(m1, p.ng, 1)
  // 改收款方式一次：t1 那笔 204 从微信改成支付宝
  ok(await post(boss, '/bar/pay/change-method', { paymentId: p.t1pay, method: ALI, requestId: rid() }), '改收款方式')
  // 挂起：h1 上一杯金汤力 30 分钟前挂起的（超时）、一杯刚挂起的（不算）；h2 上一杯 30 分钟前挂起、已经叫起的（不算）
  p.h1t = hallT()
  const h1 = await open(jie, p.h1t); const hb = await place(h1, p.gt, 1, jie, true); await place(h1, p.gt, 1, jie, true)
  sql(`update bar_order_batch set ordered_at = date_sub(now(), interval 30 minute) where tenant_id = ${Number(A.tenantId)} and id = ${Number(hb)}`)
  const h2 = await open(jie); const hb2 = await place(h2, p.ng, 1, jie, true)
  sql(`update bar_order_batch set ordered_at = date_sub(now(), interval 30 minute) where tenant_id = ${Number(A.tenantId)} and id = ${Number(hb2)}`)
  ok(await post(jie, '/bar/order/item-fire', { id: (await itemsOf(h2))[0].id }), '叫起')
  // 空坐：i1 大厅开了 50 分钟什么都没点；i2 包厢开了 45 分钟、单上只有开台例送的果盘；i3 开了 60 分钟但点了酒（不算）；i4 刚开（不算）
  ok(await post(A, '/bar/open-gift/save', { enabled: true, productId: p.fp, quantity: 2, areaIds: [box] }), '包厢开台送果盘')
  p.i1t = hallT(); p.i2t = boxT()
  const i1 = await open(jie, p.i1t), i2 = await open(jie, p.i2t), i3 = await open(jie), i4 = await open(jie)
  await place(i3, p.gt, 1)
  assert.deepEqual((await itemsOf(i2)).map((i) => [i.productName, i.openGift, i.amount]), [['果盘', true, 0]])
  const ago = (id, min) => sql(`update bar_order set opened_at = date_sub(now(), interval ${min} minute) where tenant_id = ${Number(A.tenantId)} and id = ${Number(id)}`)
  ago(i1, 50); ago(i2, 45); ago(i3, 60)
  // 呼吧台收现金：g1 那一桌
  ok(await post(wai, '/bar/pay/call-cashier', { orderId: g1 }), '外场呼吧台')
  // 现金支出 20
  ok(await post(jie, '/bar/shift/expense-add', { amount: 2000, category: 2, note: '冰块', requestId: rid() }), '记现金支出')
  // 存酒：林先生两瓶 2 天、6 天后到期（待唤醒）；陆先生一瓶过期 4 天（待唤醒）；周女士一瓶 5 天后到期、已经打过电话（已唤醒）；远先生的还早
  const store = async (name, phone, wine, days) => {
    const id = ok(await post(A, '/bar/wine/store', { customerName: name, customerPhone: phone, productName: wine, remain: 60, count: 1, days: 30 }), '存酒')[0]
    sql(`update bar_wine set expire_at = '${addDays(today, days)}' where tenant_id = ${Number(A.tenantId)} and id = ${Number(id)}`)
  }
  await store('林先生', '13800138842', '麦卡伦 12 年', 2)
  await store('林先生', '13800138842', '山崎 12 年', 6)
  await store('陆先生', '13688993301', '拉弗格 10 年', -4)
  await store('周女士', '13911225910', '响 和风醇韵', 5)
  await store('远先生', '13700000000', '白州', 30)
  ok(await post(boss, '/bar/wine/wake-mark', { phone: '13911225910', channel: 1 }), '给周女士打了电话')
  // 预订：今晚两桌（陈小姐 23:30 定金 200、周先生 21:00 没收定金），一桌退了定金释台（不算）；明天一桌
  p.r1t = hallT(); p.r2t = hallT(); p.r4t = hallT()
  ok(await post(jie, '/bar/reserve/create', { tableId: p.r1t.id, name: '陈小姐', guests: 4, arriveTime: '23:30', deposit: 20000, method: WX, requestId: rid() }), '锁台')
  ok(await post(jie, '/bar/reserve/create', { tableId: p.r2t.id, name: '周先生', guests: 2, arriveTime: '21:00', deposit: 0, method: WX, requestId: rid() }), '锁台')
  const r3 = ok(await post(jie, '/bar/reserve/create', { tableId: hallT().id, name: '放鸽子的', guests: 2, arriveTime: '22:00', deposit: 10000, method: WX, requestId: rid() }), '锁台')
  ok(await post(jie, '/bar/reserve/cancel', { id: r3, forfeit: false }), '退定金释台')
  ok(await post(jie, '/bar/reserve/create', { tableId: p.r4t.id, name: '明天的客人', guests: 6, arriveTime: '20:00', deposit: 30000, method: ALI, reserveDate: addDays(today, 1), requestId: rid() }), '订明天')
  // B 店：一张单、一笔签单（给两家店隔离用）
  const bArea = ok(await post(B, '/bar/area/create', { name: '大厅' }), 'B 店建区域')
  const bt = ok(await post(B, '/bar/table/batch-create', { areaId: bArea, prefix: 'B', start: 1, count: 2, seats: 4 }), 'B 店建桌')
  const bCat = ok(await post(B, '/bar/category/create', { name: '招牌' }), 'B 店建分类')
  const bp = ok(await post(B, '/bar/product/create', { categoryId: bCat, name: 'B 店的酒', price: 1100 }), 'B 店建商品')
  const bo = ok(await post(B, '/bar/order/open', { tableId: bt[0], guests: 2 }), 'B 店开台')
  ok(await post(B, '/bar/order/place', { orderId: bo, items: [{ productId: bp, quantity: 1 }], requestId: rid() }), 'B 店点单')
  ok(await post(B, '/bar/pay/pay', { orderId: bo, method: CASH, amount: 1100, clearTable: true, requestId: rid() }), 'B 店收款')
  const bo2 = ok(await post(B, '/bar/order/open', { tableId: bt[1], guests: 2 }), 'B 店开台')
  ok(await post(B, '/bar/order/place', { orderId: bo2, items: [{ productId: bp, quantity: 3 }], requestId: rid() }), 'B 店点单')
  ok(await post(B, '/bar/pay/credit-sign', { orderId: bo2, creditStaffUserId: B.userId, requestId: rid() }), 'B 店签单')
})

// 今天的实收：t1 204 + t2 156 + 签单回款 68 + w1 68
const REV = GT * 3 + NG * 2 + GT + GT // 49600

test('简报 · 隐形漏水：退单、免低消、赠酒占比、改收款方式、挂起超时、空坐，每个数都精确，跟看板是同一个数', async () => {
  const b = await brief()
  const shiftId = ok(await get(A, '/bar/shift/current'), '当前班').id
  assert.deepEqual([b.bizDate, b.shiftOpen, b.shiftId], [today, true, shiftId])
  const L = b.leaks
  // ① 退单：3 笔、4 份、68 + 156 + 68；整单作废 1 张。今天只有这一班，本班的数一样
  assert.deepEqual(L.voids, { count: 3, quantity: 4, amount: GT + NG * 2 + GT, canceledOrders: 1, shift: { count: 3, quantity: 4, amount: GT + NG * 2 + GT, canceledOrders: 1 } })
  const bb = ok(await get(A, '/bar/work/boss'), '老板工作台')
  assert.deepEqual([L.voids.quantity, L.voids.amount], [bb.voidCount, bb.voidAmount], '跟老板工作台上的退单是同一个数')
  // ② 免低消：2 桌，免掉的差额 (500 − 68) + (300 − 78)；定了低消没免的那桌不算
  const waivedTables = [{ minSpend: 50000, spend: GT, amount: 50000 - GT }, { minSpend: 30000, spend: NG, amount: 30000 - NG }]
  assert.deepEqual([L.waivedMinSpend.count, L.waivedMinSpend.amount], [2, 50000 - GT + 30000 - NG])
  assert.deepEqual(L.waivedMinSpend.tables.map(({ minSpend, spend, amount }) => ({ minSpend, spend, amount })), waivedTables)
  assert.deepEqual([L.waivedMinSpend.shift.count, L.waivedMinSpend.shift.amount], [2, 50000 - GT + 30000 - NG])
  // ③ 赠酒：手动送了 68 + 78；额度 = 阿杰 500 + 林夕 300（店长不限、外场不能送，不算进额度）；开台例送的果盘不在里面
  assert.deepEqual(L.gifts, { usedAmount: GT + NG, capAmount: 80000, ratio: 0.1825, cappedStaff: 2, uncappedStaff: 1, shift: { usedAmount: GT + NG, ratio: 0.1825 } })
  assert.equal(L.gifts.usedAmount, bb.giftAmount, '跟老板工作台上的"赠"是同一个数')
  // ④ 改收款方式 1 次（204 那一笔）
  assert.deepEqual(L.payMethodChanges, { count: 1, amount: GT * 3, shift: { count: 1 } })
  assert.equal(ok(await get(A, '/bar/work/audit'), '风控日志').filter((x) => x.kind === 'method').length, 1, '跟风控日志里的条数一样')
  // ⑤ 挂起超过 20 分钟没叫起的：只有 h1 上 30 分钟前那一杯（刚挂的、已经叫起的不算）
  assert.equal(L.heldOver20m.count, 1)
  const h = L.heldOver20m.items[0]
  assert.deepEqual([h.tableNo, h.name, h.quantity], [p.h1t.no, '金汤力', 1])
  assert.ok(h.minutes === 30 || h.minutes === 31, '挂了 30 分钟：' + h.minutes)
  // ⑥ 空坐：开台 50 分钟没点的、45 分钟只有开台例送的；点了酒的、刚开的不算。坐得久的在前
  assert.deepEqual(L.idleTables.map((t) => t.tableNo), [p.i1t.no, p.i2t.no])
  assert.ok([50, 51].includes(L.idleTables[0].minutes) && [45, 46].includes(L.idleTables[1].minutes), JSON.stringify(L.idleTables))
})

test('简报 · 四大待办和三句结论：每个数都精确，结论的基线跟看板上的对比基线是同一条', async () => {
  const b = await brief()
  const T = b.todos
  // 存酒待唤醒：林先生（2 瓶）、陆先生（1 瓶，过期了）；周女士联系过了不算，远先生还早
  assert.deepEqual(T.wineWake, { customers: 2, bottles: 3, expiredCustomers: 1 })
  assert.equal(ok(await get(A, '/bar/wine/wake-list'), '唤醒名单').filter((g) => g.segment !== 'woke').length, 2, '跟唤醒名单对得上')
  // 签单没回款：王总 68、李姐 78（回了款的那笔不算）
  assert.deepEqual(T.creditUnpaid, { count: 2, amount: GT + NG })
  // 在座待收：还差钱的单（跟桌台列表加出来的一样），其中 1 桌在等吧台收现金
  const openList = ok(await get(jie, '/bar/order/open-list'), '桌台上的单').filter((o) => o.status === 0 && o.unpaid > 0)
  // g1 68、g2 78、v1 68、v2 78、w2 78（免了低消）、m1 200（含低消补差）、h1 136、h2 78、i3 68
  const UNPAID = GT + NG + GT + NG + NG + 20000 + GT * 2 + NG + GT
  assert.deepEqual([openList.length, openList.reduce((s, o) => s + o.unpaid, 0)], [9, UNPAID])
  assert.deepEqual(T.unpaidTables, { count: 9, amount: UNPAID, cashCalls: 1 })
  const rep = ok(await get(A, '/bar/shift/current'), '当前班').report
  assert.deepEqual([T.unpaidTables.count, T.unpaidTables.amount], [rep.unpaidCount, rep.unpaidAmount], '跟交班单的"未结"是同一个数')
  // 待验收的交班单：现在没有（前面那一班是老办法交的）
  assert.deepEqual(T.shiftsToVerify, { count: 0 })
  // 结论：今日实收 496；昨日此时 68、昨日全天 146、上周同一个星期几此时 136
  const pl = await pulse()
  assert.equal(pl.rev, REV, '看板上的今日实收')
  // 0.9.4 起今天是营业日 7 刻度："此时"在最后一个不是 future 的刻度上
  const kNow = pl.points.reduce((acc, x, i) => (x.future ? acc : i), 0)
  const base = (key) => { const x = pl.baselines.find((k) => k.key === key); return x.points[kNow] }
  assert.deepEqual([base('yesterday'), base('lastWeekDay'), pl.recent[pl.recent.length - 2]], [GT, GT * 2, GT + NG], '看板自己的基线')
  const label = '上周' + '日一二三四五六'[new Date(addDays(today, -7) + 'T12:00:00').getDay()] + '此时'
  assert.deepEqual(b.conclusions, [
    { key: 'vsYesterdaySameTime', text: '今日实收 ¥496，比昨日此时（¥68）多 ¥428（629%）', today: REV, base: GT, baseLabel: '昨日此时', diff: REV - GT },
    { key: 'vsYesterdayFull', text: '今日实收 ¥496，比昨日全天（¥146）多 ¥350（240%）', today: REV, base: GT + NG, baseLabel: '昨日全天', diff: REV - GT - NG },
    { key: 'vsLastWeekSameTime', text: `今日实收 ¥496，比${label}（¥136）多 ¥360（265%）`, today: REV, base: GT * 2, baseLabel: label, diff: REV - GT * 2 }
  ])
})

test('问数 ① 实收：今天、今晚、昨日、本周、上周、本月、本班，金额和单数精确，跟看板是同一个数', async () => {
  // 今天：支付宝 204（改过收款方式）、现金 156 + 68、微信 68（签单回款）；结了 4 单；会员充值不算实收
  const todayRows = [['微信', GT], ['支付宝', GT * 3], ['现金', NG * 2 + GT]]
  for (const q of ['今天实收多少', '今晚实收多少？', '今日营业额是多少', '现在流水多少了', '今晚卖了多少钱', '实收多少']) {
    const a = await ask(q)
    assert.deepEqual([a.intent, a.ok, a.amount, a.count, rows(a), a.unit, a.range], ['revenue', true, REV, 4, todayRows, 'fen', { from: today, to: today, label: '今天' }], q)
    assert.equal(a.answer, '今天实收 ¥496，结了 4 单。', q)
  }
  const pl = await pulse()
  assert.deepEqual([pl.rev, pl.orders], [REV, 4], '跟看板一样')
  // 昨日：微信 68 + 现金 78，2 单
  const y = addDays(today, -1)
  for (const q of ['昨日实收多少', '昨天营业额多少', '昨晚收了多少']) {
    const a = await ask(q)
    assert.deepEqual([a.intent, a.amount, a.count, rows(a), a.range, a.answer], ['revenue', GT + NG, 2, [['微信', GT], ['现金', NG]], { from: y, to: y, label: '昨日' }, '昨日实收 ¥146，结了 2 单。'], q)
  }
  assert.equal((await pulse({ range: 'yesterday' })).rev, GT + NG)
  // 本周、上周、本月：照日历现算（昨天在不在本周、在不在本月，看今天是星期几、几号）
  const money = [[today, REV, 4], [y, GT + NG, 2], [addDays(today, -7), GT * 2, 1]]
  const sum = (from, to) => money.filter(([d]) => within(d, from, to)).reduce((s, [, v, n]) => [s[0] + v, s[1] + n], [0, 0])
  const mon = monday(today)
  const week = sum(mon, today), lastWeek = sum(addDays(mon, -7), addDays(mon, -1)), month = sum(today.slice(0, 8) + '01', today)
  for (const q of ['本周实收多少', '这周营业额多少']) {
    const a = await ask(q)
    assert.deepEqual([a.intent, a.amount, a.count, a.range], ['revenue', week[0], week[1], { from: mon, to: today, label: '本周' }], q)
  }
  assert.equal((await pulse({ range: 'week' })).rev, week[0])
  for (const q of ['上周实收多少', '上星期流水多少']) {
    const a = await ask(q)
    assert.deepEqual([a.intent, a.amount, a.count, a.range], ['revenue', lastWeek[0], lastWeek[1], { from: addDays(mon, -7), to: addDays(mon, -1), label: '上周' }], q)
  }
  assert.ok(lastWeek[0] >= GT * 2, '上周至少有那一笔 136')
  assert.equal((await pulse({ range: 'week', back: 1 })).rev, lastWeek[0])
  for (const q of ['本月实收多少', '这个月营业额多少']) {
    const a = await ask(q)
    assert.deepEqual([a.intent, a.amount, a.count, a.range.label, a.range.to], ['revenue', month[0], month[1], '本月', today], q)
  }
  assert.equal((await pulse({ range: 'month' })).rev, month[0])
  // 本班：交班单上的实收（今天这一班就是今天的全部）
  const rep = ok(await get(A, '/bar/shift/current'), '当前班').report
  const a = await ask('本班实收多少')
  assert.deepEqual([a.intent, a.amount, a.count, a.range.label, a.answer], ['revenue', rep.received, rep.orderCount, '本班', '本班实收 ¥496，结了 4 单。'])
  assert.equal(a.amount, REV)
})

test('问数 ② 谁卖得最多：今天、上周、本班、前几名；跟销售业绩排行是同一个数', async () => {
  // 今天：阿杰 = t1 204 + 签单回款那张 68 + w1 68 + 充值本金 1000 + 500；林夕 = t2 156
  const JIE = GT * 3 + GT + GT + 100000 + 50000
  for (const q of ['谁卖得最多', '今天谁业绩最好', '今晚销冠是谁', '业绩排行']) {
    const a = await ask(q)
    assert.deepEqual([a.intent, a.ok, a.amount, a.count, rows(a), a.range.label], ['topSeller', true, JIE, 2, [['阿杰', JIE], ['林夕', NG * 2]], '今天'], q)
    assert.equal(a.answer, '今天卖得最多的是阿杰，业绩 ¥1,840；后面是林夕 ¥156。', q)
  }
  const rank = ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '销售业绩排行').staff.filter((s) => s.amount > 0).map((s) => [s.name, s.amount])
  assert.deepEqual(rank, [['阿杰', JIE], ['林夕', NG * 2]], '跟销售业绩排行一样')
  // 只要第一名
  let a = await ask('今天业绩前1名是谁')
  assert.deepEqual([a.intent, a.amount, a.count, rows(a)], ['topSeller', JIE, 2, [['阿杰', JIE]]])
  a = await ask('今天谁卖得最多，前两名')
  assert.deepEqual(rows(a).length, 2)
  // 上周：7 天前有林夕 136；如果今天是周一，昨天（周日）的阿杰 146 也在上周里（146 > 136）
  const mon = monday(today), y = addDays(today, -1)
  const expectedLastWeekTop = within(y, addDays(mon, -7), addDays(mon, -1)) ? ['阿杰', GT + NG] : ['林夕', GT * 2]
  a = await ask('上周谁卖得最多')
  assert.deepEqual([a.intent, a.count >= 1, rows(a)[0], a.range.label], ['topSeller', true, expectedLastWeekTop, '上周'])
  // 本班：跟今天一样（今天只有这一班）
  a = await ask('本班谁卖得最多')
  assert.deepEqual([a.intent, a.amount, a.count, rows(a), a.range.label], ['topSeller', JIE, 2, [['阿杰', JIE], ['林夕', NG * 2]], '本班'])
})

test('问数 ③ 签单没收、④ 会员充值、⑤ 本班赠酒：金额和条数精确', async () => {
  for (const q of ['还有多少签单没收', '签单还有多少没回款', '挂账一共多少']) {
    const a = await ask(q)
    assert.deepEqual([a.intent, a.ok, a.amount, a.count, rows(a), a.range], ['creditUnpaid', true, GT + NG, 2, [['林夕', NG], ['阿杰', GT]], null], q)
    assert.equal(a.answer, '还有 2 笔签单没收，一共 ¥146；最多的是林夕 ¥78。', q)
  }
  // 充值：微信 1000（另一笔 300 充了又撤）、现金 500；只算本金、撤回的减掉
  for (const q of ['今天充了多少会员卡', '今晚会员充值多少', '今天储值了多少']) {
    const a = await ask(q)
    assert.deepEqual([a.intent, a.ok, a.amount, a.count, rows(a), a.range.label], ['memberTopup', true, 150000, 2, [['微信', 100000], ['现金', 50000]], '今天'], q)
    assert.equal(a.answer, '今天会员卡充了 2 笔，本金一共 ¥1,500（赠送的不算）。', q)
  }
  assert.equal((await pulse()).memberTopup, 150000, '跟看板上的充值是同一个数')
  let a = await ask('昨天充了多少会员卡')
  assert.deepEqual([a.intent, a.amount, a.count, a.answer], ['memberTopup', 0, 0, '昨日还没有会员充值。'])
  a = await ask('本班充了多少卡')
  assert.deepEqual([a.intent, a.amount, a.count, a.range.label], ['memberTopup', 150000, 2, '本班'])
  // 赠酒：没说时间的按本班。店长 78、阿杰 68；开台例送的果盘不算
  const rep = ok(await get(A, '/bar/shift/current'), '当前班').report
  for (const q of ['本班赠了多少钱酒', '这一班送了多少酒', '赠酒多少了', '今晚赠送了多少']) {
    const a2 = await ask(q)
    assert.deepEqual([a2.intent, a2.ok, a2.amount, a2.count, rows(a2)], ['gifts', true, GT + NG, 2, [['店长老周', NG], ['阿杰', GT]]], q)
  }
  assert.deepEqual([rep.giftAmount, rep.giftCount], [GT + NG, 2], '跟交班单上的赠送是同一个数')
  assert.equal((await ask('本班赠了多少钱酒')).answer, '本班手动赠送 2 份，按原价 ¥146。')
  assert.equal((await ask('今天赠了多少酒')).range.label, '今天')
  a = await ask('昨天赠了多少酒')
  assert.deepEqual([a.intent, a.amount, a.count], ['gifts', 0, 0])
})

test('问数 ⑥ 哪款酒卖得最好、⑦ 本班应有现金、⑧ 订了哪几桌：精确', async () => {
  // 今天卖出去的份数（点的 − 退的 − 送的；在座没结的也算；开台例送的果盘是送的，不算卖）
  // 金汤力：t1 3 + c1 1 + c3 1 + g1 1 + v1 1 + v3 0 + w1 1 + h1 2 + i3 1 = 11；尼格罗尼：t2 2 + c2 1 + g2 1 + v2 1 + w2 1 + m1 1 + h2 1 = 8
  for (const q of ['哪款酒卖得最好', '今晚什么酒卖得最多', '今天卖得最好的酒是哪款', '爆款是什么']) {
    const a = await ask(q)
    assert.deepEqual([a.intent, a.ok, a.amount, a.count, rows(a), a.unit, a.range.label], ['bestProduct', true, null, 11, [['金汤力', 11], ['尼格罗尼', 8]], 'qty', '今天'], q)
    assert.equal(a.answer, '今天卖得最好的是金汤力，卖了 11 份；其次是尼格罗尼 8 份。', q)
  }
  // 应有现金 = 备用金 + 现金收款（156 + 68）+ 现金充值 500 − 现金支出 20
  const rep = ok(await get(A, '/bar/shift/current'), '当前班').report
  for (const q of ['本班应有多少现金', '钱箱里应该有多少钱', '现金应有多少']) {
    const a = await ask(q)
    assert.deepEqual([a.intent, a.ok, a.amount, a.count, a.range.label], ['shiftCash', true, rep.floatAmount + NG * 2 + GT + 50000 - 2000, null, '本班'], q)
    assert.deepEqual(rows(a), [['备用金', rep.floatAmount], ['现金收款', NG * 2 + GT], ['现金充值', 50000], ['现金退款', -0], ['现金支出', -2000]].map(([l, v]) => [l, v === 0 ? 0 : v]), q)
    assert.equal(a.amount, rep.cashExpected, '跟交班单上的应有现金是同一个数')
  }
  // 今晚订台：周先生 21:00（没收定金）、陈小姐 23:30（定金 200）；退了定金的不算。按到店时间排
  for (const q of ['今晚订了哪几桌', '今天有哪些预订', '今晚订台情况']) {
    const a = await ask(q)
    assert.deepEqual([a.intent, a.ok, a.amount, a.count, a.range.label], ['reservations', true, 20000, 2, '今晚'], q)
    assert.deepEqual(rows(a), [[`${p.r2t.no} 周先生 2位 21:00 待到店`, 0], [`${p.r1t.no} 陈小姐 4位 23:30 待到店`, 20000]], q)
    assert.equal(a.answer, `今晚订了 2 桌：${p.r2t.no}、${p.r1t.no}，定金一共 ¥200。`, q)
  }
  const a = await ask('明天订了哪几桌')
  assert.deepEqual([a.intent, a.amount, a.count, rows(a), a.range.label], ['reservations', 30000, 1, [[`${p.r4t.no} 明天的客人 6位 20:00 待到店`, 30000]], '明天'])
})

test('问数：认不出来的不乱答，列出能问什么；认的是关键词，不看标点和空格', async () => {
  for (const q of ['今晚天气怎么样', '帮我写一首诗', '库存还有多少', '你好', '老板在吗', '明年会涨价吗']) {
    const a = await ask(q)
    assert.deepEqual([a.intent, a.ok, a.amount, a.count, a.rows, a.range, a.reason], ['unknown', false, null, null, null, null, 'unknown'], q)
    assert.match(a.answer, /^这个问题我还答不了。现在能问这几类：/, q)
    for (const word of ['实收', '谁卖得最多', '签单', '会员卡', '赠', '哪款酒', '现金', '订了哪几桌']) assert.ok(a.answer.includes(word), q + ' 的回答里列了「' + word + '」')
  }
  assert.equal((await ask('  今晚 实收  多少 ？！ ')).intent, 'revenue')
  assert.equal((await ask('今晚，谁、卖得最多？')).intent, 'topSeller')
  // 容易串的几句：问人不问酒、问酒不问人
  assert.equal((await ask('哪个员工卖得最多')).intent, 'topSeller')
  assert.equal((await ask('什么卖得最好')).intent, 'bestProduct')
})

test('两家店各算各的：B 店的简报和问数里没有 A 店的数', async () => {
  const b = await brief(B)
  assert.deepEqual([b.leaks.voids.count, b.leaks.gifts.usedAmount, b.leaks.gifts.capAmount, b.leaks.payMethodChanges.count, b.leaks.heldOver20m.count, b.leaks.idleTables.length, b.leaks.waivedMinSpend.count],
    [0, 0, null, 0, 0, 0, 0])
  assert.deepEqual(b.todos, { wineWake: { customers: 0, bottles: 0, expiredCustomers: 0 }, creditUnpaid: { count: 1, amount: 3300 }, unpaidTables: { count: 0, amount: 0, cashCalls: 0 }, shiftsToVerify: { count: 0 } })
  assert.deepEqual(b.conclusions.map((c) => [c.today, c.base]), [[1100, null], [1100, null], [1100, null]])
  let a = await ask('今天实收多少', B)
  assert.deepEqual([a.amount, a.count, rows(a)], [1100, 1, [['现金', 1100]]])
  a = await ask('还有多少签单没收', B)
  const bOwnerName = ok(await get(B, '/bar/staff/list'), 'B员工').find((u) => u.owner).nickname
  assert.deepEqual([a.amount, a.count, rows(a)], [3300, 1, [[bOwnerName, 3300]]])
  a = await ask('昨日实收多少', B)
  assert.deepEqual([a.amount, a.count], [0, 0])
  a = await ask('今晚订了哪几桌', B)
  assert.deepEqual([a.amount, a.count], [0, 0])
  a = await ask('哪款酒卖得最好', B)
  assert.deepEqual(rows(a), [['B 店的酒', 4]])
  a = await ask('今天充了多少会员卡', B)
  assert.deepEqual([a.ok, a.amount, a.count], [true, 0, 0])
  // A 店的数没被 B 店带动
  assert.deepEqual([(await ask('今天实收多少')).amount, (await ask('还有多少签单没收')).amount], [REV, GT + NG])
})

test('本班里有会员卡扣卡消费：问本班实收不含扣卡，几行加起来等于实收，话里写"不算实收"', async () => {
  const card = ok(await get(jie, '/bar/member/find', { phone: '13800006711' }), '找卡')
  const id = await open(jie); await place(id, p.ng, 1)
  ok(await post(jie, '/bar/member/pay', { orderId: id, cardId: card.id, amount: NG, clearTable: true, requestId: rid() }), '会员卡扣 78')
  const rep = ok(await get(A, '/bar/shift/current'), '当前班').report
  assert.deepEqual([rep.received, rep.member, rep.orderCount], [REV, NG, 5], '交班单：实收不含扣卡的 78，单数多 1')
  for (const q of ['本班实收多少', '今天实收多少']) {
    const a = await ask(q)
    assert.deepEqual([a.intent, a.ok, a.amount, a.count], ['revenue', true, REV, 5], q)
    assert.equal(rows(a).reduce((s, r) => s + r[1], 0), a.amount, q + '：几行加起来等于实收')
    assert.deepEqual(rows(a), [['微信', GT], ['支付宝', GT * 3], ['现金', NG * 2 + GT]], q + '：没有会员卡扣款那一行')
    assert.equal(a.answer, (q.startsWith('本班') ? '本班' : '今天') + '实收 ¥496，结了 5 单（另有会员卡扣款 ¥78，不算实收）。', q)
    assert.ok(!a.answer.includes('含会员卡扣款'), q)
  }
  assert.equal((await pulse()).rev, REV, '看板上的实收也不含扣卡')
  // 顺带：别的几类，几行加起来也都等于那个数
  for (const q of ['今天充了多少会员卡', '本班赠了多少钱酒', '本班应有多少现金', '还有多少签单没收', '今晚订了哪几桌']) {
    const a = await ask(q)
    assert.equal(rows(a).reduce((s, r) => s + r[1], 0), a.amount, q + '：几行加起来等于那个数')
  }
})

test('盲盘交班以后：待验收 1 张；没有开着的班，本班的数是 null，问本班的事如实说', async () => {
  const cur = ok(await get(A, '/bar/shift/current'), '当前班')
  ok(await post(jie, '/bar/shift/blind-close', { shiftId: cur.id, cashCounted: 0 }), '盲盘交班')
  const b = await brief()
  assert.deepEqual([b.shiftOpen, b.shiftId, b.todos.shiftsToVerify], [false, null, { count: 1 }])
  assert.deepEqual([b.leaks.voids.shift, b.leaks.gifts.shift, b.leaks.waivedMinSpend.shift, b.leaks.payMethodChanges.shift], [null, null, null, null])
  // 今天的数还在（交了班，营业日没变）
  assert.deepEqual([b.leaks.voids.count, b.leaks.voids.amount, b.leaks.gifts.usedAmount, b.leaks.gifts.ratio, b.conclusions[0].today], [3, GT + NG * 2 + GT, GT + NG, 0.1825, REV])
  let a = await ask('本班应有多少现金')
  assert.deepEqual([a.intent, a.ok, a.amount, a.reason], ['shiftCash', false, null, 'no_open_shift'])
  a = await ask('本班赠了多少钱酒')
  assert.deepEqual([a.intent, a.ok, a.amount, a.count, a.range.label, a.answer], ['gifts', true, GT + NG, 2, '今天', '现在没有开着的班，按今天算：今天手动赠送 2 份，按原价 ¥146。'])
  a = await ask('本班实收多少')
  assert.deepEqual([a.intent, a.amount, a.range.label, a.answer], ['revenue', REV, '今天', '现在没有开着的班，按今天算：今天实收 ¥496，结了 5 单（另有会员卡扣款 ¥78，不算实收）。'])
  ok(await post(A, '/bar/shift/accept', { shiftId: cur.id }), '店主验收')
  assert.deepEqual((await brief()).todos.shiftsToVerify, { count: 0 })
})

test('赠酒额度只算在职、不是店主的员工：停用一个有额度的人，额度少掉他那一份；启用了又回来', async () => {
  const g0 = (await brief()).leaks.gifts
  assert.deepEqual([g0.usedAmount, g0.capAmount, g0.cappedStaff, g0.uncappedStaff, g0.ratio], [GT + NG, 80000, 2, 1, 0.1825], '阿杰 500 + 林夕 300；店主不在里面')
  ok(await post(A, '/bar/staff/status', { userId: xi.id, status: 1 }), '停用林夕（额度 300）')
  const g1 = (await brief()).leaks.gifts
  assert.deepEqual([g1.usedAmount, g1.capAmount, g1.cappedStaff, g1.uncappedStaff, g1.ratio], [GT + NG, 50000, 1, 1, 0.292], '只剩阿杰的 500')
  ok(await post(A, '/bar/staff/status', { userId: boss.id, status: 1 }), '停用店长（能送、不限额）')
  assert.deepEqual([(await brief()).leaks.gifts.capAmount, (await brief()).leaks.gifts.uncappedStaff], [50000, 0])
  ok(await post(A, '/bar/staff/status', { userId: jie.id, status: 1 }), '阿杰也停用')
  const g2 = (await brief()).leaks.gifts
  assert.deepEqual([g2.capAmount, g2.ratio, g2.cappedStaff, g2.reason], [null, null, 0, '没有岗位设每班赠送上限，算不出占比'], '在职的人里没人设上限：回 null，不拿 0 充数')
  for (const who of [xi, jie, boss]) ok(await post(A, '/bar/staff/status', { userId: who.id, status: 0 }), '启用')
  assert.deepEqual([(await brief()).leaks.gifts.capAmount, (await brief()).leaks.gifts.cappedStaff], [80000, 2])
})
