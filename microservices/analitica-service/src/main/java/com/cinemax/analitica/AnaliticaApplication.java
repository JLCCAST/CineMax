package com.cinemax.analitica;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.context.annotation.ComponentScan;

/**
 * Reportes del admin. Lee el warehouse de cinemax-analytics (modo CineMax), que
 * se llena con las bases de CineMax en cada carga: los datos no son en tiempo real.
 */
@SpringBootApplication
@EnableDiscoveryClient
@ComponentScan(basePackages = "com.cinemax")
public class AnaliticaApplication {
    public static void main(String[] args) {
        SpringApplication.run(AnaliticaApplication.class, args);
    }
}
