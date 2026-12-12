// 【接口 · 漏水体检】0.6.8 老板端「更多 → 老板经营账本 → 漏水体检」用的经营简报（后端 BarAiCopilotService.brief，0.6.7 就有了）。
// 只读；要"看营业数"（店主，或者岗位开了看营业数的人），别人调会被后端拒绝。金额单位一律是分。
// 规矩：后端算不出来的那一样回 null、另带一句 reason，界面上照实写"算不出"，不拿 0 充数。
import { request } from '@/utils/request'

/** 退单：count 退了几笔、quantity 几份、amount 多少钱、canceledOrders 整单作废几张 */
export interface LeakVoidNums { count: number; quantity: number; amount: number; canceledOrders: number }
export interface LeakVoids extends LeakVoidNums {
  /** 本班的数；没有开着的班是 null */
  shift: LeakVoidNums | null
}
/** 免了低消的一桌：低消多少、已经消费多少、免掉的差额 */
export interface LeakWaivedTable { tableNo: string; minSpend: number; spend: number; amount: number }
export interface LeakWaivedNums { count: number; amount: number; tables: LeakWaivedTable[] }
export interface LeakWaived extends LeakWaivedNums {
  shift: LeakWaivedNums | null
}
/** 赠酒：已经送出去多少、所有人每班上限加起来多少、占比（0.85 = 85%）。没人设上限时 capAmount、ratio 是 null，reason 里写为什么 */
export interface LeakGifts {
  usedAmount: number
  capAmount: number | null
  ratio: number | null
  cappedStaff: number
  uncappedStaff: number
  reason?: string | null
  shift: { usedAmount: number; ratio: number | null } | null
}
/** 改收款方式：今天几次、涉及多少钱；本班只有次数 */
export interface LeakPayChanges { count: number; amount: number; shift: { count: number } | null }
/** 挂起（先下单还没叫起）超过 20 分钟的一样酒 */
export interface LeakHeldItem { tableNo: string; name: string; minutes: number; quantity: number; itemId: number }
export interface LeakHeld { count: number; items: LeakHeldItem[] }
/** 开台超过 40 分钟、一样没点的在座桌 */
export interface LeakIdleTable { tableNo: string; minutes: number; orderId: number }
/** 四样待办 */
export interface LeakTodos {
  /** 存酒待唤醒：没开通存酒模块时 customers、bottles 是 null，带 reason */
  wineWake: { customers: number | null; bottles: number | null; expiredCustomers?: number | null; reason?: string | null } | null
  creditUnpaid: { count: number; amount: number } | null
  /** 在座待收：几张单没结、还差多少、其中几桌在等吧台收现金 */
  unpaidTables: { count: number; amount: number; cashCalls: number } | null
  shiftsToVerify: { count: number } | null
}
/** 一句对比结论：text 是后端写好的人话，界面原样列出来 */
export interface LeakConclusion { key: string; text: string; today: number; base: number | null; baseLabel: string; diff: number | null }
/** 经营简报。六样漏水里哪一样后端算不出来，那一样就是 null */
export interface LeakBrief {
  /** 今天的营业日，形如 2026-12-12 */
  bizDate: string
  /** 现在有没有开着的班；有的话各项里另带本班的数（shift） */
  shiftOpen: boolean
  shiftId: number | null
  leaks: {
    voids: LeakVoids | null
    waivedMinSpend: LeakWaived | null
    gifts: LeakGifts | null
    payMethodChanges: LeakPayChanges | null
    heldOver20m: LeakHeld | null
    idleTables: LeakIdleTable[] | null
  }
  todos: LeakTodos
  conclusions: LeakConclusion[]
}
/** 取经营简报（接口路径是后端定的） */
export const getLeakBrief = () => request<LeakBrief>('GET', '/bar/ai/brief')
