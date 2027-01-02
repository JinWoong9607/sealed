# 실험·의사결정 로그

| 날짜 | 작업 또는 가설 | 선택과 근거 | 변경 전 → 후 | 검증 결과 |
| --- | --- | --- | --- | --- |
| 2026-12-23 | AI 작업 지침 보완 | 임의 설계와 근거 없는 튜닝을 막기 위해 사용자 승인과 k6 실측을 명시하고 OS별 검증 명령을 병기했다. | 명령 표의 검증 항목 4 → 5개, OS별 명령 열 1 → 2개 | Windows에서 `:gateway:test` 실행 결과 `NO-SOURCE`로 테스트 0건. 문서 변경이라 성능 측정은 해당 없음. |
| 2026-12-23 | M1 구현 전 설계 검토 | 서비스 직접 접근과 공개 시각 경합을 고려해 JWT 이중 검증과 DB 시각 기반 공개를 제안했다. 사용자 승인 전이므로 미확정이다. | M1 검토 기록 0 → 1건, 구현 변경 0개 파일 유지 | 발급 클레임·JWKS·라우팅·기존 V1/V2 대조. 설계 검토 단계로 빌드·테스트 미실행, 성능 미측정. |
| 2026-12-23 | M1 인증 승인·구현 | JWKS로 공개키를 받아 각 서비스에서 검증하면 중앙 Redis 세션 조회 의존성과 세션 저장소 단일 장애점(SPOF)을 피한다. 서명 검증 비용과 신규 키 조회 의존성은 남는다. Access Token TTL 15분 동안 즉시 무효화가 어렵다. 향후 Refresh Token 블랙리스트로 재발급을 차단해도 이미 발급한 Access Token은 만료까지 유효하다.  | 검증 지점 0 → 2곳, Gateway 테스트 0 → 2건 작성 | 발급 계약·라우팅 대조, 실행 결과는 아래 최종 검증에 기록. 튜닝 없이 성능 미측정. |
| 2026-12-23 | 오류 응답 테스트 인증 | Stateless 환경에서 클래스 단위 모의 사용자가 전달되지 않아 요청별 테스트 JWT를 주입했다. 운영 인증은 유지한다. | 모의 JWT 적용 0 → 3건 | 최초 3건 모두 401 확인. 재검증은 M1 전체 결과 참조. 성능과 무관해 미측정. |
| 2026-12-23 | M1 도메인 승인·구현 | 조회 시 DB 시각으로 공개를 판정한다. 임의로 긴 지연을 Redis ZSET이나 Kafka Delay 토픽으로 처리할 때 필요한 취소 동기화, 장애 복구 배치, 분산 락을 피한다. 공개 알림은 M2로 분리한다.  공개 직전 TOCTOU와 중복 취소를 막기 위해 단일 조건부 UPDATE 안에서 행 잠금 후 트랜잭션 시작 시각에 고정된 now() 대신 clock_timestamp()를 한 번 읽는다. 예약 중복은 발신자와 멱등키의 UNIQUE 제약 및 요청 지문으로 구분한다.  E2E 암호화는 스팸·불법 내용 신고 시 관리자가 본문을 직접 확인해 제재하기 어렵고 키 관리 비용도 크다. 단일 테이블에 평문을 저장하므로 DB 접근자는 읽을 수 있다. API 권한 검사, DTO와 SQL 프로젝션, 로그 본문 제외로 공개 전 노출을 차단한다.  SealedGiftScheduled와 SealedGiftCanceled는 API 요청의 단일 DB 트랜잭션에 OutboxWriter로 기록한다. 상시 예약 작업은 없고 기존 Relay가 발행한다. 예약과 시간 차가 큰 SealedGiftRevealed는 M2 알림 스케줄러와 함께 설계한다.  | API 0 → 5개, Flyway V2 → V3, 도메인 이벤트 0 → 2종 | PostgreSQL에서 GiftApiTest 7/7 통과. 성능 설정 변경 없이 기능 검증만 수행해 성능 미측정. |
| 2026-12-23 | M1 초기 검증 및 환경 복구 | 공통 JAR 재작성 중 ZIP 오류로 실패한 인증 테스트는 빌드 분리 후 재실행했다. Docker VFS 공간 부족과 Redpanda 쓰기 거부로 테스트 프로세스를 클래스별로 분리하고 테스트 전용 tmpfs를 사용했다. | 인증 성공 0 → 4건, Gateway 0 → 2건, 기존 sealed 테스트 초기 실패 14건 | JDK 17, classes testClasses 성공. 서비스 성능 튜닝이 없어 k6 미실행. |
| 2026-12-23 | M1 전체 검증 | JDK 17, Docker VFS에서 테스트 클래스별 JVM 격리(임시 Gradle init의 forkEvery=1), TEST_REDPANDA_TMPFS=rw,size=8g 사용. 포트 충돌로 DLT와 멱등 소비 테스트 컨테이너가 시작되지 않아 전체 build에서 재실행했다. | sealed-service 21/23 → 23/23, 인증 4/4, Gateway 2/2, 합계 29건 통과·실패 0건·생략 0건 | classes testClasses 및 build 성공. 모듈별 test 최종 호출은 UP-TO-DATE, 기존 XML과 build 실행 결과 대조. common-core 자체 테스트는 NO-SOURCE. 부하·튜닝 작업이 없어 성능 미측정. |
| 2026-12-23 | M1 프로세스 연동 검증 | 기존 포트 점유로 첫 JWKS 응답 확인 실패 후 세 JAR을 18080~18082에서 기동했다. 임시 RSA 키로 발급 계약에 맞춰 서명하고 실제 auth JWKS 및 PostgreSQL을 사용했다. | 완료한 흐름 0 → 1건 | 양쪽 무인증 401, Gateway 경유 예약 201, 수신자 본문 비공개, 취소 204 및 CANCELED 확인. Relay는 이 검증에서 끄고 별도 통합 테스트에서 검증. 기능 검증으로 성능 미측정. |
| 2026-12-25 | M1-02 취소와 공개 경합 | 미커밋 취소의 이전 행을 읽던 문제를 막기 위해 쓰기 가능한 상세 트랜잭션에서 FOR SHARE 후 별도 SELECT로 공개 여부를 재판정한다. PostgreSQL READ COMMITTED 기준이며 경합 시 대기한다. | 취소 커밋 전 시작한 수신자 조회에서 본문 노출 1 → 0건 | GiftApiTest에서 실제 잠금 대기 후 커밋 시 CANCELED·비공개, 롤백 시 REVEALED·공개 확인. 별도 HTTP 지연 재현에서도 취소 204 후 본문 없음. |
| 2026-12-25 | M1-03 DB 오류 보호 | 실패 행이 담긴 원본 예외를 출력하지 않고 오류별 traceId·코드·클래스·SQLState·검증된 제약 이름만 기록한다. Hibernate 오류와 바인드 로깅도 제한했다. | 합성 본문 로그 마커 2 → 0회 | DB CHECK 위반 500, 응답·캡처 로그 마커 제외 확인. 외부 DB·프록시 로그는 별도 관리. |
| 2026-12-25 | M1-01 JWT 오류 계약 | 서버·통신 장애와 잘못된 토큰을 구분한다. 초기 서비스 테스트 1건에서 AuthenticationServiceException이 응답 처리기를 우회해 디코더에서 원인을 보존하며 처리 경로를 변경했다. | 신규 키 조회 장애 시 Gateway 500·서비스 401 → 양쪽 503 | 보안 테스트 5/5 통과. 알 수 없는 kid는 정상 조회 시 401, 서버 장애·연결 단절은 503, 캐시 검증은 200. 캐시 정책 유지. |
| 2026-12-25 | F5 목록과 동시 예약 | 목록 DTO와 SQL에서 본문 필드를 제거하고 동일 키 동시 POST를 회귀 테스트에 추가했다. | 목록 DTO 본문 필드 1 → 0개, 동시 POST 테스트 0 → 2건 | 동일 본문 201/201 같은 ID, 다른 본문 201/409. 각 선물·예약 Outbox 1건. 실제 Gateway HTTP에서도 동일 결과. |
| 2026-12-25 | M1 보완 최종 검증 | JDK 17, Docker, 테스트 전용 tmpfs 및 클래스별 JVM 격리. ./gradlew :auth-service:test :gateway:test :sealed-service:test 후 ./gradlew build 성공 | 통과 29 → 37건(인증 4, Gateway 3, sealed 30), 실패·오류·생략 0건 | Gateway 직전 실행 결과 재사용, 전체 build 테스트 UP-TO-DATE. common-core 자체 테스트 NO-SOURCE. 별도 프로세스 확인은 임시 JWKS 및 PostgreSQL, Relay 비활성. 기능 수정으로 k6·성능 미측정. |
| 2026-12-25 | TDD 작업 지침 도입 | 사용자 지시로 구현 우선에서 테스트 우선으로 전환했다. 기능·버그 수정 전 실제 실패를 확인하고 최소 구현으로 통과시킨 뒤 리팩토링한다. | TDD 절차 0 → 3단계, Red → Green 증적 기록 대상 3곳(커밋 메시지·의사결정 로그·검증 보고) | 문서 2개만 변경. 지침과 변경 범위 대조 및 git diff --check 통과. 문서 변경으로 Red·Green 및 성능 측정은 해당 없음. |
| 2026-12-25 | feat: 공개 대상 선점과 공개 Outbox를 같은 트랜잭션에 기록 | 취소·중복 발행을 방지하기 위해 PostgreSQL 부분 인덱스와 SKIP LOCKED, 기록 시 조건 재검사를 사용한다. giftId 키와 본문 없는 v1 계약을 유지하고 주기·배치는 기존 Relay 기본값을 상속한다. | V3 → V4. ./gradlew :sealed-service:test --tests "*RevealSchedulerTest" Red 4실패(migratesPendingIndex 인덱스 없음, overlappingWorkersSkipLockedAndDrainBacklogAfterRestart·cancellationInProgressAtDeadlineWins·rollbackRestoresEligibility 처리 빈 없음) | Green V4·워커·스케줄러 추가 후 4통과 0실패(첫 Ryuk 포트 충돌 4건은 환경 오류로 제외). 단건 기록 추출 및 워커 단일 빈 전환 후 동일 명령 4통과 0실패. 기능 검증으로 k6·성능 미측정. |
| 2026-12-25 | PR #12 테스트 컨테이너 공유 | 컨텍스트마다 컨테이너 빈을 생성하던 sealed-service 테스트를 JVM당 PostgreSQL·Redis·Redpanda 한 세트로 변경한다. DynamicPropertyRegistrar로 접속 정보만 등록하고 종료는 Ryuk에 맡겨 컨텍스트가 닫혀도 공유 인스턴스가 유지된다. CI 타임아웃 대상은 미확인이고 제한 시간·메모리 설정은 변경하지 않았다. | ./gradlew :sealed-service:test --tests '*ContainerSharingTest' Red independentContextsShareOneContainerSet 두 컨텍스트의 PostgreSQL 객체가 달라 1실패. Green 정적 인스턴스와 접속 정보 등록 후 1통과 0실패.  | ./gradlew :sealed-service:test 첫 실행 Docker VFS 공간 부족 33실패는 환경 오류다. 정리 후 33통과 2실패. 이전 Kafka 레코드로 duplicateEventIsHandledOnlyOnce 처리 수 0, relayPublishesCommittedEventToKafka 복수 레코드. 전용 토픽과 스케줄러 수명 분리 후 35통과 0실패.  리팩토링 후 컨텍스트 종료 전후 실행 상태·컨테이너 ID 검증을 추가했다. ./gradlew build 성공. 인증 4, Gateway 3, 선물 35 총 42통과 0실패. 선물 테스트는 단일 JVM에서 실행했다.  |
| 2026-12-25 | feat: Relay 실패 행 격리와 미발행 지표 추가 | 기존 트랜잭션과 ACK 대기를 유지한다. 실패한 행의 마지막 시도를 정렬에 반영하여 정상 행을 막지 않고 outbox_backlog로 실패·대기량을 조회한다. 선점 분리는 실측 후 검토한다. | V4 → V5. ./gradlew :sealed-service:test --tests "*RelayRecoveryTest" Red 2통과 2실패(poisonDoesNotBlockHealthyRecords·failedHeadYieldsNextBatchAndReportsBacklog 정상 행 발행 0건) | Green 실패 시 다음 행 진행·재시도 순환 후 4통과 0실패. publish 추출 후 동일 명령 4통과 0실패. unreachableBrokerPreservesRowAndRecoveryResends와 brokerAckBeforeRollbackProducesTwoCopiesWithSameEventId에서 재전송과 동일 이벤트 중복 확인. 기능 검증으로 k6·성능 미측정. |
| 2026-12-25 | feat: notify_db에서 공개 이벤트를 이중 멱등 처리하고 DLT 실패 시 재소비 | 별도 알림 서비스에서 (consumer,event_id)와 (recipient_id,gift_id,notification_type) 제약을 같은 트랜잭션에 적용한다. JSON·미지원 버전은 즉시 격리하고 일시 오류는 기존 Blocking Retry를 유지하며 DLT ACK 실패 시 복구를 실패시킨다. | 모듈 4 → 5개. ./gradlew :notification-service:test --tests "*NotificationConsumerTest" Red 4실패(공개 리스너 없음): duplicateAndRegeneratedIdsProduceOneNotification, transientDatabaseFailureRollsBackDedupAndRetries, invalidJsonVersionAndPersistentDbFailureGoToDltThenContinue, failedDltSendDoesNotAdvanceOffset. 앞선 Spy 타입 설정 오류 2회는 Red에서 제외 | Green V1·소비자·오류 분류 추가 4통과 0실패. 토픽 공통화 및 저장 분리 후 동일 명령에 :sealed-service:testClasses 추가, 4통과 0실패. 실제 PostgreSQL 트리거와 Redpanda 사용, DLT 전송 실패는 KafkaTemplate 실패 주입. 기능 검증으로 k6·성능 미측정. |
| 2026-12-25 | feat: JWT 수신자 전용 인앱 알림 목록·미확인 수·읽음 처리 | 인증된 sub로 조회와 갱신을 제한하고 타인 알림은 404, 반복 읽음은 기존 시각을 유지한다. Gateway는 원본 Bearer를 보존하고 두 Servlet 서비스가 같은 JWT/JWKS 정책을 사용한다. | API 0 → 3개. ./gradlew :gateway:test --tests "*GatewaySecurityTest" :notification-service:test --tests "*NotificationApiTest" --continue Red 3통과 4실패(routesNotificationListCountAndReadWithBearer·listsOnlyMyMetadataAndPagesById·readIsIdempotentAndOwnerOnly 404, directRequestsRequireJwt 인증 오류 코드 누락) | Green 경로·API·JWT 추가 7통과 0실패. ApiSecurity 공통화 후 같은 명령에 :sealed-service:test --tests "*ApiSecurityTest" 추가 9통과 0실패. 기능 검증으로 k6·성능 미측정. |
| 2026-12-25 | M2 전체 검증 및 실행 가이드 | 공개 권한은 DB 시각 기준으로 유지한다. Relay는 ACK 대기 중 잠금을 유지하며 재시도 시 순서가 바뀔 수 있다. k6 비교 전 성능 변경 없이 기존 설정을 유지했다. | M1 37건 → M2 포함 53건. JDK 17, Docker, ./gradlew :auth-service:test :gateway:test :sealed-service:test :notification-service:test --continue 인증 4·Gateway 4·선물 38·알림 7 통과, 실패·오류·생략 0. ./gradlew build 성공(테스트 UP-TO-DATE, common-core NO-SOURCE) | 별도 로컬 4개 JAR·임시 JWT·PostgreSQL·Redpanda 검증. 첫 tmpfs 권한 문제로 브로커 교체 후 정리 오류, 새 컨테이너 재실행 성공. SQL로 공개 시각을 앞당기고 ACK 후 발행 표시 실패를 트리거로 주입했다. 재전송과 새 eventId 주입 후 처리 이력 2건·알림 1건·취소 공개 0건, 타인 404·본인 204 두 번·미확인 1→0. 다중 호스트 장애와 k6 부하는 미측정. |
| 2026-12-25 | PR #12 수정 후 M2 스택 재검증 | 기존 기능과 TDD 기록을 보존하고 테스트용 Kafka 토픽만 분리했다. PR #12와 최상단 모두 sealed-service 클래스별 JVM 분리를 해제했다. | 53 → 54건. 최상단 ./gradlew build 성공, 인증 4·Gateway 4·선물 39 통과. 알림 7건은 UP-TO-DATE여서 ./gradlew :notification-service:test --rerun 실행, 기존 로컬 클래스별 JVM 분리로 7건 통과 | JUnit XML 총 54통과, 실패·오류·생략 0. 마지막 ./gradlew build 성공(테스트 재사용, common-core NO-SOURCE). GitHub 러너 검증은 사용자 진행 범위다. |
| 2026-12-25 | cc6e3bf M2 k6 v1.0.0 2 VU 10s (실제 10.087초) | Linux 2 CPU 8 GiB, Gateway·JWT·PG17·Redis8·Redpanda, 동일 설정. k6 run --quiet --no-usage-report docs/m2-audit/load.js | 각 API 146건, 14.47 TPS, 상태 오류 0%. p95/p99 ms create 54.29/67.04, detail 44.78/52.26, sent 42.24/51.93, received 36.05/54.44, cancel 42.49/58.82, list 36.76/57.87, unread 39.85/48.36, read 43.63/51.34 | 종료 직후 미발행 21건. docs/m2-audit/vu2.json 및 vu2.csv. 연속 혼합 부하로 독립 최대 처리량은 미측정 |
| 2026-12-25 | cc6e3bf M2 k6 v1.0.0 4 VU 30s (실제 30.040초) | Linux 2 CPU 8 GiB, Gateway·JWT·PG17·Redis8·Redpanda, 동일 설정. k6 run --quiet --no-usage-report docs/m2-audit/load.js | 각 API 1033건, 34.39 TPS, 상태 오류 0%. p95/p99 ms create 53.72/65.29, detail 45.27/55.31, sent 39.79/49.20, received 40.26/50.40, cancel 46.52/60.90, list 42.67/56.55, unread 44.10/54.35, read 38.17/50.12 | 종료 직후 미발행 731건. docs/m2-audit/vu4.json 및 vu4.csv. 연속 혼합 부하로 독립 최대 처리량은 미측정 |
| 2026-12-25 | cc6e3bf M2 k6 v1.0.0 12 VU 45s (실제 45.114초) | Linux 2 CPU 8 GiB, Gateway·JWT·PG17·Redis8·Redpanda, 동일 설정. k6 run --quiet --no-usage-report docs/m2-audit/load.js | 각 API 3071건, 68.07 TPS, 상태 오류 0%. p95/p99 ms create 68.00/81.48, detail 55.57/69.15, sent 51.15/61.86, received 51.33/62.71, cancel 56.92/67.69, list 51.12/62.86, unread 56.60/68.94, read 48.33/57.80 | 종료 직후 미발행 5173건. docs/m2-audit/vu12.json 및 vu12.csv. 연속 혼합 부하로 독립 최대 처리량은 미측정 |
| 2026-12-25 | cc6e3bf M2 추가 감사, 코드·설정 유지 | [실행 절차·증적·수정 제안](m2-audit/README.md). ./gradlew :notification-service:test --tests '*NotificationConsumerTest' --rerun 및 ./gradlew :sealed-service:test --tests '*RevealSchedulerTest' --tests '*RelayRecoveryTest' --rerun | 12통과 0실패. psql -f plans.sql, python poll.py PG컨테이너ID(최초 인자 누락 후 재실행). 10만 건 중 1만 건 만료, 8세션 800건 중복 0, 부분 인덱스 0.076→0.960ms. 알림 20건 조회 시 8만 건 필터, 5.821ms | 본인 204 두 건·타인 404. JWKS 미등록 401·장애 503·캐시 200. DLT 실패 주입 시 오프셋 보호. 잘못된 수신자와 새 ID 동시 유입은 중복 차단 범위 밖 |
| 2026-12-25 | M2 장애와 복구 | docker kill --signal=STOP 및 CONT로 전용 브로커 약 16초 정지. docs/m2-audit/recovery.txt | 부하 종료 후 발행 시각 차이 82.097초. 장애 중 미발행 0→2→0, 공개 기록 약 8.22초 지연. 8,504 ID 대조 시 누락 0, 중복 1. 잘못된 토픽은 8회까지 계속 재시도, 정상 행 1회 성공 | 발행 실패 로그에서 eventId·giftId 확인. 기본 로거 교체, 영구 오류 격리, 선점 분리 및 알림 인덱스 비교 검토. 장기·다중 호스트 및 풀/GC별 기여도 미측정. 변경은 승인 전 보류 |
| 2026-12-25 | fix: 공개 스케줄러 격리와 Kafka 발행 오류 로그 보호 | 공개 스케줄러와 Relay에 독립 실행기를 지정하고 Spring Kafka 기본 실패 리스너를 원문 없는 리스너로 대체한다. 기존 감사 브랜치 위에 쌓으며 main 병합은 별도다. | ./gradlew :sealed-service:test --tests '*InfrastructureTest' --rerun Red 2실패. scheduledTasksUseIndependentPools 단일 풀, producerFailureOmitsKeyAndBody 키·본문 노출. | Green 전용 풀과 리스너 등록 후 2통과 0실패. import 정리 및 안전한 오류 코드 단언 추가 후 같은 명령 2통과 0실패. 장애 전파 실측은 최종 비교 단계에서 수행한다. |
| 2026-12-25 | feat: 발행 시각·상태 및 선물 순서 백필과 부분 인덱스 도입 | Flyway V6~V8로 구 Writer 호환 트리거, 상태·시각 백필과 부분 인덱스를 추가한다. 선물 예약 순서 1, 취소·공개 2이며 동일 키의 중복 순서는 거부한다. 격리 행은 선행 검사 인덱스에서 제외한다. | ./gradlew :sealed-service:test --tests '*DeliveryMigrationTest' --tests '*OutboxWriterTest' --rerun Red 2통과 2실패. backfillLegacyAndPreservePublication 상태 컬럼 부재, savesRowWhenTransactionCommits PENDING 누락. | Green V5→V8 및 Writer 초기화 4통과 0실패. 상태 enum·명시 순서 분리 후 --tests '*RevealSchedulerTest' 포함 첫 실행 7통과 1실패(임시 스키마 인덱스 중복 집계). fixture 종료 시 전용 스키마 정리 후 재검증 8통과 0실패. V9 전 기존 Relay 중단 필수. |
| 2026-12-25 | feat: 짧은 선점 트랜잭션과 토큰 검증·재시도·영구 격리 | V9~11 전 구 Relay를 모두 정지한다. 별도 TX로 선점·복구·토큰 검사를 수행하고 영구 격리는 후속 공개를 허용한다. 이전 미발행 인덱스는 집계용으로 유지한다. 중간 단계이므로 비동기 후속 PR과 함께 배포한다. | ./gradlew :sealed-service:test --tests '*RelayRecoveryTest' --rerun Red 4통과 4실패. permanentErrorIsNotRetried 반복 전송, futureHeadBlocksOnlySameGiftAndExpiredLeaseRecovers 대기 무시, claimCommittedBeforeSendAndStaleAckIgnored 전송 중 TX, quarantineReleasesSuccessorAndManualReplay 집계·격리 미지원. | Green 조건부 상태 전이와 백오프 추가 후 8통과 0실패. ACK 후 DB 실패는 결과 TX 제약으로 주입. RetryPolicy와 설정 분리 후 --tests '*DeliveryMigrationTest' --tests '*OutboxRelayTest' 추가 10통과 0실패. 신규 수치는 비교 전 실험값이다. |
| 2026-12-25 | perf: 제한된 비동기 Kafka 발행과 연속 배치 처리 | 동일 키는 선행 확인, 다른 키는 제한된 CompletableFuture로 전송한다. timeout 후에도 원본 전송이 끝날 때까지 슬롯을 유지하며 전용 Relay 스레드가 완료된 순서로 결과를 반영한다. | ./gradlew :sealed-service:test --tests '*RelayRecoveryTest' --rerun Red 8통과 2실패. independentGiftsOverlapButSuccessorWaits 직렬 대기, drainWithoutWaitingForAnotherTick 한 배치만 처리. | Green 비동기 ACK 큐와 반복 선점 후 10통과 0실패. Dispatcher와 bounded executor 분리 후 --tests '*InfrastructureTest' --tests '*OutboxRelayTest' 추가 13통과 0실패. 기존 100건·1초 설정 유지, 새 슬롯·반복 수는 실측 대상이다. |
| 2026-12-25 | perf: 알림 목록과 미확인 집계 인덱스 추가 및 늦은 재전송 검증 | 알림 목록과 미확인 집계에 V2 인덱스를 도입한다. 격리된 Scheduled가 Revealed 뒤에 오거나 공개 이벤트가 동일·새 ID로 재전송돼도 기존 알림과 읽음 시각 유무를 유지한다. | ./gradlew :notification-service:test --tests '*NotificationConsumerTest.indexMembershipAndReplayAfterQuarantine' --rerun Red 1실패. V1에 두 인덱스 없음. | Green V2 적용 후 1통과 0실패. manualReplayPreservesSingleReadNotification 및 listingAndUnreadIndexesAreMigrated로 분리 후 --tests '*NotificationConsumerTest' 6통과 0실패. 쓰기 비용은 후속 실측에서 비교한다. |
| 2026-12-25 | P1 timed 2 VU 10.082s 1256건 | Linux 2 CPU 8 GiB, k6 1.0.0 docs/m2-audit/load.js. ee47864 → timed(16슬롯), p95/p99 ms create 54.29/67.04→52.42/61.20, detail 44.78/52.26→43.31/56.31, sent 42.24/51.93→39.56/50.65, received 36.05/54.44→31.78/41.13, cancel 42.49/58.82→50.15/57.03, list 36.76/57.87→33.87/45.05, unread 39.85/48.36→39.31/47.84, read 43.63/51.34→32.88/46.33 | HTTP TPS 115.79→124.57, API별 14.47→15.57, 오류율 0%, 종료 잔량 21→0건 | docs/m2-p1/timed/vu2.json 및 CSV. 혼합 폐쇄형 부하이며 개별 최대 처리량 미측정 |
| 2026-12-25 | P1 timed 4 VU 30.060s 9800건 | Linux 2 CPU 8 GiB, k6 1.0.0 docs/m2-audit/load.js. ee47864 → timed(16슬롯), p95/p99 ms create 53.72/65.29→52.17/69.63, detail 45.27/55.31→38.23/54.35, sent 39.79/49.20→35.88/50.34, received 40.26/50.40→35.88/50.86, cancel 46.52/60.90→41.95/53.49, list 42.67/56.55→37.83/50.99, unread 44.10/54.35→32.75/50.80, read 38.17/50.12→36.66/48.32 | HTTP TPS 275.10→326.02, API별 34.39→40.75, 오류율 0%, 종료 잔량 731→0건 | docs/m2-p1/timed/vu4.json 및 CSV. 혼합 폐쇄형 부하이며 개별 최대 처리량 미측정 |
| 2026-12-25 | P1 timed 12 VU 45.069s 31008건 | Linux 2 CPU 8 GiB, k6 1.0.0 docs/m2-audit/load.js. ee47864 → timed(16슬롯), p95/p99 ms create 68.00/81.48→58.22/68.92, detail 55.57/69.15→49.69/59.03, sent 51.15/61.86→44.52/54.45, received 51.33/62.71→44.52/53.83, cancel 56.92/67.69→49.34/58.33, list 51.12/62.86→44.52/53.09, unread 56.60/68.94→45.43/55.45, read 48.33/57.80→42.83/52.15 | HTTP TPS 544.58→688.01, API별 68.07→86.00, 오류율 0%, 종료 잔량 5173→4685건 | docs/m2-p1/timed/vu12.json 및 CSV. 혼합 폐쇄형 부하이며 개별 최대 처리량 미측정 |
| 2026-12-25 | P1 timed 장애·계획 | 발생→발행 p95/최대 77.813/82.161초 → 26.505/27.670초. 공개 8.220→0.278초, idle in transaction 약 6.83→표본 최대 0.0초 | 알림 첫 페이지·커서·미확인·읽음 5.821/0.195/2.775/0.076 → 6.424/0.046/1.039/0.103ms. V1→V2 재현 INSERT 10만 292.106→432.846ms, 읽음 1천 5.305→5.751ms, 전체 인덱스 10149888→14909440 bytes | V5 표현식→새 선점 후보 SELECT 0.128→0.786ms. docs/m2-p1/timed/compare.txt, plans.txt, summary.txt |
| 2026-12-25 | P1 fixed 2 VU 9.532s 1168건 | Linux 2 CPU 8 GiB, k6 1.0.0 docs/m2-audit/load.js. ee47864 → fixed(16슬롯), p95/p99 ms create 54.29/67.04→58.38/62.51, detail 44.78/52.26→39.43/53.18, sent 42.24/51.93→38.51/46.79, received 36.05/54.44→35.79/48.05, cancel 42.49/58.82→44.97/58.27, list 36.76/57.87→44.45/56.18, unread 39.85/48.36→43.00/50.46, read 43.63/51.34→42.16/49.15 | HTTP TPS 115.79→122.53, API별 14.47→15.32, 오류율 0%, 종료 잔량 21→0건 | docs/m2-p1/fixed/vu2.json 및 CSV. 혼합 폐쇄형 부하이며 개별 최대 처리량 미측정 |
| 2026-12-25 | P1 fixed 4 VU 27.095s 8264건 | Linux 2 CPU 8 GiB, k6 1.0.0 docs/m2-audit/load.js. ee47864 → fixed(16슬롯), p95/p99 ms create 53.72/65.29→50.28/60.57, detail 45.27/55.31→41.04/49.75, sent 39.79/49.20→38.90/49.03, received 40.26/50.40→37.94/47.92, cancel 46.52/60.90→44.56/53.24, list 42.67/56.55→39.04/47.55, unread 44.10/54.35→38.63/47.61, read 38.17/50.12→37.91/47.60 | HTTP TPS 275.10→305.00, API별 34.39→38.12, 오류율 0%, 종료 잔량 731→0건 | docs/m2-p1/fixed/vu4.json 및 CSV. 혼합 폐쇄형 부하이며 개별 최대 처리량 미측정 |
| 2026-12-25 | P1 fixed 12 VU 37.127s 24568건 | Linux 2 CPU 8 GiB, k6 1.0.0 docs/m2-audit/load.js. ee47864 → fixed(16슬롯), p95/p99 ms create 68.00/81.48→59.62/71.95, detail 55.57/69.15→51.26/64.22, sent 51.15/61.86→46.24/56.29, received 51.33/62.71→45.28/55.76, cancel 56.92/67.69→50.87/63.22, list 51.12/62.86→45.21/57.75, unread 56.60/68.94→45.48/54.74, read 48.33/57.80→44.02/53.60 | HTTP TPS 544.58→661.73, API별 68.07→82.72, 오류율 0%, 종료 잔량 5173→3295건 | docs/m2-p1/fixed/vu12.json 및 CSV. 혼합 폐쇄형 부하이며 개별 최대 처리량 미측정 |
| 2026-12-25 | P1 fixed 장애·계획 | 발생→발행 p95/최대 77.813/82.161초 → 21.950/23.240초. 공개 8.220→0.875초, idle in transaction 약 6.83→표본 최대 0.0초 | 알림 첫 페이지·커서·미확인·읽음 5.821/0.195/2.775/0.076 → 6.637/0.036/1.111/0.080ms. V1→V2 재현 INSERT 10만 280.486→385.547ms, 읽음 1천 4.945→5.593ms, 전체 인덱스 10149888→14909440 bytes | V5 표현식→새 선점 후보 SELECT 0.082→0.545ms. docs/m2-p1/fixed/compare.txt, plans.txt, summary.txt |
| 2026-12-25 | P1 candidate 2 VU 10.077s 1168건 | Linux 2 CPU 8 GiB, k6 1.0.0 docs/m2-audit/load.js. ee47864 → candidate(4슬롯), p95/p99 ms create 54.29/67.04→51.05/108.10, detail 44.78/52.26→37.59/58.99, sent 42.24/51.93→43.34/63.67, received 36.05/54.44→38.80/46.26, cancel 42.49/58.82→41.23/52.80, list 36.76/57.87→38.47/47.02, unread 39.85/48.36→41.77/49.89, read 43.63/51.34→40.74/56.03 | HTTP TPS 115.79→115.91, API별 14.47→14.49, 오류율 0%, 종료 잔량 21→0건 | docs/m2-p1/candidate/vu2.json 및 CSV. 혼합 폐쇄형 부하이며 개별 최대 처리량 미측정 |
| 2026-12-25 | P1 candidate 4 VU 30.068s 9080건 | Linux 2 CPU 8 GiB, k6 1.0.0 docs/m2-audit/load.js. ee47864 → candidate(4슬롯), p95/p99 ms create 53.72/65.29→51.77/65.13, detail 45.27/55.31→41.80/54.65, sent 39.79/49.20→37.85/49.64, received 40.26/50.40→38.58/50.74, cancel 46.52/60.90→45.17/57.67, list 42.67/56.55→39.98/53.89, unread 44.10/54.35→40.28/50.43, read 38.17/50.12→39.84/51.90 | HTTP TPS 275.10→301.98, API별 34.39→37.75, 오류율 0%, 종료 잔량 731→658건 | docs/m2-p1/candidate/vu4.json 및 CSV. 혼합 폐쇄형 부하이며 개별 최대 처리량 미측정 |
| 2026-12-25 | P1 candidate 12 VU 45.054s 26696건 | Linux 2 CPU 8 GiB, k6 1.0.0 docs/m2-audit/load.js. ee47864 → candidate(4슬롯), p95/p99 ms create 68.00/81.48→64.59/79.01, detail 55.57/69.15→53.57/66.40, sent 51.15/61.86→48.02/58.74, received 51.33/62.71→48.47/59.85, cancel 56.92/67.69→54.05/66.52, list 51.12/62.86→47.30/62.93, unread 56.60/68.94→49.13/63.86, read 48.33/57.80→46.94/58.91 | HTTP TPS 544.58→592.53, API별 68.07→74.07, 오류율 0%, 종료 잔량 5173→5912건 | docs/m2-p1/candidate/vu12.json 및 CSV. 혼합 폐쇄형 부하이며 개별 최대 처리량 미측정 |
| 2026-12-25 | P1 candidate 장애·계획 | 발생→발행 p95/최대 77.813/82.161초 → 62.853/65.855초. 공개 8.220→0.168초, idle in transaction 약 6.83→표본 최대 0.0초 | 알림 첫 페이지·커서·미확인·읽음 5.821/0.195/2.775/0.076 → 6.687/0.038/1.407/0.079ms. V1→V2 재현 INSERT 10만 224.486→357.786ms, 읽음 1천 4.656→5.479ms, 전체 인덱스 10149888→14909440 bytes | V5 표현식→새 선점 후보 SELECT 0.089→0.550ms. docs/m2-p1/candidate/compare.txt, plans.txt, summary.txt |
| 2026-12-25 | [P1 최종 비교](m2-p1/results.md) 및 [재현 절차](m2-p1/README.md) | 기존 ee47864 증적에서 check.py 로그·영구 재시도 검사 2실패, idle 자동 표본은 제외. 변경 후 timed 42,064건·fixed 34,000건·candidate 36,944건을 재대조해 모두 통과 | ./gradlew :notification-service:test 후 ./gradlew build 성공. 인증 4·Gateway 4·선물 48·알림 9 총 65통과 0실패·오류·생략. 알림은 직전 실행 재사용. ACK 지연 시 세 실험 각각 누락 0·중복 1, producer payload 로그 0 | 4슬롯보다 16슬롯의 처리량·잔량이 좋아 실험 기본값 유지. 12 VU 누적, 첫 페이지 PK 8만 행 제외, 인덱스 쓰기 비용 증가가 남았다. 쿼리 분리 단독 8.238ms, VACUUM 후 ID 선조회 0.093ms는 별도 진단이며 API에는 미적용. 신규 시간 설정은 운영 최적값 미확정 |
| 2026-12-27 | 세션 전환 및 토큰 절약 하네스 추가 | 작업 맥락을 보존하고 반복 검증과 긴 로그에 드는 비용을 줄이기 위해 인계 시점, 테스트 범위, 중간 보고 방식을 정했다. | 해당 섹션의 지침 0 → 3개 | 요청 문구 3개와 표 형식을 확인했다. 문서만 변경해 빌드와 테스트는 생략했고 토큰 절감량은 실제 작업에 적용하기 전이라 미측정이다. |
| 2026-12-27 | [M2 로컬 재측정](m2-p1/local-retest.md) 및 M4 리팩토링 이관 | 50 VU부터 처리량이 정체되고 Outbox 소진 속도(평균 169.97건/초)가 적재 속도를 따라가지 못해 Relay 배치·인플라이트·단건 `finish` 업데이트 구조 개선을 M4로 이관했다. | 50 → 100 VU에서 HTTP TPS 2,156.63 → 2,154.36, 선물 생성 p95 56.75 → 134.45ms, 부하 종료 직후 → 307.04초 후 미발행 69,096 → 16,856건 | Windows JVM 17·WSL2 Docker 단일 PC에서 k6 `docs/m2-audit/load.js`를 10·50·100 VU로 각각 30·60·60초 실행한 결과 296,864건 중 기대 상태 코드 불일치는 0건이었다. 원본은 로컬 `build/m2bench/retest/sealed-m2-results.zip`에 모았다. |

