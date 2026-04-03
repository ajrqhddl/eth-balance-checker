package com.example.ethbalance.rpc;

import com.example.ethbalance.config.RpcConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;

/**
 * Ethereum JSON-RPC 클라이언트
 *
 * 역할: RPC Provider에 eth_getBalance 요청을 보내고 wei → ETH 변환
 *
 * 외부 라이브러리(web3j 등) 없이 순수 HTTP + JSON-RPC 방식으로 구현.
 * 의존성을 최소화하고 동작 원리를 명확하게 드러내기 위한 의도적 선택.
 */
@Component
public class EthereumRpcClient {

    private static final Logger log = LoggerFactory.getLogger(EthereumRpcClient.class);

    // 1 ETH = 10^18 wei
    private static final BigDecimal WEI_PER_ETH = BigDecimal.TEN.pow(18);

    private final RestTemplate restTemplate;
    private final RpcConfig rpcConfig;

    public EthereumRpcClient(RestTemplate restTemplate, RpcConfig rpcConfig) {
        this.restTemplate = restTemplate;
        this.rpcConfig = rpcConfig;
    }

    /**
     * eth_getBalance JSON-RPC 호출
     *
     * @param address 지갑 주소 (0x...)
     * @return ETH 단위 잔액 문자열 (소수점 6자리)
     */
    public String getBalanceInEth(String address) {
        String rpcUrl = rpcConfig.getRpcUrl();

        // JSON-RPC 요청 바디 구성
        Map<String, Object> requestBody = Map.of(
                "jsonrpc", "2.0",
                "method", "eth_getBalance",
                "params", List.of(address, "latest"),
                "id", 1
        );

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

        log.debug("RPC 요청 → address: {}", address);

        // RPC Provider 호출 (URL은 서버 내부에서만 사용됨)
        ResponseEntity<Map> response = restTemplate.postForEntity(rpcUrl, entity, Map.class);

        Map<?, ?> body = response.getBody();
        if (body == null || !body.containsKey("result")) {
            log.error("RPC 응답 이상 → body: {}", body);
            throw new RuntimeException("RPC 응답에서 result를 찾을 수 없습니다.");
        }

        // result는 16진수 wei 값 (예: "0x38d7ea4c68000")
        String hexWei = (String) body.get("result");
        log.debug("RPC 응답 ← hexWei: {}", hexWei);

        return weiHexToEth(hexWei);
    }

    /**
     * 16진수 wei 값 → ETH 문자열 변환
     *
     * 예) "0x38d7ea4c68000" → "0.001000"
     */
    private String weiHexToEth(String hexWei) {
        // 0x 제거 후 BigInteger 파싱
        String cleaned = hexWei.startsWith("0x") ? hexWei.substring(2) : hexWei;
        BigInteger wei = new BigInteger(cleaned, 16);

        // ETH 단위로 변환 (소수점 6자리)
        BigDecimal eth = new BigDecimal(wei).divide(WEI_PER_ETH)
                .stripTrailingZeros();

        // 0.0 이하인 경우 처리
        if (eth.scale() < 0) {
            eth = eth.setScale(0);
        }

        return eth.toPlainString();
    }
}
