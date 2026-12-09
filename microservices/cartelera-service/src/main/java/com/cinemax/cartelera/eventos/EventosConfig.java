package com.cinemax.cartelera.eventos;

import com.cinemax.common.eventos.Ventas;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Cola de cartelera para VentaConfirmada. Un mensaje que falla tras los
 * reintentos (ver spring.rabbitmq.listener en cartelera-service.yml) pasa a la
 * cola {@link #COLA_DLQ}, donde se puede revisar.
 */
@Configuration
public class EventosConfig {

    public static final String COLA = "cartelera.ventas-confirmadas";
    public static final String COLA_DLQ = COLA + ".dlq";

    @Bean
    public Declarables topologiaVentas() {
        TopicExchange ventas = ExchangeBuilder.topicExchange(Ventas.EXCHANGE).durable(true).build();
        DirectExchange dlx = ExchangeBuilder.directExchange(Ventas.DLX).durable(true).build();
        Queue cola = QueueBuilder.durable(COLA)
                .deadLetterExchange(Ventas.DLX)
                .deadLetterRoutingKey(COLA)
                .build();
        Queue dlq = QueueBuilder.durable(COLA_DLQ).build();
        Binding confirmadas = BindingBuilder.bind(cola).to(ventas).with(Ventas.CLAVE_CONFIRMADA);
        Binding fallidas = BindingBuilder.bind(dlq).to(dlx).with(COLA);
        return new Declarables(ventas, dlx, cola, dlq, confirmadas, fallidas);
    }

    // El tipo sale del parámetro del listener, no de cabeceras del mensaje.
    @Bean
    public MessageConverter conversorJson(ObjectMapper json) {
        Jackson2JsonMessageConverter conversor = new Jackson2JsonMessageConverter(json);
        conversor.setAlwaysConvertToInferredType(true);
        return conversor;
    }
}
