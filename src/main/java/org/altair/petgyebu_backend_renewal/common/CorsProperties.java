package org.altair.petgyebu_backend_renewal.common;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

// 웹 클라이언트(앱인토스 미니앱)의 허용 Origin 목록. 비어 있으면 CORS를 켜지 않아 네이티브 앱에는 영향이 없다.
@ConfigurationProperties("petgyebu.cors")
public record CorsProperties(List<String> allowedOrigins) {

    public CorsProperties {
        allowedOrigins = allowedOrigins == null ? List.of()
                : allowedOrigins.stream().map(String::strip).filter(origin -> !origin.isEmpty()).toList();
        // setAllowedOrigins(["*"])는 모든 Origin을 허용하므로 값을 보여 주지 않는 고정 메시지로 기동을 멈춘다.
        if (allowedOrigins.stream().anyMatch(origin -> origin.contains("*"))) {
            throw new IllegalArgumentException("petgyebu.cors.allowed-origins must not contain a wildcard");
        }
    }
}
