// v1.0.1 产品经理 4 项细节修复 + Helium xhigh 全部 P1/P2 加固回归测试
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

const WX = 1, CASH = 3
let ctx, A, waiter
const p = {}
const T = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

before(async () => {
  ctx = await createShops(['A'], 'v101PM4项修复测试')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['wine'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '散台' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'P', start: 1, count: 8, seats: 4 }), '建桌台')
  ids.forEach((id, i) => { T['P' + (i + 1)] = id })
  const cat = ok(await post(A, '/bar/category/create', { name: '洋酒整瓶' }), '建分类')
  p.whisky = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '麦卡伦12年', price: 128000 }), '建威士忌')
  p.beer = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '精酿IPA', price: 6800 }), '建精酿')
  p.gin = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 8000 }), '建金汤力')
  waiter = await addStaff(A, '外场小陈', { canCash: false })
})

after(async () => { if (ctx) await ctx.cleanup() })

test('PM-Bug#1 + Helium P1-#1/P2-#7 取酒原瓶回存入柜：不双倍虚增库存、不把半瓶变整支、校验WineVO.productId与防重复回存', async () => {
  const phone = '13910101001'
  // 1) 存一瓶酒单商品（余 40%）+ 存一瓶手填酒名（余 70%）
  const w1Ids = ok(await post(A, '/bar/wine/store', {
    productId: p.whisky, customerName: '林先生', customerPhone: phone, remain: 40, count: 1, locker: 'A01', requestId: rid()
  }), '存酒单洋酒')
  const w2Ids = ok(await post(A, '/bar/wine/store', {
    productName: '客人自带轩尼诗XO', customerName: '林先生', customerPhone: phone, remain: 70, count: 1, locker: 'A02', requestId: rid()
  }), '存手填酒名洋酒')

  // 验证 P2-#7：WineVO 正确返回 productId
  let list = ok(await get(A, '/bar/wine/list'), '查存酒列表')
  const w1Before = list.list.find((x) => x.id === w1Ids[0])
  assert.equal(w1Before.productId, p.whisky, 'WineVO 必须下发 productId')

  // 2) 开台 P1 并将两瓶酒取出在 P1 饮用
  const orderId = ok(await post(A, '/bar/order/open', { tableId: T.P1, guests: 3 }), '开台P1')
  ok(await post(A, '/bar/wine/use-at', { id: w1Ids[0], orderId }), '取酒1上桌')
  ok(await post(A, '/bar/wine/use-at', { id: w2Ids[0], orderId }), '取酒2上桌')

  // 3) 防虚增余量：原余 40% 不能回存成 100%
  const overRemain = await post(A, '/bar/wine/return-locker', { id: w1Ids[0], remain: 100, requestId: rid() })
  assert.notEqual(overRemain.code, 0, '回存余量严禁超过取酒时余量')

  // 4) 原瓶回存（带幂等 requestId）：即使外场操作（看不到完整手机号）也能一键原瓶归柜
  const req1 = rid()
  const ret1 = ok(await post(waiter, '/bar/wine/return-locker', { id: w1Ids[0], requestId: req1 }), '取酒1原瓶回存')
  assert.equal(ret1, w1Ids[0])
  // 同 requestId 幂等重放不报错
  assert.equal(ok(await post(waiter, '/bar/wine/return-locker', { id: w1Ids[0], requestId: req1 }), '幂等重放回存'), w1Ids[0])
  // 已归柜后换新 requestId 严禁重复回存
  const dupReturn = await post(waiter, '/bar/wine/return-locker', { id: w1Ids[0], requestId: rid() })
  assert.notEqual(dupReturn.code, 0, '已在柜中禁止再次回存')

  ok(await post(waiter, '/bar/wine/return-locker', { id: w2Ids[0], remain: 50, locker: 'B08', requestId: rid() }), '取酒2原瓶回存并调低余量与换格口')

  // 核对库存总数仍是 2 瓶（绝不变成 4 瓶！），且 inUseOrderId 全部清零、余量准确
  list = ok(await get(A, '/bar/wine/list'), '查回存后存酒列表')
  assert.equal(list.storedCount, 2, '原瓶归柜绝不虚增库存数量')
  const w1After = list.list.find((x) => x.id === w1Ids[0])
  const w2After = list.list.find((x) => x.id === w2Ids[0])
  assert.equal(w1After.inUseOrderId, null, '取酒1离开桌台饮用态')
  assert.equal(w1After.remain, 40, '取酒1保持原 4 成余量，不虚增为整支')
  assert.equal(w2After.inUseOrderId, null, '取酒2离开桌台饮用态')
  assert.equal(w2After.remain, 50, '取酒2按实测调低为 5 成余量')
  assert.equal(w2After.locker, 'B08', '取酒2格口更新为 B08')

  // 5) 红线校验：store-batch 对 fromOrder=true 未点酒或无 productId 仍严密拦截
  const badOrder = await post(A, '/bar/wine/store-batch', {
    orderId,
    customerName: '林先生',
    customerPhone: phone,
    items: [{ productId: p.whisky, productName: '麦卡伦12年', count: 1, fromOrder: true }],
    requestId: rid(),
  })
  assert.notEqual(badOrder.code, 0, '单上未点过的酒传 fromOrder=true 仍须拦截')
})

