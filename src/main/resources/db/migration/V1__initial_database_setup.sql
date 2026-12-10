-- Equivalente à revisão Alembic 20261021_01: schema inicial do intake clínico HealPlus.

CREATE TABLE pacotes_fhir (
    identificador VARCHAR(64) PRIMARY KEY,
    sistema_identificador VARCHAR(255),
    valor_identificador VARCHAR(255),
    instante TIMESTAMP WITH TIME ZONE,
    recurso_json JSONB NOT NULL,
    id_versao INTEGER NOT NULL DEFAULT 1,
    atualizado_em TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE entradas_pacote (
    identificador SERIAL PRIMARY KEY,
    pacote_id VARCHAR(64) NOT NULL REFERENCES pacotes_fhir (identificador),
    indice_entrada INTEGER NOT NULL,
    url_completa VARCHAR(512) NOT NULL,
    tipo_recurso VARCHAR(64) NOT NULL,
    recurso_id VARCHAR(64),
    recurso_json JSONB NOT NULL,
    CONSTRAINT uq_entradas_pacote_indice UNIQUE (pacote_id, indice_entrada),
    CONSTRAINT uq_entradas_pacote_url UNIQUE (pacote_id, url_completa)
);
CREATE INDEX ix_entradas_pacote_pacote_id ON entradas_pacote (pacote_id);

CREATE TABLE imagens_clinicas (
    identificador VARCHAR(64) PRIMARY KEY,
    pacote_id VARCHAR(64) NOT NULL REFERENCES pacotes_fhir (identificador),
    url_completa VARCHAR(512),
    estado VARCHAR(32) NOT NULL,
    referencia_sujeito VARCHAR(512) NOT NULL,
    referencia_atendimento VARCHAR(512),
    criado_em TIMESTAMP WITH TIME ZONE,
    tipo_conteudo VARCHAR(255) NOT NULL,
    conteudo TEXT NOT NULL,
    recurso_json JSONB NOT NULL,
    id_versao INTEGER NOT NULL DEFAULT 1,
    atualizado_em TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX ix_imagens_clinicas_pacote_id ON imagens_clinicas (pacote_id);

CREATE TABLE codificacoes_tipo_imagem (
    identificador SERIAL PRIMARY KEY,
    imagem_id VARCHAR(64) NOT NULL REFERENCES imagens_clinicas (identificador),
    sistema VARCHAR(255),
    codigo VARCHAR(255),
    exibicao VARCHAR(255)
);
CREATE INDEX ix_codificacoes_tipo_imagem_imagem_id ON codificacoes_tipo_imagem (imagem_id);

CREATE TABLE tarefas_analise (
    identificador VARCHAR(64) PRIMARY KEY,
    pacote_id VARCHAR(64) NOT NULL UNIQUE REFERENCES pacotes_fhir (identificador),
    estado VARCHAR(32) NOT NULL,
    referencia_sujeito VARCHAR(512),
    recurso_json JSONB NOT NULL,
    id_versao INTEGER NOT NULL DEFAULT 1,
    criado_em TIMESTAMP WITH TIME ZONE NOT NULL,
    atualizado_em TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX ix_tarefas_analise_estado ON tarefas_analise (estado);
