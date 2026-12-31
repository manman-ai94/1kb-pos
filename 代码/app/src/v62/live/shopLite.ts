// 【v62 真数据层 · 管店轻量公共核心】仅保留主包（WorkbenchView / MemberSheet / CreditSignerModal / ShopSoldoutView / ShopSignerSheet）所需的权限判定、共享 state.shop 容器与轻量读写；重型管店 CRUD 已全部迁入 sub-shop/shopLive.ts，彻底解除主包 40 KB 静态绑定。
import * as Api from '@/api/bar'
import { me } from '@/utils/session'
import { state, showToast } from '../core'
import { fail, live, whoNow, yuan } from './shared'
import { refreshMenu } from './tables'

// ---------- 权限与模块开关 ----------
/** 1.4.0 #18/#19 (Helium P0-5)：高危 OWNER-only 模块，绝不可通过工作台白名单向非店主放行 */
export const OWNER_ONLY_WB_MODULES = ['pay_way', 'comm_rule', 'param_set'] as const
/** 当前登录非店主账号是否显式配置了工作台模块白名单 */
export const shopWbAllow = (): string[] | null =>
  live.on && !me.owner && !me.readOnly && me.perms && me.perms.extPerms && Array.isArray(me.perms.extPerms.workbenchModules)
    ? me.perms.extPerms.workbenchModules
    : null
/** 能不能进门店管理：店主或有"后台管理"的人（平台进店只读的不给） */
export const shopCan = () => live.on && !me.readOnly && (!!me.owner || !!me.perms.canAdmin)
/** 1.4.0 #18：按工作台模块白名单精确判定门店后台子模块访问权（显式白名单按命中放行，排除 OWNER-only；未配白名单回退 canAdmin） */
export const shopCanModule = (...ids: string[]): boolean => {
  if (!live.on || me.readOnly) return false
  if (me.owner) return true
  const wb = shopWbAllow()
  if (wb !== null) {
    return ids.some((id) => !OWNER_ONLY_WB_MODULES.includes(id as any) && wb.includes(id))
  }
  return !!me.perms.canAdmin
}
/** 能不能管限时折扣活动：与后端 BarPromoController.requirePromoModule 对齐 */
export const shopCanPromo = () => {
  if (!live.on || me.readOnly) return false
  if (me.owner) return true
  const wb = shopWbAllow()
  if (wb !== null) return wb.includes('discount')
  return !!me.perms.canPromo
}
/** 是不是店主：提成规则、充卡档位只有店主能改 */
export const shopIsOwner = () => live.on && !me.readOnly && !!me.owner
/** 能不能看营业数据（用于控制做法加价统计等敏感汇总入口） */
export const shopCanSeeSales = () => {
  if (!live.on) return false
  if (me.owner || me.readOnly) return true
  const wb = shopWbAllow()
  if (wb !== null) return wb.includes('rpt_goods') || wb.includes('rpt_sales') || wb.includes('rpt_output') || wb.includes('recipe')
  return !!me.perms.canSeeSales
}
const STOCK_READ_WB = ['stock', 'stock_in', 'stock_out', 'stock_check']
const STOCK_EDIT_WB = ['stock', 'stock_in']
/** 1.1.2 #11/#12d & 1.4.0 #18 (Helium P2-NEW-1)：能不能查看商品成本进价（与 BarStockService.canSeeStockCost 严格对齐，遵守显式白名单） */
export const shopCanSeeCost = () => {
  if (!live.on) return false
  if (me.owner || me.readOnly) return true
  const wb = shopWbAllow()
  if (wb !== null) {
    const hitStock = STOCK_READ_WB.some((id) => wb.includes(id))
    return hitStock && (!!me.perms.canAdmin || !!me.perms.canSeeBooks || !!(me.perms.extPerms && me.perms.extPerms.approveStock))
  }
  return !!me.perms.canAdmin || !!me.perms.canSeeBooks || !!(me.perms.extPerms && me.perms.extPerms.approveStock)
}
/** 1.1.2 Helium P1-1 & 1.4.0 #18 (Helium P2-NEW-1)：能不能编辑商品成本进价（严格排除 canSeeBooks 与平台只读，遵守显式白名单） */
export const shopCanEditCost = () => {
  if (!live.on || me.readOnly) return false
  if (me.owner) return true
  const wb = shopWbAllow()
  if (wb !== null) {
    const hitEdit = STOCK_EDIT_WB.some((id) => wb.includes(id))
    const hitAny = STOCK_READ_WB.some((id) => wb.includes(id))
    return (hitAny && !!(me.perms.extPerms && me.perms.extPerms.approveStock)) || (hitEdit && !!me.perms.canAdmin)
  }
  return !!me.perms.canAdmin || !!(me.perms.extPerms && me.perms.extPerms.approveStock)
}
/** 这家店开没开通业绩提成、会员储值 */
export const shopPerfOn = () => me.modules.includes('perf')
export const shopMemberOn = () => me.modules.includes('member')
/** 充卡档位能不能读：要开通会员，并且这个人能经手现金（后端的口径） */
export const shopPresetReadable = () => shopMemberOn() && (me.perms as any).canCash !== false

