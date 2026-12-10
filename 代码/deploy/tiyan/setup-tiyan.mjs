// 体验环境（服务器上给何吉试用的那一套）建好库、后端第一次启动以后跑一次，在对外开放之前：
//   换掉平台管理员的公开默认密码 → 核对底座的演示店铺、演示账号都清干净了 → 建"店铺"套餐 → 建两家演示店。
// 跟 scripts/setup-local.mjs 是同一类事，区别：
//   不开"模拟顾客已付"；不连数据库（库在服务器的容器里，库里要改的 clean-base.sql 在后端启动之前已经改过）；
//   平台管理员的密码写进 代码/.env.tiyan，店铺的账号写进 代码/体验环境账号.md（两个文件都不进版本库）。这个脚本不打印任何密码。
// 跑法（在 代码/ 里）：bash deploy/tiyan/tunnel.sh node deploy/tiyan/setup-tiyan.mjs
//   第一次跑要多带一个变量 TIYAN_FIRST_PASSWORD：底座公开的默认密码，只用来登进去改密码，改完就作废。
// 可以重复跑：做过的步骤会跳过。
import { readFileSync, writeFileSync, existsSync } from 'node:fs'
import { randomBytes } from 'node:crypto'
import { call, barLogin, BASE } from '../../tests/lib.mjs'

const envPath = process.env.BARPOS_ENV_FILE || ''
const accountsPath = process.env.BARPOS_ACCOUNTS || ''
// 保险：只许对着体验环境跑。三个变量由 tunnel.sh 带上；直接 node 这个文件、或者指到了本机后端，都在这里停下
if (!process.env.BARPOS_API || /:48080(\/|$)/.test(BASE)) throw new Error('这个脚本只对着体验环境跑：用 bash deploy/tiyan/tunnel.sh node deploy/tiyan/setup-tiyan.mjs')
if (!/\.env\.tiyan$/.test(envPath) || !/体验环境账号\.md$/.test(accountsPath)) throw new Error('BARPOS_ENV_FILE、BARPOS_ACCOUNTS 没指到体验环境的两个文件：用 tunnel.sh 跑')

const PLATFORM = '平台'
const ADMIN = 'admin'
// 底座的密码最长 16 位。12 个随机字节写成 16 个字符（大小写字母、数字、-、_）
const newPassword = () => randomBytes(12).toString('base64url')

function readEnv() {
  const env = {}
  if (!existsSync(envPath)) return env
  for (const line of readFileSync(envPath, 'utf8').split('\n')) {
    const m = line.match(/^([A-Z0-9_]+)=(.*)$/)
    if (m) env[m[1]] = m[2]
  }
  return env
}
// value 传 null 就是删掉这一行
function setEnv(key, value) {
  let text = existsSync(envPath) ? readFileSync(envPath, 'utf8') : '# 体验环境的平台管理员账号，setup-tiyan.mjs 写的。不进版本库，不要发给别人。\n'
  const has = new RegExp(`^${key}=.*$`, 'm')
  if (value == null) text = text.replace(new RegExp(`^${key}=.*\\n?`, 'm'), '')
  else text = has.test(text) ? text.replace(has, `${key}=${value}`) : text.replace(/\n*$/, '\n') + `${key}=${value}\n`
  writeFileSync(envPath, text, { mode: 0o600 })
}
function must(r, what) {
  if (r.code !== 0) throw new Error(`${what}失败：${r.code} ${r.msg}`)
  return r.data
}
async function tryLogin(tenantId, username, password) {
  const r = await call('POST', '/system/auth/login', { tenantId, body: { username, password } })
  return r.code === 0 ? r.data.accessToken : null
}

let env = readEnv()
if (env.BARPOS_ADMIN_TENANT !== PLATFORM) setEnv('BARPOS_ADMIN_TENANT', PLATFORM)
if (env.BARPOS_ADMIN_USER !== ADMIN) setEnv('BARPOS_ADMIN_USER', ADMIN)

// 1. 找到平台那一条
const rootId = must(await call('GET', '/system/tenant/get-id-by-name', { query: { name: PLATFORM } }), '找平台')
if (!rootId) throw new Error('库里没有叫"平台"的那一条：服务器上的 init-db.sh（里面的 clean-base.sql）跑过没有？')

// 2. 平台管理员的密码：底座的默认密码是公开的，换成随机的。
//    新密码先记进文件再去改：改成了、回包却丢了，下次跑还认得出来，不会出现"改掉了但谁也不知道新密码"
env = readEnv()
if (env.BARPOS_ADMIN_PASSWORD_CHANGED !== '1') {
  let next = env.BARPOS_ADMIN_PASSWORD_NEXT
  if (!next) { next = newPassword(); setEnv('BARPOS_ADMIN_PASSWORD_NEXT', next) }
  if (!(await tryLogin(rootId, ADMIN, next))) {
    const first = process.env.TIYAN_FIRST_PASSWORD
    if (!first) throw new Error('第一次跑要带上 TIYAN_FIRST_PASSWORD（底座公开的默认密码），用来登进去把它改掉')
    const token = await tryLogin(rootId, ADMIN, first)
    if (!token) throw new Error('用默认密码登不上平台管理员：密码不对，或者已经被改过了')
    must(await call('PUT', '/system/user/profile/update-password', { token, tenantId: rootId, body: { oldPassword: first, newPassword: next } }), '改平台管理员密码')
    if (await tryLogin(rootId, ADMIN, first)) throw new Error('改完以后默认密码居然还能登录，停下来查')
  }
  setEnv('BARPOS_ADMIN_PASSWORD', next)
  setEnv('BARPOS_ADMIN_PASSWORD_CHANGED', '1')
  setEnv('BARPOS_ADMIN_PASSWORD_NEXT', null)
  console.log('平台管理员的密码换成了随机的，存在 代码/.env.tiyan 里')
}
env = readEnv()
const token = await tryLogin(rootId, ADMIN, env.BARPOS_ADMIN_PASSWORD)
if (!token) throw new Error('用 .env.tiyan 里记的密码登不上平台管理员')
const auth = { token, tenantId: rootId }

