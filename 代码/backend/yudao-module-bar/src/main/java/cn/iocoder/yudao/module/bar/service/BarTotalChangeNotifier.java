package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.module.bar.dal.dataobject.BarOrderDO;
import jakarta.annotation.Resource;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Service;

/**
 * 单上的合计变了，喊一声给要跟着重算的模块听（见 BarTotalChangedHook）。
 * 听的人是用到的时候才去找的，不是启动时就接好的：这样核心和模块之间不会绕成一个圈。
 */
@Service
public class BarTotalChangeNotifier {

    @Resource
    private ApplicationContext applicationContext;

    /** 调用前这张单必须已经锁住，order 里的合计是改完之后的 */
    public void changed(BarOrderDO order) {
        applicationContext.getBeansOfType(BarTotalChangedHook.class).values().forEach(hook -> hook.onTotalChanged(order));
    }

}
