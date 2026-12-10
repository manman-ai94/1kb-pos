// 主线（2026-12-08 新导航以后新加的一段）：把"收一桌的钱"实际点一遍，数点了几下。
// 店主（能看营业数）进来落在看板：点"桌台"、点桌、开台点单、加号、下单、结账、收款码、清台，8 下（2026-12-09 取消待出品，少了"出品"那一下；原来 9 下）；
// 店员进来就落在桌台：少点"桌台"那一下，7 下（原来 8 下）。
// 不算登录；不算客人付钱（"模拟顾客已付"是替客人点的，真店里不用店员点）。
// 每一遍从接口找一张空桌，走完清台又空出来。放在最后跑（J2 后面）。
import { start, check, say, sleep, OUT, shop, call, ok, at, navOn } from './walk-lib.mjs'
import { barLogin } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const { mp, api, u, pw, end } = await start('主线：收一桌的钱点几下（店主 8 下、店员 7 下）')
const O = await barLogin(u, pw)
// 现在哪张桌空着（没有占着桌的单）
const freeNo = async () => {
  const tables = ok(await call('GET', '/bar/table/list', O), '桌台')
  const busy = new Set(ok(await call('GET', '/bar/order/open-list', O), '占桌的单').map((x) => x.tableNo))
  const t = tables.find((x) => !busy.has(x.no))
  if (!t) throw new Error('没有空桌了：' + [...busy].join('、'))
  return t
}
// 点单页上"古典"那一行的加号是第几个（沽清的那几行没有加号，数的时候跳过）
const plusIndexOf = async (name) => {
  const names = (await mp.texts('.op-item .op-name')).map((t) => t.trim())
  const i = names.indexOf(name)
  if (i < 0) throw new Error('点单页上没有 ' + name + '：' + names.join('、'))
  let n = 0
  for (let k = 0; k < i; k++) if (!((await mp.classOf('.op-item', k)) || '').includes('is-out')) n++
  return n
}
const walk = async (label, user, pass, fromBoard, shotName) => {
  let taps = 0
  const tap = async (what, fn, wait = 1300) => { await fn(); taps++; say(`  ${label}第 ${taps} 下：${what}`); await sleep(wait) }
  const t = await freeNo()
  check(`${label}登录后进首页`, (await mp.loginWith(user, pass)) === 'pages/home/index')
  await sleep(1800)
  const on = await navOn(mp)
  check(`${label}进来落在${fromBoard ? '看板' : '桌台'}`, on === (fromBoard ? '看板' : '桌台'), '亮着 ' + on + '；底下 ' + (await mp.texts('.nav-item')).map((x) => x.trim()).join('|'))
  if (shotName) await mp.shot(OUT + shotName)
  // 从这里开始数
  if (fromBoard) await tap('底部点"桌台"', () => mp.tapText('.nav-item', '桌台'))
  await tap('点空桌 ' + t.no, () => mp.tapText('.tile', t.no), 1100)
  let td = await mp.inside('TableDetail')
  await tap('点"开台点单"', () => td.tapText('.td-main-btn', '开台点单'), 1800)
  if (!(await at(mp, 'pages/order/index'))) throw new Error(label + '点了"开台点单"没到点单页：' + (await mp.page()).path)
  await sleep(900)
  const idx = await plusIndexOf('古典')
  await tap('点"古典"的加号', () => mp.tap('.op-item .st-plus', idx), 700)
  await tap('点"下单"', () => mp.tap('.op-bar-go'), 1800)
  if (!(await at(mp, 'pages/home/index'))) throw new Error(label + '下单以后没回到首页：' + (await mp.page()).path)
  await sleep(900)
  if (!(await mp.els('.sheet.is-open')).length) throw new Error(label + '下单以后桌台面板没开着（要多点一下才看得到这张桌）')
  td = await mp.inside('TableDetail')
  check(`${label}（取消待出品）下单以后面板上没有"出品"按钮`, (await td.has('.td-made')) === 0, '出品按钮 ' + (await td.has('.td-made')) + ' 个')
  const payBtn = (await td.texts('.td-main-btn')).join('')
  await tap(`点"${payBtn.trim()}"`, () => td.tapText('.td-main-btn', '结账'), 1800)
  if (!(await at(mp, 'pages/pay/index'))) throw new Error(label + '点了"结账"没到结账页：' + (await mp.page()).path)
  await sleep(900)
  const orderId = (await mp.page()).query.orderId
  await tap('点底下的"收款码"', () => mp.tapText('.pp-dock-btns .btn', '收款码'), 1800)
  await mp.tapText('.pp-actions .btn', '模拟顾客已付'); await sleep(2200)
  say(`  （客人付了：这一下是替客人点的，不算）`)
  await tap('点"清台"', () => mp.tapText('.pp-collect .pp-actions .btn', '清台'), 1500)
  await at(mp, 'pages/home/index'); await sleep(900)
  const o = ok(await call('GET', '/bar/order/get', { ...O, query: { id: orderId } }), '取单')
  const stillBusy = ok(await call('GET', '/bar/order/open-list', O), '占桌的单').some((x) => x.tableNo === t.no)
  const info = ok(await call('GET', '/bar/pay/info', { ...O, query: { orderId } }), '取账')
  check(`${label}走完：后端这张单结清了（一杯古典 ¥78，收到 ¥78），${t.no} 又空了`, o.amount === 7800 && info.paid === 7800 && !stillBusy && (await mp.page()).path === 'pages/home/index', `合计 ${o.amount}；已收 ${info.paid}；${t.no} 还占着吗 ${stillBusy}；停在 ${(await mp.page()).path}，亮着 ${await navOn(mp)}`)
  return taps
}
try {
  const a = await walk('店主：', u, pw, true, 'K1-01-店主-进来是看板.png')
  check('（取消待出品）店主收一桌的钱：从点"桌台"到清台一共点了 8 下（原来 9 下）', a === 8, a + ' 下')
  const b = await walk('店员：', shop.staffUser, shop.staffPass2 || shop.staffPass, false, 'K1-02-店员-进来就是桌台.png')
  check('（取消待出品）店员收一桌的钱：进来就在桌台，到清台一共点了 7 下（原来 8 下）', b === 7, b + ' 下')
  await mp.shot(OUT + 'K1-03-店员-清台以后.png')
} catch (e) { check('走完这一段', false, e.message) }
end()
