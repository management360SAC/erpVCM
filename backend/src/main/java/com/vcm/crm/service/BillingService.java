package com.vcm.crm.service;

import com.vcm.crm.entity.ContractedService;
import com.vcm.crm.entity.ContractedService.BillingStatus;
import com.vcm.crm.entity.ContractedService.CollectionStatus;
import com.vcm.crm.entity.Invoice;
import com.vcm.crm.entity.Payment;
import com.vcm.crm.entity.PaymentSequence;
import com.vcm.crm.repository.ContractedServiceRepository;
import com.vcm.crm.repository.InvoiceRepository;
import com.vcm.crm.repository.PaymentRepository;
import com.vcm.crm.repository.PaymentSequenceRepository;
import com.vcm.crm.util.AppClock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;

@Service
public class BillingService {

    private static final Logger log = LoggerFactory.getLogger(BillingService.class);

    /** Tamaño máximo del comprobante adjunto. */
    public static final long MAX_PROOF_BYTES = 5L * 1024 * 1024;

    private final PaymentRepository paymentRepo;
    private final PaymentSequenceRepository seqRepo;
    private final InvoiceRepository invoiceRepo;
    private final ContractedServiceRepository csRepo;
    private final SequenceRowInitializer sequenceInitializer;

    @Value("${app.payments.storage:/data/payments}")
    private String paymentsRoot;

    public BillingService(PaymentRepository p, PaymentSequenceRepository s,
                          InvoiceRepository i, ContractedServiceRepository csRepo,
                          SequenceRowInitializer sequenceInitializer) {
        this.paymentRepo = p;
        this.seqRepo = s;
        this.invoiceRepo = i;
        this.csRepo = csRepo;
        this.sequenceInitializer = sequenceInitializer;
    }

    /**
     * Siguiente PAY-YYYY-NNNN. Debe llamarse dentro de una transacción activa: el
     * SELECT ... FOR UPDATE sobre la fila del año se mantiene hasta el commit del pago,
     * de modo que dos pagos simultáneos no pueden recibir el mismo número.
     */
    private String nextPaymentNumber() {
        int y = AppClock.year();
        if (!seqRepo.existsById(y)) {
            try {
                sequenceInitializer.ensurePayment(y);
            } catch (DataAccessException raced) {
                // otra petición creó la fila primero
            }
        }
        PaymentSequence seq = seqRepo.findByYearForUpdate(y)
                .orElseThrow(() -> new IllegalStateException("No se pudo inicializar la secuencia de pagos " + y));
        int next = (seq.getLastNumber() == null ? 0 : seq.getLastNumber()) + 1;
        seq.setLastNumber(next);
        seqRepo.save(seq);
        return String.format("PAY-%d-%04d", y, next);
    }

    // =========================================================
    //  REGISTRAR PAGO NORMAL (admite también pagos parciales)
    // =========================================================
    @Transactional
    public Payment registerPayment(Long invoiceId, BigDecimal amount,
                                   String method, String ref, String notes,
                                   byte[] bytes, String original, String ctype,
                                   Long userId, Long orgId) throws IOException {

        BigDecimal amt = normalizeAmount(amount);
        validateTextFields(method, ref);
        if (invoiceId == null) {
            throw new IllegalArgumentException("invoiceId es requerido");
        }

        // Bloquea la factura hasta el commit: dos pagos concurrentes sobre la misma
        // factura se ejecutan uno tras otro y el segundo ve el saldo ya descontado.
        Invoice inv = invoiceRepo.findByIdAndOrgIdForUpdate(invoiceId, orgId)
                .orElseThrow(() -> new NoSuchElementException("Factura no existe: " + invoiceId));

        if ("PAGADA_TOTAL".equals(inv.getStatus())) {
            throw new IllegalStateException("La factura ya está pagada en su totalidad.");
        }

        return doRegister(inv, amt, method, ref, notes, bytes, original, userId, null);
    }

    // =========================================================
    //  CORREGIR UN PAGO EXISTENTE
    //  - Marca el original como CORREGIDO
    //  - Crea un nuevo pago VALIDO con el monto correcto
    //  El saldo se valida EXCLUYENDO el pago corregido (si el original saldó la
    //  factura, la corrección debe poder reemplazarlo).
    // =========================================================
    @Transactional
    public Payment correctPayment(Long originalPaymentId,
                                  BigDecimal newAmount,
                                  String method, String ref, String notes,
                                  String correctionReason,
                                  byte[] bytes, String originalFilename, String ctype,
                                  Long userId, Long orgId) throws IOException {

        BigDecimal amt = normalizeAmount(newAmount);
        validateTextFields(method, ref);

        // Orden de bloqueo: pago -> factura. registerPayment sólo bloquea la factura,
        // por lo que no puede formarse un ciclo.
        Payment orig = paymentRepo.findByIdAndOrgIdForUpdate(originalPaymentId, orgId)
                .orElseThrow(() -> new NoSuchElementException("Pago no encontrado: " + originalPaymentId));

        if (!"VALIDO".equals(orig.getStatus())) {
            throw new IllegalStateException("Solo se pueden corregir pagos en estado VALIDO.");
        }

        Invoice inv = invoiceRepo.findByIdAndOrgIdForUpdate(orig.getInvoiceId(), orgId)
                .orElseThrow(() -> new NoSuchElementException("Factura no existe: " + orig.getInvoiceId()));

        // 1. Marcar el pago original como CORREGIDO y volcarlo a BD para que las sumas
        //    de saldo de abajo ya lo excluyan. Si luego falla la validación, la
        //    excepción revierte toda la transacción y el original sigue VALIDO.
        orig.setStatus("CORREGIDO");
        orig.setCorrectionReason(correctionReason != null && !correctionReason.trim().isEmpty()
                ? correctionReason.trim() : "Corrección sin motivo especificado");
        paymentRepo.saveAndFlush(orig);

        // 2. Registrar el pago correcto como nuevo registro, ya enlazado al original.
        return doRegister(inv, amt, method, ref, notes, bytes, originalFilename, userId, originalPaymentId);
    }

