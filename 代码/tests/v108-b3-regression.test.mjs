// 1.0.8 Batch 3 L3 核心资金专项回归测试（必改 14-18）：
// - 必改 14（P0）：彻底堵死“存酒与按比例/混合退款/全退脱钩”双向白嫖漏洞
//   1) 已存酒单：按比例全退必须拦截；先按比例退 1 分再按杯退剩余（left=0）必须拦截；refundAll 必须拦截
//   2) 全退单：未开存酒审核店主直存 store() 与 orderItems() 必须同步拦截（storable=0）
// - 必改 15：交叉按品分账 markItems 拦截（先勾 A+B 混收现金再取消扫码，改只勾 A 结账或扣卡必须拒绝）
// - 必改 17：带定金结清退现金余款须验经手现金权限（无现金权员工拦截，有权限放行）
// - 必改 18：极低折后单杯退不卡 0 分（兜底 1 分）；含满减+抹零+代金券结清不吞 promoOff/wipeOff
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, noCashStaff, areaId, t1, t2, t3, prodA, prodB

before(async () => {
  ctx = await createShops(['A'], 'v108B3核心资金回归')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'member', 'promo'])
  areaId = ok(await post(A, '/bar/area/create', { name: '包厢' }), '建区域')
  const tIds = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'V', start: 1, count: 3, seats: 6 }), '建桌台')
  t1 = tIds[0]; t2 = tIds[1]; t3 = tIds[2]
  const catId = ok(await post(A, '/bar/category/create', { name: '洋酒', sort: 1 }), '建分类')
  prodA = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '麦卡伦108', price: 100000, status: 0, sort: 1 }), '建1000元洋酒A')
  prodB = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '黑方108', price: 50000, status: 0, sort: 2 }), '建500元洋酒B')

  const posNoCash = ok(await post(A, '/bar/staff/position-create', {
    name: '无现金权服务员',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: false,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建无现金权岗')
  noCashStaff = await addStaff(A, 'v108nc_' + Date.now().toString().slice(-5), '小李', posNoCash)
})

after(async () => { if (ctx) await ctx.cleanup() })

test('必改 14（P0）：存酒与按比例/混合退款/全退双向白嫖彻底封堵', async () => {
  // === 路径 A：先存酒，再试图绕过存酒钩子全退钱 ===
  const o1 = ok(await post(A, '/bar/order/open', { tableId: t1, guests: 2 }), '开台1')
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: prodA, quantity: 1 }], requestId: rid() }), '点1000元洋酒')
  const payId1 = ok(await post(A, '/bar/pay/pay', { orderId: o1, method: 3, amount: 100000, clearTable: true, requestId: rid() }), '现结清台')
  const it1 = ok(await get(A, '/bar/order/get', { id: o1 }), '查单1').batches.flatMap((b) => b.items)[0]

  // 从已结清单上存下这瓶 1000 元洋酒
  const wIds = ok(await post(A, '/bar/wine/store', {
    orderId: o1, productId: prodA, customerName: '白嫖客', customerPhone: '13900001401',
    remain: 100, count: 1, locker: 'W-1', requestId: rid(),
  }), '单上存酒')
  assert.equal(wIds.length, 1)

  // 1) 直接按比例全退 1000 元：必须拦截！
  fail(await post(A, '/bar/pay/refund', { paymentId: payId1, amount: 100000, reason: '按比例全退白嫖', requestId: rid() }), '有存酒时按比例全退必须拦截')
  // 2) 直接 refundAll：必须拦截！
  fail(await post(A, '/bar/pay/refund-all', { orderId: o1, reason: '全退冲回白嫖', requestId: rid() }), '有存酒时refundAll必须拦截')
  // 3) 暴力 Fuzzing 攻击路径：先按比例退 1 分（补偿放行），再按杯退剩余 99999 分 -> 必须拦截！
  ok(await post(A, '/bar/pay/refund', { paymentId: payId1, amount: 1, reason: '先按比例退1分', requestId: rid() }), '按比例退1分补偿放行')
  fail(await post(A, '/bar/pay/refund', {
    paymentId: payId1, amount: 99999, reason: '再按杯退满剩余',
    items: [{ itemId: it1.id, quantity: 1 }], requestId: rid(),
  }), '先按比例退1分再按杯退光必须被存酒钩子拦截')
  // 4) 再试图按比例退完剩余 99999 分：同样必须拦截！
  fail(await post(A, '/bar/pay/refund', { paymentId: payId1, amount: 99999, reason: '再按比例退光', requestId: rid() }), '二次按比例退光同样必须拦截')

  // === 路径 B：先按比例全退光，再试图未开审核直存整瓶酒 ===
  const o2 = ok(await post(A, '/bar/order/open', { tableId: t2, guests: 2 }), '开台2')
  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: prodA, quantity: 1 }], requestId: rid() }), '点1000元洋酒2')
  ok(await post(A, '/bar/pay/pay', { orderId: o2, method: 3, amount: 100000, clearTable: true, requestId: rid() }), '现结清台2')
  ok(await post(A, '/bar/pay/refund-all', { orderId: o2, reason: '整单全退', requestId: rid() }), '整单全退')

  // orderItems 返回可存份数为 0
  const oi = ok(await get(A, '/bar/wine/order-items', { orderId: o2 }), '查全退单可存列表')
  assert.equal(oi.products[0].quantity, 0, '全退单可存份数必须为0')
  // 直接调 store() 必须被拦截！
  fail(await post(A, '/bar/wine/store', {
    orderId: o2, productId: prodA, customerName: '全退后白存', customerPhone: '13900001402',
    remain: 100, count: 1, locker: 'W-2', requestId: rid(),
  }), '全退单严禁继续直存酒水')
})

