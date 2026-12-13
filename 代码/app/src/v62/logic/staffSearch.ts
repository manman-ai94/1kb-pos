// 营销工号 + 中文首拼搜索 & 按开台类型配置默认营销（零外部依赖，H5 / 微信小程序全端通用）
export interface StaffChoice {
  code: string
  id: number
  name: string
  py: string
  isWalkIn?: boolean
}

export type OpenTypeId = 'walkin' | 'sales' | 'groupon' | 'vip'

export const OPEN_TYPES: { id: OpenTypeId; label: string }[] = [
  { id: 'walkin', label: '散台' },
  { id: 'sales', label: '营销' },
  { id: 'groupon', label: '团购' },
  { id: 'vip', label: '接待' },
]

export const STAFF_CURRENT_TOKEN = '__CURRENT__'
const STORAGE_KEY = 'bar:openTypeDefaultStaff:v1'

export const FACTORY_OPEN_DEFAULTS: Record<OpenTypeId, string> = {
  walkin: '自来客',
  sales: STAFF_CURRENT_TOKEN,
  groupon: '自来客',
  vip: '自来客',
}

// 常用汉字首拼直查表（覆盖酒吧员工/客情高频姓氏与名字，不依赖各端 localeCompare 差异）
const CHAR_PY: Record<string, string> = {
  阿:'a',艾:'a',安:'a',敖:'a',奥:'a',
  白:'b',柏:'b',包:'b',宝:'b',鲍:'b',贝:'b',毕:'b',边:'b',冰:'b',波:'b',博:'b',斌:'b',兵:'b',
  蔡:'c',曹:'c',常:'c',陈:'c',成:'c',程:'c',池:'c',楚:'c',川:'c',春:'c',聪:'c',崔:'c',翠:'c',超:'c',晨:'c',
  大:'d',戴:'d',丹:'d',邓:'d',丁:'d',东:'d',冬:'d',董:'d',杜:'d',段:'d',德:'d',迪:'d',朵:'d',达:'d',
  恩:'e',二:'e',
  范:'f',方:'f',芳:'f',房:'f',飞:'f',菲:'f',费:'f',丰:'f',风:'f',封:'f',冯:'f',凤:'f',福:'f',付:'f',傅:'f',帆:'f',凡:'f',峰:'f',
  高:'g',葛:'g',耿:'g',龚:'g',古:'g',谷:'g',顾:'g',关:'g',官:'g',光:'g',广:'g',桂:'g',郭:'g',国:'g',果:'g',刚:'g',钢:'g',
  海:'h',韩:'h',汉:'h',涵:'h',航:'h',豪:'h',浩:'h',皓:'h',何:'h',和:'h',贺:'h',黑:'h',红:'h',洪:'h',侯:'h',胡:'h',虎:'h',花:'h',华:'h',欢:'h',黄:'h',辉:'h',慧:'h',惠:'h',霍:'h',
  吉:'j',纪:'j',季:'j',佳:'j',家:'j',嘉:'j',贾:'j',江:'j',姜:'j',蒋:'j',娇:'j',杰:'j',洁:'j',金:'j',锦:'j',进:'j',京:'j',晶:'j',景:'j',静:'j',九:'j',久:'j',军:'j',君:'j',俊:'j',骏:'j',建:'j',健:'j',剑:'j',
  开:'k',凯:'k',康:'k',柯:'k',可:'k',客:'k',孔:'k',坤:'k',昆:'k',
  来:'l',兰:'l',岚:'l',蓝:'l',浪:'l',老:'l',乐:'l',雷:'l',磊:'l',冷:'l',黎:'l',李:'l',理:'l',力:'l',丽:'l',利:'l',立:'l',连:'l',莲:'l',良:'l',梁:'l',亮:'l',廖:'l',林:'l',琳:'l',灵:'l',凌:'l',刘:'l',柳:'l',六:'l',龙:'l',楼:'l',卢:'l',鲁:'l',陆:'l',露:'l',路:'l',吕:'l',罗:'l',洛:'l',骆:'l',伦:'l',
  马:'m',麦:'m',满:'m',曼:'m',毛:'m',梅:'m',美:'m',妹:'m',孟:'m',梦:'m',米:'m',苗:'m',敏:'m',明:'m',铭:'m',鸣:'m',莫:'m',墨:'m',木:'m',穆:'m',
  娜:'n',南:'n',楠:'n',妮:'n',倪:'n',年:'n',念:'n',宁:'n',牛:'n',暖:'n',诺:'n',
  欧:'o',
  潘:'p',庞:'p',培:'p',裴:'p',佩:'p',彭:'p',鹏:'p',平:'p',萍:'p',蒲:'p',
  七:'q',戚:'q',齐:'q',奇:'q',琪:'q',琦:'q',棋:'q',启:'q',起:'q',千:'q',钱:'q',强:'q',乔:'q',巧:'q',秦:'q',琴:'q',青:'q',清:'q',晴:'q',庆:'q',秋:'q',邱:'q',球:'q',曲:'q',全:'q',泉:'q',群:'q',
  然:'r',冉:'r',饶:'r',任:'r',荣:'r',蓉:'r',柔:'r',如:'r',茹:'r',瑞:'r',睿:'r',润:'r',若:'r',
  三:'s',沙:'s',山:'s',珊:'s',商:'s',上:'s',尚:'s',邵:'s',少:'s',申:'s',沈:'s',神:'s',生:'s',升:'s',盛:'s',诗:'s',师:'s',施:'s',十:'s',石:'s',时:'s',史:'s',世:'s',仕:'s',舒:'s',书:'s',树:'s',帅:'s',双:'s',水:'s',顺:'s',思:'s',斯:'s',司:'s',松:'s',宋:'s',苏:'s',素:'s',孙:'s',
  台:'t',太:'t',泰:'t',谭:'t',谈:'t',汤:'t',唐:'t',堂:'t',涛:'t',陶:'t',桃:'t',腾:'t',天:'t',田:'t',甜:'t',铁:'t',婷:'t',亭:'t',通:'t',同:'t',童:'t',彤:'t',桐:'t',涂:'t',团:'t',
  万:'w',汪:'w',王:'w',旺:'w',威:'w',微:'w',薇:'w',韦:'w',维:'w',伟:'w',卫:'w',魏:'w',温:'w',文:'w',闻:'w',雯:'w',翁:'w',吴:'w',五:'w',武:'w',舞:'w',伍:'w',
  西:'x',希:'x',夕:'x',溪:'x',熙:'x',席:'x',夏:'x',仙:'x',先:'x',贤:'x',显:'x',香:'x',祥:'x',翔:'x',向:'x',肖:'x',萧:'x',小:'x',晓:'x',笑:'x',谢:'x',心:'x',欣:'x',新:'x',鑫:'x',信:'x',星:'x',兴:'x',邢:'x',熊:'x',修:'x',秀:'x',徐:'x',许:'x',旭:'x',轩:'x',宣:'x',玄:'x',雪:'x',薛:'x',
  雅:'y',亚:'y',严:'y',言:'y',颜:'y',燕:'y',艳:'y',彦:'y',阳:'y',杨:'y',洋:'y',姚:'y',耀:'y',叶:'y',夜:'y',一:'y',伊:'y',依:'y',仪:'y',宜:'y',怡:'y',义:'y',艺:'y',易:'y',毅:'y',逸:'y',殷:'y',银:'y',尹:'y',英:'y',樱:'y',盈:'y',颖:'y',永:'y',勇:'y',优:'y',尤:'y',游:'y',友:'y',有:'y',于:'y',余:'y',俞:'y',鱼:'y',宇:'y',羽:'y',雨:'y',玉:'y',育:'y',郁:'y',元:'y',园:'y',袁:'y',原:'y',圆:'y',远:'y',月:'y',悦:'y',越:'y',云:'y',芸:'y',韵:'y',
  曾:'z',查:'z',翟:'z',詹:'z',展:'z',占:'z',战:'z',张:'z',章:'z',长:'z',招:'z',昭:'z',赵:'z',照:'z',哲:'z',珍:'z',真:'z',振:'z',震:'z',镇:'z',郑:'z',政:'z',正:'z',之:'z',知:'z',芝:'z',枝:'z',志:'z',治:'z',智:'z',中:'z',忠:'z',钟:'z',仲:'z',周:'z',洲:'z',朱:'z',珠:'z',竹:'z',祝:'z',庄:'z',壮:'z',卓:'z',子:'z',紫:'z',自:'z',宗:'z',总:'z',邹:'z',祖:'z',左:'z',佐:'z',
}

