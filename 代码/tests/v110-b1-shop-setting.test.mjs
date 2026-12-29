// 1.1.0 Batch 1（门店设置 + 参数设置升级 + 22 项短信开关与记录）全链路自动化测试
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, B, staffPlain, staffAdmin, areaId, tableA1, tableA2, tableToken, catId, prod1, prodDel

before(async () => {
  ctx = await createShops(['A', 'B'], 'v110B1门店设置与短信')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'member'])
  await setModules(ctx.root, B, ['wine', 'member'])

  areaId = ok(await post(A, '/bar/area/create', { name: '大厅', sort: 1 }), '建区A')
  tableA1 = ok(await post(A, '/bar/table/create', { areaId, no: 'A1', seats: 4, sort: 1 }), '建桌A1')
  tableA2 = ok(await post(A, '/bar/table/create', { areaId, no: 'A2', seats: 4, sort: 2 }), '建桌A2')
  // 获取桌码
  const qrList = ok(await get(A, '/bar/table/list'), '查桌列表')
  const t1 = qrList.find((x) => x.id === tableA1)
  tableToken = t1.qrToken

  catId = ok(await post(A, '/bar/category/create', { name: '威士忌', sort: 1 }), '建分类')
  // 88.88 元 = 8888 分，方便验证抹去分(8)/抹去角分(88)/抹去个位元(888)
  prod1 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '金汤力8888', price: 8888, status: 0, sort: 1 }), '建酒1')
  prodDel = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '待删测试酒', price: 3000, status: 0, sort: 2 }), '建待删酒')

  const suffix = Date.now().toString().slice(-5)
  const posPlain = ok(await post(A, '/bar/staff/position-create', {
    name: '普通服务员',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: false,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建普通岗')
  staffPlain = await addStaff(A, 'v110pl_' + suffix, '小李', posPlain)

  const posAdmin = ok(await post(A, '/bar/staff/position-create', {
    name: '店长',
    canVoid: true, canGift: true, giftLimited: false, giftCap: null, discountFloor: 50,
    canRefund: true, canShift: true, canCash: true,
    canStoreWineDirect: true, canAuditWine: true, canViewAllWine: true,
    canSeeSales: true, canSeeBooks: true, canPromo: true, canAdmin: true,
  }), '建店长岗')
  staffAdmin = await addStaff(A, 'v110ad_' + suffix, '店长王', posAdmin)
})

after(async () => {
  if (ctx) await ctx.cleanup()
})

test('1) 默认读取不报错、安全默认值与老店兼容 + 非管理员越权拦截', async () => {
  const full = ok(await get(A, '/bar/shop-setting/full'), '读取完整设置')
  assert.equal(full.params.wipeMode, 0)
  assert.equal(full.params.allowDeleteProduct, true)
  assert.equal(full.params.allowChannelRefund, true)
  assert.equal(full.params.postpayAllowCancel, false)
  assert.equal(full.params.showTableAmount, true)
  assert.equal(full.profile.openNow, true)

  // 普通员工保存门店/参数/短信与查看短信记录均被拒
  fail(await post(staffPlain, '/bar/shop-setting/profile', { shopName: '越权店名' }), '非管理员改资料')
  fail(await post(staffPlain, '/bar/shop-setting/params', { wipeMode: 2 }), '非管理员改参数')
  fail(await post(staffPlain, '/bar/shop-setting/sms-config', { memberTopup: false }), '非管理员改短信')
  fail(await get(staffPlain, '/bar/shop-setting/sms-log/page'), '非管理员查短信记录')
})

test('2) 门店门面资料、营业时段打烊拦截与客人端公示字段', async () => {
  // 简称超 12 字拦截
  fail(await post(A, '/bar/shop-setting/profile', { shortName: '超过十二个字的超长短信签名简称啊' }), '超长简称')
  // 非法坐标拦截
  fail(await post(A, '/bar/shop-setting/profile', { latitude: 99, longitude: 120 }), '非法纬度')

  // 设置为「仅周一的 00:01-00:02」或当前绝对不在营业的星期，测试打烊态拦截
  const nowDow = ((new Date().getDay() + 6) % 7) + 1 // 1=Mon..7=Sun
  const otherDow = nowDow === 7 ? 1 : nowDow + 1
  ok(await post(A, '/bar/shop-setting/profile', {
    shopName: '夜色黑曜石酒馆',
    shortName: '夜色酒馆',
    contactPhone: '021-88886666',
    complaintPhone: '13800138000',
    address: '上海市静安区巨鹿路 108 号',
    latitude: 31.2245,
    longitude: 121.4512,
    openWeekdays: [otherDow],
    openTimeSlots: [{ start: '18:00', end: '03:00' }],
    notice: '每晚 21:00 爵士现场',
    media: {
      bannerUrls: ['https://example.com/b1.jpg', 'javascript:alert(1)'],
      doorUrl: 'https://example.com/door.jpg',
      bizLicenseUrl: 'https://example.com/biz.jpg',
    },
  }), '保存门店资料')

  // 验证 XSS 链接已被清洗，客人端 menu 返回 shopInfo 且 openNow=false
  const gm = ok(await get({}, '/bar/guest/menu', { t: tableToken }), '客人菜单(打烊)')
  assert.equal(gm.openNow, false)
  assert.equal(gm.shopInfo.shopName, '夜色黑曜石酒馆')
  assert.equal(gm.shopInfo.address, '上海市静安区巨鹿路 108 号')
  assert.deepEqual(gm.shopInfo.media.bannerUrls, ['https://example.com/b1.jpg'])

  // 打烊时客人扫码下单被硬拦截
  fail(await post({}, '/bar/guest/order', {
    t: tableToken,
    items: [{ productId: prod1, quantity: 1 }],
    requestId: rid(),
  }), '打烊时段客人下单')

  // 恢复全周全天营业（空时段=全天），确认 openNow=true
  ok(await post(A, '/bar/shop-setting/profile', {
    shopName: '夜色黑曜石酒馆',
    shortName: '夜色酒馆',
    openWeekdays: [1, 2, 3, 4, 5, 6, 7],
    openTimeSlots: [],
  }), '恢复全天营业')
  const gm2 = ok(await get({}, '/bar/guest/menu', { t: tableToken }), '客人菜单(营业)')
  assert.equal(gm2.openNow, true)
})

test('3) 自动抹零 1/2/3 档 + 手动抹零覆盖 + 订单/交班/看板 100% 恒等', async () => {
  // 先开一班
  const shiftId = ok(await post(A, '/bar/shift/open', { floatAmount: 10000 }), '开班')

  // 档位 1：抹去分（8888 -> autoWipeOff=8 -> payable=8880）
  ok(await post(A, '/bar/shop-setting/params', { wipeMode: 1, wipePosEnabled: true, wipeScanEnabled: true }), '设抹去分')
  const oid1 = ok(await post(A, '/bar/order/open', { tableId: tableA1, guests: 2 }), '开台A1')
  ok(await post(A, '/bar/order/place', { orderId: oid1, items: [{ productId: prod1, quantity: 1 }], requestId: rid() }), '点单88.88')
  const pi1 = ok(await get(A, '/bar/pay/info', { orderId: oid1 }), '查结账信息(档位1)')
  assert.equal(pi1.autoWipeOff, 8)
  assert.equal(pi1.payable, 8880)

  // 切换档位 2：抹去角分（8888 -> autoWipeOff=88 -> payable=8800），再加一杯再检
  ok(await post(A, '/bar/shop-setting/params', { wipeMode: 2, wipePosEnabled: true }), '设抹去角分')
  // 手动点一个 88.88 在 A2 验证档位 2
  const oid2 = ok(await post(A, '/bar/order/open', { tableId: tableA2, guests: 2 }), '开台A2')
  ok(await post(A, '/bar/order/place', { orderId: oid2, items: [{ productId: prod1, quantity: 1 }], requestId: rid() }), 'A2点单88.88')
  const pi2 = ok(await get(A, '/bar/pay/info', { orderId: oid2 }), '查A2结账(档位2)')
  assert.equal(pi2.autoWipeOff, 88)
  assert.equal(pi2.payable, 8800)

  // 收银员手动改抹零 100 分（1 元）后，manualWipeTouched=true 锁定手动值，autoWipeOff 归零
  ok(await post(A, '/bar/pay/wipe-amount', { orderId: oid2, amount: 100 }), '手动抹零1元')
  const pi2m = ok(await get(A, '/bar/pay/info', { orderId: oid2 }), '查A2手动抹零后')
  assert.equal(pi2m.autoWipeOff, 0)
  assert.equal(pi2m.reduceAmount, 100)
  assert.equal(pi2m.payable, 8788)

  // 用现金结清 A1（8880）与 A2（8788）
  ok(await post(A, '/bar/pay/pay', { orderId: oid1, method: 3, amount: 8880, clearTable: true, requestId: rid() }), 'A1现金结清')
  ok(await post(A, '/bar/pay/pay', { orderId: oid2, method: 3, amount: 8788, clearTable: true, requestId: rid() }), 'A2现金结清')

  // 验证档位 3：抹去个位元（8888 -> autoWipeOff=888 -> payable=8000）
  ok(await post(A, '/bar/shop-setting/params', { wipeMode: 3, wipePosEnabled: true }), '设抹去个位元')
  const oid3 = ok(await post(A, '/bar/order/open', { tableId: tableA1, guests: 2 }), '再开A1')
  ok(await post(A, '/bar/order/place', { orderId: oid3, items: [{ productId: prod1, quantity: 1 }], requestId: rid() }), '再点88.88')
  const pi3 = ok(await get(A, '/bar/pay/info', { orderId: oid3 }), '查结账(档位3)')
  assert.equal(pi3.autoWipeOff, 888)
  assert.equal(pi3.payable, 8000)
  ok(await post(A, '/bar/pay/pay', { orderId: oid3, method: 3, amount: 8000, clearTable: true, requestId: rid() }), 'A1档位3现金结清')

  // 核对交班报表与老板看板实收恒等：8880 + 8788 + 8000 = 25668
  const rpt = ok(await get(A, '/bar/shift/current'), '查当前班次')
  assert.equal(rpt.report.received, 25668)
  assert.equal(rpt.report.cash, 25668)
  assert.equal(rpt.report.wipeAmount, 8 + 888) // 自动抹零 8 + 888 归入 wipeAmount，手动减免 100 归入 reduceAmount
  assert.equal(rpt.report.reduceAmount, 100)

  // 交班恢复 wipeMode=0
  ok(await post(A, '/bar/shift/close', { shiftId, cashCounted: 10000 + 25668 }), '交班')
  ok(await post(A, '/bar/shop-setting/params', { wipeMode: 0 }), '恢复实款实收')
})

test('4) 基础参数硬拦截：删商品、原路退、后结撤台、退换审批、桌台颜色与店主专属锁', async () => {
  // 校验非法桌台颜色被拒
  fail(await post(A, '/bar/shop-setting/params', { tableColors: { empty: 'red' } }), '非法色值')

  // 店长（非店主）提交 allowChannelRefund=false 应被忽略，仅店主能改
  ok(await post(staffAdmin, '/bar/shop-setting/params', {
    allowDeleteProduct: false,
    allowChannelRefund: false,
    postpayAllowCancel: false,
    voidApprovalEnabled: false,
    swapApprovalEnabled: false,
    showTableAmount: false,
    tableColors: { empty: '#14151C', paid: '#34131E' },
  }), '店长改常规参数')

  const afterMgr = ok(await get(A, '/bar/shop-setting/full'), '查店长改后设置')
  assert.equal(afterMgr.params.allowDeleteProduct, false)
  assert.equal(afterMgr.params.allowChannelRefund, true, '非店主不得关闭原路退款高危开关')
  assert.equal(afterMgr.params.showTableAmount, false)
  assert.equal(afterMgr.params.tableColors.paid, '#34131E')

  // /bar/shop/me 下发 showTableAmount 与 tableColors
  const meInfo = ok(await get(A, '/bar/shop/me'), '查me')
  assert.equal(meInfo.showTableAmount, false)
  assert.equal(meInfo.tableColors.paid, '#34131E')

  // allowDeleteProduct=false 拦截删商品
  fail(await call('DELETE', '/bar/product/delete', { ...A, query: { id: prodDel } }), '禁止删除商品拦截')

  // postpayAllowCancel=false 拦截有后结记录撤台；voidApprovalEnabled=false 拦截无权员工提退审
  const oid = ok(await post(A, '/bar/order/open', { tableId: tableA1, guests: 2 }), '开台测参数')
  ok(await post(A, '/bar/order/place', { orderId: oid, items: [{ productId: prod1, quantity: 1 }], requestId: rid() }), '点单测退审开关')
  fail(await post(A, '/bar/order/cancel', { id: oid }), '禁止后结取消订单')
  const det = ok(await get(A, '/bar/order/get', { id: oid }), '查单详情')
  const itemId = det.batches[0].items[0].id
  fail(await post(staffPlain, '/bar/approval/submit', { itemId, quantity: 1, reason: '点错了', requestId: rid() }), '关退审时普通员工提审拦截')

  // 店主关闭原路退款，验证微信收款后退原路被拦
  ok(await post(A, '/bar/shop-setting/params', { allowChannelRefund: false }), '店主关原路退款')
  const payRes = ok(await post(A, '/bar/pay/pay', { orderId: oid, method: 1, amount: 8888, clearTable: true, requestId: rid() }), '微信结清')
  const piPaid = ok(await get(A, '/bar/pay/info', { orderId: oid }), '查微信收款ID')
  const payId = typeof payRes === 'number' ? payRes : piPaid.payments[0].id
  fail(await post(A, '/bar/pay/refund', { paymentId: payId, amount: 8888, reason: '测原路退拦', requestId: rid() }), '禁止原路退款拦截')

  // 恢复参数后允许删商品
  ok(await post(A, '/bar/shop-setting/params', {
    allowDeleteProduct: true, allowChannelRefund: true, postpayAllowCancel: true,
    voidApprovalEnabled: true, swapApprovalEnabled: true, showTableAmount: true,
  }), '恢复参数')
  ok(await call('DELETE', '/bar/product/delete', { ...A, query: { id: prodDel } }), '恢复后可删商品')
})

test('5) 22 项短信开关校验、异步落库、按类型/尾号筛选与多租户隔离', async () => {
  // 非法 remindDays 拦截
  fail(await post(A, '/bar/shop-setting/sms-config', { remindDays: '0,99' }), '越界提醒天数')
  fail(await post(A, '/bar/shop-setting/sms-config', { remindDays: 'abc' }), '非数字提醒天数')
  fail(await post(A, '/bar/shop-setting/sms-config', { remindHour: 25 }), '非法整点')

  // 正常保存
  ok(await post(A, '/bar/shop-setting/sms-config', {
    reserveOkGuest: true,
    memberTopup: true,
    wineStoreNotify: true,
    wineStoreShowDetail: true,
    remindDays: '7,1,3,5',
    remindHour: 18,
  }), '保存短信配置')
  const full = ok(await get(A, '/bar/shop-setting/full'), '复查短信配置')
  assert.equal(full.smsConfig.remindDays, '1,3,5,7')
  assert.equal(full.smsConfig.remindHour, 18)

  // 触发 2 条真实业务短信：预订成功给客人 + 会员开卡充值
  const rPhone = '13911007788'
  const today = new Date(Date.now() - 6 * 3600 * 1000).toISOString().slice(0, 10)
  ok(await post(A, '/bar/reserve/create', {
    tableId: tableA2, reserveDate: today, name: '张先生', phone: rPhone, guests: 4, arriveTime: '21:00', deposit: 0, requestId: rid(),
  }), '建预订触发短信')
  ok(await post(A, '/bar/member/topup', {
    phone: rPhone, name: '张先生', principal: 10000, gift: 1000, payMethod: 3, requestId: rid(),
  }), '储值充值触发短信')

  // 等 AFTER_COMMIT 异步线程写库（最多轮询 2 秒）
  let logs = []
  for (let i = 0; i < 10; i++) {
    const page = ok(await get(A, '/bar/shop-setting/sms-log/page', { phoneTail: '7788', pageNo: 1, pageSize: 20 }), '查短信记录')
    logs = page.list || []
    if (logs.length >= 2) break
    await new Promise((r) => setTimeout(r, 200))
  }
  assert.ok(logs.length >= 2, `期望至少 2 条短信日志，实际 ${logs.length}`)
  assert.ok(logs.some((x) => x.bizType === 'reserve_ok_guest' && x.phoneMask === '139****7788'))
  assert.ok(logs.some((x) => x.bizType === 'member_topup' && x.content.includes('【夜色酒馆】')))

  // 按 bizType 精确过滤
  const onlyTopup = ok(await get(A, '/bar/shop-setting/sms-log/page', { bizType: 'member_topup', phoneTail: '7788' }), '按类型筛短信')
  assert.ok(onlyTopup.list.length >= 1)
  assert.ok(onlyTopup.list.every((x) => x.bizType === 'member_topup'))

  // 多租户隔离：B 店看不到 A 店短信记录与门店资料
  const bLogs = ok(await get(B, '/bar/shop-setting/sms-log/page', { phoneTail: '7788' }), 'B店查短信')
  assert.equal(bLogs.total, 0)
  const bFull = ok(await get(B, '/bar/shop-setting/full'), 'B店查设置')
  assert.notEqual(bFull.profile.shopName, '夜色黑曜石酒馆')
})

test('6) Helium 审计回归：验证码日志强制脱敏+非店主不可见 + 非店主禁改抹零/自动清台 + 并台与取消自动抹零', async () => {
  // P0-1：发取酒/会员验证码后，bar_sms_log 绝不含明文 6 位验证码，且非店主查不到安全验证类日志
  const otpPhone = '13911009966'
  const sent = ok(await post(A, '/bar/member/sms-send', { phone: otpPhone }), '发会员验证码')
  const plainCode = sent && sent.mockCode ? String(sent.mockCode) : null
  await new Promise((r) => setTimeout(r, 300))
  const ownerOtpLogs = ok(await get(A, '/bar/shop-setting/sms-log/page', { bizType: 'member_pay_code', phoneTail: '9966' }), '店主查验证码日志')
  assert.ok(ownerOtpLogs.list.length >= 1, '店主应看到脱敏后的验证码发送记录')
  for (const row of ownerOtpLogs.list) {
    assert.ok(row.content.includes('******'), '验证码日志内容必须脱敏为 ******')
    if (plainCode) assert.ok(!row.content.includes(plainCode), '验证码日志严禁包含明文 6 位 OTP')
  }
  const mgrOtpLogs = ok(await get(staffAdmin, '/bar/shop-setting/sms-log/page', { bizType: 'member_pay_code', phoneTail: '9966' }), '店长查验证码日志')
  assert.equal(mgrOtpLogs.total, 0, '非店主严禁查到安全验证类短信记录')

  // P1-2：非店主管理员尝试修改 wipeMode / autoClearAfterPay 被忽略
  ok(await post(staffAdmin, '/bar/shop-setting/params', { wipeMode: 3, autoClearAfterPay: true }), '店长越权提交高危参数')
  const chk = ok(await get(A, '/bar/shop-setting/full'), '核验店长越权拦截')
  assert.equal(chk.params.wipeMode, 0, '非店主不得修改自动抹零档位')
  assert.equal(chk.params.autoClearAfterPay, false, '非店主不得修改自动清台')

  // P0-2 & P2-7：店主开启 wipeMode=3，并台后重算 autoWipeOff + setWipe(false) 一键取消自动抹零
  ok(await post(A, '/bar/shop-setting/params', { wipeMode: 3, wipePosEnabled: true }), '店主开抹个位元')
  // 创建 19 元与 11 元两款酒，合并后 30 元（autoWipeOff 必须重算为 0，而非残留 900 分！）
  const p19 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '测试酒19元', price: 1900, status: 0, sort: 10 }), '建19元酒')
  const p11 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '测试酒11元', price: 1100, status: 0, sort: 11 }), '建11元酒')
  const tM1 = ok(await post(A, '/bar/table/create', { areaId, no: 'M1', seats: 4, sort: 10 }), '建桌M1')
  const tM2 = ok(await post(A, '/bar/table/create', { areaId, no: 'M2', seats: 4, sort: 11 }), '建桌M2')
  const oFrom = ok(await post(A, '/bar/order/open', { tableId: tM1, guests: 2 }), '开并台源桌')
  const oTo = ok(await post(A, '/bar/order/open', { tableId: tM2, guests: 2 }), '开并台目标桌')
  ok(await post(A, '/bar/order/place', { orderId: oFrom, items: [{ productId: p11, quantity: 1 }], requestId: rid() }), '源桌点11元')
  ok(await post(A, '/bar/order/place', { orderId: oTo, items: [{ productId: p19, quantity: 1 }], requestId: rid() }), '目标桌点19元')
  const piBefore = ok(await get(A, '/bar/pay/info', { orderId: oTo }), '并台前目标桌')
  assert.equal(piBefore.autoWipeOff, 900)
  ok(await post(A, '/bar/order/merge', { fromId: oFrom, toId: oTo }), '执行并台')
  const piMerged = ok(await get(A, '/bar/pay/info', { orderId: oTo }), '并台后目标桌')
  assert.equal(piMerged.total, 3000)
  assert.equal(piMerged.autoWipeOff, 0, '并台后 30 元不应残留旧 9 元自动抹零')
  assert.equal(piMerged.payable, 3000)

  // 再点 19 元（总 49 元 -> autoWipeOff=900），点 setWipe(false) 必须成功取消自动抹零
  ok(await post(A, '/bar/order/place', { orderId: oTo, items: [{ productId: p19, quantity: 1 }], requestId: rid() }), '加点19元')
  const pi49 = ok(await get(A, '/bar/pay/info', { orderId: oTo }), '查49元自动抹零')
  assert.equal(pi49.autoWipeOff, 900)
  ok(await post(A, '/bar/pay/wipe', { orderId: oTo, wipeZero: false }), '取消自动抹零')
  const pi49NoWipe = ok(await get(A, '/bar/pay/info', { orderId: oTo }), '取消抹零后')
  assert.equal(pi49NoWipe.autoWipeOff, 0)
  assert.equal(pi49NoWipe.payable, 4900)

  // 结清并恢复 wipeMode=0
  ok(await post(A, '/bar/pay/pay', { orderId: oTo, method: 3, amount: 4900, clearTable: true, requestId: rid() }), '现金结清')
  ok(await post(A, '/bar/shop-setting/params', { wipeMode: 0 }), '恢复实款实收')
})

