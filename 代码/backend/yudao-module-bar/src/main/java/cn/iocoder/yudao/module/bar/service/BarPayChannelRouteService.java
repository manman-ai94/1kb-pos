package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.module.bar.dal.dataobject.BarPayMerchantRouteDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarPayMerchantRouteMapper;
import cn.iocoder.yudao.module.bar.service.paychannel.BarPayChannel;
import cn.iocoder.yudao.module.bar.service.paychannel.BarPayChannelMock;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.0.0 Batch 1（1A）：一店一特约商户号（sub_mch_id）+ 按门店/场景动态路由多通道服务。
 *
 * 铁律：
 * 1. 真实通道（isRealChannel=true）强制要求绑定门店专属 sub_mch_id（资金直清门店银行卡，严防二清）；
 * 2. 同一通道下同一 sub_mch_id 严禁跨店共用（防止资金串户）；
 * 3. 路由解析顺序：门店指定场景（1 店员 / 2 客人小程序）启用路由 → 门店默认场景（0）启用路由 → 全局默认 BARPOS_PAY_CHANNEL 兜底；
 * 4. 平台切换门店路由仅影响此后新下单的交易，历史流水仍严格按 bar_pay_channel_txn 上快照的原通道/原特约号执行退款与查单。
 */
@Service
public class BarPayChannelRouteService {

    @Value("${BARPOS_PAY_CHANNEL:mock}")
    private String globalChannel;

    @Value("${BARPOS_SAAS_PAY_CHANNEL:}")
    private String saasChannel;

    @Value("${BARPOS_SAAS_SUB_MCH_ID:}")
    private String saasSubMchId;

    @Value("${BARPOS_SAAS_APP_ID:}")
    private String saasAppId;

    @Autowired
    private List<BarPayChannel> channels;

