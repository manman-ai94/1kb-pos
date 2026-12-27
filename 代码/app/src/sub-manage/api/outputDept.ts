// 1.3.0 Slice 2：出品部门管理 API（独立分包 sub-manage，0 占主包）
import { request } from '@/utils/request'

export interface OutputDeptRow {
  id: number
  name: string
  sort: number
  status: number
  productCount: number
  productIds: number[]
}

export interface OutputDeptProductRow {
  id: number
  categoryId: number
  name: string
  status: number
  outputDeptId?: number | null
  outputDeptName?: string | null
}

export const getOutputDeptList = () => request<OutputDeptRow[]>('GET', '/bar/output-dept/list')

export const createOutputDept = (body: { name: string; sort?: number; status?: number }) =>
  request<number>('POST', '/bar/output-dept/create', body)

export const updateOutputDept = (body: { id: number; name: string; sort?: number; status?: number }) =>
  request<boolean>('POST', '/bar/output-dept/update', body)

export const deleteOutputDept = (id: number) =>
  request<boolean>('POST', '/bar/output-dept/delete', { id })

export const bindOutputDeptProducts = (id: number, productIds: number[], replace = true) =>
  request<number>('POST', '/bar/output-dept/bind-products', { id, productIds, replace })

export const unbindOutputDeptProducts = (productIds: number[], id?: number) =>
  request<number>('POST', '/bar/output-dept/unbind-products', { id, productIds })

export const getOutputDeptCategories = () =>
  request<{ id: number; name: string }[]>('GET', '/bar/category/list')

export interface OutputDeptProductPageRes {
  list: OutputDeptProductRow[]
  total: number
  truncated: boolean
}

export const getOutputDeptProducts = async (): Promise<OutputDeptProductPageRes> => {
  const PAGE = 100
  const MAX_PAGES = 20
  const seen = new Set<number>()
  const all: OutputDeptProductRow[] = []
  let total = 0
  for (let pageNo = 1; pageNo <= MAX_PAGES; pageNo++) {
    const res = await request<{ list: OutputDeptProductRow[]; total: number }>(
      'GET',
      '/bar/product/page',
      { pageNo, pageSize: PAGE },
    )
    const list = (res && res.list) || []
    total = Number((res && res.total) || 0)
    for (const p of list) {
      if (seen.has(p.id)) continue
      seen.add(p.id)
      all.push(p)
    }
    if (list.length < PAGE || pageNo * PAGE >= total) break
  }
  return { list: all, total: Math.max(total, all.length), truncated: total > all.length }
}
