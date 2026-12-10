// 这一轮走查共用的东西：临时店的账号、后端接口、模拟器、记结果
import { readFileSync, appendFileSync } from 'node:fs'
import { call, barLogin } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'
export { call, sleep }
export const shop = JSON.parse(readFileSync(new URL('./shop.json', import.meta.url), 'utf8'))
export const OUT = '/Users/man/酒吧收银系统/界面稿/开发截图/小程序/'
export const say = (...a) => console.log(...a)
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