## 2026-12-27 KST — M3-1 결제 원장과 상태 전이

- 기준 main `6d12809`. sealed-service의 payment 패키지에 결제 시도별 상태 6개를 정의했다. V12는 원장 1개만 추가한다. 기존 선물은 변경하지 않는다. 시도 UUID를 PG 요청 식별자로 재사용하고 선물별 요청 키는 실패 후에도 보존한다. 새 키로 재시도할 수 있는 경우는 명시적 FAILED뿐이다. 승인 시점에 공개 기한이 지났다면 REFUND_PENDING으로 바로 이동할 수 있다. 환불 완료 후에도 같은 선물을 다시 결제할 수 없다.
- D3에 따라 PostgreSQL 부분 유일 인덱스로 선물별 FAILED 이외 시도를 최대 1건으로 제한한다. 후속 결제 처리에서는 요청 키, DB 조건부 전이, PG 멱등 키를 함께 사용한다. Redis 락은 DB 제약을 대체할 수 없고 락 만료와 장애 복구 경로가 늘어난다. M4에서 동일 k6 시나리오와 Prometheus 지표로 DB 락 대기가 병목임을 확인할 때만 Redisson을 비교한다. 이번 단계는 API 연결 전이므로 성능은 미측정이다.
- D5 후속 변경 근거를 확인했다. 현재 GiftService.schedule은 생성 즉시 SealedGiftScheduled(순번 1)를 기록하고 cancel은 취소 시 순번 2를 기록한다. GiftRepository의 FOR SHARE 이후 상세 조회와 목록은 취소 여부와 공개 시각만으로 공개를 판단한다. RevealWorker의 선점과 기록 조건에도 결제 확인이 없다. 따라서 새 미결제 선물을 도입할 때 이 경로들을 함께 변경해야 한다. 기존 선물은 결제 행이 없으므로 결제 행의 부재만으로 미결제를 판정할 수 없다. 이번 PR은 신규 미결제 선물 생성을 활성화하지 않는다.
- Corretto 17에서 JUnit Console `execute -c com.roqhrcl.sealed.payment.PaymentStatusTest`로 onlyDefinitiveFailureAllowsAnotherAttempt와 unknownCanResolveButCannotRestart를 실행했다. PaymentStatus 부재로 2건 실패 후 enum 구현으로 2건 통과, 리플렉션 제거 후 2건 통과, 실패 0건이다.
- PostgreSQL 17에서 V11까지 적용한 뒤 `psql -v ON_ERROR_STOP=1 < /tmp/ledger.sql`로 FAILED 뒤 UNKNOWN을 넣고 중복 시도를 검사했다. payments 부재로 1건 실패, V12 후 1건 통과했다. 동일 정책의 저장소 회귀 테스트는 PaymentLedgerTest의 preservesLegacyGiftAndRejectsInvalidAmount와 onlyFailedReleasesGiftButNeverItsKey다. `./gradlew :sealed-service:test --tests '*Payment*Test'` 실행 결과 V11에서 테이블 부재로 4건 중 2건 실패, V12 추가 후 4건 통과했다. CHECK 위반(23514)과 중복 키 예외를 구분하고 approvalCanRequireImmediateCompensationAndRefundIsFinal을 추가한 후 5건 통과, 실패 및 건너뜀 0건이다.
- 전체 `./gradlew build` 1회는 Docker VFS 공간 부족으로 notification-service PostgreSQL 생성에 실패했다(9건 중 6건 실패). sealed-service 별도 실행에서도 Redpanda가 디스크 부족으로 발행을 거부해 4건 실패 확인 후 중단했다. 기존 `TEST_REDPANDA_TMPFS=rw,size=8g`로 모듈을 순차 실행했다. `:notification-service:test` 9건, `:sealed-service:test` 51건(임시 init에서 별도 PostgreSQL을 쓰는 PaymentLedgerTest 제외), 앞서 분리 검증한 원장 2건, auth 4건, gateway 4건으로 중복 제외 70건 통과했다. 전체 build 성공 여부는 미확인이다.

