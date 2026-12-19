// v1.0.5 Batch 4B 店内商品套餐与换品组综合集成测试
// 覆盖：
// 1) CRUD + 禁套娃 + productType 不可变 + 强制不可存 + 组件删品/删SKU防呆 + 6A 二进制掩码实时预警 + 批量设置
// 2) 换品组数量/未知SKU/负值/重复组校验 + 1秒默认入单 + 自定义换品 + samePlace 幂等防篡改 + 出品统计按子品计杯
// 3) 3A 动态会员价 + 4A 会员卡结账 + 5A 提成不重算 + 低消 + 存酒仅暴露可存子杯且存酒后禁整份退套餐
// 4) 整份退套餐/赠套餐级联子项 + 原子估清扣减与整份退回补 + 拦截单子项退/赠/换及套餐换品
// 5) 局部估清韧性：换品默认项估清仍可换选备选项(comboAvailable=true, comboDefaultSoldOut=true)；固定项估清整套不可售
// 6) 客人端扫码菜单与换品下单 + 跨桌赠酒禁赠套餐 + 跨租户严格隔离
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

let ctx, A, B, areaAId
const catA = {}
const catB = {}
const T = {}
let waiterA
let pWhiskey, pSoda, pCoke, pSnack
let skuWhiskey, skuSoda, skuCoke, skuSnack
let comboId, comboSkuId, swapGroupId
const CASH = 3

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const del = (who, path, query) => call('DELETE', path, { ...who, query })
const get = (who, path, query) => call('GET', path, { ...who, query })

before(async () => {
  ctx = await createShops(['A', 'B'], 'v105商品套餐Batch4B')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'perf', 'member', 'promo', 'output'])
  await setModules(ctx.root, B, ['perf', 'member'])
  catA.drink = ok(await post(A, '/bar/category/create', { name: '洋酒套餐' }), 'A建分类')
  catB.drink = ok(await post(B, '/bar/category/create', { name: 'B分类' }), 'B建分类')
  areaAId = ok(await post(A, '/bar/area/create', { name: '大厅' }), 'A建区')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId: areaAId, prefix: 'C', start: 1, count: 6, seats: 4 }), 'A建6桌')
  ids.forEach((id, i) => { T['C' + (i + 1)] = id })
  waiterA = await addStaff(A, '套餐服务员', '服务员')
  // 初始化全店提成规则：默认 5%
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: [], groupons: [] }), '初始化全店提成规则')

  // 创建 4 款单品（覆盖不同档口、存酒、会员卡策略）
  pWhiskey = ok(await post(A, '/bar/product/create', {
    categoryId: catA.drink, name: '麦卡伦12年', price: 48000, stationId: 1,
    storagePolicy: 1, canStore: true, memberPayPolicy: 3, // 禁会员卡 + 仅整支可存
    skus: [{ name: '支', unitName: '支', price: 48000, isWholeBottle: true, isDefault: true }],
  }), '建威士忌')
  pSoda = ok(await post(A, '/bar/product/create', {
    categoryId: catA.drink, name: '屈臣氏苏打水', price: 2500, stationId: 3, memberPayPolicy: 0,
  }), '建苏打水')
  pCoke = ok(await post(A, '/bar/product/create', {
    categoryId: catA.drink, name: '复古可乐', price: 2500, stationId: 3, memberPayPolicy: 2, // 仅赠金
  }), '建可乐')
  pSnack = ok(await post(A, '/bar/product/create', {
    categoryId: catA.drink, name: '松露薯条', price: 5800, stationId: 2, memberPayPolicy: 0,
  }), '建薯条')

  skuWhiskey = ok(await get(A, '/bar/product/get', { id: pWhiskey }), '查威士忌').skus[0].id
  skuSoda = ok(await get(A, '/bar/product/get', { id: pSoda }), '查苏打水').skus[0].id
  skuCoke = ok(await get(A, '/bar/product/get', { id: pCoke }), '查可乐').skus[0].id
  skuSnack = ok(await get(A, '/bar/product/get', { id: pSnack }), '查薯条').skus[0].id
})

after(async () => { if (ctx) await ctx.cleanup() })

