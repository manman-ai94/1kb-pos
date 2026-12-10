// 店员（手机，店员阿杰，2026-12-08 新导航）：进来落在桌台；桌台页顶上"待出品"点开清单、在清单里点出品；
// "更多"里有哪几行、记一笔（今天记的、删）、沽清、交班；底下"订单"那一格。
// 原来这一段查的是店员工作台（待办、四个快捷入口、今日订单、本班）。新导航里店员没有工作台了：
// 同一件事只是换了入口的，这里照新入口再查一遍；跟基线对的时候这一段算在原来"店员工作台：出品、快捷入口、记一笔"名下（compare.py 里的对照表）
import { start, check, say, sleep, OUT, shop, call, ok, at, navOn } from './walk-lib.mjs'
import { barLogin } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const { mp, api, u, pw, end } = await start('店员：待出品清单、更多里的记一笔和沽清、订单、交班', 'staff')
const flat = (a) => a.map((t) => t.replace(/\s+/g, '')).join('|')
try {
  // 先用店主的身份在 A4 开台、点一杯古典（接口）
  const O = await barLogin(shop.username, shop.password)
  const tables = ok(await call('GET', '/bar/table/list', O), '桌台')
  const a4 = tables.find((t) => t.no === 'A4')
  const had = ok(await call('GET', '/bar/order/open-list', O), '占桌的单').find((x) => x.tableNo === 'A4')
  const orderId = had ? had.id : ok(await call('POST', '/bar/order/open', { ...O, body: { tableId: a4.id, guests: 2 } }), '开台')
  if (!had) ok(await call('POST', '/bar/order/place', { ...O, body: { orderId, items: [{ productId: shop.ids.old, quantity: 1 }] } }), '点单')
  say(had ? 'A4 上一回已经开好台、点了一杯古典，接着用' : '接口在 A4 开台、点一杯古典')
  check('店员登录后进首页', (await mp.loginWith(u, pw)) === 'pages/home/index')
  await sleep(1800)
  const nav = flat(await mp.texts('.nav-item'))
  say('店员的导航：', nav, '｜亮着：', await navOn(mp), '｜标题：', (await mp.texts('.band-title')).join(''))
  check('（新导航）店员的导航三个：桌台、订单、更多，进来落在桌台；标题右边没有头像了', nav === '桌台|订单|更多' && (await navOn(mp)) === '桌台' && (await mp.texts('.band-title')).join('') === '桌台' && (await mp.els('.band-avatar')).length === 0 && (await mp.els('.band-me')).length === 0, nav + '；亮着 ' + (await navOn(mp)) + '；头像 ' + (await mp.els('.band-avatar')).length + ' 个')

  // ---- 桌台页顶上的"待出品"：点开清单，在清单里出品 ----
  let stat = flat(await mp.texts('.stat-pending'))
  check('（新导航）桌台页顶上"待出品"写着 1，带小箭头、能点', stat.includes('待出品') && stat.includes('1') && ((await mp.classOf('.stat-pending')) || '').includes('tap') && (await mp.els('.stat-go-icon')).length === 1, stat + '；' + (await mp.classOf('.stat-pending')) + '；小箭头 ' + (await mp.els('.stat-go-icon')).length + ' 个')
  await mp.shot(OUT + '81-店员-桌台.png')
  await mp.tap('.stat-pending'); await sleep(1300)
  let ps = await mp.inside('PendingSheet')
  const groups = await ps.texts('.pd-group')
  say('待出品清单：', (await ps.texts('.sheet-title')).join(''), '｜', groups.join(' / '))
  check('（新导航）点"待出品"：清单从底下出来，里面有 A4 那一轮（古典），右边"出品"', (await ps.has('.sheet.is-open')) === 1 && groups.length === 1 && groups[0].includes('A4') && groups[0].includes('古典') && flat(await ps.texts('.wk-made')) === '出品', groups.join(' / '))
  await mp.shot(OUT + '81b-店员-待出品清单.png')
  await ps.tap('.wk-made'); await sleep(2000)
  const o = ok(await call('GET', '/bar/order/get', { ...O, query: { id: orderId } }), '取单')
  check('在清单里点"出品"：后端这一轮记成已出品', o.batches.every((b) => b.made))
  ps = await mp.inside('PendingSheet')
  stat = flat(await mp.texts('.stat-pending'))
  check('（新导航）出完最后一轮：清单自己收起，顶上"待出品"回到 0、不能点了', (await ps.has('.sheet.is-open')) === 0 && stat.includes('0') && !((await mp.classOf('.stat-pending')) || '').includes('tap') && (await mp.els('.stat-go-icon')).length === 0, '清单开着 ' + (await ps.has('.sheet.is-open')) + '；' + stat + '；' + (await mp.classOf('.stat-pending')))

  // ---- 更多 ----
  await mp.tapText('.nav-item', '更多'); await sleep(1800)
  let mo = await mp.inside('MorePanel')
  const glab = flat(await mo.texts('.mr-glab')), names = flat(await mo.texts('.mr-name'))
  say('更多：', (await mo.texts('.mr-me')).join(' '), '｜', (await mo.texts('.mr-stat')).join(' '), '｜', (await mo.texts('.mr-row')).join(' / '))
  check('（新导航）店员的"更多"：名片下面一行"本班业绩"；当班 交班、沽清、记一笔，客人 存酒；没有"经营"那一组', (await navOn(mp)) === '更多' && (await mp.texts('.band-title')).join('') === '更多' && glab === '当班|客人' && names === '交班|沽清|记一笔|存酒' && (await mo.has('.mr-stat')) === 1 && flat(await mo.texts('.mr-stat-lab')) === '本班业绩', glab + '；' + names + '；本班业绩那一行 ' + (await mo.has('.mr-stat')) + ' 个')
  await mp.shot(OUT + '82-店员-更多.png')
  // 记一笔
  await mo.tap('.mr-row-expense'); await sleep(900)
  let ex = await mp.inside('ExpenseSheet')
  await ex.input('.fm-money-input', '15'); await sleep(300)
  await ex.tapText('.fm-chips .chip', '其他'); await sleep(300)
  await ex.input('.fm-input', '打车送酒'); await sleep(300)
  await ex.tap('.fm-go'); await sleep(2000)
  say('点记下以后：', (await ex.texts('.fm-err')).join(''), '｜今天记的：', (await ex.texts('.ex-row')).join(' / '))
  const mine = await api.get('/bar/ledger/expense-mine')
  check('店员从"更多"点"记一笔"：后端有了这一笔 15 元', mine.some((e) => e.note === '打车送酒' && e.amount === 1500 && !e.removed), mine.map((e) => `${e.key} ${e.amount} ${e.note}`).join('、'))
  check('面板下面"今天记的"里有它，带"删"', (await ex.texts('.ex-row')).some((t) => t.includes('打车送酒') && t.includes('删')))
  await mp.shot(OUT + '82b-店员-记一笔-今天记的.png')
  await ex.tap('.ex-del'); await sleep(500)
  check('删点第一下：变成"确认删"', (await ex.texts('.ex-del'))[0] === '确认删', (await ex.texts('.ex-del')).join('|'))
  await ex.tap('.ex-del'); await sleep(1800)
  check('删点第二下：后端这一笔标成删掉了', (await api.get('/bar/ledger/expense-mine')).some((e) => e.note === '打车送酒' && e.removed))
  // 面板关掉：点遮罩
  await ex.tap('.mask'); await sleep(700)
  // 沽清
  mo = await mp.inside('MorePanel')
  await mo.tap('.mr-row-soldout'); await sleep(900)
  check('点"沽清"进沽清页', (await at(mp, 'pages/soldout/index')), (await mp.page()).path)
  await mp.shot(OUT + '83-沽清页.png')
  await mp.tap('.so-back'); await sleep(1300)
  check('（新导航）从沽清页返回：回到首页，还停在"更多"', (await at(mp, 'pages/home/index')) && (await navOn(mp)) === '更多', (await mp.page()).path + ' 亮着 ' + (await navOn(mp)))

  // ---- 底下的"订单" ----
  await mp.tapText('.nav-item', '订单'); await sleep(1800)
  const op = await mp.inside('OrdersPanel')
  say('订单：标题', (await mp.texts('.band-title')).join(''), '｜小字', (await mp.texts('.band-small')).join(''), '｜合计', (await mp.texts('.band-sum')).join(''), '｜哪一天', (await op.texts('.od-day')).join(''), '｜', (await op.texts('.od-row')).length, '行')
  check('（新导航）店员点底下"订单"：标题是"订单"，能翻哪一天；没有退单、赠送、退款那一排（阿杰没有交班权限，也看不了营业数）', (await navOn(mp)) === '订单' && (await mp.texts('.band-title')).join('') === '订单' && (await op.has('.od-days')) === 1 && (await op.has('.od-seg')) === 0, '亮着 ' + (await navOn(mp)) + '；切换那一排 ' + (await op.has('.od-seg')) + ' 个')
  await mp.shot(OUT + '84-店员-订单.png')

  // ---- 交班 ----
  await mp.tapText('.nav-item', '更多'); await sleep(1500)
  mo = await mp.inside('MorePanel')
  say('交班那一行：', (await mo.texts('.mr-row-shift')).join(' '))
  await mo.tap('.mr-row-shift'); await sleep(900)
  check('从"更多"点"交班"进交班页', (await at(mp, 'pages/shift/index')), (await mp.page()).path)
  await mp.shot(OUT + '85-店员-交班页.png')
  await mp.tap('.sf-back'); await sleep(1300)
  check('返回到首页', (await at(mp, 'pages/home/index')), (await mp.page()).path)
} catch (e) { check('走完这一段', false, e.message) }
end()
