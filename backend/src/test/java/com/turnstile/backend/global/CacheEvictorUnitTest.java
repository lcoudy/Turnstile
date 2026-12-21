package com.turnstile.backend.global;

import com.turnstile.backend.global.common.CacheEvictor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.RedisTemplate;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

/**
 * 验证通用缓存失效组件行为的测试。
 */
@ExtendWith(MockitoExtension.class)
class CacheEvictorUnitTest {

    @Mock
    private RedisTemplate<String, String> redisTemplate;

    @InjectMocks
    private CacheEvictor cacheEvictor;

    @Test
    @DisplayName("使座位缓存失效时，仅删除对应场次的精确 Redis 缓存键")
    void deletesOnlyExactSeatCacheKey() {
        // given: 配置目标场次缓存键删除成功的响应
        given(redisTemplate.delete("concert:schedule:100:seats")).willReturn(true);

        // when: 执行缓存失效方法
        cacheEvictor.evictSeatCache(100L);

        // then: 验证仅删除指定的单个缓存键且无额外 Redis 调用
        verify(redisTemplate).delete("concert:schedule:100:seats");
        verifyNoMoreInteractions(redisTemplate);
    }

    @Test
    @DisplayName("待删除的座位缓存已不存在时，也应无异常正常结束")
    void absentCacheIsNotAnError() {
        // given: 配置目标场次缓存键已不存在的状态（返回 false）
        given(redisTemplate.delete("concert:schedule:100:seats")).willReturn(false);

        // when & then: 验证不抛出异常并正常处理
        assertDoesNotThrow(() -> cacheEvictor.evictSeatCache(100L));
    }

    @Test
    void redisFailureIsPassedToCaller() {
        // given: 配置 Redis 删除请求时抛出连接失败异常
        given(redisTemplate.delete("concert:schedule:100:seats")).willThrow(new RedisConnectionFailureException("test failure"));

        // when & then: 验证发生的 Redis 异常原样传播给调用方
        assertThrows(
                RedisConnectionFailureException.class,
                () -> cacheEvictor.evictSeatCache(100L)
        );
    }
}