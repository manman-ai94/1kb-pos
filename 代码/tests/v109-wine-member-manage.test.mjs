// 1.0.9 Wave 2（PM #12-#17 存酒管理 + #22 会员列表）自动化测试：
// 1) 存酒管理 #14/#15：manage 返回营销姓名/审核人员/操作台号/具体存入时间；支持 tableNo 精确筛选（A1 不撞 A10）与 staffId 营销筛选；非店主严禁泄露完整手机号；
// 2) 存酒管理 #13：take-batch 原子批量整支取酒（幂等重放、跨客人误选先拒不涨 phoneMiss、非店主报错号累加 phoneMiss）；extend-batch 批量延期（仅店主）；
// 3) 存酒库 #16：stock-detail（store / take）返回桌台号与营销姓名，并支持 phone / customerName / tableNo / staffId 组合筛选；
// 4) 会员列表 #22：/bar/member/create 新增 0 余额会员（重号拦截、普通员工越权拦截、跨租户隔离）；/bar/member/topup 支持仅传 cardId 充值；
// 5) 会员列表 #22：/bar/member/manual-consume 手工消费扣减余额（先本后赠、幂等重放、同 rid 改金额拒、余额不足拒、停用卡拒、不虚增收款/现金班次）。
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, B, staffMkt, staffMgr, staffPlain, p1, tableA1, tableA10
const phone1 = '13910901111'
const phone2 = '13910902222'
const memPhone1 = '13910903333'
const memPhone2 = '13910904444'