// 兜底首拼边界字（遇到罕见汉字时用 zh-CN localeCompare 定位声母）
const BOUNDARY_CHARS = '阿芭擦搭蛾发噶哈击喀垃妈拿哦啪期然撒塌挖昔压匝'
const BOUNDARY_LETTERS = 'abcdefghjklmnopqrstwxyz'

function charInitial(ch: string): string {
  if (!ch) return ''
  if (/[A-Za-z0-9]/.test(ch)) return ch.toLowerCase()
  if (CHAR_PY[ch]) return CHAR_PY[ch]
  if (/[\u4e00-\u9fa5]/.test(ch)) {
    try {
      for (let i = BOUNDARY_CHARS.length - 1; i >= 0; i--) {
        if (ch.localeCompare(BOUNDARY_CHARS[i], 'zh-CN') >= 0) {
          return BOUNDARY_LETTERS[i]
        }
      }
    } catch (e) {}
  }
  return ''
}

export function pinyinInitials(text: string): string {
  const s = String(text || '').trim()
  if (!s) return ''
  // 纯英文名（如 Jones）直接返回小写，支持前缀和片段匹配
  if (/^[A-Za-z0-9\s._-]+$/.test(s)) return s.toLowerCase().replace(/\s+/g, '')
  let out = ''
  for (let i = 0; i < s.length; i++) {
    out += charInitial(s[i])
  }
  return out
}

