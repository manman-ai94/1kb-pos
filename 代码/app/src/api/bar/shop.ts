// 【接口 · 手机管店】0.6.6「更多 → 门店管理」四件套用的：员工和岗位、酒单增改、桌台增改、提成规则保存、会员充卡快捷档位。
// 查区域、桌台、分类、酒单、沽清、提成规则这些原来就有的接口在 tables.ts、perf.ts 里，这里只补缺的。金额单位一律是分。
import { request } from '@/utils/request'
import { uploadPhoto } from '@/utils/upload'
import type { PhotoSaved } from '@/utils/upload'

// ---------- 员工和岗位（店主，或者岗位开了"后台管理"的人）----------
/** 一个岗位和它的权限开关（只列手机管店用得到的几样） */
export interface ShopPosition {
  id: number
  name: string
  /** 经手现金和挂账（收现金、会员充扣、签单、交班盲盘）。老后端不回这一项时当能 */
  canCash?: boolean | null
  /** 1.0.4 #3 (2A) 存酒免审直入柜 */
  canStoreWineDirect?: boolean | null
  /** 1.0.4 #3 (2A) 存酒入库审批 */
  canAuditWine?: boolean | null
  /** 1.0.6 #7d 查看全部存酒订单 */
  canViewAllWine?: boolean | null
  canVoid: boolean
  canGift?: boolean
  giftCap?: number | null
  /** 0.9.0 #5 按职位勾选的可赠送商品ID列表（null=全店可赠） */
  giftProductIds?: number[] | null
  canRefund: boolean
  canSeeSales: boolean
  /** 看账和提成 */
  canSeeBooks: boolean
  canAdmin: boolean
  /** 0.9.5 #9 交班、建优惠、每班赠送限不限额、整单优惠最低几折（100 不能优惠，10 不限） */
  canShift?: boolean
  canPromo?: boolean
  giftLimited?: boolean
  discountFloor?: number | null
  staffCount?: number
  editable?: boolean
  /** 看的人能不能把人分进这个岗位（添加员工时能不能选） */
  assignable?: boolean
}
/**
 * 0.9.5 #9 改一个岗位（后端 position-update 是整条覆盖：下面每一项都要带）。
 * 可赠送商品清单不走这里（另有 savePositionGiftProducts），后端会保留原来的；giftLimited 为假时 giftCap 存空
 */
export interface ShopPositionUpdateBody {
  id: number
  name: string
  canVoid: boolean
  canGift: boolean
  giftLimited: boolean
  giftCap: number | null
  discountFloor: number
  canRefund: boolean
  canShift: boolean
  canCash: boolean
  canStoreWineDirect?: boolean
  canAuditWine?: boolean
  canViewAllWine?: boolean
  canSeeSales: boolean
  canSeeBooks: boolean
  canPromo: boolean
  canAdmin: boolean
}
export const updateShopPosition = (body: ShopPositionUpdateBody) => request<boolean>('POST', '/bar/staff/position-update', body)
/** 店里的一个人：店主、员工、已停用的都在 */
export interface ShopStaff {
  userId: number
  username: string
  nickname: string
  mobile: string | null
  /** 0 在职 1 已停用 */
  status: number
  owner: boolean
  positionId: number | null
  /** 店主是"店主"，没分岗位是空 */
  positionName: string
  /** 看的人能不能改他（停用启用、重设密码）。店主、自己、比自己大的人是假 */
  editable: boolean
}
export const getShopStaffs = () => request<ShopStaff[]>('GET', '/bar/staff/list')
export const getShopPositions = () => request<ShopPosition[]>('GET', '/bar/staff/position-list')
/** 0.9.0 #5 按职位保存可赠送商品ID列表（null=全店可赠） */
export const savePositionGiftProducts = (id: number, productIds: number[] | null) =>
  request<boolean>('POST', '/bar/staff/position-gift-products', { id, productIds })
