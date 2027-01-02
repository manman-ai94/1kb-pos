package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarGrouponDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderAdjustDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDiscountLogDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderSettleDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMethodLogDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarCreditTabMapper;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPositionDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarRefundDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarRefundItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarTableDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarGrouponMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderBatchMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPaymentMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPayMethodLogMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarRefundItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarRefundMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarTableMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarVoidRequestMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 结账：整单优惠、分几次收款、收齐结清、退款，还有团购券（整改 C）。
 *
 * 钱是这么算的（全部用"分"的整数算，不出现小数；算法在 BarGrouponMath，预设优惠那一项在这里的 payable 里加上）：
 *   合计         = 这张单上每一样的金额之和（团购套餐那一行也在里面；套餐里的杯金额是 0）
 *   套餐部分 G   = 单上没退的团购套餐行金额之和（订单的 grouponAmount）。不参加打折、减免、抹零、预设优惠
 *   单点部分 N   = 合计 − G
 *   打折后       = N × 手动折扣 ÷ 100，四舍五入到分
 *   减完         = 打折后 − 手动减免 − 预设优惠让的（订单的 promoOff），最少到 0
 *   单点应收 Nw  = 抹零时把减完的"角、分"抹掉，否则就是减完
 *   应收         = Nw + G − 团购优惠（订单的 grouponOff：还有效的代金券"抵掉的 − 售价"之和，见 BarVoucherFit）
 *   已收         = 收到过的钱 − 退回去的钱
 *   还差         = 应收 − 已收 = 套餐待收 U + 单点还差 D
 *   套餐待收 U   = G − 套餐券收了多少（订单的 grouponPaid），一定 ≥ 0
 *   单点还差 D   = 还差 − U。平常 ≥ 0；反结账中单点多收着时是负数
 * 结账页的"优惠" = 打折 + 减免 + 预设优惠 + 抹零（= N − Nw）；"团购优惠"单独一行。没有套餐、没有代金券、没有预设优惠的单，
 * 算出来跟整改 C、D 之前一样。还差到 0、单点又没多收时自动结清。
 *
 * 为什么套餐不打折：团购价是平台上卖定的，一张券正好付一份套餐；再打折，套餐那部分就比券价少，券记不进去。
 * 所以打折、减免、预设优惠、抹零只管单点部分，岗位的"最多优惠到几折"也按单点部分查；只有套餐的单打折、减免报"团购套餐不参加打折和减免"。
 *
 * 单上的优惠分三个位置（整改 D），各记是谁给的：
 * - 手动：折扣 discountRate、减免 reduceAmount（/discount）。谁打的折 rateBy、谁减的 reduceBy；manualFloor 是最后一次把手动折扣
 *   改深（或深度不变）的人当时的"最多优惠到几折"。看岗位的"最多优惠到几折"，打折加减免合起来算。
 * - 预设优惠（打折、满减）：promoId、promoName、promoRule（用的那一刻的样子，含能用的岗位）、promoOff（等于每样酒的 promoOff 之和），
 *   谁用的 promoBy。由预设优惠模块写（BarPromoService），看岗位勾选，不看"最多几折"。送酒的预设优惠不占位置（是一条赠送记录）。
 * - 抹零：wipeZero（/wipe），谁抹的 wipeBy。谁都能点，不看折扣权限：抹掉的只是角和分；也就不会顶掉原来给折扣的人。
 * 手动和预设同一时间只有一个在起作用（用着预设优惠时折扣是 100、减免是 0；用着手动的时 promoOff 是 0），换的时候先确认：
 * - 用着预设优惠时改手动折扣，先报"替换「满 300 减 30」 · 应收 ¥290"（PAY_REPLACES_PROMO），界面上按钮变"确认换"，
 *   再点带 confirmReplace 才换：预设优惠整个清掉（每样酒的 promoOff 也清零），只留这次填的手动折扣。
 * - 反过来，用预设优惠替换手动折扣（PROMO_REPLACES_MANUAL）由预设优惠模块报，确认后调 clearManual。
 * 谁能动谁给的（Claude 定）：
 * - 手动折扣改哪一样看哪一样是谁给的（打折看 rateBy，减免看 reduceBy）。自己给的随便改；别人给的，要改、撤、或者用预设优惠换掉，
 *   得是店主，或者自己的"最多优惠到几折"不高于给的人现在岗位的（我的 ≤ 他的，BarPermService.floorOf）；店主给的只有店主能动。
 *   不然报"店长给的折扣"（PAY_DISCOUNT_NOT_YOURS）。老数据没记给的人，照原来谁都能改。
 * - 把手动折扣改浅（改完客人付的比原来多：折扣改浅、减免改小、改回"无"）不查"最多几折"，只查上面那条；
 *   manualFloor 取原来的和我的里更宽的那个（核对第 2 轮改的：原来照方案"改浅不换"，店主把小周的 9 折改成 9.5 折、顺手加减免 ¥2，
 *   之后退单还按小周的 9 折去降店主的减免）。改深或深度不变照旧按我的岗位查（requireDiscount，按单点部分），manualFloor 换成我的。
 *   比较的是手动折扣本身：用着预设优惠时手动的是"无"，所以拿手动折扣去换预设优惠一律按"改深"查
 *   （不然没有折扣权限的人能先挂一条小优惠、再换成整单折扣）。
 * - 能不能做先查，再问要不要换：用着预设优惠时改手动折扣，先过 requirePromoHolder、"撤别人的"、"最多几折"，都过了才报 PAY_REPLACES_PROMO；
 *   反过来用预设优惠换手动折扣，也是先查"别人给的折扣能不能动"再报 PROMO_REPLACES_MANUAL（核对第 2 轮改的：免得没权限的人先看到"确认换"）。
 * - 别人用的预设优惠（requirePromoHolder）：店主、点"用"的那个人（promoBy）、岗位能用这一条的人（按单上存的 promoRule.positionIds 查，
 *   BarPermService.canUsePromoPositions）能取消、换掉、并进来；不然报"小周用的优惠 · 需相应权限"。按单上存的样子查，
 *   不读预设优惠的表，所以模块关了、优惠删了照样查得对。没存样子的老单（补数据以后不会再有）照"名单空着"算：只有店主和点"用"的人。
 * 退单后减免自动降：退单、赠送让合计变少以后（afterTotalChanged 的第一步，在代金券重算之前），打完折再减免不能低于
 *   "N × manualFloor ÷ 100"（往上取整到分）。超了就把减免降到正好够，记一条（系统做的，谁改的是空）。manualFloor 是 10（不限）或空的不降。
 * 每改一次留一条（BarDiscountLogService）：打折、减免、抹零、手动和预设互相换掉、自动降；用和取消预设优惠由模块记。结账页能翻。
 *
 * 一张单分两部分收钱：
 * - 套餐部分只收它自己的套餐券：单上一行套餐的券只付这一行，张数 ≤ 这一行没退的份数 − 已收券的张数，钱 ≤ 整单还差。
 * - 现金、收款码、代金券、手填只收单点部分：现金、收款码、手填每次最多收 D（收款码在出码那一下就查），结账页的"本次收"默认填 D；
 *   代金券 D 是 0 就不收，记完还差最多减到 0（售价比 D 多的，先记的代金券往回缩，见下面"代金券"）。
 *   不然按团购价把套餐卖给没券的客人，等于不用折扣权限打折；店员还能把客人的现金按套餐记、揣走差价。
 * - 所以收齐的时候，每一份套餐都收了自己的券。结清（自动的、点"结清"的）都要单点不多收、没有套餐待收。
 * - 客人没券、拿错了平台的券：退掉套餐重点（要退单权限）。手填也不收套餐部分（分不出一笔手填是替哪部分收的）。
 * - "收过钱就锁优惠"只看单点部分：只收了套餐券的单照样能改单点部分的优惠（套餐不打折，券照样对得上）。
 *
 * 团购券（method = 4）只走结账页的"团购券"（payGroupon；2026-12-01 用户定从"团购核销"改叫"团购券"：这里只记下这张券，
 * 不去美团、抖音核销，叫"核销"新店员会以为验过了。以后真接上自动核销再叫回），/pay 再收到 4 一律拦住。一张券记一笔，同一次记的几张
 * groupon_batch_id 都写第一张的编号。收券不看任何权限，记在点确认的人名下（跟现金一样）。三种记法：
 * - 套餐：点单上哪一行套餐，每张记这一行下单时的团购价（不看项目现在的价）。单上的套餐后来停用了照样能收。
 * - 代金券：点店里启用着的代金券，每张记售价（这就是收入）；券面抄下来，抵多少跟着单子重算（BarVoucherFit），
 *   抵掉的 − 售价是团购优惠，在应收里最后减，不看折扣权限。单点部分收齐了就不收了。能记几张看"单点应收 − 单点已收"
 *   （代金券按售价算，也就是假设单上已有的代金券都缩回售价，单点部分还能收多少 = 单点还差 + 已有代金券多抵的那部分）：
 *   售价合计比它还多的不能用（不然客人付的券价比单点应收还多），一张都放不下的提示改记手填。
 *   一张一张记跟一次记几张结果一样：单点还差不够新记的售价时，先记的那几张往回缩（最少到售价）给它让地方。
 * - 手填：没建项目的券。选平台、填张数和一共多少，几张平分、零头放第一张；没有团购优惠。
 * 券码选填：去掉所有空白再存、原样比（不用 LIKE）。同一家店同一个码没退之前记不了第二次：先普通读查一遍，好说出在哪天哪桌收过；
 *   两张桌同时记同一个码时两边都查不到，靠唯一索引兜底（后插的撞键，再用加锁读找出先记的那一张，报同一句）。
 *   同一次的几个码按字排好再插，免得两边反着插互相卡死。
 *
 * 退券：只能整张退（一笔就是一张，整笔退）。
 * - 没结清的（含反结账中）当"收错改回"：套餐券退了，订单的"套餐券收了多少"减回去，这份套餐变回没收券（能重收、能退单）；
 *   代金券退了，团购优惠、还差跟着变（别的代金券可能抵回去）。
 * - 结清了的照"结清后退款"：单子仍是已结清，应收和团购优惠都不动；套餐券照样减"套餐券收了多少"（只是记账，结清的单不拿它算还差）。
 * - 退了的券 coupon_active 改成空，同一个码以后能再记。以前记的团购券（补成了手填）照同样的规矩；以前退过一部分的不能再退。
 *
 * 结清：单子改成已结账，记下结清时的应收、哪一班、几点，写一条结清记录（见 BarSettleService，业绩、提成都从那里算）。
 *   结清了桌子还占着，要点"清台"才空（见 BarOrderService）。先喝后结的店可以一步"结清并清台"：
 *   现金、团购券在确认收款时带上，这一笔正好收齐就顺手清台；扫码的记在这一笔等待支付的收款上（只管这一笔，
 *   收款码那一屏上点开、关掉，见 setPendingClear），到账、正好收齐时照它清台；0 元单点"结清并清台"。
 *   单子已经不占桌（反结账、桌上换了新单）的不清。
 *
 * 退款：把一笔已经收到的钱退回去，现金、扫码可以只退一部分，原路退回。
 *   没结清的单退了款，"还差"会变多，可以接着收；单上的代金券跟着重算（单点部分空出来了，代金券可能抵回去）。不扣业绩、不分杯
 *   （带了杯报"结清前退款不分杯"）。
 *   已经结清的单退了款，单子还是结清的，这笔退款挂在这张单最后一次结清上，从业绩、提成里扣回。先选"按杯退"还是"按比例"（整改 D）：
 *   - 按杯退：勾了哪几杯（只能勾单点的酒，每样最多"结清时收钱的份数 − 钱已经按杯退满的杯"），这几杯值多少按 BarShareService.lineValues 算，
 *     退的钱不能比它多（"这几杯最多退 ¥61.20"）；按这几杯的值摊开，每样酒记一条 bar_refund_item，只扣点这几杯的人。
 *     一杯的钱分在几笔收款里（客人各付各的）：第一笔只退得了一部分，这一杯在下一笔里还能接着勾，值是它还没退的那部分，
 *     所以分几笔退同一瓶酒照样只扣点它的人。
 *   - 按比例：只摊单点的酒（团购套餐不参加），按每个人、每样酒还没被扣掉的摊（见 BarShareService）。两样都不带的当按比例。
 *   退款上记 share_mode（1 按杯、2 按比例）。出品数不变：退款只退钱，单上的酒不动。
 *   存了酒以后退钱（收尾后补，用户定的"照推荐堵上"）：已结清的单上，按杯退把一杯的钱退满了、退套餐券那一份套餐下面的杯
 *   （一张券一份，份数 × 每份几杯），算从单上"拿掉"了。2026-12-02 用户照推荐定的：按杯只退一部分（补偿）的那杯不算拿掉，
 *   存着的照常能补偿、酒照样存着，补偿过的照样能从单上存；同一杯分几笔退（客人各付各的），几笔加起来退满了才算一杯，
 *   退满的那一笔才拦（按杯账数，跟"还能勾几杯"同一个数，见 BarShareService 第三部分最后一段）。
 *   代金券、手填的券不对应哪样酒，整张退也不算。
 *   - 退之前问增值模块（{@link BarVoidCheckHook#beforeRefund}，跟退单同一个钩子，现在只有存酒；位置在锁单、查过操作编号之后，
 *     写任何东西之前）：退完单上这款酒、这个规格还剩的份数（点的 − 退单的 − 以前按杯退满了钱的杯 − 以前退了券的套餐杯 − 这一次的），
 *     不能比从这张单存起来的瓶数少，要先在存酒里作废，才退得了款、退得了券（"麦卡伦 12 年 存着酒（王先生 · 尾号 6621），
 *     先在存酒里作废再退款"，不是店主的写"请店主在存酒里作废后再退款"；取走了的作废不了，按杯退报"…存的酒已经取走了，
 *     退不了这么多"（少退一点就是补偿，照常能退）、退券报"…退不了券"，说法都由存酒定）。
 *     退款没有预览，拦下就是报错；钱一分没动，作废以后原样再点（同一个操作编号）就能退。
 *   - 拿掉了的杯也不能再从单上存（存酒照 {@link #refundTakenCups} 扣掉）：先按杯退满这瓶的钱，再从单上存，存不进。
 *     不带单号的"新增存酒"（存酒页）不管退没退过款都能存：只堵了从单上存这一个入口，靠交班单和存酒记录事后查（2026-12-02 用户定的）。
 *   - 按比例退不拦：退的是一部分钱，不对应哪一瓶（有退款权限的人本来就能退钱）。
 *   - 没结清的单（含反结账中）退款、退券不拦：那是收错改回，单子没结清，客人还得付（退单那条路照样拦着）。
 *   结清后退过款的单不能再反结账，所以拿掉了的杯以后也不会再被退单。
 *
 * 反结账中的单（结清过、又打开来改的，见 BarOrderService）跟平常不一样的三处：
 * - 收过钱也能改优惠（打折、减免、抹零、预设优惠），岗位的"最多优惠到几折"照查，别人给的折扣照样只有本人、店主、权限不低于他的人能改
 *   （所以有退款权限的人反结账去改一个店主给的折扣会被拦，要店主来改）；有扫码在等时照样不让改。
 * - 改完单点部分多收了（D 是负数）可以先停着；要先退款才能结清（点结清报"多收了 X 元，先退款"），收款也收不进。
 * - 退单、赠送改到正好时不自动结清，要点"结清"（免得人还没改完单子就关了）；收款收齐照样自动结清。
 *
 * 凡是要动钱的操作，先把这张单锁住再做，免得两个人同时收款收重了。
 * 锁单必须是这一次操作在数据库里做的第一件事：锁住之后读到的才是最新的。要是先读了别的再锁，
 * 读到的可能是别人改之前的旧数（测试抓到过：六个人同时退同一笔钱，退成功了四次）。
 * 所以那几个"只知道是哪笔收款、不知道是哪张单"的操作，都是先在事务外面查出单号，再开事务锁单。
 * 锁单之后按住班次（见 BarShiftLock）：钱落在哪一班、哪个营业日，交班要等这笔做完才算账。没班时收款、退款、结清会自动开一班。
 *
 * 防重复：同一个人连点两下、或者网络重试，不能当成两次（"确认退款 30"点了两下就退了 60）。
 * 收款、团购券、退款、退单、赠送、点单可以带一个操作编号（requestId），存在那一行上，数据库的唯一索引兜底。
 * - 锁单之后先查这个编号做过没有：做过、而且参数一样（同一张单、同一笔收款、同一样酒，同一个金额、份数、方式；
 *   团购券是同一种记法、同一行套餐或同一个项目、同一个平台、同样张数和金额），原样返回上次的结果，不再做一遍；
 *   参数不一样报"操作编号重复了，刷新后再试"。一次记几张团购券的，编号只写在第一张上。
 * - 要在判断单子状态之前查：上一次可能已经把单子结清了，重试也要原样返回，不能报"这张单已经结束了"。
 * - 查的时候用普通读，不用加锁读：同一张单上的重试已经被锁单排好了队，锁单之后的第一次普通读读到的就是最新提交的；
 *   加锁去查一个还不存在的编号会锁住索引上的一段空隙，同一家店两张桌同时收款（各带一个新编号）会互相卡死。
 *   所以查重必须是锁单之后的第一次普通读，前面不能先做别的普通读。
 * - 同一个编号同时用在别的单上（插的时候撞了唯一索引）：报"操作编号重复了"。
 * - 收款码每次点"出码"都是新编号，取消了再出码不会拿回那笔已取消的。
 *
 * 模拟"客人已经扫码付了"（bar.fake-pay）只能在两个地方用：本机开发（配置 local）、体验环境（配置 tiyan）。
 * 打包进程序的配置里没有这一项，默认关着；本机由启动脚本从 代码/.env.local 的 BAR_FAKE_PAY 读进来。
 * 开着而启用的配置里 local、tiyan 一个都没有时拒绝启动（checkFakePay），所以正式环境开不了。
 * 体验环境是服务器上给合作方在小程序里试用的那一套（代码/deploy/tiyan/），里面只有演示数据、没接真支付；
 * 用户 2026-12-06 定了在那里也开（原话"开"）：不开的话"出收款码等客人扫"这一步走不通。它的开关写在那边的 docker-compose.yml 的启动参数里。
 */
@Slf4j
@Service
public class BarPayService {

    /** 一次最多记几张团购券 */
    public static final int COUPON_MAX = 20;
    /** 券码去掉空白以后最短、最长几个字 */
    private static final int CODE_MIN = 4;
    private static final int CODE_MAX = 100;
    /** 团购项目名字最多几个字（收款上抄的名字跟它一样长） */
    private static final int GROUPON_NAME_MAX = 16;
    /** 退款原因最多几个字（bar_refund.reason 的长度；通道收的钱退款之前先查，免得通道退了、落库时才发现太长） */
    private static final int REASON_MAX = 50;
    /** 唯一索引 (店、券码、还有效) 的名字：撞了它就是这张券刚在别的桌收过 */
    private static final String COUPON_KEY = "uk_tenant_coupon";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MM-dd");

    @Resource
    private BarOrderMapper orderMapper;
    @org.springframework.context.annotation.Lazy
    @Resource
    private BarVoidApprovalService voidApprovalService;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarRefundMapper refundMapper;
    @Resource
    private BarPayMethodLogMapper methodLogMapper;
    @Resource
    private BarCreditTabMapper creditMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarStaffMapper staffMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarGrouponMapper grouponMapper;
    @Resource
    private BarCouponQuery couponQuery;
    @Resource
    private BarVoucherFit voucherFit;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarMemberCouponService memberCouponService;
    @Resource
    private TransactionTemplate transactionTemplate;
    @Resource
    private BarPermService permService;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarOrderAdjustMapper adjustMapper;
    @Resource
    private BarTotalChangeNotifier totalNotifier;
    @Resource
    private BarMemberPricingService memberPricingService;
    @Resource
    private BarShiftLock shiftLock;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarShiftMapper shiftMapper;
    @Resource
    private BarSettleService settleService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarPrinterService printerService;
    @Resource
    private BarShareService shareService;
    @Resource
    private BarRefundItemMapper refundItemMapper;
    @Resource
    private BarVoidRequestMapper voidRequestMapper;
    @Resource
    private BarTableMapper tableMapper;
    @Resource
    private BarDiscountLogService discountLogService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStaffService staffService;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarLiveEventMapper liveEventMapper;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarPayMethodService payMethodService;
    @Resource
    private BarSmsDispatchService smsDispatchService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStaffOpLogService opLogService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarCashCallService cashCallService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarOrderService orderService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarCreditStatusService creditStatusService;
    @Resource
    private Environment environment;
    /** 退款之前问增值模块（BarVoidCheckHook）：用到的时候才去找，启动时不接好，免得核心和模块绕成一个圈 */
    @Resource
    private ApplicationContext applicationContext;

    /** 能不能模拟"客人已经扫码付了"。只在本机开发、体验环境打开（见类开头）；正式环境没有这一项，默认关着 */
    @Value("${bar.fake-pay:false}")
    private boolean fakePay;

    /**
     * 只有启用了这两套配置之一，才许开模拟到账：local 是本机开发，tiyan 是体验环境（见类开头）。
     * 往这里加名字之前先问用户：加进来的那套配置，不付钱就能把扫码标成已付（tests/config.test.mjs 守着这份名单）
     */
    static final String[] FAKE_PAY_PROFILES = {"local", "tiyan"};

    public boolean isFakePayEnabled() {
        return fakePay;
    }

    /** 启动时检查：模拟到账开着，启用的配置里却没有 local、tiyan 当中的一个，就拒绝启动 */
    @PostConstruct
    public void checkFakePay() {
        if (!fakePay) {
            return;
        }
        if (!environment.acceptsProfiles(Profiles.of(FAKE_PAY_PROFILES))) {
            throw new IllegalStateException("bar.fake-pay 只能在本机开发（local）和体验环境（tiyan）用：现在启用的配置里这两个都没有，拒绝启动。正式的服务器上不要设 BAR_FAKE_PAY");
        }
        log.warn("==================== 注意：模拟到账（bar.fake-pay）开着，不付钱也能把扫码标成已付。只能在本机开发和体验环境用 ====================");
    }

    // ========== 算钱 ==========

    /** 一张单现在的账（只算，不查数据库：桌台、交班单这类一次列很多张单的地方也用它） */
    public Quote quote(BarOrderDO order) {
        Quote q = new Quote();
        int total = nz(order.getTotalAmount());
        int setPart = nz(order.getGrouponAmount());
        int setPaid = nz(order.getGrouponPaid());
        int grouponOff = nz(order.getGrouponOff());
        q.setTotal(total);
        q.setDiscountRate(order.getDiscountRate() == null ? 100 : order.getDiscountRate());
        q.setReduceAmount(nz(order.getReduceAmount()));
        q.setPromoOff(nz(order.getPromoOff()));
        q.setMemberPriceCardId(order.getMemberPriceCardId());
        q.setMemberPriceOff(nz(order.getMemberPriceOff()));
        q.setWipeZero(Boolean.TRUE.equals(order.getWipeZero()));
        q.setGrouponAmount(setPart);
        q.setGrouponPaid(setPaid);
        q.setGrouponOff(grouponOff);
        q.setRefunded(nz(order.getRefundAmount()));
        q.setPaid(nz(order.getPaidAmount()) - nz(order.getRefundAmount()));
        q.setCredit(nz(order.getCreditAmount()));
        q.setDeposit(nz(order.getDepositAmount()));
        boolean settled = Integer.valueOf(BarOrderDO.STATUS_PAID).equals(order.getStatus());
        // 6.2 低消补差：合计不到低消、又没免的，差的那一截补进应收
        int minDiff = minSpendService.of(order);
        q.setMinSpend(nz(order.getMinSpend()));
        q.setMinWaived(Boolean.TRUE.equals(order.getMinWaived()));
        q.setMinDiff(minDiff);
        int rawPayable = payable(total, setPart, q.getDiscountRate(), q.getReduceAmount(), q.getPromoOff(), q.getMemberPriceOff(), q.isWipeZero(), grouponOff);
        // 1.0.6 #6 财务红线：会员代金券纯优惠抵扣（仅扣单点应付，不抵团购，绝不计入实收！）
        int voucherOff = Math.min(Math.max(0, rawPayable - setPart), nz(order.getVoucherDiscountAmount()));
        q.setVoucherOff(voucherOff);
        // 1.1.0 Batch 1：系统自动抹零（仅扣单点应付，收银员手动改过抹零时恒为 0）
        int autoWipe = Boolean.TRUE.equals(order.getManualWipeTouched()) ? 0
                : Math.min(Math.max(0, rawPayable - setPart - voucherOff), Math.max(0, nz(order.getAutoWipeOff())));
        q.setAutoWipeOff(autoWipe);
        if (settled && order.getPayAmount() != null) {
            // 已经结清的单，应收以结清那一刻记下的为准（团购优惠跟它一起定死）
            q.setPayable(order.getPayAmount());
        } else {
            q.setPayable(Math.max(setPart, rawPayable - voucherOff - autoWipe) + minDiff);
        }
        // 优惠是打折、减免、预设优惠、抹零四样；团购优惠单独一样（低消补差不是优惠，先拿掉再算）
        q.setDiscount(total - (q.getPayable() - minDiff) - grouponOff);
        if (settled) {
            // 已经结清的单不再有"还差"：结清之后退的钱是退款，不是欠款
            q.setRemaining(0);
            q.setSetDue(0);
            q.setNormalDue(0);
        } else {
            // 6.2：签了单还没回款的那部分算已经"收了"（不然永远结不清），但它不在已收里、不算实收
            q.setRemaining(q.getPayable() - q.getPaid() - q.getCredit());
            q.setSetDue(setPart - setPaid);
            q.setNormalDue(q.getRemaining() - q.getSetDue());
        }
        return q;
    }

    /**
     * 应收 = 单点应收 + 套餐部分 − 团购优惠（算法见类开头）：
     * 单点应收 = 抹零(max(0, round(N × 折扣 ÷ 100) − 减免 − 预设优惠让的))，N = 合计 − 套餐部分
     */
    public static int payable(int total, int grouponAmount, int rate, int reduce, int promoOff, boolean wipeZero, int grouponOff) {
        return payable(total, grouponAmount, rate, reduce, promoOff, 0, wipeZero, grouponOff);
    }

    private static final ThreadLocal<Boolean> SKIP_WINE_CHECK_AFTER_CHANNEL = new ThreadLocal<>();

    /** 1.0.5 Batch 4A（3A）+ 1.0.8 必改 18：含动态会员价的应收计算（long 中间运算防极端大数溢出抛 ArithmeticException） */
    public static int payable(int total, int grouponAmount, int rate, int reduce, int promoOff, int memberPriceOff, boolean wipeZero, int grouponOff) {
        int n = Math.max(0, total - grouponAmount);
        int nw = normalPayable(n, rate, reduce, promoOff, memberPriceOff, wipeZero);
        long res = Math.max(0L, (long) nw + grouponAmount - Math.max(grouponOff, 0));
        return (int) Math.min(Integer.MAX_VALUE, res);
    }

    /** 单点应收 Nw = 抹零(max(0, round(N × 折扣) − 减免 − 预设优惠让的))。n 是单点部分 */
    public static int normalPayable(int n, int rate, int reduce, int promoOff, boolean wipeZero) {
        return normalPayable(n, rate, reduce, promoOff, 0, wipeZero);
    }

    /** 1.0.5 Batch 4A（3A）+ 1.0.8 必改 18：单点应收（先扣动态会员价 memberPriceOff，long 合并减免+活动防溢出） */
    public static int normalPayable(int n, int rate, int reduce, int promoOff, int memberPriceOff, boolean wipeZero) {
        int nAfterMember = Math.max(0, n - Math.max(memberPriceOff, 0));
        int totalReduce = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, (long) Math.max(reduce, 0) + Math.max(promoOff, 0)));
        return BarGrouponMath.normalAfter(nAfterMember, rate, totalReduce, wipeZero);
    }

    // ========== 整单优惠：手动折扣、抹零 ==========

    /**
     * 改手动折扣（打折、减免）。只打单点部分（套餐不参加），岗位的"最多优惠到几折"也按单点部分查；
     * 只有套餐的单打折、减免报"团购套餐不参加打折和减免"。规矩见类开头"单上的优惠分三个位置"：
     * 1. 单点部分收过钱的不能改，反结账中的除外；只收了套餐券的照样能改。有扫码在等时不能改。不碰班次。
     * 2. 单上用着预设优惠：先过 requirePromoHolder（不能动的直接报"小周用的优惠 · 需相应权限"），下面 3、4 也都过了，
     *    没带 confirmReplace 才报"替换「熟客 9 折」 · 应收 ¥X"（PAY_REPLACES_PROMO）；带了把预设优惠整个清掉，只留这次填的手动折扣
     *    （这次填的是"无"就是光把预设优惠去掉）。
     * 3. 改哪一样就看哪一样是谁给的：别人给的要过"撤别人的"那一关（PAY_DISCOUNT_NOT_YOURS）。
     * 4. 改浅不查"最多几折"，manualFloor 取原来的和我的里更宽的那个；改深或深度不变照旧查，manualFloor 换成我的。
     *    但改浅时折扣本身比原来深的（拿一个深折扣换掉别人留下的减免），折扣本身照样查"最多几折"（收尾时补）：
     *    折扣是个比例，之后点的酒照样按它打，不然给减免的人被调岗、降了权限以后，谁都能把他的减免换成一个比自己权限深的折扣。
     * 5. 变了的那一样记是我给的；改成"无"的那一样谁给的清空。每改一样记一条（换掉预设优惠的记一条"互相换掉"）。
     * 抹零不在这里改（整改 D 起只走 setWipe），这里不动抹零。
     * 改完走 afterTotalChanged：代金券跟着重算（反结账中）；只收了套餐券、改到正好收齐的单自动结清
     */
    @Transactional(rollbackFor = Exception.class)
    public void setDiscount(Long orderId, Integer rate, Integer reduceAmount, Boolean confirmReplace) {
        BarOrderDO order = lockOpenOrder(orderId);
        requireDiscountOpen(order);
        if (rate == null || rate < 10 || rate > 100) {
            throw exception(PAY_DISCOUNT_INVALID, "折扣要在 1 折到不打折之间");
        }
        int setPart = nz(order.getGrouponAmount());
        boolean hadPromo = !BarPromoService.effectiveAppliedPromos(order).isEmpty();
        // Carbon P1-5：若本次手动折扣会清掉预设优惠，按清掉活动后生效的真实 memberPriceOff 算 normal 与预览应收
        int effMemberOff = hadPromo
                ? memberPricingService.previewMemberPriceOffWithPromo(orderId, order.getMemberPriceCardId() != null, Map.of())
                : nz(order.getMemberPriceOff());
        int normal = Math.max(0, nz(order.getTotalAmount()) - setPart - effMemberOff);
        if (setPart > 0 && normal <= 0 && (rate != 100 || (reduceAmount != null && reduceAmount != 0))) {
            throw exception(GROUPON_NO_DISCOUNT);
        }
        int afterRate = BarGrouponMath.afterRate(normal, rate);
        if (reduceAmount == null || reduceAmount < 0 || reduceAmount > afterRate) {
            throw exception(PAY_DISCOUNT_INVALID, "减免不能比打折后的金额还多");
        }
        boolean wipe = Boolean.TRUE.equals(order.getWipeZero());
        // 用着预设优惠：先看能不能动它，能动、这次的折扣也给得出，才问要不要换（不然白点一次"确认换"才被拦）
        if (hadPromo) {
            requirePromoHolder(order);
        }
        BarPermService.Perms me = permService.current();
        Long meId = SecurityFrameworkUtils.getLoginUserId();
        int oldRate = rateOf(order);
        int oldReduce = nz(order.getReduceAmount());
        boolean rateChanged = rate != oldRate;
        boolean reduceChanged = reduceAmount != oldReduce;
        // 别人给的那一样，要能动它（老数据没记给的人，谁都能改）
        if (rateChanged && oldRate != 100) {
            requireMine(order.getRateBy(), me, meId);
        }
        if (reduceChanged && oldReduce != 0) {
            requireMine(order.getReduceBy(), me, meId);
        }
        // 比的是手动折扣本身（用着预设优惠时手动的是"无"）：改完客人付的比原来多就是改浅，不查"最多几折"；
        // 手动折扣一样都没变也不查、也不换 manualFloor
        long newAfter = Math.max(0L, (long) afterRate - reduceAmount);
        long oldAfter = Math.max(0L, (long) BarGrouponMath.afterRate(normal, oldRate) - oldReduce);
        boolean none = rate == 100 && reduceAmount == 0;
        boolean deeper = !none && (rateChanged || reduceChanged) && newAfter <= oldAfter;
        if (deeper) {
            // 这个人的岗位能不能优惠到这么低（按单点部分算）
            permService.requireDiscount(normal, rate, reduceAmount, newAfter);
        } else if (rate < oldRate) {
            // 改浅了、但折扣本身改深了（比如把别人留下的减免 50 换成 5.5 折）：折扣存在单上是个比例，之后点的酒照样按它打，
            // 所以折扣本身也不能比自己的"最多优惠到几折"深（收尾时补）。减免改少的那部分照旧不查
            permService.requireDiscount(normal, rate, 0, afterRate);
        }
        // 都能做，才问要不要换掉预设优惠
        if (hadPromo && !Boolean.TRUE.equals(confirmReplace)) {
            int base = payable(nz(order.getTotalAmount()), setPart, rate, reduceAmount, 0, effMemberOff, wipe, nz(order.getGrouponOff()));
            int voucherOff = Math.min(Math.max(0, base - setPart), Math.max(0, nz(order.getVoucherDiscountAmount())));
            int after = Math.max(setPart, base - voucherOff) + minSpendService.of(order);
            throw exception(PAY_REPLACES_PROMO, BarDiscountLogService.promoText(BarPromoService.joinedPromoNames(order)), yuan(after));
        }
        Long rateBy = rate == 100 ? null : (rateChanged ? meId : order.getRateBy());
        Long reduceBy = reduceAmount == 0 ? null : (reduceChanged ? meId : order.getReduceBy());
        // manualFloor：改深（或深度不变）换成我的；改浅取原来的和我的里更宽的那个（数小的）：剩下的深度本来就在原来那个人批的范围里，
        // 我动得了别人给的那一样（过了"撤别人的"那一关），这一下我顺手加的减免也不该再按原来那个更严的人去自动降（店主改过的就是 10，不再降）
        Integer manualFloor = none ? null : deeper ? Integer.valueOf(me.getDiscountFloor())
                : order.getManualFloor() == null ? null : Integer.valueOf(Math.min(order.getManualFloor(), me.getDiscountFloor()));
        String promoBefore = BarDiscountLogService.promoText(BarPromoService.joinedPromoNames(order));
        if (hadPromo) {
            clearPromoFields(order);
        }
        LambdaUpdateWrapper<BarOrderDO> update = new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, orderId)
                .set(BarOrderDO::getDiscountRate, rate)
                .set(BarOrderDO::getReduceAmount, reduceAmount)
                .set(BarOrderDO::getRateBy, rateBy)
                .set(BarOrderDO::getReduceBy, reduceBy)
                .set(BarOrderDO::getManualFloor, manualFloor);
        orderMapper.update(null, update);
        order.setDiscountRate(rate);
        order.setReduceAmount(reduceAmount);
        order.setRateBy(rateBy);
        order.setReduceBy(reduceBy);
        order.setManualFloor(manualFloor);
        // 每改一样记一条；换掉预设优惠的只记一条"互相换掉"
        if (hadPromo) {
            discountLogService.log(orderId, BarOrderDiscountLogDO.ACTION_REPLACE, promoBefore,
                    BarDiscountLogService.manualText(rate, reduceAmount), meId);
        } else {
            if (rateChanged) {
                discountLogService.log(orderId, BarOrderDiscountLogDO.ACTION_RATE,
                        BarDiscountLogService.rateText(oldRate), BarDiscountLogService.rateText(rate), meId);
            }
            if (reduceChanged) {
                discountLogService.log(orderId, BarOrderDiscountLogDO.ACTION_REDUCE,
                        BarDiscountLogService.reduceText(oldReduce), BarDiscountLogService.reduceText(reduceAmount), meId);
            }
        }
        afterTotalChanged(order);
    }

    /**
     * 抹零或者取消抹零。只改抹零这一个位置，不碰手动折扣和预设优惠，也不查折扣权限（谁都能点）：
     * 所以没有折扣权限的服务员在用着优惠的单上也能抹零，优惠还在、加单退单照样重算。只抹单点部分；只有套餐的单点了也不变。
     * 收过钱照旧不能点（单点部分收过钱的，反结账中除外；有扫码在等时也不能）。没变就什么都不做。不碰班次。
     * 改完走 afterTotalChanged（反结账中抹零让单点部分变少，代金券跟着少抵）
     */
    @Transactional(rollbackFor = Exception.class)
    public void setWipe(Long orderId, Boolean wipeZero) {
        permService.requireTableExt(BarPermService.ExtPerms::getTableWipe, "结账抹零");
        BarOrderDO order = lockOpenOrder(orderId);
        requireDiscountOpen(order);
        boolean oldWipe = Boolean.TRUE.equals(order.getWipeZero());
        boolean wipe = Boolean.TRUE.equals(wipeZero);
        // Helium P2-7：若存在系统自动抹零，即使 wipeZero 原本就是 false，取消抹零也必须清零 autoWipeOff 并置 manualWipeTouched=true
        if (wipe == oldWipe && nz(order.getAutoWipeOff()) == 0 && Boolean.TRUE.equals(order.getManualWipeTouched())) {
            return;
        }
        Long meId = SecurityFrameworkUtils.getLoginUserId();
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, orderId)
                .set(BarOrderDO::getWipeZero, wipe)
                .set(BarOrderDO::getWipeBy, wipe ? meId : null)
                .set(BarOrderDO::getManualWipeTouched, true)
                .set(BarOrderDO::getAutoWipeOff, 0));
        order.setWipeZero(wipe);
        order.setWipeBy(wipe ? meId : null);
        order.setManualWipeTouched(true);
        order.setAutoWipeOff(0);
        discountLogService.log(orderId, BarOrderDiscountLogDO.ACTION_WIPE,
                BarDiscountLogService.wipeText(oldWipe), BarDiscountLogService.wipeText(wipe), meId);
        afterTotalChanged(order);
    }

    /**
     * 0.8.0 #7 自定义抹零金额（单位：分）。
     * 0 表示取消抹零与手动减免；小于 10 元（< 1000 分）视作正常抹零，不卡折扣底线；
     * 大于等于 10 元走岗位折扣底线校验。允许在已有部分收款/按单已付场景下抹零，但抹后待付不可小于 0。
     */
    @Transactional(rollbackFor = Exception.class)
    public void setWipeAmount(Long orderId, Integer amountFen) {
        permService.requireTableExt(BarPermService.ExtPerms::getTableWipe, "结账抹零");
        BarOrderDO order = lockOpenOrder(orderId);
        if (hasPending(order.getId())) {
            throw exception(PAY_DISCOUNT_LOCKED);
        }
        requireNoPendingVoid(orderId);
        int amt = amountFen == null ? 0 : amountFen;
        if (amt < 0) {
            throw exception(PAY_DISCOUNT_INVALID, "抹零金额不能为负数");
        }
        int setPart = nz(order.getGrouponAmount());
        boolean hadPromo = !BarPromoService.effectiveAppliedPromos(order).isEmpty();
        int effMemberOff = (amt > 0 && hadPromo)
                ? memberPricingService.previewMemberPriceOffWithPromo(orderId, order.getMemberPriceCardId() != null, Map.of())
                : nz(order.getMemberPriceOff());
        int normal = Math.max(0, nz(order.getTotalAmount()) - setPart - effMemberOff);
        if (amt > 0 && setPart > 0 && normal <= 0) {
            throw exception(GROUPON_NO_DISCOUNT);
        }
        int rate = rateOf(order);
        int afterRate = BarGrouponMath.afterRate(normal, rate);
        if (amt > afterRate) {
            throw exception(PAY_DISCOUNT_INVALID, "抹零金额不能大于应收金额");
        }
        BarPermService.Perms me = permService.current();
        Long meId = SecurityFrameworkUtils.getLoginUserId();
        int oldReduce = nz(order.getReduceAmount());
        boolean oldWipe = Boolean.TRUE.equals(order.getWipeZero());
        // P0-5：只要单上已有他人给过的减免或比例折扣且本次要改动/叠加，必须先校验「撤/改他人优惠」权限
        if (oldReduce > 0 && amt != oldReduce) {
            requireMine(order.getReduceBy(), me, meId);
        }
        if (amt > 0 && rate < 100 && amt != oldReduce) {
            requireMine(order.getRateBy(), me, meId);
        }
        if (amt == 0) {
            boolean noneManual = rate == 100;
            LambdaUpdateWrapper<BarOrderDO> clearUw = new LambdaUpdateWrapper<BarOrderDO>()
                    .eq(BarOrderDO::getId, orderId)
                    .set(BarOrderDO::getWipeZero, false)
                    .set(BarOrderDO::getWipeBy, null)
                    .set(BarOrderDO::getReduceAmount, 0)
                    .set(BarOrderDO::getReduceBy, null)
                    .set(BarOrderDO::getManualWipeTouched, true)
                    .set(BarOrderDO::getAutoWipeOff, 0);
            if (noneManual) {
                clearUw.set(BarOrderDO::getManualFloor, null);
            }
            orderMapper.update(null, clearUw);
            order.setWipeZero(false);
            order.setWipeBy(null);
            order.setReduceAmount(0);
            order.setReduceBy(null);
            order.setManualWipeTouched(true);
            order.setAutoWipeOff(0);
            if (noneManual) {
                order.setManualFloor(null);
            }
            if (oldWipe) {
                discountLogService.log(orderId, BarOrderDiscountLogDO.ACTION_WIPE, BarDiscountLogService.wipeText(true), BarDiscountLogService.wipeText(false), meId);
            }
            if (oldReduce > 0) {
                discountLogService.log(orderId, BarOrderDiscountLogDO.ACTION_REDUCE, BarDiscountLogService.reduceText(oldReduce), BarDiscountLogService.reduceText(0), meId);
            }
            afterTotalChanged(order);
            return;
        }
        // P0-5：禁止预设优惠与手动抹零/减免双折叠加；若有预设优惠则先验权并替换清掉
        if (hadPromo) {
            requirePromoHolder(order);
        }
        // 仅当无比例折扣、金额 < 10 元且不超过单点原价 20% 时视作常规抹零免折扣底线；其余均走岗位折扣底线并维护 manualFloor
        boolean smallFreeWipe = amt < 1000 && rate == 100 && (long) amt * 100L <= (long) normal * 20L;
        if (!smallFreeWipe) {
            long newAfter = Math.max(0L, (long) afterRate - amt);
            permService.requireDiscount(normal, rate, amt, newAfter);
        }
        // L3 Carbon P0-4 / Helium P1-6：已有未回款/已回款挂账时禁止整单抹零侵蚀前批已挂账金额（反结账中例外）
        if (!BarSettleService.inReopen(order) && (nz(order.getCreditAmount()) > 0 || hasActiveCredit(orderId))) {
            throw exception(PAY_DISCOUNT_LOCKED);
        }
        // 校验抹零后不会导致待付为负（超收），同时考虑低消补差、会员价（清活动后真实值）、门店代金券、已挂账额与团购实付口径
        int newNormalPayable = Math.max(0, normalPayable(nz(order.getTotalAmount()) - setPart, rate, amt, 0, effMemberOff, false) - nz(order.getVoucherDiscountAmount()));
        int minDiff = quote(order).getMinDiff();
        if (newNormalPayable + minDiff < normalPaid(order) + nz(order.getCreditAmount())) {
            throw exception(PAY_DISCOUNT_INVALID, "抹零金额不能大于当前待付金额");
        }
        String promoBefore = hadPromo ? BarDiscountLogService.promoText(BarPromoService.joinedPromoNames(order)) : null;
        if (hadPromo) {
            clearPromoFields(order);
        }
        // 同步维护 manualFloor：免审小额抹零也按 80（最多让利 20%）与操作员底线取更宽值记录，防“先抹零再退品”绕过 20% 上限
        Integer manualFloor = order.getManualFloor();
        int effFloor = smallFreeWipe ? Math.min(80, me.getDiscountFloor()) : me.getDiscountFloor();
        boolean deeper = amt >= oldReduce;
        manualFloor = deeper ? Integer.valueOf(effFloor)
                : (manualFloor == null ? Integer.valueOf(effFloor) : Integer.valueOf(Math.min(manualFloor, effFloor)));
        LambdaUpdateWrapper<BarOrderDO> uw = new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, orderId)
                .set(BarOrderDO::getWipeZero, false)
                .set(BarOrderDO::getWipeBy, null)
                .set(BarOrderDO::getReduceAmount, amt)
                .set(BarOrderDO::getReduceBy, meId)
                .set(BarOrderDO::getManualWipeTouched, true)
                .set(BarOrderDO::getAutoWipeOff, 0)
                .set(BarOrderDO::getManualFloor, manualFloor);
        orderMapper.update(null, uw);
        order.setWipeZero(false);
        order.setWipeBy(null);
        order.setReduceAmount(amt);
        order.setReduceBy(meId);
        order.setManualWipeTouched(true);
        order.setAutoWipeOff(0);
        order.setManualFloor(manualFloor);
        if (hadPromo) {
            discountLogService.log(orderId, BarOrderDiscountLogDO.ACTION_REPLACE, promoBefore, "抹零 ¥" + yuan(amt), meId);
        } else {
            discountLogService.log(orderId, BarOrderDiscountLogDO.ACTION_REDUCE,
                    BarDiscountLogService.reduceText(oldReduce), "抹零 ¥" + yuan(amt), meId);
        }
        afterTotalChanged(order);
    }

    /**
     * 单上的优惠还能不能动：正在等客人扫码的不能；单点部分收过钱或已有活跃挂账的不能，反结账中的单例外；只收了套餐券的照样能动。
     * 调用前这张单已经锁住
     */
    private void requireDiscountOpen(BarOrderDO order) {
        if (hasPending(order.getId())
                || (!BarSettleService.inReopen(order)
                && (normalPaid(order) > 0 || nz(order.getCreditAmount()) > 0 || hasActiveCredit(order.getId())))) {
            throw exception(PAY_DISCOUNT_LOCKED);
        }
    }

    /** L3 Helium P0-2 / Carbon P0-1/P0-4：检查订单是否存在未回款或已回款的活跃挂账记录 */
    boolean hasActiveCredit(Long orderId) {
        if (orderId == null) {
            return false;
        }
        return creditMapper.selectCount(new LambdaQueryWrapperX<BarCreditTabDO>()
                .eq(BarCreditTabDO::getOrderId, orderId)
                .in(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID, BarCreditTabDO.STATUS_REPAID)) > 0;
    }

    /**
     * L3 Helium P0-3/P0-4 / Carbon P0-1/P0-2：检查目标批次或商品集合是否被本单任一活跃挂账（未回款/已回款）覆盖
     * （含整单无作用域挂账、同 batchId 挂账、或 markItems 相交挂账）。
     */
    boolean hasActiveCreditCoveringItems(Long orderId, Long batchId, Collection<Long> itemIds) {
        if (orderId == null) {
            return false;
        }
        List<BarCreditTabDO> tabs = creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                .eq(BarCreditTabDO::getOrderId, orderId)
                .in(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID, BarCreditTabDO.STATUS_REPAID));
        if (tabs.isEmpty()) {
            return false;
        }
        Set<Long> targetIds = itemIds == null ? Set.of()
                : itemIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        for (BarCreditTabDO t : tabs) {
            Set<Long> marks = parseMarkItemIds(t.getMarkItems());
            if (t.getBatchId() == null && marks.isEmpty()) {
                return true;
            }
            if (batchId != null && batchId.equals(t.getBatchId())) {
                return true;
            }
            if (!targetIds.isEmpty() && !marks.isEmpty()) {
                for (Long id : targetIds) {
                    if (marks.contains(id)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * L3 Carbon R2 P0-1 / Helium R2-P2-2：统计本单不可通过 bar_payment 原路退回的活跃挂账总额
     * （全部未回款挂账 STATUS_UNPAID + v1.6.0+ 不写 bar_payment 的已回款挂账 STATUS_REPAID）。
     */
    int activeCreditAmount(Long orderId) {
        if (orderId == null) {
            return 0;
        }
        List<BarCreditTabDO> tabs = creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                .eq(BarCreditTabDO::getOrderId, orderId)
                .in(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID, BarCreditTabDO.STATUS_REPAID));
        long sum = 0L;
        for (BarCreditTabDO t : tabs) {
            if (t == null) continue;
            boolean unpaid = Integer.valueOf(BarCreditTabDO.STATUS_UNPAID).equals(t.getStatus());
            boolean repaidNoPay = Integer.valueOf(BarCreditTabDO.STATUS_REPAID).equals(t.getStatus())
                    && t.getRepaidPaymentId() == null;
            if (unpaid || repaidNoPay) {
                sum += Math.max(0L, nz(t.getAmount()));
            }
        }
        return (int) Math.min(Integer.MAX_VALUE, sum);
    }

    /**
     * L3 Carbon R2 P0-1 / Helium R2-P2-2 统一防穿仓闸门：
     * 当单点欠款 q.normalDue < 0 时，若不可原路退的未回/已回挂账总额超出当前单点应付 (payable - grouponAmount)，
     * 即使退光全部真实 bar_payment 仍会留下无法消除的负应收死账，必须立即阻断抛 CREDIT_BLOCKS_REOPEN。
     */
    void requireCreditNotOverpaid(BarOrderDO order, Quote q) {
        if (order == null || order.getId() == null || q == null || q.getNormalDue() >= 0) {
            return;
        }
        int activeCred = activeCreditAmount(order.getId());
        if (activeCred > 0 && activeCred > Math.max(0, q.getPayable() - q.getGrouponAmount())) {
            throw exception(CREDIT_BLOCKS_REOPEN);
        }
    }

    /** L3 共享挂账硬锁：命中活跃挂账覆盖时立即抛 CREDIT_BLOCKS_REOPEN 提示先撤销挂账 */
    void requireNoActiveCreditForItems(Long orderId, Long batchId, Collection<Long> itemIds) {
        if (hasActiveCreditCoveringItems(orderId, batchId, itemIds)) {
            throw exception(CREDIT_BLOCKS_REOPEN);
        }
    }

    // ========== 谁能动谁给的优惠（给结账、预设优惠模块、并台用） ==========

    /**
     * 单上正在用的预设优惠（打折、满减），现在登录的人能不能取消、换掉、并进来（规矩见类开头）：
     * 店主、点"用"的那个人、岗位能用这一条的人（按单上存的样子里的岗位名单查）。没用预设优惠的单回 true
     */
    public boolean canTouchPromo(BarOrderDO order) {
        return canTouchPromo(order, permService.current(), SecurityFrameworkUtils.getLoginUserId());
    }

    /** 同 {@link #canTouchPromo(BarOrderDO)}，me、meId 由调用的人给（v1.1.2 #3：检查全部叠加活动） */
    public static boolean canTouchPromo(BarOrderDO order, BarPermService.Perms me, Long meId) {
        List<BarOrderDO.AppliedPromo> list = BarPromoService.effectiveAppliedPromos(order);
        if (list.isEmpty() || me.isOwner()) {
            return true;
        }
        return list.stream().allMatch(ap -> canTouchPromoEntry(ap, me, meId));
    }

    /** v1.1.2 #3 校验单条叠加活动的取消/替换权限 */
    public static boolean canTouchPromoEntry(BarOrderDO.AppliedPromo ap, BarPermService.Perms me, Long meId) {
        if (ap == null || me.isOwner()) {
            return true;
        }
        if (ap.getBy() != null && ap.getBy().equals(meId)) {
            return true;
        }
        if (Boolean.TRUE.equals(ap.getAuto()) && me.isCanCash() && !me.isReadOnly()) {
            return true;
        }
        BarOrderDO.PromoRule rule = ap.getRule();
        return BarPermService.canUsePromoPositions(me, rule == null ? null : rule.getPositionIds());
    }

    public boolean canTouchPromoEntry(BarOrderDO.AppliedPromo ap) {
        return canTouchPromoEntry(ap, permService.current(), SecurityFrameworkUtils.getLoginUserId());
    }

    /**
     * 别人用的预设优惠那一关：取消（/bar/promo/remove）、换掉、用手动折扣换掉、并台并进用着它的单，都要过。
     * 不能动报"小周用的优惠 · 需相应权限"（PROMO_REMOVE_DENIED）。没用预设优惠的单直接过
     */
    public void requirePromoHolder(BarOrderDO order) {
        BarPermService.Perms me = permService.current();
        Long meId = SecurityFrameworkUtils.getLoginUserId();
        for (BarOrderDO.AppliedPromo ap : BarPromoService.effectiveAppliedPromos(order)) {
            if (!canTouchPromoEntry(ap, me, meId)) {
                throw exception(PROMO_REMOVE_DENIED, nameOf(ap.getBy()));
            }
        }
    }

    /**
     * 单上的手动折扣（打折、减免）现在登录的人能不能整个撤掉或者换掉：两样里别人给的那一样，要过"撤别人的"那一关
     * （PAY_DISCOUNT_NOT_YOURS）。预设优惠替换手动折扣时用（确认替换的那一下）；没有手动折扣的单直接过
     */
    public void requireManualHolder(BarOrderDO order) {
        BarPermService.Perms me = permService.current();
        Long meId = SecurityFrameworkUtils.getLoginUserId();
        if (rateOf(order) != 100) {
            requireMine(order.getRateBy(), me, meId);
        }
        if (nz(order.getReduceAmount()) != 0) {
            requireMine(order.getReduceBy(), me, meId);
        }
    }

    /**
     * 别人给的那一样折扣，我能不能动：自己给的、老数据没记给的人能；我是店主能；给的人是店主的只有店主能；
     * 别的看"最多优惠到几折"：我的不高于他现在岗位的（数小就是深）才能。不能报"店长给的折扣"
     */
    private void requireMine(Long giverId, BarPermService.Perms me, Long meId) {
        if (giverId == null || giverId.equals(meId) || me.isOwner()) {
            return;
        }
        if (!permService.isOwner(giverId) && me.getDiscountFloor() <= permService.floorOf(giverId)) {
            return;
        }
        throw exception(PAY_DISCOUNT_NOT_YOURS, nameOf(giverId));
    }

    /**
     * 把单上的预设优惠（打折、满减）整个清掉：promoId、promoName、promoRule、promoBy、promoOff 和每样酒的 promoOff
     * （库里和 order 对象里都清），记一条。byUserId 是谁做的：是人的话先过 requirePromoHolder、记"取消"；
     * 系统做的（老单碰上优惠被删了）传空、记"删掉的优惠自动取消"。没用预设优惠的单什么都不做。调用前这张单已经锁住
     */
    public void clearPromo(BarOrderDO order, Long byUserId) {
        List<BarOrderDO.AppliedPromo> list = BarPromoService.effectiveAppliedPromos(order);
        if (list.isEmpty() && nz(order.getPromoOff()) == 0) {
            return;
        }
        if (byUserId != null) {
            requirePromoHolder(order);
        }
        String before = BarDiscountLogService.promoText(BarPromoService.joinedPromoNames(order));
        clearPromoFields(order);
        discountLogService.log(order.getId(), byUserId == null ? BarOrderDiscountLogDO.ACTION_PROMO_GONE
                : BarOrderDiscountLogDO.ACTION_PROMO_REMOVE, before, BarDiscountLogService.NONE, byUserId);
    }

    /** 同 {@link #clearManual(BarOrderDO, Long, String)}，换上的写"优惠" */
    public void clearManual(BarOrderDO order, Long byUserId) {
        clearManual(order, byUserId, null);
    }

    /**
     * 预设优惠替换手动折扣时，把单上的手动折扣（打折、减免和谁给的、manualFloor）整个清掉（库里和 order 对象里都清），
     * 记一条"互相换掉"（改之前写手动折扣，改之后写 replacedBy，比如换上的那条优惠的名字；空就写"优惠"）。
     * byUserId 是谁做的：是人的话先过 requireManualHolder（别人给的折扣要能动）。没有手动折扣的单什么都不做。抹零不动。
     * 调用前这张单已经锁住
     */
    public void clearManual(BarOrderDO order, Long byUserId, String replacedBy) {
        int rate = rateOf(order);
        int reduce = nz(order.getReduceAmount());
        if (rate == 100 && reduce == 0) {
            return;
        }
        if (byUserId != null) {
            requireManualHolder(order);
        }
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, order.getId())
                .set(BarOrderDO::getDiscountRate, 100)
                .set(BarOrderDO::getReduceAmount, 0)
                .set(BarOrderDO::getRateBy, null)
                .set(BarOrderDO::getReduceBy, null)
                .set(BarOrderDO::getManualFloor, null));
        order.setDiscountRate(100);
        order.setReduceAmount(0);
        order.setRateBy(null);
        order.setReduceBy(null);
        order.setManualFloor(null);
        discountLogService.log(order.getId(), BarOrderDiscountLogDO.ACTION_REPLACE, BarDiscountLogService.manualText(rate, reduce),
                replacedBy == null || replacedBy.isBlank() ? "优惠" : replacedBy, byUserId);
    }

    /** 清掉预设优惠的几栏（含 applied_promos）和每样酒的 promoOff（库里和 order 对象里都清），不记 */
    private void clearPromoFields(BarOrderDO order) {
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, order.getId())
                .set(BarOrderDO::getPromoId, null)
                .set(BarOrderDO::getPromoName, null)
                .set(BarOrderDO::getPromoRule, null)
                .set(BarOrderDO::getAppliedPromos, null)
                .set(BarOrderDO::getPromoBy, null)
                .set(BarOrderDO::getPromoOff, 0));
        itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, order.getId())
                .ne(BarOrderItemDO::getPromoOff, 0)
                .set(BarOrderItemDO::getPromoOff, 0));
        order.setPromoId(null);
        order.setPromoName(null);
        order.setPromoRule(null);
        order.setAppliedPromos(null);
        order.setPromoBy(null);
        order.setPromoOff(0);
    }

    /**
     * 退单后减免自动降（规矩见类开头）：手动折扣打完折再减免不能低于"N × manualFloor ÷ 100"（往上取整到分），
     * 超了把减免降到正好够（最少到 0），记一条（系统做的）。manualFloor 是 10（不限）或空的不降；只降减免，折扣不动。
     * 回降了没有。调用前这张单已经锁住，order 里的合计、套餐部分是改完之后的
     */
    private boolean autoLower(BarOrderDO order) {
        Integer floor = order.getManualFloor();
        int reduce = nz(order.getReduceAmount());
        if (floor == null || floor <= BarPositionDO.FLOOR_ANY || reduce <= 0) {
            return false;
        }
        int normal = Math.max(0, nz(order.getTotalAmount()) - nz(order.getGrouponAmount()) - nz(order.getMemberPriceOff()));
        int afterRate = BarGrouponMath.afterRate(normal, rateOf(order));
        long min = ((long) normal * floor + 99) / 100;
        if ((long) afterRate - reduce >= min) {
            return false;
        }
        int lowered = (int) Math.max(0L, afterRate - min);
        if (lowered >= reduce) {
            return false;
        }
        boolean none = lowered == 0 && rateOf(order) == 100;
        LambdaUpdateWrapper<BarOrderDO> update = new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, order.getId())
                .set(BarOrderDO::getReduceAmount, lowered);
        if (lowered == 0) {
            update.set(BarOrderDO::getReduceBy, null);
            order.setReduceBy(null);
        }
        if (none) {
            update.set(BarOrderDO::getManualFloor, null);
            order.setManualFloor(null);
        }
        orderMapper.update(null, update);
        order.setReduceAmount(lowered);
        discountLogService.log(order.getId(), BarOrderDiscountLogDO.ACTION_AUTO_LOWER,
                BarDiscountLogService.reduceText(reduce), BarDiscountLogService.reduceText(lowered), null);
        return true;
    }

    // ========== 收款 ==========

    /**
     * 收一笔钱：现金当场算收到；微信、支付宝先记成"等待支付"，等客人扫码付了才算。返回这笔收款的编号。
     * 团购券（4）不走这里，报"请点「团购券」来记"（见 payGroupon）。
     * 只收单点部分：最多收单点还差（收款码在出码这一下就查）；单上有套餐还没收券时，超了报"最多收 X 元，双人特调 还没收券"。
     * clearTable：结清并清台。这一笔正好收齐、单子还占着桌时顺手清台；扫码的记在这一笔上，到账时照它办。
     * requestId：操作编号，同一个编号只收一次（见类开头）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long pay(Long orderId, Integer method, Integer amount, String remark, boolean clearTable, String requestId) {
        return pay(orderId, method, null, amount, remark, clearTable, requestId, null, null);
    }

    /** 1.3.0 Slice 3：支持显式传入 payMethodId（含自定义线下方式 legacyMethod=90） */
    @Transactional(rollbackFor = Exception.class)
    public Long pay(Long orderId, Integer method, Long payMethodId, Integer amount, String remark, boolean clearTable, String requestId) {
        return pay(orderId, method, payMethodId, amount, remark, clearTable, requestId, null, null);
    }

    /** 1.1.0 L3 rc3 P1-1：金额遮罩模式下微信/支付宝全额亮码收款，在订单锁内直接读取服务端 quote.normalDue，客户端零接触真实金额 */
    @Transactional(rollbackFor = Exception.class)
    public Long payFullOnline(Long orderId, Integer method, String remark, boolean clearTable, String requestId) {
        if (!Integer.valueOf(BarPaymentDO.METHOD_WECHAT).equals(method) && !Integer.valueOf(BarPaymentDO.METHOD_ALIPAY).equals(method)) {
            throw exception(PAY_METHOD_INVALID);
        }
        BarOrderDO order = lockOrder(orderId);
        String rid = normRid(requestId);
        if (rid != null) {
            BarPaymentDO done = paymentMapper.selectOne(BarPaymentDO::getRequestId, rid);
            if (done != null) {
                if (done.getOrderId().equals(orderId) && Objects.equals(done.getMethod(), method)) {
                    return done.getId();
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        requireOpen(order);
        Quote q = quote(order);
        if (q.getRemaining() <= 0) {
            throw exception(PAY_NOTHING_TO_PAY);
        }
        if (q.getNormalDue() <= 0) {
            throw normalTooMuch(order, q);
        }
        return pay(orderId, method, q.getNormalDue(), remark, clearTable, requestId, null);
    }

    /**
     * 0.6.0 会员卡扣卡：跟收现金一样当场算收到，记成一笔方式 5 的收款，卡里的钱由 BarMemberHook（BarMemberService）在同一个事务里扣。
     * 只收单点部分、最多收到单点还差，规矩跟 pay 一样；余额不够由 BarMemberHook 报错，整笔不成。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long payMember(Long orderId, Long cardId, Integer amount, boolean clearTable, String requestId) {
        return payMember(orderId, cardId, amount, clearTable, requestId, null);
    }

    /** 0.7.4 P1-5：带防重后验码钩子的会员扣卡（同 requestId 网络重试直接原样返回，不会因验证码已消费而误报错） */
    @Transactional(rollbackFor = Exception.class)
    public Long payMember(Long orderId, Long cardId, Integer amount, boolean clearTable, String requestId, Runnable verifyBeforeNewPay) {
        return payMember(orderId, cardId, amount, clearTable, requestId, verifyBeforeNewPay, null, null);
    }

    /** 1.5.0 #3/#4：会员扣卡支持手填 (fromPrincipal, fromGift) 并在幂等重放时同步核对拆扣指纹 */
    @Transactional(rollbackFor = Exception.class)
    public Long payMember(Long orderId, Long cardId, Integer amount, boolean clearTable, String requestId, Runnable verifyBeforeNewPay,
                          Integer fromPrincipal, Integer fromGift) {
        if (cardId == null) {
            throw exception(PAY_METHOD_INVALID);
        }
        return pay(orderId, BarPaymentDO.METHOD_MEMBER, null, amount, null, clearTable, requestId, cardId, verifyBeforeNewPay, fromPrincipal, fromGift);
    }

    /**
     * 0.8.0 #13 按单/按品会员卡扣款（支持全额扣清该单标「会员卡已付」，也支持自定义填写部分金额扣卡留余款继续付）：
     * 全程 KEEP_OPEN=true，不默认清台。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long payMemberItems(Long orderId, Long cardId, Integer amount, List<Long> itemIds, String requestId, Runnable verifyBeforeNewPay) {
        return payMemberItems(orderId, cardId, amount, itemIds, requestId, verifyBeforeNewPay, null, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public Long payMemberItems(Long orderId, Long cardId, Integer amount, List<Long> itemIds, String requestId, Runnable verifyBeforeNewPay,
                               Integer fromPrincipal, Integer fromGift) {
        if (cardId == null) {
            throw exception(PAY_METHOD_INVALID);
        }
        BarOrderDO order = lockOrder(orderId);
        if (itemIds == null || itemIds.isEmpty()) {
            throw exception(SPLIT_ITEMS_EMPTY);
        }
        List<Long> ids = itemIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (ids.isEmpty()) {
            throw exception(SPLIT_ITEMS_EMPTY);
        }
        String mark = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
        String rid = normRid(requestId);
        BarMemberHook hook = memberHook();
        if (rid != null) {
            BarPaymentDO done = paymentMapper.selectOne(BarPaymentDO::getRequestId, rid);
            if (done != null) {
                if (done.getOrderId().equals(orderId)
                        && Objects.equals(done.getMethod(), BarPaymentDO.METHOD_MEMBER)
                        && Objects.equals(done.getMemberCardId(), cardId)
                        && mark.equals(done.getMarkItems())
                        && (amount == null || Objects.equals(done.getAmount(), amount))
                        && matchesMemberSplitReplay(done, fromPrincipal, fromGift, hook)) {
                    return done.getId();
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        requireOpen(order);
        requireItemsNotPending(orderId, ids);
        if (hook == null) {
            throw exception(PAY_METHOD_INVALID);
        }
        if (order.getMemberPriceCardId() != null && !order.getMemberPriceCardId().equals(cardId)) {
            throw exception(MEMBER_POLICY_EXCEEDED, "本单已绑定其他会员卡享会员价，请使用同一张卡扣款或先取消会员价");
        }
        int sum = 0;
        List<BarOrderItemDO> pickedItems = new ArrayList<>(ids.size());
        for (Long id : ids) {
            BarOrderItemDO item = itemMapper.selectById(id);
            int charge = item == null ? 0 : nz(item.getQuantity()) - nz(item.getVoidQuantity()) - nz(item.getGiftQuantity());
            if (item == null || !orderId.equals(item.getOrderId()) || BarOrderItemDO.kindOf(item.getKind()) != BarOrderItemDO.KIND_NORMAL
                    || Boolean.TRUE.equals(item.getPaidMark()) || charge <= 0) {
                throw exception(SPLIT_ITEMS_INVALID);
            }
            if (BarMemberPricingService.clampPolicy(item.getMemberPayPolicy()) == BarOrderItemDO.MEMBER_PAY_FORBIDDEN) {
                throw exception(MEMBER_POLICY_EXCEEDED, "「" + item.getProductName() + "」禁止使用会员卡支付");
            }
            pickedItems.add(item);
            // P0-2b + 0.9.6 #7 + 1.0.5 Batch 4A：按品扣款精准扣减预设优惠与会员价优惠
            sum += Boolean.TRUE.equals(item.getSwapDiffPending())
                    ? nz(item.getSwapDiffAmount())
                    : Math.max(0, nz(item.getUnitPrice()) * charge - nz(item.getPromoOff()) - nz(item.getMemberPriceOff()));
        }
        // 1.4.0 #4（Carbon P2-1）：复台已结批次（settled_mark=1）禁止参与会员卡按品分账，杜绝并发/直调写脏 paid_mark
        Set<Long> pickedBatchIds = pickedItems.stream()
                .map(BarOrderItemDO::getBatchId).filter(Objects::nonNull).collect(Collectors.toSet());
        if (!pickedBatchIds.isEmpty()) {
            for (BarOrderBatchDO b : batchMapper.selectBatchIds(pickedBatchIds)) {
                if (b != null && Boolean.TRUE.equals(b.getSettledMark())) {
                    throw exception(SPLIT_ITEMS_INVALID);
                }
            }
        }
        Quote q = quote(order);
        requireNoIntersectingSplitPay(orderId, ids);
        int alreadyBatch = batchAlreadyPaid(orderId, mark);
        int batchRemain = Math.max(0, sum - alreadyBatch);
        int dueCap = Math.min(batchRemain, q.getNormalDue());
        if (dueCap <= 0) {
            throw exception(SPLIT_NOTHING_DUE);
        }
        int payAmt = amount == null ? dueCap : amount;
        if (payAmt <= 0 || payAmt > dueCap) {
            throw exception(PAY_DISCOUNT_INVALID, "扣卡金额须大于 0 且不超过本笔待付");
        }
        // Carbon P0-6：严守全局锁序 bar_order -> bar_shift -> bar_member_card -> 核销一次性验证码，彻底杜绝 AB-BA 死锁与验证码烧毁
        BarShiftLock.Held held = shiftLock.hold("收款");
        BarMemberHook.CardBalance bal = hook.lockCardBalance(cardId);
        if (bal.status() != cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO.STATUS_ON) {
            throw exception(MEMBER_CARD_OFF);
        }
        // Carbon P1-2 + Helium P1-2：按未缩放原始选集桶 + 本批实扣(pBatch,gBatch) + 本批非卡实付 与整单约束联合求解，彻底消除顺序误拒
        BarMemberPricingService.Buckets selBuckets = memberPricingService.computeItemSelectionBuckets(pickedItems);
        int[] batchMemUsed = batchMemberSpendSplit(orderId, mark, hook);
        int selNonCard = Math.max(0, alreadyBatch - batchMemUsed[0] - batchMemUsed[1]);
        BarMemberPricingService.Buckets orderBuckets = memberPricingService.computeOrderBuckets(order, q);
        int[] usedOrder = hook.spendSplitOf(orderId);
        BarMemberPricingService.CardPayPlan selPlan = BarMemberPricingService.solveJointCardPay(
                selBuckets, batchMemUsed[0], batchMemUsed[1], selNonCard,
                orderBuckets, usedOrder[0], usedOrder[1],
                bal.principal(), bal.gift(), dueCap, payAmt,
                bal.deductMode(), fromPrincipal, fromGift);
        if (!selPlan.valid()) {
            throw selPlan.balanceLow()
                    ? exception(MEMBER_BALANCE_LOW, yuan(bal.total()))
                    : exception(MEMBER_POLICY_EXCEEDED, selPlan.rejectReason());
        }
        Long paymentId;
        KEEP_OPEN.set(true);
        PRE_HELD_SHIFT.set(held);
        ITEM_MEMBER_SPLIT.set(new int[]{selPlan.fromPrincipal(), selPlan.fromGift()});
        try {
            paymentId = pay(orderId, BarPaymentDO.METHOD_MEMBER, null, payAmt, null, false, rid, cardId, verifyBeforeNewPay);
        } finally {
            ITEM_MEMBER_SPLIT.remove();
            PRE_HELD_SHIFT.remove();
            KEEP_OPEN.remove();
        }
        // 无论全额或部分扣卡均记录 markItems，确保 paidMethodsByItem 准确保留「会员卡」渠道且后续余款不重收；
        // 仅当本批全额付清（payAmt == dueCap）时才把商品标 paidMark = true
        BarPaymentDO upd = new BarPaymentDO();
        upd.setId(paymentId);
        upd.setMarkItems(mark);
        paymentMapper.updateById(upd);
        if (payAmt == dueCap) {
            markPaidItems(mark);
        }
        return paymentId;
    }

    private BarMemberHook memberHook() {
        return applicationContext.getBeansOfType(BarMemberHook.class).values().stream().findFirst().orElse(null);
    }

    /** 0.6.8 支付通道的退款钩子（BarPayChannelService）：用到的时候才去找，启动时不接好，免得核心和通道绕成一个圈 */
    private BarPayChannelHook channelHook() {
        return applicationContext.getBeansOfType(BarPayChannelHook.class).values().stream().findFirst().orElse(null);
    }

    private Long pay(Long orderId, Integer method, Integer amount, String remark, boolean clearTable, String requestId, Long memberCardId) {
        return pay(orderId, method, null, amount, remark, clearTable, requestId, memberCardId, null);
    }

    private Long pay(Long orderId, Integer method, Long payMethodId, Integer amount, String remark, boolean clearTable, String requestId, Long memberCardId, Runnable verifyBeforeNewPay) {
        return pay(orderId, method, payMethodId, amount, remark, clearTable, requestId, memberCardId, verifyBeforeNewPay, null, null);
    }

    private Long pay(Long orderId, Integer method, Long payMethodId, Integer amount, String remark, boolean clearTable, String requestId, Long memberCardId, Runnable verifyBeforeNewPay,
                     Integer reqFromPrincipal, Integer reqFromGift) {
        String rid = normRid(requestId);
        // 锁单是第一件事。不限状态：上一次可能已经收齐结清了，重试要原样返回
        BarOrderDO order = lockOrder(orderId);
        if (rid != null) {
            BarPaymentDO done = paymentMapper.selectOne(BarPaymentDO::getRequestId, rid);
            if (done != null) {
                boolean cardOk = !Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(done.getMethod())
                        || (Objects.equals(done.getMemberCardId(), memberCardId)
                        && matchesMemberSplitReplay(done, reqFromPrincipal, reqFromGift, memberHook()));
                boolean pmOk = (payMethodId != null || Integer.valueOf(BarPaymentDO.METHOD_CUSTOM).equals(done.getMethod()))
                        ? Objects.equals(done.getPayMethodId(), payMethodId)
                        : sameMethod(done.getMethod(), method);
                if (done.getOrderId().equals(orderId) && done.getAmount().equals(amount) && pmOk && cardOk) {
                    return done.getId();
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        requireOpen(order);
        // P0-1：按品付款（KEEP_OPEN，含客人扫码自付、跨桌赠酒）由 payItems 精准拦待审行，这里不误杀客人付自己新点的酒
        if (!Boolean.TRUE.equals(KEEP_OPEN.get())) {
            requireNoPendingVoid(orderId);
        }
        if (Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(method)) {
            throw exception(GROUPON_USE_PANEL);
        }
        // 1.3.0 Slice 3：解除硬编码 method∈[1,3]，按当前端（真通道已扣款回调 vs 客人扫码端 vs 收银台）解析 bar_pay_method
        cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMethodDO pm;
        if (Boolean.TRUE.equals(CHANNEL_PAID_CTX.get())) {
            pm = payMethodService.findByLegacy(method, null);
            if (pm == null) {
                throw exception(PAY_METHOD_INVALID);
            }
        } else if (Boolean.TRUE.equals(SCAN_ORDER_CTX.get())) {
            pm = payMethodService.resolveForScanOrder(method, payMethodId);
        } else {
            pm = payMethodService.resolveForPosOrder(method, payMethodId);
        }
        int resolvedMethod = pm.getLegacyMethod() == null ? BarPaymentDO.METHOD_CUSTOM : pm.getLegacyMethod();
        boolean member = resolvedMethod == BarPaymentDO.METHOD_MEMBER;
        if (member && memberCardId == null) {
            throw exception(PAY_METHOD_INVALID);
        }
        BarMemberHook memberHook = member ? memberHook() : null;
        if (member && memberHook == null) {
            throw exception(PAY_METHOD_INVALID);
        }
        if (hasPending(orderId)) {
            throw exception(PAY_HAS_PENDING);
        }
        Quote q = quote(order);
        if (q.getRemaining() <= 0) {
            throw exception(PAY_NOTHING_TO_PAY);
        }
        if (amount == null || amount <= 0 || amount > q.getNormalDue()) {
            throw normalTooMuch(order, q);
        }
        boolean scan = isScan(resolvedMethod);
        // Carbon P0-6：钱当场到账（含会员卡/现金/自定义线下方式）必须先按住班次（bar_shift FOR SHARE），再锁 bar_member_card（FOR UPDATE），
        // 最后核销一次性短信验证码，严守全仓 bar_order -> bar_shift -> bar_member_card 锁序，防死锁重试烧毁验证码
        BarShiftLock.Held held = null;
        if (!scan) {
            held = PRE_HELD_SHIFT.get();
            if (held == null) {
                held = shiftLock.hold("收款");
            }
        }
        // 1.0.5 Batch 4A（4A 混单 4 桶会员卡扣款）：在消费验证码与落收款前锁卡并完成 4 桶整数求解
        int memberFromPrincipal = 0;
        int memberFromGift = 0;
        if (member) {
            int[] preSplit = ITEM_MEMBER_SPLIT.get();
            if (preSplit != null) {
                memberFromPrincipal = preSplit[0];
                memberFromGift = preSplit[1];
            } else {
                if (order.getMemberPriceCardId() != null && !order.getMemberPriceCardId().equals(memberCardId)) {
                    throw exception(MEMBER_POLICY_EXCEEDED, "本单已绑定其他会员卡享会员价，请使用同一张卡扣款或先取消会员价");
                }
                BarMemberHook.CardBalance bal = memberHook.lockCardBalance(memberCardId);
                if (bal.status() != cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO.STATUS_ON) {
                    throw exception(MEMBER_CARD_OFF);
                }
                BarMemberPricingService.Buckets buckets = memberPricingService.computeOrderBuckets(order, q);
                int[] used = memberHook.spendSplitOf(orderId);
                BarMemberPricingService.CardPayPlan plan = BarMemberPricingService.solveCardPay(
                        buckets, used[0], used[1], bal.principal(), bal.gift(), q.getNormalDue(), amount,
                        bal.deductMode(), reqFromPrincipal, reqFromGift);
                if (!plan.valid()) {
                    throw plan.balanceLow()
                            ? exception(MEMBER_BALANCE_LOW, yuan(bal.total()))
                            : exception(MEMBER_POLICY_EXCEEDED, plan.rejectReason());
                }
                memberFromPrincipal = plan.fromPrincipal();
                memberFromGift = plan.fromGift();
            }
        }
        // 所有前置锁与校验通过、确认非重试且可入账后，再校验并消费一次性验证码（P1-5 + Carbon P0-6）
        if (verifyBeforeNewPay != null) {
            verifyBeforeNewPay.run();
        }
        BarPaymentDO payment = new BarPaymentDO();
        payment.setOrderId(orderId);
        payment.setMethod(resolvedMethod);
        payment.setPayMethodId(pm.getId());
        payment.setPayMethodName(pm.getName());
        payment.setCountInRev(member ? Boolean.FALSE : !Boolean.FALSE.equals(pm.getCountInRev()));
        payment.setPerfRatio(pm.getPerfRatio() == null ? 100 : pm.getPerfRatio());
        payment.setAmount(amount);
        payment.setStatus(scan ? BarPaymentDO.STATUS_PENDING : BarPaymentDO.STATUS_RECEIVED);
        String cleanRemark = remark == null || remark.isBlank() ? null : remark.trim();
        if (DEPOSIT_REMARK.equals(cleanRemark)) {
            cleanRemark = "收款";
        }
        payment.setRemark(cleanRemark);
        // 扫码的"结清并清台"只管这一笔，记在这一笔上；现金/自定义当场就办了，不用记
        payment.setClearTable(scan && clearTable);
        payment.setReceivedBy(SecurityFrameworkUtils.getLoginUserId());
        payment.setRequestId(rid);
        payment.setMemberCardId(member ? memberCardId : null);
        if (!scan) {
            payment.setPaidAt(LocalDateTime.now());
            payment.setShiftId(held.id());
            payment.setBizDate(held.bizDate());
        }
        try {
            paymentMapper.insert(payment);
        } catch (DuplicateKeyException e) {
            throw exception(REQUEST_ID_REUSED);
        }
        if (member) {
            // 卡里的钱在同一个事务里按 4A 求解结果精确拆扣本金/赠金
            memberHook.deductSplit(memberCardId, memberFromPrincipal, memberFromGift, payment, payment.getShiftId(), payment.getBizDate());
        }
        if (!scan) {
            received(order, amount, clearTable);
        }
        return payment.getId();
    }

    /**
     * 记团购券（结账页的"团购券"）。一张券记一笔，返回第一张那一笔的编号。规矩见类开头"团购券"。
     * type：1 套餐（itemId 是单上哪一行套餐）2 代金券（grouponId 是哪个代金券）3 手填（platform 平台，amount 一共多少，分）。
     * count：几张，1 到 20，不传是 1。codes：券码，选填，最多 count 个，第 k 张配排好序的第 k 个。
     * clearTable：这一下正好收齐、单子还占着桌时顺手清台（结清并清台）。requestId：操作编号，同一个编号只记一次（只写在第一张上）。
     * 不看任何权限，记在现在登录的人名下
     */
    @Transactional(rollbackFor = Exception.class)
    public Long payGroupon(Long orderId, Integer type, Long itemId, Long grouponId, Integer platform, Integer count,
                           Integer amount, List<String> codes, boolean clearTable, String requestId) {
        // 1. 锁单是第一件事。不限状态：上一次可能已经收齐结清了，重试要原样返回
        BarOrderDO order = lockOrder(orderId);
        int n = count == null ? 1 : count;
        // 2. 防重复：锁单之后的第一次普通读
        if (requestId != null) {
            BarPaymentDO done = paymentMapper.selectOne(BarPaymentDO::getRequestId, requestId);
            if (done != null) {
                if (sameGroupon(done, orderId, type, itemId, grouponId, platform, n, amount)) {
                    return done.getId();
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        // 3. 单子还能收
        requireOpen(order);
        // P0-3a：结账页团购券记账同样拦截待审退品（扫码新增团购套餐 KEEP_OPEN 时精准拦目标套餐行待审）
        if (!Boolean.TRUE.equals(KEEP_OPEN.get())) {
            requireNoPendingVoid(orderId);
        } else if (Integer.valueOf(BarPaymentDO.GROUPON_SET).equals(type) && itemId != null) {
            requireItemsNotPending(orderId, List.of(itemId));
        }
        if (hasPending(orderId)) {
            throw exception(PAY_HAS_PENDING);
        }
        Quote q = quote(order);
        if (q.getRemaining() <= 0) {
            throw exception(PAY_NOTHING_TO_PAY);
        }
        if (n < 1 || n > COUPON_MAX) {
            throw exception(GROUPON_INVALID, "张数 1 到 " + COUPON_MAX + " 张");
        }
        // 4. 按记法核对，算出每一张记多少
        CouponPlan plan;
        if (Integer.valueOf(BarPaymentDO.GROUPON_SET).equals(type)) {
            plan = planSet(order, q, itemId, n);
        } else if (Integer.valueOf(BarPaymentDO.GROUPON_VOUCHER).equals(type)) {
            plan = planVoucher(order, q, grouponId, n);
        } else if (Integer.valueOf(BarPaymentDO.GROUPON_MANUAL).equals(type)) {
            plan = planManual(order, q, platform, amount, n);
        } else {
            throw exception(GROUPON_INVALID, "没有这种记法");
        }
        // 1.3.0 Slice 3：按平台（1 美团券 / 2 抖音券）强校验独立开关并冻结支付方式快照
        cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMethodDO grouponPm = payMethodService.resolveForGroupon(plan.platform());
        // 5. 券码：洗过、查过重复，按字排好（两张桌同时记同一批码时插的先后一样，不会互相卡死）
        List<String> clean = cleanCodes(codes, n);
        for (String code : clean) {
            BarPaymentDO used = couponQuery.findActiveCode(code);
            if (used != null) {
                throw codeUsed(code, used);
            }
        }
        // 6. 做成了：按住班次（没班自动开一班），记下这几张属于哪一班、哪个营业日
        BarShiftLock.Held held = shiftLock.hold("收款");
        // 7. 一张一笔
        Long me = SecurityFrameworkUtils.getLoginUserId();
        LocalDateTime now = LocalDateTime.now();
        Long firstId = null;
        int sum = 0;
        for (int k = 0; k < n; k++) {
            int each = plan.amounts()[k];
            BarPaymentDO p = new BarPaymentDO();
            p.setOrderId(orderId);
            p.setMethod(BarPaymentDO.METHOD_GROUPON);
            p.setPayMethodId(grouponPm.getId());
            p.setPayMethodName(grouponPm.getName());
            p.setCountInRev(!Boolean.FALSE.equals(grouponPm.getCountInRev()));
            p.setPerfRatio(grouponPm.getPerfRatio() == null ? 100 : grouponPm.getPerfRatio());
            p.setGrouponType(plan.type());
            p.setGrouponPlatform(plan.platform());
            p.setGrouponId(plan.grouponId());
            p.setGrouponItemId(plan.itemId());
            p.setGrouponName(plan.name());
            p.setGrouponBatchId(firstId);
            if (plan.type() == BarPaymentDO.GROUPON_VOUCHER) {
                p.setCouponFace(plan.face());
                // 新记的代金券先按售价放着，下面 BarVoucherFit 再按单子算它抵多少
                p.setCouponOffset(each);
            }
            p.setCouponCode(k < clean.size() ? clean.get(k) : null);
            p.setCouponActive(BarPaymentDO.COUPON_ACTIVE);
            p.setAmount(each);
            p.setStatus(BarPaymentDO.STATUS_RECEIVED);
            // 团购券当场就办了，"结清并清台"不用记在这一笔上
            p.setClearTable(false);
            p.setReceivedBy(me);
            p.setPaidAt(now);
            p.setShiftId(held.id());
            p.setBizDate(held.bizDate());
            // 操作编号有唯一索引，只写在第一张上
            p.setRequestId(k == 0 ? requestId : null);
            try {
                paymentMapper.insert(p);
            } catch (DuplicateKeyException e) {
                if (p.getCouponCode() != null && isCouponKey(e)) {
                    throw codeClash(p.getCouponCode());
                }
                throw exception(REQUEST_ID_REUSED);
            }
            if (k == 0) {
                firstId = p.getId();
                // 同一次记的几张都连到第一张上，第一张自己也写（插的时候还不知道自己的编号）
                BarPaymentDO first = new BarPaymentDO();
                first.setId(firstId);
                first.setGrouponBatchId(firstId);
                paymentMapper.updateById(first);
            }
            sum = Math.addExact(sum, each);
        }
        // 8. 订单：已收加上去；套餐券另记"套餐券收了多少"（数据库和 order 都改）
        int paid = Math.addExact(nz(order.getPaidAmount()), sum);
        LambdaUpdateWrapper<BarOrderDO> update = new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, orderId)
                .set(BarOrderDO::getPaidAmount, paid);
        if (plan.type() == BarPaymentDO.GROUPON_SET) {
            int setPaid = Math.addExact(nz(order.getGrouponPaid()), sum);
            update.set(BarOrderDO::getGrouponPaid, setPaid);
            order.setGrouponPaid(setPaid);
        }
        orderMapper.update(null, update);
        order.setPaidAmount(paid);
        // 9. 代金券：单上每张抵多少、团购优惠跟着算。单点还差不够新记的售价时，先记的那几张往回缩给它让地方
        if (plan.type() == BarPaymentDO.GROUPON_VOUCHER) {
            voucherFit.fitAfterRecord(order);
        }
        // 0.9.11 Bug#2：一旦有团购券核销入账，永久停止本单未结批次自动取消倒计时
        stopPrepayCountdown(orderId);
        // 0.9.6 #4 团购券核销后：若所在先付后出票未结批次已全部付清/核清，立即释放出吧台票
        releasePrepayBatches(order);
        // 1.3.0 Slice 6A：团购券核销触发收银台验券单（事务提交后异步执行）
        if (firstId != null) {
            String platLabel = Integer.valueOf(2).equals(plan.platform()) ? "抖音团购券" : "美团团购券";
            String firstCode = clean.isEmpty() ? "" : BarPrinterService.maskCode(clean.get(0));
            printerService.dispatchVerifyAfterCommit(order, firstId, "groupon:" + firstId,
                    platLabel, plan.name(), count, sum, firstCode);
        }
        // 10. 收齐了就结清（1.5.3 #1：未开自动清台时不自动离桌，含拼台场景）
        if (!Boolean.TRUE.equals(KEEP_OPEN.get())) {
            closeIfDone(order, clearTable, false);
        }
        return firstId;
    }

    /** 0.7.2 #6 桌台内团购扫码核销：核销后保留在座继续消费，不直接结清关单 */
    @Transactional(rollbackFor = Exception.class)
    public Long payGrouponKeepOpen(Long orderId, Integer type, Long itemId, Long grouponId, Integer platform, Integer count,
                                   Integer amount, List<String> codes, String requestId) {
        KEEP_OPEN.set(true);
        try {
            return payGroupon(orderId, type, itemId, grouponId, platform, count, amount, codes, false, requestId);
        } finally {
            KEEP_OPEN.remove();
        }
    }

    /**
     * 模拟"客人已经扫码付了"。只有本机开发和体验环境能用；接上真的支付通道之后，这一步由通道的到账通知来做。
     * method：客人用的是微信还是支付宝（1、2），收款码那一屏选的；接上真支付以后由通道告诉
     */
    public void fakeConfirm(Long paymentId, Integer method) {
        if (!fakePay) {
            throw exception(PAY_FAKE_DISABLED);
        }
        confirmReceived(paymentId, method, null);
    }

    /**
     * 一笔等待支付的扫码收款到账了：改成已收，记下班次、营业日，已收加上去，收齐了结清。"确认到账"只有这一条路：
     * - 模拟到账（上面的 fakeConfirm，先查开关）；
     * - 0.6.8 支付通道的到账通知、主动查单（BarPayChannelService，调之前已经验过签、核过金额、认过是哪家店）。
     * 别的地方不要调：这里不查"钱是不是真的到了"，那是调用的人的事。
     * afterInTx：入账成功之后、同一个事务里再做的事（通道那边把流水标成已到账）；它抛错，入账跟着回滚。只许写数据库。
     * 调用时不能已经在事务里：里面要先在事务外查出单号，再开事务、第一件事锁单（见类开头）
     */
    public void confirmReceived(Long paymentId, Integer method, Runnable afterInTx) {
        Long orderId = requirePayment(paymentId).getOrderId();
        transactionTemplate.executeWithoutResult(tx -> {
            BarOrderDO order = lockOpenOrder(orderId);
            BarPaymentDO payment = requirePayment(paymentId);
            if (payment.getStatus() != BarPaymentDO.STATUS_PENDING) {
                throw exception(PAYMENT_NOT_PENDING);
            }
            // 没班时自动开的班，开班人记出码的人：接上真支付以后，到账通知里没有登录的人
            BarShiftLock.Held held = shiftLock.hold("到账", payment.getReceivedBy());
            BarPaymentDO update = new BarPaymentDO();
            update.setId(paymentId);
            update.setStatus(BarPaymentDO.STATUS_RECEIVED);
            update.setPaidAt(LocalDateTime.now());
            update.setShiftId(held.id());
            update.setBizDate(held.bizDate());
            if (method != null && isScan(method)) {
                update.setMethod(method);
                if (!method.equals(payment.getMethod())) {
                    cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMethodDO switchedPm = payMethodService.findByLegacy(method, null);
                    if (switchedPm != null) {
                        update.setPayMethodId(switchedPm.getId());
                        update.setPayMethodName(switchedPm.getName());
                        update.setCountInRev(!Boolean.FALSE.equals(switchedPm.getCountInRev()));
                        update.setPerfRatio(switchedPm.getPerfRatio() == null ? 100 : switchedPm.getPerfRatio());
                    }
                }
            }
            paymentMapper.updateById(update);
            // 6.2 按品分账：到账了，把这一笔付的那几行标成已付
            markPaidItems(payment.getMarkItems());
            if (payment.getMarkItems() != null) {
                KEEP_OPEN.set(true);
            }
            try {
                received(order, payment.getAmount(), Boolean.TRUE.equals(payment.getClearTable()));
            } finally {
                KEEP_OPEN.remove();
            }
            if (afterInTx != null) {
                afterInTx.run();
            }
        });
    }

    /**
     * 等客人扫码付的那一笔，点开或关掉"结清并清台"（只管这一笔，不带到下一笔）：到账、正好收齐时照它清台。
     * 收款码那一屏上点的，出码以后才点也行；这一笔还在等支付才改得了（客人刚付了、单子刚结清的，报错，页面刷新）。不碰班次
     */
    public void setPendingClear(Long paymentId, boolean clearTable) {
        Long orderId = requirePayment(paymentId).getOrderId();
        transactionTemplate.executeWithoutResult(tx -> {
            // 锁单是第一件事：跟到账排好队，到账那一刻读到的就是改完的
            lockOpenOrder(orderId);
            BarPaymentDO payment = requirePayment(paymentId);
            if (payment.getStatus() != BarPaymentDO.STATUS_PENDING) {
                throw exception(PAYMENT_NOT_PENDING);
            }
            BarPaymentDO update = new BarPaymentDO();
            update.setId(paymentId);
            update.setClearTable(clearTable);
            paymentMapper.updateById(update);
        });
    }

    /** 出了收款码客人没付，取消这一笔。在通道下过单的先在事务外让通道关单（通道说已付就转入账、不取消）。不碰班次 */
    public void cancelPending(Long paymentId) {
        BarPaymentDO asked = requirePayment(paymentId);
        if (isScan(asked.getMethod())) {
            BarPayChannelHook hook = channelHook();
            if (hook != null) {
                hook.beforeCancel(asked);
            }
        }
        Long orderId = asked.getOrderId();
        cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
            transactionTemplate.executeWithoutResult(tx -> {
                lockOpenOrder(orderId);
                BarPaymentDO payment = requirePayment(paymentId);
                if (payment.getStatus() != BarPaymentDO.STATUS_PENDING) {
                    throw exception(PAYMENT_NOT_PENDING);
                }
                BarPaymentDO update = new BarPaymentDO();
                update.setId(paymentId);
                update.setStatus(BarPaymentDO.STATUS_CANCELED);
                paymentMapper.updateById(update);
            });
            return null;
        });
    }

    /** 1.0.0 Batch 1：通道已确认关单（CLOSED）后的本地待付单原子取消（不重复调通道 close；非待付状态静默跳过） */
    public boolean cancelPendingAfterChannelClosed(Long paymentId) {
        BarPaymentDO asked = paymentId == null ? null : paymentMapper.selectById(paymentId);
        if (asked == null || asked.getStatus() != BarPaymentDO.STATUS_PENDING) {
            return false;
        }
        Long orderId = asked.getOrderId();
        return Boolean.TRUE.equals(cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() ->
                transactionTemplate.execute(tx -> {
                    BarOrderDO order = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                            .eq(BarOrderDO::getId, orderId).last("FOR UPDATE"));
                    if (order == null || order.getStatus() != BarOrderDO.STATUS_OPEN) {
                        return false;
                    }
                    BarPaymentDO payment = paymentMapper.selectById(paymentId);
                    if (payment == null || payment.getStatus() != BarPaymentDO.STATUS_PENDING) {
                        return false;
                    }
                    BarPaymentDO update = new BarPaymentDO();
                    update.setId(paymentId);
                    update.setStatus(BarPaymentDO.STATUS_CANCELED);
                    paymentMapper.updateById(update);
                    return true;
                })));
    }

    /**
     * 不差钱了，点结清：应收是 0 的单（比如全免了），反结账中改到正好的单。
     * 单点多收着报"多收了 X 元，先退款"；有套餐还没收券报"双人特调 还没收券"；还差钱报"还差 X 元没收"。clearTable：结清并清台
     */
    @Transactional(rollbackFor = Exception.class)
    public void settle(Long orderId, boolean clearTable) {
        BarOrderDO order = lockOpenOrder(orderId);
        requireNoPendingVoid(orderId);
        if (hasPending(orderId)) {
            throw exception(PAY_HAS_PENDING);
        }
        Quote q = quote(order);
        if (q.getNormalDue() < 0) {
            throw exception(PAY_OVERPAID, yuan(-q.getNormalDue()));
        }
        if (q.getSetDue() > 0) {
            throw exception(GROUPON_SET_PENDING, pendingSetName(orderId));
        }
        if (q.getRemaining() > 0) {
            throw exception(PAY_NOT_SETTLED, yuan(q.getRemaining()));
        }
        requireNotOnlyOpenGift(order, q);
        if (clearTable && order.getOpenKey() != null) {
            if (itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                            .eq(BarOrderItemDO::getOrderId, orderId)
                            .eq(BarOrderItemDO::getSwapDiffPending, true))
                    .stream().anyMatch(it -> nz(it.getQuantity()) - nz(it.getVoidQuantity()) > 0)) {
                throw exception(SWAP_DIFF_PENDING_LOCKED);
            }
            if (cashCallService != null && cashCallService.calledOrderIds().contains(orderId)) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                        .invalidParamException("当前有待收现金呼叫，请先处理后再清台");
            }
            // Carbon P1-R1：与 clearOrder 保持同源门禁，关闭「有后结账订单允许清台/撤台」时同桌存在未结后结账兄弟单禁止清台
            if (!shopSettingService.postpayAllowCancel()
                    && orderService.hasSiblingUnpaidPostpayOnTable(order.getTableId(), orderId)) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                        .invalidParamException("当前桌台存在未结后结账订单，门店参数不允许清台");
            }
            if (!BarSettleService.inReopen(order) && order.getSitId() != null && order.getTableId() != null) {
                long sameTableOtherOpen = orderMapper.selectCount(new LambdaQueryWrapperX<BarOrderDO>()
                        .eq(BarOrderDO::getTableId, order.getTableId())
                        .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN)
                        .isNotNull(BarOrderDO::getOpenKey)
                        .ne(BarOrderDO::getId, orderId));
                if (sameTableOtherOpen == 0 && minSpendService.groupShortfall(order) > 0) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                            .invalidParamException("整桌低消差额未补齐");
                }
            }
        }
        close(order, clearTable);
    }

    /**
     * 1.0.4 #1 → 1.5.0 #10（K2 分支 A）：判断进行中订单是否可直接走 settle() 正式结清清台。
     * 严格排除：
     * - 反结账编辑中的订单（inReopen）；
     * - 含预订定金的订单（depositAmount > 0，防预订定金抵扣低消或消费刚好等于定金时被强结没收余款）；
     * - 低消补差未满足（minDiff != 0）、多收待退（normalDue < 0）或团购未核券（setDue > 0）的单。
     * 放行 3 类正式结清分支：
     * ① 已收款 / 团购抵扣 / 签单归零；
     * ② 全额门店代金券 / 折扣 / 减免 / 预设优惠 / 会员价 / 抹零归零；
     * ③ 纯手动赠品 / 纯会员商品券 0 元桌（hasNonOpenGiftLive == true && q.getTotal() == 0，走 settle() 保库存 XS 与赠酒/出品报表完整）。
     */
    public boolean isFullyPaidReadyToClear(BarOrderDO order, Quote q) {
        return isFullyPaidReadyToClear(order, q, false);
    }

    public boolean isFullyPaidReadyToClear(BarOrderDO order, Quote q, boolean hasNonOpenGiftLive) {
        if (order == null || !Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(order.getStatus()) || q == null) {
            return false;
        }
        if (BarSettleService.inReopen(order)) {
            return false;
        }
        if (q.getNormalDue() != 0 || q.getSetDue() != 0 || q.getRemaining() != 0) {
            return false;
        }
        if (q.getMinDiff() != 0 || nz(order.getDepositAmount()) > 0) {
            return false;
        }
        if (q.getTotal() > 0) {
            return q.getPaid() > 0 || q.getGrouponOff() > 0 || q.getCredit() > 0
                    || q.getVoucherOff() > 0 || q.getDiscount() > 0 || q.getReduceAmount() > 0
                    || q.getPromoOff() > 0 || q.getMemberPriceOff() > 0
                    || q.getAutoWipeOff() > 0 || q.isWipeZero();
        }
        return hasNonOpenGiftLive && q.getTotal() == 0;
    }

    /**
     * 0.6.7 兜底（Gemini 验收）：单上除了开台例送什么都没有、一分钱没收没签的单，不能结清成一张 0 元的正式单
     * （不然看板和交班单的单数 +1、客单价被拉低）。这种单直接撤台（BarOrderService.cancelOrder 会把例送随单清掉）。
     * 只拦这一种，别的 0 元结清照旧放行：
     * - 反结账中的单（改到正好再结清）；
     * - 单上有过别的明细的：点了酒全退了、全送了、全免了（哪怕现在一份都不剩）；
     * - 收过钱、收过定金、签过单的（爽约没收定金那种只有钱的单在这里）；
     * - 一条明细都没有的空单（没有例送）：原来就能结，照旧。
     * 调用前这张单已经锁住
     */
    private void requireNotOnlyOpenGift(BarOrderDO order, Quote q) {
        if (BarSettleService.inReopen(order) || q.getPayable() != 0 || q.getPaid() != 0 || q.getCredit() != 0
                || nz(order.getPaidAmount()) != 0) {
            return;
        }
        List<BarOrderItemDO> rows = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, order.getId()).select(BarOrderItemDO::getId, BarOrderItemDO::getOpenGift));
        if (!rows.isEmpty() && rows.stream().allMatch(r -> Boolean.TRUE.equals(r.getOpenGift()))) {
            throw exception(PAY_SETTLE_ONLY_OPEN_GIFT);
        }
    }

    // ========== 退款 ==========

    /**
     * 退一笔已经收到的钱，返回这笔退款的编号。
     * 现金：把钱还给客人，这里记一笔，可以只退一部分。
     * 团购券：只能整张退（一笔就是一张，退的金额必须等于这一笔），退了的券码以后能再记；记得去美团经营宝、抖音来客撤销。
     * 微信、支付宝：现在是模拟的（只在本机开发），可以只退一部分。接上支付通道之后，这里要先调通道的退款，通道说退成功了才记
     *   （0.6.8 钩子已经立好：BarPayChannelHook，开事务之前调通道、记上之后把通道流水标成了结；现在只有模拟通道会走到）。
     *   注意：结账的接口碰上死锁会整个从头再做（BarRetryOnDeadlock），通道的退款一旦放进这个事务，重做时通道会被要求再退一次。
     *   所以调通道时拿 requestId 当退款单号（通道认出是同一次，不会退两次），或者挪到事务提交之后再调，见 BarRetryOnDeadlock 第 2 条。
     * 没结清的单（含反结账中）：收错改回，不扣业绩、不分杯（带了杯报 REFUND_ITEMS_NOT_SETTLED）；套餐券退了这份套餐变回没收券，
     * 单上的代金券跟着重算。
     * 已结清的单退的款挂在这张单最后一次结清上（从那次结清的业绩、提成里扣），应收、团购优惠不动。requestId：操作编号，同一个编号只退一次
     * （同一笔收款、同样的金额、同样勾的杯才算同一次）。
     * lines：结清后的按杯退，勾了哪几杯（明细编号、几杯）；prorate：结清后的按比例。两样都不带的当按比例。规矩见类开头"退款"。
     * 已结清的单按杯退、退套餐券，写之前先问增值模块（存了酒的要先在存酒里作废，见类开头"存了酒以后退钱"）
     */
    public Long refund(Long paymentId, Integer amount, String reason, String requestId,
                       List<BarShareService.Line> lines, Boolean prorate) {
        return refund(paymentId, amount, reason, requestId, lines, prorate, null);
    }

    /**
     * 退款的全貌（0.6.9 起，"先校后退"）。prep 平常不带（传空）：
     * 1. 这笔钱不是支付通道收的（现金、团购券、会员卡、点"模拟客人已扫码"到账的）：跟以前一样，一个事务做完。
     * 2. 是支付通道收的，分三步，调通道那一步不在任何数据库事务里（线程上开着事务直接拒，PAY_CHANNEL_IN_TX）：
     *    a. 先校（{@link #checkRefundable}，只读、不加锁）：下面事务里会拦的业务核对，在这里原样先做一遍（是同一段代码）。
     *       拦下了就到此为止，通道一次都不调。这个操作编号已经退过记过的，直接回上次那一笔。
     *    b. 调通道退款（BarPayChannelHook.beforeRefund：登记退款流水 → 通道 → 标"通道已退"）。通道没退成，本地一分不动。
     *    c. 本地记账：开事务、锁单，把 a 的核对照样再做一遍（两个人同时动同一张单时的第二道），记上退款，同一个事务里把通道流水标成了结。
     *    a 过了、c 又被拦的空子还在（a 和 c 之间别人动了这张单），压不到零：这时钱通道已经退了、本地没记，
     *    通道流水停在"通道已退等本地记账"，原因写在流水上、打一条错误日志（BarPayChannelHook.refundNotRecorded），
     *    /bar/pay/channel-txns 看得到；把拦住的原因处理掉、按同样的金额再退一次就接着记，不会再调通道、不会多退。
     * prep 带了的两种（退款连着别的本地改动一起做，见 {@link #refundWithLocal}）：通道那一步调用的人已经在事务外面做完了，
     * 这里只做 c；或者是"空跑"（只走一遍本地、事后整个回滚，不碰通道流水）。
     */
    public Long refund(Long paymentId, Integer amount, String reason, String requestId,
                       List<BarShareService.Line> lines, Boolean prorate, RefundPrep prep) {
        return refund(paymentId, amount, reason, requestId, lines, prorate, prep, null);
    }

    public Long refund(Long paymentId, Integer amount, String reason, String requestId,
                       List<BarShareService.Line> lines, Boolean prorate, RefundPrep prep, Boolean principalFirst) {
        BarPaymentDO asked = requirePayment(paymentId);
        Long orderId = asked.getOrderId();
        boolean byItem = lines != null && !lines.isEmpty();
        if (prep == null) {
            prep = prepareRefund(asked, amount, reason, requestId, lines);
        } else if (!paymentId.equals(prep.paymentId()) || !Objects.equals(amount, prep.amount())) {
            throw new IllegalArgumentException("退款的凭条跟这一笔对不上");
        }
        if (prep != null && prep.doneId() != null) {
            return prep.doneId();
        }
        // 通道收的钱（凭条不是空的）：上面已经让通道退了，或者这是一次空跑
        boolean viaChannel = prep != null;
        BarPayChannelHook.Ticket channelTicket = prep == null ? null : prep.ticket();
        RefundPrep made = prep;
        // 自己开的事务（外面没有套着别的事务）：没记成时事务已经回滚完，可以马上把"通道已退、本地没记上"记下来；
        // 外面套着事务的由开那个事务的人在它结束以后记（refundWithLocal）
        boolean ownTx = !TransactionSynchronizationManager.isActualTransactionActive();
        try {
            return cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> transactionTemplate.execute(tx -> {
                // 锁单是第一件事。不限状态：结清的单也能退
                BarOrderDO order = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                        .eq(BarOrderDO::getId, orderId).last("FOR UPDATE"));
                if (order == null) {
                    throw exception(REFUND_ORDER_INVALID);
                }
                // 操作编号、单子和收款的状态、能退多少、按杯退值多少、存着的酒：全在这里面（锁住以后的第二道）
                // Helium P1-3：channelTicket != null 表示外部微信/支付宝真钱已退，本地落账绝不可再因 allowChannelRefund 开关回滚丢账
                RefundCheck c = checkRefundable(order, paymentId, amount, requestId, lines, viaChannel, channelTicket != null);
                if (c.doneId() != null) {
                    return c.doneId();
                }
                boolean settled = c.settled();
                boolean coupon = c.coupon();
                BarPaymentDO payment = c.payment();
                BarOrderSettleDO settle = c.settle();
                BarShareService.Replay replay = c.replay();
                Map<Long, Integer> parts = c.parts();
                // 钱真的退出去了：按住班次（没班自动开一班），记下属于哪一班、哪个营业日
                BarShiftLock.Held held = shiftLock.hold("退款");
                // 1.6.0 L3 Carbon P1-1：若为结清后退款且非外部通道已退落账，拿班次锁后二次校验防并发日结 Write Skew
                if (settled && channelTicket == null && !Boolean.TRUE.equals(SKIP_WINE_CHECK_AFTER_CHANNEL.get())) {
                    LocalDate orderBiz = orderService.orderConsumptionBizDate(order, settleService.listByOrder(orderId));
                    if (orderBiz != null && held.bizDate() != null && orderBiz.isBefore(held.bizDate())) {
                        throw exception(ORDER_HISTORY_REFUND_FORBIDDEN);
                    }
                }
                // 这一笔记上退了多少；团购券同时标成"不再有效"，同一个码以后能再记（改成空要用 set，updateById 不写空值）
                paymentMapper.update(null, new LambdaUpdateWrapper<BarPaymentDO>()
                        .eq(BarPaymentDO::getId, paymentId)
                        .set(BarPaymentDO::getRefundedAmount, Math.addExact(payment.getRefundedAmount(), amount))
                        .set(coupon, BarPaymentDO::getCouponActive, null));
                // 订单：退回去的加上；退的是套餐券，"套餐券收了多少"减回去（结清的单只是记账，不再拿它算还差）
                int refunded = Math.addExact(nz(order.getRefundAmount()), amount);
                LambdaUpdateWrapper<BarOrderDO> orderUpdate = new LambdaUpdateWrapper<BarOrderDO>()
                        .eq(BarOrderDO::getId, orderId)
                        .set(BarOrderDO::getRefundAmount, refunded);
                if (coupon && Integer.valueOf(BarPaymentDO.GROUPON_SET).equals(payment.getGrouponType())) {
                    int setPaid = Math.max(0, nz(order.getGrouponPaid()) - amount);
                    orderUpdate.set(BarOrderDO::getGrouponPaid, setPaid);
                    order.setGrouponPaid(setPaid);
                }
                // 6.2 退的是预订定金那一笔：单上"定金带进来多少"跟着减（它一直等于定金还留在这张单里的那部分）
                if (DEPOSIT_REMARK.equals(payment.getRemark()) && nz(order.getDepositAmount()) > 0) {
                    int deposit = Math.max(0, nz(order.getDepositAmount()) - amount);
                    orderUpdate.set(BarOrderDO::getDepositAmount, deposit);
                    order.setDepositAmount(deposit);
                }
                orderMapper.update(null, orderUpdate);
                order.setRefundAmount(refunded);
                BarRefundDO refund = new BarRefundDO();
                refund.setOrderId(orderId);
                refund.setPaymentId(paymentId);
                refund.setMethod(payment.getMethod());
                refund.setPayMethodId(payment.getPayMethodId());
                refund.setPayMethodName(payment.getPayMethodName());
                refund.setCountInRev(payment.getCountInRev() == null ? Boolean.TRUE : payment.getCountInRev());
                refund.setPerfRatio(payment.getPerfRatio() == null ? 100 : payment.getPerfRatio());
                refund.setAmount(amount);
                refund.setReason(reason.trim());
                refund.setAfterSettle(settled);
                refund.setSettleId(settle == null ? null : settle.getId());
                // 结清之后的退款：按杯还是按比例（两样都不带的当按比例）；结清前的是空
                refund.setShareMode(settled ? (byItem ? BarRefundDO.SHARE_BY_ITEM : BarRefundDO.SHARE_PRORATE) : null);
                refund.setRefundedBy(SecurityFrameworkUtils.getLoginUserId());
                refund.setRefundedAt(LocalDateTime.now());
                refund.setShiftId(held.id());
                refund.setBizDate(held.bizDate());
                refund.setRequestId(requestId);
                try {
                    refundMapper.insert(refund);
                } catch (DuplicateKeyException e) {
                    throw exception(REQUEST_ID_REUSED);
                }
                // 0.6.8 通道收的钱：把通道那条退款流水标成了结、记下是这一笔退款（同一个事务，只写数据库）。空跑的没有凭条，不碰
                if (channelTicket != null) {
                    channelHook().afterRefundRecorded(channelTicket, refund.getId());
                }
                // 0.6.0 & 1.0.5 Batch 4A & 1.5.0 #4（Helium P1-2 + Carbon P0-2）：扣卡退款原路退回卡里；
                // 结清前支持显式 principalFirst 或在等比/优先本金/优先赠金三候选间自动破局，彻底消除退 B1/B2 品项时的退卡死锁，并写入 refTxnId=refund.id
                if (Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(payment.getMethod())) {
                    BarMemberHook memberHook = memberHook();
                    if (memberHook != null) {
                        BarMemberHook.GiveBackMode gbMode = BarMemberHook.GiveBackMode.PROPORTIONAL;
                        if (!settled) {
                            if (Boolean.TRUE.equals(principalFirst)) {
                                gbMode = BarMemberHook.GiveBackMode.PRINCIPAL_FIRST;
                            } else if (principalFirst == null) {
                                int[] used = memberHook.spendSplitOf(orderId);
                                int[] payLeft = memberHook.spendSplitOfPayments(List.of(payment.getId()));
                                BarMemberPricingService.Buckets curB = memberPricingService.computeOrderBuckets(order, quote(order));
                                int[] defSplit = memberHook.previewGiveBackSplit(payment.getId(), amount);
                                int pDef;
                                int gDef;
                                if (defSplit != null && defSplit.length >= 2 && defSplit[0] >= 0 && defSplit[1] >= 0) {
                                    pDef = defSplit[0];
                                    gDef = defSplit[1];
                                } else {
                                    gDef = Math.min(Math.max(0, payLeft[1]), amount);
                                    pDef = amount - gDef;
                                }
                                int pAlt = Math.min(Math.max(0, payLeft[0]), amount);
                                int gAltP = amount - pAlt;
                                int gAlt = Math.min(Math.max(0, payLeft[1]), amount);
                                int pAltG = amount - gAlt;
                                boolean defOk = BarMemberPricingService.checkBucketInvariants(curB, used[0] - pDef, used[1] - gDef);
                                boolean pOk = BarMemberPricingService.checkBucketInvariants(curB, used[0] - pAlt, used[1] - gAltP);
                                boolean gOk = BarMemberPricingService.checkBucketInvariants(curB, used[0] - pAltG, used[1] - gAlt);
                                if (!defOk) {
                                    if (pOk && !gOk) {
                                        gbMode = BarMemberHook.GiveBackMode.PRINCIPAL_FIRST;
                                    } else if (gOk && !pOk) {
                                        gbMode = BarMemberHook.GiveBackMode.GIFT_FIRST;
                                    } else if (pOk && gOk) {
                                        gbMode = used[1] > curB.maxG() && used[0] <= curB.maxP()
                                                ? BarMemberHook.GiveBackMode.GIFT_FIRST
                                                : BarMemberHook.GiveBackMode.PRINCIPAL_FIRST;
                                    } else if (used[0] > curB.maxP() && pAlt > pDef) {
                                        gbMode = BarMemberHook.GiveBackMode.PRINCIPAL_FIRST;
                                    } else if (used[1] > curB.maxG() && gAlt > gDef) {
                                        gbMode = BarMemberHook.GiveBackMode.GIFT_FIRST;
                                    }
                                }
                            }
                        }
                        memberHook.giveBack(payment, amount, gbMode, refund.getId(), held.id(), held.bizDate());
                    }
                }
                // 按杯退：退款金额按勾的这几样各自的值摊开（上面算好的 parts），每样酒记一条，记下点单人（扣谁的业绩）
                if (byItem) {
                    for (BarShareService.Line line : lines) {
                        BarShareService.ItemShare x = replay.split().byKey().get(line.itemId());
                        BarRefundItemDO row = new BarRefundItemDO();
                        row.setRefundId(refund.getId());
                        row.setOrderId(orderId);
                        row.setSettleId(settle.getId());
                        row.setItemId(line.itemId());
                        row.setProductId(x.productId() == null ? 0L : x.productId());
                        row.setProductName(x.productName() == null ? "" : x.productName());
                        row.setOrderedBy(x.userId() == BarShareService.SELF_ORDER ? null : x.userId());
                        row.setQuantity(line.quantity());
                        row.setAmount(parts.getOrDefault(line.itemId(), 0));
                        refundItemMapper.insert(row);
                    }
                }
                // 没结清的单：仅当该笔按品分账收款已全额退清且同批 markItems 净实收归零时，重置对应明细 paidMark=false（避免部分退款误清同批其余仍有效杯的已付标记）；
                // 单点部分空出来了（或者少了一张代金券），单上的代金券跟着重算。结清的单不动（团购优惠跟应收一起定死）
                if (!settled) {
                    boolean fullyRefunded = Math.addExact(payment.getRefundedAmount(), amount) >= payment.getAmount();
                    if (fullyRefunded && payment.getMarkItems() != null && !payment.getMarkItems().isBlank()) {
                        // 1.0.8 必改 15：按商品 ID 交集逐个核实已无任何剩余有效收款后再清 paidMark=false，杜绝交叉分账误清标记
                        Set<Long> stillCovered = activeMarkedItemIds(orderId);
                        List<Long> toUnmark = parseMarkItemIds(payment.getMarkItems()).stream()
                                .filter(id -> !stillCovered.contains(id)).toList();
                        if (!toUnmark.isEmpty()) {
                            itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                                    .eq(BarOrderItemDO::getOrderId, orderId)
                                    .in(BarOrderItemDO::getId, toUnmark)
                                    .set(BarOrderItemDO::getPaidMark, false));
                        }
                    }
                    voucherFit.fit(order);
                    syncAutoWipeInTx(order);
                    // 1.4.0 #4（K1 + Helium P0-1）：反结账/进行中撤款导致整单重新产生欠款时，复位批次 settled_mark=0
                    if (quote(order).getRemaining() > 0) {
                        batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                                .eq(BarOrderBatchDO::getOrderId, orderId)
                                .eq(BarOrderBatchDO::getSettledMark, true)
                                .set(BarOrderBatchDO::getSettledMark, false));
                    }
                }
                opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_REFUND,
                        refund.getId(), "退款 ¥" + yuan(amount) + "（" + order.getTableNo() + " 桌 · " + reason.trim() + "）");
                return refund.getId();
            }));
        } catch (RuntimeException e) {
            if (ownTx) {
                refundNotRecorded(made, e);
            }
            throw e;
        }
    }

    /**
     * 退款的业务核对（0.6.9 从 refund 的事务里原样搬出来的，一个字没加没减）：只读，不写任何东西。
     * 用在两处，所以两处查的一定是同一套：
     * - 通道收的钱，调通道之前的"先校"（order 是普通读出来的，不加锁）；
     * - 记账的事务里，锁单之后（order 是锁住的那一行，读到的是最新的）。
     * 回"这个操作编号已经退过了"（doneId 是上次那一笔），或者核对过了、记账要用的几样东西。拦下就抛错。
     * viaChannel：这笔钱是不是通道收的、通道那一步有人管了（不是的话，扫码的钱只有开着模拟到账的环境能退）
     */
    private RefundCheck checkRefundable(BarOrderDO order, Long paymentId, Integer amount, String requestId,
                                        List<BarShareService.Line> lines, boolean viaChannel) {
        return checkRefundable(order, paymentId, amount, requestId, lines, viaChannel, false);
    }

    private RefundCheck checkRefundable(BarOrderDO order, Long paymentId, Integer amount, String requestId,
                                        List<BarShareService.Line> lines, boolean viaChannel, boolean channelAlreadyRefunded) {
        Long orderId = order.getId();
        boolean byItem = lines != null && !lines.isEmpty();
        // 操作编号放在锁单之后的第一次普通读去查
        if (requestId != null) {
            BarRefundDO done = refundMapper.selectOne(BarRefundDO::getRequestId, requestId);
            if (done != null) {
                if (done.getPaymentId().equals(paymentId) && done.getAmount().equals(amount) && sameLines(done, lines)) {
                    return new RefundCheck(done.getId(), false, false, null, null, null, null);
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        if (order.getStatus() != BarOrderDO.STATUS_OPEN && order.getStatus() != BarOrderDO.STATUS_PAID) {
            throw exception(REFUND_ORDER_INVALID);
        }
        boolean settled = order.getStatus() == BarOrderDO.STATUS_PAID;
        if (!settled && hasPending(orderId)) {
            throw exception(PAY_HAS_PENDING);
        }
        // 结清前的退款是"收错了改回来"，不扣业绩、不分杯
        if (!settled && byItem) {
            throw exception(REFUND_ITEMS_NOT_SETTLED);
        }
        BarPaymentDO payment = requirePayment(paymentId);
        if (payment.getStatus() != BarPaymentDO.STATUS_RECEIVED) {
            throw exception(REFUND_PAYMENT_NOT_RECEIVED);
        }
        // 1.1.0 Batch 1 + 1.3.0 Slice 3（Helium P0-3 / P1-6）：仅在通道出款前校验门店退款开关与单支付方式 allow_refund；
        // 外部真钱已退（channelAlreadyRefunded=true 或 refundAllLocal 设置的 SKIP_WINE_CHECK_AFTER_CHANNEL）严禁回滚本地入账
        boolean skipRefundSwitch = channelAlreadyRefunded || Boolean.TRUE.equals(SKIP_WINE_CHECK_AFTER_CHANNEL.get());
        if (!skipRefundSwitch) {
            // 1.6.0 L3 Helium P0-4 / Carbon P0-2 & Helium P1-A：此处做无锁快速拦截（事务内权威校验位于 shiftLock.hold 之后的 held.bizDate()，彻底杜绝无班 Gap S ↔ EOD Lock 死锁）
            if (settled && orderService.isHistoricalOrder(order, null)) {
                throw exception(ORDER_HISTORY_REFUND_FORBIDDEN);
            }
            // 1.6.0 L3 P0-1 / P1-2：含已回款挂账的订单严禁在未反审撤销挂账回款前执行单笔或整单退款
            if (settled && hasRepaidCredit(orderId)) {
                throw exception(CREDIT_REPAID_ORDER_LOCKED);
            }
            payMethodService.requireRefundAllowed(payment);
            if (isScan(payment.getMethod()) && !shopSettingService.allowChannelRefund()) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("门店参数已关闭微信/支付宝原路退款");
            }
        }
        // 扫码收的钱：通道收的由通道那一步去退；不是通道收的，只有开着模拟到账的环境能退（钱只是本地记一笔）
        if (isScan(payment.getMethod()) && !fakePay && !viaChannel) {
            throw exception(REFUND_CHANNEL_NOT_READY);
        }
        int max = payment.getAmount() - payment.getRefundedAmount();
        if (amount == null || amount <= 0 || amount > max) {
            throw exception(REFUND_AMOUNT_INVALID, yuan(max));
        }
        boolean coupon = Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(payment.getMethod());
        // 团购券只能整张退：这一笔一分没退过，退的就是这一笔的全部
        if (coupon && (nz(payment.getRefundedAmount()) != 0 || !amount.equals(payment.getAmount()))) {
            throw exception(GROUPON_REFUND_WHOLE, yuan(payment.getAmount()));
        }
        // 结清之后才退的：挂在这张单最后一次没被冲掉的结清上
        BarOrderSettleDO settle = settled ? settleService.latestSettle(orderId) : null;
        // 按杯退：核对勾的杯，算这几杯值多少，退的钱不能比它多；退款按这几杯各自的值摊开（分毫不差）
        BarShareService.Replay replay = null;
        Map<Long, Integer> parts = null;
        BarShareService.Replay wineReplay = null;
        Map<Long, Integer> wineParts = null;
        if (byItem) {
            // 套餐券付的是套餐那一行，不分杯（套餐要退：反结账、退券、退单）；没有结清记录的老单也不能分杯
            if (settle == null || (coupon && Integer.valueOf(BarPaymentDO.GROUPON_SET).equals(payment.getGrouponType()))) {
                throw exception(REFUND_ITEMS_INVALID);
            }
            replay = shareService.replayOf(settle);
            Map<Long, Integer> values = BarShareService.lineValues(settle, replay, lines);
            int worth = values.values().stream().mapToInt(Integer::intValue).sum();
            if (amount > worth) {
                throw exception(REFUND_ITEMS_TOO_MUCH, yuan(worth));
            }
            parts = BarShareService.allocate(amount, values);
        } else if (settled && settle != null && !(coupon && Integer.valueOf(BarPaymentDO.GROUPON_SET).equals(payment.getGrouponType()))) {
            // 1.0.8 必改 14（P0）：按比例退款严格调用同源二级分摊 previewProrate 预演本笔落到各单点/套餐行的退款额，
            // 只要退后任一行净实收归零必须过存酒钩子；wineReplay / wineParts 仅作局部变量传入 checkRefund，保持 RefundCheck 语义纯净
            wineReplay = shareService.replayOf(settle);
            wineParts = wineReplay.previewProrate(amount);
        }
        // 已结清的单：按杯退、按比例退把任意一行净实收退光、退套餐券那一份下面的杯，均须先问增值模块（存酒须先作废）
        if (settled && !Boolean.TRUE.equals(SKIP_WINE_CHECK_AFTER_CHANNEL.get())) {
            checkRefund(order, payment, replay != null ? replay : wineReplay, lines, parts != null ? parts : wineParts);
        }
        return new RefundCheck(null, settled, coupon, payment, settle, replay, parts);
    }

    /** checkRefundable 的结果。doneId 不是空：这个操作编号已经退过了，别的几栏都没有 */
    private record RefundCheck(Long doneId, boolean settled, boolean coupon, BarPaymentDO payment, BarOrderSettleDO settle,
                               BarShareService.Replay replay, Map<Long, Integer> parts) {
    }

    /**
     * 通道收的钱退款时，事务外面那两步（先校、调通道）做完交出来的凭条。不是通道收的没有凭条（空）。
     * doneId：这个操作编号已经退过记过了，直接回它；ticket：通道那边的退款流水；dry：空跑（见 refundWithLocal），不碰通道
     */
    public record RefundPrep(Long paymentId, Integer amount, Long doneId, BarPayChannelHook.Ticket ticket, boolean dry) {
    }

    /**
     * 先校后退的前两步：这笔钱是通道收的，就先只读核对一遍、再让通道退；不是通道收的回空。在事务外面调（线程上开着事务直接拒）。
     */
    private RefundPrep prepareRefund(BarPaymentDO asked, Integer amount, String reason, String requestId,
                                     List<BarShareService.Line> lines) {
        BarPayChannelHook hook = isScan(asked.getMethod()) ? channelHook() : null;
        if (hook == null || !hook.viaChannel(asked.getId())) {
            return null;
        }
        // 严禁在事务里（拿着锁）调通道
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw exception(PAY_CHANNEL_IN_TX);
        }
        RefundCheck c = precheckRefund(asked, amount, reason, requestId, lines);
        if (c.doneId() != null) {
            return new RefundPrep(asked.getId(), amount, c.doneId(), null, false);
        }
        BarPayChannelHook.Ticket ticket = hook.beforeRefund(asked, amount, requestId, reason);
        if (ticket == null) {
            // 核对的时候还是通道收的，转眼不是了（不该发生）：不能只记本地
            throw exception(PAY_CHANNEL_REFUND_RETRY);
        }
        return new RefundPrep(asked.getId(), amount, null, ticket, false);
    }

    /** 通道收的钱退款之前的只读核对：原因（后面要落库的，最多 50 个字）加 checkRefundable 那一套。不加锁、不写 */
    private RefundCheck precheckRefund(BarPaymentDO asked, Integer amount, String reason, String requestId,
                                       List<BarShareService.Line> lines) {
        if (reason == null || reason.isBlank() || reason.trim().length() > REASON_MAX) {
            throw exception(PAY_CHANNEL_REFUND_REASON);
        }
        BarOrderDO peek = orderMapper.selectById(asked.getOrderId());
        if (peek == null) {
            throw exception(REFUND_ORDER_INVALID);
        }
        return checkRefundable(peek, asked.getId(), amount, requestId, lines, true);
    }

    /** 通道已经退了、本地没记上：交给通道那边记下来（错误日志、流水上的说明）。凭条是空的、空跑的、没登记流水的都不用管 */
    private void refundNotRecorded(RefundPrep prep, RuntimeException e) {
        if (prep == null || prep.dry() || prep.ticket() == null || prep.ticket().txnId() == null) {
            return;
        }
        BarPayChannelHook hook = channelHook();
        if (hook != null) {
            hook.refundNotRecorded(prep.ticket(), e);
        }
    }

    /**
     * 退款连着别的本地改动一起做、要么都成要么都不成的（退一行已付的酒：钱退回去 + 这一行退掉；邻桌婉拒赠酒）。
     * local 是本地那个事务里要做的事（由这里开事务）：里面调 refund(…, prep) 把收到的 prep 原样传进去，再做别的。
     * - 这笔钱不是通道收的（或者没有要退的钱）：跟以前一样，开一个事务把 local 做完（prep 是空）。
     * - 是通道收的：① 先把 local 整个空跑一遍（prep.dry，做完整个回滚）：本地会拦的在这里就拦下了，通道一次都不调；
     *   ② 事务外面先校、调通道退款；③ 再真做一遍 local。③ 没成：钱通道已经退了，流水停在"通道已退等本地记账"，记错误日志，
     *   再点一次（金额一样）接着做。空跑会短暂锁一下这张单、做完就回滚放开，调通道的时候什么锁都不拿。
     *   （BarRetryOnDeadlock 的规矩保证了这些事务里只写数据库，所以空跑、回滚不会留下别的东西。）
     */
    public <T> T refundWithLocal(Long paymentId, Integer amount, String reason,
                                 java.util.function.Function<RefundPrep, T> local) {
        return refundWithLocal(paymentId, amount, reason, null, null, local);
    }

    public <T> T refundWithLocal(Long paymentId, Integer amount, String reason, String requestId, Runnable beforeChannel,
                                 java.util.function.Function<RefundPrep, T> local) {
        BarPaymentDO asked = paymentId == null || amount == null || amount <= 0 ? null : requirePayment(paymentId);
        BarPayChannelHook hook = asked != null && isScan(asked.getMethod()) ? channelHook() : null;
        if (hook == null || !hook.viaChannel(asked.getId())) {
            return cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                    () -> transactionTemplate.execute(tx -> local.apply(null)));
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw exception(PAY_CHANNEL_IN_TX);
        }
        RefundPrep dry = new RefundPrep(paymentId, amount, null, null, true);
        cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> transactionTemplate.execute(tx -> {
            tx.setRollbackOnly();
            return local.apply(dry);
        }));
        if (beforeChannel != null) {
            beforeChannel.run();
        }
        RefundPrep prep = prepareRefund(asked, amount, reason, requestId, null);
        try {
            return cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(
                    () -> transactionTemplate.execute(tx -> local.apply(prep)));
        } catch (RuntimeException e) {
            refundNotRecorded(prep, e);
            throw e;
        }
    }

    /** 不分杯的退款（整改 D 之前的写法，结清后的当按比例） */
    public Long refund(Long paymentId, Integer amount, String reason, String requestId) {
        return refund(paymentId, amount, reason, requestId, null, null);
    }

    /**
     * 防重复时算不算同一次退款的勾杯：上一次按杯退的，勾的杯（明细编号、几杯）要一模一样；上一次不是按杯退的，这一次也不能带杯。
     * done 是那个操作编号的那一笔退款
     */
    private boolean sameLines(BarRefundDO done, List<BarShareService.Line> lines) {
        Map<Long, Integer> want = new HashMap<>();
        if (lines != null) {
            for (BarShareService.Line line : lines) {
                if (line == null || line.itemId() == null || line.quantity() == null || want.put(line.itemId(), line.quantity()) != null) {
                    return false;
                }
            }
        }
        if (!Integer.valueOf(BarRefundDO.SHARE_BY_ITEM).equals(done.getShareMode())) {
            return want.isEmpty();
        }
        Map<Long, Integer> had = new HashMap<>();
        for (BarRefundItemDO row : refundItemMapper.selectList(BarRefundItemDO::getRefundId, done.getId())) {
            had.merge(row.getItemId(), nz(row.getQuantity()), Integer::sum);
        }
        return had.equals(want);
    }

    /**
     * 已结清的单退款之前，问一下增值模块能不能退（BarVoidCheckHook.beforeRefund，现在只有存酒；规矩见类开头"存了酒以后退钱"）。
     * 告诉它这一次从单上拿掉了哪几杯：
     * - 按杯退（replay、lines、parts 都有）：勾到的每样单点酒新拿掉几杯 = 这一笔退完以后杯账上钱按杯退满的杯 − 退之前的
     *   （parts 是这一笔摊到每样酒上的钱；只退了一部分的那杯不算，补偿不拦；以前退过一部分、这一笔接着退满了的这时才算）；
     * - 退套餐券：一张券一份套餐，那一份下面的每一杯拿掉"每份几杯"（set_qty），setName 带上套餐名；
     * - 按比例、代金券和手填的券（不带杯）：没有要问的。
     * 调用时这张单已经锁住、操作编号查过了，这次退款还没写任何东西；没有模块要管就不多查
     */
    private void checkRefund(BarOrderDO order, BarPaymentDO payment, BarShareService.Replay replay,
                             List<BarShareService.Line> lines, Map<Long, Integer> parts) {
        Collection<BarVoidCheckHook> hooks = applicationContext.getBeansOfType(BarVoidCheckHook.class).values();
        if (hooks.isEmpty()) {
            return;
        }
        List<BarVoidCheckHook.Cut> cuts = new ArrayList<>();
        String setName = null;
        if (replay != null && parts != null && lines != null && !lines.isEmpty()) {
            Map<Long, BarOrderItemDO> rows = itemMapper.selectList(BarOrderItemDO::getId,
                            lines.stream().map(BarShareService.Line::itemId).toList())
                    .stream().collect(Collectors.toMap(BarOrderItemDO::getId, i -> i, (a, b) -> a));
            for (BarShareService.Line line : lines) {
                BarShareService.ItemShare x = replay.split().byKey().get(line.itemId());
                BarOrderItemDO item = rows.get(line.itemId());
                if (x == null || item == null) {
                    continue;
                }
                int more = replay.takenCupsAfter(x.key(), line.quantity(), parts.getOrDefault(line.itemId(), 0))
                        - replay.takenCups(x.key());
                if (more > 0) {
                    addRefundCuts(order.getId(), item, more, cuts);
                }
            }
        } else if (replay != null && parts != null && !parts.isEmpty()) {
            // 1.0.8 必改 14（P0）：按比例退款（含 refundAll）导致单点/套餐行净实收归零时，同样送入存酒钩子拦截白嫖
            List<Long> candIds = replay.split().items().stream()
                    .filter(x -> x.isNormal() && x.itemId() != null && parts.getOrDefault(x.key(), 0) > 0)
                    .map(BarShareService.ItemShare::itemId).toList();
            if (!candIds.isEmpty()) {
                Map<Long, BarOrderItemDO> rows = itemMapper.selectList(BarOrderItemDO::getId, candIds)
                        .stream().collect(Collectors.toMap(BarOrderItemDO::getId, i -> i, (a, b) -> a));
                for (BarShareService.ItemShare x : replay.split().items()) {
                    if (!x.isNormal() || x.itemId() == null) {
                        continue;
                    }
                    int partAmt = parts.getOrDefault(x.key(), 0);
                    if (partAmt <= 0) {
                        continue;
                    }
                    BarOrderItemDO item = rows.get(x.itemId());
                    if (item == null) {
                        continue;
                    }
                    int more = replay.takenCupsAfter(x.key(), 0, partAmt) - replay.takenCups(x.key());
                    if (more > 0) {
                        addRefundCuts(order.getId(), item, more, cuts);
                    }
                }
            }
        } else if (Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(payment.getMethod())
                && Integer.valueOf(BarPaymentDO.GROUPON_SET).equals(payment.getGrouponType()) && payment.getGrouponItemId() != null) {
            setName = payment.getGrouponName() == null || payment.getGrouponName().isBlank() ? "团购套餐" : payment.getGrouponName();
            for (BarOrderItemDO cup : itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getOrderId, order.getId()).eq(BarOrderItemDO::getParentId, payment.getGrouponItemId()))) {
                int cups = nz(cup.getSetQty());
                if (cups > 0) {
                    cuts.add(new BarVoidCheckHook.Cut(cup, cups));
                }
            }
        }
        if (cuts.isEmpty()) {
            return;
        }
        String name = setName;
        hooks.forEach(hook -> hook.beforeRefund(order, cuts, name));
    }

    private void addRefundCuts(Long orderId, BarOrderItemDO item, int more, List<BarVoidCheckHook.Cut> cuts) {
        if (BarOrderItemDO.isCombo(item)) {
            for (BarOrderItemDO cup : itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getOrderId, orderId)
                    .eq(BarOrderItemDO::getKind, BarOrderItemDO.KIND_IN_SET)
                    .eq(BarOrderItemDO::getParentId, item.getId()))) {
                int cups = Math.multiplyExact(more, nz(cup.getSetQty()));
                if (cups > 0) {
                    cuts.add(new BarVoidCheckHook.Cut(cup, cups));
                }
            }
        } else {
            cuts.add(new BarVoidCheckHook.Cut(item, more));
        }
    }

    public List<BarRefundDO> getRefundList(Long orderId) {
        return refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                .eq(BarRefundDO::getOrderId, orderId).orderByAsc(BarRefundDO::getId));
    }

    /** 某个营业日的退款，晚退的在前 */
    public List<BarRefundDO> getRefundListByDate(LocalDate bizDate) {
        return refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                .eq(BarRefundDO::getBizDate, bizDate)
                .orderByDesc(BarRefundDO::getRefundedAt).orderByDesc(BarRefundDO::getId));
    }

    // ========== 给退单、赠送、预设优惠用的 ==========

    /** 有扫码在等客人付的时候，单上的东西不能动 */
    public void requireNoPending(Long orderId) {
        if (hasPending(orderId)) {
            throw exception(PAY_HAS_PENDING);
        }
    }

    /**
     * 1.1.0 Batch 1 + Helium P0-2 / P1-5：在持有 bar_order FOR UPDATE 锁的事务内按门店自动抹零参数确定性计算并同步 auto_wipe_off。
     * - 收银员手动改过抹零（manualWipeTouched=true）时确保清零；
     * - 已部分收款（normalPaid>0）或反结账中时绝不扩大 auto_wipe_off，但必须向下钳制防 0 元免单与 paid > payable 超收死锁；
     * - 渠道判定优先按订单最新非作废批次是否扫码自点（selfOrder），兼顾店员开台后客人扫码加单与认领后清 selfOpened 场景。
     */
    public void syncAutoWipeInTx(BarOrderDO order) {
        if (order == null || !Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(order.getStatus())) {
            return;
        }
        int curAutoWipe = nz(order.getAutoWipeOff());
        if (Boolean.TRUE.equals(order.getManualWipeTouched())) {
            if (curAutoWipe != 0) {
                orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                        .eq(BarOrderDO::getId, order.getId())
                        .set(BarOrderDO::getAutoWipeOff, 0));
                order.setAutoWipeOff(0);
            }
            return;
        }
        int setPart = nz(order.getGrouponAmount());
        int rawPayable = payable(nz(order.getTotalAmount()), setPart, rateOf(order), nz(order.getReduceAmount()),
                nz(order.getPromoOff()), nz(order.getMemberPriceOff()), Boolean.TRUE.equals(order.getWipeZero()), nz(order.getGrouponOff()));
        int effVoucher = Math.min(Math.max(0, rawPayable - setPart), nz(order.getVoucherDiscountAmount()));
        int baseNormal = Math.max(0, rawPayable - setPart - effVoucher);
        cn.iocoder.yudao.module.bar.dal.dataobject.BarShopSettingDO st = shopSettingService.get();
        boolean scanOn = !Boolean.FALSE.equals(st.getWipeScanEnabled());
        boolean posOn = !Boolean.FALSE.equals(st.getWipePosEnabled());
        boolean isScan = Boolean.TRUE.equals(order.getSelfOpened());
        if (scanOn != posOn && order.getId() != null) {
            // 1.1.0 L3 P2-4：双抹零开关异构时按整单全部有效批次归属判断渠道，纯扫码走扫码、纯收银走收银、混单保持开台来源 selfOpened 稳定不因单轮加酒翻转整单
            List<BarOrderBatchDO> activeBatches = batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                    .eq(BarOrderBatchDO::getOrderId, order.getId())
                    .ne(BarOrderBatchDO::getPrepayCanceled, true));
            if (!activeBatches.isEmpty()) {
                boolean hasScan = activeBatches.stream().anyMatch(b -> Boolean.TRUE.equals(b.getSelfOrder()));
                boolean hasPos = activeBatches.stream().anyMatch(b -> !Boolean.TRUE.equals(b.getSelfOrder()));
                if (hasScan && !hasPos) {
                    isScan = true;
                } else if (!hasScan && hasPos) {
                    isScan = false;
                }
            }
        }
        int candidate = shopSettingService.calcAutoWipeFen(baseNormal, isScan);
        int nextAutoWipe;
        int paidNet = normalPaid(order);
        if (BarSettleService.inReopen(order) || paidNet > 0) {
            int maxSafe = Math.max(0, baseNormal - paidNet);
            nextAutoWipe = Math.min(curAutoWipe, Math.min(candidate, maxSafe));
        } else {
            nextAutoWipe = candidate;
        }
        if (nextAutoWipe != curAutoWipe) {
            orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                    .eq(BarOrderDO::getId, order.getId())
                    .set(BarOrderDO::getAutoWipeOff, nextAutoWipe));
            order.setAutoWipeOff(nextAutoWipe);
        }
    }

    /**
     * 一张单的合计或优惠变了之后（退单、赠送，改优惠、抹零、用和取消预设优惠）要做的四件事：
     * 0. 退单后减免自动降（整改 D，见类开头）：手动减免超出给的人的权限了，降到正好够，记一条。要在代金券重算之前做完。
     * 1. 单上的代金券跟着单子重算抵多少（BarVoucherFit；反结账中也算）。
     * 2. 单点部分不能变成"收多了"：只有代金券的报"代金券收了 X 元，改完单点只有 Y 元，先退券"；
     *    还有现金、扫码、手填的，单上没有套餐报"已经收了 X 元，改完之后应收只有 Y 元"，有套餐报"单点已经收了 X 元，改完只有 Y 元"。
     *    现金、手填收多了要先退款，不拿代金券去顶（见 BarVoucherFit）。
     * 3. 要是正好收齐了，就结清。
     * 反结账中的单只做第 0、1 件：可以先多收着（要先退款才能结清），改到正好也要点"结清"。
     * 调用前这张单必须已经锁住，order 里的合计、套餐部分、折扣、减免、预设优惠、抹零是改完之后的（预设优惠由 totalNotifier 先重算好）。
     */
    public void afterTotalChanged(BarOrderDO order) {
        afterTotalChanged(order, false, false);
    }

    public void afterTotalChanged(BarOrderDO order, boolean preview) {
        afterTotalChanged(order, preview, false);
    }

    /**
     * 同 {@link #afterTotalChanged(BarOrderDO)}。
     * allowOverpaid=true（0.8.0 #5 退品审核通过）：允许退品后出现待退金额（normalDue < 0），由收银员后续在「去退款」面板手工按原渠道退回，不在此处抛异常也不自动结清。
     */
    public void afterTotalChanged(BarOrderDO order, boolean preview, boolean allowOverpaid) {
        afterTotalChanged(order, preview, allowOverpaid, false, true);
    }

    /** 1.5.3 #2（Carbon P1-6）：支持批处理延后自动关单，以及遵循门店 autoClearAfterPay 控制拼台子单是否自动离桌 */
    public void afterTotalChanged(BarOrderDO order, boolean preview, boolean allowOverpaid,
                                  boolean deferClose, boolean autoLeaveSubOnOthers) {
        // 1.0.5 Batch 4A（3A）：任何合计/优惠变化均先同步重算会员价，杜绝漂移
        if (order.getMemberPriceCardId() != null || nz(order.getMemberPriceOff()) > 0) {
            memberPricingService.recalcMemberPrice(order);
        }
        autoLower(order);
        // Carbon P1-1：退品/改优惠后重验本单已核销门店代金券门槛与上限，失格自动退券防凑单套利
        boolean voucherDropped = memberCouponService.recheckVouchersAfterChange(order);
        voucherFit.fit(order);
        if (!preview) {
            syncAutoWipeInTx(order);
        }
        Quote q = quote(order);
        if (BarSettleService.inReopen(order)) {
            requireCreditNotOverpaid(order, q);
            if (!preview && voucherDropped) {
                reconcileOpenSettledMarksInTx(order, true);
            }
            return;
        }
        if (q.getNormalDue() < 0) {
            // L3 Carbon R2 P0-1：无论是否 allowOverpaid，严禁退品/改优惠穿透不可原路退的未回或已回挂账总额
            requireCreditNotOverpaid(order, q);
            if (allowOverpaid) {
                return;
            }
            throw overpaidAfterChange(order, q);
        }
        // 1.0.5 Batch 4A（Helium P0-1 + Carbon P0-1）：只要 normalDue >= 0，无论是否 allowOverpaid 都强校 4 桶不等式，
        // 严禁借退品/换品审批把已扣会员卡额转嫁到 B3 禁卡品或 B1 仅本金品
        requireBucketInvariants(order, q);
        if (q.getRemaining() == 0 && q.getPaid() > 0 && !preview && !allowOverpaid) {
            if (!deferClose) {
                close(order, false, autoLeaveSubOnOthers);
            }
        } else if (!preview && q.getRemaining() > 0) {
            // 1.5.0 Slice 1（Carbon P0-2 路径 A）：退品/赠送/改优惠致满减代金券自动失格产生新欠款时，同步复位无真实收款支撑的虚标 settled_mark / paid_mark
            reconcileOpenSettledMarksInTx(order);
        }
    }

    /** 1.0.5 Batch 4A：统一 4 桶不变量闸门（供 afterTotalChanged / close / waiveMinSpend / merge / transfer 共用） */
    void requireBucketInvariants(BarOrderDO order) {
        if (order == null || order.getId() == null) return;
        requireBucketInvariants(order, quote(order));
    }

    private void requireBucketInvariants(BarOrderDO order, Quote q) {
        BarMemberHook hook = memberHook();
        if (hook == null || order == null || order.getId() == null) {
            return;
        }
        int[] used = hook.spendSplitOf(order.getId());
        if (used[0] + used[1] > 0) {
            BarMemberPricingService.Buckets b = memberPricingService.computeOrderBuckets(order, q);
            if (!BarMemberPricingService.checkBucketInvariants(b, used[0], used[1])) {
                throw exception(MEMBER_POLICY_EXCEEDED, "该操作会使已扣会员卡金额超出可刷品项，请先退卡");
            }
        }
    }

    private int[] batchMemberSpendSplit(Long orderId, String mark, BarMemberHook hook) {
        if (hook == null || mark == null || mark.isBlank()) {
            return new int[]{0, 0};
        }
        List<Long> payIds = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                        .eq(BarPaymentDO::getOrderId, orderId)
                        .eq(BarPaymentDO::getMethod, BarPaymentDO.METHOD_MEMBER)
                        .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                        .eq(BarPaymentDO::getMarkItems, mark))
                .stream().map(BarPaymentDO::getId).toList();
        return hook.spendSplitOfPayments(payIds);
    }

    /**
     * 1.0.5 Batch 4A（3A 结账动态会员价）：绑定/取消绑定会员卡启用动态会员价（cardId=null 表示取消会员价）。
     * 严守：仅替换 SKU 底价不打折做法加价、与预设优惠同行取更低不叠加、已按品结清禁切换、不静默砍手动减免、满足已收款与 4 桶不等式。
     */
    @Transactional(rollbackFor = Exception.class)
    public Quote applyMemberPrice(Long orderId, Long cardId) {
        BarOrderDO order = lockOpenOrder(orderId);
        requireNoPending(orderId);
        long paidItemCount = itemMapper.selectCount(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, orderId)
                .eq(BarOrderItemDO::getPaidMark, true));
        if (paidItemCount > 0) {
            throw exception(MEMBER_PRICE_LOCKED, "本单已有按品结清明细，暂不支持切换会员价");
        }
        BarMemberHook hook = memberHook();
        if (cardId != null) {
            if (hook == null) {
                throw exception(PAY_METHOD_INVALID);
            }
            BarMemberHook.CardBalance bal = hook.lockCardBalance(cardId);
            if (bal.status() != cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO.STATUS_ON) {
                throw exception(MEMBER_CARD_OFF);
            }
            List<BarPaymentDO> memPays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                    .eq(BarPaymentDO::getOrderId, orderId)
                    .eq(BarPaymentDO::getMethod, BarPaymentDO.METHOD_MEMBER)
                    .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED));
            for (BarPaymentDO mp : memPays) {
                if (nz(mp.getAmount()) - nz(mp.getRefundedAmount()) > 0
                        && mp.getMemberCardId() != null && !mp.getMemberCardId().equals(cardId)) {
                    throw exception(MEMBER_PRICE_LOCKED, "本单已用其他会员卡扣款，请先退卡再切换会员价");
                }
            }
        }
        Long prevCardId = order.getMemberPriceCardId();
        int prevOff = nz(order.getMemberPriceOff());
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, orderId)
                .set(BarOrderDO::getMemberPriceCardId, cardId));
        order.setMemberPriceCardId(cardId);
        memberPricingService.recalcMemberPrice(order);

        int normalAfterMember = Math.max(0, nz(order.getTotalAmount()) - nz(order.getGrouponAmount()) - nz(order.getMemberPriceOff()));
        int afterRate = BarGrouponMath.afterRate(normalAfterMember, rateOf(order));
        if (nz(order.getReduceAmount()) > afterRate) {
            throw exception(MEMBER_PRICE_LOCKED, "已设减免大于会员价后金额，请先调整减免");
        }
        // Carbon P0-3：套用会员价/方案折扣致单点基数降低后，同步按 manualFloor 自动下调手动减免，守住岗位折扣底线
        autoLower(order);
        // 1.5.0 Slice 1（Carbon P1-3）：启用/切换动态会员价导致应付变化时，重验门店代金券门槛与封顶额防满减套利与溢出吃新酒
        boolean voucherDropped = memberCouponService.recheckVouchersAfterChange(order);
        voucherFit.fit(order);
        syncAutoWipeInTx(order);
        Quote q = quote(order);
        if (!BarSettleService.inReopen(order) && q.getNormalDue() < 0) {
            throw exception(MEMBER_PRICE_LOCKED, "已收金额超过改价后应付金额，请先退款");
        }
        requireBucketInvariants(order, q);
        if (q.getRemaining() > 0 && (!BarSettleService.inReopen(order) || voucherDropped)) {
            reconcileOpenSettledMarksInTx(order, voucherDropped);
        }
        if (!Objects.equals(prevCardId, cardId)) {
            String beforeText = prevCardId == null ? "无会员价" : "会员价(省 ¥" + yuan(prevOff) + ")";
            String afterText = cardId == null ? "取消会员价" : "会员价(省 ¥" + yuan(nz(order.getMemberPriceOff())) + ")";
            discountLogService.log(orderId, BarOrderDiscountLogDO.ACTION_MEMBER_PRICE,
                    beforeText, afterText, SecurityFrameworkUtils.getLoginUserId());
        }
        return q;
    }

    /** 1.0.5 Batch 4A / 1.5.0 #3/#4（3A + 4A 只读预览）：与 pay / payMemberItems 共享同一套多拟阵联合求解、等级扣款顺序与拦截口径 */
    public MemberPayPreview previewMemberPay(Long orderId, Long cardId, List<Long> itemIds) {
        return previewMemberPay(orderId, cardId, itemIds, null);
    }

    public MemberPayPreview previewMemberPay(Long orderId, Long cardId, List<Long> itemIds, Integer amount) {
        BarOrderDO order = orderMapper.selectById(orderId);
        if (order == null) {
            throw exception(ORDER_NOT_EXISTS);
        }
        Quote q = quote(order);
        BarMemberHook hook = memberHook();
        int availP = 0, availG = 0, deductMode = 1;
        boolean cardOff = false;
        if (cardId != null && hook != null) {
            BarMemberHook.CardBalance bal = hook.readCardBalance(cardId);
            cardOff = bal.status() != cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberCardDO.STATUS_ON;
            availP = bal.principal();
            availG = bal.gift();
            deductMode = bal.deductMode();
        }
        // Carbon P1-4：仅当另一张卡在本单已有真实扣款（非仅临时预绑）时才判卡冲突压零 maxPayable，消除 A→B 换卡 5 RTT 乒乓
        boolean otherCardPaid = false;
        if (cardId != null) {
            List<BarPaymentDO> memPaysPre = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                    .eq(BarPaymentDO::getOrderId, orderId)
                    .eq(BarPaymentDO::getMethod, BarPaymentDO.METHOD_MEMBER)
                    .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED));
            for (BarPaymentDO mp : memPaysPre) {
                if (nz(mp.getAmount()) - nz(mp.getRefundedAmount()) > 0
                        && mp.getMemberCardId() != null && !mp.getMemberCardId().equals(cardId)) {
                    otherCardPaid = true;
                    break;
                }
            }
        }
        boolean cardConflict = otherCardPaid;
        int[] used = hook == null ? new int[]{0, 0} : hook.spendSplitOf(orderId);
        BarMemberPricingService.Buckets orderBuckets = memberPricingService.computeOrderBuckets(order, q);
        BarMemberPricingService.Buckets displayBuckets;
        int due;
        BarMemberPricingService.CardPayPlan plan;
        String overrideReject = null;
        if (itemIds != null && !itemIds.isEmpty()) {
            List<Long> cleanIds = itemIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
            String mark = cleanIds.stream().map(String::valueOf).collect(Collectors.joining(","));
            List<BarOrderItemDO> picked = cleanIds.isEmpty() ? List.of()
                    : itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getOrderId, orderId).in(BarOrderItemDO::getId, cleanIds));
            displayBuckets = memberPricingService.computeItemSelectionBuckets(picked);
            Set<Long> pickedBatchIds = picked.stream()
                    .map(BarOrderItemDO::getBatchId).filter(Objects::nonNull).collect(Collectors.toSet());
            if (!pickedBatchIds.isEmpty()) {
                for (BarOrderBatchDO b : batchMapper.selectBatchIds(pickedBatchIds)) {
                    if (b != null && Boolean.TRUE.equals(b.getSettledMark())) {
                        overrideReject = "所选商品包含已结清批次，不能重复按品扣卡";
                        break;
                    }
                }
            }
            if (overrideReject == null && hasIntersectingSplitPay(orderId, cleanIds)) {
                overrideReject = "所选商品包含未结清的组合分账收款，请先按原组合结清或退款后再拆分";
            }
            int already = batchAlreadyPaid(orderId, mark);
            due = Math.min(Math.max(0, displayBuckets.total() - already), Math.max(0, q.getNormalDue()));
            if (overrideReject != null) {
                plan = new BarMemberPricingService.CardPayPlan(0, 0, 0, 0, false, 0, 0, overrideReject, false);
            } else if (displayBuckets.hasForbidden()) {
                overrideReject = "所选商品含禁止使用会员卡支付的品项，请取消勾选禁卡商品或改用其他支付方式";
                plan = new BarMemberPricingService.CardPayPlan(0, 0, 0, 0, false, 0, 0, overrideReject, false);
            } else {
                int[] batchMemUsed = batchMemberSpendSplit(orderId, mark, hook);
                int selNonCard = Math.max(0, already - batchMemUsed[0] - batchMemUsed[1]);
                plan = BarMemberPricingService.solveJointCardPay(
                        displayBuckets, batchMemUsed[0], batchMemUsed[1], selNonCard,
                        orderBuckets, used[0], used[1], availP, availG, due, amount,
                        deductMode, null, null);
            }
        } else {
            displayBuckets = orderBuckets;
            due = Math.max(0, q.getNormalDue());
            plan = BarMemberPricingService.solveCardPay(
                    orderBuckets, used[0], used[1], availP, availG, due, amount,
                    deductMode, null, null);
        }
        int maxPay = (cardOff || cardConflict || overrideReject != null) ? 0 : plan.maxPayable();
        int defP = 0, defG = 0, minP = 0, maxP = 0;
        if (maxPay > 0 && plan.valid()) {
            defP = plan.fromPrincipal();
            defG = plan.fromGift();
            minP = plan.minPrincipal();
            maxP = plan.maxPrincipal();
        }
        BarMemberPricingService.CardDiscountPreview discPreview = cardId != null
                ? memberPricingService.previewCardDiscount(order, cardId) : null;
        int potentialOff = discPreview != null
                ? discPreview.potentialOff()
                : (order.getMemberPriceCardId() != null
                        ? nz(order.getMemberPriceOff())
                        : memberPricingService.previewPotentialMemberPriceOff(order));
        boolean boundHere = cardId != null && cardId.equals(order.getMemberPriceCardId());
        boolean wouldDropVoucher = false;
        if (cardId != null && !boundHere && potentialOff > nz(order.getMemberPriceOff())) {
            wouldDropVoucher = memberCouponService.wouldDropVoucherOnMemberDiscount(order, potentialOff);
        }
        boolean canToggleDiscount = true;
        String discountLockedReason = null;
        if (cardOff) {
            canToggleDiscount = false;
            discountLockedReason = "这张会员卡已停用";
        } else if (!Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(order.getStatus()) && !BarSettleService.inReopen(order)) {
            canToggleDiscount = false;
            discountLockedReason = "当前订单状态不可切换会员折扣";
        } else if (otherCardPaid) {
            canToggleDiscount = false;
            discountLockedReason = "本单已用其他会员卡扣款，请先退卡再切换会员折扣";
        } else {
            long paidItemCnt = itemMapper.selectCount(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getOrderId, orderId)
                    .eq(BarOrderItemDO::getPaidMark, true));
            if (paidItemCnt > 0) {
                canToggleDiscount = false;
                discountLockedReason = "本单已有按品结清明细，暂不支持切换会员折扣";
            } else {
                long pendingCnt = paymentMapper.selectCount(new LambdaQueryWrapperX<BarPaymentDO>()
                        .eq(BarPaymentDO::getOrderId, orderId)
                        .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING));
                if (pendingCnt > 0) {
                    canToggleDiscount = false;
                    discountLockedReason = "有一笔扫码在等客人支付，暂不可切换会员折扣";
                } else if (cardId != null && !boundHere) {
                    // Carbon P0-4 #1：0 余额空卡或全单 B3 禁卡品（无可扣额度且本单尚无卡付）不可通过扣款页勾选白嫖折扣
                    if (maxPay <= 0 && (used[0] + used[1]) <= 0) {
                        canToggleDiscount = false;
                        discountLockedReason = overrideReject != null ? overrideReject
                                : (!plan.valid() && plan.rejectReason() != null ? plan.rejectReason() : "当前会员卡无可扣额度，暂不可启用会员折扣");
                    } else if (potentialOff > nz(order.getMemberPriceOff())) {
                        // Carbon P1-4 + Helium P2-4：预检折后减免超限与已收超额，避免前端盲目发起必然失败的 apply-price
                        int simNormal = Math.max(0, nz(order.getTotalAmount()) - nz(order.getGrouponAmount()) - potentialOff);
                        int simAfterRate = BarGrouponMath.afterRate(simNormal, rateOf(order));
                        if (nz(order.getReduceAmount()) > simAfterRate) {
                            canToggleDiscount = false;
                            discountLockedReason = "已设减免大于折后金额，请先调整减免";
                        } else if (!BarSettleService.inReopen(order)) {
                            int deltaOff = potentialOff - nz(order.getMemberPriceOff());
                            int simDue = q.getNormalDue() - deltaOff;
                            if (simDue < 0) {
                                canToggleDiscount = false;
                                discountLockedReason = "已收金额超过折后应付金额，请先退款";
                            } else if (simDue == 0 && q.getPaid() > 0) {
                                canToggleDiscount = false;
                                discountLockedReason = "已收金额已覆盖折后应付，暂不可再套用折扣";
                            }
                        }
                    }
                }
            }
        }
        String rejectReason = cardOff ? "这张会员卡已停用"
                : otherCardPaid ? "本单已用其他会员卡扣款，请先退卡再切换会员卡"
                : overrideReject != null ? overrideReject
                : (!plan.valid() ? plan.rejectReason() : null);
        MemberPayPreview out = new MemberPayPreview();
        out.setOrderId(orderId);
        out.setDue(due);
        out.setMaxPayable(maxPay);
        out.setCapAll(plan.capAll());
        out.setCapPrincipal(plan.capPrincipal());
        out.setCapGift(plan.capGift());
        out.setB0(displayBuckets.b0());
        out.setB1(displayBuckets.b1());
        out.setB2(displayBuckets.b2());
        out.setB3(displayBuckets.b3());
        out.setPUsed(used[0]);
        out.setGUsed(used[1]);
        out.setDeductMode(deductMode);
        out.setMinPrincipal(minP);
        out.setMaxPrincipal(maxP);
        out.setDefaultFromPrincipal(defP);
        out.setDefaultFromGift(defG);
        out.setHasForbidden(displayBuckets.hasForbidden());
        out.setHasRestricted(displayBuckets.hasRestricted());
        out.setMemberPriceCardId(order.getMemberPriceCardId());
        out.setCurrentMemberPriceOff(nz(order.getMemberPriceOff()));
        out.setPotentialMemberPriceOff(potentialOff);
        out.setCanToggleMemberDiscount(canToggleDiscount);
        out.setMemberDiscountLockedReason(discountLockedReason);
        out.setWouldDropVoucher(wouldDropVoucher);
        if (discPreview != null && discPreview.profile() != null) {
            BarMemberPricingService.CardDiscountProfile prof = discPreview.profile();
            out.setLevelCode(prof.levelCode());
            out.setLevelName(prof.levelName());
            out.setLevelDiscountMode(prof.discountMode());
            out.setLevelDiscountRate(prof.discountMode() == cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberLevelDO.DISCOUNT_MODE_PROMO
                    ? (prof.schemePromoRate() == null ? 100 : prof.schemePromoRate())
                    : prof.fixedDiscountRate());
            out.setLevelPromoId(prof.schemePromoId());
            out.setLevelPromoName(prof.schemePromoName());
            out.setLevelPromoAvailable(prof.schemePromoAvailable());
            out.setLevelPromoReason(prof.schemePromoReason());
            out.setLevelPromoMatchedCount(discPreview.matchedCount());
        } else {
            out.setLevelDiscountMode(cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberLevelDO.DISCOUNT_MODE_RATE);
            out.setLevelDiscountRate(100);
        }
        out.setRejectReason(rejectReason);
        return out;
    }

    /** 1.5.0 #4（P1-5 硬锁）：会员卡支付幂等重放时校验本次请求的手填拆扣与原笔 TYPE_SPEND 一致 */
    private boolean matchesMemberSplitReplay(BarPaymentDO done, Integer reqFromP, Integer reqFromG, BarMemberHook hook) {
        if (!Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(done.getMethod())) {
            return true;
        }
        if (reqFromP == null && reqFromG == null) {
            return true;
        }
        if (hook == null) {
            return false;
        }
        int[] actual = hook.originalSpendSplitOfPayment(done.getId());
        if (actual == null || actual.length < 2) {
            return false;
        }
        long doneAmt = done.getAmount() == null ? 0L : done.getAmount().longValue();
        long expP = reqFromP != null ? reqFromP.longValue() : (doneAmt - reqFromG.longValue());
        long expG = reqFromG != null ? reqFromG.longValue() : (doneAmt - reqFromP.longValue());
        return expP >= 0L && expG >= 0L && expP + expG == doneAmt
                && (long) actual[0] == expP && (long) actual[1] == expG;
    }

    /**
     * 已结清的单最后一次结清里每样单点的酒，退款选杯用（结账页的"按杯退"）：结清时收钱的份数、分到多少、还能勾几杯、还剩多少没被扣。
     * 套餐那一行和套餐里的杯不列（套餐要退：反结账、退券、退单）。没结清的、没有结清记录的老单回空列表
     */
    public List<SettleItem> getSettleItems(BarOrderDO order) {
        List<SettleItem> list = new ArrayList<>();
        if (order == null || !Integer.valueOf(BarOrderDO.STATUS_PAID).equals(order.getStatus())) {
            return list;
        }
        BarOrderSettleDO settle = settleService.latestSettle(order.getId());
        if (settle == null) {
            return list;
        }
        BarShareService.Replay replay = shareService.replayOf(settle);
        for (BarShareService.ItemShare x : replay.split().items()) {
            if (!x.isNormal() || x.itemId() == null || x.chargeQty() <= 0) {
                continue;
            }
            SettleItem item = new SettleItem();
            item.setItemId(x.itemId());
            item.setProductName(x.productName());
            item.setSpecText(x.specText());
            item.setOrderedBy(x.userId());
            item.setChargeQty(x.chargeQty());
            item.setShare(x.share());
            item.setRefundableQty(replay.refundableQty(x.key()));
            item.setRefundable(Math.max(0, replay.left(x.key())));
            item.setCupRefunded(replay.cupMoneyOf(x.key()));
            list.add(item);
        }
        return list;
    }

    /**
     * 结清后的退款从单上"拿掉"了哪几杯（存酒用：拿掉了的不能再从单上存；规矩见类开头"存了酒以后退钱"）。键是订单明细的编号，值是几杯：
     * - 按杯退满了钱的单点酒：最后一次结清的杯账里，这一行有几杯的钱已经按杯退满了（BarShareService.Replay.takenCups，
     *   跟"还能勾几杯"用的 fullCups 同一个数：只退了一部分的补偿不算；同一杯分几笔退，退满了才算一杯）；
     * - 退了券的套餐：结清后退掉的每一张套餐券是一份套餐，下面每一杯拿掉"每份几杯"（set_qty）。
     * 按比例退的、代金券和手填的券不算（不对应哪样酒）。没有结清记录的（没结清、反结账中）回空：结清前的退款是收错改回，客人还得付。
     * 存酒用它扣"单上还剩几份"（BarWineService：在单上存、可存几瓶、退单和退款之前的核对），跟这里一个口径。
     * 在事务里用时，放在查操作编号之后（锁单之后的第一次普通读要留给查操作编号）
     */
    public Map<Long, Integer> refundTakenCups(Long orderId) {
        Map<Long, Integer> taken = new HashMap<>();
        BarOrderSettleDO settle = orderId == null ? null : settleService.latestSettle(orderId);
        if (settle == null) {
            return taken;
        }
        BarShareService.Replay replay = shareService.replayOf(settle);
        // 团购套餐与店内商品套餐父行编号 → 已退掉几份（统一展开其 KIND_IN_SET 子杯，防已全额退款套餐仍可免费存酒）
        Map<Long, Integer> bundleSets = new HashMap<>();
        for (BarShareService.ItemShare x : replay.split().items()) {
            if (x.itemId() == null) {
                continue;
            }
            if (x.isNormal()) {
                int cups = replay.takenCups(x.key());
                if (cups > 0) {
                    taken.merge(x.itemId(), cups, Integer::sum);
                    bundleSets.merge(x.itemId(), cups, Integer::sum);
                }
            } else if (x.isSet()) {
                int n = replay.couponSetsOf(x.key());
                if (n > 0) {
                    bundleSets.merge(x.itemId(), n, Integer::sum);
                }
            }
        }
        if (!bundleSets.isEmpty()) {
            for (BarOrderItemDO cup : itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getOrderId, orderId)
                    .eq(BarOrderItemDO::getKind, BarOrderItemDO.KIND_IN_SET)
                    .in(BarOrderItemDO::getParentId, bundleSets.keySet()))) {
                int cups = Math.multiplyExact(bundleSets.getOrDefault(cup.getParentId(), 0), nz(cup.getSetQty()));
                if (cups > 0) {
                    taken.merge(cup.getId(), cups, Integer::sum);
                }
            }
        }
        return taken;
    }

    public List<BarPaymentDO> getPaymentList(Long orderId) {
        return paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, orderId).orderByAsc(BarPaymentDO::getId));
    }

    /**
     * 单上的团购套餐（给结账页的团购券面板用）：每一行套餐的团购价、还剩几份没退、收了几张还有效的券、第几轮点的。
     * 全退掉了的不列。按点的先后排
     */
    public List<SetLine> getSetLines(Long orderId) {
        List<SetLine> lines = new ArrayList<>();
        if (orderId == null) {
            return lines;
        }
        List<BarOrderItemDO> sets = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, orderId)
                .eq(BarOrderItemDO::getKind, BarOrderItemDO.KIND_SET)
                .orderByAsc(BarOrderItemDO::getId));
        if (sets.isEmpty()) {
            return lines;
        }
        Set<Long> batchIds = sets.stream().map(BarOrderItemDO::getBatchId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Integer> batchNos = batchIds.isEmpty() ? new HashMap<>() : batchMapper.selectList(BarOrderBatchDO::getId, batchIds)
                .stream().collect(Collectors.toMap(BarOrderBatchDO::getId, b -> nz(b.getBatchNo()), (a, b) -> a));
        Map<Long, Integer> recorded = couponQuery.recordedByItem(orderId);
        for (BarOrderItemDO item : sets) {
            int live = nz(item.getQuantity()) - nz(item.getVoidQuantity());
            if (live <= 0) {
                continue;
            }
            SetLine line = new SetLine();
            line.setItemId(item.getId());
            line.setGrouponId(item.getGrouponId());
            line.setPlatform(item.getGrouponPlatform());
            line.setName(item.getProductName());
            line.setUnitPrice(nz(item.getUnitPrice()));
            line.setLiveQty(live);
            line.setCouponCount(recorded.getOrDefault(item.getId(), 0));
            line.setBatchNo(batchNos.get(item.getBatchId()));
            lines.add(line);
        }
        return lines;
    }

    // ========== 内部用的 ==========

    /** 一笔钱到账了：已收加上去，收齐了就结清（clearTable 时顺手清台）。调用前这张单必须已经锁住 */
    private void received(BarOrderDO order, int amount, boolean clearTable) {
        int paid = Math.addExact(nz(order.getPaidAmount()), amount);
        BarOrderDO update = new BarOrderDO();
        update.setId(order.getId());
        update.setPaidAmount(paid);
        orderMapper.updateById(update);
        order.setPaidAmount(paid);
        // 0.9.0 #9 高价换品待补差：整单单点欠款付清后，自动解除挂起并出吧台票
        releasePendingSwapItems(order);
        // 0.9.11 Bug#2：一旦有任意方式收款到账，永久停止本单未结批次自动取消倒计时
        stopPrepayCountdown(order.getId());
        // 0.9.6 #4 先付后出票未结批次：付清后自动解除挂起并出吧台票
        releasePrepayBatches(order);
        // 6.2 按品分账、客人扫码自己付的：收齐了也不自动结清（客人还坐着、还会再点），等店员点"已付清 · 结束"
        if (Boolean.TRUE.equals(KEEP_OPEN.get())) {
            return;
        }
        closeIfDone(order, clearTable);
    }

    /** 这一次收款收齐了也先不结清（按品分账、客人扫码自己付）。只在当前这一次调用里有效 */
    private static final ThreadLocal<Boolean> KEEP_OPEN = new ThreadLocal<>();
    /** 1.3.0 Slice 3：客人扫码点单支付上下文标志，用于严格区分 scanOrderOn 与 posOrderOn 开关 */
    private static final ThreadLocal<Boolean> SCAN_ORDER_CTX = new ThreadLocal<>();
    /** 1.3.0 Slice 3 (Carbon P0-2)：真通道已扣款回调履约上下文标志，放行入账防事后关开关造成回调死循环 */
    private static final ThreadLocal<Boolean> CHANNEL_PAID_CTX = new ThreadLocal<>();
    /** 1.0.5 Batch 4A：按品扣卡向内部 pay() 传递已校验的 (fromPrincipal, fromGift) */
    private static final ThreadLocal<int[]> ITEM_MEMBER_SPLIT = new ThreadLocal<>();
    private static final ThreadLocal<BarShiftLock.Held> PRE_HELD_SHIFT = new ThreadLocal<>();

    /** 收齐了（还差是 0、单点没多收，也就是每一份套餐都收了自己的券）就结清。调用前这张单必须已经锁住 */
    private void closeIfDone(BarOrderDO order, boolean clearTable) {
        closeIfDone(order, clearTable, true);
    }

    private void closeIfDone(BarOrderDO order, boolean clearTable, boolean autoLeaveSubOnOthers) {
        Quote q = quote(order);
        if (q.getRemaining() == 0 && q.getNormalDue() >= 0) {
            close(order, clearTable, autoLeaveSubOnOthers);
        }
    }

    /**
     * 结清：按住班次（没班自动开一班），状态改成已结账，记下结清时的应收、哪一班、几点，写一条结清记录（带上套餐部分、团购优惠）。
     * 桌子还占着，要点"清台"才空；clearTable 而且还占着桌时顺手清台（结清并清台）。调用前这张单必须已经锁住。
     * 1.4.0 #4（Helium P0-1 硬锁）：将本单当前有效非取消批次写 bar_order_batch.settled_mark=1，绝不碰 bar_order_item.paid_mark。
     */
    void close(BarOrderDO order, boolean clearTable) {
        close(order, clearTable, true);
    }

    void close(BarOrderDO order, boolean clearTable, boolean autoLeaveSubOnOthers) {
        Quote q = quote(order);
        // 防御：每一份套餐都要收了自己的券、且整单欠款归零无超收才能结（最后一道资金防线，防并发逃低消）
        if (q.getSetDue() != 0) {
            throw exception(GROUPON_SET_PENDING, pendingSetName(order.getId()));
        }
        if (q.getRemaining() != 0 || q.getNormalDue() < 0) {
            throw exception(PAY_NOT_SETTLED, yuan(Math.max(0, q.getRemaining())));
        }
        // Carbon P0-1 + Helium P0-1：结清总闸门强校 4 桶不变量（封死反结账、免低消、退换品、转单等一切绕过通道）
        requireBucketInvariants(order, q);
        // 1.0.3 Carbon P1-#3：所有结清出口（含折扣/减免/抹零/免低消/反结账结清）统一释放换品待补差标记，防永久卡死待清台
        releasePendingSwapItems(order);
        // 0.9.6 #4 结清/签单收尾前释放全部待出票未结批次
        releasePrepayBatches(order);
        // 1.5.0 #10（P0-6 + Carbon P2-2 防自动开班）：净收款为 0 且无签单挂账（纯优惠 / 纯赠品 / 上班收退已轧平）结清走 holdIfOpen()，防日结前清台凭空开班触发 EOD_CASH_REQUIRED
        boolean zeroCashFlow = isZeroCashFlowForClose(order);
        BarShiftLock.Held held = zeroCashFlow ? shiftLock.holdIfOpen() : shiftLock.hold("结清");
        LocalDateTime now = LocalDateTime.now();
        int payable = q.getPayable();
        LambdaUpdateWrapper<BarOrderDO> update = new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, order.getId())
                .set(BarOrderDO::getStatus, BarOrderDO.STATUS_PAID)
                .set(BarOrderDO::getPayAmount, payable)
                .set(BarOrderDO::getClosedShiftId, held == null ? null : held.id())
                .set(BarOrderDO::getClosedAt, now);
        // 6.2 搭台：这张桌上还有别的单没结的，结清的这一张自己离桌（不进待清台）；它占着主单的位置就让给还没结的里最早的一张。
        // 要先看它是不是主单、桌上还有没有别人，再动它的 open_key：以前带着"结清并清台"时先把 open_key 清了，
        // 下面就认不出它是主单、不提升子单，桌上明明还有人没买单，桌子却空出来能再开台（Gemini 6.3 体检查出来的 P0）
        boolean onTable = order.getOpenKey() != null;
        boolean wasMain = onTable && order.getTableId().equals(order.getOpenKey());
        List<BarOrderDO> allOnTableOthers = !onTable ? List.of() : orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getTableId, order.getTableId()).isNotNull(BarOrderDO::getOpenKey)
                .ne(BarOrderDO::getId, order.getId())
                .orderByAsc(BarOrderDO::getStatus).orderByAsc(BarOrderDO::getId));
        List<BarOrderDO> others = allOnTableOthers.stream()
                .filter(o -> Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(o.getStatus())).toList();
        boolean leave = onTable && (clearTable || (autoLeaveSubOnOthers && !others.isEmpty()));
        if (leave) {
            update.set(BarOrderDO::getOpenKey, null)
                    .set(BarOrderDO::getClearedAt, now)
                    .set(BarOrderDO::getClearedBy, SecurityFrameworkUtils.getLoginUserId());
        } else if (order.isQuickOrder()) {
            // 1.0.14 仅点单（吧台直点）：不占物理桌，结清即标记 clearedAt/clearedBy，不进入待清台
            update.set(BarOrderDO::getClearedAt, now)
                    .set(BarOrderDO::getClearedBy, SecurityFrameworkUtils.getLoginUserId());
        }
        orderMapper.update(null, update);
        if (leave) {
            order.setOpenKey(null);
            if (wasMain && !allOnTableOthers.isEmpty()) {
                // Opus 5.5 P1-1：按 CAS 条件 isNotNull(openKey) 依次尝试提升仍在桌的拼台子单，严禁把并发已清台子单复活成僵尸锁桌单
                for (BarOrderDO cand : allOnTableOthers) {
                    int n = orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                            .eq(BarOrderDO::getId, cand.getId())
                            .isNotNull(BarOrderDO::getOpenKey)
                            .set(BarOrderDO::getOpenKey, order.getTableId()));
                    if (n > 0) {
                        break;
                    }
                }
            }
            // 离了桌的单不该再跟别的桌联着：两头的联台指针一起清
            if (order.getLinkedOrderId() != null) {
                orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                        .in(BarOrderDO::getId, order.getId(), order.getLinkedOrderId())
                        .isNotNull(BarOrderDO::getLinkedOrderId)
                        .set(BarOrderDO::getLinkedOrderId, null));
                order.setLinkedOrderId(null);
            }
            // 0.7.2 + 1.5.3 Helium P1-2：占桌复台生成的「桌台号-复1」临时桌台：仅当本桌已无任何在座单（含 STATUS_PAID 留桌签单）时，行锁临时桌并用当前读复核后停用
            if (allOnTableOthers.isEmpty() && order.getTableId() != null) {
                BarTableDO tbl = tableMapper.selectById(order.getTableId());
                if (tbl != null && Boolean.TRUE.equals(tbl.getTempReopen())) {
                    tableMapper.selectOne(new LambdaQueryWrapperX<BarTableDO>()
                            .eq(BarTableDO::getId, tbl.getId()).last("FOR UPDATE"));
                    boolean anyLeft = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                            .eq(BarOrderDO::getTableId, tbl.getId())
                            .isNotNull(BarOrderDO::getOpenKey)
                            .last("LIMIT 1 FOR SHARE")) != null;
                    if (!anyLeft) {
                        tableMapper.update(null, new LambdaUpdateWrapper<BarTableDO>()
                                .eq(BarTableDO::getId, tbl.getId())
                                .set(BarTableDO::getStatus, BarTableDO.STATUS_DISABLED));
                    }
                }
            }
        }
        order.setStatus(BarOrderDO.STATUS_PAID);
        order.setPayAmount(payable);
        order.setClosedShiftId(held == null ? null : held.id());
        order.setClosedAt(now);
        // 1.4.0 #4（K1 + Helium P0-1 硬锁）：仅置有效非取消批次 settled_mark=1，复台保留已结态；严禁复用 bar_order_item.paid_mark
        batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                .eq(BarOrderBatchDO::getOrderId, order.getId())
                .and(w -> w.isNull(BarOrderBatchDO::getPrepayCanceled).or().eq(BarOrderBatchDO::getPrepayCanceled, false))
                .set(BarOrderBatchDO::getSettledMark, true));
        // 结清记录按结清那一刻的样子写：合计、优惠、套餐部分、团购优惠、应收、每样酒，班次、营业日、几点
        settleService.record(order, held, now);
        // 1.3.0 Slice 6A：事务提交后异步打印收银台结账单
        printerService.dispatchSettleAfterCommit(order, payable, now);
    }

    /** 单点部分收了多少（净）：已收 − 套餐券收的。代金券、现金、扫码、手填都在这里 */
    private static int normalPaid(BarOrderDO order) {
        return nz(order.getPaidAmount()) - nz(order.getRefundAmount()) - nz(order.getGrouponPaid());
    }

    /**
     * 现金、收款码、手填（还有单点还差不够用的代金券）要收的比单点还差多：说清楚为什么收不进。
     * 单点多收着（只在反结账中）："多收了 X 元，先退款"；单点收齐了、有套餐还没收券："双人特调 还没收券"；
     * 单点还差一些、有套餐还没收券："最多收 X 元，双人特调 还没收券"；单上没有套餐待收："收多了，只差 X 元"
     */
    private ServiceException normalTooMuch(BarOrderDO order, Quote q) {
        int d = q.getNormalDue();
        if (d < 0) {
            return exception(PAY_OVERPAID, yuan(-d));
        }
        if (q.getSetDue() > 0) {
            String name = pendingSetName(order.getId());
            return d == 0 ? exception(GROUPON_SET_PENDING, name) : exception(GROUPON_PAY_OVER_NORMAL, yuan(d), name);
        }
        return exception(PAY_AMOUNT_TOO_MUCH, yuan(d));
    }

    /** 退单、赠送、改优惠之后单点部分多收了，说清楚为什么这一下做不了（见 afterTotalChanged） */
    private ServiceException overpaidAfterChange(BarOrderDO order, Quote q) {
        int voucherPrice = couponQuery.activeVouchers(order.getId()).stream().mapToInt(v -> nz(v.getAmount())).sum();
        int paidAndCredit = q.getPaid() + q.getCredit();
        int normalPaid = paidAndCredit - q.getGrouponPaid();
        int nw = Math.max(0, normalPayable(q.getTotal() - q.getGrouponAmount(), q.getDiscountRate(), q.getReduceAmount(), q.getPromoOff(), q.getMemberPriceOff(), q.isWipeZero()) - q.getVoucherOff());
        // 单点部分只收了代金券：售价都抵不满了，只能先退券
        if (voucherPrice > 0 && normalPaid - voucherPrice <= 0) {
            return exception(GROUPON_VOUCHER_UNCOVERED, yuan(voucherPrice), yuan(nw));
        }
        if (q.getGrouponAmount() == 0) {
            return exception(ADJUST_OVERPAID, yuan(paidAndCredit), yuan(q.getPayable()));
        }
        return exception(GROUPON_NORMAL_OVERPAID, yuan(normalPaid), yuan(nw - q.getGrouponOff()));
    }

    /** 单上第一份还没收满券的套餐叫什么（"双人特调 还没收券"用）。找不到就写"团购套餐" */
    private String pendingSetName(Long orderId) {
        return getSetLines(orderId).stream()
                .filter(s -> s.getCouponCount() < s.getLiveQty())
                .map(SetLine::getName)
                .filter(Objects::nonNull)
                .findFirst().orElse("团购套餐");
    }

    /** 这一次要记的几张团购券：记法、平台、项目、套餐那一行、名字、券面（代金券才有），每张多少钱 */
    private record CouponPlan(int type, Integer platform, Long grouponId, Long itemId, String name, Integer face, int[] amounts) {
    }

    /** 套餐券：单上这一行套餐，每张记这一行下单时的团购价。张数不超过没退的份数 − 已收的；钱不超过整单还差 */
    private CouponPlan planSet(BarOrderDO order, Quote q, Long itemId, int n) {
        BarOrderItemDO item = itemId == null ? null : itemMapper.selectById(itemId);
        if (item == null || !order.getId().equals(item.getOrderId())) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        if (BarOrderItemDO.kindOf(item.getKind()) != BarOrderItemDO.KIND_SET) {
            throw exception(GROUPON_INVALID, "这一行不是团购套餐");
        }
        int left = nz(item.getQuantity()) - nz(item.getVoidQuantity()) - couponQuery.recordedOf(order.getId(), itemId);
        if (n > left) {
            throw exception(GROUPON_SET_FULL, Math.max(0, left));
        }
        int unit = nz(item.getUnitPrice());
        if ((long) unit * n > q.getRemaining()) {
            throw exception(GROUPON_SET_OVER, yuan(q.getRemaining()), n);
        }
        int[] amounts = new int[n];
        Arrays.fill(amounts, unit);
        return new CouponPlan(BarPaymentDO.GROUPON_SET, item.getGrouponPlatform(), item.getGrouponId(), itemId,
                cut(item.getProductName()), null, amounts);
    }

    /**
     * 代金券：店里启用着的代金券，每张记售价。单点部分收齐了（或者多收着）就不收了。
     * 能放下几张看"单点应收 − 单点已收"（单点已收里代金券按售价算）= 单点还差 + 已有代金券多抵的那部分（订单的团购优惠）：
     * 也就是假设单上已有的代金券都缩回售价，单点部分还能按售价收多少。售价合计比它多的不能用（不然客人付的券价比单点应收还多）：
     * 一张都放不下的提示改记手填，放得下几张的说最多几张。放得下的，记完先记的那几张往回缩给它让地方（BarVoucherFit.fitAfterRecord），
     * 所以一张一张记跟一次记几张结果一样（单点 130 两张 58 代 100：一次记两张，或者先记一张、还差 30 再记一张，都是抵 72、58）
     */
    private CouponPlan planVoucher(BarOrderDO order, Quote q, Long grouponId, int n) {
        BarGrouponDO g = grouponId == null ? null : grouponMapper.selectById(grouponId);
        if (g == null) {
            throw exception(GROUPON_NOT_EXISTS);
        }
        if (!Boolean.TRUE.equals(g.getEnabled())) {
            throw exception(GROUPON_DISABLED, g.getName());
        }
        if (!Integer.valueOf(BarGrouponDO.TYPE_VOUCHER).equals(g.getType())) {
            throw exception(GROUPON_INVALID, g.getName() + " 不是代金券");
        }
        int price = nz(g.getPrice());
        int d = q.getNormalDue();
        // 单点部分已经收齐（只剩套餐待收）或者多收着：跟现金一样说清楚
        if (d <= 0) {
            throw normalTooMuch(order, q);
        }
        // 单点部分还能按售价收多少 = 单点还差 + 已有代金券多抵的那部分（= 单点应收 − 单点已收，代金券按售价算）
        long room = (long) d + q.getGrouponOff();
        if ((long) price * n > room) {
            long fits = room / price;
            if (fits >= 1) {
                throw exception(GROUPON_VOUCHER_FEW, g.getName(), fits);
            }
            throw exception(GROUPON_VOUCHER_SHORT, q.getGrouponAmount() > 0 ? "单点" : "", yuan(d), n, yuan(price));
        }
        int[] amounts = new int[n];
        Arrays.fill(amounts, price);
        int face = g.getFace() == null ? price : Math.max(price, g.getFace());
        return new CouponPlan(BarPaymentDO.GROUPON_VOUCHER, g.getPlatform(), g.getId(), null, cut(g.getName()), face, amounts);
    }

    /** 手填：没建项目的券。平台、张数、一共多少由店员填；几张平分，零头放第一张。只收单点部分 */
    private CouponPlan planManual(BarOrderDO order, Quote q, Integer platform, Integer amount, int n) {
        if (platform == null || (platform != BarGrouponDO.PLATFORM_MEITUAN && platform != BarGrouponDO.PLATFORM_DOUYIN)) {
            throw exception(GROUPON_INVALID, "请选美团或抖音");
        }
        if (amount == null || amount <= 0) {
            throw exception(GROUPON_INVALID, "金额要大于 0");
        }
        if (amount < n) {
            throw exception(GROUPON_INVALID, "每张至少 0.01 元");
        }
        if (amount > q.getNormalDue()) {
            throw normalTooMuch(order, q);
        }
        return new CouponPlan(BarPaymentDO.GROUPON_MANUAL, platform, null, null, null, null, BarGrouponMath.splitEven(amount, n));
    }

    /**
     * 券码洗一遍：去掉所有空白，洗完是空的不算；最多 n 个，每个 4 到 100 个字，同一次里不能重复。按字排好返回
     */
    private static List<String> cleanCodes(List<String> raw, int n) {
        List<String> codes = new ArrayList<>();
        if (raw != null) {
            for (String r : raw) {
                String code = BarGrouponMath.cleanCode(r);
                if (code != null) {
                    codes.add(code);
                }
            }
        }
        if (codes.size() > n) {
            throw exception(GROUPON_INVALID, "券码最多填 " + n + " 个");
        }
        Set<String> seen = new HashSet<>();
        for (String code : codes) {
            int length = code.codePointCount(0, code.length());
            if (length < CODE_MIN || length > CODE_MAX) {
                throw exception(GROUPON_INVALID, "券码要 " + CODE_MIN + " 到 " + CODE_MAX + " 位：" + BarGrouponMath.codeTail(code));
            }
            if (!seen.add(code)) {
                throw exception(GROUPON_CODE_DUP, BarGrouponMath.codeTail(code));
            }
        }
        Collections.sort(codes);
        return codes;
    }

    /** "这张券 …789012 在 11-29 A3 收过"：哪个营业日、哪张桌 */
    private ServiceException codeUsed(String code, BarPaymentDO used) {
        LocalDate day = used.getBizDate() != null ? used.getBizDate()
                : used.getPaidAt() != null ? used.getPaidAt().toLocalDate()
                : used.getCreateTime() != null ? used.getCreateTime().toLocalDate() : null;
        BarOrderDO where = used.getOrderId() == null ? null : orderMapper.selectById(used.getOrderId());
        String table = where == null || where.getTableNo() == null ? "" : where.getTableNo();
        String text = ((day == null ? "" : day.format(DAY)) + " " + table).trim();
        return exception(GROUPON_CODE_USED, BarGrouponMath.codeTail(code), text.isEmpty() ? "别的桌" : text);
    }

    /**
     * 插的时候撞了券码的唯一索引：别的桌刚记了同一张券（普通读看不到别人刚提交的）。
     * 用加锁读找出那一张（唯一索引保证还有效的最多一张），报跟先查到时同一句；万一找不到（刚又被退掉了），写"别的桌"
     */
    private ServiceException codeClash(String code) {
        BarPaymentDO other = paymentMapper.selectOne(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getCouponCode, code)
                .eq(BarPaymentDO::getCouponActive, BarPaymentDO.COUPON_ACTIVE)
                .last("FOR SHARE"));
        return other != null ? codeUsed(code, other) : exception(GROUPON_CODE_USED, BarGrouponMath.codeTail(code), "别的桌");
    }

    /** 撞的是不是券码那个唯一索引（不是操作编号那个） */
    private static boolean isCouponKey(DuplicateKeyException e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t.getMessage() != null && t.getMessage().contains(COUPON_KEY)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 防重复时算不算同一次团购券：同一张单、同一种记法、同样张数；套餐是同一行、代金券是同一个项目、手填是同一个平台同样金额。
     * done 是那个操作编号所在的那一笔（同一次的第一张）
     */
    private boolean sameGroupon(BarPaymentDO done, Long orderId, Integer type, Long itemId, Long grouponId,
                                Integer platform, int n, Integer amount) {
        if (!orderId.equals(done.getOrderId()) || !Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(done.getMethod())
                || type == null || !type.equals(done.getGrouponType())) {
            return false;
        }
        List<BarPaymentDO> batch = couponQuery.batch(done.getId());
        if (batch.size() != n) {
            return false;
        }
        if (type == BarPaymentDO.GROUPON_SET) {
            return Objects.equals(itemId, done.getGrouponItemId());
        }
        if (type == BarPaymentDO.GROUPON_VOUCHER) {
            return Objects.equals(grouponId, done.getGrouponId());
        }
        return Objects.equals(platform, done.getGrouponPlatform()) && amount != null
                && amount == batch.stream().mapToInt(p -> nz(p.getAmount())).sum();
    }

    // ========== 6.2：订单里原位处理（不回桌台、不反结账） ==========

    /**
     * 原位全退冲回：把一张已结清的单收到的钱，按原来的方式全部退回去，单子还是已结清。返回这次一共退了多少分。
     * 每一笔照 refund 的规矩走（按比例扣业绩和提成、团购券整张退、存了酒的先作废、扫码的没有通道时不能退）：
     * - 单上没有支付通道收的钱：跟以前一样，一个事务做完，有一笔退不了整个不退。
     * - 单上有支付通道收的钱（0.6.9）：严禁在数据库事务里拿着锁调通道。
     *   ① 先在事务外把这张单上所有要退的收款只读核对一遍（有一笔本地会拦的，通道一次都不调）；
     *   ② 先把通道收的那几笔在事务外逐笔退完；中途哪一笔通道没退成，已退的如实报出（PAY_CHANNEL_REFUND_ALL_PARTIAL），
     *      再点一次接着退剩下的，退过的不会重复退；
     *   ③ 最后开一个本地短事务退完剩下的非通道收款、作废这张单上没回款的签单。
     * requestId 是这次操作的编号，每一笔退款用它派生出自己的编号，重做不会多退。
     */
    public int refundAll(Long orderId, String reason, String requestId) {
        String why = reason == null || reason.isBlank() ? "原位全退冲回" : reason.trim();
        BarOrderDO peek = orderId == null ? null : orderMapper.selectById(orderId);
        if (peek == null) {
            throw exception(REFUND_ORDER_INVALID);
        }
        if (peek.getStatus() != BarOrderDO.STATUS_PAID) {
            throw exception(INPLACE_NOT_SETTLED);
        }
        // 1.6.0 #17：当前营业日之前日期的历史订单严禁整单退款（调通道退款前前置硬拦截）
        checkNotHistoricalOrderForRefund(peek);
        // 1.6.0 L3 P0-1：含已回款挂账的订单严禁在未反审撤销回款前调外部通道退款（防止通道真钱先退、本地回滚劈叉）
        if (hasRepaidCredit(orderId)) {
            throw exception(CREDIT_REPAID_ORDER_LOCKED);
        }
        if (why.length() > REASON_MAX) {
            throw exception(PAY_CHANNEL_REFUND_REASON);
        }
        BarPayChannelHook hook = channelHook();
        List<BarPaymentDO> seen = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, orderId).eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .orderByAsc(BarPaymentDO::getId));
        List<BarPaymentDO> channelPays = new ArrayList<>();
        List<BarPaymentDO> localPays = new ArrayList<>();
        for (BarPaymentDO p : seen) {
            int left = p.getAmount() - nz(p.getRefundedAmount());
            if (left <= 0) {
                continue;
            }
            if (isScan(p.getMethod()) && hook != null && hook.viaChannel(p.getId())) {
                channelPays.add(p);
            } else {
                localPays.add(p);
            }
        }
        if (channelPays.isEmpty()) {
            return refundAllLocal(orderId, why, requestId, false);
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw exception(PAY_CHANNEL_IN_TX);
        }
        // 1. 先校（空跑一整个回滚事务）：锁单后把通道款和本地款按真实顺序模拟落库走一遍（含多张套餐券累计扣杯与存酒核对），
        //    有一笔会拦下就在这里整个回滚，外部通道一次都不调
        cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> transactionTemplate.execute(tx -> {
            tx.setRollbackOnly();
            BarOrderDO order = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getId, orderId).last("FOR UPDATE"));
            if (order == null) {
                throw exception(REFUND_ORDER_INVALID);
            }
            if (order.getStatus() != BarOrderDO.STATUS_PAID) {
                throw exception(INPLACE_NOT_SETTLED);
            }
            checkNotHistoricalOrderForRefund(order);
            if (hasRepaidCredit(orderId)) {
                throw exception(CREDIT_REPAID_ORDER_LOCKED);
            }
            checkWholeOrderRefundHooks(order);
            for (BarPaymentDO p : channelPays) {
                int left = p.getAmount() - nz(p.getRefundedAmount());
                RefundPrep dry = new RefundPrep(p.getId(), left, null, null, true);
                refund(p.getId(), left, why, derivedRequestId(requestId, p.getId()), null, true, dry);
            }
            for (BarPaymentDO p : localPays) {
                int left = p.getAmount() - nz(p.getRefundedAmount());
                refund(p.getId(), left, why, derivedRequestId(requestId, p.getId()), null, true, null);
            }
            return null;
        }));
        int doneCount = 0;
        int sum = 0;
        for (BarPaymentDO p : channelPays) {
            int left = p.getAmount() - nz(p.getRefundedAmount());
            try {
                refund(p.getId(), left, why, derivedRequestId(requestId, p.getId()), null, true);
                doneCount++;
                sum += left;
            } catch (ServiceException e) {
                if (doneCount > 0) {
                    throw exception(PAY_CHANNEL_REFUND_ALL_PARTIAL, doneCount, yuan(sum), yuan(left), e.getMessage());
                }
                throw e;
            }
        }
        try {
            return sum + refundAllLocal(orderId, why, requestId, doneCount > 0);
        } catch (ServiceException e) {
            int localLeft = localPays.stream().mapToInt(p -> Math.max(0, p.getAmount() - nz(p.getRefundedAmount()))).sum();
            if (doneCount > 0 && localLeft > 0) {
                throw exception(PAY_CHANNEL_REFUND_ALL_PARTIAL, doneCount, yuan(sum), yuan(localLeft), e.getMessage());
            }
            throw e;
        }
    }

    private int refundAllLocal(Long orderId, String why, String requestId, boolean channelAlreadyRefunded) {
        Integer total = cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> transactionTemplate.execute(tx -> {
            // 锁单是第一件事
            BarOrderDO order = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getId, orderId).last("FOR UPDATE"));
            if (order == null) {
                throw exception(REFUND_ORDER_INVALID);
            }
            if (order.getStatus() != BarOrderDO.STATUS_PAID) {
                throw exception(INPLACE_NOT_SETTLED);
            }
            // 1.6.0 #18 + L3 P0-1：若订单含有已回款挂账，必须先在「挂账状况」反审并撤销原路退回后再原位全退；
            // 若外部支付通道已真实退回（channelAlreadyRefunded=true，极小并发窗口内出现回款），严禁回滚本地其余退款导致账实劈叉
            if (hasRepaidCredit(orderId)) {
                if (!channelAlreadyRefunded) {
                    throw exception(CREDIT_REPAID_ORDER_LOCKED);
                }
                log.error("[refundAll][并发挂账回款告警] 订单 {} 支付通道已真退但窗口期内出现挂账回款，跳过回滚保障本地其余退款入账，请人工核查挂账状况", orderId);
            }
            // 1.3.0 Slice 2：在调用 refund() 拿 bar_shift 之前先锁定未回款签单，严守 bar_order -> bar_credit_tab -> bar_shift -> bar_staff 锁序防死锁
            List<BarCreditTabDO> lockedUnpaidCredits = nz(order.getCreditAmount()) > 0
                    ? creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                            .eq(BarCreditTabDO::getOrderId, orderId)
                            .eq(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID)
                            .orderByAsc(BarCreditTabDO::getId)
                            .last("FOR UPDATE"))
                    : List.of();
            List<BarPaymentDO> list = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                    .eq(BarPaymentDO::getOrderId, orderId)
                    .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                    .orderByAsc(BarPaymentDO::getId));
            boolean hasPaymentRefund = list.stream().anyMatch(p -> p.getAmount() - nz(p.getRefundedAmount()) > 0);
            // 1.6.0 L3 Helium P1-A：有收款退款时交由内部 refund() 先拿 shiftLock.hold 再按 held.bizDate() 权威硬校（严禁先加 FOR SHARE 与 EOD Lock 互锁）；
            // 0 收款纯签单/纯代金券不调 shiftLock.hold，使用 requireMutableBizDayForOrder 封闭 RR 写偏斜且无 EOD Lock 死锁环
            if (!channelAlreadyRefunded) {
                if (hasPaymentRefund) {
                    if (orderService.isHistoricalOrder(order, null)) {
                        throw exception(ORDER_HISTORY_REFUND_FORBIDDEN);
                    }
                } else {
                    orderService.requireMutableBizDayForOrder(order, ORDER_HISTORY_REFUND_FORBIDDEN);
                }
            }
            boolean hasWork = nz(order.getCreditAmount()) > 0
                    || nz(order.getVoucherDiscountAmount()) > 0
                    || hasPaymentRefund;
            if (hasWork) {
                if (channelAlreadyRefunded) {
                    // 1.0.2 Round2-P1：微信/支付宝通道真钱已原路退回，严禁因窗口期并发存酒回滚本地退款账导致账实不符，改为告警留痕人工核销存酒
                    try {
                        checkWholeOrderRefundHooks(order);
                    } catch (ServiceException concurrentWineEx) {
                        log.error("[refundAll][并发存酒告警] 订单 {} 支付通道已真退但窗口期内出现存酒拦阻，跳过回滚保障账实一致，请人工核查并作废关联存酒: {}",
                                orderId, concurrentWineEx.getMessage());
                    }
                } else {
                    checkWholeOrderRefundHooks(order);
                }
            }
            int sum = 0;
            if (channelAlreadyRefunded) {
                SKIP_WINE_CHECK_AFTER_CHANNEL.set(Boolean.TRUE);
            }
            try {
                for (BarPaymentDO p : list) {
                    int left = p.getAmount() - nz(p.getRefundedAmount());
                    if (left <= 0) {
                        continue;
                    }
                    refund(p.getId(), left, why, derivedRequestId(requestId, p.getId()), null, true);
                    sum += left;
                }
            } finally {
                SKIP_WINE_CHECK_AFTER_CHANNEL.remove();
            }
            // Carbon P0-1：原位全退冲回整单时，同步释放本单已核销的门店代金券，绝不吞券或锁死原充值撤回
            if (nz(order.getVoucherDiscountAmount()) > 0) {
                memberCouponService.releaseVouchersOfOrder(orderId);
            }
            // 这张单上签了还没回款的，一起作废（单子都冲回了，不用再回款），并原子释放经手员工在途挂账额度；
            // 1.6.0 #18：同步将本单当前结清记录标为 credit_pending=true，彻底扣清作废签单业绩且不双扣同单现金退款（见 BarStatsService.refundTargets）
            if (nz(order.getCreditAmount()) > 0) {
                TreeMap<Long, Integer> releaseByUser = new TreeMap<>();
                for (BarCreditTabDO tab : lockedUnpaidCredits) {
                    int affected = creditMapper.update(null, new LambdaUpdateWrapper<BarCreditTabDO>()
                            .eq(BarCreditTabDO::getId, tab.getId())
                            .eq(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID)
                            .set(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_VOID));
                    Long holderId = tab.getCreditStaffId() != null ? tab.getCreditStaffId() : tab.getSignedBy();
                    if (affected == 1 && holderId != null && nz(tab.getAmount()) > 0) {
                        releaseByUser.merge(holderId, nz(tab.getAmount()), Math::addExact);
                    }
                }
                BarOrderSettleDO creditSettle = settleService.latestSettle(orderId);
                if (creditSettle != null && !Boolean.TRUE.equals(creditSettle.getCreditPending())) {
                    settleService.markCreditVoidedInTx(creditSettle.getId());
                }
                orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                        .eq(BarOrderDO::getId, orderId).set(BarOrderDO::getCreditAmount, 0));
                releaseCreditInFlight(releaseByUser);
            }
            return sum;
        }));
        return total == null ? 0 : total;
    }

    /** 1.6.0 #17（L3 Carbon P0-1 / Helium P1-A）：通道退款前事务外无锁只读校验（防外部渠道先出款，不持有任何锁） */
    private void checkNotHistoricalOrderForRefund(BarOrderDO order) {
        if (order == null || order.getId() == null) {
            return;
        }
        if (orderService.isHistoricalOrder(order, null)) {
            throw exception(ORDER_HISTORY_REFUND_FORBIDDEN);
        }
    }

    /** 1.0.2 #5/#6 原位全退冲回整单前核对所有在柜/待审存酒，杜绝全退钱后客人仍可凭柜中/待审存酒白喝 */
    private void checkWholeOrderRefundHooks(BarOrderDO order) {
        Collection<BarVoidCheckHook> hooks = applicationContext.getBeansOfType(BarVoidCheckHook.class).values();
        if (hooks.isEmpty()) {
            return;
        }
        List<BarOrderItemDO> allItems = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, order.getId()));
        Map<Long, Integer> taken = refundTakenCups(order.getId());
        List<BarVoidCheckHook.Cut> cuts = new ArrayList<>();
        for (BarOrderItemDO it : allItems) {
            if (it.getProductId() == null || BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_SET) {
                continue;
            }
            int net = nz(it.getQuantity()) - nz(it.getVoidQuantity()) - taken.getOrDefault(it.getId(), 0);
            if (net > 0) {
                cuts.add(new BarVoidCheckHook.Cut(it, net));
            }
        }
        if (!cuts.isEmpty()) {
            hooks.forEach(hook -> hook.beforeRefund(order, cuts, null));
        }
    }

    /** 从一次操作的编号派生出其中一笔的编号（不超过 36 个字，同一次操作同一笔永远是同一个） */
    private static String derivedRequestId(String requestId, Long paymentId) {
        if (requestId == null) {
            return null;
        }
        String tail = requestId.length() > 24 ? requestId.substring(requestId.length() - 24) : requestId;
        return tail + "-" + Long.toString(paymentId, 36);
    }

    /**
     * 原位改收款方式：结清了的单，某一笔手滑点错了现金、微信、支付宝，直接改过来。
     * 渠道实收、现金账、交班单都是照收款记录上的方式现算的，改了这一笔就都跟着对了；改一次记一行（bar_pay_method_log）。
     * 规矩（Claude 照交接文档定的，等用户核对）：只在现金、微信、支付宝之间改；退过款的不改；这一笔所在的班交了就不能改
     * （交了的班的应有现金不能被悄悄改掉）；接上真支付通道以后，通道收的钱、要改成通道收的都不行（钱真的从通道走了）。
     */
    public void changeMethod(Long paymentId, Integer method, String requestId) {
        changeMethod(paymentId, method, null, requestId);
    }

    /** 1.3.0 Slice 3（Helium P0-3）：支持现金与自定义线下方式原位修改，同步刷新冻结字段、日志与当前结清快照 */
    public void changeMethod(Long paymentId, Integer method, Long payMethodId, String requestId) {
        Long orderId = requirePayment(paymentId).getOrderId();
        transactionTemplate.executeWithoutResult(tx -> {
            BarOrderDO order = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getId, orderId).last("FOR UPDATE"));
            if (order == null) {
                throw exception(REFUND_ORDER_INVALID);
            }
            if (requestId != null) {
                BarPayMethodLogDO done = methodLogMapper.selectOne(BarPayMethodLogDO::getRequestId, requestId);
                if (done != null) {
                    boolean targetMatch = payMethodId != null
                            ? Objects.equals(done.getToPayMethodId(), payMethodId)
                            : Objects.equals(done.getToMethod(), method);
                    if (done.getPaymentId().equals(paymentId) && targetMatch) {
                        return;
                    }
                    throw exception(REQUEST_ID_REUSED);
                }
            }
            if (order.getStatus() != BarOrderDO.STATUS_PAID && order.getStatus() != BarOrderDO.STATUS_OPEN) {
                throw exception(INPLACE_NOT_SETTLED);
            }
            BarPaymentDO payment = requirePayment(paymentId);
            if (!orderId.equals(payment.getOrderId())) {
                throw exception(REFUND_ORDER_INVALID);
            }
            if (payment.getStatus() != BarPaymentDO.STATUS_RECEIVED) {
                throw exception(REFUND_PAYMENT_NOT_RECEIVED);
            }
            if (DEPOSIT_REMARK.equals(payment.getRemark())) {
                throw exception(INPLACE_METHOD_INVALID);
            }
            if (isScan(payment.getMethod())) {
                throw exception(INPLACE_METHOD_CHANNEL);
            }
            if (!isOfflineChangeableSource(payment.getMethod())) {
                throw exception(INPLACE_METHOD_INVALID);
            }
            cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMethodDO target = payMethodService.resolveForChangeMethod(method, payMethodId);
            int targetLegacy = target.getLegacyMethod() == null ? BarPaymentDO.METHOD_CUSTOM : target.getLegacyMethod();
            boolean targetOffline = isOfflineChangeableSource(targetLegacy);
            if (!targetOffline) {
                // 非现金/自定义目标（如测试环境旧用例改微信/支付宝）：仅限已结清纯线下无退无签单整单；在座未结清与正式通道严禁改线上/会员/团购
                if (order.getStatus() != BarOrderDO.STATUS_PAID) {
                    throw exception(INPLACE_NOT_SETTLED);
                }
                if (!fakePay && isScan(targetLegacy)) {
                    throw exception(INPLACE_METHOD_CHANNEL);
                }
                if (!isScan(targetLegacy)) {
                    throw exception(INPLACE_METHOD_INVALID);
                }
                if (nz(order.getRefundAmount()) > 0) {
                    throw exception(INPLACE_METHOD_REFUNDED);
                }
                if (nz(order.getCreditAmount()) > 0 || hasActiveCredit(orderId)) {
                    throw exception(INPLACE_METHOD_INVALID);
                }
                List<BarPaymentDO> orderReceived = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                        .eq(BarPaymentDO::getOrderId, orderId)
                        .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED));
                if (orderReceived.isEmpty() || orderReceived.stream().anyMatch(p -> !isOfflineChangeableSource(p.getMethod()))) {
                    throw exception(INPLACE_METHOD_INVALID);
                }
            } else {
                // v1.7.0 #4：现金(3) <-> 已启用自定义线下方式(90) 严格按单笔 BarPaymentDO 守门，支持在座(STATUS_OPEN)与同桌含扫码/挂账混合批次；
                // 已结清且含已回款挂账单保留 v1.6.0 L3 P1-5 锁账红线
                if (order.getStatus() == BarOrderDO.STATUS_PAID && hasRepaidCredit(orderId)) {
                    throw exception(INPLACE_METHOD_INVALID);
                }
            }
            boolean sameTarget = payment.getPayMethodId() != null
                    ? payment.getPayMethodId().equals(target.getId())
                    : Objects.equals(payment.getMethod(), targetLegacy);
            if (sameTarget) {
                throw exception(INPLACE_METHOD_SAME);
            }
            if (nz(payment.getRefundedAmount()) != 0) {
                throw exception(INPLACE_METHOD_REFUNDED);
            }
            BarShiftLock.Held held = shiftLock.holdIfOpen();
            if (held == null || !held.id().equals(payment.getShiftId())) {
                throw exception(INPLACE_METHOD_SHIFT);
            }
            String fromName = BarPayMethodService.displayName(payment.getPayMethodName(), payment.getMethod(), payment.getGrouponPlatform());
            BarPayMethodLogDO log = new BarPayMethodLogDO();
            log.setOrderId(orderId);
            log.setPaymentId(paymentId);
            log.setFromMethod(payment.getMethod());
            log.setToMethod(targetLegacy);
            log.setFromPayMethodId(payment.getPayMethodId());
            log.setToPayMethodId(target.getId());
            log.setFromPayMethodName(fromName);
            log.setToPayMethodName(target.getName());
            log.setAmount(payment.getAmount());
            log.setChangedBy(SecurityFrameworkUtils.getLoginUserId());
            log.setChangedAt(LocalDateTime.now());
            log.setShiftId(held.id());
            log.setRequestId(requestId);
            methodLogMapper.insert(log);
            paymentMapper.update(null, new LambdaUpdateWrapper<BarPaymentDO>()
                    .eq(BarPaymentDO::getId, paymentId)
                    .set(BarPaymentDO::getMethod, targetLegacy)
                    .set(BarPaymentDO::getPayMethodId, target.getId())
                    .set(BarPaymentDO::getPayMethodName, target.getName())
                    .set(BarPaymentDO::getCountInRev, !Boolean.FALSE.equals(target.getCountInRev()))
                    .set(BarPaymentDO::getPerfRatio, target.getPerfRatio() == null ? 100 : target.getPerfRatio()));
            // 同步刷新最新未冲掉结清快照的支付方式与扣减业绩，确保交班/报表/业绩三方闭合
            settleService.refreshPayFreezeInTx(orderId, paymentId);
        });
    }

    private static boolean isOfflineChangeableSource(Integer method) {
        return method != null && (method == BarPaymentDO.METHOD_CASH || method == BarPaymentDO.METHOD_CUSTOM);
    }

    /** 6.2 低消补差怎么算只在这一处（搭台的按整桌算） */
    @Resource
    private BarMinSpendService minSpendService;

    // ========== 6.2：预订定金 ==========

    /** 预订定金那一笔收款的备注：靠它认出哪一笔是定金 */
    static final String DEPOSIT_REMARK = "预订定金";

    /**
     * 把预订定金记成这张单的一笔收款（预订到店开台、爽约没收时由 BarReservationService 调）。返回这一笔收款的编号。
     * 定金是早先收的微信、支付宝，这里直接记成已收到（不出码）；实收算在现在这一班、这个营业日。不触发自动结清。
     * kind：1 到店开的单 2 爽约没收记成的单，记在单上（reserve_kind）。
     * 单上的 deposit_amount 一直等于定金还留在这张单里的那部分：定金那一笔退了多少，它跟着减多少（见 refund）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long recordDeposit(Long orderId, Integer method, int amount, int kind) {
        BarOrderDO order = lockOrder(orderId);
        requireOpen(order);
        BarShiftLock.Held held = shiftLock.hold(DEPOSIT_REMARK);
        BarPaymentDO payment = new BarPaymentDO();
        payment.setOrderId(orderId);
        payment.setMethod(method);
        cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMethodDO depPm = payMethodService.findByLegacy(method, null);
        if (depPm != null) {
            payment.setPayMethodId(depPm.getId());
            payment.setPayMethodName(depPm.getName());
            payment.setCountInRev(!Boolean.FALSE.equals(depPm.getCountInRev()));
            payment.setPerfRatio(depPm.getPerfRatio() == null ? 100 : depPm.getPerfRatio());
        } else {
            payment.setCountInRev(Boolean.TRUE);
            payment.setPerfRatio(100);
        }
        payment.setAmount(amount);
        payment.setStatus(BarPaymentDO.STATUS_RECEIVED);
        payment.setRemark(DEPOSIT_REMARK);
        payment.setClearTable(false);
        payment.setReceivedBy(SecurityFrameworkUtils.getLoginUserId());
        payment.setPaidAt(LocalDateTime.now());
        payment.setShiftId(held.id());
        payment.setBizDate(held.bizDate());
        paymentMapper.insert(payment);
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, orderId)
                .set(BarOrderDO::getPaidAmount, nz(order.getPaidAmount()) + amount)
                .set(BarOrderDO::getDepositAmount, nz(order.getDepositAmount()) + amount)
                .set(BarOrderDO::getReserveKind, kind));
        return payment.getId();
    }

    /**
     * 带着定金的单结清：定金比消费还多的（单点多收了），把多的那一截从定金那一笔里退回去，再结清。返回退了多少分（不用退是 0）。
     * 多收的不是定金造成的（单上没有定金、定金那一笔不够退），照旧报"多收了 X 元，先退款"。人人能点（退的只能是定金多出来的那一截）。
     */
    public int settleWithDeposit(Long orderId) {
        return settleWithDeposit(orderId, false);
    }

    /** 仅当定金余款需要走真通道事务外原路退款时，由第一阶段锁定事务返回给外层 refundWithLocal */
    private record DepositChannelPlan(Long paymentId, int excess, int refundedBefore) {
    }

    /**
     * 1.0.8 必改 17：clearTable 结清以后顺手清台；
     * 若定金多出消费需要退还余款：现金定金强校验现金经手权限；真通道定金必须走 refundWithLocal（干跑校验 -> 事务外调通道 -> 事务内落账+结清），
     * 彻底杜绝非开放单误退真钱、事务内外 TOCTOU 触发 PAY_CHANNEL_IN_TX、重复 requestId 碰撞以及自调用丢事务。
     */
    public int settleWithDeposit(Long orderId, boolean clearTable) {
        Object step = cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> transactionTemplate.execute(tx -> {
            BarOrderDO order = lockOpenOrder(orderId);
            requireNoPendingVoid(orderId);
            if (hasPending(orderId)) {
                throw exception(PAY_HAS_PENDING);
            }
            Quote q = quote(order);
            int excess = Math.max(0, -q.getNormalDue());
            if (excess > 0) {
                BarPaymentDO dep = nz(order.getDepositAmount()) <= 0 ? null : paymentMapper.selectOne(new LambdaQueryWrapperX<BarPaymentDO>()
                        .eq(BarPaymentDO::getOrderId, orderId).eq(BarPaymentDO::getRemark, DEPOSIT_REMARK)
                        .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED).orderByDesc(BarPaymentDO::getId).last("LIMIT 1"));
                if (dep == null || dep.getAmount() - nz(dep.getRefundedAmount()) < excess) {
                    throw exception(PAY_OVERPAID, yuan(excess));
                }
                if (Integer.valueOf(BarPaymentDO.METHOD_CASH).equals(dep.getMethod())) {
                    permService.requireCash("退还现金定金余款");
                }
                BarPayChannelHook hook = isScan(dep.getMethod()) ? channelHook() : null;
                if (hook != null && hook.viaChannel(dep.getId())) {
                    return new DepositChannelPlan(dep.getId(), excess, nz(dep.getRefundedAmount()));
                }
                refund(dep.getId(), excess, "定金退余款", null, null, null);
            }
            settle(orderId, clearTable);
            return Integer.valueOf(excess);
        }));
        if (step instanceof Integer done) {
            return done;
        }
        DepositChannelPlan plan = (DepositChannelPlan) step;
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw exception(PAY_CHANNEL_IN_TX);
        }
        // 幂等键拼入退款前已退额：同笔并发/重试精准去重，反结账二次退余款自动获得新键
        String rid = "dep-excess-" + orderId + "-" + plan.paymentId() + "-" + plan.refundedBefore();
        Integer res = refundWithLocal(plan.paymentId(), plan.excess(), "定金退余款", rid, null, prep -> {
            if (prep != null && prep.dry()) {
                // 干跑阶段（调外部通道之前）：完整校验开放单、无待审/待付、余款一致及可结清，任一不满足立刻阻断不调通道
                BarOrderDO order = lockOpenOrder(orderId);
                requireNoPendingVoid(orderId);
                if (hasPending(orderId)) {
                    throw exception(PAY_HAS_PENDING);
                }
                Quote q = quote(order);
                int excess = Math.max(0, -q.getNormalDue());
                if (excess != plan.excess()) {
                    throw exception(excess > 0 ? PAY_OVERPAID : PAY_NOT_SETTLED, yuan(Math.abs(q.getNormalDue())));
                }
                refund(plan.paymentId(), plan.excess(), "定金退余款", rid, null, null, prep, null);
                settle(orderId, clearTable);
                return plan.excess();
            }
            // 真出款后本地落账阶段：通道真钱已退给客人，必须无条件先提交本地退款记录与 refundedAmount，绝不因并发加菜把已出款记录回滚
            refund(plan.paymentId(), plan.excess(), "定金退余款", rid, null, null, prep, null);
            return plan.excess();
        });
        // 退款已落库提交后，再在独立事务内执行结清（若 HTTP 往返期间发生加菜/退菜，已退定金准确落账，结清安全提示最新应收余额）
        cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> transactionTemplate.execute(tx -> {
            settle(orderId, clearTable);
            return null;
        }));
        return res == null ? 0 : res;
    }

    // ========== 6.2：低消 ==========

    /** 免低消、取消免低消。跟打折一样是让利，要岗位"最多优惠到"不是不许优惠的人（店主一定行）：这里用退款权限把关（Claude 定的，等用户核对） */
    @Transactional(rollbackFor = Exception.class)
    public void waiveMinSpend(Long orderId, boolean waived) {
        BarOrderDO order = lockOpenOrder(orderId);
        if (hasPending(orderId)) {
            throw exception(PAY_HAS_PENDING);
        }
        requireNoPendingVoid(orderId);
        Long waivedBy = waived ? SecurityFrameworkUtils.getLoginUserId() : null;
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, orderId)
                .set(BarOrderDO::getMinWaived, waived)
                .set(BarOrderDO::getMinWaivedBy, waivedBy));
        order.setMinWaived(waived);
        order.setMinWaivedBy(waivedBy);
        autoLower(order);
        // Carbon P1-1：退品/改优惠后重验本单已核销门店代金券门槛与上限，失格自动退券防凑单套利
        memberCouponService.recheckVouchersAfterChange(order);
        voucherFit.fit(order);
        // L3 Carbon R2 P0-1 路径 C：免低消后严禁使单点应付跌破本单活跃未回/已回挂账总额（防包厢挂账后免低消锁死负应收）
        Quote waiveQ = quote(order);
        requireCreditNotOverpaid(order, waiveQ);
        // 若免低消后非反结账单正好付清（有消费、无超收、无欠款、有实收），同步结清避免滞留 0 欠款进行中单；
        // 若存在超收（如全退后免低消暴露待退额），保持 STATUS_OPEN 由收银员原路退款
        if (!BarSettleService.inReopen(order)) {
            Quote q = waiveQ;
            if (q.getNormalDue() >= 0) {
                // Carbon P0-1：免低消后若已扣会员卡额超出剩余可刷品项（如低消补差原占 B1 被免掉、单上只剩 B3 禁卡品），拦停要求先退卡
                requireBucketInvariants(order, q);
            }
            if (q.getNormalDue() == 0 && q.getRemaining() == 0 && q.getPaid() > 0 && q.getPaid() <= q.getPayable() && q.getTotal() > 0) {
                close(order, false);
            } else if (q.getRemaining() > 0) {
                reconcileOpenSettledMarksInTx(order);
            }
        }
    }

    /** 1.5.0 #10（P0-6 + Carbon P2-2）：判断结清是否属于零净资金流（无待归班净收款且无签单挂账），供 close() 与批量清台预锁班次共享 */
    boolean isZeroCashFlowForClose(BarOrderDO order) {
        if (order == null) {
            return true;
        }
        return (nz(order.getPaidAmount()) - nz(order.getRefundAmount())) == 0
                && nz(order.getCreditAmount()) == 0;
    }

    /**
     * 1.5.0 Slice 1（Carbon P0-2 + Helium P1-1 统一收口）：
     * 当 STATUS_OPEN（非反结账）订单因退品/改优惠/切换会员价/恢复低消/撤代金券重新产生欠款（remaining > 0）时，
     * 严格基于真实有效收款（STATUS_RECEIVED 的 bar_payment.mark_items）与已核团购券重算批次 settled_mark：
     * - 若整单净实收为 0（纯代金券留桌场景），先清理可能由换品等流程残留的虚标 item.paid_mark；
     * - 仅保留每项计费单品均由真实按品收款覆盖（或团购全核）的批次 settled_mark=1，其余一律复位为 0，杜绝欠款批次假死「已结清」或锁死按品买单。
     */
    void reconcileOpenSettledMarksInTx(BarOrderDO order) {
        reconcileOpenSettledMarksInTx(order, false);
    }

    void reconcileOpenSettledMarksInTx(BarOrderDO order, boolean allowInReopen) {
        if (order == null || order.getId() == null
                || !Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(order.getStatus())
                || (!allowInReopen && BarSettleService.inReopen(order))) {
            return;
        }
        if (quote(order).getRemaining() <= 0) {
            return;
        }
        boolean hasRealNetPayOrCredit = (nz(order.getPaidAmount()) - nz(order.getRefundAmount()) > 0)
                || nz(order.getCreditAmount()) > 0;
        Set<Long> coveredByPayment = activeMarkedItemIds(order.getId());
        if (!coveredByPayment.isEmpty()) {
            hasRealNetPayOrCredit = true;
        }
        // Carbon P1-R2 + v1.7.0 #6：无论整单是否有其他批次实收/按单挂账，凡 paid_mark=true 但无真实有效收款或有效挂账（及同换品组兄弟）覆盖的单品一律复位 paid_mark=false
        List<BarOrderItemDO> markedItems = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .select(BarOrderItemDO::getId, BarOrderItemDO::getSwapRequestId)
                .eq(BarOrderItemDO::getOrderId, order.getId())
                .eq(BarOrderItemDO::getPaidMark, true));
        if (!markedItems.isEmpty()) {
            Set<Long> coveredSwapReqs = new HashSet<>();
            for (BarOrderItemDO mi : markedItems) {
                if (mi.getSwapRequestId() != null && coveredByPayment.contains(mi.getId())) {
                    coveredSwapReqs.add(mi.getSwapRequestId());
                }
            }
            List<Long> stalePaidMarkIds = new ArrayList<>();
            for (BarOrderItemDO mi : markedItems) {
                boolean covered = hasRealNetPayOrCredit && (coveredByPayment.contains(mi.getId())
                        || (mi.getSwapRequestId() != null && coveredSwapReqs.contains(mi.getSwapRequestId())));
                if (!covered) {
                    stalePaidMarkIds.add(mi.getId());
                }
            }
            if (!stalePaidMarkIds.isEmpty()) {
                itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                        .in(BarOrderItemDO::getId, stalePaidMarkIds)
                        .eq(BarOrderItemDO::getPaidMark, true)
                        .set(BarOrderItemDO::getPaidMark, false));
            }
        }
        List<BarOrderBatchDO> settledBatches = batchMapper.selectList(
                new LambdaQueryWrapperX<BarOrderBatchDO>()
                        .eq(BarOrderBatchDO::getOrderId, order.getId())
                        .eq(BarOrderBatchDO::getSettledMark, true));
        if (settledBatches.isEmpty()) {
            return;
        }
        List<Long> sbIds = settledBatches.stream().map(BarOrderBatchDO::getId).toList();
        Map<Long, List<BarOrderItemDO>> itemsByBatch = itemMapper.selectList(
                        new LambdaQueryWrapperX<BarOrderItemDO>().in(BarOrderItemDO::getBatchId, sbIds))
                .stream().collect(Collectors.groupingBy(BarOrderItemDO::getBatchId));
        List<Long> resetIds = new ArrayList<>();
        for (Long bid : sbIds) {
            List<BarOrderItemDO> bItems = itemsByBatch.getOrDefault(bid, List.of());
            boolean hasPaidBasis = false;
            boolean allIndependentlyPaid = true;
            for (BarOrderItemDO it : bItems) {
                int kind = BarOrderItemDO.kindOf(it.getKind());
                if (kind == BarOrderItemDO.KIND_IN_SET) {
                    continue;
                }
                int left = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()));
                int gift = Math.min(nz(it.getGiftQuantity()), left);
                int charged = Math.max(0, left - gift);
                if (charged <= 0) {
                    continue;
                }
                hasPaidBasis = true;
                if (kind == BarOrderItemDO.KIND_SET) {
                    if (couponQuery.recordedOf(order.getId(), it.getId()) < charged) {
                        allIndependentlyPaid = false;
                        break;
                    }
                } else if (!hasRealNetPayOrCredit || !Boolean.TRUE.equals(it.getPaidMark()) || !coveredByPayment.contains(it.getId())) {
                    allIndependentlyPaid = false;
                    break;
                }
            }
            if (!hasPaidBasis || !allIndependentlyPaid) {
                resetIds.add(bid);
            }
        }
        if (!resetIds.isEmpty()) {
            batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                    .in(BarOrderBatchDO::getId, resetIds)
                    .eq(BarOrderBatchDO::getSettledMark, true)
                    .set(BarOrderBatchDO::getSettledMark, false));
        }
    }

    // ========== 6.2：按品分账 ==========

    /**
     * 按品分账：勾几样酒先付掉（几个人各付各的）。返回这一笔收款的编号。
     * 钱的算法不变：这一笔就是一笔普通的收款，金额是这几行现在收钱的那部分（单价 × 没退没送的份数，减掉预设优惠让的），
     * 比单点还差的多就只收还差的（打过折、收过一部分的单会这样）。现金当场把这几行标成已付；扫码的等到账再标。
     * 收齐了也不自动结清（客人还坐着、还会再点）：等店员点"已付清 · 结束"（/bar/pay/settle）。
     * 只能勾单点的、没付过的、还在收钱的行；团购套餐不行（它只收自己的券）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long payItems(Long orderId, Integer method, List<Long> itemIds, String requestId) {
        return payItems(orderId, method, null, itemIds, requestId);
    }

    /** 1.3.0 Slice 3：客人扫码端按品自付入口，强制校验 scanOrderOn 与禁止自定义线下方式逃单 */
    @Transactional(rollbackFor = Exception.class)
    public Long payItemsForGuest(Long orderId, Integer method, Long payMethodId, List<Long> itemIds, String requestId) {
        SCAN_ORDER_CTX.set(Boolean.TRUE);
        try {
            return payItems(orderId, method, payMethodId, itemIds, requestId);
        } finally {
            SCAN_ORDER_CTX.remove();
        }
    }

    /** 1.3.0 Slice 3 (Carbon P0-2)：外部支付通道已扣真钱回调履约入口，放行入账防事后关开关造成回调死循环 */
    @Transactional(rollbackFor = Exception.class)
    public Long payItemsAfterChannelPaid(Long orderId, Integer method, List<Long> itemIds, String requestId) {
        CHANNEL_PAID_CTX.set(Boolean.TRUE);
        try {
            return payItems(orderId, method, null, itemIds, requestId);
        } finally {
            CHANNEL_PAID_CTX.remove();
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public Long payItems(Long orderId, Integer method, Long payMethodId, List<Long> itemIds, String requestId) {
        BarOrderDO order = lockOrder(orderId);
        if (itemIds == null || itemIds.isEmpty()) {
            throw exception(SPLIT_ITEMS_EMPTY);
        }
        List<Long> ids = itemIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (ids.isEmpty()) {
            throw exception(SPLIT_ITEMS_EMPTY);
        }
        String mark = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
        String rid = normRid(requestId);
        if (rid != null) {
            BarPaymentDO done = paymentMapper.selectOne(BarPaymentDO::getRequestId, rid);
            if (done != null) {
                boolean pmOk = (payMethodId != null || Integer.valueOf(BarPaymentDO.METHOD_CUSTOM).equals(done.getMethod()))
                        ? Objects.equals(done.getPayMethodId(), payMethodId)
                        : sameMethod(done.getMethod(), method);
                if (done.getOrderId().equals(orderId) && mark.equals(done.getMarkItems()) && pmOk) {
                    return done.getId();
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        requireOpen(order);
        // P0-1 / P0-4：按品付款拦截待审退品、换品及多选超额赠送关联的全部商品行
        requireItemsNotPending(orderId, ids);
        List<BarOrderItemDO> selectedItems = new ArrayList<>(ids.size());
        Set<Long> batchIds = new HashSet<>();
        for (Long id : ids) {
            BarOrderItemDO item = itemMapper.selectById(id);
            int charge = item == null ? 0 : nz(item.getQuantity()) - nz(item.getVoidQuantity()) - nz(item.getGiftQuantity());
            if (item == null || !orderId.equals(item.getOrderId()) || BarOrderItemDO.kindOf(item.getKind()) != BarOrderItemDO.KIND_NORMAL
                    || Boolean.TRUE.equals(item.getPaidMark()) || charge <= 0) {
                throw exception(SPLIT_ITEMS_INVALID);
            }
            selectedItems.add(item);
            if (item.getBatchId() != null) {
                batchIds.add(item.getBatchId());
            }
        }
        // 1.4.0 #4（Carbon P1-2）：复台后原已结清批次（settled_mark=true）严禁再次进入按品分账写脏 item.paid_mark
        if (!batchIds.isEmpty()) {
            List<BarOrderBatchDO> batches = batchMapper.selectBatchIds(batchIds);
            if (batches.stream().anyMatch(b -> b != null && Boolean.TRUE.equals(b.getSettledMark()))) {
                throw exception(SPLIT_ITEMS_INVALID);
            }
        }
        int sum = 0;
        for (BarOrderItemDO item : selectedItems) {
            int charge = nz(item.getQuantity()) - nz(item.getVoidQuantity()) - nz(item.getGiftQuantity());
            sum += Boolean.TRUE.equals(item.getSwapDiffPending())
                    ? nz(item.getSwapDiffAmount())
                    : Math.max(0, nz(item.getUnitPrice()) * charge - nz(item.getPromoOff()) - nz(item.getMemberPriceOff()));
        }
        Quote q = quote(order);
        requireNoIntersectingSplitPay(orderId, ids);
        int batchRemain = Math.max(0, sum - batchAlreadyPaid(orderId, mark));
        int amount = Math.min(batchRemain, q.getNormalDue());
        if (amount <= 0) {
            throw exception(SPLIT_NOTHING_DUE);
        }
        Long paymentId;
        KEEP_OPEN.set(true);
        try {
            paymentId = pay(orderId, method, payMethodId, amount, null, false, requestId, null, null);
        } finally {
            KEEP_OPEN.remove();
        }
        BarPaymentDO inserted = paymentMapper.selectById(paymentId);
        BarPaymentDO upd = new BarPaymentDO();
        upd.setId(paymentId);
        upd.setMarkItems(mark);
        paymentMapper.updateById(upd);
        if (inserted != null && !isScan(inserted.getMethod())) {
            markPaidItems(mark);
        }
        return paymentId;
    }

    /** 0.8.0 #6 按单/按品组合结账结果（现金即刻入账 + 扫码待付） */
    public record MixedPayItemsResult(Long cashPaymentId, Long scanPaymentId, Integer scanAmount) {}

    /**
     * 0.8.0 #6 按单/按品现金 + 微信/支付宝组合付款：
     * 单事务锁定订单，校验勾选商品应付总额，先记现金实收，再记微信/支付宝待付，两笔均带 markItems；
     * 扫码到账确认后自动把这批商品标为已付，渠道展示为「现金+微信已付 / 现金+支付宝已付」。
     */
    @Transactional(rollbackFor = Exception.class)
    public MixedPayItemsResult payItemsMixed(Long orderId, List<Long> itemIds, Integer cashAmount, Integer otherMethod, String requestId) {
        BarOrderDO order = lockOrder(orderId);
        if (itemIds == null || itemIds.isEmpty()) {
            throw exception(SPLIT_ITEMS_EMPTY);
        }
        if (otherMethod == null || !isScan(otherMethod)) {
            throw exception(PAY_METHOD_INVALID);
        }
        List<Long> ids = itemIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (ids.isEmpty()) {
            throw exception(SPLIT_ITEMS_EMPTY);
        }
        String mark = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
        String trimmedRid = normRid(requestId);
        String baseRid = trimmedRid == null ? null
                : (trimmedRid.length() > 34 ? trimmedRid.substring(trimmedRid.length() - 34) : trimmedRid);
        String cRid = baseRid == null ? null : baseRid + ":c";
        String oRid = baseRid == null ? null : baseRid + ":o";
        if (cRid != null) {
            BarPaymentDO doneC = paymentMapper.selectOne(BarPaymentDO::getRequestId, cRid);
            BarPaymentDO doneO = paymentMapper.selectOne(BarPaymentDO::getRequestId, oRid);
            if (doneC != null && doneO != null) {
                if (doneC.getOrderId().equals(orderId) && mark.equals(doneC.getMarkItems())
                        && Objects.equals(doneC.getAmount(), cashAmount) && sameMethod(doneO.getMethod(), otherMethod)) {
                    return new MixedPayItemsResult(doneC.getId(), doneO.getId(), doneO.getAmount());
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        requireOpen(order);
        requireItemsNotPending(orderId, ids);
        List<BarOrderItemDO> selectedMixedItems = new ArrayList<>(ids.size());
        Set<Long> mixedBatchIds = new HashSet<>();
        for (Long id : ids) {
            BarOrderItemDO item = itemMapper.selectById(id);
            int charge = item == null ? 0 : nz(item.getQuantity()) - nz(item.getVoidQuantity()) - nz(item.getGiftQuantity());
            if (item == null || !orderId.equals(item.getOrderId()) || BarOrderItemDO.kindOf(item.getKind()) != BarOrderItemDO.KIND_NORMAL
                    || Boolean.TRUE.equals(item.getPaidMark()) || charge <= 0) {
                throw exception(SPLIT_ITEMS_INVALID);
            }
            selectedMixedItems.add(item);
            if (item.getBatchId() != null) {
                mixedBatchIds.add(item.getBatchId());
            }
        }
        // 1.4.0 #4（Carbon P1-2）：复台后原已结清批次（settled_mark=true）严禁再次进入组合按品分账
        if (!mixedBatchIds.isEmpty()) {
            List<BarOrderBatchDO> batches = batchMapper.selectBatchIds(mixedBatchIds);
            if (batches.stream().anyMatch(b -> b != null && Boolean.TRUE.equals(b.getSettledMark()))) {
                throw exception(SPLIT_ITEMS_INVALID);
            }
        }
        int sum = 0;
        for (BarOrderItemDO item : selectedMixedItems) {
            int charge = nz(item.getQuantity()) - nz(item.getVoidQuantity()) - nz(item.getGiftQuantity());
            sum += Boolean.TRUE.equals(item.getSwapDiffPending())
                    ? nz(item.getSwapDiffAmount())
                    : Math.max(0, nz(item.getUnitPrice()) * charge - nz(item.getPromoOff()) - nz(item.getMemberPriceOff()));
        }
        Quote q = quote(order);
        requireNoIntersectingSplitPay(orderId, ids);
        int batchRemain = Math.max(0, sum - batchAlreadyPaid(orderId, mark));
        int amount = Math.min(batchRemain, q.getNormalDue());
        if (amount <= 0) {
            throw exception(SPLIT_NOTHING_DUE);
        }
        int cash = cashAmount == null ? 0 : cashAmount;
        if (cash <= 0 || cash >= amount) {
            throw exception(PAY_DISCOUNT_INVALID, "现金金额须大于 0 且小于本笔应付");
        }
        int scanAmt = amount - cash;
        Long cashPayId;
        Long scanPayId;
        KEEP_OPEN.set(true);
        try {
            cashPayId = pay(orderId, BarPaymentDO.METHOD_CASH, cash, null, false, cRid);
            BarPaymentDO updC = new BarPaymentDO();
            updC.setId(cashPayId);
            updC.setMarkItems(mark);
            paymentMapper.updateById(updC);
            scanPayId = pay(orderId, otherMethod, scanAmt, null, false, oRid);
            BarPaymentDO updO = new BarPaymentDO();
            updO.setId(scanPayId);
            updO.setMarkItems(mark);
            paymentMapper.updateById(updO);
        } finally {
            KEEP_OPEN.remove();
        }
        return new MixedPayItemsResult(cashPayId, scanPayId, scanAmt);
    }

    /** 1.0.8 必改 15：解析 markItems 逗号串为商品 ID 集合 */
    private static Set<Long> parseMarkItemIds(String mark) {
        if (mark == null || mark.isBlank()) {
            return Set.of();
        }
        Set<Long> set = new HashSet<>();
        for (String part : mark.split(",")) {
            String s = part.trim();
            if (!s.isEmpty()) {
                try {
                    set.add(Long.valueOf(s));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return set;
    }

    /**
     * 1.0.8 必改 15 + v1.7.0 #6 + L3 Carbon P1-6：查本单被有效净实收与活跃挂账（未回款/已回款）足额覆盖的全部商品 ID。
     * 按 markItems 集合聚合「净实收 + 活跃挂账」合计金额，仅当足额覆盖该组明细应付净额时才纳入覆盖集合，
     * 杜绝「部分现金 + 部分挂账」单边撤签或单边退现后残留 paidMark=true 锁死继续收款。
     */
    Set<Long> activeMarkedItemIds(Long orderId) {
        List<BarPaymentDO> pays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, orderId)
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .isNotNull(BarPaymentDO::getMarkItems));
        List<BarCreditTabDO> tabs = creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                .eq(BarCreditTabDO::getOrderId, orderId)
                .in(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID, BarCreditTabDO.STATUS_REPAID)
                .isNotNull(BarCreditTabDO::getMarkItems));
        Map<Set<Long>, Long> sumByGroup = new LinkedHashMap<>();
        Set<Long> allReferencedIds = new HashSet<>();
        for (BarPaymentDO p : pays) {
            int net = nz(p.getAmount()) - nz(p.getRefundedAmount());
            if (net > 0) {
                Set<Long> g = parseMarkItemIds(p.getMarkItems());
                if (!g.isEmpty()) {
                    sumByGroup.merge(g, (long) net, Long::sum);
                    allReferencedIds.addAll(g);
                }
            }
        }
        for (BarCreditTabDO t : tabs) {
            int amt = nz(t.getAmount());
            if (amt > 0) {
                Set<Long> g = parseMarkItemIds(t.getMarkItems());
                if (!g.isEmpty()) {
                    sumByGroup.merge(g, (long) amt, Long::sum);
                    allReferencedIds.addAll(g);
                }
            }
        }
        if (sumByGroup.isEmpty()) {
            return Set.of();
        }
        BarOrderDO ord = orderMapper.selectById(orderId);
        int rate = ord != null && ord.getDiscountRate() != null && ord.getDiscountRate() > 0 && ord.getDiscountRate() < 100
                ? ord.getDiscountRate() : 100;
        // L3 Carbon R2 P2-1(b)：纳入团购代金券优惠与无 markItems 的整单非套餐预收/代金券实收，并扣除已被无 paidMark 的已结批次占用的额度
        long orderLevelOff = ord == null ? 0L
                : (long) nz(ord.getReduceAmount()) + nz(ord.getAutoWipeOff())
                + nz(ord.getVoucherDiscountAmount()) + nz(ord.getGrouponOff());
        long unmarkedNormalPayNet = 0L;
        List<BarPaymentDO> unmarkedPays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, orderId)
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .isNull(BarPaymentDO::getMarkItems));
        for (BarPaymentDO up : unmarkedPays) {
            if (up == null) continue;
            if (Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(up.getMethod())
                    && Integer.valueOf(BarPaymentDO.GROUPON_SET).equals(up.getGrouponType())) {
                continue;
            }
            unmarkedNormalPayNet += Math.max(0L, (long) nz(up.getAmount()) - nz(up.getRefundedAmount()));
        }
        List<BarCreditTabDO> wholeTabs = creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                .eq(BarCreditTabDO::getOrderId, orderId)
                .in(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID, BarCreditTabDO.STATUS_REPAID)
                .isNull(BarCreditTabDO::getBatchId)
                .isNull(BarCreditTabDO::getMarkItems));
        for (BarCreditTabDO wt : wholeTabs) {
            if (wt != null) {
                unmarkedNormalPayNet += Math.max(0L, nz(wt.getAmount()));
            }
        }
        long unmarkedSettledBatchDue = 0L;
        List<BarOrderBatchDO> settledBatches = batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                .eq(BarOrderBatchDO::getOrderId, orderId)
                .eq(BarOrderBatchDO::getSettledMark, true)
                .eq(BarOrderBatchDO::getPrepayCanceled, false));
        if (!settledBatches.isEmpty()) {
            List<Long> sbIds = settledBatches.stream().map(BarOrderBatchDO::getId).filter(Objects::nonNull).toList();
            if (!sbIds.isEmpty()) {
                long rawUnmarkedSettled = 0L;
                for (BarOrderItemDO sbi : itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .in(BarOrderItemDO::getBatchId, sbIds))) {
                    if (sbi == null || BarOrderItemDO.kindOf(sbi.getKind()) != BarOrderItemDO.KIND_NORMAL) continue;
                    if (Boolean.TRUE.equals(sbi.getPaidMark()) || allReferencedIds.contains(sbi.getId())) continue;
                    int avail = Math.max(0, nz(sbi.getQuantity()) - nz(sbi.getVoidQuantity()));
                    int charge = Math.max(0, avail - nz(sbi.getGiftQuantity()));
                    if (charge > 0) {
                        rawUnmarkedSettled += Math.max(0L, (long) nz(sbi.getUnitPrice()) * charge - nz(sbi.getPromoOff()) - nz(sbi.getMemberPriceOff()));
                    }
                }
                unmarkedSettledBatchDue = rate < 100 && rawUnmarkedSettled > 0L
                        ? BarGrouponMath.afterRate((int) Math.min(Integer.MAX_VALUE, rawUnmarkedSettled), rate)
                        : rawUnmarkedSettled;
            }
        }
        long availOrderPool = Math.max(0L, orderLevelOff + unmarkedNormalPayNet - unmarkedSettledBatchDue);
        Map<Long, BarOrderItemDO> itemMap = new HashMap<>();
        for (BarOrderItemDO it : itemMapper.selectBatchIds(allReferencedIds)) {
            if (it != null && it.getId() != null && orderId.equals(it.getOrderId())) {
                itemMap.put(it.getId(), it);
            }
        }
        Set<Long> covered = new HashSet<>();
        for (Map.Entry<Set<Long>, Long> en : sumByGroup.entrySet()) {
            Set<Long> group = en.getKey();
            long paidAndCred = en.getValue();
            if (paidAndCred <= 0L) {
                continue;
            }
            long rawGroupDue = 0L;
            for (Long iid : group) {
                BarOrderItemDO it = itemMap.get(iid);
                if (it == null) {
                    continue;
                }
                int avail = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()));
                int charge = Math.max(0, avail - nz(it.getGiftQuantity()));
                if (charge <= 0) {
                    continue;
                }
                if (Boolean.TRUE.equals(it.getSwapDiffPending())) {
                    rawGroupDue += Math.max(0L, nz(it.getSwapDiffAmount()));
                } else {
                    rawGroupDue += Math.max(0L, (long) nz(it.getUnitPrice()) * charge - nz(it.getPromoOff()) - nz(it.getMemberPriceOff()));
                }
            }
            long discountedDue = rate < 100 && rawGroupDue > 0L
                    ? BarGrouponMath.afterRate((int) Math.min(Integer.MAX_VALUE, rawGroupDue), rate)
                    : rawGroupDue;
            long minNeed = discountedDue <= 0L ? 0L : Math.max(1L, discountedDue - availOrderPool);
            if (rawGroupDue <= 0L || paidAndCred >= minNeed) {
                covered.addAll(group);
            }
        }
        return covered;
    }

    /** 1.0.8 必改 15 + v1.7.0 #6：检测是否存在与当前勾选项有交集但不完全相等的有效按品分账收款或活跃挂账 */
    private boolean hasIntersectingSplitPay(Long orderId, List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return false;
        }
        Set<Long> reqSet = new HashSet<>(ids);
        List<BarPaymentDO> pays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, orderId)
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .isNotNull(BarPaymentDO::getMarkItems));
        for (BarPaymentDO p : pays) {
            if (nz(p.getAmount()) - nz(p.getRefundedAmount()) <= 0) {
                continue;
            }
            Set<Long> pSet = parseMarkItemIds(p.getMarkItems());
            if (pSet.isEmpty() || pSet.equals(reqSet)) {
                continue;
            }
            for (Long id : reqSet) {
                if (pSet.contains(id)) {
                    return true;
                }
            }
        }
        List<BarCreditTabDO> tabs = creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                .eq(BarCreditTabDO::getOrderId, orderId)
                .in(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID, BarCreditTabDO.STATUS_REPAID)
                .isNotNull(BarCreditTabDO::getMarkItems));
        for (BarCreditTabDO t : tabs) {
            if (nz(t.getAmount()) <= 0) {
                continue;
            }
            Set<Long> tSet = parseMarkItemIds(t.getMarkItems());
            if (tSet.isEmpty() || tSet.equals(reqSet)) {
                continue;
            }
            for (Long id : reqSet) {
                if (tSet.contains(id)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void requireNoIntersectingSplitPay(Long orderId, List<Long> ids) {
        if (hasIntersectingSplitPay(orderId, ids)) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException(
                    "所选商品包含未结清的组合分账收款，请先按原组合结清或退款后再拆分");
        }
    }

    /** 0.8.0 #6/#13 + L3 Carbon P1-6 计算本批商品（markItems == mark）此前已经实收或已挂账覆盖的净额 */
    private int batchAlreadyPaid(Long orderId, String mark) {
        if (mark == null || mark.isBlank()) {
            return 0;
        }
        List<BarPaymentDO> pays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, orderId)
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .eq(BarPaymentDO::getMarkItems, mark));
        int paid = 0;
        for (BarPaymentDO p : pays) {
            paid += Math.max(0, nz(p.getAmount()) - nz(p.getRefundedAmount()));
        }
        List<BarCreditTabDO> tabs = creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                .eq(BarCreditTabDO::getOrderId, orderId)
                .in(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID, BarCreditTabDO.STATUS_REPAID)
                .eq(BarCreditTabDO::getMarkItems, mark));
        for (BarCreditTabDO t : tabs) {
            paid += Math.max(0, nz(t.getAmount()));
        }
        return paid;
    }

    /**
     * 0.8.0 #3 按商品明细返回实际收款方式标识（cash / wx / ali / card / cash+wx / cash+ali / mix）
     */
    public Map<Long, String> paidMethodsByItem(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Map.of();
        }
        List<BarPaymentDO> pays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .in(BarPaymentDO::getOrderId, orderIds)
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .isNotNull(BarPaymentDO::getMarkItems)
                .orderByAsc(BarPaymentDO::getId));
        Map<Long, LinkedHashSet<String>> byItem = new HashMap<>();
        for (BarPaymentDO p : pays) {
            if (p.getMarkItems() == null || p.getMarkItems().isBlank() || p.getMethod() == null) {
                continue;
            }
            if (nz(p.getAmount()) - nz(p.getRefundedAmount()) <= 0) {
                continue;
            }
            String token = p.getMethod() == BarPaymentDO.METHOD_CASH ? "cash"
                    : p.getMethod() == BarPaymentDO.METHOD_ALIPAY ? "ali"
                    : p.getMethod() == BarPaymentDO.METHOD_MEMBER ? "card"
                    : p.getMethod() == BarPaymentDO.METHOD_WECHAT ? "wx"
                    : BarPayMethodService.displayName(p.getPayMethodName(), p.getMethod(), p.getGrouponPlatform());
            for (String s : p.getMarkItems().split(",")) {
                if (s == null || s.isBlank()) {
                    continue;
                }
                try {
                    long iid = Long.parseLong(s.trim());
                    byItem.computeIfAbsent(iid, k -> new LinkedHashSet<>()).add(token);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        // v1.7.0 #6：同步纳入按单/按品有效挂账（未回款/已回款）覆盖的商品明细
        List<BarCreditTabDO> cTabs = creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                .in(BarCreditTabDO::getOrderId, orderIds)
                .in(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID, BarCreditTabDO.STATUS_REPAID)
                .isNotNull(BarCreditTabDO::getMarkItems)
                .orderByAsc(BarCreditTabDO::getId));
        for (BarCreditTabDO ct : cTabs) {
            if (ct.getMarkItems() == null || ct.getMarkItems().isBlank()) {
                continue;
            }
            for (String s : ct.getMarkItems().split(",")) {
                if (s == null || s.isBlank()) {
                    continue;
                }
                try {
                    long iid = Long.parseLong(s.trim());
                    byItem.computeIfAbsent(iid, k -> new LinkedHashSet<>()).add("credit");
                } catch (NumberFormatException ignored) {
                }
            }
        }
        Map<Long, String> res = new HashMap<>();
        for (Map.Entry<Long, LinkedHashSet<String>> e : byItem.entrySet()) {
            Set<String> ms = e.getValue();
            if (ms.size() == 1) {
                res.put(e.getKey(), ms.iterator().next());
            } else if (ms.size() == 2 && ms.contains("cash") && ms.contains("wx")) {
                res.put(e.getKey(), "cash+wx");
            } else if (ms.size() == 2 && ms.contains("cash") && ms.contains("ali")) {
                res.put(e.getKey(), "cash+ali");
            } else if (ms.size() > 1) {
                res.put(e.getKey(), "mix");
            }
        }
        return res;
    }

    /** 0.9.0 P0-4：检查目标商品集合中是否有任意一项处于待审退品/换品/多选超额赠送中 */
    private void requireItemsNotPending(Long orderId, Collection<Long> ids) {
        if (orderId == null || ids == null || ids.isEmpty()) {
            return;
        }
        List<cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO> list = voidRequestMapper.selectList(
                new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO>()
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO::getOrderId, orderId)
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO::getStatus, cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO.STATUS_PENDING));
        Set<Long> idSet = new HashSet<>(ids);
        for (cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO r : list) {
            for (Long pid : BarVoidApprovalService.coveredItemIds(r)) {
                if (idSet.contains(pid)) {
                    throw exception(VOID_APPROVAL_BLOCKS_PAY);
                }
            }
        }
    }

    private void markPaidItems(String mark) {
        if (mark == null || mark.isBlank()) {
            return;
        }
        Set<Long> releasedSwapBatches = new HashSet<>();
        Set<Long> touchedBatches = new HashSet<>();
        Set<Long> releasedSwapReqIds = new HashSet<>();
        Long orderId = null;
        for (String id : mark.split(",")) {
            Long itemId = Long.valueOf(id.trim());
            BarOrderItemDO cur = itemMapper.selectById(itemId);
            BarOrderItemDO upd = new BarOrderItemDO();
            upd.setId(itemId);
            upd.setPaidMark(true);
            if (cur != null) {
                orderId = cur.getOrderId();
                if (cur.getBatchId() != null) {
                    touchedBatches.add(cur.getBatchId());
                }
                if (Boolean.TRUE.equals(cur.getSwapDiffPending())) {
                    upd.setHeld(false);
                    upd.setSwapDiffPending(false);
                    if (cur.getBatchId() != null) {
                        releasedSwapBatches.add(cur.getBatchId());
                    }
                    if (cur.getSwapRequestId() != null) {
                        releasedSwapReqIds.add(cur.getSwapRequestId());
                    }
                }
            }
            itemMapper.updateById(upd);
        }
        // 0.9.6 #7 多商品换品待补差：同一换品单下其余新品行同步解除挂起标已付
        if (orderId != null && !releasedSwapReqIds.isEmpty()) {
            List<BarOrderItemDO> siblings = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getOrderId, orderId)
                    .in(BarOrderItemDO::getSwapRequestId, releasedSwapReqIds)
                    .eq(BarOrderItemDO::getSwapDiffPending, true));
            for (BarOrderItemDO sib : siblings) {
                BarOrderItemDO su = new BarOrderItemDO();
                su.setId(sib.getId());
                su.setPaidMark(true);
                su.setHeld(false);
                su.setSwapDiffPending(false);
                itemMapper.updateById(su);
                if (sib.getBatchId() != null) {
                    releasedSwapBatches.add(sib.getBatchId());
                }
            }
            // 1.0.10-rc3 P1-3：按品补差付清后回补原未出品/等叫商品估清并迁移原收款 markItems
            voidApprovalService.onSwapDiffSettledInTx(orderId, releasedSwapReqIds);
        }
        LocalDateTime now = LocalDateTime.now();
        BarOrderDO orderObj = orderId == null ? null : orderMapper.selectById(orderId);
        for (Long bid : releasedSwapBatches) {
            BarOrderBatchDO b = new BarOrderBatchDO();
            b.setId(bid);
            b.setMade(true);
            b.setMadeAt(now);
            batchMapper.updateById(b);
            // 1.3.0 Slice 6A（Carbon P1-2）：按品付清换品补差释放后，异步触发出品单+传菜单
            if (orderObj != null) {
                List<BarOrderItemDO> swapItems = itemMapper.selectList(BarOrderItemDO::getBatchId, bid);
                printerService.dispatchItemsFiredAfterCommit(orderObj, swapItems, bid, "swap:release:batch:" + bid, "换品补差付清");
            }
        }
        // 0.9.6 #4 按品分账付清某未结批次全部商品后，原子释放该未结批次出吧台票
        if (orderId != null && !touchedBatches.isEmpty()) {
            for (Long bid : touchedBatches) {
                BarOrderBatchDO batch = batchMapper.selectById(bid);
                if (batch != null && Boolean.TRUE.equals(batch.getPrepayPending()) && !Boolean.TRUE.equals(batch.getPrepayCanceled())
                        && isPrepayBatchFullyPaid(orderId, bid)) {
                    releaseSinglePrepayBatch(orderObj, batch, now);
                }
            }
        }
    }

    /** 0.9.11 Bug#1 & #14 撤销团购验券结果 */
    public record UndoGrouponResult(Long refundId, boolean autoVoidedItem, String grouponName, String couponCode) {}

    /**
     * 0.9.11 Bug#1（Option A）：结账页撤销已核销团购券。
     * - 仅允许进行中订单（已结账历史单走订单详情退款）；先锁单再查幂等 requestId；
     * - 走 BarRefundDO 标准冲红流程（永不物理删 bar_payment，同步释放 coupon_active=null 允许同券码重核）；
     * - 若该团购商品为「扫码验券新挂入」（batch.remark="团购扫码核销"）且撤销后已核张数归零，则原子作废该团购套餐及其子杯行（不记退品损耗）；
     * - 若该券为「抵扣已点团购商品」，则保留该团购商品并自动恢复为待核销状态。
     */
    public UndoGrouponResult undoGrouponVerify(Long paymentId, String reason, String requestId) {
        BarPaymentDO asked = requirePayment(paymentId);
        Long orderId = asked.getOrderId();
        String rid = normRid(requestId);
        String cleanReason = (reason == null || reason.isBlank()) ? "结账页撤销团购验券" : reason.trim();
        if (cleanReason.length() > REASON_MAX) {
            cleanReason = cleanReason.substring(0, REASON_MAX);
        }
        final String finalReason = cleanReason;
        return cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> transactionTemplate.execute(tx -> {
            BarOrderDO order = lockOrder(orderId);
            if (rid != null) {
                BarRefundDO done = refundMapper.selectOne(BarRefundDO::getRequestId, rid);
                if (done != null) {
                    if (done.getPaymentId().equals(paymentId)) {
                        boolean wasVoided = false;
                        if (asked.getGrouponItemId() != null) {
                            BarOrderItemDO si = itemMapper.selectById(asked.getGrouponItemId());
                            wasVoided = si != null && nz(si.getVoidQuantity()) >= nz(si.getQuantity());
                        }
                        return new UndoGrouponResult(done.getId(), wasVoided, asked.getGrouponName(), asked.getCouponCode());
                    }
                    throw exception(REQUEST_ID_REUSED);
                }
            }
            requireOpen(order);
            requireNoPendingVoid(orderId);
            if (hasPending(orderId)) {
                throw exception(PAY_HAS_PENDING);
            }
            BarPaymentDO payment = requirePayment(paymentId);
            if (!orderId.equals(payment.getOrderId())) {
                throw exception(BATCH_MOVED);
            }
            if (payment.getStatus() != BarPaymentDO.STATUS_RECEIVED) {
                throw exception(REFUND_PAYMENT_NOT_RECEIVED);
            }
            if (!Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(payment.getMethod())) {
                throw exception(GROUPON_INVALID, "该笔记录不是团购券");
            }
            if (nz(payment.getRefundedAmount()) != 0) {
                throw exception(GROUPON_REFUND_WHOLE, yuan(payment.getAmount()));
            }

            boolean shouldAutoVoid = false;
            BarOrderItemDO setItem = null;
            BarOrderBatchDO setBatch = null;
            List<BarOrderItemDO> setChildren = List.of();
            if (Integer.valueOf(BarPaymentDO.GROUPON_SET).equals(payment.getGrouponType()) && payment.getGrouponItemId() != null) {
                setItem = itemMapper.selectById(payment.getGrouponItemId());
                if (setItem != null && orderId.equals(setItem.getOrderId())
                        && BarOrderItemDO.kindOf(setItem.getKind()) == BarOrderItemDO.KIND_SET
                        && nz(setItem.getQuantity()) - nz(setItem.getVoidQuantity()) > 0) {
                    setBatch = setItem.getBatchId() == null ? null : batchMapper.selectById(setItem.getBatchId());
                    if (setBatch != null && "团购扫码核销".equals(setBatch.getRemark())
                            && couponQuery.recordedOf(orderId, setItem.getId()) <= 1) {
                        // Opus 5.5 P1 防跑冒滴漏红线：扫码新挂套餐已出吧台票，撤销自动作废必须同时具备「退款 + 退单」双权限
                        permService.requireVoid();
                        shouldAutoVoid = true;
                        setChildren = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                                .eq(BarOrderItemDO::getOrderId, orderId)
                                .eq(BarOrderItemDO::getParentId, setItem.getId()));
                        // 若该扫码新挂套餐内酒水已被存酒，先触发存酒拦截，杜绝先存酒后撤销白嫖
                        Collection<BarVoidCheckHook> hooks = applicationContext.getBeansOfType(BarVoidCheckHook.class).values();
                        if (!hooks.isEmpty() && !setChildren.isEmpty()) {
                            List<BarVoidCheckHook.Cut> cuts = new ArrayList<>();
                            for (BarOrderItemDO cup : setChildren) {
                                int avail = nz(cup.getQuantity()) - nz(cup.getVoidQuantity());
                                if (avail > 0) {
                                    cuts.add(new BarVoidCheckHook.Cut(cup, avail));
                                }
                            }
                            if (!cuts.isEmpty()) {
                                hooks.forEach(h -> h.beforeVoid(order, cuts));
                            }
                        }
                    }
                }
            }

            // 1) 标准红冲该团购券收款（写 BarRefundDO、置 coupon_active=null、扣回 grouponPaid）
            Long refundId = refund(paymentId, payment.getAmount(), finalReason, rid, null, null, null);

            // 2) 若为扫码新挂且撤销后该行已核张数归零，原子作废该扫码新挂套餐行及子杯，并按是否已出品记入退单风控账本
            boolean autoVoided = false;
            if (shouldAutoVoid && setItem != null && couponQuery.recordedOf(orderId, setItem.getId()) == 0) {
                int removeAmt = nz(setItem.getAmount());
                int availSetQty = Math.max(0, nz(setItem.getQuantity()) - nz(setItem.getVoidQuantity()));
                boolean batchMade = setBatch != null && Boolean.TRUE.equals(setBatch.getMade());
                BarOrderItemDO updSet = new BarOrderItemDO();
                updSet.setId(setItem.getId());
                updSet.setVoidQuantity(nz(setItem.getQuantity()));
                updSet.setVoidMadeQuantity(batchMade ? nz(setItem.getQuantity()) : nz(setItem.getVoidMadeQuantity()));
                updSet.setAmount(0);
                itemMapper.updateById(updSet);
                for (BarOrderItemDO cup : setChildren) {
                    if (nz(cup.getQuantity()) - nz(cup.getVoidQuantity()) <= 0) {
                        continue;
                    }
                    BarOrderItemDO updCup = new BarOrderItemDO();
                    updCup.setId(cup.getId());
                    updCup.setVoidQuantity(nz(cup.getQuantity()));
                    updCup.setVoidMadeQuantity(batchMade ? nz(cup.getQuantity()) : nz(cup.getVoidMadeQuantity()));
                    updCup.setAmount(0);
                    itemMapper.updateById(updCup);
                }
                if (setBatch != null) {
                    batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                            .eq(BarOrderBatchDO::getId, setBatch.getId())
                            .set(BarOrderBatchDO::getItemCount, 0)
                            .set(BarOrderBatchDO::getAmount, 0));
                }
                if (availSetQty > 0) {
                    BarShiftLock.Held held = shiftLock.hold("撤销验券作废");
                    String adjReason = ("撤销验券自动作废：" + finalReason);
                    if (adjReason.length() > REASON_MAX) {
                        adjReason = adjReason.substring(0, REASON_MAX);
                    }
                    BarOrderAdjustDO adj = new BarOrderAdjustDO();
                    adj.setOrderId(orderId);
                    adj.setBatchId(setItem.getBatchId());
                    adj.setItemId(setItem.getId());
                    adj.setType(BarOrderAdjustDO.TYPE_VOID);
                    adj.setProductName(setItem.getProductName() == null ? "团购套餐" : setItem.getProductName());
                    adj.setQuantity(availSetQty);
                    adj.setAmount(removeAmt);
                    adj.setReason(adjReason);
                    adj.setOperatedBy(SecurityFrameworkUtils.getLoginUserId());
                    adj.setOperatedAt(LocalDateTime.now());
                    adj.setShiftId(held.id());
                    adj.setBizDate(held.bizDate());
                    adj.setFromGift(false);
                    adj.setAfterMade(batchMade);
                    adj.setVoidPart(BarOrderAdjustDO.VOID_PART_CHARGED);
                    adjustMapper.insert(adj);
                    // 1.3.0 Slice 6A（Carbon P1-2）：撤销团购验券自动作废套餐及子杯，异步触发出品退单+传菜退单
                    BarOrderDO voidOrderSnap = orderMapper.selectById(orderId);
                    printerService.dispatchVoidAfterCommit(voidOrderSnap, setItem, availSetQty, adj.getId(), adjReason, setChildren);
                }
                BarOrderDO freshOrder = orderMapper.selectById(orderId);
                int newTotal = Math.max(0, nz(freshOrder.getTotalAmount()) - removeAmt);
                int newSet = Math.max(0, nz(freshOrder.getGrouponAmount()) - removeAmt);
                orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                        .eq(BarOrderDO::getId, orderId)
                        .set(BarOrderDO::getTotalAmount, newTotal)
                        .set(BarOrderDO::getGrouponAmount, newSet));
                freshOrder.setTotalAmount(newTotal);
                freshOrder.setGrouponAmount(newSet);
                totalNotifier.changed(freshOrder);
                afterTotalChanged(freshOrder, false, true);
                autoVoided = true;
            }
            return new UndoGrouponResult(refundId, autoVoided, payment.getGrouponName(), payment.getCouponCode());
        }));
    }

    /** 0.9.11 Bug#2：永久停止本单所有未结批次的自动取消倒计时（需在锁单事务内调用） */
    private void stopPrepayCountdown(Long orderId) {
        if (orderId == null) {
            return;
        }
        batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                .eq(BarOrderBatchDO::getOrderId, orderId)
                .eq(BarOrderBatchDO::getPrepayPending, true)
                .eq(BarOrderBatchDO::getPrepayCanceled, false)
                .isNotNull(BarOrderBatchDO::getPrepayExpireAt)
                .set(BarOrderBatchDO::getPrepayExpireAt, null));
    }

    /** 0.9.6 #4 释放订单上已付清的先付后出票未结批次（调用前订单已加行锁） */
    void releasePrepayBatches(BarOrderDO order) {
        List<BarOrderBatchDO> pending = batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                .eq(BarOrderBatchDO::getOrderId, order.getId())
                .eq(BarOrderBatchDO::getPrepayPending, true)
                .eq(BarOrderBatchDO::getPrepayCanceled, false));
        if (pending.isEmpty()) {
            return;
        }
        Quote q = quote(order);
        boolean allPaid = q.getNormalDue() <= 0 && q.getSetDue() <= 0;
        LocalDateTime now = LocalDateTime.now();
        for (BarOrderBatchDO batch : pending) {
            if (allPaid || isPrepayBatchFullyPaid(order.getId(), batch.getId())) {
                releaseSinglePrepayBatch(order, batch, now);
            }
        }
    }

    private boolean isPrepayBatchFullyPaid(Long orderId, Long batchId) {
        List<BarOrderItemDO> items = itemMapper.selectList(BarOrderItemDO::getBatchId, batchId);
        if (items.isEmpty()) {
            return false;
        }
        for (BarOrderItemDO it : items) {
            int kind = BarOrderItemDO.kindOf(it.getKind());
            if (kind == BarOrderItemDO.KIND_IN_SET) {
                continue;
            }
            int avail = nz(it.getQuantity()) - nz(it.getVoidQuantity());
            if (avail <= 0) {
                continue;
            }
            if (kind == BarOrderItemDO.KIND_SET) {
                if (couponQuery.recordedOf(orderId, it.getId()) < avail) {
                    return false;
                }
            } else {
                int charged = Math.max(0, avail - nz(it.getGiftQuantity()));
                if (charged > 0 && !Boolean.TRUE.equals(it.getPaidMark())) {
                    return false;
                }
            }
        }
        return true;
    }

    private void releaseSinglePrepayBatch(BarOrderDO order, BarOrderBatchDO batch, LocalDateTime now) {
        Long me = SecurityFrameworkUtils.getLoginUserId();
        batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                .eq(BarOrderBatchDO::getId, batch.getId())
                .set(BarOrderBatchDO::getPrepayPending, false)
                .set(BarOrderBatchDO::getPrepayExpireAt, null)
                .set(BarOrderBatchDO::getMade, true)
                .set(BarOrderBatchDO::getMadeBy, me != null ? me : batch.getOrderedBy())
                .set(BarOrderBatchDO::getMadeAt, now));
        List<BarOrderItemDO> items = itemMapper.selectList(BarOrderItemDO::getBatchId, batch.getId());
        for (BarOrderItemDO it : items) {
            if (Boolean.TRUE.equals(it.getHeld()) && !Boolean.TRUE.equals(it.getSwapDiffPending())) {
                BarOrderItemDO upd = new BarOrderItemDO();
                upd.setId(it.getId());
                upd.setHeld(false);
                itemMapper.updateById(upd);
                it.setHeld(false);
            }
        }
        // 1.3.0 Slice 6A：先付挂起批次付清释放出品后，事务提交异步触发出品单+传菜单（与下单共用 batchId 幂等键）
        if (!items.isEmpty()) {
            printerService.dispatchOrderPlacedAfterCommit(order, batch, items);
        }
    }

    /** 0.9.0 #9 → 1.5.0 #8（P1-2 包级可见）：高价换品补差付清/代金券抵清后解除本单待补差商品挂起状态并自动出吧台票 */
    void releasePendingSwapItems(BarOrderDO order) {
        releasePendingSwapItems(order, true);
    }

    /**
     * 1.5.0 Slice 1（Helium P1-1 + Carbon P0-2）：
     * markPaid=true 仅用于真实收款到账（received）或最终结清（close）；
     * 代金券抵清留桌（keptOpenSettled）传 markPaid=false，解除挂起与出票但绝不伪造 item.paid_mark=true，确保撤券后可完整复位。
     */
    void releasePendingSwapItems(BarOrderDO order, boolean markPaid) {
        Quote q = quote(order);
        if (q.getNormalDue() > 0) {
            return;
        }
        List<BarOrderItemDO> pendingSwaps = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, order.getId())
                .eq(BarOrderItemDO::getSwapDiffPending, true));
        if (pendingSwaps.isEmpty()) {
            return;
        }
        Set<Long> batchIds = new HashSet<>();
        Set<Long> releasedSwapReqIds = new java.util.LinkedHashSet<>();
        for (BarOrderItemDO it : pendingSwaps) {
            BarOrderItemDO upd = new BarOrderItemDO();
            upd.setId(it.getId());
            upd.setHeld(false);
            upd.setSwapDiffPending(false);
            if (markPaid) {
                upd.setPaidMark(true);
            }
            itemMapper.updateById(upd);
            if (it.getBatchId() != null) {
                batchIds.add(it.getBatchId());
            }
            if (it.getSwapRequestId() != null) {
                releasedSwapReqIds.add(it.getSwapRequestId());
            }
        }
        LocalDateTime now = LocalDateTime.now();
        for (Long bid : batchIds) {
            BarOrderBatchDO b = new BarOrderBatchDO();
            b.setId(bid);
            b.setMade(true);
            b.setMadeAt(now);
            batchMapper.updateById(b);
            // 1.3.0 Slice 6A（Carbon P1-2）：整单补差付清释放待补差换品批次，异步触发出品单+传菜单
            List<BarOrderItemDO> swapItems = itemMapper.selectList(BarOrderItemDO::getBatchId, bid);
            printerService.dispatchItemsFiredAfterCommit(order, swapItems, bid, "swap:release:batch:" + bid, "换品补差付清");
        }
        // 1.0.10-rc3 P1-3：整单补差付清后回补原未出品/等叫商品估清并迁移原收款 markItems
        if (!releasedSwapReqIds.isEmpty()) {
            voidApprovalService.onSwapDiffSettledInTx(order.getId(), releasedSwapReqIds);
        }
    }

    // ========== 6.2：签单挂账 ==========
    // 签单 ≠ 实收。签的时候不记收款，只在签单账本（bar_credit_tab）里记一条、单上记着签了多少（credit_amount），这张单照常结清；
    // 回款时才在这张单上补一笔真的收款（方式是回款用的，营业日、班次是回款那天的）。所以实收、各渠道、交班单、记账都只在回款那天多出这笔钱。
    // 业绩、提成、单数：签单那天不算，回款那天才算（2026-12-10 照 Gemini 验收第 3 项改的；原来是签单那天就算，老板看板上实收和业绩对不上）。
    // 一张单先收了一部分再签的：收到的那部分当天算实收，但整张单的业绩等回款那天一起算。团购套餐不能签单（要先收它自己的券）。
    // 有签单没回款的单不能反结账（先回款，或者原位全退把签单一起作废）。

    /**
     * 签单挂账：把这张单单点部分还差的钱全部签掉，这张单就此结清（不清台）。返回签单的编号。
     * signer：谁签的（称呼）；note：备注。人人能点（签了谁、多少、谁经手的都记着，老板在看板"签单未回"里看得到）。
     */
    /** 1.4.0 #21（K3）：本店可选挂账签单员工（在职启用且已开「挂账签单」的员工 + 店主免限） */
    public record EligibleCreditStaff(Long userId, String name, String staffNo, boolean owner, boolean unlimited,
                                      Integer creditSignCap, int creditInFlight, Integer creditLeft) {}

    public List<EligibleCreditStaff> eligibleCreditStaff() {
        List<cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO> users = staffService.getUserList();
        Map<Long, cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO> staffMap = new HashMap<>();
        for (cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO st : staffMapper.selectList()) {
            if (st.getUserId() != null) {
                staffMap.put(st.getUserId(), st);
            }
        }
        List<EligibleCreditStaff> out = new ArrayList<>();
        for (cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO u : users) {
            if (u == null || u.getId() == null) {
                continue;
            }
            if (!cn.iocoder.yudao.framework.common.enums.CommonStatusEnum.ENABLE.getStatus().equals(u.getStatus())) {
                continue;
            }
            Long uid = u.getId();
            boolean isOwner = permService.isOwner(uid);
            cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO st = staffMap.get(uid);
            if (!isOwner && (st == null || !Boolean.TRUE.equals(st.getCreditSignEnabled())
                    || st.getCreditSignCap() == null || st.getCreditSignCap() <= 0)) {
                continue;
            }
            String displayName = (u.getNickname() != null && !u.getNickname().isBlank())
                    ? u.getNickname().trim() : (u.getUsername() != null ? u.getUsername().trim() : ("员工#" + uid));
            String staffNo = st != null && st.getStaffNo() != null ? st.getStaffNo().trim() : "";
            Integer cap = isOwner ? null : st.getCreditSignCap();
            int inFlight = isOwner ? 0 : Math.max(0, nz(st.getCreditInFlight()));
            Integer left = isOwner ? null : Math.max(0, cap - inFlight);
            out.add(new EligibleCreditStaff(uid, displayName, staffNo, isOwner, isOwner, cap, inFlight, left));
        }
        out.sort(Comparator.comparing((EligibleCreditStaff s) -> !s.owner())
                .thenComparing(Comparator.comparingInt((EligibleCreditStaff s) -> s.creditLeft() == null ? Integer.MAX_VALUE : s.creditLeft()).reversed())
                .thenComparing(EligibleCreditStaff::userId));
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public Long signCredit(Long orderId, Long creditStaffUserId, String signer, String note, String requestId, boolean clearTable) {
        return signCredit(orderId, creditStaffUserId, signer, note, requestId, false, null, null);
    }

    /**
     * v1.7.0 #6：支持按订单（批次 / itemIds）独立挂账与整单余款挂账；
     * - 无论门店是否开启「付款后自动清台」及入参 clearTable 为何值，挂账一律强制 clearTable = false（永不自动清台）；
     * - 严守既有红线：联台合并禁挂账、含未验券团购套餐禁挂账、挂账回款绝不进营业实收与盲盘现金；
     * - 按单挂账保持 bar_order 为 STATUS_OPEN，支持同桌第 1 单挂账（员工 A）、第 2 单微信/现金或挂账（员工 B），并支持按 tabId 独立撤销。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long signCredit(Long orderId, Long creditStaffUserId, String signer, String note, String requestId,
                           boolean clearTable, Long batchId, List<Long> itemIds) {
        permService.requireTableExt(BarPermService.ExtPerms::getTableCreditSign, "挂账");
        BarOrderDO order = lockOrder(orderId);
        String rid = normRid(requestId);
        List<Long> normReqItemIds = itemIds == null ? List.of()
                : itemIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        String normReqMark = normReqItemIds.isEmpty() ? null
                : normReqItemIds.stream().map(String::valueOf).collect(Collectors.joining(","));
        boolean scoped = batchId != null || !normReqItemIds.isEmpty();
        if (rid != null) {
            BarCreditTabDO done = creditMapper.selectOne(BarCreditTabDO::getRequestId, rid);
            if (done != null) {
                // L3 Helium P1-1 / Carbon P1-5：幂等校验严格核对 batchId 与规范化 markItems，杜绝复用 rid 静默错返
                boolean scopeMatch;
                if (!scoped) {
                    scopeMatch = done.getBatchId() == null && (done.getMarkItems() == null || done.getMarkItems().isBlank());
                } else if (normReqMark != null) {
                    scopeMatch = Objects.equals(done.getMarkItems(), normReqMark)
                            && (batchId == null || Objects.equals(done.getBatchId(), batchId));
                } else {
                    // L3 Helium R2-P2-1：按批次整批挂账（itemIds 为空）重放时，校验批次内不存在未被 done.markItems 覆盖的未付单品，防「同批按品 -> 同批整批」复用 rid 静默错返
                    Set<Long> doneMarks = parseMarkItemIds(done.getMarkItems());
                    boolean anyUncoveredUnpaid = false;
                    for (BarOrderItemDO bi : itemMapper.selectList(BarOrderItemDO::getBatchId, batchId)) {
                        if (BarOrderItemDO.kindOf(bi.getKind()) != BarOrderItemDO.KIND_NORMAL) continue;
                        int charge = Math.max(0, nz(bi.getQuantity()) - nz(bi.getVoidQuantity()) - nz(bi.getGiftQuantity()));
                        if (charge > 0 && !Boolean.TRUE.equals(bi.getPaidMark()) && !doneMarks.contains(bi.getId())) {
                            anyUncoveredUnpaid = true;
                            break;
                        }
                    }
                    scopeMatch = Objects.equals(done.getBatchId(), batchId) && !doneMarks.isEmpty() && !anyUncoveredUnpaid;
                }
                if (done.getOrderId().equals(orderId) && Objects.equals(done.getCreditStaffId(), creditStaffUserId) && scopeMatch) {
                    return done.getId();
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        requireOpen(order);
        if (scoped && order.isQuickOrder()) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                    .invalidParamException("吧台直点单不支持按品挂账，请直接整单挂账");
        }
        if (creditStaffUserId == null) {
            throw exception(CREDIT_SIGNER_EMPTY);
        }
        if (hasPending(orderId)) {
            throw exception(PAY_HAS_PENDING);
        }
        // 红线：联台合并桌台严禁挂账
        boolean hasLinked = order.getLinkedOrderId() != null
                || orderMapper.selectCount(new LambdaQueryWrapperX<BarOrderDO>()
                        .eq(BarOrderDO::getLinkedOrderId, orderId)
                        .isNotNull(BarOrderDO::getOpenKey)) > 0;
        if (hasLinked) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                    .invalidParamException("联台合并桌台暂不支持挂账，请先取消联台或结清");
        }
        Quote q = quote(order);
        int amount;
        Long resolvedBatchId = null;
        String mark = null;
        Set<Long> scopedTouchedBatches = new LinkedHashSet<>();
        if (scoped) {
            List<Long> ids;
            List<BarOrderItemDO> selectedItems = new ArrayList<>();
            Set<Long> touchedBatchIds = new LinkedHashSet<>();
            if (!normReqItemIds.isEmpty()) {
                ids = normReqItemIds;
                for (Long id : ids) {
                    BarOrderItemDO item = itemMapper.selectById(id);
                    int charge = item == null ? 0 : nz(item.getQuantity()) - nz(item.getVoidQuantity()) - nz(item.getGiftQuantity());
                    if (item == null || !orderId.equals(item.getOrderId())) {
                        throw exception(SPLIT_ITEMS_INVALID);
                    }
                    if (BarOrderItemDO.kindOf(item.getKind()) == BarOrderItemDO.KIND_SET) {
                        throw exception(CREDIT_SET_FIRST);
                    }
                    if (BarOrderItemDO.kindOf(item.getKind()) != BarOrderItemDO.KIND_NORMAL
                            || Boolean.TRUE.equals(item.getPaidMark()) || charge <= 0) {
                        throw exception(SPLIT_ITEMS_INVALID);
                    }
                    if (batchId != null && !batchId.equals(item.getBatchId())) {
                        throw exception(SPLIT_ITEMS_INVALID);
                    }
                    selectedItems.add(item);
                    if (item.getBatchId() != null) {
                        touchedBatchIds.add(item.getBatchId());
                    }
                }
                if (!touchedBatchIds.isEmpty()) {
                    List<BarOrderBatchDO> batches = batchMapper.selectBatchIds(touchedBatchIds);
                    if (batches.stream().anyMatch(b -> b == null || Boolean.TRUE.equals(b.getPrepayCanceled()) || Boolean.TRUE.equals(b.getSettledMark()))) {
                        throw exception(SPLIT_ITEMS_INVALID);
                    }
                }
                if (batchId != null) {
                    resolvedBatchId = batchId;
                } else if (touchedBatchIds.size() == 1) {
                    resolvedBatchId = touchedBatchIds.iterator().next();
                }
                // L3 Helium P1-2 / Carbon P1-5：遍历全部触及批次（含跨批次按品勾选）拦截任意未核销团购套餐
                if (!touchedBatchIds.isEmpty()) {
                    List<BarOrderItemDO> bSets = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                            .in(BarOrderItemDO::getBatchId, touchedBatchIds)
                            .eq(BarOrderItemDO::getKind, BarOrderItemDO.KIND_SET));
                    for (BarOrderItemDO si : bSets) {
                        int availSet = Math.max(0, nz(si.getQuantity()) - nz(si.getVoidQuantity()));
                        if (availSet > couponQuery.recordedOf(orderId, si.getId())) {
                            throw exception(CREDIT_SET_FIRST);
                        }
                    }
                }
                scopedTouchedBatches.addAll(touchedBatchIds);
            } else {
                BarOrderBatchDO targetBatch = batchMapper.selectById(batchId);
                if (targetBatch == null || !orderId.equals(targetBatch.getOrderId())
                        || Boolean.TRUE.equals(targetBatch.getPrepayCanceled())
                        || Boolean.TRUE.equals(targetBatch.getSettledMark())) {
                    throw exception(SPLIT_ITEMS_INVALID);
                }
                List<BarOrderItemDO> bItems = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getBatchId, batchId)
                        .orderByAsc(BarOrderItemDO::getId));
                List<Long> idBuf = new ArrayList<>();
                for (BarOrderItemDO it : bItems) {
                    int kind = BarOrderItemDO.kindOf(it.getKind());
                    if (kind == BarOrderItemDO.KIND_IN_SET) {
                        continue;
                    }
                    int avail = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()));
                    if (avail <= 0) {
                        continue;
                    }
                    if (kind == BarOrderItemDO.KIND_SET) {
                        if (couponQuery.recordedOf(orderId, it.getId()) < avail) {
                            throw exception(CREDIT_SET_FIRST);
                        }
                        continue;
                    }
                    int charge = Math.max(0, avail - nz(it.getGiftQuantity()));
                    if (charge > 0 && !Boolean.TRUE.equals(it.getPaidMark())) {
                        idBuf.add(it.getId());
                        selectedItems.add(it);
                    }
                }
                if (idBuf.isEmpty()) {
                    throw exception(CREDIT_NOTHING);
                }
                ids = idBuf.stream().distinct().sorted().toList();
                resolvedBatchId = batchId;
                scopedTouchedBatches.add(batchId);
            }
            requireItemsNotPending(orderId, ids);
            requireNoIntersectingSplitPay(orderId, ids);
            mark = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
            if (mark.length() > 512) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                        .invalidParamException("单次按品挂账所选商品过多，请分批或整单挂账");
            }
            int sum = 0;
            for (BarOrderItemDO item : selectedItems) {
                int charge = nz(item.getQuantity()) - nz(item.getVoidQuantity()) - nz(item.getGiftQuantity());
                sum += Boolean.TRUE.equals(item.getSwapDiffPending())
                        ? nz(item.getSwapDiffAmount())
                        : Math.max(0, nz(item.getUnitPrice()) * charge - nz(item.getPromoOff()) - nz(item.getMemberPriceOff()));
            }
            int batchRemain = Math.max(0, sum - batchAlreadyPaid(orderId, mark));
            amount = Math.min(batchRemain, q.getNormalDue());
            if (amount <= 0) {
                throw exception(CREDIT_NOTHING);
            }
        } else {
            requireNoPendingVoid(orderId);
            if (q.getSetDue() > 0) {
                throw exception(CREDIT_SET_FIRST);
            }
            amount = q.getNormalDue();
            if (amount <= 0) {
                throw exception(CREDIT_NOTHING);
            }
        }
        // 1.4.0 #21（K3 + Helium P2-7）：按主键单查校验被选中挂账员工归属当前租户且在职启用（不扫全店用户表）
        cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO targetUser = staffService.getTenantUser(creditStaffUserId);
        if (targetUser == null) {
            throw exception(ORDER_STAFF_INVALID);
        }
        if (!cn.iocoder.yudao.framework.common.enums.CommonStatusEnum.ENABLE.getStatus().equals(targetUser.getStatus())) {
            throw exception(CREDIT_SIGN_DISABLED);
        }
        String displayName = (targetUser.getNickname() != null && !targetUser.getNickname().isBlank())
                ? targetUser.getNickname().trim() : (targetUser.getUsername() != null ? targetUser.getUsername().trim() : ("员工#" + creditStaffUserId));
        BarShiftLock.Held held = shiftLock.hold("挂账");
        // 1.4.0 #21（K3）：全仓锁序 bar_order -> bar_shift -> bar_staff(creditStaffUserId FOR UPDATE)，额度扣减主体改为被选中挂账员工（店主免限）
        if (!permService.isOwner(creditStaffUserId)) {
            cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO staffRow = staffMapper.selectOne(
                    new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO>()
                            .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO::getUserId, creditStaffUserId)
                            .last("FOR UPDATE"));
            if (staffRow == null || !Boolean.TRUE.equals(staffRow.getCreditSignEnabled())) {
                throw exception(CREDIT_SIGN_DISABLED);
            }
            Integer cap = staffRow.getCreditSignCap();
            int inFlight = Math.max(0, nz(staffRow.getCreditInFlight()));
            if (cap == null || cap <= 0 || (long) inFlight + amount > cap) {
                int left = cap == null ? 0 : Math.max(0, cap - inFlight);
                throw exception(CREDIT_SIGN_CAP_EXCEEDED, BarPermService.yuanText(left));
            }
            int nextInFlight = Math.addExact(inFlight, amount);
            staffMapper.update(null, new LambdaUpdateWrapper<cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO>()
                    .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO::getId, staffRow.getId())
                    .set(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO::getCreditInFlight, nextInFlight));
        }
        BarCreditTabDO tab = new BarCreditTabDO();
        tab.setOrderId(orderId);
        tab.setBatchId(resolvedBatchId);
        tab.setMarkItems(mark);
        tab.setTableNo(order.getTableNo());
        tab.setSigner(displayName.substring(0, Math.min(32, displayName.length())));
        tab.setAmount(amount);
        tab.setNote(note == null || note.isBlank() ? null : note.trim().substring(0, Math.min(100, note.trim().length())));
        tab.setStatus(BarCreditTabDO.STATUS_UNPAID);
        tab.setAuditStatus(BarCreditTabDO.AUDIT_PENDING);
        tab.setSignedBy(SecurityFrameworkUtils.getLoginUserId());
        tab.setCreditStaffId(creditStaffUserId);
        tab.setSignedAt(LocalDateTime.now());
        tab.setShiftId(held.id());
        tab.setBizDate(held.bizDate());
        tab.setRequestId(rid);
        try {
            creditMapper.insert(tab);
        } catch (DuplicateKeyException e) {
            throw exception(REQUEST_ID_REUSED);
        }
        int credit = nz(order.getCreditAmount()) + amount;
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, orderId).set(BarOrderDO::getCreditAmount, credit));
        order.setCreditAmount(credit);
        if (scoped) {
            // 按单/按品挂账：标记覆盖明细已结并显式释放先付挂起批次与换品待补差（L3 Helium P0-1），保持整单 STATUS_OPEN 永不自动清台
            markPaidItems(mark);
            releasePendingSwapItems(order);
            releasePrepayBatches(order);
            for (Long tbid : scopedTouchedBatches) {
                if (isPrepayBatchFullyPaid(orderId, tbid)) {
                    batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                            .eq(BarOrderBatchDO::getId, tbid)
                            .set(BarOrderBatchDO::getSettledMark, true));
                }
            }
            if (cashCallService != null) {
                cashCallService.closeZeroDueCalls(order, SecurityFrameworkUtils.getLoginUserId());
            }
        } else {
            releasePendingSwapItems(order);
            // v1.7.0 #6：无论门店是否开启「付款后自动清台」，挂账一律强制 clearTable = false（永不自动清台离桌）
            close(order, false, false);
        }
        if (order.getReservePhone() != null && order.getReservePhone().matches("1\\d{10}")) {
            smsDispatchService.dispatch(BarSmsDispatchService.TYPE_CREDIT_SIGN, order.getReservePhone(),
                    "您在本店" + order.getTableNo() + "桌已办理挂账 ¥" + yuan(amount) + "（挂账员工：" + displayName + "）。", tab.getId());
        }
        return tab.getId();
    }

    /** 1.4.0 #20（K3 + Helium P0-2 & P0-3）：在已锁 bar_order 事务内按 id ASC 锁未回款签单行（必须先于 shiftLock.hold 调用） */
    List<BarCreditTabDO> lockUnpaidCreditsInTx(Long orderId) {
        return creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                .eq(BarCreditTabDO::getOrderId, orderId)
                .eq(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID)
                .orderByAsc(BarCreditTabDO::getId)
                .last("FOR UPDATE"));
    }

    /** 兼容旧调用（如复台自动撤签）：委派至精准撤销入口 */
    void revokeCreditTabsAndReleaseInTx(BarOrderDO order, List<BarCreditTabDO> unpaidTabs, String reason) {
        revokeSelectedCreditTabsInTx(order, unpaidTabs, reason);
    }

    /** v1.7.0 #4：只读查询当前营业中班次 ID（用于桌台批次卡片识别本班可原位改渠道的现金/自定义收款，0 副作用） */
    public Long currentOpenShiftId() {
        cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO open = shiftMapper.selectOne(
                cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO::getStatus,
                cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO.STATUS_OPEN);
        return open == null ? null : open.getId();
    }

    /**
     * v1.7.0 #6：在已持有 bar_order -> bar_credit_tab -> bar_shift 锁的事务内，
     * 原子将目标未回款挂账置 STATUS_REVOKED(3)、释放对应挂账员工额度、精准扣减 order.creditAmount 并仅复位目标挂账覆盖的明细与批次，
     * 绝不影响同桌其余已付或已挂账批次。
     */
    int revokeSelectedCreditTabsInTx(BarOrderDO order, List<BarCreditTabDO> targetTabs, String reason) {
        if (targetTabs == null || targetTabs.isEmpty()) {
            throw exception(CREDIT_NOT_UNPAID);
        }
        Long me = SecurityFrameworkUtils.getLoginUserId();
        LocalDateTime now = LocalDateTime.now();
        String cleanReason = (reason == null || reason.isBlank()) ? "撤销挂账" : reason.trim();
        if (cleanReason.length() > 120) {
            cleanReason = cleanReason.substring(0, 120);
        }
        TreeMap<Long, Integer> releaseByUser = new TreeMap<>();
        int revokedSum = 0;
        Set<Long> revokedMarkItemIds = new HashSet<>();
        Set<Long> revokedBatchIds = new HashSet<>();
        boolean hasWholeOrderTab = false;
        for (BarCreditTabDO tab : targetTabs) {
            int affected = creditMapper.update(null, new LambdaUpdateWrapper<BarCreditTabDO>()
                    .eq(BarCreditTabDO::getId, tab.getId())
                    .eq(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID)
                    .set(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_REVOKED)
                    .set(BarCreditTabDO::getRevokedBy, me)
                    .set(BarCreditTabDO::getRevokedAt, now)
                    .set(BarCreditTabDO::getRevokeReason, cleanReason));
            if (affected != 1) {
                throw exception(CREDIT_NOT_UNPAID);
            }
            int amt = nz(tab.getAmount());
            revokedSum = Math.addExact(revokedSum, amt);
            Long holderId = tab.getCreditStaffId() != null ? tab.getCreditStaffId() : tab.getSignedBy();
            if (holderId != null && amt > 0) {
                releaseByUser.merge(holderId, amt, Math::addExact);
            }
            Set<Long> tMarks = parseMarkItemIds(tab.getMarkItems());
            if (!tMarks.isEmpty()) {
                revokedMarkItemIds.addAll(tMarks);
            }
            if (tab.getBatchId() != null) {
                revokedBatchIds.add(tab.getBatchId());
            }
            if (tab.getBatchId() == null && tMarks.isEmpty()) {
                hasWholeOrderTab = true;
            }
        }
        releaseCreditInFlight(releaseByUser);
        int nextCredit = Math.max(0, nz(order.getCreditAmount()) - revokedSum);
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, order.getId())
                .set(BarOrderDO::getCreditAmount, nextCredit));
        order.setCreditAmount(nextCredit);
        // 仅复位本次被撤销挂账覆盖的明细与批次（保留仍被真实付款或其他挂账覆盖的明细/批次）
        Set<Long> stillCovered = activeMarkedItemIds(order.getId());
        if (!revokedMarkItemIds.isEmpty()) {
            List<Long> toUnmark = revokedMarkItemIds.stream()
                    .filter(id -> !stillCovered.contains(id))
                    .toList();
            if (!toUnmark.isEmpty()) {
                itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                        .in(BarOrderItemDO::getId, toUnmark)
                        .eq(BarOrderItemDO::getOrderId, order.getId())
                        .eq(BarOrderItemDO::getPaidMark, true)
                        .set(BarOrderItemDO::getPaidMark, false));
                List<BarOrderItemDO> resetItems = itemMapper.selectBatchIds(toUnmark);
                for (BarOrderItemDO ri : resetItems) {
                    if (ri != null && ri.getBatchId() != null) {
                        revokedBatchIds.add(ri.getBatchId());
                    }
                }
            }
        }
        if (!revokedBatchIds.isEmpty()) {
            batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                    .eq(BarOrderBatchDO::getOrderId, order.getId())
                    .in(BarOrderBatchDO::getId, revokedBatchIds)
                    .eq(BarOrderBatchDO::getSettledMark, true)
                    .set(BarOrderBatchDO::getSettledMark, false));
        }
        if (hasWholeOrderTab) {
            // 整单老挂账撤销：复位未被真实收款/其他按单挂账覆盖的已结批次
            List<BarOrderBatchDO> allSettled = batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                    .eq(BarOrderBatchDO::getOrderId, order.getId())
                    .eq(BarOrderBatchDO::getSettledMark, true));
            List<Long> wholeResetIds = new ArrayList<>();
            for (BarOrderBatchDO sb : allSettled) {
                List<BarOrderItemDO> bItems = itemMapper.selectList(BarOrderItemDO::getBatchId, sb.getId());
                boolean fullyBacked = !bItems.isEmpty();
                boolean hasCharged = false;
                for (BarOrderItemDO it : bItems) {
                    if (BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_IN_SET) continue;
                    int left = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()));
                    int charged = Math.max(0, left - Math.min(nz(it.getGiftQuantity()), left));
                    if (charged <= 0) continue;
                    hasCharged = true;
                    if (BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_SET) {
                        if (couponQuery.recordedOf(order.getId(), it.getId()) < charged) {
                            fullyBacked = false;
                            break;
                        }
                    } else if (!Boolean.TRUE.equals(it.getPaidMark()) || !stillCovered.contains(it.getId())) {
                        fullyBacked = false;
                        break;
                    }
                }
                if (!hasCharged || !fullyBacked) {
                    wholeResetIds.add(sb.getId());
                }
            }
            if (!wholeResetIds.isEmpty()) {
                batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                        .eq(BarOrderBatchDO::getOrderId, order.getId())
                        .in(BarOrderBatchDO::getId, wholeResetIds)
                        .eq(BarOrderBatchDO::getSettledMark, true)
                        .set(BarOrderBatchDO::getSettledMark, false));
            }
        }
        return revokedSum;
    }

    /**
     * v1.7.0 #6：在桌单笔/整单撤销未回款挂账。
     * 严格遵守全仓锁序：bar_order -> bar_credit_tab(FOR UPDATE) -> bar_shift -> bar_staff(ASC) -> bar_stock_balance(ASC)。
     * - 若目标挂账已在「挂账状况」登记回款/审核，强拦截并提示「该笔挂账已回款，请先在挂账状况撤销回款」；
     * - 若订单仍为 STATUS_OPEN（按单挂账留桌态），仅撤销该笔 tabId，释放该挂账员工额度并复位该批次为未结，绝不影响同桌其余已付/已挂账批次；
     * - 若订单已为 STATUS_PAID（整单挂账或已结清留桌态），按 tabId 精准撤销该笔并冲红结清恢复 STATUS_OPEN（保留其余未撤挂账/已付批次）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void revokeCredit(Long orderId, Long tabId, String reason) {
        Long targetOrderId = orderId;
        if (targetOrderId == null && tabId != null) {
            BarCreditTabDO seen = creditMapper.selectById(tabId);
            if (seen == null) {
                throw exception(CREDIT_NOT_EXISTS);
            }
            targetOrderId = seen.getOrderId();
        }
        if (targetOrderId == null) {
            throw exception(CREDIT_NOT_EXISTS);
        }
        // 1. 锁 bar_order
        BarOrderDO order = lockOrder(targetOrderId);
        // 物理桌已清台离桌（open_key == null）严禁直接撤签恢复 STATUS_OPEN，必须先复台
        if (!order.isQuickOrder() && order.getOpenKey() == null) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                    .invalidParamException("该桌已清台离桌，请通过「复台」撤销挂账并恢复到桌台");
        }
        // 2. 锁 bar_credit_tab（先于 bar_shift，防 AB-BA 死锁并与 repayCredit 100% 同序互斥）
        List<BarCreditTabDO> allOrderTabs = creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                .eq(BarCreditTabDO::getOrderId, targetOrderId)
                .orderByAsc(BarCreditTabDO::getId)
                .last("FOR UPDATE"));
        List<BarCreditTabDO> targetTabs;
        if (tabId != null) {
            BarCreditTabDO target = allOrderTabs.stream()
                    .filter(t -> tabId.equals(t.getId()))
                    .findFirst().orElse(null);
            if (target == null) {
                throw exception(CREDIT_NOT_EXISTS);
            }
            if (Integer.valueOf(BarCreditTabDO.STATUS_REPAID).equals(target.getStatus())) {
                throw exception(CREDIT_TAB_REPAID_REVOKE_BLOCKED);
            }
            if (!Integer.valueOf(BarCreditTabDO.STATUS_UNPAID).equals(target.getStatus())) {
                throw exception(CREDIT_NOT_UNPAID);
            }
            targetTabs = List.of(target);
        } else {
            boolean anyRepaid = allOrderTabs.stream()
                    .anyMatch(t -> Integer.valueOf(BarCreditTabDO.STATUS_REPAID).equals(t.getStatus()));
            if (anyRepaid) {
                throw exception(CREDIT_REPAID_ORDER_LOCKED);
            }
            targetTabs = allOrderTabs.stream()
                    .filter(t -> Integer.valueOf(BarCreditTabDO.STATUS_UNPAID).equals(t.getStatus()))
                    .toList();
            if (targetTabs.isEmpty()) {
                throw exception(CREDIT_NOT_UNPAID);
            }
        }
        String cleanReason = (reason == null || reason.isBlank()) ? "收银台撤销挂账" : reason.trim();

        // 分支 A：在桌未结清整单（STATUS_OPEN）按单撤销单笔挂账——绝不影响同桌其他已付或已挂账订单
        if (Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(order.getStatus())) {
            BarShiftLock.Held held = shiftLock.hold("撤销挂账");
            for (BarCreditTabDO tt : targetTabs) {
                if (tt.getBizDate() != null && held.bizDate() != null && tt.getBizDate().isBefore(held.bizDate())) {
                    throw exception(ORDER_HISTORY_REOPEN_FORBIDDEN);
                }
            }
            // L3 Helium P1-7：同营业日跨班撤销必须具备店主权（与 STATUS_PAID 分支 100% 同口径）
            boolean sameShift = targetTabs.stream().allMatch(t -> t.getShiftId() != null && t.getShiftId().equals(held.id()));
            permService.requireReopen(sameShift);
            int revokedSum = revokeSelectedCreditTabsInTx(order, targetTabs, cleanReason);
            voucherFit.fit(order);
            syncAutoWipeInTx(order);
            opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_REFUND,
                    targetOrderId, "撤销挂账 ¥" + yuan(revokedSum) + "（" + order.getTableNo() + " 桌 · " + cleanReason + "）");
            return;
        }

        // 分支 B：已结清留桌单（STATUS_PAID）撤销挂账并冲红结清恢复 STATUS_OPEN
        if (!Integer.valueOf(BarOrderDO.STATUS_PAID).equals(order.getStatus())) {
            throw exception(CREDIT_NOT_UNPAID);
        }
        if (refundMapper.selectCount(new LambdaQueryWrapperX<BarRefundDO>()
                .eq(BarRefundDO::getOrderId, targetOrderId)
                .eq(BarRefundDO::getAfterSettle, true)) > 0) {
            throw exception(REOPEN_HAS_REFUND);
        }
        if (allOrderTabs.stream().anyMatch(t -> Integer.valueOf(BarCreditTabDO.STATUS_REPAID).equals(t.getStatus()))) {
            throw exception(CREDIT_REPAID_ORDER_LOCKED);
        }
        BarOrderSettleDO settle = settleService.latestSettle(targetOrderId);
        if (settle == null) {
            throw exception(CREDIT_NOT_UNPAID);
        }
        // 1.6.0 L3 Helium P0-4 / Carbon P0-2 & Helium P1-A：严格先拿 shiftLock.hold 再比对 held.bizDate()
        LocalDate orderBiz = orderService.orderConsumptionBizDate(order, settleService.listByOrder(targetOrderId));
        // 3. 锁 bar_shift 并校验反结账/撤销权限（本班 owner || canRefund，跨班 owner）
        BarShiftLock.Held held = shiftLock.hold("撤销挂账");
        if (orderBiz != null && held.bizDate() != null && orderBiz.isBefore(held.bizDate())) {
            throw exception(ORDER_HISTORY_REOPEN_FORBIDDEN);
        }
        permService.requireReopen(settle.getShiftId() != null && settle.getShiftId().equals(held.id()));
        // 4. 锁 bar_staff(ASC) 释放目标挂账员工额度、置目标 tab STATUS_REVOKED(3)、扣减 credit_amount、复位目标批次
        int revokedSum = revokeSelectedCreditTabsInTx(order, targetTabs, cleanReason);
        int remainingCredit = Math.max(0, nz(order.getCreditAmount()));
        // 5. 冲红结清快照并回补库存
        settleService.reverse(settle, held);
        // 6. 恢复订单为 STATUS_OPEN（保持原 open_key 与未撤挂账/已付批次不变）
        int reopenCount = (order.getReopenCount() == null ? 0 : order.getReopenCount()) + 1;
        long maxBatchId = batchMapper.selectList(BarOrderBatchDO::getOrderId, targetOrderId).stream()
                .map(BarOrderBatchDO::getId).filter(Objects::nonNull).mapToLong(Long::longValue).max().orElse(0L);
        LocalDateTime now = LocalDateTime.now();
        Long me = SecurityFrameworkUtils.getLoginUserId();
        liveEventMapper.update(null, new LambdaUpdateWrapper<cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO>()
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO::getKind, BarCashCallService.KIND_CASH)
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO::getOrderId, targetOrderId)
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO::getStatus, cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO.STATUS_OPEN)
                .set(cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO::getStatus, cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO.STATUS_DONE)
                .set(cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO::getHandledBy, me)
                .set(cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO::getHandledAt, now));
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, targetOrderId)
                .set(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN)
                .set(BarOrderDO::getCreditAmount, remainingCredit)
                .set(BarOrderDO::getPayAmount, null)
                .set(BarOrderDO::getClosedAt, null)
                .set(BarOrderDO::getClosedShiftId, null)
                .set(BarOrderDO::getReopenCount, reopenCount)
                .set(BarOrderDO::getReopenedAt, now)
                .set(BarOrderDO::getReopenedBy, me)
                .set(BarOrderDO::getReopenMaxBatchId, maxBatchId));
        order.setStatus(BarOrderDO.STATUS_OPEN);
        order.setCreditAmount(remainingCredit);
        order.setPayAmount(null);
        order.setClosedAt(null);
        order.setClosedShiftId(null);
        order.setReopenCount(reopenCount);
        order.setReopenedAt(now);
        order.setReopenedBy(me);
        order.setReopenMaxBatchId(maxBatchId);
        voucherFit.fit(order);
        syncAutoWipeInTx(order);
        opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_REFUND,
                targetOrderId, "撤销挂账 ¥" + yuan(revokedSum) + "（" + order.getTableNo() + " 桌 · " + cleanReason + "）");
    }

    /** v1.7.0 #6：批量查询多张订单当前有效挂账明细（未回款 + 已回款），供桌台批次详情与订单报表精准映射每笔挂账归属（0 N+1） */
    public Map<Long, List<BarCreditTabDO>> activeCreditTabsByOrderIds(Collection<Long> orderIds) {
        Map<Long, List<BarCreditTabDO>> out = new HashMap<>();
        if (orderIds == null || orderIds.isEmpty()) {
            return out;
        }
        List<Long> clean = orderIds.stream().filter(id -> id != null && id > 0).distinct().toList();
        for (int i = 0; i < clean.size(); i += 500) {
            List<Long> chunk = clean.subList(i, Math.min(clean.size(), i + 500));
            creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                            .in(BarCreditTabDO::getOrderId, chunk)
                            .in(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID, BarCreditTabDO.STATUS_REPAID)
                            .orderByAsc(BarCreditTabDO::getId))
                    .forEach(t -> out.computeIfAbsent(t.getOrderId(), k -> new ArrayList<>()).add(t));
        }
        return out;
    }

    /** 1.4.0 #20：查询某单当前未回款签单明细（供结账页「已结账记录」与桌台详情展示撤销入口） */
    public List<BarCreditTabDO> unpaidCreditTabsOfOrder(Long orderId) {
        if (orderId == null) {
            return List.of();
        }
        return creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                .eq(BarCreditTabDO::getOrderId, orderId)
                .eq(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID)
                .orderByDesc(BarCreditTabDO::getId));
    }

    /** 1.4.0 #20：批量查询订单未回款签单挂账人名称（供复台候选列表展示二次确认提示） */
    public Map<Long, String> unpaidCreditSignerOf(Collection<Long> orderIds) {
        Map<Long, String> out = new HashMap<>();
        if (orderIds == null || orderIds.isEmpty()) {
            return out;
        }
        creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                        .in(BarCreditTabDO::getOrderId, orderIds)
                        .eq(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID)
                        .orderByDesc(BarCreditTabDO::getId))
                .forEach(t -> out.putIfAbsent(t.getOrderId(), t.getSigner()));
        return out;
    }

    /** 1.6.0 #18：签单回款统一委派 BarCreditStatusService（进入待审核、不计当日营业实收、不计盲盘现金、不改签单当日业绩） */
    public void repayCredit(Long tabId, Integer method, String requestId) {
        creditStatusService.repayCreditOffline(tabId, method, null, requestId);
    }

    /** 1.6.0 #18：签单回款支持自定义支付方式，统一委派 BarCreditStatusService */
    public void repayCredit(Long tabId, Integer method, Long payMethodId, String requestId) {
        creditStatusService.repayCreditOffline(tabId, method, payMethodId, requestId);
    }

    /**
     * 1.3.0 Slice 2 (#14b)：按 signed_by ASC 顺序加锁 bar_staff 原子扣减在途挂账计数（防 AB-BA 死锁与负数下溢）。
     * 调用方须已原子完成 bar_credit_tab status=0 -> 1/2 迁移（affected == 1）并持有 bar_order 锁。
     */
    private void releaseCreditInFlight(Map<Long, Integer> byUser) {
        if (byUser == null || byUser.isEmpty()) {
            return;
        }
        TreeMap<Long, Integer> ordered = new TreeMap<>();
        for (Map.Entry<Long, Integer> e : byUser.entrySet()) {
            if (e.getKey() != null && e.getValue() != null && e.getValue() > 0) {
                ordered.merge(e.getKey(), e.getValue(), Math::addExact);
            }
        }
        for (Map.Entry<Long, Integer> e : ordered.entrySet()) {
            Long uid = e.getKey();
            int amt = e.getValue();
            if (permService.isOwner(uid)) {
                continue;
            }
            cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO row = staffMapper.selectOne(
                    new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO>()
                            .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO::getUserId, uid)
                            .last("FOR UPDATE"));
            if (row == null) {
                continue;
            }
            int next = Math.max(0, nz(row.getCreditInFlight()) - amt);
            staffMapper.update(null, new LambdaUpdateWrapper<cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO>()
                    .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO::getId, row.getId())
                    .set(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO::getCreditInFlight, next));
        }
    }

    /** 签单账本：没回款的在前、新的在前；最多 200 条（剔除作废 STATUS_VOID 与主动撤销 STATUS_REVOKED） */
    public List<BarCreditTabDO> creditTabs() {
        return creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                .in(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID, BarCreditTabDO.STATUS_REPAID)
                .orderByAsc(BarCreditTabDO::getStatus).orderByDesc(BarCreditTabDO::getId).last("LIMIT 200"));
    }

    /** 以前签过单的人（最近的在前，最多 12 个），结账页选"谁签的"用 */
    public List<String> creditSigners() {
        List<String> out = new ArrayList<>();
        creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>().orderByDesc(BarCreditTabDO::getId).last("LIMIT 300"))
                .forEach(t -> {
                    if (!out.contains(t.getSigner()) && out.size() < 12) {
                        out.add(t.getSigner());
                    }
                });
        return out;
    }

    /** 6.2 风控：某个营业日里改过收款方式的记录（按改的时间落在这一天的 6 点到第二天 6 点算），新的在前 */
    public List<BarPayMethodLogDO> methodLogsOn(LocalDate day) {
        LocalDateTime from = day.atTime(BarBizDayService.CUT_HOUR, 0);
        return methodLogMapper.selectList(new LambdaQueryWrapperX<BarPayMethodLogDO>()
                .ge(BarPayMethodLogDO::getChangedAt, from).lt(BarPayMethodLogDO::getChangedAt, from.plusDays(1))
                .orderByDesc(BarPayMethodLogDO::getId));
    }

    /** 6.2 风控：某个营业日签的单（作废的也在里面），新的在前 */
    public List<BarCreditTabDO> creditTabsOn(LocalDate day) {
        return creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                .eq(BarCreditTabDO::getBizDate, day).orderByDesc(BarCreditTabDO::getId));
    }

    /** 0.6.10 风控：某个营业日手填的团购券（未退掉的），按批次第一张汇总或逐笔列出，新的在前 */
    public List<BarPaymentDO> manualGrouponsOn(LocalDate day) {
        return paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getBizDate, day)
                .eq(BarPaymentDO::getMethod, BarPaymentDO.METHOD_GROUPON)
                .eq(BarPaymentDO::getGrouponType, BarPaymentDO.GROUPON_MANUAL)
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .orderByDesc(BarPaymentDO::getId));
    }

    /** 几张单各自还有多少签单没回款（500 分片防超大 IN） */
    public Map<Long, Integer> creditOf(Collection<Long> orderIds) {
        Map<Long, Integer> out = new HashMap<>();
        if (orderIds == null || orderIds.isEmpty()) {
            return out;
        }
        List<Long> clean = orderIds.stream().filter(id -> id != null && id > 0).distinct().toList();
        for (int i = 0; i < clean.size(); i += 500) {
            List<Long> chunk = clean.subList(i, Math.min(clean.size(), i + 500));
            creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                            .in(BarCreditTabDO::getOrderId, chunk).eq(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID))
                    .forEach(t -> out.merge(t.getOrderId(), t.getAmount(), Integer::sum));
        }
        return out;
    }

    /** 1.6.0 L3 P0-1 / P1-2：订单是否存在已回款挂账（须先反审并撤销回款后再执行退款或反结账） */
    private boolean hasRepaidCredit(Long orderId) {
        return orderId != null && creditMapper.selectCount(new LambdaQueryWrapperX<BarCreditTabDO>()
                .eq(BarCreditTabDO::getOrderId, orderId)
                .eq(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_REPAID)) > 0;
    }

    /** 1.6.0 L3 P0-1：批量查询订单是否含有已回款挂账（STATUS_REPAID），供订单列表精准置灰整单退款与复台按钮 */
    public Map<Long, Integer> repaidCreditOf(Collection<Long> orderIds) {
        Map<Long, Integer> out = new HashMap<>();
        if (orderIds == null || orderIds.isEmpty()) {
            return out;
        }
        List<Long> clean = orderIds.stream().filter(id -> id != null && id > 0).distinct().toList();
        for (int i = 0; i < clean.size(); i += 500) {
            List<Long> chunk = clean.subList(i, Math.min(clean.size(), i + 500));
            creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                            .in(BarCreditTabDO::getOrderId, chunk)
                            .eq(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_REPAID))
                    .forEach(t -> out.merge(t.getOrderId(), nz(t.getAmount()), Integer::sum));
        }
        return out;
    }

    /** 几张单各自一共签过多少（没回款的、回了款的都算，作废与主动撤销的不算），单位：分。今日订单里"签单"那一行用 */
    public Map<Long, Integer> signedOf(Collection<Long> orderIds) {
        Map<Long, Integer> out = new HashMap<>();
        if (orderIds == null || orderIds.isEmpty()) {
            return out;
        }
        List<Long> clean = orderIds.stream().filter(id -> id != null && id > 0).distinct().toList();
        for (int i = 0; i < clean.size(); i += 500) {
            List<Long> chunk = clean.subList(i, Math.min(clean.size(), i + 500));
            creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                            .in(BarCreditTabDO::getOrderId, chunk)
                            .in(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_UNPAID, BarCreditTabDO.STATUS_REPAID))
                    .forEach(t -> out.merge(t.getOrderId(), t.getAmount(), Integer::sum));
        }
        return out;
    }

    /** 几张单各自已经作废了多少签单（原位全退冲回时作废的），单位：分。今日订单列表扣掉它，免得作废签单被算成已回款或假实收 */
    public Map<Long, Integer> voidedCreditOf(Collection<Long> orderIds) {
        Map<Long, Integer> out = new HashMap<>();
        if (orderIds == null || orderIds.isEmpty()) {
            return out;
        }
        List<Long> clean = orderIds.stream().filter(id -> id != null && id > 0).distinct().toList();
        for (int i = 0; i < clean.size(); i += 500) {
            List<Long> chunk = clean.subList(i, Math.min(clean.size(), i + 500));
            creditMapper.selectList(new LambdaQueryWrapperX<BarCreditTabDO>()
                            .in(BarCreditTabDO::getOrderId, chunk).eq(BarCreditTabDO::getStatus, BarCreditTabDO.STATUS_VOID))
                    .forEach(t -> out.merge(t.getOrderId(), t.getAmount(), Integer::sum));
        }
        return out;
    }

    /**
     * 几张单各自收到的钱是哪几种方式（1.5.0 Helium P1-3 + Carbon P1-5：严格按净实收 amount - refundedAmount > 0 聚合排序；
     * 仅当整单所有流水净额均为 0 即全退冲回单时，回退毛收款保留冲回前渠道展示）。
     */
    public Map<Long, List<Integer>> methodsOf(Collection<Long> orderIds) {
        Map<Long, List<Integer>> out = new HashMap<>();
        if (orderIds == null || orderIds.isEmpty()) {
            return out;
        }
        Map<Long, List<BarPaymentDO>> byOrder = receivedPaymentsByOrderIds(orderIds);
        byOrder.forEach((orderId, list) -> {
            Map<Integer, Integer> netSums = new LinkedHashMap<>();
            Map<Integer, Integer> grossSums = new LinkedHashMap<>();
            for (BarPaymentDO p : list) {
                if (p.getMethod() == null) continue;
                int paid = Math.max(0, nz(p.getAmount()));
                int net = Math.max(0, paid - nz(p.getRefundedAmount()));
                if (net > 0) {
                    netSums.merge(p.getMethod(), net, Integer::sum);
                }
                if (paid > 0) {
                    grossSums.merge(p.getMethod(), paid, Integer::sum);
                }
            }
            Map<Integer, Integer> use = netSums.isEmpty() ? grossSums : netSums;
            out.put(orderId, use.entrySet().stream()
                    .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                    .map(Map.Entry::getKey).toList());
        });
        return out;
    }

    /**
     * 1.3.0 Slice 3 & 1.5.0 Helium P1-3 + Carbon P1-5：几张单各自净实收支付方式名称列表（金额多的在前，区分美团券/抖音券/自定义方式；
     * 过滤已全退渠道防与 payDetails 冲突；仅全退冲回单回退毛收款保留历史渠道名）。
     */
    public Map<Long, List<String>> methodNamesOf(Collection<Long> orderIds) {
        Map<Long, List<String>> out = new HashMap<>();
        if (orderIds == null || orderIds.isEmpty()) {
            return out;
        }
        Map<Long, List<BarPaymentDO>> byOrder = receivedPaymentsByOrderIds(orderIds);
        byOrder.forEach((orderId, list) -> {
            Map<String, Integer> netSums = new LinkedHashMap<>();
            Map<String, Integer> grossSums = new LinkedHashMap<>();
            for (BarPaymentDO p : list) {
                String lbl = BarPayMethodService.displayName(p.getPayMethodName(), p.getMethod(), p.getGrouponPlatform());
                int paid = Math.max(0, nz(p.getAmount()));
                int net = Math.max(0, paid - nz(p.getRefundedAmount()));
                if (net > 0) {
                    netSums.merge(lbl, net, Integer::sum);
                }
                if (paid > 0) {
                    grossSums.merge(lbl, paid, Integer::sum);
                }
            }
            Map<String, Integer> use = netSums.isEmpty() ? grossSums : netSums;
            out.put(orderId, use.entrySet().stream()
                    .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                    .map(Map.Entry::getKey).toList());
        });
        return out;
    }

    /** 1.5.0 #1：批量按订单 ID 查询全部已到账支付流水（500 分片，按 id ASC，0 N+1） */
    public Map<Long, List<BarPaymentDO>> receivedPaymentsByOrderIds(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Map.of();
        }
        List<Long> clean = orderIds.stream().filter(id -> id != null && id > 0).distinct().toList();
        if (clean.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<BarPaymentDO>> out = new HashMap<>();
        final int step = 500;
        for (int i = 0; i < clean.size(); i += step) {
            List<Long> chunk = clean.subList(i, Math.min(clean.size(), i + step));
            List<BarPaymentDO> list = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                    .in(BarPaymentDO::getOrderId, chunk)
                    .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                    .orderByAsc(BarPaymentDO::getId));
            for (BarPaymentDO p : list) {
                if (p.getOrderId() != null) {
                    out.computeIfAbsent(p.getOrderId(), k -> new ArrayList<>()).add(p);
                }
            }
        }
        return out;
    }

    /** 1.5.0 #1/#2：批量查询多笔会员卡收款的净扣 {本金, 赠金}（分，已扣除对应 TYPE_BACK，0 N+1） */
    public Map<Long, int[]> memberNetSplitByPaymentIds(Collection<Long> memberPaymentIds) {
        if (memberPaymentIds == null || memberPaymentIds.isEmpty()) {
            return Map.of();
        }
        BarMemberHook hook = memberHook();
        return hook == null ? Map.of() : hook.netSplitByPaymentIds(memberPaymentIds);
    }

    /** 1.5.0 #1/#2：将单笔会员卡净扣 {本金, 赠金} 与该笔收款净实付 netPay 对齐，严保 netP + netG === netPay（0 分尾差） */
    public static int[] alignMemberSplit(int netPay, int[] rawSplit) {
        if (netPay <= 0) {
            return new int[]{0, 0};
        }
        if (rawSplit != null && rawSplit.length >= 2) {
            int sp = Math.max(0, rawSplit[0]);
            int sg = Math.max(0, rawSplit[1]);
            long sum = (long) sp + (long) sg;
            if (sum == (long) netPay) {
                return new int[]{sp, sg};
            }
            if (sum > 0L) {
                int p = (int) Math.min(netPay, Math.max(0L, BarMemberPricingService.roundMulDiv(netPay, sp, sum)));
                return new int[]{p, netPay - p};
            }
        }
        return new int[]{netPay, 0};
    }

    /** 1.5.0 #1/#2/#5：解析 bar_payment.mark_items 逗号串为有序去重商品 ID 列表 */
    public static List<Long> parseMarkItemIdList(String markItems) {
        if (markItems == null || markItems.isBlank()) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (String s : markItems.split(",")) {
            if (s == null || s.isBlank()) {
                continue;
            }
            try {
                long id = Long.parseLong(s.trim());
                if (id > 0 && seen.add(id)) {
                    ids.add(id);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return ids;
    }

    /**
     * 1.5.0 Helium P1-1 + Carbon P1-2：跨批次按品付份额分摊纯函数（整数分，全 long 安全）：
     * 当一笔收款 markItems 覆盖多个批次商品时，按本批次命中商品折后净额占该笔 markItems 全部商品折后净额比例分摊本批净额；
     * 若未跨批（全部 marks 落于本批）则原样返回 net。
     */
    public static int allocateCrossBatchMarkPay(int net, List<Long> marks, Set<Long> batchItemIds, Map<Long, Long> itemNetMap) {
        if (net <= 0 || marks == null || marks.isEmpty() || batchItemIds == null || batchItemIds.isEmpty()) {
            return 0;
        }
        int hitCount = 0;
        long batchWeight = 0L;
        long totalWeight = 0L;
        for (Long mid : marks) {
            long w = itemNetMap == null ? 0L : Math.max(0L, itemNetMap.getOrDefault(mid, 0L));
            totalWeight += w;
            if (batchItemIds.contains(mid)) {
                hitCount++;
                batchWeight += w;
            }
        }
        if (hitCount <= 0) {
            return 0;
        }
        if (hitCount == marks.size()) {
            return net;
        }
        if (totalWeight > 0L && batchWeight > 0L) {
            return (int) Math.min(net, Math.max(0L, BarMemberPricingService.roundMulDiv(net, batchWeight, totalWeight)));
        }
        return (int) Math.min(net, Math.max(0L, BarMemberPricingService.roundMulDiv(net, hitCount, marks.size())));
    }

    /** 1.0.2 #6 → 1.3.0 Slice 3：订单各支付方式可退明细（单位：分，精准按 payMethodId/平台区分自定义方式与美团/抖音券） */
    public record MethodBreakdown(int method, Long payMethodId, String label, int paidAmount, int refundedAmount, int refundableAmount, boolean online, boolean countInRev) {}

    public Map<Long, List<MethodBreakdown>> breakdownOf(Collection<Long> orderIds) {
        Map<Long, List<MethodBreakdown>> out = new HashMap<>();
        if (orderIds == null || orderIds.isEmpty()) {
            return out;
        }
        BarPayChannelHook hook = channelHook();
        List<BarPaymentDO> list = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .in(BarPaymentDO::getOrderId, orderIds)
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .orderByAsc(BarPaymentDO::getId));
        Set<Long> scanIds = list.stream()
                .filter(p -> isScan(p.getMethod()))
                .map(BarPaymentDO::getId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> channelIds = (hook == null || scanIds.isEmpty()) ? Set.of() : hook.viaChannelIds(scanIds);
        Map<Long, Map<String, BreakdownAcc>> agg = new HashMap<>();
        for (BarPaymentDO p : list) {
            int m = p.getMethod() == null ? 0 : p.getMethod();
            boolean online = isScan(m) && channelIds.contains(p.getId());
            boolean countInRev = p.countsInRevenue();
            String label = BarPayMethodService.displayName(p.getPayMethodName(), m, p.getGrouponPlatform());
            String k = (p.getPayMethodId() != null ? "id:" + p.getPayMethodId() : "m:" + m + ":" + nz(p.getGrouponPlatform()))
                    + ":" + (online ? "1" : "0") + ":" + (countInRev ? "1" : "0");
            BreakdownAcc acc = agg.computeIfAbsent(p.getOrderId(), x -> new LinkedHashMap<>())
                    .computeIfAbsent(k, x -> new BreakdownAcc(m, p.getPayMethodId(), label, online, countInRev));
            acc.paid += nz(p.getAmount());
            acc.refunded += nz(p.getRefundedAmount());
        }
        agg.forEach((oid, map) -> {
            List<MethodBreakdown> rows = new ArrayList<>();
            map.values().forEach(acc -> {
                int refundable = Math.max(0, acc.paid - acc.refunded);
                rows.add(new MethodBreakdown(acc.method, acc.payMethodId, acc.label, acc.paid, acc.refunded, refundable, acc.online, acc.countInRev));
            });
            rows.sort((a, b) -> b.paidAmount() - a.paidAmount());
            out.put(oid, rows);
        });
        return out;
    }

    private static final class BreakdownAcc {
        final int method;
        final Long payMethodId;
        final String label;
        final boolean online;
        final boolean countInRev;
        int paid;
        int refunded;

        BreakdownAcc(int method, Long payMethodId, String label, boolean online, boolean countInRev) {
            this.method = method;
            this.payMethodId = payMethodId;
            this.label = label;
            this.online = online;
            this.countInRev = countInRev;
        }
    }

    private boolean hasPending(Long orderId) {
        return paymentMapper.selectCount(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, orderId).eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING)) > 0;
    }

    private BarPaymentDO requirePayment(Long paymentId) {
        BarPaymentDO payment = paymentId == null ? null : paymentMapper.selectById(paymentId);
        if (payment == null) {
            throw exception(PAYMENT_NOT_EXISTS);
        }
        return payment;
    }

    private static boolean isScan(Integer method) {
        return method != null && (method == BarPaymentDO.METHOD_WECHAT || method == BarPaymentDO.METHOD_ALIPAY);
    }

    /** 归一化幂等操作编号：空白转 null，防止空串 "" 撞唯一键 */
    private static String normRid(String rid) {
        return rid == null || rid.isBlank() ? null : rid.trim();
    }

    /** 防重复时算不算同一种收款方式：扫码的微信、支付宝算一种（客人用哪家由到账时定，出码时选的可能被改过） */
    private static boolean sameMethod(Integer had, Integer want) {
        return had != null && want != null && (had.equals(want) || (isScan(had) && isScan(want)));
    }

    /** 锁住一张单（若属搭台组则按 id 升序锁全组），不管它是什么状态。要在事务里调用，事务结束时自动放开 */
    private BarOrderDO lockOrder(Long id) {
        return minSpendService.lockOrderWithSit(id);
    }

    private static void requireOpen(BarOrderDO order) {
        if (order.getStatus() != BarOrderDO.STATUS_OPEN) {
            throw exception(ORDER_NOT_OPEN);
        }
    }

    /** 0.7.2 #5 红线：单上存在待审批退品（审）时严禁收款或结清 */
    private void requireNoPendingVoid(Long orderId) {
        long pending = voidRequestMapper.selectCount(new LambdaQueryWrapperX<BarVoidRequestDO>()
                .eq(BarVoidRequestDO::getOrderId, orderId)
                .eq(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_PENDING));
        if (pending > 0) {
            throw exception(VOID_APPROVAL_BLOCKS_PAY);
        }
    }

    /** 锁住一张进行中的单。要在事务里调用，事务结束时自动放开 */
    public BarOrderDO lockOpenOrder(Long id) {
        BarOrderDO order = lockOrder(id);
        requireOpen(order);
        return order;
    }

    /** 收款上抄的项目名字不超过 16 个字（跟团购项目的名字一样长） */
    private static String cut(String name) {
        if (name == null || name.codePointCount(0, name.length()) <= GROUPON_NAME_MAX) {
            return name;
        }
        return name.substring(0, name.offsetByCodePoints(0, GROUPON_NAME_MAX));
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    /** 手动折扣，空的当不打折 */
    private static int rateOf(BarOrderDO order) {
        return order.getDiscountRate() == null ? 100 : order.getDiscountRate();
    }

    /** 店里某个人的名字（提示里"店长给的折扣""小周用的优惠"用）；没记是谁、或者取不到名字的写"别人" */
    private String nameOf(Long userId) {
        String name = userId == null ? "" : staffNameService.getNickname(userId);
        return name == null || name.isBlank() ? "别人" : name;
    }

    /** 把"分"写成给人看的"元"，只用在提示文字里 */
    private static String yuan(int fen) {
        String sign = fen < 0 ? "-" : "";
        int abs = Math.abs(fen);
        return sign + (abs % 100 == 0 ? String.valueOf(abs / 100) : String.format("%d.%02d", abs / 100, abs % 100));
    }

    /** 一张单的账。金额单位都是分 */
    @Data
    public static class Quote {
        /** 合计（含套餐部分） */
        private int total;
        /** 手动整单折扣，百分数。只打单点部分。用着预设优惠时是 100 */
        private int discountRate;
        /** 手动减免。只减单点部分。用着预设优惠时是 0 */
        private int reduceAmount;
        /** 预设优惠（打折、满减）让掉多少（整改 D）。只让单点部分；用着手动折扣时是 0 */
        private int promoOff;
        /** 1.0.5 Batch 4A（3A）：启用动态会员价绑定的会员卡 ID 及会员价优惠总额（分） */
        private Long memberPriceCardId;
        private int memberPriceOff;
        /** 1.0.6 #6 会员代金券纯优惠抵扣（分，绝不计入实收） */
        private int voucherOff;
        /** 1.1.0 Batch 1 系统自动抹零减免（分） */
        private int autoWipeOff;
        /** 抹零。只抹单点部分 */
        private boolean wipeZero;
        /** 优惠 = 打折 + 减免 + 预设优惠 + 抹零（= 单点部分 − 单点应收），团购优惠不算在里面 */
        private int discount;
        /** 套餐部分：单上没退的团购套餐行金额之和 */
        private int grouponAmount;
        /** 套餐券收了多少（还有效的） */
        private int grouponPaid;
        /** 团购优惠：还有效的代金券"抵掉的 − 售价"之和 */
        private int grouponOff;
        /** 应收 = 合计 − 优惠 − 团购优惠 */
        private int payable;
        /** 已收 = 收到过的 − 退回去的 */
        private int paid;
        /** 6.2 签单还没回款的 */
        private int credit;
        /** 6.2 预订定金带进来多少（已经在已收里） */
        private int deposit;
        /** 6.2 低消、免没免、低消补差（已经含在应收里） */
        private int minSpend;
        private boolean minWaived;
        private int minDiff;
        /** 退回去的 */
        private int refunded;
        /** 还差 = 套餐待收 + 单点还差。反结账中单点多收时可以是负数；结清的单是 0 */
        private int remaining;
        /** 套餐待收 U = 套餐部分 − 套餐券收了多少。结清的单是 0 */
        private int setDue;
        /**
         * 单点还差 D = 还差 − 套餐待收：现金、收款码、手填最多收这么多；是 0 时代金券也不收（代金券能记几张见 planVoucher）。
         * 反结账中单点多收时是负数；结清的单是 0
         */
        private int normalDue;
    }

    /** 已结清的单最后一次结清里的一样单点的酒（结账页"按杯退"用）。金额单位是分 */
    @Data
    public static class SettleItem {
        /** 订单明细的编号：按杯退时带它 */
        private Long itemId;
        private String productName;
        /** 规格，老结清记录是空 */
        private String specText;
        /** 谁点的；客人自助是 BarShareService.SELF_ORDER（0） */
        private Long orderedBy;
        /** 结清时收钱的份数 */
        private int chargeQty;
        /** 这样酒在那次结清里分到多少（业绩按它） */
        private int share;
        /** 还能勾几杯 = 收钱的份数 − 钱已经按杯退满的杯（只勾了、钱没退满的那一杯还能接着勾，见 BarShareService） */
        private int refundableQty;
        /** 还剩多少没被之前的退款扣掉（勾完剩下的全部杯数时就退这么多） */
        private int refundable;
        /** 按杯退过多少钱（杯账）：再勾 q 杯值 = 头"收钱的份数 − 还能勾的 + q"杯的值 − 它，不超过 refundable */
        private int cupRefunded;
    }

    /** 单上的一行团购套餐（结账页团购券面板用） */
    @Data
    public static class SetLine {
        /** 套餐那一行的编号（记套餐券时带它） */
        private Long itemId;
        /** 哪个团购项目 */
        private Long grouponId;
        /** 1 美团 2 抖音 */
        private Integer platform;
        /** 套餐名（下单时抄的） */
        private String name;
        /** 团购价，单位：分 */
        private int unitPrice;
        /** 还剩几份没退 */
        private int liveQty;
        /** 收了几张还有效的券 */
        private int couponCount;
        /** 第几轮点的 */
        private Integer batchNo;
    }

    /** 1.0.5 Batch 4A（3A + 4A）：会员卡扣款前只读预览（4 桶上限 + 本/赠推荐拆分 + 会员价省额） */
    @Data
    public static class MemberPayPreview {
        private Long orderId;
        private int due;
        private int maxPayable;
        private int capAll;
        private int capPrincipal;
        private int capGift;
        private int b0;
        private int b1;
        private int b2;
        private int b3;
        private int pUsed;
        private int gUsed;
        /** 1.5.0 #3 卡所属等级扣款优先顺序：1=优先本金 2=优先赠金 3=按实时余额比例 */
        private int deductMode;
        /** 1.5.0 #4 本次扣款在多拟阵合法区间内允许扣本金的下限与上限（分） */
        private int minPrincipal;
        private int maxPrincipal;
        private int defaultFromPrincipal;
        private int defaultFromGift;
        private boolean hasForbidden;
        private boolean hasRestricted;
        private Long memberPriceCardId;
        private int currentMemberPriceOff;
        private int potentialMemberPriceOff;
        /** 1.6.0 #14 会员等级折扣 / 方案折扣联动预览字段 */
        private String levelCode;
        private String levelName;
        /** 0=固定会员折扣率 1=方案折扣(关联bar_promo) */
        private int levelDiscountMode;
        /** 生效折扣率（10..100，100 表示无折） */
        private int levelDiscountRate;
        private Long levelPromoId;
        private String levelPromoName;
        private boolean levelPromoAvailable;
        private String levelPromoReason;
        private int levelPromoMatchedCount;
        private boolean canToggleMemberDiscount;
        private String memberDiscountLockedReason;
        /** Helium P1-5：若应用该卡会员折扣是否会导致已核销门店满减代金券失格被摘除 */
        private boolean wouldDropVoucher;
        private String rejectReason;
    }

}
