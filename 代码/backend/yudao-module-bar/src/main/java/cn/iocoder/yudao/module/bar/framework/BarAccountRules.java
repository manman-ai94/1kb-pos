package cn.iocoder.yudao.module.bar.framework;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.framework.datapermission.core.util.DataPermissionUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.system.controller.admin.tenant.vo.tenant.TenantSaveReqVO;
import cn.iocoder.yudao.module.system.controller.admin.user.vo.user.UserSaveReqVO;
import cn.iocoder.yudao.module.system.dal.dataobject.tenant.TenantDO;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.dal.mysql.tenant.TenantMapper;
import cn.iocoder.yudao.module.system.dal.mysql.user.AdminUserMapper;
import cn.iocoder.yudao.module.system.service.tenant.handler.TenantInfoHandler;
import jakarta.annotation.Resource;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.springframework.stereotype.Component;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.ACCOUNT_REGISTER_OFF;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.STAFF_QUOTA_FULL;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.STAFF_USERNAME_TAKEN;

/**
 * 账号的两条规矩，挂在底座的方法上：
 * 1. 账号名在所有店里都不能重复（登录只填账号和密码，要靠账号名认出是哪家店）。
 *    停用的、已删掉的店里的账号也占着名字（Claude 定，宁可严）；底座的"删除账号"是打标记，删掉的不算。
 *    数据库的排序规则不分大小写，XiaoZhou 和 xiaozhou 算重名，跟底座登录时的查法一致。
 * 2. 停用的账号不占名额：一家店最多几个账号（底座里的 accountCount）只数在职的。
 *
 * 为什么用切面、不改底座：店主账号是平台建店时底座的 TenantServiceImpl.createTenant 里顺手建的；
 * 员工页之外还有底座自己的建账号、改账号、启用停用接口，这些都不经过我们的代码（原来建店用的"普通套餐"里有这几项权限；
 * 2026-12-01 简报小事 8 起店用"店铺"套餐，一个底座菜单都没有，店主调这些接口底座就报"没有该操作权限"。
 * 这里照样留着兜底：平台自己的账号、哪天建在了带这些权限的套餐上的店，照样管得住，tests/fix-b-account 用"普通套餐"的店守着）。
 * 按规矩不改底座的业务代码，就在这里用 Spring 的切面在底座的方法前后加检查。底座的服务都是从别的类注入进来调用的
 * （TenantServiceImpl 调 userService.createUser、AdminUserServiceImpl 调 tenantService.handleTenantInfo、
 * 我们的 BarStaffService 调 userService），所以都会经过这里。
 *
 * 切了六处：
 * - TenantService.createTenant 之前：店主的账号名有人用了就不建（在建店之前就拦，店、角色都还没建）。
 * - AdminUserService.createUser 之前：同上。管住员工页、底座的建用户接口、建店时建店主这三条路。
 * - AdminUserService.updateUser 之前：账号名改成别人在用的（不算他自己）就不改。底座的用户管理能改账号名，员工页不能。
 * - AdminUserService.registerUser 之前：一律拒（收尾时改）。底座的自助注册不用登录，管它的开关是全平台共用的系统参数
 *   system.user.register-enabled，底座出厂就是开着的（原来这里以为"默认关着"，不对）。网址上已经由 BarBaseApiGuard 关掉，
 *   这里再兜一道：不管网址怎么写、库里那个开关是什么，都建不出注册的账号。
 * - AdminUserService.updateUserStatus 之前：要启用的这个人现在是停用的，按这家店的在职账号数查名额，满了就不让启用。
 *   底座原来启用时不查名额，因为以前停用的也占名额、启用不改变总数；停用的不占名额以后，启用就会多占一个，所以要查。
 *   员工页的启用、底座的 /system/user/update-status 都走这里。
 * - TenantService.handleTenantInfo 外面包一层：把交给底座名额检查的那家店抄一份，上限加上这家店已停用的账号数，
 *   再交给底座原来的检查。底座的检查是"这家店的账号总数（含停用的）≥ 上限就不让建"，
 *   上限加上停用的个数以后，就等于"在职的 ≥ 上限才不让建"，也就是停用的不占名额。
 *   能这样包，是因为底座里 handleTenantInfo 只在两处用：AdminUserServiceImpl 的 createUser 和 registerUser，
 *   都是"账号数到了上限就不让建"。以后换底座版本，这几处要再查一遍（tests/fix-b-account 是守门的测试）。
 *
 * 数账号一律在 DataPermissionUtils.executeIgnore 里数：没有底座角色的账号（比如店长）数据范围只有他自己，不绕开就只数得到自己。
 * 底座的"导入用户"不走 createUser、直接插表，绕开了这两条，已经在 BarBaseApiGuard 里关掉了。
 * 先查后建，没加锁：同一瞬间两家店建同一个名字、同一家店同时加两个人，理论上都可能多出一个（不加全平台的唯一索引：那要改底座的表）。
 */
