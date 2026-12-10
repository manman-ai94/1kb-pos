// 把临时测试店收到"打烊以后"的样子，前后各把工作台几块的数原样存一份（拼"改后"的图时照着写，不自己编）。
// 先存"营业中"的数；然后还开着的桌出品、扫码收齐、清台，交班（现金照应有的数填）；再存"打烊以后"的数。
// 只动这家临时店，全走接口。用法：node close.mjs <放 shop.json 的文件夹>
import { readFileSync, writeFileSync, existsSync } from 'node:fs'
import { call, barLogin } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'

const shop = JSON.parse(readFileSync(process.argv[2].replace(/\/$/, '') + '/shop.json', 'utf8'))
const OUT = '/Users/man/酒吧收银系统/界面稿/减法稿-工作台-2026-12-08/改前/'
const must = (r, what) => { if (r.code !== 0) throw new Error(what + '失败：' + r.code + ' ' + r.msg); return r.data }
const Z = await barLogin(shop.partner.username, shop.partner.password)
if (String(Z.tenantId) !== String(shop.tenantId)) throw new Error('登进去的不是临时测试店，不往下做')
const get = async (path, query) => must(await call('GET', path, { ...Z, query }), path)
const post = async (path, body, what) => must(await call('POST', path, { ...Z, body }), what || path)

// 工作台上那几块各自取的数（跟首页取的是同一批接口）
const snapshot = async () => ({
  board: await get('/bar/work/boss'),
  digest: await get('/bar/digest/get'),
  output: await get('/bar/output/board', { range: 'day' }),
  ledger: await get('/bar/ledger/summary'),
  shift: await get('/bar/shift/current'),
  orders: await get('/bar/order/open-list')
})
const say = (tag, s) => {
  console.log(`【${tag}】实收（分）${s.board.today}，${s.board.orderCount} 单；班：${s.shift ? '开着' : '没有'}；桌台上的单 ${s.orders.length} 张`)
  console.log('  小结：' + (s.digest ? JSON.stringify(s.digest).slice(0, 900) : '没有'))
}

const before = await snapshot()
// 已经存过就不再存（脚本做到一半停了重跑时，桌已经收过，这时候的数不是"营业中"了）
if (!existsSync(OUT + '接口回的数-营业中.json')) { writeFileSync(OUT + '接口回的数-营业中.json', JSON.stringify(before, null, 1)); say('营业中', before) }

// 还开着的桌：没出品的点出品，扫码收齐（模拟顾客已付），清台
for (const o of before.orders) {
  if (o.settled) { await call('POST', '/bar/order/clear', { ...Z, body: { orderId: o.id } }); continue }
  const detail = await get('/bar/order/get', { id: o.id })
  for (const b of detail.batches) if (!b.made) await post('/bar/order/batch-made', { id: b.id }, `出品 ${o.tableNo}`)
  const info = await get('/bar/pay/info', { orderId: o.id })
  if (info.remaining > 0) {
    const payId = await post('/bar/pay/pay', { orderId: o.id, method: 1, amount: info.remaining, clearTable: true }, `收款 ${o.tableNo}`)
    await post('/bar/pay/fake-confirm', { id: payId, method: 1 }, `到账 ${o.tableNo}`)
  }
  await call('POST', '/bar/order/clear', { ...Z, body: { orderId: o.id } })
  console.log(`  ${o.tableNo} 收了 ${info.remaining} 分，清台`)
}
// 交班：现金照应有的数填（不长不短）
const shift = await get('/bar/shift/current')
const expected = shift.report.cashExpected // 应有现金在这一班的账（report）里
await post('/bar/shift/close', { shiftId: shift.id, cashCounted: expected }, '交班')
console.log(`  交班了：应有现金 ${expected} 分，照这个数填的`)

const after = await snapshot()
writeFileSync(OUT + '接口回的数-打烊以后.json', JSON.stringify(after, null, 1))
say('打烊以后', after)
