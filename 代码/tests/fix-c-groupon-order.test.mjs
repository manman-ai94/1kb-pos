// 整改 C2：单上的团购套餐。点套餐（固定、任选、规格）、退套餐、并台、出品、打折和预设优惠不碰套餐、反结账后重算。
// 重点：单上一行套餐带钱（团购价 × 份数）、下面几行杯不带钱只管出品；管钱的只看单点和套餐那一行，管活的只看单点和杯；
// 每一步都核对：应收 = 合计 − 打折 − 减免 − 抹零 − 团购优惠，groupon_amount = 没退的套餐行金额之和。
// 要等团购项目（C1）、收团购券和应收的新算法（C3）做好才跑得通：④ 的"收了券的先退券"、⑥ 的应收、⑦ 的"只收了套餐券照样能用优惠"、
// ⑩ 的反结账都要 C3。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, addGroupon, payGroupon, setModules, sql, rid, wipe } from './lib.mjs'

// 错误码（后端 ErrorCodeConstants）
const PRODUCT_NOT_EXISTS = 1100001000
const PRODUCT_NOT_ON_SALE = 1100004005
const PAY_DISCOUNT_LOCKED = 1100005000
const PAY_DISCOUNT_INVALID = 1100005001
const PERM_DENIED = 1100007000
const PERM_DISCOUNT_FLOOR = 1100007001
const PROMO_NOT_QUALIFIED = 1100015006
const REQUEST_ID_REUSED = 1100017001
const GROUPON_NOT_EXISTS = 1100030000
const GROUPON_DISABLED = 1100030004
const GROUPON_PRODUCT_GONE = 1100030005
const GROUPON_PICK_INVALID = 1100030006
const GROUPON_SPEC_GONE = 1100030008
const GROUPON_ITEM_LOCKED = 1100030010
const GROUPON_NO_GIFT = 1100030011
const GROUPON_VOID_RECORDED = 1100030012
const GROUPON_NO_DISCOUNT = 1100030013
const MEITUAN = 1
const DOUYIN = 2
const SET = 1
const VOUCHER = 2
// 订单明细的三种
const NORMAL = 0
const SET_ROW = 1
const IN_SET = 2

let ctx, A, zhou, jie, nine
const p = {} // 酒
const c = {} // 分类
const g = {} // 团购项目
const tables = [] // 桌台，一个测试用几张拿几张
const bodies = {} // 建酒的参数（改规格时整条覆盖要用）

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const sum = (list) => list.reduce((s, x) => s + x, 0)
const table = () => { const id = tables.shift(); assert.ok(id, '桌台不够用了'); return id }
const open = async (who = A) => ok(await post(who, '/bar/order/open', { tableId: table(), guests: 2 }), '开台')
const place = (who, orderId, items, extra = {}) => post(who, '/bar/order/place', { orderId, items, ...extra })
const placeOk = async (who, orderId, items, what = '点单') => ok(await place(who, orderId, items), what)
const detail = async (orderId) => ok(await get(A, '/bar/order/get', { id: orderId }), '取订单')
const info = async (orderId) => ok(await get(A, '/bar/pay/info', { orderId }), '取这张单的账')
const items = (d) => d.batches.flatMap((b) => b.items)
const setRows = (d) => items(d).filter((i) => i.kind === SET_ROW)
const cupsOf = (d, row) => items(d).filter((i) => i.kind === IN_SET && i.parentId === row.id)
const voidItem = (who, itemId, quantity, reason = '客人不要了') => post(who, '/bar/order/void-item', { itemId, quantity, reason, requestId: rid() })
const giftItem = (who, itemId, quantity, reason = '老客') => post(who, '/bar/order/gift-item', { itemId, quantity, reason, requestId: rid() })
// 整改 D：/discount 只管打折、减免，抹零单独走 /wipe（lib.mjs 的 wipe）
const discount = (who, orderId, discountRate = 100, reduceAmount = 0) => post(who, '/bar/pay/discount', { orderId, discountRate, reduceAmount })
const soldOut = async (productId, yes) => ok(await post(A, '/bar/product/sold-out', { id: productId, soldOut: yes }), yes ? '沽清' : '恢复在售')
// 直接查本机库里这张单的套餐部分（不经过接口，免得接口算错了也看不出来）
const grouponAmountInDb = (orderId) => Number(sql(`select groupon_amount from bar_order where id = ${Number(orderId)} and tenant_id = ${Number(A.tenantId)}`)[0])

