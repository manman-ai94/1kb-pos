// 减法以后的桌台面板和导航（手机，2026-12-08 新加的一段；当天晚上新导航以后第一节改过：底下四格、头像没有了、导航后面垫了一层）；
// 空桌面板不再顶着半屏空白、加减号不贴着按钮；开了台没点单退回来的样子；酒多了中间自己滑、按钮还在屏幕里；
// 开台的人一轮都没点过才写"某某 开台"；进行中的单不写"还差"那一行。
import { start, check, say, sleep, OUT, shop, call, at } from './walk-lib.mjs'
import { barLogin } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const { mp, api, u, pw, end } = await start('减法：桌台面板、头像、导航')
const flat = (a) => a.map((t) => t.replace(/\s+/g, '')).join('|')
// 量一个元素在屏幕上的位置（组件里面的用 ">>>" 跨进去）
const rectOf = (selector) => mp.evalApp(function (sel) {
  return new Promise(function (res) {
    wx.createSelectorQuery().select(sel).boundingClientRect(function (r) { res(r ? { left: r.left, top: r.top, right: r.right, bottom: r.bottom, height: r.height } : null) }).exec()
  })
}, selector)
// 中间那一块（scroll-view）看得见多高、里面的内容多高：量它自己的框，再量里面每一轮的框（第一轮的上沿到最后一轮的下沿）。
// 直接问 scrollOffset 在自动化接口里会报"An object could not be cloned"，所以这么量
const scrollOf = (selector, inner) => mp.evalApp(function (sel, innerSel) {
  return new Promise(function (res) {
    var q = wx.createSelectorQuery()
    q.select(sel).boundingClientRect()
    q.selectAll(innerSel).boundingClientRect()
    q.exec(function (out) {
      var box = out[0], list = out[1] || []
      if (!box || !list.length) return res(null)
      res({ height: box.height, scrollHeight: list[list.length - 1].bottom - list[0].top, count: list.length })
    })
  })
}, selector, inner)
const r0 = (n) => Math.round(n)
try {
  check('店主登录后进首页', (await mp.loginWith(u, pw)) === 'pages/home/index')
  await sleep(1500)
  const winH = await mp.evalApp(function () { return wx.getSystemInfoSync().windowHeight })
  const cap = await mp.evalApp(function () { return wx.getMenuButtonBoundingClientRect() })

  // ---- 一、导航（2026-12-08 新导航：四格，头像没有了，"我的"从"更多"最上面的名片点进去；导航后面垫了一层） ----
  const nav = flat(await mp.texts('.nav-item'))
  check('（新导航）店主的导航四个：看板、桌台、订单、更多；标题右边没有头像了', nav === '看板|桌台|订单|更多' && (await mp.els('.band-avatar')).length === 0 && (await mp.els('.band-me')).length === 0, nav + '；头像 ' + (await mp.els('.band-avatar')).length + ' 个')
  const navR = await rectOf('.nav'), fadeR = await rectOf('.nav-fade'), floorR = await rectOf('.nav-floor'), topR = await rectOf('.top-fade')
  check('（新导航）导航后面垫了一层：从导航上沿往下整块盖住，再往上一截渐隐；顶上状态栏后面也垫了一层', !!navR && !!fadeR && !!floorR && !!topR && Math.abs(floorR.top - navR.top) <= 2 && floorR.bottom >= winH - 1 && fadeR.bottom >= floorR.top && fadeR.height >= 30 && topR.top === 0 && topR.bottom <= cap.top + 12, navR && fadeR && floorR && topR ? `屏幕高 ${winH}；导航 上${r0(navR.top)} 下${r0(navR.bottom)}；盖住的那一层 上${r0(floorR.top)} 下${r0(floorR.bottom)}；渐隐 上${r0(fadeR.top)} 下${r0(fadeR.bottom)}；顶上那一层 下${r0(topR.bottom)}（胶囊上沿 ${r0(cap.top)}）` : '量不到')
  await mp.tapText('.nav-item', '更多'); await sleep(1500)
  const mo = await mp.inside('MorePanel')
  await mo.tap('.mr-me'); await sleep(900)
  check('（新导航）点"更多"最上面的名片：进"我的"页，有修改密码、退出登录', (await at(mp, 'pages/mine/index')) && (await mp.texts('.mine-row')).join('').includes('修改密码') && (await mp.texts('.logout')).join('') === '退出登录', (await mp.page()).path + '；' + flat(await mp.texts('.mine-row')))
  await mp.shot(OUT + 'H2-01-我的.png')
  await mp.tap('.sub-back'); await sleep(1200)
  await at(mp, 'pages/home/index')
  await mp.tapText('.nav-item', '桌台'); await sleep(1000)
  check('点导航"桌台"："桌台"亮着', flat(await mp.texts('.nav-item.is-on')) === '桌台', flat(await mp.texts('.nav-item.is-on')))

  // ---- 二、空桌面板 ----
  const tables = await api.get('/bar/table/list')
  const busy = (await api.open()).map((o) => o.tableNo)
  const t = tables.find((x) => !busy.includes(x.no))
  if (!t) throw new Error('没有空桌了：' + busy.join('、'))
  say('用这张空桌：', t.no, '（占着的：', busy.join('、') || '没有', '）')
  await mp.tapText('.tile', t.no); await sleep(1000)
  let td = await mp.inside('TableDetail')
  let sh = await rectOf('.sheet.is-fit')
  const step = await rectOf('.sheet.is-fit >>> .stepper')
  let btn = await rectOf('.sheet.is-fit >>> .td-main-btn')
  say('屏幕高', winH, '；面板', sh && `上${r0(sh.top)} 高${r0(sh.height)}`, '；加减号', step && `下${r0(step.bottom)}`, '；按钮', btn && `上${r0(btn.top)} 下${r0(btn.bottom)}`)
  check('空桌面板：有多少内容就多高（不到半屏），按钮在面板底下', !!sh && !!btn && sh.height < winH * 0.5 && sh.bottom - btn.bottom < 80, sh && btn ? `面板高 ${r0(sh.height)}（屏幕 ${winH}）；按钮底到面板底 ${r0(sh.bottom - btn.bottom)}` : '量不到')
  check('空桌面板：加减号跟"开台点单"之间有空（原来紧贴着）', !!step && !!btn && btn.top - step.bottom >= 16, step && btn ? `隔 ${r0(btn.top - step.bottom)}` : '量不到')
  await mp.shot(OUT + 'H2-02-空桌面板.png')

  // ---- 三、开了台没点单，退回来 ----
  await td.tapText('.td-main-btn', '开台点单'); await sleep(2600)
  const order = (await api.open()).find((o) => o.tableNo === t.no)
  check('点"开台点单"：后端开了台，直接进点单页', !!order && (await at(mp, 'pages/order/index')), (await mp.page()).path)
  await mp.tap('.op-back'); await sleep(1600)
  td = await mp.inside('TableDetail')
  let state = flat(await td.texts('.td-state'))
  check('退回来：面板开着，写"已开台 · 刚刚 · 2 人 · 几点 · 谁开的"，下面"还没点单"，按钮是 撤台、点单', (await mp.els('.sheet.is-open')).length === 1 && /^已开台·.+·\d+人·\d{1,2}:\d{2}·.+$/.test(state) && state.endsWith(order.openedByName.replace(/\s+/g, '')) && flat(await td.texts('.td-empty')) === '还没点单' && flat(await td.texts('.td-actions .btn')) === '撤台|点单', state + '；' + flat(await td.texts('.td-empty')) + '；' + flat(await td.texts('.td-actions .btn')))
  sh = await rectOf('.sheet.is-fit'); btn = await rectOf('.sheet.is-fit >>> .td-actions')
  check('这时候的面板也是有多少内容就多高，按钮在面板底下', !!sh && !!btn && sh.height < winH * 0.55 && sh.bottom - btn.bottom < 80, sh && btn ? `面板高 ${r0(sh.height)}（屏幕 ${winH}）；按钮底到面板底 ${r0(sh.bottom - btn.bottom)}` : '量不到')
  await mp.shot(OUT + 'H2-03-开了台还没点单.png')

  // ---- 四、别人点了很多轮：酒多了中间自己滑；开台的人一轮都没点过，写"某某 开台" ----
  const S = await barLogin(shop.staffUser, shop.staffPass2 || shop.staffPass)
  for (let k = 0; k < 6; k++) {
    const r = await call('POST', '/bar/order/place', { ...S, body: { orderId: order.id, items: [{ productId: shop.ids.old, quantity: 1 }, { productId: shop.ids.nut, quantity: 1 }] } })
    if (r.code !== 0) throw new Error('店员下单失败：' + r.code + ' ' + r.msg)
  }
  say('店员（接口）在这张单上下了 6 轮，每轮 古典、坚果 各一份')
  await mp.tap('.mask.is-open'); await sleep(700)
  await mp.tapText('.tile', t.no); await sleep(1500)
  td = await mp.inside('TableDetail')
  state = flat(await td.texts('.td-state'))
  check('点了单以后：状态那一行不写开台的时间；开台的人一轮都没点过，后面接"某某 开台"', /^已开台·.+·\d+人·.+开台$/.test(state) && !/\d{1,2}:\d{2}/.test(state) && state.includes(order.openedByName.replace(/\s+/g, '')), state)
  check('进行中的单：面板上没有"还差"那一行（钱写在"结账"按钮上），按钮是 加单、结账 ¥636', (await td.has('.td-total')) === 0 && flat(await td.texts('.td-actions .btn')) === '加单|结账¥636', '还差那一行 ' + (await td.has('.td-total')) + ' 个；' + flat(await td.texts('.td-actions .btn')))
  sh = await rectOf('.sheet.is-fit'); btn = await rectOf('.sheet.is-fit >>> .td-actions')
  const sc = await scrollOf('.sheet.is-fit >>> .td-scroll', '.sheet.is-fit >>> .td-batch')
  say('酒多了：面板', sh && `上${r0(sh.top)} 下${r0(sh.bottom)} 高${r0(sh.height)}`, '；按钮', btn && `上${r0(btn.top)} 下${r0(btn.bottom)}`, '；中间那一块', sc && `看得见 ${r0(sc.height)}、内容 ${r0(sc.scrollHeight)}`)
  check('酒多了：面板不顶出屏幕（上面留着一截），按钮整个在屏幕里', !!sh && !!btn && sh.top >= winH * 0.1 && btn.bottom <= winH && btn.top > sh.top, sh && btn ? `面板上沿 ${r0(sh.top)}（屏幕 ${winH}）；按钮下沿 ${r0(btn.bottom)}` : '量不到')
  check('酒多了：中间那一块自己能滑（内容比看得见的高）', !!sc && sc.scrollHeight > sc.height + 20, sc ? `看得见 ${r0(sc.height)}、内容 ${r0(sc.scrollHeight)}` : '量不到')
  check('（取消待出品）6 轮都列着，没有"出品"按钮', (await td.els('.td-batch')).length === 6 && (await td.els('.td-made')).length === 0, (await td.els('.td-batch')).length + ' 轮，' + (await td.els('.td-made')).length + ' 个出品')
  await mp.shot(OUT + 'H2-04-酒多了.png')

  // ---- 五、开台的人自己也点了一轮：后面那半截不写了 ----
  // 结账页同一款酒合成一行：要账单真的长，这一轮点 8 款新建的酒（每款 10 元；临时店走完就删）
  const cats = await api.get('/bar/category/list')
  const extra = []
  for (let k = 1; k <= 8; k++) {
    const c = await api.post('/bar/product/create', { categoryId: cats[0].id, name: '长单酒 ' + k, price: 1000 })
    if (c.code !== 0) throw new Error('建酒款失败：' + c.code + ' ' + c.msg)
    extra.push({ productId: c.data, quantity: 1 })
  }
  const r7 = await api.post('/bar/order/place', { orderId: order.id, items: extra })
  say('店主（接口）也下了一轮（8 款各一份）：', r7.code, r7.msg || '')
  await mp.tap('.mask.is-open'); await sleep(700)
  await mp.tapText('.tile', t.no); await sleep(1500)
  td = await mp.inside('TableDetail')
  state = flat(await td.texts('.td-state'))
  check('开台的人自己点过一轮：状态那一行只写"已开台 · 多久 · 几人"', /^已开台·[^·]+·\d+人$/.test(state), state)

  // ---- 六、点"结账"进结账页，底下是应收和三个按钮 ----
  await td.tapText('.td-main-btn', '结账'); await sleep(2400)
  check('点"结账 ¥716"进结账页：底下写应收 716，摆着 现金、团购券、收款码', (await at(mp, 'pages/pay/index')) && flat(await mp.texts('.pp-dock-lab')) === '应收' && (await mp.texts('.pp-dock-num'))[0] === '716' && flat(await mp.texts('.pp-dock-btns .btn')) === '现金|团购券|收款码', (await mp.page()).path + '；' + flat(await mp.texts('.pp-dock-top')) + '；' + flat(await mp.texts('.pp-dock-btns .btn')))
  const head = await rectOf('.pp-title')
  check('结账页顶上的桌号不压着胶囊', !!head && (head.right <= cap.left || head.top >= cap.bottom), head ? `标题 右${r0(head.right)} 上${r0(head.top)}；胶囊 左${r0(cap.left)} 下${r0(cap.bottom)}` : '量不到')
  const dockR = await rectOf('.pp-dock')
  const lastCard = await rectOf('.pp-opts')
  say('结账页：账单', (await mp.els('.pp-line')).length, '行；底下那一块', dockR && `上${r0(dockR.top)} 下${r0(dockR.bottom)}`, '；"优惠、分开收、存酒"那张卡片', lastCard && `上${r0(lastCard.top)} 下${r0(lastCard.bottom)}`)
  check('账单长（10 行）：没滑的时候最后那张卡片在屏幕外面或被底下那一块压着，所以要能滑', !!dockR && !!lastCard && lastCard.bottom > dockR.top, dockR && lastCard ? `卡片下沿 ${r0(lastCard.bottom)}；底下那一块上沿 ${r0(dockR.top)}` : '量不到')
  await mp.shot(OUT + 'H2-05-酒多了的结账页.png')
  // 滑到最底：最后一张卡片要露在底下那一块上面，不被挡住
  await mp.evalApp(function () { return new Promise(function (res) { wx.pageScrollTo({ scrollTop: 99999, duration: 0, complete: function () { setTimeout(res, 500) } }) }) })
  const dock2 = await rectOf('.pp-dock'); const card2 = await rectOf('.pp-opts')
  check('账单很长时滑到最底：最后那张卡片整个在底下那一块上面（没被挡住）', !!dock2 && !!card2 && card2.bottom <= dock2.top + 1, dock2 && card2 ? `卡片下沿 ${r0(card2.bottom)}；底下那一块上沿 ${r0(dock2.top)}` : '量不到')
  await mp.shot(OUT + 'H2-06-结账页滑到底.png')
} catch (e) { check('走完这一段', false, e.message) }
end()