/** 添加员工：建一个能登录的账号并分好岗位。密码 6 到 16 位；他首次登录要先改密码。回的是新账号的编号（新后端也可能回带临时密码的对象） */
export const createShopStaff = (body: { nickname: string; username: string; password: string; mobile?: string; positionId: number }) =>
  request<any>('POST', '/bar/staff/create', body)
/** 停用（status 1）或恢复（status 0）。停用之后他马上掉线；在职账号满了不能恢复 */
export const setShopStaffStatus = (userId: number, status: number) => request<boolean>('POST', '/bar/staff/status', { userId, status })
/** 0.6.6 重置密码：后端生成一个临时密码并回来（他已登录的手机马上掉线，下次登录要先改密码）。不能重置店主 */
export const resetShopStaffPassword = (userId: number) => request<string>('POST', '/bar/staff/reset-password', { userId })

// ---------- 酒单增改（要后台管理）----------
/** 新增、修改一款酒。修改是整条写回去的：没带的状态、排序会被写成默认值，所以改的时候把原来的各栏原样带上 */
export interface ShopProductSkuBody {
  id?: number
  name: string
  unitName?: string
  /** 售价，分 */
  price: number
  /** 会员价，分（可空） */
  memberPrice?: number | null
  barcode?: string | null
  isWholeBottle?: boolean
  isDefault?: boolean
  /** 1.0.9 #3：点单是否可见可卖（默认 true；false 时仅存酒/赠送可选） */
  sellable?: boolean
  /** 1.0.9 #3（1A）：与默认规格的换算数量关系（正整数 >= 1，默认规格固定 1） */
  unitRatio?: number
  status?: number
  sort?: number
}

export interface ComboItemSaveReq {
  productId: number
  skuId?: number
  qty: number
  isDefault?: boolean
  sort?: number
}

export interface ComboGroupSaveReq {
  name: string
  /** 1 固定商品组 2 换品组 */
  groupType: number
  /** 换品组必选总杯数(>=1)；固定组传 0 */
  pickQty?: number
  sort?: number
  items: ComboItemSaveReq[]
}

export interface ShopCategoryBody {
  id?: number
  name: string
  sort?: number
  allowSale?: boolean
  allowQrOrder?: boolean
  manageStockVisible?: boolean
  /** 1.5.0 #14 分类图标图片 URL（清空传空串或配 clearIcon=true） */
  iconUrl?: string | null
  /** 1.5.0 #14 新上传的分类图标 photoId（来自 POST /bar/product/photo-upload） */
  iconPhotoId?: number | null
  /** 1.5.0 #14 显式清空分类图标 */
  clearIcon?: boolean
  /** 1.5.0 #15 分类商品展示布局：1=小图 2=商品大图 3=两列图 4=无图 */
  displayMode?: number
}
export const createShopCategory = (body: ShopCategoryBody) =>
  request<number>('POST', '/bar/category/create', body)
export const updateShopCategory = (body: ShopCategoryBody) =>
  request<boolean>('PUT', '/bar/category/update', body)
export const deleteShopCategory = (id: number) =>
  request<boolean>('DELETE', '/bar/category/delete', { id })
export const reorderShopCategories = (ids: number[]) =>
  request<boolean>('POST', '/bar/category/reorder', ids)

