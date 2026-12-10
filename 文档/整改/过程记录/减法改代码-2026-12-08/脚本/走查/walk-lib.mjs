// 这一轮走查共用的东西：临时店的账号、后端接口、模拟器、记结果
import { readFileSync, appendFileSync } from 'node:fs'
import { call, barLogin } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'
export { call, sleep }
export const shop = JSON.parse(readFileSync(new URL('./shop.json', import.meta.url), 'utf8'))
export const OUT = '/Users/man/酒吧收银系统/文档/整改/过程记录/减法改代码-2026-12-08/截图/走查/'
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
