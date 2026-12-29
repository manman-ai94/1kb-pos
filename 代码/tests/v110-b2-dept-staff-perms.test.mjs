// 1.1.0 Batch 2（多级部门 + 职位 6 区精细权限 + 员工工号/月度赠额/金额遮罩/操作日志）全链路自动化测试
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, login, activateSession, rid } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const loginAs = async (shop, res) => {
  const token = await login(shop.tenantId, res.username, res.initPassword)
  const act = await activateSession({ tenantId: shop.tenantId, userId: res.userId, token }, res.initPassword)
  return { tenantId: shop.tenantId, userId: res.userId, token: act.token }
}

let ctx, A, B
let areaId, tableA1, tableA2, catId, prod1, prod2
let deptRootId, deptSalesId, deptGroup1Id, deptKitchenId
let posWaiter, posManager, posMasked, posWeakAdmin
let staffWaiter, staffMasked, staffWeakAdmin, staffKitchen

before(async () => {
  ctx = await createShops(['A', 'B'], 'v110B2部门员工权限')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'member', 'perf'])
  await setModules(ctx.root, B, ['wine', 'member', 'perf'])

  areaId = ok(await post(A, '/bar/area/create', { name: '大厅', sort: 1 }), '建区')
  tableA1 = ok(await post(A, '/bar/table/create', { areaId, no: 'A1', seats: 4, sort: 1 }), '建桌A1')
  tableA2 = ok(await post(A, '/bar/table/create', { areaId, no: 'A2', seats: 4, sort: 2 }), '建桌A2')
  catId = ok(await post(A, '/bar/category/create', { name: '烈酒', sort: 1 }), '建分类')
  prod1 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '威士忌单杯', price: 1000, status: 0, sort: 1 }), '建酒1')
  prod2 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '干邑限定', price: 2000, status: 0, sort: 2 }), '建酒2')

  // 开班（便于测赠送、开台、业绩等）
  ok(await post(A, '/bar/shift/open', { openingCash: 50000 }), 'A开班')
})

after(async () => {
  if (ctx) await ctx.cleanup()
})

test('1) 多级部门：默认总经办自动兜底、3 级上限、环引用拦截、订台/提成开关联动', async () => {
  const tree0 = ok(await get(A, '/bar/dept/tree'), '查初始部门树')
  assert.ok(tree0.length >= 1, '自动兜底总经办')
  deptRootId = tree0[0].id
  assert.equal(tree0[0].name, '总经办')

  // 二级：营销部（可订台、可提成）
  deptSalesId = ok(await post(A, '/bar/dept/create', {
    name: '营销部', parentId: deptRootId, sort: 1, canBook: true, commissionEnabled: true,
  }), '建二级部门营销部')
  // 三级：营销一组
  deptGroup1Id = ok(await post(A, '/bar/dept/create', {
    name: '营销一组', parentId: deptSalesId, sort: 1, canBook: true, commissionEnabled: true,
  }), '建三级部门营销一组')
  // 四级应拦截
  fail(await post(A, '/bar/dept/create', {
    name: '四级越界组', parentId: deptGroup1Id, sort: 1,
  }), '第4级部门应拦截')

  // 环引用拦截（把营销部挂到营销一组下面）
  fail(await post(A, '/bar/dept/update', {
    id: deptSalesId, name: '营销部', parentId: deptGroup1Id, sort: 1, canBook: true, commissionEnabled: true,
  }), '环引用修改应拦截')

  // 建一个「后厨部」：不可订台、关闭提成
  deptKitchenId = ok(await post(A, '/bar/dept/create', {
    name: '后厨部', parentId: deptRootId, sort: 2, canBook: false, commissionEnabled: false,
  }), '建后厨部')

  // 创建普通岗位给后厨员工
  posWaiter = ok(await post(A, '/bar/staff/position-create', {
    name: '吧台服务员',
    canVoid: false, canGift: true, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    monthlyGiftCap: 5000,
  }), '建服务员岗')

  const suffix = Date.now().toString().slice(-5)
  const kRes = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '后厨小张',
    mobile: '138' + suffix + '101',
    positionId: posWaiter,
    deptId: deptKitchenId,
  }), 'create-v2建后厨员工')
  assert.ok(kRes.userId > 0)
  assert.ok(kRes.staffNo && /^\d{2,}$/.test(kRes.staffNo), `应生成补零工号，实得 ${kRes.staffNo}`)
  assert.ok(kRes.initPassword && kRes.initPassword.length >= 6, '密码留空应返回安全初始密码')

  // 用生成的初始密码真登录验证
  staffKitchen = await loginAs(A, kRes)
  assert.equal(staffKitchen.userId, kRes.userId)

  // commissionEnabled=false：后厨小张不应出现在导购/营销员候选列表中
  const opts = ok(await get(A, '/bar/order/staff-options'), '查营销员候选')
  assert.equal(opts.some((x) => x.userId === kRes.userId), false, '关闭提成部门员工不应出现在营销员候选')

  // canBook=false：后厨小张发起订台应被拦截
  fail(await post(staffKitchen, '/bar/reserve/create', {
    tableId: tableA2, guestName: '王先生', guestPhone: '13900001111', guests: 4, arriveAt: '21:00',
  }), '不可订台部门员工建预订应拦截')

  // 有员工的部门不允许删除
  fail(await post(A, '/bar/dept/delete', { id: deptKitchenId }), '有员工的部门不可删除')
  // 有子部门的部门不允许删除
  fail(await post(A, '/bar/dept/delete', { id: deptSalesId }), '有子部门的部门不可删除')
})