/** state.shop：主包与 sub-shop 分包共享的同一份响应式数据容器。换了账号整个重来 */
export function box() {
  if (!(state as any).shop || (state as any).shop.who !== whoNow()) {
    (state as any).shop = { who: whoNow(), staffs: [], positions: [], cats: [], products: [], recipes: [], areas: [], tables: [], rule: null, presets: [], plans: [], couponTemplates: [], members: [], memberLevels: [], promos: [], signers: [], openGift: null, staffReady: false, menuReady: false, recipesReady: false, tablesReady: false, rulesReady: false, membersReady: false, promosReady: false }
  }
  return (state as any).shop
}
/** 比例怎么写：800 → 8，850 → 8.5（万分之几换成百分之几） */
export const bpPct = (bp: number) => { const v = (bp || 0) / 100; return (bp || 0) % 100 ? v.toFixed(1) : String(v) }
/** 手机号打码：13812348801 → 138****8801 */
const maskPhone = (m: string) => (m && m.length === 11 ? m.slice(0, 3) + '****' + m.slice(7) : '')

// ---------- 共享数据转换器（主包与 sub-shop 共用同一口径） ----------
export function setStaffs(list: any[], positions: any[]) {
  const s = box()
  const posById: Record<number, any> = {}
  positions.forEach((p) => { posById[p.id] = p })
  s.positions = positions.map((p) => ({
    id: p.id, name: p.name, canCash: p.canCash !== false, canBooks: !!p.canSeeBooks,
    canStoreWineDirect: p.canStoreWineDirect !== false,
    canAuditWine: p.canAuditWine != null ? !!p.canAuditWine : !!p.canAdmin,
    canViewAllWine: p.canViewAllWine !== false,
    canVoid: !!p.canVoid, canRefund: !!p.canRefund, canGift: !!p.canGift,
    giftLimited: p.giftLimited != null ? !!p.giftLimited : p.giftCap != null, giftCap: p.giftCap != null ? p.giftCap : null,
    discountFloor: p.discountFloor != null ? p.discountFloor : 100,
    canShift: !!p.canShift, canSeeSales: !!p.canSeeSales, canSeeBooks: !!p.canSeeBooks, canPromo: !!p.canPromo, canAdmin: !!p.canAdmin,
    giftProductIds: Array.isArray(p.giftProductIds) ? p.giftProductIds.slice() : null,
    staffCount: p.staffCount || 0,
    assignable: p.assignable !== false, editable: p.editable !== false,
  }))
  s.staffs = list.map((u) => {
    const p = u.positionId ? posById[u.positionId] : null
    return {
      id: u.userId, name: u.nickname || u.username, account: u.username, phone: maskPhone(u.mobile || ''),
      role: u.owner ? '店主' : u.positionName || '', posId: u.owner ? 0 : u.positionId || 0, owner: !!u.owner, active: u.status === 0, editable: !!u.editable,
      hasPos: !!u.owner || !!p,
      canCash: u.owner ? true : !!p && p.canCash !== false,
      canBooks: u.owner ? true : !!p && !!p.canSeeBooks,
      canRefund: u.owner ? true : !!p && !!p.canRefund,
    }
  })
  s.staffReady = true
}

