// 整改 D2：业绩和提成。重点：
// 预设优惠只摊到打了折的那几杯（分类打折、时段优惠）；店主只算业绩不算提成（份数照算）；提成表列全员；
// 第一次设规则能从本月 1 号算起；酒单上删掉的酒保存规则时自动去掉、说一声；客人自助（点单人是空）哪里都不报错、排最后；
// 工作台、员工页、交班单、业绩排行、提成表每个人的业绩是同一个数（只在 BarShareService 摊）；比例只收 0–50%、半个点一档。
// 要 D1（按杯退款、抹零等新接口）、D3（预设优惠按每样酒算）的几条：联调时已接上（2026-12-01），原来"没接上就跳过"的判断已去掉。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { inflateRawSync } from 'node:zlib'
import { call, createShops, addStaff, setModules, addGroupon, payGroupon, BASE, sql, rid, bizToday, addDays, currentShiftId,
  setShiftBizDate, setSettleBizDate, setBatchTime, setOrderedByNull } from './lib.mjs'

let ctx, A, B, C, E
const s = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const CASH = 3
const MEITUAN = 1
const SET = 1
const VOUCHER = 2
const COMMISSION_RATE_INVALID = 1100012000
const COMMISSION_PRODUCT_NOT_EXISTS = 1100012001
const COMMISSION_BACKDATE_DENIED = 1100012040
const SELF_ORDER = 0

// 一个人的一行：[业绩, 单数, 按比例的提成, 指定酒款的提成, 指定酒款份数, 退款扣回的提成, 提成]
const line = (l) => [l.amount, l.orderCount, l.rateCommission, l.fixedCommission, l.fixedQuantity, l.clawback, l.commission]
const mine = async (who) => ok(await get(who, '/bar/perf/mine'), '取我的业绩提成')
const board = async (who, range = 'today') => ok(await get(who, '/bar/perf/board', { range }), '取业绩排行')
const monthSheet = async (who, month) => ok(await get(who, '/bar/perf/month', month ? { month } : {}), '取提成表')
const rule = async (who) => ok(await get(who, '/bar/perf/rule'), '取提成规则')
// 保存规则；新规则保存之后过一两秒才生效（见 BarPerfService.effectiveFrom），等它生效再接着做。回保存的结果（dropped）
const saveRule = async (shop, body) => {
  const r = ok(await post(shop, '/bar/perf/rule-save', body), '保存提成规则')
  await sleep(2100)
  return r
}
const orderOwner = new Map()
const tmpTableByTenant = new Map()
const open = async (who, tableId) => {
  const id = ok(await post(who, '/bar/order/open', { tableId, guests: 2, staffId: who.userId }), '开台')
  orderOwner.set(id, who.userId)
  return id
}
const place = async (who, orderId, items) => {
  if (orderOwner.get(orderId) === who.userId || !tmpTableByTenant.has(who.tenantId)) {
    return ok(await post(who, '/bar/order/place', { orderId, items }), '点单')
  }
  const tmpId = ok(await post(who, '/bar/order/open', { tableId: tmpTableByTenant.get(who.tenantId), guests: 2, staffId: who.userId }), '开辅助桌')
  ok(await post(who, '/bar/order/place', { orderId: tmpId, items }), '点单')
  return ok(await post(who, '/bar/order/merge', { fromId: tmpId, toId: orderId }), '并入主桌')
}
const detail = async (who, id) => ok(await get(who, '/bar/order/get', { id }), '取订单')
const itemsOf = async (who, id) => (await detail(who, id)).batches.flatMap((b) => b.items)
const info = async (who, orderId) => ok(await get(who, '/bar/pay/info', { orderId }), '取账')
// 把还差的用现金收齐（收齐就自动结清），回这一笔收款的编号
const payAll = async (who, orderId) => {
  const i = await info(who, orderId)
  return ok(await post(who, '/bar/pay/pay', { orderId, method: CASH, amount: i.remaining, requestId: rid() }), '收现金')
}
// 每个人的业绩，键是员工编号（几处对着比）
const amounts = (list, key = 'amount') => Object.fromEntries(list.filter((x) => x[key] != null).map((x) => [x.userId, x[key]]))

