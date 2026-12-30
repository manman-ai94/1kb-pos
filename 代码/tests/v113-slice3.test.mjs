// v1.1.3 切片2+3回归测试：
// #4 分类新增默认序号递增（按添加先后顺序展示）
// #7 充值方案允许两种本金相同的方案，充值传 presetId 精准命中赠送
// #8 礼品券默认领取后 90 天有效
// #9 采购入库/商品出库待审核单据可回到编辑界面修改商品与数量
// #10 批量调整商品支持存酒天数（storageDays / clearStorageDays）
// #11（2A）会员储值历史流水全面禁止撤回
// #12（3A）商品券支持单品组，验券时按 groupPicks 选择单品出单 + 防篡改拦截
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, rid } from './lib.mjs'

let ctx, A, B
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let cat1, cat2, areaA, t1, pBeer1, pBeer2, pBeer3, pSnack, pOutside

before(async () => {
  ctx = await createShops(['A', 'B'], 'v113切片3测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'wine'])
  areaA = ok(await post(A, '/bar/area/create', { name: '卡座区' }), '建区域')
  const tids = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'C', start: 1, count: 2, seats: 4 }), '建桌台')
  ;[t1] = tids
  cat1 = ok(await post(A, '/bar/category/create', { name: '精酿啤酒' }), '建分类1')
  cat2 = ok(await post(A, '/bar/category/create', { name: '佐酒小食' }), '建分类2')
  pBeer1 = ok(await post(A, '/bar/product/create', { categoryId: cat1, name: 'IPA精酿', price: 4800, manageStock: true, storagePolicy: 1 }), '建单品1')
  pBeer2 = ok(await post(A, '/bar/product/create', { categoryId: cat1, name: '小麦白啤', price: 4200, manageStock: true, storagePolicy: 2 }), '建单品2')
  pBeer3 = ok(await post(A, '/bar/product/create', { categoryId: cat1, name: '世涛黑啤', price: 5200, manageStock: true }), '建单品3')
  pSnack = ok(await post(A, '/bar/product/create', { categoryId: cat2, name: '椒盐薯条', price: 2800, manageStock: true }), '建小食')
  pOutside = ok(await post(A, '/bar/product/create', { categoryId: cat2, name: '池外干果', price: 3200 }), '建池外商品')
  ok(await post(A, '/bar/shift/open', { floatAmount: 0 }), '开班')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('#4 分类新增默认序号按先后递增', async () => {
  const cat3 = ok(await post(A, '/bar/category/create', { name: '第三分类' }), '建分类3')
  const list = ok(await get(A, '/bar/category/list'), '查分类列表')
  const c1 = list.find((x) => x.id === cat1)
  const c2 = list.find((x) => x.id === cat2)
  const c3 = list.find((x) => x.id === cat3)
  assert.ok(c1 && c2 && c3)
  assert.ok(c1.sort < c2.sort && c2.sort < c3.sort, `期望序号严格递增：${c1.sort} < ${c2.sort} < ${c3.sort}`)
})

test('#10 批量调整商品支持存酒天数自定义与清空恢复默认', async () => {
  const cnt1 = ok(await post(A, '/bar/product/batch-update', {
    productIds: [pBeer1, pBeer2],
    storageDays: 45,
  }), '批量设存酒天数45天')
  assert.equal(cnt1, 2)
  const d1 = ok(await get(A, '/bar/product/get', { id: pBeer1 }), '查pBeer1')
  assert.equal(d1.storageDays, 45)

  const cnt2 = ok(await post(A, '/bar/product/batch-update', {
    productIds: [pBeer1],
    clearStorageDays: true,
  }), '批量清空存酒天数')
  assert.equal(cnt2, 1)
  const d1After = ok(await get(A, '/bar/product/get', { id: pBeer1 }), '再查pBeer1')
  assert.equal(d1After.storageDays, null)
})

