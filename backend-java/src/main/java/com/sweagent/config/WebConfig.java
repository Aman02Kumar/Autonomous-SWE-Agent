package com.sweagent.config;

import com.sweagent.api.AuthInterceptor;
import com.sweagent.api.RunWebSocketHandler;
import com.sweagent.api.SessionResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Configuration
@EnableWebSocket
public class WebConfig implements WebMvcConfigurer, WebSocketConfigurer {

    private final AgentProperties properties;
    private final RunWebSocketHandler runWebSocketHandler;
    private final SessionResolver sessionResolver;

    public WebConfig(AgentProperties properties, RunWebSocketHandler runWebSocketHandler,
                     SessionResolver sessionResolver) {
        this.properties = properties;
        this.runWebSocketHandler = runWebSocketHandler;
        this.sessionResolver = sessionResolver;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // Attaches the signed-in user to every request, and (when
        // swe.auth.required is on) rejects anonymous callers.
        registry.addInterceptor(new AuthInterceptor(sessionResolver, properties))
                .addPathPatterns("/**");
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        // Explicit origins: credentials are allowed, and browsers reject "*" with
        // credentials -- besides being unsafe.
        registry.addMapping("/api/**")
                .allowedOrigins(properties.getCorsOrigins().toArray(String[]::new))
                .allowedMethods("GET", "POST", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true);
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(runWebSocketHandler, "/ws/runs/*")
                .setAllowedOrigins(properties.getCorsOrigins().toArray(String[]::new));
    }

    /**
     * Agent runs are long and mostly blocked on subprocesses and HTTP calls, which
     * is exactly what virtual threads are for: thousands can park without tying up
     * platform threads.
     */
    @Bean(destroyMethod = "shutdown")
    public ExecutorService agentExecutor() {
        return Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("swe-agent-", 0).factory());
    }
}
