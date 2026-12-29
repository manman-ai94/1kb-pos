// 整改 C4：团购套餐的业绩和提成。重点：
// 套餐那一行按团购价整份给点它的人，单点分剩下的（单点打折、代金券的团购优惠都不碰套餐的业绩）；工作台和提成表是同一个数；
// 规则里单设的套餐按份给（0 是不算、没设按比例），套餐里的杯不算指定酒款；结清之后的退款钱从哪部分来就从哪部分扣；
// 反结账原来那天不变；规则里删掉的、别家店的套餐保存时去掉；提成表和导出多两栏；规则页的售出和提成照 B 的权限给。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { inflateRawSync } from 'node:zlib'
import { call, createShops, addStaff, setModules, addGroupon, payGroupon, BASE, sql, bizToday, addDays, currentShiftId, setShiftBizDate, setSettleBizDate } from './lib.mjs'

let ctx, A, B, R
const s = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => assert.notEqual(r.code, 0, what)
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const CASH = 3
const MEITUAN = 1
const DOUYIN = 2
const SET = 1
const VOUCHER = 2
const MANUAL = 3
const COMMISSION_GROUPON_INVALID = 1100030040

// 一个人的一行：[业绩, 单数, 按比例的提成, 指定酒款的提成, 指定酒款份数, 套餐提成, 套餐份数, 退款扣回的提成, 提成]
const line = (l) => [l.amount, l.orderCount, l.rateCommission, l.fixedCommission, l.fixedQuantity, l.setCommission, l.setQuantity, l.clawback, l.commission]
const mine = async (who) => ok(await get(who, '/bar/perf/mine'), '取我的业绩提成')
const workMine = async (who) => ok(await get(who, '/bar/work/mine'), '取工作台上我的业绩').amount
// 保存提成规则；新规则保存之后过一两秒才生效（见 BarPerfService.effectiveFrom），等它生效再接着做
const saveRule = async (shop, rateBp, products, groupons) => {
  ok(await post(shop, '/bar/perf/rule-save', { rateBp, products, groupons }), '保存提成规则')
  await sleep(2100)
}
const rule = async (who) => ok(await get(who, '/bar/perf/rule'), '取提成规则')
const orderOwner = new Map()
const orderShop = new Map()
const open = async (who, tableId) => {
  const id = ok(await post(who, '/bar/order/open', { tableId, guests: 2, staffId: who.userId }), '开台')
  orderOwner.set(id, who.userId)
  orderShop.set(id, who.tenantId)
  return id
}
const tmpTableByTenant = new Map()
const place = async (who, orderId, items) => {
  if (orderOwner.get(orderId) === who.userId || !tmpTableByTenant.has(who.tenantId)) {
    return ok(await post(who, '/bar/order/place', { orderId, items }), '点单')
  }
  const tmpId = ok(await post(who, '/bar/order/open', { tableId: tmpTableByTenant.get(who.tenantId), guests: 2, staffId: who.userId }), '开辅助桌')
  ok(await post(who, '/bar/order/place', { orderId: tmpId, items }), '点单')
  return ok(await post(who, '/bar/order/merge', { fromId: tmpId, toId: orderId }), '并入主桌')
}
const info = async (who, orderId) => ok(await get(who, '/bar/pay/info', { orderId }), '取账')
// 单上某个套餐那一行（kind 1）的明细编号，收套餐券要带
const setRow = async (owner, orderId, grouponId) => {
  const items = ok(await get(owner, '/bar/order/get', { id: orderId }), '取订单').batches.flatMap((b) => b.items)
  const row = items.find((i) => i.kind === 1 && i.grouponId === grouponId)
  assert.ok(row, `单上找不到套餐那一行：${grouponId}`)
  return row.id
}
const payCash = async (who, orderId, amount) => ok(await post(who, '/bar/pay/pay', { orderId, method: CASH, amount }), '收现金')
const setCoupon = async (who, orderId, itemId, count = 1) => ok(await payGroupon(who, { orderId, type: SET, itemId, count }), '收套餐券')
const voucher = async (who, orderId, grouponId) => ok(await payGroupon(who, { orderId, type: VOUCHER, grouponId, count: 1 }), '收代金券')
const manual = async (who, orderId, amount) => ok(await payGroupon(who, { orderId, type: MANUAL, platform: MEITUAN, count: 1, amount }), '手填团购券')
const refund = async (who, paymentId, amount, reason) => ok(await post(who, '/bar/pay/refund', { paymentId, amount, reason }), '退款')
// 结清了没有、应收、团购优惠
const settled = async (who, orderId) => { const x = await info(who, orderId); return [x.status, x.payable, x.grouponOff] }
// 一家店建桌台和酒
const setup = async (shop, tables) => {
  const areaId = ok(await post(shop, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(shop, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: tables + 1, seats: 4 }), '建桌台')
  tmpTableByTenant.set(shop.tenantId, ids.pop())
  const cat = ok(await post(shop, '/bar/category/create', { name: '酒水' }), '建分类')
  const mk = async (name, price) => ok(await post(shop, '/bar/product/create', { categoryId: cat, name, price }), '建商品')
  return { tables: ids, gt: await mk('金汤力', 6800), mojito: await mk('莫吉托', 5800), macallan: await mk('麦卡伦 12 年', 128000), fries: await mk('薯条', 3800) }
}
// 每个人的 [业绩, 单数]，键是员工编号（工作台和排行、交班单对着比）
const byUser = (list) => Object.fromEntries(list.map((x) => [x.userId, [x.amount, x.orderCount]]))

