package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bar.dal.dataobject.*;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO.AdjustLine;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO.ChangeLine;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO.GrouponLine;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO.GrouponRow;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO.OperatorLine;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO.PromoLine;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO.RefundLine;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO.ReopenLine;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO.Report;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO.StaffLine;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO.UnpaidLine;
import cn.iocoder.yudao.module.bar.dal.mysql.*;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 交班。
 *
 * 一家店同一时间只有一个进行中的班。开班人人能点；没人点也行：开台、点单、收款这些真做成了而当时没有班，
 * 就在那次操作自己的事务里自动开一班（见 BarShiftLock，自动开班只在那里开，这里不开）。
 *
 * 备用金：
 * - 开班时填，框里先填好门店设置里的固定备用金；不填就用固定的。填得跟固定的不一样，记一条改动（"开班 ¥500 → ¥0"），
 *   堵"开班时填成 0、交班时把多出来的拿走"这个口子。自动开的班直接用固定备用金。
 * - 开班以后只有店主能改，每改一次记一条（谁、几点、从多少改成多少），交班单上写出来。
 *
 * 现金支出（营业中从钱箱里临时花的现金，买冰块、买水果）：
 * - 人人能记，要先开班（没班报"现在没有进行中的班"，不替人开班）；选类别（跟记账的零散开销同一套），备注可以不填。
 *   带操作编号的，回包丢了再点认得出是同一次；这期间那一班被交掉了也认得出（回那一笔，不报没开班，见 addExpense）。
 * - 只能删自己记的，店主能删任何人的。删了不真删：记下谁几点删的，划线显示，不算进应有现金。
 * - 没有交班权限的人在交班页只看得到自己记的（看不到这一班的钱）。
 *
 * 哪一样算哪一班：每一笔钱、每一次退单赠送、每一次结清和反结账、每一轮下单、现金支出、存取酒，
 * 发生的那一刻就记下当时那一班（见 BarShiftLock）。交班单按这个编号算，不按时间算。
 *
 * 交班单（Report）有：本班实收和四种收款方式；单数和打折、减免、抹零、预设优惠（从结清记录算：结清正、反结账负）；
 * 赠送、退单、退款，其中整单作废几单（点过酒、全退掉又撤了台的，只数单数，钱已经在退单里）；
 * 这一班里的每一次反结账；没结的单逐张列；退单赠送、退款逐条带原因；
 * 现金这一本账（应有现金 = 备用金 + 现金收入 − 现金退款 − 现金支出，只算没删的）和改动记录；
 * 每个人的业绩；谁给了多少优惠、送了退了多少、收了几张团购券；最后是增值模块加的块（BarShiftReportHook，现在只有存酒）。
 *
 * 优惠、送退（整改 D）：
 * - 打折、减免、抹零、预设优惠（打折满减）分开列，各记在给的人头上：打折按结清记录的 rate_by，减免按 reduce_by，抹零按 wipe_by，
 *   预设优惠按 promo_by（店长打的 8 折记店长，店主顺手抹的零记店主）。反结账记录原样抄了这四个人，冲回原来那几个人头上。
 *   整改 D 之前的结清记录只记了最后改的人（discount_by），没记分开的人时按它记。
 * - "优惠"那一格是预设优惠一共用了几次、让了多少：打折满减（让了 0 元的不算一次）加上按优惠送的酒（送了又退的冲掉钱、不减次数），
 *   每一条一行（BarStatsService.promoUsageOf）；每个人那一行的"优惠"= 他用的打折满减让的 + 他按优惠送出去的酒。
 * - 赠送只算手动送的，扣掉送了又退的（那杯算退单，冲回原来送的人）；送在上一班、退在这一班的，这一班的赠送是负的。
 *   退单全算，其中出品后退单列，记在动手退的人头上（BarStatsService.lossesOf）。
 * - 退单赠送明细每条带上出品后退、谁把它记为未出品、按哪条优惠送的。
 *
 * 团购券那一块（整改 C，免费核心，直接算在这里，见 fillGroupon）：
 * - 按平台列张数和金额，手填的单列：本班收的减本班退的（净数，一张一笔），拿去跟美团经营宝、抖音来客当天的验券记录比；
 *   结清后在本班退的以前收的券，在本班记负数。这几行的金额加起来 = 交班单上的"团购券"。
 * - 其中退券几张；每个人收了几张、其中手填几张（毛数，看谁收得特别多，防把现金记成团购券）；逐条明细（同一次记的几张合成一行）。
 * - 团购优惠（代金券抵掉的 − 售价）按结清的班算，结清记正的、反结账记负的，跟打折、减免、抹零一样；钱算在收到的那一班。
 *
 * 交班和改备用金都认班次编号：按编号锁住那一班，已经交了的报"这一班已经交了，刷新后再看"
 * （防手机停在旧页面上，旧班其实已经在平板上交了、又自动开了新班，一点交掉的是新班）。
 * 交班要等所有按住这一班的操作做完才算账，算好整张存下来，之后不再变。没结的单不拦着交班，带到下一班。
 *
 * 交班后店主能改：实点现金、备用金，补记、删现金支出（单子上的错走反结账）。每次留痕；
 * 只重算存下来的交班单里现金那一块（备用金、现金支出、应有现金、差额、改动记录），收款、单数、业绩这些不动。
 *
 * 交班记录：交了的班按编号从新到旧（班是一个接一个开的，编号的顺序就是先后），一次 20 班，带上一页最后一班的编号往前翻。
 * 营业中也能翻。
 */
@Service
public class BarShiftService {

    /** 交班记录一页几班 */
    public static final int PAGE_SIZE = 20;

    @Resource
    private BarShiftMapper shiftMapper;
    @Resource
    private BarDailyCloseMapper dailyCloseMapper;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarPrinterService printerService;
    @Resource
    private BarCashExpenseMapper expenseMapper;
    @Resource
    private BarShiftChangeLogMapper changeLogMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarPaymentMapper paymentMapper;
    @Resource
    private BarRefundMapper refundMapper;
    @Resource
    private BarOrderAdjustMapper adjustMapper;
    @Resource
    private BarPayService payService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStockService stockService;
    @Resource
    private BarStatsService statsService;
    @Resource
    private BarSettleService settleService;
    @Resource
    private BarShiftLock shiftLock;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarPermService permService;
    @Resource
    private BarStaffNameService staffNameService;
    @Resource
    private ApplicationContext applicationContext;
    @Resource
    private TransactionTemplate transactionTemplate;
    @Resource
    private PlatformTransactionManager transactionManager;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarDailyCloseService dailyCloseService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private BarMcpWebhookService mcpWebhookService;

    private TransactionTemplate rcTx;

    @PostConstruct
    void initShiftTx() {
        TransactionTemplate tt = new TransactionTemplate(transactionManager);
        tt.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
        this.rcTx = tt;
    }

    /** 现在进行中的班，没有就是空 */
    public BarShiftDO getOpen() {
        return shiftMapper.selectOne(BarShiftDO::getStatus, BarShiftDO.STATUS_OPEN);
    }

    /** 0.6.10 某个营业日里开班备用金跟固定备用金不一致的记录（老板风控日志用），新的在前 */
    public List<BarShiftChangeLogDO> openFloatChangesOn(LocalDate day) {
        List<Long> shiftIds = shiftMapper.selectList(new LambdaQueryWrapperX<BarShiftDO>().eq(BarShiftDO::getBizDate, day))
                .stream().map(BarShiftDO::getId).toList();
        if (shiftIds.isEmpty()) {
            return List.of();
        }
        return changeLogMapper.selectList(new LambdaQueryWrapperX<BarShiftChangeLogDO>()
                .in(BarShiftChangeLogDO::getShiftId, shiftIds)
                .eq(BarShiftChangeLogDO::getField, BarShiftChangeLogDO.FIELD_FLOAT)
                .eq(BarShiftChangeLogDO::getStage, BarShiftChangeLogDO.STAGE_OPEN)
                .orderByDesc(BarShiftChangeLogDO::getId));
    }

    public BarShiftDO get(Long id) {
        BarShiftDO shift = id == null ? null : shiftMapper.selectById(id);
        if (shift == null) {
            throw exception(SHIFT_NOT_EXISTS);
        }
        return shift;
    }

    public static boolean isOpen(BarShiftDO shift) {
        return shift != null && Integer.valueOf(BarShiftDO.STATUS_OPEN).equals(shift.getStatus());
    }

