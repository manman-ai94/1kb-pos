// 给演示店"二楼酒馆"灌入一份演示酒单和桌台，方便在界面上看效果。可以重复跑：已经有数据就跳过。
// 跑法：后端启动后，在 代码/ 里运行  node scripts/seed-demo.mjs
// 新建的账号、密码追加进 本机测试账号.md（不打印密码）。
// 2026-12-06 加：给体验环境（服务器上给何吉试用的那一套）灌数据时不直接跑这个文件，走
//   bash deploy/tiyan/tunnel.sh node scripts/seed-demo.mjs
// 它会带上 BARPOS_API（接口地址）、BARPOS_ENV_FILE（平台管理员账号在哪个文件）、BARPOS_ACCOUNTS（账号记在哪个文件）三个变量，
// 账号就记进 代码/体验环境账号.md。三个变量没带齐、带错，第一步登录就会失败，不会灌错地方
import { readFileSync, appendFileSync } from 'node:fs'
import { randomBytes } from 'node:crypto'
import { join, basename } from 'node:path'
import { call, login, barLogin, here } from '../tests/lib.mjs'

const SHOP = '二楼酒馆'
const ACCOUNTS = process.env.BARPOS_ACCOUNTS || join(here, '..', '本机测试账号.md')
const ACCOUNTS_NAME = basename(ACCOUNTS)
const row = readFileSync(ACCOUNTS, 'utf8').split('\n').find((l) => l.startsWith(`| ${SHOP} |`))
if (!row) throw new Error(ACCOUNTS_NAME + ' 里找不到' + SHOP)
const [, , username, password] = row.split('|').map((s) => s.trim())
const tenantId = (await call('GET', '/system/tenant/get-id-by-name', { query: { name: SHOP } })).data
const auth = { tenantId, token: await login(tenantId, username, password) }
const must = (r, what) => { if (r.code !== 0) throw new Error(`${what}失败：${r.code} ${r.msg}`); return r.data }

// 在员工页加一个演示账号。员工页建的账号首次登录要先改密码：建完马上用他自己的身份改一次，
// 换成一个新的随机密码再记进 本机测试账号.md，演示账号登录时就不会被要求改密码
async function hireDemo(nickname, account, positionId, note) {
  const first = randomBytes(9).toString('base64url')
  must(await call('POST', '/bar/staff/create', { ...auth, body: { nickname, username: account, password: first, mobile: '', positionId } }), `建账号（${nickname}）`)
  const second = randomBytes(9).toString('base64url')
  const r = await call('POST', '/bar/auth/password', { ...(await barLogin(account, first)), body: { oldPassword: first, newPassword: second } })
  appendFileSync(ACCOUNTS, `| ${SHOP} | ${account} | ${r.code === 0 ? second : first} | ${note} |\n`)
  if (r.code !== 0) console.log(`${nickname}自己改密码没成功（${r.code} ${r.msg}），记下的是建账号时的密码，首次登录要先改`)
}

// 收齐之后桌子不会自己空出来，要点"清台"。重复跑时先把演示店挂着的已结清的桌清台，免得几张桌一直挂着"已结清"
const settledOrders = must(await call('GET', '/bar/order/open-list', auth), '取桌台上的单').filter((o) => o.settled)
for (const o of settledOrders) must(await call('POST', '/bar/order/clear', { ...auth, body: { orderId: o.id } }), `清台 ${o.tableNo}`)
if (settledOrders.length) console.log(`清了 ${settledOrders.length} 张已结清的桌`)

if (must(await call('GET', '/bar/category/list', auth), '取分类').length) {
  console.log('已经有酒单了，跳过')
} else {
  const cat = {}
  for (const [i, name] of ['招牌', '经典', '威士忌', '精酿', '葡萄酒', '无酒精', '小食'].entries()) {
    cat[name] = must(await call('POST', '/bar/category/create', { ...auth, body: { name, sort: i + 1 } }), '建分类')
  }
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
    p('经典', '威士忌酸', 'WHISKEY SOUR', 'sour', 6800, '酸甜 · 顺口', 2, 3, 3, 3, [ice], { status: 1 }),
    p('经典', '浓缩马天尼', 'ESPRESSO MARTINI', 'espresso', 7200, '咖啡 · 微甜', 5, 3, 3, 2, []),
    { categoryId: cat['小食'], name: '盐烤坚果', price: 2200, specs: [] }
  ]
  for (const [i, body] of products.entries()) must(await call('POST', '/bar/product/create', { ...auth, body: { ...body, sort: i + 1 } }), `建商品 ${body.name}`)
  console.log(`建好酒单：7 个分类、${products.length} 款商品`)
}

