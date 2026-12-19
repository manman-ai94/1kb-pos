package cn.iocoder.yudao.module.bar.enums;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 增值模块。核心（酒单、桌台、点单、结账、交班、员工）不在这里，永远都能用。
 * 每个模块的代码自己放一处，核心不依赖它们：关掉一个模块，别的照常用。
 */
public interface BarModules {

    String WINE = "wine";
    String PERF = "perf";
    String OUTPUT = "output";
    String LEDGER = "ledger";
    String DIGEST = "digest";
    String PROMO = "promo";
    /** 0.6.0 会员储值 */
    String MEMBER = "member";
    /** 1.0.0 Batch 2 AI 经营管家 */
    String AI = "ai";

    /** 模块的名字，给人看的 */
    Map<String, String> NAMES = names();

    private static Map<String, String> names() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(WINE, "存酒取酒");
        m.put(PERF, "业绩和提成");
        m.put(OUTPUT, "出品数量统计");
        m.put(LEDGER, "记账");
        m.put(DIGEST, "每日经营小结");
        m.put(PROMO, "预设优惠");
        m.put(MEMBER, "会员储值");
        m.put(AI, "AI 经营管家");
        return m;
    }

}
