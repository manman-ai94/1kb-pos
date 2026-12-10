// 结账的测试。重点是钱：应收怎么算、分几次收、不能收多、不能收重、收齐才关单。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, payGroupon, wipe } from './lib.mjs'

let ctx, A, B, C, staff
const t = {}
const p = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const post = (who, path, body) => call('POST', path, { ...who, body })
const info = async (who, orderId) => ok(await call('GET', '/bar/pay/info', { ...who, query: { orderId } }), '取账')
// 开一张桌并点好酒，返回订单编号
const orderWith = async (tableId, items) => {
  const id = ok(await post(staff, '/bar/order/open', { tableId, guests: 2 }), '开台')
  ok(await post(staff, '/bar/order/place', { orderId: id, items }), '点单')
  return id
}
// 整改 D 起手动折扣只管打折、减免，抹零单独走 /bar/pay/wipe（见 lib.mjs 的 wipe）
const discount = (who, orderId, discountRate = 100, reduceAmount = 0) => post(who, '/bar/pay/discount', { orderId, discountRate, reduceAmount })
const pay = (who, orderId, method, amount) => post(who, '/bar/pay/pay', { orderId, method, amount })
const CASH = 3, GROUPON = 4, WECHAT = 1, ALIPAY = 2
// 已收必须等于所有"已收"的收款之和；还差 = 应收 − 已收；优惠 = 合计 − 应收 − 团购优惠（整改 C：代金券抵掉的 − 售价单独算，没有就当 0）
const checkBooks = (i) => {
  assert.equal(i.paid, i.payments.filter((x) => x.status === 1).reduce((s, x) => s + x.amount, 0), '已收应该等于每一笔已收的钱之和')
  assert.equal(i.remaining, i.payable - i.paid)
  assert.equal(i.discount, i.total - i.payable - (i.grouponOff || 0))
  assert.ok(i.paid <= i.payable, '不应该收得比应收多')
}

before(async () => {
  ctx = await createShops(['A', 'B', 'C'], '结账测试')
  ;({ A, B, C } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 12, seats: 4 }), '建桌台')
  ids.forEach((id, i) => (t['a' + (i + 1)] = id))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  const mk = async (name, price) => ok(await post(A, '/bar/product/create', { categoryId: cat, name, price }), '建商品')
  p.gt = await mk('金汤力', 6800)
  p.old = await mk('古典', 7800)
  p.odd = await mk('零头酒', 6850)
  const areaB = ok(await post(B, '/bar/area/create', { name: '大厅' }), 'B 店建区域')
  t.b1 = ok(await post(B, '/bar/table/create', { areaId: areaB, no: 'A1', seats: 2 }), 'B 店建桌台')
  // C 店只用来对收款码选支付宝之后交班单、工作台上的数
  const areaC = ok(await post(C, '/bar/area/create', { name: '大厅' }), 'C 店建区域')
  t.c1 = ok(await post(C, '/bar/table/create', { areaId: areaC, no: 'A1', seats: 2 }), 'C 店建桌台')
  const catC = ok(await post(C, '/bar/category/create', { name: '招牌' }), 'C 店建分类')
  p.cgt = ok(await post(C, '/bar/product/create', { categoryId: catC, name: '金汤力', price: 6800 }), 'C 店建商品')
  // 这个文件测的是算钱和收钱，所以给店员一个什么都能优惠的岗位；谁能优惠到几折在 bar-staff.test.mjs 里测
  staff = await addStaff(A, '小周', { discountFloor: 10 })
})
after(async () => { await ctx.cleanup() })

test('不打折：应收等于合计', async () => {
  const id = await orderWith(t.a1, [{ productId: p.gt, quantity: 2 }, { productId: p.old, quantity: 1 }])
  const i = await info(staff, id)
  assert.equal(i.total, 21400)
  assert.equal(i.payable, 21400)
  assert.equal(i.remaining, 21400)
  assert.equal(i.fakePay, true)
  checkBooks(i)
  t.keep = id
})

