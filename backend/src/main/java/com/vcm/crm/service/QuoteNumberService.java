package com.vcm.crm.service;

import com.vcm.crm.domain.quote.QuoteSequence;
import com.vcm.crm.repo.QuoteSequenceRepository;
import com.vcm.crm.util.AppClock;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Numeración de cotizaciones COT-YYYY-NNN.
 *
 * La secuencia es global (no por organización) porque {@code quotes.number} es único en
 * toda la base. El bloqueo es pesimista sobre la fila del año y se mantiene hasta que
 * termina la transacción que crea la cotización.
 */
@Service
public class QuoteNumberService {

    private final QuoteSequenceRepository seqRepo;
    private final SequenceRowInitializer initializer;

    public QuoteNumberService(QuoteSequenceRepository seqRepo, SequenceRowInitializer initializer) {
        this.seqRepo = seqRepo;
        this.initializer = initializer;
    }

    @Transactional
    public String nextNumber() {
        int year = AppClock.year();
        // Lectura sin bloqueo primero (ver SequenceService: evita gap lock + REQUIRES_NEW).
        if (!seqRepo.existsById(year)) {
            try {
                initializer.ensureQuote(year);
            } catch (DataAccessException raced) {
                // Otra petición creó la fila primero.
            }
        }
        QuoteSequence seq = seqRepo.findByYearForUpdate(year)
                .orElseThrow(() -> new IllegalStateException("No se pudo inicializar la secuencia de cotizaciones " + year));
        int n = seq.getNextVal();
        seq.setNextVal(n + 1);
        seqRepo.save(seq);
        return String.format("COT-%d-%03d", year, n);
    }
}
