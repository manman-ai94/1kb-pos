// 【v62 真数据层 · 手机管店】0.6.6「更多 → 门店管理」四件套：员工与岗位、酒单与沽清、桌台与低消、提成与充卡档。
// 界面在 views/Shop*View.vue、overlays/Shop*Sheet.vue，开页面开弹层的函数在 logic/shop63.ts。
// 取回来的东西放在 state.shop 里（金额照别处的规矩换成"元"；提交时用 fen() 换回分）。写操作做完一律重新取数，不自己改 state 里的数。
// 谁能用：店主，或者岗位开了"后台管理"的人（后端 BarRoles.ADMIN）；提成规则、充卡档位只有店主能改（BarRoles.OWNER）。后端照样拦，拦了就照它的话提示。
import * as Api from '@/api/bar'
import { me, markStale } from '@/utils/session'
import { state, fmt, showToast } from '../core'
import { fail, fen, live, whoNow, yuan } from './shared'
import { ridKeeper } from '@/utils/rid'
import { refreshMenu, refreshStaff, refreshTables } from './tables'

// ---------- 谁能看、谁能改 ----------
/** 能不能进门店管理：店主或有"后台管理"的人（平台进店只读的不给） */
export const shopCan = () => live.on && !me.readOnly && (!!me.owner || !!me.perms.canAdmin)
/** 能不能管限时折扣活动：与后端 BarPromoController.requirePromo 对齐（店主或有建优惠权限） */
export const shopCanPromo = () => live.on && !me.readOnly && (!!me.owner || !!me.perms.canPromo)
/** 是不是店主：提成规则、充卡档位只有店主能改 */
export const shopIsOwner = () => live.on && !me.readOnly && !!me.owner
/** 能不能看营业数据（用于控制做法加价统计等敏感汇总入口） */
export const shopCanSeeSales = () => live.on && (!!me.owner || !!me.perms.canSeeSales)
/** 这家店开没开通业绩提成、会员储值 */
export const shopPerfOn = () => me.modules.includes('perf')
export const shopMemberOn = () => me.modules.includes('member')
/** 充卡档位能不能读：要开通会员，并且这个人能经手现金（后端的口径） */
export const shopPresetReadable = () => shopMemberOn() && (me.perms as any).canCash !== false

/** state.shop：门店管理这几页的数。换了账号整个重来 */
function box() {
  if (!(state as any).shop || (state as any).shop.who !== whoNow()) {
    (state as any).shop = { who: whoNow(), staffs: [], positions: [], cats: [], products: [], recipes: [], areas: [], tables: [], rule: null, presets: [], plans: [], couponTemplates: [], members: [], memberLevels: [], promos: [], signers: [], openGift: null, staffReady: false, menuReady: false, recipesReady: false, tablesReady: false, rulesReady: false, membersReady: false, promosReady: false }
  }
  return (state as any).shop
}
/** 比例怎么写：800 → 8，850 → 8.5（万分之几换成百分之几） */
export const bpPct = (bp: number) => { const v = (bp || 0) / 100; return (bp || 0) % 100 ? v.toFixed(1) : String(v) }
/** 手机号打码：13812348801 → 138****8801 */
const maskPhone = (m: string) => (m && m.length === 11 ? m.slice(0, 3) + '****' + m.slice(7) : '')

