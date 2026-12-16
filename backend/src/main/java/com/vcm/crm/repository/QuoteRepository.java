package com.vcm.crm.repository;

import com.vcm.crm.domain.quote.Quote;
import com.vcm.crm.domain.quote.QuoteStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import javax.persistence.LockModeType;
import java.util.Optional;

public interface QuoteRepository extends JpaRepository<Quote, Long> {

  Optional<Quote> findByIdAndOrgId(Long id, Integer orgId);

  /** Cotización de la organización con SELECT ... FOR UPDATE (aprobar/rechazar sin carreras). */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT q FROM Quote q WHERE q.id = :id AND q.orgId = :orgId")
  Optional<Quote> findByIdAndOrgIdForUpdate(@Param("id") Long id, @Param("orgId") Integer orgId);

  /** Búsqueda acotada a una organización. Usar siempre esta desde endpoints con sesión. */
  @Query(
      "SELECT q FROM Quote q " +
      "WHERE q.orgId = :orgId " +
      "AND (:text IS NULL OR :text = '' OR LOWER(q.number) LIKE LOWER(CONCAT('%', :text, '%'))) " +
      "AND (:status IS NULL OR q.status = :status) " +
      "AND (:sector IS NULL OR q.sector = :sector) " +
      "AND (:clientId IS NULL OR q.clientId = :clientId)"
  )
  Page<Quote> searchByOrg(
      @Param("orgId") Integer orgId,
      @Param("text") String text,
      @Param("status") QuoteStatus status,
      @Param("sector") String sector,
      @Param("clientId") Long clientId,
      Pageable pageable
  );

  /**
   * Búsqueda SIN filtro de organización. Se conserva sólo porque AiContextService la invoca
   * (otro módulo); TODO: migrarlo a searchByOrg y eliminar este método.
   */

  @Query(
      "SELECT q FROM Quote q " +
      "WHERE (:text IS NULL OR :text = '' OR LOWER(q.number) LIKE LOWER(CONCAT('%', :text, '%'))) " +
      "AND (:status IS NULL OR q.status = :status) " +
      "AND (:sector IS NULL OR q.sector = :sector) " +
      "AND (:clientId IS NULL OR q.clientId = :clientId)"
  )
  Page<Quote> search(
      @Param("text") String text,
      @Param("status") QuoteStatus status,
      @Param("sector") String sector,
      @Param("clientId") Long clientId,
      Pageable pageable
  );
  
}
