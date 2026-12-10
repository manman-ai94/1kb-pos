// 店主工作台（手机）：今日/本周/本月、今日支出那一行、待办、今日订单、赠送退单退款三格、优惠用了多少、出品、本班
import { start, check, say, sleep, OUT, shop } from './walk-lib.mjs'
const { mp, api, u, pw, end } = await start('店主工作台：各个入口')
const backHome = async (sel) => { await mp.tap(sel); await sleep(1300); return (await mp.page()).path === 'pages/home/index' }
try {
  check('店主登录后进首页', (await mp.loginWith(u, pw)) === 'pages/home/index')
  await sleep(1500)
  let wb = await mp.inside('WorkBoss')
  say('工作台能点的：', (await wb.taps()).join(' | '))
  await mp.shot(OUT + '89-店主工作台.png')
  // 今日、本周、本月
  const periods = await wb.texts('.wb-period')
  say('时间段：', periods.join(' | '))
  const big0 = (await wb.texts('.wk-big')).join('').replace(/\s+/g, '')
  await wb.tap('.wb-period', 1); await sleep(900)
  check('点第二个时间段：这一格亮了', (await wb.classOf('.wb-period', 1)).includes('is-on'), (await wb.texts('.wk-big')).join('').replace(/\s+/g, '') + '（今日是 ' + big0 + '）')
  await wb.tap('.wb-period', 0); await sleep(700)
  // 今日支出那一行 → 记账
  if (await wb.has('.wb-ledger')) {
    await wb.tap('.wb-ledger'); await sleep(1200)
    check('点今日支出那一行：切到记账', (await mp.texts('.nav-item.is-on')).join('') === '记账', (await mp.texts('.nav-item.is-on')).join(''))
    await mp.tapText('.nav-item', '工作台'); await sleep(1200)
    wb = await mp.inside('WorkBoss')
  } else say('（今天没有支出那一行）')
  // 待办
  const todos = await wb.texts('.wk-todo')
  say('待办：', todos.join(' / ') || '(没有)')
  const unpaidIdx = todos.findIndex((t) => t.includes('未结') || t.includes('没结') || t.includes('待收'))
  if (unpaidIdx >= 0) {
    await wb.tap('.wk-todo', unpaidIdx); await sleep(1000)
    check('点待办里未结的那一行：切到桌台', (await mp.texts('.nav-item.is-on')).join('') === '桌台', (await mp.texts('.nav-item.is-on')).join(''))
    await mp.tapText('.nav-item', '工作台'); await sleep(1200)
    wb = await mp.inside('WorkBoss')
  }
  // 今日订单
  await wb.tapText('.wk-more', '今日订单'); await sleep(1800)
  check('点"今日订单"进今日订单页', (await mp.page()).path === 'pages/orders/index', (await mp.page()).path)
  say('今日订单页顶上：', (await mp.texts('.od-head')).join(' ').replace(/\s+/g, ' '))
  await mp.shot(OUT + '90-店主-今日订单.png')
  check('返回到首页', await backHome('.od-back'))
  // 赠送、退单、退款三格
  wb = await mp.inside('WorkBoss')
  say('三格：', (await wb.texts('.wb-loss-cell')).join(' | '))
  await wb.tap('.wb-loss-cell', 1); await sleep(1800)
  let page = await mp.page()
  check('点"退单"那一格：进今日订单页，停在退单', page.path === 'pages/orders/index', page.path + ' ' + JSON.stringify(page.query))
  say('退单记录：', (await mp.taps()).slice(0, 8).join(' | '))
  await mp.shot(OUT + '91-店主-今日订单-退单.png')
  check('返回到首页', await backHome('.od-back'))
  wb = await mp.inside('WorkBoss')
  // 优惠用了多少
  const lossRows = await wb.texts('.wb-loss-row')
  say('三格下面的几行：', lossRows.join(' / ') || '(没有)')
  const promoIdx = lossRows.findIndex((t) => t.includes('优惠'))
  if (promoIdx >= 0) {
    await wb.tap('.wb-loss-row', promoIdx); await sleep(1000)
    const ps = await wb.inside('PromoUsageSheet')
    check('点"优惠"那一行：面板出来了', (await ps.has('.sheet.is-open')) === 1, (await ps.texts('.sheet')).join(' ').replace(/\s+/g, ' ').slice(0, 60))
    await mp.shot(OUT + '92-店主-优惠用了多少.png')
    await ps.tap('.mask'); await sleep(700)
  }
  // 出品
  const shiftCards = await wb.texts('.wk-shift')
  say('底下几张卡片：', shiftCards.join(' / '))
  await wb.tap('.wk-shift', 0); await sleep(1800)
  check('点"出品"那一行进出品页', (await mp.page()).path === 'pages/output/index', (await mp.page()).path)
  await mp.shot(OUT + '93-店主-出品页.png')
  check('返回到首页', await backHome('.op-back'))
  // 本班
  wb = await mp.inside('WorkBoss')
  await wb.tap('.wk-shift-btn'); await sleep(1800)
  check('点本班的按钮进交班页', (await mp.page()).path === 'pages/shift/index', (await mp.page()).path)
  say('交班页顶上：', (await mp.texts('.sf-head')).join(' ').replace(/\s+/g, ' '), '｜能点的：', (await mp.taps()).join(' | '))
  await mp.shot(OUT + '94-店主-交班页.png')
  check('返回到首页', await backHome('.sf-back'))
  // 业绩
  await mp.tapText('.nav-item', '业绩'); await sleep(1500)
  const pf = await mp.inside('PerfPanel')
  say('业绩页能点的：', (await pf.taps()).join(' | '))
  await mp.shot(OUT + '95-店主-业绩页.png')
} catch (e) { check('走完这一段', false, e.message) }
end()
