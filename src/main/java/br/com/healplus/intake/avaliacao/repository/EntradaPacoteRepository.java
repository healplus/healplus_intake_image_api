package br.com.healplus.intake.avaliacao.repository;

import br.com.healplus.intake.avaliacao.entity.EntradaPacote;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EntradaPacoteRepository extends JpaRepository<EntradaPacote, Integer> {

    List<EntradaPacote> findByTipoRecursoAndRecursoIdAndPacoteClienteId(
            String tipoRecurso, String recursoId, String clienteId);

    @Query("select max(e.indiceEntrada) from EntradaPacote e where e.pacote.identificador = :pacoteId")
    Integer findMaxIndice(@Param("pacoteId") String pacoteId);
}