    // ========== 开班、备用金 ==========

    /**
     * 开班，人人能点。floatAmount 是备用金（分），不填就用门店设置里的固定备用金；填得跟固定的不一样，在同一个事务里记一条改动。
     * 已经有班了报"已经开班了"：先普通读看一眼，没有就直接插，撞唯一键也报这句（不用加锁读，不会有间隙锁）。返回这一班的编号
     */
    public Long open(Integer floatAmount) {
        if (getOpen() != null) {
            throw exception(SHIFT_ALREADY_OPEN);
        }
        // 6.2（2026-12-10 改，Gemini 验收第 2 项）：上一班等着老板验收也照样能开下一班。
        // 以前这里拦着，老板半夜睡着没验收，第二天全店开不了班、收不了钱。验收只是老板事后签字，不卡营业
        int fixed = shopSettingService.fixedFloat();
        int amount = floatAmount == null ? fixed : floatAmount;
        // 0.6.10 防无现金权限人乱改备用金：传了跟固定备用金不一样的数，必须能经手现金（改动同时进交班单和老板风控日志）
        if (floatAmount != null && amount != fixed) {
            permService.requireCash("修改开班备用金");
        }
        // 1.5.0 Slice 4（L3 双红队 P0-2）+ L3+ P1-1：在事务外获取单店 EOD 互斥锁（Redis 优先，异常降级 MySQL GET_LOCK），
        // 内部以 ISOLATION_READ_COMMITTED 单连接完成 bizDate 判定与插入提交后再释锁，彻底消除 Write Skew 与 Redis 抖动阻断
        Long tenantId = TenantContextHolder.getTenantId();
        BarDailyCloseService.EodLock eodLock = dailyCloseService.acquireEodLockForShiftOpen(tenantId);
        if (eodLock == null) {
            throw exception(SHIFT_BUSY);
        }
        try {
            return rcTx.execute(tx -> {
                LocalDateTime now = LocalDateTime.now();
                BarShiftDO shift = new BarShiftDO();
                shift.setStatus(BarShiftDO.STATUS_OPEN);
                shift.setOpenKey(1);
                shift.setFloatAmount(amount);
                shift.setAutoOpened(false);
                shift.setOpenedBy(SecurityFrameworkUtils.getLoginUserId());
                shift.setOpenedAt(now);
                shift.setBizDate(bizDayService.resolveBizDateForNewShiftLocked(tenantId, now));
                try {
                    shiftMapper.insert(shift);
                } catch (DuplicateKeyException e) {
                    throw exception(SHIFT_ALREADY_OPEN);
                }
                if (amount != fixed) {
                    logChange(shift.getId(), BarShiftChangeLogDO.FIELD_FLOAT, BarShiftChangeLogDO.STAGE_OPEN, fixed, amount, now);
                }
                return shift.getId();
            });
        } finally {
            dailyCloseService.releaseEodLock(eodLock);
        }
    }

    /**
     * 营业中改备用金。只有店主（控制器拦）。认班次编号：按编号锁住那一班（这次操作在数据库里做的第一件事），
     * 不是进行中的报"这一班已经交了"。每改一次记一条改动；一样的数不记
     */
    public void setFloat(Long shiftId, int amount) {
        transactionTemplate.executeWithoutResult(tx -> {
            BarShiftDO shift = lockShift(shiftId);
            if (!isOpen(shift)) {
                throw exception(SHIFT_CHANGED);
            }
            int from = nz(shift.getFloatAmount());
            if (from == amount) {
                return;
            }
            BarShiftDO update = new BarShiftDO();
            update.setId(shift.getId());
            update.setFloatAmount(amount);
            shiftMapper.updateById(update);
            logChange(shift.getId(), BarShiftChangeLogDO.FIELD_FLOAT, BarShiftChangeLogDO.STAGE_RUNNING, from, amount, LocalDateTime.now());
        });
    }

    // ========== 交班后店主改账 ==========

    /**
     * 交班后改实点现金或备用金。只有店主（控制器拦）。field：1 备用金 2 实点现金（见 BarShiftChangeLogDO）。
     * 按编号锁住那一班，必须是已交班的（进行中的报"这一班还没交"，营业中改备用金走 setFloat）。
     * 记一条改动，重算存下来的交班单里现金那一块。一样的数不记
     */
    public void amend(Long shiftId, int field, int amount) {
        if (field != BarShiftChangeLogDO.FIELD_FLOAT && field != BarShiftChangeLogDO.FIELD_CASH_COUNTED) {
            throw new IllegalArgumentException("只能改备用金或实点现金：" + field);
        }
        transactionTemplate.executeWithoutResult(tx -> {
            BarShiftDO shift = lockShift(shiftId);
            if (isOpen(shift)) {
                throw exception(SHIFT_NOT_CLOSED);
            }
            boolean isFloat = field == BarShiftChangeLogDO.FIELD_FLOAT;
            int from = isFloat ? nz(shift.getFloatAmount()) : nz(shift.getCashCounted());
            if (from == amount) {
                return;
            }
            LambdaUpdateWrapper<BarShiftDO> update = new LambdaUpdateWrapper<BarShiftDO>().eq(BarShiftDO::getId, shift.getId());
            if (isFloat) {
                update.set(BarShiftDO::getFloatAmount, amount);
                shift.setFloatAmount(amount);
            } else {
                update.set(BarShiftDO::getCashCounted, amount);
                shift.setCashCounted(amount);
            }
            shiftMapper.update(null, update);
            logChange(shift.getId(), field, BarShiftChangeLogDO.STAGE_CLOSED, from, amount, LocalDateTime.now());
            recalcCash(shift);
        });
    }

    // ========== 现金支出 ==========

    /**
     * 记一笔现金支出。category：1 进货 2 冰块水果 3 维修 4 其他（见 BarCashExpenseDO）；note 可以不填。
     * shiftId 空：记在进行中的这一班，人人能记；没有进行中的班报"现在没有进行中的班"。按住这一班，交班要等这一笔记完。
     * shiftId 是交了的班：给那一班补记，只有店主；锁住那一班（事务里第一件事，见 recalcCash），记完重算那一班存下来的现金那一块。
     * shiftId 是进行中的这一班：跟不带一样。
     * requestId：同一个编号只记一笔（防连点、防重试）；编号用过、填的却不一样，报"操作编号重复了"。返回这一笔的编号。
     * 不带 shiftId、现在又没有进行中的班时，带了编号的先看这个编号是不是已经记上了（见 doneWhileClosed）：
     * 回包丢了、这期间这一班被交掉，再点一次要回"记成了"，不能报"现在没有进行中的班"——店员会以为没记上，
     * 改成零散开销再记一遍，同一笔钱在记账里就算了两遍（交班单那一班扣的是对的，记账多一笔）
     */
    public Long addExpense(int amount, int category, String note, String requestId, Long shiftId) {
        String text = StrUtil.blankToDefault(StrUtil.trim(note), null);
        String rid = StrUtil.blankToDefault(StrUtil.trim(requestId), null);
        try {
            return transactionTemplate.execute(tx -> {
                if (shiftId == null) {
                    BarShiftLock.Held held = shiftLock.requireOpen();
                    return insertExpense(held.id(), held.bizDate(), amount, category, text, rid, null).id();
                }
                BarShiftDO shift = lockShift(shiftId);
                LocalDate bizDate = BarBizDayService.bizDateOf(shift);
                if (isOpen(shift)) {
                    return insertExpense(shift.getId(), bizDate, amount, category, text, rid, shift.getId()).id();
                }
                permService.requireOwner("改交了的班");
                Inserted done = insertExpense(shift.getId(), bizDate, amount, category, text, rid, shift.getId());
                if (done.fresh()) {
                    recalcCash(shift);
                }
                return done.id();
            });
        } catch (ServiceException e) {
            if (shiftId != null || rid == null || !Objects.equals(e.getCode(), SHIFT_NOT_OPEN.getCode())) {
                throw e;
            }
            Long done = doneWhileClosed(rid, amount, category, text);
            if (done == null) {
                throw e;
            }
            return done;
        }
    }

