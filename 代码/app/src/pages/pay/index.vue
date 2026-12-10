<!--
  结账页。
  左边（手机上是整页）：这张单的酒、整单优惠、合计和应收；最下面一个点开才展开的"明细"（退单、赠送、退款、反结账）。
  右边（手机上是从底部滑出的面板）：收钱。可以分几次收，每次填"本次收多少"，选现金、团购券或收款码，收齐自动结清。
  （上面两行说的是平板。手机上 2026-12-08 做了一轮减法，排法见下一段；钱怎么算、谁能做什么一样没动。）

  手机上的排法（减法，2026-12-08；何吉看了体验版说"有点复杂"，用户看过对照稿说"方向对"。稿子在 界面稿/减法稿-2026-12-08/）：
  - 整页从上到下：账单；一张卡片三行"优惠""分开收""存酒"（有才出）；合计那一块（收过钱、退过钱、已结清、反结账中才出，
    平时不出：应收只在底下写一次）；"收款记录"（收过钱才出，每一笔一行，能退的点开退款、退券）；"优惠记录""明细"两个点开才展开的。
    标题旁边不写"2 人 · 2 分钟"。
  - 底下固定的一块（pp-dock）：左边"应收"（收过钱以后叫"还差"），右边金额，打了折的前面划掉的是合计；套餐还没收券的多一行"待收券 ¥99"；
    下面一排按钮直接摆着"现金""团购券""收款码"，不用先点"收款"，收的是单点还差的全部。别的时候这一块跟着变：
    等客人付时"等待支付 · 收款码"（点了把收款码那一屏拉回来）；多收了"多收 · 先退款"；不差钱了"结清并清台 · 结清"；
    已结清"已结清 · 反结账 · 清台（或返回）"。没开面板时的报错、退券以后"去美团经营宝撤销验券"的提醒写在这一块最上面。
  - "优惠"那一行右边写现在用着什么（"无""熟客 9 折 −¥6.80""9 折 · 抹零 −¥7.20"），点开是从底部滑出的面板，里面还是那三排
    （预设优惠、折扣、减免加抹零）。点一条用上了，面板自己收起（discDone）；没用上的（报错、等"确认换"、点的是用不了的）留着。
    "其他"、用着预设优惠时点减免框是先把预设优惠清掉、接着要填数的，不收。已结清的单不出这一行（合计那一块写着优惠）。
    代价：打折的单比原来多点一下。
  - "分开收"：只收一部分时点它，面板里填"本次收"，再点"现金"或"收款码"。平时用不着。
  - 收款码：点了直接出码，面板（pp-collect）从底部上来；"请顾客扫码支付"那行字不写了。点面板外面收起来，底下那一块的"收款码"再拉回来。
    等的那一笔没了、单又没结清（只收了一部分、取消了），面板自己收起（往下收的那一会儿还画着刚才那一笔，qrLast）。
  - 现金：点了就是确认面板（只有这一层）；收的是全部时那行小字只写桌号，不再写一遍"还差 ¥68"。
  - 在这一页把单结清了（现金、收款码到账、团购券、结清），面板上来写"已结清"和"清台"（刚进来就已经结清的不弹，看底下那一块）。
  这里显示的钱都是后端算好的，页面自己不算账。
  打折、减免、退款要看岗位的权限（老板在员工页里设）：打不了的折扣是灰的，没有退款权限的看不到退款按钮。
  已经收到的每一笔钱，有权限的人可以点开来退款（可以只退一部分，要选原因）。从"今日订单"点进来看一张结清的单，也是这一页。

  收现金：先弹确认面板看清金额再记。这一笔正好收齐、单子还占着桌时，面板里多一个"结清并清台"。
  收款码：出码时按这台设备上次选的微信或支付宝；等客人付的那一屏顶上切换微信、支付宝，点"模拟顾客已付"时照选的传。
    这一笔正好收齐、还占着桌时，等客人付的那一屏有一个"结清并清台"（只管这一笔，记在这一笔上，不记在设备上）：
    点开了，到账、正好收齐时后端顺手清台。不放在出码前那一屏：那里还有现金、团购券，看着像三样都管。
  "结清并清台""清台"都是一下就做（2026-12-09 取消了"待出品"：下单就算交给吧台，以前还有没出品的要点两下）。
  已结清：主按钮"清台"（还占着桌才有），次按钮"反结账"（能反结账的人才有，点两下）；两样都没有就是"返回"。
  反结账中：标题后面一个红色"反结账"；收过钱也能改优惠；账单逐样列出来，点一样能退单、赠送，最后一行"补单"；
    改少了多收的，底部写"多收"（红），按钮是"先退款"；不差钱了点"结清"（改到正好不会自动结清）。
    岗位每班有赠送上限的（店主不限），点开那一样时取本班还能送多少，面板上写"本班可赠 ¥32"；送的时候报超额度就重取一遍。
  预设优惠只列这个人的岗位能用的；取不到（模块刚被关掉）不报错，当成没有。用的时候被拦了（岗位刚被去掉）重取一遍。
  收款、团购券、退款、退单、赠送都带操作编号：没做成再点一次（方式、金额没改；按杯退的勾的杯也没改）还是同一个，后端认出做过了不会收两次、退两次。
    现金、团购券、退款关了面板再开、做同样的事也还是同一个编号；做成了、或者报"操作编号重复了"才换。
    退款（现金、收款码）每一笔收款记着上一次没做成的那一次（勾的杯、按比例、金额、原因、编号）：关了面板再开同一笔原样恢复，
    不重新勾杯、不重新算金额（"退多少"是按杯自动填的，刷新后算出来会变，一变就成了新的一笔）；勾杯、按比例只认店员自己点的，
    不按刷新回来的数过滤（退成了但回包丢了，那几杯刷新后退完了，照样列着、写"已退完"，再点一次是原样重发）。
    记团购券、退券也一样（收尾时补）：团购券面板交出去的哪一项、几张只认店员点的，上一次没做成的那一份（gpDraft）关了再开原样恢复；
    退券按"同一次记的那几张"记着上一次退的是哪一张（couponDrafts），关了再从那一行点开，那一张还在就原样选它、用原来的编号，
    已经不在了（其实已经退了）就先不选、写"刚才那张已经退了"，不默认选到另一张。

  团购（整改 C）：
  - 账单：套餐按"项目 + 团购价 + 一份里有哪几杯"合成一行（名字、平台小标签、份数、金额），下面一行灰字是套餐那一行的内容摘要
    （"金汤力 · 莫吉托 · 盐烤坚果"：只带套餐里指定了的规格，默认规格不写）；套餐里的杯不单独列，每一杯的规格在桌台详情里看。
    反结账时逐样列：套餐那一行点开只能退单（岗位能退单的才点得开），下面一行同样是内容摘要，杯不单独点。
  - 一张单分两部分收钱：套餐部分只收它自己的套餐券；现金、收款码、代金券、手填只收单点部分。
    "本次收"默认填单点还差；单点还差是 0、还有套餐待收时，现金和收款码是灰的，"还差"下面一行"待收券 ¥99"。
  - 优惠只打单点部分：单上只有套餐时折扣、减免两排是灰的；单点部分收过钱才锁（只收了套餐券的照样能改）。
    合计下面"团购优惠"（代金券抵掉的比售价多的那部分）有才单独一行。
  - "团购券"打开团购券面板（components/GrouponSheet.vue）记团购券，一张券记一笔；确认面板只留给现金。
    按钮叫"团购券"不叫"团购核销"（用户 12-01 定）：系统只是记下这张券，不会去美团、抖音核销，叫"核销"新店员会以为验过了。
    以后真接上自动核销再叫回"团购核销"。说平台那边操作的字（"去美团经营宝撤销验券""去抖音来客撤销核销"）照旧。
  - 已收：团购券同一次记的几张合成一行，下面一行小字写平台、项目、几张（代金券写抵多少）、券码尾号；退掉的那几张单独一行划掉。
    有退款权限的点开是"退券"：只能整张退，同一次记的几张里点选一张（默认最后一张）。结清的单也能直接退。
    退成了才提醒去美团经营宝、抖音来客撤销（简报后，用户定的；原来点确认之前就写在退券面板里）：面板关掉，
    收款那一块按钮上面一行灰字"去美团经营宝撤销验券""去抖音来客撤销核销 · 验后 1 小时内"，跟报错同一个位置、有报错时不写、
    开着面板（含存酒）时不写，留到在这一页做下一件事（收款、退款、改优惠、清台、补单、存酒……）或者离开这一页。被拦下了不写。
    回包丢了也算退成了（核对后补）：退券报"连不上服务器"或者后端自己出错（结果不明），马上再取一遍账，这一张已经退掉了就照退成了办
    （面板关掉、那句报错收掉、提醒）；当时没看出来的，之后哪一次取到账看到它退掉了再提醒一次（页面上正写着别的报错时等下一次）；
    同一次记的几张里还有没退的，点开那一行写"刚才那张已经退了"，还没提醒过的后面接"去美团经营宝撤销验券"。只提醒一次。
  - 反结账中单点部分多收了（单点还差是负数，套餐还没收券时"还差"可能还是正的）写"多收"，先退款：
    先挑最后一笔现金、收款码（金额先填多收的那部分），没有再挑代金券、手填（整张退）。

  优惠（整改 D）：单上的优惠分三个位置，各记是谁给的：手动（打折、减免）、预设优惠（打折、满减）、抹零。钱都由后端算。
  - 预设优惠一排：每颗两行，上面名字，下面写规则"招牌 8 折""满 300 减 30""送金汤力 1 杯"，限时段的带时段
    "招牌 8 折 · 19:00–21:00"（不限时段只写方式，"每天"不写）。名字跟规则一字不差的（"满 300 减 30"）只写一行，不写两遍。
    用着的亮着，下面照样写规则：让了多少只在合计里写一次（"优惠 · 熟客 9 折 −¥29.20"），按钮上不再写一遍（用户 12-01 定，原来写"−¥29.20"）；
    用着但这会儿一分没让的，下面写为什么（"还差 ¥26 才满 300"）：合计里没有优惠那一行，不写看不出为什么没让。
    送过酒的亮着写"已送"、点不动（写规则就跟合计下面"生日赠饮 · 送金汤力 1 杯"重复了）；
    这张单上用不了的灰着，点一下在这一排下面写原因（"没有 19:00–21:00 点的招牌"，送酒和打折满减互斥时"已用「熟客 9 折」"）。
    过了时段照样能点（只给时段里下单的那几轮打折）。打折、满减之间点另一条直接换；再点用着的那条是取消。
    单上正在用的那条哪怕我的岗位不能用也列着，我不能动它时点了写"小周用的优惠 · 需相应权限"（点手动折扣、减免框也直接这么写，
    不先出"确认换"）。每做完一件事重新取一次。
  - 换掉别的优惠要点两下：手动和预设优惠同一时间只有一个。用预设优惠时单上有手动折扣、改手动折扣时单上用着预设优惠，
    后端先回一句"替换店长的 8 折 · 应收 ¥122.40"：点的那一格变"确认换"，这一排下面红字写这句话，3 秒内再点才换，不点自己恢复。
    用着预设优惠时折扣那几格不亮；"其他"和减免框点两下先清掉预设优惠（清成没有折扣），之后才能填。
  - 抹零单独一个开关，谁都能点（不看折扣权限），不碰手动折扣和预设优惠。
  - 别人给的手动折扣："折扣""减免"下面一行小字写给的人（自己给的不写）；只有他本人、店主、权限不低于他的人改得动（后端拦）。
  - 合计：优惠一行写"优惠 · 熟客 9 折"（让的钱全是预设优惠让的）或"优惠"（手动的，或者预设优惠加上抹零：名字跟钱对不上就不写名字）；
    预设优惠让了多少只写在这里（按钮下面写的是规则，账单上只写名字）；
    用过送酒的优惠多一行"生日赠饮 · 送金汤力 1 杯"。
    账单上被预设优惠让了钱的那一行，名字下面小字只写优惠名"招牌 8 折"、不写钱（简报后，用户定的；原来写"欢乐时光 −¥13.60"，
    单上只有一样酒时跟合计写了两遍），而且只有限定了酒款或分类的优惠才写（看得出哪几样打了折）；整单打折、不限范围的满减每一行都一样，不写。
    限不限范围看结账页取的那一条（单上正在用的那条是用的那一刻的样子）；取不到（模块刚被关掉）就不写。
    用、换、取消预设优惠以后把单重新取一遍，这一行小字马上跟着变（点一下就有，不用等下一次刷新）。
  - 优惠那一块最下面"优惠记录 3"，点开逐条"21:05 · 店长 · 打折 无 → 8 折"；系统自动改的写"系统"。没有就不显示。
  - 优惠那几排做事报的错写在那一排下面，不写在页面最下面。
  退单、赠送（整改 D）：反结账时点一样酒，把它那一轮出没出品、是不是补单交给退单面板（出品后退、改成未出品、退后应收见 ItemAdjust）；
    操作编号在这里管：哪一样、退还是送、几份、退哪种都没变就是同一次，关了面板再开也不换，做成了、或者报"操作编号重复了"才换。
  结清后的退款（整改 D）：已结清的单退现金、收款码，"退多少"上面一块"按杯退"：每样单点的酒一行"金汤力 · 小周 · ¥61.20 / 杯"带加减号
    （退过一部分的后面写"已退 ¥30.00"），右上角"按比例"。勾了杯，"退多少"自动填这几杯一共的钱（不超过这一笔还能退的），可以往小改，
    只扣点这几杯的人的业绩和提成；点"按比例"摊给全桌的单点酒，"退多少"清空、自己填（不预填全额，免得不改就整笔退了）。
    打开时"退多少"空着；两样都没选、"退多少"空着，按钮都是灰的；
    单上只有一样单点的酒时自动勾上一杯（几样里别的退完了只剩一样的不自动勾）。
    酒多的时候这一块在里面滑：手机露出三行半、平板五行半（露出半行，一看就知道下面还有）。
    一杯的钱分在几笔收款里（客人各付各的）：这一笔不够退时下面写"还差 ¥892.00 · 其他收款接着退"，钱没退满的那一杯在别的收款里还能接着勾。
    退券（整张退）、没结清的单不分杯。
    存了酒的（收尾后补，简报后改）：按杯把存着那瓶的钱整瓶退走（同一瓶分几笔退、加起来退满了也算）、退套餐券退到存着的那一杯，
    后端报"麦卡伦 12 年 存着酒（王先生 · 尾号 6621），先在存酒里作废再退款"这一类（不是店主的、退券的、取走了的各有说法，
    原话以后端 ErrorCodeConstants、BarWineService 为准）；只退一部分（补偿）不拦。跟别的报错一样写在面板里按钮上面（红字），面板不关；
    没做成的这一次照旧留着（勾的杯、金额、原因、操作编号都不换），去存酒里作废以后回来原样再点就能退。不另做界面。
    被拦下时不提醒"去美团经营宝撤销验券"（券没退成，先去平台撤了账就对不上；提醒只在退成以后出，见上面团购）。
    面板里标题到原因在中间滑，红字、按钮固定在底下：小屏、酒多、又报了错，按钮也不会被挤出屏幕（核对后补）。

  存酒（整改 E）：店里开通了存酒、单子是进行中（含反结账中）或已结清时，账单那一块顶上一行，左边"账单"，右边一个小字"存酒"。
    点了打开新增存酒面板（components/WineStore.vue，带这张单）：只能选这张单上的酒，桌号记在那一瓶上；存完面板关掉。
    只有 7 天以内的单才有（用户 12-01 定）：这张单的营业日在今天往前 7 天以内，含今天，跟今日订单能往回翻的天数一样。
    超过的不出"存酒"（那一行整个不出），要存从存酒页新增。算不算 7 天以内看账上的 recent（后端算，跟存的那一下同一个判断：
    进行中的都算，已结清的看结清那天），页面不自己拿日子算；老后端没回这一样的照旧出，存的时候后端照样拦。
-->
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { onLoad, onShow, onUnload } from '@dcloudio/uni-app'
import * as Api from '@/api/bar'
import type { AdjustPart, Groupon, OrderDetail, OrderItem, PayGrouponBody, PayInfo, Payment, Promo, RefundPick, SettleItem } from '@/api/bar'
import GrouponSheet from '@/components/GrouponSheet.vue'
import ItemAdjust from '@/components/ItemAdjust.vue'
import WineStore from '@/components/WineStore.vue'
import type { ApiError } from '@/utils/request'
import { device, measure } from '@/utils/device'
import { clock, dayClock, img, METHOD_NAMES, METHOD_TONES, money, monthDay, since, yuan } from '@/utils/format'
import { codeTail, couponLabel, PLATFORM, PLATFORM_APP } from '@/utils/groupon'
import type { GrouponDraft } from '@/utils/groupon'
import { rid, ridKeeper } from '@/utils/rid'
import { dropModule, me } from '@/utils/session'

const WECHAT = 1
const ALIPAY = 2
const CASH = 3
const GROUPON = 4
/** 预设优惠的方式（Promo.type）：送一杯 */
const PROMO_GIFT = 3
/** 收款码上次选的是微信还是支付宝，记在这台设备上 */
const QR_KEY = 'barpos-qr-method'
const readQrMethod = () => {
  try {
    return uni.getStorageSync(QR_KEY) === ALIPAY ? ALIPAY : WECHAT
  } catch {
    return WECHAT
  }
}

