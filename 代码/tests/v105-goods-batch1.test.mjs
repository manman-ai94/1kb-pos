// v1.0.5 Batch 1 商品中心底座回归测试（SKU 多规格 / 存酒反转与单品天数 / 档口与开关 / 计入低消 / 批量调整 / 多租户隔离）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

let ctx, A, B
const catA = {}
const catB = {}
const T = {}
let waiterA
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const del = (who, path, query) => call('DELETE', path, { ...who, query })
const get = (who, path, query) => call('GET', path, { ...who, query })

before(async () => {
  ctx = await createShops(['A', 'B'], 'v105商品Batch1测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'perf', 'member'])
  catA.cocktail = ok(await post(A, '/bar/category/create', { name: '特调' }), 'A建特调分类')
  catA.whisky = ok(await post(A, '/bar/category/create', { name: '洋酒' }), 'A建洋酒分类')
  catA.snack = ok(await post(A, '/bar/category/create', { name: '小吃杂项' }), 'A建小吃分类')
  catB.whisky = ok(await post(B, '/bar/category/create', { name: '洋酒' }), 'B建洋酒分类')
  const areaA = ok(await post(A, '/bar/area/create', { name: '大厅' }), 'A建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'G', start: 1, count: 4, seats: 4 }), 'A建桌台')
  ids.forEach((id, i) => { T['G' + (i + 1)] = id })
  waiterA = await addStaff(A, '外场小陈', '服务员')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('1) 多规格 SKU CRUD + 会员价上限校验 + 店内条码唯一与跨店隔离 + 删除释放条码', async () => {
  // 会员价高于售价必须拒绝（1100001001）
  const badMp = await post(A, '/bar/product/create', {
    categoryId: catA.whisky, name: '错误会员价酒', price: 6800,
    skus: [{ name: '单杯', price: 6800, memberPrice: 7800, isDefault: true }],
  })
  assert.equal(badMp.code, 1100001001, '会员价高于售价必须拦截')

  // 正常建多规格商品：单杯(默认) + 整瓶(含条码)
  const pid = ok(await post(A, '/bar/product/create', {
    categoryId: catA.whisky, name: '麦卡伦12年', price: 6800,
    stationId: 1, storagePolicy: 1, storageDays: 30, intro: '雪莉桶单一麦芽',
    skus: [
      { name: '单杯', price: 8800, memberPrice: 7800, isWholeBottle: false, isDefault: true },
      { name: '整瓶', price: 128000, memberPrice: 118000, barcode: 'BAR-MC12-001', isWholeBottle: true, isDefault: false },
    ],
  }), '建多规格麦卡伦')

  const det = ok(await get(A, '/bar/product/get', { id: pid }), '查商品含SKU')
  assert.equal(det.price, 8800, '主表售价自动同步默认SKU售价')
  assert.equal(det.storagePolicy, 1)
  assert.equal(det.canStore, true)
  assert.equal(det.storageDays, 30)
  assert.equal(det.intro, '雪莉桶单一麦芽')
  assert.equal(det.skus.length, 2)
  const glassSku = det.skus.find((x) => x.name === '单杯')
  const bottleSku = det.skus.find((x) => x.name === '整瓶')
  assert.equal(glassSku.isDefault, true)
  assert.equal(bottleSku.isWholeBottle, true)
  assert.equal(bottleSku.barcode, 'BAR-MC12-001')

  // 同店重复条码被拦截（1100001002），但 B 店用相同条码互不干扰
  const dupA = await post(A, '/bar/product/create', {
    categoryId: catA.whisky, name: '撞码酒', price: 9800,
    skus: [{ name: '整瓶', price: 9800, barcode: 'BAR-MC12-001', isDefault: true }],
  })
  assert.equal(dupA.code, 1100001002, '同店重复条码必须被拦截')

  const pidB = ok(await post(B, '/bar/product/create', {
    categoryId: catB.whisky, name: 'B店麦卡伦', price: 128000,
    skus: [{ name: '整瓶', price: 128000, barcode: 'BAR-MC12-001', isDefault: true }],
  }), 'B店可使用同条码，严格多租户隔离')
  assert.ok(pidB > 0)

  // 修改商品保留原有 skuId 不漂移，且传 clearStorageDays=true 可恢复跟随门店默认
  ok(await put(A, '/bar/product/update', {
    id: pid, categoryId: catA.whisky, name: '麦卡伦12年双桶', price: 8800,
    storagePolicy: 1, clearStorageDays: true,
    skus: [
      { id: glassSku.id, name: '单杯', price: 9200, memberPrice: 8000, isWholeBottle: false, isDefault: true },
      { id: bottleSku.id, name: '整瓶', price: 132000, memberPrice: 120000, barcode: 'BAR-MC12-001', isWholeBottle: true, isDefault: false },
    ],
  }), '改多规格商品')
  const det2 = ok(await get(A, '/bar/product/get', { id: pid }), '改后再查')
  assert.equal(det2.price, 9200)
  assert.equal(det2.storageDays, null, 'clearStorageDays 清空单品天数覆盖')
  assert.equal(det2.skus.find((x) => x.name === '整瓶').id, bottleSku.id, 'skuId 保持稳定不重建漂移')

  // 软删测试商品释放条码后，同店其他商品可复用该条码
  const tempPid = ok(await post(A, '/bar/product/create', {
    categoryId: catA.whisky, name: '临时条码酒', price: 5000,
    skus: [{ name: '支', price: 5000, barcode: 'TEMP-BC-999', isDefault: true }],
  }), '建临时条码酒')
  ok(await del(A, '/bar/product/delete', { id: tempPid }), '删临时条码酒')
  const reusePid = ok(await post(A, '/bar/product/create', {
    categoryId: catA.whisky, name: '复用条码酒', price: 5200,
    skus: [{ name: '支', price: 5200, barcode: 'TEMP-BC-999', isDefault: true }],
  }), '删除原商品后同店可复用该条码')
  assert.ok(reusePid > 0)
})

test('2) 下单按 skuId 后端权威计价 + allowSale/allowQrOrder 门禁 + 计入低消(countMinSpend=false)真生效', async () => {
  const pid = ok(await post(A, '/bar/product/create', {
    categoryId: catA.whisky, name: '山崎12年', price: 12000,
    skus: [
      { name: '单杯', price: 12000, isDefault: true },
      { name: '整瓶', price: 188000, isWholeBottle: true },
    ],
  }), '建多规格山崎')
  const skus = ok(await get(A, '/bar/product/get', { id: pid }), '查山崎SKU').skus
  const bottleSkuId = skus.find((x) => x.name === '整瓶').id

  // 建不计入低消的香烟 + 禁扫码的员工内点品 + 禁售品
  const cigId = ok(await post(A, '/bar/product/create', {
    categoryId: catA.snack, name: '代买香烟', price: 20000, countMinSpend: false,
  }), '建不计低消香烟')
  const staffOnlyId = ok(await post(A, '/bar/product/create', {
    categoryId: catA.cocktail, name: '隐藏特调', price: 9800, allowQrOrder: false,
  }), '建禁扫码特调')
  const stopSaleId = ok(await post(A, '/bar/product/create', {
    categoryId: catA.cocktail, name: '停售品', price: 6800, allowSale: false,
  }), '建禁售品')

  // G1：按 skuId 点整瓶山崎 -> 后端按 188000 计价而非 12000
  const o1 = ok(await post(A, '/bar/order/open', { tableId: T.G1, guests: 2 }), '开G1')
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: pid, skuId: bottleSkuId, quantity: 1 }], requestId: rid() }), '按skuId点整瓶')
  const d1 = ok(await get(A, '/bar/order/get', { id: o1 }), '查G1明细')
  assert.equal(d1.batches[0].items[0].unitPrice, 188000, '必须按所选 SKU 整瓶价计价')
  assert.equal(d1.batches[0].items[0].specText, '整瓶')

  // 禁售品店员点单拦截
  const badSale = await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: stopSaleId, quantity: 1 }], requestId: rid() })
  assert.equal(badSale.code, 1100004005, 'allowSale=false 必须拦截点单')

  // 禁扫码品：店员可点，但客人扫码菜单隐藏且客人下单直接拦截（1100001003）
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: staffOnlyId, quantity: 1 }], requestId: rid() }), 'allowQrOrder=false 店员照常可点')
  const tblG1 = ok(await get(A, '/bar/table/get', { id: T.G1 }), '拿G1桌码')
  const gMenu = ok(await call('GET', '/bar/guest/menu', { query: { t: tblG1.qrToken } }), '查客人扫码菜单')
  assert.ok(!gMenu.products.some((x) => x.id === staffOnlyId), 'allowQrOrder=false 不出现在客人菜单')
  assert.ok(!gMenu.products.some((x) => x.id === stopSaleId), 'allowSale=false 不出现在客人菜单')
  const badQr = await call('POST', '/bar/guest/order', {
    body: { t: tblG1.qrToken, items: [{ productId: staffOnlyId, quantity: 1 }], requestId: rid() },
  })
  assert.equal(badQr.code, 1100001003, 'allowQrOrder=false 客人直接调下单接口必须拦截')

  // G2：低消 300 元，点 200 元不计低消香烟 + 100 元正常酒 -> 低消差额必须仍是 200 元（香烟不抵低消）
  const normalDrink = ok(await post(A, '/bar/product/create', {
    categoryId: catA.cocktail, name: '金汤力', price: 10000, countMinSpend: true,
  }), '建100元金汤力')
  const o2 = ok(await post(A, '/bar/order/open', { tableId: T.G2, guests: 2, minSpend: 30000 }), '开低消300的G2')
  ok(await post(A, '/bar/order/place', {
    orderId: o2, items: [{ productId: cigId, quantity: 1 }, { productId: normalDrink, quantity: 1 }], requestId: rid(),
  }), 'G2点香烟200+金汤力100')
  const payInfo = ok(await get(A, '/bar/pay/info', { orderId: o2 }), '查G2结账应收')
  assert.equal(payInfo.total, 30000, '商品合计 300 元')
  assert.equal(payInfo.minDiff, 20000, '香烟不计低消，仅 100 元金汤力计低消，还差 200 元低消补差')
  assert.equal(payInfo.payable, 50000, '应收 = 300 商品 + 200 低消补差 = 500 元')
})