    /**
     * 记现金支出时没有进行中的班，但带了操作编号：这个编号是不是已经记上了（回包丢了，这期间那一班被交掉了）。
     * 在事务外面按编号查（上面的事务已经回滚，这条路上没有可锁的东西；读到的是最新提交的），比法跟撞唯一索引以后一样
     * （同一个人，金额、类别、说明一样；不比班次：它记在刚交掉的那一班里）。是同一次回那一笔的编号；没记过回空（照旧报没开班）；
     * 记过、填的不一样报"操作编号重复了"
     */
    private Long doneWhileClosed(String requestId, int amount, int category, String note) {
        BarCashExpenseDO done = expenseMapper.selectOne(new LambdaQueryWrapperX<BarCashExpenseDO>()
                .eq(BarCashExpenseDO::getRequestId, requestId));
        if (done == null) {
            return null;
        }
        if (!sameExpense(done, SecurityFrameworkUtils.getLoginUserId(), amount, category, note, null)) {
            throw exception(REQUEST_ID_REUSED);
        }
        return done.getId();
    }

    /** 记下的一笔：编号，是不是这一次新记的（同一个操作编号重复来的不是） */
    private record Inserted(Long id, boolean fresh) {
    }

    /**
     * 插一笔现金支出。撞了操作编号的唯一索引：用加锁读查出那一笔（普通读可能看不到别人刚提交的），
     * 同一个人、同样的金额类别备注（带了班次的还要同一班）就当是同一次，原样返回；不一样报"操作编号重复了"
     */
    private Inserted insertExpense(Long shiftId, LocalDate bizDate, int amount, int category, String note,
                                   String requestId, Long askedShiftId) {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        BarCashExpenseDO expense = new BarCashExpenseDO();
        expense.setShiftId(shiftId);
        expense.setAmount(amount);
        expense.setCategory(category);
        expense.setNote(note);
        expense.setSpentBy(userId);
        expense.setSpentAt(LocalDateTime.now());
        expense.setBizDate(bizDate);
        expense.setRequestId(requestId);
        try {
            expenseMapper.insert(expense);
            return new Inserted(expense.getId(), true);
        } catch (DuplicateKeyException e) {
            if (requestId == null) {
                throw e;
            }
            BarCashExpenseDO done = expenseMapper.selectOne(new LambdaQueryWrapperX<BarCashExpenseDO>()
                    .eq(BarCashExpenseDO::getRequestId, requestId).last("FOR SHARE"));
            if (done == null || !sameExpense(done, userId, amount, category, note, askedShiftId)) {
                throw exception(REQUEST_ID_REUSED);
            }
            return new Inserted(done.getId(), false);
        }
    }

    /** 同一个操作编号记下的那一笔，跟这一次填的是不是同一次：同一个人，金额、类别、说明一样（带了班次的还要同一班） */
    private static boolean sameExpense(BarCashExpenseDO done, Long userId, int amount, int category, String note, Long askedShiftId) {
        return Objects.equals(done.getSpentBy(), userId)
                && Objects.equals(done.getAmount(), amount) && Objects.equals(done.getCategory(), category)
                && Objects.equals(done.getNote(), note)
                && (askedShiftId == null || askedShiftId.equals(done.getShiftId()));
    }

    /**
     * 删一笔现金支出。不真删：记下谁几点删的，划线显示，不算进应有现金。
     * 先在事务外面查出这一笔属于哪一班、那一班交了没有，两条路分开走：
     * - 进行中的班：记的人自己或店主能删；按住这一班，交班要等它删完。按住的已经不是它（刚被交掉了）报"这一班已经交了"，页面刷新后再删。
     * - 交了的班（交了不会再开）：只有店主能删；进了事务第一件事就是锁住那一班，删完重算那一班存下来的现金那一块。
     *   锁那一班之前不能先做别的读：重算用的是普通读，要是先读过别的，锁到手以后读到的还是等锁之前的旧数，
     *   看不到别人刚给这一班补记的那一笔，存下来的现金支出、差额就错了（核对时抓到的，见 bar-shift-amend 的并发测试）。
     * 两个人同时删同一笔：只改"还没删的"那一行，后一个改到 0 行，报"这笔已经删过了"，不会把前一个的删除人盖掉
     */
    public void deleteExpense(Long id) {
        BarCashExpenseDO expense = id == null ? null : expenseMapper.selectById(id);
        if (expense == null) {
            throw exception(SHIFT_EXPENSE_NOT_EXISTS);
        }
        BarShiftDO seen = get(expense.getShiftId());
        if (!isOpen(seen)) {
            permService.requireOwner("改交了的班");
            transactionTemplate.executeWithoutResult(tx -> {
                BarShiftDO shift = lockShift(seen.getId());
                markRemoved(expense.getId());
                recalcCash(shift);
            });
            return;
        }
        transactionTemplate.executeWithoutResult(tx -> {
            BarShiftLock.Held held = shiftLock.holdIfOpen();
            if (held == null || !held.id().equals(seen.getId())) {
                throw exception(SHIFT_CHANGED);
            }
            if (!permService.current().isOwner()
                    && !Objects.equals(expense.getSpentBy(), SecurityFrameworkUtils.getLoginUserId())) {
                throw exception(SHIFT_EXPENSE_NOT_YOURS);
            }
            markRemoved(expense.getId());
        });
    }

    private void markRemoved(Long id) {
        int rows = expenseMapper.update(null, new LambdaUpdateWrapper<BarCashExpenseDO>()
                .eq(BarCashExpenseDO::getId, id).isNull(BarCashExpenseDO::getRemovedAt)
                .set(BarCashExpenseDO::getRemovedBy, SecurityFrameworkUtils.getLoginUserId())
                .set(BarCashExpenseDO::getRemovedAt, LocalDateTime.now()));
        if (rows == 0) {
            throw exception(SHIFT_EXPENSE_REMOVED);
        }
    }

    /** 一班的现金支出，带删掉的（页面上划线），按记的先后 */
    public List<BarCashExpenseDO> getExpenseList(Long shiftId) {
        return expenseMapper.selectList(new LambdaQueryWrapperX<BarCashExpenseDO>()
                .eq(BarCashExpenseDO::getShiftId, shiftId).orderByAsc(BarCashExpenseDO::getId));
    }

    /** 一班没删的现金支出一共多少 */
    private int activeExpenseSum(Long shiftId) {
        return expenseMapper.selectList(new LambdaQueryWrapperX<BarCashExpenseDO>()
                        .eq(BarCashExpenseDO::getShiftId, shiftId).isNull(BarCashExpenseDO::getRemovedAt))
                .stream().mapToInt(e -> nz(e.getAmount())).sum();
    }

    // ========== 交班 ==========

    /** 1.4.0 Slice 6：班次结班事务快照（供盲盘交班与收银日结统一复用，0 重复算账） */
    public record ClosedShiftSnap(Long shiftId, LocalDate bizDate, int cashCounted, int cashExpected,
                                  int cashDiff, LocalDateTime closedAt) {}

    /**
     * 交班：填实际点出来的现金，把这一班的账算好存下来，这一班结束。返回这一班的编号。
     * 认班次编号：按编号锁住那一班，已经交了的报"这一班已经交了"。
     */
    public Long close(Long shiftId, int cashCounted) {
        return closeInternal(shiftId, cashCounted, false).shiftId();
    }

    private ClosedShiftSnap closeInternal(Long shiftId, int cashCounted, boolean blind) {
        return transactionTemplate.execute(tx -> {
            // 先把这一班锁住：两个人同时交班只有一个成功；按住这一班的操作（收钱、退钱、记支出、存取酒……）
            // 要等它们做完才轮到这里，这一班的账才算得全
            BarShiftDO shift = lockShift(shiftId);
            return closeLockedInTx(shift, cashCounted, blind);
        });
    }

    /**
     * 在已持有目标班次 FOR UPDATE 独占锁的活动事务内原子完成结班（供交班、盲盘交班与收银日结共用）。
     * blind=true 时同步写 blind=true、accept_pending=true 推老板验收，并触发日结库存单（XS/CJ/HS）与事务提交后异步打单。
     */
    ClosedShiftSnap closeLockedInTx(BarShiftDO shift, int cashCounted, boolean blind) {
        return closeLockedInTx(shift, cashCounted, blind, SecurityFrameworkUtils.getLoginUserId());
    }

    /** 1.5.0 Slice 4：支持定时自动日结（systemCall，operatorId=0L 时 closed_by 留空无 NPE） */
    ClosedShiftSnap closeLockedInTx(BarShiftDO shift, int cashCounted, boolean blind, Long operatorId) {
        return closeLockedInTx(shift, cashCounted, blind, operatorId, null);
    }

