// v1.7.0 Slice 2 全量端到端 + 前端静态契约回归测试（#5 桌台可存酒水与其他存酒权限 / #2 订单报表三栏与详情改字放大）
// 1) 前端静态契约：#5 存取酒「其他存酒」权限默认关、桌台存酒限本桌可存+空态双分支+顶部「其他存酒」按钮+无权禁选全店；#2 顶部精简上移、三栏默认停在「订单已收」、订单详情营销/下单放大并「改」→「更改」
// 2) #5 职位权限默认值与防越权：店主永开、既有/新建职位默认 false、非店主管理员无此权不可授出、店主可显式开启
// 3) #5 本桌可存酒水范围：消费已付+已出票后结+套餐拆解+赠酒+本桌在饮取酒回存，严格排除不可存商品/已退品/未出票先付单
// 4) #5 后端防绕过双拦截：无「其他存酒」严禁无桌直存/fromOrder=false/不可存商品/未出票先付/超量存酒；允许后结单可存与原瓶回存；有「其他存酒」放行；双店隔离
// 5) #2 订单报表三栏接口与口径一致：订单待收(含吧台直点，历史空态) / 订单已收(含在桌已结批次+已清台已付单，未回款挂账打标不混实收) / 已清台(仅 open_key==null 整单) + 金额遮罩脱敏 + 双店隔离
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { call, createShops, addStaff, enableCreditSign, setModules, rid, addDays } from './lib.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const APP_SRC = path.resolve(__dirname, '../app/src')

const WX = 1
const CASH = 3
const PERM_DENIED = 1100007000
const PERM_GRANT_SWITCH = 1100007011
const WINE_ORDER_INVALID = 1100011008
const WINE_ORDER_PRODUCT_INVALID = 1100011009
const WINE_ORDER_EXCEEDED = 1100011010

