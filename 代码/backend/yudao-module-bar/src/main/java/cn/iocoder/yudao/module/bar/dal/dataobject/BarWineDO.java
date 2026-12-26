package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 存酒：一瓶一条。没开封的存几瓶就是几条。
 * 客人的手机号只回给店主；店员只拿尾号（见 BarWineService）。
 */
@TableName("bar_wine")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarWineDO extends BaseDO {

    /** 存着 */
    public static final int STATUS_STORED = 0;
    /** 已取完 */
    public static final int STATUS_TAKEN = 1;
    /** 已作废 */
    public static final int STATUS_VOID = 2;
    /** 1.0.2 #5 待入库审核（开启存酒审核后由非管理员提交，审核通过转 STATUS_STORED，不可提前取酒） */
    public static final int STATUS_PENDING_AUDIT = 3;
    /** 1.0.2 #5 入库审核驳回（留底，不算在柜、不占订单存酒名额） */
    public static final int STATUS_REJECTED = 4;

    @TableId
    private Long id;
    private String customerName;
    private String customerPhone;
    /** 酒单上的哪款。不在酒单上的酒这里是空 */
    private Long productId;
    private String productName;
    /**
     * 从单上存的：单上那一行的规格（比如"整瓶""单杯"），界面上跟在酒名后面写（见 BarWineService.nameOf）。
     * 在单上存按"酒款 + 规格"数份数。没有规格的、从存酒页直接存的、加这一栏（055）之前存的是空
     */
    private String specText;
    private String picUrl;
    /**
     * 还剩多少，百分数：100 没开封；10、20……90 是大概剩几成；0 是取完了。
     * 整改 E 之前的老数据里有 75、67、33、25（大概剩几分之几），还存着的那几瓶补老数据时换成最近的几成，记录里的老数照留
     */
    private Integer remain;
    /** 放在哪个酒柜格子 */
    private String locker;
    /** 0.7.3 #9 酒卡号（存酒自动生成，如 JK884201） */
    private String cardNo;
    /** 0.7.3 #9 取酒号（存酒自动生成 6 位核验码） */
    private String takeCode;
    /** 状态：0 存着 1 已取完 2 已作废 3 待入库审核 4 审核驳回 */
    private Integer status;
    /** 1.0.2 #5 入库审核人 / 审核时间 / 审核备注 */
    private Long reviewerId;
    private LocalDateTime reviewedAt;
    private String auditNote;
    private Long storedBy;
    private LocalDateTime storedAt;
    /** 到期日（这一天还能取，过了这一天算过期） */
    private LocalDate expireAt;
    /** 从哪张单上存的（结账页、已结清的桌上点的"存酒"）。从存酒页直接存的是空 */
    private Long orderId;
    /** 6.2 开台顺手取酒：拿到了哪张单的桌上喝。那张单离了桌就不算了 */
    private Long inUseOrderId;
    /** 那张单当时的桌号，详情里写"A3 · 11-29"。不是从单上存的是空 */
    private String tableNo;
    /** 最近一张照片的地址（BarPhotoService.urlOf，相对地址）。没拍过是空 */
    private String photoUrl;
    /** 取酒时手机号连着报错几次。报对了、店主改了手机号就清零；到 5 次店员取不了，要店主来 */
    private Integer phoneMiss;
    /** 0.7.4 酒卡号+取酒号连着报错几次；到 5 次锁定防穷举 */
    private Integer cardMiss;
    /** 存酒时前端带的操作编号（防重复）。同一次存几瓶，几瓶是同一个编号 */
    private String requestId;
    /** 同一次存的第几瓶，从 1 起（跟操作编号一起防重复：库里 tenant_id + request_id + bottle_no 唯一） */
    private Integer bottleNo;
    /**
     * 存酒那一次请求的签名（除了操作编号以外填的每一样，SHA-256 十六进制），同一次存的几瓶一样。
     * 同一个操作编号又来了只跟它比（见 BarWineService.store）。加这一栏（054）之前存的是空
     */
    private String requestSig;
    /** 1.1.0 L3 P1-1：存入时门店是否开启存酒自动入库快照（日结 CJ、整支取酒 QJ、撤取 UQJ 均以此为准保持严格对称） */
    private Boolean autoStockIn;

}
