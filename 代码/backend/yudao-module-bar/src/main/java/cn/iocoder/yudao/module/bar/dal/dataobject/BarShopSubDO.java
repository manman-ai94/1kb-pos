package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 1.0.0 Batch 2（3A + 4C 双轨兼容）：门店商业订阅与试用授权表。
 * - 直客轨（TRIAL_MONTHLY_WAIVE）：基础收银免费（base_annual_fee_fen >= 0，默认 0）+ 5 天全功能试用 + ¥99/月或真实通道月净流水达标免次月；
 * - 代理/年费买断轨（ANNUAL_BUYOUT）：年费开户包底价 ¥2,000/年（base_annual_fee_fen >= 200000 分）；
 * - 所有到期时间统一对齐 06:00 营业日切点，严禁凌晨营业中突停服务。
 */
@TenantIgnore
@TableName("bar_shop_sub")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarShopSubDO extends BaseDO {

    public static final String PLAN_TRIAL_MONTHLY_WAIVE = "TRIAL_MONTHLY_WAIVE";
    public static final String PLAN_ANNUAL_BUYOUT = "ANNUAL_BUYOUT";

    public static final int STATUS_ACTIVE = 1;
    public static final int STATUS_DISABLED = 2;

    /** 基础收银软件最低年费：¥2,000/年（分） */
    public static final int MIN_BASE_ANNUAL_FEE_FEN = 200_000;
    /** 默认 AI 管家与增值模块月费：¥99/月（分） */
    public static final int DEFAULT_AI_MONTHLY_FEE_FEN = 9_900;
    /** 默认免次月订阅费真实通道月净流水门槛：¥60,000/月（分） */
    public static final int DEFAULT_WAIVER_THRESHOLD_FEN = 6_000_000;

    @TableId
    private Long id;
    private Long tenantId;
    private String planType;
    private Integer baseAnnualFeeFen;
    private LocalDateTime baseExpireAt;
    private LocalDateTime trialStartAt;
    private LocalDateTime trialEndAt;
    private LocalDateTime aiExpireAt;
    private Integer aiMonthlyFeeFen;
    private Integer monthlyThresholdFen;
    private String graceUntilMonth;
    private Long carryRefundFen;
    private String lastWaiverMonth;
    private Integer status;
    private Integer version;
    private String remark;

}
