package com.vcm.crm.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vcm.crm.entity.Invoice;
import com.vcm.crm.entity.Payment;
import com.vcm.crm.repository.InvoiceRepository;
import com.vcm.crm.repository.PaymentRepository;
import com.vcm.crm.security.CurrentUser;
import com.vcm.crm.service.BillingService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/billing/payments")
public class PaymentsController {

    private final BillingService billingService;
    private final PaymentRepository paymentRepo;
    private final InvoiceRepository invoiceRepo;
    private final CurrentUser currentUser;
    private final ObjectMapper mapper = new ObjectMapper();

    /** Máximo de filas por página en el listado. */
    private static final int MAX_PAGE_SIZE = 100;

    @Value("${app.payments.storage:/data/payments}")
    private String paymentsRoot;

    public PaymentsController(BillingService billingService,
                              PaymentRepository paymentRepo,
                              InvoiceRepository invoiceRepo,
                              CurrentUser currentUser) {
        this.billingService = billingService;
        this.paymentRepo = paymentRepo;
        this.invoiceRepo = invoiceRepo;
        this.currentUser = currentUser;
    }

    // -------------------------------------------------------
    //  GET  /api/billing/payments  — lista paginada (sólo la organización de la sesión)
    //  El pago no tiene org_id: se filtra por la organización de su factura.
    // -------------------------------------------------------
    @GetMapping
    public Page<Map<String, Object>> list(@RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int size) {
        if (page < 0) {
            throw new IllegalArgumentException("page debe ser >= 0");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size debe estar entre 1 y " + MAX_PAGE_SIZE);
        }
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "paidAt"));
        return paymentRepo.findByOrgId(currentUser.orgIdAsLong(), pageable).map(PaymentsController::toDto);
    }

    // -------------------------------------------------------
    //  GET  /api/billing/payments/by-invoice/{invoiceId}
    //  Historial de abonos de una factura (+ saldo)
    // -------------------------------------------------------
    @GetMapping("/by-invoice/{invoiceId}")
    public ResponseEntity<?> byInvoice(@PathVariable Long invoiceId) {
        Invoice inv = invoiceRepo.findByIdAndOrgId(invoiceId, currentUser.orgIdAsLong()).orElse(null);
        if (inv == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body("Factura no encontrada: " + invoiceId);
        }

        List<Payment> payments = paymentRepo.findByInvoiceIdOrderByCreatedAtDesc(invoiceId);
        BigDecimal paid    = paymentRepo.sumValidByInvoiceId(invoiceId);
        BigDecimal total   = inv.getTotal() != null ? inv.getTotal() : BigDecimal.ZERO;
        BigDecimal balance = total.subtract(paid);
        if (balance.compareTo(BigDecimal.ZERO) < 0) balance = BigDecimal.ZERO;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("invoiceId",     invoiceId);
        result.put("invoiceNumber", inv.getNumber());
        result.put("total",         total);
        result.put("paid",          paid);
        result.put("balance",       balance);
        result.put("status",        inv.getStatus());
        result.put("payments",      payments.stream().map(PaymentsController::toDto).collect(Collectors.toList()));
        return ResponseEntity.ok(result);
    }

    // -------------------------------------------------------
    //  POST  /api/billing/payments  — registrar nuevo pago
    // -------------------------------------------------------
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> create(@RequestPart("data") String dataJson,
                                    @RequestPart(value = "file", required = false) MultipartFile file)
            throws Exception {

        Map<String, Object> body = readBody(dataJson);
        Long invoiceId   = toLong(body.get("invoiceId"));
        BigDecimal amount = parseAmount(body.get("amount"));
        String method    = asString(body.get("method"), "TRANSFERENCIA");
        String ref       = asString(body.get("refCode"), null);
        String notes     = asString(body.get("notes"), null);

        byte[] bytes = null; String original = null; String ctype = null;
        if (file != null && !file.isEmpty()) {
            bytes = file.getBytes(); original = file.getOriginalFilename(); ctype = file.getContentType();
        }

        // createdBy y orgId salen de la sesión.
        Payment p = billingService.registerPayment(invoiceId, amount, method, ref, notes,
                bytes, original, ctype, currentUser.userIdAsLong(), currentUser.orgIdAsLong());
        return ResponseEntity.ok(toDto(p));
    }

    // -------------------------------------------------------
    //  POST  /api/billing/payments/{id}/correct
    //  Corregir un pago incorrecto (preserva trazabilidad)
    // -------------------------------------------------------
    @PostMapping(value = "/{id}/correct", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> correct(@PathVariable Long id,
                                     @RequestPart("data") String dataJson,
                                     @RequestPart(value = "file", required = false) MultipartFile file)
            throws Exception {

        Map<String, Object> body = readBody(dataJson);
        BigDecimal newAmount = parseAmount(body.get("amount"));
        String method   = asString(body.get("method"), "TRANSFERENCIA");
        String ref      = asString(body.get("refCode"), null);
        String notes    = asString(body.get("notes"), null);
        String reason   = asString(body.get("correctionReason"), "Sin motivo especificado");

        byte[] bytes = null; String original = null; String ctype = null;
        if (file != null && !file.isEmpty()) {
            bytes = file.getBytes(); original = file.getOriginalFilename(); ctype = file.getContentType();
        }

        try {
            Payment corrected = billingService.correctPayment(id, newAmount, method, ref, notes,
                    reason, bytes, original, ctype, currentUser.userIdAsLong(), currentUser.orgIdAsLong());
            return ResponseEntity.ok(toDto(corrected));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // -------------------------------------------------------
    //  GET  /api/billing/payments/{id}/file  — descargar archivo
    // -------------------------------------------------------
    @GetMapping("/{id}/file")
    public ResponseEntity<Resource> download(@PathVariable Long id) {
        // Sólo comprobantes de pagos de la organización de la sesión.
        Payment p = paymentRepo.findByIdAndOrgId(id, currentUser.orgIdAsLong()).orElse(null);
        if (p == null || p.getFilePath() == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        // La ruta sale de la BD, pero igual se exige que quede dentro del directorio de comprobantes.
        Path root = Paths.get(paymentsRoot).toAbsolutePath().normalize();
        Path target = Paths.get(p.getFilePath()).toAbsolutePath().normalize();
        if (!target.startsWith(root)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        File f = target.toFile();
        if (!f.isFile()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }
        FileSystemResource res = new FileSystemResource(f);
        HttpHeaders headers = new HttpHeaders();

        // Se servía "inline" con el Content-Type que eligió quien subió el
        // archivo: subir un HTML o SVG declarado como text/html ejecutaba script
        // en el origen de la aplicación, y el JWT vive en el navegador.
        // Ahora se fuerza descarga y sólo se respeta el tipo si es de confianza.
        headers.setContentDisposition(ContentDisposition.builder("attachment")
                .filename(p.getFileName() != null ? p.getFileName() : f.getName())
                .build());
        headers.setContentType(safeContentType(p.getContentType()));
        headers.add("X-Content-Type-Options", "nosniff");
        return new ResponseEntity<>(res, headers, HttpStatus.OK);
    }

    // -------------------------------------------------------
    //  Helpers
    // -------------------------------------------------------

    /**
     * Tipos que se pueden devolver tal cual, porque el navegador no ejecuta
     * código con ellos. Cualquier otra cosa (HTML, SVG, XML...) se entrega como
     * binario opaco.
     */
    private static final java.util.Set<String> TIPOS_SEGUROS =
            new java.util.HashSet<>(java.util.Arrays.asList(
                    "image/jpeg", "image/png", "image/gif", "image/webp",
                    "image/heic", "image/heif", "application/pdf"));

    private static MediaType safeContentType(String declared) {
        if (declared != null && TIPOS_SEGUROS.contains(declared.trim().toLowerCase())) {
            try {
                return MediaType.parseMediaType(declared.trim());
            } catch (org.springframework.http.InvalidMediaTypeException ignored) {
                // cae al tipo genérico
            }
        }
        return MediaType.APPLICATION_OCTET_STREAM;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readBody(String dataJson) {
        try {
            Map<String, Object> m = mapper.readValue(dataJson, Map.class);
            if (m == null) throw new IllegalArgumentException("Datos del pago requeridos");
            return m;
        } catch (IOException e) {
            throw new IllegalArgumentException("Datos del pago inválidos");
        }
    }

    private static Long toLong(Object o) {
        if (o == null) return null;
        if (o instanceof Number) return ((Number) o).longValue();
        try {
            return Long.parseLong(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("invoiceId inválido");
        }
    }

    /** Parseo defensivo: null o texto no numérico dan 400 con mensaje claro (antes: "null" -> NumberFormatException -> 500). */
    private static BigDecimal parseAmount(Object o) {
        if (o == null || String.valueOf(o).trim().isEmpty()) {
            throw new IllegalArgumentException("El monto es requerido.");
        }
        try {
            return new BigDecimal(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("El monto no es un número válido.");
        }
    }

    /**
     * Representación pública del pago. No expone la ruta absoluta del servidor: en
     * "filePath" va la URL de descarga (el frontend sólo lo usa como indicador de que hay
     * comprobante, y descarga por /api/billing/payments/{id}/file).
     */
    private static Map<String, Object> toDto(Payment p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("number", p.getNumber());
        m.put("invoiceId", p.getInvoiceId());
        m.put("amount", p.getAmount());
        m.put("method", p.getMethod());
        m.put("refCode", p.getRefCode());
        m.put("notes", p.getNotes());
        m.put("paidAt", p.getPaidAt());
        m.put("fileName", p.getFileName());
        m.put("filePath", p.getFilePath() != null ? "/api/billing/payments/" + p.getId() + "/file" : null);
        m.put("fileSize", p.getFileSize());
        m.put("contentType", p.getContentType());
        m.put("createdBy", p.getCreatedBy());
        m.put("createdAt", p.getCreatedAt());
        m.put("status", p.getStatus());
        m.put("correctionOf", p.getCorrectionOf());
        m.put("correctionReason", p.getCorrectionReason());
        return m;
    }

    private static String asString(Object o, String def) {
        return o != null ? String.valueOf(o) : def;
    }
}