// ⑨ 每一步都核对：每一行的钱、每一轮的钱和份数、合计、套餐部分、应收
const check = async (orderId) => {
  const d = await detail(orderId)
  const all = items(d)
  for (const i of all) {
    if (i.kind === IN_SET) {
      const parent = all.find((x) => x.id === i.parentId)
      assert.ok(parent && parent.kind === SET_ROW, `${i.productName} 要挂在一行套餐下面`)
      assert.deepEqual([i.unitPrice, i.amount, i.giftQuantity], [0, 0, 0], `套餐里的 ${i.productName} 不带钱、不送`)
      assert.equal(i.quantity, i.setQty * parent.quantity, `套餐里的 ${i.productName}：份数 = 每份几杯 × 点了几份`)
      assert.equal(i.voidQuantity, i.setQty * parent.voidQuantity, `套餐里的 ${i.productName}：跟着套餐退`)
    } else {
      assert.equal(i.amount, i.unitPrice * (i.quantity - i.voidQuantity - i.giftQuantity), `${i.productName} 的金额 = 单价 × 要收钱的份数`)
    }
    if (i.kind === SET_ROW) {
      assert.deepEqual([i.productId, i.giftQuantity, i.setQty ?? null, i.parentId ?? null], [0, 0, null, null], `套餐那一行 ${i.productName}`)
      assert.equal(typeof i.couponCount, 'number', '套餐那一行回已收几张券')
    }
  }
  for (const b of d.batches) {
    assert.equal(b.amount, sum(b.items.filter((i) => i.kind !== IN_SET).map((i) => i.amount)), `第 ${b.batchNo} 轮的金额 = 单点和套餐那几行之和`)
    assert.equal(b.itemCount, sum(b.items.filter((i) => i.kind !== SET_ROW).map((i) => i.quantity - i.voidQuantity)), `第 ${b.batchNo} 轮的份数 = 单点和杯（没退的）`)
  }
  assert.equal(d.amount, sum(all.filter((i) => i.kind !== IN_SET).map((i) => i.amount)), '合计 = 单点和套餐那几行的金额之和')
  const setPart = sum(all.filter((i) => i.kind === SET_ROW).map((i) => i.amount))
  assert.equal(grouponAmountInDb(orderId), setPart, 'groupon_amount = 没退的套餐行金额之和')
  const i = await info(orderId)
  assert.equal(i.total, d.amount)
  assert.equal(i.grouponAmount, setPart, '结账页的套餐部分')
  assert.equal(i.payable, i.total - i.discount - (i.grouponOff ?? 0), '应收 = 合计 − 打折 − 减免 − 抹零 − 团购优惠')
  return { d, i }
}

before(async () => {
  ctx = await createShops(['A'], '单上的套餐测试')
  ;({ A } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables.push(...ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 40, seats: 4 }), '建桌台'))
  c.sign = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  c.snack = ok(await post(A, '/bar/category/create', { name: '小食' }), '建分类')
  const product = async (key, body) => { bodies[key] = body; p[key] = ok(await post(A, '/bar/product/create', body), '建' + body.name) }
  await product('gt', { categoryId: c.sign, name: '金汤力', price: 6800, picUrl: '/demo/gt.jpg', specs: [{ name: '冰量', options: [{ name: '正常冰' }, { name: '少冰' }] }, { name: '基酒', options: [{ name: '哥顿', priceDelta: 0 }, { name: '添加利', priceDelta: 1000 }] }] })
  await product('mojito', { categoryId: c.sign, name: '莫吉托', price: 6200 })
  await product('old', { categoryId: c.sign, name: '古典', price: 7800 })
  await product('negroni', { categoryId: c.sign, name: '尼格罗尼', price: 7800 })
  await product('odd', { categoryId: c.sign, name: '零头酒', price: 6850 })
  // 酒单上用规格分"整瓶""单杯"，第一个选项加价：点单品不选规格按第一个（整瓶），套餐里没指定的按第一个不加价的（单杯）
  await product('mac', { categoryId: c.sign, name: '麦卡伦 12 年', price: 8800, specs: [{ name: '规格', options: [{ name: '整瓶', priceDelta: 90000 }, { name: '单杯', priceDelta: 0 }] }] })
  await product('nuts', { categoryId: c.snack, name: '盐烤坚果', price: 3200 })
  // 每个选项都加价：套餐里按第一个
  await product('beer', { categoryId: c.snack, name: '精酿', price: 3800, specs: [{ name: '份量', options: [{ name: '一扎', priceDelta: 2000 }, { name: '一桶', priceDelta: 9000 }] }] })

  g.duo = await addGroupon(A, { platform: MEITUAN, type: SET, name: '双人特调', price: 9900, contents: [{ qty: 1, productIds: [p.gt] }, { qty: 1, productIds: [p.mojito] }, { qty: 1, productIds: [p.nuts] }] })
  g.pick = await addGroupon(A, { platform: DOUYIN, type: SET, name: '微醺两杯', price: 10800, contents: [{ qty: 2, productIds: [p.old, p.negroni, p.mojito] }] })
  g.mix = await addGroupon(A, { platform: MEITUAN, type: SET, name: '混搭', price: 15800, contents: [{ qty: 1, productIds: [p.mojito] }, { qty: 1, productIds: [p.mojito, p.old] }] })
  g.whisky = await addGroupon(A, {
    platform: DOUYIN, type: SET, name: '威士忌之夜', price: 98800,
    contents: [{ qty: 1, productIds: [p.mac], specs: [{ group: '规格', option: '整瓶' }] }, { qty: 1, productIds: [p.mac] }, { qty: 1, productIds: [p.beer] }]
  })
  g.odd = await addGroupon(A, { platform: MEITUAN, type: SET, name: '零头套餐', price: 9950, contents: [{ qty: 1, productIds: [p.gt] }] })
  g.voucher = await addGroupon(A, { platform: MEITUAN, type: VOUCHER, name: '58 代 100', price: 5800, face: 10000 })

  zhou = await addStaff(A, '小周', { canVoid: true, canGift: true, discountFloor: 10 })
  jie = await addStaff(A, '阿杰', {})
  nine = await addStaff(A, '小林', { discountFloor: 90 })
})
after(async () => { await ctx.cleanup() })

