// 量两处跳转要多久（2026-12-08）：整套走查里有两条"点完以后页面还没跳过去"，
// 要分清是模拟器慢还是页面真有毛病。这个脚本不往 results.txt 里写，只打印。
//   甲：桌台面板点"结账" → 结账页出来（走查 F1 那一步，脚本原来只等 2.2 秒）
//   乙：结账页已结清后点两下"清台" → 回到首页（走查 H1 最后一步，脚本原来只等 2.4 秒）
// 用法：先 node shop-setup.mjs 建临时店，再 node nav-timing.mjs，最后 node shop-del.mjs
import { readFileSync } from 'node:fs'
import { call, barLogin } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'
const shop = JSON.parse(readFileSync(new URL('./shop.json', import.meta.url), 'utf8'))
const A = await barLogin(shop.username, shop.password)
const mp = await connect()
const get = async (path, query) => (await call('GET', path, { ...A, query })).data
const post = (path, body) => call('POST', path, { ...A, body })
// 每 60 毫秒看一次，成立了回过了多少毫秒；到点还不成立回 -1
const timeTo = async (fn, max = 12000) => { const t0 = Date.now(); while (Date.now() - t0 < max) { if (await fn()) return Date.now() - t0; await sleep(60) } return -1 }
const path = async () => (await mp.page()).path
const N1 = Number(process.argv[2] || 8), N2 = Number(process.argv[3] || 4)
try {
  console.log('登录：', await mp.loginWith(shop.username, shop.password)); await sleep(1200)
  const tables = await get('/bar/table/list')
  const a1 = tables.find((t) => t.no === 'A1')
  const openOne = async () => {
    const r1 = await post('/bar/order/open', { tableId: a1.id, guests: 2 })
    const r2 = await post('/bar/order/place', { orderId: r1.data, items: [{ productId: shop.ids.old, quantity: 1 }, { productId: shop.ids.nut, quantity: 1 }] })
    if (r1.code !== 0 || r2.code !== 0) throw new Error('开台点单失败 ' + r1.code + ' ' + r2.code + ' ' + (r2.msg || r1.msg || ''))
    return r1.data
  }
  let orderId = await openOne()

  console.log(`\n甲：桌台面板点"结账" → 结账页（${N1} 次）`)
  const t1 = []
  for (let k = 0; k < N1; k++) {
    await mp.go('/pages/home/index'); await sleep(600)
    await mp.tapText('.nav-item', '桌台'); await sleep(1000)
    await mp.tapText('.tile', 'A1'); await sleep(900)
    const td = await mp.inside('TableDetail')
    const btn = (await td.texts('.td-main-btn')).join('|')
    const t0 = Date.now()
    await td.tap('.td-main-btn')
    const tapMs = Date.now() - t0
    const toPath = await timeTo(async () => (await path()) === 'pages/pay/index')
    const toDock = await timeTo(async () => (await mp.texts('.pp-dock-btns .btn')).length > 0)
    t1.push(tapMs + toPath)
    console.log(`  第 ${k + 1} 次：按钮"${btn}"；点这一下 ${tapMs} 毫秒；到结账页 ${toPath} 毫秒；再到底下按钮出来 ${toDock} 毫秒`)
  }
  console.log('  从点下去到结账页（毫秒）：', t1.join('、'), '；最慢', Math.max(...t1))

  console.log(`\n乙：已结清后点两下"清台" → 回首页（${N2} 次；单数次像 H1 那样直接开在结账页，双数次像店员那样从首页进）`)
  const t2 = []
  for (let k = 0; k < N2; k++) {
    if (k > 0) orderId = await openOne()
    const direct = k % 2 === 0
    if (direct) { await mp.go('/pages/pay/index?orderId=' + orderId); await sleep(1200) }
    else { await mp.go('/pages/home/index'); await sleep(600); await mp.wx('navigateTo', { url: '/pages/pay/index?orderId=' + orderId }); await sleep(2200) }
    await mp.tapText('.pp-dock-btns .btn', '现金'); await sleep(1000)
    await mp.tapText('.cf-actions .btn', '确认收款'); await sleep(2600)
    await mp.tap('.mask.is-open'); await sleep(800)
    const before = (await mp.texts('.pp-dock-btns .btn')).join('|')
    const i0 = (await mp.texts('.pp-dock-btns .btn')).indexOf('清台')
    await mp.tap('.pp-dock-btns .btn', i0); await sleep(500)
    const armed = (await mp.texts('.pp-dock-btns .btn')).join('|')
    const t0 = Date.now()
    await mp.tap('.pp-dock-btns .btn', 0)
    const tapMs = Date.now() - t0
    const toFree = await timeTo(async () => (await get('/bar/order/open-list')).every((o) => o.tableNo !== 'A1'))
    const toHome = await timeTo(async () => (await path()) === 'pages/home/index')
    t2.push(tapMs + Math.max(toFree, 0) + toHome)
    console.log(`  第 ${k + 1} 次（${direct ? '直接开在结账页' : '从首页进'}）：之前"${before}"，第一下以后"${armed}"；第二下 ${tapMs} 毫秒；后端桌空了 +${toFree} 毫秒；再到首页 +${toHome} 毫秒`)
  }
  console.log('  从第二下到回首页（毫秒）：', t2.join('、'), '；最慢', Math.max(...t2))
  const errs = mp.logs.filter((l) => (l.params && l.params.type === 'error') || l.method === 'App.exceptionThrown').map((l) => JSON.stringify(l.params).slice(0, 300))
  console.log('\n小程序报错：', errs.length ? errs.join('\n') : '没有')
} catch (e) { console.log('出错：', e.message) }
mp.close()
