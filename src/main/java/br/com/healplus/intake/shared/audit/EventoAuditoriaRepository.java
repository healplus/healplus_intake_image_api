package br.com.healplus.intake.shared.audit;

import org.springframework.data.jpa.repository.JpaRepository;

public interface EventoAuditoriaRepository extends JpaRepository<EventoAuditoria, String> {
}