test('2) 员工工号唯一、月度赠额跟随 vs customGiftCap 锁定、批量设赠额', async () => {
  const suffix = Date.now().toString().slice(-5)
  // 手机号必填校验
  fail(await post(A, '/bar/staff/create-v2', {
    nickname: '无号员工', mobile: '', positionId: posWaiter, deptId: deptSalesId,
  }), '缺手机号应拦截')

  const s1 = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '营销小王',
    mobile: '138' + suffix + '201',
    positionId: posWaiter,
    deptId: deptSalesId,
    staffNo: '08',
  }), '建员工08')
  assert.equal(s1.staffNo, '08')
  staffWaiter = await loginAs(A, s1)

  // 重复工号应拦截
  fail(await post(A, '/bar/staff/create-v2', {
    nickname: '撞号员工',
    mobile: '138' + suffix + '202',
    positionId: posWaiter,
    deptId: deptSalesId,
    staffNo: '08',
  }), '重复工号应拦截')

  const s2 = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '营销小陈',
    mobile: '138' + suffix + '203',
    positionId: posWaiter,
    deptId: deptGroup1Id,
    monthlyGiftCap: 3000,
    customGiftCap: true, // 个人独立月度赠额，不跟随职位变动
  }), '建独立月赠额员工')

  // 修改职位月度赠额从 5000 -> 8000
  ok(await post(A, '/bar/staff/position-update', {
    id: posWaiter,
    name: '吧台服务员',
    canVoid: false, canGift: true, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    monthlyGiftCap: 8000,
    monthlyCapProvided: true,
  }), '更新职位月度赠额为8000')

  const list1 = ok(await get(A, '/bar/staff/list'), '查员工列表')
  const r1 = list1.find((x) => x.userId === s1.userId)
  const r2 = list1.find((x) => x.userId === s2.userId)
  assert.equal(r1.monthlyGiftCap, 8000, 'customGiftCap=false 员工应跟随职位更新为 8000')
  assert.equal(r1.customGiftCap, false)
  assert.equal(r2.monthlyGiftCap, 3000, 'customGiftCap=true 员工绝不被职位修改覆盖')
  assert.equal(r2.customGiftCap, true)

  // 批量设置员工月度赠送额度
  const updatedCnt = ok(await post(A, '/bar/staff/batch-gift-cap', {
    userIds: [s1.userId, s2.userId],
    monthlyGiftCap: 2500,
    followPosition: false,
  }), '批量设月度赠额为2500')
  assert.equal(updatedCnt, 2)

  const list2 = ok(await get(A, '/bar/staff/list'), '重查员工列表')
  assert.equal(list2.find((x) => x.userId === s1.userId).monthlyGiftCap, 2500)
  assert.equal(list2.find((x) => x.userId === s2.userId).monthlyGiftCap, 2500)
})

