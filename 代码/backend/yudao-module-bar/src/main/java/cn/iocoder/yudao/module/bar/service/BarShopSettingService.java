package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShopSettingDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarShopSettingMapper;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.SHOP_FLOAT_INVALID;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.SHOP_UNPAID_CANCEL_INVALID;

/**
 * 门店设置。
 *
 * 门店设置是核心，不属于任何增值模块（交班是免费的核心，关掉记账也得能用），所以不跟记账的设置放在一起。
 * 现在只有两样：固定备用金（自动开班直接用它，手动开班时先填好它）、新店自带的岗位补过没有。
 *
 * 读的时候不插行：没有那一行就当默认值（备用金 0、岗位没补过）。开台、收款这些收银的事务里只读它，
 * 免得两个人同时第一次操作撞唯一键，插行本身也会带来间隙锁。插行只在两处，都不在收银的事务里：
 * 店主保存设置（{@link #saveFloat}）、第一次补岗位（{@link #seedPositionsOnce}）。
 */
@Service
public class BarShopSettingService {

    /** 固定备用金最多 10 万元，单位：分 */
    public static final int FLOAT_MAX = 100_000_00;
    /** 0.9.6 #4 未结订单默认自动取消分钟数（10 分钟）与上限（120 分钟） */
    public static final int UNPAID_CANCEL_DEFAULT = 10;
    public static final int UNPAID_CANCEL_MAX = 120;

    @Resource
    private BarShopSettingMapper settingMapper;
    @Resource
    private TransactionTemplate transactionTemplate;

    /** 这家店的设置。只读：没有那一行就返回默认值（不存进数据库，编号是空） */
    public BarShopSettingDO get() {
        BarShopSettingDO row = find();
        if (row != null) {
            return row;
        }
        BarShopSettingDO defaults = new BarShopSettingDO();
        defaults.setFloatAmount(0);
        defaults.setPositionsSeeded(false);
        defaults.setAutoClearAfterPay(false);
        defaults.setUnpaidCancelMinutes(UNPAID_CANCEL_DEFAULT);
        return defaults;
    }

    /** 0.9.6 #4 未结订单超时自动取消分钟数（0=关闭自动取消，默认 10 分钟） */
    public int unpaidCancelMinutes() {
        Integer m = get().getUnpaidCancelMinutes();
        return m == null ? UNPAID_CANCEL_DEFAULT : Math.max(0, Math.min(UNPAID_CANCEL_MAX, m));
    }

    /** 0.9.6 #4 保存未结订单超时自动取消分钟数（0 到 120 分钟；0=关闭） */
    public void saveUnpaidCancelMinutes(int minutes) {
        if (minutes < 0 || minutes > UNPAID_CANCEL_MAX) {
            throw exception(SHOP_UNPAID_CANCEL_INVALID);
        }
        BarShopSettingDO row = ensureRow();
        BarShopSettingDO update = new BarShopSettingDO();
        update.setId(row.getId());
        update.setUnpaidCancelMinutes(minutes);
        settingMapper.updateById(update);
    }

    /** 0.8.0 #14 付款后是否默认自动清台（默认 false：不默认清台） */
    public boolean autoClearAfterPay() {
        return Boolean.TRUE.equals(get().getAutoClearAfterPay());
    }

    /** 店主保存“付款后是否自动清台”开关 */
    public void saveAutoClear(boolean enabled) {
        BarShopSettingDO row = ensureRow();
        BarShopSettingDO update = new BarShopSettingDO();
        update.setId(row.getId());
        update.setAutoClearAfterPay(enabled);
        settingMapper.updateById(update);
    }

    /** 0.9.0 #11 读取看板勾选显示模块列表（null=全部默认显示） */
    public java.util.List<String> dashboardCards() {
        return get().getDashboardCards();
    }