const ok = (r, what) => {
  assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`)
  return r.data
}
const fail = (r, code, what) => {
  assert.equal(r.code, code, `${what}应返回 ${code}，实得 ${r.code} ${r.msg}`)
}
const post = (who, p, body) => call('POST', p, { ...who, body })
const put = (who, p, body) => call('PUT', p, { ...who, body })
const get = (who, p, query) => call('GET', p, { ...who, query })

let ctx, A, B
let todayA, yesterdayA
let tablesA = []
let catA
let prodWhisky, prodBeer, prodSnack, prodCombo
let waiterNoOther, staffWithOther, adminNoOther, maskedStaff

before(async () => {
  ctx = await createShops(['A', 'B'], 'v170Slice2')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'perf', 'member'], true)
  await setModules(ctx.root, B, ['wine', 'perf'], true)

  for (const shop of [A, B]) {
    ok(await put(ctx.root, '/system/tenant/update', {
      id: shop.tenantId, name: shop.name, contactName: 'v170s2测试', status: 0,
      packageId: shop.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 30,
    }), `调 ${shop.name} 账号上限`)
  }

  const areaA = ok(await post(A, '/bar/area/create', { name: '大厅' }), 'A建区域')
  tablesA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'S', start: 1, count: 10, seats: 4 }), 'A建桌台')
  catA = ok(await post(A, '/bar/category/create', { name: '洋酒与小食' }), 'A建分类')

  // 可存全部（整瓶+余瓶）
  prodWhisky = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '麦卡伦12年', price: 100000, storagePolicy: 2, canStore: true,
  }), '建可存洋酒')
  // 仅整支可存
  prodBeer = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '百威铝瓶', price: 5000, storagePolicy: 1, canStore: true,
  }), '建仅整支啤酒')
  // 明确不可存商品
  prodSnack = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '椒盐花生', price: 3000, storagePolicy: 0, canStore: false,
  }), '建不可存小食')
  // 店内套餐（含 1 支可存麦卡伦 + 1 份不可存花生）
  const skuWhisky = ok(await get(A, '/bar/product/get', { id: prodWhisky }), '查麦卡伦SKU').skus[0].id
  const skuSnack = ok(await get(A, '/bar/product/get', { id: prodSnack }), '查花生SKU').skus[0].id
  prodCombo = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '麦卡伦畅饮套餐', productType: 1, price: 102000,
    comboGroups: [
      {
        name: '固定主酒与配食', groupType: 1, pickQty: 0, sort: 0,
        items: [
          { productId: prodWhisky, skuId: skuWhisky, qty: 1, sort: 0 },
          { productId: prodSnack, skuId: skuSnack, qty: 1, sort: 1 },
        ],
      },
    ],
  }), '建含可存与不可存子项套餐')

  // 先触发新店默认预置岗位种子（店长/调酒师/服务员），以便后续验证既有预置岗位 tableWineStoreOther 恒为 false
  ok(await get(A, '/bar/staff/position-list'), 'A初始化预置岗位')

  waiterNoOther = await addStaff(A, '普通服务员', { canGift: true, canVoid: true, canCash: true })
  staffWithOther = await addStaff(A, '授权存酒员', {
    canGift: true, canCash: true,
    extPerms: { tableWineStore: true, tableWineStoreOther: true },
  })
  adminNoOther = await addStaff(A, '无其他存酒管理员', { canAdmin: true, canCash: true })
  maskedStaff = await addStaff(A, '遮罩员工', {
    canCash: true,
    extPerms: { hideOrderAmount: true, hideTableCardAmount: true },
  })
  await enableCreditSign(A, waiterNoOther, 500000)

  const meA = ok(await get(A, '/bar/shop/me'), 'A查me')
  todayA = meA.bizDate
  yesterdayA = addDays(todayA, -1)
})

after(async () => {
  await ctx?.cleanup()
})

test('1) 前端静态契约：#5 存取酒其他存酒权限与桌台选酒双态 + #2 订单报表三栏默认已收与详情更改放大', () => {
  // #5：类型与职位管理权限项
  const sessionTs = fs.readFileSync(path.join(APP_SRC, 'utils/session.ts'), 'utf8')
  assert.match(sessionTs, /tableWineStoreOther\??:\s*boolean/, '#5: session.ts ExtPerms 须声明 tableWineStoreOther')

  const staffApi = fs.readFileSync(path.join(APP_SRC, 'sub-manage/api/staff.ts'), 'utf8')
  assert.match(staffApi, /tableWineStoreOther\??:\s*boolean/, '#5: sub-manage/api/staff.ts ExtPermsDTO 须声明 tableWineStoreOther')

  const staffVue = fs.readFileSync(path.join(APP_SRC, 'sub-manage/staff/index.vue'), 'utf8')
  assert.match(staffVue, /key:\s*'tableWineStoreOther',\s*label:\s*'其他存酒'/, '#5: 职位管理存取酒分组须新增「其他存酒」')
  assert.match(staffVue, /tableWineStoreOther:\s*!!ex\.tableWineStoreOther/, '#5: 编辑老职位时 tableWineStoreOther 须默认 false（!!ex.tableWineStoreOther）')

  // #5：桌台详情空态自绘确认框（禁 uni.showModal）与无权 Toast
  const tdVue = fs.readFileSync(path.join(APP_SRC, 'v62/overlays/TableDetailSheet.vue'), 'utf8')
  assert.match(tdVue, /data-qa="td-store-other-confirm"/, '#5: TableDetailSheet 须内置自绘暗黑确认框询问是否进入其他存酒')
  assert.match(tdVue, /当前桌台暂无可存酒水，是否进入其他存酒/, '#5: TableDetailSheet 确认框文案须与规格一致')
  assert.match(tdVue, /当前桌台没有可存酒水/, '#5: TableDetailSheet 无其他存酒权限时须提示「当前桌台没有可存酒水」')

  // #5：选酒界面默认本桌可存 + 顶部「其他存酒」按钮受权限控制
  const ordVue = fs.readFileSync(path.join(APP_SRC, 'v62/views/OrderingView.vue'), 'utf8')
  assert.match(ordVue, /data-qa="ord-store-other-btn"/, '#5: OrderingView 存酒选品顶部须增加「其他存酒」按钮')
  assert.match(ordVue, /tableWineStoreOther/, '#5: OrderingView「其他存酒」按钮须受 tableWineStoreOther 权限控制')

  // #5：NewLockerModal 与 LockersView 收口无权直存与全店选酒旁路
  const nlVue = fs.readFileSync(path.join(APP_SRC, 'v62/overlays/NewLockerModal.vue'), 'utf8')
  assert.match(nlVue, /tableWineStoreOther/, '#5: NewLockerModal 须受 tableWineStoreOther 控制吧台直存与全店选酒入口')
  const lockersVue = fs.readFileSync(path.join(APP_SRC, 'v62/views/LockersView.vue'), 'utf8')
  assert.match(lockersVue, /tableWineStoreOther/, '#5: LockersView 顶栏「+ 存酒」须受 tableWineStoreOther 控制')

  // #2：OrdersView 顶部精简上移 + 三栏默认停在「订单已收」+ 去重复「待收款」筛选项
  const ordersVue = fs.readFileSync(path.join(APP_SRC, 'v62/views/OrdersView.vue'), 'utf8')
  assert.match(ordersVue, /data-qa="orders-bizdate-label"/, '#2: OrdersView 顶部须保留小字营业日标签')
  assert.doesNotMatch(ordersVue, /data-qa="orders-unpaid-pill"/, '#2: OrdersView 顶部必须移除原橙色待收款胶囊')
  assert.doesNotMatch(ordersVue, /fmt\(sum\)/, '#2: OrdersView 顶部必须移除原大金额 sum')
  assert.match(ordersVue, /data-qa="orders-tab-pending"[^>]*>[\s\S]*?订单待收/, '#2: OrdersView 须包含「订单待收」栏')
  assert.match(ordersVue, /data-qa="orders-tab-paid"[^>]*>[\s\S]*?订单已收/, '#2: OrdersView 须包含「订单已收」栏')
  assert.match(ordersVue, /data-qa="orders-tab-cleared"[^>]*>[\s\S]*?已清台/, '#2: OrdersView 须包含「已清台」栏')
  assert.match(ordersVue, /activeTab\s*=\s*ref<[^>]+>\('paid'\)/, '#2: OrdersView 三栏默认必须停在「订单已收」(paid)')
  assert.doesNotMatch(ordersVue, /key:\s*'unpaid',\s*label:\s*'待收款'/, '#2: 原筛选面板须移除重复的「待收款」状态项避免冲突')

  // #2：OrderDetailModal 营销/下单人排放大且「改」→「更改」
  const odVue = fs.readFileSync(path.join(APP_SRC, 'v62/overlays/OrderDetailModal.vue'), 'utf8')
  assert.match(odVue, /data-qa="od-edit-staff-btn"[\s\S]*?更改/, '#2: OrderDetailModal 营销「改」须改为「更改」')
  assert.match(odVue, /data-qa="od-edit-orderedby-btn"[\s\S]*?更改/, '#2: OrderDetailModal 下单人「改」须改为「更改」')
  assert.doesNotMatch(odVue, /class="od-edit-tag">改</, '#2: OrderDetailModal 不得残留小号「改」字')
})

test('2) #5 职位「其他存酒」权限默认值与防越权校验（店主永开、老/新职位默认 false、禁超权授出）', async () => {
  const meOwner = ok(await get(A, '/bar/shop/me'), '店主查me')
  assert.equal(meOwner.perms.extPerms.tableWineStoreOther, true, '店主 tableWineStoreOther 必须恒为 true')

  const meWaiter = ok(await get(waiterNoOther, '/bar/shop/me'), '普通员工查me')
  assert.equal(meWaiter.perms.extPerms.tableWineStoreOther, false, '新建普通职位 tableWineStoreOther 默认必须为 false')

  const meWithOther = ok(await get(staffWithOther, '/bar/shop/me'), '已授权员工查me')
  assert.equal(meWithOther.perms.extPerms.tableWineStoreOther, true, '店主显式开启后 tableWineStoreOther 应为 true')

  // 检查默认预设岗位（服务员/店长）升级后也默认为 false
  const positions = ok(await get(A, '/bar/staff/position-list'), '查岗位列表')
  const presetWaiter = positions.find((p) => p.name === '服务员')
  const presetMgr = positions.find((p) => p.name === '店长')
  assert.ok(presetWaiter, '应存在预设服务员岗位')
  assert.equal(presetWaiter.extPerms.tableWineStoreOther, false, '既有老职位(服务员) tableWineStoreOther 必须默认为 false')
  if (presetMgr) {
    assert.equal(presetMgr.extPerms.tableWineStoreOther, false, '既有老职位(店长) tableWineStoreOther 必须默认为 false')
  }

  // 防越权：无 tableWineStoreOther 的管理员，不能创建或修改职位把 tableWineStoreOther 打开
  fail(await post(adminNoOther, '/bar/staff/position-create', {
    name: '越权存酒岗',
    canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false,
    canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { tableWineStore: true, tableWineStoreOther: true },
  }), PERM_GRANT_SWITCH, '无其他存酒权限管理员严禁授出 tableWineStoreOther')
})

test('3) #5 本桌可存酒水范围：后结可存 + 已付可存 + 套餐拆解 + 赠酒 + 在桌取酒回存；排除不可存/已退/未出票先付', async () => {
  // 先由店主预存 1 瓶洋酒并取出到 T1 桌饮用（模拟本桌取酒未归柜）
  const [preWineId] = ok(await post(A, '/bar/wine/store', {
    productId: prodWhisky, customerName: '老客林总', customerPhone: '13800138111',
    remain: 60, count: 1, locker: 'V01', days: 30, requestId: rid(),
  }), '店主预存老酒')

  const o1 = ok(await post(waiterNoOther, '/bar/order/open', { tableId: tablesA[0], guests: 4 }), '开台S1')
  // Batch 1（后结已出票未付款）：2 瓶麦卡伦 + 2 份不可存花生
  ok(await post(waiterNoOther, '/bar/order/place', {
    orderId: o1, requestId: rid(),
    items: [
      { productId: prodWhisky, quantity: 2 },
      { productId: prodSnack, quantity: 2 },
    ],
  }), 'S1后结下单')
  // Batch 2（先付未出票 prepayPending=true）：3 支百威铝瓶（未付款前绝不可存）
  ok(await post(waiterNoOther, '/bar/order/place', {
    orderId: o1, prepay: true, requestId: rid(),
    items: [{ productId: prodBeer, quantity: 3 }],
  }), 'S1先付未结下单')
  // Batch 3（赠送单）：送 1 瓶麦卡伦
  ok(await post(waiterNoOther, '/bar/order/place-gift', {
    orderId: o1, reason: '熟客赠饮', requestId: rid(),
    items: [{ productId: prodWhisky, quantity: 1 }],
  }), 'S1赠1瓶麦卡伦')
  // Batch 4（后结套餐）：1 套麦卡伦畅饮套餐（拆出 1 瓶可存麦卡伦 + 1 份不可存花生）
  ok(await post(waiterNoOther, '/bar/order/place', {
    orderId: o1, requestId: rid(),
    items: [{ productId: prodCombo, quantity: 1 }],
  }), 'S1点套餐')

  // 退掉 1 瓶后结麦卡伦：原 2 + 赠 1 + 套餐 1 - 退 1 = 3 瓶可存
  const det1 = ok(await get(waiterNoOther, '/bar/order/get', { id: o1 }), '查S1明细')
  const firstWhiskyItem = det1.batches[0].items.find((it) => it.productId === prodWhisky)
  ok(await post(waiterNoOther, '/bar/order/void-item', {
    itemId: firstWhiskyItem.id, quantity: 1, reason: '减1瓶', requestId: rid(),
  }), '退1瓶麦卡伦')

  // 取老酒到 S1 桌饮用
  ok(await post(waiterNoOther, '/bar/wine/use-at', { id: preWineId, orderId: o1 }), '取老酒到S1桌')

  // 查本桌可存列表（先付未结百威绝不可出现，不可存花生绝不可出现，在桌取酒必须出现）
  const oiBeforePay = ok(await get(waiterNoOther, '/bar/wine/order-items', { orderId: o1 }), '查S1可存酒水')
  assert.equal(oiBeforePay.canStoreOther, false, '普通服务员 canStoreOther 应为 false')
  assert.equal(oiBeforePay.hasStorable, true, 'S1 有可存酒水')
  const wWhisky = oiBeforePay.products.find((p) => p.productId === prodWhisky)
  assert.ok(wWhisky, '后结+赠酒+套餐拆出的麦卡伦必须出现在本桌可存列表')
  assert.equal(wWhisky.quantity, 3, `麦卡伦可存总数应为 3（2+1+1-1），实得 ${wWhisky.quantity}`)
  assert.equal(wWhisky.left, 3, '麦卡伦剩余可存数应为 3')
  assert.equal(wWhisky.storagePolicy, 2, '麦卡伦 storagePolicy 应透出 2')
  assert.ok(!oiBeforePay.products.some((p) => p.productId === prodSnack), '不可存商品(花生)绝不可出现在本桌可存列表')
  assert.ok(!oiBeforePay.products.some((p) => p.productId === prodBeer), '未出票先付单(百威)绝不可出现在本桌可存列表')
  assert.ok(!oiBeforePay.products.some((p) => p.productId === prodCombo), '套餐父壳绝不可出现在本桌可存列表')
  assert.ok(Array.isArray(oiBeforePay.inUseWines) && oiBeforePay.inUseWines.some((w) => w.wineId === preWineId && w.remain === 60),
    '本桌已取酒未归柜酒水必须出现在 inUseWines 中供原瓶回存')

  // 无「其他存酒」权限员工：严禁存未出票先付百威、严禁存不可存花生、严禁无桌直存、严禁 store-batch 伪造 fromOrder=false
  fail(await post(waiterNoOther, '/bar/wine/store', {
    productId: prodWhisky, customerName: '张三', customerPhone: '13800138222', remain: 100, count: 1, requestId: rid(),
  }), PERM_DENIED, '无其他存酒权限严禁无桌直存(/store)')
  fail(await post(waiterNoOther, '/bar/wine/store-batch', {
    customerName: '张三', customerPhone: '13800138222',
    items: [{ productId: prodWhisky, count: 1, remain: 100 }], requestId: rid(),
  }), PERM_DENIED, '无其他存酒权限严禁无桌批量直存(/store-batch)')
  fail(await post(waiterNoOther, '/bar/wine/store-batch', {
    orderId: o1, customerName: '张三', customerPhone: '13800138222',
    items: [{ productId: prodWhisky, count: 1, fromOrder: false, remain: 100 }], requestId: rid(),
  }), PERM_DENIED, '无其他存酒权限严禁传 fromOrder=false 绕过本桌校验')
  fail(await post(waiterNoOther, '/bar/wine/store', {
    orderId: o1, productId: prodSnack, customerName: '张三', customerPhone: '13800138222', remain: 100, count: 1, requestId: rid(),
  }), WINE_ORDER_PRODUCT_INVALID, '不可存商品(花生)严禁从桌台存入')
  fail(await post(waiterNoOther, '/bar/wine/store', {
    orderId: o1, productId: prodBeer, customerName: '张三', customerPhone: '13800138222', remain: 100, count: 1, requestId: rid(),
  }), WINE_ORDER_PRODUCT_INVALID, '未出票先付单(百威)严禁提前存酒')

  // 无「其他存酒」权限员工：后结单可存酒水（麦卡伦）在余量内可正常存 2 支；再超量存 2 支（剩 1 支）必须拦截！
  const stored2 = ok(await post(waiterNoOther, '/bar/wine/store-batch', {
    orderId: o1, customerName: '王总', customerPhone: '13800138222',
    items: [{ productId: prodWhisky, count: 2, fromOrder: true, remain: 100 }], requestId: rid(),
  }), '无其他存酒员工允许存本桌后结麦卡伦 2 支')
  assert.equal(stored2.length, 2)
  fail(await post(waiterNoOther, '/bar/wine/store-batch', {
    orderId: o1, customerName: '王总', customerPhone: '13800138222',
    items: [{ productId: prodWhisky, count: 2, fromOrder: true, remain: 100 }], requestId: rid(),
  }), WINE_ORDER_EXCEEDED, '超本桌剩余可存数量(仅剩1支却存2支)必须拦截')

  // 无「其他存酒」权限员工：跨桌或不带 orderId 回存必须被拦截（Helium P1-7），带本桌开台 orderId 正常回柜
  fail(await post(waiterNoOther, '/bar/wine/return-locker', {
    id: preWineId, remain: 50, locker: 'V01', requestId: rid(),
  }), PERM_DENIED, '无其他存酒权限员工不带 orderId 回存必须被拦截')
  fail(await post(waiterNoOther, '/bar/wine/return-locker', {
    id: preWineId, orderId: 99999999, remain: 50, locker: 'V01', requestId: rid(),
  }), PERM_DENIED, '无其他存酒权限员工传错 orderId 跨桌回存必须被拦截')
  ok(await post(waiterNoOther, '/bar/wine/return-locker', {
    id: preWineId, orderId: o1, remain: 50, locker: 'V01', requestId: rid(),
  }), '普通员工带本桌 orderId 允许将本桌在饮取酒原瓶回存')
  const oiAfterReturn = ok(await get(waiterNoOther, '/bar/wine/order-items', { orderId: o1 }), '回存后再查S1可存')
  assert.equal(oiAfterReturn.inUseWines.length, 0, '原瓶回存后 inUseWines 清空')
  assert.equal(oiAfterReturn.products.find((p) => p.productId === prodWhisky).left, 1, '麦卡伦剩余可存数应降至 1')

  // 付清先付批次（百威 3 支）后，百威立即可存！
  const prepayBatch = det1.batches.find((b) => b.prepayPending)
  const beerItem = prepayBatch.items.find((it) => it.productId === prodBeer)
  ok(await post(waiterNoOther, '/bar/pay/pay-items', {
    orderId: o1, method: CASH, itemIds: [beerItem.id], requestId: rid(),
  }), '现金付清先付百威批次')
  const oiAfterPay = ok(await get(waiterNoOther, '/bar/wine/order-items', { orderId: o1 }), '先付单付清后再查可存')
  const wBeer = oiAfterPay.products.find((p) => p.productId === prodBeer)
  assert.ok(wBeer && wBeer.left === 3 && wBeer.storagePolicy === 1, '先付批次付清后百威立即可存 3 支')

  // 有「其他存酒」权限的员工：允许无桌直存 & 允许在桌台选全店任意酒水(fromOrder=false)
  const [otherDirect] = ok(await post(staffWithOther, '/bar/wine/store', {
    productId: prodWhisky, customerName: '自带客', customerPhone: '13800138333', remain: 100, count: 1, requestId: rid(),
  }), '拥有其他存酒权限员工允许无桌直存')
  assert.ok(otherDirect > 0)
  const otherOnTable = ok(await post(staffWithOther, '/bar/wine/store-batch', {
    orderId: o1, customerName: '桌台他酒客', customerPhone: '13800138334',
    items: [{ productId: prodBeer, count: 1, fromOrder: false, remain: 100 }], requestId: rid(),
  }), '拥有其他存酒权限员工允许在桌台存其他酒水')
  assert.equal(otherOnTable.length, 1)

  // 只点不可存花生的桌台：hasStorable === false
  const oSnackOnly = ok(await post(waiterNoOther, '/bar/order/open', { tableId: tablesA[1], guests: 2 }), '开台S2')
  ok(await post(waiterNoOther, '/bar/order/place', {
    orderId: oSnackOnly, requestId: rid(), items: [{ productId: prodSnack, quantity: 2 }],
  }), 'S2仅点不可存花生')
  const oiSnack = ok(await get(waiterNoOther, '/bar/wine/order-items', { orderId: oSnackOnly }), '查S2可存')
  assert.equal(oiSnack.products.length, 0)
  assert.equal(oiSnack.inUseWines.length, 0)
  assert.equal(oiSnack.hasStorable, false, '仅点不可存商品桌台 hasStorable 必须为 false')

  // 双店隔离：B 店不可查或存 A 店订单
  fail(await get(B, '/bar/wine/order-items', { orderId: o1 }), WINE_ORDER_INVALID, 'B店不可查A店订单可存酒水')
  fail(await post(B, '/bar/wine/store-batch', {
    orderId: o1, customerName: '跨店', customerPhone: '13800138999',
    items: [{ productId: prodWhisky, count: 1, fromOrder: true, remain: 100 }], requestId: rid(),
  }), WINE_ORDER_INVALID, 'B店不可往A店订单存酒')
})

test('4) #2 订单报表三栏接口与口径一致：订单待收 / 订单已收 / 已清台 + 挂账隔离 + 历史空态 + 遮罩脱敏 + 双店隔离', async () => {
  // 关闭自动清台，以便制造「已结清但在桌未清台」测试场景
  ok(await post(A, '/bar/shop-setting/params', { autoClearAfterPay: false }), '关闭自动清台')

  // 场景 A：桌 S3 进行中（Batch 1 微信按品已付 ¥1000，Batch 2 后结未付 ¥50）
  const oS3 = ok(await post(waiterNoOther, '/bar/order/open', { tableId: tablesA[2], guests: 2, staffId: waiterNoOther.userId }), '开台S3')
  ok(await post(waiterNoOther, '/bar/order/place', {
    orderId: oS3, requestId: rid(), items: [{ productId: prodWhisky, quantity: 1 }],
  }), 'S3第1轮麦卡伦')
  const detS3b1 = ok(await get(waiterNoOther, '/bar/order/get', { id: oS3 }), '查S3第1轮')
  const s3Item1 = detS3b1.batches[0].items[0].id
  const s3Pay1 = ok(await post(waiterNoOther, '/bar/pay/pay-items', {
    orderId: oS3, method: WX, itemIds: [s3Item1], requestId: rid(),
  }), 'S3第1轮微信按品付')
  ok(await post(A, '/bar/pay/fake-confirm', { id: s3Pay1 }), '模拟微信到账')
  ok(await post(waiterNoOther, '/bar/order/place', {
    orderId: oS3, requestId: rid(), items: [{ productId: prodBeer, quantity: 1 }],
  }), 'S3第2轮百威未付')

  // 场景 B：桌 S4 已现金结清 ¥100，留在桌上未清台（open_key != null）
  const oS4 = ok(await post(waiterNoOther, '/bar/order/open', { tableId: tablesA[3], guests: 2 }), '开台S4')
  ok(await post(waiterNoOther, '/bar/order/place', {
    orderId: oS4, requestId: rid(), items: [{ productId: prodBeer, quantity: 2 }],
  }), 'S4点2支百威')
  ok(await post(waiterNoOther, '/bar/pay/pay', {
    orderId: oS4, method: CASH, amount: 10000, clearTable: false, requestId: rid(),
  }), 'S4现金结清留桌')

  // 场景 C：桌 S5 微信结清 ¥150 且已清台离桌（open_key == null）
  const oS5 = ok(await post(waiterNoOther, '/bar/order/open', { tableId: tablesA[4], guests: 3 }), '开台S5')
  ok(await post(waiterNoOther, '/bar/order/place', {
    orderId: oS5, requestId: rid(), items: [{ productId: prodBeer, quantity: 3 }],
  }), 'S5点3支百威')
  const s5Pay = ok(await post(waiterNoOther, '/bar/pay/pay', {
    orderId: oS5, method: WX, amount: 15000, clearTable: true, requestId: rid(),
  }), 'S5微信结清并清台')
  ok(await post(A, '/bar/pay/fake-confirm', { id: s5Pay }), '模拟S5到账并清台')

  // 场景 D：桌 S6 未回款挂账 ¥200 且清台离桌
  const oS6 = ok(await post(waiterNoOther, '/bar/order/open', { tableId: tablesA[5], guests: 2 }), '开台S6')
  ok(await post(waiterNoOther, '/bar/order/place', {
    orderId: oS6, requestId: rid(), items: [{ productId: prodBeer, quantity: 4 }],
  }), 'S6点4支百威')
  ok(await post(waiterNoOther, '/bar/pay/credit-sign', {
    orderId: oS6, creditStaffUserId: waiterNoOther.userId, signer: '李总', clearTable: false, requestId: rid(),
  }), 'S6挂账')
  ok(await post(waiterNoOther, '/bar/order/clear', { orderId: oS6 }), 'v1.7.0 #6：挂账永不自动清台，手动清台S6')

  // 场景 E：吧台直点未结单 ¥60
  const quickRes = ok(await post(waiterNoOther, '/bar/order/quick-place', {
    items: [{ productId: prodSnack, quantity: 2 }], requestId: rid(),
  }), '吧台直点下单')
  const oQuick = quickRes.orderId

  // 查当日三栏报表
  const rpt = ok(await get(A, '/bar/order/report-tabs'), '查当日订单三栏报表')
  assert.equal(rpt.bizDate, todayA)
  assert.equal(rpt.isCurrentBizDay, true)

  // 1) 订单待收：必含 S3 第2轮未付(5000分) + 吧台直点未结单(6000分)，不含 S3 第1轮、S4、S5、S6
  const pS3 = rpt.pendingItems.filter((x) => x.orderId === oS3)
  assert.equal(pS3.length, 1, 'S3仅第2轮未付应进订单待收')
  assert.equal(pS3[0].unpaidAmount, 5000)
  assert.equal(pS3[0].paidAmount, 0, 'L3 Helium NEW-P1-1：S3第1轮已付100000绝不可串加到第2轮未付卡的 paidAmount')
  assert.equal(pS3[0].batchNo, 2)
  const pQuick = rpt.pendingItems.find((x) => x.orderId === oQuick)
  assert.ok(pQuick && pQuick.quickOrder === true && pQuick.unpaidAmount === 6000, '吧台直点未结单必须进订单待收')
  assert.ok(!rpt.pendingItems.some((x) => x.orderId === oS4 || x.orderId === oS5 || x.orderId === oS6), '已结单不得进入订单待收')

  // 2) 订单已收：必含 S3 第1轮在桌已付(100000分) + S4 在桌已结(10000分) + S5 已清台已付(15000分) + S6 未回款挂账(20000分, creditUnpaid=true, countedInRevenue=false)
  const dS3 = rpt.paidItems.filter((x) => x.orderId === oS3)
  assert.equal(dS3.length, 1, 'S3在桌已付第1轮必须进订单已收')
  assert.equal(dS3[0].batchNo, 1)
  assert.equal(dS3[0].amount, 100000)
  assert.equal(dS3[0].onTable, true)
  assert.equal(dS3[0].cleared, false)
  assert.equal(dS3[0].countedInRevenue, true)

  const dS4 = rpt.paidItems.find((x) => x.orderId === oS4)
  assert.ok(dS4 && dS4.amount === 10000 && dS4.cleared === false && dS4.onTable === true, 'S4在桌未清台已结单必须进订单已收')
  assert.equal(dS4.canEditAttribution, true, 'L3 P1-5/P1-3：在桌未清台已结单 paidItems 须直接透出 canEditAttribution=true')
  assert.equal(dS4.tag, '在桌已收', 'L3 Carbon P2-1：在桌已结统一标为「在桌已收」防与前端双标冲突')

  const dS5 = rpt.paidItems.find((x) => x.orderId === oS5)
  assert.ok(dS5 && dS5.amount === 15000 && dS5.cleared === true && dS5.countedInRevenue === true, 'S5已清台已付单必须进订单已收')

  const dS6 = rpt.paidItems.find((x) => x.orderId === oS6)
  assert.ok(dS6, 'S6未回款挂账单必须进订单已收')
  assert.equal(dS6.creditUnpaid, true, 'S6未回款挂账单必须打 creditUnpaid=true')
  assert.equal(dS6.creditAmount, 20000)
  assert.equal(dS6.tag, '挂账', 'S6未回款挂账单必须明确打「挂账」标签')
  assert.equal(dS6.countedInRevenue, false, '未回款挂账单绝不可混入营业实收口径')
  assert.ok(!rpt.paidItems.some((x) => x.orderId === oQuick), '未付吧台直点单不得进订单已收')

  // 3) 已清台：仅含 open_key == null 的已清台整单（S5、S6），严禁含仍在桌的 S3、S4
  assert.ok(rpt.clearedOrders.some((x) => x.id === oS5 && x.cleared === true), 'S5已清台整单必在已清台栏')
  assert.ok(rpt.clearedOrders.some((x) => x.id === oS6 && x.cleared === true), 'S6已清台整单必在已清台栏')
  assert.ok(!rpt.clearedOrders.some((x) => x.id === oS3 || x.id === oS4), '未清台桌台(S3/S4)绝不可进入已清台栏')

  // closed-list 也必须同步透出 cleared 标记
  const closedList = ok(await get(A, '/bar/order/closed-list'), '查closed-list')
  const clS4 = closedList.find((x) => x.id === oS4 && x.kind === 'settle' && !x.reopened)
  const clS5 = closedList.find((x) => x.id === oS5 && x.kind === 'settle' && !x.reopened)
  assert.equal(clS4.cleared, false, 'closed-list 中留桌已结单 cleared 必须为 false')
  assert.equal(clS5.cleared, true, 'closed-list 中已清台单 cleared 必须为 true')

  // S4 清台后，立即迁入已清台栏
  ok(await post(waiterNoOther, '/bar/order/clear', { orderId: oS4 }), '清台S4')
  const rptAfterClear = ok(await get(A, '/bar/order/report-tabs'), '清台后再查三栏')
  assert.ok(rptAfterClear.clearedOrders.some((x) => x.id === oS4 && x.cleared === true), 'S4清台后应立即进入已清台栏')

  // 4) 历史营业日：订单待收必须为空态
  const rptHist = ok(await get(A, '/bar/order/report-tabs', { date: yesterdayA }), '查昨日三栏')
  assert.equal(rptHist.isCurrentBizDay, false)
  assert.equal(rptHist.pendingItems.length, 0, '历史营业日订单待收必须为空态')

  // 5) 金额遮罩员工脱敏
  const rptMasked = ok(await get(maskedStaff, '/bar/order/report-tabs'), '遮罩员工查三栏')
  assert.ok(rptMasked.pendingItems.length > 0 && rptMasked.pendingItems.every((x) => x.amountMasked === true && x.unpaidAmount === 0 && x.amount === 0),
    '遮罩员工 pendingItems 所有金额必须归零脱敏')
  assert.ok(rptMasked.paidItems.length > 0 && rptMasked.paidItems.every((x) => x.amountMasked === true && x.amount === 0 && x.paidAmount === 0 && x.creditAmount === 0 && (x.payDetails || []).length === 0),
    '遮罩员工 paidItems 所有金额与支付明细必须归零脱敏')
  assert.ok(rptMasked.clearedOrders.length > 0 && rptMasked.clearedOrders.every((x) => x.amountMasked === true && x.amount === 0 && x.payAmount === 0),
    '遮罩员工 clearedOrders 所有金额必须归零脱敏')

  // 6) 双店隔离：B 店三栏均不含 A 店订单
  const rptB = ok(await get(B, '/bar/order/report-tabs'), 'B店查三栏')
  assert.equal(rptB.pendingItems.length, 0)
  assert.equal(rptB.paidItems.length, 0)
  assert.equal(rptB.clearedOrders.length, 0)
})

test('5) L3 双红队对抗回归：Carbon P0-1(历史清台单/直点单盗存 + 仅整支散杯SKU) + P1-4(其他存酒拦不可存/套餐) + Helium/Carbon P0-1/P0-2(多批券汇总/券不入amount/在桌预收款)', async () => {
  // 5.1 Carbon P0-1a：已清台离桌历史单 & 吧台直点单，无 tableWineStoreOther 严禁查 order-items 或 store/store-batch 盗用额度
  const oCleared = ok(await post(A, '/bar/order/open', { tableId: tablesA[6], guests: 2 }), '开台S7')
  ok(await post(A, '/bar/order/place', { orderId: oCleared, requestId: rid(), items: [{ productId: prodWhisky, quantity: 1 }] }), 'S7点1瓶麦卡伦')
  ok(await post(A, '/bar/pay/pay', { orderId: oCleared, method: CASH, amount: 100000, clearTable: true, requestId: rid() }), 'S7结清并清台')

  fail(await get(waiterNoOther, '/bar/wine/order-items', { orderId: oCleared }), PERM_DENIED, 'Carbon P0-1a：无其他存酒权严禁查已清台历史单可存酒')
  fail(await post(waiterNoOther, '/bar/wine/store', {
    orderId: oCleared, productId: prodWhisky, customerName: '盗存客', customerPhone: '13800138701', remain: 100, count: 1, requestId: rid(),
  }), PERM_DENIED, 'Carbon P0-1a：无其他存酒权严禁借已清台历史单存酒')
  fail(await post(waiterNoOther, '/bar/wine/store-batch', {
    orderId: oCleared, customerName: '盗存客', customerPhone: '13800138702',
    items: [{ productId: prodWhisky, count: 1, fromOrder: true, remain: 100 }], requestId: rid(),
  }), PERM_DENIED, 'Carbon P0-1a：无其他存酒权严禁借已清台历史单批量存酒')

  const quickWhisky = ok(await post(A, '/bar/order/quick-place', {
    items: [{ productId: prodWhisky, quantity: 1 }], requestId: rid(),
  }), '吧台直点1瓶麦卡伦')
  fail(await get(waiterNoOther, '/bar/wine/order-items', { orderId: quickWhisky.orderId }), PERM_DENIED, 'Carbon P0-1a：无其他存酒权严禁查吧台直点单可存酒')
  fail(await post(waiterNoOther, '/bar/wine/store', {
    orderId: quickWhisky.orderId, productId: prodWhisky, customerName: '直点客', customerPhone: '13800138703', remain: 100, count: 1, requestId: rid(),
  }), PERM_DENIED, 'Carbon P0-1a：无其他存酒权严禁借吧台直点单存酒')

  // 有 tableWineStoreOther 权限员工仍可对 7 日内已清台单补存
  ok(await get(staffWithOther, '/bar/wine/order-items', { orderId: oCleared }), '有其他存酒权员工可查7日内已清台单')
  const [okComp] = ok(await post(staffWithOther, '/bar/wine/store', {
    orderId: oCleared, productId: prodWhisky, customerName: '补存客', customerPhone: '13800138704', remain: 100, count: 1, requestId: rid(),
  }), '有其他存酒权员工可为已清台单补存')
  assert.ok(okComp > 0)

  // 5.2 Carbon P0-1b：仅整支可存(storagePolicy=1)多规格商品：点「单杯(isWholeBottle=false)」严禁兑存整支，点「整瓶(isWholeBottle=true)」放行
  const prodMultiSku = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '山崎多规格', price: 6800, storagePolicy: 1, canStore: true,
    skus: [
      { name: '单杯', unitName: '杯', price: 6800, isWholeBottle: false, isDefault: true, unitRatio: 1, sellable: true },
      { name: '整瓶', unitName: '瓶', price: 128000, isWholeBottle: true, isDefault: false, unitRatio: 1, sellable: true },
    ],
  }), '建仅整支多规格洋酒')
  const multiDet = ok(await get(A, '/bar/product/get', { id: prodMultiSku }), '查山崎多规格SKU')
  const skuCup = multiDet.skus.find((s) => s.name === '单杯')
  const skuBottle = multiDet.skus.find((s) => s.name === '整瓶')
  assert.ok(skuCup && skuBottle)

  const oSku = ok(await post(waiterNoOther, '/bar/order/open', { tableId: tablesA[7], guests: 2 }), '开台S8')
  ok(await post(waiterNoOther, '/bar/order/place', {
    orderId: oSku, requestId: rid(), items: [{ productId: prodMultiSku, skuId: skuCup.id, quantity: 2 }],
  }), 'S8点2杯散杯山崎')
  const oiCupOnly = ok(await get(waiterNoOther, '/bar/wine/order-items', { orderId: oSku }), '仅点散杯查可存')
  assert.equal(oiCupOnly.products.length, 0, 'Carbon P0-1b：仅整支商品的散杯SKU严禁进入本桌可存列表')
  assert.equal(oiCupOnly.hasStorable, false)
  fail(await post(waiterNoOther, '/bar/wine/store', {
    orderId: oSku, productId: prodMultiSku, specText: '单杯', customerName: '散杯客', customerPhone: '13800138705', remain: 100, count: 1, requestId: rid(),
  }), WINE_ORDER_PRODUCT_INVALID, 'Carbon P0-1b：点散杯严禁以整支入柜')

  ok(await post(waiterNoOther, '/bar/order/place', {
    orderId: oSku, requestId: rid(), items: [{ productId: prodMultiSku, skuId: skuBottle.id, quantity: 1 }],
  }), 'S8加点1瓶整瓶山崎')
  const oiWithBottle = ok(await get(waiterNoOther, '/bar/wine/order-items', { orderId: oSku }), '点整瓶后查可存')
  const bRow = oiWithBottle.products.find((p) => p.productId === prodMultiSku)
  assert.ok(bRow && bRow.left === 1, 'Carbon P0-1b：整瓶SKU应精准返回可存 1 支（不含2杯散杯）')
  const [storedWhole] = ok(await post(waiterNoOther, '/bar/wine/store', {
    orderId: oSku, productId: prodMultiSku, specText: bRow.specText || undefined, customerName: '整瓶客', customerPhone: '13800138706', remain: 100, count: 1, requestId: rid(),
  }), '点整瓶允许正常入柜')
  assert.ok(storedWhole > 0)

  // 5.3 Carbon P1-4a：其他存酒（无单直存）严禁存入套餐父行与不可存商品(storagePolicy=0)
  fail(await post(A, '/bar/wine/store', {
    productId: prodCombo, customerName: '直存客', customerPhone: '13800138707', remain: 100, count: 1, requestId: rid(),
  }), WINE_ORDER_PRODUCT_INVALID, 'Carbon P1-4a：其他存酒严禁存入套餐父行')
  fail(await post(A, '/bar/wine/store', {
    productId: prodSnack, customerName: '直存客', customerPhone: '13800138708', remain: 100, count: 1, requestId: rid(),
  }), WINE_ORDER_PRODUCT_INVALID, 'Carbon P1-4a：其他存酒严禁存入不可存商品(storagePolicy=0)')

  // 5.4 Helium P0-1 + Helium/Carbon P0-2：多批整单合付各绑不同门店代金券，voucherOff 精准求和（非取 max）且 paidItems.amount/paidAmount 剔除代金券对齐 clearedOrders.amount
  const vPhone = '139' + String(Date.now()).slice(-8)
  ok(await post(A, '/bar/member/topup', { phone: vPhone, name: '双券会员', principal: 10000, gift: 0, payMethod: CASH, requestId: rid() }), '开会员卡')
  const vCard = ok(await get(A, '/bar/member/find', { phone: vPhone }), '查会员')
  const tpl30 = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '30元代金券', couponType: 2, totalStock: 50, faceValue: 3000,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 0, thresholdAmount: 0, maxPerTable: 5,
    allowCashier: true, allowWaiter: true, allowScan: true, enabled: true,
  }), '建30元券')
  const tpl40 = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '40元代金券', couponType: 2, totalStock: 50, faceValue: 4000,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 0, thresholdAmount: 0, maxPerTable: 5,
    allowCashier: true, allowWaiter: true, allowScan: true, enabled: true,
  }), '建40元券')
  ok(await post(A, '/bar/member/coupon-issue', { cardId: vCard.id, items: [{ templateId: tpl30, quantity: 1 }, { templateId: tpl40, quantity: 1 }], reason: 'L3双券测试', requestId: rid() }), '发双券')
  const coupons = ok(await get(A, '/bar/member/coupons', { phone: vPhone }), '查券')
  const c30 = coupons.find((c) => c.faceValue === 3000)
  const c40 = coupons.find((c) => c.faceValue === 4000)

  const oVoucher = ok(await post(A, '/bar/order/open', { tableId: tablesA[8], guests: 2 }), '开台S9测双券多批合付')
  ok(await post(A, '/bar/order/place', { orderId: oVoucher, requestId: rid(), items: [{ productId: prodBeer, quantity: 2 }] }), 'S9批1点100元')
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oVoucher, codes: [c30.code], confirmOverflow: false }), 'S9核销30元券')
  ok(await post(A, '/bar/order/place', { orderId: oVoucher, requestId: rid(), items: [{ productId: prodBeer, quantity: 2 }] }), 'S9批2点100元')
  ok(await post(A, '/bar/member/coupon-redeem-voucher-batch', { orderId: oVoucher, codes: [c40.code], confirmOverflow: false }), 'S9核销40元券')
  // 200元消费 - 30元券 - 40元券 = 130元微信实付并清台
  const pV = ok(await post(A, '/bar/pay/pay', { orderId: oVoucher, method: WX, amount: 13000, clearTable: true, requestId: rid() }), 'S9微信实付130清台')
  ok(await post(A, '/bar/pay/fake-confirm', { id: pV }), '确认S9微信到账')

  // 5.5 Carbon P1-1 / Helium P1-6：在桌 STATUS_OPEN 订单整单预收部分现金（¥50 / ¥100），在「订单待收」显示已付 5000 且在「订单已收」可见在桌预收 5000
  const oPartial = ok(await post(A, '/bar/order/open', { tableId: tablesA[9], guests: 2 }), '开台S10测在桌整单预收')
  ok(await post(A, '/bar/order/place', { orderId: oPartial, requestId: rid(), items: [{ productId: prodBeer, quantity: 2 }] }), 'S10点100元')
  ok(await post(A, '/bar/pay/pay', { orderId: oPartial, method: CASH, amount: 5000, clearTable: false, requestId: rid() }), 'S10先收50元整单现金预收')

  const rptL3 = ok(await get(A, '/bar/order/report-tabs'), 'L3核验三栏报表')
  const vPaidRows = rptL3.paidItems.filter((x) => x.orderId === oVoucher)
  const vCleared = rptL3.clearedOrders.find((x) => x.id === oVoucher)
  assert.ok(vPaidRows.length === 2 && vCleared, 'S9双批次必进订单已收且整单进已清台')
  assert.equal(vCleared.amount, 13000, '已清台金额为实付13000分（不含7000分门店代金券）')
  assert.equal(vPaidRows.reduce((s, r) => s + r.voucherOff, 0), 7000, 'Helium P0-1：多批合付双券 voucherOff 之和必精准等于 7000（绝非取 max=4000）')
  assert.equal(vPaidRows.reduce((s, r) => s + r.amount, 0), 13000, 'Helium/Carbon P0-2：订单已收两批 amount 之和必精准对齐已清台 13000（绝不含门店代金券）')
  assert.equal(vPaidRows.reduce((s, r) => s + r.paidAmount, 0), 13000, 'Helium/Carbon P0-2：订单已收 paidAmount 之和必精准等于实收 13000')
  assert.equal(vPaidRows.reduce((s, r) => s + r.revenueAmount, 0), 13000, 'Helium P2-7：revenueAmount 守恒等于 13000')

  const pPart = rptL3.pendingItems.find((x) => x.orderId === oPartial)
  assert.ok(pPart && pPart.unpaidAmount === 5000 && pPart.paidAmount === 5000, 'Carbon P1-1：在桌部分预收在订单待收必须正确回显 paidAmount=5000')
  const dPart = rptL3.paidItems.find((x) => x.orderId === oPartial)
  assert.ok(dPart && dPart.tag === '在桌预收' && dPart.amount === 5000 && dPart.countedInRevenue === true, 'Carbon P1-1：在桌整单预收 5000 分必须进入订单已收绝不漏账')
})
