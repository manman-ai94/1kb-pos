// 岗位、权限、员工的测试。重点：没给权限的事做不了，给了才能做；别家店碰不到；停用的人马上掉线。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { call, createShops, addPosition, addStaff, clearPosition, barLogin, currentShiftId, wipe } from './lib.mjs'

let ctx, A, B, C
const t = {}
const p = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const me = async (who) => ok(await get(who, '/bar/shop/me'), '取我是谁')
const positions = async (who) => ok(await get(who, '/bar/staff/position-list'), '取岗位')
const staffList = async (who) => ok(await get(who, '/bar/staff/list'), '取员工')
// 岗位接口是整条覆盖、所有字段必填：什么都没开、不能优惠、每班赠送不限
const NONE = { canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100, canRefund: false, canShift: false, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false }
// 岗位的十样，按这个顺序比
const TEN = (x) => [x.canVoid, x.canGift, x.giftLimited, x.giftCap, x.discountFloor, x.canRefund, x.canShift, x.canSeeSales, x.canSeeBooks, x.canPromo, x.canAdmin]
// 开一张桌点一杯 68 的酒，返回 [订单编号, 明细编号]
const orderOn = async (who, tableId, quantity = 1) => {
  const id = ok(await post(who, '/bar/order/open', { tableId, guests: 2 }), '开台')
  ok(await post(who, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity }] }), '点单')
  const d = ok(await get(who, '/bar/order/get', { id }), '取订单')
  return [id, d.batches[0].items[0].id]
}
// 整改 D 起手动折扣只管打折、减免，抹零单独走 /bar/pay/wipe（见 lib.mjs 的 wipe）
const discount = (who, orderId, discountRate, reduceAmount = 0) => post(who, '/bar/pay/discount', { orderId, discountRate, reduceAmount })

before(async () => {
  ctx = await createShops(['A', 'B', 'C'], '员工测试')
  ;({ A, B, C } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 10, seats: 4 }), '建桌台')
  ids.forEach((id, i) => (t['a' + (i + 1)] = id))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
})
after(async () => { await ctx.cleanup() })

test('岗位：新店自带三个岗位，除了店长别的什么都没开；能加、能改、能删', async () => {
  const list = await positions(A)
  assert.deepEqual(list.map((x) => x.name), ['店长', '调酒师', '服务员'])
  const waiter = list.find((x) => x.name === '服务员')
  assert.deepEqual(TEN(waiter), [false, false, false, null, 100, false, false, false, false, false, false], '服务员默认什么都没开，等店主自己开')
  assert.deepEqual(TEN(list.find((x) => x.name === '店长')), [true, true, false, null, 70, true, true, true, false, true, true], '店长除了看账和提成都开，7 折，每班赠送不限')
  assert.equal((await positions(A)).length, 3, '再取一次不应该多出来')
  const id = ok(await post(A, '/bar/staff/position-create', { name: '领班', ...NONE, canVoid: true, discountFloor: 90 }), '加岗位')
  fail(await post(A, '/bar/staff/position-create', { name: '领班', ...NONE }), '岗位不能重名')
  fail(await post(A, '/bar/staff/position-create', { name: '乱填', ...NONE, discountFloor: 5 }), '最低折扣不能低于 1 折')
  fail(await post(A, '/bar/staff/position-create', { name: '乱填', ...NONE, discountFloor: 101 }), '最低折扣不能高于不打折')
  fail(await post(A, '/bar/staff/position-create', { name: '乱填', ...NONE, discountFloor: 88.5 }), '最低折扣不能带小数')
  ok(await post(A, '/bar/staff/position-update', { id, name: '领班', ...NONE, canVoid: true, canGift: true, discountFloor: 80 }), '改岗位')
  const changed = (await positions(A)).find((x) => x.id === id)
  assert.deepEqual([changed.canGift, changed.discountFloor, changed.staffCount], [true, 80, 0])
  ok(await post(A, '/bar/staff/position-delete', { id }), '没人的岗位可以删')
  assert.equal((await positions(A)).length, 3)
  t.waiterId = waiter.id
  t.managerId = list.find((x) => x.name === '店长').id
})

