package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderAdjustDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderBatchDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPromoDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderAdjustMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderBatchMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderItemMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarShiftMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarStaffMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 退单和赠送。都只能在还没结清的单上做（反结账中的单也是没结清的，能做）。
 *
 * 退单：这份酒不要了。不收钱。出品前退的不算出品；出品后退的照算出品、单独记（见下面"出品后退"）。
 * 赠送：这份酒照出，不收钱。不算业绩，但算出品，老板能看到今天送出去多少。
 *
 * 一样酒点了几份不改，另记"退了几份、送了几份"：要收钱的份数 = 点的 − 退的 − 送的。
 * 每做一次都留记录：谁、什么时候、哪样酒、几份、为什么，属于哪一班、哪个营业日。记录只增不改。
 * 做成了才按住班次，没班时自动开一班（退掉、送掉的酒要落在某一班的交班单上）。
 *
 * 跟收钱的关系：
 * - 有扫码在等客人付的时候不能动单上的东西。
 * - 改完之后应收不能比已经收的还少（那样就是多收了客人的钱），要先退款。
 * - 改完之后要是正好收齐了，这张单自动结清。
 * - 反结账中的单不管后两条：可以先多收着，改到正好也不自动结清，要点"结清"（见 BarPayService.afterTotalChanged）。
 * - 改完先让预设优惠跟着重算（totalNotifier），再走 BarPayService.afterTotalChanged：手动减免超出给的人的权限了自动降、
 *   代金券跟着重算、看收没收多、正好收齐就结清。
 *
 * 防重复：可以带一个操作编号（requestId），同一个编号只做一次，重试原样返回（写法见 BarPayService 开头）。
 *
 * 路径里不许有数据库以外的动作（打印、推送、语音提示……）：退单、赠送的接口碰上死锁会整个从头再做（BarRetryOnDeadlock），
 * 预览（preview）是在一个最后一定回滚的事务里照真的走一遍。数据库以外的动作重做不掉、回滚不掉，要加就放到事务提交之后
 * （TransactionSynchronization.afterCommit），预览回滚了自然不会做。第 2 批接云打印、语音提示时照这个写。
 *
 * 一、每班赠送上限（整改 B）
 * - 每人每班手动送出去、还没被退掉的（按原价，也就是赠送记录上的金额）不能超过他岗位上的"每班赠送"（BarPositionDO.giftCap，空着是不限）。
 *   每人各算各的；反结账中的单上送的照算。预设优惠送的不算（那条优惠勾了哪些岗位管着）；店主不受限，也不记。
 * - 按净数：送了又退，额度回来（那杯算退单，不再算赠送）。送在上一班、退在这一班，这一班的额度不变（上一班的事）。新的一班从 0 算。
 * - 数记在员工自己那一行上（bar_staff.gift_shift_id、gift_used）：送的时候锁住这一行读（FOR UPDATE）、当场判断、当场加；
 *   gift_shift_id 跟按住的这一班对不上，就当这一班还没送过。不限额的也照记（店主中途给他设了上限，这一班已经送的照算）。
 * - 为什么不现场去加总赠送记录：数据库是"可重复读"，一个事务里第一次普通查询那一刻看到的数就定住了。这里锁单之后马上就有普通查询
 *   （操作编号、有没有在等扫码、读明细、按住班次的第一步），之后再去加总，看不到排在前面的人刚提交的赠送：
 *   5 张单同时各送一杯 68、上限 200，5 次都会成功。锁住员工行读（加锁读）读到的一定是最新提交的数，当场判断、当场加，就不会超。
 *   也不用"加锁读去加总赠送记录"（FOR SHARE）：它会把这一班的记录连同后面的间隙一起锁住，两个人同时各送一杯，
 *   会各自拿着间隙锁再各自插记录，互相等，被数据库判死锁。这跟 1e 测出来的"先读再锁，六个人同时退款成功四次"是同一类坑。
 * - 改员工行一律只 set 这两栏（LambdaUpdateWrapper），不用 updateById：岗位那一栏是"总是写"的，拿新对象去 updateById 会把他的岗位清空。
 * - 以后谁加新的"送"或者"退掉送出去的"路，都要走这里的 takeGiftQuota、releaseGiftQuota，不然额度会对不上。
 *
 * 二、退收钱的还是送的（整改 B 拆条，整改 D 加了"选退哪种"）
 * - 退单可以选退哪种（part）：charged（不填就是它）先退收钱的、不够再退送出去的（照原来）；gift 只退送出去的那几份
 *   （份数比送着的多报"赠送的只有 N 份"）。界面上这样酒既有送的又有收钱的，才出现"正价 2 · 赠送 1"两个选项，默认正价。
 * - 找退的是哪几条赠送（{@link #reverseGifts}）：这样酒的赠送记录从最近的往前，每条扣掉已经被退过的（退单记录里 ref_id 指向它的份数），
 *   还剩几份就从它退几份，直到退够。读这些记录用普通查询没问题：动同一样酒都要先锁它所在的那张单（并台以后酒在新单上，也是先锁新单），
 *   锁到之后才有第一次普通查询，所以这样酒以前的退送都看得到。只有"同一个人在好几张单上送了多少"要靠锁员工行。
 *   各条赠送还剩的份数加起来对不上这样酒现在送着的份数（整改 B 之前的退单退掉过送的那几份、没记是哪一条），
 *   就分不清了：这一次整个记成"退的是送出去的，不知道是哪一条"（ref_id 空），不冲回谁的额度。
 * - 记录拆开：退收钱的那部分一条（from_gift = 0）；退送出去的，每碰到一条赠送拆一条（from_gift = 1、ref_id = 那条赠送）。
 *   份数、金额加起来跟不拆一样，工作台、交班单的合计不变。同一次操作用同一个时间。
 *   退掉按预设优惠送的那杯，记录上抄上那条优惠的名字（promo_name），不写 promo_id（优惠用了几次从赠送记录数，免得混）。
 * - 操作编号有唯一索引，所以只写在第一条上，后面几条 split_of 记第一条的编号。核对"这个编号做过没有"时按编号找到第一条，
 *   再把 split_of 指向它的几条一起取出来：同一样酒、同是退单、份数加起来一样、退的种类一样（每条退单记着这一次选的是哪种，void_part，
 *   "先退收钱的"和"只退送的"两个方向都严格比）才算同一次，原样返回；不一样报"操作编号重复了"。
 *   最常见的"点 2 杯送 1 杯、退 2 杯"连点两下也只退一次。
 * - 冲回额度：退掉的那条赠送是手动的、送的人不是店主、而且送在按住的这一班，就从送的人那一行的计数里减掉（不小于 0）。
 *   冲回的是原来送的那个人的，不是动手退的人的。一次冲回好几个人的，按账号编号从小到大锁。
 * - 送了又退只算一次：这杯算退单、不再算赠送。数"赠送多少"的地方（BarStatsService 等）一律用"赠送记录 − 退掉的送出去的那几份"，
 *   靠这里记下的 from_gift、ref_id 找回原来那条赠送、记回原来送的人。
 *
 * 三、出品后退（整改 D）
 * - 退单那一刻这一轮已出品（made），而且不是反结账时的补单那一轮（backfill：补记账的酒，退掉是改记错的账），就算出品后退：
 *   这次的退单记录 after_made = 1，明细的 void_made_quantity 加上这几份（退的是送出去的那几份也算：送的酒照样出过品）。
 *   出品统计照算（出品份数 = 点的 − 退的 + 出品后退的），交班单、工作台单列；钱跟普通退单一样。
 * - 2026-12-09 起取消了"待出品"：下单就记成已出品（BarOrderService.placeOrder），所以退单默认都算出品后退。
 *   退单时店员可以改成"还没做"（notMade，比如点错了马上退、或者结完才发现多记了一杯），这次就不算出品后退，
 *   记录上记下是谁改的（made_set_by），今日订单、交班单的明细里带"记为未出品"和人名。原来只有反结账中能改，12-09 起所有退单都能改。
 *   12-09 以前下的、没点过出品的老轮次，退掉照旧算出品前退。
 * - 出品先锁单（见 BarOrderService.markBatchMade），所以退单锁住单子之后读到的"出没出品"一定是对的。
 * - 退团购套餐那一行时，这一轮算出品后退的话，退单记录 after_made = 1，下面每一杯的 void_made_quantity 加上"退的份数 × set_qty"
 *   （出品统计按杯数）；套餐那一行自己的 void_made_quantity 是 0。
 *
 * 四、团购套餐（整改 C，订单明细的三种见 BarOrderService 开头）
 * - 套餐只能整份退：点套餐那一行退，退几份，下面每一杯就跟着退"几份 × set_qty"杯（杯的金额本来是 0）；这一轮"几份"减掉这些杯；
 *   单上的合计、套餐部分（groupon_amount）一起减"团购价 × 几份"，内存里的 order 也先设好再通知"合计变了"。
 *   退单记录照旧一条，记在套餐那一行，金额按这一行的单价（团购价）算。要退单权限，原因照旧。
 * - 套餐不能送（GROUPON_NO_GIFT）：它是客人用券买的。
 * - 套餐里的一杯不能单独退、送（GROUPON_ITEM_LOCKED）：客人只要换一杯的，退掉整份套餐再点（任选的重挑）。
 * - 这一行已经收了团购券的那几份不能退（GROUPON_VOID_RECORDED），要先退券：跟"多收了要先退款再退单"同一个道理。
 *   退完剩下的份数不能少于这一行还有效的套餐券张数。
 * - 从单上存起来的酒（存酒模块）也一样：退完单上这款酒剩的份数，不能比存起来的瓶数少，要先在存酒里作废（收尾时加，
 *   核心不认识存酒，退单之前问一下模块，见 BarVoidCheckHook；套餐按下面的杯算）。
 *
 * 五、退之前先看结果（预览，整改 D，{@link #preview}）
 * - 在一个最后一定回滚的事务里，把这次退单、赠送照真的走一遍（锁单、重算预设优惠、自动降减免、算多收、赠送上限、代金券），
 *   回出"退后应收 ¥X（原 ¥Y）"和几句说明（出品后退、减免降到多少、满减封顶）；做不了的（要先退款、超了赠送上限、要先退券）回原因。
 * - 不带操作编号；班次用"有班按住、没班不开"（BarShiftLock.holdIfOpen），正好收齐也不结清：回滚之后数据库什么都没变，
 *   也不会开出新班、不会在班次那一行上占着唯一键。会短暂锁住这张单（跟真退单一样）、用掉几个自增编号，别的没有影响。
 *
 * 上锁顺序：订单 → 班次（共享锁）→ 员工行（按账号编号从小到大）。员工页改员工行别的栏（换岗位、改密码标记）只锁员工行，
 * 不碰订单和班次，不会互相卡死。
 */
@Service
public class BarAdjustService {

    /** 退单退哪种：先退收钱的，不够再退送出去的（不填就是这个） */
    public static final String PART_CHARGED = "charged";
    /** 退单退哪种：只退送出去的那几份 */
    public static final String PART_GIFT = "gift";
    /** 1.0.8 必改 8：超额赠酒审批豁免员工本班赠额，退品时同样必须跳过释放，严防洗白员工既有本班已用赠额 */
    private static final String OVER_GIFT_PROMO_NAME = "超额赠审批";
    /** 按预设优惠送的那条赠送记录，原因写成"优惠：生日赠饮" */
    private static final String PROMO_REASON = "优惠：";
    /** 预览时记录上写的原因（整个事务最后回滚，不会留下） */
    private static final String PREVIEW_REASON = "预览";
    /** 优惠名最多几个字（跟 bar_order_adjust.promo_name 一样长） */
    private static final int PROMO_NAME_MAX = 12;

    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarMinSpendService minSpendService;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarOrderAdjustMapper adjustMapper;
    @Resource
    private BarStaffMapper staffMapper;
    @Resource
    private BarStaffService staffService;
    @Resource
    private BarShiftMapper shiftMapper;
    @Resource
    private BarPayService payService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarOrderService orderService;
    @Resource
    private BarPermService permService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStaffOpLogService opLogService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarPrinterService printerService;
    @Resource
    private TransactionTemplate transactionTemplate;
    @Resource
    private BarShiftLock shiftLock;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarTotalChangeNotifier totalNotifier;
    @Resource
    private BarCouponQuery couponQuery;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarVoidRequestMapper voidRequestMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarLiveEventMapper liveEventMapper;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarVoidApprovalService voidApprovalService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarMemberCouponService memberCouponService;
    @Resource
    private BarSoldoutService soldoutService;
    /** 退单之前问增值模块（BarVoidCheckHook）：用到的时候才去找，启动时不接好，免得核心和模块绕成一个圈 */
    @Resource
    private ApplicationContext applicationContext;

    /** 退单：把一样酒退掉几份。先退收钱的，不够再退送出去的。requestId 是操作编号，可以不带 */
    public void voidItem(Long itemId, Integer quantity, String reason, String requestId) {
        voidItem(itemId, quantity, reason, requestId, null, null);
    }

    /**
     * 退单：把一样酒退掉几份。part 是退哪种：charged（空也是它）先退收钱的、不够再退送的；gift 只退送出去的那几份。
     * notMade：这一轮已出品、不是补单时，店员改成"还没做"（这次就不算出品后退，记下是谁改的）；别的时候传了也不管。
     * requestId 是操作编号，可以不带
     */
    public void voidItem(Long itemId, Integer quantity, String reason, String requestId, String part, Boolean notMade) {
        voidItem(itemId, quantity, reason, requestId, part, notMade, null);
    }

    /** 1.0.5 Batch 2 (7A)：restoreSoldout 可选——未出品默认自动回补，已出品默认不回补（店长显式传 true 才回补） */
    public void voidItem(Long itemId, Integer quantity, String reason, String requestId, String part, Boolean notMade, Boolean restoreSoldout) {
        execute(new Req(itemId, quantity, reason, BarOrderAdjustDO.TYPE_VOID, null, null, requestId, part,
                Boolean.TRUE.equals(notMade), false, false, false, null, restoreSoldout));
    }

    /** 已经付过钱的一行（按品分账已付、邻桌赠酒）随原路退款一起退掉：只供 BarGuestService 在同事务内联动调用 */
    public void voidPaidItem(Long itemId, Integer quantity, String reason, String requestId, Boolean notMade) {
        execute(new Req(itemId, quantity, reason, BarOrderAdjustDO.TYPE_VOID, null, null, requestId, null, Boolean.TRUE.equals(notMade), true, false));
    }

    /** 0.8.0 #5 退品审核通过：支持已付/未付商品统一标退，产生待退金额时不抛超收异常，交由手工原路退款面板分渠道退回 */
    public void voidItemAfterApprove(Long itemId, Integer quantity, String reason, String requestId, String part) {
        voidItemAfterApprove(itemId, quantity, reason, requestId, part, null);
    }

    public void voidItemAfterApprove(Long itemId, Integer quantity, String reason, String requestId, String part, Boolean restoreSoldout) {
        execute(new Req(itemId, quantity, reason, BarOrderAdjustDO.TYPE_VOID, null, null, requestId, part, false, true, true, false, null, restoreSoldout));
    }

    /** 1.0.10-rc2 P0-1：未结未出票单品免审直取消，严禁 allowOverpaid=true（若已有定金/部分收款覆盖则回滚拦截，不记退单损耗） */
    public void voidItemUnpaidPrepay(Long itemId, Integer quantity, String reason, String requestId, String part, Boolean restoreSoldout) {
        execute(new Req(itemId, quantity, reason, BarOrderAdjustDO.TYPE_VOID, null, null, requestId, part, false, false, false, false, null, restoreSoldout));
    }

    /** 赠送：把一样酒里的几份送给客人。超了这一班的赠送额度报 GIFT_CAP_EXCEEDED。requestId 是操作编号，可以不带 */
    public void giftItem(Long itemId, Integer quantity, String reason, String requestId) {
        execute(new Req(itemId, quantity, reason, BarOrderAdjustDO.TYPE_GIFT, null, null, requestId, null, false, false, false));
    }

    /**
     * v1.7.0 #1：结账页未付明细选员工赠送（代操作模式）。
     * - 入口要求当前操作员具备结账或赠酒权限；
     * - 被选中的归属员工 giftStaffUserId 须为本店在职启用且具备赠酒权限（或店主），严格校验其可赠商品白名单与本班/月度赠额（严禁跨人超额审批）；
     * - bar_order_adjust.operated_by 记归属员工（天然扣减其赠额并归入其赠送报表），proxy_by 记实际点击操作人。
     */
    public void giftItemForStaff(Long itemId, Integer quantity, String reason, String requestId, Long giftStaffUserId) {
        if (giftStaffUserId == null) {
            permService.requireGift();
            giftItem(itemId, quantity, reason, requestId);
            return;
        }
        permService.requireCheckoutOrGift();
        validateProxyGiftTarget(giftStaffUserId);
        Long proxyUserId = SecurityFrameworkUtils.getLoginUserId();
        execute(new Req(itemId, quantity, reason, BarOrderAdjustDO.TYPE_GIFT, null, null, requestId,
                null, false, false, false, false, giftStaffUserId, null, proxyUserId));
    }

    /** v1.7.0 #1：批量选员工赠送（单事务原子校验归属员工白名单与赠额，全部成功或全部回滚） */
    public void giftItemsForStaff(List<Long> itemIds, String reason, String requestId, Long giftStaffUserId) {
        if (giftStaffUserId == null) {
            permService.requireGift();
            giftItems(itemIds, reason, requestId);
            return;
        }
        permService.requireCheckoutOrGift();
        validateProxyGiftTarget(giftStaffUserId);
        Long proxyUserId = SecurityFrameworkUtils.getLoginUserId();
        if (itemIds == null || itemIds.isEmpty()) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        List<Long> ids = itemIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        Long orderId = orderOf(ids.get(0));
        String baseRid = requestId == null || requestId.isBlank() ? null
                : requestId.trim().substring(0, Math.min(30, requestId.trim().length()));
        transactionTemplate.executeWithoutResult(tx -> {
            // L3 Helium P2-3：先锁单再读明细，消除 MySQL RR 快照读与并发改单竞争
            minSpendService.lockOrderWithSit(orderId);
            List<PrepayGiftSplit> prepaySplits = new ArrayList<>();
            DEFERRED_PREPAY_GIFTS.set(prepaySplits);
            try {
                int idx = 0;
                for (Long itemId : ids) {
                    BarOrderItemDO item = itemMapper.selectById(itemId);
                    if (item == null || !orderId.equals(item.getOrderId())) {
                        throw exception(ADJUST_ITEM_NOT_EXISTS);
                    }
                    int charged = nz(item.getQuantity()) - nz(item.getVoidQuantity()) - nz(item.getGiftQuantity());
                    if (charged <= 0) {
                        continue;
                    }
                    String subRid = baseRid == null ? null : baseRid + ":" + (idx++);
                    adjust(orderId, new Req(itemId, charged, reason, BarOrderAdjustDO.TYPE_GIFT, null, null, subRid,
                            null, false, false, false, false, giftStaffUserId, null, proxyUserId), false, true);
                }
                if (!prepaySplits.isEmpty()) {
                    BarOrderDO freshOrder = orderMapper.selectById(orderId);
                    if (freshOrder != null) {
                        releaseOrSplitPrepayGiftedItemsInTx(freshOrder, prepaySplits);
                    }
                }
                BarOrderDO afterBatchOrder = orderMapper.selectById(orderId);
                if (afterBatchOrder != null && Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(afterBatchOrder.getStatus())) {
                    payService.afterTotalChanged(afterBatchOrder, false, false, false, shopSettingService.autoClearAfterPay());
                }
            } finally {
                DEFERRED_PREPAY_GIFTS.remove();
            }
        });
    }

    /** v1.7.0 #1.3：在已持有锁单事务内前置校验整批退品存酒钩子（fail-closed，任一已存酒立拦） */
    void checkVoidBatchItemsInTx(BarOrderDO order, List<BarOrderItemDO> liveItems) {
        if (order == null || liveItems == null || liveItems.isEmpty()) {
            return;
        }
        for (BarOrderItemDO it : liveItems) {
            int avail = nz(it.getQuantity()) - nz(it.getVoidQuantity());
            if (avail <= 0) {
                continue;
            }
            int kind = BarOrderItemDO.kindOf(it.getKind());
            if (kind == BarOrderItemDO.KIND_IN_SET) {
                continue;
            }
            boolean bundle = kind == BarOrderItemDO.KIND_SET || BarOrderItemDO.isCombo(it);
            checkVoid(order, it, bundle, avail);
        }
    }

    /** v1.7.0 #1.3：在已持有锁单事务内原子整批退品（全部退完后再统一执行 afterTotalChanged，防首项触发提前结清） */
    void voidBatchItemsInTx(Long orderId, List<BarOrderItemDO> liveItems, String reason, String baseRid) {
        if (liveItems == null || liveItems.isEmpty()) {
            return;
        }
        int idx = 0;
        for (BarOrderItemDO it : liveItems) {
            int avail = nz(it.getQuantity()) - nz(it.getVoidQuantity());
            if (avail <= 0) {
                continue;
            }
            String subRid = baseRid == null ? null : baseRid + ":" + (idx++);
            adjust(orderId, new Req(it.getId(), avail, reason, BarOrderAdjustDO.TYPE_VOID, null, null, subRid,
                    PART_CHARGED, false, false, false, false, null, null, null), false, true);
        }
        BarOrderDO afterOrder = orderMapper.selectById(orderId);
        if (afterOrder != null && Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(afterOrder.getStatus())) {
            payService.afterTotalChanged(afterOrder, false, false, false, shopSettingService.autoClearAfterPay());
        }
    }

    private void validateProxyGiftTarget(Long giftStaffUserId) {
        cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO targetUser = staffService.getTenantUser(giftStaffUserId);
        if (targetUser == null) {
            throw exception(ORDER_STAFF_INVALID);
        }
        if (!cn.iocoder.yudao.framework.common.enums.CommonStatusEnum.ENABLE.getStatus().equals(targetUser.getStatus())) {
            throw exception(PERM_DENIED, "该员工已停用，不可代其赠送");
        }
        BarPermService.Perms targetPerms = permService.of(giftStaffUserId);
        if (!targetPerms.isOwner() && !targetPerms.isCanGift()) {
            throw exception(PERM_DENIED, "该员工无赠酒权限");
        }
    }

    /** v1.7.0 #1.4（+ L3 Carbon P1-3 hideGiftAmount 脱敏）：本店在职且具备赠酒权限且本班/月度剩余赠额 > 0（含店主不限）的员工名单 */
    public record EligibleGiftStaff(Long userId, String name, String staffNo, boolean owner, boolean unlimited,
                                    Integer shiftCap, int shiftUsed, Integer shiftLeft,
                                    Integer monthlyCap, int monthlyUsed, Integer monthlyLeft,
                                    Integer effectiveLeft, boolean productAllowed,
                                    boolean quotaEnough, boolean quotaMasked) {}

    public List<EligibleGiftStaff> eligibleGiftStaff(Long productId) {
        return eligibleGiftStaff(productId, null);
    }

    public List<EligibleGiftStaff> eligibleGiftStaff(Long productId, Integer amountFen) {
        permService.requireCheckoutOrGift();
        BarPermService.Perms caller = permService.current();
        boolean hideGift = caller != null && !caller.isOwner() && !caller.isReadOnly()
                && caller.getExtPerms() != null && Boolean.TRUE.equals(caller.getExtPerms().getHideGiftAmount());
        List<cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO> users = staffService.getUserList();
        Map<Long, BarStaffDO> staffMap = new HashMap<>();
        for (BarStaffDO st : staffMapper.selectList()) {
            if (st != null && st.getUserId() != null) {
                staffMap.put(st.getUserId(), st);
            }
        }
        BarShiftDO open = shiftMapper.selectOne(BarShiftDO::getStatus, BarShiftDO.STATUS_OPEN);
        String curMonth = (open != null ? BarBizDayService.bizDateOf(open) : bizDayService.todayWithoutOpenShift(LocalDateTime.now()))
                .toString().substring(0, 7);
        List<EligibleGiftStaff> out = new ArrayList<>();
        for (cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO u : users) {
            if (u == null || u.getId() == null) {
                continue;
            }
            if (!cn.iocoder.yudao.framework.common.enums.CommonStatusEnum.ENABLE.getStatus().equals(u.getStatus())) {
                continue;
            }
            Long uid = u.getId();
            BarPermService.Perms p = permService.of(uid);
            if (!p.isOwner() && !p.isCanGift()) {
                continue;
            }
            BarStaffDO st = staffMap.get(uid);
            String displayName = (u.getNickname() != null && !u.getNickname().isBlank())
                    ? u.getNickname().trim() : (u.getUsername() != null ? u.getUsername().trim() : ("员工#" + uid));
            String staffNo = st != null && st.getStaffNo() != null ? st.getStaffNo().trim() : "";
            boolean isOwner = p.isOwner();
            boolean productAllowed = productId == null || permService.isGiftProductAllowed(p, productId);
            if (isOwner) {
                out.add(new EligibleGiftStaff(uid, displayName, staffNo, true, true,
                        null, 0, null, null, 0, null, null, true, true, hideGift));
                continue;
            }
            Integer shiftCap = p.getGiftCap();
            int shiftUsed = st != null && open != null && Objects.equals(st.getGiftShiftId(), open.getId()) ? nz(st.getGiftUsed()) : 0;
            Integer shiftLeft = shiftCap == null ? null : Math.max(0, shiftCap - shiftUsed);
            Integer monthlyCap = p.getMonthlyGiftCap();
            int monthlyUsed = st != null && curMonth.equals(st.getMonthlyGiftMonth()) ? nz(st.getMonthlyGiftUsed()) : 0;
            Integer monthlyLeft = monthlyCap == null ? null : Math.max(0, monthlyCap - monthlyUsed);
            // 仅列出本班与月度剩余赠额均 > 0（或不限）的员工
            if ((shiftLeft != null && shiftLeft <= 0) || (monthlyLeft != null && monthlyLeft <= 0)) {
                continue;
            }
            Integer effectiveLeft;
            if (shiftLeft == null && monthlyLeft == null) {
                effectiveLeft = null;
            } else if (shiftLeft == null) {
                effectiveLeft = monthlyLeft;
            } else if (monthlyLeft == null) {
                effectiveLeft = shiftLeft;
            } else {
                effectiveLeft = Math.min(shiftLeft, monthlyLeft);
            }
            boolean unlimited = shiftCap == null && monthlyCap == null;
            boolean quotaEnough = unlimited || amountFen == null || amountFen <= 0
                    || (effectiveLeft != null && effectiveLeft >= amountFen);
            if (hideGift) {
                out.add(new EligibleGiftStaff(uid, displayName, staffNo, false, unlimited,
                        null, 0, null, null, 0, null, null, productAllowed, quotaEnough, true));
            } else {
                out.add(new EligibleGiftStaff(uid, displayName, staffNo, false, unlimited,
                        shiftCap, shiftUsed, shiftLeft, monthlyCap, monthlyUsed, monthlyLeft, effectiveLeft,
                        productAllowed, quotaEnough, false));
            }
        }
        out.sort(Comparator.comparing((EligibleGiftStaff s) -> !s.owner())
                .thenComparing(s -> !s.productAllowed())
                .thenComparing(s -> !s.quotaEnough())
                .thenComparing(Comparator.comparingInt((EligibleGiftStaff s) -> s.effectiveLeft() == null ? Integer.MAX_VALUE : s.effectiveLeft()).reversed())
                .thenComparing(EligibleGiftStaff::userId));
        return out;
    }

    /**
     * 按一条预设优惠送出一份（"送一杯指定的酒"那种）。记录里写上是按哪条优惠送的（编号和当时的名字，原因写"优惠：名字"），
     * 不算赠送额度。不带操作编号。调用前预设优惠模块已经锁住这张单（同一个事务里再锁一次不要紧）
     */
    public void giftItemByPromo(Long itemId, Long promoId, String promoName) {
        String name = cutName(promoName);
        execute(new Req(itemId, 1, PROMO_REASON + (name == null ? "" : name), BarOrderAdjustDO.TYPE_GIFT, promoId, name, null, null, false, false, false));
    }

    /** 0.9.2 #4 系统商品券核销标记：免额度转 ¥0 赠饮，退品时不回补员工赠送额度（堵死无限刷额度漏洞） */
    public static final String COUPON_PROMO_NAME = "系统商品券";

    /** 1.3.0 Slice 5A/5B：是否为系统商品券核销转赠（归类为验券，不计入手动/活动赠送损耗） */
    public static boolean isCouponGift(BarOrderAdjustDO a) {
        return a != null
                && Integer.valueOf(BarOrderAdjustDO.TYPE_GIFT).equals(a.getType())
                && a.getPromoId() == null
                && COUPON_PROMO_NAME.equals(a.getPromoName());
    }

    /** 1.3.0 Slice 5A/5B：是否为手动赠送（含超额赠审批，不含预设活动赠与系统商品券核销） */
    public static boolean isManualGift(BarOrderAdjustDO a) {
        return a != null
                && Integer.valueOf(BarOrderAdjustDO.TYPE_GIFT).equals(a.getType())
                && a.getPromoId() == null
                && !COUPON_PROMO_NAME.equals(a.getPromoName());
    }

    /** 0.9.2 #4 系统商品券核销：把刚挂入的商品免员工赠额直接转为 ¥0 赠饮 */
    public void giftItemByCoupon(Long itemId, Integer quantity, String reason) {
        String rsn = reason == null || reason.isBlank() ? "商品券核销" : (reason.length() > 50 ? reason.substring(0, 50) : reason);
        execute(new Req(itemId, quantity == null || quantity <= 0 ? 1 : quantity, rsn, BarOrderAdjustDO.TYPE_GIFT, null, COUPON_PROMO_NAME, null, null, false, false, false, true, null));
    }

    /** 1.5.3 #2：批量赠送（giftItems / giftItemsApproved）上下文，将同批次未结先付（prepayPending）的多次赠送聚合成单批释放/拆批出票 */
    private static final ThreadLocal<List<PrepayGiftSplit>> DEFERRED_PREPAY_GIFTS = new ThreadLocal<>();

    private record PrepayGiftSplit(Long orderId, Long origBatchId, Long itemId, int giftedQty,
                                   int origQtyBefore, int origVoidBefore, int origGiftBefore,
                                   boolean comboParent, Long actorId) {}

    /**
     * 0.8.0 #2 批量赠送多个商品（单事务原子校验本班赠送上限，全部成功或全部回滚）
     */
    public void giftItems(List<Long> itemIds, String reason, String requestId) {
        if (itemIds == null || itemIds.isEmpty()) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        List<Long> ids = itemIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        Long orderId = orderOf(ids.get(0));
        String baseRid = requestId == null || requestId.isBlank() ? null
                : requestId.trim().substring(0, Math.min(30, requestId.trim().length()));
        transactionTemplate.executeWithoutResult(tx -> {
            // L3 Helium P2-3：先锁单再读明细，消除 MySQL RR 快照读与并发改单竞争
            minSpendService.lockOrderWithSit(orderId);
            List<PrepayGiftSplit> prepaySplits = new ArrayList<>();
            DEFERRED_PREPAY_GIFTS.set(prepaySplits);
            try {
                int idx = 0;
                for (Long itemId : ids) {
                    BarOrderItemDO item = itemMapper.selectById(itemId);
                    if (item == null || !orderId.equals(item.getOrderId())) {
                        throw exception(ADJUST_ITEM_NOT_EXISTS);
                    }
                    int charged = nz(item.getQuantity()) - nz(item.getVoidQuantity()) - nz(item.getGiftQuantity());
                    if (charged <= 0) {
                        continue;
                    }
                    String subRid = baseRid == null ? null : baseRid + ":" + (idx++);
                    adjust(orderId, new Req(itemId, charged, reason, BarOrderAdjustDO.TYPE_GIFT, null, null, subRid, null, false, false, false), false, true);
                }
                if (!prepaySplits.isEmpty()) {
                    BarOrderDO freshOrder = orderMapper.selectById(orderId);
                    if (freshOrder != null) {
                        releaseOrSplitPrepayGiftedItemsInTx(freshOrder, prepaySplits);
                    }
                }
                // Carbon P1-6：整批赠送与先付拆批全部完成后再统一结算是否关单，并遵循 autoClearAfterPay 防止踢离拼台留桌单
                BarOrderDO afterBatchOrder = orderMapper.selectById(orderId);
                if (afterBatchOrder != null && Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(afterBatchOrder.getStatus())) {
                    payService.afterTotalChanged(afterBatchOrder, false, false, false, shopSettingService.autoClearAfterPay());
                }
            } finally {
                DEFERRED_PREPAY_GIFTS.remove();
            }
        });
    }

    /**
     * 0.9.0 #5 桌台未勾选商品直接点「赠送」进入赠送点单页：
     * 单事务校验岗位赠送权限 + 职位可赠商品白名单 → 落单 → 直接整批转赠并扣减本班赠额（超额整体回滚不留未付孤儿单）。
     */
    public Long placeAndGift(Long orderId, List<BarOrderService.PlaceItem> items, String reason, String requestId) {
        permService.requireGift();
        if (items == null || items.isEmpty()) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        for (BarOrderService.PlaceItem pi : items) {
            if (pi == null || pi.getGrouponId() != null) {
                throw exception(GROUPON_NO_GIFT);
            }
            permService.requireGiftProductAllowed(pi.getProductId());
        }
        String rsn = reason == null || reason.isBlank() ? "赠酒" : reason.trim();
        if (rsn.length() > 50) {
            rsn = rsn.substring(0, 50);
        }
        String baseRid = requestId == null || requestId.isBlank() ? null
                : requestId.trim().substring(0, Math.min(28, requestId.trim().length()));
        final String finalReason = rsn;
        return transactionTemplate.execute(tx -> {
            String placeRid = baseRid == null ? null : baseRid + ":p";
            Long batchId = orderService.placeOrder(orderId, items, null, placeRid, false, false, false, true);
            List<BarOrderItemDO> created = itemMapper.selectList(BarOrderItemDO::getBatchId, batchId);
            int idx = 0;
            for (BarOrderItemDO it : created) {
                if (BarOrderItemDO.kindOf(it.getKind()) != BarOrderItemDO.KIND_NORMAL) {
                    continue;
                }
                int charged = nz(it.getQuantity()) - nz(it.getVoidQuantity()) - nz(it.getGiftQuantity());
                if (charged <= 0) {
                    continue;
                }
                String subRid = baseRid == null ? null : baseRid + ":g" + (idx++);
                // P0-4：在座已结清桌台 placeOrder 会自动 takeOver 开新单，必须使用新建明细的 it.getOrderId()
                adjust(it.getOrderId(), new Req(it.getId(), charged, finalReason, BarOrderAdjustDO.TYPE_GIFT, null, null, subRid, null, false, false, false), false);
            }
            return batchId;
        });
    }

    /** 0.9.0 #4 超额赠送审批通过（已点商品改赠）：豁免个人赠送额度拦截，操作人记为原申请人 */
    public void giftItemsApproved(Long orderId, List<Long> itemIds, String reason, String requestId, Long applicantId) {
        if (itemIds == null || itemIds.isEmpty()) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        String baseRid = requestId == null || requestId.isBlank() ? null
                : requestId.trim().substring(0, Math.min(28, requestId.trim().length()));
        List<PrepayGiftSplit> prepaySplits = new ArrayList<>();
        DEFERRED_PREPAY_GIFTS.set(prepaySplits);
        try {
            int idx = 0;
            for (Long itemId : itemIds) {
                BarOrderItemDO item = itemMapper.selectById(itemId);
                if (item == null || !orderId.equals(item.getOrderId())) {
                    throw exception(ADJUST_ITEM_NOT_EXISTS);
                }
                int charged = nz(item.getQuantity()) - nz(item.getVoidQuantity()) - nz(item.getGiftQuantity());
                if (charged <= 0) {
                    continue;
                }
                String subRid = baseRid == null ? null : baseRid + ":i" + (idx++);
                adjust(orderId, new Req(itemId, charged, reason, BarOrderAdjustDO.TYPE_GIFT, null, OVER_GIFT_PROMO_NAME, subRid,
                        null, false, false, false, true, applicantId), false, true);
            }
            if (!prepaySplits.isEmpty()) {
                BarOrderDO freshOrder = orderMapper.selectById(orderId);
                if (freshOrder != null) {
                    releaseOrSplitPrepayGiftedItemsInTx(freshOrder, prepaySplits);
                }
            }
            BarOrderDO afterBatchOrder = orderMapper.selectById(orderId);
            if (afterBatchOrder != null && Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(afterBatchOrder.getStatus())) {
                payService.afterTotalChanged(afterBatchOrder, false, false, false, shopSettingService.autoClearAfterPay());
            }
        } finally {
            DEFERRED_PREPAY_GIFTS.remove();
        }
    }

    /** 0.9.0 #4 超额赠送审批通过（赠送点单新选酒水）：单事务落单并转赠，豁免个人赠送额度拦截，操作人记为原申请人 */
    public Long placeAndGiftApproved(Long orderId, List<BarOrderService.PlaceItem> items, String reason, String requestId, Long applicantId) {
        if (items == null || items.isEmpty()) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        String rsn = reason == null || reason.isBlank() ? "超额赠酒（已审批）" : reason.trim();
        if (rsn.length() > 50) {
            rsn = rsn.substring(0, 50);
        }
        String baseRid = requestId == null || requestId.isBlank() ? null
                : requestId.trim().substring(0, Math.min(28, requestId.trim().length()));
        String placeRid = baseRid == null ? null : baseRid + ":p";
        Long batchId = orderService.placeOrder(orderId, items, null, placeRid, false, false, false, true);
        List<BarOrderItemDO> created = itemMapper.selectList(BarOrderItemDO::getBatchId, batchId);
        int idx = 0;
        for (BarOrderItemDO it : created) {
            if (BarOrderItemDO.kindOf(it.getKind()) != BarOrderItemDO.KIND_NORMAL) {
                continue;
            }
            int charged = nz(it.getQuantity()) - nz(it.getVoidQuantity()) - nz(it.getGiftQuantity());
            if (charged <= 0) {
                continue;
            }
            String subRid = baseRid == null ? null : baseRid + ":g" + (idx++);
            adjust(it.getOrderId(), new Req(it.getId(), charged, rsn, BarOrderAdjustDO.TYPE_GIFT, null, OVER_GIFT_PROMO_NAME, subRid,
                    null, false, false, false, true, applicantId), false);
        }
        return batchId;
    }

    /**
     * 退之前先看结果（见类开头第五部分）：type 1 退单、2 赠送；part、notMade 同退单。不改任何东西。
     * 做得了回 ok、改之前和改之后的应收、算不算出品后退、几句说明；做不了回 ok = false 和原因（拿别家店的明细也是这样，不带出应收）
     */
    public Preview preview(Long itemId, Integer type, Integer quantity, String part, Boolean notMade) {
        Preview result = new Preview();
        int t = type == null ? 0 : type;
        if (t != BarOrderAdjustDO.TYPE_VOID && t != BarOrderAdjustDO.TYPE_GIFT) {
            result.setMessage("没有这种操作");
            return result;
        }
        Req req = new Req(itemId, quantity, PREVIEW_REASON, t, null, null, null, part, Boolean.TRUE.equals(notMade), false, false);
        try {
            Long orderId = orderOf(itemId);
            Outcome out = transactionTemplate.execute(tx -> {
                // 不管做没做成，最后都回滚
                tx.setRollbackOnly();
                return adjust(orderId, req, true);
            });
            if (out == null) {
                result.setMessage("这样酒不在这张单上");
                return result;
            }
            result.setOk(true);
            result.setPayableBefore(out.payableBefore());
            result.setPayableAfter(out.payableAfter());
            result.setAfterMade(out.afterMade());
            result.setNotes(out.notes());
        } catch (ServiceException e) {
            result.setOk(false);
            result.setMessage(e.getMessage());
        }
        return result;
    }

    public List<BarOrderAdjustDO> getAdjustList(Long orderId) {
        return adjustMapper.selectList(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                .eq(BarOrderAdjustDO::getOrderId, orderId).orderByAsc(BarOrderAdjustDO::getId));
    }

    /** 某个营业日的退单、赠送，晚做的在前 */
    public List<BarOrderAdjustDO> getAdjustListByDate(LocalDate bizDate) {
        return adjustMapper.selectList(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                .eq(BarOrderAdjustDO::getBizDate, bizDate)
                .orderByDesc(BarOrderAdjustDO::getOperatedAt).orderByDesc(BarOrderAdjustDO::getId));
    }

    /**
     * 现在登录的这个人这一班还能送多少（给赠送面板看的，不加锁；真送的时候以 takeGiftQuota 为准）。
     * 没有进行中的班：这一班还没送过，营业日是空。店主（平台进店也当店主看）：不受限，上限和还剩都是空，送了多少是 0。
     */
    public GiftQuota giftQuota() {
        BarPermService.Perms me = permService.current();
        BarShiftDO open = shiftMapper.selectOne(BarShiftDO::getStatus, BarShiftDO.STATUS_OPEN);
        GiftQuota quota = new GiftQuota();
        if (open != null) {
            quota.setBizDate(BarBizDayService.bizDateOf(open));
            quota.setOverdue(BarBizDayService.overdue(open, LocalDateTime.now()));
        }
        if (me.isOwner()) {
            return quota;
        }
        BarStaffDO row = staffMapper.selectOne(BarStaffDO::getUserId, SecurityFrameworkUtils.getLoginUserId());
        int used = row != null && open != null && Objects.equals(row.getGiftShiftId(), open.getId()) ? nz(row.getGiftUsed()) : 0;
        quota.setUsed(used);
        quota.setCap(me.getGiftCap());
        quota.setLeft(me.getGiftCap() == null ? null : Math.max(0, me.getGiftCap() - used));
        // 1.1.0 Batch 2：同步返回员工月度赠额与余量（1.5.0 #11 跟随门店推进后营业日）
        String curMonth = (open != null ? BarBizDayService.bizDateOf(open) : bizDayService.todayWithoutOpenShift(LocalDateTime.now()))
                .toString().substring(0, 7);
        int mUsed = row != null && curMonth.equals(row.getMonthlyGiftMonth()) ? nz(row.getMonthlyGiftUsed()) : 0;
        quota.setMonthlyCap(me.getMonthlyGiftCap());
        quota.setMonthlyUsed(mUsed);
        quota.setMonthlyLeft(me.getMonthlyGiftCap() == null ? null : Math.max(0, me.getMonthlyGiftCap() - mUsed));
        return quota;
    }

    /** 真退、真送：一个事务做完 */
    private void execute(Req req) {
        Long orderId = orderOf(req.itemId());
        transactionTemplate.executeWithoutResult(tx -> {
            adjust(orderId, req, false);
            // P1-7 + 1.0.8 必改 9：有权人员直接退单后自动结掉该商品关联的全部待审单（含多原品换品/多选超额赠送 extra_json 中的非首项），防残留「审」卡死结账
            if (req.type() == BarOrderAdjustDO.TYPE_VOID
                    && (req.requestId() == null || !req.requestId().startsWith("void-req-"))) {
                List<cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO> pendings = voidRequestMapper.selectList(
                        new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO>()
                                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO::getOrderId, orderId)
                                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO::getStatus,
                                        cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO.STATUS_PENDING));
                List<Long> hitIds = new ArrayList<>();
                for (cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO pr : pendings) {
                    if (BarVoidApprovalService.coveredItemIds(pr).contains(req.itemId())) {
                        hitIds.add(pr.getId());
                    }
                }
                if (!hitIds.isEmpty()) {
                    voidRequestMapper.update(null, new LambdaUpdateWrapper<cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO>()
                            .in(cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO::getId, hitIds)
                            .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO::getStatus,
                                    cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO.STATUS_PENDING)
                            .set(cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO::getStatus,
                                    cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO.STATUS_REJECTED)
                            .set(cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO::getReviewerId, SecurityFrameworkUtils.getLoginUserId())
                            .set(cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO::getReviewedAt, LocalDateTime.now())
                            .set(cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO::getReviewNote, "有权人员已直接退品"));
                }
            }
        });
    }

    /** 在事务外面先查出这样酒是哪张单的；进了事务第一件事就是锁单，锁住之后读到的才是最新的 */
    private Long orderOf(Long itemId) {
        BarOrderItemDO found = itemId == null ? null : itemMapper.selectById(itemId);
        if (found == null) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        return found.getOrderId();
    }

    /**
     * 退单或赠送照真的走一遍。preview 是预览：不查、不记操作编号，班次有班才按住、没班不开，正好收齐不结清（整个事务由调用的人回滚）。
     * 回这一次的结果（预览用）；操作编号做过的（重试）回空
     */
    private Outcome adjust(Long orderId, Req req, boolean preview) {
        return adjust(orderId, req, preview, false);
    }

    private Outcome adjust(Long orderId, Req req, boolean preview, boolean deferClose) {
        boolean isVoid = req.type() == BarOrderAdjustDO.TYPE_VOID;
        // 1. 锁单不限状态（含搭台整组串行锁，防并发退/赠最后未付酒水同时自动结清逃低消）：上一次可能已经把单子结清了，重试要原样返回，锁完再判断状态
        BarOrderDO order = minSpendService.lockOrderWithSit(orderId);
        // 2. 操作编号放在锁单之后的第一次普通读去查（预览不带编号）
        if (!preview && req.requestId() != null && done(req)) {
            return null;
        }
        // 3. 单子还能动、这样酒还在这张单上
        if (order.getStatus() != BarOrderDO.STATUS_OPEN) {
            throw exception(ORDER_NOT_OPEN);
        }
        payService.requireNoPending(orderId);
        BarOrderItemDO item = itemMapper.selectById(req.itemId());
        // 刚好在这一瞬间被并台挪到别的单上去了
        if (item == null || !orderId.equals(item.getOrderId())) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        // L3 Carbon P0-2：无论是否处于 inReopen 态，凡被活跃挂账覆盖的明细严禁直接退品或改赠（须先撤销挂账）
        payService.requireNoActiveCreditForItems(orderId, item.getBatchId(), List.of(item.getId()));
        // 0.6.9 还没结清的单上已经单独付过钱的一行（客人扫码自付、按品分账已付、邻桌赠酒），不能走不退钱的普通退单；也不得改赠（P0-4）
        if (isVoid && !req.allowPaidMark() && Boolean.TRUE.equals(item.getPaidMark()) && !BarSettleService.inReopen(order)) {
            throw exception(SPLIT_ITEM_USE_REFUND);
        }
        if (!isVoid && Boolean.TRUE.equals(item.getPaidMark())) {
            throw exception(SPLIT_ITEM_USE_REFUND);
        }
        // R2-P0：换品待补差商品严禁直接退品或改赠（须先补差完成或点击「取消换品」恢复原品）
        if (Boolean.TRUE.equals(item.getSwapDiffPending())) {
            throw exception(SWAP_DIFF_PENDING_LOCKED);
        }
        // 1.5.3 #2（Helium P2-3 + Carbon P1-6）：非审批回放的直接改赠，严禁绕过挂起中的退品/换品/超额赠审批（防拆行导致挂审指针错位或空转假通过）
        if (!preview && !isVoid && !req.bypassGiftCap() && req.promoId() == null) {
            voidApprovalService.requireItemsNotPending(orderId, List.of(item.getId()));
        }
        // 0.9.6 P0-1 & 1.0.10 昨日-26 & 1.5.3 #2：已取消批次仍禁止操作；未结先付批次（prepayPending）允许单品退品或勾选赠送（赠送后即时释放出品与打票）
        BarOrderBatchDO itemBatch = item.getBatchId() == null ? null : batchMapper.selectById(item.getBatchId());
        if (itemBatch != null && Boolean.TRUE.equals(itemBatch.getPrepayCanceled())) {
            throw exception(PREPAY_BATCH_LOCKED);
        }
        boolean isPrepayGift = !isVoid && itemBatch != null && Boolean.TRUE.equals(itemBatch.getPrepayPending());
        int origQtyBefore = nz(item.getQuantity());
        int origVoidBefore = nz(item.getVoidQuantity());
        int origGiftBefore = nz(item.getGiftQuantity());
        // 团购套餐与店内商品套餐：子杯(KIND_IN_SET)严禁单独退/赠；团购套餐不可赠；店内套餐支持整份退/赠并联动子杯
        int kind = BarOrderItemDO.kindOf(item.getKind());
        if (kind == BarOrderItemDO.KIND_IN_SET) {
            throw exception(GROUPON_ITEM_LOCKED);
        }
        boolean grouponSet = kind == BarOrderItemDO.KIND_SET;
        boolean comboParent = BarOrderItemDO.isCombo(item);
        boolean bundle = grouponSet || comboParent;
        if (grouponSet && !isVoid) {
            throw exception(GROUPON_NO_GIFT);
        }
        if (!isVoid && req.promoId() == null && !req.bypassGiftCap()) {
            BarPermService.Perms actorPerms = req.actorId() != null ? permService.of(req.actorId()) : permService.current();
            if (!actorPerms.isOwner() && !actorPerms.isCanGift()) {
                throw exception(PERM_DENIED, "该员工无赠酒权限");
            }
            permService.requireGiftProductAllowed(actorPerms, item.getProductId());
        }
        int payableBefore = payService.quote(order).getPayable();
        int reduceBefore = nz(order.getReduceAmount());
        int promoOffBefore = nz(order.getPromoOff());

        // 4. 这次退几份收钱的、几份送的
        int voided = nz(item.getVoidQuantity());
        int gifted = nz(item.getGiftQuantity());
        int oldCharged = item.getQuantity() - voided - gifted;
        Integer quantity = req.quantity();
        boolean giftPart = isVoid && PART_GIFT.equals(req.part());
        if (giftPart) {
            if (quantity == null || quantity < 1) {
                throw exception(ADJUST_QUANTITY_INVALID, gifted);
            }
            if (quantity > gifted) {
                throw exception(ADJUST_GIFT_PART_INVALID, gifted);
            }
        } else {
            // 退单最多退到一份不剩（送出去的也能退）；赠送只能送还在收钱的那几份
            int max = isVoid ? item.getQuantity() - voided : oldCharged;
            if (quantity == null || quantity < 1 || quantity > max) {
                throw exception(ADJUST_QUANTITY_INVALID, max);
            }
        }
        // 团购套餐收了券的那几份不能退，要先退券：退完剩下的份数不能少于这一行还有效的套餐券张数（普通读，这张单已经锁住）
        if (grouponSet && item.getQuantity() - voided - quantity < couponQuery.recordedOf(orderId, item.getId())) {
            throw exception(GROUPON_VOID_RECORDED);
        }
        // 退单之前问一下增值模块（现在只有存酒：从单上存起来的那几瓶不能退，要先在存酒里作废，见 BarVoidCheckHook）
        if (isVoid) {
            checkVoid(order, item, bundle, quantity);
        }
        // 退单先退要收钱的，不够退的从送出去的里面退；选了"只退送的"就全从送出去的里面退
        int fromGift = !isVoid ? 0 : giftPart ? quantity : Math.max(0, quantity - oldCharged);

        // 5. 出品后退：这一轮已出品、不是补单；店员可以改成"还没做"（记下是谁）。2026-12-09 起下单就算出品，所以退单默认都算出品后退
        Long me = req.actorId() != null ? req.actorId() : SecurityFrameworkUtils.getLoginUserId();
        BarOrderBatchDO batch = batchMapper.selectById(item.getBatchId());
        boolean afterMade = false;
        Long madeSetBy = null;
        if (isVoid && batch != null && Boolean.TRUE.equals(batch.getMade()) && !Boolean.TRUE.equals(batch.getBackfill())) {
            if (req.notMade()) {
                madeSetBy = me;
            } else {
                afterMade = true;
            }
        }

        // 6. 退到送出去的：退的是哪几条赠送（普通读，这张单已经锁住）
        boolean isUnpaidPrepayVoid = isVoid && batch != null && Boolean.TRUE.equals(batch.getPrepayPending());
        List<GiftPart> parts = fromGift > 0 ? reverseGifts(item, fromGift) : List.of();
        // 7. 做成了：按住班次（没班自动开一班）；1.0.10-rc2 P1-2 未结未出票取消改用 holdIfOpen 不强开班
        BarShiftLock.Held held = (preview || isUnpaidPrepayVoid) ? shiftLock.holdIfOpen() : shiftLock.hold(isVoid ? "退单" : "赠送");
        // 8. 班次之后锁员工行：手动赠送占归属员工的每班与月度额度（超额审批通过的豁免额度拦截）；退掉送出去的，送的人额度回来
        if (!isVoid && req.promoId() == null && !req.bypassGiftCap()) {
            BarPermService.Perms actorPerms = req.actorId() != null ? permService.of(req.actorId()) : permService.current();
            if (!actorPerms.isOwner()) {
                takeGiftQuota(me, actorPerms.getGiftCap(), actorPerms.getMonthlyGiftCap(), held, Math.multiplyExact(item.getUnitPrice(), quantity));
            }
        }
        releaseGiftQuota(parts, held);

        // 9. 明细：退的、送的、金额；出品后退的份数（套餐那一行记在下面几杯上）
        if (isVoid) {
            voided += quantity;
            gifted -= fromGift;
        } else {
            gifted += quantity;
        }
        int newCharged = item.getQuantity() - voided - gifted;
        int less = Math.multiplyExact(item.getUnitPrice(), oldCharged - newCharged);
        BarOrderItemDO itemUpdate = new BarOrderItemDO();
        itemUpdate.setId(item.getId());
        itemUpdate.setVoidQuantity(voided);
        itemUpdate.setGiftQuantity(gifted);
        itemUpdate.setAmount(Math.multiplyExact(item.getUnitPrice(), newCharged));
        if (isVoid && req.allowPaidMark() && Boolean.TRUE.equals(item.getPaidMark()) && newCharged <= 0) {
            itemUpdate.setPaidMark(false);
        }
        if (afterMade && !bundle) {
            itemUpdate.setVoidMadeQuantity(Math.addExact(nz(item.getVoidMadeQuantity()), quantity));
        }
        if (fromGift > 0) {
            itemUpdate.setVoidGiftQuantity(Math.addExact(nz(item.getVoidGiftQuantity()), fromGift));
        }
        itemMapper.updateById(itemUpdate);
        // 退套餐（团购/店内）：下面每一杯跟着退"几份 × set_qty"杯；赠送店内套餐时同步子杯 giftQuantity 作展示标记
        List<BarSoldoutService.RestoreTarget> voidedCupTargets = new ArrayList<>();
        int cupsVoided = 0;
        if (isVoid && bundle) {
            cupsVoided = voidCups(orderId, item.getId(), quantity, fromGift, afterMade, voidedCupTargets);
        } else if (!isVoid && comboParent) {
            giftCups(orderId, item.getId(), quantity);
        }

        // 10. 这一轮"几份"说的是要出品的份数：退掉的不用出，送的照出。退套餐减的是下面跟着退的杯数（套餐父行本来就不算份数）
        boolean prepayBatchCleared = false;
        if (batch != null) {
            BarOrderBatchDO batchUpdate = new BarOrderBatchDO();
            batchUpdate.setId(batch.getId());
            int lessCount = isVoid ? (bundle ? cupsVoided : quantity) : 0;
            int nextBatchCount = Math.max(0, batch.getItemCount() - lessCount);
            int nextBatchAmt = Math.max(0, batch.getAmount() - less);
            batchUpdate.setItemCount(nextBatchCount);
            batchUpdate.setAmount(nextBatchAmt);
            // 1.0.10 昨日-26 & rc2 P1-2：先付未出票批次内全部商品均退光后释放 prepayPending 与过期时间（保留划掉「取消」痕迹且不阻塞清台/并台）
            if (isVoid && Boolean.TRUE.equals(batch.getPrepayPending())) {
                List<BarOrderItemDO> siblings = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getBatchId, batch.getId())
                        .ne(BarOrderItemDO::getKind, BarOrderItemDO.KIND_IN_SET));
                boolean allVoided = siblings.stream().allMatch(x -> nz(x.getVoidQuantity()) >= nz(x.getQuantity()));
                if (allVoided) {
                    batchUpdate.setPrepayPending(false);
                    batchUpdate.setPrepayExpireAt(null);
                    prepayBatchCleared = true;
                }
            }
            batchMapper.updateById(batchUpdate);
        }

        // 11. 合计（团购套餐才扣 grouponAmount；店内套餐走常规营收不扣 grouponAmount）
        int total = order.getTotalAmount() - less;
        BarOrderDO orderUpdate = new BarOrderDO();
        orderUpdate.setId(orderId);
        orderUpdate.setTotalAmount(total);
        if (grouponSet) {
            orderUpdate.setGrouponAmount(Math.subtractExact(nz(order.getGrouponAmount()), less));
        }
        orderMapper.updateById(orderUpdate);

        // 12. 记录：退收钱的（或者送的）一条；1.0.10-rc2 P1-2 未结未出票取消不写 bar_order_adjust，避免污染老板看板退单损耗统计
        Long firstLogId = null;
        BarOrderAdjustDO firstInsertedLog = null;
        if (!isUnpaidPrepayVoid) {
            LocalDateTime now = LocalDateTime.now();
            String reason = req.reason();
            List<BarOrderAdjustDO> logs = new ArrayList<>();
            if (quantity - fromGift > 0) {
                BarOrderAdjustDO mainLog = newLog(item, req.type(), quantity - fromGift, reason, me, now, held, req.promoId(),
                        isVoid ? null : req.promoName(), null, afterMade, madeSetBy);
                if (!isVoid && req.proxyBy() != null) {
                    mainLog.setProxyBy(req.proxyBy());
                }
                logs.add(mainLog);
            }
            for (GiftPart part : parts) {
                logs.add(newLog(item, BarOrderAdjustDO.TYPE_VOID, part.quantity(), reason, me, now, held, null,
                        part.gift() == null ? null : promoNameOf(part.gift()), part, afterMade, madeSetBy));
            }
            // 退单记下这一次选的是哪种（拆成几条的每条都记），核对操作编号时严格比（见 done）
            if (isVoid) {
                int voidPart = giftPart ? BarOrderAdjustDO.VOID_PART_GIFT : BarOrderAdjustDO.VOID_PART_CHARGED;
                logs.forEach(log -> log.setVoidPart(voidPart));
            }
            // 操作编号只写在第一条上（唯一索引），后面几条串到第一条。预览不写编号
            BarOrderAdjustDO first = logs.get(0);
            first.setRequestId(preview ? null : req.requestId());
            try {
                adjustMapper.insert(first);
            } catch (DuplicateKeyException e) {
                // 同一个编号同时用在别的单上：同一张单上的重试已经被锁单排好队，到不了这里
                throw exception(REQUEST_ID_REUSED);
            }
            firstLogId = first.getId();
            firstInsertedLog = first;
            for (BarOrderAdjustDO log : logs.subList(1, logs.size())) {
                log.setSplitOf(first.getId());
                adjustMapper.insert(log);
            }
        }

        // 13. 内存里的 order 先同步好（合计、套餐部分），再喊"合计变了"：预设优惠要跟着重算；
        //     然后减免自动降、代金券重算、看收没收多、正好收齐了没有（预览不结清）
        order.setTotalAmount(total);
        if (grouponSet) {
            order.setGrouponAmount(orderUpdate.getGrouponAmount());
        }
        totalNotifier.changed(order);
        boolean singlePrepayGift = !preview && isPrepayGift && batch != null && DEFERRED_PREPAY_GIFTS.get() == null;
        boolean effectiveDeferClose = deferClose || singlePrepayGift;
        payService.afterTotalChanged(order, preview, req.allowOverpaid(), effectiveDeferClose,
                isVoid ? true : shopSettingService.autoClearAfterPay());
        if (!preview && isVoid && !req.allowOverpaid()) {
            payService.requireBucketInvariants(order);
        }
        if (!preview && prepayBatchCleared && batch != null) {
            orderService.cleanupAfterPrepayBatchClearedInTx(order, batch);
        }
        // 1.5.3 #2：对未结先付（prepayPending）商品执行赠送后，释放出品与吧台出票（批量赠送延至整批循环结束后统一合并释放/拆批）
        if (!preview && isPrepayGift && batch != null) {
            PrepayGiftSplit split = new PrepayGiftSplit(orderId, batch.getId(), item.getId(), quantity,
                    origQtyBefore, origVoidBefore, origGiftBefore, comboParent, me);
            List<PrepayGiftSplit> deferred = DEFERRED_PREPAY_GIFTS.get();
            if (deferred != null) {
                deferred.add(split);
            } else {
                releaseOrSplitPrepayGiftedItemsInTx(order, List.of(split));
                // 单品先付改赠完成拆批/释批后再执行自动结清判定（遵循 autoClearAfterPay，防误踢拼台留桌单）
                BarOrderDO latestOrder = orderMapper.selectById(orderId);
                if (latestOrder != null && Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(latestOrder.getStatus())) {
                    payService.afterTotalChanged(latestOrder, false, req.allowOverpaid(), false, shopSettingService.autoClearAfterPay());
                }
            }
        }
        // 0.9.2 #4 PM 1b：若系统商品券核销的商品在桌台被全部退品，自动释放恢复该券为可用，从而解锁对应充值的撤销
        if (!preview && isVoid && item.getQuantity() - voided <= 0) {
            memberCouponService.releaseByVoidedItem(item.getId());
        }
        // 1.0.5 Batch 2 (7A + Carbon P1-1 / P1-3)：
        // - 未出品（或挂起未叫起）退单自动回补同日同 epoch 数量估清；
        // - 已出品退单默认不回补，仅店长/管理员(requireAdmin)显式传 restoreSoldout=true 才补；
        // - 团购套餐退品同步按子杯比例回补。
        if (!preview && isVoid) {
            boolean unmade = !afterMade || Boolean.TRUE.equals(item.getHeld());
            if (!unmade && Boolean.TRUE.equals(req.restoreSoldout())) {
                permService.requireAdmin();
            }
            boolean shouldRestore = unmade
                    ? !Boolean.FALSE.equals(req.restoreSoldout())
                    : Boolean.TRUE.equals(req.restoreSoldout());
            if (shouldRestore) {
                String restoreTag = firstLogId != null ? String.valueOf(firstLogId) : ("item-" + item.getId());
                if (grouponSet) {
                    if (!voidedCupTargets.isEmpty()) {
                        soldoutService.restoreItemsInTx(
                                voidedCupTargets,
                                cn.iocoder.yudao.module.bar.dal.dataobject.BarSoldoutLogDO.ACTION_RESTORE_VOID,
                                "void-set:" + restoreTag);
                    }
                } else if (comboParent) {
                    List<BarSoldoutService.RestoreTarget> allRestore = new ArrayList<>();
                    allRestore.add(new BarSoldoutService.RestoreTarget(item, quantity));
                    allRestore.addAll(voidedCupTargets);
                    soldoutService.restoreItemsInTx(
                            allRestore,
                            cn.iocoder.yudao.module.bar.dal.dataobject.BarSoldoutLogDO.ACTION_RESTORE_VOID,
                            "void-combo:" + restoreTag);
                } else {
                    soldoutService.restoreItemsInTx(
                            List.of(new BarSoldoutService.RestoreTarget(item, quantity)),
                            cn.iocoder.yudao.module.bar.dal.dataobject.BarSoldoutLogDO.ACTION_RESTORE_VOID,
                            "void:" + restoreTag);
                }
            }
        }
        if (!preview) {
            Long effActor = req.actorId() != null ? req.actorId() : SecurityFrameworkUtils.getLoginUserId();
            String opSummary;
            if (isVoid) {
                opSummary = "退品 " + item.getProductName() + " ×" + quantity + "（" + order.getTableNo() + " 桌）";
            } else if (req.proxyBy() != null && !req.proxyBy().equals(effActor)) {
                cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO actorU = staffService.getTenantUser(effActor);
                String actorNm = actorU != null && actorU.getNickname() != null && !actorU.getNickname().isBlank()
                        ? actorU.getNickname().trim() : ("员工#" + effActor);
                opSummary = "代「" + actorNm + "」赠送 " + item.getProductName() + " ×" + quantity + "（" + order.getTableNo() + " 桌）";
            } else {
                opSummary = "赠送 " + item.getProductName() + " ×" + quantity + "（" + order.getTableNo() + " 桌）";
            }
            opLogService.record(
                    isVoid ? cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_VOID : cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_GIFT,
                    orderId, opSummary);
            // 1.3.0 Slice 6A + v1.7.0 #1.4（Carbon P2-5）：事务提交后异步打印退品出品单+传菜退单，或手动赠酒收银单（打印归属赠送人及代操作人）
            if (firstLogId != null) {
                if (isVoid) {
                    List<BarOrderItemDO> voidCupItems = voidedCupTargets.stream()
                            .map(BarSoldoutService.RestoreTarget::item)
                            .toList();
                    printerService.dispatchVoidAfterCommit(order, item, quantity, firstLogId, req.reason(), voidCupItems);
                } else if (firstInsertedLog != null && isManualGift(firstInsertedLog)) {
                    printerService.dispatchGiftAfterCommit(order, item, quantity, firstLogId, req.reason(), effActor, req.proxyBy());
                }
            }
            return new Outcome(payableBefore, 0, afterMade, List.of());
        }
        // 14. 预览：改完的应收和几句说明
        List<String> notes = new ArrayList<>();
        if (afterMade) {
            notes.add("出品后退");
        }
        int reduceAfter = nz(order.getReduceAmount());
        if (reduceAfter < reduceBefore) {
            notes.add("减免降到 ¥" + BarDiscountLogService.yuan(reduceAfter));
        }
        for (BarOrderDO.AppliedPromo ap : BarPromoService.effectiveAppliedPromos(order)) {
            BarOrderDO.PromoRule rule = ap.getRule();
            if (rule != null && Integer.valueOf(BarPromoDO.TYPE_FULL_REDUCE).equals(rule.getType())) {
                int off = nz(ap.getOff());
                if (off > 0 && off < nz(rule.getReduce())) {
                    notes.add((ap.getName() != null ? ap.getName() + " " : "") + "满减封顶");
                } else if (off == 0 && promoOffBefore > 0) {
                    notes.add((ap.getName() != null ? ap.getName() + " " : "") + "满减不满 ¥" + BarDiscountLogService.yuan(nz(rule.getThreshold())));
                }
            }
        }
        return new Outcome(payableBefore, payService.quote(order).getPayable(), afterMade, notes);
    }

    /**
     * 供 refundPaidItem 在调外部通道退款前做同源退单/存酒前置校验（拦截 KIND_IN_SET 子杯，并校验套餐全部子杯是否已存酒，避免通道先退款、本地校验后回滚造成资损）。
     */
    public void checkVoidBeforeRefund(Long orderId, Long itemId, int quantity) {
        BarOrderDO order = orderMapper.selectById(orderId);
        BarOrderItemDO item = itemId == null ? null : itemMapper.selectById(itemId);
        if (order == null || item == null || !orderId.equals(item.getOrderId())) {
            throw exception(ADJUST_ITEM_NOT_EXISTS);
        }
        int kind = BarOrderItemDO.kindOf(item.getKind());
        if (kind == BarOrderItemDO.KIND_IN_SET) {
            throw exception(GROUPON_ITEM_LOCKED);
        }
        boolean bundle = kind == BarOrderItemDO.KIND_SET || BarOrderItemDO.isCombo(item);
        checkVoid(order, item, bundle, quantity);
    }

    /**
     * 退单之前问一下增值模块能不能退（BarVoidCheckHook，现在只有存酒）。告诉它这次退完单上哪几行各少几份：
     * 单点退的就是这一行；退套餐时是套餐下面的每一杯，"几份 × set_qty"杯（跟 voidCups 一样算）。
     * 调用时这张单已经锁住，还没改任何东西；没有模块要管就不多查
     */
    private void checkVoid(BarOrderDO order, BarOrderItemDO item, boolean set, int quantity) {
        Collection<BarVoidCheckHook> hooks = applicationContext.getBeansOfType(BarVoidCheckHook.class).values();
        if (hooks.isEmpty()) {
            return;
        }
        List<BarVoidCheckHook.Cut> cuts = new ArrayList<>();
        if (set) {
            for (BarOrderItemDO cup : itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getOrderId, order.getId()).eq(BarOrderItemDO::getParentId, item.getId()))) {
                int cups = Math.multiplyExact(quantity, nz(cup.getSetQty()));
                if (cups > 0) {
                    cuts.add(new BarVoidCheckHook.Cut(cup, cups));
                }
            }
        } else {
            cuts.add(new BarVoidCheckHook.Cut(item, quantity));
        }
        if (cuts.isEmpty()) {
            return;
        }
        hooks.forEach(hook -> hook.beforeVoid(order, cuts));
    }

    /**
     * 退掉几份套餐（团购或店内商品套餐）时，下面每一杯跟着退"几份 × set_qty"杯。
     * 每个子杯按自身挂起状态（!held）精准计入 voidMadeQuantity（防跨档口半挂起乱记出品后退），并同步扣减被退赠的 giftQuantity。
     */
    private int voidCups(Long orderId, Long setItemId, int sets, int fromGiftSets, boolean afterMade,
                         List<BarSoldoutService.RestoreTarget> cupTargets) {
        int total = 0;
        for (BarOrderItemDO cup : itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, orderId).eq(BarOrderItemDO::getParentId, setItemId))) {
            int cups = Math.multiplyExact(sets, nz(cup.getSetQty()));
            if (cups <= 0) {
                continue;
            }
            BarOrderItemDO cupUpdate = new BarOrderItemDO();
            cupUpdate.setId(cup.getId());
            cupUpdate.setVoidQuantity(Math.addExact(nz(cup.getVoidQuantity()), cups));
            if (fromGiftSets > 0 && nz(cup.getGiftQuantity()) > 0) {
                int giftDrop = Math.min(nz(cup.getGiftQuantity()), Math.multiplyExact(fromGiftSets, nz(cup.getSetQty())));
                cupUpdate.setGiftQuantity(nz(cup.getGiftQuantity()) - giftDrop);
                cupUpdate.setVoidGiftQuantity(Math.addExact(nz(cup.getVoidGiftQuantity()), giftDrop));
            }
            if (afterMade && !Boolean.TRUE.equals(cup.getHeld())) {
                cupUpdate.setVoidMadeQuantity(Math.addExact(nz(cup.getVoidMadeQuantity()), cups));
            }
            itemMapper.updateById(cupUpdate);
            if (cupTargets != null) {
                cupTargets.add(new BarSoldoutService.RestoreTarget(cup, cups));
            }
            total = Math.addExact(total, cups);
        }
        return total;
    }

    /**
     * 1.5.3 #2：未结先付（prepayPending）商品改赠后即时解除挂起并出吧台出品票：
     * - 若原未结批次内已无剩余待付收费商品，直接将原批次转为 made=true, prepayPending=false 并出票；
     * - 若原未结批次内仍有其他未付商品，拆出 1 个独立的已出品赠饮批次（made=true, prepayPending=false）承载本次被赠商品并出票，原批次其余未付商品继续保持未付挂起。
     */
    private void releaseOrSplitPrepayGiftedItemsInTx(BarOrderDO order, List<PrepayGiftSplit> splits) {
        if (order == null || splits == null || splits.isEmpty()) {
            return;
        }
        Map<Long, List<PrepayGiftSplit>> byBatch = new LinkedHashMap<>();
        for (PrepayGiftSplit sp : splits) {
            if (sp != null && sp.origBatchId() != null) {
                byBatch.computeIfAbsent(sp.origBatchId(), k -> new ArrayList<>()).add(sp);
            }
        }
        LocalDateTime now = LocalDateTime.now();
        for (Map.Entry<Long, List<PrepayGiftSplit>> entry : byBatch.entrySet()) {
            Long origBatchId = entry.getKey();
            List<PrepayGiftSplit> batchSplits = entry.getValue();
            BarOrderBatchDO origBatch = batchMapper.selectById(origBatchId);
            if (origBatch == null || !Boolean.TRUE.equals(origBatch.getPrepayPending())
                    || Boolean.TRUE.equals(origBatch.getPrepayCanceled())) {
                continue;
            }
            Long actorId = batchSplits.get(0).actorId();
            if (actorId == null) {
                actorId = SecurityFrameworkUtils.getLoginUserId();
            }
            List<BarOrderItemDO> allBatchItems = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getBatchId, origBatchId)
                    .orderByAsc(BarOrderItemDO::getId));
            boolean hasRemainingUnpaid = false;
            for (BarOrderItemDO it : allBatchItems) {
                int kind = BarOrderItemDO.kindOf(it.getKind());
                if (kind == BarOrderItemDO.KIND_IN_SET) {
                    continue;
                }
                int avail = nz(it.getQuantity()) - nz(it.getVoidQuantity());
                if (avail <= 0) {
                    continue;
                }
                if (kind == BarOrderItemDO.KIND_SET) {
                    if (couponQuery.recordedOf(order.getId(), it.getId()) < avail) {
                        hasRemainingUnpaid = true;
                        break;
                    }
                } else {
                    int charged = Math.max(0, avail - nz(it.getGiftQuantity()));
                    if (charged > 0 && !Boolean.TRUE.equals(it.getPaidMark())) {
                        hasRemainingUnpaid = true;
                        break;
                    }
                }
            }
            if (!hasRemainingUnpaid) {
                batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                        .eq(BarOrderBatchDO::getId, origBatchId)
                        .set(BarOrderBatchDO::getPrepayPending, false)
                        .set(BarOrderBatchDO::getPrepayExpireAt, null)
                        .set(BarOrderBatchDO::getMade, true)
                        .set(BarOrderBatchDO::getMadeBy, actorId != null ? actorId : origBatch.getOrderedBy())
                        .set(BarOrderBatchDO::getMadeAt, now));
                origBatch.setPrepayPending(false);
                origBatch.setPrepayExpireAt(null);
                origBatch.setMade(true);
                origBatch.setMadeBy(actorId != null ? actorId : origBatch.getOrderedBy());
                origBatch.setMadeAt(now);
                List<BarOrderItemDO> liveToPrint = new ArrayList<>();
                for (BarOrderItemDO it : allBatchItems) {
                    int avail = nz(it.getQuantity()) - nz(it.getVoidQuantity());
                    if (avail <= 0) continue;
                    if (Boolean.TRUE.equals(it.getHeld()) && !Boolean.TRUE.equals(it.getSwapDiffPending())) {
                        BarOrderItemDO upd = new BarOrderItemDO();
                        upd.setId(it.getId());
                        upd.setHeld(false);
                        itemMapper.updateById(upd);
                        it.setHeld(false);
                    }
                    liveToPrint.add(it);
                }
                orderService.cleanupAfterPrepayBatchClearedInTx(order, origBatch);
                if (!liveToPrint.isEmpty()) {
                    printerService.dispatchOrderPlacedAfterCommit(order, origBatch, liveToPrint);
                }
                continue;
            }

            // 原未结批次仍有其他未付收费商品：拆出 1 个独立的已出品赠饮批次承载本次被赠商品并出票
            int maxBatchNo = batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                            .select(BarOrderBatchDO::getBatchNo)
                            .eq(BarOrderBatchDO::getOrderId, order.getId()))
                    .stream().mapToInt(b -> b.getBatchNo() == null ? 0 : b.getBatchNo()).max().orElse(0);
            BarOrderBatchDO giftBatch = new BarOrderBatchDO();
            giftBatch.setOrderId(order.getId());
            giftBatch.setBatchNo(maxBatchNo + 1);
            giftBatch.setRemark("未结单赠送");
            giftBatch.setItemCount(0);
            giftBatch.setAmount(0);
            giftBatch.setMade(true);
            giftBatch.setMadeBy(actorId != null ? actorId : origBatch.getOrderedBy());
            giftBatch.setMadeAt(now);
            giftBatch.setBackfill(false);
            giftBatch.setSelfOrder(false);
            giftBatch.setOrderedBy(actorId != null ? actorId : origBatch.getOrderedBy());
            giftBatch.setOrderedAt(now);
            giftBatch.setShiftId(origBatch.getShiftId());
            giftBatch.setBizDate(origBatch.getBizDate());
            giftBatch.setPrepayPending(false);
            giftBatch.setPrepayCanceled(false);
            giftBatch.setPrepayExpireAt(null);
            giftBatch.setCashCalled(false);
            giftBatch.setSettledMark(false);
            batchMapper.insert(giftBatch);

            int movedOpsCount = 0;
            List<BarOrderItemDO> movedItems = new ArrayList<>();
            Map<Long, Long> replacedCashIds = new HashMap<>();
            Set<Long> removedCashIds = new HashSet<>();
            for (PrepayGiftSplit sp : batchSplits) {
                BarOrderItemDO it = itemMapper.selectById(sp.itemId());
                if (it == null || !origBatchId.equals(it.getBatchId())) {
                    continue;
                }
                int curAvail = nz(it.getQuantity()) - nz(it.getVoidQuantity());
                int curCharged = Math.max(0, curAvail - nz(it.getGiftQuantity()));
                if (curCharged == 0) {
                    // 整行已全额改赠：整行（及套餐子杯）迁入 giftBatch 并解除挂起
                    removedCashIds.add(it.getId());
                    BarOrderItemDO moveUpd = new BarOrderItemDO();
                    moveUpd.setId(it.getId());
                    moveUpd.setBatchId(giftBatch.getId());
                    moveUpd.setHeld(false);
                    itemMapper.updateById(moveUpd);
                    it.setBatchId(giftBatch.getId());
                    it.setHeld(false);
                    movedItems.add(it);
                    if (sp.comboParent()) {
                        List<BarOrderItemDO> cups = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                                .eq(BarOrderItemDO::getOrderId, order.getId())
                                .eq(BarOrderItemDO::getParentId, it.getId())
                                .orderByAsc(BarOrderItemDO::getId));
                        for (BarOrderItemDO cup : cups) {
                            BarOrderItemDO cupUpd = new BarOrderItemDO();
                            cupUpd.setId(cup.getId());
                            cupUpd.setBatchId(giftBatch.getId());
                            cupUpd.setHeld(false);
                            itemMapper.updateById(cupUpd);
                            cup.setBatchId(giftBatch.getId());
                            cup.setHeld(false);
                            movedItems.add(cup);
                            movedOpsCount += Math.max(0, nz(cup.getQuantity()) - nz(cup.getVoidQuantity()));
                        }
                    } else {
                        movedOpsCount += Math.max(0, curAvail);
                    }
                } else {
                    // 单行部分改赠：保留原 item.id（确保 bar_order_adjust.item_id 与 requestId 幂等键 100% 一致）迁入 giftBatch，
                    // 原未结批次新建兄弟行承接剩余未付份数（保持 held=true）
                    int giftedQty = sp.giftedQty();
                    int remainQty = Math.max(0, sp.origQtyBefore() - giftedQty);
                    int origSoldoutDed = nz(it.getSoldoutDeductedQty());
                    int origSoldoutRes = nz(it.getSoldoutRestoredQty());
                    int giftedSoldoutDed = Math.min(origSoldoutDed, giftedQty);
                    int remainSoldoutDed = Math.max(0, origSoldoutDed - giftedSoldoutDed);

                    BarOrderItemDO remain = cn.iocoder.yudao.framework.common.util.object.BeanUtils.toBean(it, BarOrderItemDO.class);
                    remain.setId(null);
                    remain.setCreator(null);
                    remain.setCreateTime(null);
                    remain.setUpdater(null);
                    remain.setUpdateTime(null);
                    remain.setBatchId(origBatchId);
                    remain.setQuantity(remainQty);
                    remain.setVoidQuantity(sp.origVoidBefore());
                    remain.setVoidMadeQuantity(0);
                    remain.setVoidGiftQuantity(0);
                    remain.setGiftQuantity(sp.origGiftBefore());
                    remain.setAmount(Math.multiplyExact(nz(it.getUnitPrice()), curCharged));
                    remain.setHeld(true);
                    remain.setPaidMark(false);
                    remain.setSoldoutDeductedQty(remainSoldoutDed);
                    remain.setSoldoutRestoredQty(Math.min(origSoldoutRes, remainSoldoutDed));
                    itemMapper.insert(remain);
                    replacedCashIds.put(it.getId(), remain.getId());

                    BarOrderItemDO giftedUpd = new BarOrderItemDO();
                    giftedUpd.setId(it.getId());
                    giftedUpd.setBatchId(giftBatch.getId());
                    giftedUpd.setQuantity(giftedQty);
                    giftedUpd.setVoidQuantity(0);
                    giftedUpd.setVoidMadeQuantity(0);
                    giftedUpd.setVoidGiftQuantity(0);
                    giftedUpd.setGiftQuantity(giftedQty);
                    giftedUpd.setAmount(0);
                    giftedUpd.setPromoOff(0);
                    giftedUpd.setMemberPriceOff(0);
                    giftedUpd.setHeld(false);
                    giftedUpd.setSoldoutDeductedQty(giftedSoldoutDed);
                    giftedUpd.setSoldoutRestoredQty(0);
                    itemMapper.updateById(giftedUpd);
                    it.setBatchId(giftBatch.getId());
                    it.setQuantity(giftedQty);
                    it.setVoidQuantity(0);
                    it.setGiftQuantity(giftedQty);
                    it.setAmount(0);
                    it.setHeld(false);
                    movedItems.add(it);

                    if (sp.comboParent()) {
                        List<BarOrderItemDO> cups = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                                .eq(BarOrderItemDO::getOrderId, order.getId())
                                .eq(BarOrderItemDO::getParentId, it.getId())
                                .orderByAsc(BarOrderItemDO::getId));
                        for (BarOrderItemDO cup : cups) {
                            int setQty = Math.max(1, nz(cup.getSetQty()));
                            int giftedCups = Math.multiplyExact(giftedQty, setQty);
                            int remainCups = Math.multiplyExact(remainQty, setQty);
                            int remainVoidCups = Math.multiplyExact(sp.origVoidBefore(), setQty);
                            int remainGiftCups = Math.multiplyExact(sp.origGiftBefore(), setQty);
                            int cupDed = nz(cup.getSoldoutDeductedQty());
                            int cupGiftedDed = Math.min(cupDed, giftedCups);
                            int cupRemainDed = Math.max(0, cupDed - cupGiftedDed);

                            BarOrderItemDO remainCup = cn.iocoder.yudao.framework.common.util.object.BeanUtils.toBean(cup, BarOrderItemDO.class);
                            remainCup.setId(null);
                            remainCup.setCreator(null);
                            remainCup.setCreateTime(null);
                            remainCup.setUpdater(null);
                            remainCup.setUpdateTime(null);
                            remainCup.setBatchId(origBatchId);
                            remainCup.setParentId(remain.getId());
                            remainCup.setQuantity(remainCups);
                            remainCup.setVoidQuantity(remainVoidCups);
                            remainCup.setGiftQuantity(remainGiftCups);
                            remainCup.setHeld(true);
                            remainCup.setSoldoutDeductedQty(cupRemainDed);
                            remainCup.setSoldoutRestoredQty(Math.min(nz(cup.getSoldoutRestoredQty()), cupRemainDed));
                            itemMapper.insert(remainCup);

                            BarOrderItemDO cupUpd = new BarOrderItemDO();
                            cupUpd.setId(cup.getId());
                            cupUpd.setBatchId(giftBatch.getId());
                            cupUpd.setQuantity(giftedCups);
                            cupUpd.setVoidQuantity(0);
                            cupUpd.setGiftQuantity(giftedCups);
                            cupUpd.setHeld(false);
                            cupUpd.setSoldoutDeductedQty(cupGiftedDed);
                            cupUpd.setSoldoutRestoredQty(0);
                            itemMapper.updateById(cupUpd);
                            cup.setBatchId(giftBatch.getId());
                            cup.setQuantity(giftedCups);
                            cup.setVoidQuantity(0);
                            cup.setGiftQuantity(giftedCups);
                            cup.setHeld(false);
                            movedItems.add(cup);
                            movedOpsCount += giftedCups;
                        }
                    } else {
                        movedOpsCount += giftedQty;
                    }
                }
            }
            batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                    .eq(BarOrderBatchDO::getId, giftBatch.getId())
                    .set(BarOrderBatchDO::getItemCount, movedOpsCount));
            giftBatch.setItemCount(movedOpsCount);
            batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                    .eq(BarOrderBatchDO::getId, origBatchId)
                    .set(BarOrderBatchDO::getItemCount, Math.max(0, nz(origBatch.getItemCount()) - movedOpsCount)));
            // Helium P2-3 + Carbon P1-6：同步改写挂起中的按品现金呼叫 cash_items（拆行替换为 remain.id，整行移出则剔除/关单），并在无呼现覆盖时恢复剩余未结项超时计时
            syncCashCallEventsAfterPrepayGiftSplit(order, origBatch, replacedCashIds, removedCashIds, actorId, now);
            if (!movedItems.isEmpty()) {
                printerService.dispatchOrderPlacedAfterCommit(order, giftBatch, movedItems);
            }
        }
    }

    /** 1.5.3 #2（Helium P2-3 + Carbon P1-6）：同步更新本单未结呼现事件中的 cashItems 指针，防止拆行后待收现金悬空或原未结批永不超时 */
    private void syncCashCallEventsAfterPrepayGiftSplit(BarOrderDO order, BarOrderBatchDO origBatch,
                                                        Map<Long, Long> replacedCashIds, Set<Long> removedCashIds,
                                                        Long actorId, LocalDateTime now) {
        if ((replacedCashIds == null || replacedCashIds.isEmpty()) && (removedCashIds == null || removedCashIds.isEmpty())) {
            return;
        }
        List<cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO> openCash = liveEventMapper.selectList(
                new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO>()
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO::getKind, BarCashCallService.KIND_CASH)
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO::getOrderId, order.getId())
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO::getStatus, cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO.STATUS_OPEN)
                        .last("FOR UPDATE"));
        if (openCash.isEmpty()) {
            return;
        }
        boolean anyEventClosed = false;
        Set<Long> stillCoveredItemIds = new HashSet<>();
        boolean hasWholeOrderCashEvent = false;
        for (cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO ev : openCash) {
            String raw = ev.getCashItems();
            if (raw == null || raw.isBlank()) {
                hasWholeOrderCashEvent = true;
                continue;
            }
            java.util.LinkedHashSet<String> nextTokens = new java.util.LinkedHashSet<>();
            boolean changed = false;
            for (String tok : raw.split(",")) {
                String trimmed = tok.trim();
                if (trimmed.isEmpty()) continue;
                try {
                    Long id = Long.valueOf(trimmed);
                    if (replacedCashIds != null && replacedCashIds.containsKey(id)) {
                        Long nextId = replacedCashIds.get(id);
                        nextTokens.add(String.valueOf(nextId));
                        stillCoveredItemIds.add(nextId);
                        changed = true;
                    } else if (removedCashIds != null && removedCashIds.contains(id)) {
                        changed = true;
                    } else {
                        nextTokens.add(trimmed);
                        stillCoveredItemIds.add(id);
                    }
                } catch (NumberFormatException ignored) {
                    nextTokens.add(trimmed);
                }
            }
            if (!changed) {
                continue;
            }
            if (nextTokens.isEmpty()) {
                liveEventMapper.update(null, new LambdaUpdateWrapper<cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO>()
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO::getId, ev.getId())
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO::getStatus, cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO.STATUS_OPEN)
                        .set(cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO::getStatus, cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO.STATUS_DONE)
                        .set(cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO::getHandledBy, actorId)
                        .set(cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO::getHandledAt, now));
                anyEventClosed = true;
            } else {
                liveEventMapper.update(null, new LambdaUpdateWrapper<cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO>()
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO::getId, ev.getId())
                        .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO::getStatus, cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO.STATUS_OPEN)
                        .set(cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO::getCashItems, String.join(",", nextTokens)));
            }
        }
        if (anyEventClosed && Boolean.TRUE.equals(origBatch.getCashCalled()) && !hasWholeOrderCashEvent) {
            List<BarOrderItemDO> remainItems = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getBatchId, origBatch.getId())
                    .ne(BarOrderItemDO::getKind, BarOrderItemDO.KIND_IN_SET));
            boolean origStillCalled = remainItems.stream().anyMatch(x -> x.getId() != null && stillCoveredItemIds.contains(x.getId()));
            if (!origStillCalled) {
                int mins = shopSettingService.unpaidCancelMinutes();
                LocalDateTime nextExpire = mins > 0 ? now.plusMinutes(mins) : null;
                batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                        .eq(BarOrderBatchDO::getId, origBatch.getId())
                        .set(BarOrderBatchDO::getCashCalled, false)
                        .set(BarOrderBatchDO::getPrepayExpireAt, nextExpire));
            }
        }
    }

    /** 赠送店内商品套餐时同步更新子杯 giftQuantity 作展示标记（子杯照常出品，金额恒为 0） */
    private void giftCups(Long orderId, Long comboItemId, int sets) {
        for (BarOrderItemDO cup : itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, orderId).eq(BarOrderItemDO::getParentId, comboItemId))) {
            int cups = Math.multiplyExact(sets, nz(cup.getSetQty()));
            if (cups <= 0) continue;
            BarOrderItemDO cupUpdate = new BarOrderItemDO();
            cupUpdate.setId(cup.getId());
            cupUpdate.setGiftQuantity(Math.addExact(nz(cup.getGiftQuantity()), cups));
            itemMapper.updateById(cupUpdate);
        }
    }

    /**
     * 这个操作编号做过没有。做过而且是同一次回 true，调用的原样返回；做过但不是同一次报 REQUEST_ID_REUSED；没做过回 false。
     * 同一次：同一样酒、同一种（退单、赠送）、份数加起来一样；退单还要退的种类一样（"先退收钱的"还是"只退送的"，
     * 两个方向都严格比：记录上记着那一次选的是哪种，void_part）。一次退单拆成了几条的，编号只在第一条上，
     * 后面几条用 split_of 串着，一起取出来把份数加起来比。
     * 记 void_part 之前的老退单（空）照原来比：选了"只退送的"的，第一条要是退送的；选"先退收钱的"的不比
     * （收钱的那时已经退光了，第一条也会是退送的，分不出来）。
     * 商家端"结果不明再点一次"原样重发同样的份数、种类和编号（见 ItemAdjust.vue），所以严格比不会把真的重试挡掉
     */
    private boolean done(Req req) {
        BarOrderAdjustDO first = adjustMapper.selectOne(BarOrderAdjustDO::getRequestId, req.requestId());
        if (first == null) {
            return false;
        }
        int total = nz(first.getQuantity());
        for (BarOrderAdjustDO split : adjustMapper.selectList(BarOrderAdjustDO::getSplitOf, first.getId())) {
            total += nz(split.getQuantity());
        }
        boolean wantGift = PART_GIFT.equals(req.part());
        boolean samePart;
        if (req.type() != BarOrderAdjustDO.TYPE_VOID) {
            samePart = true;
        } else if (first.getVoidPart() != null) {
            samePart = first.getVoidPart() == (wantGift ? BarOrderAdjustDO.VOID_PART_GIFT : BarOrderAdjustDO.VOID_PART_CHARGED);
        } else {
            samePart = !wantGift || Boolean.TRUE.equals(first.getFromGift());
        }
        Long expectedActor = req.actorId() != null ? req.actorId() : SecurityFrameworkUtils.getLoginUserId();
        boolean sameActor = req.type() != BarOrderAdjustDO.TYPE_GIFT
                || Objects.equals(first.getOperatedBy(), expectedActor);
        if (req.itemId().equals(first.getItemId()) && Integer.valueOf(req.type()).equals(first.getType())
                && req.quantity() != null && req.quantity() == total && samePart && sameActor) {
            return true;
        }
        throw exception(REQUEST_ID_REUSED);
    }

    /**
     * 退到送出去的那几份时，退的是哪几条赠送：这样酒的赠送记录从最近的往前，每条扣掉已经被退过的（退单记录里 ref_id 指向它的份数），
     * 还剩几份就从它退几份，直到退够 count 份。调用前这样酒所在的那张单已经锁住；item 是这次改之前的样子。
     * 先对一遍账：各条赠送还剩的份数加起来，应该正好是这样酒现在送着的份数（item 上的 giftQuantity）。
     * 对不上，说明以前有退单退掉过送的那几份、却没记退的是哪一条（整改 B 之前的退单都没记）：这时分不清还剩的是哪几条，
     * 这一次整个记成"退的是送出去的，不知道是哪一条"（ref_id 空），也不冲回谁的额度，免得指错一条、冲回给错的人。
     * "只退送的"（整改 D）也用它。
     */
    private List<GiftPart> reverseGifts(BarOrderItemDO item, int count) {
        List<BarOrderAdjustDO> logs = adjustMapper.selectList(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                .eq(BarOrderAdjustDO::getItemId, item.getId()).orderByDesc(BarOrderAdjustDO::getId));
        // 每条赠送已经被退掉了几份
        Map<Long, Integer> taken = new HashMap<>();
        for (BarOrderAdjustDO log : logs) {
            if (Integer.valueOf(BarOrderAdjustDO.TYPE_VOID).equals(log.getType()) && log.getRefId() != null) {
                taken.merge(log.getRefId(), nz(log.getQuantity()), Integer::sum);
            }
        }
        // 每条赠送还剩几份，从最近的往前排
        List<BarOrderAdjustDO> gifts = new ArrayList<>();
        List<Integer> remains = new ArrayList<>();
        int remainTotal = 0;
        for (BarOrderAdjustDO log : logs) {
            if (!Integer.valueOf(BarOrderAdjustDO.TYPE_GIFT).equals(log.getType())) {
                continue;
            }
            int remain = Math.max(0, nz(log.getQuantity()) - taken.getOrDefault(log.getId(), 0));
            gifts.add(log);
            remains.add(remain);
            remainTotal += remain;
        }
        if (remainTotal != nz(item.getGiftQuantity())) {
            return List.of(new GiftPart(null, count, Math.multiplyExact(item.getUnitPrice(), count)));
        }
        List<GiftPart> parts = new ArrayList<>();
        int left = count;
        for (int i = 0; i < gifts.size() && left > 0; i++) {
            int take = Math.min(remains.get(i), left);
            if (take > 0) {
                parts.add(new GiftPart(gifts.get(i), take, Math.multiplyExact(item.getUnitPrice(), take)));
                left -= take;
            }
        }
        if (left > 0) {
            // 对得上账就退得够（count 不会比送着的多）；万一不够，剩下的同样记成不知道是哪一条
            parts.add(new GiftPart(null, left, Math.multiplyExact(item.getUnitPrice(), left)));
        }
        return parts;
    }

    /**
     * 手动赠送占额度（1.1.0 Batch 2：同锁原子校验每班限额 + 月度限额）：
     * 锁住送的人自己那一行（SELECT ... FOR UPDATE，按 订单 -> 班次 -> 员工行 锁序防死锁），
     * 营业月跨月自动清零 monthly_gift_used；任一超限立刻回滚事务不留脏账。
     */
    private void takeGiftQuota(Long userId, Integer shiftCap, Integer fallbackMonthlyCap, BarShiftLock.Held held, int amount) {
        BarStaffDO row = lockStaff(userId);
        int used = row != null && held != null && Objects.equals(row.getGiftShiftId(), held.id()) ? nz(row.getGiftUsed()) : 0;
        if (shiftCap != null && (long) used + amount > shiftCap) {
            throw exception(GIFT_CAP_EXCEEDED, BarPermService.yuanText(Math.max(0, shiftCap - used)));
        }
        String bizMonth = (held != null ? held.bizDate() : bizDayService.today())
                .toString().substring(0, 7);
        int mUsed = row != null && bizMonth.equals(row.getMonthlyGiftMonth()) ? nz(row.getMonthlyGiftUsed()) : 0;
        Integer monthlyCap = (row != null && Integer.valueOf(1).equals(row.getCustomGiftCap()))
                ? row.getMonthlyGiftCap()
                : fallbackMonthlyCap;
        if (monthlyCap != null && (long) mUsed + amount > monthlyCap) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException(
                    "超出本月赠送额度，本月剩余 " + BarPermService.yuanText(Math.max(0, monthlyCap - mUsed)) + " 元");
        }
        if (row == null || held == null) {
            return;
        }
        staffMapper.update(null, new LambdaUpdateWrapper<BarStaffDO>()
                .eq(BarStaffDO::getId, row.getId())
                .set(BarStaffDO::getGiftShiftId, held.id())
                .set(BarStaffDO::getGiftUsed, (int) Math.min(Integer.MAX_VALUE, (long) used + amount))
                .set(BarStaffDO::getMonthlyGiftMonth, bizMonth)
                .set(BarStaffDO::getMonthlyGiftUsed, (int) Math.min(Integer.MAX_VALUE, (long) mUsed + amount)));
    }

    /**
     * 退掉了送出去的那几份：
     * - 本班送出的，退回本班 giftUsed；
     * - 同营业月内送出的，退回当月 monthlyGiftUsed（跨班次仍在同一月也精准退回）；
     * 按账号编号从小到大锁防死锁。
     */
    private void releaseGiftQuota(List<GiftPart> parts, BarShiftLock.Held held) {
        if (parts == null || parts.isEmpty()) {
            return;
        }
        TreeMap<Long, Integer> shiftBack = new TreeMap<>();
        TreeMap<Long, Map<String, Integer>> monthBack = new TreeMap<>();
        Set<Long> allUsers = new TreeSet<>();
        for (GiftPart part : parts) {
            BarOrderAdjustDO gift = part.gift();
            if (gift == null || gift.getPromoId() != null || COUPON_PROMO_NAME.equals(gift.getPromoName())
                    || OVER_GIFT_PROMO_NAME.equals(gift.getPromoName()) || gift.getOperatedBy() == null) {
                continue;
            }
            Long uid = gift.getOperatedBy();
            if (permService.isOwner(uid)) continue;
            if (held != null && Objects.equals(gift.getShiftId(), held.id())) {
                shiftBack.merge(uid, part.amount(), Math::addExact);
                allUsers.add(uid);
            }
            if (gift.getBizDate() != null) {
                String gm = gift.getBizDate().toString().substring(0, 7);
                monthBack.computeIfAbsent(uid, k -> new HashMap<>()).merge(gm, part.amount(), Math::addExact);
                allUsers.add(uid);
            }
        }
        for (Long uid : allUsers) {
            BarStaffDO row = lockStaff(uid);
            if (row == null) continue;
            LambdaUpdateWrapper<BarStaffDO> uw = new LambdaUpdateWrapper<BarStaffDO>()
                    .eq(BarStaffDO::getId, row.getId());
            boolean dirty = false;
            Integer sb = shiftBack.get(uid);
            if (sb != null && sb > 0 && held != null && Objects.equals(row.getGiftShiftId(), held.id())) {
                uw.set(BarStaffDO::getGiftUsed, Math.max(0, nz(row.getGiftUsed()) - sb));
                dirty = true;
            }
            Map<String, Integer> mbMap = monthBack.get(uid);
            if (mbMap != null && row.getMonthlyGiftMonth() != null) {
                Integer mb = mbMap.get(row.getMonthlyGiftMonth());
                if (mb != null && mb > 0) {
                    uw.set(BarStaffDO::getMonthlyGiftUsed, Math.max(0, nz(row.getMonthlyGiftUsed()) - mb));
                    dirty = true;
                }
            }
            if (dirty) {
                staffMapper.update(null, uw);
            }
        }
    }

    /** 加锁读某个人的员工那一行（本店的，按店铺 + 账号的唯一索引等值锁）。没有那一行是空 */
    private BarStaffDO lockStaff(Long userId) {
        return staffMapper.selectOne(new LambdaQueryWrapperX<BarStaffDO>()
                .eq(BarStaffDO::getUserId, userId).last("FOR UPDATE"));
    }

    /**
     * 一条退单或赠送记录。part 不是空的就是"退掉的是送出去的那几份"。promoName：按预设优惠送的（和退掉这种送的）那条优惠的名字。
     * afterMade、madeSetBy 只有退单用（见类开头第三部分）。held 是空（预览、没有进行中的班）：班次是空，营业日按现在往前推 6 小时
     */
    private BarOrderAdjustDO newLog(BarOrderItemDO item, int type, int quantity, String reason, Long operator,
                                    LocalDateTime at, BarShiftLock.Held held, Long promoId, String promoName,
                                    GiftPart part, boolean afterMade, Long madeSetBy) {
        BarOrderAdjustDO log = new BarOrderAdjustDO();
        log.setOrderId(item.getOrderId());
        log.setBatchId(item.getBatchId());
        log.setItemId(item.getId());
        log.setType(type);
        log.setProductName(item.getProductName());
        log.setQuantity(quantity);
        log.setAmount(Math.multiplyExact(item.getUnitPrice(), quantity));
        log.setReason(reason.trim());
        log.setOperatedBy(operator);
        log.setOperatedAt(at);
        log.setShiftId(held == null ? null : held.id());
        log.setBizDate(held == null ? bizDayService.today() : held.bizDate());
        log.setPromoId(promoId);
        log.setPromoName(cutName(promoName));
        log.setFromGift(part != null);
        log.setRefId(part == null || part.gift() == null ? null : part.gift().getId());
        boolean isVoid = type == BarOrderAdjustDO.TYPE_VOID;
        log.setAfterMade(isVoid && afterMade);
        log.setMadeSetBy(isVoid ? madeSetBy : null);
        return log;
    }

    /** 一条赠送记录是按哪条预设优惠送的：记下的名字；老记录没记名字的，从原因（"优惠：生日赠饮"）里取。手动送的是空 */
    public static String promoNameOf(BarOrderAdjustDO gift) {
        if (gift.getPromoName() != null && !gift.getPromoName().isBlank()) {
            return gift.getPromoName();
        }
        return gift.getPromoId() == null ? null : promoNameFromReason(gift.getReason());
    }

    /** 原因写成"优惠：生日赠饮"的，取出优惠名；不是这样写的回空 */
    private static String promoNameFromReason(String reason) {
        if (reason == null || !reason.startsWith(PROMO_REASON)) {
            return null;
        }
        return cutName(reason.substring(PROMO_REASON.length()).trim());
    }

    /** 优惠名截到 12 个字；空的回空 */
    private static String cutName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String trimmed = name.trim();
        return trimmed.codePointCount(0, trimmed.length()) <= PROMO_NAME_MAX ? trimmed
                : trimmed.substring(0, trimmed.offsetByCodePoints(0, PROMO_NAME_MAX));
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    /**
     * 一次退单或赠送要做的：哪样酒、几份、为什么、退单还是赠送；按预设优惠送的带优惠编号和名字；
     * 操作编号；退哪种（charged、gift）；改成"未出品"（还没做）
     */
    private record Req(Long itemId, Integer quantity, String reason, int type, Long promoId, String promoName,
                       String requestId, String part, boolean notMade, boolean allowPaidMark, boolean allowOverpaid,
                       boolean bypassGiftCap, Long actorId, Boolean restoreSoldout, Long proxyBy) {
        Req(Long itemId, Integer quantity, String reason, int type, Long promoId, String promoName,
            String requestId, String part, boolean notMade, boolean allowPaidMark, boolean allowOverpaid) {
            this(itemId, quantity, reason, type, promoId, promoName, requestId, part, notMade, allowPaidMark, allowOverpaid, false, null, null, null);
        }

        Req(Long itemId, Integer quantity, String reason, int type, Long promoId, String promoName,
            String requestId, String part, boolean notMade, boolean allowPaidMark, boolean allowOverpaid,
            boolean bypassGiftCap, Long actorId) {
            this(itemId, quantity, reason, type, promoId, promoName, requestId, part, notMade, allowPaidMark, allowOverpaid, bypassGiftCap, actorId, null, null);
        }

        Req(Long itemId, Integer quantity, String reason, int type, Long promoId, String promoName,
            String requestId, String part, boolean notMade, boolean allowPaidMark, boolean allowOverpaid,
            boolean bypassGiftCap, Long actorId, Boolean restoreSoldout) {
            this(itemId, quantity, reason, type, promoId, promoName, requestId, part, notMade, allowPaidMark, allowOverpaid, bypassGiftCap, actorId, restoreSoldout, null);
        }
    }

    /** 做完的结果（预览用）：改之前、改之后的应收，算不算出品后退，几句说明 */
    private record Outcome(int payableBefore, int payableAfter, boolean afterMade, List<String> notes) {
    }

    /** 退掉送出去的几份：退的是哪一条赠送（对不上的是空）、几份、按原价多少钱 */
    private record GiftPart(BarOrderAdjustDO gift, int quantity, int amount) {
    }

    /** 这一班还能送多少。金额单位都是分 */
    @Data
    public static class GiftQuota {
        /** 岗位的每班上限。空着是不限（店主也是空） */
        private Integer cap;
        /** 这一班我手动送出去、还没被退掉的，按原价 */
        private int used;
        /** 还能送多少 = cap − used，不小于 0。不限是空 */
        private Integer left;
        /** 进行中那一班的营业日。没有进行中的班是空 */
        private LocalDate bizDate;
        /** 那一班过了第二天早上 6 点还没交（额度是这几晚合用的） */
        private boolean overdue;
        /** 1.1.0 Batch 2：月度赠额上限/当月已用/当月剩余（分） */
        private Integer monthlyCap;
        private int monthlyUsed;
        private Integer monthlyLeft;
    }

    /** 退单、赠送的预览结果。金额单位都是分 */
    @Data
    public static class Preview {
        /** 做得了没有 */
        private boolean ok;
        /** 做不了的原因（跟真做时报的那一句一样）。做得了是空 */
        private String message;
        /** 改之前的应收 */
        private Integer payableBefore;
        /** 改之后的应收 */
        private Integer payableAfter;
        /** 这次退单算不算出品后退 */
        private boolean afterMade;
        /** 几句说明：出品后退、减免降到 ¥6.80、满减封顶、满减不满 ¥300 */
        private List<String> notes = new ArrayList<>();
    }

}
