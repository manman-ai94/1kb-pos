// 0.6.0-Batch1 外场呼吧台收现金（BarCashCallService）：
// - 外场（不能经手现金）在桌上呼吧台；一张单只挂一条；没要收的钱呼不了。
// - 待收现金的清单只给能经手现金的人看；顶部任务里不出这一类，也不能用"认领"划掉。
// - 吧台确认入箱：收现在还差的数（现金），结清、桌子直接空出来；同时点两次只收一次；外场自己确认不了。
// - 客人改扫码付清了：确认时只划掉、不收钱。别家店碰不到。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, rid } from './lib.mjs'

const WX = 1, CASH = 3, DENIED = 1100007000
let ctx, A, B, bar, wai
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const seat = async (n = 1) => {
  const t = tables.shift(); const id = ok(await post(wai, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(wai, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: n }], requestId: rid() }), '点单')
  return { t, id }
}
const onTable = async (tableId) => ok(await get(bar, '/bar/order/open-list'), '桌台').filter((o) => o.tableId === tableId && o.onTable)
const calls = async () => ok(await get(bar, '/bar/pay/cash-calls'), '待收现金')

before(async () => {
  ctx = await createShops(['A', 'B'], '呼吧台测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'C', start: 1, count: 10, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'C' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  bar = await addStaff(A, '吧台阿杰', { canShift: true })
  wai = await addStaff(A, '外场小陈', { canCash: false })
})
after(async () => { await ctx.cleanup() })

test('外场呼吧台：一张单只挂一条；清单人人能看、金额是后端算的该收多少；顶部任务里没有、认领划不掉', async () => {
  const { t, id } = await seat(2)
  const ev = ok(await post(wai, '/bar/pay/call-cashier', { orderId: id }), '呼吧台')
  assert.equal(ok(await post(wai, '/bar/pay/call-cashier', { orderId: id }), '再呼一次'), ev, '还是那一条')
  const list = await calls()
  assert.deepEqual(list.map((l) => [l.id, l.tableNo, l.amount, l.calledBy]), [[ev, t.no, 13600, '外场小陈']])
  // 外场也看得到清单（要知道自己呼的那一桌吧台该收多少），确认入箱才要现金权限（下面测）
  assert.deepEqual(ok(await get(wai, '/bar/pay/cash-calls'), '外场看清单').map((l) => [l.id, l.amount, l.guests, l.subNo || 0]), [[ev, 13600, 2, 0]])
  assert.equal(ok(await get(bar, '/bar/live/list'), '顶部任务').some((e) => e.id === ev), false, '顶部任务里不出')
  assert.equal(ok(await post(bar, '/bar/live/handle', { id: ev }), '想用认领划掉'), false)
  assert.equal((await calls()).length, 1, '还在')
  // 外场自己确认不了
  assert.equal((await post(wai, '/bar/pay/cash-confirm', { id: ev, requestId: rid() })).code, DENIED)
  // 客人又加了一杯：确认时收最新的数
  ok(await post(wai, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '加一杯')
  assert.equal((await calls())[0].amount, 20400)
  const rs = await Promise.all([1, 2, 3].map(() => post(bar, '/bar/pay/cash-confirm', { id: ev, requestId: rid() })))
  assert.equal(rs.filter((r) => r.code === 0).length, 1, '同时点三次只成一次：' + rs.map((r) => r.code).join(','))
  assert.equal(rs.find((r) => r.code === 0).data, 20400)
  const info = ok(await get(bar, '/bar/pay/info', { orderId: id }), '取账')
  assert.deepEqual([info.status, info.paid, info.payments.map((x) => [x.method, x.amount])], [1, 20400, [[CASH, 20400]]])
  // 0.8.0 #14 门店默认 autoClearAfterPay=false：结清后保留在座待手动清台；开启后自动清台
  assert.equal((await onTable(t.id)).length, 1, '默认关闭自动清台时保留在座待清台')
  ok(await post(bar, '/bar/order/clear', { orderId: id }), '手动清台')
  assert.deepEqual(await onTable(t.id), [], '手动清台后空出来')
  assert.deepEqual(await calls(), [])
})

test('没要收的钱呼不了；客人改扫码付清了，确认时只划掉不收钱；撤掉一条', async () => {
  const empty = tables.shift()
  const e0 = ok(await post(wai, '/bar/order/open', { tableId: empty.id, guests: 1 }), '开一张空台')
  assert.equal((await post(wai, '/bar/pay/call-cashier', { orderId: e0 })).code, 1100043002)
  const { id } = await seat(1)
  const ev = ok(await post(wai, '/bar/pay/call-cashier', { orderId: id }), '呼吧台')
  const scan = ok(await post(wai, '/bar/pay/pay', { orderId: id, method: WX, amount: 6800, requestId: rid() }), '客人改扫码')
  ok(await post(wai, '/bar/pay/fake-confirm', { id: scan, method: WX }), '扫码付了')
  assert.deepEqual(await calls(), [], '已经不差钱的不列')
  assert.equal(ok(await post(bar, '/bar/pay/cash-confirm', { id: ev, requestId: rid() }), '吧台点确认'), 0, '不收钱')
  assert.equal(ok(await get(bar, '/bar/pay/info', { orderId: id }), '取账').payments.length, 1, '没有多出一笔现金')
  assert.equal((await post(bar, '/bar/pay/cash-confirm', { id: ev, requestId: rid() })).code, 1100043004, '处理过了')
  // 撤掉：呼的人自己能撤，别的外场不能
  const o2 = await seat(1)
  const ev2 = ok(await post(wai, '/bar/pay/call-cashier', { orderId: o2.id }), '呼吧台')
  const wai2 = await addStaff(A, '外场小李', { canCash: false })
  assert.equal((await post(wai2, '/bar/pay/cash-call-cancel', { id: ev2 })).code, DENIED)
  ok(await post(wai, '/bar/pay/cash-call-cancel', { id: ev2 }), '自己撤')
  assert.deepEqual(await calls(), [])
})

test('别家店碰不到', async () => {
  const { id } = await seat(1)
  const ev = ok(await post(wai, '/bar/pay/call-cashier', { orderId: id }), '呼吧台')
  assert.notEqual((await post(B, '/bar/pay/call-cashier', { orderId: id })).code, 0)
  assert.notEqual((await post(B, '/bar/pay/cash-confirm', { id: ev, requestId: rid() })).code, 0)
  assert.deepEqual(ok(await get(B, '/bar/pay/cash-calls'), 'B 店的清单'), [])
  assert.equal((await calls()).length, 1)
})