test('1) 套餐 CRUD + 禁套娃 + productType不可变 + 强制不可存 + 删品/删SKU防呆 + 6A二进制掩码预警 + 批量设置', async () => {
  // 空 comboGroups 拦截
  const emptyErr = await post(A, '/bar/product/create', {
    categoryId: catA.drink, productType: 1, name: '空套餐', price: 10000, comboGroups: [],
  })
  assert.equal(emptyErr.code, 1100055002, '空套餐明细必须拦截 COMBO_GROUPS_EMPTY')

  // 换品组默认数量和 != pickQty 拦截
  const badSumErr = await post(A, '/bar/product/create', {
    categoryId: catA.drink, productType: 1, name: '错数套餐', price: 10000,
    comboGroups: [{
      name: '软饮3选3', groupType: 2, pickQty: 3,
      items: [{ productId: pSoda, skuId: skuSoda, qty: 2 }, { productId: pCoke, skuId: skuCoke, qty: 0 }],
    }],
  })
  assert.equal(badSumErr.code, 1100055003, '换品组默认份数之和不等于 pickQty 必须拦截')

  // 正常建套餐（故意传 storagePolicy=2，后端必须强压为 0/canStore=false）
  comboId = ok(await post(A, '/bar/product/create', {
    categoryId: catA.drink, productType: 1, name: '麦卡伦经典洋酒套', price: 58000,
    storagePolicy: 2, canStore: true, memberPayPolicy: 0,
    skus: [{ name: '份', price: 58000, memberPrice: 50000, isDefault: true }],
    comboGroups: [
      {
        name: '固定主酒与小食', groupType: 1, pickQty: 0, sort: 0,
        items: [
          { productId: pWhiskey, skuId: skuWhiskey, qty: 1, sort: 0 },
          { productId: pSnack, skuId: skuSnack, qty: 1, sort: 1 },
        ],
      },
      {
        name: '配饮任选3瓶', groupType: 2, pickQty: 3, sort: 1,
        items: [
          { productId: pSoda, skuId: skuSoda, qty: 3, sort: 0 },
          { productId: pCoke, skuId: skuCoke, qty: 0, sort: 1 },
        ],
      },
    ],
  }), '新建商品套餐')

  const det = ok(await get(A, '/bar/product/get', { id: comboId }), '查套餐详情')
  assert.equal(det.productType, 1)
  assert.equal(det.storagePolicy, 0, '套餐父项必须强制不可存')
  assert.equal(det.canStore, false)
  assert.equal(det.comboAvailable, true)
  assert.equal(det.comboDefaultSoldOut, false)
  assert.equal(det.comboGroups.length, 2)
  comboSkuId = det.skus[0].id
  swapGroupId = det.comboGroups.find((g) => g.groupType === 2).id

  // 6A 预警：套餐=全卡(0b11)，包含麦卡伦(禁卡 0b00)与可乐(仅赠金 0b10)，两条都应触发预警！
  assert.ok(Array.isArray(det.comboWarnings) && det.comboWarnings.length >= 2, `全卡套餐应检出禁卡+仅赠金2条预警，实际: ${JSON.stringify(det.comboWarnings)}`)

  // 6A 二进制掩码关键边界：将套餐改为 仅本金(1, 0b01)，仍然能抓出 仅赠金(2, 0b10) 的可乐和禁卡的麦卡伦！
  ok(await post(A, '/bar/product/batch-update', {
    productIds: [comboId], memberPayPolicy: 1, storagePolicy: 2, commissionMode: 1, commissionAmount: 1500,
  }), '批量更新套餐策略与固定提成')
  const det2 = ok(await get(A, '/bar/product/get', { id: comboId }), '查更新后套餐')
  assert.equal(det2.memberPayPolicy, 1)
  assert.equal(det2.storagePolicy, 0, '批量更新也不得改套餐存酒策略')
  assert.equal(det2.commissionMode, 1)
  assert.equal(det2.commissionAmount, 1500)
  assert.ok(det2.comboWarnings.some((w) => w.includes('复古可乐')), `仅本金(0b01)套餐必须检出仅赠金(0b10)组件，实际: ${JSON.stringify(det2.comboWarnings)}`)
  assert.ok(det2.comboWarnings.some((w) => w.includes('麦卡伦12年')), '仅本金套餐必须检出禁卡组件')

  // 改回全卡可用（0），便于后续测试会员卡结账
  ok(await post(A, '/bar/product/batch-update', { productIds: [comboId], memberPayPolicy: 0 }), '恢复全卡可用')

  // 禁套娃：建套餐引用 comboId 必须拦截 COMBO_NESTING_FORBIDDEN (1100055001)
  const nestErr = await post(A, '/bar/product/create', {
    categoryId: catA.drink, productType: 1, name: '套娃套餐', price: 99900,
    comboGroups: [{ name: '套娃', groupType: 1, items: [{ productId: comboId, skuId: comboSkuId, qty: 1 }] }],
  })
  assert.equal(nestErr.code, 1100055001, '套餐套娃必须拦截')

  // productType 不可变：单品改套餐 & 套餐改单品 均拦截 (1100055005)
  const mut1 = await put(A, '/bar/product/update', {
    id: pSoda, categoryId: catA.drink, productType: 1, name: '屈臣氏苏打水', price: 2500,
  })
  assert.equal(mut1.code, 1100055005, '单品不可转为套餐')
  const mut2 = await put(A, '/bar/product/update', {
    id: comboId, categoryId: catA.drink, productType: 0, name: '麦卡伦经典洋酒套', price: 58000,
  })
  assert.equal(mut2.code, 1100055005, '套餐不可转为单品')

  // 删品防呆：删除被套餐引用的单品必须拦；删除被套餐引用的 SKU 必须拦
  const delProdErr = await del(A, '/bar/product/delete', { id: pWhiskey })
  assert.notEqual(delProdErr.code, 0, '被套餐引用的单品禁止删除')
  const dropSkuErr = await put(A, '/bar/product/update', {
    id: pSoda, categoryId: catA.drink, name: '屈臣氏苏打水', price: 2500,
    skus: [{ name: '大听', price: 3000, isDefault: true }], // 故意不带旧 skuSoda.id
  })
  assert.notEqual(dropSkuErr.code, 0, '被套餐引用的 SKU 禁止删除')
})