test('① 点 2 份固定套餐：一行套餐带钱、下面三行杯不带钱；这一轮几份是杯数；合计、套餐部分对；下单就算出品', async () => {
  const id = await open(jie)
  const batchId = await placeOk(jie, id, [{ grouponId: g.duo, quantity: 2 }], '点 2 份双人特调')
  const { d, i } = await check(id)
  assert.equal(d.batches.length, 1)
  const [row] = setRows(d)
  assert.deepEqual(
    [row.productName, row.grouponId, row.grouponPlatform, row.unitPrice, row.quantity, row.amount, row.specText, row.couponCount, row.picUrl ?? null],
    ['双人特调', g.duo, MEITUAN, 9900, 2, 19800, '金汤力 · 莫吉托 · 盐烤坚果', 0, null],
    '套餐那一行：单价是团购价、金额 = 团购价 × 2，抄下名字和平台，规格那一栏是内容摘要')
  const cups = cupsOf(d, row)
  assert.deepEqual(cups.map((x) => [x.productId, x.productName, x.quantity, x.setQty, x.specText]),
    [[p.gt, '金汤力', 2, 1, '正常冰 · 哥顿'], [p.mojito, '莫吉托', 2, 1, ''], [p.nuts, '盐烤坚果', 2, 1, '']],
    '下面三行杯：真的酒款、份数 = 每份几杯 × 2、规格按默认的')
  assert.equal(cups[0].picUrl, '/demo/gt.jpg', '杯的图片照抄')
  assert.deepEqual([d.batches[0].itemCount, d.batches[0].amount, d.itemCount, d.amount], [6, 19800, 6, 19800], '这一轮几份是 6 杯，钱是 198')
  assert.deepEqual([i.total, i.payable, i.grouponAmount, i.remaining], [19800, 19800, 19800, 19800])
  // 2026-12-09 起下单就算出品（交给吧台，凭小票做），不进待出品
  assert.equal(d.batches[0].made, true, '下单就记成已出品')
  assert.ok(!ok(await get(jie, '/bar/order/pending-batches'), '待出品').some((b) => b.id === batchId), '不进待出品')
  assert.deepEqual(d.batches[0].items.filter((x) => x.kind !== SET_ROW).map((x) => [x.productName, x.quantity, x.kind]),
    [['金汤力', 2, IN_SET], ['莫吉托', 2, IN_SET], ['盐烤坚果', 2, IN_SET]], '吧台要做的是那几杯')
  const open2 = ok(await get(jie, '/bar/order/open-list'), '桌台').find((o) => o.id === id)
  assert.deepEqual([open2.amount, open2.itemCount, open2.unpaid], [19800, 6, 19800])
})

test('① 单点和套餐在同一轮：按点的先后排，钱和份数各算各的；同一个操作编号只下一次', async () => {
  const id = await open(jie)
  const body = [{ productId: p.old, quantity: 1 }, { grouponId: g.duo, quantity: 1 }, { productId: p.mojito, quantity: 2 }]
  const requestId = rid()
  const batchId = ok(await place(jie, id, body, { requestId }), '点单')
  assert.equal(ok(await place(jie, id, body, { requestId }), '同一个编号再点一次'), batchId, '重试原样回上次那一轮')
  failWith(await place(jie, id, [{ productId: p.old, quantity: 1 }, { grouponId: g.duo, quantity: 2 }, { productId: p.mojito, quantity: 2 }], { requestId }),
    REQUEST_ID_REUSED, '同一个编号换了套餐份数')
  const { d } = await check(id)
  assert.equal(d.batches.length, 1, '只下了一轮')
  assert.deepEqual(items(d).map((x) => [x.kind, x.productName, x.quantity]),
    [[NORMAL, '古典', 1], [SET_ROW, '双人特调', 1], [IN_SET, '金汤力', 1], [IN_SET, '莫吉托', 1], [IN_SET, '盐烤坚果', 1], [NORMAL, '莫吉托', 2]],
    '按点的先后排：套餐那一行紧跟着它的杯')
  assert.deepEqual([d.amount, d.itemCount, grouponAmountInDb(id)], [7800 + 9900 + 12400, 1 + 3 + 2, 9900])
})

