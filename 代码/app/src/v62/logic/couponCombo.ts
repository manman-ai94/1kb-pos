// 1.0.13 #5 #6 #9 #10 礼券合并、套餐明细解析、可选套餐换品组 & 第三方团购可选行共用逻辑
import { yuan } from '../live/shared'

export interface MergedCouponGroup {
  key: string
  couponType: number
  first: any
  coupons: any[]
  codes: string[]
  count: number
  maxPerTable: number
  comboSummary: string
  hasOptionalCombo: boolean
}

export interface CouponComboEntry {
  itemIndex: number
  productId: number
  productName: string
  quantity: number
  fixedSummary: string
  fixedUsedBySku: Record<number, number>
  swapGroups: any[]
}

export interface CouponSingleGroupOption {
  productId: number
  productName: string
  quantity: number
  soldOut: boolean
  remainQty: number | null
}

export interface CouponSingleGroup {
  groupIndex: number
  name: string
  pickQty: number
  items: CouponSingleGroupOption[]
}

export interface GrouponOptionalLine {
  lineIndex: number
  qty: number
  options: { productId: number; name: string; soldOut: boolean }[]
}

export function parseDateMs(raw: any): number {
  if (raw == null || raw === '') return NaN
  if (typeof raw === 'number') return raw
  if (Array.isArray(raw) && raw.length >= 3) {
    const y = Number(raw[0])
    const mo = Number(raw[1]) - 1
    const d = Number(raw[2])
    const h = Number(raw[3] || 0)
    const mi = Number(raw[4] || 0)
    const s = Number(raw[5] || 0)
    return new Date(y, mo, d, h, mi, s).getTime()
  }
  const str = String(raw).trim()
  if (!str) return NaN
  if (/^\d+$/.test(str)) return Number(str)
  if (/(Z|[+-]\d{2}:?\d{2})$/i.test(str)) return new Date(str).getTime()
  // iOS 小程序 JSC 兼容：YYYY/MM/DD HH:mm:ss 按本地时区解析
  const normalized = str.replace(/-/g, '/').replace('T', ' ').replace(/\.\d+$/, '')
  return new Date(normalized).getTime()
}

export function filterCashierCoupons(list: any[]): any[] {
  const nowMs = Date.now()
  return (list || []).filter((x: any) => {
    if (!x || Number(x.status) !== 0) return false
    if (x.allowCashier === false) return false
    if (x.validFrom != null && x.validFrom !== '') {
      const vf = parseDateMs(x.validFrom)
      if (Number.isFinite(vf) && vf > nowMs) return false
    }
    return true
  })
}

export function comboDetailOfOrderItem(it: any): string {
  if (!it) return ''
  const children = Array.isArray(it._setChildren)
    ? it._setChildren
    : (Array.isArray(it.setChildren) ? it.setChildren : [])
  if (children.length) {
    return children
      .filter((c: any) => c && c.name)
      .map((c: any) => {
        const sk = c.specText && c.specText !== '份' ? `(${c.specText})` : ''
        return `${c.name}${sk}×${c.qty || 1}`
      })
      .join(' · ')
  }
  const snap = String(it._comboSnapshot || '').trim()
  if (snap && snap.startsWith('[')) {
    try {
      const arr = JSON.parse(snap)
      if (Array.isArray(arr) && arr.length) {
        return arr
          .map((x: any) => {
            const nm = String(x.productName || x.name || '').trim()
            if (!nm) return ''
            const sk = x.skuName && x.skuName !== '份' ? `(${x.skuName})` : ''
            return `${nm}${sk}×${x.qty || x.quantity || 1}`
          })
          .filter(Boolean)
          .join(' · ')
      }
    } catch (e) {}
  }
  return ''
}

