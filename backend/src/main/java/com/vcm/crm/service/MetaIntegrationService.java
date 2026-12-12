package com.vcm.crm.service;

import com.vcm.crm.dto.MetaIntegrationDtos.MetaConnectRequest;
import com.vcm.crm.dto.MetaIntegrationDtos.MetaStatusResponse;
import com.vcm.crm.entity.MetaIntegration;

public interface MetaIntegrationService {
    MetaStatusResponse getStatus(Integer orgId);
    MetaStatusResponse connect(Integer orgId, MetaConnectRequest req);
    void disconnect(Integer orgId);
    void processWebhookEvent(String body);
    boolean verifyWebhook(String mode, String challenge, String verifyToken);

    /**
     * Verifica que el cuerpo del webhook venga firmado por Meta.
     *
     * @param rawBody         cuerpo crudo de la petición, tal como llegó
     * @param signatureHeader valor del header {@code X-Hub-Signature-256}
     * @return true sólo si la firma es válida
     */
    boolean verifySignature(String rawBody, String signatureHeader);
}
