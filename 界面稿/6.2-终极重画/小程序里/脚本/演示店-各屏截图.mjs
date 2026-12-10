// 只看不改：在模拟器里用本机演示店（二楼酒馆）的账号登录，把新界面各屏截下来，跟原型对着看哪里没对齐。
// 只开页面、开面板，不点任何会写数据的按钮。密码从 代码/本机测试账号.md 读，不打印。
// 用法（在 代码/ 里，开发者工具开着 dist/build/mp-weixin、自动化端口 9420）：node <本文件> [账号，默认 erlou]
import { readFileSync, readdirSync } from 'node:fs'
import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'
// 第一个参数是账号名（本机演示店的）；给的是 .json 文件就读里面的账号（镜像店-建店.mjs、真数据-建店.mjs 存的那种），截图名字前面是"镜像-"
const arg = process.argv[2] || 'erlou'
const fromFile = arg.endsWith('.json') ? JSON.parse(readFileSync(arg, 'utf8')) : null
const who = fromFile ? '镜像' : arg
const row = fromFile ? [, , fromFile.username, fromFile.password] : readFileSync('/Users/man/酒吧收银系统/代码/本机测试账号.md', 'utf8').split('\n').filter((l) => l.startsWith('|')).map((l) => l.split('|').map((s) => s.trim())).find((r) => r[2] === who)
const O = '/Users/man/酒吧收银系统/界面稿/6.2-终极重画/小程序里/' + (fromFile ? '镜像店/' : '演示店/') + who + '-'
const api = null
const V = '/Users/man/酒吧收银系统/代码/app/src/v62/'
const names = (d) => readdirSync(V + d).filter((f) => f.endsWith('.vue')).map((f) => f.slice(0, -4))
const TAGS = [...names('').map((n) => 'v62\\/' + n), ...names('views').map((n) => 'v62\\/views\\/' + n), ...names('overlays').map((n) => 'v62\\/overlays\\/' + n)]
const mp = await connect(9420)
await mp.go('/pages/login/index'); await sleep(1500)
console.log('登录后到', await mp.loginWith(row[2], row[3]))
await mp.go('/pages/live62/index'); await sleep(3500)
let p = await mp.page()
// 换了页面（客人端和店员端来回切）以后，要重新认一下现在是哪一页
const goPage = async (url) => { await mp.go(url); await sleep(3500); p = await mp.page() }
async function scopes() {
  const out = []; let layer = [null]
  for (let depth = 0; depth < 5 && layer.length; depth++) {
    const next = []
    for (const r of layer) for (const tag of TAGS) {
      const l = r ? (await mp.send('Element.getElements', { elementId: r.elementId, pageId: p.pageId, nodeId: r.nodeId, selector: tag })).elements
                  : (await mp.send('Page.getElements', { selector: tag, pageId: p.pageId })).elements
      for (const e of l) { out.push(e); next.push(e) }
    }
    layer = next
  }
  return out
}
const textOf = async (e) => ((await mp.send('Element.getDOMProperties', { elementId: e.elementId, pageId: p.pageId, names: ['innerText'] })).properties[0] || '').replace(/\s+/g, ' ').trim()
async function all(selector) {
  const out = []
  for (const r of await scopes()) for (const e of (await mp.send('Element.getElements', { elementId: r.elementId, pageId: p.pageId, nodeId: r.nodeId, selector })).elements) out.push({ e, t: await textOf(e) })
  return out
}
async function tap(selector, text, nth = 0) {
  const l = (await all(selector)).filter((x) => x.t.includes(text))
  if (!l[nth]) throw new Error('找不到 ' + selector + ' 写着 ' + text)
  await mp.send('Element.tap', { elementId: l[nth].e.elementId, pageId: p.pageId }); await sleep(1600); return l[nth].t
}
async function type(nth, value) {
  const l = await all('input')
  if (!l[nth]) throw new Error('找不到第 ' + nth + ' 个输入框，共 ' + l.length)
  await mp.send('Element.callFunction', { elementId: l[nth].e.elementId, pageId: p.pageId, functionName: 'input.input', args: [String(value)] }); await sleep(300)
}
let ok = 0, bad = 0
const check = (label, good, extra = '') => { good ? ok++ : bad++; console.log((good ? '对  ' : '不对 ') + label + (extra ? '  ' + extra : '')) }
const orderOf = async (no) => (await api('/bar/order/open-list')).find((o) => o.tableNo === no && o.onTable)
const nav = (label) => tap('.flex-1.py-2.rounded-full', label)