    /** 1.5.0 Slice 4（Helium P2-5）：支持复用外层已计算的交班报表，避免 systemCall 重复 compute */
    ClosedShiftSnap closeLockedInTx(BarShiftDO shift, int cashCounted, boolean blind, Long operatorId, Report precomputedReport) {
        if (!isOpen(shift)) {
            throw exception(SHIFT_CHANGED);
        }
        // 1.1.0 Batch 3：存在待审核盘点单（PD status=0）时硬拦截日结交班，无待审盘点单时 100% 兼容放行
        stockService.requireNoPendingCheckDoc();
        Report report = precomputedReport != null ? precomputedReport : compute(shift);
        LocalDateTime closedAt = LocalDateTime.now();
        int cashExpected = report.getCashExpected();
        int cashDiff = cashCounted - cashExpected;
        Long closedBy = (operatorId != null && operatorId > 0L) ? operatorId : null;
        LambdaUpdateWrapper<BarShiftDO> upd = new LambdaUpdateWrapper<BarShiftDO>()
                .eq(BarShiftDO::getId, shift.getId())
                .set(BarShiftDO::getStatus, BarShiftDO.STATUS_CLOSED)
                .set(BarShiftDO::getOpenKey, null)
                .set(BarShiftDO::getClosedBy, closedBy)
                .set(BarShiftDO::getClosedAt, closedAt)
                .set(BarShiftDO::getCashCounted, cashCounted)
                .set(BarShiftDO::getReceivedAmount, report.getReceived())
                .set(BarShiftDO::getCashDiff, cashDiff);
        if (blind) {
            upd.set(BarShiftDO::getBlind, true)
                    .set(BarShiftDO::getAcceptPending, true);
        }
        shiftMapper.update(null, upd);
        // 交班单是一整块 JSON，用实体来存，让框架帮着转
        BarShiftDO update = new BarShiftDO();
        update.setId(shift.getId());
        update.setReport(report);
        shiftMapper.updateById(update);
        // 1.1.0 Batch 3：日结事务内原子生成 XS 销售出库 / CJ 存酒入库（需开开关）/ HS 剩余回收统一入库
        stockService.onShiftClosedInTx(shift);
        // 1.3.0 Slice 6A：事务提交后异步打印收银台日结/交班单（盲盘模式严守红线隐藏应有现金与差额）
        printerService.dispatchShiftCloseAfterCommit(shift, report, cashCounted, blind);
        if (mcpWebhookService != null) {
            Long tid = cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.getTenantId();
            Map<String, Object> ev = new java.util.LinkedHashMap<>();
            ev.put("shiftId", shift.getId());
            ev.put("bizDate", shift.getBizDate() == null ? null : shift.getBizDate().toString());
            ev.put("receivedAmountFen", report.getReceived());
            ev.put("cashExpectedFen", cashExpected);
            ev.put("cashCountedFen", cashCounted);
            ev.put("cashDiffFen", cashDiff);
            mcpWebhookService.dispatchEventAfterCommit(tid, "shop", "daily.close_digest", ev);
            if (blind) {
                Map<String, Object> blindEv = new java.util.LinkedHashMap<>();
                blindEv.put("shiftId", shift.getId());
                blindEv.put("cashCountedFen", cashCounted);
                blindEv.put("cashDiffFen", cashDiff);
                mcpWebhookService.dispatchEventAfterCommit(tid, "shop", "shift.blind_pending_accept", blindEv);
            }
        }
        return new ClosedShiftSnap(shift.getId(), BarBizDayService.bizDateOf(shift),
                cashCounted, cashExpected, cashDiff, closedAt);
    }

    // ========== 6.2 盲盘交班、老板验收 ==========

    /**
     * 盲盘交班：跟交班一样把这一班的账存下来，另外记上"盲盘交的、等老板验收"。返回现金差额（实点 − 应有，分）：
     * 交之前店员看不到应有多少，交完才告诉他差多少。人人能交（他只填了一个数）。
     * 交班后不阻断营业，下一班随时可手动开班或收首笔钱自动开班（老板验收仅作事后签字留痕）；没结的桌留在桌上，下一班接着收。
     */
    public int blindClose(Long shiftId, int cashCounted) {
        ClosedShiftSnap snap = closeInternal(shiftId, cashCounted, true);
        return snap == null ? 0 : snap.cashDiff();
    }

    /** 6.2 风控：某个营业日里盲盘交的班，新的在前 */
    public List<BarShiftDO> blindShiftsOn(LocalDate day) {
        return shiftMapper.selectList(new LambdaQueryWrapperX<BarShiftDO>()
                .eq(BarShiftDO::getBizDate, day).eq(BarShiftDO::getBlind, true).orderByDesc(BarShiftDO::getId));
    }

    /** 等老板验收的交班单里最早的那一张（老板一张张按先后验）。没有是空 */
    public BarShiftDO pendingAccept() {
        return shiftMapper.selectOne(new LambdaQueryWrapperX<BarShiftDO>()
                .eq(BarShiftDO::getAcceptPending, true).orderByAsc(BarShiftDO::getId).last("LIMIT 1"));
    }

    /** 等老板验收的交班单一共几张（老板好几天没看，会攒下几张） */
    public long pendingAcceptCount() {
        return shiftMapper.selectCount(BarShiftDO::getAcceptPending, true);
    }

    /**
     * 老板验收一班盲盘交的交班单：只是签字留痕（谁、几点验的），消掉"待验收"。返回验收的这一班的编号。
     * 2026-12-10 改（Gemini 验收第 2 项）：不再顺带开下一班。交了班以后下一班随时能开（收第一笔钱时自动开），验收不卡营业
     */
    public Long accept(Long shiftId) {
        transactionTemplate.executeWithoutResult(tx -> {
            BarShiftDO shift = lockShift(shiftId);
            if (shift == null || !Boolean.TRUE.equals(shift.getAcceptPending())) {
                throw exception(SHIFT_NOT_PENDING);
            }
            shiftMapper.update(null, new LambdaUpdateWrapper<BarShiftDO>()
                    .eq(BarShiftDO::getId, shiftId)
                    .set(BarShiftDO::getAcceptPending, false)
                    .set(BarShiftDO::getAcceptedBy, SecurityFrameworkUtils.getLoginUserId())
                    .set(BarShiftDO::getAcceptedAt, LocalDateTime.now()));
        });
        return shiftId;
    }

    /** 盲盘交班面板上给店员看的几个数（不含现金收了多少、应有多少）：备用金、现金退款、现金支出 */
    public int[] blindParts(BarShiftDO shift) {
        Report r = compute(shift);
        return new int[]{r.getFloatAmount(), r.getCashRefund(), r.getCashExpense()};
    }

    /** 交了的班，按编号从新到旧，一次 20 班。beforeId：上一页最后一班的编号，往前翻；不带就是最新的一页 */
    public List<BarShiftDO> getClosedList(Long beforeId) {
        return shiftMapper.selectList(new LambdaQueryWrapperX<BarShiftDO>()
                .eq(BarShiftDO::getStatus, BarShiftDO.STATUS_CLOSED)
                .ltIfPresent(BarShiftDO::getId, beforeId)
                .orderByDesc(BarShiftDO::getId)
                .last("LIMIT " + PAGE_SIZE));
    }

    /**
     * 一班的账。已经交了的班直接用当时存下来的（交班后店主改账只重算过现金那一块）；进行中的班现算。
     * 哪一样算这一班，看它上面记的班次编号（发生的那一刻记下的），不看时间。
     */
    public Report report(BarShiftDO shift) {
        if (!isOpen(shift) && shift.getReport() != null) {
            return shift.getReport();
        }
        return compute(shift);
    }

    /** 一班的备用金、实点现金改动记录，按先后 */
    public List<ChangeLine> getChangeList(Long shiftId) {
        Map<Long, String> names = new HashMap<>();
        return changeLogMapper.selectList(new LambdaQueryWrapperX<BarShiftChangeLogDO>()
                        .eq(BarShiftChangeLogDO::getShiftId, shiftId).orderByAsc(BarShiftChangeLogDO::getId))
                .stream().map(c -> {
                    ChangeLine line = new ChangeLine();
                    line.setField(c.getField());
                    line.setStage(c.getStage());
                    line.setFromAmount(nz(c.getFromAmount()));
                    line.setToAmount(nz(c.getToAmount()));
                    line.setChangedByName(name(names, c.getChangedBy()));
                    line.setChangedAt(c.getChangedAt());
                    return line;
                }).collect(Collectors.toCollection(ArrayList::new));
    }