// 3. 核对：底座自带的演示店铺、演示账号、演示套餐都不在了（clean-base.sql 清的）。还在就停下，不往下建店
const SHOPS = [
  { name: '二楼酒馆', contactName: '陈老板', username: 'erlou' },
  { name: '夜航船', contactName: '刘老板', username: 'yehang' },
  // 2026-12-10 加的第三家：照 Gemini 原型的演示数据造的镜像店（建店、灌数据见 setup-mirror.mjs）。这里列上，下面核对"有没有不认识的店"才不会把它当成外来的
  { name: '夜航船酒馆', contactName: '镜像店', username: 'yehangchuan' }
]
const SHOP_PACKAGE = '店铺'
const tenants = must(await call('GET', '/system/tenant/page', { ...auth, query: { pageNo: 1, pageSize: 100 } }), '取店铺名单').list
const strangeShops = tenants.filter((t) => t.id !== rootId && !SHOPS.some((s) => s.name === t.name))
if (strangeShops.length) throw new Error('库里有不认识的店铺：' + strangeShops.map((t) => t.name).join('、'))
const users = must(await call('GET', '/system/user/page', { ...auth, query: { pageNo: 1, pageSize: 100 } }), '取平台的账号名单')
const strangeUsers = users.list.filter((u) => u.username !== ADMIN)
if (strangeUsers.length) throw new Error('平台下面除了 admin 还有别的账号：' + strangeUsers.map((u) => u.username).join('、'))
const packages = must(await call('GET', '/system/tenant-package/page', { ...auth, query: { pageNo: 1, pageSize: 100 } }), '取套餐').list
const strangePackages = packages.filter((p) => p.name !== SHOP_PACKAGE)
if (strangePackages.length) throw new Error('库里有不认识的套餐：' + strangePackages.map((p) => p.name).join('、'))
console.log(`核对过了：店铺只有平台${tenants.length > 1 ? '和我们建的 ' + (tenants.length - 1) + ' 家' : ''}，平台下面只有 admin 一个账号，没有底座的演示套餐`)

// 4. 建店用的那一套权限："店铺"，一个底座菜单都不放（为什么，见 scripts/setup-local.mjs 第 3b 步的注释）
let packageId = packages.find((p) => p.name === SHOP_PACKAGE)?.id
if (packageId) {
  if (packages.find((p) => p.name === SHOP_PACKAGE).status !== 0) throw new Error('"店铺"套餐是停用的')
} else {
  packageId = must(await call('POST', '/system/tenant-package/create', {
    ...auth,
    body: { name: SHOP_PACKAGE, status: 0, remark: '1Kb 店铺用。店铺后台、商家端只调酒吧自己的接口，按店主角色和岗位查权限，用不着底座的菜单权限，所以一个都不放', menuIds: [] }
  }), '建"店铺"套餐')
  console.log('建好了"店铺"套餐（建店都用它）')
}

// 5. 两家演示店。每建好一家马上把账号记进文件
const HEAD = `# 体验环境账号

给何吉在小程序里试用的那一套（接口地址 https://pos.1kb2027.com）。密码都是随机生成的，只在体验环境里有效。
这个文件不进版本库。要给谁用哪个账号，单独把那一行的账号和密码发给他，不要整份转发。
平台管理员的账号不在这里，在 代码/.env.tiyan 里（建店、开通模块才用得着，不给别人）。

| 店铺名 | 账号 | 密码 | 身份 |
| --- | --- | --- | --- |
`
if (!existsSync(accountsPath)) writeFileSync(accountsPath, HEAD, { mode: 0o600 })
const recorded = (name) => readFileSync(accountsPath, 'utf8').split('\n').some((l) => l.startsWith(`| ${name} |`))
for (const s of SHOPS) {
  const exists = must(await call('GET', '/system/tenant/get-id-by-name', { query: { name: s.name } }), '查店铺')
  if (exists) {
    if (!recorded(s.name)) throw new Error(`${s.name}已经建过了，可账号文件里没有它那一行：店主的密码没记下来，要到平台上给它重设`)
    continue
  }
  const password = newPassword()
  must(await call('POST', '/system/tenant/create', {
    ...auth,
    body: { name: s.name, contactName: s.contactName, status: 0, packageId, expireTime: Date.now() + 365 * 24 * 3600 * 1000, accountCount: 20, username: s.username, password }
  }), `建店 ${s.name}`)
  writeFileSync(accountsPath, readFileSync(accountsPath, 'utf8').replace(/\n*$/, '\n') + `| ${s.name} | ${s.username} | ${password} | 这家店的店主 |\n`, { mode: 0o600 })
  console.log('建好演示店铺：' + s.name + '，账号记进了 代码/体验环境账号.md')
}

// 6. 最后试一下：两家店的店主用我们自己的登录接口（只填账号和密码）登得上
for (const s of SHOPS) {
  const row = readFileSync(accountsPath, 'utf8').split('\n').find((l) => l.startsWith(`| ${s.name} |`))
  const [, , username, password] = row.split('|').map((x) => x.trim())
  const me = await barLogin(username, password)
  console.log(`${s.name}的店主登得上（店铺编号 ${me.tenantId}）`)
}
console.log('完成')
