// 删掉减法稿用的临时测试店（先核对编号和名字都对得上）。
// 用法：node del.mjs <放 shop.json 的文件夹>
import { readFileSync } from 'node:fs'
import { loadEnv, call, login } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const OUT = process.argv[2]
const shop = JSON.parse(readFileSync(OUT.replace(/\/$/, '') + '/shop.json', 'utf8'))
const env = loadEnv()
const t = await call('GET', '/system/tenant/get-id-by-name', { query: { name: env.BARPOS_ADMIN_TENANT } })
const root = { tenantId: t.data, token: await login(t.data, env.BARPOS_ADMIN_USER, env.BARPOS_ADMIN_PASSWORD) }
const g = await call('GET', '/system/tenant/get', { ...root, query: { id: shop.tenantId } })
const name = g.data && g.data.name
if (name !== '二楼小酒馆' || name !== shop.name) { console.log('名字对不上，不删：', name); process.exit(0) }
const d = await call('DELETE', '/system/tenant/delete', { ...root, query: { id: shop.tenantId } })
console.log('删除', name, '编号', shop.tenantId, '→', d.code, d.msg || '')
