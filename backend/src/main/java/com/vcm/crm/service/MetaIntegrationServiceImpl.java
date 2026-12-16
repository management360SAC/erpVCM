package com.vcm.crm.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vcm.crm.dto.MetaIntegrationDtos.MetaConnectRequest;
import com.vcm.crm.dto.MetaIntegrationDtos.MetaStatusResponse;
import com.vcm.crm.entity.Lead;
import com.vcm.crm.entity.MetaIntegration;
import com.vcm.crm.model.LeadStatus;
import com.vcm.crm.repository.LeadRepository;
import com.vcm.crm.repository.MetaIntegrationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Slf4j
@Service
@RequiredArgsConstructor
public class MetaIntegrationServiceImpl implements MetaIntegrationService {

    private static final String GRAPH_API_BASE = "https://graph.facebook.com/v19.0";
    private static final DateTimeFormatter FMT = DateTimeFormatter.ISO_DATE_TIME;

    private final MetaIntegrationRepository repo;
    private final LeadRepository leadRepo;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate;

    /** App secret de la app de Meta, usado para validar la firma del webhook. */
    @Value("${app.meta.appSecret:}")
    private String appSecret;

    @Override
    @Transactional // no readOnly: getOrCreate puede insertar la fila de la org la primera vez
    public MetaStatusResponse getStatus(Integer orgId) {
        MetaIntegration integration = getOrCreate(orgId);
        return toResponse(integration);
    }

    @Override
    @Transactional
    public MetaStatusResponse connect(Integer orgId, MetaConnectRequest req) {
        MetaIntegration integration = getOrCreate(orgId);
        integration.setPageId(req.getPageId());
        integration.setPageName(req.getPageName());
        integration.setPageAccessToken(req.getPageAccessToken());
        integration.setVerifyToken(req.getVerifyToken());
        integration.setStatus(MetaIntegration.MetaStatus.CONNECTED);
        integration.setUpdatedAt(LocalDateTime.now());
        repo.save(integration);
        return toResponse(integration);
    }

    @Override
    @Transactional
    public void disconnect(Integer orgId) {
        MetaIntegration integration = getOrCreate(orgId);
        integration.setStatus(MetaIntegration.MetaStatus.DISCONNECTED);
        integration.setPageAccessToken(null);
        integration.setUpdatedAt(LocalDateTime.now());
        repo.save(integration);
    }

    @Override
    public boolean verifyWebhook(String mode, String challenge, String verifyToken) {
        if (!"subscribe".equals(mode)) return false;
        return repo.findByVerifyToken(verifyToken).isPresent();
    }

    /**
     * Comprueba el header X-Hub-Signature-256 que Meta firma con el app secret.
     *
     * Sin esto el endpoint POST /api/webhooks/meta es público y sin autenticar:
     * cualquiera en internet puede inyectar leads falsos en el CRM. Falla cerrado
     * — si no hay app secret configurado, no se acepta ningún evento.
     */
    @Override
    public boolean verifySignature(String rawBody, String signatureHeader) {
        if (appSecret == null || appSecret.trim().isEmpty()) {
            log.error("META_APP_SECRET no está configurado: se rechaza el evento de webhook.");
            return false;
        }
        if (rawBody == null || signatureHeader == null || !signatureHeader.startsWith("sha256=")) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(appSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(rawBody.getBytes(StandardCharsets.UTF_8));

            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) hex.append(String.format("%02x", b));
            String expected = "sha256=" + hex;

            // Comparación en tiempo constante.
            return MessageDigest.isEqual(
                    expected.getBytes(StandardCharsets.UTF_8),
                    signatureHeader.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            log.error("No se pudo calcular la firma del webhook de Meta", e);
            return false;
        }
    }

