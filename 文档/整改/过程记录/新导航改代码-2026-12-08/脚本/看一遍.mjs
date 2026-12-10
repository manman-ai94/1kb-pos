// 新导航改完以后先看一遍：用接口在临时测试店里造几张单，再在模拟器里把新加的每一屏打开、截图（只看样子，不算走查）。
// 用法：先在 走查/ 里跑 node shop-setup.mjs，再 node 看一遍.mjs [owner|staff|data]
import { start, say, sleep, shop, call, ok, at } from './走查/walk-lib.mjs'
import { barLogin } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const SHOT = '/Users/man/酒吧收银系统/文档/整改/过程记录/新导航改代码-2026-12-08/截图/看一遍/'
const what = process.argv[2] || 'all'
const CASH = 3

const O = await barLogin(shop.username, shop.password)
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

async function data() {
  const tables = ok(await get(O, '/bar/table/list'), '桌台')
  const T = (no) => tables.find((t) => t.no === no).id
  const had = ok(await get(O, '/bar/order/open-list'), '占桌的单')
  if (had.length) { say('已经造过数了，跳过'); return }
  const open = async (no, guests, items) => {
    const id = ok(await post(O, '/bar/order/open', { tableId: T(no), guests }), '开台 ' + no)
    if (items) ok(await post(O, '/bar/order/place', { orderId: id, items }), '点单 ' + no)
    return id
  }
  const S = await barLogin(shop.staffUser, shop.staffPass2 || shop.staffPass)
  // A1：一轮没出品
  await open('A1', 2, [{ productId: shop.ids.gt, quantity: 1 }, { productId: shop.ids.old, quantity: 1 }])
  // A2：整瓶，出了品，现金收齐（结清没清台）
  const a2 = await open('A2', 4, [{ productId: shop.ids.mac, quantity: 1 }])
  let d = ok(await get(O, '/bar/order/get', { id: a2 }), '取单')
  ok(await post(O, '/bar/order/batch-made', { id: d.batches[0].id }), '出品')
  ok(await post(O, '/bar/pay/pay', { orderId: a2, method: CASH, amount: 128000 }), '收现金')
  // A3：两轮都没出品（店员阿杰点的）
  const a3 = ok(await post(S, '/bar/order/open', { tableId: T('A3'), guests: 3 }), '开台 A3')
  ok(await post(S, '/bar/order/place', { orderId: a3, items: [{ productId: shop.ids.gt, quantity: 2 }] }), '点单')
  ok(await post(S, '/bar/order/place', { orderId: a3, items: [{ productId: shop.ids.nut, quantity: 1 }] }), '加单')
  // A4：阿杰点两杯古典一份坚果，出品，送一杯古典、出品后退一份坚果，现金收齐，清台
  const a4 = ok(await post(S, '/bar/order/open', { tableId: T('A4'), guests: 2 }), '开台 A4')
  ok(await post(S, '/bar/order/place', { orderId: a4, items: [{ productId: shop.ids.old, quantity: 2 }, { productId: shop.ids.nut, quantity: 1 }] }), '点单')
  d = ok(await get(O, '/bar/order/get', { id: a4 }), '取单')
  ok(await post(S, '/bar/order/batch-made', { id: d.batches[0].id }), '出品')
  const it = (name) => d.batches[0].items.find((i) => i.productName === name).id
  ok(await post(S, '/bar/order/gift-item', { itemId: it('古典'), quantity: 1, reason: '老客' }), '赠送')
  ok(await post(S, '/bar/order/void-item', { itemId: it('盐烤坚果'), quantity: 1, reason: '上错了' }), '退单')
  const info = ok(await get(O, '/bar/pay/info', { orderId: a4 }), '账')
  ok(await post(O, '/bar/pay/pay', { orderId: a4, method: CASH, amount: info.unpaid ?? info.payable }), '收现金')
  ok(await post(O, '/bar/order/clear', { orderId: a4 }), '清台')
  // 存一瓶酒、记一笔开销
  ok(await post(O, '/bar/wine/store', { customerName: '王先生', customerPhone: '13800006621', productName: '麦卡伦 12 年', remain: 50, count: 1, days: 30 }), '存酒')
  ok(await post(O, '/bar/wine/store', { customerName: '赵女士', customerPhone: '13900007788', productName: '山崎 12 年', remain: 100, count: 2, days: 3 }), '存酒')
  ok(await post(O, '/bar/ledger/expense-add', { amount: 8600, category: 2, note: '冰块' }), '记一笔')
  say('造好了：A1 一轮待出品，A2 已结清没清台，A3 两轮待出品，A4 结清并清了台（送一杯、出品后退一份），存酒 3 瓶，支出一笔')
}