const orderId = ref(0)
const order = ref<OrderDetail | null>(null)
const info = ref<PayInfo | null>(null)
const wide = computed(() => device.wide) // 平板横屏
const top = computed(() => device.top) // 给手机顶上的状态栏留的高度
const busy = ref(false)
const error = ref('')
const sheet = ref(false) // 手机上从底部滑出的面板（pp-collect）：收款码那一屏，或者刚结清的"已结清"。真开不开看 sheetOn
const discOpen = ref(false) // 手机上"优惠"面板
const splitOpen = ref(false) // 手机上"分开收"面板
const amountText = ref('') // 本次收多少，元
const customRate = ref('') // 自己填的几折
const reduceText = ref('') // 减免多少，元
const customOpen = ref(false)
const refunding = ref<Payment | null>(null) // 正在退的那一笔收款（退券时是点选的那一张）
const refundCoupons = ref<Payment[]>([]) // 退券：同一次记的、还有效的几张，点选一张退。空的就是普通退款
const refundOpen = ref(false)
// 退款面板中间滑的那一块：每次打开都滑回顶上（看得到退的是哪一笔）。scroll-view 的 scroll-top 只在值变了时才滑，所以在 0 和 0.01 之间换
const rfTop = ref(0)
const rfToTop = () => (rfTop.value = rfTop.value ? 0 : 0.01)
const refundText = ref('') // 退多少，元
const refundReason = ref('')
const REFUND_REASONS = ['客人不满意', '收错了', '重复收款', '酒没上']
// 结清后的退款：按杯退勾了哪几杯（单上那一行的编号 → 几杯），或者按比例。都只认店员自己点的，不跟着刷新回来的数变
const cups = ref<Record<number, number>>({})
const prorate = ref(false)
// 退款（现金、收款码）发出去了、还没做成的那一次，每一笔收款记一份（报错了，或者结果不明：回包丢了、退成了但后面取账失败）：
// 勾的杯、按比例、退多少、原因，和发的时候用的操作编号。关了面板再开同一笔原样恢复（不重新勾杯、不重新算金额），
// 编号也不换（中间去退了别的收款也不换），再点一次后端认出做过了不会退两次。做成了、或者报"操作编号重复了"才清掉
interface RefundDraft {
  cups: Record<number, number>
  prorate: boolean
  text: string
  reason: string
  /** 退多少和勾的杯（后端查重比的就这两样，加上哪一笔） */
  sig: string
  rid: string
}
const refundDrafts = new Map<number, RefundDraft>()
// 结账页的预设优惠：我的岗位能用的，加上这张单正在用的、用过的那条，每条带它在这张单上的样子。店里没开通、取不到就是空的
const promos = ref<Promo[]>([])
let promoSeq = 0 // 连着取了几次，只认最后一次
const groupons = ref<Groupon[]>([]) // 本店的团购项目（团购券面板里的代金券用）。取不到就是空的，单上的套餐、手填照样能记
// 收款码
const qrMethod = ref(readQrMethod()) // 微信还是支付宝
let seenPendingId = 0 // 等客人付的那一笔，第一次看到时把切换停在它出码时的方式上
// 现金的确认面板
const cfOpen = ref(false)
const cfAmount = ref(0) // 单位：分
// 团购券面板
const gsOpen = ref(false)
// 记团购券上一次没做成（报错、回包丢了、记上了但后面取账失败）交出去的那一份（收尾时加）：关了面板再开原样恢复，
// 不回到第一项、1 张（见 GrouponSheet 开头）。做成了、或者报"操作编号重复了"才清掉
const gpDraft = ref<GrouponDraft | null>(null)
// 退券上一次没做成的那一次，按"同一次记的那几张"（grouponBatchId，没有就是第一张的编号）记（收尾时加）：
// 退的是哪一张、原因、签名和编号。关了面板再从那一行点开：那一张还有效就原样选它、用原来的编号；
// 已经不在了（其实已经退了）就不默认选、写"刚才那张已经退了"，让店员自己点（不自动选别的那张，免得多退一张）。
// 做成了、或者报"操作编号重复了"才清掉
interface CouponDraft {
  paymentId: number
  reason: string
  sig: string
  rid: string
  /**
   * 结果不明（连不上服务器、后端自己出错），马上再取账也没看出退没退成，还没提醒过去平台撤销（核对后补）：
   * 之后取到的账上这一张退掉了，就是退成了，提醒一次（remindUnsure；或者点开那一行时接在"刚才那张已经退了"后面）
   */
  unsure?: boolean
}
const couponDrafts = new Map<number, CouponDraft>()
// 退券面板：几张里有没有选中一张（结果不明、上一次那张已经不在了时，先不选）；没选时写的那句话
const couponPicked = ref(true)
const couponNote = ref('')
// 退券退成了：提醒去平台撤销（"去美团经营宝撤销验券"），写在收款那一块按钮上面（报错的位置，有报错时不写，开着面板时不写）。
// 留到在这一页做下一件事（act 一开始就清掉；去补单、点"存酒"也算）、页面上出了别的提示（报错、优惠那几排下面的一行字），
// 或者离开这一页；被拦下了不写（简报后，用户定的）。回包丢了、其实退成了的也提醒，见 doRefund、remindUnsure
const undoNote = ref('')
let unsureError = '' // 退券结果不明以后页面上写的那句报错（"连不上服务器"）：之后看出退成了，提醒时把它收掉。做下一件事（act）就清掉
// 反结账时点一样酒：退单、赠送
const adjusting = ref(false)
const adjustItem = ref<OrderItem | null>(null)
// 赠送面板上的"本班可赠"：还能送多少（分，空是不限或者还不知道）；那一班过了第二天早上 6 点还没交时写"11月29日 未交班"
const giftLeft = ref<number | null>(null)
const giftNote = ref('')
let quotaSeq = 0 // 连着取了几次额度，只认最后一次
const foldOpen = ref(false) // 明细展开了没有
const logOpen = ref(false) // 优惠记录展开了没有
const wineOpen = ref(false) // 在这张单上存酒（整改 E）
// 优惠那几排下面的一行小字：这一排做事报的错、"确认换"时后端的那句话（红）；点灰着的预设优惠时的原因（灰）
type NoteRow = 'promo' | 'rate' | 'reduce'
const note = ref<{ row: NoteRow; text: string; red: boolean; swap: boolean } | null>(null)
// 页面上出了别的提示（报错、优惠那几排下面的一行字）：退券的提醒收起来，不跟它挤在一屏，提示没了也不再出来
watch(
  () => !!error.value || !!note.value,
  (on) => {
    if (on) undoNote.value = ''
  }
)
// 在等第二下"确认换"的那一格：p12 第 12 条预设优惠、r100/r90/r80 折扣、other 其他、custom 自己填的几折、reduce 减免框、
// reduceInput 填好的减免。3 秒不点自己恢复
const swap = ref('')
let swapTimer: ReturnType<typeof setTimeout> | undefined
// 要点两下的按钮现在是不是在等第二下：只剩反结账（12-09 以前有待出品时清台、结清并清台也要点两下）。3 秒不点自己恢复
type ArmKey = 'reopen'
const armed = ref<'' | ArmKey>('')
let armTimer: ReturnType<typeof setTimeout> | undefined
// 操作编号：收现金、记团购券各一个（退款、退券的编号记在 refundDrafts、couponDrafts 里）。
// 同一次操作（方式、金额都没变）重试用同一个，做成了换新的
const payRid = ridKeeper()
let paySig = ''
const gpRid = ridKeeper()
let gpSig = ''
// 反结账时退单、赠送：哪一样、退还是送、几份、退哪种都没变就是同一次（关了面板再开也不换）
const adjustRid = ridKeeper()
let adjustSig = ''
let loaded = false // 第一次取完了：之后每次回到这一页（比如补单回来）都重新取一遍
let lastCode = 0 // act() 最近一次出错的错误码，没出错是 0
/** 后端回的错是不是"不知道做成没有"：连不上服务器（含回包丢了）、后端自己出错（跟存酒页 WinePanel 一个认法） */
const unknownOutcome = (code: number) => code === -1 || (code >= 500 && code < 1000)
let timer: ReturnType<typeof setInterval> | undefined

// 输入框里的金额：元，不带千位逗号
const plain = (fen: number) => yuan(fen).replace(/,/g, '')
/** 单点还差：现金、收款码、手填最多收这么多，"本次收"默认填它（代金券能记几张由团购券面板算）。后端没回的（整改 C 之前）就是还差 */
const normalDueOf = (i: PayInfo) => i.normalDue ?? i.remaining
const refresh = async () => {
  const i = await Api.getPayInfo(orderId.value)
  const due = normalDueOf(i)
  const changed = !info.value || normalDueOf(info.value) !== due
  // 手机：在这一页上看着它从没结清变成已结清（现金、收款码到账、团购券、结清）：面板上来写"已结清"。刚进来就已经结清的不弹
  const justDone = !!info.value && info.value.status !== 1 && i.status === 1
  info.value = i
  if (justDone) sheet.value = true
  if (changed) amountText.value = due > 0 ? plain(due) : ''
  reduceText.value = i.reduceAmount ? plain(i.reduceAmount) : ''
  // 用了预设优惠的，下面手动打折那一排不跟着亮
  if (i.promoId) {
    customOpen.value = false
    customRate.value = ''
  } else if (![100, 90, 80].includes(i.discountRate)) {
    customOpen.value = true
    customRate.value = String(i.discountRate / 10)
  }
  const p = i.payments.find((x) => x.status === 0)
  if (p && p.id !== seenPendingId) {
    seenPendingId = p.id
    if (p.method === WECHAT || p.method === ALIPAY) qrMethod.value = p.method
  }
  // 退券结果不明的那一次，取到的账上看出已经退了：提醒去平台撤销
  remindUnsure()
}
const loadOrder = async () => {
  order.value = await Api.getOrder(orderId.value)
}
// 结账页的预设优惠（带这张单，每条带它在这张单上的样子）。取不到（模块刚被关掉）不报错，当成没有；
// 报"还没开通"的把它从开通名单里拿掉。不会报错
const loadPromos = async () => {
  const n = ++promoSeq
  if (!me.modules.includes('promo')) {
    promos.value = []
    return
  }
  try {
    const list = await Api.getUsablePromos(orderId.value)
    if (n === promoSeq) promos.value = list
  } catch (e) {
    if (n !== promoSeq) return
    promos.value = []
    if ((e as ApiError).code === Api.MODULE_OFF) dropModule('promo')
  }
}
// 本店的团购项目（团购是免费核心，不看开通）。取不到不报错，留着上一次的
const loadGroupons = async () => {
  try {
    groupons.value = await Api.getGroupons()
  } catch {
    // 取不到就算了：团购券面板里少了代金券，单上的套餐、手填照样能记
  }
}
const load = async () => {
  if (!me.loaded) await Api.loadMe()
  await Promise.all([loadOrder(), refresh()])
  await loadPromos()
  loadGroupons()
  loaded = true
}
onLoad((query) => {
  orderId.value = Number(query?.orderId || 0)
  load().catch((e) => (error.value = (e as ApiError).message))
  // 有一笔扫码在等客人付的时候，隔几秒看一眼到账没有
  timer = setInterval(() => pending.value && refresh().catch(() => {}), 3000)
})
// 从点单页补单回来、从别的页面回来：重新取一遍
onShow(() => {
  measure()
  if (loaded) Promise.all([loadOrder(), refresh(), loadPromos(), loadGroupons()]).catch(() => {})
})
onUnload(() => {
  if (timer) clearInterval(timer)
  if (armTimer) clearTimeout(armTimer)
  if (swapTimer) clearTimeout(swapTimer)
})

const done = computed(() => info.value?.status === 1)
/** 反结账中：结清过、又打开来改的 */
const reopened = computed(() => !!info.value && info.value.status === 0 && info.value.reopened)
/** 还占着桌。不占桌的不出"清台""结清并清台" */
const onTable = computed(() => !!info.value?.onTable)
const pending = computed(() => (info.value?.payments || []).find((p) => p.status === 0) || null)
/** 单点还差：现金、收款码、手填最多收这么多。反结账中单点部分多收着是负数 */
const normalDue = computed(() => (info.value ? normalDueOf(info.value) : 0))
/** 套餐待收：单上的套餐还差几张券的钱（只能记它自己的套餐券） */
const setDue = computed(() => info.value?.setDue || 0)
/** 现金、收款码收得进：单点还差大于 0。是 0、还有套餐待收时这两个是灰的 */
const normalOpen = computed(() => normalDue.value > 0)
/** 多收了：反结账改少了，单点部分要先退款（套餐还没收券时"还差"可能还是正的） */
const overpaid = computed(() => !!info.value && !done.value && normalDue.value < 0)
/** 单点部分收了多少（净）：已收 − 套餐券收的 */
const normalPaid = computed(() => (info.value ? info.value.paid - (info.value.grouponPaid || 0) : 0))
// 单点部分收过钱或者有一笔在等支付，优惠就不能再改了（只收了套餐券的照样能改）。反结账中的单收过钱也能改（有扫码在等时照样不能改）
const locked = computed(() => !info.value || done.value || !!pending.value || (normalPaid.value > 0 && !reopened.value))
/** 单上只有团购套餐（单点部分是 0）：折扣、减免两排是灰的（后端也会拦） */
const setOnly = computed(() => !!info.value && (info.value.grouponAmount || 0) > 0 && info.value.total - (info.value.grouponAmount || 0) <= 0)
// 这个人的岗位最多能优惠到几折：100 是不能优惠，10 是不限。打不了的折扣是灰的（后端也会拦）
const floor = computed(() => me.perms.discountFloor)
const noDiscount = computed(() => floor.value >= 100)
const canAdjust = computed(() => me.perms.canVoid || me.perms.canGift)
/**
 * 账单上能点"存酒"：店里开通了存酒，单子是进行中（含反结账中）或已结清，而且是 7 天以内的单（营业日在今天往前 7 天以内，含今天；
 * 用户 12-01 定，超过的从存酒页新增）。7 天以内不以内看后端回的 recent（跟存的那一下同一个判断，同桌台详情），这里不拿日子算；
 * 后端没回的（老后端）照旧出，存的时候后端照样拦
 */
const canWine = computed(() => {
  const i = info.value
  return me.modules.includes('wine') && !!i && (i.status === 0 || i.status === 1) && i.recent !== false
})
const headSub = computed(() => {
  const o = order.value
  if (!o) return ''
  return done.value ? `${o.guests} 人 · ${o.openedByName}` : `${o.guests} 人 · ${since(o.openedAt)}`
})
/** 用着预设优惠（打折、满减）：手动那几格不亮，点了要先确认换掉它 */
const promoOn = computed(() => !!info.value?.promoId)
/** 用着的那条是别人用的、我动不了（结账页取的那一条 canTouch 是假）：点手动折扣、减免框直接写原因，跟点那颗优惠胶囊一样 */
const promoHeld = computed(() => {
  const id = info.value?.promoId
  return !!id && promos.value.some((p) => p.id === id && p.canTouch === false)
})
const heldText = computed(() => `${info.value?.promoByName || '别人'}用的优惠 · 需相应权限`)
// 别人给的手动折扣："折扣""减免"下面写给的人。自己给的不写（比编号，不比名字：店里可能有两个同名的"小王"）
const byOther = (id?: number | null, name?: string | null) => (id != null && id !== me.userId ? name || '' : '')
const rateBy = computed(() => (info.value && !promoOn.value && info.value.discountRate < 100 ? byOther(info.value.rateBy, info.value.rateByName) : ''))
const reduceBy = computed(() =>
  info.value && !promoOn.value && info.value.reduceAmount > 0 ? byOther(info.value.reduceBy, info.value.reduceByName) : ''
)
/** 这条预设优惠限定了酒款或分类（后端 scopeText：不限范围的打折写"整单"，不限范围的满减、送酒是空） */
const scopedOf = (p: Promo) => !!p.scopeText && p.scopeText !== '整单'
/**
 * 账单行名字下面那一行小字写的优惠名（"招牌 8 折"，不写钱）：单上用着的预设优惠限定了酒款或分类才有，别的是空（简报后，用户定的）。
 * 整单打折、不限范围的满减每一行都一样，写了也看不出哪几样打了折。限不限范围看结账页取的那一条
 * （单上正在用的那条是用的那一刻的样子）；取不到（模块刚被关掉）就不写
 */
const lineTag = computed(() => {
  const i = info.value
  const p = i?.promoId ? promos.value.find((x) => x.id === i.promoId) : undefined
  return p && scopedOf(p) ? i?.promoName || p.name : ''
})
/**
 * 合计那一块的"优惠"一行：让的钱全是预设优惠让的，写"优惠 · 欢乐时光"；还有抹零（或老数据里的手动折扣）一起算在里面时只写"优惠"，
 * 不然"欢乐时光 −¥14"里有一部分其实是抹零。预设优惠让了多少只写在这一行（按钮下面写规则，用户 12-01 定；账单行下面只写名字，简报后定）
 */
const discountLabel = computed(() => {
  const i = info.value
  return i?.promoName && i.discount === i.promoOff ? `优惠 · ${i.promoName}` : '优惠'
})

// ---------- 账单 ----------
// 团购套餐下面那一行灰字，用套餐那一行自己的内容摘要（下单时后端抄好的，写的是一份里有哪几杯，任选的写挑中的）：
// "金汤力 · 莫吉托 · 盐烤坚果""麦卡伦 12 年 整瓶 · 古典"。只带套餐里指定了的规格（比如"整瓶"），默认的规格不写；
// 一份里同一款有两杯才写"× 2"，几份写在右边，跟单点的酒"规格写一行、份数在右边"一样。
// 每一杯的规格（正常冰 · 哥顿）是给吧台看的，在桌台详情里一杯一行，结账页不重复写（写上手机上要折三行）
const platformOf = (i: OrderItem) => PLATFORM[i.grouponPlatform || 0] || ''

