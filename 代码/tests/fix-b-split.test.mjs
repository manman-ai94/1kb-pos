// 整改 B：拆开"看全店的数"、人人能沽清、"每人卖了多少"收进业绩和提成模块。
// 重点：只开"看营业数"的、只开"看账和提成"的、都没开的、店主，各能看什么；关掉业绩和提成以后每个人的业绩去了哪；
// 沽清人人能点、下架要后台管理、下架的沽清不了；别家店碰不到。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, currentShiftId, bizToday, BASE } from './lib.mjs'

let ctx, A, B, li, kuaiji, jie
const t = {}
const p = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
const PERM_DENIED = 1100007000
const MODULE_OFF = 1100009000
const PRODUCT_NOT_EXISTS = 1100001000
const PRODUCT_NOT_ON_SALE = 1100004005
const PRODUCT_OFF_SHELF = 1100007027
// @PreAuthorize 没过（后台管理那道门）底座回 403
const FORBIDDEN = 403
const CASH = 3
const ALL = ['wine', 'perf', 'output', 'ledger', 'digest', 'promo']

// 导出月度提成表：成功回表格文件，失败回 JSON
const exportMonth = async (who) => {
  const res = await fetch(BASE + '/bar/perf/month-export', { headers: { Authorization: 'Bearer ' + who.token, 'tenant-id': String(who.tenantId) } })
  if (/spreadsheetml/.test(res.headers.get('content-type') || '')) return { code: 0, size: (await res.arrayBuffer()).byteLength }
  return res.json()
}
const lineOf = (board, who) => board.list.find((l) => l.userId === who.id)
const commission = (l) => [l.rateCommission, l.fixedCommission, l.fixedQuantity, l.clawback, l.reopenCommission, l.commission]
const NO_COMMISSION = [null, null, null, null, null, null]
const digest = async (who) => ok(await get(who, '/bar/digest/get', { date: bizToday() }), '取今天的小结')

before(async () => {
  ctx = await createShops(['A', 'B'], '拆权限测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ALL)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 4, seats: 4 }), '建桌台')
  ids.forEach((id, i) => (t['a' + (i + 1)] = id))
  const cat = ok(await post(A, '/bar/category/create', { name: '酒水' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建商品')
  p.macallan = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '麦卡伦 12 年', price: 128000 }), '建商品')
  // 全店 5%，麦卡伦每瓶提 30 元。新规则过一两秒才生效，等它生效再结单
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: [{ productId: p.macallan, amount: 3000 }] }), '保存提成规则')
  await sleep(2100)
  // 三个人：小李只开"看营业数"，会计只开"看账和提成"，阿杰什么都没开
  li = await addStaff(A, '小李', { canSeeSales: true })
  kuaiji = await addStaff(A, '会计', { canSeeBooks: true })
  jie = await addStaff(A, '阿杰', {})

  // 阿杰点 1 瓶麦卡伦、1 杯金汤力（1348 元），小李点 1 杯金汤力（68 元），店主收现金收齐。阿杰记一笔冰块 50 元。然后交班
  const o1 = ok(await post(jie, '/bar/order/open', { tableId: t.a1, guests: 2, staffId: jie.userId }), '开台')
  ok(await post(jie, '/bar/order/place', { orderId: o1, items: [{ productId: p.macallan, quantity: 1 }, { productId: p.gt, quantity: 1 }] }), '阿杰点单')
  ok(await post(A, '/bar/pay/pay', { orderId: o1, method: CASH, amount: 134800 }), '收现金')
  const o2 = ok(await post(li, '/bar/order/open', { tableId: t.a2, guests: 2, staffId: li.userId }), '开台')
  ok(await post(li, '/bar/order/place', { orderId: o2, items: [{ productId: p.gt, quantity: 1 }] }), '小李点单')
  ok(await post(A, '/bar/pay/pay', { orderId: o2, method: CASH, amount: 6800 }), '收现金')
  ok(await post(jie, '/bar/ledger/expense-add', { amount: 5000, category: 2, note: '冰块' }), '阿杰记一笔冰块')
  t.shift = await currentShiftId(A)
  ok(await post(A, '/bar/shift/close', { shiftId: t.shift, cashCounted: 141600 }), '交班')
})
after(async () => { await ctx.cleanup() })

