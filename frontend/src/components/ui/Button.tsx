import type { ComponentProps } from 'react';

type Props = ComponentProps<'button'> & { tone?: 'primary' | 'ghost' | 'danger' };

export function Button({ tone = 'primary', className = '', type = 'button', ...props }: Props) {
  return <button type={type} className={['btn', 'btn--' + tone, className].join(' ')} {...props} />;
}
