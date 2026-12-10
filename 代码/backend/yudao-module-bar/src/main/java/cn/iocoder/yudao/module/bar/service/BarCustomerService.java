package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarCustomerNoteDO;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarCustomerNoteMapper;
import cn.iocoder.yudao.module.bar.dal.mysql.BarOrderMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 熟客小抄（6.2，2026-12-10 Gemini 拍板）：按手机尾号（4 位）记一位熟客的称呼和口味，
 * 开台填尾号、桌台详情顶上、存酒黑卡上都带出来。
 * 不建单独的会员系统：只有尾号、称呼、一句口味（快捷标签加最多 15 个字的手写，一共不超过 60 个字）。
 * 店里人人能看、能记（最后是谁记的留着）。同一个尾号只有一条，再记就是改。
 * 从桌台详情里记的时候带上单号：这张单还没填熟客的，顺手把尾号和称呼填到单上（这一桌之后就认这位熟客）。
 */
@Service
public class BarCustomerService {

    @Resource
    private BarCustomerNoteMapper noteMapper;
    @Resource
    private BarOrderMapper orderMapper;

    /** 全部小抄（一家店的熟客不多，一次给完），新记的在前 */
    public List<BarCustomerNoteDO> list() {
        return noteMapper.selectList(new LambdaQueryWrapperX<BarCustomerNoteDO>().orderByDesc(BarCustomerNoteDO::getUpdateTime).last("LIMIT 2000"));
    }

    /** 记一条（有了就改）。orderId 带了：这张单还开着、没填过熟客的，把尾号和称呼填到单上 */
    @Transactional(rollbackFor = Exception.class)
    public void save(String tail, String name, String pref, Long orderId) {
        String t = tail == null ? "" : tail.trim();
        if (!t.matches("\\d{4}")) {
            throw exception(CUSTOMER_TAIL_INVALID);
        }
        String n = name == null ? "" : name.trim();
        String p = pref == null ? "" : pref.trim();
        if (n.length() > 32 || p.length() > 60) {
            throw exception(CUSTOMER_NOTE_TOO_LONG);
        }
        Long me = SecurityFrameworkUtils.getLoginUserId();
        BarCustomerNoteDO old = noteMapper.selectOne(BarCustomerNoteDO::getTail, t);
        if (old == null) {
            BarCustomerNoteDO note = new BarCustomerNoteDO();
            note.setTail(t);
            note.setName(n);
            note.setPref(p);
            note.setNotedBy(me);
            try {
                noteMapper.insert(note);
            } catch (DuplicateKeyException e) {
                old = noteMapper.selectOne(BarCustomerNoteDO::getTail, t);
            }
        }
        if (old != null) {
            noteMapper.update(null, new LambdaUpdateWrapper<BarCustomerNoteDO>().eq(BarCustomerNoteDO::getId, old.getId())
                    .set(BarCustomerNoteDO::getName, n.isEmpty() ? old.getName() : n)
                    .set(BarCustomerNoteDO::getPref, p)
                    .set(BarCustomerNoteDO::getNotedBy, me));
        }
        if (orderId != null) {
            // 只填还开着、还没填过熟客的单（已经填了别的尾号的不改）
            orderMapper.update(null, new LambdaUpdateWrapper<BarOrderDO>()
                    .eq(BarOrderDO::getId, orderId).eq(BarOrderDO::getStatus, BarOrderDO.STATUS_OPEN).isNull(BarOrderDO::getCustomerTail)
                    .set(BarOrderDO::getCustomerTail, t)
                    .set(!n.isEmpty(), BarOrderDO::getCustomerName, n));
        }
    }

}