interface BillLine {
  key: string
  name: string
  spec: string
  src: string
  unit: number
  qty: number
  gift: number
  amount: number
  /** 被预设优惠让掉多少（合成一行的几样加起来） */
  promoOff: number
  isSet: boolean
  /** 团购套餐：美团、抖音 */
  platform: string
}
// 被预设优惠让了钱的那一行，名字下面小字只写优惠名（"招牌 8 折"），限定了酒款或分类的才写（见 lineTag）；让了多少只在合计里写
const promoLine = (off: number) => (off > 0 ? lineTag.value : '')
// 平时：同一款、同一种规格、同一个单价的酒合成一行；团购套餐按"项目 + 团购价 + 一份里有哪几杯"合成一行
// （任选的套餐两轮挑得不一样就分两行，跟同一款酒不同规格分开列一样）
const lines = computed(() => {
  const map = new Map<string, BillLine>()
  for (const b of order.value?.batches || []) {
    for (const i of b.items) {
      if (i.kind === Api.KIND_IN_SET) continue
      // 退掉的不上账单；送的照样列出来，标上"赠"，金额里不算
      const live = i.quantity - i.voidQuantity
      if (live <= 0) continue
      const isSet = i.kind === Api.KIND_SET
      const key = isSet ? `set|${i.grouponId}|${i.unitPrice}|${i.specText || ''}` : `${i.productId}|${i.specText || ''}|${i.unitPrice}`
      const line = map.get(key) || {
        key,
        name: i.productName,
        spec: i.specText || '',
        src: isSet ? '' : img(i.picUrl),
        unit: i.unitPrice,
        qty: 0,
        gift: 0,
        amount: 0,
        promoOff: 0,
        isSet,
        platform: isSet ? platformOf(i) : ''
      }
      line.qty += live
      line.gift += i.giftQuantity
      line.amount += i.amount
      line.promoOff += i.promoOff || 0
      map.set(key, line)
    }
  }
  return [...map.values()].map((l) => ({ ...l, unitText: yuan(l.unit), amountText: yuan(l.amount), promoText: promoLine(l.promoOff) }))
})
// 反结账时能点开的：套餐只能退单（岗位能退单才行），套餐里的杯不单独点
const canTouch = (i: OrderItem) => (i.kind === Api.KIND_SET ? me.perms.canVoid : i.kind === Api.KIND_IN_SET ? false : canAdjust.value)
// 反结账时：逐样列出来（不合并），点一样能退单、赠送。套餐下面一行同样是它的内容摘要，套餐里的杯不单独列
const items = computed(() =>
  (order.value?.batches || [])
    .flatMap((b) => b.items)
    .filter((i) => i.kind !== Api.KIND_IN_SET && i.quantity - i.voidQuantity > 0)
    .map((i) => {
      const isSet = i.kind === Api.KIND_SET
      return {
        item: i,
        isSet,
        platform: isSet ? platformOf(i) : '',
        src: isSet ? '' : img(i.picUrl),
        spec: i.specText || '',
        live: i.quantity - i.voidQuantity,
        unitText: yuan(i.unitPrice),
        money: yuan(i.amount),
        promoText: promoLine(i.promoOff || 0),
        touch: canTouch(i)
      }
    })
)

// ---------- 已收 ----------
/** 这张团购券还有效（没退）。整改 C 之前记的、还没补老数据的没有记法：一分没退过的算有效 */
const couponLive = (p: Payment) => p.couponActive === 1 || (p.grouponType == null && p.refundedAmount === 0)
interface PaidRow {
  key: string
  /** 现金、扫码是这一笔；团购券是这几张里的第一张 */
  p: Payment
  /** 团购券：这一行是哪几张（同一次记的，都还有效，或者都退掉了）。现金、扫码是空的 */
  coupons: Payment[]
  name: string
  tone: string
  money: string
  time: string
  /** 现金、扫码已经退了多少 */
  refunded: string
  /** 团购券下面一行小字：美团 · 双人特调 ×2 · …567812；代金券：美团 · 58 代 100 · 抵 ¥100 */
  sub: string
  /** 退掉的那几张：划掉 */
  struck: boolean
  /** 岗位有退款的权限，而且还有能退的 */
  canRefund: boolean
}
const couponRow = (bid: number, list: Payment[], struck: boolean, free: boolean): PaidRow => {
  const p = list[0]
  const parts = [couponLabel(p, list.length)]
  if (p.grouponType === Api.GROUPON_VOUCHER && !struck) parts.push(`抵 ¥${yuan(list.reduce((s, x) => s + (x.couponOffset || 0), 0))}`)
  const tails = list.map((x) => codeTail(x.couponCode)).filter(Boolean)
  if (tails.length) parts.push(tails.join(' '))
  return {
    key: `g${bid}${struck ? '-x' : ''}`,
    p,
    coupons: list,
    name: METHOD_NAMES[GROUPON],
    tone: METHOD_TONES[GROUPON],
    money: yuan(list.reduce((s, x) => s + x.amount, 0)),
    time: clock(p.paidAt || p.createTime),
    refunded: '',
    sub: parts.join(' · '),
    struck,
    canRefund: free && !struck
  }
}
// 团购券同一次记的几张合成一行（还有效的一行，退掉的另一行划掉），排在第一张的位置上
const paidList = computed<PaidRow[]>(() => {
  const free = me.perms.canRefund && !pending.value
  const slots: (Payment | number)[] = []
  const batches = new Map<number, Payment[]>()
  for (const p of (info.value?.payments || []).filter((x) => x.status === 1)) {
    if (p.method !== GROUPON) {
      slots.push(p)
      continue
    }
    const bid = p.grouponBatchId || p.id
    if (!batches.has(bid)) {
      batches.set(bid, [])
      slots.push(bid)
    }
    batches.get(bid)!.push(p)
  }
  const rows: PaidRow[] = []
  for (const s of slots) {
    if (typeof s !== 'number') {
      rows.push({
        key: 'p' + s.id,
        p: s,
        coupons: [],
        name: METHOD_NAMES[s.method],
        tone: METHOD_TONES[s.method],
        money: yuan(s.amount),
        time: clock(s.paidAt || s.createTime),
        refunded: s.refundedAmount ? yuan(s.refundedAmount) : '',
        sub: '',
        struck: false,
        canRefund: free && s.amount - s.refundedAmount > 0
      })
      continue
    }
    const all = batches.get(s) || []
    const live = all.filter(couponLive)
    const gone = all.filter((p) => !couponLive(p))
    if (live.length) rows.push(couponRow(s, live, false, free))
    if (gone.length) rows.push(couponRow(s, gone, true, false))
  }
  return rows
})
// 多收了（单点部分）先退款：先挑最后一笔还能退的现金、收款码；没有再挑最后一张代金券、手填（整张退，套餐券退了不顶单点）
const overRefund = computed(() => {
  const i = info.value
  if (!i || !me.perms.canRefund || pending.value) return null
  const live = (i.payments || []).filter((p) => p.status === 1 && p.amount - p.refundedAmount > 0)
  const cash = [...live].reverse().find((p) => p.method !== GROUPON)
  if (cash) return { p: cash, coupons: [] as Payment[] }
  const normal = live.filter((p) => p.method === GROUPON && couponLive(p) && p.grouponType !== Api.GROUPON_SET)
  const last = normal[normal.length - 1]
  if (!last) return null
  const bid = last.grouponBatchId || last.id
  return { p: last, coupons: normal.filter((p) => (p.grouponBatchId || p.id) === bid) }
})

const toFen = (text: string) => (/^\d+(\.\d{1,2})?$/.test(text.trim()) ? Math.round(parseFloat(text) * 100) : NaN)
const amountFen = computed(() => toFen(amountText.value))
// 等客人付的那一屏的"结清并清台"：这一笔正好收齐、单子还占着桌才有；点开没有，照后端记在这一笔上的
const canPendingClear = computed(() => !!info.value && !!pending.value && pending.value.amount === info.value.remaining && onTable.value)
const pendingClears = computed(() => !!pending.value?.clearTable)
// 现金确认面板里的"结清并清台"：这一笔正好收齐、单子还占着桌才有
const cfExact = computed(() => !!info.value && cfAmount.value === info.value.remaining && onTable.value)
// 有面板开着的时候，报错写在面板里
const panelOpen = computed(() => refundOpen.value || cfOpen.value || gsOpen.value || adjusting.value || splitOpen.value)

// ---------- 手机上的排法（减法，2026-12-08）----------
// 收款码那一屏画的是哪一笔。平板：等客人付的那一笔。手机：它没了（到账、取消）面板正往下收的那一会儿还照它画，不然面板是空着滑下去的
const qrLast = ref<Payment | null>(null)
watch(pending, (p) => {
  if (p) qrLast.value = p
})
const qrShown = computed(() => (wide.value ? pending.value : pending.value || qrLast.value))
/** 手机上那块面板真开着：有一笔在等客人付，或者已经结清（在这一页上结清的，refresh 里把 sheet 打开） */
const sheetOn = computed(() => sheet.value && (!!pending.value || done.value))
// 等的那一笔没了，单又没结清（只收了一部分、取消了、别的设备取消了）：面板收起来
watch(
  () => !pending.value && !done.value,
  (idle) => {
    if (idle) sheet.value = false
  }
)
/**
 * 底下固定的那一块写什么：
 * done 已结清；pending 等客人付；over 多收了先退款；settle 不差钱了点结清；collect 平时，直接摆现金、团购券、收款码。
 * 平时没收过钱叫"应收"，打了折的前面划掉的是合计（was）；收过钱、退过钱以后叫"还差"，不划
 */
const dock = computed(() => {
  const i = info.value
  if (!i) return null
  if (done.value) return { kind: 'done', lab: '已结清', money: yuan(i.paid), was: '', over: false }
  if (pending.value) return { kind: 'pending', lab: '等待支付', money: yuan(pending.value.amount), was: '', over: false }
  if (normalDue.value < 0) return { kind: 'over', lab: '多收', money: yuan(-normalDue.value), was: '', over: true }
  const part = i.paid > 0 || i.refunded > 0
  return {
    kind: i.remaining === 0 ? 'settle' : 'collect',
    lab: part ? '还差' : '应收',
    money: yuan(i.remaining),
    was: !part && i.total > i.remaining ? yuan(i.total) : '',
    over: false
  }
})
/** "优惠"那一行右边：现在用着什么、让了多少。什么都没用是空的（页面上写"无"） */
const discRow = computed(() => {
  const i = info.value
  if (!i) return { name: '', off: '' }
  const parts: string[] = []
  // 手动和预设优惠同一时间只有一个起作用
  if (i.promoId && i.promoName) parts.push(i.promoName)
  else {
    if (i.discountRate < 100) parts.push(`${i.discountRate / 10} 折`)
    if (i.reduceAmount > 0) parts.push('减免')
  }
  if (i.wipeZero) parts.push('抹零')
  // 只用过送酒的优惠：写它的名字（送的那一杯账单上标着"赠 1"）
  if (!parts.length && i.giftPromo) parts.push(i.giftPromo.name)
  return { name: parts.join(' · '), off: i.discount > 0 ? money(-i.discount) : '' }
})
/**
 * 出不出"优惠"那一行。已结清的不出（合计那一块写着优惠）。
 * 改不了了的（单点收过钱、在等客人付）：合计那一块出来了就看那里，这一行不出；没出来、单上又有优惠的，这一行留着只看不点（没有小箭头）
 */
const showDisc = computed(() => {
  if (!info.value || done.value) return false
  if (!locked.value) return true
  return !showTotals.value && !!discRow.value.name
})
/** 出不出"分开收"：现金、收款码收得进的时候（没结清、没在等客人付、没多收、单点还差大于 0） */
const canSplit = computed(() => !!info.value && !done.value && !pending.value && !overpaid.value && normalOpen.value)
/**
 * 出不出合计那一块。平板照原来一直出。手机上平时不出（应收在底下写着，优惠在"优惠"那一行写着），
 * 钱动过了（收过、退过、有团购优惠）或者已结清、反结账中才出：这时候底下写的是"还差""已结清"，合计、应收、已收要有地方看
 */
const showTotals = computed(() => {
  const i = info.value
  if (!i) return false
  return wide.value || done.value || reopened.value || i.paid > 0 || i.refunded > 0 || i.grouponOff > 0
})
const openDisc = () => {
  if (locked.value) return
  disarmSwap()
  note.value = null
  discOpen.value = true
}
// 点面板外面关掉"优惠"面板：在等第二下的"确认换"也收回去
const closeDisc = () => {
  discOpen.value = false
  disarmSwap()
}
/** 手机上"优惠"面板：点一条用上了，面板自己收起。没用上（报错、等"确认换"）留着 */
const discDone = (ok: boolean) => {
  if (ok && !wide.value) discOpen.value = false
  return ok
}
const openSplit = () => {
  if (!canSplit.value) return
  error.value = ''
  disarm()
  splitOpen.value = true
}

// 明细：退单、赠送、退款、反结账，晚的在前。不是今天的写上日期
// 一次退单退到了送出去的那几份时，后端拆成了几条记录：合回一次一行。小标签（出品后退、赠送 / 含赠 1、记为未出品 · 小周、优惠）
// 由 adjustTags() 给，跟今日订单、交班单一样；按优惠送的那杯、退掉这种送的那杯，原因后面写优惠名（原因里已经有的不重复）
const when = (ms: number) => (new Date(ms).toDateString() === new Date().toDateString() ? clock(ms) : dayClock(ms))
const details = computed(() => {
  const i = info.value
  if (!i) return []
  const rows: { key: string; at: number; main: string; sub: string; money: string; tags: Api.AdjustTag[] }[] = []
  for (const a of Api.mergeAdjusts(i.adjusts || [])) {
    const tail = a.promoName && !(a.reason || '').includes(a.promoName) ? ` · ${a.promoName}` : ''
    rows.push({
      key: 'a' + a.id,
      at: a.operatedAt,
      main: `${a.type === Api.ADJUST_VOID ? '退单' : '赠送'} · ${a.productName} × ${a.quantity} · ${a.reason}${tail}`,
      sub: `${a.operatorName} ${when(a.operatedAt)}`,
      money: '¥' + yuan(a.amount),
      tags: Api.adjustTags(a)
    })
  }
  for (const r of i.refunds || []) {
    // 退的是团购券：退券 · 美团 · 双人特调 · 收错了
    const coupon = r.method === GROUPON ? (i.payments || []).find((p) => p.id === r.paymentId) : undefined
    rows.push({
      key: 'r' + r.id,
      at: r.refundedAt,
      main: coupon ? `退券 · ${couponLabel(coupon)} · ${r.reason}` : `退款 · ${METHOD_NAMES[r.method]} · ${r.reason}`,
      sub: `${r.refundedByName} ${when(r.refundedAt)} · ${r.afterSettle ? '结清后' : '结清前'}`,
      money: '¥' + yuan(r.amount),
      tags: []
    })
  }
  // 反结账：改前应收 → 改后应收，还没重新结清的写"未结"（跟交班单上的写法一样）
  ;(i.reopens || []).forEach((v, n) => {
    rows.push({
      key: 'v' + n,
      at: v.operatedAt,
      main: `反结账 · ${v.operatorName}`,
      sub: when(v.operatedAt),
      money: `${money(v.beforeAmount)} → ${v.afterAmount == null ? '未结' : money(v.afterAmount)}`,
      tags: []
    })
  })
  return rows.sort((a, b) => b.at - a.at)
})

const disarm = () => {
  armed.value = ''
  if (armTimer) clearTimeout(armTimer)
}
const arm = (key: ArmKey) => {
  disarm()
  armed.value = key
  armTimer = setTimeout(() => (armed.value = ''), 3000)
}
// ---------- "确认换"：换掉别的优惠要点两下 ----------
const disarmSwap = () => {
  if (swapTimer) clearTimeout(swapTimer)
  swapTimer = undefined
  swap.value = ''
  if (note.value?.swap) note.value = null
}
// 后端回了"要确认"：这一格变"确认换"，这一排下面红字写后端那句话（换掉谁、换完应收多少）；3 秒不点自己恢复
const armSwap = (key: string, row: NoteRow, text: string) => {
  if (swapTimer) clearTimeout(swapTimer)
  swap.value = key
  note.value = { row, text, red: true, swap: true }
  swapTimer = setTimeout(disarmSwap, 3000)
}
/** 这一格在等第二下"确认换" */
const swapOn = (key: string) => swap.value === key

/**
 * 做一件事，做完重新取一遍账和预设优惠（每做完一件事，预设优惠在这张单上的样子都可能变）。做成了回 true。
 * row：优惠那几排做的事，报错写在那一排下面；swapKey：后端回"要确认换"时，等第二下的是哪一格
 */
const act = async (fn: () => Promise<unknown>, opts: { row?: NoteRow; swapKey?: string } = {}) => {
  if (busy.value) return false
  busy.value = true
  error.value = ''
  note.value = null
  undoNote.value = '' // 做下一件事了：上一次退券的提醒收起来（这一次又是退券、退成了，doRefund 再写上）
  unsureError = ''
  lastCode = 0
  try {
    await fn()
    await refresh()
    return true
  } catch (e) {
    const err = e as ApiError
    lastCode = err.code
    if (opts.swapKey && (err.code === Api.PAY_REPLACES_PROMO || err.code === Api.PROMO_REPLACES_MANUAL)) armSwap(opts.swapKey, opts.row || 'promo', err.message)
    else if (opts.row) note.value = { row: opts.row, text: err.message, red: true, swap: false }
    else error.value = err.message
    // 同一个操作编号换了参数：下次点换新的
    if (err.code === Api.REQUEST_ID_REUSED) {
      payRid.done()
      paySig = ''
      gpRid.done()
      gpSig = ''
      gpDraft.value = null
      refundDrafts.clear()
      couponDrafts.clear()
      adjustRid.done()
      adjustSig = ''
    }
    refresh().catch(() => {})
    return false
  } finally {
    busy.value = false
    loadPromos()
  }
}

