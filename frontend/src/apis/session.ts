// src/apis/session.ts
//
// Punto único de verdad para leer y limpiar la sesión del navegador.
//
// Antes de esto había tres cierres de sesión distintos (AppLayout, UserMenu y
// el interceptor de http.ts), cada uno borrando un subconjunto diferente de
// claves: el de AppLayout dejaba `accessToken` y `refreshToken` vivos, y el
// refresh token vale 7 días. Un solo lugar evita que se vuelvan a desincronizar.
//
// También resuelve el otro problema: el login escribe en localStorage o en
// sessionStorage según la casilla "Recordar este dispositivo", pero los
// lectores miraban sólo localStorage, así que la opción de no recordar no
// podía funcionar. `readSession` consulta los dos (localStorage primero, para
// no invalidar las sesiones que ya existen).

/** Todas las claves que componen una sesión. Si se agrega una, va acá. */
export const SESSION_KEYS = [
  "accessToken",
  "refreshToken",
  "token", // alias heredado de accessToken
  "username",
  "userId",
  "userFullName",
  "email",
  "celular",
  "rol",
  "role",
  "avatarUrl",
  "remember",
] as const;

/** Lee una clave de sesión, sin importar en qué almacenamiento quedó. */
export function readSession(key: string): string | null {
  if (typeof window === "undefined") return null;
  return localStorage.getItem(key) ?? sessionStorage.getItem(key);
}

/** Borra la sesión completa de ambos almacenamientos. */
export function clearSession(): void {
  if (typeof window === "undefined") return;
  for (const key of SESSION_KEYS) {
    localStorage.removeItem(key);
    sessionStorage.removeItem(key);
  }
}
