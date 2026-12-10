// 在体验环境的二楼酒馆里加一个给人体验用的账号：岗位"合伙人"（十样权限全开）。全程不打印密码。
// 2026-12-08 写的：用户在手机上进了体验版，要一个自己定账号名和密码的账号（Jones）；当天又给何吉加了一个（heji）。
//
// 用法（在 代码/ 里），两种：
//   node deploy/tiyan/add-account.mjs <账号> <放密码的文件> [显示的名字] [说明] [--record]
//       密码是指定的。放密码的文件里只有一行，就是密码（6 到 16 位）；脚本只读它、不打印；用完自己把那个文件删掉。
//       不带 --record：不记进账号文件（本人自己用的密码，比如 Jones）。
//       带 --record：也记进 代码/体验环境账号.md 的表里（定给别人用的演示密码，比如 heji；记了自查才登得上这一行）
//   node deploy/tiyan/add-account.mjs <账号> --gen [显示的名字] [记在账号文件里的说明]
//       密码由脚本随机出（8 位小写字母加数字，去掉了容易看错的 0 o 1 l i），记进 代码/体验环境账号.md 的表里，不打印。
//       表里已经有这个账号、记的密码也登得上，就什么都不改
//   显示的名字不填就用账号名（单上"谁开的台、谁点的单"显示的是它）。
//
// 怎么做的（走的是小程序同一条路 https://pos.1kb2027.com，用店主 erlou 的身份，店主的密码从 代码/体验环境账号.md 读）：
// - 没有"合伙人"这个岗位就建一个，十样权限全开；已经有、但开关不是全开的，停下来不动
// - 账号不存在：先用一个随机的临时密码建，再用这个账号自己登录、改成要的密码（这样第一次登录不会被要求先改密码）
// - 账号已经在了（比如上次跑到一半断了）：要的密码登得上就不再改；登不上就由店主重设一个临时密码，再照上面改
// - 最后验一遍：登得上、不用先改密码、是二楼酒馆、权限全开
// - 演示用的那几个账号（erlou、xiaozhou、ajie、laowang）不让用这个脚本动
// - 要改账号文件时，先把它备份到 备份/（那个文件夹不进版本库）
//
// 这种账号做不了的，只有店主才能做的三件：房租工资这类固定开销、门店设置、改提成规则。
//
// 要留意：体验环境对外是通的，登录现在没有验证码、也没有失败次数限制。本人自己定的短密码只适合演示数据。
import { readFileSync, writeFileSync, mkdirSync, copyFileSync } from 'node:fs'
import { randomBytes, randomInt } from 'node:crypto'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import https from 'node:https'

const HOST = 'pos.1kb2027.com'
const API = '/admin-api'
// 默认加在二楼酒馆。要加在别的店：带上 TIYAN_SHOP（店名）和 TIYAN_OWNER（那家店店主的账号，密码照样从账号文件读），
// 比如 TIYAN_SHOP=夜航船酒馆 TIYAN_OWNER=yehangchuan node deploy/tiyan/add-account.mjs jones2 --gen Jones
const SHOP = process.env.TIYAN_SHOP || '二楼酒馆'
const OWNER = process.env.TIYAN_OWNER || 'erlou'
const POSITION = '合伙人'
const DEMO = ['erlou', 'xiaozhou', 'ajie', 'laowang', 'yehang', 'yehangchuan']
const here = dirname(fileURLToPath(import.meta.url))
const ROOT = join(here, '..', '..', '..')
const ACCOUNTS = join(here, '..', '..', '体验环境账号.md')

