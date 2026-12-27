package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarDeptDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarDeptMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarStaffMapper;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;

/**
 * 1.1.0 Batch 2：多级部门管理服务（最大深度 3 级、修改父节点严查环引用、小店自动种子兜底「总经办」）。
 */
@Service
public class BarDeptService {

    public static final int MAX_DEPTH = 3;
    public static final String DEFAULT_DEPT_NAME = "总经办";

    @Resource
    private BarDeptMapper barDeptMapper;
    @Resource
    private BarStaffMapper staffMapper;
    @Resource
    private BarPermService permService;
    @Resource
    private BarShopSettingService shopSettingService;
    @Resource
    @org.springframework.context.annotation.Lazy
    private BarStaffOpLogService opLogService;
    @Resource
    private org.springframework.transaction.support.TransactionTemplate transactionTemplate;

    /** 获取本店全部部门（平铺，按 sort ASC, id ASC；若无部门则静默种子兜底「总经办」） */
    public List<BarDeptDO> listAll() {
        List<BarDeptDO> list = selectAll();
        if (list.isEmpty() && !permService.visiting()) {
            ensureDefaultDept();
            list = selectAll();
        }
        return list;
    }

    /** 仅读（不插行，适合在高频读/事务内调用） */
    public List<BarDeptDO> listAllReadOnly() {
        return selectAll();
    }

    /** 确保门店存在默认「总经办」并返回其 ID（Helium P1-5：用 TransactionTemplate 包裹锁+查+插，杜绝无事务并发重复插入默认总经办） */
    public Long ensureDefaultDept() {
        List<BarDeptDO> existing = selectAll();
        if (!existing.isEmpty()) {
            return existing.stream().filter(d -> Boolean.TRUE.equals(d.getIsDefault()))
                    .map(BarDeptDO::getId).findFirst().orElse(existing.get(0).getId());
        }
        return transactionTemplate.execute(tx -> {
            shopSettingService.lockShopSettingForUpdate();
            List<BarDeptDO> recheck = selectAll();
            if (!recheck.isEmpty()) {
                return recheck.stream().filter(d -> Boolean.TRUE.equals(d.getIsDefault()))
                        .map(BarDeptDO::getId).findFirst().orElse(recheck.get(0).getId());
            }
            BarDeptDO def = new BarDeptDO();
            def.setName(DEFAULT_DEPT_NAME);
            def.setParentId(0L);
            def.setSort(1);
            def.setCanBook(true);
            def.setCommissionEnabled(true);
            def.setIsDefault(true);
            barDeptMapper.insert(def);
            return def.getId();
        });
    }

    /** 树形结构（含每部门直属在职/全部人数统计） */
    public List<DeptTreeNode> listTree() {
        List<BarDeptDO> all = listAll();
        Map<Long, Long> staffCounts = new HashMap<>();
        Long defId = all.stream().filter(d -> Boolean.TRUE.equals(d.getIsDefault()))
                .map(BarDeptDO::getId).findFirst().orElse(all.isEmpty() ? null : all.get(0).getId());
        for (BarStaffDO st : staffMapper.selectList()) {
            Long did = st.getDeptId() != null ? st.getDeptId() : defId;
            if (did != null) {
                staffCounts.merge(did, 1L, Long::sum);
            }
        }
        Map<Long, DeptTreeNode> nodeMap = new LinkedHashMap<>();
        for (BarDeptDO d : all) {
            DeptTreeNode n = new DeptTreeNode();
            n.setId(d.getId());
            n.setName(d.getName());
            n.setParentId(d.getParentId() == null ? 0L : d.getParentId());
            n.setSort(d.getSort() == null ? 0 : d.getSort());
            n.setCanBook(!Boolean.FALSE.equals(d.getCanBook()));
            n.setCommissionEnabled(!Boolean.FALSE.equals(d.getCommissionEnabled()));
            n.setIsDefault(Boolean.TRUE.equals(d.getIsDefault()));
            n.setStaffCount(staffCounts.getOrDefault(d.getId(), 0L).intValue());
            n.setDepth(1);
            n.setChildren(new ArrayList<>());
            nodeMap.put(d.getId(), n);
        }
        List<DeptTreeNode> roots = new ArrayList<>();
        for (DeptTreeNode n : nodeMap.values()) {
            if (n.getParentId() != null && n.getParentId() > 0 && nodeMap.containsKey(n.getParentId())) {
                nodeMap.get(n.getParentId()).getChildren().add(n);
            } else {
                roots.add(n);
            }
        }
        assignDepth(roots, 1);
        return roots;
    }

