package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarCreditSignerDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarCreditSignerMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 常用签单人白名单（0.6.7，"更多 → 门店管理"里维护）。
 *
 * 只是签单挂账时"快捷点选的名单"，不碰签单本身：
 * - 签单接口（/bar/pay/credit-sign）照旧收界面传来的名字，不来这里核对"在不在名单里"，手打别的名字照样能签；
 * - 删名单里的人不动任何签单记录（签单记录上的名字是当时抄下来的字）；
 * - 签单没回款那一套（credit_pending）一个字不改。
 *
 * 规矩：名字去掉首尾空格以后 1 到 16 个字；同一家店不重名；一家店最多 50 个；按添加的先后列。
 * 加、删要"后台管理"（接口上拦）；读店里人人能读（跟 /bar/pay/credit-signers 一样）。
 * 只看本店：底座自动加店铺编号，别家店的编号查不到、删不到。
 *
 * 不重名靠数据库的唯一索引（店铺 + 名字 + active_key）兜底：在用的一行 active_key 是 0；
 * 删的时候先把 active_key 改成自己的编号再标删除，所以删了以后同一个名字还能再加。
 * 最多 50 个：加之前先锁住这家店现有的几行再数（两个人同时加，后一个等前一个做完再数）。
 */
@Service
public class BarCreditSignerService {

    /** 一家店最多几个 */
    public static final int MAX_COUNT = 50;
    /** 名字最多几个字 */
    public static final int NAME_MAX = 16;

    @Resource
    private BarCreditSignerMapper signerMapper;

    /** 这家店的名单，按添加的先后 */
    public List<BarCreditSignerDO> list() {
        return signerMapper.selectList(new LambdaQueryWrapperX<BarCreditSignerDO>().orderByAsc(BarCreditSignerDO::getId));
    }

    /** 加一个人，回编号 */
    @Transactional(rollbackFor = Exception.class)
    public Long create(String name) {
        String n = name == null ? "" : name.trim();
        int len = n.codePointCount(0, n.length());
        if (len < 1 || len > NAME_MAX) {
            throw exception(CREDIT_SIGNER_NAME_INVALID);
        }
        // 先锁住这家店现有的几行（这次操作在数据库里做的第一件事），再查重、数个数
        List<BarCreditSignerDO> all = signerMapper.selectList(new LambdaQueryWrapperX<BarCreditSignerDO>().last("FOR UPDATE"));
        if (all.stream().anyMatch(s -> n.equals(s.getName()))) {
            throw exception(CREDIT_SIGNER_DUPLICATE, n);
        }
        if (all.size() >= MAX_COUNT) {
            throw exception(CREDIT_SIGNER_TOO_MANY);
        }
        BarCreditSignerDO row = new BarCreditSignerDO();
        row.setName(n);
        row.setActiveKey(0L);
        try {
            signerMapper.insert(row);
        } catch (DuplicateKeyException e) {
            // 数据库按不分大小写比名字（"Tom"和"tom"算同一个），上面按原样比没拦住的在这里拦住
            throw exception(CREDIT_SIGNER_DUPLICATE, n);
        }
        return row.getId();
    }

    /** 从名单里删一个人。别家店的编号、已经删了的：当不存在 */
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        BarCreditSignerDO row = id == null ? null : signerMapper.selectOne(new LambdaQueryWrapperX<BarCreditSignerDO>()
                .eq(BarCreditSignerDO::getId, id).last("FOR UPDATE"));
        if (row == null) {
            throw exception(CREDIT_SIGNER_NOT_EXISTS);
        }
        // 先让出名字，再标删除
        signerMapper.update(null, new LambdaUpdateWrapper<BarCreditSignerDO>()
                .eq(BarCreditSignerDO::getId, id).set(BarCreditSignerDO::getActiveKey, id));
        signerMapper.deleteById(id);
    }

}
