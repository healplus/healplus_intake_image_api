# ADR-001: HAPI FHIR como modelo, Spring MVC como servidor

## Status

Aceita

## Contexto

A versão Python usava FastAPI com modelos Pydantic próprios para os recursos
FHIR. A versão Java precisava de um modelo R4 completo e de um servidor HTTP no
mesmo estilo do `rnds-connector` (Spring MVC convencional).

O HAPI FHIR oferece dois caminhos: só as estruturas e o parser
(`hapi-fhir-structures-r4`), ou o `RestfulServer` completo (`hapi-fhir-server`).

## Decisão

Usar o HAPI apenas como modelo, parser e serializador R4. Manter o servidor HTTP
em Spring MVC, com controllers finos e regras em services e validators.

## Consequências

- O contrato HTTP da versão Python é reproduzido exatamente: rota
  `$avaliar-feridas`, `202`/`200`/`409`, `Content-Location`, `Retry-After`,
  negociação `application/fhir+json` ou `application/json` e erros como
  `OperationOutcome`. O `RestfulServer` imporia as próprias convenções de
  operação assíncrona, busca e erro.
- Filtros e interceptors do Spring cuidam de limites, autenticação e auditoria,
  como no `rnds-connector`.
- Swagger/OpenAPI continua gerado pelo springdoc a partir dos controllers.
- A validação de perfis é código (`AvaliacaoFeridaValidator`), não o validador
  de StructureDefinition do HAPI. Isso mantém as mensagens da versão Python.
  A validação com o validador oficial HL7 continua pendente, como antes.