// 表格文件（xlsx 就是一个 zip）里所有 xml 的文字连在一起，用来查表头和内容。只认最普通的 zip（不分卷、不加密）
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

// 一家店建桌台、分类和酒
const setup = async (shop, tables = 8) => {
  const areaId = ok(await post(shop, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(shop, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: tables + 1, seats: 4 }), '建桌台')
  tmpTableByTenant.set(shop.tenantId, ids.pop())
  const sign = ok(await post(shop, '/bar/category/create', { name: '招牌' }), '建分类')
  const snack = ok(await post(shop, '/bar/category/create', { name: '小食' }), '建分类')
  const mk = async (categoryId, name, price) => ok(await post(shop, '/bar/product/create', { categoryId, name, price }), '建商品')
  return {
    tables: ids, sign, snack,
    gt: await mk(sign, '金汤力', 6800), negroni: await mk(sign, '尼格罗尼', 7800),
    macallan: await mk(sign, '麦卡伦 12 年', 128000), nuts: await mk(snack, '坚果', 3000)
  }
}

before(async () => {
  ctx = await createShops(['A', 'B', 'C', 'E'], '整改D业绩')
  ;({ A, B, C, E } = ctx.shops)
  s.a = await setup(A)
  // 小周能收款、打折、赠送、退款、交班；阿杰什么权限都没有；店长两样都能看（看业绩排行和提成表用），这个月一份都没卖
  s.zhou = await addStaff(A, '小周', { canVoid: true, canGift: true, discountFloor: 10, canRefund: true, canShift: true })
  s.jie = await addStaff(A, '阿杰', {})
  s.lead = await addStaff(A, '店长', { canSeeSales: true, canSeeBooks: true })
  await setModules(ctx.root, A, ['perf', 'output', 'promo'])
  s.owner = ok(await get(A, '/bar/shop/me'), '店主是谁')
  // 全店 5%；麦卡伦每瓶 30 元
  await saveRule(A, { rateBp: 500, products: [{ productId: s.a.macallan, amount: 3000 }] })
})
after(async () => { await ctx.cleanup() })

test('② 店主只算业绩不算提成：排行、提成表、导出、我的业绩；指定酒款份数照算；规则页本月售出含店主、本月提成不含', async () => {
  const { zhou, lead } = s
  // 店主点 1 瓶麦卡伦、1 杯金汤力（1348 元），小周点 1 杯金汤力（68 元），收齐结清
  const id = await open(A, s.a.tables[0])
  await place(A, id, [{ productId: s.a.macallan, quantity: 1 }, { productId: s.a.gt, quantity: 1 }])
  await place(zhou, id, [{ productId: s.a.gt, quantity: 1 }])
  await payAll(zhou, id)
  assert.equal((await info(A, id)).status, 1, '收齐结清')
  const ownerId = s.owner.userId ?? s.owner.id
  const b = await board(lead)
  const of = (list, userId) => list.find((x) => x.userId === userId)
  const o = of(b.list, ownerId)
  assert.ok(o, '排行里有店主那一行')
  assert.deepEqual([...line(o), o.owner], [134800, 1, 0, 0, 1, 0, 0, true], '店主：业绩、份数照算，提成都是 0')
  assert.deepEqual([...line(of(b.list, zhou.userId)), of(b.list, zhou.userId).owner], [6800, 1, 340, 0, 0, 0, 340, false], '小周照常 5%')
  assert.equal(b.total.commission, 340, '全店提成合计不含店主')
  assert.equal(b.total.amount, 141600, '业绩合计含店主')
  // 我的业绩：店主自己看也是不计提成
  const m = await mine(A)
  assert.deepEqual([m.today.amount, m.today.commission, m.today.owner], [134800, 0, true])
  // 规则页：麦卡伦本月卖了 1 瓶（店主卖的），提成 0
  const r = await rule(A)
  assert.deepEqual(r.products.map((x) => [x.name, x.monthQuantity, x.monthCommission]), [['麦卡伦 12 年', 1, 0]])
  // 提成表：店主那一行 owner、提成 0、份数 1
  const sheet = await monthSheet(lead)
  const so = of(sheet.list, ownerId)
  assert.deepEqual([so.amount, so.fixedQuantity, so.commission, so.owner], [134800, 1, 0, true])
  // 导出：多一列"备注"，店主那一行写"店主不计提成"
  const res = await fetch(BASE + '/bar/perf/month-export', { headers: { Authorization: 'Bearer ' + lead.token, 'tenant-id': String(lead.tenantId) } })
  assert.equal(res.status, 200)
  const text = xlsxText(Buffer.from(await res.arrayBuffer()))
  assert.ok(text.includes('备注') && text.includes('店主不计提成'), '导出里有备注一列，店主那一行写了不计提成')
})

