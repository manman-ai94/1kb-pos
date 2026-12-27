// v1.3.0 Slice 6A · 云打印机中心（#13 a~e）E2E 测试
// 覆盖：
//   1) 厂商列表 + CRUD + 参数校验（非法厂商/空场景/纸宽/份数/重名/同厂重SN）+ 秘钥脱敏 + 注册与测试出票 + 停用拦截
//   2) 下单 & 退品：按 bar_product.output_dept_id 精准分单路由 + 传菜单汇总 + 幂等防重打 + 删出品部门自动清理悬空引用
//   3) 收银台单全场景：手动赠酒 / 核销系统券(不误打赠酒单) / 结账单 / 普通日结单 / 盲盘交班单(绝不泄漏应有现金与差额)
//   4) 存取酒单全场景：存酒凭条 & 取酒单（手机号脱敏）
//   5) 失败任务记录 + CAS 原子重试恢复（已成功任务禁止重复重试）
//   6) 权限拦截（非后台管理岗）+ 双店租户硬隔离（跨店读/改/删/重试/跨店出品部门绑定全拦截）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, barLogin, activateSession, setModules, rid } from './lib.mjs'

const PRINTER_NOT_EXISTS = 1100059040
const PRINTER_NAME_DUPLICATE = 1100059041
const PRINTER_SN_DUPLICATE = 1100059042
const PRINTER_VENDOR_INVALID = 1100059043
const PRINTER_DISABLED = 1100059045
const PRINTER_JOB_NOT_EXISTS = 1100059046
const PRINTER_JOB_NOT_RETRYABLE = 1100059047
const OUTPUT_DEPT_NOT_EXISTS = 1100059001
const PERM_DENIED = 1100007000