if (must(await call('GET', '/bar/area/list', auth), '取区域').length) {
  console.log('已经有桌台了，跳过')
} else {
  for (const [i, [name, prefix, count, seats]] of [['大厅', 'A', 6, 4], ['吧台', 'B', 6, 1], ['露台', 'C', 4, 4]].entries()) {
    const areaId = must(await call('POST', '/bar/area/create', { ...auth, body: { name, sort: i + 1 } }), '建区域')
    must(await call('POST', '/bar/table/batch-create', { ...auth, body: { areaId, prefix, start: 1, count, seats } }), '建桌台')
  }
  const c4 = must(await call('GET', '/bar/table/list', auth), '取桌台').find((t) => t.no === 'C4')
  must(await call('PUT', '/bar/table/update-status', { ...auth, body: { id: c4.id, status: 1 } }), '停用 C4')
  console.log('建好桌台：3 个区域、16 张桌台（C4 停用）')
}

// 岗位和权限：店长除了"看账和提成"都开（能管后台、建优惠）；调酒师能退单、赠送、最多优惠到 9 折、能交班；服务员什么都没开。
// 小周是调酒师，用来看"店员"登录后的样子；再加一个服务员阿杰，用来看"没给权限"的人登录后是什么样；店长老王用来看管后台的人是什么样。
// 2026-12-06 改：小周原来是走底座的 /system/user/create 建的。店换成"店铺"套餐以后（12-01），店主调底座的用户接口一律报
// "没有该操作权限"，这一段在一家新店上跑不下去；改成跟阿杰、老王一样走员工页的接口（/bar/staff/create，建的时候就分好岗位）。
// 取岗位名单时，店里还一个岗位都没有的话，后端会先建好店长、调酒师、服务员三个
const positions = must(await call('GET', '/bar/staff/position-list', auth), '取岗位')
const manager = positions.find((x) => x.name === '店长')
const bartender = positions.find((x) => x.name === '调酒师')
const waiter = positions.find((x) => x.name === '服务员')
const staffRows = must(await call('GET', '/bar/staff/list', auth), '取员工')
const STAFF = 'xiaozhou'
const zhou = staffRows.find((u) => u.username === STAFF)
const BARTENDER_PERMS = { canVoid: true, canGift: true, discountFloor: 90, canShift: true }
if (bartender && !zhou) {
  must(await call('POST', '/bar/staff/position-update', { ...auth, body: { ...bartender, ...BARTENDER_PERMS } }), '给调酒师开权限')
  await hireDemo('小周', STAFF, bartender.id, '这家店的调酒师（小周），能退单、赠送、最多优惠到 9 折、能交班')
  console.log(`建好调酒师账号：小周（能退单、赠送、最多优惠到 9 折、能交班），账号密码追加进了 ${ACCOUNTS_NAME}`)
} else if (bartender && zhou && !zhou.positionId) {
  // 以前走底座建的小周，还没分岗位的
  must(await call('POST', '/bar/staff/position-update', { ...auth, body: { ...bartender, ...BARTENDER_PERMS } }), '给调酒师开权限')
  must(await call('POST', '/bar/staff/update', { ...auth, body: { userId: zhou.userId, nickname: zhou.nickname, mobile: zhou.mobile || '', positionId: bartender.id } }), '把小周分到调酒师')
  console.log('小周分到了调酒师：能退单、赠送、最多优惠到 9 折、能交班')
} else if (zhou) {
  console.log('已经有店员账号了，跳过')
}
const WAITER = 'ajie'
if (waiter && !staffRows.some((u) => u.username === WAITER)) {
  await hireDemo('阿杰', WAITER, waiter.id, '这家店的服务员（阿杰），什么权限都没开')
  console.log(`建好服务员账号：阿杰，账号密码追加进了 ${ACCOUNTS_NAME}`)
}
const MANAGER = 'laowang'
if (manager && !staffRows.some((u) => u.username === MANAGER)) {
  await hireDemo('老王', MANAGER, manager.id, '这家店的店长（老王），能管后台、建优惠，看不了账和提成')
  console.log(`建好店长账号：老王，账号密码追加进了 ${ACCOUNTS_NAME}`)
}