const shot = async (name) => { await sleep(500); await mp.shot(O + name + '.png'); console.log('拍了', name) }
const tiles = async () => (await all('.rounded-_18px_')).map((x) => x.t)
const btnTexts = async () => (await all('.as-btn')).map((x) => x.t).filter(Boolean)
const close = async () => { try { await tap('.as-btn', '✕') } catch (e) { try { await tap('.btn-dark', '✕') } catch (e2) { console.log('  （没找到关闭）') } } }
const back = async () => { for (const sel of ['.rounded-full', '.btn-dark', 'view']) { const l = (await all(sel)).filter((x) => x.t === '‹'); if (l[0]) { await mp.send('Element.tap', { elementId: l[0].e.elementId, pageId: p.pageId }); await sleep(900); return true } } console.log('  没找到返回'); return false }
const tryTap = async (sel, text, name) => { try { await tap(sel, text); if (name) await shot(name); return true } catch (e) { console.log('  没点到', text); return false } }
const navs = (await all('.flex-1.py-2.rounded-full')).map((x) => x.t)
console.log('底下：', navs.join('/'))
const REST = process.argv.includes('--rest')
if (REST) { await back(); await sleep(500) }
if (!REST && navs.includes('看板')) {
  await nav('看板'); await shot('01-看板')
  for (const [sel, text, name] of [['.card-metal', '支出', '01a-支出明细'], ['.card-metal', '签单未回', '01b-签单未回'], ['.flex', '风控', '01c-风控日志'], ['.as-btn', '打烊战报', '01d-打烊战报']]) {
    if (await tryTap(sel, text, name)) { await close(); await sleep(400) }
  }
  await tryTap('.as-btn', '本周', '01e-看板-本周'); await tryTap('.as-btn', '本月', '01f-看板-本月'); await tryTap('.as-btn', '今晚')
}
await nav('桌台'); await shot('03-桌台')
const ts = await tiles(); console.log('桌：', ts.join(' | ').slice(0, 500))
const occ = ts.find((t) => /¥/.test(t) && !t.includes('已结清') && !t.includes('空台') && !t.includes('锁台'))
const empty = ts.find((t) => t.includes('空台'))
if (empty && !REST) { await tap('.rounded-_18px_', empty.slice(0, 2)); await shot('04-空台面板'); await tryTap('.flex.items-center.gap-1', '更多（', '04a-空台面板-更多'); await close() }
if (occ) {
  const no = occ.slice(0, 2)
  await tap('.rounded-_18px_', no); await shot('05-桌台详情')
  console.log('详情按钮：', (await btnTexts()).join(' | '))
  const rows = await all('.py-3.cursor-pointer'); console.log('明细行：', rows.map((x) => x.t).join(' | ').slice(0, 300))
  if (rows[0]) { await mp.send('Element.tap', { elementId: rows[0].e.elementId, pageId: p.pageId }); await shot('05a-点了一杯酒') ; await mp.send('Element.tap', { elementId: rows[0].e.elementId, pageId: p.pageId }); await sleep(400) }
  if (await tryTap('.as-btn', '•••', '05b-桌台菜单')) await close()
  await tap('.rounded-_18px_', no).catch(() => {})
  if (await tryTap('.as-btn', '加单', '06-点单页')) {
    const names = await all('.font-serif-menu'); console.log('酒名：', names.map((x) => x.t).join(' | ').slice(0, 200))
    if (names[0]) { await mp.send('Element.tap', { elementId: names[0].e.elementId, pageId: p.pageId }); await shot('06a-选规格'); await close() }
    await back()
  }
  console.log('回来以后按钮：', (await btnTexts()).join(' | ').slice(0, 200))
  if (!(await btnTexts()).some((t) => t.startsWith('去结账'))) await tap('.rounded-_18px_', no).catch(() => {})
  if (await tryTap('.as-btn', '去结账', '09-结账页')) {
    await tryTap('.as-btn', '收款码', '09a-收款码'); await close()
    await tryTap('.as-btn', '签单', '09b-签单人'); await close()
    await tryTap('.as-btn', '按品分账', '09c-按品分账'); await tryTap('.as-btn', '按品分账')
    await back(); await close()
  }
}
await tryTap('.flex-1.py-2.rounded-full', '订单', '07-订单')
const cards = await all('.card-metal'); console.log('订单行：', cards.length, (cards[0] || {}).t)
if (cards[0]) { await mp.send('Element.tap', { elementId: cards[0].e.elementId, pageId: p.pageId }); await shot('07a-订单详情'); await close() }
await tryTap('.flex-1.py-2.rounded-full', '更多', '08-更多')
const mores = (await all('.card-metal')).map((x) => x.t); console.log('更多里：', mores.join(' | ').slice(0, 400))
if (await tryTap('.card-metal', '交班', '08a-交班')) await close()
if (await tryTap('.card-metal', '记一笔', '08b-记一笔')) await close()
if (await tryTap('.card-metal', '酒柜', '08c-酒柜')) { const ls = await all('.card-metal'); if (ls[0]) { await mp.send('Element.tap', { elementId: ls[0].e.elementId, pageId: p.pageId }); await shot('08d-酒柜-一格'); await close() } await back() }
if (await tryTap('.card-metal', '提成', '08e-提成明细')) { await back() }
console.log('报错：', mp.logs.filter((l) => (l.params && l.params.type === 'error') || l.method === 'App.exceptionThrown').map((l) => JSON.stringify(l.params).slice(0, 300)).join('\n') || '没有')
mp.close()
