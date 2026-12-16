package com.vcm.crm.repository;

import com.vcm.crm.entity.ServiceCatalog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ServiceCatalogRepository extends JpaRepository<ServiceCatalog, Integer> {

    List<ServiceCatalog> findByOrgId(Integer orgId);

    Optional<ServiceCatalog> findByIdAndOrgId(Integer id, Integer orgId);
}
