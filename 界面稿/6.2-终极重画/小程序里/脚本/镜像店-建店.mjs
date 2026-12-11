// 照 Gemini 原型的演示数据，在真后端里造一家"一样的店"：同样的区域和桌、酒单、员工、酒柜，
// 桌上的单、预订、待买单、待清台、签单、赠酒退品、现金支出也照原型摆好。全部走接口真做，不直接改库。
// 用来把小程序的真数据版跟原型逐屏并排比：数据一样以后，还不一样的地方就是真差距。
// 用法（在 代码/ 里，本机后端开着）：node <本文件> <放账号的临时文件>；验完用 真数据-删店.mjs 删。
// 原型自己对不上、这里照不了的（写在最后的"照不了"里）：看板上的 14 单 ¥5,662 跟订单页的 2 张单不是一回事；签单的日期是前几天的。
import { writeFileSync, readFileSync } from 'node:fs'
import { call, createShops, setModules, addStaff, addGroupon, barLogin, wipe, payGroupon, rid, loadEnv, login } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
// 两种用法：
//   本机：node <本文件> <放账号的临时文件>   新建一家临时店（名字是 夜航船酒馆A-随机），账号写进那个文件
//   体验环境：MIRROR_OWNER=<店主账号> bash deploy/tiyan/tunnel.sh node <本文件>   往一家已经建好的空店里灌（店主的密码从 BARPOS_ACCOUNTS 读，不打印、不另存）
const EXISTING = process.env.MIRROR_OWNER || ''
const out = process.argv[2]; if (!out && !EXISTING) throw new Error('要给一个放账号的临时文件')
const ok = (r, what) => { if (r.code !== 0) throw new Error(what + '失败：' + r.code + ' ' + r.msg); return r.data }
const post = async (who, path, body, what) => ok(await call('POST', path, { ...who, body }), what || path)
const get = async (who, path, query, what) => ok(await call('GET', path, { ...who, query }), what || path)

let A, root
if (EXISTING) {
  const env = loadEnv()
  const t = ok(await call('GET', '/system/tenant/get-id-by-name', { query: { name: env.BARPOS_ADMIN_TENANT } }), '找平台')
  root = { tenantId: t, token: await login(t, env.BARPOS_ADMIN_USER, env.BARPOS_ADMIN_PASSWORD) }
  const row = readFileSync(process.env.BARPOS_ACCOUNTS, 'utf8').split('\n').filter((l) => l.startsWith('|')).map((l) => l.split('|').map((x) => x.trim())).find((c) => c[2] === EXISTING)
  if (!row) throw new Error('账号文件里没有 ' + EXISTING)
  A = { ...(await barLogin(row[2], row[3])), name: row[1], username: row[2] }
  // 只往空店里灌：已经有桌、有酒的不动
  const had = (await get(A, '/bar/table/list')).length + (await get(A, '/bar/category/list')).length
  if (had) throw new Error(A.name + ' 不是空店（已经有桌台或者分类），不灌')
} else {
  const ctx = await createShops(['A'], '夜航船酒馆')
  A = ctx.shops.A; root = ctx.root
  // 一建好就把店的编号记下来：后面哪一步出了错，也能用 真数据-删店.mjs 删掉
  writeFileSync(out, JSON.stringify({ tenantId: A.tenantId, name: A.name, username: A.username, password: A.password }))
}
await setModules(root, A, ['wine', 'perf', 'output', 'ledger', 'promo', 'digest', 'member'])

// ---- 区域和桌：大厅 A1 A2（4 座）A3 A4（6 座），吧台 B1 B2（2 座），露台 T1（4 座），包厢 V1（8 座）----
const area = {}
for (const n of ['大厅', '吧台', '露台', '包厢']) area[n] = await post(A, '/bar/area/create', { name: n }, '建区域')
await post(A, '/bar/table/batch-create', { areaId: area['大厅'], prefix: 'A', start: 1, count: 2, seats: 4 }, '建桌')
await post(A, '/bar/table/batch-create', { areaId: area['大厅'], prefix: 'A', start: 3, count: 2, seats: 6 }, '建桌')
await post(A, '/bar/table/batch-create', { areaId: area['吧台'], prefix: 'B', start: 1, count: 2, seats: 2 }, '建桌')
await post(A, '/bar/table/batch-create', { areaId: area['露台'], prefix: 'T', start: 1, count: 1, seats: 4 }, '建桌')
await post(A, '/bar/table/batch-create', { areaId: area['包厢'], prefix: 'V', start: 1, count: 1, seats: 8 }, '建桌')
const T = {}
;(await get(A, '/bar/table/list')).forEach((t) => { T[t.no] = t })
// 包厢 V1 默认低消 ¥2,000（原型里空着的时候格子上写着）
ok(await call('PUT', '/bar/table/update', { ...A, body: { id: T.V1.id, areaId: T.V1.areaId, no: 'V1', seats: 8, status: 0, minSpend: 200000 } }), 'V1 默认低消')