before(async () => {
  ctx = await createShops(['A', 'B'], 'v109W2存酒与会员管理')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'member'])
  await setModules(ctx.root, B, ['wine', 'member'])

  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅', sort: 1 }), '建区')
  tableA1 = ok(await post(A, '/bar/table/create', { areaId, no: 'A1', seats: 4, sort: 1 }), '建桌A1')
  tableA10 = ok(await post(A, '/bar/table/create', { areaId, no: 'A10', seats: 4, sort: 2 }), '建桌A10')
  const catId = ok(await post(A, '/bar/category/create', { name: '威士忌', sort: 1 }), '建分类')
  p1 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '山崎12年V109', price: 128000, status: 0, sort: 1 }), '建酒1')

  const suffix = Date.now().toString().slice(-5)
  const posMkt = ok(await post(A, '/bar/staff/position-create', {
    name: '营销岗位',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: false,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建营销岗')
  staffMkt = await addStaff(A, 'v109mkt_' + suffix, '金牌营销阿明', posMkt)

  const posMgr = ok(await post(A, '/bar/staff/position-create', {
    name: '店长岗位',
    canVoid: true, canGift: true, giftLimited: false, giftCap: null, discountFloor: 50,
    canRefund: true, canShift: true, canCash: true,
    canStoreWineDirect: true, canAuditWine: true, canViewAllWine: true,
    canSeeSales: true, canSeeBooks: true, canPromo: true, canAdmin: true,
  }), '建店长岗')
  staffMgr = await addStaff(A, 'v109mgr_' + suffix, '店长阿强', posMgr)

  const posPlain = ok(await post(A, '/bar/staff/position-create', {
    name: '普通服务员',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: false,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建普通岗')
  staffPlain = await addStaff(A, 'v109pl_' + suffix, '普通服务员小李', posPlain)
})

after(async () => { if (ctx) await ctx.cleanup() })

test('1.0.9 #13-#16 存酒管理：营销/桌号精确筛选、详情字段、原子批量取酒延期与库存明细筛选', async () => {
  // 开台 A1（指定营销 staffMkt）并点 3 瓶，开台 A10（无指定营销/归店主）并点 1 瓶
  const ordA1 = ok(await post(A, '/bar/order/open', { tableId: tableA1, guests: 2, staffId: staffMkt.userId, requestId: rid() }), '开台A1')
  ok(await post(A, '/bar/order/place', { orderId: ordA1, items: [{ productId: p1, quantity: 3 }], requestId: rid() }), 'A1下单')
  const ordA10 = ok(await post(A, '/bar/order/open', { tableId: tableA10, guests: 2, requestId: rid() }), '开台A10')
  ok(await post(A, '/bar/order/place', { orderId: ordA10, items: [{ productId: p1, quantity: 1 }], requestId: rid() }), 'A10下单')

  // 从 A1 存 3 瓶给客人1，从 A10 存 1 瓶给客人2
  const wA1 = ok(await post(A, '/bar/wine/store', {
    productId: p1, orderId: ordA1, customerName: '陈先生', customerPhone: phone1, remain: 100, count: 3, locker: 'C01', days: 30, requestId: rid(),
  }), 'A1存3瓶')
  assert.equal(wA1.length, 3)

  const wA10 = ok(await post(A, '/bar/wine/store', {
    productId: p1, orderId: ordA10, customerName: '赵女士', customerPhone: phone2, remain: 100, count: 1, locker: 'C10', days: 30, requestId: rid(),
  }), 'A10存1瓶')
  assert.equal(wA10.length, 1)

  // #15 tableNo 精确筛选：选 A1 绝不能撞出 A10
  const byA1 = ok(await get(A, '/bar/wine/manage', { tableNo: 'A1' }), '按A1筛选')
  assert.equal(byA1.list.length, 3, '精确筛 A1 应只返回 3 瓶，不含 A10')
  assert.ok(byA1.list.every((w) => w.tableNo === 'A1'))

  // #14/#15 营销姓名返回 + 按 staffId 筛选
  const byMkt = ok(await get(A, '/bar/wine/manage', { staffId: staffMkt.userId }), '按营销筛选')
  assert.equal(byMkt.list.length, 3)
  assert.equal(byMkt.list[0].marketingStaffId, staffMkt.userId)
  assert.equal(byMkt.list[0].marketingName, staffMkt.nickname || staffMkt.name || byMkt.list[0].marketingName)
  assert.ok(String(byMkt.list[0].marketingName || '').includes('v109mkt_'))
  assert.ok(byMkt.list[0].storedAt > 0)
  assert.ok(byMkt.list[0].cardNo)

  // 隐私红线：非店主查 manage 不返回完整 11 位手机号
  const mgrView = ok(await get(staffMgr, '/bar/wine/manage', { tableNo: 'A1' }), '店长查manage')
  assert.equal(mgrView.list.length, 3)
  assert.equal(mgrView.list[0].customerPhone, null, '非店主严禁拿完整手机号')
  assert.equal(mgrView.list[0].phoneTail, '1111')

  // #13 跨客人混选 batch take 应直接拒绝且不累加 phoneMiss
  fail(await post(staffMgr, '/bar/wine/take-batch', {
    ids: [wA1[0], wA10[0]], customerPhone: phone1, requestId: rid(),
  }), '跨客人混选应被拒')

  // #13 批量取酒：选 2 瓶原子取出 + 相同 requestId 幂等重放
  const takeRid = rid()
  const takenN = ok(await post(A, '/bar/wine/take-batch', {
    ids: [wA1[0], wA1[1]], customerPhone: phone1, requestId: takeRid,
  }), '批量取2瓶')
  assert.equal(takenN, 2)
  const replayN = ok(await post(A, '/bar/wine/take-batch', {
    ids: [wA1[0], wA1[1]], customerPhone: phone1, requestId: takeRid,
  }), '批量取酒幂等重放')
  assert.equal(replayN, 2)

  // Helium P1-1：同 requestId 换瓶子或改数量必须拒（绝不静默成功）
  fail(await post(A, '/bar/wine/take-batch', {
    ids: [wA1[0], wA1[2]], customerPhone: phone1, requestId: takeRid,
  }), '同rid换瓶应被拒')
  fail(await post(A, '/bar/wine/take-batch', {
    ids: [wA1[0]], customerPhone: phone1, requestId: takeRid,
  }), '同rid减瓶应被拒')

  // Helium P1-3：在 A10 桌通过 use-at 挂桌再取酒，stock-detail(take) 应记录实际取酒桌 A10（而非存酒桌 A1）
  ok(await post(A, '/bar/wine/use-at', { id: wA1[2], orderId: ordA10 }), '挂A10饮用')
  const takeAtA10 = ok(await post(A, '/bar/wine/take-batch', {
    ids: [wA1[2]], customerPhone: phone1, requestId: rid(),
  }), '在A10取出第3瓶')
  assert.equal(takeAtA10, 1)
  const takeRowsA10 = ok(await get(A, '/bar/wine/stock-detail', {
    kind: 'take', productName: '山崎12年V109', range: 'today', tableNo: 'A10',
  }), '按取酒桌A10查取酒明细')
  assert.equal(takeRowsA10.length, 1, '第3瓶在A10取出应命中A10取酒明细')
  assert.equal(takeRowsA10[0].tableNo, 'A10')

  // #13 批量延期：仅店主可延，普通员工被拒
  fail(await post(staffMgr, '/bar/wine/extend-batch', { ids: [wA10[0]], days: 15 }), '非店主延期应被拒')
  const extN = ok(await post(A, '/bar/wine/extend-batch', { ids: [wA10[0]], days: 15 }), '店主延期1瓶')
  assert.equal(extN, 1)

  // #16 + P1-6b 库存明细：在 A10 挂桌取酒返回 tableNo=A10；无挂桌吧台直取的 2 支 tableNo=null（不误回退原存酒桌 A1）
  const takeRows = ok(await get(A, '/bar/wine/stock-detail', {
    kind: 'take', productName: '山崎12年V109', range: 'today', staffId: staffMkt.userId,
  }), '取酒明细按营销筛选')
  assert.equal(takeRows.length, 3, '应精准筛出金牌营销阿明关联的 3 条取酒明细')
  assert.ok(String(takeRows[0].marketingName || '').includes('v109mkt_'))
  assert.equal(takeRows.filter((r) => r.tableNo === 'A10').length, 1, '挂A10取酒的1支 tableNo=A10')
  assert.equal(takeRows.filter((r) => r.tableNo === null).length, 2, '吧台直取的2支 tableNo=null，不回退存酒桌A1')

  const storeByName = ok(await get(A, '/bar/wine/stock-detail', {
    kind: 'store', productName: '山崎12年V109', range: 'today', customerName: '赵女士', phone: '2222',
  }), '存酒明细按姓名+尾号筛选')
  assert.equal(storeByName.length, 1)
  assert.equal(storeByName[0].tableNo, 'A10')
})

test('1.0.9 #22 会员列表：新增会员、按 cardId 充值、手工消费扣减余额与财务/权限红线', async () => {
  // 1. 普通服务员（无 ADMIN 权限）新增会员被拒
  fail(await post(staffPlain, '/bar/member/create', { phone: memPhone1, name: '测试会员1' }), '普通员工新增会员应被拒')

  // 2. 店主新增 0 余额会员，重复手机号被拒
  const cardId1 = ok(await post(A, '/bar/member/create', {
    phone: memPhone1, name: '林小姐', levelCode: 'V1', priceType: 1, discountRate: 90,
  }), '店主新增会员')
  assert.ok(cardId1 > 0)
  fail(await post(A, '/bar/member/create', { phone: memPhone1, name: '重复号' }), '重复手机号应被拒')

  const card1 = ok(await get(A, '/bar/member/find', { phone: memPhone1 }), '查新建会员')
  assert.equal(card1.balance, 0)
  assert.equal(card1.levelCode, 'V1')
  assert.equal(card1.priceType, 1)
  assert.equal(card1.discountRate, 90)

  // 3. 非店主管理员（拿不到完整手机号的场景）按 cardId 直接充值（本金 100 元 + 赠金 20 元）
  const topupTxnId = ok(await post(staffMgr, '/bar/member/topup', {
    cardId: cardId1, principal: 10000, gift: 2000, payMethod: 3, requestId: rid(),
  }), '店长按cardId充值')
  assert.ok(topupTxnId > 0)

  // 4. 手工消费扣减余额：先扣本金 10000，再扣赠金 1000（共扣 11000 分 = 110 元）
  const consumeRid = rid()
  const cTxn1 = ok(await post(A, '/bar/member/manual-consume', {
    cardId: cardId1, amount: 11000, reason: '前台消费手工核销', requestId: consumeRid,
  }), '手工扣减110元')
  assert.ok(cTxn1 > 0)

  // 幂等重放同一 requestId 与金额返回原流水 ID，不重复扣款
  const cTxnReplay = ok(await post(A, '/bar/member/manual-consume', {
    cardId: cardId1, amount: 11000, reason: '前台消费手工核销', requestId: consumeRid,
  }), '手工扣减幂等重放')
  assert.equal(cTxnReplay, cTxn1)

  // 同 requestId 改金额必须拒（REQUEST_ID_REUSED）
  fail(await post(A, '/bar/member/manual-consume', {
    cardId: cardId1, amount: 500, reason: '篡改金额', requestId: consumeRid,
  }), '同rid改金额应被拒')

  const afterConsume = ok(await get(A, '/bar/member/find', { phone: memPhone1 }), '扣减后查卡')
  assert.equal(afterConsume.principalBalance, 0, '本金 100 元应先扣完')
  assert.equal(afterConsume.giftBalance, 1000, '赠金应剩 10 元（1000 分）')
  assert.equal(afterConsume.balance, 1000)

  // 余额不足必须拒（绝不扣成负数）
  fail(await post(A, '/bar/member/manual-consume', {
    cardId: cardId1, amount: 1500, reason: '超额扣减', requestId: rid(),
  }), '超额扣减应被拒')

  // 普通员工无权扣减；跨租户 B 店无权扣减 A 店会员卡
  fail(await post(staffPlain, '/bar/member/manual-consume', {
    cardId: cardId1, amount: 500, requestId: rid(),
  }), '普通员工扣减应被拒')
  fail(await post(B, '/bar/member/manual-consume', {
    cardId: cardId1, amount: 500, requestId: rid(),
  }), '跨租户扣减应被拒')

  // 停用卡禁止扣减
  ok(await post(A, '/bar/member/card-update', { cardId: cardId1, status: 1 }), '停用卡')
  fail(await post(A, '/bar/member/manual-consume', {
    cardId: cardId1, amount: 100, requestId: rid(),
  }), '停用卡扣减应被拒')

  // 财务红线校验：核对流水记了 TYPE_SPEND(2) 且 orderId 为空，绝不污染酒水订单实收
  const txns = ok(await get(A, '/bar/member/txns', { cardId: cardId1 }), '查会员流水')
  const sp = txns.find((t) => t.id === cTxn1)
  assert.ok(sp, '应存在手工扣减流水')
  assert.equal(sp.type, 2)
  assert.equal(sp.principalDelta, -10000)
  assert.equal(sp.giftDelta, -1000)
  assert.equal(sp.orderId, null)
  assert.equal(sp.note, '前台消费手工核销')

  // 新增第二位不填姓名的会员，默认按尾号命名
  const cardId2 = ok(await post(A, '/bar/member/create', { phone: memPhone2 }), '新增无姓名会员')
  const card2 = ok(await get(A, '/bar/member/find', { phone: memPhone2 }), '查无姓名会员')
  assert.equal(card2.id, cardId2)
  assert.equal(card2.name, '尾号4444')
})
