// 这一轮走查共用的东西：临时店的账号、后端接口、模拟器、记结果
import { readFileSync, appendFileSync } from 'node:fs'
import { call, barLogin } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'
export { call, sleep }
export const shop = JSON.parse(readFileSync(new URL('./shop.json', import.meta.url), 'utf8'))
export const OUT = '/Users/man/酒吧收银系统/文档/整改/过程记录/新导航改代码-2026-12-08/截图/走查/'
export const say = (...a) => console.log(...a)
// 结账页（手机，2026-12-08 减法以后）：应收和收款的按钮在底下固定的一块（pp-dock），不用先点"收款"
export const dockBtns = (mp) => mp.texts('.pp-dock-btns .btn')
export const tapDock = (mp, text) => mp.tapText('.pp-dock-btns .btn', text)
// 按钮上的字一字不差才点（"结清"和"结清并清台"、"反结账"和"确认反结账"要分开）
export const tapDockExact = async (mp, text) => { const l = await dockBtns(mp); const i = l.indexOf(text); if (i < 0) throw new Error(`底下那一排没有"${text}"：${l.join('、')}`); await mp.tap('.pp-dock-btns .btn', i) }
// 到没到某一页：到了马上回 true；没到就每 100 毫秒看一次，最多再等 max 毫秒。
// 模拟器偶尔一次跳转要两三秒（平时 0.15 秒左右，见 说明.md"模拟器偶尔卡一下"），多等过 1 秒才到的在运行记录里打一行。
export const at = async (mp, path, max = 8000) => {
  const t0 = Date.now()
  for (;;) {
    if ((await mp.page()).path === path) { const ms = Date.now() - t0; if (ms > 1000) say(`（多等了 ${ms} 毫秒才到 ${path}）`); return true }
    if (Date.now() - t0 > max) return false
    await sleep(100)
  }
}
// ---- 新导航（2026-12-08）：底下是 桌台、订单、更多（能看营业数的人前面多一格 看板）；存酒、记账、业绩、出品、交班、沽清、记一笔都从"更多"里点 ----
// 底下那一条现在亮着哪一格
export const navOn = async (mp) => (await mp.texts('.nav-item.is-on')).join('').replace(/\s+/g, '')
// 从"更多"点某一行（key：shift 交班、soldout 沽清、expense 记一笔、wine 存酒、ledger 记账、perf 业绩、output 出品）。
// 给了 path 就等到了那一页才回 true；"记一笔"是面板、不跳页，不给 path
export const viaMore = async (mp, key, path) => {
  if ((await mp.page()).path !== 'pages/home/index') { await mp.go('/pages/home/index'); await sleep(900) }
  await mp.tapText('.nav-item', '更多'); await sleep(1300)
  const mo = await mp.inside('MorePanel')
  await mo.tap('.mr-row-' + key); await sleep(900)
  return path ? at(mp, path) : true
}
// 量一个元素在屏幕上的位置：用小程序自己的 createSelectorQuery（组件里面的用 ">>>" 跨进去，比如 '.panel >>> .kb-money'）
export const rectOf = (mp, selector) => mp.evalApp(function (sel) {
  return new Promise(function (res) {
    wx.createSelectorQuery().select(sel).boundingClientRect(function (r) { res(r ? { left: r.left, top: r.top, right: r.right, bottom: r.bottom, width: r.width, height: r.height } : null) }).exec()
  })
}, selector)
// 微信右上角那个胶囊按钮的位置
export const capsule = (mp) => mp.evalApp(function () { return wx.getMenuButtonBoundingClientRect() })
// 几个元素都不跟胶囊重叠才算对（第一个量不到就算不对：页面还没出来时什么都量不到，不能当成"没重叠"）
// 元素里面放字的那一块在哪（去掉左右内边距）。首页顶上那行小字是靠右内边距给胶囊让位置的：外框一直到屏幕右边，字只画在里面这一块，
// 放不下用省略号。量"字跟胶囊重不重叠"要量这一块，量外框会把让出来的那一截也算进去。
// 内边距用自动化接口自带的"取样式"（Element.getStyles）量。不要在小程序里跑 wx.createSelectorQuery().fields()：
// 2026-12-08 试过，模拟器报 An object could not be cloned，之后页面那一层不再回话（量位置、找元素全超时），要 cli auto 重新带起来才好
export const innerRectOf = async (mp, selector) => {
  const r = await rectOf(mp, selector)
  if (!r) return null
  const l = await mp.els(selector)
  let pl = 0, pr = 0
  if (l[0]) {
    const st = (await mp.send('Element.getStyles', { elementId: l[0].elementId, pageId: l[0].pageId, names: ['padding-left', 'padding-right'] })).styles || []
    pl = parseFloat(st[0]) || 0; pr = parseFloat(st[1]) || 0
  }
  return { left: r.left + pl, right: r.right - pr, top: r.top, bottom: r.bottom, padRight: pr }
}
export const clearOfCap = async (mp, what, selectors) => {
  const cap = await capsule(mp)
  const out = []
  let good = true
  for (const s of selectors) {
    const r = await innerRectOf(mp, s); if (!r) { out.push(s + ' 没有'); if (s === selectors[0]) good = false; continue }
    const hit = r.right > cap.left && r.left < cap.right && r.bottom > cap.top && r.top < cap.bottom
    if (hit) good = false
    out.push(`${s} 左${Math.round(r.left)} 右${Math.round(r.right)} 上${Math.round(r.top)} 下${Math.round(r.bottom)}${r.padRight ? '（右边让出 ' + Math.round(r.padRight) + '）' : ''}${hit ? ' ← 重叠' : ''}`)
  }
  return check(what, good, `胶囊 左${cap.left} 上${cap.top} 下${cap.bottom}；` + out.join('；'))
}
const LOG = new URL('./results.txt', import.meta.url)
let pass = 0, fail = 0
export function check(what, cond, detail = '') {
  cond ? pass++ : fail++
  const line = (cond ? '对  ' : '不对 ') + what + (detail ? '：' + detail : '')
  console.log(line); appendFileSync(LOG, line + '\n')
  return cond
}
export const ok = (r, what) => { if (r.code !== 0) throw new Error(what + '失败：' + r.code + ' ' + r.msg); return r.data }
export async function start(title, who = 'owner') {
  appendFileSync(LOG, '\n== ' + title + ' ==\n'); say('== ' + title + ' ==')
  const [u, pw] = who === 'owner' ? [shop.username, shop.password] : [shop.staffUser, shop.staffPass2 || shop.staffPass]
  const A = await barLogin(u, pw)
  const mp = await connect()
  // 截图没拍成不算这一段走不下去：打一行，接着查（模拟器攒的文件多了会报 saveFile:fail exceeded the maximum size…，见 说明.md）
  const shot0 = mp.shot.bind(mp)
  mp.shot = async (file) => { try { return await shot0(file) } catch (e) { say('（截图没拍成：' + e.message + '）'); return null } }
  const api = {
    get: async (path, query) => ok(await call('GET', path, { ...A, query }), path),
    post: async (path, body) => call('POST', path, { ...A, body }),
    open: async () => ok(await call('GET', '/bar/order/open-list', A), '占桌的单'),
  }
  const end = () => {
    const errs = mp.logs.filter((l) => (l.params && l.params.type === 'error') || l.method === 'App.exceptionThrown').map((l) => JSON.stringify(l.params).slice(0, 400))
    check('这一段小程序没报错', errs.length === 0, errs.join('\n'))
    say(`这一段：对 ${pass} 条，不对 ${fail} 条`)
    mp.close()
  }
  return { mp, api, A, u, pw, end }
}
