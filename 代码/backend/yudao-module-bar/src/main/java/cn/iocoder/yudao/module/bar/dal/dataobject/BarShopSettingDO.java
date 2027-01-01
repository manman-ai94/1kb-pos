package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.util.List;

/**
 * 门店设置。核心的一张表，不属于任何增值模块；每家店最多一行，没有那一行就当默认值（见 BarShopSettingService）。
 */
@TableName(value = "bar_shop_setting", autoResultMap = true)
@Data
@EqualsAndHashCode(callSuper = true)
public class BarShopSettingDO extends BaseDO {

    public static final int WIPE_NONE = 0;
    public static final int WIPE_FEN = 1;
    public static final int WIPE_JIAO = 2;
    public static final int WIPE_YUAN_UNIT = 3;

    @TableId
    private Long id;
    /** 租户编号（Yudao 租户插件自动维护，公开查店忽略租户时读取） */
    private Long tenantId;
    /** 1.3.0 Slice 6B：全平台唯一非顺序随机企业号（6-8位，用于员工自主注册查店与多店登录选店） */
    private String shopCode;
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

    // ========== 1.1.0 Batch 1：门店门面 ==========
    private String shopName;
    private String shortName;
    private String contactPhone;
    private String complaintPhone;
    private String address;
    private BigDecimal latitude;
    private BigDecimal longitude;
    /** 营业星期（1-7 英文逗号，如 "1,2,3,4,5,6,7"；空=全周） */
    private String openWeekdays;
    /** 营业时段 JSON 数组 [{"start":"18:00","end":"03:00"}]；空=全天 */
    private String openTimeSlots;
    private String notice;
    /** 门店媒体与证照 JSON */
    private String mediaJson;

    // ========== 1.1.0 Batch 1：自动抹零 ==========
    /** 0=实款实收 1=抹去分 2=抹去角分 3=抹去个位元及角分 */
    private Integer wipeMode;
    private Boolean wipeScanEnabled;
    private Boolean wipePosEnabled;

    // ========== 1.1.0 Batch 1：基础参数扩展 ==========
    private Boolean allowDeleteProduct;
    private Boolean allowChannelRefund;
    private Boolean voidApprovalEnabled;
    private Boolean swapApprovalEnabled;
    private Boolean showTableAmount;
    private Boolean postpayAllowCancel;
    private String tableColorsJson;
    private Boolean longPressEnterTable;
    private Boolean autoClearEnabled;
    private String autoClearTime;
    private Boolean autoDailyCloseEnabled;
    private String autoDailyCloseTime;
    /** Batch 3 预留：日结存酒自动入库开关 */
    private Boolean wineAutoStockIn;
    /** 1.6.0 #16：日结自动生成库存单据总开关（含销售出库XS、反结冲回TL、整支存取酒CJ/QJ、回收HS；默认关闭） */
    private Boolean autoStockDocOnDailyClose;
    /** 22 项短信开关与到期提醒参数 JSON */
    private String smsConfigJson;

    // ========== 1.2.0 平台软冻结状态 ==========
    /** 是否被平台软冻结（true 时拦截门店业务写操作，放行只读查账与导出） */
    private Boolean frozen;
    private String frozenReason;
    private java.time.LocalDateTime frozenAt;
    private Long frozenBy;

}