export interface ShopProductBody {
  id?: number
  categoryId: number
  productType?: number
  name: string
  unitName?: string
  /** 1.0.10 起点数（null 或 <=1 不限） */
  minQty?: number | null
  clearMinQty?: boolean
  /** 售价，分 */
  price: number
  enName?: string
  picUrl?: string
  picUrls?: string[]
  photoIds?: number[]
  costPrice?: number
  skus?: ShopProductSkuBody[]
  recipeGroupIds?: number[]
  comboGroups?: ComboGroupSaveReq[]
  specs?: any[]
  flavor?: string
  intro?: string
  tone?: number
  strength?: number
  sweetness?: number
  freshness?: number
  isNew?: boolean
  /** 0 在售 1 沽清 2 下架 */
  status?: number
  sort?: number
  /** 0.6.7 整瓶可存酒（与 storagePolicy > 0 双向同步） */
  canStore?: boolean
  /** 1.0.5 Batch 1 存酒类型：0 不可存 1 仅整支 2 全部 */
  storagePolicy?: number
  /** 1.0.5 Batch 1 单品存酒天数覆盖（null 跟随门店） */
  storageDays?: number | null
  clearStorageDays?: boolean
  /** 0.9.3 #11 计入营销业绩（与 countMktPerf 双向同步） */
  commissionable?: boolean
  countOrderPerf?: boolean
  countMktPerf?: boolean
  countMinSpend?: boolean
  trackInventory?: boolean
  /** 1.1.0 Batch 3：是否管库存 / 库存预警阈值 / 清空预警 / 单瓶回收提成(分) */
  manageStock?: boolean
  stockWarnQty?: number | null
  clearStockWarnQty?: boolean
  recycleCommFen?: number
  /** 1.1.2 #11：管理库存下的默认供应商 */
  supplierId?: number | null
  clearSupplierId?: boolean
  /** 1.0.5 Batch 1 会员卡结账：0 全卡 1 仅本金 2 仅赠金 3 禁止使用 */
  memberPayPolicy?: number
  allowSale?: boolean
  allowQrOrder?: boolean
  /** 1.0.5 Batch 1 出品档口：1 吧台 2 厨房/小吃 3 前厅/水吧 */
  stationId?: number
  /** 1.0.5 Batch 4A（5A）：商品级服务员提成（0 跟随全店 / 1 固定分 / 2 按比例万分之几；仅店主可改） */
  commissionMode?: number
  commissionAmount?: number
  commissionRateBp?: number
  /** 1.1.2 #9/#10：促销品属性（双轨提成，服务员原提成照拿） */
  isPromoItem?: boolean
  promoStaffIds?: number[]
  promoCommMode?: number
  promoCommAmount?: number
  promoCommRateBp?: number
}

export interface ShopProductPromoBatchBody {
  productIds: number[]
  isPromoItem?: boolean
  promoStaffIds?: number[]
  promoCommMode?: number
  promoCommAmount?: number
  promoCommRateBp?: number
}

export interface ShopProductBatchBody {
  productIds: number[]
  categoryId?: number
  status?: number
  stationId?: number
  storagePolicy?: number
  storageDays?: number
  clearStorageDays?: boolean
  allowSale?: boolean
  allowQrOrder?: boolean
  countOrderPerf?: boolean
  countMktPerf?: boolean
  countMinSpend?: boolean
  memberPayPolicy?: number
  commissionMode?: number
  commissionAmount?: number
  commissionRateBp?: number
}

export interface ShopProductCostItem {
  productId: number
  costPriceFen: number
}

export interface ShopSupplierOption {
  id: number
  name: string
  contact?: string | null
  phone?: string | null
}

export const createShopProduct = (body: ShopProductBody) => request<number>('POST', '/bar/product/create', body)
export const updateShopProduct = (body: ShopProductBody) => request<boolean>('PUT', '/bar/product/update', body)
export const batchUpdateShopProducts = (body: ShopProductBatchBody) => request<number>('POST', '/bar/product/batch-update', body)
export const batchPromoShopProducts = (body: ShopProductPromoBatchBody) => request<number>('POST', '/bar/product/batch-promo', body)
export const batchCostShopProducts = (items: ShopProductCostItem[]) => request<number>('POST', '/bar/product/batch-cost', { items })
export const getShopSuppliers = () => request<ShopSupplierOption[]>('GET', '/bar/stock/suppliers')
export const uploadProductPhoto = (filePath: string): Promise<PhotoSaved> => uploadPhoto('/bar/product/photo-upload', filePath)

