package br.com.healplus.intake.avaliacao.repository;

import br.com.healplus.intake.avaliacao.entity.PacoteFhir;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PacoteFhirRepository extends JpaRepository<PacoteFhir, String> {

    Optional<PacoteFhir> findByClienteIdAndSistemaIdentificadorAndValorIdentificador(
            String clienteId, String sistemaIdentificador, String valorIdentificador);

    Optional<PacoteFhir> findByIdentificadorAndClienteId(String identificador, String clienteId);
}
