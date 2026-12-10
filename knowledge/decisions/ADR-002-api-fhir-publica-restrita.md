# ADR-002: Superfície FHIR pública e restrita

## Status

Aceita

## Contexto

O `rnds-connector` proíbe expor uma API FHIR genérica sem decisão explícita.
Esta API, por herança da versão Python, é FHIR na entrada e na saída.

## Decisão

Expor somente:

- a operação `POST /api/fhir/r4/$avaliar-feridas`;
- leituras por id dos tipos produzidos pela operação (`Task`, `Bundle`, `Media`,
  `Patient`, `Practitioner`, `Encounter`, `Condition`, `Observation`, `Device`,
  `Provenance`), restritas ao cliente autenticado que submeteu a avaliação;
- recursos de conformidade públicos (`metadata`, `OperationDefinition`,
  `StructureDefinition`, `CodeSystem`, `ValueSet`).

Não há busca, criação, atualização ou exclusão genéricas.

## Consequências

- Todo erro é `OperationOutcome`, não `ProblemDetail`.
- Novos tipos ou interações exigem uma nova ADR.
