package com.sgi.auto.clientes;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ClienteRepositorio extends JpaRepository<Cliente, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM Cliente c WHERE c.id = :clienteId AND c.eliminadoEn IS NULL")
    Optional<Cliente> buscarParaVentaACredito(@Param("clienteId") Long clienteId);

    // Búsqueda por palabras del nombre, fragmento del nombre o prefijo de identificación
    @Query(value = """
            SELECT * FROM clientes
            WHERE eliminado_en IS NULL
              AND (
                public.fn_texto_busqueda(nombre_completo) @@ plainto_tsquery('spanish', :termino)
                OR strpos(public.unaccent(lower(nombre_completo)), public.unaccent(lower(:termino))) > 0
                OR starts_with(numero_identificacion, :termino)
              )
            ORDER BY nombre_completo
            LIMIT 20
            """, nativeQuery = true)
    java.util.List<Cliente> buscarPorNombre(@Param("termino") String termino);

    // Búsqueda por número de identificación exacto
    @Query("SELECT c FROM Cliente c WHERE c.numeroIdentificacion = :numero AND c.eliminadoEn IS NULL")
    Optional<Cliente> buscarPorNumeroIdentificacion(@Param("numero") String numero);

    // Verificar duplicado antes de crear
    @Query("SELECT COUNT(c) > 0 FROM Cliente c WHERE c.numeroIdentificacion = :numero AND c.eliminadoEn IS NULL")
    boolean existePorNumeroIdentificacion(@Param("numero") String numero);

    // Listar todos activos con paginación
    @Query("SELECT c FROM Cliente c WHERE c.eliminadoEn IS NULL ORDER BY c.nombreCompleto")
    Page<Cliente> listarActivos(Pageable pageable);
}