    @Resource
    private BarPayMerchantRouteMapper routeMapper;
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    private static final DefaultRedisScript<Long> UNLOCK_LUA = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);
    private final Set<String> localSubMchLocks = ConcurrentHashMap.newKeySet();

    public BarPayChannel findChannel(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        String norm = code.trim().toLowerCase();
        return channels.stream().filter(c -> c.code().equals(norm)).findFirst().orElse(null);
    }

    public String globalChannelCode() {
        return globalChannel == null || globalChannel.isBlank() ? BarPayChannelMock.CODE : globalChannel.trim().toLowerCase();
    }

    /** 解析门店在指定场景下当前应使用的通道路由快照 */
    public BarPayChannel.RouteContext resolveForShop(Long tenantId, int scene) {
        if (tenantId != null) {
            if (scene != BarPayMerchantRouteDO.SCENE_DEFAULT) {
                BarPayMerchantRouteDO specific = routeMapper.selectByTenantAndScene(tenantId, scene);
                if (specific != null && Integer.valueOf(BarPayMerchantRouteDO.STATUS_ENABLED).equals(specific.getStatus())) {
                    return toContext(specific);
                }
            }
            BarPayMerchantRouteDO def = routeMapper.selectByTenantAndScene(tenantId, BarPayMerchantRouteDO.SCENE_DEFAULT);
            if (def != null && Integer.valueOf(BarPayMerchantRouteDO.STATUS_ENABLED).equals(def.getStatus())) {
                return toContext(def);
            }
        }
        return BarPayChannel.RouteContext.of(globalChannelCode());
    }

    /** 1.0.0 Batch 2（5A）：解析平台自有 SaaS 订阅收款通道（固定 configKey="platform"，严禁混用任何门店特约商户号） */
    public BarPayChannel.RouteContext resolveForPlatformSaas() {
        String code = (saasChannel != null && !saasChannel.isBlank())
                ? saasChannel.trim().toLowerCase() : globalChannelCode();
        String subMch = (saasSubMchId == null || saasSubMchId.isBlank()) ? null : saasSubMchId.trim();
        String appId = (saasAppId == null || saasAppId.isBlank()) ? null : saasAppId.trim();
        return new BarPayChannel.RouteContext(code, "platform", subMch, appId);
    }

    /** 门店是否配置了显式启用路由（用于客人端判断是否走真通道异步链路） */
    public boolean hasExplicitEnabledRoute(Long tenantId, int scene) {
        if (tenantId == null) {
            return false;
        }
        if (scene != BarPayMerchantRouteDO.SCENE_DEFAULT) {
            BarPayMerchantRouteDO specific = routeMapper.selectByTenantAndScene(tenantId, scene);
            if (specific != null && Integer.valueOf(BarPayMerchantRouteDO.STATUS_ENABLED).equals(specific.getStatus())) {
                return true;
            }
        }
        BarPayMerchantRouteDO def = routeMapper.selectByTenantAndScene(tenantId, BarPayMerchantRouteDO.SCENE_DEFAULT);
        return def != null && Integer.valueOf(BarPayMerchantRouteDO.STATUS_ENABLED).equals(def.getStatus());
    }

    /** 1.0.0 Batch 3（Helium P2-4）：批量查询一组门店中已启用显式支付路由的 tenantId 集合，消除 N+1 查询 */
    public java.util.Set<Long> enabledRouteTenantIds(java.util.Collection<Long> tenantIds) {
        if (tenantIds == null || tenantIds.isEmpty()) {
            return java.util.Set.of();
        }
        return routeMapper.selectList(new cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX<BarPayMerchantRouteDO>()
                .in(BarPayMerchantRouteDO::getTenantId, tenantIds)
                .eq(BarPayMerchantRouteDO::getStatus, BarPayMerchantRouteDO.STATUS_ENABLED))
                .stream().map(BarPayMerchantRouteDO::getTenantId).collect(java.util.stream.Collectors.toSet());
    }

    /** 门店在指定场景下当前路由的通道是否已配置就绪（可下单） */
    public boolean isChannelReadyForShop(Long tenantId, int scene) {
        BarPayChannel.RouteContext ctx = resolveForShop(tenantId, scene);
        BarPayChannel ch = findChannel(ctx.channelCode());
        if (ch == null) {
            return false;
        }
        if (ch.isRealChannel() && (ctx.subMchId() == null || ctx.subMchId().isBlank())) {
            return false;
        }
        return ch.notReadyReason(ctx) == null;
    }

    /** 平台配置或热切换门店的支付通道路由（幂等 upsert，防跨店共用 sub_mch_id） */
    @Transactional(rollbackFor = Exception.class)
    public BarPayMerchantRouteDO saveRoute(SaveReq req) {
        int scene = req.getRouteScene() == null ? BarPayMerchantRouteDO.SCENE_DEFAULT : req.getRouteScene();
        if (scene < BarPayMerchantRouteDO.SCENE_DEFAULT || scene > BarPayMerchantRouteDO.SCENE_GUEST_MP) {
            throw exception(PAY_ROUTE_SCENE_INVALID);
        }
        String code = req.getChannelCode() == null ? "" : req.getChannelCode().trim().toLowerCase();
        BarPayChannel ch = findChannel(code);
        if (ch == null) {
            throw exception(PAY_ROUTE_CHANNEL_INVALID, code);
        }
        String cfgKey = req.getConfigKey() == null || req.getConfigKey().isBlank() ? "default" : req.getConfigKey().trim();
        String subMchId = req.getSubMchId() == null || req.getSubMchId().isBlank() ? null : req.getSubMchId().trim();
        String appId = req.getChannelAppId() == null || req.getChannelAppId().isBlank() ? null : req.getChannelAppId().trim();
        int status = req.getStatus() == null ? BarPayMerchantRouteDO.STATUS_ENABLED : req.getStatus();
        if (status == BarPayMerchantRouteDO.STATUS_ENABLED && ch.isRealChannel() && subMchId == null) {
            throw exception(PAY_ROUTE_SUB_MCH_REQUIRED);
        }
        // Opus P2-3：按 (channel_code, sub_mch_id) 加串行互斥锁 + 库级 uk_channel_scene_sub_mch 兜底，杜绝 READ COMMITTED 跨店并发抢占同一特约号
        String lockKey = subMchId == null ? null : (code + ":" + subMchId);
        String lockToken = lockKey == null ? null : acquireSubMchLock(lockKey);
        if (lockKey != null && lockToken == null) {
            throw exception(PAY_ROUTE_SUB_MCH_TAKEN);
        }
        try {
            if (subMchId != null) {
                long conflict = routeMapper.countOtherTenantSubMchForUpdate(code, subMchId, req.getTenantId());
                if (conflict > 0) {
                    throw exception(PAY_ROUTE_SUB_MCH_TAKEN);
                }
            }
            BarPayMerchantRouteDO existing = routeMapper.selectByTenantAndScene(req.getTenantId(), scene);
            if (existing == null) {
                BarPayMerchantRouteDO row = new BarPayMerchantRouteDO();
                row.setTenantId(req.getTenantId());
                row.setRouteScene(scene);
                row.setChannelCode(code);
                row.setConfigKey(cfgKey);
                row.setSubMchId(subMchId);
                row.setChannelAppId(appId);
                row.setStatus(status);
                row.setVersion(1);
                row.setRemark(cut(req.getRemark(), 200));
                try {
                    routeMapper.insert(row);
                } catch (DuplicateKeyException dup) {
                    throw exception(PAY_ROUTE_SUB_MCH_TAKEN);
                }
                return row;
            }
            int curVer = existing.getVersion() == null ? 0 : existing.getVersion();
            int nextVer = curVer + 1;
            int rows;
            try {
                rows = routeMapper.update(null, new LambdaUpdateWrapper<BarPayMerchantRouteDO>()
                        .eq(BarPayMerchantRouteDO::getId, existing.getId())
                        .eq(BarPayMerchantRouteDO::getVersion, curVer)
                        .set(BarPayMerchantRouteDO::getChannelCode, code)
                        .set(BarPayMerchantRouteDO::getConfigKey, cfgKey)
                        .set(BarPayMerchantRouteDO::getSubMchId, subMchId)
                        .set(BarPayMerchantRouteDO::getChannelAppId, appId)
                        .set(BarPayMerchantRouteDO::getStatus, status)
                        .set(BarPayMerchantRouteDO::getVersion, nextVer)
                        .set(BarPayMerchantRouteDO::getRemark, cut(req.getRemark(), 200)));
            } catch (DuplicateKeyException dup) {
                throw exception(PAY_ROUTE_SUB_MCH_TAKEN);
            }
            if (rows != 1) {
                throw exception(PAY_CHANNEL_REFUND_RETRY);
            }
            return routeMapper.selectById(existing.getId());
        } finally {
            if (lockKey != null && lockToken != null) {
                releaseSubMchLock(lockKey, lockToken);
            }
        }
    }

    private String acquireSubMchLock(String lockKey) {
        String token = UUID.randomUUID().toString();
        if (stringRedisTemplate != null) {
            try {
                Boolean ok = stringRedisTemplate.opsForValue().setIfAbsent("bar:route:submch:" + lockKey, token, Duration.ofSeconds(15));
                return Boolean.TRUE.equals(ok) ? token : null;
            } catch (Exception ignored) {
            }
        }
        return localSubMchLocks.add(lockKey) ? token : null;
    }

    private void releaseSubMchLock(String lockKey, String token) {
        localSubMchLocks.remove(lockKey);
        if (stringRedisTemplate != null) {
            try {
                stringRedisTemplate.execute(UNLOCK_LUA, List.of("bar:route:submch:" + lockKey), token);
            } catch (Exception ignored) {
            }
        }
    }

    public List<BarPayMerchantRouteDO> listByTenant(Long tenantId) {
        return tenantId == null ? List.of() : routeMapper.selectListByTenant(tenantId);
    }

    /** 校验指定通道是否非 mock 真实资金通道 */
    public boolean isRealChannelCode(String code) {
        BarPayChannel ch = findChannel(code);
        return ch != null && ch.isRealChannel();
    }

    private static BarPayChannel.RouteContext toContext(BarPayMerchantRouteDO r) {
        return new BarPayChannel.RouteContext(
                r.getChannelCode(),
                r.getConfigKey() == null || r.getConfigKey().isBlank() ? "default" : r.getConfigKey().trim(),
                r.getSubMchId(),
                r.getChannelAppId());
    }

    private static String cut(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    @Data
    public static class SaveReq {
        private Long tenantId;
        private Integer routeScene;
        private String channelCode;
        private String configKey;
        private String subMchId;
        private String channelAppId;
        private Integer status;
        private String remark;
    }

}
