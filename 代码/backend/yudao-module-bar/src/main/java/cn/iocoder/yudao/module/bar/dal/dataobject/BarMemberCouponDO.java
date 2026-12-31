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

    public static final int ISSUE_TOPUP = 1;
    public static final int ISSUE_MANUAL = 2;

    @TableId
    private Long id;
    private Long cardId;
    private Long topupTxnId;
    /** 1.5.3 #5 被哪笔充值撤销冻结/作废（支持原笔或同卡同款替代券三阶段追溯） */
    private Long voidedByUndoTxnId;
    /** 1.0.10 发券来源：1充值赠送 2手工发券 */
    private Integer issueSource;
    /** 1.0.10 手工发券操作人ID */
    private Long operatorId;
    /** 1.0.10 手工发券备注 */
    private String issueReason;
    /** 1.0.10 手工发券幂等键（rid:idx） */
    private String issueRequestId;
    /** 1.0.6 #6 来源礼券模板 ID */
    private Long templateId;
    /** 1.0.6 #6 1=商品券 2=代金券 */
    private Integer couponType;
    /** 1.0.6 #6 代金券面值（分，核销纯优惠 0 实收） */
    private Integer faceValue;
    private Integer thresholdMode;
    private Integer thresholdAmount;
    private Integer maxPerTable;
    private String phone;
    private String code;
    private Long productId;
    private String productName;
    /** 1.0.10 发券时冻结的多品打包快照 JSON */
    private String itemsJson;
    /** 1.1.3 #12 发券时冻结的商品券单品自选组快照 JSON */
    private String groupsJson;
    private Integer quantity;
    private Integer status;
    private LocalDate expireDate;
    /** 1.5.3 #6 发券归属营业日（对齐门店推进后营业日） */
    private LocalDate bizDate;
    private LocalDateTime validFrom;
    private Long usedOrderId;
    private Long usedItemId;
    /** 1.0.10 多品券核销生成的明细 ID JSON 数组 */
    private String usedItemIdsJson;
    /** 1.5.3 #4 门店代金券核销时覆盖的未结批次 ID 列表 JSON */
    private String usedBatchIdsJson;
    /** 1.0.6 #6 代金券实际抵扣金额（分，纯优惠 0 实收） */
    private Integer usedDiscountAmount;
    private LocalDateTime usedAt;
    /** 1.5.3 #6 核销归属营业日（对齐门店推进后营业日） */
    private LocalDate usedBizDate;
    private Long usedBy;
}
