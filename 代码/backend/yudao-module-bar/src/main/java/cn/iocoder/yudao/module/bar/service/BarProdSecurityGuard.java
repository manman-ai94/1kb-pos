package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.common.enums.UserTypeEnum;
import cn.iocoder.yudao.framework.datapermission.core.util.DataPermissionUtils;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.bar.service.paychannel.BarPayChannelMock;
import cn.iocoder.yudao.module.bar.service.sms.BarSmsGateway;
import cn.iocoder.yudao.module.system.dal.dataobject.oauth2.OAuth2AccessTokenDO;
import cn.iocoder.yudao.module.system.dal.dataobject.user.AdminUserDO;
import cn.iocoder.yudao.module.system.dal.mysql.oauth2.OAuth2AccessTokenMapper;
import cn.iocoder.yudao.module.system.dal.mysql.user.AdminUserMapper;
import cn.iocoder.yudao.module.system.service.oauth2.OAuth2TokenService;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import jakarta.annotation.Resource;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 1.0.0 Batch 1：生产上线安全自检（Fail-Fast 闸门）+ 底座默认账号一键清退（同步清理 DB + Redis OAuth2 Token）。
 */
@Slf4j
@Component
public class BarProdSecurityGuard implements ApplicationRunner {

    public static final List<String> DEFAULT_DEMO_USERNAMES = List.of(
            "yudao", "yuanma", "test", "test01", "admin1",
            "admin107", "admin108", "admin109", "admin110",
            "a00001", "aoteman001", "hrmteam");

    @Value("${bar.fake-pay:false}")
    private boolean fakePay;

    @Value("${bar.sms.mock-enabled:false}")
    private boolean smsMockEnabled;

    @Value("${bar.sms.cashier-demo-mock:${bar.fake-pay:false}}")
    private boolean smsCashierDemoMock;

    @Value("${BARPOS_PAY_CHANNEL:mock}")
    private String payChannel;

    @Value("${BARPOS_SENSITIVE_AES_KEY:}")
    private String sensitiveAesKey;

    @Value("${BARPOS_DB_PASSWORD:}")
    private String dbPassword;

    @Value("${BARPOS_REDIS_PASSWORD:}")
    private String redisPassword;

    @Value("${SBA_PASSWORD:}")
    private String sbaPassword;

    @Resource
    private Environment environment;
    @Resource
    private AdminUserMapper userMapper;
    @Resource
    private OAuth2AccessTokenMapper oauth2AccessTokenMapper;
    @Resource
    private OAuth2TokenService oauth2TokenService;
    @Resource
    private PasswordEncoder passwordEncoder;
    @Resource
    private JdbcTemplate jdbcTemplate;
    @Resource
    private BarSmsGateway smsGateway;
    @Lazy
    @Resource
    private BarPrinterService printerService;
    @Lazy
    @Resource
    private BarPayChannelRouteService payChannelRouteService;

