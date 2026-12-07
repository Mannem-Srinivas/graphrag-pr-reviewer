package com.graphrag.reviewer.graph;

import org.springframework.data.neo4j.core.Neo4jClient;

/**
 * Small hand-built code graph used by graph and GraphRAG tests:
 *
 * <pre>
 * Controller.handle --CALLS--> OrderService.place --CALLS--> Repo.save
 * Api.call --CALLS--> Controller.handle          (2 hops upstream of place)
 * OrderService.place --CALLS(unresolved)--> Audit.log
 * FastOrderService --EXTENDS--> OrderService --IMPLEMENTS--> Service
 * Controller.java --IMPORTS--> OrderService.java
 * </pre>
 */
final class GraphFixture {

    private GraphFixture() {
    }

    static String methodId(String repoId, String sig) {
        return MethodNode.idFor(repoId, sig);
    }

    static void create(Neo4jClient client, String repoId) {
        client.query("""
                MERGE (r:Repository {id: $repo}) SET r.url = 'https://github.com/acme/' + $repo, r.owner = 'acme', r.name = $repo
                WITH r
                UNWIND [
                  {path: 'src/main/java/acme/OrderService.java', pkg: 'acme'},
                  {path: 'src/main/java/acme/FastOrderService.java', pkg: 'acme'},
                  {path: 'src/main/java/acme/Controller.java', pkg: 'acme'},
                  {path: 'src/main/java/acme/Api.java', pkg: 'acme'},
                  {path: 'src/main/java/acme/Repo.java', pkg: 'acme'},
                  {path: 'src/main/java/acme/Audit.java', pkg: 'acme'},
                  {path: 'src/main/java/acme/Service.java', pkg: 'acme'}
                ] AS f
                MERGE (file:File {id: $repo + ':' + f.path})
                  SET file.repoId = $repo, file.path = f.path, file.packageName = f.pkg
                MERGE (r)-[:HAS_FILE]->(file)
                """).bind(repoId).to("repo").run();
        client.query("""
                UNWIND [
                  {name: 'OrderService', kind: 'CLASS', file: 'OrderService.java', s: 1, e: 40},
                  {name: 'FastOrderService', kind: 'CLASS', file: 'FastOrderService.java', s: 1, e: 20},
                  {name: 'Controller', kind: 'CLASS', file: 'Controller.java', s: 1, e: 30},
                  {name: 'Api', kind: 'CLASS', file: 'Api.java', s: 1, e: 15},
                  {name: 'Repo', kind: 'INTERFACE', file: 'Repo.java', s: 1, e: 10},
                  {name: 'Audit', kind: 'CLASS', file: 'Audit.java', s: 1, e: 10},
                  {name: 'Service', kind: 'INTERFACE', file: 'Service.java', s: 1, e: 5}
                ] AS c
                MATCH (file:File {id: $repo + ':src/main/java/acme/' + c.file})
                MERGE (cls:Class {id: $repo + ':acme.' + c.name})
                  SET cls.repoId = $repo, cls.name = c.name, cls.fullName = 'acme.' + c.name, cls.kind = c.kind,
                      cls.filePath = file.path, cls.startLine = c.s, cls.endLine = c.e, cls.annotations = []
                MERGE (file)-[:DECLARES]->(cls)
                """).bind(repoId).to("repo").run();
        client.query("""
                UNWIND [
                  {cls: 'OrderService', sig: 'place(java.lang.String,int)', name: 'place', s: 10, e: 25, hash: 'h-place'},
                  {cls: 'OrderService', sig: 'cancel(long)', name: 'cancel', s: 27, e: 35, hash: 'h-cancel'},
                  {cls: 'Controller', sig: 'handle(java.lang.String)', name: 'handle', s: 8, e: 20, hash: 'h-handle'},
                  {cls: 'Api', sig: 'call()', name: 'call', s: 5, e: 12, hash: 'h-call'},
                  {cls: 'Repo', sig: 'save(java.lang.Object)', name: 'save', s: 3, e: 3, hash: 'h-save'},
                  {cls: 'Audit', sig: 'log(java.lang.String)', name: 'log', s: 4, e: 8, hash: 'h-log'}
                ] AS m
                MATCH (cls:Class {id: $repo + ':acme.' + m.cls})
                MERGE (method:Method {id: $repo + ':acme.' + m.cls + '.' + m.sig})
                  SET method.repoId = $repo, method.filePath = cls.filePath, method.name = m.name,
                      method.signature = m.sig, method.fqSignature = 'acme.' + m.cls + '.' + m.sig,
                      method.returnType = 'void', method.parameters = [], method.annotations = [],
                      method.startLine = m.s, method.endLine = m.e, method.contentHash = m.hash
                MERGE (cls)-[:HAS_METHOD]->(method)
                """).bind(repoId).to("repo").run();
        client.query("""
                UNWIND [
                  {from: 'Controller.handle(java.lang.String)', to: 'OrderService.place(java.lang.String,int)', resolved: true},
                  {from: 'Api.call()', to: 'Controller.handle(java.lang.String)', resolved: true},
                  {from: 'OrderService.place(java.lang.String,int)', to: 'Repo.save(java.lang.Object)', resolved: true},
                  {from: 'OrderService.place(java.lang.String,int)', to: 'Audit.log(java.lang.String)', resolved: false}
                ] AS c
                MATCH (a:Method {id: $repo + ':acme.' + c.from}), (b:Method {id: $repo + ':acme.' + c.to})
                MERGE (a)-[rel:CALLS]->(b) SET rel.resolved = c.resolved
                """).bind(repoId).to("repo").run();
        client.query("""
                MATCH (fast:Class {id: $repo + ':acme.FastOrderService'}), (os:Class {id: $repo + ':acme.OrderService'}),
                      (svc:Class {id: $repo + ':acme.Service'})
                MERGE (fast)-[:EXTENDS]->(os)
                MERGE (os)-[:IMPLEMENTS]->(svc)
                WITH 1 AS ignored
                MATCH (cf:File {id: $repo + ':src/main/java/acme/Controller.java'}),
                      (of:File {id: $repo + ':src/main/java/acme/OrderService.java'})
                MERGE (cf)-[:IMPORTS]->(of)
                """).bind(repoId).to("repo").run();
    }
}
