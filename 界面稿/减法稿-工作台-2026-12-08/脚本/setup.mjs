// 给"老板工作台"减法稿建一家临时测试店（本机），造七晚加今晚的营业记录，拍完"改前"用 del.mjs 删掉。
// 店照演示店的酒单、桌台、优惠、团购来建（跟上一份减法稿同一家"二楼小酒馆"）。演示店（二楼酒馆、夜航船）不动。
// 单、收款、退单、赠送、退款、开销都是走接口真做出来的；只有时间是做完以后在这家临时店的库里往前挪的
// （不挪的话，八晚的单全挤在同一个钟头里，走势只有一根柱子，也没有"较上周""昨日小结"）。
// 账号密码写进 scratchpad 里的 shop.json（不进项目、不打印）。
// 用法：node setup.mjs <放 shop.json 的文件夹>      要在早上 6 点前跑完、拍完（过了 6 点今晚这一班算"未交班"）
import { writeFileSync, chmodSync } from 'node:fs'
import { randomBytes } from 'node:crypto'
import { call, login, loadEnv, packageIdByName, SHOP_PACKAGE, setModules, addPosition, barLogin, pwd, sql, payGroupon } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'

const OUT = process.argv[2]
if (!OUT) throw new Error('要给一个放 shop.json 的文件夹')
const must = (r, what) => { if (r.code !== 0) throw new Error(what + '失败：' + r.code + ' ' + r.msg); return r.data }
const post = async (who, path, body, what) => must(await call('POST', path, { ...who, body }), what || path)
const get = async (who, path, query, what) => must(await call('GET', path, { ...who, query }), what || path)
const NAME = '二楼小酒馆'
const pad = (n) => String(n).padStart(2, '0')
const ymd = (d) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
const stamp = (d) => `${ymd(d)} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`

const now0 = new Date()
if (now0.getHours() >= 6 && now0.getHours() < 20) throw new Error('这个脚本要在晚上 8 点到早上 6 点之间跑：今晚的营业日才对得上')
// 今晚的营业日：现在往前推 6 小时的日期
const bizDay = new Date(now0.getTime() - 6 * 3600 * 1000)
const TODAY = ymd(bizDay)
const dayOf = (offset) => ymd(new Date(bizDay.getFullYear(), bizDay.getMonth(), bizDay.getDate() + offset))

// ---------- 一、建店 ----------
const env = loadEnv()
const t = must(await call('GET', '/system/tenant/get-id-by-name', { query: { name: env.BARPOS_ADMIN_TENANT } }), '找平台')
const root = { tenantId: t, token: await login(t, env.BARPOS_ADMIN_USER, env.BARPOS_ADMIN_PASSWORD) }
const exist = await call('GET', '/system/tenant/get-id-by-name', { query: { name: NAME } })
if (exist.code === 0 && exist.data) throw new Error(`已经有一家叫"${NAME}"的店了（编号 ${exist.data}），先跑 del.mjs`)
const packageId = packageIdByName(must(await call('GET', '/system/tenant-package/simple-list', root), '取套餐'), SHOP_PACKAGE)
const username = 'jf' + randomBytes(5).toString('hex')
const password = randomBytes(9).toString('base64url')
const tenantId = must(await call('POST', '/system/tenant/create', {
  ...root,
  body: { name: NAME, contactName: '陈老板', status: 0, packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 10, username, password }
}), '建店')
const A = { tenantId, name: NAME, username, password, token: await login(tenantId, username, password) }
const T = Number(tenantId)
const file = OUT.replace(/\/$/, '') + '/shop.json'
const save = (more = {}) => { writeFileSync(file, JSON.stringify({ tenantId, name: NAME, username, password, ...more })); chmodSync(file, 0o600) }
save() // 先记下来：后面哪一步出错，del.mjs 也删得掉
await setModules(root, A, ['wine', 'perf', 'output', 'ledger', 'promo', 'digest'])

