// 把一段文字编成二维码的点阵（true 是黑块，不含四周的静区）。桌贴码海报用。
// 编码用开源库 qrcode-generator（MIT，npm 官方源，2026-12-12 用户同意装的，版本锁在 2.0.4），这里只包一层。
// 容错级别用 M（约 15%）：桌贴要印出来贴桌上，留一点污损的余量；版本号让库按内容长度自己挑最小的。
import qrcode from 'qrcode-generator'

export function qrMatrix(text: string): boolean[][] {
  const qr = qrcode(0, 'M')
  qr.addData(String(text), 'Byte')
  qr.make()
  const n = qr.getModuleCount()
  const out: boolean[][] = []
  for (let r = 0; r < n; r++) {
    const row: boolean[] = []
    for (let c = 0; c < n; c++) row.push(qr.isDark(r, c))
    out.push(row)
  }
  return out
}
