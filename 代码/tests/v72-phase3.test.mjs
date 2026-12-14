// 0.7.2 Phase 3（2026-12-14）：退品审批流+挂审拦结账（#4/#5）、团购扫码自动加消费防重（#6）、复台与占桌生成「桌台号-复1」（#11/#12）。
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, rid } from './lib.mjs'

const CASH = 3
let ctx, A, B, noVoidStaff, mgr, t1, t2, p1, p2, grouponId
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

before(async () => {
  ctx = await createShops(['A', 'B'], 'Phase3退品审批核销复台测试')
  ;({ A, B } = ctx.shops)
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'R', start: 1, count: 4, seats: 4 }), '建桌台')
  t1 = { id: ids[0], no: 'R1' }
  t2 = { id: ids[1], no: 'R2' }
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  p1 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '桂花尼格罗尼', price: 8800 }), '建酒1')
  p2 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '黑松露薯条', price: 4800 }), '建酒2')
  grouponId = ok(await post(A, '/bar/groupon/create', {
    platform: 1, type: 1, name: '美团双人微醺套', price: 9900,
    contents: [{ qty: 2, productIds: [p1] }]
  }), '建团购套餐')
  noVoidStaff = await addStaff(A, '外场小陈', { canVoid: false, canRefund: false, canCash: true })
  mgr = await addStaff(A, '店长阿杰', { canVoid: true, canRefund: true, canCash: true, canAdmin: true })
})
after(async () => { await ctx.cleanup() })

test('#4/#5 退品权限分流：无权挂审标「审」并严格拦结账，审核通过变「退」放行，有权直接退', async () => {
  const orderId = ok(await post(noVoidStaff, '/bar/order/open', { tableId: t1.id, guests: 2 }), '开台')
  ok(await post(noVoidStaff, '/bar/order/place', {
    orderId, items: [{ productId: p1, quantity: 1 }, { productId: p2, quantity: 1 }], requestId: rid()
  }), '点两样酒')
  const det1 = ok(await get(noVoidStaff, '/bar/order/get', { id: orderId }), '取单详情')
  const item1 = det1.batches[0].items.find((i) => i.productId === p1)
  const item2 = det1.batches[0].items.find((i) => i.productId === p2)

  // 无权限人员提交退品 -> 挂审（pending）
  const sub1 = ok(await post(noVoidStaff, '/bar/order/void-submit', {
    itemId: item1.id, quantity: 1, reason: '客人点错了'
  }), '无权员工提退品审批')
  assert.equal(sub1.mode, 'pending')
  assert.ok(sub1.requestId > 0)

  // 详情带出 pendingVoidRequestId & open-list 带出 pendingVoidCount = 1
  const det2 = ok(await get(noVoidStaff, '/bar/order/get', { id: orderId }), '挂审后详情')
  const it1Pending = det2.batches[0].items.find((i) => i.id === item1.id)
  assert.equal(it1Pending.pendingVoidQty, 1)
  assert.equal(it1Pending.pendingVoidRequestId, sub1.requestId)
  const openRow = ok(await get(noVoidStaff, '/bar/order/open-list'), '挂审后列表').find((o) => o.id === orderId)
  assert.equal(openRow.pendingVoidCount, 1)

  // 红线：挂审期间严禁收款、签单、结清！
  const blockedPay = await post(mgr, '/bar/pay/pay', {
    orderId, method: CASH, amount: 13600, clearTable: true, requestId: rid()
  })
  assert.equal(blockedPay.code, 1100049001, '挂审期间现金收款必须拦截')
  const blockedCredit = await post(mgr, '/bar/pay/credit-sign', {
    orderId, signer: '陈总', requestId: rid()
  })
  assert.equal(blockedCredit.code, 1100049001, '挂审期间签单必须拦截')

  // 无权限员工自己不能审批
  const selfApprove = await post(noVoidStaff, '/bar/order/void-approve', {
    requestId: sub1.requestId, approve: true
  })
  assert.notEqual(selfApprove.code, 0, '无退品权限不得审批')

  // 有权限店长审批通过 -> 执行真实退品、解除结账拦截
  ok(await post(mgr, '/bar/order/void-approve', { requestId: sub1.requestId, approve: true }), '店长通过审批')
  const det3 = ok(await get(mgr, '/bar/order/get', { id: orderId }), '审批后详情')
  const it1Voided = det3.batches[0].items.find((i) => i.id === item1.id)
  assert.equal(it1Voided.voidQuantity, 1, '应已退 1 份')
  assert.equal(it1Voided.pendingVoidRequestId, null, '审字应已清除')

  // 0.8.0 #5 老板/店长自己点退品也须走一遍审批流程（submit -> pending -> approve）
  const sub2 = ok(await post(mgr, '/bar/order/void-submit', {
    itemId: item2.id, quantity: 1, reason: '售罄换酒'
  }), '店长提交退品审批')
  assert.equal(sub2.mode, 'pending')
  ok(await post(mgr, '/bar/order/void-approve', { requestId: sub2.requestId, approve: true }), '店长审核通过第二样')

  // 现在无挂审，撤台/结清恢复畅通
  ok(await post(mgr, '/bar/pay/settle', { orderId, clearTable: true }), '审批清零后结清清台')
})

