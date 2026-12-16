package com.vcm.crm.service;

import com.vcm.crm.entity.SequenceCounter;
import com.vcm.crm.repository.SequenceCounterRepository;
import com.vcm.crm.util.AppClock;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.function.IntUnaryOperator;

/**
 * Generador genérico de códigos correlativos por año, ej. PRY-2026-0001, CRG-2026-0001.
 *
 * La exclusión mutua es a nivel de base de datos (SELECT ... FOR UPDATE sobre la fila
 * del contador, que se libera al terminar la transacción del llamador), no con
 * {@code synchronized}: este último sólo serializaba dentro de una JVM y, además, no
 * servía de nada porque el commit ocurre después de salir del método sincronizado.
 * El número se consume en la misma transacción que la entidad que lo usa, así que si
 * esa transacción falla el correlativo no se pierde.
 */
@Service
public class SequenceService {

    private final SequenceCounterRepository repo;
    private final SequenceRowInitializer initializer;

    public SequenceService(SequenceCounterRepository repo, SequenceRowInitializer initializer) {
        this.repo = repo;
        this.initializer = initializer;
    }

    @Transactional
    public String next(String prefix, int padding) {
        return next(prefix, padding, null);
    }

    /**
     * @param maxExistingForYear si no es null, se invoca (sólo cuando todavía no existe la
     *        fila del contador) con el año y debe devolver el mayor correlativo ya usado
     *        por datos previos a este contador; el primer valor entregado será ese + 1.
     */
    @Transactional
    public String next(String prefix, int padding, IntUnaryOperator maxExistingForYear) {
        int year = AppClock.year();
        String key = prefix + "-" + year;

        // Primero una lectura SIN bloqueo: un SELECT ... FOR UPDATE sobre una fila que
        // no existe toma un gap lock en InnoDB y bloquearía el INSERT de la transacción
        // REQUIRES_NEW de abajo (la nuestra seguiría abierta esperándola).
        if (!repo.existsById(key)) {
            int first = 1;
            if (maxExistingForYear != null) {
                first = Math.max(0, maxExistingForYear.applyAsInt(year)) + 1;
            }
            try {
                initializer.ensureCounter(key, first);
            } catch (DataAccessException raced) {
                // Otra petición creó la fila primero: se lee con bloqueo abajo.
            }
        }
        SequenceCounter counter = repo.findByKeyForUpdate(key)
                .orElseThrow(() -> new IllegalStateException("No se pudo inicializar la secuencia " + key));

        int n = counter.getNextVal();
        counter.setNextVal(n + 1);
        repo.save(counter);

        String pattern = "%0" + padding + "d";
        return prefix + "-" + year + "-" + String.format(pattern, n);
    }
}
