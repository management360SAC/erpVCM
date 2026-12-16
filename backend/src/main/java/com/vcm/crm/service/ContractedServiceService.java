// src/main/java/com/vcm/crm/service/ContractedServiceService.java
package com.vcm.crm.service;

import com.vcm.crm.dto.ContractedServiceDTO;
import com.vcm.crm.dto.ContractedServiceItemDTO;
import com.vcm.crm.dto.CreateContractedServiceRequest;
import com.vcm.crm.entity.ContractedService;
import com.vcm.crm.entity.ContractedService.ServiceStatus;
import com.vcm.crm.entity.ContractedService.BillingStatus;
import com.vcm.crm.entity.ContractedService.CollectionStatus;
import com.vcm.crm.entity.ContractedServiceItem;
import com.vcm.crm.entity.ClientService;
import com.vcm.crm.repository.ContractedServiceRepository;
import com.vcm.crm.repository.ContractedServiceItemRepository;
import com.vcm.crm.repository.ClientServiceRepository;
import com.vcm.crm.repository.ClientRepository;
import com.vcm.crm.repository.InvoiceRepository;
import com.vcm.crm.util.AppClock;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

@Service
public class ContractedServiceService {

    @Autowired private ContractedServiceRepository contractedServiceRepository;
    @Autowired private ContractedServiceItemRepository itemRepository;
    @Autowired private ClientServiceRepository clientServiceRepository;
    @Autowired private ClientRepository clientRepository;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private SequenceService sequenceService;

    /** Organización histórica: conserva el formato SVC-YYYY-NNN; las demás llevan su id en el número. */
    private static final long LEGACY_ORG_ID = 1L;

    /** Listado con filtros */
    public Page<ContractedServiceDTO> listContractedServices(
            Long orgId, ServiceStatus status, String query, Pageable pageable) {

        Page<ContractedService> page;
        if (query != null && !query.trim().isEmpty()) {
            page = contractedServiceRepository.searchByOrgId(orgId, query.trim(), pageable);
        } else if (status != null) {
            page = contractedServiceRepository.findByOrgIdAndStatus(orgId, status, pageable);
        } else {
            page = contractedServiceRepository.findByOrgId(orgId, pageable);
        }
        return page.map(this::toDTO);
    }

    /**
     * Detalle sin comprobar organización.
     *
     * Sólo para uso interno del propio service (p. ej. para devolver el registro
     * que se acaba de crear o modificar, cuya organización ya se validó). Los
     * controllers deben usar {@link #getByIdForOrg(Long, Long)}.
     */
    public ContractedServiceDTO getById(Long id) {
        ContractedService service = contractedServiceRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Servicio contratado no encontrado"));
        ContractedServiceDTO dto = toDTO(service);
        dto.setItems(getItems(id));
        return dto;
    }

    /** Detalle, comprobando que el registro pertenezca a la organización indicada. */
    public ContractedServiceDTO getByIdForOrg(Long id, Long orgId) {
        ContractedService service = requireOwned(id, orgId);
        ContractedServiceDTO dto = toDTO(service);
        dto.setItems(getItems(service.getId()));
        return dto;
    }

    /**
     * Carga un servicio contratado verificando que sea de la organización dada.
     *
     * Antes todas las operaciones por id hacían {@code findById} a secas, así que
     * bastaba iterar ids para leer o modificar registros de otra organización.
     * Se devuelve el mismo mensaje que cuando no existe, para no revelar que el
     * id existe en otra organización.
     */
    private ContractedService requireOwned(Long id, Long orgId) {
        ContractedService service = contractedServiceRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Servicio contratado no encontrado"));
        if (orgId == null || !orgId.equals(service.getOrgId())) {
            throw new NoSuchElementException("Servicio contratado no encontrado");
        }
        return service;
    }

