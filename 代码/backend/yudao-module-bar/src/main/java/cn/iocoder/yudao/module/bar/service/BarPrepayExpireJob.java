package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderBatchMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 0.9.6 #4 先付后出票「未结订单」超时自动取消定时任务：
 * 每 30 秒跨租户扫描已过期的 prepay_pending 批次，逐租户切上下文锁单执行原子取消（遇正在付款/已收款自动跳过）。
 */
@Component
@Slf4j
public class BarPrepayExpireJob {

    @Resource
    private BarOrderBatchMapper batchMapper;
    @Resource
    private BarOrderService orderService;

    /** 跨轮续扫游标：单次最多扫 10 页（500 条），若积压超 500 条则下轮从断点继续，扫完一轮自动归零，彻底防尾部饥饿 */
    private volatile long lastAfterId = 0L;

    @Scheduled(fixedDelay = 30_000L, initialDelay = 15_000L)
    public void sweep() {
        long afterId = this.lastAfterId;
        LocalDateTime now = LocalDateTime.now();
        // 0.9.6 P1-1 + 0.9.8 Helium 审计加固：按 id 游标分页且跨轮续扫，遇脏行告警且防游标停滞空转
        for (int page = 0; page < 10; page++) {
            final long cursor = afterId;
            List<Map<String, Object>> rows;
            try {
                rows = TenantUtils.executeIgnore(() -> batchMapper.selectExpiredPrepayBatches(now, cursor, 50));
            } catch (Exception e) {
                log.warn("[BarPrepayExpireJob] 查询到期未结批次失败: {}", e.getMessage());
                return;
            }
            if (rows == null || rows.isEmpty()) {
                this.lastAfterId = 0L;
                return;
            }
            for (Map<String, Object> r : rows) {
                Long batchId = toLong(r.get("id"));
                Long tenantId = toLong(r.get("tenant_id"));
                if (batchId != null && batchId > afterId) {
                    afterId = batchId;
                }
                if (batchId == null || tenantId == null) {
                    log.warn("[BarPrepayExpireJob] 跳过异常到期批次行: {}", r);
                    continue;
                }
                try {
                    TenantUtils.execute(tenantId, () -> orderService.cancelPrepayBatchIfExpired(batchId));
                } catch (Exception e) {
                    log.warn("[BarPrepayExpireJob] 取消超时未结批次失败 tenant={} batch={}: {}", tenantId, batchId, e.getMessage());
                }
            }
            if (rows.size() < 50) {
                this.lastAfterId = 0L;
                return;
            }
            if (afterId <= cursor) {
                log.warn("[BarPrepayExpireJob] 游标未推进，提前结束本轮 cursor={}", cursor);
                this.lastAfterId = 0L;
                return;
            }
            this.lastAfterId = afterId;
        }
    }

    private static Long toLong(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.longValue();
        try {
            return Long.valueOf(String.valueOf(v));
        } catch (NumberFormatException e) {
            return null;
        }
    }

}