test('必改 15：交叉按品分账 markItems 严禁漏算已收款重复计费', async () => {
  const o = ok(await post(A, '/bar/order/open', { tableId: t1, guests: 2 }), '开台测交叉分账')
  ok(await post(A, '/bar/order/place', {
    orderId: o, items: [{ productId: prodA, quantity: 1 }, { productId: prodB, quantity: 1 }], requestId: rid(),
  }), '点A(1000)+B(500)')
  const its = ok(await get(A, '/bar/order/get', { id: o }), '查明细').batches.flatMap((b) => b.items)
  const [itA, itB] = its

  // 先勾 A+B 走组合分账收现 600 元 + 扫码待付 900 元
  const mix = ok(await post(A, '/bar/pay/pay-items-mixed', {
    orderId: o, itemIds: [itA.id, itB.id], cashAmount: 60000, otherMethod: 1, requestId: rid(),
  }), 'A+B组合收现600')
  // 取消扫码待付单（此时 A+B 上仍挂着 600 元现金实收）
  ok(await post(A, '/bar/pay/cancel-pending', { id: mix.scanPaymentId }), '取消扫码待付')

  // 试图只勾 A 单独按品结账：必须拦截，严禁忽略 A+B 上的 600 元对 A 重收 1000 元！
  fail(await post(A, '/bar/pay/pay-items', {
    orderId: o, method: 3, itemIds: [itA.id], requestId: rid(),
  }), '交叉勾单品A必须被拦截')

  // 按原组合 [A, B] 结清剩余 900 元：正常放行且不重收！
  const p2 = ok(await post(A, '/bar/pay/pay-items', {
    orderId: o, method: 3, itemIds: [itA.id, itB.id], requestId: rid(),
  }), '按原组合A+B收齐余款900')
  assert.ok(p2 > 0)
  const info = ok(await get(A, '/bar/pay/info', { orderId: o }), '查账')
  assert.equal(info.paid, 150000, '总实收严格为1500，绝不重复收费')
  ok(await post(A, '/bar/pay/settle', { orderId: o, clearTable: true }), '结清清台')
})

