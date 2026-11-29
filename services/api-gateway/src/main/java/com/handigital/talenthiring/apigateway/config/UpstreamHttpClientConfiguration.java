package com.handigital.talenthiring.apigateway.config;

import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.JdkClientHttpRequestFactoryBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.http.HttpClient;

/**
 * The HTTP client the gateway proxies with: Spring Boot's JDK client, pinned to
 * HTTP/1.1.
 *
 * <p>The JDK client prefers HTTP/2 and, on a cleartext {@code http://} upstream,
 * asks for it on every request with {@code Connection: Upgrade, HTTP2-Settings}
 * and {@code Upgrade: h2c}. Tomcat (the Java services) ignores that, but the
 * legacy backend's Uvicorn rejects such a request when it has a body
 * (400 "Invalid HTTP request received"), so the legacy POST routes failed. Every
 * upstream speaks plain HTTP/1.1 on the private network, so nothing is lost.
 *
 * <p>Replaces Boot's default builder bean only; timeouts and redirects still come
 * from {@code spring.http.clients.*}.
 */
@Configuration(proxyBeanMethods = false)
public class UpstreamHttpClientConfiguration {

    @Bean
    public JdkClientHttpRequestFactoryBuilder clientHttpRequestFactoryBuilder() {
        return ClientHttpRequestFactoryBuilder.jdk()
                .withHttpClientCustomizer(builder -> builder.version(HttpClient.Version.HTTP_1_1));
    }
}
