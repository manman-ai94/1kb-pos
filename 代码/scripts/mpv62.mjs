// 在微信开发者工具的模拟器里点 6.2 / 6.3 新界面用的共用工具（0.6.0-Prep 收拢的）。
// 以前这一段在六个脚本里各抄了一份（界面稿/6.2-终极重画/小程序里/脚本/ 下的 真数据-点一遍、演示店-各屏截图、镜像店-补图、
// 看板时间段-走一遍……），改一处要改六处。新写的脚本一律从这里拿；老的六个还没改过来，用到的时候再迁。
//
// 用法：
//   import { openV62 } from '/Users/man/酒吧收银系统/代码/scripts/mpv62.mjs'
//   const t = await openV62({ username, password })          // 登录、进新界面
//   await t.nav('桌台'); await t.tap('.as-btn', '仅开台'); t.check('开了台', 条件, '附带说明'); await t.shot('/完整路径/01.png')
//   t.done()                                                  // 打印"对 N 条，不对 M 条"和报错，断开
// 前提：开发者工具开着 app/dist/build/mp-weixin、自动化端口 9420（cli auto --project <包的完整路径> --auto-port 9420）。
// 小程序刚重新编译完，模拟器要等几秒才连得上，不然第一次会报 Uncaught [object Object]。
// 找元素的规矩：新界面的东西都在组件里，all / tap 会把 v62 下每个组件都进去找一遍；
// 以后页面上的关键按钮带 data-qa="..." 的，用 t.qa('名字') 找，比按文字、按样式类找稳。
import { readdirSync } from 'node:fs'
import { connect, sleep } from './mpauto.mjs'
import { call, barLogin } from '../tests/lib.mjs'

const V = '/Users/man/酒吧收银系统/代码/app/src/v62/'
const names = (d) => readdirSync(V + d).filter((f) => f.endsWith('.vue')).map((f) => f.slice(0, -4))
const TAGS = [...names('').map((n) => 'v62\\/' + n), ...names('views').map((n) => 'v62\\/views\\/' + n), ...names('overlays').map((n) => 'v62\\/overlays\\/' + n)]

export { sleep }

/** 登录并进新界面。port 默认 9420；login 为假就不登录（已经登着了）；home 是进哪一页 */
export async function openV62({ username, password, port = 9420, login = true, home = '/pages/live62/index' } = {}) {
  const mp = await connect(port)
  if (login) {
    await mp.go('/pages/login/index'); await sleep(1500)
    await mp.loginWith(username, password)
  }
  await mp.go(home); await sleep(3500)
  let p = await mp.page()
  // 后端的接口（核对数用）：用同一个账号另登一次，不动模拟器里的登录
  const who = username ? await barLogin(username, password) : null
  const api = async (path, query) => { const r = await call('GET', path, { ...who, query }); if (r.code !== 0) throw new Error(path + ' → ' + r.code + ' ' + r.msg); return r.data }
  const post = async (path, body) => { const r = await call('POST', path, { ...who, body }); if (r.code !== 0) throw new Error(path + ' → ' + r.code + ' ' + r.msg); return r.data }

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
  /** 所有组件里符合选择器的元素：[{ e, t: 上面的字 }] */
  async function all(selector) {
    const out = []
    for (const r of await scopes()) for (const e of (await mp.send('Element.getElements', { elementId: r.elementId, pageId: p.pageId, nodeId: r.nodeId, selector })).elements) out.push({ e, t: await textOf(e) })
    return out
  }
  /** 点一下：选择器里字包含 text 的第 nth 个。exact 为真要一字不差 */
  async function tap(selector, text = '', nth = 0, { exact = false, wait = 1600 } = {}) {
    const l = (await all(selector)).filter((x) => (exact ? x.t === text : x.t.includes(text)))
    if (!l[nth]) throw new Error('找不到 ' + selector + ' 写着 ' + text)
    await mp.send('Element.tap', { elementId: l[nth].e.elementId, pageId: p.pageId }); await sleep(wait); return l[nth].t
  }
  /** 带 data-qa 的元素（6.3 起关键按钮都带） */
  const qa = (name) => all(`[data-qa="${name}"]`)
  const tapQa = async (name, nth = 0) => { const l = await qa(name); if (!l[nth]) throw new Error('找不到 data-qa=' + name); await mp.send('Element.tap', { elementId: l[nth].e.elementId, pageId: p.pageId }); await sleep(1600) }
  /** 往第 nth 个输入框里填字 */
  async function type(nth, value) {
    const l = await all('input')
    if (!l[nth]) throw new Error('找不到第 ' + nth + ' 个输入框，共 ' + l.length)
    await mp.send('Element.callFunction', { elementId: l[nth].e.elementId, pageId: p.pageId, functionName: 'input.input', args: [String(value)] }); await sleep(300)
  }
  /** 第 nth 个 picker 选成 value（日期、时间这种） */
  async function pick(nth, value) {
    const l = await all('picker')
    if (!l[nth]) throw new Error('找不到第 ' + nth + ' 个选择器')
    await mp.send('Element.triggerEvent', { elementId: l[nth].e.elementId, pageId: p.pageId, type: 'change', detail: { value } }); await sleep(400)
  }
  /** 关掉开着的弹层（点 ✕） */
  async function close() {
    for (const sel of ['.as-btn-c', '.btn-dark', '.as-btn']) { const l = (await all(sel)).filter((x) => x.t === '✕'); if (l[0]) { await mp.send('Element.tap', { elementId: l[0].e.elementId, pageId: p.pageId }); await sleep(700); return true } }
    return false
  }
  const nav = (label) => tap('.flex-1.py-2.rounded-full', label)
  let ok = 0, bad = 0
  const check = (label, good, extra = '') => { good ? ok++ : bad++; console.log((good ? '对  ' : '不对 ') + label + (extra ? '  ' + extra : '')); return !!good }
  const shot = async (file) => { await sleep(700); await mp.shot(file); console.log('拍了', file.split('/').pop()) }
  const errors = () => mp.logs.filter((l) => (l.params && l.params.type === 'error') || l.method === 'App.exceptionThrown').map((l) => JSON.stringify(l.params).slice(0, 300))
  const done = () => { console.log(`对 ${ok} 条，不对 ${bad} 条`); console.log('报错：', errors().join('\n') || '没有'); mp.close(); return bad === 0 && errors().length === 0 }
  return { mp, api, post, goPage, all, tap, qa, tapQa, type, pick, close, nav, check, shot, errors, done, page: () => p, counts: () => ({ ok, bad }) }
}