test('加员工：账号名在所有店里都不能重复；加好就能只凭账号密码登录，看到的是自己岗位的权限', async () => {
  const staff = await addStaff(A, '小周', {}, t.waiterId)
  assert.equal(staff.tenantId, A.tenantId, '只填账号密码，要能认出是 A 店')
  const mine = await me(staff)
  assert.deepEqual([mine.nickname, mine.owner, mine.perms.positionName, mine.perms.canVoid, mine.perms.discountFloor], ['小周', false, '服务员', false, 100])
  const boss = await me(A)
  assert.deepEqual([boss.owner, boss.perms.positionName, boss.perms.canRefund, boss.perms.discountFloor], [true, '店主', true, 10])
  // 同一个账号名，换一家店也不能再用
  const waiterB = (await positions(B)).find((x) => x.name === '服务员').id
  fail(await post(B, '/bar/staff/create', { nickname: '冒名', username: staff.username, password: 'abc12345', mobile: '', positionId: waiterB }), '别家店不能用同一个账号名')
  fail(await post(A, '/bar/staff/create', { nickname: '没岗位', username: 'x' + randomBytes(4).toString('hex'), password: 'abc12345', mobile: '' }), '必须选岗位')
  fail(await post(A, '/bar/staff/create', { nickname: '串岗', username: 'x' + randomBytes(4).toString('hex'), password: 'abc12345', mobile: '', positionId: waiterB }), '不能用别家店的岗位')
  fail(await post(A, '/bar/staff/create', { nickname: '短密码', username: 'x' + randomBytes(4).toString('hex'), password: '123', mobile: '', positionId: t.waiterId }), '密码太短')
  const list = await staffList(A)
  const row = list.find((x) => x.userId === staff.id)
  assert.deepEqual([row.nickname, row.positionName, row.owner, row.status], ['小周', '服务员', false, 0])
  assert.equal(list.filter((x) => x.owner).length, 1, '名单里有一个店主')
  assert.equal((await positions(A)).find((x) => x.id === t.waiterId).staffCount, 1)
  fail(await post(A, '/bar/staff/position-delete', { id: t.waiterId }), '岗位上还有人，删不掉')
  t.staff = staff
})

test('没给权限的事一样都做不了：退单、赠送、打折、退款、看营业数、改备用金、交班', async () => {
  const s = t.staff
  const [orderId, itemId] = await orderOn(s, t.a1, 2)
  fail(await post(s, '/bar/order/void-item', { itemId, quantity: 1, reason: '点错了' }), '服务员不能退单')
  fail(await post(s, '/bar/order/gift-item', { itemId, quantity: 1, reason: '熟客' }), '服务员不能赠送')
  fail(await discount(s, orderId, 90), '服务员不能打折')
  fail(await discount(s, orderId, 100, 100), '服务员不能减免')
  ok(await wipe(s, orderId, true), '抹零不管权限')
  ok(await wipe(s, orderId, false), '抹零谁都能取消')
  const paymentId = ok(await post(s, '/bar/pay/pay', { orderId, method: 3, amount: 13600 }), '收款不用权限')
  fail(await post(s, '/bar/pay/refund', { paymentId, amount: 100, reason: '收错了' }), '服务员不能退款')
  fail(await get(s, '/bar/work/boss'), '服务员不能看营业数')
  const shiftId = await currentShiftId(s)
  assert.ok(shiftId, '开台时已经自动开了一班')
  fail(await post(s, '/bar/shift/float', { shiftId, floatAmount: 0 }), '服务员不能改备用金（开班以后只有店主能改）')
  fail(await post(s, '/bar/shift/close', { shiftId, cashCounted: 0 }), '服务员不能交班')
  // "每人卖了多少"收在业绩和提成模块里：这家店没开通，自己的业绩也看不了
  fail(await get(s, '/bar/work/mine'), '没开通业绩和提成，看不了自己的业绩')
  const info = ok(await get(s, '/bar/pay/info', { orderId }), '取账')
  assert.deepEqual([info.total, info.paid, info.refunded], [13600, 13600, 0], '被拦下的操作不应该动到账')
})

