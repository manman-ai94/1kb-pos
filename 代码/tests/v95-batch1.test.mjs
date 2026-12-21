// 0.9.5 第一批（交接单 0.9.5 第 ③ 项 1–7、第 ⑦ 项）后端部分：
// #1 单据详情带营销（staffName）和开台到清台的每一轮（batches）
// #3 「Q1-复1」清台的单归回主桌 Q1 的复台列表；查临时桌返回空；Q10 不会混进 Q1
// #5 预订称呼、手机号选填；4 位尾号到店记成熟客尾号（不编假手机号）；11 位照旧；别的长度报错
// #8 改开台信息能改手机号（尾号同步）；店员拿不到完整号码，按单号查卡；只有尾号的单不查卡；两店隔离
// #9 改岗位权限：可赠送商品清单不被冲掉；关掉"经手现金"马上生效
// #14 看板桌台排行带区域（「Q1-复1」按主桌区域）和每张单的明细
// （#11 今日脉搏 25 个整点在 v62-board-range、v62-pulse、v94-rank-pulse、v67-ai-copilot 里测）
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid } from './lib.mjs'

const CASH = 3
let ctx, A, B, jie, waiter, hall, terrace
const p = {}
const T = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const openList = (who = A) => get(who, '/bar/order/open-list').then((r) => ok(r, '在座单'))
const orderOf = async (id, who = A) => (await openList(who)).find((o) => o.id === id)

/** 开台、点 items（[[商品, 份数]]），回单号 */
async function openWith(who, tableId, items, extra = {}) {
  const id = ok(await post(who, '/bar/order/open', { tableId, guests: 2, ...extra }), '开台')
  if (items.length) ok(await post(who, '/bar/order/place', { orderId: id, items: items.map(([productId, quantity]) => ({ productId, quantity })), requestId: rid() }), '点单')
  return id
}
const payCash = async (orderId, amount) => ok(await post(A, '/bar/pay/pay', { orderId, method: CASH, amount, clearTable: true, requestId: rid() }), '现金结清清台')

before(async () => {
  ctx = await createShops(['A', 'B'], '0.9.5 第一批测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member'])
  await setModules(ctx.root, B, ['member'])
  hall = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建大厅')
  terrace = ok(await post(A, '/bar/area/create', { name: '露台' }), '建露台')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId: hall, prefix: 'Q', start: 1, count: 11, seats: 4 }), '建大厅桌')
  ids.forEach((id, i) => { T['Q' + (i + 1)] = id })
  T.P1 = ok(await post(A, '/bar/table/batch-create', { areaId: terrace, prefix: 'P', start: 1, count: 1, seats: 4 }), '建露台桌')[0]
  const cat = ok(await post(A, '/bar/category/create', { name: '酒水' }), '建分类')
  p.beer = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '精酿', price: 6000, requestId: rid() }), '建精酿')
  p.whisky = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '威士忌', price: 9000, requestId: rid() }), '建威士忌')
  jie = await addStaff(A, '吧台阿杰', { canShift: true, canRefund: true, canVoid: true, canGift: true, canCash: true })
  waiter = await addStaff(A, '外场小王', { canCash: false, canGift: true })
})
after(async () => { await ctx.cleanup() })

test('#1 单据详情带营销名和开台到清台的每一轮（每轮的服务员、明细）', async () => {
  const id = await openWith(A, T.Q2, [[p.beer, 1]], { staffId: jie.userId })
  ok(await post(waiter, '/bar/order/place', { orderId: id, items: [{ productId: p.whisky, quantity: 1 }], requestId: rid() }), '第 2 轮')
  await payCash(id, 15000)
  const d = ok(await get(A, '/bar/order/get', { id }), '取单详情')
  assert.equal(d.staffId, jie.userId)
  assert.equal(d.staffName, '吧台阿杰', '营销名')
  assert.deepEqual(d.batches.map((b) => [b.batchNo, b.items.map((i) => i.productName)]), [[1, ['精酿']], [2, ['威士忌']]], '两轮都在')
  assert.equal(d.batches[1].orderedByName, '外场小王', '第 2 轮是谁点的')
  const walkIn = await openWith(A, T.Q9, [])
  assert.equal(ok(await get(A, '/bar/order/get', { id: walkIn }), '自来客').staffName ?? null, null, '没指定营销是空')
  ok(await post(A, '/bar/order/cancel', { id: walkIn }), '撤掉空台')
})

