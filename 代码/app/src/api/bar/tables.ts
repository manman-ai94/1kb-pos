// 【接口 · 桌台和点单】桌台、开台、搭台联台、叫起催单、清台、酒单、下单、换桌并桌。
import { request } from '@/utils/request'
import type { Area, Category, Order, OrderDetail, PlaceItem, Product, Table } from './base'

// ---------- 桌台、开台、点单 ----------
export const getAreas = () => request<Area[]>('GET', '/bar/area/list')
export const getTables = () => request<Table[]>('GET', '/bar/table/list')
/** 桌台上的单：进行中的、已结清还没清台的、反结账中不占桌的 */
export const getOpenOrders = () => request<Order[]>('GET', '/bar/order/open-list')
/** 开台。桌上挂着已结清的单会报"A3 已结清，先清台" */
/** 6.2：开台可以带负责员工（这张桌的业绩归谁）、熟客手机尾号（4 位）和称呼；0.7.3 支持完整手机号 reservePhone */
export const openTable = (tableId: number, guests: number, extra?: { staffId?: number; customerTail?: string; customerName?: string; minSpend?: number; remark?: string; reservePhone?: string }) =>
  request<number>('POST', '/bar/order/open', { tableId, guests, ...(extra || {}) })
/** 0.7.0/0.7.4 编辑已开台信息（客人名、手机尾号、人数、营销归属、低消、备注） */
export const updateOpenInfo = (b: { orderId: number; updateStaff?: boolean; staffId?: number | null; customerName?: string; customerTail?: string; guests?: number; minSpend?: number; remark?: string
  /** 0.9.5 #8 客人 11 位手机号：不带是不改，空串是清掉；带了又没带尾号时，尾号跟着改成后 4 位 */
  reservePhone?: string }) =>
  request<boolean>('POST', '/bar/order/update-open-info', b)
/** 1.5.0 #7 修改单轮消费/赠送批次下单人（仅改 bar_order_batch.ordered_by，绝不碰营销归属与 item.ordered_by） */
export const updateBatchOrderedBy = (batchId: number, orderedBy: number) =>
  request<boolean>('POST', '/bar/order/batch/update-ordered-by', { batchId, orderedBy })
/** 1.6.0 #17 修改已结订单的营销归属与下单人（同步重算相应员工业绩与提成） */
export const updateOrderAttribution = (body: {
  orderId: number
  updateStaff?: boolean
  staffId?: number | null
  updateOrderedBy?: boolean
  orderedBy?: number | null
  batchId?: number | null
}) => request<boolean>('POST', '/bar/order/update-attribution', body)
/** 6.2 开台时能选的负责员工：这家店的人 */
export const getStaffOptions = () => request<{ id: number; name: string }[]>('GET', '/bar/order/staff-options')
/** 1.1.2 #10 点促销品可选促销员名单（本店全部在职员工） */
export const getPromoterOptions = () => request<{ id: number; name: string }[]>('GET', '/bar/order/promoter-options')
/** 6.2 新增搭台子单：在这张单的桌上再开一张单（各点各的、各结各的）。回子单的编号 */
export const openSub = (id: number, body?: {
  guests?: number
  updateStaff?: boolean
  staffId?: number | null
  customerName?: string
  customerTail?: string
  reservePhone?: string
  minSpend?: number
  remark?: string
}) => request<number>('POST', '/bar/order/sub-open', { id, ...(body || {}) })
/** 6.2 合并搭台子单：这张桌上别的进行中的单都并进主单 */
export const mergeSubs = (id: number) => request<boolean>('POST', '/bar/order/sub-merge', { id })
/** 6.2 联台：两张在座的桌互相指上（各记各的单，结账时可以合在一起结） */
export const linkOrders = (orderId: number, targetId: number) => request<boolean>('POST', '/bar/order/link', { orderId, targetId })
/** 6.2 解除联台 */
export const unlinkOrder = (id: number) => request<boolean>('POST', '/bar/order/unlink', { id })
/** 6.2 认领本桌：把这张进行中的单的负责员工改成我 */
export const claimOrder = (id: number) => request<boolean>('POST', '/bar/order/claim', { id })
/** 6.2 待买单：客人叫了买单、还没付。on 假是取消 */
export const setPrecheck = (id: number, on: boolean) => request<boolean>('POST', '/bar/order/precheck', { id, on })
/** 6.2 叫起：挂起的一样酒现在让吧台做 */
export const fireItem = (id: number) => request<boolean>('POST', '/bar/order/item-fire', { id })
/** 6.2 催单 */
export const rushItem = (id: number) => request<boolean>('POST', '/bar/order/item-rush', { id })
/** 撤台：没酒没钱的单作废。反结账中的不能撤 */
export const cancelOrder = (id: number) => request<boolean>('POST', '/bar/order/cancel', { id })
/**
 * 清台：已结清的单把桌腾出来，单子不动。已经清过的也回 true。
 * 清了台以后，这张单上没出品的轮次从吧台待办里拿掉、不算出品（第 5 件）；清之前还有没出品的，桌台详情上"清台"要点两下
 */
