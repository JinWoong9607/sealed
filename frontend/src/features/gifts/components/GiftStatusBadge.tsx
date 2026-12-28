import type { GiftStatus } from '../types';

const STATUS_META: Record<GiftStatus, { label: string; className: string }> = {
  PAYMENT_PENDING: { label: '결제 대기', className: 'badge badge--pending' },
  SCHEDULED: { label: '예약 완료', className: 'badge badge--scheduled' },
  REVEALED: { label: '공개됨', className: 'badge badge--revealed' },
  CANCELED: { label: '취소됨', className: 'badge badge--canceled' },
};

export function GiftStatusBadge({ status }: { status: GiftStatus }) {
  const meta = STATUS_META[status] ?? { label: status, className: 'badge badge--canceled' };
  return <span className={meta.className}>{meta.label}</span>;
}
