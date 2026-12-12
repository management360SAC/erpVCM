package com.vcm.crm.controller;

import com.vcm.crm.entity.ContractedService;
import com.vcm.crm.repository.ContractedServiceRepository;
import com.vcm.crm.security.CurrentUser;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/notifications")
public class NotificationsController {

    private final ContractedServiceRepository csRepo;
    private final CurrentUser currentUser;

    public NotificationsController(ContractedServiceRepository csRepo, CurrentUser currentUser) {
        this.csRepo = csRepo;
        this.currentUser = currentUser;
    }

    // La organización sale del usuario autenticado. Antes se tomaba del query
    // param `orgId` —y caía a 1 si no venía—, así que cualquier usuario con
    // sesión podía ver los cobros pendientes de otra organización.
    @GetMapping("/pending-collection")
    public Map<String, Object> pendingCollection() {
        List<ContractedService> list = csRepo.findPendingCollection(currentUser.orgIdAsLong());
        List<Map<String, Object>> items = list.stream().map(cs -> {
            Map<String, Object> m = new HashMap<>();
            m.put("id", cs.getId());
            m.put("number", cs.getNumber());
            m.put("clientId", cs.getClientId());
            m.put("total", cs.getTotal() != null ? cs.getTotal() : BigDecimal.ZERO);
            return m;
        }).collect(Collectors.toList());

        Map<String, Object> out = new HashMap<>();
        out.put("count", items.size());
        out.put("items", items);
        return out;
    }
}