test('#7 允许同金额两种充值方案，按 presetId 精准发放对应礼券 + #11（2A）禁止撤回充值流水', async () => {
  const tplA = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '方案A赠券', couponType: 1, totalStock: 100,
    items: [{ productId: pBeer1, quantity: 1 }],
    validMode: 2,
  }), '建方案A礼券')
  const tplB = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '方案B赠券', couponType: 1, totalStock: 100,
    items: [{ productId: pSnack, quantity: 1 }],
    validMode: 2,
  }), '建方案B礼券')

  // #8 校验未传 validDays 时默认 90 天
  const tpls = ok(await get(A, '/bar/member/coupon-templates'), '查礼券模板')
  const hitA = tpls.find((x) => x.id === tplA)
  assert.equal(hitA.validDays, 90, '新建商品券未填有效天数默认应为 90 天')

  // #7 两个同为 ¥500（50000分）本金的固定方案
  ok(await post(A, '/bar/member/plans-save', {
    plans: [
      { name: '畅饮500档A', presetType: 1, principal: 50000, gift: 5000, giftTemplates: [{ templateId: tplA, quantity: 1 }] },
      { name: '欢聚500档B', presetType: 1, principal: 50000, gift: 0, giftPoints: 200, giftTemplates: [{ templateId: tplB, quantity: 2 }] },
    ],
  }), '保存两个同本金500元方案')

  const plans = ok(await get(A, '/bar/member/plans'), '查充值方案列表')
  const planA = plans.find((p) => p.name === '畅饮500档A')
  const planB = plans.find((p) => p.name === '欢聚500档B')
  assert.ok(planA && planB && planA.id !== planB.id, '两同金额方案均应落库并有独立ID')

  // P1-1 回归：再保存一次携带既有 id，两个方案 ID 必须原位保持不变
  ok(await post(A, '/bar/member/plans-save', {
    plans: [
      { id: planA.id, name: '畅饮500档A', presetType: 1, principal: 50000, gift: 5000, giftTemplates: [{ templateId: tplA, quantity: 1 }] },
      { id: planB.id, name: '欢聚500档B', presetType: 1, principal: 50000, gift: 0, giftPoints: 200, giftTemplates: [{ templateId: tplB, quantity: 2 }] },
    ],
  }), '原地更新充值方案')
  const plansAfter = ok(await get(A, '/bar/member/plans'), '再查充值方案')
  assert.equal(plansAfter.find((p) => p.name === '畅饮500档A').id, planA.id, '方案A主键必须保持不变')
  assert.equal(plansAfter.find((p) => p.name === '欢聚500档B').id, planB.id, '方案B主键必须保持不变')

  // P1-1 回归：传不存在的 presetId 时严禁静默回退命中其他方案
  const txnBogus = ok(await post(A, '/bar/member/topup', {
    phone: '13900139779', name: '无匹配客', principal: 50000, gift: 0, payMethod: 1, presetId: 99999999, requestId: rid('tpBogus'),
  }), '传失效presetId仅按基础储值入账')
  const bogusCoupons = ok(await get(A, '/bar/member/coupons', { topupTxnId: txnBogus }), '查失效presetId赠券')
  assert.equal(bogusCoupons.length, 0, '失效presetId严禁静默回退错发方案B礼券')

  // 选方案 B 充值（传 presetId = planB.id）
  const phone = '13900139771'
  const txnId = ok(await post(A, '/bar/member/topup', {
    phone, name: '赵老板', principal: 50000, gift: 0, payMethod: 1, presetId: planB.id, requestId: rid('tpB'),
  }), '按方案B充值500')

  const card = ok(await get(A, '/bar/member/find', { phone }), '查会员卡')
  assert.equal(card.principalBalance, 50000)
  assert.equal(card.giftBalance, 0)
  assert.equal(card.points, 200, '应精准命中方案B送200积分')

  const coupons = ok(await get(A, '/bar/member/coupons', { topupTxnId: txnId }), '查本次充值赠券')
  assert.equal(coupons.length, 2, '应精准发放方案B的2张礼券')
  assert.equal(coupons[0].templateId, tplB)

  // 1.5.0 #6a：恢复当营业日安全受控撤充（同日可撤并回滚积分与附赠券；跨日拦截由 v150-slice2 覆盖）
  const undoRes = await post(A, '/bar/member/topup-undo', { txnId, reason: '当营业日测试撤回', requestId: rid('undo150') })
  assert.equal(undoRes.code, 0, '1.5.0 #6a：当营业日未消耗充值允许店主撤回')
  const cardAfterUndo = ok(await get(A, '/bar/member/find', { phone }), '查撤后会员卡')
  assert.equal(cardAfterUndo.principalBalance, 0)
  assert.equal(cardAfterUndo.points, 0)
})