test('3) 月度赠送额度原子并发锁（FOR UPDATE）+ 个人赠品白名单优先 + 退赠返还已用额', async () => {
  // 给 staffWaiter 设月度赠额 = 2000 分（恰好够送 2 杯 prod1[1000分]），个人白名单仅允许 [prod1]
  ok(await post(A, '/bar/staff/update-v2', {
    userId: staffWaiter.userId,
    nickname: '营销小王',
    mobile: '13899001122',
    positionId: posWaiter,
    deptId: deptSalesId,
    staffNo: '08',
    giftOverrideProvided: true,
    giftProductIdsOverride: [prod1],
    monthlyCapProvided: true,
    monthlyGiftCap: 2000,
    customGiftCap: true,
  }), '设置小王月赠额2000及白名单[prod1]')

  // 开台 A1 并下 5 杯 prod1 + 1 杯 prod2
  const ordId = ok(await post(A, '/bar/order/open', { tableId: tableA1, guests: 2, staffId: staffWaiter.userId }), '开台A1')
  ok(await post(A, '/bar/order/place', {
    orderId: ordId,
    requestId: rid(),
    items: [
      { productId: prod1, quantity: 5 },
      { productId: prod2, quantity: 1 },
    ],
  }), 'A1下单')

  const detail = ok(await get(A, '/bar/order/get', { id: ordId }), '查A1详情')
  const allItems = detail.batches.flatMap((b) => b.items)
  const item1 = allItems.find((i) => i.productId === prod1)
  const item2 = allItems.find((i) => i.productId === prod2)

  // 白名单拦截：staffWaiter 赠送 prod2 应失败
  fail(await post(staffWaiter, '/bar/order/gift-item', {
    itemId: item2.id, quantity: 1, reason: '越白名单', requestId: rid(),
  }), '不在员工个人赠品白名单内应拦截')

  // 并发 5 个请求同时赠 1 杯 prod1（每杯 1000 分，月额度仅 2000 分）-> 最多只能成功 2 次！
  const results = await Promise.all(
    Array.from({ length: 5 }, () => post(staffWaiter, '/bar/order/gift-item', {
      itemId: item1.id, quantity: 1, reason: '并发抢赠', requestId: rid(),
    })),
  )
  const okCount = results.filter((r) => r.code === 0).length
  assert.equal(okCount, 2, `月额度 2000 分并发 5 次赠 1000 分酒，应严格只成功 2 次，实得 ${okCount}`)

  // 查员工当月已用额应正好 2000，剩余 0
  const quota1 = ok(await get(staffWaiter, '/bar/order/gift-quota'), '查赠额余量')
  assert.equal(quota1.monthlyCap, 2000)
  assert.equal(quota1.monthlyUsed, 2000)
  assert.equal(quota1.monthlyLeft, 0)

  // 先退 1 杯收费杯（5杯里3杯收费+2杯赠送）：不该错误退回赠额
  ok(await post(A, '/bar/order/void-item', {
    itemId: item1.id, quantity: 1, reason: '退1杯收费酒', requestId: rid(),
  }), '退1杯收费酒')
  const quotaMid = ok(await get(staffWaiter, '/bar/order/gift-quota'), '退收费杯后查赠额')
  assert.equal(quotaMid.monthlyUsed, 2000, '仅退收费杯不应误退月赠额')

  // 再退 3 杯（剩余2杯收费 + 1杯赠送）-> 其中 1 杯赠品被退，月已用应自动退回到 1000，剩余 1000
  ok(await post(A, '/bar/order/void-item', {
    itemId: item1.id, quantity: 3, reason: '含1杯赠品退掉', requestId: rid(),
  }), '退含1杯赠品')

  const quota2 = ok(await get(staffWaiter, '/bar/order/gift-quota'), '退赠后查赠额余量')
  assert.equal(quota2.monthlyUsed, 1000, '退赠 1 杯后月已用应自动返还为 1000')
  assert.equal(quota2.monthlyLeft, 1000)
})