// ---- 酒单：照原型七款（规格放在一组里，顺序照原型；带加价的写加价）----
const cat = {}
for (const n of ['特调', '整瓶', '小食']) cat[n] = await post(A, '/bar/category/create', { name: n }, '建分类')
const opt = (s) => { const m = s.match(/^(.*) \+¥(\d+)$/); return m ? { name: m[1], priceDelta: Number(m[2]) * 100 } : { name: s } }
const mk = async (c, name, enName, price, abv, sweet, fresh, flavor, specs) =>
  post(A, '/bar/product/create', { categoryId: cat[c], name, enName, price: price * 100, strength: abv || undefined, sweetness: sweet || undefined, freshness: fresh || undefined, flavor, specs: [{ name: '做法', options: specs.map(opt) }] }, '建酒款 ' + name)
const P = {
  neg: await mk('特调', '桂花尼格罗尼', 'Osmanthus Negroni', 88, 4, 2, 3, '金酒与干桂花冷萃，苦甜尾韵悠长', ['老冰球', '少冰', '加重基酒 +¥20']),
  gt: await mk('特调', '迷迭香金汤力', 'Rosemary G&T', 78, 2, 2, 5, '炙烤迷迭香与西柚皮，清爽开场', ['标准冰', '少冰', '双份金酒 +¥25']),
  god: await mk('特调', '烟熏教父', 'Smoked Godfather', 98, 5, 3, 1, '苏格兰威士忌与杏仁利口酒，苹果木烟熏', ['老冰球', '不加烟熏']),
  fizz: await mk('特调', '白桃乌龙费兹', 'White Peach Fizz', 68, 1, 4, 5, '微醺果香，适合第一杯慢饮', ['微甜', '零酒精版']),
  mac: await mk('整瓶', '麦卡伦 12 年双桶', 'Macallan 12Y Double Cask', 1280, 5, 2, 1, '雪莉橡木桶陈酿 · 赠配饮与冰桶', ['配苏打水×4+冰桶', '配汤力水×4+冰桶', '纯饮+老冰']),
  fries: await mk('小食', '黑松露薯条', 'Truffle Fries', 48, 0, 0, 0, '帕玛森芝士碎与黑松露蛋黄酱', ['现炸即上', '后上']),
}
const sp = (o) => [{ group: '做法', option: o }]
const setId = await addGroupon(A, { platform: 1, type: 1, name: '双人微醺特调套餐', price: 12800, contents: [{ qty: 2, productIds: [P.gt] }] })
// 提成：全店 8%，麦卡伦每瓶固定 ¥80
await post(A, '/bar/perf/rule-save', { rateBp: 800, products: [{ productId: P.mac, amount: 8000 }] }, '提成规则')
// 新规则存下去以后过一两秒才生效（后端故意留的：保证保存之前结清的单还按旧规则算）。脚本跑得快，不等的话头几张单在生效之前就结清了、没有提成
await new Promise((r) => setTimeout(r, 3000))

// ---- 员工：阿杰、林夕、小陈 ----
const all = { canVoid: true, canGift: true, canRefund: true, canShift: true, discountFloor: 80 }
const jie = await addStaff(A, '阿杰', all)
const xi = await addStaff(A, '林夕', all)
// 小陈是外场：岗位上关了"经手现金和挂账"（6.3 现金隔离：他点开桌子只有加单和让客人扫码，没有收银）
const chen = await addStaff(A, '小陈', { canCash: false })
// 0.6.4 销售业绩排行要看一屏七个人：再加四位今晚各有一小单的同事
const more = {}
for (const n of ['周周', '大刘', '小雨', '阿凯']) more[n] = await addStaff(A, n, all)
const staffId = {}
;(await get(A, '/bar/order/staff-options')).forEach((s) => { staffId[s.name] = s.id })