test('② 任选：挑够了能点；挑不够、挑多了、挑了组外的、挑了沽清的被拒；固定的酒沽清了整份点不了；同一款在两组里合成一行杯', async () => {
  const id = await open(jie)
  const pick = (picks, quantity = 1) => place(jie, id, [{ grouponId: g.pick, quantity, picks }])
  failWith(await pick([]), GROUPON_PICK_INVALID, '一杯都没挑')
  failWith(await pick([{ line: 0, productId: p.old, quantity: 1 }]), GROUPON_PICK_INVALID, '任选还差 1 杯')
  failWith(await pick([{ line: 0, productId: p.old, quantity: 3 }]), GROUPON_PICK_INVALID, '挑多了')
  failWith(await pick([{ line: 0, productId: p.gt, quantity: 2 }]), GROUPON_PICK_INVALID, '金汤力不在这一组里')
  failWith(await pick([{ line: 1, productId: p.old, quantity: 2 }]), GROUPON_PICK_INVALID, '没有第 2 组')
  failWith(await place(jie, id, [{ grouponId: g.duo, quantity: 1, picks: [{ line: 0, productId: p.gt, quantity: 1 }] }]), GROUPON_PICK_INVALID, '固定的组不用挑')
  const r = await pick([{ line: 0, productId: p.old, quantity: 1 }])
  assert.ok(r.msg.includes('还差 1 杯'), r.msg)

  await soldOut(p.negroni, true)
  failWith(await pick([{ line: 0, productId: p.old, quantity: 1 }, { line: 0, productId: p.negroni, quantity: 1 }]), PRODUCT_NOT_ON_SALE, '挑了沽清的')
  ok(await pick([{ line: 0, productId: p.old, quantity: 1 }, { line: 0, productId: p.mojito, quantity: 1 }]), '这一组别的酒沽清了，挑在售的照样能点')
  await soldOut(p.negroni, false)
  ok(await pick([{ line: 0, productId: p.old, quantity: 2 }], 2), '同一款挑两杯，点 2 份')

  await soldOut(p.nuts, true)
  failWith(await place(jie, id, [{ grouponId: g.duo, quantity: 1 }]), PRODUCT_NOT_ON_SALE, '固定的坚果沽清了，整份套餐点不了')
  await soldOut(p.nuts, false)

  const { d } = await check(id)
  const [first, second] = setRows(d)
  assert.deepEqual(cupsOf(d, first).map((x) => [x.productName, x.setQty, x.quantity]), [['古典', 1, 1], ['莫吉托', 1, 1]])
  assert.equal(first.specText, '古典 · 莫吉托', '摘要写的是挑中的')
  assert.deepEqual(cupsOf(d, second).map((x) => [x.productName, x.setQty, x.quantity]), [['古典', 2, 4]], '同一款挑两杯是一行，点 2 份就是 4 杯')
  assert.equal(second.specText, '古典 × 2')
  assert.deepEqual([second.amount, d.amount, d.itemCount], [21600, 10800 + 21600, 2 + 4])

  // 同一款酒在固定的组和任选的组里都有：合成一行杯，set_qty 相加
  ok(await place(jie, id, [{ grouponId: g.mix, quantity: 1, picks: [{ line: 1, productId: p.mojito, quantity: 1 }] }]), '混搭挑莫吉托')
  ok(await place(jie, id, [{ grouponId: g.mix, quantity: 1, picks: [{ line: 1, productId: p.old, quantity: 1 }] }]), '混搭挑古典')
  const after = (await check(id)).d
  const [, , mixMojito, mixOld] = setRows(after)
  assert.deepEqual(cupsOf(after, mixMojito).map((x) => [x.productName, x.setQty, x.quantity]), [['莫吉托', 2, 2]], '两组的莫吉托合成一行')
  assert.equal(mixMojito.specText, '莫吉托 × 2')
  assert.deepEqual(cupsOf(after, mixOld).map((x) => [x.productName, x.setQty]), [['莫吉托', 1], ['古典', 1]])
})

test('② 点不了的：代金券、停用的、不存在的、酒和套餐填在一起的、什么都没填的、套餐里的酒被删了的', async () => {
  const id = await open(jie)
  failWith(await place(jie, id, [{ grouponId: g.voucher, quantity: 1 }]), GROUPON_PICK_INVALID, '代金券在结账时用，不能点')
  failWith(await place(jie, id, [{ grouponId: 999999999, quantity: 1 }]), GROUPON_NOT_EXISTS, '不存在的团购项目')
  failWith(await place(jie, id, [{ grouponId: g.duo, productId: p.old, quantity: 1 }]), GROUPON_PICK_INVALID, '一样里酒和套餐只能填一个')
  failWith(await place(jie, id, [{ quantity: 1 }]), PRODUCT_NOT_EXISTS, '酒和套餐都没填')
  ok(await put(A, '/bar/groupon/update-enabled', { id: g.odd, enabled: false }), '停用零头套餐')
  failWith(await place(jie, id, [{ grouponId: g.odd, quantity: 1 }]), GROUPON_DISABLED, '停用的套餐点不了')
  ok(await put(A, '/bar/groupon/update-enabled', { id: g.odd, enabled: true }), '再启用')
  // 酒单上删酒会被拦（C1），这里直接在库里把坚果标成删掉，看点单时怎么说
  sql(`update bar_product set deleted = b'1' where id = ${Number(p.nuts)} and tenant_id = ${Number(A.tenantId)}`)
  try {
    const r = await place(jie, id, [{ grouponId: g.duo, quantity: 1 }])
    failWith(r, GROUPON_PRODUCT_GONE, '套餐里的坚果已经不在酒单上了')
    assert.ok(r.msg.includes('盐烤坚果'), r.msg)
  } finally {
    sql(`update bar_product set deleted = b'0' where id = ${Number(p.nuts)} and tenant_id = ${Number(A.tenantId)}`)
  }
  const d = await detail(id)
  assert.equal(d.batches.length, 0, '点不了的一轮都没下')
})

