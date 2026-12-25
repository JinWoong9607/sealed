# M2 P1 배포 및 재현

기준은 main cc6e3bf, 실측 기준은 docs/m2-audit ee47864다. 감사 기록을 보존하기 위해 해당 브랜치 위에 PR을 쌓았다. 감사 브랜치를 먼저 반영하고 의존 순서를 지킨다. 중간 커밋을 각각 운영 배포하지 않는다.

## 전환 순서

1. V5 데이터의 동일 (topic, aggregate_id) 내 예약 1, 취소 또는 공개 2의 중복을 먼저 검사한다. 중복을 정리하지 않으면 V8 UNIQUE 생성이 실패한다. 이 순서 매핑은 현재 선물 수명주기 전용이다. 다른 이벤트 생산자는 별도 순서를 명시해야 한다.
2. 구버전과 공존할 때는 V8까지만 배포한다. V6의 임시 트리거가 구 Writer 및 기존 Relay의 갱신을 보정한다. 신규 Publisher는 V9 이전에 켜지 않는다. V7은 단일 UPDATE, V8은 일반 인덱스 생성이므로 운영 대용량에서는 중단 시간과 WAL 여유를 확인하고 별도 분할 백필 및 비트랜잭션 동시 인덱스 생성을 검토한다.
3. 기존 Relay를 전부 중지하고 진행 중인 TX 종료를 확인한다. Writer를 순서 지원 버전으로 교체한다. 기존 Relay는 published_at만 검사하므로 신규 Relay와 동시에 가동하면 안 된다. 최종 JAR은 Flyway V11까지 자동 적용한다. 일괄 전환 시 모든 이전 인스턴스를 정지한 유지보수 창에서 수행한다.
4. V9가 임시 트리거를 제거하고 NOT NULL·상태 제약을 강제한다. V10 집계 뷰는 기존 네 컬럼을 보존한다. V11은 구 표현식 정렬 인덱스만 제거한다. 미발행 부분 인덱스는 집계용이다. 알림 DB V2 인덱스는 독립적이다. 롤백 시 구 Relay를 재개하지 말고 신규 상태를 해석하는 릴리스로 복구한다.
5. `SELECT * FROM outbox_backlog`에서 quarantined 또는 expired_claims가 0을 넘으면 조사한다. OUTBOX_QUARANTINED 경고와 집계값을 제공한다. 외부 알림 시스템은 연결하지 않았다. ready는 시각상 대상이며 선행 대기까지 제외한 수치는 아니다.

## 격리 처리

선행 PENDING/CLAIMED만 후속을 막는다. QUARANTINED는 경보 대상으로 남고 후속 공개를 허용한다. 운영자는 원인 해결과 원본 수신자 확인 후 다음 조건부 갱신으로 같은 event_id를 재사용한다. 같은 키의 활성 선점이 있으면 종료를 기다린다.

```sql
UPDATE outbox o SET status='PENDING', quarantined_at=NULL, next_attempt_at=clock_timestamp()
WHERE o.event_id=:event_id AND o.status='QUARANTINED'
AND NOT EXISTS (SELECT 1 FROM outbox c WHERE c.topic=o.topic
  AND c.aggregate_id=o.aggregate_id AND c.status='CLAIMED');
```

처리 이력은 유지한다. 지연된 예약은 소비자가 무시한다. 공개 재전송은 (consumer,event_id) 및 (recipient_id,gift_id,notification_type) 두 제약으로 막는다. 새로운 ID와 다른 수신자가 동시에 들어오는 잘못된 이벤트는 이 보장 밖이다. claim_token은 DB의 늦은 갱신만 거절한다. lease 만료·수동 재처리·타임아웃 뒤 늦은 ACK로 Kafka 레코드의 중복이나 재정렬은 여전히 가능하다.

## 검증 명령

