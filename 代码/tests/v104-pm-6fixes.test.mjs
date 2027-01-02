// v1.0.4 PM 6 项需求回归测试（1B / 2A / 3B）：
// #1 payItems 付清留桌红卡显示在待清台并支持一键结清清台（兼守空桌与拼台低消差额拦截）
// #2 (1B) 禁止直接修改微信/支付宝/团购收款方式，仅纯现金单可改
// #3 (2A) 存酒免审直入柜 & 存酒入库审批下沉至员工与岗位独立权限（含防越权与防自审）
// #5 (3B) 原桌非空（含原拼台）复台一律按顺序生成 -复1、-复2，previewTableNo 精准递增
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

const WX = 1, ALI = 2, CASH = 3
let ctx, A
const p = {}
const T = {}
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

before(async () => {
  ctx = await createShops(['A'], 'v104六项回归测试')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['wine'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'M', start: 1, count: 8, seats: 4 }), '建桌台')
  ids.forEach((id, i) => { T['M' + (i + 1)] = id })
  const cat = ok(await post(A, '/bar/category/create', { name: '酒水' }), '建分类')
  p.beer = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '白啤', price: 6800 }), '建啤酒')
  p.whisky = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '山崎', price: 120000 }), '建威士忌')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('#1 待清台兼容 payItems 已付清留桌红卡并一键结清清台；空桌与未达低消拼台保持拦截', async () => {
  // M1：走 payItems 全额付清（保持 STATUS_OPEN，模拟关闭 autoClearAfterPay 的真实场景）
  const o1 = ok(await post(A, '/bar/order/open', { tableId: T.M1, guests: 2 }), '开M1')
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: p.beer, quantity: 2 }], requestId: rid() }), 'M1点2杯白啤')
  const it1 = ok(await get(A, '/bar/order/get', { id: o1 }), '查M1').batches[0].items[0]
  ok(await post(A, '/bar/pay/pay-items', { orderId: o1, method: CASH, itemIds: [it1.id], requestId: rid() }), 'M1按品付清留桌')

  // M2：刚开台未点酒（v1.1.3 #13 4A：空开台归入可清台，一键清台按撤台清空且不计营收与订单数）
  const o2 = ok(await post(A, '/bar/order/open', { tableId: T.M2, guests: 2 }), '开空桌M2')

  // M3：设低消 300 元的拼台，主单和拼1各自按品付清 68 元（合计 136 < 300），必须被拦截不可清台
  const o3Main = ok(await post(A, '/bar/order/open', { tableId: T.M3, guests: 2, minSpend: 30000 }), '开低消300拼台M3')
  const o3Sub = ok(await post(A, '/bar/order/sub-open', { id: o3Main, guests: 2 }), '开M3拼1')
  ok(await post(A, '/bar/order/place', { orderId: o3Main, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), 'M3主单点1杯')
  ok(await post(A, '/bar/order/place', { orderId: o3Sub, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), 'M3拼1点1杯')
  const it3m = ok(await get(A, '/bar/order/get', { id: o3Main }), '查M3主单').batches[0].items[0]
  const it3s = ok(await get(A, '/bar/order/get', { id: o3Sub }), '查M3拼1').batches[0].items[0]
  ok(await post(A, '/bar/pay/pay-items', { orderId: o3Main, method: CASH, itemIds: [it3m.id], requestId: rid() }), 'M3主单付清')
  ok(await post(A, '/bar/pay/pay-items', { orderId: o3Sub, method: CASH, itemIds: [it3s.id], requestId: rid() }), 'M3拼1付清')

  const board = ok(await get(A, '/bar/order/clear-board'), '查待清台总览')
  assert.ok(board.clearable.some((x) => x.tableId === T.M1 && x.totalAmount === 13600), 'payItems付清留桌M1必须显示在可立即清台')
  assert.ok(board.clearable.some((x) => x.tableId === T.M2 && x.totalAmount === 0), 'v1.1.3 #13：未点酒空桌M2应归入可立即清台')
  assert.ok(board.blocked.some((x) => x.tableId === T.M3 && x.blockReason.includes('低消')), '未达低消拼台M3必须拦在阻塞区')

  // 一键清台（不传 tableIds 自动扫全店）：M1 自动结清并清台，M2 按撤台清空不计营收，M3 跳过零误清
  const res = ok(await post(A, '/bar/order/clear-batch', {}), '一键清台')
  assert.equal(res.clearedTables, 2, '清掉 M1 与空台 M2 共 2 桌')
  assert.deepEqual(res.clearedTableNos, ['M1', 'M2'])
  const o1After = ok(await get(A, '/bar/order/get', { id: o1 }), '核对M1已结清离桌')
  assert.equal(o1After.status, 1, 'M1 已自动转为 STATUS_PAID')
  const o2After = ok(await get(A, '/bar/order/get', { id: o2 }), '核对空台M2已撤台')
  assert.equal(o2After.status, 2, 'M2 空台必须按撤台(STATUS_CANCELED)清空而非结清')
  const closed = ok(await get(A, '/bar/order/closed-list'), '核对M1记入今日订单')
  assert.ok(closed.some((x) => x.id === o1 && x.amount === 13600), 'M1 一键清台自动结清后完整入账今日订单')
  assert.ok(!closed.some((x) => x.id === o2), '空台M2撤台不得进入已结清今日订单')
})

