# CLAUDE.md

의류 이커머스 백엔드. Kotlin 1.9 / Spring Boot 3.2 / Java 17, MySQL(JPA), Redis(Redisson), Kafka, Debezium.

## 명령어

```bash
docker-compose up -d            # MySQL, Redis, Kafka, Kafka Connect, Kafka UI(:8090)
./gradlew bootRun               # :8080, Swagger는 /swagger-ui.html
./gradlew test                  # integration 태그 제외
./gradlew testIntegration       # @Tag("integration")
./gradlew testIntegrationNoRedis # redis-required 태그 제외
./gradlew test --tests "*ClassName*"
./gradlew jacocoTestReport
```

- `test` 태스크는 `ignoreFailures = true`라서 **BUILD SUCCESSFUL이어도 테스트가 실패했을 수 있다.** 출력이나 `build/reports/tests/`를 확인할 것.
- 통합 테스트는 `localhost`의 MySQL(`hhplus_ecommerce_test`)과 Redis(6379)에 붙는다. 컨테이너를 먼저 띄울 것. Kafka가 없으면 테스트는 끝나도 Gradle이 몇 시간씩 종료되지 않으니 `zookeeper kafka`도 같이 띄운다.
- 태그 없는 `@SpringBootTest`도 있어서 `./gradlew test`도 인프라가 필요할 수 있다.
- 테스트 설정은 `src/test/resources/application-test.yml`. `src/main/resources`에도 같은 이름의 파일이 있다.

## 구조

`src/main/kotlin/io/hhplus/ecommerce/`

```
presentation/     컨트롤러, 요청·응답 DTO
application/      usecases → services, saga, events, listeners, schedulers
domain/           엔티티와 비즈니스 규칙
infrastructure/   persistence(entity/repository/adapter), repositories(인터페이스), kafka, lock
config/, exception/
```

- 흐름: Controller → UseCase → Service → Domain → Repository.
- 저장소는 `infrastructure/repositories`의 인터페이스를 `persistence/adapter`가 JPA로 구현한다. 예외: `OutboxEvent`는 domain 클래스가 곧 JPA 엔티티다.
- 업무 예외는 `EcommerceException`(errorCode, statusCode)을 상속한다. `ApiControllerAdvice`가 응답으로 바꾼다.

## 주요 흐름

- **주문:** `OrderCreationService`가 재고를 예약하고 `PENDING` 주문을 만든다.
- **쿠폰 발급:** `POST /api/v1/coupons/issue` → Kafka `coupon.issuance.requested` → `CouponIssuanceConsumer` → Redis INCR + DB 저장.
- **결제:** 구현이 둘이다. `PaymentProcessingService`(단일 트랜잭션)와 `PaymentSagaOrchestrator`(SAGA + Outbox).
- **Outbox:** `outbox_events` INSERT → Debezium(`debezium-outbox-connector.json`) → `outbox.event.ORDER` → `OrderPaidEventConsumer`.

## 알려진 문제 (2026-12-13 코드 읽기 기준, 실행 검증 안 함)

고치면 이 목록에서 지울 것.

- 결제를 호출하는 컨트롤러가 없다. 두 결제 구현 모두 HTTP로는 도달하지 않는다.
- 랭킹 판매량은 `PaymentExecutor`에서만 쌓인다. 위 이유로 HTTP 요청으로는 랭킹이 갱신되지 않고, SAGA 경로에는 랭킹 갱신이 아예 없다.
- Redisson 분산 락은 `PaymentService`에서만 쓰는데, 이것도 컨트롤러가 호출하지 않는다.
- SAGA 보상의 `COUPON_USE`는 로그만 남기고 쿠폰을 복구하지 않는다.
- SAGA `execute`가 `@Transactional`인데 보상은 `REQUIRES_NEW`라, 잔액이 중복 복구되거나 락 대기가 생길 수 있다.
- DB 이름 불일치: `application.yml`은 `hhplus_ecommerce`, docker-compose와 Debezium 설정은 `hhplus_ecommerce_test`.
- 재고 예약 만료를 실행하는 `@Scheduled`가 없다.
- `com/hhplus/ecommerce/config/OpenApiConfig.kt`는 컴포넌트 스캔(`io.hhplus.ecommerce`) 밖에 있다.
- 쿠폰 발급의 Redis 대기열 방식(`CouponUseCase.issueCoupon`, `CouponIssuanceScheduler`)은 컨트롤러가 쓰지 않는다.

## 문서

전체 아키텍처(흐름, Redis 키, Kafka 토픽, 스케줄러): https://app.notion.com/p/4354c1332e65817c8829c367fe7251fa

`docs/`에 요구사항, API 명세, ERD(`data-models.md`), 구현 보고서가 있다. 코드와 다르면 코드가 맞다.
