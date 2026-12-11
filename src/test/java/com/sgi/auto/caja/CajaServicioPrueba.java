package com.sgi.auto.caja;

import com.sgi.auto.caja.dto.*;
import com.sgi.auto.compartido.ReglaNegocioExcepcion;
import com.sgi.auto.usuarios.RolUsuario;
import com.sgi.auto.usuarios.Usuario;
import com.sgi.auto.usuarios.UsuarioRepositorio;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("CajaServicio — pruebas unitarias")
class CajaServicioPrueba {

    @Mock SesionCajaRepositorio sesionCajaRepositorio;
    @Mock MovimientoCajaRepositorio movimientoCajaRepositorio;
    @Mock UsuarioRepositorio usuarioRepositorio;
    @Mock org.springframework.context.ApplicationEventPublisher eventPublisher;

    @InjectMocks CajaServicio cajaServicio;

    private Usuario cajera;
    private Usuario dueno;
    private SesionCaja sesionAbierta;

    @BeforeEach
    void configurar() {
        cajera = Usuario.builder()
                .nombreCompleto("María López")
                .nombreUsuario("maria.lopez")
                .rol(RolUsuario.CAJERA)
                .build();
        cajera.setId(1L);

        dueno = Usuario.builder()
                .nombreCompleto("Administrador")
                .nombreUsuario("admin")
                .rol(RolUsuario.DUENO)
                .build();
        dueno.setId(2L);

        sesionAbierta = SesionCaja.builder()
                .cajera(cajera)
                .saldoInicialCop(new BigDecimal("200000"))
                .totalVentasCop(new BigDecimal("500000"))
                .totalGastosCop(new BigDecimal("50000"))
                .totalAbonosCreditoCop(BigDecimal.ZERO)
                .build();
        sesionAbierta.setId(1L);

        var auth = new UsernamePasswordAuthenticationToken(
                "admin", null,
                List.of(new SimpleGrantedAuthority("ROLE_DUENO")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    @DisplayName("Abrir sesión de caja exitosamente")
    void abrirSesion_sinSesionActiva_creaCorrectamente() {
        when(usuarioRepositorio.buscarPorNombreUsuario("admin"))
                .thenReturn(Optional.of(dueno));
        when(sesionCajaRepositorio.buscarSesionAbiertaPorCajera(dueno.getId()))
                .thenReturn(Optional.empty());
        when(sesionCajaRepositorio.saveAndFlush(any())).thenReturn(sesionAbierta);
        when(movimientoCajaRepositorio.save(any())).thenReturn(new MovimientoCaja());
        when(movimientoCajaRepositorio.listarPorSesion(any())).thenReturn(List.of());
        when(movimientoCajaRepositorio.sumarVueltoNetoEnEfectivo(1L)).thenReturn(BigDecimal.ZERO);

        SesionCajaRespuestaDTO resultado = cajaServicio.abrirSesion(
                new AperturaCajaDTO(new BigDecimal("200000"), null));

        assertThat(resultado).isNotNull();
        verify(sesionCajaRepositorio).saveAndFlush(any(SesionCaja.class));
        verify(movimientoCajaRepositorio).save(any(MovimientoCaja.class));
    }

    @Test
    @DisplayName("Abrir sesión cuando ya hay una abierta lanza ReglaNegocioExcepcion")
    void abrirSesion_conSesionActiva_lanzaReglaNegocio() {
        when(usuarioRepositorio.buscarPorNombreUsuario("admin"))
                .thenReturn(Optional.of(dueno));
        when(sesionCajaRepositorio.buscarSesionAbiertaPorCajera(dueno.getId()))
                .thenReturn(Optional.of(sesionAbierta));

        assertThatThrownBy(() -> cajaServicio.abrirSesion(
                new AperturaCajaDTO(new BigDecimal("200000"), null)))
                .isInstanceOf(ReglaNegocioExcepcion.class);
    }

    @Test
    @DisplayName("Si otra solicitud abre la caja primero, devuelve el mensaje de negocio")
    void abrirSesion_conAperturaConcurrente_lanzaReglaNegocio() {
        when(usuarioRepositorio.buscarPorNombreUsuario("admin"))
                .thenReturn(Optional.of(dueno));
        var violacion = new ConstraintViolationException("Sesión duplicada",
                new SQLException("Sesión duplicada", "23505"), "uq_sesiones_caja_abierta_por");
        when(sesionCajaRepositorio.saveAndFlush(any()))
                .thenThrow(new DataIntegrityViolationException("Sesión duplicada", violacion));

        assertThatThrownBy(() -> cajaServicio.abrirSesion(new AperturaCajaDTO(BigDecimal.ZERO, null)))
                .isInstanceOf(ReglaNegocioExcepcion.class)
                .hasMessageContaining("Ya tienes una sesión de caja abierta");
        verifyNoInteractions(movimientoCajaRepositorio);
    }

    @Test
    @DisplayName("El cierre cuenta efectivo neto sin duplicar los abonos ni sumar transferencias o crédito")
    void cerrarSesion_conSesionAbierta_calculaDiferenciaCorrectamente() {
        sesionAbierta.setSaldoInicialCop(new BigDecimal("50000"));
        sesionAbierta.setTotalVentasCop(new BigDecimal("100000"));
        sesionAbierta.setTotalEfectivoCop(new BigDecimal("75000"));
        sesionAbierta.setTotalTransferenciaCop(new BigDecimal("30000"));
        sesionAbierta.setTotalCreditoCop(new BigDecimal("20000"));
        sesionAbierta.setTotalAbonosCreditoCop(new BigDecimal("20000"));
        sesionAbierta.setTotalGastosCop(new BigDecimal("5000"));
        when(usuarioRepositorio.buscarPorNombreUsuario("admin")).thenReturn(Optional.of(dueno));
        when(sesionCajaRepositorio.buscarParaActualizar(1L))
                .thenReturn(Optional.of(sesionAbierta));
        when(movimientoCajaRepositorio.sumarVueltoNetoEnEfectivo(1L)).thenReturn(new BigDecimal("5000"));
        when(sesionCajaRepositorio.save(any())).thenReturn(sesionAbierta);
        when(movimientoCajaRepositorio.listarPorSesion(any())).thenReturn(List.of());

        CierreCajaDTO cierre = new CierreCajaDTO(
                1L, new BigDecimal("115000"), "Cierre del día");

        SesionCajaRespuestaDTO resultado = cajaServicio.cerrarSesion(cierre);

        assertThat(sesionAbierta.isEstaAbierta()).isFalse();
        assertThat(sesionAbierta.getSaldoFinalCop())
                .isEqualByComparingTo("115000");
        assertThat(sesionAbierta.getDiferenciaCop())
                .isEqualByComparingTo("0");
        assertThat(resultado.saldoEsperadoCop()).isEqualByComparingTo("115000");
    }

    @Test
    @DisplayName("Cerrar una sesión inexistente lanza RecursoNoEncontradoExcepcion")
    void cerrarSesion_sinSesionAbierta_lanzaReglaNegocio() {
        when(sesionCajaRepositorio.buscarParaActualizar(99L))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> cajaServicio.cerrarSesion(
                new CierreCajaDTO(99L, new BigDecimal("500000"), null)))
                .isInstanceOf(com.sgi.auto.compartido.RecursoNoEncontradoExcepcion.class);
    }

    @Test
    @DisplayName("Registrar gasto actualiza total gastos de la sesión")
    void registrarGasto_conSesionAbierta_actualizaTotalGastos() {
        when(usuarioRepositorio.buscarPorNombreUsuario("admin"))
                .thenReturn(Optional.of(dueno));
        when(sesionCajaRepositorio.buscarAbiertaParaActualizar(dueno.getId()))
                .thenReturn(Optional.of(sesionAbierta));
        when(movimientoCajaRepositorio.save(any())).thenReturn(new MovimientoCaja());
        when(sesionCajaRepositorio.save(any())).thenReturn(sesionAbierta);

        cajaServicio.registrarGasto(
                new GastoDTO(new BigDecimal("30000"), "Papelería"));

        assertThat(sesionAbierta.getTotalGastosCop())
                .isEqualByComparingTo("80000");
        verify(movimientoCajaRepositorio).save(any(MovimientoCaja.class));
    }
}
