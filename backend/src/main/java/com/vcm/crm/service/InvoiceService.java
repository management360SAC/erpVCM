// src/main/java/com/vcm/crm/service/InvoiceService.java
package com.vcm.crm.service;

import com.vcm.crm.domain.quote.Quote;
import com.vcm.crm.entity.ContractedService;
import com.vcm.crm.entity.Invoice;
import com.vcm.crm.entity.InvoiceSequence;
import com.vcm.crm.repository.ContractedServiceRepository;
import com.vcm.crm.repository.InvoiceRepository;
import com.vcm.crm.repository.InvoiceSequenceRepository;
import com.vcm.crm.repository.QuoteRepository;
import com.vcm.crm.util.AppClock;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.NoSuchElementException;

@Service
public class InvoiceService {

    /**
     * Organización "histórica". invoices.number es UNIQUE en toda la base, pero la secuencia
     * es por organización, así que para que dos organizaciones no generen el mismo número
     * las demás organizaciones llevan su id en el número (INV-{org}-YYYY-NNNN). La org 1 conserva
     * el formato original INV-YYYY-NNNN. Hacerlo de otra forma requiere una migración
     * (UNIQUE compuesto org_id + number).
     */
    static final long LEGACY_ORG_ID = 1L;

    private final InvoiceRepository invoiceRepo;
    private final ContractedServiceRepository csRepo;
    private final InvoiceSequenceRepository seqRepo;
    private final BillingService billingService;
    private final QuoteRepository quoteRepo;
    private final SequenceRowInitializer sequenceInitializer;

    public InvoiceService(InvoiceRepository invoiceRepo,
                          ContractedServiceRepository csRepo,
                          InvoiceSequenceRepository seqRepo,
                          BillingService billingService,
                          QuoteRepository quoteRepo,
                          SequenceRowInitializer sequenceInitializer) {
        this.invoiceRepo = invoiceRepo;
        this.csRepo = csRepo;
        this.seqRepo = seqRepo;
        this.billingService = billingService;
        this.quoteRepo = quoteRepo;
        this.sequenceInitializer = sequenceInitializer;
    }

    /**
     * Devuelve la factura abierta del servicio (EMITIDA o PAGADA_PARCIAL) o crea una nueva EMITIDA.
     *
     * - Bloquea el servicio contratado (FOR UPDATE) para que dos llamadas simultáneas no creen
     *   dos facturas por el mismo servicio. Debe ser lo primero que lee la transacción
     *   (REPEATABLE READ): las lecturas posteriores ya ven lo que confirmó la llamada anterior.
     * - Si el servicio ya tiene una factura PAGADA_TOTAL no crea una segunda por el total: devuelve esa.
     * - Sólo opera sobre servicios de la organización indicada.
     */
    @Transactional
    public Invoice ensureOpenInvoiceForService(Long contractedServiceId, Long orgId) {
        if (contractedServiceId == null) {
            throw new IllegalArgumentException("contractedServiceId es requerido");
        }

        ContractedService cs = csRepo.findByIdForUpdate(contractedServiceId)
                .filter(s -> orgId != null && orgId.equals(s.getOrgId()))
                .orElseThrow(() -> new NoSuchElementException("Servicio contratado no existe"));

        List<Invoice> existentes = invoiceRepo.findByContractedServiceIdOrderByCreatedAtDesc(contractedServiceId);

        // 1) Factura "abierta" existente (la más reciente)
        for (Invoice i : existentes) {
            if ("EMITIDA".equals(i.getStatus()) || "PAGADA_PARCIAL".equals(i.getStatus())) {
                billingService.recomputeBillingForService(contractedServiceId);
                return i;
            }
        }

        // 2) Ya pagada por completo: no se factura otra vez el mismo total.
        for (Invoice i : existentes) {
            if ("PAGADA_TOTAL".equals(i.getStatus())) {
                billingService.recomputeBillingForService(contractedServiceId);
                return i;
            }
        }

        // 3) Crear nueva EMITIDA
        String number = nextInvoiceNumber(cs.getOrgId());

        Invoice inv = new Invoice();
        inv.setNumber(number);
        inv.setContractedServiceId(contractedServiceId);
        inv.setClientId(cs.getClientId());
        inv.setOrgId(cs.getOrgId());
        inv.setSubTotal(cs.getSubTotal());
        inv.setIgv(cs.getIgv());
        inv.setTotal(cs.getTotal());
        inv.setCurrency(resolveCurrency(cs));
        inv.setStatus("EMITIDA");
        inv.setIssueDate(AppClock.today());
        inv.setCreatedAt(java.time.LocalDateTime.now());

        inv = invoiceRepo.save(inv);

        // Marca "FACTURADO" / estado de cobro en el contratado
        billingService.recomputeBillingForService(contractedServiceId);

        return inv;
    }

    /**
     * La moneda sale de la cotización de origen (quotes.currency). contracted_services no tiene
     * columna de moneda; si el servicio no viene de una cotización se asume PEN.
     * TODO: guardar currency en contracted_services (requiere migración).
     */
    private String resolveCurrency(ContractedService cs) {
        if (cs.getQuoteId() != null) {
            Quote q = quoteRepo.findById(cs.getQuoteId()).orElse(null);
            if (q != null && q.getCurrency() != null && !q.getCurrency().trim().isEmpty()) {
                return q.getCurrency().trim().toUpperCase();
            }
        }
        return "PEN";
    }

    /**
     * Genera INV-YYYY-#### por organización (INV-{org}-YYYY-#### para organizaciones distintas
     * de la histórica; ver LEGACY_ORG_ID). Requiere transacción activa: la fila de la secuencia
     * queda bloqueada hasta el commit de la factura.
     */
    private String nextInvoiceNumber(Long orgId) {
        int year = AppClock.year();
        if (!seqRepo.findByOrgIdAndYear(orgId, year).isPresent()) {
            try {
                sequenceInitializer.ensureInvoice(orgId, year);
            } catch (DataAccessException raced) {
                // otra petición creó la fila primero (UNIQUE org_id + year)
            }
        }
        InvoiceSequence seq = seqRepo.findByOrgIdAndYearWithLock(orgId, year)
                .orElseThrow(() -> new IllegalStateException("No se pudo inicializar la secuencia de facturas"));
        int next = (seq.getLastNumber() == null ? 0 : seq.getLastNumber()) + 1;
        seq.setLastNumber(next);
        seqRepo.save(seq);
        if (orgId != null && orgId == LEGACY_ORG_ID) {
            return String.format("INV-%d-%04d", year, next);
        }
        return String.format("INV-%d-%d-%04d", orgId, year, next);
    }
}
