package com.cinemax.notificaciones;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.context.annotation.ComponentScan;

/**
 * Envía el correo de cada compra confirmada, con el detalle y el código QR. Lo
 * hace fuera del camino de la compra: escucha VentaConfirmada en RabbitMQ.
 */
@SpringBootApplication
@EnableDiscoveryClient
@ComponentScan(basePackages = "com.cinemax")
public class NotificacionesApplication {
    public static void main(String[] args) {
        SpringApplication.run(NotificacionesApplication.class, args);
    }
}