저장소 루트에서 JDK 17, Docker, Python 3 및 requests·cryptography, k6 1.0.0을 사용한다. 별도 Linux cgroup v2 환경에 로컬 포트 15432, 6379, 19092, 18080~18083이 필요하다.

```sh
./gradlew :notification-service:test
./gradlew build
OUTBOX_RELAY_MAXINFLIGHT=16 FIXED=no python -u docs/m2-audit/run.py
OUTBOX_RELAY_MAXINFLIGHT=16 FIXED=yes python -u docs/m2-audit/run.py
OUTBOX_RELAY_MAXINFLIGHT=4 FIXED=no python -u docs/m2-audit/run.py
```

각 별도 실행의 출력 디렉터리에 콘솔 요약을 summary.txt로 모은 뒤 check.py에 해당 디렉터리를 전달한다. 비교 시 기준 실행의 8개 API와 순서를 유지한다. VU별 요청 수를 고정하면 실행 시간이 달라지므로 동일 시간 실험과 구분한다. 드라이버가 k6 run --quiet --no-usage-report docs/m2-audit/load.js를 호출한다. 사용한 키와 토큰, 전체 애플리케이션 로그는 저장하지 않는다.

## TDD와 실제 실행

- `./gradlew :sealed-service:test --tests '*InfrastructureTest' --rerun`에서 독립 풀 부재와 키·본문 출력으로 2실패 → 리스너·풀 적용 2통과 → 오류코드 확인 포함 2통과.
- `./gradlew :sealed-service:test --tests '*DeliveryMigrationTest' --tests '*OutboxWriterTest' --rerun`에서 상태 누락으로 2실패 2통과 → V6~8 적용 후 4통과. 공개 워커 포함 8건 중 1건은 복제한 스키마의 인덱스까지 집계해 실패했다. 테스트 종료 시 전용 스키마를 정리한 후 8통과.
- `./gradlew :sealed-service:test --tests '*RelayRecoveryTest' --rerun` 상태 전이 단계 4실패 4통과 → 선점·토큰 검사·복구·격리 8통과 → 정책과 설정 분리 후 마이그레이션·발행 포함 10통과. 비동기 단계는 직렬 대기·단일 배치 문제로 2실패 8통과 → 완료 큐와 Drain Loop로 10통과 → Dispatcher 분리 후 스케줄러·발행 포함 13통과.
- `./gradlew :notification-service:test --tests '*NotificationConsumerTest.indexMembershipAndReplayAfterQuarantine' --rerun`에서 V1 인덱스 부족으로 1실패 → V2 적용 1통과 → 재처리와 인덱스 검증을 분리하고 Consumer 전체 6통과.
- 최종 로컬 검증은 Docker VFS 공간 때문에 기존 알림 테스트만 클래스별 JVM으로 실행하고, 단일 JVM에서 선물 테스트를 실행했다. JUnit XML은 인증 4·Gateway 4·선물 48·알림 9건(실패·오류·생략 모두 0). Gradle build에서 알림 테스트는 직전 실행을 재사용했고 common-core 자체 테스트는 NO-SOURCE였다.
- 검증 전용 단계에서는 `python docs/m2-p1/check.py docs/m2-audit`로 기존 증적에서 재시도와 로그 누출 2건을 확인했다. 구 측정에 없는 idle 자동 표본은 제외했다. 제품 동작 변경 없이 새 실측을 같은 검사기로 확인한다. 테스트 이름과 각 단계의 상세 근거는 docs/decisions.md 및 각 커밋에 있다.

## 운영 설정과 한계