test('打折、减免、抹零算得对，四舍五入到分', async () => {
  const id = await orderWith(t.a2, [{ productId: p.odd, quantity: 1 }])
  ok(await discount(staff, id, 90), '9 折')
  assert.equal((await info(staff, id)).payable, 6165)
  ok(await discount(staff, id, 85), '8.5 折')
  assert.equal((await info(staff, id)).payable, 5823, '6850 的 8.5 折是 5822.5 分，四舍五入成 5823')
  ok(await wipe(staff, id, true), '8.5 折再抹零')
  assert.equal((await info(staff, id)).payable, 5800)
  ok(await discount(staff, id, 85, 300), '8.5 折减 3 元（抹零还开着）')
  const i = await info(staff, id)
  assert.equal(i.payable, 5500, '5823 减 300 是 5523，抹零成 5500')
  assert.equal(i.discount, 1350)
  checkBooks(i)
  ok(await discount(staff, id, 100, 0), '取消折扣和减免')
  assert.equal((await info(staff, id)).payable, 6800, '抹零不跟着手动折扣走，还开着')
  ok(await wipe(staff, id, false), '取消抹零')
  assert.equal((await info(staff, id)).payable, 6850)
  t.calc = id
})

test('优惠填得不对的都被拒绝', async () => {
  for (const [rate, reduce] of [[9, 0], [101, 0], [0, 0], [-90, 0], [88.5, 0], [100, -1], [100, 6851], [50, 3426], [100, 1.5]]) {
    fail(await discount(staff, t.calc, rate, reduce), `这样的优惠不应该被接受：${rate} 折扣、减 ${reduce}`)
  }
  fail(await post(staff, '/bar/pay/discount', { orderId: t.calc, discountRate: 90 }), '少填的也不应该被接受')
  assert.equal((await info(staff, t.calc)).payable, 6850, '失败的操作不应该改到账')
})

test('分几次收：现金、团购券各收一部分，收齐自动结清；桌子还占着，清台才空出来', async () => {
  const id = t.keep
  ok(await discount(staff, id, 100, 1400), '减 14 元，应收 200 元')
  ok(await pay(staff, id, CASH, 8000), '收现金 80')
  let i = await info(staff, id)
  assert.equal(i.paid, 8000)
  assert.equal(i.remaining, 12000)
  assert.equal(i.status, 0)
  checkBooks(i)
  // 整改 C 起团购券不走收款接口，要点"团购券"（/bar/pay/groupon，2026-12-01 之前叫"团购核销"）记；没建团购项目的券记"手填"
  assert.equal((await pay(A, id, GROUPON, 5000)).code, 1100030020, '收款接口不再收团购券')
  ok(await payGroupon(A, { orderId: id, type: 3, platform: 1, count: 1, amount: 5000 }), '团购券手填美团 1 张 50')
  fail(await pay(staff, id, CASH, 7001), '不应该能收得比还差的多')
  for (const amount of [0, -100, 10.5, null]) fail(await pay(staff, id, CASH, amount), `这样的金额不应该能收：${amount}`)
  for (const method of [0, 5, 99, null]) fail(await pay(staff, id, method, 100), `没有这种收款方式：${method}`)
  ok(await pay(staff, id, CASH, 7000), '收完剩下的 70')
  i = await info(staff, id)
  assert.equal(i.status, 1, '收齐了应该自动关单')
  assert.equal(i.paid, 20000)
  assert.equal(i.payable, 20000)
  assert.equal(i.remaining, 0)
  assert.equal(i.payments.length, 3)
  assert.deepEqual(i.payments.map((x) => x.receivedByName), ['小周', '自动测试', '小周'], '每一笔都要记着是谁收的')
  checkBooks(i)
  // 结清了不等于空桌：单子还挂在这张桌上（已结清），点"清台"才空
  const row = ok(await call('GET', '/bar/order/open-list', staff), '取桌台上的单').find((o) => o.id === id)
  assert.ok(row, '结清了还在桌台上')
  assert.deepEqual([row.status, row.onTable, row.settled, row.unpaid], [1, true, true, 0])
  fail(await post(staff, '/bar/order/open', { tableId: t.a1, guests: 1 }), '没清台，同一张桌不应该能直接开台')
  ok(await post(staff, '/bar/order/clear', { orderId: id }), '清台')
  assert.ok(!ok(await call('GET', '/bar/order/open-list', staff), '取桌台上的单').some((o) => o.id === id), '清了台就不在桌台上了')
  ok(await post(staff, '/bar/order/cancel', { id: ok(await post(staff, '/bar/order/open', { tableId: t.a1, guests: 1 }), '同一张桌再开台') }), '桌子空出来了')
})

test('结清之后什么都不能再动：点单、收款、改优惠、换桌', async () => {
  const id = t.keep
  // 已经清了台的单不占桌了，点不了；还占着桌的已结清的单再点会在这张桌接一张新单（在 bar-clear.test.mjs 里测）
  fail(await post(staff, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 1 }] }), '已经清了台的单不应该还能点酒')
  fail(await pay(staff, id, CASH, 100), '结清的单不应该还能收款')
  fail(await discount(staff, id, 90), '结清的单不应该还能改优惠')
  fail(await post(staff, '/bar/order/move', { orderId: id, tableId: t.a3 }), '结清的单不应该还能换桌')
  fail(await post(staff, '/bar/pay/settle', { orderId: id }), '结清的单不应该能再结一次')
  const i = await info(staff, id)
  assert.equal(i.paid, 20000)
  assert.equal(i.payable, 20000, '结清后的应收以结清那一刻为准')
})

