// @ts-nocheck
// 【v62 真数据层 · 手机管店】0.6.6「更多 → 门店管理」四件套：员工与岗位、酒单与沽清、桌台与低消、提成与充卡档。
// 界面在 views/Shop*View.vue、overlays/Shop*Sheet.vue，开页面开弹层的函数在 logic/shop63.ts。
// 取回来的东西放在 state.shop 里（金额照别处的规矩换成"元"；提交时用 fen() 换回分）。写操作做完一律重新取数，不自己改 state 里的数。
// 谁能用：店主，或者岗位开了"后台管理"的人（后端 BarRoles.ADMIN）；提成规则、充卡档位只有店主能改（BarRoles.OWNER）。后端照样拦，拦了就照它的话提示。
import * as Api from '@/api/bar'
import { me } from '@/utils/session'
import { state, fmt, showToast } from '../core'
import { fail, fen, live, whoNow, yuan } from './shared'
import { refreshMenu, refreshStaff, refreshTables } from './tables'

// ---------- 谁能看、谁能改 ----------
/** 能不能进门店管理：店主或有"后台管理"的人（平台进店只读的不给） */
export const shopCan = () => live.on && !me.readOnly && (!!me.owner || !!me.perms.canAdmin)
/** 是不是店主：提成规则、充卡档位只有店主能改 */
export const shopIsOwner = () => live.on && !me.readOnly && !!me.owner
/** 这家店开没开通业绩提成、会员储值 */
export const shopPerfOn = () => me.modules.includes('perf')
export const shopMemberOn = () => me.modules.includes('member')
/** 充卡档位能不能读：要开通会员，并且这个人能经手现金（后端的口径） */
export const shopPresetReadable = () => shopMemberOn() && (me.perms as any).canCash !== false

/** state.shop：门店管理这几页的数。换了账号整个重来 */
function box() {
  if (!state.shop || state.shop.who !== whoNow()) {
    state.shop = { who: whoNow(), staffs: [], positions: [], cats: [], products: [], areas: [], tables: [], rule: null, presets: [], staffReady: false, menuReady: false, tablesReady: false, rulesReady: false }
  }
  return state.shop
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
  s.positions = positions.map((p) => ({ id: p.id, name: p.name, canCash: p.canCash !== false, canBooks: !!p.canSeeBooks, canRefund: !!p.canRefund, assignable: p.assignable !== false }))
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
  s.products = products.map((p) => ({ id: p.id, name: p.name, catId: p.categoryId, cat: catName[p.categoryId] || '', price: yuan(p.price), soldOut: p.status === 1, off: p.status === 2, _raw: p }))
  s.menuReady = true
}
function setTables(areas: any[], tables: any[]) {
  const s = box()
  const areaName: Record<number, string> = {}
  areas.forEach((a) => { areaName[a.id] = a.name })
  s.areas = areas.map((a) => ({ id: a.id, name: a.name }))
  s.tables = tables.map((t) => ({ id: t.id, no: t.no, areaId: t.areaId, area: areaName[t.areaId] || '', seats: t.seats, minSpend: yuan(t.minSpend), off: t.status === 1, _raw: t }))
  s.tablesReady = true
}
const presetOf = (p: any) => ({ principal: yuan(p.principal), gift: yuan(p.gift) })