@Aspect
@Component
public class BarAccountRules {

    @Resource
    private AdminUserMapper userMapper;
    /** 不注入 TenantService：它自己被这里切着，注入它容易在启动时绕成圈 */
    @Resource
    private TenantMapper tenantMapper;

    @Before("execution(* cn.iocoder.yudao.module.system.service.tenant.TenantService.createTenant(..))")
    public void beforeCreateTenant(JoinPoint jp) {
        if (jp.getArgs().length > 0 && jp.getArgs()[0] instanceof TenantSaveReqVO reqVO) {
            requireUsernameFree(reqVO.getUsername(), null);
        }
    }

    @Before("execution(* cn.iocoder.yudao.module.system.service.user.AdminUserService.createUser(..))")
    public void beforeCreateUser(JoinPoint jp) {
        if (jp.getArgs().length > 0 && jp.getArgs()[0] instanceof UserSaveReqVO reqVO) {
            requireUsernameFree(reqVO.getUsername(), null);
        }
    }

    @Before("execution(* cn.iocoder.yudao.module.system.service.user.AdminUserService.updateUser(..))")
    public void beforeUpdateUser(JoinPoint jp) {
        if (jp.getArgs().length > 0 && jp.getArgs()[0] instanceof UserSaveReqVO reqVO) {
            requireUsernameFree(reqVO.getUsername(), reqVO.getId());
        }
    }

    @Before("execution(* cn.iocoder.yudao.module.system.service.user.AdminUserService.registerUser(..))")
    public void beforeRegisterUser(JoinPoint jp) {
        throw exception(ACCOUNT_REGISTER_OFF);
    }

    @Before("execution(* cn.iocoder.yudao.module.system.service.user.AdminUserService.updateUserStatus(..))")
    public void beforeUpdateUserStatus(JoinPoint jp) {
        Object[] args = jp.getArgs();
        if (args.length < 2 || !(args[0] instanceof Long userId) || !CommonStatusEnum.ENABLE.getStatus().equals(args[1])) {
            return;
        }
        Long tenantId = TenantContextHolder.getTenantId();
        if (tenantId == null || TenantContextHolder.isIgnore()) {
            return;
        }
        // 底座的查询只看本店：别家店的人这里查不到，交给底座自己报"用户不存在"
        AdminUserDO user = DataPermissionUtils.executeIgnore(() -> userMapper.selectById(userId));
        if (user == null || CommonStatusEnum.ENABLE.getStatus().equals(user.getStatus())) {
            return;
        }
        TenantDO tenant = tenantMapper.selectById(tenantId);
        if (tenant == null || tenant.getAccountCount() == null) {
            return;
        }
        if (countByStatus(CommonStatusEnum.ENABLE.getStatus()) >= tenant.getAccountCount()) {
            throw exception(STAFF_QUOTA_FULL, tenant.getAccountCount());
        }
    }

    @Around("execution(* cn.iocoder.yudao.module.system.service.tenant.TenantService.handleTenantInfo(..))")
    public Object aroundHandleTenantInfo(ProceedingJoinPoint pjp) throws Throwable {
        Object[] args = pjp.getArgs();
        if (args.length == 0 || !(args[0] instanceof TenantInfoHandler handler)) {
            return pjp.proceed();
        }
        TenantInfoHandler notCountingDisabled = tenant -> {
            if (tenant == null || tenant.getAccountCount() == null) {
                handler.handle(tenant);
                return;
            }
            long disabled = countByStatus(CommonStatusEnum.DISABLE.getStatus());
            TenantDO copy = BeanUtils.toBean(tenant, TenantDO.class);
            copy.setAccountCount((int) Math.min(Integer.MAX_VALUE, tenant.getAccountCount() + disabled));
            handler.handle(copy);
        };
        return pjp.proceed(new Object[]{notCountingDisabled});
    }

    /** 账号名在所有店里有没有人用（selfId 是改账号名时他自己，不算）。有就报 STAFF_USERNAME_TAKEN */
    private void requireUsernameFree(String username, Long selfId) {
        String name = StrUtil.trim(username);
        if (StrUtil.isBlank(name)) {
            return;
        }
        Long taken = TenantUtils.executeIgnore(() -> DataPermissionUtils.executeIgnore(() ->
                userMapper.selectCount(new LambdaQueryWrapperX<AdminUserDO>()
                        .eq(AdminUserDO::getUsername, name)
                        .neIfPresent(AdminUserDO::getId, selfId))));
        if (taken != null && taken > 0) {
            throw exception(STAFF_USERNAME_TAKEN);
        }
    }

    /** 这次请求的店里，某个状态的账号有几个（不受数据范围限制） */
    private long countByStatus(Integer status) {
        Long count = DataPermissionUtils.executeIgnore(() -> userMapper.selectCount(AdminUserDO::getStatus, status));
        return count == null ? 0 : count;
    }

}
