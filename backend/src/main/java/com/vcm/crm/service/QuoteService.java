package com.vcm.crm.service;

import com.vcm.crm.domain.quote.Quote;
import com.vcm.crm.domain.quote.QuoteItem;
import com.vcm.crm.service.QuoteNumberService;
import com.vcm.crm.domain.quote.QuoteStatus;
import com.vcm.crm.dto.ContractedServiceItemDTO;
import com.vcm.crm.dto.CreateContractedServiceRequest;
import com.vcm.crm.dto.CreateQuoteRequest;
import com.vcm.crm.dto.QuoteResponse;
import com.vcm.crm.dto.SendQuoteRequest;
import com.vcm.crm.dto.UpdateQuoteStatusRequest;
import com.vcm.crm.entity.Client;
import com.vcm.crm.entity.ClientService;
import com.vcm.crm.entity.ServiceCatalog;
import com.vcm.crm.entity.ContractedService.ServiceStatus;
import com.vcm.crm.entity.CrmNotification;
import com.vcm.crm.entity.Deal;
import com.vcm.crm.entity.quote.QuoteStatusLog;
import com.vcm.crm.repository.ClientRepository;
import com.vcm.crm.repository.ClientServiceRepository;
import com.vcm.crm.service.ContractedServiceService;
import com.vcm.crm.repository.CrmNotificationRepository;
import com.vcm.crm.repository.DealRepository;
import com.vcm.crm.repository.QuoteItemRepository;
import com.vcm.crm.repository.QuoteRepository;
import com.vcm.crm.repository.QuoteStatusLogRepository;
import com.vcm.crm.repository.ServiceCatalogRepository;
import com.vcm.crm.dto.ContractedServiceDTO;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.vcm.crm.security.CurrentUser;
import com.vcm.crm.util.AppClock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.nio.file.Files;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

@Service
public class QuoteService {

  private static final Logger log = LoggerFactory.getLogger(QuoteService.class);

  /** IGV vigente (18 %). El frontend calcula subTotal * 0.18; el servidor es la fuente de verdad. */
  private static final BigDecimal IGV_RATE = new BigDecimal("0.18");
  private static final Set<String> CURRENCIES = new HashSet<>(Arrays.asList("PEN", "USD"));
  private static final Set<String> SECTORS = new HashSet<>(Arrays.asList("PRIVADO", "PUBLICO"));

  private final QuoteRepository quoteRepo;
  private final QuoteItemRepository itemRepo;
  private final QuoteStatusLogRepository statusLogRepo;
  private final QuoteNumberService numberService;
  private final MailService mailService;
  private final ContractedServiceService contractedServiceService;

  private final ClientServiceRepository clientServiceRepo;
  private final ClientRepository clientRepo;
  private final ServiceCatalogRepository serviceCatalogRepo;

  // 👉 nuevos repositorios para embudo / notificaciones
  private final DealRepository dealRepository;
  private final CrmNotificationRepository notifRepository;
  private final InvoiceService invoiceService;
  private final CurrentUser currentUser;

  @Value("${app.quotes.storage:/data/quotes}")
  private String storageRoot;

  public QuoteService(
      QuoteRepository quoteRepo,
      QuoteItemRepository itemRepo,
      QuoteStatusLogRepository statusLogRepo,
      QuoteNumberService numberService,
      MailService mailService,
      ContractedServiceService contractedServiceService,
      ClientServiceRepository clientServiceRepo,
      ClientRepository clientRepo,
      ServiceCatalogRepository serviceCatalogRepo,
      DealRepository dealRepository,
      CrmNotificationRepository notifRepository,
      InvoiceService invoiceService,
      CurrentUser currentUser) {

    this.quoteRepo = quoteRepo;
    this.itemRepo = itemRepo;
    this.statusLogRepo = statusLogRepo;
    this.numberService = numberService;
    this.mailService = mailService;
    this.contractedServiceService = contractedServiceService;
    this.clientServiceRepo = clientServiceRepo;
    this.clientRepo = clientRepo;
    this.serviceCatalogRepo = serviceCatalogRepo;
    this.dealRepository = dealRepository;
    this.notifRepository = notifRepository;
    this.invoiceService = invoiceService;
    this.currentUser = currentUser;
  }

