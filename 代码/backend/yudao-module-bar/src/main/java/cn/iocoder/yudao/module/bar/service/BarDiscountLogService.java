package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDiscountLogDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderDiscountLogMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarShiftMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDiscountLogDO.*;

/**
 * 单上优惠的改动记录（整改 D）：每改一次优惠记一条，只增不改，结账页能翻（"优惠记录"）。
 *
 * 记哪几种（见 BarOrderDiscountLogDO 的 ACTION_ 开头那几个）：手动打折、手动减免、抹零（取消抹零）、用预设优惠（打折满减之间直接换也是这个）、
 * 取消预设优惠、手动和预设互相换掉、退单后减免自动降（系统做的，谁改的是空）、删掉的优惠自动取消（只有补数据之前的老单会碰上）。
 * 改之前、改之后存成给人看的几个字（"无""8 折""减 ¥20""熟客 9 折"），用这里的几个小方法写，各处写法一样。
 *
 * 班次、营业日取当时的：调用的人这次操作已经按住了班次的（比如退单之后自动降减免），把按住的那一班传进来；
 * 没有的（改优惠不动钱，不碰班次）只普通读一下进行中的那一班，不按住、不开班，没有班时班次是空、营业日按现在往前推 6 小时。
 * 只写数据库，没有别的动作：会自动重做的写接口（@BarRetryOnDeadlock）、预览那种最后回滚的事务里都能调。
 * 在事务里调的话，放在查操作编号之后（锁单之后的第一次普通读要留给查操作编号，见 BarPayService 开头）。
 */
@Service
public class BarDiscountLogService {

    /** 给人看的几个字最多多长（跟表里的栏一样） */
    private static final int TEXT_MAX = 40;
    /** 没有优惠 */
    public static final String NONE = "无";

    @Resource
    private BarOrderDiscountLogMapper logMapper;
    @Resource
    private BarShiftMapper shiftMapper;
    @Resource
    private BarBizDayService bizDayService;

    /** 记一条。byUserId 是谁改的，系统自动的传空。班次只普通读一下进行中的那一班 */
    public void log(Long orderId, int action, String before, String after, Long byUserId) {
        log(orderId, action, before, after, byUserId, null);
    }

    /** 记一条。held 是这次操作按住的那一班（BarShiftLock 回的），传空就只普通读一下进行中的那一班 */
    public void log(Long orderId, int action, String before, String after, Long byUserId, BarShiftLock.Held held) {
        LocalDateTime now = LocalDateTime.now();
        Long shiftId;
        LocalDate bizDate;
        if (held != null) {
            shiftId = held.id();
            bizDate = held.bizDate();
        } else {
            BarShiftDO open = shiftMapper.selectOne(BarShiftDO::getStatus, BarShiftDO.STATUS_OPEN);
            shiftId = open == null ? null : open.getId();
            bizDate = open == null ? bizDayService.todayWithoutOpenShift(now) : BarBizDayService.bizDateOf(open);
        }
        BarOrderDiscountLogDO row = new BarOrderDiscountLogDO();
        row.setOrderId(orderId);
        row.setAction(action);
        row.setBeforeText(cut(before));
        row.setAfterText(cut(after));
        row.setOperatedBy(byUserId);
        row.setOperatedAt(now);
        row.setShiftId(shiftId);
        row.setBizDate(bizDate);
        logMapper.insert(row);
    }

    /** 一张单的优惠记录，晚的在前 */
    public List<BarOrderDiscountLogDO> list(Long orderId) {
        if (orderId == null) {
            return List.of();
        }
        return logMapper.selectList(new LambdaQueryWrapperX<BarOrderDiscountLogDO>()
                .eq(BarOrderDiscountLogDO::getOrderId, orderId).orderByDesc(BarOrderDiscountLogDO::getId));
    }

    // ========== 给人看的几个字 ==========

    /** 手动打折：100（或空）是"无"，90 是"9 折"，85 是"8.5 折" */
    public static String rateText(Integer rate) {
        return rate == null || rate >= 100 ? NONE : BarPermService.floorText(rate) + " 折";
    }

    /** 手动减免：0（或空）是"无"，2000 是"减 ¥20"，1360 是"减 ¥13.60" */
    public static String reduceText(Integer reduce) {
        return reduce == null || reduce <= 0 ? NONE : "减 ¥" + yuan(reduce);
    }

    /** 手动折扣整个写出来（换掉的时候用）："8 折""减 ¥20""8 折减 ¥20"，都没有是"无" */
    public static String manualText(Integer rate, Integer reduce) {
        String r = rateText(rate);
        String d = reduceText(reduce);
        if (NONE.equals(r)) {
            return d;
        }
        return NONE.equals(d) ? r : r + d;
    }

    /** 抹零：抹了是"抹零"，没抹是"无" */
    public static String wipeText(boolean wipe) {
        return wipe ? "抹零" : NONE;
    }

    /** 预设优惠：它的名字，没有是"无" */
    public static String promoText(String name) {
        return name == null || name.isBlank() ? NONE : name;
    }

    /** 这一条写成一句给人看的（结账页"优惠记录"一行里的那几个字），比如"打折 无 → 8 折""减 ¥13.60 → 减 ¥6.80""用「熟客 9 折」" */
    public static String text(BarOrderDiscountLogDO log) {
        String before = log.getBeforeText() == null ? NONE : log.getBeforeText();
        String after = log.getAfterText() == null ? NONE : log.getAfterText();
        int action = log.getAction() == null ? 0 : log.getAction();
        return switch (action) {
            case ACTION_RATE -> "打折 " + before + " → " + after;
            case ACTION_REDUCE -> "减免 " + before + " → " + after;
            case ACTION_WIPE -> NONE.equals(after) ? "取消抹零" : "抹零";
            case ACTION_PROMO_APPLY -> NONE.equals(before) ? "用「" + after + "」" : "「" + before + "」 → 「" + after + "」";
            case ACTION_PROMO_REMOVE -> "取消「" + before + "」";
            case ACTION_PROMO_GONE -> "取消「" + before + "」 · 已删除";
            default -> before + " → " + after;
        };
    }

    /** 分换成元，给人看的：2000 是"20"，1360 是"13.60" */
    static String yuan(int fen) {
        int abs = Math.abs(fen);
        String text = abs % 100 == 0 ? String.valueOf(abs / 100) : String.format("%d.%02d", abs / 100, abs % 100);
        return fen < 0 ? "-" + text : text;
    }

    private static String cut(String text) {
        if (text == null) {
            return null;
        }
        return text.length() <= TEXT_MAX ? text : text.substring(0, TEXT_MAX);
    }

}
