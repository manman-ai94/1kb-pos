// 【接口 · 记账】记一笔、支出、月度账。
import { request } from '@/utils/request'
import { deleteShiftExpense } from './shift'

// ---------- 记账（增值模块 ledger，没开通的店调不通） ----------
// 固定开销（房租、工资、水电、其他固定）按天摊：第一个月从第一笔收款那天的营业日摊起（startDate），只摊剩下那些天的份；
// 开始用之前的月份不算、不提醒、不能填；某个月没填就沿用最近一次填的（fixedFrom）。
// 现金支出（钱从钱箱出）只记在交班那边一份：记账照样读进来，按它的类别并进进货、冰块水果、维修、其他，每一笔标 source: 'cash'。
// "记一笔"选了"现金支出"调交班的 addShiftExpense，没选调 addLedgerExpense；删的时候按 source 分（deleteLedgerEntry）
/** 支出的一个类别 */
export interface LedgerCategory {
  /**
   * rent 房租、salary 工资、utility 水电、fixedOther 其他固定、stock 进货、fresh 冰块水果、repair 维修、other 其他、fee 手续费。
   * 现金支出按它的类别算在进货、冰块水果、维修、其他里（整改 E 起没有单独的 cash 一类，叫法表里留着它给老后端）
   */
  key: string
  /** fixed 固定的、manual 随手记的（零散开销和现金支出）、auto 自动算进来的（手续费） */
  kind: 'fixed' | 'manual' | 'auto'
  amount: number
  /** 几笔（零散开销加现金支出，删掉的不算）。固定的和手续费是 0 */
  count: number
}
/** 一段时间的三个数。金额单位都是分。删掉的开销不算 */
export interface LedgerPart {
  income: number
  expense: number
  balance: number
  /** 其中摊到这段时间的固定开销（房租、工资、水电、其他固定）。老板工作台"今日结余"下面写"含固定开销 ¥2,200"（大于 0 才写） */
  fixed: number
  /** 支出按类别拆开，花得多的在前 */
  categories: LedgerCategory[]
}
export interface LedgerSummary extends LedgerPart {
  /** 形如 2026-11 */
  month: string
  current: boolean
  /** 这个月一共几天 */
  days: number
  /** 固定开销实际摊了几天：本月是摊到今天，过完的月份是一共；第一个月从开始那天数起（"固定开销 15 日起摊 · 已摊 16 天"）；开始用之前的月份是 0 */
  daysCounted: number
  /** 这个月自己填过固定开销（点过保存，哪怕全填 0） */
  fixedFilled: boolean
  /** 这个月没填、正沿用以前的：沿用的是哪个月，形如 2026-10（"暂按 10 月的数算"）。自己填了、或者没得沿用是空 */
  fixedFrom: string | null
  /** 第一笔收款的营业日，形如 2026-11-15：固定开销从这天摊起。还没收过钱是空 */
  startDate: string | null
  /** 这个月就是开始用的那个月：从 startDate 那天摊起，前面的日子不算 */
  firstMonth: boolean
  /** 这个月在开始用之前（还没收过钱的店，哪个月都是）：不算固定开销、不提醒、不能填（"开始使用前，不算固定开销"） */
  beforeStart: boolean
  /** 要提醒填固定开销：这个月没自己填、不早于开始用的那个月、不晚于本月。界面上只给店主看（沿用着的副标题写"暂按 10 月的数算"） */
  needFixed: boolean
  /** 扫码收款的手续费率，万分之几 */
  feeRateBp: number
  /** 今天这一天的三个数。不是本月就是 null */
  today: LedgerPart | null
}
/**
 * 一笔开销（记账页的每一笔、"今天记的"）。删掉的也列（removed），整行划掉，写"阿杰 22:10 删"，不算钱。
 * 零散开销和现金支出是两张表，编号会重：v-for 的 key 用 utils/ledger 的 entryKey(e)
 */