const stop = (msg) => { console.log(msg); process.exit(1) }
const argv = process.argv.slice(2)
const RECORD = argv.includes('--record')
const [account, pwArg, nickArg, noteArg] = argv.filter((a) => a !== '--record')
if (!account || !pwArg) stop('用法：node deploy/tiyan/add-account.mjs <账号> <放密码的文件 或 --gen> [显示的名字] [说明] [--record]')
if (!/^[a-zA-Z0-9]{4,30}$/.test(account)) stop('账号要 4 到 30 位的字母或数字。没动任何东西')
if (DEMO.includes(account.toLowerCase())) stop('这是演示用的账号，不用这个脚本动。没动任何东西')
const GEN = pwArg === '--gen'
// 要不要把密码记进账号文件的表里：随机出的一定记；指定的带了 --record 才记
const WRITE = GEN || RECORD
const nickname = (nickArg || account).trim()
if (!nickname || nickname.length > 20) stop('显示的名字最多 20 个字。没动任何东西')
if (/[|\n]/.test(nickname + (noteArg || ''))) stop('显示的名字、说明里不能带竖线和换行。没动任何东西')

// 随机出一个好输的密码：8 位，31 个字符里挑，至少两个字母、两个数字
const ALPHABET = 'abcdefghjkmnpqrstuvwxyz23456789'
const gen = () => {
  for (;;) {
    const s = Array.from({ length: 8 }, () => ALPHABET[randomInt(ALPHABET.length)]).join('')
    if (s.replace(/[^0-9]/g, '').length >= 2 && s.replace(/[0-9]/g, '').length >= 2) return s
  }
}

// 账号文件：店主那一行、这个账号那一行（有的话）
const cells = (l) => l.split('|').map((s) => s.trim())
const lines = readFileSync(ACCOUNTS, 'utf8').split('\n')
const tableIdx = lines.map((l, i) => i).filter((i) => lines[i].startsWith('| '))
const ownerRow = tableIdx.map((i) => cells(lines[i])).find((c) => c[1] === SHOP && c[2] === OWNER)
if (!ownerRow) stop(`账号文件里没找到${SHOP}的 ${OWNER}。没动任何东西`)
const mineIdx = tableIdx.filter((i) => { const c = cells(lines[i]); return c[1] === SHOP && c[2].toLowerCase() === account.toLowerCase() })
if (mineIdx.length > 1) stop(`账号文件里${SHOP}的 ${account} 有 ${mineIdx.length} 行，要最多一行。没动任何东西`)
const recorded = mineIdx.length ? cells(lines[mineIdx[0]])[3] : ''

let target = ''
if (GEN) {
  target = recorded || gen()
} else {
  try { target = readFileSync(pwArg, 'utf8').replace(/[\r\n]+$/, '') } catch { stop('放密码的文件读不到。没动任何东西') }
}
if (target.length < 6 || target.length > 16 || /\s/.test(target)) stop('密码要 6 到 16 位、中间不带空格。没动任何东西')

const call = (method, path, { body, headers = {} } = {}) => new Promise((resolve) => {
  const text = body === undefined ? '' : JSON.stringify(body)
  const h = { ...headers }
  if (text) { h['Content-Type'] = 'application/json'; h['Content-Length'] = Buffer.byteLength(text) }
  const r = https.request({ host: HOST, path: API + path, method, timeout: 25000, headers: h }, (res) => {
    let out = ''
    res.setEncoding('utf8')
    res.on('data', (d) => { if (out.length < 1000000) out += d })
    res.on('end', () => { try { resolve(JSON.parse(out)) } catch { resolve({ code: -1, msg: 'HTTP ' + res.statusCode }) } })
  })
  r.on('timeout', () => r.destroy(new Error('超时')))
  r.on('error', (e) => resolve({ code: -2, msg: '连不上：' + e.message }))
  if (text) r.write(text)
  r.end()
})
const login = (username, password) => call('POST', '/bar/auth/login', { body: { username, password } })
const headOf = (d) => ({ Authorization: 'Bearer ' + d.accessToken, 'tenant-id': String(d.tenantId) })
const say = (r) => `${r.code} ${r.msg || ''}`.trim()

// 一、店主登录
const o = await login(OWNER, ownerRow[3])
if (o.code !== 0) stop(`店主登不上（${say(o)}）。没动任何东西`)
const boss = headOf(o.data)

