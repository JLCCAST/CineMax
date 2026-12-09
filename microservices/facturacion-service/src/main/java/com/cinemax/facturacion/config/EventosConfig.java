package com.cinemax.facturacion.config;

import com.cinemax.common.eventos.Ventas;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Facturación solo publica: declara el exchange de ventas. Las colas las
 * declara cada consumidor.
 */
@Configuration
@EnableScheduling
public class EventosConfig {

    @Bean
    public TopicExchange exchangeVentas() {
        return ExchangeBuilder.topicExchange(Ventas.EXCHANGE).durable(true).build();
    }
}
