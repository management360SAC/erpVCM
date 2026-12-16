// src/apis/http.ts
import axios, { AxiosHeaders } from "axios";
import type { InternalAxiosRequestConfig } from "axios";
import { clearSession, readSession } from "./session";

// ============================================================
// Cliente HTTP global
// ============================================================
//
// 👉 baseURL: "/api"
//    - En desarrollo, normalmente se configura un proxy en Vite:
//      /api → http://localhost:8080/api
//    - En producción, el backend puede servir bajo el mismo dominio.
//
// 👉 Este cliente se usa en todos los módulos de API:
//    import { http } from "./http";
//    http.get("/leads")
//    http.post("/alerts-reminders/alerts", body)
// ============================================================

export const http = axios.create({
  baseURL: "/api",
});

/** Token de acceso vigente (o null). Nunca devuelve "undefined"/"null" como texto. */
export function getAccessToken(): string | null {
  const t = readSession("accessToken") || readSession("token");
  return t && t !== "undefined" && t !== "null" ? t : null;
}

// ============================================================
// Interceptor REQUEST
// - Asegura headers
// - Maneja Content-Type (JSON vs FormData)
// - Adjunta JWT si existe en localStorage
// ============================================================
http.interceptors.request.use((config: InternalAxiosRequestConfig) => {
  // Aseguramos que headers sea AxiosHeaders
  if (!config.headers) {
    config.headers = new AxiosHeaders();
  } else if (!(config.headers instanceof AxiosHeaders)) {
    config.headers = new AxiosHeaders(config.headers);
  }

  const headers = config.headers as AxiosHeaders;

  // 1) Manejar Content-Type según el body
  if (config.data instanceof FormData) {
    // Dejar que el navegador maneje el boundary de multipart/form-data
    headers.delete("Content-Type");
    headers.delete("content-type");
  } else {
    // Cualquier otra cosa → JSON
    headers.set("Content-Type", "application/json");
  }

  // 2) Adjuntar token si existe
  //    Usa accessToken o token (por compatibilidad)
  const token = getAccessToken();
  if (token) {
    headers.set("Authorization", `Bearer ${token}`);
  }

  return config;
});

// ============================================================
// Sesión: refresh compartido + expiración
// ============================================================

/** Evento global que se emite cuando la sesión se cierra por 401 irrecuperable. */
export const SESSION_EXPIRED_EVENT = "vcm:session-expired";

/** True si la URL pertenece a login/refresh: ahí un 401 NO debe provocar refresh ni redirect. */
function isAuthEndpoint(url?: string): boolean {
  return !!url && /\/auth\/(login|refresh)(\?|$|\/)/.test(url);
}

// Una única renovación en vuelo, compartida por axios y authFetch.
let refreshPromise: Promise<string | null> | null = null;

async function doRefresh(): Promise<string | null> {
  const refreshToken = readSession("refreshToken");
  if (!refreshToken) return null;
  try {
    // axios "pelado": sin los interceptores de `http` para no entrar en bucle.
    const { data } = await axios.post<{ accessToken?: string; refreshToken?: string }>(
      "/api/auth/refresh",
      { refreshToken }
    );
    if (!data?.accessToken) return null;
    // Renovar en el mismo almacenamiento donde vive la sesión.
    const store = sessionStorage.getItem("refreshToken") !== null ? sessionStorage : localStorage;
    store.setItem("accessToken", data.accessToken);
    store.setItem("token", data.accessToken); // alias heredado
    if (data.refreshToken) store.setItem("refreshToken", data.refreshToken);
    return data.accessToken;
  } catch {
    return null;
  }
}

/** Renueva el access token una sola vez aunque lo pidan varias peticiones a la vez. */
function refreshAccessToken(): Promise<string | null> {
  if (!refreshPromise) {
    refreshPromise = doRefresh().finally(() => {
      refreshPromise = null;
    });
  }
  return refreshPromise;
}

/** Limpia la sesión, avisa a la app y va a /login (si no está ya ahí ni en una página pública). */
function expireSession() {
  if (typeof window === "undefined") return;
  clearSession();
  window.dispatchEvent(new Event(SESSION_EXPIRED_EVENT));
  const path = window.location.pathname;
  if (path !== "/login" && !path.startsWith("/nps")) {
    window.location.replace("/login");
  }
}

