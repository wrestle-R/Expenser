export const AUTH_UNAUTHORIZED_EVENT: string;

export interface SupabaseSessionCookieState {
  present: boolean;
  signature: string | null;
  userId: string | null;
}

export function getSupabaseSessionCookieState(
  cookieString?: string
): SupabaseSessionCookieState;

export function clearSupabaseSessionCookies(): void;

export function notifyAuthUnauthorized(): void;