const { mp, end } = await start('看一遍（' + what + '）')
const shot = async (name) => { await sleep(500); await mp.shot(SHOT + name + '.png'); say('拍了 ' + name) }
const scroll = async (y) => { await mp.wx('pageScrollTo', { scrollTop: y, duration: 0 }); await sleep(500) }
const nav = async (name) => { await mp.tapText('.nav-item', name); await sleep(1500) }
const backTo = async (sel) => { await mp.tap(sel); await sleep(900); return at(mp, 'pages/home/index') }
try {
  if (what === 'all' || what === 'data') await data()
  if (what === 'all' || what === 'owner') {
    say('登录后到了：', await mp.loginWith(shop.username, shop.password))
    await sleep(2500)
    say('导航：', (await mp.texts('.nav-item')).join(' | '), '｜亮着：', (await mp.texts('.nav-item.is-on')).join(''), '｜标题：', (await mp.texts('.band-title')).join(''))
    await shot('B1-看板-第一屏')
    let wb = await mp.inside('WorkBoss')
    say('看板能点的：', (await wb.taps()).join(' | '))
    await scroll(420); await shot('B2-看板-往下')
    await scroll(1200); await shot('B3-看板-划到底')
    // 小结
    if (await wb.has('components\\/DigestCard')) {
      const dg = await wb.inside('DigestCard')
      if (await dg.has('.dg-fold')) { await dg.tap('.dg-fold'); await sleep(900); await shot('B4-看板-点开小结'); await dg.tap('.mask'); await sleep(600) } else say('（今天没有小结那一张）')
    }
    // 赠送 退单 退款
    await wb.tap('.kb-row-loss'); await sleep(900); await shot('B5-看板-点开赠送退单退款')
    await wb.tap('.wb-loss-cell', 1); await sleep(1500)
    say('点退单那一格以后：亮着', (await mp.texts('.nav-item.is-on')).join(''), '｜标题', (await mp.texts('.band-title')).join(''), '｜合计', (await mp.texts('.band-sum')).join(''))
    await shot('B6-订单-停在退单')
    await nav('看板')
    wb = await mp.inside('WorkBoss')
    await scroll(1200)
    if (await wb.has('.kb-row-methods.tap')) { await wb.tap('.kb-row-methods'); await sleep(900); await shot('B7-看板-点开收款方式'); await wb.tap('.mask', 1); await sleep(600) }
    await scroll(0)
    // 记账那一行
    if (await wb.has('.kb-ledger')) { await wb.tap('.kb-ledger'); await sleep(1500); say('点记账那一行到了：', (await mp.page()).path); await shot('B8-记账页'); await backTo('.sub-back') }
    // 待办里的待出品
    wb = await mp.inside('WorkBoss')
    const todos = await wb.texts('.wk-todo')
    say('待办：', todos.join(' / '))
    const pi = todos.findIndex((t) => t.includes('待出品'))
    if (pi >= 0) { await wb.tap('.wk-todo', pi); await sleep(1500); say('点待出品以后：亮着', (await mp.texts('.nav-item.is-on')).join('')); await shot('B9-桌台-待出品清单') ; const ps = await mp.inside('PendingSheet'); say('清单：', (await ps.texts('.pd-group')).join(' / ')); await ps.tap('.mask'); await sleep(600) }
    await shot('B10-桌台')
    await nav('订单'); await shot('B11-订单')
    say('订单：标题', (await mp.texts('.band-title')).join(''), '｜小字', (await mp.texts('.band-small')).join(''), '｜合计', (await mp.texts('.band-sum')).join(''))
    await nav('更多'); await sleep(800); await shot('B12-更多')
    let mo = await mp.inside('MorePanel')
    say('更多：', (await mo.texts('.mr-glab')).join(' | '), '｜', (await mo.texts('.mr-row')).join(' / '))
    await scroll(600); await shot('B13-更多-划到底'); await scroll(0)
    await mo.tap('.mr-me'); await sleep(1500); say('点名片到了：', (await mp.page()).path); await shot('B14-我的'); await backTo('.sub-back')
    for (const [key, name] of [['wine', 'B15-存酒页'], ['perf', 'B16-业绩页'], ['ledger', 'B17-记账页']]) {
      mo = await mp.inside('MorePanel')
      await mo.tap('.mr-row-' + key); await sleep(1800); say('点 ' + key + ' 到了：', (await mp.page()).path); await shot(name); await backTo('.sub-back'); await sleep(600)
    }
    mo = await mp.inside('MorePanel')
    await mo.tap('.mr-row-expense'); await sleep(900); await shot('B18-更多-记一笔')
  }
  if (what === 'all' || what === 'staff') {
    say('店员登录后到了：', await mp.loginWith(shop.staffUser, shop.staffPass2 || shop.staffPass))
    await sleep(2500)
    say('导航：', (await mp.texts('.nav-item')).join(' | '), '｜亮着：', (await mp.texts('.nav-item.is-on')).join(''), '｜标题：', (await mp.texts('.band-title')).join(''))
    await shot('S1-店员-桌台')
    await mp.tap('.stat-pending'); await sleep(1200); await shot('S2-店员-待出品清单')
    const ps = await mp.inside('PendingSheet'); await ps.tap('.mask'); await sleep(600)
    await nav('订单'); await shot('S3-店员-订单')
    await nav('更多'); await sleep(800); await shot('S4-店员-更多')
    const mo = await mp.inside('MorePanel')
    say('更多：', (await mo.texts('.mr-stat')).join(''), '｜', (await mo.texts('.mr-row')).join(' / '))
    if (await mo.has('.mr-stat')) { await mo.tap('.mr-stat'); await sleep(1500); say('点本班业绩到了：', (await mp.page()).path); await shot('S5-店员-我的业绩'); await backTo('.sub-back') }
  }
} catch (e) { say('没走完：' + e.message) }
end()
