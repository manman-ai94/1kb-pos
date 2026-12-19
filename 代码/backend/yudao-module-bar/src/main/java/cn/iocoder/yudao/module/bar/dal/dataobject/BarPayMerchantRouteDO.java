package cn.iocoder.yudao.module.bar.dal.dataobject;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 1.0.0 Batch 1：门店支付通道动态路由（一店一特约商户号 sub_mch_id 防二清直清 + 按店随时切通道压底价）。
 * 跨租户全局路由表（已加入 yudao.tenant.ignore-tables 并标 @TenantIgnore），查询必须显式带 tenant_id，库里绝不存明文密钥。
 */
@TableName("bar_pay_merchant_route")
@TenantIgnore
@Data
@EqualsAndHashCode(callSuper = true)
public class BarPayMerchantRouteDO extends BaseDO {

    /** 路由场景：全店默认 */
    public static final int SCENE_DEFAULT = 0;
    /** 路由场景：店员收款出码 */
    public static final int SCENE_POS_QR = 1;
    /** 路由场景：客人小程序自助支付 */
    public static final int SCENE_GUEST_MP = 2;

    public static final int STATUS_DISABLED = 0;
    public static final int STATUS_ENABLED = 1;

    @TableId
    private Long id;
    /** 门店租户编号 */
    private Long tenantId;
    /** 路由场景：0 全店默认 1 店员出码 2 客人小程序 */
    private Integer routeScene;
    /** 通道编码：mock / real / agg_primary / agg_backup / mock_backup */
    private String channelCode;
    /** 服务商密钥组标识（对应环境变量前缀，不存明文密钥） */
    private String configKey;
    /** 一店一特约商户号（直清门店防二清；mock 通道可空） */
    private String subMchId;
    /** 通道侧关联 AppID（可空） */
    private String channelAppId;
    /** 状态：1 启用 0 停用 */
    private Integer status;
    /** 乐观锁版本号 */
    private Integer version;
    /** 备注 */
    private String remark;

}