    @Override
    @Transactional
    public void processWebhookEvent(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            if (!"page".equals(root.path("object").asText())) return;

            JsonNode entries = root.path("entry");
            for (JsonNode entry : entries) {
                String pageId = entry.path("id").asText();
                JsonNode changes = entry.path("changes");
                for (JsonNode change : changes) {
                    if ("leadgen".equals(change.path("field").asText())) {
                        String leadgenId = change.path("value").path("leadgen_id").asText();
                        processLeadgenEvent(pageId, leadgenId);
                    }
                }
            }
        } catch (Exception e) {
            log.error("Error processing Meta webhook event", e);
        }
    }

    private void processLeadgenEvent(String pageId, String leadgenId) {
        MetaIntegration integration = repo.findByPageId(pageId).orElse(null);
        if (integration == null || integration.getPageAccessToken() == null) {
            log.warn("No Meta integration found for page {}", pageId);
            return;
        }

        // Meta reintenta el mismo evento de webhook si no responde 200 a tiempo (o por
        // reentrega manual); sin este chequeo cada reintento crea un lead duplicado.
        if (leadRepo.existsByExternalLeadId(leadgenId)) {
            log.info("Meta lead {} ya fue procesado antes, se omite (reintento de webhook).", leadgenId);
            return;
        }

        try {
            // El leadgenId viene del cuerpo del webhook. Concatenarlo a pelo
            // permitía inyectar parámetros de query en la URL de Graph API (y el
            // access_token iba en la query string, donde queda en logs y proxies).
            java.net.URI url = UriComponentsBuilder
                    .fromHttpUrl(GRAPH_API_BASE)
                    .pathSegment(leadgenId)
                    .queryParam("fields", "id,field_data,created_time")
                    .queryParam("access_token", integration.getPageAccessToken())
                    .build()
                    .encode()
                    .toUri();

            String response = restTemplate.getForObject(url, String.class);
            JsonNode leadData = objectMapper.readTree(response);

            Lead lead = new Lead();
            lead.setExternalLeadId(leadgenId);
            lead.setSourceCode("META_LEAD_ADS");
            lead.setUtmSource("facebook");
            lead.setUtmMedium("lead_ads");
            lead.setStatus(LeadStatus.NEW);
            lead.setCreatedAt(LocalDateTime.now());

            JsonNode fieldData = leadData.path("field_data");
            for (JsonNode field : fieldData) {
                String name = field.path("name").asText().toLowerCase();
                String value = field.path("values").get(0).asText();
                switch (name) {
                    case "full_name":
                    case "nombre_completo":
                        lead.setFullName(value);
                        break;
                    case "first_name":
                        lead.setFullName(value + (lead.getFullName() != null ? " " + lead.getFullName() : ""));
                        break;
                    case "last_name":
                        lead.setFullName((lead.getFullName() != null ? lead.getFullName() + " " : "") + value);
                        break;
                    case "email":
                        lead.setEmail(value);
                        break;
                    case "phone_number":
                    case "telefono":
                        lead.setPhone(value);
                        break;
                    case "company_name":
                    case "empresa":
                        lead.setCompany(value);
                        break;
                    default:
                        break;
                }
            }

            if (lead.getFullName() == null || lead.getFullName().trim().isEmpty()) {
                lead.setFullName("Lead Meta #" + leadgenId);
            }

            leadRepo.save(lead);

            integration.setLastSyncAt(LocalDateTime.now());
            repo.save(integration);

            log.info("Meta lead {} created in CRM", leadgenId);
        } catch (Exception e) {
            log.error("Error fetching Meta lead {}", leadgenId, e);
        }
    }

    private MetaIntegration getOrCreate(Integer orgId) {
        return repo.findTopByOrgIdOrderByIdAsc(orgId)
                .orElseGet(() -> {
                    MetaIntegration m = new MetaIntegration();
                    m.setOrgId(orgId);
                    return repo.save(m);
                });
    }

    private MetaStatusResponse toResponse(MetaIntegration m) {
        MetaStatusResponse r = new MetaStatusResponse();
        r.setId(m.getId());
        r.setStatus(m.getStatus().name());
        r.setPageId(m.getPageId());
        r.setPageName(m.getPageName());
        r.setVerifyToken(m.getVerifyToken());
        r.setLastSyncAt(m.getLastSyncAt() != null ? m.getLastSyncAt().format(FMT) : null);
        r.setWebhookUrl("/api/webhooks/meta");
        return r;
    }
}
