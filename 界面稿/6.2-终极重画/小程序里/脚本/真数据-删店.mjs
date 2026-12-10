// 删掉 真数据-建店.mjs 建的临时测试店（先核对名字）。用法（在 代码/ 里）：node <本文件> <放账号的临时文件>
import { readFileSync } from 'node:fs'
import { loadEnv, call, login } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const shop = JSON.parse(readFileSync(process.argv[2], 'utf8'))
const env = loadEnv()
const t = await call('GET', '/system/tenant/get-id-by-name', { query: { name: env.BARPOS_ADMIN_TENANT } })
const root = { tenantId: t.data, token: await login(t.data, env.BARPOS_ADMIN_USER, env.BARPOS_ADMIN_PASSWORD) }
const g = await call('GET', '/system/tenant/get', { ...root, query: { id: shop.tenantId } })
const name = g.data && g.data.name
// 镜像店-建店.mjs 建的店名字以 夜航船酒馆A- 开头，也归这里删
if (!name || !(name.startsWith('小程序走查店') || name.startsWith('夜航船酒馆A-'))) { console.log('名字对不上，不删：', name); process.exit(0) }
const d = await call('DELETE', '/system/tenant/delete', { ...root, query: { id: shop.tenantId } })
console.log('删除', name, '→', d.code, d.msg || '')
const all = await call('GET', '/system/tenant/page', { ...root, query: { pageNo: 1, pageSize: 50 } })
console.log('还在的店：', (all.data.list || []).map((x) => x.id + ' ' + x.name).join('，'))
