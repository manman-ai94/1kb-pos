package cn.iocoder.yudao.module.bar.framework;

import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.SQLException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * 数据库判了死锁、把这次操作整个回滚了：从头再做一遍，最多做 3 次。只管加了 {@link BarRetryOnDeadlock} 的控制器里的写接口。
 *
 * 为什么会有死锁：一张桌、一班刚空出来（清台、撤台、交班会把 open_key 清空），数据库里那条旧的索引要过一会儿才真正删掉。
 * 这时同一家店有两个人同时开台（或者接新单、换桌、自动开班），数据库查"桌上有没有单、有没有班"时会在旧索引附近加共享的间隙锁，
 * 两边都拿着这把锁、又都要往同一段空隙里插，各等对方，数据库就判死锁、把其中一个整个回滚（MySQL 的原话是"try restarting transaction"）。
 * 锁的写法（先订单、后班次，只锁那一行）避开了能避开的，这一种是数据库查重自己加的锁，只能重做。
 *
 * 为什么从头再做是安全的：被回滚的那一次什么都没留下（钱、单子、班都没写进去），带了操作编号的也不会做两遍。
 * 前提有两条（见 BarRetryOnDeadlock）：一个接口只调一次服务、一个事务做完；事务里只写数据库，
 * 不做调支付通道、发消息、打印这类回滚不掉的事（不然重做一遍，通道那边就被要求退两次款）。
 * 已经在别的事务里被调用的不重做（只能整个事务一起重来）。
 */
@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class BarDeadlockRetryAspect {

    /** 一共最多做几次 */
    static final int MAX_TRIES = 3;
    /** MySQL 的死锁错误码 */
    private static final int MYSQL_DEADLOCK = 1213;

    @Around("@within(cn.iocoder.yudao.module.bar.framework.BarRetryOnDeadlock)"
            + " && @annotation(org.springframework.web.bind.annotation.PostMapping)"
            + " && !@annotation(cn.iocoder.yudao.module.bar.framework.BarNoDeadlockRetry)")
    public Object retry(ProceedingJoinPoint pjp) throws Throwable {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return pjp.proceed();
        }
        for (int tries = 1; ; tries++) {
            try {
                return pjp.proceed();
            } catch (PessimisticLockingFailureException e) {
                if (tries >= MAX_TRIES || !isDeadlock(e)) {
                    throw e;
                }
                log.warn("[{}] 数据库判了死锁，这次操作整个回滚了，第 {} 次从头再做", pjp.getSignature().toShortString(), tries + 1);
                // 错开一点再做，免得两边又同时撞上
                Thread.sleep(ThreadLocalRandom.current().nextLong(10, 40) * tries);
            }
        }
    }

    /** 纯本地数据库单事务的死锁自动重做（给调完外部支付通道后的本地记账事务用，只重做本地事务、绝不重调外部通道） */
    public static <T> T runLocalTx(Supplier<T> txWork) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return txWork.get();
        }
        for (int tries = 1; ; tries++) {
            try {
                return txWork.get();
            } catch (PessimisticLockingFailureException e) {
                if (tries >= MAX_TRIES || !isDeadlock(e)) {
                    throw e;
                }
                log.warn("[本地记账事务] 数据库判了死锁，第 {} 次重做本地事务", tries + 1);
                try {
                    Thread.sleep(ThreadLocalRandom.current().nextLong(10, 40) * tries);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    /** 是不是数据库判的死锁（不是等锁等超时：那种再做一遍多半还要等很久，直接报出去） */
    static boolean isDeadlock(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof SQLException sql && (sql.getErrorCode() == MYSQL_DEADLOCK || "40001".equals(sql.getSQLState()))) {
                return true;
            }
        }
        return false;
    }

}
