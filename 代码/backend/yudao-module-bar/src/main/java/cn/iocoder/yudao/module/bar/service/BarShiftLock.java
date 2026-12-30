package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarShiftMapper;
import jakarta.annotation.Resource;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.SHIFT_BUSY;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.SHIFT_NOT_OPEN;

/**
 * 每一样该记班次的东西记到哪一班，靠这里；没班时自动开班，也只在这里开。
 *
 * 按住：拿到现在这一班的编号和营业日，记在这次操作写下的数据上；同时把这一班那一行加上共享锁，直到这次操作的事务结束。
 * 交班要先拿到这一行的独占锁，所以会等所有按住它的操作做完才开始算账：算账的时候，这一班的每一笔都已经落地，一笔不漏、一笔不串。
 *
 * 三种按法，各给谁用：
 * - {@link #hold(String)}、{@link #hold(String, Long)}：有班按住它；没班自动开一班再按住。
 *   给开台、点单、现金和团购券收款、扫码到账、退款、退单、赠送、结清、反结账用（这些真做成了，钱和酒就得落在某一班里）。
 * - {@link #holdIfOpen()}：有班按住它；没班返回空，不开班。给撤台、存酒取酒延期作废用（不动钱，有班才记）。
 * - {@link #requireOpen()}：有班按住它；没班报"现在没有进行中的班"。给记现金支出、删现金支出用（要先开班）。
 * 出码、取消收款码、出品、清台、换桌、并台、改优惠不碰班次。
 *
 * 自动开班的规矩：
 * - 只在这次操作自己的事务里开：后面哪一步出错整个事务回滚，刚开的这一班也一起没了。做成了才开班，做不成不留空班。
 * - 备用金用门店设置里的固定备用金（没设是 0），记下是自动开的、当时在做什么（开台、收款……）、是谁在做（开班人）。
 * - 营业日 = 开班那一刻往前推 6 小时的日期（见 BarBizDayService）。
 *
 * 必须在事务里调用，而且要在锁住订单之后：顺序固定成"先订单、后班次"，不会互相卡死。
 *
 * 为什么不能"先加锁查进行中的班，查不到再插"：数据库是 REPEATABLE-READ，加锁查一个不存在的班会给这家店的班次索引加间隙锁；
 * 没班时两个人同时开两张桌，两边都拿着间隙锁、又都要往里插，各等对方，数据库判死锁、整个回滚一个。所以这里的写法是：
 * 先普通读（不加锁）；读到了再按编号加锁（只锁那一行，没有间隙锁）；没读到就直接插，撞了唯一键再用唯一索引等值加锁读。
 * 凡是"插不进就重查"，一律用加锁读：同一个事务里先做过普通读的话，再用普通读看不到别人刚提交的那一行。
 */
@Service
public class BarShiftLock {

    /** "刚撞键、那一班又刚好被交掉"时最多试几次 */
    private static final int MAX_TRIES = 3;
    /** 动作两三个字，数据库里最多 10 个字 */
    private static final int ACTION_MAX = 10;

    @Resource
    private BarShiftMapper shiftMapper;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    private BarBizDayService bizDayService;
    @Resource
    @Lazy
    private BarDailyCloseService dailyCloseService;

    /** 按住的那一班：编号和营业日 */
    public record Held(Long id, LocalDate bizDate) {
    }

    /** 有班按住它；没班自动开一班（开班人是现在登录的人）。action 是在做什么，两三个字，比如"开台" */
    public Held hold(String action) {
        return hold(action, null);
    }

    /**
     * 有班按住它；没班自动开一班，开班人是 openerId（空着就是现在登录的人）。
     * 扫码到账用这个，开班人传这一笔的收款人：接上真支付以后，到账通知里没有登录的人。
     */
    public Held hold(String action, Long openerId) {
        return acquire(true, action, openerId);
    }

    /** 有班按住它；没班返回空，不开班 */
    public Held holdIfOpen() {
        return acquire(false, null, null);
    }

