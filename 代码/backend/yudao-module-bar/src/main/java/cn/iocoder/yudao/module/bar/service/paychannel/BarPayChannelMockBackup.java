package cn.iocoder.yudao.module.bar.service.paychannel;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 1.0.0 Batch 1（仅 local 环境）：备用模拟通道（mock_backup），专供本机自动测试演练
 * “一店多通道热切换（mock <-> mock_backup）+ sub_mch_id 强校验 + 切换后老单按原通道原路退款”。
 * 带 @Profile("local")，体验服和生产环境根本不会加载此类。
 */
@Profile("local")
@Component
public class BarPayChannelMockBackup extends BarPayChannelMock {

    public static final String CODE = "mock_backup";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public CreateResult createOrder(CreateReq req) {
        super.createOrder(req);
        boolean isMp = req.guestId() != null && !req.guestId().isBlank();
        return new CreateResult(isMp ? "mp" : "mock",
                "mock-backup://pay/" + req.payNo()
                        + (req.route() != null && req.route().subMchId() != null ? "?sub=" + req.route().subMchId() : ""),
                isMp ? Map.of(
                        "timeStamp", String.valueOf(System.currentTimeMillis() / 1000),
                        "nonceStr", req.payNo(),
                        "package", "prepay_id=" + req.payNo(),
                        "signType", "RSA",
                        "paySign", "MOCK_SIGN") : Map.of());
    }

}
