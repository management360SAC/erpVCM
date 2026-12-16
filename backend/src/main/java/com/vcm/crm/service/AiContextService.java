package com.vcm.crm.service;

import com.vcm.crm.entity.Client;
import com.vcm.crm.entity.ContractedService;
import com.vcm.crm.entity.Deal;
import com.vcm.crm.entity.EmailCampaign;
import com.vcm.crm.entity.Invoice;
import com.vcm.crm.entity.Lead;
import com.vcm.crm.entity.MarketingLead;
import com.vcm.crm.entity.Payment;
import com.vcm.crm.domain.quote.Quote;
import com.vcm.crm.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Construye el bloque de contexto CRM que se inyecta en el prompt de Gemini.
 *
 * Todo el contexto se limita a la organización del usuario autenticado (orgId recibido como
 * parámetro; nunca una constante). Hay repositorios sin consulta por organización (Quote,
 * Client, MarketingLead, Payment): ahí se filtra en memoria por orgId.
 * TODO: agregar findByOrgId... en esos repositorios para no cargar toda la tabla.
 */
@Service
public class AiContextService {

    private final ClientRepository clientRepo;
    private final QuoteRepository quoteRepo;
    private final ContractedServiceRepository csRepo;
    private final InvoiceRepository invoiceRepo;
    private final PaymentRepository paymentRepo;
    private final DealRepository dealRepo;
    private final MarketingLeadRepository marketingLeadRepo;
    private final LeadRepository leadRepo;
    private final EmailCampaignRepository campaignRepo;

    private static final Logger log = LoggerFactory.getLogger(AiContextService.class);

