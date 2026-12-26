export const AUTH_UNAUTHORIZED_EVENT: string;

export interface SupabaseSessionCookieState {
  present: boolean;
  signature: string | null;
  userId: string | null;
}

export interface AuthSessionGeneration {
  id: number;
  signature: string | null;
  userId: string | null;
}

export function getSupabaseSessionCookieState(
  cookieString?: string
): SupabaseSessionCookieState;

export function getAuthSessionGeneration(): AuthSessionGeneration;

export function isAuthSessionGenerationCurrent(
  generation: AuthSessionGeneration
): boolean;

export function advanceAuthSessionGeneration(): number;

export function clearSupabaseSessionCookies(): void;

export function notifyAuthUnauthorized(
  generation: AuthSessionGeneration
): boolean;