// 表格文件（xlsx 就是一个 zip）里所有 xml 的文字连在一起，用来查表头。只认最普通的 zip（不分卷、不加密）
function xlsxText(buf) {
  const eocd = buf.lastIndexOf(Buffer.from([0x50, 0x4b, 0x05, 0x06]))
  assert.ok(eocd >= 0, '不是 zip 文件')
  const count = buf.readUInt16LE(eocd + 10)
  let p = buf.readUInt32LE(eocd + 16)
  let text = ''
  for (let i = 0; i < count; i++) {
    const method = buf.readUInt16LE(p + 10)
    const size = buf.readUInt32LE(p + 20)
    const nameLen = buf.readUInt16LE(p + 28)
    const extraLen = buf.readUInt16LE(p + 30)
    const commentLen = buf.readUInt16LE(p + 32)
    const local = buf.readUInt32LE(p + 42)
    const name = buf.subarray(p + 46, p + 46 + nameLen).toString('utf8')
    const start = local + 30 + buf.readUInt16LE(local + 26) + buf.readUInt16LE(local + 28)
    const data = buf.subarray(start, start + size)
    if (name.endsWith('.xml')) text += (method === 8 ? inflateRawSync(data) : data).toString('utf8')
    p += 46 + nameLen + extraLen + commentLen
  }
  return text
}

before(async () => {
  ctx = await createShops(['A', 'B', 'R'], '套餐提成测试')
  ;({ A, B, R } = ctx.shops)
  s.a = await setup(A, 8)
  // 小周能收款、打折、退款、交班；阿杰什么权限都没有；店长两样都能看；小李只能看营业数；会计只能看账和提成
  // 阿明、阿亮、阿强是"结清之后退款"那一条专用的，数好对
  s.zhou = await addStaff(A, '小周', { canVoid: true, canGift: true, discountFloor: 10, canRefund: true, canShift: true })
  s.jie = await addStaff(A, '阿杰', {})
  s.lead = await addStaff(A, '店长', { canSeeSales: true, canSeeBooks: true })
  s.li = await addStaff(A, '小李', { canSeeSales: true })
  s.kuaiji = await addStaff(A, '会计', { canSeeBooks: true })
  s.ming = await addStaff(A, '阿明', {})
  s.liang = await addStaff(A, '阿亮', {})
  s.qiang = await addStaff(A, '阿强', {})
  // 团购项目（免费核心，没开模块也能建）：美团双人特调 99（金汤力、莫吉托各 1）；抖音威士忌套餐 999（麦卡伦 1）；
  // 美团薯条套餐 29（薯条 2）；美团代金券 58 代 100
  s.s1 = await addGroupon(A, { platform: MEITUAN, type: SET, name: '双人特调', price: 9900, contents: [{ qty: 1, productIds: [s.a.gt] }, { qty: 1, productIds: [s.a.mojito] }] })
  s.s2 = await addGroupon(A, { platform: DOUYIN, type: SET, name: '威士忌套餐', price: 99900, contents: [{ qty: 1, productIds: [s.a.macallan] }] })
  s.s3 = await addGroupon(A, { platform: MEITUAN, type: SET, name: '薯条套餐', price: 2900, contents: [{ qty: 2, productIds: [s.a.fries] }] })
  s.v1 = await addGroupon(A, { platform: MEITUAN, type: VOUCHER, name: '58 代 100', price: 5800, face: 10000 })
  await setModules(ctx.root, A, ['perf'])
  // 全店 5%；麦卡伦每瓶 30 元、薯条不算；双人特调每份 10 元、薯条套餐不算；威士忌套餐没单设（按比例）
  s.products = [{ productId: s.a.macallan, amount: 3000 }, { productId: s.a.fries, amount: 0 }]
  await saveRule(A, 500, s.products, [{ grouponId: s.s1, amount: 1000 }, { grouponId: s.s3, amount: 0 }])
})
after(async () => { await ctx.cleanup() })

