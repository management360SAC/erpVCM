package com.vcm.crm.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import javax.persistence.LockModeType;
import java.util.List;
import java.util.Optional;

import com.vcm.crm.entity.Payment;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

  /** Suma total pagado por factura (todos los pagos, incl. corregidos) */
  @Query("select coalesce(sum(p.amount), 0) from Payment p where p.invoiceId in (" +
         "select i.id from Invoice i where i.contractedServiceId = :csId)")
  BigDecimal sumByContractedServiceId(@Param("csId") Long contractedServiceId);

  /** Suma pagos VÁLIDOS por factura (excluye CORREGIDO/ANULADO) */
  @Query("select coalesce(sum(p.amount),0) from Payment p " +
         "where p.invoiceId = :invoiceId and p.status = 'VALIDO'")
  BigDecimal sumValidByInvoiceId(@Param("invoiceId") Long invoiceId);

  /** Suma pagos VÁLIDOS por servicio contratado */
  @Query("select coalesce(sum(p.amount), 0) from Payment p " +
         "where p.invoiceId in (" +
         "  select i.id from Invoice i where i.contractedServiceId = :csId" +
         ") and p.status = 'VALIDO'")
  BigDecimal sumValidByContractedServiceId(@Param("csId") Long csId);

  /** Historial de pagos de una factura, más reciente primero */
  List<Payment> findByInvoiceIdOrderByCreatedAtDesc(Long invoiceId);

  /** Pagos de las facturas de una organización (el pago no tiene org_id: se filtra por su factura). */
  @Query(value = "select p from Payment p where p.invoiceId in " +
                 "(select i.id from Invoice i where i.orgId = :orgId)",
         countQuery = "select count(p) from Payment p where p.invoiceId in " +
                      "(select i.id from Invoice i where i.orgId = :orgId)")
  Page<Payment> findByOrgId(@Param("orgId") Long orgId, Pageable pageable);

  /** Pago de la organización (vía su factura). */
  @Query("select p from Payment p where p.id = :id and p.invoiceId in " +
         "(select i.id from Invoice i where i.orgId = :orgId)")
  Optional<Payment> findByIdAndOrgId(@Param("id") Long id, @Param("orgId") Long orgId);

  /** Igual que {@link #findByIdAndOrgId} pero con SELECT ... FOR UPDATE (corrección de pagos). */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select p from Payment p where p.id = :id and p.invoiceId in " +
         "(select i.id from Invoice i where i.orgId = :orgId)")
  Optional<Payment> findByIdAndOrgIdForUpdate(@Param("id") Long id, @Param("orgId") Long orgId);
}
