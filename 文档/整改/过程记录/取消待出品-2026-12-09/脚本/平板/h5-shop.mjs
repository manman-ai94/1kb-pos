// 2026-12-09 取消"待出品"以后，在网页版里把平板横屏点一遍用的临时测试店（名字以"小程序走查店"开头，看完就删）。
// 用法：node h5-shop.mjs setup   建店、灌几张单；账号写进本文件夹的 shop-h5.json 和网页版根目录下的 tmp-h5-login.json（页面自己读，不经过对话）
//       node h5-shop.mjs del     删店（先核对名字），删掉那两份带账号的临时文件
// 照 新导航改代码-2026-12-08/脚本/平板/h5-shop.mjs 改的：去掉了点"出品"（下单就算出品），A3 两轮照样点，看桌上、待办里还有没有"待出品"。
import { readFileSync, writeFileSync, rmSync, existsSync } from 'node:fs'
import { randomBytes } from 'node:crypto'
import { loadEnv, call, login, createShops, setModules, addStaff, barLogin, pwd } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const HERE = new URL('./shop-h5.json', import.meta.url)
const LOGINS = ['/Users/man/酒吧收银系统/代码/app/tmp-h5-login.json']
const ok = (r, what) => { if (r.code !== 0) throw new Error(what + '失败：' + r.code + ' ' + r.msg); return r.data }
const what = process.argv[2]
if (what === 'setup') {
  const ctx = await createShops(['A'], '小程序走查店')
  const A = ctx.shops.A
  await setModules(ctx.root, A, ['wine', 'perf', 'output', 'ledger', 'promo', 'digest'])
  const post = (who, path, body) => call('POST', path, { ...who, body })
  const get = (who, path, query) => call('GET', path, { ...who, query })
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 6, seats: 4 }), '建桌台')
  const cat1 = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  const cat2 = ok(await post(A, '/bar/category/create', { name: '威士忌' }), '建分类')
  const mk = async (body) => ok(await post(A, '/bar/product/create', body), '建酒款')
  const ids = {}
  ids.gt = await mk({ categoryId: cat1, name: '金汤力', price: 6800, picUrl: '/demo/gt.jpg' })
  ids.old = await mk({ categoryId: cat1, name: '古典', price: 7800 })
  ids.nut = await mk({ categoryId: cat1, name: '盐烤坚果', price: 2800 })
  ids.mac = await mk({ categoryId: cat2, name: '麦卡伦 12 年', price: 128000 })
  const st = await addStaff(A, '阿杰', { canVoid: true, canGift: true })
  const fresh = 'Zz' + randomBytes(7).toString('base64url') + '9'
  ok(await pwd(st, st.password, fresh), '店员设新密码')
  const O = await barLogin(A.username, A.password)
  const S = await barLogin(st.username, fresh)
  const tables = ok(await get(O, '/bar/table/list'), '桌台')
  const T = (no) => tables.find((t) => t.no === no).id
  // A1：一轮（下单就算出品）
  const a1 = ok(await post(O, '/bar/order/open', { tableId: T('A1'), guests: 2 }), '开台 A1')
  ok(await post(O, '/bar/order/place', { orderId: a1, items: [{ productId: ids.gt, quantity: 1 }, { productId: ids.old, quantity: 1 }] }), '点单')
  // A2：整瓶，现金收齐（结清没清台）
  const a2 = ok(await post(O, '/bar/order/open', { tableId: T('A2'), guests: 4 }), '开台 A2')
  ok(await post(O, '/bar/order/place', { orderId: a2, items: [{ productId: ids.mac, quantity: 1 }] }), '点单')
  ok(await post(O, '/bar/pay/pay', { orderId: a2, method: 3, amount: 128000 }), '收现金')
  // A3：店员点的两轮
  const a3 = ok(await post(S, '/bar/order/open', { tableId: T('A3'), guests: 3 }), '开台 A3')
  ok(await post(S, '/bar/order/place', { orderId: a3, items: [{ productId: ids.gt, quantity: 2 }] }), '点单')
  ok(await post(S, '/bar/order/place', { orderId: a3, items: [{ productId: ids.nut, quantity: 1 }] }), '加单')
  // 存酒一瓶、记一笔开销
  ok(await post(O, '/bar/wine/store', { customerName: '王先生', customerPhone: '13800006621', productName: '麦卡伦 12 年', remain: 50, count: 1, days: 30 }), '存酒')
  ok(await post(O, '/bar/ledger/expense-add', { amount: 8600, category: 2, note: '冰块' }), '记一笔')
  writeFileSync(HERE, JSON.stringify({ tenantId: A.tenantId, name: A.name, username: A.username, password: A.password, staffUser: st.username, staffPass: fresh, ids }))
  for (const f of LOGINS) writeFileSync(f, JSON.stringify({ owner: { u: A.username, p: A.password }, staff: { u: st.username, p: fresh } }))
  const pend = ok(await get(O, '/bar/order/pending-batches'), '待出品')
  console.log('建好了：', A.name, '编号', A.tenantId, '；A1 一轮，A2 已结清没清台，A3 两轮；后端待出品', pend.length, '轮')
} else if (what === 'del') {
  const shop = JSON.parse(readFileSync(HERE, 'utf8'))
  const env = loadEnv()
  const t = await call('GET', '/system/tenant/get-id-by-name', { query: { name: env.BARPOS_ADMIN_TENANT } })
  const root = { tenantId: t.data, token: await login(t.data, env.BARPOS_ADMIN_USER, env.BARPOS_ADMIN_PASSWORD) }
  const g = await call('GET', '/system/tenant/get', { ...root, query: { id: shop.tenantId } })
  const name = g.data && g.data.name
  if (!name || !name.startsWith('小程序走查店')) { console.log('名字对不上，不删：', name) } else {
    const r = await call('DELETE', '/system/tenant/delete', { ...root, query: { id: shop.tenantId } })
    console.log('删除', name, '→', r.code, r.msg || '')
  }
  for (const f of [...LOGINS, HERE]) if (existsSync(f)) rmSync(f)
  console.log('带账号的临时文件删了')
} else console.log('用法：node h5-shop.mjs setup | del')
