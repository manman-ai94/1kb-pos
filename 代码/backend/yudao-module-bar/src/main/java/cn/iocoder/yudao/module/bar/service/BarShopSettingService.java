package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarPhotoDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShopSettingDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarShopSettingMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;
import java.util.regex.Pattern;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.SHOP_FLOAT_INVALID;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.SHOP_UNPAID_CANCEL_INVALID;

/**
 * 门店设置（1.1.0 Batch 1 全面升级：门面资料/营业时段/证照、自动抹零、经营基础参数、桌台6态配色与22项短信配置）。
 *
 * 铁律不变：读时不插行！缺行返回安全默认值（全部兼容既有 888 条测试），绝不在收银结账事务内首次插行防间隙锁。
 */
@Service
public class BarShopSettingService {

    /** 固定备用金最多 10 万元，单位：分 */
    public static final int FLOAT_MAX = 100_000_00;
    /** 0.9.6 #4 未结订单默认自动取消分钟数（10 分钟）与上限（120 分钟） */
    public static final int UNPAID_CANCEL_DEFAULT = 10;
    public static final int UNPAID_CANCEL_MAX = 120;

    private static final Pattern HHMM = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");
    private static final Pattern HEX_COLOR = Pattern.compile("^#[0-9A-Fa-f]{6}$");
    private static final Set<String> TABLE_COLOR_KEYS = Set.of("empty", "reserved", "opened", "paid", "postpay", "groupon");
    private static final String SHOP_CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final int SHOP_CODE_LEN = 6;
    private static final java.security.SecureRandom SHOP_CODE_RNG = new java.security.SecureRandom();

    @Resource
    private BarShopSettingMapper settingMapper;
    @Resource
    private TransactionTemplate transactionTemplate;
    @Resource
    private BarPhotoService photoService;

    // ========== 只读 getter（绝不插行） ==========

    public BarShopSettingDO get() {
        BarShopSettingDO row = find();
        if (row != null) {
            return row;
        }
        BarShopSettingDO d = new BarShopSettingDO();
        d.setFloatAmount(0);
        d.setPositionsSeeded(false);
        d.setAutoClearAfterPay(false);
        d.setUnpaidCancelMinutes(UNPAID_CANCEL_DEFAULT);
        d.setWipeMode(BarShopSettingDO.WIPE_NONE);
        d.setWipeScanEnabled(true);
        d.setWipePosEnabled(true);
        d.setAllowDeleteProduct(true);
        d.setAllowChannelRefund(true);
        d.setVoidApprovalEnabled(true);
        d.setSwapApprovalEnabled(true);
        d.setShowTableAmount(true);
        d.setPostpayAllowCancel(false);
        d.setLongPressEnterTable(false);
        d.setAutoClearEnabled(false);
        d.setAutoDailyCloseEnabled(false);
        d.setWineAutoStockIn(false);
        return d;
    }

    public int unpaidCancelMinutes() {
        Integer m = get().getUnpaidCancelMinutes();
        return m == null ? UNPAID_CANCEL_DEFAULT : Math.max(0, Math.min(UNPAID_CANCEL_MAX, m));
    }

    public boolean autoClearAfterPay() {
        return Boolean.TRUE.equals(get().getAutoClearAfterPay());
    }

    public List<String> dashboardCards() {
        return get().getDashboardCards();
    }

    public int fixedFloat() {
        Integer amount = get().getFloatAmount();
        return amount == null ? 0 : amount;
    }

    public boolean allowDeleteProduct() {
        return !Boolean.FALSE.equals(get().getAllowDeleteProduct());
    }

    public boolean allowChannelRefund() {
        return !Boolean.FALSE.equals(get().getAllowChannelRefund());
    }

    public boolean voidApprovalEnabled() {
        return !Boolean.FALSE.equals(get().getVoidApprovalEnabled());
    }

    public boolean swapApprovalEnabled() {
        return !Boolean.FALSE.equals(get().getSwapApprovalEnabled());
    }

    public boolean showTableAmount() {
        return !Boolean.FALSE.equals(get().getShowTableAmount());
    }

    public boolean postpayAllowCancel() {
        return Boolean.TRUE.equals(get().getPostpayAllowCancel());
    }

    public boolean longPressEnterTable() {
        return Boolean.TRUE.equals(get().getLongPressEnterTable());
    }

    public boolean wineAutoStockIn() {
        return Boolean.TRUE.equals(get().getWineAutoStockIn());
    }

    /** 1.6.0 #16：日结自动生成库存单据总开关（含销售出库XS、反结冲回TL、整支存取酒CJ/QJ、回收HS；默认关闭） */
    public boolean autoStockDocOnDailyClose() {
        return Boolean.TRUE.equals(get().getAutoStockDocOnDailyClose());
    }

    public boolean isFrozen() {
        return Boolean.TRUE.equals(get().getFrozen());
    }

    public String frozenReason() {
        return get().getFrozenReason();
    }

    /** 1.2.0：业务写入口兜底校验软冻结状态（用于匿名客人桌码等无 LoginUser 路径） */
    public void requireNotFrozen() {
        BarShopSettingDO st = get();
        if (Boolean.TRUE.equals(st.getFrozen())) {
            String reason = st.getFrozenReason() == null || st.getFrozenReason().isBlank()
                    ? "平台风控软冻结" : st.getFrozenReason().trim();
            throw exception(cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.SHOP_FROZEN, reason);
        }
    }

