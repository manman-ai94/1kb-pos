package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.IdUtil;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.controller.admin.floor.vo.BarAreaSaveReqVO;
import cn.iocoder.yudao.module.bar.controller.admin.floor.vo.BarTableBatchReqVO;
import cn.iocoder.yudao.module.bar.controller.admin.floor.vo.BarTableSaveReqVO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarAreaDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarReservationDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarTableDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarAreaMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarReservationMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarTableMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 桌台：区域和桌台。
 * 所有查询都由底座自动加上"只看本店"的条件，这里不用、也不许自己绕开。
 * 排序：批量新增按号排（C1 是 1）；单独新增不给排序的，排在这个区域最后；修改时不给排序就不变。
 */
@Service
public class BarFloorService {

    @Resource
    private BarAreaMapper areaMapper;
    @Resource
    private BarTableMapper tableMapper;
    @Resource
    private BarOrderMapper orderMapper;
    @Resource
    private BarReservationMapper reservationMapper;

    // ========== 区域 ==========

    public Long createArea(BarAreaSaveReqVO reqVO) {
        validateAreaNameUnique(null, reqVO.getName());
        BarAreaDO area = BeanUtils.toBean(reqVO, BarAreaDO.class);
        area.setId(null);
        areaMapper.insert(area);
        return area.getId();
    }

    public void updateArea(BarAreaSaveReqVO reqVO) {
        validateAreaExists(reqVO.getId());
        validateAreaNameUnique(reqVO.getId(), reqVO.getName());
        areaMapper.updateById(BeanUtils.toBean(reqVO, BarAreaDO.class));
    }

    public void deleteArea(Long id) {
        validateAreaExists(id);
        if (countTableByArea(id) > 0) {
            throw exception(AREA_HAS_TABLE);
        }
        areaMapper.deleteById(id);
    }

    public List<BarAreaDO> getAreaList() {
        return areaMapper.selectList(new LambdaQueryWrapperX<BarAreaDO>()
                .orderByAsc(BarAreaDO::getSort).orderByAsc(BarAreaDO::getId));
    }

    public long countTableByArea(Long areaId) {
        return tableMapper.selectCount(BarTableDO::getAreaId, areaId);
    }

    private void validateAreaExists(Long id) {
        if (id == null || areaMapper.selectById(id) == null) {
            throw exception(AREA_NOT_EXISTS);
        }
    }

    private void validateAreaNameUnique(Long id, String name) {
        BarAreaDO same = areaMapper.selectOne(BarAreaDO::getName, name);
        if (same != null && !Objects.equals(same.getId(), id)) {
            throw exception(AREA_NAME_DUPLICATE);
        }
    }

    // ========== 桌台 ==========

    public Long createTable(BarTableSaveReqVO reqVO) {
        validateAreaExists(reqVO.getAreaId());
        validateTableNoUnique(null, reqVO.getNo());
        BarTableDO table = BeanUtils.toBean(reqVO, BarTableDO.class);
        table.setId(null);
        table.setQrToken(IdUtil.fastSimpleUUID());
        if (table.getMinSpend() == null) {
            table.setMinSpend(0);
        }
        if (table.getPerfThresholdFen() == null) {
            table.setPerfThresholdFen(0);
        }
        if (table.getPerfThresholdMkt() == null) {
            table.setPerfThresholdMkt(true);
        }
        if (table.getPerfThresholdWaiter() == null) {
            table.setPerfThresholdWaiter(true);
        }
        if (table.getSort() == null) {
            // 没给排序：排在这个区域最后（以前当成 0，后台单独新增的 C5 排到了 C1 前面）
            table.setSort(nextSort(reqVO.getAreaId()));
        }
        tableMapper.insert(table);
        return table.getId();
    }

    /** 这个区域里排在最后的那张桌的排序加 1；区域里还没有桌就是 1（批量新增按号排，C1 是 1） */
    private int nextSort(Long areaId) {
        return tableMapper.selectList(BarTableDO::getAreaId, areaId).stream()
                .map(BarTableDO::getSort).filter(Objects::nonNull)
                .max(Integer::compare).orElse(0) + 1;
    }

