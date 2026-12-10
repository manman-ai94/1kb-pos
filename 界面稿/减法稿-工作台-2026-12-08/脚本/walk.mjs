// 改前：用"合伙人"（十样权限全开，何吉在体验版里用的那种账号）登录，把登录后的第一屏（老板工作台）从头到尾拍下来，
// 量每一块在页面上的位置，数一数这一页上能点的东西。只看不点（除了登录）。连的是本机后端、临时测试店。
// 用法：node walk.mjs <放 shop.json 的文件夹>
import { readFileSync, mkdirSync, writeFileSync } from 'node:fs'
import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'

const shop = JSON.parse(readFileSync(process.argv[2].replace(/\/$/, '') + '/shop.json', 'utf8'))
const OUT = '/Users/man/酒吧收银系统/界面稿/减法稿-工作台-2026-12-08/改前/'
mkdirSync(OUT, { recursive: true })
const mp = await connect()
const log = []
const note = (s) => { log.push(s); console.log(s) }
const clean = (a) => a.map((t) => t.replace(/\s+/g, ' ').trim()).filter(Boolean)
// 量页面上的东西（组件里面的用 ">>>" 跨进去）：回每一个的上沿、下沿（相对屏幕顶上）
const rects = (selector) => mp.evalApp(function (sel) {
  return new Promise(function (res) {
    wx.createSelectorQuery().selectAll(sel).boundingClientRect(function (list) {
      res((list || []).map(function (r) { return { top: r.top, bottom: r.bottom, left: r.left, right: r.right } }))
    }).exec()
  })
}, selector)
const scrollTo = async (y) => {
  await mp.evalApp(function (top) { wx.pageScrollTo({ scrollTop: top, duration: 0 }) }, y)
  await sleep(900)
  const band = await rects('.band')
  return band.length ? Math.round(-band[0].top) : null
}
const r0 = (n) => Math.round(n)

async function capture(tag, who, what) {
  const path = await mp.loginWith(who.username, who.password)
  note(`【${what}】登录后到：${path}`)
  await sleep(3500) // 工作台上的数一样一样各取各的，等它们都回来
  await scrollTo(0)
  note('标题区：' + clean(await mp.texts('.band-small')).join(' | ') + ' / ' + clean(await mp.texts('.band-title')).join(' | '))
  note('底部导航：' + clean(await mp.texts('.nav-item')).join(' | '))
  const win = await mp.evalApp(function () { var s = wx.getSystemInfoSync(); return { w: s.windowWidth, h: s.windowHeight, sh: s.screenHeight } })
  const panel = (await rects('.panel'))[0]
  const pageH = r0(panel.bottom)
  note(`屏幕 ${win.w}×${win.h}（整屏高 ${win.sh}）；这一页从头到尾高 ${pageH}，是 ${(pageH / win.h).toFixed(2)} 屏`)
  // 每一块在页面上的位置（滚到最顶上时量的，所以就是离页面顶上多远）
  const blocks = []
  const mark = async (name, selector, index = 0) => {
    const list = await rects(selector)
    if (list[index]) { blocks.push({ name, top: r0(list[index].top), bottom: r0(list[index].bottom) }); note(`  ${name}：${r0(list[index].top)} 到 ${r0(list[index].bottom)}（高 ${r0(list[index].bottom - list[index].top)}），在第 ${Math.floor(list[index].top / win.h) + 1} 屏`) }
    else note(`  ${name}：这一页上没有`)
  }
  if (tag === 'B') {
    await mark('实收', '.panel >>> .wb-income')
    await mark('今日支出、今日结余', '.panel >>> .wb-ledger')
    await mark('小结', '.panel >>> .dg')
    await mark('收款方式', '.panel >>> .wb-methods')
    await mark('待办', '.panel >>> .wk-todo-col .wk-list', 0)
    await mark('店员业绩', '.panel >>> .wk-todo-col .wk-list', 1)
    await mark('赠送、退单、退款', '.panel >>> .wb-loss')
    await mark('出品', '.panel >>> .wk-shift', 0)
    await mark('本班', '.panel >>> .wk-shift', 1)
    note('  标题（黑体小标题）：' + clean(await (await mp.inside('WorkBoss')).texts('.wk-title')).join(' | '))
    const wb = await mp.inside('WorkBoss')
    const taps = clean(await wb.taps())
    note(`老板工作台里能点的有 ${taps.length} 处（不算底部导航、头像、小结的两个箭头）：`)
    taps.forEach((t, i) => note(`  ${i + 1}. ${t}`))
    const dg = await wb.inside('DigestCard').catch(() => null)
    if (dg) {
      note('小结里能点的：' + clean(await dg.taps()).join(' | '))
      note('小结写的：' + clean(await dg.texts('.dg-head')).join(' ') + '；' + clean(await dg.texts('.dg-line')).map((t, i) => `(${i + 1}) ${t}`).join(' '))
    }
    note('这一页上带 ¥ 的数有 ' + (await rects('.panel >>> .money-sign')).length + ' 个（另有大字的实收 1 个）')
  } else {
    const ws = await mp.inside('WorkStaff')
    const taps = clean(await ws.taps())
    note(`店员工作台里能点的有 ${taps.length} 处：` + taps.join(' | '))
    note('  标题：' + clean(await ws.texts('.wk-title')).join(' | '))
  }
  // 从头到尾拍：每次往下滚 600，记下实际滚到了哪
  const shots = []
  for (let k = 0, y = 0; ; k++, y += 600) {
    const at = await scrollTo(y)
    const name = `${tag}${k}`
    await mp.shot(`${OUT}${name}.png`)
    shots.push({ name, scrollTop: at })
    note(`[图] ${name}.png：滚到 ${at}`)
    if (at == null || at < y || at + win.h >= pageH) break
  }
  await scrollTo(0)
  return { tag, what, win, pageH, blocks, shots }
}

const result = []
try {
  result.push(await capture('B', shop.partner, '合伙人：老板工作台'))
  result.push(await capture('S', shop.waiter, '服务员：店员工作台'))
} catch (e) {
  note('走到一半出错：' + e.message)
  await mp.shot(OUT + '99-出错时.png').catch(() => {})
}
const errs = mp.logs.filter((l) => (l.params && l.params.type === 'error') || l.method === 'App.exceptionThrown').map((l) => JSON.stringify(l.params).slice(0, 300))
note('小程序报错：' + (errs.length ? errs.join('\n') : '没有'))
writeFileSync(OUT + '量的结果.json', JSON.stringify(result, null, 1))
writeFileSync(OUT + '拍的记录.txt', log.join('\n') + '\n')
// 拍完退回登录页（不留着登录）
await mp.wx('clearStorageSync'); await mp.go('/pages/login/index')
mp.close()
