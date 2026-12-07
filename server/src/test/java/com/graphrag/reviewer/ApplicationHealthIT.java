package com.graphrag.reviewer;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Boots the full application against real Neo4j and PostgreSQL containers and checks that the
 * actuator health endpoint reports both stores. Skipped automatically when Docker is not available.
 */
@IntegrationTest
class ApplicationHealthIT {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void healthIsUpWithNeo4jAndPostgres() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Correlation-Id"))
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.neo4j.status").value("UP"))
                .andExpect(jsonPath("$.components.db.status").value("UP"));
    }
}
