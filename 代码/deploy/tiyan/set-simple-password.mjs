// 给体验环境里的一个演示账号换一个好输的密码（6 位数字），记进 代码/体验环境账号.md。全程不打印密码。
// 2026-12-08 写的：用户在手机上进了体验版，要一个"非常简单的账号密码"自己试。
//
// 用法（在 代码/ 里）：node deploy/tiyan/set-simple-password.mjs <账号>
//   node deploy/tiyan/set-simple-password.mjs <账号> <放密码的文件>   2026-12-10 加的：密码用指定的（用户在对话里定的），文件里只有一行；脚本只读它、不打印，用完自己删掉那个文件
//   例：node deploy/tiyan/set-simple-password.mjs erlou
//
// 怎么做的：
// - 新密码是脚本自己随机出的 6 位数字（不要全一样、连着数的那种），谁都没看过，直接写进账号文件
// - 走的是小程序同一条路：https://pos.1kb2027.com 的登录接口和"自己改密码"接口。
//   所以要账号文件里现在那个密码是对的；不对就什么都不动
// - 改之前把账号文件备份到 备份/（那个文件夹不进版本库）；新内容先存一份在备份文件夹里，
//   服务器上改成了才换进账号文件，免得半路断了、新密码丢了
// - 改完自己验一遍：新密码登得上、旧密码登不上
//
// 要留意：体验环境对外可访问；登录接口已内置失败锁定与限流（BarLoginGuard），但尚未接入图形验证码。
// 好输的弱密码只适合演示数据，装了真数据的门店严禁使用这个脚本。
import { readFileSync, writeFileSync, mkdirSync, copyFileSync, unlinkSync } from 'node:fs'
import { randomInt } from 'node:crypto'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import https from 'node:https'

const HOST = 'pos.1kb2027.com'
const API = '/admin-api'
const here = dirname(fileURLToPath(import.meta.url))
const ROOT = join(here, '..', '..', '..')
const ACCOUNTS = join(here, '..', '..', '体验环境账号.md')
const account = process.argv[2]
if (!account) { console.log('用法：node deploy/tiyan/set-simple-password.mjs <账号>'); process.exit(1) }

const post = (path, body, headers = {}) => new Promise((resolve) => {
  const text = JSON.stringify(body)
  const r = https.request({ host: HOST, path: API + path, method: 'POST', timeout: 25000,
    headers: { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(text), ...headers } }, (res) => {
    let out = ''
    res.setEncoding('utf8')
    res.on('data', (d) => { if (out.length < 4000) out += d })
    res.on('end', () => { try { resolve(JSON.parse(out)) } catch { resolve({ code: -1, msg: 'HTTP ' + res.statusCode }) } })
  })
  r.on('timeout', () => r.destroy(new Error('超时')))
  r.on('error', (e) => resolve({ code: -2, msg: '连不上：' + e.message }))
  r.write(text)
  r.end()
})
const login = (password) => post('/bar/auth/login', { username: account, password })

// 一、账号文件里找到这一行
const cells = (l) => l.split('|').map((s) => s.trim())
const lines = readFileSync(ACCOUNTS, 'utf8').split('\n')
const hits = lines.map((l, i) => [l, i]).filter(([l]) => l.startsWith('| ') && cells(l)[2] === account)
if (hits.length !== 1) { console.log(`账号文件里叫 ${account} 的有 ${hits.length} 行，要正好一行。没动任何东西`); process.exit(1) }
const idx = hits[0][1]
const [, shop, , oldPwd, note] = cells(lines[idx])

// 二、出一个 6 位数字：至少 4 个不同的数字，不是连着数上去或数下来的
const easy = () => {
  for (;;) {
    const s = String(randomInt(0, 1000000)).padStart(6, '0')
    const d = [...s].map(Number)
    const up = d.every((x, i) => i === 0 || x === d[i - 1] + 1)
    const down = d.every((x, i) => i === 0 || x === d[i - 1] - 1)
    if (new Set(d).size >= 4 && !up && !down && s !== oldPwd) return s
  }
}
// 给了放密码的文件：用指定的那个
let fixed = ''
if (process.argv[3]) {
  try { fixed = readFileSync(process.argv[3], 'utf8').replace(/[\r\n]+$/, '') } catch { console.log('放密码的文件读不到。没动任何东西'); process.exit(1) }
  if (fixed.length < 6 || fixed.length > 16 || /\s/.test(fixed)) { console.log('密码要 6 到 16 位、中间不带空格。没动任何东西'); process.exit(1) }
  if (fixed === oldPwd) {
    const t = await login(fixed)
    console.log(`${shop} 的 ${account}：已经是要的那个密码了，${t.code === 0 ? '登得上' : '【登不上】 ' + t.code + ' ' + (t.msg || '')}。没再改`)
    process.exit(t.code === 0 ? 0 : 1)
  }
}
const newPwd = fixed || easy()

// 三、备份，新内容先落在备份文件夹里
const now = new Date()
const pad = (n) => String(n).padStart(2, '0')
const stamp = `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}-${pad(now.getHours())}${pad(now.getMinutes())}${pad(now.getSeconds())}`
const day = `${pad(now.getMonth() + 1)}-${pad(now.getDate())}`
const bakDir = join(ROOT, '备份', `体验环境账号-换密码前-${stamp}`)
mkdirSync(bakDir, { recursive: true })
copyFileSync(ACCOUNTS, join(bakDir, '体验环境账号.md'))
const mark = fixed ? '用户定的统一密码' : '6 位数字'
const newNote = note.includes(mark) ? note : `${note}（密码 ${day} 换成了${mark}${fixed ? '' : '，好输'}）`
const next = [...lines]
next[idx] = `| ${shop} | ${account} | ${newPwd} | ${newNote} |`
const oldHead = '密码都是随机生成的，只在体验环境里有效。'
const newHead = `密码是随机生成的（写着"换成了${mark}"的那几行是后来换成好输的），只在体验环境里有效。`
const text = next.join('\n').replace(oldHead, newHead)
const pending = join(bakDir, '换上去的新内容.md')
writeFileSync(pending, text)

// 四、服务器上改
const a = await login(oldPwd)
if (a.code !== 0) {
  unlinkSync(pending)
  console.log(`账号文件里现在的密码登不上（${a.code} ${a.msg || ''}）。没动任何东西`)
  process.exit(1)
}
const head = { Authorization: 'Bearer ' + a.data.accessToken, 'tenant-id': String(a.data.tenantId) }
const c = await post('/bar/auth/password', { oldPassword: oldPwd, newPassword: newPwd }, head)
if (c.code !== 0) {
  unlinkSync(pending)
  console.log(`改密码没成（${c.code} ${c.msg || ''}）。服务器上和账号文件都没变`)
  process.exit(1)
}

// 五、换进账号文件，再验一遍
writeFileSync(ACCOUNTS, text)
unlinkSync(pending)
const b = await login(newPwd)
const o = await login(oldPwd)
console.log(`${shop} 的 ${account}：密码换成了${mark}，记在 代码/体验环境账号.md 这一行里`)
console.log(`  ${b.code === 0 ? '对' : '【不对】'} 新密码登得上（${b.code} ${b.msg || ''}）`)
console.log(`  ${o.code !== 0 ? '对' : '【不对】'} 旧密码登不上了（${o.code} ${o.msg || ''}）`)
console.log(`  改之前的账号文件在 备份/体验环境账号-换密码前-${stamp}/`)
if (b.code !== 0 || o.code === 0) process.exit(1)