    /**
     * 交了的一班里结的单，后来被反结账的（现查，不改存下来的交班单）：桌号、谁、几点、改前应收，重新结清了还有改后应收。
     * 在这一班里自己反结账的不算（那些已经在交班单的"反结账"里了）。晚的在前
     */
    public List<ReopenLine> laterReopens(BarShiftDO shift) {
        List<ReopenLine> lines = new ArrayList<>();
        if (isOpen(shift)) {
            return lines;
        }
        List<BarOrderSettleDO> settles = settleService.listByShift(shift.getId()).stream().filter(BarSettleService::isSettle).toList();
        if (settles.isEmpty()) {
            return lines;
        }
        Set<Long> reversed = settleService.reversed(settles.stream().map(BarOrderSettleDO::getId).toList());
        Map<Long, String> names = new HashMap<>();
        Map<Long, List<BarOrderSettleDO>> byOrder = new HashMap<>();
        for (BarOrderSettleDO s : settles) {
            if (!reversed.contains(s.getId())) {
                continue;
            }
            List<BarOrderSettleDO> history = byOrder.computeIfAbsent(s.getOrderId(), settleService::listByOrder);
            history.stream()
                    .filter(v -> BarSettleService.isReopen(v) && s.getId().equals(v.getRefId()) && !shift.getId().equals(v.getShiftId()))
                    .findFirst()
                    .ifPresent(v -> lines.add(reopenLine(v, history, names)));
        }
        lines.sort(Comparator.comparing(ReopenLine::getOperatedAt, Comparator.nullsLast(Comparator.reverseOrder())));
        return lines;
    }