test('收过钱之后优惠不能再改，但还能加单，还差的跟着涨', async () => {
  const id = await orderWith(t.a3, [{ productId: p.gt, quantity: 1 }])
  ok(await discount(staff, id, 90), '9 折')
  ok(await pay(staff, id, CASH, 1000), '先收 10')
  fail(await discount(staff, id, 80), '收过钱之后不应该还能改折扣')
  fail(await discount(staff, id, 100), '收过钱之后也不应该能取消折扣')
  ok(await post(staff, '/bar/order/place', { orderId: id, items: [{ productId: p.old, quantity: 1 }] }), '加单')
  const i = await info(staff, id)
  assert.equal(i.total, 14600)
  assert.equal(i.payable, 13140, '加的酒也按原来的 9 折算')
  assert.equal(i.remaining, 12140)
  checkBooks(i)
  t.partial = id
})

test('扫码收款：先是等待支付，客人付了才算；等的时候不能再收别的；可以取消', async () => {
  const id = await orderWith(t.a4, [{ productId: p.gt, quantity: 1 }])
  const pid = ok(await pay(staff, id, WECHAT, 6800), '出收款码')
  let i = await info(staff, id)
  assert.equal(i.paid, 0, '客人还没付，不应该算收到')
  assert.equal(i.payments[0].status, 0)
  fail(await pay(staff, id, CASH, 100), '有一笔在等支付时不应该能再收别的')
  fail(await pay(staff, id, ALIPAY, 100), '有一笔在等支付时不应该能再出一个码')
  fail(await discount(staff, id, 90), '有一笔在等支付时不应该能改优惠')
  fail(await post(staff, '/bar/pay/settle', { orderId: id }), '钱没到不应该能结清')
  ok(await post(staff, '/bar/pay/cancel-pending', { id: pid }), '取消这一笔')
  fail(await post(staff, '/bar/pay/cancel-pending', { id: pid }), '取消过的不应该能再取消')
  fail(await post(staff, '/bar/pay/fake-confirm', { id: pid }), '取消过的不应该还能到账')
  assert.equal((await info(staff, id)).status, 0)
  const pid2 = ok(await pay(staff, id, WECHAT, 6800), '再出一个码')
  ok(await post(staff, '/bar/pay/fake-confirm', { id: pid2, method: ALIPAY }), '模拟客人用支付宝付了')
  i = await info(staff, id)
  assert.equal(i.status, 1)
  assert.equal(i.paid, 6800)
  assert.equal(i.payments.find((x) => x.id === pid2).method, ALIPAY)
  assert.equal(i.payments.find((x) => x.id === pid).status, 2)
  checkBooks(i)
  fail(await post(staff, '/bar/pay/fake-confirm', { id: pid2 }), '到过账的不应该能再到一次')
})

test('收款码选支付宝：客人付了记成支付宝，交班单、老板工作台上支付宝那一项有数', async () => {
  const id = ok(await post(C, '/bar/order/open', { tableId: t.c1, guests: 2 }), '开台')
  ok(await post(C, '/bar/order/place', { orderId: id, items: [{ productId: p.cgt, quantity: 1 }] }), '点单')
  const pid = ok(await pay(C, id, ALIPAY, 6800), '收款码那一屏选了支付宝，出码')
  ok(await post(C, '/bar/pay/fake-confirm', { id: pid, method: ALIPAY }), '模拟客人用支付宝付了')
  const i = await info(C, id)
  assert.deepEqual([i.status, i.paid, i.payments[0].method, i.payments[0].status], [1, 6800, ALIPAY, 1])
  const shift = ok(await call('GET', '/bar/shift/current', C), '取本班')
  assert.ok(shift && shift.report, '有进行中的班，店主看得到交班单')
  assert.deepEqual([shift.report.alipay, shift.report.wechat, shift.report.received], [6800, 0, 6800], '交班单上记成支付宝')
  const boss = ok(await call('GET', '/bar/work/boss', C), '老板工作台')
  const method = (m) => (boss.methods.find((x) => x.method === m) || { amount: 0 }).amount
  assert.deepEqual([method(ALIPAY), method(WECHAT), boss.today], [6800, 0, 6800], '老板工作台上记成支付宝')
})