test('#12（3A）商品券单品组配置、发券、验券选品与防篡改校验', async () => {
  // 创建固定小食 + 单品组（精酿3选2）组合商品券
  const tplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '微醺自选券',
    couponType: 1,
    totalStock: 100,
    items: [{ productId: pSnack, quantity: 1 }],
    groups: [
      {
        name: '精酿任选组',
        pickQty: 2,
        items: [
          { productId: pBeer1, quantity: 1 },
          { productId: pBeer2, quantity: 2 },
          { productId: pBeer3, quantity: 1 },
        ],
      },
    ],
    validMode: 2,
  }), '创建含单品组商品券')

  const tpls = ok(await get(A, '/bar/member/coupon-templates'), '查模板列表')
  const tpl = tpls.find((x) => x.id === tplId)
  assert.ok(tpl && Array.isArray(tpl.groups) && tpl.groups.length === 1)
  assert.equal(tpl.groups[0].pickQty, 2)
  assert.equal(tpl.groups[0].items.length, 3)

  // 给会员发 2 张
  const phone = '13900139772'
  const cardId = ok(await post(A, '/bar/member/create', { phone, name: '林小姐' }), '建会员卡')
  ok(await post(A, '/bar/member/coupon-issue', {
    cardId, items: [{ templateId: tplId, quantity: 2 }], requestId: rid('iss12'),
  }), '发2张自选券')

  const myCoupons = ok(await get(A, '/bar/member/coupons', { phone }), '查会员券包')
  assert.equal(myCoupons.length, 2)
  assert.equal(myCoupons[0].groups.length, 1, '会员券应完整快照单品组')

  // P1-5 回归：按码直查单张 1K 商品券应返回完整单品组
  const byCode = ok(await get(A, '/bar/member/coupons', { code: myCoupons[0].code }), '按券码直查单品组礼券')
  assert.equal(byCode.length, 1)
  assert.equal(byCode[0].groups.length, 1)

  const oid = ok(await post(A, '/bar/order/open', { tableId: t1, guests: 2 }), '开C1')

  // 1) 不传 groupPicks 必须被拦截
  const missPick = await post(A, '/bar/order/groupon-scan-verify', {
    orderId: oid, code: myCoupons[0].code, requestId: rid('v-miss'),
  })
  assert.notEqual(missPick.code, 0, '含单品组的券不传 groupPicks 必须被拦')

  // 2) 传池外商品必须被拦截
  const badPool = await post(A, '/bar/order/groupon-scan-verify', {
    orderId: oid, code: myCoupons[0].code,
    groupPicks: [{ groupIndex: 0, productIds: [pBeer1, pOutside] }],
    requestId: rid('v-badpool'),
  })
  assert.notEqual(badPool.code, 0, '选择单品组池外商品必须被拦')

  // 3) 数量不符（只选 1 种，需选 2 种）必须被拦截
  const badCnt = await post(A, '/bar/order/groupon-scan-verify', {
    orderId: oid, code: myCoupons[0].code,
    groupPicks: [{ groupIndex: 0, productIds: [pBeer1] }],
    requestId: rid('v-badcnt'),
  })
  assert.notEqual(badCnt.code, 0, '少选单品种类必须被拦')

  // 4) 合法选择（pBeer1×1 + pBeer2×2）核销成功
  ok(await post(A, '/bar/order/groupon-scan-verify', {
    orderId: oid, code: myCoupons[0].code,
    groupPicks: [{ groupIndex: 0, productIds: [pBeer1, pBeer2] }],
    requestId: rid('v-ok'),
  }), '单品组商品券合法核销')

  const detail = ok(await get(A, '/bar/order/get', { id: oid }), '查订单明细')
  const items = (detail.batches || []).flatMap((b) => b.items || [])
  const hitSnack = items.find((i) => i.productId === pSnack)
  const hitB1 = items.find((i) => i.productId === pBeer1)
  const hitB2 = items.find((i) => i.productId === pBeer2)
  assert.ok(hitSnack && hitSnack.quantity === 1, '固定商品应自动挂入')
  assert.ok(hitB1 && hitB1.quantity === 1, '自选单品1应挂入1份')
  assert.ok(hitB2 && hitB2.quantity === 2, '自选单品2应按组内数量挂入2份')
  assert.ok(!items.some((i) => i.productId === pBeer3), '未选中的单品3不应挂入')

  // 清理桌台（赠品全退或结清）
  ok(await post(A, '/bar/pay/settle', { orderId: oid, clearTable: true }), '0元结清C1')
})

