package com.vcm.crm.service;

import com.vcm.crm.entity.Alert;
import com.vcm.crm.entity.Reminder;
import com.vcm.crm.dto.ReminderRequest;
import com.vcm.crm.repository.AlertRepository;
import com.vcm.crm.repository.ReminderRepository;
import com.vcm.crm.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.NoSuchElementException;

@Service
@RequiredArgsConstructor
public class ReminderService {
    
    private static final Logger log = LoggerFactory.getLogger(ReminderService.class);
    private static final ZoneId LIMA = ZoneId.of("America/Lima");

    private final ReminderRepository reminderRepository;
    private final AlertRepository alertRepository;
    private final CurrentUser currentUser;

    // NOTA (requiere decision/migracion): la tabla reminders no tiene org_id ni user_id, asi que
    // los recordatorios son visibles/editables por cualquier usuario autenticado de cualquier
    // organizacion. No se puede acotar sin agregar columnas (no permitido en este cambio).
    //
    // NOTA (scheduler): no se agrego un @Scheduled que dispare recordatorios vencidos porque un
    // job sin sesion no sabe a que usuario/organizacion destinar la Alert (el recordatorio no
    // tiene dueno). Ver processDueReminders(Integer) abajo: queda listo para engancharse cuando
    // el recordatorio tenga dueno.

    private Reminder require(Integer id) {
        return reminderRepository.findById(id)
            .orElseThrow(() -> new NoSuchElementException("Recordatorio no encontrado: " + id));
    }

    private static void validate(ReminderRequest request, boolean creating) {
        if (request == null) throw new IllegalArgumentException("Solicitud vacía.");
        if (creating) {
            if (request.getTitle() == null || request.getTitle().trim().isEmpty()) {
                throw new IllegalArgumentException("El título es obligatorio.");
            }
            if (request.getDueAt() == null) {
                throw new IllegalArgumentException("La fecha (dueAt) es obligatoria.");
            }
        }
        if (request.getTitle() != null && request.getTitle().length() > 255) {
            throw new IllegalArgumentException("El título supera 255 caracteres.");
        }
        if (request.getDescription() != null && request.getDescription().length() > 5000) {
            throw new IllegalArgumentException("La descripción supera 5000 caracteres.");
        }
    }

    public Page<Reminder> listReminders(Boolean onlyActive, int page, int size) {
        if (page < 0) page = 0;
        if (size < 1) size = 10;
        if (size > 100) size = 100;
        PageRequest pageable = PageRequest.of(page, size);
        if (onlyActive != null && onlyActive) {
            return reminderRepository.findByIsActive(true, pageable);
        }
        return reminderRepository.findAll(pageable);
    }
    
    @Transactional
    public Reminder createReminder(ReminderRequest request) {
        validate(request, true);
        Reminder reminder = new Reminder();
        reminder.setTitle(request.getTitle());
        reminder.setDescription(request.getDescription());
        reminder.setDueAt(request.getDueAt());
        reminder.setRepeatEvery(request.getRepeatEvery() != null ? request.getRepeatEvery() : Reminder.RepeatEvery.NONE);
        reminder.setChannel(request.getChannel() != null ? request.getChannel() : Reminder.Channel.INAPP);
        reminder.setEntityType(request.getEntityType() != null ? request.getEntityType() : Reminder.EntityType.OTHER);
        reminder.setEntityId(request.getEntityId());
        reminder.setIsActive(request.getIsActive() != null ? request.getIsActive() : true);
        reminder.setNextRunAt(request.getDueAt());
        
        return reminderRepository.save(reminder);
    }
    
    @Transactional
    public Reminder updateReminder(Integer id, ReminderRequest request) {
        validate(request, false);
        Reminder reminder = require(id);
        
        if (request.getTitle() != null) reminder.setTitle(request.getTitle());
        if (request.getDescription() != null) reminder.setDescription(request.getDescription());
        if (request.getDueAt() != null) {
            reminder.setDueAt(request.getDueAt());
            reminder.setNextRunAt(request.getDueAt());
        }
        if (request.getRepeatEvery() != null) reminder.setRepeatEvery(request.getRepeatEvery());
        if (request.getChannel() != null) reminder.setChannel(request.getChannel());
        if (request.getEntityType() != null) reminder.setEntityType(request.getEntityType());
        if (request.getEntityId() != null) reminder.setEntityId(request.getEntityId());
        if (request.getIsActive() != null) reminder.setIsActive(request.getIsActive());
        
        return reminderRepository.save(reminder);
    }
    
