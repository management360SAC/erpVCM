package com.vcm.crm.service;

import com.vcm.crm.domain.quote.QuoteSequence;
import com.vcm.crm.entity.InvoiceSequence;
import com.vcm.crm.entity.PaymentSequence;
import com.vcm.crm.entity.SequenceCounter;
import com.vcm.crm.repository.InvoiceSequenceRepository;
import com.vcm.crm.repository.PaymentSequenceRepository;
import com.vcm.crm.repo.QuoteSequenceRepository;
import com.vcm.crm.repository.SequenceCounterRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Crea la fila de una secuencia si todavía no existe, en una transacción propia
 * (REQUIRES_NEW).
 *
 * Es un bean aparte a propósito: si dos peticiones intentan crear la primera fila
 * del año a la vez, una de las dos falla por clave duplicada. Con la creación en
 * una transacción independiente, esa falla no deja marcada como "rollback-only" la
 * transacción de negocio (ni invalida su sesión de Hibernate); quien llama captura
 * la excepción y vuelve a leer la fila con bloqueo.
 *
 * Además, así la fila existe y está confirmada antes del SELECT ... FOR UPDATE, por
 * lo que no se bloquea un "hueco" inexistente del índice (fuente clásica de
 * deadlocks en InnoDB).
 */
@Component
public class SequenceRowInitializer {

    private final PaymentSequenceRepository paymentSeqRepo;
    private final InvoiceSequenceRepository invoiceSeqRepo;
    private final QuoteSequenceRepository quoteSeqRepo;
    private final SequenceCounterRepository counterRepo;

    public SequenceRowInitializer(PaymentSequenceRepository paymentSeqRepo,
                                  InvoiceSequenceRepository invoiceSeqRepo,
                                  QuoteSequenceRepository quoteSeqRepo,
                                  SequenceCounterRepository counterRepo) {
        this.paymentSeqRepo = paymentSeqRepo;
        this.invoiceSeqRepo = invoiceSeqRepo;
        this.quoteSeqRepo = quoteSeqRepo;
        this.counterRepo = counterRepo;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void ensurePayment(int year) {
        if (!paymentSeqRepo.existsById(year)) {
            paymentSeqRepo.saveAndFlush(new PaymentSequence(year, 0));
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void ensureInvoice(Long orgId, int year) {
        if (!invoiceSeqRepo.findByOrgIdAndYear(orgId, year).isPresent()) {
            InvoiceSequence s = new InvoiceSequence();
            s.setOrgId(orgId);
            s.setYear(year);
            s.setLastNumber(0);
            invoiceSeqRepo.saveAndFlush(s);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void ensureQuote(int year) {
        if (!quoteSeqRepo.existsById(year)) {
            QuoteSequence s = new QuoteSequence();
            s.setSeqYear(year);
            s.setNextVal(1);
            quoteSeqRepo.saveAndFlush(s);
        }
    }

    /** @param firstValue primer valor que debe entregar el contador (next_val inicial) */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void ensureCounter(String key, int firstValue) {
        if (!counterRepo.existsById(key)) {
            SequenceCounter c = new SequenceCounter();
            c.setSeqKey(key);
            c.setNextVal(firstValue);
            counterRepo.saveAndFlush(c);
        }
    }
}
