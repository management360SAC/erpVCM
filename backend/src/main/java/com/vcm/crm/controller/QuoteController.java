// src/main/java/com/vcm/crm/controller/QuoteController.java
package com.vcm.crm.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vcm.crm.domain.quote.Quote;
import com.vcm.crm.domain.quote.QuoteItem;
import com.vcm.crm.domain.quote.QuoteStatus;
import com.vcm.crm.dto.CreateQuoteRequest;
import com.vcm.crm.dto.QuoteItemResponse;
import com.vcm.crm.dto.QuoteResponse;
import com.vcm.crm.repository.QuoteRepository;
import com.vcm.crm.security.CurrentUser;
import com.vcm.crm.service.QuoteService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/quotes")
public class QuoteController {

  private static final Logger log = LoggerFactory.getLogger(QuoteController.class);
  private static final int MAX_PAGE_SIZE = 200;

  private final QuoteRepository repo;
  private final QuoteService quoteService;
  private final ObjectMapper objectMapper;
  private final CurrentUser currentUser;

  public QuoteController(QuoteRepository repo, QuoteService quoteService, ObjectMapper objectMapper,
                         CurrentUser currentUser) {
    this.repo = repo;
    this.quoteService = quoteService;
    this.objectMapper = objectMapper;
    this.currentUser = currentUser;
  }

