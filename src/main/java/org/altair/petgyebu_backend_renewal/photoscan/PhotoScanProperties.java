package org.altair.petgyebu_backend_renewal.photoscan;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("petgyebu.photo-scan")
public record PhotoScanProperties(String apiKey, String model, int dailyLimit) {

    static final String DEFAULT_MODEL = "claude-haiku-5-5";
    static final int DEFAULT_DAILY_LIMIT = 30;

    public PhotoScanProperties {
        if (model == null || model.isBlank()) {
            model = DEFAULT_MODEL;
        }
        if (dailyLimit <= 0) {
            dailyLimit = DEFAULT_DAILY_LIMIT;
        }
    }

    // API 키가 로그·예외 메시지에 남지 않도록 값을 뺀다.
    @Override
    public String toString() {
        return "PhotoScanProperties[apiKey=***, model=" + model + ", dailyLimit=" + dailyLimit + "]";
    }
}
