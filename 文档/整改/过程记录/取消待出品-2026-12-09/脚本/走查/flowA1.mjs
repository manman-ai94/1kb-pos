// 桌台详情面板（手机，店主）：加人数、开台点单（直接进点单页）、退回来撤台（点两下）、再开台、退回来点"点单"进点单页
// 2026-12-08 照减法以后的排法改过：空桌的按钮是"开台点单"，点了直接进点单页
import { start, check, say, sleep, OUT, shop, at } from './walk-lib.mjs'
const { mp, api, u, pw, end } = await start('桌台详情：开台、撤台、点单入口')
try {
  check('登录后进首页', (await mp.loginWith(u, pw)) === 'pages/home/index')
  await mp.tapText('.nav-item', '桌台'); await sleep(1000)
  await mp.tapText('.tile', 'A1'); await sleep(900)
  let td = await mp.inside('TableDetail')
  check('面板里找得到东西', (await td.has('.td')) === 1, '能点的：' + (await td.taps()).join(' | '))
  check('空桌写着空闲', (await td.texts('.td-state')).join('').includes('空闲'))
  const before = (await td.texts('.st-num'))[0]
  await td.tap('.st-plus'); await sleep(300); await td.tap('.st-plus'); await sleep(300)
  const after = (await td.texts('.st-num'))[0]
  check('点两下加号，人数加 2', Number(after) === Number(before) + 2, `${before} → ${after}`)
  await td.tap('.st-btn', 0); await sleep(300)
  const after2 = (await td.texts('.st-num'))[0]
  check('点一下减号，人数减 1', Number(after2) === Number(after) - 1, `${after} → ${after2}`)
  await mp.shot(OUT + '40-面板-空桌-改了人数.png')
  check('（减法）空桌的按钮写着"开台点单"', (await td.texts('.td-main-btn'))[0] === '开台点单', (await td.texts('.td-main-btn'))[0])
  await td.tapText('.td-main-btn', '开台点单'); await sleep(2600)
  let open = await api.open()
  check('点"开台"：后端有了 A1 的单，人数对', open.length === 1 && open[0].tableNo === 'A1' && open[0].guests === Number(after2), open.map((o) => `${o.tableNo} ${o.guests}人`).join('、'))
  await at(mp, 'pages/order/index'); let pg = await mp.page()
  check('（减法）点"开台点单"直接进了点单页，带着这张单的单号', pg.path === 'pages/order/index' && String(pg.query.orderId) === String(open[0] && open[0].id), pg.path + ' ' + JSON.stringify(pg.query))
  await mp.tap('.op-back'); await sleep(1600)
  check('（减法）没点单就退回来：回到首页，面板还开着', (await at(mp, 'pages/home/index')) && (await mp.els('.sheet.is-open')).length === 1, (await mp.page()).path + ' 开着 ' + (await mp.els('.sheet.is-open')).length + ' 个')
  td = await mp.inside('TableDetail')
  check('面板变成已开台', (await td.texts('.td-state')).join('').includes('已开台'), (await td.texts('.td-state')).join(''))
  check('没点单时是 撤台、点单 两个按钮', (await td.texts('.td-actions .btn')).join('|') === '撤台|点单', (await td.texts('.td-actions .btn')).join('|'))
  await mp.shot(OUT + '41-面板-已开台-还没点单.png')
  // 撤台：点两下
  await td.tapText('.td-side-btn', '撤台'); await sleep(500)
  check('撤台点第一下：变成"确认撤台"，单还在', (await td.texts('.td-side-btn'))[0] === '确认撤台' && (await api.open()).length === 1, (await td.texts('.td-side-btn'))[0])
  await mp.shot(OUT + '42-面板-撤台第一下.png')
  await td.tapText('.td-side-btn', '确认撤台'); await sleep(1800)
  open = await api.open()
  check('撤台点第二下：后端没有占桌的单了', open.length === 0, String(open.length))
  check('桌台格子回到空闲', (await mp.texts('.tile'))[0].replace(/\s+/g, '') === 'A1空闲', (await mp.texts('.tile'))[0].replace(/\s+/g, ''))
  // 再开台，点"点单"
  const sheetOpen = ((await mp.els('.sheet.is-open')).length)
  say('撤台以后面板还开着吗：', sheetOpen ? '开着' : '收起了')
  if (!sheetOpen) { await mp.tapText('.tile', 'A1'); await sleep(900) }
  td = await mp.inside('TableDetail')
  await td.tapText('.td-main-btn', '开台点单'); await sleep(2600)
  open = await api.open()
  check('再开台成功', open.length === 1 && open[0].tableNo === 'A1', open.map((o) => `${o.tableNo} ${o.guests}人 单号${o.id}`).join('、'))
  await mp.tap('.op-back'); await sleep(1600)
  td = await mp.inside('TableDetail')
  await td.tapText('.td-main-btn', '点单'); await sleep(2200)
  await at(mp, 'pages/order/index'); const page = await mp.page()
  check('点"点单"进了点单页，带着这张单的单号', page.path === 'pages/order/index' && String(page.query.orderId) === String(open[0].id), page.path + ' ' + JSON.stringify(page.query))
} catch (e) { check('走完这一段', false, e.message) }
end()
