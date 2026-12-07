/**
 * PostgreSQL operational data via Spring Data JPA: repository configs, indexing jobs, review audit
 * logs and webhook deliveries.
 *
 * <p>The schema is owned by Flyway ({@code db/migration}); Hibernate only validates it
 * ({@code ddl-auto: validate}), so a mismatch between entities and tables fails at startup rather
 * than at the first query. Entities reference their repository by id column instead of a
 * {@code @ManyToOne}: async workers run outside any web request (and {@code open-in-view} is off),
 * so lazy associations would be a source of {@code LazyInitializationException} for no benefit —
 * the foreign key is still enforced by the database.
 */
package com.graphrag.reviewer.persistence;
