// 团购：接口建一个套餐、一张代金券 → 小程序里 A5 开台 → 点单页"团购"→ 套餐选酒面板 → 再点一瓶麦卡伦 → 下单 → 面板上看套餐那一行
import { readFileSync, writeFileSync } from 'node:fs'
import { start, check, say, sleep, OUT, shop, call } from './walk-lib.mjs'
import { barLogin, addGroupon } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const { mp, api, u, pw, end } = await start('团购套餐：点单页的套餐选酒面板')
try {
  const O = await barLogin(shop.username, shop.password)
  if (!shop.gp) {
    const set = await addGroupon(O, { platform: 1, type: 1, name: '双人微醺套餐', price: 12800, contents: [{ qty: 2, productIds: [shop.ids.gt, shop.ids.old] }, { qty: 1, productIds: [shop.ids.nut] }] })
    const voucher = await addGroupon(O, { platform: 1, type: 2, name: '58 代 100', price: 5800, face: 10000 })
    shop.gp = { set, voucher }
    writeFileSync(new URL('./shop.json', import.meta.url), JSON.stringify(shop))
    say('接口建好了团购项目：套餐', set, '代金券', voucher)
  }
  if ((await mp.page()).path === 'pages/login/index') await mp.loginWith(u, pw)
  await mp.go('/pages/home/index'); await sleep(900)
  await mp.tapText('.nav-item', '桌台'); await sleep(1000)
  await mp.tapText('.tile', 'A5'); await sleep(900)
  let td = await mp.inside('TableDetail')
  await td.tapText('.td-main-btn', '开台点单'); await sleep(2600)
  const orderId = (await mp.page()).query.orderId
  say('点单页的分类：', (await mp.texts('.op-chips .chip')).join('、'))
  check('点单页多了"团购"这一格', (await mp.texts('.op-chips .chip')).some((t) => t.includes('团购')))
  await mp.tapText('.op-chips .chip', '团购'); await sleep(700)
  say('团购下面：', (await mp.texts('.op-item')).join(' / ').replace(/\s+/g, ' '))
  await mp.shot(OUT + '101-点单页-团购.png')
  await mp.tap('.st-plus', 0); await sleep(1000)
  let sp = await mp.inside('SetPicker')
  say('套餐面板：', (await sp.texts('.sp-head')).join(''), '｜固定的：', (await sp.texts('.sp-fixed-row')).join('、'), '｜任选：', (await sp.texts('.sp-group')).join(' / ').replace(/\s+/g, ' '), '｜按钮：', (await sp.texts('.sp-go')).join(''))
  check('套餐面板出来了，没选够时按钮写"还差 2 杯"', (await sp.has('.sheet.is-open')) === 1 && (await sp.texts('.sp-go'))[0] === '还差 2 杯', (await sp.texts('.sp-go'))[0])
  await mp.shot(OUT + '102-套餐选酒-没选.png')
  const optNames = await sp.texts('.sp-opt-name')
  // 每个可选的酒一行一个加号（没选时没有减号）；最后一个加号是"份数"的
  const plusOf = async (name) => { const names = await sp.texts('.sp-opt-name'); return names.indexOf(name) }
  await sp.tap('.sp-opt .st-plus', await plusOf('古典')); await sleep(400)
  check('选了 1 杯：按钮写"还差 1 杯"', (await sp.texts('.sp-go'))[0] === '还差 1 杯', (await sp.texts('.sp-go'))[0])
  await sp.tap('.sp-opt .st-plus', await plusOf('古典')); await sleep(400)
  check('选够 2 杯：按钮变成"加入 ¥128"', (await sp.texts('.sp-go'))[0] === '加入 ¥128', (await sp.texts('.sp-go'))[0])
  await mp.shot(OUT + '103-套餐选酒-选够.png')
  await sp.tap('.sp-go'); await sleep(900)
  say('加入以后底下那条：', (await mp.texts('.op-bar')).join(' ').replace(/\s+/g, ' '))
  await mp.tapText('.op-chips .chip', '威士忌'); await sleep(600)
  await mp.tap('.st-plus', 0); await sleep(500)
  await mp.tap('.op-bar-go'); await sleep(2500)
  const o = await api.get('/bar/order/get', { id: orderId })
  const all = o.batches.flatMap((b) => b.items)
  say('后端的明细：', all.map((i) => `${i.productName}×${i.quantity} kind${i.kind} ¥${i.amount / 100}`).join('、'))
  check('下单：后端有套餐一行（128 元）、套餐里的两杯古典和一份坚果（0 元）、单点麦卡伦，合计 1408', o.amount === 12800 + 128000 && all.filter((i) => i.kind === 1).length === 1 && all.filter((i) => i.kind === 2).length >= 2, `合计 ${o.amount}`)
  await sleep(600)
  if (!(await mp.els('.sheet.is-open')).length) { await mp.tapText('.tile', 'A5'); await sleep(900) }
  td = await mp.inside('TableDetail')
  say('面板上：', (await td.texts('.td-item')).join(' / '), '｜套餐里的几杯：', (await td.texts('.td-cup')).join('、'))
  check('面板上套餐一行带"美团"标，下面缩进写着里面的几杯', (await td.texts('.td-set-head')).join('').includes('美团') && (await td.has('.td-cup')) >= 2)
  await mp.shot(OUT + '104-面板-带套餐的单.png')
  check('（取消待出品）带套餐的这一轮下单就记成已出品，面板上没有"出品"按钮', o.batches.every((b) => b.made) && (await td.has('.td-made')) === 0, '出品按钮 ' + (await td.has('.td-made')) + ' 个')
} catch (e) { check('走完这一段', false, e.message) }
end()
