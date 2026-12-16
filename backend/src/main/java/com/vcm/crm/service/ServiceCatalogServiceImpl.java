package com.vcm.crm.service;

import com.vcm.crm.dto.ServiceDtos.CreateServiceRequest;
import com.vcm.crm.dto.ServiceDtos.ServiceResponse;
import com.vcm.crm.dto.ServiceDtos.UpdateServiceRequest;
import com.vcm.crm.entity.BillingModel;
import com.vcm.crm.entity.ServiceCatalog;
import com.vcm.crm.repository.ServiceCatalogRepository;
import com.vcm.crm.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

/**
 * Catálogo de servicios. service_catalog sí tiene org_id: todo se acota a la organización de la sesión.
 */
@Service
@RequiredArgsConstructor
public class ServiceCatalogServiceImpl implements ServiceCatalogService {

    private final ServiceCatalogRepository repo;
    private final CurrentUser currentUser;

    @Override
    @Transactional(readOnly = true)
    public List<ServiceResponse> list() {
        return repo.findByOrgId(currentUser.orgId())
                .stream()
                .map(this::toResp)
                .collect(Collectors.toList());
    }

    @Override
    @Transactional(readOnly = true)
    public ServiceResponse get(Integer id) {
        return toResp(requireOwned(id));
    }

    @Override
    @Transactional
    public ServiceResponse create(CreateServiceRequest req) {
        ServiceCatalog s = new ServiceCatalog();
        // req.orgId se ignora: la organización sale de la sesión.
        s.setOrgId(currentUser.orgId());
        s.setName(req.getName().trim().toUpperCase());

        s.setBillingModel(req.getBillingModel() != null ? req.getBillingModel() : BillingModel.FIJO);

        // Evitar null en basePrice
        BigDecimal price = req.getBasePrice() != null ? req.getBasePrice() : BigDecimal.ZERO;
        s.setBasePrice(price);

        s.setIsActive(true);

        s = repo.save(s);
        return toResp(s);
    }

    @Override
    @Transactional
    public ServiceResponse update(Integer id, UpdateServiceRequest req) {
        ServiceCatalog s = requireOwned(id);

        if (req.getName() != null) {
            s.setName(req.getName().trim().toUpperCase());
        }
        if (req.getBasePrice() != null) {
            s.setBasePrice(req.getBasePrice());
        }
        if (req.getIsActive() != null) {
            s.setIsActive(req.getIsActive());
        }

        if (req.getBillingModel() != null) {
            s.setBillingModel(req.getBillingModel());
        }

        s = repo.save(s);
        return toResp(s);
    }

    @Override
    @Transactional
    public void delete(Integer id) {
        repo.delete(requireOwned(id));
    }

    private ServiceCatalog requireOwned(Integer id) {
        return repo.findByIdAndOrgId(id, currentUser.orgId())
                .orElseThrow(() -> new NoSuchElementException("Servicio no encontrado"));
    }

    private ServiceResponse toResp(ServiceCatalog s) {
        ServiceResponse r = new ServiceResponse();
        r.setId(s.getId());
        r.setOrgId(s.getOrgId());
        r.setName(s.getName());
        r.setBillingModel(s.getBillingModel());
        r.setBasePrice(s.getBasePrice());
        r.setIsActive(s.getIsActive());
        return r;
    }
}
