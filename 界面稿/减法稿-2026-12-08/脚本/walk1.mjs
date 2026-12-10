// 改前：用"合伙人"（十样权限全开，何吉在体验版里用的那种账号）在模拟器里把"收一桌的钱"原样走一遍，每一步截图、记下点了第几下。
// 连的是本机后端、临时测试店。用法：node walk1.mjs <放 shop.json 的文件夹>
import { readFileSync, mkdirSync, writeFileSync } from 'node:fs'
import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'

const shop = JSON.parse(readFileSync(process.argv[2].replace(/\/$/, '') + '/shop.json', 'utf8'))
const OUT = '/Users/man/酒吧收银系统/界面稿/减法稿-2026-12-08/改前/'
mkdirSync(OUT, { recursive: true })
const mp = await connect()
const log = []
let taps = 0
const note = (s) => { log.push(s); console.log(s) }
const shot = async (name, what) => { await sleep(900); await mp.shot(OUT + name + '.png'); note(`[图] ${name}：${what}（到这里一共点了 ${taps} 下）`) }
const tap = async (what, fn) => { await fn(); taps++; note(`第 ${taps} 下：${what}`); await sleep(1300) }
const clean = (a) => a.map((t) => t.replace(/\s+/g, ' ').trim()).filter(Boolean)

try {
  const path = await mp.loginWith(shop.partner.username, shop.partner.password)
  note('登录后到：' + path)
  await sleep(1500)
  note('底部导航：' + clean(await mp.texts('.nav-item')).join(' | '))
  await shot('01-第一屏-工作台', '登录后的第一屏')
  taps = 0 // 从这里开始数：收一桌的钱

  await tap('底部点"桌台"', () => mp.tapText('.nav-item', '桌台'))
  await shot('02-桌台', '桌台页，全是空桌')

  await tap('点 A1', () => mp.tapText('.tile', 'A1'))
  let td = await mp.inside('TableDetail')
  note('空桌面板上能点的：' + clean(await td.taps()).join(' | '))
  await shot('03-空桌面板', '空桌：人数、开台')

  await tap('点"开台"', () => td.tapText('.td-main-btn', '开台'))
  await sleep(800)
  td = await mp.inside('TableDetail')
  note('已开台没点单，面板上能点的：' + clean(await td.taps()).join(' | '))
  await shot('04-已开台-还没点单', '开台以后：撤台、点单')

  await tap('点"点单"', () => td.tapText('.td-main-btn', '点单'))
  await sleep(1200)
  note('到了：' + (await mp.page()).path)
  note('点单页的分类：' + clean(await mp.texts('.chip')).join(' | '))
  await shot('05-点单页', '点单页，还没点')

  // 三叶草俱乐部没有规格，点加号直接加
  const names = clean(await mp.texts('.op-item .op-name'))
  const idx = names.findIndex((n) => n.includes('三叶草'))
  note('这一页的酒：' + names.join(' | ') + '；三叶草是第 ' + (idx + 1) + ' 个')
  await tap('点"三叶草俱乐部"的加号', () => mp.tap('.op-item .st-plus', idx))
  await shot('06-点单页-点了一杯', '点了一杯，底部出现"本次、下单"')

  await tap('点"下单"', () => mp.tap('.op-bar-go'))
  await sleep(1500)
  note('下单后回到：' + (await mp.page()).path + '；面板开着吗：' + ((await mp.els('.sheet.is-open')).length ? '开着' : '收起了'))
  td = await mp.inside('TableDetail')
  note('点了单以后，面板上能点的：' + clean(await td.taps()).join(' | '))
  await shot('07-下单后回到桌台', '下单以后回到哪')
  if (!(await mp.els('.sheet.is-open')).length) {
    await tap('再点 A1（面板收起了）', () => mp.tapText('.tile', 'A1'))
    td = await mp.inside('TableDetail')
    await shot('07b-再点开A1', '面板：出品、加单、结账')
  }

  await tap('点"结账 ¥72"', () => td.tapText('.td-main-btn', '结账'))
  await sleep(1500)
  note('到了：' + (await mp.page()).path)
  note('结账页上能点的（含收着的面板里的）：' + clean(await mp.taps()).join(' | '))
  await shot('08-结账页', '结账页')

  await tap('点底部的"收款"', () => mp.tap('.pp-bar-go'))
  await shot('09-收款面板', '收款面板：本次收、现金、团购券、收款码')

  await tap('点"收款码"', () => mp.tapText('.pp-actions .btn', '收款码'))
  await sleep(800)
  await shot('10-收款码', '出了收款码，等客人付')

  await mp.tapText('.pp-actions .btn', '模拟顾客已付'); await sleep(2000)
  note('（客人付了：这一下是模拟的，真店里不用店员点）')
  await shot('11-已结清', '客人付完，已结清')

  await tap('点"清台"', () => mp.tapText('.pp-actions .btn', '清台'))
  await sleep(1500)
  note('清台后到：' + (await mp.page()).path)
  await shot('12-清台后', '清台以后回到哪')
  note(`走完：从点"桌台"到清台，店员一共点了 ${taps} 下（不算登录，不算客人付钱）`)
} catch (e) {
  note('走到一半出错：' + e.message)
  await mp.shot(OUT + '99-出错时.png').catch(() => {})
}
const errs = mp.logs.filter((l) => (l.params && l.params.type === 'error') || l.method === 'App.exceptionThrown').map((l) => JSON.stringify(l.params).slice(0, 300))
note('小程序报错：' + (errs.length ? errs.join('\n') : '没有'))
writeFileSync(OUT + '走的记录-合伙人.txt', log.join('\n') + '\n')
mp.close()
