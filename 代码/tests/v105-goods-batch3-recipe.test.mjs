// v1.0.5 Batch 3 商品做法管理与快照加价回归测试
// 覆盖：做法组CRUD与单选默认校验 + 按分组关联商品(1A零小料污染) + 下单权威加价(qty×extra) + 暗场默认项自动填充
//      + 必选/单选/跨商品跨店伪造拦截 + samePlace指纹 + 改价删组历史快照零漂移 + 超额赠含加价 + 销量统计聚合 + 客人端露出与校验
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

let ctx, A, B
const catA = {}
const catB = {}
const T = {}
let waiterA
let qrTokenG1 = ''

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const del = (who, path, query) => call('DELETE', path, { ...who, query })
const get = (who, path, query) => call('GET', path, { ...who, query })

before(async () => {
  ctx = await createShops(['A', 'B'], 'v105做法Batch3测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'perf', 'member'])
  catA.cocktail = ok(await post(A, '/bar/category/create', { name: '特调' }), 'A建特调分类')
  catB.cocktail = ok(await post(B, '/bar/category/create', { name: '特调' }), 'B建特调分类')
  const areaA = ok(await post(A, '/bar/area/create', { name: '大厅' }), 'A建大厅')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'R', start: 1, count: 4, seats: 4 }), 'A建4桌')
  ids.forEach((id, i) => { T['R' + (i + 1)] = id })
  const tables = ok(await get(A, '/bar/table/list'), '查桌台')
  qrTokenG1 = tables.find((x) => x.id === T.R1).qrToken
  waiterA = await addStaff(A, '做法测试服务员', '服务员')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('1) 做法组CRUD校验 + 单选默认上限 + 按分组关联商品(1A零小料污染) + 权限与跨店隔离', async () => {
  const ginId = ok(await post(A, '/bar/product/create', { categoryId: catA.cocktail, name: '金汤力', price: 6800 }), '建金汤力')
  const mojitoId = ok(await post(A, '/bar/product/create', { categoryId: catA.cocktail, name: '莫吉托', price: 6200 }), '建莫吉托')
  const bProdId = ok(await post(B, '/bar/product/create', { categoryId: catB.cocktail, name: 'B店特调', price: 5800 }), 'B建特调')

  // 单选组设 2 个默认项必须拦截
  const badDef = await post(A, '/bar/recipe/save', {
    name: '非法单选组', required: true, multiSelect: false,
    options: [
      { name: '少冰', extraPrice: 0, isDefault: true },
      { name: '多冰', extraPrice: 0, isDefault: true },
    ],
  })
  assert.notEqual(badDef.code, 0, '单选做法组设2个默认项必须拒绝')

  // 正常建「冰度」（必选单选）和「加料升级」（选填多选带加价）
  const iceGid = ok(await post(A, '/bar/recipe/save', {
    name: '冰度', required: true, multiSelect: false,
    options: [
      { name: '正常冰', extraPrice: 0, isDefault: true },
      { name: '少冰', extraPrice: 0, isDefault: false },
      { name: '老冰球', extraPrice: 1000, isDefault: false },
    ],
  }), '建冰度做法组')

  const addonGid = ok(await post(A, '/bar/recipe/save', {
    name: '加料升级', required: false, multiSelect: true,
    options: [
      { name: '+一份Shot', extraPrice: 2000, isDefault: false },
      { name: '+青柠', extraPrice: 500, isDefault: false },
    ],
  }), '建加料做法组')

  // 重名必须拦
  const dupName = await post(A, '/bar/recipe/save', {
    name: '冰度', required: false, multiSelect: false, options: [{ name: '去冰', extraPrice: 0, isDefault: false }],
  })
  assert.equal(dupName.code, 1100001008, '同名做法组必须拦截')

  // 权限隔离：服务员不可建/改/删/关联
  assert.notEqual((await post(waiterA, '/bar/recipe/bind-products', { groupId: iceGid, productIds: [ginId] })).code, 0, '服务员不可绑定做法商品')
  assert.notEqual((await del(waiterA, '/bar/recipe/delete', { id: iceGid })).code, 0, '服务员不可删做法组')

  // 跨店隔离：B 店不可绑定或删除 A 店做法组，A 店不可绑定 B 店商品
  assert.notEqual((await post(B, '/bar/recipe/bind-products', { groupId: iceGid, productIds: [bProdId] })).code, 0, 'B店不可操作A店做法组')
  assert.notEqual((await post(A, '/bar/recipe/bind-products', { groupId: iceGid, productIds: [bProdId] })).code, 0, 'A店不可关联B店商品')

  // 按分组批量关联商品
  assert.equal(ok(await post(A, '/bar/recipe/bind-products', { groupId: iceGid, productIds: [ginId, mojitoId] }), '冰度关联2款酒'), 2)
  assert.equal(ok(await post(A, '/bar/recipe/bind-products', { groupId: addonGid, productIds: [ginId] }), '加料关联金汤力'), 1)

  // 1A 铁律：商品库绝不新增任何“小料”假商品
  const prodPage = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 50 }), '查商品库')
  assert.equal(prodPage.total, 2, '1A红线：做法加价绝不可在商品库生成伪造小料商品')

  const ginDet = ok(await get(A, '/bar/product/get', { id: ginId }), '查金汤力含做法')
  assert.equal(ginDet.recipeGroups.length, 2)
  assert.deepEqual(ginDet.recipeGroupIds, [iceGid, addonGid])
})

