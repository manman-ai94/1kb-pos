// 改前（补）：工作台上那几块点进去，现在已经有的几页是什么样（业绩、记账、今日订单、出品、交班）。只看不改。
// 用法：node walk2.mjs <放 shop.json 的文件夹>
import { readFileSync, writeFileSync } from 'node:fs'
import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'

const shop = JSON.parse(readFileSync(process.argv[2].replace(/\/$/, '') + '/shop.json', 'utf8'))
const OUT = '/Users/man/酒吧收银系统/界面稿/减法稿-工作台-2026-12-08/改前/'
const mp = await connect()
const log = []
const note = (s) => { log.push(s); console.log(s) }
const clean = (a) => a.map((t) => t.replace(/\s+/g, ' ').trim()).filter(Boolean)
const shot = async (name, what) => { await sleep(1200); await mp.shot(OUT + name + '.png'); note(`[图] ${name}：${what}`) }
// 等到了某一页（最多 8 秒）
const at = async (path) => { for (let i = 0; i < 32; i++) { if ((await mp.page()).path === path) return true; await sleep(250) } return false }
const back = async () => { await mp.wx('navigateBack'); await at('pages/home/index'); await sleep(800) }

try {
  note('登录后到：' + (await mp.loginWith(shop.partner.username, shop.partner.password)))
  await sleep(3000)

  await mp.tapText('.nav-item', '业绩'); await sleep(1800)
  const pf = await mp.inside('PerfPanel')
  note('业绩页能点的：' + clean(await pf.taps()).join(' | '))
  await shot('P1-业绩', '底部导航"业绩"：今天每个人的排行')

  await mp.tapText('.nav-item', '记账'); await sleep(1800)
  await shot('P2-记账', '底部导航"记账"：这个月收了多少、花了多少、还剩多少')

  await mp.tapText('.nav-item', '工作台'); await sleep(2500)
  let wb = await mp.inside('WorkBoss')
  await wb.tapText('.wk-more', '今日订单')
  note('今日订单：' + ((await at('pages/orders/index')) ? '到了' : '没到'))
  await sleep(1500)
  note('今日订单顶上的切换：' + clean(await mp.texts('.seg-item')).join(' | '))
  await shot('P3-今日订单', '今日订单')
  for (const [k, name] of [['退单', 'P4-今日订单-退单'], ['赠送', 'P5-今日订单-赠送'], ['退款', 'P6-今日订单-退款']]) {
    await mp.tapText('.seg-item', k); await sleep(900)
    await shot(name, '今日订单切到"' + k + '"')
  }
  await back()

  wb = await mp.inside('WorkBoss')
  await wb.tapText('.wk-shift', '今天')
  note('出品页：' + ((await at('pages/output/index')) ? '到了' : '没到'))
  await sleep(1500)
  await shot('P7-出品', '出品页')
  await back()

  wb = await mp.inside('WorkBoss')
  await wb.tap('.wk-shift-btn')
  note('交班页：' + ((await at('pages/shift/index')) ? '到了' : '没到'))
  await sleep(2000)
  await shot('P8-交班', '交班页（有交班权限的人看到的交班单）')
  await back()
} catch (e) {
  note('走到一半出错：' + e.message)
  await mp.shot(OUT + '99-出错时.png').catch(() => {})
}
const errs = mp.logs.filter((l) => (l.params && l.params.type === 'error') || l.method === 'App.exceptionThrown').map((l) => JSON.stringify(l.params).slice(0, 300))
note('小程序报错：' + (errs.length ? errs.join('\n') : '没有'))
writeFileSync(OUT + '拍的记录-补.txt', log.join('\n') + '\n')
await mp.wx('clearStorageSync'); await mp.go('/pages/login/index')
mp.close()
