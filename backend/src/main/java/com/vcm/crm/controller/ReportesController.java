package com.vcm.crm.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vcm.crm.dto.ReportDtos.*;
import com.vcm.crm.security.CurrentUser;
import com.vcm.crm.service.ReportesService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/reportes")
@RequiredArgsConstructor
public class ReportesController {

    private final ReportesService    reportesService;
    private final CurrentUser        currentUser;
    private final ObjectMapper       mapper = new ObjectMapper();

    // La organización y el usuario salen SIEMPRE de la sesión (CurrentUser). Antes, si no se
    // resolvía el usuario, se caía a la organización 1 y se mostraban sus reportes.
    private Integer orgId() {
        return currentUser.orgId();
    }

    // DASHBOARD
    @GetMapping("/dashboard")
    @PreAuthorize("hasAnyRole('ADMIN','USER','MANAGER','OPERADOR')")
    public ResponseEntity<DashboardKpis> dashboard(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {

        Integer oid = orgId();
        DashboardKpis kpis = reportesService.dashboard(oid, from, to);
        Map<String, String> f = new HashMap<>();
        f.put("from", nvl(from)); f.put("to", nvl(to));
        registrar(oid, "dashboard", f);
        return ResponseEntity.ok(kpis);
    }

    // PAGOS
    @GetMapping("/pagos")
    @PreAuthorize("hasAnyRole('ADMIN','USER','MANAGER','OPERADOR')")
    public ResponseEntity<PagosResponse> pagos(
            @RequestParam(required = false)    String from,
            @RequestParam(required = false)    String to,
            @RequestParam(required = false)    String q,
            @RequestParam(defaultValue = "0")  int page,
            @RequestParam(defaultValue = "20") int size) {

        Integer oid = orgId();
        PagosResponse resp = reportesService.pagos(oid, from, to, q, page, size);
        Map<String, String> f = new HashMap<>();
        f.put("from", nvl(from)); f.put("to", nvl(to)); f.put("q", nvl(q));
        registrar(oid, "pagos", f);
        return ResponseEntity.ok(resp);
    }

    // CLIENTES
    @GetMapping("/clientes")
    @PreAuthorize("hasAnyRole('ADMIN','USER','MANAGER','OPERADOR')")
    public ResponseEntity<ClientesResponse> clientes(
            @RequestParam(required = false)    String q,
            @RequestParam(defaultValue = "0")  int page,
            @RequestParam(defaultValue = "20") int size) {

        Integer oid = orgId();
        ClientesResponse resp = reportesService.clientes(oid, q, page, size);
        Map<String, String> f = new HashMap<>();
        f.put("q", nvl(q));
        registrar(oid, "clientes", f);
        return ResponseEntity.ok(resp);
    }

    // PIPELINE
    @GetMapping("/pipeline")
    @PreAuthorize("hasAnyRole('ADMIN','USER','MANAGER','OPERADOR')")
    public ResponseEntity<PipelineResponse> pipeline(
            @RequestParam(required = false)    String from,
            @RequestParam(required = false)    String to,
            @RequestParam(required = false)    String stage,
            @RequestParam(required = false)    String status,
            @RequestParam(required = false)    String q,
            @RequestParam(defaultValue = "0")  int page,
            @RequestParam(defaultValue = "20") int size) {

        Integer oid = orgId();
        PipelineResponse resp = reportesService.pipeline(oid, from, to, stage, status, q, page, size);
        Map<String, String> f = new HashMap<>();
        f.put("from", nvl(from)); f.put("to", nvl(to)); f.put("q", nvl(q));
        registrar(oid, "pipeline", f);
        return ResponseEntity.ok(resp);
    }

    // EXPORT CSV
    @GetMapping("/export/{key}")
    @PreAuthorize("hasAnyRole('ADMIN','USER','MANAGER','OPERADOR')")
    public ResponseEntity<byte[]> export(
            @PathVariable                   String key,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String extra) {

        if (key == null || !key.matches("[a-z]{1,20}")) {
            throw new IllegalArgumentException("Reporte inválido");
        }
        Integer oid = orgId();
        String csv = reportesService.exportCsv(oid, key, from, to, q, extra);
        Map<String, String> f = new HashMap<>();
        f.put("from", nvl(from)); f.put("to", nvl(to));
        registrar(oid, "export_" + key, f);

        byte[] bytes = csv.getBytes(StandardCharsets.UTF_8);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("text/csv; charset=UTF-8"));
        headers.setContentDisposition(
            ContentDisposition.builder("attachment")
                .filename("reporte_" + key + ".csv")
                .build());
        return new ResponseEntity<>(bytes, headers, HttpStatus.OK);
    }

    // AUDITORÍA (solo ADMIN)
    @GetMapping("/auditoria")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<AuditoriaResponse> auditoria(
            @RequestParam(defaultValue = "0")  int page,
            @RequestParam(defaultValue = "20") int size) {

        Integer oid = orgId();
        return ResponseEntity.ok(reportesService.auditoria(oid, page, size));
    }

    private void registrar(Integer oid, String key, Map<String, String> filtros) {
        try {
            Integer uid = currentUser.userId();
            String json = mapper.writeValueAsString(filtros);
            reportesService.registrarAudit(oid, uid, key, json);
        } catch (Exception ignored) {}
    }

    private static String nvl(String s) { return s != null ? s : ""; }
}
