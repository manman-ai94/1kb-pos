// v1.7.0 Slice 3 全量端到端 + 前端静态契约回归测试
// 1) 前端静态契约：#1 结账隔离/继续点单/取消订单/选人赠送跳赠送处；#4 在座改现金自定义；#6 签单改挂账/去红条/按单撤销
// 2) #1.2 append-batch：先付/后结向同批次追加商品（同 batchId）、幂等重试、仅新增项出出品票、拦截已结/已撤/已挂账/跨店
// 3) #1.3 cancel-batch：先付直消 0 损耗、后结有 canVoid 整批直退、后结无 canVoid 整批提审、拦截已付/已验券/已挂账/跨店
// 4) #1.4 gift-eligible-staff & 代选员工赠送：白名单/本班/月度强拦截（禁跨人超额赠）、operated_by/proxy_by 留痕、报表归属与退赠返额
// 5) #4 在座改现金/自定义支付：STATUS_OPEN 混有微信与未付批次时单笔现金↔自定义互改、审计日志、拦微信/拦跨班/拦已退/拦无退款权/拦跨店
// 6) #6 按单挂账永不清台与单笔独立撤销：开 autoClearAfterPay+clearTable=true 仍不清台、同桌多批独立挂账/微信互不干扰、单笔撤销精准释额、已回款拦截 1100059087
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { call, createShops, addStaff, enableCreditSign, setModules, rid, sql } from './lib.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const APP_SRC = path.resolve(__dirname, '../app/src')

const WX = 1
const ALI = 2
const CASH = 3
const CUSTOM = 90
const PERM_DENIED = 1100007000
const GIFT_CAP_EXCEEDED = 1100007020
const REQUEST_ID_REUSED = 1100017001
const PAY_DISCOUNT_LOCKED = 1100005000
const CREDIT_BLOCKS_REOPEN = 1100033006
const CREDIT_SET_FIRST = 1100033003
const ORDER_MERGE_DIRTY = 1100004009
const REOPEN_OWNER_ONLY = 1100004015
const REOPEN_NO_PERM = 1100004016
const CREDIT_TAB_REPAID_REVOKE_BLOCKED = 1100059089

