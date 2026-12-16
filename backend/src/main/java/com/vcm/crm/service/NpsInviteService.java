package com.vcm.crm.service;

import com.vcm.crm.dto.NpsInviteDtos.*;
import com.vcm.crm.entity.ClientService;
import com.vcm.crm.entity.NpsInvite;
import com.vcm.crm.repository.ClientServiceRepository;
import com.vcm.crm.repository.NpsInviteRepository;
import com.vcm.crm.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class NpsInviteService {

  private final NpsInviteRepository inviteRepo;
  private final ClientServiceRepository clientServiceRepo;
  private final CurrentUser currentUser;

  private static final Pattern EMAIL_REGEX =
      Pattern.compile("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
  private static final ZoneId LIMA = ZoneId.of("America/Lima");

  /** Token unico: UUID, igual que NpsAutoInviteService (antes aqui era hex de 32 chars). */
  private String randomToken() {
    return UUID.randomUUID().toString();
  }

  /**
   * Crear invitación NPS para un ClientService específico.
   * publicBaseUrl recomendado en dev: "http://localhost:5173/nps"
   */
  @Transactional
  public InviteInfo createInvite(CreateInviteRequest req, String publicBaseUrl) {
    if (req == null || req.getClientServiceId() == null) {
      throw new IllegalArgumentException("clientServiceId es obligatorio.");
    }
    if (req.getEmail() == null || !EMAIL_REGEX.matcher(req.getEmail().trim()).matches()
        || req.getEmail().length() > 150) {
      throw new IllegalArgumentException("El email de la invitación no es válido.");
    }
    ClientService cs = clientServiceRepo.findById(req.getClientServiceId())
        .orElseThrow(() -> new NoSuchElementException("ClientService no existe: " + req.getClientServiceId()));
    // El servicio debe pertenecer a la organizacion del usuario (404 si no, sin filtrar existencia).
    if (cs.getClient() == null || cs.getClient().getOrgId() == null
        || !cs.getClient().getOrgId().equals(currentUser.orgId())) {
      throw new NoSuchElementException("ClientService no existe: " + req.getClientServiceId());
    }

    // Si ya hay una invitación SENT (aún no respondida) para este client_service,
    // se reutiliza en vez de crear una duplicada con otro link activo en paralelo.
    Optional<NpsInvite> existing =
        inviteRepo.findFirstByClientService_IdAndStatusOrderByIdDesc(cs.getId(), NpsInvite.Status.SENT);
    if (existing.isPresent()) {
      NpsInvite prev = existing.get();
      boolean expired = prev.getExpiresAt() != null && LocalDateTime.now(LIMA).isAfter(prev.getExpiresAt());
      if (!expired) {
        return toInviteInfo(prev, publicBaseUrl);
      }
    }

    // Generar token único
    String token;
    int tries = 0;
    do {
      token = randomToken();
      tries++;
      if (tries > 5) throw new IllegalStateException("No se pudo generar token único para NPS.");
    } while (inviteRepo.existsByToken(token));

    LocalDateTime now = LocalDateTime.now(LIMA);
    NpsInvite invite = NpsInvite.builder()
        .clientService(cs)
        .email(req.getEmail().trim())
        .token(token)
        .sentAt(now)
        .expiresAt(now.plusDays(30))  // 30 días de validez
        .status(NpsInvite.Status.SENT)
        .serviceEndDate(cs.getEndDate())
        .build();

    invite = inviteRepo.save(invite);

    return toInviteInfo(invite, publicBaseUrl);
  }

  private InviteInfo toInviteInfo(NpsInvite invite, String publicBaseUrl) {
    ClientService cs = invite.getClientService();

    // 👉 URL pública con query param ?token=
    // Si publicBaseUrl = "http://localhost:5173/nps" → queda "http://localhost:5173/nps?token=XXXX"
    String publicUrl = publicBaseUrl + "?token=" + invite.getToken();

    String serviceName = (cs != null && cs.getService() != null && cs.getService().getName() != null)
        ? cs.getService().getName()
        : "nuestro servicio";

    String clientName = (cs != null && cs.getClient() != null) ? cs.getClient().getLegalName() : null;

    return InviteInfo.builder()
        .id(invite.getId())
        .email(invite.getEmail())
        .token(invite.getToken())
        .publicUrl(publicUrl)
        .sentAt(invite.getSentAt())
        .expiresAt(invite.getExpiresAt())
        .status(invite.getStatus().name())
        .serviceName(serviceName)
        .clientName(clientName)
        .build();
  }

  /**
   * Usado por el controller público para mostrar info al abrir el link.
   */
  @Transactional(readOnly = true)
  public InviteInfo getInvite(String token) {
    NpsInvite invite = inviteRepo.findByToken(token)
        .orElseThrow(() -> new NoSuchElementException("Invitación NPS no encontrada: " + token));

    // Validar expiración
    if (invite.getExpiresAt() != null &&
        LocalDateTime.now(LIMA).isAfter(invite.getExpiresAt())) {
      throw new IllegalStateException("La invitación ha expirado");
    }

    ClientService cs = invite.getClientService();

    String serviceName = (cs != null && cs.getService() != null && cs.getService().getName() != null)
        ? cs.getService().getName()
        : "nuestro servicio";

    String clientName = (cs != null && cs.getClient() != null)
        ? cs.getClient().getLegalName()
        : null;

    return InviteInfo.builder()
        .id(invite.getId())
        .email(invite.getEmail())
        .token(invite.getToken())
        .sentAt(invite.getSentAt())
        .expiresAt(invite.getExpiresAt())
        .respondedAt(invite.getRespondedAt())
        .status(invite.getStatus().name())
        .serviceName(serviceName)
        .clientName(clientName)
        .build();
  }

  /**
   * Guardar la respuesta pública (desde el link del cliente).
   */
  @Transactional
  public void answer(PublicAnswerRequest req) {
    if (req.getScore() == null || req.getScore() < 0 || req.getScore() > 10) {
      throw new IllegalArgumentException("score debe estar entre 0 y 10.");
    }
    if (req.getComment() != null && req.getComment().length() > 2000) {
      throw new IllegalArgumentException("El comentario no puede superar 2000 caracteres.");
    }
    NpsInvite inv = inviteRepo.findByTokenForUpdate(req.getToken())
        .orElseThrow(() -> new NoSuchElementException("Invitación NPS no encontrada: " + req.getToken()));

    // Validar expiración
    if (inv.getExpiresAt() != null &&
        LocalDateTime.now(LIMA).isAfter(inv.getExpiresAt())) {
      throw new IllegalStateException("La invitación ha expirado");
    }

    // Validar que no haya sido respondida antes
    if (inv.getStatus() == NpsInvite.Status.RESPONDED) {
      throw new IllegalStateException("La invitación ya fue respondida");
    }

    inv.setRespondedAt(LocalDateTime.now(LIMA));
    inv.setStatus(NpsInvite.Status.RESPONDED);

    // Si tu entidad NpsInvite tiene score/comment:
    // inv.setScore(req.getScore());
    // inv.setComment(req.getComment());

    inviteRepo.save(inv);

    // Si más adelante quieres otra tabla de respuestas detalladas:
    // npsResponseRepo.save(new NpsResponse(inv, req.getScore(), req.getComment()));
  }

  @Transactional
  public void markResponded(String token) {
    NpsInvite inv = inviteRepo.findByToken(token)
        .orElseThrow(() -> new NoSuchElementException("Invitación NPS no encontrada para token: " + token));

    inv.setRespondedAt(LocalDateTime.now(LIMA));
    inv.setStatus(NpsInvite.Status.RESPONDED);
    inviteRepo.save(inv);
  }

  @Transactional(readOnly = true)
  public NpsInvite getByToken(String token) {
    return inviteRepo.findByToken(token)
        .orElseThrow(() -> new NoSuchElementException("Invitación NPS no encontrada: " + token));
  }
}