    /** Crea el pago sobre una factura ya bloqueada por quien llama. */
    private Payment doRegister(Invoice inv, BigDecimal amt, String method, String ref, String notes,
                               byte[] bytes, String original, Long userId, Long correctionOf)
            throws IOException {

        BigDecimal pagadoPrevio = nz(paymentRepo.sumValidByInvoiceId(inv.getId()));
        BigDecimal total = nz(inv.getTotal());
        BigDecimal saldo = total.subtract(pagadoPrevio);
        if (amt.compareTo(saldo) > 0) {
            throw new IllegalArgumentException(String.format(Locale.ROOT,
                    "El monto %s supera el saldo pendiente %s", amt.toPlainString(),
                    saldo.max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP).toPlainString()));
        }

        boolean hasFile = bytes != null && bytes.length > 0;
        String storedName = null;
        String storedType = null;
        if (hasFile) {
            storedName = safeOriginalName(original);
            storedType = validateProof(storedName, bytes);
        }

        String number = nextPaymentNumber();

        Path filePath = null;
        if (hasFile) {
            Path dir = Paths.get(paymentsRoot, String.valueOf(AppClock.year()));
            Files.createDirectories(dir);
            String safeName = number + "-" + storedName.replaceAll("[^A-Za-z0-9._-]", "_");
            filePath = dir.resolve(safeName);
            Files.write(filePath, bytes);
        }

