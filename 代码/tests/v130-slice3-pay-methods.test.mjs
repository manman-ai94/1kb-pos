// v1.3.0 Slice 3（支付方式独立大重构 #2、#3 a~e）+ Slice 2 挂账额度耦合回归 + 三大坑专项 E2E 测试
// 覆盖：
//   1) 6 内置项懒初始化 + 历史 pay_commission_json 无损迁移 + 店主写权限 + 内置禁删 + 双店隔离
//   2) 自定义方式 CRUD + K2 扫码端安全硬锁 + 客人扫码端拦截
//   3) 美团/抖音独立开关 + 会员充卡自定义方式 + allowRefund=false 拦截 + 软删后历史不崩
//   4) countInRev=true(otherRev) / countInRev=false(nonRevAmount) 双轨对账（看板/交班/现金箱/账本）
//   5) perfRatio 0~100% + 奇数分多步部分退款零舍入漂移 + changeMethod 原位改渠道刷新快照
//   6) 坑(a) 历史老订单（pay_method_id=NULL）部分退款 / 反结账 / 原位全退 / 交班对账零断裂
//   7) 坑(b) + Slice 2 挂账耦合回归：三路组合支付 + 并发幂等退款 + 挂账开关/额度拦截/自定义回款释放/全退作废释放/6路并发挂账&回款压测
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addPosition, addStaff, setModules, login, activateSession, rid, sql } from './lib.mjs'