    /** 1.2.0：平台设置或解除门店软冻结（需在目标门店租户上下文中执行） */
    public void setFrozen(boolean frozen, String reason, Long operatorId) {
        BarShopSettingDO row = ensureRow();
        String cleanReason = frozen
                ? (reason == null || reason.isBlank() ? "平台风控软冻结" : trimOrNull(reason, 200))
                : null;
        settingMapper.update(null, new LambdaUpdateWrapper<BarShopSettingDO>()
                .eq(BarShopSettingDO::getId, row.getId())
                .set(BarShopSettingDO::getFrozen, frozen)
                .set(BarShopSettingDO::getFrozenReason, cleanReason)
                .set(BarShopSettingDO::getFrozenAt, frozen ? LocalDateTime.now() : null)
                .set(BarShopSettingDO::getFrozenBy, frozen ? operatorId : null));
    }

    public int wipeMode() {
        Integer m = get().getWipeMode();
        return (m == null || m < 0 || m > 3) ? 0 : m;
    }

    public boolean wipeScanEnabled() {
        return !Boolean.FALSE.equals(get().getWipeScanEnabled());
    }

    public boolean wipePosEnabled() {
        return !Boolean.FALSE.equals(get().getWipePosEnabled());
    }

    /** 计算系统自动抹零减免（分）；0=关闭；严禁抹成负数或把低于步长的单抹成 0 元免单 */
    public int calcAutoWipeFen(int baseNormalFen, boolean isScanOrder) {
        BarShopSettingDO st = get();
        int mode = st.getWipeMode() == null ? 0 : st.getWipeMode();
        if (mode <= 0 || mode > 3 || baseNormalFen <= 0) {
            return 0;
        }
        boolean on = isScanOrder ? !Boolean.FALSE.equals(st.getWipeScanEnabled()) : !Boolean.FALSE.equals(st.getWipePosEnabled());
        if (!on) {
            return 0;
        }
        int unit = mode == BarShopSettingDO.WIPE_FEN ? 10
                : (mode == BarShopSettingDO.WIPE_JIAO ? 100 : 1000);
        return baseNormalFen >= unit ? (baseNormalFen % unit) : 0;
    }

    /** 当前是否在营业星期与营业时段内（空时段且全周 = 全天营业，100% 兼容存量测试） */
    public boolean isOpenNow() {
        return isWithinOpenHours(get(), LocalDateTime.now());
    }

