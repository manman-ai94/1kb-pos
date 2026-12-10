// 0.6.0-Prep（2026-12-10，Gemini 6.3 体检拆的雷）：
// 1. 搭台：主单带着"结清并清台"先结清，桌上别的子单要顶上主单的位置，这张桌不能被别人再开台（以前会空出来）。
// 2. 单子离了桌（结清并清台、清台、撤台），跟它联着的那一头一起断开。
// 3. 岗位上"经手现金和挂账"关掉的人：不能手工收现金、不能签单、不能交班盲盘；别的收款方式照常。老岗位默认是能。
// 4. 签单、定金结清能带"顺手清台"。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, rid } from './lib.mjs'

const WX = 1, CASH = 3, DENIED = 1100007000
let ctx, A, jie, wai
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }
const onTable = async (tableId) => ok(await get(jie, '/bar/order/open-list'), '桌台上的单').filter((o) => o.tableId === tableId && o.onTable)
const place = async (who, orderId) => ok(await post(who, '/bar/order/place', { orderId, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '点单')
const seat = async () => { const t = table(); const id = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台'); return { t, id } }
const one = async (id) => ok(await get(jie, '/bar/order/get', { id }), '取单')

before(async () => {
  ctx = await createShops(['A'], '拆雷测试')
  ;({ A } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'Q', start: 1, count: 12, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'Q' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  jie = await addStaff(A, '阿杰', { canShift: true })
  wai = await addStaff(A, '外场小陈', { canShift: true, canCash: false })
})
after(async () => { await ctx.cleanup() })

test('搭台主单带着"结清并清台"先结清：子单顶上主单的位置，这张桌不能再开台', async () => {
  const { t, id: main } = await seat()
  await place(jie, main)
  const sub = ok(await post(jie, '/bar/order/sub-open', { id: main }), '新增搭台子单')
  await place(jie, sub)
  ok(await post(jie, '/bar/pay/pay', { orderId: main, method: CASH, amount: 6800, clearTable: true, requestId: rid() }), '主单收现金、结清并清台')
  assert.deepEqual((await onTable(t.id)).map((o) => o.id), [sub], '桌上只剩子单')
  assert.notEqual((await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 })).code, 0, '桌上还有人没买单，不能再开台')
  ok(await post(jie, '/bar/pay/pay', { orderId: sub, method: CASH, amount: 6800, clearTable: true, requestId: rid() }), '子单也结清并清台')
  assert.deepEqual(await onTable(t.id), [], '都走了，桌子空出来')
  ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 }), '这时候才能再开台')
})

test('联着台的单离了桌：结清并清台、撤台，另一头的联台一起断开', async () => {
  const a = await seat(), b = await seat(), c = await seat()
  await place(jie, a.id); await place(jie, b.id)
  ok(await post(jie, '/bar/order/link', { orderId: a.id, targetId: b.id }), 'a、b 联台')
  ok(await post(jie, '/bar/pay/pay', { orderId: a.id, method: CASH, amount: 6800, clearTable: true, requestId: rid() }), 'a 结清并清台')
  assert.equal((await one(b.id)).linkedOrderId ?? null, null, 'b 不再联着一张已经走了的单')
  ok(await post(jie, '/bar/order/link', { orderId: b.id, targetId: c.id }), 'b、c 联台')
  ok(await post(jie, '/bar/order/cancel', { id: c.id }), 'c 是空桌，撤台')
  assert.equal((await one(b.id)).linkedOrderId ?? null, null, 'c 撤了，b 这头也断开')
})

test('岗位关了"经手现金和挂账"：不能收现金、签单、交班盲盘；微信照常收；老岗位默认能', async () => {
  const me = ok(await get(wai, '/bar/shop/me'), '我是谁')
  assert.equal(me.perms.canCash, false)
  assert.equal(ok(await get(jie, '/bar/shop/me'), '阿杰').perms.canCash, true, '没设过这一项的岗位是能')
  const { id } = await seat()
  await place(wai, id); await place(wai, id)
  assert.equal((await post(wai, '/bar/pay/pay', { orderId: id, method: CASH, amount: 6800, requestId: rid() })).code, DENIED, '外场不能收现金')
  assert.equal((await post(wai, '/bar/pay/credit-sign', { orderId: id, signer: '王总', requestId: rid() })).code, DENIED, '外场不能签单')
  const blind = ok(await get(wai, '/bar/shift/blind-info'), '盲盘')
  assert.equal((await post(wai, '/bar/shift/blind-close', { shiftId: blind.shiftId, cashCounted: 0 })).code, DENIED, '外场不能交班盲盘')
  const scan = ok(await post(wai, '/bar/pay/pay', { orderId: id, method: WX, amount: 6800, requestId: rid() }), '外场出收款码照常（微信）')
  ok(await post(wai, '/bar/pay/fake-confirm', { id: scan, method: WX }), '客人扫码付了')
  // 吧台的人把剩下的签掉，顺手清台
  ok(await post(jie, '/bar/pay/credit-sign', { orderId: id, signer: '王总', clearTable: true, requestId: rid() }), '阿杰签单并清台')
  const o = await one(id)
  assert.equal(o.onTable ?? false, false, '签完单桌子直接空出来')
})

test('桌台页一次取齐：open-details 里每一张跟单独取的详情一样，结清了的、离了桌的不在里面', async () => {
  const a = await seat(), b = await seat()
  await place(jie, a.id); await place(jie, b.id); await place(jie, b.id)
  ok(await post(jie, '/bar/pay/pay', { orderId: a.id, method: CASH, amount: 6800, requestId: rid() }), 'a 结清（没清台）')
  const all = ok(await get(jie, '/bar/order/open-details'), '一次取齐')
  assert.equal(all.some((d) => d.id === a.id), false, '结清了的不带详情')
  const mine = all.find((d) => d.id === b.id)
  const single = await one(b.id)
  assert.deepEqual(mine, single, '跟单独取的一模一样')
  assert.equal(mine.batches.length, 2)
})
