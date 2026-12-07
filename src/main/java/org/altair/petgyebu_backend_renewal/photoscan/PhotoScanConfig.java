package org.altair.petgyebu_backend_renewal.photoscan;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PhotoScanProperties.class)
public class PhotoScanConfig {

    // 키가 비어 있어도 빈은 만든다. 사진 읽기만 503이 되고 나머지 API는 정상이다.
    @Bean
    PhotoReader photoReader(PhotoScanProperties properties) {
        return new ClaudePhotoReader(properties);
    }
}