test('③ 提成表列全员：没卖的店长有一行全是 0、排在有数的人后面；停用了没数的不列、有数的照列；上个月那张表没有这个月才建的账号', async () => {
  const { zhou, lead } = s
  // 老李：建了就停用，这个月一份没卖，不列；阿明：卖了一杯再停用，照列
  const li = await addStaff(A, '老李', {})
  ok(await post(A, '/bar/staff/status', { userId: li.userId, status: 1 }), '停用老李')
  const ming = await addStaff(A, '阿明', {})
  const id = await open(ming, s.a.tables[1])
  await place(ming, id, [{ productId: s.a.gt, quantity: 1 }])
  await payAll(zhou, id)
  ok(await post(A, '/bar/staff/status', { userId: ming.userId, status: 1 }), '停用阿明')
  const sheet = await monthSheet(lead)
  const names = sheet.list.map((x) => x.name)
  assert.ok(!names.includes('老李'), '停用了、这个月没数的不列')
  assert.ok(names.includes('阿明'), '停用了、这个月有数的照列')
  // 店长、阿杰这个月都没卖：一行全是 0，排在有数的人后面
  const idle = sheet.list.filter((x) => x.userId === lead.userId || x.userId === s.jie.userId)
  assert.equal(idle.length, 2, '没卖的店长、阿杰都有一行')
  for (const x of idle) assert.deepEqual([...line(x), x.reopenAmount, x.owner], [0, 0, 0, 0, 0, 0, 0, 0, false])
  const firstIdle = sheet.list.findIndex((x) => x.orderCount === 0 && x.amount === 0 && x.grossAmount === 0)
  assert.ok(sheet.list.slice(0, firstIdle).every((x) => x.orderCount > 0), '有数的人在前')
  assert.ok(sheet.list.slice(firstIdle).every((x) => x.orderCount === 0 && x.amount === 0), '没卖的在后')
  // 导出也列全员
  const res = await fetch(BASE + '/bar/perf/month-export', { headers: { Authorization: 'Bearer ' + lead.token, 'tenant-id': String(lead.tenantId) } })
  assert.ok(xlsxText(Buffer.from(await res.arrayBuffer())).includes('店长'), '导出里有没卖的店长')
  // 上个月（营业日）：这些账号都是这个月才建的，一行都没有
  const today = bizToday()
  const [y, mo] = today.split('-').map(Number)
  const last = new Date(y, mo - 2, 1)
  const lastMonth = `${last.getFullYear()}-${String(last.getMonth() + 1).padStart(2, '0')}`
  assert.deepEqual((await monthSheet(lead, lastMonth)).list, [], '上个月的表里没有这个月才建的账号')
  // 排行不补没卖的人
  assert.ok(!(await board(lead)).list.some((x) => x.userId === lead.userId), '业绩排行只列有数的人')
})

