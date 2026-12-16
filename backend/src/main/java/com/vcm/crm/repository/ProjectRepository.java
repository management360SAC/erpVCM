package com.vcm.crm.repository;

import com.vcm.crm.entity.Project;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProjectRepository extends JpaRepository<Project, Long> {

    java.util.Optional<Project> findByIdAndOrgId(Long id, Integer orgId);

    // Nota: antes la búsqueda usaba p.client.legalName, que HQL traduce a INNER JOIN y
    // dejaba fuera del listado los proyectos sin cliente. Ahora es LEFT JOIN.

    @Query(
        "SELECT p FROM Project p LEFT JOIN p.client c " +
        "WHERE p.orgId = :orgId " +
        "AND (:text IS NULL OR :text = '' " +
        "     OR LOWER(p.code) LIKE LOWER(CONCAT('%', :text, '%')) " +
        "     OR LOWER(p.name) LIKE LOWER(CONCAT('%', :text, '%')) " +
        "     OR LOWER(p.ownerName) LIKE LOWER(CONCAT('%', :text, '%')) " +
        "     OR LOWER(c.legalName) LIKE LOWER(CONCAT('%', :text, '%'))) " +
        "AND (:status IS NULL OR :status = '' OR p.status = :status)"
    )
    Page<Project> search(
        @Param("orgId") Integer orgId,
        @Param("text") String text,
        @Param("status") String status,
        Pageable pageable
    );
}
