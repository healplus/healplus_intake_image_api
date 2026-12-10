package br.com.healplus.intake.avaliacao.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Task FHIR que representa a análise assíncrona. As colunas de fila (attempts,
 * lease, prazo) mantêm os nomes em inglês do schema original.
 */
@Entity
@Table(name = "tarefas_analise", indexes = @Index(name = "ix_tarefas_analise_estado", columnList = "estado"))
public class TarefaAnalise {

    @Id
    @Column(name = "identificador", length = 64)
    private String identificador;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "pacote_id", nullable = false, unique = true)
    private PacoteFhir pacote;

    @Column(name = "estado", length = 32, nullable = false)
    private String estado;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    @Column(name = "lease_expires_at")
    private Instant leaseExpiresAt;

    @Column(name = "deadline_at")
    private Instant deadlineAt;

    @Column(name = "last_error", length = 255)
    private String lastError;

    @Column(name = "referencia_sujeito", length = 512)
    private String referenciaSujeito;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "recurso_json", nullable = false)
    private String recursoJson;

    @Column(name = "id_versao", nullable = false)
    private int idVersao = 1;

    @Column(name = "criado_em", nullable = false)
    private Instant criadoEm;

    @Column(name = "atualizado_em", nullable = false)
    private Instant atualizadoEm = Instant.now();

    protected TarefaAnalise() {
    }

    public TarefaAnalise(String identificador, String estado, String recursoJson, Instant criadoEm) {
        this.identificador = identificador;
        this.estado = estado;
        this.recursoJson = recursoJson;
        this.criadoEm = criadoEm;
        this.atualizadoEm = criadoEm;
    }

    public String getIdentificador() {
        return identificador;
    }

    public PacoteFhir getPacote() {
        return pacote;
    }

    void setPacote(PacoteFhir pacote) {
        this.pacote = pacote;
    }

    public String getEstado() {
        return estado;
    }

    public int getAttempts() {
        return attempts;
    }

    public void setAttempts(int attempts) {
        this.attempts = attempts;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public Instant getLeaseExpiresAt() {
        return leaseExpiresAt;
    }

    public void setLeaseExpiresAt(Instant leaseExpiresAt) {
        this.leaseExpiresAt = leaseExpiresAt;
    }

    public Instant getDeadlineAt() {
        return deadlineAt;
    }

    public void setDeadlineAt(Instant deadlineAt) {
        this.deadlineAt = deadlineAt;
    }

    public String getLastError() {
        return lastError;
    }

    public String getReferenciaSujeito() {
        return referenciaSujeito;
    }

    public void setReferenciaSujeito(String referenciaSujeito) {
        this.referenciaSujeito = referenciaSujeito;
    }

    public String getRecursoJson() {
        return recursoJson;
    }

    public int getIdVersao() {
        return idVersao;
    }

    public Instant getCriadoEm() {
        return criadoEm;
    }

    public Instant getAtualizadoEm() {
        return atualizadoEm;
    }
}