test('4) 金额隐私遮罩真闭环（后端 VO 置零+打标）与 within() 严防权限越级', async () => {
  const suffix = Date.now().toString().slice(-5)
  // 创建带金额遮罩 + 有限权限的「受限管理员」岗位（用来测试 within 越权拦截）
  posWeakAdmin = ok(await post(A, '/bar/staff/position-create', {
    name: '受限店助',
    canVoid: false, canGift: true, giftLimited: true, giftCap: 3000, discountFloor: 90,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: true,
    monthlyGiftCap: 4000,
    extPerms: {
      hideTableCardAmount: true,
      hideOrderAmount: true,
      hideTopupAmount: true,
      hideGiftAmount: true,
      workbenchModules: ['orders', 'staff_mgr', 'role_mgr'],
    },
  }), '建受限店助岗')

  const wa = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '店助小赵',
    mobile: '138' + suffix + '301',
    positionId: posWeakAdmin,
    deptId: deptSalesId,
  }), '建店助账号')
  staffWeakAdmin = await loginAs(A, wa)

  // 金额遮罩验证：open-list 上店主看真金额 > 0，受限店助看 amountMasked=true 且金额全归 0
  const ownerOpen = ok(await get(A, '/bar/order/open-list'), '店主查开台列表')
  const a1Owner = ownerOpen.find((x) => x.tableId === tableA1)
  assert.ok(a1Owner && a1Owner.amount > 0, '店主应看到真实金额')

  const maskedOpen = ok(await get(staffWeakAdmin, '/bar/order/open-list'), '遮罩角色查开台列表')
  const a1Masked = maskedOpen.find((x) => x.tableId === tableA1)
  assert.equal(a1Masked.amountMasked, true, '遮罩角色 open-list 应标记 amountMasked=true')
  assert.equal(a1Masked.amount, 0)
  assert.equal(a1Masked.payable, 0)
  assert.equal(a1Masked.unpaid, 0)
  assert.equal(a1Masked.topupMasked, true)
  assert.equal(a1Masked.giftMasked, true)

  // within() 防越权 1：受限店助自身月度赠额 4000，企图创建月度赠额 9000 的岗位 -> 必拦！
  fail(await post(staffWeakAdmin, '/bar/staff/position-create', {
    name: '越级高额岗',
    canVoid: false, canGift: true, giftLimited: true, giftCap: 2000, discountFloor: 95,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    monthlyGiftCap: 9000,
    extPerms: { hideTableCardAmount: true, hideOrderAmount: true, hideTopupAmount: true, hideGiftAmount: true, workbenchModules: ['orders'] },
  }), '越级提高月度赠额应拦截')

  // within() 防越权 2：受限店助自身被遮罩 hideTableCardAmount=true，企图建不遮罩的岗位 -> 必拦！
  fail(await post(staffWeakAdmin, '/bar/staff/position-create', {
    name: '越级脱罩岗',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    monthlyGiftCap: 2000,
    extPerms: { hideTableCardAmount: false, hideOrderAmount: true, hideTopupAmount: true, hideGiftAmount: true, workbenchModules: ['orders'] },
  }), '越级关闭金额遮罩应拦截')

  // within() 防越权 3：受限店助企图给下属开自己没有的 workbenchModules ('shop_set') -> 必拦！
  fail(await post(staffWeakAdmin, '/bar/staff/position-create', {
    name: '越级模块岗',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    monthlyGiftCap: 2000,
    extPerms: { hideTableCardAmount: true, hideOrderAmount: true, hideTopupAmount: true, hideGiftAmount: true, workbenchModules: ['shop_set'] },
  }), '越级授予工作台模块应拦截')

  // 合法子集岗位应创建成功
  const okSubPos = ok(await post(staffWeakAdmin, '/bar/staff/position-create', {
    name: '合规见习生',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: false,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    monthlyGiftCap: 1000,
    extPerms: { hideTableCardAmount: true, hideOrderAmount: true, hideTopupAmount: true, hideGiftAmount: true, workbenchModules: ['orders'] },
  }), '受限店助建合规子集岗位应成功')
  assert.ok(okSubPos > 0)
})

