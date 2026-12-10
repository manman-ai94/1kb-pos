package cn.iocoder.yudao.module.bar.framework;

import java.lang.annotation.*;

/**
 * 加在控制器上：这个控制器里的写接口（POST）碰上数据库判死锁、整个回滚时，自动从头再做一遍（见 BarDeadlockRetryAspect）。
 *
 * 从头再做一遍安全，靠两条前提，往这几个控制器里加写接口、改它们调的服务时都要守：
 * 1. 一个接口只调一次服务、一个事务做完：一个接口里先后做了两件各自提交的事，第二件死锁时从头再做，
 *    会把已经提交的第一件再做一遍。
 * 2. 事务里只写数据库，不做数据库以外、回滚不掉的事：调支付通道（收款、退款）、发消息、打印这些。
 *    数据库回滚了，这些事已经做出去了，从头再做会再做一遍（比如通道退了款、后面记账时死锁，重做时通道被要求再退一次）。
 *    真要做，要么拿操作编号（requestId）当通道那边的单号，让通道自己认出是同一次；要么等事务提交以后再做；
 *    要么把这个接口挪到不带这个注解的控制器里。接真支付（第 2 批）时照这一条改 BarPayService.refund 和到账通知。
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface BarRetryOnDeadlock {
}