test('套餐那一行按团购价整份给点它的人：单点打 8 折套餐的业绩不变；代金券的团购优惠只摊给单点；工作台和提成表同一个数', async () => {
  const { zhou, jie, lead } = s
  // 阿杰点一份双人特调 99；小周点两杯金汤力 136，打 8 折是 108.80。应收 207.80
  const o1 = await open(jie, s.a.tables[0])
  await place(jie, o1, [{ grouponId: s.s1, quantity: 1 }])
  await place(zhou, o1, [{ productId: s.a.gt, quantity: 2 }])
  ok(await post(zhou, '/bar/pay/discount', { orderId: o1, discountRate: 80, reduceAmount: 0, wipeZero: false }), '8 折')
  await setCoupon(zhou, o1, await setRow(A, o1, s.s1))
  await payCash(zhou, o1, 10880)
  assert.deepEqual(await settled(A, o1), [1, 20780, 0], '收齐结清')
  // 阿杰拿整份 99（照原来整单按比例摊只有 87.54），双人特调每份 10 元；小周拿单点的 108.80，按 5% 是 5.44
  assert.deepEqual(line((await mine(jie)).today), [9900, 1, 0, 0, 0, 1000, 1, 0, 1000])
  assert.deepEqual(line((await mine(zhou)).today), [10880, 1, 544, 0, 0, 0, 0, 0, 544])

  // 第二张：同样的酒，单点那 136 元用一张 58 代 100 抵 100，团购优惠 42；应收 193
  const o2 = await open(jie, s.a.tables[1])
  await place(jie, o2, [{ grouponId: s.s1, quantity: 1 }])
  await place(zhou, o2, [{ productId: s.a.gt, quantity: 2 }])
  await voucher(zhou, o2, s.v1)
  await setCoupon(zhou, o2, await setRow(A, o2, s.s1))
  await payCash(zhou, o2, 3600)
  assert.deepEqual(await settled(A, o2), [1, 19300, 4200], '收齐结清，团购优惠 42')
  // 团购优惠只从单点里减：小周 136 − 42 = 94，按 5% 是 4.70；阿杰照样是整份 99
  let m = await mine(jie)
  assert.deepEqual(line(m.today), [19800, 2, 0, 0, 0, 2000, 2, 0, 2000])
  assert.deepEqual(line(m.shift), line(m.today), '本班跟今天一样')
  assert.deepEqual(line(m.month), line(m.today))
  m = await mine(zhou)
  assert.deepEqual(line(m.today), [20280, 2, 1014, 0, 0, 0, 0, 0, 1014])

  // 工作台上我的业绩 = 提成表上本班的业绩
  assert.equal(await workMine(jie), 19800)
  assert.equal(await workMine(zhou), 20280)
  // 老板工作台、业绩排行、交班单：每个人的业绩、单数是同一个数
  const boss = ok(await get(lead, '/bar/work/boss'), '老板工作台')
  const board = ok(await get(lead, '/bar/perf/board', { range: 'today' }), '业绩排行')
  const shift = ok(await get(A, '/bar/shift/current'), '本班交班单')
  assert.deepEqual(byUser(boss.staff), byUser(board.list))
  assert.deepEqual(byUser(shift.report.staff), byUser(board.list))
  assert.deepEqual(byUser(board.list), { [jie.userId]: [19800, 2], [zhou.userId]: [20280, 2] })
  assert.equal(board.total.amount, 20780 + 19300, '业绩加起来就是两张单的应收')
})

