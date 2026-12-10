package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.datapermission.core.util.DataPermissionUtils;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.service.user.AdminUserService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

/**
 * 取同一家店里某个员工的名字，给单上显示"谁开的台、谁点的、谁收的钱"用。
 *
 * 底座默认不让普通店员看其他员工的资料（按部门划范围）。但单上的名字店里人人都该看得到，
 * 所以这里只放开"名字"这一样，而且仍然只能取到本店的人：别家店的员工照样取不到。
 *
 * 客人自己扫码点的酒没有点单人，业绩、提成、出品里记在 0 号（{@link BarShareService#SELF_ORDER}）名下，
 * 这里给它的名字是"客人自助"（整改 D，原来各处各写"扫码点单"）：工作台、交班单、业绩排行、提成表、出品都从这里取，叫法一致。
 */
@Service
public class BarStaffNameService {

    /** 客人自己扫码点的那一行叫什么 */
    public static final String SELF_ORDER_NAME = "客人自助";

    @Resource
    private AdminUserService userService;

    public String getNickname(Long userId) {
        if (userId == null) {
            return "";
        }
        if (userId == BarShareService.SELF_ORDER) {
            return SELF_ORDER_NAME;
        }
        AdminUserDO[] holder = new AdminUserDO[1];
        DataPermissionUtils.executeIgnore(() -> holder[0] = userService.getUser(userId));
        return holder[0] != null ? holder[0].getNickname() : "";
    }

}
