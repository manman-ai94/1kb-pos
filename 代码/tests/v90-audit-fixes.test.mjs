// 0.9.0 最强档红队审计（gemini-4-hydrogen-xhigh）全部 P0/P1 修复回归测试
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid } from './lib.mjs'

const CASH = 3
const WX = 1
let ctx, A, waiter, adminOnly, voidMgr
const tables = []
let p50, p88, p88b, p150
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const nextTable = () => { const t = tables.shift(); assert.ok(t, '桌台不够用了'); return t }

before(async () => {
  ctx = await createShops(['A'], 'v90-AuditFixes')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['member'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'H', start: 1, count: 8, seats: 4 }), '建桌台')
  ids.forEach((id, i) => tables.push({ id, no: 'H' + (i + 1) }))
  const catId = ok(await post(A, '/bar/category/create', { name: '特调' }), '建分类')
  p50 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '苏打50', price: 5000 }), '50元')
  p88 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '尼格罗尼88', price: 8800 }), '88A')
  p88b = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '教父88', price: 8800 }), '88B')
  p150 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '麦卡伦150', price: 15000 }), '150')
  waiter = await addStaff(A, '外场小陈', { canCash: true, canGift: true, giftCap: 5000 })
  adminOnly = await addStaff(A, '主管阿明', { canCash: true, canGift: true, giftCap: 5000, canAdmin: true, canVoid: false, canSeeSales: true })
  voidMgr = await addStaff(A, '店长林夕', { canCash: true, canVoid: true, canRefund: true, canAdmin: true })
})
after(async () => { await ctx.cleanup() })