    /** 0.9.0 #11 保存看板勾选显示模块列表（null=恢复全部默认显示） */
    public void saveDashboardCards(java.util.List<String> cards) {
        BarShopSettingDO row = ensureRow();
        BarShopSettingDO update = new BarShopSettingDO();
        update.setId(row.getId());
        update.setDashboardCards(cards == null ? null : cards.stream()
                .filter(java.util.Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty() && s.length() <= 32)
                .distinct()
                .toList());
        settingMapper.updateById(update);
    }

    /** 固定备用金，单位：分。只读，没设过是 0 */
    public int fixedFloat() {
        Integer amount = get().getFloatAmount();
        return amount == null ? 0 : amount;
    }

    /** 店主保存固定备用金（0 到 10 万元）。权限由调用的接口管（只有店主） */
    public void saveFloat(int amount) {
        if (amount < 0 || amount > FLOAT_MAX) {
            throw exception(SHOP_FLOAT_INVALID);
        }
        BarShopSettingDO row = ensureRow();
        BarShopSettingDO update = new BarShopSettingDO();
        update.setId(row.getId());
        update.setFloatAmount(amount);
        settingMapper.updateById(update);
    }

    /**
     * 新店自带的岗位只补一次。seeder 是"补岗位"那一段（建哪几个岗位由调用的人定），只在没补过时跑一次，
     * 跟"记成补过了"在同一个事务里：补到一半出错，下次还会再补。
     * 两个人同时第一次打开员工页：都要先锁住门店设置这一行，后来的那个锁到时已经记成补过了，不会补两遍。
     * 店主把岗位删光了也不会再补回来。
     */
    public void seedPositionsOnce(Runnable seeder) {
        // 先确保这一行存在（没有就插，撞唯一键就算了），再开一个短事务锁住它
        ensureRow();
        transactionTemplate.executeWithoutResult(tx -> {
            // 按店铺编号等值锁（唯一索引，只锁这一行）
            BarShopSettingDO locked = settingMapper.selectOne(new LambdaQueryWrapperX<BarShopSettingDO>().last("FOR UPDATE"));
            if (locked == null || Boolean.TRUE.equals(locked.getPositionsSeeded())) {
                return;
            }
            seeder.run();
            BarShopSettingDO update = new BarShopSettingDO();
            update.setId(locked.getId());
            update.setPositionsSeeded(true);
            settingMapper.updateById(update);
        });
    }

    /** 1.0.5 Batch 4A：锁住本店设置行（FOR UPDATE），用于串行化提成规则等全店级 JSON 快照写入，防并发 R-M-W 丢失更新 */
    public void lockShopSettingForUpdate() {
        // 先无锁读判空，绝不先 FOR UPDATE 拿间隙锁再开 REQUIRES_NEW 插行导致自死锁
        if (find() == null) {
            org.springframework.transaction.support.TransactionTemplate fresh =
                    new org.springframework.transaction.support.TransactionTemplate(transactionTemplate.getTransactionManager());
            fresh.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            fresh.executeWithoutResult(st -> ensureRow());
        }
        settingMapper.selectOne(new LambdaQueryWrapperX<BarShopSettingDO>().last("FOR UPDATE"));
    }

    private BarShopSettingDO find() {
        // 不用带条件：底座会自动加上"只看本店"
        return settingMapper.selectOne(new LambdaQueryWrapperX<BarShopSettingDO>());
    }

    /** 这家店的设置那一行，没有就插一行默认的 */
    private BarShopSettingDO ensureRow() {
        BarShopSettingDO row = find();
        if (row != null) {
            return row;
        }
        BarShopSettingDO created = new BarShopSettingDO();
        created.setFloatAmount(0);
        created.setPositionsSeeded(false);
        created.setAutoClearAfterPay(false);
        created.setUnpaidCancelMinutes(UNPAID_CANCEL_DEFAULT);
        try {
            settingMapper.insert(created);
            return created;
        } catch (DuplicateKeyException e) {
            // 别人刚插了。重查用加锁读：要是在事务里，普通读可能看不到别人刚提交的那一行
            return settingMapper.selectOne(new LambdaQueryWrapperX<BarShopSettingDO>().last("FOR SHARE"));
        }
    }

}
