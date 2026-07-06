package com.dating.post.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 本服务所有 value 都是字符串 / 数字(计数 / postId 列表 / image_keys JSON),
 * 用 {@link StringRedisTemplate} 即可,避免 JDK 序列化产生奇形怪状的 binary key。
 */
@Configuration
public class RedisConfig {

    @Bean
    public StringRedisTemplate stringRedisTemplate(RedisConnectionFactory factory) {
        return new StringRedisTemplate(factory);
    }
}
