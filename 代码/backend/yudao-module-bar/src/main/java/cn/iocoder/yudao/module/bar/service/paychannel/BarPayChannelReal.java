package cn.iocoder.yudao.module.bar.service.paychannel;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.bar.enums.ErrorCodeConstants.*;

/**
 * 真支付通道的骨架：等合作方（何吉）的接口文档。**拿到文档以后只改这一个类**，别的都不用动。
 *
 * 现在的样子：四个配置读进来了；每个方法先查配置齐不齐（不齐报"还没配置好：缺 XXX"，只写变量名），
 * 齐了报"真支付通道还没接上：等合作方接口文档"。配成 real 但没填配置，后端照样起得来，只是出码、退款时报上面那句话。
 *
 * 配置（都从环境变量读；本机写在 代码/.env.local，体验环境写在服务器的 /opt/1kb-pos/.env，由用户或合作方自己填）：
 *   BARPOS_PAY_MCH_ID      商户号
 *   BARPOS_PAY_KEY         商户密钥（验签、签名用）。不打日志、不写进报错的话里、不进版本库
 *   BARPOS_PAY_GATEWAY     通道接口的地址，比如 https://……（合作方给）
 *   BARPOS_PAY_NOTIFY_URL  到账通知发到哪：我们这边对外的地址 + /admin-api/bar/pay/notify/real
 *                          （体验环境就是 https://pos.1kb2027.com/admin-api/bar/pay/notify/real）
 *
 * 拿到文档以后照下面四处 TODO 填（每处都写了要做什么、要守什么规矩）。填的时候记住：
 * 1. 这个类不碰数据库、不算钱、不认店铺：流水号、防重复、核金额、入账、退款的登记，BarPayChannelService 都做好了。
 * 2. 调通道用 JDK 自带的 java.net.http.HttpClient（写法照 BarWxCodeService），要设连接和读的超时；不加新的依赖。
 * 3. 通道回的错、超时，一律抛 ServiceException（PAY_CHANNEL_REFUND_FAILED 这类），话里不带密钥、不带签名串、不带通知原文。
 * 4. 同一个 payNo、同一个 refundNo 重复调，通道要认出是同一笔（文档里一般叫"商户订单号幂等"）；要是通道不保证，先跟合作方确认。
 * 5. 通知的应答格式照文档写在 reply 里（有的要回纯文字 success，有的要回 JSON）。
 * 6. 填完把 notReady() 里最后那句"还没接上"去掉，在 tests/v68-pay-channel.test.mjs 里照模拟通道那几条补真通道的。
 *
 * 0.6.8 在这里登记过的几处资金安全问题，0.6.9 都改掉了（都已经用模拟通道测过，见 tests/v69-pay-safety.test.mjs）：
 * - 退款先校后退：本地会拦的退款一次都不会调到这里的 refund（BarPayService.refund 的"先校"）。
 * - 原位全退：通道收的那几笔在数据库事务外面一笔一笔退（BarPayService.refundAll）。
 * - 取消等待支付的收款之前先调这里的 close；通道说已经付了就转去入账、不取消（BarPayChannelService.beforeCancel）。
 * - 通道收的钱不能改收款方式（BarPayService.changeMethod）。
 * - 退一行已付的酒、邻桌婉拒赠酒（BarGuestService）连着退款的：先空跑一遍本地、再调通道、再真做。
 * 接真通道时还要回头看的（现在没做，都不影响模拟通道）：
 * - 客人在小程序里自己付（BarGuestService 现在是当场模拟到账）：改成先下单拿支付参数、等到账通知再标已付。
 * - 定金（BarReservationService、BarPayService.recordDeposit）现在是店员直接记一笔已收，不走通道；以后定金也走通道收的话，
 *   "带着定金结清、多的退回去"（BarPayService.settleWithDeposit）那一下是在事务里退的，通道收的会被 PAY_CHANNEL_IN_TX 拦下，到时候要拆。
 * - "通道到账了但本地入不了账"（BarPayChannelTxnDO.PAY_ORPHAN）、"通道已退本地没记上"的流水，现在只能在 /bar/pay/channel-txns 和
 *   错误日志里看，还没有界面，也没有一键原路退回。
 */
