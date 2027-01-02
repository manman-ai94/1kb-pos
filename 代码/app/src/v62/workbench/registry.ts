import { me, view } from '@/utils/session'
import { state as coreState, tmp as coreTmp, showToast, switchTab, openOverlay } from '../core'
import { openNewLockerModal } from '../logic/lockers'
import { live, OWNER_ONLY_WB_MODULES, shopWbAllow, shopCan, shopCanModule, shopCanPromo } from '../live'
import { openShopScreen, openShopSignerSheet, openShopOpenGiftSheet } from '../logic/shop63'
import { openSubShopOverlay } from '../shopBridge'
import { openMemberSheet } from '../logic/member63'
import { openV63ReconModal, openV63TeamModal, openLockerExpiringModal } from '../logic/board63'
import { openShiftCloseModal, openAddExpenseModal } from '../logic/more'
import { openCreditTabsModal, openAuditModal, openClosingPosterModal } from '../logic/boss'

export type WbGroupId = 'goods' | 'member' | 'mkt' | 'wine' | 'stock' | 'report' | 'staff' | 'shop'

export interface WbGroupDef {
  id: WbGroupId
  name: string
  icon: string
  summary: string
}

export interface WbFeatureDef {
  id: string
  group: WbGroupId
  name: string
  desc: string
  icon: string
  live: boolean
  staff: boolean
  accent?: boolean
  needShopAdmin?: boolean
  needMemberModule?: boolean
  needCash?: boolean
  needShift?: boolean
  liveOnly?: boolean
  plannedHint?: string
}

export type WbPresetCardId = 'basic_setup' | 'finance'

export interface WbPresetCardDef {
  id: WbPresetCardId
  name: string
  drawerName: string
  icon: string
  featureIds: string[]
  labelOverrides?: Record<string, string>
}

export const WB_ICON_PATH = (name: string): string => `/static/wb-icons/${name}.png`

export const WB_GROUPS: WbGroupDef[] = [
  { id: 'goods', name: '商品', icon: 'goods', summary: '商品 · 分类 · 套餐 · 促销品 · 做法 · 沽清' },
  { id: 'member', name: '会员', icon: 'member_card', summary: '列表 · 办卡 · 充值 · 发券' },
  { id: 'mkt', name: '营销', icon: 'voucher', summary: '礼券 · 折扣 · 拼桌 · 抽奖' },
  { id: 'wine', name: '存酒', icon: 'wine_mgr', summary: '存酒 · 取酒 · 审核 · 存酒库' },
  { id: 'stock', name: '库存', icon: 'stock', summary: '库存 · 采购 · 出库 · 盘点 · 回收' },
  { id: 'report', name: '报表', icon: 'rpt_biz', summary: '营业 · 每日汇总 · 桌台 · 商品 · 促销 · 优惠 · 签单' },
  { id: 'staff', name: '员工', icon: 'staff_mgr', summary: '员工 · 审批 · 部门 · 职位 · 提成规则' },
  { id: 'shop', name: '门店', icon: 'shop_set', summary: '交班 · 支出 · 风控 · 战报 · 桌台 · 打印' },
]

