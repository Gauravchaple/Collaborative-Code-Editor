package com.codecollab.websocket;

import com.codecollab.security.AllowedOriginResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

import java.util.List;

@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final StompAuthChannelInterceptor stompAuthChannelInterceptor;
    private final StompOutboundAuthChannelInterceptor stompOutboundAuthChannelInterceptor;
    private final List<String> allowedOrigins;

    public WebSocketConfig(StompAuthChannelInterceptor stompAuthChannelInterceptor,
                           StompOutboundAuthChannelInterceptor stompOutboundAuthChannelInterceptor) {
        this(stompAuthChannelInterceptor, stompOutboundAuthChannelInterceptor, "http://localhost:5173");
    }

    @Autowired
    public WebSocketConfig(
            StompAuthChannelInterceptor stompAuthChannelInterceptor,
            StompOutboundAuthChannelInterceptor stompOutboundAuthChannelInterceptor,
            @Value("${codecollab.cors.allowed-origins:http://localhost:5173}") String rawAllowedOrigins) {
        this.stompAuthChannelInterceptor = stompAuthChannelInterceptor;
        this.stompOutboundAuthChannelInterceptor = stompOutboundAuthChannelInterceptor;
        this.allowedOrigins = AllowedOriginResolver.resolveAllowedOrigins(rawAllowedOrigins);
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry config) {
        // Destination prefixes for outgoing messages to subscribers
        config.enableSimpleBroker("/topic", "/queue");
        // Application destination prefix for incoming messages from clients
        config.setApplicationDestinationPrefixes("/app");
        config.setUserDestinationPrefix("/user");
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        // Cap inbound STOMP message size (1 MB allows 512 KB source files + JSON framing safely)
        registration.setMessageSizeLimit(1024 * 1024);
        registration.setSendBufferSizeLimit(1024 * 1024);
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        String[] originArray = allowedOrigins.toArray(String[]::new);

        // Plain WebSocket endpoint and SockJS fallback endpoint using explicit origin allowlist
        registry.addEndpoint("/ws")
                .setAllowedOrigins(originArray);

        registry.addEndpoint("/ws")
                .setAllowedOrigins(originArray)
                .withSockJS();
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(stompAuthChannelInterceptor);
    }

    @Override
    public void configureClientOutboundChannel(ChannelRegistration registration) {
        registration.interceptors(stompOutboundAuthChannelInterceptor);
    }
}
