package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarMemberPresetDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarMemberPresetMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 会员充卡的快捷档位（0.6.6，"更多 → 门店管理 → 提成与充卡档"）。
 *
 * 只是充值面板上的快捷按钮：点一下把本金、赠送填好。不碰充值本身怎么算钱：
 * 充值接口（/bar/member/topup）照旧收界面传来的本金和赠送，不来这里核对"是不是某一档"（手填别的数照样能充）。
 *
 * - 一家店 1 到 6 档；每档本金 1 元到 10 万元、赠送 0 到 10 万元（跟充值接口收的范围一样，免得存下一档点了却充不进去）；
 *   同一家店本金不重复。单位都是分。
 * - 从没存过的店：回默认四档（200、500、1000、2000 元，都不送），不往库里插行。
 * - 保存是整表替换，只有店主能存（接口上拦）：先锁住这家店现有的几行，标成删除，再插新的。
 *   两个人同时存：有老行的，后来的等前一个做完再替换；一行都没有的（第一次存）会互相卡住，
 *   数据库挑一个回滚，接口上的死锁重做（BarRetryOnDeadlock）再来一遍。所以一家店不会多出档位来。
 * - 读：能经手现金的人（跟看会员卡同一个口径，接口上拦），按本金从小到大。
 * - 只看本店：底座自动加店铺编号，别家店读不到、改不到。
 * - 0.6.7 每档多一个短标（tag，"最划算"这种）：最多 6 个字，可以没有（读出来是空串）；默认四档都没有。
 */
@Service
public class BarMemberPresetService {

    /** 一家店最多几档 */
    public static final int MAX_COUNT = 6;
    /** 本金最少 1 元、本金和赠送最多 10 万元，单位：分（跟 BarMemberService 充值收的范围一样） */
    private static final int MIN_PRINCIPAL = 100;
    private static final int MAX_AMOUNT = 10_000_000;
    /** 从没存过时的默认四档本金，单位：分；都不送 */
    private static final int[] DEFAULT_PRINCIPALS = {20000, 50000, 100000, 200000};

    @Resource
    private BarMemberPresetMapper presetMapper;

    /** 短标最多几个字 */
    public static final int TAG_MAX = 6;

    /** 一档：本金、赠送，单位：分；短标没有是空串 */
    public record Preset(int principal, int gift, String tag) {
        public Preset(int principal, int gift) {
            this(principal, gift, "");
        }
    }

    /** 这家店的档位，按本金从小到大。从没存过回默认四档 */
    public List<Preset> list() {
        List<BarMemberPresetDO> rows = presetMapper.selectList(new LambdaQueryWrapperX<BarMemberPresetDO>()
                .orderByAsc(BarMemberPresetDO::getPrincipal).orderByAsc(BarMemberPresetDO::getId));
        List<Preset> list = new ArrayList<>();
        if (rows.isEmpty()) {
            for (int principal : DEFAULT_PRINCIPALS) {
                list.add(new Preset(principal, 0));
            }
            return list;
        }
        for (BarMemberPresetDO row : rows) {
            list.add(new Preset(row.getPrincipal(), row.getGift(), row.getTag() == null ? "" : row.getTag()));
        }
        return list;
    }

    /** 整表替换成这几档。presets 里的本金、赠送可以是空（当成不对，报错） */
    @Transactional(rollbackFor = Exception.class)
    public void save(List<Preset> presets) {
        if (presets == null || presets.isEmpty() || presets.size() > MAX_COUNT) {
            throw exception(MEMBER_PRESET_COUNT_INVALID);
        }
        Set<Integer> seen = new HashSet<>();
        for (Preset p : presets) {
            if (p.principal() < MIN_PRINCIPAL || p.principal() > MAX_AMOUNT || p.gift() < 0 || p.gift() > MAX_AMOUNT) {
                throw exception(MEMBER_PRESET_AMOUNT_INVALID);
            }
            if (!seen.add(p.principal())) {
                throw exception(MEMBER_PRESET_DUPLICATE);
            }
            // 短标按"字"数（一个表情也算一个字），去掉首尾空格以后最多 6 个
            String tag = p.tag() == null ? "" : p.tag().trim();
            if (tag.codePointCount(0, tag.length()) > TAG_MAX) {
                throw exception(MEMBER_PRESET_TAG_TOO_LONG);
            }
        }
        // 先锁住这家店现有的几行（这次操作在数据库里做的第一件事），再整表替换
        List<BarMemberPresetDO> old = presetMapper.selectList(new LambdaQueryWrapperX<BarMemberPresetDO>().last("FOR UPDATE"));
        if (!old.isEmpty()) {
            presetMapper.deleteByIds(old.stream().map(BarMemberPresetDO::getId).toList());
        }
        List<Preset> sorted = new ArrayList<>(presets);
        sorted.sort(Comparator.comparingInt(Preset::principal));
        for (Preset p : sorted) {
            BarMemberPresetDO row = new BarMemberPresetDO();
            row.setPrincipal(p.principal());
            row.setGift(p.gift());
            String tag = p.tag() == null ? "" : p.tag().trim();
            row.setTag(tag.isEmpty() ? null : tag);
            presetMapper.insert(row);
        }
    }

}
