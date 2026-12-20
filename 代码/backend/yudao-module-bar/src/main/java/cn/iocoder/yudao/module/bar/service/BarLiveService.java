package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarLiveEventDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarLiveEventMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 顶部实时任务（6.2）：客人扫码过来的事，店员在桌台页顶上看到。
 * 要人跑腿的（呼叫服务、申请取存酒、跨桌赠酒要送）点"我来送 / 我来取"认领，记下是谁、几点；只提示的（扫码加单）点"查看"就算看过。
 * 同一条只能被处理一次（按"还没处理"这个条件去改，两个人同时点只有一个成）。超过 12 小时没人理的不再显示。
 */
@Service
public class BarLiveService {

    /** 一张桌同时最多挂几条没处理的呼叫（客人端不用登录，防着有人连着点） */
    public static final int MAX_OPEN_PER_TABLE = 5;

    @Resource
    private BarLiveEventMapper eventMapper;

    public Long add(String kind, String tableNo, Long orderId, Long refId, String title, String sub) {
        BarLiveEventDO e = new BarLiveEventDO();
        e.setKind(kind);
        e.setTableNo(tableNo == null ? "" : tableNo);
        e.setOrderId(orderId);
        e.setRefId(refId);
        e.setTitle(cut(title, 100));
        e.setSub(cut(sub, 200));
        e.setStatus(BarLiveEventDO.STATUS_OPEN);
        eventMapper.insert(e);
        return e.getId();
    }

    /** 这张桌现在挂着几条没处理的某一类任务 */
    public long openCount(String tableNo, String kind) {
        return eventMapper.selectCount(new LambdaQueryWrapperX<BarLiveEventDO>()
                .eq(BarLiveEventDO::getTableNo, tableNo).eq(BarLiveEventDO::getKind, kind)
                .eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN)
                .ge(BarLiveEventDO::getCreateTime, LocalDateTime.now().minusHours(12)));
    }

    /** 等人处理的任务，早的在前（先来的先办），最多 20 条 */
    public List<BarLiveEventDO> open() {
        return eventMapper.selectList(new LambdaQueryWrapperX<BarLiveEventDO>()
                .eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN)
                .ge(BarLiveEventDO::getCreateTime, LocalDateTime.now().minusHours(12))
                .orderByAsc(BarLiveEventDO::getId).last("LIMIT 20"));
    }

    public BarLiveEventDO get(Long id) {
        return id == null ? null : eventMapper.selectById(id);
    }

    /** 认领、看过：只有还没处理的才改得动。返回做没做成（别人先点了是假） */
    public boolean handle(Long id) {
        return eventMapper.update(null, new LambdaUpdateWrapper<BarLiveEventDO>()
                .eq(BarLiveEventDO::getId, id).eq(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_OPEN)
                .set(BarLiveEventDO::getStatus, BarLiveEventDO.STATUS_DONE)
                .set(BarLiveEventDO::getHandledBy, SecurityFrameworkUtils.getLoginUserId())
                .set(BarLiveEventDO::getHandledAt, LocalDateTime.now())) > 0;
    }

    /** 1.0.8 必改 12：判断某条跨桌赠酒是否已被员工认领送达（走 SQL 115 idx_tenant_order_kind_status；lock=true 时 FOR UPDATE 杜绝 TOCTOU 竞态） */
    public boolean isGiftDelivered(Long orderId, Long itemId, boolean lock) {
        if (orderId == null || itemId == null) {
            return false;
        }
        LambdaQueryWrapperX<BarLiveEventDO> qw = new LambdaQueryWrapperX<BarLiveEventDO>()
                .eq(BarLiveEventDO::getOrderId, orderId)
                .eq(BarLiveEventDO::getKind, BarLiveEventDO.KIND_GIFT)
                .eq(BarLiveEventDO::getRefId, itemId);
        if (lock) {
            qw.last("FOR UPDATE");
        }
        return eventMapper.selectList(qw).stream()
                .anyMatch(e -> Integer.valueOf(BarLiveEventDO.STATUS_DONE).equals(e.getStatus()));
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }

}
