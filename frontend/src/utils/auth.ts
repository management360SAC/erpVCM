// Rol y permisos de la sesión actual, para guards y menú.
import { readSession } from "../apis/session";
import { getAccessToken } from "../apis/http";
import { getRoleFromToken, normalizeRole } from "./jwt";

/** Rol real de la sesión ("" si no se pudo determinar). Nunca asume ADMIN. */
export function getCurrentRole(): string {
  const stored = normalizeRole(readSession("rol") || readSession("role"));
  return stored || getRoleFromToken(getAccessToken());
}

/** Roles que el backend exige hoy (SecurityConfig / @PreAuthorize). */
export const ROLES_ADMIN = ["ADMIN"] as const;
export const ROLES_ADMIN_MANAGER = ["ADMIN", "MANAGER"] as const;

export function hasAnyRole(allowed: readonly string[], role: string = getCurrentRole()): boolean {
  return !!role && allowed.includes(role);
}

/** Etiqueta legible del rol para mostrar en la UI ("" si se desconoce). */
export function roleLabel(role: string): string {
  return role === "ADMIN" ? "ADMINISTRADOR" : role;
}
