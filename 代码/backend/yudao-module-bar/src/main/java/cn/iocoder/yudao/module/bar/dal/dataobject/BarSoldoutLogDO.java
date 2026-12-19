package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/**
 * 商品估清扣减与回补幂等审计流水（1.0.5 Batch 2）。
 * (tenant_id, rid) 唯一索引彻底保证重复请求绝不双扣、绝不双补。
 */
@TableName("bar_soldout_log")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarSoldoutLogDO extends BaseDO {

    public static final String ACTION_DEDUCT = "DEDUCT";
    public static final String ACTION_RESTORE_PREPAY = "RESTORE_PREPAY";
    public static final String ACTION_RESTORE_VOID = "RESTORE_VOID";
    public static final String ACTION_RESTORE_SWAP = "RESTORE_SWAP";
    public static final String ACTION_ADMIN_SET = "ADMIN_SET";

    @TableId
    private Long id;
    /** 幂等操作编号（同店唯一） */
    private String rid;
    /** SKU 编号 */
    private Long skuId;
    /** 商品编号 */
    private Long productId;
    /** 关联订单编号 */
    private Long orderId;
    /** 关联订单明细编号 */
    private Long orderItemId;
    /** 变动数量（扣减为负，回补为正） */
    private Integer delta;
    /** 变动后剩余可售数 */
    private Integer afterQty;
    /** 发生时营业日 */
    private LocalDate bizDay;
    /** 发生时 epoch 版本号 */
    private Integer epoch;
    /** 动作类型 */
    private String action;

}