// ---------- 取数、转成界面用的形状 ----------
function setStaffs(list: any[], positions: any[]) {
  const s = box()
  const posById: Record<number, any> = {}
  positions.forEach((p) => { posById[p.id] = p })
  // 0.9.5 #9 岗位上的权限开关全带上（手机端改权限要整条回给后端，少一项就会被冲掉）；canBooks 是老名字，跟 canSeeBooks 一样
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
      // 核心权限标按岗位上的开关算（店主全有；没分岗位的不出标）
      hasPos: !!u.owner || !!p,
      canCash: u.owner ? true : !!p && p.canCash !== false,
      canBooks: u.owner ? true : !!p && !!p.canSeeBooks,
      canRefund: u.owner ? true : !!p && !!p.canRefund,
    }
  })
  s.staffReady = true
}
function setMenu(cats: any[], products: any[]) {
  const s = box()
  const catName: Record<number, string> = {}
  cats.forEach((c) => { catName[c.id] = c.name })
  s.cats = cats.map((c) => ({ id: c.id, name: c.name }))
  // status：0 在售 1 沽清 2 下架。_raw 留着后端原样的一条：改酒是整条写回去的，没改的各栏要原样带上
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
      memberPayPolicy: p.memberPayPolicy != null ? Number(p.memberPayPolicy) : 0,
      commissionMode: p.commissionMode != null ? Number(p.commissionMode) : 0,
      commissionAmount: p.commissionAmount != null ? Number(p.commissionAmount) : null,
      commissionRateBp: p.commissionRateBp != null ? Number(p.commissionRateBp) : null,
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
function setTables(areas: any[], tables: any[]) {
  const s = box()
  const areaName: Record<number, string> = {}
  areas.forEach((a) => { areaName[a.id] = a.name })
  s.areas = areas.map((a) => ({ id: a.id, name: a.name }))
  s.tables = tables.map((t) => ({ id: t.id, no: t.no, areaId: t.areaId, area: areaName[t.areaId] || '', seats: t.seats, minSpend: yuan(t.minSpend), off: t.status === 1, qrToken: t.qrToken || '', _raw: t }))
  s.tablesReady = true
}
const presetOf = (p: any) => ({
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

/** 进「更多」页时取一遍四块砖上的小字要的数（几人在职、几张低消桌、比例和档位）。取不到的那一块就空着，不弹提示 */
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
  if (s !== (state as any).shop) return // 等数的时候换了账号
  if (staffs && positions) setStaffs(staffs, positions)
  if (areas && tables) setTables(areas, tables)
  if (rule) s.rule = rule
  if (presets) s.presets = presets.map(presetOf)
  if (signers) s.signers = signers.map(signerOf)
  if (gift) s.openGift = giftOf(gift)
}

export async function loadShopStaff() {
  if (!shopCan()) return
  try {
    const [staffs, positions] = await Promise.all([Api.getShopStaffs(), Api.getShopPositions()])
    setStaffs(staffs, positions)
  } catch (e) { fail(e) }
}
export async function loadShopMenu() {
  if (!shopCan()) return
  const who = whoNow()
  try {
    const [cats, products, recipes] = await Promise.all([
      Api.getCategories(),
      Api.getProducts(),
      Api.getRecipeGroups().catch(() => null),
    ])
    if (who !== whoNow() || !live.on) return
    setMenu(cats, products)
    const s = box()
    if (recipes) {
      s.recipes = recipes
      s.recipesReady = true
    }
    // 每款酒下面那行小字"全店 8%"／"单瓶定提 ¥80"：开通了业绩提成才有，照现在的规则写
    if (shopPerfOn() && !s.rule) s.rule = await Api.getPerfRule().catch(() => null)
  } catch (e) { fail(e) }
}
/** 1.0.5 Batch 3：做法管理页（加载做法组 + 商品列表供按分组批量关联商品，严守 whoNow 防跨店污染） */
export async function loadShopRecipes() {
  if (!shopCan()) return
  const who = whoNow()
  box()
  try {
    const [groups, cats, products] = await Promise.all([
      Api.getRecipeGroups(),
      Api.getCategories(),
      Api.getProducts(),
    ])
    if (who !== whoNow() || !live.on) return
    setMenu(cats, products)
    const s = box()
    s.recipes = groups || []
    s.recipesReady = true
  } catch (e) { fail(e) }
}
export async function shopSaveRecipeGroup(body: Api.SaveRecipeGroupBody) {
  if (!shopCan() || live.busy) return false
  live.busy = true
  try {
    await Api.saveRecipeGroup(body)
    showToast(body.id ? `已更新做法组「${body.name}」` : `已新增做法组「${body.name}」`)
    await Promise.all([loadShopRecipes(), refreshMenu().catch(() => {})])
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
export async function shopDeleteRecipeGroup(id: number, name: string) {
  if (!shopCan() || live.busy) return false
  live.busy = true
  try {
    await Api.deleteRecipeGroup(id)
    showToast(`已删除做法组「${name}」`)
    await Promise.all([loadShopRecipes(), refreshMenu().catch(() => {})])
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
export async function shopBindRecipeGroupProducts(groupId: number, productIds: number[]) {
  if (!shopCan() || live.busy) return false
  live.busy = true
  try {
    const n = await Api.bindRecipeGroupProducts(groupId, productIds)
    showToast(`已关联 ${n} 款商品`)
    await Promise.all([loadShopRecipes(), refreshMenu().catch(() => {})])
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
/** 1.0.5 Batch 2：商品估清管理页（店员与老板均可用；切店重置 box 并校验 whoNow 防慢网跨店污染） */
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
  if (!shopCan() || live.busy) return false
  if (!body.skuIds || !body.skuIds.length) { showToast('请先选择商品规格', true); return false }
  live.busy = true
  try {
    // Helium P2-6：每批最多 200 个 SKU 分片提交
    let total = 0
    for (let i = 0; i < body.skuIds.length; i += 200) {
      const slice = body.skuIds.slice(i, i + 200)
      total += Number(await Api.batchSetSoldout({ skuIds: slice, mode: body.mode, qty: body.qty }) || 0)
    }
    if (body.mode === 1) showToast(`已批量估清 ${total} 个规格`)
    else if (body.mode === 2) showToast(`已批量设限量 ${body.qty} 份（${total} 个规格）`)
    else showToast(`已批量恢复在售（${total} 个规格）`)
    await Promise.all([loadShopSoldout(), refreshMenu().catch(() => {})])
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
export async function shopClearAllSoldout() {
  if (!shopCan() || live.busy) return false
  live.busy = true
  try {
    const n = await Api.clearAllSoldout()
    showToast(n > 0 ? `已一键取消 ${n} 项当日估清` : '当前没有当日估清商品')
    await Promise.all([loadShopSoldout(), refreshMenu().catch(() => {})])
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
/** 1.0.12 Part A（新增#3）：独立「时段品」规则管理 */
export async function loadShopTimeWindows() {
  if (!live.on) return
  const who = whoNow()
  const b = box()
  try {
    const [cats, products, rules] = await Promise.all([Api.getCategories(), Api.getProducts(), Api.getTimeWindowRules()])
    if (who !== whoNow() || !live.on) return
    setMenu(cats, products)
    b.timeWindows = Array.isArray(rules) ? rules : []
  } catch (e) { fail(e) }
}
export async function shopSaveTimeWindow(body: Api.SaveTimeWindowRuleBody) {
  if (!shopCan() || live.busy) return false
  live.busy = true
  try {
    await Api.saveTimeWindowRule(body)
    showToast(body.id ? '时段品规则已更新' : '已新增时段品规则')
    await Promise.all([loadShopTimeWindows(), refreshMenu().catch(() => {})])
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
export async function shopToggleTimeWindow(id: number, enabled: boolean) {
  if (!shopCan() || live.busy) return false
  live.busy = true
  try {
    await Api.toggleTimeWindowRule(id, enabled)
    showToast(enabled ? '已启用该时段规则' : '已停用该时段规则')
    await Promise.all([loadShopTimeWindows(), refreshMenu().catch(() => {})])
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
export async function shopDeleteTimeWindow(id: number) {
  if (!shopCan() || live.busy) return false
  live.busy = true
  try {
    await Api.deleteTimeWindowRule(id)
    showToast('已删除时段品规则')
    await Promise.all([loadShopTimeWindows(), refreshMenu().catch(() => {})])
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
export async function loadShopTables() {
  if (!shopCan()) return
  const who = whoNow()
  const s = box()
  try {
    const reqs: any[] = [Api.getAreas(), Api.getTables(), Api.getTableRules().catch(() => [] as Api.TableRuleVO[])]
    const needMenu = !s.menuReady
    if (needMenu) {
      reqs.push(Api.getCategories().catch(() => []), Api.getProducts().catch(() => []))
    }
    const res = await Promise.all(reqs)
    if (who !== whoNow() || !live.on) return
    setTables(res[0], res[1])
    const rMap: Record<number, Api.TableRuleVO> = {}
    ;(res[2] || []).forEach((r: Api.TableRuleVO) => {
      if (r && r.tableId) rMap[Number(r.tableId)] = r
    })
    s.tableRulesById = rMap
    ;(state as any).tableRulesById = rMap
    if (needMenu && Array.isArray(res[3]) && Array.isArray(res[4])) {
      setMenu(res[3], res[4])
    }
  } catch (e) { fail(e) }
}
/** 1.0.12 Part B2（新增#5b）：单桌或批量保存桌台商品规则（支持仅覆写单段规则，保留其余已有规则） */
export async function shopBatchSaveTableRules(body: Api.BatchSaveTableRulesBody): Promise<boolean> {
  if (!shopCan() || live.busy) return false
  if (!body.tableIds || !body.tableIds.length) {
    showToast('请先选择至少一张桌台', true)
    return false
  }
  live.busy = true
  try {
    const n = await Api.batchSaveTableRules(body)
    showToast(`已保存至 ${n || body.tableIds.length} 张桌台`)
    await loadShopTables()
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
export async function loadShopRules() {
  if (!shopCan()) return
  const who = whoNow()
  const s = box()
  // 0.9.3 #12 支付方式计提：另取，取不到（后端还没接）就按默认显示，不弹错
  if (shopPerfOn()) loadPayCommission().catch(() => {})
  try {
    // 没开通的那一半不去取（界面上写"未开通"），不报错
    if (shopPerfOn()) {
      const r = await Api.getPerfRule()
      if (who !== whoNow() || !live.on) return
      s.rule = r
    }
    if (shopPresetReadable()) {
      let plansFailed = false
      const [presets, plans, tpls] = await Promise.all([
        Api.getMemberPresets().catch(() => []),
        Api.getMemberPlans().catch(() => { plansFailed = true; return [] }),
        Api.getCouponTemplates().catch(() => []),
      ])
      if (who !== whoNow() || !live.on) return
      s.presets = (presets || []).map(presetOf)
      s.plansLoadFailed = plansFailed
      if (!plansFailed) s.plans = (plans || []).map(planOf)
      s.couponTemplates = (tpls || []).map(couponTplOf)
    }
    // 0.6.7 店主给酒设固定提成 / 1.0.6 礼品券选酒与区域：酒单和区域还没取过就取一遍
    if (!s.menuReady) {
      const [cats, prods] = await Promise.all([Api.getCategories(), Api.getProducts()])
      if (who !== whoNow() || !live.on) return
      setMenu(cats, prods)
    }
    if (!s.areas || !s.areas.length) {
      const areas = await Api.getAreas().catch(() => [])
      if (who !== whoNow() || !live.on) return
      s.areas = (areas || []).map((a: any) => ({ id: a.id, name: a.name }))
    }
  } catch (e) { fail(e) }
  if (who === whoNow() && live.on) s.rulesReady = true
}
/** 一款酒下面那行提成的小字（照母本的写法）。没开通业绩提成、还没设规则的不写 */
export function shopCommNote(productId: number) {
  const r = (state as any).shop && (state as any).shop.rule
  if (!r) return ''
  const f = (r.products || []).find((x: any) => x.productId === productId)
  if (f) return `单瓶定提 ${fmt(yuan(f.amount))}`
  return r.rateBp ? `全店 ${bpPct(r.rateBp)}%` : ''
}

// ---------- 1) 员工与岗位 ----------
/** 建账号那一下要带的占位密码（后端的建账号接口要求带一个）。它不给任何人看：账号建好马上让后端重置成真正的临时密码 */
function placeholderPassword() {
  const A = 'abcdefghjkmnpqrstuvwxyz23456789'
  let r = ''
  for (let i = 0; i < 14; i++) r += A.charAt(Math.floor(Math.random() * A.length))
  return r
}
/**
 * 招员工：建账号、分岗位。成了回 { account, password }（临时密码只交给弹层显示一次），没成回 null。
 * 临时密码一律由后端生成：先建账号（带一个谁也看不到的占位密码），紧接着调重置密码拿后端生成的临时密码，这样他首次登录也一定要改密码。
 * 账号建成了、临时密码没拿到：回 { account, password: '' }，弹层提示去点这个人的"重置密码"。
 */
export async function shopCreateStaff(f: { name: string; account: string; mobile: string; positionId: number }) {
  if (live.busy) return null
  const name = (f.name || '').trim(), account = (f.account || '').trim(), mobile = (f.mobile || '').trim()
  if (!name) { showToast('请填员工称呼', true); return null }
  if (!/^[a-zA-Z0-9]{4,30}$/.test(account)) { showToast('账号用 4 到 30 位的字母或数字', true); return null }
  if (mobile && !/^1\d{10}$/.test(mobile)) { showToast('手机号填 11 位，也可以不填', true); return null }
  if (!f.positionId) { showToast('请选岗位', true); return null }
  live.busy = true
  try {
    const r: any = await Api.createShopStaff({ nickname: name, username: account, password: placeholderPassword(), mobile: mobile || undefined, positionId: f.positionId })
    const uid = r && typeof r === 'object' ? r.userId || r.id : Number(r)
    let pwd = ''
    try { const b: any = uid ? await Api.resetShopStaffPassword(uid) : ''; pwd = b && typeof b === 'object' ? b.tempPassword || b.password || '' : b ? String(b) : '' } catch (e) { pwd = '' }
    await loadShopStaff()
    refreshStaff().catch(() => {})
    if (!pwd) showToast('账号建好了，临时密码没拿到：在名单里点他的"重置密码"', true)
    return { account, password: pwd }
  } catch (e) { fail(e); return null } finally { live.busy = false }
}
/** 停用或恢复。停用之后他已登录的手机马上掉线 */
export async function shopToggleStaff(st: any) {
  if (live.busy || !st || st.owner) return
  live.busy = true
  try {
    await Api.setShopStaffStatus(st.id, st.active ? 1 : 0)
    showToast(st.active ? `已停用 ${st.name}（旧手机登录立即失效）` : `已恢复 ${st.name} 账号登录`, st.active)
    await loadShopStaff()
    refreshStaff().catch(() => {})
  } catch (e) { fail(e) } finally { live.busy = false }
}
/** 重置密码：后端生成临时密码并回来。成了回这个密码（只交给弹层显示一次），没成回空串 */
export async function shopResetPassword(userId: number) {
  if (live.busy) return ''
  live.busy = true
  try {
    const r: any = await Api.resetShopStaffPassword(userId)
    const pwd = r && typeof r === 'object' ? r.tempPassword || r.password || '' : r ? String(r) : ''
    if (!pwd) showToast('没拿到临时密码，再试一次', true)
    return pwd
  } catch (e) { fail(e); return '' } finally { live.busy = false }
}

// ---------- 2) 酒单与一键沽清 ----------
/** 沽清或恢复上架。做完重取这一页，商家点单页的酒单也跟着重取 */
export async function shopToggleSoldOut(m: any) {
  if (live.busy || !m || m.off) return
  live.busy = true
  try {
    await Api.soldOut(m.id, !m.soldOut)
    showToast(m.soldOut ? `已恢复上架《${m.name}》` : `已一键沽清《${m.name}》（客人扫码端同步售罄）`, !m.soldOut)
    await loadShopMenu()
    refreshMenu().catch(() => {})
  } catch (e) { fail(e); loadShopMenu() } finally { live.busy = false }
}
/** 1.0.10 今日-1（1A 老板拍板）：真下架（status=2 持久化，跨日不复活）/ 重新上架（status=0） */
export async function shopToggleOff(m: any) {
  if (!shopCan()) { showToast('仅店主/店长可上下架商品', true); return }
  if (live.busy || !m) return
  const nextOff = !m.off
  live.busy = true
  try {
    await Api.batchUpdateShopProducts({ productIds: [Number(m.id)], status: nextOff ? 2 : 0 })
    showToast(nextOff ? `已下架《${m.name}》` : `已恢复上架《${m.name}》`, nextOff)
    await loadShopMenu()
    refreshMenu().catch(() => {})
  } catch (e) { fail(e); loadShopMenu() } finally { live.busy = false }
}
/** 1.0.9 #2：商品/套餐弹窗内随手新增分类（带后台管理权限校验 + 去重，创建后立即刷新分类并返回新 ID，不丢已填表单） */
export async function shopCreateCategory(rawName: string): Promise<number | null> {
  if (!shopCan()) { showToast('仅店主/店长可新增分类', true); return null }
  if (live.busy) return null
  const name = String(rawName || '').trim()
  if (!name) { showToast('请输入分类名称', true); return null }
  if (name.length > 24) { showToast('分类名称最多 24 个字', true); return null }
  const s = box()
  const dup = (s.cats || []).find((c: any) => String(c.name || '').trim() === name)
  if (dup) { showToast(`已切换到现有分类「${name}」`); return Number(dup.id) }
  live.busy = true
  try {
    const newId = await Api.createShopCategory({ name, sort: (s.cats || []).length + 1 })
    const id = Number(newId)
    if (newId == null || !Number.isFinite(id) || id <= 0) {
      showToast('新增分类失败，请重试', true)
      return null
    }
    const cats = await Api.getCategories()
    s.cats = cats.map((c: any) => ({ id: c.id, name: c.name }))
    refreshMenu().catch(() => {})
    showToast(`已新增分类「${name}」`)
    return id
  } catch (e) { fail(e); return null } finally { live.busy = false }
}
/** 1.0.5 Batch 1 上新酒、改酒（支持多规格 SKU、配图、出品档口、存酒类型/天数、售卖/业绩/低消/限卡开关） */
export async function shopSaveDrink(f: {
  id?: number
  productType?: number
  name: string
  price?: any
  catId: number
  unitName?: string
  minQty?: any
  picUrls?: string[]
  photoIds?: number[]
  skus?: { id?: number; name: string; price: any; memberPrice?: any; barcode?: string; isWholeBottle?: boolean; isDefault?: boolean; sellable?: boolean; unitRatio?: any; status?: number }[]
  recipeGroupIds?: number[]
  comboGroups?: Api.ComboGroupSaveReq[]
  stationId?: number
  storagePolicy?: number
  storageDays?: any
  canStore?: boolean
  commissionable?: boolean
  countOrderPerf?: boolean
  countMktPerf?: boolean
  countMinSpend?: boolean
  manageStock?: boolean
  stockWarnQty?: any
  recycleCommFen?: any
  memberPayPolicy?: number
  commissionMode?: number
  commissionAmount?: number | null
  commissionRateBp?: number | null
  allowSale?: boolean
  allowQrOrder?: boolean
  intro?: string
  sort?: any
  status?: number
}) {
  if (live.busy) return false
  const name = (f.name || '').trim()
  if (!name) { showToast('请填商品名称', true); return false }
  if (!f.catId) { showToast('请选商品分类', true); return false }

  let skuBodies: Api.ShopProductSkuBody[] | undefined
  let mainPriceFen = 0
  if (Array.isArray(f.skus) && f.skus.length) {
    skuBodies = []
    for (let i = 0; i < f.skus.length; i++) {
      const sk = f.skus[i]
      const sn = String(sk.name || '').trim()
      if (!sn) { showToast(`第 ${i + 1} 个规格请填名称`, true); return false }
      const pNum = Number(sk.price)
      if (!(pNum >= 0) || String(sk.price == null ? '' : sk.price).trim() === '') { showToast(`规格「${sn}」请填售价`, true); return false }
      const mpRaw = String(sk.memberPrice == null ? '' : sk.memberPrice).trim()
      let mpFen: number | null = null
      if (mpRaw !== '') {
        const mpNum = Number(mpRaw)
        if (!(mpNum >= 0)) { showToast(`规格「${sn}」会员价格式不对`, true); return false }
        if (mpNum > pNum) { showToast(`规格「${sn}」会员价不能高于售价`, true); return false }
        mpFen = fen(mpNum)
      }
      let ratioInt = 1
      if (!sk.isDefault) {
        const rawRatio = String(sk.unitRatio == null ? '' : sk.unitRatio).trim()
        if (rawRatio !== '') {
          if (!/^\d+$/.test(rawRatio)) { showToast(`规格「${sn}」换算数量须填正整数`, true); return false }
          ratioInt = parseInt(rawRatio, 10)
          if (!(ratioInt >= 1 && ratioInt <= 9999)) { showToast(`规格「${sn}」换算数量须为 1~9999 的正整数`, true); return false }
        }
      }
      skuBodies.push({
        id: sk.id || undefined,
        name: sn,
        unitName: sn,
        price: fen(pNum),
        memberPrice: mpFen,
        barcode: (sk.barcode || '').trim() || null,
        isWholeBottle: !!sk.isWholeBottle,
        isDefault: !!sk.isDefault,
        sellable: sk.isDefault ? sk.sellable !== false : true,
        unitRatio: sk.isDefault ? 1 : ratioInt,
        status: sk.status == null ? undefined : sk.status,
        sort: i,
      })
    }
    const defSku = skuBodies.find((x) => x.isDefault) || skuBodies[0]
    defSku.isDefault = true
    mainPriceFen = defSku.price
  } else {
    const price = Number(f.price)
    if (!(price >= 0) || String(f.price == null ? '' : f.price).trim() === '') { showToast('请填售价', true); return false }
    mainPriceFen = fen(price)
  }

  const isCombo = Number(f.productType || 0) === 1
  const sp = isCombo ? 0 : (f.storagePolicy != null ? Number(f.storagePolicy) : (f.canStore ? 1 : 0))
  const rawDays = String(f.storageDays == null ? '' : f.storageDays).trim()
  let storageDays: number | undefined
  let clearStorageDays = false
  if (sp === 0 || rawDays === '') {
    clearStorageDays = true
  } else {
    const dNum = Math.floor(Number(rawDays))
    if (!(dNum >= 1 && dNum <= 3650)) { showToast('存放期请填 1 到 3650 天（留空跟门店默认）', true); return false }
    storageDays = dNum
  }

  const sortNum = String(f.sort == null ? '' : f.sort).trim() === '' ? 0 : Math.floor(Number(f.sort) || 0)
  const rawMinQty = String(f.minQty == null ? '' : f.minQty).trim()
  let minQtyVal: number | undefined
  let clearMinQty = false
  if (isCombo || rawMinQty === '') {
    clearMinQty = true
  } else {
    if (!/^\d+$/.test(rawMinQty)) { showToast('起点数请填正整数（留空不限）', true); return false }
    const mqNum = parseInt(rawMinQty, 10)
    if (!(mqNum >= 1 && mqNum <= 99)) { showToast('起点数范围 1–99（留空不限）', true); return false }
    if (mqNum <= 1) clearMinQty = true
    else minQtyVal = mqNum
  }
  live.busy = true
  try {
    if (f.id) {
      const old = (await Api.getShopProduct(f.id).catch(() => null)) || (box().products.find((x: any) => x.id === f.id) || {})._raw
      if (!old) { showToast('这款商品已经不在酒单上了', true); return false }
      await Api.updateShopProduct({
        id: old.id,
        categoryId: f.catId,
        name,
        unitName: (f.unitName || (skuBodies && (skuBodies.find((x) => x.isDefault) || skuBodies[0]).name) || old.unitName || '份').trim(),
        minQty: minQtyVal,
        clearMinQty,
        price: mainPriceFen,
        enName: old.enName || undefined,
        picUrl: f.picUrls != null ? (f.picUrls[0] || undefined) : (old.picUrl || undefined),
        picUrls: f.picUrls != null ? f.picUrls : undefined,
        photoIds: f.photoIds && f.photoIds.length ? f.photoIds : undefined,
        costPrice: old.costPrice == null ? undefined : old.costPrice,
        skus: skuBodies,
        recipeGroupIds: isCombo ? undefined : (Array.isArray(f.recipeGroupIds) ? f.recipeGroupIds : undefined),
        comboGroups: isCombo && Array.isArray(f.comboGroups) ? f.comboGroups : undefined,
        specs: old.specs || undefined,
        flavor: old.flavor || undefined,
        intro: f.intro != null ? f.intro.trim() : (old.intro || undefined),
        tone: old.tone || undefined,
        strength: old.strength || undefined,
        sweetness: old.sweetness || undefined,
        freshness: old.freshness || undefined,
        isNew: !!old.isNew,
        status: (f.status != null ? f.status : old.status) === 2 ? 2 : 0,
        sort: f.sort != null ? sortNum : (old.sort || 0),
        stationId: f.stationId != null ? f.stationId : (old.stationId || 1),
        storagePolicy: sp,
        storageDays,
        clearStorageDays,
        canStore: sp > 0,
        commissionable: f.countMktPerf != null ? !!f.countMktPerf : (f.commissionable == null ? old.commissionable !== false : !!f.commissionable),
        countOrderPerf: f.countOrderPerf == null ? old.countOrderPerf !== false : !!f.countOrderPerf,
        countMktPerf: f.countMktPerf != null ? !!f.countMktPerf : (f.commissionable == null ? old.commissionable !== false : !!f.commissionable),
        countMinSpend: f.countMinSpend == null ? old.countMinSpend !== false : !!f.countMinSpend,
        manageStock: isCombo ? false : (f.manageStock != null ? !!f.manageStock : undefined),
        stockWarnQty: !isCombo && f.stockWarnQty !== '' && f.stockWarnQty != null ? Math.max(0, Math.floor(Number(f.stockWarnQty))) : undefined,
        clearStockWarnQty: !isCombo && f.stockWarnQty === '',
        recycleCommFen: !isCombo && f.recycleCommFen != null ? Math.max(0, Math.round(Number(f.recycleCommFen))) : undefined,
        memberPayPolicy: f.memberPayPolicy != null ? f.memberPayPolicy : (old.memberPayPolicy || 0),
        commissionMode: f.commissionMode != null ? f.commissionMode : undefined,
        commissionAmount: f.commissionMode === 1 && f.commissionAmount != null ? f.commissionAmount : undefined,
        commissionRateBp: f.commissionMode === 2 && f.commissionRateBp != null ? f.commissionRateBp : undefined,
        allowSale: f.allowSale == null ? old.allowSale !== false : !!f.allowSale,
        allowQrOrder: f.allowQrOrder == null ? old.allowQrOrder !== false : !!f.allowQrOrder,
      })
      showToast(`已更新《${name}》`)
    } else {
      const newId = await Api.createShopProduct({
        categoryId: f.catId,
        productType: isCombo ? 1 : 0,
        name,
        unitName: (f.unitName || (skuBodies && (skuBodies.find((x) => x.isDefault) || skuBodies[0]).name) || '份').trim(),
        minQty: minQtyVal,
        clearMinQty,
        price: mainPriceFen,
        picUrls: f.picUrls && f.picUrls.length ? f.picUrls : undefined,
        photoIds: f.photoIds && f.photoIds.length ? f.photoIds : undefined,
        skus: skuBodies,
        recipeGroupIds: isCombo ? undefined : (Array.isArray(f.recipeGroupIds) && f.recipeGroupIds.length ? f.recipeGroupIds : undefined),
        comboGroups: isCombo && Array.isArray(f.comboGroups) ? f.comboGroups : undefined,
        intro: f.intro ? f.intro.trim() : undefined,
        sort: sortNum,
        stationId: f.stationId != null ? f.stationId : 1,
        storagePolicy: sp,
        storageDays,
        clearStorageDays,
        canStore: sp > 0,
        commissionable: f.countMktPerf != null ? !!f.countMktPerf : (f.commissionable !== false),
        countOrderPerf: f.countOrderPerf !== false,
        countMktPerf: f.countMktPerf != null ? !!f.countMktPerf : (f.commissionable !== false),
        countMinSpend: f.countMinSpend !== false,
        manageStock: isCombo ? false : (f.manageStock != null ? !!f.manageStock : undefined),
        stockWarnQty: !isCombo && f.stockWarnQty !== '' && f.stockWarnQty != null ? Math.max(0, Math.floor(Number(f.stockWarnQty))) : undefined,
        recycleCommFen: !isCombo && f.recycleCommFen != null ? Math.max(0, Math.round(Number(f.recycleCommFen))) : undefined,
        memberPayPolicy: f.memberPayPolicy != null ? f.memberPayPolicy : 0,
        commissionMode: f.commissionMode != null ? f.commissionMode : undefined,
        commissionAmount: f.commissionMode === 1 && f.commissionAmount != null ? f.commissionAmount : undefined,
        commissionRateBp: f.commissionMode === 2 && f.commissionRateBp != null ? f.commissionRateBp : undefined,
        allowSale: f.allowSale !== false,
        allowQrOrder: f.allowQrOrder !== false,
      })
      showToast(`《${name}》已上架，点单页立即可点`)
      if (isCombo && newId) {
        const saved = await Api.getShopProduct(newId).catch(() => null)
        if (saved && Array.isArray((saved as any).comboWarnings) && (saved as any).comboWarnings.length) {
          showToast('已上架 · 注意：' + (saved as any).comboWarnings[0], true)
        }
      }
    }
    await loadShopMenu()
    if (f.commissionMode != null && shopPerfOn()) {
      box().rule = await Api.getPerfRule().catch(() => box().rule)
    }
    if (isCombo && f.id) {
      const updated = (box().products || []).find((x: any) => x.id === f.id)
      if (updated && Array.isArray(updated.comboWarnings) && updated.comboWarnings.length) {
        showToast('已更新 · 注意：' + updated.comboWarnings[0], true)
      }
    }
    refreshMenu().catch(() => {})
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

/** 1.0.5 Batch 1：精简批量调整商品（Carbon P2-2：超过 200 款自动按每批 200 款分片提交） */
export async function shopBatchUpdateDrinks(body: Api.ShopProductBatchBody): Promise<boolean> {
  if (live.busy) return false
  if (!body.productIds || !body.productIds.length) { showToast('请先选择商品', true); return false }
  live.busy = true
  try {
    let total = 0
    for (let i = 0; i < body.productIds.length; i += 200) {
      const chunk = body.productIds.slice(i, i + 200)
      total += await Api.batchUpdateShopProducts({ ...body, productIds: chunk })
    }
    showToast(`已批量更新 ${total} 款商品`)
    await loadShopMenu()
    if (body.commissionMode != null && shopPerfOn()) {
      box().rule = await Api.getPerfRule().catch(() => box().rule)
    }
    refreshMenu().catch(() => {})
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

/** 1.0.5 Batch 1：上传商品封面/配图（≤4MB，保存商品时由后端挂靠） */
export async function shopUploadDrinkPhoto(filePath: string) {
  return await Api.uploadProductPhoto(filePath)
}

// ---------- 3) 桌台与包厢低消 ----------
/** 改一张桌的默认低消（元，0 是不设）。成了回真；桌台页跟着重取 */
export async function shopSaveTableMin(tableId: number, minYuan: any, seatsVal?: any) {
  if (live.busy) return false
  const t = box().tables.find((x: any) => x.id === tableId)
  if (!t) return false
  const v = Math.max(0, Number(minYuan) || 0)
  const nextSeats = seatsVal != null && String(seatsVal).trim() !== '' ? Math.round(Number(seatsVal)) : null
  if (nextSeats != null && !(nextSeats >= 1 && nextSeats <= 99)) {
    showToast('桌台人数须填 1 到 99', true)
    return false
  }
  live.busy = true
  try {
    // 先取这张桌现在的样子再整条回写（道理同改酒）
    const r = (await Api.getShopTable(tableId).catch(() => null)) || t._raw
    await Api.updateShopTable({
      id: r.id,
      areaId: r.areaId,
      no: r.no,
      seats: nextSeats != null ? nextSeats : r.seats,
      status: r.status,
      minSpend: fen(v),
    })
    showToast(`${t.no} 已更新（${nextSeats != null ? nextSeats : r.seats}人 · ${v > 0 ? '低消 ' + fmt(v) : '无低消'}）`)
    await loadShopTables()
    refreshTables().catch(() => {})
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
/** 新增桌台：选区域、填桌号、座位数（默认 2 人）、低消（元）。桌码后端自己生成。成了回真 */
export async function shopAddTable(f: { areaId: number; no: string; seats: any; min: any }) {
  if (live.busy) return false
  const no = (f.no || '').trim().toUpperCase(), seats = Math.round(Number(f.seats || 2) || 2), v = Math.max(0, Number(f.min) || 0)
  if (!f.areaId) { showToast('请选区域', true); return false }
  if (!no) { showToast('请填桌号', true); return false }
  if (!(seats >= 1 && seats <= 99)) { showToast('桌台人数填 1 到 99', true); return false }
  live.busy = true
  try {
    await Api.createShopTable({ areaId: f.areaId, no, seats, minSpend: fen(v) })
    const a = box().areas.find((x: any) => x.id === f.areaId)
    showToast(`已新增 ${a ? a.name + ' ' : ''}${no}（${seats}人 · 低消 ${fmt(v)}）· 桌码已就绪`)
    await loadShopTables()
    refreshTables().catch(() => {})
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
/** 1.0.12 新增#5c：批量新增桌台（支持区域/人数/低消/前缀/起止号/排除数字/后缀） */
export async function shopBatchAddTables(f: {
  areaId: number
  prefix: string
  suffix: string
  start: any
  end: any
  excludeDigits: string
  seats: any
  min: any
}) {
  if (!shopCan() || live.busy) return false
  if (!f.areaId) { showToast('请选择区域', true); return false }
  const start = parseInt(String(f.start || '').trim(), 10)
  const end = parseInt(String(f.end || '').trim(), 10)
  if (!Number.isFinite(start) || !Number.isFinite(end) || start < 0 || end < start) {
    showToast('请输入有效的起止数字序号（终止号不小于起始号）', true)
    return false
  }
  const seats = Math.round(Number(f.seats || 2) || 2)
  if (!(seats >= 1 && seats <= 99)) { showToast('桌台人数填 1 到 99', true); return false }
  const v = Math.max(0, Number(f.min) || 0)
  live.busy = true
  try {
    const ids = await Api.batchCreateShopTables({
      areaId: f.areaId,
      prefix: (f.prefix || '').trim().toUpperCase(),
      suffix: (f.suffix || '').trim().toUpperCase(),
      start,
      end,
      excludeDigits: (f.excludeDigits || '').trim(),
      seats,
      minSpend: fen(v),
    })
    showToast(`已批量新增 ${(ids && ids.length) || 0} 张桌台并生成桌码`)
    await loadShopTables()
    refreshTables().catch(() => {})
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

// ---------- 4) 提成与会员充卡档位 ----------
/** 保存两个比例（万分之几）。指定酒款、团购套餐每份提多少这一页不改，原样带回去（后端是整表替换）。只有店主 */
export async function shopSaveRates(rateBp: number, topupRateBp: number) {
  if (live.busy) return false
  const r = box().rule
  if (!r) return false
  live.busy = true
  try {
    await Api.saveShopPerfRule({
      rateBp, topupRateBp,
      products: (r.products || []).map((p: any) => ({ productId: p.productId, amount: p.amount })),
      groupons: (r.groupons || []).map((g: any) => ({ grouponId: g.grouponId, amount: g.amount })),
    })
    showToast(`已保存：酒水 ${bpPct(rateBp)}% · 充卡 ${bpPct(topupRateBp)}%`)
    await loadShopRules()
    refreshMenu().catch(() => {}) // 点单页酒名下面"提成 8%"那行跟着变
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
/**
 * 0.6.7 改一款酒的固定提成（只有店主）：amountYuan 是每瓶提多少元，传 null 是去掉这款的固定提成。
 * 后端是整表替换、每存一次是一版新规则：先取最新的规则，只动这一款，两个比例、别的酒款、团购套餐原样带回。成了回真
 */
export async function shopSetSpecial(productId: number, amountYuan: any, okMsg: string) {
  if (live.busy) return false
  const del = amountYuan == null
  const v = Number(amountYuan)
  if (!productId) { showToast('请选一款酒', true); return false }
  if (!del && (String(amountYuan).trim() === '' || !(v >= 0))) { showToast('请填每瓶提多少元', true); return false }
  live.busy = true
  try {
    const r = (await Api.getPerfRule().catch(() => null)) || box().rule
    if (!r) { showToast('提成规则没取到，再试一次', true); return false }
    const products = (r.products || []).filter((p: any) => p.productId !== productId).map((p: any) => ({ productId: p.productId, amount: p.amount }))
    if (!del) products.push({ productId, amount: fen(v) })
    await Api.saveShopPerfRule({
      rateBp: r.rateBp || 0, topupRateBp: r.topupRateBp || 0, products,
      groupons: (r.groupons || []).map((g: any) => ({ grouponId: g.grouponId, amount: g.amount })),
    })
    showToast(okMsg)
    await loadShopRules()
    refreshMenu().catch(() => {})
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
/** 保存充卡快捷档位（元）：整表替换，1 到 6 档，本金不重复。只有店主。成了回真，充值面板下次打开就是新的 */
export async function shopSavePresets(list: { principal: number; gift: number; tag?: string }[], okMsg: string) {
  if (live.busy) return false
  if (list.length < 1 || list.length > 6) { showToast('快捷档位 1 到 6 档', true); return false }
  const seen: Record<string, boolean> = {}
  for (const p of list) {
    if (!(p.principal >= 1)) { showToast('充值本金至少 1 元', true); return false }
    if (p.gift < 0) { showToast('赠送不能是负数', true); return false }
    if ((p.tag || '').trim().length > 6) { showToast('短标最多 6 个字', true); return false }
    if (seen[String(fen(p.principal))]) { showToast('这个本金已经有一档了', true); return false }
    seen[String(fen(p.principal))] = true
  }
  live.busy = true
  try {
    await Api.saveMemberPresets(list.map((p) => ({
      principal: fen(p.principal),
      gift: fen(p.gift || 0),
      tag: (p.tag || '').trim(),
      giftCoupons: Array.isArray((p as any).giftCoupons)
        ? (p as any).giftCoupons.map((c: any) => ({
            productId: Number(c.productId),
            productName: String(c.productName || ''),
            quantity: Math.max(1, Number(c.quantity || 1)),
            validDays: Math.max(0, Number(c.validDays || 0)),
          }))
        : [],
    })))
    showToast(okMsg)
    box().presets = (await Api.getMemberPresets()).map(presetOf)
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
/** 充值面板用的快捷档位（元）。取不到（老后端、没权限、断网）就退回原来写死的四档，不弹提示 */
export const PRESET_FALLBACK = [{ principal: 200, gift: 0 }, { principal: 500, gift: 0 }, { principal: 1000, gift: 0 }, { principal: 2000, gift: 0 }]
export async function memberPresets() {
  try {
    const l = (await Api.getMemberPresets()).map(presetOf).filter((p) => p.principal > 0)
    return l.length ? l : PRESET_FALLBACK
  } catch (e) { return PRESET_FALLBACK }
}

// ---------- 5) 0.6.7 常用签单人白名单 ----------
const signerOf = (x: any) => ({ id: x.id, name: x.name || '' })
export async function loadShopSigners() {
  if (!shopCan()) return
  try { box().signers = (await Api.getSignerList()).map(signerOf) } catch (e) { fail(e) }
}
/** 加一个常用签单人：1 到 16 个字、不重名、最多 50 个（后端也拦）。成了回真 */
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
/** 签单挂账弹层用的常用签单人（能收钱的人都能读）。取不到（老后端、没权限、断网）就是空的，不弹提示 */
export async function creditSignerChips() {
  try { return (await Api.getSignerList()).map(signerOf).filter((x: any) => x.name) } catch (e) { return [] }
}

// ---------- 6) 0.6.7 开台例送 ----------
const giftOf = (g: any) => ({ enabled: !!g.enabled, productId: g.productId || 0, productName: g.productName || '', quantity: g.quantity || 1, areaIds: (g.areaIds || []).slice() })
/** 开弹层之前取齐：例送的配置、酒单（挑送哪一款）、区域（挑生效范围）。取到了回真 */
export async function loadShopOpenGift() {
  if (!shopCan()) return false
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
/** 保存开台例送。开着的时候必须选了酒；数量 1 到 20；areaIds 空是全店。成了回真 */
export async function shopSaveOpenGift(f: { enabled: boolean; productId: number; quantity: number; areaIds: number[] }) {
  if (live.busy) return false
  const q = Math.round(Number(f.quantity) || 0)
  if (f.enabled && !f.productId) { showToast('请选例送的酒', true); return false }
  if (!(q >= 1 && q <= 20)) { showToast('数量 1 到 20', true); return false }
  live.busy = true
  try {
    await Api.saveOpenGift({ enabled: !!f.enabled, productId: f.productId || null, quantity: q, areaIds: f.areaIds || [] })
    const p = box().products.find((x: any) => x.id === f.productId)
    showToast(f.enabled ? `开台例送已开：${p ? p.name : ''} ×${q}` : '开台例送已关', !f.enabled)
    box().openGift = giftOf(await Api.getOpenGift())
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

// ---------- 7) 0.9.0 #5 按岗位设置可赠送商品范围 ----------
export async function shopSavePositionGiftProducts(positionId: number, productIds: number[] | null) {
  if (live.busy || !positionId) return false
  live.busy = true
  try {
    await Api.savePositionGiftProducts(positionId, productIds)
    await loadShopStaff()
    showToast(productIds == null ? '已设为全店商品可赠' : `已保存 ${productIds.length} 款可赠商品`)
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

// ---------- 0.9.3 #12 支付方式计提（门店六个开关，只有店主能改）----------
// 老板 2026-12-16 拍板的默认：微信、支付宝、现金、团购算业绩；会员本金、会员赠送不算（免得充卡和扣卡同一笔钱算两次）。
// 后端还没接（取不到）时按这个默认显示、不让存（payCommReady 为假）
export const PAY_COMM_DEFAULT = { wx: true, ali: true, cash: true, groupon: true, memberPrincipal: false, memberGift: false }
export const PAY_COMM_KEYS = ['wx', 'ali', 'cash', 'groupon', 'memberPrincipal', 'memberGift'] as const
const payCommOf = (r: any) => {
  const o: any = {}
  PAY_COMM_KEYS.forEach((k) => { o[k] = r && typeof r[k] === 'boolean' ? r[k] : (PAY_COMM_DEFAULT as any)[k] })
  return o
}
export async function loadPayCommission() {
  if (!shopCan()) return
  const s = box()
  try {
    s.payComm = payCommOf(await Api.getPayCommission())
    s.payCommReady = true
  } catch (e) {
    s.payComm = payCommOf(null)
    s.payCommReady = false
  }
}
export const payCommRid = ridKeeper()
/** 存六个开关（只有店主；后端照样拦）。只影响以后新结清的单，历史单按结清那一刻冻结的规则不变。成了回真 */
export async function shopSavePayCommission(v: Record<string, boolean>) {
  if (live.busy) return false
  if (!shopIsOwner()) { showToast('只有店主能改支付方式计提', true); return false }
  if (!box().payCommReady) { showToast('后端还没接上支付方式计提，暂时存不了', true); return false }
  live.busy = true
  try {
    await Api.savePayCommission(payCommOf(v), payCommRid.get())
    payCommRid.done()
    showToast('已保存支付方式计提：只影响以后新结清的单')
    await loadPayCommission()
    return true
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) payCommRid.done(); fail(e); return false } finally { live.busy = false }
}

// ---------- 0.9.5 #9 手机端改岗位权限 ----------
const POS_FLAGS = ['canCash', 'canStoreWineDirect', 'canAuditWine', 'canViewAllWine', 'canVoid', 'canRefund', 'canGift', 'canShift', 'canSeeSales', 'canSeeBooks', 'canPromo', 'canAdmin'] as const
/**
 * 改一个岗位的权限开关：先重取这个岗位最新的全部字段，合上 patch（只认上面几样开关和 giftLimited、giftCap、discountFloor、name），
 * 整条交给后端（position-update 是整条覆盖）；可赠送商品清单后端保留原样。成了重取员工和岗位、提示已保存，回 true。
 * 谁能改、能开到多大由后端拦（不能改自己所在的岗位、不能开出比自己大的权限），拦了照它的话提示。giftCap 是分
 */
export async function saveShopPositionPerms(posId: number, patch: Partial<Api.ShopPosition>) {
  if (!shopCan() || live.busy) return false
  live.busy = true
  try {
    const cur: any = (await Api.getShopPositions()).find((p: any) => p.id === posId)
    if (!cur) { showToast('这个岗位已经不在了，刷新后再看', true); return false }
    const m: any = { ...cur, ...patch }
    const giftLimited = m.giftLimited != null ? !!m.giftLimited : m.giftCap != null
    const body: Api.ShopPositionUpdateBody = {
      id: posId, name: String(m.name || cur.name),
      canVoid: !!m.canVoid, canGift: !!m.canGift, giftLimited, giftCap: giftLimited ? (m.giftCap != null ? m.giftCap : null) : null,
      discountFloor: m.discountFloor != null ? m.discountFloor : 100,
      canRefund: !!m.canRefund, canShift: !!m.canShift, canCash: m.canCash !== false,
      canStoreWineDirect: m.canStoreWineDirect !== false,
      canAuditWine: m.canAuditWine != null ? !!m.canAuditWine : !!m.canAdmin,
      canViewAllWine: m.canViewAllWine !== false,
      canSeeSales: !!m.canSeeSales, canSeeBooks: !!m.canSeeBooks, canPromo: !!m.canPromo, canAdmin: !!m.canAdmin,
    }
    await Api.updateShopPosition(body)
    showToast(`${body.name} 的权限已保存，马上生效`)
    // 改的是自己所在的岗位（后端一般会拦）：过一会儿重取"我是谁"，按新权限显示
    if ((me as any).positionId === posId) markStale()
    try {
      const [staffs, positions] = await Promise.all([Api.getShopStaffs(), Api.getShopPositions()])
      setStaffs(staffs, positions)
    } catch (e) {}
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
export const shopPositionFlags = POS_FLAGS

// ---------- 1.0.6 Batch 3 & 4：不限数量充值方案、礼品券模板、会员列表/等级、限时折扣活动 ----------
const planOf = (p: any) => ({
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

const couponTplOf = (t: any) => ({
  id: t.id,
  name: t.name || '',
  couponType: t.couponType === 2 ? 2 : 1,
  totalStock: t.totalStock != null ? Number(t.totalStock) : 999999,
  issuedCount: Number(t.issuedCount || 0),
  faceValue: t.faceValue != null ? yuan(t.faceValue) : 0,
  productId: t.productId || null,
  productName: t.productName || '',
  items: Array.isArray(t.items) ? t.items.map((x: any) => ({ productId: Number(x.productId), productName: String(x.productName || ''), quantity: Math.max(1, Number(x.quantity || 1)) })) : [],
  itemLimitMode: Number(t.itemLimitMode || 0),
  itemLimitJson: t.itemLimitJson || '',
  validMode: Number(t.validMode || 2),
  validStart: t.validStart || '',
  validEnd: t.validEnd || '',
  delayValue: Number(t.delayValue || 0),
  delayUnit: Number(t.delayUnit || 1),
  validDays: Number(t.validDays != null ? t.validDays : 30),
  thresholdMode: Number(t.thresholdMode || 0),
  thresholdAmount: t.thresholdAmount != null ? yuan(t.thresholdAmount) : 0,
  maxPerTable: t.maxPerTable != null ? Number(t.maxPerTable) : 99,
  areaMode: Number(t.areaMode || 0),
  areaIds: Array.isArray(t.areaIds) ? t.areaIds.slice() : [],
  allowScan: t.allowScan !== false,
  allowWaiter: t.allowWaiter !== false,
  allowCashier: t.allowCashier !== false,
  usageNote: t.usageNote || '',
  enabled: t.enabled !== false,
})

export async function shopSavePlans(list: any[], okMsg: string) {
  if (live.busy) return false
  if (!shopIsOwner()) { showToast('充值方案仅店主可修改', true); return false }
  if (!list.length) { showToast('至少保留 1 个充值方案', true); return false }
  live.busy = true
  try {
    const payload: Api.MemberPlan[] = list.map((p: any) => ({
      name: String(p.name || '').trim(),
      presetType: p.presetType === 2 ? 2 : 1,
      principal: p.presetType === 2 ? 0 : fen(Number(p.principal) || 0),
      gift: p.presetType === 2 ? 0 : fen(Math.max(0, Number(p.gift) || 0)),
      minAmount: p.presetType === 2 ? fen(Math.max(0, Number(p.minAmount) || 0)) : 0,
      maxAmount: p.presetType === 2 && p.maxAmount != null && String(p.maxAmount).trim() !== '' ? fen(Math.max(0, Number(p.maxAmount) || 0)) : null,
      giftRateBp: p.presetType === 2 ? Math.max(0, Math.round(Number(p.giftRateBp) || 0)) : 0,
      giftPoints: p.presetType === 2 ? 0 : Math.max(0, Math.round(Number(p.giftPoints) || 0)),
      pointsRateBp: p.presetType === 2 ? Math.max(0, Math.round(Number(p.pointsRateBp) || 0)) : 0,
      allowCashier: p.allowCashier !== false,
      allowWaiter: p.allowWaiter !== false,
      allowMember: p.allowMember !== false,
      tag: String(p.tag || '').trim(),
      giftCoupons: Array.isArray(p.giftCoupons) ? p.giftCoupons : [],
      giftTemplates: Array.isArray(p.giftTemplates)
        ? p.giftTemplates.map((gt: any) => ({ templateId: Number(gt.templateId), quantity: Math.max(1, Number(gt.quantity || 1)) }))
        : [],
    }))
    await Api.saveMemberPlans(payload)
    showToast(okMsg)
    const [plans, presets] = await Promise.all([Api.getMemberPlans().catch(() => []), Api.getMemberPresets().catch(() => [])])
    box().plans = (plans || []).map(planOf)
    box().presets = (presets || []).map(presetOf)
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

export async function memberPlans() {
  try {
    const l = (await Api.getMemberPlans()).map(planOf)
    return l.length ? l : PRESET_FALLBACK.map((x, i) => ({ ...x, name: `第 ${i + 1} 档`, presetType: 1, minAmount: 0, maxAmount: null, giftRateBp: 0, giftPoints: 0, pointsRateBp: 0, allowCashier: true, allowWaiter: true, allowMember: true, tag: '', giftCoupons: [], giftTemplates: [] }))
  } catch (e) {
    return (await memberPresets()).map((x: any, i: number) => ({ ...x, name: x.tag || `第 ${i + 1} 档`, presetType: 1, minAmount: 0, maxAmount: null, giftRateBp: 0, giftPoints: 0, pointsRateBp: 0, allowCashier: true, allowWaiter: true, allowMember: true, giftTemplates: [] }))
  }
}

export async function shopSaveCouponTemplate(f: any) {
  if (live.busy) return false
  if (!shopIsOwner()) { showToast('礼品券仅店主可管理', true); return false }
  const name = String(f.name || '').trim()
  if (!name) { showToast('请填写礼品券名称', true); return false }
  live.busy = true
  try {
    const body: Api.CouponTemplate = {
      id: f.id || undefined,
      name,
      couponType: f.couponType === 2 ? 2 : 1,
      totalStock: Math.max(1, Math.round(Number(f.totalStock) || 999999)),
      faceValue: f.couponType === 2 ? fen(Math.max(0, Number(f.faceValue) || 0)) : 0,
      productId: f.couponType === 1 && f.productId ? Number(f.productId) : null,
      items: f.couponType === 1 && Array.isArray(f.items) && f.items.length
        ? f.items.map((x: any) => ({ productId: Number(x.productId), productName: String(x.productName || ''), quantity: Math.max(1, Number(x.quantity || 1)) }))
        : undefined,
      itemLimitMode: Number(f.itemLimitMode || 0),
      itemLimitJson: f.itemLimitJson || undefined,
      validMode: Number(f.validMode || 2),
      validStart: f.validStart || null,
      validEnd: f.validEnd || null,
      delayValue: Math.max(0, Math.round(Number(f.delayValue) || 0)),
      delayUnit: Number(f.delayUnit || 1),
      validDays: Math.max(1, Math.round(Number(f.validDays) || 30)),
      thresholdMode: Number(f.thresholdMode || 0),
      thresholdAmount: f.thresholdMode ? fen(Math.max(0, Number(f.thresholdAmount) || 0)) : 0,
      maxPerTable: Math.max(1, Math.round(Number(f.maxPerTable) || 99)),
      areaMode: Number(f.areaMode || 0),
      areaIds: f.areaMode === 1 && Array.isArray(f.areaIds) ? f.areaIds : [],
      allowScan: f.allowScan !== false,
      allowWaiter: f.allowWaiter !== false,
      allowCashier: f.allowCashier !== false,
      usageNote: String(f.usageNote || '').trim(),
      enabled: f.enabled !== false,
    }
    await Api.saveCouponTemplate(body)
    showToast(f.id ? `已更新礼券「${name}」` : `已新建礼券「${name}」`)
    box().couponTemplates = (await Api.getCouponTemplates()).map(couponTplOf)
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

export async function shopToggleCouponTemplate(id: number, enabled: boolean, name: string) {
  if (live.busy || !shopIsOwner()) return false
  live.busy = true
  try {
    await Api.toggleCouponTemplate(id, enabled)
    showToast(enabled ? `已启用礼券「${name}」` : `已停用礼券「${name}」`, !enabled)
    box().couponTemplates = (await Api.getCouponTemplates()).map(couponTplOf)
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

export async function loadShopMembers(q?: string) {
  if (!live.on || !shopMemberOn()) return
  const who = whoNow()
  const s = box()
  try {
    const [cards, levels] = await Promise.all([
      Api.getMemberCards(q || undefined),
      Api.getMemberLevels().catch(() => []),
    ])
    if (who !== whoNow() || !live.on) return
    s.members = (cards || []).map((c: any) => ({
      id: c.id,
      phone: c.phone || '',
      phoneTail: c.phoneTail || '',
      cardNo: c.cardNo || '',
      name: c.name || '',
      principal: yuan(c.principalBalance),
      gift: yuan(c.giftBalance),
      balance: yuan(c.balance),
      totalTopup: yuan(c.totalTopup),
      totalSpend: yuan(c.totalSpend || 0),
      points: Number(c.points || 0),
      levelCode: c.levelCode || 'V0',
      priceType: c.priceType != null ? Number(c.priceType) : null,
      discountRate: c.discountRate != null ? Number(c.discountRate) : 100,
      status: c.status != null ? Number(c.status) : 0,
    }))
    s.memberLevels = (levels || []).map((lv: any) => ({
      id: lv.id,
      levelCode: lv.levelCode || 'V0',
      name: lv.name || lv.levelCode || 'V0',
      sort: Number(lv.sort || 0),
      upgradeMode: Number(lv.upgradeMode || 0),
      upgradeThreshold: yuan(lv.upgradeThreshold || 0),
      priceType: Number(lv.priceType || 0),
      discountRate: lv.discountRate != null ? Number(lv.discountRate) : 100,
      enabled: lv.enabled !== false,
    }))
    s.membersReady = true
  } catch (e) { fail(e) }
}

export async function shopSaveMemberLevels(levels: any[]) {
  if (live.busy || !shopIsOwner()) return false
  live.busy = true
  try {
    const payload: Api.MemberLevel[] = levels.map((lv: any, idx: number) => ({
      levelCode: String(lv.levelCode || `V${idx}`).toUpperCase(),
      name: String(lv.name || lv.levelCode || `V${idx}`).trim(),
      sort: idx,
      upgradeMode: Number(lv.upgradeMode || 0),
      upgradeThreshold: fen(Math.max(0, Number(lv.upgradeThreshold) || 0)),
      priceType: Number(lv.priceType || 0),
      discountRate: Math.max(10, Math.min(100, Math.round(Number(lv.discountRate) || 100))),
      enabled: lv.enabled !== false,
    }))
    await Api.saveMemberLevels(payload)
    showToast('会员等级规则已保存')
    await loadShopMembers()
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

export async function shopDeleteMemberLevel(levelCode: string) {
  if (live.busy || !shopIsOwner()) return false
  const code = String(levelCode || '').trim().toUpperCase()
  if (!code || code === 'V0') { showToast('V0 为基础默认等级不可删除', true); return false }
  live.busy = true
  try {
    await Api.deleteMemberLevel(code)
    showToast(`已删除等级 ${code}`)
    await loadShopMembers()
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

const shopCouponIssueRid = ridKeeper()
let lastCouponIssueKey = ''

export async function shopIssueMemberCoupons(body: { cardId?: number; cardIds?: number[]; items: { templateId: number; quantity: number }[]; reason?: string }) {
  if (live.busy || !shopCan()) return false
  const cleanItems = (body.items || []).filter((x) => x && x.templateId > 0 && x.quantity > 0)
  const targetIds = Array.isArray(body.cardIds) && body.cardIds.length
    ? Array.from(new Set(body.cardIds.map((x) => Number(x)).filter((n) => n > 0))).sort((a, b) => a - b)
    : (body.cardId ? [Number(body.cardId)] : [])
  if (!targetIds.length || !cleanItems.length) { showToast('请先选择会员与礼券', true); return false }
  const rsn = body.reason && body.reason.trim() ? body.reason.trim() : ''
  const key = `${targetIds.join(',')}:${cleanItems.map((x) => `${x.templateId}x${x.quantity}`).sort().join(',')}:${rsn}`
  if (key !== lastCouponIssueKey) { shopCouponIssueRid.done(); lastCouponIssueKey = key }
  live.busy = true
  try {
    const cnt = await Api.issueMemberCoupons({
      cardId: targetIds.length === 1 ? targetIds[0] : undefined,
      cardIds: targetIds.length > 1 ? targetIds : undefined,
      items: cleanItems,
      reason: rsn || undefined,
      requestId: shopCouponIssueRid.get(),
    })
    shopCouponIssueRid.done()
    lastCouponIssueKey = ''
    showToast(targetIds.length > 1 ? `已批量向 ${targetIds.length} 位会员发券共 ${cnt} 张` : `已成功发券 ${cnt} 张`)
    const latestTpls = await Api.getCouponTemplates().catch(() => null)
    if (latestTpls) box().couponTemplates = latestTpls.map(couponTplOf)
    return true
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) { shopCouponIssueRid.done(); lastCouponIssueKey = '' }
    fail(e)
    return false
  } finally { live.busy = false }
}

export async function shopUpdateMemberCard(body: { cardId: number; name?: string; phone?: string; levelCode?: string; priceType?: number; discountRate?: number; status?: number }, q?: string) {
  if (live.busy || !shopCan()) return false
  live.busy = true
  try {
    await Api.updateMemberCard(body)
    showToast('会员资料已更新')
    await loadShopMembers(q)
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

export async function shopAdjustMemberPoints(body: { cardId: number; delta: number; reason?: string }, q?: string) {
  if (live.busy || !shopCan()) return false
  if (!body.delta) { showToast('请输入非零积分变动值', true); return false }
  live.busy = true
  try {
    await Api.adjustMemberPoints(body)
    showToast(`积分已${body.delta > 0 ? '增加 +' : '扣减 '}${body.delta}`)
    await loadShopMembers(q)
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

const shopMemberTopupRid = ridKeeper()
let lastShopTopupKey = ''
const shopMemberConsumeRid = ridKeeper()
let lastShopConsumeKey = ''

export async function shopCreateMember(body: { phone: string; name?: string; cardNo?: string; levelCode?: string; priceType?: number; discountRate?: number }, q?: string) {
  if (live.busy || !shopCan()) return false
  const ph = String(body.phone || '').trim()
  if (!/^1\d{10}$/.test(ph)) { showToast('请填完整的 11 位手机号', true); return false }
  live.busy = true
  try {
    const cn = body.cardNo && body.cardNo.trim() ? body.cardNo.trim() : undefined
    await Api.createMemberCard({ ...body, phone: ph, cardNo: cn })
    showToast('已新增会员')
    await loadShopMembers(q)
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

export async function shopTopupMemberCard(body: { cardId: number; principalYuan: number; giftYuan?: number; payMethod: number }, q?: string) {
  if (live.busy || !shopCan()) return false
  if (!(body.principalYuan >= 1)) { showToast('充值本金至少 1 元', true); return false }
  if (body.giftYuan != null && body.giftYuan < 0) { showToast('赠送金额不能为负数', true); return false }
  const pFen = fen(body.principalYuan)
  const gFen = body.giftYuan && body.giftYuan > 0 ? fen(body.giftYuan) : 0
  const key = `${body.cardId}:${pFen}:${gFen}:${body.payMethod}`
  if (key !== lastShopTopupKey) { shopMemberTopupRid.done(); lastShopTopupKey = key }
  live.busy = true
  try {
    await Api.memberTopup({
      cardId: body.cardId,
      principal: pFen,
      gift: gFen > 0 ? gFen : undefined,
      payMethod: body.payMethod,
      requestId: shopMemberTopupRid.get(),
    })
    shopMemberTopupRid.done()
    lastShopTopupKey = ''
    showToast(`充值成功 ${fmt(body.principalYuan)}${body.giftYuan && body.giftYuan > 0 ? ' · 送 ' + fmt(body.giftYuan) : ''}`)
    await loadShopMembers(q)
    return true
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) { shopMemberTopupRid.done(); lastShopTopupKey = '' }
    fail(e)
    return false
  } finally { live.busy = false }
}

export async function shopManualConsumeMember(body: { cardId: number; amountYuan: number; reason?: string }, q?: string) {
  if (live.busy || !shopCan()) return false
  if (!(body.amountYuan > 0)) { showToast('扣减金额须大于 0', true); return false }
  const amtFen = fen(body.amountYuan)
  const rsn = body.reason && body.reason.trim() ? body.reason.trim() : ''
  const key = `${body.cardId}:${amtFen}:${rsn}`
  if (key !== lastShopConsumeKey) { shopMemberConsumeRid.done(); lastShopConsumeKey = key }
  live.busy = true
  try {
    await Api.manualConsumeMember({
      cardId: body.cardId,
      amount: amtFen,
      reason: rsn || undefined,
      requestId: shopMemberConsumeRid.get(),
    })
    shopMemberConsumeRid.done()
    lastShopConsumeKey = ''
    showToast(`已扣减余额 ${fmt(body.amountYuan)}`)
    await loadShopMembers(q)
    return true
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) { shopMemberConsumeRid.done(); lastShopConsumeKey = '' }
    fail(e)
    return false
  } finally { live.busy = false }
}

export async function loadShopPromos() {
  if (!live.on || !shopCanPromo()) return
  const who = whoNow()
  const s = box()
  try {
    const [promos, cats, products] = await Promise.all([
      Api.getPromoList(),
      s.menuReady ? Promise.resolve(null) : Api.getCategories(),
      s.menuReady ? Promise.resolve(null) : Api.getProducts(),
    ])
    if (who !== whoNow() || !live.on) return
    if (cats && products) setMenu(cats, products)
    s.promos = promos || []
    s.promosReady = true
  } catch (e) { fail(e) }
}

export async function shopSavePromo(body: Api.PromoSaveBody) {
  if (live.busy || !shopCanPromo()) return false
  if (!String(body.name || '').trim()) { showToast('请填写活动名称', true); return false }
  live.busy = true
  try {
    if (body.id) {
      await Api.updatePromo(body)
      showToast(`已更新折扣活动「${body.name}」`)
    } else {
      await Api.createPromo(body)
      showToast(`已新建折扣活动「${body.name}」`)
    }
    await loadShopPromos()
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

export async function shopEnablePromo(id: number, enabled: boolean, name: string) {
  if (live.busy || !shopCanPromo()) return false
  live.busy = true
  try {
    await Api.enablePromo(id, enabled)
    showToast(enabled ? `已启用「${name}」` : `已停用「${name}」`, !enabled)
    await loadShopPromos()
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

export async function shopDeletePromo(id: number, name: string) {
  if (live.busy || !shopCanPromo()) return false
  live.busy = true
  try {
    await Api.deletePromo(id)
    showToast(`已删除「${name}」`, true)
    await loadShopPromos()
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