export const WB_FEATURES: WbFeatureDef[] = [
  // 商品 (7)
  { id: 'goods', group: 'goods', name: '商品', desc: '酒水上下架、标价与多规格管理', icon: 'goods', live: true, staff: false, needShopAdmin: true },
  { id: 'category', group: 'goods', name: '商品分类', desc: '分类排序、收银台/扫码/库存三端总开关', icon: 'goods', live: true, staff: false, needShopAdmin: true },
  { id: 'combo', group: 'goods', name: '商品套餐', desc: '店内酒水组合套餐与打包定价', icon: 'combo', live: false, staff: false },
  { id: 'promo_goods', group: 'goods', name: '促销品', desc: '批量设促销商品、促销员与双轨提成', icon: 'discount', live: true, staff: false, needShopAdmin: true },
  { id: 'recipe', group: 'goods', name: '做法管理', desc: '加冰、甜度、加料加价与关联商品', icon: 'recipe', live: true, staff: false, needShopAdmin: true },
  { id: 'soldout', group: 'goods', name: '商品沽清', desc: '缺货酒水沽清、限量防超卖与时段品', icon: 'soldout', live: true, staff: true },
  { id: 'time_window', group: 'goods', name: '时段品', desc: '按可售时段批量配置商品与分类自动售卖', icon: 'soldout', live: true, staff: false, needShopAdmin: true },
  // 会员 (6)
  { id: 'member_list', group: 'member', name: '会员列表', desc: '查看全部会员资料、余额与消费', icon: 'member_list', live: true, staff: true, needMemberModule: true },
  { id: 'member_add', group: 'member', name: '会员储值', desc: '现场帮客人办卡开户或储值充值', icon: 'member_add', live: true, staff: true, needMemberModule: true },
  { id: 'member_card', group: 'member', name: '会员等级设置', desc: '设置 V0–V9 等级升级规则与专属价/折扣', icon: 'member_card', live: true, staff: false, needShopAdmin: true, needMemberModule: true },
  { id: 'topup', group: 'member', name: '充值活动', desc: '配置充多少送多少的储值档位', icon: 'topup', live: true, staff: true, needMemberModule: true },
  { id: 'member_txn', group: 'member', name: '交易记录', desc: '会员交易记录，按时间、桌台、营销与酒水多维查消费', icon: 'member_txn', live: true, staff: true, needMemberModule: true },
  { id: 'member_coupon', group: 'member', name: '会员发券', desc: '给指定会员或熟客手动派发礼券', icon: 'member_coupon', live: true, staff: false, needShopAdmin: true, needMemberModule: true },
  // 营销 (4)
  { id: 'voucher', group: 'mkt', name: '礼券设置', desc: '新建商品券与代金券（纯优惠不计实收）', icon: 'voucher', live: true, staff: false, needShopAdmin: true, needMemberModule: true },
  { id: 'discount', group: 'mkt', name: '活动折扣', desc: '设置限时折扣、渠道与会员互斥开关', icon: 'discount', live: true, staff: false },
  { id: 'meetup', group: 'mkt', name: '拼桌', desc: '发起周二三四主题酒局，各扫各付', icon: 'meetup', live: false, staff: false, accent: true },
  { id: 'lottery', group: 'mkt', name: '抽奖', desc: '扫码付款抽礼券，带动现场复购', icon: 'lottery', live: false, staff: false },
  // 存酒 (5)
  { id: 'wine_mgr', group: 'wine', name: '存酒管理', desc: '帮客人拍照存酒并生成取酒凭证', icon: 'wine_mgr', live: true, staff: true },
  { id: 'wine_take', group: 'wine', name: '取酒', desc: '进入智能取酒核验客人存酒并出酒上桌', icon: 'wine_take', live: true, staff: true },
  { id: 'wine_audit', group: 'wine', name: '入库审核', desc: '审核店员提交的存酒入库申请', icon: 'wine_audit', live: true, staff: true, liveOnly: true },
  { id: 'wine_status', group: 'wine', name: '存酒唤醒', desc: '查看在存、临期与即将到期酒水', icon: 'wine_status', live: true, staff: true },
  { id: 'wine_vault', group: 'wine', name: '存酒', desc: '登记客人存酒并生成存酒黑卡（可选桌台）', icon: 'wine_vault', live: true, staff: true },
  // 库存 (5) — 1.1.0 Batch 3 全量点亮（Helium P2-17：补 needShopAdmin:true 并在可见性中放行 approveStock / 白名单授权仓管）
  { id: 'stock', group: 'stock', name: '库存', desc: '实时余量、负库存与预警速查及流水明细', icon: 'stock', live: true, staff: false, needShopAdmin: true, liveOnly: true },
  { id: 'stock_in', group: 'stock', name: '采购入库', desc: 'CG/TL/BY 入库多规格折算与双审核', icon: 'stock_in', live: true, staff: false, needShopAdmin: true, liveOnly: true },
  { id: 'stock_out', group: 'stock', name: '商品出库', desc: 'TH/BS/LY 退货报损领用出库与双审核', icon: 'stock_out', live: true, staff: false, needShopAdmin: true, liveOnly: true },
  { id: 'stock_check', group: 'stock', name: '盘点', desc: '按分类实盘校准与盘亏盘盈自动分析', icon: 'stock_check', live: true, staff: false, needShopAdmin: true, liveOnly: true },
  { id: 'wine_recycle', group: 'stock', name: '回收酒水', desc: '整瓶回收提成、审核与 HS 统一入库', icon: 'wine_recycle', live: true, staff: true, liveOnly: true },
  // 报表 (12；v1.4.0 #10 现金支出/风控验收/打烊战报移入门店，签单未回置末尾；#11 统一命名；#12/#13/#14 新增三大报表)
  { id: 'rpt_biz', group: 'report', name: '营业报表', desc: '按日或按月汇总实收与各渠道账', icon: 'rpt_biz', live: true, staff: false },
  { id: 'rpt_daily', group: 'report', name: '每日营业汇总', desc: '按营业日汇总营业额、实收、会员与6渠道明细', icon: 'rpt_biz', live: true, staff: false },
  { id: 'rpt_table', group: 'report', name: '桌台状况', desc: '单日开台率、翻台率与各桌台消费排行', icon: 'table_mgr', live: true, staff: false },
  { id: 'rpt_goods', group: 'report', name: '商品状况', desc: '查看商品销售金额、赠送、验券与单品出品排行', icon: 'rpt_sales', live: true, staff: false },
  { id: 'rpt_mkt', group: 'report', name: '营销业绩', desc: '营销业绩报表，追踪礼券、活动与带单转化', icon: 'rpt_mkt', live: true, staff: false },
  { id: 'rpt_staff', group: 'report', name: '点单业绩', desc: '点单业绩报表，核算点单计提与固定提成', icon: 'rpt_staff', live: true, staff: false },
  { id: 'rpt_promo', group: 'report', name: '促销报表', desc: '按桌台与人员/部门树汇总促销金额与提成', icon: 'discount', live: true, staff: false },
  { id: 'rpt_discount', group: 'report', name: '优惠汇总', desc: '核查代金券、折扣、抹零及礼券发券与验券', icon: 'voucher', live: true, staff: false },
  { id: 'rpt_order', group: 'report', name: '订单报表', desc: '按营业日回溯全部结清与退款单', icon: 'rpt_order', live: true, staff: false },
  { id: 'rpt_gift', group: 'report', name: '员工赠送', desc: '明细核查每笔赠酒原因、月度限额与金额', icon: 'rpt_gift', live: true, staff: false },
  { id: 'ai_copilot', group: 'report', name: 'AI副驾驶', desc: '智能叫回熟客、查账异动与建议', icon: 'ai_copilot', live: false, staff: false, accent: true },
  { id: 'credit_tabs', group: 'report', name: '挂账状况', desc: '查看挂账统计与订单明细，支持回款、审核、反审与原路撤销', icon: 'member_txn', live: true, staff: false, liveOnly: true },
  // 员工 (5；v1.4.0 #17 新增员工审批直达入口)
  { id: 'staff_mgr', group: 'staff', name: '员工管理', desc: '工号、部门归属、月度赠额与操作日志', icon: 'staff_mgr', live: true, staff: false, needShopAdmin: true },
  { id: 'staff_apply', group: 'staff', name: '员工审批', desc: '审核员工自助注册申请并支持批量通过/拒绝', icon: 'staff_mgr', live: true, staff: false, needShopAdmin: true, liveOnly: true },
  { id: 'dept_mgr', group: 'staff', name: '部门管理', desc: '多级树形部门、订台与提成开关配置', icon: 'dept_mgr', live: true, staff: false, needShopAdmin: true, liveOnly: true },
  { id: 'role_mgr', group: 'staff', name: '职位管理', desc: '6 大区精细权限矩阵与金额隐私遮罩', icon: 'role_mgr', live: true, staff: false, needShopAdmin: true },
  { id: 'comm_rule', group: 'staff', name: '提成规则', desc: '点单业绩阶梯提成比例与单品固定提成', icon: 'rpt_staff', live: true, staff: false, needShopAdmin: true, liveOnly: true },
  // 门店 (14；v1.3.0 #15 开台例送已迁入桌台管理顶栏；v1.4.0 #10 记现金支出/风控验收/打烊战报迁入门店)
  { id: 'shift_close', group: 'shop', name: '交班对账', desc: '先点当班现金再核账，提交交班单', icon: 'stock_check', live: true, staff: true, needShift: true },
  { id: 'cash_expense', group: 'shop', name: '记现金支出', desc: '登记冰块、水果、采购等当班零散现金支出', icon: 'pay_way', live: true, staff: true, needCash: true },
  { id: 'my_approvals', group: 'shop', name: '审批记录', desc: '查看退品、换品与超额赠酒审批进度', icon: 'wine_audit', live: true, staff: true, liveOnly: true },
  { id: 'audit_log', group: 'shop', name: '风控与验收', desc: '验收交班单与核查退品赠酒风控日志', icon: 'wine_audit', live: true, staff: false, liveOnly: true },
  { id: 'closing_poster', group: 'shop', name: '打烊战报', desc: '生成隐藏金额的今晚营业战报，方便发朋友圈', icon: 'rpt_biz', live: true, staff: false, liveOnly: true },
  // v1.4.0 #21（K3）：签单人已收口为员工额度模型，工作台隐藏「常用签单人」入口（保留后端只读兼容）
  { id: 'shop_set', group: 'shop', name: '门店设置', desc: '门店资料、定位营业时段、宣传图与证照公示', icon: 'shop_set', live: true, staff: false, needShopAdmin: true, liveOnly: true },
  { id: 'param_set', group: 'shop', name: '参数设置', desc: '自动抹零、审批开关、桌台配色与定时清台日结', icon: 'param_set', live: true, staff: false, needShopAdmin: true },
  { id: 'pay_way', group: 'shop', name: '支付方式', desc: '收银/扫码开关、业绩占比、计入实收与自定义收款', icon: 'pay_way', live: true, staff: false, needShopAdmin: true },
  { id: 'sms_log', group: 'shop', name: '短信记录', desc: '查看全量业务短信发送记录与 22 项开关', icon: 'sms_log', live: true, staff: false, needShopAdmin: true, liveOnly: true },
  { id: 'qr_order', group: 'shop', name: '扫码点单', desc: '生成桌贴码与客人端扫码点单开关', icon: 'qr_order', live: true, staff: false, needShopAdmin: true },
  { id: 'table_mgr', group: 'shop', name: '桌台管理', desc: '增改桌号、区域分组、低消与开台例送', icon: 'table_mgr', live: true, staff: false, needShopAdmin: true },
  { id: 'out_dept', group: 'shop', name: '出品部门', desc: '拆分吧台与厨房出品分单归属', icon: 'out_dept', live: true, staff: false, needShopAdmin: true },
  { id: 'printer', group: 'shop', name: '打印机设置', desc: '绑定云打印机与各出品口出票规则', icon: 'printer', live: true, staff: false, needShopAdmin: true, liveOnly: true },
]

