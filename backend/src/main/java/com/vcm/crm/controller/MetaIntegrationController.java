package com.vcm.crm.controller;

import com.vcm.crm.dto.MetaIntegrationDtos.MetaConnectRequest;
import com.vcm.crm.dto.MetaIntegrationDtos.MetaStatusResponse;
import com.vcm.crm.service.MetaIntegrationService;
import com.vcm.crm.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/integrations/meta")
@RequiredArgsConstructor
public class MetaIntegrationController {

    private final MetaIntegrationService service;

    /** La organización sale siempre de la sesión (JWT), nunca de una constante ni del cliente.
     *  El webhook público (MetaWebhookController) NO usa esto: busca por verify token / page id. */
    private final CurrentUser currentUser;

    @GetMapping
    public ResponseEntity<MetaStatusResponse> getStatus() {
        return ResponseEntity.ok(service.getStatus(currentUser.orgId()));
    }

    @PostMapping("/connect")
    public ResponseEntity<MetaStatusResponse> connect(@RequestBody MetaConnectRequest req) {
        return ResponseEntity.ok(service.connect(currentUser.orgId(), req));
    }

    @DeleteMapping("/disconnect")
    public ResponseEntity<Void> disconnect() {
        service.disconnect(currentUser.orgId());
        return ResponseEntity.noContent().build();
    }
}
