// 在微信开发者工具的模拟器里点小程序的小工具（走开发者工具官方的自动化接口，本机 9420 端口）。
// 用法：import { connect } from '<本文件>'; const mp = await connect(); await mp.login('erlou'); await mp.shot('/路径/x.png'); mp.close()
// 密码由它自己从 代码/本机测试账号.md 里读，不打印、不外传。
//
// 页面自己的东西直接找：mp.tap('.x')、mp.tapText('.btn', '结清')、mp.texts('.x')、mp.value('.pp-amount-input')、mp.classOf('.x')。
// 组件里面的东西（桌台详情、存酒、记一笔、团购券这些面板）从页面上找不到，要先进组件：
//   const td = await mp.inside('TableDetail'); await td.tapText('.td-main-btn', '开台')
//   组件套组件的再进一层：const ex = await (await mp.inside('LedgerPanel')).inside('ExpenseSheet')
// 留意三件事（2026-12-06 走查时摸出来的）：
//   1. 这里的"点"不管东西有没有被挡住、面板是不是收着，都点得到；真人点不到的它也能点。验"能不能点"要看 class（btn-off、is-open）。
//   2. 输入框里的字用 value() 读，texts() 读不到。
//   3. 取右上角胶囊按钮的位置用 mp.evalApp(function () { return wx.getMenuButtonBoundingClientRect() })；
//      mp.wx('getMenuButtonBoundingClientRect') 会一直等到超时。量页面上某个东西的位置同样在 evalApp 里用 wx.createSelectorQuery()。
import { readFileSync, writeFileSync } from 'node:fs'
import { randomUUID } from 'node:crypto'

const ACCOUNTS = '/Users/man/酒吧收银系统/代码/本机测试账号.md'
function passwordOf(account) {
  for (const line of readFileSync(ACCOUNTS, 'utf8').split('\n')) {
    const cols = line.split('|').map((s) => s.trim())
    if (cols.length >= 5 && cols[2] === account) return cols[3].replace(/^`+|`+$/g, '')
  }
  throw new Error('本机测试账号.md 里找不到账号 ' + account)
}
export const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