test('PM-Bug#3a + Helium P2-#5 主单takeOver后拼台清台再复台：仍归回-拼1且previewTableNo精准预告', async () => {
  const mainId = ok(await post(A, '/bar/order/open', { tableId: T.P2, guests: 2 }), '开台P2')
  ok(await post(A, '/bar/order/place', { orderId: mainId, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), '主单点酒')
  ok(await post(A, '/bar/pay/pay', { orderId: mainId, method: CASH, amount: 6800, clearTable: false, requestId: rid() }), '主单结清留桌')

  // 已结清留桌状态开拼台 P2-拼1
  const sub1 = ok(await post(A, '/bar/order/sub-open', { id: mainId, guests: 2 }), '开拼台P2-拼1')
  ok(await post(A, '/bar/order/place', { orderId: sub1, items: [{ productId: p.gin, quantity: 1 }], requestId: rid() }), '拼1点酒')

  // 主单再次加点 -> 触发 takeOver 接新单（必须继承 sitId）
  ok(await post(A, '/bar/order/place', { orderId: mainId, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), '主单再加单触发takeOver')

  // 拼1结清清台
  ok(await post(A, '/bar/pay/pay', { orderId: sub1, method: CASH, amount: 8000, clearTable: true, requestId: rid() }), '拼1结清清台')

  // 查复台候选：必须标记 sameSitGroup=true、subNo=1 且 previewTableNo='P2-拼1'
  const cands = ok(await get(A, '/bar/order/reopen-candidates', { tableId: T.P2 }), '查P2复台候选')
  const hit = cands.find((c) => c.orderId === sub1)
  assert.ok(hit, '拼1在原桌P2复台候选列表里')
  assert.equal(hit.sameSitGroup, true, 'takeOver后仍识别为同一拼台组')
  assert.equal(hit.subNo, 1, '保留原拼台序号 1')
  assert.equal(hit.previewTableNo, 'P2-拼1', '精确预告落位 P2-拼1')
  assert.equal(hit.previewSubNo, 1)

  // 复台拼1：必须归回 P2-拼1（spawnedTemp=false, subNo=1），绝不是 P2-复1
  const r = ok(await post(A, '/bar/order/reopen-table', { orderId: sub1, tableId: T.P2 }), '复台拼1')
  assert.equal(r.spawnedTemp, false, '不生成临时复台桌 -复1')
  assert.equal(r.tableNo, 'P2', '归属原桌 P2')
  const openOrders = ok(await get(A, '/bar/order/open-list'), '查在座订单')
  const reopened = openOrders.find((o) => o.id === sub1)
  assert.ok(reopened, '拼1回到在座列表')
  assert.equal(reopened.subNo, 1, '复台后 subNo 仍为 1（前端显示 P2-拼1）')
})

test('PM-Bug#3b 已有拼2在座时复台原拼1优先恢复-拼1；最后在座子单结清留桌再点单(takeOver)保持subNo=2且继承sitId', async () => {
  const mainId = ok(await post(A, '/bar/order/open', { tableId: T.P3, guests: 2 }), '开台P3')
  const sub1 = ok(await post(A, '/bar/order/sub-open', { id: mainId, guests: 2 }), '开拼1')
  const sub2 = ok(await post(A, '/bar/order/sub-open', { id: mainId, guests: 2 }), '开拼2')
  ok(await post(A, '/bar/order/place', { orderId: sub1, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), '拼1点酒')
  ok(await post(A, '/bar/pay/pay', { orderId: sub1, method: CASH, amount: 6800, clearTable: true, requestId: rid() }), '拼1结清清台')

  // 复台 sub1：即使 sub2(subNo=2) 仍在座，也应优先复回原槽位 subNo=1（P3-拼1）而非跳号成 P3-拼3
  const r = ok(await post(A, '/bar/order/reopen-table', { orderId: sub1, tableId: T.P3 }), '复台拼1回原槽位')
  assert.equal(r.spawnedTemp, false)
  let openOrders = ok(await get(A, '/bar/order/open-list'), '查在座订单')
  assert.equal(openOrders.find((o) => o.id === sub1)?.subNo, 1, '优先复原为 P3-拼1')

  // 把主单与拼1都清走，仅剩拼2在座 -> 拼2结清留桌 -> 再点单触发 takeOver -> 保持 subNo=2 并继承 sitId
  ok(await post(A, '/bar/pay/settle', { orderId: sub1, clearTable: true }), '拼1重新结清离桌')
  ok(await post(A, '/bar/order/cancel', { id: mainId }), '主单撤台')
  ok(await post(A, '/bar/order/place', { orderId: sub2, items: [{ productId: p.gin, quantity: 1 }], requestId: rid() }), '拼2点酒')
  ok(await post(A, '/bar/pay/pay', { orderId: sub2, method: CASH, amount: 8000, clearTable: false, requestId: rid() }), '拼2最后在座结清留桌')
  ok(await post(A, '/bar/order/place', { orderId: sub2, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), '拼2结清留桌再点单触发takeOver')
  openOrders = ok(await get(A, '/bar/order/open-list'), '查在座订单')
  const sub2New = openOrders.find((o) => o.tableId === T.P3 && o.subNo === 2 && o.id !== sub2)
  assert.ok(sub2New, '拼2接新单后仍保持 subNo=2（P3-拼2）')
  // 此时查复台候选：原拼1应识别为同组（因为 sub2New 继承了 sitId！）
  const cands = ok(await get(A, '/bar/order/reopen-candidates', { tableId: T.P3 }), '查P3复台候选')
  const hit1 = cands.find((c) => c.orderId === sub1)
  assert.equal(hit1?.sameSitGroup, true, '拼2 takeOver 继承 sitId，同组拼1仍可归回原桌')
})

test('PM-Bug#4 + Helium P1-#2/#3 点单点付款未付绝不入待收现金（含同秒/低消补差/部分微信付清防复活）', async () => {
  // 场景 A：全新开台 -> 点单点付款(prepay=true)但未操作付款 -> 待收现金必须为空且 open-list cashCall=false
  const oFresh = ok(await post(A, '/bar/order/open', { tableId: T.P4, guests: 2 }), '开台P4')
  ok(await post(A, '/bar/order/place', { orderId: oFresh, items: [{ productId: p.gin, quantity: 2 }], prepay: true, requestId: rid() }), 'P4先付未结下单')
  let calls = ok(await get(A, '/bar/pay/cash-calls'), '查待收现金')
  assert.equal(calls.some((c) => c.orderId === oFresh), false, '未操作付款的先付未结订单绝不出现在待收现金')
  let openList = ok(await get(A, '/bar/order/open-list'), '查在座订单')
  assert.equal(openList.find((o) => o.id === oFresh)?.cashCall, false, 'cashCall 标签为 false')

  // 场景 B：曾呼过吧台收现 -> 改用微信付清 -> 再反结账 -> 僵尸待收现金绝不复活
  const oZombie = ok(await post(A, '/bar/order/open', { tableId: T.P5, guests: 2 }), '开台P5')
  ok(await post(A, '/bar/order/place', { orderId: oZombie, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), 'P5点单68')
  ok(await post(waiter, '/bar/pay/call-cashier', { orderId: oZombie }), 'P5呼吧台收现')
  const wxPay = ok(await post(A, '/bar/pay/pay', { orderId: oZombie, method: WX, amount: 6800, clearTable: false, requestId: rid() }), '改微信付清')
  ok(await post(A, '/bar/pay/fake-confirm', { id: wxPay, method: WX }), '确认微信到账')
  ok(await post(A, '/bar/order/reopen', { orderId: oZombie }), '反结账P5')
  calls = ok(await get(A, '/bar/pay/cash-calls'), '反结账后查待收现金')
  assert.equal(calls.some((c) => c.orderId === oZombie), false, '反结账后历史僵尸现金呼叫绝不复活')

  // 场景 C（Helium P1-#2/#3 核心场景）：含低消 200 元 + 第1轮后结 80 元呼现金（含低消补差 120 = 200 元）
  // 紧接着同秒点第2轮 160 元 prepay=true（未付款）-> 待收现金必须仍按模拟单重算为 200 元（绝不混入未付 160，也不错把低消补差扣错成 40！）
  const oMin = ok(await post(A, '/bar/order/open', { tableId: T.P6, guests: 2, minSpend: 20000 }), '开台P6低消200')
  ok(await post(A, '/bar/order/place', { orderId: oMin, items: [{ productId: p.gin, quantity: 1 }], requestId: rid() }), 'P6第1轮80')
  ok(await post(waiter, '/bar/pay/call-cashier', { orderId: oMin }), 'P6第1轮呼收现200(含低消补差120)')
  ok(await post(A, '/bar/order/place', { orderId: oMin, items: [{ productId: p.gin, quantity: 2 }], prepay: true, requestId: rid() }), 'P6同秒第2轮先付未结160(未付款)')
  calls = ok(await get(A, '/bar/pay/cash-calls'), '查P6待收现金')
  assert.equal(calls.find((c) => c.orderId === oMin)?.amount, 20000, '低消场景下模拟单重算：仍为第1轮+低消补差200元，绝不因未付先付单误扣成40元')

  // 若外场显式再呼一次收现 -> 标 cashCalled=true，合并为 80+160=240（达低消无补差）
  ok(await post(waiter, '/bar/pay/call-cashier', { orderId: oMin }), '外场显式再呼合并')
  calls = ok(await get(A, '/bar/pay/cash-calls'), '合并呼后查P6待收现金')
  assert.equal(calls.find((c) => c.orderId === oMin)?.amount, 24000, '显式再呼后准确合并为 240 元')

  // 场景 D（Helium P1-#3 僵尸复活）：Batch 1 后结 80 呼现金 -> Batch 2 prepay 160（未呼）-> 微信付清 80 ->
  // 此时 e1 实际应呼已为 0（calledOrderIds 不再标 cashCall）-> 再加点 Batch 3 后结 68 -> 旧僵尸 e1 必须已被关闭，绝不借尸还魂！
  const oGhost = ok(await post(A, '/bar/order/open', { tableId: T.P7, guests: 2 }), '开台P7')
  ok(await post(A, '/bar/order/place', { orderId: oGhost, items: [{ productId: p.gin, quantity: 1 }], requestId: rid() }), 'P7第1轮80')
  ok(await post(waiter, '/bar/pay/call-cashier', { orderId: oGhost }), 'P7呼现金80')
  ok(await post(A, '/bar/order/place', { orderId: oGhost, items: [{ productId: p.gin, quantity: 2 }], prepay: true, requestId: rid() }), 'P7第2轮未呼先付160')
  const wxPart = ok(await post(A, '/bar/pay/pay', { orderId: oGhost, method: WX, amount: 8000, clearTable: false, requestId: rid() }), '微信付掉第1轮80')
  ok(await post(A, '/bar/pay/fake-confirm', { id: wxPart, method: WX }), '微信80到账')
  // 验证此时 P7 不在 cash-calls 且 open-list.cashCall=false
  calls = ok(await get(A, '/bar/pay/cash-calls'), '微信付完第1轮后查待收现金')
  assert.equal(calls.some((c) => c.orderId === oGhost), false, '第1轮付清且第2轮未呼：不出现在待收现金')
  openList = ok(await get(A, '/bar/order/open-list'), '查P7桌台标')
  assert.equal(openList.find((o) => o.id === oGhost)?.cashCall, false, 'calledOrderIds 同步剔除0元旧呼叫')
  // 再加点第3轮后结 68 -> 僵尸 e1 在 placeOrder 中被关闭，绝不复活！
  ok(await post(A, '/bar/order/place', { orderId: oGhost, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), 'P7第3轮后结68')
  calls = ok(await get(A, '/bar/pay/cash-calls'), '加点第3轮后查待收现金')
  assert.equal(calls.some((c) => c.orderId === oGhost), false, '加点第3轮后旧僵尸现金呼叫绝不借尸还魂')

  // 场景 E（Helium 二轮 P1-#2）：按品呼叫 Batch1 不得误停同桌无关先付未结 Batch2 的倒计时与 cashCalled
  const oItem = ok(await post(A, '/bar/order/open', { tableId: T.P8, guests: 2 }), '开台P8')
  const b1 = ok(await post(A, '/bar/order/place', { orderId: oItem, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), 'P8后结批1')
  const b2 = ok(await post(A, '/bar/order/place', { orderId: oItem, items: [{ productId: p.gin, quantity: 1 }], prepay: true, requestId: rid() }), 'P8先付批2')
  const detBefore = ok(await get(A, '/bar/order/get', { id: oItem }), '取P8详情')
  const b1ItemId = detBefore.batches.find((x) => x.id === b1).items[0].id
  ok(await post(waiter, '/bar/cash-call/call', { orderId: oItem, itemIds: [b1ItemId], requestId: rid() }), '按品只呼批1')
  const detAfter = ok(await get(A, '/bar/order/get', { id: oItem }), '重取P8详情')
  const b2After = detAfter.batches.find((x) => x.id === b2)
  assert.ok(b2After.prepayExpireAt, '按品只呼批1，绝不误停无关先付批2的自动取消倒计时')
})