test('#3 复台：「Q1-复1」清台的单归回 Q1 的列表；查临时桌回空；Q10 的单不混进 Q1', async () => {
  const old = await openWith(A, T.Q1, [[p.beer, 1]])
  await payCash(old, 6000)
  const q10 = await openWith(A, T.Q10, [[p.beer, 1]])
  await payCash(q10, 6000)
  // Q1 坐了新客人，再复台旧单 → 生成 Q1-复1；结清清台
  T.newGuest = await openWith(A, T.Q1, [])
  const r = ok(await post(A, '/bar/order/reopen-table', { orderId: old, tableId: T.Q1 }), '占桌复台')
  assert.equal(r.tableNo, 'Q1-复1')
  T.Q1temp = r.tableId
  ok(await post(A, '/bar/pay/settle', { orderId: old, clearTable: true }), '结清清台 Q1-复1')
  const list = ok(await get(A, '/bar/order/reopen-candidates', { tableId: T.Q1 }), 'Q1 的复台列表')
  assert.ok(list.some((c) => c.orderId === old && c.tableNo === 'Q1-复1'), '在临时桌清台的单归回 Q1')
  assert.ok(!list.some((c) => c.orderId === q10), 'Q10 的单不混进 Q1')
  assert.equal(list.filter((c) => c.orderId === old).length, 1, '不重复')
  assert.deepEqual(ok(await get(A, '/bar/order/reopen-candidates', { tableId: T.Q1temp }), '临时桌的复台列表'), [], '查临时复台桌回空')
  const l10 = ok(await get(A, '/bar/order/reopen-candidates', { tableId: T.Q10 }), 'Q10 的复台列表')
  assert.ok(l10.some((c) => c.orderId === q10) && !l10.some((c) => c.orderId === old), 'Q10 只有自己的')
  // 按清台时间倒序：后清的在前
  const at = list.map((c) => c.closedAt)
  assert.deepEqual(at, at.slice().sort((a, b) => b - a))
  ok(await post(A, '/bar/order/cancel', { id: T.newGuest }), '撤掉新客的空台')
})

test('#5 预订称呼和手机号选填：不填能订；4 位尾号到店记成熟客尾号；11 位照旧；别的长度报错', async () => {
  // 什么都不填
  const r0 = ok(await post(jie, '/bar/reserve/create', { tableId: T.Q3, guests: 2, arriveTime: '21:00', deposit: 0, requestId: rid() }), '不填称呼和手机号也能订')
  const locked = ok(await get(jie, '/bar/reserve/list'), '预订列表').find((x) => x.id === r0)
  assert.ok(locked, '列表里有')
  assert.equal(locked.name, '', '称呼存空串')
  assert.ok(!locked.phone && !locked.phoneTail, '没有手机号')
  ok(await post(jie, '/bar/reserve/cancel', { id: r0, forfeit: false }), '取消')
  // 4 位尾号
  const r4 = ok(await post(jie, '/bar/reserve/create', { tableId: T.Q4, name: '', phone: '8842', guests: 2, arriveTime: '21:00', deposit: 0, requestId: rid() }), '4 位尾号')
  T.o4 = ok(await post(jie, '/bar/reserve/arrive', { id: r4 }), '到店开台')
  const o4 = await orderOf(T.o4)
  assert.equal(o4.customerTail, '8842', '记成熟客尾号')
  assert.ok(!o4.reservePhone && !o4.hasReservePhone, '不编假的 11 位号')
  // 11 位
  const r11 = ok(await post(jie, '/bar/reserve/create', { tableId: T.Q5, name: '林先生', phone: '13800138842', guests: 2, arriveTime: '21:00', deposit: 0, requestId: rid() }), '11 位')
  T.o5 = ok(await post(jie, '/bar/reserve/arrive', { id: r11 }), '到店开台')
  const o5 = await orderOf(T.o5)
  assert.deepEqual([o5.reservePhone, o5.customerTail, o5.customerName], ['13800138842', '8842', '林先生'], '店主看到完整号码')
  const o5staff = await orderOf(T.o5, jie)
  assert.deepEqual([o5staff.reservePhone ?? null, o5staff.hasReservePhone, o5staff.reservePhoneTail, o5staff.customerTail], [null, true, '8842', '8842'], '店员只拿到尾号和标记（P0-4 不变）')
  // 别的长度
  for (const bad of ['123', '13800', '138001388421', '2380013884']) {
    const r = await post(jie, '/bar/reserve/create', { tableId: T.Q6, phone: bad, guests: 2, arriveTime: '21:00', deposit: 0, requestId: rid() })
    assert.equal(r.code, 1100039010, bad + ' 要报错')
    assert.equal(r.msg, '手机号请填 11 位或 4 位尾号，也可不填')
  }
})

