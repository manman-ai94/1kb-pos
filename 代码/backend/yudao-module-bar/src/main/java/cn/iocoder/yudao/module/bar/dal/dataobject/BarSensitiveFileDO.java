package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@TableName("bar_sensitive_file")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarSensitiveFileDO extends BaseDO {

    @TableId
    private Long id;
    private Long tenantId;
    private String bizType;
    private String mime;
    private Integer sizeBytes;
    private String sha256;
    private byte[] cipherContent;
    private String ivB64;
    private Long uploadedBy;
    private LocalDateTime retainUntil;
    private Integer purged;
}