    /** 1.3.1 L3 加固：严格判定是否为生产环境（空 profile 或含任意非 local/tiyan 的组合 profile 如 local,prod 一律按生产严管） */
    boolean isProdProfile() {
        String[] active = environment.getActiveProfiles();
        if (active.length == 0) {
            return true;
        }
        for (String p : active) {
            String trimmed = p == null ? "" : p.trim();
            if (!"local".equals(trimmed) && !"tiyan".equals(trimmed)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void run(ApplicationArguments args) {
        Report r = selfCheck();
        boolean isProd = isProdProfile();
        if (isProd) {
            if (!r.isPassed()) {
                log.error("==================== [生产上线安全自检不通过，拒绝启动] ====================");
                r.getFailures().forEach(f -> log.error("  - {}", f));
                throw new IllegalStateException("生产安全自检不通过，拒绝启动：" + String.join("；", r.getFailures()));
            }
            log.info("==================== [生产上线安全自检全部通过] ====================");
            if (r.getWarnings() != null && !r.getWarnings().isEmpty()) {
                log.warn("[安全自检运行告警({})] {}", r.getWarnings().size(), String.join("；", r.getWarnings()));
            }
        } else if (!r.isPassed()) {
            log.info("[安全自检提示 · 非生产环境放行] 待生产上锁项({})：{}", r.getFailures().size(), String.join("；", r.getFailures()));
        }
    }

    public Report selfCheck() {
        Report r = new Report();
        boolean isProd = isProdProfile();
        r.setProdProfile(isProd);
        r.setFakePay(fakePay);
        r.setSmsMockEnabled(smsMockEnabled || smsCashierDemoMock);
        String rawCh = payChannel == null ? "" : payChannel.trim().toLowerCase();
        String effectiveCh = payChannelRouteService != null ? payChannelRouteService.globalChannelCode() : (rawCh.isEmpty() ? BarPayChannelMock.CODE : rawCh);
        r.setPayChannel(effectiveCh);
        List<String> fails = new ArrayList<>();
        List<String> warns = new ArrayList<>();
        if (fakePay) {
            fails.add("BAR_FAKE_PAY(bar.fake-pay) 处于开启状态，生产环境严禁开启模拟到账");
        }
        if (smsMockEnabled) {
            fails.add("bar.sms.mock-enabled 处于开启状态，生产环境严禁下发模拟短信码");
        }
        if (smsCashierDemoMock) {
            fails.add("bar.sms.cashier-demo-mock 处于开启状态，生产环境严禁开启收银演示模拟短信码");
        }
        if (rawCh.isEmpty() || isPlaceholderValue(rawCh)) {
            fails.add("BARPOS_PAY_CHANNEL 为空或仍为模板占位符，生产环境必须显式配置真实支付通道码");
        } else if (BarPayChannelMock.CODE.equals(effectiveCh) || "mock_backup".equals(effectiveCh)) {
            fails.add("BARPOS_PAY_CHANNEL 当前为 " + effectiveCh + "，生产环境必须切到真实支付通道");
        } else if (payChannelRouteService != null && payChannelRouteService.findChannel(effectiveCh) == null) {
            fails.add("BARPOS_PAY_CHANNEL=" + effectiveCh + " 对应通道实现不存在，请检查支付通道编码");
        }
        try {
            Integer mockRouteCnt = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM bar_pay_merchant_route r "
                            + "INNER JOIN system_tenant t ON t.id = r.tenant_id AND t.deleted = 0 AND t.status = 0 "
                            + "WHERE r.deleted = 0 AND r.status = 1 AND r.channel_code IN ('mock', 'mock_backup')",
                    Integer.class);
            if (mockRouteCnt != null && mockRouteCnt > 0) {
                fails.add("存在 " + mockRouteCnt + " 条启用中的模拟支付路由（bar_pay_merchant_route=mock），生产上线前必须停用或切换真通道");
            }
        } catch (Exception e) {
            log.warn("[安全自检] 查询 bar_pay_merchant_route 失败：{}", e.getMessage());
            if (isProd) {
                fails.add("查询门店支付路由表失败，生产启动自检拒绝放行");
            }
        }
        List<Long> builtInTenants = resolveBuiltInAndDemoTenantIds();
        List<String> activeDemos = builtInTenants.isEmpty() ? List.of() : TenantUtils.executeIgnore(() -> DataPermissionUtils.executeIgnore(() ->
                userMapper.selectList(new LambdaQueryWrapperX<AdminUserDO>()
                        .in(AdminUserDO::getTenantId, builtInTenants)
                        .in(AdminUserDO::getUsername, DEFAULT_DEMO_USERNAMES)
                        .eq(AdminUserDO::getStatus, CommonStatusEnum.ENABLE.getStatus()))
                        .stream().map(AdminUserDO::getUsername).distinct().toList()));
        r.setActiveDefaultAccounts(activeDemos);
        if (!activeDemos.isEmpty()) {
            fails.add("底座默认演示账号未停用：" + String.join("、", activeDemos));
        }
        boolean adminDefaultPwd = Boolean.TRUE.equals(TenantUtils.executeIgnore(() -> DataPermissionUtils.executeIgnore(() -> {
            AdminUserDO admin = userMapper.selectOne(new LambdaQueryWrapperX<AdminUserDO>()
                    .eq(AdminUserDO::getUsername, "admin")
                    .eq(AdminUserDO::getTenantId, 1L)
                    .last("LIMIT 1"));
            return admin != null && admin.getPassword() != null && passwordEncoder.matches("admin123", admin.getPassword());
        })));
        r.setAdminUsingDefaultPassword(adminDefaultPwd);
        if (adminDefaultPwd) {
            fails.add("平台管理员 admin 仍在使用芋道公开默认密码，请立即修改强密码");
        }
        boolean adminDefaultMobile = Boolean.TRUE.equals(TenantUtils.executeIgnore(() -> DataPermissionUtils.executeIgnore(() -> {
            AdminUserDO admin = userMapper.selectOne(new LambdaQueryWrapperX<AdminUserDO>()
                    .eq(AdminUserDO::getUsername, "admin")
                    .eq(AdminUserDO::getTenantId, 1L)
                    .last("LIMIT 1"));
            return admin != null && "18818260272".equals(admin.getMobile());
        })));
        if (adminDefaultMobile) {
            fails.add("平台管理员 admin 仍绑定芋道开源默认手机号 18818260272，请立即清空或更换");
        }
        // Fail-Closed（Helium P2-#18）：查询 infra_config 异常时，生产环境视为未通过
        boolean registerEnabled;
        try {
            Integer cnt = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM infra_config WHERE config_key = 'system.user.register-enabled' AND value <> 'false' AND deleted = 0",
                    Integer.class);
            registerEnabled = cnt != null && cnt > 0;
        } catch (Exception e) {
            log.warn("[安全自检] 查询 infra_config 失败：{}", e.getMessage());
            registerEnabled = isProd;
        }
        r.setBaseRegisterEnabled(registerEnabled);
        if (registerEnabled) {
            fails.add("底座系统参数 system.user.register-enabled 未关闭或校验失败（应设为 false）");
        }
        if (sensitiveAesKey == null || sensitiveAesKey.trim().length() < 32 || isPlaceholderValue(sensitiveAesKey)) {
            fails.add("BARPOS_SENSITIVE_AES_KEY 未配置独立强密钥或仍为模板占位符（生产环境敏感证照 AES-256-GCM 必须注入至少 32 位随机密钥）");
        }
        if (isPlaceholderValue(dbPassword) || isPlaceholderValue(redisPassword) || isPlaceholderValue(sbaPassword)) {
            fails.add("检测到数据库/Redis/监控口令仍使用模板占位符（REPLACE_WITH_/placeholder/change_me），请替换为独立随机强密码");
        }
        String smsProvider = smsGateway.activeProvider();
        boolean smsLive = smsGateway.isLiveConfigured();
        r.setSmsProvider(smsProvider);
        r.setSmsLiveConfigured(smsLive);
        if (!smsLive) {
            fails.add("真实验证码短信通道未就绪（当前 provider=" + smsProvider + "，生产环境须配置 BARPOS_SMS_PROVIDER=aliyun 或 tencent 及对应密钥、签名与默认验证码模板）");
        }
        List<String> livePrinters = printerService.getLiveConfiguredVendors();
        List<String> missingPrinters;
        try {
            missingPrinters = printerService.getEnabledUnconfiguredVendors();
        } catch (Exception e) {
            log.warn("[安全自检] 查询已启用云打印机厂商失败：{}", e.getMessage());
            missingPrinters = isProd ? List.of("query_error") : List.of();
        }
        r.setLivePrinterVendors(livePrinters);
        r.setUnconfiguredPrinterVendors(missingPrinters);
        // 1.3.2 L3 加固：租户侧云打印机表数据归入运行时告警 warnings，避免单租户脏数据触发多租户全局 JVM 拒启（运行期 create/toggle/print 已全部 Fail-Closed）
        if (!missingPrinters.isEmpty()) {
            warns.add("存在已启用但未配置真实云厂商密钥的打印机厂商：" + String.join("、", missingPrinters) + "（生产运行期已禁止模拟出票并将标失败，请尽快补配密钥或停用对应打印机）");
        }
        r.setWarnings(warns);
        r.setFailures(fails);
        r.setPassed(fails.isEmpty());
        return r;
    }

    /** 拦截模板占位值（如 prod.env.example 中的 REPLACE_WITH_* / placeholder / change_me） */
    static boolean isPlaceholderValue(String raw) {
        if (raw == null) return false;
        String s = raw.trim().toLowerCase();
        if (s.isEmpty()) return false;
        return s.startsWith("replace_with") || s.startsWith("placeholder") || s.startsWith("change_me")
                || s.contains("replace_with_");
    }

    /** 一键停用平台与演示租户中的全部芋道底座默认演示账号，绝不误伤普通商家门店同名员工账号（Opus P2-4） */
    public DisableResult disableDefaultBaseAccounts() {
        List<Long> builtInTenants = resolveBuiltInAndDemoTenantIds();
        return TenantUtils.executeIgnore(() -> DataPermissionUtils.executeIgnore(() -> {
            List<AdminUserDO> targets = builtInTenants.isEmpty() ? List.of() : userMapper.selectList(new LambdaQueryWrapperX<AdminUserDO>()
                    .in(AdminUserDO::getTenantId, builtInTenants)
                    .in(AdminUserDO::getUsername, DEFAULT_DEMO_USERNAMES));
            List<String> disabled = new ArrayList<>();
            int evictedTokens = 0;
            for (AdminUserDO u : targets) {
                if (!CommonStatusEnum.DISABLE.getStatus().equals(u.getStatus())) {
                    userMapper.update(null, new LambdaUpdateWrapper<AdminUserDO>()
                            .eq(AdminUserDO::getId, u.getId())
                            .set(AdminUserDO::getStatus, CommonStatusEnum.DISABLE.getStatus()));
                    disabled.add(u.getUsername());
                }
                List<OAuth2AccessTokenDO> tokens = oauth2AccessTokenMapper.selectList(
                        new LambdaQueryWrapperX<OAuth2AccessTokenDO>().eq(OAuth2AccessTokenDO::getUserId, u.getId()));
                for (OAuth2AccessTokenDO tk : tokens) {
                    if (tk.getAccessToken() != null) {
                        try {
                            oauth2TokenService.removeAccessToken(tk.getAccessToken());
                            evictedTokens++;
                        } catch (Exception ignored) {
                        }
                    }
                }
                try {
                    oauth2TokenService.removeAccessToken(u.getId(), UserTypeEnum.ADMIN.getValue());
                } catch (Exception ignored) {
                }
            }
            try {
                jdbcTemplate.update("UPDATE infra_config SET value = 'false' WHERE config_key = 'system.user.register-enabled' AND deleted = 0");
            } catch (Exception ignored) {
            }
            DisableResult res = new DisableResult();
            res.setDisabledUsernames(disabled);
            res.setEvictedTokens(evictedTokens);
            return res;
        }));
    }

    /** Opus P2-4：仅扫描平台租户（id=1）及底座内置/演示租户，避免普通真店员工恰好叫 test/admin1 被误拦或误停 */
    private List<Long> resolveBuiltInAndDemoTenantIds() {
        try {
            List<Long> ids = jdbcTemplate.queryForList(
                    "SELECT id FROM system_tenant WHERE deleted = 0 AND (id = 1 OR package_id = 0 OR name LIKE '%演示%' OR name LIKE '%芋道%')",
                    Long.class);
            if (ids == null || ids.isEmpty()) {
                return List.of(1L);
            }
            return ids;
        } catch (Exception e) {
            log.warn("[安全自检] 查询平台/演示租户清单失败，退回仅检平台租户 1：{}", e.getMessage());
            return List.of(1L);
        }
    }

    @Data
    public static class Report {
        private boolean prodProfile;
        private boolean passed;
        private boolean fakePay;
        private boolean smsMockEnabled;
        private String payChannel;
        private List<String> activeDefaultAccounts;
        private boolean adminUsingDefaultPassword;
        private boolean baseRegisterEnabled;
        private String smsProvider;
        private boolean smsLiveConfigured;
        private List<String> livePrinterVendors;
        private List<String> unconfiguredPrinterVendors;
        private List<String> warnings;
        private List<String> failures;
    }

    @Data
    public static class DisableResult {
        private List<String> disabledUsernames;
        private int evictedTokens;
    }

}
