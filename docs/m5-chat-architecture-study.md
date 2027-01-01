# Sealed M5 채팅 백엔드 — 내부 원리 및 설계 선택 정리

> 대상 브랜치: `feat/m5-chat-backend` (`5505ece`) · 기준 `origin/main` (`352d896`)
> 목적: **Block.B**에서 겪은 실시간 채팅 구현의 한계를 `Sealed` M5에서 어떻게, 왜 고쳤는지 **내부 원리 + 트레이드오프 + 면접 꼬리질문**까지 한 장으로 정리한다.

---

## 1. 한눈에 보는 구조: REST(신뢰성) + STOMP(실시간 수신) + Redis Pub/Sub

```text
[클라이언트: 웹 / 모바일 / 멀티 탭]
   │
   ├─ 쓰기(전송) & ACK & 복구 ──► POST /api/chat/rooms/{roomId}/messages
   │                              GET  /api/chat/rooms/{roomId}/messages?afterSeq={n}
   │                              (RS256 JWT + gift 참여자 인가)
   │                                       │
   │                                       ▼
   │                         [PostgreSQL: 유일한 원본(Source of Truth)]
   │                          1) 1차 멱등키 조회 (락 없이 빠른 반환)
   │                          2) SELECT ... FOR UPDATE (방 row 직렬화)
   │                          3) READ COMMITTED 새 스냅샷으로 2차 멱등 조회
   │                          4) UPDATE chat_rooms SET last_seq = last_seq + 1 RETURNING last_seq
   │                          5) INSERT INTO chat_messages ... RETURNING *
   │                                       │
   │                                 커밋 성공 후 (afterCommit)
   │                                       ▼
   │                         [Redis Pub/Sub: 멀티 서버 팬아웃]
   │                              chat:messages 채널 PUBLISH
   │                                       │
   │                        모든 sealed-service 인스턴스가 수신
   │                                       ▼
   └─ 실시간 수신(Push 전용) ◄── STOMP /ws/chat → /topic/chat/rooms/{roomId}
                                (CONNECT/STOMP 시 Bearer JWT, SUBSCRIBE 인가, SEND 차단)
```

### 왜 Raw WebSocket 하나로 다 안 했나?
- **원리**: WebSocket은 양방향 TCP 스트림일 뿐, ACK·재전송·중복 제거·순서 보장·재연결 복구가 프로토콜에 없다.
- **선택 이유**: 채팅에서 진짜 중요한 **신뢰성 계층(쓰기·ACK·복구)**을 이미 익숙하고 검증된 **HTTP REST + PostgreSQL 트랜잭션**으로 단일화하고, WebSocket(STOMP)은 **"빠른 실시간 알림 파이프"** 역할로만 낮췄다.
- **결과**:
  - 클라이언트가 STOMP `SEND` 프레임으로 우회 저장하지 못하도록 차단(`ChatStompInterceptor`).
  - 웹·모바일이 같은 계정으로 여러 탭/기기에 붙어도 `userId`가 아니라 **각 연결(세션)**이 독립적으로 `/topic/chat/rooms/{roomId}`를 구독해 동시 수신한다.

---

## 2. Block.B → Sealed 진화 대조 (면접 핵심 서사)

| 항목 | 예전 `Block.B` (`WEB2_3_BlockB_BE`) | `Sealed` M5 (`feat/m5-chat-backend`) | 왜 바꿨나 |
| --- | --- | --- | --- |
| **전송/발행 타이밍** | `@Transactional` 후 `afterCommit()`에서 RabbitMQ 직발행 (유실 시 복구 수단 약함) | **DB 선저장(원본)** + `(room_id, sender_id, client_msg_id)` UNIQUE + `afterCommit()` Redis Pub/Sub + **`afterSeq` 복구** | 실시간 push가 실패해도 DB에 `seq`와 함께 남아 있으므로 클라이언트가 빠진 구간을 정확히 채울 수 있음 |
| **직렬화 객체** | `RabbitMQService`에서 매 호출 `new ObjectMapper()` 생성 | `JsonMapper` 싱글톤 주입 + 채팅 본문 미로깅 | 불필요한 객체 생성 비용 제거 및 개인정보/채팅 내용 로그 노출 방지 |
| **동시성·순서 제어** | `removeUser()` 등 `@Transactional` 내부 `lock.lock()` → `unlock()` (커밋 전 락 해제 위험, `tryLock`·`isHeldByCurrentThread()` 부재) | **DB row 락(`SELECT ... FOR UPDATE`) + 원자적 `UPDATE ... RETURNING last_seq`** | 애플리케이션 분산락 수명과 DB 트랜잭션 수명이 어긋날 여지 자체를 없애고 DB 하나로 단순화 |
| **재연결/멀티 기기** | 단일 접속 흐름 중심, 커서 복구/멱등키 미비 | `afterSeq` 커서 기반 오름차순 조회 + `clientMsgId` 멱등 ACK | 네트워크 끊김·기기 전환·중복 탭/재전송 상황에서도 누락·중복 없이 동기화 |

