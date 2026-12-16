package com.vcm.crm.controller;

import com.vcm.crm.dto.AiDtos;
import com.vcm.crm.security.CurrentUser;
import com.vcm.crm.security.SlidingWindowRateLimiter;
import com.vcm.crm.service.AiContextService;
import com.vcm.crm.service.AiService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import javax.validation.Valid;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/ai")
@RequiredArgsConstructor
public class AiController {

    private static final Logger log = LoggerFactory.getLogger(AiController.class);

    /** 20 peticiones por minuto y por usuario para /chat y /email/send (compartido entre ambos). */
    private static final SlidingWindowRateLimiter CHAT_EMAIL_LIMITER =
            new SlidingWindowRateLimiter(20, 60_000L);
    /** La generación de imágenes es más costosa: 10 por minuto y por usuario. */
    private static final SlidingWindowRateLimiter IMAGE_LIMITER =
            new SlidingWindowRateLimiter(10, 60_000L);

    private final AiService aiService;
    private final CurrentUser currentUser;

    private static ResponseEntity<Map<String, String>> tooManyRequests(SlidingWindowRateLimiter limiter, String key) {
        Map<String, String> body = new HashMap<>();
        String msg = "Demasiadas solicitudes. Intenta de nuevo en unos segundos.";
        body.put("message", msg);
        body.put("error", msg);
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", String.valueOf(limiter.retryAfterSeconds(key)))
                .body(body);
    }

    @PostMapping("/chat")
    public ResponseEntity<?> chat(@Valid @RequestBody AiDtos.AiChatRequest req) {
        String contextType = req.getContextType() == null ? "" : req.getContextType().trim().toLowerCase();
        if (!AiContextService.ALLOWED_CONTEXT_TYPES.contains(contextType)) {
            Map<String, String> body = new HashMap<>();
            body.put("message", "contextType inválido");
            body.put("error", "contextType inválido");
            return ResponseEntity.badRequest().body(body);
        }

        Integer orgId = currentUser.orgId();
        String rlKey = "u:" + currentUser.userId();
        if (!CHAT_EMAIL_LIMITER.tryAcquire(rlKey)) {
            return tooManyRequests(CHAT_EMAIL_LIMITER, rlKey);
        }

        try {
            String reply = aiService.chat(req.getMessage(), contextType, orgId);
            return ResponseEntity.ok(new AiDtos.AiChatResponse(reply));
        } catch (Exception e) {
            log.error("Error en el chat del asistente IA", e);
            return ResponseEntity.ok(new AiDtos.AiChatResponse(
                "Lo siento, ocurrió un error al procesar tu consulta. Intenta de nuevo en unos momentos."
            ));
        }
    }

    @PostMapping("/generate-image")
    public ResponseEntity<?> generateImage(@Valid @RequestBody AiDtos.AiImageRequest req) {
        String rlKey = "u:" + currentUser.userId();
        if (!IMAGE_LIMITER.tryAcquire(rlKey)) {
            return tooManyRequests(IMAGE_LIMITER, rlKey);
        }
        try {
            AiDtos.AiImageResponse response = aiService.generateFiscalImage(req.getPrompt());
            return ResponseEntity.ok(response);
        } catch (IllegalStateException e) {
            // Mensaje propio de configuración ("asistente no configurado"), seguro de mostrar.
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Collections.singletonMap("error", e.getMessage()));
        } catch (AiService.AiUserException e) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(Collections.singletonMap("error", e.getMessage()));
        } catch (Exception e) {
            log.error("Error generando imagen", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Collections.singletonMap("error", "Error al generar la imagen. Intenta de nuevo."));
        }
    }

    @PostMapping(value = "/email/send", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, String>> sendEmail(
            @RequestParam("to")       String to,
            @RequestParam("subject")  String subject,
            @RequestParam("htmlBody") String htmlBody,
            @RequestParam(value = "pdf", required = false) MultipartFile pdf
    ) {
        String rlKey = "u:" + currentUser.userId();
        if (!CHAT_EMAIL_LIMITER.tryAcquire(rlKey)) {
            return tooManyRequests(CHAT_EMAIL_LIMITER, rlKey);
        }
        if (to == null || to.trim().isEmpty() || subject == null || subject.trim().isEmpty()) {
            return error(HttpStatus.BAD_REQUEST, "Los campos 'to' y 'subject' son requeridos.");
        }
        try {
            byte[] pdfBytes = null;
            String pdfFilename = null;
            if (pdf != null && !pdf.isEmpty()) {
                pdfBytes = pdf.getBytes();
                // Solo PDFs reales (cabecera %PDF) y nombre de archivo saneado.
                if (pdfBytes.length < 4 || pdfBytes[0] != '%' || pdfBytes[1] != 'P'
                        || pdfBytes[2] != 'D' || pdfBytes[3] != 'F') {
                    return error(HttpStatus.BAD_REQUEST, "El adjunto debe ser un archivo PDF.");
                }
                pdfFilename = sanitizeFilename(pdf.getOriginalFilename());
            }
            aiService.sendEmail(to.trim(), subject.trim(), htmlBody, pdfBytes, pdfFilename);
            Map<String, String> ok = new HashMap<>();
            ok.put("status", "ok");
            ok.put("message", "Correo enviado a " + to.trim());
            return ResponseEntity.ok(ok);
        } catch (IllegalArgumentException e) {
            return error(HttpStatus.BAD_REQUEST, e.getMessage());
        } catch (Exception e) {
            log.error("Error enviando email via IA", e);
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "No se pudo enviar el correo. Intenta de nuevo.");
        }
    }

    private static ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        Map<String, String> err = new HashMap<>();
        err.put("status", "error");
        err.put("message", message);
        return ResponseEntity.status(status).body(err);
    }

    /** Deja solo el nombre base y caracteres seguros (sin rutas ni saltos de línea). */
    private static String sanitizeFilename(String original) {
        String name = original == null ? "" : original;
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) name = name.substring(slash + 1);
        name = name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)) name = "cotizacion.pdf";
        if (name.length() > 100) name = name.substring(name.length() - 100);
        return name;
    }
}
