package cn.iocoder.yudao.module.bar.service;

/**
 * 存酒到期唤醒发短信的接缝（0.6.0）。现在没有实现：短信要买通道、要花钱，用户点头、配好通道以后再写一个实现
 * （用底座的 SmsSendApi）。没有实现时，"发短信"这个动作报"短信还没开通"，打电话、复制话术照常。
 * 在事务提交以后调，不在事务里（发出去的短信回滚不掉）。
 */
public interface BarWakeSmsHook {

    /** 给这位客人发一条到期提醒。name 称呼，wines 是快到期的酒名（顿号隔开），shopName 店名 */
    void send(String phone, String name, String wines, String shopName);
}