test('③ 规格：指定了"整瓶"的照它、加价不收；没指定的取第一个不加价的，都加价的取第一个；酒单上删了"整瓶"就点不了；前端传的价钱不认；改了团购价已经点的不变', async () => {
  const id = await open(jie)
  ok(await place(jie, id, [{ grouponId: g.whisky, quantity: 1, unitPrice: 1, price: 1, amount: 1 }]), '点威士忌之夜（乱传价钱）')
  ok(await place(jie, id, [{ productId: p.mac, quantity: 1 }]), '单点一杯麦卡伦，不选规格')
  const { d } = await check(id)
  const [row] = setRows(d)
  assert.deepEqual([row.unitPrice, row.amount], [98800, 98800], '只认团购价，整瓶的加价不收')
  assert.deepEqual(cupsOf(d, row).map((x) => [x.productName, x.specText, x.setQty, x.unitPrice]),
    [['麦卡伦 12 年', '整瓶', 1, 0], ['麦卡伦 12 年', '单杯', 1, 0], ['精酿', '一扎', 1, 0]],
    '指定的照它；没指定的取第一个不加价的（单杯）；都加价的取第一个（一扎）；同一款酒规格不同分两行')
  assert.equal(row.specText, '麦卡伦 12 年 整瓶 · 麦卡伦 12 年 · 精酿')
  const single = items(d).find((x) => x.kind === NORMAL)
  assert.deepEqual([single.specText, single.unitPrice], ['整瓶', 98800], '单点不选规格照旧按第一个，加价照收')

  // 酒单上把"整瓶"删了：点这个套餐报规格没有了
  ok(await put(A, '/bar/product/update', { id: p.mac, ...bodies.mac, specs: [{ name: '规格', options: [{ name: '单杯', priceDelta: 0 }] }] }), '删掉整瓶')
  try {
    const r = await place(jie, id, [{ grouponId: g.whisky, quantity: 1 }])
    failWith(r, GROUPON_SPEC_GONE, '整瓶没有了')
    assert.ok(r.msg.includes('整瓶') && r.msg.includes('麦卡伦 12 年'), r.msg)
  } finally {
    ok(await put(A, '/bar/product/update', { id: p.mac, ...bodies.mac }), '把整瓶加回来')
  }

  // 改了团购价：已经点的不变，再点的按新价
  const reprice = await addGroupon(A, { platform: DOUYIN, type: SET, name: '改价套餐', price: 8800, contents: [{ qty: 1, productIds: [p.old] }] })
  const o2 = await open(jie)
  ok(await place(jie, o2, [{ grouponId: reprice, quantity: 1 }]), '按 88 点')
  ok(await put(A, '/bar/groupon/update', { id: reprice, platform: DOUYIN, type: SET, name: '改价套餐', price: 6600, contents: [{ qty: 1, productIds: [p.old] }] }), '改成 66')
  ok(await place(jie, o2, [{ grouponId: reprice, quantity: 1 }]), '按 66 点')
  const { d: d2 } = await check(o2)
  assert.deepEqual(setRows(d2).map((x) => x.unitPrice), [8800, 6600], '已经点的照下单时抄下的价')
  assert.equal(grouponAmountInDb(o2), 15400)
})