    /**
     * 现在还没结的单：交班单的"未结"那一块、小结的"还有几单没结"都调这一个方法，口径一样（整改 E 从算交班单里抽出来的，数不变）。
     * 进行中的单里还差大于 0 的，加上反结账中的（反结账中的就算还差 0、甚至多收着，也列上、算一单，只是不加进还差多少）。
     * 刚开台、没点酒（还差 0）的不算。按开台先后逐张列。数的是单不是桌：反结账中、已经清了台的旧单跟桌上的新单可以是同一个桌号
     */
    public Unpaid unpaidNow() {
        List<UnpaidLine> lines = new ArrayList<>();
        int amount = 0;
        for (BarOrderDO o : orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN)
                .orderByAsc(BarOrderDO::getOpenedAt).orderByAsc(BarOrderDO::getId))) {
            int remaining = payService.quote(o).getRemaining();
            boolean reopened = BarSettleService.inReopen(o);
            if (remaining <= 0 && !reopened) {
                continue;
            }
            UnpaidLine line = new UnpaidLine();
            line.setOrderId(o.getId());
            line.setTableNo(o.getTableNo());
            line.setOpenedAt(o.getOpenedAt());
            line.setRemaining(remaining);
            line.setReopened(reopened);
            lines.add(line);
            if (remaining > 0) {
                amount += remaining;
            }
        }
        return new Unpaid(lines.size(), amount, lines);
    }

    /** 现在没结的单：几单、一共还差多少（单位：分，只加还差大于 0 的）、逐张 */
    public record Unpaid(int count, int amount, List<UnpaidLine> lines) {
    }

    // ========== 算账 ==========

    /** 现算一班的账 */
    private Report compute(BarShiftDO shift) {
        Long shiftId = shift.getId();
        Report r = new Report();
        Map<Long, String> names = new HashMap<>();
        Map<Long, OperatorLine> operators = new LinkedHashMap<>();

        // 收款：到账时记在这一班的
        Map<String, BarShiftDO.MethodLine> methodDetailMap = new LinkedHashMap<>();
        List<BarPaymentDO> payments = paymentMapper.selectList(new LambdaQueryWrapperX<BarPaymentDO>()
                .eq(BarPaymentDO::getStatus, BarPaymentDO.STATUS_RECEIVED).eq(BarPaymentDO::getShiftId, shiftId)
                .orderByAsc(BarPaymentDO::getId));
        for (BarPaymentDO p : payments) {
            int amt = nz(p.getAmount());
            boolean inRev = p.countsInRevenue();
            addByMethod(r, p.getMethod(), inRev, amt);
            addMethodDetail(methodDetailMap, p.getPayMethodId(), p.getPayMethodName(), p.getMethod(), p.getGrouponPlatform(), inRev, amt);
            if (Integer.valueOf(BarPaymentDO.METHOD_CASH).equals(p.getMethod()) && inRev) {
                r.setCashIn(r.getCashIn() + amt);
            }
        }

        // 退款、退单赠送、团购券：明细里要写是哪一桌
        List<BarRefundDO> refunds = refundMapper.selectList(new LambdaQueryWrapperX<BarRefundDO>()
                .eq(BarRefundDO::getShiftId, shiftId).orderByDesc(BarRefundDO::getId));
        List<BarOrderAdjustDO> adjusts = adjustMapper.selectList(new LambdaQueryWrapperX<BarOrderAdjustDO>()
                .eq(BarOrderAdjustDO::getShiftId, shiftId).orderByDesc(BarOrderAdjustDO::getId));
        Set<Long> orderIds = new HashSet<>();
        refunds.forEach(f -> orderIds.add(f.getOrderId()));
        adjusts.forEach(a -> orderIds.add(a.getOrderId()));
        payments.stream().filter(BarShiftService::isCoupon).forEach(p -> orderIds.add(p.getOrderId()));
        Map<Long, String> tableNos = tableNos(orderIds);

        Map<Long, Integer> refundPlatformMap = new HashMap<>();
        Set<Long> refGrouponPayIds = refunds.stream()
                .filter(f -> Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(f.getMethod()) && f.getPaymentId() != null)
                .map(BarRefundDO::getPaymentId).collect(Collectors.toSet());
        if (!refGrouponPayIds.isEmpty()) {
            paymentMapper.selectBatchIds(refGrouponPayIds).forEach(gp -> {
                if (gp != null && gp.getId() != null) {
                    refundPlatformMap.put(gp.getId(), gp.getGrouponPlatform());
                }
            });
        }
        for (BarRefundDO f : refunds) {
            int amount = nz(f.getAmount());
            boolean inRev = f.countsInRevenue();
            addByMethod(r, f.getMethod(), inRev, -amount);
            Integer gPlat = f.getPaymentId() == null ? null : refundPlatformMap.get(f.getPaymentId());
            addMethodDetail(methodDetailMap, f.getPayMethodId(), f.getPayMethodName(), f.getMethod(), gPlat, inRev, -amount);
            r.setRefundCount(r.getRefundCount() + 1);
            r.setRefundAmount(r.getRefundAmount() + amount);
            if (Integer.valueOf(BarPaymentDO.METHOD_CASH).equals(f.getMethod()) && inRev) {
                r.setCashRefund(r.getCashRefund() + amount);
            }
            OperatorLine op = operator(operators, f.getRefundedBy(), names);
            op.setRefundAmount(op.getRefundAmount() + amount);
            RefundLine line = new RefundLine();
            line.setId(f.getId());
            line.setOrderId(f.getOrderId());
            line.setTableNo(tableNos.getOrDefault(f.getOrderId(), ""));
            line.setMethod(f.getMethod());
            line.setPayMethodName(BarPayMethodService.displayName(f.getPayMethodName(), f.getMethod(), gPlat));
            line.setAmount(amount);
            line.setReason(f.getReason());
            line.setAfterSettle(Boolean.TRUE.equals(f.getAfterSettle()));
            line.setRefundedByName(name(names, f.getRefundedBy()));
            line.setRefundedAt(f.getRefundedAt());
            r.getRefunds().add(line);
        }
        r.setReceived(r.getWechat() + r.getAlipay() + r.getCash() + r.getGroupon() + r.getOtherRev());
        r.getMethodDetails().addAll(methodDetailMap.values().stream().filter(ml -> ml.getAmount() != 0).toList());

        // 单数、打折、减免、抹零、预设优惠（打折满减）：从结清记录算，结清正、反结账负（反结账把冲掉的那次结清原样抄了一份，正好抵掉）。
        // 四样各记在给的人头上（反结账记录也抄了这四个人，冲回原来那几个人头上）
        List<BarOrderSettleDO> settles = settleService.listByShift(shiftId);
        BarStatsService.Discounts discounts = BarStatsService.discountsOf(settles);
        r.setRateCount(discounts.getRateCount());
        r.setRateAmount(discounts.getRateAmount());
        r.setReduceCount(discounts.getReduceCount());
        r.setReduceAmount(discounts.getReduceAmount());
        r.setVoucherCount(discounts.getVoucherCount());
        r.setVoucherAmount(discounts.getVoucherAmount());
        r.setWipeCount(discounts.getWipeCount());
        r.setWipeAmount(discounts.getWipeAmount());
        r.setPromoOffCount(discounts.getPromoCount());
        r.setPromoOffAmount(discounts.getPromoAmount());
        r.setMemberPriceCount(discounts.getMemberPriceCount());
        r.setMemberPriceAmount(discounts.getMemberPriceAmount());
        r.setDiscountCount(discounts.getCount());
        r.setDiscountAmount(discounts.getAmount());
        for (BarOrderSettleDO s : settles) {
            int sign = BarSettleService.sign(s);
            r.setOrderCount(r.getOrderCount() + sign);
            int rateOff = nz(s.getRateOff());
            if (rateOff > 0) {
                Long by = giver(s.getRateBy(), s);
                if (by != null) {
                    OperatorLine op = operator(operators, by, names);
                    op.setRateOff(op.getRateOff() + sign * rateOff);
                }
            }
            int reduceOff = nz(s.getReduceOff());
            if (reduceOff > 0) {
                Long by = giver(s.getReduceBy(), s);
                if (by != null) {
                    OperatorLine op = operator(operators, by, names);
                    op.setReduceOff(op.getReduceOff() + sign * reduceOff);
                }
            }
            int wipeOff = nz(s.getWipeOff());
            if (wipeOff > 0) {
                Long by = giver(s.getWipeBy(), s);
                if (by != null) {
                    OperatorLine op = operator(operators, by, names);
                    op.setWipeOff(op.getWipeOff() + sign * wipeOff);
                }
            }
            int promoOff = nz(s.getPromoOff());
            if (promoOff > 0) {
                List<BarOrderSettleDO.PromoSnap> snaps = s.getPromosJson();
                if (snaps != null && !snaps.isEmpty()) {
                    for (BarOrderSettleDO.PromoSnap snap : snaps) {
                        int sOff = nz(snap.getOff());
                        if (sOff <= 0 || snap.getBy() == null) {
                            continue;
                        }
                        OperatorLine op = operator(operators, snap.getBy(), names);
                        op.setPromoOff(op.getPromoOff() + sign * sOff);
                        op.setPromoAmount(op.getPromoAmount() + sign * sOff);
                    }
                } else {
                    Long by = giver(s.getPromoBy(), s);
                    if (by != null) {
                        OperatorLine op = operator(operators, by, names);
                        op.setPromoOff(op.getPromoOff() + sign * promoOff);
                        op.setPromoAmount(op.getPromoAmount() + sign * promoOff);
                    }
                }
            }
        }
        // 这一班里的每一次反结账，晚的在前
        Map<Long, List<BarOrderSettleDO>> byOrder = new HashMap<>();
        for (int i = settles.size() - 1; i >= 0; i--) {
            BarOrderSettleDO v = settles.get(i);
            if (BarSettleService.isReopen(v)) {
                r.getReopens().add(reopenLine(v, byOrder.computeIfAbsent(v.getOrderId(), settleService::listByOrder), names));
            }
        }
        r.setReopenCount(r.getReopens().size());

        // 赠送、退单、出品后退：按原价算（BarStatsService.lossesOf）。赠送只算手动送的、扣掉送了又退的（冲回原来送的人），
        // 退单全算、其中出品后退单列（记在动手退的人头上）；按优惠送的算在"优惠"里（记在送的人头上）。退款上面已经记了，这里不再加
        BarStatsService.Losses losses = statsService.lossesOf(adjusts, refunds);
        r.setGiftCount(losses.getGiftCount());
        r.setGiftAmount(losses.getGiftAmount());
        r.setVoidCount(losses.getVoidCount());
        r.setVoidAmount(losses.getVoidAmount());
        r.setVoidMadeCount(losses.getVoidMadeCount());
        r.setVoidMadeAmount(losses.getVoidMadeAmount());
        losses.getByUser().forEach((userId, l) -> {
            if (l.getGiftAmount() == 0 && l.getVoidAmount() == 0 && l.getVoidMadeAmount() == 0 && l.getPromoGiftAmount() == 0) {
                return;
            }
            OperatorLine op = operator(operators, userId, names);
            op.setGiftAmount(op.getGiftAmount() + l.getGiftAmount());
            op.setVoidAmount(op.getVoidAmount() + l.getVoidAmount());
            op.setVoidMadeAmount(op.getVoidMadeAmount() + l.getVoidMadeAmount());
            op.setPromoAmount(op.getPromoAmount() + l.getPromoGiftAmount());
        });
        for (BarOrderAdjustDO a : adjusts) {
            AdjustLine line = new AdjustLine();
            line.setId(a.getId());
            line.setOrderId(a.getOrderId());
            line.setTableNo(tableNos.getOrDefault(a.getOrderId(), ""));
            line.setType(a.getType());
            line.setProductName(a.getProductName());
            line.setQuantity(nz(a.getQuantity()));
            line.setAmount(nz(a.getAmount()));
            line.setReason(a.getReason());
            line.setPromo(a.getPromoId() != null);
            line.setPromoName(a.getPromoName());
            // 一次退单拆成的几条：界面按 splitOf 合回一行（交班单整份存下，这两栏要跟着存）
            line.setFromGift(Boolean.TRUE.equals(a.getFromGift()));
            line.setSplitOf(a.getSplitOf());
            // 出品后退；退单时谁把已出品的一轮改成了"未出品"
            line.setAfterMade(Boolean.TRUE.equals(a.getAfterMade()));
            line.setMadeSetByName(a.getMadeSetBy() == null ? null : name(names, a.getMadeSetBy()));
            line.setOperatorName(name(names, a.getOperatedBy()));
            line.setOperatedAt(a.getOperatedAt());
            r.getAdjusts().add(line);
        }

        // 预设优惠（"优惠"那一格）：每一条用了几次、让了多少，让得多的在前
        for (BarStatsService.Usage u : statsService.promoUsageOf(settles, adjusts).values()) {
            PromoLine line = new PromoLine();
            line.setPromoId(u.getPromoId());
            line.setName(u.getName());
            line.setCount(u.getCount());
            line.setAmount(u.getAmount());
            r.getPromos().add(line);
            r.setPromoCount(r.getPromoCount() + u.getCount());
            r.setPromoAmount(r.getPromoAmount() + u.getAmount());
        }

        // 团购券：按平台列的净数、退券、团购优惠、逐条明细、每个人收了几张
        fillGroupon(r, payments, refunds, settles, tableNos, operators, names);

        // 其中整单作废：这一班撤台的、点过酒的单（酒全退掉了才撤得了台，钱已经在退单里），只数单数
        r.setCancelCount(cancelCount(shiftId));

        // 没结的单，逐张列（带到下一班）。反结账中的就算还差 0、甚至多收着，也列上（小结"还有几单没结"调同一个方法）
        Unpaid unpaid = unpaidNow();
        r.getUnpaid().addAll(unpaid.lines());
        r.setUnpaidCount(unpaid.count());
        r.setUnpaidAmount(unpaid.amount());

        // 现金这一本账
        r.setFloatAmount(nz(shift.getFloatAmount()));
        r.setCashExpense(activeExpenseSum(shiftId));
        // 0.6.0 会员卡的现金充值也是进钱箱的钱：算进应有现金（核心不认识会员卡，问 BarMemberHook）
        r.setCashTopup(applicationContext.getBeansOfType(BarMemberHook.class).values().stream().mapToInt(h -> h.cashTopupOfShift(shiftId)).sum());
        r.setCashExpected(r.getFloatAmount() + r.getCashIn() + r.getCashTopup() - r.getCashRefund() - r.getCashExpense());
        r.setChanges(getChangeList(shiftId));

        // 每个人的业绩（结清的单按点单的人摊；反结账冲掉，结清后的退款扣回）。客人自助（0 号）叫"客人自助"，排最后
        statsService.performanceOfShift(shiftId).forEach((userId, perf) -> {
            if (userId == null || (perf.getAmount() == 0 && perf.getOrderCount() == 0)) {
                return;
            }
            StaffLine line = new StaffLine();
            line.setUserId(userId);
            line.setName(name(names, userId));
            line.setAmount(perf.getAmount());
            line.setOrderCount(perf.getOrderCount());
            r.getStaff().add(line);
        });
        r.getStaff().sort(Comparator.comparing((StaffLine l) -> l.getUserId() == BarShareService.SELF_ORDER)
                .thenComparing(Comparator.comparingInt(StaffLine::getAmount).reversed())
                .thenComparing(StaffLine::getUserId));
        // 整单优惠合计 = 打折 + 减免 + 抹零 + 预设优惠的打折满减（四样各记在给的人头上，见上面）
        operators.values().forEach(op -> op.setDiscountAmount(op.getRateOff() + op.getReduceOff() + op.getWipeOff() + op.getPromoOff()));
        // 给过优惠又在这一班里被反结账冲平了的人，一样都没剩，就不列
        operators.values().stream()
                .filter(op -> op.getRateOff() != 0 || op.getReduceOff() != 0 || op.getWipeOff() != 0 || op.getPromoOff() != 0
                        || op.getPromoAmount() != 0 || op.getGiftAmount() != 0 || op.getVoidAmount() != 0 || op.getVoidMadeAmount() != 0
                        || op.getRefundAmount() != 0 || op.getCouponCount() != 0)
                .forEach(r.getOperators()::add);

        // 增值模块加的块：用到的时候才去找有哪些（核心不认识模块；这一班跟它无关的，它自己什么都不填。
        // 填不填看这一班有没有它的记录，不看现在开没开：存酒关了以后客人照样能取，取的也要进交班单）
        applicationContext.getBeansOfType(BarShiftReportHook.class).values().forEach(hook -> hook.fill(shift, r));
        return r;
    }

    /**
     * 交班单上团购那一块（整改 C，免费核心，直接算在这里，不走 BarShiftReportHook）。
     * payments 是到账时记在这一班的收款（已收的），refunds 是这一班的退款，settles 是这一班的结清和反结账记录。
     * - 按（平台，是不是手填）分行：本班收的团购券减本班退的，净数；一张一笔，张数就是笔数。
     *   退的按它退的那一笔收款的平台、记法减（结清后在本班退的以前收的券，在本班记负数）。整张退的算一张；
     *   以前退过一部分的老团购券（整改 C 之前允许）只减钱、不减张数。以前记的团购券没有平台，平台是空（界面写"平台未记"），算手填。
     *   一张没剩、一分没剩的行不列。所有行的金额加起来 = 交班单上的"团购券"。
     * - 其中退券：本班退了几张、多少（毛数）。
     * - 团购优惠：本班结清记录里的团购优惠，结清记正的、反结账记负的（跟打折、减免、抹零同一个算法）。
     * - 明细：本班收的团购券，同一次记的几张合成一行（groupon_batch_id），按记的先后；后来退了几张算到现在为止。
     * - 每个人：本班收了几张、其中手填几张（毛数，看谁收得特别多）。
     */
    private void fillGroupon(Report r, List<BarPaymentDO> payments, List<BarRefundDO> refunds, List<BarOrderSettleDO> settles,
                             Map<Long, String> tableNos, Map<Long, OperatorLine> operators, Map<Long, String> names) {
        Map<String, GrouponRow> rows = new HashMap<>();
        Map<Long, GrouponLine> lines = new LinkedHashMap<>();
        for (BarPaymentDO p : payments) {
            // Helium P1-2 / Carbon P2-3：仅统计计入实收的团购券，确保 Σ grouponRows == r.groupon 严格守恒
            if (!isCoupon(p) || !p.countsInRevenue()) {
                continue;
            }
            int amount = nz(p.getAmount());
            boolean manual = isManual(p);
            GrouponRow row = grouponRow(rows, p.getGrouponPlatform(), manual);
            row.setCount(row.getCount() + 1);
            row.setAmount(row.getAmount() + amount);
            OperatorLine op = operator(operators, p.getReceivedBy(), names);
            op.setCouponCount(op.getCouponCount() + 1);
            if (manual) {
                op.setCouponManualCount(op.getCouponManualCount() + 1);
            }
            Long batchId = p.getGrouponBatchId() != null ? p.getGrouponBatchId() : p.getId();
            GrouponLine line = lines.computeIfAbsent(batchId, id -> {
                GrouponLine l = new GrouponLine();
                l.setBatchId(id);
                l.setOrderId(p.getOrderId());
                l.setTableNo(tableNos.getOrDefault(p.getOrderId(), ""));
                l.setPlatform(p.getGrouponPlatform());
                l.setType(p.getGrouponType() == null ? BarPaymentDO.GROUPON_MANUAL : p.getGrouponType());
                l.setName(p.getGrouponName());
                l.setReceivedByName(name(names, p.getReceivedBy()));
                l.setReceivedAt(p.getPaidAt());
                return l;
            });
            line.setCount(line.getCount() + 1);
            line.setAmount(line.getAmount() + amount);
            if (Integer.valueOf(BarPaymentDO.GROUPON_VOUCHER).equals(p.getGrouponType())) {
                line.setOffset(line.getOffset() + nz(p.getCouponOffset()));
            }
            String tail = BarGrouponMath.codeTail(p.getCouponCode());
            if (tail != null) {
                line.getCodeTails().add(tail);
            }
            if (nz(p.getRefundedAmount()) > 0) {
                line.setRefundedCount(line.getRefundedCount() + 1);
            }
        }

        // 本班退的团购券：按它退的那一笔收款的平台、记法减（仅计入实收的团购退款）
        List<BarRefundDO> couponRefunds = refunds.stream()
                .filter(f -> Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(f.getMethod()) && f.countsInRevenue()).toList();
        if (!couponRefunds.isEmpty()) {
            Set<Long> paymentIds = couponRefunds.stream().map(BarRefundDO::getPaymentId).filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Long, BarPaymentDO> paid = paymentIds.isEmpty() ? java.util.Collections.emptyMap()
                    : paymentMapper.selectList(BarPaymentDO::getId, paymentIds)
                            .stream().collect(Collectors.toMap(BarPaymentDO::getId, p -> p, (a, b) -> a));
            for (BarRefundDO f : couponRefunds) {
                int amount = nz(f.getAmount());
                BarPaymentDO p = f.getPaymentId() == null ? null : paid.get(f.getPaymentId());
                // 整张退的算一张；以前退过一部分的老团购券只减钱
                int count = p != null && amount == nz(p.getAmount()) ? 1 : 0;
                GrouponRow row = grouponRow(rows, p == null ? null : p.getGrouponPlatform(), p == null || isManual(p));
                row.setCount(row.getCount() - count);
                row.setAmount(row.getAmount() - amount);
                r.setGrouponRefundCount(r.getGrouponRefundCount() + count);
                r.setGrouponRefundAmount(r.getGrouponRefundAmount() + amount);
            }
        }
        rows.values().stream()
                .filter(row -> row.getCount() != 0 || row.getAmount() != 0)
                .sorted(Comparator.comparing(GrouponRow::isManual)
                        .thenComparing(GrouponRow::getPlatform, Comparator.nullsLast(Comparator.naturalOrder())))
                .forEach(r.getGrouponRows()::add);

        // 团购优惠：结清记录记正的、反结账记负的
        for (BarOrderSettleDO s : settles) {
            int off = nz(s.getGrouponOff());
            if (off > 0) {
                int sign = BarSettleService.sign(s);
                r.setGrouponOffCount(r.getGrouponOffCount() + sign);
                r.setGrouponOffAmount(r.getGrouponOffAmount() + sign * off);
            }
        }
        r.getGroupons().addAll(lines.values());
    }

    /** 团购券的一行（平台，是不是手填），没有就新加一行 */
    private static GrouponRow grouponRow(Map<String, GrouponRow> rows, Integer platform, boolean manual) {
        return rows.computeIfAbsent(manual + "|" + platform, k -> {
            GrouponRow row = new GrouponRow();
            row.setPlatform(platform);
            row.setManual(manual);
            return row;
        });
    }

    /** 是不是团购券的收款 */
    private static boolean isCoupon(BarPaymentDO p) {
        return Integer.valueOf(BarPaymentDO.METHOD_GROUPON).equals(p.getMethod());
    }

    /** 团购券是不是手填的。以前记的团购券（还没补成手填的）没有记法，也算手填 */
    private static boolean isManual(BarPaymentDO p) {
        return p.getGrouponType() == null || p.getGrouponType() == BarPaymentDO.GROUPON_MANUAL;
    }

    /**
     * 交了的班改过备用金、实点现金或现金支出之后，重算存下来的交班单里现金那一块：备用金、现金支出（只算没删的）、
     * 应有现金、改动记录，还有差额（实点 − 应有）。收款、单数、业绩这些存下来的数不动。
     * 调用前这一班已经锁住，shift 里的备用金、实点现金是改完之后的。
     * 锁那一班必须是这个事务里的第一次读：这里算现金支出合计、取改动记录用的是普通读，数据库按事务里第一次普通读那一刻的样子给数，
     * 先读过别的再去等锁，等锁期间别人刚提交的补记、改动就看不到了
     */
    private void recalcCash(BarShiftDO shift) {
        Report report = shift.getReport() != null ? shift.getReport() : compute(shift);
        report.setFloatAmount(nz(shift.getFloatAmount()));
        report.setCashExpense(activeExpenseSum(shift.getId()));
        report.setCashExpected(report.getFloatAmount() + report.getCashIn() + report.getCashTopup() - report.getCashRefund() - report.getCashExpense());
        report.setChanges(getChangeList(shift.getId()));
        BarShiftDO update = new BarShiftDO();
        update.setId(shift.getId());
        int newDiff = nz(shift.getCashCounted()) - report.getCashExpected();
        update.setCashDiff(newDiff);
        update.setReport(report);
        shiftMapper.updateById(update);
        // 1.4.0 Slice 6（Carbon P2-1）：同步已关联该班次的收银日结台账现金字段，保持 bar_daily_close 与 bar_shift 永久一致
        dailyCloseMapper.update(null, new LambdaUpdateWrapper<BarDailyCloseDO>()
                .eq(BarDailyCloseDO::getShiftId, shift.getId())
                .set(BarDailyCloseDO::getCashCounted, nz(shift.getCashCounted()))
                .set(BarDailyCloseDO::getCashExpected, report.getCashExpected())
                .set(BarDailyCloseDO::getCashDiff, newDiff));
    }

    /** 这一班撤台的单里，点过酒的有几张 */
    private int cancelCount(Long shiftId) {
        List<Long> canceled = orderMapper.selectList(new LambdaQueryWrapperX<BarOrderDO>()
                        .eq(BarOrderDO::getStatus, BarOrderDO.STATUS_CANCELED).eq(BarOrderDO::getClosedShiftId, shiftId))
                .stream().map(BarOrderDO::getId).toList();
        if (canceled.isEmpty()) {
            return 0;
        }
        return (int) batchMapper.selectList(BarOrderBatchDO::getOrderId, canceled).stream()
                .map(BarOrderBatchDO::getOrderId).distinct().count();
    }

    /** 一次反结账：改前应收是冲掉的那次结清的应收；改后应收是这一次之后重新结清的那一条（还没结就是空） */
    private ReopenLine reopenLine(BarOrderSettleDO v, List<BarOrderSettleDO> history, Map<Long, String> names) {
        ReopenLine line = new ReopenLine();
        line.setOrderId(v.getOrderId());
        line.setTableNo(v.getTableNo());
        line.setOperatorName(name(names, v.getOperatedBy()));
        line.setOperatedAt(v.getOperatedAt());
        line.setBeforeAmount(nz(v.getPayAmount()));
        history.stream()
                .filter(s -> BarSettleService.isSettle(s) && s.getId() > v.getId())
                .findFirst()
                .ifPresent(s -> line.setAfterAmount(s.getPayAmount()));
        return line;
    }

    // ========== 内部用的 ==========

    /**
     * 结清记录上某一样优惠是谁给的：整改 D 起四样各记了人（rate_by、reduce_by、wipe_by、promo_by），就按它；
     * 之前的老记录只记了最后改的那个人（discount_by），没记分开的人时按它（跟原来一样）
     */
    private static Long giver(Long by, BarOrderSettleDO s) {
        return by != null ? by : s.getDiscountBy();
    }

    /** 按编号锁住一班（只锁这一行）。要在事务里调用，而且是这次操作在数据库里做的第一件事 */
    private BarShiftDO lockShift(Long shiftId) {
        BarShiftDO shift = shiftId == null ? null : shiftMapper.selectOne(new LambdaQueryWrapperX<BarShiftDO>()
                .eq(BarShiftDO::getId, shiftId).last("FOR UPDATE"));
        if (shift == null) {
            throw exception(SHIFT_NOT_EXISTS);
        }
        return shift;
    }

    private void logChange(Long shiftId, int field, int stage, int from, int to, LocalDateTime at) {
        BarShiftChangeLogDO log = new BarShiftChangeLogDO();
        log.setShiftId(shiftId);
        log.setField(field);
        log.setStage(stage);
        log.setFromAmount(from);
        log.setToAmount(to);
        log.setChangedBy(SecurityFrameworkUtils.getLoginUserId());
        log.setChangedAt(at);
        changeLogMapper.insert(log);
    }

    /** 几张单的桌号，键是订单编号 */
    private Map<Long, String> tableNos(Collection<Long> orderIds) {
        Map<Long, String> map = new HashMap<>();
        if (!orderIds.isEmpty()) {
            orderMapper.selectList(BarOrderDO::getId, orderIds)
                    .forEach(o -> map.put(o.getId(), o.getTableNo() == null ? "" : o.getTableNo()));
        }
        return map;
    }

    private OperatorLine operator(Map<Long, OperatorLine> operators, Long userId, Map<Long, String> names) {
        return operators.computeIfAbsent(userId, id -> {
            OperatorLine line = new OperatorLine();
            line.setUserId(id);
            line.setName(name(names, id));
            return line;
        });
    }

    private String name(Map<Long, String> names, Long userId) {
        return userId == null ? "" : names.computeIfAbsent(userId, staffNameService::getNickname);
    }

    /**
     * 1.3.0 Slice 3（Helium P0-1）：严禁让 legacy_method=90 掉进 default 团购分支，也严禁让 count_in_rev=0 混入实收与应有现金！
     */
    private static void addByMethod(Report r, Integer method, boolean countInRev, int amount) {
        int m = method == null ? 0 : method;
        if (m == BarPaymentDO.METHOD_MEMBER) {
            r.setMember(r.getMember() + amount);
            return;
        }
        if (!countInRev) {
            r.setNonRevAmount(r.getNonRevAmount() + amount);
            return;
        }
        switch (m) {
            case BarPaymentDO.METHOD_WECHAT -> r.setWechat(r.getWechat() + amount);
            case BarPaymentDO.METHOD_ALIPAY -> r.setAlipay(r.getAlipay() + amount);
            case BarPaymentDO.METHOD_CASH -> r.setCash(r.getCash() + amount);
            case BarPaymentDO.METHOD_GROUPON -> r.setGroupon(r.getGroupon() + amount);
            case BarPaymentDO.METHOD_CUSTOM -> r.setOtherRev(r.getOtherRev() + amount);
            default -> r.setOtherRev(r.getOtherRev() + amount);
        }
    }

    private static void addMethodDetail(Map<String, BarShiftDO.MethodLine> map, Long payMethodId, String frozenName,
                                        Integer method, Integer grouponPlatform, boolean countInRev, int delta) {
        int m = method == null ? 0 : method;
        String label = BarPayMethodService.displayName(frozenName, m, grouponPlatform);
        String key = (payMethodId != null ? "id:" + payMethodId : "m:" + m + ":" + (grouponPlatform == null ? 0 : grouponPlatform))
                + ":" + (countInRev ? "1" : "0");
        BarShiftDO.MethodLine ml = map.computeIfAbsent(key, k -> {
            BarShiftDO.MethodLine x = new BarShiftDO.MethodLine();
            x.setPayMethodId(payMethodId);
            x.setName(label);
            x.setLegacyMethod(m);
            x.setGrouponPlatform(grouponPlatform);
            x.setCountInRev(countInRev);
            return x;
        });
        ml.setAmount(ml.getAmount() + delta);
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

}
