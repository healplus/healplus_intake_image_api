package br.com.healplus.intake.avaliacao.entity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Lob;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Recurso FHIR Media contido em um Bundle de entrada. O JPEG em Base64 fica
 * somente em {@code conteudo}; o JSON persistido não repete {@code content.data}.
 */
@Entity
@Table(name = "imagens_clinicas", indexes = @Index(name = "ix_imagens_clinicas_pacote_id", columnList = "pacote_id"))
public class ImagemClinica {

    @Id
    @Column(name = "identificador", length = 64)
    private String identificador;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "pacote_id", nullable = false)
    private PacoteFhir pacote;

    @Column(name = "url_completa", length = 512)
    private String urlCompleta;

    @Column(name = "estado", length = 32, nullable = false)
    private String estado;

    @Column(name = "referencia_sujeito", length = 512, nullable = false)
    private String referenciaSujeito;

    @Column(name = "referencia_atendimento", length = 512)
    private String referenciaAtendimento;

    @Column(name = "criado_em")
    private Instant criadoEm;

    @Column(name = "tipo_conteudo", length = 255, nullable = false)
    private String tipoConteudo;

    @JdbcTypeCode(SqlTypes.LONG32VARCHAR)
    @Column(name = "conteudo", nullable = false)
    private String conteudo;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "recurso_json", nullable = false)
    private String recursoJson;

    @Column(name = "id_versao", nullable = false)
    private int idVersao = 1;

    @Column(name = "atualizado_em", nullable = false)
    private Instant atualizadoEm = Instant.now();

    @OneToMany(mappedBy = "imagem", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<CodificacaoTipoImagem> codificacoesTipo = new ArrayList<>();

    protected ImagemClinica() {
    }

    public ImagemClinica(String identificador, String estado, String referenciaSujeito, String tipoConteudo,
            String conteudo, String recursoJson) {
        this.identificador = identificador;
        this.estado = estado;
        this.referenciaSujeito = referenciaSujeito;
        this.tipoConteudo = tipoConteudo;
        this.conteudo = conteudo;
        this.recursoJson = recursoJson;
    }

    public void adicionarCodificacao(CodificacaoTipoImagem codificacao) {
        codificacao.setImagem(this);
        codificacoesTipo.add(codificacao);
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

    public String getUrlCompleta() {
        return urlCompleta;
    }

    public void setUrlCompleta(String urlCompleta) {
        this.urlCompleta = urlCompleta;
    }

    public String getEstado() {
        return estado;
    }

    public String getReferenciaSujeito() {
        return referenciaSujeito;
    }

    public String getReferenciaAtendimento() {
        return referenciaAtendimento;
    }

    public void setReferenciaAtendimento(String referenciaAtendimento) {
        this.referenciaAtendimento = referenciaAtendimento;
    }

    public Instant getCriadoEm() {
        return criadoEm;
    }

    public void setCriadoEm(Instant criadoEm) {
        this.criadoEm = criadoEm;
    }

    public String getTipoConteudo() {
        return tipoConteudo;
    }

    public String getConteudo() {
        return conteudo;
    }

    public String getRecursoJson() {
        return recursoJson;
    }

    public int getIdVersao() {
        return idVersao;
    }

    public Instant getAtualizadoEm() {
        return atualizadoEm;
    }

    public void setAtualizadoEm(Instant atualizadoEm) {
        this.atualizadoEm = atualizadoEm;
    }

    public List<CodificacaoTipoImagem> getCodificacoesTipo() {
        return codificacoesTipo;
    }
}