    @Transactional(rollbackFor = Exception.class)
    public List<Long> createTableBatch(BarTableBatchReqVO reqVO) {
        validateAreaExists(reqVO.getAreaId());
        String prefix = reqVO.getPrefix() == null ? "" : reqVO.getPrefix().trim();
        String suffix = reqVO.getSuffix() == null ? "" : reqVO.getSuffix().trim();
        int start = reqVO.getStart();
        int padWidth = reqVO.getPadWidth() == null ? 0 : Math.max(0, Math.min(6, reqVO.getPadWidth()));
        int minSpend = reqVO.getMinSpend() == null ? 0 : Math.max(0, reqVO.getMinSpend());
        int perfThresholdFen = reqVO.getPerfThresholdFen() == null ? 0 : Math.max(0, reqVO.getPerfThresholdFen());
        boolean perfThresholdMkt = !Boolean.FALSE.equals(reqVO.getPerfThresholdMkt());
        boolean perfThresholdWaiter = !Boolean.FALSE.equals(reqVO.getPerfThresholdWaiter());
        List<String> excludes = new ArrayList<>();
        if (reqVO.getExcludeDigits() != null && !reqVO.getExcludeDigits().isBlank()) {
            for (String part : reqVO.getExcludeDigits().split("[,，\\s]+")) {
                String clean = part.trim();
                if (!clean.isEmpty()) {
                    if (!clean.matches("^\\d+$")) {
                        throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("不包含的数字仅支持填写数字并用逗号隔开（如 4,7）");
                    }
                    excludes.add(clean);
                }
            }
        }
        List<Integer> numbers = new ArrayList<>();
        if (reqVO.getEnd() != null) {
            int end = reqVO.getEnd();
            if (end < start) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("终止号不能小于起始号");
            }
            if (end - start > 500) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("起止序号跨度一次最多 500");
            }
            for (int num = start; num <= end; num++) {
                String s = formatBatchNumber(num, padWidth);
                boolean skip = false;
                for (String ex : excludes) {
                    if (s.contains(ex)) { skip = true; break; }
                }
                if (skip) continue;
                numbers.add(num);
                if (numbers.size() > 100) {
                    throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("单次批量新增最多创建 100 张桌台");
                }
            }
            if (numbers.isEmpty()) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("所选序号区间已全部被排除，请调整起止号或排除数字");
            }
        } else {
            if (reqVO.getCount() == null || reqVO.getCount() < 1 || reqVO.getCount() > 100) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("请填写终止号或 1–100 之间的数量");
            }
            // 1.0.12-rc2 P2-3：旧 count 分支同步应用 excludes 排除数字过滤，避免传入 excludeDigits 时静默失效
            int cursor = start;
            int guard = start + 2000;
            while (numbers.size() < reqVO.getCount() && cursor <= guard) {
                String s = formatBatchNumber(cursor, padWidth);
                boolean skip = false;
                for (String ex : excludes) {
                    if (s.contains(ex)) { skip = true; break; }
                }
                if (!skip) {
                    numbers.add(cursor);
                }
                cursor++;
            }
            if (numbers.size() < reqVO.getCount()) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("排除数字过多，无法在合理序号内生成所需桌台数量");
            }
        }

        List<Long> ids = new ArrayList<>(numbers.size());
        for (int number : numbers) {
            String no = prefix + formatBatchNumber(number, padWidth) + suffix;
            if (no.length() > 16) {
                throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException("生成桌号「" + no + "」超过 16 个字符");
            }
            validateTableNoUnique(null, no);
            BarTableDO table = new BarTableDO();
            table.setAreaId(reqVO.getAreaId());
            table.setNo(no);
            table.setSeats(reqVO.getSeats());
            table.setMinSpend(minSpend);
            table.setPerfThresholdFen(perfThresholdFen);
            table.setPerfThresholdMkt(perfThresholdMkt);
            table.setPerfThresholdWaiter(perfThresholdWaiter);
            table.setStatus(BarTableDO.STATUS_ENABLED);
            table.setQrToken(IdUtil.fastSimpleUUID());
            table.setSort(number);
            tableMapper.insert(table);
            ids.add(table.getId());
        }
        return ids;
    }

    private static String formatBatchNumber(int num, int padWidth) {
        if (padWidth > 1) {
            return String.format("%0" + padWidth + "d", num);
        }
        return String.valueOf(num);
    }

    /** 1.1.2 #2b：仅空台允许改号、改区域、删除，拦截在座/未结订单及未核销预订 */
    private void ensureTableEmpty(Long tableId, String actionLabel) {
        long activeOrders = orderMapper.selectCount(new LambdaQueryWrapperX<BarOrderDO>()
                .eq(BarOrderDO::getTableId, tableId)
                .and(w -> w.eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN).or().isNotNull(BarOrderDO::getOpenKey)));
        if (activeOrders > 0) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                    .invalidParamException("该桌正在消费或有未结订单，请空台后再" + actionLabel);
        }
        long lockedReserves = reservationMapper.selectCount(new LambdaQueryWrapperX<BarReservationDO>()
                .eq(BarReservationDO::getTableId, tableId)
                .eq(BarReservationDO::getStatus, BarReservationDO.STATUS_LOCKED));
        if (lockedReserves > 0) {
            throw cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil
                    .invalidParamException("该桌有未核销预订，请先处理预订后再" + actionLabel);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateTable(BarTableSaveReqVO reqVO) {
        BarTableDO existing = reqVO.getId() == null ? null : tableMapper.selectOne(
                new LambdaQueryWrapperX<BarTableDO>().eq(BarTableDO::getId, reqVO.getId()).last("FOR UPDATE"));
        if (existing == null) {
            throw exception(TABLE_NOT_EXISTS);
        }
        validateAreaExists(reqVO.getAreaId());
        String newNo = reqVO.getNo() == null ? "" : reqVO.getNo().trim();
        reqVO.setNo(newNo);
        if (!Objects.equals(existing.getNo(), newNo) || !Objects.equals(existing.getAreaId(), reqVO.getAreaId())) {
            ensureTableEmpty(reqVO.getId(), "修改桌号或区域");
        }
        validateTableNoUnique(reqVO.getId(), newNo);
        tableMapper.updateById(BeanUtils.toBean(reqVO, BarTableDO.class));
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateTableStatus(Long id, Integer status) {
        BarTableDO existing = id == null ? null : tableMapper.selectOne(
                new LambdaQueryWrapperX<BarTableDO>().eq(BarTableDO::getId, id).last("FOR UPDATE"));
        if (existing == null) {
            throw exception(TABLE_NOT_EXISTS);
        }
        BarTableDO update = new BarTableDO();
        update.setId(id);
        update.setStatus(status);
        tableMapper.updateById(update);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteTable(Long id) {
        BarTableDO existing = id == null ? null : tableMapper.selectOne(
                new LambdaQueryWrapperX<BarTableDO>().eq(BarTableDO::getId, id).last("FOR UPDATE"));
        if (existing == null) {
            throw exception(TABLE_NOT_EXISTS);
        }
        ensureTableEmpty(id, "删除桌台");
        tableMapper.deleteById(id);
    }

    public BarTableDO getTable(Long id) {
        return tableMapper.selectById(id);
    }

    public List<BarTableDO> getTableList(Long areaId) {
        return tableMapper.selectList(new LambdaQueryWrapperX<BarTableDO>()
                .eqIfPresent(BarTableDO::getAreaId, areaId)
                .orderByAsc(BarTableDO::getAreaId).orderByAsc(BarTableDO::getSort).orderByAsc(BarTableDO::getId));
    }

    private void validateTableExists(Long id) {
        if (id == null || tableMapper.selectById(id) == null) {
            throw exception(TABLE_NOT_EXISTS);
        }
    }

    private void validateTableNoUnique(Long id, String no) {
        BarTableDO same = tableMapper.selectOne(BarTableDO::getNo, no);
        if (same != null && !Objects.equals(same.getId(), id)) {
            throw exception(TABLE_NO_DUPLICATE, no);
        }
    }

}