test('2) 换品校验 + 1秒默认入单 + 自定义换品 + samePlace 幂等防篡改 + 出品按子品计杯', async () => {
  const o1 = ok(await post(waiterA, '/bar/order/open', { tableId: T.C1, guests: 3 }), '开C1')

  // 非法换品拦截（份数不对、未知 skuId、负值、重复 groupId）
  const badPick1 = await post(waiterA, '/bar/order/place', {
    orderId: o1, requestId: rid(),
    items: [{ productId: comboId, quantity: 1, comboPicks: [{ groupId: swapGroupId, items: [{ skuId: skuSoda, qty: 2 }] }] }],
  })
  assert.equal(badPick1.code, 1100055003, '换品总数不足须拦截')

  const badPick2 = await post(waiterA, '/bar/order/place', {
    orderId: o1, requestId: rid(),
    items: [{ productId: comboId, quantity: 1, comboPicks: [{ groupId: swapGroupId, items: [{ skuId: skuSnack, qty: 3 }] }] }],
  })
  assert.equal(badPick2.code, 1100055003, '非本组可选 skuId 须拦截')

  const badPick3 = await post(waiterA, '/bar/order/place', {
    orderId: o1, requestId: rid(),
    items: [{ productId: comboId, quantity: 1, comboPicks: [{ groupId: swapGroupId, items: [{ skuId: skuSoda, qty: 4 }, { skuId: skuCoke, qty: -1 }] }] }],
  })
  assert.equal(badPick3.code, 1100055003, '负数量换品须拦截')

  const badPickDup = await post(waiterA, '/bar/order/place', {
    orderId: o1, requestId: rid(),
    items: [{
      productId: comboId, quantity: 1,
      comboPicks: [
        { groupId: swapGroupId, items: [{ skuId: skuSoda, qty: 2 }] },
        { groupId: swapGroupId, items: [{ skuId: skuCoke, qty: 1 }] },
      ],
    }],
  })
  assert.equal(badPickDup.code, 1100055003, '重复提交同一 groupId 须拦截')

  // 1 秒默认入单（不传 comboPicks）：自动落 麦卡伦×1 + 薯条×1 + 苏打水×3
  const bDef = ok(await post(waiterA, '/bar/order/place', {
    orderId: o1, requestId: rid(),
    items: [{ productId: comboId, quantity: 1 }],
  }), '1秒默认落单套餐')
  assert.ok(bDef > 0)

  // 自定义换品下单（2 套：每套 苏打水×2 + 可乐×1）+ samePlace 幂等与改配拦截
  const customRid = rid()
  const bCust1 = ok(await post(waiterA, '/bar/order/place', {
    orderId: o1, requestId: customRid,
    items: [{
      productId: comboId, quantity: 2,
      comboPicks: [{
        groupId: swapGroupId,
        items: [{ skuId: skuSoda, qty: 2 }, { skuId: skuCoke, qty: 1 }],
      }],
    }],
  }), '自定义换品落单')
  // 同 requestId + 同 comboPicks 幂等重放 -> 返回同一 batchId
  const bCustReplay = ok(await post(waiterA, '/bar/order/place', {
    orderId: o1, requestId: customRid,
    items: [{
      productId: comboId, quantity: 2,
      comboPicks: [{
        groupId: swapGroupId,
        items: [{ skuId: skuCoke, qty: 1 }, { skuId: skuSoda, qty: 2 }], // 故意调换顺序验证规范签名
      }],
    }],
  }), '同参数幂等重放')
  assert.equal(bCustReplay, bCust1, '同 comboPicks 不同顺序幂等重放应返回同批次')

  // 同 requestId + 不同 comboPicks -> 拦截 PAY_PAYLOAD_MISMATCH
  const bCustTamper = await post(waiterA, '/bar/order/place', {
    orderId: o1, requestId: customRid,
    items: [{
      productId: comboId, quantity: 2,
      comboPicks: [{ groupId: swapGroupId, items: [{ skuId: skuCoke, qty: 3 }] }],
    }],
  })
  assert.notEqual(bCustTamper.code, 0, '同 requestId 篡改 comboPicks 必须拦截')

  // 核对订单明细：父行 kind=0,isCombo=true,amount=58000/116000；子行 kind=2,amount=0
  const detO1 = ok(await get(A, '/bar/order/get', { id: o1 }), '查C1明细')
  assert.equal(detO1.amount, 58000 * 3, '3套总应收 = 174000 分，子杯不重复计钱')
  const allItems = detO1.batches.flatMap((b) => b.items)
  const parents = allItems.filter((it) => it.isCombo)
  const children = allItems.filter((it) => it.kind === 2)
  assert.equal(parents.length, 2, '2个套餐父行')
  assert.equal(children.length, 7, '默认套3子行 + 自定义套4子行 = 7子行')
  assert.ok(children.every((c) => c.amount === 0), '所有套餐子行金额必为0')

  // 核对出品榜：只统计子杯（麦卡伦3+薯条3+苏打水7+可乐2 = 15杯），不计父套餐行！
  const outBoard = ok(await get(A, '/bar/output/board', { range: 'day' }), '查出品统计')
  assert.equal(outBoard.quantity, 15, `出品总杯数应只算子杯(15)，实际: ${outBoard.quantity}`)
  assert.ok(!outBoard.products.some((r) => r.name === '麦卡伦经典洋酒套'), '出品榜不得把套餐父行当成一杯')

  // 结清 C1 释放桌台
  ok(await post(A, '/bar/pay/pay', { orderId: o1, method: CASH, amount: 58000 * 3, clearTable: true, requestId: rid() }), '现金结清C1')
})