// ---------- 1.0.5 Batch 2：商品估清与时段品 ----------
export interface SoldoutTimeWindow {
  start: string
  end: string
}
export interface SoldoutEffectiveState {
  mode: number
  remainQty: number | null
  initQty: number | null
  windowMode: number
  windows: SoldoutTimeWindow[]
  windowText: string | null
  soldOut: boolean
  reason: string | null
}
export interface SetSoldoutBody {
  skuId: number
  mode?: number
  qty?: number
  windowMode?: number
  windows?: SoldoutTimeWindow[]
}
export const setSkuSoldout = (body: SetSoldoutBody) => request<SoldoutEffectiveState>('POST', '/bar/soldout/set', body)
export const batchSetSoldout = (body: { skuIds: number[]; mode: number; qty?: number }) =>
  request<number>('POST', '/bar/soldout/batch-set', body)
export const clearAllSoldout = () => request<number>('POST', '/bar/soldout/clear-all', {})

// ---------- 1.0.12 Part A：独立「时段品」规则 ----------
export interface TimeWindowRuleVO {
  id: number
  name: string
  windows: SoldoutTimeWindow[]
  windowText: string | null
  categoryIds: number[]
  productIds: number[]
  enabled: boolean
  sort: number
}
export interface SaveTimeWindowRuleBody {
  id?: number
  name: string
  windows: SoldoutTimeWindow[]
  categoryIds?: number[]
  productIds?: number[]
  enabled?: boolean
  sort?: number
}
export const getTimeWindowRules = () => request<TimeWindowRuleVO[]>('GET', '/bar/soldout/window-rules')
export const saveTimeWindowRule = (body: SaveTimeWindowRuleBody) => request<number>('POST', '/bar/soldout/window-rules/save', body)
export const toggleTimeWindowRule = (id: number, enabled: boolean) => request<boolean>('POST', '/bar/soldout/window-rules/toggle', { id, enabled })
export const deleteTimeWindowRule = (id: number) => request<boolean>('POST', '/bar/soldout/window-rules/delete', { id })

// ---------- 1.0.5 Batch 3：做法管理 ----------
export interface RecipeOptionVO {
  id: number
  groupId?: number
  name: string
  /** 加价，分 */
  extraPrice: number
  isDefault: boolean
  sort?: number
}
export interface RecipeGroupVO {
  id: number
  name: string
  required: boolean
  multiSelect: boolean
  sort?: number
  options: RecipeOptionVO[]
  productIds?: number[]
}
export interface SaveRecipeGroupBody {
  id?: number
  name: string
  required: boolean
  multiSelect: boolean
  sort?: number
  options: { id?: number; name: string; extraPrice: number; isDefault: boolean; sort?: number }[]
  productIds?: number[]
}
export interface RecipeSalesStatVO {
  optionId: number
  groupId: number
  groupName: string
  optionName: string
  salesQty: number
  salesAmount: number
}
export const getRecipeGroups = () => request<RecipeGroupVO[]>('GET', '/bar/recipe/list')
export const saveRecipeGroup = (body: SaveRecipeGroupBody) => request<number>('POST', '/bar/recipe/save', body)
export const deleteRecipeGroup = (id: number) =>
  request<boolean>('POST', '/bar/recipe/delete?id=' + encodeURIComponent(String(id)))
export const bindRecipeGroupProducts = (groupId: number, productIds: number[]) =>
  request<number>('POST', '/bar/recipe/bind-products', { groupId, productIds })
export const getRecipeSalesStats = (from?: string, to?: string, paidOnly?: boolean, days?: number) =>
  request<RecipeSalesStatVO[]>('GET', '/bar/recipe/sales-stats', { from, to, paidOnly, days })