---

## 3. 핵심 내부 원리 4가지

### ① 왜 `SELECT ... FOR UPDATE` + 2차 멱등 조회인가? (시퀀스 갭 0건)
`ChatService.sendMessage()`의 흐름:
1. **락 없이 1차 조회** (`findByIdempotencyKey`): 네트워크 재시도로 뒤늦게 온 중복 요청은 방 락을 잡지 않고 바로 기존 메시지(`seq` 포함)를 돌려보낸다.
2. **방 row 잠금** (`SELECT id FROM chat_rooms WHERE id = ? FOR UPDATE`): 같은 방에 동시에 들어온 쓰기만 PostgreSQL에서 한 줄로 세운다(다른 방끼리는 병렬 처리).
3. **2차 멱등 조회 (`raced`)**: 앞선 트랜잭션이 방금 커밋한 결과를 PostgreSQL의 `READ COMMITTED` 새 스냅샷으로 다시 확인한다. 여기서 이미 같은 `client_msg_id`가 보이면 **`last_seq`를 올리지 않고** 기존 메시지를 반환한다.
4. **원자적 번호 발급** (`UPDATE chat_rooms SET last_seq = last_seq + 1 WHERE id = ? RETURNING last_seq`) 후 `INSERT`.

**트레이드오프 (`ON CONFLICT` vs `FOR UPDATE`)**
- 단순 `UPDATE last_seq` → `INSERT ... ON CONFLICT DO NOTHING` 방식은 중복 요청이 와도 이미 `last_seq`를 1 올려버려 **시퀀스 갭**이 생긴다.
- 반면 `FOR UPDATE` + 2차 조회는 **갭 0건**을 보장하는 대신 **같은 방의 쓰기가 직렬화**된다. 선물 1:1 채팅은 방 단위 초당 동시 쓰기가 극단적으로 몰리지 않으므로 단순성과 정합성 쪽이 훨씬 유리하다. (대규모 오픈채팅이라면 파티션/배치 시퀀스나 Kafka 기반 접근이 필요.)

### ② 왜 DB 인덱스를 따로 안 만들었나? (`V16__create_chat.sql`)
- `CONSTRAINT uq_chat_messages_room_seq UNIQUE (room_id, seq)`
- PostgreSQL에서 `UNIQUE` 제약은 내부적으로 `(room_id, seq)` B-tree 인덱스를 자동 생성한다.
- 따라서 `WHERE room_id = ? AND seq > ? ORDER BY seq ASC LIMIT ?` 범위 조회가 그대로 이 인덱스를 타므로, 별도 중복 인덱스를 추가해 쓰기 비용만 늘리지 않았다.

### ③ 왜 `afterCommit()` + Redis Pub/Sub인가? (vs Kafka / Outbox)
- **롤백 안전**: DB 트랜잭션이 롤백되면 `afterCommit()`은 호출되지 않아 유령 메시지가 브로드캐스트되지 않는다.
- **왜 `SimpleBroker` 단독이 아니라 Redis Pub/Sub인가?**: Spring의 인메모리 `SimpleBroker`는 **서버 1대** 안에서만 동작한다. 컨테이너가 2대 이상이면 A 서버에 연결된 클라이언트는 B 서버가 받은 메시지를 못 받는다. Redis Pub/Sub으로 모든 인스턴스에 fan-out하면 각 인스턴스가 자기에게 붙은 STOMP 세션으로 밀어준다.
- **왜 Kafka 대신 Redis Pub/Sub인가?**:
  - Kafka는 내구성이 좋지만 "모든 서버 인스턴스가 각자 전체 메시지를 받아 로컬 WS 세션에 쏴야" 하므로 인스턴스별 고유 컨슈머 그룹 관리 등 운영 복잡도가 커진다.
  - 이미 영속 저장과 복구는 PostgreSQL + `afterSeq`가 책임지므로, **실시간 전달만 가볍고 빠른 Redis Pub/Sub**에 맡기는 게 가장 단순하다.
