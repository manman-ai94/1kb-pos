// v1.6.0 Slice 1 全量端到端 + 前端静态契约回归测试（#9/#10/#11/#13/#15/#20）
// 1) #9 ：/bar/shop/me 返回 6 位企业号 shopCode（与门店资料一致 + 跨租户隔离）+ MoreView 顶栏一键复制
// 2) #10：Bug 复现与根治——员工自主注册 → 老板/审批员拉取 apply/list 完整可见 + 跨租户隔离 + staff/index.vue .st-scroll/.st-list 与 loadAll 权限解耦
// 3) #11：订单抹零 / 整单折扣 / 多批次合付 / 前批代金券+后批折扣微信，batch.paidAmount 与 payDetails 精确分对账 + TableDetailSheet 右下角取 paidAmt
// 4) #13：自定义支付方式结账后原位改「其他自定义方式」与「现金」（含自定义+现金多笔全线下单逐笔改渠道）+ 交班实收与订单详情同步
// 5) #15：/bar/wine-recycle/products 带 categoryId/categoryName/categorySort 且严禁泄露成本字段 + 前端左分类右商品布局
// 6) #20：已开台桌台顶栏恢复「复台」按钮（不放「反结账」）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { BASE, call, createShops, addStaff, setModules, rid } from './lib.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const APP_SRC = path.resolve(__dirname, '../app/src')

const WX = 1, CASH = 3
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, p, body) => call('POST', p, { ...who, body })
const put = (who, p, body) => call('PUT', p, { ...who, body })
const get = (who, p, query) => call('GET', p, { ...who, query })

async function pubGet(p) {
  const res = await fetch(BASE + p)
  return res.json()
}
async function pubPost(p, body) {
  const res = await fetch(BASE + p, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  })
  return res.json()
}

let ctx, A, B
const tablesA = []
let catWhisky, catBeer, p10850, p5000, p10000

const nextTable = () => {
  const t = tablesA.shift()
  assert.ok(t, 'A 店测试桌台不够用')
  return t
}

async function openTable(who, tbl) {
  return ok(await post(who, '/bar/order/open', { tableId: tbl.id, guests: 2, requestId: rid('op') }), `开台 ${tbl.no}`)
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'v160Slice1')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'perf', 'promo'], true)
  await setModules(ctx.root, B, ['member'], true)
  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: 'v160s1测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 30,
  }), '调A店账号上限')

  const areaA = ok(await post(A, '/bar/area/create', { name: '大厅' }), 'A建区域')
  const idsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'S', start: 1, count: 20, seats: 4 }), 'A建桌台')
  const rowsA = ok(await get(A, '/bar/table/list'), 'A查桌台')
  for (const id of idsA) {
    const r = rowsA.find((x) => x.id === id)
    tablesA.push({ id, no: r.no || r.tableNo })
  }

  catWhisky = ok(await post(A, '/bar/category/create', { name: '烈酒威士忌', sort: 10 }), '建威士忌分类')
  catBeer = ok(await post(A, '/bar/category/create', { name: '精酿啤酒', sort: 20 }), '建啤酒分类')
  p10850 = ok(await post(A, '/bar/product/create', {
    categoryId: catWhisky, name: '黑方威士忌', price: 10850, unitName: '支', manageStock: true, recycleCommFen: 5000,
  }), '建108.50洋酒')
  p5000 = ok(await post(A, '/bar/product/create', {
    categoryId: catBeer, name: '百威精酿', price: 5000, unitName: '瓶', manageStock: true, recycleCommFen: 500,
  }), '建50啤酒')
  p10000 = ok(await post(A, '/bar/product/create', {
    categoryId: catWhisky, name: '麦卡伦12年', price: 10000, unitName: '支',
  }), '建100洋酒')

  ok(await post(A, '/bar/shop/auto-clear-save', { autoClearAfterPay: false }), '默认关闭自动清台')
})

after(async () => {
  await ctx?.cleanup()
})