test('#9 采购入库与商品出库待审单支持回到编辑界面修改商品与数量', async () => {
  // 1.1.4 #1 结账实时扣减 XS，记录测试前基准余额再验证 CG(+25/+8) 与 TH(-5) 精确增量
  const ov0 = ok(await get(A, '/bar/stock/overview'), '查测试前基准库存')
  const base1 = ov0.items.find((x) => x.productId === pBeer1)?.qty ?? 0
  const base2 = ov0.items.find((x) => x.productId === pBeer2)?.qty ?? 0

  // 1) 新建待审采购入库单（pBeer1 × 10）
  const createdIn = ok(await post(A, '/bar/stock/doc/create', {
    docType: 'CG',
    remark: '初始待审采购',
    approveImmediately: false,
    items: [{ productId: pBeer1, qty: 10, unitPriceFen: 1500 }],
    requestId: rid('cg-init'),
  }), '建待审采购入库单')
  assert.equal(createdIn.status, 0)

  // 修改该待审单为 pBeer1 × 25 + pBeer2 × 8
  const updatedIn = ok(await post(A, '/bar/stock/doc/update', {
    id: createdIn.id,
    docType: 'CG',
    remark: '修改后采购单',
    approveImmediately: false,
    items: [
      { productId: pBeer1, qty: 25, unitPriceFen: 1600 },
      { productId: pBeer2, qty: 8, unitPriceFen: 1200 },
    ],
  }), '编辑待审采购入库单')
  assert.equal(updatedIn.id, createdIn.id)
  assert.equal(updatedIn.status, 0)

  // 审核生效并检查库存准确增加 +25 & +8
  ok(await post(A, '/bar/stock/doc/approve', { id: createdIn.id }), '审核修改后的采购单')
  const ov1 = ok(await get(A, '/bar/stock/overview'), '查库存总览')
  assert.equal(ov1.items.find((x) => x.productId === pBeer1)?.qty, base1 + 25)
  assert.equal(ov1.items.find((x) => x.productId === pBeer2)?.qty, base2 + 8)

  // 已审核单据禁止再编辑
  const editApproved = await post(A, '/bar/stock/doc/update', {
    id: createdIn.id,
    items: [{ productId: pBeer1, qty: 99 }],
  })
  assert.notEqual(editApproved.code, 0, '已审核入库单禁止编辑')

  // 2) 新建待审退货出库单，编辑数量并直接保存审核
  const createdOut = ok(await post(A, '/bar/stock/doc/create', {
    docType: 'TH',
    approveImmediately: false,
    items: [{ productId: pBeer1, qty: 2 }],
    requestId: rid('th-init'),
  }), '建待审出库单')
  const updatedOut = ok(await post(A, '/bar/stock/doc/update', {
    id: createdOut.id,
    docType: 'TH',
    approveImmediately: true,
    items: [{ productId: pBeer1, qty: 5 }],
  }), '编辑待审出库单并直接审核')
  assert.equal(updatedOut.status, 1)

  const ov2 = ok(await get(A, '/bar/stock/overview'), '查出库后库存')
  assert.equal(ov2.items.find((x) => x.productId === pBeer1)?.qty, base1 + 20, '+25 - 5 = +20')

  // 跨租户 B 不能编辑 A 的待审单
  const pendingA = ok(await post(A, '/bar/stock/doc/create', {
    docType: 'CG', approveImmediately: false, items: [{ productId: pBeer1, qty: 1 }], requestId: rid('cg-iso'),
  }), 'A建待审单')
  const crossEdit = await post(B, '/bar/stock/doc/update', {
    id: pendingA.id, items: [{ productId: pBeer1, qty: 100 }],
  })
  assert.notEqual(crossEdit.code, 0, '跨门店禁止编辑待审出入库单')
})
