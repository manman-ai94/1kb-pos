// 6.2 终极重画（2026-12-09）：搭台（同一张桌上几张单各记各的）。
// - 新增搭台子单：同一张桌上多出一张单（第 1 张子单、第 2 张……），各点各的、各收各的钱。
// - 结清其中一张、别的还没结：结清的那张自己离桌，桌子不进待清台；最后一张结清才是待清台（一张已结清的单占着桌）。
//   先结清主单的：主单的位置让给还没结的那张，这张桌照样不能被别人再"开台"。
// - 合并搭台子单：都并进主单。空的子单可以撤。
// - 有子单的时候：不能转台、不能并到别的桌、不能撤主单。两家店互相碰不到。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, rid } from './lib.mjs'

const CASH = 3, BLOCKS = 1100037001
let ctx, A, B, jie
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const table = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }
const onTable = async (tableId) => ok(await get(jie, '/bar/order/open-list'), '桌台上的单').filter((o) => o.tableId === tableId && o.onTable)
const place = async (orderId, quantity = 1) => ok(await post(jie, '/bar/order/place', { orderId, items: [{ productId: p.gt, quantity }], requestId: rid() }), '点单')
const payAll = async (orderId, amount) => ok(await post(jie, '/bar/pay/pay', { orderId, method: CASH, amount, requestId: rid() }), '收现金')
const seat = async () => { const t = table(); const id = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台'); return { t, id } }

before(async () => {
  ctx = await createShops(['A', 'B'], '搭台测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 28, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'P' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  jie = await addStaff(A, '阿杰', {})
})
after(async () => { await ctx.cleanup() })

test('搭台：各点各的、各收各的；先结清子单，桌子不进待清台；最后一张结清才待清台', async () => {
  const { t, id: main } = await seat()
  await place(main, 1)
  const sub = ok(await post(jie, '/bar/order/sub-open', { id: main }), '新增搭台子单')
  await place(sub, 2)
  let list = await onTable(t.id)
  assert.deepEqual(list.map((o) => [o.id, o.subNo, o.amount]), [[main, 0, 6800], [sub, 1, 13600]])
  await payAll(sub, 13600)
  list = await onTable(t.id)
  assert.deepEqual(list.map((o) => [o.id, o.settled]), [[main, false]], '子单结清就离桌了，主单还在座')
  await payAll(main, 6800)
  list = await onTable(t.id)
  assert.deepEqual(list.map((o) => [o.id, o.settled]), [[main, true]], '最后一张结清：待清台')
  ok(await post(jie, '/bar/order/clear', { orderId: main }), '清台')
  assert.deepEqual(await onTable(t.id), [])
})

test('先结清主单：位置让给还没结的子单，这张桌别人开不了台', async () => {
  const { t, id: main } = await seat()
  await place(main, 1)
  const sub = ok(await post(jie, '/bar/order/sub-open', { id: main }), '新增搭台子单')
  await place(sub, 1)
  await payAll(main, 6800)
  assert.deepEqual((await onTable(t.id)).map((o) => [o.id, o.settled]), [[sub, false]], '主单离桌，子单还在')
  assert.notEqual((await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 })).code, 0, '这张桌还有人，不能再开台')
  await payAll(sub, 6800)
  assert.deepEqual((await onTable(t.id)).map((o) => [o.id, o.settled]), [[sub, true]])
  ok(await post(jie, '/bar/order/clear', { orderId: sub }), '清台')
  ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 }), '清了台就能再开')
})

test('合并搭台子单；空的子单可以撤', async () => {
  const { t, id: main } = await seat()
  await place(main, 1)
  const s1 = ok(await post(jie, '/bar/order/sub-open', { id: main }), '子单 1')
  const s2 = ok(await post(jie, '/bar/order/sub-open', { id: main }), '子单 2')
  await place(s1, 2)
  assert.deepEqual((await onTable(t.id)).map((o) => o.subNo), [0, 1, 2])
  ok(await post(jie, '/bar/order/cancel', { id: s2 }), '撤掉空的子单 2')
  ok(await post(jie, '/bar/order/sub-merge', { id: s1 }), '合并')
  const list = await onTable(t.id)
  assert.deepEqual(list.map((o) => [o.id, o.amount]), [[main, 20400]], '都并进了主单')
})

