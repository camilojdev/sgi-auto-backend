package com.sgi.auto.reportes;

import com.sgi.auto.compartido.ApiRespuesta;
import com.sgi.auto.reportes.dto.DashboardDTO;
import com.sgi.auto.reportes.dto.DashboardMecanicoDTO;
import com.sgi.auto.reportes.dto.ResumenComercialDTO;
import org.springframework.format.annotation.DateTimeFormat;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/dashboard")
@RequiredArgsConstructor
public class DashboardControlador {

    private final DashboardServicio dashboardServicio;
    private final ResumenComercialServicio resumenComercialServicio;

    @GetMapping
    @PreAuthorize("hasRole('DUENO')")
    public ResponseEntity<ApiRespuesta<DashboardDTO>> dashboard() {
        return ResponseEntity.ok(
                ApiRespuesta.exitoso(dashboardServicio.obtenerDashboard()));
    }

    @GetMapping("/comercial")
    @PreAuthorize("hasRole('DUENO')")
    public ApiRespuesta<ResumenComercialDTO> comercial(
            @RequestParam(defaultValue = "MES") ResumenComercialServicio.Periodo periodo,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fecha) {
        return ApiRespuesta.exitoso(resumenComercialServicio.obtener(periodo, fecha));
    }

    @GetMapping("/mecanico")
    @PreAuthorize("hasRole('MECANICO')")
    public ResponseEntity<ApiRespuesta<DashboardMecanicoDTO>> dashboardMecanico(
            Authentication authentication) {
        return ResponseEntity.ok(
                ApiRespuesta.exitoso(dashboardServicio.obtenerDashboardMecanico(
                        authentication.getName())));
    }
}