test('⑤ 酒单上删掉的酒：规则页标已删除，保存时自动去掉、回 dropped；新传本店查不到的、别家店的照旧存不进', async () => {
  const cat = s.a.snack
  const lemon = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '柠檬水', price: 2000 }), '建一款临时的酒')
  const products = [{ productId: s.a.macallan, amount: 3000 }, { productId: lemon, amount: 500 }]
  assert.deepEqual((await saveRule(A, { rateBp: 500, products })).dropped, [], '都在酒单上，没有去掉的')
  assert.deepEqual([(await mine(A)).fixedCount, (await board(s.lead)).fixedCount], [2, 2], '规则摘要：指定酒款 2 款')
  ok(await call('DELETE', '/bar/product/delete', { ...A, query: { id: lemon } }), '酒单上删掉柠檬水')
  let r = await rule(A)
  assert.deepEqual(r.products.map((x) => [x.name, x.removed]), [['麦卡伦 12 年', false], ['柠檬水', true]], '规则页照样列着，标已删除')
  // 规则摘要的个数只数还在的，跟店员点开后列的行数一样（核对 D 第 2 轮：原来还数着删掉的柠檬水，写"2 款"、点开只有 1 行）
  assert.deepEqual([(await mine(A)).fixedCount, (await board(s.lead)).fixedCount], [1, 1], '规则摘要：删掉的柠檬水不数')
  // 原样再存一次：柠檬水自动去掉，说一声
  assert.deepEqual((await saveRule(A, { rateBp: 500, products })).dropped, ['柠檬水'])
  r = await rule(A)
  assert.deepEqual(r.products.map((x) => x.name), ['麦卡伦 12 年'], '再取规则，没有它了')
  // 新传进来的、本店查不到的照旧报错：乱填的编号、别家店的酒、上一版里没有的删掉的酒
  const bcat = ok(await post(B, '/bar/category/create', { name: '酒水' }), 'B 店建分类')
  const bgt = ok(await post(B, '/bar/product/create', { categoryId: bcat, name: '金汤力', price: 6800 }), 'B 店建商品')
  const base = [{ productId: s.a.macallan, amount: 3000 }]
  failWith(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: [...base, { productId: 99999999, amount: 100 }] }), COMMISSION_PRODUCT_NOT_EXISTS, '乱填的编号')
  failWith(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: [...base, { productId: bgt, amount: 100 }] }), COMMISSION_PRODUCT_NOT_EXISTS, '别家店的酒')
  failWith(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: [...base, { productId: lemon, amount: 100 }] }), COMMISSION_PRODUCT_NOT_EXISTS,
    '上一版里已经没有的删掉的酒，当成新传的，照旧报错')
  assert.deepEqual((await rule(A)).products.map((x) => x.name), ['麦卡伦 12 年'], '上面那些都没存进去')
})

test('⑥ 客人自助：点单人是空的酒，工作台、员工页、交班单、业绩排行、提成表、出品都不报错，那一行叫"客人自助"、排最后、没有提成', async () => {
  const { zhou, lead } = s
  // 阿杰点两杯金汤力（再改成客人自己扫码点的）、小周点一杯尼格罗尼，收齐结清
  const id = await open(s.jie, s.a.tables[2])
  await place(s.jie, id, [{ productId: s.a.gt, quantity: 2 }])
  await place(zhou, id, [{ productId: s.a.negroni, quantity: 1 }])
  const gt = (await itemsOf(A, id)).find((x) => x.productId === s.a.gt)
  setOrderedByNull(A, gt.id)
  await payAll(zhou, id)
  assert.equal((await info(A, id)).status, 1, '结清了')
  const lastOf = (list) => list[list.length - 1]
  // 老板工作台
  const boss = ok(await get(lead, '/bar/work/boss'), '老板工作台')
  assert.deepEqual([lastOf(boss.staff).userId, lastOf(boss.staff).name, lastOf(boss.staff).amount], [SELF_ORDER, '客人自助', 13600], '客人自助排最后')
  // 员工页（本月业绩）照常打得开
  ok(await get(A, '/bar/staff/list'), '员工页')
  // 交班单
  const report = ok(await get(A, '/bar/shift/current'), '本班交班单').report
  assert.deepEqual([lastOf(report.staff).userId, lastOf(report.staff).name, lastOf(report.staff).amount], [SELF_ORDER, '客人自助', 13600])
  // 业绩排行、提成表：排最后、没有提成
  const b = await board(lead)
  assert.deepEqual([lastOf(b.list).name, lastOf(b.list).selfOrder, lastOf(b.list).amount, lastOf(b.list).commission], ['客人自助', true, 13600, 0])
  const sheet = await monthSheet(lead)
  assert.deepEqual([lastOf(sheet.list).name, lastOf(sheet.list).selfOrder, lastOf(sheet.list).commission], ['客人自助', true, 0])
  // 出品：店员那一栏有"客人自助"那一行
  const out = ok(await get(lead, '/bar/output/board', { range: 'day' }), '出品')
  const self = out.staff.find((x) => x.selfOrder)
  assert.ok(self, '出品里有客人自助那一行')
  assert.deepEqual([self.id, self.name], [SELF_ORDER, '客人自助'])
  // 小周的提成照常：78 元的 5% 是 3.90
  assert.ok((await mine(zhou)).today.rateCommission >= 390)
})

