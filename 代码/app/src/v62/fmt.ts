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

const UNIT_WHITELIST = /^(杯|瓶|支|扎|桶|听|罐|壶|打|套|份|盘|碟|碗|串|根|盒|包|个|例|位|组|箱|提)$/

/**
 * 1.1.2 #4 (P1-1)：统一订单明细单位解析（修复套餐错显「杯」、多规格错显默认 SKU 单位及非量词规格名误当单位）
 * 优先级：取存酒→支｜团购/店内套餐→非默认「份」的 unitName 或「套」｜单品→后端已解析的 SKU/商品单位或白名单量词或「瓶/份」
 */
export function itemUnitLabel(it: any): string {
  if (!it) return '份'
  if (it._wine) return '支'
  const rawUnit = String(it._unitName || it.unitName || '').trim()
  if (it.isGroupPkg || it.isCombo) {
    return rawUnit && rawUnit !== '份' ? rawUnit : '套'
  }
  const rawSku = String(it._skuName || it.skuName || '').trim()
  if (rawUnit) return rawUnit
  if (rawSku && UNIT_WHITELIST.test(rawSku)) return rawSku
  return it.isBottle ? '瓶' : '份'
}

export function itemUnitQty(it: any): string {
  const q = Number(it && it.qty != null ? it.qty : 1) || 1
  return `${itemUnitLabel(it)}×${q}`
}
