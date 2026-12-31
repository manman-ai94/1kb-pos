import { request } from '@/utils/request'

export interface SkuUnitOpt {
  skuId?: number
  name: string
  unitRatio: number
  isDefault: boolean
}

export interface StockItemRow {
  productId: number
  productName: string
  categoryId: number
  categoryName: string
  unitName: string
  qty: number
  stockWarnQty?: number | null
  avgCostFen: number
  costPriceFen: number
  supplierId?: number | null
  supplierName?: string | null
  recycleCommFen: number
  negative: boolean
  warning: boolean
  status: number
  units: SkuUnitOpt[]
}

export interface StockOverviewVO {
  warehouseId: number
  totalSkuCount: number
  negativeCount: number
  warningCount: number
  totalValueFen: number
  pendingCheckCount: number
  pendingDocCount: number
  canApproveStock: boolean
  canSeeCost?: boolean
  canEditCost?: boolean
  items: StockItemRow[]
}

export interface StockLedgerRow {
  id: number
  productId: number
  productName: string
  beforeQty: number
  deltaQty: number
  afterQty: number
  docId: number
  docNo: string
  docType: string
  docTypeLabel: string
  remark?: string
  operatorName: string
  operatedAt: string | number
  docTime?: string | number | null
}

export interface StockDocItemRow {
  id: number
  docId: number
  productId: number
  productName: string
  skuId?: number | null
  unitName: string
  unitRatio: number
  qty: number
  baseQty: number
  bookQty?: number | null
  diffQty?: number | null
  unitPriceFen: number
  totalPriceFen: number
}

export interface StockDocRow {
  id: number
  docNo: string
  docType: string
  docTypeLabel: string
  direction: number
  warehouseId: number
  supplierId?: number | null
  supplierName?: string | null
  shiftId?: number | null
  bizDate?: string | null
  status: number
  systemAuto?: boolean
  totalAmountFen: number
  remark?: string | null
  createdByName: string
  auditedByName?: string | null
  auditedAt?: string | number | null
  docTime?: string | number | null
  createTime?: string | number | null
  items: StockDocItemRow[]
}

export interface SupplierRow {
  id: number
  name: string
  contact?: string | null
  phone?: string | null
  remark?: string | null
}

export interface CheckVarianceRow {
  docId: number
  docNo: string
  bizDate: string
  productId: number
  productName: string
  categoryId?: number | null
  categoryName?: string | null
  unitName: string
  bookQty: number
  actualQty: number
  diffQty: number
  unitCostFen: number
  costDiffFen: number
}

export interface CheckVarianceReport {
  totalGainQty: number
  totalLossQty: number
  netCostDiffFen: number
  rows: CheckVarianceRow[]
}

export interface RecycleItemRow {
  id: number
  recycleId: number
  productId: number
  productName: string
  qty: number
  commUnitFen: number
  commTotalFen: number
  inDocId?: number | null
}

export interface RecycleLogRow {
  id: number
  action: string
  operatorName: string
  note?: string
  operatedAt: string
}

export interface RecycleRow {
  id: number
  tableId?: number | null
  tableNo?: string | null
  staffId: number
  staffName: string
  status: number
  totalCommFen: number
  remark?: string | null
  auditedByName?: string | null
  auditedAt?: string | null
  createTime?: string | null
  allStocked: boolean
  anyStocked: boolean
  items: RecycleItemRow[]
  logs: RecycleLogRow[]
}

export interface RecycleListVO {
  canApproveRecycle: boolean
  canStockIn: boolean
  canViewScope: boolean
  myApprovedCommFen: number
  myPendingCommFen: number
  myProductComms: { productId: number; productName: string; qty: number; commFen: number }[]
  list: RecycleRow[]
}

export const getStockOverview = (params?: { categoryId?: number; keyword?: string; onlyNegative?: boolean; onlyWarn?: boolean }) =>
  request<StockOverviewVO>('GET', '/bar/stock/overview', {
    categoryId: params && params.categoryId ? params.categoryId : undefined,
    keyword: params && params.keyword ? params.keyword : undefined,
    onlyNegative: params && params.onlyNegative ? true : undefined,
    onlyWarn: params && params.onlyWarn ? true : undefined,
  })

export const getStockLedger = (
  productId: number,
  opts?: { docType?: string; fromDate?: string; toDate?: string; pageNo?: number; pageSize?: number },
) =>
  request<{ list: StockLedgerRow[]; total: number }>('GET', '/bar/stock/ledger', {
    productId,
    docType: opts && opts.docType ? opts.docType : undefined,
    fromDate: opts && opts.fromDate ? opts.fromDate : undefined,
    toDate: opts && opts.toDate ? opts.toDate : undefined,
    pageNo: (opts && opts.pageNo) || 1,
    pageSize: (opts && opts.pageSize) || 40,
  })