// ---------- 桌台增改（要后台管理）----------
/** 新增、修改一张桌台。minSpend 是默认低消（分），0 是没有；修改时区域、桌号、座位数、状态都要原样带上 */
export interface ShopTableBody {
  id?: number
  areaId: number
  no: string
  seats: number
  status?: number
  minSpend?: number
  perfThresholdFen?: number
  perfThresholdMkt?: boolean
  perfThresholdWaiter?: boolean
}
export interface ShopTableBatchBody {
  areaId: number
  prefix?: string
  suffix?: string
  start: number
  end?: number
  count?: number
  padWidth?: number
  excludeDigits?: string
  seats: number
  minSpend?: number
  perfThresholdFen?: number
  perfThresholdMkt?: boolean
  perfThresholdWaiter?: boolean
}
export const createShopArea = (body: { name: string; sort?: number }) => request<number>('POST', '/bar/area/create', body)
export const deleteShopArea = (id: number) => request<boolean>('DELETE', '/bar/area/delete', { id })
export const createShopTable = (body: ShopTableBody) => request<number>('POST', '/bar/table/create', body)
export const batchCreateShopTables = (body: ShopTableBatchBody) => request<number[]>('POST', '/bar/table/batch-create', body)
/** 取一款酒、一张桌现在的样子（整条回写之前先取最新的，免得把别人刚点的沽清、停用盖回去） */
export const getShopProduct = (id: number) => request<any>('GET', '/bar/product/get', { id })
export const getShopTable = (id: number) => request<any>('GET', '/bar/table/get', { id })
export const updateShopTable = (body: ShopTableBody) => request<boolean>('PUT', '/bar/table/update', body)
export const deleteShopTable = (id: number) => request<boolean>('DELETE', '/bar/table/delete', { id })
/**
 * 0.6.8 一张桌的微信小程序码（桌贴码海报用，要后台管理）。
 * mode 是 wxacode 时 base64 里是一张 PNG（不带 data: 前缀也可能带，画的时候两种都认）；
 * mode 是 none 时没有图，reason 里写为什么（后端还没配微信的密钥等），海报照旧画本机的体验码
 */
export interface TableQrImage { mode: 'wxacode' | 'none'; base64: string | null; reason: string | null }
export const getTableQrImage = (id: number) => request<TableQrImage>('GET', '/bar/table/qr-image', { id })

// ---------- 1.0.12 Part B2（新增#5b）：桌台级商品规则（可见限制 / 开台必点 / 桌台限点）----------
export interface TableMandatoryItem {
  productId: number
  byTable: boolean
  tableQty: number
  byGuest: boolean
  guestQty: number
}
export interface TableQtyLimitItem {
  productId: number
  maxQty: number
}
export interface TableRuleVO {
  tableId: number
  /** 0 不限 / 1 仅所选可见(白名单) / 2 隐藏所选(黑名单) */
  visibleMode: number
  visibleProductIds: number[]
  mandatoryItems: TableMandatoryItem[]
  qtyLimits: TableQtyLimitItem[]
}
export interface BatchSaveTableRulesBody {
  tableIds: number[]
  patchVisible?: boolean
  patchMandatory?: boolean
  patchLimits?: boolean
  visibleMode?: number
  visibleProductIds?: number[]
  mandatoryItems?: TableMandatoryItem[]
  qtyLimits?: TableQtyLimitItem[]
}
export const getTableRules = () => request<TableRuleVO[]>('GET', '/bar/table/rules')
export const batchSaveTableRules = (body: BatchSaveTableRulesBody) => request<number>('POST', '/bar/table/rules/batch-save', body)

// ---------- 提成规则保存（只有店主）----------
/**
 * 保存提成规则。比例是万分之几（500 = 5%），0 到 5000、50 的倍数；
 * waiterTiers / products / groupons 不传（undefined）时后端在锁内自动沿用上一版，传 [] 表示明确清空。
 */
export const saveShopPerfRule = (body: {
  rateBp: number
  topupRateBp?: number
  waiterTiers?: { minAmount: number; maxAmount: number | null; rateBp: number }[]
  products?: { productId: number; amount?: number | null; mode?: number; rateBp?: number | null }[]
  groupons?: { grouponId: number; amount: number }[]
  fromMonthStart?: boolean
}) => request<{ dropped: string[] }>('POST', '/bar/perf/rule-save', body)

/** 1.3.0 Slice 4（#4c）：批量设置/清除商品服务员单品固定提成（amount 为 null 或 0 表示清除，>0 写 mode=1 固定金额） */
export const batchSaveWaiterFixed = (items: { productId: number; amount: number | null }[]) =>
  request<number>('POST', '/bar/perf/waiter-fixed-batch', { items })

