# 의류 이커머스 백엔드

Kotlin 1.9 · Spring Boot 3.2 · Java 17 · MySQL · Redis · Kafka · Debezium

## 실행과 테스트

```bash
docker compose up -d mysql redis zookeeper kafka
./gradlew bootRun
./gradlew test                    # integration 태그 제외
./gradlew test --tests '*ClassName*'
./gradlew testIntegration         # integration 태그만 실행
./gradlew testIntegrationNoRedis  # 통합 테스트 중 redis-required 태그 제외
```

- `test`는 `ignoreFailures = true`다. 빌드가 성공해도 콘솔이나 `build/reports/tests/`에서 실패 건수를 확인한다.
- 태그 없는 `@SpringBootTest`도 있어 기본 테스트에 MySQL, Redis, Kafka가 필요할 수 있다.
- 앱 기본 DB는 `hhplus_ecommerce`, Compose와 테스트는 `hhplus_ecommerce_test`다. 실행 전에 연결 대상을 확인한다.
- 테스트 설정은 `src/test/resources/application-test.yml`에 있다. `src/main/resources/`에도 같은 이름의 파일이 있다.

## 코드 탐색

- `src/main/kotlin/io/hhplus/ecommerce/`에서 Controller → UseCase → Service 순으로 요청을 추적한다.
- 비즈니스 규칙은 `domain/`, 저장소 인터페이스는 `infrastructure/repositories/`, JPA 구현은 `infrastructure/persistence/adapter/`에 있다.
- 업무 예외는 `EcommerceException`을 상속하고 `ApiControllerAdvice`에서 응답으로 변환한다.
- 결제 변경 시 `PaymentProcessingService`와 `PaymentSagaOrchestrator` 두 경로를 확인한다.
- 요구사항·API·ERD는 `docs/`, 주요 흐름과 알려진 문제는 [아키텍처 문서](https://app.notion.com/p/4354c1332e65817c8829c367fe7251fa)를 참고한다. 현재 동작은 코드로 확인한다.