test('只开"看营业数"：工作台、出品、小结、排行、交班记录、今日明细能看；账和提成看不了，小结里没有账，排行、规则里没有提成', async () => {
  const boss = ok(await get(li, '/bar/work/boss'), '老板工作台')
  assert.equal(boss.today, 141600)
  assert.deepEqual(boss.staff.map((s) => [s.name, s.amount]), [['阿杰', 134800], ['小李', 6800]], '开通了业绩和提成，看得到每个人的业绩')
  assert.equal(ok(await get(li, '/bar/output/board'), '出品').quantity, 3)
  const d = await digest(li)
  assert.equal(d.lines[0], '收了 1,416 元，结了 2 单，平均一单 708 元。')
  assert.ok(!d.lines.some((l) => l.includes('花了')), `没有账的那两句：${d.lines.join(' / ')}`)
  assert.ok(d.lines.includes('阿杰卖得最多，1,348 元。'), d.lines.join(' / '))
  assert.deepEqual([d.income, d.expense, d.balance], [141600, null, null], '支出、结余也是空')
  failWith(await get(li, '/bar/ledger/summary'), PERM_DENIED, '看不了记账的三个数')
  failWith(await get(li, '/bar/ledger/entries'), PERM_DENIED, '看不了每一笔开销')
  const b = ok(await get(li, '/bar/perf/board'), '业绩排行')
  assert.deepEqual([lineOf(b, jie).amount, lineOf(b, li).amount, b.total.amount], [134800, 6800, 141600], '业绩照给')
  for (const l of [...b.list, b.total]) assert.deepEqual(commission(l), NO_COMMISSION, '提成那几栏是空')
  failWith(await get(li, '/bar/perf/month'), PERM_DENIED, '看不了月度提成表')
  failWith(await exportMonth(li), PERM_DENIED, '导不出提成表')
  const rule = ok(await get(li, '/bar/perf/rule'), '提成规则')
  assert.deepEqual(rule.products.map((x) => [x.name, x.amount, x.monthQuantity, x.monthCommission]), [['麦卡伦 12 年', 3000, 1, null]], '有售出，没有提成')
  assert.ok(ok(await get(li, '/bar/shift/list'), '交班记录').some((s) => s.id === t.shift))
  assert.equal(ok(await get(li, '/bar/shift/get', { id: t.shift }), '交了的交班单').report.received, 141600)
  ok(await get(li, '/bar/order/day-log'), '今日订单里的退送、退款')
})

test('只开"看账和提成"：记账、月度提成表能看；工作台、出品、小结、排行、交班记录、今日明细看不了', async () => {
  const s = ok(await get(kuaiji, '/bar/ledger/summary'), '记账')
  assert.deepEqual([s.today.income, s.today.expense, s.today.balance], [141600, 5000, 136600])
  assert.deepEqual(ok(await get(kuaiji, '/bar/ledger/entries'), '每一笔开销').map((e) => [e.amount, e.note]), [[5000, '冰块']])
  const m = ok(await get(kuaiji, '/bar/perf/month'), '月度提成表')
  assert.deepEqual([lineOf(m, jie).amount, lineOf(m, jie).commission, lineOf(m, li).commission], [134800, 3340, 340], '麦卡伦 30 元加金汤力的 5%')
  const file = await exportMonth(kuaiji)
  assert.equal(file.code, 0, `导出提成表失败：${file.code} ${file.msg}`)
  assert.ok(file.size > 2000)
  const rule = ok(await get(kuaiji, '/bar/perf/rule'), '提成规则')
  assert.deepEqual(rule.products.map((x) => [x.monthQuantity, x.monthCommission]), [[null, 3000]], '有提成，没有售出')
  failWith(await get(kuaiji, '/bar/work/boss'), PERM_DENIED, '老板工作台')
  failWith(await get(kuaiji, '/bar/output/board'), PERM_DENIED, '出品')
  failWith(await get(kuaiji, '/bar/digest/get', { date: bizToday() }), PERM_DENIED, '小结')
  failWith(await get(kuaiji, '/bar/perf/board'), PERM_DENIED, '业绩排行')
  failWith(await get(kuaiji, '/bar/shift/list'), PERM_DENIED, '交班记录')
  failWith(await get(kuaiji, '/bar/shift/get', { id: t.shift }), PERM_DENIED, '交了的交班单')
  failWith(await get(kuaiji, '/bar/order/day-log'), PERM_DENIED, '今日订单里的退送、退款')
})