export const WB_PRESET_CARDS: WbPresetCardDef[] = [
  {
    id: 'basic_setup',
    name: '基础设置',
    drawerName: '基础设置卡片',
    icon: 'shop_set',
    featureIds: ['table_mgr', 'category', 'goods', 'topup', 'out_dept', 'printer', 'shop_set', 'stock_in'],
  },
  {
    id: 'finance',
    name: '财务报表',
    drawerName: '财务卡片',
    icon: 'rpt_biz',
    featureIds: ['rpt_biz', 'rpt_daily', 'rpt_table', 'rpt_order', 'rpt_goods', 'rpt_mkt', 'rpt_staff', 'rpt_promo', 'rpt_discount', 'rpt_gift', 'member_txn'],
    labelOverrides: {
      member_txn: '会员交易记录',
    },
  },
]

export const DEFAULT_BOSS_CARDS: WbPresetCardId[] = ['basic_setup', 'finance']
export const DEFAULT_STAFF_CARDS: WbPresetCardId[] = []

export const WB_FEATURE_MAP: Record<string, WbFeatureDef> = WB_FEATURES.reduce((acc, f) => {
  acc[f.id] = f
  return acc
}, {} as Record<string, WbFeatureDef>)

export const MAX_WB_PINS = 20
export const DEFAULT_BOSS_PINS = ['wine_mgr', 'wine_take', 'goods', 'time_window', 'member_add', 'topup', 'table_mgr', 'rpt_biz', 'closing_poster']
export const DEFAULT_STAFF_PINS = ['wine_mgr', 'wine_take', 'member_add', 'topup', 'wine_status', 'wine_vault']

