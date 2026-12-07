package com.graphrag.reviewer.parser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.graphrag.reviewer.graph.ClassKind;
import com.graphrag.reviewer.parser.ParsedRepository.ParsedCall;
import com.graphrag.reviewer.parser.ParsedRepository.ParsedMethod;
import com.graphrag.reviewer.parser.ParsedRepository.ParsedType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class JavaSourceParserTest {

    private static final String REPO = "acme~shop";
    private static final String PKG = "com.acme.shop.";
    private static ParsedRepository parsed;

    @BeforeAll
    static void parseFixture() throws IOException {
        Path root = Path.of("src/test/resources/fixtures/shop").toAbsolutePath();
        List<String> files;
        try (Stream<Path> walk = Files.walk(root)) {
            files = walk.filter(p -> p.toString().endsWith(".java"))
                    .map(p -> root.relativize(p).toString().replace('\\', '/'))
                    .sorted()
                    .toList();
        }
        ExtractedSources sources = new ExtractedSources(root, files, Set.of(root.resolve("src/main/java")), 0, false);
        parsed = new JavaSourceParser().parse(REPO, sources);
    }

    private static String method(String typeAndSignature) {
        return REPO + ":" + PKG + typeAndSignature;
    }

    @Test
    void skipsUnparseableFilesAndKeepsGoing() {
        assertThat(parsed.skippedFiles()).extracting(ParsedRepository.SkippedFile::path)
                .containsExactly("src/main/java/com/acme/shop/Broken.java");
        assertThat(parsed.files()).hasSize(8);
    }

    @Test
    void extractsTypesWithKinds() {
        Map<String, ClassKind> kinds = parsed.types().stream()
                .collect(Collectors.toMap(ParsedType::name, ParsedType::kind));
        assertThat(kinds).containsEntry("Order", ClassKind.RECORD)
                .containsEntry("Status", ClassKind.ENUM)
                .containsEntry("Service", ClassKind.INTERFACE)
                .containsEntry("OrderRepository", ClassKind.INTERFACE)
                .containsEntry("OrderService", ClassKind.CLASS)
                .containsEntry("FastOrderService", ClassKind.CLASS);
        ParsedType orderService = parsed.types().stream().filter(t -> t.name().equals("OrderService")).findFirst().orElseThrow();
        assertThat(orderService.id()).isEqualTo(REPO + ":" + PKG + "service.OrderService");
        assertThat(orderService.filePath()).isEqualTo("src/main/java/com/acme/shop/service/OrderService.java");
        assertThat(orderService.embeddingText()).contains("implements Service", "Coordinates order placement", "place(String, int)");
    }

    @Test
    void extractsMethodsWithQualifiedSignaturesLinesAndJavadocSummary() {
        ParsedMethod place = parsed.methods().stream()
                .filter(m -> m.id().equals(method("service.OrderService.place(java.lang.String,int)")))
                .findFirst().orElseThrow();
        assertThat(place.signature()).isEqualTo("place(String, int)");
        assertThat(place.returnType()).isEqualTo("Order");
        assertThat(place.parameters()).containsExactly("String id", "int quantity");
        assertThat(place.startLine()).isEqualTo(20);
        assertThat(place.endLine()).isEqualTo(26);
        assertThat(place.summary()).isEqualTo("Places an order.");
        assertThat(place.sourceText()).contains("/**", "repository.save(order);");
        assertThat(place.contentHash()).hasSize(64);

        assertThat(parsed.methods()).extracting(ParsedMethod::id)
                .contains(method("service.OrderService.OrderService(com.acme.shop.repo.OrderRepository,com.acme.shop.service.AuditLog)"),
                        method("model.Status.isFinal()"),
                        method("model.Order.hasItems()"));
    }

    @Test
    void resolvesCallsAndFallsBackForUnresolvableOnes() {
        Map<String, ParsedCall> calls = parsed.calls().stream()
                .collect(Collectors.toMap(c -> c.fromMethodId() + " -> " + c.toMethodId(), Function.identity()));
        String place = method("service.OrderService.place(java.lang.String,int)");

        assertThat(calls).containsKeys(
                place + " -> " + method("service.OrderService.validate(com.acme.shop.model.Order)"),
                place + " -> " + method("repo.OrderRepository.save(com.acme.shop.model.Order)"),
                place + " -> " + method("service.AuditLog.log(java.lang.String)"),
                method("service.OrderService.validate(com.acme.shop.model.Order)") + " -> " + method("model.Order.hasItems()"),
                method("service.FastOrderService.place(java.lang.String,int)") + " -> " + place);
        assertThat(calls.values()).filteredOn(c -> c.fromMethodId().equals(place)).allMatch(ParsedCall::resolved);
        assertThat(calls).containsKey(
                method("service.FastOrderService.FastOrderService(com.acme.shop.repo.OrderRepository,com.acme.shop.service.AuditLog)")
                        + " -> "
                        + method("service.OrderService.OrderService(com.acme.shop.repo.OrderRepository,com.acme.shop.service.AuditLog)"));

        // Metrics is a library type that is not on the solver path: matched by name + arity, flagged unresolved.
        ParsedCall guessed = calls.get(method("service.AuditLog.log(java.lang.String)") + " -> " + method("util.Recorder.record(java.lang.String)"));
        assertThat(guessed).isNotNull();
        assertThat(guessed.resolved()).isFalse();
        assertThat(parsed.resolvedCallCount()).isEqualTo(parsed.calls().size() - 1);
    }

    @Test
    void linksInheritanceAndImports() {
        assertThat(parsed.typeEdges()).extracting(e -> e.fromClassId().substring(REPO.length() + 1 + PKG.length()),
                        e -> e.toClassId().substring(REPO.length() + 1 + PKG.length()), ParsedRepository.ParsedTypeEdge::type)
                .containsExactlyInAnyOrder(
                        tuple("service.OrderService", "service.Service", "IMPLEMENTS"),
                        tuple("service.FastOrderService", "service.OrderService", "EXTENDS"));

        String orderServiceFile = REPO + ":src/main/java/com/acme/shop/service/OrderService.java";
        assertThat(parsed.imports()).filteredOn(i -> i.fromFileId().equals(orderServiceFile))
                .extracting(ParsedRepository.ParsedImport::toFileId)
                .containsExactlyInAnyOrder(REPO + ":src/main/java/com/acme/shop/model/Order.java",
                        REPO + ":src/main/java/com/acme/shop/repo/OrderRepository.java");
    }

    @Test
    void firstSentenceHelper() {
        assertThat(JavaSourceParser.firstSentence("  Does a thing.  And more.\n")).isEqualTo("Does a thing.");
        assertThat(JavaSourceParser.firstSentence("No period")).isEqualTo("No period");
    }
}
