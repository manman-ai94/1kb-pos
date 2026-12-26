package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

/**
 * 预设优惠：老板预先建好的常用优惠，店员结账时点一下就用上。
 *
 * JSON 栏（scope、positionIds）用 LambdaUpdateWrapper.set(...) 写时不走 JacksonTypeHandler：
 * 先用 JsonUtils.toJsonString 转成字符串再 set，清空就 set(null)；insert、updateById 写整个对象时 typeHandler 会生效。
 */
@TableName(value = "bar_promo", autoResultMap = true)
@Data
@EqualsAndHashCode(callSuper = true)
public class BarPromoDO extends BaseDO {

    /** 打折：整单打，或者只对范围里的酒打（分类、某一款酒） */
    public static final int TYPE_DISCOUNT = 1;
    /** 满减：满多少减多少（可以只看范围里的酒） */
    public static final int TYPE_FULL_REDUCE = 2;
    /** 送一杯指定的酒 */
    public static final int TYPE_GIFT = 3;

    /** 范围里的一项是一个分类（见 {@link ScopeItem#getKind()}） */
    public static final int KIND_CATEGORY = 1;
    /** 范围里的一项是某一款酒 */
    public static final int KIND_PRODUCT = 2;

    @TableId
    private Long id;
    private String name;
    /** 方式：1 打折 2 满减 3 送一杯指定的酒 */
    private Integer type;
    /** 打几折，百分数：80 是 8 折 */
    private Integer rate;
    /**
     * 能用这条优惠的酒：分类（kind 1）和某一款酒（kind 2），带保存时的名字（酒单上删了也认得出）。空着就是整单。
     * 打折、满减都能用；送酒不用（送哪款酒还是 giftProductId）。只算单点的酒，团购套餐不参加。
     * 表里原来的 category_ids（只能按分类打折）整改 D 起不再读写，老数据由 045 搬进这里；那一栏留着对照、回退，代码里没有对应的字段
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<ScopeItem> scope;
    /** 满多少，单位：分 */
    private Integer threshold;
    /** 减多少，单位：分 */
    private Integer reduce;
    /** 送哪款酒 */
    private Long giftProductId;
    private String giftProductName;
    /** 星期几能用，比如 "1,2,3,4,7"（1 是周一）。空着就是每天 */
    private String days;
    /** 几点开始能用，比如 19:00。空着就是不限时段 */
    private String startTime;
    /** 几点结束。比开始早就是跨过半夜 */
    private String endTime;
    /** 1.0.6 #10 活动有效日期区间（可空=长期有效） */
    private java.time.LocalDate validStartDate;
    private java.time.LocalDate validEndDate;
    /** 1.0.6 #10 参与渠道：扫码点单 / 收银台 */
    private Boolean allowScan;
    private Boolean allowCashier;
    /** 1.0.6 #10 (Boss 2A) 是否与会员优惠同享（默认 false 互斥防亏本） */
    private Boolean stackWithMember;
    /** v1.1.2 #3 是否允许与其他活动叠加（默认 false 互斥防误折亏本，互叠双方须均勾选 true） */
    private Boolean stackWithPromo;
    /** 1.0.6 #10 收银台 / 扫码点单自动参与折扣 */
    private Boolean autoApplyCashier;
    private Boolean autoApplyScan;
    private Boolean enabled;
    /**
     * 哪些岗位能用：存岗位编号。空着或者是空列表就是只有店主能用；没分岗位的人一律不能用；店主都能用。
     * 新建时默认勾上当时所有的岗位，以后新加的岗位不会自动加进来（见 BarPermService.canUsePromo）
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<Long> positionIds;

    /** 范围里的一项：一个分类，或者某一款酒。单上存的优惠样子（BarOrderDO.PromoRule）也用它 */
    @Data
    public static class ScopeItem {
        /** 1 分类（{@link #KIND_CATEGORY}） 2 某一款酒（{@link #KIND_PRODUCT}） */
        private Integer kind;
        /** 分类或酒款的编号 */
        private Long id;
        /** 保存时的名字。酒单上删了也认得出（显示成"已删除"） */
        private String name;
    }

}
