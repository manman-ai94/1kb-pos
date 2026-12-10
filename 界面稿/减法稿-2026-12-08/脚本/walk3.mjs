// 改前（补，接 walk2）：一、把临时店的五条优惠勾上所有岗位（建店时"合伙人"还没建，所以结账页没出优惠那一行）；
// 二、A2：金汤力（要选规格）、出品、现金；三、服务员（什么权限都没开）看到的第一屏、面板、结账页。
// 用法：node walk3.mjs <放 shop.json 的文件夹>
import { readFileSync, writeFileSync } from 'node:fs'
import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'
import { call, login } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'

const shop = JSON.parse(readFileSync(process.argv[2].replace(/\/$/, '') + '/shop.json', 'utf8'))
const OUT = '/Users/man/酒吧收银系统/界面稿/减法稿-2026-12-08/改前/'
const log = []
let taps = 0
const note = (s) => { log.push(s); console.log(s) }
const clean = (a) => a.map((t) => t.replace(/\s+/g, ' ').trim()).filter(Boolean)

// ---------- 一、优惠勾上所有岗位 ----------
try {
  const A = { tenantId: shop.tenantId, token: await login(shop.tenantId, shop.username, shop.password) }
  const pos = (await call('GET', '/bar/staff/position-list', A)).data
  const list = (await call('GET', '/bar/promo/list', A)).data
  for (const x of list) {
    const body = { id: x.id, name: x.name, type: x.type, rate: x.rate, categoryIds: x.categoryIds, productIds: x.productIds, threshold: x.threshold, reduce: x.reduce, giftProductId: x.giftProductId, days: x.days, startTime: x.startTime, endTime: x.endTime, positionIds: pos.map((p) => p.id) }
    const r = await call('POST', '/bar/promo/update', { ...A, body })
    if (r.code !== 0) note(`改优惠 ${x.name} 没成：${r.code} ${r.msg}`)
  }
  const after = (await call('GET', '/bar/promo/list', A)).data
  note('优惠现在适用的岗位：' + after.map((x) => `${x.name}=${x.positionText}`).join('、'))
} catch (e) { note('改优惠出错：' + e.message) }

const mp = await connect()
const shot = async (name, what, wait = 900) => { await sleep(wait); await mp.shot(OUT + name + '.png'); note(`[图] ${name}：${what}（这一段点了 ${taps} 下）`) }
const tap = async (what, fn, wait = 1300) => { await fn(); taps++; note(`第 ${taps} 下：${what}`); await sleep(wait) }

try {
  // ---------- 二、A2：带规格的酒、出品、现金 ----------
  note('== 二、A2：金汤力（要选规格）、出品、现金 ==')
  note('现在在：' + (await mp.page()).path + '；面板开着吗：' + ((await mp.els('.sheet.is-open')).length ? '开着' : '收起了'))
  await shot('12c-清台后回到桌台', '清了台以后自己回到桌台页', 300)
  if ((await mp.els('.sheet.is-open')).length) { await mp.tap('.mask'); await sleep(700) }
  taps = 0
  await tap('点 A2', () => mp.tapText('.tile', 'A2'))
  let td = await mp.inside('TableDetail')
  await tap('点"开台"', () => td.tapText('.td-main-btn', '开台'), 1800)
  td = await mp.inside('TableDetail')
  await tap('点"点单"', () => td.tapText('.td-main-btn', '点单'), 2200)
  const names = clean(await mp.texts('.op-item .op-name'))
  await tap('点"金汤力"的加号', () => mp.tap('.op-item .st-plus', names.findIndex((n) => n.includes('金汤力'))), 900)
  note('选规格面板上能点的：' + clean(await mp.texts('.pick .tap')).join(' | '))
  await shot('20-选规格', '有规格的酒：先选规格')
  await tap('点"加入 ¥68"', () => mp.tap('.pick-go'), 900)
  await tap('点"下单"', () => mp.tap('.op-bar-go'), 2200)
  td = await mp.inside('TableDetail')
  await tap('点"出品"', () => td.tap('.td-made'), 1500)
  td = await mp.inside('TableDetail')
  note('出品以后面板上能点的：' + clean(await td.taps()).join(' | '))
  await shot('21-出品以后', '出品以后的面板')
  await tap('点"结账 ¥68"', () => td.tapText('.td-main-btn', '结账'), 2400)
  note('结账页上能点的（含收着的面板里的）：' + clean(await mp.taps()).join(' | '))
  await shot('08b-结账页-有预设优惠', '结账页（店里有预设优惠时）')
  await tap('点底部的"收款"', () => mp.tap('.pp-bar-go'), 900)
  await tap('点"现金"', () => mp.tapText('.pp-actions .btn', '现金'), 900)
  note('现金确认面板上的按钮：' + clean(await mp.texts('.cf-actions .btn')).join(' | '))
  await shot('22-现金确认', '现金：先确认金额')
  await tap('点"确认收款"', () => mp.tapText('.cf-actions .btn', '确认收款'), 2000)
  note('收完按钮：' + clean(await mp.texts('.pp-actions .btn')).join(' | '))
  await shot('23-现金收完', '现金收完', 300)
  await tap('点"清台"', () => mp.tapText('.pp-actions .btn', '清台'), 2000)
  note('清台后在：' + (await mp.page()).path)
  note(`A2 走完：从点 A2 到清台，一共点了 ${taps} 下（有规格的酒、点了出品、收现金；不算底部点"桌台"那一下）`)

  // ---------- 三、服务员（什么权限都没开）----------
  note('== 三、服务员阿杰 ==')
  taps = 0
  const path = await mp.loginWith(shop.waiter.username, shop.waiter.password)
  await sleep(1500)
  note('登录后到：' + path + '；底部导航：' + clean(await mp.texts('.nav-item')).join(' | '))
  await shot('30-服务员-第一屏', '服务员登录后的第一屏')
  await tap('底部点"桌台"', () => mp.tapText('.nav-item', '桌台'))
  await tap('点 A3', () => mp.tapText('.tile', 'A3'))
  td = await mp.inside('TableDetail')
  await tap('点"开台"', () => td.tapText('.td-main-btn', '开台'), 1800)
  td = await mp.inside('TableDetail')
  await tap('点"点单"', () => td.tapText('.td-main-btn', '点单'), 2200)
  const names2 = clean(await mp.texts('.op-item .op-name'))
  await tap('点"三叶草俱乐部"的加号', () => mp.tap('.op-item .st-plus', names2.findIndex((n) => n.includes('三叶草'))), 900)
  await tap('点"下单"', () => mp.tap('.op-bar-go'), 2200)
  td = await mp.inside('TableDetail')
  note('服务员的面板上能点的：' + clean(await td.taps()).join(' | '))
  await shot('31-服务员-面板', '服务员看到的桌台面板')
  await tap('点"结账 ¥72"', () => td.tapText('.td-main-btn', '结账'), 2400)
  note('服务员的结账页上能点的（含收着的面板里的）：' + clean(await mp.taps()).join(' | '))
  await shot('32-服务员-结账页', '服务员看到的结账页')
} catch (e) {
  note('走到一半出错：' + e.message)
  await mp.shot(OUT + '99-出错时.png').catch(() => {})
}

const errs = mp.logs.filter((l) => (l.params && l.params.type === 'error') || l.method === 'App.exceptionThrown').map((l) => JSON.stringify(l.params).slice(0, 300))
note('小程序报错：' + (errs.length ? errs.join('\n') : '没有'))
writeFileSync(OUT + '走的记录-补2.txt', log.join('\n') + '\n')
mp.close()