test('3) 3A 动态会员价 + 4A 会员卡结账 + 5A 提成不重算 + 低消 + 子杯存酒与防退', async () => {
  // 等 Batch 1 里的固定提成规则生效（effectiveFrom +1~2s）
  await new Promise((r) => setTimeout(r, 2200))

  // 给 C2 设低消 ¥500
  ok(await put(A, '/bar/table/update', { id: T.C2, areaId: areaAId, no: 'C2', seats: 4, minSpend: 50000 }), '设C2低消500')
  const o2 = ok(await post(waiterA, '/bar/order/open', { tableId: T.C2, guests: 2 }), '开C2')
  ok(await post(waiterA, '/bar/order/place', {
    orderId: o2, requestId: rid(),
    items: [{ productId: comboId, quantity: 1 }],
  }), 'C2下1套套餐')

  // 核验低消已达标（58000 >= 50000，无低消差额）
  const pi2 = ok(await get(A, '/bar/pay/info', { orderId: o2 }), '查C2账单')
  assert.equal(pi2.minDiff || 0, 0, '套餐计入低消，差额应为0')
  assert.equal(pi2.payable, 58000)

  // 给会员充卡 1000 元，应用 3A 动态会员价（580 -> 500，减 80 元）并刷卡结清
  const phone = '138' + String(Date.now()).slice(-8)
  ok(await post(A, '/bar/member/topup', {
    phone, name: '套餐VIP', principal: 100000, gift: 0, payMethod: CASH, requestId: rid(),
  }), '充卡1000')
  const card = ok(await get(A, '/bar/member/find', { phone }), '查会员卡')
  const cardId = card.id
  const applied = ok(await post(A, '/bar/member/apply-price', { orderId: o2, cardId }), '应用套餐动态会员价')
  assert.equal(applied.memberPriceOff, 8000, '套餐会员价减免应为 8000 分')
  ok(await post(A, '/bar/member/pay', {
    orderId: o2, cardId, amount: 50000, clearTable: false, requestId: rid(),
  }), '会员卡结清套餐')

  // 核验 5A 提成：先记清 C3 现金结清前服务员的固定提成基线，再以现金结清 C3 验证套餐只按父行算 1 次(1500分)、子杯不重算
  const mineBefore = ok(await get(waiterA, '/bar/perf/mine'), '查服务员提成基线')

  // 验证存酒：C3 套餐里有 1 支可存的麦卡伦子杯；存酒列表只暴露麦卡伦（不暴露套餐父行），存酒后禁退套餐！
  const o3 = ok(await post(waiterA, '/bar/order/open', { tableId: T.C3, guests: 2 }), '开C3')
  ok(await post(waiterA, '/bar/order/place', {
    orderId: o3, requestId: rid(),
    items: [{ productId: comboId, quantity: 1 }],
  }), 'C3下1套套餐')
  const wineItems = ok(await get(A, '/bar/wine/order-items', { orderId: o3 }), '查C3可存酒列表')
  assert.ok(wineItems.products.some((p) => p.productId === pWhiskey), '套餐内可存子杯麦卡伦应出现在存酒候选')
  assert.ok(!wineItems.products.some((p) => p.productId === comboId), '套餐父项绝不能出现在存酒候选')

  const wOpt = wineItems.products.find((p) => p.productId === pWhiskey)
  ok(await post(A, '/bar/wine/store', {
    orderId: o3, productId: pWhiskey, specText: wOpt.specText || undefined,
    customerName: '张总', customerPhone: phone, remain: 80, count: 1, locker: 'A01', requestId: rid(),
  }), '存套餐内麦卡伦子杯')

  const detO3 = ok(await get(A, '/bar/order/get', { id: o3 }), '查C3明细')
  const c3Parent = detO3.batches[0].items.find((it) => it.isCombo)
  const voidStoredErr = await post(A, '/bar/order/void-item', {
    itemId: c3Parent.id, quantity: 1, reason: '尝试退已存酒套餐', requestId: rid(),
  })
  assert.ok(voidStoredErr.code !== 0 && voidStoredErr.code !== 404, `套餐内子杯已存酒时必须禁止整份退套餐，实际: ${voidStoredErr.code} ${voidStoredErr.msg}`)

  ok(await post(A, '/bar/pay/pay', { orderId: o3, method: CASH, amount: 58000, clearTable: true, requestId: rid() }), '结清C3')
  const mineAfter = ok(await get(waiterA, '/bar/perf/mine'), '查现金结清套餐后提成')
  assert.equal(mineAfter.today.fixedCommission - mineBefore.today.fixedCommission, 1500, '现金结清1套套餐应精准新增1500分固定提成，子杯零重算')
  ok(await post(A, '/bar/order/clear', { orderId: o2 }), '清台C2')
})

