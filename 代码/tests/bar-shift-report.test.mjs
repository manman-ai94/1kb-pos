// 交班单的测试。重点：打折、减免、抹零分开列；整单作废只数单数、不重复算钱；没结的桌逐张列（反结账中的也列）；
// 退单、赠送、退款逐条带原因；存取酒进交班单（只有开通了存酒的店）；交班记录营业中也能翻、能往前翻；
// 谁能看哪一班；带旧班的编号交不了；这一班结的单后来被反结账，看得出来。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, currentShiftId, wipe } from './lib.mjs'

let ctx, A, C, D, cashier, waiter, lead
const t = {}
const p = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const current = async (who) => ok(await get(who, '/bar/shift/current'), '取当前的班')
const report = async () => (await current(cashier)).report
const pay = (who, orderId, amount) => post(who, '/bar/pay/pay', { orderId, method: 3, amount })
// 整改 D：/discount 只管打折、减免，抹零单独走 /wipe（lib.mjs 的 wipe）
const discount = (who, orderId, discountRate, reduceAmount = 0) => post(who, '/bar/pay/discount', { orderId, discountRate, reduceAmount })
const SHIFT_CHANGED = 1100008007
// 开一张桌点几杯 68 的金汤力，返回 { id, itemId }
const orderOn = async (who, tableId, quantity) => {
  const id = ok(await post(who, '/bar/order/open', { tableId, guests: 2 }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity }] }), '点单')
  const d = ok(await get(who, '/bar/order/get', { id }), '取订单')
  return { id, itemId: d.batches[0].items[0].id }
}

before(async () => {
  ctx = await createShops(['A', 'C', 'D'], '交班单测试')
  ;({ A, C, D } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 12, seats: 4 }), '建桌台')
  ids.forEach((id, i) => (t['a' + (i + 1)] = id))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  cashier = await addStaff(A, '小周', { canVoid: true, canGift: true, discountFloor: 10, canRefund: true, canShift: true, extPerms: { tableWineStoreOther: true } })
  waiter = await addStaff(A, '阿杰', { extPerms: { tableWineStoreOther: true } })
  lead = await addStaff(A, '店长', { canSeeSales: true })
  t.boss = ok(await get(A, '/bar/shop/me'), '店主是谁').nickname
  await setModules(ctx.root, A, ['wine'])
  t.shift = ok(await post(cashier, '/bar/shift/open', {}), '开班')
})
after(async () => { await ctx.cleanup() })

test('打折、减免、抹零分开列：各几单、让了多少、谁给的；三样加起来就是"优惠"', async () => {
  const o1 = await orderOn(waiter, t.a1, 2) // 136
  ok(await discount(cashier, o1.id, 90), '小周打 9 折') // 122.40，打折让 13.60
  ok(await pay(cashier, o1.id, 12240), '收齐')
  const o2 = await orderOn(waiter, t.a2, 1) // 68
  ok(await discount(A, o2.id, 100, 800), '店主减免 8 元') // 60，减免让 8
  ok(await pay(cashier, o2.id, 6000), '收齐')
  const o3 = await orderOn(waiter, t.a3, 1) // 68
  ok(await discount(cashier, o3.id, 95), '小周 9.5 折') // 64.60，打折让 3.40
  ok(await wipe(cashier, o3.id, true), '小周再抹零') // 64.60 → 64，抹零让 0.60
  ok(await pay(cashier, o3.id, 6400), '收齐')
  const r = await report()
  assert.equal(r.orderCount, 3)
  assert.deepEqual([r.rateCount, r.rateAmount], [2, 1360 + 340], '打折：两单')
  assert.deepEqual([r.reduceCount, r.reduceAmount], [1, 800], '减免：一单')
  assert.deepEqual([r.wipeCount, r.wipeAmount], [1, 60], '抹零：一单')
  assert.deepEqual([r.discountCount, r.discountAmount], [3, 1360 + 340 + 800 + 60], '优惠：三样合计，三单')
  assert.equal(r.rateAmount + r.reduceAmount + r.wipeAmount, r.discountAmount)
  const zhou = r.operators.find((x) => x.name === '小周')
  const boss = r.operators.find((x) => x.name === t.boss)
  assert.deepEqual([zhou.rateOff, zhou.reduceOff, zhou.wipeOff, zhou.discountAmount], [1700, 0, 60, 1760], '小周给的')
  assert.deepEqual([boss.rateOff, boss.reduceOff, boss.wipeOff, boss.discountAmount], [0, 800, 0, 800], '店主给的')
  t.o1 = o1.id
})

