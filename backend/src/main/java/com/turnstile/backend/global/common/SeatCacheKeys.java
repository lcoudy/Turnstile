package com.turnstile.backend.global.common;

/**
 * 用于生成座位查询缓存及分布式锁所用 Redis 键命名空间的工具类。
 */
public final class SeatCacheKeys {

    private SeatCacheKeys() {
    }

    /**
     * 生成指定场次的座位列表缓存键。
     */
    public static String seats(Long scheduleId) {
        return "concert:schedule:" + scheduleId + ":seats";
    }

    /**
     * 生成加载指定场次座位缓存时用于并发控制的分布式锁键。
     */
    public static String lock(Long scheduleId) {
        return "lock:concert:schedule:" + scheduleId;
    }
}