package com.graphrag.reviewer.config;

import com.graphrag.reviewer.graph.MethodNodeRepository;
import com.graphrag.reviewer.persistence.CodeRepositoryRepository;
import jakarta.persistence.EntityManagerFactory;
import org.neo4j.driver.Driver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.data.neo4j.core.DatabaseSelectionProvider;
import org.springframework.data.neo4j.core.transaction.Neo4jTransactionManager;
import org.springframework.data.neo4j.repository.config.EnableNeo4jRepositories;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Wires the two stores side by side, each with its own transaction manager.
 *
 * <p>Spring Boot's JPA and Neo4j auto-configurations both register a bean named
 * {@code transactionManager}, each only if no transaction manager exists yet — so with both on the
 * classpath one silently backs off and one store ends up running its repositories under the other's
 * transaction manager. Declaring both explicitly removes that ordering accident:
 * <ul>
 *   <li>{@code transactionManager} (primary) — JPA/PostgreSQL; plain {@code @Transactional} uses it.</li>
 *   <li>{@value #NEO4J_TX} — Neo4j; graph repositories use it, and graph-writing services opt in with
 *       {@code @Transactional(PersistenceConfig.NEO4J_TX)}.</li>
 * </ul>
 * There is deliberately no distributed (XA) transaction across the two: the graph is derived data
 * that can always be rebuilt by re-indexing, so each store commits independently and the indexing
 * job's status in PostgreSQL records whether the graph write finished.
 */
@Configuration(proxyBeanMethods = false)
@EnableJpaRepositories(basePackageClasses = CodeRepositoryRepository.class)
@EnableNeo4jRepositories(basePackageClasses = MethodNodeRepository.class, transactionManagerRef = PersistenceConfig.NEO4J_TX)
public class PersistenceConfig {

    public static final String NEO4J_TX = "neo4jTransactionManager";

    @Bean
    @Primary
    public PlatformTransactionManager transactionManager(EntityManagerFactory entityManagerFactory) {
        return new JpaTransactionManager(entityManagerFactory);
    }

    @Bean(NEO4J_TX)
    public Neo4jTransactionManager neo4jTransactionManager(Driver driver, DatabaseSelectionProvider databaseSelectionProvider) {
        return Neo4jTransactionManager.with(driver)
                .withDatabaseSelectionProvider(databaseSelectionProvider)
                .build();
    }
}
