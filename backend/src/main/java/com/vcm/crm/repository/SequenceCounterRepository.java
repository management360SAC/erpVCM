package com.vcm.crm.repository;

import com.vcm.crm.entity.SequenceCounter;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import javax.persistence.LockModeType;
import java.util.Optional;

public interface SequenceCounterRepository extends JpaRepository<SequenceCounter, String> {

    /** Lee el contador con SELECT ... FOR UPDATE: serializa la numeración. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM SequenceCounter c WHERE c.seqKey = :key")
    Optional<SequenceCounter> findByKeyForUpdate(@Param("key") String key);
}
