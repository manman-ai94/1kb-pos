// 正式环境的配置检查：本机开发用的"模拟顾客已付"、底座的"模拟登录"不能跟着程序带到线上。
// 体验环境（deploy/tiyan/）的配置也在这里看：它能开"模拟顾客已付"，但不能用 local 那一套、不能开模拟登录。
// 不用启动后端，只看文件。跑法：在 代码/ 里运行  node --test tests/
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, readdirSync } from 'node:fs'
import { join } from 'node:path'
import { here } from './lib.mjs'

const resources = join(here, '..', 'backend', 'yudao-server', 'src', 'main', 'resources')
const yamls = readdirSync(resources).filter((f) => /^application.*\.ya?ml$/.test(f))
const read = (f) => readFileSync(join(resources, f), 'utf8')
// 去掉注释（# 开头、或者空格后面跟 # 的），只看真写进配置的
const code = (text) => text.split('\n').map((l) => l.replace(/(^|\s)#.*$/, '')).join('\n')
// 配置里一项的几种写法 Spring 都认：fake-pay、fakePay、fake_pay
const FAKE_PAY = /fake[-_]?pay\s*:/i
const MOCK_ON = /mock[-_]?enable\s*:\s*["']?true/i

test('打包进程序的配置文件里都没有"模拟顾客已付"这一项', () => {
  assert.ok(yamls.includes('application.yaml') && yamls.includes('application-local.yaml'), '应该找得到配置文件：' + yamls.join('、'))
  for (const f of yamls) assert.ok(!FAKE_PAY.test(code(read(f))), `${f} 里不应该有 fake-pay（本机要开写在 .env.local 的 BAR_FAKE_PAY 里）`)
})

test('总配置不设默认启用哪套配置（不指定就起不来，免得把本机那套带到线上）', () => {
  const app = code(read('application.yaml'))
  assert.ok(!/profiles\s*:\s*\n\s+active\s*:/.test(app), 'application.yaml 里不应该有 spring.profiles.active')
  assert.ok(!/profiles\.active\s*[:=]/.test(app), 'application.yaml 里不应该有 spring.profiles.active')
})

test('本机以外的配置文件里没有打开底座的模拟登录', () => {
  const others = yamls.filter((f) => f !== 'application-local.yaml')
  assert.ok(others.includes('application.yaml'))
  for (const f of others) assert.ok(!MOCK_ON.test(code(read(f))), `${f} 里不应该打开 mock-enable`)
})

test('启动脚本里没有写死打开"模拟顾客已付"，只从 .env.local 的 BAR_FAKE_PAY 读，没有就是关的', () => {
  const lines = readFileSync(join(here, '..', 'scripts', 'start-backend.sh'), 'utf8').split('\n').filter((l) => !l.trim().startsWith('#'))
  assert.ok(!lines.some((l) => /fake[-_]?pay\s*=\s*["']?true/i.test(l)), 'start-backend.sh 不应该写死 --bar.fake-pay=true')
  assert.ok(lines.some((l) => l.includes('--bar.fake-pay="${BAR_FAKE_PAY:-false}"')), 'start-backend.sh 应该带 --bar.fake-pay="${BAR_FAKE_PAY:-false}"')
  assert.ok(lines.some((l) => l.includes('--spring.profiles.active=local')), '本机启动要显式带上 local 配置')
})

// 2026-12-06 加：用户定了体验环境（服务器上给合作方在小程序里试用的那一套，配置叫 tiyan）也开"模拟顾客已付"。
// 能开它的配置只有 local、tiyan 两套，名单写在 BarPayService.FAKE_PAY_PROFILES。往名单里加名字要先问用户，这里守着
test('只有本机（local）和体验环境（tiyan）两套配置能开"模拟顾客已付"', () => {
  const java = readFileSync(join(here, '..', 'backend', 'yudao-module-bar', 'src', 'main', 'java', 'cn', 'iocoder', 'yudao', 'module', 'bar', 'service', 'BarPayService.java'), 'utf8')
  const m = java.match(/FAKE_PAY_PROFILES\s*=\s*\{([^}]*)\}/)
  assert.ok(m, 'BarPayService 里应该有 FAKE_PAY_PROFILES 这份名单')
  const names = m[1].split(',').map((s) => s.trim().replace(/^"|"$/g, '')).filter(Boolean).sort()
  assert.deepEqual(names, ['local', 'tiyan'], '能开模拟到账的配置只应该是 local 和 tiyan')
  assert.ok(/acceptsProfiles\(Profiles\.of\(FAKE_PAY_PROFILES\)\)/.test(java), '启动检查应该照这份名单查')
  assert.ok(!/acceptsProfiles\(Profiles\.of\("/.test(java), '启动检查里不应该另外写死配置的名字')
})

test('体验环境：用的是 tiyan 不是 local，没开底座的模拟登录，"模拟顾客已付"只写在启动参数里', () => {
  const dir = join(here, '..', 'deploy', 'tiyan')
  const compose = code(readFileSync(join(dir, 'docker-compose.yml'), 'utf8'))
  const active = compose.match(/--spring\.profiles\.active=(\S+)/)
  assert.ok(active, 'docker-compose.yml 里应该写明启用哪套配置')
  assert.equal(active[1], 'tiyan', '体验环境只启用 tiyan（带上 local 就把模拟登录、接口文档、数据库监控台都带上去了）')
  assert.ok(/--bar\.fake-pay=true/.test(compose), '体验环境的"模拟顾客已付"写在 docker-compose.yml 的启动参数里')
  const yaml = code(readFileSync(join(dir, 'application-tiyan.yaml'), 'utf8'))
  assert.ok(/mock[-_]?enable\s*:\s*["']?false/i.test(yaml), 'application-tiyan.yaml 里要写明关掉 mock-enable')
  assert.ok(!MOCK_ON.test(yaml), 'application-tiyan.yaml 里不应该打开 mock-enable')
  assert.ok(!FAKE_PAY.test(yaml), 'application-tiyan.yaml 里不写 fake-pay（写在启动参数里，一眼看得到）')
})

test('体验环境：不把每个请求的参数写进日志（底座只有配置名叫 prod 才不写，这套叫 tiyan）', () => {
  // 这个环境对外，日志的总量又没有上限：请求参数原样照写的话，谁都能往服务器的硬盘里灌东西（见 application-tiyan.yaml 里那几行注释）
  const yaml = code(readFileSync(join(here, '..', 'deploy', 'tiyan', 'application-tiyan.yaml'), 'utf8'))
  const level = yaml.match(/^\s+cn\.iocoder\.yudao\.framework\.apilog\.core\.interceptor\.ApiAccessLogInterceptor\s*:\s*(\w+)/m)
  assert.ok(level, 'application-tiyan.yaml 的 logging.level 里应该有 ApiAccessLogInterceptor 这一行')
  assert.ok(['WARN', 'ERROR', 'OFF'].includes(level[1].toUpperCase()), `ApiAccessLogInterceptor 应该是 WARN 或更高，现在是 ${level[1]}`)
  // 零件要真在这个地方：底座升级时挪了包名，上面那一行就白写了
  const src = join(here, '..', 'backend', 'yudao-framework', 'yudao-spring-boot-starter-web', 'src', 'main', 'java', 'cn', 'iocoder', 'yudao', 'framework', 'apilog', 'core', 'interceptor', 'ApiAccessLogInterceptor.java')
  assert.ok(/SpringUtils\.isProd\(\)/.test(readFileSync(src, 'utf8')), '底座写请求日志的零件应该还在原来的位置、还是看 prod 才不写')
})

// 2026-12-27 Opus 5.5 P0-3 热修：bar.sms.mock-enabled 严禁回退继承 bar.fake-pay，且仅允许 local 配置开启（绝不允许 tiyan/prod 开启）
test('P0-3 短信模拟码与模拟到账硬解耦：仅 local 允许开启 bar.sms.mock-enabled，tiyan/prod 强制关闭并由启动守卫拦截', () => {
  const smsSvc = readFileSync(join(here, '..', 'backend', 'yudao-module-bar', 'src', 'main', 'java', 'cn', 'iocoder', 'yudao', 'module', 'bar', 'service', 'BarSmsCodeService.java'), 'utf8')
  const prodGuard = readFileSync(join(here, '..', 'backend', 'yudao-module-bar', 'src', 'main', 'java', 'cn', 'iocoder', 'yudao', 'module', 'bar', 'service', 'BarProdSecurityGuard.java'), 'utf8')

  // 1) 严禁再写 ${bar.sms.mock-enabled:${bar.fake-pay:false}} 级联继承
  assert.ok(!/\$\{bar\.sms\.mock-enabled:\$\{bar\.fake-pay/i.test(smsSvc), 'BarSmsCodeService 严禁将 bar.sms.mock-enabled 级联回退到 bar.fake-pay')
  assert.ok(/\$\{bar\.sms\.mock-enabled:false\}/.test(smsSvc), 'BarSmsCodeService 的 bar.sms.mock-enabled 必须默认 false')
  assert.ok(!/\$\{bar\.sms\.mock-enabled:\$\{bar\.fake-pay/i.test(prodGuard), 'BarProdSecurityGuard 严禁将 bar.sms.mock-enabled 级联回退到 bar.fake-pay')
  assert.ok(/\$\{bar\.sms\.mock-enabled:false\}/.test(prodGuard), 'BarProdSecurityGuard 的 bar.sms.mock-enabled 必须默认 false')

  // 2) BarSmsCodeService 必须带严格 allMatch 启动守卫（防 local,prod / local,tiyan 组合绕过）
  const pm = smsSvc.match(/SMS_MOCK_PROFILES\s*=\s*\{([^}]*)\}/)
  assert.ok(pm, 'BarSmsCodeService 必须声明 SMS_MOCK_PROFILES 白名单')
  const profiles = pm[1].split(',').map((s) => s.trim().replace(/^"|"$/g, '')).filter(Boolean).sort()
  assert.deepEqual(profiles, ['local'], '仅允许纯 local 开启全局模拟短信码（严禁包含 tiyan 或 prod）')
  const cm = smsSvc.match(/CASHIER_DEMO_MOCK_PROFILES\s*=\s*\{([^}]*)\}/)
  assert.ok(cm, 'BarSmsCodeService 必须声明 CASHIER_DEMO_MOCK_PROFILES 白名单')
  const cProfiles = cm[1].split(',').map((s) => s.trim().replace(/^"|"$/g, '')).filter(Boolean).sort()
  assert.deepEqual(cProfiles, ['local', 'tiyan'], '收银员演示模拟码仅允许 local 或 tiyan（严禁包含 prod）')
  assert.ok(/allMatch/.test(smsSvc) && !/acceptsProfiles\(Profiles\.of/.test(smsSvc),
    'BarSmsCodeService 启动守卫必须使用 allMatch 严防 local,prod 组合绕过')
  assert.ok(/isProdProfile\(\)/.test(prodGuard) && !/acceptsProfiles\(Profiles\.of\("local",\s*"tiyan"\)\)/.test(prodGuard),
    'BarProdSecurityGuard 必须严格校验全部 activeProfiles，严防 local,prod 组合绕过生产自检')

  // 3) 体验环境与总配置均不可开启 bar.sms.mock-enabled，且 application-tiyan.yaml 显式声明关闭
  const dir = join(here, '..', 'deploy', 'tiyan')
  const tiyanYaml = code(readFileSync(join(dir, 'application-tiyan.yaml'), 'utf8'))
  const tiyanCompose = code(readFileSync(join(dir, 'docker-compose.yml'), 'utf8'))
  const baseYaml = code(read('application.yaml'))
  const localYaml = code(read('application-local.yaml'))
  const SMS_MOCK_ON = /mock-enabled\s*:\s*["']?true/i
  assert.ok(!SMS_MOCK_ON.test(baseYaml), 'application.yaml 严禁开启 bar.sms.mock-enabled')
  assert.ok(!SMS_MOCK_ON.test(tiyanYaml), 'application-tiyan.yaml 严禁开启 bar.sms.mock-enabled')
  assert.ok(!/bar\.sms\.mock-enabled\s*=\s*["']?true/i.test(tiyanCompose), 'docker-compose.yml 严禁开启 bar.sms.mock-enabled')
  assert.ok(/mock-enabled\s*:\s*["']?false/i.test(tiyanYaml), 'application-tiyan.yaml 应显式写明 bar.sms.mock-enabled: false')
  assert.ok(SMS_MOCK_ON.test(localYaml), 'application-local.yaml 应显式开启 bar.sms.mock-enabled: true 供本机 E2E 使用')
})
