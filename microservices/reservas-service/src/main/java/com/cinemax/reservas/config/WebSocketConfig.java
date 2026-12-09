package com.cinemax.reservas.config;

import com.cinemax.reservas.tiempo_real.ButacasWebSocket;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
@EnableScheduling
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {

    private final ButacasWebSocket butacas;

    @Value("${app.frontend-url}")
    private String frontendUrl;

    // Entra por el gateway (/api/v1/reservas/ws). Un navegador de otro origen no
    // puede abrirlo; un cliente sin cabecera Origin (las pruebas) sí.
    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registro) {
        registro.addHandler(butacas, "/api/reservas/ws").setAllowedOrigins(frontendUrl);
    }
}
