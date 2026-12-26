package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

@TableName("bar_stock_doc")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarStockDocDO extends BaseDO {

    // 11 种严格英文前缀（同店唯一，绝不混号）
    public static final String TYPE_CG = "CG"; // 采购入库
    public static final String TYPE_TL = "TL"; // 退领入库
    public static final String TYPE_BY = "BY"; // 报溢入库
    public static final String TYPE_HS = "HS"; // 回收入库
    public static final String TYPE_CJ = "CJ"; // 存酒自动入库
    public static final String TYPE_TH = "TH"; // 退货出库
    public static final String TYPE_BS = "BS"; // 报损出库
    public static final String TYPE_LY = "LY"; // 领用出库
    public static final String TYPE_XS = "XS"; // 酒水销售出库
    public static final String TYPE_QJ = "QJ"; // 取酒自动出库
    public static final String TYPE_PD = "PD"; // 盘点单

    public static final int DIR_IN = 1;
    public static final int DIR_OUT = -1;
    public static final int DIR_CHECK = 0;

    public static final int STATUS_PENDING = 0;
    public static final int STATUS_APPROVED = 1;
    public static final int STATUS_CANCELED = 2;

    @TableId
    private Long id;
    private String docNo;
    private String docType;
    private Integer direction;
    private Long warehouseId;
    private Long supplierId;
    private String supplierName;
    /** 仅日结自动单 XS/CJ/日结HS 填，配 uk_bsd_shift_type 幂等防重 */
    private Long shiftId;
    private LocalDate bizDate;
    /** 1.1.2 #13b：单据业务时间（默认建单时刻） */
    private LocalDateTime docTime;
    private Integer status;
    private Long totalAmountFen;
    private String remark;
    private String requestId;
    private Long createdBy;
    private Long auditedBy;
    private LocalDateTime auditedAt;
    private Long canceledBy;
    private LocalDateTime canceledAt;
}
