package cn.iocoder.yudao.module.bar.enums;

/**
 * 给 @PreAuthorize 用的几道门。
 *
 * - OWNER：只有店主（底座里叫 tenant_admin）和平台管理员（super_admin）。门店设置、改备用金、提成规则、房租工资这些。
 * - ADMIN：店主，或者岗位开了"后台管理"的人。酒单、桌台、员工和岗位（给别人开的权限不能超过自己，由 BarPermService.within 管）。
 *
 * 平台带 visit-tenant-id 进店时，这几道门都放行（只能看：改的请求在 BarVisitGuard 就被拦下了）。
 * 别的权限（退单、赠送、看营业数……）不走这里，走 BarPermService 的 requireXxx。
 */
public interface BarRoles {

    /** 只有店主（和平台管理员） */
    String OWNER = "@ss.hasAnyRoles('tenant_admin', 'super_admin')";

    /** 店主，或者岗位开了"后台管理"的人 */
    String ADMIN = "@barPermService.canAdmin()";

}
