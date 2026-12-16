package com.vcm.crm.service;

import com.vcm.crm.entity.ClientService;
import com.vcm.crm.entity.Client;
import com.vcm.crm.entity.ContractedService;
import com.vcm.crm.entity.NpsInvite;
import com.vcm.crm.repository.ClientServiceRepository;
import com.vcm.crm.repository.NpsInviteRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;

import java.io.InputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;

@Service
@RequiredArgsConstructor
@Slf4j
public class NpsAutoInviteService {

    private final ClientServiceRepository clientServiceRepository;
    private final NpsInviteRepository npsInviteRepository;
    private final MailService mailService; // usamos el mismo que en EmailCampaignService
    private static final ZoneId LIMA = ZoneId.of("America/Lima");

    @Value("${app.publicBaseUrl:http://localhost:5173}")
    private String publicBaseUrl;

    private byte[] logoBytes;
    private byte[] bannerBytes;

    /** Imágenes embebidas en el classpath del backend (branding/*), para que
     *  siempre se vean en el correo sin depender de que publicBaseUrl sea alcanzable. */
    private byte[] loadClasspathImage(String path) {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream(path)) {
            return (is != null) ? StreamUtils.copyToByteArray(is) : new byte[0];
        } catch (Exception e) {
            log.warn("[NPS] No se pudo cargar la imagen '{}' para el correo: {}", path, e.getMessage());
            return new byte[0];
        }
    }

    private byte[] getLogoBytes() {
        if (logoBytes == null) logoBytes = loadClasspathImage("branding/logo_vcm.png");
        return logoBytes;
    }

    private byte[] getBannerBytes() {
        if (bannerBytes == null) bannerBytes = loadClasspathImage("branding/encuesta_banner.jpg");
        return bannerBytes;
    }

    /** Ventana hacia atras (dias) para recuperar servicios cuya encuesta no salio
     *  (fallo de correo, job caido). Evita inundar con encuestas de servicios muy antiguos. */
    private static final int LOOKBACK_DAYS = 30;

    @PersistenceContext
    private EntityManager em;

    /**
     * Job diario: envia invitaciones NPS a servicios con end_date <= ayer (hasta
     * {@value #LOOKBACK_DAYS} dias atras) que aun no tienen invitacion enviada para ese ciclo.
     * Corre a las 09:00 AM hora Lima.
     *
     * Nota multi-instancia: no hay bloqueo distribuido; si se despliegan varias instancias
     * habria que usar ShedLock o similar (requiere tabla nueva). Hoy se asume una instancia.
     */
    @Scheduled(cron = "0 0 9 * * *", zone = "America/Lima")
    public void sendDailyNpsInvites() {
        LocalDate today = LocalDate.now(LIMA);
        LocalDate yesterday = today.minusDays(1);
        LocalDate oldest = yesterday.minusDays(LOOKBACK_DAYS);
        log.info("[NPS] Iniciando envío automático de encuestas para servicios finalizados entre {} y {}", oldest, yesterday);

        List<ClientService> candidates = clientServiceRepository.findByEndDateBefore(today).stream()
                .filter(cs -> cs.getEndDate() != null && !cs.getEndDate().isBefore(oldest))
                .collect(Collectors.toList());

        int sent = 0;

        for (ClientService cs : candidates) {
            Integer clientServiceId = cs.getId();
            try {
                // Dedupe por CICLO (mismo client_service_id + mismo end_date). Un servicio
                // renovado reutiliza la fila con un end_date nuevo y recibe otra encuesta.
                Optional<NpsInvite> previous = npsInviteRepository
                        .findFirstByClientService_IdAndServiceEndDateOrderByIdDesc(clientServiceId, cs.getEndDate());
                if (previous.isPresent() && previous.get().getStatus() != NpsInvite.Status.PENDING) {
                    continue; // ya enviada / respondida / vencida
                }

                Client client = cs.getClient();
                if (client == null || client.getEmail() == null || client.getEmail().trim().isEmpty()) {
                    log.warn("[NPS] client_service_id={} no tiene email de cliente, se omite.", clientServiceId);
                    continue;
                }
                if (isCancelled(client, cs)) {
                    log.info("[NPS] client_service_id={} corresponde a un servicio CANCELADO, se omite.", clientServiceId);
                    continue;
                }

                // PENDING previa = intento anterior cuyo correo fallo: se reintenta con el mismo token.
                if (enviarInvitacion(cs, client, previous.orElse(null))) {
                    sent++;
                }
            } catch (Exception ex) {
                log.error("[NPS] Error procesando encuesta para client_service_id={}: {}",
                        clientServiceId, ex.getMessage(), ex);
            }
        }

        log.info("[NPS] Proceso diario completado. Invitaciones enviadas: {} (candidatos={})", sent, candidates.size());
    }

    // ----- Helpers -----

    /**
     * client_service no guarda el estado; se considera cancelado si el cliente tiene un
     * contracted_service CANCELADO que incluye ese servicio y ninguno COMPLETADO.
     */
    private boolean isCancelled(Client client, ClientService cs) {
        if (client.getId() == null || cs.getService() == null || cs.getService().getId() == null) return false;
        Long clientId = client.getId().longValue();
        Long serviceId = cs.getService().getId().longValue();
        String base = "select count(c) from ContractedService c where c.clientId = :cid and c.status = :st "
                + "and exists (select i.id from ContractedServiceItem i where i.contractedServiceId = c.id and i.serviceId = :sid)";
        Long cancelled = em.createQuery(base, Long.class)
                .setParameter("cid", clientId).setParameter("sid", serviceId)
                .setParameter("st", ContractedService.ServiceStatus.CANCELADO).getSingleResult();
        if (cancelled == null || cancelled == 0) return false;
        Long completed = em.createQuery(base, Long.class)
                .setParameter("cid", clientId).setParameter("sid", serviceId)
                .setParameter("st", ContractedService.ServiceStatus.COMPLETADO).getSingleResult();
        return completed == null || completed == 0;
    }

    /**
     * Guarda la invitacion como PENDING, envia el correo y SOLO si sale bien la pasa a SENT.
     * Si el envio falla queda PENDING (reintentable en la siguiente corrida) y no se cuenta.
     */
    private boolean enviarInvitacion(ClientService cs, Client client, NpsInvite existing) {
        LocalDateTime now = LocalDateTime.now(LIMA);

        NpsInvite invite = existing;
        if (invite == null) {
            invite = new NpsInvite();
            invite.setClientService(cs);
            invite.setEmail(client.getEmail().trim());
            invite.setToken(UUID.randomUUID().toString());
            invite.setSentAt(now);
            invite.setExpiresAt(now.plusDays(15));
            invite.setStatus(NpsInvite.Status.PENDING);
            invite.setServiceEndDate(cs.getEndDate());
            invite = npsInviteRepository.save(invite);
        }

        String surveyUrl = publicBaseUrl + "/nps?token=" + invite.getToken();
        String subject = "Ayúdanos calificando el servicio que recibiste";
        String bodyHtml = buildEmailBody(client, cs, surveyUrl);

        Map<String, MailService.InlineImage> images = new HashMap<>();
        images.put("vcm-logo", new MailService.InlineImage(getLogoBytes(), "image/png"));
        images.put("vcm-banner", new MailService.InlineImage(getBannerBytes(), "image/jpeg"));

        try {
            mailService.sendHtmlWithInlineImages(invite.getEmail(), subject, bodyHtml, images);
        } catch (Exception e) {
            log.error("[NPS] Falló el envío a {} para client_service_id={} (queda PENDING, se reintenta): {}",
                    invite.getEmail(), cs.getId(), e.getMessage(), e);
            return false;
        }

        invite.setStatus(NpsInvite.Status.SENT);
        invite.setSentAt(LocalDateTime.now(LIMA));
        invite.setExpiresAt(invite.getSentAt().plusDays(15));
        invite.setUpdatedAt(invite.getSentAt());
        npsInviteRepository.save(invite);

        log.info("[NPS] Invitación enviada a {} para client_service_id={}", invite.getEmail(), cs.getId());
        return true;
    }

    /**
     * HTML del correo de NPS con estilo similar a tus campañas:
     * - Tarjeta centrada
     * - Texto inicial
     * - Botón grande para responder
     * - Banner de imagen sobre calificar servicio
     */
    private String buildEmailBody(Client client, ClientService cs, String surveyUrl) {
        String clientName = client.getLegalName() != null && !client.getLegalName().trim().isEmpty()
                ? client.getLegalName()
                : (client.getEmail() != null ? client.getEmail() : "cliente");

        String serviceName = (cs.getService() != null && cs.getService().getName() != null)
                ? cs.getService().getName()
                : "nuestro servicio";

        return ""
                + "<!DOCTYPE html>"
                + "<html lang='es'>"
                + "<head>"
                + "  <meta charset='UTF-8' />"
                + "  <title>Encuesta de satisfacción</title>"
                + "  <meta name='viewport' content='width=device-width, initial-scale=1.0' />"
                + "</head>"
                + "<body style=\"margin:0;padding:0;background-color:#f5f5f7;font-family:Arial,Helvetica,sans-serif;\">"
                + "  <table role='presentation' cellpadding='0' cellspacing='0' width='100%' "
                + "         style='background-color:#f5f5f7;padding:30px 0;'>"
                + "    <tr>"
                + "      <td align='center'>"

                // Tarjeta blanca
                + "        <table role='presentation' cellpadding='0' cellspacing='0' width='600' "
                + "               style='background-color:#ffffff;border-radius:8px;overflow:hidden;"
                + "                      border:1px solid #e5e7eb;'>"

                // Encabezado
                + "          <tr>"
                + "            <td style='padding:24px 32px 8px 32px;text-align:center;'>"
                + "              <img src='cid:vcm-logo' alt='VCM' style='height:150px;display:block;margin:0 auto 12px auto;' />"
                + "              <h2 style='margin:16px 0 8px 0;font-size:22px;color:#111827;'>"
                + "                Hola " + escapeHtml(clientName) + ", ¿cómo calificas el servicio que recibiste?"
                + "              </h2>"
                + "              <p style='margin:0;font-size:14px;color:#4b5563;line-height:1.6;'>"
                + "                Gracias por confiar en <strong>" + escapeHtml(serviceName) + "</strong>."
                + "                Tu opinión es muy importante para seguir mejorando la calidad de nuestro trabajo."
                + "              </p>"
                + "            </td>"
                + "          </tr>"

                // Botón
                + "          <tr>"
                + "            <td style='padding:8px 32px 24px 32px;text-align:center;'>"
                + "              <p style='margin:0 0 16px 0;font-size:14px;color:#4b5563;line-height:1.6;'>"
                + "                Te tomará menos de un minuto responder esta breve encuesta."
                + "              </p>"
                + "              <a href='" + surveyUrl + "' "
                + "                 style='display:inline-block;padding:12px 32px;border-radius:999px;"
                + "                        background:#0ea5e9;color:#ffffff;font-weight:600;font-size:14px;"
                + "                        text-decoration:none;'>"
                + "                Responder encuesta"
                + "              </a>"
                + "            </td>"
                + "          </tr>"

                // Imagen centrada con padding en TODOS los lados
                + "          <tr>"
                + "            <td style='padding:32px 32px 32px 32px; text-align:center;'>"
                + "              <img src='cid:vcm-banner' alt='Encuesta VCM' "
                + "                   style='width:100%; max-width:500px; display:block; margin:0 auto; border:0;' />"
                + "            </td>"
                + "          </tr>"

                // Link de fallback
                + "          <tr>"
                + "            <td style='padding:0 32px 24px 32px;text-align:center;'>"
                + "              <p style='margin:0;font-size:12px;color:#9ca3af;line-height:1.6;'>"
                + "                Si el botón no funciona, copia y pega este enlace en tu navegador:<br/>"
                + "                <a href='" + surveyUrl + "' style='color:#0ea5e9;font-size:12px;'>"
                +                    surveyUrl
                + "                </a>"
                + "              </p>"
                + "            </td>"
                + "          </tr>"

                + "        </table>"

                // Pie de página
                + "        <p style='margin-top:16px;font-size:11px;color:#9ca3af;text-align:center;'>"
                + "          © " + LocalDate.now(ZoneId.of("America/Lima")).getYear()
                + "          VCM Consultores. Todos los derechos reservados."
                + "        </p>"

                + "      </td>"
                + "    </tr>"
                + "  </table>"
                + "</body>"
                + "</html>";
    }


    /** Pequeño helper para evitar problemas con caracteres especiales en HTML */
    private String escapeHtml(String text) {
        if (text == null) return "";
        return text
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