/** 进「更多」页时取一遍四块砖上的小字要的数（几人在职、几张低消桌、比例和档位）。取不到的那一块就空着，不弹提示 */
export async function refreshShopHome() {
  if (!shopCan()) return
  const s = box()
  const [staffs, positions, areas, tables, rule, presets] = await Promise.all([
    Api.getShopStaffs().catch(() => null), Api.getShopPositions().catch(() => null),
    Api.getAreas().catch(() => null), Api.getTables().catch(() => null),
    shopPerfOn() ? Api.getPerfRule().catch(() => null) : Promise.resolve(null),
    shopPresetReadable() ? Api.getMemberPresets().catch(() => null) : Promise.resolve(null),
  ])
  if (s !== state.shop) return // 等数的时候换了账号
  if (staffs && positions) setStaffs(staffs, positions)
  if (areas && tables) setTables(areas, tables)
  if (rule) s.rule = rule
  if (presets) s.presets = presets.map(presetOf)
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
  try {
    const [cats, products] = await Promise.all([Api.getCategories(), Api.getProducts()])
    setMenu(cats, products)
    // 每款酒下面那行小字"全店 8%"／"单瓶定提 ¥80"：开通了业绩提成才有，照现在的规则写
    const s = box()
    if (shopPerfOn() && !s.rule) s.rule = await Api.getPerfRule().catch(() => null)
  } catch (e) { fail(e) }
}
export async function loadShopTables() {
  if (!shopCan()) return
  try {
    const [areas, tables] = await Promise.all([Api.getAreas(), Api.getTables()])
    setTables(areas, tables)
  } catch (e) { fail(e) }
}
export async function loadShopRules() {
  if (!shopCan()) return
  const s = box()
  try {
    // 没开通的那一半不去取（界面上写"未开通"），不报错
    if (shopPerfOn()) s.rule = await Api.getPerfRule()
    if (shopPresetReadable()) s.presets = (await Api.getMemberPresets()).map(presetOf)
  } catch (e) { fail(e) }
  s.rulesReady = true
}
/** 一款酒下面那行提成的小字（照母本的写法）。没开通业绩提成、还没设规则的不写 */
export function shopCommNote(productId: number) {
  const r = state.shop && state.shop.rule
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
/** 上新酒、改酒：名称、售价（元）、分类。改价只影响以后新下的单（后端的规矩）。成了回真 */
export async function shopSaveDrink(f: { id?: number; name: string; price: any; catId: number }) {
  if (live.busy) return false
  const name = (f.name || '').trim(), price = Number(f.price)
  if (!name) { showToast('请填酒品名称', true); return false }
  if (!(price >= 0) || String(f.price).trim() === '') { showToast('请填售价', true); return false }
  if (!f.catId) { showToast('请选分类', true); return false }
  live.busy = true
  try {
    if (f.id) {
      // 先取这款酒现在的样子再整条回写：打开弹层这段时间里吧台要是把它沽清了，不能拿旧的状态盖回去
      const old = (await Api.getShopProduct(f.id).catch(() => null)) || (box().products.find((x: any) => x.id === f.id) || {})._raw
      if (!old) { showToast('这款酒已经不在酒单上了', true); return false }
      // 整条写回去：英文名、图、规格、口味、状态、排序都照原样带上，只换名称、售价、分类
      await Api.updateShopProduct({ id: old.id, categoryId: f.catId, name, price: fen(price), enName: old.enName || undefined, picUrl: old.picUrl || undefined, costPrice: old.costPrice == null ? undefined : old.costPrice, specs: old.specs || undefined, flavor: old.flavor || undefined, tone: old.tone || undefined, strength: old.strength || undefined, sweetness: old.sweetness || undefined, freshness: old.freshness || undefined, isNew: !!old.isNew, status: old.status, sort: old.sort || 0 })
      showToast(`已更新《${name}》售价 ${fmt(price)}`)
    } else {
      await Api.createShopProduct({ categoryId: f.catId, name, price: fen(price) })
      showToast(`《${name}》已上架，点单页立即可点`)
    }
    await loadShopMenu()
    refreshMenu().catch(() => {})
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

// ---------- 3) 桌台与包厢低消 ----------
/** 改一张桌的默认低消（元，0 是不设）。成了回真；桌台页跟着重取 */
export async function shopSaveTableMin(tableId: number, minYuan: any) {
  if (live.busy) return false
  const t = box().tables.find((x: any) => x.id === tableId)
  if (!t) return false
  const v = Math.max(0, Number(minYuan) || 0)
  live.busy = true
  try {
    // 先取这张桌现在的样子再整条回写（道理同改酒）
    const r = (await Api.getShopTable(tableId).catch(() => null)) || t._raw
    await Api.updateShopTable({ id: r.id, areaId: r.areaId, no: r.no, seats: r.seats, status: r.status, minSpend: fen(v) })
    showToast(`${t.no} 低消已更新为 ${v > 0 ? fmt(v) : '无低消'}`)
    await loadShopTables()
    refreshTables().catch(() => {})
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}
/** 新增桌台：选区域、填桌号、座位数、低消（元）。桌码后端自己生成。成了回真 */
export async function shopAddTable(f: { areaId: number; no: string; seats: any; min: any }) {
  if (live.busy) return false
  const no = (f.no || '').trim().toUpperCase(), seats = Math.round(Number(f.seats) || 0), v = Math.max(0, Number(f.min) || 0)
  if (!f.areaId) { showToast('请选区域', true); return false }
  if (!no) { showToast('请填桌号', true); return false }
  if (!(seats >= 1 && seats <= 99)) { showToast('座位数填 1 到 99', true); return false }
  live.busy = true
  try {
    await Api.createShopTable({ areaId: f.areaId, no, seats, minSpend: fen(v) })
    const a = box().areas.find((x: any) => x.id === f.areaId)
    showToast(`已新增 ${a ? a.name + ' ' : ''}${no}（低消 ${fmt(v)}）· 桌码已就绪`)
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
/** 保存充卡快捷档位（元）：整表替换，1 到 6 档，本金不重复。只有店主。成了回真，充值面板下次打开就是新的 */
export async function shopSavePresets(list: { principal: number; gift: number }[], okMsg: string) {
  if (live.busy) return false
  if (list.length < 1 || list.length > 6) { showToast('快捷档位 1 到 6 档', true); return false }
  const seen: Record<string, boolean> = {}
  for (const p of list) {
    if (!(p.principal >= 1)) { showToast('充值本金至少 1 元', true); return false }
    if (p.gift < 0) { showToast('赠送不能是负数', true); return false }
    if (seen[String(fen(p.principal))]) { showToast('这个本金已经有一档了', true); return false }
    seen[String(fen(p.principal))] = true
  }
  live.busy = true
  try {
    await Api.saveMemberPresets(list.map((p) => ({ principal: fen(p.principal), gift: fen(p.gift || 0) })))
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
