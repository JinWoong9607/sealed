import { useRef, useState } from 'react';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { zodResolver } from '@hookform/resolvers/zod';
import { Button } from '@/components/ui/Button';
import { useRefreshGifts } from '../hooks/queries';
import { Link } from 'react-router-dom';
import { createUuid } from '@/lib/uuid';
import { ApiError } from '@/types/api';
import { createGift } from '../api/create-gift';
import type { GiftDetail } from '../types';
import { GiftStatusBadge } from './GiftStatusBadge';

function defaultRevealAtLocal(): string {
  const future = new Date(Date.now() + 24 * 60 * 60 * 1000);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${future.getFullYear()}-${pad(future.getMonth() + 1)}-${pad(future.getDate())}T${pad(future.getHours())}:${pad(future.getMinutes())}`;
}

const schema = z.object({
  recipientId: z.string().refine(v => Number.isSafeInteger(Number(v)) && Number(v) > 0, '수신자 ID는 양의 정수여야 합니다.'),
  title: z.string().trim().min(1, '제목을 입력하세요.'),
  content: z.string().trim().min(1, '본문을 입력하세요.'),
  revealAt: z.string().refine(v => !Number.isNaN(Date.parse(v)), '공개 시각을 선택하세요.'),
});

interface CreateGiftFormProps {
  defaultRecipientId: number;
}

export function CreateGiftForm({ defaultRecipientId }: CreateGiftFormProps) {
  const refresh = useRefreshGifts();
  const { register, handleSubmit, resetField, formState: { isSubmitting: submitting, errors } } =
    useForm<z.infer<typeof schema>>({
      resolver: zodResolver(schema),
      defaultValues: { recipientId: String(defaultRecipientId), revealAt: defaultRevealAtLocal(), title: '', content: '' },
    });
  const [error, setError] = useState<string | null>(null);
  const [created, setCreated] = useState<GiftDetail | null>(null);

  // Reuse the same Idempotency-Key across retries of the identical draft; reset on edit or success.
  const idempotencyKeyRef = useRef<string | null>(null);

  const resetIdempotencyKey = () => {
    idempotencyKeyRef.current = null;
  };

  const submit = handleSubmit(async ({ recipientId, title, content, revealAt }) => {
    setError(null);
    setCreated(null);
    if (!idempotencyKeyRef.current) {
      idempotencyKeyRef.current = createUuid();
    }


    try {
      const result = await createGift(
        {
          recipientId: Number(recipientId),
          title: title.trim(),
          content: content.trim(),
          revealAt: new Date(revealAt).toISOString(),
        },
        idempotencyKeyRef.current,
      );
      setCreated(result);
      resetIdempotencyKey();
      resetField('title');
      resetField('content');
      void refresh();
    } catch (err: unknown) {
      setError(err instanceof ApiError ? err.message : '선물 생성에 실패했습니다.');
    }
  });

  return (
    <div className="card">
      {(error || Object.keys(errors).length > 0) && (
        <div role="alert" className="alert alert--error">
          {Object.values(errors)[0]?.message ?? error}
        </div>
      )}

      {created && (
        <div role="status" className="alert alert--success">
          선물 #{created.id}이(가) 생성되었습니다. 상태: <GiftStatusBadge status={created.status} />{' '}
          <Link to={`/gifts/${created.id}`}>상세·결제하기</Link> ·{' '}
          <Link to="/gifts">선물함으로 이동</Link>
        </div>
      )}

      <form className="form-grid" onSubmit={submit} onChange={resetIdempotencyKey}>
        <div className="form-row">
          <div className="field">
            <label htmlFor="recipientId">수신자 ID</label>
            <input
              id="recipientId"
              {...register('recipientId')} disabled={submitting}
              type="number"
              min={1}
              required
            />
          </div>

          <div className="field">
            <label htmlFor="revealAt">공개 시각</label>
            <input
              id="revealAt"
              {...register('revealAt')} disabled={submitting}
              type="datetime-local"
              required
            />
          </div>
        </div>

        <div className="field">
          <label htmlFor="title">제목</label>
          <input
            id="title"
            {...register('title')} disabled={submitting}
            type="text"
            placeholder="예: 1년 뒤 너에게 보내는 편지"
            required
          />
        </div>

        <div className="field">
          <label htmlFor="content">본문</label>
          <textarea
            id="content"
            {...register('content')} disabled={submitting}
            placeholder="공개 시각이 될 때까지 수신자에게 봉인되어 보관됩니다."
            required
          />
        </div>

        <div className="form-actions">
          <Button type="submit" disabled={submitting}>
            {submitting ? '생성 중...' : '선물 생성'}
          </Button>
          <Link to="/gifts" className="btn btn--ghost">
            취소
          </Link>
        </div>
      </form>
    </div>
  );
}