test('两个人同时收同一笔钱，只有一个成功，不会收重', async () => {
  const id = await orderWith(t.a5, [{ productId: p.old, quantity: 2 }])
  const results = await Promise.all(Array.from({ length: 6 }, (_, k) => pay(k % 2 ? staff : A, id, CASH, 15600)))
  assert.equal(results.filter((r) => r.code === 0).length, 1, '同时收全款应该恰好成功一个')
  const i = await info(staff, id)
  assert.equal(i.paid, 15600)
  assert.equal(i.status, 1)
  checkBooks(i)
  // 同一笔扫码，两个人同时点"已付"
  const id2 = await orderWith(t.a6, [{ productId: p.gt, quantity: 1 }])
  const pid = ok(await pay(staff, id2, WECHAT, 6800), '出收款码')
  const confirms = await Promise.all(Array.from({ length: 5 }, () => post(staff, '/bar/pay/fake-confirm', { id: pid })))
  assert.equal(confirms.filter((r) => r.code === 0).length, 1, '同一笔钱只能到账一次')
  const j = await info(staff, id2)
  assert.equal(j.paid, 6800)
  checkBooks(j)
})

test('很多人同时各收一小笔，加起来刚好不超过应收', async () => {
  const id = await orderWith(t.a7, [{ productId: p.gt, quantity: 1 }])
  const results = await Promise.all(Array.from({ length: 12 }, () => pay(staff, id, CASH, 1000)))
  assert.equal(results.filter((r) => r.code === 0).length, 6, '68 元每次收 10 元，只能成功 6 次')
  const i = await info(staff, id)
  assert.equal(i.paid, 6000)
  assert.equal(i.remaining, 800)
  checkBooks(i)
})

test('应收是 0 的单可以直接结清；还差钱的不行', async () => {
  const id = await orderWith(t.a8, [{ productId: p.gt, quantity: 1 }])
  fail(await post(staff, '/bar/pay/settle', { orderId: id }), '还差钱不应该能结清')
  ok(await discount(staff, id, 100, 6800), '全免')
  fail(await pay(staff, id, CASH, 100), '没有要收的钱时不应该能收款')
  ok(await post(staff, '/bar/pay/settle', { orderId: id }), '结清')
  const i = await info(staff, id)
  assert.equal(i.status, 1)
  assert.equal(i.payable, 0)
  assert.equal(i.discount, 6800)
})

test('打过折或收过钱的单不能并到别的单上', async () => {
  const clean = await orderWith(t.a9, [{ productId: p.gt, quantity: 1 }])
  const discounted = await orderWith(t.a10, [{ productId: p.gt, quantity: 1 }])
  ok(await discount(staff, discounted, 90), '9 折')
  fail(await post(staff, '/bar/order/merge', { fromId: discounted, toId: clean }), '打过折的单不应该能并走')
  fail(await post(staff, '/bar/order/merge', { fromId: t.partial, toId: clean }), '收过钱的单不应该能并走')
  ok(await post(staff, '/bar/order/merge', { fromId: clean, toId: t.partial }), '干净的单可以并到收过钱的单上')
  const i = await info(staff, t.partial)
  assert.equal(i.total, 14600 + 6800)
  assert.equal(i.paid, 1000)
  checkBooks(i)
})

test('B 店碰不到 A 店的账：看不到、改不了优惠、收不了钱、点不了到账', async () => {
  const id = await orderWith(t.a11, [{ productId: p.gt, quantity: 1 }])
  const pid = ok(await pay(staff, id, WECHAT, 6800), 'A 店出收款码')
  const seen = await call('GET', '/bar/pay/info', { ...B, query: { orderId: id } })
  assert.ok(!(seen.code === 0 && seen.data), 'B 店不应该看到 A 店的账')
  for (const [path, body] of [
    ['/bar/pay/discount', { orderId: id, discountRate: 10, reduceAmount: 0, wipeZero: false }],
    ['/bar/pay/pay', { orderId: id, method: CASH, amount: 100 }],
    ['/bar/pay/fake-confirm', { id: pid }],
    ['/bar/pay/cancel-pending', { id: pid }],
    ['/bar/pay/settle', { orderId: id }]
  ]) fail(await post(B, path, body), `B 店不应该能这样做：${path}`)
  const i = await info(staff, id)
  assert.equal(i.paid, 0)
  assert.equal(i.payable, 6800)
  assert.equal(i.payments[0].status, 0, 'A 店那笔等待支付的不应该被 B 店动到')
})