export const clearOrder = (orderId: number) => request<boolean>('POST', '/bar/order/clear', { orderId })
/**
 * 一键清台（交班页，打烊时用；小事 1）：把已结清还没清台的桌一次清掉，回清了几桌（0 是没有要清的，或者刚被别人清完了）。
 * orderIds 带点第二下"确认清台 N 桌"时看到的那几张（桌台列表里已结清、占着桌的）：后端只清这几张里现在还已结清、还占着桌的，
 * 这几秒里刚结清的桌不跟着清。不带是所有已结清没清台的。一次最多 500 张。
 * 跟一张张清一样：人人能点，不开班、不动钱；反结账中的、还没结清的不清；没出品的轮次照第 5 件拿掉。
 * 回包丢了再点一次只会清剩下的，不用操作编号
 */
export const clearAllTables = (orderIds?: number[]) =>
  request<number>('POST', '/bar/order/clear-all', orderIds ? { orderIds } : {})

/** 1.0.2 #1/#7 工作台《待清台》总览接口 */
export interface ClearTableItem {
  tableId: number
  tableNo: string
  areaName: string
  orderIds: number[]
  orderCount: number
  splitCount: number
  totalAmount: number
  paidAt?: number | string | null
  guestLabel: string
  staffName: string
  emptyOnly?: boolean
  allVoidedOnly?: boolean
}
export interface BlockedTableItem {
  tableId: number
  tableNo: string
  areaName: string
  focusOrderId: number
  focusCardId: string
  orderCount: number
  paidOrderCount: number
  openOrderCount: number
  unpaidAmount: number
  pendingApprovalCount: number
  blockType: 'approval' | 'order'
  blockReason: string
  guestLabel: string
}
export interface ClearBoardResult {
  clearable: ClearTableItem[]
  blocked: BlockedTableItem[]
}
export interface ClearBatchResult {
  clearedTables: number
  clearedOrders: number
  clearedTableNos: string[]
  skipped: { tableId: number; tableNo: string; reason: string }[]
}
export const getClearBoard = () => request<ClearBoardResult>('GET', '/bar/order/clear-board')
export const clearTablesBatch = (tableIds?: number[]) =>
  request<ClearBatchResult>('POST', '/bar/order/clear-batch', tableIds && tableIds.length ? { tableIds } : {})
/** 反结账：已结清的单重新打开来改。没交班的店主和岗位能退款的能做，交了班的只有店主 */
export const reopenOrder = (orderId: number) => request<boolean>('POST', '/bar/order/reopen', { orderId })

