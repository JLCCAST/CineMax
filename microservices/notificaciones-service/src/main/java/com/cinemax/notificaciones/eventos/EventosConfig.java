package com.cinemax.notificaciones.eventos;

import com.cinemax.common.eventos.Ventas;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Una cola propia para VentaConfirmada. Lo que no se puede leer, o sigue
 * fallando tras los reintentos, pasa a su DLQ.
 */
@Configuration
@EnableScheduling
public class EventosConfig {

    public static final String COLA = "notificaciones.ventas-confirmadas";

    @Bean
    public Declarables topologiaVentas() {
        TopicExchange ventas = ExchangeBuilder.topicExchange(Ventas.EXCHANGE).durable(true).build();
        DirectExchange dlx = ExchangeBuilder.directExchange(Ventas.DLX).durable(true).build();
        Queue cola = QueueBuilder.durable(COLA).deadLetterExchange(Ventas.DLX).deadLetterRoutingKey(COLA).build();
        Queue dlq = QueueBuilder.durable(COLA + ".dlq").build();
        return new Declarables(ventas, dlx, cola, dlq,
                BindingBuilder.bind(cola).to(ventas).with(Ventas.CLAVE_CONFIRMADA),
                BindingBuilder.bind(dlq).to(dlx).with(COLA));
    }

    @Bean
    public MessageConverter conversorJson(ObjectMapper json) {
        Jackson2JsonMessageConverter conversor = new Jackson2JsonMessageConverter(json);
        conversor.setAlwaysConvertToInferredType(true);
        return conversor;
    }
}