// ---------- 二、酒单、桌台、优惠、团购（照上一份减法稿的 setup.mjs） ----------
const cat = {}
for (const [i, name] of ['招牌', '经典', '威士忌', '精酿', '葡萄酒', '无酒精', '小食'].entries()) cat[name] = await post(A, '/bar/category/create', { name, sort: i + 1 }, '建分类')
const ice = { name: '冰量', options: [{ name: '正常冰' }, { name: '少冰' }, { name: '去冰' }] }
const gin = { name: '基酒', options: [{ name: '哥顿', priceDelta: 0 }, { name: '添加利', priceDelta: 1000 }, { name: '亨利爵士', priceDelta: 2000 }] }
const whisky = { name: '基酒', options: [{ name: '占边', priceDelta: 0 }, { name: '美格', priceDelta: 1000 }, { name: '活福珍藏', priceDelta: 2000 }] }
const hi = { name: '基酒', options: [{ name: '角瓶', priceDelta: 0 }, { name: '白州', priceDelta: 3000 }] }
const p = (c, name, enName, pic, price, flavor, tone, s, w, f, specs, extra = {}) => ({ categoryId: cat[c], name, enName, picUrl: `/demo/${pic}.jpg`, price, flavor, tone, strength: s, sweetness: w, freshness: f, specs, ...extra })
const products = [
  p('招牌', '金汤力', 'GIN & TONIC', 'gt', 6800, '清爽 · 微苦', 1, 2, 2, 5, [ice, gin]),
  p('招牌', '尼格罗尼', 'NEGRONI', 'negroni', 7800, '苦甜 · 草本', 3, 4, 3, 2, [ice]),
  p('招牌', '古典', 'OLD FASHIONED', 'oldfashioned', 7800, '浓烈 · 橙香', 2, 5, 2, 1, [ice, whisky]),
  p('招牌', '三叶草俱乐部', 'CLOVER CLUB', 'clover', 7200, '果香 · 绵密', 5, 3, 3, 3, [], { isNew: true }),
  p('经典', '莫吉托', 'MOJITO', 'mojito', 6200, '清爽 · 薄荷', 1, 2, 3, 5, [ice]),
  p('经典', '威士忌嗨棒', 'HIGHBALL', 'highball', 5800, '清爽 · 气泡', 4, 2, 1, 5, [hi]),
  p('经典', '威士忌酸', 'WHISKEY SOUR', 'sour', 6800, '酸甜 · 顺口', 2, 3, 3, 3, [ice]),
  p('经典', '浓缩马天尼', 'ESPRESSO MARTINI', 'espresso', 7200, '咖啡 · 微甜', 5, 3, 3, 2, []),
  { categoryId: cat['小食'], name: '盐烤坚果', price: 2200, specs: [] },
  { categoryId: cat['威士忌'], name: '麦卡伦 12 年', price: 128000, flavor: '整瓶 · 700ml', specs: [] },
  { categoryId: cat['威士忌'], name: '山崎 12 年', price: 268000, flavor: '整瓶 · 700ml', specs: [] }
]
const ids = {}
for (const [i, body] of products.entries()) ids[body.name] = await post(A, '/bar/product/create', { ...body, sort: i + 1 }, `建商品 ${body.name}`)
const tableId = {}
for (const [i, [name, prefix, count, seats]] of [['大厅', 'A', 6, 4], ['吧台', 'B', 6, 1], ['露台', 'C', 4, 4]].entries()) {
  const areaId = await post(A, '/bar/area/create', { name, sort: i + 1 }, '建区域')
  await post(A, '/bar/table/batch-create', { areaId, prefix, start: 1, count, seats }, '建桌台')
}
for (const tb of await get(A, '/bar/table/list', {}, '取桌台')) tableId[tb.no] = tb.id
const groupon = {}
for (const body of [
  { platform: 1, type: 1, name: '双人特调', price: 9900, sort: 1, contents: ['金汤力', '莫吉托', '盐烤坚果'].map((n) => ({ qty: 1, productIds: [ids[n]] })) },
  { platform: 2, type: 1, name: '微醺两杯', price: 10800, sort: 2, contents: [{ qty: 2, productIds: [ids['金汤力'], ids['尼格罗尼'], ids['古典'], ids['三叶草俱乐部']] }] },
  { platform: 1, type: 2, name: '58 代 100', price: 5800, face: 10000, sort: 3 }
]) groupon[body.name] = await post(A, '/bar/groupon/create', body, `建团购项目 ${body.name}`)

