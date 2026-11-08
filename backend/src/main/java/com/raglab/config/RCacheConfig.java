package com.raglab.config;

import com.raglab.rcache.client.RCacheCircuitBreaker;
import com.raglab.rcache.client.RCacheClient;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RCacheConfig {

    private static final Logger log = LoggerFactory.getLogger(RCacheConfig.class);

    @Value("${raglab.rcache.host:127.0.0.1}")
    private String host;

    @Value("${raglab.rcache.port:16380}")
    private int port;

    @Value("${raglab.rcache.pool-size:16}")
    private int poolSize;

    @Value("${raglab.rcache.socket-timeout-ms:2000}")
    private int socketTimeoutMs;

    @Value("${raglab.rcache.connect-timeout-ms:2000}")
    private int connectTimeoutMs;

    @Bean(destroyMethod = "close")
    public RCacheClient rCacheClient(MeterRegistry meterRegistry) {
        log.info("Configuring RCache Java Client for host={}:{} (poolSize={})", host, port, poolSize);
        RCacheClient client = new RCacheClient(host, port, poolSize, socketTimeoutMs, connectTimeoutMs, 3, 5000);

        // Register unambiguous single integer gauge for Circuit Breaker State:
        // 0 = CLOSED, 1 = HALF_OPEN, 2 = OPEN
        Gauge.builder("raglab.rcache.circuit_breaker.state", () -> {
            RCacheCircuitBreaker cb = client.getCircuitBreaker();
            if (cb == null) return 0.0;
            return switch (cb.getState()) {
                case CLOSED -> 0.0;
                case HALF_OPEN -> 1.0;
                case OPEN -> 2.0;
            };
        })
        .description("RCache client circuit breaker state: 0=CLOSED, 1=HALF_OPEN, 2=OPEN")
        .register(meterRegistry);

        // Register gauge for connection pool occupancy
        Gauge.builder("raglab.rcache.pool.available_connections", client::getAvailableConnections)
            .description("Number of idle connections available in RCache client pool")
            .register(meterRegistry);

        return client;
    }
}

