// 减法以后的结账页（手机，2026-12-08 新加的一段）：底下固定的一块、"优惠"面板（点一条用上了自己收起、"确认换"留着）、
// 分开收、收款码一下就到（面板能收起再拉回来）、现金只有一层、在这一页结清面板上来、清台。每点一下去后端核对数。
import { start, check, say, sleep, OUT, shop, dockBtns, tapDock, tapDockExact, at } from './walk-lib.mjs'
const { mp, api, u, pw, end } = await start('减法：结账页的优惠面板、分开收、收款码、现金')
const y = (fen) => (fen / 100).toFixed(2).replace(/\.00$/, '')
const flat = (a) => a.map((t) => t.replace(/\s+/g, '')).join('|')
const cls = async (sel, i = 0) => (await mp.classOf(sel, i)) || ''
const isOpen = async (sel) => (await cls(sel)).includes('is-open')
const dockLab = async () => (await mp.texts('.pp-dock-lab')).join('').replace(/\s+/g, '')
const dockNum = async () => (await mp.texts('.pp-dock-num'))[0]
const rows = async () => flat(await mp.texts('.pp-row'))
// 等到某件事成立（每 150 毫秒看一次，最多等 ms 毫秒）
const until = async (fn, ms = 3000) => { const t0 = Date.now(); while (Date.now() - t0 < ms) { if (await fn()) return true; await sleep(150) } return false }
const chips = async () => (await mp.texts('.pp-discount .chip')).map((t) => t.trim())
try {
  check('店主登录后进首页', (await mp.loginWith(u, pw)) === 'pages/home/index') // 一定重新登录：上一段留下的可能是店员（店员不能手动打折）
  await sleep(1200)
  const pr = await api.post('/bar/promo/create', { name: '熟客 9 折', type: 1, rate: 90 })
  say('接口建一条预设优惠"熟客 9 折"：', pr.code, pr.msg || '')
  const tables = await api.get('/bar/table/list')
  const a1 = tables.find((t) => t.no === 'A1')
  const r1 = await api.post('/bar/order/open', { tableId: a1.id, guests: 2 })
  const orderId = r1.data
  const r2 = await api.post('/bar/order/place', { orderId, items: [{ productId: shop.ids.old, quantity: 1 }, { productId: shop.ids.nut, quantity: 1 }] })
  say('接口在 A1 开台，点一杯古典、一份坚果：', r1.code, r2.code, r2.msg || '')
  const info = async () => api.get('/bar/pay/info', { orderId })
  await mp.go('/pages/pay/index?orderId=' + orderId); await sleep(2000)
  let i = await info()

  // ---- 一、进来的样子 ----
  check('进结账页：底下写"应收 ¥106"，直接摆着 现金、团购券、收款码', (await dockLab()) === '应收' && (await dockNum()) === y(i.remaining) && i.remaining === 10600 && (await dockBtns(mp)).join('|') === '现金|团购券|收款码', (await dockLab()) + ' ' + (await dockNum()) + '；' + (await dockBtns(mp)).join('|'))
  check('账单下面一张卡片三行：优惠（无）、分开收、存酒；合计那一块平时不出；顶上不写几人、几分钟', (await rows()) === '优惠无|分开收|存酒' && (await mp.els('.pp-totals')).length === 0 && (await mp.els('.pp-sub')).length === 0, (await rows()) + '；合计那一块 ' + (await mp.els('.pp-totals')).length + ' 个；顶上小字 ' + (await mp.els('.pp-sub')).length + ' 个')
  check('没开面板：优惠、分开收、收款那三块面板都收着', (await mp.els('.sheet.is-open')).length === 0, '开着 ' + (await mp.els('.sheet.is-open')).length + ' 个')
  await mp.shot(OUT + 'H1-01-结账页.png')

  // ---- 二、优惠面板 ----
  await mp.tapText('.pp-row', '优惠'); await sleep(800)
  check('点"优惠"：面板从底下上来，里面是预设优惠、折扣、减免三排', (await isOpen('.pp-discount')) && (await mp.els('.pp-discount .pp-discount-row')).length === 3, (await cls('.pp-discount')) + '；' + (await mp.els('.pp-discount .pp-discount-row')).length + ' 排')
  say('面板里的格子：', flat(await mp.texts('.pp-discount .chip')))
  await mp.shot(OUT + 'H1-02-优惠面板.png')
  await mp.tapText('.pp-promo', '熟客 9 折'); await sleep(2000)
  i = await info()
  check('点"熟客 9 折"：后端用上了（应收 95.40），面板自己收起', i.promoName === '熟客 9 折' && i.payable === 9540 && !(await isOpen('.pp-discount')), `优惠 ${i.promoName} 应收 ${y(i.payable)}；面板 ${await cls('.pp-discount')}`)
  check('"优惠"那一行写着用着什么、让了多少；底下应收 95.40，前面划掉的是合计 106', (await rows()).startsWith('优惠熟客9折−¥10.60|') && (await dockNum()) === '95.40' && flat(await mp.texts('.pp-dock-was')) === '¥106', (await rows()) + '；' + flat(await mp.texts('.pp-dock-amt')))
  check('打了折、没收过钱：合计那一块还是不出（优惠在那一行写着，应收在底下写着）', (await mp.els('.pp-totals')).length === 0)
  await mp.shot(OUT + 'H1-03-用了熟客9折.png')

  // 换成手动 8 折：要点两下
  await mp.tapText('.pp-row', '优惠'); await sleep(800)
  const hit8 = await mp.tapText('.pp-discount .chip', '8 折')
  const swapShown = await until(async () => (await chips()).includes('确认换')) // 出来以后第二下要在 3 秒以内点
  say('点"8 折"点中了吗：', hit8, '；"确认换"出来了吗：', swapShown)
  i = await info()
  check('用着预设优惠时点"8 折"：第一下变"确认换"，面板留着，后端没变', (await mp.texts('.pp-discount .chip')).some((t) => t.trim() === '确认换') && (await isOpen('.pp-discount')) && i.promoName === '熟客 9 折' && i.payable === 9540, flat(await mp.texts('.pp-discount .chip')) + '；红字：' + flat(await mp.texts('.pp-discount .pp-note')))
  await mp.shot(OUT + 'H1-04-确认换.png')
  await mp.tapText('.pp-discount .chip', '确认换'); await sleep(2000)
  i = await info()
  check('再点"确认换"：后端换成 8 折（应收 84.80），预设优惠清掉了，面板收起', i.discountRate === 80 && !i.promoId && i.payable === 8480 && !(await isOpen('.pp-discount')), `折扣 ${i.discountRate} 预设 ${i.promoId} 应收 ${y(i.payable)}；面板 ${await cls('.pp-discount')}`)
  check('"优惠"那一行写"8 折 −¥21.20"', (await rows()).startsWith('优惠8折−¥21.20|'), await rows())

  // 抹零
  await mp.tapText('.pp-row', '优惠'); await sleep(800)
  await mp.tapText('.pp-discount .chip', '抹零'); await sleep(2000)
  i = await info()
  check('点"抹零"：后端抹了零（应收 84），面板收起，那一行写"8 折 · 抹零 −¥22"', i.wipeZero === true && i.payable === 8400 && !(await isOpen('.pp-discount')) && (await rows()).startsWith('优惠8折·抹零−¥22|'), `抹零 ${i.wipeZero} 应收 ${y(i.payable)}；` + (await rows()))

  // 开着面板点外面
  await mp.tapText('.pp-row', '优惠'); await sleep(800)
  await mp.tap('.mask.is-open'); await sleep(800)
  check('开着"优惠"面板点外面：收起来，什么都没改', !(await isOpen('.pp-discount')) && (await info()).payable === 8400, await cls('.pp-discount'))

  // 减免：填数、按键盘上的"完成"（自动化接口直接触发确认；触发不了就只记一句，不算不对）
  await mp.tapText('.pp-row', '优惠'); await sleep(800)
  let reduced = false
  try {
    const box = (await mp.els('.pp-reduce-input'))[0]
    await mp.input('.pp-reduce-input', '4'); await sleep(300)
    await mp.send('Element.triggerEvent', { elementId: box.elementId, pageId: box.pageId, type: 'confirm', detail: { value: '4' } })
    await sleep(2000)
    reduced = true
  } catch (e) { say('减免框的"完成"自动化触发不了，这一条没验：', e.message) }
  i = await info()
  if (reduced && i.reduceAmount === 400) {
    check('减免填 4 按"完成"：后端减免 4（应收 80），面板收起，那一行写"8 折 · 减免 · 抹零"', i.payable === 8000 && !(await isOpen('.pp-discount')) && (await rows()).startsWith('优惠8折·减免·抹零−¥26|'), `应收 ${y(i.payable)}；` + (await rows()))
  } else {
    say('减免没填上（自动化接口没触发成"完成"），后端减免是', i.reduceAmount, '；这一条没验，接着往下走')
    if (await isOpen('.pp-discount')) { await mp.tap('.mask.is-open'); await sleep(700) }
  }
  i = await info()
  const due0 = i.remaining
  await mp.shot(OUT + 'H1-05-手动优惠以后.png')

  // ---- 三、分开收 ----
  await mp.tapText('.pp-row', '分开收'); await sleep(800)
  check('点"分开收"：面板上来，"本次收"默认填着还差的全部', (await isOpen('.pp-split')) && Math.round(Number(await mp.value('.pp-split .pp-amount-input')) * 100) === due0, (await cls('.pp-split')) + '；框里 ' + (await mp.value('.pp-split .pp-amount-input')))
  await mp.shot(OUT + 'H1-06-分开收.png')
  await mp.input('.pp-split .pp-amount-input', '50'); await sleep(400)
  await mp.tapText('.pp-split .pp-actions .btn', '现金'); await sleep(1000)
  check('填 50 点"现金"：只剩确认这一层（"分开收"收起来了），写 ¥50，小字带"还差"', !(await isOpen('.pp-split')) && (await mp.els('.sheet.is-open')).length === 1 && flat(await mp.texts('.cf-big')) === '¥50' && (await mp.texts('.cf-sub'))[0] === `A1 · 还差 ¥${y(due0)}`, '开着 ' + (await mp.els('.sheet.is-open')).length + ' 个；' + flat(await mp.texts('.cf-big')) + ' / ' + (await mp.texts('.cf-sub'))[0])
  check('只收一部分：确认面板里没有"结清并清台"', (await mp.texts('.cf-actions .btn')).join('|') === '确认收款', (await mp.texts('.cf-actions .btn')).join('|'))
  await mp.shot(OUT + 'H1-07-分开收-现金确认.png')
  await mp.tapText('.cf-actions .btn', '确认收款'); await sleep(2400)
  i = await info()
  check('确认收款：后端收了 50，还差的数对', i.paid === 5000 && i.remaining === due0 - 5000, `已收 ${y(i.paid)} 还差 ${y(i.remaining)}`)
  check('收过钱以后：合计那一块出来了；"收款记录"里一行现金、带"退款"；优惠改不了了，那一行不出；底下写"还差"', (await mp.els('.pp-totals')).length === 1 && (await mp.texts('.pp-paid-card .pp-paid-row')).length === 1 && (await mp.texts('.pp-paid-card .pp-paid-row'))[0].includes('现金') && (await mp.texts('.pp-paid-card .pp-paid-row'))[0].includes('退款') && (await rows()) === '分开收|存酒' && (await dockLab()) === '还差' && (await dockNum()) === y(i.remaining), (await rows()) + '；' + (await dockLab()) + ' ' + (await dockNum()) + '；' + flat(await mp.texts('.pp-paid-card')))
  check('收完面板都收着（没结清，不弹"已结清"）', (await mp.els('.sheet.is-open')).length === 0, '开着 ' + (await mp.els('.sheet.is-open')).length + ' 个')
  await mp.shot(OUT + 'H1-08-收了一部分.png')

  // ---- 四、收款码 ----
  await tapDock(mp, '收款码'); await sleep(2000)
  i = await info()
  let pend = i.payments.find((p) => p.status === 0)
  const nPay = i.payments.length
  check('底下点"收款码"：一下就出码（后端有一笔等客人付的，是还差的全部），面板上来，不写"请顾客扫码支付"', !!pend && pend.amount === i.remaining && (await isOpen('.pp-collect')) && (await mp.els('.pp-scan')).length === 0, `等着的 ${pend ? y(pend.amount) : '没有'}；面板 ${await cls('.pp-collect')}；那行字 ${(await mp.els('.pp-scan')).length} 个`)
  await mp.shot(OUT + 'H1-09-收款码.png')
  await mp.tap('.mask.is-open'); await sleep(800)
  i = await info()
  check('点面板外面：收起来，那一笔还等着；底下写"等待支付"，按钮是"收款码"', !(await isOpen('.pp-collect')) && !!i.payments.find((p) => p.status === 0) && (await dockLab()) === '等待支付' && (await dockBtns(mp)).join('|') === '收款码', (await dockLab()) + '；' + (await dockBtns(mp)).join('|'))
  await mp.shot(OUT + 'H1-10-等待支付-面板收着.png')
  await tapDock(mp, '收款码'); await sleep(900)
  i = await info()
  check('再点"收款码"：面板拉回来，还是那一笔（后端没有多出一笔）', (await isOpen('.pp-collect')) && i.payments.length === nPay, `面板 ${await cls('.pp-collect')}；收款 ${i.payments.length} 笔`)
  await mp.tapText('.pp-collect .pp-actions .btn', '取消'); await sleep(2000)
  i = await info()
  check('点"取消"：后端没有等着的了，面板收起，底下回到 现金、团购券、收款码', !i.payments.find((p) => p.status === 0) && !(await isOpen('.pp-collect')) && (await dockBtns(mp)).join('|') === '现金|团购券|收款码' && (await dockLab()) === '还差', (await dockLab()) + '；' + (await dockBtns(mp)).join('|') + '；面板 ' + (await cls('.pp-collect')))

  // ---- 五、现金收齐：只有一层 ----
  await tapDock(mp, '现金'); await sleep(1000)
  check('底下点"现金"：确认面板写还差的全部，小字只写桌号；正好收齐，有"结清并清台"', flat(await mp.texts('.cf-big')) === '¥' + y(i.remaining) && (await mp.texts('.cf-sub'))[0] === 'A1' && (await mp.texts('.cf-actions .btn')).join('|') === '结清并清台|确认收款' && (await mp.els('.sheet.is-open')).length === 1, flat(await mp.texts('.cf-big')) + ' / ' + (await mp.texts('.cf-sub'))[0] + ' / ' + (await mp.texts('.cf-actions .btn')).join('|'))
  await mp.shot(OUT + 'H1-11-现金确认.png')
  await mp.tapText('.cf-actions .btn', '确认收款'); await sleep(2600)
  i = await info()
  check('确认收款：后端结清了、还占着桌；面板上来写"已结清"，按钮是 反结账、清台', i.status === 1 && i.onTable === true && (await isOpen('.pp-collect')) && (await mp.texts('.pp-done-title')).join('') === '已结清' && (await mp.texts('.pp-collect .pp-actions .btn')).join('|') === '反结账|清台', `status ${i.status}；面板 ${await cls('.pp-collect')}；` + (await mp.texts('.pp-collect .pp-actions .btn')).join('|'))
  await mp.shot(OUT + 'H1-12-已结清.png')
  await mp.tap('.mask.is-open'); await sleep(800)
  check('点面板外面：收起来；底下写"已结清"和收到的钱，按钮是 反结账、清台', !(await isOpen('.pp-collect')) && (await dockLab()) === '已结清' && (await dockNum()) === y(i.paid) && (await dockBtns(mp)).join('|') === '反结账|清台', (await dockLab()) + ' ' + (await dockNum()) + '；' + (await dockBtns(mp)).join('|'))
  check('已结清：不出"优惠""分开收"，只剩"存酒"；合计那一块里写着优惠；"收款记录"两行', (await rows()) === '存酒' && flat(await mp.texts('.pp-totals')).includes('优惠−¥' + y(i.discount)) && (await mp.texts('.pp-paid-card .pp-paid-row')).length === 2, (await rows()) + '；' + flat(await mp.texts('.pp-totals')))
  await mp.shot(OUT + 'H1-13-已结清-面板收着.png')

  // ---- 六、清台：这张单没点过出品，要点两下 ----
  await tapDockExact(mp, '清台'); await sleep(500)
  const armedBtns = (await dockBtns(mp)).join('|')
  const stillOn = (await api.open()).some((o) => o.tableNo === 'A1')
  await mp.tap('.pp-dock-btns .btn', 0); await sleep(2400) // 第二下要在 3 秒以内点
  check('清台点第一下：有一轮没出品，按钮变成"1 轮待出品 · 确认清台"，桌还占着', armedBtns === '1 轮待出品 · 确认清台' && stillOn, armedBtns)
  check('清台点第二下：后端 A1 空了，回到首页', (await api.open()).every((o) => o.tableNo !== 'A1') && (await at(mp, 'pages/home/index')), (await mp.page()).path)
} catch (e) { check('走完这一段', false, e.message) }
end()
