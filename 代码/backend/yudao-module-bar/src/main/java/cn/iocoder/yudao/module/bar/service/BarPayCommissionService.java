package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.bar.dal.dataobject.BarShopSettingDO;
import cn.iocoder.yudao.module.bar.dal.mysql.BarShopSettingMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.PAY_COMMISSION_INVALID;

/**
 * 0.9.3 门店"支付方式计提"六个开关（交接单 0.9.3 #12）：微信、支付宝、现金、团购、会员本金、会员赠送，各自计不计提。
 * 存在门店设置那一行的 pay_commission_json 上；没存过就是默认（会员本金、会员赠送不计提，别的计提，见 BarEffectivePerf.Rules.DEFAULT）。
 *
 * - 只有店主能改（接口挂 BarRoles.OWNER）。
 * - 改了只管之后结清的单：结清那一刻把当时的开关抄进结清记录（BarSettleService），以前结清的单按它自己抄下的算，一分不动。
 * - 保存只写这一栏（LambdaUpdateWrapper），不拿整行 updateById（门店设置那一行有别的栏是"空也写"的，会被冲掉）。
 * - 防连点：保存同一组开关是幂等的（写多少次结果都一样），requestId 只是收下、不另记。
 */
@Service
public class BarPayCommissionService {

    @Resource
    private BarShopSettingMapper settingMapper;
    @Resource
    private BarPayMethodService payMethodService;

    /** 这家店现在的开关。1.3.0 Slice 3 起以 bar_pay_method 为真相源（自动懒初始化并无损迁移历史 pay_commission_json） */
    public BarEffectivePerf.Rules current() {
        return payMethodService.currentLegacyRules();
    }

    /** 店主保存六个开关。六项都要给（true / false），少一项报错。权限由接口管（只有店主）；同步更新 bar_pay_method 与历史列 */
    public BarEffectivePerf.Rules save(Boolean wx, Boolean ali, Boolean cash, Boolean groupon, Boolean memberPrincipal, Boolean memberGift) {
        if (wx == null || ali == null || cash == null || groupon == null || memberPrincipal == null || memberGift == null) {
            throw exception(PAY_COMMISSION_INVALID);
        }
        BarEffectivePerf.Rules rules = new BarEffectivePerf.Rules(wx, ali, cash, groupon, memberPrincipal, memberGift);
        BarShopSettingDO row = ensureRow();
        settingMapper.update(null, new LambdaUpdateWrapper<BarShopSettingDO>()
                .eq(BarShopSettingDO::getId, row.getId())
                .set(BarShopSettingDO::getPayCommissionJson, rules.toJson()));
        payMethodService.syncFromLegacyRules(rules);
        return rules;
    }

    /** 门店设置那一行，没有就插一行默认的（跟 BarShopSettingService 一样的插法） */
    private BarShopSettingDO ensureRow() {
        BarShopSettingDO row = settingMapper.selectOne(new LambdaQueryWrapperX<BarShopSettingDO>());
        if (row != null) {
            return row;
        }
        BarShopSettingDO created = new BarShopSettingDO();
        created.setFloatAmount(0);
        created.setPositionsSeeded(false);
        created.setAutoClearAfterPay(false);
        try {
            settingMapper.insert(created);
            return created;
        } catch (DuplicateKeyException e) {
            return settingMapper.selectOne(new LambdaQueryWrapperX<BarShopSettingDO>().last("FOR SHARE"));
        }
    }
}
