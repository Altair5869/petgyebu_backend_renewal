package org.altair.petgyebu_backend_renewal.support;

import java.nio.file.Path;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.utility.DockerImageName;

// nori 플러그인이 든 ES 이미지를 Dockerfile로 빌드해 쓴다. 이미지는 삭제하지 않아 빌드 결과가 재사용된다.
public final class NoriElasticsearch {

    private NoriElasticsearch() {
    }

    public static ElasticsearchContainer container() {
        DockerImageName image = DockerImageName.parse(
                        new ImageFromDockerfile("petgyebu-es-nori:9.4.5", false)
                                .withDockerfile(Path.of("docker/elasticsearch/Dockerfile"))
                                .get())
                .asCompatibleSubstituteFor("docker.elastic.co/elasticsearch/elasticsearch");
        return new ElasticsearchContainer(image)
                .withEnv("xpack.security.enabled", "false")
                .withEnv("discovery.type", "single-node")
                .withEnv("action.auto_create_index", "false")
                .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m");
    }
}
