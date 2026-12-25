package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarStaffOpLogMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.concurrent.*;

/**
 * 1.1.0 Batch 2：员工敏感操作审计日志服务（AFTER_COMMIT 异步安全落库，绝不阻塞主业务）。
 */
@Slf4j
@Service
public class BarStaffOpLogService {

    private static final ExecutorService LOG_POOL = new ThreadPoolExecutor(
            1, 2, 60L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(512),
            r -> {
                Thread t = new Thread(r, "bar-staff-oplog");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.CallerRunsPolicy()
    );

    @Resource
    private BarStaffOpLogMapper barStaffOpLogMapper;
    @Resource
    private BarStaffNameService staffNameService;

    public void record(String actionType, Long targetId, String summary) {
        Long opId = SecurityFrameworkUtils.getLoginUserId();
        Long tenantId = TenantContextHolder.getTenantId();
        if (opId == null || opId <= 0 || tenantId == null || tenantId <= 0) {
            return;
        }
        String opName = StrUtil.blankToDefault(staffNameService.getNickname(opId), "员工#" + opId);
        String cleanSummary = StrUtil.nullToEmpty(summary).trim();
        if (cleanSummary.length() > 240) {
            cleanSummary = cleanSummary.substring(0, 237) + "...";
        }
        final String finalSummary = cleanSummary;
        final LocalDateTime at = LocalDateTime.now();
        Runnable task = () -> writeSafe(tenantId, opId, opName, actionType, targetId, finalSummary, at);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    LOG_POOL.execute(task);
                }
            });
        } else {
            task.run();
        }
    }

    public PageResult<BarStaffOpLogDO> pageByOperator(Long operatorId, String actionType, int pageNo, int pageSize) {
        int pNo = Math.max(1, pageNo);
        int pSize = Math.max(1, Math.min(100, pageSize));
        LambdaQueryWrapperX<BarStaffOpLogDO> q = new LambdaQueryWrapperX<BarStaffOpLogDO>()
                .eqIfPresent(BarStaffOpLogDO::getOperatorId, operatorId)
                .eqIfPresent(BarStaffOpLogDO::getActionType, StrUtil.blankToDefault(actionType, null))
                .orderByDesc(BarStaffOpLogDO::getOperatedAt)
                .orderByDesc(BarStaffOpLogDO::getId);
        Page<BarStaffOpLogDO> p = barStaffOpLogMapper.selectPage(new Page<>(pNo, pSize), q);
        return new PageResult<>(p.getRecords(), p.getTotal());
    }

    /** 1.1.0 Batch 2 Helium P1-4：按授权操作人集合分页查询，空集合返回空页防止非店主越权看全店 */
    public PageResult<BarStaffOpLogDO> pageByOperators(java.util.Collection<Long> operatorIds, String actionType, int pageNo, int pageSize) {
        if (operatorIds == null || operatorIds.isEmpty()) {
            return new PageResult<>(java.util.List.of(), 0L);
        }
        int pNo = Math.max(1, pageNo);
        int pSize = Math.max(1, Math.min(100, pageSize));
        LambdaQueryWrapperX<BarStaffOpLogDO> q = new LambdaQueryWrapperX<BarStaffOpLogDO>()
                .in(BarStaffOpLogDO::getOperatorId, operatorIds)
                .eqIfPresent(BarStaffOpLogDO::getActionType, StrUtil.blankToDefault(actionType, null))
                .orderByDesc(BarStaffOpLogDO::getOperatedAt)
                .orderByDesc(BarStaffOpLogDO::getId);
        Page<BarStaffOpLogDO> p = barStaffOpLogMapper.selectPage(new Page<>(pNo, pSize), q);
        return new PageResult<>(p.getRecords(), p.getTotal());
    }

    private void writeSafe(Long tenantId, Long opId, String opName, String actionType, Long targetId, String summary, LocalDateTime at) {
        try {
            TenantUtils.execute(tenantId, () -> {
                BarStaffOpLogDO row = new BarStaffOpLogDO();
                row.setOperatorId(opId);
                row.setOperatorName(opName.length() > 32 ? opName.substring(0, 32) : opName);
                row.setActionType(actionType);
                row.setTargetId(targetId);
                row.setSummary(summary);
                row.setOperatedAt(at);
                barStaffOpLogMapper.insert(row);
            });
        } catch (Exception e) {
            log.warn("[BarStaffOpLog] 写操作日志失败 tenantId={} opId={} err={}", tenantId, opId, e.getMessage());
        }
    }
}