test('3) 存酒默认反转(2A 不可存) + 单品存酒天数覆盖 + 下架改不可存后已存酒照常可查可取', async () => {
  // 新建商品不传 storagePolicy -> 默认不可存(0)
  const snackId = ok(await post(A, '/bar/product/create', {
    categoryId: catA.snack, name: '盐烤坚果', price: 3800,
  }), '建默认坚果')
  const snackDet = ok(await get(A, '/bar/product/get', { id: snackId }), '查默认坚果')
  assert.equal(snackDet.storagePolicy, 0, '2A：新建商品默认不可存')
  assert.equal(snackDet.canStore, false)
  assert.equal(snackDet.storageDays, null)

  // 单品覆盖存酒天数 15 天（区别于门店默认 90 天）
  const beerId = ok(await post(A, '/bar/product/create', {
    categoryId: catA.whisky, name: '限定桶啤', price: 38000, storagePolicy: 1, storageDays: 15,
  }), '建15天存放期桶啤')
  const [wid] = ok(await post(A, '/bar/wine/store', {
    productId: beerId, customerName: '张先生', customerPhone: '13811112222', remain: 100, count: 1, requestId: rid(),
  }), '不传days存入桶啤')
  const wDet = ok(await get(A, '/bar/wine/get', { id: wid }), '查已存桶啤')
  // 计算 storedAt(营业日) 到 expireAt 的差值应正好 15 天（非 90 天）
  const msDay = 86400000
  const exp = new Date(wDet.expireAt)
  const now = new Date()
  const diffDays = Math.round((exp.getTime() - now.getTime()) / msDay)
  assert.ok(diffDays >= 13 && diffDays <= 16, `单品存酒天数应为约 15 天，实际 ${diffDays} 天`)

  // 将该商品改为不可存并下架后，已存酒照常可查可取（严禁实时 JOIN 拦截取酒）
  ok(await post(A, '/bar/product/batch-update', { productIds: [beerId], storagePolicy: 0, status: 2 }), '下架并改不可存')
  const wList = ok(await get(A, '/bar/wine/list'), '查在柜酒单')
  assert.ok(wList.list.some((x) => x.id === wid), '商品下架改不可存后已存酒仍可查')
  ok(await post(A, '/bar/wine/take', { id: wid, customerPhone: '13811112222', remainAfter: 0, requestId: rid() }), '已存酒照常可取走')
})

