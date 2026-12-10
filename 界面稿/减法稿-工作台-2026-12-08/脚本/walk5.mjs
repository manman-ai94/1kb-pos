// 改前（再补两张）：服务员在桌台页上点开一张有待出品的桌，面板是什么样；桌台页划到底是什么样。只看不改（只开面板、不点里面的按钮）。
// 用法：node walk5.mjs <放 shop.json 的文件夹>
import { readFileSync, appendFileSync } from 'node:fs'
import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'

const shop = JSON.parse(readFileSync(process.argv[2].replace(/\/$/, '') + '/shop.json', 'utf8'))
const OUT = '/Users/man/酒吧收银系统/界面稿/减法稿-工作台-2026-12-08/改前/'
const mp = await connect()
const log = []
const note = (s) => { log.push(s); console.log(s) }
const shot = async (name, what) => { await sleep(1200); await mp.shot(OUT + name + '.png'); note(`[图] ${name}：${what}`) }

try {
  note('【服务员】登录后到：' + (await mp.loginWith(shop.waiter.username, shop.waiter.password)))
  await sleep(3000)
  await mp.tapText('.nav-item', '桌台'); await sleep(2200)
  await mp.evalApp(function () { wx.pageScrollTo({ scrollTop: 9999, duration: 0 }) })
  await sleep(1000)
  await shot('T10-店员-桌台-划到底', '桌台页划到底')
  await mp.evalApp(function () { wx.pageScrollTo({ scrollTop: 0, duration: 0 }) })
  await sleep(800)
  await mp.tapText('.tile', 'B2'); await sleep(1800)
  await shot('T11-店员-桌台-点开B2', '点开有待出品的 B2：面板里每一轮后面有"出品"')
} catch (e) {
  note('走到一半出错：' + e.message)
  await mp.shot(OUT + '99-出错时.png').catch(() => {})
}
const errs = mp.logs.filter((l) => (l.params && l.params.type === 'error') || l.method === 'App.exceptionThrown').map((l) => JSON.stringify(l.params).slice(0, 300))
note('小程序报错：' + (errs.length ? errs.join('\n') : '没有'))
appendFileSync(OUT + '拍的记录-店员那几页.txt', log.join('\n') + '\n')
await mp.wx('clearStorageSync'); await mp.go('/pages/login/index')
mp.close()