test('④ 退套餐：整份退、下面的杯跟着退；退单记录记在套餐那一行，交班单、工作台对得上；单独退杯、送套餐、送杯被拒；收了券的先退券', async () => {
  const id = await open(jie)
  ok(await place(jie, id, [{ grouponId: g.duo, quantity: 2 }, { productId: p.old, quantity: 1 }]), '点 2 份双人特调和一杯古典')
  let { d } = await check(id)
  const [row] = setRows(d)
  const cups = cupsOf(d, row)
  const shiftBefore = ok(await get(A, '/bar/shift/current'), '交班单').report
  const bossBefore = ok(await get(A, '/bar/work/boss'), '工作台')

  failWith(await voidItem(jie, row.id, 1), PERM_DENIED, '没有退单权限的退不了套餐')
  failWith(await voidItem(zhou, cups[0].id, 1), GROUPON_ITEM_LOCKED, '套餐里的一杯不能单独退')
  failWith(await giftItem(zhou, row.id, 1), GROUPON_NO_GIFT, '套餐不能送')
  failWith(await giftItem(zhou, cups[1].id, 1), GROUPON_ITEM_LOCKED, '套餐里的一杯不能送')
  failWith(await voidItem(zhou, row.id, 3), 1100006001, '最多退 2 份')

  ok(await voidItem(zhou, row.id, 1), '退 1 份套餐')
  ;({ d } = await check(id))
  const after = setRows(d)[0]
  assert.deepEqual([after.quantity, after.voidQuantity, after.amount], [2, 1, 9900])
  assert.deepEqual(cupsOf(d, after).map((x) => [x.productName, x.quantity, x.voidQuantity]), [['金汤力', 2, 1], ['莫吉托', 2, 1], ['盐烤坚果', 2, 1]], '每杯少 1 × set_qty')
  assert.deepEqual([d.amount, d.itemCount, grouponAmountInDb(id)], [9900 + 7800, 3 + 1, 9900], '合计和套餐部分少一份团购价，这一轮少 3 杯')
  const payInfo = await info(id)
  const logs = payInfo.adjusts.filter((a) => a.type === 1)
  assert.deepEqual(logs.map((a) => [a.productName, a.quantity, a.amount]), [['双人特调', 1, 9900]], '退单记录一条，记在套餐那一行，按团购价')
  const shiftAfter = ok(await get(A, '/bar/shift/current'), '交班单').report
  const bossAfter = ok(await get(A, '/bar/work/boss'), '工作台')
  assert.deepEqual([shiftAfter.voidCount - shiftBefore.voidCount, shiftAfter.voidAmount - shiftBefore.voidAmount], [1, 9900], '交班单的退单份数和金额跟这条记录一样')
  assert.deepEqual([bossAfter.voidCount - bossBefore.voidCount, bossAfter.voidAmount - bossBefore.voidAmount], [1, 9900], '工作台的退单份数和金额跟这条记录一样')
  const dayLog = ok(await get(A, '/bar/order/day-log'), '今日订单的退单明细')
  assert.ok(dayLog.adjusts.some((a) => a.orderId === id && a.productName === '双人特调' && a.quantity === 1 && a.amount === 9900))

  // 收了券的那一份不能退；退券以后能退
  const paymentId = ok(await payGroupon(A, { orderId: id, type: SET, itemId: row.id, count: 1 }), '收这份套餐的券')
  ;({ d } = await check(id))
  assert.equal(setRows(d)[0].couponCount, 1, '套餐那一行回已收 1 张')
  failWith(await voidItem(zhou, row.id, 1), GROUPON_VOID_RECORDED, '收了券的先退券')
  ok(await post(A, '/bar/pay/refund', { paymentId, amount: 9900, reason: '收错了', requestId: rid() }), '退券')
  ;({ d } = await check(id))
  assert.equal(setRows(d)[0].couponCount, 0)
  const refundLine = ok(await get(A, '/bar/order/day-log'), '今日订单的退款明细').refunds.find((x) => x.orderId === id)
  assert.deepEqual([refundLine.method, refundLine.amount, refundLine.grouponType, refundLine.grouponPlatform, refundLine.grouponName],
    [4, 9900, SET, MEITUAN, '双人特调'], '退券那一行写是哪种券、哪个平台、哪个套餐')
  ok(await voidItem(zhou, row.id, 1), '退券以后能退')
  const { d: last, i } = await check(id)
  assert.deepEqual([setRows(last)[0].amount, last.amount, last.itemCount, grouponAmountInDb(id)], [0, 7800, 1, 0])
  assert.deepEqual([i.payable, i.remaining], [7800, 7800])
})

test('⑤ 开通出品统计：按杯数算，套餐那一行不算份数，退掉的不算', async () => {
  await setModules(ctx.root, A, ['output'])
  const board = async () => ok(await get(A, '/bar/output/board', { range: 'today' }), '出品统计')
  const of = (b, productId) => (b.products.find((x) => x.id === productId) || { quantity: 0 }).quantity
  const before = await board()
  const id = await open(jie)
  ok(await place(jie, id, [{ grouponId: g.duo, quantity: 2 }, { productId: p.gt, quantity: 1 }]), '2 份双人特调加一杯金汤力')
  let b = await board()
  assert.deepEqual([of(b, p.gt) - of(before, p.gt), of(b, p.mojito) - of(before, p.mojito), of(b, p.nuts) - of(before, p.nuts), b.quantity - before.quantity],
    [3, 2, 2, 7], '金汤力 2 杯（套餐里的）加 1 杯（单点的）；一共 7 份')
  assert.ok(!b.products.some((x) => x.id === 0 || x.name === '双人特调'), '套餐那一行不出现在出品里')
  const [row] = setRows(await detail(id))
  // 还没做就退：退单面板点成"未出品"（2026-12-09 起不点就默认出品后退、照算出品）
  ok(await post(zhou, '/bar/order/void-item', { itemId: row.id, quantity: 1, reason: '客人不要了', requestId: rid(), notMade: true }), '退 1 份套餐（还没做）')
  b = await board()
  assert.deepEqual([of(b, p.gt) - of(before, p.gt), of(b, p.mojito) - of(before, p.mojito), of(b, p.nuts) - of(before, p.nuts), b.quantity - before.quantity],
    [2, 1, 1, 4], '退掉的那份套餐里的杯不算')
  assert.equal(b.giftQuantity - before.giftQuantity, 0)
})