const REPORT_SENSITIVE_IDS = new Set([
  'rpt_biz', 'rpt_daily', 'rpt_table', 'rpt_goods', 'rpt_sales', 'rpt_output', 'rpt_mkt', 'rpt_staff',
  'rpt_promo', 'rpt_discount', 'rpt_order', 'rpt_gift',
  'credit_tabs', 'audit_log', 'closing_poster', 'member_txn',
])

function canOpenReportTile(moduleIds: string[]): boolean {
  if (!live.on) return true
  if (!view.ownOrPhone) return false
  if (me.owner || me.readOnly) return true
  const wbAllow = shopWbAllow()
  if (wbAllow !== null) {
    return moduleIds.some((id) => wbAllow.includes(id))
  }
  return !!view.boardData
}

export function isWbFeatureVisible(f: WbFeatureDef): boolean {
  const s = coreState as any
  if (f.liveOnly && !live.on) return false
  // 1.4.0 #18/#19 (Helium P0-5)：OWNER-only 高危项（pay_way / comm_rule / param_set）对非店主严禁强开假入口防 403
  if (live.on && !me.owner && !me.readOnly && OWNER_ONLY_WB_MODULES.includes(f.id as any)) {
    return false
  }
  // 公用平板锁屏红线（Helium L3 P1-1）：报表、风控与会员交易记录在公用平板未解锁前（无论是否配置白名单或店主登录）一律隐藏
  if (live.on && REPORT_SENSITIVE_IDS.has(f.id) && !view.ownOrPhone) {
    return false
  }
  // v1.7.0 #5 (L3 Carbon P1-5)：无桌直存入口「存酒(wine_vault)」严格要求桌台存酒 + 其他存酒双权，免向默认无权员工露出必报错磁贴
  if (f.id === 'wine_vault' && live.on && !me.owner && !(me.perms && me.perms.extPerms && me.perms.extPerms.tableWineStore !== false && me.perms.extPerms.tableWineStoreOther === true)) {
    return false
  }
  // 1.4.0 #18：职位自定义工作台模块白名单（非店主且显式配置了数组时生效；向下兼容旧 rpt_sales/rpt_output 映射 rpt_goods）
  const wbAllow = live.on && !me.owner && !me.readOnly && me.perms && me.perms.extPerms && Array.isArray(me.perms.extPerms.workbenchModules)
    ? me.perms.extPerms.workbenchModules
    : null
  if (wbAllow !== null) {
    const wbMatched = wbAllow.includes(f.id)
      || (f.id === 'rpt_goods' && (wbAllow.includes('rpt_sales') || wbAllow.includes('rpt_output')))
    if (!wbMatched) return false
    if (f.id === 'wine_audit' && !me.modules.includes('wine') && !me.modulesOff.includes('wine')) return false
    if (f.needMemberModule && (s.canCash === false || !s.memberOn)) return false
    if (f.needCash && (s.canCash === false || !me.perms.canCash)) return false
    if (f.needShift && !me.perms.canShift) return false
    return true
  }
  if (f.id === 'wine_audit' && live.on && !me.modules.includes('wine') && !me.modulesOff.includes('wine')) return false
  if (f.id === 'discount' && live.on && !shopCanPromo()) return false
  const canPromoTile = f.id === 'discount' && live.on && shopCanPromo()
  const isBoardReportTile = f.id === 'rpt_biz' || f.id === 'rpt_daily' || f.id === 'rpt_table' || f.id === 'rpt_goods'
    || f.id === 'rpt_sales' || f.id === 'rpt_output' || f.id === 'rpt_staff' || f.id === 'rpt_promo'
    || f.id === 'rpt_discount' || f.id === 'rpt_gift'
  if (isBoardReportTile && live.on && !view.boardData) return false
  const canBoardReportTile = isBoardReportTile && live.on && view.boardData
  const isStockTile = f.id === 'stock' || f.id === 'stock_in' || f.id === 'stock_out' || f.id === 'stock_check'
  const canStockTile = isStockTile && live.on && (
    shopCan()
    || !!(me.perms && me.perms.canSeeBooks)
    || !!(me.perms && me.perms.extPerms && me.perms.extPerms.approveStock)
  )
  if (f.needShopAdmin && live.on && !shopCan() && !canStockTile) return false
  if (f.needCash && live.on && !me.owner && (s.canCash === false || !me.perms.canCash)) return false
  if (f.needShift && live.on && !me.owner && !me.perms.canShift) return false
  if (f.needMemberModule && live.on && (s.canCash === false || !s.memberOn)) {
    return false
  }
  const isBoss = s.role === 'boss'
  if (!isBoss && !f.staff) {
    if (canStockTile || canPromoTile || canBoardReportTile) return true
    return f.needShopAdmin ? live.on && shopCan() : false
  }
  return true
}

