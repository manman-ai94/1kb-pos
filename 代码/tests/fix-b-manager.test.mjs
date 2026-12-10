// 整改 B：店长（岗位开了"后台管理"）管员工、岗位、酒单、桌台。
// 重点：只能给别人开不超过自己的；改不了自己所在的岗位、改不了比自己大的；店长改员工要真的改到（绕开底座的"数据范围"）；
// 别家店碰不到；只给店主的事店长做不了；改岗位是整条覆盖，每班赠送上限不会被悄悄改成不限。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { call, createShops, addPosition, addStaff, barLogin, setModules, currentShiftId, BASE_DEMO_PACKAGE } from './lib.mjs'

// 错误码（后端 ErrorCodeConstants）
const STAFF_NOT_EXISTS = 1100007006
const STAFF_MOBILE_TAKEN = 1100007008
const STAFF_IS_OWNER = 1100007009
const STAFF_IS_SELF = 1100007010
const PERM_GRANT_SWITCH = 1100007011
const PERM_GRANT_FLOOR = 1100007012
const PERM_GRANT_GIFT_CAP = 1100007013
const POSITION_IS_MINE = 1100007014
const POSITION_ABOVE_ME = 1100007015
const STAFF_ABOVE_ME = 1100007016
const STAFF_SELF_EDIT = 1100007017
const GIFT_CAP_INVALID = 1100007019
const FORBIDDEN = 403