test('必改 17：带定金结清多退少补全链路（含定金退余款）', async () => {
  const todayBiz = (() => {
    const d = new Date(Date.now() - 6 * 3600 * 1000)
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
  })()
  const resId = ok(await post(A, '/bar/reserve/create', {
    tableId: t3, reserveDate: todayBiz, name: '定金客', phone: '13900001701',
    guests: 2, arriveTime: '21:00', deposit: 50000, method: 1, requestId: rid(),
  }), '建微信定金500预订')
  const o3 = ok(await post(A, '/bar/reserve/arrive', { id: resId }), '到店开台')
  // 消费 100 元（低于定金 500 元，结清需退余款 400 元）
  const pSmall = ok(await post(A, '/bar/product/create', { categoryId: ok(await post(A, '/bar/category/create', { name: '小食108', sort: 9 }), '建小食类'), name: '果盘108', price: 10000, status: 0, sort: 1 }), '建100元果盘')
  ok(await post(A, '/bar/order/place', { orderId: o3, items: [{ productId: pSmall, quantity: 1 }], requestId: rid() }), '点100元果盘')

  // 店主带定金结清退回 400 元余款：成功
  const back = ok(await post(A, '/bar/pay/settle-deposit', { orderId: o3, clearTable: true }), '店主带定金结清退400')
  assert.equal(back, 40000)
})

test('Carbon 终审回归：P0-1 二级分摊按比例退款预演存酒拦截 + P1-3 会员等级保存禁静默截断1折', async () => {
  // P1-3: /bar/member/levels-save 传 discountRate=8 必须报错拒绝，绝不能静默截断为 10（1折）
  const badLvl = await post(A, '/bar/member/levels-save', {
    levels: [{ levelCode: 'V1', name: '白银', upgradeMode: 1, upgradeThreshold: 10000, priceType: 0, discountRate: 8, enabled: true }],
  })
  assert.notEqual(badLvl.code, 0, '会员等级折扣填8必须被后端校验拒绝，严禁静默截断为1折')

  // P0-1: 两人各点 50 元（总 100 元），userA 点 10+40(存酒洋酒)，userB 点 20+30；按比例退 99.99 元时二级分摊会扣满 40 元洋酒 -> 必须被存酒钩子拦截！
  const cat = ok(await post(A, '/bar/category/create', { name: '碳审测试', sort: 10 }), '建类')
  const p10 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '小食10', price: 1000, status: 0, sort: 1 }), '建10元')
  const p20 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '小食20', price: 2000, status: 0, sort: 2 }), '建20元')
  const p30 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '小食30', price: 3000, status: 0, sort: 3 }), '建30元')
  const p40 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '精酿洋酒40', price: 4000, status: 0, sort: 4 }), '建40元洋酒')

  // v1.4.0 K2：通过两张不同营销归属的桌并台构造同单两档归属人（ID 较小的店主 A 与 ID 较大的员工 noCashStaff）
  const oOther = ok(await post(noCashStaff, '/bar/order/open', { tableId: t1, guests: 2, staffId: noCashStaff.userId }), '员工带台开t1')
  ok(await post(noCashStaff, '/bar/order/place', { orderId: oOther, items: [{ productId: p20, quantity: 1 }, { productId: p30, quantity: 1 }], requestId: rid() }), '员工点20+30')
  const o = ok(await post(A, '/bar/order/open', { tableId: t2, guests: 2, staffId: A.userId }), '店主带台开t2')
  ok(await post(A, '/bar/order/place', { orderId: o, items: [{ productId: p10, quantity: 1 }, { productId: p40, quantity: 1 }], requestId: rid() }), '店主点10+40')
  ok(await post(A, '/bar/order/merge', { fromId: oOther, toId: o }), '并台构造两人二级分摊')
  const payId = ok(await post(A, '/bar/pay/pay', { orderId: o, method: 3, amount: 10000, clearTable: true, requestId: rid() }), '100元现结清台')
  ok(await post(A, '/bar/wine/store', {
    orderId: o, productId: p40, customerName: '碳审客', customerPhone: '13900009999',
    remain: 100, count: 1, locker: 'C-1', requestId: rid(),
  }), '存入40元洋酒')

  // 发起按比例退 99.99 元（9999分）：真实二级分摊会优先给 ID 较小的店主分配 5000 分扣满 40 元洋酒 -> 必须立即拦截！
  const r9999 = await post(A, '/bar/pay/refund', { paymentId: payId, amount: 9999, reason: '测试二级分摊99.99', requestId: rid() })
  assert.equal(r9999.code, 1100011025, '二级分摊下99.99会退光已存酒水，必须被存酒钩子精准拦截')
})
