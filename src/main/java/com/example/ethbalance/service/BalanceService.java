package com.example.ethbalance.service;

import com.example.ethbalance.config.RpcConfig;
import com.example.ethbalance.rpc.EthereumRpcClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 잔액 조회 비즈니스 로직
 *
 * 보안 설계 4가지 적용:
 *   1. 주소 형식 검증 (EIP-55 체크섬 비적용, 기본 포맷만 검사)
 *   2. 동일 주소 캐시 (ConcurrentHashMap, TTL 기반)
 *   3. IP별 Rate Limit (분당 N회 제한)
 *   4. 요청 로그 기록
 */
@Service
public class BalanceService {

    private static final Logger log = LoggerFactory.getLogger(BalanceService.class);

    // Ethereum 주소 형식: 0x + 40자리 hex
    private static final Pattern ADDRESS_PATTERN =
            Pattern.compile("^0x[0-9a-fA-F]{40}$");

    private final EthereumRpcClient rpcClient;
    private final RpcConfig rpcConfig;

    // ── 캐시: address → CacheEntry ──────────────────────────────────────────
    private final ConcurrentHashMap<String, CacheEntry> balanceCache = new ConcurrentHashMap<>();

    // ── Rate Limit: clientIp → RateBucket ──────────────────────────────────
    private final ConcurrentHashMap<String, RateBucket> rateLimitMap = new ConcurrentHashMap<>();

    public BalanceService(EthereumRpcClient rpcClient, RpcConfig rpcConfig) {
        this.rpcClient = rpcClient;
        this.rpcConfig = rpcConfig;
    }

    /**
     * 잔액 조회 메인 로직
     *
     * @param address  지갑 주소
     * @param clientIp 요청 클라이언트 IP (Rate Limit용)
     * @return ETH 잔액 문자열
     */
    public String getBalance(String address, String clientIp) {
        // 1. 주소 형식 검증
        validateAddress(address);

        // 2. Rate Limit 체크
        checkRateLimit(clientIp);

        // 3. 캐시 확인 (캐시 히트 시 RPC 호출 생략)
        String lowerAddress = address.toLowerCase();
        CacheEntry cached = balanceCache.get(lowerAddress);
        if (cached != null && !cached.isExpired(rpcConfig.getCacheTtlSeconds())) {
            log.info("[캐시 히트] address={}, ip={}", address, clientIp);
            return cached.balance;
        }

        // 4. RPC 호출
        log.info("[RPC 호출] address={}, ip={}", address, clientIp);
        String balance = rpcClient.getBalanceInEth(address);

        // 5. 캐시 저장
        balanceCache.put(lowerAddress, new CacheEntry(balance));

        return balance;
    }

    // ── 주소 형식 검증 ────────────────────────────────────────────────────────

    private void validateAddress(String address) {
        if (address == null || address.isBlank()) {
            throw new IllegalArgumentException("지갑 주소를 입력해 주세요.");
        }
        if (!ADDRESS_PATTERN.matcher(address).matches()) {
            throw new IllegalArgumentException(
                    "올바른 Ethereum 주소 형식이 아닙니다. (0x 시작 + 40자리 hex)");
        }
    }

    // ── Rate Limit ────────────────────────────────────────────────────────────

    private void checkRateLimit(String clientIp) {
        int maxPerMinute = rpcConfig.getMaxRequestsPerMinute();

        // 해당 IP의 버킷을 가져오거나 새로 생성
        RateBucket bucket = rateLimitMap.computeIfAbsent(clientIp, k -> new RateBucket());

        if (!bucket.tryConsume(maxPerMinute)) {
            log.warn("[Rate Limit 초과] ip={}", clientIp);
            throw new RateLimitException("요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.");
        }
    }

    // ── 내부 클래스: 캐시 엔트리 ─────────────────────────────────────────────

    private static class CacheEntry {
        final String balance;
        final Instant cachedAt;

        CacheEntry(String balance) {
            this.balance = balance;
            this.cachedAt = Instant.now();
        }

        boolean isExpired(int ttlSeconds) {
            return Instant.now().isAfter(cachedAt.plusSeconds(ttlSeconds));
        }
    }

    // ── 내부 클래스: Rate Limit 버킷 (슬라이딩 윈도우) ─────────────────────

    private static class RateBucket {
        private int count = 0;
        private Instant windowStart = Instant.now();

        // 분 단위 슬라이딩 윈도우
        synchronized boolean tryConsume(int maxPerMinute) {
            Instant now = Instant.now();

            // 1분이 지났으면 카운터 리셋
            if (now.isAfter(windowStart.plusSeconds(60))) {
                count = 0;
                windowStart = now;
            }

            if (count >= maxPerMinute) {
                return false;
            }

            count++;
            return true;
        }
    }

    // ── 커스텀 예외: Rate Limit 초과 ─────────────────────────────────────────

    public static class RateLimitException extends RuntimeException {
        public RateLimitException(String message) {
            super(message);
        }
    }
}