test('5) 部门数据范围（viewDeptIds）过滤 + 员工敏感操作日志检索 + 多租户严格隔离', async () => {
  // 给 staffWeakAdmin 配置只看「后厨部」数据范围，并赋予 canViewAllWine + canSeeSales 以便测部门范围收窄
  ok(await post(A, '/bar/staff/position-update', {
    id: posWeakAdmin,
    name: '受限店助',
    canVoid: false, canGift: true, giftLimited: true, giftCap: 3000, discountFloor: 90,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: true, canSeeBooks: false, canPromo: false, canAdmin: true,
    monthlyGiftCap: 4000,
    monthlyCapProvided: true,
    extPerms: {
      hideTableCardAmount: true, hideOrderAmount: true, hideTopupAmount: true, hideGiftAmount: true,
      workbenchModules: ['orders', 'staff_mgr', 'role_mgr', 'rpt_mkt'],
    },
  }), '给店助开看业绩与看存酒')

  ok(await post(A, '/bar/staff/update-v2', {
    userId: staffWeakAdmin.userId,
    nickname: '店助小赵',
    mobile: '13899887766',
    positionId: posWeakAdmin,
    deptId: deptSalesId,
    viewDeptIdsProvided: true,
    viewDeptIds: [deptKitchenId], // 仅能看后厨部！看不到营销部的小王
  }), '设置店助可看部门为后厨部')

  // 结清 A1（业绩归营销部 staffWaiter）
  const openA1 = (ok(await get(A, '/bar/order/open-list'), '查开台')).find((x) => x.tableId === tableA1)
  const payQ = ok(await get(A, '/bar/pay/info', { orderId: openA1.id }), '查A1结账')
  if (payQ.remaining > 0) {
    ok(await post(A, '/bar/pay/pay', { orderId: openA1.id, method: 3, amount: payQ.remaining, requestId: rid() }), '结清A1')
  }
  await post(A, '/bar/order/clear', { orderId: openA1.id })

  // 确认 closed-list 上遮罩角色也脱敏
  const closedMasked = ok(await get(staffWeakAdmin, '/bar/order/closed-list', { range: 'today' }), '遮罩角色查已结单')
  assert.ok(closedMasked.length >= 1)
  assert.equal(closedMasked[0].amountMasked, true)
  assert.equal(closedMasked[0].payAmount, 0)
  assert.equal(closedMasked[0].amount, 0)

  // 查团队业绩排行：店主能看到营销小王，受限店助因 viewDeptIds=[后厨部] 看不到营销小王
  const rankOwner = ok(await get(A, '/bar/work/team-rank', { range: 'today' }), '店主查团队排行')
  const rankScoped = ok(await get(staffWeakAdmin, '/bar/work/team-rank', { range: 'today' }), '限部门店助查团队排行')
  assert.ok((rankOwner.staff || []).some((x) => x.userId === staffWaiter.userId), '店主排行应包含营销小王')
  assert.equal((rankScoped.staff || []).some((x) => x.userId === staffWaiter.userId), false, '仅看后厨部的店助不应看到营销部小王的业绩')

  // 等待异步操作日志落库（AFTER_COMMIT 毫秒级，等 250ms 稳妥）
  await new Promise((r) => setTimeout(r, 250))
  const logs = ok(await get(A, '/bar/staff/op-log', { pageNo: 1, pageSize: 50 }), '查敏感操作日志')
  assert.ok(logs.total >= 2, `应至少记录开台/赠送/权限变更等敏感操作日志，实得 ${logs.total}`)
  assert.ok(logs.list.some((x) => x.actionType === 'GIFT' || x.actionType === 'PERM' || x.actionType === 'OPEN'))

  // 多租户严格隔离：B 店看不到 A 店部门、看不到 A 店日志、无法改删 A 店部门
  const bDepts = ok(await get(B, '/bar/dept/tree'), 'B查部门树')
  assert.equal(bDepts.some((d) => d.id === deptSalesId), false, 'B店不应看到A店部门')
  fail(await post(B, '/bar/dept/update', { id: deptSalesId, name: '跨店篡改' }), 'B店改A店部门应拦截')
  fail(await post(B, '/bar/dept/delete', { id: deptSalesId }), 'B店删A店部门应拦截')
  const bLogs = ok(await get(B, '/bar/staff/op-log', { pageNo: 1, pageSize: 20 }), 'B查操作日志')
  assert.equal(bLogs.list.some((x) => x.operatorId === staffWaiter.userId), false, 'B店不应看到A店操作日志')
})

