// @ts-nocheck
// 0.6.1 / 0.7.1 #7 #14 #15 会员储值界面逻辑（真数据走后端 BarMemberService，演示模式也完整可用，方便评审台真点真测）
import * as L from '../live'
import { live } from '../live'
import { state, showToast, openOverlay } from '../core'

/** 桌台详情 / 看板 / 更多页点开的充值面板：带 table、staff 时默认关联本桌与本桌营销 */
export function openMemberSheet(table?: string, staff?: string) {
  if (live.on && !L.memberReady()) return
  openOverlay('MemberSheet', {
    mode: 'manage',
    due: 0,
    table: table || '',
    staff: staff || '',
  })
}

/** 结账页点「会员卡」打开的扣款面板：按手机号查余额 + 短信验证码核验后扣除 */
export function openMemberPaySheet(due: number) {
  if (live.on) {
    if (!L.memberReady()) return
    if (!L.memberPayAllowed()) return
  }
  openOverlay('MemberSheet', {
    mode: 'pay',
    due,
    table: state.activeTableId || '',
    staff: '',
  })
}
