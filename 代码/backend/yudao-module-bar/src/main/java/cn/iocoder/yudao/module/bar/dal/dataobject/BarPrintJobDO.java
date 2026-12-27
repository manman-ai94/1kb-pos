package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 1.3.0 Slice 6A：云打印任务记录（唯一键 (tenant_id, request_id) 幂等防重打）。
 */
@TableName("bar_print_job")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarPrintJobDO extends BaseDO {

    /** 待打印 */
    public static final int STATUS_PENDING = 0;
    /** 成功（含沙盒模拟成功） */
    public static final int STATUS_SUCCESS = 1;
    /** 失败（可重试） */
    public static final int STATUS_FAILED = 2;

    public static final String BIZ_OUTPUT_PLACE = "output_place";
    public static final String BIZ_OUTPUT_VOID = "output_void";
    public static final String BIZ_RUNNER_PLACE = "runner_place";
    public static final String BIZ_RUNNER_VOID = "runner_void";
    public static final String BIZ_CASHIER_SETTLE = "cashier_settle";
    public static final String BIZ_CASHIER_GIFT = "cashier_gift";
    public static final String BIZ_CASHIER_VERIFY = "cashier_verify";
    public static final String BIZ_CASHIER_SHIFT = "cashier_shift";
    public static final String BIZ_WINE_STORE = "wine_store";
    public static final String BIZ_WINE_TAKE = "wine_take";
    public static final String BIZ_TEST = "test";

    @TableId
    private Long id;
    /** 目标打印机 ID */
    private Long printerId;
    /** 打印机名称快照 */
    private String printerName;
    /** 云厂商快照 */
    private String vendor;
    /** 业务单据类型 */
    private String bizType;
    /** 关联业务主键 */
    private Long bizId;
    /** 幂等防重请求号（同租户唯一） */
    private String requestId;
    /** 打印内容快照 JSON（含 renderedText 小票文本与结构化字段） */
    private String payloadJson;
    /** 状态：0待打 1成功 2失败 */
    private Integer status;
    /** 重试次数 */
    private Integer retryCount;
    /** 最近一次错误信息或回执说明 */
    private String lastError;
    /** 云厂商返回的任务 ID（沙盒模式为 MOCK-...） */
    private String externalJobId;
}
