package com.handigital.talenthiring.notificationservice.discovery;

import com.handigital.talenthiring.notificationservice.config.EurekaRegistryClientConfig;
import com.netflix.discovery.EurekaClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Without EUREKA_CLIENT_ENABLED (native runs, every other test) the service runs
 * as before: no Eureka client, no registry credentials needed, health unchanged.
 */
@SpringBootTest
@AutoConfigureMockMvc
class EurekaDisabledByDefaultTest {

    @Autowired
    ApplicationContext context;

    @Autowired
    MockMvc mockMvc;

    @Test
    void noEurekaClientAndNoCredentialsRequired() {
        assertThat(context.getEnvironment().getProperty("eureka.client.enabled")).isEqualTo("false");
        assertThat(context.getBeansOfType(EurekaClient.class)).isEmpty();
        // The credentials configuration (and its fail-fast check) is not even loaded.
        assertThat(context.getBeansOfType(EurekaRegistryClientConfig.class)).isEmpty();
        assertThat(context.getBeansOfType(EurekaRegistryClientConfig.RegistryCredentials.class)).isEmpty();
    }

    @Test
    void healthIsUnchanged() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }
}