test('P0-2a & P0-2b：换品后禁走单笔 refundPaidItem；会员卡按品补差精准扣 62 元并自动释放出品', async () => {
  const phone = '13977776666'
  ok(await post(A, '/bar/member/topup', { phone, name: '张总', principal: 50000, gift: 0, payMethod: WX, requestId: rid() }), '充值500')
  const card = ok(await get(A, '/bar/member/find', { phone }), '查卡')

  const t = nextTable()
  const orderId = ok(await post(waiter, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台H1')
  ok(await post(waiter, '/bar/order/place', {
    orderId, items: [{ productId: p88, quantity: 1 }, { productId: p50, quantity: 1 }], requestId: rid(),
  }), '点88+50')
  const d1 = ok(await get(waiter, '/bar/order/get', { id: orderId }), '查单1')
  const item88 = d1.batches[0].items.find((i) => i.productId === p88)
  ok(await post(waiter, '/bar/pay/pay-items', { orderId, method: CASH, itemIds: [item88.id], requestId: rid() }), '先付88')

  const sub = ok(await post(waiter, '/bar/approval/swap-submit', {
    itemId: item88.id, newProductId: p150, newQuantity: 1, reason: '升级150',
  }), '提换品')
  ok(await post(voidMgr, '/bar/approval/review', { requestId: sub.requestId, approve: true }), '同意高价换品')
  const swapNew = ok(await get(A, '/bar/order/get', { id: orderId }), '查新品').batches.flatMap((b) => b.items).find((i) => i.productId === p150)

  // 用会员卡精准补差 6200 分（同桌仍有 50 元未付酒）
  const sms = ok(await post(voidMgr, '/bar/member/sms-send', { phone, scene: 'member_pay' }), '发码')
  ok(await post(voidMgr, '/bar/member/pay', {
    orderId, cardId: card.id, amount: 6200, itemIds: [swapNew.id], smsCode: sms.mockCode, requestId: rid(),
  }), '会员卡精准补差62元')

  const dAfter = ok(await get(A, '/bar/order/get', { id: orderId }), '补差后查单')
  const released = dAfter.batches.flatMap((b) => b.items).find((i) => i.id === swapNew.id)
  assert.equal(released.swapDiffPending, false, '会员卡补差后必须释放待补差')
  assert.equal(released.held, false, '会员卡补差后必须解除挂起出票')
  assert.equal(released.paidMark, true)

  const cardAfter = ok(await get(A, '/bar/member/find', { phone }), '扣卡后查余额')
  assert.equal(cardAfter.balance, 50000 - 6200, '会员卡必须精准扣 62 元，一分不多')

  // P0-2a：换品后的商品禁止走单笔 refundPaidItem（必须走退品审批 + 手动分渠道退款）
  const badRef = await post(A, '/bar/pay/refund-item', { itemId: swapNew.id, reason: '测试退' })
  assert.equal(badRef.code, 1100049017, '换品商品不得走单笔 refundPaidItem')
})

test('P0-2c & P0-2d：在座已结清台平价换品保持结清态；cancelSwapDiff 权限校验并清理调账流水', async () => {
  // 场景1：在座已结清台平价换品后应自动重新结清（STATUS_PAID）
  const t2 = nextTable()
  const o2 = ok(await post(voidMgr, '/bar/order/open', { tableId: t2.id, guests: 2 }), '开台H2')
  ok(await post(voidMgr, '/bar/order/place', { orderId: o2, items: [{ productId: p88, quantity: 1 }], requestId: rid() }), '点88')
  ok(await post(voidMgr, '/bar/pay/pay', { orderId: o2, method: CASH, amount: 8800, clearTable: false, requestId: rid() }), '付清留桌')
  const d2 = ok(await get(voidMgr, '/bar/order/get', { id: o2 }), '查H2')
  assert.equal(d2.status, 1, '此时为已结清留桌')
  const it88 = d2.batches[0].items[0]
  const sub2 = ok(await post(voidMgr, '/bar/approval/swap-submit', { itemId: it88.id, newProductId: p88b, newQuantity: 1, reason: '平价换' }), '有权限直接平价换')
  assert.equal(sub2.mode, 'swapped', '0.9.2 #6 有退品权限人员平价换品直接生效免审批')
  const d2After = ok(await get(voidMgr, '/bar/order/get', { id: o2 }), '平价换后查H2')
  assert.equal(d2After.status, 1, '原已结清单平价换品后必须保持 STATUS_PAID 已结清态，不丢失结清记录')

  // 场景2：cancelSwapDiff 拦截无权店员，且取消后清理 swap-void 幽灵退品记录
  const t3 = nextTable()
  const o3 = ok(await post(waiter, '/bar/order/open', { tableId: t3.id, guests: 2 }), '开台H3')
  ok(await post(waiter, '/bar/order/place', { orderId: o3, items: [{ productId: p88, quantity: 1 }], requestId: rid() }), '点88')
  const it3 = ok(await get(waiter, '/bar/order/get', { id: o3 }), '查H3').batches[0].items[0]
  ok(await post(waiter, '/bar/pay/pay-items', { orderId: o3, method: CASH, itemIds: [it3.id], requestId: rid() }), '付88')
  const sub3 = ok(await post(waiter, '/bar/approval/swap-submit', { itemId: it3.id, newProductId: p150, newQuantity: 1, reason: '换150' }), '提换150')
  ok(await post(voidMgr, '/bar/approval/review', { requestId: sub3.requestId, approve: true }), '同意换150')
  const new3 = ok(await get(A, '/bar/order/get', { id: o3 }), '查H3新品').batches.flatMap((b) => b.items).find((i) => i.productId === p150)

  const deniedCancel = await post(waiter, '/bar/approval/cancel-swap-diff', { itemId: new3.id })
  assert.notEqual(deniedCancel.code, 0, '无退品权限普通店员不得擅自取消换品待补差')

  ok(await post(voidMgr, '/bar/approval/cancel-swap-diff', { itemId: new3.id }), '店长取消待补差')
  const dayLog = ok(await get(A, '/bar/order/day-log'), '查今日日志')
  const ghostVoid = (dayLog.adjusts || []).find((a) => a.orderId === o3 && String(a.reason || '').includes('换品退原品'))
  assert.equal(ghostVoid, undefined, '取消待补差后必须清理 swap-void 调账记录，不残留幽灵退品')
})

test('P0-3 & P0-4 & P1-5：严禁自审超额赠、严禁越权驳回、在座已结清台可点赠送、多选超额赠全量锁款、看板配置仅店主', async () => {
  const t4 = nextTable()
  const o4 = ok(await post(adminOnly, '/bar/order/open', { tableId: t4.id, guests: 2 }), '开台H4')
  ok(await post(adminOnly, '/bar/order/place', {
    orderId: o4, items: [{ productId: p88, quantity: 1 }, { productId: p88b, quantity: 1 }], requestId: rid(),
  }), '点两杯88')
  const d4 = ok(await get(adminOnly, '/bar/order/get', { id: o4 }), '查H4')
  const [itA, itB] = d4.batches[0].items

  // 主管阿明（canAdmin=true, canVoid=false）提交多选超额赠送审批
  const ogSub = ok(await post(adminOnly, '/bar/approval/over-gift-submit', {
    orderId: o4, itemIds: [itA.id, itB.id], reason: '测试自审拦截',
  }), '主管提交超额赠')

  // P0-3：非店主主管严禁自审自批自己的超额赠送！
  const selfApprove = await post(adminOnly, '/bar/approval/review', { requestId: ogSub.requestId, approve: true })
  assert.equal(selfApprove.code, 1100049019, '非店主严禁自审自己的超额赠送审批')

  // P0-4：多选超额赠的第二个商品 itB 也必须被按品付款拦截！
  const paySecond = await post(waiter, '/bar/pay/pay-items', { orderId: o4, method: CASH, itemIds: [itB.id], requestId: rid() })
  assert.equal(paySecond.code, 1100049001, '多选超额赠中第 2 个商品挂审期间必须禁止付款')

  // P0-3：普通店员查审批列表看不到他人审批单
  const waiterSees = ok(await get(waiter, '/bar/approval/list', { tab: 'pending' }), '普通店员查待审')
  assert.equal(waiterSees.some((x) => x.id === ogSub.requestId), false, '普通店员不得看到他人的审批单')

  // P0-3：无退品权的 canAdmin 不得驳回退品单
  const t5 = nextTable()
  const o5 = ok(await post(waiter, '/bar/order/open', { tableId: t5.id, guests: 2 }), '开台H5')
  ok(await post(waiter, '/bar/order/place', { orderId: o5, items: [{ productId: p50, quantity: 1 }], requestId: rid() }), '点50')
  const it5 = ok(await get(waiter, '/bar/order/get', { id: o5 }), '查H5').batches[0].items[0]
  const vSub = ok(await post(waiter, '/bar/order/void-submit', { itemId: it5.id, quantity: 1, reason: '退' }), '提退品')
  const crossReject = await post(adminOnly, '/bar/approval/review', { requestId: vSub.requestId, approve: false })
  assert.notEqual(crossReject.code, 0, '无退品权的管理员不得越权驳回退品审批')

  // P0-4：在座已结清桌台调用 place-gift（赠送点单）必须走 takeOver 自动开新单并赠送成功！
  const t6 = nextTable()
  const o6 = ok(await post(voidMgr, '/bar/order/open', { tableId: t6.id, guests: 2 }), '开台H6')
  ok(await post(voidMgr, '/bar/order/place', { orderId: o6, items: [{ productId: p50, quantity: 1 }], requestId: rid() }), '点50')
  ok(await post(voidMgr, '/bar/pay/pay', { orderId: o6, method: CASH, amount: 5000, clearTable: false, requestId: rid() }), '付清留桌H6')
  ok(await post(A, '/bar/order/place-gift', {
    orderId: o6, items: [{ productId: p50, quantity: 1 }], reason: '付完后送一杯', requestId: rid(),
  }), '已结清留桌台点赠送必须成功不报ORDER_NOT_OPEN')

  // P1-5：非店主不得修改全店看板模块配置；受限管理员不得给下级岗位扩权成全店可赠
  const nonOwnerCfg = await post(adminOnly, '/bar/shop/dashboard-cards-save', { cards: ['hero'] })
  assert.notEqual(nonOwnerCfg.code, 0, '看板自定义模块仅店主可修改')

  ok(await post(A, '/bar/staff/position-gift-products', { id: adminOnly.positionId, productIds: [p50] }), '店主限制主管只可赠p50')
  // R2-P1-5 精确回归：下级岗位原已在权限内（[p50]），受限管理员仍不得通过新值扩权为 null 或 [p50, p150]
  ok(await post(A, '/bar/staff/position-gift-products', { id: waiter.positionId, productIds: [p50] }), '店主先将外场岗位也设为[p50]')
  const escNull = await post(adminOnly, '/bar/staff/position-gift-products', { id: waiter.positionId, productIds: null })
  assert.notEqual(escNull.code, 0, '受限管理员不得将下级岗位扩权为全店可赠')
  const escExtra = await post(adminOnly, '/bar/staff/position-gift-products', { id: waiter.positionId, productIds: [p50, p150] })
  assert.notEqual(escExtra.code, 0, '受限管理员不得给下级岗位勾选自己无权赠送的商品')
})

test('R2-P0 & R2-P1：待补差新品严禁直接退品/改赠；在座已结清台挂审期间严禁清台与接新单', async () => {
  const t7 = nextTable()
  const o7 = ok(await post(voidMgr, '/bar/order/open', { tableId: t7.id, guests: 2 }), '开台H7')
  ok(await post(voidMgr, '/bar/order/place', { orderId: o7, items: [{ productId: p88, quantity: 1 }], requestId: rid() }), '点88')
  ok(await post(voidMgr, '/bar/pay/pay', { orderId: o7, method: CASH, amount: 8800, clearTable: false, requestId: rid() }), '付清留桌H7')
  const it7 = ok(await get(voidMgr, '/bar/order/get', { id: o7 }), '查H7').batches[0].items[0]

  // 普通无退品权店员对在座已结清单提交高价换品挂审 -> 挂审期间禁止清台 & 禁止接新单(takeOver)
  const sw7 = ok(await post(waiter, '/bar/approval/swap-submit', {
    itemId: it7.id, newProductId: p150, newQuantity: 1, reason: '换150',
  }), 'H7无权店员提交高价换品')
  assert.equal(sw7.mode, 'pending')
  const blkClear = await post(voidMgr, '/bar/order/clear', { orderId: o7 })
  assert.equal(blkClear.code, 1100049001, '在座已结清台挂审期间严禁清台')
  const blkPlace = await post(voidMgr, '/bar/order/place', { orderId: o7, items: [{ productId: p50, quantity: 1 }], requestId: rid() })
  assert.equal(blkPlace.code, 1100049001, '在座已结清台挂审期间严禁加单触发 takeOver')

  // 同意高价换品 -> 生成 swapDiffPending=true 新品 -> 严禁直接退品、退品提审、直接改赠！
  ok(await post(voidMgr, '/bar/approval/review', { requestId: sw7.requestId, approve: true }), '同意H7高价换品')
  const swapNew = ok(await get(A, '/bar/order/get', { id: o7 }), '查H7新品').batches.flatMap((b) => b.items).find((i) => i.productId === p150)
  assert.equal(swapNew.swapDiffPending, true)

  const blkVoidDirect = await post(A, '/bar/order/void-item', { itemId: swapNew.id, quantity: 1, reason: '直接退', requestId: rid() })
  assert.equal(blkVoidDirect.code, 1100049020, '待补差新品严禁直接退品')
  const blkVoidSubmit = await post(waiter, '/bar/order/void-submit', { itemId: swapNew.id, quantity: 1, reason: '提审退' })
  assert.equal(blkVoidSubmit.code, 1100049020, '待补差新品严禁提交退品审批')
  const blkGiftDirect = await post(A, '/bar/order/gift-item', { itemId: swapNew.id, quantity: 1, reason: '直接赠', requestId: rid() })
  assert.equal(blkGiftDirect.code, 1100049020, '待补差新品严禁直接改赠')
})