const ok = (r, what) => {
  assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`)
  return r.data
}
const fail = (r, code, what) => {
  assert.equal(r.code, code, `${what}应返回 ${code}，实得 ${r.code} ${r.msg}`)
}
const failAny = (r, what) => {
  assert.notEqual(r.code, 0, `${what}应被拦截，实得 code=0`)
  return r
}
const post = (who, p, body) => call('POST', p, { ...who, body })
const put = (who, p, body) => call('PUT', p, { ...who, body })
const get = (who, p, query) => call('GET', p, { ...who, query })

let ctx, A, B
let tablesA = []
let tIdx = 0
const nextTable = () => tablesA[tIdx++]
let catA
let prodBeer, prodWhisky, prodSnack, prodNoQr, grouponSetId, grouponVoucherId
let customPmId
let cashierNoGift, waiterCanVoid, waiterNoVoid, giftStaffOk, giftStaffNoPerm, lockedStaff, hideOrderStaff, hideGiftStaff, creditStaffA, creditStaffB

async function openTable(who, tbl) {
  return ok(await post(who, '/bar/order/open', { tableId: tbl.id, guests: 2 }), `开台 ${tbl.no}`)
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'v170Slice3')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'perf', 'member'], true)
  await setModules(ctx.root, B, ['wine', 'perf'], true)

  for (const shop of [A, B]) {
    ok(await put(ctx.root, '/system/tenant/update', {
      id: shop.tenantId, name: shop.name, contactName: 'v170s3测试', status: 0,
      packageId: shop.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 40,
    }), `调 ${shop.name} 账号上限`)
  }

  const areaA = ok(await post(A, '/bar/area/create', { name: '大厅' }), 'A建区域')
  ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'C', start: 1, count: 42, seats: 4 }), 'A建桌台')
  tablesA = ok(await get(A, '/bar/table/list'), 'A查桌台列表')
  catA = ok(await post(A, '/bar/category/create', { name: '酒水' }), 'A建分类')

  prodBeer = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '百威精酿', price: 5000, storagePolicy: 0, canStore: false,
  }), '建啤酒50元')
  prodWhisky = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '麦卡伦12年', price: 8000, storagePolicy: 2, canStore: true,
  }), '建洋酒80元')
  prodSnack = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '黑松露薯条', price: 6000, storagePolicy: 0, canStore: false,
  }), '建薯条60元')
  prodNoQr = ok(await post(A, '/bar/product/create', {
    categoryId: catA, name: '吧台专供雪茄', price: 4000, storagePolicy: 0, canStore: false, allowQrOrder: false,
  }), '建禁扫码商品40元')
  grouponSetId = ok(await post(A, '/bar/groupon/create', {
    platform: 1, type: 1, name: '双人特调套餐', price: 9900,
    contents: [{ qty: 2, productIds: [prodBeer] }],
  }), '建团购套餐')
  grouponVoucherId = ok(await post(A, '/bar/groupon/create', {
    platform: 1, type: 2, name: '58代100代金券', price: 5800, face: 10000,
  }), '建58代100团购代金券')

  customPmId = ok(await post(A, '/bar/pay-method/create', {
    name: '刷卡POS', perfRatio: 100, allowRefund: true, countInRev: true, posOrderOn: true, posTopupOn: true,
  }), '建自定义线下方式刷卡POS')

  cashierNoGift = await addStaff(A, '收银无赠权', { canCash: true, canGift: false, canRefund: false, canVoid: false })
  waiterCanVoid = await addStaff(A, '主管可直退', { canCash: true, canVoid: true, canRefund: true, canGift: false })
  waiterNoVoid = await addStaff(A, '服务员无直退', { canCash: true, canVoid: false, canRefund: false, canGift: false })
  giftStaffOk = await addStaff(A, '营销赠酒员', {
    canCash: true, canGift: true, giftCap: 10000, monthlyGiftCap: 15000,
  })
  // 限定 giftStaffOk 职位仅可赠送 prodBeer（排除 prodWhisky）
  const posList = ok(await get(A, '/bar/staff/position-list'), '查职位列表')
  const staffList = ok(await get(A, '/bar/staff/list'), '查员工列表')
  const giftStaffRow = staffList.find((x) => Number(x.userId) === Number(giftStaffOk.id))
  assert.ok(giftStaffRow && giftStaffRow.positionId, '应查到营销赠酒员职位ID')
  ok(await post(A, '/bar/staff/position-gift-products', {
    id: giftStaffRow.positionId,
    productIds: [prodBeer],
  }), '设置营销赠酒员仅可赠百威精酿')

  giftStaffNoPerm = await addStaff(A, '无赠权员工', { canCash: false, canGift: false })
  lockedStaff = await addStaff(A, '受限禁结账员工', {
    canCash: false, canGift: false,
    extPerms: { tableCheckout: false, hideOrderAmount: true },
  })
  hideOrderStaff = await addStaff(A, '隐单额仅亮码员', {
    canCash: false, canGift: false,
    extPerms: { tableCheckout: true, hideOrderAmount: true },
  })
  hideGiftStaff = await addStaff(A, '隐赠额收银员', {
    canCash: true, canGift: false,
    extPerms: { tableCheckout: true, hideOrderAmount: false, hideGiftAmount: true },
  })
  creditStaffA = await addStaff(A, '挂账员工A', { canCash: true, canRefund: true })
  creditStaffB = await addStaff(A, '挂账员工B', { canCash: true, canRefund: true })
  await enableCreditSign(A, creditStaffA, 500000)
  await enableCreditSign(A, creditStaffB, 500000)
})

after(async () => {
  await ctx?.cleanup()
})

test('1) 前端静态契约：#1 结账四项增强 + #4 在座改现金自定义 + #6 签单改挂账/去红条/按单撤销', () => {
  const ckVue = fs.readFileSync(path.join(APP_SRC, 'v62/views/CheckoutView.vue'), 'utf8')
  const ordVue = fs.readFileSync(path.join(APP_SRC, 'v62/views/OrderingView.vue'), 'utf8')
  const tdVue = fs.readFileSync(path.join(APP_SRC, 'v62/overlays/TableDetailSheet.vue'), 'utf8')
  const csVue = fs.readFileSync(path.join(APP_SRC, 'v62/overlays/CreditSignerModal.vue'), 'utf8')
  const liveOrdersTs = fs.readFileSync(path.join(APP_SRC, 'v62/live/orders.ts'), 'utf8')

  // #1.1 结账页按当前批次/未结批次过滤他单支付方式与已验团购
  assert.match(liveOrdersTs, /buildOrderCheckoutScope/, '#1.1: live/orders.ts 须实现结账批次范围隔离')
  assert.match(liveOrdersTs, /scope\.settledBatchIds\.has\(cBid\)/, '#1.1: paidCheckoutPayments 须排除其他已结批次挂账')
  assert.match(ckVue, /matchExplicitBid > 0 && bid > 0 && bid !== matchExplicitBid/, '#1.1: CheckoutView verifiedGroupons 须隔离他单团购')

  // #1.2 顶栏「按品分账」旁新增「继续点单」+ 点单页追加模式「确认加单」
  assert.match(ckVue, /data-qa="checkout-continue-order-btn"[^>]*>继续点单/, '#1.2: CheckoutView 顶栏须新增「继续点单」')
  assert.match(ordVue, /data-qa="ord-append-submit-btn"[\s\S]*?确认加单/, '#1.2: OrderingView 追加模式须展示「确认加单」')
  assert.match(liveOrdersTs, /Api\.appendBatchItems\(/, '#1.2: submitAppendBatchDraft 须调用 appendBatchItems 追加同批次')

  // #1.3 未付明细右上角「取消订单」+ 自绘暗黑确认框
  assert.match(ckVue, /data-qa="checkout-cancel-batch-btn"[^>]*>取消订单/, '#1.3: CheckoutView 未付明细右上角须新增「取消订单」')
  assert.match(ckVue, /data-qa="checkout-cancel-batch-modal"/, '#1.3: 取消订单须使用自绘暗黑确认窗')

  // #1.4 未付明细每行最右「赠送」+ 选人抽屉置灰校验 + 赠后跳 activeTab=2
  assert.match(ckVue, /'checkout-item-gift-' \+ it\._id/, '#1.4: 未付明细每行最右边须新增「赠送」按钮')
  assert.match(ckVue, /data-qa="checkout-gift-picker-modal"/, '#1.4: 须内置结账页选人赠送抽屉')
  assert.match(ckVue, /!s\.productAllowed/, '#1.4: 非白名单商品须置灰拦截')
  assert.match(liveOrdersTs, /tdTargetTab\s*=\s*2[\s\S]*?openOverlay\('TableDetailSheet'/, '#1.4: 赠后须自动关闭结账页并跳转桌台详情赠送页签 activeTab=2')

  // #4 在座已结账单右下角现金/自定义可点击更改
  assert.match(tdVue, /'td-batch-change-pay-' \+ c\.batchId/, '#4: TableDetailSheet 已结账单右下角现金/自定义须可点击更改')
  assert.match(tdVue, /data-qa="td-change-pay-modal"/, '#4: TableDetailSheet 须内置更改线下支付方式暗黑抽屉')

  // #6 签单改挂账、去顶部红条、已挂账单左边加撤销、永不清台
  assert.doesNotMatch(tdVue, /data-qa="td-credit-settled-bar"/, '#6: 必须移除 TableDetailSheet 顶部红色「本单已签单」横条')
  assert.match(tdVue, /'td-batch-revoke-credit-' \+ c\.creditTabId/, '#6: 已挂账批次右下角支付方式左边须新增「撤销」按钮')
  assert.match(ckVue, /data-qa="checkout-credit-btn"[^>]*>挂账</, '#6: CheckoutView 底部按钮须由「签单」改为「挂账」')
  assert.doesNotMatch(csVue, /挂账签单/, '#6: CreditSignerModal 文案须统一为「挂账」')
  assert.match(liveOrdersTs, /Api\.signCredit\(P\.orderId, creditStaffUserId, signerName, '台面挂账', creditRid\.get\(sig\), false, batchIdParam, itemIdsParam\)/, '#6: 前端 signCredit 必须恒传 clearTable=false 且支持 batchId/itemIds')
  assert.match(liveOrdersTs, /if \(targetBid > 0 && uniqBids\.size <= 1\)[\s\S]*?batchIdParam = targetBid/, 'Carbon R2 P1-1: commitCreditTab 非分账单批入口须绑定 batchIdParam 走按单挂账留桌')
  assert.match(tdVue, /const hasOtherUnpaid =[\s\S]*?if \(uids\.length\)[\s\S]*?startCheckout\(hasOtherUnpaid \? uids : undefined, batchMeta\)/, 'Carbon R2 P2-1a / R3 P2-1: TableDetailSheet onPayBatch 单未结批不强进 splitMode 且混团购正常进结账页')
})

test('2) #1.2 append-batch：同批次追加先付/后结商品、幂等重试、仅新增项出出品票、边界与跨店拦截', async () => {
  // 2a. 先付未出票批次追加：同 batchId、保持 prepayPending=true、幂等不重复插行、不提前出票
  const t1 = nextTable()
  const o1 = await openTable(A, t1)
  const preBatchId = ok(await post(A, '/bar/order/place', {
    orderId: o1, items: [{ productId: prodBeer, quantity: 1 }], prepay: true, requestId: rid(),
  }), '下先付批次')
  const appRid1 = rid()
  const retBid1 = ok(await post(A, '/bar/order/append-batch', {
    batchId: preBatchId, items: [{ productId: prodSnack, quantity: 1 }], requestId: appRid1,
  }), '先付批次追加薯条')
  assert.equal(retBid1, preBatchId, '追加应返回原 batchId')
  // 同 requestId 幂等重试
  const retBid1Retry = ok(await post(A, '/bar/order/append-batch', {
    batchId: preBatchId, items: [{ productId: prodSnack, quantity: 1 }], requestId: appRid1,
  }), '同 requestId 幂等重试')
  assert.equal(retBid1Retry, preBatchId)

  const d1 = ok(await get(A, '/bar/order/get', { id: o1 }), '查先付追加后详情')
  assert.equal(d1.batches.length, 1, '追加不产生新批次，仍保持 1 个批次同单号')
  assert.equal(d1.batches[0].id, preBatchId)
  assert.equal(d1.batches[0].prepayPending, true, '先付批次追加后保持 prepayPending=true')
  assert.equal(d1.batches[0].items.length, 2, '幂等重试后批次内应恰有 2 条商品')
  assert.equal(d1.amount, 5000 + 6000, '订单总额=50+60=110元')

  // 2b. 后结已出票批次追加：同 batchId、保持 made=true、仅新追加项记 append_request_id
  const t2 = nextTable()
  const o2 = await openTable(A, t2)
  const postBatchId = ok(await post(A, '/bar/order/place', {
    orderId: o2, items: [{ productId: prodBeer, quantity: 1 }], prepay: false, requestId: rid(),
  }), '下后结批次')
  const appRid2 = rid()
  ok(await post(A, '/bar/order/append-batch', {
    batchId: postBatchId, items: [{ productId: prodWhisky, quantity: 1 }], requestId: appRid2,
  }), '后结批次追加麦卡伦')
  const d2 = ok(await get(A, '/bar/order/get', { id: o2 }), '查后结追加后详情')
  assert.equal(d2.batches.length, 1, '后结追加仍归原批次')
  assert.equal(d2.batches[0].items.length, 2)
  assert.equal(d2.amount, 5000 + 8000)
  const taggedCnt = Number(sql(`select count(*) from bar_order_item where batch_id = ${Number(postBatchId)} and append_request_id = '${appRid2}'`)[0])
  assert.equal(taggedCnt, 1, '仅本次新增商品写入 append_request_id')

  // 2c. 跨店拦截：B 店不能向 A 店批次追加
  failAny(await post(B, '/bar/order/append-batch', {
    batchId: postBatchId, items: [{ productId: prodBeer, quantity: 1 }], requestId: rid(),
  }), 'B店跨店追加A店批次')

  // 2d. 已结批次 / 已取消批次拦截追加
  const postItemIds = d2.batches[0].items.map((x) => x.id)
  ok(await post(A, '/bar/pay/pay-items', {
    orderId: o2, method: CASH, itemIds: postItemIds, requestId: rid(),
  }), '结清后结批次')
  failAny(await post(A, '/bar/order/append-batch', {
    batchId: postBatchId, items: [{ productId: prodBeer, quantity: 1 }], requestId: rid(),
  }), '已结清批次禁止追加')
})

test('3) #1.3 cancel-batch：先付直消 0 损耗 / 后结直退 / 后结提审 / 已付已验券已挂账拦截', async () => {
  // 3a. 先付未出票直消 0 损耗
  const t1 = nextTable()
  const o1 = await openTable(A, t1)
  const preBid = ok(await post(A, '/bar/order/place', {
    orderId: o1, items: [{ productId: prodBeer, quantity: 2 }], prepay: true, requestId: rid(),
  }), '下先付单')
  const resPre = ok(await post(A, '/bar/order/cancel-batch', {
    batchId: preBid, reason: '客人取消', requestId: rid(),
  }), '先付单取消订单')
  assert.equal(resPre.mode, 'canceled', '先付未出票应直消 mode=canceled')
  const adjCnt1 = Number(sql(`select count(*) from bar_order_adjust where order_id = ${Number(o1)}`)[0])
  assert.equal(adjCnt1, 0, '先付未出票取消 0 退品损耗')

  // 3b. 后结单有 canVoid 权限 -> 整批直退
  const t2 = nextTable()
  const o2 = await openTable(A, t2)
  const postBid1 = ok(await post(A, '/bar/order/place', {
    orderId: o2, items: [{ productId: prodBeer, quantity: 1 }, { productId: prodSnack, quantity: 1 }], prepay: false, requestId: rid(),
  }), '下后结单(直退)')
  const resVoid = ok(await post(waiterCanVoid, '/bar/order/cancel-batch', {
    batchId: postBid1, reason: '整批退品', requestId: rid(),
  }), '有退品权主管取消后结单')
  assert.equal(resVoid.mode, 'voided')
  assert.equal(resVoid.count, 2)
  const d2 = ok(await get(A, '/bar/order/get', { id: o2 }), '查直退后订单')
  assert.equal(d2.amount, 0, '整批直退后金额应归零')

  // 3c. 后结单无 canVoid 权限 -> 自动整批提交退品审批
  const t3 = nextTable()
  const o3 = await openTable(A, t3)
  const postBid2 = ok(await post(A, '/bar/order/place', {
    orderId: o3, items: [{ productId: prodBeer, quantity: 1 }, { productId: prodSnack, quantity: 1 }], prepay: false, requestId: rid(),
  }), '下后结单(提审)')
  const resPending = ok(await post(waiterNoVoid, '/bar/order/cancel-batch', {
    batchId: postBid2, reason: '客人不要了', requestId: rid(),
  }), '无退品权员工取消后结单应整批提审')
  assert.equal(resPending.mode, 'pending')
  assert.equal(resPending.count, 2)
  assert.equal(resPending.requestIds.length, 2, '应为 2 条明细分别生成待审批退品单')
  // 跨店 B 拦截
  failAny(await post(B, '/bar/order/cancel-batch', {
    batchId: postBid2, reason: '跨店攻击', requestId: rid(),
  }), 'B店跨店取消A店批次')

  // 3d. 批次含已付款商品拦截
  const t4 = nextTable()
  const o4 = await openTable(A, t4)
  const paidBid = ok(await post(A, '/bar/order/place', {
    orderId: o4, items: [{ productId: prodBeer, quantity: 1 }, { productId: prodSnack, quantity: 1 }], prepay: false, requestId: rid(),
  }), '下部分已付批次')
  const d4 = ok(await get(A, '/bar/order/get', { id: o4 }), '查部分已付批次')
  const beerItem = d4.batches[0].items.find((x) => x.productId === prodBeer)
  ok(await post(A, '/bar/pay/pay-items', {
    orderId: o4, method: CASH, itemIds: [beerItem.id], requestId: rid(),
  }), '先付啤酒50元')
  failAny(await post(A, '/bar/order/cancel-batch', {
    batchId: paidBid, reason: '有已付项', requestId: rid(),
  }), '批次含已付项禁止直接取消订单')

  // 3e. 批次含已验券团购拦截
  const t5 = nextTable()
  const o5 = await openTable(A, t5)
  const grpBid = ok(await post(A, '/bar/order/place', {
    orderId: o5, items: [{ grouponId: grouponSetId, quantity: 1 }], prepay: false, requestId: rid(),
  }), '下团购批次')
  const d5 = ok(await get(A, '/bar/order/get', { id: o5 }), '查团购批次')
  const setItem = d5.batches[0].items.find((x) => x.kind === 1)
  ok(await post(A, '/bar/pay/groupon', {
    orderId: o5, type: 1, itemId: setItem.id, count: 1, clearTable: false, requestId: rid(),
  }), '核销团购套餐券')
  failAny(await post(A, '/bar/order/cancel-batch', {
    batchId: grpBid, reason: '有已验券', requestId: rid(),
  }), '批次含已验券团购禁止直接取消订单')

  // 3f. 批次含已挂账拦截
  const t6 = nextTable()
  const o6 = await openTable(A, t6)
  const crBid = ok(await post(A, '/bar/order/place', {
    orderId: o6, items: [{ productId: prodBeer, quantity: 1 }], prepay: false, requestId: rid(),
  }), '下挂账批次')
  ok(await post(A, '/bar/pay/credit-sign', {
    orderId: o6, creditStaffUserId: creditStaffA.id, batchId: crBid, clearTable: false, requestId: rid(),
  }), '对该批次挂账')
  failAny(await post(A, '/bar/order/cancel-batch', {
    batchId: crBid, reason: '已挂账批次', requestId: rid(),
  }), '已挂账批次禁止直接取消订单')
})

test('4) #1.4 结账选人赠送：白名单与额度强拦截、operated_by/proxy_by 记账、报表归属与退赠返额', async () => {
  // 4a. 权限校验：禁结账且无赠权员工被拒；有收银无赠权员工可查可选员工列表
  fail(await get(lockedStaff, '/bar/order/gift-eligible-staff', { productId: prodBeer }), PERM_DENIED, '受限禁结账且无赠权员工不可查可选赠酒员工')
  const listBeer = ok(await get(cashierNoGift, '/bar/order/gift-eligible-staff', { productId: prodBeer }), '收银员查百威精酿可赠员工')
  const hitBeer = listBeer.find((x) => Number(x.userId) === Number(giftStaffOk.id))
  assert.ok(hitBeer, '可选员工列表应包含营销赠酒员')
  assert.equal(hitBeer.productAllowed, true, '百威精酿在白名单内 productAllowed=true')
  assert.equal(hitBeer.shiftLeft, 10000, '初始本班剩余赠额 100 元')
  assert.equal(hitBeer.monthlyLeft, 15000, '初始本月剩余赠额 150 元')
  assert.equal(hitBeer.effectiveLeft, 10000, '有效剩余赠额取本班与本月较小值 100 元')
  assert.ok(!listBeer.some((x) => Number(x.userId) === Number(giftStaffNoPerm.id)), '无赠权员工不得出现在列表中')
  assert.ok(listBeer.some((x) => x.owner && x.unlimited), '店主不限额应出现在列表中')

  const listWhisky = ok(await get(cashierNoGift, '/bar/order/gift-eligible-staff', { productId: prodWhisky }), '查麦卡伦可赠员工')
  const hitWhisky = listWhisky.find((x) => Number(x.userId) === Number(giftStaffOk.id))
  assert.ok(hitWhisky, '营销赠酒员仍有额度会返回但标 productAllowed=false 供前端置灰')
  assert.equal(hitWhisky.productAllowed, false, '麦卡伦不在白名单内 productAllowed=false')

  // 4b. 开台点 3 瓶啤酒(¥50×3) + 1 支麦卡伦(¥80)
  const t = nextTable()
  const o = await openTable(A, t)
  ok(await post(A, '/bar/order/place', {
    orderId: o, items: [{ productId: prodBeer, quantity: 3 }, { productId: prodWhisky, quantity: 1 }], requestId: rid(),
  }), '点3瓶啤酒和1支洋酒')
  const det = ok(await get(A, '/bar/order/get', { id: o }), '查订单明细')
  const beerItem = det.batches[0].items.find((x) => x.productId === prodBeer)
  const whiskyItem = det.batches[0].items.find((x) => x.productId === prodWhisky)

  // 4c. 后端强校验：不在白名单商品拒赠；超本班额度拒赠（禁跨人超额赠）；选无赠权员工拒赠
  fail(await post(cashierNoGift, '/bar/order/gift-item', {
    itemId: whiskyItem.id, quantity: 1, reason: '越权赠非白名单', giftStaffUserId: giftStaffOk.id, requestId: rid(),
  }), PERM_DENIED, '非目标员工白名单商品必须被后端拦截')
  fail(await post(cashierNoGift, '/bar/order/gift-item', {
    itemId: beerItem.id, quantity: 3, reason: '超额150>100', giftStaffUserId: giftStaffOk.id, requestId: rid(),
  }), GIFT_CAP_EXCEEDED, '超出目标员工本班剩余赠额 100 元必须被后端拦截')
  fail(await post(cashierNoGift, '/bar/order/gift-item', {
    itemId: beerItem.id, quantity: 1, reason: '选无赠权人', giftStaffUserId: giftStaffNoPerm.id, requestId: rid(),
  }), PERM_DENIED, '目标员工无赠酒权限必须被后端拦截')
  fail(await post(lockedStaff, '/bar/order/gift-item', {
    itemId: beerItem.id, quantity: 1, reason: '无入口权操作员', giftStaffUserId: giftStaffOk.id, requestId: rid(),
  }), PERM_DENIED, '无结账且无赠权操作员禁止发起代选赠送')

  // 4d. 收银员代选营销赠酒员赠送 2 瓶啤酒(¥100)，核验 operated_by / proxy_by / 额度扣减 / 报表归属
  ok(await post(cashierNoGift, '/bar/order/gift-item', {
    itemId: beerItem.id, quantity: 2, reason: '结账页转赠', giftStaffUserId: giftStaffOk.id, requestId: rid(),
  }), '收银员代选营销赠酒员赠2瓶啤酒')
  const adjRow = sql(`select operated_by, ifnull(proxy_by,0), amount from bar_order_adjust where order_id = ${Number(o)} and type = 2 order by id desc limit 1`)[0].split('\t')
  assert.equal(Number(adjRow[0]), Number(giftStaffOk.id), 'operated_by 必须记被选中的赠酒归属员工')
  assert.equal(Number(adjRow[1]), Number(cashierNoGift.id), 'proxy_by 必须记实际点击操作的收银员')
  assert.equal(Number(adjRow[2]), 10000, '赠送金额=10000分')

  // 额度已用完：再次查列表不再包含营销赠酒员，且第 3 瓶强拒
  const listAfter = ok(await get(cashierNoGift, '/bar/order/gift-eligible-staff', { productId: prodBeer }), '额满后再查可赠员工')
  assert.ok(!listAfter.some((x) => Number(x.userId) === Number(giftStaffOk.id)), '剩余赠额归 0 后不得出现在可赠列表')
  fail(await post(cashierNoGift, '/bar/order/gift-item', {
    itemId: beerItem.id, quantity: 1, reason: '再赠超额', giftStaffUserId: giftStaffOk.id, requestId: rid(),
  }), GIFT_CAP_EXCEEDED, '额满后再赠应报 GIFT_CAP_EXCEEDED')

  // 4e. 核验日流水报表归属为营销赠酒员，并核验退赠 1 瓶后归属员工额度回补 50 元
  const dayLog = ok(await get(A, '/bar/order/day-log'), '查当日赠退流水')
  const giftLogHit = (dayLog.adjusts || []).find((x) => Number(x.orderId) === Number(o) && x.type === 2)
  assert.ok(giftLogHit, '当日流水应记录该笔赠送')
  assert.equal(giftLogHit.operatorName, '营销赠酒员', '报表操作人归属被选中员工而非点击收银员')
  assert.equal(Number(giftLogHit.proxyBy), Number(cashierNoGift.id), 'Helium P2-5: AdjustLine 必须透出 proxyBy')
  assert.equal(giftLogHit.proxyByName, '收银无赠权', 'Helium P2-5: AdjustLine 必须透出 proxyByName')

  ok(await post(A, '/bar/order/void-item', {
    itemId: beerItem.id, quantity: 1, part: 'gift', reason: '客人退1瓶赠酒', requestId: rid(),
  }), '退掉1瓶赠酒')
  const listRefunded = ok(await get(cashierNoGift, '/bar/order/gift-eligible-staff', { productId: prodBeer }), '退赠后重查可赠员工')
  const hitBack = listRefunded.find((x) => Number(x.userId) === Number(giftStaffOk.id))
  assert.ok(hitBack, '退赠后营销赠酒员额度回补应重回可赠列表')
  assert.equal(hitBack.shiftLeft, 5000, '退赠 1 瓶后本班剩余赠额回补至 50 元')
  assert.equal(hitBack.monthlyLeft, 10000, '退赠 1 瓶后本月剩余赠额回补至 100 元')
})

test('5) #4 在座已开台桌台改现金/自定义支付方式：混有微信与未付批次单笔互改、守门与审计同步', async () => {
  const t = nextTable()
  const o = await openTable(A, t)
  // 第1批：微信已付(¥50)；第2批：现金已付(¥80)；第3批：后结未付(¥60)，整桌保持 STATUS_OPEN
  const b1 = ok(await post(A, '/bar/order/place', { orderId: o, items: [{ productId: prodBeer, quantity: 1 }], requestId: rid() }), '第1批啤酒')
  const b2 = ok(await post(A, '/bar/order/place', { orderId: o, items: [{ productId: prodWhisky, quantity: 1 }], requestId: rid() }), '第2批麦卡伦')
  const b3 = ok(await post(A, '/bar/order/place', { orderId: o, items: [{ productId: prodSnack, quantity: 1 }], requestId: rid() }), '第3批薯条(未付)')
  const det0 = ok(await get(A, '/bar/order/get', { id: o }), '查3批明细')
  const it1 = det0.batches.find((x) => x.id === b1).items[0].id
  const it2 = det0.batches.find((x) => x.id === b2).items[0].id

  const wxPayId = ok(await post(A, '/bar/pay/pay-items', { orderId: o, method: WX, itemIds: [it1], requestId: rid() }), '第1批微信发起')
  ok(await post(A, '/bar/pay/fake-confirm', { id: wxPayId, method: WX }), '第1批微信到账')
  const cashPayId = ok(await post(A, '/bar/pay/pay-items', { orderId: o, method: CASH, itemIds: [it2], requestId: rid() }), '第2批现金实收')

  const det1 = ok(await get(A, '/bar/order/get', { id: o }), '查在座混合桌详情')
  assert.equal(det1.status, 0, '整桌保持 STATUS_OPEN 在座状态')
  const vb1 = det1.batches.find((x) => x.id === b1)
  const vb2 = det1.batches.find((x) => x.id === b2)
  assert.equal(vb1.hasChangeableOffline, false, '微信批次不可改支付方式')
  assert.equal(vb2.hasChangeableOffline, true, '现金批次在座应标 hasChangeableOffline=true')
  assert.ok(vb2.changeablePaymentIds.includes(cashPayId), 'changeablePaymentIds 应包含该笔现金 paymentId')

  // 无退款权限被拒
  fail(await post(waiterNoVoid, '/bar/pay/change-method', {
    paymentId: cashPayId, method: CUSTOM, payMethodId: customPmId, requestId: rid(),
  }), PERM_DENIED, '无退款权限不可改线下支付方式')
  // 微信批次禁止改支付方式
  failAny(await post(A, '/bar/pay/change-method', {
    paymentId: wxPayId, method: CASH, requestId: rid(),
  }), '微信收款严禁改支付方式')
  // 现金禁止改为微信/支付宝
  failAny(await post(A, '/bar/pay/change-method', {
    paymentId: cashPayId, method: WX, requestId: rid(),
  }), '在座现金严禁改为微信')
  failAny(await post(A, '/bar/pay/change-method', {
    paymentId: cashPayId, method: ALI, requestId: rid(),
  }), '在座现金严禁改为支付宝')
  // 跨店 B 拦截
  failAny(await post(B, '/bar/pay/change-method', {
    paymentId: cashPayId, method: CUSTOM, payMethodId: customPmId, requestId: rid(),
  }), 'B店不可改A店支付方式')

  // 在座将第2批现金改为自定义「刷卡POS」-> 成功！
  ok(await post(waiterCanVoid, '/bar/pay/change-method', {
    paymentId: cashPayId, method: CUSTOM, payMethodId: customPmId, requestId: rid(),
  }), '在座现金改刷卡POS')
  const det2 = ok(await get(A, '/bar/order/get', { id: o }), '查改刷卡POS后详情')
  const vb2After = det2.batches.find((x) => x.id === b2)
  assert.equal(vb2After.paidMethodSummary, '刷卡POS', '第2批摘要实时变为刷卡POS')
  assert.equal(vb2After.hasChangeableOffline, true, '自定义线下方式仍可继续改回现金')
  const logCnt = Number(sql(`select count(*) from bar_pay_method_log where payment_id = ${Number(cashPayId)} and from_method = 3 and to_method = 90`)[0])
  assert.equal(logCnt, 1, 'bar_pay_method_log 必须记录 3->90 改方式审计日志')

  // 再从自定义「刷卡POS」改回现金 -> 成功！
  ok(await post(A, '/bar/pay/change-method', {
    paymentId: cashPayId, method: CASH, requestId: rid(),
  }), '在座刷卡POS改回现金')
  const det3 = ok(await get(A, '/bar/order/get', { id: o }), '查改回现金后详情')
  assert.equal(det3.batches.find((x) => x.id === b2).paidMethodSummary, '现金')

  // 已部分退款的现金收款禁止改方式
  ok(await post(A, '/bar/pay/refund', {
    paymentId: cashPayId, amount: 1000, reason: '退10元', requestId: rid(),
  }), '部分退10元')
  failAny(await post(A, '/bar/pay/change-method', {
    paymentId: cashPayId, method: CUSTOM, payMethodId: customPmId, requestId: rid(),
  }), '已有退款的线下收款禁止更改支付方式')
})

test('6) #6 按单挂账永不清台、同桌多批独立挂账/微信混合、单笔撤销精准释额与已回款强拦截', async () => {
  // 强制开启 autoClearAfterPay=true 验证挂账绝对永不自动清台
  ok(await post(A, '/bar/shop/auto-clear-save', { autoClearAfterPay: true }), '开启付款后自动清台')
  try {
    // 6a. 整单挂账 + autoClearAfterPay=true + clearTable=true -> 仍绝不清台
    const tWhole = nextTable()
    const oWhole = await openTable(A, tWhole)
    ok(await post(A, '/bar/order/place', { orderId: oWhole, items: [{ productId: prodBeer, quantity: 1 }], requestId: rid() }), '整单点啤酒')
    const tabWhole = ok(await post(A, '/bar/pay/credit-sign', {
      orderId: oWhole, creditStaffUserId: creditStaffA.id, clearTable: true, requestId: rid(),
    }), '整单挂账传clearTable=true')
    assert.notEqual(sql(`select ifnull(open_key,'NULL') from bar_order where id = ${Number(oWhole)}`)[0], 'NULL', '开自动清台且传clearTable=true，挂账也必须永不清台')
    // 撤销释放额度以便下面精确断言额度
    ok(await post(A, '/bar/pay/revoke-credit', { orderId: oWhole, tabId: tabWhole, reason: '清理整单挂账' }), '撤销整单挂账')

    const inFlightABefore = Number(sql(`select credit_in_flight from bar_staff where user_id = ${Number(creditStaffA.id)}`)[0])
    const inFlightBBefore = Number(sql(`select credit_in_flight from bar_staff where user_id = ${Number(creditStaffB.id)}`)[0])

    // 6b. 同一桌台：第1批挂账(员工A ¥50) + 第2批微信(¥80) + 第3批挂账(员工B ¥60)
    const tMix = nextTable()
    const oMix = await openTable(A, tMix)
    const b1 = ok(await post(A, '/bar/order/place', { orderId: oMix, items: [{ productId: prodBeer, quantity: 1 }], requestId: rid() }), '混桌第1批啤酒50')
    const b2 = ok(await post(A, '/bar/order/place', { orderId: oMix, items: [{ productId: prodWhisky, quantity: 1 }], requestId: rid() }), '混桌第2批麦卡伦80')
    const b3 = ok(await post(A, '/bar/order/place', { orderId: oMix, items: [{ productId: prodSnack, quantity: 1 }], requestId: rid() }), '混桌第3批薯条60')
    const detMix0 = ok(await get(A, '/bar/order/get', { id: oMix }), '查混桌3批')
    const it2 = detMix0.batches.find((x) => x.id === b2).items[0].id

    const tab1 = ok(await post(A, '/bar/pay/credit-sign', {
      orderId: oMix, creditStaffUserId: creditStaffA.id, batchId: b1, clearTable: true, requestId: rid(),
    }), '第1批按单挂账给员工A')
    assert.notEqual(sql(`select ifnull(open_key,'NULL') from bar_order where id = ${Number(oMix)}`)[0], 'NULL', '第1批挂账绝不清台')

    const wxPayId = ok(await post(A, '/bar/pay/pay-items', { orderId: oMix, method: WX, itemIds: [it2], requestId: rid() }), '第2批微信发起')
    ok(await post(A, '/bar/pay/fake-confirm', { id: wxPayId, method: WX }), '第2批微信到账')

    const tab3 = ok(await post(A, '/bar/pay/credit-sign', {
      orderId: oMix, creditStaffUserId: creditStaffB.id, batchId: b3, clearTable: true, requestId: rid(),
    }), '第3批按单挂账给员工B')
    assert.notEqual(sql(`select ifnull(open_key,'NULL') from bar_order where id = ${Number(oMix)}`)[0], 'NULL', '第3批挂账绝不清台')

    // 核验桌台详情每批次挂账元数据与挂账状况明细范围
    const detMix1 = ok(await get(A, '/bar/order/get', { id: oMix }), '查混桌挂账后详情')
    const vb1 = detMix1.batches.find((x) => x.id === b1)
    const vb2 = detMix1.batches.find((x) => x.id === b2)
    const vb3 = detMix1.batches.find((x) => x.id === b3)
    assert.equal(vb1.creditTabId, tab1)
    assert.equal(vb1.creditStaffName, '挂账员工A')
    assert.equal(vb1.settledMark, true)
    assert.equal(vb2.creditTabId, null)
    assert.ok(String(vb2.paidMethodSummary || '').includes('微信'), `第2批应显示微信支付，实得 ${vb2.paidMethodSummary}`)
    assert.equal(vb3.creditTabId, tab3)
    assert.equal(vb3.creditStaffName, '挂账员工B')

    const crDet3 = ok(await get(A, '/bar/pay/credit-detail', { id: tab3 }), '查第3批挂账详情')
    const crItems3 = (crDet3.order && crDet3.order.items) || []
    assert.equal(crItems3.length, 1, '按单挂账详情应只展示该批次的 1 条商品（薯条）')
    assert.equal(crItems3[0].productName, '黑松露薯条')
    assert.equal((crDet3.order.payments || []).length, 0, 'Helium P2-4: 按单挂账详情不应混入同桌其他批次微信收款')
    assert.equal(crDet3.order.creditAmount, 6000, 'Helium P2-4: 按单挂账详情 creditAmount 应聚焦本笔 60 元')

    // 核验挂账员工在途额度
    const inFlightA1 = Number(sql(`select credit_in_flight from bar_staff where user_id = ${Number(creditStaffA.id)}`)[0])
    const inFlightB1 = Number(sql(`select credit_in_flight from bar_staff where user_id = ${Number(creditStaffB.id)}`)[0])
    assert.equal(inFlightA1 - inFlightABefore, 5000, '员工A在途挂账增量=50元')
    assert.equal(inFlightB1 - inFlightBBefore, 6000, '员工B在途挂账增量=60元')

    // 6c. 仅撤销第1批挂账 tab1 -> 员工A额精准回退、第1批恢复未结、第2批微信与第3批员工B挂账毫发无损！
    fail(await post(waiterNoVoid, '/bar/pay/revoke-credit', {
      orderId: oMix, tabId: tab1, reason: '无权撤销',
    }), REOPEN_NO_PERM, '无退款权限不可撤销挂账')
    failAny(await post(B, '/bar/pay/revoke-credit', {
      orderId: oMix, tabId: tab1, reason: '跨店撤销',
    }), 'B店不可撤销A店挂账')

    ok(await post(A, '/bar/pay/revoke-credit', {
      orderId: oMix, tabId: tab1, reason: '桌台详情撤销第1批挂账',
    }), '精准撤销第1批挂账tab1')

    assert.equal(sql(`select status from bar_credit_tab where id = ${Number(tab1)}`)[0], '3', 'tab1 状态应为 STATUS_REVOKED(3)')
    assert.equal(sql(`select status from bar_credit_tab where id = ${Number(tab3)}`)[0], '0', 'tab3 状态必须仍为 STATUS_UNPAID(0)')
    assert.equal(Number(sql(`select credit_in_flight from bar_staff where user_id = ${Number(creditStaffA.id)}`)[0]), inFlightABefore, '员工A挂账额度应精准释放回退')
    assert.equal(Number(sql(`select credit_in_flight from bar_staff where user_id = ${Number(creditStaffB.id)}`)[0]), inFlightBBefore + 6000, '员工B挂账额度不受影响')

    const detMix2 = ok(await get(A, '/bar/order/get', { id: oMix }), '查撤销tab1后详情')
    const vb1After = detMix2.batches.find((x) => x.id === b1)
    const vb2After = detMix2.batches.find((x) => x.id === b2)
    const vb3After = detMix2.batches.find((x) => x.id === b3)
    assert.equal(vb1After.settledMark, false, '第1批恢复未结 settledMark=false')
    assert.equal(vb1After.items[0].paidMark, false, '第1批商品恢复 paidMark=false')
    assert.equal(vb1After.creditTabId, null)
    assert.equal(vb2After.items[0].paidMark, true, '第2批微信保持已付')
    assert.equal(vb2After.unpaidAmount, 0, '第2批微信待付仍为 0')
    assert.equal(vb2After.paidAmount, 8000, '第2批微信已付金额仍为 80 元')
    assert.equal(vb3After.settledMark, true, '第3批挂账保持已挂账')
    assert.equal(vb3After.creditTabId, tab3)

    // 6d. 已回款挂账在桌台点击撤销 -> 后端强拦截 1100059089
    ok(await post(A, '/bar/pay/credit-repay', { id: tab3, method: CASH, requestId: rid() }), '登记第3批挂账回款')
    const rRepaidBlock = await post(A, '/bar/pay/revoke-credit', {
      orderId: oMix, tabId: tab3, reason: '尝试撤销已回款挂账',
    })
    fail(rRepaidBlock, CREDIT_TAB_REPAID_REVOKE_BLOCKED, '已回款挂账撤销必须被强拦截 1100059089')
    assert.match(String(rRepaidBlock.msg || ''), /挂账状况撤销回款/, '报错文案须引导前往挂账状况撤销回款')
  } finally {
    ok(await post(A, '/bar/shop/auto-clear-save', { autoClearAfterPay: false }), '恢复关闭自动清台')
  }
})

test('7) L3 P0 防线：先付挂账即时出票释放 / 禁并台 / 禁转出已挂账批次 / 禁退换已挂账明细', async () => {
  // 7a. Helium P0-1：先付未出票批次按单挂账后必须立即释放 prepayPending=false, made=true
  const tPre = nextTable()
  const oPre = await openTable(A, tPre)
  const bPre = ok(await post(A, '/bar/order/place', {
    orderId: oPre, items: [{ productId: prodBeer, quantity: 1 }], prepay: true, requestId: rid(),
  }), '下先付批次')
  assert.equal(sql(`select prepay_pending+0, made+0 from bar_order_batch where id = ${Number(bPre)}`)[0], '1\t0', '挂账前应为 prepayPending=1, made=0')
  ok(await post(A, '/bar/pay/credit-sign', {
    orderId: oPre, creditStaffUserId: creditStaffA.id, batchId: bPre, clearTable: false, requestId: rid(),
  }), '对先付批次按单挂账')
  assert.equal(sql(`select prepay_pending+0, made+0, settled_mark+0 from bar_order_batch where id = ${Number(bPre)}`)[0], '0\t1\t1', 'Helium P0-1: 先付批次挂账后必须立即释放 prepay_pending=0, made=1, settled_mark=1')

  // 7b. Helium P0-2 / Carbon P0-1a：STATUS_OPEN 含按单挂账的桌台禁止并台（ORDER_MERGE_DIRTY）
  const tTarget = nextTable()
  const oTarget = await openTable(A, tTarget)
  ok(await post(A, '/bar/order/place', { orderId: oTarget, items: [{ productId: prodSnack, quantity: 1 }], requestId: rid() }), '目标桌点单')
  fail(await post(A, '/bar/order/merge', { fromId: oPre, toId: oTarget }), ORDER_MERGE_DIRTY, 'Helium P0-2: 含按单挂账的 STATUS_OPEN 桌台严禁并台')

  // 7c. Helium P0-3 / Carbon P0-1b：STATUS_OPEN 含按单挂账的批次禁止单笔转单
  const bUnpaid = ok(await post(A, '/bar/order/place', { orderId: oPre, items: [{ productId: prodWhisky, quantity: 1 }], requestId: rid() }), '同桌再加未付批次')
  fail(await post(A, '/bar/order/transfer-batch', { batchId: bPre, targetOrderId: oTarget }), CREDIT_BLOCKS_REOPEN, 'Helium P0-3: STATUS_OPEN 下已挂账批次严禁转单')

  // 7d. Helium P0-4 / Carbon P0-2：STATUS_OPEN 下严禁退品/盗退他批现金与换掉已挂账明细
  const detPre = ok(await get(A, '/bar/order/get', { id: oPre }), '查双批订单')
  const itCred = detPre.batches.find((x) => x.id === bPre).items[0].id
  const itCash = detPre.batches.find((x) => x.id === bUnpaid).items[0].id
  ok(await post(A, '/bar/pay/pay-items', { orderId: oPre, method: CASH, itemIds: [itCash], requestId: rid() }), '第2批现金实收80元')
  fail(await post(A, '/bar/order/void-submit', {
    itemId: itCred, quantity: 1, part: 'charged', reason: '试图退挂账偷退现金', autoRefund: true, requestId: rid(),
  }), CREDIT_BLOCKS_REOPEN, 'Carbon P0-2: STATUS_OPEN 挂账明细严禁退品盗退他批真钱')
  fail(await post(A, '/bar/approval/swap-submit', {
    itemIds: [itCred], newItems: [{ productId: prodSnack, quantity: 1 }], reason: '试图换挂账品',
  }), CREDIT_BLOCKS_REOPEN, 'Helium P0-4: STATUS_OPEN 挂账明细严禁换品')

  // 7e. Carbon P0-2（inReopen 后直退防线）：两笔挂账结清后单笔撤销第2笔入 inReopen，仍严禁 void-item 直退第1笔已挂账品
  const tRe = nextTable()
  const oRe = await openTable(A, tRe)
  const bRe1 = ok(await post(A, '/bar/order/place', { orderId: oRe, items: [{ productId: prodBeer, quantity: 1 }], requestId: rid() }), 'reopen第1批')
  const bRe2 = ok(await post(A, '/bar/order/place', { orderId: oRe, items: [{ productId: prodSnack, quantity: 1 }], requestId: rid() }), 'reopen第2批')
  const detRe0 = ok(await get(A, '/bar/order/get', { id: oRe }), '查reopen明细')
  const itRe1 = detRe0.batches.find((x) => x.id === bRe1).items[0].id
  ok(await post(A, '/bar/pay/credit-sign', { orderId: oRe, creditStaffUserId: creditStaffA.id, batchId: bRe1, requestId: rid() }), '第1批按单挂账')
  const tabRe2 = ok(await post(A, '/bar/pay/credit-sign', { orderId: oRe, creditStaffUserId: creditStaffB.id, requestId: rid() }), '第2批整单余款挂账结清')
  ok(await post(A, '/bar/pay/revoke-credit', { orderId: oRe, tabId: tabRe2, reason: '仅撤第2笔挂账入reopen' }), '撤第2笔挂账进入inReopen')
  fail(await post(A, '/bar/order/void-item', { itemId: itRe1, quantity: 1, reason: 'inReopen试图直退已挂账品', requestId: rid() }),
    CREDIT_BLOCKS_REOPEN, 'Carbon P0-2: 即使处于 inReopen 态也严禁直退仍被活跃挂账覆盖的明细')
})

test('8) L3 P0/P1 账务与报表防线：团购代金券不穿透挂账 / 整单折扣抹零锁 / 挂账回款不入实收且不污染他单 / 结清快照补录', async () => {
  // 8a. Carbon P0-3：b1(¥80)挂账 + b2(¥60)未付 -> 核销 58代100 团购代金券，grouponOff 必须封顶 200 分、remaining === 0 绝不为负
  const tV = nextTable()
  const oV = await openTable(A, tV)
  const bV1 = ok(await post(A, '/bar/order/place', { orderId: oV, items: [{ productId: prodWhisky, quantity: 1 }], requestId: rid() }), 'b1洋酒80')
  const bV2 = ok(await post(A, '/bar/order/place', { orderId: oV, items: [{ productId: prodSnack, quantity: 1 }], requestId: rid() }), 'b2薯条60')
  ok(await post(A, '/bar/pay/credit-sign', { orderId: oV, creditStaffUserId: creditStaffA.id, batchId: bV1, requestId: rid() }), 'b1按单挂账80')

  // 8b. Carbon P0-4 / Helium P1-6：已有按单挂账时，整单打折、抹零与不合法取消未付批次必须被锁
  fail(await post(A, '/bar/pay/discount', { orderId: oV, discountRate: 50, reduceAmount: 0 }), PAY_DISCOUNT_LOCKED, 'Carbon P0-4: 按单挂账后禁止整单打折')
  fail(await post(A, '/bar/pay/wipe-amount', { orderId: oV, amount: 500 }), PAY_DISCOUNT_LOCKED, 'Carbon P0-4: 按单挂账后禁止整单抹零')

  ok(await post(A, '/bar/pay/groupon', {
    orderId: oV, type: 2, grouponId: grouponVoucherId, count: 1, clearTable: false, requestId: rid(),
  }), '核销58代100代金券')
  const infoV = ok(await get(A, '/bar/pay/info', { orderId: oV }), '查核券后payInfo')
  assert.equal(infoV.grouponOff, 200, 'Carbon P0-3: 58代100券对余款60元只能抵60元(优惠200分)，不可侵吞前批80元挂账')
  assert.equal(infoV.remaining, 0, 'Carbon P0-3: 核券后 remaining 必须为 0，绝不可变成负数锁死桌台')
  assert.equal(infoV.normalDue, 0, 'Carbon P0-3: normalDue 必须 >= 0')

  // 8c. Carbon P0-5 / Helium P1-4 / Helium P1-3：b1(¥60)按单挂账并回款 + b2(¥80)微信支付 -> report-tabs 4B & 4A + payFreeze 快照
  const tR = nextTable()
  const oR = await openTable(A, tR)
  const bR1 = ok(await post(A, '/bar/order/place', { orderId: oR, items: [{ productId: prodSnack, quantity: 1 }], requestId: rid() }), 'r1薯条60')
  const bR2 = ok(await post(A, '/bar/order/place', { orderId: oR, items: [{ productId: prodWhisky, quantity: 1 }], requestId: rid() }), 'r2洋酒80')
  const detR0 = ok(await get(A, '/bar/order/get', { id: oR }), '查报表测试桌')
  const itR2 = detR0.batches.find((x) => x.id === bR2).items[0].id
  const tabR1 = ok(await post(A, '/bar/pay/credit-sign', { orderId: oR, creditStaffUserId: creditStaffA.id, batchId: bR1, requestId: rid() }), 'r1挂账60')
  ok(await post(A, '/bar/pay/credit-repay', { id: tabR1, method: CASH, requestId: rid() }), 'r1登记回款60')
  const wxR2 = ok(await post(A, '/bar/pay/pay-items', { orderId: oR, method: WX, itemIds: [itR2], requestId: rid() }), 'r2微信发起')
  ok(await post(A, '/bar/pay/fake-confirm', { id: wxR2, method: WX }), 'r2微信到账80')

  // 在桌 4B 核验：r1 已回款挂账 revenueAmount=0, countedInRevenue=false；r2 微信 revenueAmount=8000, countedInRevenue=true 且非挂账已回
  const rptOpen = ok(await get(A, '/bar/order/report-tabs'), '查在桌4B报表')
  const rowR1Open = (rptOpen.paidItems || []).find((x) => Number(x.batchId) === Number(bR1))
  const rowR2Open = (rptOpen.paidItems || []).find((x) => Number(x.batchId) === Number(bR2))
  assert.ok(rowR1Open && rowR2Open, '4B应同时展示r1与r2')
  assert.equal(rowR1Open.creditRepaid, true, '4B r1 应标 creditRepaid=true')
  assert.equal(rowR1Open.revenueAmount, 0, 'Carbon P0-5: 4B 已回款挂账严禁计入营业实收 revenueAmount=0')
  assert.equal(rowR1Open.countedInRevenue, false, 'Carbon P0-5: 4B 已回款挂账 countedInRevenue=false')
  assert.equal(rowR2Open.creditRepaid, false, '4B r2 纯微信批次绝不可标 creditRepaid')
  assert.equal(rowR2Open.revenueAmount, 8000, '4B r2 纯微信实收=8000')
  assert.equal(rowR2Open.countedInRevenue, true)

  // Helium P1-8：验证微信批次 payDetails 始终透出全渠道 paymentIds（用于前端 settledPayIds），而 changeablePaymentIds 为空
  const detR1 = ok(await get(A, '/bar/order/get', { id: oR }), '查微信批次paymentIds')
  const bR2Det = detR1.batches.find((x) => x.id === bR2)
  assert.ok(bR2Det.payDetails.some((pd) => Array.isArray(pd.paymentIds) && pd.paymentIds.includes(wxR2)), 'Helium P1-8: 微信批次 payDetails.paymentIds 必须包含 wxPayId')
  assert.equal(bR2Det.hasChangeableOffline, false, '微信批次 hasChangeableOffline 必须保持 false')
  assert.equal((bR2Det.changeablePaymentIds || []).length, 0, '微信批次 changeablePaymentIds 必须为空')

  // 整桌清台（触发 close -> settle -> payFreeze），核验 4A 报表与结清快照！
  ok(await post(A, '/bar/order/clear', { orderId: oR }), '清台结清混付桌')
  const rptPaid = ok(await get(A, '/bar/order/report-tabs'), '查已结4A报表')
  const rowR1Paid = (rptPaid.paidItems || []).find((x) => Number(x.batchId) === Number(bR1))
  const rowR2Paid = (rptPaid.paidItems || []).find((x) => Number(x.batchId) === Number(bR2))
  assert.ok(rowR1Paid && rowR2Paid, '4A应同时展示r1与r2')
  assert.equal(rowR1Paid.creditRepaid, true)
  assert.equal(rowR1Paid.tag, '挂账已回')
  assert.equal(rowR1Paid.revenueAmount, 0, 'Carbon P0-5: 4A 已回款挂账严禁计入营业实收 revenueAmount=0')
  assert.equal(rowR1Paid.countedInRevenue, false, 'Carbon P0-5: 4A 已回款挂账 countedInRevenue=false')
  assert.equal(rowR2Paid.creditRepaid, false, 'Helium P1-4 / Carbon P0-5: 4A 纯微信批次绝不可被误标 creditRepaid=true')
  assert.notEqual(rowR2Paid.tag, '挂账已回', 'Helium P1-4: 4A 纯微信批次 tag 绝不可被篡改为挂账已回')
  assert.equal(rowR2Paid.revenueAmount, 8000, '4A 纯微信批次 revenueAmount=8000')
  assert.equal(rowR2Paid.countedInRevenue, true)

  // Helium P1-3：核验 pay_method_snapshot_json 包含微信(8000)与已回款挂账(6000)双快照
  const snapJson = sql(`select pay_method_snapshot_json from bar_order_settle where order_id = ${Number(oR)} and type = 1 order by id desc limit 1`)[0]
  const snaps = JSON.parse(snapJson || '[]')
  assert.ok(snaps.some((s) => s.paymentId === wxR2 && s.netAmt === 8000), 'Helium P1-3: 快照应含微信 8000')
  assert.ok(snaps.some((s) => s.paymentId === -Number(tabR1) && s.netAmt === 6000 && s.countInRev === false && s.perfRatio === 100), 'Helium P1-3: 快照必须补录已回款挂账 6000（countInRev=false, perfRatio=100）')
})

test('9) L3 P1 权限/遮罩/挂账幂等/跨批团购/部分现金+挂账撤签复位', async () => {
  // 9a. Carbon P1-3：hideOrderAmount=true（即使 tableCheckout=true）严禁访问 gift-eligible-staff 与代选赠酒
  fail(await get(hideOrderStaff, '/bar/order/gift-eligible-staff', { productId: prodBeer }), PERM_DENIED, 'Carbon P1-3: hideOrderAmount=true 员工禁查可赠员工')
  // hideGiftAmount=true（且 hideOrderAmount=false）查询时脱敏金额字段但精准返回 quotaEnough
  const maskedOk = ok(await get(hideGiftStaff, '/bar/order/gift-eligible-staff', { productId: prodBeer, amountFen: 5000 }), '隐赠额员工查50元')
  const mRowOk = maskedOk.find((x) => Number(x.userId) === Number(giftStaffOk.id))
  assert.ok(mRowOk, '隐赠额列表应含营销赠酒员')
  assert.equal(mRowOk.quotaMasked, true, 'Carbon P1-3: quotaMasked=true')
  assert.equal(mRowOk.shiftCap, null, 'Carbon P1-3: shiftCap 脱敏为 null')
  assert.equal(mRowOk.effectiveLeft, null, 'Carbon P1-3: effectiveLeft 脱敏为 null')
  assert.equal(mRowOk.quotaEnough, true, 'Carbon P1-3: 剩余50元赠50元应返回 quotaEnough=true')
  const maskedNo = ok(await get(hideGiftStaff, '/bar/order/gift-eligible-staff', { productId: prodBeer, amountFen: 8000 }), '隐赠额员工查80元')
  const mRowNo = maskedNo.find((x) => Number(x.userId) === Number(giftStaffOk.id))
  assert.equal(mRowNo.quotaEnough, false, 'Carbon P1-3: 剩余50元赠80元应返回 quotaEnough=false')

  // 9b. Helium P1-1 / P1-2 / Carbon P1-5：signCredit 幂等校验 markItems、跨批未核团购拦截、直点单禁 scoped=true
  const tS = nextTable()
  const oS = await openTable(A, tS)
  const bS1 = ok(await post(A, '/bar/order/place', {
    orderId: oS, items: [{ productId: prodBeer, quantity: 1 }, { grouponId: grouponSetId, quantity: 1 }], requestId: rid(),
  }), 'bS1含啤酒与未核团购')
  const bS2 = ok(await post(A, '/bar/order/place', {
    orderId: oS, items: [{ productId: prodSnack, quantity: 1 }], requestId: rid(),
  }), 'bS2含薯条')
  const detS = ok(await get(A, '/bar/order/get', { id: oS }), '查跨批明细')
  const itS1 = detS.batches.find((x) => x.id === bS1).items.find((x) => x.productId === prodBeer).id
  const itS2 = detS.batches.find((x) => x.id === bS2).items.find((x) => x.productId === prodSnack).id
  fail(await post(A, '/bar/pay/credit-sign', {
    orderId: oS, creditStaffUserId: creditStaffA.id, itemIds: [itS1, itS2], requestId: rid(),
  }), CREDIT_SET_FIRST, 'Helium P1-2 / Carbon P1-5: 跨批次 itemIds 触及含未核销团购批次必须拦截 CREDIT_SET_FIRST')

  // 幂等复用 rid 换不同 itemIds 必须报 REQUEST_ID_REUSED
  const crRid = rid()
  const tabS2 = ok(await post(A, '/bar/pay/credit-sign', {
    orderId: oS, creditStaffUserId: creditStaffA.id, itemIds: [itS2], requestId: crRid,
  }), '对itS2按品挂账')
  // 同参数重试成功返回同 tabId
  assert.equal(ok(await post(A, '/bar/pay/credit-sign', {
    orderId: oS, creditStaffUserId: creditStaffA.id, itemIds: [itS2], requestId: crRid,
  }), '同参数幂等重试'), tabS2)
  // 换 itemIds 复用同 rid -> REQUEST_ID_REUSED
  fail(await post(A, '/bar/pay/credit-sign', {
    orderId: oS, creditStaffUserId: creditStaffA.id, itemIds: [itS1], requestId: crRid,
  }), REQUEST_ID_REUSED, 'Helium P1-1: 复用 requestId 换 itemIds 必须报 REQUEST_ID_REUSED')

  // 吧台直点单禁 scoped=true 挂账
  const qRes = ok(await post(A, '/bar/order/quick-place', {
    items: [{ productId: prodBeer, quantity: 1 }], requestId: rid(),
  }), '建吧台直点单')
  failAny(await post(A, '/bar/pay/credit-sign', {
    orderId: qRes.orderId, creditStaffUserId: creditStaffA.id, batchId: qRes.batchId, requestId: rid(),
  }), 'Carbon P1-5: 吧台直点单严禁 scoped=true 按单挂账')

  // 9c. Carbon P1-6：单品「部分现金(¥20) + 部分挂账(¥30)」撤销挂账后，paidMark 必须复位 false 可继续收余款
  const tPart = nextTable()
  const oPart = await openTable(A, tPart)
  const bPart = ok(await post(A, '/bar/order/place', { orderId: oPart, items: [{ productId: prodBeer, quantity: 1 }], requestId: rid() }), '点啤酒50')
  const detPart0 = ok(await get(A, '/bar/order/get', { id: oPart }), '查单品ID')
  const itPart = detPart0.batches[0].items[0].id
  const mixRes = ok(await post(A, '/bar/pay/pay-items-mixed', {
    orderId: oPart, itemIds: [itPart], cashAmount: 2000, otherMethod: WX, requestId: rid(),
  }), '先付20元现金+30元待扫微信')
  ok(await post(A, '/bar/pay/cancel-pending', { id: mixRes.scanPaymentId }), '取消待扫微信保留20元部分现金')
  const tabPart = ok(await post(A, '/bar/pay/credit-sign', {
    orderId: oPart, creditStaffUserId: creditStaffA.id, itemIds: [itPart], requestId: rid(),
  }), '余款30元挂账')
  assert.equal(sql(`select paid_mark+0 from bar_order_item where id = ${Number(itPart)}`)[0], '1', '足额覆盖后 paid_mark=1')
  ok(await post(A, '/bar/pay/revoke-credit', { orderId: oPart, tabId: tabPart, reason: '撤30元挂账' }), '撤销30元挂账')
  assert.equal(sql(`select paid_mark+0 from bar_order_item where id = ${Number(itPart)}`)[0], '0', 'Carbon P1-6: 仅剩20元现金不足50元，撤签后 paid_mark 必须复位为 0')
  ok(await post(A, '/bar/pay/pay-items', { orderId: oPart, method: CASH, itemIds: [itPart], requestId: rid() }), '继续补齐剩余30元现金成功')
  assert.equal(sql(`select paid_mark+0 from bar_order_item where id = ${Number(itPart)}`)[0], '1', '补齐30元后 paid_mark=1')

  // 9d. Helium P1-7：STATUS_OPEN 跨班撤销挂账必须要求店主权（非店主仅持 canRefund=true 被拒 REOPEN_OWNER_ONLY）
  const tCross = nextTable()
  const oCross = await openTable(A, tCross)
  const bCross = ok(await post(A, '/bar/order/place', { orderId: oCross, items: [{ productId: prodBeer, quantity: 1 }], requestId: rid() }), '跨班测试单')
  const tabCross = ok(await post(A, '/bar/pay/credit-sign', { orderId: oCross, creditStaffUserId: creditStaffA.id, batchId: bCross, requestId: rid() }), '按单挂账')
  sql(`update bar_credit_tab set shift_id = shift_id - 1 where id = ${Number(tabCross)}`)
  fail(await post(waiterCanVoid, '/bar/pay/revoke-credit', { orderId: oCross, tabId: tabCross, reason: '非店主跨班撤签' }),
    REOPEN_OWNER_ONLY, 'Helium P1-7: STATUS_OPEN 跨班撤销挂账非店主必须被拒 REOPEN_OWNER_ONLY')
  ok(await post(A, '/bar/pay/revoke-credit', { orderId: oCross, tabId: tabCross, reason: '店主跨班撤签' }), '店主允许跨班撤销同日挂账')
})

test('10) L3 P2 边界：继续点单扫码批/空批/幂等载荷 + 取消批次先付/直退幂等计数 + 挂账一键清台与看板金额', async () => {
  // 10a. Carbon P1-4 / Helium P2-1：扫码批次(self_order=1)上收银台追加禁扫码商品成功；空退批拦截；同 rid 换商品报 REQUEST_ID_REUSED
  const tApp = nextTable()
  const oApp = await openTable(A, tApp)
  const bQr = ok(await post(A, '/bar/order/place', { orderId: oApp, items: [{ productId: prodBeer, quantity: 1 }], requestId: rid() }), '下批次模拟扫码')
  sql(`update bar_order_batch set self_order = 1 where id = ${Number(bQr)}`)
  const appRid = rid()
  ok(await post(A, '/bar/order/append-batch', {
    batchId: bQr, items: [{ productId: prodNoQr, quantity: 1 }], requestId: appRid,
  }), 'Carbon P1-4: 收银台向扫码批次追加禁扫码商品必须成功')
  fail(await post(A, '/bar/order/append-batch', {
    batchId: bQr, items: [{ productId: prodSnack, quantity: 1 }], requestId: appRid,
  }), REQUEST_ID_REUSED, 'Helium P2-1: 复用 append requestId 提交不同商品必须报 REQUEST_ID_REUSED')

  // 10b. Carbon P2-1 / Helium P2-2：cancelUnpaidBatch 先付取消幂等重试 + 后结直退幂等返回实际 count=2
  const tCan = nextTable()
  const oCan = await openTable(A, tCan)
  const bCanPre = ok(await post(A, '/bar/order/place', {
    orderId: oCan, items: [{ productId: prodBeer, quantity: 1 }], prepay: true, requestId: rid(),
  }), '先付单')
  const preCanRid = rid()
  const preR1 = ok(await post(A, '/bar/order/cancel-batch', { batchId: bCanPre, reason: '先付取消', requestId: preCanRid }), '先付首次取消')
  const preR2 = ok(await post(A, '/bar/order/cancel-batch', { batchId: bCanPre, reason: '先付取消', requestId: preCanRid }), 'Carbon P2-1: 先付取消同rid幂等重试')
  assert.equal(preR1.mode, 'canceled')
  assert.equal(preR2.mode, 'canceled')

  const bCanPost = ok(await post(A, '/bar/order/place', {
    orderId: oCan, items: [{ productId: prodBeer, quantity: 1 }, { productId: prodSnack, quantity: 1 }], prepay: false, requestId: rid(),
  }), '后结2品单')
  const postCanRid = rid()
  const postR1 = ok(await post(waiterCanVoid, '/bar/order/cancel-batch', { batchId: bCanPost, reason: '后结直退', requestId: postCanRid }), '后结首次直退')
  const postR2 = ok(await post(waiterCanVoid, '/bar/order/cancel-batch', { batchId: bCanPost, reason: '后结直退', requestId: postCanRid }), 'Helium P2-2: 后结直退幂等重试')
  assert.equal(postR1.count, 2)
  assert.equal(postR2.count, 2, 'Helium P2-2: 幂等重试必须返回真实退品条数 2 而非硬编码 1')

  // 已全退空批次禁止 append-batch
  failAny(await post(A, '/bar/order/append-batch', {
    batchId: bCanPost, items: [{ productId: prodBeer, quantity: 1 }], requestId: rid(),
  }), 'Carbon P1-4: 全退空批次严禁继续追加商品')

  // 10c. Carbon P2-2：按单挂账零欠款留桌台在待清台列表显示非零金额，且一键清台 clear-all 可清掉
  const tClr = nextTable()
  const oClr = await openTable(A, tClr)
  const bClr = ok(await post(A, '/bar/order/place', { orderId: oClr, items: [{ productId: prodWhisky, quantity: 1 }], requestId: rid() }), '挂账清台单80')
  ok(await post(A, '/bar/pay/credit-sign', { orderId: oClr, creditStaffUserId: creditStaffA.id, batchId: bClr, requestId: rid() }), '按单挂账80留桌')
  const cand = ok(await get(A, '/bar/order/clear-board'), '查待清台候选列表')
  const hitClr = (cand.clearable || []).find((x) => Number(x.tableId) === Number(tClr.id))
  assert.ok(hitClr, '按单挂账零欠款桌台应进入待清台候选')
  assert.equal(hitClr.totalAmount, 8000, 'Carbon P2-2: 待清台看板应显示挂账金额 8000 分而非 ¥0.00')
  ok(await post(A, '/bar/order/clear-all', {}), '一键清台')
  assert.equal(sql(`select ifnull(open_key,'NULL') from bar_order where id = ${Number(oClr)}`)[0], 'NULL', 'Carbon P2-2: 开放班次下一键清台应自动结清并清台按单挂账零欠款桌')
})

test('11) L3 Round 2 防线清零：穿仓兜底(团购/已回款/免低消) / 整单已回不归零 / 4B不吞预收 / 批内按品转整批幂等 / 混券不误复位', async () => {
  // 11a. Carbon R2 P0-1 路径 A：含已核团购套餐 + 5折 + b1挂账 -> 退 b2 未付单品穿透单点挂账额必须拦截 CREDIT_BLOCKS_REOPEN
  const tA = nextTable()
  const oA = await openTable(A, tA)
  const bA1 = ok(await post(A, '/bar/order/place', { orderId: oA, items: [{ productId: prodWhisky, quantity: 1 }], requestId: rid() }), '路径A b1洋酒80')
  const bA2 = ok(await post(A, '/bar/order/place', {
    orderId: oA, items: [{ productId: prodWhisky, quantity: 1 }, { grouponId: grouponSetId, quantity: 1 }], requestId: rid(),
  }), '路径A b2洋酒80+团购99')
  const detA = ok(await get(A, '/bar/order/get', { id: oA }), '查路径A明细')
  const setA = detA.batches.find((x) => x.id === bA2).items.find((x) => x.kind === 1)
  const itA2 = detA.batches.find((x) => x.id === bA2).items.find((x) => x.productId === prodWhisky)
  ok(await post(A, '/bar/pay/groupon', { orderId: oA, type: 1, itemId: setA.id, count: 1, clearTable: false, requestId: rid() }), '核销路径A团购套餐券')
  ok(await post(A, '/bar/pay/discount', { orderId: oA, discountRate: 50, reduceAmount: 0 }), '路径A整单5折(单点应付80)')
  ok(await post(A, '/bar/pay/credit-sign', { orderId: oA, creditStaffUserId: creditStaffA.id, batchId: bA1, requestId: rid() }), '路径A b1挂账80')
  fail(await post(A, '/bar/order/void-submit', {
    itemId: itA2.id, quantity: 1, part: 'charged', reason: '试图穿透团购单点挂账额', autoRefund: false, requestId: rid(),
  }), CREDIT_BLOCKS_REOPEN, 'Carbon R2 P0-1 路径A: 退未付他批使单点应付跌破挂账额必须拦截 CREDIT_BLOCKS_REOPEN')

  // 11b. Carbon R2 P0-1 路径 B / Helium R2-P2-2：5折 + b1挂账并回款(STATUS_REPAID, creditAmount=0) -> 退 b2 未付单品必须拦截 CREDIT_BLOCKS_REOPEN
  const tB = nextTable()
  const oB = await openTable(A, tB)
  const bB1 = ok(await post(A, '/bar/order/place', { orderId: oB, items: [{ productId: prodWhisky, quantity: 1 }], requestId: rid() }), '路径B b1洋酒80')
  const bB2 = ok(await post(A, '/bar/order/place', { orderId: oB, items: [{ productId: prodWhisky, quantity: 1 }], requestId: rid() }), '路径B b2洋酒80')
  const detB = ok(await get(A, '/bar/order/get', { id: oB }), '查路径B明细')
  const itB2 = detB.batches.find((x) => x.id === bB2).items[0]
  ok(await post(A, '/bar/pay/discount', { orderId: oB, discountRate: 50, reduceAmount: 0 }), '路径B整单5折(应付80)')
  const tabB1 = ok(await post(A, '/bar/pay/credit-sign', { orderId: oB, creditStaffUserId: creditStaffA.id, batchId: bB1, requestId: rid() }), '路径B b1挂账80')
  ok(await post(A, '/bar/pay/credit-repay', { id: tabB1, method: CASH, requestId: rid() }), '路径B b1登记回款(不写bar_payment)')
  fail(await post(A, '/bar/order/void-submit', {
    itemId: itB2.id, quantity: 1, part: 'charged', reason: '试图穿透已回款挂账', autoRefund: false, requestId: rid(),
  }), CREDIT_BLOCKS_REOPEN, 'Carbon R2 P0-1 路径B / Helium R2-P2-2: 挂账已回款后退他批致应付跌破回款挂账额必须拦截 CREDIT_BLOCKS_REOPEN')

  // 11c. Carbon R2 P0-1 路径 C：低消包厢按单挂账覆盖低消差额后，点免低消必须拦截 CREDIT_BLOCKS_REOPEN
  const tC = nextTable()
  sql(`update bar_table set min_spend = 20000 where id = ${Number(tC.id)}`)
  const oC = await openTable(A, tC)
  const bC1 = ok(await post(A, '/bar/order/place', { orderId: oC, items: [{ productId: prodWhisky, quantity: 1 }], requestId: rid() }), '路径C b1洋酒80')
  const bC2 = ok(await post(A, '/bar/order/place', { orderId: oC, items: [{ productId: prodWhisky, quantity: 1 }], requestId: rid() }), '路径C b2洋酒80')
  ok(await post(A, '/bar/pay/discount', { orderId: oC, discountRate: 50, reduceAmount: 0 }), '路径C 5折(单点80+低消差40=120)')
  ok(await post(A, '/bar/pay/credit-sign', { orderId: oC, creditStaffUserId: creditStaffA.id, batchId: bC1, requestId: rid() }), '路径C b1挂账80')
  ok(await post(A, '/bar/pay/credit-sign', { orderId: oC, creditStaffUserId: creditStaffB.id, batchId: bC2, requestId: rid() }), '路径C b2挂账40(含低消差)')
  fail(await post(A, '/bar/pay/min-waive', { orderId: oC, waived: true }), CREDIT_BLOCKS_REOPEN, 'Carbon R2 P0-1 路径C: 挂账覆盖低消差后免低消致穿仓必须拦截 CREDIT_BLOCKS_REOPEN')

  // 11d. Carbon R2 P1-2 ①：整单挂账回款后，桌台详情与 report-tabs 4A 金额绝不归零（保持 ¥50.00，revenueAmount=0）
  const tW = nextTable()
  const oW = await openTable(A, tW)
  const bW = ok(await post(A, '/bar/order/place', { orderId: oW, items: [{ productId: prodBeer, quantity: 1 }], requestId: rid() }), '整单挂账啤酒50')
  const tabW = ok(await post(A, '/bar/pay/credit-sign', { orderId: oW, creditStaffUserId: creditStaffA.id, requestId: rid() }), '整单挂账50')
  ok(await post(A, '/bar/pay/credit-repay', { id: tabW, method: CASH, requestId: rid() }), '整单挂账登记回款50')
  const detW = ok(await get(A, '/bar/order/get', { id: oW }), '查整单已回款挂账桌台详情')
  assert.equal(detW.batches.find((x) => x.id === bW).paidAmount, 5000, 'Carbon R2 P1-2: 整单挂账回款后桌台批次 paidAmount 必须为 5000 而非 0')
  const rptW = ok(await get(A, '/bar/order/report-tabs'), '查整单已回款挂账4A报表')
  const rowW = (rptW.paidItems || []).find((x) => Number(x.batchId) === Number(bW))
  assert.ok(rowW, '4A应展示整单已回款挂账行')
  assert.equal(rowW.amount, 5000, 'Carbon R2 P1-2: 4A 整单已回款挂账 amount 必须为 5000 而非 0')
  assert.equal(rowW.revenueAmount, 0, '整单已回款挂账不入营业实收')
  assert.equal(rowW.countedInRevenue, false)
  assert.equal(rowW.creditRepaid, true)

  // 11e. Carbon R2 P1-2 ②：在桌混有整单预收现金(¥40) + b1按单挂账(¥50) + b2未付(¥80) -> report-tabs 4B 不吞 ¥40 预收
  const tWp = nextTable()
  const oWp = await openTable(A, tWp)
  const bWp1 = ok(await post(A, '/bar/order/place', { orderId: oWp, items: [{ productId: prodBeer, quantity: 1 }], requestId: rid() }), 'wp b1啤酒50')
  ok(await post(A, '/bar/order/place', { orderId: oWp, items: [{ productId: prodWhisky, quantity: 1 }], requestId: rid() }), 'wp b2洋酒80')
  ok(await post(A, '/bar/pay/pay', { orderId: oWp, method: CASH, amount: 4000, clearTable: false, requestId: rid() }), '整单预收现金40')
  ok(await post(A, '/bar/pay/credit-sign', { orderId: oWp, creditStaffUserId: creditStaffA.id, batchId: bWp1, requestId: rid() }), 'b1按单挂账50')
  const rptWp = ok(await get(A, '/bar/order/report-tabs'), '查含预收+按单挂账的4B报表')
  const rowWpAdv = (rptWp.paidItems || []).find((x) => x.rowKey === `d_o${oWp}_wp`)
  assert.ok(rowWpAdv && rowWpAdv.amount === 4000 && rowWpAdv.revenueAmount === 4000 && rowWpAdv.countedInRevenue === true,
    'Carbon R2 P1-2: 同桌存在按单挂账批次时，4B 绝不可吞掉未绑明细的 4000 分整单预收款')

  // 11f. Helium R2-P2-1：同批按品挂账(batchId=b, itemIds=[i1]) 后复用同 rid 请求整批(batchId=b, itemIds=null) 必须报 REQUEST_ID_REUSED
  const tIdem = nextTable()
  const oIdem = await openTable(A, tIdem)
  const bIdem = ok(await post(A, '/bar/order/place', {
    orderId: oIdem, items: [{ productId: prodBeer, quantity: 1 }, { productId: prodSnack, quantity: 1 }], requestId: rid(),
  }), '同批2品')
  const detIdem = ok(await get(A, '/bar/order/get', { id: oIdem }), '查2品ID')
  const itIdem1 = detIdem.batches[0].items.find((x) => x.productId === prodBeer)
  const rIdem = rid()
  ok(await post(A, '/bar/pay/credit-sign', {
    orderId: oIdem, creditStaffUserId: creditStaffA.id, batchId: bIdem, itemIds: [itIdem1.id], requestId: rIdem,
  }), '同批按品挂账i1')
  fail(await post(A, '/bar/pay/credit-sign', {
    orderId: oIdem, creditStaffUserId: creditStaffA.id, batchId: bIdem, requestId: rIdem,
  }), REQUEST_ID_REUSED, 'Helium R2-P2-1: 同批按品挂账后复用同rid切整批挂账必须报 REQUEST_ID_REUSED')

  // 11g. Carbon R2 P2-1(b)：b1(¥120) 先核 58代100 团购代金券 + b1 挂账余款 ¥20 -> 加点 b2 后退 b2 触发 reconcileOpenSettledMarksInTx，b1 不被误复位
  const tRec = nextTable()
  const oRec = await openTable(A, tRec)
  const bRec1 = ok(await post(A, '/bar/order/place', { orderId: oRec, items: [{ productId: prodSnack, quantity: 2 }], requestId: rid() }), 'b1薯条120')
  ok(await post(A, '/bar/pay/groupon', { orderId: oRec, type: 2, grouponId: grouponVoucherId, count: 1, clearTable: false, requestId: rid() }), '核58代100代金券')
  ok(await post(A, '/bar/pay/credit-sign', { orderId: oRec, creditStaffUserId: creditStaffA.id, batchId: bRec1, requestId: rid() }), 'b1按单挂账余款20')
  const bRec2 = ok(await post(A, '/bar/order/place', { orderId: oRec, items: [{ productId: prodBeer, quantity: 2 }], requestId: rid() }), '加点b2啤酒100')
  const detRec = ok(await get(A, '/bar/order/get', { id: oRec }), '查b2明细')
  const itRec1 = detRec.batches.find((x) => x.id === bRec1).items[0]
  const itRec2 = detRec.batches.find((x) => x.id === bRec2).items[0]
  ok(await post(A, '/bar/order/void-item', { itemId: itRec2.id, quantity: 1, reason: '退b2的1瓶触发reconcile', requestId: rid() }), '退b2 1瓶触发reconcile')
  assert.equal(sql(`select paid_mark+0 from bar_order_item where id = ${Number(itRec1.id)}`)[0], '1', 'Carbon R2 P2-1(b): 团购代金券+按单挂账余款覆盖的 b1 不得被 reconcile 误复位 paid_mark=0')
  assert.equal(sql(`select settled_mark+0 from bar_order_batch where id = ${Number(bRec1)}`)[0], '1', 'Carbon R2 P2-1(b): b1 保持 settled_mark=1')
})
