package com.example.ethbalance.controller;

import com.example.ethbalance.service.BalanceService;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 잔액 조회 REST Controller
 *
 * GET /api/balance?address=0x...
 *
 * 클라이언트는 이 API만 호출한다.
 * RPC URL이나 네트워크 정보는 일절 노출되지 않는다.
 */
@RestController
@RequestMapping("/api")
public class BalanceController {

    private static final Logger log = LoggerFactory.getLogger(BalanceController.class);

    private final BalanceService balanceService;

    public BalanceController(BalanceService balanceService) {
        this.balanceService = balanceService;
    }

    /**
     * 잔액 조회 엔드포인트
     *
     * @param address 지갑 주소 (쿼리 파라미터)
     * @param request 클라이언트 IP 추출용
     */
    @GetMapping("/balance")
    public ResponseEntity<?> getBalance(
            @RequestParam String address,
            HttpServletRequest request) {

        String clientIp = extractClientIp(request);
        log.info("[요청] GET /api/balance | address={} | ip={}", address, clientIp);

        try {
            String balance = balanceService.getBalance(address, clientIp);

            // 성공 응답
            return ResponseEntity.ok(Map.of(
                    "address", address,
                    "balance", balance,
                    "unit", "ETH",
                    "network", "Sepolia Testnet"
            ));

        } catch (IllegalArgumentException e) {
            // 주소 형식 오류 → 400
            log.warn("[검증 실패] address={} | {}", address, e.getMessage());
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));

        } catch (BalanceService.RateLimitException e) {
            // Rate Limit 초과 → 429
            log.warn("[Rate Limit] ip={}", clientIp);
            return ResponseEntity.status(429).body(Map.of("error", e.getMessage()));

        } catch (Exception e) {
            // RPC 호출 실패 등 → 500
            log.error("[서버 오류] address={} | {}", address, e.getMessage(), e);
            return ResponseEntity.internalServerError()
                    .body(Map.of("error", "잔액 조회 중 오류가 발생했습니다."));
        }
    }

    /**
     * 실제 클라이언트 IP 추출
     * 리버스 프록시(Nginx, ALB 등) 뒤에 있는 경우 X-Forwarded-For 헤더 우선 사용
     */
    private String extractClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            // 다중 프록시 환경: 첫 번째 IP가 원본
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
