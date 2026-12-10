package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;

/**
 * 一张单上的合计变了（加单、退单、赠送、并台）之后，有东西要跟着重算的，实现这个接口。
 * 核心只管喊一声"合计变了"，不认识听的人是谁；现在听的只有预设优惠（按分类打的折、满减，合计一变就得重算）。
 */
public interface BarTotalChangedHook {

    /**
     * 调用时这张单已经锁住，order 里的合计是改完之后的。
     * 要是改了这张单上的折扣、减免，除了写进数据库，还要把 order 里对应的字段一起改掉，后面的人接着用。
     */
    void onTotalChanged(BarOrderDO order);

}