test('0.9.1 #4 有子单时主单可撤台（保留子单 subNo>=1 并锁住原桌显示拼台中）；0.8.0 #8 支持子单独立转台/并台', async () => {
  const { t, id: main } = await seat()
  const sub = ok(await post(jie, '/bar/order/sub-open', { id: main }), '子单')
  await place(sub, 1)
  const other = await seat(); await place(other.id, 1)
  const free = table()
  // 0.9.1 #4：空主单有拼台子单时可以直接撤台，撤掉后子单保留 subNo=1 且接管原桌锁台（不可再当空台新开客）
  ok(await post(jie, '/bar/order/cancel', { id: main }), '有子单时允许撤掉空主单')
  const remain = await onTable(t.id)
  assert.deepEqual(remain.map((o) => [o.id, o.subNo]), [[sub, 1]], '主单撤台后子单保留 subNo=1 继续占桌')
  assert.notEqual((await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 })).code, 0, '主桌拼台中仍被占用，不能当空台新开')
  // 别的桌并进在座的子单同样可以
  ok(await post(jie, '/bar/order/merge', { fromId: other.id, toId: sub }), '别的桌并进子单可以')
  // 子单独立转台到空台 free
  ok(await post(jie, '/bar/order/move', { orderId: sub, tableId: free.id }), '拼台子单可独立转台')
  // 转台后原桌彻底空出，可以重新开台
  ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 2 }), '全部拼台离桌后原桌恢复空台')
  // 转台后还能再并入别的桌
  const other2 = await seat(); await place(other2.id, 1)
  ok(await post(jie, '/bar/order/merge', { fromId: sub, toId: other2.id }), '转台后可并入他桌')
})

// 2026-12-10 加的（Gemini 验收第 7 项）：以前只看主单自己，整桌明明超了低消、主单结账还要补差
test('搭台的低消按整桌算：整桌够了谁都不补；不够的补在最后结的那一张上，先结的不补', async () => {
  const info = async (orderId) => ok(await get(jie, '/bar/pay/info', { orderId }), '取账')
  // 一、主单低消 300、自己只点了 68，子单点了 4 杯（272）：整桌 340 够了，两张都不补
  let t = table()
  let main = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 4, minSpend: 30000 }), '开台带低消')
  await place(main, 1)
  assert.equal((await info(main)).minDiff, 23200, '没搭台时照旧：自己差 232')
  let sub = ok(await post(jie, '/bar/order/sub-open', { id: main }), '搭台')
  await place(sub, 4)
  assert.deepEqual([(await info(main)).minDiff, (await info(sub)).minDiff], [0, 0], '整桌 340 超过低消 300，主单不用补差')
  let rows = await onTable(t.id)
  assert.deepEqual(rows.map((o) => [o.sitMinSpend, o.sitSpend]), [[30000, 34000], [30000, 34000]], '桌台列表回整桌的低消和已消费')
  await payAll(main, 6800)
  await payAll(sub, 27200)
  // 二、整桌不够（主单 68、子单 68，低消 300）：子单先结，不补；主单最后结，补 300 − 136 = 164
  t = table()
  main = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 4, minSpend: 30000 }), '开台带低消')
  await place(main, 1)
  sub = ok(await post(jie, '/bar/order/sub-open', { id: main }), '搭台')
  await place(sub, 1)
  assert.deepEqual([(await info(main)).minDiff, (await info(sub)).minDiff], [0, 0], '两张都还没结：先都不补')
  await payAll(sub, 6800)
  assert.deepEqual([(await info(sub)).status, (await info(sub)).payable], [1, 6800], '子单先结：只收它自己的 68')
  let i = await info(main)
  assert.deepEqual([i.minDiff, i.payable], [16400, 23200], '主单是最后一张：补 164，应收 68 + 164')
  rows = await onTable(t.id)
  assert.deepEqual([rows.length, rows[0].sitMinSpend, rows[0].sitSpend], [1, 30000, 13600], '离桌的子单的消费也算在整桌里')
  await payAll(main, 23200)
  assert.equal((await info(main)).status, 1)
  assert.equal((await info(sub)).minDiff, 0, '先结的那张结清以后不会被回头改成要补')
  // 三、反过来：主单先结（不补），最后剩下的子单补
  t = table()
  main = ok(await post(jie, '/bar/order/open', { tableId: t.id, guests: 4, minSpend: 30000 }), '开台带低消')
  await place(main, 1)
  sub = ok(await post(jie, '/bar/order/sub-open', { id: main }), '搭台')
  await place(sub, 1)
  await payAll(main, 6800)
  assert.deepEqual([(await info(main)).status, (await info(main)).minDiff], [1, 0], '主单先结：不补')
  i = await info(sub)
  assert.deepEqual([i.minDiff, i.payable], [16400, 23200], '剩下的子单是最后一张：补 164')
  await payAll(sub, 23200)
})

test('两家店互相碰不到', async () => {
  const { t, id: main } = await seat()
  assert.notEqual((await post(B, '/bar/order/sub-open', { id: main })).code, 0)
  assert.notEqual((await post(B, '/bar/order/sub-merge', { id: main })).code, 0)
  assert.equal((await onTable(t.id)).length, 1)
})