// ---------- 手动打折、减免（只打单点部分）；抹零单独一个开关 ----------
// 改手动折扣：rate 折扣、reduce 减免都是改完之后的样子。key 是点的那一格：单上用着预设优惠时，第一下后端回"替换「熟客 9 折」 · 应收 ¥290"，
// 这一格变"确认换"，3 秒内再点同一格才带上"确认换"真换（预设优惠整个清掉，只留这次填的）。做成了回 true
// keep：手机上做成了也不收起"优惠"面板（"其他"、用着预设优惠时点减免框：先清掉预设优惠，接着要在面板里填数）
const applyDiscount = (key: string, rate: number, reduce: number, row: NoteRow, keep = false) => {
  if (locked.value || setOnly.value) return Promise.resolve(false)
  // 单上用着别人用的、我动不了的预设优惠：直接写是谁用的，不先问要不要换（后端也是先查能不能动，再问）
  if (promoHeld.value) {
    disarmSwap()
    note.value = { row, text: heldText.value, red: false, swap: false }
    return Promise.resolve(false)
  }
  const confirm = swapOn(key)
  disarmSwap()
  const hadPromo = promoOn.value
  return act(
    async () => {
      await Api.setDiscount(orderId.value, rate, reduce, confirm ? true : undefined)
      // 换掉了预设优惠：账单上每一行下面的优惠名（"招牌 8 折"）跟着没了，把单重新取一遍（取不到不算没做成）
      if (hadPromo) await loadOrder().catch(() => {})
    },
    { row, swapKey: key }
  ).then((ok) => (keep ? ok : discDone(ok)))
}
const pickRate = (rate: number) => {
  if (locked.value || setOnly.value) return
  customOpen.value = false
  customRate.value = ''
  applyDiscount('r' + rate, rate, info.value!.reduceAmount, 'rate')
}
// "其他"：自己填几折。用着预设优惠时点两下先把它清掉（清成没有折扣），清掉了才出输入框
const openCustom = async () => {
  if (locked.value || setOnly.value) return
  if (promoOn.value) {
    if (await applyDiscount('other', 100, 0, 'rate', true)) customOpen.value = true
    return
  }
  customOpen.value = true
}
const applyCustom = () => {
  const n = Number(customRate.value)
  if (!customRate.value.trim()) return
  if (!/^\d(\.\d)?$/.test(customRate.value.trim()) || n < 1 || n > 9.9) {
    note.value = { row: 'rate', text: '几折填 1 到 9.9，比如 8.8', red: true, swap: false }
    return
  }
  applyDiscount('custom', Math.round(n * 10), info.value!.reduceAmount, 'rate')
}
const applyReduce = () => {
  const fen = reduceText.value.trim() ? toFen(reduceText.value) : 0
  if (Number.isNaN(fen)) {
    note.value = { row: 'reduce', text: '减免填金额，最多两位小数', red: true, swap: false }
    return
  }
  if (fen === info.value!.reduceAmount) return
  applyDiscount('reduceInput', info.value!.discountRate, fen, 'reduce')
}
// 用着预设优惠时减免框不能填：点一下变"确认换"，再点一下清掉预设优惠（清成没有折扣），之后才能填
const tapReduceSwap = () => {
  if (locked.value || setOnly.value || noDiscount.value) return
  applyDiscount('reduce', 100, 0, 'reduce', true)
}
// 抹零：谁都能点，不看折扣权限，也不碰手动折扣和预设优惠
const toggleWipe = () => {
  if (locked.value || setOnly.value) return
  disarmSwap()
  act(() => Api.setWipe(orderId.value, !info.value!.wipeZero), { row: 'reduce' }).then(discDone)
}
// 折扣那几格：亮着的是现在的手动折扣（用着预设优惠时都不亮），在等第二下的变"确认换"
const rateChip = (rate: number) => ({
  'is-on': !!info.value && info.value.discountRate === rate && !customOpen.value && !promoOn.value && !swapOn('r' + rate),
  'is-off': floor.value > rate,
  'is-confirm': swapOn('r' + rate)
})

// ---------- 预设优惠：点一下用上（打折、满减之间直接换），再点一下用着的那条是取消 ----------
type PromoState = NonNullable<Promo['state']>
// 后端没回这张单上的样子（老接口）：单上用着的算用着，别的算能用
const stateOf = (p: Promo): PromoState => p.state || (info.value?.promoId === p.id ? 'on' : 'ok')
// 规则：方式和时段，招牌 8 折 · 19:00–21:00、满 300 减 30、送金汤力 1 杯。不限范围的打折（"整单"）、不限时段的不写，每天的不写"每天"
const ruleLineOf = (p: Promo) => {
  const scope = scopedOf(p) ? p.scopeText + ' ' : ''
  const time = !p.timeText || p.timeText === '不限' ? '' : p.timeText.replace(/^每天\s*/, '')
  return scope + p.ruleText + (time ? ' · ' + time : '')
}
const promoChips = computed(() =>
  promos.value.map((p) => {
    const st = stateOf(p)
    const arming = swapOn('p' + p.id)
    // 下面一行写规则，用着的也写：让了多少只在合计里写一次（用户 12-01 定，原来用着的写"−¥29.20"，跟合计写了两遍）
    let sub = ruleLineOf(p)
    if (st === 'on') {
      // 用着但这会儿一分没让的，写为什么（"还差 ¥26 才满 300"）：合计里没有优惠那一行，不写看不出为什么没让
      const off = p.off ?? info.value?.promoOff ?? 0
      if (off <= 0 && p.hint) sub = p.hint
    } else if (st === 'gifted') sub = '已送'
    return {
      p,
      st,
      arming,
      // 在等第二下：上面写"确认换"，下面写是哪一条。
      // 名字跟规则一字不差的（演示店的"满 300 减 30"）下面不再写一遍，只一行（同一句话一屏只写一次）
      name: arming ? '确认换' : p.name,
      sub: arming ? p.name : sub === p.name ? '' : sub,
      lit: (st === 'on' || st === 'gifted') && !arming,
      dim: st === 'no' || st === 'blocked'
    }
  })
)
const tapPromo = (p: Promo) => {
  if (done.value || busy.value) return
  const st = stateOf(p)
  // 送过的点不动
  if (st === 'gifted') return
  // 这张单上用不了的：在这一排下面写原因
  if (st === 'no' || st === 'blocked') {
    disarmSwap()
    note.value = p.hint ? { row: 'promo', text: p.hint, red: false, swap: false } : null
    return
  }
  // 别人用的、我动不了的那条
  if (st === 'on' && p.canTouch === false) {
    disarmSwap()
    note.value = { row: 'promo', text: heldText.value, red: false, swap: false }
    return
  }
  // 打折、满减：单点部分收过钱、有扫码在等就不能动了（反结账中的不拦）；送酒只在等扫码时拦（后端管）
  if (p.type !== PROMO_GIFT && locked.value) return
  const key = 'p' + p.id
  const confirm = st !== 'on' && swapOn(key)
  disarmSwap()
  act(
    async () => {
      if (st === 'on') await Api.removePromo(orderId.value)
      else await Api.applyPromo(orderId.value, p.id, confirm)
      // 把单重新取一遍：送酒会改单上的东西（赠 1）；打折、满减会改每一样酒被让了多少（账单上哪几行下面写优惠名）。
      // 打折、满减取不到单不算没做成（不然店员以为没用上，再点一下就成了取消），账单等下一次取单再更新
      if (p.type === PROMO_GIFT) await loadOrder()
      else await loadOrder().catch(() => {})
    },
    { row: 'promo', swapKey: st === 'on' ? undefined : key }
  ).then(discDone)
}
// 优惠记录：21:05 · 店长 · 打折 无 → 8 折。系统自动改的写"系统"
const logs = computed(() => (info.value?.logs || []).map((l, k) => ({ key: k, text: `${when(l.operatedAt)} · ${l.operatorName || '系统'} · ${l.text}` })))

// ---------- 收款：现金、收款码只收单点部分 ----------
// 收多少由调的地方给：平板右边一栏、手机"分开收"面板收填的"本次收"（collectTyped）；手机底下那一排收单点还差的全部（collectAll）
const collect = (method: number, fen: number) => {
  if (!normalOpen.value) return
  if (Number.isNaN(fen) || fen <= 0) return (error.value = '本次收填金额，最多两位小数')
  error.value = ''
  disarm()
  // 现金：先确认金额再记。同一个金额还没记成，重开面板还是同一个操作编号
  if (method === CASH) {
    const sig = String(fen)
    if (sig !== paySig) {
      payRid.fresh()
      paySig = sig
    }
    cfAmount.value = fen
    // 手机上从"分开收"来的：那一块面板收起来，只留确认这一层
    splitOpen.value = false
    cfOpen.value = true
    return
  }
  // 收款码：每次出码都是新的一笔。"结清并清台"在等客人付的那一屏上点。出了码，手机上面板上来（平板不看 sheet）
  act(() => Api.pay(orderId.value, qrMethod.value, fen, false, rid())).then((ok) => {
    if (!ok) return
    splitOpen.value = false
    sheet.value = true
  })
}
const collectTyped = (method: number) => collect(method, amountFen.value)
const collectAll = (method: number) => collect(method, normalDue.value)
const confirmPay = async (clearTable: boolean) => {
  if (busy.value) return
  disarm()
  if (await act(() => Api.pay(orderId.value, CASH, cfAmount.value, clearTable, payRid.get()))) {
    payRid.done()
    paySig = ''
    cfOpen.value = false
  }
}
// 点面板外面关掉确认面板
const closeCf = () => {
  cfOpen.value = false
}

// ---------- 团购券：一张券记一笔 ----------
const openGroupon = () => {
  if (busy.value || !info.value || info.value.remaining <= 0 || overpaid.value) return
  error.value = ''
  disarm()
  // 操作编号不在这里换（跟现金一样）：上一次没记成或者回包丢了，关了面板再开、记同样的东西还是同一个编号，
  // 其实已经记上了的话后端原样返回，不会记两次。记成了、或者报"操作编号重复了"才换
  gsOpen.value = true
  // 店主可能刚建了代金券：再取一遍（先用手里的）
  loadGroupons()
}
const submitGroupon = async (body: Omit<PayGrouponBody, 'orderId' | 'clearTable' | 'requestId'>, clearTable: boolean, draft: GrouponDraft) => {
  if (busy.value) return
  disarm()
  // 后端认同一次只看记法、哪一行套餐或哪个项目、平台、张数、金额：这几样变了才换新编号。
  // 券码不算在里面：回包丢了以后补填券码再点，还是同一个编号（没填码的那一张唯一索引拦不住，换了编号就记成两张）。
  // 面板交出来的这几样只认店员自己点的（不跟着刷新变，见 GrouponSheet 开头），所以原样再点就是同一个编号
  const sig = JSON.stringify([body.type, body.itemId ?? null, body.grouponId ?? null, body.platform ?? null, body.count, body.amount ?? null])
  if (sig !== gpSig) {
    gpRid.fresh()
    gpSig = sig
  }
  // 先记下这一份：没做成（或者结果不明）关了面板再开，原样恢复
  gpDraft.value = draft
  if (await act(() => Api.payGroupon({ ...body, orderId: orderId.value, clearTable, requestId: gpRid.get() }))) {
    gpRid.done()
    gpSig = ''
    gpDraft.value = null
    gsOpen.value = false
  }
}
const closeGs = () => {
  gsOpen.value = false
}

// ---------- 收款码 ----------
// 等客人付的那一屏切换微信、支付宝：记在这台设备上，下次出码默认它
const pickQr = (m: number) => {
  qrMethod.value = m
  try {
    uni.setStorageSync(QR_KEY, m)
  } catch {
    // 记不住就算了，下次还是默认微信
  }
}
// 等客人付的时候点开、关掉"结清并清台"（记在这一笔上）
const togglePendingClear = () => {
  if (busy.value || !pending.value) return
  const on = !pendingClears.value
  disarm()
  act(() => Api.setPendingClear(pending.value!.id, on))
}
// 这两个按钮在手机上面板往下收的那一会儿还画着（qrLast），那一笔已经没了就不做
const fakeConfirm = () => {
  if (!pending.value) return
  disarm()
  act(() => Api.fakeConfirm(pending.value!.id, qrMethod.value))
}
const cancelPending = () => {
  if (!pending.value) return
  disarm()
  act(() => Api.cancelPending(pending.value!.id))
}
// 不差钱了：结清（clearTable 结清并清台）
const settle = (clearTable: boolean) => {
  if (busy.value) return
  disarm()
  act(() => Api.settle(orderId.value, clearTable))
}

// ---------- 已结清：清台、反结账 ----------
const clearTable = async () => {
  if (busy.value) return
  disarm()
  if (await act(() => Api.clearOrder(orderId.value))) back()
}
const reopen = async () => {
  if (busy.value) return
  if (armed.value !== 'reopen') return arm('reopen')
  disarm()
  if (
    await act(async () => {
      await Api.reopenOrder(orderId.value)
      await loadOrder()
    })
  ) {
    // 手机上收起面板，先看到逐样列出来的账单
    if (!wide.value) sheet.value = false
  }
}

// ---------- 反结账时逐样改：退单、赠送、补单 ----------
// 本班还能送多少：能赠送、不是店主、岗位每班有上限的才取（只是给人看，真送的时候后端照样拦）。跟桌台详情（主页面）同一个取法。
// force：送的时候报了超额度，说明有上限，手里的权限可能还是旧的（店主刚设了上限），不看它照样取一次；旧的数先留着，取回来再换
const loadGiftQuota = async (force = false) => {
  const n = ++quotaSeq
  if (!force) {
    giftLeft.value = null
    giftNote.value = ''
    const p = me.perms
    if (!p.canGift || p.owner || p.giftCap == null) return
  }
  try {
    const q = await Api.getGiftQuota()
    if (n !== quotaSeq) return
    giftLeft.value = q.left
    giftNote.value = q.overdue && q.bizDate ? `${monthDay(q.bizDate)} 未交班` : ''
  } catch {
    // 取不到就不写"本班可赠"，送的时候后端照样拦
  }
}
const adjust = (item: OrderItem) => {
  if (!reopened.value || !canTouch(item)) return
  error.value = ''
  adjustItem.value = item
  adjusting.value = true
  // 每次打开都重新取：送完一杯，下次打开就是新的数（套餐不能送，不用取）
  if (item.kind !== Api.KIND_SET) loadGiftQuota()
}
// 面板上用这样酒最新的样子和它那一轮（出没出品、是不是补单）：每次重新取单都换成新的
const adjustFound = computed(() => {
  const id = adjustItem.value?.id
  if (!id) return null
  for (const b of order.value?.batches || []) {
    const item = b.items.find((i) => i.id === id)
    if (item) return { item, batch: b }
  }
  return null
})
const adjustCur = computed(() => adjustFound.value?.item || adjustItem.value)
const submitAdjust = async (type: 'void' | 'gift', quantity: number, reason: string, part: AdjustPart, notMade: boolean) => {
  const id = adjustItem.value!.id
  // 后端认同一次只看哪一样、退还是送、几份、退哪种（原因、记为未出品不看）：这几样变了才换新编号。
  // 份数、退哪种是店员自己点的（面板不跟着重新取的单自动改，见 ItemAdjust 开头）：结果不明（回包丢了、退成了但后面取单失败）
  // 以后再点，就是原样重发同样的份数、种类和编号，后端认出做过了原样返回，不会多退一份。
  // 取单放在 act 里：退成了但取单失败也当"结果不明"，面板留着、编号不换，再点一次由后端认出是同一次（比账单没刷新就关面板稳）
  const sig = type === 'void' ? `${id}|void|${quantity}|${part}` : `${id}|gift|${quantity}`
  if (sig !== adjustSig) {
    adjustRid.fresh()
    adjustSig = sig
  }
  const requestId = adjustRid.get()
  const ok = await act(async () => {
    await (type === 'void' ? Api.voidItem(id, quantity, reason, requestId, part, notMade) : Api.giftItem(id, quantity, reason, requestId))
    await loadOrder()
  })
  if (ok) {
    adjustRid.done()
    adjustSig = ''
    adjusting.value = false
    return
  }
  // 没做成：单子重新取一遍，面板上这样酒还剩几份跟着变（回包丢了其实已经退了的，一看就知道）；选好的份数、种类不动，再点是原样重发
  loadOrder().catch(() => {})
  // 超了本班额度（多半是店主刚设了上限，或者刚在别的单上送过）："本班可赠"重新取一遍
  if (type === 'gift' && lastCode === Api.GIFT_CAP_EXCEEDED) loadGiftQuota(true)
}
// 补单：去点单页。也算做下一件事，退券的提醒收起来（不然补完回来还在）
const goBackfill = () => {
  undoNote.value = ''
  uni.navigateTo({ url: `/pages/order/index?orderId=${orderId.value}&backfill=1` })
}
// 账单上的"存酒"：在这张单上存酒。也算做下一件事，退券的提醒收起来（不然平板上隔着存酒面板露在右边一栏，存完回来也还在）
const openWine = () => {
  undoNote.value = ''
  wineOpen.value = true
}

// ---------- 退款、退券（要岗位有退款的权限） ----------
/** 退的是团购券：只能整张退，金额不能改 */
const refundCoupon = computed(() => refundCoupons.value.length > 0)
/** 已结清的单退现金、收款码（退券、没结清的单不分杯） */
const cupMode = computed(() => done.value && !refundCoupon.value)
/**
 * 结清后的退款能按杯勾的酒：还有杯能勾、还有钱能退的单点酒；这次面板上已经勾着的照样列（刷新后退完了的写"已退完"），
 * 好让店员原样重发（退成了但回包丢了，再点一次是同一次，不会多退）
 */
