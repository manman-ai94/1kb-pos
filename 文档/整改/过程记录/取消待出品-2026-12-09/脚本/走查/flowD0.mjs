// 店员第一次登录：设置新密码（两次不一样先看提示，再输对）
import { readFileSync, writeFileSync } from 'node:fs'
import { randomBytes } from 'node:crypto'
import { start, check, say, sleep, OUT, shop, at, navOn } from './walk-lib.mjs'
import { barLogin } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const { mp, end } = await start('店员第一次登录：设置新密码', 'staff')
try {
  if ((await mp.page()).path !== 'pages/password/index') await mp.loginWith(shop.staffUser, shop.staffPass)
  check('第一次登录停在"设置新密码"，没有返回键、有"退出登录"', (await mp.texts('.pw-title')).join('') === '设置新密码' && (await mp.els('.pw-back')).length === 0 && (await mp.texts('.pw-foot')).join('') === '退出登录')
  const fresh = 'Zz' + randomBytes(7).toString('base64url') + '9'
  await mp.input('.pw-input', fresh, 0); await sleep(300)
  await mp.input('.pw-input', fresh + 'x', 1); await sleep(300)
  await mp.tap('.pw-go'); await sleep(1200)
  const err = (await mp.texts('.pw-err')).join('')
  check('两次输的不一样：有提示，没改成', err.length > 0 && (await mp.page()).path === 'pages/password/index', err)
  await mp.input('.pw-input', fresh, 1); await sleep(300)
  await mp.tap('.pw-go'); await sleep(2500)
  check('两次一样点"确认"：进了首页', (await at(mp, 'pages/home/index')), (await mp.page()).path + ' ' + (await mp.texts('.pw-err').catch(() => [])).join(''))
  const s = await barLogin(shop.staffUser, fresh).then(() => true).catch(() => false)
  const old = await barLogin(shop.staffUser, shop.staffPass).then(() => true).catch(() => false)
  check('后端：新密码登得上，旧密码登不上了', s && !old, `新 ${s} 旧 ${old}`)
  if (s) { writeFileSync(new URL('./shop.json', import.meta.url), JSON.stringify({ ...shop, staffPass2: fresh })) }
  await sleep(1200)
  const nav = (await mp.texts('.nav-item')).join('|').replace(/\s+/g, '')
  say('店员的导航：', nav)
  // 新导航（2026-12-08）：店员底下三格，进来落在桌台
  check('（新导航）店员的导航三个：桌台、订单、更多，进来落在桌台', nav === '桌台|订单|更多' && (await navOn(mp)) === '桌台' && (await mp.texts('.band-title')).join('') === '桌台', nav + '；亮着 ' + (await navOn(mp)) + '；标题 ' + (await mp.texts('.band-title')).join(''))
} catch (e) { check('走完这一段', false, e.message) }
end()