test('店主给岗位开了权限，马上就能做；关掉，马上就不能做', async () => {
  const s = t.staff
  const [orderId, itemId] = await orderOn(s, t.a2, 3)
  ok(await post(A, '/bar/staff/position-update', { id: t.waiterId, name: '服务员', ...NONE, canVoid: true }), '给服务员开退单')
  ok(await post(s, '/bar/order/void-item', { itemId, quantity: 1, reason: '点错了' }), '开了就能退单')
  fail(await post(s, '/bar/order/gift-item', { itemId, quantity: 1, reason: '熟客' }), '只开了退单，赠送还是不行')
  assert.equal((await me(s)).perms.canVoid, true)
  ok(await post(A, '/bar/staff/position-update', { id: t.waiterId, name: '服务员', ...NONE, canGift: true }), '改成只开赠送')
  fail(await post(s, '/bar/order/void-item', { itemId, quantity: 1, reason: '点错了' }), '关了就不能退单')
  ok(await post(s, '/bar/order/gift-item', { itemId, quantity: 1, reason: '熟客' }), '开了就能赠送')
  assert.equal(ok(await get(s, '/bar/pay/info', { orderId }), '取账').total, 6800, '点 3 份，退 1 份送 1 份，还收 1 份的钱')
  ok(await post(A, '/bar/staff/position-update', { id: t.waiterId, name: '服务员', ...NONE }), '全关掉')
})

test('折扣权限有深度：最多优惠到 9 折的人，打不了 8 折，减免也不能超', async () => {
  const s = await addStaff(A, '阿杰', { discountFloor: 90 })
  const [orderId] = await orderOn(s, t.a3, 2) // 合计 136
  ok(await discount(s, orderId, 90), '9 折可以')
  fail(await discount(s, orderId, 89), '8.9 折不行')
  fail(await discount(s, orderId, 80), '8 折不行')
  ok(await discount(s, orderId, 100, 1360), '减免 13.6 元，正好是 9 折，可以')
  fail(await discount(s, orderId, 100, 1361), '再多减 1 分就不行')
  fail(await discount(s, orderId, 95, 1000), '9.5 折再减 10 元，低于 9 折，不行')
  ok(await discount(s, orderId, 95, 680), '9.5 折再减 6.8 元，正好 9 折，可以')
  ok(await wipe(s, orderId, true), '再抹零也可以')
  ok(await discount(A, orderId, 50), '店主不受限')
  // 整改 D：别人给的折扣只有本人、店主、权限不低于他的人能改；店主给的只有店主能改
  fail(await discount(s, orderId, 100), '阿杰撤不了店主给的折扣')
  ok(await discount(A, orderId, 100), '店主本人能撤')
  assert.equal((await me(s)).perms.discountFloor, 90)
})

test('店长默认什么都能做（看账和提成除外），能管员工但改不了自己的岗位；还没分岗位的人什么都做不了', async () => {
  const manager = await addStaff(A, '店长老王', {}, t.managerId)
  const [orderId, itemId] = await orderOn(manager, t.a4, 2)
  ok(await post(manager, '/bar/order/gift-item', { itemId, quantity: 1, reason: '熟客' }), '店长能赠送')
  ok(await discount(manager, orderId, 70), '店长能打到 7 折')
  fail(await discount(manager, orderId, 60), '店长也打不了 6 折')
  ok(await get(manager, '/bar/work/boss'), '店长能看营业数')
  // 店长开着"后台管理"：能看员工页、能在自己的岗位上加人；改不了自己所在的岗位（细的在 fix-b-manager）
  ok(await get(manager, '/bar/staff/list'), '店长能看员工页')
  fail(await post(manager, '/bar/staff/position-update', { id: t.managerId, name: '店长', ...NONE, discountFloor: 10 }), '店长不能给自己加权限')
  assert.equal((await positions(A)).find((x) => x.id === t.managerId).discountFloor, 70, '店长岗位没被改')
  ok(await post(manager, '/bar/staff/create', { nickname: '自己人', username: 'x' + randomBytes(4).toString('hex'), password: 'abc12345', mobile: '', positionId: t.managerId }), '店长能在自己的岗位上加人')
  // 没分岗位的账号（以前店主用底座的接口直接建的就是这样；"店铺"套餐里没有底座的建账号权限以后造不出来了，
  // 小事 8 起先在员工页加一个服务员，再在库里把他的岗位清成空）
  const raw = await addStaff(A, '没分岗位', {}, t.waiterId)
  clearPosition(A, raw.id)
  const [rawOrder, rawItem] = await orderOn(raw, t.a5, 1)
  fail(await post(raw, '/bar/order/void-item', { itemId: rawItem, quantity: 1, reason: '点错了' }), '没分岗位不能退单')
  fail(await discount(raw, rawOrder, 90), '没分岗位不能打折')
  assert.equal((await me(raw)).perms.positionName, '')
})

