package com.vcm.crm.repo;

import com.vcm.crm.domain.quote.QuoteSequence;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import javax.persistence.LockModeType;
import java.util.Optional;

public interface QuoteSequenceRepository extends JpaRepository<QuoteSequence, Integer> {

  /** Lee la fila del año con SELECT ... FOR UPDATE: serializa la numeración. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT s FROM QuoteSequence s WHERE s.seqYear = :year")
  Optional<QuoteSequence> findByYearForUpdate(@Param("year") Integer year);
}