- 배치 상한 100, 기존 스케줄 간격 1초와 커넥션 풀 기본값을 유지했다. 1회 선점 상한은 batch-size와 실제 남은 슬롯 중 작은 값이다. max-in-flight는 실제 Producer Future 완료까지 유지된다. 시간 초과는 복사본에만 적용한다. ACK가 오지 않는 동안에도 불확실한 전송을 무제한 추가하지 않는다. 콜백은 큐에 결과만 전달하고 DB 결과 반영은 별도 Relay 스케줄러에서 수행한다. 이전 라운드의 모든 결과 또는 타임아웃을 받은 뒤에만 다음 라운드를 시작한다.
- lease-ms=30000은 기존 ACK 대기 10초와 약 16초 정지 실험보다 길게 설정한 복구 실험값이다. 드레인 예산 drain-ms=1000은 기존 한 폴링 주기, max-rounds=32는 16슬롯에서 최대 512건을 처리한 뒤 제어권을 반환하는 제한이다. 예산은 다음 선점 진입 제한이며 진행 중인 전송을 중단하지 않는다. 작업자가 처리 도중 죽으면 lease 후 복구한다. 아직 만료되지 않은 느린 결과에 대한 강제 취소는 없다.
- retry-initial-ms=1000은 기존 폴링 주기를 기준으로, retry-max-ms=60000은 장애 지속 시 자동 재시도 간격 상한을 분리한 실험값이다. [실제 정책 표본](backoff.txt)은 시도별 1만 회씩 총 9만 회, 상한의 50~100% jitter와 overflow 방지를 확인한다. 이 수치가 최적이라는 근거는 없다. 운영 확정 전 장기 장애, GC 정지 시간과 실제 Kafka 지연 분포를 반영한 별도 검토가 필요하다. 상한은 대기 시간에만 적용하며 일시 장애는 격리하지 않는다.
- [PolicyProbe.java](PolicyProbe.java)는 JDK 17에서 common-core/build/classes/java/main과 kafka-clients-4.2.1.jar를 classpath로 컴파일하고 com.roqhrcl.common.outbox.PolicyProbe를 실행했다. 표본은 난수에 따라 달라진다.

## 해석 시 주의점

- [비교표](results.md)는 report.py로 생성했다. timed·fixed·candidate는 매번 새 DB와 실제 JAR 네 개에서 수행했다. timed는 Before와 같은 2/4/12 VU, 10/30/45초 단계이다. fixed는 146/1,033/3,071번 반복해 요청 수를 34,000건으로 맞췄다. candidate는 시간 고정 실험의 발행 동시성만 4로 낮췄다. 같은 가상 사용자가 8개 요청을 순서대로 실행하므로 단계별 API TPS가 서로 같다. 상태 코드 오류율과 일부 권한·읽음 단언을 확인했으며 응답의 모든 필드를 검증하지 않았다.
- 환경은 동일 Cloud 호스트의 CPU 할당 2코어, 메모리 한도 8 GiB다. Java, k6, PostgreSQL 17, Redis 8, Redpanda v24.2.7이 자원을 공유한다. 단계 사이 미발행 데이터가 이어진다. 종료 수치는 k6 프로세스 종료를 확인한 직후의 DB 표본이며 종료 감지 간격으로 잔량이 달라질 수 있다. 지연 p95는 예약·취소 이벤트의 published_at−occurred_at이며 알림 도착 시간이 아니다.
- 장애 실험은 Docker 전용 Redpanda를 SIGSTOP 후 SIGCONT로 재개했다. 완전 재기동이나 다중 브로커 failover가 아니다. idle_outbox_seconds는 pg_stat_activity에서 Outbox 관련 idle in transaction을 약 1초 간격으로 10번 확인했다. 관측 0초가 모든 짧은 TX의 부재를 보장하지 않는다. 기존 6.83초는 1회 수동 관측이다. 공개 기록은 예약 직후 공개 시각을 하루 전으로 조정해 측정했다. 폴링 위상에 따라 결과가 달라진다.
- [추가 쿼리 비교](first-page.txt)는 fixed 실험의 부하 및 장애 주입 종료 후 별도 temp table로 first-page.sql을 실행한 결과다. 첫 페이지 전용 SQL도 PK 역순 8만 행 제외(8.238ms), ID 우선 조회와 조인도 6.876ms였다. VACUUM ANALYZE 이후 ID 우선 방식은 index only scan으로 0.093ms였다. 가시성 맵과 통계 영향이 있어 이 수치를 현재 API 실적으로 쓰지 않는다. 운영 데이터에서 갱신 직후와 VACUUM 이후를 나눠 추가 비교해야 한다.
- compare.sql은 알림 V1·V2를 동일한 10만 행 fixture에 순차 INSERT하고 인덱스 총량 및 1천 행 미확인→읽음 UPDATE를 비교했다. 이는 구 감사에 없던 **동일 실행 내 대조군**이다. 임시 테이블이므로 운영 WAL·복제 비용은 제외된다. V5 인덱스 표현식과 새 선점 SELECT는 동일 데이터에 각각 다른 조건과 선행 검사 의무로 측정했다. 구 쿼리도 정렬 없이 인덱스를 탔다. 새 인덱스의 가치는 미래 행 제외와 순서 확인이다. 전체 UPDATE 비용까지 같다고 해석할 수 없다.
- 운영 최고 처리량·장기 누수·다중 호스트 장애·실제 온라인 대량 백필·풀/GC 개별 비용은 미측정이다. 수동 복구는 DB 선점 테스트와 Kafka 수신 재생으로 나누어 검증했다. 단일 수신자 두 계정 합성 부하이며 외부 오토스케일링과 별도 부하 생성기를 사용하지 않았다.