export function canAccessWbFeature(id: string): boolean {
  const f = WB_FEATURE_MAP[id]
  return !!f && isWbFeatureVisible(f)
}

/** v1.7.0 #8：工作台顶部 7 模块（4 格 Bento + 2 颗当班胶囊 + 1 条经营体检） */
export type WbTopModuleId =
  | 'wb_approvals'
  | 'wb_orders'
  | 'wb_clear'
  | 'wb_reservations'
  | 'shift_close'
  | 'cash_expense'
  | 'wb_leak_check'

/**
 * v1.7.0 #8：统一判定工作台顶部 7 模块可见性：
 * - 公用平板锁屏红线：经营体检（wb_leak_check）在未解锁（!view.ownOrPhone）前一律强制隐藏；
 * - 显式配置了 workbenchModules 白名单时严格只渲染白名单内已勾选模块（老职位不自动保留），其中交班/记现金支出仍叠加岗位基础开关；
 * - 未开启白名单的职位维持默认规则（店主全显，非店主不含经营体检）。
 */
export function isWbTopModuleVisible(id: WbTopModuleId): boolean {
  const s = coreState as any
  if (!live.on) {
    if (id === 'wb_leak_check') return s.role === 'boss'
    return true
  }
  if (id === 'wb_leak_check' && !view.ownOrPhone) return false
  if (me.owner || me.readOnly) return true
  const wbAllow = shopWbAllow()
  if (wbAllow !== null) {
    if (!wbAllow.includes(id)) return false
    if (id === 'shift_close') return !!me.perms.canShift
    if (id === 'cash_expense') return s.canCash !== false && !!me.perms.canCash
    return true
  }
  if (id === 'wb_leak_check') return false
  if (id === 'shift_close') return !!me.perms.canShift
  if (id === 'cash_expense') return s.canCash !== false && !!me.perms.canCash
  return true
}

