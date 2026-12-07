package com.graphrag.reviewer.graph;

/**
 * Why a node is part of an impact subgraph. Declared in priority order: when a node is reached for
 * several reasons (a seed method that also calls another seed), the earliest role wins.
 */
public enum ImpactRole {
    /** A starting method: changed by the pull request (review) or matched by vector search (chat). */
    SEED,
    /** Calls a seed method, directly or within the hop limit (upstream blast radius). */
    CALLER,
    /** Called by a seed method (downstream dependencies the change relies on). */
    CALLEE,
    /** Type that declares a seed method. */
    DECLARING_TYPE,
    /** Subclass or implementer of a declaring type; may inherit or override the changed behaviour. */
    SUBTYPE,
    /** File that contains a seed method. */
    SEED_FILE,
    /** File that imports the file of a seed method. */
    IMPORTER
}