test('改员工：换岗位权限跟着换；改密码、停用之后，他已经登录的手机马上掉线', async () => {
  const s = await addStaff(A, '小雨', { canVoid: true })
  assert.equal((await me(s)).perms.canVoid, true)
  ok(await post(A, '/bar/staff/update', { userId: s.id, nickname: '小雨', mobile: '13800001111', positionId: t.waiterId }), '换到服务员')
  const mine = await me(s)
  assert.deepEqual([mine.perms.positionName, mine.perms.canVoid], ['服务员', false])
  const other = await addStaff(A, '大刘', {}, t.waiterId)
  fail(await post(A, '/bar/staff/update', { userId: other.id, nickname: '大刘', mobile: '13800001111', positionId: t.waiterId }), '手机号不能跟别人重复')
  // 改密码
  const newPassword = randomBytes(9).toString('base64url')
  ok(await post(A, '/bar/staff/update', { userId: s.id, nickname: '小雨', mobile: '13800001111', positionId: t.waiterId, password: newPassword }), '改密码')
  fail(await get(s, '/bar/shop/me'), '改了密码，原来登录的应该掉线')
  await assert.rejects(() => barLogin(s.username, s.password), '旧密码不能再登录')
  const again = await barLogin(s.username, newPassword)
  ok(await get(again, '/bar/shop/me'), '新密码能登录')
  // 停用
  fail(await post(A, '/bar/staff/status', { userId: s.id, status: 2 }), '状态只有停用和启用')
  ok(await post(A, '/bar/staff/status', { userId: s.id, status: 1 }), '停用')
  fail(await get(again, '/bar/shop/me'), '停用之后马上掉线')
  await assert.rejects(() => barLogin(s.username, newPassword), '停用的人不能登录')
  assert.equal((await staffList(A)).find((x) => x.userId === s.id).status, 1)
  ok(await post(A, '/bar/staff/status', { userId: s.id, status: 0 }), '启用')
  ok(await get(await barLogin(s.username, newPassword), '/bar/shop/me'), '启用之后又能登录')
  // 店主的账号不能在这里停用，也不能停用自己
  const owner = (await staffList(A)).find((x) => x.owner)
  fail(await post(A, '/bar/staff/status', { userId: owner.userId, status: 1 }), '店主不能被停用')
})

test('别家店碰不到：看不到、改不了、停不了别家的人和岗位', async () => {
  const s = t.staff
  assert.ok(!(await staffList(B)).some((x) => x.userId === s.id), 'B 店的名单里没有 A 店的人')
  assert.ok(!(await positions(B)).some((x) => x.id === t.waiterId), 'B 店看不到 A 店的岗位')
  fail(await post(B, '/bar/staff/update', { userId: s.id, nickname: '被改了', mobile: '', positionId: t.waiterId }), 'B 店不能改 A 店的人')
  fail(await post(B, '/bar/staff/status', { userId: s.id, status: 1 }), 'B 店不能停用 A 店的人')
  fail(await post(B, '/bar/staff/position-update', { id: t.waiterId, name: '被改了', ...NONE, canRefund: true }), 'B 店不能改 A 店的岗位')
  fail(await post(B, '/bar/staff/position-delete', { id: t.managerId }), 'B 店不能删 A 店的岗位')
  const row = (await staffList(A)).find((x) => x.userId === s.id)
  assert.deepEqual([row.nickname, row.status, row.positionName], ['小周', 0, '服务员'])
  ok(await get(s, '/bar/shop/me'), 'A 店的人没受影响')
  // 员工也不能调店主的接口
  fail(await get(s, '/bar/staff/list'), '员工不能看员工页')
  fail(await get(s, '/bar/staff/position-list'), '员工不能看岗位权限表')
})

test('新店自带的岗位只补一次：同时打开也只补三个；店主删光了不会再补回来', async () => {
  const results = await Promise.all(Array.from({ length: 5 }, () => get(C, '/bar/staff/position-list')))
  results.forEach((r) => ok(r, '同时打开员工页'))
  const list = await positions(C)
  assert.deepEqual(list.map((x) => x.name), ['店长', '调酒师', '服务员'], '同时打开五次，也只补了一遍')
  for (const x of list) ok(await post(C, '/bar/staff/position-delete', { id: x.id }), '删岗位')
  assert.deepEqual(await positions(C), [], '删光了就是空的，店长全开的岗位不会自己回来')
  assert.deepEqual(await positions(C), [], '再打开一次也一样')
})
