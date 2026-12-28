export function WaxSealIcon({ size = 28 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 36 36" fill="none" aria-hidden="true">
      <circle cx="18" cy="18" r="16" fill="url(#waxGrad)" />
      <circle cx="18" cy="18" r="11.5" stroke="#F8E7D2" strokeOpacity="0.55" strokeWidth="1.2" strokeDasharray="2 2" />
      <path
        d="M12.5 14.5L18 18.8L23.5 14.5M12.5 14.5H23.5V22.2H12.5V14.5Z"
        stroke="#FFF8F0"
        strokeWidth="1.5"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
      <defs>
        <radialGradient id="waxGrad" cx="0" cy="0" r="1" gradientUnits="userSpaceOnUse" gradientTransform="translate(13 11) rotate(52) scale(24)">
          <stop stopColor="#C13B3B" />
          <stop offset="0.65" stopColor="#8F2222" />
          <stop offset="1" stopColor="#691616" />
        </radialGradient>
      </defs>
    </svg>
  );
}

export function LockEnvelopeIcon({ size = 36 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 40 40" fill="none" aria-hidden="true">
      <rect x="4" y="10" width="32" height="22" rx="4" fill="#FFFDF9" stroke="#C9BFA9" strokeWidth="1.6" />
      <path d="M5.5 12L20 22.5L34.5 12" stroke="#C9BFA9" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" />
      <circle cx="20" cy="22" r="6.5" fill="#9B2C2C" />
      <rect x="17.5" y="21.4" width="5" height="3.8" rx="1" fill="#FFF8F0" />
      <path d="M18.4 21.4V20.2C18.4 19.3 19.1 18.6 20 18.6C20.9 18.6 21.6 19.3 21.6 20.2V21.4" stroke="#FFF8F0" strokeWidth="1.2" />
    </svg>
  );
}

export function TicketIcon({ size = 18 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 20 20" fill="none" aria-hidden="true">
      <path
        d="M3 6.5A1.5 1.5 0 0 1 4.5 5h11A1.5 1.5 0 0 1 17 6.5V8a2 2 0 1 0 0 4v1.5a1.5 1.5 0 0 1-1.5 1.5h-11A1.5 1.5 0 0 1 3 13.5V12a2 2 0 1 0 0-4V6.5Z"
        stroke="currentColor"
        strokeWidth="1.5"
        strokeLinejoin="round"
      />
      <path d="M12 5.5v9" stroke="currentColor" strokeWidth="1.3" strokeDasharray="2 2" />
    </svg>
  );
}

export function ClockIcon({ size = 16 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 16 16" fill="none" aria-hidden="true">
      <circle cx="8" cy="8" r="6.25" stroke="currentColor" strokeWidth="1.4" />
      <path d="M8 4.8V8.2L10.3 9.5" stroke="currentColor" strokeWidth="1.4" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

export function ArrowRightIcon({ size = 16 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 16 16" fill="none" aria-hidden="true">
      <path d="M3.5 8H12.5M9 4.5L12.5 8L9 11.5" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

export function GiftBoxIcon({ size = 18 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 20 20" fill="none" aria-hidden="true">
      <rect x="3" y="7.5" width="14" height="9.5" rx="2" stroke="currentColor" strokeWidth="1.5" />
      <path d="M2.5 7.5H17.5V5.5C17.5 4.95 17.05 4.5 16.5 4.5H3.5C2.95 4.5 2.5 4.95 2.5 5.5V7.5Z" stroke="currentColor" strokeWidth="1.5" />
      <path d="M10 4.5V17" stroke="currentColor" strokeWidth="1.5" />
      <path d="M10 4.5C10 3.1 8.9 2.2 7.7 2.2C6.7 2.2 6.2 2.9 6.2 3.5C6.2 4.1 6.8 4.5 7.7 4.5H10ZM10 4.5C10 3.1 11.1 2.2 12.3 2.2C13.3 2.2 13.8 2.9 13.8 3.5C13.8 4.1 13.2 4.5 12.3 4.5H10Z" stroke="currentColor" strokeWidth="1.3" strokeLinejoin="round" />
    </svg>
  );
}

export function PlusCircleIcon({ size = 18 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 20 20" fill="none" aria-hidden="true">
      <circle cx="10" cy="10" r="7.25" stroke="currentColor" strokeWidth="1.5" />
      <path d="M10 6.75V13.25M6.75 10H13.25" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" />
    </svg>
  );
}

export function BellIcon({ size = 18 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 20 20" fill="none" aria-hidden="true">
      <path
        d="M5.5 8.5A4.5 4.5 0 0 1 14.5 8.5C14.5 12 16 13.3 16.5 14H3.5C4 13.3 5.5 12 5.5 8.5Z"
        stroke="currentColor"
        strokeWidth="1.5"
        strokeLinejoin="round"
      />
      <path d="M8.3 14.2C8.6 15.2 9.2 15.8 10 15.8C10.8 15.8 11.4 15.2 11.7 14.2" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" />
    </svg>
  );
}
