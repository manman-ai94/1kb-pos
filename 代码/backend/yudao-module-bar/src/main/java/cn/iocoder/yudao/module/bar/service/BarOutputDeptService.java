package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOutputDeptDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarProductDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOutputDeptMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarProductMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 1.3.0 Slice 2：出品部门管理服务。
 * 业务红线（K8）：单商品仅归属 1 个出品部门（bar_product.output_dept_id），绑新部门自动覆盖旧归属；
 * 删除出品部门前先将关联商品 output_dept_id 置空，严禁残留悬空引用。
 * 全局锁序：bar_shop_setting -> bar_product(id ASC FOR UPDATE)，与 BarCatalogService 严格同序防 AB-BA 死锁。
 */
@Service
public class BarOutputDeptService {

    private static final int MAX_NAME_LEN = 24;
    private static final int MAX_BIND_BATCH = 2000;

    @Resource
    private BarOutputDeptMapper outputDeptMapper;
    @Resource
    private BarProductMapper productMapper;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStaffOpLogService opLogService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarPrinterService printerService;

    /** 获取本店全部出品部门及各自关联商品 ID/数量（单次批量查商品，0 N+1） */
    public List<OutputDeptVO> listAll() {
        List<BarOutputDeptDO> depts = selectAll();
        if (depts.isEmpty()) {
            return List.of();
        }
        List<BarProductDO> bound = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                .select(BarProductDO::getId, BarProductDO::getOutputDeptId)
                .isNotNull(BarProductDO::getOutputDeptId)
                .orderByAsc(BarProductDO::getSort)
                .orderByAsc(BarProductDO::getId));
        Map<Long, List<Long>> byDept = new HashMap<>();
        for (BarProductDO p : bound) {
            if (p.getOutputDeptId() != null && p.getId() != null) {
                byDept.computeIfAbsent(p.getOutputDeptId(), k -> new ArrayList<>()).add(p.getId());
            }
        }
        List<OutputDeptVO> out = new ArrayList<>(depts.size());
        for (BarOutputDeptDO d : depts) {
            OutputDeptVO vo = new OutputDeptVO();
            vo.setId(d.getId());
            vo.setName(d.getName());
            vo.setSort(d.getSort() == null ? 0 : d.getSort());
            vo.setStatus(d.getStatus() == null ? BarOutputDeptDO.STATUS_ENABLE : d.getStatus());
            List<Long> pids = byDept.getOrDefault(d.getId(), List.of());
            vo.setProductIds(pids);
            vo.setProductCount(pids.size());
            out.add(vo);
        }
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public Long create(String name, Integer sort, Integer status) {
        String cleanName = validateName(name);
        int st = validateStatus(status, BarOutputDeptDO.STATUS_ENABLE);
        shopSettingService.lockShopSettingForUpdate();
        List<BarOutputDeptDO> all = selectAll();
        checkNameUnique(all, cleanName, null);
        int resolvedSort = sort != null ? sort
                : all.stream().mapToInt(d -> d.getSort() == null ? 0 : d.getSort()).max().orElse(0) + 10;
        BarOutputDeptDO row = new BarOutputDeptDO();
        row.setName(cleanName);
        row.setSort(resolvedSort);
        row.setStatus(st);
        outputDeptMapper.insert(row);
        opLogService.record(BarStaffOpLogDO.ACT_STAFF_PERM, row.getId(), "新增出品部门「" + cleanName + "」");
        return row.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(Long id, String name, Integer sort, Integer status) {
        if (id == null) {
            throw exception(OUTPUT_DEPT_NOT_EXISTS);
        }
        String cleanName = validateName(name);
        shopSettingService.lockShopSettingForUpdate();
        List<BarOutputDeptDO> all = selectAll();
        BarOutputDeptDO cur = all.stream().filter(d -> id.equals(d.getId())).findFirst().orElse(null);
        if (cur == null) {
            throw exception(OUTPUT_DEPT_NOT_EXISTS);
        }
        checkNameUnique(all, cleanName, id);
        int st = status == null ? (cur.getStatus() == null ? BarOutputDeptDO.STATUS_ENABLE : cur.getStatus())
                : validateStatus(status, BarOutputDeptDO.STATUS_ENABLE);
        BarOutputDeptDO upd = new BarOutputDeptDO();
        upd.setId(id);
        upd.setName(cleanName);
        upd.setStatus(st);
        if (sort != null) {
            upd.setSort(sort);
        }
        outputDeptMapper.updateById(upd);
        opLogService.record(BarStaffOpLogDO.ACT_STAFF_PERM, id, "修改出品部门「" + cleanName + "」");
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        if (id == null) {
            throw exception(OUTPUT_DEPT_NOT_EXISTS);
        }
        shopSettingService.lockShopSettingForUpdate();
        BarOutputDeptDO cur = outputDeptMapper.selectById(id);
        if (cur == null) {
            throw exception(OUTPUT_DEPT_NOT_EXISTS);
        }
        // 严格按 id ASC 锁受影响商品后置空 output_dept_id，杜绝悬空外键与 AB-BA 死锁
        List<BarProductDO> bound = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                .select(BarProductDO::getId)
                .eq(BarProductDO::getOutputDeptId, id)
                .orderByAsc(BarProductDO::getId)
                .last("FOR UPDATE"));
        if (!bound.isEmpty()) {
            List<Long> pids = bound.stream().map(BarProductDO::getId).toList();
            productMapper.update(null, new LambdaUpdateWrapper<BarProductDO>()
                    .in(BarProductDO::getId, pids)
                    .eq(BarProductDO::getOutputDeptId, id)
                    .set(BarProductDO::getOutputDeptId, null));
        }
        outputDeptMapper.deleteById(id);
        // 1.3.0 Slice 6A：同步清理云打印机中残留的已删除出品部门引用，杜绝悬空 ID
        printerService.removeOutputDeptRefInTx(id);
        opLogService.record(BarStaffOpLogDO.ACT_STAFF_PERM, id, "删除出品部门「" + cur.getName() + "」（已解绑 " + bound.size() + " 款商品）");
    }

