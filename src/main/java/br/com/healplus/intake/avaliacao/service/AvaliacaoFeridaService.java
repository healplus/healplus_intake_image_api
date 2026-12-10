package br.com.healplus.intake.avaliacao.service;

import br.com.healplus.intake.avaliacao.validation.AvaliacaoFeridaValidator;
import br.com.healplus.intake.shared.fhir.FhirJson;
import br.com.healplus.intake.shared.fhir.FhirRequestException;
import ca.uhn.fhir.parser.DataFormatException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Parameters;
import org.hl7.fhir.r4.model.Resource;
import org.hl7.fhir.r4.model.Task;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * Intake, idempotência e leitura restrita ao cliente autenticado.
 * Equivalente a {@code services/avaliacao_ferida.py}.
 */
@Service
public class AvaliacaoFeridaService {

    private static final Logger LOGGER = LoggerFactory.getLogger(AvaliacaoFeridaService.class);

    private final AvaliacaoFeridaRegistro registro;
    private final AvaliacaoFeridaValidator validator;
    private final FhirJson fhirJson;

    public AvaliacaoFeridaService(AvaliacaoFeridaRegistro registro, AvaliacaoFeridaValidator validator,
            FhirJson fhirJson) {
        this.registro = registro;
        this.validator = validator;
        this.fhirJson = fhirJson;
    }

    /** Task retornada e indicador de criação (202) ou reenvio idêntico (200). */
    public record Submission(Task task, boolean created) {
    }

    /** Converte o corpo FHIR JSON e aplica o perfil HealPlus. */
    public Bundle parseRequest(byte[] body) {
        IBaseResource resource;
        try {
            resource = fhirJson.parse(new String(body, StandardCharsets.UTF_8));
        } catch (DataFormatException | IllegalArgumentException error) {
            throw new FhirRequestException(422, "invalid", "Falha na validação da requisição FHIR",
                    List.of("Parameters"));
        }
        if (!(resource instanceof Parameters parameters)) {
            throw FhirRequestException.invalid("A operação requer um recurso Parameters", "Parameters");
        }
        return validator.validate(parameters);
    }

    /** Retorna Task e indicador de criação; retries idênticos reutilizam a Task. */
    public Submission submeter(Bundle bundle, String clientId) {
        String fingerprint = sha256(fhirJson.encode(bundle));
        try {
            Optional<Task> existing = existing(bundle, clientId, fingerprint);
            if (existing.isPresent()) {
                return new Submission(existing.get(), false);
            }
            String taskJson = registro.criarAvaliacao(bundle, clientId, fingerprint);
            return new Submission(fhirJson.parse(Task.class, taskJson), true);
        } catch (DataIntegrityViolationException error) {
            // A restrição única arbitra também dois POSTs simultâneos.
            Optional<Task> existing = existing(bundle, clientId, fingerprint);
            if (existing.isPresent()) {
                return new Submission(existing.get(), false);
            }
            throw new FhirRequestException(409, "conflict", "Conflito de identidade na submissão", error);
        } catch (FhirRequestException error) {
            throw error;
        } catch (DataAccessResourceFailureException | CannotCreateTransactionException
                | TransientDataAccessException error) {
            throw new FhirRequestException(503, "transient", "Banco de dados indisponível", error);
        } catch (RuntimeException error) {
            LOGGER.error("Falha interna na submissão ({})", error.getClass().getSimpleName());
            throw new FhirRequestException(500, "exception", "Não foi possível persistir a avaliação", error);
        }
    }

    /** Retorna apenas recursos pertencentes ao cliente; demais IDs recebem 404. */
    public Resource lerRecurso(String resourceType, String resourceId, String clientId) {
        try {
            return registro.lerRecurso(resourceType, resourceId, clientId)
                    .orElseThrow(() -> new FhirRequestException(404, "not-found", "Recurso não encontrado"));
        } catch (DataAccessResourceFailureException | CannotCreateTransactionException
                | TransientDataAccessException error) {
            throw new FhirRequestException(503, "transient", "Banco de dados indisponível", error);
        }
    }

    private Optional<Task> existing(Bundle bundle, String clientId, String fingerprint) {
        return registro.findSubmission(clientId, bundle.getIdentifier().getSystem(), bundle.getIdentifier().getValue())
                .map(found -> {
                    if (!fingerprint.equals(found.fingerprint())) {
                        throw new FhirRequestException(409, "conflict",
                                "Bundle.identifier já utilizado com conteúdo diferente", List.of("Bundle.identifier"));
                    }
                    return fhirJson.parse(Task.class, found.taskJson());
                });
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
