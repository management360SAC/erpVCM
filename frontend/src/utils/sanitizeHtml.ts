// src/utils/sanitizeHtml.ts
//
// Saneado de HTML antes de inyectarlo con dangerouslySetInnerHTML.
//
// Hace falta en dos lugares, y en los dos el HTML es contenido no confiable:
//   - el borrador de correo que devuelve el modelo de IA (AsistenteIA), cuyo
//     contenido depende del prompt que escribe el usuario;
//   - la vista previa del cuerpo de una campaña de email (NuevaCampanaEmail).
//
// Sin esto, un `<script>` o un `<img onerror=...>` se ejecuta en el origen de
// la aplicación, y como el JWT vive en el almacenamiento del navegador, ese
// script puede leerlo.
import DOMPurify from "dompurify";

/**
 * Devuelve el HTML sin scripts, manejadores de eventos ni URLs ejecutables.
 *
 * Se apoya en la lista permitida por defecto de DOMPurify en vez de definir
 * una propia: ya cubre el marcado de formato y de tablas que necesita una
 * plantilla de correo, y ya bloquea `javascript:` sin romper las rutas
 * relativas (la plantilla de campaña referencia `/images/logo_sinFondo.png`,
 * que una lista de esquemas demasiado estricta eliminaría).
 *
 * Sólo se agregan prohibiciones explícitas para el marcado que podría sacar
 * contenido del contenedor o abrir una superficie nueva.
 */
export function sanitizeHtml(dirty: string | null | undefined): string {
  if (!dirty) return "";
  return DOMPurify.sanitize(dirty, {
    FORBID_TAGS: ["script", "iframe", "object", "embed", "form", "input", "link", "base", "meta"],
    FORBID_ATTR: ["formaction", "ping"],
  });
}
