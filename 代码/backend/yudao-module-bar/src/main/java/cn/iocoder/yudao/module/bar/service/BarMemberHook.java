package cn.iocoder.yudao.module.bar.service;

import cn.iocoder.yudao.module.bar.dal.dataobject.BarPaymentDO;

import java.time.LocalDate;

/**
 * 核心（收款、退款、交班）留给会员储值的三个接缝（0.6.0）。核心不认识会员卡：用到的时候才去找实现（BarMemberService），
 * 启动时不接好，核心和模块之间不会绕成一个圈；没有实现（或者没开通）时，方式 5 的收款根本进不来。
 * 三个方法都在调用方的事务里、单子已经锁住以后调，只写数据库。
 */
public interface BarMemberHook {

    /** 扣卡：从这张卡里扣 amount 分（先扣本金、再扣赠送），余额不够就报错。payment 是刚记下的那一笔收款（方式 5） */
    void deduct(Long cardId, int amount, BarPaymentDO payment, Long shiftId, LocalDate bizDate);

    /** 退款原路退回卡里：payment 是当初扣卡的那一笔，amount 是这次退多少分（先退回赠送、再退回本金，各不超过当初扣的） */
    void giveBack(BarPaymentDO payment, int amount, Long shiftId, LocalDate bizDate);

    /** 这一班收的现金充值（撤回的减掉），单位：分。算进交班单的应有现金 */
    int cashTopupOfShift(Long shiftId);
}
