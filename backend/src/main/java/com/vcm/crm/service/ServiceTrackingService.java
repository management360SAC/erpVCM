package com.vcm.crm.service;

import com.vcm.crm.dto.ServiceTrackingDtos.ExpiryRow;
import com.vcm.crm.dto.ServiceTrackingDtos.Summary;
import com.vcm.crm.entity.ClientService;
import com.vcm.crm.repository.ClientServiceRepository;
import com.vcm.crm.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ServiceTrackingService {

    private final ClientServiceRepository clientServiceRepository;
    private final CurrentUser currentUser;

    /** client_service no tiene org_id propio: la organizacion es la de su cliente. */
    private List<ClientService> ofMyOrg(List<ClientService> all) {
        Integer orgId = currentUser.orgId();
        return all.stream()
                .filter(cs -> cs.getClient() != null && orgId.equals(cs.getClient().getOrgId()))
                .collect(Collectors.toList());
    }

    private static int clampDays(Integer d) {
        int v = d != null ? d : 30;
        return Math.min(Math.max(v, 0), 3650);
    }

    /** Resumen de servicios activos / por vencer / vencidos en una ventana. */
    public Summary getSummary(Integer withinDays) {
        LocalDate today = LocalDate.now();
        int days = clampDays(withinDays);
        LocalDate cutoffDate = today.plusDays(days);

        List<ClientService> allActive = ofMyOrg(clientServiceRepository.findByActiveTrue());

        long totalActive = allActive.size();
        long expiringSoon = allActive.stream()
                .filter(cs -> cs.getEndDate() != null)
                .filter(cs -> {
                    LocalDate end = cs.getEndDate();
                    return !end.isBefore(today) && !end.isAfter(cutoffDate);
                })
                .count();

        // Vencidos: sin filtrar por active, porque muchos flujos (ej. NPS) desactivan
        // el servicio apenas se completa/vence, y aun así deben verse aquí.
        long expired = ofMyOrg(clientServiceRepository.findByEndDateBefore(today)).size();

        Summary s = new Summary();
        s.setTotalActive(totalActive);
        s.setExpiringSoon(expiringSoon);
        s.setExpired(expired);
        s.setWindowDays(days);
        return s;
    }

    /** Servicios que expiran en los próximos N días */
    public List<ExpiryRow> findExpiring(Integer withinDays) {
        LocalDate today = LocalDate.now();
        final int days = clampDays(withinDays);
        LocalDate futureDate = today.plusDays(days);

        return ofMyOrg(clientServiceRepository.findByEndDateBetweenAndActiveTrue(today, futureDate))
                .stream()
                .map(cs -> toExpiryRow(cs, days, today))
                .collect(Collectors.toList());
    }

    /** Servicios ya expirados (end_date < hoy), sin importar si ya se desactivaron */
    public List<ExpiryRow> findExpired() {
        LocalDate today = LocalDate.now();
        return ofMyOrg(clientServiceRepository.findByEndDateBefore(today))
                .stream()
                .map(cs -> toExpiryRow(cs, 30, today))
                .collect(Collectors.toList());
    }

    /** Servicios activos con fin después de hoy */
    public List<ExpiryRow> findActive() {
        LocalDate today = LocalDate.now();
        return ofMyOrg(clientServiceRepository.findByEndDateAfterAndActiveTrue(today))
                .stream()
                .map(cs -> toExpiryRow(cs, 30, today))
                .collect(Collectors.toList());
    }

    // -------- Helpers --------
    private ExpiryRow toExpiryRow(ClientService cs, int windowDays, LocalDate today) {
        ExpiryRow row = new ExpiryRow();
        row.setClientServiceId(cs.getId().longValue());
        row.setClientId(cs.getClient().getId().longValue());
        row.setClientName(cs.getClient().getLegalName());
        row.setServiceId(cs.getService().getId().longValue());
        row.setServiceName(cs.getService().getName());
        row.setStartDate(cs.getStartDate());
        row.setEndDate(cs.getEndDate());
        row.setActive(Boolean.TRUE.equals(cs.getActive()));

        long daysRemaining;
        String severity;

        if (cs.getEndDate() == null) {
            daysRemaining = 9999;
            severity = "OK";
        } else if (cs.getEndDate().isBefore(today)) {
            daysRemaining = 0;
            severity = "EXPIRED";
        } else {
            daysRemaining = ChronoUnit.DAYS.between(today, cs.getEndDate());
            if (daysRemaining <= 7) severity = "CRITICAL";
            else if (daysRemaining <= windowDays) severity = "WARN";
            else severity = "OK";
        }

        row.setDaysRemaining(daysRemaining);
        row.setSeverity(severity);
        return row;
    }
}