    @Transactional
    public Reminder toggleReminder(Integer id, Boolean isActive) {
        if (isActive == null) throw new IllegalArgumentException("isActive es obligatorio.");
        Reminder reminder = require(id);
        reminder.setIsActive(isActive);
        return reminderRepository.save(reminder);
    }
    
    @Transactional
    public void deleteReminder(Integer id) {
        reminderRepository.delete(require(id));
    }
    
    /** Dispara el recordatorio a nombre del usuario autenticado (crea una Alert in-app para el). */
    @Transactional
    public void triggerReminder(Integer id) {
        Reminder reminder = require(id);
        if (!Boolean.TRUE.equals(reminder.getIsActive())) {
            throw new IllegalStateException("El recordatorio está inactivo.");
        }
        fire(reminder, currentUser.userId());
    }

    /**
     * Dispara todos los recordatorios activos vencidos hacia un usuario. NO esta programado
     * (@Scheduled) a proposito: ver nota arriba. Listo para usarse cuando exista dueno.
     */
    @Transactional
    public int processDueReminders(Integer userId) {
        LocalDateTime now = LocalDateTime.now(LIMA);
        int fired = 0;
        for (Reminder r : reminderRepository.findByIsActiveTrueAndNextRunAtLessThanEqual(now)) {
            fire(r, userId);
            fired++;
        }
        return fired;
    }

    private void fire(Reminder reminder, Integer userId) {
        LocalDateTime now = LocalDateTime.now(LIMA);

        Alert alert = new Alert();
        alert.setTitle(reminder.getTitle());
        alert.setMessage(reminder.getDescription() != null && !reminder.getDescription().trim().isEmpty()
                ? reminder.getDescription() : reminder.getTitle());
        alert.setDescripcion(reminder.getDescription());
        alert.setUserId(userId);
        alert.setActivo(true);
        alert.setProximaEjecucion(now);
        alert.setRepeticion("No se repite");
        alert.setCanal("En la app");
        alert.setEntidadTipo(reminder.getEntityType() != null ? reminder.getEntityType().name() : null);
        alert.setEntidadId(reminder.getEntityId());
        alertRepository.save(alert);
        log.info("[Reminder] Disparado recordatorio id={} -> alerta para usuario {}", reminder.getId(), userId);

        if (reminder.getRepeatEvery() == null || reminder.getRepeatEvery() == Reminder.RepeatEvery.NONE) {
            reminder.setIsActive(false);
        } else {
            LocalDateTime base = reminder.getNextRunAt() != null ? reminder.getNextRunAt() : reminder.getDueAt();
            reminder.setNextRunAt(calculateNextRun(base, reminder.getRepeatEvery(), now));
        }
        reminderRepository.save(reminder);
    }

    /** Siguiente ejecucion estrictamente posterior a "now" (si estaba atrasado, se salta lo perdido). */
    private LocalDateTime calculateNextRun(LocalDateTime current, Reminder.RepeatEvery repeat, LocalDateTime now) {
        LocalDateTime next = current != null ? current : now;
        int guard = 0;
        do {
            switch (repeat) {
                case DAILY:   next = next.plusDays(1);   break;
                case WEEKLY:  next = next.plusWeeks(1);  break;
                case MONTHLY: next = next.plusMonths(1); break;
                default:      return next;
            }
        } while (!next.isAfter(now) && ++guard < 5000);
        if (!next.isAfter(now)) {
            // Salvaguarda ante un nextRunAt absurdamente antiguo: reprogramar desde ahora.
            switch (repeat) {
                case DAILY:   return now.plusDays(1);
                case WEEKLY:  return now.plusWeeks(1);
                default:      return now.plusMonths(1);
            }
        }
        return next;
    }
}