test('#2 (1B) 禁止直接修改微信/支付宝/团购收款方式，仅纯现金单可改', async () => {
  // 微信单 -> 禁止改现金或支付宝（1100031005）
  const oWx = ok(await post(A, '/bar/order/open', { tableId: T.M4, guests: 2 }), '开M4')
  ok(await post(A, '/bar/order/place', { orderId: oWx, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), '点单')
  const wxPayId = ok(await post(A, '/bar/pay/pay', { orderId: oWx, method: WX, amount: 6800, clearTable: true, requestId: rid() }), '微信付')
  ok(await post(A, '/bar/pay/fake-confirm', { id: wxPayId }), '微信确认')
  const chWx = await post(A, '/bar/pay/change-method', { paymentId: wxPayId, method: CASH, requestId: rid() })
  assert.equal(chWx.code, 1100031005, '微信单禁止直接修改收款方式')

  // 支付宝单 -> 禁止改现金或微信（1100031005）
  const oAli = ok(await post(A, '/bar/order/open', { tableId: T.M4, guests: 2 }), '再开M4')
  ok(await post(A, '/bar/order/place', { orderId: oAli, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), '点单')
  const aliPayId = ok(await post(A, '/bar/pay/pay', { orderId: oAli, method: ALI, amount: 6800, clearTable: true, requestId: rid() }), '支付宝付')
  ok(await post(A, '/bar/pay/fake-confirm', { id: aliPayId }), '支付宝确认')
  const chAli = await post(A, '/bar/pay/change-method', { paymentId: aliPayId, method: CASH, requestId: rid() })
  assert.equal(chAli.code, 1100031005, '支付宝单禁止直接修改收款方式')

  // 纯现金单 -> 允许修正为微信（1B），改完后再次尝试修改必须被拦
  const oCash = ok(await post(A, '/bar/order/open', { tableId: T.M4, guests: 2 }), '三开M4')
  ok(await post(A, '/bar/order/place', { orderId: oCash, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), '点单')
  const cashPayId = ok(await post(A, '/bar/pay/pay', { orderId: oCash, method: CASH, amount: 6800, clearTable: true, requestId: rid() }), '现金付')
  ok(await post(A, '/bar/pay/change-method', { paymentId: cashPayId, method: WX, requestId: rid() }), '纯现金单允许修正为微信')
  const chAgain = await post(A, '/bar/pay/change-method', { paymentId: cashPayId, method: ALI, requestId: rid() })
  assert.equal(chAgain.code, 1100031005, '改成微信后不可再直接改')
})

test('#3 (2A) 存酒入库审核权限下沉至员工与岗位：canStoreWineDirect 与 canAuditWine 独立管控 + 防自审/防越权', async () => {
  // 建两个自定义岗位：① 实习外场（关闭 canStoreWineDirect，无 canAuditWine）② 吧台主管（非 canAdmin，仅开 canAuditWine）
  const internPosId = ok(await post(A, '/bar/staff/position-create', {
    name: '实习外场', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: false, canStoreWineDirect: false, canAuditWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { tableWineStoreOther: true },
  }), '建实习外场岗位')
  const barLeadPosId = ok(await post(A, '/bar/staff/position-create', {
    name: '吧台主管', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canStoreWineDirect: true, canAuditWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建吧台主管岗位')
  const noAuditAdminPosId = ok(await post(A, '/bar/staff/position-create', {
    name: '受限行政', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canStoreWineDirect: true, canAuditWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: true,
  }), '建无存酒审权管理员岗位')

  const makeUser = async (name, posId) => {
    const u = `u${Date.now().toString(36).slice(-4)}${Math.floor(Math.random() * 900 + 100)}`
    ok(await post(A, '/bar/staff/create', { nickname: name, username: u, password: 'Test1234', positionId: posId }), `建${name}`)
    const login = ok(await call('POST', '/bar/auth/login', { body: { username: u, password: 'Test1234' } }), `${name}登录`)
    const chg = ok(await call('POST', '/bar/auth/password', { tenantId: A.tenantId, token: login.accessToken, body: { oldPassword: 'Test1234', newPassword: 'Test1234New' } }), `${name}首登改密`)
    return { token: chg.accessToken, tenantId: A.tenantId }
  }
  const intern = await makeUser('实习生小赵', internPosId)
  const barLead = await makeUser('吧台老周', barLeadPosId)
  const noAuditAdmin = await makeUser('行政小李', noAuditAdminPosId)

  // 全局 audit_required 为 false 时，实习外场因岗位 canStoreWineDirect=false，存酒必须进待审核
  const [wId] = ok(await post(intern, '/bar/wine/store', {
    productName: '实习生代存山崎', customerName: '陈先生', customerPhone: '13912349988', remain: 100, count: 1, requestId: rid()
  }), '实习生提交存酒')
  const cab0 = ok(await get(A, '/bar/wine/list'), '查在柜')
  assert.ok(!cab0.list.some((x) => x.id === wId), 'canStoreWineDirect=false 存酒不直接入柜')

  // 管理审批页不再暴露开关（canToggleWineAudit === false），但吧台主管虽无 canAdmin 仍可见并审核
  const sumLead = ok(await get(barLead, '/bar/approval/summary'), '吧台主管查审批摘要')
  assert.equal(sumLead.canAuditWine, true)
  assert.equal(sumLead.canToggleWineAudit, false)
  assert.equal(sumLead.wineCount, 1)

  // 无 canAuditWine 的行政不可审核存酒，也不能越权给别人开 canAuditWine
  const badReview = await post(noAuditAdmin, '/bar/approval/review', { requestId: wId, reqType: 4, approve: true })
  assert.notEqual(badReview.code, 0, '无 canAuditWine 的管理员不可审核存酒')
  const badEscalate = await post(noAuditAdmin, '/bar/staff/position-update', {
    id: internPosId, name: '实习外场', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: false, canStoreWineDirect: false, canAuditWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  })
  assert.notEqual(badEscalate.code, 0, '无 canAuditWine 的管理员严禁越权给下级开存酒入库审批')
  const badLegacyBypass = await post(noAuditAdmin, '/bar/wine/audit-setting', { auditRequired: false })
  assert.notEqual(badLegacyBypass.code, 0, '无 canAuditWine 的受限管理员严禁借旧 audit-setting 接口越权批量开启存酒免审')

  // 吧台主管审核通过 -> 正式入柜
  ok(await post(barLead, '/bar/approval/review', { requestId: wId, reqType: 4, approve: true, note: '吧台复核通过' }), '吧台主管通过存酒')
  const cab1 = ok(await get(A, '/bar/wine/list'), '审核通过后查在柜')
  assert.ok(cab1.list.some((x) => x.id === wId), '吧台主管通过后正式入柜')
})

test('#5 (3B) 复台按顺序生成 -复1、-复2，previewTableNo 精准递增，空桌直回原桌', async () => {
  const o1 = ok(await post(A, '/bar/order/open', { tableId: T.M5, guests: 2 }), '开M5第一单')
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), '点单1')
  ok(await post(A, '/bar/pay/pay', { orderId: o1, method: CASH, amount: 6800, clearTable: true, requestId: rid() }), '结清清台1')

  const o2 = ok(await post(A, '/bar/order/open', { tableId: T.M5, guests: 2 }), '开M5第二单')
  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), '点单2')
  ok(await post(A, '/bar/pay/pay', { orderId: o2, method: CASH, amount: 6800, clearTable: true, requestId: rid() }), '结清清台2')

  // 原桌 M5 现在有新客在座且已点单消费（避免被 v1.1.3 #13 空台一键清台清走）
  const oM5New = ok(await post(A, '/bar/order/open', { tableId: T.M5, guests: 3 }), 'M5新客占桌')
  ok(await post(A, '/bar/order/place', { orderId: oM5New, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), 'M5新客点1杯白啤')

  // 第一次复台：预告 M5-复1，实落 M5-复1
  let cands = ok(await get(A, '/bar/order/reopen-candidates', { tableId: T.M5 }), '查候选1')
  assert.equal(cands.find((c) => c.orderId === o1).previewTableNo, 'M5-复1')
  const r1 = ok(await post(A, '/bar/order/reopen-table', { orderId: o1, tableId: T.M5 }), '复台第一单')
  assert.equal(r1.tableNo, 'M5-复1')

  // 第二次复台（M5-复1 仍在占用）：预告精准递增为 M5-复2，实落 M5-复2
  cands = ok(await get(A, '/bar/order/reopen-candidates', { tableId: T.M5 }), '查候选2')
  assert.equal(cands.find((c) => c.orderId === o2).previewTableNo, 'M5-复2', '复1在占时预告精准递增为 M5-复2')
  const r2 = ok(await post(A, '/bar/order/reopen-table', { orderId: o2, tableId: T.M5 }), '复台第二单')
  assert.equal(r2.tableNo, 'M5-复2', '按顺序生成 M5-复2')
})

test('审计回归：P0-1 预订定金单/反结账单禁一键清台 + P1-3 混合支付禁改现金方式 + P1-4 跨桌复台同 sitId 低消拦截', async () => {
  // 1) P0-1a：VIP 预订带定金 ¥500 + 低消 ¥500，刚到店（未点酒）与刚点 1 杯酒（仍在喝定金）绝不可进入可清台，更不可被一键清台强结没收定金
  const rsvId = ok(await post(A, '/bar/reserve/create', {
    tableId: T.M6, name: 'VIP王总', phone: '13988776655', guests: 4, arriveTime: '21:00',
    deposit: 50000, method: WX, minSpend: 50000, requestId: rid(),
  }), '建带定金VIP预订M6')
  const oVip = ok(await post(A, '/bar/reserve/arrive', { id: rsvId }), 'VIP到店开台M6')
  let board = ok(await get(A, '/bar/order/clear-board'), 'VIP未点酒查待清台')
  assert.ok(!board.clearable.some((x) => x.tableId === T.M6), 'VIP带定金刚到店绝不可出现在可清台')
  let bRes = ok(await post(A, '/bar/order/clear-batch', { tableIds: [T.M6] }), '尝试一键清VIP桌(未点酒)')
  assert.equal(bRes.clearedTables, 0, 'VIP未点酒必须被一键清台跳过')
  // 点 1 杯 ¥68 白啤（仍在消费定金内，remaining=0）
  ok(await post(A, '/bar/order/place', { orderId: oVip, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), 'VIP点1杯白啤')
  board = ok(await get(A, '/bar/order/clear-board'), 'VIP消费定金中查待清台')
  assert.ok(!board.clearable.some((x) => x.tableId === T.M6), 'VIP含定金消费中绝不可出现在可清台')
  bRes = ok(await post(A, '/bar/order/clear-batch', { tableIds: [T.M6] }), '尝试一键清VIP桌(点1杯)')
  assert.equal(bRes.clearedTables, 0, 'VIP含定金消费中必须被一键清台跳过')
  assert.equal(ok(await get(A, '/bar/order/get', { id: oVip }), '查VIP订单状态').status, 0, 'VIP订单仍为进行中，定金零误没收')

  // 2) 1.5.3 #7：复台但未新增任何订单的桌台（M5-复1 / M5-复2）应可在一键清台里一键清掉（且仍绝不误清带定金的 VIP 桌 M6）
  board = ok(await get(A, '/bar/order/clear-board'), '无新增单的复台桌查待清台')
  assert.ok(board.clearable.some((x) => x.tableNo === 'M5-复1') && board.clearable.some((x) => x.tableNo === 'M5-复2'),
    '1.5.3 #7：未新增订单的复台临时桌 M5-复1 / M5-复2 须出现在可清台列表')
  const batchAll = ok(await post(A, '/bar/order/clear-batch', {}), '全店一键清台仅清无新增单的复台桌，不误清 VIP 桌')
  assert.equal(batchAll.clearedTables, 2, '应精准清掉 M5-复1 与 M5-复2，VIP 桌 M6 保持 0 误清')
  assert.equal(ok(await get(A, '/bar/order/get', { id: oVip }), '全店一键清台后VIP订单仍在进行中').status, 0, 'VIP 桌定金零误没收')

  // 3) P1-3：混合支付单（微信 + 现金）对其现金支付记录调 change-method 必须整单拦截（1100031002）
  const oMix = ok(await post(A, '/bar/order/open', { tableId: T.M7, guests: 2 }), '开M7测混合支付')
  ok(await post(A, '/bar/order/place', { orderId: oMix, items: [{ productId: p.beer, quantity: 2 }], requestId: rid() }), 'M7点2杯白啤136元')
  const mixWxId = ok(await post(A, '/bar/pay/pay', { orderId: oMix, method: WX, amount: 6800, clearTable: false, requestId: rid() }), 'M7微信付一半')
  ok(await post(A, '/bar/pay/fake-confirm', { id: mixWxId }), 'M7微信确认')
  const mixCashId = ok(await post(A, '/bar/pay/pay', { orderId: oMix, method: CASH, amount: 6800, clearTable: true, requestId: rid() }), 'M7现金付另一半并清台')
  const chMixCash = await post(A, '/bar/pay/change-method', { paymentId: mixCashId, method: ALI, requestId: rid() })
  assert.equal(chMixCash.code, 1100031002, '含微信/支付宝的混合支付单，即使针对其现金分笔也严禁原位改收款方式')

  // 4) P1-4：跨桌复台共享 sitId 时，原桌仅剩 1 张 payItems 付清单但整组低消未补齐，必须仍拦在阻塞区且一键清台跳过
  const o8Main = ok(await post(A, '/bar/order/open', { tableId: T.M8, guests: 2, minSpend: 30000 }), '开低消300的M8')
  const o8Sub = ok(await post(A, '/bar/order/sub-open', { id: o8Main, guests: 2 }), '开M8拼1')
  ok(await post(A, '/bar/order/place', { orderId: o8Main, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), 'M8主单点1杯68')
  ok(await post(A, '/bar/order/place', { orderId: o8Sub, items: [{ productId: p.beer, quantity: 1 }], requestId: rid() }), 'M8拼1点1杯68')
  // 拼1先结清离桌（整桌尚有主单在座，拼1按规则不补低消），随后把拼1复台到 M8-复1（保留同 sitId！）
  ok(await post(A, '/bar/pay/pay', { orderId: o8Sub, method: CASH, amount: 6800, clearTable: true, requestId: rid() }), 'M8拼1结清离桌')
  const r8 = ok(await post(A, '/bar/order/reopen-table', { orderId: o8Sub, tableId: T.M8 }), '把M8拼1复台到M8-复1')
  assert.equal(r8.tableNo, 'M8-复1')
  // M8 主单用 payItems 付清自己的 68 元（此时 M8 桌只剩 1 张 STATUS_OPEN，但同 sitId 在 M8-复1 还有未结兄弟单，整组 136 < 300 低消！）
  const it8m = ok(await get(A, '/bar/order/get', { id: o8Main }), '查M8主单').batches[0].items[0]
  ok(await post(A, '/bar/pay/pay-items', { orderId: o8Main, method: CASH, itemIds: [it8m.id], requestId: rid() }), 'M8主单payItems付清68')
  board = ok(await get(A, '/bar/order/clear-board'), '跨桌同sitId查待清台')
  assert.ok(!board.clearable.some((x) => x.tableId === T.M8), '跨桌同sitId整组未达低消时，M8单桌绝不可进可清台')
  assert.ok(board.blocked.some((x) => x.tableId === T.M8 && x.blockReason.includes('低消')), 'M8必须标明整桌低消差额未补齐')
  const b8 = ok(await post(A, '/bar/order/clear-batch', { tableIds: [T.M8] }), '一键清台尝试清M8')
  assert.equal(b8.clearedTables, 0, '一键清台必须拦截跨桌同sitId未达低消的M8')
  assert.ok(b8.skipped.some((x) => x.tableId === T.M8 && x.reason.includes('低消')), '跳过原因须明报低消未补齐')
})