const cupItems = computed<SettleItem[]>(() =>
  cupMode.value ? (info.value?.settleItems || []).filter((s) => (s.refundableQty > 0 && s.refundable > 0) || (cups.value[s.itemId] || 0) > 0) : []
)
/** 结清后的退款要先选按杯退还是按比例（选了其中一样才能确认） */
const shareNeeded = computed(() => cupItems.value.length > 0)
/** 勾了的杯：直接从店员点的 cups 里取，不按刷新回来的数过滤 */
const pickedLines = computed<RefundPick[]>(() =>
  cupMode.value
    ? Object.entries(cups.value)
        .filter(([, n]) => n > 0)
        .map(([id, n]) => ({ itemId: Number(id), quantity: n }))
    : []
)
const settleOf = (itemId: number) => (info.value?.settleItems || []).find((s) => s.itemId === itemId)
/** 正在退的那一笔，取最新的（退成了但回包丢了的，刷新后"已退"跟着变） */
const refundPay = computed(() => (refunding.value && info.value?.payments.find((x) => x.id === refunding.value!.id)) || refunding.value)
/** 这一笔还能退多少 */
const refundLeft = computed(() => (refundPay.value ? refundPay.value.amount - refundPay.value.refundedAmount : 0))
/** 勾的这几杯一共还值多少（跟后端一个算法，见 cupValue） */
const cupWorth = computed(() =>
  pickedLines.value.reduce((sum, l) => {
    const s = settleOf(l.itemId)
    return sum + (s ? Api.cupValue(s, l.quantity) : 0)
  }, 0)
)
/** 这一笔不够退勾的这几杯（一杯的钱分在几笔收款里）：还差多少，在别的收款里接着按杯退 */
const cupShort = computed(() => (pickedLines.value.length ? Math.max(0, cupWorth.value - refundLeft.value) : 0))
// 两份勾杯是不是一样（几杯大于 0 的那几样）
const cupsKey = (m: Record<number, number>) =>
  Object.entries(m)
    .filter(([, n]) => n > 0)
    .map(([id, n]) => `${id}:${n}`)
    .sort()
    .join(',')
// 勾了杯："退多少"自动填这几杯一共值的钱，不超过这一笔还能退的（可以往小改）。
// 勾的杯跟上一次没做成的那一次一样，原样用那一次的金额：刷新后自动算出来的会变，一变就换了编号、后端当成新的一笔
const fillCups = () => {
  const d = refunding.value ? refundDrafts.get(refunding.value.id) : undefined
  if (d && !d.prorate && cupsKey(d.cups) === cupsKey(cups.value)) {
    refundText.value = d.text
    return
  }
  const v = Math.min(cupWorth.value, refundLeft.value)
  refundText.value = v > 0 ? plain(v) : ''
}
/** 一杯值多少（这一行分到的 ÷ 收钱的份数），按杯退那一行写"¥61.20 / 杯" */
const cupPrice = (s: SettleItem) => Api.cupsWorth(s.share, s.chargeQty, 1)
// 按杯退那一行的小字：小周 · ¥68.00 / 杯；退过一部分的带上已退多少；退完了的（这次勾着的才列）写"已退完"
const cupSub = (s: SettleItem) => {
  if (s.refundableQty <= 0 || s.refundable <= 0) return `${s.orderedByName} · 已退完`
  const off = s.share - s.refundable
  return `${s.orderedByName} · ${money(cupPrice(s))} / 杯${off > 0 ? ' · 已退 ' + money(off) : ''}`
}
const stepCup = (s: SettleItem, d: number) => {
  const cur = cups.value[s.itemId] || 0
  // 最多勾到还能勾的；刷新后退完了、这次已经勾着的只能往下减
  const n = Math.max(0, Math.min(Math.max(s.refundableQty, cur), cur + d))
  if (n === cur) return
  cups.value = { ...cups.value, [s.itemId]: n }
  if (n > 0) prorate.value = false
  fillCups()
}
// 按比例：勾的杯清掉，"退多少"清空、自己填。不替店员填这一笔还能退的全部：填了，不改就点确认，就是整笔按比例退了
const toggleProrate = () => {
  prorate.value = !prorate.value
  if (!prorate.value) return
  cups.value = {}
  refundText.value = ''
}
const openRefund = (p: Payment, fen?: number) => {
  if (!me.perms.canRefund || p.amount - p.refundedAmount <= 0 || pending.value) return
  error.value = ''
  rfToTop()
  refundCoupons.value = []
  couponPicked.value = true
  couponNote.value = ''
  refunding.value = p
  // 这一笔上一次没做成（或者结果不明）：原样恢复勾的杯、按比例、金额、原因，再点还是同一个编号
  const d = refundDrafts.get(p.id)
  if (d) {
    cups.value = { ...d.cups }
    prorate.value = d.prorate
    refundText.value = d.text
    refundReason.value = d.reason
    refundOpen.value = true
    return
  }
  refundReason.value = ''
  cups.value = {}
  prorate.value = false
  // "退多少"：已结清、要先选按杯退还是按比例的，先空着（勾了杯自动填，点了按比例自己填）；
  // 别的（没结清的单、结清了但没有能勾的酒）照旧先填这一笔还能退的，多收了先退的填多收的那部分
  refundText.value = shareNeeded.value && fen == null ? '' : plain(fen ?? p.amount - p.refundedAmount)
  // 单上只有一样单点的酒、还能勾：自动勾上一杯。几样酒里别的退完了、只剩一样能勾的不自动勾（不替店员挑是谁的酒）
  const all = cupMode.value ? info.value?.settleItems || [] : []
  if (all.length === 1 && cupItems.value.length === 1) {
    cups.value = { [all[0].itemId]: 1 }
    fillCups()
  }
  refundOpen.value = true
}
// 同一次记的那几张券用哪个编号认（grouponBatchId，老数据没有就是这一张自己的编号）
const batchOf = (p: Payment) => p.grouponBatchId || p.id
// 退券：同一次记的、还有效的几张里点选一张，默认最后一张。
// 这几张上一次退券没做成（couponDrafts 记着）：那一张还在就原样选它、恢复原因（再点还是原来的编号）；
// 已经不在了（其实已经退了）就先不选，写"刚才那张已经退了"，让店员自己点一张（不替他选别的那张，免得多退）
const openCouponRefund = (list: Payment[], pick?: Payment) => {
  if (!me.perms.canRefund || !list.length || pending.value) return
  const d = couponDrafts.get(batchOf(list[0]))
  const again = d ? list.find((x) => x.id === d.paymentId) : undefined
  const p = again || pick || list[list.length - 1]
  error.value = ''
  rfToTop()
  refundCoupons.value = list
  refunding.value = p
  refundText.value = plain(p.amount)
  refundReason.value = again && d ? d.reason : ''
  couponPicked.value = !d || !!again
  let gone = couponPicked.value ? '' : '刚才那张已经退了'
  // 那一次结果不明、还没提醒过去平台撤销的（取到账时页面上正写着报错，没提醒成）：接在后面写上，算提醒过了。
  // 面板开着，收款那一块的提醒不显示，一屏只写一处
  const was = d && !again && d.unsure ? info.value?.payments.find((x) => x.id === d.paymentId) : undefined
  if (d && was && !couponLive(was)) {
    d.unsure = false
    const undo = undoTextOf(was.grouponPlatform)
    if (undo) gone += ' · ' + undo
  }
  couponNote.value = gone
  cups.value = {}
  prorate.value = false
  refundOpen.value = true
}
const tapPaid = (x: PaidRow) => {
  if (!x.canRefund) return
  if (x.coupons.length) openCouponRefund(x.coupons)
  else openRefund(x.p)
}
const pickCoupon = (p: Payment) => {
  refunding.value = p
  refundText.value = plain(p.amount)
  couponPicked.value = true
}
// 退券面板上一张一行：券码尾号（没填写第几张），代金券后面写抵多少
const couponChoice = (p: Payment, k: number) =>
  [codeTail(p.couponCode) || `第 ${k + 1} 张`, p.grouponType === Api.GROUPON_VOUCHER ? `抵 ¥${yuan(p.couponOffset || 0)}` : ''].filter(Boolean).join(' · ')
// 美团 · 双人特调 · 21:05 收
const couponWhere = computed(() => {
  const p = refunding.value
  return p ? `${couponLabel(p)} · ${clock(p.paidAt || p.createTime)} 收` : ''
})
// 退券退成了以后提醒去平台撤销（见 undoNote）。美团按类目不一样、酒吧的时限没查实，不写；抖音官方写的是验后 1 小时内。
// 以前记的没有平台：不提醒
const undoTextOf = (platform?: number | null) => {
  if (platform === 1) return `去${PLATFORM_APP[1]}撤销验券`
  if (platform === 2) return `去${PLATFORM_APP[2]}撤销核销 · 验后 1 小时内`
  return ''
}
// 退券结果不明以后马上再取一遍账（等它取完，这一会儿按钮按不动，跟存酒页取酒一样）：这一张已经退掉了回 true；取不到、还在回 false
const couponGone = async (id: number) => {
  busy.value = true
  try {
    await refresh()
    const p = info.value?.payments.find((x) => x.id === id)
    return !!p && !couponLive(p)
  } catch {
    return false
  } finally {
    busy.value = false
  }
}
// 退券结果不明、当时没看出退没退成的那一次（CouponDraft.unsure）：之后哪一次取到的账（refresh）上那一张已经退掉了，就是退成了，
// 提醒一次去平台撤销（同一次记的几张都退完了的，那一行划掉、点不开，只能在这里提醒）。
// 页面上正写着别的报错时先不提醒（写不出来，下一次做事又清掉了），等下一次取账；正写着的是那一次的"连不上服务器"，收掉它再提醒。
// 退券面板还开着那一张的，照退成了关掉。这一次照旧记着：同一次记的几张里还有没退的，点开那一行照旧写"刚才那张已经退了"、不默认选别的那张
const remindUnsure = () => {
  if (error.value && error.value !== unsureError) return
  for (const d of couponDrafts.values()) {
    if (!d.unsure) continue
    const p = info.value?.payments.find((x) => x.id === d.paymentId)
    if (!p || couponLive(p)) continue
    d.unsure = false
    if (refundOpen.value && refundCoupon.value && refunding.value?.id === d.paymentId) refundOpen.value = false
    error.value = ''
    unsureError = ''
    undoNote.value = undoTextOf(p.grouponPlatform)
  }
}
// 多收了：打开最后一笔能退的现金、收款码，金额先填多收的那部分；没有就打开代金券、手填的退券
const refundFirst = () => {
  const r = overRefund.value
  if (!r || !info.value) return
  if (r.coupons.length) openCouponRefund(r.coupons, r.p)
  else openRefund(r.p, Math.min(-normalDue.value, r.p.amount - r.p.refundedAmount))
}
// 结清后的退款没选按杯还是按比例，按钮是灰的（刷新后退完了、这次勾着的杯也算选了，好原样重发）；"退多少"空着也是灰的（退券不用填）
const refundReady = computed(
  () =>
    !!refundReason.value &&
    !busy.value &&
    (refundCoupon.value ? couponPicked.value : !!refundText.value.trim()) &&
    (!shareNeeded.value || pickedLines.value.length > 0 || prorate.value)
)
const doRefund = async () => {
  if (!refundReady.value || !refunding.value) return
  // 团购券整张退：就是这一笔的金额
  const fen = refundCoupon.value ? refunding.value.amount : toFen(refundText.value)
  if (Number.isNaN(fen) || fen <= 0) return (error.value = '退多少填金额，最多两位小数')
  const id = refunding.value.id
  // 退券：整张退，金额就是这一笔；同一张再点还是同一个编号（关了面板再开也是，记在 couponDrafts 里）
  if (refundCoupon.value) {
    if (!couponPicked.value) return
    const bid = batchOf(refunding.value)
    const sig = `${id}|${fen}`
    const old = couponDrafts.get(bid)
    const requestId = old && old.sig === sig ? old.rid : rid()
    const draft: CouponDraft = { paymentId: id, reason: refundReason.value, sig, rid: requestId }
    couponDrafts.set(bid, draft)
    const undo = undoTextOf(refunding.value.grouponPlatform)
    let ok = await act(() => Api.refund(id, fen, refundReason.value, requestId))
    // 结果不明（回包丢了、退成了但后面取账失败、后端自己出错）：马上再取一遍账，这一张已经退掉了就是退成了，照退成了办（核对后补）。
    // 还是看不出来（取不到账，或者这一张还在）：面板、这一次原样留着（再点还是同一个编号），记成 unsure，之后取到账看到它退掉了再提醒
    if (!ok && unknownOutcome(lastCode)) {
      ok = await couponGone(id)
      if (!ok) {
        draft.unsure = true
        unsureError = error.value
      }
    }
    if (ok) {
      couponDrafts.delete(bid)
      // 等结果的时候点了面板外面、又点开了别的那一笔：不关别人的面板
      if (refunding.value?.id === id) refundOpen.value = false
      error.value = ''
      // 退成了才提醒去平台撤销（原来点确认之前就写在面板里）。被拦下了（不是结果不明）act 回 false，不写
      undoNote.value = undo
    }
    return
  }
  // 按杯退：勾了哪几杯，直接取店员点的（不按刷新回来的数过滤）；按比例只看店员点没点"按比例"。
  // 已结清的单两样都没带的（后端没给能勾的酒），后端当按比例。没结清的单两样都不带
  const lines = pickedLines.value
  const byRatio = cupMode.value && prorate.value
  // 后端认退哪一笔、退多少、勾的哪几杯（整改 D 起查重也比勾的杯）：只换原因再点一次还是同一个编号，不会退两次；
  // 换了杯、改了金额就是另一次，换新编号。金额、勾杯都是店员自己点的（或者恢复的上一次），不跟着刷新变
  const sig = `${fen}|${lines.map((l) => `${l.itemId}:${l.quantity}`).sort().join(',')}`
  const old = refundDrafts.get(id)
  const requestId = old && old.sig === sig ? old.rid : rid()
  // 记下这一次：没做成（或者结果不明）关了面板再开同一笔，原样恢复
  refundDrafts.set(id, { cups: { ...cups.value }, prorate: prorate.value, text: refundText.value, reason: refundReason.value, sig, rid: requestId })
  if (await act(() => Api.refund(id, fen, refundReason.value, requestId, lines, byRatio))) {
    refundDrafts.delete(id)
    refundOpen.value = false
  }
}
const back = () => uni.navigateBack({ fail: () => uni.reLaunch({ url: '/pages/home/index' }) })
</script>

