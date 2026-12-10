package cn.iocoder.yudao.module.bar.service;

import cn.hutool.core.util.IdUtil;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.controller.admin.floor.vo.BarAreaSaveReqVO;
import cn.iocoder.yudao.module.bar.controller.admin.floor.vo.BarTableBatchReqVO;
import cn.iocoder.yudao.module.bar.controller.admin.floor.vo.BarTableSaveReqVO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarAreaDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarTableDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarAreaMapper;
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
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < reqVO.getCount(); i++) {
            int number = reqVO.getStart() + i;
            String no = reqVO.getPrefix().trim() + number;
            validateTableNoUnique(null, no);
            BarTableDO table = new BarTableDO();
            table.setAreaId(reqVO.getAreaId());
            table.setNo(no);
            table.setSeats(reqVO.getSeats());
            table.setStatus(BarTableDO.STATUS_ENABLED);
            table.setQrToken(IdUtil.fastSimpleUUID());
            table.setSort(number);
            tableMapper.insert(table);
            ids.add(table.getId());
        }
        return ids;
    }

    public void updateTable(BarTableSaveReqVO reqVO) {
        validateTableExists(reqVO.getId());
        validateAreaExists(reqVO.getAreaId());
        validateTableNoUnique(reqVO.getId(), reqVO.getNo());
        tableMapper.updateById(BeanUtils.toBean(reqVO, BarTableDO.class));
    }

    public void updateTableStatus(Long id, Integer status) {
        validateTableExists(id);
        BarTableDO update = new BarTableDO();
        update.setId(id);
        update.setStatus(status);
        tableMapper.updateById(update);
    }

    public void deleteTable(Long id) {
        validateTableExists(id);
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