    /** 有班按住它；没班报"现在没有进行中的班" */
    public Held requireOpen() {
        Held held = acquire(false, null, null);
        if (held == null) {
            throw exception(SHIFT_NOT_OPEN);
        }
        return held;
    }

    private Held acquire(boolean create, String action, Long openerId) {
        for (int i = 0; i < MAX_TRIES; i++) {
            // ① 普通读（不加锁）。读到了再按编号加锁：只锁这一行，没有间隙锁
            BarShiftDO seen = shiftMapper.selectOne(BarShiftDO::getOpenKey, 1);
            if (seen != null) {
                BarShiftDO locked = lockById(seen.getId());
                if (locked != null && Integer.valueOf(BarShiftDO.STATUS_OPEN).equals(locked.getStatus())) {
                    return held(locked);
                }
                // 刚被交掉了，往下走
            }
            // ② 不开班的两种按法到这里为止
            if (!create) {
                return null;
            }
            // 6.2（2026-12-10 改）：上一班等着老板验收，不拦，照常自动开下一班（验收是事后签字，见 BarShiftService.accept）
            // ③ 直接插一班（不先加锁查）
            try {
                return held(insertAuto(action, openerId));
            } catch (DuplicateKeyException e) {
                // 别人刚开了。用唯一索引等值加锁读：锁那一行，读到的是最新提交的
                BarShiftDO latest = lockOpen();
                if (latest != null) {
                    return held(latest);
                }
                // 读不到：刚开的那一班又刚好被交掉了，再试一次
            }
        }
        throw exception(SHIFT_BUSY);
    }

    private BarShiftDO insertAuto(String action, Long openerId) {
        // 只读门店设置，放在 Redis EOD 锁之前，严守不持锁碰 bar_shop_setting
        int fixedFloat = shopSettingService.fixedFloat();
        Long tenantId = TenantContextHolder.getTenantId();
        // 1.5.0 Slice 4（L3 双红队 P0-2）：用单店 Redis EOD 锁包裹「算 bizDate + insert(open_key=1)」微秒临界区，
        // insert 占住 uk_tenant_open 记录 X 锁后立即释放 Redis 锁（全局锁序 bar_order -> Redis EOD Lock -> bar_shift 严格无环），
        // 配合 eodClose/eodCatchup 的 FOR SHARE NOWAIT 彻底封死未提交事务 Write Skew 窗口，且零 REQUIRES_NEW 连接池风险
        String lockToken = dailyCloseService.acquireEodLockForShiftOpen(tenantId);
        if (lockToken == null) {
            throw exception(SHIFT_BUSY);
        }
        try {
            LocalDateTime now = LocalDateTime.now();
            BarShiftDO shift = new BarShiftDO();
            shift.setStatus(BarShiftDO.STATUS_OPEN);
            shift.setOpenKey(1);
            shift.setFloatAmount(fixedFloat);
            shift.setAutoOpened(true);
            shift.setAutoAction(action == null || action.length() <= ACTION_MAX ? action : action.substring(0, ACTION_MAX));
            shift.setOpenedBy(openerId != null ? openerId : SecurityFrameworkUtils.getLoginUserId());
            shift.setOpenedAt(now);
            shift.setBizDate(bizDayService.resolveBizDateForNewShiftLocked(tenantId, now));
            shiftMapper.insert(shift);
            return shift;
        } finally {
            dailyCloseService.releaseEodLockForTenant(tenantId, lockToken);
        }
    }

    private BarShiftDO lockById(Long id) {
        return shiftMapper.selectOne(new LambdaQueryWrapperX<BarShiftDO>()
                .eq(BarShiftDO::getId, id).last("FOR SHARE"));
    }

    private BarShiftDO lockOpen() {
        return shiftMapper.selectOne(new LambdaQueryWrapperX<BarShiftDO>()
                .eq(BarShiftDO::getOpenKey, 1).last("FOR SHARE"));
    }

    private static Held held(BarShiftDO shift) {
        return new Held(shift.getId(), BarBizDayService.bizDateOf(shift));
    }

}