export function describeComboMenu(m: any): { fixedSummary: string; fullSummary: string; fixedUsedBySku: Record<number, number>; swapGroups: any[] } {
  const groups: any[] = m && Array.isArray(m._comboGroups) ? m._comboGroups : []
  const fixedParts: string[] = []
  const allParts: string[] = []
  const fixedUsedBySku: Record<number, number> = {}
  const swapGroups: any[] = []
  groups.forEach((g: any) => {
    const gType = Number(g.groupType)
    if (gType === 1) {
      ;(g.items || []).forEach((it: any) => {
        const sid = Number(it.skuId || 0)
        if (sid > 0) fixedUsedBySku[sid] = (fixedUsedBySku[sid] || 0) + Math.max(1, Number(it.qty || 1))
        const nm = String(it.productName || '').trim()
        if (!nm) return
        const sk = it.skuName && it.skuName !== '份' ? `(${it.skuName})` : ''
        const seg = `${nm}${sk}×${it.qty || 1}`
        fixedParts.push(seg)
        allParts.push(seg)
      })
    } else if (gType === 2) {
      swapGroups.push(g)
      const pickQty = Math.max(1, Number(g.pickQty) || 1)
      const gName = String(g.name || '可选').trim()
      const opts = (g.items || []).map((it: any) => String(it.productName || '').trim()).filter(Boolean)
      const optPreview = opts.length > 3 ? opts.slice(0, 3).join('/') + '等' : opts.join('/')
      allParts.push(`${gName}任选${pickQty}份${optPreview ? '(' + optPreview + ')' : ''}`)
    } else if (gType === 3) {
      swapGroups.push(g)
      const pickQty = Math.max(1, Number(g.pickQty) || 1)
      const gName = String(g.name || '单选').trim()
      const opts = (g.items || []).map((it: any) => `${String(it.productName || '').trim()}×${it.qty || 1}`).filter(Boolean)
      const optPreview = opts.length > 3 ? opts.slice(0, 3).join('/') + '等' : opts.join('/')
      allParts.push(`${gName}任选${pickQty}种${optPreview ? '(' + optPreview + ')' : ''}`)
    }
  })
  return {
    fixedSummary: fixedParts.join(' · '),
    fullSummary: allParts.join(' · '),
    fixedUsedBySku,
    swapGroups,
  }
}

export function describeCouponCombo(cp: any, menu: any[]): {
  summary: string
  hasOptionalCombo: boolean
  comboEntries: CouponComboEntry[]
  couponGroups: CouponSingleGroup[]
} {
  if (!cp || Number(cp.couponType || 1) === 2) {
    return { summary: '', hasOptionalCombo: false, comboEntries: [], couponGroups: [] }
  }
  const menuList = Array.isArray(menu) ? menu : []
  const byPid: Record<number, any> = {}
  menuList.forEach((m: any) => {
    if (m && m._id) byPid[Number(m._id)] = m
  })
  const rawItems: any[] = Array.isArray(cp.items) && cp.items.length
    ? cp.items
    : (cp.productId ? [{ productId: cp.productId, productName: cp.productName, quantity: 1 }] : [])
  const rawGroups: any[] = Array.isArray(cp.groups) ? cp.groups : []
  const parts: string[] = []
  const comboEntries: CouponComboEntry[] = []
  const couponGroups: CouponSingleGroup[] = []
  rawItems.forEach((it: any, idx: number) => {
    const pid = Number(it.productId || 0)
    const qty = Math.max(1, Number(it.quantity || it.qty || 1))
    const m = pid > 0 ? byPid[pid] : null
    const name = String((m && m.name) || it.productName || '').trim()
    if (m && m.isCombo && Array.isArray(m._comboGroups) && m._comboGroups.length) {
      const info = describeComboMenu(m)
      if (info.fullSummary) {
        parts.push(rawItems.length > 1 || rawGroups.length > 0 ? `${name}×${qty}（${info.fullSummary}）` : info.fullSummary)
      }
      if (info.swapGroups.length > 0) {
        comboEntries.push({
          itemIndex: idx,
          productId: pid,
          productName: name || '可选套餐',
          quantity: qty,
          fixedSummary: info.fixedSummary,
          fixedUsedBySku: info.fixedUsedBySku,
          swapGroups: info.swapGroups,
        })
      }
    } else if ((rawItems.length > 1 || rawGroups.length > 0) && name) {
      parts.push(`${name}×${qty}`)
    }
  })
  rawGroups.forEach((g: any, gIdx: number) => {
    const gName = String((g && g.name) || `单品组${gIdx + 1}`).trim()
    const pickQty = Math.max(1, Number((g && g.pickQty) || 1))
    const gItems: CouponSingleGroupOption[] = (Array.isArray(g && g.items) ? g.items : [])
      .filter((x: any) => x && Number(x.productId) > 0)
      .map((x: any) => {
        const pid = Number(x.productId)
        const m = byPid[pid]
        return {
          productId: pid,
          productName: String((m && m.name) || x.productName || ('商品#' + pid)).trim(),
          quantity: Math.max(1, Number(x.quantity || x.qty || 1)),
          soldOut: !!(m && m.soldOut),
          remainQty: m && m.remainQty != null ? Number(m.remainQty) : null,
        }
      })
    if (!gItems.length) return
    couponGroups.push({ groupIndex: gIdx, name: gName, pickQty, items: gItems })
    const preview = gItems.length > 3
      ? gItems.slice(0, 3).map((x) => `${x.productName}×${x.quantity}`).join('/') + '等'
      : gItems.map((x) => `${x.productName}×${x.quantity}`).join('/')
    parts.push(`${gName}任选${pickQty}种(${preview})`)
  })
  return {
    summary: parts.join('；'),
    hasOptionalCombo: comboEntries.length > 0 || couponGroups.length > 0,
    comboEntries,
    couponGroups,
  }
}

