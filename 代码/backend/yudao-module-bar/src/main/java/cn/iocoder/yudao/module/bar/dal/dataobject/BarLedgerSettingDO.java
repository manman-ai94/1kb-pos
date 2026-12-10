package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 记账的设置。现在只有一样：扫码收款的手续费率，只有平台能填，没填就是 0。
 */
@TableName("bar_ledger_setting")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarLedgerSettingDO extends BaseDO {

    @TableId
    private Long id;
    /** 扫码收款的手续费率，万分之几：38 就是 0.38% */
    private Integer feeRateBp;

}