    /** Crear (al aprobar cotización) */
    @Transactional
    public ContractedServiceDTO createContractedService(
            CreateContractedServiceRequest request, Long orgId, Long userId) {

        if (request == null) {
            throw new IllegalArgumentException("Solicitud requerida");
        }
        requireClientOfOrg(request.getClientId(), orgId);
        validateItems(request.getItems());

        if (request.getQuoteId() != null) {
            contractedServiceRepository.findByQuoteId(request.getQuoteId())
                    .ifPresent(s -> { throw new IllegalStateException("Ya existe un servicio contratado para esta cotización"); });
        }

        ContractedService service = new ContractedService();
        service.setNumber(generateNumber(orgId));
        service.setQuoteId(request.getQuoteId());
        service.setClientId(request.getClientId());
        service.setOrgId(orgId);

        service.setStatus(request.getStatus() != null ? request.getStatus() : ServiceStatus.PENDIENTE);
        service.setBillingStatus(BillingStatus.NO_FACTURADO);
        service.setCollectionStatus(CollectionStatus.PENDIENTE_COBRO);

        service.setSubTotal(request.getSubTotal());
        service.setIgv(request.getIgv());
        service.setTotal(request.getTotal());
        service.setContractDate(request.getContractDate() != null ? request.getContractDate() : AppClock.today());
        service.setStartDate(request.getStartDate());
        service.setEndDate(request.getEndDate());
        service.setAssignedTo(request.getAssignedTo());
        service.setNotes(request.getNotes());
        service.setCreatedBy(userId);

        service = contractedServiceRepository.save(service);

        if (request.getItems() != null && !request.getItems().isEmpty()) {
            saveItems(service.getId(), request.getItems());
        }
        return getById(service.getId());
    }

    /** Actualizar */
    @Transactional
    public ContractedServiceDTO updateContractedService(
            Long id, CreateContractedServiceRequest request, Long orgId) {
        ContractedService service = requireOwned(id, orgId);

        if (request.getClientId() != null) {
            requireClientOfOrg(request.getClientId(), orgId);
        }
        validateItems(request.getItems());

        // Antes se asignaba tal cual: un clientId/status nulos fallaban en la BD (NOT NULL) con un 500.
        if (request.getClientId() != null) service.setClientId(request.getClientId());
        if (request.getStatus() != null) service.setStatus(request.getStatus());
        service.setSubTotal(request.getSubTotal());
        service.setIgv(request.getIgv());
        service.setTotal(request.getTotal());
        service.setContractDate(request.getContractDate());
        service.setStartDate(request.getStartDate());
        service.setEndDate(request.getEndDate());
        service.setAssignedTo(request.getAssignedTo());
        service.setNotes(request.getNotes());

        service = contractedServiceRepository.save(service);

        itemRepository.deleteByContractedServiceId(id);
        if (request.getItems() != null && !request.getItems().isEmpty()) {
            saveItems(id, request.getItems());
        }
        return getById(id);
    }

    /** Eliminar */
    @Transactional
    public void deleteContractedService(Long id, Long orgId) {
        requireOwned(id, orgId);
        // Borrarlo dejaría facturas (y sus pagos) huérfanas apuntando a un servicio inexistente.
        if (invoiceRepository.existsByContractedServiceId(id)) {
            throw new IllegalStateException("No se puede eliminar: el servicio ya tiene facturas emitidas.");
        }
        itemRepository.deleteByContractedServiceId(id);
        contractedServiceRepository.deleteById(id);
    }