test('2) 下单权威加价(qty×extra) + 暗场默认项自动填充 + 必选/单选/伪造拦截 + samePlace重试指纹', async () => {
  const groups = ok(await get(A, '/bar/recipe/list'), '查做法组')
  const iceG = groups.find((g) => g.name === '冰度')
  const addonG = groups.find((g) => g.name === '加料升级')
  const optNormIce = iceG.options.find((o) => o.name === '正常冰').id
  const optLessIce = iceG.options.find((o) => o.name === '少冰').id
  const optBallIce = iceG.options.find((o) => o.name === '老冰球').id
  const optShot = addonG.options.find((o) => o.name === '+一份Shot').id
  const optLime = addonG.options.find((o) => o.name === '+青柠').id

  const prods = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 50 }), '查酒单').list
  const gin = prods.find((p) => p.name === '金汤力')
  const mojito = prods.find((p) => p.name === '莫吉托')

  const o1 = ok(await post(A, '/bar/order/open', { tableId: T.R1, guests: 3 }), '开R1')

  // 2a) 暗场 1 秒默认加单（不传 recipeOptionIds）：自动填「正常冰」0 加价
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: gin.id, quantity: 2 }], requestId: rid() }), '不传做法自动按默认项落单')
  const det1 = ok(await get(A, '/bar/order/get', { id: o1 }), '查默认落单')
  const rowDef = det1.batches[0].items[0]
  assert.equal(rowDef.origUnitPrice, 6800)
  assert.equal(rowDef.recipeExtraUnit, 0)
  assert.equal(rowDef.unitPrice, 6800)
  assert.equal(rowDef.amount, 13600)
  assert.ok(rowDef.specText.includes('正常冰'))
  assert.equal(rowDef.recipeSnaps.length, 1)
  assert.equal(rowDef.recipeSnaps[0].optionId, optNormIce)

  // 2b) 显式传空数组 [] 跳过必选「冰度」-> 必须拦截 1100001009 (RECIPE_REQUIRED)
  const missReq = await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: gin.id, quantity: 1, recipeOptionIds: [] }], requestId: rid() })
  assert.equal(missReq.code, 1100001009, '漏选必选做法必须报 RECIPE_REQUIRED')

  // 2c) 单选组「冰度」传 2 项 -> 必须拦截 1100001010 (RECIPE_INVALID)
  const badMulti = await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: gin.id, quantity: 1, recipeOptionIds: [optNormIce, optLessIce] }], requestId: rid() })
  assert.equal(badMulti.code, 1100001010, '单选组多选必须报 RECIPE_INVALID')

  // 2d) 莫吉托未关联「加料升级」，伪造传 optShot -> 必须拦截 1100001010 (RECIPE_INVALID)
  const badCrossProd = await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: mojito.id, quantity: 1, recipeOptionIds: [optNormIce, optShot] }], requestId: rid() })
  assert.equal(badCrossProd.code, 1100001010, '跨商品伪造未关联做法必须报 RECIPE_INVALID')

  // 2e) 金汤力 × 3 + 老冰球(+1000) + +一份Shot(+2000) + +青柠(+500) -> 单价 6800+3500=10300, 总额 30900
  const rRid = rid()
  ok(await post(A, '/bar/order/place', {
    orderId: o1,
    items: [{ productId: gin.id, quantity: 3, recipeOptionIds: [optBallIce, optShot, optLime] }],
    requestId: rRid,
  }), '3杯加价做法落单')
  const det2 = ok(await get(A, '/bar/order/get', { id: o1 }), '查加价做法明细')
  const rowPaid = det2.batches[det2.batches.length - 1].items[0]
  assert.equal(rowPaid.origUnitPrice, 6800)
  assert.equal(rowPaid.recipeExtraUnit, 3500)
  assert.equal(rowPaid.unitPrice, 10300)
  assert.equal(rowPaid.amount, 30900, '3杯 × (68+10+20+5) = ¥309.00 (30900分)')
  assert.equal(rowPaid.recipeSnaps.length, 3)

  // 2f) samePlace 重试指纹：同 requestId 原做法重试返回同 batchId；换做法重试必须报 REQUEST_ID_REUSED
  ok(await post(A, '/bar/order/place', {
    orderId: o1,
    items: [{ productId: gin.id, quantity: 3, recipeOptionIds: [optLime, optBallIce, optShot] }],
    requestId: rRid,
  }), '同做法不同顺序重试应幂等放行')
  const badRetry = await post(A, '/bar/order/place', {
    orderId: o1,
    items: [{ productId: gin.id, quantity: 3, recipeOptionIds: [optLessIce] }],
    requestId: rRid,
  })
  assert.equal(badRetry.code, 1100017001, '同 requestId 换做法重试必须报 REQUEST_ID_REUSED')
})

