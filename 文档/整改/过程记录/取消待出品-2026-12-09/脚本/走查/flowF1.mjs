// 改完顶栏以后复验：结账页（进行中、已结清、反结账中）、今日订单、交班、沽清四页顶上的字不跟微信的胶囊重叠
import { start, check, say, sleep, OUT, dockBtns, tapDock, at } from './walk-lib.mjs'
const { mp, api, u, pw, end } = await start('复验：四页顶上的字不被胶囊挡住')
// 量一个元素在屏幕上的位置：用小程序自己的 createSelectorQuery（自动化接口的 getOffset 量 <text> 会卡住）
const rectOf = (selector) => mp.evalApp(function (sel) {
  return new Promise(function (res) {
    wx.createSelectorQuery().select(sel).boundingClientRect(function (r) { res(r ? { left: r.left, top: r.top, right: r.right, bottom: r.bottom } : null) }).exec()
  })
}, selector)
const clear = async (what, selectors) => {
  const cap = await mp.evalApp(function () { return wx.getMenuButtonBoundingClientRect() })
  const out = []
  let good = true
  for (const s of selectors) {
    // 第一个（标题）量不到就算不对：页面还没出来时什么都量不到，不能当成"没重叠"
    const r = await rectOf(s); if (!r) { out.push(s + ' 没有'); if (s === selectors[0]) good = false; continue }
    const hit = r.right > cap.left && r.left < cap.right && r.bottom > cap.top && r.top < cap.bottom
    if (hit) good = false
    out.push(`${s} 左${Math.round(r.left)} 右${Math.round(r.right)} 上${Math.round(r.top)} 下${Math.round(r.bottom)}${hit ? ' ← 重叠' : ''}`)
  }
  check(what, good, `胶囊 左${cap.left} 上${cap.top} 下${cap.bottom}；` + out.join('；'))
}
try {
  if ((await mp.page()).path === 'pages/login/index') await mp.loginWith(u, pw)
  await mp.go('/pages/home/index'); await sleep(900)
  const a4 = (await api.open()).find((o) => o.tableNo === 'A4')
  await mp.tapText('.nav-item', '桌台'); await sleep(1000)
  await mp.tapText('.tile', 'A4'); await sleep(900)
  let td = await mp.inside('TableDetail')
  await td.tap('.td-main-btn'); await sleep(2200)
  check('从面板点"结账"进结账页', (await at(mp, 'pages/pay/index')))
  await clear('结账页（进行中的单）：顶上的字不跟胶囊重叠', ['.pp-title', '.pp-sub'])
  await mp.shot(OUT + '96-改后-结账页-进行中.png')
  await tapDock(mp, '现金'); await sleep(900)
  await mp.tapText('.cf-actions .btn', '确认收款'); await sleep(2500)
  check('收现金结清', (await api.get('/bar/order/get', { id: a4.id })).settled === true)
  // 反结账：结账页面板里的"反结账"点两下
  say('结清以后面板里的按钮：', (await mp.texts('.pp-collect .pp-actions .btn')).join(' | '), '；面板开着：', ((await mp.classOf('.pp-collect')) || '').includes('is-open'))
  await mp.tapText('.pp-collect .pp-actions .btn', '反结账'); await sleep(500)
  await mp.tapText('.pp-collect .pp-actions .btn', '确认反结账'); await sleep(2200)
  const o = await api.get('/bar/order/get', { id: a4.id })
  check('结账页里点两下"反结账"：后端变成反结账中', o.reopened === true, `reopened ${o.reopened}`)
  await mp.go('/pages/home/index'); await sleep(600)
  await mp.wx('navigateTo', { url: '/pages/pay/index?orderId=' + a4.id }); await sleep(2200)
  say('反结账中的结账页顶上：', (await mp.texts('.pp-head')).join(' ').replace(/\s+/g, ' '))
  await clear('结账页（反结账中，多一个红标）：顶上的字不跟胶囊重叠', ['.pp-title', '.pp-head .tg', '.pp-sub'])
  await mp.shot(OUT + '97-改后-结账页-反结账中.png')
  // 结清并清台（点一下；2026-12-09 取消待出品以后都是一下）
  await tapDock(mp, '结清并清台'); await sleep(2500)
  check('点"结清并清台"：后端没有占桌的单了', (await api.open()).length === 0, String((await api.open()).length))
  say('结清并清台以后在：', (await mp.page()).path)
  // 今日订单
  await mp.go('/pages/home/index'); await sleep(600)
  await mp.wx('navigateTo', { url: '/pages/orders/index' }); await sleep(2200)
  say('今日订单顶上：', (await mp.texts('.od-head')).join(' ').replace(/\s+/g, ' '))
  await clear('今日订单页：顶上的字不跟胶囊重叠', ['.od-title', '.od-sub'])
  await mp.shot(OUT + '98-改后-今日订单.png')
  await mp.tap('.od-back'); await sleep(1200)
  // 交班
  await mp.wx('navigateTo', { url: '/pages/shift/index' }); await sleep(2200)
  await clear('交班页：顶上的字不跟胶囊重叠', ['.sf-title', '.sf-sub'])
  await mp.shot(OUT + '99-改后-交班页.png')
  await mp.tap('.sf-back'); await sleep(1200)
  // 沽清
  await mp.wx('navigateTo', { url: '/pages/soldout/index' }); await sleep(2200)
  const rows = await mp.taps()
  say('沽清页能点的：', rows.slice(0, 10).join(' | '))
  await clear('沽清页：顶上的字不跟胶囊重叠', ['.so-title', '.so-sub'])
  await mp.shot(OUT + '100-改后-沽清页.png')
  await mp.tap('.so-back'); await sleep(1200)
  check('回到首页', (await at(mp, 'pages/home/index')), (await mp.page()).path)
} catch (e) { check('走完这一段', false, e.message) }
end()
