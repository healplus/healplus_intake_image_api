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

/** Valores de {@code Media.type.coding}. */
@Entity
@Table(name = "codificacoes_tipo_imagem",
        indexes = @Index(name = "ix_codificacoes_tipo_imagem_imagem_id", columnList = "imagem_id"))
public class CodificacaoTipoImagem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "identificador")
    private Integer identificador;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "imagem_id", nullable = false)
    private ImagemClinica imagem;

    @Column(name = "sistema", length = 255)
    private String sistema;

    @Column(name = "codigo", length = 255)
    private String codigo;

    @Column(name = "exibicao", length = 255)
    private String exibicao;

    protected CodificacaoTipoImagem() {
    }

    public CodificacaoTipoImagem(String sistema, String codigo, String exibicao) {
        this.sistema = sistema;
        this.codigo = codigo;
        this.exibicao = exibicao;
    }

    void setImagem(ImagemClinica imagem) {
        this.imagem = imagem;
    }

    public String getSistema() {
        return sistema;
    }

    public String getCodigo() {
        return codigo;
    }

    public String getExibicao() {
        return exibicao;
    }
}