// ---------- 0.6.6 & 0.9.2 #3 会员充卡快捷档位（含附赠系统商品券） ----------
export interface MemberPresetCoupon {
  productId: number
  productName?: string
  quantity: number
  validDays?: number
}
/** 一档：充多少本金、送多少，单位：分；可附赠商品券 */
export interface MemberPreset {
  principal: number
  gift: number
  /** 0.6.7 短标（最多 6 个字，可空），如"最热卖" */
  tag?: string | null
  /** 0.9.2 #3 本档附赠系统商品券 */
  giftCoupons?: MemberPresetCoupon[]
}
export interface MemberCouponItem {
  id: number
  topupTxnId?: number | null
  phoneTail: string
  code: string
  productId: number
  productName: string
  quantity: number
  status: number
  expireDate?: string | null
  templateId?: number | null
  couponType?: number
  faceValue?: number
  validFrom?: string | number | null
  allowCashier?: boolean
  items?: { productId: number; productName?: string; quantity: number }[]
  groups?: { name: string; pickQty: number; items: { productId: number; productName?: string; quantity: number }[] }[]
}
/** 充值面板上的快捷档位。能经手现金的人可读；店里没存过时后端回默认四档 */
export const getMemberPresets = () => request<MemberPreset[]>('GET', '/bar/member/presets')
/** 保存快捷档位（只有店主）：整表替换，1 到 6 档，本金不重复 */
export const saveMemberPresets = (presets: MemberPreset[]) => request<boolean>('POST', '/bar/member/presets-save', { presets })
/** 0.9.2 #4 / 1.0.10-rc2 按手机号、cardId 或 topupTxnId 查询会员名下可用系统商品券/代金券 */
export const getMemberCoupons = (
  phoneOrOpts: string | { phone?: string; cardId?: number; topupTxnId?: number; code?: string; all?: boolean },
  all = false,
) => {
  if (typeof phoneOrOpts === 'object' && phoneOrOpts !== null) {
    const q: Record<string, any> = {}
    if (phoneOrOpts.phone) q.phone = phoneOrOpts.phone
    if (phoneOrOpts.cardId) q.cardId = phoneOrOpts.cardId
    if (phoneOrOpts.topupTxnId) q.topupTxnId = phoneOrOpts.topupTxnId
    if (phoneOrOpts.code) q.code = phoneOrOpts.code
    if (phoneOrOpts.all) q.all = true
    return request<MemberCouponItem[]>('GET', '/bar/member/coupons', q)
  }
  return request<MemberCouponItem[]>('GET', '/bar/member/coupons', all ? { phone: phoneOrOpts, all: true } : { phone: phoneOrOpts })
}

// ---------- 0.6.7 常用签单人白名单 ----------
export interface CreditSigner { id: number; name: string }
/** 常用签单人名单（能收钱的人都能读）。跟 orders.ts 的 getCreditSigners（以前签过单的人名）不是一回事 */
export const getSignerList = () => request<CreditSigner[]>('GET', '/bar/credit-signer/list')
/** 加一个常用签单人（要后台管理）：1 到 16 个字、不重名、最多 50 个。回新的编号 */
export const createSigner = (name: string) => request<number>('POST', '/bar/credit-signer/create', { name })
export const deleteSigner = (id: number) => request<boolean>('POST', '/bar/credit-signer/delete', { id })

// ---------- 0.6.7 开台例送 ----------
/** 开台自动送的那一样。areaIds 空 = 全店，非空 = 只这些区域 */
export interface OpenGift { enabled: boolean; productId: number | null; productName?: string | null; quantity: number; areaIds: number[] }
export const getOpenGift = () => request<OpenGift>('GET', '/bar/open-gift/get')
export const saveOpenGift = (body: { enabled: boolean; productId: number | null; quantity: number; areaIds: number[] }) => request<boolean>('POST', '/bar/open-gift/save', body)