function pinStorageKey(): string {
  const s = coreState as any
  const shopKey = live.on ? String(me.shopId || me.shopName || 'live') : 'demo'
  const userKey = live.on ? String(me.userId || me.nickname || s.role) : String(s.role || 'boss')
  return `bar_v62_wb_pins_v1_${shopKey}_${userKey}`
}

export function loadWbPins(): string[] {
  const s = coreState as any
  const base = s.role === 'boss' ? DEFAULT_BOSS_PINS : DEFAULT_STAFF_PINS
  const fallback = base.filter((id) => WB_FEATURE_MAP[id] && isWbFeatureVisible(WB_FEATURE_MAP[id]))
  try {
    const raw = uni.getStorageSync(pinStorageKey())
    if (Array.isArray(raw) && raw.length > 0) {
      const seen = new Set<string>()
      const valid: string[] = []
      for (const rawId of raw) {
        if (typeof rawId !== 'string') continue
        const id = (rawId === 'rpt_sales' || rawId === 'rpt_output') ? 'rpt_goods' : rawId
        if (seen.has(id)) continue
        if (WB_FEATURE_MAP[id] && isWbFeatureVisible(WB_FEATURE_MAP[id])) {
          seen.add(id)
          valid.push(id)
        }
      }
      if (valid.length > 0) return valid.slice(0, MAX_WB_PINS)
    }
  } catch (e) {}
  return fallback.slice(0, MAX_WB_PINS)
}

export function saveWbPins(ids: string[]): void {
  try {
    uni.setStorageSync(pinStorageKey(), ids.slice(0, MAX_WB_PINS))
  } catch (e) {}
}

function cardStorageKey(): string {
  const s = coreState as any
  const shopKey = live.on ? String(me.shopId || me.shopName || 'live') : 'demo'
  const userKey = live.on ? String(me.userId || me.nickname || s.role) : String(s.role || 'boss')
  return `bar_v62_wb_cards_v1_${shopKey}_${userKey}`
}

export function loadWbCards(): WbPresetCardId[] {
  const s = coreState as any
  const validSet = new Set<string>(WB_PRESET_CARDS.map((c) => c.id))
  try {
    const raw = uni.getStorageSync(cardStorageKey())
    if (Array.isArray(raw)) {
      return Array.from(new Set(raw.filter((id): id is WbPresetCardId => typeof id === 'string' && validSet.has(id))))
    }
  } catch (e) {}
  return s.role === 'boss' ? DEFAULT_BOSS_CARDS.slice() : DEFAULT_STAFF_CARDS.slice()
}

export function saveWbCards(ids: WbPresetCardId[]): void {
  try {
    const validSet = new Set<string>(WB_PRESET_CARDS.map((c) => c.id))
    const clean = Array.from(new Set(ids.filter((id): id is WbPresetCardId => validSet.has(id))))
    uni.setStorageSync(cardStorageKey(), clean)
  } catch (e) {}
}

export type WbDispatchResult = 'handled' | 'planned' | 'open_params'