export const getOrder = (id: number) => request<OrderDetail>('GET', '/bar/order/get', { id })
export const getCategories = () => request<Category[]>('GET', '/bar/category/list')
/** 酒单一页最多几款：后端分页的上限，多要报错 */
export const PRODUCT_PAGE = 200
/**
 * 酒单上的酒，在售、沽清、下架的都有（status 看是哪一种；删掉的不在）。点单页、沽清页、存酒选酒用。
 * 整个酒单一页一页取完（简报后补：原来只取第一页 200 款，超过 200 款的店后面的看不到），跟店铺后台的 getAllProducts 一个取法：
 * 这一页不满、或者取够了总数就停，200 款以内的店照旧只取一次；一页取完再取下一页，不一下子发一串请求。
 * 有一页没取到就整个算没取到（照旧报错），不拿半份酒单当全部。
 * 后端按排序、编号排，中途有人加了、删了酒，前后两页可能错开一款：按编号去重，最多取 100 页
 */
export const getProducts = async () => {
  const seen = new Set<number>()
  const all: Product[] = []
  for (let pageNo = 1; pageNo <= 100; pageNo++) {
    const page = await request<{ list: Product[]; total: number }>('GET', '/bar/product/page', { pageNo, pageSize: PRODUCT_PAGE })
    const list = page.list || []
    for (const p of list) {
      if (seen.has(p.id)) continue
      seen.add(p.id)
      all.push(p)
    }
    if (list.length < PRODUCT_PAGE || pageNo * PRODUCT_PAGE >= page.total) break
  }
  return all
}
/** 沽清（on 为真）或者恢复在售，人人能点，只在在售和沽清之间切。已下架的报"已下架的酒不能沽清"（PRODUCT_OFF_SHELF） */
/** 6.2 置顶到客人酒单、取消置顶（主理人推荐）。要能看营业数 */
export const featureProduct = (id: number, on: boolean) => request<boolean>('POST', '/bar/product/feature', { id, on })
export const soldOut = (id: number, on: boolean) => request<boolean>('POST', '/bar/product/sold-out', { id, soldOut: on })
/**
 * 点单、加单：下一轮。回的是这一轮的编号。
 * 已结清还没清台的单再点：后端在这张桌接一张新单，这一轮落在新单上（下完回桌台页按桌重新取单）。
 * backfill：反结账时从结账页"补单"，这一轮直接算已出品；只有反结账中的单认。
 * 团购套餐跟酒一起点（见 PlaceItem）：价钱只认项目上的团购价；停用了、里面的酒沽清或下架了、规格没了、任选没挑对，后端都会拦
 */
export const placeOrder = (orderId: number, items: PlaceItem[], remark?: string, requestId?: string, backfill?: boolean, prepay?: boolean) =>
  request<number>('POST', '/bar/order/place', { orderId, items, remark, requestId: requestId || undefined, backfill: backfill || undefined, prepay: prepay || undefined })
/** 1.0.14 仅点单模式（吧台直点）：原子建不占物理桌的直点单并落先付批次 */
export const quickPlaceOrder = (items: PlaceItem[], remark?: string, requestId?: string) =>
  request<{ orderId: number; batchId: number; tableNo: string }>('POST', '/bar/order/quick-place', { items, remark, requestId: requestId || undefined })
/** 1.0.14 仅点单模式「返回改单」：撤销未收款直点单 */
export const cancelQuickOrder = (id: number) =>
  request<boolean>('POST', '/bar/order/quick-cancel', { id })
/** 0.9.6 #4 手动取消先付后出票「未结订单」批次 */
export const cancelPrepayBatch = (batchId: number) =>
  request<boolean>('POST', '/bar/order/cancel-prepay-batch', { batchId })
/** 0.9.11 Bug#2 取消未结订单前置检查：返回是否可直接取消及需先撤销退款的渠道/金额明细（单位：分） */
export interface PrepayCancelCheck {
  canCancel: boolean
  hasPendingScan: boolean
  hasPendingApproval: boolean
  hasCashCall: boolean
  hasPaid: boolean
  totalRefundAmount: number
  refundLines: { method: number; label: string; amount: number; couponCodes?: string[] }[]
}
export const checkPrepayCancel = (batchId: number) =>
  request<PrepayCancelCheck>('GET', '/bar/order/prepay-cancel-check', { batchId })
