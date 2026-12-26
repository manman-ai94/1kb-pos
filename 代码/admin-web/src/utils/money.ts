/**
 * 金额与数值工具：严格遵守 1Kb 资金铁律
 * 1. 后端所有金额一律为整数「分」，严禁前端浮点累加覆盖应收/实收；
 * 2. 展示统一千位逗号与真减号「−」（负号在 ¥ 前，如 −¥13.60）；
 * 3. 编辑态去逗号，录入字符串转整数分采用纯字符串定点解析，彻底杜绝 0.1 + 0.2 浮点漂移。
 */

/** 将整数分格式化为带千位逗号的元字符串，如 128000 -> "1,280.00" 或 "1,280" */
export function formatYuan(
  fen: number | null | undefined,
  opts: { symbol?: boolean; trimZero?: boolean } = {}
): string {
  const { symbol = true, trimZero = false } = opts
  if (fen === null || fen === undefined || !Number.isFinite(fen)) {
    return symbol ? '¥0.00' : '0.00'
  }
  const intFen = Math.trunc(fen)
  const neg = intFen < 0
  const abs = Math.abs(intFen)
  const yuanInt = Math.floor(abs / 100)
  const cents = abs % 100
  const intStr = String(yuanInt).replace(/\B(?=(\d{3})+(?!\d))/g, ',')
  const decStr = trimZero && cents === 0 ? '' : '.' + String(cents).padStart(2, '0')
  const prefix = (neg ? '−' : '') + (symbol ? '¥' : '')
  return `${prefix}${intStr}${decStr}`
}

/** 编辑态纯数字元（不带千位逗号和货币符号） */
export function fenToPlain(fen: number | null | undefined): string {
  if (fen === null || fen === undefined || !Number.isFinite(fen)) return ''
  const intFen = Math.trunc(fen)
  const neg = intFen < 0 ? '-' : ''
  const abs = Math.abs(intFen)
  const y = Math.floor(abs / 100)
  const c = abs % 100
  return c === 0 ? `${neg}${y}` : `${neg}${y}.${String(c).padStart(2, '0')}`
}

/** 严格定点字符串转整数分（自动去空格与逗号，拒绝科学计数法、超过 2 位小数或非法字符） */
export function yuanToFenStrict(raw: string | number | null | undefined, allowZero = true): number | null {
  if (raw === null || raw === undefined) return null
  const cleaned = String(raw).trim().replace(/,/g, '')
  if (!cleaned) return null
  const m = cleaned.match(/^(\d+)(?:\.(\d{1,2}))?$/)
  if (!m) return null
  const whole = Number(m[1])
  const frac = m[2] ? Number(m[2].padEnd(2, '0')) : 0
  if (!Number.isSafeInteger(whole)) return null
  const fen = whole * 100 + frac
  if (!Number.isSafeInteger(fen)) return null
  if (!allowZero && fen <= 0) return null
  return fen
}

/** 万分比费率/提成比例格式化，如 38 -> "0.38%"，500 -> "5.00%" */
export function formatBp(bp: number | null | undefined): string {
  if (bp === null || bp === undefined || !Number.isFinite(bp)) return '0.00%'
  return (Math.trunc(bp) / 100).toFixed(2) + '%'
}

/** 时间戳或 ISO 字符串格式化 */
export function formatDateTime(val: string | number | null | undefined): string {
  if (!val) return '—'
  if (typeof val === 'string') {
    return val.replace('T', ' ').slice(0, 19)
  }
  const d = new Date(val)
  if (Number.isNaN(d.getTime())) return '—'
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

export function formatDate(val: string | number | null | undefined): string {
  const s = formatDateTime(val)
  return s === '—' ? s : s.slice(0, 10)
}
