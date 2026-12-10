// 防串店测试：建两家店，确认一家看不到、改不了、删不了另一家的数据。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
// 以后每加一类业务数据（酒单、桌台、订单……），都要在这里加上对应的几条。
import { test, describe, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { loadEnv, call, login, setModules, rid, currentShiftId, payGroupon, uploadPhoto, TINY_JPG, sql, packageIdByName, SHOP_PACKAGE, BASE_DEMO_PACKAGE } from './lib.mjs'

const env = loadEnv()
const stamp = Date.now().toString(36)
// shops：用"店铺"套餐建的两家（跟真店一样），酒吧自己的数据都在这两家上测。
// base：用底座演示数据"普通套餐"建的两家，只给开头这几条"底座自己的表"用（2026-12-01 小事 8 起）：
// "店铺"套餐里没有底座的部门、用户管理权限，店主调这些接口一律"没有该操作权限"（见 fix-brief-package）；
// 这里看的是店的套餐要是带着这些权限，底座的表照样串不了店
const shops = {}
const base = {}
let rootToken, rootTenantId, deptId
const deptName = `A店专属-${stamp}`

before(async () => {
  const t = await call('GET', '/system/tenant/get-id-by-name', { query: { name: env.BARPOS_ADMIN_TENANT } })
  assert.equal(t.code, 0, `找不到平台账号所在的店铺：${t.msg}`)
  rootTenantId = t.data
  rootToken = await login(rootTenantId, env.BARPOS_ADMIN_USER, env.BARPOS_ADMIN_PASSWORD)
  const pk = await call('GET', '/system/tenant-package/simple-list', { token: rootToken, tenantId: rootTenantId })
  assert.equal(pk.code, 0, `取不到套餐：${pk.msg}`)
  for (const [into, packageName, prefix] of [[shops, SHOP_PACKAGE, '防串店测试'], [base, BASE_DEMO_PACKAGE, '防串店测试底座']]) {
    const packageId = packageIdByName(pk.data, packageName)
    for (const key of ['A', 'B']) {
      const username = `t${key.toLowerCase()}${into === base ? 'd' : ''}${stamp}`
      const password = randomBytes(9).toString('base64url')
      const name = `${prefix}${key}-${stamp}`
      const r = await call('POST', '/system/tenant/create', {
        token: rootToken,
        tenantId: rootTenantId,
        body: { name, contactName: '自动测试', status: 0, packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 10, username, password }
      })
      assert.equal(r.code, 0, `建店失败：${r.code} ${r.msg}`)
      into[key] = { id: r.data, name, username, token: await login(r.data, username, password) }
    }
  }
})

after(async () => {
  // 测试用的几家店用完就删，免得越积越多
  for (const s of [...Object.values(shops), ...Object.values(base)]) {
    await call('DELETE', '/system/tenant/delete', { token: rootToken, tenantId: rootTenantId, query: { id: s.id } })
  }
})

// ========== 底座自己的表（部门、用户）：用"普通套餐"建的两家（base）==========

test('A 店建的数据，A 店自己看得到', async () => {
  const { A } = base
  const c = await call('POST', '/system/dept/create', { token: A.token, tenantId: A.id, body: { name: deptName, parentId: 0, sort: 1, status: 0 } })
  assert.equal(c.code, 0, `A 店建数据失败：${c.code} ${c.msg}`)
  deptId = c.data
  const list = await call('GET', '/system/dept/list', { token: A.token, tenantId: A.id })
  assert.equal(list.code, 0)
  assert.ok(list.data.some((d) => d.id === deptId), 'A 店的列表里应该有刚建的这一条')
})

test('B 店的列表里没有 A 店的数据', async () => {
  const { B } = base
  const list = await call('GET', '/system/dept/list', { token: B.token, tenantId: B.id })
  assert.equal(list.code, 0)
  assert.ok(!list.data.some((d) => d.id === deptId || d.name === deptName), 'B 店不应该看到 A 店的数据')
})

test('B 店按编号直接查 A 店的数据，查不到', async () => {
  const { B } = base
  const r = await call('GET', '/system/dept/get', { token: B.token, tenantId: B.id, query: { id: deptId } })
  assert.ok(!(r.code === 0 && r.data && r.data.id === deptId), 'B 店不应该能按编号查到 A 店的数据')
})

test('B 店改不了、删不了 A 店的数据', async () => {
  const { A, B } = base
  const u = await call('PUT', '/system/dept/update', { token: B.token, tenantId: B.id, body: { id: deptId, name: '被B店改了', parentId: 0, sort: 1, status: 0 } })
  assert.notEqual(u.code, 0, 'B 店改 A 店的数据应该失败')
  const d = await call('DELETE', '/system/dept/delete', { token: B.token, tenantId: B.id, query: { id: deptId } })
  assert.notEqual(d.code, 0, 'B 店删 A 店的数据应该失败')
  const still = await call('GET', '/system/dept/get', { token: A.token, tenantId: A.id, query: { id: deptId } })
  assert.equal(still.code, 0)
  assert.equal(still.data.name, deptName, 'A 店的数据应该原样还在')
})

test('拿 B 店的登录凭证、冒充 A 店的店铺编号，被拒绝', async () => {
  const { A, B } = base
  const r = await call('GET', '/system/dept/list', { token: B.token, tenantId: A.id })
  assert.notEqual(r.code, 0, '冒充别家店铺编号的请求应该被拒绝')
})

test('不带店铺编号时，也看不到别家的数据', async () => {
  const { B } = base
  const r = await call('GET', '/system/dept/list', { token: B.token })
  const leaked = r.code === 0 && Array.isArray(r.data) && r.data.some((d) => d.id === deptId || d.name === deptName)
  assert.ok(!leaked, '不带店铺编号也不应该看到 A 店的数据')
})

test('B 店的员工名单里没有 A 店的人', async () => {
  const { A, B } = base
  const r = await call('GET', '/system/user/page', { token: B.token, tenantId: B.id, query: { pageNo: 1, pageSize: 100 } })
  assert.equal(r.code, 0, `取员工名单失败：${r.code} ${r.msg}`)
  assert.ok(!r.data.list.some((u) => u.username === A.username), 'B 店不应该看到 A 店的员工')
  assert.ok(r.data.list.some((u) => u.username === B.username), 'B 店应该看得到自己的员工')
})

// ========== 收银和交班（整改 A）：门店设置、清台、反结账、操作编号、今日订单和明细、现金支出、交班后改账、存取酒 ==========

describe('收银和交班也串不了店', () => {
  const bar = {}
  const as = (key) => ({ token: shops[key].token, tenantId: shops[key].id })
  const okr = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
  const pst = (who, path, body) => call('POST', path, { ...who, body })
  const gt = (who, path, query) => call('GET', path, { ...who, query })
  const ORDER_NOT_EXISTS = 1100004000
  // 有进行中的班就用它，没有就开一班
  const ensureShift = async (who) => (await currentShiftId(who)) || okr(await pst(who, '/bar/shift/open', {}), '开班')

  before(async () => {
    const root = { token: rootToken, tenantId: rootTenantId }
    for (const key of ['A', 'B']) {
      const who = as(key)
      const areaId = okr(await pst(who, '/bar/area/create', { name: '大厅' }), '建区域')
      const tables = okr(await pst(who, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 4, seats: 4 }), '建桌台')
      const cat = okr(await pst(who, '/bar/category/create', { name: '招牌' }), '建分类')
      const product = okr(await pst(who, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
      await setModules(root, { tenantId: shops[key].id }, ['wine'])
      bar[key] = { tables, product }
    }
  })

  test('门店设置：两家店各管各的，B 店看不到、改不了 A 店的', async () => {
    const A = as('A'), B = as('B')
    okr(await pst(A, '/bar/shop/setting-save', { floatAmount: 50000 }), 'A 店设固定备用金 500')
    assert.equal(okr(await gt(B, '/bar/shop/setting'), 'B 店看设置').floatAmount, 0, 'B 店看不到 A 店的')
    okr(await pst(B, '/bar/shop/setting-save', { floatAmount: 80000 }), 'B 店改自己的')
    assert.equal(okr(await gt(A, '/bar/shop/setting'), 'A 店看设置').floatAmount, 50000, 'A 店的没被改')
  })

  test('B 店清不了 A 店的台、反结账不了 A 店的单；拿 A 店已结清的单号点单报"订单不存在"，A 店那张桌上没有多出新单', async () => {
    const A = as('A'), B = as('B')
    const id = okr(await pst(A, '/bar/order/open', { tableId: bar.A.tables[0], guests: 2 }), 'A 店开台')
    okr(await pst(A, '/bar/order/place', { orderId: id, items: [{ productId: bar.A.product, quantity: 1 }] }), 'A 店点单')
    okr(await pst(A, '/bar/pay/pay', { orderId: id, method: 3, amount: 6800 }), 'A 店收齐，结清了还没清台')
    assert.notEqual((await pst(B, '/bar/order/clear', { orderId: id })).code, 0, 'B 店清不了 A 店的台')
    assert.notEqual((await pst(B, '/bar/order/reopen', { orderId: id })).code, 0, 'B 店反结账不了 A 店的单')
    const r = await pst(B, '/bar/order/place', { orderId: id, items: [{ productId: bar.B.product, quantity: 1 }] })
    assert.equal(r.code, ORDER_NOT_EXISTS, `B 店拿 A 店的单号点单：${r.code} ${r.msg}`)
    const onTable = okr(await gt(A, '/bar/order/open-list'), 'A 店的桌台').filter((o) => o.tableId === bar.A.tables[0])
    assert.deepEqual(onTable.map((o) => [o.id, o.settled]), [[id, true]], 'A 店那张桌上还是那张已结清的单')
    const info = okr(await gt(A, '/bar/pay/info', { orderId: id }), 'A 店的账')
    assert.deepEqual([info.status, info.reopened ?? false], [1, false], 'A 店那张单没被反结账')
    bar.settledA = id
  })

  test('两家店用同一个操作编号，各收各的', async () => {
    const A = as('A'), B = as('B')
    const requestId = rid()
    const a = okr(await pst(A, '/bar/order/open', { tableId: bar.A.tables[1], guests: 2 }), 'A 店开台')
    okr(await pst(A, '/bar/order/place', { orderId: a, items: [{ productId: bar.A.product, quantity: 2 }] }), 'A 店点单')
    const b = okr(await pst(B, '/bar/order/open', { tableId: bar.B.tables[1], guests: 2 }), 'B 店开台')
    okr(await pst(B, '/bar/order/place', { orderId: b, items: [{ productId: bar.B.product, quantity: 2 }] }), 'B 店点单')
    const pa = okr(await pst(A, '/bar/pay/pay', { orderId: a, method: 3, amount: 1000, requestId }), 'A 店收 10 元')
    const pb = okr(await pst(B, '/bar/pay/pay', { orderId: b, method: 3, amount: 1000, requestId }), 'B 店用同一个编号收 10 元')
    assert.notEqual(pa, pb, '是两笔')
    assert.equal(okr(await gt(A, '/bar/pay/info', { orderId: a }), 'A 店的账').paid, 1000)
    assert.equal(okr(await gt(B, '/bar/pay/info', { orderId: b }), 'B 店的账').paid, 1000)
    const items = okr(await gt(A, '/bar/order/get', { id: a }), 'A 店的单').batches[0].items
    bar.openA = { id: a, itemId: items[0].id, cash: pa }
  })

  test('今日订单、退单赠送退款明细：B 店看不到 A 店的', async () => {
    const A = as('A'), B = as('B')
    okr(await pst(A, '/bar/pay/refund', { paymentId: bar.openA.cash, amount: 500, reason: '找零错了' }), 'A 店退 5 元')
    okr(await pst(A, '/bar/order/gift-item', { itemId: bar.openA.itemId, quantity: 1, reason: '熟客' }), 'A 店送一杯')
    const aClosed = okr(await gt(A, '/bar/order/closed-list'), 'A 店的今日订单')
    assert.ok(aClosed.some((x) => x.id === bar.settledA), 'A 店自己看得到')
    const bClosed = okr(await gt(B, '/bar/order/closed-list'), 'B 店的今日订单')
    assert.ok(!bClosed.some((x) => x.id === bar.settledA), 'B 店的今日订单里没有 A 店的单')
    const aLog = okr(await gt(A, '/bar/order/day-log'), 'A 店的明细')
    assert.deepEqual([aLog.adjusts.length, aLog.refunds.length], [1, 1], 'A 店自己看得到')
    const bLog = okr(await gt(B, '/bar/order/day-log'), 'B 店的明细')
    assert.deepEqual([bLog.adjusts.length, bLog.refunds.length], [0, 0], 'B 店的退单赠送退款明细里没有 A 店的')
  })

  test('现金支出、改动记录、交了的班：B 店删不了、看不到、改不了', async () => {
    const A = as('A'), B = as('B')
    const shiftA = await ensureShift(A)
    okr(await pst(A, '/bar/shift/float', { shiftId: shiftA, floatAmount: 30000 }), 'A 店店主改备用金')
    const exp = okr(await pst(A, '/bar/shift/expense-add', { amount: 1000, category: 2, note: '买冰块' }), 'A 店记现金支出')
    assert.notEqual((await pst(B, '/bar/shift/expense-delete', { id: exp })).code, 0, 'B 店删不了 A 店的现金支出')
    assert.notEqual((await gt(B, '/bar/shift/get', { id: shiftA })).code, 0, 'B 店按编号取不到 A 店的班，改动记录也就看不到')
    assert.notEqual((await pst(B, '/bar/shift/float', { shiftId: shiftA, floatAmount: 0 })).code, 0, 'B 店改不了 A 店的备用金')
    const bNow = okr(await gt(B, '/bar/shift/current'), 'B 店的本班')
    assert.ok(!bNow || (bNow.id !== shiftA && !(bNow.changes || []).some((c) => c.toAmount === 30000)), 'B 店的本班里没有 A 店的改动')
    okr(await pst(A, '/bar/shift/close', { shiftId: shiftA, cashCounted: 30000 }), 'A 店交班')
    assert.notEqual((await pst(B, '/bar/shift/amend', { shiftId: shiftA, field: 2, amount: 1 })).code, 0, 'B 店改不了 A 店交了的班')
    assert.notEqual((await pst(B, '/bar/shift/expense-add', { amount: 100, category: 4, shiftId: shiftA })).code, 0, 'B 店给 A 店交了的班补记不了')
    assert.notEqual((await pst(B, '/bar/shift/expense-delete', { id: exp })).code, 0, 'A 店的班交了以后，B 店照样删不了')
    const s = okr(await gt(A, '/bar/shift/get', { id: shiftA }), 'A 店的交班单')
    assert.deepEqual([s.cashCounted, s.report.floatAmount, s.report.cashExpense], [30000, 30000, 1000], 'A 店的班原样')
    assert.ok(s.expenses.some((e) => e.id === exp && e.removedAt == null), 'A 店那笔现金支出还在')
    assert.ok(s.changes.some((c) => c.toAmount === 30000), 'A 店的改动记录还在')
  })

  test('存取酒：A 店的交班单里没有 B 店的存取酒', async () => {
    const A = as('A'), B = as('B')
    await ensureShift(A)
    await ensureShift(B)
    okr(await pst(B, '/bar/wine/store', { customerName: '赵先生', customerPhone: '13900007788', productName: '山崎 12 年', remain: 100, count: 2, days: 90 }), 'B 店存两瓶')
    okr(await pst(A, '/bar/wine/store', { customerName: '王先生', customerPhone: '13800006621', productName: '麦卡伦 12 年', remain: 100, count: 1, days: 30 }), 'A 店存一瓶')
    const a = okr(await gt(A, '/bar/shift/current'), 'A 店的本班').report.parts.find((x) => x.module === 'wine')
    assert.deepEqual([a.cells.find((c) => c.label === '存').value, a.rows.length], ['1 瓶', 1], 'A 店这一班只有自己存的一瓶')
    assert.ok(a.rows.every((x) => x.text.includes('王先生')), '没有 B 店的客人')
    const b = okr(await gt(B, '/bar/shift/current'), 'B 店的本班').report.parts.find((x) => x.module === 'wine')
    assert.deepEqual([b.cells.find((c) => c.label === '存').value, b.rows.length], ['2 瓶', 2])
  })
})

// ========== 权限和员工（整改 B）：沽清 ==========
// B 没有新表。赠送额度、优惠勾岗位这几样跨店的检查在 fix-b-gift-cap、fix-b-promo 里

describe('沽清也串不了店', () => {
  const as = (key) => ({ token: shops[key].token, tenantId: shops[key].id })
  const okr = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
  const pst = (who, path, body) => call('POST', path, { ...who, body })
  const PRODUCT_NOT_EXISTS = 1100001000

  test('B 店沽清不了、恢复不了 A 店的酒', async () => {
    const A = as('A'), B = as('B')
    const cat = okr(await pst(A, '/bar/category/create', { name: '沽清测试' }), 'A 店建分类')
    const product = okr(await pst(A, '/bar/product/create', { categoryId: cat, name: '莫吉托', price: 6200 }), 'A 店建商品')
    const status = async () => okr(await call('GET', '/bar/product/get', { ...A, query: { id: product } }), 'A 店取商品').status
    const r = await pst(B, '/bar/product/sold-out', { id: product, soldOut: true })
    assert.equal(r.code, PRODUCT_NOT_EXISTS, `B 店沽清 A 店的酒：${r.code} ${r.msg}`)
    assert.equal(await status(), 0, 'A 店那款还是在售')
    okr(await pst(A, '/bar/product/sold-out', { id: product, soldOut: true }), 'A 店自己沽清')
    const back = await pst(B, '/bar/product/sold-out', { id: product, soldOut: false })
    assert.equal(back.code, PRODUCT_NOT_EXISTS, `B 店恢复 A 店的酒：${back.code} ${back.msg}`)
    assert.equal(await status(), 1, 'A 店那款还是沽清')
  })
})

// ========== 团购（整改 C）：团购项目、点套餐、收券退券、交班单 ==========
// 点套餐要等 C2、收券退券和交班单要等 C3 做好才跑得通

describe('团购也串不了店', () => {
  const bar = {}
  const as = (key) => ({ token: shops[key].token, tenantId: shops[key].id })
  const okr = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
  const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
  const pst = (who, path, body) => call('POST', path, { ...who, body })
  const gt = (who, path, query) => call('GET', path, { ...who, query })
  const list = async (who) => okr(await gt(who, '/bar/groupon/list'), '取团购项目')
  const ORDER_NOT_EXISTS = 1100004000
  const GROUPON_NOT_EXISTS = 1100030000
  const GROUPON_INVALID = 1100030001
  // 开一桌、点一份套餐和一杯单点，回单号和套餐那一行的编号
  const openWithSet = async (key, tableIndex) => {
    const who = as(key)
    const { tables, product, set } = bar[key]
    const id = okr(await pst(who, '/bar/order/open', { tableId: tables[tableIndex], guests: 2 }), `${key} 店开台`)
    okr(await pst(who, '/bar/order/place', { orderId: id, items: [{ grouponId: set, quantity: 1 }, { productId: product, quantity: 1 }] }), `${key} 店点套餐`)
    const items = okr(await gt(who, '/bar/order/get', { id }), `${key} 店取单`).batches.flatMap((b) => b.items)
    return { id, setItem: items.find((x) => x.kind === 1).id }
  }
  // 交班单上团购券一共几张
  const couponCount = async (who) => {
    const report = okr(await gt(who, '/bar/shift/current'), '取本班').report
    return (report.grouponRows || []).reduce((sum, r) => sum + r.count, 0)
  }

  before(async () => {
    for (const key of ['A', 'B']) {
      const who = as(key)
      const areaId = okr(await pst(who, '/bar/area/create', { name: '团购区' }), '建区域')
      const tables = okr(await pst(who, '/bar/table/batch-create', { areaId, prefix: 'G', start: 1, count: 2, seats: 4 }), '建桌台')
      const cat = okr(await pst(who, '/bar/category/create', { name: '团购酒' }), '建分类')
      const product = okr(await pst(who, '/bar/product/create', { categoryId: cat, name: '莫吉托', price: 6200 }), '建商品')
      const set = okr(await pst(who, '/bar/groupon/create', { platform: 1, type: 1, name: '双人特调', price: 9900, contents: [{ qty: 2, productIds: [product] }] }), '建套餐')
      const voucher = okr(await pst(who, '/bar/groupon/create', { platform: 2, type: 2, name: '58 代 100', price: 5800, face: 10000 }), '建代金券')
      bar[key] = { tables, product, set, voucher }
    }
  })

  test('B 店的团购项目列表里没有 A 店的；按编号改不了、停不了、删不了 A 店的', async () => {
    const A = as('A'), B = as('B')
    const ids = (await list(B)).map((x) => x.id)
    assert.ok(!ids.includes(bar.A.set) && !ids.includes(bar.A.voucher), 'B 店的列表里没有 A 店的')
    assert.ok(ids.includes(bar.B.set) && ids.includes(bar.B.voucher), 'B 店看得到自己的')
    const attempts = [
      ['PUT', '/bar/groupon/update', { body: { id: bar.A.set, platform: 1, name: '被B店改了', price: 1, contents: [{ qty: 1, productIds: [bar.B.product] }] } }],
      ['PUT', '/bar/groupon/update', { body: { id: bar.A.voucher, platform: 2, name: '被B店改了', price: 1, face: 1 } }],
      ['PUT', '/bar/groupon/update-enabled', { body: { id: bar.A.set, enabled: false } }],
      ['DELETE', '/bar/groupon/delete', { query: { id: bar.A.voucher } }]
    ]
    for (const [method, path, extra] of attempts) {
      failWith(await call(method, path, { ...B, ...extra }), GROUPON_NOT_EXISTS, `B 店对 A 店的团购项目 ${method} ${path}`)
    }
    const mine = await list(A)
    const set = mine.find((x) => x.id === bar.A.set)
    const voucher = mine.find((x) => x.id === bar.A.voucher)
    assert.deepEqual([set.name, set.price, set.enabled, set.contents[0].productIds], ['双人特调', 9900, true, [bar.A.product]], 'A 店的套餐原样')
    assert.deepEqual([voucher.name, voucher.price, voucher.face], ['58 代 100', 5800, 10000], 'A 店的代金券还在、原样')
  })

  test('B 店用 A 店的酒建不了套餐，点不了 A 店的套餐', async () => {
    const B = as('B')
    const r = await pst(B, '/bar/groupon/create', { platform: 1, type: 1, name: '借A店的酒', price: 100, contents: [{ qty: 1, productIds: [bar.A.product] }] })
    failWith(r, GROUPON_INVALID, 'B 店用 A 店的酒建套餐')
    assert.ok(!(await list(B)).some((x) => x.name === '借A店的酒'))
    const id = okr(await pst(B, '/bar/order/open', { tableId: bar.B.tables[1], guests: 2 }), 'B 店开台')
    failWith(await pst(B, '/bar/order/place', { orderId: id, items: [{ grouponId: bar.A.set, quantity: 1 }] }), GROUPON_NOT_EXISTS, 'B 店点 A 店的套餐')
    assert.equal(okr(await gt(B, '/bar/order/get', { id }), 'B 店取单').batches.length, 0, 'B 店那张单上什么都没点上')
    okr(await pst(B, '/bar/order/cancel', { id }), 'B 店撤台')
  })

  test('B 店在 A 店的单上收不了券、退不了 A 店的券；两家店用同一个券码各收各的；B 店的交班单里没有 A 店的团购券', async () => {
    const A = as('A'), B = as('B')
    const a = await openWithSet('A', 0)
    const pa = okr(await payGroupon(A, { orderId: a.id, type: 1, itemId: a.setItem, count: 1, codes: ['1234 5678 9012'] }), 'A 店收一张套餐券')
    failWith(await payGroupon(B, { orderId: a.id, type: 1, itemId: a.setItem, count: 1 }), ORDER_NOT_EXISTS, 'B 店在 A 店的单上收套餐券')
    failWith(await payGroupon(B, { orderId: a.id, type: 3, platform: 1, count: 1, amount: 100 }), ORDER_NOT_EXISTS, 'B 店在 A 店的单上手填')
    assert.notEqual((await pst(B, '/bar/pay/refund', { paymentId: pa, amount: 9900, reason: '客人不满意' })).code, 0, 'B 店退不了 A 店的券')
    const info = okr(await gt(A, '/bar/pay/info', { orderId: a.id }), 'A 店的账')
    assert.equal(info.payments.length, 1, 'A 店那张单上还是只有自己收的一张')
    assert.deepEqual([info.payments[0].id, info.payments[0].refundedAmount, info.payments[0].couponActive], [pa, 0, 1], 'A 店那张券没被退')

    // 同一个码（去掉空白以后一样）：两家店各收各的
    const b = await openWithSet('B', 0)
    okr(await payGroupon(B, { orderId: b.id, type: 1, itemId: b.setItem, count: 1, codes: ['123456789012'] }), 'B 店用同一个码收一张')
    assert.equal(await couponCount(A), 1, 'A 店的交班单上是自己收的一张')
    assert.equal(await couponCount(B), 1, 'B 店的交班单上只有自己收的一张，没有 A 店的')
  })
})

// ========== 存酒（整改 E）：照片、存酒设置、历史、在单上存、关掉的模块 ==========
// 存取酒进交班单那一条在上面"收银和交班也串不了店"里

describe('存酒也串不了店', () => {
  const bar = {}
  const as = (key) => ({ token: shops[key].token, tenantId: shops[key].id })
  const okr = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
  const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
  const pst = (who, path, body) => call('POST', path, { ...who, body })
  const gt = (who, path, query) => call('GET', path, { ...who, query })
  const storedCount = async (who) => okr(await gt(who, '/bar/wine/list'), '取存酒').storedCount
  const WINE_NOT_EXISTS = 1100011000
  const WINE_ORDER_INVALID = 1100011008
  const WINE_CUSTOMER_INVALID = 1100011011
  const PHOTO_NOT_EXISTS = 1100011018

  before(async () => {
    const root = { token: rootToken, tenantId: rootTenantId }
    for (const key of ['A', 'B']) {
      await setModules(root, { tenantId: shops[key].id }, ['wine'])
      const who = as(key)
      const areaId = okr(await pst(who, '/bar/area/create', { name: '存酒区' }), '建区域')
      const tables = okr(await pst(who, '/bar/table/batch-create', { areaId, prefix: 'W', start: 1, count: 2, seats: 4 }), '建桌台')
      const cat = okr(await pst(who, '/bar/category/create', { name: '存酒测试' }), '建分类')
      const product = okr(await pst(who, '/bar/product/create', { categoryId: cat, name: '麦卡伦 12 年', price: 128000 }), '建商品')
      bar[key] = { tables, product }
    }
  })

  test('B 店拿 A 店的照片编号存酒挂不上，也存不进去', async () => {
    const A = as('A'), B = as('B')
    const photo = await uploadPhoto(A, TINY_JPG)
    assert.equal(photo.code, 0, `A 店传照片：${photo.code} ${photo.msg}`)
    const before = await storedCount(B)
    const r = await pst(B, '/bar/wine/store', { customerName: '赵先生', customerPhone: '13900007788', productName: '山崎 12 年', remain: 100, count: 1, days: 30, photoId: photo.data.id })
    failWith(r, PHOTO_NOT_EXISTS, 'B 店挂 A 店的照片')
    assert.equal(await storedCount(B), before, 'B 店一瓶都没存进去')
    // A 店自己还能挂（没被 B 店占掉）
    okr(await pst(A, '/bar/wine/store', { customerName: '王先生', customerPhone: '13800006621', productName: '山崎 12 年', remain: 100, count: 1, days: 30, photoId: photo.data.id }), 'A 店挂自己的照片')
  })

  test('存酒设置：两家店各管各的', async () => {
    const A = as('A'), B = as('B')
    okr(await pst(A, '/bar/wine/setting-save', { defaultDays: 60 }), 'A 店设默认存 60 天')
    assert.equal(okr(await gt(B, '/bar/wine/setting'), 'B 店看设置').defaultDays, 90, 'B 店读到的是自己的（没设过是 90）')
    okr(await pst(B, '/bar/wine/setting-save', { defaultDays: 180 }), 'B 店改自己的')
    assert.equal(okr(await gt(A, '/bar/wine/setting'), 'A 店看设置').defaultDays, 60, 'A 店的没被改')
  })

  test('历史：B 店按 A 店客人的手机号查不到', async () => {
    const A = as('A'), B = as('B')
    okr(await pst(A, '/bar/wine/store', { customerName: '钱女士', customerPhone: '13700004321', productName: '响 17 年', remain: 100, count: 1, days: 30 }), 'A 店存一瓶')
    assert.equal(okr(await gt(A, '/bar/wine/history', { phone: '13700004321' }), 'A 店查历史').length, 1, 'A 店自己查得到')
    assert.deepEqual(okr(await gt(B, '/bar/wine/history', { phone: '13700004321' }), 'B 店查历史'), [], 'B 店查不到 A 店的客人')
  })

  test('在单上存：B 店用不了 A 店的单，单上有什么也看不到', async () => {
    const A = as('A'), B = as('B')
    const orderId = okr(await pst(A, '/bar/order/open', { tableId: bar.A.tables[0], guests: 2 }), 'A 店开台')
    okr(await pst(A, '/bar/order/place', { orderId, items: [{ productId: bar.A.product, quantity: 2 }] }), 'A 店点两瓶')
    failWith(await gt(B, '/bar/wine/order-items', { orderId }), WINE_ORDER_INVALID, 'B 店看 A 店的单上能存什么')
    const before = await storedCount(B)
    failWith(await pst(B, '/bar/wine/store', { orderId, productId: bar.A.product, customerName: '赵先生', customerPhone: '13900007788', remain: 100, count: 1 }),
      WINE_ORDER_INVALID, 'B 店拿 A 店的单存酒')
    failWith(await pst(B, '/bar/wine/store', { orderId, productId: bar.B.product, customerName: '赵先生', customerPhone: '13900007788', remain: 100, count: 1 }),
      WINE_ORDER_INVALID, 'B 店拿 A 店的单、自己的酒存酒')
    assert.equal(await storedCount(B), before, 'B 店一瓶都没存进去')
    const items = okr(await gt(A, '/bar/wine/order-items', { orderId }), 'A 店看自己的单')
    assert.deepEqual(items.products.map((x) => [x.productId, x.quantity, x.stored]), [[bar.A.product, 2, 0]], 'A 店那张单上还能存 2 瓶')
  })

  test('改不了、撤不了别家店的存酒；沿用不了别家店的客人；挂不上别家店的照片', async () => {
    const A = as('A'), B = as('B')
    const WANG = { customerName: '王先生', customerPhone: '13800006621' }
    const [a] = okr(await pst(A, '/bar/wine/store', { ...WANG, productName: '格兰菲迪', remain: 100, count: 1, days: 30 }), 'A 店存一瓶')
    // B 店店主改 A 店那一瓶的手机号：查不到这一瓶
    failWith(await pst(B, '/bar/wine/edit', { id: a, customerPhone: '13900001111' }), WINE_NOT_EXISTS, 'B 店改 A 店的存酒')
    // B 店撤销 A 店刚取过的那一瓶（带着那一条取酒的编号）：查不到，余量不回去
    okr(await pst(A, '/bar/wine/take', { id: a, remainAfter: 50, customerPhone: WANG.customerPhone }), 'A 店取到 5 成')
    const seen = okr(await gt(A, '/bar/wine/get', { id: a }), 'A 店看这一瓶')
    failWith(await pst(B, '/bar/wine/undo-take', { id: a, logId: seen.logs[0].id }), WINE_NOT_EXISTS, 'B 店撤销 A 店的取酒')
    const now = okr(await gt(A, '/bar/wine/get', { id: a }), 'A 店再看这一瓶')
    assert.deepEqual([now.customerPhone, now.remain, now.logs.length], [WANG.customerPhone, 50, seen.logs.length], 'A 店那一瓶没被改、没被撤')
    // B 店在自己的单上存酒，沿用 A 店那一瓶的客人：拒
    const orderId = okr(await pst(B, '/bar/order/open', { tableId: bar.B.tables[1], guests: 2 }), 'B 店开台')
    okr(await pst(B, '/bar/order/place', { orderId, items: [{ productId: bar.B.product, quantity: 2 }] }), 'B 店点两瓶')
    const before = await storedCount(B)
    failWith(await pst(B, '/bar/wine/store', { orderId, productId: bar.B.product, copyCustomerFrom: a, remain: 100, count: 1 }), WINE_CUSTOMER_INVALID,
      'B 店沿用 A 店的客人')
    assert.equal(await storedCount(B), before, 'B 店一瓶都没存进去')
    // B 店取自己的酒、编辑自己的酒，带 A 店的照片：挂不上，什么都没改；A 店那张照样能挂
    const photo = okr(await uploadPhoto(A, TINY_JPG), 'A 店传一张')
    const [b] = okr(await pst(B, '/bar/wine/store', { customerName: '赵先生', customerPhone: '13900007788', productName: '山崎', remain: 100, count: 1, days: 30 }), 'B 店存一瓶')
    failWith(await pst(B, '/bar/wine/take', { id: b, remainAfter: 50, customerPhone: '13900007788', photoId: photo.id }), PHOTO_NOT_EXISTS, 'B 店取酒挂 A 店的照片')
    failWith(await pst(B, '/bar/wine/edit', { id: b, locker: 'B-1', photoId: photo.id }), PHOTO_NOT_EXISTS, 'B 店编辑挂 A 店的照片')
    const bw = okr(await gt(B, '/bar/wine/get', { id: b }), 'B 店看自己那一瓶')
    assert.deepEqual([bw.remain, bw.locker, bw.photoUrl, bw.logs.length], [100, null, null, 1], 'B 店那一瓶什么都没改')
    okr(await pst(A, '/bar/wine/edit', { id: a, photoId: photo.id }), 'A 店那张照样能挂到自己的酒上')
  })

  test('清没挂上的照片只清本店的：B 店传照片不会删掉 A 店的', async () => {
    const A = as('A'), B = as('B')
    const photo = okr(await uploadPhoto(A, TINY_JPG), 'A 店传一张（不挂）')
    const left = () => sql(`select count(*) from bar_photo where id = ${Number(photo.id)}`)[0]
    // 挪到两天以前：再传照片时会被当成"一天以前没挂上的"真删掉，但只删传照片的那一家店的
    sql(`update bar_photo set create_time = now() - interval 2 day where id = ${Number(photo.id)} and tenant_id = ${Number(shops.A.id)}`)
    okr(await uploadPhoto(B, TINY_JPG), 'B 店传一张')
    assert.equal(left(), '1', 'A 店那张还在')
    okr(await uploadPhoto(A, TINY_JPG), 'A 店再传一张')
    assert.equal(left(), '0', 'A 店自己传照片时才清掉 A 店的')
  })

  test('关掉的模块：A 店关了存酒，B 店的 me.modulesOff 里没有', async () => {
    const root = { token: rootToken, tenantId: rootTenantId }
    await setModules(root, { tenantId: shops.A.id }, ['wine'], false)
    try {
      assert.ok(okr(await gt(as('A'), '/bar/shop/me'), 'A 店我是谁').modulesOff.includes('wine'), 'A 店关着存酒')
      const b = okr(await gt(as('B'), '/bar/shop/me'), 'B 店我是谁')
      assert.ok(!b.modulesOff.includes('wine') && b.modules.includes('wine'), 'B 店的存酒还开着，modulesOff 里没有 A 店的')
    } finally {
      await setModules(root, { tenantId: shops.A.id }, ['wine'])
    }
  })
})