test('规则里单设的套餐按份给；设 0 不算；没设的按团购价乘比例；套餐里的麦卡伦不另给 30；改规则只管之后结的单', async () => {
  const { zhou, jie } = s
  // 阿杰点威士忌套餐 999（没单设，按 5% 是 49.95；里面的麦卡伦是指定酒款，也不另给 30）和薯条套餐 29（设了 0，不算）
  const o3 = await open(jie, s.a.tables[2])
  await place(jie, o3, [{ grouponId: s.s2, quantity: 1 }])
  await place(jie, o3, [{ grouponId: s.s3, quantity: 1 }])
  await setCoupon(zhou, o3, await setRow(A, o3, s.s2))
  await setCoupon(zhou, o3, await setRow(A, o3, s.s3))
  assert.deepEqual(await settled(A, o3), [1, 102800, 0], '两份套餐都收了券，结清')
  assert.deepEqual(line((await mine(jie)).today), [122600, 3, 4995, 0, 0, 2000, 2, 0, 6995], '指定酒款的提成、份数都没动')
  // 规则页：麦卡伦本月没卖（套餐里那瓶不算）；双人特调卖了 2 份、提了 20 元；薯条套餐卖了 1 份、提了 0
  let r = await rule(A)
  assert.deepEqual(r.products.map((x) => [x.name, x.monthQuantity, x.monthCommission]), [['麦卡伦 12 年', 0, 0], ['薯条', 0, 0]])
  assert.deepEqual(r.groupons.map((x) => [x.grouponId, x.name, x.platform, x.price, x.amount, x.removed, x.monthQuantity, x.monthCommission]), [
    [s.s1, '双人特调', MEITUAN, 9900, 1000, false, 2, 2000],
    [s.s3, '薯条套餐', MEITUAN, 2900, 0, false, 1, 0]
  ])

  // 改规则：双人特调每份 20 元。刚改完、过一会儿，已经算好的都不变
  const before = line((await mine(jie)).today)
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: s.products, groupons: [{ grouponId: s.s1, amount: 2000 }, { grouponId: s.s3, amount: 0 }] }), '改规则')
  assert.deepEqual(line((await mine(jie)).today), before, '刚改完，之前的提成没变')
  await sleep(2100)
  assert.deepEqual(line((await mine(jie)).today), before, '过一会儿再看，之前的提成还是没变')
  // 之后结的单按新规则：阿杰点两份双人特调，一次收两张券，每份 20 元
  const o4 = await open(jie, s.a.tables[3])
  await place(jie, o4, [{ grouponId: s.s1, quantity: 2 }])
  await setCoupon(zhou, o4, await setRow(A, o4, s.s1), 2)
  assert.deepEqual(await settled(A, o4), [1, 19800, 0])
  assert.deepEqual(line((await mine(jie)).today), [142400, 4, 4995, 0, 0, 6000, 4, 0, 10995])
  r = await rule(A)
  assert.deepEqual(r.groupons.map((x) => [x.name, x.amount, x.monthQuantity, x.monthCommission]), [['双人特调', 2000, 4, 6000], ['薯条套餐', 0, 1, 0]])
  assert.equal(await workMine(jie), 142400)
})