test('点过酒又全退掉再撤台的单，"其中整单作废"算一单；没点过酒的撤台不算；退单的钱不重复算', async () => {
  const o4 = await orderOn(waiter, t.a4, 2)
  ok(await post(cashier, '/bar/order/void-item', { itemId: o4.itemId, quantity: 2, reason: '点错了' }), '两杯都退掉')
  let r = await report()
  assert.deepEqual([r.voidCount, r.voidAmount, r.cancelCount], [2, 13600, 0])
  ok(await post(A, '/bar/shop-setting/params', { postpayAllowCancel: true }), '允许全退后结单撤台')
  ok(await post(waiter, '/bar/order/cancel', { id: o4.id }), '撤台')
  const o5 = ok(await post(waiter, '/bar/order/open', { tableId: t.a5, guests: 2 }), '开台')
  ok(await post(waiter, '/bar/order/cancel', { id: o5 }), '没点酒就撤台')
  r = await report()
  assert.equal(r.cancelCount, 1, '点过酒的那张算整单作废，没点过的不算')
  assert.deepEqual([r.voidCount, r.voidAmount], [2, 13600], '退单的份数、金额跟撤台前一样，不另算钱')
})

test('没结的桌逐张列：桌号、开台时间、还差多少；反结账中的单就算还差 0 也列', async () => {
  const o6 = await orderOn(waiter, t.a6, 1) // 还差 68
  const o7 = await orderOn(waiter, t.a7, 2) // 136，先收 50，还差 86
  ok(await pay(cashier, o7.id, 5000), '先收 50')
  const o8 = await orderOn(waiter, t.a8, 1)
  ok(await pay(cashier, o8.id, 6800), '收齐')
  ok(await post(A, '/bar/order/reopen', { orderId: o8.id }), '店主反结账')
  const r = await report()
  const rows = Object.fromEntries(r.unpaid.map((u) => [u.orderId, u]))
  assert.deepEqual(Object.keys(rows).map(Number).sort((a, b) => a - b), [o6.id, o7.id, o8.id].sort((a, b) => a - b), '三张，不多不少')
  assert.deepEqual([rows[o6.id].tableNo, rows[o6.id].remaining, rows[o6.id].reopened], ['A6', 6800, false])
  assert.deepEqual([rows[o7.id].tableNo, rows[o7.id].remaining, rows[o7.id].reopened], ['A7', 8600, false])
  assert.deepEqual([rows[o8.id].tableNo, rows[o8.id].remaining, rows[o8.id].reopened], ['A8', 0, true], '反结账中的，还差 0 也列上')
  assert.ok(r.unpaid.every((u) => u.openedAt > 0), '写着几点开的台')
  assert.deepEqual([r.unpaidCount, r.unpaidAmount], [3, 6800 + 8600], '金额就是各桌还差的')
  // 这一班里的反结账：桌号、谁、改前应收；还没重新结清，改后应收是空
  assert.deepEqual(r.reopens.map((x) => [x.orderId, x.tableNo, x.operatorName, x.beforeAmount, x.afterAmount ?? null]), [[o8.id, 'A8', t.boss, 6800, null]])
  assert.equal(r.reopenCount, 1)
  assert.equal(r.orderCount, 3, '反结账的那张：结清一次、冲掉一次，不算单数')
})

