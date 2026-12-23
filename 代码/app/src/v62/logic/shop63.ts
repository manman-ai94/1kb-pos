// @ts-nocheck
// 0.6.6 手机管店（门店管理四件套）的界面逻辑：开哪一页、开哪个弹层。照 6.3 母本的 renderShop*View()、open*Modal() 搬的名字。
// 只有真数据下才有（演示页不出现这一块）；取数、存数都在 live/shop.ts，这里不碰钱。
import * as L from '../live'
import { live } from '../live'
import { state, showToast, openOverlay } from '../core'

const ok = () => {
  if (!live.on) { showToast('门店管理：登录真账号以后才能用', true); return false }
  if (!L.shopCan()) { showToast('门店管理仅店主/店长可用', true); return false }
  return true
}
/** 「更多」页四块砖点开的：which 是 staff / menu / soldout / tables / rules。先切页，数取回来页面自己跟着变 */
export function openShopScreen(which, opts: any = null) {
  if (which === 'soldout') {
    if (!live.on) { showToast('商品估清：登录真账号以后才能用', true); return }
    state._soldoutReturnTo = (opts && opts.from) || null
    state.subScreen = 'shop_soldout'
    L.loadShopSoldout()
    return
  }
  if (which === 'members') {
    if (!live.on) { showToast('会员列表：登录真账号以后才能用', true); return }
    if (!L.shopMemberOn()) { showToast('这家店还没开通会员储值', true); return }
    state._shopMembersTab = (opts && opts.tab) || 'list'
    state.subScreen = 'shop_members'
    L.loadShopMembers()
    return
  }
  if (which === 'promos') {
    if (!live.on) { showToast('活动折扣：登录真账号以后才能用', true); return }
    if (!L.shopCanPromo()) { showToast('活动折扣需要店主或建优惠权限', true); return }
    state.subScreen = 'shop_promos'
    L.loadShopPromos()
    return
  }
  if (!ok()) return
  if (which === 'rules') state._shopRulesMode = (opts && opts.mode) || 'all'
  state.subScreen = 'shop_' + which
  if (which === 'staff') L.loadShopStaff()
  else if (which === 'menu') L.loadShopMenu()
  else if (which === 'recipe') L.loadShopRecipes()
  else if (which === 'time_window') L.loadShopTimeWindows()
  else if (which === 'tables') L.loadShopTables()
  else L.loadShopRules()
}

// 1) 员工与岗位
export function openAddStaffModal() { if (ok()) openOverlay('ShopStaffSheet', { mode: 'add' }) }
/** 重置密码：先出一个暗色弹层确认，确认了才调后端，新的临时密码只在这个弹层里显示 */
export function openResetStaffSheet(st) { if (ok() && st && !st.owner) openOverlay('ShopStaffSheet', { mode: 'reset', staffId: st.id, staffName: st.name, account: st.account }) }

// 2) 酒单与沽清：不带 id 是上新酒，带 id 是改这一款；productType=1 新建店内商品套餐
export function openEditDrinkModal(id, productType = 0) { if (ok()) openOverlay('ShopDrinkSheet', { drinkId: id || 0, productType: productType || 0 }) }

// 3) 桌台与低消
export function openEditTableMinModal(tableId) { if (ok()) openOverlay('ShopTableSheet', { mode: 'min', tableId }) }
export function openAddTableModal() { if (ok()) openOverlay('ShopTableSheet', { mode: 'add', tableId: 0 }) }

// 4) 充卡快捷档位：idx 是第几档（从 0 数），不带是新增。只有店主
export function openEditTopupTierModal(idx) {
  if (!ok()) return
  if (!L.shopIsOwner()) return showToast('充卡方案只有店主能改', true)
  openOverlay('ShopTierSheet', { idx: idx == null ? -1 : idx })
}

// 4b) 1.0.6 礼品券模板（商品券 / 代金券）：tplId 是 0 表示新建。只有店主
export function openCouponTemplateModal(tplId, defaultType) {
  if (!ok()) return
  if (!L.shopIsOwner()) return showToast('礼品券仅店主可管理', true)
  openOverlay('ShopCouponSheet', { tplId: tplId || 0, defaultType: defaultType || 1 })
}

// 0.6.7 高毛利单品固定提成：productId 是 0 就是新增（从酒单里挑一款），带 id 是改这一款。只有店主
export function openShopSpecialSheet(productId) {
  if (!ok()) return
  if (!L.shopIsOwner()) return showToast('提成规则只有店主能改', true)
  openOverlay('ShopSpecialSheet', { productId: productId || 0 })
}
// 0.6.7 常用签单人：先开弹层，名单取回来自己跟着变
export function openShopSignerSheet() {
  if (!ok()) return
  openOverlay('ShopSignerSheet', {})
  L.loadShopSigners()
}
// 0.6.7 开台例送：弹层里的选项要照取回来的配置摆，所以取齐了再开
export async function openShopOpenGiftSheet() {
  if (!ok()) return
  if (await L.loadShopOpenGift()) openOverlay('ShopOpenGiftSheet', {})
}
// 0.6.7 一桌一码：这张桌的桌贴码海报
export function openTablePosterSheet(tableId) { if (ok()) openOverlay('ShopTablePosterSheet', { tableId }) }
