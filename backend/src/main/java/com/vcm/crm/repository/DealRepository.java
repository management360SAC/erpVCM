// src/main/java/com/vcm/crm/repository/DealRepository.java
package com.vcm.crm.repository;

import com.vcm.crm.entity.Deal;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DealRepository extends JpaRepository<Deal, Long> {

    List<Deal> findByOrgIdAndStatus(Integer orgId, String status);

    List<Deal> findByOrgId(Integer orgId);

    Optional<Deal> findByIdAndOrgId(Long id, Integer orgId);

    /** Tablero: trae cliente, lead y servicio en una sola consulta (evita N+1 por proxies LAZY). */
    @EntityGraph(attributePaths = {"client", "lead", "service"})
    @org.springframework.data.jpa.repository.Query("SELECT d FROM Deal d WHERE d.orgId = :orgId")
    List<Deal> findBoardByOrgId(@org.springframework.data.repository.query.Param("orgId") Integer orgId);

    /** Deal vinculado a una cotización por su número (ver QuoteService.linkDeal). */
    Optional<Deal> findFirstByOrgIdAndExternalQuoteNumberOrderByIdDesc(Integer orgId, String externalQuoteNumber);

    Optional<Deal> findFirstByOrgIdAndClient_IdAndStatus(Integer orgId, Integer clientId, String status);

    // Para importación masiva: evita duplicar el deal de una misma fila al re-subir el mismo Excel
    Optional<Deal> findFirstByOrgIdAndClient_IdAndExternalQuoteNumber(Integer orgId, Integer clientId, String externalQuoteNumber);
}
