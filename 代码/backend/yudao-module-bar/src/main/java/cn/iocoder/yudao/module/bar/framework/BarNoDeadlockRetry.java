package cn.iocoder.yudao.module.bar.framework;

import java.lang.annotation.*;

/**
 * 加在控制器方法上：该接口包含事务外调外部支付通道或多段独立提交事务，跳过控制器级 {@link BarRetryOnDeadlock} 的整接口重做，
 * 仅由服务层在纯本地数据库单事务内部按需处理死锁重做（见 {@link BarDeadlockRetryAspect#runLocalTx}）。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface BarNoDeadlockRetry {
}