test('4) 整份退/赠套餐级联子项 + 原子估清扣减与整份退回补 + 拦截子项单退/赠/换与套餐换品', async () => {
  // 给套餐自身 SKU、威士忌、苏打水设限量估清
  ok(await post(A, '/bar/soldout/set', { skuId: comboSkuId, mode: 2, qty: 5 }), '设套餐限量5')
  ok(await post(A, '/bar/soldout/set', { skuId: skuWhiskey, mode: 2, qty: 10 }), '设威士忌限量10')
  ok(await post(A, '/bar/soldout/set', { skuId: skuSoda, mode: 2, qty: 20 }), '设苏打水限量20')

  const o4 = ok(await post(waiterA, '/bar/order/open', { tableId: T.C4, guests: 4 }), '开C4')
  // 下 1 份挂起 + 1 份正常出票
  ok(await post(waiterA, '/bar/order/place', {
    orderId: o4, requestId: rid(),
    items: [{ productId: comboId, quantity: 1, hold: true }],
  }), '挂起下1套')
  ok(await post(waiterA, '/bar/order/place', {
    orderId: o4, requestId: rid(),
    items: [{ productId: comboId, quantity: 1, hold: false }],
  }), '正常下1套')

  // 核对扣减：套餐 5-2=3，威士忌 10-2=8，苏打水 20-6=14
  const getRemain = async (pid) => ok(await get(A, '/bar/product/get', { id: pid }), '查余量').skus[0].remainQty
  assert.equal(await getRemain(comboId), 3, '套餐限量应扣为3')
  assert.equal(await getRemain(pWhiskey), 8, '威士忌限量应扣为8')
  assert.equal(await getRemain(pSoda), 14, '苏打水限量应扣为14')

  const detO4 = ok(await get(A, '/bar/order/get', { id: o4 }), '查C4明细')
  const all4 = detO4.batches.flatMap((b) => b.items)
  const heldParent = all4.find((it) => it.isCombo && it.held)
  const normalParent = all4.find((it) => it.isCombo && !it.held)
  const normalChild = all4.find((it) => it.kind === 2 && it.parentId === normalParent.id)
  assert.ok(heldParent && normalParent && normalChild)

  // 拦截单子项退品、单子项赠送、套餐换品、子项换品、换入目标为套餐
  const childVoidErr = await post(A, '/bar/order/void-item', { itemId: normalChild.id, quantity: 1, reason: '单退子杯', requestId: rid() })
  assert.ok(childVoidErr.code !== 0 && childVoidErr.code !== 404, `严禁单独退套餐内子杯，实际: ${childVoidErr.code}`)
  const childGiftErr = await post(A, '/bar/order/gift-item', { itemId: normalChild.id, quantity: 1, reason: '单赠子杯', requestId: rid() })
  assert.ok(childGiftErr.code !== 0 && childGiftErr.code !== 404, `严禁单独赠套餐内子杯，实际: ${childGiftErr.code}`)
  const swapParentErr = await post(A, '/bar/approval/swap-submit', {
    itemId: normalParent.id, newProductId: pWhiskey, newQuantity: 1, reason: '退换套餐',
  })
  assert.equal(swapParentErr.code, 1100055004, '套餐本身禁止售后换品')
  const swapChildErr = await post(A, '/bar/approval/swap-submit', {
    itemId: normalChild.id, newProductId: pCoke, newQuantity: 1, reason: '换子杯',
  })
  assert.equal(swapChildErr.code, 1100055004, '套餐子杯禁止售后换品')
  // 单品（已付款）换入目标为套餐同样拦截 COMBO_SWAP_NOT_ALLOWED
  ok(await post(waiterA, '/bar/order/place', { orderId: o4, requestId: rid(), items: [{ productId: pSnack, quantity: 1 }] }), 'C4补1份薯条测试换入目标')
  const detForTarget = ok(await get(A, '/bar/order/get', { id: o4 }), '查C4薯条')
  const snackRow = detForTarget.batches.flatMap((b) => b.items).find((it) => it.productId === pSnack && it.kind === 0 && !it.isCombo)
  ok(await post(A, '/bar/pay/pay-items', { orderId: o4, method: CASH, itemIds: [snackRow.id], requestId: rid() }), '按品付清薯条')
  const swapTargetComboErr = await post(A, '/bar/approval/swap-submit', {
    itemId: snackRow.id, newProductId: comboId, newQuantity: 1, reason: '单品换入套餐',
  })
  assert.equal(swapTargetComboErr.code, 1100055004, '已付单品换品目标为套餐须拦截')
  ok(await post(A, '/bar/pay/refund-item', { itemId: snackRow.id, reason: '退掉测试薯条' }), '原路退掉测试薯条')

  // 叫起挂起套餐 -> 级联子项全部 held=false
  ok(await post(A, '/bar/order/item-fire', { id: heldParent.id }), '叫起挂起套餐')
  const detAfterFire = ok(await get(A, '/bar/order/get', { id: o4 }), '查叫起后C4')
  const heldChildrenAfter = detAfterFire.batches.flatMap((b) => b.items).filter((it) => it.parentId === heldParent.id)
  assert.ok(heldChildrenAfter.every((c) => !c.held), '叫起套餐父项必须级联叫起全部子杯')

  // 整份退掉 normalParent（带 restoreSoldout:true） -> 级联子项 voidQuantity 且原子回补 [套餐+1, 威士忌+1, 苏打水+3]
  ok(await post(A, '/bar/order/void-item', { itemId: normalParent.id, quantity: 1, reason: '客人不要了', requestId: rid(), restoreSoldout: true }), '整份退套餐')
  assert.equal(await getRemain(comboId), 4, '整份退套餐后套餐限量应回补为4')
  assert.equal(await getRemain(pWhiskey), 9, '整份退套餐后威士忌限量应回补为9')
  assert.equal(await getRemain(pSoda), 17, '整份退套餐后苏打水限量应回补为17')

  // 整份赠送另一套 heldParent -> 级联子项 giftQuantity，应收归 0 且不污染 grouponAmount
  ok(await post(A, '/bar/order/gift-item', { itemId: heldParent.id, quantity: 1, reason: '老板请客', requestId: rid() }), '整份赠套餐')
  const detAfterGift = ok(await get(A, '/bar/order/get', { id: o4 }), '查赠后C4')
  assert.equal(detAfterGift.amount, 0, '退1套+赠1套后应收归0')
  const giftedChildren = detAfterGift.batches.flatMap((b) => b.items).filter((it) => it.parentId === heldParent.id)
  assert.ok(giftedChildren.every((c) => c.giftQuantity === c.quantity), '整份赠套餐必须同步子杯 giftQuantity')

  // 清理估清 + 0元结清清台
  ok(await post(A, '/bar/soldout/clear-all', {}), '一键清估清')
  ok(await post(A, '/bar/pay/settle', { orderId: o4, clearTable: true }), '0元结清并清台C4')
})