test('退单、赠送、退款逐条列出，带原因、谁、几点', async () => {
  const o9 = await orderOn(waiter, t.a9, 2)
  ok(await post(cashier, '/bar/order/gift-item', { itemId: o9.itemId, quantity: 1, reason: '熟客' }), '送一杯')
  const cash9 = ok(await pay(cashier, o9.id, 6800), '收齐')
  ok(await post(cashier, '/bar/pay/refund', { paymentId: cash9, amount: 2000, reason: '客人不满意' }), '结清后退 20')
  const r = await report()
  const line = (a) => [a.tableNo, a.productName, a.quantity, a.amount, a.reason, a.operatorName, a.promo]
  assert.deepEqual(r.adjusts.filter((a) => a.type === 1).map(line), [['A4', '金汤力', 2, 13600, '点错了', '小周', false]], '退单')
  assert.deepEqual(r.adjusts.filter((a) => a.type === 2).map(line), [['A9', '金汤力', 1, 6800, '熟客', '小周', false]], '赠送')
  assert.deepEqual(r.refunds.map((f) => [f.tableNo, f.method, f.amount, f.reason, f.afterSettle, f.refundedByName]), [['A9', 3, 2000, '客人不满意', true, '小周']], '退款')
  assert.ok(r.adjusts.every((a) => a.operatedAt > 0) && r.refunds.every((f) => f.refundedAt > 0), '都写着几点')
  assert.deepEqual([r.giftCount, r.giftAmount, r.refundCount, r.refundAmount], [1, 6800, 1, 2000])
})

test('存取酒进交班单：开通了存酒的店，这一班存了几瓶、取了几次、谁做的；没开通的店没有这一块', async () => {
  assert.ok(!(await report()).parts.some((x) => x.module === 'wine'), '开通了存酒、这一班还没存取过：不加这一块（不出"存 0 瓶 · 取 0 次"）')
  const [w1] = ok(await post(waiter, '/bar/wine/store', { customerName: '王先生', customerPhone: '13800006621', productName: '麦卡伦 12 年', remain: 50, count: 1, days: 30 }), '阿杰存一瓶开过的')
  ok(await post(cashier, '/bar/wine/store', { customerName: '赵先生', customerPhone: '13900007788', productName: '山崎 12 年', remain: 100, count: 2, days: 90 }), '小周存两瓶没开的')
  ok(await post(waiter, '/bar/wine/take', { id: w1, remainAfter: 0, customerPhone: '13800006621' }), '阿杰把开过的那瓶取完（整改 E：要报对客人的手机号）')
  const part = (await report()).parts.find((x) => x.module === 'wine')
  assert.ok(part, '交班单里有存取酒这一块')
  assert.equal(part.title, '存取酒')
  assert.deepEqual(part.cells.map((c) => [c.label, c.value]), [['存', '3 瓶'], ['取', '1 次']])
  assert.equal(part.rows.length, 4, '逐条记录')
  assert.deepEqual(part.rows.map((x) => x.who), ['阿杰', '小周', '小周', '阿杰'], '晚的在前，写着谁做的')
  assert.equal(part.rows[0].text, '取 · 王先生 · 麦卡伦 12 年 · 取完')
  assert.equal(part.rows[3].text, '存 · 王先生 · 麦卡伦 12 年 · 余瓶 0.5 支', 'v1.0.8 统一余瓶 0.X 支口径')
  assert.ok(part.rows.every((x) => x.at > 0), '写着几点')
  // 没开通存酒的店：交班单上没有这一块
  ok(await post(C, '/bar/shift/open', {}), 'C 店开班')
  assert.deepEqual((await current(C)).report.parts, [], '没开通存酒，交班单上没有这一块')
})

