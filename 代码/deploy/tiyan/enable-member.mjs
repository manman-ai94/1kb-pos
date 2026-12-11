// 体验环境：给三家店（二楼酒馆、夜航船、夜航船酒馆）开通"会员储值"模块，再自查一遍真接口（用户 2026-12-11 同意开通并要自查）。
// 用法（在 代码/ 里）：bash deploy/tiyan/tunnel.sh node deploy/tiyan/enable-member.mjs
// 重复跑没事：模块已经开着就是再开一次；体验卡已经有了就不再充。不打印密码。
// 自查只在镜像店"夜航船酒馆"里做，留下的东西只有一样：一张体验卡（13900000001，充 ¥500 送 ¥50，微信），给真手机测扣卡用。
// 扣卡接口只验"走得通"：拿一笔比卡里余额还多的数去扣，后端应该回"余额不够"（说明开通、权限、找卡、算账都走到了），不真的扣钱、不动桌上的单。
import { readFileSync } from 'node:fs'
import { call, login, barLogin, loadEnv, setModules, rid } from '../../tests/lib.mjs'
if (!process.env.BARPOS_ACCOUNTS || !process.env.BARPOS_API) throw new Error('要用 bash deploy/tiyan/tunnel.sh 带着跑')
const env = loadEnv()
const rows = readFileSync(process.env.BARPOS_ACCOUNTS, 'utf8').split('\n').filter((l) => l.startsWith('|')).map((l) => l.split('|').map((x) => x.trim()))
const acct = (name) => { const r = rows.find((c) => c[2] === name); if (!r) throw new Error('账号文件里没有 ' + name); return barLogin(r[2], r[3]) }
const ok = (r, what) => { if (r.code !== 0) throw new Error(what + ' → ' + r.code + ' ' + r.msg); return r.data }
const get = async (who, p, query) => ok(await call('GET', p, { ...who, query }), p)

const t = ok(await call('GET', '/system/tenant/get-id-by-name', { query: { name: env.BARPOS_ADMIN_TENANT } }), '找平台')
const root = { tenantId: t, token: await login(t, env.BARPOS_ADMIN_USER, env.BARPOS_ADMIN_PASSWORD) }

console.log('== 1. 开通')
for (const [shop, owner] of [['二楼酒馆', 'erlou'], ['夜航船', 'yehang'], ['夜航船酒馆', 'yehangchuan']]) {
  const A = await acct(owner)
  await setModules(root, { tenantId: A.tenantId }, ['member'])
  const me = await get(A, '/bar/shop/me')
  console.log(shop, '（编号', A.tenantId + '）会员储值：', (me.modules || []).includes('member') ? '开着' : '没开上！', '｜店主能经手现金：', me.perms && me.perms.canCash !== false ? '能' : '不能')
}

console.log('== 2. 镜像店里几个账号进门看到的（入口出不出看这两样：开通了、能经手现金）')
for (const name of ['yehangchuan', 'jones2', 'heji2']) {
  const who = await acct(name)
  const me = await get(who, '/bar/shop/me')
  const on = (me.modules || []).includes('member'), cash = me.perms && me.perms.canCash !== false
  console.log(name, '开通', on ? '是' : '否', '｜能经手现金', cash ? '是' : '否', '｜看营业数', me.perms && me.perms.canSeeSales ? '是（有看板，"今日充值"能点开）' : '否（没有看板，从"更多 → 会员储值"进）', '｜结账页"会员卡"按钮', on && cash ? '出' : '不出')
}

console.log('== 3. 充卡（今日充值 › 和 更多 → 会员储值 走的就是这几个接口）')
const A = await acct('yehangchuan')
const PHONE = '13900000001'
let card = await get(A, '/bar/member/find', { phone: PHONE })
if (!card) {
  ok(await call('POST', '/bar/member/topup', { ...A, body: { phone: PHONE, name: '体验卡', principal: 50000, gift: 5000, payMethod: 1, requestId: rid() } }), '充值')
  card = await get(A, '/bar/member/find', { phone: PHONE })
  console.log('建了一张体验卡并充值：', card.name, PHONE, '本金', card.principalBalance / 100, '赠送', card.giftBalance / 100)
} else console.log('体验卡已经有了：', card.name, PHONE, '余额', card.balance / 100)
console.log('按尾号 0001 查卡：', (await get(A, '/bar/member/list', { q: '0001' })).map((c) => c.name + ' 余 ' + c.balance / 100).join('；') || '没查到！')
console.log('这张卡的流水条数：', (await get(A, '/bar/member/txns', { cardId: card.id })).length)
const pulse = await get(A, '/bar/work/pulse', { range: 'today' })
console.log('看板今天：今日充值', (pulse.memberTopup || 0) / 100, '｜会员消费', (pulse.memberSpend || 0) / 100, '｜实收', pulse.rev / 100)

console.log('== 4. 扣卡（结账页"会员卡"走的接口）：只验走得通，不真扣')
const open = (await get(A, '/bar/order/open-list')).filter((o) => o.onTable && !o.settled)
let tried = false
for (const o of open) {
  const info = await get(A, '/bar/pay/info', { orderId: o.id })
  if (info.normalDue > card.balance) {
    const r = await call('POST', '/bar/member/pay', { ...A, body: { orderId: o.id, cardId: card.id, amount: info.normalDue, requestId: rid() } })
    console.log(o.tableNo, '该收', info.normalDue / 100, '，卡里', card.balance / 100, '→ 后端回：', r.code, r.msg, r.code === 1100041006 ? '（余额不够，接口走通了，没有扣钱）' : '（不是预期的"余额不够"！）')
    const after = await get(A, '/bar/member/find', { phone: PHONE })
    console.log('扣完再看卡：余额', after.balance / 100, after.balance === card.balance ? '（没变）' : '（变了！）')
    tried = true; break
  }
}
if (!tried) console.log('镜像店现在没有"该收的钱比卡里余额多"的桌，这一步没法不动数据地验；在座的桌：', open.map((o) => o.tableNo).join('、') || '没有')