## 실험 판단

- 같은 시간에 4슬롯은 4 VU 종료 658건, 12 VU 종료 5,912건이 남았다. 16슬롯은 각각 0건과 4,685건이고 12 VU의 예약 TPS도 74.07에서 86.00으로 높았다. 비교한 두 후보 중 16을 기본 실험값으로 유지한다. drain 32라운드·1초 및 lease 30초·backoff 1~60초는 이 조합으로 검증한 한계값이며 독립적인 최적화 결과가 아니다. 상시 운영에 확정하지 않았다.
- 동일 시간 12 VU에서 약 172 이벤트/초가 발생했다. 시작 잔량이 거의 0인 상태에서 7,752개를 만들고 4,685개가 남아 처리 속도가 입력에 못 미친다. 고정 34,000건에서도 3,295건 잔량이 남는다. 전용 스케줄러와 claim 분리로 장애 전파는 줄었지만 CPU 공유 환경의 고부하 대기열은 해소되지 않았다. 다음 실험은 완료 결과별 DB 커밋 비용, 같은 키 선행 검사와 제한된 묶음 갱신, 부하 발생기 분리를 한 변수씩 비교하는 것이다.
- 10만 건 중 첫 2만 건만 한 수신자에게 몰아 둔 첫 페이지의 8만 행 필터링은 남아 있다. 커서와 미확인 조회는 개선됐다. V2 인덱스 총 크기는 10,149,888 → 14,909,440 bytes이며 INSERT 비용이 늘었다. 첫 페이지 성능과 쓰기 비용을 모두 운영 분포에서 재평가해야 한다.

## 증적 확인

- [동일 시간](timed/summary.txt) · [34,000건 고정](fixed/summary.txt) · [4슬롯](candidate/summary.txt)
- [기준 비교표](results.md) · [실행 계획](timed/plans.txt) · [쓰기 및 선점 비용](timed/compare.txt) · [추가 진단](first-page.txt)
- 각 디렉터리의 vu*.json은 k6 요약, vu*.csv는 시간별 미발행 수·CPU·RSS 표본이다. summary.txt에서 임시 경로와 종료 시 컨테이너 ID는 제거했다.

아래 명령은 부하를 발생시키지 않고 보관된 결과만 검사한다.

```sh
for run in timed fixed candidate; do
  python docs/m2-p1/check.py "docs/m2-p1/$run"
done
python docs/m2-p1/report.py
```