export function setMenu(cats: any[], products: any[]) {
  const s = box()
  const catName: Record<number, string> = {}
  cats.forEach((c) => { catName[c.id] = c.name })
  s.cats = cats.map((c) => {
    const dm = Number(c.displayMode || 1)
    return {
      id: c.id,
      name: c.name,
      sort: c.sort != null ? Number(c.sort) : 0,
      productCount: c.productCount != null ? Number(c.productCount) : 0,
      allowSale: c.allowSale !== false,
      allowQrOrder: c.allowQrOrder !== false,
      manageStockVisible: c.manageStockVisible !== false,
      iconUrl: c.iconUrl || '',
      displayMode: dm >= 1 && dm <= 4 ? dm : 1,
    }
  })
  s.products = products.map((p) => {
    const skus = Array.isArray(p.skus) && p.skus.length
      ? p.skus.map((sk: any) => ({
          id: sk.id,
          name: sk.name || '份',
          unitName: sk.unitName || sk.name || '份',
          price: yuan(sk.price),
          memberPrice: sk.memberPrice == null ? null : yuan(sk.memberPrice),
          barcode: sk.barcode || '',
          isWholeBottle: !!sk.isWholeBottle,
          isDefault: !!sk.isDefault,
          sellable: sk.sellable !== false,
          unitRatio: Math.max(1, Number(sk.unitRatio) || 1),
          status: sk.status == null ? 0 : sk.status,
          sort: sk.sort || 0,
          soldOutMode: sk.soldOutMode != null ? Number(sk.soldOutMode) : 0,
          remainQty: sk.remainQty != null ? Number(sk.remainQty) : null,
          initQty: sk.initQty != null ? Number(sk.initQty) : null,
          windowMode: sk.windowMode != null ? Number(sk.windowMode) : 0,
          windows: Array.isArray(sk.windows) ? sk.windows : [],
          windowText: sk.windowText || '',
          effectiveSoldOut: sk.effectiveSoldOut != null ? !!sk.effectiveSoldOut : sk.status === 1,
          soldOutReason: sk.soldOutReason || '',
        }))
      : [{ id: undefined, name: p.unitName || '份', unitName: p.unitName || '份', price: yuan(p.price), memberPrice: null, barcode: '', isWholeBottle: !!p.canStore, isDefault: true, status: p.status || 0, sort: 0, soldOutMode: p.status === 1 ? 1 : 0, remainQty: null, initQty: null, windowMode: 0, windows: [], windowText: '', effectiveSoldOut: p.status === 1, soldOutReason: p.status === 1 ? 'MANUAL' : '' }]
    const prices = skus.map((x: any) => x.price)
    const minPrice = prices.length ? Math.min(...prices) : yuan(p.price)
    const storagePolicy = p.storagePolicy != null ? Number(p.storagePolicy) : (p.canStore ? 1 : 0)
    return {
      id: p.id,
      productType: p.productType != null ? Number(p.productType) : 0,
      isCombo: Number(p.productType || 0) === 1,
      name: p.name,
      unitName: p.unitName || skus[0].name || '份',
      minQty: (p as any).minQty != null && Number((p as any).minQty) > 1 ? Number((p as any).minQty) : null,
      catId: p.categoryId,
      cat: catName[p.categoryId] || '',
      price: yuan(p.price),
      minPrice,
      skuCount: skus.length,
      skus,
      picUrl: p.picUrl || '',
      picUrls: Array.isArray(p.picUrls) && p.picUrls.length ? p.picUrls : (p.picUrl ? [p.picUrl] : []),
      intro: p.intro || '',
      sort: p.sort || 0,
      stationId: p.stationId != null ? Number(p.stationId) : 1,
      storagePolicy,
      storageDays: p.storageDays != null ? Number(p.storageDays) : null,
      soldOut: p.status === 1,
      soldOutMode: p.soldOutMode != null ? Number(p.soldOutMode) : 0,
      remainQty: p.remainQty != null ? Number(p.remainQty) : null,
      soldOutReason: p.soldOutReason || '',
      windowText: p.windowText || '',
      off: p.status === 2,
      allowSale: p.allowSale !== false,
      allowQrOrder: p.allowQrOrder !== false,
      canStore: storagePolicy > 0,
      commissionable: p.commissionable !== false,
      countOrderPerf: p.countOrderPerf !== false,
      countMktPerf: p.countMktPerf != null ? !!p.countMktPerf : p.commissionable !== false,
      countMinSpend: p.countMinSpend !== false,
      manageStock: (p as any).manageStock != null ? !!(p as any).manageStock : undefined,
      stockWarnQty: (p as any).stockWarnQty != null ? Number((p as any).stockWarnQty) : null,
      recycleCommFen: (p as any).recycleCommFen != null ? Number((p as any).recycleCommFen) : 0,
      costPrice: (p as any).costPrice != null ? Number((p as any).costPrice) : null,
      supplierId: (p as any).supplierId != null ? Number((p as any).supplierId) : null,
      supplierName: (p as any).supplierName || '',
      memberPayPolicy: p.memberPayPolicy != null ? Number(p.memberPayPolicy) : 0,
      commissionMode: p.commissionMode != null ? Number(p.commissionMode) : 0,
      commissionAmount: p.commissionAmount != null ? Number(p.commissionAmount) : null,
      commissionRateBp: p.commissionRateBp != null ? Number(p.commissionRateBp) : null,
      isPromoItem: !!p.isPromoItem,
      promoStaffIds: Array.isArray(p.promoStaffIds) ? p.promoStaffIds.map((x: any) => Number(x)).filter((n: number) => n > 0) : [],
      promoCommMode: p.promoCommMode != null ? Number(p.promoCommMode) : 0,
      promoCommAmount: p.promoCommAmount != null ? Number(p.promoCommAmount) : 0,
      promoCommRateBp: p.promoCommRateBp != null ? Number(p.promoCommRateBp) : 0,
      recipeGroupIds: Array.isArray(p.recipeGroupIds) ? p.recipeGroupIds.map((x: any) => Number(x)) : [],
      recipeGroups: Array.isArray(p.recipeGroups) ? p.recipeGroups : [],
      comboGroups: Array.isArray(p.comboGroups) ? p.comboGroups : [],
      comboWarnings: Array.isArray(p.comboWarnings) ? p.comboWarnings : [],
      comboAvailable: p.comboAvailable !== false,
      comboDefaultSoldOut: !!p.comboDefaultSoldOut,
      comboUnavailableReason: p.comboUnavailableReason || '',
      _raw: p,
    }
  })
  s.menuReady = true
}

