// v1.3.0 Slice 5B · 财务报表分包下篇：服务员业绩表(#7) + 赠送报表(#8) L3 专项 E2E 测试
// 覆盖：
//   1) 权限门禁与日期/参数校验（无 canSeeSales / boardShowBizData=false / workbenchModules 缺项全拦；非法日期/跨度超限拦截）
//   2) #7 服务员业绩表（K3/K4）：
//      - 个人视图：全额累进阶梯实时核算 + 单品固定提成叠加 + 不计点单业绩商品隔离 + K1 会员卡 0% 扣减
//      - 团队视图：按现有多级部门 bar_dept 分组汇总，各团队合计 100% 等于顶部 total
//      - 无业绩视图：在职且业绩=0 的非店主服务员单列
//      - 下钻详情 /bar/report/waiter-perf/detail：按桌台分组逐行标注计提/不计提/支付扣减与固定提成，列表与详情 0 分误差
//   3) #7 部门权限过滤(viewDeptIds)与提成隐私脱敏(canSeeBooks=false)：
//      - 受限店长仅见授权部门子树成员与聚合 total，绝不泄露他部门金额与成员
//      - 无 canSeeBooks 时 matchedTierRateBp / tierCommission / fixedCommission / totalCommission / tiers 全部脱敏
//      - 越权查他部门员工 detail 直接拦截 PERM_DENIED
//   4) #8 赠送报表（K5 #8a/#8b/#8c）：
//      - 严格排除预设活动赠酒(promoId!=null)与系统商品券核销(promoName="系统商品券")，三处共用 BarAdjustService.isManualGift（同步校验 /bar/work/dashboard-cards）
//      - 精准扣除送了又退(fromGift=true)净额
//      - 展示员工月度赠送限额（独立设额 vs 跟随职位 vs 不限/店主）
//      - 按同一桌台号聚合卡片：正常消费桌算精准占比（含结清后部分退款重算）、0 消费桌显「全赠送」防除零、「查看消费」返回完整消费单
//      - 受限店长仅见授权部门成员赠酒，绝不泄露他部门赠酒记录
//   5) 双店租户严格隔离（B 店不可见 A 店业绩/赠酒，跨店探测 A 店 staffId 详情被拦截）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, barLogin, activateSession, setModules, rid, bizToday, addDays } from './lib.mjs'

