package org.altair.petgyebu_backend_renewal.common;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
@SpringBootTest(properties = "petgyebu.cors.allowed-origins=https://petgyebu.apps.tossmini.com, ,")
@AutoConfigureMockMvc
class CorsApiTests {

    static final String TOSS_ORIGIN = "https://petgyebu.apps.tossmini.com";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired MockMvc mvc;

    ResultActions preflight(String origin) throws Exception {
        return mvc.perform(options("/api/v1/home")
                .header("Origin", origin)
                .header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", "authorization"));
    }

    @Test
    void preflightFromAllowedOriginSucceeds() throws Exception {
        preflight(TOSS_ORIGIN).andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", TOSS_ORIGIN))
                .andExpect(header().string("Access-Control-Allow-Headers", "authorization"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
    }

    @Test
    void otherOriginGetsNoCorsHeaders() throws Exception {
        preflight("https://evil.example").andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }
}
