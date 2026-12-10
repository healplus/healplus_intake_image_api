package br.com.healplus.intake.avaliacao.entity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Bundle FHIR collection persistido e submetido para análise de imagens. */
@Entity
@Table(name = "pacotes_fhir", uniqueConstraints = @UniqueConstraint(name = "uq_pacote_cliente_identifier",
        columnNames = {"cliente_id", "sistema_identificador", "valor_identificador"}))
public class PacoteFhir {

    @Id
    @Column(name = "identificador", length = 64)
    private String identificador;

    @Column(name = "cliente_id", length = 128, nullable = false)
    private String clienteId;

    @Column(name = "conteudo_sha256", length = 64)
    private String conteudoSha256;

    @Column(name = "sistema_identificador", length = 255)
    private String sistemaIdentificador;

    @Column(name = "valor_identificador", length = 255)
    private String valorIdentificador;

    @Column(name = "instante")
    private Instant instante;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "recurso_json", nullable = false)
    private String recursoJson;

    @Column(name = "id_versao", nullable = false)
    private int idVersao = 1;

    @Column(name = "atualizado_em", nullable = false)
    private Instant atualizadoEm = Instant.now();

    @OneToMany(mappedBy = "pacote", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ImagemClinica> imagens = new ArrayList<>();

    @OneToMany(mappedBy = "pacote", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("indiceEntrada")
    private List<EntradaPacote> entradas = new ArrayList<>();

    @OneToOne(mappedBy = "pacote", cascade = CascadeType.ALL, orphanRemoval = true)
    private TarefaAnalise tarefa;

    protected PacoteFhir() {
    }

    public PacoteFhir(String identificador, String clienteId) {
        this.identificador = identificador;
        this.clienteId = clienteId;
    }

    public void adicionarImagem(ImagemClinica imagem) {
        imagem.setPacote(this);
        imagens.add(imagem);
    }

    public void adicionarEntrada(EntradaPacote entrada) {
        entrada.setPacote(this);
        entradas.add(entrada);
    }

    public void definirTarefa(TarefaAnalise tarefa) {
        tarefa.setPacote(this);
        this.tarefa = tarefa;
    }

    public String getIdentificador() {
        return identificador;
    }

    public String getClienteId() {
        return clienteId;
    }

    public String getConteudoSha256() {
        return conteudoSha256;
    }

    public void setConteudoSha256(String conteudoSha256) {
        this.conteudoSha256 = conteudoSha256;
    }

    public String getSistemaIdentificador() {
        return sistemaIdentificador;
    }

    public void setSistemaIdentificador(String sistemaIdentificador) {
        this.sistemaIdentificador = sistemaIdentificador;
    }

    public String getValorIdentificador() {
        return valorIdentificador;
    }

    public void setValorIdentificador(String valorIdentificador) {
        this.valorIdentificador = valorIdentificador;
    }

    public Instant getInstante() {
        return instante;
    }

    public void setInstante(Instant instante) {
        this.instante = instante;
    }

    public String getRecursoJson() {
        return recursoJson;
    }

    public void setRecursoJson(String recursoJson) {
        this.recursoJson = recursoJson;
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

    public List<ImagemClinica> getImagens() {
        return imagens;
    }

    public List<EntradaPacote> getEntradas() {
        return entradas;
    }

    public TarefaAnalise getTarefa() {
        return tarefa;
    }
}