export async function connect(port = 9420) {
  const ws = new WebSocket('ws://127.0.0.1:' + port)
  await new Promise((res, rej) => { ws.onopen = res; ws.onerror = () => rej(new Error('连不上自动化接口 ' + port)) })
  const waiting = new Map()
  const logs = []
  ws.onmessage = (ev) => {
    const m = JSON.parse(ev.data)
    if (m.id && waiting.has(m.id)) {
      const { res, rej } = waiting.get(m.id); waiting.delete(m.id)
      m.error ? rej(new Error(m.error.message || JSON.stringify(m.error))) : res(m.result)
    } else if (m.method === 'App.logAdded' || m.method === 'App.exceptionThrown') logs.push(m)
  }
  const send = (method, params = {}) => new Promise((res, rej) => {
    const id = randomUUID(); waiting.set(id, { res, rej })
    ws.send(JSON.stringify({ id, method, params }))
    setTimeout(() => { if (waiting.has(id)) { waiting.delete(id); rej(new Error('超时：' + method)) } }, 20000)
  })
  await send('App.enableLog').catch(() => {})
  const mp = {
    send, logs,
    close: () => ws.close(),
    page: () => send('App.getCurrentPage'),
    stack: async () => (await send('App.getPageStack')).pageStack,
    wx: async (method, ...args) => (await send('App.callWxMethod', { method, args })).result,
    evalApp: async (fn, ...args) => (await send('App.callFunction', { functionDeclaration: fn.toString(), args })).result,
    async el(selector) { const p = await mp.page(); const r = await send('Page.getElement', { selector, pageId: p.pageId }); return { ...r, pageId: p.pageId } },
    async els(selector) { const p = await mp.page(); const r = await send('Page.getElements', { selector, pageId: p.pageId }); return r.elements.map((e) => ({ ...e, pageId: p.pageId })) },
    async has(selector) { return (await mp.els(selector)).length },
    async tap(selector, index = 0) { const list = await mp.els(selector); if (!list[index]) throw new Error('找不到 ' + selector + ' [' + index + ']，共 ' + list.length); await send('Element.tap', { elementId: list[index].elementId, pageId: list[index].pageId }) },
    async tapText(selector, text) {
      const list = await mp.els(selector)
      for (const e of list) {
        const t = (await send('Element.getDOMProperties', { elementId: e.elementId, pageId: e.pageId, names: ['innerText'] })).properties[0]
        if ((t || '').trim().includes(text)) { await send('Element.tap', { elementId: e.elementId, pageId: e.pageId }); return true }
      }
      throw new Error(`找不到写着"${text}"的 ${selector}，共 ${list.length} 个`)
    },
    async texts(selector) {
      const out = []
      for (const e of await mp.els(selector)) out.push(((await send('Element.getDOMProperties', { elementId: e.elementId, pageId: e.pageId, names: ['innerText'] })).properties[0] || '').trim())
      return out
    },
    async input(selector, value, index = 0) { const list = await mp.els(selector); if (!list[index]) throw new Error('找不到输入框 ' + selector); await send('Element.callFunction', { elementId: list[index].elementId, pageId: list[index].pageId, functionName: 'input.input', args: [value] }) },
    // 输入框里现在的字（texts 读不到输入框里的字）
    async value(selector, index = 0) { const list = await mp.els(selector); if (!list[index]) return null; return (await send('Element.getProperties', { elementId: list[index].elementId, pageId: list[index].pageId, names: ['value'] })).properties[0] },
    // 某个元素的 class：看按钮是不是灰的（btn-off）、选项是不是亮着（is-on）、面板是不是开着（is-open）
    async classOf(selector, index = 0) { const list = await mp.els(selector); if (!list[index]) return null; return (await send('Element.getAttributes', { elementId: list[index].elementId, pageId: list[index].pageId, names: ['class'] })).attributes[0] },
    async wxml(selector = 'page') { const e = await mp.el(selector); return (await send('Element.getWXML', { elementId: e.elementId, pageId: e.pageId, type: 'outer' })).wxml },
    async data(path) { const p = await mp.page(); return (await send('Page.getData', { pageId: p.pageId, path })).data },
    async shot(file) { const r = await send('App.captureScreenshot'); writeFileSync(file, Buffer.from(r.data, 'base64')); return file },
    async go(url) { await mp.wx('reLaunch', { url }); await sleep(1500) },
    // 用给定的账号密码登录（临时测试店用；密码只在脚本里传，不打印）
    async loginWith(username, password) {
      await mp.wx('clearStorageSync'); await mp.go('/pages/login/index')
      await mp.input('.k63-lg-input', username, 0)
      await mp.input('.k63-lg-input', password, 1)
      await mp.tap('.k63-lg-cta'); await sleep(2500)
      return (await mp.page()).path
    },
    // 进到某个自定义组件里面去找（组件里的东西从页面上直接找不到）。
    // comp 是组件的名字，'TableDetail'、'table-detail' 都行。组件套组件的（记账页里的"记一笔"），在拿回来的东西上再调一次 inside。
    // 2026-12-06 摸出来的：uni-app 编出来的组件在小程序里的标签名是它的路径（components/TableDetail），
    // 选择器里斜杠要转义才找得到；找到的外壳带一个 nodeId，往里找时要把它带上。">>>" 这种写法这里不认（只会把前半截的元素还回来）
    async inside(comp, index = 0) {
      const p = await mp.page()
      const tagOf = (name) => 'components\\/' + name.split('-').map((x) => x.slice(0, 1).toUpperCase() + x.slice(1)).join('')
      const textOf = async (e) => ((await send('Element.getDOMProperties', { elementId: e.elementId, pageId: p.pageId, names: ['innerText'] })).properties[0] || '').replace(/\s+/g, ' ').trim()
      const scope = (root, label) => {
        const q = async (selector) => (await send('Element.getElements', { elementId: root.elementId, pageId: p.pageId, nodeId: root.nodeId, selector })).elements
        return {
          els: q,
          has: async (selector) => (await q(selector)).length,
          texts: async (selector) => { const out = []; for (const e of await q(selector)) out.push(await textOf(e)); return out },
          taps: async () => { const out = []; for (const e of await q('.tap')) out.push(await textOf(e)); return out.map((t) => t || '(图标)') },
          tap: async (selector, i = 0) => { const l = await q(selector); if (!l[i]) throw new Error(label + ' 里找不到 ' + selector + ' [' + i + ']，共 ' + l.length); await send('Element.tap', { elementId: l[i].elementId, pageId: p.pageId }) },
          tapText: async (selector, text) => { const l = await q(selector); for (const e of l) { if ((await textOf(e)).includes(text)) { await send('Element.tap', { elementId: e.elementId, pageId: p.pageId }); return true } } throw new Error(`${label} 里找不到写着"${text}"的 ${selector}，共 ${l.length} 个`) },
          input: async (selector, value, i = 0) => { const l = await q(selector); if (!l[i]) throw new Error(label + ' 里找不到输入框 ' + selector); await send('Element.callFunction', { elementId: l[i].elementId, pageId: p.pageId, functionName: 'input.input', args: [value] }) },
          value: async (selector, i = 0) => { const l = await q(selector); if (!l[i]) return null; return (await send('Element.getProperties', { elementId: l[i].elementId, pageId: p.pageId, names: ['value'] })).properties[0] },
          classOf: async (selector, i = 0) => { const l = await q(selector); if (!l[i]) return null; return (await send('Element.getAttributes', { elementId: l[i].elementId, pageId: p.pageId, names: ['class'] })).attributes[0] },
          wxml: async () => (await send('Element.getWXML', { elementId: root.elementId, pageId: p.pageId, nodeId: root.nodeId, type: 'outer' })).wxml,
          inside: async (name, i = 0) => { const l = await q(tagOf(name)); if (!l[i]) throw new Error(label + ' 里没有组件 ' + name); return scope(l[i], label + ' > ' + name) },
        }
      }
      const roots = (await send('Page.getElements', { selector: tagOf(comp), pageId: p.pageId })).elements
      if (!roots[index]) throw new Error('页面上没有组件 ' + comp)
      return scope(roots[index], comp)
    },
    // 现在页面上能点的东西（class 里带 tap 的）上写的字
    async taps() { return (await mp.texts('.tap')).map((t) => t.replace(/\s+/g, ' ')).filter(Boolean) },
    // 用本机测试账号登录：密码这里自己读，不打印
    async login(account) {
      await mp.wx('clearStorageSync'); await mp.go('/pages/login/index')
      await mp.input('.k63-lg-input', account, 0)
      await mp.input('.k63-lg-input', passwordOf(account), 1)
      await mp.tap('.k63-lg-cta'); await sleep(2500)
      return (await mp.page()).path
    },
  }
  return mp
}
