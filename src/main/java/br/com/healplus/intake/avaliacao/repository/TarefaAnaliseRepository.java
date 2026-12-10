package br.com.healplus.intake.avaliacao.repository;

import br.com.healplus.intake.avaliacao.entity.TarefaAnalise;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Fila persistida. Cada transição é um UPDATE condicional (fencing por
 * {@code attempts}, estado e lease), equivalente aos {@code update(...).where(...)}
 * de {@code services/quality.py}.
 */
public interface TarefaAnaliseRepository extends JpaRepository<TarefaAnalise, String> {

    String ELIGIBLE = """
            ((t.estado = 'accepted' and (t.nextAttemptAt is null or t.nextAttemptAt <= :now))
             or (t.estado = 'in-progress' and (t.leaseExpiresAt is null or t.leaseExpiresAt <= :now)))""";

    Optional<TarefaAnalise> findByIdentificadorAndPacoteClienteId(String identificador, String clienteId);

    @Query("select t.identificador from TarefaAnalise t where " + ELIGIBLE + " order by t.criadoEm")
    List<String> findEligible(@Param("now") Instant now, Limit limit);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update TarefaAnalise t set t.estado = 'in-progress', t.attempts = :generation, t.deadlineAt = :deadline,
                t.leaseExpiresAt = :lease, t.nextAttemptAt = null, t.recursoJson = :payload, t.idVersao = :version,
                t.atualizadoEm = :now
            where t.identificador = :id and t.attempts = :attempts and """ + ELIGIBLE)
    int claim(@Param("id") String id, @Param("attempts") int attempts, @Param("generation") int generation,
            @Param("deadline") Instant deadline, @Param("lease") Instant lease, @Param("payload") String payload,
            @Param("version") int version, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update TarefaAnalise t set t.estado = 'failed', t.recursoJson = :payload, t.idVersao = :version,
                t.atualizadoEm = :now, t.leaseExpiresAt = null, t.nextAttemptAt = null, t.lastError = :reason
            where t.identificador = :id and t.attempts = :attempts and """ + ELIGIBLE)
    int failUnclaimed(@Param("id") String id, @Param("attempts") int attempts, @Param("payload") String payload,
            @Param("version") int version, @Param("now") Instant now, @Param("reason") String reason);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update TarefaAnalise t set t.estado = 'completed', t.recursoJson = :payload, t.idVersao = :version,
                t.atualizadoEm = :finished, t.leaseExpiresAt = null, t.nextAttemptAt = null, t.lastError = null
            where t.identificador = :id and t.estado = 'in-progress' and t.attempts = :generation
                and t.leaseExpiresAt > :finished""")
    int complete(@Param("id") String id, @Param("generation") int generation, @Param("payload") String payload,
            @Param("version") int version, @Param("finished") Instant finished);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update TarefaAnalise t set t.estado = :state, t.recursoJson = :payload, t.idVersao = :version,
                t.atualizadoEm = :now, t.leaseExpiresAt = null, t.nextAttemptAt = :retryAt, t.lastError = :reason
            where t.identificador = :id and t.estado = 'in-progress' and t.attempts = :generation""")
    int finishError(@Param("id") String id, @Param("generation") int generation, @Param("state") String state,
            @Param("payload") String payload, @Param("version") int version, @Param("now") Instant now,
            @Param("retryAt") Instant retryAt, @Param("reason") String reason);
}