test('#8 改开台信息能改手机号（尾号同步、能清掉）；按单号查卡：店员可用、只有尾号不查、没权限拦、两店隔离', async () => {
  // Q4 那张单原来只有尾号 8842：补上 11 位号，尾号跟着变
  ok(await post(jie, '/bar/order/update-open-info', { orderId: T.o4, reservePhone: '13900139001' }), '补手机号')
  let o4 = await orderOf(T.o4)
  assert.deepEqual([o4.reservePhone, o4.customerTail], ['13900139001', '9001'])
  // 同时带了尾号：以带的尾号为准
  ok(await post(jie, '/bar/order/update-open-info', { orderId: T.o4, reservePhone: '13900139001', customerTail: '1234' }), '号码和尾号一起改')
  assert.equal((await orderOf(T.o4)).customerTail, '1234')
  ok(await post(jie, '/bar/order/update-open-info', { orderId: T.o4, customerTail: '9001' }), '尾号改回来')
  assert.equal((await post(jie, '/bar/order/update-open-info', { orderId: T.o4, reservePhone: '1390013' })).code !== 0, true, '号码不对要报错')
  // 会员卡：13900139001 有卡
  ok(await post(jie, '/bar/member/topup', { phone: '13900139001', name: '赵姐', principal: 50000, gift: 0, payMethod: CASH, requestId: rid() }), '建卡')
  const byOrder = ok(await get(jie, '/bar/member/find', { orderId: T.o4 }), '店员按单号查卡')
  assert.equal(byOrder && byOrder.phone, '****9001', '非店主按单查卡必须脱敏为 ****尾号')
  assert.equal(byOrder && byOrder.name, '赵姐', '查到这张单登记号码的卡')
  assert.equal(ok(await get(A, '/bar/member/find', { orderId: T.o4 }), '店主按单号查卡').phone, '13900139001', '店主按单查卡保留完整号')
  assert.equal(ok(await get(jie, '/bar/member/find', { orderId: T.o5 }), '有号没卡'), null, '号码没开卡回空')
  // 只有尾号 9001 的单：不按尾号猜（同尾号的卡就在店里）
  const tailOnly = await openWith(A, T.Q6, [], { customerTail: '9001' })
  assert.equal(ok(await get(jie, '/bar/member/find', { orderId: tailOnly }), '只有尾号'), null, '只有尾号的单不查卡')
  // 按手机号查照旧
  assert.equal(ok(await get(jie, '/bar/member/find', { phone: '13900139001' }), '按号查').name, '赵姐')
  // 没有经手现金权限的拦
  assert.notEqual((await get(waiter, '/bar/member/find', { orderId: T.o4 })).code, 0, '没有经手现金权限不能查卡')
  // 两店隔离：B 店拿 A 店的单号查不到
  assert.equal(ok(await get(B, '/bar/member/find', { orderId: T.o4 }), 'B 店查'), null, 'B 店查不到 A 店的单')
  // 清掉号码
  ok(await post(jie, '/bar/order/update-open-info', { orderId: T.o4, reservePhone: '' }), '清掉号码')
  o4 = await orderOf(T.o4)
  assert.ok(!o4.reservePhone && !o4.hasReservePhone, '号码清掉了')
  assert.equal(ok(await get(jie, '/bar/member/find', { orderId: T.o4 }), '清掉后'), null)
  for (const id of [T.o4, T.o5, tailOnly]) ok(await post(A, '/bar/order/cancel', { id }), '撤台')
})