// 增值模块：演示店先开通存酒取酒（平台才能开，所以用平台管理员的账号）。再存几瓶演示的酒。
const { loadEnv } = await import('../tests/lib.mjs')
const env = loadEnv()
const platformId = must(await call('GET', '/system/tenant/get-id-by-name', { query: { name: env.BARPOS_ADMIN_TENANT } }), '找平台')
const platform = { tenantId: platformId, token: await login(platformId, env.BARPOS_ADMIN_USER, env.BARPOS_ADMIN_PASSWORD) }
for (const module of ['wine', 'perf', 'output', 'ledger', 'promo', 'digest']) {
  must(await call('POST', '/bar/module/set', { ...platform, body: { tenantId, module, enabled: true } }), '开通模块')
}
console.log('演示店六个增值模块都开通了：存酒取酒、业绩和提成、出品数量统计、记账、预设优惠、每日经营小结')
const stored = must(await call('GET', '/bar/wine/list', auth), '取存酒')
if (stored.storedCount > 0) {
  console.log('已经有存酒了，跳过')
} else {
  // 默认存放天数（整改 E；店主在店铺后台"门店设置"里改，只能选 30、60、90、180 天）：演示店用 90 天。
  // 跟演示的酒一起，只在第一次存的时候设；以后店主改过的，重复跑这个脚本也不动
  must(await call('POST', '/bar/wine/setting-save', { ...auth, body: { defaultDays: 90 } }), '设默认存放天数')
  // 余量按"大概剩几成"记（整改 E）：100 是没开封，开过的只有 10、20……90 这几档。
  // 每瓶存的天数故意不一样（不用默认的 90 天），名单上快到期的、还早的都有。
  // 都按手填的酒名存（客人自带的酒那种）：麦卡伦这些整瓶酒要到下面设提成规则时才建进酒单。
  // 这里不取酒；以后要加取酒，整改 E 起取酒要报对客人的完整手机号（customerPhone）
  const WINES = [
    ['麦卡伦 12 年', '王先生', '13800006621', 50, 13],
    ['野格', '王先生', '13800006621', 30, 3],
    ['百龄坛 12 年', '李女士', '13900000935', 80, 21],
    ['添加利金酒', '陈先生', '13700004410', 30, 5],
    ['山崎 12 年', '赵先生', '13600007788', 100, 29],
    ['格兰菲迪 15 年', '周先生', '13500002051', 70, 37],
    ['响 和风醇韵', '孙女士', '13300003318', 100, 42]
  ]
  let n = 0
  for (const [productName, customerName, customerPhone, remain, days] of WINES) {
    must(await call('POST', '/bar/wine/store', { ...auth, body: { productName, customerName, customerPhone, remain, count: 1, locker: `${'ABC'[n % 3]}-${++n}`, days } }), '存一瓶演示的酒')
  }
  console.log(`设好默认存放天数 90 天，存了 ${WINES.length} 瓶演示的酒`)
}