## 2026-12-27 KST — M3-2 결제 API와 결과 재조회

`feat/m3-1-payment-ledger`의 `c8bcb75`에서 분기했다. V12까지의 마이그레이션은 유지하고 sealed-service에 V13을 추가했다.

### 요청과 멱등 처리

- 발신자는 `POST /api/sealeds/{giftId}/payments`에 `Idempotency-Key`(영문·숫자·하이픈·밑줄 1~255자)와 정수 금액만 담은 JSON을 보낸다. `{"amount":700}`의 700은 테스트 값이다. 운영 가격이 정해지지 않아 `payment.amount` 또는 `PAYMENT_AMOUNT`가 양수로 설정되지 않으면 새 결제는 503으로 거절한다. 금액이 다르면 400이고 원장에는 서버 가격만 쓴다.
- 발신자별 키에 선물 ID와 금액을 각각 8바이트 정수로 직렬화한 SHA-256 fingerprint를 저장한다. 재전송은 이전 결제의 현재 상태를 돌려주며 다른 입력은 409다. FAILED만 새 키로 다시 결제할 수 있다. 수신자와 제3자는 결제를 시작하거나 조회할 수 없다.
- 첫 트랜잭션은 선물 잠금을 획득한 뒤 DB 시각으로 기한과 취소 여부를 검사하고 PROCESSING과 요청 키를 함께 저장한다. V12 부분 유일 인덱스와 V13 발신자·키 기본 키가 서로 다른 경합을 차단한다. 트랜잭션 밖에서 결제 UUID로 Mock PG를 호출한다. PG는 같은 결제 UUID에 한 번만 결과를 저장하고 금액을 대조한다. 같은 PostgreSQL을 사용하지만 PG 영수증은 독립적으로 커밋하므로 후속 로컬 롤백과 재시작에도 보존된다.
- 두 번째 트랜잭션은 선물을 먼저 잠그고 현재 상태를 다시 읽는다. 승인 가능 시 선물 확정, 조건부 원장 변경과 기존 순번 1 Outbox 기록을 함께 커밋한다. 승인과 취소가 경합하거나 승인 확인 시 공개 기한이 지나면 REFUND_PENDING을 남긴다. 결제 후 취소도 같은 원장에 전액 환불 의무를 기록한다. 실제 환불 실행과 Redis 입장 검사는 후속 범위다.

### D5 변경 근거

기존 선물은 이미 예약됐으므로 V13의 payment_pending 기본값은 false다. GiftRepository.insert는 신규 선물에 true를 명시한다. GiftService.schedule에서 즉시 발행하던 SealedGiftScheduled를 결제 확정으로 이동했다. 미결제 취소는 수신자에게 예약된 적이 없어 순번 2 취소 이벤트도 발행하지 않는다. 발신자는 PAYMENT_PENDING을 볼 수 있다. 수신자에게는 목록, FOR SHARE 잠금 대상과 대기 후 새 스냅샷의 본문·행 조회 모두에서 미결제를 제외한다. RevealWorker는 선점과 기록 양쪽에서 미결제를 제외해 기한이 지난 미결제 건이 기존 예약 공개를 막지 않게 한다. Outbox 릴레이와 소비자 계약은 유지한다.

### 장애 주입과 복구

`payment.pg.mode`는 APPROVE(기본), DECLINE(확정 거절), TIMEOUT(승인 후 응답 유실), ERROR(거절 결과 응답 유실)를 지원한다. 장애 모드는 서버에서만 바꾼다. TIMEOUT은 `payment.pg.timeout-ms`(기본 1000ms)만큼 응답 지연을 모사한다. `GET /api/sealeds/{giftId}/payments/{key}`와 주기 작업은 PROCESSING·UNKNOWN을 UUID로 조회만 한다. 영수증이 없으면 확정 실패로 추정하지 않으므로 첫 커밋 이후 PG 호출 전 프로세스가 종료된 건은 UNKNOWN으로 남을 수 있다. `payment.reconcile.enabled` 기본값은 true, `interval-ms`는 5000ms, `batch-size`는 100건이다. 위 설정은 기능 검증용 기본값이며 한계 처리량과 지연은 M4 k6에서 측정한다.

### 검증

Corretto 17, PostgreSQL 17, Redis 8, Redpanda v24.2.7에서 `TEST_REDPANDA_TMPFS=rw,size=8g ./gradlew :sealed-service:test --tests '*PaymentApiTest'`를 사용했다. 최초 5건과 취소·권한 검사를 포함한 8건에서 각각 전부 실패했다. 결제 경로 404와 생성 직후 예약 이벤트가 원인이었다. 결제 처리와 예약 조건 변경 후 unpaidIsPrivateAndApprovalSchedulesOnce, timeoutBlocksRetryUntilLookup, failureReleasesOnlyForNewKey, concurrentDifferentKeysChargeOnce, lateApprovalRequiresRefund 등 8건이 통과했다. 추가 회귀 검사 12건 중 sameSenderCannotReuseKeyForAnotherGift와 rejectsUnrecognizedPaymentInputs가 각각 409·400 대신 200으로 실패했다. 발신자별 요청 fingerprint와 입력 검증을 적용한 뒤 12건 통과, 실패 0건이었다. outboxFailureRollsBackConfirmationButLookupRecoversReceipt로 예약 확정 롤백 후 영수증 복구도 확인했다.

PG 호출을 담당하는 PaymentService와 트랜잭션 경계를 가진 PaymentStore를 분리했다. Docker VFS 용량을 고려해 `./gradlew :sealed-service:test --tests '*PaymentLedgerTest'`로 V13 이전 데이터 호환과 timeoutDoesNotLoseApprovalOrPermitAmountChange 등 3건을 분리 검증했다. `TEST_REDPANDA_TMPFS=rw,size=8g ./gradlew -I /tmp/separate.gradle :sealed-service:test`의 임시 init은 PaymentLedgerTest만 제외했다. concurrentSameKeyAndRepeatedRecoveryUseOneReceipt, canceledDuringUnknownGoesDirectlyToRefund, unpaidGiftCannotBlockOrJoinLegacyReveals를 포함한 66건이 통과했다. 합계 69건 통과, 실패·오류·생략 0건이다. 요청에 따라 전체 build와 PR 생성은 수행하지 않았다.

## 2026-12-27 KST — M3-3 구현 전 선택 검토

기준은 M3-2 `1f43c4d`다. Redis ZSET과 Lua, 별도 만료 인덱스, 설정 가능한 정원과 TTL, DB 결제 조회·복구 분리는 확정됐다. Gateway의 `/api/sealeds/**`는 선물 하위 결제·대기열 경로를 포함한다. PaymentStore.reserve는 요청 재전송과 DB 시각을 검사하고 finish는 기한 경과 승인을 REFUND_PENDING으로 보낸다. 아래 비교는 승인 전 예상이며 실측이 아니다.