    @Transactional(rollbackFor = Exception.class)
    public Long create(String name, Long parentId, Integer sort, Boolean canBook, Boolean commissionEnabled) {
        String cleanName = validateName(name);
        long pid = parentId == null || parentId < 0 ? 0L : parentId;
        shopSettingService.lockShopSettingForUpdate();
        List<BarDeptDO> all = selectAll();
        if (all.isEmpty() && pid == 0L && !DEFAULT_DEPT_NAME.equals(cleanName)) {
            // 先静默补默认总经办
            BarDeptDO def = new BarDeptDO();
            def.setName(DEFAULT_DEPT_NAME);
            def.setParentId(0L);
            def.setSort(1);
            def.setCanBook(true);
            def.setCommissionEnabled(true);
            def.setIsDefault(true);
            barDeptMapper.insert(def);
            all = selectAll();
        }
        Map<Long, BarDeptDO> byId = all.stream().collect(Collectors.toMap(BarDeptDO::getId, x -> x));
        if (pid > 0) {
            if (!byId.containsKey(pid)) {
                throw invalidParamException("所选上级部门不存在");
            }
            int parentDepth = depthOf(pid, byId);
            if (parentDepth >= MAX_DEPTH) {
                throw invalidParamException("部门层级最多支持 " + MAX_DEPTH + " 级");
            }
        }
        checkSiblingDuplicate(all, pid, cleanName, null);
        BarDeptDO row = new BarDeptDO();
        row.setName(cleanName);
        row.setParentId(pid);
        row.setSort(sort != null ? sort : (all.size() + 1));
        row.setCanBook(canBook == null || canBook);
        row.setCommissionEnabled(commissionEnabled == null || commissionEnabled);
        row.setIsDefault(false);
        barDeptMapper.insert(row);
        opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_STAFF_PERM,
                row.getId(), "新建部门「" + cleanName + "」");
        return row.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(Long id, String name, Long parentId, Integer sort, Boolean canBook, Boolean commissionEnabled) {
        if (id == null) {
            throw invalidParamException("请选择要修改的部门");
        }
        String cleanName = validateName(name);
        shopSettingService.lockShopSettingForUpdate();
        List<BarDeptDO> all = selectAll();
        Map<Long, BarDeptDO> byId = all.stream().collect(Collectors.toMap(BarDeptDO::getId, x -> x));
        BarDeptDO cur = byId.get(id);
        if (cur == null) {
            throw invalidParamException("部门不存在");
        }
        long pid = parentId == null ? (cur.getParentId() == null ? 0L : cur.getParentId()) : Math.max(0L, parentId);
        if (pid == id) {
            throw invalidParamException("上级部门不能设置为自己");
        }
        if (pid > 0) {
            if (!byId.containsKey(pid)) {
                throw invalidParamException("所选上级部门不存在");
            }
            // 严查环引用：沿着新 parentId 向上追溯绝不能回到 id
            Long walk = pid;
            int guard = 0;
            while (walk != null && walk > 0 && guard++ < 10) {
                if (walk.equals(id)) {
                    throw invalidParamException("不能将部门调整到自己的子部门下（环引用拦截）");
                }
                BarDeptDO p = byId.get(walk);
                walk = p == null ? null : p.getParentId();
            }
            int newParentDepth = depthOf(pid, byId);
            int subHeight = subtreeHeight(id, all);
            if (newParentDepth + subHeight > MAX_DEPTH) {
                throw invalidParamException("调整后部门层级超过最大 " + MAX_DEPTH + " 级限制");
            }
        }
        checkSiblingDuplicate(all, pid, cleanName, id);
        BarDeptDO upd = new BarDeptDO();
        upd.setId(id);
        upd.setName(cleanName);
        upd.setParentId(pid);
        if (sort != null) upd.setSort(sort);
        if (canBook != null) upd.setCanBook(canBook);
        if (commissionEnabled != null) upd.setCommissionEnabled(commissionEnabled);
        barDeptMapper.updateById(upd);
        opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_STAFF_PERM,
                id, "修改部门「" + cleanName + "」");
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        if (id == null) {
            throw invalidParamException("请选择要删除的部门");
        }
        shopSettingService.lockShopSettingForUpdate();
        BarDeptDO cur = barDeptMapper.selectById(id);
        if (cur == null) {
            throw invalidParamException("部门不存在");
        }
        if (Boolean.TRUE.equals(cur.getIsDefault())) {
            throw invalidParamException("默认兜底部门「" + cur.getName() + "」不可删除，可修改名称或配置");
        }
        long children = barDeptMapper.selectCount(BarDeptDO::getParentId, id);
        if (children > 0) {
            throw invalidParamException("该部门下仍有子部门，请先移出或删除子部门");
        }
        long staffCnt = staffMapper.selectCount(BarStaffDO::getDeptId, id);
        if (staffCnt > 0) {
            throw invalidParamException("该部门下仍有 " + staffCnt + " 名员工，请先调整员工部门");
        }
        barDeptMapper.deleteById(id);
        opLogService.record(cn.iocoder.yudao.module.bar.dal.dataobject.BarStaffOpLogDO.ACT_STAFF_PERM,
                id, "删除部门「" + cur.getName() + "」");
    }

    /** 展开部门及其全部子部门 ID（供 view_dept_ids 数据范围过滤；严格跳过 null 与 <=0 防止脏数据 0 误展开全店顶级部门） */
    public Set<Long> expandSubtreeIds(Collection<Long> rootIds) {
        if (rootIds == null || rootIds.isEmpty()) return Set.of();
        List<BarDeptDO> all = selectAll();
        Map<Long, List<Long>> childrenMap = new HashMap<>();
        for (BarDeptDO d : all) {
            long pid = d.getParentId() == null ? 0L : d.getParentId();
            childrenMap.computeIfAbsent(pid, k -> new ArrayList<>()).add(d.getId());
        }
        Set<Long> out = new LinkedHashSet<>();
        Deque<Long> q = new ArrayDeque<>();
        for (Long rid : rootIds) {
            if (rid != null && rid > 0) {
                q.add(rid);
            }
        }
        while (!q.isEmpty()) {
            Long id = q.poll();
            if (id == null || id <= 0 || !out.add(id)) continue;
            for (Long ch : childrenMap.getOrDefault(id, List.of())) {
                if (ch != null && ch > 0 && !out.contains(ch)) q.add(ch);
            }
        }
        return out;
    }

    /** 返回属于「关闭提成（commissionEnabled=false）」部门的员工 userId 集合（含 dept_id IS NULL 兜底归属默认总经办的历史员工） */
    public Set<Long> commissionDisabledUserIds() {
        List<BarDeptDO> disabledDepts = barDeptMapper.selectList(new LambdaQueryWrapperX<BarDeptDO>()
                .eq(BarDeptDO::getCommissionEnabled, false));
        if (disabledDepts.isEmpty()) return Set.of();
        Set<Long> deptIds = disabledDepts.stream().map(BarDeptDO::getId).collect(Collectors.toSet());
        boolean includesDefault = disabledDepts.stream().anyMatch(d -> Boolean.TRUE.equals(d.getIsDefault()));
        LambdaQueryWrapperX<BarStaffDO> q = new LambdaQueryWrapperX<>();
        if (includesDefault) {
            q.and(w -> w.in(BarStaffDO::getDeptId, deptIds).or().isNull(BarStaffDO::getDeptId));
        } else {
            q.in(BarStaffDO::getDeptId, deptIds);
        }
        return staffMapper.selectList(q)
                .stream().map(BarStaffDO::getUserId).filter(Objects::nonNull).collect(Collectors.toSet());
    }

    /** 校验某员工所属部门是否允许订台（店主放行；dept_id IS NULL 历史员工按默认总经办配置校验） */
    public boolean canUserBook(Long userId) {
        if (userId == null || permService.isOwner(userId)) return true;
        BarStaffDO st = staffMapper.selectOne(BarStaffDO::getUserId, userId);
        BarDeptDO dept = null;
        if (st != null && st.getDeptId() != null) {
            dept = barDeptMapper.selectById(st.getDeptId());
        } else {
            List<BarDeptDO> all = selectAll();
            dept = all.stream().filter(d -> Boolean.TRUE.equals(d.getIsDefault())).findFirst().orElse(null);
        }
        return dept == null || !Boolean.FALSE.equals(dept.getCanBook());
    }

    /** 获取指定部门集合内所有员工的 userId（含本人；若范围包含默认部门则同步纳入 dept_id IS NULL 存量员工） */
    public Set<Long> userIdsInDepts(Collection<Long> deptIds, Long selfUserId) {
        Set<Long> out = new LinkedHashSet<>();
        if (selfUserId != null) out.add(selfUserId);
        Set<Long> expanded = expandSubtreeIds(deptIds);
        if (!expanded.isEmpty()) {
            List<BarDeptDO> allDepts = selectAll();
            boolean includesDefault = allDepts.stream()
                    .anyMatch(d -> Boolean.TRUE.equals(d.getIsDefault()) && expanded.contains(d.getId()));
            LambdaQueryWrapperX<BarStaffDO> q = new LambdaQueryWrapperX<>();
            if (includesDefault) {
                q.and(w -> w.in(BarStaffDO::getDeptId, expanded).or().isNull(BarStaffDO::getDeptId));
            } else {
                q.in(BarStaffDO::getDeptId, expanded);
            }
            List<BarStaffDO> rows = staffMapper.selectList(q);
            for (BarStaffDO r : rows) {
                if (r.getUserId() != null) out.add(r.getUserId());
            }
        }
        return out;
    }

    /** 1.1.0 Batch 2 Helium P1-6 & 1.3.0 Slice 5B：统一部门数据范围解析（店主/平台只读/未设返回 null；损坏 JSON 或无正数部门 ID 严格 fail-closed 返 {-1L}） */
    public Set<Long> allowedDeptUserIds(BarPermService.Perms p) {
        if (p == null || p.isOwner() || p.isReadOnly() || p.getViewDeptIds() == null || p.getViewDeptIds().isEmpty()) {
            return null;
        }
        List<Long> validDeptIds = p.getViewDeptIds().stream().filter(id -> id != null && id > 0).toList();
        if (validDeptIds.isEmpty()) {
            return Set.of(-1L);
        }
        return userIdsInDepts(validDeptIds,
                cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId());
    }

    private List<BarDeptDO> selectAll() {
        return barDeptMapper.selectList(new LambdaQueryWrapperX<BarDeptDO>()
                .orderByAsc(BarDeptDO::getSort).orderByAsc(BarDeptDO::getId));
    }

    private static String validateName(String raw) {
        String s = StrUtil.trim(raw);
        if (StrUtil.isBlank(s)) throw invalidParamException("请填写部门名称");
        if (s.length() > 24) throw invalidParamException("部门名称最多 24 个字");
        return s;
    }

    private static void checkSiblingDuplicate(List<BarDeptDO> all, long parentId, String name, Long excludeId) {
        for (BarDeptDO d : all) {
            if (excludeId != null && excludeId.equals(d.getId())) continue;
            long pid = d.getParentId() == null ? 0L : d.getParentId();
            if (pid == parentId && name.equalsIgnoreCase(StrUtil.trim(d.getName()))) {
                throw invalidParamException("同级已存在部门「" + name + "」");
            }
        }
    }

    private static int depthOf(Long id, Map<Long, BarDeptDO> byId) {
        int depth = 0;
        Long cur = id;
        Set<Long> seen = new HashSet<>();
        while (cur != null && cur > 0 && seen.add(cur)) {
            BarDeptDO d = byId.get(cur);
            if (d == null) break;
            depth++;
            cur = d.getParentId();
        }
        return depth;
    }

    private static int subtreeHeight(Long rootId, List<BarDeptDO> all) {
        int maxChild = 0;
        for (BarDeptDO d : all) {
            if (Objects.equals(d.getParentId(), rootId)) {
                maxChild = Math.max(maxChild, subtreeHeight(d.getId(), all));
            }
        }
        return 1 + maxChild;
    }

    private static void assignDepth(List<DeptTreeNode> nodes, int depth) {
        for (DeptTreeNode n : nodes) {
            n.setDepth(depth);
            if (n.getChildren() != null && !n.getChildren().isEmpty()) {
                assignDepth(n.getChildren(), depth + 1);
            }
        }
    }

    @Data
    public static class DeptTreeNode {
        private Long id;
        private String name;
        private Long parentId;
        private Integer sort;
        private Boolean canBook;
        private Boolean commissionEnabled;
        private Boolean isDefault;
        private Integer depth;
        private Integer staffCount;
        private List<DeptTreeNode> children;
    }
}
