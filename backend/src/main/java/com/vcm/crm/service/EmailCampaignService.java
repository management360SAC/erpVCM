package com.vcm.crm.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vcm.crm.dto.EmailCampaignResponse;
import com.vcm.crm.entity.Client;
import com.vcm.crm.entity.EmailCampaign;
import com.vcm.crm.entity.EmailCampaignRecipient;
import com.vcm.crm.entity.EmailCampaignStatus;
import com.vcm.crm.repository.ClientRepository;
import com.vcm.crm.repository.EmailCampaignRecipientRepository;
import com.vcm.crm.repository.EmailCampaignRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class EmailCampaignService {

    private static final Pattern EMAIL_REGEX =
            Pattern.compile("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");

    private final EmailCampaignRepository campaignRepo;
    private final EmailCampaignRecipientRepository recipientRepo;
    private final ClientRepository clientRepo;
    private final EmailCampaignSender sender;

    private static final Logger log = LoggerFactory.getLogger(EmailCampaignService.class);
    private static final int MAX_BODY_CHARS = 500_000;
    private static final Pattern SCRIPT_TAG = Pattern.compile("(?is)<script\\b.*?(</script\\s*>|$)");
    private static final Pattern ON_HANDLER = Pattern.compile("(?i)(<[^>]*?)\\s+on[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)");
    private static final Pattern JS_URL = Pattern.compile("(?i)(href|src)\\s*=\\s*([\"']?)\\s*javascript:");

    public EmailCampaignService(
            EmailCampaignRepository campaignRepo,
            EmailCampaignRecipientRepository recipientRepo,
            ClientRepository clientRepo,
            EmailCampaignSender sender
    ) {
        this.campaignRepo  = campaignRepo;
        this.recipientRepo = recipientRepo;
        this.clientRepo    = clientRepo;
        this.sender        = sender;
    }

    /** Limita tamano y quita <script>, handlers on* y javascript: (regex conservadora). */
    static String sanitizeHtml(String html) {
        if (html == null) return "";
        if (html.length() > MAX_BODY_CHARS) {
            throw new IllegalArgumentException("El cuerpo del correo es demasiado grande.");
        }
        String out = SCRIPT_TAG.matcher(html).replaceAll("");
        String prev;
        do {
            prev = out;
            out = ON_HANDLER.matcher(out).replaceAll("$1");
        } while (!out.equals(prev));
        out = JS_URL.matcher(out).replaceAll("$1=$2#blocked:");
        return out;
    }

    private static void requireClean(String field, String value, int max) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException("El campo '" + field + "' es obligatorio.");
        }
        if (value.length() > max) {
            throw new IllegalArgumentException("El campo '" + field + "' supera " + max + " caracteres.");
        }
        if (value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("El campo '" + field + "' no puede contener saltos de línea.");
        }
    }

    // =========================================================
    //  CREAR CAMPAÑA DESDE FORMULARIO
    //  Acepta:
    //   - clientIdsJson  : "[1,2,3]" — clientes registrados
    //   - manualEmailsJson: '["a@b.com","c@d.com"]' — correos manuales (puede ser null)
    // =========================================================
    @Transactional
    public EmailCampaign createCampaignFromForm(
            Integer orgId,
            String name,
            String subject,
            String bodyHtml,
            String scheduledAt,
            String clientIdsJson,
            String manualEmailsJson,
            MultipartFile headerImage
    ) throws Exception {

        requireClean("name", name, 200);
        requireClean("subject", subject, 200);

        ObjectMapper mapper = new ObjectMapper();

        // ---- 1. Clientes registrados ----
        List<Client> clients = new ArrayList<>();
        if (clientIdsJson != null && !clientIdsJson.trim().isEmpty()) {
            Integer[] idsArray = mapper.readValue(clientIdsJson, Integer[].class);
            // Solo clientes de la organizacion del usuario (antes se aceptaba cualquier id).
            clients = clientRepo.findAllById(Arrays.asList(idsArray)).stream()
                    .filter(c -> c.getOrgId() != null && c.getOrgId().equals(orgId))
                    .filter(c -> c.getEmail() != null && !c.getEmail().trim().isEmpty())
                    .collect(Collectors.toList());
        }

        // ---- 2. Emails manuales (validar y deduplicar) ----
        Set<String> clientEmails = clients.stream()
                .map(c -> c.getEmail().trim().toLowerCase())
                .collect(Collectors.toCollection(LinkedHashSet::new));

        List<String> manualOnlyEmails = new ArrayList<>(); // solo los que no están en clientes
        List<String> invalidEmails    = new ArrayList<>();

        if (manualEmailsJson != null && !manualEmailsJson.trim().isEmpty()) {
            String[] rawEmails = mapper.readValue(manualEmailsJson, String[].class);
            for (String raw : rawEmails) {
                String email = raw.trim().toLowerCase();
                if (email.isEmpty()) continue;
                if (!EMAIL_REGEX.matcher(email).matches()) {
                    invalidEmails.add(raw);
                    continue;
                }
                if (!clientEmails.contains(email)) {
                    manualOnlyEmails.add(email);
                    clientEmails.add(email); // evitar duplicados entre manuales
                }
                // si ya está en clientes, se ignora (no duplicar)
            }
        }

        if (!invalidEmails.isEmpty()) {
            throw new IllegalArgumentException(
                    "Los siguientes correos tienen formato inválido: " + String.join(", ", invalidEmails));
        }

        if (clients.isEmpty() && manualOnlyEmails.isEmpty()) {
            throw new IllegalArgumentException(
                    "No hay destinatarios válidos para esta campaña. Selecciona clientes o ingresa correos manualmente.");
        }

        // ---- 3. Imagen ----
        String finalHtml = appendImageAtBottom(sanitizeHtml(bodyHtml), headerImage);

        // ---- 4. Crear campaña ----
        int totalRecipients = clients.size() + manualOnlyEmails.size();

        EmailCampaign campaign = new EmailCampaign();
        campaign.setOrgId(orgId);
        campaign.setName(name);
        campaign.setSubject(subject);
        campaign.setBodyHtml(finalHtml);
        campaign.setStatus(EmailCampaignStatus.BORRADOR);
        campaign.setTotalRecipients(totalRecipients);
        campaign.setCreatedAt(LocalDateTime.now());

        if (headerImage != null && !headerImage.isEmpty()) {
            campaign.setHeaderImageBytes(headerImage.getBytes());
            campaign.setHeaderImageContentType(headerImage.getContentType());
        }

        LocalDateTime scheduledAtParsed = parseScheduledAt(scheduledAt);
        boolean isFutureSchedule = scheduledAtParsed != null && scheduledAtParsed.isAfter(LocalDateTime.now());
        if (isFutureSchedule) {
            campaign.setScheduledAt(scheduledAtParsed);
            campaign.setStatus(EmailCampaignStatus.PROGRAMADA);
        }

        campaign = campaignRepo.save(campaign);

        // ---- 5. Recipients de clientes ----
        for (Client c : clients) {
            EmailCampaignRecipient r = new EmailCampaignRecipient();
            r.setCampaign(campaign);
            r.setClientId(c.getId());
            r.setEmail(c.getEmail().trim());
            r.setStatus("PENDING");
            recipientRepo.save(r);
            campaign.getRecipients().add(r);
        }

        // ---- 6. Recipients manuales (clientId = null) ----
        for (String email : manualOnlyEmails) {
            EmailCampaignRecipient r = new EmailCampaignRecipient();
            r.setCampaign(campaign);
            r.setClientId(null);  // email manual, no vinculado a cliente
            r.setEmail(email);
            r.setStatus("PENDING");
            recipientRepo.save(r);
            campaign.getRecipients().add(r);
        }

        // ---- 7. Enviar ahora, salvo que se haya programado para el futuro
        //         (en ese caso la envía runScheduledCampaigns() cuando llegue la hora) ----
        //         El envio se dispara DESPUES del commit y en otro hilo (bean aparte con @Async),
        //         para que el request no quede bloqueado y el hilo vea la campania ya persistida.
        if (!isFutureSchedule) {
            final Long campaignId = campaign.getId();
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        sender.sendAsync(campaignId);
                    }
                });
            } else {
                sender.sendAsync(campaignId);
            }
        }

        return campaign;
    }

    private LocalDateTime parseScheduledAt(String scheduledAt) {
        if (scheduledAt == null || scheduledAt.trim().isEmpty()) return null;
        try {
            return LocalDateTime.parse(scheduledAt.trim(), DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        } catch (Exception e) {
            // Antes devolvia null y la campania se enviaba de inmediato con una fecha mal escrita.
            throw new IllegalArgumentException("Fecha de programación inválida: " + scheduledAt);
        }
    }

    // =========================================================
    //  JOB: envía las campañas PROGRAMADAs cuya hora ya llegó
    // =========================================================
    // Sin @Transactional: cada campania se reclama de forma atomica (ENVIANDO) en el sender,
    // asi dos instancias o dos ticks no la envian dos veces.
    @Scheduled(cron = "0 */5 * * * *")
    public void runScheduledCampaigns() {
        List<EmailCampaign> due = campaignRepo.findByStatusAndScheduledAtLessThanEqual(
                EmailCampaignStatus.PROGRAMADA, LocalDateTime.now());
        for (EmailCampaign campaign : due) {
            sender.send(campaign.getId());
        }
    }

    private String appendImageAtBottom(String bodyHtml, MultipartFile headerImage) {
        if (bodyHtml == null) bodyHtml = "";
        if (headerImage == null || headerImage.isEmpty()) return bodyHtml;
        String placeholder = "<div style='margin-top:20px;text-align:center;'>{{HEADER_IMG}}</div>";
        return bodyHtml + placeholder;
    }

    // =========================================================
    //  DTO
    // =========================================================
    public EmailCampaignResponse toDto(EmailCampaign c) {
        EmailCampaignResponse r = new EmailCampaignResponse();
        r.id          = c.getId();
        r.orgId       = c.getOrgId();
        r.name        = c.getName();
        r.status      = c.getStatus();
        r.sent        = c.getSentCount();
        r.opens       = c.getOpensCount();
        r.clicks      = c.getClicksCount();
        r.scheduledAt = c.getScheduledAt();
        return r;
    }
}