| 결정 | 대안 | 효과와 비용 |
| --- | --- | --- |
| 이미 입장한 뒤 Redis 장애 | 서명 토큰과 DB 사용 기록(추천) | 발급된 권리로 첫 결제를 진행할 수 있다. 서명키 관리, 재사용 차단과 이탈 시 폐기 기록이 필요하다. |
| 동일 | Redis 원자 검증·소비 | 이탈 즉시 무효화하기 쉽다. 장애 시 첫 결제도 503이므로 정책 완화가 필요하다. |
| 동일 | DB 입장권 등록·소비 | 장애 중 검증과 폐기를 DB로 처리한다. 승급마다 쓰기와 저장소 간 실패 보정이 필요하다. |
| 슬롯 반환과 승급 | 결제 종료·이탈 반환 및 요청·주기 회수(추천) | 대기자가 요청하지 않아도 진행한다. 유휴 시에도 Redis 호출이 있다. |
| 동일 | 종료·이탈 반환 및 요청 시만 회수 | 유휴 비용이 적지만 다음 요청이 올 때까지 승급이 지연된다. |
| 동일 | TTL·이탈 반환 및 주기 회수 | 결제 완료 후 반환 실패 처리가 단순하나 빈 슬롯 재사용이 늦어진다. |
| 환불 재시도 | 기존 PaymentReconciler에 별도 배치 추가(추천) | 기존 설정과 운영 절차를 유지한다. 작업 지연이 서로 전파될 수 있다. |
| 동일 | 독립 스케줄러와 DB 임대 | 여러 워커의 중복 호출을 줄이지만 임대 만료와 복구 상태를 관리해야 한다. |
| 동일 | 독립 스케줄러로 재조회 | 주기를 분리할 수 있지만 여러 워커가 같은 PG 요청을 보낼 수 있다. |

환불은 PG 성공 후 로컬 커밋 실패에도 결제 UUID로 중복 효과가 없는지 확인해야 한다. 승인 전 변경은 검토 기록 1건이며 Red·Green·리팩토링 검증 0건, M4 성능 미측정이다.

### 2026-12-27 M3-3 승인 및 Green 인계

개발자가 A3 / B1 / C3을 승인했다. Redis 승급 후 PostgreSQL에 입장권을 등록해 발급 이후 첫 결제는 Redis 없이 검증하고, 등록 실패 시 같은 토큰에 대해서만 슬롯을 보정한다. 요청과 주기 작업에서 승급하며 결제 처리 종료와 이탈 때 반환한다. 환불은 승인 조회와 별도 스레드에서 실행하고 결제 UUID별 Mock PG 환불 기록으로 재시도 효과를 제한한다. V13 → V14. 설정 기본값은 기능 확인용으로 성능 실측이나 M4 튜닝은 하지 않았다.

JDK 17, WSL Docker 엔진을 유지하고 Windows에서 다음 명령을 사용했다.

```powershell
$env:DOCKER_HOST='tcp://127.0.0.1:2375'
.\gradlew.bat :sealed-service:test --tests '*PaymentApiTest.rejectsForgedAdmission' --tests '*PaymentApiTest.fifoCapAndLeave' --tests '*PaymentApiTest.registrationFailureReturnsSlot' --tests '*PaymentApiTest.waitingPastDeadlineCannotCharge' --tests '*PaymentApiTest.refundRetriesAfterLostResponse' --tests '*InfrastructureTest.refundsHaveDedicatedThread' --rerun
```

- 최초 Docker 연결 실패 6건은 제외했다. Red 6건 실패. rejectsForgedAdmission은 403 대신 200, fifoCapAndLeave·waitingPastDeadlineCannotCharge·refundRetriesAfterLostResponse는 입장 경로 404, registrationFailureReturnsSlot은 DB 테이블 부재, refundsHaveDedicatedThread는 전용 풀 부재였다.
- Green 과정에서 Redis 스크립트 생성자 컴파일 오류와 queueScheduler 빈 이름 충돌을 수정했다. 재실행 XML은 PaymentApiTest 5건과 InfrastructureTest 1건 통과, 실패·오류·생략 0건이다. 등록 거절 후 다른 선물 즉시 입장, 환불 성공 후 로컬 갱신 실패와 재처리, 풀별 실제 실행 스레드를 확인했다.
- 세션 전환 기준에 따라 여기서 인계한다. feat/m3-3-payment-queue 기준 1f43c4d, 미커밋, PR 미생성. 기존 PaymentApiTest의 pay 도우미가 아직 토큰을 보내지 않는다. 기존 멱등·권한·경합 검증을 유지하며 정비하고 Redis 장애, 동시 승급과 이탈, TTL 만료, PG 자체 실패를 검증해야 한다. 특히 Redis 승급과 DB 쓰기 사이 이탈·만료 경합, 두 저장소 만료 시각 차이, 기존 스케줄러와 테스트 간 간섭을 검토한다. 리팩토링 및 :sealed-service:test :gateway:test, 문서 갱신, 커밋과 push가 남았다. 기존 docs/m2-local-2026-12-27.md는 제외한다.

2026-12-27 · [M3-3 작업 인계](m3-3-handoff.md)를 0건에서 1건으로 추가했다. 기존 JUnit XML 2개에서 신규 6건 통과를 재확인했고 내부 링크 16개를 검사했다. 문서만 변경해 테스트 재실행과 성능 측정은 생략했다.

### 2026-12-27 M3-3 최종 회귀 검증 및 마무리

- 승인 조합 A3 / B1 / C3의 선택 근거를 구현과 테스트로 마감했다.
  - **A3 (Redis 승급 + DB 입장권 등록·소비)**: 서명키 운영 대신 `payment_admissions`에 발급·소비·폐기 상태를 기록해 이력을 단일 DB에서 추적하고, 발급 후 Redis가 중단돼도 첫 결제·조회·복구·동일 키 재전송이 이어지도록 했다. DB 등록 실패 시 동일 토큰 슬롯만 보정 반환하며, 보상 반환이 Redis 단절로 유실돼도 만료 시 회수한다.
  - **B1 (결제 종료·이탈 즉시 반환 + 요청·주기 만료 회수)**: 정상 완료·이탈 직후 후속 대기자를 즉시 승급시키고, 비정상 이탈은 요청 경로와 `QueueScheduler`가 만료 인덱스로 회수한다. 반환은 토큰 세대를 대조해 지연 반환이 새 입장권을 지우지 못하게 했다.
  - **C3 (독립 스레드 환불 워커 + 미처리 행 재조회)**: `RefundReconciler`를 `refundScheduler` 전용 풀에 분리해 환불 지연이 `PaymentReconciler`에 전파되지 않게 했고, `mock_pg_refunds`의 결제 UUID 기본 키로 동시 워커·로컬 갱신 실패 재시도에서도 환불 효과를 1건으로 제한했다.
- 변경 전 → 후: Flyway V13 → V14, `sealed-service` 테스트 69건 → 82건(`PaymentApiTest` 26건, `GiftApiTest` 14건, `InfrastructureTest` 3건 등), `gateway` 테스트 4건 → 5건(`routesQueueAndPaymentWithAdmissionHeaders` 추가), 합계 87건.
- 검증(Red → Green):
  - 기존 인계 6건 Red 6실패 → Green 6통과에 더해, 전체 회귀 첫 실행에서 `GiftApiTest.confirm`이 `Admission-Token`을 보내지 않아 5건이 Red 실패(`expected:<PAID> but was:<403>`)했다. `GiftApiTest.confirm`에 `/payment-queue` 입장권 획득을 연동하고 테스트 전용 prefix와 스케줄러 비활성을 적용해 14/14 Green 통과를 확인했다.
  - `PaymentApiTest`는 기존 M3-2 `pay` 흐름을 `withoutToken`(재전송·오류 검증)과 `submit(admit(id), ...)`(신규 결제)로 정비하고, `rejectsMissingOtherGiftOtherUserAndConsumedToken`, `redisUnavailableOnlyBlocksEntry`, `dbExpiryDoesNotStrandSlot`, `expiredWaiterAndConcurrentPromotion`, `leaveWhileRegisteringRevokesLateInsert`, `lostCompensationEventuallyReleases`, `failedRefundDoesNotBlockNextAndConcurrentRetryIsIdempotent`까지 26/26 통과했다.
  - 초기 전체 실행에서 WSL2의 `systemd-timesyncd`와 `hv_utils` 충돌로 ±30초 시계 점프가 발생해 시계 의존 테스트(`GiftApiTest.invalidRequestsAndConflictingReplay`, `OutboxRelayTest`, `RelayRecoveryTest`, `redisUnavailableOnlyBlocksEntry`)가 환경 오류로 실패했다. 테스트 동안만 WSL2 시계를 호스트 RTC와 동기화·고정(종료 후 복원)하고 `.\gradlew.bat :sealed-service:test :gateway:test --rerun`을 실행한 결과 `sealed-service` 82건(실패·오류·생략 0), `gateway` 5건(실패·오류·생략 0), 합계 87건 통과를 JUnit XML로 확인했다.
  - 미검증 범위: 전체 `./gradlew build`, `:auth-service:test`, `:notification-service:test`, M4 k6 부하·성능 측정은 이번 작업 범위에서 제외해 미측정이다.

### 2026-12-27 M3-3 k6 부하 비교 (`slots=1` 기준 vs `slots=8, 16` 후보)

- **스크립트·설계 문서·결과 파일**: [docs/m3-3-bench/README.md](m3-3-bench/README.md), [docs/m3-3-bench/load.js](m3-3-bench/load.js), 결과 원본 `build/m33bench/results.json`(로컬 임시). 커밋 `8e4442c`, Windows JDK 17.0.16, k6 v2.4.0, WSL2 Docker(PostgreSQL 17, Redis 8, Redpanda v24.2.7, 측정 중 시계 고정 후 복원), Gateway(`18080`) + Auth + Sealed 3개 JAR. 프로덕션 기본 설정은 변경하지 않았다.
- **부하 시나리오**: 설정별 5 VU 5초 워밍업 및 DB/Redis 초기화 후 `10 / 30 / 60 VU` 각 30초 연속 실행(`선물 생성 → 대기열 진입·20ms 폴링 → 결제 → 10% 취소·환불`).
- **기준(`slots=1, capacity=100`) → 후보(`slots=8, capacity=200` / `slots=16, capacity=200`) 비교**:
  - 10 VU: 완료 결제 TPS `37.0 → 214.7 / 232.0`, 대기→입장 p95 `291 → 36 / 21 ms`, 결제 p95 `22.4 → 26.7 / 30.0 ms`, 폴링 건수 `11,267 → 2,680 / 0`, 429 `0건`.
  - 30 VU: 완료 결제 TPS `37.6 → 232.6 / 255.7`, 대기→입장 p95 `842 → 119 / 88 ms`, 결제 p95 `19.2 → 33.2 / 61.8 ms`, 폴링 건수 `36,830 → 23,454 / 7,549`, 429 `0건`.
  - 60 VU: 완료 결제 TPS `33.3 → 126.0 / 200.1`, 대기→입장 p95 `1,895 → 806 / 294 ms`, 결제 p95 `23.0 → 65.8 / 70.4 ms`, 폴링 건수 `72,145 → 45,500 / 30,976`, 429 `0건`.
  - 자원 표본(`docker stats`, 60 VU 종료 직후): PG CPU `1.98% → 11.52% / 20.37%`(메모리 `141 → 174 / 186 MiB`), Redis CPU `0.12~0.19%`(메모리 `9.8~12 MiB`), PG 연결 수 `11`(HikariCP 기본 10 + 측정 세션 1).
- **정합성·오류·발견된 병목**:
  - 전체 40,625건 완료 결제에서 중복 비실패 결제(`dupNonFailed`) **0건**, `create`/`pay`/`cancel` 오류율 **0%**.
  - **동시 등록 경합 오류 발견**: `slots=8`(총 4건: 10 VU `join` 1건 0.015%, 60 VU `poll` 3건 0.007%)과 `slots=16`(총 4건: 30 VU `join` 1건·`poll` 1건, 60 VU `poll` 2건)에서 희귀 오류가 발생해 종료 후 미소비 입장권(`1~2건`) 및 잔여 Redis 슬롯(`1건`)이 남았다. 동일 `(gift_id, token)`에 대한 동시 `register()` 호출 시 `payment_admissions`의 `token UNIQUE` 충돌 또는 경합 처리 보완 후보로 식별했다.
  - **폴링·풀·환불 상한 확인**: 60 VU에서 대기 VU의 `GET /payment-queue`가 매번 `checkOwner` DB 조회를 수행해 기본 HikariCP 풀(10)과 경합하며 `paidTps`가 하락했고(`slots=8`: 232.6→126.0, `slots=16`: 255.7→200.1), `slots=16`에서는 환불 발생률(약 23건/초)이 `RefundWorker` 기본 상한(100건/5초 = 20건/초)을 초과해 종료 6.5초 뒤 `REFUND_PENDING` 395건이 남았다. 설정 변경 및 코드 수정은 승인 전 보류한다.

### 2026-12-28 M3-3 `PaymentQueue.register()` 동시 등록 경합 TDD 수정 및 k6 재검증

- **원인과 선택 근거**: `PaymentQueue.register()`의 기존 `INSERT ... ON CONFLICT(gift_id) DO UPDATE`는 `gift_id` PK만 충돌 대상으로 다루어, 승급 스레드와 폴링 스레드가 동일 `(gift_id, token)`을 동시 등록할 때 `payment_admissions_token_key(token)` UNIQUE 제약 위반(`23505`)이 발생했다. 예외 처리가 해당 토큰의 Redis 슬롯을 해제하고 503을 반환해 `join`/`poll` 오류(총 8건)와 미소비 입장권(`1~2건`)·잔여 Redis 슬롯(`1건`) 누수로 이어졌다. V14 스키마나 프로덕션 기본 설정을 바꾸지 않고 `INSERT ... ON CONFLICT DO NOTHING`(전체 유니크 제약 흡수) → 미등록 시 만료·소비 이전 토큰 조건부 `UPDATE` → 동시 삭제 대비 `INSERT` 1회 재시도 구조(`persistAdmission`)로 변경하고, `registered(gift, token)`가 `consumed OR expires_at > clock_timestamp()`를 확인하게 해 진행 중 결제의 조기 슬롯 해제도 차단했다. HikariCP·폴링·`RefundWorker` 튜닝은 M4 범위로 미변경했다.
- **TDD 검증 (Red → Green → 리팩토링)**:
  - **Red**: `PaymentApiTest.concurrentRegisterForSameAdmissionSucceedsWithoutLeakingSlot` 작성 후 `$env:DOCKER_HOST='tcp://127.0.0.1:2375'; .\gradlew.bat :sealed-service:test --tests "*PaymentApiTest.concurrentRegisterForSameAdmissionSucceedsWithoutLeakingSlot" --rerun` 실행 → 1건 실패(`AssertionFailedError at PaymentApiTest.java:543`, `expected: 200 but was: 503`, 최초 WSL 미기동 환경 오류는 제외).
  - **Green**: `PaymentQueue.register()`에 `ON CONFLICT DO NOTHING` + 조건부 `UPDATE` + `registered()` 적용 후 동일 명령 재실행 → 1통과 0실패.
  - **리팩토링 및 회귀 검증**: `persistAdmission`/`insertAdmission`/`replaceStaleAdmission` 분리 및 소비 후 재진입·지연 등록 회귀 테스트 `concurrentReregisterAndLateRegisterPreserveActiveSlot` 추가 후 WSL2 시계 동기화·고정 상태에서 `.\gradlew.bat :sealed-service:test :gateway:test --rerun` 실행 → `sealed-service` 84건(기존 82→84), `gateway` 5건, 합계 89건 통과, 실패·오류·생략 0건(전체 `./gradlew build`, `:auth-service:test`, `:notification-service:test`는 이번 범위 외 미실행).
