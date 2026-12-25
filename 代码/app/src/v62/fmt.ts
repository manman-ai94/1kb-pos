// 6.2 & 1.0.13 #1：零 locale 依赖纯手写千分位格式化（杜绝部分安卓/小程序内核 toLocaleString 丢小数点或尾零错乱）
export function fmt(n: number): string {
  const num = Number(n) || 0
  const neg = num < 0
  const fen = Math.round(Math.abs(num) * 100)
  const intStr = String(Math.floor(fen / 100)).replace(/\B(?=(\d{3})+(?!\d))/g, ',')
  const dec = fen % 100
  const str = dec === 0 ? intStr : `${intStr}.${String(dec).padStart(2, '0')}`
  return (neg ? '−¥' : '¥') + str
}