  /* =================== CREAR BORRADOR =================== */
  @Transactional
  public QuoteResponse createDraft(CreateQuoteRequest req) {
    if (req == null) throw new IllegalArgumentException("Solicitud de cotización requerida");

    // La organización y el usuario salen de la sesión, nunca del body (req.orgId / meta.orgId se ignoran).
    Integer orgId = currentUser.orgId();

    // --- Validaciones ---
    // clientId puede venir null (cliente aún no registrado, flujo del embudo); si viene, debe ser de la org.
    // Una cotización sin cliente no se puede aprobar (approveAndContract lo rechaza).
    if (req.clientId != null) {
      clientRepo.findByIdAndOrgId(req.clientId.intValue(), orgId)
          .orElseThrow(() -> new IllegalArgumentException("Cliente no encontrado"));
    }
    if (req.items == null || req.items.isEmpty()) {
      throw new IllegalArgumentException("La cotización debe tener al menos un servicio");
    }

    String currency = (req.currency != null && !req.currency.trim().isEmpty())
        ? req.currency.trim().toUpperCase() : "PEN";
    if (!CURRENCIES.contains(currency)) {
      throw new IllegalArgumentException("Moneda no soportada: " + currency);
    }

    String rawSector = req.sector != null ? req.sector : (req.meta != null ? req.meta.sector : null);
    String sector = (rawSector != null && !rawSector.trim().isEmpty()) ? rawSector.trim().toUpperCase() : "PRIVADO";
    if (!SECTORS.contains(sector)) {
      throw new IllegalArgumentException("Sector inválido (use PRIVADO o PUBLICO)");
    }

    BigDecimal subTotal = BigDecimal.ZERO;
    for (CreateQuoteRequest.Item it : req.items) {
      if (it == null || it.name == null || it.name.trim().isEmpty()) {
        throw new IllegalArgumentException("Cada servicio de la cotización requiere nombre");
      }
      if (it.name.trim().length() > 255) {
        throw new IllegalArgumentException("El nombre del servicio supera 255 caracteres");
      }
      if (it.cost == null || it.cost.signum() < 0) {
        throw new IllegalArgumentException("El costo de '" + it.name.trim() + "' debe ser un número >= 0");
      }
      if (it.serviceId != null) {
        serviceCatalogRepo.findByIdAndOrgId(it.serviceId, orgId)
            .orElseThrow(() -> new IllegalArgumentException("Servicio no encontrado: " + it.serviceId));
      }
      subTotal = subTotal.add(it.cost.setScale(2, RoundingMode.HALF_UP));
    }
    // Totales calculados en servidor: lo que mande el cliente no se confía.
    BigDecimal igv = subTotal.multiply(IGV_RATE).setScale(2, RoundingMode.HALF_UP);
    BigDecimal total = subTotal.add(igv);
    if (req.totals != null && req.totals.total != null
        && req.totals.total.subtract(total).abs().compareTo(new BigDecimal("0.05")) > 0) {
      log.warn("Totales del cliente ({}) difieren de los calculados en servidor ({}); se usan los del servidor",
          req.totals.total, total);
    }

    LocalDate validUntil = null;
    if (req.validUntil != null && !req.validUntil.trim().isEmpty()) {
      try {
        validUntil = LocalDate.parse(req.validUntil.trim());
      } catch (DateTimeParseException e) {
        throw new IllegalArgumentException("validUntil inválido (use yyyy-MM-dd)");
      }
    }

    String emailTo = (req.emailTo != null && !req.emailTo.trim().isEmpty()) ? req.emailTo : req.sendTo;

    String number = numberService.nextNumber();

    Quote q = new Quote();
    q.setOrgId(orgId);
    q.setNumber(number);
    q.setClientId(req.clientId);
    q.setSector(sector);
    q.setCurrency(currency);
    q.setSubTotal(subTotal);
    q.setIgv(igv);
    q.setTotal(total);
    q.setStatus(QuoteStatus.BORRADOR);
    q.setEmailTo(emailTo);
    q.setValidUntil(validUntil);
    q.setNotes(req.notes);
    q.setCreatedBy(currentUser.userIdAsLong());

    q = quoteRepo.save(q);

    for (CreateQuoteRequest.Item it : req.items) {
      QuoteItem qi = new QuoteItem();
      qi.setQuote(q);
      qi.setServiceId(it.serviceId != null ? it.serviceId.longValue() : null);
      qi.setName(it.name.trim());
      qi.setCost(it.cost.setScale(2, RoundingMode.HALF_UP));
      itemRepo.save(qi);
    }
    return toDto(q);
  }