const PERM_DENIED = 1100007000
const OUTPUT_DATE_INVALID = 1100013040
const WX = 1
const CASH = 3
const MEMBER = 5

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, code, what) => {
  if (code != null) assert.equal(r.code, code, `${what}期望错误码 ${code}，实得 ${r.code} ${r.msg}`)
  else assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`)
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, B
let deptRootId, deptAId, deptASubId, deptBId
let wA1, wA2Zero, wB1, mgrDeptANoBooks, noPermStaff, giftOnlyStaff
let areaA, tablesA = []
let catA, pCommFixed, pCommNormal, pNoOrderPerf, pGiftWine
let memberPhone, memberCardId

const loginStaff = async (shop, createRes) => {
  const uname = createRes.username || createRes.mobile
  const r = await barLogin(uname, createRes.initPassword, shop.tenantId)
  const act = await activateSession({ token: r.token, tenantId: shop.tenantId, userId: r.userId }, createRes.initPassword)
  return { token: act.token, tenantId: shop.tenantId, userId: r.userId, username: uname }
}

const payRemaining = async (who, orderId, method, { clearTable = true, cardId = undefined } = {}) => {
  const info = ok(await get(who, '/bar/pay/info', { orderId }), '取账单')
  const due = info.normalDue != null ? info.normalDue : (info.payable - info.paid)
  assert.ok(due > 0, `应收应大于 0，实得 ${due}`)
  if (method === MEMBER) {
    return ok(await post(who, '/bar/member/pay', {
      orderId, cardId, amount: due, clearTable, requestId: rid(),
    }), '会员卡收款')
  }
  const body = { orderId, method, amount: due, clearTable, requestId: rid() }
  const payId = ok(await post(who, '/bar/pay/pay', body), '收款')
  if (method === WX) {
    ok(await post(who, '/bar/pay/fake-confirm', { id: payId, method }), '模拟微信到账')
  }
  return payId
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'Slice5B报表测试')
  ;({ A, B } = ctx.shops)
  A.userId = (await barLogin(A.username, A.password)).userId
  B.userId = (await barLogin(B.username, B.password)).userId

  await setModules(ctx.root, A, ['member', 'perf', 'promo'], true)
  await setModules(ctx.root, B, ['member', 'perf'], true)

  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: '自动测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 20,
  }), '调A店账号上限')

  // 1) 部门树：总经办 -> 服务一部 -> 服务一小组；服务二部
  const tree = ok(await get(A, '/bar/dept/tree'), '初始化部门树')
  deptRootId = tree[0].id
  deptAId = ok(await post(A, '/bar/dept/create', {
    name: '服务一部', parentId: deptRootId, sort: 1, canBook: true, commissionEnabled: true,
  }), '建服务一部')
  deptASubId = ok(await post(A, '/bar/dept/create', {
    name: '服务一小组', parentId: deptAId, sort: 1, canBook: true, commissionEnabled: true,
  }), '建服务一小组')
  deptBId = ok(await post(A, '/bar/dept/create', {
    name: '服务二部', parentId: deptRootId, sort: 2, canBook: true, commissionEnabled: true,
  }), '建服务二部')

  // 2) 岗位与员工
  const posWaiterUnlimited = ok(await post(A, '/bar/staff/position-create', {
    name: '全能服务员',
    canVoid: true, canGift: true, giftLimited: false, giftCap: null, discountFloor: 50,
    canRefund: true, canShift: true, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    monthlyGiftCap: null,
  }), '建服务员岗(不限月赠额)')

  const posWaiterCapped = ok(await post(A, '/bar/staff/position-create', {
    name: '限额服务员',
    canVoid: true, canGift: true, giftLimited: false, giftCap: null, discountFloor: 80,
    canRefund: true, canShift: true, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    monthlyGiftCap: 50000, // 职位默认月限 ¥500
  }), '建限额服务员岗')

  // 受限店长：可看经营数据，但无 canSeeBooks（隐藏提成），且仅授权看服务一部(自动含子部门服务一小组)
  const posMgrSalesOnly = ok(await post(A, '/bar/staff/position-create', {
    name: '一部店长无看账',
    canVoid: true, canGift: true, giftLimited: false, giftCap: null, discountFloor: 50,
    canRefund: true, canShift: true, canCash: true,
    canStoreWineDirect: true, canAuditWine: true, canViewAllWine: true,
    canSeeSales: true, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { boardVisible: true, boardShowBizData: true },
  }), '建一部店长岗')

  // 无经营数据权（boardShowBizData=false）
  const posNoBoardData = ok(await post(A, '/bar/staff/position-create', {
    name: '隐藏数据岗',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: false, canAuditWine: false, canViewAllWine: false,
    canSeeSales: true, canSeeBooks: true, canPromo: false, canAdmin: false,
    extPerms: { boardVisible: true, boardShowBizData: false },
  }), '建隐藏数据岗')

  // 白名单仅开通 rpt_gift（不开通 rpt_staff）
  const posGiftOnly = ok(await post(A, '/bar/staff/position-create', {
    name: '仅赠送报表岗',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: false, canAuditWine: false, canViewAllWine: false,
    canSeeSales: true, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { boardVisible: true, boardShowBizData: true, workbenchModules: ['rpt_gift'] },
  }), '建仅赠送报表岗')

  const sfx = Date.now().toString().slice(-5)
  wA1 = await loginStaff(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '一部小王', mobile: '139' + sfx + '001', positionId: posWaiterCapped, deptId: deptAId,
  }), '建一部小王'))
  wA2Zero = await loginStaff(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '一小组挂零小李', mobile: '139' + sfx + '002', positionId: posWaiterUnlimited, deptId: deptASubId,
  }), '建一小组小李'))
  wB1 = await loginStaff(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '二部小张', mobile: '139' + sfx + '003', positionId: posWaiterUnlimited, deptId: deptBId,
  }), '建二部小张'))
  mgrDeptANoBooks = await loginStaff(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '一部店长', mobile: '139' + sfx + '004', positionId: posMgrSalesOnly, deptId: deptAId,
    viewDeptIds: [deptAId],
  }), '建一部店长'))
  noPermStaff = await loginStaff(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '无数据员', mobile: '139' + sfx + '005', positionId: posNoBoardData, deptId: deptRootId,
  }), '建无数据员'))
  giftOnlyStaff = await loginStaff(A, ok(await post(A, '/bar/staff/create-v2', {
    nickname: '仅看赠送员', mobile: '139' + sfx + '006', positionId: posGiftOnly, deptId: deptRootId,
  }), '建仅看赠送员'))

  // 3) 区域与桌台（10张桌 V1~V10）
  areaA = ok(await post(A, '/bar/area/create', { name: '卡座区' }), '建区域')
  const tIds = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'V', start: 1, count: 10, seats: 6 }), '建10张桌')
  tablesA = tIds.map((id, i) => ({ id, no: 'V' + (i + 1) }))

  // 4) 分类与商品
  catA = ok(await post(A, '/bar/category/create', { name: '洋酒特调' }), '建分类')
  pCommFixed = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '黑牌尊尼获加', price: 20000, countOrderPerf: true,
  }), '建固定提成计提酒')
  pCommNormal = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '金汤力特调', price: 10000, countOrderPerf: true,
  }), '建普通计提酒')
  pNoOrderPerf = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '不计提矿泉水', price: 5000, countOrderPerf: false,
  }), '建不计提商品')
  pGiftWine = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '百威赠饮', price: 8000, countOrderPerf: true,
  }), '建赠酒商品')

  // 5) 配置服务员阶梯提成（K3 全额累进：0~500元 5%，500元及以上 10%）+ 单品固定提成（黑牌每份 ¥20 = 2000分）
  ok(await post(A, '/bar/perf/rule-save', {
    rateBp: 0,
    topupRateBp: 0,
    waiterTiers: [
      { minAmount: 0, maxAmount: 50000, rateBp: 500 },
      { minAmount: 50000, maxAmount: null, rateBp: 1000 },
    ],
    products: [],
    groupons: [],
  }), '保存服务员阶梯规则')
  ok(await post(A, '/bar/perf/waiter-fixed-batch', {
    items: [{ productId: pCommFixed, amount: 2000 }],
  }), '设黑牌固定提成20元')
  // BarPerfService.effectiveFrom(now) 往后推 1~2 秒以隔离旧单，等 2.2s 确保新规则已正式生效
  await new Promise((r) => setTimeout(r, 2200))

  // 6) 建一个会员并充卡（用于测 K1 会员卡 0% 业绩扣减 & 系统商品券核销排除）
  memberPhone = '137' + sfx + '999'
  memberCardId = ok(await post(A, '/bar/member/create', { name: '黑卡林总', phone: memberPhone }), '建会员')
  ok(await post(A, '/bar/member/topup', { cardId: memberCardId, principal: 100000, gift: 0, payMethod: CASH, requestId: rid() }), '充卡1000元')
})

after(async () => {
  if (ctx) await ctx.cleanup()
})

test('1) 权限门禁与日期参数边界校验（#7 / #8）', async () => {
  // 无经营数据权限（canSeeSales=false 或 boardShowBizData=false）一律拦截
  fail(await get(wA1, '/bar/report/waiter-perf'), PERM_DENIED, '普通服务员查业绩表拦截')
  fail(await get(wA1, '/bar/report/waiter-perf/detail', { staffId: wA1.userId }), PERM_DENIED, '普通服务员查详情拦截')
  fail(await get(wA1, '/bar/report/gifts'), PERM_DENIED, '普通服务员查赠送表拦截')

  fail(await get(noPermStaff, '/bar/report/waiter-perf'), PERM_DENIED, 'boardShowBizData=false 查业绩表拦截')
  fail(await get(noPermStaff, '/bar/report/gifts'), PERM_DENIED, 'boardShowBizData=false 查赠送表拦截')

  // workbenchModules 精细白名单：仅开了 rpt_gift，开 rpt_gift 放行、开 rpt_staff 拦截
  ok(await get(giftOnlyStaff, '/bar/report/gifts'), '有rpt_gift白名单放行赠送报表')
  fail(await get(giftOnlyStaff, '/bar/report/waiter-perf'), PERM_DENIED, '无rpt_staff白名单拦业绩表')
  fail(await get(giftOnlyStaff, '/bar/report/waiter-perf/detail', { staffId: wA1.userId }), PERM_DENIED, '无rpt_staff白名单拦业绩详情')

  // 非法日期参数拦截
  const today = bizToday()
  const tomorrow = addDays(today, 1)
  fail(await get(A, '/bar/report/waiter-perf', { fromDate: tomorrow, toDate: tomorrow }), OUTPUT_DATE_INVALID, '#7未来日期拦截')
  fail(await get(A, '/bar/report/waiter-perf', { fromDate: today, toDate: addDays(today, -1) }), OUTPUT_DATE_INVALID, '#7起止倒挂拦截')
  fail(await get(A, '/bar/report/waiter-perf', { fromDate: addDays(today, -400), toDate: today }), OUTPUT_DATE_INVALID, '#7跨度超366天拦截')
  fail(await get(A, '/bar/report/gifts', { fromDate: 'bad-date' }), OUTPUT_DATE_INVALID, '#8非法格式拦截')
})

test('2) #7 服务员业绩表：阶梯累进 + 固定提成叠加 + K1 扣减 + 部门团队聚合 + 无业绩 + 下钻详情 0 分误差', async () => {
  // V1 桌：一部小王点 2 份黑牌(2*200=400元, 固定提成 2*20=40元) + 2 份金汤力(2*100=200元) + 1 份矿泉水(50元, 不计提) -> 现金 100% 结清
  // => V1 小王销售 650元，计提业绩 600元，不计提 50元，固定提成 40元
  const oV1 = ok(await post(wA1, '/bar/order/open', { tableId: tablesA[0].id, guests: 4 }), '开V1')
  ok(await post(wA1, '/bar/order/place', {
    orderId: oV1,
    items: [
      { productId: pCommFixed, quantity: 2 },
      { productId: pCommNormal, quantity: 2 },
      { productId: pNoOrderPerf, quantity: 1 },
    ],
  }), '小王V1点单')
  await payRemaining(wA1, oV1, CASH, { clearTable: true })

  // V2 桌：一部小王点 1 份黑牌(200元)，客人用会员卡(默认0%业绩占比)全额买单结清
  // => K1 扣减：销售 200元，计提业绩 0元，不计提 200元，单品固定提成也随 K1 归 0
  const oV2 = ok(await post(wA1, '/bar/order/open', { tableId: tablesA[1].id, guests: 2 }), '开V2')
  ok(await post(wA1, '/bar/order/place', {
    orderId: oV2,
    items: [{ productId: pCommFixed, quantity: 1 }],
  }), '小王V2点单')
  await payRemaining(wA1, oV2, MEMBER, { clearTable: true, cardId: memberCardId })

  // V3 桌：二部小张点 2 份金汤力(200元) -> 现金结清
  // => 小张计提业绩 200元（落入 0~500元 5% 档）=> 业绩提成 10元，固定提成 0，总提成 10元
  const oV3 = ok(await post(wB1, '/bar/order/open', { tableId: tablesA[2].id, guests: 2 }), '开V3')
  ok(await post(wB1, '/bar/order/place', {
    orderId: oV3,
    items: [{ productId: pCommNormal, quantity: 2 }],
  }), '小张V3点单')
  await payRemaining(wB1, oV3, CASH, { clearTable: true })

  // 店主查全店 #7 服务员业绩报表
  const rpt = ok(await get(A, '/bar/report/waiter-perf'), '店主查#7业绩表')
  assert.equal(rpt.showCommission, true)
  assert.equal(rpt.deptRestricted, false)
  assert.equal(rpt.tiers.length, 2)

  // 小王：销售 85000，计提 60000（命中 >=50000 10% 档 -> 业绩提成 6000），不计提 25000，固定提成 4000，总提成 10000
  const rowW1 = rpt.list.find((x) => x.staffId === wA1.userId)
  assert.ok(rowW1, '应有小王行')
  assert.equal(rowW1.amount, 85000)
  assert.equal(rowW1.commissionableAmount, 60000)
  assert.equal(rowW1.nonCommissionableAmount, 25000)
  assert.equal(rowW1.matchedTierRateBp, 1000)
  assert.equal(rowW1.tierCommission, 6000)
  assert.equal(rowW1.fixedCommission, 4000)
  assert.equal(rowW1.totalCommission, 10000)
  assert.equal(rowW1.deptId, deptAId)
  assert.equal(rowW1.deptName, '服务一部')

  // 小张：销售 20000，计提 20000（命中 5% 档 -> 业绩提成 1000），固定提成 0，总提成 1000
  const rowWB1 = rpt.list.find((x) => x.staffId === wB1.userId)
  assert.ok(rowWB1, '应有小张行')
  assert.equal(rowWB1.commissionableAmount, 20000)
  assert.equal(rowWB1.matchedTierRateBp, 500)
  assert.equal(rowWB1.tierCommission, 1000)
  assert.equal(rowWB1.fixedCommission, 0)
  assert.equal(rowWB1.totalCommission, 1000)

  // 顶部汇总严格恒等
  assert.equal(rpt.total.amount, 105000)
  assert.equal(rpt.total.commissionableAmount, 80000)
  assert.equal(rpt.total.nonCommissionableAmount, 25000)
  assert.equal(rpt.total.tierCommission, 7000)
  assert.equal(rpt.total.fixedCommission, 4000)
  assert.equal(rpt.total.totalCommission, 11000)

  // 团队视图：各部门聚合之和 === total，不重复计算
  const sumTeamAmt = rpt.teams.reduce((s, t) => s + t.amount, 0)
  const sumTeamComm = rpt.teams.reduce((s, t) => s + t.commissionableAmount, 0)
  const sumTeamPay = rpt.teams.reduce((s, t) => s + t.totalCommission, 0)
  assert.equal(sumTeamAmt, rpt.total.amount)
  assert.equal(sumTeamComm, rpt.total.commissionableAmount)
  assert.equal(sumTeamPay, rpt.total.totalCommission)

  const teamA = rpt.teams.find((t) => t.deptId === deptAId)
  assert.ok(teamA && teamA.members.some((m) => m.staffId === wA1.userId), '服务一部应包含小王')
  const teamASub = rpt.teams.find((t) => t.deptId === deptASubId)
  assert.ok(teamASub && teamASub.zeroMembers.some((z) => z.staffId === wA2Zero.userId), '服务一小组应包含挂零小李')

  // 无业绩清单：包含挂零小李，不含小王/小张/店主
  assert.ok(rpt.zeroList.some((z) => z.staffId === wA2Zero.userId), '无业绩应包含一小组小李')
  assert.equal(rpt.zeroList.some((z) => z.staffId === wA1.userId), false)
  assert.equal(rpt.zeroList.some((z) => z.staffId === wB1.userId), false)
  assert.equal(rpt.zeroList.some((z) => z.staffId === A.userId), false)

  // 下钻详情：小王明细与列表 0 分误差，按桌台分组标注计提/不计提/支付扣减与固定提成
  const det = ok(await get(A, '/bar/report/waiter-perf/detail', { staffId: wA1.userId }), '查小王详情')
  assert.equal(det.showCommission, true)
  assert.equal(det.staff.amount, rowW1.amount)
  assert.equal(det.staff.commissionableAmount, rowW1.commissionableAmount)
  assert.equal(det.staff.nonCommissionableAmount, rowW1.nonCommissionableAmount)
  assert.equal(det.staff.tierCommission, rowW1.tierCommission)
  assert.equal(det.staff.fixedCommission, rowW1.fixedCommission)
  assert.equal(det.staff.totalCommission, rowW1.totalCommission)
  assert.equal(det.tables.length, 2, '小王应有 V1、V2 两张桌')

  const flatItems = det.tables.flatMap((t) => t.items)
  assert.equal(flatItems.reduce((s, it) => s + it.netAmount, 0), rowW1.amount, '详情商品净额总和 0 分误差')
  assert.equal(flatItems.reduce((s, it) => s + it.commissionableAmount, 0), rowW1.commissionableAmount, '详情计提总和 0 分误差')
  assert.equal(flatItems.reduce((s, it) => s + it.nonCommissionableAmount, 0), rowW1.nonCommissionableAmount, '详情不计提总和 0 分误差')
  assert.equal(flatItems.reduce((s, it) => s + it.fixedCommission, 0), rowW1.fixedCommission, '详情固定提成总和 0 分误差')

  const v1Tab = det.tables.find((t) => t.tableNo === 'V1')
  const v2Tab = det.tables.find((t) => t.tableNo === 'V2')
  assert.ok(v1Tab && v2Tab)
  const v1Fixed = v1Tab.items.find((x) => x.productId === pCommFixed)
  const v1NoPerf = v1Tab.items.find((x) => x.productId === pNoOrderPerf)
  const v2K1 = v2Tab.items.find((x) => x.productId === pCommFixed)
  assert.equal(v1Fixed.commTag, '计提')
  assert.equal(v1Fixed.fixedCommission, 4000)
  assert.equal(v1NoPerf.commTag, '不计提')
  assert.equal(v1NoPerf.fixedCommission, 0)
  assert.equal(v2K1.commTag, '支付扣减不计提')
  assert.equal(v2K1.k1Deducted, true)
  assert.equal(v2K1.fixedCommission, 0)
})

test('3) #7 部门权限隔离（viewDeptIds 子树展开）+ 提成脱敏（canSeeBooks=false）', async () => {
  const rptMgr = ok(await get(mgrDeptANoBooks, '/bar/report/waiter-perf'), '一部店长查#7')
  assert.equal(rptMgr.deptRestricted, true)
  assert.equal(rptMgr.showCommission, false)
  assert.deepEqual(rptMgr.tiers, [], '无看账权不可泄露门店阶梯配置')

  // 仅包含服务一部(及子部门服务一小组)，严禁泄露二部小张
  assert.equal(rptMgr.list.some((x) => x.staffId === wA1.userId), true)
  assert.equal(rptMgr.list.some((x) => x.staffId === wB1.userId), false, '严禁泄露二部小张')
  assert.equal(rptMgr.teams.some((t) => t.deptId === deptBId), false, '严禁泄露二部团队')
  assert.equal(rptMgr.zeroList.some((z) => z.staffId === wA2Zero.userId), true, '子部门服务一小组应在授权范围内')

  // total 仅汇总授权部门（85000），严禁泄露全店总额（105000）
  assert.equal(rptMgr.total.amount, 85000)
  assert.equal(rptMgr.total.commissionableAmount, 60000)
  assert.equal(rptMgr.total.tierCommission, null)
  assert.equal(rptMgr.total.fixedCommission, null)
  assert.equal(rptMgr.total.totalCommission, null)

  const rowW1 = rptMgr.list.find((x) => x.staffId === wA1.userId)
  assert.equal(rowW1.matchedTierRateBp, null)
  assert.equal(rowW1.tierCommission, null)
  assert.equal(rowW1.fixedCommission, null)
  assert.equal(rowW1.totalCommission, null)

  // 查授权内员工详情：放行但提成全 null
  const detOk = ok(await get(mgrDeptANoBooks, '/bar/report/waiter-perf/detail', { staffId: wA1.userId }), '一部店长查小王详情')
  assert.equal(detOk.showCommission, false)
  assert.equal(detOk.staff.tierCommission, null)
  assert.equal(detOk.staff.fixedCommission, null)
  assert.equal(detOk.staff.totalCommission, null)
  assert.ok(detOk.tables.every((t) => t.fixedCommission === null && t.items.every((it) => it.fixedCommission === null && it.unitFixedCommission === null)))

  // 越权查二部小张详情：必须拦 PERM_DENIED
  fail(await get(mgrDeptANoBooks, '/bar/report/waiter-perf/detail', { staffId: wB1.userId }), PERM_DENIED, '越权查二部员工详情必须拦截')
})

test('4) #8 赠送报表：排除商品券/预设优惠 + 扣退赠 + 月度限额 + 桌台占比/全赠送 + 查看消费 + 部门隔离', async () => {
  // 4.1 准备一条预设赠送优惠（promoId!=null）与一张系统商品券（promoName="系统商品券"），验证二者必须被 #8 与 dashboard-cards 双重排除
  const promoGiftId = ok(await post(A, '/bar/promo/create', {
    name: '生日活动赠饮', type: 3, giftProductId: pGiftWine,
  }), '建预设赠饮活动')
  const tplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '百威系统商品券', couponType: 1, productId: pGiftWine, validMode: 2, validDays: 7, totalStock: 10, maxPerTable: 5,
  }), '建系统商品券模板')
  ok(await post(A, '/bar/member/coupon-issue', {
    cardId: memberCardId, items: [{ templateId: tplId, quantity: 1 }], requestId: rid(),
  }), '发放系统商品券')
  const coupons = ok(await get(A, '/bar/member/coupons', { phone: memberPhone, onlyUnused: true }), '查未用商品券')
  assert.ok(coupons.length >= 1)
  const couponCode = coupons[0].code

  // 4.2 V4 桌（正常消费 + 手动赠 + 送了又退 + 预设活动赠 + 系统商品券核销）：
  // - 正价点 5 份黑牌 = 1000元，后结/微信付清 1000元
  // - 小王手动赠 2 份百威赠饮(160元)，另手动赠 1 份百威赠饮(80元)后立即退赠(part='gift') -> 净手动赠 2 份 160元
  // - 同时应用预设活动赠 1 份百威 + 核销系统商品券 1 份百威 -> 均不得计入 #8！
  const oV4 = ok(await post(wA1, '/bar/order/open', { tableId: tablesA[3].id, guests: 5 }), '开V4')
  ok(await post(wA1, '/bar/order/place', {
    orderId: oV4,
    items: [
      { productId: pCommFixed, quantity: 5 },
      { productId: pGiftWine, quantity: 4 }, // 其中 2 份手动赠，1 份手动赠后退赠，1 份给预设活动赠
    ],
  }), 'V4点单')
  const v4Detail = ok(await get(A, '/bar/order/get', { id: oV4 }), '读V4')
  const v4GiftLine = v4Detail.batches.flatMap((b) => b.items).find((it) => it.productId === pGiftWine)
  assert.ok(v4GiftLine)
  // 先用预设活动赠 1 份（会从 v4GiftLine 转赠 1 份）
  ok(await post(A, '/bar/promo/apply', { orderId: oV4, promoId: promoGiftId }), 'V4应用预设赠饮活动')
  // 小王手动赠 2 份
  ok(await post(wA1, '/bar/order/gift-item', { itemId: v4GiftLine.id, quantity: 2, reason: '熟客招待', requestId: rid() }), '小王手动赠2份')
  // 小王再手动赠 1 份，随后退赠 1 份
  ok(await post(wA1, '/bar/order/gift-item', { itemId: v4GiftLine.id, quantity: 1, reason: '误赠测试', requestId: rid() }), '小王手动赠1份')
  ok(await post(wA1, '/bar/order/void-item', { itemId: v4GiftLine.id, quantity: 1, part: 'gift', reason: '误赠退回', requestId: rid() }), '退回误赠1份')
  // 核销系统商品券 1 份
  ok(await post(A, '/bar/order/groupon-scan-verify', { orderId: oV4, code: couponCode, requestId: rid() }), 'V4核销系统商品券')
  // 结清 V4（正价应付 = 5 * 20000 = 100000 分）
  const payIdV4 = await payRemaining(A, oV4, CASH, { clearTable: true })

  // 4.3 V5 桌（全赠送 0 消费桌，防除零）：
  // - 小王在 V5 桌仅手动赠送 1 份百威(80元)，没有任何正价消费（保持在座未结即可验证 0 消费全赠送）
  const oV5 = ok(await post(wA1, '/bar/order/open', { tableId: tablesA[4].id, guests: 2 }), '开V5')
  ok(await post(wA1, '/bar/order/place', {
    orderId: oV5,
    items: [{ productId: pGiftWine, quantity: 1 }],
  }), 'V5点1份百威')
  const v5Item = ok(await get(A, '/bar/order/get', { id: oV5 }), '读V5').batches.flatMap((b) => b.items)[0]
  ok(await post(wA1, '/bar/order/gift-item', { itemId: v5Item.id, quantity: 1, reason: 'VIP全赠试饮', requestId: rid() }), '小王V5全赠1份')

  // 4.4 V6 桌（二部小张手动赠 1 份百威 80元，用于校验月限=不限 & 部门权限隔离）
  const oV6 = ok(await post(wB1, '/bar/order/open', { tableId: tablesA[5].id, guests: 2 }), '开V6')
  ok(await post(wB1, '/bar/order/place', {
    orderId: oV6,
    items: [
      { productId: pCommNormal, quantity: 2 }, // 200元消费
      { productId: pGiftWine, quantity: 1 },   // 80元赠酒 -> 占比 80/200 = 40%
    ],
  }), 'V6点单')
  const v6GiftItem = ok(await get(A, '/bar/order/get', { id: oV6 }), '读V6').batches.flatMap((b) => b.items).find((it) => it.productId === pGiftWine)
  ok(await post(wB1, '/bar/order/gift-item', { itemId: v6GiftItem.id, quantity: 1, reason: '二部熟客', requestId: rid() }), '小张V6赠1份')

  // 4.5 校验店主查 #8 赠送报表
  const gr = ok(await get(A, '/bar/report/gifts'), '店主查#8赠送报表')
  assert.equal(gr.deptRestricted, false)
  // 全店净手动赠酒：小王(V4 16000 + V5 8000 = 24000, 3份) + 小张(V6 8000, 1份) = 32000, 4份（商品券 8000 与预设活动 8000 彻底排除！）
  assert.equal(gr.totalGiftAmount, 32000, '必须严格排除商品券核销与预设活动赠，并扣除送了又退')
  assert.equal(gr.totalGiftQty, 4)
  assert.equal(gr.staffCount, 2)
  assert.equal(gr.tableCount, 3)

  // 按总赠送金额降序：小王第 1，小张第 2
  assert.equal(gr.list[0].staffId, wA1.userId)
  assert.equal(gr.list[0].monthlyGiftCap, 50000, '小王月度限额应为 50000 分（¥500）')
  assert.equal(gr.list[0].totalGiftAmount, 24000)
  assert.equal(gr.list[0].totalGiftQty, 3)
  assert.equal(gr.list[0].tables.length, 2)

  // V4 桌台卡：赠酒 16000 / 买单消费 100000 = 16% (1600bp)，且「查看消费」带完整订单明细
  const cardV4 = gr.list[0].tables.find((t) => t.tableNo === 'V4')
  assert.ok(cardV4)
  assert.equal(cardV4.giftQty, 2)
  assert.equal(cardV4.giftAmount, 16000)
  assert.equal(cardV4.tableConsumeAmount, 100000)
  assert.equal(cardV4.fullGift, false)
  assert.equal(cardV4.giftRatioBp, 1600)
  assert.equal(cardV4.giftRatioText, '16%')
  assert.equal(cardV4.orders.length, 1)
  assert.equal(cardV4.orders[0].orderId, oV4)
  assert.ok(cardV4.orders[0].items.some((it) => it.name === '黑牌尊尼获加' && it.quantity === 5 && !it.gifted), '查看消费应包含正价消费商品')

  // V5 桌台卡：买单消费 0 -> 显「全赠送」防除零
  const cardV5 = gr.list[0].tables.find((t) => t.tableNo === 'V5')
  assert.ok(cardV5)
  assert.equal(cardV5.giftQty, 1)
  assert.equal(cardV5.giftAmount, 8000)
  assert.equal(cardV5.tableConsumeAmount, 0)
  assert.equal(cardV5.fullGift, true)
  assert.equal(cardV5.giftRatioBp, null)
  assert.equal(cardV5.giftRatioText, '全赠送')

  // 小张：月度限额不限(null)，V6 占比 8000 / 20000 = 40%
  assert.equal(gr.list[1].staffId, wB1.userId)
  assert.equal(gr.list[1].monthlyGiftCap, null, '小张月度限额不限应为 null')
  const cardV6 = gr.list[1].tables.find((t) => t.tableNo === 'V6')
  assert.equal(cardV6.giftRatioBp, 4000)
  assert.equal(cardV6.giftRatioText, '40%')

  // 4.6 同步校验 /bar/work/dashboard-cards 的 staffGifts 也已排除系统商品券并套用部门隔离
  const cardsOwner = ok(await get(A, '/bar/work/dashboard-cards'), '店主查看板卡片')
  const cardSumGift = cardsOwner.staffGifts.reduce((s, x) => s + x.totalAmount, 0)
  assert.equal(cardSumGift, 32000, 'dashboard-cards 赠送总额必须与 #8 一致排除商品券')

  // 4.7 一部店长查 #8 与 dashboard-cards：只见一部小王，不见二部小张
  const grMgr = ok(await get(mgrDeptANoBooks, '/bar/report/gifts'), '一部店长查#8')
  assert.equal(grMgr.deptRestricted, true)
  assert.equal(grMgr.list.length, 1)
  assert.equal(grMgr.list[0].staffId, wA1.userId)
  assert.equal(grMgr.totalGiftAmount, 24000)
  const cardsMgr = ok(await get(mgrDeptANoBooks, '/bar/work/dashboard-cards'), '一部店长查看板卡片')
  assert.equal(cardsMgr.staffGifts.some((x) => x.staffId === wB1.userId), false, '看板卡片同样不可泄露二部赠酒')

  // 4.8 V4 结清后部分退款 200 元（退掉 1 份黑牌，净消费降为 800 元），赠送占比应实时重算为 16000/80000 = 20%
  const v4FixedItem = v4Detail.batches.flatMap((b) => b.items).find((it) => it.productId === pCommFixed)
  ok(await post(A, '/bar/pay/refund', {
    orderId: oV4,
    paymentId: payIdV4,
    amount: 20000,
    reason: '售后部分退',
    items: [{ itemId: v4FixedItem.id, quantity: 1 }],
    requestId: rid(),
  }), 'V4结清后部分退200元')
  const grAfterRefund = ok(await get(A, '/bar/report/gifts'), '退款后再查#8')
  const cardV4After = grAfterRefund.list[0].tables.find((t) => t.tableNo === 'V4')
  assert.equal(cardV4After.tableConsumeAmount, 80000, 'V4净买单消费应扣掉结清后退款200元')
  assert.equal(cardV4After.giftRatioBp, 2000, 'V4赠送占比应重算为 20%')
  assert.equal(cardV4After.giftRatioText, '20%')
})

test('5) 双店租户严格隔离（B 店不可见 A 店数据，且跨店查 A 员工详情被拦截）', async () => {
  const bPerf = ok(await get(B, '/bar/report/waiter-perf'), 'B店查#7')
  assert.equal(bPerf.list.length, 0)
  assert.equal(bPerf.total.amount, 0)

  const bGift = ok(await get(B, '/bar/report/gifts'), 'B店查#8')
  assert.equal(bGift.list.length, 0)
  assert.equal(bGift.totalGiftAmount, 0)

  // B 店试图用 A 店小王 staffId 探测详情 -> 必须拦截，不得返回 A 店数据或名字
  fail(await get(B, '/bar/report/waiter-perf/detail', { staffId: wA1.userId }), null, 'B店跨店探测A店员工详情必须拦截')
})

test('6) L3 双红队深度回归：签单全退作废归零 + 合台(STATUS_MERGED)追踪 + 留桌续赠(takeOver链) + workbenchModules看板裁剪', async () => {
  // 6.1 workbenchModules 看板卡片裁剪：giftOnlyStaff 仅授权 rpt_gift，dashboard-cards 严禁泄露 waiterOrderRank / tableRank / productSalesRank / outputStatus
  const cardsGiftOnly = ok(await get(giftOnlyStaff, '/bar/work/dashboard-cards'), '仅赠送权查看板卡片')
  assert.deepEqual(cardsGiftOnly.waiterOrderRank, [], '无rpt_staff白名单严禁返回waiterOrderRank')
  assert.deepEqual(cardsGiftOnly.tableRank, [], '无rpt_table白名单严禁返回tableRank')
  assert.deepEqual(cardsGiftOnly.productSalesRank, [], '无rpt_goods白名单严禁返回productSalesRank')
  assert.deepEqual(cardsGiftOnly.outputStatus, [], '无rpt_goods白名单严禁返回outputStatus')
  assert.ok(cardsGiftOnly.staffGifts.length >= 1, '已授权rpt_gift应正常返回staffGifts')

  // 6.2 签单原位全退作废（Carbon P0-1）：V7 正价 1000元 + 小王手动赠 160元 -> 全额签单结清 -> /bar/pay/refund-all 原位作废
  // 断言：#8 V7 买单消费归 0 显「全赠送」且 orders[0].consumeAmount===0；#9 V7 不计有效消费与开台
  const oV7 = ok(await post(wA1, '/bar/order/open', { tableId: tablesA[6].id, guests: 4 }), '开V7')
  ok(await post(wA1, '/bar/order/place', {
    orderId: oV7,
    items: [
      { productId: pCommFixed, quantity: 5 }, // 1000元
      { productId: pGiftWine, quantity: 2 },  // 160元转手动赠
    ],
  }), 'V7点单')
  const v7GiftLine = ok(await get(A, '/bar/order/get', { id: oV7 }), '读V7').batches.flatMap((b) => b.items).find((it) => it.productId === pGiftWine)
  ok(await post(wA1, '/bar/order/gift-item', { itemId: v7GiftLine.id, quantity: 2, reason: '签单全退回归', requestId: rid() }), 'V7手动赠2份')
  ok(await post(A, '/bar/pay/credit-sign', { orderId: oV7, creditStaffUserId: A.userId, requestId: rid() }), 'V7全额签单结清')
  ok(await post(A, '/bar/pay/refund-all', { orderId: oV7, reason: '签单原位作废', requestId: rid() }), 'V7原位全退作废')

  const grAfterVoidCredit = ok(await get(A, '/bar/report/gifts'), '签单全退后查#8')
  const w1After7 = grAfterVoidCredit.list.find((x) => x.staffId === wA1.userId)
  const cardV7 = w1After7.tables.find((t) => t.tableNo === 'V7')
  assert.ok(cardV7, '应有V7赠酒卡')
  assert.equal(cardV7.tableConsumeAmount, 0, '纯签单全退作废后买单消费必须归 0')
  assert.equal(cardV7.fullGift, true)
  assert.equal(cardV7.giftRatioText, '全赠送')
  assert.equal(cardV7.orders[0].consumeAmount, 0, '查看消费中该单consumeAmount同样必须为 0')

  const tsAfter7 = ok(await get(A, '/bar/report/table-status'), '签单全退后查#9')
  assert.equal(tsAfter7.tables.some((t) => t.tableNo === 'V7'), false, '#9 纯签单全退作废桌不再计入消费与开台')

  // 6.3 合台（STATUS_MERGED）追踪回归（Carbon P0-2 + Helium P1-1）：
  // V8 点正价 300元 + 手动赠 80元；V9 点正价 700元；将 V8 并入 V9，再把 V9 现金结清 1000元
  // 断言：赠酒卡片归入 V9（绝不残留 V8 幽灵未付单），V9 tableConsumeAmount=100000，占比 8000/100000 = 8%，查看消费明细非空
  const oV8 = ok(await post(wA1, '/bar/order/open', { tableId: tablesA[7].id, guests: 2 }), '开V8')
  ok(await post(wA1, '/bar/order/place', {
    orderId: oV8,
    items: [
      { productId: pCommNormal, quantity: 3 }, // 300元
      { productId: pGiftWine, quantity: 1 },   // 80元手动赠
    ],
  }), 'V8点单')
  const v8GiftLine = ok(await get(A, '/bar/order/get', { id: oV8 }), '读V8').batches.flatMap((b) => b.items).find((it) => it.productId === pGiftWine)
  ok(await post(wA1, '/bar/order/gift-item', { itemId: v8GiftLine.id, quantity: 1, reason: '合台前赠酒', requestId: rid() }), 'V8手动赠1份')

  const oV9 = ok(await post(wA1, '/bar/order/open', { tableId: tablesA[8].id, guests: 4 }), '开V9')
  ok(await post(wA1, '/bar/order/place', {
    orderId: oV9,
    items: [{ productId: pCommNormal, quantity: 7 }], // 700元
  }), 'V9点单')
  ok(await post(A, '/bar/order/merge', { fromId: oV8, toId: oV9 }), '将V8并入V9')
  await payRemaining(A, oV9, CASH, { clearTable: true })

  const grAfterMerge = ok(await get(A, '/bar/report/gifts'), '合台后查#8')
  const w1AfterMerge = grAfterMerge.list.find((x) => x.staffId === wA1.userId)
  assert.equal(w1AfterMerge.tables.some((t) => t.tableNo === 'V8'), false, '并台后不得残留旧死壳 V8 幽灵卡片')
  const cardV9 = w1AfterMerge.tables.find((t) => t.tableNo === 'V9')
  assert.ok(cardV9, '合台赠酒必须归集到存活目标桌 V9')
  assert.equal(cardV9.giftAmount, 8000)
  assert.equal(cardV9.tableConsumeAmount, 100000, 'V9买单消费应等于并台后整单实结 1000元')
  assert.equal(cardV9.fullGift, false)
  assert.equal(cardV9.giftRatioBp, 800)
  assert.equal(cardV9.giftRatioText, '8%')
  assert.equal(cardV9.orders.length, 1)
  assert.equal(cardV9.orders[0].orderId, oV9)
  assert.ok(cardV9.orders[0].items.length >= 2, '查看消费应包含并入后的完整商品明细')

  // 6.4 同坐次已结清留桌续单（takeOver nextOrderId 链）回归（Carbon P1-1）：
  // V10 先点 1000元 现金结清但留桌（clearTable: false），再由二部小张调 /bar/order/place-gift 续赠 1 份百威(80元)
  // 断言：#8 中 V10 卡片自动串联主消费单，tableConsumeAmount=100000，占比 800bp(8%)，非「全赠送」，且 orders 包含 2 笔订单
  const oV10 = ok(await post(wB1, '/bar/order/open', { tableId: tablesA[9].id, guests: 4 }), '开V10')
  ok(await post(wB1, '/bar/order/place', {
    orderId: oV10,
    items: [{ productId: pCommFixed, quantity: 5 }], // 1000元
  }), 'V10点1000元')
  await payRemaining(wB1, oV10, CASH, { clearTable: false })
  ok(await post(wB1, '/bar/order/place-gift', {
    orderId: oV10,
    items: [{ productId: pGiftWine, quantity: 1 }],
    remark: '买单留桌加赠果盘啤酒',
    requestId: rid(),
  }), 'V10留桌续赠1份百威')

  const grAfterTakeOver = ok(await get(A, '/bar/report/gifts'), '留桌续赠后查#8')
  const wbAfter10 = grAfterTakeOver.list.find((x) => x.staffId === wB1.userId)
  const cardV10 = wbAfter10.tables.find((t) => t.tableNo === 'V10')
  assert.ok(cardV10, '应有V10赠酒卡')
  assert.equal(cardV10.giftAmount, 8000)
  assert.equal(cardV10.tableConsumeAmount, 100000, '同坐次留桌续赠必须串联主消费单 1000元，绝不误判全赠送')
  assert.equal(cardV10.fullGift, false)
  assert.equal(cardV10.giftRatioBp, 800)
  assert.equal(cardV10.giftRatioText, '8%')
  assert.equal(cardV10.orders.length, 2, '查看消费应同时展示主消费单与续赠单')
})
