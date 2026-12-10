package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.module.bar.dal.dataobject.BarShiftDO;

/**
 * 增值模块往交班单里加一块，实现这个接口。现在只有存酒（存了几瓶、取了几次，逐条记录）。
 *
 * 核心不认识模块的数据：交班单里只有通用的 {@link BarShiftDO.Part}（标题、几个格子、逐条记录），
 * 模块自己决定填什么。照 BarTotalChangedHook 的写法，交班单用到的时候才去找有哪些实现，
 * 启动时不接好，核心和模块之间不会绕成一个圈；关掉一个模块，交班单照样能算。
 */
public interface BarShiftReportHook {

    /**
     * 交班单算到最后调用（进行中的班现算、交班那一刻存下来，都会调）。
     * 往 report.getParts() 里加一块；这一班跟自己无关（比如这一班没有存取酒的记录），就什么都不做。
     * 填不填看这一班有没有自己的记录，不看这家店现在开没开这个模块：模块关掉以后发生的事
     * （比如存酒关了以后客人照样来取酒）也要记在交班单上。
     * 不要改 report 里别的数。
     */
    void fill(BarShiftDO shift, BarShiftDO.Report report);

}
