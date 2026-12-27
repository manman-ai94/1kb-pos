package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 1.3.0 Slice 3：门店独立支付方式配置。
 * - 系统内置 6 项（wx/ali/cash/member/meituan/douyin）不可删除；
 * - 自定义线下方式 legacy_method=90，允许软删除（deleted=1），绝不破坏历史账；
 * - 客人扫码端开关（scanOrderOn / scanTopupOn）后端强校验，自定义线下方式硬锁禁止开启防逃单。
 */
@TableName("bar_pay_method")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarPayMethodDO extends BaseDO {

    public static final String CODE_WX = "wx";
    public static final String CODE_ALI = "ali";
    public static final String CODE_CASH = "cash";
    public static final String CODE_MEMBER = "member";
    public static final String CODE_MEITUAN = "meituan";
    public static final String CODE_DOUYIN = "douyin";

    public static final int LEGACY_CUSTOM = 90;

    @TableId
    private Long id;
    private String code;
    private String name;
    /** 是否系统内置 6 项（不可删） */
    private Boolean builtin;
    /** 兼容旧方式码：1微信 2支付宝 3现金 4团购券 5会员卡 90自定义线下 */
    private Integer legacyMethod;
    /** 团购平台：1美团 2抖音 null其他 */
    private Integer grouponPlatform;
    /** 销售/营销业绩占比 0~100（K1 同一字段；会员卡为本金占比） */
    private Integer perfRatio;
    /** 仅会员卡使用：赠金业绩占比 0~100 */
    private Integer memberGiftPerfRatio;
    /** 是否允许退款 */
    private Boolean allowRefund;
    /** 是否计入营业实收（会员卡固定 false 走独立会员消费口径） */
    private Boolean countInRev;
    /** 收银端点单收款可用 */
    private Boolean posOrderOn;
    /** 收银端会员充值可用 */
    private Boolean posTopupOn;
    /** 客人扫码点单可用（仅在线真通道 1/2 与会员卡 5 可开） */
    private Boolean scanOrderOn;
    /** 客人扫码充值可用（仅在线真通道 1/2 可开） */
    private Boolean scanTopupOn;
    /** 总开关 */
    private Boolean enabled;
    /** 排序（小的在前） */
    private Integer sort;

}