export const batchUpdateProductCosts = (items: { productId: number; costPriceFen: number }[]) =>
  request<number>('POST', '/bar/product/batch-cost', { items })

export const restockFromWarn = (requestId?: string) =>
  request<{ id: number; docNo: string; status: number }>('POST', '/bar/stock/restock-from-warn', { requestId })

export const getSuppliers = () => request<SupplierRow[]>('GET', '/bar/stock/suppliers')
export const saveSupplier = (body: { id?: number; name: string; contact?: string; phone?: string; remark?: string }) =>
  request<number>('POST', '/bar/stock/supplier/save', body)
export const deleteSupplier = (id: number) => request<boolean>('POST', '/bar/stock/supplier/delete', { id })

export const pageStockDocs = (params: { docType?: string; direction?: number; status?: number; pageNo?: number; pageSize?: number }) =>
  request<{ list: StockDocRow[]; total: number }>('GET', '/bar/stock/doc/page', {
    docType: params.docType || undefined,
    direction: params.direction != null ? params.direction : undefined,
    status: params.status != null ? params.status : undefined,
    pageNo: params.pageNo || 1,
    pageSize: params.pageSize || 20,
  })

export const createStockDoc = (body: {
  docType: string
  supplierId?: number | null
  docTime?: string
  remark?: string
  requestId?: string
  approveImmediately?: boolean
  items: { productId: number; skuId?: number | null; qty: number; unitPriceFen?: number; totalPriceFen?: number }[]
}) => request<{ id: number; docNo: string; status: number }>('POST', '/bar/stock/doc/create', body)

/** 1.1.3 #9：修改待审核手工出入库单据明细、数量、单价、供应商、单据时间、备注 */
export const updateStockDoc = (body: {
  id: number
  docType?: string
  supplierId?: number | null
  clearSupplier?: boolean
  docTime?: string
  remark?: string
  approveImmediately?: boolean
  items: { productId: number; skuId?: number | null; qty: number; unitPriceFen?: number; totalPriceFen?: number }[]
}) => request<{ id: number; docNo: string; status: number }>('POST', '/bar/stock/doc/update', body)

export const approveStockDoc = (id: number) => request<boolean>('POST', '/bar/stock/doc/approve', { id })
export const unapproveStockDoc = (id: number) => request<boolean>('POST', '/bar/stock/doc/unapprove', { id })
export const cancelStockDoc = (id: number) => request<boolean>('POST', '/bar/stock/doc/cancel', { id })

export const getCheckVariance = (params?: {
  docId?: number
  fromDate?: string
  toDate?: string
  varianceType?: 'all' | 'loss' | 'gain'
  categoryId?: number
}) =>
  request<CheckVarianceReport>('GET', '/bar/stock/check/variance', {
    docId: params && params.docId ? params.docId : undefined,
    fromDate: params && params.fromDate ? params.fromDate : undefined,
    toDate: params && params.toDate ? params.toDate : undefined,
    varianceType: params && params.varianceType && params.varianceType !== 'all' ? params.varianceType : undefined,
    categoryId: params && params.categoryId ? params.categoryId : undefined,
  })

export interface RecycleProductOpt {
  productId: number
  productName: string
  unitName: string
  recycleCommFen: number
  categoryId?: number | null
  categoryName?: string
  categorySort?: number
}

export const getRecycleProducts = () => request<RecycleProductOpt[]>('GET', '/bar/wine-recycle/products')

export const getRecycleList = (params?: { status?: number; onlyMine?: boolean }) =>
  request<RecycleListVO>('GET', '/bar/wine-recycle/list', {
    status: params && params.status != null ? params.status : undefined,
    onlyMine: params && params.onlyMine ? true : undefined,
  })

export const submitRecycle = (body: {
  tableId?: number | null
  tableNo?: string | null
  remark?: string
  requestId?: string
  items: { productId: number; qty: number }[]
}) => request<{ id: number; status: number; totalCommFen: number }>('POST', '/bar/wine-recycle/submit', body)

export const approveRecycle = (id: number) => request<boolean>('POST', '/bar/wine-recycle/approve', { id })
export const unapproveRecycle = (id: number) => request<boolean>('POST', '/bar/wine-recycle/unapprove', { id })
export const cancelRecycle = (id: number) => request<boolean>('POST', '/bar/wine-recycle/cancel', { id })
export const stockInRecycleManual = (recycleItemIds: number[], requestId?: string) =>
  request<{ id: number; docNo: string; status: number }>('POST', '/bar/wine-recycle/stock-in', { recycleItemIds, requestId })

export const getSimpleCategories = () => request<{ id: number; name: string }[]>('GET', '/bar/category/list')
export const getSimpleTables = () => request<{ id: number; no: string }[]>('GET', '/bar/table/list')