export function setTables(areas: any[], tables: any[]) {
  const s = box()
  const areaName: Record<number, string> = {}
  areas.forEach((a) => { areaName[a.id] = a.name })
  s.areas = areas.map((a) => ({ id: a.id, name: a.name }))
  s.tables = tables.map((t) => ({
    id: t.id,
    no: t.no,
    areaId: t.areaId,
    area: areaName[t.areaId] || '',
    seats: t.seats,
    minSpend: yuan(t.minSpend),
    perfThreshold: yuan(t.perfThresholdFen),
    perfThresholdFen: Number(t.perfThresholdFen || 0),
    perfThresholdMkt: t.perfThresholdMkt !== false,
    perfThresholdWaiter: t.perfThresholdWaiter !== false,
    off: t.status === 1,
    qrToken: t.qrToken || '',
    _raw: t,
  }))
  s.tablesReady = true
}

export const presetOf = (p: any) => ({
  principal: yuan(p.principal),
  gift: yuan(p.gift),
  tag: p.tag ? String(p.tag) : '',
  giftCoupons: Array.isArray(p.giftCoupons)
    ? p.giftCoupons.map((c: any) => ({
        productId: Number(c.productId),
        productName: String(c.productName || ''),
        quantity: Math.max(1, Number(c.quantity || 1)),
        validDays: Math.max(0, Number(c.validDays || 0)),
      }))
    : [],
})

export const planOf = (p: any) => ({
  id: p.id,
  name: p.name || '',
  presetType: p.presetType === 2 ? 2 : 1,
  principal: yuan(p.principal || 0),
  gift: yuan(p.gift || 0),
  minAmount: p.minAmount != null ? yuan(p.minAmount) : 0,
  maxAmount: p.maxAmount != null ? yuan(p.maxAmount) : null,
  giftRateBp: Number(p.giftRateBp || 0),
  giftPoints: Number(p.giftPoints || 0),
  pointsRateBp: Number(p.pointsRateBp || 0),
  allowCashier: p.allowCashier !== false,
  allowWaiter: p.allowWaiter !== false,
  allowMember: p.allowMember !== false,
  tag: p.tag || '',
  giftCoupons: Array.isArray(p.giftCoupons) ? p.giftCoupons : [],
  giftTemplates: Array.isArray(p.giftTemplates) ? p.giftTemplates : [],
})

