// 体验环境：看一眼镜像店"夜航船酒馆"现在的样子（桌台、预订、班、看板、订单、存酒、小抄）。不带参数只看不改；带 --notes 补记三条熟客小抄。不打印密码。
// 用法（在 代码/ 里）：bash deploy/tiyan/tunnel.sh node deploy/tiyan/check-mirror.mjs
import { readFileSync } from 'node:fs'
import { call, barLogin } from '../../tests/lib.mjs'
const OWNER = 'yehangchuan'
if (!process.env.BARPOS_ACCOUNTS || !process.env.BARPOS_API) throw new Error('要用 bash deploy/tiyan/tunnel.sh 带着跑')
const row = readFileSync(process.env.BARPOS_ACCOUNTS, 'utf8').split('\n').filter((l) => l.startsWith('|')).map((l) => l.split('|').map((x) => x.trim())).find((c) => c[2] === OWNER)
if (!row) throw new Error('账号文件里没有 ' + OWNER)
const A = await barLogin(row[2], row[3])
const get = async (p, query) => { const r = await call('GET', p, { ...A, query }); if (r.code !== 0) throw new Error(p + ' → ' + r.code + ' ' + r.msg); return r.data }
// 带 --notes：把原型里三位熟客的口味补记进熟客小抄（0.5.4 新加的功能，这家店是之前灌的、没有）。同一个尾号再记就是改，重复跑没事
if (process.argv.includes('--notes')) {
  for (const [tail, name, pref] of [['8842', '林先生', '偏爱少糖老冰'], ['5910', '周女士', '加苏打水'], ['3301', '陆先生', '纯饮']]) {
    const r = await call('POST', '/bar/customer/note-save', { ...A, body: { tail, name, pref } }); console.log('补记小抄', name, '→', r.code, r.msg || '')
  }
}
const y = (f) => '¥' + (f / 100).toLocaleString('en-US')
const tables = await get('/bar/table/list'); const open = await get('/bar/order/open-list')
console.log('桌台', tables.length, '张：', tables.map((t) => { const o = open.filter((x) => x.tableNo === t.no && !x.cleared); return t.no + (o.length ? `（${o.map((x) => (x.status === 1 ? '已结' : '未结 ' + y(x.unpaid ?? x.payable ?? 0))).join('、')}）` : '') }).join('　'))
const rs = await get('/bar/reserve/list'); const list = rs.list || rs
console.log('没处理的预订', list.length, '个：', list.map((r) => `${r.tableNo} ${r.customerName} ${r.reserveDate} ${String(r.arriveTime || '').slice(0, 5)} 定金 ${y(r.deposit || 0)}${r.today ? ' 今晚（锁着）' : r.overdue ? ' 已过期（不锁）' : ' 以后的'}`).join('；'), rs.today ? '｜后端认的今晚是 ' + rs.today : '')
const b = await get('/bar/shift/blind-info'); console.log('班：', b.shiftId ? '开着' : '没开', '｜等验收', b.pendingCount ?? (b.pendingId ? 1 : 0), '张')
const p = await get('/bar/work/pulse', { range: 'today' }); console.log('看板今晚：实收', y(p.received ?? p.total ?? 0), '｜点', (p.points || []).length, '个', p.staleDays ? '｜已跨 ' + p.staleDays + ' 天未交班' : '', '｜营业夜', p.nights)
for (const r of ['week', 'month']) { const q = await get('/bar/work/pulse', { range: r }); console.log('看板', r, '：', (q.points || []).map((x) => x.label).join('、')) }
console.log('订单页', (await get('/bar/order/closed-list')).length, '行｜签单未回', (await get('/bar/pay/credit-list')).length, '笔｜风控', (await get('/bar/work/audit')).length, '条｜存酒', ((await get('/bar/wine/list')).list || []).length, '瓶｜熟客小抄', (await get('/bar/customer/notes')).length, '条')
