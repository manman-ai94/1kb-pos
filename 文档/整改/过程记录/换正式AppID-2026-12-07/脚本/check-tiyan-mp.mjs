// 正式 AppID、连体验环境的包（开着域名校验）：请求放不放得出去。只用一个不存在的假账号，不填真账号的密码
// 用法：先 cli auto --project <代码/app/dist/tiyan/mp-weixin 的完整路径> --auto-port 9421，再 node 这个脚本 [截图存到哪]，验完 cli close
// 域名没在小程序后台登记：直接发请求是 request:fail url not in domain list，登录页写"连不上服务器"；
// 登记好了：直接发请求有回包（假账号，后端说账号或密码不对），登录页写的是账号密码不对那一句
import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'
const mp = await connect(9421)
await sleep(2000)
const info = await mp.evalApp(function () { const a = wx.getAccountInfoSync(); return { appId: a.miniProgram.appId, env: a.miniProgram.envVersion } })
console.log('AppID：', info.appId, info.env, '｜现在在：', (await mp.page()).path)
const fakeUser = 'yuming-ceshi-' + Date.now().toString().slice(-6)
// 直接发一个请求，看微信放不放（跟小程序自己发的是同一个接口、同一个域名）
const r = await mp.evalApp(function (u) {
  return new Promise(function (resolve) {
    wx.request({
      url: 'https://pos.1kb2027.com/admin-api/bar/auth/login', method: 'POST',
      header: { 'content-type': 'application/json' },
      data: { username: u, password: 'meiyou-zhege-zhanghao' },
      success: function (res) { resolve({ ok: true, status: res.statusCode, code: res.data && res.data.code, msg: res.data && res.data.msg }) },
      fail: function (e) { resolve({ ok: false, errMsg: e.errMsg, errno: e.errno }) },
    })
  })
}, fakeUser)
console.log('直接发请求：', JSON.stringify(r))
// 再从登录页点一次（1.3.0 默认首态为三按钮，先点「账号密码登录」切入输入态再填假账号验证）
if ((await mp.page()).path !== 'pages/login/index') { await mp.wx('clearStorageSync'); await mp.go('/pages/login/index') }
const ctaTxts = (await mp.texts('.k63-lg-cta')).join('')
if (ctaTxts.includes('账号密码登录')) { await mp.tap('.k63-lg-cta'); await sleep(600) }
await mp.input('.k63-lg-input', fakeUser, 0)
await mp.input('.k63-lg-input', 'meiyou-zhege-zhanghao', 1)
await mp.tap('.k63-lg-cta')
let tip = ''
for (let i = 0; i < 20; i++) {
  await sleep(500)
  tip = (await mp.texts('.lg-tip-qa')).join('|')
  if (tip) break
}
console.log('登录页上的提示：', tip || '（没找到 .lg-tip-qa）', '｜还在：', (await mp.page()).path)
const errs = mp.logs.filter((l) => (l.params && (l.params.type === 'error' || l.params.type === 'warn')) || l.method === 'App.exceptionThrown').map((l) => JSON.stringify(l.params).slice(0, 400))
console.log('警告和报错：', errs.length, errs.join('\n'))
if (process.argv[2]) await mp.shot(process.argv[2])
mp.close()