    /**
     * Cambiar estado de ejecución, recibiendo opcionalmente una fecha de fin planificada.
     * Esto también sincroniza start/end_date y active en la tabla client_service.
     */
    @Transactional
    public ContractedServiceDTO updateStatus(
            Long id, ServiceStatus newStatus, LocalDate requestedEndDate, Long orgId) {
        ContractedService cs = requireOwned(id, orgId);

        LocalDate today = AppClock.today();

        cs.setStatus(newStatus);

        // ======== Fechas en contracted_services ========
        if (newStatus == ServiceStatus.EN_EJECUCION) {
            if (cs.getStartDate() == null) {
                cs.setStartDate(today);
            }
            if (requestedEndDate != null) {
                cs.setEndDate(requestedEndDate);
            }
        } else if (newStatus == ServiceStatus.COMPLETADO) {
            if (cs.getStartDate() == null) {
                cs.setStartDate(today);
            }
            if (cs.getEndDate() == null) {
                cs.setEndDate(requestedEndDate != null ? requestedEndDate : today);
            }
        } else if (newStatus == ServiceStatus.CANCELADO) {
            if (cs.getEndDate() == null) {
                cs.setEndDate(requestedEndDate != null ? requestedEndDate : today);
            }
        }

        contractedServiceRepository.save(cs);

        // ======== Sincronización con client_service ========
        if (cs.getClientId() != null) {
            Integer clientIdInt = cs.getClientId().intValue();
            List<ContractedServiceItem> items = itemRepository.findByContractedServiceId(id);

            for (ContractedServiceItem it : items) {
                if (it.getServiceId() == null) continue;
                Integer svcIdInt = it.getServiceId().intValue();

                ClientService clientSvc = clientServiceRepository
                        .findByClient_IdAndService_Id(clientIdInt, svcIdInt)
                        .orElse(null);

                if (clientSvc == null) {
                    // En tu flujo normal debería existir; si no, lo ignoramos.
                    continue;
                }

                if (newStatus == ServiceStatus.EN_EJECUCION) {
                    clientSvc.setActive(Boolean.TRUE);  // ACTIVO
                    if (clientSvc.getStartDate() == null) {
                        clientSvc.setStartDate(today);
                    }
                    if (requestedEndDate != null) {
                        clientSvc.setEndDate(requestedEndDate);
                    }
                } else if (newStatus == ServiceStatus.CANCELADO || newStatus == ServiceStatus.COMPLETADO) {
                    clientSvc.setActive(Boolean.FALSE);
                    // Siempre sincronizar end_date para que el job NPS dispare en la fecha correcta
                    clientSvc.setEndDate(requestedEndDate != null ? requestedEndDate : today);
                }

                clientServiceRepository.save(clientSvc);
            }
        }

        return getById(id);
    }

    /** Recalcular ejes / estados */
    @Transactional
    public ContractedServiceDTO recomputeStates(Long id, Long orgId) {
        ContractedService cs = requireOwned(id, orgId);

        if (cs.getStatus() == ServiceStatus.PENDIENTE && cs.getStartDate() != null) {
            cs.setStatus(ServiceStatus.EN_EJECUCION);
        }

        contractedServiceRepository.save(cs);
        return getById(id);
    }

    /** Completar si cumple condiciones (ejecución + cobro) */
    @Transactional
    public ContractedServiceDTO completeIfPossible(Long id, Long orgId) {
        ContractedService cs = requireOwned(id, orgId);

        if (cs.getEndDate() != null && cs.getCollectionStatus() == CollectionStatus.COBRADO) {
            cs.setStatus(ServiceStatus.COMPLETADO);
            contractedServiceRepository.save(cs);
        }
        return getById(id);
    }

    /** Items de un contratado */
    public List<ContractedServiceItemDTO> getItems(Long contractedServiceId) {
        return itemRepository.findByContractedServiceId(contractedServiceId)
                .stream().map(this::toItemDTO).collect(Collectors.toList());
    }

    /**
     * Generar número SVC-YYYY-### (SVC-{org}-YYYY-### para organizaciones distintas de la histórica).
     *
     * contracted_services.number es UNIQUE en toda la base, por eso:
     *  - el correlativo sale de un contador con bloqueo pesimista (SequenceService), no de leer el
     *    último número (dos aprobaciones simultáneas leían el mismo y chocaban);
     *  - cuando el contador del año aún no existe se siembra con el MÁXIMO NUMÉRICO ya usado (antes
     *    se ordenaba el texto: "SVC-2026-999" > "SVC-2026-1000");
     *  - las organizaciones distintas de la 1 llevan su id en el número para no chocar con la org 1.
     *    Esto no altera el formato visible de la org 1. (Lo ideal es un UNIQUE compuesto
     *    org_id + number; requiere migración.)
     */
    private String generateNumber(Long orgId) {
        String prefix = (orgId != null && orgId == LEGACY_ORG_ID) ? "SVC" : "SVC-" + orgId;
        return sequenceService.next(prefix, 3, year -> maxUsed(prefix + "-" + year + "-"));
    }

