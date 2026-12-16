package com.vcm.crm.service;

import com.vcm.crm.entity.EmailCampaign;
import com.vcm.crm.entity.EmailCampaignRecipient;
import com.vcm.crm.entity.EmailCampaignStatus;
import com.vcm.crm.repository.EmailCampaignRecipientRepository;
import com.vcm.crm.repository.EmailCampaignRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Envio de campanias en un bean aparte para que @Async realmente pase por el proxy
 * (antes se invocaba con this.sendNowAsync(...) y corria sincrono dentro del request).
 *
 * No mantiene una transaccion abierta durante todo el envio: reclama la campania
 * (ENVIANDO) de forma atomica, envia, y persiste el estado de cada destinatario.
 */
@Component
public class EmailCampaignSender {

    private static final Logger log = LoggerFactory.getLogger(EmailCampaignSender.class);

    private final EmailCampaignRepository campaignRepo;
    private final EmailCampaignRecipientRepository recipientRepo;
    private final MailService mailService;
    private final TransactionTemplate tx;

    public EmailCampaignSender(EmailCampaignRepository campaignRepo,
                               EmailCampaignRecipientRepository recipientRepo,
                               MailService mailService,
                               PlatformTransactionManager txManager) {
        this.campaignRepo = campaignRepo;
        this.recipientRepo = recipientRepo;
        this.mailService = mailService;
        this.tx = new TransactionTemplate(txManager);
    }

    /** Envio en segundo plano (no bloquea el request). Invocar DESPUES del commit. */
    @Async
    public void sendAsync(Long campaignId) {
        send(campaignId);
    }

    /** Envio sincrono (lo usa el job programado, que ya corre en su propio hilo). */
    public void send(Long campaignId) {
        try {
            doSend(campaignId);
        } catch (Exception e) {
            log.error("[EmailCampaign] Fallo inesperado enviando campania {}", campaignId, e);
        }
    }

    private static class Job {
        String subject;
        String bodyHtml;
        byte[] image;
        String imageType;
        List<Object[]> recipients = new ArrayList<>(); // {id, email}
    }

    private void doSend(Long campaignId) {
        int claimed = campaignRepo.claimForSending(campaignId, EmailCampaignStatus.ENVIANDO,
                Arrays.asList(EmailCampaignStatus.BORRADOR, EmailCampaignStatus.PROGRAMADA));
        if (claimed == 0) {
            log.info("[EmailCampaign] Campania {} ya fue tomada o no esta lista; se omite.", campaignId);
            return;
        }

        Job job = tx.execute(status -> {
            EmailCampaign c = campaignRepo.findById(campaignId).orElse(null);
            if (c == null) return null;
            Job j = new Job();
            j.subject = c.getSubject();
            j.bodyHtml = c.getBodyHtml();
            j.image = c.getHeaderImageBytes();
            j.imageType = c.getHeaderImageContentType();
            for (EmailCampaignRecipient r : recipientRepo.findByCampaignIdAndStatus(campaignId, "PENDING")) {
                j.recipients.add(new Object[]{r.getId(), r.getEmail()});
            }
            return j;
        });
        if (job == null) return;

        int sent = 0;
        int failed = 0;
        for (Object[] rec : job.recipients) {
            Long rid = (Long) rec[0];
            String email = (String) rec[1];
            String result;
            try {
                if (job.image != null && job.image.length > 0) {
                    mailService.sendHtmlWithInlineImage(email, job.subject, job.bodyHtml, job.image, job.imageType);
                } else {
                    mailService.sendHtml(email, job.subject, job.bodyHtml);
                }
                result = "SENT";
                sent++;
            } catch (Exception e) {
                result = "ERROR";
                failed++;
                log.error("[EmailCampaign] Error enviando campania {} a destinatario {} ({})",
                        campaignId, rid, e.getMessage(), e);
            }
            final String finalResult = result;
            try {
                tx.execute(st -> {
                    recipientRepo.findById(rid).ifPresent(r -> {
                        r.setStatus(finalResult);
                        if ("SENT".equals(finalResult)) r.setSentAt(LocalDateTime.now());
                        recipientRepo.save(r);
                    });
                    return null;
                });
            } catch (Exception e) {
                log.error("[EmailCampaign] No se pudo persistir estado del destinatario {}", rid, e);
            }
        }

        final int totalSent = sent;
        final int totalFailed = failed;
        tx.execute(st -> {
            EmailCampaign c = campaignRepo.findById(campaignId).orElse(null);
            if (c == null) return null;
            int previous = c.getSentCount() == null ? 0 : c.getSentCount();
            int sentCount = previous + totalSent;
            c.setSentCount(sentCount);
            c.setSentAt(LocalDateTime.now());
            // ENVIADA solo si salio al menos un correo. Si ninguno salio se usa PAUSADA
            // (el enum no tiene ERROR/PARCIAL y no se cambia el esquema): no se reintenta
            // sola; los destinatarios fallidos quedan con status ERROR para revisarlos.
            c.setStatus(sentCount > 0 ? EmailCampaignStatus.ENVIADA : EmailCampaignStatus.PAUSADA);
            campaignRepo.save(c);
            log.info("[EmailCampaign] Campania {} finalizada: enviados={}, fallidos={}, estado={}",
                    campaignId, totalSent, totalFailed, c.getStatus());
            return null;
        });
    }
}