- **k6 재측정 전/후 비교**:
  - **스크립트·환경·결과 파일**: [docs/m3-3-bench/load.js](m3-3-bench/load.js) 및 [docs/m3-3-bench/README.md](m3-3-bench/README.md)(수정 전 실측 증거 `ce85fde` 보존 후 6절 추가), 결과 원본 `build/m33bench/results-after-fix.json`(수정 전 `build/m33bench/results.json` 보존). Windows JDK 17.0.16, k6 v2.4.0, WSL2 Docker(PG17·Redis8·Redpanda v24.2.7, 측정 중 시계 고정 후 복원), Gateway(`18080`) + Auth(`18082`) + Sealed(`18081`), 설정별 5 VU 5초 워밍업·초기화 후 `10 / 30 / 60 VU` 각 30초 연속 실행.
  - **`cand_s8_c200` (`slots=8, capacity=200`) 전 → 후**:
    - 10 VU: 완료 결제 TPS `214.7 → 192.6`, 대기→입장 p95 `36.0 → 38.0 ms`, 결제 p95 `26.7 → 39.2 ms`, `join`/`poll`/`pay` 오류율 `0.015%/0/0 → 0/0/0`.
    - 30 VU: 완료 결제 TPS `232.6 → 203.0`, 대기→입장 p95 `119.0 → 138.0 ms`, 결제 p95 `33.2 → 38.7 ms`, 오류율 `0/0/0 → 0/0/0`.
    - 60 VU: 완료 결제 TPS `126.0 → 160.0`, 대기→입장 p95 `806.1 → 383.0 ms`, 결제 p95 `65.8 → 47.3 ms`, 오류율 `0/0.007%/0 → 0/0/0`, 직후 Redis `active` `2 → 0`.
    - 정합성(6.5초 후): 총 오류 `4 → 0건`, `dupNonFailed` `0 → 0`, 잔여 Redis `active`/`waiting` `1/0 → 0/0`, 미소비 입장권 `2 → 0건`(전체 포함 `0`), PG CPU `11.52% → 11.88%`(메모리 `174 → 139 MiB`), Redis CPU `0.19% → 0.17%`, PG 연결 `11`.
  - **`cand_s16_c200` (`slots=16, capacity=200`) 전 → 후**:
    - 10 VU: 완료 결제 TPS `232.0 → 237.5`, 대기→입장 p95 `21.0 → 20.0 ms`, 결제 p95 `30.0 → 28.9 ms`, 오류율 `0/0/0 → 0/0/0`.
    - 30 VU: 완료 결제 TPS `255.7 → 265.0`, 대기→입장 p95 `88.0 → 81.0 ms`, 결제 p95 `61.8 → 60.1 ms`, 오류율 `0.013%/0.013%/0 → 0/0/0`, 직후 Redis `active` `1 → 0`.
    - 60 VU: 완료 결제 TPS `200.1 → 246.9`, 대기→입장 p95 `294.0 → 217.0 ms`, 결제 p95 `70.4 → 58.9 ms`, 오류율 `0/0.006%/0 → 0/0/0`, 직후 Redis `active` `2 → 0`.
    - 정합성(6.5초 후): 총 오류 `4 → 0건`, `dupNonFailed` `0 → 0`, 잔여 Redis `active`/`waiting` `1/0 → 0/0`, 미소비 입장권 `1 → 0건`(전체 포함 `0`), `REFUND_PENDING` `395 → 595건`(M4 범위 미변경), PG CPU `20.37% → 18.41%`(메모리 `186 → 155 MiB`), Redis CPU `0.17% → 0.14%`, PG 연결 `11`.
  - **요약**: 총 39,290건 완료 결제에서 `create`/`join`/`poll`/`pay`/`cancel` 오류율 **0%**, `dupNonFailed` **0건**, 잔여 입장권·Redis 슬롯 **0건** 확인. `baseline_s1_c100`은 오류·누수 0건이었던 기준선으로 이번 재측정에서는 제외했다.

### 2026-12-28 M4 웹 데모 기반 — 데모 전용 로그인 API 분리 및 Bulletproof React SPA 1차 구현

- **선택과 근거**:
  - **데모 로그인 API 격리 (`auth-service` + `gateway`)**: 일반/운영 프로필에서 임의 토큰 발급 경로가 노출되지 않도록 `DemoAuthController`를 `@Profile("demo")`로 격리하고, `DemoAccount` 열거형(`sender`=1, `recipient`=2)의 사전 정의 키만 허용해 `userId` 직접 입력·미등록 키·추가 필드는 모두 `400 INVALID_DEMO_ACCOUNT`로 차단한다. 토큰은 기존 `TokenIssuer`로 발급해 JWKS·`AccessTokens.validator()` 계약을 그대로 유지한다. `GatewaySecurity`는 `POST /api/auth/demo-login`과 `GET /api/auth/demo-accounts` 두 메서드·경로만 제한적으로 `permitAll()`하고 `AUTH_URI`로 라우팅하며, 그 외 `/api/auth/**`와 메서드는 모두 401로 차단한다.
  - **프론트엔드 아키텍처 및 인증 (`frontend/`)**: 사용자 요청에 따라 Bulletproof React 구조(`config/`·`lib/`·`types/`·`components/` → `features/auth`, `features/gifts` → `app/`)로 구성했다. JWT는 XSS 시 영속 탈취 위험을 줄이기 위해 `AuthProvider`의 React 메모리 상태에만 보관하고 Web Storage를 사용하지 않으며, `api-client`가 401을 수신하면 즉시 세션을 정리하고 `/login`으로 이동한다. 로컬 개발은 Vite `/api` → `http://localhost:8080` 동일 출처 프록시를 기본으로 사용하고, 향후 Vercel 호스팅 전환을 위해 `VITE_API_BASE_URL` 오버라이드를 지원한다. 선물 생성은 요청 시작 시 `Idempotency-Key` UUID를 생성해 실패 재시도 시 동일 키를 재사용한다.
- **변경 전 → 후**: `auth-service` 테스트 4 → 8건(데모 로그인·비활성 프로필 4건 추가), `gateway` 테스트 5 → 7건(데모 경로 허용·차단 2건 추가), `frontend/` SPA 및 Vitest 0 → 5건 추가. 성능 설정 변경이 없어 k6는 미측정이다.
- **검증 (Red → Green)**:
  - **백엔드 Red**: `$env:DOCKER_HOST='tcp://127.0.0.1:2375'; .\gradlew.bat :auth-service:test --tests "*DemoAuth*" :gateway:test --tests "*GatewaySecurityTest.*DemoAuth*" --tests "*GatewaySecurityTest.blocksOtherAuth*" --continue --rerun` → `auth-service` 4건 중 3실패(`DemoAuthTest` 3건 404), `gateway` 2건 중 1실패(`permitsDemoAuthEndpointsWithoutBearerAndRoutesToAuth` 401).
  - **백엔드 Green**: `DemoAuthController`/`DemoAccount`/`AuthErrorCode` 및 `GatewaySecurity`/라우트 추가 후 `.\gradlew.bat :auth-service:test :gateway:test --rerun` → `auth-service` 8통과·`gateway` 7통과(실패·오류·생략 0).
  - **프론트엔드 Red → Green**: `cd frontend; npm test` 최초 실행 시 모듈 부재 2스위트 실패(Red) → Bulletproof React 구현 후 `npm test` 2스위트 5통과 0실패(Green, 중간 테스트 쿼리 2건 및 `vite-env.d.ts` 보정 후 재검증), `npm run build`(`tsc -b && vite build`) 성공.
  - **미검증 범위**: 전체 `./gradlew build`, `:sealed-service:test`, `:notification-service:test`, 실제 브라우저 기동 E2E 및 k6 부하는 이번 작업 범위에서 제외해 미실행.

### 2026-12-28 M4 웹 체크아웃·취소/환불·공개/알림 프론트엔드 구현

- **선택과 근거**:
  - **대기열 폴링과 백프레셔 안내 (`features/payments`)**: `POST/GET/DELETE /api/sealeds/{id}/payment-queue`를 연결하고, 대기 중에는 서버 응답 `rank`만 그대로 표시하며 클라이언트에서는 경과 시간 타이머만 갱신해 가짜 순번 감소를 금지했다. `429`(정원 초과)는 연속 재시도 상한(기본 3회)과 잔여 횟수를 안내하고, `503`(이용 불가)은 별도 장애 상태로 구분한다.
  - **입장권 메모리 격리·결제 멱등성·`UNKNOWN` 복구**: 대기열이 반환한 `Admission-Token`은 체크아웃 컴포넌트 메모리에만 보관하고 Web Storage에 쓰지 않는다. 결제 요청 시 `Idempotency-Key` UUID를 1회 발급해 고정하고, 응답 유실(네트워크 오류·5xx)이나 `PROCESSING`/`UNKNOWN` 수신 시 새 키를 만들지 않고 기존 키로 `GET /api/sealeds/{id}/payments/{key}`를 제한 횟수(기본 5회) 재조회한다. `FAILED`로 확정된 경우에만 사용자의 명시적 재결제 버튼에서 새 멱등키를 발급하고 대기열에 재입장하며, `403`(입장권 만료/무효)과 `409`(상태 충돌/중복)를 구분 안내한다.
  - **취소/환불·공개 잠금·알림·타임라인 (`features/gifts`, `features/notifications`, `app/`)**: Bulletproof React 단방향 경계를 유지하기 위해 `app/components/AuthedLayout.tsx`에서 공유 `AppLayout`과 알림 안 읽은 수 배지를 조합했다. 선물 상세(`/gifts/:giftId`)에서 생성·결제/환불·공개/취소 타임라인, 공개 전 취소(`POST /api/sealeds/{id}/cancel`) 후 결제 키 기준 `REFUND_PENDING`→`REFUNDED` 조회, 수신자 공개 전 본문 잠금 및 공개 후 본문 확인을 지원한다. `/notifications`에서 알림 목록·안 읽은 수·읽음 처리(`PATCH /api/notifications/{id}/read`)를 연결했다. 백엔드 코드·설정은 변경하지 않았다.
- **변경 전 → 후**: `frontend/` feature 슬라이스 2 → 4개(`payments`, `notifications` 추가), 라우트 3 → 5개(`/gifts/:giftId`, `/notifications` 추가), Vitest 테스트 5 → 12건. 백엔드 및 성능 설정 변경이 없어 Gradle 빌드·k6는 미실행.
- **검증 (Red → Green → 리팩토링)**:
  - **Red**: `src/features/payments/__tests__/checkout.test.tsx`, `src/app/__tests__/checkout-and-notifications.test.tsx` 작성 후 `cd frontend; npm test` 실행 → 2개 신규 스위트 실패(모듈 부재 1스위트 + 선물 상세 링크 부재 2건 실패).
  - **Green**: `payments`·`notifications`·선물 상세/타임라인/취소 구현 후 `cd frontend; npm test; npm run build` → 4파일 11통과 0실패, `tsc -b && vite build` 성공.
  - **리팩토링 및 재검증**: 중복 날짜 포맷을 `src/lib/date.ts`로 추출하고 결제 응답 유실(네트워크 오류) 복구 테스트 1건 추가 후 `cd frontend; npm test; npm run build` → **4파일 12통과 0실패**, `tsc -b && vite build` 성공.
  - **미검증 범위**: 백엔드 미변경에 따른 Gradle 전체/모듈 빌드, 실제 브라우저·컨테이너 연동 E2E 및 k6 부하 테스트.
- **후속 UI 보완 및 학습 로드맵 추가 (2026-12-28)**: `frontend/`에 Warm Wax-Seal 스타일·반응형 CSS(하단 고정 탭 바 포함)를 적용하고 백엔드 포트폴리오 관점의 코드베이스 학습 로드맵([docs/study-roadmap.md](study-roadmap.md))을 추가했다. `cd frontend; npm test; npm run build` 재검증 → 4파일 12통과 0실패, `tsc -b && vite build` 성공(1.03s). 백엔드·성능 미변경.

### 2026-12-28 M4 k6 성능 비교 (A1 HikariCP · B1 RefundWorker · C1 429 스파이크 · A2 폴링 캐시)

- **스크립트·문서·결과 파일**: [docs/m3-3-bench/load.js](m3-3-bench/load.js), [docs/m4-bench/README.md](m4-bench/README.md), 결과 원본 `build/m4bench/results.json`(A1·B1·C1) 및 `build/m4bench/results-a2.json`(A2). Windows JDK 17.0.16, k6 v2.4.0, WSL2 Docker(PG17·Redis8·Redpanda v24.2.7, 측정 중 시계 고정 후 복원), Gateway(`18080`) + Auth(`18082`) + Sealed(`18081`).
- **A1 (HikariCP `10 → 20`, `slots=16, cap=200, refund=5000ms`, 30/60 VU × 30초)**:
  - 30 VU: 완료 결제 TPS `248.6 → 285.5`(+14.8%), 대기→입장 p95 `100.0 → 78.0 ms`, `queue_poll` p95 `51.2 → 32.9 ms`, 결제 p95 `78.6 → 71.9 ms`.
  - 60 VU: 완료 결제 TPS `224.9 → 266.7`(+18.6%), 대기→입장 p95 `243.0 → 201.0 ms`, `queue_poll` p95 `44.9 → 33.8 ms`, 결제 p95 `66.1 → 62.2 ms`, PG 연결 `11 → 21`, PG 메모리 `167 → 210 MiB`.
- **B1 (`payment.refund.interval-ms` `5000 → 1000`, `slots=16, cap=200, pool=20`, 30/60 VU × 30초)**:
  - 완료 결제 TPS `285.5/266.7 → 272.9/254.1`(-4.4~4.7%), 결제 p95 `71.9/62.2 → 74.8/65.3 ms`, 종료 6.5초 후 `REFUND_PENDING` **`591 → 0건`**(`REFUNDED=1,588`, `mock_pg_refunds=1,588`).
- **C1 (`429` 스파이크: `slots=16, cap=50, pool=20, refund=1000ms`, 80 VU × 30초)**:
  - 진입 12,155건 중 7,262건(59.7%) `429 QUEUE_FULL`(`queue_join` p95 `60.2 ms`), 완료 결제 4,893건(`162.1 TPS`), 오류율 `0%`, `dupNonFailed=0`, 잔여 슬롯·입장권·`REFUND_PENDING` 모두 `0건`.
- **A2 (Redis `owners` 해시 + 단일 Lua `poll`, TDD 및 k6 비교)**:
  - **TDD**: `PaymentApiTest.waitingPollAvoidsDatabaseReadWhileEnforcingOwnership` 작성 후 `$env:DOCKER_HOST='tcp://127.0.0.1:2375'; .\gradlew.bat :sealed-service:test --tests "*PaymentApiTest.waitingPollAvoidsDatabaseReadWhileEnforcingOwnership" --rerun` Red 1실패(`TimeoutException` — `sealed_gifts` 잠금 대기) → `payment-queue.lua` + `PaymentQueue.enter()` 구현 후 `:sealed-service:test --tests "*PaymentApiTest" --rerun` Green 29통과 0실패.
  - **k6 비교**: A2 단독(`pool=10`)은 `slots=16`의 DB 동시 수요를 감당 못해 30/60 VU TPS `199.4/211.6`에 그쳤다. 반면 **A1+A2+B1(`pool=20, refund=1000ms`)** 조합은 동일 조건 A1+B1 대비 60 VU 완료 결제 TPS `254.1 → 268.8`(기준 대비 +19.5%), `wait_to_admit` p95 `209.0 → 191.9 ms`, `queue_poll` med/p95 `13.0/36.4 → 7.3/28.5 ms`, PG CPU `16.88% → 8.33%`로 개선됐고, A2+C1 80 VU 스파이크(`159.2 TPS`, 429 57.7%, `queue_poll` med `21.9 → 10.2 ms`) 포함 전 구간 오류율 **0%**, `dupNonFailed=0`, `owners`/슬롯/입장권/`REFUND_PENDING` **0건**을 확인했다. 기본 설정 반영은 사용자 승인 대기.

### 2026-12-28 M4 경량 PLG 관측성 스택 및 `X-Request-Id` / MDC 추적 구현