  /* =================== CREAR Y ENVIAR =================== */
  @Transactional
  public QuoteResponse createAndSend(CreateQuoteRequest req, byte[] pdfBytes, String originalFilename) throws Exception {
    return createAndSendInternal(req, pdfBytes, originalFilename, null);
  }

  private QuoteResponse createAndSendInternal(CreateQuoteRequest req, byte[] pdfBytes, String originalFilename,
                                              Long relatedDealId) throws Exception {
    if (pdfBytes == null || pdfBytes.length == 0) {
      throw new IllegalArgumentException("El PDF de la cotización es requerido");
    }
    String target = req != null ? ((req.emailTo != null && !req.emailTo.trim().isEmpty()) ? req.emailTo : req.sendTo) : null;
    if (target == null || target.trim().isEmpty()) {
      throw new IllegalArgumentException("El correo de destino es requerido");
    }

    QuoteResponse draft = createDraft(req);
    Quote q = quoteRepo.findById(draft.id).orElseThrow(NoSuchElementException::new);

    String year = draft.number.substring(4, 8);
    File folder = new File(storageRoot, year);
    folder.mkdirs();
    String fname = draft.number + ".pdf";
    File out = new File(folder, fname);
    Files.write(out.toPath(), pdfBytes);

    String subj = "Cotización " + draft.number + " - VCM Group";
    String body = ""
        + "<p>Estimado cliente,</p>"
        + "<p>Adjuntamos la cotización <b>" + draft.number + "</b> con el detalle de los servicios solicitados.</p>"
        + "<p>Si tiene alguna consulta o desea proceder con la aprobación, puede responder a este correo.</p>"
        + "<p>Gracias por confiar en <b>VCM Group</b>.<br/>Atentamente,<br/>Equipo Comercial</p>";

    mailService.sendQuote(
        q.getEmailTo(),
        subj,
        body,
        pdfBytes,
        (originalFilename != null && !originalFilename.isEmpty()) ? originalFilename : fname
    );

    QuoteStatus oldStatus = q.getStatus();
    q.setStatus(QuoteStatus.ENVIADA);
    q.setFileUrl(out.getAbsolutePath());
    q.setFileSize((long) pdfBytes.length);
    quoteRepo.save(q);

    logStatusChange(q.getId(), oldStatus, QuoteStatus.ENVIADA, currentUser.userIdAsLong(), "Cotización enviada por correo");

    // Crear o actualizar Deal en el embudo de ventas → etapa PROPUESTA
    Integer orgId = q.getOrgId();
    Deal deal = null;
    if (relatedDealId != null) {
      // El deal indicado por el usuario tiene prioridad, pero sólo si es de su organización.
      deal = dealRepository.findByIdAndOrgId(relatedDealId, orgId).orElse(null);
    }
    if (deal == null && q.getClientId() != null) {
      deal = dealRepository.findFirstByOrgIdAndClient_IdAndStatus(orgId, q.getClientId().intValue(), "OPEN")
          .orElse(null);
      if (deal == null) {
        Client client = clientRepo.findByIdAndOrgId(q.getClientId().intValue(), orgId).orElse(null);
        String clientName = client != null ? client.getLegalName() : "Cliente";
        deal = new Deal();
        deal.setOrgId(orgId);
        deal.setClient(client);
        deal.setTitle("Cotización " + q.getNumber() + " - " + clientName);
        deal.setStatus("OPEN");
      }
    }
    if (deal != null) {
      deal.setStage("PROPUESTA");
      if (q.getTotal() != null) deal.setAmount(q.getTotal());
      // Vínculo cotización <-> deal sin cambiar el esquema: se reutiliza external_quote_number
      // (sólo si está libre, para no pisar la referencia de un deal importado).
      // TODO: persistir deal_id en quotes (requiere migración) para un vínculo explícito.
      if (deal.getExternalQuoteNumber() == null) deal.setExternalQuoteNumber(q.getNumber());
      dealRepository.save(deal);
    }

    return toDto(q);
  }