test('⑥ 打折不打套餐：手动 8 折只打单点；减免最多到单点打折后；只有套餐的单打折被拒；抹零只抹单点；"最多 9 折"按单点部分算', async () => {
  const id = await open(zhou)
  ok(await place(zhou, id, [{ grouponId: g.duo, quantity: 1 }, { productId: p.old, quantity: 1 }, { productId: p.mojito, quantity: 1 }]), '套餐 99 加单点 140')
  ok(await discount(zhou, id, 80), '8 折')
  let { i } = await check(id)
  assert.deepEqual([i.total, i.discount, i.payable], [23900, 2800, 11200 + 9900], '应收 = 单点 × 0.8 + 套餐')
  failWith(await discount(zhou, id, 80, 11201), PAY_DISCOUNT_INVALID, '减免不能比单点打折后还多')
  ok(await discount(zhou, id, 80, 11200), '减到单点一分不剩')
  ;({ i } = await check(id))
  assert.deepEqual([i.discount, i.payable], [14000, 9900], '套餐照团购价收')
  ok(await discount(zhou, id, 100, 0), '去掉优惠')

  const only = await open(zhou)
  ok(await place(zhou, only, [{ grouponId: g.duo, quantity: 1 }]), '只点套餐')
  failWith(await discount(zhou, only, 90), GROUPON_NO_DISCOUNT, '只有套餐的单打不了折')
  failWith(await discount(zhou, only, 100, 100), GROUPON_NO_DISCOUNT, '只有套餐的单减不了')
  ;({ i } = await check(only))
  assert.equal(i.payable, 9900)

  const odd = await open(zhou)
  ok(await place(zhou, odd, [{ grouponId: g.odd, quantity: 1 }, { productId: p.odd, quantity: 1 }]), '零头套餐 99.5 加零头酒 68.5')
  ok(await wipe(zhou, odd, true), '抹零')
  ;({ i } = await check(odd))
  assert.deepEqual([i.discount, i.payable], [50, 6800 + 9950], '只抹单点的五毛，套餐的五毛照收')

  // "最多 9 折"的人：单点 140 打 9 折能过；减 20 是单点的 8.57 折，不能过（按整单算是 9.16 折，能过——但套餐不算在里面）
  const floor = await open(nine)
  ok(await place(nine, floor, [{ grouponId: g.duo, quantity: 1 }, { productId: p.old, quantity: 1 }, { productId: p.mojito, quantity: 1 }]), '点单')
  failWith(await discount(nine, floor, 100, 2000), PERM_DISCOUNT_FLOOR, '减 20 超了单点部分的 9 折')
  ok(await discount(nine, floor, 90), '9 折能过')
  ;({ i } = await check(floor))
  assert.equal(i.payable, 12600 + 9900)
})

test('⑦ 开通预设优惠：满减门槛只看单点；按分类打折不算套餐里的杯；送一杯不送套餐里的那杯；只收了套餐券的单照样能用和取消', async () => {
  await setModules(ctx.root, A, ['promo'])
  const promo = async (body) => ok(await post(A, '/bar/promo/create', body), '建优惠 ' + body.name)
  const apply = (orderId, promoId) => post(A, '/bar/promo/apply', { orderId, promoId })
  const full = await promo({ name: '满二百减三十', type: 2, threshold: 20000, reduce: 3000 })
  const signRate = await promo({ name: '招牌八折', type: 1, rate: 80, categoryIds: [c.sign] })
  const nineOff = await promo({ name: '整单九折', type: 1, rate: 90 })
  const giftGt = await promo({ name: '送金汤力', type: 3, giftProductId: p.gt })

  // 满减：合计 239 够 200，但单点只有 140
  const o1 = await open(jie)
  ok(await place(jie, o1, [{ grouponId: g.duo, quantity: 1 }, { productId: p.old, quantity: 1 }, { productId: p.mojito, quantity: 1 }]), '套餐 99 加单点 140')
  const r = await apply(o1, full)
  failWith(r, PROMO_NOT_QUALIFIED, '单点不满 200')
  assert.equal(r.msg, '单点还差 ¥60 才满 200') // 整改 D：原因压成短语
  ok(await place(jie, o1, [{ productId: p.mojito, quantity: 1 }]), '再加一杯莫吉托，单点 202')
  ok(await apply(o1, full), '单点够了')
  let { i } = await check(o1)
  // 整改 D：预设优惠让的钱不再写进减免，单独记在 promoOff
  assert.deepEqual([i.promoOff, i.payable], [3000, 20200 - 3000 + 9900])

  // 按分类打折：套餐里的金汤力、莫吉托是招牌，但不算
  const o2 = await open(jie)
  ok(await place(jie, o2, [{ grouponId: g.duo, quantity: 1 }]), '只点套餐')
  failWith(await apply(o2, signRate), PROMO_NOT_QUALIFIED, '套餐里的杯不算在分类里')
  failWith(await apply(o2, nineOff), PROMO_NOT_QUALIFIED, '只有套餐的单整单打折没有可打的')
  ok(await place(jie, o2, [{ productId: p.old, quantity: 1 }]), '加一杯古典')
  ok(await apply(o2, signRate), '只打古典')
  ;({ i } = await check(o2))
  assert.deepEqual([i.promoOff, i.payable], [1560, 7800 - 1560 + 9900])

  // 送一杯：单上只有套餐里的金汤力，送不了；点了单点的金汤力才送，送的是单点那一杯
  const o3 = await open(jie)
  ok(await place(jie, o3, [{ grouponId: g.duo, quantity: 1 }]), '只点套餐')
  failWith(await apply(o3, giftGt), PROMO_NOT_QUALIFIED, '套餐里的金汤力不送')
  ok(await place(jie, o3, [{ productId: p.gt, quantity: 1 }]), '单点一杯金汤力')
  ok(await apply(o3, giftGt), '送单点那一杯')
  let d
  ;({ d, i } = await check(o3))
  const [row] = setRows(d)
  assert.deepEqual(cupsOf(d, row).map((x) => x.giftQuantity), [0, 0, 0], '套餐里的杯没动')
  assert.deepEqual(items(d).filter((x) => x.kind === NORMAL).map((x) => [x.productName, x.giftQuantity, x.amount]), [['金汤力', 1, 0]])
  assert.equal(i.payable, 9900)

  // 只收了套餐券的单照样能用、取消；单点收过钱以后锁住
  const o4 = await open(jie)
  ok(await place(jie, o4, [{ grouponId: g.duo, quantity: 1 }, { productId: p.old, quantity: 1 }, { productId: p.mojito, quantity: 1 }]), '套餐 99 加单点 140')
  const [setRow] = setRows(await detail(o4))
  ok(await payGroupon(A, { orderId: o4, type: SET, itemId: setRow.id, count: 1 }), '先收套餐券')
  ok(await apply(o4, nineOff), '只收了套餐券，照样能打折')
  ;({ i } = await check(o4))
  assert.deepEqual([i.payable, i.paid, i.remaining], [12600 + 9900, 9900, 12600])
  ok(await post(A, '/bar/promo/remove', { orderId: o4 }), '照样能取消')
  ;({ i } = await check(o4))
  assert.deepEqual([i.payable, i.remaining], [23900, 14000])
  ok(await post(A, '/bar/pay/pay', { orderId: o4, method: 3, amount: 1000, requestId: rid() }), '单点收 10 元现金')
  failWith(await apply(o4, nineOff), PAY_DISCOUNT_LOCKED, '单点收过钱，锁住')
})

