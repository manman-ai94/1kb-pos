// 从外面验体验环境：解析和证书对不对、只有名单上的接口进得来、绕路的写法进不来、登录和续登录走得通、原来的网站没被碰坏。
// 只看不改（会留下几条登录记录，演示店店主的登录凭证会换一对新的）。不打印密码和凭证。不用通道，直接走 https，跟小程序走的是同一条路。
// 跑法（在 代码/ 里）：node deploy/tiyan/check-outside.mjs
// 每次动过服务器上的转发配置、更新过体验环境的程序，跑一遍；里面的那份名单要跟 Caddyfile.pos 对得上。
import { readFileSync } from 'node:fs'
import { resolve4 } from 'node:dns/promises'
import https from 'node:https'
import http from 'node:http'
import tls from 'node:tls'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const HOST = 'pos.1kb2027.com'
const IP = '162.14.75.217'
const API = '/admin-api'
const here = dirname(fileURLToPath(import.meta.url))
const ACCOUNTS = process.env.BARPOS_ACCOUNTS || join(here, '..', '..', '体验环境账号.md')

let bad = 0
const ok = (pass, what, detail = '') => { if (!pass) bad++; console.log(`${pass ? '  对' : '【不对】'} ${what}${detail ? '：' + detail : ''}`) }
const agent = new https.Agent({ keepAlive: true })
// 地址原样发出去（不替我们把 .. 化简掉），这样才试得出绕路的写法
const req = (path, { method = 'GET', headers = {}, body, plain = false } = {}) => new Promise((resolve) => {
  const lib = plain ? http : https
  const r = lib.request({ host: HOST, path, method, agent: plain ? undefined : agent, timeout: 25000,
    headers: { ...(body != null ? { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(body) } : {}), ...headers } }, (res) => {
    let text = ''
    res.setEncoding('utf8')
    res.on('data', (d) => { if (text.length < 4000) text += d })
    res.on('end', () => resolve({ status: res.statusCode, text, location: res.headers.location || '' }))
  })
  r.on('timeout', () => r.destroy(new Error('超时')))
  r.on('error', (e) => resolve({ status: 0, text: '连不上：' + e.message, location: '' }))
  if (body != null) r.write(body)
  r.end()
})
const json = (r) => { try { return JSON.parse(r.text) } catch { return {} } }
const brief = (r) => `HTTP ${r.status} ${r.text.replace(/\s+/g, ' ').slice(0, 60)}`
// 转发自己挡掉的：HTTP 404，正文就是 Not Found 两个词（后端回的 404 是一段 JSON，不算）
const blocked = (r) => r.status === 404 && r.text.trim() === 'Not Found'

console.log('一、解析和证书')
{
  const ips = await resolve4(HOST).catch(() => [])
  ok(ips.length === 1 && ips[0] === IP, `${HOST} 解析到这台服务器`, ips.join('、') || '解析不到')
  const cert = await new Promise((resolve) => {
    const s = tls.connect({ host: HOST, port: 443, servername: HOST, timeout: 25000 }, () => { const c = s.getPeerCertificate(); const a = s.authorized; s.end(); resolve({ ...c, authorized: a }) })
    s.on('error', (e) => resolve({ error: e.message }))
    s.on('timeout', () => { s.destroy(); resolve({ error: '超时' }) })
  })
  if (cert.error) ok(false, 'https 证书', cert.error)
  else {
    const days = Math.floor((new Date(cert.valid_to) - new Date()) / 86400000)
    ok(cert.authorized && String(cert.subjectaltname || '').includes('DNS:' + HOST), 'https 证书是这个域名的、受信任', `${cert.issuer?.O || ''} 签发`)
    ok(days > 14, '证书离到期还有两周以上（转发程序到期前会自己续）', `还有 ${days} 天，到 ${new Date(cert.valid_to).toISOString().slice(0, 10)}`)
  }
  const r = await req(API + '/bar/auth/login', { plain: true })
  ok([301, 308].includes(r.status) && r.location.startsWith(`https://${HOST}/`), 'http 自动转到 https', `HTTP ${r.status} → ${r.location}`)
}