<template>
  <view class="bp pp" :class="{ wide }">
    <!-- ============ 账单、优惠、合计、明细 ============ -->
    <view class="pp-main">
      <!-- 小程序右上角有微信的胶囊按钮：这一行右边让出它的宽度（utils/device.ts 的 capRight；网页版、App 是 0），放不下的小字自己折到下一行 -->
      <view class="pp-head" :style="wide ? '' : `padding-top: ${top}px; padding-right: ${Math.max(0, device.capRight - 16)}px`">
        <view class="pp-back tap" @click="back"><image class="pp-back-icon" src="/static/icons/back.svg" /></view>
        <text class="pp-title serif">{{ order?.tableNo }} 结账</text>
        <text v-if="reopened" class="tg tg-red">反结账</text>
        <!-- 手机上不写"2 人 · 2 分钟"（减法） -->
        <text v-if="order && wide" class="pp-sub">{{ headSub }}</text>
      </view>

      <view class="card pp-bill">
        <!-- 开通了存酒、7 天以内的单：顶上一行"账单"，右边"存酒"（在这张单上存）。超过 7 天的这一行不出，从存酒页新增 -->
        <view v-if="canWine && wide" class="pp-bill-head">
          <text class="lab">账单</text>
          <text class="pp-bill-wine tap" @click="openWine">存酒</text>
        </view>
        <!-- 反结账：逐样列出来，点一样退单、赠送（套餐只能退单）；最后一行补单 -->
        <template v-if="reopened">
          <view v-for="x in items" :key="x.item.id" class="pp-line" :class="{ tap: x.touch }" @click="adjust(x.item)">
            <image v-if="x.src" class="pp-pic" :src="x.src" mode="aspectFill" />
            <view v-else class="pp-pic pp-pic-blank serif">{{ x.isSet ? '团' : x.item.productName.slice(0, 1) }}</view>
            <view class="pp-line-info">
              <view v-if="x.isSet" class="pp-set-head">
                <text class="pp-line-name serif">{{ x.item.productName }}</text>
                <text v-if="x.platform" class="gp-tag">{{ x.platform }}</text>
              </view>
              <text v-else class="pp-line-name serif">{{ x.item.productName }}</text>
              <text v-if="x.spec" class="pp-line-spec">{{ x.spec }}</text>
              <text v-if="x.promoText" class="pp-line-promo">{{ x.promoText }}</text>
            </view>
            <text v-if="x.item.giftQuantity" class="pp-gift">赠 {{ x.item.giftQuantity }}</text>
            <text class="pp-line-unit">¥{{ x.unitText }}</text>
            <text class="pp-line-qty">× {{ x.live }}</text>
            <text class="pp-line-amt serif"><text class="money-sign">¥</text>{{ x.money }}</text>
          </view>
          <view class="pp-line pp-backfill tap" @click="goBackfill"><text>＋ 补单</text></view>
        </template>
        <template v-else>
          <view v-for="l in lines" :key="l.key" class="pp-line">
            <image v-if="l.src" class="pp-pic" :src="l.src" mode="aspectFill" />
            <view v-else class="pp-pic pp-pic-blank serif">{{ l.isSet ? '团' : l.name.slice(0, 1) }}</view>
            <view class="pp-line-info">
              <view v-if="l.isSet" class="pp-set-head">
                <text class="pp-line-name serif">{{ l.name }}</text>
                <text v-if="l.platform" class="gp-tag">{{ l.platform }}</text>
              </view>
              <text v-else class="pp-line-name serif">{{ l.name }}</text>
              <text v-if="l.spec" class="pp-line-spec">{{ l.spec }}</text>
              <text v-if="l.promoText" class="pp-line-promo">{{ l.promoText }}</text>
            </view>
            <text v-if="l.gift" class="pp-gift">赠 {{ l.gift }}</text>
            <text class="pp-line-unit">¥{{ l.unitText }}</text>
            <text class="pp-line-qty">× {{ l.qty }}</text>
            <text class="pp-line-amt serif"><text class="money-sign">¥</text>{{ l.amountText }}</text>
          </view>
        </template>
      </view>

      <!-- 手机（减法）：优惠、分开收、存酒各一行，点开才展开 -->
      <view v-if="!wide && (showDisc || canSplit || canWine)" class="card pp-opts">
        <view v-if="showDisc" class="pp-row" :class="{ tap: !locked }" @click="openDisc">
          <text class="pp-row-name">优惠</text>
          <text v-if="discRow.name" class="pp-row-val is-on">{{ discRow.name }}</text>
          <text v-else class="pp-row-val">无</text>
          <text v-if="discRow.off" class="pp-row-off">{{ discRow.off }}</text>
          <image v-if="!locked" class="pp-row-arrow" src="/static/icons/chevron.svg" />
        </view>
        <view v-if="canSplit" class="pp-row tap" @click="openSplit">
          <text class="pp-row-name">分开收</text>
          <image class="pp-row-arrow" src="/static/icons/chevron.svg" />
        </view>
        <view v-if="canWine" class="pp-row tap" @click="openWine">
          <text class="pp-row-name">存酒</text>
          <image class="pp-row-arrow" src="/static/icons/chevron.svg" />
        </view>
      </view>

      <!-- 优惠那三排。平板：账单下面的一张卡片。手机（减法）：从底部滑出的"优惠"面板，点一条用上了面板自己收起 -->
      <view v-if="!wide" class="mask" :class="{ 'is-open': discOpen }" style="z-index: 30" @click="closeDisc"></view>
      <view v-if="info" class="card pp-discount" :class="[{ 'is-locked': locked }, wide ? '' : ['sheet', { 'is-open': discOpen }]]" :style="wide ? '' : 'z-index: 31'">
        <view v-if="!wide" class="sheet-bar"></view>
        <text v-if="!wide" class="pp-rf-title serif">优惠</text>
        <!-- 预设优惠：下面一行写规则，用着的亮着、也写规则（让了多少只在合计里写），送过的写"已送"，用不了的灰着（点一下写原因）。
             打折、满减之间点另一条直接换，再点用着的是取消 -->
        <view v-if="promoChips.length" class="pp-discount-row pp-promo-row">
          <text v-if="wide" class="lab">优惠</text>
          <view class="pp-chips">
            <view
              v-for="c in promoChips"
              :key="c.p.id"
              class="chip is-two tap pp-promo"
              :class="{ 'is-on': c.lit, 'is-off': c.dim, 'is-confirm': c.arming }"
              @click="tapPromo(c.p)"
            >
              <text>{{ c.name }}</text>
              <text v-if="c.sub" class="chip-sub">{{ c.sub }}</text>
            </view>
            <text v-if="note && note.row === 'promo'" class="pp-note" :class="{ 'is-red': note.red }">{{ note.text }}</text>
          </view>
        </view>
        <!-- 手动打折、减免只打单点部分：单上只有团购套餐时这两排是灰的。别人给的，标签下面写给的人 -->
        <view class="pp-discount-row" :class="{ 'is-dim': setOnly }">
          <view class="pp-lab">
            <text class="lab">折扣</text>
            <text v-if="rateBy" class="pp-by">{{ rateBy }}</text>
          </view>
          <view class="pp-chips">
            <view class="chip tap" :class="rateChip(100)" @click="pickRate(100)">{{ swapOn('r100') ? '确认换' : '无' }}</view>
            <view class="chip tap" :class="rateChip(90)" @click="floor <= 90 && pickRate(90)">{{ swapOn('r90') ? '确认换' : '9 折' }}</view>
            <view class="chip tap" :class="rateChip(80)" @click="floor <= 80 && pickRate(80)">{{ swapOn('r80') ? '确认换' : '8 折' }}</view>
            <view v-if="!customOpen" class="chip tap" :class="{ 'is-off': noDiscount, 'is-confirm': swapOn('other') }" @click="!noDiscount && openCustom()">
              {{ swapOn('other') ? '确认换' : '其他' }}
            </view>
            <view v-else class="chip is-on pp-custom">
              <input v-model="customRate" class="pp-custom-input" type="digit" :disabled="locked || setOnly" placeholder="8.8" placeholder-style="color: #7a7c84" @blur="applyCustom" @confirm="applyCustom" />
              <text>折</text>
            </view>
            <text v-if="note && note.row === 'rate'" class="pp-note" :class="{ 'is-red': note.red }">{{ note.text }}</text>
          </view>
        </view>
        <view class="pp-discount-row" :class="{ 'is-dim': setOnly }">
          <view class="pp-lab">
            <text class="lab">减免</text>
            <text v-if="reduceBy" class="pp-by">{{ reduceBy }}</text>
          </view>
          <view class="pp-chips">
            <!-- 用着预设优惠：减免框不能填，点一下变"确认换"，再点一下清掉预设优惠才能填 -->
            <view v-if="promoOn && swapOn('reduce')" class="chip tap is-confirm pp-reduce-swap" @click="tapReduceSwap">确认换</view>
            <view v-else-if="promoOn" class="pp-reduce tap" @click="tapReduceSwap">
              <text class="pp-reduce-yen">¥</text>
              <text class="pp-reduce-ph">0</text>
            </view>
            <view v-else class="pp-reduce">
              <text class="pp-reduce-yen">¥</text>
              <input v-model="reduceText" class="pp-reduce-input" type="digit" :disabled="locked || noDiscount || setOnly" placeholder="0" placeholder-style="color: #8e93a4" @blur="applyReduce" @confirm="applyReduce" />
            </view>
            <!-- 抹零：谁都能点 -->
            <view class="chip tap" :class="{ 'is-on': info.wipeZero }" @click="toggleWipe">抹零</view>
            <text v-if="note && note.row === 'reduce'" class="pp-note" :class="{ 'is-red': note.red }">{{ note.text }}</text>
          </view>
        </view>
        <!-- 优惠记录：每改一次优惠一条，点开才展开。手机上不在面板里，在最下面跟"明细"放一起 -->
        <view v-if="wide && logs.length" class="fold pp-logs" :class="{ 'is-open': logOpen }">
          <view class="fold-head tap" @click="logOpen = !logOpen">
            <text class="fold-title">优惠记录</text>
            <text class="fold-count">{{ logs.length }}</text>
            <image class="fold-arrow" src="/static/icons/chevron.svg" />
          </view>
          <view v-if="logOpen" class="fold-body">
            <text v-for="l in logs" :key="l.key" class="pp-log">{{ l.text }}</text>
          </view>
        </view>
      </view>

      <view v-if="info && showTotals" class="card pp-totals">
        <view class="pp-kv"><text>合计</text><text class="pp-kv-v serif"><text class="money-sign">¥</text>{{ yuan(info.total) }}</text></view>
        <view v-if="info.discount > 0" class="pp-kv"><text>{{ discountLabel }}</text><text class="pp-kv-v serif">−<text class="money-sign">¥</text>{{ yuan(info.discount) }}</text></view>
        <!-- 用过送酒的预设优惠：生日赠饮 · 送金汤力 1 杯 -->
        <view v-if="info.giftPromo" class="pp-kv"><text>{{ info.giftPromo.name }} · 送{{ info.giftPromo.productName }} 1 杯</text></view>
        <view v-if="info.grouponOff > 0" class="pp-kv"><text>团购优惠</text><text class="pp-kv-v serif">−<text class="money-sign">¥</text>{{ yuan(info.grouponOff) }}</text></view>
        <view class="pp-kv pp-kv-main"><text>应收</text><text class="pp-kv-v serif pp-payable"><text class="money-sign">¥</text>{{ yuan(info.payable) }}</text></view>
        <view v-if="info.paid > 0" class="pp-kv"><text>已收</text><text class="pp-kv-v serif" style="color: var(--green)"><text class="money-sign">¥</text>{{ yuan(info.paid) }}</text></view>
        <view v-if="info.refunded > 0" class="pp-kv"><text>已退</text><text class="pp-kv-v serif" style="color: var(--red)"><text class="money-sign">¥</text>{{ yuan(info.refunded) }}</text></view>
      </view>

      <!-- 手机（减法）：已经收到的列在这里（平板在右边一栏）。团购券同一次记的几张合成一行，退掉的那几张单独一行划掉 -->
      <view v-if="!wide && paidList.length" class="card pp-paid-card">
        <text class="lab pp-paid-lab">收款记录</text>
        <view v-for="x in paidList" :key="x.key" class="pp-paid-row" :class="{ tap: x.canRefund, 'is-struck': x.struck }" @click="tapPaid(x)">
          <view class="pp-paid-top">
            <view class="dot" :class="'tone-' + x.tone"></view>
            <text class="pp-paid-name">{{ x.name }}</text>
            <text class="pp-paid-who">{{ x.time }} · {{ x.p.receivedByName }}</text>
            <text v-if="x.refunded" class="pp-paid-refunded">已退 ¥{{ x.refunded }}</text>
            <text class="pp-paid-amt serif struck-amt"><text class="money-sign">¥</text>{{ x.money }}</text>
            <text v-if="x.canRefund" class="pp-paid-refund">{{ x.coupons.length ? '退券' : '退款' }}</text>
          </view>
          <text v-if="x.sub" class="pp-paid-sub">{{ x.sub }}</text>
        </view>
      </view>

      <!-- 明细：退单、赠送、退款、反结账，点开才展开。手机上"优惠记录"也在这张卡片里 -->
      <view v-if="details.length || (!wide && logs.length)" class="card pp-fold">
        <view v-if="!wide && logs.length" class="fold" :class="{ 'is-open': logOpen }">
          <view class="fold-head tap" @click="logOpen = !logOpen">
            <text class="fold-title">优惠记录</text>
            <text class="fold-count">{{ logs.length }}</text>
            <image class="fold-arrow" src="/static/icons/chevron.svg" />
          </view>
          <view v-if="logOpen" class="fold-body">
            <text v-for="l in logs" :key="l.key" class="pp-log">{{ l.text }}</text>
          </view>
        </view>
        <view v-if="details.length" class="fold" :class="{ 'is-open': foldOpen }">
          <view class="fold-head tap" @click="foldOpen = !foldOpen">
            <text class="fold-title">明细</text>
            <text class="fold-count">{{ details.length }}</text>
            <image class="fold-arrow" src="/static/icons/chevron.svg" />
          </view>
          <view v-if="foldOpen" class="fold-body">
            <view v-for="d in details" :key="d.key" class="dt-row">
              <view class="dt-info">
                <view class="pp-dt-main">
                  <text class="dt-main">{{ d.main }}</text>
                  <text v-for="t in d.tags" :key="t.text" class="tg" :class="{ 'tg-red': t.tone === 'red' }">{{ t.text }}</text>
                </view>
                <text class="dt-sub">{{ d.sub }}</text>
              </view>
              <text class="dt-amt">{{ d.money }}</text>
            </view>
          </view>
        </view>
      </view>
      <!-- 没开面板时的报错一屏只写一处：平板上写在右边一栏按钮上面，手机上写在底下那一块最上面；取不到单（那两处都没出来）才写这里 -->
      <text v-if="error && !panelOpen && !info" class="pp-err">{{ error }}</text>
    </view>

    <!-- ============ 手机（减法）：底下固定的一块，应收只在这里写一次，收款的按钮直接摆着 ============ -->
    <view v-if="!wide && dock" class="pp-dock glass">
      <!-- 没开面板时的报错、退券以后去平台撤销的提醒（有报错时不写） -->
      <text v-if="error && !panelOpen && !sheetOn" class="pp-err pp-dock-note">{{ error }}</text>
      <text v-if="undoNote && !error && !panelOpen && !wineOpen && !sheetOn" class="pp-undo pp-dock-note">{{ undoNote }}</text>
      <view class="pp-dock-top">
        <view class="pp-dock-left">
          <view class="pp-dock-lab">
            <view v-if="dock.kind === 'done'" class="dot dot-green"></view>
            <view v-else-if="dock.kind === 'pending'" class="dot dot-amber"></view>
            <text class="lab" :class="{ 'is-over': dock.over }">{{ dock.lab }}</text>
          </view>
          <text v-if="dock.kind === 'collect' && setDue > 0" class="pp-setdue">待收券 ¥{{ yuan(setDue) }}</text>
        </view>
        <view class="serif pp-dock-amt">
          <text v-if="dock.was" class="pp-dock-was">¥{{ dock.was }}</text>
          <text class="pp-dock-yen">¥</text>
          <text class="pp-dock-num" :class="dock.over ? 'is-over' : 'silver-text'">{{ dock.money }}</text>
        </view>
      </view>
      <view class="pp-dock-btns">
        <template v-if="dock.kind === 'done'">
          <view v-if="info && info.canReopen" class="btn btn-ghost tap pp-flex" :class="{ 'btn-off': busy, 'is-armed': armed === 'reopen' }" @click="reopen">
            {{ armed === 'reopen' ? '确认反结账' : '反结账' }}
          </view>
          <view v-if="onTable" class="btn btn-silver tap pp-flex" :class="{ 'btn-off': busy }" @click="clearTable">清台</view>
          <view v-else class="btn btn-silver tap pp-flex" @click="back">返回</view>
        </template>
        <!-- 等客人付：面板被收起来了，点这里拉回来 -->
        <template v-else-if="dock.kind === 'pending'">
          <view class="btn btn-silver tap pp-flex" @click="sheet = true">收款码</view>
        </template>
        <template v-else-if="dock.kind === 'over'">
          <view class="btn btn-silver tap pp-flex" :class="{ 'btn-off': busy || !overRefund }" @click="refundFirst">先退款</view>
        </template>
        <!-- 不差钱了：结清。还占着桌的旁边一个"结清并清台" -->
        <template v-else-if="dock.kind === 'settle'">
          <view v-if="onTable" class="btn btn-ghost tap pp-flex" :class="{ 'btn-off': busy }" @click="settle(true)">结清并清台</view>
          <view class="btn btn-vapor tap pp-flex" :class="{ 'btn-off': busy }" @click="settle(false)">结清</view>
        </template>
        <!-- 平时：现金、收款码收单点还差的全部（单点还差是 0、只剩套餐待收时是灰的）；只收一部分的走上面"分开收" -->
        <template v-else>
          <view class="btn btn-ghost tap pp-method" :class="{ 'btn-off': busy || !normalOpen }" @click="collectAll(CASH)">现金</view>
          <view class="btn btn-ghost tap pp-method" :class="{ 'btn-off': busy }" @click="openGroupon">团购券</view>
          <view class="btn btn-vapor tap pp-flex" :class="{ 'btn-off': busy || !normalOpen }" @click="collectAll(WECHAT)">收款码</view>
        </template>
      </view>
    </view>
    <view v-if="!wide" class="mask" :class="{ 'is-open': sheetOn }" @click="sheet = false"></view>

    <!-- ============ 收钱：平板在右边一整栏。手机上这一块只有两个样子：收款码（等客人付）、刚结清的"已结清" ============ -->
    <view v-if="info" class="pp-collect card" :class="wide ? 'pp-side' : ['sheet', { 'is-open': sheetOn }]">
      <view v-if="!wide" class="sheet-bar"></view>

      <!-- 已结清 -->
      <template v-if="done">
        <view class="pp-done">
          <view class="pp-done-mark"><view class="pp-done-tick"></view></view>
          <text class="pp-done-title serif">已结清</text>
          <view class="serif pp-big"><text class="pp-big-yen">¥</text><text class="silver-text pp-big-num">{{ yuan(info.paid) }}</text></view>
        </view>
      </template>

      <!-- 出了收款码，等客人付（手机上那一笔刚没了、面板正往下收时还照它画，见 qrShown） -->
      <template v-else-if="qrShown">
        <view class="seg">
          <view class="seg-item tap" :class="{ 'is-on': qrMethod === WECHAT }" @click="pickQr(WECHAT)"><view class="dot tone-green"></view><text>微信</text></view>
          <view class="seg-item tap" :class="{ 'is-on': qrMethod === ALIPAY }" @click="pickQr(ALIPAY)"><view class="dot tone-blue"></view><text>支付宝</text></view>
        </view>
        <text class="lab pp-center pp-qr-lab">{{ info.tableNo }} · 本次收</text>
        <view class="serif pp-big pp-center-row"><text class="pp-big-yen">¥</text><text class="silver-text pp-big-num">{{ yuan(qrShown.amount) }}</text></view>
        <view class="pp-qr"><image class="pp-qr-img" src="/static/fake-qr.svg" /></view>
        <!-- 手机上这行字不写了（减法）：码就在眼前 -->
        <text v-if="wide" class="pp-scan">请顾客扫码支付</text>
        <!-- 这一笔正好收齐、还占着桌：旁边一个"结清并清台"，点开了，到账时顺手清台（只管这一笔） -->
        <view class="pp-wait-row">
          <view class="pp-waiting"><view class="dot dot-amber"></view><text>等待支付</text></view>
          <view v-if="canPendingClear" class="chip tap" :class="{ 'is-on': pendingClears, 'btn-off': busy }" @click="togglePendingClear">结清并清台</view>
        </view>
      </template>

      <!-- 多收了（反结账改少了，单点部分）：先退款。从这里往下三样只有平板有：手机上在页面和底下那一块 -->
      <template v-else-if="wide && overpaid">
        <text class="lab">{{ info.tableNo }} · 多收</text>
        <view class="serif pp-big"><text class="pp-big-yen">¥</text><text class="pp-big-num pp-over">{{ yuan(-normalDue) }}</text></view>
      </template>

      <!-- 还没收齐：填本次收多少（只收单点部分），选怎么收；套餐还没收券的下面一行"待收券" -->
      <template v-else-if="wide">
        <text class="lab">{{ info.tableNo }} · 还差</text>
        <view class="serif pp-big"><text class="pp-big-yen">¥</text><text class="silver-text pp-big-num">{{ yuan(info.remaining) }}</text></view>
        <text v-if="setDue > 0" class="pp-setdue">待收券 ¥{{ yuan(setDue) }}</text>
        <view v-if="normalOpen" class="pp-amount">
          <text class="lab">本次收</text>
          <view class="pp-amount-box">
            <text class="pp-amount-yen serif">¥</text>
            <input v-model="amountText" class="pp-amount-input serif" type="digit" />
          </view>
        </view>
      </template>

      <!-- 已经收到的。团购券同一次记的几张合成一行，退掉的那几张单独一行划掉 -->
      <scroll-view v-if="wide && paidList.length" scroll-y class="pp-paid">
        <text class="lab">已收</text>
        <view v-for="x in paidList" :key="x.key" class="pp-paid-row" :class="{ tap: x.canRefund, 'is-struck': x.struck }" @click="tapPaid(x)">
          <view class="pp-paid-top">
            <view class="dot" :class="'tone-' + x.tone"></view>
            <text class="pp-paid-name">{{ x.name }}</text>
            <text class="pp-paid-who">{{ x.time }} · {{ x.p.receivedByName }}</text>
            <text v-if="x.refunded" class="pp-paid-refunded">已退 ¥{{ x.refunded }}</text>
            <text class="pp-paid-amt serif struck-amt"><text class="money-sign">¥</text>{{ x.money }}</text>
            <text v-if="x.canRefund" class="pp-paid-refund">{{ x.coupons.length ? '退券' : '退款' }}</text>
          </view>
          <text v-if="x.sub" class="pp-paid-sub">{{ x.sub }}</text>
        </view>
      </scroll-view>

      <text v-if="error && !panelOpen && (wide || sheetOn)" class="pp-err" style="margin: 12px 0 0">{{ error }}</text>
      <!-- 退券退成了：去美团经营宝、抖音来客撤销。跟报错同一个位置，有报错时不写；开着面板（含存酒）时不写（一屏只写一处）。手机上写在底下那一块 -->
      <text v-if="wide && undoNote && !error && !panelOpen && !wineOpen" class="pp-undo">{{ undoNote }}</text>

      <view class="pp-actions">
        <template v-if="done">
          <view v-if="info.canReopen" class="btn btn-ghost tap pp-flex" :class="{ 'btn-off': busy, 'is-armed': armed === 'reopen' }" @click="reopen">
            {{ armed === 'reopen' ? '确认反结账' : '反结账' }}
          </view>
          <view v-if="onTable" class="btn btn-silver tap pp-flex" :class="{ 'btn-off': busy }" @click="clearTable">清台</view>
          <view v-else class="btn btn-silver tap pp-flex" @click="back">返回</view>
        </template>
        <template v-else-if="qrShown">
          <view class="btn btn-ghost tap pp-cancel" :class="{ 'btn-off': busy }" @click="cancelPending">取消</view>
          <!-- 只有本机开发有这个按钮：收款是假的，用它代替客人真的扫码付钱 -->
          <view v-if="info.fakePay" class="btn btn-silver tap pp-flex" :class="{ 'btn-off': busy }" @click="fakeConfirm">模拟顾客已付</view>
        </template>
        <template v-else-if="wide && overpaid">
          <view class="btn btn-silver tap pp-flex" :class="{ 'btn-off': busy || !overRefund }" @click="refundFirst">先退款</view>
        </template>
        <!-- 不差钱了：结清。还占着桌的旁边一个"结清并清台" -->
        <template v-else-if="wide && info.remaining === 0">
          <view v-if="onTable" class="btn btn-ghost tap pp-flex" :class="{ 'btn-off': busy }" @click="settle(true)">结清并清台</view>
          <view class="btn btn-vapor tap pp-flex" :class="{ 'btn-off': busy }" @click="settle(false)">结清</view>
        </template>
        <!-- 现金、收款码只收单点部分：单点还差是 0（只剩套餐待收）时是灰的 -->
        <template v-else-if="wide">
          <view class="btn btn-ghost tap pp-method" :class="{ 'btn-off': busy || !normalOpen }" @click="collectTyped(CASH)">现金</view>
          <view class="btn btn-ghost tap pp-method" :class="{ 'btn-off': busy }" @click="openGroupon">团购券</view>
          <view class="btn btn-vapor tap pp-flex" :class="{ 'btn-off': busy || !normalOpen }" @click="collectTyped(WECHAT)">收款码</view>
        </template>
      </view>
    </view>

    <!-- ============ 手机（减法）：分开收。只收一部分时填"本次收"，再点现金或收款码 ============ -->
    <view v-if="!wide" class="mask" :class="{ 'is-open': splitOpen }" style="z-index: 30" @click="splitOpen = false"></view>
    <view v-if="!wide && info" class="sheet card pp-split" :class="{ 'is-open': splitOpen }" style="z-index: 31">
      <view class="sheet-bar"></view>
      <text class="pp-rf-title serif">分开收</text>
      <text class="pp-rf-sub">{{ info.tableNo }} · 还差 ¥{{ yuan(info.remaining) }}{{ setDue > 0 ? ' · 待收券 ¥' + yuan(setDue) : '' }}</text>
      <view class="pp-amount">
        <text class="lab">本次收</text>
        <view class="pp-amount-box">
          <text class="pp-amount-yen serif">¥</text>
          <input v-model="amountText" class="pp-amount-input serif" type="digit" />
        </view>
      </view>
      <text v-if="error && splitOpen" class="pp-err" style="margin: 12px 0 0">{{ error }}</text>
      <view class="pp-actions">
        <view class="btn btn-ghost tap pp-flex" :class="{ 'btn-off': busy }" @click="collectTyped(CASH)">现金</view>
        <view class="btn btn-vapor tap pp-flex" :class="{ 'btn-off': busy }" @click="collectTyped(WECHAT)">收款码</view>
      </view>
    </view>

    <!-- ============ 现金：先确认金额再记 ============ -->
    <view class="mask" :class="{ 'is-open': cfOpen }" style="z-index: 30" @click="closeCf"></view>
    <view class="sheet card" :class="{ 'is-open': cfOpen, 'is-center': wide }" style="z-index: 31">
      <view v-if="!wide" class="sheet-bar"></view>
      <text class="cf-title">现金收款</text>
      <view class="cf-big"><text class="cf-big-yen">¥</text><text class="silver-text cf-big-num">{{ yuan(cfAmount) }}</text></view>
      <!-- 手机上收的是全部时只写桌号，不再写一遍"还差 ¥68"（减法）；只收一部分的、平板照原来 -->
      <text v-if="info" class="cf-sub">{{ info.tableNo }}{{ wide || cfAmount !== info.remaining ? ' · 还差 ¥' + yuan(info.remaining) : '' }}</text>
      <text v-if="error && cfOpen" class="cf-err">{{ error }}</text>
      <view class="cf-actions">
        <view v-if="cfExact" class="btn btn-ghost tap" :class="{ 'btn-off': busy }" @click="confirmPay(true)">结清并清台</view>
        <view class="btn btn-vapor tap" :class="{ 'btn-off': busy }" @click="confirmPay(false)">确认收款</view>
      </view>
    </view>

    <!-- ============ 团购券：选平台、点套餐或代金券（没建的点手填）、确认 ============ -->
    <GrouponSheet
      :show="gsOpen"
      :wide="wide"
      :info="info"
      :groupons="groupons"
      :busy="busy"
      :error="gsOpen ? error : ''"
      :on-table="onTable"
      :draft="gpDraft"
      @close="closeGs"
      @submit="submitGroupon"
    />

    <!-- ============ 退款、退券：岗位能退款的人才点得开 ============ -->
    <view class="mask" :class="{ 'is-open': refundOpen }" style="z-index: 30" @click="refundOpen = false"></view>
    <view class="sheet card" :class="{ 'is-open': refundOpen, 'is-center': wide }" style="z-index: 31">
      <view v-if="!wide" class="sheet-bar"></view>
      <template v-if="refunding">
        <!-- 标题到原因在中间滑；红字、按钮固定在底下（小屏、酒多、报错时按钮不被挤出屏幕） -->
        <scroll-view scroll-y class="pp-rf-scroll" :scroll-top="rfTop">
          <!-- 退券：只能整张退。同一次记的有几张还有效的，一张一行点选一张 -->
          <template v-if="refundCoupon">
            <text class="pp-rf-title serif">退券</text>
            <!-- 上一次退券结果不明、那一张已经不在了：先不选，写一句，让店员自己点一张（只剩一张也列出来点） -->
            <text v-if="couponNote" class="pp-rf-sub">{{ couponNote }}</text>
            <view v-if="refundCoupons.length > 1 || !couponPicked" class="pp-rf-list">
              <view v-for="(c, k) in refundCoupons" :key="c.id" class="pp-rf-coupon tap" :class="{ 'is-on': couponPicked && refunding.id === c.id }" @click="pickCoupon(c)">
                <view class="pp-rf-radio"></view>
                <text class="pp-rf-coupon-text">{{ couponChoice(c, k) }}</text>
              </view>
            </view>
            <text class="pp-rf-sub">{{ couponWhere }}</text>
            <text v-if="couponPicked" class="pp-rf-amt serif"><text class="money-sign">¥</text>{{ yuan(refunding.amount) }}</text>
          </template>
          <template v-else>
            <text class="pp-rf-title serif">退款</text>
            <text class="pp-rf-sub">{{ METHOD_NAMES[refunding.method] }} · 收了 ¥{{ yuan(refunding.amount) }}{{ refundPay && refundPay.refundedAmount ? ' · 已退 ¥' + yuan(refundPay.refundedAmount) : '' }} · 原路退回</text>
            <!-- 已结清的单：先选按杯退（只扣点这几杯的人的业绩和提成）还是按比例（摊给全桌的单点酒） -->
            <view v-if="shareNeeded" class="pp-cups">
              <view class="pp-cups-head">
                <text class="lab">按杯退</text>
                <view class="chip tap pp-ratio" :class="{ 'is-on': prorate }" @click="toggleProrate">按比例</view>
              </view>
              <scroll-view scroll-y class="pp-cups-list">
                <view v-for="s in cupItems" :key="s.itemId" class="pp-cup">
                  <view class="pp-cup-info">
                    <text class="pp-cup-name">{{ s.productName }}<text v-if="s.specText" class="pp-cup-spec">{{ ' ' + s.specText }}</text></text>
                    <text class="pp-cup-sub">{{ cupSub(s) }}</text>
                  </view>
                  <view class="stepper stepper-sm">
                    <view class="st-btn tap" :class="{ 'btn-off': !cups[s.itemId] }" @click="stepCup(s, -1)"><image class="st-icon" src="/static/icons/minus.svg" /></view>
                    <text class="st-num serif">{{ cups[s.itemId] || 0 }}</text>
                    <view class="st-btn st-plus tap" :class="{ 'btn-off': (cups[s.itemId] || 0) >= s.refundableQty }" @click="stepCup(s, 1)"><image class="st-icon" src="/static/icons/plus-dark.svg" /></view>
                  </view>
                </view>
              </scroll-view>
              <!-- 这一笔不够退勾的这几杯（客人各付各的）：剩下的在别的收款里接着按杯退 -->
              <text v-if="cupShort > 0" class="pp-cups-note">还差 {{ money(cupShort) }} · 其他收款接着退</text>
            </view>
            <view class="pp-amount" style="margin-top: 18px">
              <text class="lab">退多少</text>
              <view class="pp-amount-box">
                <text class="pp-amount-yen serif">¥</text>
                <input v-model="refundText" class="pp-amount-input serif" type="digit" placeholder="0" placeholder-style="color: #525668" />
              </view>
            </view>
          </template>
          <text class="lab" style="display: block; margin-top: 18px">原因</text>
          <view class="pp-rf-reasons">
            <view v-for="r in REFUND_REASONS" :key="r" class="chip tap" :class="{ 'is-on': refundReason === r }" @click="refundReason = r">{{ r }}</view>
          </view>
        </scroll-view>
        <!-- 去平台撤销的提醒不在这里：退成了才出，写在收款那一块（undoNote）。被拦下了不提醒：券没退成，先去平台撤了，两边的账就对不上。
             例外：上一次结果不明、其实已经退了、还没提醒过的，接在上面"刚才那张已经退了"后面（见 openCouponRefund） -->
        <text v-if="error && refundOpen" class="pp-err pp-rf-err">{{ error }}</text>
        <view class="btn btn-silver tap pp-rf-go" :class="{ 'btn-off': !refundReady }" @click="doRefund">{{ refundCoupon ? '确认退券' : '确认退款' }}</view>
      </template>
    </view>

    <!-- ============ 反结账时点了一样酒：退单或赠送（套餐只能退单） ============ -->
    <ItemAdjust
      :show="adjusting"
      :wide="wide"
      :item="adjustCur"
      :busy="busy"
      :error="adjusting ? error : ''"
      :can-void="me.perms.canVoid"
      :can-gift="me.perms.canGift"
      :gift-left="giftLeft"
      :gift-note="giftNote"
      :made="!!adjustFound && adjustFound.batch.made"
      :backfill="!!adjustFound && adjustFound.batch.backfill"
      @close="adjusting = false"
      @submit="submitAdjust"
    />

    <!-- ============ 在这张单上存酒（整改 E） ============ -->
    <WineStore :show="wineOpen" :wide="wide" :order-id="orderId" :table-no="info ? info.tableNo : ''" @close="wineOpen = false" @done="wineOpen = false" />
  </view>
