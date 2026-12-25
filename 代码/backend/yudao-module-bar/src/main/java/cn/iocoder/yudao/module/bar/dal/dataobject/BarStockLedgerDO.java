package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@TableName("bar_stock_ledger")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarStockLedgerDO extends BaseDO {
    @TableId
    private Long id;
    private Long warehouseId;
    private Long productId;
    private String productName;
    private Long beforeQty;
    private Long deltaQty;
    private Long afterQty;
    private Long docId;
    private String docNo;
    private String docType;
    private String remark;
    private Long operatorId;
    private LocalDateTime operatedAt;
}
