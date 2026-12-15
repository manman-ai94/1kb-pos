// 0.9.3 专项核对和实拍：#9 待收现金横滑区、#10 未结跳后结、#12 支付方式计提开关默认值、#13 订单详情三栏、#15 脉搏时段、#16 存酒(N)、#17 会员本金/赠送、#18 收款总额恒等。
// 用法（在 代码/ 里，本机后端和开发者工具开着）：node <本文件> <镜像店的账号文件> <截图放哪个文件夹>
import { readFileSync } from 'node:fs'
import { openV62, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpv62.mjs'
const acc = JSON.parse(readFileSync(process.argv[2], 'utf8')); const OUT = process.argv[3]
if (!/^夜航船酒馆A-/.test(acc.name || '') || !OUT) throw new Error('用法：node 0.9.3-实拍.mjs <镜像店的账号文件> <截图放哪个文件夹>')
const t = await openV62({ username: acc.username, password: acc.password })
const S = async (n) => t.shot(`${OUT}/${n}.png`)
const has = async (qa) => (await t.qa(qa)).length > 0
const txt = async (qa) => ((await t.qa(qa))[0] || { t: '' }).t
const rid = () => 'qa93-' + Date.now() + '-' + Math.random().toString(16).slice(2, 8)
await t.tap('.as-btn-c', '✕').catch(() => {}); await sleep(400)

// ---- #18 / #17：后端恒等式 + 看板上的胶囊和拆分 ----
const p = await t.api('/bar/work/pulse', { range: 'today' }).catch(() => t.api('/bar/work/pulse'))
const d = p.today || p
const four = ['wxRev', 'aliRev', 'cashRev', 'grouponRev'].map((k) => Number(d[k] || 0))
console.log('pulse 字段：', Object.keys(d).filter((k) => /Rev|total|member|turnover|cardTopup|bizPeriod/i.test(k)).join(','))
if (d.totalReceived != null && d.cardTopup != null) {
  t.check(`#18 收款总额 = 四渠道 + 会员充值本金（${d.totalReceived}）`, d.totalReceived === four.reduce((a, b) => a + b, 0) + d.cardTopup, JSON.stringify({ four, cardTopup: d.cardTopup }))
  if (d.turnover != null) t.check('#18 收款总额 = 营业额 + 充值 − 会员本金 − 会员赠送', d.totalReceived === d.turnover + d.cardTopup - (d.memberPrincipalSpend || 0) - (d.memberGiftSpend || 0))
}
await t.nav('看板'); await sleep(3000)
t.check('#18 看板上有"收款总额"胶囊', await has('boss-total-received'), await txt('boss-total-received'))
t.check('#15 脉搏时段写"今日营业…"', (await txt('boss-pulse-period')).includes('今日营业'), await txt('boss-pulse-period'))
t.check('#17 渠道卡拆出会员本金和会员赠送', (await has('boss-ch-member-principal')) && (await has('boss-ch-member-gift')))
await S('01-看板')
await t.tapQa('boss-total-received'); await sleep(1200)
t.check('#18 点开收款总额有明细弹窗', await has('boss-received-modal'))
await S('02-收款总额明细')
await t.tap('.as-btn-c', '✕').catch(() => {}); await sleep(600)

// ---- #10：未结跳到桌台页后结 ----
if (await has('boss-floating')) {
  await t.tapQa('boss-floating'); await sleep(2000)
  t.check('#10 点"未结"切到桌台页', (await t.all('.flex-1.py-2.rounded-full')).some((x) => x.t.includes('桌台') && x.t.length < 8) && (await t.all('[data-qa^="table-card-"]')).length > 0)
  await S('03-未结跳后结')
} else console.log('（今天没有未结的，#10 跳过）')

// ---- #9：推一条待收现金 → 桌台页上方横滑区出现；确认后消失 ----
const open = await t.api('/bar/order/open-list')
let target = null
for (const o of open) { const pi = await t.api('/bar/pay/info', { orderId: o.id }).catch(() => null); if (pi && pi.remaining > 0) { target = { o, pi }; break } }
if (target) {
  await t.post('/bar/cash-call/call', { orderId: target.o.id, requestId: rid() })
  await t.nav('桌台'); await sleep(2500)
  t.check('#9 有待收现金时桌台页上方出现横滑区', await has('tables-cash-strip'))
  await S('04-待收现金横滑区')
} else console.log('（没有欠钱的在座单，#9 跳过）')
const list = await t.api('/bar/cash-call/list')
for (const c of list) await t.post('/bar/cash-call/cancel', { id: c.id, requestId: rid() }).catch(() => {})
await t.nav('看板'); await sleep(800); await t.nav('桌台'); await sleep(2500)
t.check('#9 没有待收现金时横滑区完全不出现', !(await has('tables-cash-strip')))

// ---- #12：支付方式计提开关默认值 ----
const pc = await t.api('/bar/shop/pay-commission')
t.check('#12 默认：微信、支付宝、现金、团购计提；会员本金、会员赠送不计提', pc.wx && pc.ali && pc.cash && pc.groupon && !pc.memberPrincipal && !pc.memberGift, JSON.stringify(pc))
await t.nav('更多'); await sleep(1800)
await t.tapQa('more-shop-rules'); await sleep(2500)
t.check('#12 提成页有支付方式计提一块', await has('shop-rules-pay-comm'))
await S('05-支付方式计提')
await t.tapQa('shop-back').catch(() => {}); await sleep(800)

// ---- #13：订单详情三栏 ----
await t.nav('订单'); await sleep(2500)
const rows = await t.all('[data-qa^="order-row-"]')
if (rows[0]) {
  await t.mp.send('Element.tap', { elementId: rows[0].e.elementId, pageId: t.page().pageId }); await sleep(2000)
  t.check('#13 订单详情顶部有 消费 / 充值 / 赠送 三栏', (await has('od-tab-consume')) && (await has('od-tab-topup')) && (await has('od-tab-gift')))
  await S('06-订单详情三栏')
  await t.tap('.as-btn-c', '✕').catch(() => {}); await sleep(600)
} else console.log('（订单页没找到带 order-row- 标记的行，#13 只靠后端测试）')
process.exit(t.done() ? 0 : 1)