</template>

<style>
/* ---------- 手机竖屏 ---------- */
/* 底下留出固定那一块（pp-dock）的高度：它平时两行（金额、按钮），有报错或提醒时再多一两行 */
.pp-main {
  padding: 0 16px calc(210px + env(safe-area-inset-bottom));
}
.pp-head {
  padding-top: 14px;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}
.pp-back {
  width: 40px;
  height: 40px;
  flex: none;
  border-radius: 20px;
  background: rgba(255, 255, 255, 0.07);
  border: 0.5px solid var(--hair);
  display: flex;
  align-items: center;
  justify-content: center;
}
.pp-back-icon {
  width: 20px;
  height: 20px;
}
.pp-title {
  font-size: 30px;
  line-height: 38px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: #fff;
}
.pp-sub {
  font-size: 13px;
  color: var(--mute);
}
.pp-bill {
  margin-top: 16px;
  padding: 4px 18px;
}
/* 开通了存酒：账单顶上一行，左边"账单"，右边小字"存酒" */
.pp-bill-head {
  height: 44px;
  display: flex;
  align-items: center;
  border-bottom: 0.5px solid var(--hair);
}
.pp-bill-wine {
  margin-left: auto;
  padding: 8px 0 8px 16px;
  font-size: 14px;
  color: var(--txt2);
}
.pp-line {
  min-height: 60px;
  display: flex;
  align-items: center;
  gap: 12px;
  border-bottom: 0.5px solid var(--hair);
}
.pp-line:last-child {
  border-bottom: 0;
}
/* 反结账时账单最后一行：补单 */
.pp-backfill {
  min-height: 52px;
  justify-content: center;
  font-size: 15px;
  color: var(--txt2);
}
.pp-pic {
  width: 40px;
  height: 40px;
  flex: none;
  border-radius: 9px;
  background: #111;
}
.pp-pic-blank {
  background: rgba(255, 255, 255, 0.06);
  border: 0.5px solid var(--hair);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 15px;
  color: var(--txt2);
}
.pp-line-info {
  flex: 1;
  min-width: 0;
  padding: 8px 0;
}
.pp-line-name {
  display: block;
  font-size: 16px;
  font-weight: 600;
  color: #fff;
}
/* 规格、套餐的内容摘要：手机上放不下折行时，只在空格处折（"金汤力 · 莫吉托 ·"换行"盐烤坚果"），不把一个酒名拆成两行；
   太长、中间没有空格的才随便折 */