test('3) 改价/删组历史快照零漂移 + 做法加价销量统计(扣退单) + 超额赠送审批含做法加价', async () => {
  const groups = ok(await get(A, '/bar/recipe/list'), '查做法组')
  const iceG = groups.find((g) => g.name === '冰度')
  const addonG = groups.find((g) => g.name === '加料升级')
  const optBallIce = iceG.options.find((o) => o.name === '老冰球').id
  const optShot = addonG.options.find((o) => o.name === '+一份Shot').id
  const optLime = addonG.options.find((o) => o.name === '+青柠').id

  const o1 = ok(await get(A, '/bar/order/open-list'), '查开台单').find((x) => x.tableId === T.R1).id
  const bRows = ok(await get(A, '/bar/order/get', { id: o1 }), '查R1明细').batches
  const paidRow = bRows[bRows.length - 1].items[0]

  // 退掉 1 杯（原 3 杯 -> 实售 2 杯）
  ok(await post(A, '/bar/order/void-item', { itemId: paidRow.id, quantity: 1, reason: '少喝一杯', requestId: rid() }), '退1杯')

  // 把 +一份Shot 涨价到 ¥35(3500分) —— 历史快照与销量统计必须仍按当时成交价 ¥20(2000分) 算，零漂移！
  ok(await post(A, '/bar/recipe/save', {
    id: addonG.id, name: '加料升级', required: false, multiSelect: true,
    options: [
      { id: optShot, name: '+一份Shot', extraPrice: 3500, isDefault: false },
      { id: optLime, name: '+青柠', extraPrice: 500, isDefault: false },
    ],
  }), '把+一份Shot涨价至35元')

  const afterPriceChange = ok(await get(A, '/bar/order/get', { id: o1 }), '核对老单零漂移').batches
  const histRow = afterPriceChange[afterPriceChange.length - 1].items[0]
  assert.equal(histRow.unitPrice, 10300, '涨价绝不可漂移历史订单单价')
  assert.equal(histRow.recipeSnaps.find((x) => x.optionId === optShot).extraPrice, 2000, '历史快照冻结原加价2000分')

  // 销量统计：服务员无看营业数权限被拦；老板看到 2 份 × 2000 = 4000 分
  assert.notEqual((await get(waiterA, '/bar/recipe/sales-stats', { paidOnly: true })).code, 0, '普通服务员不可查做法销量统计')
  const stats = ok(await get(A, '/bar/recipe/sales-stats', { paidOnly: true }), '老板查加价做法销量')
  const shotStat = stats.find((x) => x.optionId === optShot)
  assert.ok(shotStat, '应聚合出+一份Shot销量')
  assert.equal(shotStat.salesQty, 2, '3杯退1杯，有效销量应为2份')
  assert.equal(shotStat.salesAmount, 4000, '按历史成交快照2000分×2=4000分，绝不按新价3500漂移')

  // 超额赠送审批含做法加价：金汤力(6800) + 老冰球(1000) + 涨价后Shot(3500) = 11300 > 赠额上限10000
  const giftPos = ok(await post(A, '/bar/staff/position-create', {
    name: '百元赠酒岗', canVoid: false, canGift: true, giftLimited: true, giftCap: 10000, discountFloor: 100,
    canRefund: false, canShift: false, canCash: false, canStoreWineDirect: true, canAuditWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建百元赠酒岗')
  const gu = `gr${Date.now().toString(36).slice(-4)}${Math.floor(Math.random() * 900 + 100)}`
  ok(await post(A, '/bar/staff/create', { nickname: '赠酒员', username: gu, password: 'Test1234', positionId: giftPos }), '建赠酒员')
  const gLogin = ok(await call('POST', '/bar/auth/login', { body: { username: gu, password: 'Test1234' } }), '赠酒员登录')
  const gChanged = ok(await call('POST', '/bar/auth/password', { tenantId: A.tenantId, token: gLogin.accessToken, body: { oldPassword: 'Test1234', newPassword: 'Test1234New' } }), '赠酒员首登改密')
  const gStaff = { token: gChanged.accessToken, tenantId: A.tenantId }
  const gin = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 50 }), '查金汤力').list.find((p) => p.name === '金汤力')
  const ogRes = ok(await post(gStaff, '/bar/approval/over-gift-submit', {
    orderId: o1, reason: '大客户升级基酒',
    items: [{ productId: gin.id, quantity: 1, recipeOptionIds: [optBallIce, optShot] }],
  }), '提交含加价做法的超额赠审批')
  const ogList = ok(await get(A, '/bar/approval/list', { tab: 'pending', reqType: 3 }), '查超额赠审批')
  const ogRow = ogList.find((x) => x.id === ogRes.requestId)
  assert.equal(ogRow.overGiftAmount, 11300, '超额赠审批金额必须包含做法加价(6800+1000+3500=11300)')
})

