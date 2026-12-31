// @ts-nocheck
// 0.6.6 手机管店（门店管理四件套）的界面逻辑：开哪一页、开哪个弹层。照 6.3 母本的 renderShop*View()、open*Modal() 搬的名字。
// 只有真数据下才有（演示页不出现这一块）；取数、存数都在 live/shop.ts，这里不碰钱。
import * as L from '../live'
import { live } from '../live'
import { state, showToast, openOverlay } from '../core'
import { shopNav, openSubShopScreen, openSubShopOverlay } from '../shopBridge'

const ok = (...mods) => {
  if (!live.on) { showToast('门店管理：登录真账号以后才能用', true); return false }
  if (mods.length ? !L.shopCanModule(...mods) : !L.shopCan()) { showToast('当前职位暂无此模块权限', true); return false }
  return true
}
const SCREEN_MODS = {
  staff: ['staff_mgr'],
  menu: ['goods'],
  category: ['category'],
  promo_goods: ['promo_goods'],
  recipe: ['recipe'],
  time_window: ['time_window'],
  tables: ['table_mgr', 'qr_order'],
  rules: ['voucher', 'topup'],
}
/** 管店页统一路由：高频商品估清留主包瞬开，其余 8 块管店页走 sub-shop 分包（preloadRule 后台预下，0 延时） */
export function openShopScreen(which, opts: any = null) {
  if (which === 'soldout') {
    if (!live.on) { showToast('商品沽清：登录真账号以后才能用', true); return }
    state._soldoutReturnTo = (opts && opts.from) || null
    state.subScreen = 'shop_soldout'
    L.loadShopSoldout()
    return
  }
  if (which === 'members') {
    if (!live.on) { showToast('会员列表：登录真账号以后才能用', true); return }
    const tab = (opts && opts.tab) || 'list'
    if (tab === 'levels') {
      if (!L.shopMemberOn() || !L.shopCanModule('member_card')) { showToast('当前职位无权查看会员等级设置', true); return }
    } else if (!L.shopIsOwner() && !L.shopPresetReadable()) {
      showToast('无权限查看会员列表或未开通会员储值', true)
      return
    }
    openSubShopScreen('shop_members', () => {
      const prev = state._shopMembersTab
      state._shopMembersTab = tab
      return () => { state._shopMembersTab = prev }
    })
    return
  }
  if (which === 'promos') {
    if (!live.on) { showToast('活动折扣：登录真账号以后才能用', true); return }
    if (!L.shopCanPromo()) { showToast('活动折扣需要店主或建优惠权限', true); return }
    openSubShopScreen('shop_promos')
    return
  }
  if (which === 'rules') {
    const mode = (opts && opts.mode) || 'all'
    if (mode === 'comm') {
      if (!live.on || !L.shopIsOwner()) { showToast('提成规则仅店主可管理', true); return }
    } else if (!ok('voucher', 'topup')) {
      return
    }
    openSubShopScreen('shop_rules', () => {
      const prev = state._shopRulesMode
      state._shopRulesMode = mode
      return () => { state._shopRulesMode = prev }
    })
    return
  }
  if (which === 'waiter_fixed') {
    if (!live.on || !L.shopIsOwner()) { showToast('提成规则仅店主可管理', true); return }
    openSubShopScreen('shop_waiter_fixed')
    return
  }
  const mods = SCREEN_MODS[which] || []
  if (!ok(...mods)) return
  openSubShopScreen('shop_' + which)
}

// 1) 员工与岗位
export function openAddStaffModal() { if (ok('staff_mgr')) openOverlay('ShopStaffSheet', { mode: 'add' }) }
/** 重置密码：先出一个暗色弹层确认，确认了才调后端，新的临时密码只在这个弹层里显示 */
export function openResetStaffSheet(st) { if (ok('staff_mgr') && st && !st.owner) openOverlay('ShopStaffSheet', { mode: 'reset', staffId: st.id, staffName: st.name, account: st.account }) }

// 2) 酒单与沽清：不带 id 是上新酒，带 id 是改这一款；productType=1 新建店内商品套餐
export function openEditDrinkModal(id, productType = 0) { if (ok('goods')) openOverlay('ShopDrinkSheet', { drinkId: id || 0, productType: productType || 0 }) }

// 3) 桌台与低消
export function openEditTableMinModal(tableId) { if (ok('table_mgr')) openOverlay('ShopTableSheet', { mode: 'min', tableId }) }
export function openAddTableModal() { if (ok('table_mgr')) openOverlay('ShopTableSheet', { mode: 'add', tableId: 0 }) }

// 4) 充卡快捷档位：idx 是第几档（从 0 数），不带是新增。只有店主
export function openEditTopupTierModal(idx) {
  if (!live.on || !L.shopIsOwner()) return showToast('充卡方案只有店主能改', true)
  openOverlay('ShopTierSheet', { idx: idx == null ? -1 : idx })
}

// 4b) 1.0.6 礼品券模板（商品券 / 代金券）：tplId 是 0 表示新建。仅支持 voucher 白名单
export function openCouponTemplateModal(tplId, defaultType) {
  if (!ok('voucher')) return
  openOverlay('ShopCouponSheet', { tplId: tplId || 0, defaultType: defaultType || 1 })
}

// 0.6.7 高毛利单品固定提成：productId 是 0 就是新增（从酒单里挑一款），带 id 是改这一款。只有店主
export function openShopSpecialSheet(productId) {
  if (!live.on || !L.shopIsOwner()) return showToast('提成规则只有店主能改', true)
  openOverlay('ShopSpecialSheet', { productId: productId || 0 })
}
// 0.6.7 常用签单人：先开弹层，名单取回来自己跟着变
export function openShopSignerSheet() {
  if (!ok('signer_mgr')) return
  openOverlay('ShopSignerSheet', {})
  L.loadShopSigners()
}
// 0.6.7 开台例送（v1.3.0 #15 随桌台管理迁入 sub-shop 弹窗宿主）：取齐配置再开，并全维度守卫退页/内栈切屏/切号竞态
let openingGift = false
let openGiftSeq = 0
export async function openShopOpenGiftSheet() {
  if (!ok('table_mgr', 'open_gift') || openingGift) return
  openingGift = true
  const wasInSubShop = !!(shopNav.pageMounted && shopNav.pageActive && !shopNav.exiting)
  const startOid = shopNav.ownerId
  const startScreen = shopNav.screen
  const startWho = L.whoNow()
  const startTab = state.tab
  const startSubScreen = state.subScreen
  try {
    if ((await L.loadShopOpenGift()) && live.on && L.shopCanModule('table_mgr', 'open_gift') && L.whoNow() === startWho) {
      if (wasInSubShop) {
        if (!shopNav.pageActive || shopNav.exiting || shopNav.ownerId !== startOid || shopNav.screen !== startScreen) return
      } else {
        if (shopNav.pageActive || state.tab !== startTab || state.subScreen !== startSubScreen) return
      }
      openSubShopOverlay('ShopOpenGiftSheet', { _seq: ++openGiftSeq })
    }
  } finally {
    openingGift = false
  }
}
// 0.6.7 一桌一码：这张桌的桌贴码海报
export function openTablePosterSheet(tableId) { if (ok('qr_order', 'table_mgr')) openOverlay('ShopTablePosterSheet', { tableId }) }
