// 0.6.10 防内鬼权限止血、跨账本扣卡口径拉齐与并发安全回归测试（F1/F2/F3/F4/F5/F7/F8/C1/C5）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, enableCreditSign, clearPosition, setModules, rid, sql, bizToday } from './lib.mjs'

const WX = 1, ALI = 2, CASH = 3
const DENIED = 1100007000
const GIFT_EXCEED_CAP = 1100041016
const ALREADY_CLAIMED = 1100032005
const SHIFT_FLOAT_OWNER_ONLY = 1100008006
const CREDIT_NOT_UNPAID = 1100033005
const CASH_CALL_AMOUNT_CHANGED = 1100043005

let ctx, A, B, cashier, waiterNoCash, manager, marketer, nopos, areaId, cat
const p = {}
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const nextTable = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }

before(async () => {
  ctx = await createShops(['A', 'B'], 'v610安全止血')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'perf', 'ledger', 'digest'])
  await setModules(ctx.root, B, ['member', 'perf', 'ledger', 'digest'])
  areaId = ok(await post(A, '/bar/area/create', { name: '一楼' }), '建区域')
  ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'S', start: 1, count: 24, seats: 4 }), '建桌台')
  tables.push(...ok(await get(A, '/bar/table/list'), '取桌台'))
  cat = ok(await post(A, '/bar/category/create', { name: '特调' }), '建分类')
  p.gt = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 6800 }), '建酒')
  cashier = await addStaff(A, '收银小周', { canShift: true, canSeeSales: true })
  await enableCreditSign(A, cashier)
  waiterNoCash = await addStaff(A, '外场小陈', { canCash: false })
  manager = await addStaff(A, '店长老王', { canRefund: true, canShift: true, canAdmin: true, canSeeSales: true })
  marketer = await addStaff(A, '营销小李', { canCash: false })
  nopos = await addStaff(A, '未分岗小新', {})
  clearPosition(A, nopos.id)
})

after(async () => { await ctx.cleanup() })

