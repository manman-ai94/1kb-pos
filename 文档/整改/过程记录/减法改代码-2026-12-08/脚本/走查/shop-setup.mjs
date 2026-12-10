// 建一家临时测试店（在模拟器里补验面板按钮用），灌酒单和桌台，账号存在临时文件里（验完删店）
import { writeFileSync } from 'node:fs'
import { call, createShops, setModules, addStaff } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const ok = (r, what) => { if (r.code !== 0) throw new Error(what + '失败：' + r.code + ' ' + r.msg); return r.data }
const ctx = await createShops(['A'], '小程序走查店')
const A = ctx.shops.A
await setModules(ctx.root, A, ['wine', 'perf', 'output', 'ledger', 'promo', 'digest'])
const areaId = ok(await call('POST', '/bar/area/create', { ...A, body: { name: '大厅' } }), '建区域')
ok(await call('POST', '/bar/table/batch-create', { ...A, body: { areaId, prefix: 'A', start: 1, count: 6, seats: 4 } }), '建桌台')
const cat1 = ok(await call('POST', '/bar/category/create', { ...A, body: { name: '招牌' } }), '建分类')
const cat2 = ok(await call('POST', '/bar/category/create', { ...A, body: { name: '威士忌' } }), '建分类')
const mk = async (body) => ok(await call('POST', '/bar/product/create', { ...A, body }), '建酒款')
const ids = {}
ids.gt = await mk({ categoryId: cat1, name: '金汤力', price: 6800, picUrl: '/demo/gt.jpg', specs: [{ name: '冰量', options: [{ name: '正常冰' }, { name: '少冰' }] }] })
ids.old = await mk({ categoryId: cat1, name: '古典', price: 7800 })
ids.nut = await mk({ categoryId: cat1, name: '盐烤坚果', price: 2800 })
ids.mac = await mk({ categoryId: cat2, name: '麦卡伦 12 年', price: 128000 })
// 店员阿杰：能退单、能赠送（不限额），别的都不开
const staff = await addStaff(A, '阿杰', { canVoid: true, canGift: true })
writeFileSync(new URL('./shop.json', import.meta.url), JSON.stringify({ tenantId: A.tenantId, name: A.name, username: A.username, password: A.password, staffUser: staff.username, staffPass: staff.password, rootTenant: ctx.root.tenantId, ids }))
console.log('临时测试店建好了：', A.name, '编号', A.tenantId)