const FORBIDDEN = 403
const PAY_METHOD_NOT_EXISTS = 1100059020
const PAY_METHOD_DISABLED = 1100059021
const PAY_METHOD_BUILTIN_LOCKED = 1100059022
const PAY_METHOD_NAME_DUPLICATE = 1100059023
const PAY_METHOD_SCAN_FORBIDDEN = 1100059024
const PAY_METHOD_REFUND_FORBIDDEN = 1100059025
const PAY_METHOD_RATIO_INVALID = 1100059026
const CREDIT_NOT_UNPAID = 1100033005
const CREDIT_SIGN_DISABLED = 1100033007
const CREDIT_SIGN_CAP_EXCEEDED = 1100033008

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, code, what) => {
  if (code != null) assert.equal(r.code, code, `${what}期望错误码 ${code}，实得 ${r.code} ${r.msg}`)
  else assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`)
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const del = (who, path, query) => call('DELETE', path, { ...who, query })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, B, C
let tablesA = [], tablesC = []
let prodA100, prodA1001, prodA60, prodC100, prodC80, prodC60
let waiterA, managerA
let grouponMtId, grouponDyId

const nextTableA = () => {
  const t = tablesA.shift()
  assert.ok(t, 'A 店桌台不够用了')
  return t
}
const nextTableC = () => {
  const t = tablesC.shift()
  assert.ok(t, 'C 店桌台不够用了')
  return t
}

const openOrderA = async (who, prodId, qty = 1) => {
  const t = nextTableA()
  const oid = ok(await post(who, '/bar/order/open', { tableId: t.id, guests: 2, staffId: who.userId }), '开台 ' + t.no)
  ok(await post(who, '/bar/order/place', { orderId: oid, items: [{ productId: prodId, quantity: qty }], requestId: rid() }), '点单')
  return { oid, table: t }
}

const openOrderC = async (prodId, qty = 1) => {
  const t = nextTableC()
  const oid = ok(await post(C, '/bar/order/open', { tableId: t.id, guests: 2, staffId: C.userId }), 'C 开台 ' + t.no)
  ok(await post(C, '/bar/order/place', { orderId: oid, items: [{ productId: prodId, quantity: qty }], requestId: rid() }), 'C 点单')
  return { oid, table: t }
}

const loginV2 = async (shop, res) => {
  const token = await login(shop.tenantId, res.username, res.initPassword)
  const act = await activateSession({ tenantId: shop.tenantId, userId: res.userId, id: res.userId, token }, res.initPassword)
  return { tenantId: shop.tenantId, userId: res.userId, id: res.userId, token: act.token }
}

before(async () => {
  ctx = await createShops(['A', 'B', 'C'], 'v130Slice3测试')
  ;({ A, B, C } = ctx.shops)
  await setModules(ctx.root, A, ['perf', 'member', 'ledger'])
  await setModules(ctx.root, B, ['perf'])
  await setModules(ctx.root, C, ['perf', 'member', 'ledger'])

  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: '自动测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 30,
  }), '调高 A 店账号上限')

  // A 店基础数据
  const areaA = ok(await post(A, '/bar/area/create', { name: '大厅', sort: 1 }), 'A 建区域')
  ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'S', start: 1, count: 35, seats: 4 }), 'A 批量建桌')
  tablesA = ok(await get(A, '/bar/table/list'), 'A 查桌台')
  const catA = ok(await post(A, '/bar/category/create', { name: '烈酒', sort: 1 }), 'A 建分类')
  prodA100 = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '百元威士忌', price: 10000 }), 'A 建¥100酒')
  prodA1001 = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '奇数分特调', price: 1001 }), 'A 建¥10.01酒')
  prodA60 = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '六十元精酿', price: 6000 }), 'A 建¥60酒')

  grouponMtId = ok(await post(A, '/bar/groupon/create', {
    platform: 1, type: 1, name: '美团双人餐', price: 9900,
    contents: [{ qty: 1, productIds: [prodA60] }],
  }), 'A 建美团套餐')
  grouponDyId = ok(await post(A, '/bar/groupon/create', {
    platform: 2, type: 1, name: '抖音单人餐', price: 8800,
    contents: [{ qty: 1, productIds: [prodA60] }],
  }), 'A 建抖音套餐')

  waiterA = await addStaff(A, '普通服务员', { canShift: false, canAdmin: false })
  managerA = await addStaff(A, '非店主店长', { canShift: true, canAdmin: true, canRefund: true, canSeeSales: true })
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 1000, topupRateBp: 500, products: [], groupons: [] }), 'A 初始化提成规则(10%)')
  ok(await post(A, '/bar/shift/open', { floatAmount: 20000 }), 'A 开班(备用金¥200)')

  // C 店干净对账环境
  const areaC = ok(await post(C, '/bar/area/create', { name: '主厅', sort: 1 }), 'C 建区域')
  ok(await post(C, '/bar/table/batch-create', { areaId: areaC, prefix: 'C', start: 1, count: 15, seats: 4 }), 'C 批量建桌')
  tablesC = ok(await get(C, '/bar/table/list'), 'C 查桌台')
  const catC = ok(await post(C, '/bar/category/create', { name: '经典酒', sort: 1 }), 'C 建分类')
  prodC100 = ok(await post(C, '/bar/product/create', { categoryId: catC, name: '百元酒', price: 10000 }), 'C 建¥100')
  prodC80 = ok(await post(C, '/bar/product/create', { categoryId: catC, name: '八十酒', price: 8000 }), 'C 建¥80')
  prodC60 = ok(await post(C, '/bar/product/create', { categoryId: catC, name: '六十酒', price: 6000 }), 'C 建¥60')
  ok(await post(C, '/bar/perf/rule-save', { rateBp: 1000, topupRateBp: 500, products: [], groupons: [] }), 'C 初始化提成规则')
  ok(await post(C, '/bar/shift/open', { floatAmount: 30000 }), 'C 开班(备用金¥300)')
})

after(async () => {
  if (ctx) await ctx.cleanup()
})

test('1) 6内置懒初始化 + 历史 pay_commission_json 无损迁移 + 店主写权 + 内置禁删 + 双店隔离', async () => {
  // 在 B 店首次触达支付方式前，直接写入历史 bar_shop_setting.pay_commission_json
  const legacyJson = JSON.stringify({ wx: true, ali: false, cash: false, groupon: true, memberPrincipal: true, memberGift: false })
  await sql(`INSERT INTO bar_shop_setting (tenant_id, float_amount, pay_commission_json, creator, updater, deleted)
             VALUES (${B.tenantId}, 0, '${legacyJson}', '1', '1', 0)
             ON DUPLICATE KEY UPDATE pay_commission_json = '${legacyJson}'`)

  const bList = ok(await get(B, '/bar/pay-method/list'), 'B 店首次读取支付方式')
  assert.equal(bList.length, 6, '应懒初始化 6 个内置支付方式')
  const byCodeB = Object.fromEntries(bList.map((x) => [x.code, x]))
  assert.equal(byCodeB.wx.perfRatio, 100, 'wx true -> 100')
  assert.equal(byCodeB.ali.perfRatio, 0, 'ali false -> 0')
  assert.equal(byCodeB.cash.perfRatio, 0, 'cash false -> 0')
  assert.equal(byCodeB.meituan.perfRatio, 100, 'meituan 继承 groupon=true -> 100')
  assert.equal(byCodeB.douyin.perfRatio, 100, 'douyin 继承 groupon=true -> 100')
  assert.equal(byCodeB.member.perfRatio, 100, 'memberPrincipal true -> 100')
  assert.equal(byCodeB.member.memberGiftPerfRatio, 0, 'memberGift false -> 0')
  assert.equal(byCodeB.member.countInRev, false, '会员卡锁定不计实收')

  // A 店：非店主（服务员 & 店长）禁写，可读列表
  const aList = ok(await get(waiterA, '/bar/pay-method/list'), '普通店员可读列表')
  assert.equal(aList.length, 6)
  fail(await post(waiterA, '/bar/pay-method/create', { name: '私建刷卡' }), FORBIDDEN, '服务员禁新增支付方式')
  fail(await post(managerA, '/bar/pay-method/create', { name: '店长私建' }), FORBIDDEN, '非店主店长禁新增支付方式')
  fail(await post(managerA, '/bar/pay-method/toggle', { id: aList[0].id, enabled: false }), FORBIDDEN, '非店主禁启停')
  fail(await post(managerA, '/bar/pay-method/delete', { id: aList[0].id }), FORBIDDEN, '非店主禁删')

  // 系统内置 6 项均禁止删除
  for (const m of aList) {
    fail(await post(A, '/bar/pay-method/delete', { id: m.id }), PAY_METHOD_BUILTIN_LOCKED, `内置 ${m.code} 禁删`)
  }

  // 双店隔离：A 店建自定义，B 店不可改/删/用于收款
  const customA = ok(await post(A, '/bar/pay-method/create', { name: 'A店专属POS', perfRatio: 80 }), 'A 建自定义')
  fail(await post(B, '/bar/pay-method/update', { id: customA, name: 'B店篡改' }), PAY_METHOD_NOT_EXISTS, 'B 店禁改 A 店方式')
  fail(await post(B, '/bar/pay-method/toggle', { id: customA, enabled: false }), PAY_METHOD_NOT_EXISTS, 'B 店禁切换 A 店方式')
  fail(await post(B, '/bar/pay-method/delete', { id: customA }), PAY_METHOD_NOT_EXISTS, 'B 店禁删 A 店方式')
  ok(await post(A, '/bar/pay-method/delete', { id: customA }), '清理 A店专属POS')
})

test('2) 自定义方式 CRUD + K2 扫码安全硬锁 + 客人扫码端开关拦截', async () => {
  // 非法比例 & 扫码硬锁拦截
  fail(await post(A, '/bar/pay-method/create', { name: '越界比例', perfRatio: 101 }), 400, '比例>100应拦')
  fail(await post(A, '/bar/pay-method/create', { name: '越界负数', perfRatio: -1 }), 400, '比例<0应拦')
  fail(await post(A, '/bar/pay-method/create', { name: '非法扫码自定义', scanOrderOn: true }), PAY_METHOD_SCAN_FORBIDDEN, '自定义禁开 scanOrderOn')
  fail(await post(A, '/bar/pay-method/create', { name: '非法扫码充卡自定义', scanTopupOn: true }), PAY_METHOD_SCAN_FORBIDDEN, '自定义禁开 scanTopupOn')

  const aList = ok(await get(A, '/bar/pay-method/list'), 'A 查列表')
  const byCode = Object.fromEntries(aList.map((x) => [x.code, x]))
  fail(await post(A, '/bar/pay-method/update', { id: byCode.cash.id, scanOrderOn: true }), PAY_METHOD_SCAN_FORBIDDEN, '现金禁开扫码点单')
  fail(await post(A, '/bar/pay-method/update', { id: byCode.meituan.id, scanOrderOn: true }), PAY_METHOD_SCAN_FORBIDDEN, '美团券禁开扫码点单')
  fail(await post(A, '/bar/pay-method/update', { id: byCode.member.id, scanTopupOn: true }), PAY_METHOD_SCAN_FORBIDDEN, '会员卡禁开扫码充卡')

  // 名称去重拦截
  const posId = ok(await post(A, '/bar/pay-method/create', { name: '临时校验刷卡', perfRatio: 70 }), '新建自定义')
  fail(await post(A, '/bar/pay-method/create', { name: ' 临时校验刷卡 ' }), PAY_METHOD_NAME_DUPLICATE, '重名应拦')
  fail(await post(A, '/bar/pay-method/create', { name: '现金' }), PAY_METHOD_NAME_DUPLICATE, '与内置重名应拦')
  ok(await post(A, '/bar/pay-method/delete', { id: posId }), '清理临时方式')

  // 客人扫码端拦截：关闭微信 scanOrderOn -> 客人扫码点单支付被拦截；恢复开启 -> 成功
  const t = nextTableA()
  const qr = t.qrToken
  ok(await post(A, '/bar/pay-method/update', { id: byCode.wx.id, scanOrderOn: false }), '关闭微信扫码点单')
  const scanListOff = ok(await get(A, '/bar/pay-method/list', { scene: 'scan_order' }), '查扫码可用列表')
  assert.equal(scanListOff.some((x) => x.code === 'wx'), false, 'wx 不应在 scan_order 列表')
  fail(await call('POST', '/bar/guest/order', {
    body: { t: qr, items: [{ productId: prodA60, quantity: 1 }], requestId: rid() },
  }), PAY_METHOD_DISABLED, '关闭微信 scanOrderOn 后客人扫码微信支付应被拦截')

  // 恢复微信 scanOrderOn
  ok(await post(A, '/bar/pay-method/update', { id: byCode.wx.id, scanOrderOn: true }), '恢复微信扫码点单')
  const guestOrderRes = ok(await call('POST', '/bar/guest/order', {
    body: { t: qr, items: [{ productId: prodA60, quantity: 1 }], requestId: rid() },
  }), '恢复后客人扫码微信支付成功')
  assert.ok(guestOrderRes && guestOrderRes.amount === 6000, '应生成客人扫码订单并收款 6000 分')
})

test('3) 美团/抖音独立开关 + 自定义充卡方式 + allowRefund=false 拦截 + 软删保历史', async () => {
  const aList = ok(await get(A, '/bar/pay-method/list'), 'A 列表')
  const byCode = Object.fromEntries(aList.map((x) => [x.code, x]))

  // 关闭抖音券，保留美团券开启 -> 美团核销成功，抖音核销被拦截
  ok(await post(A, '/bar/pay-method/update', { id: byCode.douyin.id, posOrderOn: false }), '关闭抖音券收银开关')
  const tMt = nextTableA()
  const oidMt = ok(await post(A, '/bar/order/open', { tableId: tMt.id, guests: 2 }), '开美团桌')
  ok(await post(A, '/bar/order/place', { orderId: oidMt, items: [{ grouponId: grouponMtId, quantity: 1 }], requestId: rid() }), '点美团套餐')
  const mtInfo = ok(await get(A, '/bar/pay/info', { orderId: oidMt }), '查美团账单')
  ok(await post(A, '/bar/pay/groupon', {
    orderId: oidMt, type: 1, itemId: mtInfo.sets[0].itemId, count: 1, clearTable: true, requestId: rid(),
  }), '美团券应核销成功')

  const tDy = nextTableA()
  const oidDy = ok(await post(A, '/bar/order/open', { tableId: tDy.id, guests: 2 }), '开抖音桌')
  ok(await post(A, '/bar/order/place', { orderId: oidDy, items: [{ grouponId: grouponDyId, quantity: 1 }], requestId: rid() }), '点抖音套餐')
  const dyInfo = ok(await get(A, '/bar/pay/info', { orderId: oidDy }), '查抖音账单')
  fail(await post(A, '/bar/pay/groupon', {
    orderId: oidDy, type: 1, itemId: dyInfo.sets[0].itemId, count: 1, requestId: rid(),
  }), PAY_METHOD_DISABLED, '关闭抖音开关后抖音券核销应被拦截')
  // 恢复抖音开关并核销清台
  ok(await post(A, '/bar/pay-method/update', { id: byCode.douyin.id, posOrderOn: true }), '恢复抖音券开关')
  ok(await post(A, '/bar/pay/groupon', {
    orderId: oidDy, type: 1, itemId: dyInfo.sets[0].itemId, count: 1, clearTable: true, requestId: rid(),
  }), '恢复后抖音券应核销成功')

  // 自定义支付方式：POS刷卡（可充卡、允许退）、霸王餐券（不可充卡、禁退、不计实收）
  const posPmId = ok(await post(A, '/bar/pay-method/create', {
    name: 'POS刷卡', perfRatio: 80, allowRefund: true, countInRev: true, posOrderOn: true, posTopupOn: true,
  }), '建 POS刷卡')
  const freePmId = ok(await post(A, '/bar/pay-method/create', {
    name: '霸王餐抵扣', perfRatio: 0, allowRefund: false, countInRev: false, posOrderOn: true, posTopupOn: false,
  }), '建 霸王餐抵扣')

  // 会员充卡：POS刷卡成功并记录 payMethodName；霸王餐抵扣（posTopupOn=false）被拦截
  const phone = '139' + String(Date.now()).slice(-8)
  const topupTxnId = ok(await post(A, '/bar/member/topup', {
    phone, name: '刷卡充卡客', principal: 50000, gift: 5000, payMethod: 90, payMethodId: posPmId, requestId: rid(),
  }), 'POS刷卡会员充值应成功')
  assert.ok(topupTxnId > 0)
  const card = ok(await get(A, '/bar/member/find', { phone }), '查会员卡')
  const txns = ok(await get(A, '/bar/member/txns', { cardId: card.id }), '查会员流水')
  assert.equal(txns[0].payMethodId, posPmId)
  assert.equal(txns[0].payMethodName, 'POS刷卡', '会员流水应冻结方式名 POS刷卡')
  const qRows = ok(await get(A, '/bar/member/txn-query', { phone }), '查会员多维交易记录')
  assert.equal(qRows[0].payMethodName, 'POS刷卡', 'txn-query 应返回 payMethodName')

  fail(await post(A, '/bar/member/topup', {
    phone, principal: 10000, payMethod: 90, payMethodId: freePmId, requestId: rid(),
  }), PAY_METHOD_DISABLED, 'posTopupOn=false 应拦截充卡')

  // allowRefund=false 拦截单笔退款与原位全退
  const { oid: freeOid } = await openOrderA(A, prodA100, 1)
  const freePayId = ok(await post(A, '/bar/pay/pay', {
    orderId: freeOid, method: 90, payMethodId: freePmId, amount: 10000, clearTable: true, requestId: rid(),
  }), '霸王餐抵扣结清')
  fail(await post(A, '/bar/pay/refund', {
    paymentId: freePayId, amount: 5000, reason: '尝试退禁退方式', requestId: rid(),
  }), PAY_METHOD_REFUND_FORBIDDEN, 'allowRefund=false 应拦截单笔退款')
  fail(await post(A, '/bar/pay/refund-all', {
    orderId: freeOid, reason: '尝试原位全退禁退方式', requestId: rid(),
  }), PAY_METHOD_REFUND_FORBIDDEN, 'allowRefund=false 应拦截原位全退')

  // 软删 POS刷卡后：新单不可再用，但历史单展示名称完整且仍可按原 allowRefund=true 退款
  const { oid: posOid } = await openOrderA(A, prodA100, 1)
  const posPayId = ok(await post(A, '/bar/pay/pay', {
    orderId: posOid, method: 90, payMethodId: posPmId, amount: 10000, clearTable: true, requestId: rid(),
  }), 'POS刷卡结清')
  ok(await post(A, '/bar/pay-method/delete', { id: posPmId }), '软删 POS刷卡')

  const { oid: afterDelOid } = await openOrderA(A, prodA60, 1)
  fail(await post(A, '/bar/pay/pay', {
    orderId: afterDelOid, method: 90, payMethodId: posPmId, amount: 6000, requestId: rid(),
  }), PAY_METHOD_NOT_EXISTS, '软删后新单不可再使用该支付方式')

  const closedList = ok(await get(A, '/bar/order/closed-list'), '查今日已结单')
  const posClosed = closedList.find((x) => x.id === posOid && x.kind === 'settle')
  assert.ok(posClosed, '历史单仍在')
  assert.deepEqual(posClosed.methodNames, ['POS刷卡'], '软删后历史单仍显示冻结名称 POS刷卡')
  assert.equal(posClosed.methodBreakdown[0].label, 'POS刷卡')
  ok(await post(A, '/bar/pay/refund', {
    paymentId: posPayId, amount: 2000, reason: '软删后部分退', requestId: rid(),
  }), '软删后历史单按 allowRefund=true 仍可退款')
})

test('4) countInRev=true(otherRev) / countInRev=false(nonRevAmount) 全链路双轨对账（看板/交班/现金箱/账本）', async () => {
  const revPmId = ok(await post(C, '/bar/pay-method/create', {
    name: '企业公账', perfRatio: 100, allowRefund: true, countInRev: true, posOrderOn: true, posTopupOn: true,
  }), 'C 建企业公账(计实收)')
  const nonRevPmId = ok(await post(C, '/bar/pay-method/create', {
    name: '老板招待券', perfRatio: 0, allowRefund: true, countInRev: false, posOrderOn: true, posTopupOn: false,
  }), 'C 建老板招待券(不计实收)')

  // 订单1：企业公账 ¥100（10000 分，countInRev=true）
  const o1 = await openOrderC(prodC100, 1)
  ok(await post(C, '/bar/pay/pay', { orderId: o1.oid, method: 90, payMethodId: revPmId, amount: 10000, clearTable: true, requestId: rid() }), 'C 订单1 企业公账结清')
  // 订单2：老板招待券 ¥80（8000 分，countInRev=false）
  const o2 = await openOrderC(prodC80, 1)
  ok(await post(C, '/bar/pay/pay', { orderId: o2.oid, method: 90, payMethodId: nonRevPmId, amount: 8000, clearTable: true, requestId: rid() }), 'C 订单2 招待券结清')
  // 订单3：现金 ¥60（6000 分，countInRev=true）
  const o3 = await openOrderC(prodC60, 1)
  ok(await post(C, '/bar/pay/pay', { orderId: o3.oid, method: 3, amount: 6000, clearTable: true, requestId: rid() }), 'C 订单3 现金结清')

  // 1) 老板看板 Pulse 对账
  const pulse = ok(await get(C, '/bar/work/pulse', { range: 'today' }), 'C 查看板 pulse')
  assert.equal(pulse.otherRev, 10000, 'pulse.otherRev 应精确等于企业公账 10000 分')
  assert.equal(pulse.nonRevAmount, 8000, 'pulse.nonRevAmount 应精确等于老板招待券 8000 分')
  assert.equal(pulse.methods['3'], 6000, 'pulse.cash 应为 6000 分')
  assert.equal(pulse.rev, 16000, 'pulse.rev = cash(6000) + otherRev(10000) = 16000，绝不含 nonRevAmount(8000)')
  const mRevItem = pulse.methodItems.find((x) => x.payMethodId === revPmId)
  const mNonItem = pulse.methodItems.find((x) => x.payMethodId === nonRevPmId)
  assert.equal(mRevItem.amount, 10000)
  assert.equal(mRevItem.countInRev, true)
  assert.equal(mNonItem.amount, 8000)
  assert.equal(mNonItem.countInRev, false)

  // 2) 交班盲盘与报表对账（严禁自定义方式漏进 groupon 或污染 cashExpected！）
  const curShift = ok(await get(C, '/bar/shift/current'), 'C 查当前班')
  const blind = ok(await get(C, '/bar/shift/blind-info'), 'C 查盲盘信息')
  assert.equal(blind.cashExpected ?? undefined, undefined, '盲盘提交前不应泄露 cashExpected')
  // 盲盘提交：实点现金 = 备用金 30000 + 现金收 6000 = 36000
  ok(await post(C, '/bar/shift/blind-close', {
    shiftId: curShift.id, cashCounted: 36000, note: 'Slice3对账交班', requestId: rid(),
  }), 'C 盲盘交班')
  const shiftDetail = ok(await get(C, '/bar/shift/get', { id: curShift.id }), 'C 查交班单详情')
  const rep = shiftDetail.report
  assert.equal(rep.cash, 6000, '交班现金实收=6000')
  assert.equal(rep.groupon, 0, '自定义方式绝不能误落入 groupon！')
  assert.equal(rep.otherRev, 10000, '交班 otherRev=10000')
  assert.equal(rep.nonRevAmount, 8000, '交班 nonRevAmount=8000')
  assert.equal(rep.received, 16000, '交班总实收 = cash(6000)+otherRev(10000) = 16000')
  assert.equal(rep.cashExpected, 36000, '应有现金 = 备用金30000 + 现金6000 = 36000（绝不被自定义方式污染）')
  assert.equal(shiftDetail.cashDiff, 0, '现金差额严格为 0')

  // 3) 经营账本收入对账（排除 nonRevAmount，纳入 otherRev）
  const ledger = ok(await get(C, '/bar/ledger/summary'), 'C 查账本汇总')
  assert.equal(ledger.today.income, 16000, '账本今日实收=16000，绝不虚增非实收 8000')
})

test('5) perfRatio 任意比例(50%) + 奇数分(1001分)多步部分退款零舍入漂移 + changeMethod 原位改渠道刷新快照', async () => {
  const halfPmId = ok(await post(A, '/bar/pay-method/create', {
    name: '银联50计提', perfRatio: 50, allowRefund: true, countInRev: true, posOrderOn: true, posTopupOn: false,
  }), 'A 建银联50计提')

  const ownerUid = ok(await get(A, '/bar/shop/me'), 'A 查店主 userId').userId
  const rankBefore = ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '退款前业绩排行')
  const ownerBefore = (rankBefore.staff || []).find((s) => s.userId === ownerUid)
  const effBefore = ownerBefore ? ownerBefore.effectiveAmount : 0

  // 奇数分订单：1001 分 @ 50% -> commPart = round(1001*50/100) = 501 分
  const { oid } = await openOrderA(A, prodA1001, 1)
  const payId = ok(await post(A, '/bar/pay/pay', {
    orderId: oid, method: 90, payMethodId: halfPmId, amount: 1001, clearTable: true, requestId: rid(),
  }), '奇数分1001分 银联50结清')

  const rankAfterPay = ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '结清后业绩排行')
  const effAfterPay = (rankAfterPay.staff || []).find((s) => s.userId === ownerUid).effectiveAmount
  assert.equal(effAfterPay - effBefore, 501, '1001 分 @ 50% 应精确计提 501 分')

  // 三步部分退款退满（333 + 334 + 334 = 1001）：退满后有效业绩必须严格回落到 effBefore（0 分漂移！）
  ok(await post(A, '/bar/pay/refund', { paymentId: payId, amount: 333, reason: '分退1', prorate: true, requestId: rid() }), '分退333')
  ok(await post(A, '/bar/pay/refund', { paymentId: payId, amount: 334, reason: '分退2', prorate: true, requestId: rid() }), '分退334')
  ok(await post(A, '/bar/pay/refund', { paymentId: payId, amount: 334, reason: '分退3', prorate: true, requestId: rid() }), '分退334')

  const rankAfterFullRef = ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '全退后业绩排行')
  const effAfterFullRef = ((rankAfterFullRef.staff || []).find((s) => s.userId === ownerUid) || { effectiveAmount: 0 }).effectiveAmount
  assert.equal(effAfterFullRef, effBefore, '三步奇数分退满后有效业绩必须严格回到初始值，零 1 分舍入漂移！')

  // 原位改渠道：现金 ¥100（100%）-> 银联50计提（50%），核对业绩快照同步降至 5000 分 & 脉冲通道切换
  const pulsePre = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '改渠道前 pulse')
  const { oid: chOid } = await openOrderA(A, prodA100, 1)
  const chPayId = ok(await post(A, '/bar/pay/pay', {
    orderId: chOid, method: 3, amount: 10000, clearTable: true, requestId: rid(),
  }), '现金结清¥100')
  const effCash = (ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '现金后排行').staff || []).find((s) => s.userId === ownerUid).effectiveAmount
  assert.equal(effCash - effBefore, 10000, '现金100%计提应+10000')

  ok(await post(A, '/bar/pay/change-method', {
    paymentId: chPayId, method: 90, payMethodId: halfPmId, requestId: rid(),
  }), '原位改渠道：现金 -> 银联50计提')
  const effChanged = (ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '改渠道后排行').staff || []).find((s) => s.userId === ownerUid).effectiveAmount
  assert.equal(effChanged - effBefore, 5000, '改为 50% 方式后有效业绩快照应即时刷新为 +5000 分')

  const pulsePost = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '改渠道后 pulse')
  assert.equal((pulsePost.methods['3'] || 0) - (pulsePre.methods['3'] || 0), 0, '现金实收净增应回到 0')
  assert.equal((pulsePost.otherRev || 0) - (pulsePre.otherRev || 0), 10000, 'otherRev 应净增 10000')

  // 风控审计日志保留真实方式名
  const audit = ok(await get(A, '/bar/work/audit'), '查风控审计')
  const chAudit = audit.find((x) => x.kind === 'method' && x.orderId === chOid)
  assert.ok(chAudit, '应记录改收款方式审计')
  assert.equal(chAudit.fromPayMethodName, '现金')
  assert.equal(chAudit.toPayMethodName, '银联50计提')
})

test('6) 坑(a) 历史老订单（pay_method_id=NULL）部分退款 / 反结账 / 原位全退 / 交接班对账零断裂', async () => {
  // 订单 L1：模拟历史老单（pay_method_id=NULL, pay_method_name=NULL, count_in_rev=1, perf_ratio=100, pay_method_snapshot_json=NULL）部分退款
  const { oid: legOid1 } = await openOrderA(A, prodA100, 1)
  const legPayId1 = ok(await post(A, '/bar/pay/pay', {
    orderId: legOid1, method: 3, amount: 10000, clearTable: true, requestId: rid(),
  }), '历史单 L1 现金结清')
  await sql(`UPDATE bar_payment SET pay_method_id = NULL, pay_method_name = NULL, count_in_rev = 1, perf_ratio = 100 WHERE id = ${legPayId1}`)
  await sql(`UPDATE bar_order_settle SET pay_method_snapshot_json = NULL WHERE order_id = ${legOid1}`)

  const pulseBefore = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '历史单操作前 pulse')
  ok(await post(A, '/bar/pay/refund', {
    paymentId: legPayId1, amount: 2000, reason: '历史老单部分退', prorate: true, requestId: rid(),
  }), '历史老单部分退款应成功')
  const pulseAfterRef = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '历史单退款后 pulse')
  assert.equal(pulseAfterRef.rev, pulseBefore.rev - 2000, '历史老单部分退应准确扣减 pulse.rev 2000 分')
  assert.equal(pulseAfterRef.methods['3'], pulseBefore.methods['3'] - 2000, '历史老单部分退应准确扣减现金 2000 分')

  // 订单 L2：模拟未退过款的历史老单反结账 -> 加酒¥60 -> 微信补差重结
  const { oid: legOid2 } = await openOrderA(A, prodA100, 1)
  const legPayId2 = ok(await post(A, '/bar/pay/pay', {
    orderId: legOid2, method: 3, amount: 10000, clearTable: true, requestId: rid(),
  }), '历史单 L2 现金结清')
  await sql(`UPDATE bar_payment SET pay_method_id = NULL, pay_method_name = NULL, count_in_rev = 1, perf_ratio = 100 WHERE id = ${legPayId2}`)
  await sql(`UPDATE bar_order_settle SET pay_method_snapshot_json = NULL WHERE order_id = ${legOid2}`)

  const pulsePreReopen = ok(await get(A, '/bar/work/pulse', { range: 'today' }), 'L2 反结账前 pulse')
  ok(await post(A, '/bar/order/reopen', { orderId: legOid2 }), '历史老单反结账应成功')
  ok(await post(A, '/bar/order/place', { orderId: legOid2, items: [{ productId: prodA60, quantity: 1 }], requestId: rid() }), '反结账补点¥60')
  const reopenInfo = ok(await get(A, '/bar/pay/info', { orderId: legOid2 }), '反结账后查账单')
  assert.equal(reopenInfo.normalDue, 6000, '原10000已收，新合计16000，应补差6000')
  const wxPayId = ok(await post(A, '/bar/pay/pay', { orderId: legOid2, method: 1, amount: 6000, clearTable: true, requestId: rid() }), '补差微信发起')
  ok(await post(A, '/bar/pay/fake-confirm', { id: wxPayId, method: 1 }), '补差微信到账结清')
  const pulseAfterReopen = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '反结账重结后 pulse')
  assert.equal(pulseAfterReopen.rev, pulsePreReopen.rev + 6000, '反结账重结后实收精确+6000')

  // 订单 L3：模拟历史老单直接原位全退冲回
  const { oid: legOid3 } = await openOrderA(A, prodA60, 1)
  const legPayId3 = ok(await post(A, '/bar/pay/pay', {
    orderId: legOid3, method: 3, amount: 6000, clearTable: true, requestId: rid(),
  }), '历史单 L3 现金结清')
  await sql(`UPDATE bar_payment SET pay_method_id = NULL, pay_method_name = NULL, count_in_rev = 1, perf_ratio = 100 WHERE id = ${legPayId3}`)
  await sql(`UPDATE bar_order_settle SET pay_method_snapshot_json = NULL WHERE order_id = ${legOid3}`)
  const refunded = ok(await post(A, '/bar/pay/refund-all', { orderId: legOid3, reason: '历史老单原位全退', requestId: rid() }), '历史老单原位全退应成功')
  assert.equal(refunded, 6000, '历史老单原位全退应退满 6000 分')
  const pulseAfterL3 = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '历史单 L3 全退后 pulse')
  assert.equal(pulseAfterL3.rev, pulseAfterReopen.rev, '历史单 L3 进出相抵实收净变 0')
})

test('7) 坑(b) + Slice 2 挂账耦合回归：三路组合支付 + 并发幂等退款 + 挂账额度开关/拦截/自定义回款释放/全退释放/6路并发压测', async () => {
  const mixPmId = ok(await post(A, '/bar/pay-method/create', {
    name: '组合刷卡', perfRatio: 60, allowRefund: true, countInRev: true, posOrderOn: true, posTopupOn: false,
  }), 'A 建组合刷卡')

  // 7A) 三路组合支付（现金¥80 + 组合刷卡¥70 + 微信¥50 = ¥200）+ 并发幂等部分退款 + 并发超退拦截
  const { oid: mixOid } = await openOrderA(A, prodA100, 2)
  ok(await post(A, '/bar/pay/pay', { orderId: mixOid, method: 3, amount: 8000, requestId: rid() }), '组合付-现金¥80')
  const customPartId = ok(await post(A, '/bar/pay/pay', { orderId: mixOid, method: 90, payMethodId: mixPmId, amount: 7000, requestId: rid() }), '组合付-组合刷卡¥70')
  const wxPartId = ok(await post(A, '/bar/pay/pay', { orderId: mixOid, method: 1, amount: 5000, clearTable: true, requestId: rid() }), '组合付-微信¥50')
  ok(await post(A, '/bar/pay/fake-confirm', { id: wxPartId, method: 1 }), '组合付-微信到账结清')

  // 5 路相同 requestId 并发退组合刷卡 ¥30 -> 幂等返回同一 refundId，总退严格 3000 分
  const sameRefRid = rid()
  const idemRes = await Promise.all(Array.from({ length: 5 }, () =>
    post(A, '/bar/pay/refund', { paymentId: customPartId, amount: 3000, reason: '并发幂等部分退', prorate: true, requestId: sameRefRid }),
  ))
  const idemIds = new Set(idemRes.filter((r) => r.code === 0).map((r) => r.data))
  assert.equal(idemIds.size, 1, `5路相同 requestId 并发退款必须严格收敛为 1 笔退款单，实得：${JSON.stringify(idemRes)}`)
  const infoAfterIdem = ok(await get(A, '/bar/pay/info', { orderId: mixOid }), '查幂等退后账单')
  const customPayRow = infoAfterIdem.payments.find((p) => p.id === customPartId)
  assert.equal(customPayRow.refundedAmount, 3000, '5路并发幂等退款后已退金额必须严格为 3000 分')

  // 5 路不同 requestId 并发各退 ¥30（剩余可退仅 4000 分）-> 仅 1 路成功，4 路拦截，总退严格 6000 分
  const raceRefRes = await Promise.all(Array.from({ length: 5 }, () =>
    post(A, '/bar/pay/refund', { paymentId: customPartId, amount: 3000, reason: '并发超退压测', prorate: true, requestId: rid() }),
  ))
  const raceRefOk = raceRefRes.filter((r) => r.code === 0)
  assert.equal(raceRefOk.length, 1, `剩余4000分并发5路各退3000分，仅允许1路成功，实得 ${raceRefOk.length}`)
  const infoAfterRace = ok(await get(A, '/bar/pay/info', { orderId: mixOid }), '查并发退后账单')
  assert.equal(infoAfterRace.payments.find((p) => p.id === customPartId).refundedAmount, 6000, '并发后累计退款必须严格 6000 分（余 1000）')

  // 7B) Slice 2 挂账额度全链路耦合回归（与 Slice 3 自定义支付回款深度联调）
  const sfx = Date.now().toString().slice(-5)
  const posCredit = await addPosition(A, '挂账回归岗', {
    canVoid: true, canGift: true, canRefund: true, canShift: true,
    canSeeSales: true, canAdmin: false, canCash: true, discountFloor: 80,
  })
  const staffRes = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '挂账回归经理', mobile: '138' + sfx + '001', positionId: posCredit,
    creditSignEnabled: false,
  }), '建挂账回归员工(默认关挂账)')
  const creditStaff = await loginV2(A, staffRes)

  // (1) 挂账开关关闭 -> 拦截
  const c1 = await openOrderA(creditStaff, prodA60, 1)
  fail(await post(creditStaff, '/bar/pay/credit-sign', {
    orderId: c1.oid, creditStaffUserId: creditStaff.userId, clearTable: true, requestId: rid(),
  }), CREDIT_SIGN_DISABLED, '未开挂账开关应被拦截')

  // (2) 开启挂账开关，上限 ¥100（10000 分）-> 签 ¥60 成功，在途=6000；再签 ¥60 超额拦截
  ok(await post(A, '/bar/staff/update-v2', {
    userId: creditStaff.userId, nickname: '挂账回归经理', positionId: posCredit,
    creditSignProvided: true, creditSignEnabled: true, creditSignCap: 10000,
  }), '开通挂账额度 ¥100')
  const tabId1 = ok(await post(creditStaff, '/bar/pay/credit-sign', {
    orderId: c1.oid, creditStaffUserId: creditStaff.userId, clearTable: true, requestId: rid(),
  }), '签单 ¥60 成功')
  const me1 = ok(await get(creditStaff, '/bar/shop/me'), '查在途额度')
  assert.equal(me1.perms.creditInFlight, 6000, '签单 ¥60 后在途额度应为 6000')

  const c2 = await openOrderA(creditStaff, prodA60, 1)
  fail(await post(creditStaff, '/bar/pay/credit-sign', {
    orderId: c2.oid, creditStaffUserId: creditStaff.userId, clearTable: true, requestId: rid(),
  }), CREDIT_SIGN_CAP_EXCEEDED, '在途6000+6000 > 10000 应超额拦截')
  assert.equal(ok(await get(creditStaff, '/bar/shop/me'), '拦截后在途不变').perms.creditInFlight, 6000)

  // (3) 用 Slice 3 自定义方式「组合刷卡」回款 -> 原子释放挂账额度回 0 + 严守 v1.6.0 #18 挂账回款不计当日营业实收 + 挂账状况记录方式名与金额
  const pulseBeforeRepay = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '回款前 pulse')
  ok(await post(A, '/bar/pay/credit-repay', {
    id: tabId1, method: 90, payMethodId: mixPmId, requestId: rid(),
  }), '自定义方式回款 ¥60')
  assert.equal(ok(await get(creditStaff, '/bar/shop/me'), '回款后在途应归 0').perms.creditInFlight, 0)
  const pulseAfterRepay = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '回款后 pulse')
  assert.equal(pulseAfterRepay.otherRev - pulseBeforeRepay.otherRev, 0, 'v1.6.0 #18 挂账回款不进入当日营业实收 otherRev')
  const tabs = ok(await get(A, '/bar/pay/credit-list'), '查挂账列表')
  const repaidRow = tabs.find((x) => x.id === tabId1)
  assert.equal(repaidRow.settled, true)
  assert.equal(repaidRow.repaidAmount, 6000)
  assert.equal(repaidRow.repaidPayMethodId, mixPmId)
  assert.equal(repaidRow.repaidPayMethodName, '组合刷卡', '回款记录应展示真实自定义方式名')

  // (4) 再签 c2 (¥60) -> 原位全退作废 -> 原子释放挂账额度回 0
  ok(await post(creditStaff, '/bar/pay/credit-sign', {
    orderId: c2.oid, creditStaffUserId: creditStaff.userId, clearTable: true, requestId: rid(),
  }), '额度释放后签 c2 ¥60')
  assert.equal(ok(await get(creditStaff, '/bar/shop/me'), '签 c2 后在途=6000').perms.creditInFlight, 6000)
  ok(await post(A, '/bar/pay/refund-all', { orderId: c2.oid, reason: '原位全退作废挂账', requestId: rid() }), '原位全退作废挂账')
  assert.equal(ok(await get(creditStaff, '/bar/shop/me'), '原位全退作废后在途归 0').perms.creditInFlight, 0)

  // (5) 6 路并发签单压测（上限 10000，每单 6000）-> 仅 1 路成功，5 路超额拦截，在途严格 6000
  const raceOrders = []
  for (let i = 0; i < 6; i++) {
    raceOrders.push(await openOrderA(creditStaff, prodA60, 1))
  }
  const raceSignRes = await Promise.all(raceOrders.map((x) =>
    post(creditStaff, '/bar/pay/credit-sign', { orderId: x.oid, creditStaffUserId: creditStaff.userId, clearTable: true, requestId: rid() }),
  ))
  const signOk = raceSignRes.filter((r) => r.code === 0)
  const signBlocked = raceSignRes.filter((r) => r.code === CREDIT_SIGN_CAP_EXCEEDED)
  assert.equal(signOk.length, 1, `6路并发签单仅允许1路成功，实得 ${signOk.length}`)
  assert.equal(signBlocked.length, 5, `其余5路必须返回 CREDIT_SIGN_CAP_EXCEEDED，实得 ${JSON.stringify(raceSignRes)}`)
  assert.equal(ok(await get(creditStaff, '/bar/shop/me'), '并发签单后在途=6000').perms.creditInFlight, 6000)

  // (6) 6 路并发自定义方式回款压测 -> 仅 1 路成功，5 路 CREDIT_NOT_UNPAID，在途严格归 0 不变负，otherRev 仅+6000
  const raceTabId = signOk[0].data
  const pulseBeforeRaceRepay = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '并发回款前 pulse')
  const raceRepayRes = await Promise.all(Array.from({ length: 6 }, () =>
    post(A, '/bar/pay/credit-repay', { id: raceTabId, method: 90, payMethodId: mixPmId, requestId: rid() }),
  ))
  const repayOk = raceRepayRes.filter((r) => r.code === 0)
  const repayFail = raceRepayRes.filter((r) => r.code === CREDIT_NOT_UNPAID)
  assert.equal(repayOk.length, 1, `6路并发回款仅允许1路成功，实得 ${repayOk.length}`)
  assert.equal(repayFail.length, 5, `其余5路应为 CREDIT_NOT_UNPAID`)
  assert.equal(ok(await get(creditStaff, '/bar/shop/me'), '并发回款后在途严格为0').perms.creditInFlight, 0)
  const pulseAfterRaceRepay = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '并发回款后 pulse')
  assert.equal(pulseAfterRaceRepay.otherRev - pulseBeforeRaceRepay.otherRev, 0, 'v1.6.0 #18 6路并发回款不进入当日营业实收 otherRev，且仅1路入挂账状况')
  const raceDet = ok(await get(A, '/bar/pay/credit-detail', { id: raceTabId }), '查并发回款流水')
  assert.equal(raceDet.logs.filter((l) => l.action === 1).length, 1, '6路并发回款只允许生成 1 条回款登记流水')
})

test('8) L3 双红队 P0/P1 专项回归（单笔转单拆支付快照/已开台扫码前检/预收冻结核算/不计实收禁充卡/团购不计实收对账）', async () => {
  // 8A) Carbon P0-1：已结未清台单「单笔转单」拆出自定义不计实收/禁退支付 -> 快照字段 100% 继承，绝不污染实收与退款门禁
  const nrPmId = ok(await post(A, '/bar/pay-method/create', {
    name: '转单不计实收券', perfRatio: 0, allowRefund: false, countInRev: false, posOrderOn: true, posTopupOn: true,
  }), '建转单不计实收券')
  // 8D) 顺带验证 Helium P1-3 / Carbon P1-2：countInRev=false 创建时必须强制压平 posTopupOn=false，充卡必拦
  const listAfterNr = ok(await get(A, '/bar/pay-method/list'), '查新建方式')
  const nrPm = listAfterNr.find((x) => x.id === nrPmId)
  assert.equal(nrPm.posTopupOn, false, 'countInRev=false 创建时后端必须强制关闭 posTopupOn')
  ok(await post(A, '/bar/pay-method/update', { id: nrPmId, posTopupOn: true }), '尝试更新开启 posTopupOn')
  const nrPmAfterUpd = ok(await get(A, '/bar/pay-method/list'), '查更新后方式').find((x) => x.id === nrPmId)
  assert.equal(nrPmAfterUpd.posTopupOn, false, 'countInRev=false 更新时后端必须继续压平 posTopupOn=false')
  fail(await post(A, '/bar/member/topup', {
    phone: '139' + String(Date.now()).slice(-8), principal: 10000, payMethod: 90, payMethodId: nrPmId, requestId: rid(),
  }), PAY_METHOD_DISABLED, 'countInRev=false 方式严禁用于会员充卡')

  // 开单 2 轮（轮1 ¥100 + 轮2 ¥60 = ¥160），用不计实收禁退券结清不离桌
  const { oid: srcOid } = await openOrderA(A, prodA100, 1)
  ok(await post(A, '/bar/order/place', { orderId: srcOid, items: [{ productId: prodA60, quantity: 1 }], requestId: rid() }), '原单加第2轮¥60')
  const detailSrc = ok(await get(A, '/bar/order/get', { id: srcOid }), '查原单明细')
  const batch2Id = detailSrc.batches[detailSrc.batches.length - 1].id
  ok(await post(A, '/bar/pay/pay', {
    orderId: srcOid, method: 90, payMethodId: nrPmId, amount: 16000, clearTable: false, requestId: rid(),
  }), '不计实收禁退券结清不离桌')
  const pulseBeforeTransfer = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '转单前 pulse')

  const dstTable = nextTableA()
  const dstOid = ok(await post(A, '/bar/order/transfer-batch', {
    batchId: batch2Id, targetTableId: dstTable.id,
  }), '单笔转单将第2轮¥60拆至空台')
  const pulseAfterTransfer = ok(await get(A, '/bar/work/pulse', { range: 'today' }), '转单后 pulse')
  assert.equal(pulseAfterTransfer.rev, pulseBeforeTransfer.rev, '转单拆出的不计实收支付绝不可泄漏进 pulse.rev')

  const dstPayInfo = ok(await get(A, '/bar/pay/info', { orderId: dstOid }), '查目标单支付')
  const splitPay = dstPayInfo.payments.find((p) => p.amount === 6000)
  assert.ok(splitPay, '目标单应存在拆出的 6000 分收款记录')
  assert.equal(splitPay.payMethodId, nrPmId, '拆出支付必须继承 payMethodId')
  assert.equal(splitPay.payMethodName, '转单不计实收券', '拆出支付必须继承 payMethodName')
  assert.equal(splitPay.countInRev, false, '拆出支付必须继承 countInRev=false')
  assert.equal(splitPay.perfRatio, 0, '拆出支付必须继承 perfRatio=0')
  fail(await post(A, '/bar/pay/refund', {
    paymentId: splitPay.id, amount: 3000, reason: '尝试退拆出的禁退支付', requestId: rid(),
  }), PAY_METHOD_REFUND_FORBIDDEN, '拆出支付仍必须遵守原方式 allowRefund=false')

  // 8B) Carbon P0-2：已开台桌关闭微信 scanOrderOn -> /bar/guest/menu canOrder=false 且 /bar/guest/order 下单前拦截，零未付幽灵菜品泄漏
  const seated = await openOrderA(A, prodA60, 1)
  const beforeGuestDetail = ok(await get(A, '/bar/order/get', { id: seated.oid }), '扫码前查已开台订单')
  const beforeItemCount = beforeGuestDetail.itemCount
  const aList = ok(await get(A, '/bar/pay-method/list'), '查 A 方式')
  const wxMethod = aList.find((x) => x.code === 'wx')
  ok(await post(A, '/bar/pay-method/update', { id: wxMethod.id, scanOrderOn: false }), '关闭微信 scanOrderOn')
  try {
    const guestMenuOff = ok(await call('GET', '/bar/guest/menu', { query: { t: seated.table.qrToken } }), '查关闭后客人菜单')
    assert.equal(guestMenuOff.canOrder, false, '关闭扫码点单支付后 guest/menu 应返回 canOrder=false')
    fail(await call('POST', '/bar/guest/order', {
      body: { t: seated.table.qrToken, items: [{ productId: prodA100, quantity: 1 }], requestId: rid() },
    }), PAY_METHOD_DISABLED, '关闭扫码支付后已开台客人下单应前置拦截')
    const afterGuestDetail = ok(await get(A, '/bar/order/get', { id: seated.oid }), '拦截后复查已开台订单')
    assert.equal(afterGuestDetail.itemCount, beforeItemCount, '拦截后严禁向已开台订单写入未付幽灵菜品')
  } finally {
    ok(await post(A, '/bar/pay-method/update', { id: wxMethod.id, scanOrderOn: true }), '恢复微信 scanOrderOn')
  }

  // 8C) Helium/Carbon P1-1：分步预收 100% 计提 -> 中途把方式改为 0% -> 尾款现金结清 -> 预收 10000 必须按收款瞬间冻结的 100% 算业绩
  const freezePmId = ok(await post(C, '/bar/pay-method/create', {
    name: '预收冻结刷卡', perfRatio: 100, allowRefund: true, countInRev: true, posOrderOn: true, posTopupOn: false,
  }), 'C 建预收冻结刷卡(100%)')
  const cOwnerUid = ok(await get(C, '/bar/shop/me'), 'C 查店主 userId').userId
  const rankBeforeFreeze = ok(await get(C, '/bar/work/team-rank', { range: 'today' }), '冻结测试前业绩排行')
  const baseSales = ((rankBeforeFreeze.staff || []).find((s) => s.userId === cOwnerUid) || { effectiveAmount: 0 }).effectiveAmount
  const freezeOrder = await openOrderC(prodC100, 1)
  ok(await post(C, '/bar/order/place', { orderId: freezeOrder.oid, items: [{ productId: prodC60, quantity: 1 }], requestId: rid() }), 'C 补点¥60')
  ok(await post(C, '/bar/pay/pay', {
    orderId: freezeOrder.oid, method: 90, payMethodId: freezePmId, amount: 10000, clearTable: false, requestId: rid(),
  }), '预收¥100(此时 perfRatio=100%)')
  ok(await post(C, '/bar/pay-method/update', { id: freezePmId, perfRatio: 0 }), '中途将方式 perfRatio 改为 0%')
  ok(await post(C, '/bar/pay/pay', {
    orderId: freezeOrder.oid, method: 3, amount: 6000, clearTable: true, requestId: rid(),
  }), '尾款现金¥60结清')
  const rankAfterFreeze = ok(await get(C, '/bar/work/team-rank', { range: 'today' }), '冻结测试后业绩排行')
  const afterSales = ((rankAfterFreeze.staff || []).find((s) => s.userId === cOwnerUid) || { effectiveAmount: 0 }).effectiveAmount
  assert.equal(afterSales - baseSales, 16000, '预收¥100应按入账瞬间冻结的100%计算业绩(+10000)+现金¥60(+6000)=+16000，绝不被改配置倒算归零')

  // 8E) Helium P1-2：美团设为 countInRev=false 时，交班报表 groupon 与 sum(grouponRows) 严格相等，避免明细与汇总打架
  const cList = ok(await get(C, '/bar/pay-method/list'), 'C 查方式')
  const cMt = cList.find((x) => x.code === 'meituan')
  const cMtSet = ok(await post(C, '/bar/groupon/create', {
    platform: 1, type: 1, name: 'C不计实收美团套餐', price: 8800,
    contents: [{ qty: 1, productIds: [prodC60] }],
  }), 'C 建美团套餐')
  ok(await post(C, '/bar/pay-method/update', { id: cMt.id, countInRev: false }), 'C 将美团设为不计实收')
  try {
    const tMtC = nextTableC()
    const oidMtC = ok(await post(C, '/bar/order/open', { tableId: tMtC.id, guests: 2 }), 'C 开美团桌')
    ok(await post(C, '/bar/order/place', { orderId: oidMtC, items: [{ grouponId: cMtSet, quantity: 1 }], requestId: rid() }), 'C 点美团套餐')
    const mtInfoC = ok(await get(C, '/bar/pay/info', { orderId: oidMtC }), 'C 查美团单')
    ok(await post(C, '/bar/pay/groupon', {
      orderId: oidMtC, type: 1, itemId: mtInfoC.sets[0].itemId, count: 1, clearTable: true, requestId: rid(),
    }), 'C 核销不计实收美团券')
    const shiftCur = ok(await get(C, '/bar/shift/current'), 'C 查当前班次')
    const rowSum = (shiftCur.report.grouponRows || []).reduce((s, r) => s + r.amount, 0)
    assert.equal(shiftCur.report.groupon, 0, '美团不计实收时 shift.report.groupon 应为 0')
    assert.equal(rowSum, shiftCur.report.groupon, 'shift.report.grouponRows 合计必须严格等于 shift.report.groupon')
    assert.ok(shiftCur.report.nonRevAmount >= 8800, '不计实收美团券应归入 shift.report.nonRevAmount')
  } finally {
    ok(await post(C, '/bar/pay-method/update', { id: cMt.id, countInRev: true }), '恢复 C 美团 countInRev=true')
  }
})
