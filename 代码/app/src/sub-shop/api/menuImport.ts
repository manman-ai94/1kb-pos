// 1.6.0 Slice 4（#12）：商品三合一导入页接口封装（独立存放于 sub-shop 分包，0 主包体积增量）
import { API_BASE } from '@/utils/config'
import { ApiError, authHeader, refresh, request, tokenNow, unwrap } from '@/utils/request'
import { sessionGen } from '@/utils/session'

export interface StandardCatalogItem {
  code: string
  categoryCode: string
  categoryName: string
  name: string
  unitName: string
  priceFen: number
  costPriceFen?: number | null
  storagePolicy: number
  storageDays?: number | null
  stationId: number
  tags?: string | null
  existsInShop: boolean
}

export interface StandardCatalogCategory {
  code: string
  name: string
  sort: number
  items: StandardCatalogItem[]
}

export interface StandardCatalogResp {
  version: string
  source: string
  totalCount: number
  categories: StandardCatalogCategory[]
}

export interface StandardCatalogImportItemReq {
  code?: string
  categoryName?: string
  name?: string
  unitName?: string
  priceFen: number
  costPriceFen?: number | null
  storagePolicy?: number
  storageDays?: number | null
  stationId?: number
}

export interface StandardCatalogImportResp {
  createdCategories: number
  createdProducts: number
  skippedDuplicates: number
  createdNames: string[]
}

export interface ExcelPreviewRow {
  rowNo: number
  status: 'ERROR' | 'WARN' | 'SKIP' | 'VALID'
  errors: string[]
  warnings: string[]
  data: Record<string, any>
}

export interface ExcelPreviewResp {
  bizType: string
  totalRows: number
  validCount: number
  warnCount: number
  skipCount: number
  errorCount: number
  rows: ExcelPreviewRow[]
}

export interface ExcelCommitResp {
  bizType: string
  requestId: string
  importedCount: number
  skippedCount: number
  idempotentReplay: boolean
  detail?: string
}

export const getStandardCatalog = () =>
  request<StandardCatalogResp>('GET', '/bar/product/standard-catalog')

export const importStandardCatalog = (items: StandardCatalogImportItemReq[]) =>
  request<StandardCatalogImportResp>('POST', '/bar/product/standard-catalog/import', {
    items,
  })

export const commitMenuExcel = (body: {
  requestId: string
  confirmWarnings?: boolean
  rows: Array<Record<string, any>>
}) => request<ExcelCommitResp>('POST', '/bar/excel/menu/commit', body)

export const MENU_EXCEL_TEMPLATE_URL = API_BASE + '/bar/excel/menu/template'
export const MENU_EXCEL_PREVIEW_URL = API_BASE + '/bar/excel/menu/preview'

function uploadExcelMpOnce(filePath: string): Promise<any> {
  return new Promise((resolve, reject) => {
    uni.uploadFile({
      url: MENU_EXCEL_PREVIEW_URL,
      filePath,
      name: 'file',
      header: authHeader(),
      success: (res) => {
        try {
          resolve(typeof res.data === 'string' ? JSON.parse(res.data) : res.data)
        } catch {
          reject(new ApiError(-1, res.statusCode === 413 ? 'Excel 文件超过 5 MB 上限' : 'Excel 解析失败，请检查文件格式'))
        }
      },
      fail: () => reject(new ApiError(-1, '连不上服务器，请稍后重试')),
    })
  })
}

/** 小程序端上传 .xlsx 文件进行流式校验预览（含 401 自动换票重试） */
export async function previewMenuExcelByFilePath(filePath: string): Promise<ExcelPreviewResp> {
  const gen = sessionGen()
  const used = tokenNow()
  let json = await uploadExcelMpOnce(filePath)
  if (json?.code === 401 && ((gen === sessionGen() && !!tokenNow() && tokenNow() !== used) || (await refresh(gen)))) {
    json = await uploadExcelMpOnce(filePath)
  }
  return unwrap<ExcelPreviewResp>(json, '/bar/excel/menu/preview', gen)
}

/** H5 端上传 File 对象进行流式校验预览（含 401 自动换票重试与非 JSON 响应保护） */
export async function previewMenuExcelByBlob(file: File): Promise<ExcelPreviewResp> {
  // #ifdef H5
  const gen = sessionGen()
  const postOnce = async (): Promise<any> => {
    const fd = new FormData()
    fd.append('file', file)
    const resp = await fetch(MENU_EXCEL_PREVIEW_URL, {
      method: 'POST',
      headers: authHeader() as Record<string, string>,
      body: fd,
    })
    const ct = (resp.headers.get('content-type') || '').toLowerCase()
    if (!ct.includes('json')) {
      throw new ApiError(-1, resp.status === 413 ? 'Excel 文件超过 5 MB 上限' : ('Excel 上传失败（HTTP ' + resp.status + '）'))
    }
    return resp.json()
  }
  const used = tokenNow()
  let json = await postOnce()
  if (json?.code === 401 && ((gen === sessionGen() && !!tokenNow() && tokenNow() !== used) || (await refresh(gen)))) {
    json = await postOnce()
  }
  return unwrap<ExcelPreviewResp>(json, '/bar/excel/menu/preview', gen)
  // #endif
  // #ifndef H5
  void file
  throw new ApiError(-1, '请在小程序中使用微信文件选择上传')
  // #endif
}

