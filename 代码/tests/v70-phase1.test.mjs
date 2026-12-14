// 0.7.0 Phase 1（2026-12-14）：开台/预订备注、已开台信息编辑、预订改营销/改备注/转预订。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/v70-phase1.test.mjs
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, rid } from './lib.mjs'

let ctx, A, B, jie, xi, refundStaff
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const nextTable = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }

before(async () => {
  ctx = await createShops(['A', 'B'], 'Phase1开台与预订增强测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'K', start: 1, count: 12, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'K' + (i + 1) }))
  jie = await addStaff(A, '阿杰', {})
  xi = await addStaff(A, '林夕', {})
  refundStaff = await addStaff(A, '店长小周', { canRefund: true, canAdmin: true })
})
after(async () => { await ctx.cleanup() })

test('开台带备注，编辑开台信息（权限红线：降低消需退款权限，改他人营销需管理权限）', async () => {
  const t = nextTable()
  const orderId = ok(await post(jie, '/bar/order/open', {
    tableId: t.id, guests: 3, staffId: jie.userId,
    customerName: '王总', customerTail: '8866', minSpend: 100000, remark: '生日带蛋糕，少冰'
  }), '带备注开台')

  const list1 = ok(await get(jie, '/bar/order/open-list'), '开台列表')
  const row1 = list1.find((o) => o.id === orderId)
  assert.equal(row1.remark, '生日带蛋糕，少冰', 'open-list 应返回开台备注')
  assert.equal(row1.customerName, '王总')
  assert.equal(row1.minSpend, 100000)

  const detail1 = ok(await get(jie, '/bar/order/get', { id: orderId }), '订单详情')
  assert.equal(detail1.remark, '生日带蛋糕，少冰', 'order/get 应返回开台备注')

  // 普通员工改称呼、尾号、备注、提高低消：允许
  ok(await post(jie, '/bar/order/update-open-info', {
    orderId, customerName: '王大总', customerTail: '9988', minSpend: 120000, remark: '改用威士忌大冰球'
  }), '普通员工改备注和提高低消')
  const row2 = ok(await get(jie, '/bar/order/open-list'), '更新后列表').find((o) => o.id === orderId)
  assert.equal(row2.customerName, '王大总')
  assert.equal(row2.customerTail, '9988')
  assert.equal(row2.minSpend, 120000)
  assert.equal(row2.remark, '改用威士忌大冰球')

  // 普通员工降低低消：拦截
  const dropRes = await post(jie, '/bar/order/update-open-info', { orderId, minSpend: 50000 })
  assert.notEqual(dropRes.code, 0, '无退款权限不得降低低消')

  // 普通员工把别人的业绩改成自己：拦截
  const stealRes = await post(xi, '/bar/order/update-open-info', { orderId, staffId: xi.userId })
  assert.notEqual(stealRes.code, 0, '无管理权限不得改同事营销归属')

  // 有退款+管理权限可降低消并改归属
  ok(await post(refundStaff, '/bar/order/update-open-info', {
    orderId, minSpend: 60000, staffId: xi.userId, updateStaff: true
  }), '店长降低消并换营销')
  const row3 = ok(await get(jie, '/bar/order/open-list'), '店长更新后').find((o) => o.id === orderId)
  assert.equal(row3.minSpend, 60000)
  assert.equal(row3.staffId, xi.userId)
  assert.equal(row3.staffName, '林夕')

  // 跨店隔离：B 店不能改 A 店订单
  const cross = await post(B, '/bar/order/update-open-info', { orderId, remark: '恶意篡改' })
  assert.notEqual(cross.code, 0, '跨店不得修改开台信息')
})

test('预订带备注、修改预订营销/备注、转预订到空台、到店开台继承备注', async () => {
  const t1 = nextTable()
  const t2 = nextTable()
  const busy = nextTable()
  ok(await post(jie, '/bar/order/open', { tableId: busy.id, guests: 2 }), '占住 busy 桌')

  const resId = ok(await post(jie, '/bar/reserve/create', {
    tableId: t1.id, name: '林小姐', guests: 4, arriveTime: '22:30',
    deposit: 0, staffId: jie.userId, minSpend: 80000, remark: '靠窗卡座，提前冰香槟',
    requestId: rid()
  }), '创建带备注预订')

  const list1 = ok(await get(jie, '/bar/reserve/list'), '预订列表')
  const r1 = list1.find((x) => x.id === resId)
  assert.equal(r1.tableId, t1.id)
  assert.equal(r1.staffId, jie.userId)
  assert.equal(r1.remark, '靠窗卡座，提前冰香槟')

  // 修改预订营销与备注
  ok(await post(jie, '/bar/reserve/update', {
    id: resId, staffId: xi.userId, updateStaff: true, remark: '改成需要生日牌'
  }), '修改预订信息')
  const r2 = ok(await get(jie, '/bar/reserve/list'), '修改后预订').find((x) => x.id === resId)
  assert.equal(r2.staffId, xi.userId)
  assert.equal(r2.staffName, '林夕')
  assert.equal(r2.remark, '改成需要生日牌')

  // 转预订到已被占用的桌：必须拦截
  const badMove = await post(jie, '/bar/reserve/move', { id: resId, targetTableId: busy.id })
  assert.notEqual(badMove.code, 0, '不能转预订到已开台的桌子')

  // 转预订到空台 t2：成功，原桌 t1 释放
  ok(await post(jie, '/bar/reserve/move', { id: resId, targetTableId: t2.id }), '转预订到 t2')
  const r3 = ok(await get(jie, '/bar/reserve/list'), '转预订后列表').find((x) => x.id === resId)
  assert.equal(r3.tableId, t2.id)
  assert.equal(r3.tableNo, t2.no)

  // 原桌 t1 已释放，可以直接开台
  const t1Order = ok(await post(jie, '/bar/order/open', { tableId: t1.id, guests: 2 }), '原桌释放后开台')
  assert.ok(t1Order > 0)

  // 跨店隔离：B 店不能改/转 A 店预订
  assert.notEqual((await post(B, '/bar/reserve/update', { id: resId, remark: '黑客', remarkSet: true })).code, 0)
  assert.notEqual((await post(B, '/bar/reserve/move', { id: resId, targetTableId: nextTable().id })).code, 0)

  // 客人到店开台：自动落在 t2 上，并且继承最新营销与备注
  const arrivedOrderId = ok(await post(jie, '/bar/reserve/arrive', { id: resId }), '预订到店开台')
  const arrived = ok(await get(jie, '/bar/order/open-list'), '到店后开台列表').find((o) => o.id === arrivedOrderId)
  assert.equal(arrived.tableId, t2.id)
  assert.equal(arrived.staffId, xi.userId)
  assert.equal(arrived.remark, '改成需要生日牌', '到店开台应继承预订备注')
})