  /* ========== NUEVO: ENVIAR COTIZACIÓN + ACTUALIZAR DEAL DEL EMBUDO ========== */
  @Transactional
  public QuoteResponse sendQuoteAndUpdateDeal(SendQuoteRequest dto, byte[] pdfBytes, String originalFilename) throws Exception {
    // 1) Mapear SendQuoteRequest -> CreateQuoteRequest para reutilizar createAndSend
    CreateQuoteRequest req = new CreateQuoteRequest();
    req.clientId = dto.getClientId();
    // orgId del meta se ignora: la organización sale de la sesión.
    req.sector = dto.getMeta() != null ? dto.getMeta().getSector() : null;
    req.sendTo = dto.getSendTo();
    req.emailTo = dto.getSendTo(); // por si usas emailTo en el front
    req.validUntil = dto.getValidUntil();
    req.currency = dto.getCurrency();

    if (dto.getTotals() != null) {
      CreateQuoteRequest.Totals t = new CreateQuoteRequest.Totals();
      t.subTotal = dto.getTotals().getSubTotal();
      t.igv = dto.getTotals().getIgv();
      t.total = dto.getTotals().getTotal();
      req.totals = t;
    }

    if (dto.getItems() != null) {
      req.items = dto.getItems().stream().map(it -> {
        CreateQuoteRequest.Item ci = new CreateQuoteRequest.Item();
        ci.serviceId = it.getServiceId() != null ? it.getServiceId().intValue() : null;
        ci.name = it.getName();
        ci.cost = it.getCost();
        return ci;
      }).collect(Collectors.toList());
    }

    Long relatedDealId = (dto.getMeta() != null ? dto.getMeta().getRelatedDealId() : null);

    // 2) Crear y enviar la cotización normal (vinculándola al deal relacionado si hay)
    QuoteResponse resp = createAndSendInternal(req, pdfBytes, originalFilename, relatedDealId);

    // 3) Si viene relatedDealId -> cerrar notificación (el deal ya pasó a PROPUESTA arriba)
    if (relatedDealId != null) {
      Integer orgId = currentUser.orgId();
      dealRepository.findByIdAndOrgId(relatedDealId, orgId).ifPresent(deal -> {
        // Marcar notificaciones de "QUOTE_REQUEST" como completadas
        List<CrmNotification> pending =
            notifRepository.findByDealIdAndTypeAndStatus(relatedDealId, "QUOTE_REQUEST", "PENDING");
        for (CrmNotification n : pending) {
          n.markDone();
          notifRepository.save(n);
        }
      });
    }

    return resp;
  }