- **ELK 대신 PLG(Prometheus + Loki + Promtail + Grafana) 선택 근거**:
  - 로컬 단일 PC/소규모 데모 환경에서 Elasticsearch + Logstash(ELK)는 JVM 힙과 풀텍스트 역색인 메모리 비용이 커 백엔드 4개 서비스·PostgreSQL·Redis·Redpanda와 공존하기 부담스럽다.
  - Loki는 로그 본문 풀텍스트 인덱싱 대신 라벨(`service`, `level`)과 구조화 메타데이터(`traceId`)만 인덱싱해 메모리 점유가 작고, Prometheus(`/actuator/prometheus`)와 같은 Grafana UI에서 메트릭(HikariCP·HTTP RPS/p95·JVM 힙/GC)과 `traceId` 기반 로그를 함께 조회할 수 있다.
  - 기존 `compose.yaml`을 수정하지 않고 `compose.monitoring.yml` + `infra/monitoring/`로 분리해, 기능 개발·테스트 시에는 모니터링 오버헤드 없이 기존 스택만 띄울 수 있게 했다.
- **보안 및 추적 설계**:
  - 4개 서비스(`gateway`, `auth-service`, `sealed-service`, `notification-service`)에 Actuator + Micrometer Prometheus를 추가하되, 최소 노출 원칙에 따라 `GET /actuator/health`, `/actuator/health/**`, `/actuator/prometheus`만 허용(`show-details: never`)하고 나머지 API·메서드는 기존 JWT 인증(`401`/`503`)을 유지했다.
  - `RequestTrace`는 `X-Request-Id`를 `[a-zA-Z0-9._-]{1,64}`로 정규화·검증(CRLF 로그 인젝션 차단)하고, `Gateway` `RequestIdFilter` → Servlet `RequestTraceFilter`(MDC `traceId`) → `OutboxWriter`/`V15__outbox_trace_id.sql` → `OutboxDispatcher`(Kafka `X-Request-Id` 헤더) → `NotificationConsumer`(MDC `traceId`)까지 연결했다. 선물 본문·JWT·비밀값 로깅 금지(M1 원칙)를 유지한다.
- **변경 전 → 후**: 관측성 테스트 0 → 8건 추가(모듈당 2건), Flyway `sealed-service` V14 → V15, 모니터링 Compose 0 → 1개(`compose.monitoring.yml` + Grafana 대시보드 1종). 성능 설정 변경이 없어 k6는 미측정.
- **검증 (Red → Green)**:
  - **Red**: `GatewayObservabilityTest`, `AuthObservabilityTest`, `ObservabilityTest`, `NotificationObservabilityTest` 작성 후 실행 → 4개 모듈 총 8건 중 8실패(Actuator 401/404, `X-Request-Id` 헤더·Outbox `trace_id`·소비자 MDC 미구현).
  - **Green**: `common-core` 추적/Outbox 전파·Actuator 설정·V15 적용 후 `.\gradlew.bat test --rerun` 실행 시 `ObservabilityTest`가 `OutboxRelayTest`의 공유 토픽(`RELAY`)과 충돌해 1건 실패 → 전용 토픽(`outbox-trace-test`) 분리 후 `.\gradlew.bat test` 재실행 → **`auth-service` 10, `gateway` 9, `sealed-service` 86, `notification-service` 11, 총 116통과 0실패·오류·생략**(`common-core:test`는 `NO-SOURCE`).
  - **Compose 검증**: `docker compose -f compose.yaml -f compose.monitoring.yml config --quiet` 통과(`COMPOSE_CONFIG_OK`). 모니터링 컨테이너 실제 기동·스크랩 확인 및 k6는 이번 범위 외 미실행.

### 2026-12-28 M4 튜닝 기본값 반영 및 포트폴리오 문서 마감 (`chore/m4-finalize`)

- **선택과 근거**:
  - [docs/m4-bench/README.md](m4-bench/README.md)의 A1+A2+B1 k6 비교(60 VU 기준 완료 결제 `224.9 → 268.8 TPS(+19.5%)`, `queue_poll` 중앙값 `16.4 → 7.3 ms(-55%)`, `wait_to_admit` p95 `243.0 → 191.9 ms(-21.0%)`, PG CPU `16.88% → 8.33%`, `REFUND_PENDING` `377 → 0건`, 오류·누수 `0`) 근거에 따라 `sealed-service/src/main/resources/application.yaml`의 기본값을 `spring.datasource.hikari.maximum-pool-size: 20` 및 `payment.refund.interval-ms: 1000`으로 반영했다. 대기열 `payment.queue.slots`/`capacity`는 배포 환경별 부하 목표에 따라 주입할 수 있도록 기존 기본값을 유지했다.
  - 전체 테스트 실행 중 `sealed-service`의 단일 공유 Testcontainers PostgreSQL(기본 `max_connections=100`)이 캐시된 다중 `@SpringBootTest` 컨텍스트(각 20풀)로 인해 `FATAL: sorry, too many clients already`(40건 실패)를 일으켜, 테스트 전용 `TestcontainersConfiguration`의 PostgreSQL 컨테이너에만 `max_connections=300`을 지정했다(프로덕션 설정 무변경).
  - 루트 [README.md](../README.md)를 MSA 4개 서비스 + `common-core` + React 데모(`frontend/`) + PLG 관측성(`compose.monitoring.yml` · `X-Request-Id` 전파) + 핵심 기술 결정 + M4 전/후 성능 표 + 최신 로컬 실행·검증 명령 기준으로 마감하고, [docs/m4-bench/README.md](m4-bench/README.md)의 "프로덕션 기본 설정 미변경" 문구를 기본값 반영 완료로 갱신했다.
- **변경 전 → 후**: `sealed-service` 기본값 `hikari.maximum-pool-size` `10(라이브러리 기본) → 20`, `payment.refund.interval-ms` `5000(어노테이션 기본) → 1000`, `sealed-service` 테스트 `87 → 88건`(총 백엔드 `117 → 118건`). 추가 k6 재측정은 동일 파라미터·코드(A1+A2+B1) 실측값을 그대로 반영하므로 미실행(미측정).
- **TDD 검증 (Red → Green → 전체 회귀)**:
  - **Red**: `InfrastructureTest.appliesM4TunedDefaults` 작성 후 `$env:DOCKER_HOST='tcp://127.0.0.1:2375'; .\gradlew.bat :sealed-service:test --tests "*InfrastructureTest.appliesM4TunedDefaults" --rerun` 실행 → 1건 실패(`AssertionFailedError at InfrastructureTest.java:67`, `expected: 20 but was: 10`).
  - **Green**: `sealed-service/src/main/resources/application.yaml`에 `spring.datasource.hikari.maximum-pool-size: 20`, `payment.refund.interval-ms: 1000` 추가 후 동일 명령 재실행 → 1통과 0실패.
  - **전체 회귀 검증**:
    - `.\gradlew.bat test --rerun`에서 공유 PG `max_connections=100` 초과(`sorry, too many clients already`) 40건 실패 확인 → `TestcontainersConfiguration`에 `max_connections=300` 적용 후 `.\gradlew.bat test` 재실행 → **`auth-service` 10, `gateway` 9, `sealed-service` 88, `notification-service` 11, 총 118통과 0실패·오류·생략**(`common-core:test`는 `NO-SOURCE`).
    - `cd frontend; npm test; npm run build` → Vitest **4파일 12통과 0실패**, `tsc -b && vite build` 성공(1.15s).
  - **미검증 범위**: `./gradlew build`(JAR 패키징 단계 포함 전체 빌드) 및 기본값 반영 후 k6 재실행(동일 A1+A2+B1 실측으로 대체).

### 2027-01-01 M5 선물 참여자 채팅 백엔드 구현 (`feat/m5-chat-backend`)

- **기준 브랜치 및 범위**: `origin/main`(`352d896`)에서 분기. Flyway V1~V15는 무변경 유지하고 `V16__create_chat.sql`(`chat_rooms`, `chat_messages`)을 추가했다. `sealed-service`에 REST + STOMP + Redis Pub/Sub 채팅 백엔드를, `gateway`에 `/api/chat/**`, `/api/gifts/*/chat/room`, `/ws/chat` 라우팅을 추가했다.
- **핵심 설계 결정 및 Block.B 한계 개선 근거**:
  1. **Raw WebSocket 단일 처리 대신 REST(쓰기·ACK·복구) + STOMP(실시간 push) 분리**: Raw WS 단일 경로에서는 전송 ACK·재전송 멱등성·HTTP 상태 코드·권한 검증·오프라인 복구를 프로토콜 위에서 직접 재구현해야 해 오류 처리와 클라이언트 상태 머신이 복잡해진다. 쓰기(`POST /api/chat/rooms/{roomId}/messages`)와 빠진 구간 복구(`GET /api/chat/rooms/{roomId}/messages?afterSeq=...`)는 기존 RS256 JWT 인증과 표준 HTTP ACK를 그대로 활용하는 REST로 단일화하고, STOMP(`/ws/chat`, `/topic/chat/rooms/{roomId}`)는 수신 전용 실시간 push 파이프로 제한했다(클라이언트 STOMP `SEND` 프레임은 인터셉터에서 무조건 거부). URL 쿼리 토큰은 로그·프록시 노출 위험이 있어 핸드셰이크 인터셉터에서 차단하고, STOMP `CONNECT`/`STOMP` 프레임의 `Authorization: Bearer <JWT>` 헤더를 기존 `ApiSecurity`의 RS256 `JwtDecoder`로 검증하며 `SUBSCRIBE` 시 방 참여자(선물 발신자·수신자) 인가를 강제한다. WebSocket 세션 단위로 구독하므로 동일 사용자의 멀티 탭·웹/모바일 동시 접속 시 모든 세션이 함께 수신한다.
  2. **채팅방 생성 방식 (`POST /api/gifts/{giftId}/chat/room` 명시적 멱등 생성)**: 메시지 조회 시 lazy 생성은 `GET` 요청이 쓰기 부작용(INSERT)을 일으켜 읽기 전용 트랜잭션·캐시·권한 흐름을 흐린다. 대신 `POST /api/gifts/{giftId}/chat/room`을 `INSERT ... ON CONFLICT (gift_id) DO NOTHING` 후 조회하는 멱등 get-or-create로 두어 발신자·수신자가 동시에 방을 열어도 단일 `chat_rooms` 행으로 안전하게 수렴하게 했다.
  3. **Block.B `afterCommit()` 직발행 유실 위험 → DB 선저장 + `clientMsgId` UNIQUE + 커밋 후 Redis Pub/Sub + `afterSeq` 복구**: 기존 Block.B에서는 `afterCommit()` 직발행이 실패하거나 클라이언트가 일시 단절·기기 전환 중일 때 push가 유실되면 복구 수단이 없었다. 이번 설계에서는 PostgreSQL 커밋을 단일 진실 원천으로 두고 `(room_id, sender_id, client_msg_id)` UNIQUE 제약으로 재전송 중복 저장을 막으며, REST 응답 자체가 `seq`가 포함된 영속 ACK가 된다. 실시간 팬아웃은 기존 Kafka Outbox(1초 폴링 주기 + Kafka 대상) 대신 `TransactionSynchronization.afterCommit()`에서 Redis Pub/Sub 채널(`chat:messages`)로 즉시 발행하는 경로를 택했다. 트레이드오프: Outbox 릴레이를 거치지 않아 실시간 push 지연(수 ms)과 구현 복잡도를 크게 줄인 대신, 커밋 직후 Redis 장애·프로세스 크래시 시 실시간 push 1건이 누락될 수 있으나, 메시지는 이미 DB에 연속 `seq`로 커밋돼 있고 클라이언트가 `seq` 갭 감지 또는 재연결 시 `GET /api/chat/rooms/{roomId}/messages?afterSeq={lastSeq}`로 누락 구간을 정확히 복구할 수 있다. 또한 트랜잭션 롤백이나 멱등 재전송 시에는 발행하지 않는다.
  4. **Block.B `@Transactional` 내부 Redisson `RLock` 해제 순서 위험 → DB 행 잠금 + 원자적 `UPDATE ... RETURNING last_seq`**: Block.B처럼 `@Transactional` 안에서 분산락을 획득·해제하면 DB 커밋 전에 락이 먼저 풀려 다음 스레드가 커밋 전 스냅샷을 읽거나 락 만료로 순서가 역전되는 위험이 있다. 애플리케이션 분산락과 서버 시계 `timestamp` 의존을 완전히 제거하고, 단일 PostgreSQL 트랜잭션 안에서 `SELECT id FROM chat_rooms WHERE id = ? FOR UPDATE`로 방 단위 쓰기를 직렬화한 뒤 fresh `READ COMMITTED` 스냅샷에서 `(room_id, sender_id, client_msg_id)` 멱등성을 재검사하고, 신규 메시지일 때만 `UPDATE chat_rooms SET last_seq = last_seq + 1 WHERE id = ? RETURNING last_seq`를 원자적으로 실행한다. 이로써 멀티스레드 동시 전송에서도 `1..N` 엄격 단조 증가·유일성을 보장하고, 동시 중복 재전송이나 롤백 시 `last_seq` 갭이 발생하지 않는다.
  5. **다중 인스턴스 팬아웃에서 SimpleBroker 한계 → Redis Pub/Sub 채택 (vs Kafka)**: Spring 기본 인메모리 `SimpleBroker`는 요청을 받은 단일 인스턴스의 로컬 WebSocket 세션에만 전달하므로 다중 인스턴스 환경에서 다른 인스턴스에 붙은 탭·기기가 메시지를 받지 못한다. Kafka는 영속 로그와 컨슈머 그룹 파티션 분배 모델이라 "모든 채팅 인스턴스가 모든 브로드캐스트를 수신"하려면 인스턴스별 고유 `group.id` 생성·오프셋 관리·재기동 시 정리 비용이 크다. 반면 이미 영속 저장과 복구는 PostgreSQL이 담당하므로 실시간 브로드캐스트는 비영속 팬아웃에 최적화된 기존 Redis의 Pub/Sub(`chat:messages`)을 사용해 모든 인스턴스의 `RedisMessageListenerContainer`가 수신 후 로컬 `SimpMessagingTemplate`으로 `/topic/chat/rooms/{roomId}`에 전달하도록 단순화했다. (대규모 확장 시 방 단위 샤딩 채널이나 Redis Sharded Pub/Sub으로 확장 가능.)
- **변경 전 → 후**:
  - Flyway 마이그레이션: `sealed-service` V15 → V16(`V16__create_chat.sql` 추가, V1~V15 무변경)
  - API·엔드포인트: 채팅 REST 3개(`POST /api/gifts/{giftId}/chat/room`, `POST /api/chat/rooms/{roomId}/messages`, `GET /api/chat/rooms/{roomId}/messages`), STOMP `/ws/chat`(`/topic/chat/rooms/{roomId}`), Gateway 라우트 2개(`sealed-service-chat`, `sealed-service-chat-ws`) 추가
  - 테스트 수: `gateway` 9 → 11건(+2), `sealed-service` 88 → 95건(+7: `ChatApiTest` 4, `ChatWebSocketTest` 3), 변경 모듈 합계 97 → 106건
  - 성능 지표: 기능 구현 단계로 성능 설정값을 변경하지 않았고 k6 부하 테스트는 미실행(미측정).