test('两样都没开：上面这些全看不了；提成规则照样能看，没有售出也没有提成', async () => {
  const gets = [
    ['/bar/work/boss'], ['/bar/output/board'], ['/bar/digest/get', { date: bizToday() }],
    ['/bar/ledger/summary'], ['/bar/ledger/entries'], ['/bar/perf/board'], ['/bar/perf/month'],
    ['/bar/shift/list'], ['/bar/shift/get', { id: t.shift }], ['/bar/order/day-log']
  ]
  for (const [path, query] of gets) failWith(await get(jie, path, query), PERM_DENIED, `阿杰看 ${path}`)
  failWith(await exportMonth(jie), PERM_DENIED, '导不出提成表')
  const rule = ok(await get(jie, '/bar/perf/rule'), '提成规则')
  assert.deepEqual(rule.products.map((x) => [x.amount, x.monthQuantity, x.monthCommission]), [[3000, null, null]])
  ok(await get(jie, '/bar/perf/mine'), '自己的业绩提成照样能看')
})

test('店主全能看：小结里有账，排行、规则里有提成，员工名单有本月业绩', async () => {
  assert.equal(ok(await get(A, '/bar/work/boss'), '老板工作台').staff.length, 2)
  assert.equal(ok(await get(A, '/bar/output/board'), '出品').quantity, 3)
  const d = await digest(A)
  // 整改 E 起支出那句后面接本月累计；这家测试店今天才开始用，本月累计就是今天这一天，同一个数不说两遍（不接那半句）
  assert.ok(d.lines.includes('花了 50 元，这一天净剩 1,366 元。'), d.lines.join(' / '))
  assert.ok(d.lines.includes('阿杰卖得最多，1,348 元。'), d.lines.join(' / '))
  assert.deepEqual([d.expense, d.balance], [5000, 136600])
  ok(await get(A, '/bar/ledger/summary'), '记账')
  ok(await get(A, '/bar/ledger/entries'), '每一笔开销')
  const b = ok(await get(A, '/bar/perf/board'), '业绩排行')
  assert.deepEqual(commission(lineOf(b, jie)), [340, 3000, 1, 0, 0, 3340], '排行里有提成')
  ok(await get(A, '/bar/perf/month'), '月度提成表')
  assert.equal((await exportMonth(A)).code, 0, '导出提成表')
  const rule = ok(await get(A, '/bar/perf/rule'), '提成规则')
  assert.deepEqual(rule.products.map((x) => [x.monthQuantity, x.monthCommission]), [[1, 3000]])
  ok(await get(A, '/bar/shift/list'), '交班记录')
  ok(await get(A, '/bar/order/day-log'), '今日明细')
  const list = ok(await get(A, '/bar/staff/list'), '员工名单')
  assert.deepEqual([list.find((s) => s.userId === jie.id).monthAmount, list.find((s) => s.userId === li.id).monthAmount], [134800, 6800])
})

