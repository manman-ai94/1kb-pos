// 体验环境：只读看一遍 6.2 新界面要用的新接口回不回数（不改任何东西、不打印密码）。
// 跑法（在 代码/ 里）：bash deploy/tiyan/tunnel.sh node deploy/tiyan/check-v62.mjs
import { readFileSync } from 'node:fs'
import { call, barLogin } from '../../tests/lib.mjs'
const row = readFileSync(process.env.BARPOS_ACCOUNTS, 'utf8').split('\n').filter((l) => /^\| 二楼酒馆 \|/.test(l)).map((l) => l.split('|').map((s) => s.trim())).find((r) => r[2] === 'erlou')
const me = await barLogin(row[2], row[3])
let bad = 0
const see = async (path, query, say) => {
  const r = await call('GET', path, { ...me, query })
  if (r.code !== 0) bad++
  console.log((r.code === 0 ? '对  ' : '不对 ') + path + '  ' + (r.code === 0 ? say(r.data) : r.code + ' ' + r.msg))
  return r.data
}
const n = (d) => (Array.isArray(d) ? d.length + ' 条' : typeof d)
const open = await see('/bar/order/open-list', undefined, (d) => `${d.length} 张单，占着桌的 ${d.filter((o) => o.onTable).length} 张`)
await see('/bar/reserve/list', undefined, n)
await see('/bar/live/list', undefined, n)
await see('/bar/work/pulse', { range: 'today' }, (d) => '今天实收 ' + d.rev + ' 分')
await see('/bar/work/audit', undefined, n)
await see('/bar/order/staff-options', undefined, n)
await see('/bar/pay/credit-list', undefined, n)
await see('/bar/pay/credit-signers', undefined, n)
await see('/bar/shift/blind-info', undefined, (d) => (d ? '有开着的班' : '没有班'))
await see('/bar/shift/pending-accept', undefined, (d) => (d ? '有等验收的班' : '没有等验收的班'))
await see('/bar/perf/mine-lines', undefined, n)
await see('/bar/order/closed-list', undefined, n)
if (open && open[0]) await see('/bar/pay/info', { orderId: open[0].id }, (d) => `${open[0].tableNo} 应收 ${d.payable} 已收 ${d.paid} 定金 ${d.deposit}`)
console.log(bad ? `有 ${bad} 个不对` : '全部都对')