- **TDD 검증 (Red → Green → 리팩토링)**:
  - **Red (`gateway`)**: `.\gradlew.bat :gateway:test --tests "*GatewaySecurityTest.routesChat*" --rerun` → 2건 실행, 2실패 (`routesChatRestAndRoomEndpointsWithBearer` 404, `routesChatWebSocketUpgradeAndBlocksNonGetOnWsChat` `WebSocketHandshakeException`).
  - **Red (`sealed-service`)**: `$env:DOCKER_HOST='tcp://127.0.0.1:2375'; .\gradlew.bat :sealed-service:test --tests "*ChatApiTest" --tests "*ChatWebSocketTest" --rerun` → (최초 WSL2 미기동 `DockerClientProviderStrategy` 환경 오류는 Red에서 제외, WSL2 Docker 기동 후 재실행) 7건 실행, 7실패 (`ChatApiTest` 4건 `POST /api/gifts/{giftId}/chat/room` 404, `ChatWebSocketTest` 3건 방 생성 404 및 `/ws/chat` 핸드셰이크 401).
  - **Green**: `V16__create_chat.sql`, `com.roqhrcl.sealed.chat.*`(REST·원자 시퀀스·멱등성·커밋 후 Redis Pub/Sub·STOMP 인증/인가/SEND 차단), `gateway` 라우트 및 `GET /ws/chat` 허용 적용 후
    - `.\gradlew.bat :gateway:test --rerun` → 11통과 0실패·오류·생략.
    - `$env:DOCKER_HOST='tcp://127.0.0.1:2375'; .\gradlew.bat :sealed-service:test --tests "*ChatApiTest" --tests "*ChatWebSocketTest" --rerun` → 7통과 0실패·오류·생략.
  - **리팩토링 및 전체 회귀 검증**: `ChatStompInterceptor`에 STOMP 1.2 `STOMP` 연결 프레임 인증·주체 파싱 방어 추가, `ChatRepository.lockRoom`의 동시 삭제 404 처리 정리, `ChatWebSocketTest`의 `Thread.sleep`을 `SimpUserRegistry` + `Awaitility` 대기로 교체.
    - 첫 전체 회귀 실행에서 WSL2 시계 오차(34초)로 기존 시계 의존 테스트 13건(`GiftApiTest.invalidRequestsAndConflictingReplay`, `ObservabilityTest`, `OutboxRelayTest`, `RelayRecoveryTest` 10건) 환경 오류 발생(신규 채팅 7건은 통과). WSL2 시계를 호스트 UTC와 동기화(오차 1초, 검증 후 `systemd-timesyncd` 복원)하고 `$env:DOCKER_HOST='tcp://127.0.0.1:2375'; .\gradlew.bat :gateway:test :sealed-service:test --rerun` 재실행 → **`gateway` 11통과, `sealed-service` 95통과, 실패·오류·생략 0건**을 JUnit XML로 확인.
    - 최종 `.\gradlew.bat build` 성공(`bootJar` 포함 전체 빌드 통과; `:auth-service:test`·`:notification-service:test`는 `UP-TO-DATE`, `:common-core:test`는 `NO-SOURCE`).
  - **미검증 범위**: 실제 다중 `sealed-service` 컨테이너 간 수동 Redis Pub/Sub 팬아웃 확인, 프론트엔드 UI 연동(범위 제외), k6 채팅 부하/성능 측정, `:auth-service:test`/`:notification-service:test` 강제 재실행(`--rerun`).

### 2027-01-01 M5 채팅 백엔드 k6 부하 테스트 및 정합성 실측 (`perf/m5-chat-k6`)

- **가설·목적**: M5 채팅 백엔드(`5505ece`, 프로덕션 코드·Flyway V1~V16·HikariCP `20` 기본값 무변경)에서 (1) Hot Room 단일 방 집중 쓰기 시 `SELECT ... FOR UPDATE` 행 락 직렬화 병목 지점, (2) Multi Room 50개 방 분산 쓰기의 병렬화 개선 폭, (3) 20% 중복 `clientMsgId` 재전송과 `GET ?afterSeq=` 복구 혼재 시 정합성, (4) Gateway `/ws/chat` STOMP 실시간 push 지연을 실측했다.
- **스크립트·문서·실행 환경·결과 파일**:
  - 스크립트·가이드: [docs/m5-chat-bench/README.md](m5-chat-bench/README.md), [hot-room.js](m5-chat-bench/hot-room.js), [multi-room.js](m5-chat-bench/multi-room.js), [idempotency-recovery.js](m5-chat-bench/idempotency-recovery.js), [stomp-latency.js](m5-chat-bench/stomp-latency.js), [verify.sql](m5-chat-bench/verify.sql)
  - 환경: Windows 11 Pro (Ryzen 7 5700X3D 8C/16T, 31.9 GB RAM), Azul JDK 17.0.16, `k6 v2.4.0`, WSL2 Docker(PostgreSQL 17 `max_connections=200` · Redis 8, 측정 중 시계 고정 후 복원), 단일 인스턴스 `gateway(18080)` + `sealed-service(18081, HikariCP=20)` + `auth-service(18082, demo 프로필)`.
  - 결과 원본: 로컬 `build/m5chatbench/results.json`.
- **실측 비교 수치 (워밍업 5 VU × 5s 후 실행)**:
  - **S1 Hot Room (1개 방, 10 / 50 / 100 VU × 30s)**:
    - 10 VU: `329.8 TPS` (`p50 32.28 / p95 42.14 / p99 55.67 ms`, 오류율 `0.00%`, 9,903건)
    - 50 VU: `328.1 TPS` (`p50 100.12 / p95 279.80 / p99 1,428.83 ms`, 오류율 `0.00%`, 9,893건)
    - 100 VU: `327.4 TPS` (`p50 252.99 / p95 440.60 / p99 1,478.08 ms`, 오류율 `0.00%`, 9,922건)
  - **S2 Multi Room (50개 방, 10 / 50 / 100 VU × 30s)**:
    - 10 VU: `1,121.5 TPS` (**3.40배**, `p50 8.27 / p95 12.28 / p99 15.30 ms`, 오류율 `0.00%`, 33,654건)
    - 50 VU: `1,536.5 TPS` (**4.68배**, `p50 31.77 / p95 44.47 / p99 53.93 ms`, 오류율 `0.00%`, 46,131건)
    - 100 VU: `1,526.2 TPS` (**4.66배**, `p50 64.59 / p95 109.51 / p99 121.80 ms`, 오류율 `0.00%`, 45,870건)
  - **S3 멱등성(20% 중복) + `afterSeq` 복구 (10개 방, 50 VU × 30s)**:
    - 전체 `1,543.0 HTTP TPS` (`fresh 34,243건` p50/p95/p99 `32.89/56.36/76.52 ms`, `dup 8,679건` `22.13/34.78/42.82 ms`, `recover 3,409건` `22.40/34.23/44.70 ms`), 모든 오류율 **`0.00%`**. 사후 10개 방 중간 구간(`floor(maxSeq/2)→maxSeq`) 커서 스캔 **17,125건 누락·역순·중복 0건**.
  - **S4 STOMP 실시간 Push 지연 (Gateway `/ws/chat`, 구독 10 VU + 발행 4 VU × 20s)**:
    - STOMP 연결 `10/10`, REST `1,415건` (`p50 6.11 / p95 7.77 / p99 8.82 ms`) → STOMP 수신 **`14,150/14,150건 (100.0%)`**, 종단 간 push 지연 **`p50 6.00 / p95 8.00 / p99 9.00 ms`**, 오류율 `0.00%`.
- **근거·해석 및 검증 결과**:
  - 전 시나리오 누적 191,031건 저장 메시지(+8,679건 중복 재전송)에서 `verify.sql` 기준 `rooms_with_seq_gap_or_mismatch = 0`, `dup_room_seq_groups = 0`, `dup_client_msg_id_groups = 0`을 확인했다.
  - 단일 방은 `FOR UPDATE` 직렬화로 ~328 TPS가 상한이며 50 VU 이상에서 tail latency(`p99` ~1.4s)가 튀나, 방 분산 시 4.68배(1,536 TPS)까지 선형 확장되고 50→100 VU에서 `HikariCP=20`과 단일 호스트 자원에서 포화됐다. 선물 1:1 채팅 도메인 특성상 현행 설계·기본값을 유지한다.
  - **미측정/미검증**: 다중 `sealed-service` 컨테이너 간 크로스 인스턴스 STOMP 팬아웃, 부하 중 실시간 피크 CPU(`docker stats`는 단계 직후 표본만 수집), 장기 지속 부하.

### 2027-01-02 M5 채팅 실무 방어선 4종 추가 (`feat/m5-chat-hardening`)

- **기준 브랜치 및 범위**: `origin/feat/m5-chat-backend`(`7d5e7f0`)에서 분기. Flyway V1~V16은 무변경 유지하고 `V17__chat_read_cursors.sql`을 추가했으며, `sealed-service` 채팅 경로에 실무 방어선 4종을 반영했다(PR 생성·`main` 병합 미수행, 브랜치 push만 진행).
- **채택한 방어선 4종과 근거**:
  1. **Hot Room 락 대기 상한 (`SET LOCAL lock_timeout`)**: 기존 `ChatRepository.lockRoom(roomId)`의 `SELECT ... FOR UPDATE`는 특정 방에 쓰기가 집중될 때 무한 대기로 HikariCP 커넥션을 고갈시킬 수 있다. 락 획득 직전 같은 트랜잭션 안에서 `SET LOCAL lock_timeout = '<ms>ms'`(기본 `chat.db.lock-timeout-ms=2000`, 커밋·롤백 시 자동 복원)을 실행하고, PostgreSQL `55P03` / `PessimisticLockingFailureException`(`CannotAcquireLockException`)을 HTTP `503 CHAT_LOCK_TIMEOUT`으로 변환해 빠르게 실패(fail-fast)·재시도를 유도했다. 1차 락 없는 멱등 조회·락 후 2차 조회·원자적 `last_seq` 증가 구조는 그대로 유지해 타임아웃 롤백 시에도 시퀀스 갭 0건과 기존 멱등 재전송 무대기를 보장한다.
  2. **유저별 읽음 커서 (`chat_read_cursors`, `last_read_seq`)**: 메시지 행마다 `is_read`를 UPDATE하면 읽음 처리 시 다건 쓰기 증폭과 락 경합이 커진다. 대신 `V17__chat_read_cursors.sql`로 `(room_id, user_id)` 기본 키 테이블을 두고 `PUT /api/chat/rooms/{roomId}/read`(`{ "lastReadSeq": number }`)에서 `INSERT ... ON CONFLICT (room_id, user_id) DO UPDATE SET last_read_seq = GREATEST(chat_read_cursors.last_read_seq, EXCLUDED.last_read_seq)` 1행 갱신으로 단순화해 네트워크 역순·중복 요청에서도 커서 역행을 방지했다. 참여자 검증(미존재 방 404, 비참여자 403)과 범위 검증(`0 <= lastReadSeq <= room.last_seq`, 위반 400)을 강제하고, `PUT /api/chat/rooms/{roomId}/read`와 `ChatRoomResponse`(`POST /api/gifts/{giftId}/chat/room`) 모두 호출 유저 기준 `lastReadSeq`와 `unreadCount`(= `GREATEST(last_seq - last_read_seq, 0)`)를 반환하도록 확장했다. 기존 Gateway `/api/chat/**` 라우트가 `PUT /api/chat/rooms/{roomId}/read`를 그대로 포괄한다.
  3. **STOMP Heartbeat 및 `allowedOrigins` 기본 화이트리스트**: `ChatWebSocketConfig`의 `chat.ws.allowed-origins` 기본값을 `*`에서 `http://localhost:3000,http://127.0.0.1:3000`으로 좁혀(환경변수 확장 가능) CSWSH 위험을 줄였다. 또한 Spring 관리 빈 `ThreadPoolTaskScheduler`(`chatBrokerTaskScheduler`)를 등록해 종료 생명주기를 관리하고 `setHeartbeatValue(new long[]{10000, 10000})`(설정값 `chat.ws.heartbeat-send-ms`/`heartbeat-receive-ms`로 조정 가능)을 적용해 유휴·단절 연결의 좀비 세션 누적을 방지했다.
  4. **연결 중 JWT 만료 재검증 + Redis 고정 윈도우 Rate Limit**: `ChatStompInterceptor`에 `Clock` 주입 경로를 두고 `SUBSCRIBE` 시점에 `JwtAuthenticationToken`의 `Jwt.getExpiresAt()`를 현재 시각과 다시 대조해 만료·누락 시 `MessageDeliveryException("Expired JWT")`로 구독을 차단한다. `POST /api/chat/rooms/{roomId}/messages`에는 `ChatRateLimiter`를 컨트롤러 진입 시점(DB 트랜잭션·커넥션 점유 전)에 배치해 키 `chat:rl:{roomId}:{userId}` 기준 원자적 Lua(`INCR` + 첫 증가/무TTL 시 `EXPIRE`)로 제한(`chat.rate-limit.enabled=true`, `max-requests=20`, `window-seconds=10`, 초과 시 HTTP `429 CHAT_RATE_LIMITED`)한다. **Redis 장애 시 fail-open 정책**: 채팅 원본 저장소는 PostgreSQL이므로 Redis 일시 장애 시 `CHAT_RATE_LIMIT_UNAVAILABLE`(roomId·userId·예외명만 경고 로깅, 본문 미로깅)만 남기고 요청을 통과시켜 전체 채팅 쓰기 중단을 피한다.
- **의도적으로 보류한 항목과 트레이드오프**:
  - **Redis `INCR` / Snowflake 기반 시퀀스 외부화**: 방당 초당 수천 건이 몰리는 오픈채팅에서는 DB row 락 병목을 없애기 위해 시퀀스 발급을 외부화하지만, Redis 장애 시 시퀀스 유실·재동기화 복잡도와 갭 없는 멱등성(`clientMsgId`) 보장이 크게 어려워진다. 선물 1:1 채팅 특성상 PostgreSQL `FOR UPDATE` + `SET LOCAL lock_timeout`으로 단순성과 갭 0건을 유지하는 편이 유리하다.
  - **Kafka 기반 실시간 팬아웃**: Kafka는 영속 스트림·재처리에 강하지만, 모든 채팅 서버 인스턴스가 로컬 WebSocket 세션에 브로드캐스트하려면 인스턴스별 고유 `group.id`와 오프셋 정리 부담이 커진다. 영속 저장·복구는 PostgreSQL + `afterSeq`가 이미 담당하므로 경량 Redis Pub/Sub을 유지한다.
  - **`chat_messages` 월별 파티셔닝**: 수천만~억 건 규모에서 인덱스·VACUUM·보관 주기 삭제에 유리하지만, `(room_id, sender_id, client_msg_id)`·`(room_id, seq)` UNIQUE 제약에 파티션 키(`created_at`)를 포함해야 하고 쿼리 라우팅·파티션 자동 생성 운영 비용이 즉시 늘어난다. 현재 규모에서는 단일 테이블 + 복합 UNIQUE 인덱스를 유지하고, 누적 행 수·인덱스 크기 임계치 도달 시 도입한다.
- **변경 전 → 후**:
  - Flyway 마이그레이션: `sealed-service` V16 → V17(`V17__chat_read_cursors.sql` 추가, V1~V16 무변경)
  - API·설정: `PUT /api/chat/rooms/{roomId}/read` 추가, `ChatRoomResponse`에 `lastReadSeq`·`unreadCount` 필드 추가, `SealedErrorCode` 2건(`CHAT_LOCK_TIMEOUT` 503, `CHAT_RATE_LIMITED` 429) 추가, `chat.ws.allowed-origins` 기본값 `*` → `http://localhost:3000,http://127.0.0.1:3000`
  - 테스트 수: `sealed-service` 95 → 102건(+7: `ChatHardeningTest` 3, `ChatWebSocketTest` +2, `ChatHardeningUnitTest` 2), 전체 모듈 합계 134건(`auth-service` 10, `gateway` 11, `notification-service` 11, `sealed-service` 102)
  - 성능 지표: 기능 방어선 추가 단계이며 기본값(`lock-timeout-ms=2000`, `rate-limit=20/10s`, `heartbeat=10000ms`)은 운영 안전 기본값으로 k6 부하 재측정은 미실행(미측정).