// ---- 酒柜：A01 林先生的麦卡伦（余 6 成）、A02 周女士的响（余 3 成、3 天到期）、B01 陆先生的拉弗格（余 8 成）----
const store = (locker, customerName, customerPhone, productName, remain, days) =>
  post(jie, '/bar/wine/store', { productName, customerName, customerPhone, remain, count: 1, locker, days, requestId: rid() }, '存酒 ' + locker)
await store('A01', '林先生', '13800138842', '麦卡伦 12 年双桶', 60, 42)
await store('A02', '周女士', '13911225910', '响 和风醇韵', 30, 3)
await store('B01', '陆先生', '13688993301', '拉弗格 10 年', 80, 76)
// 熟客小抄（2026-12-10 加的功能）：原型演示数据里这三位各有一句口味，照着记上
for (const [tail, name, pref] of [['8842', '林先生', '偏爱少糖老冰'], ['5910', '周女士', '加苏打水'], ['3301', '陆先生', '纯饮']]) await post(A, '/bar/customer/note-save', { tail, name, pref }, '记熟客小抄')

const open = (who, no, guests, extra) => post(who, '/bar/order/open', { tableId: T[no].id, guests, ...extra }, '开台 ' + no)
const place = (who, orderId, items) => post(who, '/bar/order/place', { orderId, items, requestId: rid() }, '点单')
// 收款码收钱：出码（等待到账），再点"模拟到账"
const scan = async (who, orderId, method, amount, clearTable) => {
  const payId = await post(who, '/bar/pay/pay', { orderId, method, amount, clearTable, requestId: rid() }, '出收款码')
  await post(who, '/bar/pay/fake-confirm', { id: payId, method }, '模拟到账')
}
const itemsOf = async (orderId) => (await get(A, '/bar/order/get', { id: orderId })).batches.flatMap((b) => b.items)

// ---- 先做已经结掉的：T1 两杯烟熏教父 ¥196 支付宝（阿杰），结清并清台 ----
{
  const id = await open(jie, 'T1', 2, { staffId: staffId['阿杰'] })
  await place(jie, id, [{ productId: P.god, quantity: 2, specs: sp('老冰球') }])
  await scan(jie, id, 2, 19600, true)
}
// ---- 0.6.4 销售业绩排行的数据 ----
// 阿杰在 A2 有一张七样东西的单（其中一杯是送的），这一桌的客人陈总还当场充了 ¥1,200 的卡（业绩算阿杰、记在 A2 桌名下）
{
  const id = await open(jie, 'A2', 4, { staffId: staffId['阿杰'] })
  await place(jie, id, [{ productId: P.mac, quantity: 1, specs: sp('纯饮+老冰') }, { productId: P.neg, quantity: 2, specs: sp('老冰球') }, { productId: P.god, quantity: 1, specs: sp('老冰球') },
    { productId: P.gt, quantity: 1, specs: sp('标准冰') }, { productId: P.fries, quantity: 1, specs: sp('后上') }, { productId: P.fizz, quantity: 1, specs: sp('微甜') }])
  const it = (await itemsOf(id)).find((i) => i.productId === P.fizz)
  await post(jie, '/bar/order/gift-item', { itemId: it.id, quantity: 1, reason: '熟客招待', requestId: rid() }, 'A2 赠酒')
  await post(A, '/bar/member/topup', { phone: '13900008842', name: '陈总', principal: 120000, gift: 10000, payMethod: 1, staffId: staffId['阿杰'], tableNo: 'A2', requestId: rid() }, '陈总在 A2 充卡')
  const due = (await get(jie, '/bar/pay/info', { orderId: id })).remaining
  await scan(jie, id, 1, due, true)
}
// 另外四位同事各结了一小单（都在 A2 上开、结清就清台）
for (const [n, items, method] of [['周周', [{ productId: P.neg, quantity: 2, specs: sp('老冰球') }], 1], ['大刘', [{ productId: P.gt, quantity: 2, specs: sp('标准冰') }], 2],
  ['小雨', [{ productId: P.fizz, quantity: 2, specs: sp('微甜') }], 1], ['阿凯', [{ productId: P.god, quantity: 1, specs: sp('老冰球') }], 3], ['小陈', [{ productId: P.gt, quantity: 1, specs: sp('标准冰') }], 1]]) {
  more['小陈'] = chen // 小陈不能经手现金，走收款码
  const id = await open(more[n], 'A2', 2, { staffId: staffId[n] })
  await place(more[n], id, items)
  const due = (await get(more[n], '/bar/pay/info', { orderId: id })).remaining
  if (method === 3) await post(more[n], '/bar/pay/pay', { orderId: id, method: 3, amount: due, clearTable: true, requestId: rid() }, n + ' 收现金')
  else await scan(more[n], id, method, due, true)
}
// ---- 签单：V1 陈股东 ¥1,180（麦卡伦减免 100）、A2 王总（协议）¥680（十杯白桃乌龙费兹），签完清台 ----
for (const [no, signer, note, items, reduce] of [
  ['V1', '陈股东', '接待朋友', [{ productId: P.mac, quantity: 1, specs: sp('纯饮+老冰') }], 10000],
  ['A2', '王总（协议）', '月结挂账', [{ productId: P.fizz, quantity: 10, specs: sp('微甜') }], 0],
]) {
  const id = await open(A, no, 4, { staffId: staffId['林夕'] })
  await place(A, id, items)
  if (reduce) await post(A, '/bar/pay/discount', { orderId: id, discountRate: 100, reduceAmount: reduce }, '减免')
  await post(A, '/bar/pay/credit-sign', { orderId: id, signer, note, requestId: rid() }, '签单 ' + signer)
  await post(A, '/bar/order/clear', { orderId: id }, '清台 ' + no)
}