    /** Tipos de contexto aceptados (cualquier otro valor se rechaza en el controller). */
    public static final Set<String> ALLOWED_CONTEXT_TYPES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "general", "clientes", "leads", "cotizaciones", "pagos", "servicios", "campanas", "reportes")));

    public AiContextService(
            ClientRepository clientRepo,
            QuoteRepository quoteRepo,
            ContractedServiceRepository csRepo,
            InvoiceRepository invoiceRepo,
            PaymentRepository paymentRepo,
            DealRepository dealRepo,
            MarketingLeadRepository marketingLeadRepo,
            LeadRepository leadRepo,
            EmailCampaignRepository campaignRepo) {
        this.clientRepo = clientRepo;
        this.quoteRepo = quoteRepo;
        this.csRepo = csRepo;
        this.invoiceRepo = invoiceRepo;
        this.paymentRepo = paymentRepo;
        this.dealRepo = dealRepo;
        this.marketingLeadRepo = marketingLeadRepo;
        this.leadRepo = leadRepo;
        this.campaignRepo = campaignRepo;
    }

    public String buildContext(String contextType, Integer orgId) {
        if (orgId == null) {
            throw new IllegalArgumentException("orgId es requerido para construir el contexto");
        }
        try {
            switch (contextType) {
                case "clientes":     return buildClientesContext(orgId);
                case "leads":        return buildLeadsContext(orgId);
                case "cotizaciones": return buildCotizacionesContext(orgId);
                case "pagos":        return buildPagosContext(orgId);
                case "servicios":    return buildServiciosContext(orgId);
                case "campanas":     return buildCampanasContext(orgId);
                case "reportes":     return buildReportesContext(orgId);
                default:             return buildGeneralContext(orgId);
            }
        } catch (Exception e) {
            log.error("No se pudo construir el contexto del asistente IA (tipo={})", contextType, e);
            return "No se pudieron cargar datos del CRM.";
        }
    }

    // ─── Helpers de acceso filtrado por organización ─────────────────────────

    private List<Client> clientsOf(Integer orgId) {
        return clientRepo.findAll().stream()
                .filter(c -> orgId.equals(c.getOrgId()))
                .collect(Collectors.toList());
    }

    private List<ContractedService> servicesOf(Integer orgId, int max) {
        return csRepo.findByOrgId(orgId.longValue(), PageRequest.of(0, max)).getContent();
    }

    private List<Invoice> pendingInvoicesOf(Integer orgId) {
        return invoiceRepo.findByOrgIdOrderByCreatedAtDesc(orgId.longValue()).stream()
                .filter(i -> "EMITIDA".equals(i.getStatus()) || "PAGADA_PARCIAL".equals(i.getStatus()))
                .collect(Collectors.toList());
    }

    /** Pagos VÁLIDOS de la organización (filtrados por la organización de su factura). */
    private List<Payment> validPaymentsOf(Integer orgId) {
        Set<Long> invoiceIds = invoiceRepo.findByOrgIdOrderByCreatedAtDesc(orgId.longValue()).stream()
                .map(Invoice::getId)
                .collect(Collectors.toSet());
        return paymentRepo.findAll().stream()
                .filter(p -> "VALIDO".equals(p.getStatus()) && p.getInvoiceId() != null
                        && invoiceIds.contains(p.getInvoiceId()))
                .collect(Collectors.toList());
    }

    private List<Quote> quotesOf(Integer orgId) {
        return quoteRepo.findAll(Sort.by(Sort.Direction.DESC, "id")).stream()
                .filter(q -> orgId.equals(q.getOrgId()))
                .collect(Collectors.toList());
    }

    // ─── GENERAL ─────────────────────────────────────────────────────────────

    private String buildGeneralContext(Integer orgId) {
        StringBuilder sb = new StringBuilder();
        sb.append("RESUMEN GENERAL DEL CRM:\n");

        long totalClientes = clientsOf(orgId).size();
        sb.append("- Total clientes registrados: ").append(totalClientes).append("\n");

        List<ContractedService> allCs = servicesOf(orgId, 1000);
        long csActivos   = allCs.stream().filter(cs -> ContractedService.ServiceStatus.EN_EJECUCION.equals(cs.getStatus())).count();
        long csPendiente = allCs.stream().filter(cs -> ContractedService.ServiceStatus.PENDIENTE.equals(cs.getStatus())).count();
        sb.append("- Servicios en ejecución: ").append(csActivos).append("\n");
        sb.append("- Servicios pendientes de inicio: ").append(csPendiente).append("\n");

        long dealsAbiertos = dealRepo.findByOrgIdAndStatus(orgId, "OPEN").size();
        sb.append("- Deals abiertos en pipeline: ").append(dealsAbiertos).append("\n");

        BigDecimal pendienteCobro = pendingInvoicesOf(orgId).stream()
                .map(Invoice::getTotal).filter(t -> t != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        sb.append("- Total pendiente de cobro: S/ ").append(pendienteCobro).append("\n");

        return sb.toString();
    }

    // ─── CLIENTES ────────────────────────────────────────────────────────────

    private String buildClientesContext(Integer orgId) {
        StringBuilder sb = new StringBuilder();
        List<Client> clientes = clientsOf(orgId);
        sb.append("DATOS DE CLIENTES:\nTotal: ").append(clientes.size()).append("\n\n");

        List<ContractedService> allCs = servicesOf(orgId, 1000);

        clientes.stream().limit(20).forEach(c -> {
            sb.append("• ").append(c.getLegalName());
            if (c.getTaxId() != null) sb.append(" (RUC: ").append(c.getTaxId()).append(")");
            if (c.getEmail() != null) sb.append(" | email: ").append(c.getEmail());
            long activos = allCs.stream()
                    .filter(cs -> c.getId() != null
                            && cs.getClientId() != null
                            && c.getId().longValue() == cs.getClientId()
                            && ContractedService.ServiceStatus.EN_EJECUCION.equals(cs.getStatus()))
                    .count();
            sb.append(" | servicios activos: ").append(activos).append("\n");
        });

        if (clientes.size() > 20) sb.append("... y ").append(clientes.size() - 20).append(" más.\n");
        return sb.toString();
    }

    // ─── LEADS ───────────────────────────────────────────────────────────────

    private String buildLeadsContext(Integer orgId) {
        StringBuilder sb = new StringBuilder();

        List<MarketingLead> mLeads = marketingLeadRepo.findAll().stream()
                .filter(l -> orgId.equals(l.getOrgId()))
                .collect(Collectors.toList());
        sb.append("MARKETING LEADS (total ").append(mLeads.size()).append("):\n");
        mLeads.stream().limit(15).forEach(l ->
            sb.append("• ").append(str(l.getName()))
                    .append(" | empresa: ").append(str(l.getCompanyName()))
                    .append(" | canal: ").append(str(l.getSourceChannel()))
                    .append(" | email: ").append(str(l.getEmail())).append("\n")
        );

        // TODO: la entidad Lead (pipeline) no tiene org_id, así que no se puede filtrar por
        // organización. Se EXCLUYE del contexto para no mezclar datos entre organizaciones.
        // Reincorporar cuando Lead tenga org_id y LeadRepository una consulta por org.
        sb.append("\n(Los leads del pipeline no se incluyen en este contexto.)\n");

        List<Deal> deals = dealRepo.findByOrgId(orgId);
        long abiertos = deals.stream().filter(d -> "OPEN".equals(d.getStatus())).count();
        long ganados  = deals.stream().filter(d -> "WON".equals(d.getStatus())).count();
        long perdidos = deals.stream().filter(d -> "LOST".equals(d.getStatus())).count();
        sb.append("\nPIPELINE: ").append(abiertos).append(" abiertos | ")
                .append(ganados).append(" ganados | ").append(perdidos).append(" perdidos\n");

        return sb.toString();
    }

    // ─── COTIZACIONES ────────────────────────────────────────────────────────

    private String buildCotizacionesContext(Integer orgId) {
        StringBuilder sb = new StringBuilder();
        List<Quote> allQuotes = quotesOf(orgId);
        List<Quote> quotes = allQuotes.stream().limit(20).collect(Collectors.toList());
        long total = allQuotes.size();
        sb.append("COTIZACIONES (total ").append(total).append(", mostrando últimas 20):\n\n");

        quotes.forEach(q ->
            sb.append("• ").append(q.getNumber())
                    .append(" | estado: ").append(q.getStatus())
                    .append(" | total: S/ ").append(q.getTotal())
                    .append(" | email: ").append(str(q.getEmailTo()))
                    .append(q.getValidUntil() != null ? " | vigencia: " + q.getValidUntil() : "")
                    .append("\n")
        );

        long enviadas   = quotes.stream().filter(q -> "ENVIADA".equals(q.getStatus().name())).count();
        long aprobadas  = quotes.stream().filter(q -> "APROBADA".equals(q.getStatus().name())).count();
        long rechazadas = quotes.stream().filter(q -> "RECHAZADA".equals(q.getStatus().name())).count();
        sb.append("\nRESUMEN muestra: ").append(enviadas).append(" enviadas | ")
                .append(aprobadas).append(" aprobadas | ").append(rechazadas).append(" rechazadas\n");

        return sb.toString();
    }

    // ─── PAGOS ───────────────────────────────────────────────────────────────

    private String buildPagosContext(Integer orgId) {
        StringBuilder sb = new StringBuilder();

        List<Invoice> pendientes = pendingInvoicesOf(orgId).stream()
                .limit(15)
                .collect(Collectors.toList());

        sb.append("FACTURAS PENDIENTES (").append(pendientes.size()).append("):\n");
        pendientes.forEach(inv -> {
            BigDecimal pagado = paymentRepo.sumValidByInvoiceId(inv.getId());
            if (pagado == null) pagado = BigDecimal.ZERO;
            BigDecimal saldo = inv.getTotal() != null ? inv.getTotal().subtract(pagado) : BigDecimal.ZERO;
            sb.append("• ").append(inv.getNumber())
                    .append(" | total: S/ ").append(inv.getTotal())
                    .append(" | saldo: S/ ").append(saldo)
                    .append(" | estado: ").append(inv.getStatus()).append("\n");
        });

        BigDecimal totalPendiente = pendientes.stream().map(i -> {
            BigDecimal p = paymentRepo.sumValidByInvoiceId(i.getId());
            if (p == null) p = BigDecimal.ZERO;
            return i.getTotal() != null ? i.getTotal().subtract(p) : BigDecimal.ZERO;
        }).reduce(BigDecimal.ZERO, BigDecimal::add);
        sb.append("TOTAL PENDIENTE: S/ ").append(totalPendiente).append("\n\n");

        LocalDateTime inicioMes = LocalDate.now().withDayOfMonth(1).atStartOfDay();
        List<Payment> pagosOrg = validPaymentsOf(orgId);
        List<Payment> pagosEsteMes = pagosOrg.stream()
                .filter(p -> p.getPaidAt() != null && p.getPaidAt().isAfter(inicioMes))
                .collect(Collectors.toList());
        BigDecimal cobradoMes = pagosEsteMes.stream()
                .map(Payment::getAmount).filter(a -> a != null).reduce(BigDecimal.ZERO, BigDecimal::add);
        sb.append("COBRADO ESTE MES: S/ ").append(cobradoMes)
                .append(" (").append(pagosEsteMes.size()).append(" pagos)\n\n");

        sb.append("ÚLTIMOS PAGOS:\n");
        pagosOrg.stream()
                .sorted((a, b) -> {
                    if (b.getPaidAt() == null) return -1;
                    if (a.getPaidAt() == null) return 1;
                    return b.getPaidAt().compareTo(a.getPaidAt());
                })
                .limit(8)
                .forEach(p -> sb.append("• ").append(p.getNumber())
                        .append(" | S/ ").append(p.getAmount())
                        .append(" | ").append(str(p.getMethod()))
                        .append(" | ").append(p.getPaidAt() != null ? p.getPaidAt().toLocalDate() : "-")
                        .append("\n"));

        return sb.toString();
    }

    // ─── SERVICIOS CONTRATADOS ───────────────────────────────────────────────

    private String buildServiciosContext(Integer orgId) {
        StringBuilder sb = new StringBuilder();
        org.springframework.data.domain.Page<ContractedService> page =
                csRepo.findByOrgId(orgId.longValue(), PageRequest.of(0, 30));
        List<ContractedService> servicios = page.getContent();
        sb.append("SERVICIOS CONTRATADOS (").append(page.getTotalElements()).append(" total):\n\n");

        servicios.forEach(cs ->
            sb.append("• ").append(cs.getNumber())
                    .append(" | ").append(cs.getStatus())
                    .append(" | facturación: ").append(cs.getBillingStatus())
                    .append(" | cobro: ").append(cs.getCollectionStatus())
                    .append(" | total: S/ ").append(cs.getTotal())
                    .append(cs.getStartDate() != null ? " | inicio: " + cs.getStartDate() : "")
                    .append(cs.getEndDate()   != null ? " | fin: "   + cs.getEndDate()   : "")
                    .append("\n")
        );

        long enEjecucion = servicios.stream().filter(cs -> ContractedService.ServiceStatus.EN_EJECUCION.equals(cs.getStatus())).count();
        long pendiente   = servicios.stream().filter(cs -> ContractedService.ServiceStatus.PENDIENTE.equals(cs.getStatus())).count();
        long completado  = servicios.stream().filter(cs -> ContractedService.ServiceStatus.COMPLETADO.equals(cs.getStatus())).count();
        sb.append("\nRESUMEN: ").append(enEjecucion).append(" en ejecución | ")
                .append(pendiente).append(" pendientes | ").append(completado).append(" completados\n");

        return sb.toString();
    }

    // ─── CAMPAÑAS ────────────────────────────────────────────────────────────

    private String buildCampanasContext(Integer orgId) {
        StringBuilder sb = new StringBuilder();
        List<EmailCampaign> campanas = campaignRepo.findByOrgIdOrderByCreatedAtDesc(orgId);
        sb.append("CAMPAÑAS DE EMAIL (").append(campanas.size()).append(" total):\n\n");

        campanas.stream().limit(15).forEach(c ->
            sb.append("• ").append(c.getName())
                    .append(" | asunto: ").append(str(c.getSubject()))
                    .append(" | estado: ").append(c.getStatus())
                    .append(" | destinatarios: ").append(c.getTotalRecipients())
                    .append(c.getSentAt() != null ? " | enviada: " + c.getSentAt().toLocalDate() : "")
                    .append("\n")
        );

        long enviadas   = campanas.stream().filter(c -> "SENT".equals(c.getStatus().name())).count();
        long borradores = campanas.stream().filter(c -> "DRAFT".equals(c.getStatus().name())).count();
        sb.append("\nRESUMEN: ").append(enviadas).append(" enviadas | ").append(borradores).append(" borradores\n");

        return sb.toString();
    }

    // ─── REPORTES ────────────────────────────────────────────────────────────

    private String buildReportesContext(Integer orgId) {
        StringBuilder sb = new StringBuilder();
        int year  = LocalDate.now().getYear();
        int month = LocalDate.now().getMonthValue();
        sb.append("KPIs ").append(year).append("-").append(String.format("%02d", month)).append(":\n\n");

        sb.append("- Clientes totales: ").append(clientsOf(orgId).size()).append("\n");

        List<ContractedService> allCs = servicesOf(orgId, 1000);
        long csActivos = allCs.stream().filter(cs -> ContractedService.ServiceStatus.EN_EJECUCION.equals(cs.getStatus())).count();
        sb.append("- Servicios en ejecución: ").append(csActivos).append("\n");

        LocalDateTime inicioMes = LocalDate.now().withDayOfMonth(1).atStartOfDay();
        BigDecimal mrrReal = validPaymentsOf(orgId).stream()
                .filter(p -> p.getPaidAt() != null && p.getPaidAt().isAfter(inicioMes))
                .map(Payment::getAmount).filter(a -> a != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        sb.append("- MRR cobrado este mes: S/ ").append(mrrReal).append("\n");

        BigDecimal pendienteCobro = pendingInvoicesOf(orgId).stream()
                .map(Invoice::getTotal).filter(t -> t != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        sb.append("- Pendiente de cobro: S/ ").append(pendienteCobro).append("\n");

        List<Deal> deals = dealRepo.findByOrgId(orgId);
        BigDecimal pipelineValue = deals.stream()
                .filter(d -> "OPEN".equals(d.getStatus()))
                .map(Deal::getAmount).filter(a -> a != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        sb.append("- Valor pipeline abierto: S/ ").append(pipelineValue).append("\n");

        long ganados  = deals.stream().filter(d -> "WON".equals(d.getStatus())).count();
        long perdidos = deals.stream().filter(d -> "LOST".equals(d.getStatus())).count();
        long cerrados = ganados + perdidos;
        double tasa   = cerrados > 0 ? (ganados * 100.0 / cerrados) : 0;
        sb.append(String.format("- Tasa de cierre: %.1f%% (%d/%d)\n", tasa, ganados, cerrados));

        long leadsNuevos = marketingLeadRepo.findAll().stream()
                .filter(l -> orgId.equals(l.getOrgId()))
                .filter(l -> l.getCreatedAt() != null && l.getCreatedAt().isAfter(inicioMes)).count();
        sb.append("- Leads nuevos este mes: ").append(leadsNuevos).append("\n");

        return sb.toString();
    }

    private String str(Object o) {
        return o != null ? o.toString() : "-";
    }
}