test('5) 局部估清韧性：换品默认项估清可换选备选项；固定项估清整套不可售', async () => {
  // 手动估清苏打水（换品组默认项），可乐仍可售
  ok(await post(A, '/bar/soldout/set', { skuId: skuSoda, mode: 1 }), '估清默认苏打水')
  const detPartial = ok(await get(A, '/bar/product/get', { id: comboId }), '查局部估清套餐')
  assert.equal(detPartial.comboAvailable, true, '换品组仍有备选可乐，套餐应仍可售')
  assert.equal(detPartial.comboDefaultSoldOut, true, '换品组默认项苏打水已估清，应标 comboDefaultSoldOut=true')

  const o5 = ok(await post(waiterA, '/bar/order/open', { tableId: T.C5, guests: 2 }), '开C5')
  // 不传 comboPicks（走默认苏打水）应被拦（组件已估清）
  const defSoldErr = await post(waiterA, '/bar/order/place', {
    orderId: o5, requestId: rid(),
    items: [{ productId: comboId, quantity: 1 }],
  })
  assert.ok(defSoldErr.code === 1100055006 || defSoldErr.code === 1100004005, `默认项已估清时不换选须拦截，实际: ${defSoldErr.code}`)

  // 改选备选项可乐×3 -> 成功下单！
  ok(await post(waiterA, '/bar/order/place', {
    orderId: o5, requestId: rid(),
    items: [{ productId: comboId, quantity: 1, comboPicks: [{ groupId: swapGroupId, items: [{ skuId: skuCoke, qty: 3 }] }] }],
  }), '换选备选可乐应下单成功')

  // 手动估清固定项威士忌 -> 整套不可售
  ok(await post(A, '/bar/soldout/set', { skuId: skuWhiskey, mode: 1 }), '估清固定项威士忌')
  const detBlocked = ok(await get(A, '/bar/product/get', { id: comboId }), '查固定项估清套餐')
  assert.equal(detBlocked.comboAvailable, false, '固定项估清时整套应标不可售')
  const fixedSoldErr = await post(waiterA, '/bar/order/place', {
    orderId: o5, requestId: rid(),
    items: [{ productId: comboId, quantity: 1, comboPicks: [{ groupId: swapGroupId, items: [{ skuId: skuCoke, qty: 3 }] }] }],
  })
  assert.ok(fixedSoldErr.code === 1100055006 || fixedSoldErr.code === 1100004005, `固定项估清时即使换了配饮也须拦截，实际: ${fixedSoldErr.code}`)

  ok(await post(A, '/bar/soldout/clear-all', {}), '恢复全部在售')
  ok(await post(A, '/bar/pay/pay', { orderId: o5, method: CASH, amount: 58000, clearTable: true, requestId: rid() }), '结清C5')
})