- **TDD 검증 (Red → Green → 리팩토링 → 전체 빌드)**:
  - **Red**: `$env:DOCKER_HOST='tcp://127.0.0.1:2375'; .\gradlew.bat :sealed-service:test --tests "*ChatHardeningTest" --tests "*ChatWebSocketTest.enforcesAllowedOriginsWhitelistAndNegotiatesStompHeartbeat" --tests "*ChatWebSocketTest.rejectsSubscribeWhenJwtExpiresAfterConnect" --rerun` 실행(최초 WSL2 유휴 종료에 따른 `DockerClientProviderStrategy` 환경 오류는 제외) → **5건 실행, 5실패**:
    - `hotRoomLockTimeoutReturns503WithoutBurningSequence`: 락 대기 후 201 반환(503 미변환)
    - `readCursorUsesGreatestPreventsRegressionCalculatesUnreadAndValidatesBounds`: `ChatRoomResponse`의 `lastReadSeq` 부재 및 읽음 커서 API 미구현
    - `rateLimitReturns429OnExceedAndIsolatesUserRoomAndWindow`: 4번째 요청 201 반환(429 미적용)
    - `enforcesAllowedOriginsWhitelistAndNegotiatesStompHeartbeat`: 비허용 Origin(`http://evil.example.com`) 핸드셰이크 미차단
    - `rejectsSubscribeWhenJwtExpiresAfterConnect`: 만료 JWT의 `SUBSCRIBE` 미차단
  - **Green**: V17 마이그레이션, `ChatRepository.lockRoom` `SET LOCAL lock_timeout`·`55P03` 변환, `chat_read_cursors` UPSERT(`GREATEST`)·API·`ChatRoomResponse` 확장, `ChatWebSocketConfig` 화이트리스트·`chatBrokerTaskScheduler`·Heartbeat, `ChatStompInterceptor` `SUBSCRIBE` 만료 재검증(`Clock` 주입), `ChatRateLimiter` Lua 카운터·fail-open 구현 후 `$env:DOCKER_HOST='tcp://127.0.0.1:2375'; .\gradlew.bat :sealed-service:test --tests "*ChatHardeningTest" --tests "*ChatWebSocketTest" --tests "*ChatApiTest" --rerun` → **12통과 0실패**.
  - **리팩토링 및 전체 빌드 검증**: `ChatHardeningUnitTest`(주입 `Clock` 경계값 검증·Rate Limit 비활성화 및 Redis 장애 fail-open 로그 검증 2건)와 락 보유 중 1차 멱등 조회 무대기 검증을 보강해 채팅 테스트 14/14 통과 확인. 전체 `:sealed-service:test` 1차 실행에서 WSL2 시계 오차(35초)로 기존 시계 의존 테스트 8건(`GiftApiTest` 1, `ObservabilityTest` 1, `RelayRecoveryTest` 6) 환경 오류 발생 → WSL2 시계를 호스트 UTC와 동기화(검증 후 `systemd-timesyncd` 복원)한 뒤 `sealed-be` 워크트리에서 `.\gradlew.bat :sealed-service:test` 및 `.\gradlew.bat build` 순차 실행 → **`auth-service` 10, `gateway` 11, `notification-service` 11, `sealed-service` 102, 합계 134통과 0실패·오류·생략**(`common-core:test`는 `NO-SOURCE`), `bootJar` 포함 전체 빌드 통과.
  - **미검증 범위**: 실제 다중 인스턴스/운영 부하에서의 k6 락 타임아웃·Rate Limit 한계치 튜닝 측정.
- **후속 보완 (Vite 5173 기본 Origin 및 `55P03`/`40P01` 로그 분리)**:
  - **선택과 근거**: `frontend/vite.config.ts`가 로컬 개발 포트 `5173`을 사용하므로 `ChatWebSocketConfig` 기본 `chat.ws.allowed-origins`를 `http://localhost:3000,http://127.0.0.1:3000,http://localhost:5173,http://127.0.0.1:5173`으로 확장해 로컬 웹 연동 시 별도 환경변수 없이 동작하게 했다(운영 환경은 `CHAT_WS_ALLOWED_ORIGINS`로 덮어씀). 또한 `ChatRepository.lockRoom`에서 `PessimisticLockingFailureException`을 HTTP `503 CHAT_LOCK_TIMEOUT`으로 일관 응답하되, PostgreSQL SQLState 기준으로 `CHAT_LOCK_TIMEOUT`(`55P03`)과 `CHAT_LOCK_DEADLOCK`(`40P01`) 경고 로그를 `roomId`·`sqlState`·예외 클래스명만으로 분리 기록해 운영 디버깅성과 본문 미로깅 원칙을 함께 지켰다.
  - **TDD 검증 (Red → Green → 리팩토링)**:
    - **Red**: `.\gradlew.bat :sealed-service:test --tests "*ChatWebSocketTest.enforcesAllowedOriginsWhitelistAndNegotiatesStompHeartbeat" --tests "*ChatHardeningUnitTest.lockRoomDistinguishesLockTimeoutAndDeadlockLogsWhileReturning503" --rerun` → 2건 실행, 2실패(`http://localhost:5173` `WebSocketHandshakeException`, `CHAT_LOCK_TIMEOUT`/`CHAT_LOCK_DEADLOCK` 로그 미출력).
    - **Green & 리팩토링**: 기본 Origin 확장 및 `55P03`/`40P01` 로그 분리(Spring 7 deprecated `DeadlockLoserDataAccessException` 제거) 후 `:sealed-service:test` 103통과(기존 102 → 103) 및 `.\gradlew.bat build` 전체 135통과(`auth-service` 10, `gateway` 11, `notification-service` 11, `sealed-service` 103, 실패·오류·생략 0; `common-core:test` `NO-SOURCE`). 성능 미변경으로 k6 미측정.
- **BE/FE 분리 운영 정비 (Gateway HTTP CORS 화이트리스트 · 환경변수 예제 · 운영 가이드)**:
  - **선택과 근거**: 모노레포를 유지한 채 `sealed-be`(BE) / `sealed-fe`(FE) 워크트리와 실행·배포를 분리하기로 결정했다(`sealed-fe`의 미커밋 작업은 보존). 기존 `GatewaySecurity`는 HTTP CORS 설정이 없어 별도 출처 FE(`VITE_API_BASE_URL` 직접 호출 또는 Vercel 등 분리 호스팅)에서 `Authorization`·`Idempotency-Key`·`Admission-Token`·`X-Request-Id` 헤더를 보낼 때 브라우저 프리플라이트(`OPTIONS`)가 `401`로 차단됐다. `GatewaySecurity`에 WebFlux `CorsConfigurationSource`(`gateway.cors.allowed-origins`, 환경변수 `GATEWAY_CORS_ALLOWED_ORIGINS`, 로컬 기본값 `3000` + Vite `5173`, `allowCredentials=false`, 노출 헤더 `X-Request-Id`)를 추가해 허용 Origin 프리플라이트(`200`)와 실제 요청만 통과시키고 비허용 Origin은 `403`, `Origin` 없는 비-CORS `OPTIONS`는 `401`을 유지하도록 했다. `.env.example`에 CORS/WS Origin·업스트림 URI 예제를 추가하고 `docs/be-fe-operations.md`에 로컬 분리 실행·배포 환경변수 계약을 정리했다.
  - **TDD 검증 (Red → Green)**:
    - **Red**: `.\gradlew.bat :gateway:test --tests "*GatewaySecurityTest.handlesCorsPreflight*" --rerun` → 1건 실행, 1실패(`OPTIONS /api/chat/rooms/10/read` 401 반환).
    - **Green**: `GatewaySecurity`에 WebFlux CORS 화이트리스트 추가 및 `routesChatRestAndRoomEndpointsWithBearer`에 `PUT /api/chat/rooms/10/read` 검증 포함 후 `.\gradlew.bat :gateway:test --rerun` → **12통과 0실패·오류·생략**(기존 11 → 12). `:gateway` 및 문서만 변경해 타 모듈 재실행·k6는 미수행(미측정).

### 2027-01-02 README M4 튜닝 코드(A1·A2·B1·C1) 설명 보강 (`main`)

- **선택과 근거**: 루트 `README.md`의 `성능 실측 및 M4 튜닝 결과 (k6)` 표가 사전 정의 없이 `A1`·`A2`·`B1`·`C1` 코드를 사용해 문맥 없이 의미를 파악하기 어려웠다. `docs/m4-bench/README.md`의 실제 실험 정의를 기준으로 `A1`(HikariCP 풀 `10 → 20`), `A2`(Redis `owners` 해시 + 단일 Lua `poll`로 대기 폴링 DB 조회 제거), `B1`(`RefundWorker` 주기 `5000ms → 1000ms`), `C1`(`capacity=50` / `80 VU` 429 스파이크 검증) 요약 표를 비교표 직전에 추가했다.
- **변경 전 → 후**: `README.md` M4 튜닝 항목 정의 표 `0 → 1개`(4항목). 문서만 변경해 코드·테스트·k6 성능 측정은 미실행(미측정). `git diff --check` 통과.

### 2027-01-02 Vite Preview(`:4173`) 기본 Origin 추가 및 채팅 WebSocket `403` 재연결 원인 해소 (`fix/local-preview-origin`)

- **원인과 선택 근거**: `vite preview` 기본 포트(`:4173`)와 별도 프리뷰 프록시 포트(`:4193`)에서 프로덕션 빌드 Lighthouse 실측 중 (1) `:4173`의 브라우저 `POST` 요청이 `403`으로 거절됐고, (2) `:4193`에서 `/ws/chat` WebSocket 업그레이드 `101` 직후 STOMP 재연결이 반복됐다. 라이브 Gateway 로그 확인 결과 Spring Cloud Gateway가 클라이언트 측 `101`을 먼저 수락한 뒤 업스트림 `sealed-service(:8081)`로 `Origin: http://localhost:4193`을 전달했고, `ChatWebSocketConfig` 기본 화이트리스트(`:3000`, `:5173`)에 없는 Origin이라 업스트림이 `403`(`WebSocketClientHandshakeException: Invalid handshake response getStatus: 403`)으로 거절하며 소켓이 즉시 닫힌 것이 원인이었다(STOMP 프로토콜 자체는 정상). 로컬 프로덕션 프리뷰(`npm run preview`)가 별도 환경변수 없이 동작하도록 `GatewaySecurity`와 `ChatWebSocketConfig` 기본 화이트리스트에 `http://localhost:4173,http://127.0.0.1:4173`을 추가하고 `.env.example`·`docs/be-fe-operations.md`를 동기화했다(운영 환경은 `GATEWAY_CORS_ALLOWED_ORIGINS`·`CHAT_WS_ALLOWED_ORIGINS`로 덮어씀).
- **변경 전 → 후**: `gateway.cors.allowed-origins` 및 `chat.ws.allowed-origins` 기본값 4개(`:3000`, `:5173`) → 6개(`:3000`, `:5173`, `:4173`). `:4173` 로컬 실연동에서 POST 로그인 `403 → 200`, 채팅 WebSocket `101→403 재연결 반복 → 연결됨 4초 유지(wsUpgrades=1, wsCloses=0, 403=0)`.
- **TDD 검증 (Red → Green)**:
  - **Red**: `.\gradlew.bat :gateway:test --tests "*GatewaySecurityTest.handlesCorsPreflight*" :sealed-service:test --tests "*ChatWebSocketTest.enforcesAllowedOriginsWhitelistAndNegotiatesStompHeartbeat" --continue --rerun` → **2건 실행, 2실패**(`http://localhost:4173` CORS 프리플라이트 `403`, WebSocket 핸드셰이크 `WebSocketHandshakeException`).
  - **Green**: 기본값에 `:4173` 추가 후 `.\gradlew.bat :gateway:test :sealed-service:test --tests "*ChatWebSocketTest" --rerun` → **`gateway` 12통과, `ChatWebSocketTest` 5통과, 실패·오류·생략 0건**, `:gateway:bootJar`·`:sealed-service:bootJar` 빌드 및 `:4173` 실연동 확인. 전체 `./gradlew build`와 k6는 범위 외 미실행(미측정).

### 2027-01-02 프론트엔드 인증 화면 Lighthouse 모바일 LCP·CLS 최적화 (`perf/frontend-lighthouse`)

- **가설·선택 근거**: 기준 커밋 `38b9eae`의 인증 화면 18회 실측에서 데스크톱은 전 화면 100점이었으나, 모바일 LCP가 `선물함 3.622s`, `선물 상세 3.015s`, `채팅방 3.164s`로 목표(`≤ 2.5s`)를 초과했고 선물함 CLS가 `0.0491`(설치 안내 배너 밀림 `+0.029`)이었다. 정적 부제가 LCP인 `선물 상세`까지 `3.015s`가 걸린 원인이 `main.tsx`의 최상위 `@fontsource-variable/noto-sans-kr` 동적 로드(`44 KiB` CSS + ~`100 KiB` 한글 woff2 대역폭 경합 및 폰트 완료 시 LCP 재계산)와 핵심 경로의 Lazy 청크 직렬 홉임을 확인해 사용자 승인 후 `F1 + R1 + C1`을 적용했다(P2 선물함 활성 탭 대비 `4.39:1` 수정은 LCP 목표 달성 확인 후 보류).
  - **F1 (`main.tsx`, `styles/tokens.css`)**: `@fontsource-variable/noto-sans-kr/index.css` 동적 임포트를 제거하고 영문/숫자는 `Figtree Variable`(2개 woff2, 29.3 kB)을 유지하되 한글 본문은 OS 시스템 산세리프(`Apple SD Gothic Neo`, `Malgun Gothic`, `Noto Sans KR`, `system-ui`) 스택을 사용하도록 변경했다.
  - **R1 (`app/router.tsx`)**: 핵심 진입 화면인 `GiftsRoute`·`GiftDetailRoute`는 정적 임포트로 직렬 Lazy 홉을 제거하고, 무거운 `CreateGiftRoute`(`zod`/RHF)·`ChatRoute`(STOMP)·`NotificationsRoute`만 `React.lazy`로 유지했다.
  - **C1 (`features/gifts/components/GiftList.tsx`, `index.css`)**: `GiftList` 탭 패널(`.gift-list-panel`)에 `min-height: 220px`를 예약해 비동기 목록 로딩 중 하단 `InstallApp` 배너의 수직 이동을 억제했다.
- **실측 환경 및 전/후 비교 (Lighthouse 13.9.1, Chrome, `vite preview :4173` + 실제 Gateway `:8080`, 각 화면·기기별 3회 총 18회 중앙값, 채팅방 WebSocket `연결됨` 유지)**:

| 화면 | 환경 | Performance (전 → 후) | LCP (전 → 후, 목표 ≤ 2.5s) | CLS (전 → 후) | CSS KiB (전 → 후) | 전체 KiB (전 → 후) |
| --- | --- | :---: | :---: | :---: | :---: | :---: |
| 선물함 | 모바일 | `90 → 99` | `3.622s → 2.016s` (-44.3%) | `0.0491 → 0.0119` | `44.1 → 9.4` | `299.8 → 162.7` |
| 선물함 | 데스크톱 | `100 → 100` | `0.701s → 0.204s` (-70.9%) | `0.0183 → 0` | `44.1 → 9.4` | `299.8 → 162.8` |
| 선물 상세 | 모바일 | `94 → 98` | `3.015s → 2.378s` (-21.1%) | `0.0196 → 0` | `44.1 → 9.4` | `276.6 → 163.6` |
| 선물 상세 | 데스크톱 | `100 → 100` | `0.583s → 0.519s` (-11.0%) | `0.0119 → 0` | `44.1 → 9.4` | `276.6 → 163.5` |
| 채팅방 | 모바일 | `93 → 98` | `3.164s → 2.413s` (-23.7%) | `0.0195 → 0.0119` | `45.4 → 10.8` | `260.7 → 176.0` |
| 채팅방 | 데스크톱 | `100 → 100` | `0.615s → 0.569s` (-7.5%) | `0.0119 → 0` | `45.4 → 10.8` | `260.7 → 172.6` |

- **검증 결과**:
  - `cd frontend; npm test` → **5파일 21통과 0실패**
  - `cd frontend; npm run build` → 성공 (`dist/assets/index.css` `130.54 kB → 24.06 kB` / gzip `45.35 kB → 9.29 kB`, 폰트 에셋 120여 개 → `Figtree` 2개)
  - Best Practices 전 화면 100, SEO 전 화면 100, Accessibility 선물 상세 100 · 채팅방 100 · 선물함 97(P2 보류), 채팅방 `:4173` WebSocket `연결됨` 유지(`wsUpgrades=1, wsCloses=0, 403=0`).
  - **미측정/미검증**: 백엔드 코드 무변경으로 Gradle 빌드 및 k6 미실행(미측정). 실기기 모바일 네트워크 환경 측정 미수행.
