package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 0.9.2 #3/#4 会员充值赠送的系统商品券：
 * - 充值命中附赠商品券的方案时自动按张签发，生成唯一核销码（1K...）并绑定会员手机号；
 * - 在桌台「验券」中扫码/输码/查手机号核销后，自动以 ¥0 赠饮挂入本桌消费并记录 usedItemId；
 * - 若有券已核销（status=1），禁止撤销该笔充值；若桌台将该商品退品，则自动释放恢复为可用（status=0），允许再次撤销充值（撤销时将未用券全部作废 status=2）。
 */
@TableName("bar_member_coupon")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarMemberCouponDO extends BaseDO {

    public static final int STATUS_UNUSED = 0;
    public static final int STATUS_USED = 1;
    public static final int STATUS_VOIDED = 2;
    /** 1.0.0 Batch 2（Helium R2 P1）：扫码储值原路退款在途临时冻结，禁核销；退款成功转 STATUS_VOIDED，通道拒退恢复 STATUS_UNUSED */
    public static final int STATUS_UNDO_FROZEN = 3;

    @TableId
    private Long id;
    private Long cardId;
    private Long topupTxnId;
    private String phone;
    private String code;
    private Long productId;
    private String productName;
    private Integer quantity;
    private Integer status;
    private LocalDate expireDate;
    private Long usedOrderId;
    private Long usedItemId;
    private LocalDateTime usedAt;
    private Long usedBy;
}
