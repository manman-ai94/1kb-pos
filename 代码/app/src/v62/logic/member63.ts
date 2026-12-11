// @ts-nocheck
// 0.6.1 会员储值的界面逻辑（母本里没有这一块的面板，样子照着签单选人、记支出那几个面板的写法拼的，类名都是现成的）。
// 只有真数据下才有：建卡、充值、查余额、结账时扣卡都是调后端（BarMemberService），演示数据下点了只提示。
import * as L from '../live'
import { live } from '../live'
import { state, showToast, openOverlay } from '../core'

/** 看板"今日充值"、更多页"会员储值"点开的：查卡、充值（没有卡就建） */
export function openMemberSheet() {
  if (!live.on) return showToast('会员储值：登录真账号以后才能用', true)
  if (!L.memberReady()) return
  openOverlay('MemberSheet', { mode: 'manage', due: 0 })
}

/** 结账页"会员卡"点开的：按手机号或尾号找卡，从卡里扣这张单还差的钱 */
export function openMemberPaySheet(due) {
  if (!live.on) return showToast('会员扣卡：登录真账号以后才能用', true)
  if (!L.memberReady()) return
  if (!L.memberPayAllowed()) return
  openOverlay('MemberSheet', { mode: 'pay', due, table: state.activeTableId || '' })
}
