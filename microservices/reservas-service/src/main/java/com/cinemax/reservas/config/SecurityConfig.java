package com.cinemax.reservas.config;

import com.cinemax.common.error.RespuestasDeSeguridad;
import com.cinemax.common.security.JwtAuthenticationFilter;
import com.cinemax.common.security.ServiceAccessFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthFilter;
    private final RespuestasDeSeguridad respuestas;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            // Sin sesión: 401; con sesión pero sin permiso: 403. Ambos con el formato común.
            .exceptionHandling(errores -> errores.authenticationEntryPoint(respuestas).accessDeniedHandler(respuestas))
            .sessionManagement(sess -> sess.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/error").permitAll()
                .requestMatchers("/actuator/health").permitAll()
                // Llamadas entre servicios: exigen el token de servicio, no un JWT.
                .requestMatchers("/internal/**").access(ServiceAccessFilter.internalCallsOnly())
                // El mapa y su WebSocket son de solo lectura: se ven sin sesión.
                .requestMatchers(HttpMethod.GET, "/api/reservas/funciones/*/butacas").permitAll()
                .requestMatchers("/api/reservas/ws").permitAll()
                .anyRequest().authenticated())
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
