package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 提成规则的一版。每保存一次新增一条，旧的不改不删；一张单按它结清那一刻生效的那一版算。
 */
@TableName(value = "bar_commission_rule", autoResultMap = true)
@Data
@EqualsAndHashCode(callSuper = true)
public class BarCommissionRuleDO extends BaseDO {

    @TableId
    private Long id;
    /** 全店统一比例，万分之几：500 就是 5% */
    private Integer rateBp;
    /**
     * 0.6.4 会员充值的提成比例，万分之几：500 就是 5%（数据库默认 500，老规则也是）。只按充值的本金算，赠送的不算；
     * 记在业绩归属员工头上，撤回的原样冲掉。保存规则时不传就照上一版的
     */
    private Integer topupRateBp;
    /** 指定酒款每卖一份提多少。在这里的酒款不再按比例算 */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Fixed> products;
    /**
     * 团购套餐每份提多少（整改 C）。在这里的套餐按份给，不按比例算；没在这里的套餐，它分到的业绩按全店比例算。
     * 套餐里的杯不算任何提成（哪怕那款酒在 products 里）。老规则是空，等于"没有单设的套餐"
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<FixedSet> groupons;
    /** 这个时刻和之后结清的单按这一版算 */
    private LocalDateTime effectiveFrom;
    /**
     * 这一版是第一次设规则时选了"本月已结的单也算"的（整改 D）：生效时间提前到本月营业日 1 号起最早开的那一班的开班时间，
     * 本月前面结的单也按它算提成。只有第一版可能是 true
     */
    private Boolean backdated;
    private Long savedBy;

    /** 一款指定酒款（1.0.5 Batch 4A 5A：兼容固定金额与按商品实收比例两种模式，写入同一版本化规则表） */
    @Data
    public static class Fixed {
        /** 1 或 null = 按份固定金额（amount 分）；2 = 按该品实收有效业绩比例（rateBp 万分之几，0~5000 步长 50） */
        public static final int MODE_FIXED = 1;
        public static final int MODE_RATE = 2;

        private Long productId;
        /** 保存规则时的酒名。酒单上这款酒后来删了，也还认得出是哪款 */
        private String name;
        /** 模式：null/1=固定金额（分/份），2=按商品实收比例（rateBp 万分之几） */
        private Integer mode;
        /** 每卖一份提多少，单位：分。mode=1/null 时生效（填 0 就是这款酒不算提成）；mode=2 时强制 null */
        private Integer amount;
        /** 单品提成比例，万分之几（0~5000，50 的倍数）。mode=2 时生效（0 表示明确 0% 提成，不回退全店比例） */
        private Integer rateBp;

        public boolean isRateMode() {
            return Integer.valueOf(MODE_RATE).equals(mode);
        }
    }

    /** 一个单设了提成的团购套餐 */
    @Data
    public static class FixedSet {
        private Long grouponId;
        /** 保存规则时套餐的名字。套餐后来删了，也还认得出是哪个 */
        private String name;
        /** 保存规则时套餐的平台：1 美团 2 抖音 */
        private Integer platform;
        /** 每卖一份提多少，单位：分。填 0 就是这个套餐不算提成 */
        private Integer amount;
    }

}
