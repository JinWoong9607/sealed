import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useCallback } from 'react';
import { useAuth } from '@/lib/auth';
import { getGift } from '../api/get-gift';
import { getGifts } from '../api/get-gifts';
import type { GiftBoxTab } from '../types';

function useOwner() {
  return useAuth().session?.account.userId;
}

export function useGiftList(tab: GiftBoxTab) {
  const owner = useOwner();
  return useQuery({
    queryKey: ['gifts', owner, 'list', tab],
    queryFn: ({ signal }) => getGifts(tab, signal),
    enabled: owner != null,
  });
}

export function useGiftDetail(id: number) {
  const owner = useOwner();
  return useQuery({
    queryKey: ['gifts', owner, 'detail', id],
    queryFn: ({ signal }) => getGift(id, signal),
    enabled: owner != null && Number.isSafeInteger(id) && id > 0,
  });
}

export function useRefreshGifts() {
  const client = useQueryClient();
  const owner = useOwner();
  return useCallback(() => client.invalidateQueries({ queryKey: ['gifts', owner] }), [client, owner]);
}