test('关掉业绩和提成：我的业绩用不了，工作台、员工名单、小结里没有每个人卖了多少；交班单上照有', async () => {
  await setModules(ctx.root, A, ['perf'], false)
  failWith(await get(jie, '/bar/work/mine'), MODULE_OFF, '工作台上我的业绩')
  failWith(await get(A, '/bar/work/mine'), MODULE_OFF, '店主也一样')
  const boss = ok(await get(A, '/bar/work/boss'), '老板工作台')
  assert.deepEqual([boss.today, boss.orderCount, boss.staff], [141600, 2, []], '实收、单数照常，每个人的业绩是空的')
  const list = ok(await get(A, '/bar/staff/list'), '员工名单')
  assert.ok(list.length >= 4 && list.every((s) => s.monthAmount == null), '本月业绩是空')
  const d = await digest(A)
  assert.ok(!d.lines.some((l) => l.includes('卖得最多')), `不写谁卖得最多：${d.lines.join(' / ')}`)
  assert.ok(d.lines.includes('花了 50 元，这一天净剩 1,366 元。'), '别的句子照写')
  const shift = ok(await get(A, '/bar/shift/get', { id: t.shift }), '交班单')
  assert.deepEqual(shift.report.staff.map((x) => [x.name, x.amount, x.orderCount]), [['阿杰', 134800, 1], ['小李', 6800, 1]], '交班单上每个人卖了多少照有')
  assert.equal(ok(await get(li, '/bar/shift/get', { id: t.shift }), '小李看交班单').report.staff.length, 2)
  await setModules(ctx.root, A, ['perf'])
  assert.equal(ok(await get(A, '/bar/work/boss'), '老板工作台').staff.length, 2, '开回来又有了')
  assert.deepEqual(ok(await get(jie, '/bar/work/mine'), '工作台上我的业绩').amount, 0, '开回来能用了（交了班，本班是 0）')
})

test('沽清：什么权限都没有的阿杰能沽清、能恢复，沽清了点不了；下架要后台管理，下架的沽清不了；别家店碰不到', async () => {
  const status = async (id) => ok(await get(A, '/bar/product/get', { id }), '取商品').status
  ok(await post(jie, '/bar/product/sold-out', { id: p.gt, soldOut: true }), '阿杰沽清金汤力')
  assert.equal(await status(p.gt), 1)
  ok(await post(jie, '/bar/product/sold-out', { id: p.gt, soldOut: true }), '再点一次沽清也没事')
  assert.equal(await status(p.gt), 1)
  const id = ok(await post(jie, '/bar/order/open', { tableId: t.a3, guests: 2, staffId: jie.userId }), '开台')
  failWith(await post(jie, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 1 }] }), PRODUCT_NOT_ON_SALE, '沽清的酒点不了')
  ok(await post(jie, '/bar/product/sold-out', { id: p.gt, soldOut: false }), '阿杰恢复在售')
  assert.equal(await status(p.gt), 0)
  ok(await post(jie, '/bar/order/place', { orderId: id, items: [{ productId: p.gt, quantity: 1 }] }), '恢复了就能点')
  // 下架要后台管理；下架的不能靠沽清、恢复在售改回来
  failWith(await put(jie, '/bar/product/update-status', { id: p.gt, status: 2 }), FORBIDDEN, '阿杰下架不了')
  failWith(await put(li, '/bar/product/update-status', { id: p.gt, status: 1 }), FORBIDDEN, '能看营业数也改不了状态')
  assert.equal(await status(p.gt), 0)
  ok(await put(A, '/bar/product/update-status', { id: p.gt, status: 2 }), '店主下架')
  failWith(await post(jie, '/bar/product/sold-out', { id: p.gt, soldOut: true }), PRODUCT_OFF_SHELF, '下架的沽清不了')
  failWith(await post(jie, '/bar/product/sold-out', { id: p.gt, soldOut: false }), PRODUCT_OFF_SHELF, '下架的也不能"恢复在售"')
  assert.equal(await status(p.gt), 2, '还是下架')
  // 别家店的、没有的
  failWith(await post(B, '/bar/product/sold-out', { id: p.macallan, soldOut: true }), PRODUCT_NOT_EXISTS, 'B 店沽清不了 A 店的酒')
  assert.equal(await status(p.macallan), 0, 'A 店那款还是在售')
  failWith(await post(jie, '/bar/product/sold-out', { id: 99999999, soldOut: true }), PRODUCT_NOT_EXISTS, '没有这款酒')
  assert.notEqual((await post(jie, '/bar/product/sold-out', { id: p.macallan })).code, 0, '要说清沽清还是在售')
  assert.equal(await status(p.macallan), 0)
})
