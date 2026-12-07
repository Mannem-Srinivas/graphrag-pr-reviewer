/**
 * Neo4j code knowledge graph: node entities, Spring Data repositories, Cypher traversal queries and
 * schema constraints.
 *
 * <p><b>Why the {@code @Node} records have no relationship fields.</b> Spring Data Neo4j loads every
 * mapped relationship reachable from a loaded entity. In a code graph, mapping {@code CALLS} or
 * {@code HAS_FILE} would make a single {@code findById} pull in most of the repository. Instead:
 * <ul>
 *   <li>writes go through batched {@code UNWIND ... MERGE} Cypher (one round trip per batch), and</li>
 *   <li>traversals are explicit, bounded Cypher in {@link com.graphrag.reviewer.graph.GraphTraversalRepository}
 *       that return small view records.</li>
 * </ul>
 * The entities remain useful for simple property lookups through the derived-query repositories.
 *
 * <p>Relationships: {@code (:Repository)-[:HAS_FILE]->(:File)-[:DECLARES]->(:Class)-[:HAS_METHOD]->(:Method)},
 * {@code (:Class)-[:EXTENDS|IMPLEMENTS]->(:Class)}, {@code (:File)-[:IMPORTS]->(:File)},
 * {@code (:Method)-[:CALLS {resolved}]->(:Method)}.
 */
package com.graphrag.reviewer.graph;
