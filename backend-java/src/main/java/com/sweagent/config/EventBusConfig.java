package com.sweagent.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sweagent.service.EventBus;
import com.sweagent.service.InProcessEventBus;
import com.sweagent.service.RedisEventBus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * Selects the event-bus implementation.
 *
 * <p>Redis is opt-in via {@code swe.redis.enabled}. If it is requested but
 * unreachable at startup we fall back to the in-process bus rather than
 * refusing to boot — a degraded live-update path is better than no service, and
 * the warning makes the degradation visible.
 */
@Configuration
public class EventBusConfig {

    private static final Logger log = LoggerFactory.getLogger(EventBusConfig.class);

    @Bean
    @ConditionalOnProperty(name = "swe.redis.enabled", havingValue = "true")
    public RedisMessageListenerContainer redisMessageListenerContainer(
            RedisConnectionFactory connectionFactory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        return container;
    }

    @Bean
    @ConditionalOnProperty(name = "swe.redis.enabled", havingValue = "true")
    public EventBus redisEventBus(StringRedisTemplate redisTemplate,
                                  RedisMessageListenerContainer listenerContainer,
                                  ObjectMapper objectMapper) {
        try {
            // Prove the connection works now rather than failing on first publish.
            redisTemplate.getConnectionFactory().getConnection().ping();
            return new RedisEventBus(redisTemplate, listenerContainer, objectMapper);
        } catch (Exception e) {
            log.error("swe.redis.enabled=true but Redis is unreachable ({}). "
                    + "Falling back to the in-process event bus; live updates will not "
                    + "work across multiple instances.", e.getMessage());
            return new InProcessEventBus();
        }
    }

    @Bean
    @ConditionalOnMissingBean(EventBus.class)
    public EventBus inProcessEventBus() {
        return new InProcessEventBus();
    }
}