/** H5 端鉴权下载标准 Excel 模板（含 401 自动换票重试 + JSON 报错识别 + ZIP PK 魔数校验） */
export async function downloadMenuExcelTemplateH5(): Promise<void> {
  // #ifdef H5
  const gen = sessionGen()
  const fetchOnce = async () => fetch(MENU_EXCEL_TEMPLATE_URL, {
    method: 'GET',
    headers: authHeader() as Record<string, string>,
  })
  const used = tokenNow()
  let resp = await fetchOnce()
  let ct = (resp.headers.get('content-type') || '').toLowerCase()
  if (ct.includes('json')) {
    const json = await resp.json().catch(() => null)
    if (json?.code === 401 && ((gen === sessionGen() && !!tokenNow() && tokenNow() !== used) || (await refresh(gen)))) {
      resp = await fetchOnce()
      ct = (resp.headers.get('content-type') || '').toLowerCase()
    } else {
      unwrap(json, '/bar/excel/menu/template', gen)
      throw new ApiError(-1, '模板下载失败')
    }
  }
  if (ct.includes('json')) {
    const json = await resp.json().catch(() => null)
    unwrap(json, '/bar/excel/menu/template', gen)
    throw new ApiError(-1, '模板下载失败')
  }
  if (!resp.ok) {
    throw new ApiError(-1, '模板下载失败（HTTP ' + resp.status + '）')
  }
  const buf = await resp.arrayBuffer()
  const bytes = new Uint8Array(buf)
  if (bytes.length < 4 || bytes[0] !== 0x50 || bytes[1] !== 0x4b) {
    try {
      const txt = new TextDecoder('utf-8').decode(bytes)
      const maybeJson = JSON.parse(txt)
      unwrap(maybeJson, '/bar/excel/menu/template', gen)
    } catch (e: any) {
      if (e instanceof ApiError) throw e
    }
    throw new ApiError(-1, '模板文件异常，请检查登录状态或权限后重试')
  }
  const blob = new Blob([buf], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = '1Kb-酒单SKU导入模板.xlsx'
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  setTimeout(() => URL.revokeObjectURL(url), 1000)
  // #endif
}

/** 小程序端鉴权下载并打开标准 Excel 模板（含 401 自动换票重试 + JSON 响应拦截 + openDocument 失败报错） */
export async function downloadMenuExcelTemplateMp(): Promise<void> {
  // #ifdef MP-WEIXIN
  const gen = sessionGen()
  const dlOnce = () => new Promise<{ statusCode: number; tempFilePath: string; contentType: string }>((resolve, reject) => {
    uni.downloadFile({
      url: MENU_EXCEL_TEMPLATE_URL,
      header: authHeader(),
      success: (res: any) => {
        const hdr = (res && res.header) || {}
        const ct = String(hdr['Content-Type'] || hdr['content-type'] || '').toLowerCase()
        resolve({ statusCode: Number(res.statusCode || 0), tempFilePath: String(res.tempFilePath || ''), contentType: ct })
      },
      fail: () => reject(new ApiError(-1, '模板下载失败，请检查网络')),
    })
  })
  const readJsonIfAny = (filePath: string, ct: string): any | null => {
    try {
      const fs = uni.getFileSystemManager()
      const raw: any = fs.readFileSync(filePath)
      const u8 = raw instanceof ArrayBuffer ? new Uint8Array(raw) : null
      const looksZip = !!(u8 && u8.length >= 4 && u8[0] === 0x50 && u8[1] === 0x4b)
      if (looksZip && !ct.includes('json')) return null
      const txt = String(fs.readFileSync(filePath, 'utf8') || '')
      if (txt.trim().startsWith('{')) return JSON.parse(txt)
      return looksZip ? null : { code: -1, msg: '模板文件异常，请检查权限后重试' }
    } catch (_) {
      return null
    }
  }
  const used = tokenNow()
  let r = await dlOnce()
  if (r.statusCode !== 200 || !r.tempFilePath) {
    throw new ApiError(-1, '模板下载失败（HTTP ' + r.statusCode + '）')
  }
  let maybeErr = readJsonIfAny(r.tempFilePath, r.contentType)
  if (maybeErr?.code === 401 && ((gen === sessionGen() && !!tokenNow() && tokenNow() !== used) || (await refresh(gen)))) {
    r = await dlOnce()
    if (r.statusCode !== 200 || !r.tempFilePath) {
      throw new ApiError(-1, '模板下载失败（HTTP ' + r.statusCode + '）')
    }
    maybeErr = readJsonIfAny(r.tempFilePath, r.contentType)
  }
  if (maybeErr) {
    unwrap(maybeErr, '/bar/excel/menu/template', gen)
    throw new ApiError(-1, '模板下载失败')
  }
  await new Promise<void>((resolve, reject) => {
    uni.openDocument({
      filePath: r.tempFilePath,
      fileType: 'xlsx',
      showMenu: true,
      success: () => resolve(),
      fail: () => reject(new ApiError(-1, '打开模板文件失败，请重试')),
    })
  })
  // #endif
}