// ---------- 三、三个员工：合伙人（十样权限全开，何吉在体验版里用的就是这种）、调酒师、服务员 ----------
const mkStaff = async (nickname, positionName, perms) => {
  const have = (await get(A, '/bar/staff/position-list', {}, '取岗位')).find((x) => x.name === positionName)
  // 新店可能自带同名的岗位：有就照这里要的权限改一遍，没有才建
  if (have) await post(A, '/bar/staff/position-update', { ...have, ...perms }, `改岗位 ${positionName}`)
  const positionId = have ? have.id : await addPosition(A, positionName, perms)
  const u = 'jf' + randomBytes(5).toString('hex')
  const first = randomBytes(9).toString('base64url')
  const pass = randomBytes(9).toString('base64url')
  await post(A, '/bar/staff/create', { nickname, username: u, password: first, mobile: '', positionId }, `加员工 ${nickname}`)
  must(await pwd(await barLogin(u, first), first, pass), `${nickname} 改密码`)
  return { username: u, password: pass, ...(await barLogin(u, pass)) }
}
const zhou = await mkStaff('小周', '合伙人', { canVoid: true, canGift: true, canRefund: true, canShift: true, canSeeSales: true, canSeeBooks: true, canPromo: true, canAdmin: true, giftLimited: false, discountFloor: 10 })
const lin = await mkStaff('小林', '调酒师', { canVoid: true, canGift: true, discountFloor: 90 })
const jie = await mkStaff('阿杰', '服务员', {})
const who = { zhou, lin, jie }
save({ partner: { username: zhou.username, password: zhou.password }, waiter: { username: jie.username, password: jie.password }, ids })

// 预设优惠要在岗位建好以后再建：新建的优惠默认勾上当时所有的岗位，先建的话合伙人、调酒师都用不了
const promo = {}
for (const body of [
  { name: '欢乐时光', type: 1, rate: 80, categoryIds: [cat['招牌']], startTime: '19:00', endTime: '21:00' },
  { name: '金汤力特价', type: 1, rate: 85, productIds: [ids['金汤力']] },
  { name: '熟客 9 折', type: 1, rate: 90 },
  { name: '满 300 减 30', type: 2, threshold: 30000, reduce: 3000 },
  { name: '生日赠饮', type: 3, giftProductId: ids['金汤力'] }
]) promo[body.name] = await post(A, '/bar/promo/create', body, `建优惠 ${body.name}`)

// ---------- 四、存酒（两瓶 7 天内到期）、这个月的固定开销 ----------
await post(A, '/bar/wine/setting-save', { defaultDays: 90 }, '设默认存放天数')
for (const [productName, customerName, tail, remain, locker, days] of [
  ['麦卡伦 12 年', '王先生', '6621', 60, 'A-1', 5], ['山崎 12 年', '李女士', '0387', 30, 'A-2', 3],
  ['麦卡伦 12 年', '赵先生', '1150', 80, 'B-1', 90], ['山崎 12 年', '陈先生', '7742', 50, 'B-2', 60]
]) await post(zhou, '/bar/wine/store', { productName, customerName, customerPhone: '1380000' + tail, remain, count: 1, locker, days }, '存一瓶酒')
await post(A, '/bar/ledger/fixed-save', { month: TODAY.slice(0, 7), rent: 1500000, salary: 2100000, utility: 180000, other: 0 }, '填固定开销')