export function buildStaffChoices(staffOptions: any[], staffList: string[]): StaffChoice[] {
  const out: StaffChoice[] = [
    { code: '000', id: 0, name: '自来客', py: 'zlk', isWalkIn: true },
  ]
  if (Array.isArray(staffOptions) && staffOptions.length) {
    staffOptions.forEach((s, idx) => {
      const name = String(s.name || '').trim()
      if (!name || name === '自来客') return
      const code = s.code ? String(s.code).trim() : String(idx + 1).padStart(3, '0')
      out.push({
        code,
        id: Number(s.id) || 0,
        name,
        py: pinyinInitials(name),
      })
    })
    return out
  }
  ;(staffList || []).forEach((raw, idx) => {
    const name = String(raw || '').trim()
    if (!name || name === '自来客') return
    out.push({
      code: String(idx + 1).padStart(3, '0'),
      id: idx + 1,
      name,
      py: pinyinInitials(name),
    })
  })
  return out
}

export function filterStaffChoices(choices: StaffChoice[], query: string): StaffChoice[] {
  const q = String(query || '').trim().toLowerCase()
  if (!q) return choices
  return choices.filter((c) => {
    const codeL = c.code.toLowerCase()
    const idStr = c.id > 0 ? String(c.id) : ''
    const nameL = c.name.toLowerCase()
    const pyL = c.py.toLowerCase()
    return (
      codeL.includes(q) ||
      (idStr && idStr.includes(q)) ||
      pyL.includes(q) ||
      nameL.includes(q) ||
      (c.isWalkIn && ('自来客'.includes(q) || 'zlk'.includes(q) || '000'.includes(q)))
    )
  })
}

export function loadOpenTypeDefaults(): Record<OpenTypeId, string> {
  const base = { ...FACTORY_OPEN_DEFAULTS }
  try {
    let raw: any = null
    if (typeof uni !== 'undefined' && typeof uni.getStorageSync === 'function') {
      raw = uni.getStorageSync(STORAGE_KEY)
    } else if (typeof localStorage !== 'undefined') {
      raw = localStorage.getItem(STORAGE_KEY)
    }
    const parsed = typeof raw === 'string' && raw ? JSON.parse(raw) : (raw && typeof raw === 'object' ? raw : null)
    if (parsed) {
      OPEN_TYPES.forEach((t) => {
        if (typeof parsed[t.id] === 'string' && parsed[t.id].trim()) {
          base[t.id] = parsed[t.id].trim()
        }
      })
    }
  } catch (e) {}
  return base
}

export function saveOpenTypeDefaults(map: Record<OpenTypeId, string>): void {
  try {
    const json = JSON.stringify(map)
    if (typeof uni !== 'undefined' && typeof uni.setStorageSync === 'function') {
      uni.setStorageSync(STORAGE_KEY, json)
    } else if (typeof localStorage !== 'undefined') {
      localStorage.setItem(STORAGE_KEY, json)
    }
  } catch (e) {}
}

export function resolveDefaultStaffForType(
  typeId: OpenTypeId,
  defaults: Record<OpenTypeId, string>,
  currentStaff: string,
  choices: StaffChoice[]
): string {
  const rule = (defaults && defaults[typeId]) || FACTORY_OPEN_DEFAULTS[typeId] || '自来客'
  if (rule === '自来客') return '自来客'
  if (rule === STAFF_CURRENT_TOKEN) {
    const cur = String(currentStaff || '').trim()
    if (cur && choices.some((c) => c.name === cur)) return cur
    return '自来客'
  }
  if (choices.some((c) => c.name === rule)) return rule
  return '自来客'
}