// 业绩和提成：全店 5%，两款整瓶威士忌每瓶提 30 元。再让小周、阿杰各结几张单，业绩页上才有数可看。
// 新规则保存之后过一两秒才生效，所以存完规则要等一下再结单。
const rule = must(await call('GET', '/bar/perf/rule', auth), '取提成规则')
if (rule.effectiveFrom) {
  console.log('已经设过提成规则了，跳过')
} else {
  const cats = must(await call('GET', '/bar/category/list', auth), '取分类')
  let menu = must(await call('GET', '/bar/product/page', { ...auth, query: { pageNo: 1, pageSize: 200 } }), '取酒单').list
  const whiskyCat = cats.find((c) => c.name === '威士忌')
  for (const [name, price] of [['麦卡伦 12 年', 128000], ['百富 12 年双桶', 98000]]) {
    if (whiskyCat && !menu.some((x) => x.name === name)) {
      must(await call('POST', '/bar/product/create', { ...auth, body: { categoryId: whiskyCat.id, name, price, flavor: '整瓶 · 700ml', specs: [], sort: 50 } }), `建商品 ${name}`)
    }
  }
  menu = must(await call('GET', '/bar/product/page', { ...auth, query: { pageNo: 1, pageSize: 200 } }), '取酒单').list
  const id = (name) => menu.find((x) => x.name === name)?.id
  const fixed = ['麦卡伦 12 年', '百富 12 年双桶'].filter(id).map((name) => ({ productId: id(name), amount: 3000 }))
  must(await call('POST', '/bar/perf/rule-save', { ...auth, body: { rateBp: 500, products: fixed } }), '保存提成规则')
  console.log(`设好提成规则：全店 5%，${fixed.length} 款整瓶威士忌每瓶提 30 元`)
  await new Promise((r) => setTimeout(r, 2200))

  const account = (name) => {
    const line = readFileSync(ACCOUNTS, 'utf8').split('\n').find((l) => l.split('|')[2]?.trim() === name)
    return line ? line.split('|')[3].trim() : null
  }
  const staff = {}
  for (const name of [STAFF, WAITER]) {
    const pwd = account(name)
    if (pwd) staff[name] = await barLogin(name, pwd)
  }
  const busy = new Set(must(await call('GET', '/bar/order/open-list', auth), '取进行中的单').map((o) => o.tableId))
  const free = must(await call('GET', '/bar/table/list', auth), '取桌台').filter((t) => t.status === 0 && !busy.has(t.id))
  const ORDERS = [
    [STAFF, [['金汤力', 2], ['尼格罗尼', 1], ['麦卡伦 12 年', 1]]],
    [WAITER, [['莫吉托', 2], ['威士忌嗨棒', 2]]],
    [WAITER, [['百富 12 年双桶', 1], ['盐烤坚果', 1]]],
    [STAFF, [['古典', 2], ['浓缩马天尼', 1]]]
  ]
  let done = 0
  for (const [who, lines] of ORDERS) {
    const table = free[done]
    const items = lines.filter(([name]) => id(name)).map(([name, quantity]) => ({ productId: id(name), quantity }))
    if (!staff[who] || !table || !items.length) continue
    const orderId = must(await call('POST', '/bar/order/open', { ...staff[who], body: { tableId: table.id, guests: 2 } }), '开台')
    must(await call('POST', '/bar/order/place', { ...staff[who], body: { orderId, items } }), '点单')
    // 演示的单直接算出品了，不然结清之后工作台上还挂着"待出品"
    const placed = must(await call('GET', '/bar/order/get', { ...auth, query: { id: orderId } }), '取订单')
    for (const b of placed.batches) must(await call('POST', '/bar/order/batch-made', { ...staff[who], body: { id: b.id } }), '出品')
    const info = must(await call('GET', '/bar/pay/info', { ...auth, query: { orderId } }), '取应收')
    // 结清并清台：演示的单收完就把桌腾出来，不然桌台图上一直挂着"已结清"
    must(await call('POST', '/bar/pay/pay', { ...auth, body: { orderId, method: 3, amount: info.remaining, clearTable: true } }), '收现金')
    done++
  }
  console.log(`结了 ${done} 张演示的单（现金），业绩页上有数了`)
}

// 记账：填上这个月的房租、工资、水电，再记几笔零散开销，记账页上才有数可看。
const account = must(await call('GET', '/bar/ledger/summary', auth), '取这个月的账')
if (account.fixedFilled) {
  console.log('已经填过这个月的固定开销了，跳过')
} else {
  must(await call('POST', '/bar/ledger/fixed-save', { ...auth, body: { month: account.month, rent: 3000000, salary: 3600000, utility: 380000, other: 0 } }), '填固定开销')
  for (const [amount, category, note] of [[152000, 1, '酒水进货'], [8600, 2, '柠檬、薄荷、冰块'], [30000, 3, '修制冰机']]) {
    must(await call('POST', '/bar/ledger/expense-add', { ...auth, body: { amount, category, note } }), '记一笔演示的开销')
  }
  console.log('填好这个月的固定开销（房租 3 万、工资 3.6 万、水电 3800），记了 3 笔零散开销')
}