test('① 按分类打折只摊到打了折的那几杯；时段优惠只摊到时段里点的那几杯；提成按摊到的算', async () => {
  const { zhou, jie } = s
  const cat = ok(await post(A, '/bar/promo/create', { name: '招牌 8 折', type: 1, rate: 80, categoryIds: [s.a.sign] }), '建招牌 8 折')
  const happy = ok(await post(A, '/bar/promo/create', { name: '欢乐时光', type: 1, rate: 80, categoryIds: [s.a.sign], startTime: '19:00', endTime: '21:00' }), '建欢乐时光')
  // 一、小周点一杯金汤力 68（招牌），阿杰点一份 30 的坚果（小食），店主用"招牌 8 折"：应收 84.40；小周 54.40、阿杰 30
  const z0 = (await mine(zhou)).today
  const j0 = (await mine(jie)).today
  const id = await open(zhou, s.a.tables[3])
  await place(zhou, id, [{ productId: s.a.gt, quantity: 1 }])
  await place(jie, id, [{ productId: s.a.nuts, quantity: 1 }])
  ok(await post(A, '/bar/promo/apply', { orderId: id, promoId: cat }), '用招牌 8 折')
  assert.equal((await info(A, id)).payable, 8440)
  await payAll(zhou, id)
  let z1 = (await mine(zhou)).today
  let j1 = (await mine(jie)).today
  assert.deepEqual([z1.amount - z0.amount, z1.rateCommission - z0.rateCommission], [5440, 272], '小周：打了折的那杯 54.40，提成 2.72')
  assert.deepEqual([j1.amount - j0.amount, j1.rateCommission - j0.rateCommission], [3000, 150], '阿杰：没打折的坚果整份 30，提成 1.50')
  // 二、时段优惠：小周那一轮 19:30 点的（时段里），阿杰那一轮 22:00 点的（时段外），都是一杯金汤力：只打小周那一杯
  const id2 = await open(zhou, s.a.tables[4])
  await place(zhou, id2, [{ productId: s.a.gt, quantity: 1 }])
  await place(jie, id2, [{ productId: s.a.gt, quantity: 1 }])
  const batches = (await detail(A, id2)).batches
  const day = bizToday()
  setBatchTime(A, batches[0].id, `${day} 19:30`, day)
  setBatchTime(A, batches[1].id, `${day} 22:00`, day)
  ok(await post(A, '/bar/promo/apply', { orderId: id2, promoId: happy }), '用欢乐时光')
  assert.equal((await info(A, id2)).payable, 5440 + 6800, '只打时段里点的那一杯')
  await payAll(zhou, id2)
  const z2 = (await mine(zhou)).today
  const j2 = (await mine(jie)).today
  assert.deepEqual([z2.amount - z1.amount, z2.rateCommission - z1.rateCommission], [5440, 272])
  assert.deepEqual([j2.amount - j1.amount, j2.rateCommission - j1.rateCommission], [6800, 340], '时段外点的那一杯整份')
  // 工作台跟提成表一个数
  const boss = ok(await get(s.lead, '/bar/work/boss'), '老板工作台')
  const bd = await board(s.lead)
  assert.deepEqual(amounts(boss.staff), amounts(bd.list))
})