// 二、岗位"合伙人"：十样权限全开
const SWITCHES = ['canVoid', 'canGift', 'canRefund', 'canShift', 'canSeeSales', 'canSeeBooks', 'canPromo', 'canAdmin']
const FULL = { giftLimited: false, discountFloor: 10 }
for (const k of SWITCHES) FULL[k] = true
const isFull = (p) => SWITCHES.every((k) => p[k] === true) && p.giftLimited !== true && p.discountFloor === 10
const pl = await call('GET', '/bar/staff/position-list', { headers: boss })
if (pl.code !== 0) stop(`取岗位没成（${say(pl)}）。没动任何东西`)
let position = pl.data.find((p) => p.name === POSITION)
if (position && !isFull(position)) stop(`已经有"${POSITION}"这个岗位，但开关不是全开的。没动任何东西，先看看是谁改的`)
if (position) {
  console.log(`岗位"${POSITION}"已经有了，照用`)
} else {
  const c = await call('POST', '/bar/staff/position-create', { headers: boss, body: { name: POSITION, ...FULL } })
  if (c.code !== 0) stop(`建岗位没成（${say(c)}）。没动任何东西`)
  position = { id: c.data, name: POSITION }
  console.log(`建了岗位"${POSITION}"：十样权限全开`)
}

// 三、账号：没有就建，有了就看要的密码登不登得上
const sl = await call('GET', '/bar/staff/list', { headers: boss })
if (sl.code !== 0) stop(`取员工没成（${say(sl)}）。账号没动`)
const exist = sl.data.find((u) => String(u.username).toLowerCase() === account.toLowerCase())
const name = exist ? exist.username : account
const first = randomBytes(9).toString('base64url')
let needChange = true
if (!exist) {
  const body = { nickname, username: account, password: first, mobile: '', positionId: position.id }
  const c = await call('POST', '/bar/staff/create', { headers: boss, body })
  if (c.code !== 0) stop(`建账号没成（${say(c)}）。账号没建`)
  console.log(`建了账号 ${account}（显示成"${nickname}"），岗位"${POSITION}"`)
} else {
  if (exist.owner) stop('这个账号是店主，不用这个脚本动。没动任何东西')
  const t = await login(name, target)
  const fine = t.code === 0 && !t.data.mustChangePassword
  const body = { userId: exist.userId, nickname: exist.nickname, mobile: exist.mobile || '', positionId: position.id }
  if (fine && exist.positionId === position.id) {
    needChange = false
    console.log(`账号 ${name} 已经在了，要的密码登得上，没再改`)
  } else if (fine) {
    needChange = false
    const u = await call('POST', '/bar/staff/update', { headers: boss, body })
    if (u.code !== 0) stop(`账号 ${name} 已经在了，换到"${POSITION}"没成（${say(u)}）`)
    console.log(`账号 ${name} 已经在了，要的密码登得上；岗位换成了"${POSITION}"`)
  } else {
    // 账号文件里记的那个登不上了：换一个新的，免得跟旧的搞混
    if (GEN && recorded) target = gen()
    const u = await call('POST', '/bar/staff/update', { headers: boss, body: { ...body, password: first } })
    if (u.code !== 0) stop(`账号 ${name} 已经在了，重设密码没成（${say(u)}）`)
    console.log(`账号 ${name} 已经在了：由店主重设了一次密码，岗位"${POSITION}"`)
  }
}

// 四、用这个账号自己登录，把临时密码改成要的
const again = '账号在，密码还是临时的那个（谁都不知道），再跑一遍这个脚本就行'
if (needChange) {
  const a = await login(name, first)
  if (a.code !== 0) stop(`用临时密码登不上（${say(a)}）。${again}`)
  const body = { oldPassword: first, newPassword: target }
  const c = await call('POST', '/bar/auth/password', { headers: headOf(a.data), body })
  if (c.code !== 0) stop(`改成要的密码没成（${say(c)}）。${again}`)
}