- **트레이드오프 (Outbox vs `afterCommit()` 직발행)**:
  - `afterCommit()` 직발행은 DB 커밋 직후 Redis가 잠깐 죽으면 **그 순간의 실시간 push는 놓칠 수 있다**.
  - 하지만 DB에는 이미 `seq`가 연속으로 저장되어 있으므로, 클라이언트가 **재연결 시** 또는 **받은 `seq`가 기대값(`lastSeenSeq + 1`)보다 뛴 것을 감지했을 때** `GET ?afterSeq={lastSeenSeq}`를 호출해 복구한다.
  - 추후 실시간 push 유실률 자체를 더 낮춰야 하면 `sealed-service`의 기존 `outbox` 패턴으로 넘길 수 있다.

### ④ STOMP 보안·멀티 환경 처리
- **쿼리 토큰 전면 금지** (`ChatHandshakeInterceptor`): URL 쿼리 스트링(`?token=...`)이 있으면 프록시/액세스 로그에 JWT가 남기 때문에 핸드셰이크 단계에서 400으로 거부.
- **`CONNECT` / `STOMP` 별칭 프레임 모두 인증** (`ChatStompInterceptor`): STOMP 1.2 클라이언트는 `CONNECT` 대신 `STOMP` 명령을 보낼 수 있어 둘 다 RS256 `JwtDecoder`로 검증한다.
- **`SUBSCRIBE` 인가**: `/topic/chat/rooms/{roomId}` 정규식으로 경로를 제한하고, 해당 `gift`의 `sender_id` 또는 `recipient_id`가 아니면 거부한다.
- **`SEND` 차단**: 클라이언트→서버 STOMP `SEND`를 막아 REST 경로로 쓰기를 강제한다.

---

## 4. 면접 단골 꼬리질문 & 모범 답변 포인트

1. **Q. "`afterCommit()`에서 Redis가 죽으면 메시지 유실되는 거 아니에요?"**
   - DB 선저장이 원본(Source of Truth)이라 **데이터 유실은 0건**입니다. 실시간 push만 놓칠 수 있는데, 클라이언트가 재연결 시 또는 `seq` 점프 감지 시 `GET /api/chat/rooms/{roomId}/messages?afterSeq=`로 빠진 구간을 메꾸는 구조입니다.
2. **Q. "왜 서버 시간(`created_at`)으로 정렬 안 하고 `seq`를 따로 뒀나요?"**
   - 다중 서버에서는 시계 오차(NTP drift)가 있고, 같은 밀리초에 두 메시지가 들어올 수 있으며, PostgreSQL `clock_timestamp()`/`now()`도 커밋 순서와 정확히 일치하지 않을 수 있습니다. 방 단위 단조 증가 `seq`가 있어야 중복·누락 없이 결정론적 복구(`afterSeq`)가 가능합니다.
3. **Q. "같은 방에 동시에 100명이 쓰면 `FOR UPDATE` 때문에 느려지지 않나요?"**
   - 맞습니다. 같은 방 쓰기는 row 락으로 직렬화됩니다. 다만 `Sealed`는 선물 1:1 채팅이라 방당 경합이 낮아 갭 없는 시퀀스와 단순성을 선택했습니다. 실제로 k6 부하테스트로 방 1개 집중 쓰기(Hot Room) vs 다수 방 분산 쓰기(Multi Room)의 `p95`/`p99`와 HikariCP 점유 시간을 측정해 병목 지점을 확인할 계획입니다.
4. **Q. "WebSocket 연결 중에 JWT가 만료되면요?"**
   - 현재는 `CONNECT`/`STOMP` 핸드셰이크 시점에만 `JwtDecoder`로 검증합니다. 운영 단계에서는 연결 TTL 제한, 주기적 토큰 갱신 프레임, 또는 만료 시 재연결 유도가 추가 보완 포인트입니다.
5. **Q. "운영 배포 시 보안상 손봐야 할 설정이 있나요?"**
   - `ChatWebSocketConfig`의 `chat.ws.allowed-origins` 기본값이 `*`이므로, 배포 환경에서는 실제 프론트엔드 도메인으로 제한해 CSWSH(Cross-Site WebSocket Hijacking)를 막아야 합니다.

---

## 5. 아직 검증하지 못한 범위 (다음 단계 체크리스트)
- [ ] **채팅 k6 부하/성능 측정** (Hot Room 집중 쓰기 vs Multi Room 분산 쓰기, HikariCP/PG 락 대기, `p95`/`p99`)
- [ ] 실제 다중 `sealed-service` 컨테이너 인스턴스 간 Redis Pub/Sub 수동 팬아웃 확인
- [ ] PR 생성 → CI `build` 통과 → `main` 병합
- [ ] `chat.ws.allowed-origins` 배포 도메인 제한
- [ ] 프론트엔드 채팅 UI 연동 및 `afterSeq` 재연결 복구 연동
