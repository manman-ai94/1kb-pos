// 6.2：金额的写法，照 Gemini 原型的 fmt()（整数不带小数，负数用减号"−"放在 ¥ 前面）
export function fmt(n: number): string {
  const neg = n < 0
  const v = Math.abs(Math.round(n * 100) / 100)
  const str = Number.isInteger(v) ? v.toLocaleString('zh-CN') : v.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
  return (neg ? '−¥' : '¥') + str
}
