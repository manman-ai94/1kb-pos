package cn.iocoder.yudao.module.bar.framework;

import cn.iocoder.yudao.framework.common.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;

/**
 * 关掉底座里绕开我们规矩的接口。挂在哪几个路径上、各报什么错见 BarWebConfig，进来的一律报错，谁调都一样（平台也关，Claude 定）。
 *
 * 现在关了这几样：
 * 1. 导入用户（/admin-api/system/user/import，AdminUserServiceImpl.importUserList），报"不支持批量导入账号"。
 *    它不走 createUser，直接插表：既不查账号名在所有店里重不重复，也不查名额；开了"允许更新"还能把停用的人改回启用。
 *    我们的界面用不到它，原来建店用的"普通套餐"里却有这一项权限，所以关掉（2026-12-01 起店用"店铺"套餐、没有这一项了，
 *    这里照样关着：平台也不用它）。放在拦截器上而不切服务，是为了在解析上传的表格之前就拦下。
 *    平台以后要批量导入账号，先把这一条去掉，并补上重名和名额的检查（见 BarAccountRules）。
 * 2. 自助注册（/admin-api/system/auth/register，收尾时关），报"不支持自己注册账号"。
 *    它不用登录：往请求头 tenant-id 指的那家店里建一个账号、直接回登录凭证，外面的人就成了这家店没分岗位的员工
 *    （能开台点单、收现金、沽清……），还占在职名额。管它的开关是全平台共用的系统参数 system.user.register-enabled，
 *    底座出厂就是开着的，不能靠库里那个开关。员工账号由店主、管后台的人在员工页里建，我们的登录页只调 /bar/auth/login。
 *    BarAccountRules 在底座建注册账号之前也一律拒（兜一道，不管网址怎么写）。
 * 3. 短信登录、发短信验证码、短信找回密码（/admin-api/system/auth/sms-login、send-sms-code、reset-password，收尾时关），
 *    报"不支持短信登录和短信找回密码"。三个都不用登录；底座发码是先把码存进库再去发，短信发没发出去，码都能拿来用，
 *    验证码配置又曾经写死成 9999：知道一个账号的手机号就能登成他、改掉他的密码。我们的两个登录页都只有账号和密码。
 *    以后真要做短信登录、忘记密码，接上正式的短信渠道、换成随机码（application.yaml 的 yudao.sms-code）再放开。
 *
 * 以后发现别的绕开规矩的底座接口，加在这里（BarWebConfig 里多挂一个路径，配一个错误码）。
 */
public class BarBaseApiGuard implements HandlerInterceptor {

    /** 进来的请求一律报这个错 */
    private final ErrorCode error;

    public BarBaseApiGuard(ErrorCode error) {
        this.error = error;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        throw exception(error);
    }

}
