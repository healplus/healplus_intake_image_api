# Instruções para agentes de IA

## Papel do projeto

API FHIR R4 que recebe avaliações de feridas com fotografias JPEG, valida
integridade e privacidade das imagens, persiste o pacote clínico e analisa a
qualidade técnica das fotos em um worker assíncrono.

Antes de alterar código, leia:

- `README.md`
- `FHIR_CLINICAL_REQUIREMENTS_MAPPING.md`
- `docs/quality-pipeline.md`
- `knowledge/decisions/`
- `knowledge/divergencias-da-versao-python.md`

## Regras de implementação

- Pacote base `br.com.healplus.intake`, organizado por domínio: `avaliacao`,
  `qualidade`, `conformidade` e `shared`.
- Java 21, Spring Boot 4, Spring MVC, Spring Data JPA, Flyway e PostgreSQL.
- Tabelas e colunas em português, iguais às da versão Python; colunas da fila em
  inglês (`attempts`, `lease_expires_at`, ...), também como no original.
- JSON FHIR persistido em colunas `jsonb`; o Base64 das imagens fica só em
  `imagens_clinicas.conteudo`.
- Regras clínicas e de validação ficam em `AvaliacaoFeridaValidator` e services,
  nunca nos controllers.
- Versões de perfil e terminologia (`1.1.0`) e de software (`0.2.0`) ficam em
  `FhirConstants` e `HealplusProperties`.
- Toda decisão arquitetural relevante vira ADR em `knowledge/decisions/`.

## Fluxo esperado

1. Filtro de limites (413) e auditoria de acesso (falha fechada com 503).
2. Autenticação Bearer por cliente (401/403/503).
3. Validação de mídia (415), `Prefer` (400), `Accept` (406) e do perfil (422).
4. Idempotência por `Bundle.identifier` e SHA-256 do conteúdo (202/200/409).
5. Persistência atômica do pacote, imagens, Task e auditoria de criação.
6. Worker reivindica a Task com lease, analisa e grava `Observation`, `Device`
   e `Provenance`, ou registra falha com recuo exponencial.

## Cuidados

- Use as entidades e as migrações existentes como referência. Alterações no
  esquema entram em uma nova revisão Flyway (`V3__...`).
- Use `FhirJson.allOfType` para percorrer os recursos aninhados de um Bundle
  e `FhirHttp.write` para manter a precisão das leituras HTTP condicionais.
- Use somente dados sintéticos em testes e exemplos. Preserve a exclusão de
  imagens, tokens e mensagens arbitrárias de exceção da auditoria e dos logs.
- Registre diferenças de comportamento em `knowledge/divergencias-da-versao-python.md`.

- Não versionar `.env`, segredos ou tokens.
- Não inventar códigos oficiais; a terminologia HealPlus é experimental.
- Manter os testes portados da versão Python passando (`./mvnw test`). O grupo
  `postgres` (`./mvnw test -Ppostgres`) exige Docker.