test('结清之后退款：退现金、代金券、手填只从单点扣，套餐那一行不动；退套餐券只从点这份套餐的人扣，提成照比例扣回', async () => {
  const { zhou, ming, liang, qiang } = s
  // 阿明点双人特调 99；阿亮点五杯金汤力 340。套餐券 99、代金券 58（抵 100）、手填 50、现金 190。应收 397
  const o5 = await open(ming, s.a.tables[4])
  await place(ming, o5, [{ grouponId: s.s1, quantity: 1 }])
  await place(liang, o5, [{ productId: s.a.gt, quantity: 5 }])
  const setPay = await setCoupon(zhou, o5, await setRow(A, o5, s.s1))
  const voucherPay = await voucher(zhou, o5, s.v1)
  const manualPay = await manual(zhou, o5, 5000)
  const cashPay = await payCash(zhou, o5, 19000)
  assert.deepEqual(await settled(A, o5), [1, 39700, 4200])
  // 阿明整份 99、每份 20 元；阿亮 397 − 99 = 298，按 5% 是 14.90
  assert.deepEqual(line((await mine(ming)).today), [9900, 1, 0, 0, 0, 2000, 1, 0, 2000])
  assert.deepEqual(line((await mine(liang)).today), [29800, 1, 1490, 0, 0, 0, 0, 0, 1490])

  // 退现金 29.80（阿亮那份的一成）：只扣阿亮，提成扣回一成 1.49；阿明一分不动
  await refund(zhou, cashPay, 2980, '客人不满意')
  assert.deepEqual(line((await mine(liang)).today), [26820, 1, 1490, 0, 0, 0, 0, 149, 1341])
  assert.deepEqual(line((await mine(ming)).today), [9900, 1, 0, 0, 0, 2000, 1, 0, 2000], '退现金不碰套餐那一行')
  // 退代金券（整张 58）：只扣阿亮，累计退了 87.80，提成累计扣回 4.39
  await refund(zhou, voucherPay, 5800, '客人不满意')
  assert.deepEqual(line((await mine(liang)).today), [21020, 1, 1490, 0, 0, 0, 0, 439, 1051])
  assert.deepEqual(line((await mine(ming)).today), [9900, 1, 0, 0, 0, 2000, 1, 0, 2000], '退代金券不碰套餐那一行')
  // 退手填（整张 50）：只扣阿亮，累计退了 137.80，提成累计扣回 6.89
  await refund(zhou, manualPay, 5000, '客人不满意')
  assert.deepEqual(line((await mine(liang)).today), [16020, 1, 1490, 0, 0, 0, 0, 689, 801])
  assert.deepEqual(line((await mine(ming)).today), [9900, 1, 0, 0, 0, 2000, 1, 0, 2000], '退手填不碰套餐那一行')
  // 退套餐券（整张 99）：只扣阿明，他这张单就这一份，提成全扣回
  await refund(zhou, setPay, 9900, '客人不满意')
  assert.deepEqual(line((await mine(ming)).today), [0, 1, 0, 0, 0, 2000, 1, 2000, 0])
  assert.deepEqual(line((await mine(liang)).today), [16020, 1, 1490, 0, 0, 0, 0, 689, 801], '退套餐券不碰单点')
  assert.deepEqual(await settled(A, o5), [1, 39700, 4200], '结清后退款，单子还是结清的，应收、团购优惠不动')
  // 工作台跟提成表对得上
  assert.equal(await workMine(ming), 0)
  assert.equal(await workMine(liang), 16020)
  // 扣回明细：四笔各扣一个人
  const month = ok(await get(s.lead, '/bar/perf/month'), '取提成表')
  assert.deepEqual(month.deductions.filter((d) => d.orderId === o5).map((d) => [d.kind, d.name, d.amount, d.commission]), [
    ['refund', '阿亮', 2980, 149], ['refund', '阿亮', 5800, 290], ['refund', '阿亮', 5000, 250], ['refund', '阿明', 9900, 2000]
  ])

  // 同一个人点了套餐又点了单点：阿强一份双人特调加一杯金汤力，应收 167，提成 20 + 3.40 = 23.40。
  // 退套餐券 99：只扣他。提成按行扣回（整改 D）：退套餐券等于勾了它付的那一行套餐，那一行的 20 元全扣回，金汤力的 3.40 不动
  const o6 = await open(qiang, s.a.tables[5])
  await place(qiang, o6, [{ grouponId: s.s1, quantity: 1 }, { productId: s.a.gt, quantity: 1 }])
  const setPay6 = await setCoupon(zhou, o6, await setRow(A, o6, s.s1))
  await payCash(zhou, o6, 6800)
  assert.deepEqual(await settled(A, o6), [1, 16700, 0])
  assert.deepEqual(line((await mine(qiang)).today), [16700, 1, 340, 0, 0, 2000, 1, 0, 2340])
  await refund(zhou, setPay6, 9900, '客人不满意')
  assert.deepEqual(line((await mine(qiang)).today), [6800, 1, 340, 0, 0, 2000, 1, 2000, 340])
  assert.equal(await workMine(qiang), 6800)
})

