# SEALED 프론트엔드 아키텍처 및 UI 개선 계획

기준은 `feat/m5-chat-web`의 `47d5a55`다. 이 문서는 후속 작업의 제안서다. 라이브러리 도입과 화면 변경은 각각 검토 후 별도 작업으로 진행한다.

## 현재 구조

React 19, TypeScript, Vite 6, React Router 7 기반 SPA다. Vitest와 Testing Library로 검증한다. 기준 커밋에서 테스트 20개가 통과했고 프로덕션 빌드가 성공했다. REST와 STOMP의 실제 연동은 아직 확인하지 않았다.

| 위치 | 현재 책임 |
| --- | --- |
| `src/app` | Provider, 보호 라우트, 페이지 조합, 인증된 사용자 레이아웃 |
| `src/features` | 인증, 선물, 결제, 알림, 채팅 기능 |
| `src/components` | 공통 레이아웃과 아이콘 |
| `src/lib` | Fetch 기반 API 클라이언트, 메모리 인증 세션, 날짜와 UUID 처리 |
| `src/config`, `src/types` | 환경 설정과 API 공통 타입 |
| `src/index.css` | 색상, 글꼴, 레이아웃, 공통 UI 스타일 |

현재 채팅 페이지는 입력, 전송 실패 및 재시도, 스크롤과 렌더링을 관리한다. `useChat.ts`는 방 조회, 이력 복구, STOMP 연결, 메시지 병합, 읽음 갱신을 함께 담당한다.

## 목표 구조

기능 중심 구조를 유지한다. 페이지가 도메인 기능을 조합하고 각 기능은 공통 모듈을 사용한다. 공통 모듈에서 특정 기능이나 페이지를 가져오지 않는다. 기존 파일은 해당 기능을 수정할 때 점진적으로 옮긴다.

```text
src/
  app/                  providers, routes, router.tsx
  features/
    auth/  gifts/  payments/  notifications/
    chat/
      api/              방 조회, 메시지 조회와 전송, 읽음 갱신
      components/       ChatHeader, MessageList, ChatBubble, ChatInput
      hooks/            useChatRoom, useChatSocket, useChatMessages
      utils/            seq 병합, 복구 커서 계산
      types/            API 계약과 화면 상태
      __tests__/        도메인 동작과 회귀 테스트
      index.ts          페이지에서 사용할 공개 인터페이스
  shared/
    ui/                 Button, Input, Badge, Modal, Avatar, BottomSheet
    api/  lib/  hooks/  config/
  styles/               tokens.css, typography.css, globals.css
  main.tsx
```

### 상태와 라이브러리 선택 기준

| 대상 | 제안 | 도입 판단 |
| --- | --- | --- |
| 서버 데이터 | 선물 목록과 상세에서 TanStack Query 시범 적용 | 중복 요청과 무효화 코드가 줄어드는지 확인한다. 채팅은 REST와 STOMP가 서로 다른 메시지 목록을 관리하지 않게 한다. |
| 인증 | Auth Context 유지 | JWT는 메모리에만 두고 로그아웃 시 사용자별 캐시와 구독을 정리한다. |
| 입력과 화면 상태 | useState, useRef 유지 | 여러 페이지에서 공유해야 하는 UI 상태가 생기면 Zustand를 검토한다. |
| 폼과 API 검증 | React Hook Form, Zod 후보 | 선물 생성 폼에서 검증 중복과 오류 처리를 비교한다. |
| UI | CSS 변수부터 적용하고 Tailwind CSS 4와 Radix UI 검토 | 기존 CSS 충돌, 번들 크기, 키보드 조작과 포커스 복귀를 확인한다. |
| 검증 | Vitest 유지, Storybook과 Playwright 후보 | 반복되는 컴포넌트 상태와 브라우저 통합 시나리오가 늘어날 때 도입한다. |

## 실행 순서

각 단계는 독립된 변경 단위로 검토한다. 화면 개선과 데이터 계층 교체를 같은 커밋에 묶지 않는다.

1. **디자인 토큰과 공통 UI**  
   SEALED 디자인 시스템의 `sealed-app/src/app/globals.css`와 `design_handoff_sealed/README.md`를 참고한다. 웜 화이트 #FAF9F6, 바이올렛 #6D5FD1, 보조 배경 #F1EFEA, Figtree와 Noto Sans KR을 기준으로 한다. 버튼, 입력창, 배지의 기본·포커스·비활성·오류 상태를 먼저 비교한다.
2. **채팅 화면 시안**  
   좁은 화면에서 상단 전역 메뉴와 큰 상세 버튼이 차지하는 공간을 줄인다. 뒤로 가기, 선물 정보, 연결 상태를 간결하게 배치한다. 대화 영역만 스크롤하고 키보드가 열려도 입력창이 보이도록 한다. 연속 메시지는 발신자와 시간을 묶어 표시한다. 익명 정보, 공개 타이머, 상대방 읽음 표시는 데이터와 공개 권한이 확인된 경우에만 적용한다.
3. **채팅 로직 분리**  
   순수 메시지 병합 함수부터 테스트한다. 방 전환 시 이전 요청, 타이머, 구독을 정리한다. 전송은 REST POST로 한정하고 STOMP는 수신에 사용한다. 재시도 시 동일 clientMsgId를 유지한다. seq 중복 제거와 정렬, 연속 커서 기준 누락 복구, 지수 백오프와 jitter, 읽음 디바운스와 404 무시를 보존한다.
4. **선물함과 상세에서 서버 상태 관리 검증**  
   사용자별 쿼리 키, 선물 생성·취소·결제 이후 갱신, 로그아웃 후 데이터 격리를 확인한다. 적용 전후 요청 횟수와 번들 크기를 비교해 확대 여부를 결정한다.
5. **화면별 확장과 통합 검증**  
   선물함, 상세, 생성, 결제, 알림에 검증된 UI를 순차 적용한다. 결제 멱등성과 대기열 동작을 유지한다. 실제 인프라 연동은 Antigravity에서 테스트할 때만 진행한다.

## 완료 기준

- 변경 전 실패하는 테스트를 먼저 확인하고 변경 후 관련 테스트와 전체 `npm test`, `npm run build` 결과를 기록한다.
- 모바일과 데스크톱에서 긴 한국어 문장, 빈 화면, 로딩, 오류, 재시도, 키보드 탐색과 스크롤을 확인한다.
- 채팅은 50건 초과 이력, 역순 수신, 중복 수신, 재연결, 429·503 재시도, 읽음 API 미지원까지 검증한다.
- 실제 두 세션 간 전송과 재연결 검증 결과는 모의 테스트 결과와 구분한다.
- 프론트엔드 변경은 `frontend/` 안에서 관리한다. 백엔드 계약 변경이 필요한 기능은 별도 협의한다.