const CASH = 3
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, code, what) => {
  if (code != null) assert.equal(r.code, code, `${what}期望错误码 ${code}，实得 ${r.code} ${r.msg}`)
  else assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`)
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

async function waitForJobs(who, query, predicate, { timeoutMs = 4500, intervalMs = 120 } = {}) {
  const deadline = Date.now() + timeoutMs
  let last = []
  while (Date.now() < deadline) {
    const res = ok(await get(who, '/bar/printer/jobs', { pageNo: 1, pageSize: 100, ...query }), '查询打印任务')
    last = res.list || []
    if (predicate(last)) return last
    await new Promise((r) => setTimeout(r, intervalMs))
  }
  return last
}

let ctx, A, B
let noAdminStaff, adminNoPrinterStaff
let areaA, table1, table2, table3
let catA, pBarDrink, pKitchenSnack, pUnboundBeer
let outDeptBar, outDeptKitchen
let printerBar, printerKitchen, printerRunner, printerCashier, printerWine, printerFailOnce

before(async () => {
  ctx = await createShops(['A', 'B'], 'Slice6A云打印测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'member'], true)
  await setModules(ctx.root, B, ['wine', 'member'], true)

  // 准备桌台
  areaA = ok(await post(A, '/bar/area/create', { name: '卡座区' }), '建区')
  const tIds = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'P', start: 1, count: 3, seats: 4 }), '建桌P1~P3')
  table1 = tIds[0]
  table2 = tIds[1]
  table3 = tIds[2]

  // 准备分类与 3 款商品（吧台出品、厨房出品、未绑出品部门）
  catA = ok(await post(A, '/bar/category/create', { name: '测试分类' }), '建分类')
  pBarDrink = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '烟熏尼格罗尼', price: 8800 }), '建吧台酒')
  pKitchenSnack = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '黑松露薯条', price: 4800 }), '建厨房小吃')
  pUnboundBeer = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '科罗娜整支', price: 3800 }), '建未绑出品商品')

  // 准备 2 个出品部门并绑定对应商品
  outDeptBar = ok(await post(A, '/bar/output-dept/create', { name: '吧台出品口', sort: 1 }), '建吧台出品部门')
  outDeptKitchen = ok(await post(A, '/bar/output-dept/create', { name: '后厨出品口', sort: 2 }), '建后厨出品部门')
  ok(await post(A, '/bar/output-dept/bind-products', { id: outDeptBar, productIds: [pBarDrink], replace: true }), '绑吧台酒')
  ok(await post(A, '/bar/output-dept/bind-products', { id: outDeptKitchen, productIds: [pKitchenSnack], replace: true }), '绑厨房小吃')

  // 准备无后台管理权的普通服务员
  const posWaiter = ok(await post(A, '/bar/staff/position-create', {
    name: '普通服务员',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: false, canAuditWine: false, canViewAllWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建服务员职位')
  const stRes = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '小李',
    mobile: '139' + String(Date.now()).slice(-8),
    positionId: posWaiter,
  }), '建普通员工')
  const loginRes = await activateSession(await barLogin(stRes.username || stRes.mobile, stRes.initPassword, A.tenantId), stRes.initPassword)
  noAdminStaff = { token: loginRes.token, tenantId: A.tenantId, userId: loginRes.userId }

  // 准备有 canAdmin 但 workbenchModules 白名单未授予 printer 的受限管理岗（回归 Carbon P0-2 / Helium P1-1）
  const posAdminNoPrinter = ok(await post(A, '/bar/staff/position-create', {
    name: '受限商品管理岗',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: false, canAuditWine: false, canViewAllWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: true,
    extPerms: { workbenchModules: ['goods', 'category'] },
  }), '建无打印白名单管理岗')
  const stRes2 = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '管商品不碰打印',
    mobile: '137' + String(Date.now()).slice(-8),
    positionId: posAdminNoPrinter,
  }), '建受限管理员工')
  const loginRes2 = await activateSession(await barLogin(stRes2.username || stRes2.mobile, stRes2.initPassword, A.tenantId), stRes2.initPassword)
  adminNoPrinterStaff = { token: loginRes2.token, tenantId: A.tenantId, userId: loginRes2.userId }
})

after(async () => {
  if (ctx?.cleanup) await ctx.cleanup()
  else if (ctx?.deleteAll) await ctx.deleteAll()
})

test('1) 云打印机配置 CRUD、校验、秘钥脱敏、3家厂商注册与测试出票', async () => {
  const vendors = ok(await get(A, '/bar/printer/vendors'), '查厂商')
  const codes = vendors.map((v) => v.code).sort()
  assert.deepEqual(codes, ['gpcloud', 'hprt', 'xpyun'], '应支持 3 家云厂商')

  // 参数校验拦截
  fail(await post(A, '/bar/printer/create', {
    name: '非法厂商机', vendor: 'unknown_vendor', sn: 'SN001', paperWidth: 80, copies: 1, sceneOutput: true,
  }), PRINTER_VENDOR_INVALID, '非法厂商应拦')
  fail(await post(A, '/bar/printer/create', {
    name: '未选功能机', vendor: 'xpyun', sn: 'SN002', paperWidth: 80, copies: 1,
    sceneOutput: false, sceneRunner: false, sceneCashier: false, sceneWine: false,
  }), null, '未勾选单据功能应拦')
  fail(await post(A, '/bar/printer/create', {
    name: '错误纸宽机', vendor: 'xpyun', sn: 'SN003', paperWidth: 70, copies: 1, sceneOutput: true,
  }), null, '非 58/80mm 纸宽应拦')
  fail(await post(A, '/bar/printer/create', {
    name: '非法SN网址机', vendor: 'xpyun', sn: 'https://pos.1kb2027.com/t', paperWidth: 80, copies: 1, sceneOutput: true,
  }), null, '含协议/斜杠的非法 SN 应被后端拦截')

  // 分别绑定 3 家云厂商打印机（58mm / 80mm）
  printerBar = ok(await post(A, '/bar/printer/create', {
    name: '吧台出品机',
    vendor: 'xpyun',
    sn: 'XP-BAR-001',
    secretKey: 'SUPER_SECRET_9988',
    paperWidth: 80,
    copies: 2,
    sceneOutput: true,
    sceneRunner: false,
    sceneCashier: false,
    sceneWine: false,
    outputDeptIds: [outDeptBar],
  }), '创建芯烨云吧台出品机')

  printerKitchen = ok(await post(A, '/bar/printer/create', {
    name: '后厨出品机',
    vendor: 'hprt',
    sn: 'HP-KIT-001',
    secretKey: 'HPRTKEY7766',
    paperWidth: 58,
    copies: 1,
    sceneOutput: true,
    outputDeptIds: [outDeptKitchen],
  }), '创建汉印后厨出品机')

  printerRunner = ok(await post(A, '/bar/printer/create', {
    name: '传菜汇总机',
    vendor: 'gpcloud',
    sn: 'GP-RUN-001',
    secretKey: 'GPKEY5544',
    paperWidth: 80,
    copies: 1,
    sceneRunner: true,
  }), '创建佳博云传菜机')

  // 重名 & 同厂重 SN 拦截
  fail(await post(A, '/bar/printer/create', {
    name: '吧台出品机', vendor: 'hprt', sn: 'HP-DUP-NAME', paperWidth: 80, copies: 1, sceneRunner: true,
  }), PRINTER_NAME_DUPLICATE, '重名应拦')
  fail(await post(A, '/bar/printer/create', {
    name: '吧台二号机', vendor: 'xpyun', sn: 'XP-BAR-001', paperWidth: 80, copies: 1, sceneRunner: true,
  }), PRINTER_SN_DUPLICATE, '同厂商同 SN 应拦')

  // 秘钥脱敏检查
  const list = ok(await get(A, '/bar/printer/list'), '查打印机列表')
  const pBar = list.find((x) => x.id === printerBar)
  assert.ok(pBar, '应查到吧台机')
  assert.equal(pBar.hasSecretKey, true)
  assert.ok(!pBar.secretKeyMask.includes('SUPER_SECRET_9988'), '响应绝不能返回明文秘钥')
  assert.deepEqual(pBar.outputDeptIds, [outDeptBar])
  assert.deepEqual(pBar.outputDeptNames, ['吧台出品口'])

  // 注册云打印机 + 测试出票（沙盒模式返回排版小票文本）
  const regRes = ok(await post(A, '/bar/printer/register', { id: printerBar }), '注册芯烨云打印机')
  assert.equal(regRes.ok, true)
  assert.equal(regRes.registered, true)
  const testRes = ok(await post(A, '/bar/printer/test-print', { id: printerBar }), '测试出票')
  assert.equal(testRes.ok, true)
  assert.ok(testRes.renderedText && testRes.renderedText.includes('云打印测试单'), '应返回格式化测试小票文本')

  // 编辑不传 secretKey 保留原秘钥且不重置 registered
  ok(await post(A, '/bar/printer/update', {
    id: printerBar,
    name: '吧台出品机',
    vendor: 'xpyun',
    sn: 'XP-BAR-001',
    paperWidth: 80,
    copies: 1,
    sceneOutput: true,
    outputDeptIds: [outDeptBar],
  }), '仅改份数保留秘钥')
  const afterUpd = ok(await get(A, '/bar/printer/list'), '查更新后').find((x) => x.id === printerBar)
  assert.equal(afterUpd.registered, true, '未改硬件 SN/秘钥应保持已注册')
  assert.equal(afterUpd.hasSecretKey, true, '留空不应清空原秘钥')

  // 停用后测试出票应拦截，再重新启用
  ok(await post(A, '/bar/printer/toggle', { id: printerBar, enabled: false }), '停用吧台机')
  fail(await post(A, '/bar/printer/test-print', { id: printerBar }), PRINTER_DISABLED, '停用机禁测打')
  ok(await post(A, '/bar/printer/toggle', { id: printerBar, enabled: true }), '重新启用吧台机')
})

test('2) 下单与退品按 output_dept_id 分单路由 + 传菜单汇总 + 幂等防重打 + 删出品部门联动清理', async () => {
  const orderId = ok(await post(A, '/bar/order/open', { tableId: table1, guests: 3 }), '开台P1')
  const placeRid = rid()
  const batchId = ok(await post(A, '/bar/order/place', {
    orderId,
    remark: '少冰快出',
    requestId: placeRid,
    items: [
      { productId: pBarDrink, quantity: 2 },
      { productId: pKitchenSnack, quantity: 1 },
      { productId: pUnboundBeer, quantity: 1 },
    ],
  }), '下单 3 款跨出品部门商品')

  // 等待异步线程池写完 3 张任务（吧台出品 + 后厨出品 + 传菜汇总）
  const placeJobs = await waitForJobs(A, {}, (rows) =>
    rows.filter((j) => j.bizId === batchId).length >= 3,
  )
  const batchJobs = placeJobs.filter((j) => j.bizId === batchId)
  assert.equal(batchJobs.length, 3, `同一批次应精确生成 3 张单（吧台/后厨/传菜），实得 ${batchJobs.length}`)

  const barJob = batchJobs.find((j) => j.printerId === printerBar && j.bizType === 'output_place')
  const kitJob = batchJobs.find((j) => j.printerId === printerKitchen && j.bizType === 'output_place')
  const runJob = batchJobs.find((j) => j.printerId === printerRunner && j.bizType === 'runner_place')
  assert.ok(barJob && barJob.status === 1, '吧台机应成功收到出品单')
  assert.ok(kitJob && kitJob.status === 1, '后厨机应成功收到出品单')
  assert.ok(runJob && runJob.status === 1, '传菜机应成功收到传菜单')

  assert.ok(barJob.renderedText.includes('烟熏尼格罗尼'), '吧台出品单应含吧台酒')
  assert.ok(!barJob.renderedText.includes('黑松露薯条'), '吧台出品单绝不能含后厨小吃')
  assert.ok(!barJob.renderedText.includes('科罗娜整支'), '绑定了特定部门的出品机绝不能含未绑商品')

  assert.ok(kitJob.renderedText.includes('黑松露薯条'), '后厨出品单应含后厨小吃')
  assert.ok(!kitJob.renderedText.includes('烟熏尼格罗尼'), '后厨出品单绝不能含吧台酒')

  assert.ok(runJob.renderedText.includes('烟熏尼格罗尼') && runJob.renderedText.includes('黑松露薯条') && runJob.renderedText.includes('科罗娜整支'),
    '传菜单应汇总全部 3 款商品')

  // 相同 requestId 重放下单（幂等防重打）
  const replayBatchId = ok(await post(A, '/bar/order/place', {
    orderId,
    remark: '少冰快出',
    requestId: placeRid,
    items: [
      { productId: pBarDrink, quantity: 2 },
      { productId: pKitchenSnack, quantity: 1 },
      { productId: pUnboundBeer, quantity: 1 },
    ],
  }), '幂等重放下单')
  assert.equal(replayBatchId, batchId)
  await new Promise((r) => setTimeout(r, 300))
  const afterReplay = (ok(await get(A, '/bar/printer/jobs', { pageNo: 1, pageSize: 100 }), '复查任务').list || [])
    .filter((j) => j.bizId === batchId)
  assert.equal(afterReplay.length, 3, '幂等重放下单绝不能重复出票')

  // 退品 1 杯吧台酒 → 仅吧台机出退品出品单 + 传菜机出传菜退单，后厨机不打
  const detail = ok(await get(A, '/bar/order/get', { id: orderId }), '查单明细')
  const barItem = detail.batches.flatMap((b) => b.items).find((it) => it.productId === pBarDrink)
  assert.ok(barItem, '应找到吧台酒明细行')
  ok(await post(A, '/bar/order/void-item', { itemId: barItem.id, quantity: 1, reason: '客人换口味', requestId: rid() }), '退吧台酒1杯')

  const voidJobs = await waitForJobs(A, {}, (rows) =>
    rows.some((j) => j.bizType === 'output_void' && j.printerId === printerBar)
    && rows.some((j) => j.bizType === 'runner_void' && j.printerId === printerRunner),
  )
  const barVoid = voidJobs.find((j) => j.bizType === 'output_void' && j.printerId === printerBar)
  const kitVoid = voidJobs.find((j) => j.bizType === 'output_void' && j.printerId === printerKitchen)
  const runVoid = voidJobs.find((j) => j.bizType === 'runner_void' && j.printerId === printerRunner)
  assert.ok(barVoid && barVoid.renderedText.includes('[退] 烟熏尼格罗尼'), '吧台机应收到退品出品单')
  assert.equal(kitVoid, undefined, '退吧台酒不应打到后厨出品机')
  assert.ok(runVoid && runVoid.renderedText.includes('[退] 烟熏尼格罗尼'), '传菜机应收到传菜退单')

  // 删后厨出品部门 → 后厨打印机自动清理悬空部门 ID 并自动关闭出品单+停用，绝不升级为全量总出品兜底机（回归 Helium P1-2）
  ok(await post(A, '/bar/output-dept/delete', { id: outDeptKitchen }), '删除后厨出品部门')
  const kitAfterDel = ok(await get(A, '/bar/printer/list'), '查打印机').find((x) => x.id === printerKitchen)
  assert.deepEqual(kitAfterDel.outputDeptIds, [], '删除出品部门应同步清理打印机残留部门 ID')
  assert.equal(kitAfterDel.sceneOutput, false, '原限定部门清空后应自动关闭 sceneOutput 防串单')
  assert.equal(kitAfterDel.enabled, false, '无其他场景的打印机应同步自动停用')
  assert.equal(kitAfterDel.lastStatus, 'offline', '应标记 offline 状态提示重新配置')
})

test('3) 收银台单全场景（手动赠酒 / 核销系统券不误打赠酒 / 结账单 / 普通日结 / 盲盘保密红线）', async () => {
  printerCashier = ok(await post(A, '/bar/printer/create', {
    name: '收银总台机',
    vendor: 'xpyun',
    sn: 'XP-CASH-001',
    secretKey: 'CASHKEY123',
    paperWidth: 80,
    copies: 1,
    sceneCashier: true,
  }), '创建收银台打印机')

  const orderId = ok(await post(A, '/bar/order/open', { tableId: table2, guests: 2 }), '开台P2')
  ok(await post(A, '/bar/order/place', {
    orderId,
    requestId: rid(),
    items: [
      { productId: pBarDrink, quantity: 2 },
      { productId: pUnboundBeer, quantity: 1 },
    ],
  }), 'P2下单')
  const detail = ok(await get(A, '/bar/order/get', { id: orderId }), '查P2明细')
  const beerItem = detail.batches.flatMap((b) => b.items).find((it) => it.productId === pUnboundBeer)

  // A) 手动赠酒 → 收银台出 cashier_gift
  ok(await post(A, '/bar/order/gift-item', { itemId: beerItem.id, quantity: 1, reason: '熟客招待', requestId: rid() }), '手动赠酒')
  const afterGift = await waitForJobs(A, { printerId: printerCashier }, (rows) =>
    rows.some((j) => j.bizType === 'cashier_gift'),
  )
  const giftJob = afterGift.find((j) => j.bizType === 'cashier_gift')
  assert.ok(giftJob && giftJob.renderedText.includes('熟客招待'), '手动赠酒应出收银赠酒单')

  // B) 发放并核销 1 张门店商品礼券 → 出 cashier_verify 且不新增 cashier_gift
  const giftCountBeforeCoupon = afterGift.filter((j) => j.bizType === 'cashier_gift').length
  const phone = '138' + String(Date.now()).slice(-8)
  const memberCardId = ok(await post(A, '/bar/member/create', { name: '礼券客人', phone }), '建会员')
  const tplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '免费特调券',
    couponType: 1,
    productId: pBarDrink,
    validMode: 2,
    validDays: 7,
    totalStock: 10,
    maxPerTable: 5,
  }), '建商品券模板')
  ok(await post(A, '/bar/member/coupon-issue', {
    cardId: memberCardId,
    items: [{ templateId: tplId, quantity: 1 }],
    requestId: rid(),
  }), '发商品券')
  const coupons = ok(await get(A, '/bar/member/coupons', { phone, onlyUnused: true }), '查未用商品券')
  assert.ok(coupons.length >= 1, '应拿到券码')
  const couponCode = coupons[0].code
  ok(await post(A, '/bar/order/groupon-scan-verify', { orderId, code: couponCode, requestId: rid() }), '核销商品券')

  const afterVerify = await waitForJobs(A, { printerId: printerCashier }, (rows) =>
    rows.some((j) => j.bizType === 'cashier_verify'),
  )
  const verifyJob = afterVerify.find((j) => j.bizType === 'cashier_verify')
  assert.ok(verifyJob && verifyJob.renderedText.includes('商品礼券核销'), '核销系统商品券应出收银验券单')
  assert.equal(afterVerify.filter((j) => j.bizType === 'cashier_gift').length, giftCountBeforeCoupon,
    '核销系统商品券绝不能误触发手动赠酒单')

  // C) 结账完成 → 出 cashier_settle
  const payInfo = ok(await get(A, '/bar/pay/info', { orderId }), '查账单')
  const due = payInfo.normalDue != null ? payInfo.normalDue : (payInfo.payable - payInfo.paid)
  ok(await post(A, '/bar/pay/pay', { orderId, method: CASH, amount: due, clearTable: true, requestId: rid() }), '现金结清')

  const afterSettle = await waitForJobs(A, { printerId: printerCashier }, (rows) =>
    rows.some((j) => j.bizType === 'cashier_settle' && j.bizId === orderId),
  )
  const settleJob = afterSettle.find((j) => j.bizType === 'cashier_settle' && j.bizId === orderId)
  assert.ok(settleJob && settleJob.renderedText.includes('收银台 · 结账单') && settleJob.renderedText.includes('现金'),
    '结账完成应出收银结账单并含收款渠道')

  // D) 普通交班日结 → 出完整日结交班单（含应有现金）
  const curShift1 = ok(await get(A, '/bar/shift/current'), '取当前班')
  ok(await post(A, '/bar/shift/close', { shiftId: curShift1.id, cashCounted: due }), '普通日结交班')
  const afterClose1 = await waitForJobs(A, { printerId: printerCashier }, (rows) =>
    rows.some((j) => j.bizType === 'cashier_shift' && j.bizId === curShift1.id),
  )
  const shiftJob1 = afterClose1.find((j) => j.bizType === 'cashier_shift' && j.bizId === curShift1.id)
  assert.ok(shiftJob1 && shiftJob1.renderedText.includes('应有现金') && shiftJob1.renderedText.includes('现金差额'),
    '普通日结应打印完整现金账')

  // E) 盲盘交班 → 出盲盘交班单，绝不泄漏应有现金与现金差额
  const shift2Id = ok(await post(A, '/bar/shift/open', { floatAmount: 20000 }), '开新班做盲盘测试')
  ok(await post(A, '/bar/shift/blind-close', { shiftId: shift2Id, cashCounted: 19500 }), '盲盘交班')
  const afterClose2 = await waitForJobs(A, { printerId: printerCashier }, (rows) =>
    rows.some((j) => j.bizType === 'cashier_shift' && j.bizId === shift2Id),
  )
  const shiftJob2 = afterClose2.find((j) => j.bizType === 'cashier_shift' && j.bizId === shift2Id)
  assert.ok(shiftJob2 && shiftJob2.renderedText.includes('盲盘交班单') && shiftJob2.renderedText.includes('实点现金'),
    '盲盘交班应打印盲盘交班单')
  assert.ok(!shiftJob2.renderedText.includes('应有现金') && !shiftJob2.renderedText.includes('现金差额'),
    '盲盘交班小票严禁泄漏应有现金与现金差额')
})

test('4) 存取酒单全场景（存酒凭条 & 取酒单，手机号脱敏）', async () => {
  printerWine = ok(await post(A, '/bar/printer/create', {
    name: '存酒房专用机',
    vendor: 'hprt',
    sn: 'HP-WINE-001',
    secretKey: 'WINEKEY123',
    paperWidth: 58,
    copies: 1,
    sceneWine: true,
  }), '创建存取酒打印机')

  const guestPhone = '13612345678'
  const wineIds = ok(await post(A, '/bar/wine/store', {
    productId: pBarDrink,
    customerName: '林先生',
    customerPhone: guestPhone,
    remain: 100,
    count: 1,
    days: 30,
    requestId: rid(),
  }), '存酒')
  assert.ok(wineIds && wineIds.length === 1)

  const afterStore = await waitForJobs(A, { printerId: printerWine }, (rows) =>
    rows.some((j) => j.bizType === 'wine_store' && j.bizId === wineIds[0]),
  )
  const storeJob = afterStore.find((j) => j.bizType === 'wine_store' && j.bizId === wineIds[0])
  assert.ok(storeJob && storeJob.renderedText.includes('存酒凭条') && storeJob.renderedText.includes('136****5678'),
    '存酒应打印存酒凭条且手机号脱敏')
  assert.ok(!storeJob.renderedText.includes(guestPhone), '存酒凭条不得暴露明文 11 位手机号')

  ok(await post(A, '/bar/wine/take', {
    id: wineIds[0],
    customerPhone: guestPhone,
    remainAfter: 0,
    requestId: rid(),
  }), '取酒')

  const afterTake = await waitForJobs(A, { printerId: printerWine }, (rows) =>
    rows.some((j) => j.bizType === 'wine_take' && j.bizId === wineIds[0]),
  )
  const takeJob = afterTake.find((j) => j.bizType === 'wine_take' && j.bizId === wineIds[0])
  assert.ok(takeJob && takeJob.renderedText.includes('取酒单') && takeJob.renderedText.includes('136****5678'),
    '取酒应打印取酒单且手机号脱敏')
  assert.ok(!takeJob.renderedText.includes(guestPhone), '取酒单不得暴露明文 11 位手机号')
})

test('5) 失败任务记录与 CAS 原子重试恢复（已成功任务禁重打）', async () => {
  printerFailOnce = ok(await post(A, '/bar/printer/create', {
    name: '网络抖动测试机',
    vendor: 'xpyun',
    sn: 'MOCKFAIL_ONCE_NET01',
    secretKey: 'TESTKEY',
    paperWidth: 80,
    copies: 1,
    sceneCashier: true,
  }), '创建模拟首次失败打印机')

  const firstTry = ok(await post(A, '/bar/printer/test-print', { id: printerFailOnce }), '首次测试出票')
  assert.equal(firstTry.ok, false, '首次模拟网络抖动应失败')
  assert.ok(firstTry.jobId > 0, '失败也应落库 bar_print_job')

  const failedPage = ok(await get(A, '/bar/printer/jobs', { printerId: printerFailOnce, status: 2 }), '查失败任务')
  const fJob = failedPage.list.find((j) => j.id === firstTry.jobId)
  assert.ok(fJob && fJob.status === 2 && fJob.canRetry === true, '失败任务应可重试')

  const retryRes = ok(await post(A, '/bar/printer/job/retry', { id: firstTry.jobId }), '重试失败任务')
  assert.equal(retryRes.ok, true, '第 2 次重试应恢复成功')

  const okPage = ok(await get(A, '/bar/printer/jobs', { printerId: printerFailOnce, status: 1 }), '查已恢复任务')
  const sJob = okPage.list.find((j) => j.id === firstTry.jobId)
  assert.ok(sJob && sJob.status === 1 && sJob.retryCount === 1 && sJob.canRetry === false, '重试成功后状态与次数应正确更新')

  // 已成功任务再次重试应被硬拦截防重打
  fail(await post(A, '/bar/printer/job/retry', { id: firstTry.jobId }), PRINTER_JOB_NOT_RETRYABLE, '已成功任务禁止重复重试')
})

test('6) 权限隔离与双店跨租户硬隔离', async () => {
  // 6) 无后台管理权的普通服务员 + 有 canAdmin 但缺 printer 白名单的管理岗全部拦截
  fail(await get(noAdminStaff, '/bar/printer/list'), null, '普通员工无权查打印机列表')
  fail(await post(noAdminStaff, '/bar/printer/create', {
    name: '越权机', vendor: 'xpyun', sn: 'SN-UNAUTH', paperWidth: 80, copies: 1, sceneCashier: true,
  }), null, '普通员工无权新增打印机')
  fail(await get(noAdminStaff, '/bar/printer/jobs'), null, '普通员工无权查打印记录')

  fail(await get(adminNoPrinterStaff, '/bar/printer/list'), PERM_DENIED, '缺 printer 白名单的管理岗不得查打印机列表')
  fail(await get(adminNoPrinterStaff, '/bar/printer/jobs'), PERM_DENIED, '缺 printer 白名单的管理岗不得窥探结账/日结小票')
  fail(await post(adminNoPrinterStaff, '/bar/printer/create', {
    name: '白名单越权机', vendor: 'xpyun', sn: 'SN-WB-DENY', paperWidth: 80, copies: 1, sceneCashier: true,
  }), PERM_DENIED, '缺 printer 白名单的管理岗不得新增打印机')

  // B 店完全看不到 A 店的打印机和打印任务
  const listB = ok(await get(B, '/bar/printer/list'), 'B店查打印机列表')
  assert.equal(listB.length, 0, 'B店不应看到A店打印机')
  const jobsB = ok(await get(B, '/bar/printer/jobs'), 'B店查打印任务')
  assert.equal(jobsB.list.length, 0, 'B店不应看到A店打印任务')

  // B 店企图操作 A 店打印机、任务或绑定 A 店出品部门全部拦截
  fail(await post(B, '/bar/printer/register', { id: printerBar }), PRINTER_NOT_EXISTS, 'B店不可注册A店打印机')
  fail(await post(B, '/bar/printer/test-print', { id: printerBar }), PRINTER_NOT_EXISTS, 'B店不可测试打印A店打印机')
  fail(await post(B, '/bar/printer/toggle', { id: printerBar, enabled: false }), PRINTER_NOT_EXISTS, 'B店不可停用A店打印机')
  fail(await post(B, '/bar/printer/delete', { id: printerBar }), PRINTER_NOT_EXISTS, 'B店不可删除A店打印机')
  fail(await post(B, '/bar/printer/create', {
    name: '跨店绑部门探测', vendor: 'xpyun', sn: 'SN-CROSS-B', paperWidth: 80, copies: 1,
    sceneOutput: true, outputDeptIds: [outDeptBar],
  }), OUTPUT_DEPT_NOT_EXISTS, 'B店不可绑定A店出品部门')

  const aJobs = ok(await get(A, '/bar/printer/jobs', { pageNo: 1, pageSize: 5 }), '取A店任务ID')
  if (aJobs.list.length > 0) {
    fail(await post(B, '/bar/printer/job/retry', { id: aJobs.list[0].id }), PRINTER_JOB_NOT_EXISTS, 'B店不可重试A店任务')
  }
})

test('7) L3红队回归：先付退品不误出品 + 等叫不早打/叫起出票 + 撤券重核不撞键 + 开台顺手取酒出票', async () => {
  const o3 = ok(await post(A, '/bar/order/open', { tableId: table3, guests: 2 }), '开台P3')

  // 7.1 先付挂起批次（prepay=true）下单 A(2) + B(1)，付款前取消 A(2)，再现金付清 B(1) → 绝不打出已取消的 A！（Carbon P0-1 / Helium P1-3）
  const prepayBatchId = ok(await post(A, '/bar/order/place', {
    orderId: o3,
    prepay: true,
    requestId: rid(),
    items: [
      { productId: pBarDrink, quantity: 2 },
      { productId: pUnboundBeer, quantity: 1 },
    ],
  }), '先付挂起下单')
  const o3Det = ok(await get(A, '/bar/order/get', { id: o3 }), '读P3')
  const prepayItems = o3Det.batches.find((b) => b.id === prepayBatchId).items
  const prepayBar = prepayItems.find((it) => it.productId === pBarDrink)
  assert.ok(prepayBar)
  ok(await post(A, '/bar/order/void-item', { itemId: prepayBar.id, quantity: 2, reason: '付款前不要了', requestId: rid() }), '付款前退掉吧台酒')

  // 付清剩余的科罗娜（3800 分）释放 prepayBatch
  const payInfo = ok(await get(A, '/bar/pay/info', { orderId: o3 }), '查P3账单')
  const due = payInfo.normalDue != null ? payInfo.normalDue : (payInfo.payable - payInfo.paid)
  assert.equal(due, 3800, '退掉吧台酒后仅应收科罗娜 38 元')
  ok(await post(A, '/bar/pay/pay', { orderId: o3, method: CASH, amount: due, clearTable: false, requestId: rid() }), '现金付清释放预付批次')

  const relJobs = await waitForJobs(A, { printerId: printerRunner }, (rows) =>
    rows.some((j) => j.bizType === 'runner_place' && j.bizId === prepayBatchId),
  )
  const relRunJob = relJobs.find((j) => j.bizType === 'runner_place' && j.bizId === prepayBatchId)
  assert.ok(relRunJob && relRunJob.renderedText.includes('科罗娜整支'), '释放传菜单应含实际付款商品')
  assert.ok(!relRunJob.renderedText.includes('烟熏尼格罗尼'), '先付释放绝不能打出付款前已取消的商品')
  const relBarJobs = (ok(await get(A, '/bar/printer/jobs', { printerId: printerBar, pageNo: 1, pageSize: 50 }), '查吧台机').list || [])
    .filter((j) => j.bizId === prepayBatchId)
  assert.equal(relBarJobs.length, 0, '已取消的吧台酒绝不能向吧台出品机发单')

  // 7.2 等叫（hold=true）下单不早打 → 叫起（fire-item）后再出出品单（Carbon P1-2）
  const o3New = ok(await post(A, '/bar/order/open', { tableId: table2, guests: 2 }), '开台P2测等叫')
  const holdBatchId = ok(await post(A, '/bar/order/place', {
    orderId: o3New,
    requestId: rid(),
    items: [{ productId: pBarDrink, quantity: 1, hold: true }],
  }), '等叫下单吧台酒')
  await new Promise((r) => setTimeout(r, 350))
  const holdEarly = (ok(await get(A, '/bar/printer/jobs', { printerId: printerBar, pageNo: 1, pageSize: 50 }), '查等叫是否早打').list || [])
    .filter((j) => j.bizId === holdBatchId)
  assert.equal(holdEarly.length, 0, '等叫(hold=true)商品下单时绝不能提前打出品单')

  const holdItem = ok(await get(A, '/bar/order/get', { id: o3New }), '读等叫单').batches.find((b) => b.id === holdBatchId).items[0]
  ok(await post(A, '/bar/order/item-fire', { id: holdItem.id }), '叫起出品')
  const firedJobs = await waitForJobs(A, { printerId: printerBar }, (rows) =>
    rows.some((j) => j.bizType === 'output_place' && j.bizId === holdItem.id),
  )
  assert.ok(firedJobs.some((j) => j.bizType === 'output_place' && j.bizId === holdItem.id && j.renderedText.includes('等叫已叫起')),
    '叫起后应立即向吧台机打出出品单')

  // 7.3 系统商品券核销 -> 退品恢复 -> 二次核销不撞幂等键（Helium P1-4）
  const ph2 = '135' + String(Date.now()).slice(-8)
  const card2 = ok(await post(A, '/bar/member/create', { name: '重核客人', phone: ph2 }), '建会员2')
  const tpl2 = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '重核特调券', couponType: 1, productId: pBarDrink, validMode: 2, validDays: 7, totalStock: 5, maxPerTable: 5,
  }), '建重核券模板')
  ok(await post(A, '/bar/member/coupon-issue', { cardId: card2, items: [{ templateId: tpl2, quantity: 1 }], requestId: rid() }), '发重核券')
  const code2 = ok(await get(A, '/bar/member/coupons', { phone: ph2, onlyUnused: true }), '查重核券')[0].code

  const verifyBefore = (ok(await get(A, '/bar/printer/jobs', { printerId: printerCashier, pageNo: 1, pageSize: 100 }), '核前任务').list || [])
    .filter((j) => j.bizType === 'cashier_verify').length
  ok(await post(A, '/bar/order/groupon-scan-verify', { orderId: o3New, code: code2, requestId: rid() }), '第1次核销')
  await waitForJobs(A, { printerId: printerCashier }, (rows) =>
    rows.filter((j) => j.bizType === 'cashier_verify').length >= verifyBefore + 1,
  )
  // 退掉该券核销出的商品行 -> 自动恢复券可用
  const o3Det2 = ok(await get(A, '/bar/order/get', { id: o3New }), '查券明细')
  const couponItem = o3Det2.batches.flatMap((b) => b.items).find((it) => it.id !== holdItem.id && it.productId === pBarDrink)
  assert.ok(couponItem, '应找到第1次核销商品行')
  ok(await post(A, '/bar/order/void-item', { itemId: couponItem.id, quantity: 1, part: 'gift', reason: '撤券重核测试', requestId: rid() }), '退券品恢复券')
  // 第 2 次核销同一张券
  ok(await post(A, '/bar/order/groupon-scan-verify', { orderId: o3New, code: code2, requestId: rid() }), '第2次核销')
  const afterSecondVerify = await waitForJobs(A, { printerId: printerCashier }, (rows) =>
    rows.filter((j) => j.bizType === 'cashier_verify').length >= verifyBefore + 2,
  )
  assert.ok(afterSecondVerify.filter((j) => j.bizType === 'cashier_verify').length >= verifyBefore + 2,
    '撤券恢复后第 2 次核销必须打出新验券单，不可撞旧幂等键吞单')

  // 7.4 开台顺手取酒（/bar/wine/use-at）触发存取酒单（Carbon P1-2）
  const wineIds2 = ok(await post(A, '/bar/wine/store', {
    productId: pBarDrink, customerName: '顺手取酒客', customerPhone: '13498765432',
    remain: 100, count: 1, days: 30, requestId: rid(),
  }), '再存1瓶测顺手取酒')
  const takeBefore = (ok(await get(A, '/bar/printer/jobs', { printerId: printerWine, pageNo: 1, pageSize: 100 }), '查取酒前').list || [])
    .filter((j) => j.bizType === 'wine_take').length
  ok(await post(A, '/bar/wine/use-at', { id: wineIds2[0], orderId: o3New }), '顺手取酒到P1桌')
  const afterUseAt = await waitForJobs(A, { printerId: printerWine }, (rows) =>
    rows.filter((j) => j.bizType === 'wine_take').length >= takeBefore + 1,
  )
  assert.ok(afterUseAt.some((j) => j.bizType === 'wine_take' && j.bizId === wineIds2[0] && j.renderedText.includes('开台顺手取酒')),
    '开台顺手取酒应向存取酒机出取酒单')
})
