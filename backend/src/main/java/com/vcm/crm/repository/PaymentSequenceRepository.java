package com.vcm.crm.repository;

import com.vcm.crm.entity.PaymentSequence;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import javax.persistence.LockModeType;
import java.util.Optional;

public interface PaymentSequenceRepository extends JpaRepository<PaymentSequence, Integer> {

  /** Lee la fila del año con SELECT ... FOR UPDATE: serializa la numeración. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT s FROM PaymentSequence s WHERE s.year = :year")
  Optional<PaymentSequence> findByYearForUpdate(@Param("year") Integer year);
}
