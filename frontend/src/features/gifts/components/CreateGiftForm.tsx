import { useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { ApiError } from '@/types/api';
import { createGift } from '../api/create-gift';
import type { GiftDetail } from '../types';
import { GiftStatusBadge } from './GiftStatusBadge';

function createUuid(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    const v = c === 'x' ? r : (r & 0x3) | 0x8;
    return v.toString(16);
  });
}

function defaultRevealAtLocal(): string {
  const future = new Date(Date.now() + 24 * 60 * 60 * 1000);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${future.getFullYear()}-${pad(future.getMonth() + 1)}-${pad(future.getDate())}T${pad(future.getHours())}:${pad(future.getMinutes())}`;
}

interface CreateGiftFormProps {
  defaultRecipientId: number;
}

export function CreateGiftForm({ defaultRecipientId }: CreateGiftFormProps) {
  const [recipientId, setRecipientId] = useState(String(defaultRecipientId));
  const [title, setTitle] = useState('');
  const [content, setContent] = useState('');
  const [revealAt, setRevealAt] = useState(defaultRevealAtLocal);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [created, setCreated] = useState<GiftDetail | null>(null);

  // Reuse the same Idempotency-Key across retries of the identical draft; reset on edit or success.
  const idempotencyKeyRef = useRef<string | null>(null);

  const resetIdempotencyKey = () => {
    idempotencyKeyRef.current = null;
  };

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setError(null);
    setCreated(null);

    const parsedRecipient = Number(recipientId);
    if (!Number.isInteger(parsedRecipient) || parsedRecipient <= 0) {
      setError('유효한 수신자 ID(양의 정수)를 입력하세요.');
      return;
    }
    if (!title.trim() || !content.trim()) {
      setError('제목과 본문을 입력하세요.');
      return;
    }
    const revealDate = new Date(revealAt);
    if (Number.isNaN(revealDate.getTime())) {
      setError('유효한 공개 시각을 선택하세요.');
      return;
    }

    if (!idempotencyKeyRef.current) {
      idempotencyKeyRef.current = createUuid();
    }

    setSubmitting(true);
    try {
      const result = await createGift(
        {
          recipientId: parsedRecipient,
          title: title.trim(),
          content: content.trim(),
          revealAt: revealDate.toISOString(),
        },
        idempotencyKeyRef.current,
      );
      setCreated(result);
      resetIdempotencyKey();
      setTitle('');
      setContent('');
    } catch (err: unknown) {
      setError(err instanceof ApiError ? err.message : '선물 생성에 실패했습니다.');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="card">
      {error && (
        <div role="alert" className="alert alert--error">
          {error}
        </div>
      )}

      {created && (
        <div role="status" className="alert alert--success">
          선물 #{created.id}이(가) 생성되었습니다. 상태: <GiftStatusBadge status={created.status} />{' '}
          <Link to="/gifts">선물함으로 이동</Link>
        </div>
      )}

      <form className="form-grid" onSubmit={handleSubmit}>
        <div className="field">
          <label htmlFor="recipientId">수신자 ID</label>
          <input
            id="recipientId"
            name="recipientId"
            type="number"
            min={1}
            required
            value={recipientId}
            onChange={(e) => {
              setRecipientId(e.target.value);
              resetIdempotencyKey();
            }}
          />
        </div>

        <div className="field">
          <label htmlFor="title">제목</label>
          <input
            id="title"
            name="title"
            type="text"
            required
            value={title}
            onChange={(e) => {
              setTitle(e.target.value);
              resetIdempotencyKey();
            }}
          />
        </div>

        <div className="field">
          <label htmlFor="content">본문</label>
          <textarea
            id="content"
            name="content"
            required
            value={content}
            onChange={(e) => {
              setContent(e.target.value);
              resetIdempotencyKey();
            }}
          />
        </div>

        <div className="field">
          <label htmlFor="revealAt">공개 시각</label>
          <input
            id="revealAt"
            name="revealAt"
            type="datetime-local"
            required
            value={revealAt}
            onChange={(e) => {
              setRevealAt(e.target.value);
              resetIdempotencyKey();
            }}
          />
        </div>

        <div className="form-actions">
          <button type="submit" className="btn btn--primary" disabled={submitting}>
            {submitting ? '생성 중...' : '선물 생성'}
          </button>
          <Link to="/gifts" className="btn btn--ghost">
            취소
          </Link>
        </div>
      </form>
    </div>
  );
}