  /* ========== COTIZACIÓN RÁPIDA (NO SE PERSISTE EN EL HISTORIAL) ==========
   * Genera y envía el PDF por correo igual que una cotización normal, pero
   * no crea fila en `quotes` ni en `quote_items`, ni consume un número
   * correlativo oficial. Si viene relatedDealId, mueve el deal del embudo
   * a la etapa PROPUESTA (mismo comportamiento que sendQuoteAndUpdateDeal). */
  @Transactional
  public java.util.Map<String, Object> sendQuickQuote(SendQuoteRequest dto, byte[] pdfBytes, String originalFilename) throws Exception {
    if (dto == null || dto.getSendTo() == null || dto.getSendTo().trim().isEmpty()) {
      throw new IllegalArgumentException("El correo de destino es requerido");
    }
    if (pdfBytes == null || pdfBytes.length == 0) {
      throw new IllegalArgumentException("El PDF de la cotización es requerido");
    }
    Integer orgId = currentUser.orgId();

    String label = "COT-RAPIDA-" + System.currentTimeMillis();
    String filename = (originalFilename != null && !originalFilename.trim().isEmpty())
        ? originalFilename
        : (label + ".pdf");

    String subj = "Cotización - VCM Group";
    String body = ""
        + "<p>Estimado cliente,</p>"
        + "<p>Adjuntamos la cotización con el detalle de los servicios solicitados.</p>"
        + "<p>Si tiene alguna consulta o desea proceder, puede responder a este correo.</p>"
        + "<p>Gracias por confiar en <b>VCM Group</b>.<br/>Atentamente,<br/>Equipo Comercial</p>";

    mailService.sendQuote(dto.getSendTo(), subj, body, pdfBytes, filename);

    Long relatedDealId = (dto.getMeta() != null ? dto.getMeta().getRelatedDealId() : null);
    if (relatedDealId != null) {
      dealRepository.findByIdAndOrgId(relatedDealId, orgId).ifPresent(deal -> {
        deal.setStage("PROPUESTA");
        if (dto.getTotals() != null && dto.getTotals().getTotal() != null) {
          deal.setAmount(dto.getTotals().getTotal());
        }
        dealRepository.save(deal);

        List<CrmNotification> pending =
            notifRepository.findByDealIdAndTypeAndStatus(relatedDealId, "QUOTE_REQUEST", "PENDING");
        for (CrmNotification n : pending) {
          n.markDone();
          notifRepository.save(n);
        }
      });
    }

    java.util.Map<String, Object> resp = new java.util.HashMap<>();
    resp.put("sent", true);
    resp.put("sentTo", dto.getSendTo());
    resp.put("dealId", relatedDealId);
    return resp;
  }

