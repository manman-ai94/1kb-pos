// 给减法稿建一家临时测试店（本机），照演示店的酒单、桌台、优惠、团购来建，走完用 del.mjs 删掉。
// 账号密码写进 scratchpad 里的 shop.json（不进项目、不打印）。演示店（二楼酒馆）不动。
// 用法：node setup.mjs <放 shop.json 的文件夹>
import { writeFileSync, chmodSync } from 'node:fs'
import { randomBytes } from 'node:crypto'
import { call, login, loadEnv, packageIdByName, SHOP_PACKAGE, setModules, addPosition, barLogin, pwd } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'

const OUT = process.argv[2]
if (!OUT) throw new Error('要给一个放 shop.json 的文件夹')
const must = (r, what) => { if (r.code !== 0) throw new Error(what + '失败：' + r.code + ' ' + r.msg); return r.data }
const NAME = '二楼小酒馆'

// 一、建店（照 tests/lib.mjs 的 createShops，只是店名、店主的名字换成像真的）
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
await setModules(root, A, ['wine', 'perf', 'output', 'ledger', 'promo', 'digest'])

// 二、酒单（照 scripts/seed-demo.mjs）
const cat = {}
for (const [i, name] of ['招牌', '经典', '威士忌', '精酿', '葡萄酒', '无酒精', '小食'].entries()) {
  cat[name] = must(await call('POST', '/bar/category/create', { ...A, body: { name, sort: i + 1 } }), '建分类')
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
  p('经典', '威士忌酸', 'WHISKEY SOUR', 'sour', 6800, '酸甜 · 顺口', 2, 3, 3, 3, [ice]),
  p('经典', '浓缩马天尼', 'ESPRESSO MARTINI', 'espresso', 7200, '咖啡 · 微甜', 5, 3, 3, 2, []),
  { categoryId: cat['小食'], name: '盐烤坚果', price: 2200, specs: [] },
  { categoryId: cat['威士忌'], name: '麦卡伦 12 年', price: 128000, flavor: '整瓶 · 700ml', specs: [] },
  { categoryId: cat['威士忌'], name: '山崎 12 年', price: 268000, flavor: '整瓶 · 700ml', specs: [] }
]
const ids = {}
for (const [i, body] of products.entries()) ids[body.name] = must(await call('POST', '/bar/product/create', { ...A, body: { ...body, sort: i + 1 } }), `建商品 ${body.name}`)

// 三、桌台
for (const [i, [name, prefix, count, seats]] of [['大厅', 'A', 6, 4], ['吧台', 'B', 6, 1], ['露台', 'C', 4, 4]].entries()) {
  const areaId = must(await call('POST', '/bar/area/create', { ...A, body: { name, sort: i + 1 } }), '建区域')
  must(await call('POST', '/bar/table/batch-create', { ...A, body: { areaId, prefix, start: 1, count, seats } }), '建桌台')
}

// 四、预设优惠、团购项目（照演示店）
for (const body of [
  { name: '欢乐时光', type: 1, rate: 80, categoryIds: [cat['招牌']], startTime: '19:00', endTime: '21:00' },
  { name: '金汤力特价', type: 1, rate: 85, productIds: [ids['金汤力']] },
  { name: '熟客 9 折', type: 1, rate: 90 },
  { name: '满 300 减 30', type: 2, threshold: 30000, reduce: 3000 },
  { name: '生日赠饮', type: 3, giftProductId: ids['金汤力'] }
]) must(await call('POST', '/bar/promo/create', { ...A, body }), `建优惠 ${body.name}`)
for (const body of [
  { platform: 1, type: 1, name: '双人特调', price: 9900, sort: 1, contents: ['金汤力', '莫吉托', '盐烤坚果'].map((n) => ({ qty: 1, productIds: [ids[n]] })) },
  { platform: 2, type: 1, name: '微醺两杯', price: 10800, sort: 2, contents: [{ qty: 2, productIds: [ids['金汤力'], ids['尼格罗尼'], ids['古典'], ids['三叶草俱乐部']] }] },
  { platform: 1, type: 2, name: '58 代 100', price: 5800, face: 10000, sort: 3 }
]) must(await call('POST', '/bar/groupon/create', { ...A, body }), `建团购项目 ${body.name}`)

// 五、两个员工：合伙人（十样权限全开，何吉在体验版里用的就是这种）、服务员（什么都没开）。
// 员工页建的账号第一次登录要先改密码，这里先替他们改好，模拟器里直接进首页
const mkStaff = async (nickname, positionName, perms) => {
  // 新店可能自带几个岗位：同名的直接用（写明它开了哪些），没有才建
  const have = must(await call('GET', '/bar/staff/position-list', A), '取岗位').find((x) => x.name === positionName)
  if (have) console.log(`岗位"${positionName}"店里本来就有，直接用：`, JSON.stringify(Object.fromEntries(Object.entries(have).filter(([k]) => /^can|discountFloor|gift/.test(k)))))
  const positionId = have ? have.id : await addPosition(A, positionName, perms)
  const u = 'jf' + randomBytes(5).toString('hex')
  const first = randomBytes(9).toString('base64url')
  const pass = randomBytes(9).toString('base64url')
  must(await call('POST', '/bar/staff/create', { ...A, body: { nickname, username: u, password: first, mobile: '', positionId } }), `加员工 ${nickname}`)
  const s = await barLogin(u, first)
  must(await pwd(s, first, pass), `${nickname} 改密码`)
  return { username: u, password: pass }
}
const partner = await mkStaff('小周', '合伙人', { canVoid: true, canGift: true, canRefund: true, canShift: true, canSeeSales: true, canSeeBooks: true, canPromo: true, canAdmin: true, giftLimited: false, discountFloor: 10 })
const waiter = await mkStaff('阿杰', '服务员', {})

const file = OUT.replace(/\/$/, '') + '/shop.json'
writeFileSync(file, JSON.stringify({ tenantId, name: NAME, username, password, partner, waiter, ids }))
chmodSync(file, 0o600)
console.log('临时测试店建好了：', NAME, '编号', tenantId, '；账号写在', file)