@Component
public class BarPayChannelReal implements BarPayChannel {

    public static final String CODE = "real";

    @Value("${BARPOS_PAY_MCH_ID:}")
    private String mchId;
    /** 商户密钥。不打日志、不写进任何报错的话里 */
    @Value("${BARPOS_PAY_KEY:}")
    private String key;
    @Value("${BARPOS_PAY_GATEWAY:}")
    private String gateway;
    @Value("${BARPOS_PAY_NOTIFY_URL:}")
    private String notifyUrl;

    @Override
    public String code() {
        return CODE;
    }

    /** 缺哪几个配置（只回变量名）。一个不缺回空的 */
    List<String> missing() {
        Map<String, String> all = new LinkedHashMap<>();
        all.put("BARPOS_PAY_MCH_ID", mchId);
        all.put("BARPOS_PAY_KEY", key);
        all.put("BARPOS_PAY_GATEWAY", gateway);
        all.put("BARPOS_PAY_NOTIFY_URL", notifyUrl);
        List<String> missing = new ArrayList<>();
        all.forEach((name, value) -> {
            if (value == null || value.isBlank()) {
                missing.add(name);
            }
        });
        return missing;
    }

    @Override
    public String notReadyReason() {
        List<String> missing = missing();
        if (!missing.isEmpty()) {
            return "还没配置好：缺 " + String.join("、", missing);
        }
        return "配置齐了，但真支付通道还没接上：等合作方接口文档";
    }

    @Override
    public String notifyOffReason() {
        return notReadyReason();
    }

    @Override
    public void requireReady() {
        // TODO 接上以后：只在配置不齐时抛（PAY_CHANNEL_NOT_CONFIGURED），齐了就放行
        throw notReady();
    }

    /** 配置不齐报"还没配置好：缺 XXX"；齐了报"还没接上"。TODO 接上以后去掉最后那一句，只留查配置 */
    private RuntimeException notReady() {
        List<String> missing = missing();
        if (!missing.isEmpty()) {
            return exception(PAY_CHANNEL_NOT_CONFIGURED, String.join("、", missing));
        }
        return exception(PAY_CHANNEL_NOT_READY);
    }

    @Override
    public CreateResult createOrder(CreateReq req) {
        // TODO（等接口文档）下单：
        // 1. 照文档拼请求：商户号 mchId、商户单号 req.payNo()、金额 req.amount()（分；通道要"元"的话在这里换，别用小数算）、
        //    说明（"1Kb · " + req.tableNo() + " 桌"）、通知地址 notifyUrl；小程序支付再带 req.guestId()（客人的 openid）。
        // 2. 用 key 照文档签名，HttpClient POST 到 gateway 上的下单地址（连接超时 5 秒、读超时 10 秒）。
        // 3. 验回包的签名，取出收款码内容或者小程序支付参数：
        //    店员出码给客人扫 → return new CreateResult("qr", 码的内容, Map.of())；
        //    客人在小程序里自己付 → return new CreateResult("mp", null, 要交给 wx.requestPayment 的那几个参数)。
        // 4. 通道说"这个商户单号已经下过单"时，照文档查出上次的结果原样回（不要当成错）。
        throw notReady();
    }