test('1) 前端静态契约回归：#9/#10/#11/#13/#15/#20 关键界面与防退化校验', () => {
  // #10：Tab 3「员工审批」scroll-view 绝对不能因缺少 .st-scroll 样式而坍缩成 0px
  const staffVue = fs.readFileSync(path.join(APP_SRC, 'sub-manage/staff/index.vue'), 'utf8')
  assert.match(staffVue, /\.st-scroll\s*\{[^}]*flex:\s*1/s, '#10: staff/index.vue 必须定义 .st-scroll { flex: 1 }，防 Tab 3 员工审批列表高度坍缩为 0px')
  assert.match(staffVue, /\.st-list\s*\{[^}]*display:\s*flex/s, '#10: staff/index.vue 必须定义 .st-list 容器样式')
  assert.match(staffVue, /canStaffTab\.value\s*\?\s*getStaffList\(\)/s, '#10: loadAll 须按 canStaffTab 隔离 getStaffList，避免仅 role_mgr+staff_apply 角色 403 连坐清空审批列表')
  assert.match(staffVue, /loadMe\(/, '#10: sub-manage/staff 冷进页须兜底 loadMe 确保权限就绪')

  // #9：我的页面最上方企业号一键复制
  const moreVue = fs.readFileSync(path.join(APP_SRC, 'v62/views/MoreView.vue'), 'utf8')
  assert.match(moreVue, /data-qa="mine-shop-code"/, '#9: MoreView.vue 顶部须包含企业号一键复制条')
  assert.match(moreVue, /setClipboardData/, '#9: MoreView.vue 企业号条须支持一键复制')

  // #11：TableDetailSheet 已结订单卡右下角金额须优先使用 c.paidAmt（而非折前原价 c.total）
  const tdVue = fs.readFileSync(path.join(APP_SRC, 'v62/overlays/TableDetailSheet.vue'), 'utf8')
  assert.match(tdVue, /data-qa="td-batch-paid-amt"[^>]*>\{\{\s*hideOrderAmt\s*\?\s*'--'\s*:\s*fmtMoney2\(c\.paidAmt\s*!=\s*null\s*\?\s*c\.paidAmt\s*:\s*c\.total\)\s*\}\}/, '#11: TableDetailSheet 订单卡右下角须展示对应支付方式的实际付款金额 c.paidAmt')

  // #13：OrderDetailModal 仅列出「现金 + 自定义」目标渠道 + 支付详情行可点击更改 + live/orders 改后刷新 detailExtra
  const odVue = fs.readFileSync(path.join(APP_SRC, 'v62/overlays/OrderDetailModal.vue'), 'utf8')
  assert.match(odVue, /legacyMethod\s*===\s*3\s*\|\|\s*x\.legacyMethod\s*===\s*90/, '#13: OrderDetailModal 改渠道选项须严格收敛为现金与自定义线下方式')
  assert.match(odVue, /data-qa="od-pd-switch"/, '#13: OrderDetailModal 支付方式详情中的自定义/现金支付行须支持点击更改')
  const liveOrdersTs = fs.readFileSync(path.join(APP_SRC, 'v62/live/orders.ts'), 'utf8')
  assert.match(liveOrdersTs, /changeOrderChannel[\s\S]{0,1600}loadOrderDetailExtra\(oid\)/, '#13: changeOrderChannel 成功后须同步刷新 loadOrderDetailExtra 避免详情块残留旧支付方式')

  // #15：登记回收酒水左分类右商品分栏
  const wrVue = fs.readFileSync(path.join(APP_SRC, 'sub-manage/wine-recycle/index.vue'), 'utf8')
  assert.match(wrVue, /data-qa="wr-picker-split"/, '#15: 登记回收酒水弹层须为左分类右商品分栏结构')
  assert.match(wrVue, /data-qa="wr-cat-rail"/, '#15: 登记回收酒水弹层须包含左侧分类导轨')

  // #20：已开台桌台顶栏恢复「复台」按钮，且 ReopenTableModal 签单文案与后端保签语义一致
  assert.match(tdVue, /data-qa="td-reopen"[^>]*>复台</, '#20: 已开台桌台顶栏按钮须恢复为「复台」（不放「反结账」）')
  const roVue = fs.readFileSync(path.join(APP_SRC, 'v62/overlays/ReopenTableModal.vue'), 'utf8')
  assert.doesNotMatch(roVue, /反结账将同步撤销签单/, '#20(P1-3): ReopenTableModal 不得承诺自动撤销签单（后端统一保已结签单）')
  assert.match(roVue, /保留已结签单状态/, '#20(P1-3): ReopenTableModal 须如实提示保留已结签单状态')

  // #13(P1-4)：OrderDetailModal 须用 netPositive 且多笔选择器金额须遵守 isOrdMasked 遮罩
  assert.match(odVue, /netPositive/, '#13(P1-4): OrderDetailModal 须使用 netPositive 兼容 hideOrderAmount 员工')
  assert.match(odVue, /isOrdMasked\s*\?\s*'--'\s*:\s*fmtFen\(op\.amountFen\)/, '#13(P1-4): 多笔收款芯片须遵守 isOrdMasked 遮罩')
  assert.match(odVue, /签单已回/, '#13(P2-4): canSwitchChannel 须排除签单已回单')
})

test('2) #9 + #10：/bar/shop/me 返回企业号（跨租户隔离）+ 员工注册提交→员工审批列表完整可见', async () => {
  // #9：/bar/shop/me 直接返回 6 位企业号，与门店设置一致且跨租户不同
  const meA = ok(await get(A, '/bar/shop/me'), 'A /bar/shop/me')
  const meB = ok(await get(B, '/bar/shop/me'), 'B /bar/shop/me')
  assert.match(String(meA.shopCode || ''), /^[A-Z0-9]{6}$/, '#9: A 店 /bar/shop/me 须返回 6 位企业号')
  assert.match(String(meB.shopCode || ''), /^[A-Z0-9]{6}$/, '#9: B 店 /bar/shop/me 须返回 6 位企业号')
  assert.notEqual(meA.shopCode, meB.shopCode, '#9: 不同门店企业号须隔离')

  const fullA = ok(await get(A, '/bar/shop-setting/full'), 'A 门店设置')
  assert.equal(meA.shopCode, fullA.profile.shopCode, '#9: /bar/shop/me 与门店设置 shopCode 一致')

  // 确保 A 店有基层一线职位「服务员」可供注册选择（同时验证受限审批员防越权：可见「服务员」不可见「店长」）
  const posList = ok(await get(A, '/bar/staff/position-list'), 'A查职位')
  const waiterPos = posList.find((p) => p.name === '服务员')
  let posId = waiterPos ? waiterPos.id : null
  if (!posId) {
    posId = ok(await post(A, '/bar/staff/position-create', {
      name: '服务员', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
      canRefund: false, canShift: false, canCash: true, canStoreWineDirect: true,
      canAuditWine: false, canViewAllWine: true, canSeeSales: false, canSeeBooks: false,
      canPromo: false, canAdmin: false,
    }), '建默认服务员职位')
  }

  // #10：员工自主提交入职申请
  const lookup = ok(await pubGet(`/bar/auth/shop-lookup?shopCode=${meA.shopCode}`), '公开企业号查店')
  assert.equal(lookup.shopCode, meA.shopCode)
  assert.ok(Array.isArray(lookup.positions) && lookup.positions.length > 0)
  const deptId = Array.isArray(lookup.depts) && lookup.depts.length ? lookup.depts[0].id : null

  const mob1 = '139' + String(Date.now()).slice(-8)
  const applyId1 = ok(await pubPost('/bar/auth/staff-register', {
    shopCode: meA.shopCode,
    nickname: '小王试岗',
    mobile: mob1,
    deptId,
    positionId: posId,
  }), '员工免短信提交入职申请')
  assert.ok(applyId1 > 0)

  const listA = ok(await get(A, '/bar/staff/apply/list', { status: 0 }), '店主查 A 店待审批')
  assert.equal(listA.pendingCount, 1, '#10: 待审计数应为 1')
  assert.ok(listA.list.some((r) => r.id === applyId1 && r.nickname === '小王试岗' && r.mobile === mob1), '#10: 员工审批列表必须返回刚提交的申请')

  // 跨租户隔离：B 店绝不可看到 A 店申请
  const listB = ok(await get(B, '/bar/staff/apply/list', { status: 0 }), 'B 店查待审批')
  assert.equal(listB.pendingCount, 0, '#10: 跨租户隔离，B 店不可看到 A 店申请')
  assert.equal(listB.list.length, 0)

  // 仅配置 role_mgr + staff_apply 白名单（无 staff_mgr）的主管，必须能正常读 apply/list 与 apply/options
  const hrPosId = ok(await post(A, '/bar/staff/position-create', {
    name: '人事专员',
    canVoid: true, canGift: true, giftLimited: false, discountFloor: 10,
    canRefund: true, canShift: true, canCash: true, canStoreWineDirect: true,
    canAuditWine: true, canViewAllWine: true, canSeeSales: true, canSeeBooks: true,
    canPromo: true, canAdmin: true,
    extPerms: { workbenchModules: ['role_mgr', 'staff_apply'] },
  }), '建人事专员职位')
  const hrMob = '138' + String(Date.now()).slice(-8)
  const hrCreated = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '人事小李',
    mobile: hrMob,
    positionId: hrPosId,
    password: 'HrPassword123',
  }), '建人事专员员工')
  const hrLogin = ok(await pubPost('/bar/auth/login', {
    username: hrCreated.username, password: 'HrPassword123', shopCode: meA.shopCode,
  }), '人事专员登录')
  const hrAuth = { token: hrLogin.accessToken, tenantId: A.tenantId, userId: hrLogin.userId }
  // 首次登录先改密
  if (hrLogin.mustChangePassword) {
    const ch = ok(await post(hrAuth, '/bar/auth/password', { oldPassword: 'HrPassword123', newPassword: 'HrPassword456' }), '人事改密')
    if (ch && ch.accessToken) hrAuth.token = ch.accessToken
  }
  const hrApplies = ok(await get(hrAuth, '/bar/staff/apply/list', { status: 0 }), '人事专员查 apply/list')
  assert.ok(hrApplies.list.some((r) => r.id === applyId1), '#10: 含 role_mgr+staff_apply 白名单的主管必须可见入职申请')
  const hrOpts = ok(await get(hrAuth, '/bar/staff/apply/options'), '人事专员查 apply/options')
  assert.ok(Array.isArray(hrOpts.positions))
})