  // ====== CREAR Y ENVIAR (multipart) ======
  // Los errores de validación (IllegalArgumentException -> 400, etc.) los mapea el manejador global.
  // Los inesperados se registran en el log y se responde un mensaje genérico (sin e.getMessage()).
  @PostMapping(value = "/email", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ResponseEntity<?> createAndSendQuote(
      @RequestPart("data") String dataJson,
      @RequestPart("file") MultipartFile pdfFile) {

    CreateQuoteRequest req = readJson(dataJson, CreateQuoteRequest.class);
    try {
      byte[] pdfBytes = pdfFile.getBytes();
      String originalFilename = pdfFile.getOriginalFilename();

      QuoteResponse response = quoteService.createAndSend(req, pdfBytes, originalFilename);
      return ResponseEntity.ok(response);

    } catch (IllegalArgumentException | IllegalStateException | NoSuchElementException e) {
      throw e;
    } catch (Exception e) {
      log.error("Error al crear/enviar la cotización", e);
      return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
          .body(new ErrorResponse("Error al crear/enviar la cotización"));
    }
  }

  // ====== COTIZACIÓN RÁPIDA (embudo de ventas, NO se guarda en el historial) ======
  @PostMapping(value = "/quick/email", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public ResponseEntity<?> sendQuickQuote(
      @RequestPart("data") String dataJson,
      @RequestPart("file") MultipartFile pdfFile) {

    com.vcm.crm.dto.SendQuoteRequest req = readJson(dataJson, com.vcm.crm.dto.SendQuoteRequest.class);
    try {
      byte[] pdfBytes = pdfFile.getBytes();
      String originalFilename = pdfFile.getOriginalFilename();

      Map<String, Object> response = quoteService.sendQuickQuote(req, pdfBytes, originalFilename);
      return ResponseEntity.ok(response);

    } catch (IllegalArgumentException | IllegalStateException | NoSuchElementException e) {
      throw e;
    } catch (Exception e) {
      log.error("Error al enviar la cotización rápida", e);
      return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
          .body(new ErrorResponse("Error al enviar la cotización rápida"));
    }
  }

  // ====== DETALLE POR ID ======
  @GetMapping("/{id}")
  public ResponseEntity<?> getById(@PathVariable Long id) {
    // Una cotización de otra organización responde igual que una inexistente.
    return repo.findByIdAndOrgId(id, currentUser.orgId())
        .map(q -> ResponseEntity.ok(toDto(q)))
        .orElse(ResponseEntity.notFound().build());
  }

  // ====== APROBAR (crea Servicio Contratado) ======
  static class StatusReason { public String reason; }

  @PatchMapping("/{id}/approve")
  public ResponseEntity<?> approveQuote(
      @PathVariable Long id,
      @RequestBody(required = false) StatusReason body) {

    String reason = (body != null && body.reason != null && !body.reason.trim().isEmpty())
        ? body.reason : "Aprobada desde el sistema";

    // Valida ENVIADA -> cambia a APROBADA -> crea ContractedService (+items) y factura -> log.
    // Estado inválido -> IllegalStateException (409), no existe/otra org -> NoSuchElementException (404).
    QuoteResponse r = quoteService.approveAndContract(id, currentUser.orgIdAsLong(), currentUser.userIdAsLong(), reason);
    return ResponseEntity.ok(r);
  }

  // ====== RECHAZAR ======
  @PatchMapping("/{id}/reject")
  public ResponseEntity<?> rejectQuote(
      @PathVariable Long id,
      @RequestBody(required = false) StatusReason body) {

    String reason = (body != null && body.reason != null && !body.reason.trim().isEmpty())
        ? body.reason : "Rechazada desde el sistema";

    QuoteResponse r = quoteService.rejectQuote(id, reason, currentUser.userIdAsLong(), currentUser.orgIdAsLong());
    return ResponseEntity.ok(r);
  }

  // ====== ITEMS DE COTIZACIÓN ======
  @GetMapping("/{quoteId}/items")
  public List<QuoteItemResponse> getQuoteItems(@PathVariable Long quoteId) {
    Quote quote = repo.findByIdAndOrgId(quoteId, currentUser.orgId())
        .orElseThrow(() -> new NoSuchElementException("Cotización no encontrada"));
    return quote.getItems().stream().map(this::toItemDto).collect(Collectors.toList());
  }

  // ====== LISTADO/PAGINADO ======
  @GetMapping
  public Page<QuoteResponse> list(
      @RequestParam(value = "q", required = false) String q,
      @RequestParam(value = "status", required = false) String status,
      @RequestParam(value = "sector", required = false) String sector,
      @RequestParam(value = "clientId", required = false) String clientIdStr,
      @RequestParam(value = "page", defaultValue = "0") int page,
      @RequestParam(value = "size", defaultValue = "10") int size) {

    if (page < 0) throw new IllegalArgumentException("page debe ser >= 0");
    if (size < 1 || size > MAX_PAGE_SIZE) {
      throw new IllegalArgumentException("size debe estar entre 1 y " + MAX_PAGE_SIZE);
    }

    QuoteStatus st = null;
    if (status != null && !status.trim().isEmpty() && !"Todos".equalsIgnoreCase(status)) {
      try {
        st = QuoteStatus.valueOf(status.trim());
      } catch (IllegalArgumentException e) {
        throw new IllegalArgumentException("Estado inválido: " + status);
      }
    }
    Long clientId = safeToLong(clientIdStr);

    Page<Quote> rows = repo.searchByOrg(
        currentUser.orgId(),
        q != null ? q.trim() : null,
        st,
        (sector != null && !"Todos".equalsIgnoreCase(sector)) ? sector : null,
        clientId,
        PageRequest.of(page, size)
    );

    List<QuoteResponse> content = rows.getContent().stream()
        .filter(Objects::nonNull)
        .map(this::toDto)
        .collect(Collectors.toList());

    return new PageImpl<>(content, rows.getPageable(), rows.getTotalElements());
  }

  // ====== ACTUALIZAR VIGENCIA ======
  @PatchMapping("/{quoteId}/valid-until")
  public ResponseEntity<?> updateValidUntil(
      @PathVariable Long quoteId,
      @RequestBody Map<String, String> body) {

    LocalDate validUntil = null;
    String validUntilStr = body != null ? body.get("validUntil") : null;
    if (validUntilStr != null && !validUntilStr.trim().isEmpty()) {
      try {
        validUntil = LocalDate.parse(validUntilStr.trim());
      } catch (DateTimeParseException e) {
        throw new IllegalArgumentException("validUntil inválido (use yyyy-MM-dd)");
      }
    }

    Quote q = repo.findByIdAndOrgId(quoteId, currentUser.orgId())
        .orElseThrow(() -> new NoSuchElementException("Cotización no encontrada"));

    if (q.getStatus() == QuoteStatus.APROBADA || q.getStatus() == QuoteStatus.RECHAZADA) {
      Map<String, Object> err = new HashMap<String, Object>();
      err.put("error", "No se puede cambiar la vigencia de una cotización " + q.getStatus().name().toLowerCase() + ".");
      return ResponseEntity.badRequest().body(err);
    }

    q.setValidUntil(validUntil);
    repo.save(q);
    return ResponseEntity.ok().build();
  }

  // ====== Helpers ======

  private <T> T readJson(String json, Class<T> type) {
    try {
      return objectMapper.readValue(json, type);
    } catch (IOException e) {
      throw new IllegalArgumentException("Datos de la cotización inválidos");
    }
  }

  private Long safeToLong(String s) {
    if (s == null) return null;
    s = s.trim();
    if (s.isEmpty() || "null".equalsIgnoreCase(s) || "undefined".equalsIgnoreCase(s)) return null;
    try { return Long.valueOf(s); } catch (Exception e) { return null; }
  }

  private QuoteItemResponse toItemDto(QuoteItem item) {
    QuoteItemResponse r = new QuoteItemResponse();
    r.id = item.getId();
    r.serviceId = item.getServiceId();
    r.name = item.getName();
    r.cost = item.getCost();
    return r;
  }

  private QuoteResponse toDto(Quote q) {
    QuoteResponse r = new QuoteResponse();
    r.id = q.getId();
    r.number = q.getNumber();
    r.clientId = q.getClientId();
    r.sector = q.getSector();
    r.currency = q.getCurrency();
    r.subTotal = q.getSubTotal();
    r.igv = q.getIgv();
    r.total = q.getTotal();
    r.status = q.getStatus();
    r.emailTo = q.getEmailTo();
    r.fileUrl = q.getFileUrl();
    r.fileSize = q.getFileSize();
    r.validUntil = q.getValidUntil();
    r.createdAt = q.getCreatedAt();
    return r;
  }

  private static class ErrorResponse {
    public String message;
    public ErrorResponse(String message) { this.message = message; }
  }
}