test('4) 精简批量调整权限校验、多租户隔离与部分字段精准覆盖', async () => {
  const p1 = ok(await post(A, '/bar/product/create', { categoryId: catA.cocktail, name: '批量品1', price: 6800 }), '建批量品1')
  const p2 = ok(await post(A, '/bar/product/create', { categoryId: catA.cocktail, name: '批量品2', price: 8800 }), '建批量品2')

  // 普通服务员无后台管理权限 -> 拦截
  const badPerm = await post(waiterA, '/bar/product/batch-update', { productIds: [p1], stationId: 2 })
  assert.notEqual(badPerm.code, 0, '普通服务员不可批量调整商品')

  // B 店尝试批量修改 A 店商品 -> 返回 0 且 A 店丝毫未变
  const crossB = ok(await post(B, '/bar/product/batch-update', { productIds: [p1, p2], stationId: 2 }), 'B店跨店批量调返回0')
  assert.equal(crossB, 0, 'B店绝不可修改A店商品')
  assert.equal(ok(await get(A, '/bar/product/get', { id: p1 }), '核对A店未受B店影响').stationId, 1)

  // A 店批量改分类、档口=厨房、存酒=仅整支、不计低消、会员卡=仅本金
  const cnt = ok(await post(A, '/bar/product/batch-update', {
    productIds: [p1, p2], categoryId: catA.snack, stationId: 2, storagePolicy: 1, countMinSpend: false, memberPayPolicy: 1,
  }), 'A店批量调整2款商品')
  assert.equal(cnt, 2)
  const d1 = ok(await get(A, '/bar/product/get', { id: p1 }), '核对批量品1')
  const d2 = ok(await get(A, '/bar/product/get', { id: p2 }), '核对批量品2')
  for (const d of [d1, d2]) {
    assert.equal(d.categoryId, catA.snack)
    assert.equal(d.stationId, 2)
    assert.equal(d.storagePolicy, 1)
    assert.equal(d.canStore, true)
    assert.equal(d.countMinSpend, false)
    assert.equal(d.memberPayPolicy, 1)
    assert.equal(d.allowSale, true, '未选的字段保持原值不被冲掉')
  }
})