// ---- A1：林先生（尾号 8842），3 人，阿杰，低消 ¥1000。麦卡伦一瓶、桂花尼格罗尼是客人扫码自己点自己付的、黑松露薯条挂起 ----
// 桌上新点的排在上面，所以倒着点：先赠的那杯（排最下面），再薯条、客人扫码的那杯、麦卡伦，摆出来就是原型的顺序
const a1 = await open(jie, 'A1', 3, { staffId: staffId['阿杰'], customerTail: '8842', customerName: '林先生', minSpend: 100000 })
// 风控里的那一条赠酒：原型写的是盐烤坚果（酒单上没有这一款），这里赠一杯白桃乌龙费兹
{
  await place(jie, a1, [{ productId: P.fizz, quantity: 1, specs: sp('微甜') }])
  const it = (await itemsOf(a1)).find((i) => i.productId === P.fizz)
  await post(jie, '/bar/order/gift-item', { itemId: it.id, quantity: 1, reason: '熟客招待', requestId: rid() }, 'A1 赠酒')
}
await place(jie, a1, [{ productId: P.fries, quantity: 1, specs: sp('后上'), hold: true }])
await ok(await call('POST', '/bar/guest/order', { body: { t: T.A1.qrToken, items: [{ productId: P.neg, quantity: 1, specs: sp('老冰球') }], requestId: rid() } }), 'A1 客人扫码点单')
await place(jie, a1, [{ productId: P.mac, quantity: 1, specs: sp('配苏打水×4+冰桶') }])

// ---- A3：5 人，林夕，低消 ¥800，搭两张子单：一张是团购套餐加两杯烟熏教父，一张是两杯迷迭香金汤力 ----
const a3 = await open(xi, 'A3', 5, { staffId: staffId['林夕'], minSpend: 80000 })
await place(xi, a3, [{ grouponId: setId, quantity: 1 }, { productId: P.god, quantity: 2, specs: sp('老冰球') }])
const a3b = await post(xi, '/bar/order/sub-open', { id: a3 }, 'A3 搭台')
await place(xi, a3b, [{ productId: P.gt, quantity: 2, specs: sp('少冰') }])
// 风控里的那一条退品：原型写的是经典莫吉托 ¥68（酒单上没有），这里点一杯白桃乌龙费兹再退掉
{
  await place(xi, a3, [{ productId: P.fizz, quantity: 1, specs: sp('微甜') }])
  const it = (await itemsOf(a3)).find((i) => i.productId === P.fizz)
  await post(xi, '/bar/order/void-item', { itemId: it.id, quantity: 1, reason: '客人换口味', requestId: rid() }, 'A3 退品')
}

// ---- A4：预订锁台，陈小姐 4 人 23:30，定金 ¥200，阿杰，低消 ¥1000 ----
await post(jie, '/bar/reserve/create', { tableId: T.A4.id, name: '陈小姐', guests: 4, arriveTime: '23:30', deposit: 20000, method: 1, staffId: staffId['阿杰'], minSpend: 100000, requestId: rid() }, 'A4 锁台')

