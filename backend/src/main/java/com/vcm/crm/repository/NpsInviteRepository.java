package com.vcm.crm.repository;

import com.vcm.crm.entity.NpsInvite;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import javax.persistence.LockModeType;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface NpsInviteRepository extends JpaRepository<NpsInvite, Integer> {

  Optional<NpsInvite> findByToken(String token);

  /** Bloqueo pesimista: serializa respuestas concurrentes a la misma invitacion. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT i FROM NpsInvite i WHERE i.token = :token")
  Optional<NpsInvite> findByTokenForUpdate(@Param("token") String token);

  boolean existsByToken(String token);

  Optional<NpsInvite> findFirstByClientService_IdAndServiceEndDateOrderByIdDesc(Integer clientServiceId, LocalDate serviceEndDate);

  boolean existsByClientService_Id(Integer clientServiceId);

  // Duplicado real = ya se envió una invitación para ESTE ciclo del servicio
  // (mismo client_service_id + mismo end_date). Permite una nueva encuesta
  // en cada renovación, aunque se reutilice la misma fila de client_service.
  boolean existsByClientService_IdAndServiceEndDate(Integer clientServiceId, LocalDate serviceEndDate);

  Optional<NpsInvite> findFirstByClientService_IdAndStatusOrderByIdDesc(Integer clientServiceId, NpsInvite.Status status);

  List<NpsInvite> findByStatus(NpsInvite.Status status);

  List<NpsInvite> findByStatusAndExpiresAtBefore(
      NpsInvite.Status status,
      LocalDateTime expiresBefore
  );

  // PENDING = invitacion creada pero cuyo correo aun no salio: no cuenta como enviada.
  @Query("SELECT COUNT(i) FROM NpsInvite i WHERE i.sentAt BETWEEN :from AND :to " +
         "AND i.status <> com.vcm.crm.entity.NpsInvite$Status.PENDING " +
         "AND i.clientService.client.orgId = :orgId")
  long countSentBetween(
      @Param("from") LocalDateTime from,
      @Param("to") LocalDateTime to,
      @Param("orgId") Integer orgId
  );
}
