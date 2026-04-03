# ETH Balance Checker — Sepolia API Gateway

> Ethereum Sepolia 테스트넷 지갑 잔액 조회 서비스  
> **핵심 설계 원칙: RPC endpoint를 외부에 노출하지 않고 Spring Boot 서버가 안전하게 감싼다.**

---

## 1. 프로젝트 구조

```
eth-balance-checker/
├── pom.xml
└── src/main/
    ├── java/com/example/ethbalance/
    │   ├── EthBalanceApplication.java       # 애플리케이션 진입점
    │   ├── config/
    │   │   └── RpcConfig.java               # RPC URL 설정값 바인딩, RestTemplate 빈 등록
    │   ├── controller/
    │   │   ├── BalanceController.java        # GET /api/balance 엔드포인트
    │   │   └── PageController.java          # 프론트 페이지 라우팅
    │   ├── service/
    │   │   └── BalanceService.java          # 검증 + 캐시 + Rate Limit + 비즈니스 로직
    │   └── rpc/
    │       └── EthereumRpcClient.java       # JSON-RPC eth_getBalance 호출, wei → ETH 변환
    └── resources/
        ├── application.yml                  # RPC URL, 캐시 TTL, Rate Limit 설정
        └── templates/
            └── index.html                   # Thymeleaf 프론트 UI
```

---

## 2. 아키텍처 흐름

```
Browser  ──────▶  Spring Boot (/api/balance)
                      │
                      ├─ 주소 형식 검증 (regex)
                      ├─ Rate Limit 체크 (IP별, 분당 30회)
                      ├─ 캐시 확인 (ConcurrentHashMap, 30초 TTL)
                      │
                      └──▶  RPC Provider (Infura / Public RPC)
                                  │
                                  └──▶  Ethereum Sepolia Network
```

> 브라우저는 `/api/balance` 만 호출한다.  
> RPC URL, API Key는 서버 내부에서만 사용된다.

---

## 3. 실행 방법

### 3-1. 환경 준비

Java 17, Maven 필요.

RPC URL은 두 가지 방법으로 주입 가능:

**방법 A) 환경변수 (권장)**
```bash
export ETHEREUM_RPC_URL=https://sepolia.infura.io/v3/YOUR_API_KEY
```

**방법 B) application.yml 직접 수정** (로컬 테스트용)
```yaml
ethereum:
  rpc:
    url: https://sepolia.infura.io/v3/YOUR_API_KEY
```

> **Public RPC (API Key 없이 테스트)**  
> `https://ethereum-sepolia-rpc.publicnode.com` — 기본값으로 설정돼 있음.  
> 안정성이 낮아 실제 서비스에는 Infura/Alchemy 사용 권장.

### 3-2. 빌드 & 실행

```bash
# 프로젝트 루트에서
mvn spring-boot:run

# 또는 jar 빌드 후 실행
mvn clean package -DskipTests
java -jar target/eth-balance-checker-1.0.0.jar
```

### 3-3. 접속

- 프론트 페이지: http://localhost:8080
- API 직접 호출: http://localhost:8080/api/balance?address=0x742d35Cc6634C0532925a3b844Bc454e4438f44e

---

## 4. API 명세

### GET /api/balance

| 파라미터 | 타입   | 설명          |
|----------|--------|---------------|
| address  | String | Ethereum 지갑 주소 (0x + 40자리 hex) |

**성공 응답 (200)**
```json
{
  "address": "0x742d35Cc6634C0532925a3b844Bc454e4438f44e",
  "balance": "0.031",
  "unit": "ETH",
  "network": "Sepolia Testnet"
}
```

**오류 응답**

| 상태 코드 | 원인                  |
|-----------|-----------------------|
| 400       | 주소 형식 오류         |
| 429       | Rate Limit 초과        |
| 500       | RPC 호출 실패 등       |

---

## 5. 보안 설계 설명

### ① RPC URL 환경변수 관리
- `application.yml`의 `${ETHEREUM_RPC_URL:fallback}` 패턴으로 외부 주입.
- 프론트 코드, 응답 바디 어디에도 RPC URL이 노출되지 않음.
- Git에 API Key를 커밋하지 않아도 되는 구조.

### ② 주소 형식 검증
- 정규식: `^0x[0-9a-fA-F]{40}$`
- 잘못된 형식의 주소로 불필요한 RPC 호출이 나가지 않도록 선제 차단.
- 서버와 클라이언트 양쪽에서 검증 (Defense in Depth).

### ③ 동일 주소 캐시 (30초 TTL)
- `ConcurrentHashMap<String, CacheEntry>` 사용.
- 같은 주소를 30초 안에 반복 조회할 때 RPC를 재호출하지 않음.
- RPC Provider API 호출 횟수를 줄여 비용·부하 절감.
- Redis 없이도 구현 가능한 간단한 방식. 단일 인스턴스 환경에서 충분.

### ④ IP별 Rate Limit (분당 30회)
- `ConcurrentHashMap<String, RateBucket>` 기반 슬라이딩 윈도우.
- 1분 기준으로 카운터를 리셋.
- `synchronized` 블록으로 동시 요청 시 카운터 정합성 보장.
- 남용/스크래핑 시도를 기본 차단.

### ⑤ 요청 로그 기록
- 모든 요청: `address`, `clientIp` 기록 (SLF4J + Logback).
- Rate Limit 초과, 검증 실패, RPC 오류를 레벨별로 구분 (`WARN`, `ERROR`).
- 실제 배포 시 로그를 ELK나 CloudWatch로 수집해 이상 탐지 가능.

---

## 6. 남용 방지 전략 상세

| 위협 시나리오               | 대응 방법                                     |
|-----------------------------|-----------------------------------------------|
| API Key 유출                | RPC URL은 서버 환경변수에만 존재              |
| 동일 주소 반복 조회 (DDoS) | 30초 캐시로 RPC 호출 차단                     |
| 무차별 주소 스캔            | IP당 분당 30회 Rate Limit                     |
| 잘못된 주소 형식 전달       | regex 검증으로 RPC 호출 전 차단              |
| 이상 패턴 감지              | 로그 기록 → 외부 모니터링 시스템 연동 가능   |

**Rate Limit 확장 방향**: 단일 인스턴스에서는 ConcurrentHashMap으로 충분.  
다중 인스턴스(클러스터) 환경에서는 Redis + Lua Script 방식으로 전환 필요.

---

## 7. 기술 선택 이유

| 선택                  | 이유                                                                  |
|-----------------------|-----------------------------------------------------------------------|
| web3j 미사용          | JSON-RPC는 단순 HTTP POST. 라이브러리 없이도 구현 가능하며 동작 원리가 명확해짐 |
| RestTemplate          | WebClient 대비 단순. 동기 블로킹 방식으로 코드 흐름이 직관적          |
| ConcurrentHashMap     | Redis 없이 단일 JVM 내에서 thread-safe 캐시·Rate Limit 구현           |
| Public RPC (기본값)   | API Key 없이도 즉시 테스트 가능하도록 fallback 설정                   |
| Thymeleaf             | 별도 빌드 없이 서버 사이드 렌더링. 간단한 데모에 적합                |
