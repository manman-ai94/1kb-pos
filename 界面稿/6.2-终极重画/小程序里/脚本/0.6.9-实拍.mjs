// 0.6.9 的核对：结账页开着时这张单在别处结清了——改之前整页空白、点不了任何东西；改之后自动回桌台并提示。
// 用法（在 代码/ 里，本机后端和开发者工具开着）：node <本文件> <镜像店的账号文件> <截图放哪个文件夹>
import { readFileSync } from 'node:fs'
import { openV62, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpv62.mjs'
const acc = JSON.parse(readFileSync(process.argv[2], 'utf8')); const OUT = process.argv[3]
if (!/^夜航船酒馆A-/.test(acc.name || '') || !OUT) throw new Error('用法：node 0.6.9-实拍.mjs <镜像店的账号文件> <截图放哪个文件夹>')
const t = await openV62({ username: acc.username, password: acc.password })
const S = async (name) => t.shot(`${OUT}/${name}.png`)
const has = async (qa) => (await t.qa(qa)).length > 0
await t.tap('.as-btn-c', '✕').catch(() => {}); await sleep(400)
const rid = () => 'qa69-' + Date.now() + '-' + Math.random().toString(16).slice(2, 8)
// 找一张在座、还欠着钱的桌
const open = await t.api('/bar/order/open-list')
const tables = await t.api('/bar/table/list')
const pick = async () => { for (const o of await t.api('/bar/order/open-list')) { const p = await t.api('/bar/pay/info', { orderId: o.id }).catch(() => null); if (p && p.remaining > 0 && !o.subNo) { const tb = tables.find((x) => x.id === o.tableId); if (tb) return { o, p, no: tb.no } } } return null }

// ---- 一、结账页开着，别处把这张单现金结清 → 打开会员卡面板（会静默重取桌台）→ 应该连面板带结账页一起收起、回到桌台 ----
let a = await pick()
if (!a) throw new Error('镜像店里没有欠着钱的在座桌')
console.log('用', a.no, '这一桌，还欠', a.p.remaining, '分')
await t.nav('桌台'); await sleep(1500)
await t.tapQa('table-card-' + a.no); await sleep(1500)
await t.tapQa('table-detail-checkout'); await sleep(2200)
t.check(`进了 ${a.no} 的结账页`, await has('checkout-member'))
await S('01-结账页-还没出事')
// "别处"：用接口把这张单现金收齐（收齐自动结清）
await t.post('/bar/pay/pay', { orderId: a.o.id, method: 3, amount: a.p.remaining, requestId: rid() })
const od = await t.api('/bar/order/get', { id: a.o.id })
t.check('别处（接口）把这张单现金结清了', od.status !== 0 || od.settled === true || (await t.api('/bar/pay/info', { orderId: a.o.id }).catch(() => ({ remaining: 0 }))).remaining === 0, 'status ' + od.status)
await t.tapQa('checkout-member'); await sleep(1100)
await S('02-别处结清后-自动回桌台')
await sleep(1800)
t.check('结账页自动收起、回到桌台页（底部导航回来了、会员面板也关了）', (await t.all('.flex-1.py-2.rounded-full')).some((x) => x.t.includes('桌台')) && !(await has('checkout-member')) && !(await has('member-sheet')))
t.check('没有卡在空白页：桌台页的桌卡看得到', await has('table-card-' + a.no))

// ---- 一b、结账页开着，别处结清后直接点「现金」（不走会员面板）→ 报错后同样自动收起结账页回桌台，绝不卡在 ¥0 僵尸页 ----
const emptyTb = tables.find((x) => x.no === 'A2')
const pid0 = od && od.batches && od.batches[0] && od.batches[0].items && od.batches[0].items[0] && od.batches[0].items[0].productId
if (emptyTb && pid0) {
  const oid2 = await t.post('/bar/order/open', { tableId: emptyTb.id, guests: 2 })
  await t.post('/bar/order/place', { orderId: oid2, items: [{ productId: pid0, quantity: 1 }], requestId: rid() })
  const p2 = await t.api('/bar/pay/info', { orderId: oid2 })
  await t.nav('看板'); await sleep(600); await t.nav('桌台'); await sleep(1500)
  await t.tapQa('table-card-A2'); await sleep(1500)
  await t.tapQa('table-detail-checkout'); await sleep(2200)
  t.check('进了 A2 的结账页（测直接点现金）', await has('checkout-member'))
  await t.post('/bar/pay/pay', { orderId: oid2, method: 3, amount: p2.remaining, clearTable: true, requestId: rid() })
  await t.tap('.as-btn', '现金'); await sleep(1300)
  await S('02b-点现金触发-自动回桌台')
  await sleep(1500)
  t.check('别处结清后直接点现金：同样自动收起结账页回桌台（不卡 ¥0 页）', !(await has('checkout-member')) && await has('table-card-A2'))
}

// ---- 二、回归：正常的桌进结账页、改折扣，不应该被弹回去 ----
const b = await pick()
if (b) {
  await t.tapQa('table-card-' + b.no); await sleep(1500)
  await t.tapQa('table-detail-checkout'); await sleep(2200)
  t.check(`回归：${b.no} 正常进结账页，没有被弹回去`, await has('checkout-member'))
  await t.tap('.as-btn', '9折').catch(() => {}); await sleep(1800)
  t.check('回归：改折扣以后还在结账页', await has('checkout-member'))
  await t.tap('.as-btn', '无').catch(() => {}); await sleep(1200)
  await S('03-回归-正常结账页')
  // 退出结账页
  await t.tap('.as-btn-c', '‹').catch(() => {}); await sleep(800)
} else console.log('（没有第二张欠钱的桌，回归这一段跳过）')
process.exit(t.done() ? 0 : 1)
