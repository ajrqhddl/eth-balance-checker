package com.example.ethbalance.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

/**
 * RPC 연결 설정 및 RestTemplate 빈 등록
 *
 * RPC URL은 이 설정 클래스에서만 읽어들인다.
 * 프론트엔드 코드 어디에도 노출되지 않는다.
 */
@Configuration
public class RpcConfig {

    // application.yml 또는 환경변수에서 주입
    @Value("${ethereum.rpc.url}")
    private String rpcUrl;

    @Value("${ethereum.balance.cache-ttl-seconds}")
    private int cacheTtlSeconds;

    @Value("${ethereum.rate-limit.max-requests-per-minute}")
    private int maxRequestsPerMinute;

    @Bean
    public RestTemplate restTemplate() {
        return new RestTemplate();
    }

    public String getRpcUrl() {
        return rpcUrl;
    }

    public int getCacheTtlSeconds() {
        return cacheTtlSeconds;
    }

    public int getMaxRequestsPerMinute() {
        return maxRequestsPerMinute;
    }
}
