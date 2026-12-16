package com.vcm.crm.service.impl;

import com.vcm.crm.entity.Alert;
import com.vcm.crm.repository.AlertRepository;
import com.vcm.crm.security.CurrentUser;
import com.vcm.crm.service.AlertService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.NoSuchElementException;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class AlertServiceImpl implements AlertService {

    private final AlertRepository alertRepository;

    private final CurrentUser currentUser;

    public AlertServiceImpl(AlertRepository alertRepository, CurrentUser currentUser) {
        this.alertRepository = alertRepository;
        this.currentUser = currentUser;
    }

    /**
     * Alert solo tiene user_id (no org_id): la pertenencia se verifica por usuario.
     * Una alerta ajena (o sin dueno) se reporta como inexistente (404), sin filtrar su existencia.
     */
    private Alert requireOwned(Long id) {
        Alert alert = alertRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Alerta no encontrada con id " + id));
        Integer me = currentUser.userId();
        if (alert.getUserId() == null || !alert.getUserId().equals(me)) {
            throw new NoSuchElementException("Alerta no encontrada con id " + id);
        }
        return alert;
    }

    @Override
    public Page<Alert> listAlerts(Boolean activo, Boolean leido, Integer userId, Pageable pageable) {
        // El userId del cliente se ignora: siempre las alertas del usuario autenticado.
        return alertRepository.findWithFilters(activo, leido, currentUser.userId(), pageable);
    }

    @Override
    public Page<Alert> listUnread(Pageable pageable) {
        return alertRepository.findWithFilters(null, false, currentUser.userId(), pageable);
    }

    @Override
    public Page<Alert> listUserAlerts(Integer userId, Pageable pageable) {
        return alertRepository.findByUserId(currentUser.userId(), pageable);
    }

    @Override
    public List<Alert> findPending(LocalDateTime now) {
        // Sin paginar y para todos los usuarios: solo para uso interno (jobs), no expuesto por HTTP.
        return alertRepository.findPendingAlerts(now);
    }

    @Override
    public Page<Alert> findPending(LocalDateTime now, Pageable pageable) {
        return alertRepository.findPendingAlertsByUser(currentUser.userId(), now, pageable);
    }

    @Override
    public long countPendingByUser(Integer userId, LocalDateTime now) {
        return alertRepository.countPendingByUser(currentUser.userId(), now);
    }

    @Override
    public Alert getById(Long id) {
        return requireOwned(id);
    }

    @Override
    @Transactional
    public Alert create(Alert alert) {
        if (alert.getTitle() == null || alert.getTitle().trim().isEmpty()) {
            throw new IllegalArgumentException("El título es obligatorio.");
        }
        if (alert.getMessage() == null || alert.getMessage().trim().isEmpty()) {
            alert.setMessage(alert.getTitle());
        }
        alert.setId(null);
        // El dueno siempre es el usuario autenticado (el userId del body se ignora).
        alert.setUserId(currentUser.userId());
        alert.setReadAt(null);
        if (alert.getActivo() == null) {
            alert.setActivo(true);
        }
        if (alert.getCreatedAt() == null) {
            alert.setCreatedAt(LocalDateTime.now());
        }
        return alertRepository.save(alert);
    }

    @Override
    @Transactional
    public Alert update(Long id, Alert alert) {
        Alert existing = requireOwned(id);
        if (alert.getTitle() == null || alert.getTitle().trim().isEmpty()) {
            throw new IllegalArgumentException("El título es obligatorio.");
        }

        // Actualiza solo lo que necesites (el dueno no se puede reasignar)
        existing.setTitle(alert.getTitle());
        existing.setMessage(alert.getMessage() != null ? alert.getMessage() : existing.getMessage());
        existing.setActivo(alert.getActivo());
        existing.setProximaEjecucion(alert.getProximaEjecucion());
        existing.setRepeticion(alert.getRepeticion());
        existing.setCanal(alert.getCanal());
        existing.setEntidadTipo(alert.getEntidadTipo());
        existing.setEntidadId(alert.getEntidadId());
        existing.setUpdatedAt(LocalDateTime.now());

        return alertRepository.save(existing);
    }

    @Override
    @Transactional
    public Alert markAsRead(Long id) {
        Alert alert = requireOwned(id);
        if (alert.getReadAt() == null) {
            alert.setReadAt(LocalDateTime.now());
        }
        alert.setUpdatedAt(LocalDateTime.now());
        return alertRepository.save(alert);
    }

    @Override
    @Transactional
    public void delete(Long id) {
        alertRepository.delete(requireOwned(id));
    }
}
