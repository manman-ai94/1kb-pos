package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@TenantIgnore
@TableName("bar_platform_kv")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarPlatformKvDO extends BaseDO {

    public static final String KEY_WAIVER_THRESHOLD_FEN = "waiver.monthly_threshold_fen";
    public static final String KEY_BASE_MIN_ANNUAL_FEE_FEN = "base.min_annual_fee_fen";
    public static final String KEY_AI_MONTHLY_FEE_FEN = "ai.monthly_fee_fen";

    @TableId(type = IdType.INPUT)
    private String k;
    private String v;
    private String remark;

}