test('④ 第一次设规则选"本月已结的单也算"：之前结的单有了提成；上个月的不受影响；存过规则以后不能再选', async () => {
  // 单独一家店（C）：从没存过规则
  const c = await setup(C, 4)
  const jie = await addStaff(C, '阿杰', {})
  await setModules(ctx.root, C, ['perf'])
  assert.deepEqual([(await rule(C)).canBackdate, (await rule(C)).backdated], [false, false], '本月还没结过单：不能选')
  // 1. "上个月最后一天"（班 1）：阿杰一杯金汤力，结清，交班；把那一班和那次结清挪到上个月最后一天
  const x = await open(jie, c.tables[0])
  await place(jie, x, [{ productId: c.gt, quantity: 1 }])
  await payAll(C, x)
  const shift1 = await currentShiftId(C)
  ok(await post(C, '/bar/shift/close', { shiftId: shift1, cashCounted: 6800 }), '交班')
  const today = bizToday()
  const L = addDays(today.slice(0, 8) + '01', -1)
  const settleX = ok(await get(C, '/bar/order/closed-list'), '今日订单').find((r) => r.id === x && r.kind === 'settle').settleId
  setShiftBizDate(C, shift1, L)
  setSettleBizDate(C, settleX, L)
  sql(`update bar_payment set biz_date = '${L}' where tenant_id = ${Number(C.tenantId)} and order_id = ${Number(x)}`)
  // 规则按每张单第一次结清的那一刻挑、库里时间只存到秒：等过一秒再开下一班，免得上一单的结清和下一班的开班落在同一秒（真开店不会这么快）
  await sleep(1100)
  // 2. 本月（今天，自动开班 2）：阿杰一杯金汤力，结清
  const y = await open(jie, c.tables[1])
  await place(jie, y, [{ productId: c.gt, quantity: 1 }])
  await payAll(C, y)
  assert.equal((await mine(jie)).today.commission, 0, '还没设规则，没有提成')
  // 3. 能选了：只对店主
  let r = await rule(C)
  assert.deepEqual([r.canBackdate, r.backdated], [true, false], '从没存过规则、本月有结清的单：店主能选')
  assert.equal((await rule(jie)).canBackdate, false, '店员看规则：不能选')
  // 4. 选"本月已结的单也算"保存：本月前面结的单马上有提成（不用等），上个月那一单不受影响
  assert.deepEqual(ok(await post(C, '/bar/perf/rule-save', { rateBp: 500, products: [], fromMonthStart: true }), '保存规则').dropped, [])
  r = await rule(C)
  assert.deepEqual([r.rateBp, r.canBackdate, r.backdated], [500, false, true], '存过了：不能再选，这一版标着从 1 号算起')
  assert.deepEqual([(await mine(jie)).month.amount, (await mine(jie)).month.commission], [6800, 340], '本月那一单 5%')
  const lastSheet = await monthSheet(C, L.slice(0, 7))
  const xl = lastSheet.list.find((l) => l.userId === jie.userId)
  assert.deepEqual([xl.amount, xl.commission], [6800, 0], '上个月那一单不受影响')
  // 5. 存过规则以后再带这个选项：报错
  failWith(await post(C, '/bar/perf/rule-save', { rateBp: 600, products: [], fromMonthStart: true }), COMMISSION_BACKDATE_DENIED, '第二次不行')
  assert.equal((await rule(C)).rateBp, 500, '没存进去')
})

test('⑧ 比例只收 0 到 50%、半个点一档：5001、25、负数存不进；0、50、5000 存得进', async () => {
  await setModules(ctx.root, B, ['perf'])
  for (const rateBp of [5001, 25, 10000, -50, 549]) {
    failWith(await post(B, '/bar/perf/rule-save', { rateBp, products: [] }), COMMISSION_RATE_INVALID, `比例 ${rateBp}`)
  }
  for (const rateBp of [0, 50, 5000]) ok(await post(B, '/bar/perf/rule-save', { rateBp, products: [] }), `比例 ${rateBp}`)
  assert.equal((await rule(B)).rateBp, 5000)
})

