// 改完以后：用"合伙人"（十样权限全开，何吉在体验版里用的那种账号）在模拟器里把"收一桌的钱"实际走一遍，每一步截图、数点了第几下。
// 连的是本机后端、临时测试店（setup.mjs 建的，走完用 del.mjs 删）。改前同样的走法是 11 下（界面稿/减法稿-2026-12-08/改前/走的记录-合伙人.txt）。
// 用法：node walk-main.mjs <放 shop.json 的文件夹>
import { readFileSync, mkdirSync, writeFileSync } from 'node:fs'
import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'

const shop = JSON.parse(readFileSync(process.argv[2].replace(/\/$/, '') + '/shop.json', 'utf8'))
const OUT = '/Users/man/酒吧收银系统/文档/整改/过程记录/减法改代码-2026-12-08/截图/'
mkdirSync(OUT, { recursive: true })
const mp = await connect()
const log = []
let taps = 0
const note = (s) => { log.push(s); console.log(s) }
const shot = async (name, what) => { await sleep(900); await mp.shot(OUT + name + '.png'); note(`[图] ${name}：${what}（到这里一共点了 ${taps} 下）`) }
const tap = async (what, fn, wait = 1300) => { await fn(); taps++; note(`第 ${taps} 下：${what}`); await sleep(wait) }
const clean = (a) => a.map((t) => t.replace(/\s+/g, ' ').trim()).filter(Boolean)

try {
  const path = await mp.loginWith(shop.partner.username, shop.partner.password)
  note('登录后到：' + path)
  await sleep(1500)
  note('底部导航：' + clean(await mp.texts('.nav-item')).join(' | '))
  note('标题右边的头像：' + ((await mp.has('.band-avatar')) ? '有，写着"' + clean(await mp.texts('.band-avatar')).join('') + '"' : '没有'))
  await shot('01-第一屏-工作台', '登录后的第一屏')
  taps = 0 // 从这里开始数：收一桌的钱

  await tap('底部点"桌台"', () => mp.tapText('.nav-item', '桌台'))
  await shot('02-桌台', '桌台页，全是空桌')

  await tap('点 A1', () => mp.tapText('.tile', 'A1'))
  let td = await mp.inside('TableDetail')
  note('空桌面板上能点的：' + clean(await td.taps()).join(' | '))
  await shot('03-空桌面板', '空桌：人数、开台点单')

  await tap('点"开台点单"', () => td.tapText('.td-main-btn', '开台点单'), 2600)
  note('到了：' + (await mp.page()).path)
  await shot('04-点单页', '点了"开台点单"直接到点单页')

  // 三叶草俱乐部没有规格，点加号直接加
  const names = clean(await mp.texts('.op-item .op-name'))
  const idx = names.findIndex((n) => n.includes('三叶草'))
  await tap('点"三叶草俱乐部"的加号', () => mp.tap('.op-item .st-plus', idx))
  await shot('05-点单页-点了一杯', '点了一杯，底部出现"本次、下单"')

  await tap('点"下单"', () => mp.tap('.op-bar-go'), 2200)
  note('下单后回到：' + (await mp.page()).path + '；面板开着吗：' + ((await mp.els('.sheet.is-open')).length ? '开着' : '收起了'))
  td = await mp.inside('TableDetail')
  note('点了单以后，面板上的字：' + clean(await td.texts('.td-state')).join(' | ') + '；"还差"那一行：' + ((await td.has('.td-total')) ? '有' : '没有'))
  note('点了单以后，面板上能点的：' + clean(await td.taps()).join(' | '))
  await shot('06-下单后的桌台面板', '下单以后回到桌台，面板开着')

  await tap('点"出品"', () => td.tap('.td-made'), 1500)
  td = await mp.inside('TableDetail')
  await shot('07-出品以后', '出品以后的面板')

  await tap('点"结账 ¥72"', () => td.tapText('.td-main-btn', '结账'), 2400)
  note('到了：' + (await mp.page()).path)
  note('结账页底下那一块：' + clean(await mp.texts('.pp-dock-top')).join(' | ') + '；按钮：' + clean(await mp.texts('.pp-dock-btns .btn')).join(' | '))
  note('结账页那张卡片的几行：' + clean(await mp.texts('.pp-row')).join(' | '))
  await shot('08-结账页', '结账页：应收和三个收款按钮在底下')

  await tap('点底下的"收款码"', () => mp.tapText('.pp-dock-btns .btn', '收款码'), 1800)
  note('收款码那一屏开着吗：' + ((await mp.classOf('.pp-collect')) || '').includes('is-open') + '；上面的字：' + clean(await mp.texts('.pp-collect .lab')).join(' | ') + '；"请顾客扫码支付"：' + ((await mp.has('.pp-scan')) ? '还在' : '没有了'))
  await shot('09-收款码', '点一下就出码')

  await mp.tapText('.pp-actions .btn', '模拟顾客已付'); await sleep(2200)
  note('（客人付了：这一下是模拟的，真店里不用店员点）')
  note('付完以后面板开着吗：' + ((await mp.classOf('.pp-collect')) || '').includes('is-open') + '；面板上的按钮：' + clean(await mp.texts('.pp-collect .pp-actions .btn')).join(' | '))
  await shot('10-已结清', '客人付完，已结清')

  await tap('点"清台"', () => mp.tapText('.pp-collect .pp-actions .btn', '清台'), 2000)
  note('清台后到：' + (await mp.page()).path)
  await shot('11-清台后', '清台以后回到桌台')
  note(`走完：从点"桌台"到清台，店员一共点了 ${taps} 下（不算登录，不算客人付钱）`)
} catch (e) {
  note('走到一半出错：' + e.message)
  await mp.shot(OUT + '99-出错时.png').catch(() => {})
}
const errs = mp.logs.filter((l) => (l.params && l.params.type === 'error') || l.method === 'App.exceptionThrown').map((l) => JSON.stringify(l.params).slice(0, 300))
note('小程序报错：' + (errs.length ? errs.join('\n') : '没有'))
writeFileSync(OUT + '走的记录-主线.txt', log.join('\n') + '\n')
mp.close()