export interface LedgerEntry {
  /** 编号：零散开销是记账这边的，现金支出是交班那边的 */
  id: number
  /** ledger 记账里记的零散开销；cash 现金支出（交班页、或者"记一笔"选了现金支出记的，钱从钱箱出），副标题后面写"· 现金支出" */
  source: 'ledger' | 'cash'
  /** stock 进货、fresh 冰块水果、repair 维修、other 其他（叫法见 utils/ledger 的 LEDGER_NAMES） */
  key: string
  amount: number
  note?: string | null
  /** 记在哪个营业日（补记昨天的就是昨天），形如 2026-11-29。"今天记的"里不是今天的后面写"昨天" */
  date: string
  /** 几点记的，毫秒 */
  spentAt: number
  spentByName?: string | null
  /** 删掉了（不真删）：谁、几点删的 */
  removed: boolean
  removedByName?: string | null
  removedAt?: number | null
  /**
   * 我能不能删（后端照规矩算好的）。零散开销：店主都能删，记的人自己只能删今天动手记的，别人记的只有店主能删；
   * 现金支出照交班的规矩：进行中这一班的，记的人自己或店主；交了的班的，只有店主。删掉的是假
   */
  canDelete: boolean
}
export interface LedgerFixed {
  month: string
  /** 这个月自己填过没有。没填的话，四个数是最近一次填的那个月（fromMonth）的，照着改了再存 */
  filled: boolean
  /** 没填时带出的是哪个月的数，形如 2026-10（"带出了 10 月的数，对的话直接保存"）。填过了、或者以前都没填过是空 */
  fromMonth: string | null
  rent: number
  salary: number
  utility: number
  other: number
}
/** 某个月的账（带今天的支出和结余）。要能看账和提成 */
export const getLedgerSummary = (month?: string) => request<LedgerSummary>('GET', '/bar/ledger/summary', month ? { month } : {})
/** 某个月的每一笔开销（零散开销加现金支出，按营业日，删掉的也列），晚的在前。要能看账和提成 */
export const getLedgerEntries = (month?: string) => request<LedgerEntry[]>('GET', '/bar/ledger/entries', month ? { month } : {})
/**
 * 某个月填的固定开销（只有店主）。能查、能填的月份：开始用的那个月（还没收过钱的店是本月）到下个月；
 * 看的是本月时，面板顶上"11 月 | 12 月"两个胶囊，切到下个月就是提前填
 */
export const getLedgerFixed = (month: string) => request<LedgerFixed>('GET', '/bar/ledger/fixed', { month })
/** 填某个月的固定开销（只有店主）。早于开始用的那个月报"11月15日之前还没开始用，不用填" */
export const saveLedgerFixed = (data: { month: string; rent: number; salary: number; utility: number; other: number }) =>
  request<boolean>('POST', '/bar/ledger/fixed-save', data)
/**
 * 记一笔零散开销（钱不是从钱箱拿的）。category：1 进货 2 冰块水果 3 维修 4 其他（utils/ledger 的 SPEND_OPTIONS）；
 * date 是记在哪个营业日（补记昨天的传 bizDate(-1)），不传是今天；requestId：同一次记一笔用同一个编号，后端只记一次。
 * 钱从钱箱拿的（"记一笔"里选了"现金支出"）不走这里，走交班的 addShiftExpense（没开班报"现在没有进行中的班"）
 */
export const addLedgerExpense = (data: { amount: number; category: number; note?: string; date?: string; requestId?: string }) =>
  request<number>('POST', '/bar/ledger/expense-add', {
    ...data,
    note: data.note || undefined,
    date: data.date || undefined,
    requestId: data.requestId || undefined
  })
/**
 * 删一笔零散开销（不真删，划掉留着）。店主删任何一笔；记的人自己只能删今天动手记的；删过的报"这笔已经删过了"（LEDGER_EXPENSE_REMOVED）。
 * 列表里的一笔用 deleteLedgerEntry，它按 source 分
 */
export const deleteLedgerExpense = (id: number) => request<boolean>('POST', '/bar/ledger/expense-delete', { id })
/**
 * 删列表里的一笔（记账页、"今天记的"）：零散开销调记账的删除，现金支出调交班的删除（照交班的规矩，删完交班单的现金那一块跟着重算）。
 * 能不能删看 LedgerEntry.canDelete；删过的再删报"这笔已经删过了"（LEDGER_EXPENSE_REMOVED、SHIFT_EXPENSE_REMOVED）
 */
export const deleteLedgerEntry = (e: Pick<LedgerEntry, 'id' | 'source'>) => (e.source === 'cash' ? deleteShiftExpense(e.id) : deleteLedgerExpense(e.id))
/**
 * 我今天（今天的营业日）动手记的几笔：零散开销（补记成昨天的也在里面）加现金支出，删掉的也列，晚的在前。形状同 getLedgerEntries
 */
export const getLedgerMine = () => request<LedgerEntry[]>('GET', '/bar/ledger/expense-mine')