    public static boolean isWithinOpenHours(BarShopSettingDO st, LocalDateTime now) {
        if (st == null) {
            return true;
        }
        Set<Integer> days = parseWeekdays(st.getOpenWeekdays());
        List<TimeSlot> slots = parseTimeSlots(st.getOpenTimeSlots());
        int todayDow = now.getDayOfWeek().getValue(); // 1=Mon .. 7=Sun
        int yestDow = todayDow == 1 ? 7 : (todayDow - 1);
        if (slots.isEmpty()) {
            return days.isEmpty() || days.contains(todayDow);
        }
        LocalTime t = now.toLocalTime();
        for (TimeSlot s : slots) {
            LocalTime stT = LocalTime.parse(s.getStart());
            LocalTime enT = LocalTime.parse(s.getEnd());
            if (stT.isBefore(enT)) {
                // 当日时段 [start, end)
                if ((days.isEmpty() || days.contains(todayDow)) && !t.isBefore(stT) && t.isBefore(enT)) {
                    return true;
                }
            } else if (stT.isAfter(enT)) {
                // 跨午夜时段：[start, 24:00) 属当日营业日；[00:00, end) 属昨日营业日延续
                if ((days.isEmpty() || days.contains(todayDow)) && !t.isBefore(stT)) {
                    return true;
                }
                if ((days.isEmpty() || days.contains(yestDow)) && t.isBefore(enT)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static String openHoursSummary(BarShopSettingDO st) {
        if (st == null) return "全天营业";
        Set<Integer> days = parseWeekdays(st.getOpenWeekdays());
        String dayPrefix = "";
        if (!days.isEmpty() && days.size() < 7) {
            String[] names = {"", "周一", "周二", "周三", "周四", "周五", "周六", "周日"};
            List<String> ds = new ArrayList<>();
            for (int d : days) {
                if (d >= 1 && d <= 7) ds.add(names[d]);
            }
            dayPrefix = String.join("、", ds) + " ";
        }
        List<TimeSlot> slots = parseTimeSlots(st.getOpenTimeSlots());
        if (slots.isEmpty()) return dayPrefix.isEmpty() ? "全天营业" : (dayPrefix + "全天");
        List<String> parts = new ArrayList<>();
        for (TimeSlot s : slots) {
            parts.add(s.getStart() + "-" + s.getEnd());
        }
        return dayPrefix + String.join(" / ", parts);
    }

    public Map<String, String> tableColors() {
        return parseTableColors(get().getTableColorsJson());
    }

    public SmsConfigDTO smsConfig() {
        return parseSmsConfig(get().getSmsConfigJson());
    }

    public ShopMediaDTO shopMedia() {
        return parseMedia(get().getMediaJson());
    }

    public FullSettingDTO getFull(String fallbackShopName) {
        BarShopSettingDO st = get();
        FullSettingDTO out = new FullSettingDTO();
        ShopProfileDTO p = new ShopProfileDTO();
        p.setShopCode(StrUtil.nullToEmpty(st.getShopCode()));
        p.setShopName(StrUtil.isNotBlank(st.getShopName()) ? st.getShopName() : StrUtil.nullToEmpty(fallbackShopName));
        p.setShortName(StrUtil.nullToEmpty(st.getShortName()));
        p.setContactPhone(StrUtil.nullToEmpty(st.getContactPhone()));
        p.setComplaintPhone(StrUtil.nullToEmpty(st.getComplaintPhone()));
        p.setAddress(StrUtil.nullToEmpty(st.getAddress()));
        p.setLatitude(st.getLatitude());
        p.setLongitude(st.getLongitude());
        p.setOpenWeekdays(new ArrayList<>(parseWeekdaysOrAll(st.getOpenWeekdays())));
        p.setOpenTimeSlots(parseTimeSlots(st.getOpenTimeSlots()));
        p.setNotice(StrUtil.nullToEmpty(st.getNotice()));
        p.setMedia(parseMedia(st.getMediaJson()));
        p.setOpenNow(isWithinOpenHours(st, LocalDateTime.now()));
        p.setOpenHoursText(openHoursSummary(st));
        p.setWipeMode(st.getWipeMode() == null ? 0 : st.getWipeMode());
        p.setWipeScanEnabled(!Boolean.FALSE.equals(st.getWipeScanEnabled()));
        out.setProfile(p);

        ShopParamsDTO pm = new ShopParamsDTO();
        pm.setFloatAmount(st.getFloatAmount() == null ? 0 : st.getFloatAmount());
        pm.setAutoClearAfterPay(Boolean.TRUE.equals(st.getAutoClearAfterPay()));
        pm.setUnpaidCancelMinutes(st.getUnpaidCancelMinutes() == null ? UNPAID_CANCEL_DEFAULT : st.getUnpaidCancelMinutes());
        pm.setWipeMode(st.getWipeMode() == null ? 0 : st.getWipeMode());
        pm.setWipeScanEnabled(!Boolean.FALSE.equals(st.getWipeScanEnabled()));
        pm.setWipePosEnabled(!Boolean.FALSE.equals(st.getWipePosEnabled()));
        pm.setAllowDeleteProduct(!Boolean.FALSE.equals(st.getAllowDeleteProduct()));
        pm.setAllowChannelRefund(!Boolean.FALSE.equals(st.getAllowChannelRefund()));
        pm.setVoidApprovalEnabled(!Boolean.FALSE.equals(st.getVoidApprovalEnabled()));
        pm.setSwapApprovalEnabled(!Boolean.FALSE.equals(st.getSwapApprovalEnabled()));
        pm.setShowTableAmount(!Boolean.FALSE.equals(st.getShowTableAmount()));
        pm.setPostpayAllowCancel(Boolean.TRUE.equals(st.getPostpayAllowCancel()));
        pm.setTableColors(parseTableColors(st.getTableColorsJson()));
        pm.setLongPressEnterTable(Boolean.TRUE.equals(st.getLongPressEnterTable()));
        pm.setAutoClearEnabled(Boolean.TRUE.equals(st.getAutoClearEnabled()));
        pm.setAutoClearTime(StrUtil.blankToDefault(st.getAutoClearTime(), "06:00"));
        pm.setAutoDailyCloseEnabled(Boolean.TRUE.equals(st.getAutoDailyCloseEnabled()));
        pm.setAutoDailyCloseTime(StrUtil.blankToDefault(st.getAutoDailyCloseTime(), "06:00"));
        pm.setWineAutoStockIn(Boolean.TRUE.equals(st.getWineAutoStockIn()));
        pm.setAutoStockDocOnDailyClose(Boolean.TRUE.equals(st.getAutoStockDocOnDailyClose()));
        out.setParams(pm);

        out.setSmsConfig(parseSmsConfig(st.getSmsConfigJson()));
        return out;
    }

    // ========== 写接口（仅管理层调用，不在收银事务内调用） ==========

    public BarPhotoService.Saved uploadMediaPhoto(byte[] content) {
        BarShopSettingDO row = ensureRow();
        BarPhotoService.Saved saved = photoService.save(BarPhotoDO.BIZ_SHOP, content);
        String url = photoService.attach(saved.id(), BarPhotoDO.BIZ_SHOP, row.getId());
        return new BarPhotoService.Saved(saved.id(), url);
    }

    public void saveProfile(ShopProfileDTO req) {
        if (req == null) {
            throw invalidParamException("门店资料不能为空");
        }
        String shopName = trimOrNull(req.getShopName(), 64);
        String shortName = trimOrNull(req.getShortName(), 24);
        if (shortName != null && shortName.length() > 12) {
            throw invalidParamException("门店简称最多 12 个字");
        }
        String contactPhone = trimOrNull(req.getContactPhone(), 32);
        String complaintPhone = trimOrNull(req.getComplaintPhone(), 32);
        String address = trimOrNull(req.getAddress(), 255);
        String notice = trimOrNull(req.getNotice(), 500);
        if (req.getLatitude() != null && (req.getLatitude().doubleValue() < -90 || req.getLatitude().doubleValue() > 90)) {
            throw invalidParamException("纬度范围须在 -90 到 90 之间");
        }
        if (req.getLongitude() != null && (req.getLongitude().doubleValue() < -180 || req.getLongitude().doubleValue() > 180)) {
            throw invalidParamException("经度范围须在 -180 到 180 之间");
        }
        String weekdaysStr = normalizeWeekdays(req.getOpenWeekdays());
        List<TimeSlot> normSlots = normalizeTimeSlots(req.getOpenTimeSlots());
        ShopMediaDTO normMedia = normalizeMedia(req.getMedia());

        BarShopSettingDO row = ensureRow();
        settingMapper.update(null, new LambdaUpdateWrapper<BarShopSettingDO>()
                .eq(BarShopSettingDO::getId, row.getId())
                .set(BarShopSettingDO::getShopName, shopName)
                .set(BarShopSettingDO::getShortName, shortName)
                .set(BarShopSettingDO::getContactPhone, contactPhone)
                .set(BarShopSettingDO::getComplaintPhone, complaintPhone)
                .set(BarShopSettingDO::getAddress, address)
                .set(BarShopSettingDO::getLatitude, req.getLatitude())
                .set(BarShopSettingDO::getLongitude, req.getLongitude())
                .set(BarShopSettingDO::getOpenWeekdays, weekdaysStr)
                .set(BarShopSettingDO::getOpenTimeSlots, normSlots.isEmpty() ? null : JsonUtils.toJsonString(normSlots))
                .set(BarShopSettingDO::getNotice, notice)
                .set(BarShopSettingDO::getMediaJson, JsonUtils.toJsonString(normMedia)));
    }

    public void saveParams(ShopParamsDTO req, boolean isOwner) {
        if (req == null) {
            throw invalidParamException("参数不能为空");
        }
        if (req.getFloatAmount() != null && (req.getFloatAmount() < 0 || req.getFloatAmount() > FLOAT_MAX)) {
            throw exception(SHOP_FLOAT_INVALID);
        }
        if (req.getUnpaidCancelMinutes() != null && (req.getUnpaidCancelMinutes() < 0 || req.getUnpaidCancelMinutes() > UNPAID_CANCEL_MAX)) {
            throw exception(SHOP_UNPAID_CANCEL_INVALID);
        }
        if (req.getWipeMode() != null && (req.getWipeMode() < 0 || req.getWipeMode() > 3)) {
            throw invalidParamException("自动抹零模式无效");
        }
        String clearTime = validateOptionalTime(req.getAutoClearTime(), Boolean.TRUE.equals(req.getAutoClearEnabled()), "定时清台时间");
        String closeTime = validateOptionalTime(req.getAutoDailyCloseTime(), Boolean.TRUE.equals(req.getAutoDailyCloseEnabled()), "定时日结时间");
        Map<String, String> colors = normalizeTableColors(req.getTableColors());

        BarShopSettingDO row = ensureRow();
        LambdaUpdateWrapper<BarShopSettingDO> uw = new LambdaUpdateWrapper<BarShopSettingDO>()
                .eq(BarShopSettingDO::getId, row.getId());
        if (req.getFloatAmount() != null && isOwner) {
            uw.set(BarShopSettingDO::getFloatAmount, req.getFloatAmount());
        }
        // Helium P1-2：资金与清台高危参数（autoClearAfterPay / wipeMode / wipeScanEnabled / wipePosEnabled / allowChannelRefund / autoDailyClose*）仅店主可修改
        if (req.getAutoClearAfterPay() != null && isOwner) {
            uw.set(BarShopSettingDO::getAutoClearAfterPay, req.getAutoClearAfterPay());
        }
        if (req.getUnpaidCancelMinutes() != null && isOwner) {
            uw.set(BarShopSettingDO::getUnpaidCancelMinutes, req.getUnpaidCancelMinutes());
        }
        if (req.getWipeMode() != null && isOwner) {
            uw.set(BarShopSettingDO::getWipeMode, req.getWipeMode());
        }
        if (req.getWipeScanEnabled() != null && isOwner) {
            uw.set(BarShopSettingDO::getWipeScanEnabled, req.getWipeScanEnabled());
        }
        if (req.getWipePosEnabled() != null && isOwner) {
            uw.set(BarShopSettingDO::getWipePosEnabled, req.getWipePosEnabled());
        }
        if (req.getAllowDeleteProduct() != null) {
            uw.set(BarShopSettingDO::getAllowDeleteProduct, req.getAllowDeleteProduct());
        }
        if (req.getAllowChannelRefund() != null && isOwner) {
            uw.set(BarShopSettingDO::getAllowChannelRefund, req.getAllowChannelRefund());
        }
        if (req.getVoidApprovalEnabled() != null) {
            uw.set(BarShopSettingDO::getVoidApprovalEnabled, req.getVoidApprovalEnabled());
        }
        if (req.getSwapApprovalEnabled() != null) {
            uw.set(BarShopSettingDO::getSwapApprovalEnabled, req.getSwapApprovalEnabled());
        }
        if (req.getShowTableAmount() != null) {
            uw.set(BarShopSettingDO::getShowTableAmount, req.getShowTableAmount());
        }
        if (req.getPostpayAllowCancel() != null) {
            uw.set(BarShopSettingDO::getPostpayAllowCancel, req.getPostpayAllowCancel());
        }
        if (req.getTableColors() != null) {
            uw.set(BarShopSettingDO::getTableColorsJson, colors.isEmpty() ? null : JsonUtils.toJsonString(colors));
        }
        if (req.getLongPressEnterTable() != null) {
            uw.set(BarShopSettingDO::getLongPressEnterTable, req.getLongPressEnterTable());
        }
        if (req.getAutoClearEnabled() != null && isOwner) {
            uw.set(BarShopSettingDO::getAutoClearEnabled, req.getAutoClearEnabled());
        }
        if (clearTime != null && isOwner) {
            uw.set(BarShopSettingDO::getAutoClearTime, clearTime);
        }
        if (req.getAutoDailyCloseEnabled() != null && isOwner) {
            uw.set(BarShopSettingDO::getAutoDailyCloseEnabled, req.getAutoDailyCloseEnabled());
        }
        if (closeTime != null && isOwner) {
            uw.set(BarShopSettingDO::getAutoDailyCloseTime, closeTime);
        }
        if (req.getWineAutoStockIn() != null && isOwner) {
            uw.set(BarShopSettingDO::getWineAutoStockIn, req.getWineAutoStockIn());
        }
        if (req.getAutoStockDocOnDailyClose() != null && isOwner) {
            uw.set(BarShopSettingDO::getAutoStockDocOnDailyClose, req.getAutoStockDocOnDailyClose());
        }
        if (StrUtil.isNotBlank(uw.getSqlSet())) {
            settingMapper.update(null, uw);
        }
    }

    public void saveSmsConfig(SmsConfigDTO req) {
        if (req == null) {
            throw invalidParamException("短信配置不能为空");
        }
        SmsConfigDTO norm = normalizeSmsConfig(req);
        BarShopSettingDO row = ensureRow();
        settingMapper.update(null, new LambdaUpdateWrapper<BarShopSettingDO>()
                .eq(BarShopSettingDO::getId, row.getId())
                .set(BarShopSettingDO::getSmsConfigJson, JsonUtils.toJsonString(norm)));
    }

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

    public void saveAutoClear(boolean enabled) {
        BarShopSettingDO row = ensureRow();
        BarShopSettingDO update = new BarShopSettingDO();
        update.setId(row.getId());
        update.setAutoClearAfterPay(enabled);
        settingMapper.updateById(update);
    }

    public void saveDashboardCards(List<String> cards) {
        BarShopSettingDO row = ensureRow();
        BarShopSettingDO update = new BarShopSettingDO();
        update.setId(row.getId());
        update.setDashboardCards(cards == null ? null : cards.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty() && s.length() <= 32)
                .distinct()
                .toList());
        settingMapper.updateById(update);
    }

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

    public void seedPositionsOnce(Runnable seeder) {
        ensureRow();
        transactionTemplate.executeWithoutResult(tx -> {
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

    /** 1.1.4 P1-4：在外部事务开 REQUIRES_NEW 之前先确保设置行存在，避免嵌套两层 REQUIRES_NEW 单线程占用 3 条 JDBC 连接 */
    public void ensureRowSeeded() {
        if (find() == null) {
            org.springframework.transaction.support.TransactionTemplate fresh =
                    new org.springframework.transaction.support.TransactionTemplate(transactionTemplate.getTransactionManager());
            fresh.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            fresh.executeWithoutResult(st -> ensureRow());
        }
    }

    public void lockShopSettingForUpdate() {
        ensureRowSeeded();
        settingMapper.selectOne(new LambdaQueryWrapperX<BarShopSettingDO>().last("FOR UPDATE"));
    }

    /**
     * 1.3.0 Slice 6B：确保当前租户拥有不可枚举的 6 位随机企业号 shop_code（仅限门店设置读取、开店初始化、多店选店时调用，绝不在收银热事务内调用）。
     */
    public String ensureShopCode() {
        Long tid = cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.getTenantId();
        if (tid == null || tid <= 1L) {
            return "";
        }
        BarShopSettingDO row = find();
        if (row != null && StrUtil.isNotBlank(row.getShopCode())) {
            return row.getShopCode();
        }
        row = ensureRow();
        if (StrUtil.isNotBlank(row.getShopCode())) {
            return row.getShopCode();
        }
        for (int i = 0; i < 12; i++) {
            String candidate = randomShopCode();
            try {
                int updated = settingMapper.update(null, new LambdaUpdateWrapper<BarShopSettingDO>()
                        .eq(BarShopSettingDO::getId, row.getId())
                        .and(w -> w.isNull(BarShopSettingDO::getShopCode).or().eq(BarShopSettingDO::getShopCode, ""))
                        .set(BarShopSettingDO::getShopCode, candidate));
                if (updated > 0) {
                    return candidate;
                }
                BarShopSettingDO reloaded = find();
                if (reloaded != null && StrUtil.isNotBlank(reloaded.getShopCode())) {
                    return reloaded.getShopCode();
                }
            } catch (DuplicateKeyException ignored) {
                // 小概率随机码冲突，重试下一个随机码
            }
        }
        throw new IllegalStateException("生成门店企业号失败，请稍后重试");
    }

    /** 1.3.0 Slice 6B：跨租户为指定门店确保并获取企业号（仅在多店选店等管理/鉴权场景下调用） */
    public String ensureShopCodeForTenant(Long tenantId) {
        if (tenantId == null || tenantId <= 0) {
            return null;
        }
        return cn.iocoder.yudao.framework.tenant.core.util.TenantUtils.execute(tenantId, this::ensureShopCode);
    }

    /** 1.3.0 Slice 6B：凭企业号全平台查找门店配置行（忽略租户） */
    public BarShopSettingDO findByShopCodeIgnoreTenant(String shopCode) {
        String clean = normalizeShopCode(shopCode);
        if (clean == null) {
            return null;
        }
        return cn.iocoder.yudao.framework.tenant.core.util.TenantUtils.executeIgnore(() ->
                settingMapper.selectOne(new LambdaQueryWrapperX<BarShopSettingDO>()
                        .eq(BarShopSettingDO::getShopCode, clean)));
    }

    /** 1.3.0 Slice 6B L3 加固：凭自定义展示店名精确查找唯一门店租户 ID（重名返回 null 强制走企业号选店） */
    public Long findSingleTenantIdByShopNameIgnoreTenant(String shopName) {
        String clean = StrUtil.trim(shopName);
        if (StrUtil.isBlank(clean)) {
            return null;
        }
        List<BarShopSettingDO> rows = cn.iocoder.yudao.framework.tenant.core.util.TenantUtils.executeIgnore(() ->
                settingMapper.selectList(new LambdaQueryWrapperX<BarShopSettingDO>()
                        .eq(BarShopSettingDO::getShopName, clean)
                        .last("LIMIT 2")));
        if (rows.size() == 1 && rows.get(0).getTenantId() != null && rows.get(0).getTenantId() > 1L) {
            return rows.get(0).getTenantId();
        }
        return null;
    }

    public static String normalizeShopCode(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim().toUpperCase(Locale.ROOT);
        if (!t.matches("^[A-Z0-9]{6,16}$")) {
            return null;
        }
        return t;
    }

    public static String randomShopCode() {
        StringBuilder sb = new StringBuilder(SHOP_CODE_LEN);
        for (int i = 0; i < SHOP_CODE_LEN; i++) {
            sb.append(SHOP_CODE_ALPHABET.charAt(SHOP_CODE_RNG.nextInt(SHOP_CODE_ALPHABET.length())));
        }
        return sb.toString();
    }

    private BarShopSettingDO find() {
        return settingMapper.selectOne(new LambdaQueryWrapperX<BarShopSettingDO>());
    }

    private BarShopSettingDO ensureRow() {
        BarShopSettingDO row = find();
        if (row != null) {
            return row;
        }
        for (int attempt = 0; attempt < 8; attempt++) {
            BarShopSettingDO created = new BarShopSettingDO();
            created.setShopCode(randomShopCode());
            created.setFloatAmount(0);
            created.setPositionsSeeded(false);
            created.setAutoClearAfterPay(false);
            created.setUnpaidCancelMinutes(UNPAID_CANCEL_DEFAULT);
            created.setWipeMode(BarShopSettingDO.WIPE_NONE);
            created.setWipeScanEnabled(true);
            created.setWipePosEnabled(true);
            created.setAllowDeleteProduct(true);
            created.setAllowChannelRefund(true);
            created.setVoidApprovalEnabled(true);
            created.setSwapApprovalEnabled(true);
            created.setShowTableAmount(true);
            created.setPostpayAllowCancel(false);
            created.setLongPressEnterTable(false);
            created.setAutoClearEnabled(false);
            created.setAutoDailyCloseEnabled(false);
            created.setWineAutoStockIn(false);
            try {
                settingMapper.insert(created);
                return created;
            } catch (DuplicateKeyException e) {
                BarShopSettingDO existing = settingMapper.selectOne(new LambdaQueryWrapperX<BarShopSettingDO>().last("FOR SHARE"));
                if (existing != null) {
                    return existing;
                }
            }
        }
        return settingMapper.selectOne(new LambdaQueryWrapperX<BarShopSettingDO>().last("FOR SHARE"));
    }

    // ========== 校验与解析辅助 ==========

    private static String trimOrNull(String s, int maxLen) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty()) return null;
        return t.length() > maxLen ? t.substring(0, maxLen) : t;
    }

    private static String validateOptionalTime(String raw, boolean required, String label) {
        if (raw == null || raw.isBlank()) {
            if (required) {
                throw invalidParamException(label + "不能为空（格式 HH:mm）");
            }
            return null;
        }
        String t = raw.trim();
        if (!HHMM.matcher(t).matches()) {
            throw invalidParamException(label + "格式须为 HH:mm");
        }
        return t;
    }

    private static Set<Integer> parseWeekdays(String raw) {
        Set<Integer> out = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) return out;
        for (String tok : raw.split(",")) {
            try {
                int v = Integer.parseInt(tok.trim());
                if (v >= 1 && v <= 7) out.add(v);
            } catch (NumberFormatException ignored) {}
        }
        return out;
    }

    private static Set<Integer> parseWeekdaysOrAll(String raw) {
        Set<Integer> s = parseWeekdays(raw);
        if (s.isEmpty()) {
            return new LinkedHashSet<>(List.of(1, 2, 3, 4, 5, 6, 7));
        }
        return s;
    }

    private static String normalizeWeekdays(List<Integer> list) {
        if (list == null || list.isEmpty()) {
            return null;
        }
        TreeSet<Integer> valid = new TreeSet<>();
        for (Integer v : list) {
            if (v == null || v < 1 || v > 7) {
                throw invalidParamException("营业星期须在 1 到 7 之间");
            }
            valid.add(v);
        }
        if (valid.size() == 7) {
            return null;
        }
        return String.join(",", valid.stream().map(String::valueOf).toList());
    }

    public static List<TimeSlot> parseTimeSlots(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            List<TimeSlot> list = JsonUtils.parseArray(json, TimeSlot.class);
            if (list == null) return List.of();
            return list.stream()
                    .filter(s -> s != null && s.getStart() != null && s.getEnd() != null
                            && HHMM.matcher(s.getStart()).matches() && HHMM.matcher(s.getEnd()).matches())
                    .toList();
        } catch (Exception e) {
            return List.of();
        }
    }

    private static List<TimeSlot> normalizeTimeSlots(List<TimeSlot> list) {
        if (list == null || list.isEmpty()) return List.of();
        if (list.size() > 6) {
            throw invalidParamException("最多配置 6 个营业时段");
        }
        List<TimeSlot> out = new ArrayList<>();
        for (TimeSlot s : list) {
            if (s == null) continue;
            String st = s.getStart() == null ? "" : s.getStart().trim();
            String en = s.getEnd() == null ? "" : s.getEnd().trim();
            if (!HHMM.matcher(st).matches() || !HHMM.matcher(en).matches()) {
                throw invalidParamException("营业时段格式须为 HH:mm");
            }
            if (st.equals(en)) {
                throw invalidParamException("营业时段开始时间与结束时间不能相同");
            }
            TimeSlot ts = new TimeSlot();
            ts.setStart(st);
            ts.setEnd(en);
            out.add(ts);
        }
        return out;
    }

    public static Map<String, String> parseTableColors(String json) {
        Map<String, String> out = new LinkedHashMap<>();
        if (json == null || json.isBlank()) return out;
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = JsonUtils.parseObject(json, Map.class);
            if (raw != null) {
                for (Map.Entry<String, Object> e : raw.entrySet()) {
                    if (TABLE_COLOR_KEYS.contains(e.getKey()) && e.getValue() != null) {
                        String c = String.valueOf(e.getValue()).trim();
                        if (HEX_COLOR.matcher(c).matches()) {
                            out.put(e.getKey(), c.toUpperCase());
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static Map<String, String> normalizeTableColors(Map<String, String> in) {
        Map<String, String> out = new LinkedHashMap<>();
        if (in == null || in.isEmpty()) return out;
        for (Map.Entry<String, String> e : in.entrySet()) {
            if (!TABLE_COLOR_KEYS.contains(e.getKey())) continue;
            String v = e.getValue() == null ? "" : e.getValue().trim();
            if (v.isEmpty()) continue;
            if (!HEX_COLOR.matcher(v).matches()) {
                throw invalidParamException("桌台颜色须为标准十六进制色值（如 #181B24）");
            }
            out.put(e.getKey(), v.toUpperCase());
        }
        return out;
    }

    public static ShopMediaDTO parseMedia(String json) {
        if (json == null || json.isBlank()) return new ShopMediaDTO();
        try {
            ShopMediaDTO m = JsonUtils.parseObject(json, ShopMediaDTO.class);
            return m == null ? new ShopMediaDTO() : m;
        } catch (Exception e) {
            return new ShopMediaDTO();
        }
    }

    private static ShopMediaDTO normalizeMedia(ShopMediaDTO in) {
        ShopMediaDTO out = new ShopMediaDTO();
        if (in == null) return out;
        out.setBannerUrls(cleanUrlList(in.getBannerUrls(), 6));
        out.setDoorUrl(cleanUrl(in.getDoorUrl()));
        out.setLogoUrl(cleanUrl(in.getLogoUrl()));
        out.setBizLicenseUrl(cleanUrl(in.getBizLicenseUrl()));
        out.setFoodLicenseUrl(cleanUrl(in.getFoodLicenseUrl()));
        return out;
    }

    private static String cleanUrl(String u) {
        if (u == null) return null;
        String t = u.trim();
        if (t.isEmpty() || t.length() > 300) return null;
        // Helium P2-9：仅允许相对路径 /bar/photo/view?... 或 https:// 安全地址（小程序 TLS 拒 http://），防 javascript: XSS
        if (t.startsWith("/bar/photo/view") || t.startsWith("https://")) {
            return t;
        }
        return null;
    }

    private static List<String> cleanUrlList(List<String> list, int max) {
        if (list == null || list.isEmpty()) return List.of();
        List<String> out = new ArrayList<>();
        for (String u : list) {
            String c = cleanUrl(u);
            if (c != null && !out.contains(c)) {
                out.add(c);
                if (out.size() >= max) break;
            }
        }
        return out;
    }

    public static SmsConfigDTO parseSmsConfig(String json) {
        SmsConfigDTO def = SmsConfigDTO.defaults();
        if (json == null || json.isBlank()) return def;
        try {
            SmsConfigDTO parsed = JsonUtils.parseObject(json, SmsConfigDTO.class);
            if (parsed == null) return def;
            return normalizeSmsConfig(parsed);
        } catch (Exception e) {
            return def;
        }
    }

    public static SmsConfigDTO normalizeSmsConfig(SmsConfigDTO in) {
        SmsConfigDTO out = SmsConfigDTO.defaults();
        if (in == null) return out;
        if (in.getMemberSpendVerify() != null) out.setMemberSpendVerify(in.getMemberSpendVerify());
        if (in.getMemberCouponVerify() != null) out.setMemberCouponVerify(in.getMemberCouponVerify());
        if (in.getReserveOkGuest() != null) out.setReserveOkGuest(in.getReserveOkGuest());
        if (in.getReserveOkStaff() != null) out.setReserveOkStaff(in.getReserveOkStaff());
        if (in.getReserveArriveGuest() != null) out.setReserveArriveGuest(in.getReserveArriveGuest());
        if (in.getReserveArriveStaff() != null) out.setReserveArriveStaff(in.getReserveArriveStaff());
        if (in.getMemberTopup() != null) out.setMemberTopup(in.getMemberTopup());
        if (in.getMemberAdminAdjust() != null) out.setMemberAdminAdjust(in.getMemberAdminAdjust());
        if (in.getMemberSpend() != null) out.setMemberSpend(in.getMemberSpend());
        if (in.getMemberTopupCoupon() != null) out.setMemberTopupCoupon(in.getMemberTopupCoupon());
        if (in.getMemberManualCoupon() != null) out.setMemberManualCoupon(in.getMemberManualCoupon());
        if (in.getCreditSignGuest() != null) out.setCreditSignGuest(in.getCreditSignGuest());
        if (in.getCreditRepayGuest() != null) out.setCreditRepayGuest(in.getCreditRepayGuest());
        if (in.getVoucherRedeemGuest() != null) out.setVoucherRedeemGuest(in.getVoucherRedeemGuest());
        if (in.getWineTakeVerify() != null) out.setWineTakeVerify(in.getWineTakeVerify());
        if (in.getWineStoreNotify() != null) out.setWineStoreNotify(in.getWineStoreNotify());
        if (in.getWineStoreShowDetail() != null) out.setWineStoreShowDetail(in.getWineStoreShowDetail());
        if (in.getWineTakeNotify() != null) out.setWineTakeNotify(in.getWineTakeNotify());
        if (in.getWineTakeShowDetail() != null) out.setWineTakeShowDetail(in.getWineTakeShowDetail());
        if (in.getWineExtendNotify() != null) out.setWineExtendNotify(in.getWineExtendNotify());
        if (in.getWineExpireRemind() != null) out.setWineExpireRemind(in.getWineExpireRemind());
        if (in.getRemindDays() != null) {
            out.setRemindDays(normalizeRemindDays(in.getRemindDays()));
        }
        if (in.getRemindHour() != null) {
            int h = in.getRemindHour();
            if (h < 0 || h > 23) {
                throw invalidParamException("自动到期提醒时间须在 0 到 23 整点之间");
            }
            out.setRemindHour(h);
        }
        return out;
    }

    public static String normalizeRemindDays(String raw) {
        if (raw == null || raw.isBlank()) {
            return "1,3,7";
        }
        TreeSet<Integer> days = new TreeSet<>();
        for (String tok : raw.replace('，', ',').split(",")) {
            String t = tok.trim();
            if (t.isEmpty()) continue;
            int v;
            try {
                v = Integer.parseInt(t);
            } catch (NumberFormatException e) {
                throw invalidParamException("到期提醒天数须为英文逗号分隔的正整数（如 1,3,5,7）");
            }
            if (v < 1 || v > 60) {
                throw invalidParamException("到期提醒天数每项须在 1 到 60 天之间");
            }
            days.add(v);
        }
        if (days.isEmpty()) {
            throw invalidParamException("请至少填写 1 个到期提醒天数（1~60）");
        }
        if (days.size() > 12) {
            throw invalidParamException("到期提醒天数最多设置 12 个节点");
        }
        return String.join(",", days.stream().map(String::valueOf).toList());
    }

    // ========== DTOs ==========

    @Data
    public static class TimeSlot {
        private String start;
        private String end;
    }

    @Data
    public static class ShopMediaDTO {
        private List<String> bannerUrls = List.of();
        private String doorUrl;
        private String logoUrl;
        private String bizLicenseUrl;
        private String foodLicenseUrl;
    }

    @Data
    public static class ShopProfileDTO {
        private String shopCode;
        private String shopName;
        private String shortName;
        private String contactPhone;
        private String complaintPhone;
        private String address;
        private BigDecimal latitude;
        private BigDecimal longitude;
        private List<Integer> openWeekdays;
        private List<TimeSlot> openTimeSlots;
        private String notice;
        private ShopMediaDTO media;
        private Boolean openNow;
        private String openHoursText;
        private Integer wipeMode;
        private Boolean wipeScanEnabled;
    }

    @Data
    public static class ShopParamsDTO {
        private Integer floatAmount;
        private Boolean autoClearAfterPay;
        private Integer unpaidCancelMinutes;
        private Integer wipeMode;
        private Boolean wipeScanEnabled;
        private Boolean wipePosEnabled;
        private Boolean allowDeleteProduct;
        private Boolean allowChannelRefund;
        private Boolean voidApprovalEnabled;
        private Boolean swapApprovalEnabled;
        private Boolean showTableAmount;
        private Boolean postpayAllowCancel;
        private Map<String, String> tableColors;
        private Boolean longPressEnterTable;
        private Boolean autoClearEnabled;
        private String autoClearTime;
        private Boolean autoDailyCloseEnabled;
        private String autoDailyCloseTime;
        private Boolean wineAutoStockIn;
        private Boolean autoStockDocOnDailyClose;
    }

    @Data
    public static class SmsConfigDTO {
        // 安全验证 (2)
        private Boolean memberSpendVerify;
        private Boolean memberCouponVerify;
        // 预订通知 (4)
        private Boolean reserveOkGuest;
        private Boolean reserveOkStaff;
        private Boolean reserveArriveGuest;
        private Boolean reserveArriveStaff;
        // 会员账单 (8)
        private Boolean memberTopup;
        private Boolean memberAdminAdjust;
        private Boolean memberSpend;
        private Boolean memberTopupCoupon;
        private Boolean memberManualCoupon;
        private Boolean creditSignGuest;
        private Boolean creditRepayGuest;
        private Boolean voucherRedeemGuest;
        // 存取酒与到期提醒 (7 + 2 params)
        private Boolean wineTakeVerify;
        private Boolean wineStoreNotify;
        private Boolean wineStoreShowDetail;
        private Boolean wineTakeNotify;
        private Boolean wineTakeShowDetail;
        private Boolean wineExtendNotify;
        private Boolean wineExpireRemind;
        private String remindDays;
        private Integer remindHour;

        public static SmsConfigDTO defaults() {
            SmsConfigDTO d = new SmsConfigDTO();
            d.setMemberSpendVerify(false);
            d.setMemberCouponVerify(false);
            d.setReserveOkGuest(true);
            d.setReserveOkStaff(true);
            d.setReserveArriveGuest(false);
            d.setReserveArriveStaff(true);
            d.setMemberTopup(true);
            d.setMemberAdminAdjust(true);
            d.setMemberSpend(true);
            d.setMemberTopupCoupon(true);
            d.setMemberManualCoupon(true);
            d.setCreditSignGuest(true);
            d.setCreditRepayGuest(true);
            d.setVoucherRedeemGuest(true);
            d.setWineTakeVerify(true);
            d.setWineStoreNotify(true);
            d.setWineStoreShowDetail(true);
            d.setWineTakeNotify(true);
            d.setWineTakeShowDetail(true);
            d.setWineExtendNotify(true);
            d.setWineExpireRemind(true);
            d.setRemindDays("1,3,7");
            d.setRemindHour(16);
            return d;
        }
    }

    @Data
    public static class FullSettingDTO {
        private ShopProfileDTO profile;
        private ShopParamsDTO params;
        private SmsConfigDTO smsConfig;
    }
}