test('规则里的套餐：删掉的标"已删除"、保存时去掉不报错；别家店的、代金券、不存在的存不进去；设两次、负数、超过 1 万元被拒', async () => {
  const groupons = [{ grouponId: s.s1, amount: 2000 }, { grouponId: s.s3, amount: 0 }]
  // 新建一个临时套餐，设每份 5 元
  const s5 = await addGroupon(A, { platform: MEITUAN, type: SET, name: '临时套餐', price: 1900, contents: [{ qty: 1, productIds: [s.a.gt] }] })
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: s.products, groupons: [...groupons, { grouponId: s5, amount: 500 }] }), '规则里加上临时套餐')
  let r = await rule(A)
  assert.deepEqual(r.groupons.map((x) => [x.name, x.amount, x.removed]), [['双人特调', 2000, false], ['薯条套餐', 0, false], ['临时套餐', 500, false]])
  // 后台删掉临时套餐：规则页还在，标已删除，名字和平台是保存规则时抄下的，团购价是空
  ok(await call('DELETE', '/bar/groupon/delete', { ...A, query: { id: s5 } }), '删掉临时套餐')
  r = await rule(A)
  assert.deepEqual(r.groupons.map((x) => [x.grouponId, x.name, x.platform, x.price, x.amount, x.removed]), [
    [s.s1, '双人特调', MEITUAN, 9900, 2000, false], [s.s3, '薯条套餐', MEITUAN, 2900, 0, false], [s5, '临时套餐', MEITUAN, null, 500, true]
  ])
  // 规则摘要（我的业绩、业绩排行）的"团购套餐 N 个"只数还在的，跟店员点开后列的行数一样（核对 D 第 2 轮）
  assert.equal((await mine(A)).grouponCount, 2, '我的业绩：删掉的临时套餐不数')
  assert.equal(ok(await get(A, '/bar/perf/board', { range: 'today' }), '业绩排行').grouponCount, 2, '业绩排行：删掉的临时套餐不数')
  // B 店的套餐
  const bcat = ok(await post(B, '/bar/category/create', { name: '酒水' }), 'B 店建分类')
  const bgt = ok(await post(B, '/bar/product/create', { categoryId: bcat, name: '金汤力', price: 6800 }), 'B 店建商品')
  const sb = await addGroupon(B, { platform: MEITUAN, type: SET, name: '双人特调', price: 8800, contents: [{ qty: 2, productIds: [bgt] }] })
  // 原样再存一次，顺带别家店的、代金券、不存在的：不报错，只留本店没删的套餐
  ok(await post(A, '/bar/perf/rule-save', {
    rateBp: 500,
    products: s.products,
    groupons: [...groupons, { grouponId: s5, amount: 500 }, { grouponId: sb, amount: 700 }, { grouponId: s.v1, amount: 300 }, { grouponId: 99999999, amount: 100 }]
  }), '再存一次')
  r = await rule(A)
  assert.deepEqual(r.groupons.map((x) => [x.grouponId, x.amount, x.removed]), [[s.s1, 2000, false], [s.s3, 0, false]], '删掉的、别家店的、代金券、不存在的都去掉了')
  // 填错的存不进去
  const bad = async (list, msg, what) => {
    const res = await post(A, '/bar/perf/rule-save', { rateBp: 500, products: s.products, groupons: list })
    failWith(res, COMMISSION_GROUPON_INVALID, what)
    assert.equal(res.msg, msg, what)
  }
  await bad([{ grouponId: s.s1, amount: 100 }, { grouponId: s.s1, amount: 200 }], '同一个套餐只能设一次', '同一个套餐设两次')
  await bad([{ grouponId: s.s1, amount: -1 }], '每份提成填 0 到 10000 元', '负数')
  await bad([{ grouponId: s.s1, amount: 1000001 }], '每份提成填 0 到 10000 元', '超过 1 万元')
  await bad(Array.from({ length: 101 }, (_, i) => ({ grouponId: i + 1, amount: 0 })), '团购套餐最多 100 个', '101 个')
  fail(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: s.products, groupons: [{ grouponId: s.s1, amount: 10.5 }] }), '每份提成不能带小数')
  fail(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: s.products, groupons: [{ amount: 100 }] }), '要选套餐')
  fail(await post(s.lead, '/bar/perf/rule-save', { rateBp: 500, products: s.products, groupons }), '能看账和提成也不能改规则')
  assert.deepEqual((await rule(A)).groupons.map((x) => [x.grouponId, x.amount]), [[s.s1, 2000], [s.s3, 0]], '上面那些都没存进去')
  // B 店把 A 店的套餐编号写进自己的规则：存得上，但 A 店的那个被去掉
  await setModules(ctx.root, B, ['perf'])
  assert.deepEqual((await rule(B)).groupons, [], 'B 店从没设过')
  ok(await post(B, '/bar/perf/rule-save', { rateBp: 800, products: [], groupons: [{ grouponId: s.s1, amount: 500 }, { grouponId: sb, amount: 600 }] }), 'B 店存规则')
  assert.deepEqual((await rule(B)).groupons.map((x) => [x.grouponId, x.name, x.amount]), [[sb, '双人特调', 600]])
  assert.deepEqual((await rule(A)).groupons.map((x) => [x.grouponId, x.amount]), [[s.s1, 2000], [s.s3, 0]], 'B 店改规则不影响 A 店')
  await sleep(2100)
})

test('提成表和导出多了套餐两栏（套餐提成、套餐份数），合计对得上', async () => {
  const m = ok(await get(s.lead, '/bar/perf/month'), '取本月提成表')
  const of = (who) => m.list.find((l) => l.userId === who.userId)
  assert.deepEqual(line(of(s.jie)), [142400, 4, 4995, 0, 0, 6000, 4, 0, 10995])
  assert.deepEqual(line(of(s.zhou)), [20280, 2, 1014, 0, 0, 0, 0, 0, 1014])
  assert.deepEqual(line(of(s.ming)), [0, 1, 0, 0, 0, 2000, 1, 2000, 0])
  assert.deepEqual(line(of(s.liang)), [16020, 1, 1490, 0, 0, 0, 0, 689, 801])
  assert.deepEqual(line(of(s.qiang)), [6800, 1, 340, 0, 0, 2000, 1, 2000, 340], '退套餐券按行扣回：套餐那一行的提成全扣回（整改 D）')
  // 合计 = 每一行加起来；提成 = 按比例的 + 指定酒款的 + 套餐的 − 退款扣回的 − 反结账冲回的
  const sum = (k) => m.list.reduce((a, l) => a + l[k], 0)
  for (const k of ['amount', 'orderCount', 'rateCommission', 'fixedCommission', 'fixedQuantity', 'setCommission', 'setQuantity', 'clawback', 'commission']) {
    assert.equal(m.total[k], sum(k), `合计的 ${k}`)
  }
  assert.deepEqual([m.total.setCommission, m.total.setQuantity], [10000, 6])
  for (const l of [...m.list, m.total]) {
    assert.equal(l.rateCommission + l.fixedCommission + l.setCommission - l.clawback - l.reopenCommission, l.commission, '提成的算式')
  }
  // 导出：第一页多"套餐份数""套餐提成"两列，放在指定酒款后面
  const res = await fetch(BASE + '/bar/perf/month-export', { headers: { Authorization: 'Bearer ' + s.lead.token, 'tenant-id': String(s.lead.tenantId) } })
  assert.equal(res.status, 200)
  assert.match(res.headers.get('content-type'), /spreadsheetml/)
  const text = xlsxText(Buffer.from(await res.arrayBuffer()))
  const at = (w) => { const i = text.indexOf(w); assert.ok(i >= 0, `表格里没有"${w}"`); return i }
  assert.ok(at('指定酒款的提成') < at('套餐份数') && at('套餐份数') < at('套餐提成') && at('套餐提成') < at('退款扣回的提成'), '两列的位置')
})

