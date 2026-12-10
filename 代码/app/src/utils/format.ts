import { API_BASE } from './config'
import { bizToday } from './session'

// "分"换成界面上的"元"：整数不带小数点，其余保留两位；千位加逗号。负数前面是减号"−"（不是短横）。
// 前面要带 ¥ 的别写成 '¥' + yuan(x)：负数会变成 ¥−13.60。用下面的 money()，或者 minusSign() 配 yuan(Math.abs(x))
export function yuan(fen: number): string {
  const abs = Math.abs(fen)
  const s = abs % 100 === 0 ? String(abs / 100) : (abs / 100).toFixed(2)
  const [a, b] = s.split('.')
  return (fen < 0 ? '−' : '') + a.replace(/\B(?=(\d{3})+(?!\d))/g, ',') + (b ? '.' + b : '')
}

// 带 ¥ 的金额，写成一段字：¥80、−¥13.60（负号在 ¥ 前面）。反结账以后业绩、打折这些数会是负的
export function money(fen: number): string {
  return (fen < 0 ? '−¥' : '¥') + yuan(Math.abs(fen))
}

// ¥ 单独画成小一号的地方，负号放在 ¥ 前面：{{ minusSign(x) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(x)) }}，显示成 −¥13.60
export function minusSign(fen: number): string {
  return fen < 0 ? '−' : ''
}

// 开台到现在过了多久
export function since(ms: number, now = Date.now()): string {
  const min = Math.max(0, Math.floor((now - ms) / 60000))
  if (min < 1) return '刚刚'
  if (min < 60) return `${min} 分钟`
  const h = Math.floor(min / 60)
  const m = min % 60
  return m ? `${h} 小时 ${m} 分` : `${h} 小时`
}

const p2 = (n: number) => String(n).padStart(2, '0')

// 几点几分，比如 21:40
export function clock(ms: number): string {
  const d = new Date(ms)
  return `${p2(d.getHours())}:${p2(d.getMinutes())}`
}

// 哪天几点，比如 11-30 20:10（交班后改账、后来被反结账这类不在当天的记录用）
export function dayClock(ms: number): string {
  const d = new Date(ms)
  return `${p2(d.getMonth() + 1)}-${p2(d.getDate())} ${clock(ms)}`
}

// ---------- 营业日（形如 2026-11-29 的字符串） ----------
// 营业日一律按字符串传来传去，比大小直接比字符串；要往前往后推几天、换成"11月29日 周五"用下面几个。

// 拆成本地时间的那一天中午（取中午，换算时不会因为时区、夏令时跳到前一天）
function parseDate(date: string): Date {
  const [y, m, d] = date.split('-').map(Number)
  return new Date(y, m - 1, d, 12)
}

// 往后推 n 天（n 是负数就往前推），比如 addDays('2026-11-30', -1) 是 2026-11-29
export function addDays(date: string, n: number): string {
  const d = parseDate(date)
  d.setDate(d.getDate() + n)
  return `${d.getFullYear()}-${p2(d.getMonth() + 1)}-${p2(d.getDate())}`
}

// 星期几的那个字：一、二……日
export function weekday(date: string): string {
  return '日一二三四五六'[parseDate(date).getDay()]
}

// 11月29日
export function monthDay(date: string): string {
  const d = parseDate(date)
  return `${d.getMonth() + 1}月${d.getDate()}日`
}

// 11月29日 周五
export function dayText(date: string): string {
  return `${monthDay(date)} 周${weekday(date)}`
}

// 今天的营业日，给顶上显示用：11月29日 周五。过了半夜还没交班的，还是开班那一天
export function today(): string {
  return dayText(bizToday())
}

// ---------- 收款方式 ----------
/** 收款方式的叫法，下标就是编号：1 微信 2 支付宝 3 现金 4 团购券 */
export const METHOD_NAMES = ['', '微信', '支付宝', '现金', '团购券']
/** 收款方式的点缀色（配 tone- 开头的类）：绿微信、蓝支付宝、琥珀现金、紫团购券 */
export const METHOD_TONES = ['', 'green', 'blue', 'amber', 'violet']

// 图片的地址，image 组件的 src 都套一层它：
// - 演示数据里的酒水图片（/demo/x.jpg）是放在应用里的几张占位照片，换成应用里的地址；
// - 存酒照片（/bar/photo/view?id=..&k=..）是后端回的相对地址，前面接上后端的地址。看图不用登录（地址里带随机串），image 组件直接能打开；
// - 别的（完整的网址）原样用。以后接上正式图片存储，后端回完整的网址，这里不用改
export function img(picUrl?: string | null): string {
  if (!picUrl) return ''
  if (picUrl.startsWith('/demo/')) return '/static' + picUrl
  if (picUrl.startsWith('/bar/photo/')) return API_BASE + picUrl
  return picUrl
}

// ---------- 存酒的余量 ----------
// 余量是百分数：100 没开封；开过的按"大概剩几成"记，只有 10、20……90 九档；0 是取完了。
// 整改 E 之前记的是"几分之几"（75、67、50、33、25）：还存着的酒联调时换成了最近的几成，以前的记录里还留着，照样认。
// 交班单上存取酒那一块的字是后端拼好的（跟这里一个说法），不用这里

/** 开过的酒能选的几档，多的在前：90 是 9 成…… 10 是 1 成 */
const OPENED_LEVELS = [90, 80, 70, 60, 50, 40, 30, 20, 10]
/** 老记录里的几分之几（50 就是 5 成，不在这里） */
const OLD_REMAIN: Record<number, string> = { 75: '3/4', 67: '2/3', 33: '1/3', 25: '1/4' }

/** 余量怎么说：未开封、剩余约 7 成、已取完；老记录里的写"剩余约 3/4"。存酒页、新增存酒面板共用 */
export function remainText(r: number): string {
  if (r >= 100) return '未开封'
  if (r <= 0) return '已取完'
  if (r % 10 === 0) return `剩余约 ${r / 10} 成`
  return '剩余约 ' + (OLD_REMAIN[r] || r + '%')
}

/** 新增存酒、编辑存酒时"还剩多少"的一排：未开封、9 成……1 成（value 是传给后端的数）。新增时不默认选中 */
export const WINE_REMAIN_OPTIONS: { value: number; name: string }[] = [
  { value: 100, name: '未开封' },
  ...OPENED_LEVELS.map((v) => ({ value: v, name: `${v / 10} 成` }))
]

/** 取酒时"取完之后"的一排：取完，再加比现在少的那几档（"剩 4 成"……"剩 1 成"）。老数据剩 3/4（75）的能选 7 成及以下 */
export function wineTakeOptions(remain: number): { value: number; name: string }[] {
  return [{ value: 0, name: '取完' }, ...OPENED_LEVELS.filter((v) => v < remain).map((v) => ({ value: v, name: `剩 ${v / 10} 成` }))]
}

/** 存酒的客人：王先生 · 尾号 6621。尾号用后端给的 phoneTail（店员手里没有完整手机号），没有就只写称呼 */
export function customerText(name: string, phoneTail?: string | null): string {
  return phoneTail ? `${name} · 尾号 ${phoneTail}` : name
}

/**
 * 存酒的酒名：有规格的跟在后面，"麦卡伦 12 年 · 整瓶"（从单上存的，单上是什么规格就写什么；"单杯"的店员一眼看得出是按杯点的）。
 * 没有规格就是酒名。跟后端 BarWineService.nameOf（交班单上那一块）一个写法
 */
export function wineName(productName: string, specText?: string | null): string {
  const spec = (specText || '').trim()
  return spec ? `${productName} · ${spec}` : productName
}