export function mergeCoupons(list: any[], menu: any[]): MergedCouponGroup[] {
  const map: Record<string, MergedCouponGroup> = {}
  const keys: string[] = []
  ;(list || []).forEach((x: any) => {
    if (!x) return
    const itemsKey = Array.isArray(x.items) && x.items.length
      ? x.items.map((it: any) => `${Number(it.productId || 0)}:${Number(it.quantity || 1)}`).join(',')
      : String(x.productId || '')
    const groupsKey = Array.isArray(x.groups) && x.groups.length
      ? x.groups.map((g: any) => `${String(g.name || '')}:${Number(g.pickQty || 1)}[${(g.items || []).map((it: any) => `${Number(it.productId || 0)}:${Number(it.quantity || 1)}`).join(',')}]`).join(';')
      : ''
    const k = `${Number(x.couponType || 1)}|${Number(x.templateId || 0)}|${String(x.productName || '')}|${Number(x.faceValue || 0)}|${Number(x.thresholdMode || 0)}|${Number(x.thresholdAmount || 0)}|${itemsKey}|${groupsKey}`
    if (!map[k]) {
      const info = describeCouponCombo(x, menu)
      map[k] = {
        key: k,
        couponType: Number(x.couponType || 1),
        first: x,
        coupons: [],
        codes: [],
        count: 0,
        maxPerTable: Number(x.maxPerTable || 0),
        comboSummary: info.summary,
        hasOptionalCombo: info.hasOptionalCombo,
      }
      keys.push(k)
    }
    map[k].coupons.push(x)
    if (x.code) map[k].codes.push(String(x.code))
    map[k].count += 1
  })
  return keys.map((k) => map[k])
}

export function initSwapPickState(entries: CouponComboEntry[]): Record<string, Record<number, number>> {
  const out: Record<string, Record<number, number>> = {}
  entries.forEach((entry) => {
    entry.swapGroups.forEach((g: any) => {
      const gk = `${entry.itemIndex}_${Number(g.id)}`
      const pickQty = Math.max(1, Number(g.pickQty) || 1)
      const items: any[] = Array.isArray(g.items) ? g.items : []
      const gMap: Record<number, number> = {}
      if (Number(g.groupType) === 3) {
        // 1.0.14 单选组：默认项若售罄严禁静默替客人换品，仅预选在售默认项，让操作人显式点选替代品
        items.forEach((it: any) => {
          const q = Math.max(1, Number(it.qty || 1))
          if (it.isDefault && !it.soldOut && (it.remainQty == null || Number(it.remainQty) >= q)) {
            gMap[Number(it.skuId)] = q
          }
        })
        out[gk] = gMap
        return
      }
      const defItems = items.filter((it: any) => Number(it.qty) > 0)
      const defOk = defItems.length > 0
        && defItems.every((it: any) => !it.soldOut && (it.remainQty == null || Number(it.remainQty) >= Number(it.qty)))
        && defItems.reduce((s: number, it: any) => s + Number(it.qty || 0), 0) === pickQty
      if (defOk) {
        defItems.forEach((it: any) => { gMap[Number(it.skuId)] = Number(it.qty) })
      } else {
        let left = pickQty
        for (const it of items) {
          if (left <= 0 || it.soldOut) continue
          const cap = it.remainQty != null ? Math.max(0, Number(it.remainQty)) : left
          const take = Math.min(left, cap)
          if (take > 0) {
            gMap[Number(it.skuId)] = take
            left -= take
          }
        }
      }
      out[gk] = gMap
    })
  })
  return out
}

