// 6.2 终极重画（2026-12-09）：我的提成明细，一行一行（/bar/perf/mine-lines）。
// - 每次结清里记在我名下的每一样酒一行：分到的业绩、挣的提成；按份固定的酒标出来。加起来等于"我的业绩"里的提成。
// - 结清后退款扣回是一行负数。别人名下的不在我的明细里。没开通业绩和提成的店用不了。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid } from './lib.mjs'

const CASH = 3
let ctx, A, B, jie, xi, boss
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const lines = async (who) => ok(await get(who, '/bar/perf/mine-lines'), '我的提成明细')

before(async () => {
  ctx = await createShops(['A', 'B'], '提成明细测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['perf'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 8, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'P' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  p.mac = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '麦卡伦 12 年', price: 128000 }), '建商品')
  jie = await addStaff(A, '阿杰', {})
  xi = await addStaff(A, '林夕', {})
  boss = await addStaff(A, '老王', { canRefund: true })
  // 全店 5%，麦卡伦每瓶 30 元
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: [{ productId: p.mac, amount: 3000 }] }), '存提成规则')
  await sleep(2000)
})
after(async () => { await ctx.cleanup() })

test('一行一行，加起来等于我的提成；按份固定的标出来；别人的不在我这里；退款扣回是负的一行', async () => {
  const id = ok(await post(jie, '/bar/order/open', { tableId: tables[0].id, guests: 2, staffId: jie.userId }), '开台')
  ok(await post(jie, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 2 }, { productId: p.mac, quantity: 1 }], requestId: rid() }), '阿杰点')
  const idXi = ok(await post(xi, '/bar/order/open', { tableId: tables[1].id, guests: 2, staffId: xi.userId }), '林夕开辅助桌')
  ok(await post(xi, '/bar/order/place', { orderId: idXi, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '林夕点')
  ok(await post(jie, '/bar/order/merge', { fromId: idXi, toId: id }), '并入P1')
  const payId = ok(await post(jie, '/bar/pay/pay', { orderId: id, method: CASH, amount: 148400, requestId: rid() }), '收齐 1484')
  let mine = await lines(jie)
  assert.deepEqual(mine.map((l) => [l.kind, l.name, l.quantity, l.tableNo, l.amount, l.commission, l.fixed]).sort(),
    [['sale', '金汤力', 2, 'P1', 13600, 680, false], ['sale', '麦卡伦 12 年', 1, 'P1', 128000, 3000, true]].sort())
  const sum = mine.reduce((s, l) => s + l.commission, 0)
  assert.equal(sum, ok(await get(jie, '/bar/perf/mine'), '我的业绩').shift.commission, '加起来等于我的提成')
  assert.deepEqual((await lines(xi)).map((l) => [l.name, l.quantity, l.commission]), [['金汤力', 1, 340]], '林夕只有自己那一杯')
  ok(await post(boss, '/bar/pay/refund', { paymentId: payId, amount: 6800, reason: '口感不合', requestId: rid(), lines: [{ itemId: (await get(jie, '/bar/order/get', { id })).data.batches[0].items[0].id, quantity: 1 }] }), '按杯退 1 杯金汤力')
  mine = await lines(jie)
  const back = mine.find((l) => l.kind === 'refund')
  assert.deepEqual([back.amount, back.commission, back.tableNo], [-6800, -340, 'P1'], '退款扣回一行负数')
  assert.equal(mine.reduce((s, l) => s + l.commission, 0), ok(await get(jie, '/bar/perf/mine'), '我的业绩').shift.commission)
})

test('没开通业绩和提成的店用不了', async () => {
  assert.notEqual((await get(B, '/bar/perf/mine-lines')).code, 0)
})