test('6) Helium 红队回归：P0-1 存白名单不抹零月赠额、P0-2 viewDeptIds 禁提权、P0-3/P1-7 /get 遮罩+hasUnpaid、P1-4 op-log 禁偷窥店主', async () => {
  // P0-1：调用 /position-gift-products 后 posWaiter 的 monthlyGiftCap 必须保留 8000，绝不能被抹成 null！
  ok(await post(A, '/bar/staff/position-gift-products', { id: posWaiter, productIds: [prod1] }), '保存职位赠品白名单')
  const posList = ok(await get(A, '/bar/staff/position-list'), '重查职位列表')
  const pw = posList.find((x) => x.id === posWaiter)
  assert.equal(pw.monthlyGiftCap, 8000, 'P0-1 回归：保存白名单绝不可清空职位 monthlyGiftCap')

  // P0-2：staffWeakAdmin 自身 viewDeptIds=[deptKitchenId]，企图建全店视角([])或营销部视角账号 -> 必拦！
  const sfx = Date.now().toString().slice(-5)
  fail(await post(staffWeakAdmin, '/bar/staff/create-v2', {
    nickname: '越权全店号', mobile: '139' + sfx + '901', positionId: posWaiter, deptId: deptKitchenId, viewDeptIds: [],
  }), 'P0-2 受限店助不得授出全店 viewDeptIds=[]')
  fail(await post(staffWeakAdmin, '/bar/staff/create-v2', {
    nickname: '越权跨部号', mobile: '139' + sfx + '902', positionId: posWaiter, deptId: deptKitchenId, viewDeptIds: [deptSalesId],
  }), 'P0-2 受限店助不得授出超出自己部门的 viewDeptIds')

  // P0-3 + P1-7：在 A2 开台点酒，受限遮罩角色查 /open-list 与 /get，金额全归 0 且 amountMasked=true，但 hasUnpaid=true 不丢单！
  const oid2 = ok(await post(A, '/bar/order/open', { tableId: tableA2, guests: 2 }), '开台A2')
  ok(await post(A, '/bar/order/place', { orderId: oid2, requestId: rid(), items: [{ productId: prod1, quantity: 2 }] }), 'A2下单')
  const maskedOpen2 = ok(await get(staffWeakAdmin, '/bar/order/open-list'), '遮罩角色查open-list')
  const a2Open = maskedOpen2.find((x) => x.id === oid2)
  assert.equal(a2Open.amountMasked, true)
  assert.equal(a2Open.amount, 0)
  assert.equal(a2Open.paid, 0)
  assert.equal(a2Open.hasUnpaid, true, 'P1-7 遮罩状态下 hasUnpaid 必须保持 true')

  const maskedGet2 = ok(await get(staffWeakAdmin, '/bar/order/get', { id: oid2 }), '遮罩角色查/get')
  assert.equal(maskedGet2.amountMasked, true)
  assert.equal(maskedGet2.amount, 0)
  assert.equal(maskedGet2.payable, 0)
  assert.equal(maskedGet2.batches[0].amount, 0)
  assert.equal(maskedGet2.batches[0].items[0].unitPrice, 0)
  assert.equal(maskedGet2.batches[0].items[0].origUnitPrice, 0, 'L3 P2-1 ItemRespVO.origUnitPrice 必须归零')
  assert.equal(maskedGet2.hasUnpaid, true)

  // L3 P1-4 & rc3 P1-1：GET /bar/pay/info 遮罩时固化 hasNormalDue/hasSetDue/hasOverDeposit 布尔位，且支持 payFull=true 亮码收款不泄明文金额
  const maskedPay = ok(await get(staffWeakAdmin, '/bar/pay/info', { orderId: oid2 }), '遮罩角色查/pay/info')
  assert.equal(maskedPay.amountMasked, true, 'L3 P1-4 /pay/info 必须打标 amountMasked=true')
  assert.equal(maskedPay.total, 0)
  assert.equal(maskedPay.payable, 0)
  assert.equal(maskedPay.remaining, 0)
  assert.equal(maskedPay.normalDue, 0)
  assert.equal(maskedPay.hasNormalDue, true, 'L3 rc3 P1-1 遮罩态 hasNormalDue 必须为 true，保证亮码可用')
  assert.equal(maskedPay.hasSetDue, false)
  assert.equal(maskedPay.hasOverDeposit, false)
  assert.equal(a2Open.hasPaid, false, 'L3 rc3 P1-2 未付单 hasPaid 应为 false')
  // 遮罩员工用 payFull=true 发起微信亮码收款（客户端传 amount=0，后端锁内按实欠建单，且同 rid 幂等）
  const qrPayRid = rid()
  const pid1 = ok(await post(staffWeakAdmin, '/bar/pay/pay', { orderId: oid2, method: 1, amount: 0, payFull: true, requestId: qrPayRid }), '遮罩员工 payFull 亮码')
  const pid2 = ok(await post(staffWeakAdmin, '/bar/pay/pay', { orderId: oid2, method: 1, amount: 0, payFull: true, requestId: qrPayRid }), '遮罩员工 payFull 同rid幂等')
  assert.equal(pid2, pid1)
  ok(await post(staffWeakAdmin, '/bar/pay/fake-confirm', { id: pid1, method: 1 }), '模拟到账结清')
  const maskedOpenAfter = ok(await get(staffWeakAdmin, '/bar/order/open-list'), '付清后遮罩角色查open-list')
  const a2After = maskedOpenAfter.find((x) => x.id === oid2)
  assert.equal(a2After.hasPaid, true, 'L3 rc3 P1-2 已付单遮罩态 hasPaid 必须为 true')
  assert.equal(a2After.paid, 0, 'L3 rc3 P1-2 已付单遮罩态 paid 仍为 0 防泄金额')

  // L3 P1-6：staffWeakAdmin 自身 viewDeptIds=[deptKitchenId]，企图将新建员工划入 deptSalesId（子树之外）-> 必拦！
  fail(await post(staffWeakAdmin, '/bar/staff/create-v2', {
    nickname: '越权归属部号', mobile: '139' + sfx + '903', positionId: posWaiter, deptId: deptSalesId, viewDeptIds: [deptKitchenId],
  }), 'L3 P1-6 受限主管不得将员工划入可见范围以外部门')

  // P1-4：非店主省略 operatorId 查 /op-log 绝不能看到店主操作日志
  const weakLogs = ok(await get(staffWeakAdmin, '/bar/staff/op-log', { pageNo: 1, pageSize: 50 }), '非店主省略operatorId查日志')
  assert.equal((weakLogs.list || []).some((x) => x.operatorId === A.userId), false, 'P1-4 非店主绝不能偷窥店主操作日志')
})
