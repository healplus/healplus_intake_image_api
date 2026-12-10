package br.com.healplus.intake.avaliacao.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Entrada de Bundle persistida de forma estruturada. */
@Entity
@Table(name = "entradas_pacote",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_entradas_pacote_indice", columnNames = {"pacote_id", "indice_entrada"}),
                @UniqueConstraint(name = "uq_entradas_pacote_url", columnNames = {"pacote_id", "url_completa"})},
        indexes = @Index(name = "ix_entradas_pacote_pacote_id", columnList = "pacote_id"))
public class EntradaPacote {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "identificador")
    private Integer identificador;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "pacote_id", nullable = false)
    private PacoteFhir pacote;

    @Column(name = "indice_entrada", nullable = false)
    private int indiceEntrada;

    @Column(name = "url_completa", length = 512, nullable = false)
    private String urlCompleta;

    @Column(name = "tipo_recurso", length = 64, nullable = false)
    private String tipoRecurso;

    @Column(name = "recurso_id", length = 64)
    private String recursoId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "recurso_json", nullable = false)
    private String recursoJson;

    protected EntradaPacote() {
    }

    public EntradaPacote(int indiceEntrada, String urlCompleta, String tipoRecurso, String recursoId,
            String recursoJson) {
        this.indiceEntrada = indiceEntrada;
        this.urlCompleta = urlCompleta;
        this.tipoRecurso = tipoRecurso;
        this.recursoId = recursoId;
        this.recursoJson = recursoJson;
    }

    public Integer getIdentificador() {
        return identificador;
    }

    public PacoteFhir getPacote() {
        return pacote;
    }

    public void setPacote(PacoteFhir pacote) {
        this.pacote = pacote;
    }

    public int getIndiceEntrada() {
        return indiceEntrada;
    }

    public String getUrlCompleta() {
        return urlCompleta;
    }

    public String getTipoRecurso() {
        return tipoRecurso;
    }

    public String getRecursoId() {
        return recursoId;
    }

    public String getRecursoJson() {
        return recursoJson;
    }
}
