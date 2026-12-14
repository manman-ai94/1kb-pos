// 0.8.0 Phase 3（2026-12-14）：
// #12 拼台等同开台（重新确认营销、人数、称呼、低消、备注）；
// #8 拼台子单可独立转台、跨桌/同桌并台，主单转走/并走后剩余子单自动顶上原桌主位；
// #9 并台成功后仅被并过来的轮次记录 mergedFromTable（单号左边标「并」字），目标桌原有轮次不标。
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, rid } from './lib.mjs'

let ctx, A, jie, xi
const tables = []
let p1, p2
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const nextTable = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }

before(async () => {
  ctx = await createShops(['A'], 'v80-Phase3')
  ;({ A } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'S', start: 1, count: 10, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'S' + (i + 1) }))
  const catId = ok(await post(A, '/bar/category/create', { name: '特调' }), '建分类')
  p1 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '威士忌酸', price: 8800 }), '酒1')
  p2 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '干马天尼', price: 9800 }), '酒2')
  jie = await addStaff(A, '阿杰', {})
  xi = await addStaff(A, '林夕', {})
})
after(async () => { await ctx.cleanup() })

test('#12 拼台等同开台：可重新确认不同营销归属、客人称呼、备注与低消', async () => {
  const t = nextTable()
  const mainId = ok(await post(jie, '/bar/order/open', {
    tableId: t.id, guests: 2, staffId: jie.userId, customerName: '张总', remark: '主单备注',
  }), '主单开台')

  // 拼台时重新指定营销为「林夕」，并填新客人信息
  const subId = ok(await post(jie, '/bar/order/sub-open', {
    id: mainId, guests: 3, updateStaff: true, staffId: xi.userId,
    customerName: '李小姐', customerTail: '6688', minSpend: 50000, remark: '拼台生日',
  }), '拼台开单')

  const openList = ok(await get(A, '/bar/order/open-list'), '开台列表')
  const mainRow = openList.find((o) => o.id === mainId)
  const subRow = openList.find((o) => o.id === subId)
  assert.equal(mainRow.staffName, '阿杰')
  assert.equal(subRow.staffName, '林夕', '拼台必须记录重新确认的营销')
  assert.equal(subRow.customerName, '李小姐')
  assert.equal(subRow.customerTail, '6688')
  assert.equal(subRow.minSpend, 50000)
  assert.equal(subRow.remark, '拼台生日')
})

test('#8 & #9 拼台子单可独立转台、跨桌并台，且仅被并入的轮次带 mergedFromTable 标「并」', async () => {
  const t1 = nextTable()
  const t2 = nextTable()
  const t3 = nextTable()

  const mainId = ok(await post(jie, '/bar/order/open', { tableId: t1.id, guests: 2, staffId: jie.userId }), '开 t1 主单')
  ok(await post(jie, '/bar/order/place', { orderId: mainId, items: [{ productId: p1, quantity: 1 }], requestId: rid() }), 't1 主单点酒')

  const sub1 = ok(await post(jie, '/bar/order/sub-open', { id: mainId, guests: 2, updateStaff: true, staffId: xi.userId }), 't1 拼台1')
  ok(await post(jie, '/bar/order/place', { orderId: sub1, items: [{ productId: p2, quantity: 1 }], requestId: rid() }), '拼台1点酒')

  // 1) 拼台子单 sub1 直接并入另一桌 t2
  const t2Order = ok(await post(jie, '/bar/order/open', { tableId: t2.id, guests: 2, staffId: jie.userId }), '开 t2')
  ok(await post(jie, '/bar/order/place', { orderId: t2Order, items: [{ productId: p1, quantity: 1 }], requestId: rid() }), 't2 原点酒')
  ok(await post(jie, '/bar/order/merge', { fromId: sub1, toId: t2Order }), '拼台1并入t2')

  const t2Detail = ok(await get(A, '/bar/order/get', { id: t2Order }), '查t2详情')
  assert.equal(t2Detail.batches.length, 2, 't2 应有原1批 + 并入1批')
  assert.equal(t2Detail.batches[0].mergedFromTable, null, 't2 自己原本点的批次不标并')
  assert.equal(t2Detail.batches[1].mergedFromTable, `${t1.no}-拼1`, '被并过来的批次必须带来源桌号标并')

  // 2) t1 主单仍在座，再开拼台2，然后把主单转走至空台 t3，拼台2自动顶上 t1 主位
  const sub2 = ok(await post(jie, '/bar/order/sub-open', { id: mainId, guests: 2, updateStaff: true, staffId: xi.userId }), 't1 拼台2')
  ok(await post(jie, '/bar/order/move', { orderId: mainId, tableId: t3.id }), 't1 主单转去 t3')

  const openList = ok(await get(A, '/bar/order/open-list'), '查开台列表')
  const movedMain = openList.find((o) => o.id === mainId)
  const promotedSub = openList.find((o) => o.id === sub2)
  assert.equal(movedMain.tableNo, t3.no, '主单应已转到 t3')
  assert.equal(promotedSub.tableNo, t1.no, '原拼台2应继续留在 t1')
  assert.equal(promotedSub.subNo, 0, '原拼台2应自动提拔为 t1 主单')
})
