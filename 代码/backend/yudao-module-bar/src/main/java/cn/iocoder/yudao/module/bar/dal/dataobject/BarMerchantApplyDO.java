package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@TableName("bar_merchant_apply")
@Data
@EqualsAndHashCode(callSuper = true)
public class BarMerchantApplyDO extends BaseDO {

    public static final int PRECHECK_NONE = 0;
    public static final int PRECHECK_PASS = 1;
    public static final int PRECHECK_FIX = 2;

    public static final int STATUS_DRAFT = 0;
    public static final int STATUS_SUBMITTED = 1;
    /** 8A 必留位：待法人微信扫码确认意愿 */
    public static final int STATUS_NEED_LEGAL_SIGN = 2;
    /** 审核通过并自动回写激活 Batch 1 门店路由 */
    public static final int STATUS_APPROVED = 3;
    public static final int STATUS_REJECTED = 4;

    @TableId
    private Long id;
    private Long tenantId;
    private String applyNo;
    private String channelCode;
    private String configKey;
    private Long licenseFileId;
    private Long idFrontFileId;
    private Long idBackFileId;
    private Long bankCardFileId;
    private Long storeFrontFileId;
    private String merchantName;
    private String creditCodeEnc;
    private String creditCodeMask;
    private String legalNameEnc;
    private String legalNameMask;
    private String legalIdNoEnc;
    private String legalIdMask;
    private String bankNoEnc;
    private String bankNoMask;
    private String bankName;
    private Integer precheckStatus;
    private String precheckJson;
    private String channelApplyNo;
    private Integer status;
    private String signUrl;
    private String rejectReason;
    private String subMchId;
    private String channelAppId;
    private Integer version;
}
