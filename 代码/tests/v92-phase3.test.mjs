// 0.9.2 Phase 3 (#5)：已付款订单支持单笔转单（含按单付、整桌已结清分拆、团购已核），且业绩归属目标桌营销（小美）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid } from './lib.mjs'

const CASH = 3
let ctx, A, ajie, xiaomei
let p100, p200
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const nextTable = () => { const t = tables.shift(); assert.ok(t, '桌台不够'); return t }

before(async () => {
  ctx = await createShops(['A'], 'v92_phase3')
  ;({ A } = ctx.shops)
  const area = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId: area, prefix: 'T', start: 1, count: 10, seats: 4 }), '建桌')
  ids.forEach((id, i) => tables.push({ id, no: 'T' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p100 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力100', price: 10000 }), '建100')
  p200 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '威士忌200', price: 20000 }), '建200')
  ajie = await addStaff(A, '阿杰', { canCash: true, canVoid: true, canRefund: true })
  xiaomei = await addStaff(A, '小美', { canCash: true })
  await setModules(ctx.root, A, ['perf'])
})
after(async () => { await ctx.cleanup() })

test('#5-1 按单已付订单转单到小美桌：金额、收款流水、结清业绩 100% 归小美', async () => {
  const tA = nextTable()
  const tB = nextTable()
  const oA = ok(await post(ajie, '/bar/order/open', { tableId: tA.id, guests: 2, staffId: ajie.userId }), '阿杰开T1')
  const oB = ok(await post(xiaomei, '/bar/order/open', { tableId: tB.id, guests: 2, staffId: xiaomei.userId }), '小美开T2')

  const b1 = ok(await post(ajie, '/bar/order/place', { orderId: oA, items: [{ productId: p200, quantity: 1 }], requestId: rid() }), 'T1点200')
  const it1 = ok(await get(ajie, '/bar/order/get', { id: oA }), '查T1').batches[0].items[0]
  ok(await post(ajie, '/bar/pay/pay-items', { orderId: oA, method: CASH, itemIds: [it1.id], requestId: rid() }), 'T1单笔现金付清200')

  // 把已付款的 b1 转单到小美的 T2
  ok(await post(ajie, '/bar/order/transfer-batch', { batchId: b1, targetOrderId: oB }), '已付订单单笔转单至小美桌')

  const dA = ok(await get(ajie, '/bar/pay/info', { orderId: oA }), '查T1转后')
  const dB = ok(await get(xiaomei, '/bar/order/get', { id: oB }), '查T2转后')
  const iB = ok(await get(xiaomei, '/bar/pay/info', { orderId: oB }), '查T2应付')
  assert.equal(dA.payable, 0, 'T1金额归0')
  assert.equal(dA.paid, 0, 'T1已付归0')
  assert.equal(dB.amount, 20000, 'T2承接200')
  assert.equal(iB.paid, 20000, 'T2承接200已付')
  assert.equal(dB.batches[0].items[0].paidMark, true, 'T2明细保持已付标')
  assert.equal(dB.batches[0].items[0].paidMethod, 'cash', 'T2明细保留原收款渠道 cash')

  // 结清 T2 -> 查今日业绩排行：200 必须 100% 归小美，阿杰为 0
  ok(await post(xiaomei, '/bar/pay/settle', { orderId: oB, clearTable: true }), 'T2结清')
  const perf = ok(await get(A, '/bar/perf/board', { range: 'today' }), '查业绩')
  const rows = perf.list || []
  const xm = rows.find((r) => r.name === '小美')
  const aj = rows.find((r) => r.name === '阿杰')
  assert.ok(xm && xm.amount >= 20000, '转单后业绩必须归小美')
  assert.equal(aj ? aj.amount : 0, 0, '原桌营销阿杰不应计入已转走的业绩')
})

test('#5-2 整桌已结清留桌（pending_clear）整笔合并收款后，拆分转单其中一笔到小美桌：全店实收 1 分不差且业绩重算归小美', async () => {
  const tA = nextTable()
  const tB = nextTable()
  const oA = ok(await post(ajie, '/bar/order/open', { tableId: tA.id, guests: 2, staffId: ajie.userId }), '阿杰开T3')
  const oB = ok(await post(xiaomei, '/bar/order/open', { tableId: tB.id, guests: 2, staffId: xiaomei.userId }), '小美开T4')

  const b1 = ok(await post(ajie, '/bar/order/place', { orderId: oA, items: [{ productId: p100, quantity: 1 }], requestId: rid() }), 'T3批次1:100')
  const b2 = ok(await post(ajie, '/bar/order/place', { orderId: oA, items: [{ productId: p200, quantity: 1 }], requestId: rid() }), 'T3批次2:200')
  // T3 整桌合并收现金 300 元并结清留桌（STATUS_PAID）
  ok(await post(ajie, '/bar/pay/pay', { orderId: oA, method: CASH, amount: 30000, clearTable: false, requestId: rid() }), 'T3整桌收300留桌')
  const dA0 = ok(await get(ajie, '/bar/order/get', { id: oA }), '查T3结清')
  assert.equal(dA0.status, 1, 'T3处于已结清留桌态')

  // T4 小美先点 100 并结清留桌
  ok(await post(xiaomei, '/bar/order/place', { orderId: oB, items: [{ productId: p100, quantity: 1 }], requestId: rid() }), 'T4点100')
  ok(await post(xiaomei, '/bar/pay/pay', { orderId: oB, method: CASH, amount: 10000, clearTable: false, requestId: rid() }), 'T4付100留桌')

  // 把 T3 已结清的 b2（200元）单笔转到同样已结清留桌的 T4 小美桌！
  ok(await post(ajie, '/bar/order/transfer-batch', { batchId: b2, targetOrderId: oB }), '已结清桌拆单转至已结清目标桌')

  const iA1 = ok(await get(ajie, '/bar/pay/info', { orderId: oA }), '查T3转后')
  const iB1 = ok(await get(xiaomei, '/bar/pay/info', { orderId: oB }), '查T4转后')
  assert.equal(iA1.payable, 10000, 'T3剩100')
  assert.equal(iA1.paid, 10000, 'T3实收精确拆剩100')
  assert.equal(iA1.status, 1, 'T3自动重结清保持已结清留桌')
  assert.equal(iB1.payable, 30000, 'T4增至300')
  assert.equal(iB1.paid, 30000, 'T4实收精确增至300')
  assert.equal(iB1.status, 1, 'T4自动重结清保持已结清留桌')

  // 核对今日业绩：前面测试小美已有 200，本轮小美应再增 300（合计 500），阿杰仅保留 T3 剩下的 100！
  const perf = ok(await get(A, '/bar/perf/board', { range: 'today' }), '查重算后业绩')
  const rows = perf.list || []
  const xm = rows.find((r) => r.name === '小美')
  const aj = rows.find((r) => r.name === '阿杰')
  assert.equal(xm.amount, 50000, '小美业绩 = 200(测试1) + 100(T4原单) + 200(T3转入) = 500 元')
  assert.equal(aj.amount, 10000, '阿杰业绩 = 仅剩 T3 未转走的 100 元')
})
