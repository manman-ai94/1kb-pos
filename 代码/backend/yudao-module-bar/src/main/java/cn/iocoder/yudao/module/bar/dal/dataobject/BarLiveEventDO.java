package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 顶部实时任务的一条（6.2）：客人扫码过来的事，店员在桌台页顶上看到、认领。见 BarLiveService */
@TableName("bar_live_event")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarLiveEventDO extends BaseDO {

    public static final String KIND_CALL = "call";
    public static final String KIND_WINE = "wine";
    public static final String KIND_QR_KNOWN = "qr_known";
    public static final String KIND_QR_EMPTY = "qr_empty";
    public static final String KIND_GIFT = "gift";

    public static final int STATUS_OPEN = 0;
    public static final int STATUS_DONE = 1;

    @TableId
    private Long id;
    private String kind;
    private String tableNo;
    private Long orderId;
    private Long refId;
    private String title;
    private String sub;
    private Integer status;
    private Long handledBy;
    private LocalDateTime handledAt;
    /** 0.9.3 待收现金（kind cash）：指定收多少（分，组合付扫码到账后剩的现金）。空 = 收这张单还差的全部 */
    private Integer cashAmount;
    /** 0.9.3 待收现金：按品分账勾的明细编号（从小到大、逗号分隔）。空 = 整单 */
    private String cashItems;

}
