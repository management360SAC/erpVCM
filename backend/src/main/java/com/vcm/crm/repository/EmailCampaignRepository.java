package com.vcm.crm.repository;

import com.vcm.crm.entity.EmailCampaign;
import com.vcm.crm.entity.EmailCampaignStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface EmailCampaignRepository extends JpaRepository<EmailCampaign, Long> {

    List<EmailCampaign> findByOrgId(Integer orgId);

    List<EmailCampaign> findByOrgIdOrderByCreatedAtDesc(Integer orgId);  // ← Agrega esta línea

    List<EmailCampaign> findByStatusAndScheduledAtLessThanEqual(EmailCampaignStatus status, LocalDateTime cutoff);

    /**
     * Reclamo atomico de la campania: pasa a ENVIANDO solo si sigue en BORRADOR o
     * PROGRAMADA. Devuelve 1 si esta instancia gano el reclamo, 0 si otra ya la tomo.
     */
    @Modifying
    @Transactional
    @Query("update EmailCampaign c set c.status = :sending where c.id = :id and c.status in (:from)")
    int claimForSending(@Param("id") Long id,
                        @Param("sending") EmailCampaignStatus sending,
                        @Param("from") java.util.Collection<EmailCampaignStatus> from);

}
