// 看板（手机，店主，2026-12-08 新导航）：今日/本周/本月、钱那张卡片最下面"记账"那一行、待办（未结、待出品）、
// "赠送 退单 退款"那一行点开三格、优惠用了多少、"收款方式"那一行、小结只露一句；"更多"里的出品、交班、业绩。
// 原来这一段查的是店主工作台。同一件事只是换了入口的，这里照新入口再查一遍；
// 跟基线对的时候算在原来"店主工作台：各个入口"名下（compare.py 里的对照表）
import { start, check, say, sleep, OUT, shop, at, navOn, viaMore, rectOf, clearOfCap } from './walk-lib.mjs'
const { mp, api, u, pw, end } = await start('看板（店主）：各个入口')
const flat = (a) => a.map((t) => t.replace(/\s+/g, '')).join('|')
const backHome = async (sel) => { await mp.tap(sel); await sleep(1300); return (await at(mp, 'pages/home/index')) }
const toBoard = async () => { await mp.tapText('.nav-item', '看板'); await sleep(1500); return mp.inside('WorkBoss') }
try {
  check('店主登录后进首页', (await mp.loginWith(u, pw)) === 'pages/home/index')
  await sleep(2000)
  const nav = flat(await mp.texts('.nav-item'))
  check('（新导航）店主的导航四个：看板、桌台、订单、更多，进来落在看板', nav === '看板|桌台|订单|更多' && (await navOn(mp)) === '看板' && (await mp.texts('.band-title')).join('') === '看板', nav + '；亮着 ' + (await navOn(mp)) + '；标题 ' + (await mp.texts('.band-title')).join(''))
  let wb = await mp.inside('WorkBoss')
  say('看板能点的：', (await wb.taps()).join(' | '))
  await mp.shot(OUT + '89-看板.png')
  // 今日、本周、本月
  const periods = await wb.texts('.wb-period')
  say('时间段：', periods.join(' | '))
  const big0 = (await wb.texts('.wk-big')).join('').replace(/\s+/g, '')
  await wb.tap('.wb-period', 1); await sleep(900)
  check('点第二个时间段：这一格亮了', (await wb.classOf('.wb-period', 1)).includes('is-on'), (await wb.texts('.wk-big')).join('').replace(/\s+/g, '') + '（今日是 ' + big0 + '）')
  await wb.tap('.wb-period', 0); await sleep(700)
  // 钱那张卡片最下面那一行 → 记账页
  if (await wb.has('.kb-ledger')) {
    say('今日支出那一行：', (await wb.texts('.kb-ledger')).join(' ').replace(/\s+/g, ' '))
    await wb.tap('.kb-ledger'); await sleep(900)
    check('（新导航）点钱那张卡片最下面"记账"那一行：进记账页', (await at(mp, 'pages/ledger/index')), (await mp.page()).path)
    await sleep(1200)
    await clearOfCap(mp, '（新导航）记账页：顶上的字不跟胶囊重叠', ['.sub-title', '.sub-back'])
    await mp.shot(OUT + '89b-记账页.png')
    check('（新导航）从记账页返回：回到首页，还在看板', (await backHome('.sub-back')) && (await navOn(mp)) === '看板', (await mp.page()).path + ' 亮着 ' + (await navOn(mp)))
    wb = await mp.inside('WorkBoss')
  } else say('（今天没有支出那一行）')
  // 待办：未结
  let todos = await wb.texts('.wk-todo')
  say('待办：', todos.join(' / ') || '(没有)')
  const unpaidIdx = todos.findIndex((t) => t.includes('未结') || t.includes('没结') || t.includes('待收'))
  if (unpaidIdx >= 0) {
    await wb.tap('.wk-todo', unpaidIdx); await sleep(1000)
    check('点待办里未结的那一行：切到桌台', (await navOn(mp)) === '桌台', await navOn(mp))
    wb = await toBoard()
  }
  // 待办：待出品。先用接口在一张进行中的桌上再点一杯（不出品），看板上就该有"待出品"那一行
  const target = (await api.open()).find((o) => !o.settled)
  if (target) {
    const r = await api.post('/bar/order/place', { orderId: target.id, items: [{ productId: shop.ids.old, quantity: 1 }] })
    say('接口在', target.tableNo, '上再点一杯古典（不出品）：', r.code, r.msg || '')
    const nPend = (await api.open()).filter((o) => o.pendingBatchCount > 0).length
    wb = await toBoard()
    todos = await wb.texts('.wk-todo')
    say('待办：', todos.join(' / '), '｜后端：有待出品的桌', nPend, '张')
    const pIdx = todos.findIndex((t) => t.includes('待出品'))
    check('（新导航）看板的待办里有"待出品"那一行，桌数跟后端一样', pIdx >= 0 && todos[pIdx].replace(/\s+/g, '').includes('待出品' + nPend + '桌') && todos[pIdx].includes(target.tableNo), todos.join(' / '))
    await wb.tap('.wk-todo', pIdx); await sleep(1500)
    let ps = await mp.inside('PendingSheet')
    const groups = await ps.texts('.pd-group')
    check('（新导航）点待办里"待出品"那一行：切到桌台，待出品的清单跟着打开，里面有那一轮', (await navOn(mp)) === '桌台' && (await ps.has('.sheet.is-open')) === 1 && groups.length === nPend && groups.some((g) => g.includes(target.tableNo) && g.includes('古典')), '亮着 ' + (await navOn(mp)) + '；清单开着 ' + (await ps.has('.sheet.is-open')) + '；' + groups.join(' / '))
    await mp.shot(OUT + '90-店主-桌台-待出品清单.png')
    if (nPend === 1 && (await ps.has('.wk-made')) === 1) {
      await ps.tap('.wk-made'); await sleep(2000)
      const o = await api.get('/bar/order/get', { id: target.id })
      ps = await mp.inside('PendingSheet')
      check('（新导航）店主在清单里点"出品"：后端记成已出品，清单自己收起', o.batches.every((b) => b.made) && (await ps.has('.sheet.is-open')) === 0, '没出品的轮次 ' + o.batches.filter((b) => !b.made).length + '；清单开着 ' + (await ps.has('.sheet.is-open')))
    } else {
      // 别的桌也有待出品的：这里不在清单里点了（下一段要这张单上没有待出品的），用接口把刚点的这一轮记成已出品
      say('（清单里不止一轮，这一条不在界面上点：用接口把刚点的那一轮记成已出品）')
      const o = await api.get('/bar/order/get', { id: target.id })
      for (const b of o.batches.filter((x) => !x.made)) await api.post('/bar/order/batch-made', { id: b.id })
      await ps.tap('.mask'); await sleep(700)
    }
    wb = await toBoard()
  } else say('（这时候没有进行中的桌，待出品那一行没法验）')
  // 赠送、退单、退款：先是一行，点开是三格
  say('"赠送 退单 退款"那一行：', (await wb.texts('.kb-row-loss')).join(' ').replace(/\s+/g, ' '))
  await wb.tap('.kb-row-loss'); await sleep(900)
  const cells = await wb.texts('.wb-loss-cell')
  say('三格：', cells.join(' | '))
  check('（新导航）点"赠送 退单 退款"那一行：面板从底下出来，里面三格', (await wb.has('.kb-sheet.is-open')) === 1 && cells.length === 3 && cells[0].includes('赠送') && cells[1].includes('退单') && cells[2].includes('退款'), '开着的面板 ' + (await wb.has('.kb-sheet.is-open')) + ' 块；' + cells.join(' | '))
  await mp.shot(OUT + '91a-看板-赠送退单退款.png')
  // 优惠用了多少（今天用过预设优惠才有这一行）
  const lossRows = await wb.texts('.wb-loss-row')
  say('三格下面的几行：', lossRows.join(' / ') || '(没有)')
  const promoIdx = lossRows.findIndex((t) => t.includes('优惠'))
  if (promoIdx >= 0) {
    await wb.tap('.wb-loss-row', promoIdx); await sleep(1000)
    const pu = await wb.inside('PromoUsageSheet')
    check('点"优惠"那一行：面板出来了', (await pu.has('.sheet.is-open')) === 1, (await pu.texts('.sheet')).join(' ').replace(/\s+/g, ' ').slice(0, 60))
    await mp.shot(OUT + '92-店主-优惠用了多少.png')
    await pu.tap('.mask'); await sleep(700)
    await wb.tap('.kb-row-loss'); await sleep(900)
  }
  await wb.tap('.wb-loss-cell', 1); await sleep(1800)
  const op = await mp.inside('OrdersPanel')
  const segOn = flat(await op.texts('.seg-item.is-on'))
  check('点"退单"那一格：切到底下"订单"那一格，停在退单', (await navOn(mp)) === '订单' && (await mp.texts('.band-title')).join('') === '订单' && segOn === '退单', '亮着 ' + (await navOn(mp)) + '；标题 ' + (await mp.texts('.band-title')).join('') + '；停在 ' + segOn + '；合计 ' + (await mp.texts('.band-sum')).join(''))
  say('退单记录：', (await op.texts('.od-row')).slice(0, 6).join(' | ') || (await op.texts('.od-empty')).join(''))
  await mp.shot(OUT + '91-店主-订单-退单.png')
  // 再点一下底下的"订单"：回到"订单"那一栏（不停在退单了）
  await mp.tapText('.nav-item', '订单'); await sleep(1500)
  check('（新导航）停在退单时再点一下底下的"订单"：回到"订单"那一栏', flat(await (await mp.inside('OrdersPanel')).texts('.seg-item.is-on')) === '订单', flat(await (await mp.inside('OrdersPanel')).texts('.seg-item.is-on')))
  wb = await toBoard()
  check('（新导航）回到看板：刚才那块面板是收着的', (await wb.has('.kb-sheet.is-open')) === 0, String(await wb.has('.kb-sheet.is-open')))
  // 收款方式
  say('"收款方式"那一行：', (await wb.texts('.kb-row-methods')).join(' ').replace(/\s+/g, ' '), '｜能点：', ((await wb.classOf('.kb-row-methods')) || '').includes('tap'))
  if (((await wb.classOf('.kb-row-methods')) || '').includes('tap')) {
    await wb.tap('.kb-row-methods'); await sleep(900)
    const ms = await wb.texts('.wb-method')
    check('（新导航）点"收款方式"那一行：面板出来，每种收了多少各一行', (await wb.has('.kb-sheet.is-open')) === 1 && ms.length >= 1 && ms.every((t) => t.includes('¥')), ms.join(' / '))
    await mp.shot(OUT + '91c-看板-收款方式.png')
    await wb.tap('.mask', 1); await sleep(700)
    check('（新导航）点面板外面：收起来了', (await wb.has('.kb-sheet.is-open')) === 0, String(await wb.has('.kb-sheet.is-open')))
  } else say('（今天还没有收款，这一行点不开）')
  // 小结：只露一句，点开看全文
  if (await wb.has('components\\/DigestCard')) {
    const dg = await wb.inside('DigestCard')
    if (await dg.has('.dg-fold')) {
      const first = (await dg.texts('.dg-fold-line')).join('')
      await dg.tap('.dg-fold'); await sleep(1000)
      const lines = await dg.texts('.dg-line')
      const same = (a, b) => a.replace(/\s+/g, '') === b.replace(/\s+/g, '')
      check('（新导航）小结只露第一句，点开从底下出来全文，带翻前后一天的箭头', first.length > 0 && (await dg.has('.dg-sheet.is-open')) === 1 && lines.length >= 1 && same(lines[0], first) && (await dg.has('.dg-arrow')) === 2, '露出来的：' + first + '；全文 ' + lines.length + ' 句；箭头 ' + (await dg.has('.dg-arrow')) + ' 个')
      await mp.shot(OUT + '91d-看板-小结.png')
      await dg.tap('.mask'); await sleep(700)
    } else say('（今天没有小结那一张）')
  } else say('（没有小结那一张）')
  // 第一屏：钱那张卡片和待办都在第一屏里
  await mp.evalApp(function () { return new Promise(function (res) { wx.pageScrollTo({ scrollTop: 0, duration: 0, complete: function () { setTimeout(res, 400) } }) }) })
  const winH = await mp.evalApp(function () { return wx.getSystemInfoSync().windowHeight })
  const moneyR = await rectOf(mp, '.panel >>> .kb-money'), todoR = await rectOf(mp, '.panel >>> .wk-list'), navR = await rectOf(mp, '.nav')
  check('（新导航）看板第一屏：钱那张卡片整张、待办那张卡片的头一行，都在导航上面（不用划）', !!moneyR && !!todoR && !!navR && moneyR.top > 0 && moneyR.bottom < navR.top && todoR.top + 60 <= navR.top, moneyR && todoR && navR ? `屏幕高 ${winH}；钱 上${Math.round(moneyR.top)} 下${Math.round(moneyR.bottom)}；待办那张卡片 上${Math.round(todoR.top)} 下${Math.round(todoR.bottom)}；导航上沿 ${Math.round(navR.top)}` : '量不到')

  // ---- 更多 ----
  await mp.tapText('.nav-item', '更多'); await sleep(2000)
  let mo = await mp.inside('MorePanel')
  const glab = flat(await mo.texts('.mr-glab')), names = flat(await mo.texts('.mr-name'))
  say('更多：', (await mo.texts('.mr-row')).join(' / '))
  check('（新导航）店主的"更多"：当班 交班、沽清、记一笔；客人 存酒；经营 记账、业绩、出品；没有"本班业绩"那一行', (await mp.texts('.band-title')).join('') === '更多' && glab === '当班|客人|经营' && names === '交班|沽清|记一笔|存酒|记账|业绩|出品' && (await mo.has('.mr-stat')) === 0, glab + '；' + names + '；本班业绩那一行 ' + (await mo.has('.mr-stat')) + ' 个')
  const vals = await mo.texts('.mr-val-text')
  check('（新导航）"更多"每一行右边写着现在的状态：交班写几点开的班、存酒写在存几瓶、记账写本月结余、出品写今天几份；沽清、记一笔不写', vals.length === 7 && vals[1] === '' && vals[2] === '' && vals[0].includes('开班') && vals[3].includes('瓶') && vals[4].includes('本月结余') && vals[6].includes('份'), vals.map((v) => v || '（空）').join(' | '))
  await mp.shot(OUT + '92b-店主-更多.png')
  // 出品
  await mo.tap('.mr-row-output'); await sleep(900)
  check('点"出品"那一行进出品页', (await at(mp, 'pages/output/index')), (await mp.page()).path)
  await mp.shot(OUT + '93-店主-出品页.png')
  check('返回到首页', await backHome('.op-back'))
  // 交班
  mo = await mp.inside('MorePanel')
  await mo.tap('.mr-row-shift'); await sleep(900)
  check('从"更多"点"交班"进交班页', (await at(mp, 'pages/shift/index')), (await mp.page()).path)
  say('交班页顶上：', (await mp.texts('.sf-head')).join(' ').replace(/\s+/g, ' '), '｜能点的：', (await mp.taps()).join(' | '))
  await mp.shot(OUT + '94-店主-交班页.png')
  check('返回到首页', await backHome('.sf-back'))
  // 业绩
  mo = await mp.inside('MorePanel')
  await mo.tap('.mr-row-perf'); await sleep(900)
  check('（新导航）从"更多"点"业绩"进业绩页', (await at(mp, 'pages/perf/index')), (await mp.page()).path)
  await sleep(1500)
  const pf = await mp.inside('PerfPanel')
  say('业绩页能点的：', (await pf.taps()).join(' | '))
  await clearOfCap(mp, '（新导航）业绩页：顶上的字不跟胶囊重叠', ['.sub-title', '.sub-back'])
  await mp.shot(OUT + '95-店主-业绩页.png')
  check('（新导航）从业绩页返回：回到首页，还停在"更多"', (await backHome('.sub-back')) && (await navOn(mp)) === '更多', (await mp.page()).path + ' 亮着 ' + (await navOn(mp)))
} catch (e) { check('走完这一段', false, e.message) }
end()
