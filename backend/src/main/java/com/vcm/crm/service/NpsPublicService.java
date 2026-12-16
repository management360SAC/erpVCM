// src/main/java/com/vcm/crm/service/NpsPublicService.java
package com.vcm.crm.service;

import com.vcm.crm.entity.ClientService;
import com.vcm.crm.entity.NpsInvite;
import com.vcm.crm.entity.NpsResponse;
import com.vcm.crm.repository.NpsInviteRepository;
import com.vcm.crm.repository.NpsResponseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.time.ZoneId;

@Service
@RequiredArgsConstructor
public class NpsPublicService {

    private final NpsInviteRepository inviteRepository;
    private final NpsResponseRepository responseRepository;

    private static final ZoneId LIMA = ZoneId.of("America/Lima");

    public NpsInvite getInvite(String token) {
        if (token == null || token.trim().isEmpty()) {
            throw new IllegalArgumentException("Invitación inválida o no encontrada");
        }
        return inviteRepository.findByToken(token)
                .orElseThrow(() -> new IllegalArgumentException("Invitación inválida o no encontrada"));
    }

    @Transactional
    public void registerAnswer(String token, Integer q1, Integer q2, Integer q3, Integer q4, Integer score, String comment) {
        validateRange("score", score, 0, 10);
        validateOptionalRange("q1", q1, 1, 5);
        validateOptionalRange("q2", q2, 1, 5);
        validateOptionalRange("q3", q3, 1, 5);
        validateOptionalRange("q4", q4, 1, 5);
        if (comment != null && comment.length() > 2000) {
            throw new IllegalArgumentException("El comentario no puede superar 2000 caracteres.");
        }
        if (token == null || token.trim().isEmpty()) {
            throw new IllegalArgumentException("Invitación inválida o no encontrada");
        }

        // Bloqueo pesimista sobre la invitacion: dos respuestas simultaneas con el mismo
        // token se serializan y la segunda ve RESPONDED (antes ambas pasaban el chequeo).
        NpsInvite invite = inviteRepository.findByTokenForUpdate(token)
                .orElseThrow(() -> new IllegalArgumentException("Invitación inválida o no encontrada"));
        LocalDateTime now = LocalDateTime.now(LIMA);

        if (invite.getExpiresAt() != null && invite.getExpiresAt().isBefore(now)) {
            throw new IllegalStateException("La invitación está vencida.");
        }
        if (invite.getStatus() == NpsInvite.Status.EXPIRED) {
            throw new IllegalStateException("La invitación está vencida.");
        }
        if (invite.getStatus() == NpsInvite.Status.PENDING) {
            // El correo nunca llego a salir: el token no deberia estar en manos del cliente.
            throw new IllegalStateException("La invitación no está disponible.");
        }
        if (invite.getStatus() == NpsInvite.Status.RESPONDED) {
            throw new IllegalStateException("Esta invitación ya fue respondida.");
        }

        ClientService cs = invite.getClientService();
        if (cs == null || cs.getId() == null) {
            throw new IllegalStateException("La invitación no está asociada a un servicio válido.");
        }

        NpsResponse response = NpsResponse.builder()
                .clientService(cs)
                .q1(q1)
                .q2(q2)
                .q3(q3)
                .q4(q4)
                .score(score)
                .comment(comment)
                .build();

        responseRepository.save(response);

        invite.setStatus(NpsInvite.Status.RESPONDED);
        invite.setRespondedAt(now);
        invite.setUpdatedAt(now);
        inviteRepository.save(invite);
    }

    private static void validateRange(String name, Integer v, int min, int max) {
        if (v == null || v < min || v > max) {
            throw new IllegalArgumentException(name + " debe estar entre " + min + " y " + max + ".");
        }
    }

    private static void validateOptionalRange(String name, Integer v, int min, int max) {
        if (v != null) validateRange(name, v, min, max);
    }
}
