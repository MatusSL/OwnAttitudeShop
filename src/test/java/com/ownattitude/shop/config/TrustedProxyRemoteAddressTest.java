package com.ownattitude.shop.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.images.builder.Transferable;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@org.testcontainers.junit.jupiter.Testcontainers(disabledWithoutDocker = true)
class TrustedProxyRemoteAddressTest {
    private static final String COMPOSE_PROXY_CIDR = "172.30.248.2/32";
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Test
    void bootTrustsOnlyMeasuredNginxPeerAndUsesNginxAddressNotSuppliedForwardedAddress() throws Exception {
        int port = availablePort();
        org.testcontainers.Testcontainers.exposeHostPorts(port);
        // The 443 server block is tested over plain HTTP: TLS is irrelevant to the forwarded-header behavior.
        String nginxConf = Files.readString(Path.of("docker/nginx/templates/default.conf.template"));
        nginxConf = replaceRequired(nginxConf, "server app:8080;", "server host.testcontainers.internal:" + port + ";");
        nginxConf = replaceRequired(nginxConf, "listen 443 ssl;", "listen 443;");
        nginxConf = replaceRequired(nginxConf, "http2 on;", "");
        nginxConf = replaceRequired(nginxConf, "ssl_certificate     /etc/letsencrypt/live/${DOMAIN}/fullchain.pem;", "");
        nginxConf = replaceRequired(nginxConf, "ssl_certificate_key /etc/letsencrypt/live/${DOMAIN}/privkey.pem;", "");
        nginxConf = replaceRequired(nginxConf, "${DOMAIN}", "localhost");
        nginxConf = replaceRequired(nginxConf, "add_header X-Upstream $upstream_addr always;",
                "add_header X-Upstream $upstream_addr always;\n    add_header X-Nginx-Remote-Addr $remote_addr always;");

        try (GenericContainer<?> nginx = new GenericContainer<>(DockerImageName.parse("nginx:stable-alpine"))
                .withExposedPorts(443)
                .withCopyToContainer(Transferable.of(nginxConf.getBytes(StandardCharsets.UTF_8), 0644),
                        "/etc/nginx/conf.d/default.conf")) {
            nginx.start();

            ConfigurableApplicationContext app = startBoot(port, COMPOSE_PROXY_CIDR);
            String measuredPeer;
            try {
                HttpResponse<String> first = proxiedAddress(nginx);
                assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
                measuredPeer = first.body();
                assertThat(measuredPeer).matches("[0-9a-fA-F:.]+");
                assertThat(measuredPeer).isNotEqualTo("198.51.100.77");
                String nginxRemoteAddr = first.headers().firstValue("X-Nginx-Remote-Addr").orElseThrow();
                assertThat(nginxRemoteAddr).isNotEqualTo(measuredPeer);
                System.out.println("Observed Boot TCP peer: " + measuredPeer
                        + "; Nginx $remote_addr: " + nginxRemoteAddr);
            } finally {
                app.close();
            }

            String measuredCidr = measuredPeer.contains(":") ? measuredPeer + "/128" : measuredPeer + "/32";
            app = startBoot(port, measuredCidr);
            try {
                HttpResponse<String> response = proxiedAddress(nginx);
                String nginxRemoteAddr = response.headers().firstValue("X-Nginx-Remote-Addr").orElseThrow();
                System.out.println("Observed Boot TCP peer: " + measuredPeer
                        + "; Nginx $remote_addr: " + nginxRemoteAddr);
                assertThat(response.statusCode()).isEqualTo(200);
                assertThat(nginxRemoteAddr).isNotEqualTo(measuredPeer);
                assertThat(response.body()).isEqualTo(nginxRemoteAddr);
                assertThat(response.body()).isNotEqualTo("198.51.100.77");
            } finally {
                app.close();
            }
        }
    }

    private static ConfigurableApplicationContext startBoot(int port, String trustedProxyCidr) {
        return new SpringApplicationBuilder(TestApplication.class)
                .properties(Map.of(
                        "server.port", port,
                        "server.address", "0.0.0.0",
                        "server.forward-headers-strategy", "native",
                        "server.tomcat.remoteip.internal-proxies", trustedProxyCidr,
                        "spring.main.banner-mode", "off",
                        "logging.level.root", "ERROR"))
                .run();
    }

    private static HttpResponse<String> proxiedAddress(GenericContainer<?> nginx) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        "http://" + nginx.getHost() + ":" + nginx.getMappedPort(443) + "/address"))
                .header("X-Forwarded-For", "198.51.100.77")
                .GET().build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static String replaceRequired(String text, String target, String replacement) {
        assertThat(text).as("nginx template no longer contains: " + target).contains(target);
        return text.replace(target, replacement);
    }

    private static int availablePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
            "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration",
            "org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration",
            "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration",
            "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
            "org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterAutoConfiguration",
            "org.springframework.boot.security.autoconfigure.actuate.web.servlet.ManagementWebSecurityAutoConfiguration"
    })
    static class TestApplication {
        @Bean
        AddressController addressController() {
            return new AddressController();
        }
    }

    @RestController
    static class AddressController {
        @GetMapping("/address")
        String address(jakarta.servlet.http.HttpServletRequest request) {
            return request.getRemoteAddr();
        }
    }
}