test('#6 团购扫码核销自动加入团购关联套餐并标已核，同码防重复且回滚无残留', async () => {
  const orderId = ok(await post(mgr, '/bar/order/open', { tableId: t2.id, guests: 2 }), '开 R2')
  const res = ok(await post(mgr, '/bar/order/groupon-scan-verify', {
    orderId, code: 'MT202612140099', grouponId, requestId: rid()
  }), '扫码核销团购')
  assert.equal(res.grouponName, '美团双人微醺套')
  assert.equal(res.price, 9900)

  const det = ok(await get(mgr, '/bar/order/get', { id: orderId }), '核销后查单')
  const sets = det.batches.flatMap((b) => b.items).filter((i) => i.kind === 1)
  assert.equal(sets.length, 1, '单上应自动加入 1 条团购套餐')
  assert.equal(sets[0].couponCount, 1, '该套餐应已核销 1 张券')

  // 同一团购码再次扫码：必须拦截且事务回滚，单上仍只有 1 条套餐！
  const dup = await post(mgr, '/bar/order/groupon-scan-verify', {
    orderId, code: 'MT202612140099', grouponId, requestId: rid()
  })
  assert.notEqual(dup.code, 0, '重复团购码必须拦截')
  const detAfterDup = ok(await get(mgr, '/bar/order/get', { id: orderId }), '重复拦截后查单')
  const setsAfterDup = detAfterDup.batches.flatMap((b) => b.items).filter((i) => i.kind === 1)
  assert.equal(setsAfterDup.length, 1, '重复核销回滚后不得残留孤儿套餐')

  ok(await post(mgr, '/bar/pay/settle', { orderId, clearTable: true }), '结清 R2')
})

test('#11/#12 复台：空台直接回原桌；原桌被新客人占用时自动生成「R1-复1」，清台后自动隐藏', async () => {
  // 1. R1 开台消费并结清清台
  const oldOrderId = ok(await post(mgr, '/bar/order/open', {
    tableId: t1.id, guests: 3, staffId: mgr.userId, customerName: '老客林先生', remark: '要大冰'
  }), 'R1 旧单开台')
  ok(await post(mgr, '/bar/order/place', {
    orderId: oldOrderId, items: [{ productId: p1, quantity: 1 }], requestId: rid()
  }), 'R1 旧单点酒')
  ok(await post(mgr, '/bar/pay/pay', {
    orderId: oldOrderId, method: CASH, amount: 8800, clearTable: true, requestId: rid()
  }), 'R1 旧单现金结清并清台')

  // 2. 查 R1 当营业日可复台账单
  const cands = ok(await get(mgr, '/bar/order/reopen-candidates', { tableId: t1.id }), '查复台候选')
  const hit = cands.find((c) => c.orderId === oldOrderId)
  assert.ok(hit, '应查到刚才清台的旧单')
  assert.equal(hit.customerName, '老客林先生')
  assert.equal(hit.staffName, '店长阿杰')
  assert.ok(hit.itemsSummary.some((s) => s.includes('桂花尼格罗尼')))

  // 3. 空台复台：直接回 R1
  const r1 = ok(await post(mgr, '/bar/order/reopen-table', { orderId: oldOrderId, tableId: t1.id }), '空台复台')
  assert.equal(r1.spawnedTemp, false)
  assert.equal(r1.tableNo, 'R1')
  ok(await post(mgr, '/bar/pay/settle', { orderId: oldOrderId, clearTable: true }), '再次结清清台 R1')

  // 4. R1 坐了新客人后再次复台旧单 -> 自动生成「R1-复1」，绝不覆盖新客人！
  const newGuestOrderId = ok(await post(mgr, '/bar/order/open', {
    tableId: t1.id, guests: 2, customerName: '新客王总'
  }), '新客占住 R1')

  const r2 = ok(await post(mgr, '/bar/order/reopen-table', { orderId: oldOrderId, tableId: t1.id }), '占桌复台')
  assert.equal(r2.spawnedTemp, true, '原桌被占应生成临时复台桌')
  assert.equal(r2.tableNo, 'R1-复1')

  const openList = ok(await get(mgr, '/bar/order/open-list'), '双桌共存列表')
  assert.ok(openList.some((o) => o.id === newGuestOrderId && o.tableNo === 'R1'), '新客仍在 R1 不受影响')
  assert.ok(openList.some((o) => o.id === oldOrderId && o.tableNo === 'R1-复1' && o.onTable), '旧单挂在 R1-复1 在桌展示')

  // 5. 结清并清台「R1-复1」后，临时桌自动停用隐藏（不再污染日常桌台图）
  ok(await post(mgr, '/bar/pay/settle', { orderId: oldOrderId, clearTable: true }), '结清清台 R1-复1')
  const tablesAfter = ok(await get(mgr, '/bar/table/list'), '清台后桌台表')
  const tempRow = tablesAfter.find((x) => x.no === 'R1-复1')
  assert.equal(tempRow.status, 1, '临时复台桌结清清台后应自动停用隐藏')
})