// 五、密码记进账号文件（先备份）。指定的密码不带 --record 就不记
if (WRITE && recorded !== target) {
  const now = new Date()
  const pad = (n) => String(n).padStart(2, '0')
  const stamp = `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}-${pad(now.getHours())}${pad(now.getMinutes())}${pad(now.getSeconds())}`
  const bakDir = join(ROOT, '备份', `体验环境账号-加账号前-${stamp}`)
  mkdirSync(bakDir, { recursive: true })
  copyFileSync(ACCOUNTS, join(bakDir, '体验环境账号.md'))
  // 说明没给：表里原来有这一行就沿用它的说明
  const oldNote = mineIdx.length ? cells(lines[mineIdx[0]])[4] : ''
  const note = (noteArg || oldNote || `${nickname}体验用的账号（岗位"${POSITION}"，十样权限全开）`).trim()
  const row = `| ${SHOP} | ${name} | ${target} | ${note} |`
  const next = [...lines]
  if (mineIdx.length) next[mineIdx[0]] = row
  else next.splice(tableIdx[tableIdx.length - 1] + 1, 0, row)
  writeFileSync(ACCOUNTS, next.join('\n'))
  console.log(`密码记进了 代码/体验环境账号.md 的表里（${mineIdx.length ? '换掉了原来那一行' : '加了一行'}）；改之前的在 备份/体验环境账号-加账号前-${stamp}/`)
}

// 六、验一遍
const mark = (ok) => (ok ? '对' : '【不对】')
let bad = 0
const check = (ok, text) => { if (!ok) bad++; console.log(`  ${mark(ok)} ${text}`) }
if (WRITE) {
  const again2 = readFileSync(ACCOUNTS, 'utf8').split('\n').filter((l) => l.startsWith('| ')).map(cells)
    .filter((c) => c[1] === SHOP && c[2] === name)
  check(again2.length === 1 && again2[0][3] === target, '账号文件的表里有这个账号，正好一行，记的就是现在的密码')
}
const v = await login(name, target)
check(v.code === 0, `${WRITE ? '账号文件里记的' : '指定的'}密码登得上（${say(v)}）`)
if (v.code !== 0) process.exit(1)
check(!v.data.mustChangePassword, '登录以后不用先改密码')
const me = await call('GET', '/bar/shop/me', { headers: headOf(v.data) })
check(me.code === 0, `取得到"我是谁"（${say(me)}）`)
if (me.code === 0) {
  const d = me.data
  const p = d.perms || {}
  const off = SWITCHES.filter((k) => p[k] !== true)
  check(d.shopName === SHOP, `是${SHOP}的账号（${d.shopName}）`)
  check(d.nickname === (exist ? exist.nickname : nickname), `显示的名字：${d.nickname}`)
  check(d.owner === false, `不是店主（店主还是 ${OWNER}）`)
  check(p.positionName === POSITION, `岗位：${p.positionName}`)
  check(off.length === 0, `八样开关全开${off.length ? '（没开的：' + off.join('、') + '）' : ''}`)
  check(p.giftCap == null, '每班赠送不限额')
  check(p.discountFloor === 10, `整单优惠不限（${p.discountFloor}）`)
  console.log(`  这家店开着的模块：${(d.modules || []).join('、') || '没有'}`)
}
const lower = name.toLowerCase()
if (lower !== name) {
  const l = await login(lower, target)
  console.log(`  账号名全小写（${lower}）${l.code === 0 ? '也登得上：账号名不分大小写' : '登不上：账号名要照着大小写输'}（${say(l)}）`)
}
const w = await login(name, target + 'x')
check(w.code !== 0, `密码多输一位登不上（${say(w)}）`)
console.log(bad ? `有 ${bad} 条不对` : `${SHOP}的 ${name} 建好了，全部都对`)
if (bad) process.exit(1)