.pp-line-spec {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  color: var(--mute);
  word-break: keep-all;
  overflow-wrap: anywhere;
}
/* 被预设优惠让了钱的那一行：只写优惠名"招牌 8 折"（限定了酒款或分类的优惠才写） */
.pp-line-promo {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  color: var(--txt2);
}
/* 团购套餐那一行：名字后面一个平台的小标签 */
.pp-set-head {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.pp-set-head .pp-line-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.pp-line-unit {
  display: none;
  width: 64px;
  text-align: right;
  font-size: 14px;
  color: var(--mute);
}
.pp-line-qty {
  width: 40px;
  text-align: right;
  font-size: 14px;
  color: var(--txt2);
}
.pp-line-amt {
  width: 72px;
  text-align: right;
  font-size: 17px;
  font-weight: 500;
}
.pp-discount {
  margin-top: 12px;
  padding: 6px 18px;
}
/* 收过钱、有扫码在等、已结清：优惠那几排变淡（优惠记录照样能看） */
.pp-discount.is-locked .pp-discount-row {
  opacity: 0.5;
}
/* 单上只有团购套餐：折扣、减免两排是灰的 */
.pp-discount-row.is-dim,
.pp-discount.is-locked .pp-discount-row.is-dim {
  opacity: 0.35;
}
/* 标签那一栏："折扣"下面一行小字写给的人（别人给的才写） */
.pp-lab {
  flex: none;
  display: flex;
  flex-direction: column;
}
.pp-by {
  margin-top: 2px;
  font-size: 11px;
  line-height: 15px;
  color: var(--mute);
}
/* 预设优惠：两行的小胶囊，下面那行太长的截掉 */
.pp-promo .chip-sub {
  max-width: 220px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
/* 那一排下面的一行小字：原因（灰）、报错和"确认换"时后端的那句话（红）。占满一行，手机上靠右、平板上靠左，跟胶囊对齐 */
.pp-note {
  width: 100%;
  font-size: 12px;
  line-height: 17px;
  text-align: right;
  color: var(--mute);
}
.pp-note.is-red {
  color: var(--red);
}
/* 用着预设优惠时的减免框：不能填，点一下变"确认换" */
.pp-reduce-ph {
  flex: 1;
  font-size: 15px;
  line-height: 34px;
  color: #8e93a4;
}
.pp-reduce-swap {
  width: 96px;
  justify-content: center;
}
/* 优惠记录 */
.pp-logs {
  border-top: 0.5px solid var(--hair);
}
.pp-log {
  display: block;
  padding: 5px 0;
  font-size: 13px;
  line-height: 18px;
  color: var(--txt2);
}
.pp-discount-row {
  min-height: 56px;
  display: flex;
  align-items: center;
  gap: 14px;
}
.pp-discount-row + .pp-discount-row {
  border-top: 0.5px solid var(--hair);
}
.pp-chips {
  flex: 1;
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
  padding: 8px 0;
}
.pp-custom {
  gap: 4px;
}
.pp-custom-input {
  width: 40px;
  height: 34px;
  text-align: center;
  font-size: 15px;
  font-weight: 600;
  color: #060609;
}
.pp-reduce {
  height: 36px;
  width: 96px;
  padding: 0 12px;
  border-radius: 18px;
  border: 0.5px solid rgba(255, 255, 255, 0.16);
  background: rgba(255, 255, 255, 0.04);
  display: flex;
  align-items: center;
  gap: 6px;
}
.pp-reduce-yen {
  font-size: 13px;
  color: var(--mute);
}
.pp-reduce-input {
  flex: 1;
  min-width: 0;
  height: 34px;
  font-size: 15px;
  color: var(--txt);
}
.pp-totals {
  margin-top: 12px;
  padding: 6px 18px;
}
.pp-kv {
  height: 40px;
  display: flex;
  align-items: center;
  font-size: 15px;
  color: var(--txt2);
}
.pp-kv-v {
  margin-left: auto;
  font-size: 16px;
  color: var(--txt);
}
.pp-kv-main {
  height: 56px;
  border-top: 0.5px solid var(--hair);
  font-weight: 600;
  color: #fff;
}
.pp-payable {
  font-size: 24px;
  font-weight: 600;
}
/* 明细 */
.pp-fold {
  margin-top: 12px;
  padding: 0 18px;
}
.pp-dt-main {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 8px;
}
.pp-dt-main .dt-main {
  min-width: 0;
}
.pp-err {
  display: block;
  margin: 12px 4px 0;
  font-size: 13px;
  color: var(--red);
}

/* ---------- 手机上减法以后的几样（2026-12-08） ---------- */
/* 账单下面的一张卡片：优惠、分开收、存酒各一行，右边一个小箭头 */
.pp-opts {
  margin-top: 12px;
  padding: 0 18px;
}
.pp-row {
  min-height: 54px;
  display: flex;
  align-items: center;
  gap: 10px;
}
.pp-row + .pp-row {
  border-top: 0.5px solid var(--hair);
}
.pp-row-name {
  flex: none;
  margin-right: auto;
  font-size: 16px;
  color: var(--txt);
}
/* 右边写现在用着什么：太长的截掉（"熟客 9 折 · 抹零"），让了多少那一截不截 */
.pp-row-val {
  display: block;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 15px;
  color: var(--mute);
}
.pp-row-val.is-on {
  color: var(--txt);
}
.pp-row-off {
  flex: none;
  font-size: 15px;
  color: var(--txt2);
}
.pp-row-arrow {
  width: 14px;
  height: 14px;
  flex: none;
}
/* "优惠"面板：还是那三排，换成从底部滑出。内容多了（预设优惠很多条）在面板里滑 */
.pp-discount.sheet {
  display: block;
  margin-top: 0;
  padding: 10px 22px calc(22px + env(safe-area-inset-bottom));
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
}
.pp-discount.sheet .sheet-bar {
  margin-left: auto;
  margin-right: auto;
}
.pp-discount.sheet .pp-rf-title {
  margin-bottom: 6px;
}
/* 面板里预设优惠那一排：标题已经写了"优惠"，这一排不再写标签，胶囊从左边排起 */
.pp-discount.sheet .pp-promo-row .pp-chips {
  justify-content: flex-start;
}
.pp-discount.sheet .pp-promo-row .pp-note {
  text-align: left;
}
/* 收款记录：每一笔一行，能退的右边有"退款""退券" */
.pp-paid-card {
  margin-top: 12px;
  padding: 14px 18px 6px;
}
.pp-paid-lab {
  display: block;
}
/* 底下固定的一块：上面一行左边"应收"、右边金额，下面一排按钮 */
.pp-dock {
  position: fixed;
  left: 12px;
  right: 12px;
  bottom: calc(12px + env(safe-area-inset-bottom));
  border-radius: 32px;
  padding: 12px;
  z-index: 5;
}
.pp-dock .pp-dock-note {
  margin: 2px 10px 6px;
}
.pp-dock-top {
  min-height: 50px;
  padding: 0 10px;
  display: flex;
  align-items: center;
}
.pp-dock-left {
  flex: none;
}
.pp-dock-lab {
  display: flex;
  align-items: center;
  gap: 7px;
}
.pp-dock-amt {
  margin-left: auto;
  display: flex;
  align-items: flex-end;
  font-weight: 600;
}
.pp-dock-yen {
  font-size: 17px;
  line-height: 36px;
  margin-right: 4px;
  color: var(--txt2);
}
.pp-dock-num {
  font-size: 38px;
  line-height: 44px;
}
/* 打了折：前面划掉的是合计 */
.pp-dock-was {
  margin-right: 12px;
  font-size: 15px;
  line-height: 34px;
  font-weight: 400;
  color: var(--mute);
  text-decoration: line-through;
}
/* 多收：红色 */
.pp-dock .lab.is-over,
.pp-dock-num.is-over {
  color: var(--red);
}
.pp-dock-btns {
  margin-top: 8px;
  display: flex;
  gap: 8px;
}
.pp-dock-btns .pp-method {
  width: 84px;
}
/* "分开收"面板 */
.pp-split .pp-rf-sub {
  margin-top: 4px;
}

/* 收钱的面板 */
.pp-collect {
  display: flex;
  flex-direction: column;
}
.pp-big {
  margin-top: 4px;
  display: flex;
  align-items: flex-end;
  font-weight: 600;
}
.pp-big-yen {
  font-size: 20px;
  line-height: 44px;
  margin-right: 5px;
  color: var(--txt2);
}
.pp-big-num {
  font-size: 56px;
  line-height: 64px;
}
.pp-big-num.pp-over {
  color: var(--red);
}
/* 还差下面：待收券 ¥99（套餐还没收券的钱，只能记它自己的套餐券） */
.pp-setdue {
  display: block;
  margin-top: 2px;
  font-size: 13px;
  line-height: 18px;
  color: var(--violet);
}
.pp-center {
  display: block;
  text-align: center;
}
.pp-center-row {
  display: flex;
  justify-content: center;
}
.pp-qr-lab {
  margin-top: 16px;
}
.pp-amount {
  margin-top: 18px;
}
.pp-amount-box {
  margin-top: 8px;
  height: 60px;
  padding: 0 18px;
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.3);
  display: flex;
  align-items: center;
}
.pp-amount-yen {
  font-size: 16px;
  margin-right: 6px;
  color: var(--txt2);
}
.pp-amount-input {
  flex: 1;
  min-width: 0;
  height: 56px;
  font-size: 28px;
  font-weight: 600;
  color: #fff;
}
.pp-qr {
  margin: 14px auto 0;
  width: 216px;
  height: 216px;
  flex: none;
  border-radius: 22px;
  background: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 16px 40px rgba(0, 0, 0, 0.5);
}
.pp-qr-img {
  width: 184px;
  height: 184px;
}
.pp-scan {
  display: block;
  margin-top: 14px;
  text-align: center;
  font-size: 17px;
  line-height: 24px;
  font-weight: 600;
  color: #fff;
}
.pp-waiting {
  height: 36px;
  padding: 0 18px;
  border-radius: 18px;
  background: rgba(207, 214, 230, 0.12);
  border: 0.5px solid rgba(207, 214, 230, 0.4);
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--amber);
}
/* 等客人付的那一屏："等待支付"和"结清并清台"排一行（不多占高度，小手机上按钮不会被挤出屏幕） */
.pp-wait-row {
  margin-top: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
}
.pp-paid {
  flex: 1;
  min-height: 0;
  max-height: 200px;
  margin-top: 18px;
  padding-top: 14px;
  border-top: 0.5px solid var(--hair);
}
.pp-paid-top {
  height: 44px;
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 15px;
}
/* 团购券下面一行小字：美团 · 双人特调 ×2 · …567812（跟上面的名字对齐，让开圆点） */
.pp-paid-sub {
  display: block;
  margin-top: -6px;
  padding: 0 0 8px 17px;
  font-size: 12px;
  line-height: 17px;
  color: var(--mute);
}
.pp-paid-name {
  color: #fff;
}
.pp-paid-who {
  font-size: 12px;
  color: var(--mute);
}
.pp-paid-amt {
  margin-left: auto;
  font-size: 16px;
  font-weight: 500;
}
.pp-done {
  padding: 26px 0 6px;
  display: flex;
  flex-direction: column;
  align-items: center;
}
.pp-done-mark {
  width: 64px;
  height: 64px;
  border-radius: 32px;
  background: rgba(207, 214, 230, 0.16);
  border: 0.5px solid rgba(207, 214, 230, 0.5);
  display: flex;
  align-items: center;
  justify-content: center;
}
.pp-done-tick {
  width: 22px;
  height: 12px;
  margin-top: -5px;
  border-left: 3px solid var(--green);
  border-bottom: 3px solid var(--green);
  transform: rotate(-45deg);
}
.pp-done-title {
  margin-top: 14px;
  font-size: 22px;
  font-weight: 600;
  color: #fff;
}
.pp-actions {
  margin-top: auto;
  padding-top: 18px;
  display: flex;
  gap: 10px;
}
.pp-method {
  width: 92px;
  flex: none;
}
.pp-cancel {
  width: 110px;
  flex: none;
}
.pp-flex {
  flex: 1;
}
/* 点了第一下的"确认反结账"：红字 */
.pp-actions .btn.is-armed,
.pp-dock-btns .btn.is-armed {
  border-color: rgba(196, 37, 61, 0.6);
  color: var(--red);
}

/* ---------- 平板横屏 ---------- */
.wide .pp-main {
  margin: 0 432px 0 16px;
  padding: 0 0 24px;
}
.wide .pp-head {
  padding: 16px 0 0;
  height: 80px;
}
.wide .pp-bill {
  margin-top: 6px;
  padding: 4px 22px;
}
.wide .pp-line-unit {
  display: block;
}
.wide .pp-discount,
.wide .pp-totals,
.wide .pp-fold {
  padding-left: 22px;
  padding-right: 22px;
}
.wide .pp-chips {
  justify-content: flex-start;
}
.wide .pp-note {
  text-align: left;
}
.pp-side {
  position: fixed;
  right: 16px;
  top: 16px;
  bottom: 16px;
  width: 400px;
  border-radius: 24px;
  padding: 26px 24px 24px;
}
/* 平板右边一整栏高：已收的列表（团购券一行占两行高）把空出来的地方都用上 */
.pp-side .pp-paid {
  max-height: none;
}
/* 赠送的小标签 */
.pp-gift {
  height: 18px;
  padding: 0 7px;
  border-radius: 9px;
  background: rgba(255, 255, 255, 0.16);
  display: inline-flex;
  align-items: center;
  flex: none;
  font-size: 11px;
  color: #fff;
}
/* 已收的每一笔：退过多少、能不能再退 */
.pp-paid-refunded {
  font-size: 12px;
  color: var(--red);
}
.pp-paid-refund {
  margin-left: 4px;
  height: 26px;
  padding: 0 11px;
  border-radius: 13px;
  border: 0.5px solid rgba(255, 255, 255, 0.24);
  display: inline-flex;
  align-items: center;
  flex: none;
  font-size: 12px;
  color: var(--txt2);
}
/*
 * 退款的面板：标题到原因放在 pp-rf-scroll 里滑，下面的红字、"确认退款"固定（flex: none，不会被压扁、挤出屏幕）。
 * 它最高 = 面板最高（手机 88vh、平板 84vh）减去底下那几样最多占的（红字最多三行、按钮、面板上下留白、手机顶上的小横条、
 * 底部安全区），小屏、酒多、又报了错，也是中间滑、按钮照样在屏幕里。照新增存酒面板（WineStore 的 wst-scroll）的写法
 */
.pp-rf-scroll {
  flex: 1;
  min-height: 0;
  max-height: calc(88vh - 200px - env(safe-area-inset-bottom));
}
.sheet.is-center .pp-rf-scroll {
  max-height: calc(84vh - 200px);
}
.pp-rf-err {
  flex: none;
  margin: 14px 0 0;
}
.pp-rf-go {
  flex: none;
  margin-top: 22px;
}
/* 放进滑动的那一块以后不是面板的直接子项了：text 要自己占一行 */
.pp-rf-title {
  display: block;
  font-size: 26px;
  line-height: 34px;
  font-weight: 600;
  color: #fff;
}
.pp-rf-sub {
  display: block;
  margin-top: 4px;
  font-size: 13px;
  color: var(--mute);
}
.pp-rf-reasons {
  margin-top: 10px;
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}
/* 结清后的退款：按杯退（每样单点的酒一行，带加减号），右上角"按比例" */
.pp-cups {
  margin-top: 16px;
}
.pp-cups-head {
  display: flex;
  align-items: center;
}
.pp-ratio {
  margin-left: auto;
  height: 32px;
  padding: 0 14px;
  font-size: 14px;
}
/* 手机上露出三行半，多了在里面滑（小手机上面板不顶出屏幕；露出半行，一看就知道下面还有）。平板上面板在屏幕中间、地方大，露出五行半 */
.pp-cups-list {
  max-height: 182px;
  margin-top: 6px;
}
.wide .pp-cups-list {
  max-height: 286px;
}
.pp-cup {
  min-height: 52px;
  display: flex;
  align-items: center;
  gap: 12px;
}
.pp-cup + .pp-cup {
  border-top: 0.5px solid var(--hair);
}
.pp-cup-info {
  flex: 1;
  min-width: 0;
}
.pp-cup-name {
  display: block;
  font-size: 15px;
  line-height: 21px;
  color: #fff;
}
.pp-cup-spec {
  font-size: 12px;
  color: var(--mute);
}
.pp-cup-sub {
  display: block;
  margin-top: 1px;
  font-size: 12px;
  line-height: 16px;
  color: var(--mute);
}
.pp-cups-note {
  display: block;
  margin-top: 8px;
  font-size: 13px;
  line-height: 18px;
  color: var(--txt2);
}
/* 退券：同一次记的几张，一张一行点选一张 */
.pp-rf-list {
  margin-top: 10px;
}
.pp-rf-coupon {
  min-height: 46px;
  display: flex;
  align-items: center;
  gap: 12px;
}
.pp-rf-coupon + .pp-rf-coupon {
  border-top: 0.5px solid var(--hair);
}
.pp-rf-radio {
  width: 20px;
  height: 20px;
  flex: none;
  border-radius: 10px;
  border: 1.5px solid rgba(255, 255, 255, 0.3);
  display: flex;
  align-items: center;
  justify-content: center;
}
.pp-rf-coupon.is-on .pp-rf-radio {
  border-color: #f3f4f8;
}
.pp-rf-coupon.is-on .pp-rf-radio::after {
  content: '';
  width: 10px;
  height: 10px;
  border-radius: 5px;
  background: #f3f4f8;
}
.pp-rf-coupon-text {
  font-size: 15px;
  color: var(--txt2);
}
.pp-rf-coupon.is-on .pp-rf-coupon-text {
  color: #fff;
}
/* 退券的金额：整张退，不能改 */
.pp-rf-amt {
  display: block;
  margin-top: 14px;
  font-size: 30px;
  line-height: 38px;
  font-weight: 600;
  color: #fff;
}
/* 退券退成了：去美团经营宝撤销验券（不上颜色：点缀色不用在文字上，红色留给报错）。收款那一块按钮上面，跟报错同一个位置 */
.pp-undo {
  display: block;
  flex: none;
  margin-top: 12px;
  font-size: 13px;
  line-height: 18px;
  color: var(--txt2);
}
/* 这个人的岗位打不了的折扣 */
.pp-chips .chip.is-off {
  opacity: 0.3;
}
</style>
