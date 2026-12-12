// 0.6.8 漏水体检的界面逻辑：开弹层、待办四样各跳到哪。母本里没有这一块，弹层照现成的风控、门店管理弹层的样子拼的。
// 只有真数据下、看得到"老板经营账本"的人（老板版）才有；取数和"哪一行要看"的判定都在 live/risk.ts，这里不碰数。
import { live, loadLeakBrief } from '../live'
import type { LeakTodoKey, LeakTodoRow } from '../live/risk'
import { state as coreState, showToast, openOverlay, switchTab } from '../core'
import { openCreditTabsModal, openAuditModal } from './boss'
import { openLockerExpiringModal } from './board63'

/** 这里用到的 state 上的两栏（core.ts 没给它们写类型） */
interface RiskUiState { role: string; wakeHidden?: boolean }
const state = coreState as unknown as RiskUiState

/** 看不看得到漏水体检：跟更多页"老板经营账本"那一块同一个条件 */
export const leakCanSee = (): boolean => live.on && state.role === 'boss'

/** 更多页「漏水体检」点开的：先开弹层，数取回来弹层自己跟着变（每次打开都重取一遍） */
export function openLeakSheet() {
  if (!live.on) { showToast('漏水体检：登录真账号以后才能用', true); return }
  if (!leakCanSee()) return
  openOverlay('LeakCheckSheet', {})
  loadLeakBrief()
}

/** 待办的这一行点了能不能跳：算不出、没开通的不跳；存酒唤醒的名单对这个人关着的也不跳 */
export function leakTodoCanGo(row: LeakTodoRow): boolean {
  if (!row || row.na) return false
  if (row.key === 'wine') return !state.wakeHidden
  return true
}

/** 待办各跳到现成的地方：存酒待唤醒 → 看板的唤醒名单；签单未回 → 签单账本；在座待收 → 桌台页；交班待验收 → 风控与交班审计 */
export function leakTodoGo(key: LeakTodoKey) {
  if (!leakCanSee()) return
  if (key === 'wine') { if (!state.wakeHidden) openLockerExpiringModal(null) }
  else if (key === 'credit') openCreditTabsModal()
  else if (key === 'unpaid') switchTab('tables')
  else if (key === 'verify') openAuditModal()
}
