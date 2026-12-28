import { formatTimestamp } from '@/lib/date';
import type { GiftDetail } from '../types';

interface GiftTimelineProps {
  gift: GiftDetail;
  paymentStatus?: string | null;
}

interface TimelineStep {
  label: string;
  detail: string;
  state: 'done' | 'active' | 'pending' | 'canceled';
}

export function GiftTimeline({ gift, paymentStatus }: GiftTimelineProps) {
  const paymentStep: TimelineStep = (() => {
    if (paymentStatus === 'REFUNDED') {
      return { label: '결제 · 환불', detail: '전액 환불 완료 (REFUNDED)', state: 'canceled' };
    }
    if (paymentStatus === 'REFUND_PENDING') {
      return { label: '결제 · 환불', detail: '환불 처리 대기 중 (REFUND_PENDING)', state: 'active' };
    }
    if (paymentStatus === 'FAILED') {
      return { label: '결제', detail: '결제 실패 — 새 키로 재시도 가능', state: 'canceled' };
    }
    if (paymentStatus === 'PROCESSING' || paymentStatus === 'UNKNOWN') {
      return { label: '결제', detail: `결제 결과 확인 중 (${paymentStatus})`, state: 'active' };
    }
    if (paymentStatus === 'PAID' || gift.status === 'SCHEDULED' || gift.status === 'REVEALED') {
      return { label: '결제', detail: '결제 확정 및 예약 완료', state: 'done' };
    }
    if (gift.status === 'CANCELED') {
      return { label: '결제 · 환불', detail: '미결제 취소 또는 환불 절차 진행', state: 'canceled' };
    }
    return { label: '결제', detail: '대기열 입장권 발급 및 결제 대기 중', state: 'active' };
  })();

  const finalStep: TimelineStep = (() => {
    if (gift.status === 'REVEALED') {
      return { label: '공개', detail: `공개 완료 (${formatTimestamp(gift.revealAt)})`, state: 'done' };
    }
    if (gift.status === 'CANCELED') {
      return { label: '취소', detail: '공개 전 발신자 취소 완료', state: 'canceled' };
    }
    if (gift.status === 'SCHEDULED') {
      return { label: '공개 예정', detail: `${formatTimestamp(gift.revealAt)} 공개 예정`, state: 'active' };
    }
    return { label: '공개 예정', detail: '결제 완료 후 예약 확정', state: 'pending' };
  })();

  const steps: TimelineStep[] = [
    { label: '선물 생성', detail: formatTimestamp(gift.createdAt), state: 'done' },
    paymentStep,
    finalStep,
  ];

  return (
    <section className="card" aria-label="선물 타임라인">
      <h2 className="section-title" style={{ marginBottom: 16 }}>
        선물 타임라인
      </h2>
      <ol className="timeline">
        {steps.map((step) => (
          <li key={step.label} className={`timeline__item timeline__item--${step.state}`}>
            <span className="timeline__dot" aria-hidden="true" />
            <div>
              <strong className="timeline__label">{step.label}</strong>
              <p className="timeline__detail">{step.detail}</p>
            </div>
          </li>
        ))}
      </ol>
    </section>
  );
}