test('4) 客人端菜单露出做法 + 必选无默认做法拦单与正常下单 + 删组不破坏老单', async () => {
  // 新建一个「必选且无默认项」的做法组「辣度」并关联新商品「香辣薯条」
  const spiceGid = ok(await post(A, '/bar/recipe/save', {
    name: '辣度', required: true, multiSelect: false,
    options: [
      { name: '微辣', extraPrice: 0, isDefault: false },
      { name: '重辣', extraPrice: 200, isDefault: false },
    ],
  }), '建必选无默认辣度组')
  const friesId = ok(await post(A, '/bar/product/create', {
    categoryId: catA.cocktail, name: '香辣薯条', price: 3200, recipeGroupIds: [spiceGid],
  }), '建品时直接挂做法组')

  // 客人端菜单应完整露出做法组与加价
  const gMenu = ok(await call('GET', '/bar/guest/menu', { query: { t: qrTokenG1 } }), '查客人端菜单')
  const gFries = gMenu.products.find((p) => p.id === friesId)
  assert.ok(gFries && gFries.recipes && gFries.recipes.length === 1, '客人端必须返回关联做法组')
  assert.equal(gFries.recipes[0].required, true)
  const heavyOptId = gFries.recipes[0].options.find((o) => o.name === '重辣').id

  const o2 = ok(await post(A, '/bar/order/open', { tableId: T.R2, guests: 2 }), '开R2')
  // 不传做法下单 -> 必选无默认项必须拦
  const badNoOpt = await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: friesId, quantity: 1 }], requestId: rid() })
  assert.equal(badNoOpt.code, 1100001009, '必选且无默认做法未传必须拦')

  // 传重辣 -> 成功且 3200 + 200 = 3400
  ok(await post(A, '/bar/order/place', { orderId: o2, items: [{ productId: friesId, quantity: 2, recipeOptionIds: [heavyOptId] }], requestId: rid() }), '选重辣下单2份')
  const o2Row = ok(await get(A, '/bar/order/get', { id: o2 }), '查R2明细').batches[0].items[0]
  assert.equal(o2Row.amount, 6800)

  // 删除做法组：商品自动解绑，老订单快照仍完整保留
  ok(await del(A, '/bar/recipe/delete', { id: spiceGid }), '删辣度做法组')
  assert.equal(ok(await get(A, '/bar/product/get', { id: friesId }), '删组后商品解绑').recipeGroups.length, 0)
  assert.equal(ok(await get(A, '/bar/order/get', { id: o2 }), '删组后老单快照完整').batches[0].items[0].recipeSnaps[0].optionName, '重辣')
})

