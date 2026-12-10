# Divergências da versão Python

A transpilação preserva contrato HTTP, códigos de status, mensagens de validação,
esquema do banco e semântica da fila. Esta lista registra o que muda por causa
das bibliotecas Java. Toda divergência nova deve ser registrada aqui.

## Imagem e métricas

- **Decodificador JPEG.** O Pillow usa libjpeg; aqui o decodificador é o do
  `javax.imageio`. A IDCT e o upsampling de croma diferem, então os pixels
  decodificados podem variar em ±1 ou 2 níveis. A conversão para cinza
  (`convert("L")`, ITU-R 601-2 em ponto fixo) e o `thumbnail(512)` (redução de
  `reducing_gap` seguida de Lanczos em ponto fixo) reproduzem o algoritmo do
  Pillow em `GrayscaleThumbnail`. Mesmo assim, as métricas são numericamente
  próximas, não idênticas. Vereditos perto de um limiar podem mudar.
- **Perfil ICC.** O Python confirma o sRGB com uma transformação do LittleCMS.
  Aqui a descrição do perfil precisa conter "sRGB", e 125 cores amostradas
  passam por `ICC_ColorSpace.toRGB` com tolerância de ±3. Perfis falsos ou
  ilegíveis são rejeitados nos dois casos.
- **Avisos do decodificador.** Qualquer aviso do `ImageReader` (dados truncados,
  marcadores inválidos) rejeita a imagem. No Python, a rejeição vem da exceção
  de `Image.load()` com truncamento desativado. Os casos cobertos pelos testes
  (bytes arbitrários, JPEG truncado, PNG rotulado como JPEG) se comportam igual;
  outros arquivos malformados podem divergir entre libjpeg e ImageIO.

## Identidade do algoritmo

- `Device.version` registra `java-imageio` com a versão do runtime Java, no lugar
  de `Pillow`. O hash do código vem dos bytes das classes Java. Resultados das
  duas implementações são, portanto, distinguíveis pelo `Device`.

## FHIR

- **Elementos desconhecidos.** O parser do HAPI descarta elementos JSON fora do
  modelo R4. O Pydantic da versão Python os preservava. Valores com tipo errado
  continuam sendo rejeitados (`StrictValueErrorHandler`).
- **Impressão digital da idempotência.** O SHA-256 é calculado sobre o Bundle
  serializado pelo HAPI. O Python usava `json.dumps(sort_keys=True)`. Um reenvio
  de uma submissão recebida originalmente pela versão Python responde `409` em
  vez de `200`. Submissões novas são idempotentes normalmente.
- **Ordem das chaves.** O HAPI serializa na ordem da definição do recurso R4, não
  na ordem recebida.
- **Mensagens de parse.** JSON malformado ou com tipo inválido responde `422` com
  o diagnóstico "Falha na validação da requisição FHIR". O detalhe de cada campo
  do Pydantic não é reproduzido.
- **Percorrer recursos aninhados.** O `FhirTerser` não desce em
  `Bundle.entry.resource`. Use `FhirJson.allOfType` para reescrita de
  referências e validação de codificações.

## HTTP

- **Leituras condicionais.** O Spring MVC reavalia `If-Modified-Since` com
  precisão de segundos em qualquer `ResponseEntity` 200. A leitura de recursos
  escreve a resposta diretamente (`FhirHttp.write`) para manter a regra do Python:
  `Task` compara o instante completo.

## Persistência e testes

- Flyway substitui o Alembic. Bancos já migrados pelo Alembic precisam de
  `baseline` (ver README).
- Os testes usam H2 em modo PostgreSQL com esquema gerado pelo Hibernate, no
  lugar de SQLite. As migrações Flyway são exercitadas apenas pelo grupo
  `postgres` (Testcontainers), que requer Docker.
- O gerador `examples/build_payload.py` não foi portado. Seus payloads continuam
  compatíveis, e o fixture de teste `fixtures/intake-payload.json` é o mesmo do
  Python.
