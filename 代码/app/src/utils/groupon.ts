// 团购（整改 C）几处页面共用的小工具：平台的叫法、代金券和团购券给人看的样子、券码的洗法和尾号。
// 颜色只用紫色（--violet，表示团购券），平台靠字区分，不另加颜色。
import { yuan } from './format'

/** 平台的叫法，下标就是编号：1 美团（含大众点评） 2 抖音 */
export const PLATFORM = ['', '美团', '抖音']
/** 各平台验券、撤销验券用的商家 App，下标就是编号。退券时提醒去这里撤销 */
export const PLATFORM_APP = ['', '美团经营宝', '抖音来客']

/** 平台的叫法。以前记的团购券没有平台，写"平台未记" */
export function platformName(platform?: number | null): string {
  return PLATFORM[platform || 0] || '平台未记'
}

/** 代金券给人看的样子："58 代 100"（售价代券面）。金额单位：分 */
export function voucherText(g: { price: number; face?: number | null }): string {
  return `${yuan(g.price)} 代 ${yuan(g.face || 0)}`
}

/**
 * 一次记的团购券给人看的样子："美团 · 双人特调 ×2"。代金券写项目名（"美团 · 58 代 100"），手填的写"手填"（"美团 · 手填 ×3"）；
 * 以前记的没有平台："平台未记 · 手填"。count 是同一次记了几张，1 张不写
 */
export function couponLabel(p: { grouponPlatform?: number | null; grouponName?: string | null }, count = 1): string {
  return `${platformName(p.grouponPlatform)} · ${p.grouponName || '手填'}${count > 1 ? ' ×' + count : ''}`
}

/** 券码只给人看最后 6 位，长的写成"…567812"；6 位以内的原样。跟后端 BarGrouponMath.codeTail 一样 */
export function codeTail(code?: string | null): string {
  if (!code) return ''
  const chars = Array.from(code)
  return chars.length <= 6 ? code : '…' + chars.slice(-6).join('')
}

/** 团购券面板选项里的一项：单上的一行套餐、一个代金券、手填（components/GrouponSheet.vue） */
export interface GrouponOpt {
  key: string
  type: number
  name: string
  /** 名字下面的小字：套餐"¥99 · 待收 1 张"；代金券的名字跟"58 代 100"不一样时写它 */
  meta: string
  /** 最多几张 */
  max: number
  /** 一张记多少：套餐是团购价，代金券是售价，手填是 0 */
  price: number
  /** 代金券的券面 */
  face: number
  itemId?: number
  grouponId?: number
}

/**
 * 记团购券上一次没做成（报错、回包丢了、记上了但后面取账失败）时交出去的那一份：平台、选的哪一项（存一份快照）、几张、
 * 手填的金额、券码。结账页记着它（收尾时加），关了面板再开同一张单原样恢复，不回到第一项、1 张：
 * 刷新回来的账让选项、上限变了，照刷新后的现算会把交出去的东西改掉，结账页按签名换了新编号，后端就当成新的一次再记一遍。
 * 做成了、或者后端报"操作编号重复了"才清掉
 */
export interface GrouponDraft {
  platform: number
  opt: GrouponOpt
  count: number
  amountText: string
  codes: string[]
}

/**
 * 券码洗一遍：去掉所有空白（空格、全角空格、换行……），美团显示成"1234 5678 9012"的跟"123456789012"算同一个。
 * 跟后端 BarGrouponMath.cleanCode 一样（后端存、查重都用洗过的，这里只是先在面板上查同一次有没有填重）
 */
export function cleanCode(s?: string | null): string {
  return (s || '').replace(/[\s\u001c-\u001f]/g, '')
}