test('3) #11：抹零 / 整单折扣 / 多批次合付 / 前批代金券+后批折扣微信，batch.paidAmount 与支付方式实付精确对齐', async () => {
  // 场景 A：抹零（108.50 抹零 wipeZero=true → 微信实付 108.00）
  const t1 = nextTable()
  const o1 = await openTable(A, t1)
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: p10850, quantity: 1 }], requestId: rid() }), '点108.50')
  ok(await post(A, '/bar/pay/wipe', { orderId: o1, wipeZero: true }), '抹零到元 108.50 → 108.00')
  const wx1 = ok(await post(A, '/bar/pay/pay', { orderId: o1, method: WX, amount: 10800, clearTable: false, requestId: rid() }), '微信付108')
  ok(await post(A, '/bar/pay/fake-confirm', { id: wx1, method: WX }), '确认微信108')
  const d1 = ok(await get(A, '/bar/order/get', { id: o1 }), '查 S1 订单详情')
  assert.equal(d1.batches.length, 1)
  assert.equal(d1.batches[0].paidAmount, 10800, '#11A: 抹零后 batch.paidAmount 必须为微信实付 10800 分，而非原价 10850 分')
  assert.equal(d1.batches[0].payDetails.reduce((s, x) => s + x.amount, 0), 10800)
  ok(await post(A, '/bar/order/clear', { orderId: o1 }), '清台1')

  // 场景 B：整单 8 折（100.00 → 现金实付 80.00）
  const t2 = nextTable()
  const o2 = await openTable(A, t2)
  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: p10000, quantity: 1 }], requestId: rid() }), '点100')
  ok(await post(A, '/bar/pay/discount', { orderId: o2, discountRate: 80, reduceAmount: 0, wipeZero: false }), '整单 8 折')
  ok(await post(A, '/bar/pay/pay', { orderId: o2, method: CASH, amount: 8000, clearTable: false, requestId: rid() }), '现金付80')
  const d2 = ok(await get(A, '/bar/order/get', { id: o2 }), '查 S2 订单详情')
  assert.equal(d2.batches[0].paidAmount, 8000, '#11B: 8 折后 batch.paidAmount 必须为现金实付 8000 分，而非原价 10000 分')
  ok(await post(A, '/bar/order/clear', { orderId: o2 }), '清台2')

  // 场景 C：两批次合付整单 8 折（批1 100.00 + 批2 50.00 = 150.00，8 折 → 微信实付 120.00）
  const t3 = nextTable()
  const o3 = await openTable(A, t3)
  ok(await post(A, '/bar/order/place', { orderId: o3, items: [{ productId: p10000, quantity: 1 }], requestId: rid() }), '批1点100')
  ok(await post(A, '/bar/order/place', { orderId: o3, items: [{ productId: p5000, quantity: 1 }], requestId: rid() }), '批2点50')
  ok(await post(A, '/bar/pay/discount', { orderId: o3, discountRate: 80, reduceAmount: 0, wipeZero: false }), '两批整单 8 折')
  const wx3 = ok(await post(A, '/bar/pay/pay', { orderId: o3, method: WX, amount: 12000, clearTable: false, requestId: rid() }), '微信付120')
  ok(await post(A, '/bar/pay/fake-confirm', { id: wx3, method: WX }), '确认微信120')
  const d3 = ok(await get(A, '/bar/order/get', { id: o3 }), '查 S3 订单详情')
  assert.equal(d3.batches.length, 2)
  assert.equal(d3.batches[0].paidAmount, 8000, '#11C: 批1 按比例折后实付应为 8000 分')
  assert.equal(d3.batches[1].paidAmount, 4000, '#11C: 批2 按比例折后实付应为 4000 分')
  assert.equal(d3.batches[0].paidAmount + d3.batches[1].paidAmount, 12000, '#11C: 多批 paidAmount 之和必须精确等于微信实付 12000 分（0 重复计算）')
  ok(await post(A, '/bar/order/clear', { orderId: o3 }), '清台3')

  // 场景 D：100% 减免（0 元结清）
  const t4 = nextTable()
  const o4 = await openTable(A, t4)
  ok(await post(A, '/bar/order/place', { orderId: o4, items: [{ productId: p5000, quantity: 1 }], requestId: rid() }), '点50')
  ok(await post(A, '/bar/pay/discount', { orderId: o4, discountRate: 100, reduceAmount: 5000, wipeZero: false }), '全额减免 50 元')
  ok(await post(A, '/bar/pay/settle', { orderId: o4, clearTable: false }), '0 元结清')
  const d4 = ok(await get(A, '/bar/order/get', { id: o4 }), '查 S4 订单详情')
  assert.equal(d4.batches[0].paidAmount, 0, '#11D: 全额减免 0 元结清后 batch.paidAmount 必须为 0')
  ok(await post(A, '/bar/order/clear', { orderId: o4 }), '清台4')

  // 场景 E：前批代金券核清 + 后批 8 折微信支付
  const t5 = nextTable()
  const o5 = await openTable(A, t5)
  ok(await post(A, '/bar/order/place', { orderId: o5, items: [{ productId: p5000, quantity: 1 }], requestId: rid() }), '批1点50')
  const vPhone = '137' + String(Date.now()).slice(-8)
  ok(await post(A, '/bar/member/topup', { phone: vPhone, name: '券测试客', principal: 10000, gift: 0, payMethod: CASH, requestId: rid() }), '开卡')
  const vCard = ok(await get(A, '/bar/member/find', { phone: vPhone }), '查会员')
  const tplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '50元无门槛代金券', couponType: 2, totalStock: 200, faceValue: 5000,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 0, thresholdAmount: 0, maxPerTable: 5,
    allowCashier: true, allowWaiter: true, allowScan: true, enabled: true,
  }), '建 50 元代金券模板')
  ok(await post(A, '/bar/member/coupon-issue', {
    cardId: vCard.id, items: [{ templateId: tplId, quantity: 1 }], reason: '测试发券', requestId: rid(),
  }), '发代金券')
  const issued = ok(await get(A, '/bar/member/coupons', { phone: vPhone }), '查已发券')
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', {
    orderId: o5, codes: [issued[0].code], confirmOverflow: false,
  }), '批1 核销 50 元代金券')
  ok(await post(A, '/bar/order/place', { orderId: o5, items: [{ productId: p10000, quantity: 1 }], requestId: rid() }), '批2点100')
  ok(await post(A, '/bar/pay/discount', { orderId: o5, discountRate: 80, reduceAmount: 0, wipeZero: false }), '整单 8 折')
  const info5 = ok(await get(A, '/bar/pay/info', { orderId: o5 }), '查 o5 应付')
  const wx5 = ok(await post(A, '/bar/pay/pay', { orderId: o5, method: WX, amount: info5.remaining, clearTable: false, requestId: rid() }), '微信付余款')
  ok(await post(A, '/bar/pay/fake-confirm', { id: wx5, method: WX }), '确认微信余款')
  const d5 = ok(await get(A, '/bar/order/get', { id: o5 }), '查 S5 订单详情')
  assert.equal(d5.batches.length, 2)
  assert.equal(d5.batches[0].paidMethodSummary, '代金券', '#11E: 批1 仍独立显示代金券')
  assert.equal(d5.batches[0].paidAmount, 5000, '#11E: 批1 代金券实抵 5000 分')
  assert.equal(d5.batches[1].paidMethodSummary, '微信支付', '#11E: 批2 独立显示微信支付')
  assert.equal(d5.batches[1].paidAmount, info5.remaining, '#11E: 批2 精准等于微信实付金额')
  assert.equal(d5.batches[1].wholeOrderPay, false, '#11E: 批2 为唯一剩余整单批，wholeOrderPay 应为 false')
  ok(await post(A, '/bar/order/clear', { orderId: o5 }), '清台5')

  // 场景 F（L2 P1-1）：批1 团购套(已核券 ¥200) + 普通酒(¥50)，批2 普通酒(¥100)，整单 8 折后现金付 ¥120 → 批1=24000(20000+4000), 批2=8000
  const gSet200 = ok(await post(A, '/bar/groupon/create', {
    name: '200元双人套', platform: 1, type: 1, price: 20000,
    contents: [{ qty: 2, productIds: [p5000] }],
  }), '建200团购套')
  const t6 = nextTable()
  const o6 = await openTable(A, t6)
  ok(await post(A, '/bar/order/place', { orderId: o6, items: [{ grouponId: gSet200, quantity: 1 }, { productId: p5000, quantity: 1 }], requestId: rid() }), '批1点团购套200+普通酒50')
  ok(await post(A, '/bar/order/place', { orderId: o6, items: [{ productId: p10000, quantity: 1 }], requestId: rid() }), '批2点普通酒100')
  const d6Pre = ok(await get(A, '/bar/order/get', { id: o6 }), '取 S6 团购行')
  const gItem6 = d6Pre.batches[0].items.find((x) => x.kind === 1)
  ok(await post(A, '/bar/pay/groupon', {
    orderId: o6, type: 1, itemId: gItem6.id, count: 1, couponCode: 'G6' + Date.now(), clearTable: false, requestId: rid(),
  }), '核销批1团购券200')
  ok(await post(A, '/bar/pay/discount', { orderId: o6, discountRate: 80, reduceAmount: 0, wipeZero: false }), '单点部分 8 折(150→120)')
  ok(await post(A, '/bar/pay/pay', { orderId: o6, method: CASH, amount: 12000, clearTable: false, requestId: rid() }), '现金付折后120')
  const d6 = ok(await get(A, '/bar/order/get', { id: o6 }), '查 S6 订单详情')
  assert.equal(d6.batches.length, 2)
  assert.equal(d6.batches[0].paidAmount, 24000, '#11F(P1-1): 批1(团购20000+单点折后4000) 应为 24000 分')
  assert.equal(d6.batches[1].paidAmount, 8000, '#11F(P1-1): 批2(单点折后8000) 应为 8000 分')
  assert.equal(d6.batches[0].paidAmount + d6.batches[1].paidAmount, 32000)
  ok(await post(A, '/bar/order/clear', { orderId: o6 }), '清台6')

  // 场景 G（L2 P1-2 + 余数守恒）：含 prepayCanceled 已取消批次 + 3 批同价抹零余数守恒
  const t7 = nextTable()
  const o7 = await openTable(A, t7)
  ok(await post(A, '/bar/order/place', { orderId: o7, items: [{ productId: p5000, quantity: 1 }], prepay: true, requestId: rid() }), '建未结待取消批0')
  const d7Pre = ok(await get(A, '/bar/order/get', { id: o7 }), '取待取消批0 ID')
  ok(await post(A, '/bar/order/cancel-prepay-batch', { batchId: d7Pre.batches[0].id }), '取消未结批0')
  ok(await post(A, '/bar/order/place', { orderId: o7, items: [{ productId: p5000, quantity: 1 }], requestId: rid() }), '有效批1: 50')
  ok(await post(A, '/bar/order/place', { orderId: o7, items: [{ productId: p5000, quantity: 1 }], requestId: rid() }), '有效批2: 50')
  ok(await post(A, '/bar/order/place', { orderId: o7, items: [{ productId: p5000, quantity: 1 }], requestId: rid() }), '有效批3: 50')
  ok(await post(A, '/bar/pay/discount', { orderId: o7, discountRate: 100, reduceAmount: 200, wipeZero: false }), '减免 2 元 → 148 元(14800 分 / 3 批有余数)')
  ok(await post(A, '/bar/pay/pay', { orderId: o7, method: CASH, amount: 14800, clearTable: false, requestId: rid() }), '现金付 14800')
  const d7 = ok(await get(A, '/bar/order/get', { id: o7 }), '查 S7 订单详情')
  const activeBatches7 = d7.batches.filter((b) => !b.prepayCanceled)
  assert.equal(activeBatches7.length, 3)
  assert.equal(activeBatches7.reduce((s, b) => s + b.paidAmount, 0), 14800, '#11G(P1-2): 跳过已取消批后，3 个有效批 paidAmount 之和精确守恒等于 14800 分')
  ok(await post(A, '/bar/order/clear', { orderId: o7 }), '清台7')
})