export const signerOf = (x: any) => ({ id: x.id, name: x.name || '' })
export const giftOf = (g: any) => ({ enabled: !!g.enabled, productId: g.productId || 0, productName: g.productName || '', quantity: g.quantity || 1, areaIds: (g.areaIds || []).slice() })

/** 工作台进页 / 返页时轻刷角标汇总数据 */
export async function refreshShopHome() {
  if (!shopCan()) return
  const s = box()
  const [staffs, positions, areas, tables, rule, presets, signers, gift] = await Promise.all([
    Api.getShopStaffs().catch(() => null), Api.getShopPositions().catch(() => null),
    Api.getAreas().catch(() => null), Api.getTables().catch(() => null),
    shopPerfOn() ? Api.getPerfRule().catch(() => null) : Promise.resolve(null),
    shopPresetReadable() ? Api.getMemberPresets().catch(() => null) : Promise.resolve(null),
    Api.getSignerList().catch(() => null), Api.getOpenGift().catch(() => null),
  ])
  if (s !== (state as any).shop) return
  if (staffs && positions) setStaffs(staffs, positions)
  if (areas && tables) setTables(areas, tables)
  if (rule) s.rule = rule
  if (presets) s.presets = presets.map(presetOf)
  if (signers) s.signers = signers.map(signerOf)
  if (gift) s.openGift = giftOf(gift)
}

// ---------- 前台高频估清（ShopSoldoutView 留主包） ----------
export async function loadShopSoldout() {
  if (!live.on) return
  const who = whoNow()
  box()
  try {
    const [cats, products] = await Promise.all([Api.getCategories(), Api.getProducts()])
    if (who !== whoNow() || !live.on) return
    setMenu(cats, products)
  } catch (e) { fail(e) }
}

