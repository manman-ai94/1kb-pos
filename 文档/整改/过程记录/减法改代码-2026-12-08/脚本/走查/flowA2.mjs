// 接着：点单页点三样下单 → 回首页 → 面板里出品 → 点一样酒退单 → 点一样酒赠送
import { start, check, say, sleep, OUT, at } from './walk-lib.mjs'
const { mp, api, end } = await start('桌台详情：出品、退单、赠送')
const items = (o) => (o.batches || []).flatMap((b) => (b.items || []).map((i) => `${i.productName}×${i.quantity}` + (i.voidQuantity ? `退${i.voidQuantity}` : '') + (i.giftQuantity ? `赠${i.giftQuantity}` : '')))
try {
  let open = await api.open()
  const orderId = open[0].id
  if ((await mp.page()).path !== 'pages/order/index') { await mp.wx('navigateTo', { url: '/pages/order/index?orderId=' + orderId }); await sleep(2200) }
  say('点单页上的酒：', (await mp.texts('.op-name')).join('、'), '；分类：', (await mp.texts('.op-chips .chip')).join('、'))
  await mp.tap('.st-plus', 1); await sleep(400)   // 古典
  await mp.tap('.st-plus', 1); await sleep(400)   // 古典再加一杯
  await mp.tap('.st-plus', 2); await sleep(400)   // 盐烤坚果
  await mp.tap('.st-plus', 2); await sleep(400)   // 盐烤坚果再加一份
  await mp.tapText('.op-chips .chip', '威士忌'); await sleep(600)
  say('切到威士忌：', (await mp.texts('.op-name')).join('、'))
  await mp.tap('.st-plus', 0); await sleep(500)   // 麦卡伦 12 年
  say('底下那条：', (await mp.texts('.op-bar')).join(' ').replace(/\s+/g, ' '))
  await mp.tap('.op-bar-go'); await sleep(2500)
  let o = await api.get('/bar/order/get', { id: orderId })
  say('单的字段：', Object.keys(o).join(','))
  check('下单：后端的单上有 古典×2、盐烤坚果×2、麦卡伦×1，合计对', o.amount === 7800 * 2 + 2800 * 2 + 128000, `合计 ${o.amount}；` + items(o).join('、'))
  check('下单以后回到首页', (await at(mp, 'pages/home/index')), (await mp.page()).path)
  await sleep(600)
  if (!(await mp.els('.sheet.is-open')).length) { await mp.tapText('.tile', 'A1'); await sleep(900) }
  let td = await mp.inside('TableDetail')
  say('面板里：', (await td.texts('.td-batch-head')).join(' / '), '｜', (await td.texts('.td-item')).join(' / '))
  check('（减法）下单以后的面板：不写"还差"那一行，状态那一行不重复写开台的时间和人', (await td.has('.td-total')) === 0 && !/\d\d:\d\d/.test((await td.texts('.td-state')).join('')), (await td.texts('.td-state')).join(''))
  check('面板上有这一轮和三样酒', (await td.has('.td-batch')) === 1 && (await td.has('.td-item')) === 3)
  check('底下是 加单、结账 两个按钮，结账上写着钱', (await td.texts('.td-actions .btn')).join('|') === '加单|结账 ¥1,492', (await td.texts('.td-actions .btn')).join('|'))
  await mp.shot(OUT + '43-面板-已点单-待出品.png')
  // 出品
  check('格子上有"待出品"', (await mp.texts('.tile'))[0].includes('待出品'), (await mp.texts('.tile'))[0].replace(/\s+/g, ' '))
  await td.tap('.td-made'); await sleep(1500)
  o = await api.get('/bar/order/get', { id: orderId })
  check('点"出品"：后端这一轮记成已出品', (o.batches || []).every((b) => b.made), JSON.stringify((o.batches || []).map((b) => ({ no: b.batchNo, made: b.made }))))
  td = await mp.inside('TableDetail')
  check('面板上变成"已出品"，格子上的"待出品"没了', (await td.texts('.td-made-done')).join('') === '已出品' && !(await mp.texts('.tile'))[0].includes('待出品'), (await td.texts('.td-made-done')).join(''))
  // 退单：点盐烤坚果
  const names = await td.texts('.td-item-name')
  await td.tap('.td-item', names.indexOf('盐烤坚果')); await sleep(900)
  let ia = await mp.inside('ItemAdjust')
  say('退单赠送面板：', (await ia.texts('.ia-head')).join(''), '｜', (await ia.texts('.ia-sub')).join(''), '｜能点的：', (await ia.taps()).join(' | '))
  await ia.tapText('.ia-types .chip', '退单'); await sleep(500)
  say('选了退单：原因有', (await ia.texts('.ia-reasons .chip')).join('、'), '；数量', (await ia.texts('.st-num')).join(''))
  await ia.tap('.ia-reasons .chip', 0); await sleep(1200)
  say('选了原因：', (await ia.texts('.ia-pv')).join(''), '｜按钮：', (await ia.texts('.ia-go')).join(''), (await ia.classOf('.ia-go')))
  await mp.shot(OUT + '44-面板-退单.png')
  await ia.tap('.ia-go'); await sleep(1800)
  o = await api.get('/bar/order/get', { id: orderId })
  check('退单 1 份盐烤坚果：后端合计少 28 元', o.amount === 7800 * 2 + 2800 + 128000, `合计 ${o.amount}；` + items(o).join('、'))
  // 赠送：点古典
  td = await mp.inside('TableDetail')
  check('面板上盐烤坚果写着"退 1"', (await td.texts('.td-item')).some((t) => t.includes('盐烤坚果') && t.includes('退 1')), (await td.texts('.td-item')).join(' / '))
  await td.tap('.td-item', (await td.texts('.td-item-name')).indexOf('古典')); await sleep(900)
  ia = await mp.inside('ItemAdjust')
  await ia.tapText('.ia-types .chip', '赠送'); await sleep(500)
  say('选了赠送：原因有', (await ia.texts('.ia-reasons .chip')).join('、'))
  await ia.tap('.ia-reasons .chip', 0); await sleep(1200)
  say('选了原因：', (await ia.texts('.ia-pv')).join(''), '｜按钮：', (await ia.texts('.ia-go')).join(''))
  await mp.shot(OUT + '45-面板-赠送.png')
  await ia.tap('.ia-go'); await sleep(1800)
  o = await api.get('/bar/order/get', { id: orderId })
  check('赠送 1 杯古典：后端合计再少 78 元', o.amount === 7800 + 2800 + 128000, `合计 ${o.amount}；` + items(o).join('、'))
  td = await mp.inside('TableDetail')
  check('面板上古典写着"赠 1"，结账按钮的钱跟着变', (await td.texts('.td-item')).some((t) => t.includes('古典') && t.includes('赠 1')) && (await td.texts('.td-main-btn'))[0] === '结账 ¥1,386', (await td.texts('.td-main-btn'))[0])
  await mp.shot(OUT + '46-面板-退单赠送以后.png')
} catch (e) { check('走完这一段', false, e.message) }
end()