test('4) #13：自定义支付方式结账后原位改「其他自定义」与「现金」（含双笔全线下单逐笔改）', async () => {
  const pmPosId = ok(await post(A, '/bar/pay-method/create', {
    name: 'POS刷卡', enabled: true, posOrderOn: true, topupOn: true, countInRev: true, perfRatio: 100,
  }), '建 POS刷卡')
  const pmDpId = ok(await post(A, '/bar/pay-method/create', {
    name: '大众点评买单', enabled: true, posOrderOn: true, topupOn: true, countInRev: true, perfRatio: 80,
  }), '建 大众点评买单')

  const pms = ok(await get(A, '/bar/pay-method/list', { scene: 'pos_order' }), '查可用支付方式')
  const cashPm = pms.find((x) => x.legacyMethod === 3)
  assert.ok(cashPm && cashPm.id, '应存在系统现金支付方式')

  const rptBase = ok(await get(A, '/bar/shift/current'), '基准交班报表')
  const baseCash = (rptBase && rptBase.report && rptBase.report.cash) || 0

  // 订单 1：纯自定义「POS刷卡」结清 → 改「大众点评买单」→ 改「现金」→ 改回「POS刷卡」
  const t1 = nextTable()
  const o1 = await openTable(A, t1)
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: p5000, quantity: 2 }], requestId: rid() }), '点100')
  const pay1Id = ok(await post(A, '/bar/pay/pay', {
    orderId: o1, method: 90, payMethodId: pmPosId, amount: 10000, clearTable: true, requestId: rid(),
  }), 'POS刷卡结清')
  assert.ok(pay1Id > 0)

  // POS刷卡 → 大众点评买单
  ok(await post(A, '/bar/pay/change-method', {
    paymentId: pay1Id, method: 90, payMethodId: pmDpId, requestId: rid(),
  }), '自定义A → 自定义B')
  let closed = ok(await get(A, '/bar/order/closed-list'), '查已结列表')
  let row1 = closed.find((r) => r.id === o1 && r.kind === 'settle')
  assert.deepEqual(row1.methodNames, ['大众点评买单'], '#13: 已结列表须同步刷新为大众点评买单')
  let det1 = ok(await get(A, '/bar/order/get', { id: o1 }), '查订单详情')
  assert.equal(det1.payDetails[0].label, '大众点评买单', '#13: 订单详情 payDetails 须同步为大众点评买单')

  // 大众点评买单 → 现金
  ok(await post(A, '/bar/pay/change-method', {
    paymentId: pay1Id, method: 3, payMethodId: cashPm.id, requestId: rid(),
  }), '自定义B → 现金')
  closed = ok(await get(A, '/bar/order/closed-list'), '查已结列表')
  row1 = closed.find((r) => r.id === o1 && r.kind === 'settle')
  assert.deepEqual(row1.methodNames, ['现金'], '#13: 已结列表须同步刷新为现金')
  const rptCash = ok(await get(A, '/bar/shift/current'), '查交班报表')
  assert.equal(rptCash.report.cash, baseCash + 10000, '#13: 改为现金后当班现金实收须精确增加 10000 分')

  // 现金 → POS刷卡
  ok(await post(A, '/bar/pay/change-method', {
    paymentId: pay1Id, method: 90, payMethodId: pmPosId, requestId: rid(),
  }), '现金 → 自定义A')
  const rptBack = ok(await get(A, '/bar/shift/current'), '查交班报表')
  assert.equal(rptBack.report.cash, baseCash, '#13: 改回自定义后当班现金实收须精确回落')

  // 订单 2：双笔纯线下收款（POS刷卡 50 + 现金 50），单独将 POS刷卡 那笔改为大众点评买单
  const t2 = nextTable()
  const o2 = await openTable(A, t2)
  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: p5000, quantity: 2 }], requestId: rid() }), '点100')
  const p2aId = ok(await post(A, '/bar/pay/pay', {
    orderId: o2, method: 90, payMethodId: pmPosId, amount: 5000, clearTable: false, requestId: rid(),
  }), '分笔1: POS刷卡 50')
  ok(await post(A, '/bar/pay/pay', {
    orderId: o2, method: CASH, payMethodId: cashPm.id, amount: 5000, clearTable: true, requestId: rid(),
  }), '分笔2: 现金 50 结清')
  ok(await post(A, '/bar/pay/change-method', {
    paymentId: p2aId, method: 90, payMethodId: pmDpId, requestId: rid(),
  }), '双笔纯线下单单独改 POS刷卡 → 大众点评买单')
  const det2 = ok(await get(A, '/bar/order/get', { id: o2 }), '查 o2 详情')
  const labels2 = det2.payDetails.map((x) => x.label).sort()
  assert.deepEqual(labels2, ['大众点评买单', '现金'], '#13: 双笔纯线下单改其中一笔后 payDetails 精确更新')

  // L2 P1-4：hideOrderAmount=true 且 canRefund=true 的员工，/bar/pay/info 金额归零但 netPositive=true，且可正常改自定义支付方式
  const maskRefundStaff = await addStaff(A, '隐金额退款主管', {
    canRefund: true,
    extPerms: { hideOrderAmount: true },
  })
  const maskedPayInfo = ok(await get(maskRefundStaff, '/bar/pay/info', { orderId: o1 }), '隐金额员工查 payInfo')
  assert.equal(maskedPayInfo.amountMasked, true, '#13(P1-4): 须标记 amountMasked=true')
  const maskedPayRow = maskedPayInfo.payments.find((p) => p.id === pay1Id)
  assert.ok(maskedPayRow, '#13(P1-4): 须返回收款记录')
  assert.equal(maskedPayRow.amount, 0, '#13(P1-4): 金额必须脱敏归 0')
  assert.equal(maskedPayRow.netPositive, true, '#13(P1-4): 须固化 netPositive=true 供前端识别可改渠道')
  ok(await post(maskRefundStaff, '/bar/pay/change-method', {
    paymentId: pay1Id, method: 90, payMethodId: pmDpId, requestId: rid(),
  }), '#13(P1-4): hideOrderAmount + canRefund 员工可顺利改渠道')
})

