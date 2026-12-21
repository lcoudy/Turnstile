package com.turnstile.backend.support;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 并发测试工具类，用于同时启动多个任务并将超时或工作线程异常传播给调用方。
 */
public final class ConcurrentTestSupport {

    private ConcurrentTestSupport() {}

    /**
     * 定义待并发执行的单个测试任务的函数式接口。
     */
    @FunctionalInterface
    public interface Action<T> {
        T run(int index) throws Exception;
    }

    /**
     * 创建指定数量的虚拟线程，在所有线程准备就绪时同时执行任务并收集结果。
     */
    public static <T> List<T> run(int count, Action<T> action) throws Exception {
        var executor = Executors.newVirtualThreadPerTaskExecutor();
        CountDownLatch ready = new CountDownLatch(count); // 用于等待所有工作线程准备就绪的闭锁
        CountDownLatch start = new CountDownLatch(1); // 用于发送同时出发信号的闭锁
        List<Future<T>> futures = new ArrayList<>();

        try {
            for (int index = 0; index < count; index++) {
                final int taskIndex = index;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("동시 실행 시작 대기 시간 초과");
                    }
                    return action.run(taskIndex);
                }));
            }

            // 等待所有线程到达执行前就绪状态后统一发出启动信号
            if (!ready.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("작업 스레드 준비 시간 초과");
            }
            start.countDown();

            // 在整体并发任务完成时限（45 秒）内收集各线程的执行结果
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    throw new java.util.concurrent.TimeoutException("동시 실행 완료 시간 초과");
                }
                results.add(future.get(remaining, TimeUnit.NANOSECONDS));
            }
            return results;
        } finally {
            // 发生异常时释放闭锁并关闭执行器，防止等待中的线程死锁
            start.countDown();
            executor.shutdownNow();
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("테스트 작업 스레드가 종료되지 않았습니다.");
            }
        }
    }
}