        try {
            Payment p = new Payment();
            p.setNumber(number);
            p.setInvoiceId(inv.getId());
            p.setAmount(amt);
            p.setMethod((method != null && !method.trim().isEmpty()) ? method.trim() : "TRANSFERENCIA");
            p.setRefCode(ref);
            p.setNotes(notes);
            p.setPaidAt(AppClock.now());
            p.setStatus("VALIDO");
            p.setCorrectionOf(correctionOf);
            if (filePath != null) {
                p.setFileName(storedName);
                p.setFilePath(filePath.toString());
                p.setContentType(storedType);
                p.setFileSize((long) bytes.length);
            }
            p.setCreatedBy(userId);
            p = paymentRepo.save(p);

            // Recalcular con pagos VÁLIDOS únicamente
            recalcInvoiceAndService(inv);
            return p;
        } catch (RuntimeException e) {
            // La transacción se revierte, pero el archivo ya está en disco: no dejarlo huérfano.
            if (filePath != null) {
                try { Files.deleteIfExists(filePath); }
                catch (IOException ioe) { log.warn("No se pudo borrar el comprobante huérfano {}", filePath, ioe); }
            }
            throw e;
        }
    }

    // =========================================================
    //  RECALCULAR ESTADO DE FACTURA Y SERVICIO CONTRATADO
    // =========================================================
    @Transactional
    public void recalcInvoiceAndService(Invoice inv) {
        // Solo sumar pagos VÁLIDOS
        BigDecimal pagado = nz(paymentRepo.sumValidByInvoiceId(inv.getId()));

        // Una factura anulada no se "revive" por recalcular.
        if (inv.getTotal() != null && !"ANULADA".equals(inv.getStatus())) {
            if (pagado.compareTo(inv.getTotal()) >= 0) {
                inv.setStatus("PAGADA_TOTAL");
            } else if (pagado.compareTo(BigDecimal.ZERO) > 0) {
                inv.setStatus("PAGADA_PARCIAL");
            } else {
                inv.setStatus("EMITIDA");
            }
        }
        inv.setUpdatedAt(AppClock.now());
        invoiceRepo.save(inv);

        if (inv.getContractedServiceId() != null) {
            recomputeInternal(inv.getContractedServiceId());
        }
    }

    /**
     * Recalcula los dos ejes del servicio contratado a partir de TODAS sus facturas:
     * facturación (facturado vs total del servicio) y cobro (pagos válidos vs lo que
     * corresponde cobrar).
     */
    @Transactional
    public void recomputeBillingForService(Long csId) {
        if (csId == null) return;
        recomputeInternal(csId);
    }

    private void recomputeInternal(Long csId) {
        // Se bloquea el servicio para que dos pagos de facturas distintas del mismo
        // servicio no calculen los agregados a la vez con datos viejos.
        ContractedService cs = csRepo.findByIdForUpdate(csId).orElse(null);
        if (cs == null) return;

        List<Invoice> invoices = invoiceRepo.findByContractedServiceIdOrderByCreatedAtDesc(csId);
        BigDecimal invoiced = BigDecimal.ZERO;
        boolean any = false;
        for (Invoice i : invoices) {
            if ("ANULADA".equals(i.getStatus())) continue;
            any = true;
            invoiced = invoiced.add(nz(i.getTotal()));
        }
        if (!any) return; // sin facturas vigentes no hay nada que recalcular

        BigDecimal paid = nz(paymentRepo.sumValidByContractedServiceId(csId));

        BigDecimal serviceTotal = cs.getTotal();
        BillingStatus billing = (serviceTotal == null || invoiced.compareTo(serviceTotal) >= 0)
                ? BillingStatus.FACTURADO_TOTAL
                : BillingStatus.FACTURADO_PARCIAL;

        // Referencia de cobro: el total del servicio, o lo facturado si lo supera.
        BigDecimal reference = (serviceTotal != null) ? serviceTotal : invoiced;
        if (invoiced.compareTo(reference) > 0) reference = invoiced;

        CollectionStatus collection;
        if (paid.compareTo(reference) >= 0) {
            collection = CollectionStatus.COBRADO;
        } else if (paid.compareTo(BigDecimal.ZERO) > 0) {
            collection = CollectionStatus.COBRO_PARCIAL;
        } else {
            collection = CollectionStatus.PENDIENTE_COBRO;
        }

        if (cs.getBillingStatus() != billing || cs.getCollectionStatus() != collection) {
            cs.setBillingStatus(billing);
            cs.setCollectionStatus(collection);
            csRepo.save(cs);
        }
    }

    // =========================================================
    //  VALIDACIONES
    // =========================================================

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static BigDecimal normalizeAmount(BigDecimal amount) {
        if (amount == null) {
            throw new IllegalArgumentException("El monto es requerido.");
        }
        BigDecimal a = amount.setScale(2, RoundingMode.HALF_UP);
        if (a.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("El monto debe ser mayor a 0.");
        }
        return a;
    }

    private static void validateTextFields(String method, String ref) {
        if (method != null && method.trim().length() > 30) {
            throw new IllegalArgumentException("El método de pago no puede superar 30 caracteres.");
        }
        if (ref != null && ref.length() > 100) {
            throw new IllegalArgumentException("La referencia no puede superar 100 caracteres.");
        }
    }

    /** Quita cualquier ruta del nombre que envió el cliente y limita su longitud. */
    private static String safeOriginalName(String original) {
        String n = original == null ? "" : original.trim();
        int cut = Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\'));
        if (cut >= 0) n = n.substring(cut + 1);
        if (n.isEmpty()) {
            throw new IllegalArgumentException("El comprobante debe tener nombre de archivo.");
        }
        if (n.length() > 200) {
            // conserva la extensión
            int dot = n.lastIndexOf('.');
            String ext = (dot >= 0 && n.length() - dot <= 10) ? n.substring(dot) : "";
            n = n.substring(0, 200 - ext.length()) + ext;
        }
        return n;
    }

    /**
     * Valida extensión (pdf/jpg/jpeg/png/webp), tamaño (&lt;= 5 MB) y que los primeros bytes
     * correspondan a ese formato. Devuelve el Content-Type que se guarda (derivado de la
     * extensión, no del que declaró el cliente).
     */
    private static String validateProof(String filename, byte[] b) {
        if (b.length > MAX_PROOF_BYTES) {
            throw new IllegalArgumentException("El comprobante supera el máximo de 5 MB.");
        }
        int dot = filename.lastIndexOf('.');
        String ext = dot >= 0 ? filename.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        switch (ext) {
            case "pdf":
                if (startsWith(b, '%', 'P', 'D', 'F')) return "application/pdf";
                break;
            case "jpg":
            case "jpeg":
                if (b.length > 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF)
                    return "image/jpeg";
                break;
            case "png":
                if (b.length > 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G')
                    return "image/png";
                break;
            case "webp":
                if (b.length > 12 && startsWith(b, 'R', 'I', 'F', 'F')
                        && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P')
                    return "image/webp";
                break;
            default:
                throw new IllegalArgumentException(
                        "Tipo de comprobante no permitido. Use PDF, JPG, PNG o WEBP.");
        }
        throw new IllegalArgumentException("El contenido del comprobante no corresponde a su extensión.");
    }

    private static boolean startsWith(byte[] b, char... sig) {
        if (b.length < sig.length) return false;
        for (int i = 0; i < sig.length; i++) {
            if (b[i] != (byte) sig[i]) return false;
        }
        return true;
    }
}