test('#9 改岗位权限：可赠送商品清单、限额、折扣不被冲掉；关掉经手现金马上生效；店员改不了', async () => {
  const pos = async () => ok(await get(A, '/bar/staff/position-list'), '岗位列表').find((x) => x.id === waiter.positionId)
  ok(await post(A, '/bar/staff/position-gift-products', { id: waiter.positionId, productIds: [p.beer] }), '只许送精酿')
  const before = await pos()
  assert.deepEqual(before.giftProductIds, [p.beer])
  assert.equal((await get(waiter, '/bar/member/find', { phone: '13900139001' })).code !== 0, true, '没开经手现金查不了卡')
  // 照前端 saveShopPositionPerms 的做法：取最新全部字段，合上改的那一项，整条交回去
  const { staffCount, editable, assignable, giftProductIds, ...rest } = before
  ok(await post(A, '/bar/staff/position-update', { ...rest, canCash: true }), '开经手现金')
  const after1 = await pos()
  assert.equal(after1.canCash, true)
  assert.deepEqual(after1.giftProductIds, [p.beer], '可赠送商品清单没被冲掉')
  assert.deepEqual([after1.canGift, after1.giftLimited, after1.discountFloor, after1.name], [before.canGift, before.giftLimited, before.discountFloor, before.name], '别的栏不变')
  ok(await get(waiter, '/bar/member/find', { phone: '13900139001' }), '开了马上就能查卡')
  ok(await post(A, '/bar/staff/position-update', { ...rest, canCash: false }), '再关掉')
  assert.notEqual((await get(waiter, '/bar/member/find', { phone: '13900139001' })).code, 0, '关了马上就不能')
  assert.deepEqual((await pos()).giftProductIds, [p.beer], '还是只许送精酿')
  // 店员（没有后台管理）改不了岗位
  assert.notEqual((await post(jie, '/bar/staff/position-update', { ...rest, canCash: true })).code, 0, '店员改不了')
  assert.equal((await pos()).canCash, false)
})

test('#14 看板桌台排行：全店区域、每桌区域（「Q1-复1」按主桌）、每张单的明细；没有看营业数的拦', async () => {
  // 露台 P1：点 2 份精酿退 1 份，不结
  const p1 = await openWith(A, T.P1, [[p.beer, 2]], { staffId: jie.userId })
  const item = ok(await get(A, '/bar/order/get', { id: p1 }), '取 P1').batches[0].items[0]
  ok(await post(A, '/bar/order/void-item', { itemId: item.id, quantity: 1, reason: '点多了', requestId: rid() }), '退 1 份')
  const d = ok(await get(A, '/bar/work/dashboard-cards', { range: 'today' }), '看板卡片')
  assert.deepEqual(d.areas.map((a) => a.name), ['大厅', '露台'], '全店区域按顺序')
  const row = (no) => d.tableRank.find((r) => r.tableNo === no)
  // Q2：一张已结清的单，两轮，现金
  const q2 = row('Q2')
  assert.deepEqual([q2.areaId, q2.areaName], [hall, '大厅'])
  assert.equal(q2.orders.length, 1)
  const o = q2.orders[0]
  assert.deepEqual([o.status, o.staffName, o.totalAmount, o.paidAmount, o.payText], [1, '吧台阿杰', 15000, 15000, '现金'])
  assert.match(o.orderNo, /^\d{5}$/)
  assert.ok(o.openedAt && o.closedAt)
  assert.deepEqual(o.items.map((i) => [i.name, i.quantity, i.amount, i.gifted, i.voided]), [['精酿', 1, 6000, false, false], ['威士忌', 1, 9000, false, false]])
  // 临时复台桌按主桌 Q1 的区域
  const temp = row('Q1-复1')
  assert.ok(temp, '临时复台桌那一行在')
  assert.deepEqual([temp.areaId, temp.areaName], [hall, '大厅'], '「Q1-复1」不落进"其他"')
  // 露台 P1：在座未结、有一份退掉的
  const pr = row('P1')
  assert.deepEqual([pr.areaId, pr.areaName], [terrace, '露台'])
  const po = pr.orders.find((x) => x.orderId === p1)
  assert.deepEqual([po.status, po.payText, po.totalAmount], [0, '未结', 6000])
  assert.deepEqual(po.items.map((i) => [i.name, i.quantity, i.amount, i.voided]), [['精酿', 1, 6000, false], ['精酿', 1, 6000, true]])
  // 别的段落（排行和以前一样按金额倒序）
  for (let i = 1; i < d.tableRank.length; i++) assert.ok(d.tableRank[i - 1].totalAmount >= d.tableRank[i].totalAmount)
  // B 店看不到 A 店的桌
  const db = ok(await get(B, '/bar/work/dashboard-cards', { range: 'today' }), 'B 店看板')
  assert.deepEqual([db.areas.length, db.tableRank.length], [0, 0], 'B 店什么都没有')
  // 没有看营业数权限的拦
  assert.notEqual((await get(waiter, '/bar/work/dashboard-cards', { range: 'today' })).code, 0)
})
