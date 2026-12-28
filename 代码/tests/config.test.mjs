// 正式环境的配置检查：本机开发用的"模拟顾客已付"、底座的"模拟登录"不能跟着程序带到线上。
// 体验环境（deploy/tiyan/）的配置也在这里看：它能开"模拟顾客已付"，但不能用 local 那一套、不能开模拟登录。
// 不用启动后端，只看文件。跑法：在 代码/ 里运行  node --test tests/
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync, readdirSync } from 'node:fs'
import { execFileSync } from 'node:child_process'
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

// 2026-12-28 v1.3.2 真店记账型试营业就绪底座：生产套件静态红线 + 短信网关/云打印/MCP 资金写/报表限流代码锁
test('v1.3.2 独立生产部署套件（deploy/prod/）零模拟开关、锁定 prod profile 且运维脚本与表名全部真实存在', () => {
  const prodDir = join(here, '..', 'deploy', 'prod')
  const prodYaml = code(readFileSync(join(prodDir, 'application-prod.yaml'), 'utf8'))
  const prodCompose = code(readFileSync(join(prodDir, 'docker-compose.prod.yml'), 'utf8'))
  const prodCaddy = code(readFileSync(join(prodDir, 'Caddyfile.prod'), 'utf8'))
  const drillSh = readFileSync(join(prodDir, 'server', 'restore-drill.sh'), 'utf8')

  // 1) 生产配置严禁开启任何模拟/调试/文档/MCP资金写开关
  assert.ok(/fake[-_]?pay\s*:\s*["']?false/i.test(prodYaml), 'application-prod.yaml 须显式关闭 bar.fake-pay')
  assert.ok(!/fake[-_]?pay\s*:\s*["']?true/i.test(prodYaml), 'application-prod.yaml 严禁开启 fake-pay')
  assert.ok(!MOCK_ON.test(prodYaml), 'application-prod.yaml 严禁开启 yudao.security.mock-enable')
  assert.ok(/mock-enabled\s*:\s*["']?false/i.test(prodYaml), 'application-prod.yaml 须显式关闭 bar.sms.mock-enabled')
  assert.ok(/cashier-demo-mock\s*:\s*["']?false/i.test(prodYaml), 'application-prod.yaml 须显式关闭 bar.sms.cashier-demo-mock')
  assert.ok(/allow-financial-write\s*:\s*\$\{BARPOS_MCP_ALLOW_FINANCIAL_WRITE:false\}/i.test(prodYaml),
    'application-prod.yaml 须默认关闭 allow-financial-write 并允许通过环境变量显式覆盖')
  assert.ok(!/allow-financial-write\s*:\s*["']?true/i.test(prodYaml), 'application-prod.yaml 严禁硬写开启 allow-financial-write')
  const apiLogLv = prodYaml.match(/^\s+cn\.iocoder\.yudao\.framework\.apilog\.core\.interceptor\.ApiAccessLogInterceptor\s*:\s*(\w+)/m)
  assert.ok(apiLogLv && ['WARN', 'ERROR', 'OFF'].includes(apiLogLv[1].toUpperCase()), 'application-prod.yaml 须限制 ApiAccessLogInterceptor 日志级别')
  const repDays = prodYaml.match(/max-days\s*:\s*\$\{BARPOS_REPORT_MAX_DAYS:(\d+)\}/)
  assert.ok(repDays && Number(repDays[1]) <= 93, 'application-prod.yaml 报表最大跨度默认应 <= 93 天')

  // 2) docker-compose.prod.yml 强制 prod profile、禁 fake-pay、Redis 必须认证、探针不得探测不存在的 /actuator/health
  const active = prodCompose.match(/--spring\.profiles\.active=(\S+)/)
  assert.ok(active && active[1] === 'prod', 'docker-compose.prod.yml 必须严格锁定 --spring.profiles.active=prod')
  assert.ok(!/--bar\.fake-pay/i.test(prodCompose), 'docker-compose.prod.yml 严禁传递 --bar.fake-pay')
  assert.ok(!/bar\.sms\.mock/i.test(prodCompose), 'docker-compose.prod.yml 严禁传递模拟短信参数')
  assert.ok(prodCompose.includes('--requirepass'), '生产 Redis 必须开启密码认证')
  assert.ok(!prodCompose.includes('/actuator/health') && prodCompose.includes('/admin-api/bar/mcp'),
    'docker-compose.prod.yml 探针必须探测真实存在的 /admin-api/bar/mcp（yudao-server 未引入 Actuator）')
  assert.ok(prodCompose.includes('BARPOS_PAY_AGG1_ISV_ID') && prodCompose.includes('BARPOS_MCP_ALLOW_FINANCIAL_WRITE'),
    'docker-compose.prod.yml 须透传聚合支付与 MCP 资金写开关环境变量')

  // 3) Caddyfile.prod 封堵监控/文档/WebSocket 与路径穿越
  assert.ok(prodCaddy.includes('/actuator*') && prodCaddy.includes('/infra/ws*'), 'Caddyfile.prod 须显式封堵 actuator 与 infra/ws')
  assert.ok(prodCaddy.includes('Strict-Transport-Security'), 'Caddyfile.prod 须配置 HSTS')

  // 4) 生产运维脚本 bash -n 静态语法门禁 + restore-drill.sh 表名/列名真实存在核对
  for (const script of ['cron-backup.sh', 'restore-drill.sh', 'health-watch.sh']) {
    execFileSync('bash', ['-n', join(prodDir, 'server', script)], { stdio: 'pipe' })
  }
  const doDir = join(here, '..', 'backend', 'yudao-module-bar', 'src', 'main', 'java', 'cn', 'iocoder', 'yudao', 'module', 'bar', 'dal', 'dataobject')
  const knownTables = new Set()
  for (const f of readdirSync(doDir)) {
    if (!f.endsWith('.java')) continue
    const txt = readFileSync(join(doDir, f), 'utf8')
    const m = txt.match(/@TableName\(\s*(?:value\s*=\s*)?"([^"]+)"/)
    if (m) knownTables.add(m[1])
  }
  const reqMatch = drillSh.match(/REQUIRED_TABLES=\(([^)]+)\)/)
  assert.ok(reqMatch, 'restore-drill.sh 应声明 REQUIRED_TABLES')
  for (const tbl of reqMatch[1].trim().split(/\s+/)) {
    assert.ok(knownTables.has(tbl), `restore-drill.sh 引用的表 ${tbl} 必须在真实实体 @TableName 中存在`)
  }
  assert.ok(drillSh.includes('FROM bar_member_card') && drillSh.includes('principal_balance < 0'),
    'restore-drill.sh 会员余额巡检必须使用真实表 bar_member_card 与列 principal_balance')
})

test('v1.3.2 短信网关 SSRF 白名单、云打印生产 Fail-Closed、自动重试锁与 MCP 资金写默认锁', () => {
  const svcDir = join(here, '..', 'backend', 'yudao-module-bar', 'src', 'main', 'java', 'cn', 'iocoder', 'yudao', 'module', 'bar', 'service')
  const smsGw = readFileSync(join(svcDir, 'sms', 'BarSmsGateway.java'), 'utf8')
  const printerSvc = readFileSync(join(svcDir, 'BarPrinterService.java'), 'utf8')
  const retryJob = readFileSync(join(svcDir, 'BarPrinterRetryJob.java'), 'utf8')
  const mcpSvc = readFileSync(join(svcDir, 'BarMcpGatewayService.java'), 'utf8')
  const guard = readFileSync(join(svcDir, 'BarProdSecurityGuard.java'), 'utf8')

  assert.ok(smsGw.includes('dysmsapi([.-][a-z0-9-]+)?\\\\.aliyuncs\\\\.com') && smsGw.includes('sms(\\\\.[a-z0-9-]+)?\\\\.tencentcloudapi\\\\.com'),
    'BarSmsGateway 必须用正则收紧至官方短信专属子域')
  assert.ok(smsGw.includes('!"https".equalsIgnoreCase'), 'BarSmsGateway 必须强制 HTTPS')
  assert.ok(printerSvc.includes('!driver.isLiveConfigured() && isProdProfile()'), 'BarPrinterService 生产环境未配密钥必须 Fail-Closed')
  assert.ok(printerSvc.includes('PRINTER_VENDOR_NOT_READY'), 'BarPrinterService 生产运行期必须拦截启用未配密钥厂商')
  assert.ok(printerSvc.includes('j.getUpdateTime() != null ? j.getUpdateTime() : j.getCreateTime()'),
    'BarPrinterService 滞留判定必须以 update_time 为准，防止重试在途并发双打')
  assert.ok(retryJob.includes('UNLOCK_LUA') && retryJob.includes('runSweepOnce(LocalDateTime.now(), false)'), 'BarPrinterRetryJob 必须带 Lua 分布式锁且定时任务严禁扫描 mock')
  assert.ok(mcpSvc.includes('bar.mcp.allow-financial-write') && mcpSvc.includes(':false'), 'BarMcpGatewayService 资金写操作默认必须关闭')
  assert.ok(guard.includes('smsGateway.isLiveConfigured()') && guard.includes('getEnabledUnconfiguredVendors()') && guard.includes('isPlaceholderValue'),
    'BarProdSecurityGuard 须检查真实短信、云打印真密钥并拦截模板占位值')
})

// 2026-12-28 v1.3.3：全部 @Scheduled 定时任务分布式锁全覆盖 + 平台前缀三道拦截器同步 + 暗场弱网保护安全红线
test('v1.3.3 全部 @Scheduled 定时任务均带 Redis UUID+Lua 分布式锁、平台拦截器同步且弱网重试严禁无幂等键盲重发', () => {
  const barJavaRoot = join(here, '..', 'backend', 'yudao-module-bar', 'src', 'main', 'java')
  const scheduledFiles = []
  const walkJava = (dir) => {
    for (const ent of readdirSync(dir, { withFileTypes: true })) {
      const full = join(dir, ent.name)
      if (ent.isDirectory()) {
        walkJava(full)
      } else if (ent.isFile() && ent.name.endsWith('.java')) {
        const txt = readFileSync(full, 'utf8')
        if (/@Scheduled\b/.test(txt)) {
          scheduledFiles.push({ name: ent.name, txt })
        }
      }
    }
  }
  walkJava(barJavaRoot)
  assert.ok(scheduledFiles.length >= 7, `期望递归扫描全模块至少 7 个 @Scheduled 定时任务类，实际 ${scheduledFiles.length}`)
  for (const { name, txt } of scheduledFiles) {
    assert.ok(txt.includes('setIfAbsent') && txt.includes('UNLOCK_LUA'),
      `定时任务 ${name} 必须配置 Redis UUID+Lua 分布式锁（setIfAbsent + UNLOCK_LUA），防止多实例并发重跑`)
    assert.ok(/catch\s*\([^)]*\)\s*\{[\s\S]{0,220}return\s+null\s*;/.test(txt),
      `定时任务 ${name} 获取锁异常必须 Fail-Closed（catch 返回 null），严禁放行多节点并发`)
  }

  // 平台接口三道拦截器同步覆盖 /admin-api/bar/printer/platform/** 与原始/解码双路径规范化校验
  const fwDir = join(here, '..', 'backend', 'yudao-module-bar', 'src', 'main', 'java', 'cn', 'iocoder', 'yudao', 'module', 'bar', 'framework')
  const authCtrl = readFileSync(join(here, '..', 'backend', 'yudao-module-bar', 'src', 'main', 'java', 'cn', 'iocoder', 'yudao', 'module', 'bar', 'controller', 'admin', 'auth', 'BarAuthController.java'), 'utf8')
  const webCfg = readFileSync(join(fwDir, 'BarWebConfig.java'), 'utf8')
  const visitGuard = readFileSync(join(fwDir, 'BarVisitGuard.java'), 'utf8')
  const freezeGuard = readFileSync(join(fwDir, 'BarShopFreezeGuard.java'), 'utf8')
  const platGuard = readFileSync(join(fwDir, 'BarPlatformApiGuard.java'), 'utf8')
  const notifyGuard = readFileSync(join(fwDir, 'BarPayNotifyGuard.java'), 'utf8')
  for (const [label, content] of [['BarWebConfig', webCfg], ['BarVisitGuard', visitGuard], ['BarShopFreezeGuard', freezeGuard]]) {
    assert.ok(content.includes('/admin-api/bar/printer/platform/**'), `${label} 必须同步纳入 /admin-api/bar/printer/platform/**`)
  }
  for (const [label, content] of [['BarPlatformApiGuard', platGuard], ['BarVisitGuard', visitGuard], ['BarShopFreezeGuard', freezeGuard]]) {
    assert.ok(content.includes('request.getRequestURI()') && content.includes('contains("//")') && content.includes('contains(";")'),
      `${label} 必须同时校验解码路径与原始 URI（含 .. / ; / \\ / // 防绕过）`)
  }
  assert.ok(notifyGuard.includes('BarAuthController.clientIp(request)'),
    'BarPayNotifyGuard 必须复用 BarAuthController.clientIp 防 X-Forwarded-For 伪造绕过限流')
  const clientIpBody = authCtrl.slice(authCtrl.indexOf('public static String clientIp('), authCtrl.indexOf('private static String normalizeIp('))
  assert.ok(clientIpBody.indexOf('X-Forwarded-For') > 0 && clientIpBody.indexOf('X-Real-IP') > clientIpBody.indexOf('X-Forwarded-For'),
    'BarAuthController.clientIp 必须先解析 X-Forwarded-For 右侧真实跳再回退 X-Real-IP，防 Caddy 下伪造 X-Real-IP 绕过限流')

  // 暗场弱网保护：监听网络状态 + 严禁对轮询/注册/wxCode/自动退款退单盲重发 + 客人端严禁误调员工鉴权刷新
  const netTs = readFileSync(join(here, '..', 'app', 'src', 'utils', 'network.ts'), 'utf8')
  const reqTs = readFileSync(join(here, '..', 'app', 'src', 'utils', 'request.ts'), 'utf8')
  const shellVue = readFileSync(join(here, '..', 'app', 'src', 'v62', 'Shell.vue'), 'utf8')
  const guestVue = readFileSync(join(here, '..', 'app', 'src', 'pages', 'guest', 'index.vue'), 'utf8')
  assert.ok(netTs.includes('onNetworkStatusChange') && netTs.includes('onNetworkRecovered') && netTs.includes('RECOVERED_COOLDOWN_MS'),
    'network.ts 必须监听网络变化、提供恢复回调并带防抖冷却')
  assert.ok(reqTs.includes('canSafeNetworkRetry') && reqTs.includes('/bar/live/list') && reqTs.includes('/bar/guest/pay-status')
    && reqTs.includes('/bar/onboarding/register') && reqTs.includes('wxCode') && reqTs.includes('/bar/order/void-submit') && reqTs.includes('autoRefund'),
    'request.ts 弱网重试必须排除高频轮询(/bar/live/list、/bar/guest/pay-status)、/bar/onboarding/register、一次性 wxCode 及 autoRefund 退单')
  assert.ok(shellVue.includes("sc === 'guest'") && shellVue.includes('refreshGuest()') && shellVue.includes('!live.on'),
    'Shell.vue 顶部弱网重连条必须对客人端独立走 refreshGuest() 且演示态短路，严禁误调 refreshLive() 触发 401')
  assert.ok(guestVue.includes('onNetworkRecovered'),
    '客人端 pages/guest/index.vue 必须订阅网络恢复回调以支持断网自愈刷新')
})
