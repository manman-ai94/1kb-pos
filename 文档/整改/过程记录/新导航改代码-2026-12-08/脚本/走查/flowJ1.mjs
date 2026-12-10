// 新导航（手机，店主，2026-12-08 新加的一段）：底下"订单"那一格（标题、合计、不压胶囊、点一行进结账页再回来、再点一下刷新、翻前一天）；
// 切换底下的格子页面回到顶上、短的页划不动；很长的待出品清单（一张桌七轮：桌号只写一次、清单自己滑、点一轮出品清单不收）；
// 从"更多"点进存酒页、顶上不压胶囊。接在 flowH2 后面跑（那一段留下一张有七轮没出品的桌）。
import { start, check, say, sleep, OUT, shop, at, navOn, rectOf, capsule, clearOfCap, viaMore } from './walk-lib.mjs'
const { mp, api, u, pw, end } = await start('新导航（店主）：订单那一格、切换回到顶上、很长的待出品清单')
const flat = (a) => a.map((t) => t.replace(/\s+/g, '')).join('|')
const r0 = (n) => Math.round(n)
const scrollTo = (y) => mp.evalApp(function (top) { return new Promise(function (res) { wx.pageScrollTo({ scrollTop: top, duration: 0, complete: function () { setTimeout(res, 500) } }) }) }, y)
// 清单看得见多高、里面的内容多高（量清单自己的框，再量里面每一行的框）
const listOf = () => mp.evalApp(function () {
  return new Promise(function (res) {
    var q = wx.createSelectorQuery()
    q.select('.home >>> .pd-list').boundingClientRect()
    q.selectAll('.home >>> .pd-row').boundingClientRect()
    q.exec(function (out) {
      var box = out[0], list = out[1] || []
      if (!box || !list.length) return res(null)
      res({ top: box.top, bottom: box.bottom, height: box.height, inner: list[list.length - 1].bottom - list[0].top, count: list.length })
    })
  })
})
try {
  check('店主登录后进首页', (await mp.loginWith(u, pw)) === 'pages/home/index')
  await sleep(2000)
  const winH = await mp.evalApp(function () { return wx.getSystemInfoSync().windowHeight })

  // ---- 一、底下的"订单" ----
  await mp.tapText('.nav-item', '订单'); await sleep(1800)
  let op = await mp.inside('OrdersPanel')
  const small = (await mp.texts('.band-small')).join('').trim(), sum = (await mp.texts('.band-sum')).join('').trim()
  const rows0 = (await op.texts('.od-row')).length
  say('订单：标题', (await mp.texts('.band-title')).join(''), '｜小字', small, '｜合计', sum, '｜哪一天', (await op.texts('.od-day')).join(''), '｜几栏', flat(await op.texts('.seg-item')), '｜', rows0, '行')
  check('"订单"那一格：标题是"订单"，上面的小字只写店名（不带日期），标题右边写着今天几单、多少钱', (await navOn(mp)) === '订单' && (await mp.texts('.band-title')).join('') === '订单' && small === shop.name && /^\d+ 单 · −?¥[\d,.]+$/.test(sum), `小字「${small}」；合计「${sum}」`)
  check('店主看得到 订单、退单、赠送、退款 四栏，停在"订单"', flat(await op.texts('.seg-item')) === '订单|退单|赠送|退款' && flat(await op.texts('.seg-item.is-on')) === '订单', flat(await op.texts('.seg-item')) + '；停在 ' + flat(await op.texts('.seg-item.is-on')))
  await clearOfCap(mp, '"订单"那一格：标题、合计、上面的小字都不跟胶囊重叠', ['.band-title', '.band-sum', '.band-small'])
  await mp.shot(OUT + 'J1-01-订单.png')
  // 点一行进结账页，返回还在"订单"
  if (rows0 > 0) {
    await op.tap('.od-row', 0); await sleep(900)
    check('点一行：进那张单的结账页', (await at(mp, 'pages/pay/index')), (await mp.page()).path)
    await sleep(1200)
    await mp.tap('.pp-back'); await sleep(1300)
    check('从结账页返回：回到首页，还停在"订单"', (await at(mp, 'pages/home/index')) && (await navOn(mp)) === '订单', (await mp.page()).path + ' 亮着 ' + (await navOn(mp)))
  } else say('（今天还没有结清的单，点一行这一条没法验）')
  // 再点一下"订单"：重新取一遍。先用接口在一张空桌上开台、点一杯、收现金、清台，页面这时候还不知道
  const tables = await api.get('/bar/table/list')
  const busy = (await api.open()).map((o) => o.tableNo)
  const free = tables.find((x) => !busy.includes(x.no))
  if (free) {
    const oid = (await api.post('/bar/order/open', { tableId: free.id, guests: 1 })).data
    const p1 = await api.post('/bar/order/place', { orderId: oid, items: [{ productId: shop.ids.gt, quantity: 1 }] })
    const o1 = await api.get('/bar/order/get', { id: oid })
    for (const b of o1.batches) await api.post('/bar/order/batch-made', { id: b.id })
    const p2 = await api.post('/bar/pay/pay', { orderId: oid, method: 3, amount: 6800 })
    const p3 = await api.post('/bar/order/clear', { orderId: oid })
    say('接口在', free.no, '开台、点一杯金汤力、出品、收现金 68、清台：', p1.code, p2.code, p3.code)
    op = await mp.inside('OrdersPanel')
    const before = (await op.texts('.od-row')).length
    await mp.tapText('.nav-item', '订单'); await sleep(1800)
    op = await mp.inside('OrdersPanel')
    const after = (await op.texts('.od-row')).length
    check('已经在"订单"时再点一下底下的"订单"：重新取一遍，多出刚结清的那一张', before === rows0 && after === rows0 + 1 && (await op.texts('.od-row')).some((t) => t.includes(free.no)), `点之前 ${before} 行，点之后 ${after} 行；合计 ${(await mp.texts('.band-sum')).join('')}`)
  } else say('（没有空桌了，"再点一下刷新"这一条没法验：', busy.join('、'), '）')
  // 翻到前一天再翻回来
  const day0 = (await op.texts('.od-day')).join('')
  await op.tap('.od-day-btn', 0); await sleep(1500)
  const day1 = (await op.texts('.od-day')).join('')
  const sum1 = (await mp.texts('.band-sum')).join('')
  await mp.shot(OUT + 'J1-02-订单-前一天.png')
  await op.tap('.od-day-btn', 1); await sleep(1500)
  const day2 = (await op.texts('.od-day')).join('')
  check('点左箭头翻到前一天（这家店昨天没有单：标题右边的合计不写了），再点右箭头翻回今天', day1 !== day0 && day2 === day0 && sum1 === '' && (await mp.texts('.band-sum')).join('') !== '', `${day0} → ${day1}（合计「${sum1}」）→ ${day2}（合计「${(await mp.texts('.band-sum')).join('')}」）`)

  // ---- 二、切换底下的格子：页面回到顶上；短的页划不动 ----
  await mp.tapText('.nav-item', '看板'); await sleep(1500)
  const t0 = (await rectOf(mp, '.band-title')).top
  await scrollTo(200)
  const t1 = (await rectOf(mp, '.band-title')).top
  await mp.tapText('.nav-item', '更多'); await sleep(1300)
  const t2 = (await rectOf(mp, '.band-title')).top
  check('看板往下划了以后点底下的"更多"：页面回到顶上（标题回到原来的位置）', t1 < t0 - 50 && Math.abs(t2 - t0) <= 1, `标题上沿：没划 ${r0(t0)}，划了以后 ${r0(t1)}，切到"更多"以后 ${r0(t2)}`)
  await mp.tapText('.nav-item', '桌台'); await sleep(1300)
  const b0 = (await rectOf(mp, '.band-title')).top
  await scrollTo(120)
  const b1 = (await rectOf(mp, '.band-title')).top
  check('桌台这一页内容不到一屏：划不动（原来能划出一小截）', Math.abs(b1 - b0) <= 1, `标题上沿：划之前 ${r0(b0)}，划之后 ${r0(b1)}`)
  await scrollTo(0)

  // ---- 三、很长的待出品清单 ----
  const open = await api.open()
  const pendTables = open.filter((o) => o.pendingBatchCount > 0)
  const batches = await api.get('/bar/order/pending-batches')
  const big = pendTables.slice().sort((a, b) => b.pendingBatchCount - a.pendingBatchCount)[0]
  say('后端：有待出品的桌', pendTables.map((o) => `${o.tableNo}（${o.pendingBatchCount} 轮）`).join('、') || '没有', '；一共', batches.length, '轮')
  if (big && big.pendingBatchCount >= 5) {
    const stat = flat(await mp.texts('.stat-pending'))
    check('桌台页顶上"待出品"数的是桌（几张桌有没出品的），不是轮', stat.includes('待出品') && stat.replace('待出品', '').replace('|', '') === String(pendTables.length), stat + '（后端：' + pendTables.length + ' 张桌、' + batches.length + ' 轮）')
    await mp.tap('.stat-pending'); await sleep(1400)
    let ps = await mp.inside('PendingSheet')
    const nos = flat(await ps.texts('.pd-no'))
    const rowsN = (await ps.texts('.pd-row')).length
    check('点开清单：一轮一行，同一张桌的几轮排在一起、桌号只写一次', (await ps.has('.sheet.is-open')) === 1 && rowsN === batches.length && (await ps.texts('.pd-group')).length === pendTables.length && nos.split('|').filter((n) => n === big.tableNo).length === 1 && (await ps.texts('.wk-made')).length === batches.length, `${rowsN} 行、${(await ps.texts('.pd-group')).length} 张桌（${nos}）、${(await ps.texts('.wk-made')).length} 个"出品"`)
    const L = await listOf()
    say('清单：', L && `上${r0(L.top)} 下${r0(L.bottom)} 看得见 ${r0(L.height)}、内容 ${r0(L.inner)}、${L.count} 行`, '；屏幕高', winH)
    check('清单很长：面板不顶出屏幕（上面留着一截），中间自己能滑', !!L && L.top >= winH * 0.15 && L.bottom <= winH && L.inner > L.height + 20, L ? `清单上沿 ${r0(L.top)}、下沿 ${r0(L.bottom)}（屏幕 ${winH}）；看得见 ${r0(L.height)}、内容 ${r0(L.inner)}` : '量不到')
    await mp.shot(OUT + 'J1-03-待出品清单-七轮.png')
    await ps.tap('.wk-made', 0); await sleep(2000)
    const left = await api.get('/bar/order/pending-batches')
    ps = await mp.inside('PendingSheet')
    check('在清单里点第一轮的"出品"：后端少一轮；这张桌还有没出品的，清单不收、少一行，顶上的数不变', left.length === batches.length - 1 && (await ps.has('.sheet.is-open')) === 1 && (await ps.texts('.pd-row')).length === batches.length - 1 && flat(await mp.texts('.stat-pending')) === stat, `后端 ${batches.length} → ${left.length} 轮；清单 ${(await ps.texts('.pd-row')).length} 行，开着 ${await ps.has('.sheet.is-open')}；顶上 ${flat(await mp.texts('.stat-pending'))}`)
    await ps.tap('.mask'); await sleep(700)
    check('点清单外面：收起来了', (await ps.has('.sheet.is-open')) === 0, String(await ps.has('.sheet.is-open')))
    // 清单开着的时候切到别的格子再回来：清单是收着的
    await mp.tap('.stat-pending'); await sleep(1000)
    await mp.tapText('.nav-item', '订单'); await sleep(1000)
    await mp.tapText('.nav-item', '桌台'); await sleep(1200)
    ps = await mp.inside('PendingSheet')
    check('清单开着时切到"订单"再切回"桌台"：清单是收着的', (await ps.has('.sheet.is-open')) === 0, String(await ps.has('.sheet.is-open')))
  } else say('（没有一张桌攒着五轮以上没出品的，这一节没法验；这一段要接在 flowH2 后面跑）')

  // ---- 四、从"更多"点进存酒页 ----
  check('从"更多"点"存酒"那一行进存酒页', await viaMore(mp, 'wine', 'pages/wine/index'), (await mp.page()).path)
  await sleep(1500)
  await clearOfCap(mp, '存酒页：顶上的字不跟胶囊重叠', ['.sub-title', '.sub-back'])
  check('存酒页底下没有导航（是点进去的一页）', (await mp.els('.nav-item')).length === 0, String((await mp.els('.nav-item')).length))
  await mp.shot(OUT + 'J1-04-存酒页.png')
  await mp.tap('.sub-back'); await sleep(1300)
  check('从存酒页返回：回到首页，还停在"更多"', (await at(mp, 'pages/home/index')) && (await navOn(mp)) === '更多', (await mp.page()).path + ' 亮着 ' + (await navOn(mp)))
} catch (e) { check('走完这一段', false, e.message) }
end()