test('5) 红队审计回归：赠酒与作废单不计入做法销量 + samePlace双向指纹 + 必选无默认做法会员券核销 + 编辑保留sort', async () => {
  const groups = ok(await get(A, '/bar/recipe/list'), '查做法组')
  const iceG = groups.find((g) => g.name === '冰度')
  const addonG = groups.find((g) => g.name === '加料升级')
  const optBallIce = iceG.options.find((o) => o.name === '老冰球').id
  const optShot = addonG.options.find((o) => o.name === '+一份Shot').id
  const prods = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 50 }), '查酒单').list
  const gin = prods.find((p) => p.name === '金汤力')
  const mojito = prods.find((p) => p.name === '莫吉托')

  // 5a) 统计基线：此时 +一份Shot 实售 2 份 × 2000 = 4000
  const baseStats = ok(await get(A, '/bar/recipe/sales-stats', { paidOnly: true }), '查统计基线')
  const baseShot = baseStats.find((x) => x.optionId === optShot)
  assert.equal(baseShot.salesQty, 2)
  assert.equal(baseShot.salesAmount, 4000)

  // 开 R3 点 1 杯金汤力+Shot 并全部转为赠酒 -> P0-1：赠酒绝不计入实售加价销量！
  const o3 = ok(await post(A, '/bar/order/open', { tableId: T.R3, guests: 2 }), '开R3')
  ok(await post(A, '/bar/order/place', {
    orderId: o3,
    items: [{ productId: gin.id, quantity: 1, recipeOptionIds: [optBallIce, optShot] }],
    requestId: rid(),
  }), 'R3点1杯加Shot')
  const r3Item = ok(await get(A, '/bar/order/get', { id: o3 }), '查R3').batches[0].items[0]
  ok(await post(A, '/bar/order/gift-item', { itemId: r3Item.id, quantity: 1, reason: '熟客赠送', requestId: rid() }), '整杯改赠')

  const afterGiftStats = ok(await get(A, '/bar/recipe/sales-stats', { paidOnly: true }), '赠酒后查统计')
  const shotAfterGift = afterGiftStats.find((x) => x.optionId === optShot)
  assert.equal(shotAfterGift.salesQty, 2, 'P0-1：赠酒绝不可计入做法销量')
  assert.equal(shotAfterGift.salesAmount, 4000, 'P0-1：赠酒绝不可虚增实售加价总额')

  // 5b) P1-3 samePlace 双向回归：
  // 场景 A：同批混点「默认做法(null) + 自选做法([optBallIce, optShot])」原样弱网重试必须幂等放行
  const mixRid = rid()
  const mixBody = {
    orderId: o3,
    items: [
      { productId: mojito.id, quantity: 1 },
      { productId: gin.id, quantity: 1, recipeOptionIds: [optBallIce, optShot] },
    ],
    requestId: mixRid,
  }
  const b1 = ok(await post(A, '/bar/order/place', mixBody), '混点首单')
  const b2 = ok(await post(A, '/bar/order/place', mixBody), '混点同requestId弱网重试必须幂等放行')
  assert.equal(b2, b1)

  // 场景 B：拿带加价做法的 requestId 复用但改传 recipeOptionIds: null -> 必须报 REQUEST_ID_REUSED，绝不静默吞单
  const paidRid = rid()
  ok(await post(A, '/bar/order/place', {
    orderId: o3,
    items: [{ productId: gin.id, quantity: 1, recipeOptionIds: [optBallIce, optShot] }],
    requestId: paidRid,
  }), '带加价做法首单')
  const swapToNull = await post(A, '/bar/order/place', {
    orderId: o3,
    items: [{ productId: gin.id, quantity: 1 }],
    requestId: paidRid,
  })
  assert.equal(swapToNull.code, 1100017001, 'P1-3：复用带加价做法的requestId改传null必须报REQUEST_ID_REUSED')

  // 5c) P1-4：给商品挂「必选且无默认项」做法组后，核销该商品会员商品券必须成功（兜底最低价选项且不虚增销量）
  const reqNoDefGid = ok(await post(A, '/bar/recipe/save', {
    name: '甜度必选', required: true, multiSelect: false, sort: 7,
    options: [
      { name: '微糖', extraPrice: 0, isDefault: false },
      { name: '蜂蜜加甜', extraPrice: 500, isDefault: false },
    ],
  }), '建必选无默认甜度组')
  const couponProdId = ok(await post(A, '/bar/product/create', {
    categoryId: catA.cocktail, name: '券测特调', price: 4800, recipeGroupIds: [reqNoDefGid],
  }), '建券测特调')
  // 编辑不传 sort 必须保留原 sort=7
  ok(await post(A, '/bar/recipe/save', {
    id: reqNoDefGid, name: '甜度必选', required: true, multiSelect: false,
    options: [
      { name: '微糖', extraPrice: 0, isDefault: false },
      { name: '蜂蜜加甜', extraPrice: 500, isDefault: false },
    ],
  }), '不传sort编辑做法组')
  const reloadedG = ok(await get(A, '/bar/recipe/list'), '重查做法组').find((g) => g.id === reqNoDefGid)
  assert.equal(reloadedG.sort, 7, 'Helium P2-1：编辑做法组不传sort须保留原sort')

  // 发一张会员商品券并核销到 R3
  ok(await post(A, '/bar/member/presets-save', {
    presets: [{ principal: 10000, gift: 0, tag: '送酒', giftCoupons: [{ productId: couponProdId, quantity: 1, validDays: 30 }] }],
  }), '配置送券测特调充卡档')
  const phone = '139' + String(Date.now()).slice(-8)
  ok(await post(A, '/bar/member/topup', {
    phone, name: '做法券客', principal: 10000, gift: 0, payMethod: 3, requestId: rid(),
  }), '充卡发券')
  const coupons = ok(await get(A, '/bar/member/coupons', { phone }), '查未使用商品券')
  assert.ok(coupons.length >= 1, '应发出一张商品券')
  const redeemed = ok(await post(A, '/bar/order/groupon-scan-verify', {
    orderId: o3, code: coupons[0].code, requestId: rid(),
  }), 'P1-4：必选无默认做法商品的会员商品券必须可正常核销')
  assert.ok(redeemed && redeemed.itemId > 0, '核销应生成赠饮明细')
})