// ---------- 五、一张单从开台走到结清 ----------
const TABLES = ['A1', 'A2', 'A3', 'A4', 'A5', 'A6', 'B1', 'B2', 'B3', 'B4', 'B5', 'B6', 'C1', 'C2', 'C3', 'C4']
const METHOD = { wx: 1, ali: 2, cash: 3 }
async function runOrder(o) {
  const w = who[o.who]
  const orderId = await post(w, '/bar/order/open', { tableId: tableId[o.table], guests: o.guests || 2 }, `开台 ${o.table}`)
  await post(w, '/bar/order/place', { orderId, items: o.items.map(([name, quantity]) => ({ productId: ids[name], quantity })) }, '点单')
  let detail = await get(w, '/bar/order/get', { id: orderId }, '取订单')
  const itemOf = (name) => detail.batches.flatMap((b) => b.items).find((i) => i.productName === name)
  // 出品前退（点错了）
  if (o.voidBefore) await post(who[o.voidBefore.by], '/bar/order/void-item', { itemId: itemOf(o.voidBefore.name).id, quantity: o.voidBefore.qty, reason: o.voidBefore.reason }, '出品前退')
  if (o.open === 'pending') return { orderId } // 留着：没出品、没结
  for (const b of detail.batches) await post(lin, '/bar/order/batch-made', { id: b.id }, '出品')
  if (o.voidAfter) await post(who[o.voidAfter.by], '/bar/order/void-item', { itemId: itemOf(o.voidAfter.name).id, quantity: o.voidAfter.qty, reason: o.voidAfter.reason }, '出品后退')
  if (o.gift) await post(who[o.gift.by], '/bar/order/gift-item', { itemId: itemOf(o.gift.name).id, quantity: o.gift.qty, reason: o.gift.reason }, '赠送')
  if (o.open === 'unpaid') return { orderId } // 留着：出了品、没结
  if (o.promo) await post(zhou, '/bar/promo/apply', { orderId, promoId: promo[o.promo] }, `用优惠 ${o.promo}`)
  if (o.voucher) must(await payGroupon(zhou, { orderId, type: 2, grouponId: groupon[o.voucher], count: 1 }), `收代金券 ${o.voucher}`)
  const info = await get(w, '/bar/pay/info', { orderId }, '取应收')
  let payId = null
  if (info.remaining > 0) {
    payId = await post(w, '/bar/pay/pay', { orderId, method: o.method === 'cash' ? 3 : 1, amount: info.remaining, clearTable: true }, '收款')
    if (o.method !== 'cash') await post(w, '/bar/pay/fake-confirm', { id: payId, method: METHOD[o.method] }, '客人扫码付了')
  }
  // 结清了还占着桌的（扫码到账不一定顺手清台）：清掉，这张桌下一张单才开得了。已经清过的会报错，不管它
  await call('POST', '/bar/order/clear', { ...w, body: { orderId } })
  if (o.refund) await post(zhou, '/bar/pay/refund', { paymentId: payId, amount: o.refund.amount, reason: o.refund.reason }, '退款')
  return { orderId, cash: o.method === 'cash' ? info.remaining : 0 }
}
// 一晚做完，还占着桌的已结清的单清掉
const clearSettled = async () => {
  for (const o of (await get(A, '/bar/order/open-list', {}, '取桌台上的单')).filter((x) => x.settled)) await post(zhou, '/bar/order/clear', { orderId: o.id }, `清台 ${o.tableNo}`)
}
const shiftId = async () => (await get(zhou, '/bar/shift/current', {}, '取当前的班')).id
const inIds = (list) => (list.length ? list.map(Number).join(',') : '0')