test('5) 审计回归：P0-1 模拟单不计低消防双扣 + P0-2 超额赠按SKU真实计价 + P0-3 换品入不计低消补差 + P1 重试指纹/清空简介/防URL注入', async () => {
  // 建测试商品
  const drink200 = ok(await post(A, '/bar/product/create', { categoryId: catA.cocktail, name: '200元酒', price: 20000, countMinSpend: true }), '建200元酒')
  const cig100 = ok(await post(A, '/bar/product/create', { categoryId: catA.snack, name: '100元香烟', price: 10000, countMinSpend: false }), '建100元香烟')
  const cig200 = ok(await post(A, '/bar/product/create', { categoryId: catA.snack, name: '200元香烟', price: 20000, countMinSpend: false }), '建200元香烟')
  const whisky = ok(await post(A, '/bar/product/create', {
    categoryId: catA.whisky, name: '尊尼获加蓝牌', price: 8800, intro: '旧简介',
    skus: [
      { name: '单杯', price: 8800, isDefault: true },
      { name: '整瓶', price: 128000, isWholeBottle: true },
    ],
  }), '建蓝牌')
  const wSkus = ok(await get(A, '/bar/product/get', { id: whisky }), '查蓝牌SKU').skus
  const glassId = wSkus.find((x) => x.name === '单杯').id
  const bottleId = wSkus.find((x) => x.name === '整瓶').id

  // 1) Carbon P0-1a：低消 1000 + 800 酒先呼全桌现金，随后同桌再加 300 未呼 prepay 香烟(cashCalled=false) -> 待收现金金额仍应为 ¥1000（绝不可双扣香烟虚增成 ¥1300！）
  const oP1 = ok(await post(A, '/bar/order/open', { tableId: T.G3, guests: 4, minSpend: 100000 }), '开低消1000的G3')
  ok(await post(A, '/bar/order/place', { orderId: oP1, items: [{ productId: drink200, quantity: 4 }], requestId: rid() }), 'G3点800元酒')
  ok(await post(waiterA, '/bar/pay/call-cashier', { orderId: oP1 }), 'G3先呼叫全桌现金')
  const prepayBid = ok(await post(A, '/bar/order/place', { orderId: oP1, items: [{ productId: cig100, quantity: 3 }], prepay: true, requestId: rid() }), 'G3随后加300元未呼先付香烟')
  const cashCalls = ok(await get(A, '/bar/pay/cash-calls'), '查待收现金列表')
  const g3Call = cashCalls.find((e) => e.orderId === oP1)
  assert.ok(g3Call, '应生成待收现金呼叫')
  assert.equal(g3Call.amount, 100000, `呼现金金额应为 ¥1000(100000分) 而非双扣后的 ¥1300，实际：${g3Call.amount}`)
  ok(await post(A, '/bar/order/cancel-prepay-batch', { batchId: prepayBid }), '清理未付香烟批次')

  // Carbon P0-1b：600 酒 + 500 prepay 香烟，低消 1000（应付 1500），已收 1200 -> 尝试取消香烟批次必须报超收拦截
  const oP1b = ok(await post(A, '/bar/order/open', { tableId: T.G4, guests: 4, minSpend: 100000 }), '开低消1000的G4')
  ok(await post(A, '/bar/order/place', { orderId: oP1b, items: [{ productId: drink200, quantity: 3 }], requestId: rid() }), 'G4点600酒')
  const bid500 = ok(await post(A, '/bar/order/place', { orderId: oP1b, items: [{ productId: cig100, quantity: 5 }], prepay: true, requestId: rid() }), 'G4先付500香烟')
  ok(await post(A, '/bar/pay/pay', { orderId: oP1b, method: 3, amount: 120000, clearTable: false, requestId: rid() }), 'G4先收1200现金')
  const chk = ok(await get(A, '/bar/order/prepay-cancel-check', { batchId: bid500 }), '检查取消影响')
  assert.equal(chk.canCancel, false, '取消后应付跌回1000 < 已收1200，必须拦截不可取消')
  assert.equal(chk.hasPaid, true, '取消后已收款已覆盖该未结批次，必须标记 hasPaid=true')
  const badCancel = await post(A, '/bar/order/cancel-prepay-batch', { batchId: bid500 })
  assert.notEqual(badCancel.code, 0, '已收款覆盖不计低消未结批次时严禁误放行取消')

  // 2) Carbon P0-2：超额赠送审批传 skuId=整瓶(1280元) -> 审批单金额必须为 128000（不可按单杯 8800 骗批）
  const giftPos = ok(await post(A, '/bar/staff/position-create', {
    name: '限额赠酒岗', canVoid: false, canGift: true, giftLimited: true, giftCap: 10000, discountFloor: 100,
    canRefund: false, canShift: false, canCash: false, canStoreWineDirect: true, canAuditWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建限额100元赠酒岗')
  const uName = `og${Date.now().toString(36).slice(-4)}${Math.floor(Math.random() * 900 + 100)}`
  ok(await post(A, '/bar/staff/create', { nickname: '限额员', username: uName, password: 'Test1234', positionId: giftPos }), '建限额员')
  const ogLogin = ok(await call('POST', '/bar/auth/login', { body: { username: uName, password: 'Test1234' } }), '限额员登录')
  const ogChanged = ok(await call('POST', '/bar/auth/password', { tenantId: A.tenantId, token: ogLogin.accessToken, body: { oldPassword: 'Test1234', newPassword: 'Test1234New' } }), '限额员首登改密')
  const ogStaff = { token: ogChanged.accessToken, tenantId: A.tenantId }
  const ogRes = ok(await post(ogStaff, '/bar/approval/over-gift-submit', {
    orderId: oP1, reason: '大客户',
    items: [{ productId: whisky, skuId: bottleId, quantity: 1 }],
  }), '提交整瓶超额赠酒审批')
  assert.equal(ogRes.mode, 'pending')
  const ogList = ok(await get(A, '/bar/approval/list', { tab: 'pending', reqType: 3 }), '查超额赠审批单')
  const ogRow = ogList.find((x) => x.id === ogRes.requestId)
  assert.ok(ogRow, '应在待审批列表查到该超额赠单')
  assert.equal(ogRow.overGiftAmount, 128000, '超额赠审批金额必须按所选整瓶 SKU 1280元计算，绝不可按默认单杯 88元')
  assert.ok(ogRow.overGiftSummary.includes('整瓶'), `审批摘要须标明整瓶规格，实际：${ogRow.overGiftSummary}`)

  // 3) Carbon P0-3：低消 500 桌点 200 酒并付齐 500 结清 -> 换成 200 不计低消香烟后应付涨为 700，必须触发待补差 200 不可逃低消
  const area2 = ok(await post(A, '/bar/area/create', { name: 'VIP区' }), '建VIP区')
  const [tVip] = ok(await post(A, '/bar/table/batch-create', { areaId: area2, prefix: 'V', start: 9, count: 1, seats: 6 }), '建V9')
  const oSwap = ok(await post(A, '/bar/order/open', { tableId: tVip, guests: 2, minSpend: 50000 }), '开低消500的V9')
  ok(await post(A, '/bar/order/place', { orderId: oSwap, items: [{ productId: drink200, quantity: 1 }], requestId: rid() }), 'V9点200酒')
  const oldItemId = ok(await get(A, '/bar/order/get', { id: oSwap }), '查V9明细').batches[0].items[0].id
  ok(await post(A, '/bar/pay/pay', { orderId: oSwap, method: 3, amount: 50000, clearTable: false, requestId: rid() }), 'V9付齐500结清(含300低消差)')
  const swRes = ok(await post(A, '/bar/approval/swap-submit', {
    itemId: oldItemId, newProductId: cig200, newQuantity: 1, reason: '换香烟',
  }), '店主将200酒换为200不计低消香烟')
  assert.equal(swRes.mode, 'swapped_diff', '换入不计低消商品使应付从500升至700，必须进换品待补差而不可平价重结逃低消')
  const swapPayInfo = ok(await get(A, '/bar/pay/info', { orderId: oSwap }), '查换品后V9应收')
  assert.equal(swapPayInfo.minDiff, 50000, '香烟不计低消，低消差变为全额 500 元')
  assert.equal(swapPayInfo.remaining, 20000, '必须补齐新增的 200 元差额')

  // 4) Helium P1-2 (samePlace 含 skuId) + P1-6 (intro 空串清空) + Carbon P1-4 (picUrls 防注入)
  const retryRid = rid()
  ok(await post(A, '/bar/order/place', { orderId: oP1, items: [{ productId: whisky, skuId: glassId, quantity: 1 }], requestId: retryRid }), '首次按单杯下单')
  const badRetry = await post(A, '/bar/order/place', { orderId: oP1, items: [{ productId: whisky, skuId: bottleId, quantity: 1 }], requestId: retryRid })
  assert.equal(badRetry.code, 1100017001, '同 requestId 换 SKU 重试必须报操作编号重复(REQUEST_ID_REUSED)，不可静默吞单')

  ok(await put(A, '/bar/product/update', { id: whisky, categoryId: catA.whisky, name: '尊尼获加蓝牌', price: 8800, intro: '' }), '清空商品简介')
  assert.equal(ok(await get(A, '/bar/product/get', { id: whisky }), '核对简介已清空').intro, null)

  const badXss = await put(A, '/bar/product/update', { id: whisky, categoryId: catA.whisky, name: '尊尼获加蓝牌', price: 8800, picUrls: ['javascript:alert(1)'] })
  assert.notEqual(badXss.code, 0, '必须拦截 javascript: 伪协议图片注入')
  const badPhoto = await put(A, '/bar/product/update', { id: whisky, categoryId: catA.whisky, name: '尊尼获加蓝牌', price: 8800, picUrls: ['/bar/photo/view?id=999999&k=forged'] })
  assert.notEqual(badPhoto.code, 0, '必须拦截手工伪造的未挂靠 /bar/photo/ 地址')
})
