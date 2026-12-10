-- Equivalente à revisão Alembic 20261116_02: isolamento por cliente, idempotência,
-- estado durável do worker e auditoria de acesso.

ALTER TABLE pacotes_fhir ADD COLUMN cliente_id VARCHAR(128) NOT NULL DEFAULT '__legacy__';
ALTER TABLE pacotes_fhir ADD COLUMN conteudo_sha256 VARCHAR(64);

-- Legados ficam segregados até uma atribuição de propriedade revisada, e o JSON
-- deixa de repetir o Base64 da imagem (mantido somente em imagens_clinicas.conteudo).
UPDATE pacotes_fhir
SET cliente_id = '__legacy__:' || identificador,
    recurso_json = CASE
        WHEN jsonb_typeof(recurso_json -> 'entry') = 'array' THEN jsonb_set(recurso_json, '{entry}', (
            SELECT COALESCE(jsonb_agg(
                CASE WHEN item -> 'resource' ->> 'resourceType' = 'Media'
                     THEN item #- '{resource,content,data}' ELSE item END
                ORDER BY position), '[]'::jsonb)
            FROM jsonb_array_elements(recurso_json -> 'entry') WITH ORDINALITY AS entries(item, position)))
        ELSE recurso_json
    END;

UPDATE entradas_pacote SET recurso_json = recurso_json #- '{content,data}'
WHERE recurso_json ->> 'resourceType' = 'Media';
UPDATE imagens_clinicas SET recurso_json = recurso_json #- '{content,data}'
WHERE recurso_json ->> 'resourceType' = 'Media';

ALTER TABLE pacotes_fhir ALTER COLUMN cliente_id DROP DEFAULT;
ALTER TABLE pacotes_fhir ADD CONSTRAINT uq_pacote_cliente_identifier
    UNIQUE (cliente_id, sistema_identificador, valor_identificador);
CREATE INDEX ix_pacotes_fhir_cliente_id ON pacotes_fhir (cliente_id);

ALTER TABLE tarefas_analise ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0;
ALTER TABLE tarefas_analise ADD COLUMN next_attempt_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE tarefas_analise ADD COLUMN lease_expires_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE tarefas_analise ADD COLUMN deadline_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE tarefas_analise ADD COLUMN last_error VARCHAR(255);

CREATE TABLE eventos_auditoria (
    identificador VARCHAR(64) PRIMARY KEY,
    cliente_id VARCHAR(128) NOT NULL,
    registrado_em TIMESTAMP WITH TIME ZONE NOT NULL,
    recurso_json JSONB NOT NULL
);
CREATE INDEX ix_eventos_auditoria_cliente_id ON eventos_auditoria (cliente_id);
