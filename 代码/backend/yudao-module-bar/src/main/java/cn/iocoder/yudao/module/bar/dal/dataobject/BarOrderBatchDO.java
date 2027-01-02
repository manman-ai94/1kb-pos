package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 订单的一轮下单：客人每点一次（加一次单）是一轮。吧台按轮出品。
 */
@TableName("bar_order_batch")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarOrderBatchDO extends BaseDO {

    @TableId
    private Long id;
    private Long orderId;
    /** 这张单的第几轮 */
    private Integer batchNo;
    /** 备注 */
    private String remark;
    /** 这一轮一共几份 */
    private Integer itemCount;
    /** 这一轮的金额，单位：分 */
    private Integer amount;
    /** 出品了没有 */
    private Boolean made;
    private Long madeBy;
    private LocalDateTime madeAt;
    /** 是不是反结账时的补单：补记账，酒早就上过了，下单时直接记成已出品 */
    private Boolean backfill;
    /** 6.2 客人扫码自己点的这一轮 */
    private Boolean selfOrder;
    /** 0.8.0 #9 并台来源桌号（仅从别的桌并过来的轮次有值，前端在单号左侧显示「并」字） */
    private String mergedFromTable;
    /** 谁下的单 */
    private Long orderedBy;
    private LocalDateTime orderedAt;
    /** 下单时属于哪一班（出品的"本班"按这个数） */
    private Long shiftId;
    /** 下单时属于哪个营业日 */
    private LocalDate bizDate;
    /** 操作编号：前端每次点下单带一个，同一个编号只下一次（防连点、防重试） */
    private String requestId;
    /** 0.9.6 #4 先付后出票未结批次：true=待支付未出吧台票，付清后自动释放出票 */
    private Boolean prepayPending;
    /** 0.9.6 #4 未结批次是否已手动或超时取消 */
    private Boolean prepayCanceled;
    /** 0.9.6 #4 未结批次超时自动取消截止时间（null=不自动取消） */
    private LocalDateTime prepayExpireAt;
    /** 1.0.1 PM-Bug#4：是否已被外场显式「呼叫吧台收现金」覆盖（false=未呼现金的先付未结批次，不计入待收现金） */
    private Boolean cashCalled;
    /** 1.4.0 #4（Helium P0-1 硬锁）：后结/整单结清标记（与 item.paid_mark 按品分账标记彻底隔离；复台保留已结态） */
    private Boolean settledMark;
    /** v1.7.0 #1.3（Carbon P2-1）：先付未结批次取消幂等请求号 */
    private String cancelRequestId;

}
