// 1.0.0 Batch 4 自动化验收测试（7A + 8A：30秒自助开店 + AI 拍酒单报桌号核价导入 + AES-256-GCM 证照隔离 + 预审与法人扫码意愿位 + 自动激活 Batch 1 路由）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { BASE, call, createShops, rid, sql } from './lib.mjs'

// 合法 1x1 PNG 魔数字节（供真魔数图片上传校验）
const VALID_PNG = Buffer.from(
  '89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c4890000000d49444154789c6360f8cf000000050101e0f10d470000000049454e44ae426082',
  'hex',
)

let ctx, platform, shopB
let createdTenantId = null
let createdAgentId = null

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

async function uploadKyc(who, bizType, buf, filename = 'doc.png') {
  const form = new FormData()
  form.append('file', new Blob([buf], { type: 'image/png' }), filename)
  const res = await fetch(`${BASE}/bar/kyc/file-upload?bizType=${encodeURIComponent(bizType)}`, {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${who.token}`,
      'tenant-id': String(who.tenantId),
    },
    body: form,
  })
  return await res.json()
}

before(async () => {
  ctx = await createShops(['B'], 'B4隔离对照')
  shopB = ctx.shops.B
  platform = ctx.root
})

after(async () => {
  try {
    if (createdTenantId) {
      sql(`DELETE FROM bar_merchant_apply WHERE tenant_id = ${createdTenantId}`)
      sql(`DELETE FROM bar_sensitive_file WHERE tenant_id = ${createdTenantId}`)
      sql(`DELETE FROM bar_pay_merchant_route WHERE tenant_id = ${createdTenantId}`)
      sql(`DELETE FROM bar_shop_sub_bill WHERE tenant_id = ${createdTenantId}`)
      sql(`DELETE FROM bar_shop_sub WHERE tenant_id = ${createdTenantId}`)
      sql(`DELETE FROM bar_agent_bind WHERE tenant_id = ${createdTenantId}`)
      sql(`DELETE FROM bar_onboarding_draft WHERE created_tenant_id = ${createdTenantId}`)
      sql(`DELETE FROM bar_product WHERE tenant_id = ${createdTenantId}`)
      sql(`DELETE FROM bar_category WHERE tenant_id = ${createdTenantId}`)
      sql(`DELETE FROM bar_table WHERE tenant_id = ${createdTenantId}`)
      sql(`DELETE FROM bar_area WHERE tenant_id = ${createdTenantId}`)
      sql(`DELETE FROM bar_position WHERE tenant_id = ${createdTenantId}`)
      sql(`DELETE FROM bar_shop_setting WHERE tenant_id = ${createdTenantId}`)
      sql(`DELETE FROM system_user_role WHERE tenant_id = ${createdTenantId}`)
      sql(`DELETE FROM system_users WHERE tenant_id = ${createdTenantId}`)
      sql(`DELETE FROM system_role WHERE tenant_id = ${createdTenantId}`)
      sql(`DELETE FROM system_tenant WHERE id = ${createdTenantId}`)
    }
    if (createdAgentId) {
      sql(`DELETE FROM bar_agent WHERE id = ${createdAgentId}`)
    }
  } catch (_) {}
  await ctx?.cleanup()
})

test('8A + 7A 全链路：30秒自助开店（含代理锁绑+5天试用）→ AI 酒单核价导入 & 报桌号 → 敏感证照 AES-GCM 强隔离 → OCR预审 → 法人扫码位 → 自动激活 Batch 1 路由', async () => {
  // 1. 先建一个代理商拿到邀请码
  const agPhone = '135' + String(Date.now()).slice(-8)
  const ag = ok(await post(platform, '/bar/agent/platform/create', {
    name: '开店引流代理', phone: agPhone, password: 'AgentOnboard1', rateBp: 120,
  }), '创建渠道代理')
  createdAgentId = ag.id

  // 2. 30 秒手机号自助开店（先发注册短信，再一键建店并拿到即时 OAuth2 Token）
  const bossPhone = '134' + String(Date.now()).slice(-8)
  const shopName = '零人工精酿酒馆_' + randomBytes(3).toString('hex')
  const sms = ok(await call('POST', '/bar/onboarding/sms-send', { body: { phone: bossPhone } }), '发开店短信')
  assert.ok(sms.mockCode)

  const reg = ok(await call('POST', '/bar/onboarding/register', {
    body: {
      phone: bossPhone,
      smsCode: sms.mockCode,
      shopName,
      bossName: '张老板',
      password: 'BossPass123',
      inviteCode: ag.inviteCode,
      requestId: rid(),
    },
  }), '30秒自助建店')
  createdTenantId = reg.tenantId
  assert.ok(reg.tenantId > 1)
  assert.ok(reg.accessToken, '建店完成必须立即签发 OAuth2 Token 进入工作台')
  assert.equal(reg.agentBound, true, '带邀请码必须自动永久锁绑代理')
  assert.ok(reg.trialEndAt, '必须自动开启 5 天全功能试用')

  const newBoss = { token: reg.accessToken, tenantId: reg.tenantId }

  // 验证：新店默认 3 岗位已建好 + 5 天全功能试用生效（AI 管家可用）+ 代理已锁绑
  const me = ok(await get(newBoss, '/bar/shop/me'), '新店店主查身份')
  assert.equal(me.owner, true)
  const positions = ok(await get(newBoss, '/bar/staff/position-list'), '新店默认岗位')
  assert.equal(positions.length, 3, '新店自带 店长/调酒师/服务员 三个岗位')
  ok(await get(newBoss, '/bar/ai/brief'), '新店 5 天试用期内 AI 管家即刻可用')
  const bindCnt = Number(sql(`SELECT COUNT(*) FROM bar_agent_bind WHERE tenant_id = ${reg.tenantId} AND agent_id = ${ag.id}`))
  assert.equal(bindCnt, 1, '代理单级绑定已落库')

  // 3. AI 拍酒单：AI 吐 priceRaw，Java BigDecimal 转整数分 + 自动标红异常价（999999 / 待定 / 1664缺价）+ 千分位 1,280 & 避开 330ml/6瓶/12瓶（Helium P1-1/P2-7）
  const menuPrev = ok(await post(newBoss, '/bar/onboarding/menu-preview', {
    rawText: '【鸡尾酒】\n金汤力 68.5\n青岛纯生 330ml 18\n百威套餐 298 6瓶\n百威 18元 12瓶\n1664 白啤\n天价异常酒 999999\n神秘特调 待定\n【威士忌】\n麦卡伦12年 1,280 整瓶',
  }), 'AI酒单解析预览')
  assert.equal(menuPrev.totalCount, 8)
  assert.equal(menuPrev.anomalyCount, 3, '超过5万、“待定”以及行首数字缺价“1664 白啤”三项必须被标红异常')
  const gt = menuPrev.items.find((x) => x.name === '金汤力')
  assert.equal(gt.priceFen, 6850, 'Java BigDecimal 必须把 68.5 精确转为 6850 分')
  const qd = menuPrev.items.find((x) => x.name.includes('青岛纯生'))
  assert.equal(qd.priceFen, 1800, '330ml 规格数字严禁被误识别为价格，须精准取行尾 18 元')
  const bwSet = menuPrev.items.find((x) => x.name.includes('百威套餐'))
  assert.equal(bwSet.priceFen, 29800, '百威套餐 298 6瓶 必须取 29800 分，绝不可被行尾 6瓶 覆写为 600 分')
  assert.equal(bwSet.anomaly, false)
  const bwYuan = menuPrev.items.find((x) => x.name === '百威')
  assert.equal(bwYuan.priceFen, 1800, '百威 18元 12瓶 显式货币 18元 绝不可被 12瓶 覆写')
  const b1664 = menuPrev.items.find((x) => x.name.includes('1664'))
  assert.equal(b1664.anomaly, true, '行首品牌编号 1664 缺价行严禁被当作 ¥1,664 放行')
  const mac = menuPrev.items.find((x) => x.name.includes('麦卡伦12年'))
  assert.equal(mac.priceFen, 128000, '千分位裸价 1,280 必须完整解析为 128000 分，严禁拆成 280 元')
  assert.equal(mac.anomaly, false)
  assert.equal(gt.anomaly, false)

  // 未修异常价直接确认导入必须被拦截
  const badImport = await post(newBoss, '/bar/onboarding/menu-confirm', {
    items: [{ categoryName: '鸡尾酒', name: '天价异常酒', priceFen: 99999900, canStore: false }],
  })
  assert.equal(badImport.code, 1100054008, '异常价严禁导入正式酒单')

  // 修正后确认导入，再重复导入验证同名跳过不覆盖
  const cleanItems = [
    { categoryName: '鸡尾酒', name: '金汤力', priceFen: 6850, canStore: false },
    { categoryName: '威士忌', name: '麦卡伦12年', priceFen: 128000, canStore: true },
  ]
  const imp1 = ok(await post(newBoss, '/bar/onboarding/menu-confirm', { items: cleanItems }), '首次导入酒单')
  assert.equal(imp1.createdCategories, 2)
  assert.equal(imp1.createdProducts, 2)
  assert.equal(imp1.skippedDuplicates, 0)
  const imp2 = ok(await post(newBoss, '/bar/onboarding/menu-confirm', { items: cleanItems }), '重复导入跳过同名')
  assert.equal(imp2.createdProducts, 0)
  assert.equal(imp2.skippedDuplicates, 2, '同名酒必须跳过不覆盖')

  // 4. AI 报桌号解析与重复跳过建桌（含千分位 低消1,500 + 60000 元大包厢低消合法 + 低消0合法 + 异常低消标红 Helium P1-2）
  const tabPrev = ok(await post(newBoss, '/bar/onboarding/tables-preview', {
    rawText: '大厅 A1到A3 4人桌 低消0，包厢 V1到V2 10人桌 低消1,500, 至尊 Z1到Z1 16人桌 低消60,000',
  }), 'AI报桌号解析')
  assert.equal(tabPrev.totalCount, 6)
  const a1 = tabPrev.tables.find((x) => x.tableNo === 'A1')
  assert.equal(a1.minSpendFen, 0)
  assert.equal(a1.anomaly, false, '低消0属于合法无低消，不应误报异常')
  const v1 = tabPrev.tables.find((x) => x.tableNo === 'V1')
  assert.equal(v1.seats, 10)
  assert.equal(v1.minSpendFen, 150000, '千分位 低消1,500 必须完整解析为 150000 分，严禁被逗号截成 ¥1')
  const z1 = tabPrev.tables.find((x) => x.tableNo === 'Z1')
  assert.equal(z1.minSpendFen, 6000000, '¥60,000 低消在 ¥100,000 合法上限内，严禁被 5 万酒水上限误清零')
  assert.equal(z1.anomaly, false)
  const badTabPrev = ok(await post(newBoss, '/bar/onboarding/tables-preview', {
    rawText: '包厢 X1到X1 10人桌 低消888.888',
  }), '异常低消桌台解析')
  assert.equal(badTabPrev.tables[0].anomaly, true, '超过分位的小数低消必须标红告警')
  const tImp1 = ok(await post(newBoss, '/bar/onboarding/tables-confirm', { tables: tabPrev.tables }), '一键建桌')
  assert.equal(tImp1.createdAreas, 3)
  assert.equal(tImp1.createdTables, 6)
  const tImp2 = ok(await post(newBoss, '/bar/onboarding/tables-confirm', { tables: tabPrev.tables }), '重导跳过重号桌')
  assert.equal(tImp2.createdTables, 0)
  assert.equal(tImp2.skippedDuplicates, 6)

  // 5. 敏感证照 AES-256-GCM 强隔离：拒伪造图片、绝不落 bar_photo、普通服务员和 B 店严禁访问、120s 签名可看且防篡改
  const fakeUpload = await uploadKyc(newBoss, 'license', Buffer.from('not-an-image-html'), 'evil.html')
  assert.equal(fakeUpload.code, 1100054009, '伪造非图片文件必须被魔数校验拦截')

  const photoBefore = Number(sql(`SELECT COUNT(*) FROM bar_photo WHERE tenant_id = ${reg.tenantId}`))
  const fLic = ok(await uploadKyc(newBoss, 'license', VALID_PNG), '加密上传营业执照')
  const fIdF = ok(await uploadKyc(newBoss, 'id_front', VALID_PNG), '加密上传身份证人像')
  const fIdB = ok(await uploadKyc(newBoss, 'id_back', VALID_PNG), '加密上传身份证国徽')
  const fBank = ok(await uploadKyc(newBoss, 'bank_card', VALID_PNG), '加密上传银行卡')
  const fStore = ok(await uploadKyc(newBoss, 'store_front', VALID_PNG), '加密上传门头照')
  const photoAfter = Number(sql(`SELECT COUNT(*) FROM bar_photo WHERE tenant_id = ${reg.tenantId}`))
  assert.equal(photoAfter, photoBefore, '敏感证照绝不可写入免登录 bar_photo 表')

  // 短效 120s 签名链接可读回原始 PNG，篡改签名必须被硬拒
  const viewOk = await fetch(`${BASE}${fLic.signedViewUrl}`)
  assert.equal(viewOk.status, 200, '合法 120s 短效签名应成功解密返回原图')
  assert.equal(Buffer.from(await viewOk.arrayBuffer()).equals(VALID_PNG), true, 'AES-256-GCM 解密后须与原图逐字节一致')
  const viewTampered = await fetch(`${BASE}${fLic.signedViewUrl.slice(0, -4)}dead`)
  assert.notEqual(viewTampered.status, 200, '篡改签名严禁返回证照')

  // 越权隔离：B 店尝试拿新店的 licenseFileId 提交进件必须被硬拒！
  const crossShop = await post(shopB, '/bar/kyc/apply-save', { licenseFileId: fLic.fileId, merchantName: '偷窥店' })
  assert.equal(crossShop.code, 1100054012, 'B 店绝不可借用 A 店加密证照 ID')

  // 越权隔离：新店普通服务员绝不可上传证照或查看进件详情！
  const waiterPos = positions.find((p) => p.name === '服务员')
  const waiterUser = 'w' + randomBytes(4).toString('hex')
  ok(await post(newBoss, '/bar/staff/create', {
    username: waiterUser, password: 'WaiterPass1', nickname: '小服务员', positionId: waiterPos.id,
  }), '建新店服务员')
  const wLogin = ok(await call('POST', '/bar/auth/login', { body: { username: waiterUser, password: 'WaiterPass1' } }), '服务员登录')
  const wChg = ok(await call('POST', '/bar/auth/password', { tenantId: reg.tenantId, token: wLogin.accessToken, body: { oldPassword: 'WaiterPass1', newPassword: 'WaiterPass2' } }), '服务员首登改密')
  const waiter = { token: wChg.accessToken, tenantId: reg.tenantId }
  const waiterUp = await uploadKyc(waiter, 'license', VALID_PNG)
  assert.equal(waiterUp.code, 1100054012, '普通服务员严禁上传敏感证照')
  const waiterView = await get(waiter, '/bar/kyc/apply-detail')
  assert.equal(waiterView.code, 1100054012, '普通服务员严禁查看门店进件资料')

  // Helium P1-3：未授权通道代码必须被硬拒
  const badCh = await post(newBoss, '/bar/kyc/apply-save', { channelCode: 'fake_channel', merchantName: shopName })
  assert.equal(badCh.code, 1100051001, '非法支付通道代码严禁落草稿')

  // 6. OCR+规则预审（先故意传错身份证校验位拦下 → 修正通过 → 验证未提交草稿禁止强行过审 → 提交拿法人微信扫码意愿位 signUrl → 过审清 signUrl 并自动激活 Batch 1 路由！）
  const draftBad = ok(await post(newBoss, '/bar/kyc/apply-save', {
    channelCode: 'agg_primary',
    configKey: 'default',
    licenseFileId: fLic.fileId,
    idFrontFileId: fIdF.fileId,
    idBackFileId: fIdB.fileId,
    bankCardFileId: fBank.fileId,
    storeFrontFileId: fStore.fileId,
    merchantName: shopName,
    creditCode: '91440300MA5F00001X',
    legalName: '张三',
    legalIdNo: '110105194912310020', // 故意写错最后一位校验码（正确为 X）
    bankNo: '6225880100001234',
    bankName: '招商银行深圳分行',
  }), '保存错误身份证草稿')
  // Helium P0-2：未提交草稿严禁直接 platformApprove 绕过预审激活路由
  const jumpApprove = await post(platform, '/bar/kyc/platform/approve', { applyId: draftBad.id, subMchId: 'SUB_ILLEGAL_JUMP' })
  assert.equal(jumpApprove.code, 1100054015, '草稿态严禁强行过审激活收款路由')
  const preFail = ok(await post(newBoss, '/bar/kyc/apply-precheck', {}), '首次预审应拦截错校验位')
  assert.equal(preFail.passed, false)
  const submitBlocked = await post(newBoss, '/bar/kyc/apply-submit', {})
  assert.equal(submitBlocked.code, 1100054014, '预审未通过严禁提交进件')

  // 修正合法 18 位身份证号，且故意传 merchantName="" 验证不静默抹空既有商户名（Helium P1-6）
  const savedOk = ok(await post(newBoss, '/bar/kyc/apply-save', {
    merchantName: '',
    legalIdNo: '11010519491231002X',
  }), '修正身份证号')
  assert.equal(savedOk.merchantName, shopName, '空串保存不得抹空既有商户名称')
  assert.ok(savedOk.legalIdMask.includes('****'), '接口回包严禁暴露明文身份证号')
  assert.ok(savedOk.bankNoMask.includes('****'), '接口回包严禁暴露明文银行卡号')

  const prePass = ok(await post(newBoss, '/bar/kyc/apply-precheck', {}), '二次预审全通过')
  assert.equal(prePass.passed, true)

  const submitted = ok(await post(newBoss, '/bar/kyc/apply-submit', {}), '提交通道进件')
  assert.equal(submitted.status, 2, '提交后应进入待法人微信扫码确认意愿态')
  assert.ok(submitted.signUrl && submitted.signUrl.includes('legal-sign'), '必须保留法人微信扫码意愿确认位 sign_url')

  // 平台确认通道过审并回写特约商户号 → 必须清空 signUrl 且自动激活 Batch 1 bar_pay_merchant_route！
  const newSubMch = 'SUB_AUTO_' + randomBytes(4).toString('hex').toUpperCase()
  const approved = ok(await post(platform, '/bar/kyc/platform/approve', {
    applyId: submitted.id,
    subMchId: newSubMch,
    channelAppId: 'wx_auto_app',
  }), '通道审核通过')
  assert.equal(approved.status, 3)
  assert.equal(approved.signUrl, null, '审核通过后必须清空 signUrl 防止双卡冲突')
  assert.equal(approved.subMchId, newSubMch)
  // Helium P1-3：二次查库实证 sign_url 真正落库为 NULL（彻底打破 MyBatis-Plus NOT_NULL 忽略 null 陷阱）
  const reloadedApproved = ok(await get(newBoss, '/bar/kyc/apply-detail'), '重查已过审进件单')
  assert.equal(reloadedApproved.signUrl, null, 'MySQL 持久化的 sign_url 必须真实为 NULL')

  const routeActive = Number(sql(`SELECT COUNT(*) FROM bar_pay_merchant_route WHERE tenant_id = ${reg.tenantId} AND channel_code = 'agg_primary' AND sub_mch_id = '${newSubMch}' AND status = 1`))
  assert.equal(routeActive, 1, '进件审核通过后必须自动激活 Batch 1 门店特约商户号路由')
})