// ---- B1：2 人，阿杰，刚开台还没点酒（6.3 五态里的"开台"，琥珀色，照母本）----
await open(jie, 'B1', 2, { staffId: staffId['阿杰'] })
// ---- T1：2 人，小陈，客人自己扫码点、自己付了的两杯烟熏教父和一杯白桃乌龙费兹（6.3 五态里的"消费"：已付消费中，绯红，照母本）----
await open(chen, 'T1', 2, { staffId: staffId['小陈'] })
await ok(await call('POST', '/bar/guest/order', { body: { t: T.T1.qrToken, items: [{ productId: P.god, quantity: 2, specs: sp('老冰球') }, { productId: P.fizz, quantity: 1, specs: sp('微甜') }], requestId: rid() } }), 'T1 客人扫码点单')
// 0.6.0（6.3）会员储值：林先生今天充了 ¥2,000（微信），A1 这一桌先从卡里扣了 ¥420（看板上"今日充值""会员消费"那两个数）
// 0.6.4：这一笔是无桌散充，业绩算林夕（排行里归在她的"吧台"那一条）
await post(A, '/bar/member/topup', { phone: '13800138842', name: '林先生', principal: 200000, gift: 0, payMethod: 1, staffId: staffId['林夕'], requestId: rid() }, '林先生充值')
{
  const card = await get(A, '/bar/member/find', { phone: '13800138842' })
  await post(A, '/bar/member/pay', { orderId: a1, cardId: card.id, amount: 42000, requestId: rid() }, 'A1 扣卡 420')
}

// ---- B2：林夕，两杯桂花尼格罗尼、一杯烟熏教父、一杯白桃乌龙费兹，抹零后 ¥340 微信结清，没清台（待清台）----
const b2 = await open(xi, 'B2', 2, { staffId: staffId['林夕'] })
await place(xi, b2, [{ productId: P.neg, quantity: 2, specs: sp('老冰球') }, { productId: P.god, quantity: 1, specs: sp('老冰球') }, { productId: P.fizz, quantity: 1, specs: sp('微甜') }])
// 原型写的是 ¥340：四样加起来 ¥342，减免 ¥2
await post(xi, '/bar/pay/discount', { orderId: b2, discountRate: 100, reduceAmount: 200 }, 'B2 减免')
const b2due = (await get(xi, '/bar/pay/info', { orderId: b2 })).remaining
await scan(xi, b2, 1, b2due, false)
// 0.6.1：五种桌态要同屏，B1 让给"开台未点酒"了。B2 那一单清掉以后又来了一桌：两杯迷迭香金汤力、打了预结单，
// 客人要付现金，外场呼了吧台来收（桌台页上"吧台待收现金"那一条、卡片上的"现金呼吧台"）
await post(xi, '/bar/order/clear', { orderId: b2 }, 'B2 清台')
const b2c = await open(jie, 'B2', 2, { staffId: staffId['阿杰'] })
await place(jie, b2c, [{ productId: P.gt, quantity: 2, specs: sp('标准冰') }])
await post(jie, '/bar/order/precheck', { id: b2c, on: true }, 'B2 预结')
await post(jie, '/bar/pay/call-cashier', { orderId: b2c }, 'B2 呼吧台收现')

// ---- 现金支出：冰块水果 ¥80（老冰球 2 袋），阿杰记的；固定开销每天 ¥1,170 ----
await post(jie, '/bar/shift/expense-add', { amount: 8000, category: 2, note: '老冰球 2 袋', requestId: rid() }, '现金支出')
{
  const now = new Date(Date.now() - 6 * 3600 * 1000)
  const month = now.getFullYear() + '-' + String(now.getMonth() + 1).padStart(2, '0')
  const days = new Date(now.getFullYear(), now.getMonth() + 1, 0).getDate()
  await post(A, '/bar/ledger/fixed-save', { month, rent: 117000 * days, salary: 0, utility: 0, other: 0 }, '固定开销')
}

if (!EXISTING) writeFileSync(out, JSON.stringify({ tenantId: A.tenantId, name: A.name, username: A.username, password: A.password, staffUser: jie.username, staffPass: jie.password, waiUser: chen.username, waiPass: chen.password, b2due }))
console.log('镜像店建好了：', A.name, '编号', A.tenantId, '｜B2 结了', b2due / 100)
