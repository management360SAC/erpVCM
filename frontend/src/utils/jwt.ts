// Utilidades para leer (NO validar) un JWT en el cliente. La firma la valida el backend.

export type JwtClaims = Record<string, unknown>;

/** Decodifica el payload de un JWT. Soporta base64url (-/_ y sin padding) y UTF-8. */
export function decodeJwt(token?: string | null): JwtClaims | null {
  if (!token) return null;
  try {
    const payload = token.split(".")[1];
    if (!payload) return null;
    const b64 = payload.replace(/-/g, "+").replace(/_/g, "/");
    const padded = b64 + "=".repeat((4 - (b64.length % 4)) % 4);
    const bytes = Uint8Array.from(atob(padded), (c) => c.charCodeAt(0));
    const parsed: unknown = JSON.parse(new TextDecoder().decode(bytes));
    return parsed && typeof parsed === "object" ? (parsed as JwtClaims) : null;
  } catch {
    return null;
  }
}

export function getUsernameFromToken(token?: string | null): string | null {
  const sub = decodeJwt(token)?.sub;
  return typeof sub === "string" && sub ? sub : null;
}

/** Normaliza un rol: mayúsculas y sin prefijo "ROLE_". */
export function normalizeRole(role?: string | null): string {
  return (role ?? "").trim().toUpperCase().replace(/^ROLE_/, "");
}

/**
 * Rol declarado en el token, si el backend lo incluye (claims `role`, `rol`,
 * `roles` o `authorities`). Hoy el JWT solo trae `sub` y `type`, así que puede ser "".
 */
export function getRoleFromToken(token?: string | null): string {
  const c = decodeJwt(token);
  if (!c) return "";
  for (const key of ["role", "rol", "roles", "authorities"]) {
    const v = c[key];
    const first = Array.isArray(v) ? v[0] : v;
    const raw =
      typeof first === "string"
        ? first
        : first && typeof first === "object" && typeof (first as { authority?: unknown }).authority === "string"
          ? (first as { authority: string }).authority
          : "";
    if (raw) return normalizeRole(raw);
  }
  return "";
}
