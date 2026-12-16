package com.vcm.crm.service;

import com.vcm.crm.dto.ImportDtos.*;
import com.vcm.crm.entity.Client;
import com.vcm.crm.entity.Deal;
import com.vcm.crm.repository.ClientRepository;
import com.vcm.crm.repository.DealRepository;
import com.vcm.crm.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.apache.poi.ss.usermodel.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ImportService {

    private static final Logger log = LoggerFactory.getLogger(ImportService.class);

    private static final java.time.ZoneId LIMA = java.time.ZoneId.of("America/Lima");
    /** Maximo de filas de datos por archivo (preview y ejecutar). */
    private static final int MAX_ROWS = 5000;
    /** Maximo tamano del archivo en bytes (5 MB). */
    private static final long MAX_FILE_BYTES = 5L * 1024 * 1024;
    // Fila donde empiezan los datos (0-indexed = fila 7 en Excel = índice 6)
    private static final int DATA_START_ROW = 6;

    private final ClientRepository clientRepo;
    private final DealRepository dealRepo;
    private final CurrentUser currentUser;
    private final PlatformTransactionManager txManager;

    // Ahora se importan TODOS los campos del Excel
    private static final List<String> COLUMNAS_NO_IMPORTADAS = Arrays.asList(
        "N° (A) — Número de fila correlativo, no necesario en el CRM"
    );

    // ── PREVIEW ─────────────────────────────────────────────────────────────
    public ImportPreviewResponse preview(MultipartFile file) throws Exception {
        checkFileSize(file);
        final Integer orgId = currentUser.orgId();
        List<ImportPreviewRow> filas = new ArrayList<>();
        try (InputStream is = file.getInputStream();
             Workbook wb = WorkbookFactory.create(is)) {

            Sheet sheet = wb.getSheetAt(0);
            checkRowLimit(sheet);
            for (int r = DATA_START_ROW; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                String razonSocial = str(row, 3);
                if (razonSocial == null || razonSocial.trim().isEmpty()) continue;

                ImportPreviewRow preview = buildPreviewRow(orgId, row, r + 1);
                filas.add(preview);
            }
        }

        ImportPreviewResponse resp = new ImportPreviewResponse();
        resp.setTotalFilas(filas.size());
        resp.setFilasValidas((int) filas.stream().filter(this::esFilaValida).count());
        resp.setFilas(filas);
        resp.setColumnasNoImportadas(COLUMNAS_NO_IMPORTADAS);
        return resp;
    }

    // ── EJECUTAR IMPORTACIÓN ────────────────────────────────────────────────
    // Sin @Transactional a nivel de metodo: cada fila corre en su propia transaccion
    // (TransactionTemplate), asi un error en una fila no marca rollback-only ni
    // contamina al resto (antes una excepcion de JPA dejaba toda la importacion rota).
    public ImportResultResponse ejecutar(MultipartFile file) throws Exception {
        checkFileSize(file);
        final Integer orgId = currentUser.orgId();
        final TransactionTemplate rowTx = new TransactionTemplate(txManager);
        List<ImportResultRow> detalle = new ArrayList<>();
        int exitosas = 0, fallidas = 0;

        try (InputStream is = file.getInputStream();
             Workbook wb = WorkbookFactory.create(is)) {

            Sheet sheet = wb.getSheetAt(0);
            checkRowLimit(sheet);
            for (int r = DATA_START_ROW; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                String razonSocial = str(row, 3);
                if (razonSocial == null || razonSocial.trim().isEmpty()) continue;

                ImportResultRow result = new ImportResultRow();
                result.setFila(r + 1);
                try {
                    rowTx.execute(status -> {
                        importRow(orgId, row, result);
                        return null;
                    });
                    result.setExito(true);
                    exitosas++;
                } catch (IllegalArgumentException e) {
                    result.setExito(false);
                    result.setMensaje("Error: " + e.getMessage());
                    fallidas++;
                } catch (Exception e) {
                    log.error("[Import] Error en fila {}", r + 1, e);
                    result.setExito(false);
                    result.setMensaje("Error: no se pudo guardar la fila (datos inválidos o demasiado largos).");
                    fallidas++;
                }
                detalle.add(result);
            }
        }

        ImportResultResponse resp = new ImportResultResponse();
        resp.setTotalProcesadas(exitosas + fallidas);
        resp.setExitosas(exitosas);
        resp.setFallidas(fallidas);
        resp.setDetalle(detalle);
        return resp;
    }

    // ── LÓGICA POR FILA ────────────────────────────────────────────────────

    private void checkFileSize(MultipartFile file) {
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new IllegalArgumentException("El archivo supera el tamaño máximo de 5 MB.");
        }
    }

    private void checkRowLimit(Sheet sheet) {
        int count = 0;
        for (int r = DATA_START_ROW; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            String rs = str(row, 3);
            if (rs != null && !rs.trim().isEmpty()) count++;
            if (count > MAX_ROWS) {
                throw new IllegalArgumentException("El archivo supera el máximo de " + MAX_ROWS + " filas.");
            }
        }
    }

    /** Fila valida = se podria importar: razon social presente y dentro de los largos de columna. */
    private boolean esFilaValida(ImportPreviewRow f) {
        String rs = f.getRazonSocial();
        if (rs == null || rs.trim().isEmpty() || rs.trim().length() > 255) return false;
        if (f.getStageCrm() == null) return false;
        return true;
    }

    private ImportPreviewRow buildPreviewRow(Integer orgId, Row row, int excelFila) {
        ImportPreviewRow p = new ImportPreviewRow();
        p.setFila(excelFila);

        String razonSocial = str(row, 3);
        p.setRazonSocial(razonSocial);
        p.setSector(str(row, 2));
        p.setTipoServicio(str(row, 1));

        String contacto = str(row, 4);
        p.setContacto(contacto);
        if (contacto != null && contacto.contains("@")) p.setEmailDetectado(extractEmail(contacto));

        p.setDetalleServicio(str(row, 5));
        p.setFechaCotizacion(dateStr(row, 6));
        p.setNroCotizacionExterno(str(row, 7));
        p.setFechaAprobacion(dateStr(row, 8));
        p.setNroContrato(str(row, 10));

        Double precioSoles = num(row, 11);
        Double precioUsd   = num(row, 12);
        p.setPrecioSoles(precioSoles);
        p.setPrecioUsd(precioUsd);
        p.setMonedaUsada(precioSoles != null ? "PEN" : precioUsd != null ? "USD" : null);

        String estado = str(row, 13);
        p.setEstado(estado);
        String[] mapped = mapEstado(estado);
        p.setStageCrm(mapped[0]);
        p.setStatusCrm(mapped[1]);

        p.setNotas(joinNotas(str(row, 9), str(row, 14)));

        p.setFactura(str(row, 17));
        p.setCobro(num(row, 18));
        p.setSaldoCobrar(num(row, 19));

        p.setClienteExistente(clientRepo.existsByOrgIdAndLegalNameIgnoreCase(orgId, razonSocial.trim()));
        p.setCamposIgnorados(new ArrayList<>());
        return p;
    }

    private void importRow(Integer orgId, Row row, ImportResultRow result) {
        String razonSocial = str(row, 3).trim();
        if (razonSocial.length() > 255) {
            throw new IllegalArgumentException("La razón social supera 255 caracteres.");
        }
        String sector      = str(row, 2);
        String contacto    = str(row, 4);

        // 1. Buscar o crear cliente
        boolean yaExiste = clientRepo.existsByOrgIdAndLegalNameIgnoreCase(orgId, razonSocial);
        Client client = clientRepo.findByOrgIdAndLegalNameIgnoreCase(orgId, razonSocial)
            .orElseGet(() -> {
                Client c = new Client();
                c.setOrgId(orgId);
                c.setLegalName(razonSocial);
                return c;
            });

        // Actualizar contacto y sector siempre (incluso si el cliente ya existía)
        if (sector != null && !sector.trim().isEmpty()) client.setSector(sector.trim());
        if (contacto != null && contacto.contains("@")) {
            client.setEmail(extractEmail(contacto));
        } else if (contacto != null && contacto.matches(".*\\d{6,}.*")) {
            client.setPhone(contacto.replaceAll("[^0-9+\\-\\s]", "").trim());
        }
        client = clientRepo.save(client);
        result.setClienteId(client.getId().longValue());

        // 2. Crear o actualizar deal con TODOS los campos del Excel
        // Si la fila trae Nº de cotización externo, se usa como llave natural para no
        // duplicar la oportunidad cuando se vuelve a subir el mismo archivo.
        String nroCotExtKey = str(row, 7);
        Deal deal = (nroCotExtKey != null && !nroCotExtKey.trim().isEmpty())
            ? dealRepo.findFirstByOrgIdAndClient_IdAndExternalQuoteNumber(orgId, client.getId(), nroCotExtKey.trim())
                .orElseGet(Deal::new)
            : new Deal();
        deal.setOrgId(orgId);
        deal.setClient(client);

        // Título
        String detalle = str(row, 5);
        deal.setTitle(detalle != null && !detalle.trim().isEmpty() ? truncate(detalle, 200) : razonSocial);

        // Stage y status
        String estado = str(row, 13);
        String[] mapped = mapEstado(estado);
        deal.setStage(mapped[0]);
        deal.setStatus(mapped[1]);

        // Precio y moneda
        Double precioSoles = num(row, 11);
        Double precioUsd   = num(row, 12);
        if (precioSoles != null) {
            deal.setAmount(BigDecimal.valueOf(precioSoles));
            deal.setCurrency("PEN");
        } else if (precioUsd != null) {
            deal.setAmount(BigDecimal.valueOf(precioUsd));
            deal.setCurrency("USD");
        }

        // Fecha de cotización → createdAt
        LocalDateTime fechaCot = dateTime(row, 6);
        // Solo al crear: en una re-importacion no se pisa el createdAt original del deal.
        if (deal.getId() == null) {
            deal.setCreatedAt(fechaCot != null ? fechaCot : LocalDateTime.now(LIMA));
        }
        deal.setUpdatedAt(LocalDateTime.now(LIMA));

        // Fecha de aprobación → approvalDate
        java.time.LocalDate fechaAprobacion = localDate(row, 8);
        deal.setApprovalDate(fechaAprobacion);

        // Tipo de servicio (VARIABLE / FIJO)
        String tipoServicio = str(row, 1);
        if (tipoServicio != null && !tipoServicio.trim().isEmpty()) deal.setServiceType(tipoServicio.trim());

        // Nº cotización externo
        String nroCotExt = str(row, 7);
        if (nroCotExt != null && !nroCotExt.trim().isEmpty()) deal.setExternalQuoteNumber(nroCotExt.trim());

        // N° Contrato / OS / OC / TDR
        String nroContrato = str(row, 10);
        if (nroContrato != null && !nroContrato.trim().isEmpty()) deal.setContractReference(nroContrato.trim());

        // Factura
        String factura = str(row, 17);
        if (factura != null && !factura.trim().isEmpty()) deal.setInvoiceReference(factura.trim());

        // Cobro (monto cobrado)
        Double cobro = num(row, 18);
        if (cobro != null) deal.setCollectedAmount(BigDecimal.valueOf(cobro));

        // Saldo x cobrar + IGV
        Double saldo = num(row, 19);
        if (saldo != null) deal.setBalanceAmount(BigDecimal.valueOf(saldo));

        // Notas: comentarios + observaciones
        String comentarios   = str(row, 9);
        String observaciones = str(row, 14);
        // (guardados como notas pero no hay campo notes en deal; los almacenamos en title suffix si aplica)
        // Por ahora los unimos como referencia en externalQuoteNumber si está vacío
        // En realidad se exponen en el DTO directamente — futuro campo notes en deal

        boolean dealYaExistia = deal.getId() != null;
        dealRepo.save(deal);
        result.setDealId(deal.getId());
        result.setMensaje(
            (yaExiste ? "Cliente actualizado" : "Cliente creado")
            + " | Deal " + (dealYaExistia ? "actualizado" : "creado")
            + " (stage: " + deal.getStage() + ", moneda: " + (deal.getCurrency() != null ? deal.getCurrency() : "—") + ")"
        );
    }

    // ── HELPERS ─────────────────────────────────────────────────────────────

    private String[] mapEstado(String estado) {
        if (estado == null) return new String[]{"PROSPECTO", "OPEN"};
        switch (estado.trim()) {
            case "Venta Ganada":    return new String[]{"CERRADO_GANADO",  "WON"};
            case "Venta Perdida":   return new String[]{"CERRADO_PERDIDO", "LOST"};
            case "Propuesta enviada": return new String[]{"PROPUESTA",     "OPEN"};
            default:                return new String[]{"PROSPECTO",       "OPEN"};
        }
    }

    private String str(Row row, int col) {
        Cell cell = row.getCell(col, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if (cell == null) return null;
        switch (cell.getCellType()) {
            case STRING:  return cell.getStringCellValue().trim();
            case NUMERIC: return String.valueOf((long) cell.getNumericCellValue());
            case BOOLEAN: return String.valueOf(cell.getBooleanCellValue());
            default:      return null;
        }
    }

    private Double num(Row row, int col) {
        Cell cell = row.getCell(col, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if (cell == null) return null;
        if (cell.getCellType() == CellType.NUMERIC) return cell.getNumericCellValue();
        if (cell.getCellType() == CellType.STRING) return parseNumber(cell.getStringCellValue());
        return null;
    }

    /**
     * Parseo tolerante de importes: "1.234,50" (es), "1,234.50" (en), "1234,5", "S/ 1 234.00".
     * Con ambos separadores, el ultimo es el decimal. Con uno solo repetido o en grupos de 3
     * digitos ("1,234" / "1.234.567") se toma como separador de miles.
     */
    static Double parseNumber(String raw) {
        if (raw == null) return null;
        String t = raw.trim().replaceAll("[^0-9,.\\-]", "");
        if (t.isEmpty() || t.equals("-")) return null;
        boolean neg = t.startsWith("-");
        t = t.replace("-", "");
        int lastComma = t.lastIndexOf(',');
        int lastDot = t.lastIndexOf('.');
        String normalized;
        if (lastComma >= 0 && lastDot >= 0) {
            if (lastComma > lastDot) {
                normalized = t.replace(".", "").replace(',', '.');
            } else {
                normalized = t.replace(",", "");
            }
        } else if (lastComma >= 0) {
            normalized = t.matches("^\\d{1,3}(,\\d{3})+$") ? t.replace(",", "") : t.replace(',', '.');
        } else if (lastDot >= 0) {
            normalized = t.matches("^\\d{1,3}(\\.\\d{3}){2,}$") ? t.replace(".", "") : t;
        } else {
            normalized = t;
        }
        try {
            double v = Double.parseDouble(normalized);
            return neg ? -v : v;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private java.time.LocalDate localDate(Row row, int col) {
        Cell cell = row.getCell(col, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if (cell == null) return null;
        if (cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
            java.util.Date d = cell.getDateCellValue();
            return d.toInstant().atZone(LIMA).toLocalDate();
        }
        return null;
    }

    private String dateStr(Row row, int col) {
        Cell cell = row.getCell(col, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if (cell == null) return null;
        if (cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
            java.util.Date d = cell.getDateCellValue();
            return new java.text.SimpleDateFormat("dd/MM/yyyy").format(d);
        }
        return str(row, col);
    }

    private LocalDateTime dateTime(Row row, int col) {
        Cell cell = row.getCell(col, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if (cell == null) return null;
        if (cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
            java.util.Date d = cell.getDateCellValue();
            return d.toInstant().atZone(LIMA).toLocalDateTime();
        }
        return null;
    }

    private String extractEmail(String contacto) {
        if (contacto == null) return null;
        for (String part : contacto.split("[\\s,;]+")) {
            if (part.matches("^[\\w._%+\\-]+@[\\w.\\-]+\\.[a-zA-Z]{2,}$")) return part;
        }
        return contacto.trim().length() <= 150 ? contacto.trim() : null;
    }

    private String joinNotas(String... parts) {
        List<String> list = new ArrayList<>();
        for (String p : parts) if (p != null && !p.trim().isEmpty()) list.add(p.trim());
        return list.isEmpty() ? null : String.join(" | ", list);
    }

    private String truncate(String s, int max) {
        return s.length() > max ? s.substring(0, max - 3) + "..." : s;
    }

    private void addIfPresent(List<CampoIgnorado> list, String col, String val, String motivo) {
        if (val != null && !val.trim().isEmpty()) list.add(new CampoIgnorado(col, val, motivo));
    }
}