    @Override
    public Notify parseNotify(String body, Map<String, String> headers) {
        // TODO（等接口文档）认到账通知：
        // 1. 先验签，一个字都不解析之前先验：照文档从 headers（名字都是小写）或 body 里取签名，用 key（或通道的公钥）算一遍，
        //    比的时候用 MessageDigest.isEqual（照 BarPayChannelMock）。验不过：throw exception(PAY_CHANNEL_SIGN_INVALID)。
        //    文档里有时间戳、随机串的，一起验（防别人拿旧通知重放；重放其实也入不了第二次账，这是多一道）。
        // 2. 通知是加密的就在这里解密。解析不了：throw exception(PAY_CHANNEL_NOTIFY_INVALID)。
        // 3. 核商户号是不是 mchId，不是的当验签不过。
        // 4. return new Notify(商户单号, 通道流水号, 金额（换成分）, 状态, 微信还是支付宝（1、2，不知道给 null）)。
        //    状态只有三种：付了 SUCCESS、还没付 PENDING、关了或失败 CLOSED。退款的通知先不接（退款是同步等回包）。
        throw notReady();
    }

    @Override
    public NotifyReply reply(boolean ok, String reason) {
        // TODO（等接口文档）应答的格式照文档改。现在先照最常见的写法：成了回 200 的 SUCCESS，没成回 500 的 FAIL（通道会过一会儿再发）。
        // reason 是我们这边的原因，不要回给通道太细的（只回 FAIL 就够），所以这里不用它
        return new NotifyReply(ok ? 200 : 500, "text/plain;charset=UTF-8", ok ? "SUCCESS" : "FAIL");
    }

    @Override
    public RefundResult refund(RefundReq req) {
        // TODO（等接口文档）原路退款：
        // 1. 照文档拼请求：商户号、原商户单号 req.payNo()（或通道流水号 req.channelTradeNo()）、商户退款单号 req.refundNo()、
        //    这次退多少 req.refundAmount()、原来一共多少 req.totalAmount()、原因 req.reason()。签名，POST 到 gateway 上的退款地址。
        // 2. 通道说退了、或者受理了：return new RefundResult(通道退款流水号, Status.SUCCESS 或 Status.PENDING)。
        //    通道说"这个退款单号已经退过"：当成功回（这就是防重复，不是错）。
        // 3. 通道明确说退不了（余额不足、超过可退金额、单子不存在）：throw exception(PAY_CHANNEL_REFUND_FAILED, 一句人话)。
        //    只有"通道明确说没退"才抛这一个：BarPayChannelService 收到它会把这条退款流水作废，下次是一条新的退款流水号。
        // 4. 超时、连不上、回包看不懂（不知道退没退）：throw exception(PAY_CHANNEL_REFUND_UNKNOWN)，千万别抛上面那个。
        //    这时通道那边可能已经退了：流水留着不作废，店员再点一次（同样的金额）会带着同一个 req.refundNo() 再问，
        //    通道认出来就不会退两次。
        throw notReady();
    }

    @Override
    public CloseResult close(String payNo) {
        // TODO（等接口文档）关单：拿商户单号去通道的关单地址，验回包的签名。
        // 1. 关掉了、通道那边没有这一单、早就关了：return new CloseResult(Status.CLOSED, null, null, null)。
        // 2. 通道说"已经付了，关不了"：return new CloseResult(Status.SUCCESS, 通道流水号, 金额（分，没说给 null）, 微信还是支付宝（没说给 null）)。
        //    有的通道关单只回一个"已支付"的错误码、不带流水号：那就紧跟着调一次查单，把查到的填进来。
        // 3. 超时、连不上、回包看不懂：throw exception(PAY_CHANNEL_CLOSE_UNKNOWN)。千万别当成关掉了：
        //    BarPayChannelService 收到它会让本地这一笔先不取消（宁可让店员再点一次，也不能客人付了钱、本地当成没付）。
        throw notReady();
    }

    @Override
    public QueryResult query(String payNo) {
        // TODO（等接口文档）主动查单：拿商户单号去通道的查单地址问，验回包的签名，
        // return new QueryResult(payNo, 通道流水号, 金额（分）, 状态, 微信还是支付宝)。查不到这一单当 CLOSED。
        throw notReady();
    }

}