    /**
     * 批量绑定商品到指定出品部门（单商品仅归属 1 个出品部门，绑定新部门自动覆盖旧归属）。
     * replace=true（默认）：整组同步，原先属于本部门但不在 productIds 中的商品自动解绑为 NULL；
     * replace=false：增量绑定，仅将 productIds 归属到本部门，保留本部门原有其他商品。
     */
    @Transactional(rollbackFor = Exception.class)
    public int bindProducts(Long deptId, List<Long> productIds, boolean replace) {
        if (deptId == null) {
            throw exception(OUTPUT_DEPT_NOT_EXISTS);
        }
        List<Long> cleanIds = normalizeProductIds(productIds);
        shopSettingService.lockShopSettingForUpdate();
        BarOutputDeptDO dept = outputDeptMapper.selectById(deptId);
        if (dept == null) {
            throw exception(OUTPUT_DEPT_NOT_EXISTS);
        }
        // 校验全部目标商品均属于当前租户且未删除（防跨店探测或篡改）
        if (!cleanIds.isEmpty()) {
            List<BarProductDO> found = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                    .select(BarProductDO::getId)
                    .in(BarProductDO::getId, cleanIds));
            if (found.size() != cleanIds.size()) {
                throw exception(PRODUCT_NOT_EXISTS);
            }
        }
        List<BarProductDO> curBound = replace
                ? productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                .select(BarProductDO::getId)
                .eq(BarProductDO::getOutputDeptId, deptId))
                : List.of();
        TreeSet<Long> lockIds = new TreeSet<>(cleanIds);
        for (BarProductDO p : curBound) {
            if (p.getId() != null) {
                lockIds.add(p.getId());
            }
        }
        if (!lockIds.isEmpty()) {
            productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                    .select(BarProductDO::getId)
                    .in(BarProductDO::getId, lockIds)
                    .orderByAsc(BarProductDO::getId)
                    .last("FOR UPDATE"));
        }
        if (replace) {
            Set<Long> targetSet = new HashSet<>(cleanIds);
            List<Long> toUnbind = curBound.stream()
                    .map(BarProductDO::getId)
                    .filter(pid -> pid != null && !targetSet.contains(pid))
                    .toList();
            if (!toUnbind.isEmpty()) {
                productMapper.update(null, new LambdaUpdateWrapper<BarProductDO>()
                        .in(BarProductDO::getId, toUnbind)
                        .eq(BarProductDO::getOutputDeptId, deptId)
                        .set(BarProductDO::getOutputDeptId, null));
            }
        }
        if (!cleanIds.isEmpty()) {
            productMapper.update(null, new LambdaUpdateWrapper<BarProductDO>()
                    .in(BarProductDO::getId, cleanIds)
                    .set(BarProductDO::getOutputDeptId, deptId));
        }
        long finalCount = productMapper.selectCount(BarProductDO::getOutputDeptId, deptId);
        opLogService.record(BarStaffOpLogDO.ACT_STAFF_PERM, deptId,
                "更新出品部门「" + dept.getName() + "」关联商品（现共 " + finalCount + " 款）");
        return (int) finalCount;
    }

    /** 批量解绑指定商品的出品部门归属（若传入 deptId 则仅解绑当前归属该部门的商品） */
    @Transactional(rollbackFor = Exception.class)
    public int unbindProducts(Long deptId, List<Long> productIds) {
        List<Long> cleanIds = normalizeProductIds(productIds);
        if (cleanIds.isEmpty()) {
            throw invalidParamException("请至少选择 1 款商品");
        }
        shopSettingService.lockShopSettingForUpdate();
        if (deptId != null && outputDeptMapper.selectById(deptId) == null) {
            throw exception(OUTPUT_DEPT_NOT_EXISTS);
        }
        List<BarProductDO> locked = productMapper.selectList(new LambdaQueryWrapperX<BarProductDO>()
                .select(BarProductDO::getId)
                .in(BarProductDO::getId, cleanIds)
                .orderByAsc(BarProductDO::getId)
                .last("FOR UPDATE"));
        if (locked.size() != cleanIds.size()) {
            throw exception(PRODUCT_NOT_EXISTS);
        }
        LambdaUpdateWrapper<BarProductDO> uw = new LambdaUpdateWrapper<BarProductDO>()
                .in(BarProductDO::getId, cleanIds)
                .set(BarProductDO::getOutputDeptId, null);
        if (deptId != null) {
            uw.eq(BarProductDO::getOutputDeptId, deptId);
        }
        return productMapper.update(null, uw);
    }

    private List<BarOutputDeptDO> selectAll() {
        return outputDeptMapper.selectList(new LambdaQueryWrapperX<BarOutputDeptDO>()
                .orderByAsc(BarOutputDeptDO::getSort)
                .orderByAsc(BarOutputDeptDO::getId));
    }

    private static String validateName(String raw) {
        String s = StrUtil.trim(raw);
        if (StrUtil.isBlank(s)) {
            throw invalidParamException("请填写出品部门名称");
        }
        if (s.length() > MAX_NAME_LEN) {
            throw invalidParamException("出品部门名称最多 " + MAX_NAME_LEN + " 个字");
        }
        return s;
    }

    private static int validateStatus(Integer status, int def) {
        if (status == null) {
            return def;
        }
        if (status != BarOutputDeptDO.STATUS_ENABLE && status != BarOutputDeptDO.STATUS_DISABLE) {
            throw invalidParamException("出品部门状态只能是 0（启用）或 1（停用）");
        }
        return status;
    }

    private static void checkNameUnique(List<BarOutputDeptDO> all, String name, Long excludeId) {
        for (BarOutputDeptDO d : all) {
            if (excludeId != null && excludeId.equals(d.getId())) {
                continue;
            }
            if (name.equalsIgnoreCase(StrUtil.trim(d.getName()))) {
                throw exception(OUTPUT_DEPT_NAME_DUPLICATE);
            }
        }
    }

    private static List<Long> normalizeProductIds(List<Long> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        TreeSet<Long> set = new TreeSet<>();
        for (Long x : raw) {
            if (x == null || x <= 0) {
                throw invalidParamException("商品编号无效");
            }
            set.add(x);
        }
        if (set.size() > MAX_BIND_BATCH) {
            throw invalidParamException("单次最多关联 " + MAX_BIND_BATCH + " 款商品");
        }
        return new ArrayList<>(set);
    }

    @Data
    public static class OutputDeptVO {
        private Long id;
        private String name;
        private Integer sort;
        private Integer status;
        private Integer productCount;
        private List<Long> productIds;
    }
}