/** v1.7.0 #1.2 结账页「继续点单」：直接追加商品至指定未结批次（同 batchId 同单号，后结仅出新增出品单） */
export const appendBatchItems = (batchId: number, items: PlaceItem[], remark?: string, requestId?: string) =>
  request<number>('POST', '/bar/order/append-batch', { batchId, items, remark: remark || undefined, requestId: requestId || undefined })
/** v1.7.0 #1.3 结账页未付明细右上角「取消订单」返回值 */
export interface CancelBatchResult {
  mode: 'canceled' | 'voided' | 'pending'
  count: number
  requestIds?: number[]
}
/** v1.7.0 #1.3 结账页未付明细右上角「取消订单」：先付直消 0 损耗，后结按权限整批退品或提审 */
export const cancelUnpaidBatch = (batchId: number, reason?: string, requestId?: string) =>
  request<CancelBatchResult>('POST', '/bar/order/cancel-batch', { batchId, reason: reason || undefined, requestId: requestId || undefined })
/** 0.9.0 #5 桌台未勾选直接点「赠送」进赠送点单页：单事务落单即转赠 */
export const placeGiftOrder = (orderId: number, items: PlaceItem[], remark?: string, requestId?: string) =>
  request<number>('POST', '/bar/order/place-gift', { orderId, items, remark, requestId: requestId || undefined })
export const moveOrder = (orderId: number, tableId: number) => request<boolean>('POST', '/bar/order/move', { orderId, tableId })
export const mergeOrder = (fromId: number, toId: number) => request<boolean>('POST', '/bar/order/merge', { fromId, toId })
export const transferOrderBatch = (body: { batchId: number; targetTableId?: number; targetOrderId?: number }) =>
  request<number>('POST', '/bar/order/transfer-batch', body)

// ---------- 0.7.2 Phase 3：退品审批 / 团购扫码核销 / 复台 ----------
export const submitVoidRequest = (b: {
  itemId: number
  quantity?: number
  reason: string
  part?: string
  requestId?: string
  autoRefund?: boolean
  refundSplits?: { paymentId: number; amount: number }[]
}) =>
  request<{ mode: 'voided' | 'voided_refunded' | 'pending'; requestId: number | null; refundedAmount?: number }>('POST', '/bar/order/void-submit', b)
export const approveVoidRequest = (requestId: number, approve: boolean, note?: string) =>
  request<boolean>('POST', '/bar/order/void-approve', { requestId, approve, note: note || undefined })
export const scanVerifyGroupon = (b: {
  orderId: number
  code: string
  codes?: string[]
  grouponId?: number
  targetItemId?: number
  itemPicks?: { itemIndex?: number; productId: number; comboPicks: { groupId: number; picks: { itemId: number; qty: number }[] }[] }[]
  groupPicks?: { groupIndex: number; productIds: number[] }[]
  picks?: { line: number; productId: number; quantity: number }[]
  requestId?: string
}) =>
  request<{ itemId: number; grouponId: number; grouponName: string; price: number; platform: number; kind?: 'groupon' | 'groupon_offset' | 'member_coupon' }>('POST', '/bar/order/groupon-scan-verify', b)
export interface ReopenCandidate {
  orderId: number
  orderNo5: string
  tableNo: string
  subNo?: number
  sameSitGroup?: boolean
  previewTableNo?: string
  previewSubNo?: number
  openedAt: number
  closedAt: number
  staffName: string
  customerName?: string | null
  customerTail?: string | null
  guests: number
  amount: number
  payAmount: number
  creditAmount?: number
  hasUnpaidCredit?: boolean
  creditSigner?: string | null
  remark?: string | null
  itemsSummary: string[]
}
export const getReopenCandidates = (tableId: number) =>
  request<ReopenCandidate[]>('GET', '/bar/order/reopen-candidates', { tableId })
export const reopenOrderToTable = (orderId: number, tableId?: number) =>
  request<{ orderId: number; tableId: number; tableNo: string; spawnedTemp: boolean }>('POST', '/bar/order/reopen-table', { orderId, tableId })
