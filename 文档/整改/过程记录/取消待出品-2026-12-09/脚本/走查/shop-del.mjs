// 删掉走查用的临时测试店（先核对名字）
import { readFileSync } from 'node:fs'
import { loadEnv, call, login } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const shop = JSON.parse(readFileSync(new URL('./shop.json', import.meta.url), 'utf8'))
const env = loadEnv()
const t = await call('GET', '/system/tenant/get-id-by-name', { query: { name: env.BARPOS_ADMIN_TENANT } })
const root = { tenantId: t.data, token: await login(t.data, env.BARPOS_ADMIN_USER, env.BARPOS_ADMIN_PASSWORD) }
const g = await call('GET', '/system/tenant/get', { ...root, query: { id: shop.tenantId } })
const name = g.data && g.data.name
if (!name || !name.startsWith('小程序走查店')) { console.log('名字对不上，不删：', name); process.exit(0) }
const d = await call('DELETE', '/system/tenant/delete', { ...root, query: { id: shop.tenantId } })
console.log('删除', name, '→', d.code, d.msg || '')
