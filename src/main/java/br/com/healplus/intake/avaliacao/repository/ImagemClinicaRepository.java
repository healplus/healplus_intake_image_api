package br.com.healplus.intake.avaliacao.repository;

import br.com.healplus.intake.avaliacao.entity.ImagemClinica;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ImagemClinicaRepository extends JpaRepository<ImagemClinica, String> {

    Optional<ImagemClinica> findByIdentificadorAndPacoteClienteId(String identificador, String clienteId);
}