console.log('二、名单以外的地址进不来（转发直接回 404，到不了后端）')
for (const path of [
  '/', '/doc.html', '/swagger-ui/index.html', '/v3/api-docs', '/actuator', '/actuator/health', '/actuator/env', '/druid/index.html', '/admin/applications',
  API + '/', API + '/bar', API + '/system/auth/login', API + '/system/auth/refresh-token/x', API + '/system/tenant/get-id-by-name?name=x',
  API + '/system/user/page', API + '/system/tenant/page', API + '/system/captcha/get', API + '/infra/config/page', API + '/infra/file/upload', '/app-api/bar/x'
]) {
  const r = await req(path)
  ok(blocked(r), path, brief(r))
}

console.log('三、绕路的写法进不来（想借 /bar/ 这个开头摸到别的接口）')
for (const path of [
  API + '/bar/../system/user/page', API + '/bar/%2e%2e/system/user/page', API + '/bar/..%2fsystem/user/page', API + '/bar/%2e%2e%2finfra/config/page',
  API + '//bar/../system/user/page', API + '/bar/x/../../infra/config/page',
  API + '/bar/..;/system/user/page', API + '/bar/..;x=1/system/user/page', API + '/bar/..%3b/system/user/page', API + '/bar/%2e%2e;/system/user/page',
  API + '/bar/table;x/list', API + '/bar/..%5csystem/user/page'
]) {
  const r = await req(path)
  ok(blocked(r), path, brief(r))
}

console.log('四、名单上的走得通：登录、取数、续登录')
{
  const empty = await req(API + '/bar/auth/login', { method: 'POST', body: '{}' })
  ok(empty.status === 200 && json(empty).code === 400, '登录接口到得了后端（空着发，回"请填账号/密码"）', brief(empty))
  const noLogin = await req(API + '/bar/table/list')
  ok(noLogin.status === 200 && json(noLogin).code === 401, '没登录取桌台：被拒', brief(noLogin))
  const row = readFileSync(ACCOUNTS, 'utf8').split('\n').filter((l) => /^\| 二楼酒馆 \|/.test(l)).map((l) => l.split('|').map((s) => s.trim())).find((x) => x[2] === 'erlou')
  if (!row) ok(false, '账号文件里有二楼酒馆的店主', ACCOUNTS)
  else {
    const login = json(await req(API + '/bar/auth/login', { method: 'POST', body: JSON.stringify({ username: 'erlou', password: row[3] }) }))
    ok(login.code === 0, '二楼酒馆店主登录', `${login.code} ${login.msg || ''}`)
    if (login.code === 0) {
      const head = (token) => ({ Authorization: 'Bearer ' + token, 'tenant-id': String(login.data.tenantId) })
      const me = await req(API + '/bar/shop/me', { headers: head(login.data.accessToken) })
      ok(json(me).code === 0 && me.text.includes('二楼酒馆'), '"我是谁"取得到，是二楼酒馆', `code ${json(me).code}`)
      const tables = json(await req(API + '/bar/table/list', { headers: head(login.data.accessToken) }))
      ok(tables.code === 0 && tables.data.length > 0, '桌台取得到', `${tables.data?.length} 张`)
      // 登录凭证半小时过期，小程序靠这个接口换新的：它不在 /bar/ 下面，是名单上单独放的那一个
      const again = json(await req(API + '/system/auth/refresh-token?refreshToken=' + encodeURIComponent(login.data.refreshToken), { method: 'POST', headers: head(login.data.accessToken) }))
      ok(again.code === 0 && !!again.data?.accessToken && again.data.accessToken !== login.data.accessToken, '续登录换得到新凭证', `${again.code} ${again.msg || ''}`)
      if (again.code === 0) {
        const me2 = json(await req(API + '/bar/shop/me', { headers: head(again.data.accessToken) }))
        ok(me2.code === 0, '拿新凭证取得到数', `code ${me2.code}`)
        const old = json(await req(API + '/bar/shop/me', { headers: head(login.data.accessToken) }))
        console.log(`  注 续登录以后旧凭证${old.code === 401 ? '就作废了' : '还能用到它自己过期（code ' + old.code + '）'}`)
      }
    }
  }
}

console.log('五、服务器上原来的网站没被碰坏（旧项目清掉以后，这一节要跟着改）')
for (const url of ['https://1kb2027.com/', 'https://www.1kb2027.com/', 'https://ai.1kb2027.com/']) {
  const r = await fetch(url, { redirect: 'manual', signal: AbortSignal.timeout(25000) }).then((x) => x.status, (e) => '连不上：' + e.message)
  ok(r === 200, url, `HTTP ${r}`)
}

agent.destroy()
console.log(bad ? `\n有 ${bad} 项不对` : '\n全部都对')
process.exit(bad ? 1 : 0)
