// 在微信开发者工具的模拟器里，用真的"点"把 6.2 对照页的主线走一遍（原型的演示数据，不连后端）：
// 空台 T1 开台并点单 → 加两样 → 落单 → 去结账 → 收款码 → 模拟到账 → 清台。每点一下看数据变没变。
// 用法（在 代码/ 里，开发者工具开着 dist/build/mp-weixin、自动化端口 9420）：node <本文件>
import { readdirSync } from 'node:fs'
import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'
const V = '/Users/man/酒吧收银系统/代码/app/src/v62/'
const names = (d) => readdirSync(V + d).filter((f) => f.endsWith('.vue')).map((f) => f.slice(0, -4))
const TAGS = [...names('').map((n) => 'v62\\/' + n), ...names('views').map((n) => 'v62\\/views\\/' + n), ...names('overlays').map((n) => 'v62\\/overlays\\/' + n)]
const mp = await connect(9420)
await mp.go('/pages/demo62/index'); await sleep(2500)
const p = await mp.page()
// 组件一层套一层，页面上直接找不到里面的东西：从页面起一层层进每个组件去找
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
async function tap(selector, text, nth = 0) {
  let k = 0
  for (const r of await scopes()) {
    const l = (await mp.send('Element.getElements', { elementId: r.elementId, pageId: p.pageId, nodeId: r.nodeId, selector })).elements
    for (const e of l) { const t = await textOf(e); if (t.includes(text) && k++ === nth) { await mp.send('Element.tap', { elementId: e.elementId, pageId: p.pageId }); await sleep(700); return t } }
  }
  throw new Error('找不到 ' + selector + ' 写着 ' + text)
}
const st = () => mp.evalApp(function () {
  var s = getApp().__v62.state, t = s.tables.find(function (x) { return x.id === 'T1' })
  var items = (t.subBills || []).reduce(function (a, b) { return a.concat(b.items || []) }, [])
  return { status: t.status, sub: s.subScreen, items: items.length, draft: (s.orderDraft || []).length, orders: s.orders.length, overlay: getApp().__v62.ui.overlay ? getApp().__v62.ui.overlay.name : null }
})
let ok = 0, bad = 0
const check = async (label, fn) => { const s = await st(); const good = fn(s); good ? ok++ : bad++; console.log((good ? '对  ' : '不对 ') + label + '  ' + JSON.stringify(s)) }
await mp.evalApp(function () { getApp().__v62.switchRole('staff'); return 1 }); await sleep(600)
const before = await st()
await check('开始：T1 是空台', (s) => s.status === 'empty')
await tap('.rounded-_18px_', 'T1');               await check('点 T1：出开台面板', (s) => s.overlay === 'EmptyTableSheet')
await tap('.as-btn', '开台并点单');                 await check('点"开台并点单"：T1 开了、到点单页', (s) => s.status !== 'empty' && s.sub === 'ordering')
await tap('.as-btn-c', '+', 0);                   await check('点第一个加号：草稿 1 样', (s) => s.draft === 1)
await tap('.as-btn-c', '+', 1);                   await check('点第二个加号：草稿 2 样', (s) => s.draft === 2)
await tap('.as-btn', '落单并出吧台票');              await check('点"落单"：单上 2 样以上、草稿清空', (s) => s.items >= 2 && s.draft === 0)
const s1 = await st(); if (s1.overlay !== 'TableDetailSheet') { await mp.evalApp(function () { var F = getApp().__v62; F.state.subScreen = null; F.openTableDetail('T1'); return 1 }); await sleep(600) }
await tap('.as-btn', '去结账');                    await check('点"去结账"：到结账页', (s) => s.sub === 'checkout')
await tap('.as-btn', '收款码');                    await check('点"收款码"：出收款码', (s) => s.overlay === 'WhiteQrPaymentModal')
await tap('.as-btn', '模拟客人已扫码到账');           await check('点"模拟到账"：T1 变待清台、多一张订单', (s) => s.status === 'pending_clear' && s.orders === before.orders + 1)
await mp.evalApp(function () { var F = getApp().__v62; F.closeOverlay(); F.state.subScreen = null; F.state.tab = 'tables'; return 1 }); await sleep(600)
await tap('.rounded-_18px_', 'T1');               await check('点待清台的 T1：出清台面板', (s) => s.overlay === 'PendingClearSheet')
await tap('.as-btn', '确认清台');                  await check('点"确认清台"：T1 回到空台', (s) => s.status === 'empty')
console.log('对 ' + ok + ' 条，不对 ' + bad + ' 条')
mp.close()
