// 改前（补）：一、接着 A1：没出品就清台要点两下；二、A2 带规格、出品、现金再走一遍；三、服务员（什么权限都没开）看到的第一屏和结账页。
// 用法：node walk2.mjs <放 shop.json 的文件夹>
import { readFileSync, writeFileSync } from 'node:fs'
import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'
import { call, barLogin } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'

const shop = JSON.parse(readFileSync(process.argv[2].replace(/\/$/, '') + '/shop.json', 'utf8'))
const OUT = '/Users/man/酒吧收银系统/界面稿/减法稿-2026-12-08/改前/'
const mp = await connect()
const log = []
let taps = 0
const note = (s) => { log.push(s); console.log(s) }
const shot = async (name, what, wait = 900) => { await sleep(wait); await mp.shot(OUT + name + '.png'); note(`[图] ${name}：${what}（这一段点了 ${taps} 下）`) }
const tap = async (what, fn, wait = 1300) => { await fn(); taps++; note(`第 ${taps} 下：${what}`); await sleep(wait) }
const clean = (a) => a.map((t) => t.replace(/\s+/g, ' ').trim()).filter(Boolean)

try {
  // ---------- 一、A1：已结清、那一轮没出品，清台 ----------
  note('== 一、A1 已结清、有一轮没出品：清台 ==')
  note('现在在：' + (await mp.page()).path + '；按钮：' + clean(await mp.texts('.pp-actions .btn')).join(' | '))
  await tap('点"清台"（第一下）', () => mp.tapText('.pp-actions .btn', '清台'), 300)
  note('第一下以后按钮：' + clean(await mp.texts('.pp-actions .btn')).join(' | '))
  await shot('12a-清台第一下', '还有没出品的，清台要点两下', 100)
  await tap('点"确认清台"（第二下）', () => mp.tapText('.pp-actions .btn', '确认清台'), 1800)
  note('清台后在：' + (await mp.page()).path + '；按钮：' + clean(await mp.texts('.pp-actions .btn')).join(' | '))
  await shot('12b-清台以后', '清了台以后停在哪')
  await tap('点左上角返回', () => mp.tap('.pp-back'), 1500)
  note('返回后在：' + (await mp.page()).path + '；面板开着吗：' + ((await mp.els('.sheet.is-open')).length ? '开着' : '收起了'))
  await shot('12c-回到桌台', '回到桌台页')

  // ---------- 二、A2：带规格的酒、出品、现金 ----------
  note('== 二、A2：金汤力（要选规格）、出品、现金 ==')
  taps = 0
  if ((await mp.els('.sheet.is-open')).length) { await mp.tap('.mask'); await sleep(600) }
  await tap('点 A2', () => mp.tapText('.tile', 'A2'))
  let td = await mp.inside('TableDetail')
  await tap('点"开台"', () => td.tapText('.td-main-btn', '开台'), 1800)
  td = await mp.inside('TableDetail')
  await tap('点"点单"', () => td.tapText('.td-main-btn', '点单'), 2200)
  await tap('点"金汤力"的加号', () => mp.tap('.op-item .st-plus', 0), 900)
  note('选规格面板上能点的：' + clean(await mp.texts('.pick .tap')).join(' | '))
  await shot('20-选规格', '有规格的酒：先选规格')
  await tap('点"加入 ¥68"', () => mp.tap('.pick-go'), 900)
  await tap('点"下单"', () => mp.tap('.op-bar-go'), 2200)
  td = await mp.inside('TableDetail')
  await tap('点"出品"', () => td.tap('.td-made'), 1500)
  td = await mp.inside('TableDetail')
  note('出品以后面板上能点的：' + clean(await td.taps()).join(' | '))
  await shot('21-出品以后', '出品以后的面板')
  await tap('点"结账 ¥68"', () => td.tapText('.td-main-btn', '结账'), 2200)
  await tap('点底部的"收款"', () => mp.tap('.pp-bar-go'), 900)
  await tap('点"现金"', () => mp.tapText('.pp-actions .btn', '现金'), 900)
  note('现金确认面板上的按钮：' + clean(await mp.texts('.cf-actions .btn')).join(' | '))
  await shot('22-现金确认', '现金：先确认金额')
  await tap('点"确认收款"', () => mp.tapText('.cf-actions .btn', '确认收款'), 2000)
  note('收完按钮：' + clean(await mp.texts('.pp-actions .btn')).join(' | '))
  await tap('点"清台"', () => mp.tapText('.pp-actions .btn', '清台'), 1800)
  note('清台后在：' + (await mp.page()).path + '；按钮：' + clean(await mp.texts('.pp-actions .btn')).join(' | '))
  await tap('点左上角返回', () => mp.tap('.pp-back'), 1500)
  note(`A2 走完：从点 A2 到回到桌台页，一共点了 ${taps} 下（有规格的酒、点了出品、收现金）`)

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
  await tap('点"三叶草俱乐部"的加号', () => mp.tap('.op-item .st-plus', 3), 900)
  await tap('点"下单"', () => mp.tap('.op-bar-go'), 2200)
  td = await mp.inside('TableDetail')
  note('服务员的面板上能点的：' + clean(await td.taps()).join(' | '))
  await shot('31-服务员-面板', '服务员看到的桌台面板')
  await tap('点"结账 ¥72"', () => td.tapText('.td-main-btn', '结账'), 2200)
  await shot('32-服务员-结账页', '服务员看到的结账页')
} catch (e) {
  note('走到一半出错：' + e.message)
  await mp.shot(OUT + '99-出错时.png').catch(() => {})
}

// 预设优惠为什么没出现在结账页：看接口怎么回的
try {
  const P = await barLogin(shop.partner.username, shop.partner.password)
  const list = await call('GET', '/bar/promo/list', P)
  note('优惠列表（合伙人取）：' + (list.code === 0 ? list.data.map((x) => `${x.name}[岗位:${JSON.stringify(x.positionIds || x.positions || null)} 状态:${x.status}]`).join('、') : list.code + ' ' + list.msg))
  const open = await call('GET', '/bar/order/open-list', P)
  const first = open.code === 0 && open.data[0]
  if (first) {
    const u = await call('GET', '/bar/promo/usable', { ...P, query: { orderId: first.id } })
    note('这张单能用的优惠（合伙人取）：' + (u.code === 0 ? JSON.stringify(u.data).slice(0, 400) : u.code + ' ' + u.msg))
  }
} catch (e) { note('取优惠出错：' + e.message) }

const errs = mp.logs.filter((l) => (l.params && l.params.type === 'error') || l.method === 'App.exceptionThrown').map((l) => JSON.stringify(l.params).slice(0, 300))
note('小程序报错：' + (errs.length ? errs.join('\n') : '没有'))
writeFileSync(OUT + '走的记录-补.txt', log.join('\n') + '\n')
mp.close()