test('⑨ 这一版规则从哪个营业日起（店员手机上"11月30日起"）：按营业日，班没交、过了早上 6 点才改的算开班那天；没有班时按往前推 6 小时', async () => {
  // B 店在 ⑧ 开通过、存过规则。开一班，把它的营业日改成昨天：当作昨晚开的班一直没交，过了早上 6 点店主改规则
  ok(await post(B, '/bar/shift/open', { floatAmount: 0 }), '开班')
  const shiftId = await currentShiftId(B)
  const yesterday = addDays(bizToday(), -1)
  setShiftBizDate(B, shiftId, yesterday)
  await saveRule(B, { rateBp: 600, products: [] })
  let r = await rule(B)
  assert.deepEqual([r.rateBp, r.effectiveDate], [600, yesterday], '生效那一刻那一班的营业日（不是日历上的今天）')
  // 交了班再改：那一刻没有班，按那一刻往前推 6 小时的日期
  ok(await post(B, '/bar/shift/close', { shiftId, cashCounted: 0 }), '交班')
  await saveRule(B, { rateBp: 700, products: [] })
  r = await rule(B)
  assert.deepEqual([r.rateBp, r.effectiveDate], [700, bizToday()], '没有班：往前推 6 小时的日期')
})

test('⑦ 一个算法两边一样：分类优惠、时段优惠、按杯退款、按比例退款、反结账、有套餐加分类优惠加代金券，工作台、员工页、交班单、排行、提成表每个人的业绩都相等', async () => {
  // 单独一家店（E），数都在今天、同一班
  const e = await setup(E, 8)
  const zhou = await addStaff(E, '小周', { canVoid: true, canGift: true, discountFloor: 10, canRefund: true, canShift: true })
  const jie = await addStaff(E, '阿杰', {})
  await setModules(ctx.root, E, ['perf', 'promo', 'output'])
  const setId = await addGroupon(E, { platform: MEITUAN, type: SET, name: '双人特调', price: 9900, contents: [{ qty: 1, productIds: [e.gt] }, { qty: 1, productIds: [e.nuts] }] })
  const voucherId = await addGroupon(E, { platform: MEITUAN, type: VOUCHER, name: '58 代 100', price: 5800, face: 10000 })
  await saveRule(E, { rateBp: 500, products: [{ productId: e.macallan, amount: 3000 }], groupons: [{ grouponId: setId, amount: 1000 }] })
  const cat = ok(await post(E, '/bar/promo/create', { name: '招牌 8 折', type: 1, rate: 80, categoryIds: [e.sign] }), '建招牌 8 折')
  const happy = ok(await post(E, '/bar/promo/create', { name: '欢乐时光', type: 1, rate: 80, categoryIds: [e.sign], startTime: '19:00', endTime: '21:00' }), '建欢乐时光')
  const day = bizToday()

  // 1. 分类优惠：小周金汤力、阿杰坚果
  const o1 = await open(zhou, e.tables[0])
  await place(zhou, o1, [{ productId: e.gt, quantity: 1 }])
  await place(jie, o1, [{ productId: e.nuts, quantity: 1 }])
  ok(await post(E, '/bar/promo/apply', { orderId: o1, promoId: cat }), '用招牌 8 折')
  await payAll(zhou, o1)
  // 2. 时段优惠：小周那一轮在时段里，阿杰那一轮在时段外
  const o2 = await open(zhou, e.tables[1])
  await place(zhou, o2, [{ productId: e.gt, quantity: 1 }])
  await place(jie, o2, [{ productId: e.negroni, quantity: 1 }])
  const b2 = (await detail(E, o2)).batches
  setBatchTime(E, b2[0].id, `${day} 19:30`, day)
  setBatchTime(E, b2[1].id, `${day} 22:00`, day)
  ok(await post(E, '/bar/promo/apply', { orderId: o2, promoId: happy }), '用欢乐时光')
  await payAll(zhou, o2)
  // 3. 按杯退款：阿杰一瓶麦卡伦、小周一杯金汤力，结清后只退小周那杯金汤力
  const o3 = await open(jie, e.tables[2])
  await place(jie, o3, [{ productId: e.macallan, quantity: 1 }])
  await place(zhou, o3, [{ productId: e.gt, quantity: 1 }])
  const pay3 = await payAll(zhou, o3)
  const gt3 = (await itemsOf(E, o3)).find((x) => x.productId === e.gt)
  ok(await post(zhou, '/bar/pay/refund', { paymentId: pay3, amount: 6800, reason: '不好喝', requestId: rid(), lines: [{ itemId: gt3.id, quantity: 1 }] }), '按杯退金汤力')
  // 4. 按比例退款：阿杰金汤力、小周坚果，结清后按比例退 20
  const o4 = await open(jie, e.tables[3])
  await place(jie, o4, [{ productId: e.gt, quantity: 1 }])
  await place(zhou, o4, [{ productId: e.nuts, quantity: 1 }])
  const pay4 = await payAll(zhou, o4)
  ok(await post(zhou, '/bar/pay/refund', { paymentId: pay4, amount: 2000, reason: '客人不满意', requestId: rid(), prorate: true }), '按比例退 20')
  // 5. 反结账：阿杰两杯尼格罗尼，结清后反结账打 9 折，退差价再结清
  const o5 = await open(jie, e.tables[4])
  await place(jie, o5, [{ productId: e.negroni, quantity: 2 }])
  const pay5 = await payAll(zhou, o5)
  ok(await post(E, '/bar/order/reopen', { orderId: o5 }), '反结账')
  ok(await post(E, '/bar/pay/discount', { orderId: o5, discountRate: 90, reduceAmount: 0 }), '9 折')
  ok(await post(E, '/bar/pay/refund', { paymentId: pay5, amount: 1560, reason: '改单退差价', requestId: rid() }), '退差价')
  if ((await info(E, o5)).status !== 1) ok(await post(E, '/bar/pay/settle', { orderId: o5 }), '结清')
  // 6. 有套餐加分类优惠加代金券：阿杰一份双人特调；小周两杯金汤力一份坚果，用招牌 8 折，单点用一张 58 代 100，套餐收券，剩下收现金
  const o6 = await open(jie, e.tables[5])
  await place(jie, o6, [{ grouponId: setId, quantity: 1 }])
  await place(zhou, o6, [{ productId: e.gt, quantity: 2 }, { productId: e.nuts, quantity: 1 }])
  ok(await post(E, '/bar/promo/apply', { orderId: o6, promoId: cat }), '用招牌 8 折')
  ok(await payGroupon(zhou, { orderId: o6, type: VOUCHER, grouponId: voucherId, count: 1 }), '收代金券')
  const setRow = (await itemsOf(E, o6)).find((x) => x.kind === 1)
  ok(await payGroupon(zhou, { orderId: o6, type: SET, itemId: setRow.id, count: 1 }), '收套餐券')
  if ((await info(E, o6)).status !== 1) await payAll(zhou, o6)
  assert.equal((await info(E, o6)).status, 1, '结清了')

  // 几处每个人的业绩都相等
  const boss = amounts(ok(await get(E, '/bar/work/boss'), '老板工作台').staff)
  const staffPage = Object.fromEntries(ok(await get(E, '/bar/staff/list'), '员工页').filter((x) => x.monthAmount).map((x) => [x.userId, x.monthAmount]))
  const shift = amounts(ok(await get(E, '/bar/shift/current'), '交班单').report.staff)
  const bd = amounts((await board(E)).list)
  const sheet = amounts((await monthSheet(E)).list.filter((x) => x.orderCount !== 0 || x.amount !== 0))
  const mineOf = async (who) => (await mine(who)).today.amount
  assert.deepEqual(boss, bd, '工作台 = 业绩排行')
  assert.deepEqual(shift, bd, '交班单 = 业绩排行')
  assert.deepEqual(sheet, bd, '提成表 = 业绩排行')
  assert.deepEqual(staffPage, Object.fromEntries(Object.entries(bd).filter(([, v]) => v)), '员工页本月业绩 = 业绩排行')
  assert.equal(await mineOf(zhou), bd[zhou.userId])
  assert.equal(await mineOf(jie), bd[jie.userId])
  assert.equal(ok(await get(zhou, '/bar/work/mine'), '我的本班').amount, bd[zhou.userId], '店员工作台本班 = 提成表')
  // 按杯退的那一笔只扣了小周：提成表的扣回明细里那一笔只有小周
  const refunds3 = (await monthSheet(E)).deductions.filter((d) => d.kind === 'refund' && d.orderId === o3)
  assert.deepEqual(refunds3.map((d) => [d.userId, d.amount, d.commission]), [[zhou.userId, 6800, 340]], '按杯退金汤力：只扣小周 68、提成 3.40')
})