export async function shopSetSkuSoldout(body: Api.SetSoldoutBody) {
  if (live.busy) return false
  live.busy = true
  try {
    await Api.setSkuSoldout(body)
    if (body.windowMode != null && body.mode == null) {
      showToast(body.windowMode === 1 ? '已开启时段品可售窗口' : '已关闭时段品限制')
    } else if (body.mode === 1) {
      showToast('已标今日估清 · 次日 06:00 自动恢复')
    } else if (body.mode === 2) {
      showToast(`已设今日限量 ${body.qty} 份 · 售完自动估清`)
    } else {
      showToast('已恢复正常在售')
    }
    await Promise.all([loadShopSoldout(), refreshMenu().catch(() => {})])
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

export async function shopBatchSetSoldout(body: { skuIds: number[]; mode: number; qty?: number }) {
  if (!shopCanModule('soldout') || live.busy) return false
  if (!body.skuIds || !body.skuIds.length) { showToast('请先选择商品规格', true); return false }
  live.busy = true
  let committed = false
  try {
    let total = 0
    for (let i = 0; i < body.skuIds.length; i += 200) {
      const slice = body.skuIds.slice(i, i + 200)
      total += Number(await Api.batchSetSoldout({ skuIds: slice, mode: body.mode, qty: body.qty }) || 0)
      committed = true
    }
    if (body.mode === 1) showToast(`已批量估清 ${total} 个规格`)
    else if (body.mode === 2) showToast(`已批量设限量 ${body.qty} 份（${total} 个规格）`)
    else showToast(`已批量恢复在售（${total} 个规格）`)
    await Promise.all([loadShopSoldout(), refreshMenu().catch(() => {})])
    return true
  } catch (e) {
    fail(e)
    if (committed) await Promise.all([loadShopSoldout().catch(() => {}), refreshMenu().catch(() => {})])
    return false
  } finally { live.busy = false }
}

export async function shopClearAllSoldout() {
  if (!shopCanModule('soldout') || live.busy) return false
  live.busy = true
  try {
    const n = await Api.clearAllSoldout()
    showToast(n > 0 ? `已一键取消 ${n} 项当日估清` : '当前没有当日估清商品')
    await Promise.all([loadShopSoldout(), refreshMenu().catch(() => {})])
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

export async function shopToggleSoldOut(m: any) {
  if (live.busy || !m || m.off) return
  live.busy = true
  try {
    await Api.soldOut(m.id, !m.soldOut)
    showToast(m.soldOut ? `已恢复上架《${m.name}》` : `已一键沽清《${m.name}》（客人扫码端同步售罄）`, !m.soldOut)
    await loadShopSoldout()
    refreshMenu().catch(() => {})
  } catch (e) { fail(e); loadShopSoldout() } finally { live.busy = false }
}

// ---------- 前台 MemberSheet / CreditSignerModal / 主包轻量弹窗 ----------
export const PRESET_FALLBACK = [{ principal: 200, gift: 0 }, { principal: 500, gift: 0 }, { principal: 1000, gift: 0 }, { principal: 2000, gift: 0 }]

export async function memberPresets() {
  try {
    const l = (await Api.getMemberPresets()).map(presetOf).filter((p) => p.principal > 0)
    return l.length ? l : PRESET_FALLBACK
  } catch (e) { return PRESET_FALLBACK }
}

export async function memberPlans() {
  try {
    const l = (await Api.getMemberPlans()).map(planOf)
    return l.length ? l : PRESET_FALLBACK.map((x, i) => ({ ...x, name: `第 ${i + 1} 档`, presetType: 1, minAmount: 0, maxAmount: null, giftRateBp: 0, giftPoints: 0, pointsRateBp: 0, allowCashier: true, allowWaiter: true, allowMember: true, tag: '', giftCoupons: [], giftTemplates: [] }))
  } catch (e) {
    return (await memberPresets()).map((x: any, i: number) => ({ ...x, name: x.tag || `第 ${i + 1} 档`, presetType: 1, minAmount: 0, maxAmount: null, giftRateBp: 0, giftPoints: 0, pointsRateBp: 0, allowCashier: true, allowWaiter: true, allowMember: true, giftCoupons: Array.isArray(x.giftCoupons) ? x.giftCoupons : [], giftTemplates: [] }))
  }
}

export async function loadShopSigners() {
  if (!shopCanModule('signer_mgr')) return
  const s = box()
  try {
    const rows = (await Api.getSignerList()).map(signerOf)
    if (s !== (state as any).shop) return
    s.signers = rows
  } catch (e) { fail(e) }
}

export async function shopAddSigner(name: string) {
  if (live.busy) return false
  const n = (name || '').trim()
  if (!n) { showToast('请填签单人称呼', true); return false }
  if (n.length > 16) { showToast('称呼最多 16 个字', true); return false }
  live.busy = true
  try {
    await Api.createSigner(n)
    showToast(`已添加常用签单人：${n}`)
    await loadShopSigners()
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

export async function shopDelSigner(s: any) {
  if (live.busy || !s) return false
  live.busy = true
  try {
    await Api.deleteSigner(s.id)
    showToast(`已移除常用签单人：${s.name}`, true)
    await loadShopSigners()
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

export async function creditSignerChips() {
  try { return (await Api.getSignerList()).map(signerOf).filter((x: any) => x.name) } catch (e) { return [] }
}

export async function loadShopOpenGift() {
  if (!shopCanModule('table_mgr', 'open_gift')) return false
  const s = box()
  try {
    const [g, cats, products, areas, tables] = await Promise.all([Api.getOpenGift(), Api.getCategories(), Api.getProducts(), Api.getAreas(), Api.getTables()])
    if (s !== (state as any).shop) return false
    s.openGift = giftOf(g)
    setMenu(cats, products)
    setTables(areas, tables)
    return true
  } catch (e) { fail(e); return false }
}

export async function shopSaveOpenGift(f: { enabled: boolean; productId: number; quantity: number; areaIds: number[] }) {
  if (live.busy) return false
  const q = Math.round(Number(f.quantity) || 0)
  if (f.enabled && !f.productId) { showToast('请选例送的酒', true); return false }
  if (!(q >= 1 && q <= 20)) { showToast('数量 1 到 20', true); return false }
  const s = box()
  live.busy = true
  try {
    await Api.saveOpenGift({ enabled: !!f.enabled, productId: f.productId || null, quantity: q, areaIds: f.areaIds || [] })
    const p = s.products.find((x: any) => x.id === f.productId)
    showToast(f.enabled ? `开台例送已开：${p ? p.name : ''} ×${q}` : '开台例送已关', !f.enabled)
    const fresh = giftOf(await Api.getOpenGift())
    if (s === (state as any).shop) s.openGift = fresh
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