export function validateAndBuildItemPicks(
  entries: CouponComboEntry[],
  pickedMap: Record<string, Record<number, number>>,
  couponQty = 1,
): { error: string; itemPicks: { itemIndex: number; productId: number; comboPicks: { groupId: number; items: { skuId: number; qty: number }[] }[] }[] } {
  const mult = Math.max(1, Math.floor(Number(couponQty) || 1))
  const itemPicks: { itemIndex: number; productId: number; comboPicks: { groupId: number; items: { skuId: number; qty: number }[] }[] }[] = []
  // 1.0.13-rc2 P2-4 + 1.0.14：跨组共享同一限量子杯时累计总需量，防单组放行但跨组超卖
  const usedBySku: Record<number, number> = {}
  for (const entry of entries) {
    const comboPicks: { groupId: number; items: { skuId: number; qty: number }[] }[] = []
    const entryMult = mult * Math.max(1, Number(entry.quantity) || 1)
    for (const g of entry.swapGroups) {
      const gk = `${entry.itemIndex}_${Number(g.id)}`
      const pickQty = Math.max(1, Number(g.pickQty) || 1)
      const isPick = Number(g.groupType) === 3
      const gm = pickedMap[gk] || {}
      const bySku: Record<number, any> = {}
      ;(g.items || []).forEach((it: any) => { if (it && it.skuId) bySku[Number(it.skuId)] = it })
      const chosen: { skuId: number; qty: number }[] = []
      let sum = 0
      for (const sidStr of Object.keys(gm)) {
        const sid = Number(sidStr)
        const rawQ = Math.max(0, Math.floor(Number(gm[sid] || 0)))
        if (rawQ > 0) {
          const it = bySku[sid]
          if (it && it.soldOut) {
            return { error: `「${it.productName || '该商品'}」已沽清，请换选其他项`, itemPicks: [] }
          }
          const q = isPick ? Math.max(1, Number((it && it.qty) || rawQ)) : rawQ
          const needTotal = (usedBySku[sid] || 0) + q * entryMult
          // 1.0.14-rc2 L3 P2-2：it.remainQty 仅预扣了 1 套固定组占用，多套/多券时补计 (entryMult - 1) 套固定项增量
          const extraFixed = Math.max(0, entryMult - 1) * Number((entry.fixedUsedBySku && entry.fixedUsedBySku[sid]) || 0)
          if (it && it.remainQty != null && (needTotal + extraFixed) > Number(it.remainQty)) {
            return { error: `「${it.productName || '该商品'}」今日余量不足（可选余量 ${it.remainQty} 份，本次多套共需 ${needTotal + extraFixed} 份）`, itemPicks: [] }
          }
          usedBySku[sid] = needTotal
          chosen.push({ skuId: sid, qty: q })
          sum += q
        }
      }
      if (isPick) {
        if (chosen.length < pickQty) {
          return { error: `「${entry.productName}」的「${g.name || '单选组'}」还差 ${pickQty - chosen.length} 种`, itemPicks: [] }
        }
        if (chosen.length > pickQty) {
          return { error: `「${entry.productName}」的「${g.name || '单选组'}」多选了 ${chosen.length - pickQty} 种`, itemPicks: [] }
        }
      } else {
        if (sum < pickQty) {
          return { error: `「${entry.productName}」的「${g.name || '换品组'}」还差 ${pickQty - sum} 份`, itemPicks: [] }
        }
        if (sum > pickQty) {
          return { error: `「${entry.productName}」的「${g.name || '换品组'}」多选了 ${sum - pickQty} 份`, itemPicks: [] }
        }
      }
      comboPicks.push({ groupId: Number(g.id), items: chosen })
    }
    itemPicks.push({ itemIndex: entry.itemIndex, productId: entry.productId, comboPicks })
  }
  return { error: '', itemPicks }
}

export function initGroupPickState(groups: CouponSingleGroup[]): Record<number, number[]> {
  const out: Record<number, number[]> = {}
  ;(groups || []).forEach((g) => {
    const picked: number[] = []
    for (const it of (g.items || [])) {
      if (picked.length >= g.pickQty) break
      if (it.soldOut) continue
      if (it.remainQty != null && it.remainQty < it.quantity) continue
      picked.push(it.productId)
    }
    out[g.groupIndex] = picked
  })
  return out
}

