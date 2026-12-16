// src/main/java/com/vcm/crm/service/MailService.java
package com.vcm.crm.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

import javax.mail.internet.MimeMessage;
import javax.mail.util.ByteArrayDataSource;

@Service
public class MailService {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);

    private final ObjectProvider<JavaMailSender> senderProvider;

    @Value("${spring.mail.username:}")
    private String fromAddress;

    public MailService(ObjectProvider<JavaMailSender> senderProvider) {
        this.senderProvider = senderProvider;
    }


    /**
     * Devuelve el sender o falla: antes, si no habia JavaMailSender o remitente,
     * el envio se omitia en silencio (println) y el llamador creia que habia salido.
     */
    private JavaMailSender requireSender() {
        JavaMailSender sender = senderProvider.getIfAvailable();
        if (sender == null) {
            log.error("[MailService] No hay JavaMailSender configurado; no se puede enviar correo.");
            throw new IllegalStateException("El servicio de correo no está configurado.");
        }
        if (fromAddress == null || fromAddress.trim().isEmpty()) {
            log.error("[MailService] spring.mail.username vacio; no se puede enviar correo.");
            throw new IllegalStateException("El servicio de correo no tiene remitente configurado.");
        }
        return sender;
    }

    /** Rechaza saltos de linea en destinatario/asunto (header injection). */
    private static void validateHeaders(String to, String subject) {
        if (to == null || to.trim().isEmpty()) {
            throw new IllegalArgumentException("El destinatario del correo es obligatorio.");
        }
        if (hasLineBreak(to) || hasLineBreak(subject)) {
            throw new IllegalArgumentException("Destinatario o asunto contienen saltos de línea no permitidos.");
        }
    }

    private static boolean hasLineBreak(String v) {
        return v != null && (v.indexOf('\r') >= 0 || v.indexOf('\n') >= 0);
    }

    /* =====================================================
             ENVÍO DE CORREO HTML + IMAGEN EMBEBIDA
       ===================================================== */
    public void sendHtmlWithInlineImage(
            String to,
            String subject,
            String htmlBody,
            byte[] imageBytes,
            String imageContentType
    ) {
        JavaMailSender sender = requireSender();
        validateHeaders(to, subject);

        try {
            MimeMessage msg = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(msg, true, "UTF-8");

            helper.setFrom(fromAddress);
            helper.setTo(to);
            helper.setSubject(subject);

            String cid = "header-img";

            String htmlFinal = htmlBody;
            if (imageBytes != null && imageBytes.length > 0) {
                String imgHtml =
                        "<img src='cid:" + cid + "' " +
                        "style='" +
                        "display:block;" +
                        "margin:28px auto;" +
                        "max-width:92%;" +
                        "border-radius:12px;" +
                        "box-shadow:0 4px 16px rgba(0,0,0,0.15);" +
                        "'/>";
                htmlFinal = htmlFinal.replace("{{HEADER_IMG}}", imgHtml);
            } else {
                htmlFinal = htmlFinal.replace("{{HEADER_IMG}}", "");
            }

            helper.setText(htmlFinal, true);

            if (imageBytes != null && imageBytes.length > 0) {
                if (imageContentType == null) imageContentType = "image/png";
                ByteArrayDataSource ds = new ByteArrayDataSource(imageBytes, imageContentType);
                helper.addInline(cid, ds);
            }

            sender.send(msg);

        } catch (Exception e) {
            throw new RuntimeException("Error enviando email a " + to, e);
        }
    }

    /* =====================================================
             ENVÍO HTML SIMPLE (SIN IMAGEN)
       ===================================================== */
    public void sendHtml(String to, String subject, String htmlBody) {
        JavaMailSender sender = requireSender();
        validateHeaders(to, subject);
        try {
            MimeMessage msg = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(msg, false, "UTF-8");
            helper.setFrom(fromAddress);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(htmlBody, true);
            sender.send(msg);
        } catch (Exception ex) {
            throw new RuntimeException("Error enviando email a " + to, ex);
        }
    }

    /* =====================================================
             ENVÍO HTML CON IMÁGENES EMBEBIDAS (CID)
             El htmlBody debe referenciar cada imagen como
             <img src="cid:CLAVE" .../> (CLAVE = key del map)
             para que se vea siempre, sin depender de que una
             URL pública sea alcanzable desde el cliente de correo.
       ===================================================== */
    public void sendHtmlWithInlineImages(
            String to,
            String subject,
            String htmlBody,
            java.util.Map<String, InlineImage> images
    ) {
        JavaMailSender sender = requireSender();
        validateHeaders(to, subject);
        try {
            MimeMessage msg = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(msg, true, "UTF-8");

            helper.setFrom(fromAddress);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(htmlBody, true);

            if (images != null) {
                for (java.util.Map.Entry<String, InlineImage> e : images.entrySet()) {
                    InlineImage img = e.getValue();
                    if (img != null && img.bytes != null && img.bytes.length > 0) {
                        ByteArrayDataSource ds = new ByteArrayDataSource(
                                img.bytes, img.contentType != null ? img.contentType : "image/png");
                        helper.addInline(e.getKey(), ds);
                    }
                }
            }

            sender.send(msg);
        } catch (Exception ex) {
            throw new RuntimeException("Error enviando email con imágenes a " + to, ex);
        }
    }

    public static class InlineImage {
        public final byte[] bytes;
        public final String contentType;
        public InlineImage(byte[] bytes, String contentType) {
            this.bytes = bytes;
            this.contentType = contentType;
        }
    }

    /* =====================================================
             ENVÍO DE COTIZACIÓN CON PDF ADJUNTO
       ===================================================== */
    public void sendQuote(
            String to,
            String subject,
            String htmlBody,
            byte[] pdfBytes,
            String originalFilename
    ) {
        JavaMailSender sender = requireSender();
        validateHeaders(to, subject);

        try {
            MimeMessage msg = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(msg, true, "UTF-8");

            helper.setFrom(fromAddress);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(htmlBody, true);

            if (pdfBytes != null && pdfBytes.length > 0) {
                String filename = (originalFilename != null && !originalFilename.isEmpty())
                        ? originalFilename
                        : "cotizacion.pdf";
                ByteArrayDataSource ds = new ByteArrayDataSource(pdfBytes, "application/pdf");
                helper.addAttachment(filename, ds);
            }

            sender.send(msg);

        } catch (Exception ex) {
            throw new RuntimeException("Error enviando cotización por correo a " + to, ex);
        }
    }
}
