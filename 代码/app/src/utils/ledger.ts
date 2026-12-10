import { addDays } from './format'
import { bizToday } from './session'

// 记账里各类开销的叫法，记账页和"记一笔"面板共用。
// cash（现金支出）只给老数据留着：整改 E 起现金支出按它的类别并进进货、冰块水果、维修、其他，支出明细里不再有单独这一类；
// 每一笔是不是现金支出看 LedgerEntry.source（api/bar.ts），界面上写"现金支出"
export const LEDGER_NAMES: Record<string, string> = {
  rent: '房租',
  salary: '工资',
  utility: '水电',
  fixedOther: '其他固定',
  stock: '进货',
  fresh: '冰块水果',
  repair: '维修',
  other: '其他',
  cash: '现金支出',
  fee: '手续费'
}
// 随手记一笔时能选的类别。value 是传给后端的编号：记账的"记一笔"（addLedgerExpense）和现金支出（交班的 addShiftExpense）是同一套
export const SPEND_OPTIONS = [
  { value: 1, key: 'stock', name: '进货' },
  { value: 2, key: 'fresh', name: '冰块水果' },
  { value: 3, key: 'repair', name: '维修' },
  { value: 4, key: 'other', name: '其他' }
]
// 输入框里的"元"换成"分"。填得不对返回 -1
export function toFen(text: string): number {
  const t = text.trim()
  if (!/^\d{1,7}(\.\d{1,2})?$/.test(t)) return -1
  return Math.round(Number(t) * 100)
}
// 往前推 offset 天的那个营业日，形如 2026-11-28（offset 是正数就往后推）。
// 从最近取到的营业日推（见 utils/session 的 bizToday：有进行中的班就是这一班的营业日，过了半夜、过了早上 6 点没交班都还是那一天）；
// 还没取到过、或者确定现在没有班时，才按现在往前推 6 小时算。小结翻天、"记一笔"补记昨天都用它，跟后端的"今天"对得上
export function bizDate(offset = 0): string {
  return addDays(bizToday(), offset)
}
// 一笔开销在列表里的 key（v-for 用）：零散开销和现金支出是两张表，编号会重，要带上 source
export function entryKey(e: { source: string; id: number }): string {
  return `${e.source}-${e.id}`
}