  /* ========== APROBAR Y CREAR CONTRATO + client_service INACTIVOS ========== */
  @Transactional
  public QuoteResponse approveAndContract(Long quoteId, Long orgId, Long userId, String reason) {
    Integer org = toOrg(orgId);
    // FOR UPDATE: dos aprobaciones simultáneas de la misma cotización se ejecutan una tras otra.
    Quote q = quoteRepo.findByIdAndOrgIdForUpdate(quoteId, org)
        .orElseThrow(() -> new NoSuchElementException("Cotización no encontrada"));

    if (q.getStatus() != QuoteStatus.ENVIADA)
      throw new IllegalStateException("Solo se pueden aprobar cotizaciones en estado ENVIADA.");
    if (q.getClientId() == null)
      throw new IllegalStateException("La cotización no tiene cliente asignado; no se puede aprobar.");

    QuoteStatus oldStatus = q.getStatus();
    q.setStatus(QuoteStatus.APROBADA);
    quoteRepo.save(q);
    logStatusChange(quoteId, oldStatus, QuoteStatus.APROBADA, userId, reason);

    // 1) Crear servicio contratado
    List<QuoteItem> qItems = itemRepo.findByQuoteId(q.getId());
    CreateContractedServiceRequest req = new CreateContractedServiceRequest();
    req.setQuoteId(q.getId());
    req.setClientId(q.getClientId());
    req.setStatus(ServiceStatus.PENDIENTE);
    req.setSubTotal(q.getSubTotal());
    req.setIgv(q.getIgv());
    req.setTotal(q.getTotal());
    req.setContractDate(AppClock.today());
    req.setNotes(reason != null ? reason : "Aprobada desde el sistema");

    List<ContractedServiceItemDTO> items = qItems.stream().map(it -> {
      ContractedServiceItemDTO d = new ContractedServiceItemDTO();
      d.setServiceId(it.getServiceId());
      d.setName(it.getName());
      d.setCost(it.getCost());
      d.setQuantity(1);
      d.setLineTotal(it.getCost());
      return d;
    }).collect(Collectors.toList());
    req.setItems(items);

    ContractedServiceDTO csDto = contractedServiceService.createContractedService(req, orgId, userId);

    // Auto-generar factura al aprobar cotización.
    // Antes se envolvía en try/catch y se tragaba el error: una excepción de BD dejaba la
    // transacción en rollback-only (el commit fallaba con UnexpectedRollbackException) y las
    // demás se perdían en System.err dejando la cotización aprobada sin factura.
    // Ahora se propaga: si no se puede facturar, la aprobación completa se revierte.
    invoiceService.ensureOpenInvoiceForService(csDto.getId(), orgId);

    // 2) Crear registros client_service como INACTIVOS
    Integer clientIdInt = q.getClientId().intValue();
    Client client = clientRepo.findByIdAndOrgId(clientIdInt, org)
        .orElseThrow(() -> new IllegalStateException("Cliente no encontrado para clientId=" + clientIdInt));

    LocalDate startDate = AppClock.today();

    for (QuoteItem it : qItems) {
      if (it.getServiceId() == null) continue;

      Integer svcIdInt = it.getServiceId().intValue();
      ServiceCatalog svc = serviceCatalogRepo.findByIdAndOrgId(svcIdInt, org)
          .orElseThrow(() -> new IllegalStateException("Servicio no encontrado para serviceId=" + svcIdInt));

      if (!clientServiceRepo.existsByClient_IdAndService_Id(clientIdInt, svcIdInt)) {
        ClientService cs = new ClientService();
        cs.setClient(client);
        cs.setService(svc);
        cs.setStartDate(startDate);
        cs.setEndDate(null);
        cs.setPrice(it.getCost());
        cs.setActive(Boolean.FALSE); // INACTIVO
        cs.setNotes("Creado desde cotización " + q.getNumber());
        clientServiceRepo.save(cs);
      }
    }

    // Mover Deal a CERRADO_GANADO
    closeDealForQuote(q, "CERRADO_GANADO", "WON");

    return toDto(q);
  }

  /* =================== RECHAZAR =================== */
  @Transactional
  public QuoteResponse rejectQuote(Long quoteId, String reason, Long userId, Long orgId) {
    Quote q = quoteRepo.findByIdAndOrgIdForUpdate(quoteId, toOrg(orgId))
        .orElseThrow(() -> new NoSuchElementException("Cotización no encontrada"));
    if (q.getStatus() != QuoteStatus.ENVIADA)
      throw new IllegalStateException("Solo se pueden rechazar cotizaciones en estado ENVIADA.");
    QuoteStatus oldStatus = q.getStatus();
    q.setStatus(QuoteStatus.RECHAZADA);
    quoteRepo.save(q);
    logStatusChange(quoteId, oldStatus, QuoteStatus.RECHAZADA, userId, reason);

    // Mover Deal a CERRADO_PERDIDO
    closeDealForQuote(q, "CERRADO_PERDIDO", "LOST");

    return toDto(q);
  }

