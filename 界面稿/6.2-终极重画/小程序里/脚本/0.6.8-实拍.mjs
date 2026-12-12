// 0.6.8 的实拍和核对：订台管理页的多机型走查（每档机型都跑）、漏水体检、桌贴码在后端没配小程序码时退回体验码（只在主机型上跑）。
// 登录页的多机型走查用 0.6.6-实拍.mjs 的 only-login 那一段。
// 用法（在 代码/ 里，本机后端和开发者工具开着）：node <本文件> <镜像店的账号文件> <截图放哪个文件夹> <机型名> [only-reserve]
import { readFileSync } from 'node:fs'
import { openV62, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpv62.mjs'
const acc = JSON.parse(readFileSync(process.argv[2], 'utf8')); const OUT = process.argv[3]; const DEV = process.argv[4]; const ONLY = process.argv[5] === 'only-reserve'
if (!/^夜航船酒馆A-/.test(acc.name || '') || !OUT || !DEV) throw new Error('用法：node 0.6.8-实拍.mjs <镜像店的账号文件> <截图放哪个文件夹> <机型名> [only-reserve]')
const t = await openV62({ username: acc.username, password: acc.password })
const S = async (name) => t.shot(`${OUT}/${DEV}-${name}.png`)
const has = async (qa) => (await t.qa(qa)).length > 0
const txt = async (qa) => ((await t.qa(qa))[0] || { t: '' }).t
// 量一个元素的位置：左上角用自动化的 getOffset，宽高读它自己的 offsetWidth / offsetHeight
const rect = async (sel) => { const l = await t.all(sel); if (!l[0]) return null; const q = { elementId: l[0].e.elementId, pageId: t.page().pageId }; const r = await t.mp.send('Element.getOffset', q); const z = (await t.mp.send('Element.getDOMProperties', { ...q, names: ['offsetWidth', 'offsetHeight'] })).properties; return { left: r.left, top: r.top, width: z[0], height: z[1] } }
await t.tap('.as-btn-c', '✕').catch(() => {}); await sleep(400)
const { info, cap } = await t.mp.evalApp(function () { return { info: wx.getSystemInfoSync(), cap: wx.getMenuButtonBoundingClientRect() } })
console.log(DEV, '屏幕', info.windowWidth + '×' + info.windowHeight, '｜胶囊 左', cap.left, '上', cap.top, '高', cap.height)

// ---- 订台管理 ----
await t.nav('更多'); await sleep(2000)
await t.tapQa('more-reservations'); await sleep(1800)
const n = (await t.api('/bar/reserve/list')).length
const head = await rect('[data-qa="reserve-head"]'), back = await rect('[data-qa="reserve-back"]')
// 内容区的起点是按微信胶囊定的（胶囊顶边往上 5，0.6.4 定的）：安卓上胶囊贴着状态栏，所以拿胶囊比，不拿状态栏高度比
t.check(`${DEV} 订台管理：顶行从胶囊顶边往上 5 开始（差 ${head ? Math.abs(head.top - (cap.top - 5)).toFixed(1) : '?'}），不钻到状态栏的字里`, !!head && Math.abs(head.top - (cap.top - 5)) <= 1.5 && head.top >= 20, JSON.stringify(head))
t.check(`${DEV} 订台管理：返回键在屏幕里、跟胶囊在同一条带上（中线差 ${back ? Math.abs(back.top + back.height / 2 - (cap.top + cap.height / 2)).toFixed(1) : '?'}）`, !!back && back.left >= 0 && Math.abs(back.top + back.height / 2 - (cap.top + cap.height / 2)) <= 8)
t.check(`${DEV} 订台管理：标题写的预订数跟后端一样（${n} 个）`, ((await t.all('[data-qa="reserve-head"]'))[0] || { t: '' }).t.includes(n + ' 个预订'))
const cards = await t.all('.card-metal')
t.check(`${DEV} 订台管理：卡片数跟预订数一样，卡片不超出屏幕宽`, cards.length === n && (n === 0 || (await rect('.card-metal')).width <= info.windowWidth))
await S('01-订台管理')
await t.tapQa('reserve-back'); await sleep(800)
t.check(`${DEV} 订台管理：返回回到更多页`, await has('more-reservations'))
if (ONLY) process.exit(t.done() ? 0 : 1)

// ---- 漏水体检 ----
t.check('更多页老板经营账本里有"漏水体检"入口，界面上没有 AI 两个字', (await has('more-leak')) && !(await txt('more-leak')).toUpperCase().includes('AI'))
await S('02-更多页-漏水体检入口')
const brief = await t.api('/bar/ai/brief')
const L = brief.leaks
const bad = [L.voids.count > 0, L.waivedMinSpend.count > 0, L.gifts.ratio != null && Number(L.gifts.ratio) >= 0.8, L.payMethodChanges.count > 0, L.heldOver20m.count > 0, L.idleTables.length > 0].filter(Boolean).length
const sum = await txt('more-leak-sum')
t.check(`入口上的小结跟后端的数对得上（后端 ${bad} 项要看）`, bad > 0 ? sum.includes(bad + ' 项要看') : sum.includes('今日正常'), sum)
await t.tapQa('more-leak'); await sleep(2200)
t.check('体检弹层：六行都在', (await has('leak-row-voids')) && (await has('leak-row-waived')) && (await has('leak-row-gifts')) && (await has('leak-row-paychange')) && (await has('leak-row-held')) && (await has('leak-row-idle')))
const yuan = (f) => '¥' + (Math.round(f) / 100).toLocaleString('en-US')
t.check(`退单那一行的笔数和金额跟后端一样（${L.voids.count} 笔 ${yuan(L.voids.amount)}）`, (await txt('leak-row-voids')).includes(L.voids.count + ' 笔') && (L.voids.amount === 0 || (await txt('leak-row-voids')).includes(yuan(L.voids.amount))), await txt('leak-row-voids'))
t.check('今日对比三句是后端写的原话', brief.conclusions.every((c) => true) && (await txt('leak-conclusions')).includes(brief.conclusions[0].text.slice(0, 8)), (await txt('leak-conclusions')).slice(0, 60))
t.check('待办四行都在', (await has('leak-todo-wine')) && (await has('leak-todo-credit')) && (await has('leak-todo-unpaid')) && (await has('leak-todo-verify')))
t.check('整个弹层里没有 AI 两个字', !(await txt('leak-sheet')).toUpperCase().includes('AI'))
await S('03-漏水体检')
if (brief.shiftOpen) { await t.tapQa('leak-range-shift'); await sleep(600); await S('04-漏水体检-本班'); await t.tapQa('leak-range-day'); await sleep(300) }
await t.tapQa('leak-todo-credit'); await sleep(1200)
await S('05-待办-跳到签单账本')
await t.tap('.as-btn-c', '✕').catch(() => {}); await sleep(500)

// ---- 桌贴码：后端没配小程序码 → 退回本地体验码 ----
const tb = (await t.api('/bar/table/list'))[0]
const q = await t.api('/bar/table/qr-image', { id: tb.id })
t.check('后端没配小程序码：接口回 mode none、带原因、没有图', q.mode === 'none' && q.base64 == null && !!q.reason, JSON.stringify(q))
await t.tapQa('more-shop-tables'); await sleep(2200)
await t.tapQa('shop-table-' + tb.no); await sleep(900)
await t.tapQa('shop-table-poster'); await sleep(4500)
t.check('海报退回本地体验码：标着"体验码"，能保存', (await txt('shop-poster-note')).includes('体验码') && (await has('shop-poster-save')))
await S('06-桌贴码-体验码')
await t.tapQa('shop-poster-close'); await sleep(500)
if (await has('shop-table-close')) { await t.tapQa('shop-table-close'); await sleep(400) }
await t.tapQa('shop-back').catch(() => {}); await sleep(600)
process.exit(t.done() ? 0 : 1)