    private int maxUsed(String fullPrefix) {
        int max = 0;
        for (String n : contractedServiceRepository.findNumbersByPrefix(fullPrefix)) {
            String tail = n.substring(fullPrefix.length());
            try {
                max = Math.max(max, Integer.parseInt(tail));
            } catch (NumberFormatException ignored) {
                // número con otro formato: no cuenta
            }
        }
        return max;
    }

    private void requireClientOfOrg(Long clientId, Long orgId) {
        if (clientId == null) {
            throw new IllegalArgumentException("clientId es requerido");
        }
        if (orgId == null || !clientRepository.findByIdAndOrgId(clientId.intValue(), orgId.intValue()).isPresent()) {
            throw new IllegalArgumentException("Cliente no encontrado");
        }
    }

    private void validateItems(List<ContractedServiceItemDTO> items) {
        if (items == null) return;
        for (ContractedServiceItemDTO d : items) {
            if (d == null || d.getCost() == null || d.getCost().signum() < 0) {
                throw new IllegalArgumentException("Cada ítem requiere un costo >= 0");
            }
            if (d.getQuantity() != null && d.getQuantity() < 1) {
                throw new IllegalArgumentException("La cantidad de cada ítem debe ser >= 1");
            }
        }
    }

    private void saveItems(Long contractedServiceId, List<ContractedServiceItemDTO> items) {
        for (ContractedServiceItemDTO d : items) {
            ContractedServiceItem it = new ContractedServiceItem();
            it.setContractedServiceId(contractedServiceId);
            it.setServiceId(d.getServiceId());
            it.setName(d.getName());
            it.setDescription(d.getDescription());
            it.setCost(d.getCost());
            it.setQuantity(d.getQuantity() != null ? d.getQuantity() : 1);
            it.setLineTotal(d.getCost().multiply(BigDecimal.valueOf(it.getQuantity())));
            itemRepository.save(it);
        }
    }

    private ContractedServiceDTO toDTO(ContractedService s) {
        ContractedServiceDTO dto = new ContractedServiceDTO();
        dto.setId(s.getId());
        dto.setNumber(s.getNumber());
        dto.setQuoteId(s.getQuoteId());
        dto.setClientId(s.getClientId());
        dto.setOrgId(s.getOrgId());
        dto.setStatus(s.getStatus());
        dto.setBillingStatus(s.getBillingStatus());
        dto.setCollectionStatus(s.getCollectionStatus());
        dto.setSubTotal(s.getSubTotal());
        dto.setIgv(s.getIgv());
        dto.setTotal(s.getTotal());
        dto.setContractDate(s.getContractDate());
        dto.setStartDate(s.getStartDate());
        dto.setEndDate(s.getEndDate());
        dto.setAssignedTo(s.getAssignedTo());
        dto.setNotes(s.getNotes());
        dto.setCreatedAt(s.getCreatedAt());
        dto.setCreatedBy(s.getCreatedBy());
        dto.setUpdatedAt(s.getUpdatedAt());
        return dto;
    }

    private ContractedServiceItemDTO toItemDTO(ContractedServiceItem it) {
        ContractedServiceItemDTO dto = new ContractedServiceItemDTO();
        dto.setId(it.getId());
        dto.setContractedServiceId(it.getContractedServiceId());
        dto.setServiceId(it.getServiceId());
        dto.setName(it.getName());
        dto.setDescription(it.getDescription());
        dto.setCost(it.getCost());
        dto.setQuantity(it.getQuantity());
        dto.setLineTotal(it.getLineTotal());
        return dto;
    }
}