let ctx, A, B
const pos = {} // A 店的岗位编号：店长、调酒师、服务员、合伙人
let manager // A 店的店长老王（新店自带的店长岗位）

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, code, what) => {
  if (code == null) assert.notEqual(r.code, 0, what)
  else assert.equal(r.code, code, `${what}：应该报 ${code}，实际 ${r.code} ${r.msg}`)
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const positions = async (who) => ok(await get(who, '/bar/staff/position-list'), '取岗位')
const staffList = async (who) => ok(await get(who, '/bar/staff/list'), '取员工')
const row = async (who, userId) => (await staffList(who)).find((x) => x.userId === userId)
const position = async (who, id) => (await positions(who)).find((x) => x.id === id)

// 岗位接口是整条覆盖：所有字段都带上。NONE 是什么都没开、不能优惠、每班赠送不限
const NONE = { canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100, canRefund: false, canShift: false, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false }
const SAVE = ['id', 'name', ...Object.keys(NONE)]
// 拿岗位表里的一行改几样，凑成改岗位的请求（其余字段照原样带上）
const edit = (p, change = {}) => ({ ...Object.fromEntries(SAVE.map((k) => [k, p[k]])), ...change })
const newUsername = () => 'm' + randomBytes(4).toString('hex')
const newPassword = () => randomBytes(9).toString('base64url')

before(async () => {
  ctx = await createShops(['A', 'B'], '店长测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['perf', 'ledger'])
  for (const x of await positions(A)) pos[x.name] = x.id
  manager = await addStaff(A, '老王', {}, pos['店长'])
})
after(async () => { await ctx.cleanup() })

test('① 新店自带的三个岗位：店长除了"看账和提成"都开、7 折、每班赠送不限；调酒师、服务员什么都没开', async () => {
  const list = await positions(A)
  assert.deepEqual(list.map((x) => x.name), ['店长', '调酒师', '服务员'])
  const pick = (x) => [x.canVoid, x.canGift, x.giftLimited, x.giftCap, x.discountFloor, x.canRefund, x.canShift, x.canSeeSales, x.canSeeBooks, x.canPromo, x.canAdmin]
  assert.deepEqual(pick(list[0]), [true, true, false, null, 70, true, true, true, false, true, true], '店长')
  for (const x of list.slice(1)) assert.deepEqual(pick(x), [false, false, false, null, 100, false, false, false, false, false, false], x.name)
  assert.ok(list.every((x) => x.editable && x.assignable), '店主看哪个岗位都能改、能分人')
})

test('② 店长能看员工名单和岗位表：自己的店长岗位、比自己大的合伙人改不了，调酒师、服务员能改', async () => {
  pos['合伙人'] = await addPosition(A, '合伙人', { canVoid: true, canGift: true, discountFloor: 50, canRefund: true, canShift: true, canSeeSales: true, canSeeBooks: true })
  const list = await positions(manager)
  const flag = (name) => { const x = list.find((y) => y.name === name); return [x.editable, x.assignable] }
  assert.deepEqual(flag('店长'), [false, true], '自己所在的岗位改不了，但能把人分进来')
  assert.deepEqual(flag('合伙人'), [false, false], '比自己大的岗位改不了，也不能把人分进去')
  assert.deepEqual(flag('调酒师'), [true, true])
  assert.deepEqual(flag('服务员'), [true, true])
  const staff = await staffList(manager)
  assert.ok(staff.some((x) => x.owner), '店长看得到整张名单（包括店主）')
  assert.equal(staff.find((x) => x.owner).editable, false, '店主那一行店长改不了')
  assert.equal(staff.find((x) => x.userId === manager.id).editable, false, '自己那一行改不了')
})

test('③ 店长加员工、换岗位：不能分到比自己大的岗位，改不了比自己大的人', async () => {
  const waiterId = ok(await post(manager, '/bar/staff/create', { nickname: '阿杰', username: newUsername(), password: newPassword(), mobile: '', positionId: pos['服务员'] }), '分到服务员')
  ok(await post(manager, '/bar/staff/create', { nickname: '副店长', username: newUsername(), password: newPassword(), mobile: '', positionId: pos['店长'] }), '分到跟自己一样的店长')
  fail(await post(manager, '/bar/staff/create', { nickname: '想当合伙人', username: newUsername(), password: newPassword(), mobile: '', positionId: pos['合伙人'] }), POSITION_ABOVE_ME, '分到合伙人')
  fail(await post(manager, '/bar/staff/update', { userId: waiterId, nickname: '阿杰', mobile: '', positionId: pos['合伙人'] }), POSITION_ABOVE_ME, '把服务员换到合伙人')
  assert.equal((await row(A, waiterId)).positionName, '服务员', '换岗位被拦下，岗位没变')
  const partner = await addStaff(A, '合伙人小李', {}, pos['合伙人'])
  fail(await post(manager, '/bar/staff/update', { userId: partner.id, nickname: '被改了', mobile: '', positionId: pos['合伙人'] }), STAFF_ABOVE_ME, '改合伙人岗位上的人')
  fail(await post(manager, '/bar/staff/status', { userId: partner.id, status: 1 }), STAFF_ABOVE_ME, '停用合伙人岗位上的人')
  const r = await row(A, partner.id)
  assert.deepEqual([r.nickname, r.status], ['合伙人小李', 0])
  const flags = await staffList(manager)
  assert.equal(flags.find((x) => x.userId === waiterId).editable, true, '服务员那一行店长能改')
  assert.equal(flags.find((x) => x.userId === partner.id).editable, false, '合伙人那一行店长改不了')
})

test('④ 店长建岗位、改岗位：不能开自己没有的、不能比自己的折扣深；改不了自己所在的、比自己大的', async () => {
  fail(await post(manager, '/bar/staff/position-create', { name: '会计', ...NONE, canSeeBooks: true }), PERM_GRANT_SWITCH, '开看账和提成')
  fail(await post(manager, '/bar/staff/position-create', { name: '大折扣', ...NONE, discountFloor: 60 }), PERM_GRANT_FLOOR, '6 折比店长的 7 折深')
  const id = ok(await post(manager, '/bar/staff/position-create', { name: '领班', ...NONE, canVoid: true, discountFloor: 75 }), '7.5 折可以')
  assert.deepEqual([(await position(A, id)).discountFloor, (await position(A, id)).canVoid], [75, true])
  const mine = await position(A, pos['店长'])
  fail(await post(manager, '/bar/staff/position-update', edit(mine, { discountFloor: 10 })), POSITION_IS_MINE, '改自己的店长岗位')
  fail(await post(manager, '/bar/staff/position-delete', { id: pos['店长'] }), POSITION_IS_MINE, '删自己的店长岗位')
  const partner = await position(A, pos['合伙人'])
  fail(await post(manager, '/bar/staff/position-update', edit(partner, { name: '合伙人' })), POSITION_ABOVE_ME, '改合伙人')
  fail(await post(manager, '/bar/staff/position-delete', { id: pos['合伙人'] }), POSITION_ABOVE_ME, '删合伙人')
  assert.equal((await position(A, pos['店长'])).discountFloor, 70, '被拦下的没改到')
  const bartender = await position(A, pos['调酒师'])
  ok(await post(manager, '/bar/staff/position-update', edit(bartender, { canVoid: true, discountFloor: 90 })), '改调酒师（不超过自己）')
  fail(await post(manager, '/bar/staff/position-update', edit(bartender, { canAdmin: true, canRefund: true, canSeeBooks: true })), PERM_GRANT_SWITCH, '给调酒师开自己没有的')
  ok(await post(manager, '/bar/staff/position-delete', { id }), '删自己建的、没人的岗位')
})

test('⑤ 店长改服务员：名字、手机号真的改到；重设密码掉线、要先改密码；停用马上掉线；改不了店主和自己', async () => {
  const s = await addStaff(A, '小雨', {}, pos['服务员'])
  const mobile = '139' + String(Date.now()).slice(-8)
  ok(await post(manager, '/bar/staff/update', { userId: s.id, nickname: '小雨改', mobile, positionId: pos['服务员'] }), '店长改名字、手机号')
  const r = await row(A, s.id)
  assert.deepEqual([r.nickname, r.mobile, r.positionName], ['小雨改', mobile, '服务员'], '用店主的名单核对：真的改到了')
  // 重设密码
  const pwdNew = newPassword()
  ok(await post(manager, '/bar/staff/update', { userId: s.id, nickname: '小雨改', mobile, positionId: pos['服务员'], password: pwdNew }), '店长重设密码')
  fail(await get(s, '/bar/shop/me'), null, '重设密码以后，他原来的登录掉线')
  await assert.rejects(() => barLogin(s.username, s.password), '旧密码登不上')
  const login = await call('POST', '/bar/auth/login', { body: { username: s.username, password: pwdNew } })
  assert.equal(login.code, 0, `新密码能登：${login.msg}`)
  assert.equal(login.data.mustChangePassword, true, '别人给他重设的密码，下次登录要先改')
  assert.equal((await row(A, s.id)).positionName, '服务员', '重设密码以后岗位还在')
  // 停用、启用
  const again = { tenantId: login.data.tenantId, token: login.data.accessToken }
  ok(await post(manager, '/bar/staff/status', { userId: s.id, status: 1 }), '店长停用他')
  fail(await get(again, '/bar/shop/me'), null, '停用之后马上掉线')
  assert.equal((await row(A, s.id)).status, 1, '店主的名单上是停用')
  ok(await post(manager, '/bar/staff/status', { userId: s.id, status: 0 }), '店长启用他')
  assert.equal((await row(A, s.id)).status, 0)
  // 店主、自己
  const owner = (await staffList(A)).find((x) => x.owner)
  fail(await post(manager, '/bar/staff/update', { userId: owner.userId, nickname: '被改了', mobile: '' }), STAFF_IS_OWNER, '改店主')
  fail(await post(manager, '/bar/staff/status', { userId: owner.userId, status: 1 }), STAFF_IS_OWNER, '停用店主')
  fail(await post(manager, '/bar/staff/update', { userId: manager.id, nickname: '老王', mobile: '', positionId: pos['店长'], password: newPassword() }), STAFF_SELF_EDIT, '改自己')
  fail(await post(manager, '/bar/staff/status', { userId: manager.id, status: 1 }), STAFF_IS_SELF, '停用自己')
  assert.equal((await row(A, owner.userId)).nickname, owner.nickname, '店主没被改')
  ok(await get(manager, '/bar/shop/me'), '店长自己没掉线')
})

test('⑥ 每班赠送上限也不能超过自己：店长不限时随便设；店长每班 200 元时，别人设 300 元或不限都不行，100 元行', async () => {
  const bartender = await position(A, pos['调酒师'])
  ok(await post(manager, '/bar/staff/position-update', edit(bartender, { canGift: true, giftLimited: true, giftCap: 500000 })), '店长不限：给调酒师设每班 5000 元')
  ok(await post(manager, '/bar/staff/position-update', edit(bartender, { canGift: true, giftLimited: false, giftCap: null })), '店长不限：给调酒师设不限')
  ok(await post(manager, '/bar/staff/position-update', edit(bartender, { canGift: false, giftLimited: false, giftCap: null })), '先把调酒师的赠送关掉')
  const mine = await position(A, pos['店长'])
  ok(await post(A, '/bar/staff/position-update', edit(mine, { giftLimited: true, giftCap: 20000 })), '店主把店长改成每班 200 元')
  assert.equal((await position(A, pos['店长'])).giftCap, 20000)
  fail(await post(manager, '/bar/staff/position-update', edit(bartender, { canGift: true, giftLimited: true, giftCap: 30000 })), PERM_GRANT_GIFT_CAP, '设 300 元')
  fail(await post(manager, '/bar/staff/position-update', edit(bartender, { canGift: true, giftLimited: false, giftCap: null })), PERM_GRANT_GIFT_CAP, '设不限')
  fail(await post(manager, '/bar/staff/position-create', { name: '大方', ...NONE, canGift: true }), PERM_GRANT_GIFT_CAP, '新建不限额的赠送岗位也不行')
  ok(await post(manager, '/bar/staff/position-update', edit(bartender, { canGift: true, giftLimited: true, giftCap: 10000 })), '设 100 元')
  assert.deepEqual([(await position(A, pos['调酒师'])).giftCap, (await position(A, pos['调酒师'])).canGift], [10000, true])
  ok(await post(manager, '/bar/staff/position-update', edit(bartender, { canGift: false, giftLimited: false, giftCap: null })), '赠送关着时额度不管')
  ok(await post(A, '/bar/staff/position-update', edit(mine, { giftLimited: false, giftCap: null })), '店主把店长改回不限')
})

test('⑦ 每班赠送额度：0、带小数、超过 10 万元都存不进；10 万元整和不限能存', async () => {
  const p = await position(A, pos['调酒师'])
  const before = (await position(A, pos['调酒师'])).giftCap
  fail(await post(A, '/bar/staff/position-update', edit(p, { canGift: true, giftLimited: true, giftCap: 0 })), GIFT_CAP_INVALID, '0')
  fail(await post(A, '/bar/staff/position-update', edit(p, { canGift: true, giftLimited: true, giftCap: 1234.5 })), null, '带小数')
  fail(await post(A, '/bar/staff/position-update', edit(p, { canGift: true, giftLimited: true, giftCap: 10000001 })), GIFT_CAP_INVALID, '超过 10 万元')
  assert.equal((await position(A, pos['调酒师'])).giftCap, before, '存不进的没改到')
  ok(await post(A, '/bar/staff/position-update', edit(p, { canGift: true, giftLimited: true, giftCap: 10000000 })), '10 万元整')
  assert.deepEqual([(await position(A, pos['调酒师'])).giftLimited, (await position(A, pos['调酒师'])).giftCap], [true, 10000000])
  ok(await post(A, '/bar/staff/position-update', edit(p, { canGift: true, giftLimited: false, giftCap: 5000 })), '不限：额度不管')
  const x = await position(A, pos['调酒师'])
  assert.deepEqual([x.giftLimited, x.giftCap], [false, null], '不限存成空')
  ok(await post(A, '/bar/staff/position-update', edit(x, { canGift: false })), '收回赠送')
})

test('⑧ 店长能建分类、商品、改价、建桌台；调酒师（没开后台管理）不能', async () => {
  const cat = ok(await post(manager, '/bar/category/create', { name: '店长的分类' }), '店长建分类')
  const pid = ok(await post(manager, '/bar/product/create', { categoryId: cat, name: '店长的酒', price: 5800 }), '店长建商品')
  ok(await put(manager, '/bar/product/update', { id: pid, categoryId: cat, name: '店长的酒', price: 6800 }), '店长改价')
  assert.equal(ok(await get(A, '/bar/product/get', { id: pid }), '取商品').price, 6800)
  const areaId = ok(await post(manager, '/bar/area/create', { name: '店长的区域' }), '店长建区域')
  ok(await post(manager, '/bar/table/create', { areaId, no: 'M1', seats: 4 }), '店长建桌台')
  const bartender = await addStaff(A, '小周', {}, pos['调酒师'])
  fail(await post(bartender, '/bar/category/create', { name: '调酒师的分类' }), null, '调酒师不能建分类')
  fail(await post(bartender, '/bar/product/create', { categoryId: cat, name: '调酒师的酒', price: 100 }), null, '调酒师不能建商品')
  fail(await put(bartender, '/bar/product/update', { id: pid, categoryId: cat, name: '店长的酒', price: 100 }), null, '调酒师不能改价')
  fail(await post(bartender, '/bar/table/create', { areaId, no: 'M2', seats: 4 }), null, '调酒师不能建桌台')
  fail(await get(bartender, '/bar/staff/list'), null, '调酒师不能看员工页')
  assert.equal(ok(await get(A, '/bar/product/get', { id: pid }), '取商品').price, 6800, '价钱没被调酒师改掉')
})

test('⑨ B 店的店长碰不到 A 店的员工和岗位', async () => {
  const bPositions = await positions(B)
  const managerB = await addStaff(B, '店长B', {}, bPositions.find((x) => x.name === '店长').id)
  const s = await addStaff(A, '大刘', {}, pos['服务员'])
  fail(await post(managerB, '/bar/staff/update', { userId: s.id, nickname: '被改了', mobile: '', positionId: bPositions.find((x) => x.name === '服务员').id }), STAFF_NOT_EXISTS, 'B 店店长改 A 店的人')
  fail(await post(managerB, '/bar/staff/status', { userId: s.id, status: 1 }), STAFF_NOT_EXISTS, 'B 店店长停用 A 店的人')
  const waiter = await position(A, pos['服务员'])
  fail(await post(managerB, '/bar/staff/position-update', edit(waiter, { canRefund: true })), null, 'B 店店长改 A 店的岗位')
  fail(await post(managerB, '/bar/staff/position-delete', { id: pos['服务员'] }), null, 'B 店店长删 A 店的岗位')
  assert.ok(!(await staffList(managerB)).some((x) => x.userId === s.id), 'B 店的名单里没有 A 店的人')
  assert.ok(!(await positions(managerB)).some((x) => x.id === pos['服务员']), 'B 店看不到 A 店的岗位')
  const r = await row(A, s.id)
  assert.deepEqual([r.nickname, r.status, r.positionName], ['大刘', 0, '服务员'])
  assert.equal((await position(A, pos['服务员'])).canRefund, false)
})

test('⑩ 店长把服务员的手机号改成店主的号：报手机号已有人用，号码没变', async () => {
  const owner = (await staffList(A)).find((x) => x.owner)
  const ownerMobile = '137' + String(Date.now()).slice(-8)
  ok(await post(A, '/bar/staff/update', { userId: owner.userId, nickname: owner.nickname, mobile: ownerMobile }), '店主给自己填上手机号')
  const s = await addStaff(A, '小马', {}, pos['服务员'])
  const mine = '136' + String(Date.now()).slice(-8)
  ok(await post(manager, '/bar/staff/update', { userId: s.id, nickname: '小马', mobile: mine, positionId: pos['服务员'] }), '先填一个自己的号')
  fail(await post(manager, '/bar/staff/update', { userId: s.id, nickname: '小马', mobile: ownerMobile, positionId: pos['服务员'] }), STAFF_MOBILE_TAKEN, '改成店主的号')
  assert.equal((await row(A, s.id)).mobile, mine, '用店主的名单核对：号码没变')
  assert.equal((await row(A, owner.userId)).mobile, ownerMobile)
})

test('⑪ 只给店主的事店长做不了：提成规则、房租工资、门店设置、营业中改备用金', async () => {
  fail(await post(manager, '/bar/perf/rule-save', { rateBp: 9000, products: [] }), FORBIDDEN, '保存提成规则')
  const month = ok(await get(A, '/bar/ledger/summary'), '店主取这个月的账').month
  fail(await post(manager, '/bar/ledger/fixed-save', { month, rent: 1, salary: 0, utility: 0, other: 0 }), FORBIDDEN, '保存房租工资')
  fail(await post(manager, '/bar/shop/setting-save', { floatAmount: 100 }), FORBIDDEN, '保存门店设置')
  let shiftId = await currentShiftId(manager)
  if (!shiftId) {
    ok(await post(manager, '/bar/shift/open', { floatAmount: 0 }), '开班（人人能开）')
    shiftId = await currentShiftId(manager)
  }
  fail(await post(manager, '/bar/shift/float', { shiftId, floatAmount: 50000 }), null, '营业中改备用金')
  assert.equal(ok(await get(A, '/bar/shop/setting'), '取门店设置').floatAmount, 0, '门店设置没被改')
  assert.equal(ok(await get(A, '/bar/ledger/fixed', { month }), '取房租工资').filled, false, '这个月的房租工资没被填上')
  fail(await get(manager, '/bar/ledger/fixed', { month }), FORBIDDEN, '店长也看不了房租工资')
})

test('⑫ 改岗位是整条覆盖：只改名字、只拨退单，每班赠送上限不变；少带字段的报错、什么都没改；限额不带额度报错', async () => {
  const id = await addPosition(A, '吧员', { canGift: true, giftCap: 15000 })
  let p = await position(A, id)
  assert.deepEqual([p.giftLimited, p.giftCap], [true, 15000])
  ok(await post(A, '/bar/staff/position-update', edit(p, { name: '吧员甲' })), '只改名字')
  p = await position(A, id)
  assert.deepEqual([p.name, p.giftLimited, p.giftCap], ['吧员甲', true, 15000], '改名字以后额度不变')
  ok(await post(A, '/bar/staff/position-update', edit(p, { canVoid: true })), '只拨退单')
  p = await position(A, id)
  assert.deepEqual([p.canVoid, p.giftLimited, p.giftCap], [true, true, 15000], '拨开关以后额度不变')
  const { giftLimited, ...missing } = edit(p, { name: '吧员乙', canVoid: false })
  fail(await post(A, '/bar/staff/position-update', missing), null, '少带 giftLimited')
  const { canAdmin, ...missing2 } = edit(p, { name: '吧员乙' })
  fail(await post(A, '/bar/staff/position-update', missing2), null, '少带一个开关')
  p = await position(A, id)
  assert.deepEqual([p.name, p.canVoid, p.giftCap], ['吧员甲', true, 15000], '少带字段的请求什么都没改')
  fail(await post(A, '/bar/staff/position-update', edit(p, { giftLimited: true, giftCap: null })), GIFT_CAP_INVALID, '限额不带额度')
  fail(await post(A, '/bar/staff/position-create', { name: '吧员丙', ...NONE, canGift: true, giftLimited: true }), GIFT_CAP_INVALID, '新建时限额不带额度')
  assert.equal((await position(A, id)).giftCap, 15000)
})

test('⑬ 挂着底座角色的账号只有店主能动：店长改不了、停不了、重设不了他的密码；店主去掉角色以后店长才能改', async () => {
  // 店主用底座的接口建一个账号，再自建一个角色分给他（我们的界面没有这条路）。
  // 现在店用的"店铺"套餐里没有底座的建账号、建角色、分角色权限，店里造不出这种账号（小事 8，见 fix-brief-package）；
  // 这一条防的是店建在了带这几项权限的套餐上，所以另开一家用底座演示数据"普通套餐"的店 D 来测，D 的店长也是新店自带的店长岗位
  const extra = await createShops(['D'], '店长测试', { packageName: BASE_DEMO_PACKAGE })
  try {
    const { D } = extra.shops
    const dpos = {}
    for (const x of await positions(D)) dpos[x.name] = x.id
    const boss = await addStaff(D, '老王', {}, dpos['店长'])
    const userId = ok(await post(D, '/system/user/create', { username: newUsername(), nickname: '会计小刘', password: newPassword(), postIds: [], remark: '' }), '底座建账号')
    const tag = randomBytes(3).toString('hex')
    const roleId = ok(await post(D, '/system/role/create', { name: '财务' + tag, code: 'cw' + tag, sort: 9, status: 0, remark: '' }), '底座建角色')
    ok(await post(D, '/system/permission/assign-user-role', { userId, roleIds: [roleId] }), '把角色分给他')
    // 没分岗位，以前当成"什么都没开"，店长能重设他的密码、登进去拿他的底座权限；现在算比店长大
    fail(await post(boss, '/bar/staff/update', { userId, nickname: '被改了', mobile: '', positionId: dpos['服务员'], password: newPassword() }), STAFF_ABOVE_ME, '店长重设他的密码')
    fail(await post(boss, '/bar/staff/status', { userId, status: 1 }), STAFF_ABOVE_ME, '店长停用他')
    assert.equal((await staffList(boss)).find((x) => x.userId === userId).editable, false, '店长看他那一行改不了')
    let r = await row(D, userId)
    assert.deepEqual([r.nickname, r.status, r.editable], ['会计小刘', 0, true], '没被改；店主照样能改')
    // 店主给他分了服务员岗位，底座角色还挂着：店长照样动不了
    ok(await post(D, '/bar/staff/update', { userId, nickname: '会计小刘', mobile: '', positionId: dpos['服务员'] }), '店主给他分岗位')
    fail(await post(boss, '/bar/staff/update', { userId, nickname: '被改了', mobile: '', positionId: dpos['服务员'] }), STAFF_ABOVE_ME, '分了服务员岗位，店长照样改不了')
    // 店主去掉他的底座角色以后，跟别的服务员一样，店长能改
    ok(await post(D, '/system/permission/assign-user-role', { userId, roleIds: [] }), '店主去掉他的底座角色')
    ok(await post(boss, '/bar/staff/update', { userId, nickname: '小刘', mobile: '', positionId: dpos['服务员'] }), '去掉以后店长能改')
    r = await row(D, userId)
    assert.deepEqual([r.nickname, r.positionName], ['小刘', '服务员'])
    assert.equal((await staffList(boss)).find((x) => x.userId === userId).editable, true)
  } finally {
    await extra.cleanup()
  }
})