test('6) 客人扫码菜单与换品下单 + 跨桌禁赠套餐 + 跨租户严格隔离', async () => {
  // 查 C6 桌码
  const tablesA = ok(await get(A, '/bar/table/list'), '查A桌列表')
  const tC6 = tablesA.find((x) => x.id === T.C6)
  assert.ok(tC6 && tC6.qrToken, 'C6应有桌码')

  // 客人拉酒单：套餐正确带回 productType=1 与 comboGroups
  const gMenu = ok(await call('GET', '/bar/guest/menu', { query: { t: tC6.qrToken } }), '客人拉酒单')
  const gCombo = gMenu.products.find((p) => p.id === comboId)
  assert.ok(gCombo, '客人酒单应包含允许扫码的套餐')
  assert.equal(gCombo.productType, 1)
  assert.equal(gCombo.comboAvailable, true)
  assert.equal(gCombo.comboGroups.length, 2)

  // 客人跨桌赠酒禁止赠套餐
  const oNeighbor = ok(await post(waiterA, '/bar/order/open', { tableId: T.C1, guests: 2 }), '开邻桌C1')
  const gGiftErr = await call('POST', '/bar/guest/gift', {
    body: { t: tC6.qrToken, toTableNo: 'C1', productId: comboId, requestId: rid() },
  })
  assert.equal(gGiftErr.code, 1100055007, '客人跨桌赠酒严禁赠送商品套餐（专用错误码 COMBO_CROSS_GIFT_NOT_ALLOWED）')
  ok(await post(A, '/bar/order/cancel', { id: oNeighbor }), '撤邻桌C1')

  // 客人扫码下单带自定义 comboPicks
  const gOrd = ok(await call('POST', '/bar/guest/order', {
    body: {
      t: tC6.qrToken,
      requestId: rid(),
      items: [{
        productId: comboId, quantity: 1,
        comboPicks: [{ groupId: swapGroupId, items: [{ skuId: skuSoda, qty: 1 }, { skuId: skuCoke, qty: 2 }] }],
      }],
    },
  }), '客人扫码换品下单套餐')
  assert.ok(gOrd.paid === true || gOrd.paymentId > 0)

  // 跨租户隔离：B 店建套餐引用 A 店单品必须失败；B 店查商品看不到 A 店套餐
  const crossErr = await post(B, '/bar/product/create', {
    categoryId: catB.drink, productType: 1, name: 'B越权套', price: 10000,
    comboGroups: [{ name: '越权组', groupType: 1, items: [{ productId: pWhiskey, skuId: skuWhiskey, qty: 1 }] }],
  })
  assert.notEqual(crossErr.code, 0, 'B店严禁引用A店单品建套餐')
  const bPage = ok(await get(B, '/bar/product/page', { pageNo: 1, pageSize: 50 }), 'B查商品')
  assert.ok(!bPage.list.some((p) => p.id === comboId), 'B店严禁看到A店套餐')
})