// ---------- 六、前七晚：每晚开班、做十来张单、交班，再把这一班整个挪到那一天的晚上 ----------
const POOL = [
  ['jie', [['金汤力', 2]], 'wx'], ['lin', [['威士忌嗨棒', 2]], 'wx'], ['zhou', [['尼格罗尼', 2], ['盐烤坚果', 1]], 'ali'], ['jie', [['莫吉托', 3]], 'wx'],
  ['lin', [['古典', 1]], 'cash'], ['zhou', [['三叶草俱乐部', 2]], 'wx'], ['lin', [['浓缩马天尼', 2]], 'wx'], ['jie', [['金汤力', 2], ['威士忌酸', 2]], 'wx'],
  ['lin', [['古典', 2]], 'ali'], ['jie', [['莫吉托', 2], ['三叶草俱乐部', 2]], 'wx'], ['lin', [['尼格罗尼', 1]], 'cash'], ['zhou', [['威士忌嗨棒', 4]], 'wx'],
  ['jie', [['金汤力', 3]], 'wx'], ['lin', [['浓缩马天尼', 1], ['盐烤坚果', 1]], 'wx'], ['zhou', [['麦卡伦 12 年', 1]], 'wx'], ['jie', [['威士忌酸', 2]], 'ali']
]
const ALL = POOL.map((_, i) => i)
// 往前第几天、做哪几张、那一天补记的开销（类别：1 进货 2 冰块水果 3 维修）
const NIGHTS = [
  [-7, [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12], []],
  [-6, [0, 2, 3, 5, 6, 8, 9, 11, 13], []],
  [-5, [1, 2, 3, 4, 6, 7, 9, 10, 12, 15], [[240000, 1, '酒水进货']]],
  [-4, [0, 1, 3, 5, 7, 8, 9, 11, 12, 13, 15], []],
  [-3, [...ALL, 7, 9, 11], [[320000, 1, '酒水进货'], [12000, 2, '冰块、柠檬']]],
  [-2, [...ALL, 0, 3, 6, 7, 9, 12], [[30000, 3, '修制冰机']]],
  [-1, [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 11, 12, 15], [[6000, 2, '冰块']]]
]
for (const [offset, picks, spends] of NIGHTS) {
  const date = dayOf(offset)
  await post(zhou, '/bar/shift/open', { floatAmount: 50000 }, '开班')
  const sid = await shiftId()
  const orders = []
  let cash = 0
  for (const [k, i] of picks.entries()) {
    const [w, items, method] = POOL[i]
    const r = await runOrder({ who: w, table: TABLES[k % TABLES.length], items, method })
    orders.push(r.orderId); cash += r.cash
  }
  await clearSettled()
  await post(zhou, '/bar/shift/close', { shiftId: sid, cashCounted: 50000 + cash }, '交班')
  for (const [amount, category, note] of spends) await post(A, '/bar/ledger/expense-add', { amount, category, note, date }, '补记开销')
  // 挪到那一天的 22 点多：这一班做的所有事原样往前挪同样多的分钟，营业日改成那一天
  const at = new Date(bizDay.getFullYear(), bizDay.getMonth(), bizDay.getDate() + offset, 22, 10, 0)
  const m = Math.round((Date.now() - at.getTime()) / 60000)
  const back = (col) => `${col} = ${col} - interval ${m} minute`
  const set = (table, cols, where) => `update ${table} set ${cols.map(back).join(', ')}, biz_date = '${date}' where tenant_id = ${T} and ${where};`
  sql([
    set('bar_shift', ['opened_at', 'closed_at'], `id = ${Number(sid)}`),
    set('bar_payment', ['paid_at'], `shift_id = ${Number(sid)}`),
    set('bar_refund', ['refunded_at'], `shift_id = ${Number(sid)}`),
    set('bar_order_settle', ['operated_at'], `shift_id = ${Number(sid)}`),
    set('bar_order_batch', ['ordered_at', 'made_at'], `shift_id = ${Number(sid)}`),
    set('bar_order_adjust', ['operated_at'], `shift_id = ${Number(sid)}`),
    set('bar_order_discount_log', ['operated_at'], `shift_id = ${Number(sid)}`),
    `update bar_order set ${['opened_at', 'closed_at', 'cleared_at'].map(back).join(', ')} where tenant_id = ${T} and id in (${inIds(orders)});`
  ].join(' '))
  console.log(`${date}：${picks.length} 张单，交了班，挪到了那天晚上`)
}

