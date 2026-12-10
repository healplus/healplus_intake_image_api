package br.com.healplus.intake.shared.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Registro interno de {@code AuditEvent} sem credenciais ou payload clínico. */
@Entity
@Table(name = "eventos_auditoria")
public class EventoAuditoria {

    @Id
    @Column(name = "identificador", length = 64)
    private String identificador;

    @Column(name = "cliente_id", length = 128, nullable = false)
    private String clienteId;

    @Column(name = "registrado_em", nullable = false)
    private Instant registradoEm;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "recurso_json", nullable = false)
    private String recursoJson;

    protected EventoAuditoria() {
    }

    public EventoAuditoria(String identificador, String clienteId, Instant registradoEm, String recursoJson) {
        this.identificador = identificador;
        this.clienteId = clienteId;
        this.registradoEm = registradoEm;
        this.recursoJson = recursoJson;
    }

    public String getIdentificador() {
        return identificador;
    }

    public String getClienteId() {
        return clienteId;
    }

    public Instant getRegistradoEm() {
        return registradoEm;
    }

    public String getRecursoJson() {
        return recursoJson;
    }
}
