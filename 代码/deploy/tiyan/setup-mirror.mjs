// 体验环境：建第三家店"夜航船酒馆"（照 Gemini 原型的演示数据造的镜像店），店主账号记进 代码/体验环境账号.md。全程不打印密码。
// 2026-12-10 用户定的：体验环境另开一家照原型数据的店，二楼酒馆原样留着（原来那家空的"夜航船"是自查验"两家店互相看不到"用的，也不动）。
//
// 用法（在 代码/ 里，三步）：
//   bash deploy/tiyan/tunnel.sh node deploy/tiyan/setup-mirror.mjs                                   建店、开通六个模块（建过了就跳过）
//   MIRROR_OWNER=yehangchuan bash deploy/tiyan/tunnel.sh node <界面稿/6.2-终极重画/小程序里/脚本/镜像店-建店.mjs>   往这家空店里灌原型的数据
//   TIYAN_SHOP=夜航船酒馆 TIYAN_OWNER=yehangchuan node deploy/tiyan/add-account.mjs <账号> --gen <显示的名字> <说明>   给人开体验账号
// 要改账号文件时，先把它备份到 备份/（那个文件夹不进版本库）。
import { readFileSync, writeFileSync, mkdirSync, copyFileSync } from 'node:fs'
import { randomBytes } from 'node:crypto'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { call, login, barLogin, loadEnv, setModules } from '../../tests/lib.mjs'

const NAME = '夜航船酒馆', OWNER = 'yehangchuan', PACKAGE = '店铺'
const here = dirname(fileURLToPath(import.meta.url))
const accountsPath = process.env.BARPOS_ACCOUNTS
if (!accountsPath || !process.env.BARPOS_API) throw new Error('要用 bash deploy/tiyan/tunnel.sh 带着跑（对着体验环境）')
const must = (r, what) => { if (r.code !== 0) throw new Error(what + '失败：' + r.code + ' ' + r.msg); return r.data }

const env = loadEnv()
const rootId = must(await call('GET', '/system/tenant/get-id-by-name', { query: { name: env.BARPOS_ADMIN_TENANT } }), '找平台')
const root = { tenantId: rootId, token: await login(rootId, env.BARPOS_ADMIN_USER, env.BARPOS_ADMIN_PASSWORD) }
const recorded = () => readFileSync(accountsPath, 'utf8').split('\n').map((l) => l.split('|').map((x) => x.trim())).find((c) => c[1] === NAME && c[2] === OWNER)

let tenantId = must(await call('GET', '/system/tenant/get-id-by-name', { query: { name: NAME } }), '查店铺')
if (tenantId) {
  if (!recorded()) throw new Error(`${NAME}已经建过了，可账号文件里没有店主那一行：密码没记下来，要到平台上给它重设`)
  console.log(`${NAME}已经在了（编号 ${tenantId}），不重建`)
} else {
  const packages = must(await call('GET', '/system/tenant-package/page', { ...root, query: { pageNo: 1, pageSize: 100 } }), '取套餐').list
  const pk = packages.find((p) => p.name === PACKAGE && p.status === 0)
  if (!pk) throw new Error('没有"店铺"套餐')
  const password = randomBytes(9).toString('base64url')
  // 先备份账号文件，再建店，建好马上记
  const bak = join(here, '..', '..', '..', '备份', '体验环境账号')
  mkdirSync(bak, { recursive: true })
  copyFileSync(accountsPath, join(bak, `体验环境账号-建镜像店前-${Date.now()}.md`))
  tenantId = must(await call('POST', '/system/tenant/create', {
    ...root,
    body: { name: NAME, contactName: '镜像店', status: 0, packageId: pk.id, expireTime: Date.now() + 365 * 24 * 3600 * 1000, accountCount: 30, username: OWNER, password }
  }), '建店')
  writeFileSync(accountsPath, readFileSync(accountsPath, 'utf8').replace(/\n*$/, '\n') + `| ${NAME} | ${OWNER} | ${password} | 这家店的店主（照 Gemini 原型的演示数据造的镜像店，2026-12-10 建） |\n`, { mode: 0o600 })
  console.log(`建好了 ${NAME}（编号 ${tenantId}），店主账号记进了 代码/体验环境账号.md`)
}
const row = recorded()
const me = await barLogin(row[2], row[3])
if (me.tenantId !== tenantId) throw new Error('店主登进去的不是这家店')
await setModules(root, { tenantId }, ['wine', 'perf', 'output', 'ledger', 'promo', 'digest'])
const info = must(await call('GET', '/bar/shop/me', me), '取店铺信息')
console.log(`店主登得上；开通的模块：${(info.modules || []).join('、')}`)