test('权限照 B：规则页套餐卖了几份只给看营业数的，提了多少只给看账和提成的；排行里的套餐提成、份数没有账的人看不到', async () => {
  const cols = async (who) => (await rule(who)).groupons.map((x) => [x.name, x.amount, x.monthQuantity, x.monthCommission])
  assert.deepEqual(await cols(A), [['双人特调', 2000, 6, 10000], ['薯条套餐', 0, 1, 0]], '店主全能看')
  assert.deepEqual(await cols(s.lead), [['双人特调', 2000, 6, 10000], ['薯条套餐', 0, 1, 0]], '两样都开的店长')
  assert.deepEqual(await cols(s.li), [['双人特调', 2000, 6, null], ['薯条套餐', 0, 1, null]], '只能看营业数：有售出，没有提成')
  assert.deepEqual(await cols(s.kuaiji), [['双人特调', 2000, null, 10000], ['薯条套餐', 0, null, 0]], '只能看账和提成：有提成，没有售出')
  assert.deepEqual(await cols(s.jie), [['双人特调', 2000, null, null], ['薯条套餐', 0, null, null]], '两样都没开：只看规则')
  const hidden = ok(await get(s.li, '/bar/perf/board', { range: 'today' }), '小李看排行')
  for (const l of [...hidden.list, hidden.total]) assert.deepEqual([l.setCommission, l.setQuantity, l.commission], [null, null, null], '没有账的人看不到提成')
  assert.equal(hidden.list.find((l) => l.userId === s.jie.userId).amount, 142400, '业绩照给')
  const shown = ok(await get(A, '/bar/perf/board', { range: 'today' }), '店主看排行')
  assert.deepEqual(line(shown.list.find((l) => l.userId === s.jie.userId)), [142400, 4, 4995, 0, 0, 6000, 4, 0, 10995])
  // 自己的业绩提成谁都能看，带套餐那两栏
  assert.deepEqual([(await mine(s.jie)).today.setCommission, (await mine(s.jie)).today.setQuantity], [6000, 4])
})