test('交班记录：营业中也能翻；连交 25 班，一页 20 班，往前翻是剩下的 5 班，不重不漏', async () => {
  const ids = []
  for (let i = 1; i <= 25; i++) {
    const id = ok(await post(D, '/bar/shift/open', { floatAmount: 0 }), `开第 ${i} 班`)
    ok(await post(D, '/bar/shift/close', { shiftId: id, cashCounted: i }), `交第 ${i} 班`)
    ids.push(id)
  }
  ok(await post(D, '/bar/shift/open', {}), '再开一班，现在是营业中')
  const first = ok(await get(D, '/bar/shift/list'), '第一页')
  assert.equal(first.length, 20)
  const second = ok(await get(D, '/bar/shift/list', { beforeId: first.at(-1).id }), '往前翻')
  assert.equal(second.length, 5, '不到 20 班，就是翻到头了')
  assert.deepEqual([...first, ...second].map((x) => x.id), [...ids].reverse(), '从新到旧，不重不漏')
  assert.deepEqual([...first, ...second].map((x) => x.cashCounted), ids.map((_, i) => i + 1).reverse())
  assert.ok([...first, ...second].every((x) => x.status === 1 && x.report == null), '只有交了的班，列表里不带整张账')
  assert.equal(ok(await get(D, '/bar/shift/list', { beforeId: second.at(-1).id }), '再往前').length, 0)
})

test('谁能看哪一班：只能看营业数的人取不到进行中那一班的账，交了的能看；有交班权限的都能看', async () => {
  fail(await get(lead, '/bar/shift/get', { id: t.shift }), '只开了"看营业数"，按编号取不到进行中那一班')
  assert.equal((await current(lead)).report, null, '"本班"里也看不到钱')
  assert.ok(ok(await get(cashier, '/bar/shift/get', { id: t.shift }), '有交班权限的能看进行中的').report)
  ok(await post(cashier, '/bar/shift/close', { shiftId: t.shift, cashCounted: 0 }), '交班')
  const a = ok(await get(lead, '/bar/shift/get', { id: t.shift }), '交了的，能看营业数的人能看')
  const b = ok(await get(cashier, '/bar/shift/get', { id: t.shift }), '有交班权限的也能看')
  assert.deepEqual(a.report, b.report)
  assert.ok(a.report.orderCount > 0)
  assert.equal(ok(await get(lead, '/bar/shift/list'), '能看营业数的人翻交班记录')[0].id, t.shift)
  fail(await get(waiter, '/bar/shift/get', { id: t.shift }), '两样都没有的看不了')
  fail(await get(waiter, '/bar/shift/list'), '交班记录也看不了')
})

test('带旧班的编号交班：报"这一班已经交了"，新开的班不受影响', async () => {
  await orderOn(waiter, t.a10, 1) // 没有班，开台时自动开下一班
  const now = await currentShiftId(cashier)
  assert.ok(now && now !== t.shift)
  const r = await post(cashier, '/bar/shift/close', { shiftId: t.shift, cashCounted: 0 })
  assert.equal(r.code, SHIFT_CHANGED, `应该报"这一班已经交了"：${r.code} ${r.msg}`)
  const s = await current(cashier)
  assert.deepEqual([s.id, s.status], [now, 0], '新开的班还开着')
})

test('交了的班里结的单后来被反结账：看那一班时标出来，存下来的数一分不动', async () => {
  const before = ok(await get(A, '/bar/shift/get', { id: t.shift }), '取上一班')
  assert.deepEqual(before.laterReopens, [], '还没有')
  ok(await post(A, '/bar/order/reopen', { orderId: t.o1 }), '店主反结账上一班结的 A1')
  const after = ok(await get(A, '/bar/shift/get', { id: t.shift }), '再取上一班')
  assert.deepEqual(after.laterReopens.map((x) => [x.orderId, x.tableNo, x.operatorName, x.beforeAmount]), [[t.o1, 'A1', t.boss, 12240]],
    '上一班里自己反结账的 A8 不在这里，只有后来的 A1')
  assert.ok(after.laterReopens[0].operatedAt > 0)
  assert.deepEqual(after.report, before.report, '上一班存下来的交班单一分不动')
  const r = await report()
  assert.deepEqual(r.reopens.map((x) => [x.orderId, x.beforeAmount]), [[t.o1, 12240]], '反结账记在这一班')
})
