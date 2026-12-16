// src/main/java/com/vcm/crm/controller/InvoiceController.java
package com.vcm.crm.controller;

import com.vcm.crm.entity.Invoice;
import com.vcm.crm.repository.InvoiceRepository;
import com.vcm.crm.repository.PaymentRepository;
import com.vcm.crm.security.CurrentUser;
import com.vcm.crm.service.InvoiceService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/billing/invoices")
public class InvoiceController {

    private final InvoiceService invoiceService;
    private final InvoiceRepository invoiceRepo;
    private final PaymentRepository paymentRepo;
    private final CurrentUser currentUser;

    public InvoiceController(InvoiceService invoiceService,
                             InvoiceRepository invoiceRepo,
                             PaymentRepository paymentRepo,
                             CurrentUser currentUser) {
        this.invoiceService = invoiceService;
        this.invoiceRepo    = invoiceRepo;
        this.paymentRepo    = paymentRepo;
        this.currentUser    = currentUser;
    }

    // -------------------------------------------------------
    //  POST /api/billing/invoices/ensure-open
    //  Asegura que exista una factura abierta para el servicio.
    //  Ahora también devuelve paid y balance.
    // -------------------------------------------------------
    @PostMapping("/ensure-open")
    public Map<String, Object> ensureOpen(@RequestBody Map<String, Object> body) {
        Long csId = parseId(body.get("contractedServiceId"));
        if (csId == null) {
            throw new IllegalArgumentException("contractedServiceId es requerido");
        }

        Invoice inv = invoiceService.ensureOpenInvoiceForService(csId, currentUser.orgIdAsLong());

        BigDecimal total   = inv.getTotal() != null ? inv.getTotal() : BigDecimal.ZERO;
        BigDecimal paid    = paymentRepo.sumValidByInvoiceId(inv.getId());
        BigDecimal balance = total.subtract(paid);
        if (balance.compareTo(BigDecimal.ZERO) < 0) balance = BigDecimal.ZERO;

        Map<String, Object> r = new HashMap<>();
        r.put("id",      inv.getId());
        r.put("number",  inv.getNumber());
        r.put("total",   total);
        r.put("paid",    paid);
        r.put("balance", balance);
        r.put("status",  inv.getStatus());
        return r;
    }

    // -------------------------------------------------------
    //  GET /api/billing/invoices/{id}
    //  Detalle de factura con saldo en tiempo real
    // -------------------------------------------------------
    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> getById(@PathVariable Long id) {
        // Una factura de otra organización responde igual que una inexistente.
        Invoice inv = invoiceRepo.findByIdAndOrgId(id, currentUser.orgIdAsLong()).orElse(null);
        if (inv == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        }

        BigDecimal total   = inv.getTotal() != null ? inv.getTotal() : BigDecimal.ZERO;
        BigDecimal paid    = paymentRepo.sumValidByInvoiceId(id);
        BigDecimal balance = total.subtract(paid);
        if (balance.compareTo(BigDecimal.ZERO) < 0) balance = BigDecimal.ZERO;

        Map<String, Object> r = new HashMap<>();
        r.put("id",                  inv.getId());
        r.put("number",              inv.getNumber());
        r.put("total",               total);
        r.put("paid",                paid);
        r.put("balance",             balance);
        r.put("status",              inv.getStatus());
        r.put("contractedServiceId", inv.getContractedServiceId());
        r.put("issueDate",           inv.getIssueDate());
        return ResponseEntity.ok(r);
    }

    private static Long parseId(Object o) {
        if (o == null) return null;
        if (o instanceof Number) return ((Number) o).longValue();
        String s = String.valueOf(o).trim();
        if (s.isEmpty()) return null;
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("contractedServiceId inválido");
        }
    }
}