test('5) #15：/bar/wine-recycle/products 返回分类信息且严禁泄露成本均价', async () => {
  // 用普通无后台权限员工调用，确保权限放行且绝不泄露进货成本
  const staff = await addStaff(A, '回收测试员', {
    canAdmin: false, canSeeBooks: false, canSeeSales: false,
  })
  const opts = ok(await get(staff, '/bar/wine-recycle/products'), '员工拉可回收商品列表')
  const wOpt = opts.find((x) => x.productId === p10850)
  const bOpt = opts.find((x) => x.productId === p5000)
  assert.ok(wOpt && bOpt, '#15: 应返回两款开启管库存的酒水')
  assert.equal(wOpt.categoryId, catWhisky, '#15: 须返回 categoryId')
  assert.equal(wOpt.categoryName, '烈酒威士忌', '#15: 须返回 categoryName')
  assert.equal(typeof wOpt.categorySort, 'number', '#15: 须返回 categorySort')
  assert.equal(bOpt.categoryId, catBeer)
  assert.equal(bOpt.categoryName, '精酿啤酒')
  assert.equal(wOpt.avgCostFen, undefined, '#15 安全红线: 严禁泄露进货成本均价')
  assert.equal(wOpt.costAmountFen, undefined, '#15 安全红线: 严禁泄露库存成本估值')

  // L2 P2-7：#15 跨租户隔离（B 店不可看到 A 店回收酒水）+ #9 平台只读进店 /bar/shop/me 零写库返回企业号
  const optsB = ok(await get(B, '/bar/wine-recycle/products'), 'B店查可回收商品')
  assert.ok(!optsB.some((x) => x.productId === p10850 || x.productId === p5000), '#15 跨租户隔离: B 店不可见 A 店商品')

  const visitMe = ok(await call('GET', '/bar/shop/me', {
    ...ctx.root, headers: { 'visit-tenant-id': String(A.tenantId) },
  }), '#9 平台只读进店查 /bar/shop/me')
  assert.equal(visitMe.readOnly, true)
  assert.match(String(visitMe.shopCode || ''), /^[A-Z0-9]{6}$/, '#9: 平台只读进店可读取既有企业号')
})