  /* =================== ACTUALIZAR ESTADO MANUAL =================== */
  @Transactional
  public QuoteResponse updateStatus(Long id, UpdateQuoteStatusRequest req, Long userId, Long orgId) {
    if (req == null || req.status == null || req.status.trim().isEmpty()) {
      throw new IllegalArgumentException("status es requerido");
    }
    QuoteStatus next;
    try {
      next = QuoteStatus.valueOf(req.status.trim().toUpperCase());
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("Estado inválido: " + req.status);
    }

    // Aprobar y rechazar tienen efectos (contrato, factura, deal): se delega en sus métodos.
    if (next == QuoteStatus.APROBADA) {
      return approveAndContract(id, orgId, userId, req.reason);
    }
    if (next == QuoteStatus.RECHAZADA) {
      return rejectQuote(id, req.reason, userId, orgId);
    }

    Quote q = quoteRepo.findByIdAndOrgIdForUpdate(id, toOrg(orgId))
        .orElseThrow(() -> new NoSuchElementException("Cotización no encontrada"));
    QuoteStatus old = q.getStatus();
    if (old == QuoteStatus.APROBADA || old == QuoteStatus.RECHAZADA) {
      throw new IllegalStateException("Una cotización " + old.name().toLowerCase() + " no puede cambiar de estado.");
    }
    q.setStatus(next);
    quoteRepo.save(q);
    logStatusChange(id, old, next, userId, req.reason);
    return toDto(q);
  }

  /* =================== UTILIDADES =================== */

  /**
   * Cierra el deal vinculado a la cotización (WON/LOST).
   * El vínculo es Deal.externalQuoteNumber = Quote.number (lo escribe createAndSendInternal).
   * Para cotizaciones anteriores a ese vínculo no hay relación en el modelo, así que se cae al
   * comportamiento histórico (primer deal OPEN del cliente).
   * TODO: columna quotes.deal_id / deals.quote_id (migración) para eliminar la heurística.
   */
  private void closeDealForQuote(Quote q, String stage, String status) {
    Optional<Deal> linked = dealRepository
        .findFirstByOrgIdAndExternalQuoteNumberOrderByIdDesc(q.getOrgId(), q.getNumber());
    Optional<Deal> target;
    if (linked.isPresent()) {
      target = linked.filter(d -> "OPEN".equals(d.getStatus()));
    } else if (q.getClientId() != null) {
      target = dealRepository.findFirstByOrgIdAndClient_IdAndStatus(q.getOrgId(), q.getClientId().intValue(), "OPEN");
    } else {
      target = Optional.empty();
    }
    target.ifPresent(deal -> {
      deal.setStage(stage);
      deal.setStatus(status);
      dealRepository.save(deal);
    });
  }

  private static Integer toOrg(Long orgId) {
    if (orgId == null) throw new IllegalStateException("Organización no determinada");
    return orgId.intValue();
  }

  private void logStatusChange(Long quoteId, QuoteStatus oldStatus, QuoteStatus newStatus, Long userId, String comments) {
    QuoteStatusLog log = new QuoteStatusLog();
    log.setQuoteId(quoteId);
    log.setOldStatus(oldStatus != null ? oldStatus.name() : null);
    log.setNewStatus(newStatus.name());
    log.setChangedBy(userId);
    log.setChangedAt(LocalDateTime.now());
    log.setReason(comments);
    statusLogRepo.save(log);
  }

  private QuoteResponse toDto(Quote q) {
    QuoteResponse r = new QuoteResponse();
    r.id = q.getId();
    r.number = q.getNumber();
    r.clientId = q.getClientId();
    r.sector = q.getSector();
    r.currency = q.getCurrency();
    r.subTotal = q.getSubTotal();
    r.igv = q.getIgv();
    r.total = q.getTotal();
    r.status = q.getStatus();
    r.emailTo = q.getEmailTo();
    r.fileUrl = q.getFileUrl();
    r.fileSize = q.getFileSize();
    r.validUntil = q.getValidUntil();
    r.createdAt = q.getCreatedAt();
    return r;
  }
}
