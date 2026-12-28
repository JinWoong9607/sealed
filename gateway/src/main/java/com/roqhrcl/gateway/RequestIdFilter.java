package com.roqhrcl.gateway;

import com.roqhrcl.common.observability.RequestTrace;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class RequestIdFilter implements WebFilter {
    private static final Logger log = LoggerFactory.getLogger(RequestIdFilter.class);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String incoming = exchange.getRequest().getHeaders().getFirst(RequestTrace.HEADER);
        String traceId = RequestTrace.normalizeOrGenerate(incoming);
        long startNanos = System.nanoTime();

        var mutatedRequest = exchange.getRequest().mutate()
                .headers(headers -> headers.set(RequestTrace.HEADER, traceId))
                .build();
        var mutatedExchange = exchange.mutate().request(mutatedRequest).build();
        mutatedExchange.getResponse().getHeaders().set(RequestTrace.HEADER, traceId);

        String method = mutatedRequest.getMethod().name();
        String path = mutatedRequest.getURI().getPath();
        return chain.filter(mutatedExchange).doFinally(signal -> {
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
            var status = mutatedExchange.getResponse().getStatusCode();
            MDC.put(RequestTrace.MDC_KEY, traceId);
            try {
                log.info("HTTP {} {} status={} durationMs={}", method, path,
                        status != null ? status.value() : 0, durationMs);
            } finally {
                MDC.remove(RequestTrace.MDC_KEY);
            }
        });
    }
}