test('反结账有套餐和代金券的单再结清：原来那天不变，差额落在反结账那天，套餐那一份还是整份给点它的人', async () => {
  const r = await setup(R, 2)
  const jie = await addStaff(R, '阿杰', {})
  const zhou = await addStaff(R, '小周', { canVoid: true, canGift: true, discountFloor: 10, canRefund: true, canShift: true })
  const s1 = await addGroupon(R, { platform: MEITUAN, type: SET, name: '双人特调', price: 9900, contents: [{ qty: 1, productIds: [r.gt] }, { qty: 1, productIds: [r.mojito] }] })
  const v1 = await addGroupon(R, { platform: MEITUAN, type: VOUCHER, name: '58 代 100', price: 5800, face: 10000 })
  await setModules(ctx.root, R, ['perf'])
  await saveRule(R, 500, [], [{ grouponId: s1, amount: 1000 }])
  // 1. 昨天（班 1）：阿杰点双人特调 99，小周点两杯金汤力 136；代金券抵 100（团购优惠 42）、套餐券 99、现金 36。应收 193
  const id = await open(jie, r.tables[0])
  await place(jie, id, [{ grouponId: s1, quantity: 1 }])
  await place(zhou, id, [{ productId: r.gt, quantity: 2 }])
  await voucher(zhou, id, v1)
  await setCoupon(zhou, id, await setRow(R, id, s1))
  const cashId = await payCash(zhou, id, 3600)
  assert.deepEqual(await settled(R, id), [1, 19300, 4200])
  const settleId = ok(await get(R, '/bar/order/closed-list'), '取今天的订单').find((x) => x.id === id && x.kind === 'settle').settleId
  const shift1 = await currentShiftId(R)
  ok(await post(R, '/bar/shift/close', { shiftId: shift1, cashCounted: 3600 }), '交班')
  // 交班单上每个人的业绩：阿杰整份 99，小周 136 − 42 = 94
  const report1 = ok(await get(R, '/bar/shift/get', { id: shift1 }), '取交了的交班单').report
  assert.deepEqual(report1.staff.map((x) => [x.name, x.amount, x.orderCount]), [['阿杰', 9900, 1], ['小周', 9400, 1]])
  // 把那一班、那次结清、那几笔收款都挪到昨天
  const today = bizToday()
  const yesterday = addDays(today, -1)
  setShiftBizDate(R, shift1, yesterday)
  setSettleBizDate(R, settleId, yesterday)
  sql(`update bar_payment set biz_date = '${yesterday}' where tenant_id = ${Number(R.tenantId)} and order_id = ${Number(id)}`)

  // 2. 今天：反结账（没班，自动开一班），单点改成 9 折 122.40；代金券照抵 100，现金多收 13.60，退掉再结清。应收 179.40
  ok(await post(R, '/bar/order/reopen', { orderId: id }), '反结账')
  ok(await post(zhou, '/bar/pay/discount', { orderId: id, discountRate: 90, reduceAmount: 0, wipeZero: false }), '9 折')
  await refund(zhou, cashId, 1360, '改单退差价')
  if ((await info(R, id)).status !== 1) ok(await post(R, '/bar/pay/settle', { orderId: id }), '结清')
  assert.deepEqual(await settled(R, id), [1, 17940, 4200])

  // 3. 今天：阿杰一冲一结，净数是 0（套餐那一份两次都是整份 99）；小周 80.40 − 94 = −13.60，提成 4.02 − 4.70 = −0.68
  let m = await mine(jie)
  assert.deepEqual(line(m.today), [0, 0, 0, 0, 0, 1000, 0, 0, 0])
  assert.deepEqual([m.today.reopenCount, m.today.reopenAmount, m.today.reopenCommission], [1, 9900, 1000])
  assert.deepEqual(line(m.shift), line(m.today), '本班就是今天')
  m = await mine(zhou)
  assert.deepEqual(line(m.today), [-1360, 0, 402, 0, 0, 0, 0, 0, -68])
  assert.deepEqual([m.today.reopenCount, m.today.reopenAmount, m.today.reopenCommission], [1, 9400, 470])
  assert.equal(await workMine(zhou), -1360, '工作台上本班的业绩跟提成表一样')
  assert.equal(await workMine(jie), 0)
  const board = ok(await get(R, '/bar/perf/board', { range: 'today' }), '今天的排行')
  assert.deepEqual(board.list.map((x) => [x.name, x.amount, x.commission]), [['阿杰', 0, 0], ['小周', -1360, -68]])
  // 4. 昨天原样：交了的交班单一个数都不变；提成表按月看
  assert.deepEqual(ok(await get(R, '/bar/shift/get', { id: shift1 }), '再取昨天的交班单').report.staff.map((x) => [x.name, x.amount]), [['阿杰', 9900], ['小周', 9400]])
  const lineOf = async (month, name) => {
    const sheet = ok(await get(R, '/bar/perf/month', month ? { month } : {}), '取提成表')
    return line(sheet.list.find((x) => x.name === name))
  }
  if (yesterday.slice(0, 7) === today.slice(0, 7)) {
    // 同一个月：合起来就是改对之后的数
    assert.deepEqual(await lineOf(null, '阿杰'), [9900, 1, 0, 0, 0, 2000, 1, 0, 1000])
    assert.deepEqual(await lineOf(null, '小周'), [8040, 1, 872, 0, 0, 0, 0, 0, 402])
  } else {
    // 今天是 1 号：昨天在上个月，上个月那张表不变
    assert.deepEqual(await lineOf(yesterday.slice(0, 7), '阿杰'), [9900, 1, 0, 0, 0, 1000, 1, 0, 1000])
    assert.deepEqual(await lineOf(yesterday.slice(0, 7), '小周'), [9400, 1, 470, 0, 0, 0, 0, 0, 470])
    assert.deepEqual(await lineOf(null, '阿杰'), [0, 0, 0, 0, 0, 1000, 0, 0, 0])
    assert.deepEqual(await lineOf(null, '小周'), [-1360, 0, 402, 0, 0, 0, 0, 0, -68])
  }
})