http.interceptors.response.use(
  (resp) => resp,
  async (error) => {
    const original = error?.config as (InternalAxiosRequestConfig & { _retried?: boolean }) | undefined;
    const status = error?.response?.status;

    // 401 en login/refresh: es un error de credenciales, lo muestra la pantalla de Login.
    if (status !== 401 || !original || isAuthEndpoint(original.url)) {
      return Promise.reject(error);
    }

    if (!original._retried) {
      original._retried = true;
      const newToken = await refreshAccessToken();
      if (newToken) {
        const headers =
          original.headers instanceof AxiosHeaders ? original.headers : new AxiosHeaders(original.headers);
        headers.set("Authorization", `Bearer ${newToken}`);
        original.headers = headers;
        return http(original);
      }
    }

    expireSession();
    return Promise.reject(error);
  }
);

// ============================================================
// Errores normalizados
// ============================================================

const MAX_ERROR_LEN = 300;

function statusFallback(status?: number): string {
  if (!status) return "No se pudo conectar con el servidor.";
  if (status === 401) return "Sesión no válida o expirada.";
  if (status === 403) return "No tienes permiso para realizar esta acción.";
  if (status === 404) return "Recurso no encontrado.";
  if (status === 429) return "Demasiadas solicitudes. Intenta de nuevo en unos minutos.";
  if (status >= 500) return "Error del servidor. Intenta de nuevo más tarde.";
  return "No se pudo completar la solicitud.";
}

/** Texto seguro para mostrar: sin HTML/stack traces, recortado. Devuelve "" si no sirve. */
function sanitizeText(t: string): string {
  const s = t.trim();
  if (!s || /^</.test(s) || /\n\s+at\s|Exception:|\.java:\d+/.test(s)) return "";
  return s.length > MAX_ERROR_LEN ? s.slice(0, MAX_ERROR_LEN) + "…" : s;
}

/** Extrae un mensaje legible de un cuerpo de error ({message|error|details} o texto). */
function messageFromBody(body: unknown): string {
  if (typeof body === "string") return sanitizeText(body);
  if (body && typeof body === "object") {
    const o = body as Record<string, unknown>;
    for (const k of ["message", "error", "details"]) {
      const v = o[k];
      if (typeof v === "string" && sanitizeText(v)) return sanitizeText(v);
      if (Array.isArray(v) && v.every((x) => typeof x === "string") && v.length) {
        return sanitizeText(v.join(". "));
      }
    }
  }
  return "";
}

/** Convierte cualquier error (axios, Error, string) en un mensaje corto y seguro para la UI. */
export function getErrorMessage(e: unknown): string {
  if (axios.isAxiosError(e)) {
    return messageFromBody(e.response?.data) || statusFallback(e.response?.status);
  }
  if (e instanceof Error) {
    return sanitizeText(e.message) || "Ocurrió un error inesperado.";
  }
  if (typeof e === "string") return sanitizeText(e) || "Ocurrió un error inesperado.";
  return "Ocurrió un error inesperado.";
}

/** Lee una Response no-ok de fetch y devuelve un mensaje corto y seguro (nunca HTML ni stack). */
export async function parseApiError(res: Response): Promise<string> {
  let text = "";
  try {
    text = await res.text();
  } catch {
    /* sin cuerpo */
  }
  let body: unknown = text;
  try {
    body = JSON.parse(text);
  } catch {
    /* era texto plano */
  }
  return messageFromBody(body) || statusFallback(res.status);
}

// ============================================================
// authFetch: fetch con Authorization + refresh una vez ante 401
// ============================================================

/**
 * Igual que fetch, pero añade `Authorization: Bearer <token>` solo si hay token,
 * y ante un 401 renueva la sesión una vez y reintenta. Si no se recupera, cierra sesión.
 * El body debe poder reenviarse (string, FormData, Blob), no un stream.
 */
export async function authFetch(input: RequestInfo | URL, init: RequestInit = {}): Promise<Response> {
  const send = (token: string | null) => {
    const headers = new Headers(init.headers);
    if (token) headers.set("Authorization", `Bearer ${token}`);
    else headers.delete("Authorization");
    return fetch(input, { ...init, headers });
  };

  let res = await send(getAccessToken());
  if (res.status !== 401) return res;

  const url = typeof input === "string" ? input : input instanceof URL ? input.pathname : input.url;
  if (isAuthEndpoint(url)) return res;

  const newToken = await refreshAccessToken();
  if (newToken) {
    res = await send(newToken);
    if (res.status !== 401) return res;
  }
  expireSession();
  return res;
}