test('① F1：未分岗位员工 Perms.none() 默认 canCash=false，严禁收现、充卡、签单、记现金支出', async () => {
  const me = ok(await get(nopos, '/bar/shop/me'), '未分岗员工信息')
  assert.equal(me.perms.canCash, false, '未分岗员工必须关闭经手现金')

  const t = nextTable()
  const oid = ok(await post(nopos, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台允许')
  ok(await post(nopos, '/bar/order/place', { orderId: oid, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '点单允许')

  assert.equal((await post(nopos, '/bar/pay/pay', { orderId: oid, method: CASH, amount: 6800, requestId: rid() })).code, DENIED, '禁收现金')
  assert.equal((await post(nopos, '/bar/pay/credit-sign', { orderId: oid, creditStaffUserId: cashier.userId, requestId: rid() })).code, DENIED, '禁签单')
  assert.equal((await post(nopos, '/bar/member/topup', { phone: '13800138610', principal: 10000, payMethod: WX, requestId: rid() })).code, DENIED, '禁充卡')
  assert.equal((await post(nopos, '/bar/shift/expense-add', { amount: 1000, category: 2, note: '冰块', requestId: rid() })).code, DENIED, '禁记现金支出')
})

test('② F2：会员充值防「充 1 元送 10 万」无限印钞；非店主认预设档位或 ≤30%，赠金全量进老板风控日志', async () => {
  // 非店主乱填超高赠金直接拦截，卡未建或余额不变
  assert.equal((await post(cashier, '/bar/member/topup', { phone: '13800138611', principal: 100, gift: 10000000, payMethod: CASH, requestId: rid() })).code, GIFT_EXCEED_CAP)
  assert.equal((await post(cashier, '/bar/member/topup', { phone: '13800138611', principal: 10000, gift: 3100, payMethod: WX, requestId: rid() })).code, GIFT_EXCEED_CAP)
  assert.equal(ok(await get(cashier, '/bar/member/find', { phone: '13800138611' }), '查卡'), null, '被拒后没有建出脏卡')

  // 非店主 ≤30% 正常放行
  ok(await post(cashier, '/bar/member/topup', { phone: '13800138611', name: '高先生', principal: 10000, gift: 3000, payMethod: WX, requestId: rid() }), '30% 放行')

  // 店主配置了高赠金预设档（充 500 送 250，50%）：非店主精确命中该档放行，偏离该档且 >30% 仍拦截
  ok(await post(A, '/bar/member/presets-save', { presets: [{ principal: 50000, gift: 25000, tag: '店庆' }] }), '店主存 50% 档位')
  assert.equal((await post(cashier, '/bar/member/topup', { phone: '13800138611', principal: 50000, gift: 24000, payMethod: WX, requestId: rid() })).code, GIFT_EXCEED_CAP, '未命中档位且 >30% 拒')
  ok(await post(cashier, '/bar/member/topup', { phone: '13800138611', principal: 50000, gift: 25000, payMethod: WX, requestId: rid() }), '精确命中 50% 预设档放行')

  // 店主本人自定义高赠金不受 30% 限制，但同样进风控审计
  ok(await post(A, '/bar/member/topup', { phone: '13800138611', principal: 10000, gift: 10000, payMethod: CASH, requestId: rid() }), '店主充 100 送 100')

  const giftAudits = ok(await get(A, '/bar/work/audit'), '老板风控日志').filter((a) => a.kind === 'topupGift')
  assert.equal(giftAudits.length, 3, '3 笔带赠金充值全部进入老板风控雷达')
})

test('③ F3：预订收/没收定金与手填团购券强制挂 can_cash，手填团购券（含未填券码）进风控日志', async () => {
  const t1 = nextTable(), t2 = nextTable()
  // 外场无现金权限：0 定金锁台允许，带定金锁台拒绝
  assert.equal((await post(waiterNoCash, '/bar/reserve/create', { tableId: t1.id, name: '王总', guests: 4, arriveTime: '21:30', deposit: 20000, method: WX, requestId: rid() })).code, DENIED)
  const ridZero = ok(await post(waiterNoCash, '/bar/reserve/create', { tableId: t1.id, name: '王总', guests: 4, arriveTime: '21:30', deposit: 0, requestId: rid() }), '0 定金锁台允许')
  ok(await post(waiterNoCash, '/bar/reserve/cancel', { id: ridZero, forfeit: false }), '0 定金取消允许')

  // 收银建带定金预订，外场禁没收定金
  const ridDep = ok(await post(cashier, '/bar/reserve/create', { tableId: t1.id, name: '赵总', guests: 4, arriveTime: '22:00', deposit: 20000, method: ALI, requestId: rid() }), '收银收定金锁台')
  assert.equal((await post(waiterNoCash, '/bar/reserve/cancel', { id: ridDep, forfeit: true })).code, DENIED, '外场禁没收定金')
  ok(await post(cashier, '/bar/reserve/cancel', { id: ridDep, forfeit: false }), '收银退定释台')

  // 手填团购券：外场被拒，收银允许但进风控雷达并标出"未填券码"
  const oid = ok(await post(waiterNoCash, '/bar/order/open', { tableId: t2.id, guests: 2 }), '开台')
  ok(await post(waiterNoCash, '/bar/order/place', { orderId: oid, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '点单')
  assert.equal((await post(waiterNoCash, '/bar/pay/groupon', { orderId: oid, type: 3, platform: 1, count: 1, amount: 6800, clearTable: true, requestId: rid() })).code, DENIED, '外场禁手填团购券')
  ok(await post(cashier, '/bar/pay/groupon', { orderId: oid, type: 3, platform: 1, count: 1, amount: 6800, clearTable: true, requestId: rid() }), '收银手填团购券')

  const manualAudits = ok(await get(A, '/bar/work/audit'), '风控日志').filter((a) => a.kind === 'manualGroupon' && a.orderId === oid)
  assert.equal(manualAudits.length, 1)
  assert.equal(manualAudits[0].signer, '未填券码')
})

test('④ F4：高消包厢防逃单（默认继承桌台低消、调低需退款权限、并入散台保留高消、散台转入包厢补齐高消）', async () => {
  const vip = nextTable(), hall1 = nextTable(), hall2 = nextTable()
  ok(await put(A, '/bar/table/update', { id: vip.id, areaId, no: vip.no, seats: 8, minSpend: 100000 }), '设包厢低消 1000')

  // 无退款权限员工传 minSpend=0 或预订传 minSpend=0 一律拒绝
  assert.equal((await post(cashier, '/bar/order/open', { tableId: vip.id, guests: 4, minSpend: 0 })).code, DENIED, '无权限禁清零包厢低消')
  assert.equal((await post(cashier, '/bar/reserve/create', { tableId: vip.id, name: '孙总', guests: 4, arriveTime: '22:30', deposit: 0, minSpend: 0, requestId: rid() })).code, DENIED, '预订也禁绕过包厢低消')

  // 不传 minSpend 自动继承包厢 1000 低消
  const vipOid = ok(await post(cashier, '/bar/order/open', { tableId: vip.id, guests: 4 }), '开包厢不传低消')
  ok(await post(cashier, '/bar/order/place', { orderId: vipOid, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '点 1 杯 68')
  assert.equal(ok(await get(cashier, '/bar/pay/info', { orderId: vipOid }), '包厢账单').minSpend, 100000, '自动继承 1000 低消')

  // 把高消包厢并进无低消散台 hall1：hall1 必须继承 1000 低消，休想逃掉
  const hallOid = ok(await post(cashier, '/bar/order/open', { tableId: hall1.id, guests: 2 }), '开无低消散台')
  ok(await post(cashier, '/bar/order/merge', { fromId: vipOid, toId: hallOid }), '包厢并入散台')
  const mergedInfo = ok(await get(cashier, '/bar/pay/info', { orderId: hallOid }), '并台后账单')
  assert.equal(mergedInfo.minSpend, 100000, '并进散台后保留 1000 低消')
  assert.equal(mergedInfo.payable, 100000, '应收仍按 1000 低消补差')

  // 先开无低消散台 hall2，再转台进包厢 vip：自动补齐包厢 1000 低消；再转回 vip 外的空散台也不丢 1000 低消
  const sneakyOid = ok(await post(cashier, '/bar/order/open', { tableId: hall2.id, guests: 2 }), '先开散台')
  ok(await post(cashier, '/bar/order/move', { orderId: sneakyOid, tableId: vip.id }), '转入包厢')
  assert.equal(ok(await get(cashier, '/bar/pay/info', { orderId: sneakyOid }), '转入包厢后').minSpend, 100000, '转入包厢补齐低消')
  ok(await post(cashier, '/bar/order/move', { orderId: sneakyOid, tableId: hall2.id }), '再转回散台')
  assert.equal(ok(await get(cashier, '/bar/pay/info', { orderId: sneakyOid }), '转回散台后').minSpend, 100000, '转出包厢不丢原低消')

  // 有退款权限的店长开包厢时调低低消放行
  const vip2 = nextTable()
  ok(await put(A, '/bar/table/update', { id: vip2.id, areaId, no: vip2.no, seats: 8, minSpend: 80000 }), '设包厢2低消 800')
  const mgrOid = ok(await post(manager, '/bar/order/open', { tableId: vip2.id, guests: 4, minSpend: 50000 }), '店长特批 500 低消开台')
  assert.equal(ok(await get(manager, '/bar/pay/info', { orderId: mgrOid }), '特批账单').minSpend, 50000)
})

test('⑤ F5：看板、记账本、每日小结三处落袋实收口径 100% 恒等，会员扣卡（含赠金）绝不虚增净结余', async () => {
  // 用干净的 B 店核对三本账
  const bArea = ok(await post(B, '/bar/area/create', { name: '主厅' }), 'B建区')
  const [bt1, bt2] = ok(await post(B, '/bar/table/batch-create', { areaId: bArea, prefix: 'B', start: 1, count: 2, seats: 4 }), 'B建桌')
  const bCat = ok(await post(B, '/bar/category/create', { name: '经典' }), 'B建类')
  const bProd = ok(await post(B, '/bar/product/create', { categoryId: bCat, name: '尼格罗尼', price: 10000 }), 'B建酒')

  // 充 200 送 100，再真金收一单现金 100，再扣卡消费一单 200（含赠金）
  ok(await post(B, '/bar/member/topup', { phone: '13900139610', name: '陈姐', principal: 20000, gift: 10000, payMethod: WX, requestId: rid() }), 'B充卡')
  const card = ok(await get(B, '/bar/member/find', { phone: '13900139610' }), 'B找卡')

  const oCash = ok(await post(B, '/bar/order/open', { tableId: bt1, guests: 2 }), 'B开台1')
  ok(await post(B, '/bar/order/place', { orderId: oCash, items: [{ productId: bProd, quantity: 1 }], requestId: rid() }), 'B点单1')
  ok(await post(B, '/bar/pay/pay', { orderId: oCash, method: CASH, amount: 10000, clearTable: true, requestId: rid() }), 'B现金结100')

  const oCard = ok(await post(B, '/bar/order/open', { tableId: bt2, guests: 2 }), 'B开台2')
  ok(await post(B, '/bar/order/place', { orderId: oCard, items: [{ productId: bProd, quantity: 2 }], requestId: rid() }), 'B点单2')
  ok(await post(B, '/bar/member/pay', { orderId: oCard, cardId: card.id, amount: 20000, clearTable: true, requestId: rid() }), 'B扣卡结200')

  const pulse = ok(await get(B, '/bar/work/pulse', { range: 'today' }), 'B看板')
  const ledger = ok(await get(B, '/bar/ledger/summary'), 'B记账')
  const digest = ok(await get(B, '/bar/digest/get', { date: bizToday() }), 'B小结')

  assert.equal(pulse.rev, 10000, '看板实收只认 100 真金')
  assert.equal(pulse.memberSpend, 20000, '扣卡 200 单列')
  assert.equal(ledger.today.income, 10000, '记账今日收入与看板恒等 100，不掺扣卡')
  assert.equal(ledger.income, 10000, '记账本月收入与看板恒等 100')
  assert.equal(digest.income, 10000, '每日小结实收与看板恒等 100')
})

test('⑥ F7 & F8：禁 claim 强抢在座同事归属；固定备用金禁非店主开班篡改；AI 问数严守盲盘防线', async () => {
  // 1) claim 防抢单
  const tAssigned = nextTable(), tEmpty = nextTable()
  const oAssigned = ok(await post(cashier, '/bar/order/open', { tableId: tAssigned.id, guests: 2, staffId: cashier.id }), '阿周负责的桌')
  assert.equal((await post(marketer, '/bar/order/claim', { id: oAssigned })).code, ALREADY_CLAIMED, '营销员禁强抢同事在座桌')
  assert.equal(ok(await get(A, '/bar/order/open-list'), '在座列表').find((x) => x.id === oAssigned).staffId, cashier.id, '归属未变')
  // v1.4.0 K2：改归属走 update-open-info，claim 仅限客人自助扫码开台（selfOpened=true）
  ok(await post(manager, '/bar/order/update-open-info', { orderId: oAssigned, updateStaff: true, staffId: manager.id }), '店长有后台管理权限可改归属')

  const oUnassigned = ok(await post(marketer, '/bar/order/open', { tableId: tEmpty.id, guests: 2 }), '未指定负责人空台')
  assert.equal((await post(marketer, '/bar/order/claim', { id: oUnassigned })).code, ALREADY_CLAIMED, '普通无营销开台不可被 claim 抢归')
  const tQr = nextTable()
  const qrTok = ok(await get(A, '/bar/table/list'), '查桌码').find((x) => x.id === tQr.id).qrToken
  ok(await call('POST', '/bar/guest/order', { body: { t: qrTok, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() } }), '客人扫码自开台')
  const oQr = ok(await get(A, '/bar/order/open-list'), '查扫码单').find((x) => x.tableId === tQr.id).id
  ok(await post(marketer, '/bar/order/claim', { id: oQr }), '客人扫码自开台允许认领')

  // 2) AI 问数盲盘保护：当前班开着时，非店主（含收银、店长）问"钱箱应有现金"一律拒答，店主可看
  const curShift = ok(await get(A, '/bar/shift/current'), '当前班')
  assert.ok(curShift, '有进行中的班')
  const staffAsk = ok(await post(cashier, '/bar/ai/ask', { q: '现在钱箱里应有多少现金' }), '收银问应有现金')
  assert.equal(staffAsk.ok, false, '盲盘期间非店主禁看应有现金')
  assert.equal(staffAsk.reason, 'blind_shift_protected')
  assert.equal(staffAsk.amount, null)
  const mgrAsk = ok(await post(manager, '/bar/ai/ask', { q: '本班应有现金' }), '店长问应有现金')
  assert.equal(mgrAsk.ok, false)

  const bossAsk = ok(await post(A, '/bar/ai/ask', { q: '现在钱箱里应有多少现金' }), '店主问应有现金')
  assert.equal(bossAsk.ok, true, '店主可查应有现金')
  assert.equal(typeof bossAsk.amount, 'number')

  // 3) 固定备用金防无现金权限篡改 & 异动进老板风控雷达
  ok(await post(cashier, '/bar/shift/close', { shiftId: curShift.id, cashCounted: 0 }), '先交掉当前班')
  ok(await post(A, '/bar/shop/setting-save', { floatAmount: 50000 }), '店主设固定备用金 500')
  assert.equal((await post(waiterNoCash, '/bar/shift/open', { floatAmount: 0 })).code, DENIED, '无现金权限禁改开班备用金')
  assert.equal((await post(nopos, '/bar/shift/open', { floatAmount: 0 })).code, DENIED, '未分岗员工禁改开班备用金')
  const newShiftId = ok(await post(waiterNoCash, '/bar/shift/open', {}), '不传备用金照固定 500 正常开班')
  assert.equal(ok(await get(A, '/bar/shift/current'), '新班').report.floatAmount, 50000)
  ok(await post(cashier, '/bar/shift/close', { shiftId: newShiftId, cashCounted: 50000 }), '交掉 500 班')
  // 收银开班若改填备用金 0：记录开班异动并直推老板风控日志
  ok(await post(cashier, '/bar/shift/open', { floatAmount: 0 }), '收银填 0 开班')
  const floatAudits = ok(await get(A, '/bar/work/audit'), '风控日志').filter((a) => a.kind === 'floatChange')
  assert.equal(floatAudits.length, 1, '开班备用金异动进入老板风控日志')
  assert.deepEqual([floatAudits[0].cashCounted, floatAudits[0].amount], [50000, 0])
})

test('⑦ C1：签单回款 repayCredit FOR UPDATE 防并发双倍入账与双倍算业绩', async () => {
  const t = nextTable()
  const oid = ok(await post(cashier, '/bar/order/open', { tableId: t.id, guests: 2, staffId: cashier.id }), '开台')
  ok(await post(cashier, '/bar/order/place', { orderId: oid, items: [{ productId: p.gt, quantity: 2 }], requestId: rid() }), '点 2 杯 136')
  const tabId = ok(await post(cashier, '/bar/pay/credit-sign', { orderId: oid, creditStaffUserId: cashier.userId, clearTable: true, requestId: rid() }), '签单 136')

  // 6 个并发回款请求（不同 requestId）同时撞进来：只能成功 1 笔！
  const rs = await Promise.all([1, 2, 3, 4, 5, 6].map(() =>
    post(cashier, '/bar/pay/credit-repay', { id: tabId, method: WX, requestId: rid() })
  ))
  assert.equal(rs.filter((r) => r.code === 0).length, 1, '6 路并发回款只能成 1 笔：' + rs.map((r) => r.code).join(','))
  assert.equal(rs.filter((r) => r.code === CREDIT_NOT_UNPAID).length, 5, '其余 5 路全部报已回款')

  const info = ok(await get(A, '/bar/pay/info', { orderId: oid }), '回款后账单')
  assert.equal(info.paid, 13600, '实收严格 136，绝不双倍入账')
  assert.equal(info.payments.length, 1, '只生成 1 条收款流水')
  assert.equal(sql(`select count(*) from bar_order_settle where tenant_id = ${A.tenantId} and order_id = ${oid} and credit_pending = 0`)[0], '1', '有效结清记录严格 1 条')
})

test('⑧ C5：呼吧台收现中途加酒金额飘移，吧台带旧 expectedAmount 确认时精准拦截防现金短款', async () => {
  const t = nextTable()
  const oid = ok(await post(waiterNoCash, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台')
  ok(await post(waiterNoCash, '/bar/order/place', { orderId: oid, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '先点 1 杯 68')
  const evId = ok(await post(waiterNoCash, '/bar/pay/call-cashier', { orderId: oid }), '呼吧台收 68')

  // 吧台点确认前，外场又给客人加了 1 杯（实欠变成 136）
  ok(await post(waiterNoCash, '/bar/order/place', { orderId: oid, items: [{ productId: p.gt, quantity: 1 }], requestId: rid() }), '中途加 1 杯变 136')

  // 吧台看着旧界面上的 68 点确认入箱 → 后端锁单发现实欠 136 != 68，立刻拦截！
  const stale = await post(cashier, '/bar/pay/cash-confirm', { id: evId, expectedAmount: 6800, requestId: rid() })
  assert.equal(stale.code, CASH_CALL_AMOUNT_CHANGED, '金额变动必须拦截')
  assert.equal(ok(await get(cashier, '/bar/pay/info', { orderId: oid }), '未误结清').status, 0, '单子仍在座未误结清')

  // 刷新后按最新应收 136 确认入箱 → 一次结清
  const freshCalls = ok(await get(cashier, '/bar/pay/cash-calls'), '重取待收现金')
  const row = freshCalls.find((c) => c.id === evId)
  assert.equal(row.amount, 13600)
  const got = ok(await post(cashier, '/bar/pay/cash-confirm', { id: evId, expectedAmount: row.amount, requestId: rid() }), '按新金额 136 确认入箱')
  assert.equal(got, 13600)
})