export function validateAndBuildGroupPicks(
  groups: CouponSingleGroup[],
  pickedMap: Record<number, number[]>,
  couponQty = 1,
): { error: string; groupPicks: { groupIndex: number; productIds: number[] }[] } {
  const mult = Math.max(1, Math.floor(Number(couponQty) || 1))
  const groupPicks: { groupIndex: number; productIds: number[] }[] = []
  const usedByPid: Record<number, number> = {}
  for (const g of (groups || [])) {
    const rawIds = Array.isArray(pickedMap[g.groupIndex]) ? pickedMap[g.groupIndex] : []
    const uniqIds = Array.from(new Set(rawIds.map((x) => Number(x)).filter((n) => n > 0)))
    if (uniqIds.length < g.pickQty) {
      return { error: `「${g.name}」还需再选 ${g.pickQty - uniqIds.length} 种商品`, groupPicks: [] }
    }
    if (uniqIds.length > g.pickQty) {
      return { error: `「${g.name}」最多选 ${g.pickQty} 种商品`, groupPicks: [] }
    }
    const byPid: Record<number, CouponSingleGroupOption> = {}
    g.items.forEach((it) => { byPid[it.productId] = it })
    for (const pid of uniqIds) {
      const it = byPid[pid]
      if (!it) return { error: `「${g.name}」包含无效选项，请重选`, groupPicks: [] }
      if (it.soldOut) return { error: `「${it.productName}」已沽清，请换选其他商品`, groupPicks: [] }
      const needTotal = (usedByPid[pid] || 0) + it.quantity * mult
      if (it.remainQty != null && needTotal > it.remainQty) {
        return { error: `「${it.productName}」今日余量不足（余 ${it.remainQty} 份，共需 ${needTotal} 份）`, groupPicks: [] }
      }
      usedByPid[pid] = needTotal
    }
    groupPicks.push({ groupIndex: g.groupIndex, productIds: uniqIds })
  }
  return { error: '', groupPicks }
}

export function describeGrouponSet(m: any, menu: any[]): {
  summary: string
  hasOptionalLine: boolean
  optionalLines: GrouponOptionalLine[]
} {
  if (!m || !Array.isArray(m._contents) || !m._contents.length) {
    return { summary: (m && m.desc) || '', hasOptionalLine: false, optionalLines: [] }
  }
  const byPid: Record<number, any> = {}
  ;(menu || []).forEach((x: any) => { if (x && x._id) byPid[Number(x._id)] = x })
  const parts: string[] = []
  const optionalLines: GrouponOptionalLine[] = []
  m._contents.forEach((line: any, idx: number) => {
    const pids: number[] = Array.isArray(line.productIds) ? line.productIds.map((x: any) => Number(x)).filter((n: number) => n > 0) : []
    const names: string[] = Array.isArray(line.names) ? line.names : []
    const qty = Math.max(1, Number(line.qty || line.quantity || 1))
    const opts = pids.map((pid, oi) => {
      const hit = byPid[pid]
      return {
        productId: pid,
        name: String((hit && hit.name) || names[oi] || ('商品#' + pid)),
        soldOut: !!(hit && hit.soldOut),
      }
    })
    if (opts.length > 1) {
      parts.push(`任选1款(${opts.map((o) => o.name).join('/')})×${qty}`)
      optionalLines.push({ lineIndex: idx, qty, options: opts })
    } else if (opts.length === 1) {
      parts.push(`${opts[0].name}×${qty}`)
    }
  })
  return {
    summary: parts.join(' · ') || String(m.desc || ''),
    hasOptionalLine: optionalLines.length > 0,
    optionalLines,
  }
}

export function voucherOverflowAmount(faceFen: number, qty: number, tableUnpaidYuan: number): number {
  const totalFace = yuan(Math.max(0, Number(faceFen) || 0) * Math.max(1, qty))
  const due = Math.max(0, Number(tableUnpaidYuan) || 0)
  if (due <= 0) return totalFace
  return totalFace > due + 0.001 ? Math.round((totalFace - due) * 100) / 100 : 0
}
