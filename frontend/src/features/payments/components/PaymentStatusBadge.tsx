import type { PaymentStatus } from '../types';

const PAYMENT_STATUS_META: Record<PaymentStatus, { label: string; className: string }> = {
  PROCESSING: { label: '결제 처리 중', className: 'badge badge--pending' },
  UNKNOWN: { label: '결과 확인 중 (UNKNOWN)', className: 'badge badge--pending' },
  FAILED: { label: '결제 실패', className: 'badge badge--danger' },
  PAID: { label: '결제 완료', className: 'badge badge--revealed' },
  REFUND_PENDING: { label: '환불 대기', className: 'badge badge--pending' },
  REFUNDED: { label: '환불 완료', className: 'badge badge--canceled' },
};

export function PaymentStatusBadge({ status }: { status: PaymentStatus }) {
  const meta = PAYMENT_STATUS_META[status] ?? { label: status, className: 'badge badge--canceled' };
  return <span className={meta.className}>{meta.label}</span>;
}
