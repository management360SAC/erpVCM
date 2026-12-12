// src/main/java/com/vcm/crm/controller/ContractedServiceController.java
package com.vcm.crm.controller;

import com.vcm.crm.dto.ContractedServiceDTO;
import com.vcm.crm.dto.CreateContractedServiceRequest;
import com.vcm.crm.entity.ContractedService.ServiceStatus;
import com.vcm.crm.security.CurrentUser;
import com.vcm.crm.service.ContractedServiceService;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

// El CORS lo define el bean global de SecurityConfig. Esta anotación declaraba
// orígenes distintos y allowCredentials=true, y al ser de nivel de método ganaba
// sobre la configuración global, dejando este controller con reglas propias.
@RestController
@RequestMapping("/api/contracted-services")
public class ContractedServiceController {

    @Autowired
    private ContractedServiceService service;

    @Autowired
    private CurrentUser currentUser;

    // ========= LISTAR =========
    // El orgId sale del usuario autenticado. Antes llegaba por query param o por
    // el header X-Org-Id, así que cualquier usuario con sesión podía listar los
    // servicios contratados de otra organización cambiando ese valor.
    @GetMapping
    public Page<ContractedServiceDTO> list(
            @RequestParam(required = false) ServiceStatus status,
            @RequestParam(required = false, name = "q") String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size
    ) {
        return service.listContractedServices(
                currentUser.orgIdAsLong(), status, q, PageRequest.of(page, size));
    }

    // ========= DETALLE =========
    @GetMapping("/{id}")
    public ContractedServiceDTO getById(@PathVariable Long id) {
        return service.getByIdForOrg(id, currentUser.orgIdAsLong());
    }

    // ========= CREAR =========
    // orgId y userId salen del token, no de los headers X-Org-Id / X-User-Id:
    // con esos headers se podía crear registros en otra organización y
    // atribuírselos a cualquier usuario.
    @PostMapping
    public ResponseEntity<ContractedServiceDTO> create(
            @RequestBody CreateContractedServiceRequest req
    ) {
        return ResponseEntity.ok(service.createContractedService(
                req, currentUser.orgIdAsLong(), currentUser.userIdAsLong()));
    }

    // ========= ACTUALIZAR =========
    @PutMapping("/{id}")
    public ResponseEntity<ContractedServiceDTO> update(
            @PathVariable Long id,
            @RequestBody CreateContractedServiceRequest req
    ) {
        return ResponseEntity.ok(
                service.updateContractedService(id, req, currentUser.orgIdAsLong()));
    }

    // ========= CAMBIAR ESTADO DE EJECUCIÓN =========
    // Recibe body JSON: { "status": "EN_EJECUCION", "endDate": "2025-12-31" }
    @PatchMapping("/{id}/status")
    public ContractedServiceDTO updateStatus(
            @PathVariable Long id,
            @RequestBody Map<String, String> body
    ) {
        String statusStr = body.get("status");
        if (statusStr == null || statusStr.trim().isEmpty()) {
            throw new IllegalArgumentException("status es requerido");
        }

        ServiceStatus status = ServiceStatus.valueOf(statusStr);

        LocalDate endDate = null;
        String endDateStr = body.get("endDate");
        if (endDateStr != null && !endDateStr.trim().isEmpty()) {
            endDate = LocalDate.parse(endDateStr); // formato ISO: 2025-11-30
        }

        return service.updateStatus(id, status, endDate, currentUser.orgIdAsLong());
    }

    // ========= RECOMPUTE =========
    @PatchMapping("/{id}/recompute")
    public ResponseEntity<?> recompute(@PathVariable Long id) {
        try {
            return ResponseEntity.ok(service.recomputeStates(id, currentUser.orgIdAsLong()));
        } catch (Exception ex) {
            HashMap<String,String> err = new HashMap<>();
            err.put("error", ex.getMessage());
            return ResponseEntity.badRequest().body(err);
        }
    }

    // ========= COMPLETE =========
    @PatchMapping("/{id}/complete")
    public ResponseEntity<?> complete(@PathVariable Long id) {
        try {
            return ResponseEntity.ok(service.completeIfPossible(id, currentUser.orgIdAsLong()));
        } catch (IllegalStateException ex) {
            HashMap<String,String> err = new HashMap<>();
            err.put("error", ex.getMessage());
            return ResponseEntity.badRequest().body(err);
        }
    }

    // ========= ELIMINAR =========
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        service.deleteContractedService(id, currentUser.orgIdAsLong());
        return ResponseEntity.noContent().build();
    }
}
