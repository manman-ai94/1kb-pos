// 找"模拟器隔一阵卡一下"的证据（2026-12-08）：整套走查里两次跳转各卡了两三秒（02:26:30、02:31:33，相隔 5 分钟），
// 单独量却只要 0.15 秒。这个脚本不停地 首页 → 结账页 → 退回首页，记下每一次跳转花了多久，超过 800 毫秒的带上时间打出来。
// 不往 results.txt 里写。用法：node stall-probe.mjs <跑几秒>
import { readFileSync } from 'node:fs'
import { call, barLogin } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'
const shop = JSON.parse(readFileSync(new URL('./shop.json', import.meta.url), 'utf8'))
const A = await barLogin(shop.username, shop.password)
const mp = await connect()
const get = async (path, query) => (await call('GET', path, { ...A, query })).data
const post = (path, body) => call('POST', path, { ...A, body })
const clock = () => { const d = new Date(); const p = (n, w = 2) => String(n).padStart(w, '0'); return `${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}.${p(d.getMilliseconds(), 3)}` }
const timeTo = async (fn, max = 20000) => { const t0 = Date.now(); while (Date.now() - t0 < max) { if (await fn()) return Date.now() - t0; await sleep(40) } return -1 }
const path = async () => (await mp.page()).path
const SECS = Number(process.argv[2] || 480)
try {
  console.log(clock(), '登录：', await mp.loginWith(shop.username, shop.password)); await sleep(1200)
  const tables = await get('/bar/table/list')
  const a1 = tables.find((t) => t.no === 'A1')
  let orderId = ((await get('/bar/order/open-list')).find((o) => o.tableNo === 'A1') || {}).id
  if (!orderId) {
    const r1 = await post('/bar/order/open', { tableId: a1.id, guests: 2 })
    const r2 = await post('/bar/order/place', { orderId: r1.data, items: [{ productId: shop.ids.old, quantity: 1 }] })
    if (r1.code !== 0 || r2.code !== 0) throw new Error('开台点单失败 ' + r1.code + ' ' + r2.code)
    orderId = r1.data
  }
  await mp.go('/pages/home/index'); await sleep(800)
  const end = Date.now() + SECS * 1000
  let n = 0; const fwd = [], bwd = [], beat = []; const slow = []
  while (Date.now() < end) {
    n++
    // 心跳：不跳转，只问一句现在在哪一页
    let t0 = Date.now(); await path(); let ms = Date.now() - t0; beat.push(ms); if (ms > 800) slow.push(`${clock()} 第 ${n} 圈 问在哪一页 ${ms} 毫秒`)
    // 去结账页
    t0 = Date.now(); const at1 = clock()
    mp.wx('navigateTo', { url: '/pages/pay/index?orderId=' + orderId }).catch(() => {})
    let w = await timeTo(async () => (await path()) === 'pages/pay/index'); ms = Date.now() - t0; fwd.push(ms)
    if (w < 0 || ms > 800) { slow.push(`${at1} 第 ${n} 圈 首页 → 结账页 ${w < 0 ? '20 秒没到' : ms + ' 毫秒'}`); console.log(slow.at(-1)) }
    await sleep(700)
    // 退回首页
    t0 = Date.now(); const at2 = clock()
    mp.wx('navigateBack', {}).catch(() => {})
    w = await timeTo(async () => (await path()) === 'pages/home/index'); ms = Date.now() - t0; bwd.push(ms)
    if (w < 0 || ms > 800) { slow.push(`${at2} 第 ${n} 圈 结账页 → 首页 ${w < 0 ? '20 秒没到' : ms + ' 毫秒'}`); console.log(slow.at(-1)) }
    await sleep(700)
  }
  const stat = (a) => { const s = [...a].sort((x, y) => x - y); return `共 ${a.length} 次，中位 ${s[Math.floor(s.length / 2)]}，最慢 ${s.at(-1)}，超过 800 毫秒的 ${a.filter((x) => x > 800).length} 次` }
  console.log(clock(), '跑完。圈数', n)
  console.log('首页 → 结账页：', stat(fwd))
  console.log('结账页 → 首页：', stat(bwd))
  console.log('问在哪一页：', stat(beat))
  console.log('慢的那几次：', slow.length ? '\n  ' + slow.join('\n  ') : '没有')
} catch (e) { console.log(clock(), '出错：', e.message) }
mp.close()