test('7) L3 红队回归：结清分项退×存酒双向闭环 + 团购/例送/赠券禁套娃 + 禁单子杯叫起/催单/挂审 + 赠送不重列子杯', async () => {
  // P0-2：团购套餐、开台例送、充卡赠券均严禁选入店内套餐（COMBO_NESTING_FORBIDDEN = 1100055001）
  const gpnNest = await post(A, '/bar/groupon/create', {
    platform: 1, type: 1, name: '团购套娃测试', price: 10000,
    contents: [{ qty: 1, productIds: [comboId] }],
  })
  assert.equal(gpnNest.code, 1100055001, '团购套餐严禁嵌套店内套餐')

  const ogNest = await post(A, '/bar/open-gift/save', { enabled: true, productId: comboId, quantity: 1, areaIds: [] })
  assert.equal(ogNest.code, 1100055001, '开台例送严禁配置店内套餐')

  const presetNest = await post(A, '/bar/member/presets-save', {
    presets: [{ principal: 50000, gift: 5000, tag: '套娃', giftCoupons: [{ productId: comboId, quantity: 1, validDays: 30 }] }],
  })
  assert.equal(presetNest.code, 1100055001, '充卡赠券严禁配置店内套餐')

  // P0-1 方向 A：已结清套餐先存走子杯麦卡伦 → 按杯分项退款必须拦截！
  const phoneA = '139' + String(Date.now()).slice(-8)
  const oA = ok(await post(waiterA, '/bar/order/open', { tableId: T.C1, guests: 2 }), '开C1测方向A')
  ok(await post(waiterA, '/bar/order/place', { orderId: oA, requestId: rid(), items: [{ productId: comboId, quantity: 1 }] }), 'C1点1套')
  const detA = ok(await get(A, '/bar/order/get', { id: oA }), '查C1明细')
  const parentA = detA.batches[0].items.find((it) => it.isCombo)
  const childA = detA.batches[0].items.find((it) => it.kind === 2 && it.parentId === parentA.id)

  // P1-1 & P1-3：严禁单独叫起/催单/挂审退品 KIND_IN_SET 子杯
  const fireChildErr = await post(waiterA, '/bar/order/item-fire', { id: childA.id })
  assert.notEqual(fireChildErr.code, 0, '严禁单独叫起套餐子杯')
  const rushChildErr = await post(waiterA, '/bar/order/item-rush', { id: childA.id })
  assert.notEqual(rushChildErr.code, 0, '严禁单独催套餐子杯')
  const voidReqChildErr = await post(waiterA, '/bar/approval/void-submit', { itemId: childA.id, quantity: 1, reason: '尝试挂审子杯', requestId: rid() })
  assert.notEqual(voidReqChildErr.code, 0, '严禁对套餐子杯发起退品审批')

  const payA = ok(await post(A, '/bar/pay/pay', { orderId: oA, method: CASH, amount: 58000, clearTable: false, requestId: rid() }), '结清C1')
  const wiA = ok(await get(A, '/bar/wine/order-items', { orderId: oA }), '查C1可存酒')
  const wOptA = wiA.products.find((p) => p.productId === pWhiskey)
  ok(await post(A, '/bar/wine/store', {
    orderId: oA, productId: pWhiskey, specText: wOptA.specText || undefined,
    customerName: 'A总', customerPhone: phoneA, remain: 100, count: 1, locker: 'B01', requestId: rid(),
  }), 'C1已结清后存走子杯麦卡伦')
  const refundStoredErr = await post(A, '/bar/pay/refund', {
    paymentId: payA, amount: 58000, reason: '尝试分项退已存酒套餐', requestId: rid(),
    lines: [{ itemId: parentA.id, quantity: 1 }],
  })
  assert.ok(refundStoredErr.code !== 0 && refundStoredErr.code !== 404, `已结清分项退已存酒套餐必须拦截，实际: ${refundStoredErr.code} ${refundStoredErr.msg}`)
  ok(await post(A, '/bar/order/clear', { orderId: oA }), '清台C1')

  // P0-1 方向 B：已结清套餐先 100% 分项退款 → 再从该单存子杯麦卡伦必须拦截！
  const oB = ok(await post(waiterA, '/bar/order/open', { tableId: T.C2, guests: 2 }), '开C2测方向B')
  ok(await post(waiterA, '/bar/order/place', { orderId: oB, requestId: rid(), items: [{ productId: comboId, quantity: 1 }] }), 'C2点1套')
  const detB = ok(await get(A, '/bar/order/get', { id: oB }), '查C2明细')
  const parentB = detB.batches[0].items.find((it) => it.isCombo)
  const payB = ok(await post(A, '/bar/pay/pay', { orderId: oB, method: CASH, amount: 58000, clearTable: false, requestId: rid() }), '结清C2')
  ok(await post(A, '/bar/pay/refund', {
    paymentId: payB, amount: 58000, reason: '全额分项退套餐', requestId: rid(),
    lines: [{ itemId: parentB.id, quantity: 1 }],
  }), '全额分项退C2套餐')
  const wiB = ok(await get(A, '/bar/wine/order-items', { orderId: oB }), '查退后C2可存酒')
  assert.ok(!wiB.products.some((p) => p.productId === pWhiskey && p.left > 0), '全额分项退套餐后子杯麦卡伦可存余量必为0')
  const storeAfterRefundErr = await post(A, '/bar/wine/store', {
    orderId: oB, productId: pWhiskey, customerName: 'B总', customerPhone: phoneA, remain: 100, count: 1, locker: 'B02', requestId: rid(),
  })
  assert.ok(storeAfterRefundErr.code !== 0 && storeAfterRefundErr.code !== 404, '全额分项退套餐后严禁免费存走子杯洋酒')
  ok(await post(A, '/bar/order/clear', { orderId: oB }), '清台C2')

  // P1-5：赠送店内套餐后，订单详情 gifts 分栏只记 1 条父套餐，绝不重复列出 0 元子杯
  const oC = ok(await post(waiterA, '/bar/order/open', { tableId: T.C3, guests: 2 }), '开C3测赠品列表')
  ok(await post(waiterA, '/bar/order/place', { orderId: oC, requestId: rid(), items: [{ productId: comboId, quantity: 1 }] }), 'C3点1套')
  const detC1 = ok(await get(A, '/bar/order/get', { id: oC }), '查C3明细')
  const parentC = detC1.batches[0].items.find((it) => it.isCombo)
  ok(await post(A, '/bar/order/gift-item', { itemId: parentC.id, quantity: 1, reason: '赠1套测明细', requestId: rid() }), '整份赠C3套餐')
  const detC2 = ok(await get(A, '/bar/order/get', { id: oC }), '查赠后C3详情')
  assert.equal(detC2.gifts.length, 1, `赠送1套套餐后 gifts 分栏应仅列1条父套餐，实际: ${JSON.stringify(detC2.gifts)}`)
  assert.equal(detC2.gifts[0].itemId, parentC.id)
  ok(await post(A, '/bar/pay/settle', { orderId: oC, clearTable: true }), '0元结清C3')
})