// ---------- 七、今晚：18:30 开班，一晚十五张结清的单，现在还有三桌没结 ----------
await post(zhou, '/bar/shift/open', { floatAmount: 50000 }, '开班')
const sidNow = await shiftId()
const TONIGHT = [
  ['19:12', { who: 'jie', table: 'A2', items: [['金汤力', 2]], method: 'wx' }],
  ['19:40', { who: 'lin', table: 'B1', guests: 1, items: [['威士忌嗨棒', 1]], method: 'wx' }],
  ['20:05', { who: 'zhou', table: 'A1', items: [['尼格罗尼', 2], ['盐烤坚果', 1]], method: 'ali' }],
  ['20:31', { who: 'jie', table: 'C2', guests: 3, items: [['莫吉托', 3]], method: 'wx', promo: '熟客 9 折' }],
  ['20:58', { who: 'lin', table: 'B3', guests: 1, items: [['古典', 1]], method: 'cash' }],
  ['21:20', { who: 'zhou', table: 'A4', items: [['三叶草俱乐部', 2]], method: 'wx', voucher: '58 代 100' }],
  ['21:47', { who: 'lin', table: 'B5', items: [['浓缩马天尼', 2]], method: 'wx' }],
  ['22:10', { who: 'jie', table: 'A6', guests: 4, items: [['金汤力', 2], ['威士忌酸', 2], ['莫吉托', 1]], method: 'wx', voidBefore: { by: 'lin', name: '莫吉托', qty: 1, reason: '点错了' } }],
  ['22:35', { who: 'zhou', table: 'C1', guests: 4, items: [['麦卡伦 12 年', 1]], method: 'wx' }],
  ['23:05', { who: 'lin', table: 'B2', items: [['古典', 2]], method: 'ali' }],
  ['23:40', { who: 'jie', table: 'A3', guests: 4, items: [['莫吉托', 2], ['三叶草俱乐部', 2]], method: 'wx', promo: '熟客 9 折' }],
  ['00:15', { who: 'lin', table: 'B4', guests: 1, items: [['尼格罗尼', 1]], method: 'cash' }],
  ['00:50', { who: 'zhou', table: 'A5', guests: 4, items: [['威士忌嗨棒', 4]], method: 'wx', voidAfter: { by: 'lin', name: '威士忌嗨棒', qty: 1, reason: '做错了' } }],
  ['01:30', { who: 'jie', table: 'C3', guests: 3, items: [['金汤力', 3]], method: 'wx', gift: { by: 'zhou', name: '金汤力', qty: 1, reason: '熟客' } }],
  ['02:10', { who: 'lin', table: 'B6', guests: 1, items: [['浓缩马天尼', 1]], method: 'wx', refund: { amount: 2000, reason: '客人不满意' } }]
]
// "19:12" 是今晚的哪一刻：18 点以后算营业日当天，之前算第二天凌晨
const tonight = (hm) => { const [h, mi] = hm.split(':').map(Number); return new Date(bizDay.getFullYear(), bizDay.getMonth(), bizDay.getDate() + (h < 12 ? 1 : 0), h, mi, 0) }
const plus = (d, min) => stamp(new Date(d.getTime() + min * 60000))
const lines = [`update bar_shift set opened_at = '${stamp(tonight('18:30'))}' where tenant_id = ${T} and id = ${Number(sidNow)};`]
for (const [hm, o] of TONIGHT) {
  const at = tonight(hm)
  if (at.getTime() > Date.now() - 20 * 60000) throw new Error(`现在还不到 ${hm} 以后 20 分钟，今晚的单排不下`)
  const { orderId } = await runOrder(o)
  const id = Number(orderId)
  lines.push(
    `update bar_order set opened_at = '${plus(at, -55)}', closed_at = '${plus(at, 0)}', cleared_at = '${plus(at, 2)}' where tenant_id = ${T} and id = ${id};`,
    `update bar_order_batch set ordered_at = '${plus(at, -50)}', made_at = '${plus(at, -44)}' where tenant_id = ${T} and order_id = ${id};`,
    `update bar_order_adjust set operated_at = '${plus(at, -20)}' where tenant_id = ${T} and order_id = ${id};`,
    `update bar_order_discount_log set operated_at = '${plus(at, -1)}' where tenant_id = ${T} and order_id = ${id};`,
    `update bar_payment set paid_at = '${plus(at, 0)}' where tenant_id = ${T} and order_id = ${id};`,
    `update bar_order_settle set operated_at = '${plus(at, 0)}' where tenant_id = ${T} and order_id = ${id};`,
    `update bar_refund set refunded_at = '${plus(at, 12)}' where tenant_id = ${T} and order_id = ${id};`
  )
}
await clearSettled()
// 今晚的开销：进货（记账里记的）、买冰块（钱箱里拿的现金支出）
const stockId = await post(zhou, '/bar/ledger/expense-add', { amount: 86000, category: 1, note: '酒水补货' }, '记进货')
const iceId = await post(jie, '/bar/shift/expense-add', { amount: 4500, category: 2, note: '买冰块' }, '记现金支出')
lines.push(
  `update bar_ledger_expense set spent_at = '${stamp(tonight('18:50'))}' where tenant_id = ${T} and id = ${Number(stockId)};`,
  `update bar_cash_expense set spent_at = '${stamp(tonight('21:05'))}' where tenant_id = ${T} and id = ${Number(iceId)};`
)
sql(lines.join(' '))
// 现在还开着的三桌：一桌出了品没结，两桌刚点、等着出品（时间不挪，就是刚才）
await runOrder({ who: 'zhou', table: 'A1', items: [['古典', 2], ['盐烤坚果', 1]], open: 'unpaid' })
await runOrder({ who: 'jie', table: 'B2', guests: 1, items: [['金汤力', 1]], open: 'pending' })
await runOrder({ who: 'lin', table: 'C4', guests: 3, items: [['莫吉托', 2]], open: 'pending' })

const board = await get(zhou, '/bar/work/boss', {}, '取老板工作台')
console.log('临时测试店建好了：', NAME, '编号', tenantId, '；账号写在', file)
console.log('今晚（' + TODAY + '）实收（分）', board.today, '结清', board.orderCount, '单；上周同一天', board.lastWeekSameTime, '；本周', board.week, '本月', board.month)
console.log('每个钟头：', board.hourly.join(' '))
