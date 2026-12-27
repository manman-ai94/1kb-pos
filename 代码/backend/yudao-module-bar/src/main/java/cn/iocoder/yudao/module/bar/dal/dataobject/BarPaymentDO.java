package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 收款：每收一次钱记一笔。一张单可以分几次收。
 *
 * 团购券（整改 C）一行就是一张券，只走结账页的"团购券"（/bar/pay/groupon；2026-12-01 之前叫"团购核销"），groupon、coupon 开头那几栏只有团购券才填。
 * 三种记法：套餐（付单上哪一行套餐，金额是那一行下单时的团购价）、代金券（金额是售价，抵多少跟着单子重算，见 BarVoucherFit）、
 * 手填（没建项目的券，平台、金额店员填）。同一次记的几张，groupon_batch_id 都写第一张的编号。
 * "还有效" = couponActive 是 1；整张退了以后改成空（同一个码以后能再记）。
 */
@TableName("bar_payment")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarPaymentDO extends BaseDO {

    public static final int METHOD_WECHAT = 1;
    public static final int METHOD_ALIPAY = 2;
    public static final int METHOD_CASH = 3;
    public static final int METHOD_GROUPON = 4;
    /** 会员卡（0.6.0）：从储值卡里扣的。只走 BarPayService.payMember，退款原路退回卡里 */
    public static final int METHOD_MEMBER = 5;
    /** 1.3.0 Slice 3：门店自定义线下支付方式（如 POS 刷卡、公户转账、免单券等，具体归属见 payMethodId） */
    public static final int METHOD_CUSTOM = 90;

    /** 等待支付：出了收款码，客人还没付 */
    public static final int STATUS_PENDING = 0;
    /** 已收 */
    public static final int STATUS_RECEIVED = 1;
    /** 已取消：出了码客人没付，取消了 */
    public static final int STATUS_CANCELED = 2;

    /** 团购券的记法：套餐券，付单上的一行套餐 */
    public static final int GROUPON_SET = 1;
    /** 团购券的记法：代金券 */
    public static final int GROUPON_VOUCHER = 2;
    /** 团购券的记法：手填（没建项目的券；补老数据时以前记的团购券也都算这种） */
    public static final int GROUPON_MANUAL = 3;

    /** couponActive 的"还有效"。退了的是空 */
    public static final int COUPON_ACTIVE = 1;

    @TableId
    private Long id;
    private Long orderId;
    /** 收款方式：1 微信 2 支付宝 3 现金 4 团购券 */
    private Integer method;
    /** 团购券怎么记的：1 套餐 2 代金券 3 手填。不是团购券的是空 */
    private Integer grouponType;
    /** 团购券的平台：1 美团 2 抖音。以前记的团购券是空（平台未记） */
    private Integer grouponPlatform;
    /** 哪个团购项目。手填的是空 */
    private Long grouponId;
    /** 套餐券：付的是单上哪一行套餐（订单明细的编号） */
    private Long grouponItemId;
    /** 记的时候团购项目的名字 */
    private String grouponName;
    /** 同一次记的几张连在一起：都写第一张的编号（防重复、界面上合成一行用） */
    private Long grouponBatchId;
    /** 代金券：这张的券面（记的时候抄下来），单位：分 */
    private Integer couponFace;
    /** 代金券：这张现在抵掉多少，单位：分。在售价和券面之间；没结清时跟着单子重算，结清后不动；退了的留着最后那个数 */
    private Integer couponOffset;
    /** 券码，选填，去掉所有空白以后存（见 BarGrouponMath.cleanCode），原样比 */
    private String couponCode;
    /**
     * 1 = 这张券还有效（没退）；退了改成空。数据库里有唯一索引 (店、券码、它)：同一个码同时只能有一张有效的。
     * 注意改成空要用 LambdaUpdateWrapper 的 set(…, null)：updateById 不写空值
     */
    private Integer couponActive;
    /** 金额，单位：分 */
    private Integer amount;
    /** 这笔收款已经退回去多少，单位：分 */
    private Integer refundedAmount;
    /** 状态：0 等待支付 1 已收 2 已取消 */
    private Integer status;
    private String remark;
    /** 方式是会员卡时：扣的是哪张卡 */
    private Long memberCardId;
    /** 扫码的：这一笔到账、正好收齐时顺手清台（"结清并清台"，只管这一笔） */
    private Boolean clearTable;
    /** 谁收的钱 */
    private Long receivedBy;
    /** 到账时间 */
    private LocalDateTime paidAt;
    /** 到账时属于哪一班 */
    private Long shiftId;
    /** 到账时属于哪个营业日。等待支付、已取消的是空 */
    private LocalDate bizDate;
    /** 操作编号：前端每次操作带一个，同一个编号只收一次（防连点、防重试） */
    private String requestId;
    /** 6.2 按品分账：这一笔付的是哪几行明细（编号，逗号隔开）。到账以后把这几行标成已付 */
    private String markItems;
    /** 1.3.0 Slice 3：收款时冻结的支付方式 ID（历史老单为 null） */
    private Long payMethodId;
    /** 1.3.0 Slice 3：收款时冻结的支付方式名称（历史老单为 null） */
    private String payMethodName;
    /** 1.3.0 Slice 3：收款时冻结的是否计入营业实收（历史老单默认 true；会员卡固定走独立消费桶） */
    private Boolean countInRev;
    /** 1.3.0 Slice 3：收款时冻结的业绩占比 0~100（历史老单默认 100） */
    private Integer perfRatio;

    /** 是否计入落袋营业实收（排除会员卡与显式 countInRev=false 的非实收方式） */
    public boolean countsInRevenue() {
        return !Integer.valueOf(METHOD_MEMBER).equals(method) && !Boolean.FALSE.equals(countInRev);
    }

}
