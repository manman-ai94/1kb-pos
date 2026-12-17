package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 门店设置。核心的一张表，不属于任何增值模块；每家店最多一行，没有那一行就当默认值（见 BarShopSettingService）。
 * 现在只有两样：固定备用金、新店自带的岗位补过没有。
 */
@TableName(value = "bar_shop_setting", autoResultMap = true)
@Data
@EqualsAndHashCode(callSuper = true)
public class BarShopSettingDO extends BaseDO {

    @TableId
    private Long id;
    /** 固定备用金，单位：分。自动开班直接用它；手动开班时先填好它 */
    private Integer floatAmount;
    /** 新店自带的三个岗位补过没有。只补一次，店主删光了不再补回来 */
    private Boolean positionsSeeded;
    /** 0.8.0 #14 付款后是否默认自动清台（false/空=不默认清台，保留在座；true=付款后自动清台） */
    private Boolean autoClearAfterPay;
    /** 0.9.0 #11 老板看板自定义勾选显示的模块列表（null=默认全展示） */
    @TableField(typeHandler = JacksonTypeHandler.class, updateStrategy = FieldStrategy.ALWAYS)
    private List<String> dashboardCards;
    /** 0.9.3 支付方式计提六个开关（JSON），只有店主能改。空 = 默认（见 BarPayCommissionService） */
    private String payCommissionJson;
    /** 0.9.6 #4 未结订单超时自动取消分钟数（默认 10 分钟，0=关闭自动取消，1-120=分钟） */
    private Integer unpaidCancelMinutes;

}
