package br.com.healplus.intake.shared.audit;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Grava o {@code AuditEvent} de acesso numa transação independente da operação. */
@Service
public class AccessAuditService {

    private final EventoAuditoriaRepository repository;

    public AccessAuditService(EventoAuditoriaRepository repository) {
        this.repository = repository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(EventoAuditoria event) {
        repository.saveAndFlush(event);
    }
}