export function dispatchWbFeature(f: WbFeatureDef): WbDispatchResult {
  const s = coreState as any
  if (!f.live) return 'planned'
  if (!isWbFeatureVisible(f)) {
    showToast('暂无权限访问', true)
    return 'handled'
  }

  switch (f.id) {
    case 'goods':
      openShopScreen('menu')
      return 'handled'
    case 'category':
      openShopScreen('category')
      return 'handled'
    case 'promo_goods':
      openShopScreen('promo_goods')
      return 'handled'
    case 'recipe':
      openShopScreen('recipe')
      return 'handled'
    case 'soldout':
      openShopScreen('soldout')
      return 'handled'
    case 'time_window':
      openShopScreen('time_window')
      return 'handled'
    case 'member_list':
      if (live.on) openShopScreen('members', { tab: 'list' })
      else openMemberSheet()
      return 'handled'
    case 'member_card':
      openShopScreen('members', { tab: 'levels' })
      return 'handled'
    case 'member_add':
      openMemberSheet()
      return 'handled'
    case 'member_txn':
      if (!live.on) { showToast('会员交易记录：登录真账号以后才能用', true); return 'handled' }
      if (!view.ownOrPhone) { showToast('当前公用平板已锁定，请先在「我的」解锁后再看会员交易记录', true); return 'handled' }
      uni.navigateTo({ url: '/sub-report/member-txn/index' })
      return 'handled'
    case 'member_coupon':
      if (!live.on) { showToast('会员发券：登录真账号以后才能用', true); return 'handled' }
      openSubShopOverlay('MemberIssueCouponModal', {})
      return 'handled'
    case 'topup':
    case 'voucher':
      if (live.on && shopCanModule('voucher', 'topup')) openShopScreen('rules', { mode: 'topup' })
      else openMemberSheet()
      return 'handled'
    case 'discount':
      openShopScreen('promos')
      return 'handled'
    case 'wine_mgr':
      s.subScreen = 'lockers'
      return 'handled'
    case 'wine_take':
      // 1.0.10 昨日-18：点击工作台「取酒」直接进入智能取酒，顶部带桌台选择下拉框
      openOverlay('SmartTakeWineModal', { tid: '', fromWorkbench: true })
      return 'handled'
    case 'wine_vault':
      // 1.0.10 昨日-20：工作台「存酒」直接弹出存酒界面，顶部带桌台下拉框且默认不选
      openNewLockerModal('新存', '', undefined)
      return 'handled'
    case 'wine_audit':
      ;(coreTmp as any).returnToWorkClearBoard = null
      s._approvalInitTab = 'wine'
      s.subScreen = 'approvals'
      return 'handled'
    case 'wine_status':
      if (s.role === 'boss' && !s.wakeHidden) openLockerExpiringModal(null)
      else s.subScreen = 'lockers'
      return 'handled'
    case 'stock':
      if (!live.on) { showToast('库存管理需登录真门店账号使用', true); return 'handled' }
      uni.navigateTo({ url: '/sub-manage/stock/index' })
      return 'handled'
    case 'stock_in':
      if (!live.on) { showToast('采购入库需登录真门店账号使用', true); return 'handled' }
      uni.navigateTo({ url: '/sub-manage/stock-doc/index?dir=in' })
      return 'handled'
    case 'stock_out':
      if (!live.on) { showToast('商品出库需登录真门店账号使用', true); return 'handled' }
      uni.navigateTo({ url: '/sub-manage/stock-doc/index?dir=out' })
      return 'handled'
    case 'stock_check':
      if (!live.on) { showToast('库存盘点需登录真门店账号使用', true); return 'handled' }
      uni.navigateTo({ url: '/sub-manage/stock-check/index' })
      return 'handled'
    case 'wine_recycle':
      if (!live.on) { showToast('回收酒水需登录真门店账号使用', true); return 'handled' }
      uni.navigateTo({ url: '/sub-manage/wine-recycle/index' })
      return 'handled'
    case 'rpt_biz':
      if (live.on) {
        if (!canOpenReportTile(['rpt_biz'])) {
          showToast('当前职位未开启经营报表查看权限，请联系店主', true)
          return 'handled'
        }
        uni.navigateTo({ url: '/sub-report/biz/index' })
        return 'handled'
      }
      openV63ReconModal()
      return 'handled'
    case 'rpt_daily':
      if (live.on) {
        if (!canOpenReportTile(['rpt_daily'])) {
          showToast('当前职位未开启经营报表查看权限，请联系店主', true)
          return 'handled'
        }
        uni.navigateTo({ url: '/sub-report/daily-summary/index' })
        return 'handled'
      }
      switchTab('dashboard')
      showToast('演示模式：请登录真店账号查看「每日营业汇总」')
      return 'handled'
    case 'rpt_promo':
      if (live.on) {
        if (!canOpenReportTile(['rpt_promo'])) {
          showToast('当前职位未开启经营报表查看权限，请联系店主', true)
          return 'handled'
        }
        uni.navigateTo({ url: '/sub-report/promo/index' })
        return 'handled'
      }
      switchTab('dashboard')
      showToast('演示模式：请登录真店账号查看「促销报表」')
      return 'handled'
    case 'rpt_discount':
      if (live.on) {
        if (!canOpenReportTile(['rpt_discount'])) {
          showToast('当前职位未开启经营报表查看权限，请联系店主', true)
          return 'handled'
        }
        uni.navigateTo({ url: '/sub-report/discount/index' })
        return 'handled'
      }
      switchTab('dashboard')
      showToast('演示模式：请登录真店账号查看「优惠汇总」')
      return 'handled'
    case 'rpt_table':
      if (live.on) {
        if (!canOpenReportTile(['rpt_table'])) {
          showToast('当前职位未开启经营报表查看权限，请联系店主', true)
          return 'handled'
        }
        uni.navigateTo({ url: '/sub-report/tables/index' })
        return 'handled'
      }
      switchTab('dashboard')
      showToast('演示模式：请登录真店账号查看「桌台状况」')
      return 'handled'
    case 'cash_expense':
      openAddExpenseModal()
      return 'handled'
    case 'credit_tabs':
      openCreditTabsModal()
      return 'handled'
    case 'audit_log':
      openAuditModal()
      return 'handled'
    case 'closing_poster':
      openClosingPosterModal()
      return 'handled'
    case 'rpt_mkt':
      openV63TeamModal()
      return 'handled'
    case 'rpt_order':
      s.subScreen = 'orders'
      return 'handled'
    case 'rpt_goods':
    case 'rpt_sales':
    case 'rpt_output':
      if (live.on) {
        if (!canOpenReportTile(['rpt_goods', 'rpt_sales', 'rpt_output'])) {
          showToast('当前职位未开启经营报表查看权限，请联系店主', true)
          return 'handled'
        }
        uni.navigateTo({ url: f.id === 'rpt_output' ? '/sub-report/goods/index?mode=output' : '/sub-report/goods/index' })
        return 'handled'
      }
      switchTab('dashboard')
      showToast(`请在看板查看「${f.name}」`)
      return 'handled'
    case 'rpt_staff':
      if (live.on) {
        if (!canOpenReportTile(['rpt_staff'])) {
          showToast('当前职位未开启经营报表查看权限，请联系店主', true)
          return 'handled'
        }
        uni.navigateTo({ url: '/sub-report/waiter/index' })
        return 'handled'
      }
      switchTab('dashboard')
      showToast('演示模式：请登录真店账号查看「点单业绩」')
      return 'handled'
    case 'rpt_gift':
      if (live.on) {
        if (!canOpenReportTile(['rpt_gift'])) {
          showToast('当前职位未开启经营报表查看权限，请联系店主', true)
          return 'handled'
        }
        uni.navigateTo({ url: '/sub-report/gift/index' })
        return 'handled'
      }
      switchTab('dashboard')
      showToast('演示模式：请登录真店账号查看「员工赠送」')
      return 'handled'
    case 'dept_mgr':
      if (!live.on) {
        showToast('部门管理需登录真门店账号使用', true)
        return 'handled'
      }
      uni.navigateTo({ url: '/sub-manage/dept/index' })
      return 'handled'
    case 'staff_mgr':
      if (live.on) uni.navigateTo({ url: '/sub-manage/staff/index?tab=staff' })
      else openShopScreen('staff')
      return 'handled'
    case 'staff_apply':
      if (!live.on) {
        showToast('员工审批需登录真门店账号使用', true)
        return 'handled'
      }
      uni.navigateTo({ url: '/sub-manage/staff/index?tab=apply' })
      return 'handled'
    case 'role_mgr':
      if (live.on) uni.navigateTo({ url: '/sub-manage/staff/index?tab=roles' })
      else openShopScreen('staff')
      return 'handled'
    case 'comm_rule':
      openShopScreen('rules', { mode: 'comm' })
      return 'handled'
    case 'shift_close':
      openShiftCloseModal()
      return 'handled'
    case 'my_approvals':
      ;(coreTmp as any).returnToWorkClearBoard = null
      s.subScreen = 'approvals'
      return 'handled'
    case 'signer_mgr':
      openShopSignerSheet()
      return 'handled'
    // v1.3.0 #15：开台例送已从门店目录移除并挪入桌台管理顶栏，此处仅保留内部调度兜底兼容
    case 'open_gift':
      openShopOpenGiftSheet()
      return 'handled'
    case 'shop_set':
      if (!live.on) {
        showToast('门店设置需登录真门店账号使用', true)
        return 'handled'
      }
      uni.navigateTo({ url: '/sub-manage/shop-setting/index?tab=profile' })
      return 'handled'
    case 'sms_log':
      if (!live.on) {
        showToast('短信记录需登录真门店账号使用', true)
        return 'handled'
      }
      uni.navigateTo({ url: '/sub-manage/sms-log/index' })
      return 'handled'
    case 'param_set':
      if (live.on && !me.owner) {
        showToast('参数设置仅店主可用', true)
        return 'handled'
      }
      if (live.on) {
        uni.navigateTo({ url: '/sub-manage/shop-setting/index?tab=params' })
        return 'handled'
      }
      return 'open_params'
    case 'pay_way':
      if (!live.on) {
        showToast('支付方式管理需登录真门店账号使用', true)
        return 'handled'
      }
      uni.navigateTo({ url: '/sub-manage/pay-method/index' })
      return 'handled'
    case 'qr_order':
    case 'table_mgr':
      openShopScreen('tables')
      return 'handled'
    case 'out_dept':
      if (!live.on) {
        showToast('出品部门管理需登录真门店账号使用', true)
        return 'handled'
      }
      uni.navigateTo({ url: '/sub-manage/output-dept/index' })
      return 'handled'
    case 'printer':
      if (!live.on) {
        showToast('云打印机设置需登录真门店账号使用', true)
        return 'handled'
      }
      uni.navigateTo({ url: '/sub-manage/printer/index' })
      return 'handled'
    default:
      return 'planned'
  }
}