// 预设优惠：照定稿建几条常用的，按名字认，店里已经有的不重复建（整改 D 起打折、满减都能限到分类和某一款酒）。
// 欢乐时光只给 19:00–21:00 下单的招牌打 8 折；金汤力特价只给金汤力打 8.5 折；另外熟客 9 折、满 300 减 30、生日赠饮。
{
  const have = must(await call('GET', '/bar/promo/list', auth), '取优惠')
  const cats = must(await call('GET', '/bar/category/list', auth), '取分类')
  const menu = must(await call('GET', '/bar/product/page', { ...auth, query: { pageNo: 1, pageSize: 200 } }), '取酒单').list
  const sign = cats.find((c) => c.name === '招牌')
  const classic = cats.find((c) => c.name === '经典')
  const gt = menu.find((x) => x.name === '金汤力')
  const PROMOS = [
    ...(sign ? [{ name: '欢乐时光', type: 1, rate: 80, categoryIds: [sign.id], startTime: '19:00', endTime: '21:00' }] : []),
    ...(gt ? [{ name: '金汤力特价', type: 1, rate: 85, productIds: [gt.id] }] : []),
    { name: '熟客 9 折', type: 1, rate: 90 },
    { name: '满 300 减 30', type: 2, threshold: 30000, reduce: 3000 },
    ...(gt ? [{ name: '生日赠饮', type: 3, giftProductId: gt.id }] : [])
  ]
  const added = []
  for (const body of PROMOS) {
    if (have.some((x) => x.name === body.name)) continue
    must(await call('POST', '/bar/promo/create', { ...auth, body }), `建优惠 ${body.name}`)
    added.push(body.name)
  }
  // 以前这个脚本建的欢乐时光是"招牌、经典"两个分类：原样没改过的，收成只给招牌（适用岗位、星期几不动）
  const old = have.find((x) => x.name === '欢乐时光')
  const sameIds = (a, b) => a.length === b.length && [...a].sort((x, y) => x - y).every((v, i) => v === [...b].sort((x, y) => x - y)[i])
  if (old && sign && classic && old.type === 1 && old.rate === 80 && old.startTime === '19:00' && old.endTime === '21:00'
      && sameIds(old.categoryIds || [], [sign.id, classic.id]) && !(old.productIds || []).length) {
    must(await call('POST', '/bar/promo/update', { ...auth, body: {
      id: old.id, name: old.name, type: 1, rate: 80, categoryIds: [sign.id], productIds: [], days: old.days || [], startTime: '19:00', endTime: '21:00'
    } }), '欢乐时光只给招牌')
    console.log('欢乐时光改成只给 19:00–21:00 下单的招牌打 8 折')
  }
  console.log(added.length ? `建好 ${added.length} 条预设优惠：${added.join('、')}` : '预设优惠都有了，跳过')
}

// 团购项目（整改 C，免费核心）：店里还没有团购项目时，照方案建三个演示的。
// 美团"双人特调"套餐 99 元（金汤力、莫吉托、盐烤坚果各 1）；抖音"微醺两杯"套餐 108 元（招牌任选 2 杯）；美团"58 代 100"代金券
if (must(await call('GET', '/bar/groupon/list', auth), '取团购项目').length) {
  console.log('已经有团购项目了，跳过')
} else {
  const cats = must(await call('GET', '/bar/category/list', auth), '取分类')
  const menu = must(await call('GET', '/bar/product/page', { ...auth, query: { pageNo: 1, pageSize: 200 } }), '取酒单').list
  const id = (name) => menu.find((x) => x.name === name)?.id
  const signature = cats.find((c) => c.name === '招牌')
  const picks = signature ? menu.filter((x) => x.categoryId === signature.id).map((x) => x.id).slice(0, 20) : []
  const GROUPONS = []
  if (['金汤力', '莫吉托', '盐烤坚果'].every(id)) {
    GROUPONS.push({ platform: 1, type: 1, name: '双人特调', price: 9900, sort: 1, contents: ['金汤力', '莫吉托', '盐烤坚果'].map((name) => ({ qty: 1, productIds: [id(name)] })) })
  }
  if (picks.length > 1) {
    GROUPONS.push({ platform: 2, type: 1, name: '微醺两杯', price: 10800, sort: 2, contents: [{ qty: 2, productIds: picks }] })
  }
  GROUPONS.push({ platform: 1, type: 2, name: '58 代 100', price: 5800, face: 10000, sort: 3 })
  for (const body of GROUPONS) must(await call('POST', '/bar/groupon/create', { ...auth, body }), `建团购项目 ${body.name}`)
  console.log(`建好 ${GROUPONS.length} 个团购项目：${GROUPONS.map((g) => g.name).join('、')}`)
}
