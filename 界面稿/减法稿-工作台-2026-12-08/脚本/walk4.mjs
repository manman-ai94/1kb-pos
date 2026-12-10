// 改前（再补）：店员那边现在的几页（桌台、存酒、今日订单、沽清、交班、我的），和老板看到的桌台、存酒。只看不改。
// 为"功能梳理"那一版稿子拍的：这几页以后放在哪要重排，先把现在的样子留下。
// 用法：node walk4.mjs <放 shop.json 的文件夹>      跟 setup.mjs 一样，要在早上 6 点前拍完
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
const back = async () => { await mp.wx('navigateBack'); await at('pages/home/index'); await sleep(900) }
const step = async (what, fn) => { try { await fn() } catch (e) { note(`${what}：没拍成（${e.message}）`) } }

try {
  // ---------- 服务员（什么权限都没开）----------
  note('【服务员】登录后到：' + (await mp.loginWith(shop.waiter.username, shop.waiter.password)))
  await sleep(3000)
  note('底部导航：' + clean(await mp.texts('.nav-item')).join(' | '))

  await step('桌台', async () => {
    await mp.tapText('.nav-item', '桌台'); await sleep(2200)
    note('桌台页顶上那张卡片：' + clean(await mp.texts('.stat')).join(' | '))
    note('桌台页的分区：' + clean(await mp.texts('.tab')).join(' | '))
    await shot('T1-店员-桌台', '底部导航"桌台"（服务员）')
  })
  await step('存酒', async () => {
    await mp.tapText('.nav-item', '存酒'); await sleep(2200)
    await shot('T2-店员-存酒', '底部导航"存酒"（服务员）')
  })
  await mp.tapText('.nav-item', '工作台'); await sleep(2200)
  await step('今日订单', async () => {
    const ws = await mp.inside('WorkStaff')
    await ws.tapText('.wk-more', '今日订单')
    note('今日订单（服务员）：' + ((await at('pages/orders/index')) ? '到了' : '没到'))
    await sleep(1500)
    note('今日订单顶上的切换（服务员）：' + (clean(await mp.texts('.seg-item')).join(' | ') || '没有'))
    await shot('T3-店员-今日订单', '店员工作台"今日订单"点进去')
    await back()
  })
  await step('沽清', async () => {
    const ws = await mp.inside('WorkStaff')
    await ws.tapText('.wk-quick-btn', '沽清')
    note('沽清页：' + ((await at('pages/soldout/index')) ? '到了' : '没到'))
    await sleep(1500)
    await shot('T4-沽清', '店员工作台"沽清"点进去')
    await back()
  })
  await step('交班', async () => {
    const ws = await mp.inside('WorkStaff')
    await ws.tap('.wk-shift-btn')
    note('交班页（服务员）：' + ((await at('pages/shift/index')) ? '到了' : '没到'))
    await sleep(2000)
    await shot('T5-店员-交班', '店员工作台"本班"的按钮点进去（没有交班权限的人看到的）')
    await back()
  })
  await step('我的', async () => {
    await mp.tap('.band-me'); await sleep(1500)
    await shot('T6-店员-我的', '标题右边的头像点进去')
  })

  // ---------- 合伙人（十样权限全开）----------
  note('【合伙人】登录后到：' + (await mp.loginWith(shop.partner.username, shop.partner.password)))
  await sleep(3000)
  note('底部导航：' + clean(await mp.texts('.nav-item')).join(' | '))
  await step('桌台（合伙人）', async () => {
    await mp.tapText('.nav-item', '桌台'); await sleep(2200)
    await shot('T7-老板-桌台', '底部导航"桌台"（合伙人）')
  })
  await step('存酒（合伙人）', async () => {
    await mp.tapText('.nav-item', '存酒'); await sleep(2200)
    await shot('T8-老板-存酒', '底部导航"存酒"（合伙人）')
  })
  await step('我的（合伙人）', async () => {
    await mp.tap('.band-me'); await sleep(1500)
    await shot('T9-老板-我的', '标题右边的头像点进去（合伙人）')
  })
} catch (e) {
  note('走到一半出错：' + e.message)
  await mp.shot(OUT + '99-出错时.png').catch(() => {})
}
const errs = mp.logs.filter((l) => (l.params && l.params.type === 'error') || l.method === 'App.exceptionThrown').map((l) => JSON.stringify(l.params).slice(0, 300))
note('小程序报错：' + (errs.length ? errs.join('\n') : '没有'))
writeFileSync(OUT + '拍的记录-店员那几页.txt', log.join('\n') + '\n')
// 拍完退回登录页（不留着登录）
await mp.wx('clearStorageSync'); await mp.go('/pages/login/index')
mp.close()
