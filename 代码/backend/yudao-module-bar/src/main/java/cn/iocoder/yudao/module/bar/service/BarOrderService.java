package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.collection.CollUtil;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderItemDO.ChosenSpec;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 订单：开台、撤台、点单和加单、出品、换桌、并台、清台、反结账。收钱在 BarPayService。
 *
 * 三条要守住的：
 * 1. 所有查询都由底座自动加上"只看本店"的条件，这里不用、也不许自己绕开。
 * 2. 钱由后端自己算：单价取酒单上的价格加规格加价，前端传来的任何价格都不认。
 * 3. 凡是要改一张单的操作，先把这张单锁住再改，免得两个人同时操作把账算乱。锁单是这次操作在数据库里做的第一件事。
 *
 * 清台（结清不等于空桌）：
 * - 收齐、结清以后单子是"已结账"，桌子还占着（open_key 仍是桌号），店员点"清台"才空。
 *   业绩、提成、交班都按结清那一刻算，跟清不清台无关。
 * - 清台只对已结清的单：把 open_key 清空，记下谁几点清的，单子本身不动。已经清过的再点也算成功（两台手机同时点不冒红字）。
 * - 没清台时客人再点：在这张已结清的桌上点"加单"，下单时在同一个事务里把旧单清台、在这张桌接一张新单
 *   （人数照旧单，开台人是下单的人），这一轮落在新单上。两个人同时这样点，后一个锁到旧单时它已经不占桌了，
 *   报"A3 刚有变动，刷新后再点"，只多出一张新单。
 * - 开台碰上已结清没清台的桌：拦住，报"A3 已结清，先清台"（桌台图没刷新的手机不能把还坐着客人的桌开给新客人）。换桌的目标桌也一样。
 * - 结清并清台：先喝后结的店收钱时可以一步到位（见 BarPayService）。
 * - 一键清台（交班页，打烊时用，简报以后加的）：把已结清没清台的桌一次清掉，每张单照清台的写法锁、不开班（见 clearSettled）。
 * - 跟撤台的区别：撤台只对进行中、没酒没钱的单，单子作废；清台只对已结清的单，单子不动，只把桌腾出来。
 *   撤掉的是已结清的桌上客人再点时接出来的新单：退回接新单之前，旧单回到桌上，还是已结清、没清台（见 cancelOrder）。
 *
 * 2026-12-09 起取消了"待出品"（用户定）：下单就记成已出品（见 placeOrder），吧台凭小票做、上；商家端不再有"出品"按钮、
 * 待出品清单、桌上的标、清台前多问的那一下。下面这一段待办的算法、pending-batches 接口、pendingBatchCount、batch-made 接口都留着：
 * 只对 12-09 以前下的、没点过出品的老轮次还有数，手机上还没更新的老体验包也还在调。新下的单这里都是 0。
 *
 * 待办（待出品，用户 2026-12-01 定的第 5 件）：吧台待办只算还占着桌的单（open_key 不空）上没出品的轮次。
 * - 清了台（清台、结清并清台、一键清台），单上没出品的那几轮就从待办里拿掉：店员工作台的待办、老板待办和桌台页顶上的
 *   "待出品 N 桌"、桌台格子上的"待出品"都不再算它。不记成出品（酒没做出来）：这几轮的 made 不动，出品数照旧按点单记录数
 *   （BarOutputService 不看出没出品）。清台前那一下"N 轮待出品 · 确认清台"照留（界面上）。
 * - 不占桌的反结账中的单（清了台以后才反结账的）也不算：它清台时已经拿掉了。以前清了台的老单上没出品的轮次一样不再显示。
 * - 例外：已结清没清台的桌上客人再点、接了新单（takeOver），旧单清台了、但客人还坐着，旧单上没出品的几轮要接着做。
 *   旧单记下接到了哪张新单（next_order_id），待办顺着它（新单后来被并走的，再顺着 merged_into）找到还占着桌的那一张：
 *   这几轮照算，桌号写那一张的，算进那一张的"几轮待出品"；那一张清了台，这几轮跟着拿掉。见 getPendingBatches、pendingCounts。
 *   接出来的新单点的酒全退掉、撤了台：旧单回到桌上（已结清没清台），这几轮照旧挂着，等清台时再提醒、再拿掉（见 cancelOrder）。
 * - 待出品还能点"出品"（不管单子占不占桌），点了照常记出品。
 *
 * 反结账（已结清的单重新打开来改，改完再结清）：
 * - 谁能做：看这张单最近一次结清在哪一班。那一班还开着，店主和岗位开了退款的人能做；交了（老数据没班次的也按交了算），只有店主。
 *   这个判断要在按住班次之后做：先查后按的话，查完到按住之间那一班可能被交掉（见 BarPermService.requireReopen）。
 * - 不能反结账的：没结清的；结清后退过款的（不然结清后退给客人的钱会被当成"还差"，店员会找客人再收一次）。
 * - 做了什么：写一条反结账记录冲掉最近那次结清（见 BarSettleService），单子改回进行中，反结账次数加一。桌子不动：
 *   还占着桌的留在这张桌上；已经清了台的（桌上可能已经是新客人）不占桌，改完重新结清也不回桌。
 * - 反结账期间：收过钱也能改优惠；可以先多收着（要先退款才能结清）；退单赠送改到正好不自动结清，要点"结清"；
 *   不能换桌、并台、撤台；从结账页"补单"下的那一轮直接算已出品（补记账，酒早就上过了），桌台详情上"加单"的照常进待出品。
 *   重新结清时提成照旧按第一次结清那一刻的规则算。
 *
 * 防重复：点单可以带一个操作编号（requestId），同一个编号只下一次单，重试原样返回上次那一轮（写法见 BarPayService 开头）。
 *
 * 出品和并台（整改 D）：
 * - 出品先锁单：先在事务外查出这一轮是哪张单，事务里先锁这张单（不限状态），锁住之后再读一遍这一轮，单号变了（刚被并到别的单上）
 *   报"刚并了台，刷新后再点"。这样退单锁住单子以后读到的"出没出品"一定是对的（出品后退照数据算，见 BarAdjustService）。
 * - 并台多三道，都在核心里查（用单上的栏和存下的样子，不读预设优惠的表）：被并走的用着打折满减类的预设优惠不能并（先取消）；
 *   两张都用过预设优惠（挂着打折满减，或者按明细有按优惠送的酒）不能并；并进打过手动折扣、用着预设优惠的单，要并的人得有那个权限
 *   （见 mergeOrder）。"没打折的单可以并进打过折的单"照留，只是收紧成有权限的人才能这么并。
 *
 * 团购套餐怎么进单（整改 C，团购是免费核心）：
 * - 点一份套餐，单上是一行"套餐"（kind 1）带钱：单价是团购价，金额 = 团购价 × 份数，商品编号是 0，抄下哪个团购项目、哪个平台、名字，
 *   规格那一栏抄一份内容摘要（"金汤力 · 莫吉托 · 盐烤坚果"），没有图。
 *   下面几行"杯"（kind 2，parent_id 指向套餐那一行）不带钱、只管出品：真的酒款编号，名字、图片照抄，单价和金额都是 0，
 *   set_qty 是每份套餐里有几杯，份数 = set_qty × 点了几份。这一轮"几份"加的是杯数（吧台要做的就是这几杯）。
 * - 价钱只认团购项目上的团购价，前端不传价钱；下单时抄下来，以后改了团购价，已经点的不变。
 * - 规格：固定的那一组指定了规格的照它（酒单上已经没有这个规格了报 GROUPON_SPEC_GONE，先在后台改套餐）；
 *   没指定的组、任选的组按默认规格：每组取第一个不加价的选项，没有不加价的就取第一个。加价一律不收（杯的规格里加价记 0）。
 *   要少冰这类，写在这一轮的备注里。
 * - 任选：一组几款酒，店员挑够这一组的杯数（可以重复挑同一款）；点 n 份时 n 份按同一种挑法，客人要不同挑法就分开加。
 *   同一款酒、同一个规格在几组里都出现的，合成一行杯，set_qty 相加。
 * - 核对（锁单之后）：项目在、启用着、是套餐；固定的和挑中的每一款都在酒单上（删了报 GROUPON_PRODUCT_GONE）、在售（沽清、下架的
 *   整份点不了，报 PRODUCT_NOT_ON_SALE）；任选挑的酒在这一组里、杯数刚好（不对报 GROUPON_PICK_INVALID）。
 * - 单上的套餐部分（订单的 groupon_amount）= 没退的套餐行金额之和，合计（total_amount）里照样含它。改了它（点套餐、退套餐、并台）
 *   要先把内存里的 order 也设好（合计、套餐部分），再通知"合计变了"：预设优惠重算、后面算应收都按 order 里的数。
 * - 单子收过钱时，点单、并台之后让代金券重新算抵多少（BarVoucherFit）：单点部分变多了，抵不满的代金券能抵回去。
 *   这两样只会让单子变多、不会多收，所以不走 BarPayService.afterTotalChanged。反结账打开以后也算一遍（防御，正常不变）。
 *
 * 以后所有读订单明细的代码都照这张表分（BarOrderItemDO.kind）：
 *   管钱的（应收、业绩、提成、结清记录、预设优惠、退款摊到谁头上）：看 kind 0 和 1。kind 1 的金额之和就是套餐部分；
 *     kind 2 金额是 0，不进结清记录
 *   管活的（待出品、吧台单子、出品统计、从单上选酒存酒）：看 kind 0 和 2。kind 1 不算份数
 *   退单、赠送：kind 0 照旧；kind 1 只能整份退、不能送；kind 2 不能单独动（跟着套餐退，见 BarAdjustService）
 */
@Service
public class BarOrderService {

    /** 今日订单/存酒回溯默认窗口天数（存酒关联严格保留 7 天） */
    public static final int DAY_LOG_MAX_DAYS = 7;
    /** 1.6.0 #16：订单页营业日筛选最大回溯天数（默认当天，最多往前 90 天） */
    public static final int CLOSED_LIST_MAX_DAYS = 90;
    /** v1.4.0 Slice 1 (#8)：单行商品最大下单数量（支持团建/包场大批量点单） */
    public static final int MAX_ITEM_QUANTITY = 99_999;
    /** v1.4.0 Slice 1 (#8 Helium P2-1)：单行与整单金额上限（分；1000 万元 = 10 亿分，远低于 Integer.MAX_VALUE 防 32 位整型溢出） */
    public static final long MAX_LINE_AMOUNT_FEN = 1_000_000_000L;
    public static final long MAX_ORDER_AMOUNT_FEN = 1_000_000_000L;
    /** 订单明细的规格那一栏最长几个字（数据库 varchar(200)） */
    private static final int SPEC_TEXT_MAX = 200;

    /** v1.4.0 Slice 1 (#8 Helium P2-1)：使用 long 计算单行金额并校验上限，防大数量乘法 int 溢出返回 500 */
    public static int safeLineAmount(int unitPrice, int quantity) {
        if (unitPrice < 0 || quantity < 0) {
            throw exception(ORDER_AMOUNT_OVERFLOW);
        }
        long amt = (long) unitPrice * (long) quantity;
        if (amt > MAX_LINE_AMOUNT_FEN) {
            throw exception(ORDER_AMOUNT_OVERFLOW);
        }
        return (int) amt;
    }

    /** v1.4.0 Slice 1 (#8 Helium P2-1)：使用 long 校验批次/整单累计金额上限 */
    public static int safeAddAmount(long base, long add) {
        if (base < 0 || add < 0) {
            throw exception(ORDER_AMOUNT_OVERFLOW);
        }
        long sum = base + add;
        if (sum < 0 || sum > MAX_ORDER_AMOUNT_FEN) {
            throw exception(ORDER_AMOUNT_OVERFLOW);
        }
        return (int) sum;
    }

    /** v1.4.0 Slice 1 (#8)：套餐子杯展开等数量乘法 long 守卫 */
    public static int safeMulQty(int a, int b) {
        if (a < 0 || b < 0) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                    .invalidParamException("商品数量不对");
        }
        long prod = (long) a * (long) b;
        if (prod > Integer.MAX_VALUE) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                    .invalidParamException("商品数量超过系统上限，请核对数量");
        }
        return (int) prod;
    }

    /** v1.4.0 Slice 1 (#8)：批次/明细累计数量加法 long 守卫 */
    public static int safeAddQty(int a, int b) {
        long sum = (long) a + (long) b;
        if (sum < 0 || sum > Integer.MAX_VALUE) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                    .invalidParamException("商品数量超过系统上限，请核对数量");
        }
        return (int) sum;
    }

    @Resource
    private BarTotalChangeNotifier totalNotifier;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarStaffMapper staffMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarReservationMapper reservationMapper;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarPrinterService printerService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStaffService staffService;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderItemMapper itemMapper;
    @Resource
    private BarTableMapper tableMapper;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarAreaMapper areaMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarCategoryMapper categoryMapper;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarRefundMapper refundMapper;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarVoidApprovalService voidApprovalService;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarCreditTabMapper creditMapper;
    @Resource
    private BarOrderSettleMapper settleMapper;
    @Resource
    private BarShiftMapper shiftMapper;
    @Resource
    private BarShiftLock shiftLock;
    @Resource
    private BarSettleService settleService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarGrouponMapper grouponMapper;
    @Resource
    private BarVoucherFit voucherFit;
    @Resource
    private BarOrderAdjustMapper adjustMapper;
    @Resource
    private BarPayService payService;
    @Resource
    private BarMinSpendService minSpendService;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarWineMapper wineMapper;
    @Resource
    private TransactionTemplate transactionTemplate;
    @Resource
    private BarOpenGiftService openGiftService;
    @Resource
    private BarTableRuleService tableRuleService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarMemberCouponService memberCouponService;
    @Resource
    private BarSoldoutService soldoutService;
    @Resource
    private BarRecipeService recipeService;
    @Resource
    private BarComboService comboService;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarVoidRequestMapper voidRequestMapper;
    @Resource
    private ObjectProvider<BarPayChannelHook> channelHookProvider;
    @Resource
    private BarPayChannelTxnMapper payChannelTxnMapper;
    @Resource
    private BarMemberTxnMapper memberTxnMapper;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarDeptService deptService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStaffOpLogService opLogService;
    @Resource
    private BarCouponQuery couponQuery;
    @Resource
    private BarLiveEventMapper liveEventMapper;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarCashCallService cashCallService;
    @Resource
    private cn.iocoder.yudao.module.bar.dal.mysql.BarProductSkuMapper productSkuMapper;
    @Resource
    private BarDailyCloseMapper dailyCloseMapper;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarOrderAttributionService attributionService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStockService stockService;

    private boolean isChannelPay(Long paymentId) {
        BarPayChannelHook hook = channelHookProvider == null ? null : channelHookProvider.getIfAvailable();
        return hook != null && hook.viaChannel(paymentId);
    }

    // ========== 开台、撤台、清台 ==========

    /**
     * 开台。一张桌同时只挂一张单（进行中的，或者结清了还没清台的）：先普通读看这张桌挂着谁，再靠数据库的唯一索引兜底
     * （两个人同时点开台时只有一个成功）。开成了才按住班次，没班时自动开一班。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long openOrder(Long tableId, Integer guests) {
        return openOrder(tableId, guests, null, null, null);
    }

    /**
     * 6.2 开台：可以带负责员工（这张桌的业绩归谁，必须是这家店的人）、熟客的手机尾号（4 位数字）和称呼。都可以不带。
     * 一个事务：按住班次那一步不成（比如上一班等老板验收），刚插的这张单要一起撤掉。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long openOrder(Long tableId, Integer guests, Long staffId, String customerTail, String customerName) {
        return openOrder(tableId, guests, staffId, customerTail, customerName, null);
    }

    /** 6.2 开台：再多一样低消（分，0 或不带是没有）。店员正式开台：命中"开台例送"的规则就送（0.6.7） */
    @Transactional(rollbackFor = Exception.class)
    public Long openOrder(Long tableId, Integer guests, Long staffId, String customerTail, String customerName, Integer minSpend) {
        return open(tableId, guests, staffId, customerTail, customerName, minSpend, null, true);
    }

    /** 0.7.0 开台：支持带开台备注落库 */
    @Transactional(rollbackFor = Exception.class)
    public Long openOrder(Long tableId, Integer guests, Long staffId, String customerTail, String customerName, Integer minSpend, String remark) {
        return open(tableId, guests, staffId, customerTail, customerName, minSpend, remark, null, true);
    }

    /** 0.7.3 #9 开台：支持透传预订/开台登记手机号 */
    @Transactional(rollbackFor = Exception.class)
    public Long openOrder(Long tableId, Integer guests, Long staffId, String customerTail, String customerName, Integer minSpend,
                          String remark, String reservePhone) {
        return open(tableId, guests, staffId, customerTail, customerName, minSpend, remark, reservePhone, true);
    }

    private Long open(Long tableId, Integer guests, Long staffId, String customerTail, String customerName, Integer minSpend,
                      String remark, boolean openGift) {
        return open(tableId, guests, staffId, customerTail, customerName, minSpend, remark, null, openGift);
    }

    /**
     * 开台真正干活的地方。openGift：要不要过一下"开台例送"（店员正式开台要；客人扫码自己开的不要）。
     * 例送只是挂在这里的一个钩子，规则和落明细都在 BarOpenGiftService；它送不送、送没送成都不碍开台
     */
    private Long open(Long tableId, Integer guests, Long staffId, String customerTail, String customerName, Integer minSpend,
                      String remark, String reservePhone, boolean openGift) {
        // 6.2 预订锁着的桌不能直接开台（到店、没收定金时，预订那边会先把锁放掉再来开）
        BarTableDO table = lockFreeTable(tableId);
        rejectOccupied(table, orderMapper.selectOne(BarOrderDO::getOpenKey, tableId));
        BarOrderDO order = newOrder(table, guests);
        if (staffId != null) {
            if (!staffOptions().containsKey(staffId)) {
                throw exception(ORDER_STAFF_INVALID);
            }
            order.setStaffId(staffId);
        }
        int tableMin = nz(table.getMinSpend());
        int targetMin = minSpend == null ? tableMin : minSpend;
        if (targetMin < 0 || targetMin > 10_000_000) {
            throw exception(MIN_SPEND_INVALID);
        }
        // 0.6.10 防低消逃单：桌台本身设了默认低消时，开台不传自动继承；传更低的数（或 0）等同免低消，必须有退款权限
        if (tableMin > 0 && targetMin < tableMin) {
            permService.requireRefund();
        }
        if (targetMin > 0) {
            order.setMinSpend(targetMin);
        }
        String rp = reservePhone == null || reservePhone.isBlank() ? null : reservePhone.trim();
        if (rp != null) {
            if (!rp.matches("1\\d{10}")) {
                throw exception(SMS_PHONE_INVALID);
            }
            order.setReservePhone(rp);
        }
        String tail = customerTail == null || customerTail.isBlank() ? null : customerTail.trim();
        if (tail == null && rp != null) {
            tail = rp.substring(7);
        }
        if (tail != null) {
            if (!tail.matches("\\d{4}")) {
                throw exception(ORDER_TAIL_INVALID);
            }
            order.setCustomerTail(tail);
        }
        // 称呼没有尾号也记（预订到店的客人只留了称呼）
        String name = customerName == null || customerName.isBlank() ? null : customerName.trim();
        order.setCustomerName(name == null ? null : name.substring(0, Math.min(32, name.length())));
        String rmk = remark == null || remark.isBlank() ? null : remark.trim();
        order.setRemark(rmk == null ? null : rmk.substring(0, Math.min(200, rmk.length())));
        try {
            orderMapper.insert(order);
        } catch (DuplicateKeyException e) {
            // 别人刚在这张桌开了台。重查用加锁读：普通读可能看不到别人刚提交的那一行
            rejectOccupied(table, lockTableOrder(tableId));
            throw exception(TABLE_ALREADY_OPEN, table.getNo());
        }
        BarShiftLock.Held held = shiftLock.hold("开台");
        if (openGift) {
            // 1.0.12-rc2 P1-2：先收集「开台例送 + 开台必点（含套餐子杯）」涉及的全部 skuId，
            // 严格按全局 bar_sku_soldout(sku_id ASC) 一次性预锁齐，消除跨钩子与逐项降级循环的 AB-BA 死锁
            List<PlaceItem> mandItems = tableRuleService.buildMandatoryPlaceItems(table, order.getGuests());
            Set<Long> prelockSkus = new TreeSet<>();
            Long giftSkuId = openGiftService.previewOpenGiftSkuId(table);
            if (giftSkuId != null) {
                prelockSkus.add(giftSkuId);
            }
            if (!mandItems.isEmpty()) {
                prelockSkus.addAll(tableRuleService.collectMandatorySkuIds(mandItems));
            }
            if (!prelockSkus.isEmpty()) {
                soldoutService.prelockSkusAscInTx(prelockSkus);
            }
            openGiftService.onOpen(order, table, held);
            if (!mandItems.isEmpty()) {
                placeMandatoryOnOpen(order, mandItems);
            }
            opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_OPEN,
                    order.getId(), "开台 " + table.getNo() + "（" + order.getGuests() + " 位）");
        }
        return order.getId();
    }

    /**
     * 1.0.12 Part B2（新增#5b）& rc2 P1-2：店员正式开台自动落「开台必点」实计消费单品。
     * - mandItems 已按 skuId ASC 排序且全部 bar_sku_soldout 已在进入前按 sku_id ASC 预锁齐；
     * - 通过 JDBC Savepoint（PROPAGATION_NESTED）仅隔离 ServiceException（单品下架/估清/时段）；
     * - 凡 org.springframework.dao.DataAccessException（死锁/等锁超时/连接或 SQL 异常）一律原样抛出，绝不吞掉污染外层事务。
     */
    private void placeMandatoryOnOpen(BarOrderDO order, List<PlaceItem> mandItems) {
        if (CollUtil.isEmpty(mandItems)) {
            return;
        }
        TransactionTemplate nestedTx = new TransactionTemplate(transactionTemplate.getTransactionManager());
        nestedTx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_NESTED);
        try {
            nestedTx.executeWithoutResult(st ->
                    placeOrderCore(order.getId(), mandItems, "开台必点", null, false, false, false, false, true, false));
        } catch (org.springframework.dao.DataAccessException e) {
            throw e;
        } catch (cn.iocoder.yudao.framework.common.exception.ServiceException ex) {
            // 若整批必点因个别单品并发售罄回滚了 savepoint，且有多个必点品，按 skuId ASC 逐个尝试落单确保其余有效必点仍能落入
            if (mandItems.size() > 1) {
                for (PlaceItem one : mandItems) {
                    try {
                        nestedTx.executeWithoutResult(st ->
                                placeOrderCore(order.getId(), List.of(one), "开台必点", null, false, false, false, false, true, false));
                    } catch (org.springframework.dao.DataAccessException dbEx) {
                        throw dbEx;
                    } catch (cn.iocoder.yudao.framework.common.exception.ServiceException ignoredOne) {
                        // 单个失效必点品不阻断正常开台
                    }
                }
            }
        }
    }

    public record QuickPlaceResult(Long orderId, Long batchId, String tableNo) {}

    /**
     * 1.0.14 仅点单模式（吧台直点）：原子创建不占物理桌的直点单（table_id=0, open_key=NULL）并落一轮先付后出票（prepay=true）批次。
     * 幂等防重靠 bar_order_batch(tenant_id, request_id) 唯一索引原子抢占，撞键后在事务外重查核对明细一致即幂等返回。
     */
    public QuickPlaceResult quickPlace(List<PlaceItem> items, String remark, String requestId) {
        if (CollUtil.isEmpty(items)) {
            throw exception(ORDER_ITEMS_EMPTY);
        }
        String normRid = (requestId == null || requestId.isBlank()) ? null : requestId.trim();
        String normRemark = cn.hutool.core.util.StrUtil.trimToEmpty(remark);
        if (normRid != null) {
            BarOrderBatchDO done = batchMapper.selectOne(BarOrderBatchDO::getRequestId, normRid);
            if (done != null) {
                BarOrderDO doneOrder = orderMapper.selectById(done.getOrderId());
                if (doneOrder != null && doneOrder.isQuickOrder()
                        && Objects.equals(cn.hutool.core.util.StrUtil.trimToEmpty(done.getRemark()), normRemark)
                        && samePlace(done, doneOrder, items, false)) {
                    return new QuickPlaceResult(doneOrder.getId(), done.getId(), doneOrder.getTableNo());
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        try {
            return transactionTemplate.execute(tx -> {
                if (normRid != null) {
                    BarOrderBatchDO done = batchMapper.selectOne(BarOrderBatchDO::getRequestId, normRid);
                    if (done != null) {
                        BarOrderDO doneOrder = orderMapper.selectById(done.getOrderId());
                        if (doneOrder != null && doneOrder.isQuickOrder()
                                && Objects.equals(cn.hutool.core.util.StrUtil.trimToEmpty(done.getRemark()), normRemark)
                                && samePlace(done, doneOrder, items, false)) {
                            return new QuickPlaceResult(doneOrder.getId(), done.getId(), doneOrder.getTableNo());
                        }
                        throw exception(REQUEST_ID_REUSED);
                    }
                }
                Long me = SecurityFrameworkUtils.getLoginUserId();
                BarOrderDO order = new BarOrderDO();
                order.setTableId(BarOrderDO.QUICK_TABLE_ID);
                order.setTableNo("直点");
                order.setGuests(1);
                order.setTotalAmount(0);
                order.setGrouponAmount(0);
                order.setGrouponPaid(0);
                order.setGrouponOff(0);
                order.setDiscountRate(100);
                order.setReduceAmount(0);
                order.setWipeZero(false);
                order.setPaidAmount(0);
                order.setRefundAmount(0);
                order.setMinSpend(0);
                order.setPerfThresholdFen(0);
                order.setPerfThresholdMkt(true);
                order.setPerfThresholdWaiter(true);
                order.setStatus(BarOrderDO.STATUS_OPEN);
                order.setOpenKey(null);
                order.setOpenedBy(me);
                order.setStaffId(me);
                order.setOpenedAt(LocalDateTime.now());
                orderMapper.insert(order);
                String quickNo = "直点#" + String.format("%05d", order.getId() % 100000L);
                orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                        .eq(BarOrderDO::getId, order.getId())
                        .set(BarOrderDO::getTableNo, quickNo));
                order.setTableNo(quickNo);
                Long batchId = placeOrderCore(order.getId(), items, remark, normRid, false, false, true, false, false, false);
                return new QuickPlaceResult(order.getId(), batchId, quickNo);
            });
        } catch (DuplicateKeyException | cn.iocoder.yudao.framework.common.exception.ServiceException ex) {
            boolean isDup = ex instanceof DuplicateKeyException
                    || (ex instanceof cn.iocoder.yudao.framework.common.exception.ServiceException se
                    && REQUEST_ID_REUSED.getCode().equals(se.getCode()));
            if (isDup && normRid != null) {
                BarOrderBatchDO done = batchMapper.selectOne(BarOrderBatchDO::getRequestId, normRid);
                if (done != null) {
                    BarOrderDO doneOrder = orderMapper.selectById(done.getOrderId());
                    if (doneOrder != null && doneOrder.isQuickOrder()
                            && Objects.equals(cn.hutool.core.util.StrUtil.trimToEmpty(done.getRemark()), normRemark)
                            && samePlace(done, doneOrder, items, false)) {
                        return new QuickPlaceResult(doneOrder.getId(), done.getId(), doneOrder.getTableNo());
                    }
                }
                throw exception(REQUEST_ID_REUSED);
            }
            throw ex;
        }
    }

    /** 1.0.14 仅点单模式「返回改单」：单事务原子撤销未收款且无非先付活跃批次的吧台直点单，释放估清与代金券 */
    public void cancelQuickOrder(Long orderId) {
        if (orderId == null) {
            return;
        }
        transactionTemplate.executeWithoutResult(tx -> {
            BarOrderDO order = lockOrder(orderId);
            if (!order.isQuickOrder()) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("仅吧台直点单支持快速返回改单");
            }
            if (Integer.valueOf(BarOrderDO.STATUS_CANCELED).equals(order.getStatus())) {
                return;
            }
            if (!Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(order.getStatus())) {
                throw exception(ORDER_NOT_OPEN);
            }
            if (paidNet(order) > 0 || paymentMapper.selectCount(new LambdaQueryWrapperX<BarPaymentDO>()
                    .eq(BarPaymentDO::getOrderId, orderId)
                    .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING)) > 0) {
                throw exception(PREPAY_CANCEL_HAS_PAY);
            }
            if (!voidApprovalService.pendingOfOrder(orderId).isEmpty()) {
                throw exception(VOID_APPROVAL_BLOCKS_PAY);
            }
            List<BarOrderBatchDO> allBatches = batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                    .eq(BarOrderBatchDO::getOrderId, orderId)
                    .orderByAsc(BarOrderBatchDO::getId));
            Set<Long> prepayBatchIds = new HashSet<>();
            for (BarOrderBatchDO b : allBatches) {
                if (Boolean.TRUE.equals(b.getPrepayCanceled())) {
                    continue;
                }
                if (Boolean.TRUE.equals(b.getPrepayPending())) {
                    prepayBatchIds.add(b.getId());
                } else if (nz(b.getItemCount()) > 0) {
                    throw exception(ORDER_HAS_ITEMS);
                }
            }
            List<BarOrderItemDO> allItems = itemMapper.selectList(BarOrderItemDO::getOrderId, orderId);
            List<BarOrderItemDO> prepayItems = new ArrayList<>();
            for (BarOrderItemDO it : allItems) {
                int liveQty = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()));
                if (liveQty <= 0) {
                    continue;
                }
                if (!prepayBatchIds.contains(it.getBatchId())) {
                    throw exception(ORDER_HAS_ITEMS);
                }
                if (Boolean.TRUE.equals(it.getPaidMark())) {
                    throw exception(PREPAY_CANCEL_HAS_PAY);
                }
                if (BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_SET
                        && couponQuery.recordedOf(orderId, it.getId()) > 0) {
                    throw exception(PREPAY_CANCEL_HAS_PAY);
                }
                prepayItems.add(it);
            }
            // 1.0.14-rc2 L3 P1-2：严格遵循全局锁序 bar_order -> bar_shift -> bar_member_coupon -> bar_sku_soldout(sku_id ASC)
            // 先持班锁并释放全部已核代金券且置零 voucherDiscountAmount，使后续 afterTotalChanged 零锁短路，彻底消除 AB-BA 死锁环
            shiftLock.holdIfOpen();
            memberCouponService.releaseVouchersOfOrder(orderId);
            order.setVoucherDiscountAmount(0);
            if (!prepayItems.isEmpty()) {
                List<BarSoldoutService.RestoreTarget> restoreTargets = prepayItems.stream()
                        .filter(it -> nz(it.getSoldoutDeductedQty()) > nz(it.getSoldoutRestoredQty()))
                        .map(it -> new BarSoldoutService.RestoreTarget(it, nz(it.getSoldoutDeductedQty()) - nz(it.getSoldoutRestoredQty())))
                        .toList();
                if (!restoreTargets.isEmpty()) {
                    soldoutService.restoreItemsInTx(restoreTargets, BarSoldoutLogDO.ACTION_RESTORE_PREPAY, "cancel-quick");
                }
                for (BarOrderItemDO it : prepayItems) {
                    BarOrderItemDO iUpd = new BarOrderItemDO();
                    iUpd.setId(it.getId());
                    iUpd.setVoidQuantity(nz(it.getQuantity()));
                    iUpd.setVoidMadeQuantity(0);
                    iUpd.setGiftQuantity(0);
                    iUpd.setAmount(0);
                    iUpd.setHeld(false);
                    itemMapper.updateById(iUpd);
                }
            }
            for (Long bid : prepayBatchIds) {
                batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                        .eq(BarOrderBatchDO::getId, bid)
                        .set(BarOrderBatchDO::getPrepayPending, false)
                        .set(BarOrderBatchDO::getPrepayCanceled, true)
                        .set(BarOrderBatchDO::getPrepayExpireAt, null)
                        .set(BarOrderBatchDO::getItemCount, 0)
                        .set(BarOrderBatchDO::getAmount, 0)
                        .set(BarOrderBatchDO::getMade, false));
            }
            if (!prepayBatchIds.isEmpty()) {
                BarOrderDO oUpd = new BarOrderDO();
                oUpd.setId(orderId);
                oUpd.setTotalAmount(0);
                oUpd.setGrouponAmount(0);
                orderMapper.updateById(oUpd);
                order.setTotalAmount(0);
                order.setGrouponAmount(0);
                totalNotifier.changed(order);
                payService.afterTotalChanged(order, false, true);
            }
            List<BarLiveEventDO> openCash = liveEventMapper.selectList(new LambdaQueryWrapperX<BarLiveEventDO>()
                    .eq(BarLiveEventDO::getKind, BarCashCallService.KIND_CASH)
                    .eq(BarLiveEventDO::getOrderId, orderId)
                    .eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN)
                    .last("FOR UPDATE"));
            LocalDateTime now = LocalDateTime.now();
            for (BarLiveEventDO ev : openCash) {
                liveEventMapper.update(null, new LambdaUpdateWrapper<BarLiveEventDO>()
                        .eq(BarLiveEventDO::getId, ev.getId())
                        .eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN)
                        .set(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_DONE)
                        .set(BarLiveEventDO::getHandledBy, SecurityFrameworkUtils.getLoginUserId())
                        .set(BarLiveEventDO::getHandledAt, now));
            }
            long remainLive = itemMapper.selectList(BarOrderItemDO::getOrderId, orderId).stream()
                    .filter(it -> nz(it.getQuantity()) > nz(it.getVoidQuantity()))
                    .count();
            if (remainLive > 0) {
                throw exception(ORDER_HAS_ITEMS);
            }
            closeOrder(orderId, BarOrderDO.STATUS_CANCELED, null, null);
        });
    }

    /** 6.2 开一张不占桌的单（只有爽约没收定金用） */
    Long openOffTable(Long tableId, Integer guests, Long staffId, String customerName, Integer minSpend) {
        BarTableDO table = tableId == null ? null : tableMapper.selectById(tableId);
        if (table == null) {
            throw exception(TABLE_NOT_EXISTS);
        }
        BarOrderDO order = newOrder(table, guests);
        order.setOpenKey(null);
        if (staffId != null && staffOptions().containsKey(staffId)) {
            order.setStaffId(staffId);
        }
        order.setMinSpend(minSpend);
        order.setPerfThresholdFen(0);
        order.setPerfThresholdMkt(true);
        order.setPerfThresholdWaiter(true);
        String name = customerName == null || customerName.isBlank() ? null : customerName.trim();
        order.setCustomerName(name == null ? null : name.substring(0, Math.min(32, name.length())));
        orderMapper.insert(order);
        shiftLock.hold("没收定金");
        return order.getId();
    }

    // ========== 6.2 桌上的事：负责员工、熟客、待买单、挂起叫起、催单 ==========

    /** 这家店里能当负责员工的人：员工表里的人，加上现在登录的这个人（店主不一定在员工表里）。1.1.0 Batch 2：自动排除所属部门已关闭提成开关（commissionEnabled=false）的员工 */
    public Map<Long, String> staffOptions() {
        Set<Long> disabled = deptService.commissionDisabledUserIds();
        Map<Long, String> out = new LinkedHashMap<>();
        Long me = SecurityFrameworkUtils.getLoginUserId();
        if (me != null && !disabled.contains(me)) {
            out.put(me, staffNameService.getNickname(me));
        }
        staffMapper.selectList().forEach(st -> {
            if (st.getUserId() != null && !disabled.contains(st.getUserId())) {
                out.putIfAbsent(st.getUserId(), staffNameService.getNickname(st.getUserId()));
            }
        });
        return out;
    }

    /** 1.1.2 Helium R2 P1-2：点促销品可选促销员名单（本店所有在职启用账号，与下单校验口径 100% 一致，不受部门提成开关过滤） */
    public Map<Long, String> promoterOptions() {
        Map<Long, String> out = new LinkedHashMap<>();
        staffService.getUserList().forEach(u -> {
            if (u != null && u.getId() != null
                    && cn.iocoder.yudao.framework.common.enums.CommonStatusEnum.ENABLE.getStatus().equals(u.getStatus())) {
                out.put(u.getId(), staffNameService.getNickname(u.getId()));
            }
        });
        return out;
    }

    /**
     * 6.2 客人扫码在空台上自己开的桌：1 位客人、没有负责员工，标成"客人自己开的"。返回单号。
     * 不过"开台例送"（0.6.7：店员正式开台才送，认领时也不补，见 BarOpenGiftService）
     */
    @Transactional(rollbackFor = Exception.class)
    public Long openSelf(Long tableId) {
        Long id = open(tableId, 1, null, null, null, null, null, false);
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>().eq(BarOrderDO::getId, id).set(BarOrderDO::getSelfOpened, true));
        return id;
    }

    /** 6.2 几张单各是什么来路：1 预订到店开的 2 爽约没收定金记成的（今日订单列表用）。普通的不在里面 */
    public Map<Long, Integer> reserveKinds(Collection<Long> orderIds) {
        Map<Long, Integer> out = new HashMap<>();
        if (orderIds == null || orderIds.isEmpty()) {
            return out;
        }
        orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>().in(BarOrderDO::getId, orderIds).gt(BarOrderDO::getReserveKind, 0))
                .forEach(o -> out.put(o.getId(), o.getReserveKind()));
        return out;
    }

    /** 这个尾号以前结清过几张单（"第 N 次来"是它加一）。几张桌一起问 */
    public Map<String, Integer> visitCounts(Collection<String> tails) {
        Map<String, Integer> out = new HashMap<>();
        if (tails == null || tails.isEmpty()) {
            return out;
        }
        orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                        .in(BarOrderDO::getCustomerTail, tails).eq(BarOrderDO::getStatus, BarOrderDO.STATUS_PAID)
                        .isNull(BarOrderDO::getOpenKey).select(BarOrderDO::getId, BarOrderDO::getCustomerTail))
                .forEach(o -> out.merge(o.getCustomerTail(), 1, Integer::sum));
        return out;
    }

    /** 认领本桌（1.4.0 #6b K2 + Helium P1-2）：收紧为仅客人扫码自助开台（selfOpened == true）允许认领，防止普通自来客单被误抢归；修改营销统一走 updateOpenInfo */
    public void claim(Long id) {
        transactionTemplate.executeWithoutResult(tx -> {
            BarOrderDO order = lockOpenOrder(id);
            Long me = SecurityFrameworkUtils.getLoginUserId();
            if (!Boolean.TRUE.equals(order.getSelfOpened())) {
                throw exception(ORDER_ALREADY_CLAIMED);
            }
            if (order.getStaffId() != null && !order.getStaffId().equals(me)) {
                BarPermService.Perms perms = permService.current();
                if (!perms.isOwner() && !perms.isCanAdmin()) {
                    throw exception(ORDER_ALREADY_CLAIMED);
                }
            }
            BarOrderDO upd = new BarOrderDO();
            upd.setId(order.getId());
            upd.setStaffId(me);
            upd.setSelfOpened(false);
            orderMapper.updateById(upd);
            // 客人扫码点的、还没人名下的酒，归认领的人（"认领即绑定业绩归属"，排除邻桌赠酒与开台例送）
            itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getOrderId, order.getId())
                    .isNull(BarOrderItemDO::getOrderedBy)
                    .isNull(BarOrderItemDO::getCrossFrom)
                    .and(w -> w.isNull(BarOrderItemDO::getOpenGift).or().eq(BarOrderItemDO::getOpenGift, false))
                    .set(BarOrderItemDO::getOrderedBy, me));
        });
    }

    /** 0.7.0 / 0.7.4 编辑已开台信息（客人名、尾号、人数、营销归属、低消、备注）：严格保留 0.6.10 防逃单与防抢客权限红线 */
    public void updateOpenInfo(Long orderId, Long staffId, boolean staffSet, String customerName, String customerTail,
                               Integer minSpend, String remark) {
        updateOpenInfo(orderId, staffId, staffSet, customerName, customerTail, minSpend, remark, null);
    }

    public void updateOpenInfo(Long orderId, Long staffId, boolean staffSet, String customerName, String customerTail,
                               Integer minSpend, String remark, Integer guests) {
        updateOpenInfo(orderId, staffId, staffSet, customerName, customerTail, minSpend, remark, guests, null);
    }

    /**
     * 0.9.5 #8 多一个 reservePhone：不带（null）是不改；空串是清掉；11 位手机号是改成它，
     * 这一次又没带尾号（customerTail 为 null）时，尾号跟着改成手机号后 4 位
     */
    public void updateOpenInfo(Long orderId, Long staffId, boolean staffSet, String customerName, String customerTail,
                               Integer minSpend, String remark, Integer guests, String reservePhone) {
        transactionTemplate.executeWithoutResult(tx -> {
            BarOrderDO order = lockOrder(orderId);
            boolean onTablePaid = Integer.valueOf(BarOrderDO.STATUS_PAID).equals(order.getStatus()) && order.getOpenKey() != null;
            if (!Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(order.getStatus()) && !onTablePaid) {
                throw exception(ORDER_NOT_OPEN);
            }
            Long me = SecurityFrameworkUtils.getLoginUserId();
            LambdaUpdateWrapper<BarOrderDO> upd = new LambdaUpdateWrapper<BarOrderDO>().eq(BarOrderDO::getId, order.getId());
            boolean dirty = false;

            if (guests != null) {
                int g = Math.max(1, Math.min(99, guests));
                if (!Integer.valueOf(g).equals(order.getGuests())) {
                    upd.set(BarOrderDO::getGuests, g);
                    dirty = true;
                }
            }

            if (staffSet) {
                boolean changed = (staffId == null && order.getStaffId() != null)
                        || (staffId != null && !staffId.equals(order.getStaffId()));
                if (changed) {
                    // 1.5.0 #8（P0-3 编辑白名单硬锁）：已结留桌单严禁修改营销/低消，防篡改已冻结结清快照
                    if (onTablePaid) {
                        throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                                .invalidParamException("已结账单不可修改营销/低消，请先复台");
                    }
                    // 1.4.0 K2（Helium P1-3）：防绕过 claim() 收紧防线——修改同事桌或普通无营销自来客桌（!selfOpened）均需店主/后台管理权
                    if ((order.getStaffId() != null && !order.getStaffId().equals(me))
                            || (order.getStaffId() == null && !Boolean.TRUE.equals(order.getSelfOpened()))) {
                        BarPermService.Perms perms = permService.current();
                        if (!perms.isOwner() && !perms.isCanAdmin()) {
                            throw exception(ORDER_ALREADY_CLAIMED);
                        }
                    }
                    if (staffId != null && !staffOptions().containsKey(staffId)) {
                        throw exception(ORDER_STAFF_INVALID);
                    }
                    upd.set(BarOrderDO::getStaffId, staffId).set(BarOrderDO::getSelfOpened, false);
                    dirty = true;
                    // 1.4.0 #5（K2 + Helium P1-2）：改营销时在订单锁内同步刷新本单 bar_order_item.ordered_by = staffId
                    // 严格排除邻桌赠酒（crossFrom != null）与开台例送（openGift == true），且绝不碰 batch.orderedBy（保护点单业绩）
                    itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                            .eq(BarOrderItemDO::getOrderId, order.getId())
                            .isNull(BarOrderItemDO::getCrossFrom)
                            .and(w -> w.isNull(BarOrderItemDO::getOpenGift).or().eq(BarOrderItemDO::getOpenGift, false))
                            .set(BarOrderItemDO::getOrderedBy, staffId));
                }
            }

            // P1-11：仅当低消相对当前订单确实变化时才校验退款权限并更新，避免改备注/人数被已调低的低消卡住
            if (minSpend != null && !minSpend.equals(nz(order.getMinSpend()))) {
                if (onTablePaid) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                            .invalidParamException("已结账单不可修改营销/低消，请先复台");
                }
                if (minSpend < 0 || minSpend > 10_000_000) {
                    throw exception(MIN_SPEND_INVALID);
                }
                BarTableDO table = order.getTableId() == null ? null : tableMapper.selectById(order.getTableId());
                int baseline = Math.max(nz(order.getMinSpend()), table == null ? 0 : nz(table.getMinSpend()));
                if (baseline > 0 && minSpend < baseline) {
                    permService.requireRefund();
                }
                upd.set(BarOrderDO::getMinSpend, minSpend);
                dirty = true;
            }

            if (customerName != null) {
                String name = customerName.trim();
                upd.set(BarOrderDO::getCustomerName, name.isEmpty() ? null : name.substring(0, Math.min(32, name.length())));
                dirty = true;
            }

            if (customerTail != null) {
                String tail = customerTail.trim();
                if (!tail.isEmpty() && !tail.matches("\\d{4}")) {
                    throw exception(ORDER_TAIL_INVALID);
                }
                upd.set(BarOrderDO::getCustomerTail, tail.isEmpty() ? null : tail);
                dirty = true;
            }

            if (reservePhone != null) {
                String rp = reservePhone.trim();
                if (!rp.isEmpty() && !rp.matches("1\\d{10}")) {
                    throw exception(SMS_PHONE_INVALID);
                }
                upd.set(BarOrderDO::getReservePhone, rp.isEmpty() ? null : rp);
                if (!rp.isEmpty() && customerTail == null) {
                    upd.set(BarOrderDO::getCustomerTail, rp.substring(7));
                }
                dirty = true;
            }

            if (remark != null) {
                String rmk = remark.trim();
                upd.set(BarOrderDO::getRemark, rmk.isEmpty() ? null : rmk.substring(0, Math.min(200, rmk.length())));
                dirty = true;
            }

            if (dirty) {
                orderMapper.update(null, upd);
            }
        });
    }

    /**
     * 1.5.0 #7（K4 + P1-8）+ L3+ P1-2：修改单轮消费/赠送批次下单人（bar_order_batch.ordered_by）。
     * 注意：BarWaiterPerfService 按 batch.ordered_by 计提点单业绩与单品固定提成，修改本字段会直接改变点单业绩与单品固定提成归属（不影响整桌营销归属 bar_order.staff_id 与 bar_order_item.ordered_by）。
     * - 严格白名单：仅允许未清台（open_key != null）的 STATUS_OPEN 或 STATUS_PAID 且所属营业日未日结订单；
     * - 权限收紧（P1-2）：
     *   · 仅 owner 或 canAdmin 可改他人名下批次，或改 STATUS_PAID 已结单的批次；
     *   · 普通员工（无 owner / canAdmin）仅可改本人、STATUS_OPEN、未日结的批次；平台只读禁止；
     * - 硬拒：已清台、已日结、已撤台/已并台、prepayCanceled==true、selfOrder==true（客人扫码自助下单）批次；
     * - 审计留痕：目标下单人须为本店在职启用账号（含店主），op_log 写入受影响的点单业绩金额（整数分转元）。
     */
    public void updateBatchOrderedBy(Long batchId, Long orderedBy) {
        if (batchId == null) {
            throw exception(ORDER_NOT_EXISTS);
        }
        if (orderedBy == null) {
            throw exception(ORDER_STAFF_INVALID);
        }
        BarOrderBatchDO seen = batchMapper.selectById(batchId);
        if (seen == null || seen.getOrderId() == null) {
            throw exception(ORDER_NOT_EXISTS);
        }
        transactionTemplate.executeWithoutResult(tx -> {
            BarOrderDO order = lockOrder(seen.getOrderId());
            BarOrderBatchDO batch = batchMapper.selectOne(new LambdaQueryWrapperX<BarOrderBatchDO>()
                    .eq(BarOrderBatchDO::getId, batchId).last("FOR UPDATE"));
            if (batch == null || !order.getId().equals(batch.getOrderId())) {
                throw exception(ORDER_TABLE_CHANGED, order.getTableNo() == null ? "" : order.getTableNo());
            }
            if (Boolean.TRUE.equals(batch.getPrepayCanceled())) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                        .invalidParamException("已取消的未结批次不可修改下单人");
            }
            // 说明（Helium P2-4）：先付待付（prepayPending）批次为在座有效挂起订单，允许按相同权限纠偏点单人
            if (Boolean.TRUE.equals(batch.getSelfOrder())) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                        .invalidParamException("客人扫码自助下单批次不可修改下单人");
            }
            boolean openOnTable = Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(order.getStatus()) && order.getOpenKey() != null;
            boolean paidOnTable = Integer.valueOf(BarOrderDO.STATUS_PAID).equals(order.getStatus()) && order.getOpenKey() != null;
            if (!openOnTable && !paidOnTable) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                        .invalidParamException("已清台或已结束订单不可修改下单人");
            }
            Long me = SecurityFrameworkUtils.getLoginUserId();
            BarPermService.Perms perms = permService.current();
            if (perms == null || perms.isReadOnly()) {
                throw exception(PERM_DENIED, "修改批次下单人");
            }
            boolean isAdmin = perms.isOwner() || perms.isCanAdmin();
            // P1-E：查出本轮全部明细，同步识别默认留桌（STATUS_OPEN）下已结清/按品已付/已核团购券的批次，禁止非管理员越权改下单人
            List<BarOrderItemDO> batchItems = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getBatchId, batch.getId()));
            boolean batchHasPaidItem = false;
            for (BarOrderItemDO it : batchItems) {
                if (it == null) {
                    continue;
                }
                if (Boolean.TRUE.equals(it.getPaidMark())) {
                    batchHasPaidItem = true;
                    break;
                }
                if (BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_SET
                        && couponQuery != null && couponQuery.recordedOf(order.getId(), it.getId()) > 0) {
                    batchHasPaidItem = true;
                    break;
                }
            }
            boolean batchPaidOrSettled = paidOnTable
                    || Boolean.TRUE.equals(batch.getSettledMark())
                    || batchHasPaidItem;
            if (batchPaidOrSettled && !isAdmin) {
                throw exception(PERM_DENIED, "修改已结/已付批次的下单人");
            }
            if (!Objects.equals(batch.getOrderedBy(), me) && !isAdmin) {
                throw exception(PERM_DENIED, "修改他人名下批次的下单人");
            }
            Set<LocalDate> checkDates = new HashSet<>();
            if (batch.getBizDate() != null) {
                checkDates.add(batch.getBizDate());
            } else if (batch.getOrderedAt() != null) {
                // Carbon P2-3：无班状态审批生成的先付换品批次 batch.bizDate 可能为 null，按 orderedAt 营业日兜底防绕过日结锁
                checkDates.add(BarBizDayService.naturalDate(batch.getOrderedAt()));
            } else if (order.getOpenedAt() != null) {
                checkDates.add(BarBizDayService.naturalDate(order.getOpenedAt()));
            }
            if (paidOnTable) {
                BarOrderSettleDO latestSettle = settleMapper.selectOne(new LambdaQueryWrapperX<BarOrderSettleDO>()
                        .eq(BarOrderSettleDO::getOrderId, order.getId())
                        .eq(BarOrderSettleDO::getType, BarOrderSettleDO.TYPE_SETTLE)
                        .orderByDesc(BarOrderSettleDO::getId)
                        .last("LIMIT 1"));
                if (latestSettle != null && latestSettle.getBizDate() != null) {
                    checkDates.add(latestSettle.getBizDate());
                } else if (order.getClosedAt() != null) {
                    checkDates.add(BarBizDayService.naturalDate(order.getClosedAt()));
                }
            }
            // P2-B：bar_daily_close 采用当前读 FOR SHARE（bar_order -> bar_daily_close 严守锁序），消除与并发日结的 RR 写偏斜窗口
            if (!checkDates.isEmpty() && dailyCloseMapper.selectOne(new LambdaQueryWrapperX<BarDailyCloseDO>()
                    .select(BarDailyCloseDO::getId)
                    .in(BarDailyCloseDO::getBizDate, checkDates)
                    .last("LIMIT 1 FOR SHARE")) != null) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                        .invalidParamException("该单所属营业日已日结，不可修改下单人");
            }
            cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO targetUser = staffService.getTenantUser(orderedBy);
            if (targetUser == null || !cn.iocoder.yudao.framework.common.enums.CommonStatusEnum.ENABLE.getStatus().equals(targetUser.getStatus())) {
                throw exception(ORDER_STAFF_INVALID);
            }
            if (Objects.equals(batch.getOrderedBy(), orderedBy)) {
                return;
            }
            // P1-2 & P2-B：纯整数分汇总本轮受影响的点单业绩金额（严格对齐 BarWaiterPerfService 口径：跳过 prepayPending、KIND_IN_SET 与 countOrderPerf=false，KIND_SET 不扣 promoOff/memberPriceOff，严禁 double）
            long affectedPerfFen = 0L;
            if (!Boolean.TRUE.equals(batch.getPrepayPending())) {
                for (BarOrderItemDO it : batchItems) {
                    if (it == null) {
                        continue;
                    }
                    int kind = BarOrderItemDO.kindOf(it.getKind());
                    if (kind == BarOrderItemDO.KIND_IN_SET || Boolean.FALSE.equals(it.getCountOrderPerf())) {
                        continue;
                    }
                    int soldQty = Math.max(0, nz(it.getQuantity()) - nz(it.getVoidQuantity()) - nz(it.getGiftQuantity()));
                    if (soldQty <= 0) {
                        continue;
                    }
                    long rawAmt = nz(it.getUnitPrice()) > 0
                            ? Math.multiplyExact((long) nz(it.getUnitPrice()), soldQty)
                            : Math.max(0L, nz(it.getAmount()));
                    if (kind == BarOrderItemDO.KIND_SET) {
                        affectedPerfFen += rawAmt;
                    } else {
                        long itemPromo = Math.max(0L, Math.min(nz(it.getPromoOff()), rawAmt));
                        long itemMember = Math.max(0L, Math.min(nz(it.getMemberPriceOff()), Math.max(0L, rawAmt - itemPromo)));
                        affectedPerfFen += Math.max(0L, rawAmt - itemPromo - itemMember);
                    }
                }
            }
            String oldName = batch.getOrderedBy() == null ? "未指定" : staffNameService.getNickname(batch.getOrderedBy());
            String newName = staffNameService.getNickname(orderedBy);
            batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                    .eq(BarOrderBatchDO::getId, batch.getId())
                    .eq(BarOrderBatchDO::getOrderId, order.getId())
                    .set(BarOrderBatchDO::getOrderedBy, orderedBy));
            opLogService.record(BarStaffOpLogDO.ACT_OPEN, batch.getId(),
                    "改单号#" + String.format("%05d", order.getId() % 100000)
                            + "（" + (order.getTableNo() == null ? "" : order.getTableNo())
                            + " 第" + nz(batch.getBatchNo()) + "轮，影响点单业绩¥" + formatFenYuan(affectedPerfFen)
                            + "）下单人：" + oldName + " → " + newName);
        });
    }

    /**
     * 1.6.0 #17（L3 金融与权限红线）：修改已结订单的营销归属与下单人（支持历史营业日与已日结订单，不动现金实收与库存，仅原子重算业绩归属并审计留痕）。
     * - 权限：仅店主或后台管理员（owner || canAdmin），严禁平台只读访问；软冻结门店拦截；
     * - 营销归属（updateStaff=true）：原子更新 bar_order.staff_id、本单非邻桌赠/非开台例送 bar_order_item.ordered_by、
     *   以及全部未冲红有效结清记录 bar_order_settle.items[].orderedBy，立即联动 BarStatsService / BarPerfService / BarTeamRankService / BarReportService；
     * - 下单人（updateOrderedBy=true）：原子更新非扫码自助/非已取消的 bar_order_batch.ordered_by（支持指定单批或整单全部有效批次），
     *   同步刷新 bar_order.opened_by 与有效 bar_order_settle.opened_by，立即联动 BarWaiterPerfService 点单业绩与单品提成，绝不污染营销归属；
     * - 硬拦：未结清/已撤台/已并台/没收定金单/已整单全退冲回订单；跨租户或已停用目标员工。
     */
    public void updateOrderAttribution(Long orderId, boolean updateStaff, Long staffId,
                                       boolean updateOrderedBy, Long orderedBy, Long batchId) {
        attributionService.updateOrderAttribution(orderId, updateStaff, staffId, updateOrderedBy, orderedBy, batchId);
    }

    private static String formatFenYuan(long fen) {
        long abs = Math.abs(fen);
        long y = abs / 100L;
        long f = abs % 100L;
        String sign = fen < 0 ? "-" : "";
        return f == 0 ? (sign + y) : String.format("%s%d.%02d", sign, y, f);
    }

    // ---------- 搭台 ----------
    // 同一张桌上几拨客人各记各的单：子单就是同一张桌上的另一张单（sub_no 第几张，主单是 0），各点各的、各结各的。
    // 主单的 open_key 是桌台编号（"一张桌只挂一张单"的唯一索引照旧管着它），子单的 open_key = 桌台编号 + sub_no × SUB_KEY_BASE。
    // 结清其中一张、别的还没结：结清的那张自己离桌；它要是主单，主单的位置让给还没结的里最早的一张（BarPayService.close 里做）。
    // 有子单的时候，主单和子单都不能转台、并到别的桌、撤主单（先合并或结清子单）；空的子单可以撤（就是"撤除空子单"）。

    public static final long SUB_KEY_BASE = 1_000_000_000_000L;
    private static final int SUB_MAX = 6;

    /** 这张桌上还占着桌的别的单 */
    public List<BarOrderDO> siblings(BarOrderDO order) {
        return orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getTableId, order.getTableId()).isNotNull(BarOrderDO::getOpenKey)
                .ne(BarOrderDO::getId, order.getId()).orderByAsc(BarOrderDO::getId));
    }

    /** P0-2/P0-8：加锁查询同桌仍在座（openKey != null）的其他单，按 STATUS_OPEN 优先、id 升序排列，防止已结未清台子单失管致同桌重复开台 */
    private List<BarOrderDO> lockOnTableSiblings(Long tableId, Long excludeOrderId) {
        return orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getTableId, tableId)
                .in(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN, BarOrderDO.STATUS_PAID)
                .isNotNull(BarOrderDO::getOpenKey)
                .ne(BarOrderDO::getId, excludeOrderId)
                .orderByAsc(BarOrderDO::getStatus)
                .orderByAsc(BarOrderDO::getId)
                .last("FOR UPDATE"));
    }

    /** 新增搭台子单（向后兼容 6.2 签名） */
    public Long openSub(Long orderId) {
        return openSub(orderId, null, false, null, null, null, null, null, null);
    }

    /** 0.8.0 #12 新增拼台子单（等同开台：支持重新确认营销、人数、客人称呼、手机号、低消、备注） */
    public Long openSub(Long orderId, Integer guests, boolean updateStaff, Long staffId,
                        String customerName, String customerTail, String reservePhone, Integer minSpend, String remark) {
        if (updateStaff && staffId != null && !staffOptions().containsKey(staffId)) {
            throw exception(ORDER_STAFF_INVALID);
        }
        String tail = customerTail == null ? null : customerTail.trim();
        if (tail != null && tail.isEmpty()) {
            tail = null;
        }
        if (tail != null && !tail.matches("\\d{4}")) {
            throw exception(ORDER_TAIL_INVALID);
        }
        String rPhone = reservePhone == null ? null : reservePhone.trim();
        if (rPhone != null && rPhone.isEmpty()) {
            rPhone = null;
        }
        if (rPhone != null && !rPhone.matches("1\\d{10}")) {
            throw exception(SMS_PHONE_INVALID);
        }
        final String finalTail = tail != null ? tail : (rPhone != null ? rPhone.substring(7) : null);
        final String finalPhone = rPhone;
        final String finalName = customerName == null || customerName.isBlank() ? null
                : customerName.trim().substring(0, Math.min(32, customerName.trim().length()));
        final String finalRemark = remark == null || remark.isBlank() ? null
                : remark.trim().substring(0, Math.min(200, remark.trim().length()));
        if (minSpend != null && (minSpend < 0 || minSpend > 10_000_000)) {
            throw exception(MIN_SPEND_INVALID);
        }
        return transactionTemplate.execute(tx -> {
            // 0.9.11 #12：开台状态（含已结清但未清台在座状态）均可拼台，不再卡死在 STATUS_OPEN
            BarOrderDO main = lockOrder(orderId);
            if (main.getStatus() != BarOrderDO.STATUS_OPEN && main.getStatus() != BarOrderDO.STATUS_PAID) {
                throw exception(ORDER_NOT_OPEN);
            }
            if (main.getOpenKey() == null) {
                throw exception(ORDER_TABLE_CHANGED, main.getTableNo());
            }
            if (BarSettleService.inReopen(main)) {
                throw exception(ORDER_IN_REOPEN, "搭台");
            }
            BarTableDO table = requireUsableTable(main.getTableId());
            List<BarOrderDO> others = siblings(main);
            if (others.size() >= SUB_MAX) {
                throw exception(SUB_TOO_MANY);
            }
            int n = Math.max(nz(main.getSubNo()), others.stream().mapToInt(o -> nz(o.getSubNo())).max().orElse(0)) + 1;
            int g = guests == null || guests < 1 ? 2 : Math.min(99, guests);
            BarOrderDO sub = newOrder(table, g);
            sub.setSubNo(n);
            sub.setOpenKey(table.getId() + n * SUB_KEY_BASE);
            // 1.5.0 #13（K7）：搭台子单（subNo > 0）门槛固定置 0（既不并入主单凑门槛，自身亦不受主桌门槛约束）
            sub.setPerfThresholdFen(0);
            sub.setPerfThresholdMkt(true);
            sub.setPerfThresholdWaiter(true);
            sub.setStaffId(updateStaff ? staffId : main.getStaffId());
            sub.setCustomerName(finalName);
            sub.setCustomerTail(finalTail);
            sub.setReservePhone(finalPhone);
            if (minSpend != null && minSpend > 0) {
                sub.setMinSpend(minSpend);
            }
            sub.setRemark(finalRemark);
            // 同一拨：主单第一次搭台时把自己的编号记成 sit_id，子单跟着记（低消按整桌算，见 BarMinSpendService）
            Long sit = main.getSitId() != null ? main.getSitId() : main.getId();
            if (main.getSitId() == null) {
                orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>().eq(BarOrderDO::getId, main.getId()).set(BarOrderDO::getSitId, sit));
            }
            sub.setSitId(sit);
            orderMapper.insert(sub);
            shiftLock.hold("搭台");
            return sub.getId();
        });
    }

    /** 合并搭台子单：这张桌上别的进行中的单都并进主单（占着主单位置的那一张）。每一张照并台的规矩（打过折、收过钱的并不了） */
    public void mergeSubs(Long orderId) {
        BarOrderDO seen = orderId == null ? null : orderMapper.selectById(orderId);
        if (seen == null || seen.getOpenKey() == null) {
            throw exception(ORDER_NOT_OPEN);
        }
        List<BarOrderDO> all = new ArrayList<>(siblings(seen));
        all.add(seen);
        // Opus 5.5 P2-#4：主单已结清留桌（STATUS_PAID）时，合并拼台只从进行中（STATUS_OPEN）子单里选并入目标
        List<BarOrderDO> openList = all.stream().filter(o -> o.getStatus() == BarOrderDO.STATUS_OPEN).toList();
        if (openList.size() < 2) {
            return;
        }
        BarOrderDO main = openList.stream().filter(o -> o.getTableId().equals(o.getOpenKey())).findFirst()
                .orElse(openList.stream().min(Comparator.comparing(BarOrderDO::getId)).get());
        transactionTemplate.executeWithoutResult(tx -> {
            for (BarOrderDO o : openList) {
                if (!o.getId().equals(main.getId())) {
                    mergeOrder(o.getId(), main.getId(), true);
                }
            }
        });
    }

    // ---------- 联台 ----------
    // 两张在座的桌互相指着（linked_order_id），各记各的单。算不算数在读的时候看（linkedPartner）：两张单都占着桌、互相指着才算。
    // 所以一边清了台、并走了、撤了台，另一边的指针自动不算数，不会留下孤儿联台；这里几个写的地方顺手把指针清掉只是为了干净。

    /** 联台：两张进行中、在座的单互相指上。各自原来联着别的桌的，先解掉（1.0.8 必改 13：预收全部关联订单按 ID 升序加锁并复核重试，彻底消 AB-BA 死锁） */
    public void linkOrders(Long aId, Long bId) {
        if (aId == null || bId == null || aId.equals(bId)) {
            throw exception(LINK_SELF);
        }
        for (int attempt = 0; attempt < 3; attempt++) {
            TreeSet<Long> ids = new TreeSet<>();
            ids.add(aId);
            ids.add(bId);
            for (BarOrderDO pre : orderMapper.selectBatchIds(List.of(aId, bId))) {
                if (pre.getLinkedOrderId() != null) {
                    ids.add(pre.getLinkedOrderId());
                }
            }
            final Set<Long> snapIds = new HashSet<>(ids);
            Boolean done = transactionTemplate.execute(tx -> {
                List<BarOrderDO> locked = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                        .in(BarOrderDO::getId, ids).orderByAsc(BarOrderDO::getId).last("FOR UPDATE"));
                Map<Long, BarOrderDO> byId = locked.stream().collect(Collectors.toMap(BarOrderDO::getId, o -> o, (x, y) -> x));
                BarOrderDO a = byId.get(aId);
                BarOrderDO b = byId.get(bId);
                if (a == null || b == null) {
                    throw exception(ORDER_NOT_EXISTS);
                }
                if (a.getStatus() != BarOrderDO.STATUS_OPEN || b.getStatus() != BarOrderDO.STATUS_OPEN) {
                    throw exception(ORDER_NOT_OPEN);
                }
                if (a.getOpenKey() == null || b.getOpenKey() == null) {
                    throw exception(LINK_NOT_ON_TABLE);
                }
                if ((a.getLinkedOrderId() != null && !snapIds.contains(a.getLinkedOrderId()))
                        || (b.getLinkedOrderId() != null && !snapIds.contains(b.getLinkedOrderId()))) {
                    return Boolean.FALSE;
                }
                dropLinks(aId);
                dropLinks(bId);
                orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>().eq(BarOrderDO::getId, aId).set(BarOrderDO::getLinkedOrderId, bId));
                orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>().eq(BarOrderDO::getId, bId).set(BarOrderDO::getLinkedOrderId, aId));
                return Boolean.TRUE;
            });
            if (Boolean.TRUE.equals(done)) {
                return;
            }
        }
        throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("桌台联台状态刚发生变化，请重试");
    }

    /** 解除联台：这张单和指着它的单，指针都清掉 */
    public void unlinkOrder(Long id) {
        transactionTemplate.executeWithoutResult(tx -> {
            lockOrder(id);
            dropLinks(id);
        });
    }

    /** 把这张单的联台指针、和所有指着这张单的指针清掉 */
    void dropLinks(Long id) {
        // 联台是两头互相指着的：先看这张单指着谁，没指着谁就什么都不用做（绝大多数单都是这样，不去碰别的行）；
        // 指着的话按两张单的编号各改各的。以前是"编号是它、或者指着它的"一条更新，那一列没有索引，会把一大片行都锁上，
        // 清台、撤台也调它以后，几张桌同时操作就互相锁死（0.6.0-Prep 的并发测试抓到的）
        BarOrderDO me = orderMapper.selectById(id);
        Long partner = me == null ? null : me.getLinkedOrderId();
        if (partner == null) {
            return;
        }
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, id)
                .isNotNull(BarOrderDO::getLinkedOrderId)
                .set(BarOrderDO::getLinkedOrderId, null));
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, partner)
                .eq(BarOrderDO::getLinkedOrderId, id)
                .set(BarOrderDO::getLinkedOrderId, null));
    }

    /**
     * 这几张占着桌的单里，谁跟谁真的联着：两张都在这个名单里（都占着桌）、而且互相指着。返回 单号 → 联着的那张单
     */
    public static Map<Long, BarOrderDO> linkedPartners(Collection<BarOrderDO> onTable) {
        Map<Long, BarOrderDO> byId = new HashMap<>();
        onTable.forEach(o -> { if (o.getOpenKey() != null) { byId.put(o.getId(), o); } });
        Map<Long, BarOrderDO> out = new HashMap<>();
        byId.values().forEach(o -> {
            BarOrderDO partner = o.getLinkedOrderId() == null ? null : byId.get(o.getLinkedOrderId());
            if (partner != null && o.getId().equals(partner.getLinkedOrderId())) {
                out.put(o.getId(), partner);
            }
        });
        return out;
    }

    /** 待买单：客人叫了买单、还没付，桌台上标出来。on 假是取消 */
    public void setPrecheck(Long id, boolean on) {
        transactionTemplate.executeWithoutResult(tx -> {
            BarOrderDO order = lockOpenOrder(id);
            BarOrderDO upd = new BarOrderDO();
            upd.setId(order.getId());
            upd.setPrecheck(on);
            orderMapper.updateById(upd);
        });
    }

    /** 叫起：挂起的一样酒现在让吧台做。先在事务外查出单号，再锁单 */
    public void fireItem(Long itemId) {
        BarOrderItemDO seen = itemId == null ? null : itemMapper.selectById(itemId);
        if (seen == null) {
            throw exception(ITEM_GONE);
        }
        transactionTemplate.executeWithoutResult(tx -> {
            BarOrderDO order = lockOpenOrder(seen.getOrderId());
            BarOrderItemDO item = itemMapper.selectById(itemId);
            if (item == null || nz(item.getQuantity()) - nz(item.getVoidQuantity()) <= 0) {
                throw exception(ITEM_GONE);
            }
            // 1.0.5 Batch 4B（Carbon P1-1）：严禁单独叫起套餐子杯，防止父子 held 状态分裂导致出品后退账实撕裂
            if (BarOrderItemDO.kindOf(item.getKind()) == BarOrderItemDO.KIND_IN_SET) {
                throw exception(GROUPON_ITEM_LOCKED);
            }
            if (!Boolean.TRUE.equals(item.getHeld())) {
                throw exception(ITEM_NOT_HELD);
            }
            if (Boolean.TRUE.equals(item.getSwapDiffPending())) {
                throw exception(SWAP_DIFF_PENDING_LOCKED);
            }
            if (item.getBatchId() != null) {
                BarOrderBatchDO b = batchMapper.selectById(item.getBatchId());
                if (b != null && Boolean.TRUE.equals(b.getPrepayPending())) {
                    throw exception(PAY_NOT_SETTLED, "0");
                }
            }
            BarOrderItemDO upd = new BarOrderItemDO();
            upd.setId(itemId);
            upd.setHeld(false);
            itemMapper.updateById(upd);
            item.setHeld(false);
            List<BarOrderItemDO> firedItems;
            if (BarOrderItemDO.isCombo(item)) {
                itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getOrderId, item.getOrderId())
                        .eq(BarOrderItemDO::getParentId, itemId)
                        .set(BarOrderItemDO::getHeld, false));
                firedItems = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getOrderId, item.getOrderId())
                        .eq(BarOrderItemDO::getParentId, itemId));
                firedItems.forEach(c -> c.setHeld(false));
            } else {
                firedItems = List.of(item);
            }
            // 1.3.0 Slice 6A（Carbon P1-2）：等叫商品叫起解除 held 后，事务提交异步触发出品单+传菜单
            printerService.dispatchItemsFiredAfterCommit(order, firedItems, itemId, "fire:item:" + itemId, "等叫已叫起");
        });
    }

    /** 催单：记下催的时间（接上吧台打印机以后，这里重打一张加急票）。挂起的不能催，先叫起 */
    public void rushItem(Long itemId) {
        BarOrderItemDO seen = itemId == null ? null : itemMapper.selectById(itemId);
        if (seen == null) {
            throw exception(ITEM_GONE);
        }
        transactionTemplate.executeWithoutResult(tx -> {
            lockOpenOrder(seen.getOrderId());
            BarOrderItemDO item = itemMapper.selectById(itemId);
            if (item == null || nz(item.getQuantity()) - nz(item.getVoidQuantity()) <= 0) {
                throw exception(ITEM_GONE);
            }
            // 1.0.5 Batch 4B（Carbon P1-1）：严禁单独催套餐子杯，统一由套餐父行整套级联
            if (BarOrderItemDO.kindOf(item.getKind()) == BarOrderItemDO.KIND_IN_SET) {
                throw exception(GROUPON_ITEM_LOCKED);
            }
            // 0.9.6 P2：与叫起对称，待补差/未付未出票批次禁止催单
            if (Boolean.TRUE.equals(item.getSwapDiffPending())) {
                throw exception(SWAP_DIFF_PENDING_LOCKED);
            }
            if (item.getBatchId() != null) {
                BarOrderBatchDO b = batchMapper.selectById(item.getBatchId());
                if (b != null && (Boolean.TRUE.equals(b.getPrepayPending()) || Boolean.TRUE.equals(b.getPrepayCanceled()))) {
                    throw exception(PREPAY_BATCH_LOCKED);
                }
            }
            LocalDateTime now = LocalDateTime.now();
            BarOrderItemDO upd = new BarOrderItemDO();
            upd.setId(itemId);
            upd.setRushedAt(now);
            itemMapper.updateById(upd);
            if (BarOrderItemDO.isCombo(item)) {
                itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getOrderId, item.getOrderId())
                        .eq(BarOrderItemDO::getParentId, itemId)
                        .set(BarOrderItemDO::getRushedAt, now));
            }
        });
    }

    /**
     * 撤台：开了台又不坐了。单上还有酒的不能撤；点了又全部退掉的可以撤。反结账中的不能撤。
     * 这张单是已结清没清台的桌上客人再点时接出来的（旧单的 next_order_id 指着它，见 takeOver）：撤台就是退回到接新单之前，
     * 旧单回到桌上，还是已结清、没清台（见 backOnTable），旧单上没出品的轮次照旧挂在待办里，清台时再提醒"N 轮待出品"、再拿掉（第 5 件）。
     * 不然撤了台，旧单上收了钱、没出品的那几轮就从待办里悄悄没了，桌子也空了出来。
     * 只有旧单还是已结清、不占桌、next_order_id 正好指着这张单才放回去（中间被反结账了的不放，照类开头"已经清了台的改完也不回桌"）。
     * 锁：旧单编号比这张小。先在事务外查出旧单号（接新单时同一个事务里记下的，以后不会改指别的单），事务里按编号从小到大
     * 先锁旧单、再锁这张单（跟并台、一键清台同一个顺序，免得互相卡死）。一个事务做完、只写数据库（控制器带死锁自动重做）
     */
    public void cancelOrder(Long id) {
        cancelOrder(id, false);
    }

    public void cancelOrder(Long id, boolean internalBypass) {
        BarOrderDO prev = id == null ? null : orderMapper.selectFirstOne(BarOrderDO::getNextOrderId, id);
        Long prevId = prev != null && prev.getId() < id ? prev.getId() : null;
        transactionTemplate.executeWithoutResult(tx -> {
            // 锁单是第一件事：编号小的旧单先锁（锁不到就当没有）
            BarOrderDO old = prevId == null ? null : orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getId, prevId).last("FOR UPDATE"));
            BarOrderDO order = lockOpenOrder(id);
            voidApprovalService.requireNoPending(id);
            if (BarSettleService.inReopen(order)) {
                throw exception(ORDER_IN_REOPEN, "撤台");
            }
            // 0.9.1 #4 有搭台时主桌台允许直接撤台/清台；撤掉主单后由剩余拼台子单接管 open_key 锁住原桌（保留其 subNo>=1，前端主桌显示「拼台中」）
            boolean wasMainSlot = order.getTableId() != null && order.getTableId().equals(order.getOpenKey());
            List<BarOrderBatchDO> batches = batchMapper.selectList(BarOrderBatchDO::getOrderId, id);
            // 0.6.7 开台例送的那几份不拦撤台（客人没点别的就走了）：撤的时候随单清掉
            List<BarOrderItemDO> openGifts = openGiftService.rowsOf(id);
            Set<Long> giftBatches = openGifts.stream().map(BarOrderItemDO::getBatchId).collect(Collectors.toSet());
            int live = batches.stream().mapToInt(BarOrderBatchDO::getItemCount).sum() - BarOpenGiftService.liveQuantity(openGifts);
            // 1.4.0 #4（K1）：「有后结账订单允许清台/撤台」默认关闭（false）；有后结账批次记录的订单禁止直接撤台（纯空开台仍允许正常撤台）
            if (!internalBypass && !shopSettingService.postpayAllowCancel() && hasNonGiftPostpayBatch(batches, giftBatches)) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("门店参数已关闭「有后结账订单允许清台/撤台」");
            }
            if (live > 0 || order.getPaidAmount() - order.getRefundAmount() > 0) {
                throw exception(ORDER_HAS_ITEMS);
            }
            openGiftService.clearOnCancel(openGifts, batches);
            // 点过酒、全退掉又撤台的，交班单上算"整单作废"：有班就记在这一班；没班不开班（撤台不动钱）。
            // Helium P2-2：严守全仓锁序 bar_order -> bar_shift -> bar_member_coupon，先 holdIfOpen 再释放代金券
            Long shiftId = null;
            if (batches.stream().anyMatch(b -> !giftBatches.contains(b.getId()))) {
                BarShiftLock.Held held = shiftLock.holdIfOpen();
                shiftId = held == null ? null : held.id();
            }
            // Carbon P0-1：撤台原子释放本单已核销的门店代金券，绝不吞券或锁死原充值撤销
            memberCouponService.releaseVouchersOfOrder(id);
            closeOrder(id, BarOrderDO.STATUS_CANCELED, null, shiftId);
            boolean restoredOld = false;
            if (old != null && id.equals(old.getNextOrderId()) && old.getStatus() == BarOrderDO.STATUS_PAID
                    && old.getOpenKey() == null && order.getOpenKey() != null) {
                backOnTable(old, order);
                restoredOld = true;
            }
            if (wasMainSlot && !restoredOld) {
                BarOrderDO keeper = promoteMainSlotKeepSubNo(order.getTableId(), id);
                // Opus 5.5 P0-1：主单撤台时把未免除的主单低消继承给接手锁桌的拼台子单（取较大值），彻底堵死「开包厢→拼台→撤主单」逃低消漏洞
                if (keeper != null && !Boolean.TRUE.equals(order.getMinWaived()) && nz(order.getMinSpend()) > nz(keeper.getMinSpend())) {
                    orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                            .eq(BarOrderDO::getId, keeper.getId())
                            .set(BarOrderDO::getMinSpend, order.getMinSpend())
                            .set(BarOrderDO::getMinWaived, false)
                            .set(BarOrderDO::getMinWaivedBy, null));
                }
                // 1.5.0 #13（P0-13 / Helium P0-2 / Carbon P1-1）：主单无消费撤台时，留守接手锁桌的子单（无论 OPEN 或 PAID）同步继承原主单门槛（不动已结快照）
                if (keeper != null) {
                    inheritThresholdInTx(order, keeper);
                }
            }
        });
    }

    /**
     * 1.5.0 #10（K2 + P0-5/P0-7）：全仓唯一共享清台判定分类（getClearBoard / clearTablesBatch / clearOrder / clearSettled / BarDailyCloseService 共用，0 分叉）。
     */
    public enum ClearOrderAction {
        /** 已结清留桌单（STATUS_PAID && openKey != null）：直接 clearTable */
        CLEAR_PAID,
        /** 分支 A（STATUS_OPEN）：已付清 / 全额代金券或优惠抹零归零 / 纯手动赠品或会员商品券 0 元桌 -> 先 settle(id, false) 再 clearTable（扣库存 XS、保报表） */
        SETTLE_AND_CLEAR,
        /** 分支 B（STATUS_OPEN）：纯空开台 / 仅开台例送 / 仅取存酒 / 点单全退光且钱已退清桌 -> 走撤台清台（STATUS_CANCELED，不写 bar_order_settle） */
        CANCEL_AND_CLEAR,
        /** 不可清台（欠款 / 补差 / 待退 / 反结账 / 含定金 / 联台 / 同组低消风险等） */
        BLOCKED
    }

    /** 1.5.3 #7（Carbon 终审补齐）：判断无新增单复台单在“本物理桌清台范围之外”是否仍有同 sitId 的 STATUS_OPEN 兄弟单承接低消 */
    private boolean hasExternalOpenSitPeer(BarOrderDO o) {
        if (o == null || o.getSitId() == null) {
            return false;
        }
        List<BarOrderDO> sitOpen = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getSitId, o.getSitId())
                .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN));
        for (BarOrderDO so : sitOpen) {
            if (so == null || Objects.equals(so.getId(), o.getId())) {
                continue;
            }
            if (so.getOpenKey() == null || !Objects.equals(so.getTableId(), o.getTableId())) {
                return true;
            }
        }
        return false;
    }

    /** 1.5.3 #7（Helium P2-1 + Carbon P2-2）：判断复台/反结账中的订单是否存在复台后新增批次（优先按 reopenMaxBatchId 毫秒级精确判定，历史空值回退 reopenedAt） */
    private static boolean hasNewBatchAfterReopen(BarOrderDO o, List<BarOrderBatchDO> orderBatches) {
        if (!BarSettleService.inReopen(o)) {
            return false;
        }
        if (orderBatches == null || orderBatches.isEmpty()) {
            return false;
        }
        Long maxBidAtReopen = o.getReopenMaxBatchId();
        LocalDateTime reopenedAt = o.getReopenedAt();
        for (BarOrderBatchDO b : orderBatches) {
            if (b == null || Boolean.TRUE.equals(b.getPrepayCanceled())) {
                continue;
            }
            if (!Boolean.TRUE.equals(b.getSettledMark())) {
                return true;
            }
            if (maxBidAtReopen != null) {
                if (b.getId() != null && b.getId() > maxBidAtReopen) {
                    return true;
                }
            } else if (reopenedAt != null && b.getOrderedAt() != null && b.getOrderedAt().isAfter(reopenedAt)) {
                return true;
            }
        }
        return false;
    }

    /** 唯一共享单单清台判定纯函数（所有读/写清台入口与日结体检均经此口径） */
    public ClearOrderAction classifyOrderForClear(BarOrderDO o, BarPayService.Quote q,
                                                  int nonOpenGiftLiveQty, boolean hasPendingPay,
                                                  boolean hasLinkedRelation, boolean hasSitPeer,
                                                  boolean hasSharedSitUnwaivedMin) {
        return classifyOrderForClear(o, q, nonOpenGiftLiveQty, hasPendingPay,
                hasLinkedRelation, hasSitPeer, hasSharedSitUnwaivedMin, false);
    }

    /** 1.5.3 #7 扩展：支持识别「复台但未新增任何订单且账目归零」的可一键清台订单 */
    public ClearOrderAction classifyOrderForClear(BarOrderDO o, BarPayService.Quote q,
                                                  int nonOpenGiftLiveQty, boolean hasPendingPay,
                                                  boolean hasLinkedRelation, boolean hasSitPeer,
                                                  boolean hasSharedSitUnwaivedMin,
                                                  boolean reopenNoNewOrders) {
        if (o == null || o.getOpenKey() == null) {
            return ClearOrderAction.BLOCKED;
        }
        if (Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus())) {
            return ClearOrderAction.CLEAR_PAID;
        }
        if (!Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(o.getStatus()) || q == null) {
            return ClearOrderAction.BLOCKED;
        }
        if (hasPendingPay) {
            return ClearOrderAction.BLOCKED;
        }
        if (BarSettleService.inReopen(o)) {
            if (reopenNoNewOrders
                    && !hasLinkedRelation
                    && q.getRemaining() == 0 && q.getNormalDue() == 0 && q.getSetDue() == 0
                    && q.getMinDiff() == 0 && nz(o.getDepositAmount()) == 0) {
                return ClearOrderAction.SETTLE_AND_CLEAR;
            }
            return ClearOrderAction.BLOCKED;
        }
        // 分支 A：走 settle() 正式结清清台（扣库存 XS、保赠酒/核券/优惠报表；0 现金流走 holdIfOpen 防自动开班）
        if (payService.isFullyPaidReadyToClear(o, q, nonOpenGiftLiveQty > 0)) {
            return ClearOrderAction.SETTLE_AND_CLEAR;
        }
        // 分支 B：走撤台清台（置 STATUS_CANCELED，不写 bar_order_settle 不拉低客单价）
        // 1.5.0 #10（K2 + Carbon P1-2）：严格要求 minDiff == 0（未免低消包厢绝不放行，防止无免低消权限员工借全退品绕过包厢低消）；
        // 放行 postpayAllowCancel==false 下已退空 0 欠款 0 低消差单（含付过款但已全退清），避免锁死待清台与日结
        boolean netZero = (nz(o.getPaidAmount()) - nz(o.getRefundAmount())) == 0
                && nz(o.getCreditAmount()) == 0
                && nz(o.getDepositAmount()) == 0;
        boolean dueZero = q.getRemaining() == 0 && q.getNormalDue() == 0 && q.getSetDue() == 0 && q.getMinDiff() == 0;
        if (netZero && dueZero
                && nonOpenGiftLiveQty == 0
                && !hasLinkedRelation
                && !hasSharedSitUnwaivedMin) {
            return ClearOrderAction.CANCEL_AND_CLEAR;
        }
        return ClearOrderAction.BLOCKED;
    }

    /** 事务内（已锁单）单单清台判定，底层严格复用 classifyOrderForClear */
    private ClearOrderAction classifyOrderForClearInTx(BarOrderDO o, BarPayService.Quote q) {
        if (o == null || o.getOpenKey() == null) {
            return ClearOrderAction.BLOCKED;
        }
        if (Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus())) {
            return ClearOrderAction.CLEAR_PAID;
        }
        if (!Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(o.getStatus())) {
            return ClearOrderAction.BLOCKED;
        }
        BarPayService.Quote effQ = q != null ? q : payService.quote(o);
        boolean hasPendingPay = paymentMapper.selectCount(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, o.getId())
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING)) > 0;
        int nonOpenGiftLiveQty = 0;
        for (BarOrderItemDO it : itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .select(BarOrderItemDO::getKind, BarOrderItemDO::getQuantity, BarOrderItemDO::getVoidQuantity, BarOrderItemDO::getOpenGift)
                .eq(BarOrderItemDO::getOrderId, o.getId()))) {
            if (Boolean.TRUE.equals(it.getOpenGift()) || BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_IN_SET) {
                continue;
            }
            int liveQty = nz(it.getQuantity()) - nz(it.getVoidQuantity());
            if (liveQty > 0) {
                nonOpenGiftLiveQty += liveQty;
            }
        }
        boolean hasLinkedRelation = o.getLinkedOrderId() != null
                || orderMapper.selectCount(new LambdaQueryWrapperX<BarOrderDO>()
                        .eq(BarOrderDO::getLinkedOrderId, o.getId())
                        .isNotNull(BarOrderDO::getOpenKey)) > 0;
        boolean hasSitPeer = o.getSitId() != null
                && orderMapper.selectCount(new LambdaQueryWrapperX<BarOrderDO>()
                        .eq(BarOrderDO::getSitId, o.getSitId())
                        .in(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN, BarOrderDO.STATUS_PAID)
                        .ne(BarOrderDO::getId, o.getId())) > 0;
        boolean hasSharedSitUnwaivedMin = o.getSitId() != null
                && !Boolean.TRUE.equals(o.getMinWaived()) && nz(o.getMinSpend()) > 0
                && orderMapper.selectCount(new LambdaQueryWrapperX<BarOrderDO>()
                        .eq(BarOrderDO::getSitId, o.getSitId())
                        .isNotNull(BarOrderDO::getOpenKey)
                        .ne(BarOrderDO::getId, o.getId())) > 0;
        boolean reopenNoNewOrders = false;
        if (BarSettleService.inReopen(o)) {
            List<BarOrderBatchDO> oBatches = batchMapper.selectList(BarOrderBatchDO::getOrderId, o.getId());
            reopenNoNewOrders = !hasNewBatchAfterReopen(o, oBatches);
        }
        return classifyOrderForClear(o, effQ, nonOpenGiftLiveQty, hasPendingPay, hasLinkedRelation, hasSitPeer, hasSharedSitUnwaivedMin, reopenNoNewOrders);
    }

    /**
     * 1.5.0 L3+ UX-2：批量计算桌台列表中已满足清台条件的订单 ID（严格复用 classifyOrderForClear，零 N+1）。
     * 仅对 CLEAR_PAID 与无阻断的 SETTLE_AND_CLEAR（如代金券抵清留桌、按品/全单已付留桌、纯赠品 0 元桌）返回 true；
     * 刚开空台 / 仅例送（CANCEL_AND_CLEAR）与存在挂审/补差/待收现金/搭台低消未满的单返回 false，供地图展示 pending_clear。
     */
    public Set<Long> computeClearReadyOrderIds(List<BarOrderDO> orders,
                                               Map<Long, BarPayService.Quote> quotesByOrder,
                                               Map<Long, Integer> pendingVoids,
                                               Set<Long> cashCalled) {
        if (orders == null || orders.isEmpty()) {
            return Set.of();
        }
        List<BarOrderDO> onTable = orders.stream()
                .filter(o -> o != null && o.getId() != null && o.getOpenKey() != null)
                .toList();
        if (onTable.isEmpty()) {
            return Set.of();
        }
        Set<Long> orderIds = onTable.stream().map(BarOrderDO::getId).collect(Collectors.toSet());
        Map<Long, Integer> nonOpenGiftLiveByOrder = new HashMap<>();
        Set<Long> swapDiffOrders = new HashSet<>();
        for (List<Long> chunk : chunkIds(orderIds)) {
            for (BarOrderItemDO it : itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .select(BarOrderItemDO::getOrderId, BarOrderItemDO::getKind,
                            BarOrderItemDO::getQuantity, BarOrderItemDO::getVoidQuantity,
                            BarOrderItemDO::getOpenGift, BarOrderItemDO::getSwapDiffPending)
                    .in(BarOrderItemDO::getOrderId, chunk))) {
                if (BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_IN_SET) {
                    continue;
                }
                int liveQty = nz(it.getQuantity()) - nz(it.getVoidQuantity());
                if (liveQty <= 0) {
                    continue;
                }
                if (Boolean.TRUE.equals(it.getSwapDiffPending())) {
                    swapDiffOrders.add(it.getOrderId());
                }
                if (!Boolean.TRUE.equals(it.getOpenGift())) {
                    nonOpenGiftLiveByOrder.merge(it.getOrderId(), liveQty, Integer::sum);
                }
            }
        }
        Set<Long> pendingScanOrders = new HashSet<>();
        for (List<Long> chunk : chunkIds(orderIds)) {
            for (BarPaymentDO p : paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                    .select(BarPaymentDO::getOrderId)
                    .in(BarPaymentDO::getOrderId, chunk)
                    .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING))) {
                if (p.getOrderId() != null) {
                    pendingScanOrders.add(p.getOrderId());
                }
            }
        }
        Set<Long> linkedParentOrders = onTable.stream()
                .map(BarOrderDO::getLinkedOrderId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Long> openSitCounts = onTable.stream()
                .filter(o -> o.getSitId() != null)
                .collect(Collectors.groupingBy(BarOrderDO::getSitId, Collectors.counting()));
        Set<Long> sitIds = onTable.stream().map(BarOrderDO::getSitId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Long> activeSitCounts = new HashMap<>();
        Map<Long, List<BarOrderDO>> openSitOrders = new HashMap<>();
        for (List<Long> chunk : chunkIds(sitIds)) {
            for (BarOrderDO so : orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                    .in(BarOrderDO::getSitId, chunk)
                    .in(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN, BarOrderDO.STATUS_PAID))) {
                if (so.getSitId() != null) {
                    activeSitCounts.merge(so.getSitId(), 1L, Long::sum);
                    if (Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(so.getStatus())) {
                        openSitOrders.computeIfAbsent(so.getSitId(), k -> new ArrayList<>()).add(so);
                    }
                }
            }
        }
        Map<Long, Integer> groupShortfallCache = new HashMap<>();
        // P2-C：与 clearOrder:1733 门禁 100% 对齐——参数 postpayAllowCancel=false 时，同物理桌存在其他未结后结账兄弟单时不可清台
        boolean allowPostpayCancel = shopSettingService == null || shopSettingService.postpayAllowCancel();
        Map<Long, Set<Long>> unpaidPostpayOrdersByTable = new HashMap<>();
        if (!allowPostpayCancel) {
            Set<Long> tableIds = onTable.stream().map(BarOrderDO::getTableId)
                    .filter(tid -> tid != null && tid > 0).collect(Collectors.toSet());
            List<BarOrderDO> tableOpenOrders = new ArrayList<>();
            for (List<Long> chunk : chunkIds(tableIds)) {
                tableOpenOrders.addAll(orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                        .in(BarOrderDO::getTableId, chunk)
                        .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN)
                        .isNotNull(BarOrderDO::getOpenKey)));
            }
            List<BarOrderDO> unpaidOpen = new ArrayList<>();
            for (BarOrderDO so : tableOpenOrders) {
                BarPayService.Quote sq = quotesByOrder != null ? quotesByOrder.get(so.getId()) : null;
                if (sq == null) {
                    sq = payService.quote(so);
                }
                if (sq != null && sq.getRemaining() > 0) {
                    unpaidOpen.add(so);
                }
            }
            if (!unpaidOpen.isEmpty()) {
                Set<Long> unpaidIds = unpaidOpen.stream().map(BarOrderDO::getId).collect(Collectors.toSet());
                Map<Long, List<BarOrderBatchDO>> batchesByOrder = new HashMap<>();
                Map<Long, Set<Long>> giftBatchesByOrder = new HashMap<>();
                for (List<Long> chunk : chunkIds(unpaidIds)) {
                    for (BarOrderBatchDO b : batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                            .select(BarOrderBatchDO::getId, BarOrderBatchDO::getOrderId,
                                    BarOrderBatchDO::getPrepayPending, BarOrderBatchDO::getPrepayCanceled)
                            .in(BarOrderBatchDO::getOrderId, chunk))) {
                        batchesByOrder.computeIfAbsent(b.getOrderId(), k -> new ArrayList<>()).add(b);
                    }
                    for (BarOrderItemDO gi : itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                            .select(BarOrderItemDO::getOrderId, BarOrderItemDO::getBatchId)
                            .in(BarOrderItemDO::getOrderId, chunk)
                            .eq(BarOrderItemDO::getOpenGift, true))) {
                        if (gi.getOrderId() != null && gi.getBatchId() != null) {
                            giftBatchesByOrder.computeIfAbsent(gi.getOrderId(), k -> new HashSet<>()).add(gi.getBatchId());
                        }
                    }
                }
                for (BarOrderDO so : unpaidOpen) {
                    if (hasNonGiftPostpayBatch(batchesByOrder.get(so.getId()), giftBatchesByOrder.get(so.getId()))) {
                        unpaidPostpayOrdersByTable.computeIfAbsent(so.getTableId(), k -> new HashSet<>()).add(so.getId());
                    }
                }
            }
        }
        Set<Long> reopenOrderIds = onTable.stream()
                .filter(BarSettleService::inReopen)
                .map(BarOrderDO::getId)
                .collect(Collectors.toSet());
        Map<Long, List<BarOrderBatchDO>> reopenBatchesByOrder = new HashMap<>();
        for (List<Long> chunk : chunkIds(reopenOrderIds)) {
            for (BarOrderBatchDO b : batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                    .in(BarOrderBatchDO::getOrderId, chunk))) {
                reopenBatchesByOrder.computeIfAbsent(b.getOrderId(), k -> new ArrayList<>()).add(b);
            }
        }
        Set<Long> ready = new HashSet<>();
        for (BarOrderDO o : onTable) {
            Long oid = o.getId();
            if (pendingVoids != null && pendingVoids.getOrDefault(oid, 0) > 0) {
                continue;
            }
            if (swapDiffOrders.contains(oid)) {
                continue;
            }
            if (cashCalled != null && cashCalled.contains(oid)) {
                continue;
            }
            if (!allowPostpayCancel && o.getTableId() != null) {
                Set<Long> tblUnpaid = unpaidPostpayOrdersByTable.get(o.getTableId());
                if (tblUnpaid != null && tblUnpaid.stream().anyMatch(otherId -> !oid.equals(otherId))) {
                    continue;
                }
            }
            BarPayService.Quote q = quotesByOrder != null ? quotesByOrder.get(oid) : null;
            if (q == null && !Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus())) {
                q = payService.quote(o);
            }
            boolean hasLinked = o.getLinkedOrderId() != null || linkedParentOrders.contains(oid);
            boolean hasSitPeer = o.getSitId() != null && activeSitCounts.getOrDefault(o.getSitId(), 0L) > 1;
            boolean hasSharedSitMin = o.getSitId() != null && openSitCounts.getOrDefault(o.getSitId(), 0L) > 1
                    && !Boolean.TRUE.equals(o.getMinWaived()) && nz(o.getMinSpend()) > 0;
            int nonGiftLive = nonOpenGiftLiveByOrder.getOrDefault(oid, 0);
            boolean reopenNoNewOrders = BarSettleService.inReopen(o)
                    && !hasNewBatchAfterReopen(o, reopenBatchesByOrder.get(oid));
            ClearOrderAction action = classifyOrderForClear(
                    o, q, nonGiftLive, pendingScanOrders.contains(oid), hasLinked, hasSitPeer, hasSharedSitMin, reopenNoNewOrders);
            if (action == ClearOrderAction.CLEAR_PAID) {
                ready.add(oid);
            } else if (action == ClearOrderAction.SETTLE_AND_CLEAR) {
                // 1.5.3 #7（Carbon 终审补齐）：无新增单复台单仅当同 sitId 在本物理桌外仍有 STATUS_OPEN 兄弟单承接低消时跳过 groupShortfall
                boolean delegatedExt = BarSettleService.inReopen(o) && o.getSitId() != null
                        && openSitOrders.getOrDefault(o.getSitId(), List.of()).stream()
                                .anyMatch(so -> !Objects.equals(so.getId(), oid)
                                        && (so.getOpenKey() == null || !Objects.equals(so.getTableId(), o.getTableId())));
                int gap = (o.getSitId() == null || delegatedExt) ? 0
                        : groupShortfallCache.computeIfAbsent(o.getSitId(), k -> minSpendService.groupShortfall(o));
                if (gap == 0) {
                    ready.add(oid);
                }
            }
        }
        return ready;
    }

    /** 事务外预展开清台涉及的全部 bar_order 主键（自身 + 同 sitId + 同物理桌在座兄弟 + 双向联台伙伴），供进事务按 id ASC 一次性锁齐杜绝 AB-BA 死锁 */
    private List<Long> collectClearLockOrderIds(Collection<Long> seedOrderIds, Long tableId) {
        TreeSet<Long> lockIds = new TreeSet<>();
        if (seedOrderIds != null) {
            seedOrderIds.stream().filter(Objects::nonNull).forEach(lockIds::add);
        }
        if (tableId != null && tableId > 0) {
            orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                            .select(BarOrderDO::getId)
                            .eq(BarOrderDO::getTableId, tableId)
                            .isNotNull(BarOrderDO::getOpenKey))
                    .forEach(o -> lockIds.add(o.getId()));
        }
        if (lockIds.isEmpty()) {
            return List.of();
        }
        List<BarOrderDO> meta = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .select(BarOrderDO::getId, BarOrderDO::getTableId, BarOrderDO::getSitId, BarOrderDO::getLinkedOrderId)
                .in(BarOrderDO::getId, lockIds));
        Set<Long> sitIds = new HashSet<>();
        Set<Long> tableIds = new HashSet<>();
        for (BarOrderDO m : meta) {
            if (m.getSitId() != null) sitIds.add(m.getSitId());
            if (m.getTableId() != null && m.getTableId() > 0) tableIds.add(m.getTableId());
            if (m.getLinkedOrderId() != null) lockIds.add(m.getLinkedOrderId());
        }
        if (!tableIds.isEmpty()) {
            orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                            .select(BarOrderDO::getId, BarOrderDO::getSitId, BarOrderDO::getLinkedOrderId)
                            .in(BarOrderDO::getTableId, tableIds)
                            .isNotNull(BarOrderDO::getOpenKey))
                    .forEach(o -> {
                        lockIds.add(o.getId());
                        if (o.getSitId() != null) sitIds.add(o.getSitId());
                        if (o.getLinkedOrderId() != null) lockIds.add(o.getLinkedOrderId());
                    });
        }
        if (!sitIds.isEmpty()) {
            orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                            .select(BarOrderDO::getId, BarOrderDO::getLinkedOrderId)
                            .in(BarOrderDO::getSitId, sitIds))
                    .forEach(o -> {
                        lockIds.add(o.getId());
                        if (o.getLinkedOrderId() != null) lockIds.add(o.getLinkedOrderId());
                    });
        }
        orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                        .select(BarOrderDO::getId)
                        .in(BarOrderDO::getLinkedOrderId, lockIds)
                        .isNotNull(BarOrderDO::getOpenKey))
                .forEach(o -> lockIds.add(o.getId()));
        return new ArrayList<>(lockIds);
    }

    /** 1.5.0 #8（P0-2）& #10（K2 + Carbon P0-1 + Hydrogen P2-3）：清台按 id ASC 预锁同组/同桌/联台，单事务内严守全仓锁序（SETTLE_AND_CLEAR 直接调 settle(id, true) 消二次 clearTable） */
    public void clearOrder(Long id) {
        if (id == null) {
            throw exception(ORDER_NOT_EXISTS);
        }
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
            BarOrderDO peek = orderMapper.selectById(id);
            if (peek == null) {
                throw exception(ORDER_NOT_EXISTS);
            }
            List<Long> lockIds = collectClearLockOrderIds(List.of(id), peek.getTableId());
            transactionTemplate.executeWithoutResult(tx -> {
                List<BarOrderDO> lockedAll = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                        .in(BarOrderDO::getId, lockIds)
                        .orderByAsc(BarOrderDO::getId)
                        .last("FOR UPDATE"));
                BarOrderDO order = lockedAll.stream().filter(o -> id.equals(o.getId())).findFirst().orElse(null);
                if (order == null) {
                    throw exception(ORDER_NOT_EXISTS);
                }
                if (order.getSitId() != null) {
                    minSpendService.lockOrderWithSit(order.getId());
                }
                if (order.getOpenKey() == null) {
                    if (Integer.valueOf(BarOrderDO.STATUS_PAID).equals(order.getStatus())) {
                        return;
                    }
                    throw exception(ORDER_NOT_SETTLED);
                }
                voidApprovalService.requireNoPending(id);
                // 1.0.3 Carbon P2-#1：与 clearTablesBatch / getClearBoard 保持 100% 同源门禁（拦截在途扫码与换品待补差）
                if (paymentMapper.selectCount(new LambdaQueryWrapperX<BarPaymentDO>()
                        .eq(BarPaymentDO::getOrderId, id)
                        .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING)) > 0) {
                    throw exception(PAY_HAS_PENDING);
                }
                if (itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                                .eq(BarOrderItemDO::getOrderId, id)
                                .eq(BarOrderItemDO::getSwapDiffPending, true))
                        .stream().anyMatch(it -> (it.getQuantity() == null ? 0 : it.getQuantity()) - (it.getVoidQuantity() == null ? 0 : it.getVoidQuantity()) > 0)) {
                    throw exception(SWAP_DIFF_PENDING_LOCKED);
                }
                if (cashCallService != null && cashCallService.calledOrderIds().contains(id)) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                            .invalidParamException("当前有待收现金呼叫，请先处理后再清台");
                }
                // 1.4.0 #4（K1）：参数「有后结账订单允许清台/撤台」关闭时，同物理桌存在未结后结账订单一律拦截清台
                if (!shopSettingService.postpayAllowCancel() && hasSiblingUnpaidPostpayOnTable(order.getTableId(), id)) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("当前桌台存在未结后结账订单，门店参数不允许清台");
                }
                BarPayService.Quote q = Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(order.getStatus()) ? payService.quote(order) : null;
                ClearOrderAction action = classifyOrderForClearInTx(order, q);
                if (action == ClearOrderAction.CLEAR_PAID) {
                    clearTable(id, userId);
                } else if (action == ClearOrderAction.SETTLE_AND_CLEAR) {
                    if (order.getSitId() != null
                            && !(BarSettleService.inReopen(order) && hasExternalOpenSitPeer(order))
                            && minSpendService.groupShortfall(order) > 0) {
                        throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                                .invalidParamException("整桌低消差额未补齐");
                    }
                    // Carbon P0-1 & Helium P2-3：直接 settle(id, true) 在扣库存叶锁之前原子完成离桌/提升兄弟/断联，不再于 settle 后二次调 clearTable
                    payService.settle(id, true);
                } else if (action == ClearOrderAction.CANCEL_AND_CLEAR) {
                    cancelEmptyOpenOrderInTx(order, true);
                } else {
                    throw exception(ORDER_NOT_SETTLED);
                }
            });
            return null;
        });
    }

    /**
     * 一键清台（交班页，打烊时用）：把已结清（及 1.5.0 #8/#10 共享口径下可立即清台）的在桌单一次清掉，回清了几单。
     * 1.5.0 Slice 1（Carbon P0-1 + Carbon P1-2 + Helium P2-1）：
     * - orderIds == null（无参交班一键清台）仅扫描 STATUS_PAID 与已标 settled_mark=1 的在桌单，且仅清 CLEAR_PAID 或零资金流 SETTLE_AND_CLEAR，
     *   严禁误撤刚开台空桌，严禁在无班时自动开班；
     * - 按物理桌/单组拆分为独立短事务，每组严格遵循全局锁序 bar_order(id ASC) -> bar_table -> bar_shift -> bar_member_coupon -> bar_stock_balance(product_id ASC)。
     */
    public int clearSettled(Collection<Long> orderIds) {
        final boolean autoOnly = (orderIds == null);
        List<Long> ids;
        if (autoOnly) {
            TreeSet<Long> cand = new TreeSet<>();
            orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                            .select(BarOrderDO::getId)
                            .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_PAID)
                            .isNotNull(BarOrderDO::getOpenKey))
                    .forEach(o -> cand.add(o.getId()));
            List<Long> openIds = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                            .select(BarOrderDO::getId)
                            .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN)
                            .isNotNull(BarOrderDO::getOpenKey))
                    .stream().map(BarOrderDO::getId).toList();
            if (!openIds.isEmpty()) {
                batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                                .select(BarOrderBatchDO::getOrderId)
                                .in(BarOrderBatchDO::getOrderId, openIds)
                                .eq(BarOrderBatchDO::getSettledMark, true))
                        .forEach(b -> {
                            if (b.getOrderId() != null) cand.add(b.getOrderId());
                        });
            }
            ids = new ArrayList<>(cand);
        } else {
            ids = orderIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        }
        if (ids.isEmpty()) {
            return 0;
        }
        // 按物理桌分组（无物理桌按单号独立分组），避免跨全店大事务引发叶锁顺序倒置
        Map<Long, List<Long>> groups = new LinkedHashMap<>();
        Map<Long, Long> tableByOrder = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                        .select(BarOrderDO::getId, BarOrderDO::getTableId)
                        .in(BarOrderDO::getId, ids))
                .stream().collect(Collectors.toMap(BarOrderDO::getId, o -> o.getTableId() == null ? 0L : o.getTableId(), (a, b) -> a));
        for (Long id : ids) {
            Long tid = tableByOrder.getOrDefault(id, 0L);
            Long gKey = tid > 0 ? tid : -id;
            groups.computeIfAbsent(gKey, k -> new ArrayList<>()).add(id);
        }
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        int totalCleared = 0;
        for (Map.Entry<Long, List<Long>> entry : groups.entrySet()) {
            Long groupTableId = entry.getKey() > 0 ? entry.getKey() : null;
            List<Long> groupTargetIds = entry.getValue();
            Integer n = cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
                List<Long> lockIds = collectClearLockOrderIds(groupTargetIds, groupTableId);
                if (lockIds.isEmpty()) {
                    return 0;
                }
                return transactionTemplate.execute(tx -> {
                    List<BarOrderDO> locked = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                            .in(BarOrderDO::getId, lockIds)
                            .orderByAsc(BarOrderDO::getId)
                            .last("FOR UPDATE"));
                    Map<Long, BarOrderDO> lockedMap = locked.stream()
                            .collect(Collectors.toMap(BarOrderDO::getId, o -> o, (a, b) -> a));
                    Set<Long> seenSits = new HashSet<>();
                    for (Long id : groupTargetIds) {
                        BarOrderDO o = lockedMap.get(id);
                        if (o != null && o.getSitId() != null && seenSits.add(o.getSitId())) {
                            minSpendService.lockOrderWithSit(o.getId());
                        }
                    }
                    if (groupTableId != null) {
                        tableMapper.selectOne(new LambdaQueryWrapperX<BarTableDO>()
                                .eq(BarTableDO::getId, groupTableId).last("FOR UPDATE"));
                    }
                    Set<Long> called = cashCallService == null ? Set.of() : new HashSet<>(cashCallService.calledOrderIds());
                    List<BarOrderDO> needCancelEmpty = new ArrayList<>();
                    List<BarOrderDO> needClearPaid = new ArrayList<>();
                    List<BarOrderDO> needSettle = new ArrayList<>();
                    List<BarOrderDO> needSettleReopenAuto = new ArrayList<>();
                    for (Long id : groupTargetIds) {
                        BarOrderDO order = lockedMap.get(id);
                        if (order == null || order.getOpenKey() == null) {
                            continue;
                        }
                        if (!voidApprovalService.pendingOfOrder(id).isEmpty()) {
                            continue;
                        }
                        if (paymentMapper.selectCount(new LambdaQueryWrapperX<BarPaymentDO>()
                                .eq(BarPaymentDO::getOrderId, id).eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING)) > 0) {
                            continue;
                        }
                        if (itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                                        .eq(BarOrderItemDO::getOrderId, id)
                                        .eq(BarOrderItemDO::getSwapDiffPending, true))
                                .stream().anyMatch(it -> (it.getQuantity() == null ? 0 : it.getQuantity()) - (it.getVoidQuantity() == null ? 0 : it.getVoidQuantity()) > 0)) {
                            continue;
                        }
                        if (called.contains(id)) {
                            continue;
                        }
                        if (!shopSettingService.postpayAllowCancel() && hasSiblingUnpaidPostpayOnTable(order.getTableId(), id)) {
                            continue;
                        }
                        BarPayService.Quote q = Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(order.getStatus()) ? payService.quote(order) : null;
                        ClearOrderAction action = classifyOrderForClearInTx(order, q);
                        if (action == ClearOrderAction.CLEAR_PAID) {
                            needClearPaid.add(order);
                        } else if (action == ClearOrderAction.SETTLE_AND_CLEAR) {
                            if (order.getSitId() != null
                                    && !(BarSettleService.inReopen(order) && hasExternalOpenSitPeer(order))
                                    && minSpendService.groupShortfall(order) > 0) {
                                continue;
                            }
                            if (autoOnly && !payService.isZeroCashFlowForClose(order)) {
                                // L3 Carbon P2-2：有开放班次时允许一键清台自动结清按单挂账/按品付清的零欠款留桌单（无开放班次仍严格跳过不自动开班）
                                needSettleReopenAuto.add(order);
                                continue;
                            }
                            needSettle.add(order);
                        } else if (action == ClearOrderAction.CANCEL_AND_CLEAR && !autoOnly) {
                            needCancelEmpty.add(order);
                        }
                    }
                    if (needCancelEmpty.isEmpty() && needClearPaid.isEmpty() && needSettle.isEmpty() && needSettleReopenAuto.isEmpty()) {
                        return 0;
                    }
                    // 严格全局锁序：bar_order(已锁) -> bar_table(已锁) -> bar_shift -> bar_member_coupon -> bar_stock_balance(product_id ASC)
                    // Carbon P2-2：autoOnly 下的非零资金流复台单仅用 holdIfOpen() 原子加共享锁确认有开放班，彻底消除 TOCTOU 自动开班竞态
                    boolean anyCashSettle = needSettle.stream().anyMatch(o -> !payService.isZeroCashFlowForClose(o));
                    if (anyCashSettle) {
                        shiftLock.hold("结清");
                    } else if (!needSettleReopenAuto.isEmpty() || !needSettle.isEmpty() || !needCancelEmpty.isEmpty()) {
                        BarShiftLock.Held heldShift = shiftLock.holdIfOpen();
                        if (heldShift != null && !needSettleReopenAuto.isEmpty()) {
                            needSettle.addAll(needSettleReopenAuto);
                        }
                    }
                    if (needCancelEmpty.isEmpty() && needClearPaid.isEmpty() && needSettle.isEmpty()) {
                        return 0;
                    }
                    int count = 0;
                    for (BarOrderDO o : needCancelEmpty) {
                        cancelEmptyOpenOrderInTx(o, true);
                        count++;
                    }
                    for (BarOrderDO o : needClearPaid) {
                        clearTable(o.getId(), userId, true);
                        count++;
                    }
                    if (needSettle.size() > 1) {
                        stockService.prelockSaleSettleOrdersInTx(needSettle.stream().map(BarOrderDO::getId).toList());
                    }
                    for (BarOrderDO o : needSettle) {
                        payService.settle(o.getId(), true);
                        count++;
                    }
                    return count;
                });
            });
            if (n != null) {
                totalCleared += n;
            }
        }
        return totalCleared;
    }

    /** 1.5.0 #10（K2）：物理桌整组清台评估共享结果，供 getClearBoard 与 BarDailyCloseService.inspectBlockers 100% 0 分叉复用 */
    public record TableClearEval(Long tableId, String tableNo, String areaName, List<BarOrderDO> orders,
                                 List<Long> orderIds, int orderCount, int splitCount, int paidCnt, int emptyOpenCnt,
                                 int openCnt, int apprCnt, int totalAmt, int unpaidAmt, boolean clearable,
                                 boolean emptyOnly, boolean hasAllVoidedCancel, LocalDateTime latestPaidAt,
                                 String guestLabel, String staffName, BarOrderDO focusOrder, String focusCardId,
                                 String blockType, String blockReason) {}

    /**
     * 1.5.0 #10（K2）：物理桌批量清台判定唯一真相源（零 N+1，getClearBoard 与 BarDailyCloseService.inspectBlockers 共用）。
     */
    public List<TableClearEval> evaluatePhysicalTables(List<BarOrderDO> physicalOnTable,
                                                       Map<Long, Long> pendingApprByOrder,
                                                       Set<Long> pendingScanOrders,
                                                       Set<Long> swapDiffOrders,
                                                       Set<Long> cashCalledOrders) {
        if (physicalOnTable == null || physicalOnTable.isEmpty()) {
            return List.of();
        }
        Set<Long> tableIds = physicalOnTable.stream().map(BarOrderDO::getTableId)
                .filter(tid -> tid != null && tid > 0).collect(Collectors.toSet());
        Set<Long> orderIds = physicalOnTable.stream().map(BarOrderDO::getId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, BarTableDO> tableMap = tableIds.isEmpty() ? Map.of()
                : tableMapper.selectBatchIds(tableIds).stream().collect(Collectors.toMap(BarTableDO::getId, t -> t, (a, b) -> a));
        Set<Long> areaIds = tableMap.values().stream().map(BarTableDO::getAreaId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> areaMap = areaIds.isEmpty() ? Map.of()
                : areaMapper.selectBatchIds(areaIds).stream().collect(Collectors.toMap(
                cn.iocoder.yudao.module.bar.dal.dataobject.BarAreaDO::getId,
                a -> a.getName() == null ? "" : a.getName(), (a, b) -> a));

        Map<Long, Integer> nonOpenGiftLiveByOrder = new HashMap<>();
        Map<Long, Set<Long>> giftBatchIdsByOrder = new HashMap<>();
        for (List<Long> chunk : chunkIds(orderIds)) {
            for (BarOrderItemDO it : itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .select(BarOrderItemDO::getOrderId, BarOrderItemDO::getBatchId, BarOrderItemDO::getKind,
                            BarOrderItemDO::getQuantity, BarOrderItemDO::getVoidQuantity, BarOrderItemDO::getOpenGift)
                    .in(BarOrderItemDO::getOrderId, chunk))) {
                if (Boolean.TRUE.equals(it.getOpenGift())) {
                    if (it.getBatchId() != null) {
                        giftBatchIdsByOrder.computeIfAbsent(it.getOrderId(), k -> new HashSet<>()).add(it.getBatchId());
                    }
                    continue;
                }
                if (BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_IN_SET) {
                    continue;
                }
                int liveQty = nz(it.getQuantity()) - nz(it.getVoidQuantity());
                if (liveQty > 0) {
                    nonOpenGiftLiveByOrder.merge(it.getOrderId(), liveQty, Integer::sum);
                }
            }
        }
        Set<Long> ordersWithNonGiftBatch = new HashSet<>();
        Map<Long, List<BarOrderBatchDO>> batchesByOrder = new HashMap<>();
        for (List<Long> chunk : chunkIds(orderIds)) {
            for (BarOrderBatchDO b : batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                    .in(BarOrderBatchDO::getOrderId, chunk))) {
                batchesByOrder.computeIfAbsent(b.getOrderId(), k -> new ArrayList<>()).add(b);
                Set<Long> gSet = giftBatchIdsByOrder.getOrDefault(b.getOrderId(), Set.of());
                if (!gSet.contains(b.getId()) && !Boolean.TRUE.equals(b.getPrepayCanceled())) {
                    ordersWithNonGiftBatch.add(b.getOrderId());
                }
            }
        }
        Set<Long> linkedParentOrders = physicalOnTable.stream()
                .map(BarOrderDO::getLinkedOrderId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Long> openSitCounts = physicalOnTable.stream()
                .filter(o -> o.getSitId() != null)
                .collect(Collectors.groupingBy(BarOrderDO::getSitId, Collectors.counting()));
        Set<Long> sitIds = physicalOnTable.stream().map(BarOrderDO::getSitId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Long> activeSitCounts = new HashMap<>();
        Map<Long, List<BarOrderDO>> openSitOrders = new HashMap<>();
        for (List<Long> chunk : chunkIds(sitIds)) {
            for (BarOrderDO so : orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                    .in(BarOrderDO::getSitId, chunk)
                    .in(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN, BarOrderDO.STATUS_PAID))) {
                if (so.getSitId() != null) {
                    activeSitCounts.merge(so.getSitId(), 1L, Long::sum);
                    if (Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(so.getStatus())) {
                        openSitOrders.computeIfAbsent(so.getSitId(), k -> new ArrayList<>()).add(so);
                    }
                }
            }
        }

        Map<Long, String> names = new HashMap<>();
        Map<Long, List<BarOrderDO>> byTable = new LinkedHashMap<>();
        for (BarOrderDO o : physicalOnTable) {
            if (o.getTableId() == null || o.getTableId() <= 0) {
                continue;
            }
            byTable.computeIfAbsent(o.getTableId(), k -> new ArrayList<>()).add(o);
        }

        List<TableClearEval> out = new ArrayList<>(byTable.size());
        for (Map.Entry<Long, List<BarOrderDO>> entry : byTable.entrySet()) {
            Long tid = entry.getKey();
            List<BarOrderDO> list = entry.getValue();
            BarTableDO tbl = tableMap.get(tid);
            String tableNo = tbl != null && tbl.getNo() != null ? tbl.getNo()
                    : (list.get(0).getTableNo() == null ? "" : list.get(0).getTableNo());
            String areaName = tbl != null && tbl.getAreaId() != null ? areaMap.getOrDefault(tbl.getAreaId(), "") : "";

            int paidCnt = 0;
            int emptyOpenCnt = 0;
            int openCnt = 0;
            int apprCnt = 0;
            boolean hasSwapDiff = false;
            boolean hasPendingScan = false;
            boolean hasCashCall = false;
            boolean hasOverpaid = false;
            boolean hasAllVoidedCancel = false;
            int totalAmt = 0;
            int unpaidAmt = 0;
            List<BarOrderDO> settleReadyList = new ArrayList<>();
            int groupMinGap = 0;
            LocalDateTime latestPaidAt = null;
            BarOrderDO firstOpen = null;
            BarOrderDO firstOrder = list.get(0);

            for (BarOrderDO o : list) {
                apprCnt += pendingApprByOrder.getOrDefault(o.getId(), 0L).intValue();
                if (swapDiffOrders.contains(o.getId())) hasSwapDiff = true;
                boolean oPendingScan = pendingScanOrders.contains(o.getId());
                if (oPendingScan) hasPendingScan = true;
                if (cashCalledOrders.contains(o.getId())) hasCashCall = true;

                BarPayService.Quote q = null;
                if (!Integer.valueOf(BarOrderDO.STATUS_PAID).equals(o.getStatus())) {
                    try {
                        q = payService.quote(o);
                    } catch (Exception ignored) {
                    }
                    if (q != null && q.getNormalDue() < 0) {
                        hasOverpaid = true;
                    }
                }
                boolean hasLinked = o.getLinkedOrderId() != null || linkedParentOrders.contains(o.getId());
                boolean hasSitPeer = o.getSitId() != null && activeSitCounts.getOrDefault(o.getSitId(), 0L) > 1;
                boolean hasSharedSitMin = o.getSitId() != null && openSitCounts.getOrDefault(o.getSitId(), 0L) > 1
                        && !Boolean.TRUE.equals(o.getMinWaived()) && nz(o.getMinSpend()) > 0;
                int nonGiftLive = nonOpenGiftLiveByOrder.getOrDefault(o.getId(), 0);
                boolean reopenNoNewOrders = BarSettleService.inReopen(o)
                        && !hasNewBatchAfterReopen(o, batchesByOrder.get(o.getId()));

                ClearOrderAction action = classifyOrderForClear(o, q, nonGiftLive, oPendingScan, hasLinked, hasSitPeer, hasSharedSitMin, reopenNoNewOrders);
                if (action == ClearOrderAction.CLEAR_PAID) {
                    paidCnt++;
                    totalAmt += Math.max(0, nz(o.getPaidAmount()) - nz(o.getRefundAmount())) + Math.max(0, nz(o.getCreditAmount()));
                    if (o.getClosedAt() != null && (latestPaidAt == null || o.getClosedAt().isAfter(latestPaidAt))) {
                        latestPaidAt = o.getClosedAt();
                    }
                } else if (action == ClearOrderAction.SETTLE_AND_CLEAR) {
                    paidCnt++;
                    settleReadyList.add(o);
                    totalAmt += Math.max(0, nz(o.getPaidAmount()) - nz(o.getRefundAmount())) + Math.max(0, nz(o.getCreditAmount()));
                    LocalDateTime tMark = o.getUpdateTime() != null ? o.getUpdateTime() : o.getOpenedAt();
                    if (tMark != null && (latestPaidAt == null || tMark.isAfter(latestPaidAt))) {
                        latestPaidAt = tMark;
                    }
                } else if (action == ClearOrderAction.CANCEL_AND_CLEAR) {
                    emptyOpenCnt++;
                    if (ordersWithNonGiftBatch.contains(o.getId())) {
                        hasAllVoidedCancel = true;
                    }
                    LocalDateTime tMark = o.getOpenedAt();
                    if (tMark != null && (latestPaidAt == null || tMark.isAfter(latestPaidAt))) {
                        latestPaidAt = tMark;
                    }
                } else {
                    openCnt++;
                    if (firstOpen == null) firstOpen = o;
                    if (q != null) {
                        unpaidAmt += Math.max(0, q.getRemaining());
                    } else {
                        unpaidAmt += Math.max(0, nz(o.getTotalAmount()) - nz(o.getPaidAmount()));
                    }
                }
            }
            if (openCnt == 0 && !settleReadyList.isEmpty()) {
                Set<Long> checkedSits = new HashSet<>();
                for (BarOrderDO ro : settleReadyList) {
                    boolean delegatedExt = BarSettleService.inReopen(ro) && ro.getSitId() != null
                            && openSitOrders.getOrDefault(ro.getSitId(), List.of()).stream()
                                    .anyMatch(so -> !Objects.equals(so.getId(), ro.getId())
                                            && (so.getOpenKey() == null || !Objects.equals(so.getTableId(), ro.getTableId())));
                    if (ro.getSitId() != null && !delegatedExt && checkedSits.add(ro.getSitId())) {
                        int gap = minSpendService.groupShortfall(ro);
                        if (gap > 0) {
                            groupMinGap += gap;
                        }
                    }
                }
                if (groupMinGap > 0) {
                    unpaidAmt += groupMinGap;
                }
            }

            boolean emptyOnly = paidCnt == 0 && emptyOpenCnt > 0 && openCnt == 0;
            String guestLabel = list.stream()
                    .map(BarOrderDO::getCustomerName)
                    .filter(s -> s != null && !s.isBlank())
                    .findFirst()
                    .orElse(emptyOnly
                            ? (hasAllVoidedCancel ? "全退已清" : "开台未点单")
                            : (firstOrder.getGuests() != null && firstOrder.getGuests() > 0 ? firstOrder.getGuests() + " 位客人" : "在桌消费"));
            String staffName = firstOrder.getStaffId() == null ? "" : names.computeIfAbsent(firstOrder.getStaffId(), staffNameService::getNickname);
            int splitCnt = (int) list.stream().filter(o -> o.getSubNo() != null && o.getSubNo() > 0).count();
            boolean isClearable = openCnt == 0 && groupMinGap == 0 && apprCnt == 0
                    && !hasSwapDiff && !hasPendingScan && !hasCashCall && !hasOverpaid;
            BarOrderDO focus = firstOpen != null ? firstOpen : firstOrder;
            String focusCardId = (focus.getSubNo() != null && focus.getSubNo() > 0)
                    ? tableNo + "-拼" + focus.getSubNo() : tableNo;
            String blockType = "order";
            String blockReason = "";
            if (!isClearable) {
                if (apprCnt > 0) {
                    blockType = "approval";
                    blockReason = "有 " + apprCnt + " 项待审核";
                } else if (hasSwapDiff) {
                    blockReason = "换品待补差未付清";
                } else if (hasPendingScan) {
                    blockReason = "扫码支付处理中";
                } else if (hasCashCall) {
                    blockReason = "待收现金呼叫中";
                } else if (hasOverpaid) {
                    blockReason = "多收待退款";
                } else if (groupMinGap > 0) {
                    blockReason = "整桌低消差额未补齐";
                } else if (paidCnt > 0 && openCnt > 0) {
                    blockReason = "拼台还有 " + openCnt + " 单未结算";
                } else if (firstOpen != null && BarSettleService.inReopen(firstOpen)) {
                    blockReason = "反结账中未重新结清";
                } else {
                    blockReason = "有订单未结算";
                }
            }
            out.add(new TableClearEval(
                    tid, tableNo, areaName, list,
                    list.stream().map(BarOrderDO::getId).toList(),
                    list.size(), splitCnt, paidCnt, emptyOpenCnt, openCnt, apprCnt,
                    totalAmt, unpaidAmt, isClearable, emptyOnly, hasAllVoidedCancel,
                    latestPaidAt, guestLabel, staffName, focus, focusCardId, blockType, blockReason));
        }
        return out;
    }

    private static List<List<Long>> chunkIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<Long> list = ids instanceof List<Long> l ? l : new ArrayList<>(ids);
        List<List<Long>> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i += 500) {
            out.add(list.subList(i, Math.min(i + 500, list.size())));
        }
        return out;
    }

    /** 1.0.2 #1/#7 → 1.5.0 #10（Helium P2-7）工作台《待清台》总览结构（透传 emptyOnly / allVoidedOnly 供前端准确区分空台与全退已清） */
    public record ClearTableItem(Long tableId, String tableNo, String areaName, List<Long> orderIds,
                                 int orderCount, int splitCount, int totalAmount, LocalDateTime paidAt,
                                 String guestLabel, String staffName, boolean emptyOnly, boolean allVoidedOnly) {}

    public record BlockedTableItem(Long tableId, String tableNo, String areaName, Long focusOrderId,
                                   String focusCardId, int orderCount, int paidOrderCount, int openOrderCount,
                                   int unpaidAmount, int pendingApprovalCount, String blockType,
                                   String blockReason, String guestLabel) {}

    public record ClearBoardResult(List<ClearTableItem> clearable, List<BlockedTableItem> blocked) {}

    public record SkippedTable(Long tableId, String tableNo, String reason) {}

    public record ClearBatchResult(int clearedTables, int clearedOrders, List<String> clearedTableNos, List<SkippedTable> skipped) {}

    /**
     * 1.0.2 #1/#7 → 1.5.0 #10 获取工作台《待清台》图形总览（直接复用 evaluatePhysicalTables 唯一共享判定，0 分叉）。
     */
    public ClearBoardResult getClearBoard() {
        List<BarOrderDO> onTable = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .isNotNull(BarOrderDO::getOpenKey)
                .orderByAsc(BarOrderDO::getTableId)
                .orderByAsc(BarOrderDO::getSubNo)
                .orderByAsc(BarOrderDO::getId));
        if (onTable.isEmpty()) {
            return new ClearBoardResult(List.of(), List.of());
        }
        Set<Long> orderIds = onTable.stream().map(BarOrderDO::getId).collect(Collectors.toSet());
        Map<Long, Long> pendingApprByOrder = voidRequestMapper.selectList(new LambdaQueryWrapperX<BarVoidRequestDO>()
                        .in(BarVoidRequestDO::getOrderId, orderIds)
                        .eq(BarVoidRequestDO::getStatus, BarVoidRequestDO.STATUS_PENDING))
                .stream().collect(Collectors.groupingBy(BarVoidRequestDO::getOrderId, Collectors.counting()));
        Set<Long> pendingScanOrders = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                        .select(BarPaymentDO::getOrderId)
                        .in(BarPaymentDO::getOrderId, orderIds)
                        .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING))
                .stream().map(BarPaymentDO::getOrderId).collect(Collectors.toSet());
        Set<Long> cashCalledOrders = cashCallService == null ? Set.of() : new HashSet<>(cashCallService.calledOrderIds());
        Set<Long> swapDiffOrders = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .select(BarOrderItemDO::getOrderId, BarOrderItemDO::getQuantity, BarOrderItemDO::getVoidQuantity)
                        .in(BarOrderItemDO::getOrderId, orderIds)
                        .eq(BarOrderItemDO::getSwapDiffPending, true))
                .stream()
                .filter(it -> (it.getQuantity() == null ? 0 : it.getQuantity()) - (it.getVoidQuantity() == null ? 0 : it.getVoidQuantity()) > 0)
                .map(BarOrderItemDO::getOrderId).collect(Collectors.toSet());

        List<TableClearEval> evals = evaluatePhysicalTables(onTable, pendingApprByOrder, pendingScanOrders, swapDiffOrders, cashCalledOrders);
        List<ClearTableItem> clearable = new ArrayList<>();
        List<BlockedTableItem> blocked = new ArrayList<>();
        for (TableClearEval ev : evals) {
            if (ev.clearable()) {
                clearable.add(new ClearTableItem(
                        ev.tableId(), ev.tableNo(), ev.areaName(), ev.orderIds(),
                        ev.orderCount(), ev.splitCount(), ev.totalAmt(), ev.latestPaidAt(),
                        ev.guestLabel(), ev.staffName(), ev.emptyOnly(), ev.emptyOnly() && ev.hasAllVoidedCancel()));
            } else {
                blocked.add(new BlockedTableItem(
                        ev.tableId(), ev.tableNo(), ev.areaName(), ev.focusOrder().getId(), ev.focusCardId(),
                        ev.orderCount(), ev.paidCnt(), ev.openCnt(), ev.unpaidAmt(), ev.apprCnt(),
                        ev.blockType(), ev.blockReason(), ev.guestLabel()));
            }
        }
        blocked.sort(Comparator.comparingInt((BlockedTableItem b) -> b.paidOrderCount() > 0 || b.pendingApprovalCount() > 0 ? 0 : 1)
                .thenComparing(BlockedTableItem::tableNo, Comparator.nullsLast(String::compareTo)));
        clearable.sort(Comparator.comparing(ClearTableItem::tableNo, Comparator.nullsLast(String::compareTo)));
        return new ClearBoardResult(clearable, blocked);
    }

    /**
     * 1.0.2 #1/#7 一键清台（按物理桌逐桌升序独立事务清台，部分成功、跳过已变更桌并明报原因）：
     * - tableIds 传入弹窗所见的可清台物理桌 ID；未传时自动扫全部有已结清在桌单的物理桌；
     * - 逐桌锁 bar_table → 锁该桌全部在桌单（ID 升序），重校验所有阻塞条件（任意拼台子单未结、待审、在途扫码、换品补差、现金呼叫）后清整桌。
     */
    public ClearBatchResult clearTablesBatch(Collection<Long> tableIds) {
        List<Long> targets;
        if (tableIds == null || tableIds.isEmpty()) {
            // 1.0.4 #1：扫全店所有在桌物理桌（含 STATUS_PAID 与走 payItems 已付清留桌的 STATUS_OPEN）
            targets = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                            .select(BarOrderDO::getTableId)
                            .isNotNull(BarOrderDO::getOpenKey))
                    .stream().map(BarOrderDO::getTableId).filter(Objects::nonNull).distinct().sorted().toList();
        } else {
            targets = tableIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        }
        if (targets.isEmpty()) {
            return new ClearBatchResult(0, 0, List.of(), List.of());
        }
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        int clearedTables = 0;
        int clearedOrders = 0;
        List<String> clearedNos = new ArrayList<>();
        List<SkippedTable> skipped = new ArrayList<>();

        for (Long tid : targets) {
            final Long curTid = tid;
            Object[] res = cn.iocoder.yudao.module.bar.framework.BarDeadlockRetryAspect.runLocalTx(() -> {
                // 1.0.3 Carbon P1-#1：在事务外先无锁查候选在桌单主键（避免提前建立 MVCC 旧快照），
                // 进事务后先按全仓统一锁序「bar_order(主键升序) → bar_table」加锁，双锁拿齐后的首次读即见最新已提交拼台/复台单，
                // 彻底消除无 table_id 索引 FOR UPDATE 导致的全店跨桌间隙锁放大与 AB-BA 逆序死锁
                BarTableDO tblSnapshot = tableMapper.selectById(curTid);
                if (tblSnapshot == null) {
                    return null;
                }
                List<BarOrderDO> candMeta = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                        .select(BarOrderDO::getId, BarOrderDO::getStatus, BarOrderDO::getSitId)
                        .eq(BarOrderDO::getTableId, curTid)
                        .isNotNull(BarOrderDO::getOpenKey)
                        .orderByAsc(BarOrderDO::getId));
                List<Long> candIds = candMeta.stream().map(BarOrderDO::getId).toList();
                if (candIds.isEmpty()) {
                    return new Object[] { "empty", tblSnapshot.getNo(), 0 };
                }
                // 1.5.0 Slice 1（Carbon P0-1）：事务外一次性预展开本桌在座单 + 同 sitId 兄弟单（含 OPEN/PAID）+ 双向联台伙伴，按 id ASC 统一加锁
                List<Long> lockIds = collectClearLockOrderIds(candIds, curTid);
                Set<Long> lockIdSet = new HashSet<>(lockIds);
                return transactionTemplate.execute(tx -> {
                    List<BarOrderDO> lockedAll = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                            .in(BarOrderDO::getId, lockIds)
                            .orderByAsc(BarOrderDO::getId)
                            .last("FOR UPDATE"));
                    List<BarOrderDO> orders = lockedAll.stream()
                            .filter(o -> o.getOpenKey() != null && curTid.equals(o.getTableId()))
                            .toList();
                    // 兜底覆盖窗口期刚加入同 sitId 的新兄弟单（已有行已在 lockIds 升序锁齐，零逆序锁风险）
                    Set<Long> seenSits = new HashSet<>();
                    for (BarOrderDO o : orders) {
                        if (o.getSitId() != null && seenSits.add(o.getSitId())) {
                            minSpendService.lockOrderWithSit(o.getId());
                        }
                    }
                    BarTableDO tbl = tableMapper.selectOne(new LambdaQueryWrapperX<BarTableDO>()
                            .eq(BarTableDO::getId, curTid).last("FOR UPDATE"));
                    if (tbl == null) {
                        return null;
                    }
                    if (orders.isEmpty()) {
                        // 已被别人清过：幂等跳过
                        return new Object[] { "empty", tbl.getNo(), 0 };
                    }
                    // 窗口期若刚建立新联台且伙伴未预锁，安全跳过防逆序锁 bar_order
                    for (BarOrderDO o : orders) {
                        if (o.getLinkedOrderId() != null && !lockIdSet.contains(o.getLinkedOrderId())) {
                            return new Object[] { "skip", tbl.getNo(), "桌台联台状态刚发生变化，请重试" };
                        }
                    }
                    // 双锁拿齐后首次普通读建立最新 ReadView：防止窗口期并发新拼台/复台单落在本桌
                    if (orderMapper.selectCount(new LambdaQueryWrapperX<BarOrderDO>()
                            .eq(BarOrderDO::getTableId, curTid)
                            .isNotNull(BarOrderDO::getOpenKey)
                            .notIn(BarOrderDO::getId, candIds)) > 0) {
                        return new Object[] { "skip", tbl.getNo(), "有未结算订单" };
                    }
                    Set<Long> oids = orders.stream().map(BarOrderDO::getId).collect(Collectors.toSet());
                    List<BarOrderDO> needSettle = new ArrayList<>();
                    List<BarOrderDO> needCancelEmpty = new ArrayList<>();
                    List<BarOrderDO> needClearPaid = new ArrayList<>();
                    for (BarOrderDO o : orders) {
                        if (!voidApprovalService.pendingOfOrder(o.getId()).isEmpty()) {
                            return new Object[] { "skip", tbl.getNo(), "有待审核未处理" };
                        }
                        BarPayService.Quote q = Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(o.getStatus())
                                ? payService.quote(o) : null;
                        ClearOrderAction action = classifyOrderForClearInTx(o, q);
                        if (action == ClearOrderAction.CLEAR_PAID) {
                            needClearPaid.add(o);
                        } else if (action == ClearOrderAction.SETTLE_AND_CLEAR) {
                            needSettle.add(o);
                        } else if (action == ClearOrderAction.CANCEL_AND_CLEAR) {
                            needCancelEmpty.add(o);
                        } else {
                            String reason = q != null && q.getNormalDue() < 0 ? "多收待退款"
                                    : BarSettleService.inReopen(o) ? "反结账中未重新结清" : "有未结算订单";
                            return new Object[] { "skip", tbl.getNo(), reason };
                        }
                    }
                    // 无论同桌拼台还是跨桌复台共享 sitId，非复台单或同桌外无承接兄弟单时，只要整组低消未补齐一律跳过防漏低消；
                    // 无新增单复台单（inReopen）且同组在本物理桌外仍有 STATUS_OPEN 兄弟单承接低消时放行一键清台
                    Set<Long> checkedSits = new HashSet<>();
                    for (BarOrderDO o : needSettle) {
                        if (o.getSitId() != null
                                && !(BarSettleService.inReopen(o) && hasExternalOpenSitPeer(o))
                                && checkedSits.add(o.getSitId())
                                && minSpendService.groupShortfall(o) > 0) {
                            return new Object[] { "skip", tbl.getNo(), "整桌低消差额未补齐" };
                        }
                    }
                    if (paymentMapper.selectCount(new LambdaQueryWrapperX<BarPaymentDO>()
                            .in(BarPaymentDO::getOrderId, oids)
                            .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING)) > 0) {
                        return new Object[] { "skip", tbl.getNo(), "扫码支付处理中" };
                    }
                    if (itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                                    .in(BarOrderItemDO::getOrderId, oids)
                                    .eq(BarOrderItemDO::getSwapDiffPending, true))
                            .stream().anyMatch(it -> (it.getQuantity() == null ? 0 : it.getQuantity()) - (it.getVoidQuantity() == null ? 0 : it.getVoidQuantity()) > 0)) {
                        return new Object[] { "skip", tbl.getNo(), "换品待补差未付清" };
                    }
                    Set<Long> called = cashCallService == null ? Set.of() : new HashSet<>(cashCallService.calledOrderIds());
                    if (oids.stream().anyMatch(called::contains)) {
                        return new Object[] { "skip", tbl.getNo(), "待收现金呼叫中" };
                    }
                    // 1.5.0 Slice 1（Carbon P0-1 严格全仓锁序）：
                    // bar_order(已锁) -> bar_table(已锁) -> bar_shift(先于券与库存锁) -> bar_member_coupon(空台撤券) -> bar_stock_balance(product_id ASC)
                    boolean anyCashSettle = needSettle.stream().anyMatch(o -> !payService.isZeroCashFlowForClose(o));
                    if (anyCashSettle) {
                        shiftLock.hold("结清");
                    } else if (!needSettle.isEmpty() || !needCancelEmpty.isEmpty()) {
                        shiftLock.holdIfOpen();
                    }
                    for (BarOrderDO o : needCancelEmpty) {
                        cancelEmptyOpenOrderInTx(o, false);
                    }
                    for (BarOrderDO o : needClearPaid) {
                        clearTable(o.getId(), userId, false);
                    }
                    if (needSettle.size() > 1) {
                        stockService.prelockSaleSettleOrdersInTx(needSettle.stream().map(BarOrderDO::getId).toList());
                    }
                    for (BarOrderDO o : needSettle) {
                        payService.settle(o.getId(), true);
                    }
                    return new Object[] { "ok", tbl.getNo(), orders.size() };
                });
            });
            if (res == null) {
                continue;
            }
            String kind = (String) res[0];
            String tNo = (String) res[1];
            if ("ok".equals(kind)) {
                clearedTables++;
                clearedOrders += (Integer) res[2];
                clearedNos.add(tNo);
            } else if ("skip".equals(kind)) {
                skipped.add(new SkippedTable(curTid, tNo, (String) res[2]));
            }
        }
        return new ClearBatchResult(clearedTables, clearedOrders, clearedNos, skipped);
    }

    /** 1.4.0 #4（K1）：该单是否包含非开台例送的后结账批次记录 */
    private static boolean hasNonGiftPostpayBatch(List<BarOrderBatchDO> batches, Set<Long> giftBatches) {
        if (batches == null || batches.isEmpty()) {
            return false;
        }
        for (BarOrderBatchDO b : batches) {
            if (b == null) {
                continue;
            }
            if (giftBatches != null && giftBatches.contains(b.getId())) {
                continue;
            }
            if (Boolean.TRUE.equals(b.getPrepayPending()) || Boolean.TRUE.equals(b.getPrepayCanceled())) {
                continue;
            }
            return true;
        }
        return false;
    }

    /** 1.4.0 #4（K1 + Helium P2-5）→ 1.5.0 Slice 1（Carbon P1-R1 包级共享）：同物理桌是否存在其他在座未结且含真实后结账批次的订单 */
    boolean hasSiblingUnpaidPostpayOnTable(Long tableId, Long excludeOrderId) {
        if (tableId == null) {
            return false;
        }
        List<BarOrderDO> siblings = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getTableId, tableId)
                .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN)
                .isNotNull(BarOrderDO::getOpenKey)
                .ne(excludeOrderId != null, BarOrderDO::getId, excludeOrderId));
        for (BarOrderDO s : siblings) {
            BarPayService.Quote q = payService.quote(s);
            if (q.getRemaining() > 0) {
                List<BarOrderBatchDO> sBatches = batchMapper.selectList(BarOrderBatchDO::getOrderId, s.getId());
                Set<Long> sGiftBatches = openGiftService.rowsOf(s.getId()).stream()
                        .map(BarOrderItemDO::getBatchId).filter(Objects::nonNull).collect(Collectors.toSet());
                if (hasNonGiftPostpayBatch(sBatches, sGiftBatches)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 1.1.3 #13（4A）→ 1.5.0 #10（K2 分支 B）：在已锁单事务内将空开台/仅例送/仅取酒/已全退清桌按撤台清空（不写 bar_order_settle，有非例送批次时记作废班次且不开新班） */
    private void cancelEmptyOpenOrderInTx(BarOrderDO order, boolean promoteSibling) {
        Long id = order.getId();
        boolean wasMainSlot = promoteSibling && order.getTableId() != null && order.getTableId().equals(order.getOpenKey());
        List<BarOrderBatchDO> batches = batchMapper.selectList(BarOrderBatchDO::getOrderId, id);
        List<BarOrderItemDO> openGifts = openGiftService.rowsOf(id);
        openGiftService.clearOnCancel(openGifts, batches);
        Set<Long> giftBatches = openGifts.stream().map(BarOrderItemDO::getBatchId).collect(Collectors.toSet());
        // Helium P2-2：严守全仓锁序 bar_order -> bar_shift -> bar_member_coupon，先 holdIfOpen 再释放代金券
        Long shiftId = null;
        if (batches.stream().anyMatch(b -> !giftBatches.contains(b.getId()))) {
            BarShiftLock.Held held = shiftLock.holdIfOpen();
            shiftId = held == null ? null : held.id();
        }
        memberCouponService.releaseVouchersOfOrder(id);
        // Helium Red-Team P1-7：清理历史遗留绑定在此空台上的 in_use_order_id，防止存酒变为永久不可见幽灵瓶
        wineMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<cn.iocoder.yudao.module.bar.dal.dataobject.BarWineDO>()
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarWineDO::getInUseOrderId, id)
                .set(cn.iocoder.yudao.module.bar.dal.dataobject.BarWineDO::getInUseOrderId, null));
        closeOrder(id, BarOrderDO.STATUS_CANCELED, null, shiftId);
        if (wasMainSlot) {
            BarOrderDO keeper = promoteMainSlotKeepSubNo(order.getTableId(), id);
            if (keeper != null && !Boolean.TRUE.equals(order.getMinWaived()) && nz(order.getMinSpend()) > nz(keeper.getMinSpend())) {
                orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                        .eq(BarOrderDO::getId, keeper.getId())
                        .set(BarOrderDO::getMinSpend, order.getMinSpend())
                        .set(BarOrderDO::getMinWaived, false)
                        .set(BarOrderDO::getMinWaivedBy, null));
            }
            // 1.5.0 #13（Carbon P1-1 / Helium P0-2）：清台撤空主单（/bar/order/clear）同步让留守子单继承原主单门槛（不动已结快照）
            if (keeper != null) {
                inheritThresholdInTx(order, keeper);
            }
        }
        if (order.getTableId() != null) {
            BarTableDO tbl = tableMapper.selectById(order.getTableId());
            if (tbl != null && Boolean.TRUE.equals(tbl.getTempReopen())) {
                long left = orderMapper.selectCount(new LambdaQueryWrapperX<BarOrderDO>()
                        .eq(BarOrderDO::getTableId, tbl.getId()).isNotNull(BarOrderDO::getOpenKey));
                if (left == 0) {
                    tableMapper.update(null, new LambdaUpdateWrapper<BarTableDO>()
                            .eq(BarTableDO::getId, tbl.getId())
                            .set(BarTableDO::getStatus, BarTableDO.STATUS_DISABLED));
                }
            }
        }
    }

    /**
     * 这张单的营业日在不在最近 7 天以内（今天往前 7 天，含今天；跟今日订单能往回翻的天数一样，DAY_LOG_MAX_DAYS）：
     * 已结清的看最后那次还没被冲掉的结清记的营业日（老单没有结清记录的按结清时间往前推 6 小时）；
     * 进行中的（含反结账中）是正在做的单，算在内；撤台、并走的不算。在单上存酒只认这种单（BarWineService，简报以后的小事 5）
     */
    public boolean isRecent(BarOrderDO order) {
        return order != null && recentIds(List.of(order)).contains(order.getId());
    }

    /** 这几张单里哪几张的营业日在最近 7 天以内（同 isRecent，已结清的结清记录一次查完） */
    public Set<Long> recentIds(Collection<BarOrderDO> orders) {
        Set<Long> result = new HashSet<>();
        List<BarOrderDO> paid = new ArrayList<>();
        for (BarOrderDO order : orders) {
            if (order == null) {
                continue;
            }
            if (Objects.equals(order.getStatus(), BarOrderDO.STATUS_OPEN)) {
                result.add(order.getId());
            } else if (Objects.equals(order.getStatus(), BarOrderDO.STATUS_PAID)) {
                paid.add(order);
            }
        }
        if (paid.isEmpty()) {
            return result;
        }
        LocalDate from = bizDayService.today().minusDays(DAY_LOG_MAX_DAYS);
        Map<Long, BarOrderSettleDO> latest = latestSettles(paid.stream().map(BarOrderDO::getId).toList());
        for (BarOrderDO order : paid) {
            BarOrderSettleDO settle = latest.get(order.getId());
            LocalDateTime at = order.getClosedAt() != null ? order.getClosedAt() : order.getOpenedAt();
            LocalDate day = settle != null && settle.getBizDate() != null ? settle.getBizDate()
                    : at == null ? null : BarBizDayService.naturalDate(at);
            if (day != null && !day.isBefore(from)) {
                result.add(order.getId());
            }
        }
        return result;
    }

    // ========== 点单、加单 ==========

    /**
     * 下一轮单。返回这一轮的编号。
     * items 里每一样是一款酒（productId、几份、规格），或者一份团购套餐（grouponId、几份、任选的组挑了哪几杯），两样只能有一样。
     * orderId 是已结清还占着桌的单：在这张桌接一张新单，这一轮落在新单上（返回的仍是这一轮的编号）。
     * backfill：反结账时从结账页"补单"下的这一轮，直接记成已出品；只有反结账中的单认。
     * requestId：操作编号，同一个编号只下一次，重试原样返回上次那一轮；换了参数报"操作编号重复了"。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long placeOrder(Long orderId, List<PlaceItem> items, String remark, String requestId, boolean backfill) {
        return placeOrder(orderId, items, remark, requestId, backfill, false);
    }

    /**
     * selfOrder：客人扫码自己点的。这一轮的酒记在这张桌的负责员工名下；没有负责员工就空着（客人自助，等人认领）。
     * 别的跟店员点单一样（"现在登录的人"由客人端那边临时设成负责员工或者店主，只用来填"谁下的这一轮"这类技术栏）
     */
    @Transactional(rollbackFor = Exception.class)
    public Long placeOrder(Long orderId, List<PlaceItem> items, String remark, String requestId, boolean backfill, boolean selfOrder) {
        return placeOrder(orderId, items, remark, requestId, backfill, selfOrder, false);
    }

    /**
     * 0.9.6 #4 prepay=true：点单页点「结账付款」生成的先付后出票「未结订单」批次：
     * - made=false, prepayPending=true, 明细 held=true（未付清前不出吧台票，不计入出品与看板销量）；
     * - 按门店设置 unpaidCancelMinutes 计算 prepayExpireAt（0=不自动取消）；
     * - 付清后由 BarPayService 原子释放为 made=true 出吧台票；未付时支持手动取消或超时自动取消。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long placeOrder(Long orderId, List<PlaceItem> items, String remark, String requestId, boolean backfill, boolean selfOrder, boolean prepay) {
        return placeOrder(orderId, items, remark, requestId, backfill, selfOrder, prepay, false);
    }

    /** 1.0.9 #3（1A）：allowNonSellable=true 供赠送/超额赠审批放行默认非售卖单位 SKU；普通点单/客人扫码严格拦截 */
    @Transactional(rollbackFor = Exception.class)
    public Long placeOrder(Long orderId, List<PlaceItem> items, String remark, String requestId, boolean backfill, boolean selfOrder, boolean prepay, boolean allowNonSellable) {
        return placeOrderCore(orderId, items, remark, requestId, backfill, selfOrder, prepay, allowNonSellable, false, false);
    }

    /** 1.0.13 #5/#6（Helium 防暗雷）：商品券核销专用落单，skipAutoPromo=true 防止先原价落单误挂 0 元自动折扣占坑卡死后续优惠 */
    @Transactional(rollbackFor = Exception.class)
    public Long placeOrderForCoupon(Long orderId, List<PlaceItem> items, String remark, String requestId) {
        return placeOrderCore(orderId, items, remark, requestId, false, false, false, true, false, true);
    }

    /** 1.0.12 Part B2：跨桌赠酒落受赠桌专用（跳过受赠桌自身可见/限点规则，防止已付款邻桌赠酒因受赠桌规则变成孤儿单） */
    @Transactional(rollbackFor = Exception.class)
    public Long placeOrderForCrossGift(Long orderId, List<PlaceItem> items, String requestId) {
        return placeOrderForCrossGift(orderId, items, requestId, null, null);
    }

    /** 1.3.0 Slice 6A（Carbon P1-2）：支持在入库前写入 crossFrom / crossNote，确保跨桌赠酒出品小票准确印出来源 */
    public Long placeOrderForCrossGift(Long orderId, List<PlaceItem> items, String requestId, String crossFrom, String crossNote) {
        return placeOrderCore(orderId, items, null, requestId, false, true, false, false, true, false, crossFrom, crossNote);
    }

    private Long placeOrderCore(Long orderId, List<PlaceItem> items, String remark, String requestId, boolean backfill,
                                boolean selfOrder, boolean prepay, boolean allowNonSellable, boolean mandatoryOpen, boolean skipAutoPromo) {
        return placeOrderCore(orderId, items, remark, requestId, backfill, selfOrder, prepay, allowNonSellable, mandatoryOpen, skipAutoPromo, null, null);
    }

    private Long placeOrderCore(Long orderId, List<PlaceItem> items, String remark, String requestId, boolean backfill,
                                boolean selfOrder, boolean prepay, boolean allowNonSellable, boolean mandatoryOpen, boolean skipAutoPromo,
                                String crossFrom, String crossNote) {
        if (CollUtil.isEmpty(items)) {
            throw exception(ORDER_ITEMS_EMPTY);
        }
        // 每一样要么是一款酒、要么是一份团购套餐（只看传来的参数，不碰数据库）
        for (PlaceItem item : items) {
            if (item == null || (item.getProductId() == null && item.getGrouponId() == null)) {
                throw exception(PRODUCT_NOT_EXISTS);
            }
            if (item.getProductId() != null && item.getGrouponId() != null) {
                throw exception(GROUPON_PICK_INVALID, "酒和团购套餐要分开点");
            }
        }
        // 锁单是第一件事。不限状态，锁完再判断：已结清还占着桌的单再点要接新单
        BarOrderDO order = lockOrder(orderId);
        // 防重复：要在判断状态之前查（上一次接了新单，旧单已经不占桌了，重试也要原样返回）
        if (requestId != null) {
            BarOrderBatchDO done = batchMapper.selectOne(BarOrderBatchDO::getRequestId, requestId);
            if (done != null) {
                if (samePlace(done, order, items, backfill)) {
                    return done.getId();
                }
                throw exception(REQUEST_ID_REUSED);
            }
        }
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        if (order.getStatus() == BarOrderDO.STATUS_PAID) {
            if (order.getOpenKey() == null) {
                // 已经不占桌了：刚被别人清台，或者刚被别人接了新单
                throw exception(ORDER_TABLE_CHANGED, order.getTableNo());
            }
            if (backfill) {
                throw exception(BACKFILL_NOT_IN_REOPEN);
            }
            // R2-P1：在座已结清台挂着换品或点单超额赠审批期间，严禁接新单把旧单 openKey 置空导致审批单卡死
            voidApprovalService.requireNoPending(order.getId());
            order = takeOver(order, userId);
        } else if (order.getStatus() != BarOrderDO.STATUS_OPEN) {
            throw exception(ORDER_NOT_OPEN);
        } else if (backfill && !BarSettleService.inReopen(order)) {
            throw exception(BACKFILL_NOT_IN_REOPEN);
        }
        Long target = order.getId();
        // 1.4.0 #5/#6b（K2 + Helium P1-2）：营销业绩严格归属开台指定营销（order.getStaffId()），无营销为 null（自来客），严禁归下单人；
        // 点单业绩仍由下方 batch.setOrderedBy(userId) 独立承载，互不污染
        Long owner = order.getStaffId();
        // 每一样先在内存里拼好：一款酒是一行；一份套餐是套餐那一行加下面几杯（规矩见类开头）
        List<Entry> entries = new ArrayList<>();
        Map<Long, BarProductDO> products = new HashMap<>();
        int amount = 0;
        int setAmount = 0;
        int count = 0;
        Map<Long, Integer> batchQtyByProduct = new HashMap<>();
        for (PlaceItem item : items) {
            if (item == null || item.getQuantity() == null || item.getQuantity() < 1 || item.getQuantity() > MAX_ITEM_QUANTITY) {
                throw exception(ADJUST_QUANTITY_INVALID, MAX_ITEM_QUANTITY);
            }
            if (item.getProductId() != null && item.getGrouponId() == null) {
                batchQtyByProduct.merge(item.getProductId(), item.getQuantity(), BarOrderService::safeAddQty);
            }
        }
        // 1.0.12 Part B2（新增#5b）：锁单内原子校验桌台商品可见限制与桌台限点（补单/赠送/开台必点自动落单跳过）
        if (!backfill && !allowNonSellable && !mandatoryOpen && !batchQtyByProduct.isEmpty()) {
            tableRuleService.validateOrderItemsInTx(order, batchQtyByProduct, products);
        }
        for (PlaceItem item : items) {
            Entry entry = item.getGrouponId() != null
                    ? setEntry(item, target, owner, products)
                    : productOrComboEntry(item, target, owner, selfOrder, allowNonSellable, backfill || mandatoryOpen, batchQtyByProduct);
            // 6.2 挂起：先下单、晚点再叫吧台做（团购套餐不挂）；0.9.6 #4 先付后出票未结批次单点/店内套餐默认挂起待付清出票
            if ((Boolean.TRUE.equals(item.getHold()) || (prepay && !backfill)) && !entry.isSet()) {
                entry.row().setHeld(true);
                for (BarOrderItemDO cup : entry.cups()) {
                    cup.setHeld(true);
                }
            }
            entries.add(entry);
            amount = safeAddAmount(amount, entry.row().getAmount());
            if (entry.isSet()) {
                setAmount = safeAddAmount(setAmount, entry.row().getAmount());
            }
            if (entry.hasCups()) {
                // 这一轮"几份"说的是要出品的份数：团购/店内套餐父行不算，算下面的子杯
                for (BarOrderItemDO cup : entry.cups()) {
                    count = safeAddQty(count, cup.getQuantity());
                }
            } else {
                count = safeAddQty(count, item.getQuantity());
            }
        }
        // v1.4.0 Slice 1 (#8 Helium P2-1)：落批次前前置校验整单累计金额上限，避免溢出产生无效班次/批次写操作
        int nextOrderTotal = safeAddAmount(nz(order.getTotalAmount()), amount);
        int nextGrouponTotal = setAmount > 0 ? safeAddAmount(nz(order.getGrouponAmount()), setAmount) : nz(order.getGrouponAmount());
        // 1.0.1 PM-Bug#4 + Helium P1-#3：在加上本轮新点金额前，清理该单实际应呼现金已归零的僵尸呼叫（含「旧轮已微信付清 + 在途未呼先付批次」场景），彻底防借尸还魂
        cashCallService.closeZeroDueCalls(order, userId);
        // 点单真做成了才按住班次；没班时自动开一班。这一轮记下属于哪一班、哪个营业日（出品的"本班"按这个数）
        BarShiftLock.Held held = shiftLock.hold("点单");
        LocalDateTime now = LocalDateTime.now();
        BarOrderBatchDO batch = new BarOrderBatchDO();
        batch.setOrderId(target);
        batch.setBatchNo(nextBatchNo(target));
        batch.setRemark(remark == null || remark.isBlank() ? null : remark.trim());
        batch.setItemCount(count);
        batch.setAmount(amount);
        // 下单就算交给吧台（2026-12-09 用户定，取消"待出品"）：普通后结一律记成已出品，吧台凭小票做、上。
        // 0.9.6 #4 prepay=true（点单直接点结账）：先付清再出票，未付清前 made=false、prepayPending=true，并按门店参数设超时取消截止时间。
        boolean isPrepay = prepay && !backfill;
        batch.setBackfill(backfill);
        batch.setSelfOrder(selfOrder);
        batch.setPrepayPending(isPrepay);
        batch.setPrepayCanceled(false);
        batch.setCashCalled(false);
        if (isPrepay) {
            int cancelMins = shopSettingService.unpaidCancelMinutes();
            batch.setPrepayExpireAt(cancelMins > 0 ? now.plusMinutes(cancelMins) : null);
            batch.setMade(false);
            batch.setMadeBy(null);
            batch.setMadeAt(null);
        } else {
            batch.setPrepayExpireAt(null);
            batch.setMade(true);
            batch.setMadeBy(userId);
            batch.setMadeAt(now);
        }
        batch.setOrderedBy(userId);
        batch.setOrderedAt(now);
        batch.setShiftId(held.id());
        batch.setBizDate(held.bizDate());
        batch.setRequestId(requestId);
        try {
            batchMapper.insert(batch);
        } catch (DuplicateKeyException e) {
            // 同一个编号同时在别的单上用：同一张单上的重试已经被锁单排好队，到不了这里
            throw exception(REQUEST_ID_REUSED);
        }
        // 按点的先后插（明细按编号排，界面上的顺序就是点的顺序）：单点的攒着一起插；
        // 碰到套餐，先插套餐那一行拿到编号，再插下面几杯（parent_id 指向它）
        List<BarOrderItemDO> pending = new ArrayList<>();
        List<BarOrderItemDO> insertedForSoldout = new ArrayList<>();
        List<BarOrderItemDO> insertedAllForPrint = new ArrayList<>();
        for (Entry entry : entries) {
            entry.row().setBatchId(batch.getId());
            if (crossFrom != null && !crossFrom.isBlank()) {
                entry.row().setCrossFrom(crossFrom);
                entry.row().setCrossNote(crossNote);
            }
            if (!entry.hasCups()) {
                pending.add(entry.row());
                insertedForSoldout.add(entry.row());
                insertedAllForPrint.add(entry.row());
                continue;
            }
            insertRows(pending);
            itemMapper.insert(entry.row());
            insertedAllForPrint.add(entry.row());
            // 店内商品套餐父行保留真实 skuId，自身估清同样纳入并发扣减（团购套餐 productId=0 无 skuId）
            if (!entry.isSet()) {
                insertedForSoldout.add(entry.row());
            }
            for (BarOrderItemDO cup : entry.cups()) {
                cup.setBatchId(batch.getId());
                cup.setParentId(entry.row().getId());
            }
            // Carbon P1-3 + Batch 4B：团购/店内套餐子杯行全部纳入并发估清扣减（按 sku_id ASC 原子锁防死锁超卖）
            List<BarOrderItemDO> cupCopy = new ArrayList<>(entry.cups());
            insertRows(new ArrayList<>(cupCopy));
            insertedForSoldout.addAll(cupCopy);
            insertedAllForPrint.addAll(cupCopy);
        }
        insertRows(pending);
        // 1.0.5 Batch 2：并发防超卖原子扣减（锁序 bar_order -> bar_sku_soldout ASC，补单 backfill 不扣今日实时估清）
        if (!backfill && !insertedForSoldout.isEmpty()) {
            soldoutService.deductForItemsInTx(target, insertedForSoldout);
        }
        // 这张单已经锁住了，直接在原来的总额上加；有套餐的，套餐部分一起加
        BarOrderDO update = new BarOrderDO();
        update.setId(target);
        update.setTotalAmount(nextOrderTotal);
        if (setAmount > 0) {
            update.setGrouponAmount(nextGrouponTotal);
        }
        orderMapper.updateById(update);
        // 内存里的 order 先同步好（合计、套餐部分），再喊"合计变了"：按分类打的折、满减这类预设优惠要跟着重算
        order.setTotalAmount(update.getTotalAmount());
        if (setAmount > 0) {
            order.setGrouponAmount(update.getGrouponAmount());
        }
        if (!skipAutoPromo) {
            totalNotifier.changed(order);
        }
        payService.syncAutoWipeInTx(order);
        // 单子收过钱：单点部分变多了，抵不满的代金券抵回去
        if (paidNet(order) > 0) {
            voucherFit.fit(order);
        }
        // 0.9.6 P1-3 + 1.0.0 Helium P0-#2：店员先付下单若已被定金覆盖则立释出票；客人自助扫码(selfOrder)严禁动用桌台定金免费自动出票
        if (isPrepay && !selfOrder) {
            payService.releasePrepayBatches(order);
        }
        // 1.3.0 Slice 6A：正常下单（非未付挂起且非反结账补记账）在事务提交后异步出出品单（按出品部门路由）+ 传菜单
        if (!isPrepay && !backfill) {
            printerService.dispatchOrderPlacedAfterCommit(order, batch, insertedAllForPrint);
        }
        return batch.getId();
    }

    /** 插几行明细，插完清空列表（空的不插） */
    void insertRows(List<BarOrderItemDO> rows) {
        if (rows.isEmpty()) {
            return;
        }
        itemMapper.insertBatch(rows);
        rows.clear();
    }

    /** 1.0.5 Batch 1/3：权威单品 SKU + 规格 + 做法单价试算（供下单 normalRow 与超额赠酒审批 submitOverGift 复用，统一口径防低价骗批） */
    public record NormalPreview(BarProductDO product, BarProductSkuDO sku, List<ChosenSpec> chosen,
                                BarRecipeService.ResolvedRecipes recipes, int basePrice, int unitPrice, String specText) {
    }

    public NormalPreview previewNormalItem(PlaceItem item, boolean selfOrder) {
        return previewNormalItem(item, selfOrder, false);
    }

    public NormalPreview previewNormalItem(PlaceItem item, boolean selfOrder, boolean allowNonSellable) {
        BarProductDO product = item == null || item.getProductId() == null ? null : productMapper.selectById(item.getProductId());
        if (product == null) {
            throw exception(PRODUCT_NOT_EXISTS);
        }
        if (Objects.equals(product.getStatus(), BarProductDO.STATUS_OFF) || Boolean.FALSE.equals(product.getAllowSale())) {
            throw exception(PRODUCT_NOT_ON_SALE, product.getName());
        }
        // 1.1.2 #8：分类级总闸门（收银台销售 / 扫码点单），AND 叠加不破坏单品开关
        BarCategoryDO cat = product.getCategoryId() == null ? null : categoryMapper.selectById(product.getCategoryId());
        if (cat != null && Boolean.FALSE.equals(cat.getAllowSale())) {
            throw exception(PRODUCT_NOT_ON_SALE, product.getName());
        }
        if (selfOrder && (Boolean.FALSE.equals(product.getAllowQrOrder()) || (cat != null && Boolean.FALSE.equals(cat.getAllowQrOrder())))) {
            throw exception(PRODUCT_NOT_FOR_QR, product.getName());
        }
        List<BarProductSkuDO> allSkus = productSkuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>()
                .eq(BarProductSkuDO::getProductId, product.getId())
                .orderByDesc(BarProductSkuDO::getIsDefault)
                .orderByAsc(BarProductSkuDO::getSort)
                .orderByAsc(BarProductSkuDO::getId));
        BarProductSkuDO pickedSku = null;
        if (item.getSkuId() != null) {
            pickedSku = allSkus.stream().filter(s -> item.getSkuId().equals(s.getId())).findFirst().orElse(null);
            if (pickedSku == null) {
                throw exception(PRODUCT_SKU_INVALID, product.getName() + " 规格不存在");
            }
            if (Objects.equals(pickedSku.getStatus(), BarProductSkuDO.STATUS_OFF)) {
                throw exception(PRODUCT_NOT_ON_SALE, product.getName() + "(" + pickedSku.getName() + ")");
            }
            if (!allowNonSellable && Boolean.FALSE.equals(pickedSku.getSellable())) {
                throw exception(PRODUCT_NOT_ON_SALE, product.getName() + "(" + pickedSku.getName() + "仅作存酒/赠送)");
            }
            BarSoldoutService.EffectiveState st = soldoutService.effectiveOfSku(pickedSku, product);
            if (st.isSoldOut()) {
                if (BarSoldoutService.REASON_WINDOW.equals(st.getReason())) {
                    throw exception(PRODUCT_SOLDOUT_WINDOW, product.getName() + "(" + pickedSku.getName() + ")", st.getWindowText());
                }
                throw exception(PRODUCT_NOT_ON_SALE, product.getName() + "(" + pickedSku.getName() + ")");
            }
        } else if (!allSkus.isEmpty()) {
            // 未传 skuId（老端/客人端简化入参）：普通点单只挑 sellable!=false 且未下架/未估清的首个 SKU；赠送可挑默认非售卖单位
            Map<Long, BarSoldoutService.EffectiveState> stMap = soldoutService.effectiveMap(allSkus, Map.of(product.getId(), product));
            BarSoldoutService.EffectiveState firstBlocked = null;
            for (BarProductSkuDO cand : allSkus) {
                if (Objects.equals(cand.getStatus(), BarProductSkuDO.STATUS_OFF)) continue;
                if (!allowNonSellable && Boolean.FALSE.equals(cand.getSellable())) continue;
                BarSoldoutService.EffectiveState st = stMap.getOrDefault(cand.getId(), BarSoldoutService.EffectiveState.NORMAL);
                if (!st.isSoldOut()) {
                    pickedSku = cand;
                    break;
                }
                if (firstBlocked == null) firstBlocked = st;
            }
            if (pickedSku == null) {
                if (firstBlocked != null && BarSoldoutService.REASON_WINDOW.equals(firstBlocked.getReason())) {
                    throw exception(PRODUCT_SOLDOUT_WINDOW, product.getName(), firstBlocked.getWindowText());
                }
                throw exception(PRODUCT_NOT_ON_SALE, product.getName());
            }
        } else if (product.getStatus() != BarProductDO.STATUS_ON_SALE) {
            throw exception(PRODUCT_NOT_ON_SALE, product.getName());
        }
        List<ChosenSpec> chosen = resolveSpecs(product, item.getSpecs());
        BarRecipeService.ResolvedRecipes recipes = recipeService.resolveForOrder(product, item.getRecipeOptionIds());
        int basePrice = pickedSku != null
                ? (pickedSku.getPrice() == null ? 0 : pickedSku.getPrice())
                : (product.getPrice() == null ? 0 : product.getPrice());
        int unitPrice = basePrice;
        for (ChosenSpec spec : chosen) {
            unitPrice = Math.addExact(unitPrice, spec.getPriceDelta());
        }
        unitPrice = Math.addExact(unitPrice, recipes.getExtraUnit());
        List<String> textParts = new ArrayList<>();
        boolean showSkuInSpec = pickedSku != null && pickedSku.getName() != null && !pickedSku.getName().isBlank()
                && (allSkus.size() > 1 || !"份".equals(pickedSku.getName()));
        if (showSkuInSpec) {
            textParts.add(pickedSku.getName());
        }
        String specJoin = chosen.stream().map(ChosenSpec::getOption).collect(Collectors.joining(" · "));
        if (!specJoin.isEmpty()) {
            textParts.add(specJoin);
        }
        if (recipes.getLabelText() != null && !recipes.getLabelText().isEmpty()) {
            textParts.add(recipes.getLabelText());
        }
        String fullSpecText = String.join(" · ", textParts);
        if (fullSpecText.length() > 200) {
            fullSpecText = fullSpecText.substring(0, 200);
        }
        return new NormalPreview(product, pickedSku, chosen, recipes, basePrice, unitPrice, fullSpecText);
    }

    /** 1.0.5 Batch 4B：普通单品返回单行；店内商品套餐（productType=1）展开为 kind=0+isCombo=true 父行与 kind=2 子杯 */
    Entry productOrComboEntry(PlaceItem item, Long orderId, Long userId, boolean selfOrder, boolean allowNonSellable,
                                      boolean backfill, Map<Long, Integer> batchQtyByProduct) {
        NormalPreview np = previewNormalItem(item, selfOrder, allowNonSellable);
        BarProductDO product = np.product();
        BarProductSkuDO pickedSku = np.sku();
        boolean isCombo = Objects.equals(product.getProductType(), BarProductDO.TYPE_COMBO);
        // 1.0.10 今日-3b + Helium P1-3：单品起点数校验（仅正常点单生效，赠酒/商品券/补单/套餐子项跳过；整单已点未退份数+本轮达标即放行，保住「+1再来一杯」）
        if (!isCombo && !allowNonSellable && !backfill && product.getMinQty() != null && product.getMinQty() > 1) {
            int orderedQty = batchQtyByProduct != null ? batchQtyByProduct.getOrDefault(product.getId(), item.getQuantity()) : item.getQuantity();
            if (orderedQty < product.getMinQty()) {
                int existingQty = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                                .eq(BarOrderItemDO::getOrderId, orderId)
                                .eq(BarOrderItemDO::getProductId, product.getId())
                                .eq(BarOrderItemDO::getKind, BarOrderItemDO.KIND_NORMAL))
                        .stream()
                        .mapToInt(it -> Math.max(0, (it.getQuantity() == null ? 0 : it.getQuantity())
                                - (it.getVoidQuantity() == null ? 0 : it.getVoidQuantity())))
                        .sum();
                if (orderedQty + existingQty < product.getMinQty()) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                            .invalidParamException(product.getName() + " 最低 " + product.getMinQty() + " 份起售");
                }
            }
        }
        BarComboService.ResolvedCombo resolved = isCombo
                ? comboService.resolveOrderCombo(product, item.getQuantity(), item.getComboPicks(), selfOrder)
                : null;
        BarOrderItemDO row = new BarOrderItemDO();
        row.setOrderId(orderId);
        row.setKind(BarOrderItemDO.KIND_NORMAL);
        row.setIsCombo(isCombo);
        row.setProductId(product.getId());
        if (pickedSku != null) {
            row.setSkuId(pickedSku.getId());
            row.setSkuName(pickedSku.getName());
            row.setUnitRatio(pickedSku.getUnitRatio() != null && pickedSku.getUnitRatio() >= 1 ? pickedSku.getUnitRatio() : 1);
        } else {
            row.setUnitRatio(1);
        }
        row.setProductName(product.getName());
        row.setPicUrl(product.getPicUrl());
        row.setSpecs(isCombo ? List.of() : np.chosen());
        row.setSpecText(isCombo ? resolved.getSpecText() : np.specText());
        row.setOrigUnitPrice(np.basePrice());
        row.setMemberUnitPrice(pickedSku != null && pickedSku.getMemberPrice() != null && pickedSku.getMemberPrice() > 0
                ? pickedSku.getMemberPrice() : null);
        row.setRecipeExtraUnit(isCombo ? 0 : np.recipes().getExtraUnit());
        row.setRecipeSnapshot(isCombo || np.recipes().getSnaps().isEmpty() ? null
                : cn.hutool.json.JSONUtil.toJsonStr(np.recipes().getSnaps()));
        row.setComboSnapshot(isCombo ? resolved.getSnapshotJson() : null);
        int unitPrice = isCombo ? np.basePrice() : np.unitPrice();
        row.setUnitPrice(unitPrice);
        row.setQuantity(item.getQuantity());
        row.setVoidQuantity(0);
        row.setGiftQuantity(0);
        row.setAmount(safeLineAmount(unitPrice, item.getQuantity()));
        row.setMemberPriceOff(0);
        row.setOrderedBy(userId);
        row.setStationId(product.getStationId() != null ? product.getStationId() : BarProductDO.STATION_BAR);
        row.setCountMinSpend(!Boolean.FALSE.equals(product.getCountMinSpend()));
        row.setCountOrderPerf(!Boolean.FALSE.equals(product.getCountOrderPerf()));
        row.setCountMktPerf(product.getCountMktPerf() != null ? product.getCountMktPerf() : !Boolean.FALSE.equals(product.getCommissionable()));
        row.setMemberPayPolicy(product.getMemberPayPolicy() != null ? product.getMemberPayPolicy() : BarOrderItemDO.MEMBER_PAY_ALL);
        // 1.1.2 #10：促销员点单归属与提成规则不可变快照（仅非客人自助点单生效，严格校验同租户与白名单）
        if (!selfOrder && item.getPromoterId() != null) {
            if (!Boolean.TRUE.equals(product.getIsPromoItem())) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                        .invalidParamException("商品「" + product.getName() + "」未开启促销品设置");
            }
            Long pid = item.getPromoterId();
            boolean validStaff = staffService.getUserList().stream()
                    .anyMatch(u -> pid.equals(u.getId()) && cn.iocoder.yudao.framework.common.enums.CommonStatusEnum.ENABLE.getStatus().equals(u.getStatus()));
            if (!validStaff) {
                throw exception(ORDER_STAFF_INVALID);
            }
            List<Long> allowedPromoters = product.getPromoStaffIds();
            if (allowedPromoters != null && !allowedPromoters.isEmpty() && !allowedPromoters.contains(pid)) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                        .invalidParamException("该员工不在商品「" + product.getName() + "」指定促销员名单内");
            }
            int pMode = product.getPromoCommMode() != null ? product.getPromoCommMode() : 0;
            int pAmt = product.getPromoCommAmount() != null ? Math.max(0, product.getPromoCommAmount()) : 0;
            int pRate = product.getPromoCommRateBp() != null ? Math.max(0, product.getPromoCommRateBp()) : 0;
            row.setPromoterId(pid);
            row.setPromoterName(staffNameService.getNickname(pid));
            row.setPromoCommMode(pMode);
            row.setPromoCommAmount((pMode == 1 || pMode == 3) ? pAmt : 0);
            row.setPromoCommRateBp((pMode == 2 || pMode == 3) ? pRate : 0);
        }

        if (!isCombo) {
            return new Entry(row, List.of());
        }
        List<BarOrderItemDO> cups = new ArrayList<>(resolved.getChildren().size());
        for (BarComboService.ResolvedChild rc : resolved.getChildren()) {
            BarOrderItemDO cup = new BarOrderItemDO();
            cup.setOrderId(orderId);
            cup.setKind(BarOrderItemDO.KIND_IN_SET);
            cup.setIsCombo(false);
            cup.setProductId(rc.getProductId());
            cup.setSkuId(rc.getSkuId());
            cup.setSkuName(rc.getSkuName());
            cup.setUnitRatio(rc.getUnitRatio() != null && rc.getUnitRatio() >= 1 ? rc.getUnitRatio() : 1);
            cup.setProductName(rc.getProductName());
            cup.setPicUrl(rc.getPicUrl());
            cup.setSpecText(rc.getSkuName() != null && !"份".equals(rc.getSkuName()) ? rc.getSkuName() : "");
            cup.setSpecs(List.of());
            cup.setUnitPrice(0);
            cup.setOrigUnitPrice(0);
            cup.setRecipeExtraUnit(0);
            cup.setQuantity(safeMulQty(rc.getSetQty(), item.getQuantity()));
            cup.setSetQty(rc.getSetQty());
            cup.setVoidQuantity(0);
            cup.setVoidMadeQuantity(0);
            cup.setVoidGiftQuantity(0);
            cup.setGiftQuantity(0);
            cup.setAmount(0);
            cup.setPromoOff(0);
            cup.setMemberPriceOff(0);
            cup.setOrderedBy(userId);
            cup.setStationId(rc.getStationId());
            cup.setCountMinSpend(false);
            cup.setCountOrderPerf(false);
            cup.setCountMktPerf(false);
            cup.setMemberPayPolicy(BarOrderItemDO.MEMBER_PAY_ALL);
            cups.add(cup);
        }
        return new Entry(row, cups);
    }

    /**
     * 一份团购套餐拼成几行：套餐那一行（带钱）和下面几杯（不带钱）。规矩见类开头。
     * 只直接读团购项目和酒单（不经过 BarGrouponService）；products 是这一次下单已经查过的酒，省得重复查
     */
    Entry setEntry(PlaceItem item, Long orderId, Long userId, Map<Long, BarProductDO> products) {
        BarGrouponDO groupon = grouponMapper.selectById(item.getGrouponId());
        if (groupon == null) {
            throw exception(GROUPON_NOT_EXISTS);
        }
        if (!Boolean.TRUE.equals(groupon.getEnabled())) {
            throw exception(GROUPON_DISABLED, groupon.getName());
        }
        if (!Integer.valueOf(BarGrouponDO.TYPE_SET).equals(groupon.getType())) {
            throw exception(GROUPON_PICK_INVALID, groupon.getName() + " 是代金券，结账时用");
        }
        List<BarGrouponDO.Line> lines = groupon.getContents() == null ? List.of() : groupon.getContents();
        if (lines.isEmpty() || groupon.getPrice() == null || groupon.getPrice() <= 0
                || lines.stream().anyMatch(l -> l == null || l.getQty() == null || l.getQty() < 1 || CollUtil.isEmpty(l.getProductIds()))) {
            throw exception(GROUPON_PICK_INVALID, groupon.getName() + " 的内容不对，先在后台改套餐");
        }
        // 任选的组挑了哪几杯：按组归好，挑的酒要在这一组里
        Map<Integer, List<Pick>> picksByLine = new HashMap<>();
        if (item.getPicks() != null) {
            for (Pick pick : item.getPicks()) {
                Integer at = pick == null ? null : pick.getLine();
                if (at == null || at < 0 || at >= lines.size() || !isChoice(lines.get(at))) {
                    throw exception(GROUPON_PICK_INVALID, "挑的组不对，刷新后再点");
                }
                if (pick.getProductId() == null || pick.getQuantity() == null || pick.getQuantity() < 1) {
                    throw exception(GROUPON_PICK_INVALID, "任选的杯数不对");
                }
                if (!lines.get(at).getProductIds().contains(pick.getProductId())) {
                    BarProductDO other = product(pick.getProductId(), products);
                    throw exception(GROUPON_PICK_INVALID, (other == null ? "这款酒" : other.getName()) + "不在这一组里");
                }
                picksByLine.computeIfAbsent(at, k -> new ArrayList<>()).add(pick);
            }
        }
        // 每一组的杯：固定的照套餐里存的规格；任选的照挑的，按默认规格。同一款酒、同一个规格合成一行，set_qty 相加。
        // labels 是每一杯在内容摘要里怎么写：酒名，套餐里指定了规格的后面跟规格（"麦卡伦 12 年 整瓶"）
        Map<String, BarOrderItemDO> cups = new LinkedHashMap<>();
        Map<String, String> labels = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            BarGrouponDO.Line line = lines.get(i);
            if (!isChoice(line)) {
                BarProductDO product = requireSetProduct(line.getProductIds().get(0), savedName(line, 0), products);
                String fixedSpecs = line.getSpecs() == null ? "" : line.getSpecs().stream()
                        .filter(s -> s != null && s.getOption() != null).map(s -> " " + s.getOption()).collect(Collectors.joining());
                addCup(cups, labels, product, resolveSetSpecs(product, line.getSpecs()), product.getName() + fixedSpecs, line.getQty());
                continue;
            }
            List<Pick> picks = picksByLine.getOrDefault(i, List.of());
            int picked = 0;
            for (Pick pick : picks) {
                picked = Math.addExact(picked, pick.getQuantity());
            }
            if (picked < line.getQty()) {
                throw exception(GROUPON_PICK_INVALID, "任选还差 " + (line.getQty() - picked) + " 杯");
            }
            if (picked > line.getQty()) {
                throw exception(GROUPON_PICK_INVALID, "任选只能挑 " + line.getQty() + " 杯");
            }
            for (Pick pick : picks) {
                int at = line.getProductIds().indexOf(pick.getProductId());
                BarProductDO product = requireSetProduct(pick.getProductId(), savedName(line, at), products);
                addCup(cups, labels, product, resolveSetSpecs(product, null), product.getName(), pick.getQuantity());
            }
        }
        int sets = item.getQuantity();
        BarOrderItemDO row = new BarOrderItemDO();
        row.setOrderId(orderId);
        row.setKind(BarOrderItemDO.KIND_SET);
        row.setGrouponId(groupon.getId());
        row.setGrouponPlatform(groupon.getPlatform());
        row.setProductId(0L);
        row.setProductName(groupon.getName());
        row.setSpecs(new ArrayList<>());
        row.setSpecText(contentText(cups, labels));
        // 价钱只认团购项目上的团购价，下单时抄下来
        row.setUnitPrice(groupon.getPrice());
        row.setQuantity(sets);
        row.setVoidQuantity(0);
        row.setGiftQuantity(0);
        row.setAmount(safeLineAmount(groupon.getPrice(), sets));
        row.setOrderedBy(userId);
        List<BarOrderItemDO> cupRows = new ArrayList<>(cups.values());
        for (BarOrderItemDO cup : cupRows) {
            cup.setOrderId(orderId);
            cup.setQuantity(safeMulQty(cup.getSetQty(), sets));
            cup.setOrderedBy(userId);
        }
        return new Entry(row, cupRows);
    }

    /** 这一组是不是任选：几款酒就是任选，一款就是固定的 */
    private static boolean isChoice(BarGrouponDO.Line line) {
        return line.getProductIds() != null && line.getProductIds().size() > 1;
    }

    /** 套餐里存的酒名（保存套餐时抄下的）；找不到写"这款酒" */
    private static String savedName(BarGrouponDO.Line line, int at) {
        List<String> names = line.getNames();
        return names != null && at >= 0 && at < names.size() && names.get(at) != null ? names.get(at) : "这款酒";
    }

    /** 套餐里的一款酒：要还在酒单上（删了报"已经不在酒单上了"，用套餐里存的名字说）、在售（沽清、下架的，整份套餐点不了） */
    private BarProductDO requireSetProduct(Long productId, String savedName, Map<Long, BarProductDO> products) {
        BarProductDO product = product(productId, products);
        if (product == null) {
            throw exception(GROUPON_PRODUCT_GONE, savedName);
        }
        if (Objects.equals(product.getProductType(), BarProductDO.TYPE_COMBO)) {
            throw exception(COMBO_NESTING_FORBIDDEN);
        }
        BarCategoryDO setCat = product.getCategoryId() == null ? null : categoryMapper.selectById(product.getCategoryId());
        if (soldoutService.effectiveProductStatus(product) != BarProductDO.STATUS_ON_SALE
                || Boolean.FALSE.equals(product.getAllowSale())
                || (setCat != null && Boolean.FALSE.equals(setCat.getAllowSale()))) {
            throw exception(PRODUCT_NOT_ON_SALE, product.getName());
        }
        return product;
    }

    /** 按编号取一款酒（本店的，删了的取不到），这一次下单里查过的直接用 */
    private BarProductDO product(Long productId, Map<Long, BarProductDO> cache) {
        if (productId == null) {
            return null;
        }
        BarProductDO product = cache.get(productId);
        if (product == null) {
            product = productMapper.selectById(productId);
            if (product != null) {
                cache.put(productId, product);
            }
        }
        return product;
    }

    /**
     * 套餐里一杯的规格：fixed 是固定的那一组在套餐里指定的规格，指定了的照它（酒单上已经没有这个规格了报 GROUPON_SPEC_GONE）；
     * 没指定的组（任选的组全都没指定）取第一个不加价的选项，没有不加价的就取第一个。加价一律不收，记成 0
     */
    private static List<ChosenSpec> resolveSetSpecs(BarProductDO product, List<BarGrouponDO.SpecPick> fixed) {
        Map<String, String> wanted = new LinkedHashMap<>();
        if (fixed != null) {
            for (BarGrouponDO.SpecPick pick : fixed) {
                if (pick != null && pick.getGroup() != null && pick.getOption() != null) {
                    wanted.putIfAbsent(pick.getGroup(), pick.getOption());
                }
            }
        }
        List<ChosenSpec> chosen = new ArrayList<>();
        if (product.getSpecs() != null) {
            for (BarProductDO.SpecGroup group : product.getSpecs()) {
                if (CollUtil.isEmpty(group.getOptions())) {
                    continue;
                }
                String want = wanted.remove(group.getName());
                BarProductDO.SpecOption option = want != null
                        ? group.getOptions().stream().filter(o -> want.equals(o.getName())).findFirst()
                                .orElseThrow(() -> exception(GROUPON_SPEC_GONE, product.getName(), want))
                        : group.getOptions().stream().filter(o -> o.getPriceDelta() == null || o.getPriceDelta() == 0).findFirst()
                                .orElse(group.getOptions().get(0));
                ChosenSpec spec = new ChosenSpec();
                spec.setGroup(group.getName());
                spec.setOption(option.getName());
                spec.setPriceDelta(0);
                chosen.add(spec);
            }
        }
        if (!wanted.isEmpty()) {
            // 指定的那一组，酒单上这款酒已经没有了
            throw exception(GROUPON_SPEC_GONE, product.getName(), wanted.values().iterator().next());
        }
        return chosen;
    }

    /**
     * 加一杯到套餐的杯里：同一款酒、同一个规格的合成一行，set_qty（每份几杯）相加。
     * label 是这一杯在内容摘要里怎么写，合成一行的用先加进来的那个
     */
    private void addCup(Map<String, BarOrderItemDO> cups, Map<String, String> labels, BarProductDO product,
                        List<ChosenSpec> specs, String label, int qty) {
        String key = product.getId() + specs.stream().map(s -> "|" + s.getGroup() + "=" + s.getOption()).collect(Collectors.joining());
        labels.putIfAbsent(key, label);
        BarOrderItemDO cup = cups.computeIfAbsent(key, k -> {
            BarOrderItemDO c = new BarOrderItemDO();
            c.setKind(BarOrderItemDO.KIND_IN_SET);
            c.setProductId(product.getId());
            // Carbon P1-3：为套餐子杯解析默认可售 SKU，供并发估清校验与扣减
            List<BarProductSkuDO> pSkus = productSkuMapper.selectList(new LambdaQueryWrapperX<BarProductSkuDO>()
                    .eq(BarProductSkuDO::getProductId, product.getId())
                    .ne(BarProductSkuDO::getStatus, BarProductSkuDO.STATUS_OFF)
                    .orderByDesc(BarProductSkuDO::getIsDefault)
                    .orderByAsc(BarProductSkuDO::getSort)
                    .orderByAsc(BarProductSkuDO::getId));
            BarProductSkuDO pickedSetSku = null;
            if (!pSkus.isEmpty()) {
                Map<Long, BarSoldoutService.EffectiveState> stMap = soldoutService.effectiveMap(pSkus, Map.of(product.getId(), product));
                BarProductSkuDO avail = pSkus.stream()
                        .filter(s -> !stMap.getOrDefault(s.getId(), BarSoldoutService.EffectiveState.NORMAL).isSoldOut())
                        .findFirst().orElse(pSkus.get(0));
                pickedSetSku = avail;
                c.setSkuId(avail.getId());
                c.setSkuName(avail.getName());
                c.setUnitRatio(avail.getUnitRatio() != null && avail.getUnitRatio() >= 1 ? avail.getUnitRatio() : 1);
            } else {
                c.setUnitRatio(1);
            }
            c.setProductName(product.getName());
            c.setPicUrl(product.getPicUrl());
            c.setSpecs(specs);
            String joinedSpecs = specs.stream().map(ChosenSpec::getOption).collect(Collectors.joining(" · "));
            // 1.1.4 P2-3：团购子杯若回退到多倍换算 SKU（如打/件），specText 补入规格名防与无规格单品混用 DrinkKey
            if (pickedSetSku != null && pickedSetSku.getUnitRatio() != null && pickedSetSku.getUnitRatio() > 1
                    && pickedSetSku.getName() != null && !pickedSetSku.getName().isBlank() && !"份".equals(pickedSetSku.getName())) {
                c.setSpecText(joinedSpecs.isEmpty() ? pickedSetSku.getName() : pickedSetSku.getName() + " · " + joinedSpecs);
            } else {
                c.setSpecText(joinedSpecs);
            }
            c.setUnitPrice(0);
            c.setVoidQuantity(0);
            c.setGiftQuantity(0);
            c.setAmount(0);
            c.setSetQty(0);
            c.setStationId(product.getStationId() != null ? product.getStationId() : BarProductDO.STATION_BAR);
            return c;
        });
        cup.setSetQty(Math.addExact(cup.getSetQty(), qty));
    }

    /**
     * 套餐那一行的内容摘要（抄在它的规格那一栏），写的是这一份实际有哪几杯（任选的写挑中的）：
     * "金汤力 · 莫吉托 × 2 · 盐烤坚果""麦卡伦 12 年 整瓶 · 古典"。太长的截到 200 个字
     */
    private static String contentText(Map<String, BarOrderItemDO> cups, Map<String, String> labels) {
        String text = cups.entrySet().stream().map(e -> {
            String label = labels.getOrDefault(e.getKey(), e.getValue().getProductName());
            return e.getValue().getSetQty() > 1 ? label + " × " + e.getValue().getSetQty() : label;
        }).collect(Collectors.joining(" · "));
        if (text.codePointCount(0, text.length()) <= SPEC_TEXT_MAX) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, SPEC_TEXT_MAX - 1)) + "…";
    }

    /**
     * 已结清还占着桌的单再点：旧单清台（清台人是我），在这张桌接一张新单（人数照旧单，开台人是我）。
     * 调用前旧单已经锁住。旧单那一项是这个事务刚清掉的，新单插得进；别人要接新单得先锁旧单，到时它已经不占桌了。
     */
    private BarOrderDO takeOver(BarOrderDO old, Long userId) {
        BarTableDO table = requireUsableTable(old.getTableId());
        Long prevOpenKey = old.getOpenKey();
        int prevSubNo = nz(old.getSubNo());
        Long prevSitId = old.getSitId();
        clearTable(old.getId(), userId, false, false);
        BarOrderDO order = newOrder(table, old.getGuests());
        // 6.2：客人还是那一桌，负责员工、熟客照旧；1.0.1 PM-Bug#3：同步继承拼台组 sitId / subNo / openKey，防止已结留桌加单后断组导致复台误生 -复1 或拼台子单撞主位
        order.setStaffId(old.getStaffId());
        order.setCustomerTail(old.getCustomerTail());
        order.setCustomerName(old.getCustomerName());
        // 1.5.3：-复N 临时桌续点新单独立建组，不继承原物理桌拼台 sitId；原物理桌（含拼台）保持继承
        order.setSitId(Boolean.TRUE.equals(table.getTempReopen()) ? null : prevSitId);
        if (prevSubNo > 0) {
            order.setSubNo(prevSubNo);
            order.setOpenKey(prevOpenKey != null ? prevOpenKey : (table.getId() + prevSubNo * SUB_KEY_BASE));
        }
        // 1.5.0 #13（K7 / P0-13 / Helium P0-2 & P1-4 / Carbon P1-1）：
        // 1) 普通搭台子单（prevSubNo > 0 且 old.perfThresholdFen <= 0）续点仍置 0；
        // 2) 主单或已继承主位门槛的留守子单（oldThreshold > 0）续点时，仅扣除已实结（非签单未回款）且结清快照受门槛约束的前单净消费，
        //    确保已豁免子单晋升后不把原已计提消费重复抵扣主桌门槛、未回款签单不提前透支门槛抵扣。
        int oldThreshold = Math.max(0, nz(old.getPerfThresholdFen()));
        if (prevSubNo > 0 && oldThreshold <= 0) {
            order.setPerfThresholdFen(0);
            order.setPerfThresholdMkt(true);
            order.setPerfThresholdWaiter(true);
        } else {
            int oldNet = 0;
            if (oldThreshold > 0) {
                BarOrderSettleDO oldSettle = settleService.latestSettle(old.getId());
                if (oldSettle != null
                        && !Boolean.TRUE.equals(oldSettle.getCreditPending())
                        && nz(oldSettle.getPerfThresholdFen()) > 0) {
                    List<BarRefundDO> afterRefs = refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                            .eq(BarRefundDO::getOrderId, old.getId())
                            .eq(BarRefundDO::getAfterSettle, true));
                    long refSum = 0L;
                    for (BarRefundDO r : afterRefs) {
                        if (r.getSettleId() == null || Objects.equals(r.getSettleId(), oldSettle.getId())) {
                            refSum += Math.max(0, nz(r.getAmount()));
                        }
                    }
                    long net = (long) nz(oldSettle.getPayAmount()) - Math.max(0, nz(oldSettle.getMinDiff())) - refSum;
                    oldNet = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, net));
                }
            }
            order.setPerfThresholdFen(Math.max(0, oldThreshold - oldNet));
            order.setPerfThresholdMkt(!Boolean.FALSE.equals(old.getPerfThresholdMkt()));
            order.setPerfThresholdWaiter(!Boolean.FALSE.equals(old.getPerfThresholdWaiter()));
        }
        // 低消是这一桌客人的：旧单结的时候已经按它算过了，接出来的新单不再带
        try {
            orderMapper.insert(order);
        } catch (DuplicateKeyException e) {
            throw exception(ORDER_TABLE_CHANGED, table.getNo());
        }
        // 记下旧单接到了哪张新单：客人还坐着，旧单上没出品的几轮跟着新单留在待办里（见 pendingOwners）
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, old.getId())
                .set(BarOrderDO::getNextOrderId, order.getId()));
        return order;
    }

    /**
     * 上一次用这个编号下的那一轮，跟这一次是不是同一件事：同一张单（或者上一次在这张已结清的桌上接的新单）、同样的酒和套餐、同样的份数。
     * 套餐比的是哪个团购项目、几份（套餐里的杯不比）
     */
    /** 1.0.13-rc2 P1-1：供 BarMemberCouponService 幂等重放时复用同一份商品/做法/可选套餐换品指纹比对 */
    boolean matchesCouponPlaceBatch(BarOrderBatchDO done, BarOrderDO order, List<PlaceItem> items) {
        return samePlace(done, order, items, false);
    }

    private boolean samePlace(BarOrderBatchDO done, BarOrderDO order, List<PlaceItem> items, boolean backfill) {
        if (Boolean.TRUE.equals(done.getBackfill()) != backfill) {
            return false;
        }
        if (!done.getOrderId().equals(order.getId())) {
            BarOrderDO placed = orderMapper.selectById(done.getOrderId());
            if (placed == null || order.getStatus() != BarOrderDO.STATUS_PAID || !Objects.equals(placed.getTableId(), order.getTableId())) {
                return false;
            }
        }
        List<BarOrderItemDO> doneItems = itemMapper.selectList(BarOrderItemDO::getBatchId, done.getId()).stream()
                .filter(i -> BarOrderItemDO.kindOf(i.getKind()) != BarOrderItemDO.KIND_IN_SET)
                .toList();
        boolean anyWantSku = items.stream().anyMatch(i -> i.getGrouponId() == null && i.getSkuId() != null);
        // 逐行归一化做法指纹：无论传 null（暗场默认项）、[] 还是明确 optionIds 均与已落库快照严格对齐，
        // 彻底消除“同批混点 null+自选合法重试误报错”与“先传做法后传 null 复用 requestId 静默吞单”双向缺陷
        Set<Long> nullRecipePids = items.stream()
                .filter(i -> i.getGrouponId() == null && i.getRecipeOptionIds() == null && i.getProductId() != null)
                .map(PlaceItem::getProductId).collect(Collectors.toSet());
        Map<Long, List<BarRecipeService.RecipeGroupVO>> groupsForCompare = nullRecipePids.isEmpty()
                ? Map.of() : recipeService.mapGroupsByProductIds(nullRecipePids);
        List<String> want = new ArrayList<>(items.size());
        for (PlaceItem i : items) {
            if (i.getGrouponId() != null) {
                want.add("g" + i.getGrouponId() + "x" + i.getQuantity());
                continue;
            }
            List<Long> canon = BarRecipeService.canonicalOptionIdsForCompare(groupsForCompare, i.getProductId(), i.getRecipeOptionIds());
            if (canon == null) {
                return false;
            }
            String base = anyWantSku
                    ? "p" + i.getProductId() + "s" + (i.getSkuId() == null ? "0" : i.getSkuId()) + "x" + i.getQuantity()
                    : "p" + i.getProductId() + "x" + i.getQuantity();
            String rSig = canon.stream().map(String::valueOf).collect(Collectors.joining(","));
            String cSig = comboService.canonicalPicksSigForCompare(i.getProductId(), i.getComboPicks());
            if (cSig == null) {
                return false;
            }
            String prSig = i.getPromoterId() == null ? "0" : String.valueOf(i.getPromoterId());
            want.add(base + "r[" + rSig + "]c[" + cSig + "]pr[" + prSig + "]");
        }
        Collections.sort(want);
        List<String> had = doneItems.stream()
                .map(i -> {
                    if (BarOrderItemDO.kindOf(i.getKind()) == BarOrderItemDO.KIND_SET) {
                        return "g" + i.getGrouponId() + "x" + i.getQuantity();
                    }
                    String base = anyWantSku
                            ? "p" + i.getProductId() + "s" + (i.getSkuId() == null ? "0" : i.getSkuId()) + "x" + i.getQuantity()
                            : "p" + i.getProductId() + "x" + i.getQuantity();
                    String rSig = BarRecipeService.parseSnapshot(i.getRecipeSnapshot()).stream()
                            .map(BarRecipeService.RecipeSnap::getOptionId).filter(Objects::nonNull)
                            .distinct().sorted().map(String::valueOf).collect(Collectors.joining(","));
                    String cSig = BarOrderItemDO.isCombo(i) ? BarComboService.snapshotSwapSig(i.getComboSnapshot()) : "";
                    String prSig = i.getPromoterId() == null ? "0" : String.valueOf(i.getPromoterId());
                    return base + "r[" + rSig + "]c[" + cSig + "]pr[" + prSig + "]";
                })
                .sorted().toList();
        return want.equals(had);
    }

    /** 把前端选的规格对一遍：每一组只能选酒单上有的选项；没选的组按第一个选项算 */
    private List<ChosenSpec> resolveSpecs(BarProductDO product, List<SpecInput> inputs) {
        Map<String, String> wanted = new LinkedHashMap<>();
        if (inputs != null) {
            for (SpecInput input : inputs) {
                if (input.getGroup() == null || input.getOption() == null || wanted.put(input.getGroup(), input.getOption()) != null) {
                    throw exception(SPEC_INVALID, product.getName(), String.valueOf(input.getGroup()));
                }
            }
        }
        List<ChosenSpec> chosen = new ArrayList<>();
        if (product.getSpecs() != null) {
            for (BarProductDO.SpecGroup group : product.getSpecs()) {
                if (CollUtil.isEmpty(group.getOptions())) {
                    continue;
                }
                String want = wanted.remove(group.getName());
                BarProductDO.SpecOption option = want == null ? group.getOptions().get(0)
                        : group.getOptions().stream().filter(o -> want.equals(o.getName())).findFirst()
                        .orElseThrow(() -> exception(SPEC_INVALID, product.getName(), want));
                ChosenSpec spec = new ChosenSpec();
                spec.setGroup(group.getName());
                spec.setOption(option.getName());
                spec.setPriceDelta(option.getPriceDelta() == null ? 0 : option.getPriceDelta());
                chosen.add(spec);
            }
        }
        if (!wanted.isEmpty()) {
            throw exception(SPEC_INVALID, product.getName(), wanted.keySet().iterator().next());
        }
        return chosen;
    }

    private int nextBatchNo(Long orderId) {
        return batchMapper.selectList(BarOrderBatchDO::getOrderId, orderId).stream()
                .mapToInt(BarOrderBatchDO::getBatchNo).max().orElse(0) + 1;
    }

    // ========== 出品 ==========

    /**
     * 这一轮出品了。已结清没清台的桌照样能出品（先付后喝的店常见）。不碰班次。
     * 先锁单再改（整改 D）：先在事务外面查出这一轮是哪张单，事务里先锁这张单（不限状态），锁住之后再读一遍这一轮：
     * 它的单号跟锁住的不一样（刚好被并到别的单上）报"刚并了台，刷新后再点"（BATCH_MOVED）。
     * 这样退单锁住单子以后读到的"出没出品"一定是对的（出品后退照数据算，见 BarAdjustService）
     */
    public void markBatchMade(Long batchId) {
        BarOrderBatchDO found = batchId == null ? null : batchMapper.selectById(batchId);
        if (found == null) {
            throw exception(BATCH_NOT_EXISTS);
        }
        if (Boolean.TRUE.equals(found.getMade())) {
            return;
        }
        Long orderId = found.getOrderId();
        transactionTemplate.executeWithoutResult(tx -> {
            // 锁单是第一件事
            lockOrder(orderId);
            BarOrderBatchDO batch = batchMapper.selectById(batchId);
            if (batch == null) {
                throw exception(BATCH_NOT_EXISTS);
            }
            if (!orderId.equals(batch.getOrderId())) {
                throw exception(BATCH_MOVED);
            }
            if (Boolean.TRUE.equals(batch.getMade())) {
                return;
            }
            if (Boolean.TRUE.equals(batch.getPrepayPending()) || Boolean.TRUE.equals(batch.getPrepayCanceled())) {
                throw exception(PREPAY_CANCEL_INVALID);
            }
            BarOrderBatchDO update = new BarOrderBatchDO();
            update.setId(batchId);
            update.setMade(true);
            update.setMadeBy(SecurityFrameworkUtils.getLoginUserId());
            update.setMadeAt(LocalDateTime.now());
            batchMapper.updateById(update);
        });
    }

    /**
     * 吧台待办：还占着桌的单上没出品的轮次，早下的在前（规矩见类开头"待办"）。整轮都退掉了的不算。
     * 回的 tables 是每一轮该写哪张桌：键是这一轮所在的单，值是现在占着桌的那张单（接过新单的旧单写新单的桌号）
     */
    public PendingBatches getPendingBatches() {
        List<BarOrderDO> heads = new ArrayList<>(orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .isNotNull(BarOrderDO::getOpenKey)));
        // 1.0.14：已付或进行中的近期吧台直点单（table_id=0, open_key=NULL）也纳入吧台待办，防止未出品直点单隐身
        List<BarOrderDO> quicks = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getTableId, BarOrderDO.QUICK_TABLE_ID)
                .in(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN, BarOrderDO.STATUS_PAID)
                .ge(BarOrderDO::getOpenedAt, LocalDateTime.now().minusDays(2)));
        Map<Long, BarOrderDO> owners = pendingOwners(heads);
        for (BarOrderDO qo : quicks) {
            owners.putIfAbsent(qo.getId(), qo);
        }
        return new PendingBatches(pendingBatchesOf(owners.keySet()), owners);
    }

    /**
     * 这几张单各有几轮待出品（桌台格子、老板待办"待出品 N 桌"、清台前"N 轮待出品 · 确认清台"用）：
     * 占着桌的单算它自己的，加上一层层接到它的旧单上的；不占桌的（清了台、反结账中不占桌的）一律是 0，不在结果里。键是订单编号
     */
    public Map<Long, Integer> pendingCounts(Collection<BarOrderDO> orders) {
        Map<Long, BarOrderDO> owners = pendingOwners(orders);
        Map<Long, Integer> counts = new HashMap<>();
        for (BarOrderBatchDO batch : pendingBatchesOf(owners.keySet())) {
            counts.merge(owners.get(batch.getOrderId()).getId(), 1, Integer::sum);
        }
        return counts;
    }

    /**
     * 待办算哪几张单上的轮次：heads 里还占着桌的单（open_key 不空），加上一层层接到它们的旧单
     * （已结清没清台的桌上再点接了新单，旧单的 next_order_id 指着新单；新单后来被并走的，顺着 merged_into 接着找）。
     * 回：键是这几张单的编号，值是现在占着桌的那一张。heads 里不占桌的不算
     */
    private Map<Long, BarOrderDO> pendingOwners(Collection<BarOrderDO> heads) {
        Map<Long, BarOrderDO> owners = new HashMap<>();
        for (BarOrderDO head : heads) {
            if (head != null && head.getOpenKey() != null) {
                owners.put(head.getId(), head);
            }
        }
        Map<Long, BarOrderDO> frontier = new HashMap<>(owners);
        // 接几层就找几层；最多找 20 层（防万一数据成了环）
        for (int depth = 0; depth < 20 && !frontier.isEmpty(); depth++) {
            Set<Long> ids = frontier.keySet();
            List<BarOrderDO> before = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                    .select(BarOrderDO::getId, BarOrderDO::getStatus, BarOrderDO::getNextOrderId, BarOrderDO::getMergedInto)
                    .and(w -> w.in(BarOrderDO::getNextOrderId, ids)
                            .or(o -> o.eq(BarOrderDO::getStatus, BarOrderDO.STATUS_MERGED).in(BarOrderDO::getMergedInto, ids))));
            Map<Long, BarOrderDO> next = new HashMap<>();
            for (BarOrderDO old : before) {
                if (owners.containsKey(old.getId())) {
                    continue;
                }
                BarOrderDO head = old.getNextOrderId() != null && frontier.containsKey(old.getNextOrderId())
                        ? frontier.get(old.getNextOrderId()) : frontier.get(old.getMergedInto());
                if (head != null) {
                    owners.put(old.getId(), head);
                    next.put(old.getId(), head);
                }
            }
            frontier = next;
        }
        return owners;
    }

    /** 这几张单上没出品的轮次（整轮退掉了的不算；0.9.6 #4 未付先付单与已取消先付单也不进待出品），早下的在前 */
    private List<BarOrderBatchDO> pendingBatchesOf(Collection<Long> orderIds) {
        if (CollUtil.isEmpty(orderIds)) {
            return new ArrayList<>();
        }
        return batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                .in(BarOrderBatchDO::getOrderId, orderIds)
                .eq(BarOrderBatchDO::getMade, false)
                .gt(BarOrderBatchDO::getItemCount, 0)
                .orderByAsc(BarOrderBatchDO::getOrderedAt).orderByAsc(BarOrderBatchDO::getId))
                .stream()
                .filter(b -> !Boolean.TRUE.equals(b.getPrepayPending()) && !Boolean.TRUE.equals(b.getPrepayCanceled()))
                .toList();
    }

    // ========== 0.9.6 #4 先付后出票「未结订单」手动取消 & 超时自动取消 ==========

    /** 手动取消未结（未出票）批次：锁单校验无在途支付、无已收款/已核团购券、无待审，原子作废不记退品损耗 */
    public void cancelPrepayBatch(Long batchId) {
        cancelPrepayBatchInternal(batchId, false, false);
    }

    /** 定时任务或惰性清理调用：到期未结批次原子取消（若已被付清、有在途扫码、或已收到钱则静默跳过，绝不误杀） */
    public boolean cancelPrepayBatchIfExpired(Long batchId) {
        return cancelPrepayBatchInternal(batchId, true, true);
    }

    /** 1.0.0 Batch 1（Helium P1-#8）：通道确认关单后精准取消对应未结批次（不受 unpaidCancelMinutes=0 或未达批次超时约束，仍严守无已付/无待付/无待审校验） */
    public boolean cancelPrepayBatchAfterChannelClosed(Long batchId) {
        return cancelPrepayBatchInternal(batchId, true, false);
    }

    /** 本租户惰性清理到期未结批次（游标分页 + 跳过即移出队头，防饥饿） */
    public int sweepExpiredPrepayForCurrentTenant() {
        int canceled = 0;
        long afterId = 0L;
        LocalDateTime now = LocalDateTime.now();
        for (int page = 0; page < 3; page++) {
            List<BarOrderBatchDO> expired = batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                    .eq(BarOrderBatchDO::getPrepayPending, true)
                    .eq(BarOrderBatchDO::getPrepayCanceled, false)
                    .isNotNull(BarOrderBatchDO::getPrepayExpireAt)
                    .le(BarOrderBatchDO::getPrepayExpireAt, now)
                    .gt(BarOrderBatchDO::getId, afterId)
                    .orderByAsc(BarOrderBatchDO::getId)
                    .last("LIMIT 20"));
            if (expired.isEmpty()) {
                break;
            }
            for (BarOrderBatchDO b : expired) {
                if (b.getId() != null && b.getId() > afterId) {
                    afterId = b.getId();
                }
                try {
                    if (cancelPrepayBatchInternal(b.getId(), true, false)) {
                        canceled++;
                    }
                } catch (Exception ignored) {}
            }
            if (expired.size() < 20) {
                break;
            }
        }
        return canceled;
    }

    /** 0.9.11 Bug#2：订单产生已收/核券付款后，永久停止本单所有未结批次的自动取消倒计时（需在锁单事务内调用） */
    public void stopPrepayCountdown(Long orderId) {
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

    /** 1.0.1 PM-Bug#4 + Helium P1-#2：外场显式「呼吧台收现」时，把本单（或按品指定批次）未结未出票批次原子标为 cashCalled=true 并停表 */
    public void markPrepayCashCalled(Long orderId) {
        markPrepayCashCalled(orderId, null);
    }

    public void markPrepayCashCalled(Long orderId, Collection<Long> batchIds) {
        if (orderId == null) {
            return;
        }
        if (batchIds != null && batchIds.isEmpty()) {
            return;
        }
        LambdaUpdateWrapper<BarOrderBatchDO> uw = new LambdaUpdateWrapper<BarOrderBatchDO>()
                .eq(BarOrderBatchDO::getOrderId, orderId)
                .eq(BarOrderBatchDO::getPrepayPending, true)
                .eq(BarOrderBatchDO::getPrepayCanceled, false)
                .set(BarOrderBatchDO::getCashCalled, true)
                .set(BarOrderBatchDO::getPrepayExpireAt, null);
        if (batchIds != null) {
            uw.in(BarOrderBatchDO::getId, batchIds);
        }
        batchMapper.update(null, uw);
    }

    public record PrepayRefundLine(int method, String label, int amount, List<String> couponCodes) {}

    public record PrepayCancelCheck(boolean canCancel, boolean hasPendingScan, boolean hasPendingApproval,
                                    boolean hasCashCall, boolean hasPaid, int totalRefundAmount,
                                    List<PrepayRefundLine> refundLines) {}

    /** 0.9.11 Bug#2：取消未结批次前置检查（只读），返回需先撤销退款的支付方式与整数分金额明细 */
    public PrepayCancelCheck prepayCancelCheck(Long batchId) {
        BarOrderBatchDO batch = batchId == null ? null : batchMapper.selectById(batchId);
        if (batch == null) {
            throw exception(BATCH_NOT_EXISTS);
        }
        if (!Boolean.TRUE.equals(batch.getPrepayPending()) || Boolean.TRUE.equals(batch.getPrepayCanceled())) {
            throw exception(PREPAY_CANCEL_INVALID);
        }
        BarOrderDO order = orderMapper.selectById(batch.getOrderId());
        if (order == null || order.getStatus() != BarOrderDO.STATUS_OPEN) {
            throw exception(ORDER_NOT_OPEN);
        }
        long pendingPays = paymentMapper.selectCount(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, order.getId())
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING));
        boolean hasPendingScan = pendingPays > 0;
        List<BarOrderItemDO> batchItems = itemMapper.selectList(BarOrderItemDO::getBatchId, batchId);
        Set<Long> batchItemIds = batchItems.stream().map(BarOrderItemDO::getId).filter(Objects::nonNull).collect(Collectors.toSet());
        boolean hasPendingApproval = false;
        for (BarVoidRequestDO req : voidApprovalService.pendingOfOrder(order.getId())) {
            for (Long pid : BarVoidApprovalService.coveredItemIds(req)) {
                if (batchItemIds.contains(pid)) {
                    hasPendingApproval = true;
                    break;
                }
            }
            if (hasPendingApproval) break;
        }
        boolean hasCashCall = liveEventMapper.selectCount(new LambdaQueryWrapperX<BarLiveEventDO>()
                .eq(BarLiveEventDO::getKind, BarCashCallService.KIND_CASH)
                .eq(BarLiveEventDO::getOrderId, order.getId())
                .eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN)) > 0;

        int removeNormal = 0;
        int removeSet = 0;
        int removeNonMinSpend = 0;
        boolean hasPaidItemFlag = false;
        for (BarOrderItemDO it : batchItems) {
            if (Boolean.TRUE.equals(it.getPaidMark())) {
                hasPaidItemFlag = true;
            }
            int kind = BarOrderItemDO.kindOf(it.getKind());
            if (kind == BarOrderItemDO.KIND_SET) {
                removeSet = Math.addExact(removeSet, nz(it.getAmount()));
                if (couponQuery.recordedOf(order.getId(), it.getId()) > 0) {
                    hasPaidItemFlag = true;
                }
            } else if (kind == BarOrderItemDO.KIND_NORMAL) {
                removeNormal = Math.addExact(removeNormal, nz(it.getAmount()));
                if (Boolean.FALSE.equals(it.getCountMinSpend()) && (it.getCrossFrom() == null || it.getCrossFrom().isBlank())) {
                    removeNonMinSpend = Math.addExact(removeNonMinSpend, nz(it.getAmount()));
                }
            }
        }
        int removeTotal = Math.addExact(removeNormal, removeSet);
        int afterTotal = Math.max(0, nz(order.getTotalAmount()) - removeTotal);
        int afterSet = Math.max(0, nz(order.getGrouponAmount()) - removeSet);
        boolean orderOverpaidIfCanceled = false;
        if (paidNet(order) > 0) {
            BarOrderDO sim = cn.iocoder.yudao.framework.common.util.object.BeanUtils.toBean(order, BarOrderDO.class);
            sim.setTotalAmount(afterTotal);
            sim.setGrouponAmount(afterSet);
            sim.setSimRemovedNonMinSpend(removeNonMinSpend);
            if (payService.quote(sim).getNormalDue() < 0) {
                orderOverpaidIfCanceled = true;
            }
        }

        List<BarPaymentDO> receivedPays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getOrderId, order.getId())
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                .orderByAsc(BarPaymentDO::getId));
        Map<String, Integer> byKey = new LinkedHashMap<>();
        Map<String, String> labelByKey = new HashMap<>();
        Map<String, Integer> methodByKey = new HashMap<>();
        Map<String, List<String>> codesByKey = new HashMap<>();
        for (BarPaymentDO p : receivedPays) {
            int net = nz(p.getAmount()) - nz(p.getRefundedAmount());
            if (net <= 0) continue;
            boolean isDeposit = BarPayService.DEPOSIT_REMARK.equals(p.getRemark());
            boolean touchesBatch = false;
            if (p.getGrouponItemId() != null) {
                // 已绑定具体套餐行的团购券仅匹配所属批次，绝不落入 orderOverpaidIfCanceled 误拉无关批次券
                touchesBatch = batchItemIds.contains(p.getGrouponItemId());
            } else if (p.getMarkItems() != null && !p.getMarkItems().isBlank()) {
                for (String tok : p.getMarkItems().split(",")) {
                    try {
                        if (batchItemIds.contains(Long.valueOf(tok.trim()))) {
                            touchesBatch = true;
                            break;
                        }
                    } catch (NumberFormatException ignored) {}
                }
            } else if (orderOverpaidIfCanceled) {
                // 仅当整单未标项实收（含定金）确实导致取消本批次后超收时才纳入需处理明细，避免把无关批次的现金/代金券误算进来
                touchesBatch = true;
            }
            if (!touchesBatch) continue;
            int m = p.getMethod() == null ? 0 : p.getMethod();
            String key = isDeposit ? "deposit" : ("m" + m);
            byKey.merge(key, net, Integer::sum);
            methodByKey.putIfAbsent(key, isDeposit ? 0 : m);
            labelByKey.putIfAbsent(key, isDeposit ? "预订定金" : switch (m) {
                case BarPaymentDO.METHOD_WECHAT -> "微信支付";
                case BarPaymentDO.METHOD_ALIPAY -> "支付宝";
                case BarPaymentDO.METHOD_CASH -> "现金";
                case BarPaymentDO.METHOD_GROUPON -> "团购券";
                case BarPaymentDO.METHOD_MEMBER -> "会员卡";
                default -> "其他支付";
            });
            if (!isDeposit && m == BarPaymentDO.METHOD_GROUPON && p.getCouponCode() != null && !p.getCouponCode().isBlank()) {
                codesByKey.computeIfAbsent(key, k -> new ArrayList<>()).add(p.getCouponCode());
            }
        }
        List<PrepayRefundLine> lines = new ArrayList<>();
        int totalRef = 0;
        for (Map.Entry<String, Integer> e : byKey.entrySet()) {
            String key = e.getKey();
            int amt = e.getValue();
            totalRef = Math.addExact(totalRef, amt);
            lines.add(new PrepayRefundLine(methodByKey.getOrDefault(key, 0), labelByKey.getOrDefault(key, "其他支付"),
                    amt, codesByKey.getOrDefault(key, List.of())));
        }
        boolean hasPaid = hasPaidItemFlag || orderOverpaidIfCanceled || !lines.isEmpty();
        boolean canCancel = !hasPendingScan && !hasPendingApproval && !hasPaid;
        return new PrepayCancelCheck(canCancel, hasPendingScan, hasPendingApproval, hasCashCall, hasPaid, totalRef, lines);
    }

    /** 0.9.6 P1-1：自动取消遇到不可逆收款/非进行中单时清掉到期追踪；遇到在途扫码/挂审时顺延 2 分钟让出队列头 */
    private void updatePrepayExpireAt(Long batchId, LocalDateTime nextExpireAt) {
        batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                .eq(BarOrderBatchDO::getId, batchId)
                .set(BarOrderBatchDO::getPrepayExpireAt, nextExpireAt));
    }

    private boolean cancelPrepayBatchInternal(Long batchId, boolean autoTimeout, boolean requireExpired) {
        if (batchId == null) {
            if (autoTimeout) return false;
            throw exception(BATCH_NOT_EXISTS);
        }
        BarOrderBatchDO seen = batchMapper.selectById(batchId);
        if (seen == null) {
            if (autoTimeout) return false;
            throw exception(BATCH_NOT_EXISTS);
        }
        if (!Boolean.TRUE.equals(seen.getPrepayPending()) || Boolean.TRUE.equals(seen.getPrepayCanceled())) {
            if (autoTimeout) return false;
            throw exception(PREPAY_CANCEL_INVALID);
        }
        return Boolean.TRUE.equals(transactionTemplate.execute(tx -> {
            // 锁序铁律：永远先锁 bar_order FOR UPDATE，防与收款/核券/换品竞态
            BarOrderDO order = lockOrder(seen.getOrderId());
            BarOrderBatchDO batch = batchMapper.selectById(batchId);
            if (batch == null || !order.getId().equals(batch.getOrderId())
                    || !Boolean.TRUE.equals(batch.getPrepayPending())
                    || Boolean.TRUE.equals(batch.getPrepayCanceled())) {
                if (autoTimeout) return false;
                throw exception(PREPAY_CANCEL_INVALID);
            }
            if (autoTimeout && requireExpired && (batch.getPrepayExpireAt() == null || batch.getPrepayExpireAt().isAfter(LocalDateTime.now()))) {
                return false;
            }
            if (order.getStatus() != BarOrderDO.STATUS_OPEN) {
                if (autoTimeout) {
                    updatePrepayExpireAt(batchId, null);
                    return false;
                }
                throw exception(ORDER_NOT_OPEN);
            }
            // 在途扫码待付单严禁取消（客人可能正在输密码）；自动扫顺延 2 分钟防队头饥饿
            long pendingPays = paymentMapper.selectCount(new LambdaQueryWrapperX<BarPaymentDO>()
                    .eq(BarPaymentDO::getOrderId, order.getId())
                    .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING));
            if (pendingPays > 0) {
                if (autoTimeout) {
                    updatePrepayExpireAt(batchId, LocalDateTime.now().plusMinutes(2));
                    return false;
                }
                throw exception(PAY_HAS_PENDING);
            }
            // 0.9.11 Bug#2 + 1.0.1 PM-Bug#4 & Helium P1-#2：仅当本批次已被显式标记 cashCalled=true 且仍有开放现金呼叫时，自动超时才保单停表
            if (autoTimeout && Boolean.TRUE.equals(batch.getCashCalled())) {
                long openCashCalls = liveEventMapper.selectCount(new LambdaQueryWrapperX<BarLiveEventDO>()
                        .eq(BarLiveEventDO::getKind, BarCashCallService.KIND_CASH)
                        .eq(BarLiveEventDO::getOrderId, order.getId())
                        .eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN));
                if (openCashCalls > 0) {
                    updatePrepayExpireAt(batchId, null);
                    return false;
                }
            }
            List<BarOrderItemDO> batchItems = itemMapper.selectList(BarOrderItemDO::getBatchId, batchId);
            Set<Long> batchItemIds = batchItems.stream().map(BarOrderItemDO::getId).filter(Objects::nonNull).collect(Collectors.toSet());
            // 待审退/换/赠覆盖本批次商品时不可取消；自动扫顺延 2 分钟防队头饥饿
            for (BarVoidRequestDO req : voidApprovalService.pendingOfOrder(order.getId())) {
                for (Long pid : BarVoidApprovalService.coveredItemIds(req)) {
                    if (batchItemIds.contains(pid)) {
                        if (autoTimeout) {
                            updatePrepayExpireAt(batchId, LocalDateTime.now().plusMinutes(2));
                            return false;
                        }
                        throw exception(VOID_APPROVAL_BLOCKS_PAY);
                    }
                }
            }
            // 校验本批次商品无任何已付标记、关联实收或已核团购券（已有部分收款/核券则不再自动整批作废，清除过期追踪防饥饿）
            for (BarOrderItemDO it : batchItems) {
                if (Boolean.TRUE.equals(it.getPaidMark())) {
                    if (autoTimeout) {
                        updatePrepayExpireAt(batchId, null);
                        return false;
                    }
                    throw exception(PREPAY_CANCEL_HAS_PAY);
                }
                if (BarOrderItemDO.kindOf(it.getKind()) == BarOrderItemDO.KIND_SET
                        && couponQuery.recordedOf(order.getId(), it.getId()) > 0) {
                    if (autoTimeout) {
                        updatePrepayExpireAt(batchId, null);
                        return false;
                    }
                    throw exception(PREPAY_CANCEL_HAS_PAY);
                }
            }
            List<BarPaymentDO> receivedPays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                    .eq(BarPaymentDO::getOrderId, order.getId())
                    .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED));
            for (BarPaymentDO p : receivedPays) {
                if (nz(p.getAmount()) - nz(p.getRefundedAmount()) <= 0) {
                    continue;
                }
                if (p.getMarkItems() != null && !p.getMarkItems().isBlank()) {
                    for (String tok : p.getMarkItems().split(",")) {
                        try {
                            if (batchItemIds.contains(Long.valueOf(tok.trim()))) {
                                if (autoTimeout) {
                                    updatePrepayExpireAt(batchId, null);
                                    return false;
                                }
                                throw exception(PREPAY_CANCEL_HAS_PAY);
                            }
                        } catch (NumberFormatException ignored) {}
                    }
                }
            }
            int removeNormal = 0;
            int removeSet = 0;
            int removeNonMinSpend = 0;
            for (BarOrderItemDO it : batchItems) {
                int kind = BarOrderItemDO.kindOf(it.getKind());
                if (kind == BarOrderItemDO.KIND_SET) {
                    removeSet = Math.addExact(removeSet, nz(it.getAmount()));
                } else if (kind == BarOrderItemDO.KIND_NORMAL) {
                    removeNormal = Math.addExact(removeNormal, nz(it.getAmount()));
                    if (Boolean.FALSE.equals(it.getCountMinSpend()) && (it.getCrossFrom() == null || it.getCrossFrom().isBlank())) {
                        removeNonMinSpend = Math.addExact(removeNonMinSpend, nz(it.getAmount()));
                    }
                }
            }
            int removeTotal = Math.addExact(removeNormal, removeSet);
            int afterTotal = Math.max(0, nz(order.getTotalAmount()) - removeTotal);
            int afterSet = Math.max(0, nz(order.getGrouponAmount()) - removeSet);
            // 防整单已收款或已挂账超过取消后剩余应付（说明已有未标项收款/挂账覆盖了本批次）
            if (paidNet(order) > 0 || nz(order.getCreditAmount()) > 0) {
                BarOrderDO sim = cn.iocoder.yudao.framework.common.util.object.BeanUtils.toBean(order, BarOrderDO.class);
                sim.setTotalAmount(afterTotal);
                sim.setGrouponAmount(afterSet);
                sim.setSimRemovedNonMinSpend(removeNonMinSpend);
                if (payService.quote(sim).getNormalDue() < 0) {
                    if (autoTimeout) {
                        updatePrepayExpireAt(batchId, null);
                        return false;
                    }
                    throw exception(PREPAY_CANCEL_HAS_PAY);
                }
            }
            // 原子作废本批次明细（不写 bar_order_adjust，因未出票不算退品损耗；兜底清零 giftQuantity 防数量不变量破坏）
            for (BarOrderItemDO it : batchItems) {
                BarOrderItemDO iUpd = new BarOrderItemDO();
                iUpd.setId(it.getId());
                iUpd.setVoidQuantity(nz(it.getQuantity()));
                iUpd.setVoidMadeQuantity(0);
                iUpd.setGiftQuantity(0);
                iUpd.setAmount(0);
                iUpd.setHeld(false);
                itemMapper.updateById(iUpd);
            }
            // 1.0.5 Batch 2 (7A)：先付未结批次手动取消或超时自动取消，商品未出品 → 原子回补同日同 epoch 数量估清
            List<BarSoldoutService.RestoreTarget> restoreTargets = batchItems.stream()
                    .filter(it -> nz(it.getSoldoutDeductedQty()) > nz(it.getSoldoutRestoredQty()))
                    .map(it -> new BarSoldoutService.RestoreTarget(it, nz(it.getSoldoutDeductedQty()) - nz(it.getSoldoutRestoredQty())))
                    .toList();
            if (!restoreTargets.isEmpty()) {
                soldoutService.restoreItemsInTx(restoreTargets, BarSoldoutLogDO.ACTION_RESTORE_PREPAY, "cancel-prepay");
            }
            batchMapper.update(null, new LambdaUpdateWrapper<BarOrderBatchDO>()
                    .eq(BarOrderBatchDO::getId, batchId)
                    .set(BarOrderBatchDO::getPrepayPending, false)
                    .set(BarOrderBatchDO::getPrepayCanceled, true)
                    .set(BarOrderBatchDO::getPrepayExpireAt, null)
                    .set(BarOrderBatchDO::getItemCount, 0)
                    .set(BarOrderBatchDO::getAmount, 0)
                    .set(BarOrderBatchDO::getMade, false));
            BarOrderDO oUpd = new BarOrderDO();
            oUpd.setId(order.getId());
            oUpd.setTotalAmount(afterTotal);
            oUpd.setGrouponAmount(afterSet);
            orderMapper.updateById(oUpd);
            order.setTotalAmount(afterTotal);
            order.setGrouponAmount(afterSet);
            totalNotifier.changed(order);
            payService.afterTotalChanged(order, false, true);
            // 0.9.11 Bug#2 + Opus 5.5 P2-#3 + 1.0.1 Helium P1-#3：
            // 取消未结批次后，若整单单点欠款归零（无论手动还是超时自动取消），或手动取消且呼叫的 cashItems 全属本批次时，原子撤回待收现金呼叫
            cleanupAfterPrepayBatchClearedInTx(order, batch, batchItemIds, autoTimeout);
            return true;
        }));
    }

    /** 1.0.10-rc2 P1-2：先付未出票批次被整批取消或单品退光后，统一清理关联待收现金呼叫与客人自助无消费幽灵空台 */
    public void cleanupAfterPrepayBatchClearedInTx(BarOrderDO order, BarOrderBatchDO batch) {
        if (order == null || batch == null) return;
        Set<Long> batchItemIds = itemMapper.selectList(BarOrderItemDO::getBatchId, batch.getId()).stream()
                .map(BarOrderItemDO::getId).collect(Collectors.toSet());
        cleanupAfterPrepayBatchClearedInTx(order, batch, batchItemIds, false);
    }

    void cleanupAfterPrepayBatchClearedInTx(BarOrderDO order, BarOrderBatchDO batch, Set<Long> batchItemIds, boolean autoTimeout) {
        Long batchId = batch.getId();
        boolean zeroNormalDue = payService.quote(order).getNormalDue() <= 0;
        if (!autoTimeout || zeroNormalDue) {
            List<BarLiveEventDO> openCash = liveEventMapper.selectList(new LambdaQueryWrapperX<BarLiveEventDO>()
                    .eq(BarLiveEventDO::getKind, BarCashCallService.KIND_CASH)
                    .eq(BarLiveEventDO::getOrderId, order.getId())
                    .eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN)
                    .last("FOR UPDATE"));
            for (BarLiveEventDO ev : openCash) {
                boolean onlyThisBatch = false;
                if (!autoTimeout && ev.getCashItems() != null && !ev.getCashItems().isBlank()) {
                    onlyThisBatch = true;
                    for (String tok : ev.getCashItems().split(",")) {
                        try {
                            if (!batchItemIds.contains(Long.valueOf(tok.trim()))) {
                                onlyThisBatch = false;
                                break;
                            }
                        } catch (NumberFormatException e) {
                            onlyThisBatch = false;
                            break;
                        }
                    }
                }
                if (zeroNormalDue || onlyThisBatch) {
                    liveEventMapper.update(null, new LambdaUpdateWrapper<BarLiveEventDO>()
                            .eq(BarLiveEventDO::getId, ev.getId())
                            .eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN)
                            .set(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_DONE)
                            .set(BarLiveEventDO::getHandledBy, SecurityFrameworkUtils.getLoginUserId())
                            .set(BarLiveEventDO::getHandledAt, LocalDateTime.now()));
                }
            }
        }
        // 1.0.0 Batch 1（客人真支付弃单防幽灵空台 + Helium P1-#14 严禁误撤店员开的未指定营销桌）
        // + 1.0.14 吧台直点单（table_id=0）超时或主动取消最后一批次时自动作废释放，绝不留僵尸待收单
        boolean guestSelfEmpty = Boolean.TRUE.equals(batch.getSelfOrder()) && Boolean.TRUE.equals(order.getSelfOpened())
                && order.getStaffId() == null && order.getOpenKey() != null
                && (order.getSubNo() == null || order.getSubNo() == 0);
        if (guestSelfEmpty || order.isQuickOrder()) {
            List<BarOrderBatchDO> allBatches = batchMapper.selectList(BarOrderBatchDO::getOrderId, order.getId());
            int liveCount = allBatches.stream().mapToInt(b -> nz(b.getItemCount())).sum();
            boolean hasOtherActiveBatch = allBatches.stream().anyMatch(b -> !b.getId().equals(batchId)
                    && !Boolean.TRUE.equals(b.getPrepayCanceled()) && nz(b.getItemCount()) > 0);
            long otherSubs = order.isQuickOrder() ? 0L : orderMapper.selectCount(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getTableId, order.getTableId())
                    .ne(BarOrderDO::getId, order.getId())
                    .isNotNull(BarOrderDO::getOpenKey));
            long prevLinked = order.isQuickOrder() ? 0L : orderMapper.selectCount(BarOrderDO::getNextOrderId, order.getId());
            if (liveCount == 0 && !hasOtherActiveBatch && paidNet(order) == 0 && otherSubs == 0 && prevLinked == 0
                    && voidApprovalService.pendingOfOrder(order.getId()).isEmpty()) {
                memberCouponService.releaseVouchersOfOrder(order.getId());
                closeOrder(order.getId(), BarOrderDO.STATUS_CANCELED, null, null);
            }
        }
    }

    // ========== 换桌、并台 ==========

    /** 换桌：把这张单挪到一张空闲的桌上（0.8.0 #8 支持拼台子单或主单独立转台；主单转走后剩余最早子单顶上原桌主位） */
    @Transactional(rollbackFor = Exception.class)
    public void moveOrder(Long orderId, Long tableId) {
        BarOrderDO order = lockOpenOrder(orderId);
        if (order.isQuickOrder()) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("吧台直点单不支持换桌操作");
        }
        if (BarSettleService.inReopen(order)) {
            throw exception(ORDER_IN_REOPEN, "换桌");
        }
        if (order.getTableId().equals(tableId)) {
            return;
        }
        Long oldTableId = order.getTableId();
        boolean wasMainSlot = oldTableId != null && oldTableId.equals(order.getOpenKey());
        // 6.2 预订锁着的桌也不能换过去（1.0.8 必改 13：改为当前读 lockTableOrder 避免 RR 快照撞唯一键）
        BarTableDO table = lockFreeTable(tableId);
        rejectOccupied(table, lockTableOrder(tableId));
        LambdaUpdateWrapper<BarOrderDO> uw = new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, orderId)
                .set(BarOrderDO::getTableId, tableId)
                .set(BarOrderDO::getTableNo, table.getNo())
                .set(BarOrderDO::getOpenKey, tableId)
                .set(BarOrderDO::getSubNo, 0)
                .set(BarOrderDO::getSitId, null);
        // 0.6.10 防先开无低消散台再转进高消包厢逃低消：换过去的目标桌默认低消更高时自动补齐（原桌低消更高则保留原低消）
        if (nz(table.getMinSpend()) > nz(order.getMinSpend())) {
            uw.set(BarOrderDO::getMinSpend, table.getMinSpend());
        }
        // 1.5.0 #13（P0-13）：换桌取 Math.max(原单门槛, 目标桌门槛)，防高门槛包厢转散台逃门槛或低桌转高门槛漏门槛
        ThresholdCfg movedT = ThresholdCfg.max(
                ThresholdCfg.of(order.getPerfThresholdFen(), order.getPerfThresholdMkt(), order.getPerfThresholdWaiter()),
                ThresholdCfg.of(table.getPerfThresholdFen(), table.getPerfThresholdMkt(), table.getPerfThresholdWaiter()));
        uw.set(BarOrderDO::getPerfThresholdFen, movedT.fen())
                .set(BarOrderDO::getPerfThresholdMkt, movedT.mkt())
                .set(BarOrderDO::getPerfThresholdWaiter, movedT.waiter());
        try {
            orderMapper.update(null, uw);
        } catch (DuplicateKeyException e) {
            rejectOccupied(table, lockTableOrder(tableId));
            throw exception(TABLE_ALREADY_OPEN, table.getNo());
        }
        // 1.5.0 #6b（P1-7）：换桌同步迁移关联本单的会员充值记录 tableNo（锁序 bar_order -> bar_member_txn）
        memberTxnMapper.update(null, new LambdaUpdateWrapper<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getTableOrderId, orderId)
                .set(BarMemberTxnDO::getTableNo, table.getNo()));
        // P0-2/P0-8：主单转走后，加锁查询原桌仍在座子单（进行中优先、其次已结未清台），提拔最早一张占住原桌主位防止重复开台；
        // 若留守子单仍进行中且原包厢存在未免低消，同步继承低消防逃单
        if (wasMainSlot) {
            List<BarOrderDO> remain = lockOnTableSiblings(oldTableId, orderId);
            if (!remain.isEmpty()) {
                BarOrderDO promote = remain.get(0);
                LambdaUpdateWrapper<BarOrderDO> puw = new LambdaUpdateWrapper<BarOrderDO>()
                        .eq(BarOrderDO::getId, promote.getId())
                        .set(BarOrderDO::getOpenKey, oldTableId);
                // 1.5.0 #13（P0-13 / Helium P0-2）：留守子单晋升原桌主位（含 STATUS_OPEN 与 STATUS_PAID 留桌单）均继承原主单门槛（不动已结快照）
                ThresholdCfg promotedT = ThresholdCfg.max(
                        ThresholdCfg.of(order.getPerfThresholdFen(), order.getPerfThresholdMkt(), order.getPerfThresholdWaiter()),
                        ThresholdCfg.of(promote.getPerfThresholdFen(), promote.getPerfThresholdMkt(), promote.getPerfThresholdWaiter()));
                puw.set(BarOrderDO::getPerfThresholdFen, promotedT.fen())
                        .set(BarOrderDO::getPerfThresholdMkt, promotedT.mkt())
                        .set(BarOrderDO::getPerfThresholdWaiter, promotedT.waiter());
                if (Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(promote.getStatus())) {
                    puw.set(BarOrderDO::getSubNo, 0);
                    // 若留守子单已由有权人批过免低消（minWaived=true），尊重已有免低消决定不悄悄撤销
                    if (!Boolean.TRUE.equals(promote.getMinWaived())) {
                        int oldEffMin = Boolean.TRUE.equals(order.getMinWaived()) ? 0 : nz(order.getMinSpend());
                        int keepEffMin = nz(promote.getMinSpend());
                        if (oldEffMin > keepEffMin) {
                            puw.set(BarOrderDO::getMinSpend, oldEffMin)
                                    .set(BarOrderDO::getMinWaived, false)
                                    .set(BarOrderDO::getMinWaivedBy, null);
                        }
                    }
                }
                orderMapper.update(null, puw);
            }
        }
    }

    /**
     * 并台：把 from 这张单上点的酒全部挪到 to 这张单上，from 那张桌空出来。任何一头在反结账中都不行。
     * 团购套餐跟着点单记录整轮挪过去：to 的套餐部分加上 from 的（from 收过钱就不能并走，套餐券、团购优惠都是 0，不用加）。
     * 锁完两张单之后、挪轮次之前要过这几道（整改 D 加了后三道，都在核心里查，用的是单上的栏和存下的样子）：
     * 1. 被并走的那张打过折、减免过、抹过零、收过钱、用着预设优惠（打折、满减）的，不能并走（先取消）。
     * 2. 两张单都用过预设优惠（挂着打折满减，或者有按优惠送的酒，后者按明细查）：报"A3 和 A5 都用过优惠"。
     *    只有一张用过的能并；并完之后送酒记录跟着那杯酒到了新单上，新单就算用过了，不能再用别的。
     * 3. 并进打过手动折扣的单：并进来的酒会跟着打折，所以要并的人自己就能给这个折扣：店主；或者这份手动折扣里每一样都是我给的；
     *    或者照我的岗位查得过（我自己就能在这张单上给出这个折扣，按 to 的单点部分算）。不然报"A7 有 8 折 · 需相应权限"。
     * 4. 并进用着预设优惠的单：要能动这条优惠（BarPayService.requirePromoHolder 那一关）。不然报"A7 用着「熟客 9 折」 · 需相应权限"。
     * 并进来的轮次带着自己的下单时间和营业日，时段优惠照样按它们自己的时间算（预设优惠模块重算）
     */
    public void mergeOrder(Long fromId, Long toId) {
        mergeOrder(fromId, toId, false);
    }

    /** sameTable：合并搭台子单（同一张桌上的并进主单），不查"有子单不能并台"（1.0.8 必改 13：先无锁展开两侧同组与原桌兄弟单，再单事务按 ID 升序锁齐消 AB-BA 死锁） */
    public void mergeOrder(Long fromId, Long toId, boolean sameTable) {
        if (fromId == null || toId == null || fromId.equals(toId)) {
            throw exception(ORDER_MERGE_SELF);
        }
        for (int attempt = 0; attempt < 3; attempt++) {
            TreeSet<Long> lockIds = new TreeSet<>();
            lockIds.add(fromId);
            lockIds.add(toId);
            List<BarOrderDO> preList = orderMapper.selectBatchIds(List.of(fromId, toId));
            Set<Long> preSits = new HashSet<>();
            Long preFromTable = null;
            for (BarOrderDO p : preList) {
                if (p.getSitId() != null) preSits.add(p.getSitId());
                if (p.getLinkedOrderId() != null) lockIds.add(p.getLinkedOrderId());
                if (fromId.equals(p.getId())) preFromTable = p.getTableId();
            }
            if (!preSits.isEmpty()) {
                orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>().in(BarOrderDO::getSitId, preSits))
                        .forEach(s -> lockIds.add(s.getId()));
            }
            if (preFromTable != null) {
                orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                                .eq(BarOrderDO::getTableId, preFromTable)
                                .in(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN, BarOrderDO.STATUS_PAID))
                        .forEach(s -> lockIds.add(s.getId()));
            }
            final Set<Long> snapIds = new HashSet<>(lockIds);
            final Long snapFromTable = preFromTable;
            Boolean done = transactionTemplate.execute(tx -> {
                List<BarOrderDO> locked = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                        .in(BarOrderDO::getId, lockIds).orderByAsc(BarOrderDO::getId).last("FOR UPDATE"));
                Map<Long, BarOrderDO> byId = locked.stream().collect(Collectors.toMap(BarOrderDO::getId, o -> o, (a, b) -> a));
                BarOrderDO from = byId.get(fromId);
                BarOrderDO to = byId.get(toId);
                if (from == null || to == null) {
                    throw exception(ORDER_NOT_EXISTS);
                }
                if (from.getStatus() != BarOrderDO.STATUS_OPEN || to.getStatus() != BarOrderDO.STATUS_OPEN) {
                    throw exception(ORDER_NOT_OPEN);
                }
                // 每次尝试都严格复核 linkedOrderId、sitId、from.tableId 及其全部在座兄弟单是否完整涵盖在已锁集合内
                boolean needRetry = (from.getLinkedOrderId() != null && !snapIds.contains(from.getLinkedOrderId()))
                        || (to.getLinkedOrderId() != null && !snapIds.contains(to.getLinkedOrderId()))
                        || !Objects.equals(from.getTableId(), snapFromTable);
                if (!needRetry && from.getSitId() != null) {
                    needRetry = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                            .eq(BarOrderDO::getSitId, from.getSitId())).stream().anyMatch(x -> !snapIds.contains(x.getId()));
                }
                if (!needRetry && to.getSitId() != null) {
                    needRetry = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                            .eq(BarOrderDO::getSitId, to.getSitId())).stream().anyMatch(x -> !snapIds.contains(x.getId()));
                }
                if (!needRetry && from.getTableId() != null) {
                    needRetry = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                                    .eq(BarOrderDO::getTableId, from.getTableId())
                                    .in(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN, BarOrderDO.STATUS_PAID))
                            .stream().anyMatch(x -> !snapIds.contains(x.getId()));
                }
                if (needRetry) {
                    return Boolean.FALSE;
                }
                doMergeOrderLocked(from, to, sameTable);
                return Boolean.TRUE;
            });
            if (Boolean.TRUE.equals(done)) {
                return;
            }
        }
        throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("桌台状态刚发生变化，请重试");
    }

    private void doMergeOrderLocked(BarOrderDO from, BarOrderDO to, boolean sameTable) {
        Long fromId = from.getId();
        Long toId = to.getId();
        if (from.isQuickOrder() || to.isQuickOrder()) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("吧台直点单不支持并台操作");
        }
        if (BarSettleService.inReopen(from) || BarSettleService.inReopen(to)) {
            throw exception(ORDER_IN_REOPEN, "并台");
        }
        // 0.8.0 #8 放开拼台子单/主单跨桌或同桌并台；记录原桌状态以便主单并走后子单顶上原桌主位
        Long fromOldTableId = from.getTableId();
        boolean fromWasMainSlot = fromOldTableId != null && fromOldTableId.equals(from.getOpenKey());
        // P0-3b：任一单存在待审退品时禁止并台/合并搭台，杜绝并台把待审明细挪走绕过挂审拦结账
        long pendingMerge = voidRequestMapper.selectCount(new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO>()
                .in(cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO::getOrderId, List.of(fromId, toId))
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO::getStatus, cn.iocoder.yudao.module.bar.dal.dataobject.BarVoidRequestDO.STATUS_PENDING));
        if (pendingMerge > 0) {
            throw exception(VOID_APPROVAL_BLOCKS_PAY);
        }
        // 1. 被并走的那张干不干净（用着打折满减类预设优惠、已核销门店代金券或存在未回/已回挂账也算不干净：先取消/撤券/撤签，防并台双收与孤儿挂账）
        if (rateOf(from) != 100 || nz(from.getReduceAmount()) != 0 || Boolean.TRUE.equals(from.getWipeZero())
                || !BarPromoService.effectiveAppliedPromos(from).isEmpty() || nz(from.getVoucherDiscountAmount()) != 0
                || nz(from.getPaidAmount()) != 0 || nz(from.getCreditAmount()) != 0
                || paymentMapper.selectCount(BarPaymentDO::getOrderId, fromId) > 0
                || payService.hasActiveCredit(fromId)) {
            throw exception(ORDER_MERGE_DIRTY);
        }
        // 2. 两张都用过预设优惠的不能并
        if (hasPromoGift(fromId) && (!BarPromoService.effectiveAppliedPromos(to).isEmpty() || hasPromoGift(toId))) {
            throw exception(ORDER_MERGE_PROMO, from.getTableNo(), to.getTableNo());
        }
        // 1.0.5 Batch 4A（3A + Carbon P0-4 + Helium P1-5）：两张单绑了不同会员卡禁并台；
        // 仅 from 绑了卡继承给 to 时，必须拦截 to 已有按品结清明细或已用异卡扣款
        if (from.getMemberPriceCardId() != null && to.getMemberPriceCardId() != null
                && !from.getMemberPriceCardId().equals(to.getMemberPriceCardId())) {
            throw exception(MEMBER_PRICE_LOCKED, "两桌绑定了不同会员卡，请先取消一桌会员价再并台");
        }
        if (from.getMemberPriceCardId() != null && to.getMemberPriceCardId() == null) {
            long toPaidMarkCnt = itemMapper.selectCount(new LambdaQueryWrapperX<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getOrderId, toId)
                    .eq(BarOrderItemDO::getPaidMark, true));
            if (toPaidMarkCnt > 0) {
                throw exception(MEMBER_PRICE_LOCKED, "目标桌已有按品结清明细，请先取消源桌会员价再并台");
            }
            List<BarPaymentDO> toMemPays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                    .eq(BarPaymentDO::getOrderId, toId)
                    .eq(BarPaymentDO::getMethod, BarPaymentDO.METHOD_MEMBER)
                    .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED));
            for (BarPaymentDO mp : toMemPays) {
                if (nz(mp.getAmount()) - nz(mp.getRefundedAmount()) > 0
                        && mp.getMemberCardId() != null && !mp.getMemberCardId().equals(from.getMemberPriceCardId())) {
                    throw exception(MEMBER_PRICE_LOCKED, "目标桌已用其他会员卡扣款，请先取消源桌会员价再并台");
                }
            }
        }
        // 3、4. 并进打过折、用着预设优惠的单，要有那个权限
        requireMergeInto(to);
        // 挪过去的轮次接着排号，并记下并台来源桌号（0.8.0 #9 仅被并过来的轮次在单号左边标「并」）
        int no = nextBatchNo(toId);
        String fromLabel = nz(from.getSubNo()) > 0 ? from.getTableNo() + "-拼" + from.getSubNo() : from.getTableNo();
        List<BarOrderBatchDO> batches = batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                .eq(BarOrderBatchDO::getOrderId, fromId).orderByAsc(BarOrderBatchDO::getBatchNo));
        if (batches.stream().anyMatch(b -> Boolean.TRUE.equals(b.getPrepayPending()))) {
            throw exception(PREPAY_BATCH_LOCKED);
        }
        for (BarOrderBatchDO batch : batches) {
            BarOrderBatchDO update = new BarOrderBatchDO();
            update.setId(batch.getId());
            update.setOrderId(toId);
            update.setBatchNo(no++);
            update.setMergedFromTable(batch.getMergedFromTable() != null && !batch.getMergedFromTable().isBlank()
                    ? batch.getMergedFromTable() : fromLabel);
            batchMapper.updateById(update);
        }
        itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                .eq(BarOrderItemDO::getOrderId, fromId).set(BarOrderItemDO::getOrderId, toId));
        // 1.5.0 #6b（P1-7）：并台同步迁移关联源单的会员充值记录 table_order_id 与 table_no 至目标主单
        memberTxnMapper.update(null, new LambdaUpdateWrapper<BarMemberTxnDO>()
                .eq(BarMemberTxnDO::getTableOrderId, fromId)
                .set(BarMemberTxnDO::getTableOrderId, toId)
                .set(BarMemberTxnDO::getTableNo, to.getTableNo()));
        BarOrderDO update = new BarOrderDO();
        update.setId(toId);
        update.setTotalAmount(safeAddAmount(nz(to.getTotalAmount()), nz(from.getTotalAmount())));
        update.setGrouponAmount(safeAddAmount(nz(to.getGrouponAmount()), nz(from.getGrouponAmount())));
        update.setGuests(Math.min(99, to.getGuests() + from.getGuests()));
        List<BarOrderDO.AppliedPromo> toActive = BarPromoService.effectiveAppliedPromos(to);
        if (Boolean.TRUE.equals(from.getAutoPromoRevoked()) && toActive.isEmpty()) {
            update.setAutoPromoRevoked(true);
            to.setAutoPromoRevoked(true);
        }
        List<Long> fromRev = from.getRevokedPromoIds();
        if (fromRev != null && !fromRev.isEmpty()) {
            Set<Long> toActiveIds = toActive.stream().map(BarOrderDO.AppliedPromo::getPromoId).collect(Collectors.toSet());
            LinkedHashSet<Long> mergedRev = new LinkedHashSet<>(to.getRevokedPromoIds() == null ? List.of() : to.getRevokedPromoIds());
            for (Long id : fromRev) {
                if (id != null && !toActiveIds.contains(id)) {
                    mergedRev.add(id);
                }
            }
            if (!mergedRev.isEmpty()) {
                List<Long> mergedList = new ArrayList<>(mergedRev);
                update.setRevokedPromoIds(mergedList);
                to.setRevokedPromoIds(mergedList);
            }
        }
        // 0.6.10 防把高消包厢并进无低消散台逃低消：跨桌并台取两单有效低消较大值
        int fromEffMin = Boolean.TRUE.equals(from.getMinWaived()) ? 0 : nz(from.getMinSpend());
        int toEffMin = Boolean.TRUE.equals(to.getMinWaived()) ? 0 : nz(to.getMinSpend());
        if (fromEffMin > toEffMin) {
            update.setMinSpend(fromEffMin);
            update.setMinWaived(false);
            update.setMinWaivedBy(null);
            // Carbon P2-R1：同步内存对象 to 的低消，确保后续 quote / reconcileOpenSettledMarksInTx 准确感知新低消差额
            to.setMinSpend(fromEffMin);
            to.setMinWaived(false);
            to.setMinWaivedBy(null);
        }
        // 1.5.0 #13（P0-13）：并台目标单取 Math.max(from门槛, to门槛) 防高门槛包厢并入散台逃门槛
        ThresholdCfg mergedT = ThresholdCfg.max(
                ThresholdCfg.of(from.getPerfThresholdFen(), from.getPerfThresholdMkt(), from.getPerfThresholdWaiter()),
                ThresholdCfg.of(to.getPerfThresholdFen(), to.getPerfThresholdMkt(), to.getPerfThresholdWaiter()));
        update.setPerfThresholdFen(mergedT.fen());
        update.setPerfThresholdMkt(mergedT.mkt());
        update.setPerfThresholdWaiter(mergedT.waiter());
        to.setPerfThresholdFen(mergedT.fen());
        to.setPerfThresholdMkt(mergedT.mkt());
        to.setPerfThresholdWaiter(mergedT.waiter());
        orderMapper.updateById(update);
        closeOrder(fromId, BarOrderDO.STATUS_MERGED, toId, null);
        // P0-2：主单被并走后，若并入的是同桌拼台子单则直接把 to 提拔占住原桌主位（杜绝孤儿空 open_key）；
        // 若是跨桌并台，则加锁查原桌仍在座 STATUS_OPEN 的子单将最早一张提拔为主单
        if (fromWasMainSlot) {
            if (fromOldTableId.equals(to.getTableId())) {
                orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                        .eq(BarOrderDO::getId, toId)
                        .set(BarOrderDO::getOpenKey, fromOldTableId)
                        .set(BarOrderDO::getSubNo, 0));
                to.setOpenKey(fromOldTableId);
                to.setSubNo(0);
            } else {
                List<BarOrderDO> remain = lockOnTableSiblings(fromOldTableId, fromId).stream()
                        .filter(s -> !s.getId().equals(toId)).toList();
                if (!remain.isEmpty()) {
                    BarOrderDO promote = remain.get(0);
                    LambdaUpdateWrapper<BarOrderDO> puw = new LambdaUpdateWrapper<BarOrderDO>()
                            .eq(BarOrderDO::getId, promote.getId())
                            .set(BarOrderDO::getOpenKey, fromOldTableId);
                    // 1.5.0 #13（P0-13 / Helium P0-2）：跨桌并台后原桌留守子单（含 OPEN 与 PAID）均继承原主单门槛（不动已结快照）
                    ThresholdCfg promotedT = ThresholdCfg.max(
                            ThresholdCfg.of(from.getPerfThresholdFen(), from.getPerfThresholdMkt(), from.getPerfThresholdWaiter()),
                            ThresholdCfg.of(promote.getPerfThresholdFen(), promote.getPerfThresholdMkt(), promote.getPerfThresholdWaiter()));
                    puw.set(BarOrderDO::getPerfThresholdFen, promotedT.fen())
                            .set(BarOrderDO::getPerfThresholdMkt, promotedT.mkt())
                            .set(BarOrderDO::getPerfThresholdWaiter, promotedT.waiter());
                    if (Integer.valueOf(BarOrderDO.STATUS_OPEN).equals(promote.getStatus())) {
                        puw.set(BarOrderDO::getSubNo, 0);
                    }
                    orderMapper.update(null, puw);
                }
            }
        }
        // 并进来之后合计变了：内存里的 to 先同步好（合计、套餐部分），再让预设优惠跟着重算
        to.setTotalAmount(update.getTotalAmount());
        to.setGrouponAmount(update.getGrouponAmount());
        to.setGuests(update.getGuests());
        boolean inheritedMemberPrice = false;
        if (from.getMemberPriceCardId() != null && to.getMemberPriceCardId() == null) {
            orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                    .eq(BarOrderDO::getId, to.getId())
                    .set(BarOrderDO::getMemberPriceCardId, from.getMemberPriceCardId()));
            to.setMemberPriceCardId(from.getMemberPriceCardId());
            inheritedMemberPrice = true;
        }
        totalNotifier.changed(to);
        if (inheritedMemberPrice) {
            int normalAfterMember = Math.max(0, nz(to.getTotalAmount()) - nz(to.getGrouponAmount()) - nz(to.getMemberPriceOff()));
            int afterRate = BarGrouponMath.afterRate(normalAfterMember, rateOf(to));
            if (nz(to.getReduceAmount()) > afterRate) {
                throw exception(MEMBER_PRICE_LOCKED, "目标桌减免大于并台会员价后金额，请先调整减免或取消会员价");
            }
        }
        // 1.5.0 Slice 1（Carbon P1-3 + P2-R1）：并台后（尤其继承会员价或高低消导致应付变化时）重验目标桌门店代金券门槛与封顶额并同步复位 settled_mark
        boolean voucherDropped = memberCouponService.recheckVouchersAfterChange(to);
        // to 收过钱：单点部分变多了，抵不满的代金券抵回去；同步重算自动抹零并强校不因继承会员价产生超收或击穿 4 桶限卡红线
        if (paidNet(to) > 0) {
            voucherFit.fit(to);
        }
        payService.syncAutoWipeInTx(to);
        payService.reconcileOpenSettledMarksInTx(to, voucherDropped);
        if (paidNet(to) > 0) {
            BarPayService.Quote toQ = payService.quote(to);
            if (!BarSettleService.inReopen(to) && toQ.getNormalDue() < 0) {
                throw exception(MEMBER_PRICE_LOCKED, "并台继承会员价后目标桌已收金额超额，请先取消会员价或退款");
            }
            payService.requireBucketInvariants(to);
        }
    }

    /** 0.9.2 #5 锁住仍在桌上的单（进行中，或已结清未清台 pending_clear） */
    private BarOrderDO lockOnTableOrder(Long id) {
        BarOrderDO order = lockOrder(id);
        boolean onTablePaid = order.getStatus() == BarOrderDO.STATUS_PAID && order.getOpenKey() != null;
        if (order.getStatus() != BarOrderDO.STATUS_OPEN && !onTablePaid) {
            throw exception(ORDER_NOT_OPEN);
        }
        return order;
    }

    /** 0.9.2 #5 审计加固（P0-5）+ 1.1.4 P1-1：转单涉及在座已结清单时，严格走同级反结账权限并返回待合并冲回库存对（防双单乱序锁 balance AB-BA 死锁） */
    private BarStockService.ReopenPair reopenOnTableForTransfer(BarOrderDO order) {
        if (order.getStatus() != BarOrderDO.STATUS_PAID) {
            return null;
        }
        if (hasRefundAfterSettle(order.getId())) {
            throw exception(REOPEN_HAS_REFUND);
        }
        if (order.getCreditAmount() != null && order.getCreditAmount() > 0) {
            throw exception(CREDIT_BLOCKS_REOPEN);
        }
        BarOrderSettleDO settle = settleService.latestSettle(order.getId());
        if (settle == null) {
            throw exception(ORDER_NOT_SETTLED);
        }
        // 1.6.0 L3 Helium P1-A：严格先拿 shiftLock.hold 再比对 held.bizDate()（杜绝 FOR SHARE 先于 EOD Lock 产生无班死锁环）
        LocalDate orderBiz = orderConsumptionBizDate(order, settleService.listByOrder(order.getId()));
        BarShiftLock.Held held = shiftLock.hold("转单");
        if (orderBiz != null && held.bizDate() != null && orderBiz.isBefore(held.bizDate())) {
            throw exception(ORDER_HISTORY_REOPEN_FORBIDDEN);
        }
        boolean sameShift = settle.getShiftId() != null && settle.getShiftId().equals(held.id());
        // P0-5：严格复用 requireReopen 权限（本班需有退款权或店主；跨班仅店主）
        permService.requireReopen(sameShift);
        BarOrderSettleDO v = settleService.reverse(settle, held, false);
        int reopenCount = nz(order.getReopenCount()) + 1;
        long maxBatchId = batchMapper.selectList(BarOrderBatchDO::getOrderId, order.getId()).stream()
                .map(BarOrderBatchDO::getId).filter(Objects::nonNull).mapToLong(Long::longValue).max().orElse(0L);
        LocalDateTime now = LocalDateTime.now();
        Long me = SecurityFrameworkUtils.getLoginUserId();
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, order.getId())
                .set(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN)
                .set(BarOrderDO::getPayAmount, null)
                .set(BarOrderDO::getClosedAt, null)
                .set(BarOrderDO::getClosedShiftId, null)
                .set(BarOrderDO::getReopenCount, reopenCount)
                .set(BarOrderDO::getReopenedAt, now)
                .set(BarOrderDO::getReopenedBy, me)
                .setSql("reopen_max_batch_id = " + maxBatchId));
        order.setStatus(BarOrderDO.STATUS_OPEN);
        order.setPayAmount(null);
        order.setClosedAt(null);
        order.setClosedShiftId(null);
        order.setReopenCount(reopenCount);
        order.setReopenedAt(now);
        order.setReopenedBy(me);
        order.setReopenMaxBatchId(maxBatchId);
        return new BarStockService.ReopenPair(v, settle);
    }

    private static boolean markItemsSubsetOf(String csv, Set<Long> ids) {
        if (csv == null || csv.isBlank()) return true;
        for (String s : csv.split(",")) {
            if (s == null || s.isBlank()) continue;
            try {
                if (!ids.contains(Long.parseLong(s.trim()))) return false;
            } catch (NumberFormatException ignored) {}
        }
        return true;
    }

    private static boolean markItemsIntersects(String csv, Set<Long> ids) {
        if (csv == null || csv.isBlank() || ids.isEmpty()) return false;
        for (String s : csv.split(",")) {
            if (s == null || s.isBlank()) continue;
            try {
                if (ids.contains(Long.parseLong(s.trim()))) return true;
            } catch (NumberFormatException ignored) {}
        }
        return false;
    }

    private static String removeMarkItems(String csv, Set<Long> removeIds) {
        if (csv == null || csv.isBlank()) return null;
        List<String> kept = new ArrayList<>();
        for (String s : csv.split(",")) {
            if (s == null || s.isBlank()) continue;
            try {
                long v = Long.parseLong(s.trim());
                if (!removeIds.contains(v)) kept.add(String.valueOf(v));
            } catch (NumberFormatException ignored) {}
        }
        return kept.isEmpty() ? null : String.join(",", kept);
    }

    /**
     * 0.9.1 #25 & 0.9.2 #5 单笔转单（含已付款/已核团购券订单转单，业绩归目标桌营销）：
     * 把 batchId 这一轮点单从原单整笔转到另一张在座单（targetOrderId）或空台（targetTableId）。
     * 财务红线：
     * 1. 按单号从小到大加行锁，杜绝死锁；支持在座已结清单（pending_clear）参与转单；
     * 2. 拦截反结账中、开台例送、邻桌赠酒、待审退换赠、待补差、原单整单折扣/优惠；
     * 3. 已付款/部分付款/已核团购券批次同步迁移或精确按整数分拆 bar_payment（全店实收与班次钱箱 1 分不差）；
     * 4. 迁移后的 bar_order_item.orderedBy 同步归属目标桌营销（to.staffId），确保销售业绩与提成归目标桌营销。
     */
    public Long transferBatch(Long batchId, Long targetTableId, Long targetOrderId) {
        if (batchId == null) {
            throw exception(BATCH_NOT_EXISTS);
        }
        if (targetOrderId == null && targetTableId == null) {
            throw exception(TABLE_NOT_EXISTS);
        }
        BarOrderBatchDO seen = batchMapper.selectById(batchId);
        if (seen == null) {
            throw exception(BATCH_NOT_EXISTS);
        }
        Long fromId = seen.getOrderId();
        return transactionTemplate.execute(tx -> {
            BarOrderDO from;
            BarOrderDO to;
            boolean openedNewTarget = false;
            if (targetOrderId != null) {
                if (fromId.equals(targetOrderId)) {
                    throw exception(ORDER_MERGE_SELF);
                }
                BarOrderDO first = lockOnTableOrder(Math.min(fromId, targetOrderId));
                BarOrderDO second = lockOnTableOrder(Math.max(fromId, targetOrderId));
                from = first.getId().equals(fromId) ? first : second;
                to = first.getId().equals(targetOrderId) ? first : second;
            } else {
                from = lockOnTableOrder(fromId);
                BarTableDO dstTable = lockFreeTable(targetTableId);
                rejectOccupied(dstTable, orderMapper.selectOne(BarOrderDO::getOpenKey, targetTableId));
                String srcLabel = nz(from.getSubNo()) > 0 ? from.getTableNo() + "-拼" + from.getSubNo() : from.getTableNo();
                BarOrderDO created = newOrder(dstTable, from.getGuests() != null && from.getGuests() > 0 ? from.getGuests() : 2);
                created.setStaffId(from.getStaffId());
                if (nz(dstTable.getMinSpend()) > 0) {
                    created.setMinSpend(dstTable.getMinSpend());
                }
                // 1.5.0 #13（Helium P0-1 / Carbon P0-1）：单笔转单至空桌取 Math.max(源单门槛, 目标桌门槛)，杜绝把包厢批次转到散台 100% 逃门槛
                ThresholdCfg createdT = ThresholdCfg.max(
                        ThresholdCfg.of(from.getPerfThresholdFen(), from.getPerfThresholdMkt(), from.getPerfThresholdWaiter()),
                        ThresholdCfg.of(dstTable.getPerfThresholdFen(), dstTable.getPerfThresholdMkt(), dstTable.getPerfThresholdWaiter()));
                created.setPerfThresholdFen(createdT.fen());
                created.setPerfThresholdMkt(createdT.mkt());
                created.setPerfThresholdWaiter(createdT.waiter());
                created.setRemark("转单自 " + srcLabel);
                try {
                    orderMapper.insert(created);
                } catch (DuplicateKeyException e) {
                    rejectOccupied(dstTable, lockTableOrder(targetTableId));
                    throw exception(TABLE_ALREADY_OPEN, dstTable.getNo());
                }
                shiftLock.hold("转单");
                to = created;
                openedNewTarget = true;
            }
            if (from.isQuickOrder() || to.isQuickOrder()) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("吧台直点单不支持转单操作");
            }
            if (BarSettleService.inReopen(from) || BarSettleService.inReopen(to)) {
                throw exception(ORDER_IN_REOPEN, "转单");
            }
            // P1-6：原单或目标单存在在途扫码付款时严禁转单
            if (paymentMapper.selectCount(new LambdaQueryWrapperX<BarPaymentDO>()
                    .in(BarPaymentDO::getOrderId, List.of(from.getId(), to.getId()))
                    .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_PENDING)) > 0) {
                throw exception(PAY_HAS_PENDING);
            }
            BarOrderBatchDO batch = batchMapper.selectById(batchId);
            if (batch == null || !from.getId().equals(batch.getOrderId())) {
                throw exception(BATCH_MOVED);
            }
            if (Boolean.TRUE.equals(batch.getPrepayCanceled())) {
                throw exception(PREPAY_CANCEL_INVALID);
            }
            if (Boolean.TRUE.equals(batch.getPrepayPending())) {
                throw exception(PREPAY_BATCH_LOCKED);
            }
            Set<Long> openGiftBatches = openGiftService.rowsOf(from.getId()).stream()
                    .map(BarOrderItemDO::getBatchId).filter(Objects::nonNull).collect(Collectors.toSet());
            if (openGiftBatches.contains(batchId)) {
                throw exception(BATCH_TRANSFER_PAID);
            }
            List<BarOrderItemDO> batchItems = itemMapper.selectList(BarOrderItemDO::getBatchId, batchId);
            if (batchItems.isEmpty()) {
                throw exception(BATCH_NOT_EXISTS);
            }
            List<Long> itemIds = batchItems.stream().map(BarOrderItemDO::getId).toList();
            Set<Long> itemIdSet = new HashSet<>(itemIds);
            // 0.9.6 P1-2：用 requireItemsNotPending 覆盖多原品换品/多选超额赠送 extra_json 里的全部关联商品行
            voidApprovalService.requireItemsNotPending(from.getId(), itemIdSet);
            if (batchItems.stream().anyMatch(it -> Boolean.TRUE.equals(it.getSwapDiffPending()))) {
                throw exception(VOID_APPROVAL_BLOCKS_PAY);
            }
            for (BarOrderItemDO it : batchItems) {
                if (it.getCrossFrom() != null && !it.getCrossFrom().isBlank()) {
                    throw exception(BATCH_TRANSFER_PAID);
                }
            }
            if (rateOf(from) != 100 || nz(from.getReduceAmount()) != 0 || Boolean.TRUE.equals(from.getWipeZero())
                    || !BarPromoService.effectiveAppliedPromos(from).isEmpty() || nz(from.getVoucherDiscountAmount()) != 0) {
                throw exception(ORDER_MERGE_DIRTY);
            }
            if (!openedNewTarget) {
                requireMergeInto(to);
                boolean batchHasPromoGift = adjustMapper.selectCount(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                        .eq(BarOrderAdjustDO::getBatchId, batchId)
                        .eq(BarOrderAdjustDO::getType, BarOrderAdjustDO.TYPE_GIFT)
                        .isNotNull(BarOrderAdjustDO::getPromoId)) > 0;
                if (batchHasPromoGift && (!BarPromoService.effectiveAppliedPromos(to).isEmpty() || hasPromoGift(to.getId()))) {
                    throw exception(ORDER_MERGE_PROMO, from.getTableNo(), to.getTableNo());
                }
            }

            // L3 Helium P0-3 / Carbon P0-1：严禁在 STATUS_OPEN 或 STATUS_PAID 下转出被活跃挂账覆盖的批次（防跨桌错账与额度孤儿）
            payService.requireNoActiveCreditForItems(from.getId(), batchId, itemIds);
            boolean fromWasSettled = from.getStatus() == BarOrderDO.STATUS_PAID;
            boolean toWasSettled = to.getStatus() == BarOrderDO.STATUS_PAID;
            List<BarPaymentDO> setCoupons = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                    .eq(BarPaymentDO::getOrderId, from.getId())
                    .eq(BarPaymentDO::getMethod, BarPaymentDO.METHOD_GROUPON)
                    .eq(BarPaymentDO::getGrouponType, BarPaymentDO.GROUPON_SET)
                    .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                    .eq(BarPaymentDO::getCouponActive, BarPaymentDO.COUPON_ACTIVE)
                    .in(BarPaymentDO::getGrouponItemId, itemIds));
            boolean batchHasPaidItem = fromWasSettled || toWasSettled || !setCoupons.isEmpty()
                    || batchItems.stream().anyMatch(it -> Boolean.TRUE.equals(it.getPaidMark()));
            // P0-5：凡涉及已付款、已核券或已结清订单的转单（会搬迁收款与重归业绩提成），必须具备同级反结账/退款权限
            if (batchHasPaidItem) {
                permService.requireReopen(true);
            }
            List<BarStockService.ReopenPair> reopenPairs = new ArrayList<>();
            if (fromWasSettled) {
                BarStockService.ReopenPair p1 = reopenOnTableForTransfer(from);
                if (p1 != null) reopenPairs.add(p1);
            }
            if (toWasSettled) {
                BarStockService.ReopenPair p2 = reopenOnTableForTransfer(to);
                if (p2 != null) reopenPairs.add(p2);
            }
            if (!reopenPairs.isEmpty()) {
                settleService.postReopenStockBatch(reopenPairs);
            }

            int batchTotal = 0;
            int batchGroupon = 0;
            int batchNormalAmt = 0;
            int markedNormalPaidAmt = 0;
            List<Long> normalItemIds = new ArrayList<>();
            for (BarOrderItemDO it : batchItems) {
                int kind = nz(it.getKind());
                if (kind == BarOrderItemDO.KIND_IN_SET) {
                    continue;
                }
                int amt = nz(it.getAmount());
                batchTotal = Math.addExact(batchTotal, amt);
                if (kind == BarOrderItemDO.KIND_SET) {
                    batchGroupon = Math.addExact(batchGroupon, amt);
                } else {
                    int netAmt = Math.max(0, amt - nz(it.getPromoOff()) - nz(it.getMemberPriceOff()));
                    batchNormalAmt = Math.addExact(batchNormalAmt, netAmt);
                    if (amt > 0) {
                        normalItemIds.add(it.getId());
                        if (Boolean.TRUE.equals(it.getPaidMark()) || fromWasSettled) {
                            markedNormalPaidAmt = Math.addExact(markedNormalPaidAmt, netAmt);
                        }
                    }
                }
            }

            int newFromTotal = Math.max(0, nz(from.getTotalAmount()) - batchTotal);
            int newFromGroupon = Math.max(0, nz(from.getGrouponAmount()) - batchGroupon);
            String fromLabel = nz(from.getSubNo()) > 0 ? from.getTableNo() + "-拼" + from.getSubNo() : from.getTableNo();

            // 1) 迁移本批次关联的团购套餐券收款记录
            int movedSetPaid = 0;
            for (BarPaymentDO cp : setCoupons) {
                paymentMapper.update(null, new LambdaUpdateWrapper<BarPaymentDO>()
                        .eq(BarPaymentDO::getId, cp.getId())
                        .set(BarPaymentDO::getOrderId, to.getId()));
                movedSetPaid = Math.addExact(movedSetPaid, nz(cp.getAmount()));
            }

            // 2) 迁移或精确分拆本批次对应的普通收款记录（排除预订定金；通道/会员卡收款严禁拆单，仅允许整笔搬迁并同步关联单号）
            List<BarPaymentDO> fromNormalPays = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                            .eq(BarPaymentDO::getOrderId, from.getId())
                            .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED)
                            .ne(BarPaymentDO::getMethod, BarPaymentDO.METHOD_GROUPON)
                            .orderByDesc(BarPaymentDO::getId))
                    .stream()
                    .filter(p -> !BarPayService.DEPOSIT_REMARK.equals(p.getRemark()))
                    .toList();
            int availNormalPaid = 0;
            for (BarPaymentDO p : fromNormalPays) {
                availNormalPaid = Math.addExact(availNormalPaid, Math.max(0, nz(p.getAmount()) - nz(p.getRefundedAmount())));
            }
            // Carbon P2-R2-1：累加源桌未迁出明细的 promoOff + memberPriceOff，精准估算迁出桌剩余应付，避免绑卡预收单合法转单误报超收
            int remPromoOff = 0;
            int remMemberOff = 0;
            for (BarOrderItemDO it : itemMapper.selectList(BarOrderItemDO::getOrderId, from.getId())) {
                if (itemIdSet.contains(it.getId()) || BarOrderItemDO.kindOf(it.getKind()) != BarOrderItemDO.KIND_NORMAL) {
                    continue;
                }
                remPromoOff = Math.addExact(remPromoOff, nz(it.getPromoOff()));
                remMemberOff = Math.addExact(remMemberOff, nz(it.getMemberPriceOff()));
            }
            int remainingFromPayable = BarPayService.payable(newFromTotal, newFromGroupon, rateOf(from),
                    nz(from.getReduceAmount()), remPromoOff, remMemberOff,
                    Boolean.TRUE.equals(from.getWipeZero()), nz(from.getGrouponOff()));
            int remainingFromNormalPayable = Math.max(0, remainingFromPayable - newFromGroupon);
            int excessNormalPaid = Math.max(0, availNormalPaid - remainingFromNormalPayable);
            int wantMoveNormalPaid = Math.min(availNormalPaid, Math.min(batchNormalAmt, Math.max(markedNormalPaidAmt, excessNormalPaid)));
            // P0-7：即使明细未打 paidMark（如整单预收/部分收款），只要本次转单会搬迁真实收款与业绩提成，必须校验反结账/退款权限
            if (wantMoveNormalPaid > 0 && !batchHasPaidItem) {
                permService.requireReopen(true);
            }

            int movedNormalPaid = 0;
            if (wantMoveNormalPaid > 0) {
                // 优先选 markItems 明确包含本批次商品的收款流水，其次按最新流水顺序处理
                List<BarPaymentDO> sortedPays = new ArrayList<>(fromNormalPays);
                sortedPays.sort((a, b) -> {
                    boolean ma = markItemsIntersects(a.getMarkItems(), itemIdSet);
                    boolean mb = markItemsIntersects(b.getMarkItems(), itemIdSet);
                    if (ma != mb) return ma ? -1 : 1;
                    return Long.compare(b.getId(), a.getId());
                });
                String movedMarkCsv = normalItemIds.isEmpty() ? null
                        : normalItemIds.stream().map(String::valueOf).collect(Collectors.joining(","));
                int remain = wantMoveNormalPaid;
                for (BarPaymentDO p : sortedPays) {
                    if (remain <= 0) break;
                    int can = Math.max(0, nz(p.getAmount()) - nz(p.getRefundedAmount()));
                    if (can <= 0) continue;
                    int take = Math.min(remain, can);
                    boolean isChan = isChannelPay(p.getId());
                    boolean isMem = Integer.valueOf(BarPaymentDO.METHOD_MEMBER).equals(p.getMethod());
                    // P1-8：整笔搬迁前提是该笔收款未覆盖其他未转走批次的 markItems
                    boolean onlyThisBatch = markItemsSubsetOf(p.getMarkItems(), itemIdSet);
                    if (take == can && nz(p.getRefundedAmount()) == 0 && onlyThisBatch) {
                        paymentMapper.update(null, new LambdaUpdateWrapper<BarPaymentDO>()
                                .eq(BarPaymentDO::getId, p.getId())
                                .set(BarPaymentDO::getOrderId, to.getId())
                                .set(BarPaymentDO::getMarkItems, movedMarkCsv != null ? movedMarkCsv : p.getMarkItems()));
                        // P0-6：整笔搬迁通道/会员卡流水时同步迁移关联子表的 order_id，确保后续原路退款与会员退卡严丝合缝
                        if (isChan) {
                            payChannelTxnMapper.update(null, new LambdaUpdateWrapper<BarPayChannelTxnDO>()
                                    .eq(BarPayChannelTxnDO::getPaymentId, p.getId())
                                    .set(BarPayChannelTxnDO::getOrderId, to.getId()));
                        }
                        if (isMem) {
                            if (to.getMemberPriceCardId() != null && p.getMemberCardId() != null
                                    && !to.getMemberPriceCardId().equals(p.getMemberCardId())) {
                                throw exception(MEMBER_PRICE_LOCKED, "目标桌已绑定其他会员卡享会员价，禁止转入异卡收款");
                            }
                            memberTxnMapper.update(null, new LambdaUpdateWrapper<BarMemberTxnDO>()
                                    .eq(BarMemberTxnDO::getPaymentId, p.getId())
                                    .set(BarMemberTxnDO::getOrderId, to.getId()));
                        }
                    } else if (!isChan && !isMem) {
                        // 非通道/非会员卡合并收款（现金/手工微信/手工支付宝）：安全分拆镜像流水，原方式/原班次/原营业日不变
                        paymentMapper.update(null, new LambdaUpdateWrapper<BarPaymentDO>()
                                .eq(BarPaymentDO::getId, p.getId())
                                .set(BarPaymentDO::getAmount, nz(p.getAmount()) - take)
                                .set(BarPaymentDO::getMarkItems, removeMarkItems(p.getMarkItems(), itemIdSet)));
                        BarPaymentDO split = new BarPaymentDO();
                        split.setOrderId(to.getId());
                        split.setMethod(p.getMethod());
                        // 1.3.0 Slice 3 (Carbon P0-1)：完整继承支付方式快照四列，严防非实收/0%业绩/禁退锁在转单分拆后失效
                        split.setPayMethodId(p.getPayMethodId());
                        split.setPayMethodName(p.getPayMethodName());
                        split.setCountInRev(p.getCountInRev() == null ? Boolean.TRUE : p.getCountInRev());
                        split.setPerfRatio(p.getPerfRatio() == null ? 100 : p.getPerfRatio());
                        split.setAmount(take);
                        split.setRefundedAmount(0);
                        split.setStatus(BarPaymentDO.STATUS_RECEIVED);
                        split.setMemberCardId(null);
                        split.setReceivedBy(p.getReceivedBy());
                        split.setPaidAt(p.getPaidAt());
                        split.setShiftId(p.getShiftId());
                        split.setBizDate(p.getBizDate());
                        split.setMarkItems(movedMarkCsv);
                        String note = "转单分拆自 " + fromLabel;
                        split.setRemark(note.length() > 100 ? note.substring(0, 100) : note);
                        paymentMapper.insert(split);
                    } else {
                        // P0-6：支付通道与会员卡收款严禁拆单，跳过此笔（若最终无法覆盖则拒绝转单）
                        continue;
                    }
                    movedNormalPaid = Math.addExact(movedNormalPaid, take);
                    remain -= take;
                }
                if (remain > 0) {
                    throw exception(BATCH_TRANSFER_PAID);
                }
            }
            int totalMovedPaid = Math.addExact(movedSetPaid, movedNormalPaid);

            // 3) 迁移批次、商品明细（业绩归属目标桌营销 to.staffId）及调账记录
            BarOrderBatchDO bUpd = new BarOrderBatchDO();
            bUpd.setId(batchId);
            bUpd.setOrderId(to.getId());
            bUpd.setBatchNo(nextBatchNo(to.getId()));
            bUpd.setMergedFromTable(batch.getMergedFromTable() != null && !batch.getMergedFromTable().isBlank()
                    ? batch.getMergedFromTable() : fromLabel);
            batchMapper.updateById(bUpd);

            LambdaUpdateWrapper<BarOrderItemDO> itemUw = new LambdaUpdateWrapper<BarOrderItemDO>()
                    .eq(BarOrderItemDO::getBatchId, batchId)
                    .set(BarOrderItemDO::getOrderId, to.getId())
                    // Carbon P0-4 + Helium P1-4：迁出时先清零行级 member_price_off（若目标桌绑卡，下方 totalNotifier.changed(to) 会立即按目标桌重算）
                    .set(BarOrderItemDO::getMemberPriceOff, 0);
            // 0.9.2 #5 PM 2b：转单后该批次商品业绩与提成 100% 归属目标桌负责营销
            if (to.getStaffId() != null) {
                itemUw.set(BarOrderItemDO::getOrderedBy, to.getStaffId());
            }
            itemMapper.update(null, itemUw);
            if (movedNormalPaid >= batchNormalAmt && batchNormalAmt > 0 && !normalItemIds.isEmpty()) {
                itemMapper.update(null, new LambdaUpdateWrapper<BarOrderItemDO>()
                        .in(BarOrderItemDO::getId, normalItemIds)
                        .set(BarOrderItemDO::getPaidMark, true));
            }

            adjustMapper.update(null, new LambdaUpdateWrapper<BarOrderAdjustDO>()
                    .and(w -> w.eq(BarOrderAdjustDO::getBatchId, batchId).or().in(BarOrderAdjustDO::getItemId, itemIds))
                    .set(BarOrderAdjustDO::getOrderId, to.getId()));

            // 4) 同步两单金额与已付汇总
            int newFromPaid = Math.max(0, nz(from.getPaidAmount()) - totalMovedPaid);
            int newFromGrouponPaid = Math.max(0, nz(from.getGrouponPaid()) - movedSetPaid);
            BarOrderDO fromUpd = new BarOrderDO();
            fromUpd.setId(from.getId());
            fromUpd.setTotalAmount(newFromTotal);
            fromUpd.setGrouponAmount(newFromGroupon);
            fromUpd.setPaidAmount(newFromPaid);
            fromUpd.setGrouponPaid(newFromGrouponPaid);
            orderMapper.updateById(fromUpd);
            from.setTotalAmount(newFromTotal);
            from.setGrouponAmount(newFromGroupon);
            from.setPaidAmount(newFromPaid);
            from.setGrouponPaid(newFromGrouponPaid);

            int newToTotal = safeAddAmount(nz(to.getTotalAmount()), batchTotal);
            int newToGroupon = safeAddAmount(nz(to.getGrouponAmount()), batchGroupon);
            int newToPaid = safeAddAmount(nz(to.getPaidAmount()), totalMovedPaid);
            int newToGrouponPaid = safeAddAmount(nz(to.getGrouponPaid()), movedSetPaid);
            BarOrderDO toUpd = new BarOrderDO();
            toUpd.setId(to.getId());
            toUpd.setTotalAmount(newToTotal);
            toUpd.setGrouponAmount(newToGroupon);
            toUpd.setPaidAmount(newToPaid);
            toUpd.setGrouponPaid(newToGrouponPaid);
            // 1.5.0 #13（Helium P0-1 / Carbon P0-1）：单笔转单至已有在座单/搭台子单同步取 Math.max(from门槛, to门槛)，杜绝借转单把高门槛包厢酒水搬去无门槛桌或搭台子单逃门槛
            if (!openedNewTarget) {
                ThresholdCfg transferT = ThresholdCfg.max(
                        ThresholdCfg.of(from.getPerfThresholdFen(), from.getPerfThresholdMkt(), from.getPerfThresholdWaiter()),
                        ThresholdCfg.of(to.getPerfThresholdFen(), to.getPerfThresholdMkt(), to.getPerfThresholdWaiter()));
                toUpd.setPerfThresholdFen(transferT.fen());
                toUpd.setPerfThresholdMkt(transferT.mkt());
                toUpd.setPerfThresholdWaiter(transferT.waiter());
                to.setPerfThresholdFen(transferT.fen());
                to.setPerfThresholdMkt(transferT.mkt());
                to.setPerfThresholdWaiter(transferT.waiter());
            }
            orderMapper.updateById(toUpd);
            to.setTotalAmount(newToTotal);
            to.setGrouponAmount(newToGroupon);
            to.setPaidAmount(newToPaid);
            to.setGrouponPaid(newToGrouponPaid);

            totalNotifier.changed(from);
            totalNotifier.changed(to);
            if (paidNet(from) > 0) {
                voucherFit.fit(from);
            }
            if (paidNet(to) > 0) {
                voucherFit.fit(to);
            }
            // Helium P0-2：转单后对迁出单与目标单均同步重算自动抹零，并用权威 quote 校对超收防 0 元免单与超收死锁
            BarOrderDO freshFrom = orderMapper.selectById(from.getId());
            payService.syncAutoWipeInTx(freshFrom);
            BarPayService.Quote fromQ = payService.quote(freshFrom);
            if (fromQ.getNormalDue() < 0 || paidNet(freshFrom) + nz(freshFrom.getCreditAmount()) > Math.max(nz(freshFrom.getGrouponAmount()), fromQ.getPayable() - fromQ.getMinDiff())) {
                throw exception(BATCH_TRANSFER_OVERPAID);
            }
            BarOrderDO freshTo = orderMapper.selectById(to.getId());
            payService.syncAutoWipeInTx(freshTo);
            BarPayService.Quote toQ = payService.quote(freshTo);
            if (toQ.getNormalDue() < 0 || paidNet(freshTo) + nz(freshTo.getCreditAmount()) > Math.max(nz(freshTo.getGrouponAmount()), toQ.getPayable() - toQ.getMinDiff())) {
                throw exception(BATCH_TRANSFER_OVERPAID);
            }
            // Carbon P0-1 #5 + Helium P1-4：转单后对迁出桌与目标桌均强校 4 桶不变量（防把 B0 移走留下赠金去买 B3 禁卡品）
            payService.requireBucketInvariants(freshFrom);
            payService.requireBucketInvariants(freshTo);

            // P1-5 & P1-1：若原单/目标单原本处于在座已结清态，目标单只要还差为 0（quote.payable 已包含低消差额）即自动重结；
            //              否则拒绝转入已结清桌，防止静默欠费
            if (fromWasSettled && nz(freshFrom.getTotalAmount()) > 0) {
                BarPayService.Quote fq = payService.quote(freshFrom);
                if (fq.getRemaining() == 0) {
                    payService.settle(freshFrom.getId(), false);
                }
            }
            if (toWasSettled) {
                BarPayService.Quote tq = payService.quote(freshTo);
                if (nz(freshTo.getTotalAmount()) <= 0 || tq.getRemaining() != 0) {
                    throw exception(BATCH_TRANSFER_OVERPAID);
                }
                payService.settle(freshTo.getId(), false);
            }
            return to.getId();
        });
    }

    /**
     * 并进 to 这张单的那两道（见 mergeOrder 的第 3、4 道）：to 有手动折扣，要并的人是店主、或者每一样都是他给的、或者照他的岗位
     * 能在 to 上给出这个折扣（按 to 的单点部分算）；to 用着预设优惠，要能动这条优惠。调用前 to 已经锁住
     */
    private void requireMergeInto(BarOrderDO to) {
        BarPermService.Perms me = permService.current();
        Long meId = SecurityFrameworkUtils.getLoginUserId();
        int rate = rateOf(to);
        int reduce = nz(to.getReduceAmount());
        if ((rate != 100 || reduce != 0) && !me.isOwner()) {
            boolean mine = (rate == 100 || Objects.equals(meId, to.getRateBy())) && (reduce == 0 || Objects.equals(meId, to.getReduceBy()));
            if (!mine) {
                int normal = nz(to.getTotalAmount()) - nz(to.getGrouponAmount());
                long after = Math.max(0L, (long) BarGrouponMath.afterRate(normal, rate) - reduce);
                try {
                    permService.requireDiscount(normal, rate, reduce, after);
                } catch (ServiceException e) {
                    String text = BarDiscountLogService.manualText(rate, reduce);
                    // "A7 有 8 折"：数字开头的前面空一格
                    throw exception(ORDER_MERGE_DISCOUNT, to.getTableNo(), Character.isDigit(text.charAt(0)) ? " " + text : text);
                }
            }
        }
        if (!BarPromoService.effectiveAppliedPromos(to).isEmpty() && !payService.canTouchPromo(to)) {
            throw exception(ORDER_MERGE_PROMO_DENIED, to.getTableNo(), BarDiscountLogService.promoText(BarPromoService.joinedPromoNames(to)));
        }
    }

    /**
     * 这张单上（按明细查：并台带过来的酒也算）有没有按预设优惠送的记录。送了又退的也算（用过就是用过）。
     * 并台、预设优惠模块（一张单一条：送酒和打折满减互斥）都用它
     */
    public boolean hasPromoGift(Long orderId) {
        return !getPromoGifts(orderId).isEmpty();
    }

    /** 这张单上（按明细查）按预设优惠送的记录，晚送的在前。没有是空列表 */
    public List<BarOrderAdjustDO> getPromoGifts(Long orderId) {
        if (orderId == null) {
            return new ArrayList<>();
        }
        List<Long> itemIds = itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                        .eq(BarOrderItemDO::getOrderId, orderId).select(BarOrderItemDO::getId))
                .stream().map(BarOrderItemDO::getId).toList();
        if (itemIds.isEmpty()) {
            return new ArrayList<>();
        }
        return adjustMapper.selectList(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                .in(BarOrderAdjustDO::getItemId, itemIds)
                .eq(BarOrderAdjustDO::getType, BarOrderAdjustDO.TYPE_GIFT)
                .isNotNull(BarOrderAdjustDO::getPromoId)
                .orderByDesc(BarOrderAdjustDO::getId));
    }

    // ========== 反结账 ==========

    /** 0.7.2 #11/#12 复台结果：若原桌被占，自动生成「桌台号-复1」独立临时桌 */
    public record ReopenTableResult(Long orderId, Long tableId, String tableNo, boolean spawnedTemp) {}

    /**
     * 0.7.2 #11/#12 查某桌台当营业日已清台的可复台账单（无签单未回、无结后退款、按清台时间倒序）。
     * 0.9.5 #3：在「A1-复1」「A1-复2」这些临时复台桌上结清清台的单，也归回最初主桌 A1 的列表里；
     * 查临时复台桌本身返回空。只认桌号正好是「主桌号-复数字」的临时桌（A10、A11-复1 不会混进 A1）
     */
    public List<BarOrderDO> reopenCandidates(Long tableId) {
        if (tableId == null) {
            return List.of();
        }
        BarTableDO main = tableMapper.selectById(tableId);
        if (main == null || Boolean.TRUE.equals(main.getTempReopen())) {
            return List.of();
        }
        List<Long> tableIds = new ArrayList<>();
        tableIds.add(tableId);
        String baseNo = main.getNo() == null ? "" : main.getNo();
        if (!baseNo.isEmpty()) {
            java.util.regex.Pattern tempNo = java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(baseNo) + "-复\\d+");
            tableMapper.selectList(new LambdaQueryWrapperX<BarTableDO>()
                            .likeRight(BarTableDO::getNo, baseNo + "-复")
                            .eq(BarTableDO::getTempReopen, true))
                    .stream().filter(t -> t.getNo() != null && tempNo.matcher(t.getNo()).matches())
                    .forEach(t -> tableIds.add(t.getId()));
        }
        LocalDate today = bizDayService.today();
        LocalDateTime dayStart = today.atTime(BarBizDayService.CUT_HOUR, 0);
        List<BarOrderDO> paid = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .in(BarOrderDO::getTableId, tableIds)
                .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_PAID)
                .isNull(BarOrderDO::getOpenKey)
                .ge(BarOrderDO::getClosedAt, dayStart)
                .orderByDesc(BarOrderDO::getClosedAt)
                .last("LIMIT 30"));
        List<BarOrderDO> out = new ArrayList<>();
        Set<Long> voidedCreditIds = paid.isEmpty() ? Set.of() : creditMapper.selectList(
                        new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO>()
                                .in(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO::getOrderId,
                                        paid.stream().map(BarOrderDO::getId).toList())
                                .in(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO::getStatus,
                                        cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_VOID,
                                        cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_REPAID))
                .stream().map(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO::getOrderId).collect(Collectors.toSet());
        for (BarOrderDO o : paid) {
            // 1.4.0 #20（K3）：未回款签单允许进入复台候选（复台将原子撤销签单并恢复额度）；仅拦 STATUS_VOID（原位全退作废），绝不拦 STATUS_REVOKED
            if (voidedCreditIds.contains(o.getId())) {
                continue;
            }
            if (hasRefundAfterSettle(o.getId())) {
                continue;
            }
            BarOrderSettleDO s = settleService.latestSettle(o.getId());
            if (s != null && today.equals(s.getBizDate())) {
                out.add(o);
            }
        }
        return out;
    }

    public record ReopenPreview(boolean sameSitGroup, String previewTableNo, int previewSubNo) {}

    /** 1.0.1 PM-Bug#3 + Helium P2-#5：与 reopenToTable 共用的同拼台组落位算法（0=回主桌，>=1=归回 -拼N） */
    private static int resolveSameSitSubNo(Long origId, List<BarOrderDO> activeOnOrig, BarOrderDO order) {
        Set<Long> usedKeys = activeOnOrig.stream().map(BarOrderDO::getOpenKey).filter(Objects::nonNull).collect(Collectors.toSet());
        boolean hasMainSub0 = activeOnOrig.stream().anyMatch(o -> nz(o.getSubNo()) == 0);
        BarOrderDO mainSlotHolder = activeOnOrig.stream().filter(o -> origId.equals(o.getOpenKey())).findFirst().orElse(null);
        if (!hasMainSub0 && mainSlotHolder == null) {
            return 0;
        }
        if (!hasMainSub0 && nz(mainSlotHolder.getSubNo()) > 0
                && !usedKeys.contains(origId + nz(mainSlotHolder.getSubNo()) * SUB_KEY_BASE)) {
            return 0;
        }
        int prefSub = nz(order.getSubNo());
        if (prefSub > 0 && !usedKeys.contains(origId + prefSub * SUB_KEY_BASE)) {
            return prefSub;
        }
        int nextSub = 1;
        while (usedKeys.contains(origId + nextSub * SUB_KEY_BASE)) {
            nextSub++;
        }
        return nextSub;
    }

    /** 1.0.1 PM-Bug#3 + Helium P2-#5：按与 reopenToTable 同一口径预测每条复台候选单的实际落位，供弹窗精确预告 */
    public Map<Long, ReopenPreview> previewReopenCandidates(Long tableId, List<BarOrderDO> candidates) {
        if (tableId == null || candidates == null || candidates.isEmpty()) {
            return Map.of();
        }
        BarTableDO orig = tableMapper.selectById(tableId);
        if (orig == null) {
            return Map.of();
        }
        String baseNo = orig.getNo() == null ? "" : orig.getNo().replaceFirst("-复\\d+$", "");
        boolean origEnabled = Integer.valueOf(BarTableDO.STATUS_ENABLED).equals(orig.getStatus());
        List<BarOrderDO> activeOnOrig = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getTableId, orig.getId())
                .isNotNull(BarOrderDO::getOpenKey)
                .orderByAsc(BarOrderDO::getId));
        boolean occupied = !activeOnOrig.isEmpty();
        boolean reservedTonight = reservationMapper.selectOne(new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarReservationDO>()
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarReservationDO::getOpenKey,
                        BarReservationService.keyOf(orig.getId(), BarReservationService.today()))
                .last("LIMIT 1")) != null;

        String nextTempNo = nextReopenTempTableNo(baseNo);
        Map<Long, ReopenPreview> map = new HashMap<>();
        for (BarOrderDO c : candidates) {
            // 1.0.4 #5 (3B)：原桌空闲且未预订直回原桌；原桌非空（含原拼台在座）或停用/已预订一律按顺序标「原桌号-复1、复2…」
            if (!origEnabled || reservedTonight || occupied) {
                map.put(c.getId(), new ReopenPreview(false, nextTempNo, -1));
            } else {
                map.put(c.getId(), new ReopenPreview(false, orig.getNo(), 0));
            }
        }
        return map;
    }

    /** 1.0.4 #5 (3B)：按顺序计算下一个空闲的「原桌号-复N」编号（与 allocateReopenTempTable 100% 同口径） */
    private String nextReopenTempTableNo(String baseNo) {
        for (int n = 1; n <= 20; n++) {
            String candidateNo = baseNo + "-复" + n;
            BarTableDO existing = tableMapper.selectOne(new LambdaQueryWrapperX<BarTableDO>()
                    .eq(BarTableDO::getNo, candidateNo).last("LIMIT 1"));
            if (existing == null) {
                return candidateNo;
            }
            boolean busy = orderMapper.selectCount(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getTableId, existing.getId()).isNotNull(BarOrderDO::getOpenKey)) > 0;
            if (!busy) {
                return candidateNo;
            }
        }
        return baseNo + "-复1";
    }

    /**
     * 0.7.2 #11/#12 复台：把当营业日已清台的账单重新恢复到桌台。
     * - 原桌空闲：直接挂回原桌；
     * - 原桌已被新客人占用或今晚预订锁台（老板 & PM 拍板规则）：同区域自动生成「桌台号-复1」（递推 -复2）隔离桌台，绝不覆盖在座客人！
     */
    @Transactional(rollbackFor = Exception.class)
    public ReopenTableResult reopenToTable(Long orderId, Long tableId) {
        if (orderId == null) {
            throw exception(ORDER_NOT_EXISTS);
        }
        // 1.4.0 P0：事务首句先 FOR UPDATE 锁单，杜绝 REPEATABLE READ 提前冻结旧 MVCC 快照（并发 repayCredit/clearTable 后错冲 S_credit 或漏补 open_key）
        BarOrderDO beforeOrder = lockOrder(orderId);
        // 1.0.2 P2-#6：没收定金记成的离桌单（reserveKind == 2）严禁接口级复台；1.0.14 吧台直点单不可复台到物理桌
        if (beforeOrder.isQuickOrder()) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("吧台直点单不支持复台操作");
        }
        if (Integer.valueOf(2).equals(reserveKinds(List.of(orderId)).get(orderId))) {
            throw exception(REOPEN_FORFEIT_FORBIDDEN);
        }
        // 1.5.3 #1：已结未回款签单复台不自动撤销签单，保持 STATUS_PAID + credit_amount > 0（已结签单），
        // 仅将订单挂载回原桌（或生成 -复N 临时桌）；需要撤销签单时可点击桌台「撤销签单」按钮显式撤签，加酒则由 takeOver 续开新单
        boolean isUnpaidCredit = Integer.valueOf(BarOrderDO.STATUS_PAID).equals(beforeOrder.getStatus())
                && nz(beforeOrder.getCreditAmount()) > 0;
        if (beforeOrder.getOpenKey() != null) {
            // P1-13：若订单本身仍在桌上未清台（已结清待清台/在桌签单），直接原地处理，绝不误挪临时桌
            if (isUnpaidCredit) {
                if (hasRefundAfterSettle(orderId)) {
                    throw exception(REOPEN_HAS_REFUND);
                }
                List<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO> unpaidCredits = payService.lockUnpaidCreditsInTx(orderId);
                if (unpaidCredits.isEmpty()) {
                    throw exception(CREDIT_NOT_UNPAID);
                }
                BarOrderSettleDO settle = settleService.latestSettle(orderId);
                if (settle == null) {
                    throw exception(CREDIT_NOT_UNPAID);
                }
                BarShiftLock.Held held = shiftLock.holdIfOpen();
                if (held != null) {
                    LocalDate orderBiz = orderConsumptionBizDate(beforeOrder, settleService.listByOrder(orderId));
                    if (orderBiz != null && held.bizDate() != null && orderBiz.isBefore(held.bizDate())) {
                        throw exception(ORDER_HISTORY_REOPEN_FORBIDDEN);
                    }
                } else {
                    requireMutableBizDayForOrder(beforeOrder, ORDER_HISTORY_REOPEN_FORBIDDEN);
                }
                boolean sameShift = held != null && settle.getShiftId() != null && settle.getShiftId().equals(held.id());
                permService.requireReopen(sameShift);
            } else {
                reopenOrder(orderId);
            }
            return new ReopenTableResult(orderId, beforeOrder.getTableId(), beforeOrder.getTableNo(), false);
        }

        // Helium P1-1 严格全仓锁序：bar_order(已锁) -> [bar_credit_tab] -> bar_table(主桌 FOR UPDATE) -> bar_shift
        // 必须在 shiftLock.hold / reopenOrder 之前锁住目标主桌 orig，杜绝与 clearSettled / clearTablesBatch 发生 AB-BA 及三方 FIFO 死锁
        BarOrderSettleDO creditSettle = null;
        if (isUnpaidCredit) {
            if (hasRefundAfterSettle(orderId)) {
                throw exception(REOPEN_HAS_REFUND);
            }
            List<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO> unpaidCredits = payService.lockUnpaidCreditsInTx(orderId);
            if (unpaidCredits.isEmpty()) {
                throw exception(CREDIT_NOT_UNPAID);
            }
            creditSettle = settleService.latestSettle(orderId);
            if (creditSettle == null) {
                throw exception(CREDIT_NOT_UNPAID);
            }
        }
        Long targetTid = tableId != null ? tableId : beforeOrder.getTableId();
        BarTableDO orig = tableMapper.selectById(targetTid);
        if (orig == null) {
            throw exception(TABLE_NOT_EXISTS);
        }
        // P1-13：显式传了 tableId 且不是启用状态，拒绝；若是之前生成的临时桌（可能已停用），优先回溯对应主桌避免挂到停用桌成隐身单
        if (tableId != null && !Integer.valueOf(BarTableDO.STATUS_ENABLED).equals(orig.getStatus()) && !Boolean.TRUE.equals(orig.getTempReopen())) {
            throw exception(TABLE_NOT_EXISTS);
        }
        if (Boolean.TRUE.equals(orig.getTempReopen()) || !Integer.valueOf(BarTableDO.STATUS_ENABLED).equals(orig.getStatus())) {
            String baseNo = orig.getNo().replaceFirst("-复\\d+$", "");
            BarTableDO mainTbl = tableMapper.selectOne(new LambdaQueryWrapperX<BarTableDO>()
                    .eq(BarTableDO::getNo, baseNo)
                    .eq(BarTableDO::getStatus, BarTableDO.STATUS_ENABLED)
                    .last("LIMIT 1"));
            if (mainTbl != null) {
                orig = mainTbl;
            }
        }
        // 在 shiftLock 之前先锁主桌 orig FOR UPDATE，确保严格遵循 bar_order -> bar_credit_tab -> bar_table -> bar_shift
        tableMapper.selectOne(new LambdaQueryWrapperX<BarTableDO>().eq(BarTableDO::getId, orig.getId()).last("FOR UPDATE"));

        if (isUnpaidCredit) {
            BarShiftLock.Held held = shiftLock.holdIfOpen();
            if (held != null) {
                LocalDate creditOrderBiz = orderConsumptionBizDate(beforeOrder, settleService.listByOrder(orderId));
                if (creditOrderBiz != null && held.bizDate() != null && creditOrderBiz.isBefore(held.bizDate())) {
                    throw exception(ORDER_HISTORY_REOPEN_FORBIDDEN);
                }
            } else {
                requireMutableBizDayForOrder(beforeOrder, ORDER_HISTORY_REOPEN_FORBIDDEN);
            }
            boolean sameShift = held != null && creditSettle.getShiftId() != null && creditSettle.getShiftId().equals(held.id());
            permService.requireReopen(sameShift);
        } else {
            // 先复用标准反结账逻辑（锁单 + 权限把关 + 冲红上次结清记录 + 恢复 STATUS_OPEN）
            reopenOrder(orderId);
        }
        // 锁原桌后必须用当前读检查在座订单与今晚锁台预订，防止 REPEATABLE READ 旧快照并发撞 uk_open_key 或覆盖预订；
        // Helium 复验加固：使用 LIMIT 1 FOR SHARE NOWAIT 捕获锁冲突直接判 occupied=true 派生 -复N，彻底消除与 clearSettled 的 bar_table <-> bar_order AB-BA 环
        boolean occupied;
        try {
            occupied = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getTableId, orig.getId())
                    .isNotNull(BarOrderDO::getOpenKey)
                    .orderByAsc(BarOrderDO::getId)
                    .last("LIMIT 1 FOR SHARE NOWAIT")) != null;
        } catch (org.springframework.dao.PessimisticLockingFailureException e) {
            occupied = true;
        }
        boolean reservedTonight = reservationMapper.selectOne(new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarReservationDO>()
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarReservationDO::getOpenKey,
                        BarReservationService.keyOf(orig.getId(), BarReservationService.today()))
                .last("LIMIT 1 FOR SHARE")) != null;

        BarTableDO mount = orig;
        boolean spawned = false;
        long targetOpenKey = orig.getId();
        int targetSubNo = 0;

        boolean origEnabled = Integer.valueOf(BarTableDO.STATUS_ENABLED).equals(orig.getStatus());
        // 1.0.4 #5 (3B)：原桌空闲且未预订直回原桌；原桌非空（含原拼台在座）或停用/已预订一律按顺序生成独立临时桌「桌号-复1、复2…」，绝不混回「-拼」
        if (!origEnabled || reservedTonight || occupied) {
            mount = allocateReopenTempTable(orig);
            spawned = true;
            targetOpenKey = mount.getId();
            targetSubNo = 0;
        }
        // 保留原 sit_id（v1.0.4 P1-4 跨桌复台低消组计账不失真）；-复N 无新增单在一键清台时由 q.minDiff==0 放行且不影响原物理桌低消补差
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, orderId)
                .set(BarOrderDO::getTableId, mount.getId())
                .set(BarOrderDO::getTableNo, mount.getNo())
                .set(BarOrderDO::getOpenKey, targetOpenKey)
                .set(BarOrderDO::getSubNo, targetSubNo)
                .set(BarOrderDO::getClearedAt, null)
                .set(BarOrderDO::getClearedBy, null));
        return new ReopenTableResult(orderId, mount.getId(), mount.getNo(), spawned);
    }

    private BarTableDO allocateReopenTempTable(BarTableDO orig) {
        String baseNo = orig.getNo().replaceFirst("-复\\d+$", "");
        for (int n = 1; n <= 20; n++) {
            String candidateNo = baseNo + "-复" + n;
            BarTableDO existing = tableMapper.selectOne(new LambdaQueryWrapperX<BarTableDO>()
                    .eq(BarTableDO::getNo, candidateNo).last("LIMIT 1"));
            if (existing != null) {
                // Helium P1-2：对候选临时桌采用 FOR UPDATE SKIP LOCKED 非阻塞行锁，既与 clearTable/close 停用严格互斥又绝不等待防死锁
                BarTableDO lockedExisting = tableMapper.selectOne(new LambdaQueryWrapperX<BarTableDO>()
                        .eq(BarTableDO::getId, existing.getId()).last("FOR UPDATE SKIP LOCKED"));
                if (lockedExisting == null) {
                    continue;
                }
                boolean busy;
                try {
                    busy = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                            .eq(BarOrderDO::getTableId, lockedExisting.getId())
                            .isNotNull(BarOrderDO::getOpenKey)
                            .last("LIMIT 1 FOR SHARE NOWAIT")) != null;
                } catch (org.springframework.dao.PessimisticLockingFailureException e) {
                    busy = true;
                }
                if (!busy) {
                    tableMapper.update(null, new LambdaUpdateWrapper<BarTableDO>()
                            .eq(BarTableDO::getId, lockedExisting.getId())
                            .set(BarTableDO::getStatus, BarTableDO.STATUS_ENABLED)
                            .set(BarTableDO::getTempReopen, true));
                    lockedExisting.setStatus(BarTableDO.STATUS_ENABLED);
                    lockedExisting.setTempReopen(true);
                    return lockedExisting;
                }
                continue;
            }
            BarTableDO temp = new BarTableDO();
            temp.setAreaId(orig.getAreaId());
            temp.setNo(candidateNo);
            temp.setSeats(orig.getSeats() == null ? 4 : orig.getSeats());
            temp.setMinSpend(0);
            temp.setPerfThresholdFen(0);
            temp.setPerfThresholdMkt(true);
            temp.setPerfThresholdWaiter(true);
            temp.setStatus(BarTableDO.STATUS_ENABLED);
            temp.setSort((orig.getSort() == null ? 100 : orig.getSort()) + n);
            temp.setTempReopen(true);
            temp.setQrToken(java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 16));
            tableMapper.insert(temp);
            return temp;
        }
        throw exception(TABLE_ALREADY_OPEN, orig.getNo());
    }

    /**
     * 反结账：已结清的单改回进行中，改完再结清。写一条反结账记录冲掉最近那次结清，原来那天那班的数一分不动。
     * 谁能做、不能反结账的、反结账期间能做什么，见类开头。
     */
    @Transactional(rollbackFor = Exception.class)
    public void reopenOrder(Long id) {
        // 1. 锁单是第一件事（全仓锁序：bar_order -> bar_credit_tab -> bar_shift -> bar_staff -> bar_stock_balance）
        BarOrderDO order = lockOrder(id);
        // 2. 核对：已结账；结清后没退过款；未因原位全退作废签单（STATUS_VOID=2 拦，STATUS_REVOKED=3 放行）
        if (order.getStatus() != BarOrderDO.STATUS_PAID) {
            throw exception(ORDER_NOT_SETTLED);
        }
        if (hasRefundAfterSettle(id)) {
            throw exception(REOPEN_HAS_REFUND);
        }
        if (creditMapper.selectCount(new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO>()
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO::getOrderId, id)
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO::getStatus,
                        cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_VOID)) > 0) {
            throw exception(REOPEN_HAS_REFUND);
        }
        if (creditMapper.selectCount(new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO>()
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO::getOrderId, id)
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO::getStatus,
                        cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_REPAID)) > 0) {
            throw exception(CREDIT_REPAID_ORDER_LOCKED);
        }
        // 1.4.0 #20（K3 + Helium P0-2 & P0-3 硬锁）：含未回款签单时，在 shiftLock.hold 之前先锁 bar_credit_tab(FOR UPDATE)，
        // 同事务原子串接撤销签单、释放挂账人额度、清 credit_amount、冲红 S_credit 及回补库存 XS，彻底杜绝 STATUS_OPEN && credit_amount > 0 脏态
        boolean hasUnpaidCredit = order.getCreditAmount() != null && order.getCreditAmount() > 0;
        List<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO> unpaidCredits = hasUnpaidCredit
                ? payService.lockUnpaidCreditsInTx(id)
                : List.of();
        if (hasUnpaidCredit && unpaidCredits.isEmpty()) {
            throw exception(CREDIT_NOT_UNPAID);
        }
        // 3. 最近那次还没被冲掉的结清（补老数据之前结清的单可能没有记录，当没结清处理）
        BarOrderSettleDO settle = settleService.latestSettle(id);
        if (settle == null) {
            throw exception(ORDER_NOT_SETTLED);
        }
        // 1.6.0 L3 Helium P1-A：严禁在 shiftLock.hold 前加 FOR SHARE 锁；先做无锁快速推导，拿到 held 班次锁后以 held.bizDate() 做权威硬判（防 Write Skew 且 0 死锁环）
        LocalDate orderBiz = orderConsumptionBizDate(order, settleService.listByOrder(id));
        // 1.5.0 Carbon P0-1：纯代金券 0 实收结清后原位全退释放代金券（settle.voucherOff > 0 但 order.voucherDiscountAmount == 0），严禁复台/反结账
        if ((settle.getPayAmount() == null || settle.getPayAmount() <= 0)
                && settle.getVoucherOff() != null && settle.getVoucherOff() > 0
                && (order.getVoucherDiscountAmount() == null || order.getVoucherDiscountAmount() <= 0)) {
            throw exception(REOPEN_HAS_REFUND);
        }
        // 1.6.0 #18：签单结清即算当日业绩（credit_pending=false），以已锁 bar_credit_tab + order.creditAmount 为唯一事实来源
        if (hasUnpaidCredit && settle == null) {
            throw exception(CREDIT_NOT_UNPAID);
        }
        // 4. 按住班次（没班自动开一班，差额要落在某一班里；历史单抛错时同事务整笔回滚含新班）
        BarShiftLock.Held held = shiftLock.hold(hasUnpaidCredit ? "复台撤销签单" : "反结账");
        if (orderBiz != null && held.bizDate() != null && orderBiz.isBefore(held.bizDate())) {
            throw exception(ORDER_HISTORY_REOPEN_FORBIDDEN);
        }
        // 5. 查权限：那次结清的那一班就是现在按住的这一班，说明它还开着（交班要等这次做完）；不是就只放行店主。
        //    不够就报错，整个事务回滚，第 4 步顺手开的班也一起撤掉
        permService.requireReopen(settle.getShiftId() != null && settle.getShiftId().equals(held.id()));
        // 5.5 若含未回款签单：按锁序锁 bar_staff(ASC) 释放额度、置 STATUS_REVOKED=3、清 credit_amount 并复位批次 settled_mark=0
        if (hasUnpaidCredit) {
            payService.revokeCreditTabsAndReleaseInTx(order, unpaidCredits, "复台自动撤销签单");
        }
        // 6. 写反结账记录：把那次结清原样抄一份冲掉（含 S_credit 冲红与库存 XS -> TL 回补），班次、营业日、谁、几点是这一次的
        settleService.reverse(settle, held);
        // 7. 单子改回进行中。桌子不动（open_key 不改）；同步清理结清前遗留的僵尸待收现金呼叫，防止反结账/复台后无故跳回待收现金
        int reopenCount = (order.getReopenCount() == null ? 0 : order.getReopenCount()) + 1;
        long maxBatchId = batchMapper.selectList(BarOrderBatchDO::getOrderId, id).stream()
                .map(BarOrderBatchDO::getId).filter(Objects::nonNull).mapToLong(Long::longValue).max().orElse(0L);
        LocalDateTime now = LocalDateTime.now();
        Long me = SecurityFrameworkUtils.getLoginUserId();
        liveEventMapper.update(null, new LambdaUpdateWrapper<BarLiveEventDO>()
                .eq(BarLiveEventDO::getKind, BarCashCallService.KIND_CASH)
                .eq(BarLiveEventDO::getOrderId, id)
                .eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN)
                .set(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_DONE)
                .set(BarLiveEventDO::getHandledBy, me)
                .set(BarLiveEventDO::getHandledAt, now));
        LambdaUpdateWrapper<BarOrderDO> orderUpd = new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, id)
                .set(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN)
                .set(BarOrderDO::getPayAmount, null)
                .set(BarOrderDO::getClosedAt, null)
                .set(BarOrderDO::getClosedShiftId, null)
                .set(BarOrderDO::getReopenCount, reopenCount)
                .set(BarOrderDO::getReopenedAt, now)
                .set(BarOrderDO::getReopenedBy, me)
                .setSql("reopen_max_batch_id = " + maxBatchId);
        if (hasUnpaidCredit) {
            orderUpd.set(BarOrderDO::getCreditAmount, 0);
        }
        orderMapper.update(null, orderUpd);
        // 8. 代金券按改回进行中的样子重算一遍抵多少（防御：结清后退过款的单不能反结账，正常算出来跟结清时一样，什么都不改）。
        //    内存里的 order 先改成进行中，不然 BarVoucherFit 当它是结清的单，不算
        order.setStatus(BarOrderDO.STATUS_OPEN);
        order.setPayAmount(null);
        order.setClosedAt(null);
        order.setClosedShiftId(null);
        if (hasUnpaidCredit) {
            order.setCreditAmount(0);
        }
        order.setReopenCount(reopenCount);
        order.setReopenedAt(now);
        order.setReopenedBy(me);
        order.setReopenMaxBatchId(maxBatchId);
        voucherFit.fit(order);
        payService.syncAutoWipeInTx(order);
    }

    /**
     * 这几张单里，现在登录的人能反结账哪几张（给界面藏按钮用；真做的时候以 reopenOrder 事务里的判断为准）。
     * 只看已结清的：结清后退过款的不行；最近那次结清所在的那一班还开着，店主和能退款的能做；交了的只有店主。
     * 1.4.0 #20（K3）：未回款签单允许复台（将原子撤销签单）；仅拦 STATUS_VOID=2，绝不拦 STATUS_REVOKED=3。
     */
    public Set<Long> getReopenableIds(Collection<BarOrderDO> orders) {
        List<Long> paidIds = orders.stream()
                .filter(o -> o.getStatus() == BarOrderDO.STATUS_PAID)
                .map(BarOrderDO::getId).toList();
        if (paidIds.isEmpty()) {
            return new HashSet<>();
        }
        BarPermService.Perms perms = permService.current();
        if (!perms.isOwner() && !perms.isCanRefund()) {
            return new HashSet<>();
        }
        BarShiftDO open = shiftMapper.selectOne(BarShiftDO::getStatus, BarShiftDO.STATUS_OPEN);
        Set<Long> refunded = refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                        .in(BarRefundDO::getOrderId, paidIds).eq(BarRefundDO::getAfterSettle, true))
                .stream().map(BarRefundDO::getOrderId).collect(Collectors.toSet());
        Set<Long> blockedCredit = creditMapper.selectList(new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO>()
                        .in(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO::getOrderId, paidIds)
                        .in(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO::getStatus,
                                cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_VOID,
                                cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_REPAID))
                .stream().map(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO::getOrderId).collect(Collectors.toSet());
        Map<Long, BarOrderDO> orderById = orders.stream()
                .filter(o -> o != null && o.getId() != null)
                .collect(Collectors.toMap(BarOrderDO::getId, o -> o, (a, b) -> a));
        Map<Long, BarOrderSettleDO> latest = latestSettles(paidIds);
        Map<Long, LocalDate> consumptionDates = consumptionBizDateMap(paidIds);
        LocalDate today = bizDayService.today();
        Set<Long> result = new HashSet<>();
        for (Long id : paidIds) {
            BarOrderSettleDO settle = latest.get(id);
            if (settle == null || refunded.contains(id) || blockedCredit.contains(id)) {
                continue;
            }
            LocalDate orderBiz = consumptionDates.getOrDefault(id, orderBizDateOf(orderById.get(id), settle));
            if (orderBiz != null && today != null && orderBiz.isBefore(today)) {
                continue;
            }
            boolean stillOpen = open != null && settle.getShiftId() != null && settle.getShiftId().equals(open.getId());
            if (BarPermService.canReopen(perms, stillOpen)) {
                result.add(id);
            }
        }
        return result;
    }

    /** 1.6.0 #16/#17：当前营业日 */
    public LocalDate currentBizDate() {
        return bizDayService.today();
    }

    /** 1.6.0 #17：委托 BarOrderAttributionService 推导原始消费营业日与当前读校验 */
    public LocalDate orderConsumptionBizDate(BarOrderDO order, List<BarOrderSettleDO> allSettles) {
        return attributionService.orderConsumptionBizDate(order, allSettles);
    }

    public Map<Long, LocalDate> consumptionBizDateMap(Collection<Long> orderIds) {
        return attributionService.consumptionBizDateMap(orderIds);
    }

    public LocalDate orderBizDateOf(BarOrderDO order, BarOrderSettleDO latestSettle) {
        if (latestSettle != null && latestSettle.getBizDate() != null) {
            return latestSettle.getBizDate();
        }
        if (order != null && order.getClosedAt() != null) {
            return BarBizDayService.naturalDate(order.getClosedAt());
        }
        if (order != null && order.getOpenedAt() != null) {
            return BarBizDayService.naturalDate(order.getOpenedAt());
        }
        return null;
    }

    public LocalDate requireMutableBizDayForOrder(BarOrderDO order, cn.iocoder.yudao.framework.common.exception.ErrorCode errCode) {
        return attributionService.requireMutableBizDayForOrder(order, errCode);
    }

    public boolean isHistoricalOrder(BarOrderDO order, BarOrderSettleDO latestSettle) {
        return attributionService.isHistoricalOrder(order, latestSettle);
    }

    /** 这几张单各自最近一次还没被冲掉的结清记录（同 BarSettleService.latestSettle，一次查完） */
    private Map<Long, BarOrderSettleDO> latestSettles(Collection<Long> orderIds) {
        Map<Long, List<BarOrderSettleDO>> byOrder = settleMapper.selectList(new LambdaQueryWrapperX<BarOrderSettleDO>()
                        .in(BarOrderSettleDO::getOrderId, orderIds).orderByAsc(BarOrderSettleDO::getId))
                .stream().collect(Collectors.groupingBy(BarOrderSettleDO::getOrderId));
        Map<Long, BarOrderSettleDO> result = new HashMap<>();
        byOrder.forEach((orderId, list) -> {
            Set<Long> reversed = list.stream().filter(BarSettleService::isReopen).map(BarOrderSettleDO::getRefId).collect(Collectors.toSet());
            for (int i = list.size() - 1; i >= 0; i--) {
                BarOrderSettleDO s = list.get(i);
                if (BarSettleService.isSettle(s) && !reversed.contains(s.getId())) {
                    result.put(orderId, s);
                    return;
                }
            }
        });
        return result;
    }

    private boolean hasRefundAfterSettle(Long orderId) {
        return refundMapper.selectCount(new LambdaQueryWrapperX<BarRefundDO>()
                .eq(BarRefundDO::getOrderId, orderId).eq(BarRefundDO::getAfterSettle, true)) > 0
                || creditMapper.selectCount(new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO>()
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO::getOrderId, orderId)
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO::getStatus, cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditTabDO.STATUS_VOID)) > 0;
    }

    // ========== 查 ==========

    public BarOrderDO getOrder(Long id) {
        return orderMapper.selectById(id);
    }

    /** 几张单，按编号 */
    public Map<Long, BarOrderDO> getOrderMap(Collection<Long> ids) {
        if (CollUtil.isEmpty(ids)) {
            return new HashMap<>();
        }
        return orderMapper.selectByIds(new HashSet<>(ids)).stream().collect(Collectors.toMap(BarOrderDO::getId, o -> o));
    }

    /** 几笔收款，按编号（今日订单的退款那几行要写退的是哪种团购券） */
    public Map<Long, BarPaymentDO> getPaymentMap(Collection<Long> ids) {
        Set<Long> wanted = ids == null ? new HashSet<>() : ids.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (wanted.isEmpty()) {
            return new HashMap<>();
        }
        return paymentMapper.selectByIds(wanted).stream().collect(Collectors.toMap(BarPaymentDO::getId, p -> p));
    }

    /**
     * 桌台上的单：进行中的（含反结账中不占桌的）、已结清还占着桌的。早开的在前。
     * 桌台图只画占着桌的（open_key 不是空）；反结账中不占桌的只在未结里出现。
     */
    public List<BarOrderDO> getTableOrderList() {
        return orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .and(w -> w.eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN)
                        .or(o -> o.eq(BarOrderDO::getStatus, BarOrderDO.STATUS_PAID).isNotNull(BarOrderDO::getOpenKey)))
                .orderByAsc(BarOrderDO::getOpenedAt).orderByAsc(BarOrderDO::getId));
    }

    public List<BarOrderBatchDO> getBatchList(Collection<Long> orderIds) {
        if (CollUtil.isEmpty(orderIds)) {
            return Collections.emptyList();
        }
        return batchMapper.selectList(new LambdaQueryWrapperX<BarOrderBatchDO>()
                .in(BarOrderBatchDO::getOrderId, orderIds).orderByAsc(BarOrderBatchDO::getBatchNo));
    }

    public List<BarOrderItemDO> getItemListByBatchIds(Collection<Long> batchIds) {
        if (CollUtil.isEmpty(batchIds)) {
            return Collections.emptyList();
        }
        return itemMapper.selectList(new LambdaQueryWrapperX<BarOrderItemDO>()
                .in(BarOrderItemDO::getBatchId, batchIds).orderByAsc(BarOrderItemDO::getId));
    }

    /**
     * 今日订单能看的那一天：不填是今天的营业日；形如 2026-11-29，最多往前 7 天，不能看以后的。
     * 不对的报"只能看最近 7 天的"
     */
    public LocalDate requireRecentDay(String date) {
        LocalDate today = bizDayService.today();
        if (date == null || date.isBlank()) {
            return today;
        }
        LocalDate day;
        try {
            day = LocalDate.parse(date.trim());
        } catch (DateTimeParseException e) {
            throw exception(ORDER_DAY_INVALID);
        }
        if (day.isAfter(today) || day.isBefore(today.minusDays(DAY_LOG_MAX_DAYS))) {
            throw exception(ORDER_DAY_INVALID);
        }
        return day;
    }

    /** 1.6.0 #16：订单页营业日筛选校验（默认当前营业日，支持回溯最多 90 天） */
    public LocalDate requireClosedListDay(String date) {
        LocalDate today = bizDayService.today();
        if (date == null || date.isBlank()) {
            return today;
        }
        LocalDate day;
        try {
            day = LocalDate.parse(date.trim());
        } catch (DateTimeParseException e) {
            throw exception(ORDER_DAY_INVALID);
        }
        if (day.isAfter(today) || day.isBefore(today.minusDays(CLOSED_LIST_MAX_DAYS))) {
            throw exception(ORDER_DAY_INVALID);
        }
        return day;
    }

    // ========== 内部用的 ==========

    /** 锁住一张单（若属搭台组则按 id 升序锁全组），不管它是什么状态。要在事务里调用，事务结束时自动放开 */
    BarOrderDO lockOrder(Long id) {
        return minSpendService.lockOrderWithSit(id);
    }

    /** 锁住一张进行中的单。要在事务里调用，事务结束时自动放开 */
    private BarOrderDO lockOpenOrder(Long id) {
        BarOrderDO order = lockOrder(id);
        if (order.getStatus() != BarOrderDO.STATUS_OPEN) {
            throw exception(ORDER_NOT_OPEN);
        }
        return order;
    }

    /** 加锁读这张桌现在挂着的单（插不进、改不过去之后重查用：普通读可能看不到别人刚提交的那一行） */
    private BarOrderDO lockTableOrder(Long tableId) {
        return orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getOpenKey, tableId).last("FOR SHARE"));
    }

    /** 这张桌挂着单就拦住：已结清没清台的报"A3 已结清，先清台"，进行中的报"A3 已经开台了" */
    private static void rejectOccupied(BarTableDO table, BarOrderDO hanging) {
        if (hanging == null) {
            return;
        }
        if (hanging.getStatus() == BarOrderDO.STATUS_PAID) {
            throw exception(ORDER_TABLE_SETTLED, table.getNo());
        }
        throw exception(TABLE_ALREADY_OPEN, table.getNo());
    }

    private static BarOrderDO newOrder(BarTableDO table, Integer guests) {
        BarOrderDO order = new BarOrderDO();
        order.setTableId(table.getId());
        order.setTableNo(table.getNo());
        order.setGuests(guests);
        order.setTotalAmount(0);
        order.setGrouponAmount(0);
        order.setGrouponPaid(0);
        order.setGrouponOff(0);
        order.setDiscountRate(100);
        order.setReduceAmount(0);
        order.setWipeZero(false);
        order.setPaidAmount(0);
        order.setRefundAmount(0);
        order.setStatus(BarOrderDO.STATUS_OPEN);
        order.setOpenKey(table.getId());
        order.setOpenedBy(SecurityFrameworkUtils.getLoginUserId());
        order.setOpenedAt(LocalDateTime.now());
        // 1.5.0 #13（K7）：主单开台默认冻结桌台满额起算门槛与双维度开关
        order.setPerfThresholdFen(Math.max(0, nz(table.getPerfThresholdFen())));
        order.setPerfThresholdMkt(!Boolean.FALSE.equals(table.getPerfThresholdMkt()));
        order.setPerfThresholdWaiter(!Boolean.FALSE.equals(table.getPerfThresholdWaiter()));
        return order;
    }

    /** 1.5.0 #13（K7 / P0-13）：换桌/并台/转单/子单晋升门槛合并规则，仅对生效门槛取 max，避免默认 0 元桌台的默认开关误改生效门槛维度；
     *  异构单维度非零门槛桌台合并时取双维并集（mkt1||mkt2, waiter1||waiter2）作为单金额三列结构下的保守防逃上界。 */
    private record ThresholdCfg(int fen, boolean mkt, boolean waiter) {
        static ThresholdCfg of(Integer fen, Boolean mkt, Boolean waiter) {
            int f = fen == null ? 0 : Math.max(0, fen);
            return new ThresholdCfg(f, !Boolean.FALSE.equals(mkt), !Boolean.FALSE.equals(waiter));
        }

        boolean active() {
            return fen > 0 && (mkt || waiter);
        }

        static ThresholdCfg max(ThresholdCfg a, ThresholdCfg b) {
            if (!a.active() && !b.active()) {
                return new ThresholdCfg(0, b.mkt, b.waiter);
            }
            if (!a.active()) {
                return b;
            }
            if (!b.active()) {
                return a;
            }
            return new ThresholdCfg(Math.max(a.fen, b.fen), a.mkt || b.mkt, a.waiter || b.waiter);
        }
    }

    /** 1.5.0 #13（Helium P0-2 / Carbon P1-1）：将源主单门槛按 max 继承到留守目标订单的 bar_order 列（绝不修改历史 bar_order_settle 快照） */
    private void inheritThresholdInTx(BarOrderDO source, BarOrderDO target) {
        if (source == null || target == null || target.getId() == null) {
            return;
        }
        ThresholdCfg next = ThresholdCfg.max(
                ThresholdCfg.of(source.getPerfThresholdFen(), source.getPerfThresholdMkt(), source.getPerfThresholdWaiter()),
                ThresholdCfg.of(target.getPerfThresholdFen(), target.getPerfThresholdMkt(), target.getPerfThresholdWaiter()));
        if (next.fen() != nz(target.getPerfThresholdFen())
                || next.mkt() != !Boolean.FALSE.equals(target.getPerfThresholdMkt())
                || next.waiter() != !Boolean.FALSE.equals(target.getPerfThresholdWaiter())) {
            orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                    .eq(BarOrderDO::getId, target.getId())
                    .set(BarOrderDO::getPerfThresholdFen, next.fen())
                    .set(BarOrderDO::getPerfThresholdMkt, next.mkt())
                    .set(BarOrderDO::getPerfThresholdWaiter, next.waiter()));
            target.setPerfThresholdFen(next.fen());
            target.setPerfThresholdMkt(next.mkt());
            target.setPerfThresholdWaiter(next.waiter());
        }
    }

    /** 清台：已结清的单从桌上拿下来，记下谁几点清的。调用前这张单已经锁住 */
    private void clearTable(Long id, Long userId) {
        clearTable(id, userId, true);
    }

    /** promoteSibling：独立清台传 true（主单清台后仍有拼台子单则由子单接管锁桌）；takeOver 接新单传 false（新单立刻占主位） */
    private void clearTable(Long id, Long userId, boolean promoteSibling) {
        clearTable(id, userId, promoteSibling, true);
    }

    /** 1.5.3 #1：disableEmptyTempTable=false 仅用于 takeOver 续点接单，防止把正在接新单的 -复N 临时桌提前停用 */
    private void clearTable(Long id, Long userId, boolean promoteSibling, boolean disableEmptyTempTable) {
        BarOrderDO cur = orderMapper.selectById(id);
        // Helium P2-3：幂等防重复清台，避免已离桌订单重复 dropLinks 或二次覆写 clearedAt/clearedBy
        if (cur == null || cur.getOpenKey() == null) {
            return;
        }
        boolean wasMainSlot = promoteSibling && cur.getTableId() != null && cur.getTableId().equals(cur.getOpenKey());
        dropLinks(id);
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, id)
                .set(BarOrderDO::getOpenKey, null)
                .set(BarOrderDO::getClearedAt, LocalDateTime.now())
                .set(BarOrderDO::getClearedBy, userId));
        if (wasMainSlot) {
            promoteMainSlotKeepSubNo(cur.getTableId(), id);
        }
        if (disableEmptyTempTable && cur.getTableId() != null) {
            BarTableDO tbl = tableMapper.selectById(cur.getTableId());
            if (tbl != null && Boolean.TRUE.equals(tbl.getTempReopen())) {
                // Helium P1-2：先锁临时桌行再用当前读复核是否存在在座单（含 STATUS_PAID），杜绝与 reopenToTable 并发启停覆写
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

    /**
     * 0.9.1 #4 主单离桌（清台或撤台）后，若同桌仍有拼台子单在座，把最早的一张子单 open_key 提到主桌 tableId 锁住物理桌台，
     * 同时严禁清零其 subNo（保持 subNo>=1，前端主桌卡片显示「拼台中 · 桌台占用中」，子单卡保持独立「A1-拼1」）。
     * 先普通读查是否有剩余拼台，再按主键行锁更新，避免无拼台时对 (table_id, open_key) 加间隙锁引发跨桌并发死锁。
     */
    private BarOrderDO promoteMainSlotKeepSubNo(Long tableId, Long excludeOrderId) {
        if (tableId == null) {
            return null;
        }
        List<BarOrderDO> remain = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getTableId, tableId)
                .isNotNull(BarOrderDO::getOpenKey)
                .ne(BarOrderDO::getId, excludeOrderId)
                .orderByAsc(BarOrderDO::getStatus)
                .orderByAsc(BarOrderDO::getId));
        for (BarOrderDO cand : remain) {
            BarOrderDO locked = orderMapper.selectOne(new LambdaQueryWrapperX<BarOrderDO>()
                    .eq(BarOrderDO::getId, cand.getId()).last("FOR UPDATE"));
            if (locked != null && locked.getOpenKey() != null && tableId.equals(locked.getTableId())) {
                orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                        .eq(BarOrderDO::getId, locked.getId())
                        .set(BarOrderDO::getOpenKey, tableId));
                locked.setOpenKey(tableId);
                return locked;
            }
        }
        return null;
    }

    /**
     * 撤掉接出来的新单以后，旧单回到桌上（已结清没清台）：占回新单刚腾出来的那张桌。桌号写新单的：接了新单以后换过桌的，
     * 客人坐在新桌上，旧单上没出品的轮次在待办里本来就写新桌（见 pendingOwners）。清台记录、接到哪张新单都清掉
     * （以后客人再点，照样从这张已结清的单接新单）。调用前两张单都锁住了，新单已经腾出了桌（同一个事务里，不会撞上开台的唯一索引）
     */
    private void backOnTable(BarOrderDO old, BarOrderDO from) {
        LambdaUpdateWrapper<BarOrderDO> uw = new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, old.getId())
                .set(BarOrderDO::getOpenKey, from.getOpenKey())
                .set(BarOrderDO::getTableId, from.getTableId())
                .set(BarOrderDO::getTableNo, from.getTableNo())
                .set(BarOrderDO::getNextOrderId, null)
                .set(BarOrderDO::getClearedAt, null)
                .set(BarOrderDO::getClearedBy, null);
        // 1.5.0 #13（Helium P1-3）：若续点新单已换桌进高门槛包厢后再撤回，恢复旧单至新包厢时同步承接新包厢门槛（不动旧单已结快照）
        if (!Objects.equals(old.getTableId(), from.getTableId())) {
            ThresholdCfg next = ThresholdCfg.max(
                    ThresholdCfg.of(old.getPerfThresholdFen(), old.getPerfThresholdMkt(), old.getPerfThresholdWaiter()),
                    ThresholdCfg.of(from.getPerfThresholdFen(), from.getPerfThresholdMkt(), from.getPerfThresholdWaiter()));
            uw.set(BarOrderDO::getPerfThresholdFen, next.fen())
                    .set(BarOrderDO::getPerfThresholdMkt, next.mkt())
                    .set(BarOrderDO::getPerfThresholdWaiter, next.waiter());
        }
        orderMapper.update(null, uw);
    }

    /** 结束一张单（撤台、并台）：改状态、把桌腾出来、记下结束时间。撤台有班时记下是哪一班 */
    private void closeOrder(Long id, int status, Long mergedInto, Long shiftId) {
        // 撤台、并走的单离了桌：跟它联着的那一头一起断开，不留孤零零的联台
        dropLinks(id);
        orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                .eq(BarOrderDO::getId, id)
                .set(BarOrderDO::getStatus, status)
                .set(BarOrderDO::getOpenKey, null)
                .set(BarOrderDO::getMergedInto, mergedInto)
                .set(BarOrderDO::getClosedShiftId, shiftId)
                .set(BarOrderDO::getClosedAt, LocalDateTime.now()));
    }

    /**
     * 6.2 要往一张桌上放单（开台、换桌过去）之前：先锁住这张桌的那一行，再看它今晚有没有被预订锁着，锁着就报错
     * （只看今晚的预订；订了以后哪一天的不拦，见 BarReservationService）。
     * 新建预订（BarReservationService.create）也先锁这一行，所以"锁台"和"开台"同时来只有一个成。
     * 看预订用的是加锁的读：这次操作前面可能已经读过别的东西，普通的读看不到刚提交的预订。
     */
    BarTableDO lockFreeTable(Long tableId) {
        // 1.5.0 #13（Carbon P1-3）：先 FOR UPDATE 当前读再校验状态与返回加锁实例，消除先无锁读再加锁丢弃返回值引发的并发改门槛/停用 TOCTOU
        if (tableId == null) {
            throw exception(TABLE_NOT_EXISTS);
        }
        BarTableDO table = tableMapper.selectOne(
                new LambdaQueryWrapperX<BarTableDO>().eq(BarTableDO::getId, tableId).last("FOR UPDATE"));
        if (table == null) {
            throw exception(TABLE_NOT_EXISTS);
        }
        if (table.getStatus() != BarTableDO.STATUS_ENABLED) {
            throw exception(TABLE_DISABLED);
        }
        if (!reservationMapper.selectList(new LambdaQueryWrapperX<cn.iocoder.yudao.module.bar.dal.dataobject.BarReservationDO>()
                .eq(cn.iocoder.yudao.module.bar.dal.dataobject.BarReservationDO::getOpenKey, BarReservationService.keyOf(tableId, BarReservationService.today())).last("FOR SHARE")).isEmpty()) {
            throw exception(RESERVE_LOCKED, table.getNo());
        }
        return table;
    }

    private BarTableDO requireUsableTable(Long tableId) {
        BarTableDO table = tableId == null ? null : tableMapper.selectById(tableId);
        if (table == null) {
            throw exception(TABLE_NOT_EXISTS);
        }
        if (table.getStatus() != BarTableDO.STATUS_ENABLED) {
            throw exception(TABLE_DISABLED);
        }
        return table;
    }

    /** 已收净额 = 收到过的 − 退回去的 */
    static int paidNet(BarOrderDO order) {
        return nz(order.getPaidAmount()) - nz(order.getRefundAmount());
    }

    /** 手动折扣，空的当不打折 */
    private static int rateOf(BarOrderDO order) {
        return order.getDiscountRate() == null ? 100 : order.getDiscountRate();
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    /**
     * 吧台待办（getPendingBatches）：batches 是没出品的轮次，早下的在前；tables 的键是轮次所在的单，值是现在占着桌的那张单
     * （桌号写它的：接过新单的旧单、后来换了桌的，写客人现在坐的那张桌）
     */
    public record PendingBatches(List<BarOrderBatchDO> batches, Map<Long, BarOrderDO> tables) {
    }

    /** 拼好、还没插的一样：一款酒（cups 是空的）；或者一份套餐，row 是套餐那一行，cups 是下面几杯 */
    record Entry(BarOrderItemDO row, List<BarOrderItemDO> cups) {
        boolean isSet() {
            return BarOrderItemDO.kindOf(row.getKind()) == BarOrderItemDO.KIND_SET;
        }
        boolean hasCups() {
            return cups != null && !cups.isEmpty();
        }
    }

    /**
     * 下单时的一样：一款酒（productId、几份、选了哪些规格），或一份店内商品套餐（productId、comboPicks），或者一份团购套餐（grouponId、picks）。
     * 注意这里没有价格，价格由后端自己算（酒/店内套餐按酒单，团购套餐按团购项目上的团购价）
     */
    @Data
    public static class PlaceItem {
        private Long productId;
        /** 1.0.5 Batch 1：所选规格 SKU ID（可空兼容老端） */
        private Long skuId;
        /** 团购套餐：哪个团购项目 */
        private Long grouponId;
        /** 几份 */
        private Integer quantity;
        /** 6.2 挂起：先下单、晚点再叫吧台做 */
        private Boolean hold;
        private List<SpecInput> specs;
        /** 1.0.5 Batch 3：选中的做法选项 ID 列表 */
        private List<Long> recipeOptionIds;
        /** 1.0.5 Batch 4B：店内商品套餐换品组选品列表（空则按组内默认数量下单） */
        private List<BarComboService.ComboPickGroupReq> comboPicks;
        /** 团购套餐里任选的组挑了哪几杯。只给任选的组；固定的组不用传 */
        private List<Pick> picks;
        /** 1.1.2 #10：点促销品时选定的促销员 userId（可空） */
        private Long promoterId;
    }

    @Data
    public static class SpecInput {
        private String group;
        private String option;
    }

    /** 套餐里任选的一组挑了一款：line 是第几组（从 0 数起，跟团购项目 contents 的顺序一样）、哪款酒、几杯（每份套餐里） */
    @Data
    public static class Pick {
        private Integer line;
        private Long productId;
        private Integer quantity;
    }

}
