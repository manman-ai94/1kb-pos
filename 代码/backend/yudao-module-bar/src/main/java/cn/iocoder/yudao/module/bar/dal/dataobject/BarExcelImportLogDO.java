package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 1.2.0 Apache Fesod Excel 迁店导表幂等落库日志（按 tenant_id + request_id 唯一防重）。
 */
@TableName("bar_excel_import_log")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarExcelImportLogDO extends BaseDO {

    @TableId
    private Long id;
    /** menu / member / wine */
    private String bizType;
    private String requestId;
    private String requestHash;
    private Integer importedCount;
    private Integer skippedCount;
    private String summaryJson;
    private Long operatorId;
}