test('⑧ 并台：套餐跟着挪，两张单的套餐部分相加，钱一分不差', async () => {
  const from = await open(jie)
  const to = await open(jie)
  ok(await place(jie, from, [{ grouponId: g.duo, quantity: 1 }, { productId: p.old, quantity: 1 }]), '并走的那张')
  ok(await place(jie, to, [{ grouponId: g.pick, quantity: 1, picks: [{ line: 0, productId: p.negroni, quantity: 2 }] }, { productId: p.mojito, quantity: 1 }]), '并到的那张')
  const before = [(await detail(from)).amount, (await detail(to)).amount]
  ok(await post(jie, '/bar/order/merge', { fromId: from, toId: to }), '并台')
  const { d, i } = await check(to)
  assert.equal(d.amount, before[0] + before[1], '合计相加')
  assert.equal(grouponAmountInDb(to), 9900 + 10800, '套餐部分相加')
  assert.deepEqual(setRows(d).map((x) => [x.productName, cupsOf(d, x).length]), [['微醺两杯', 1], ['双人特调', 3]], '套餐带着它的杯一起挪过来')
  assert.deepEqual([i.payable, i.grouponAmount], [before[0] + before[1], 20700])
  assert.equal((await detail(from)).status, 3, '并走的那张是已并台')
})

test('⑩ 反结账：只有套餐的单收齐券自动结清；反结账打开以后账照旧，再结清', async () => {
  const id = await open(zhou)
  ok(await place(zhou, id, [{ grouponId: g.duo, quantity: 1 }]), '只点套餐')
  const [row] = setRows(await detail(id))
  ok(await payGroupon(A, { orderId: id, type: SET, itemId: row.id, count: 1 }), '收券')
  let { i } = await check(id)
  assert.deepEqual([i.status, i.payable, i.paid], [1, 9900, 9900], '收齐自动结清')
  ok(await post(A, '/bar/order/reopen', { orderId: id }), '反结账')
  ;({ i } = await check(id))
  assert.deepEqual([i.status, i.reopened, i.payable, i.paid, i.remaining, i.grouponOff ?? 0], [0, true, 9900, 9900, 0, 0], '反结账打开以后账照旧')
  ok(await post(A, '/bar/pay/settle', { orderId: id }), '再结清')
  assert.equal((await info(id)).status, 1)
  // 结清了还没清台，客人再点套餐：在这张桌接一张新单，套餐落在新单上
  const batchId = ok(await place(zhou, id, [{ grouponId: g.duo, quantity: 1 }]), '已结清的桌再点一份套餐')
  const tableId = (await detail(id)).tableId
  const fresh = ok(await get(zhou, '/bar/order/open-list'), '桌台').find((o) => o.id !== id && o.tableId === tableId)
  assert.ok(fresh, '这张桌接了一张新单')
  const { d } = await check(fresh.id)
  assert.deepEqual([d.batches[0].id, d.amount, d.itemCount, grouponAmountInDb(fresh.id)], [batchId, 9900, 3, 9900])
  assert.equal((await info(id)).payable, 9900, '旧单不动')
})
