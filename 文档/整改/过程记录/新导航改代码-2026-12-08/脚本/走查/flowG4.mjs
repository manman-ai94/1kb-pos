// 新开一张单（接口开台点单）→ 结账页收现金结清 → 账单下面"存酒"那一行 → 反结账（点一样酒退单、多收了先退款、结清在 flowG5）
// 2026-12-08 照减法以后的排法改过
import { start, check, say, sleep, OUT, shop, dockBtns, tapDock, tapDockExact } from './walk-lib.mjs'
const { mp, api, end } = await start('结账页：在单上存酒的入口、反结账后退单、多收先退款')
const y = (fen) => (fen / 100).toFixed(2).replace(/\.00$/, '')
const prop = async (selector, name, i = 0) => { const l = await mp.els(selector); if (!l[i]) return null; return (await mp.send('Element.getProperties', { elementId: l[i].elementId, pageId: l[i].pageId, names: [name] })).properties[0] }
try {
  const tables = await api.get('/bar/table/list')
  const a6 = tables.find((t) => t.no === 'A6')
  const r1 = await api.post('/bar/order/open', { tableId: a6.id, guests: 2 })
  const orderId = r1.data
  const r2 = await api.post('/bar/order/place', { orderId, items: [{ productId: shop.ids.mac, quantity: 1 }, { productId: shop.ids.old, quantity: 1 }] })
  say('接口在 A6 开台，点一瓶麦卡伦、一杯古典：', r1.code, r2.code, r2.msg || '')
  const info = async () => api.get('/bar/pay/info', { orderId })
  await mp.go('/pages/pay/index?orderId=' + orderId); await sleep(1500)
  const typed = await prop('.pp-amount-input', 'value')
  check('"本次收"默认填着还差的 1358', String(typed) === '1358', '框里是 ' + typed)
  await tapDock(mp, '现金'); await sleep(900)
  check('（减法）底下点"现金"收的是全部：确认面板写 ¥1,358，小字只写桌号', (await mp.texts('.cf-big'))[0].replace(/\s+/g, '') === '¥1,358' && (await mp.texts('.cf-sub'))[0] === 'A6', (await mp.texts('.cf-big'))[0] + ' / ' + (await mp.texts('.cf-sub'))[0])
  await mp.tapText('.cf-actions .btn', '确认收款'); await sleep(2400)
  let i = await info()
  check('收现金：后端结清了，还占着桌', i.status === 1 && i.onTable === true && i.remaining === 0, `status ${i.status} onTable ${i.onTable}`)
  say('结清后收款那块的按钮：', (await mp.texts('.pp-collect .pp-actions .btn')).join('、'))
  check('（减法）在这一页上收齐了：面板上来写"已结清"，按钮是 反结账、清台', ((await mp.classOf('.pp-collect')) || '').includes('is-open') && (await mp.texts('.pp-done-title')).join('') === '已结清' && (await mp.texts('.pp-collect .pp-actions .btn')).join('|') === '反结账|清台', (await mp.classOf('.pp-collect')) + ' ' + (await mp.texts('.pp-collect .pp-actions .btn')).join('|'))
  // ---- 在单上存酒的入口 ----
  await mp.tap('.mask.is-open'); await sleep(700)
  check('点面板外面：收款面板收起来了', (await mp.els('.sheet.is-open')).length === 0, '开着 ' + (await mp.els('.sheet.is-open')).length + ' 个')
  check('（减法）账单下面有"存酒"那一行', (await mp.texts('.pp-row')).some((t) => t.includes('存酒')), (await mp.texts('.pp-row')).join(' | '))
  await mp.tapText('.pp-row', '存酒'); await sleep(1500)
  let ws = await mp.inside('WineStore')
  say('存酒面板：', (await ws.texts('.fm-title')).join(''), '｜能点的：', (await ws.taps()).join(' | '))
  check('点"存酒"：存酒面板出来了', (await ws.has('.sheet.is-open')) === 1)
  await ws.tap('.wst-wine'); await sleep(800)
  say('选酒那一层：', (await ws.texts('.wst-opt')).join(' / '))
  check('能选的是单上的两样，各写着可存几瓶', (await ws.texts('.wst-opt')).some((t) => t.includes('麦卡伦') && t.includes('可存 1 瓶')), (await ws.texts('.wst-opt')).join(' / '))
  await mp.shot(OUT + '116-结账页-在单上存酒.png')
  // 不存，直接回结账页重新进（关面板的路在存酒页验过）
  await mp.go('/pages/pay/index?orderId=' + orderId); await sleep(1500)
  // ---- 反结账（进来就已经结清的：面板不弹，在底下那一块点） ----
  await tapDockExact(mp, '反结账'); await sleep(500)
  await tapDockExact(mp, '确认反结账'); await sleep(2200)
  i = await info()
  check('反结账点两下：后端这张单反结账中', i.reopened === true && i.status === 0, `reopened ${i.reopened} status ${i.status}`)
  // 反结账点成以后面板自己收着；点一样酒退单、多收了先退款、结清并清台在 flowG5 里接着验
} catch (e) { check('走完这一段', false, e.message) }
end()
