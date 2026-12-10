# API HealPlus de qualidade de imagem e avaliação de feridas FHIR R4 (Java)

Transpilação para Java 21 e Spring Boot da [API Python](https://github.com/healplus/healplus_intake_image_api/tree/ea2e9eb58c6ad9bad0578fc103288c8a28a10887).
O contrato HTTP, as regras de validação, a fila de análise e o esquema do banco
são os mesmos. Clientes da versão Python podem apontar para esta versão sem mudar
payloads, cabeçalhos ou tokens. As exceções estão nas
[divergências](knowledge/divergencias-da-versao-python.md). Por exemplo, o reenvio
de uma submissão recebida pela versão Python responde `409`, e elementos JSON fora
do modelo R4 são descartados.

A API recebe avaliações clínicas com fotografias JPEG, valida a integridade das
imagens e cria uma `Task` para análise técnica assíncrona. Um worker consome a
fila persistida no banco e publica resultados `Observation`. Cada resultado traz
métricas, limiares, motivos de ressalva ou rejeição e orientações em português.

O algoritmo v0 é experimental. Mede nitidez, exposição e resolução. Ainda não
detecta cartão de escala ou cor, não calibra cores, não mede ITA e não valida
condições clínicas de captura; esses critérios aparecem como não avaliados.
Os limiares servem à demonstração com dados sintéticos e precisam de validação
com a equipe clínica.

## Stack

| Python (original) | Java (esta versão) |
|---|---|
| FastAPI | Spring MVC (Spring Boot 4) |
| Pydantic (modelos FHIR e validação) | HAPI FHIR 8 (`hapi-fhir-structures-r4`) + `AvaliacaoFeridaValidator` |
| SQLAlchemy + Alembic | Spring Data JPA (Hibernate) + Flyway |
| Pillow | `javax.imageio` + `java.awt.color` (ICC) |
| `pydantic-settings` / `.env` | `@ConfigurationProperties` + o mesmo `.env` |
| pytest | JUnit 5 + MockMvc + H2 (e Testcontainers opcional) |

O HAPI FHIR é usado como biblioteca de modelo, parser e serializador R4. O servidor
HTTP é Spring MVC convencional, no mesmo estilo do `rnds-connector`.
[ADR-001](knowledge/decisions/ADR-001-hapi-como-modelo-spring-mvc-como-servidor.md)
registra o motivo.

## Executar localmente

Requer JDK 21 e Docker (para o PostgreSQL). O Maven vem pelo wrapper `mvnw`.
Use `.\mvnw.cmd` no PowerShell ou `./mvnw` em Linux/macOS.

```powershell
Copy-Item .env.example .env
```

Preencha `DATABASE_URL`, `POSTGRES_PASSWORD` e `API_CLIENT_TOKENS` no `.env`.
`DATABASE_URL` aceita o formato SQLAlchemy da versão Python
(`postgresql+psycopg://usuario:senha@host:5432/banco`); ele é convertido para
`spring.datasource.*`. Uma `spring.datasource.url` explícita tem precedência.
`API_CLIENT_TOKENS` é um objeto JSON `cliente: segredo`, e cada segredo precisa
ter pelo menos 32 caracteres:

```dotenv
API_CLIENT_TOKENS={"cliente-demonstracao":"SUBSTITUA_POR_UM_SEGREDO_ALEATORIO_COM_32_OU_MAIS_CARACTERES"}
```

Suba o banco e a API. O Flyway aplica as migrações na inicialização:

```powershell
docker compose up -d --wait
.\mvnw.cmd spring-boot:run
```

Em outro terminal, com o mesmo `.env`, execute o worker, que é um processo separado
e sem servidor HTTP:

```powershell
.\mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=worker
```

Para consumir no máximo uma tarefa e encerrar (equivalente a `--once`):

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--spring.main.web-application-type=none --healplus.worker.once=true"
```

A API fica em `http://127.0.0.1:8000` (porta via `PORT`). O Swagger fica em
`/docs` e o OpenAPI em `/openapi.json`. A submissão só persiste a tarefa; o worker
precisa estar ativo para a análise terminar.

### Banco já migrado pelo Alembic

As migrações `V1` e `V2` do Flyway reproduzem as revisões Alembic
`20261021_01` e `20261116_02`. Um banco já criado pela versão Python não tem
a tabela `flyway_schema_history`. Faça backup e marque-o como já migrado. Use
`baseline-version=2` se o Alembic estiver em `20261116_02`, ou `1` se estiver
em `20261021_01`; nesse caso o Flyway aplica a `V2` em seguida:

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--spring.flyway.baseline-on-migrate=true --spring.flyway.baseline-version=2"
```

Os pacotes anteriores ficam sob o proprietário reservado `__legacy__:<id>`, como
na versão Python. O prefixo reservado não pode ser usado em `API_CLIENT_TOKENS`.

## Testes

```powershell
.\mvnw.cmd test
```

A suíte padrão usa H2 em memória (modo PostgreSQL) com esquema gerado pelo
Hibernate. Ela porta os testes Python de intake, validação de imagem, segurança,
limites, auditoria, worker e conformidade. O fluxo completo sobre PostgreSQL real
com as migrações Flyway fica no grupo `postgres` e requer Docker:

```powershell
.\mvnw.cmd test -Ppostgres
```

### Testar outra foto pelo Swagger

Use uma foto de teste sem dados de pacientes. Inicie o PostgreSQL, a API e o
worker conforme [Executar localmente](#executar-localmente) e execute o exemplo a
partir da raiz do repositório, com o uv disponível.

1. **Gere o payload.** Ajuste o caminho da foto e execute no PowerShell.

   ```powershell
   $foto = 'C:\caminho\para\minha-foto.jpg'
   $payload = Join-Path $env:TEMP 'healplus-payload-outra-foto.json'
   uv run --with Pillow python examples/build_photo_payload.py $foto --output $payload
   if ($LASTEXITCODE -eq 0) {
       Get-Content -LiteralPath $payload -Raw | Set-Clipboard
   }
   ```

   O [script](examples/build_photo_payload.py) gera um `Parameters` com o
   `Bundle` de teste e um `Bundle.identifier` novo. Ele corrige a orientação,
   limita o maior lado a 2.048 pixels e gera um JPEG com ICC sRGB e sem EXIF. O
   `Media` contém as dimensões e o `content` recebe o JPEG em Base64, o tamanho
   em bytes e o SHA-1 em Base64. O worker analisa os bytes desse JPEG gerado.

2. **Autorize e envie.** Abra o [Swagger local](http://127.0.0.1:8000/docs).
   Clique em **Authorize** e cole o valor do token do seu cliente configurado
   em `API_CLIENT_TOKENS`, sem aspas e sem o prefixo `Bearer`. Em
   **POST `/api/fhir/r4/$avaliar-feridas`**, clique em **Try it out** e preencha
   os campos abaixo.

   | Campo | Valor |
   |---|---|
   | `Prefer` | `respond-async` |
   | `Accept` | `application/fhir+json` |
   | Tipo do corpo | `application/fhir+json` |
   | **Request body** | Conteúdo completo do JSON gerado |

   Clique em **Execute**. O HTTP `202` indica que a submissão foi aceita.
   Copie o `id` da `Task` no corpo da resposta ou no cabeçalho `Content-Location`.

3. **Acompanhe a Task.** Em **GET `/api/fhir/r4/{resourceType}/{resourceId}`**,
   clique em **Try it out**. Digite `Task` em `resourceType`, cole o ID em
   `resourceId` e informe `application/fhir+json` em `Accept`. Clique em
   **Execute** com o mesmo token. Enquanto `status` estiver `accepted` ou
   `in-progress`, repita a consulta após o intervalo de `Retry-After`. Quando a
   Task estiver `completed`, procure `Observation/<id>` em
   `output[].valueReference.reference`.

4. **Leia o resultado.** No mesmo GET, informe `Observation` em `resourceType` e
   apenas o ID em `resourceId`. O HTTP `200` retorna o veredito técnico em
   `valueCodeableConcept.coding[0].code` e as métricas em `component`.

Para testar outra foto, gere um novo JSON. Reenviar o mesmo JSON retorna
HTTP `200` com a mesma `Task`. Alterar o conteúdo com o mesmo
`Bundle.identifier` retorna HTTP `409`.

#### Comparação de cinco fotos testadas no Swagger

Os cinco testes usaram JPEGs sintéticos preparados com `examples/build_photo_payload.py`.
As quatro primeiras fotos têm 960 × 720 px. A quinta é uma versão de
320 × 240 px da segunda. Em todos, o envio retornou HTTP `202`, a `Task`
chegou a `completed` e a consulta da `Observation` retornou HTTP `200`.

| Métrica | Foto escura e desfocada | Foto nítida e bem iluminada | Foto nítida e superexposta | Foto nítida e subexposta | Foto de baixa resolução |
|---|---:|---:|---:| ---: | ---: |
| Nitidez (limiar técnico de 100) | 0,469767 | 318,117719 | 718,175311 | 624,756935 | 615,756276 |
| Exposição média (escala de 0 a 1) | 0,150784 | 0,633365 | 0,936215 | 0,072453 | 0,633322 |
| Fração de pixels subexpostos (limite de 0,4) | 0 | 0 | 0 | 0,846720 | 0 |
| Fração de pixels saturados (limite de 0,4) | 0 | 0,000005 | 0,856125 | 0 | 0 |
| Menor dimensão (mínimo técnico de 512 px) | 720 px | 720 px | 720 px | 720 px | 240 px |
| Escore global | 0,452584 | 0,999999 | 0,785969 | 0,788320 | 0,893750 |
| Veredito técnico | `rejeitada` | `aceita-com-ressalva` | `rejeitada` | `rejeitada` | `rejeitada` |
| Motivo do veredito | `desfocada` | `criterios-nao-avaliados` | `superexposta` | `subexposta` | `baixa-resolucao` |

| Foto escura e desfocada | Foto nítida e bem iluminada | Foto nítida e superexposta | Foto nítida e subexposta | Foto de baixa resolução |
| :---: | :---: | :---: | :---: | :---: |
| [<img src="docs/images/foto-sintetica-baixa-luz.jpg" alt="Foto sintética original escura e desfocada" width="145">](docs/images/foto-sintetica-baixa-luz.jpg) | [<img src="docs/images/foto-sintetica-nitida.jpg" alt="Foto sintética original nítida e bem iluminada" width="145">](docs/images/foto-sintetica-nitida.jpg) | [<img src="docs/images/foto-sintetica-superexposta.jpg" alt="Foto sintética original nítida e superexposta" width="145">](docs/images/foto-sintetica-superexposta.jpg) | [<img src="docs/images/foto-sintetica-subexposta.jpg" alt="Foto sintética original nítida e subexposta" width="145">](docs/images/foto-sintetica-subexposta.jpg) | [<img src="docs/images/foto-sintetica-baixa-resolucao.jpg" alt="Foto sintética nítida e bem iluminada de 320 por 240 pixels" width="145">](docs/images/foto-sintetica-baixa-resolucao.jpg) |
| [<img src="docs/images/swagger-foto-rejeitada.jpg" alt="Resposta HTTP 200 no Swagger com o veredito rejeitada" width="145">](docs/images/swagger-foto-rejeitada.jpg) | [<img src="docs/images/swagger-foto-aceita-com-ressalva.jpg" alt="Resposta HTTP 200 no Swagger com o veredito aceita-com-ressalva" width="145">](docs/images/swagger-foto-aceita-com-ressalva.jpg) | [<img src="docs/images/swagger-foto-superexposta.jpg" alt="Resposta HTTP 200 no Swagger com o motivo superexposta e a orientação ajustar-iluminacao" width="145">](docs/images/swagger-foto-superexposta.jpg) | [<img src="docs/images/swagger-foto-subexposta.jpg" alt="Resposta HTTP 200 no Swagger com o motivo subexposta e a orientação ajustar-iluminacao" width="145">](docs/images/swagger-foto-subexposta.jpg) | [<img src="docs/images/swagger-foto-baixa-resolucao.jpg" alt="Resposta HTTP 200 no Swagger com o motivo baixa-resolucao e a orientação aumentar-resolucao" width="145">](docs/images/swagger-foto-baixa-resolucao.jpg) |

Na primeira foto, a nitidez abaixo de 100 gerou o motivo `desfocada` e a
orientação `estabilizar-e-focar`. Na segunda, a nitidez superou esse limiar
e a ressalva foi `criterios-nao-avaliados`. A `Observation` marcou como não
avaliados as referências de escala e cor, o desvio de cor, a resolução espacial,
o ângulo de captura, o reflexo, o enquadramento e o ITA da pele perilesional.
A orientação retornada foi `revisar-criterios-nao-avaliados`.

A terceira foto superou o limiar de nitidez e teve escore global de `0,785969`.
A fração de pixels saturados chegou a **85,6125%**, acima do limite técnico de
**40%**, o que determinou a rejeição por `superexposta`. A orientação retornada
foi `ajustar-iluminacao`.

A quarta foto também superou o limiar de nitidez e teve escore global de `0,788320`.
Com **84,672%** dos pixels subexpostos, a imagem excedeu o limite técnico de
**40%**. A `Observation` registrou `subexposta` e retornou a orientação
`ajustar-iluminacao`.

A quinta foto manteve exposição semelhante à segunda e superou o limiar de
nitidez. O lado menor, de **240 px**, ficou abaixo do mínimo técnico de
**512 px**. A `Observation` registrou `baixa-resolucao` e retornou a orientação
`aumentar-resolucao`.

## Autenticação e limites

Toda operação clínica exige `Authorization: Bearer <token>`. Leituras de
`Patient`, `Practitioner`, `Encounter`, `Condition`, `Media`, `Bundle`,
`Observation`, `Device`, `Provenance` e `Task` ficam restritas ao cliente que
submeteu a avaliação. Um identificador de outro cliente responde `404`. Sem
credenciais configuradas, a API recusa operações clínicas com `503`. Os recursos
de conformidade são públicos.

Os tokens são credenciais provisionadas para desenvolvimento e homologação. A API
não implementa OAuth 2.0 nem SMART Backend Services. Na implantação, configure TLS
no proxy e `REQUIRE_HTTPS=true`.

| Variável | Padrão | Uso |
|---|---|---|
| `DATABASE_URL` | — | Conexão no formato SQLAlchemy ou `jdbc:`; alternativa: `SPRING_DATASOURCE_*`. |
| `FHIR_BASE_URL` | `http://127.0.0.1:8000/api/fhir/r4` | Base usada nos `Bundle.entry.fullUrl`. |
| `API_CLIENT_TOKENS` | `{}` | JSON `cliente: segredo`, com segredos únicos de no mínimo 32 caracteres. |
| `REQUIRE_HTTPS` | `false` | Exige HTTPS (`X-Forwarded-Proto`) nas operações clínicas. |
| `MAX_REQUEST_BYTES` | `33554432` | Limite do corpo, incluindo Base64; também vale sem `Content-Length`. |
| `ANALYSIS_TIMEOUT_SECONDS` | `120` | Prazo técnico da Task. |
| `ANALYSIS_MAX_ATTEMPTS` | `3` | Máximo de tentativas do worker. |
| `ANALYSIS_RETRY_BASE_SECONDS` | `2` | Base do recuo exponencial para falhas transitórias. |
| `ANALYSIS_LEASE_SECONDS` | `60` | Posse da tarefa antes de recuperação por outro worker. |
| `WORKER_POLL_SECONDS` | `1.0` | Intervalo do worker sem tarefa elegível. |
| `PORT` | `8000` | Porta HTTP. |

## Contrato

O contrato segue a versão Python com as [divergências](knowledge/divergencias-da-versao-python.md). Resumo:

```http
POST /api/fhir/r4/$avaliar-feridas
Authorization: Bearer <token>
Content-Type: application/fhir+json
Accept: application/fhir+json
Prefer: respond-async
```

- Corpo: `Parameters` com um parâmetro `bundle` do tipo `collection`. O Bundle traz
  `Patient`, `Practitioner`, `Encounter`, a `Condition` da ferida, `Provenance`,
  ao menos um `Media` e as sete observações obrigatórias.
- `202` para uma nova Task; `200` para um reenvio idêntico com o mesmo
  `Bundle.identifier`; `409` para o mesmo identificador com conteúdo diferente.
- Erros: `400` (`Prefer`), `401`, `403`, `404`, `406`, `413`, `415`, `422` e `503`,
  sempre como `OperationOutcome`.
- Cada `Media` precisa de JPEG completo, perfil ICC sRGB, orientação EXIF 1 e EXIF
  sem GPS, proprietário ou número de série. `content.size`, `content.hash`
  (SHA-1 em Base64), `width` e `height` são conferidos contra os bytes recebidos.
- Leituras `GET /api/fhir/r4/{Tipo}/{id}` com `ETag`, `Last-Modified`,
  `If-None-Match`, `If-Modified-Since` e `304`. O `Retry-After` vem enquanto a
  Task está pendente.
- Conformidade: `metadata`, `OperationDefinition/avaliar-feridas`,
  `StructureDefinition/{id}`, `CodeSystem/{id}` e `ValueSet/{id}`.

Para gerar um payload com JPEG sintético, execute o exemplo Python com uv.

```
uv run --with Pillow python examples/build_payload.py --output synthetic-payload.json
```

Consulte os detalhes do contrato, das regras clínicas e da fila.

- [mapeamento clínico FHIR](FHIR_CLINICAL_REQUIREMENTS_MAPPING.md);
- [guia do pipeline de qualidade](docs/quality-pipeline.md);
- [registro de lacunas](docs/implementation-gaps.md).

Esses documentos vêm da versão Python. As
[divergências da transpilação](knowledge/divergencias-da-versao-python.md) listam
o que muda nesta versão.

## Estrutura

```text
br.com.healplus.intake
├── avaliacao      controller, service, validation, entity, repository ($avaliar-feridas e leituras)
├── qualidade      análise de imagem (métricas), processador da fila e worker
├── conformidade   CapabilityStatement, OperationDefinition, perfis e terminologia
└── shared         config, fhir (HAPI, HTTP FHIR), security, audit, web
```