test('0.9.1 #25 单笔转单：支持转入在座桌台与空台，拦截已付款批次与超收情况', async () => {
  const src = await seat()
  const dst = await seat()
  const b1 = await place(src.id, 1)
  const b2 = await place(src.id, 2)
  await place(dst.id, 1)
  // 1) 转到在座桌台 dst
  const landed1 = ok(await post(jie, '/bar/order/transfer-batch', { batchId: b1, targetOrderId: dst.id }), '单笔转单至在座桌台')
  assert.equal(landed1, dst.id)
  const srcD1 = ok(await get(jie, '/bar/order/get', { id: src.id }), '查原单')
  const dstD1 = ok(await get(jie, '/bar/order/get', { id: dst.id }), '查目标单')
  assert.equal(srcD1.amount, 13600, '原单剩 2 杯 = 13600 分')
  assert.equal(dstD1.amount, 13600, '目标单合计 2 杯 = 13600 分')
  assert.equal(dstD1.batches.length, 2, '目标单多出一轮批次')
  // 2) 转到空台（自动开新单）
  const free = table()
  const landed2 = ok(await post(jie, '/bar/order/transfer-batch', { batchId: b2, targetTableId: free.id }), '单笔转单至空台')
  const srcD2 = ok(await get(jie, '/bar/order/get', { id: src.id }), '查原单清空后')
  const freeD = ok(await get(jie, '/bar/order/get', { id: landed2 }), '查空台新单')
  assert.equal(srcD2.amount, 0, '原单全部批次转走后金额归零')
  assert.equal(freeD.amount, 13600, '空台新单承接 2 杯 = 13600 分')
  assert.equal(freeD.tableId, free.id)
  // 3) 0.9.2 #5 + 0.9.9 P0-7：已收部分款/全款的批次转单会搬迁实收款与提成，普通店员必须被拦截，店主/有退款权人员同步迁移流水且无残留超收
  const src2 = await seat()
  const b3 = await place(src2.id, 2)
  ok(await post(jie, '/bar/pay/pay', { orderId: src2.id, method: CASH, amount: 10000, requestId: rid() }), '先收 10000 分')
  assert.notEqual((await post(jie, '/bar/order/transfer-batch', { batchId: b3, targetOrderId: dst.id })).code, 0, '无退款权员工不得带钱转单')
  ok(await post(A, '/bar/order/transfer-batch', { batchId: b3, targetOrderId: dst.id }), '店主部分已付批次同步带钱转单')
  const src2After = ok(await get(jie, '/bar/pay/info', { orderId: src2.id }), '查原单应付')
  const dstAfter = ok(await get(jie, '/bar/pay/info', { orderId: dst.id }), '查目标单应付')
  assert.equal(src2After.payable, 0)
  assert.equal(src2After.paid, 0, '原单已收款同步转走，无残留超收')
  assert.equal(dstAfter.paid, 10000, '目标单承接 10000 分已收款')
})

test('Opus 5.5 P0-1 & P1-2：包厢撤主单后低消继承给拼台子单不丢；开台例送轮次禁止单笔转单', async () => {
  // 1) 包厢低消 30000：开主单 → 开拼台子单（低消 0） → 撤主单 → 子单点 1 杯 6800，必须补齐 23200 低消差额
  const vipT = table()
  const main = ok(await post(jie, '/bar/order/open', { tableId: vipT.id, guests: 4, minSpend: 30000 }), '开包厢带低消')
  const sub = ok(await post(jie, '/bar/order/sub-open', { id: main }), '开拼台子单')
  ok(await post(jie, '/bar/order/cancel', { id: main }), '撤掉空主单')
  await place(sub, 1)
  const subInfo = ok(await get(jie, '/bar/pay/info', { orderId: sub }), '查子单应付')
  assert.equal(subInfo.minDiff, 23200, '主单低消已继承给拼台子单，不可借撤主单逃低消')
  assert.equal(subInfo.payable, 30000, '子单应付 = 6800 + 23200 = 30000')

  // 2) 开启开台例送后，开台自动挂例送轮次，禁止把该例送轮次转单到他桌
  ok(await post(A, '/bar/open-gift/save', { enabled: true, productId: p.gt, quantity: 1, areaIds: [] }), '开启开台例送')
  const gSeat = await seat()
  const gDetail = ok(await get(jie, '/bar/order/get', { id: gSeat.id }), '查开台例送批次')
  assert.ok(gDetail.batches && gDetail.batches.length >= 1, '已生成例送轮次')
  const giftBatchId = gDetail.batches[0].id
  const dstSeat = await seat()
  const trGiftRes = await post(jie, '/bar/order/transfer-batch', { batchId: giftBatchId, targetOrderId: dstSeat.id })
  assert.equal(trGiftRes.code, 1100004044, '开台例送轮次严禁单笔转单')
  ok(await post(A, '/bar/open-gift/save', { enabled: false, productId: p.gt, quantity: 1, areaIds: [] }), '恢复关闭例送')
})
