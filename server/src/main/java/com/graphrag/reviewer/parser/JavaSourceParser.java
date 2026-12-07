package com.graphrag.reviewer.parser;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ParserConfiguration.LanguageLevel;
import com.github.javaparser.TokenRange;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.AnnotationDeclaration;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.comments.Comment;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithImplements;
import com.github.javaparser.ast.stmt.ExplicitConstructorInvocationStmt;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.resolution.declarations.ResolvedMethodLikeDeclaration;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.CombinedTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.JavaParserTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import com.graphrag.reviewer.graph.ClassKind;
import com.graphrag.reviewer.graph.ClassNode;
import com.graphrag.reviewer.graph.FileNode;
import com.graphrag.reviewer.graph.MethodNode;
import com.graphrag.reviewer.parser.ParsedRepository.ParsedCall;
import com.graphrag.reviewer.parser.ParsedRepository.ParsedFile;
import com.graphrag.reviewer.parser.ParsedRepository.ParsedImport;
import com.graphrag.reviewer.parser.ParsedRepository.ParsedMethod;
import com.graphrag.reviewer.parser.ParsedRepository.ParsedType;
import com.graphrag.reviewer.parser.ParsedRepository.ParsedTypeEdge;
import com.graphrag.reviewer.parser.ParsedRepository.SkippedFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Turns Java sources into graph rows using JavaParser and its symbol solver.
 *
 * <p><b>Two passes.</b> Pass 1 parses every file and records all declarations (types, methods,
 * constructors) with their deterministic ids. Pass 2 resolves references — calls, inheritance and
 * imports — against that complete index, so an edge can point at a method in a file parsed later.
 *
 * <p><b>Call resolution.</b> The symbol solver (reflection for the JDK + the repository's own source
 * roots) gives an exact target for most calls; those edges are {@code resolved:true}. Library types are
 * not on the solver's path (we never download dependencies), so calls through them fail to resolve. For
 * those, the parser falls back to methods in the repository with the same name and argument count
 * (preferring the caller's own type), records them as {@code resolved:false}, and gives up when more
 * than {@value #MAX_FALLBACK_TARGETS} candidates make the guess meaningless. The flag lets prompts and
 * the UI treat guessed edges with less confidence.
 *
 * <p><b>Robustness.</b> A file that fails to parse is recorded as skipped and indexing continues;
 * resolution errors (including the occasional {@link StackOverflowError} on pathological generics) are
 * contained per call site.
 */
@Component
public class JavaSourceParser {

    private static final Logger log = LoggerFactory.getLogger(JavaSourceParser.class);

    static final int MAX_FALLBACK_TARGETS = 3;
    static final int MAX_SOURCE_CHARS = 4000;
    private static final int MAX_LISTED_MEMBERS = 40;

    public ParsedRepository parse(String repoId, ExtractedSources sources) {
        CombinedTypeSolver typeSolver = new CombinedTypeSolver(new ReflectionTypeSolver(true));
        ParserConfiguration solverConfig = new ParserConfiguration().setLanguageLevel(LanguageLevel.JAVA_21);
        sources.sourceRootDirs().stream()
                .filter(Files::isDirectory)
                .sorted()
                .forEach(dir -> typeSolver.add(new JavaParserTypeSolver(dir, solverConfig)));
        JavaParser parser = new JavaParser(new ParserConfiguration()
                .setLanguageLevel(LanguageLevel.JAVA_21)
                .setSymbolResolver(new JavaSymbolSolver(typeSolver)));

        Index index = new Index(repoId);
        for (String path : sources.javaFiles()) {
            parseFile(parser, sources.root(), path, index);
        }
        for (Unit unit : index.units) {
            linkUnit(unit, index);
        }
        return index.toResult();
    }

    // ---------------------------------------------------------------- pass 1: declarations

    private void parseFile(JavaParser parser, Path root, String path, Index index) {
        try {
            byte[] bytes = Files.readAllBytes(root.resolve(path));
            var result = parser.parse(new String(bytes, StandardCharsets.UTF_8));
            if (!result.isSuccessful() || result.getResult().isEmpty()) {
                String problem = result.getProblems().isEmpty() ? "parse failed" : result.getProblems().get(0).getMessage();
                index.skipped.add(new SkippedFile(path, firstLine(problem)));
                return;
            }
            CompilationUnit cu = result.getResult().get();
            String packageName = cu.getPackageDeclaration().map(p -> p.getNameAsString()).orElse("");
            Unit unit = new Unit(path, FileNode.idFor(index.repoId, path), packageName, cu);
            index.files.add(new ParsedFile(unit.fileId, path, packageName, sha256(bytes)));
            index.filesByPackage.computeIfAbsent(packageName, k -> new ArrayList<>()).add(unit.fileId);
            index.units.add(unit);
            for (TypeDeclaration<?> type : cu.findAll(TypeDeclaration.class)) {
                declareType(type, unit, index);
            }
        } catch (Exception | StackOverflowError e) {
            log.debug("Skipping {}: {}", path, e.toString());
            index.skipped.add(new SkippedFile(path, firstLine(e.getClass().getSimpleName() + ": " + e.getMessage())));
        }
    }

    private void declareType(TypeDeclaration<?> type, Unit unit, Index index) {
        if (type instanceof AnnotationDeclaration || !(type.isTopLevelType() || type.isNestedType())) {
            return;
        }
        String fullName = type.getFullyQualifiedName().orElse(null);
        if (fullName == null || index.typeIdByFullName.containsKey(fullName)) {
            return; // local type, or a duplicate fully-qualified name (e.g. the same class in two modules)
        }
        String typeId = ClassNode.idFor(index.repoId, fullName);
        index.typeIdByFullName.put(fullName, typeId);
        index.fileIdByTypeName.put(fullName, unit.fileId);
        index.typeIdsBySimpleName.computeIfAbsent(type.getNameAsString(), k -> new ArrayList<>()).add(typeId);
        unit.types.add(new TypeRef(type, typeId, fullName));

        List<String> memberSignatures = new ArrayList<>();
        for (BodyDeclaration<?> member : type.getMembers()) {
            if (member instanceof CallableDeclaration<?> callable) {
                ParsedMethod method = declareMethod(callable, typeId, fullName, unit, index);
                if (method != null) {
                    memberSignatures.add(method.signature());
                }
            } else if (member instanceof FieldDeclaration field && memberSignatures.size() < MAX_LISTED_MEMBERS) {
                field.getVariables().forEach(v -> memberSignatures.add(v.getTypeAsString() + " " + v.getNameAsString()));
            }
        }

        String embeddingText = typeEmbeddingText(type, fullName, memberSignatures);
        index.types.add(new ParsedType(typeId, unit.fileId, unit.path, type.getNameAsString(), fullName, kindOf(type),
                annotationNames(type.getAnnotations()), beginLine(type), endLine(type), sha256(embeddingText), embeddingText));
    }

    private ParsedMethod declareMethod(CallableDeclaration<?> callable, String typeId, String typeFullName, Unit unit, Index index) {
        String fqSignature = declaredSignature(callable, typeFullName);
        String methodId = MethodNode.idFor(index.repoId, fqSignature);
        if (index.methodIds.containsKey(methodId)) {
            return null;
        }
        String source = callable.getComment().map(Comment::toString).orElse("")
                + callable.getTokenRange().map(TokenRange::toString).orElseGet(callable::toString);
        String sourceText = truncate(source, MAX_SOURCE_CHARS);
        String returnType = callable instanceof MethodDeclaration m ? m.getType().asString() : typeFullName;
        List<String> parameters = callable.getParameters().stream()
                .map(p -> p.getType().asString() + (p.isVarArgs() ? "..." : "") + " " + p.getNameAsString())
                .toList();
        String summary = callable.getJavadoc()
                .map(javadoc -> firstSentence(javadoc.getDescription().toText()))
                .filter(s -> !s.isBlank())
                .orElse(null);

        ParsedMethod method = new ParsedMethod(methodId, typeId, unit.path, callable.getNameAsString(),
                callable.getSignature().asString(), fqSignature, returnType, parameters,
                annotationNames(callable.getAnnotations()), beginLine(callable), endLine(callable),
                sha256(sourceText), summary, sourceText);
        index.methods.add(method);
        index.methodIds.put(methodId, method);
        index.methodIdBySignature.put(fqSignature, methodId);
        index.methodsByTypeNameArity
                .computeIfAbsent(typeFullName + "#" + callable.getNameAsString() + "/" + callable.getParameters().size(),
                        k -> new ArrayList<>())
                .add(methodId);
        index.methodsByNameArity
                .computeIfAbsent(callable.getNameAsString() + "/" + callable.getParameters().size(), k -> new ArrayList<>())
                .add(method);
        unit.callables.add(new CallableRef(callable, methodId, typeId));
        return method;
    }

    private static String declaredSignature(CallableDeclaration<?> callable, String typeFullName) {
        try {
            ResolvedMethodLikeDeclaration resolved = callable instanceof MethodDeclaration m
                    ? m.resolve()
                    : ((ConstructorDeclaration) callable).resolve();
            return normalize(resolved.getQualifiedSignature());
        } catch (Exception | StackOverflowError e) {
            return normalize(typeFullName + "." + callable.getSignature().asString());
        }
    }

    // ---------------------------------------------------------------- pass 2: references

    private void linkUnit(Unit unit, Index index) {
        linkImports(unit, index);
        for (TypeRef type : unit.types) {
            linkSupertypes(type, unit, index);
        }
        for (CallableRef callable : unit.callables) {
            linkCalls(callable, index);
        }
    }

    private void linkImports(Unit unit, Index index) {
        for (ImportDeclaration imp : unit.cu.getImports()) {
            String name = imp.getNameAsString();
            List<String> targets = new ArrayList<>();
            if (imp.isAsterisk() && !imp.isStatic()) {
                targets.addAll(index.filesByPackage.getOrDefault(name, List.of()));
            } else {
                String typeName = imp.isStatic() && !imp.isAsterisk() ? qualifier(name) : name;
                String fileId = index.fileIdByTypeName.get(typeName);
                if (fileId != null) {
                    targets.add(fileId);
                }
            }
            targets.stream()
                    .filter(target -> !target.equals(unit.fileId))
                    .forEach(target -> index.imports.putIfAbsent(unit.fileId + "->" + target, new ParsedImport(unit.fileId, target)));
        }
    }

    private void linkSupertypes(TypeRef type, Unit unit, Index index) {
        if (type.declaration instanceof ClassOrInterfaceDeclaration declaration) {
            declaration.getExtendedTypes().forEach(t -> addTypeEdge(type.id, t, "EXTENDS", unit, index));
            declaration.getImplementedTypes().forEach(t -> addTypeEdge(type.id, t, "IMPLEMENTS", unit, index));
        } else if (type.declaration instanceof NodeWithImplements<?> implementing) {
            implementing.getImplementedTypes().forEach(t -> addTypeEdge(type.id, t, "IMPLEMENTS", unit, index));
        }
    }

    private void addTypeEdge(String fromId, ClassOrInterfaceType supertype, String edgeType, Unit unit, Index index) {
        String fullName = resolveTypeName(supertype, unit, index);
        String targetId = fullName == null ? null : index.typeIdByFullName.get(fullName);
        if (targetId != null && !targetId.equals(fromId)) {
            index.typeEdges.putIfAbsent(fromId + edgeType + targetId, new ParsedTypeEdge(fromId, targetId, edgeType));
        }
    }

    private String resolveTypeName(ClassOrInterfaceType type, Unit unit, Index index) {
        try {
            ResolvedType resolved = type.resolve();
            if (resolved.isReferenceType()) {
                return resolved.asReferenceType().getQualifiedName();
            }
        } catch (Exception | StackOverflowError e) {
            log.trace("Could not resolve supertype {} in {}", type, unit.path);
        }
        String scoped = type.getNameWithScope();
        if (index.typeIdByFullName.containsKey(scoped)) {
            return scoped;
        }
        String simple = type.getNameAsString();
        for (ImportDeclaration imp : unit.cu.getImports()) {
            if (!imp.isAsterisk() && !imp.isStatic() && imp.getNameAsString().endsWith("." + simple)) {
                return imp.getNameAsString();
            }
        }
        String samePackage = unit.packageName.isEmpty() ? simple : unit.packageName + "." + simple;
        if (index.typeIdByFullName.containsKey(samePackage)) {
            return samePackage;
        }
        List<String> bySimpleName = index.typeIdsBySimpleName.getOrDefault(simple, List.of());
        if (bySimpleName.size() == 1) {
            String id = bySimpleName.get(0);
            return id.substring(index.repoId.length() + 1);
        }
        return null;
    }

    private void linkCalls(CallableRef caller, Index index) {
        Node body = caller.declaration;
        for (MethodCallExpr call : body.findAll(MethodCallExpr.class)) {
            linkCall(caller, call::resolve, call.getNameAsString(), call.getArguments(), index);
        }
        for (ObjectCreationExpr creation : body.findAll(ObjectCreationExpr.class)) {
            linkCall(caller, creation::resolve, creation.getType().getNameAsString(), creation.getArguments(), index);
        }
        for (ExplicitConstructorInvocationStmt invocation : body.findAll(ExplicitConstructorInvocationStmt.class)) {
            linkCall(caller, invocation::resolve, null, invocation.getArguments(), index);
        }
    }

    private void linkCall(CallableRef caller, Supplier<? extends ResolvedMethodLikeDeclaration> resolver,
                          String name, NodeList<?> arguments, Index index) {
        try {
            ResolvedMethodLikeDeclaration target = resolver.get();
            String targetId = index.methodIdBySignature.get(normalize(target.getQualifiedSignature()));
            if (targetId == null) {
                String declaringType = target.declaringType().getQualifiedName();
                if (!index.typeIdByFullName.containsKey(declaringType)) {
                    return; // JDK or another resolvable non-repository type
                }
                List<String> sameShape = index.methodsByTypeNameArity
                        .getOrDefault(declaringType + "#" + target.getName() + "/" + target.getNumberOfParams(), List.of());
                targetId = sameShape.size() == 1 ? sameShape.get(0) : null;
            }
            if (targetId != null) {
                index.addCall(caller.methodId, targetId, true);
            }
            return;
        } catch (Exception | StackOverflowError e) {
            log.trace("Unresolved call {} in {}", name, caller.methodId);
        }
        if (name == null) {
            return;
        }
        List<ParsedMethod> candidates = index.methodsByNameArity.getOrDefault(name + "/" + arguments.size(), List.of());
        List<ParsedMethod> sameType = candidates.stream().filter(m -> m.classId().equals(caller.typeId)).toList();
        List<ParsedMethod> chosen = sameType.isEmpty() ? candidates : sameType;
        if (!chosen.isEmpty() && chosen.size() <= MAX_FALLBACK_TARGETS) {
            chosen.forEach(m -> index.addCall(caller.methodId, m.id(), false));
        }
    }

    // ---------------------------------------------------------------- helpers

    private static ClassKind kindOf(TypeDeclaration<?> type) {
        if (type instanceof ClassOrInterfaceDeclaration c) {
            return c.isInterface() ? ClassKind.INTERFACE : ClassKind.CLASS;
        }
        if (type instanceof EnumDeclaration) {
            return ClassKind.ENUM;
        }
        return type instanceof RecordDeclaration ? ClassKind.RECORD : ClassKind.CLASS;
    }

    private static String typeEmbeddingText(TypeDeclaration<?> type, String fullName, List<String> members) {
        StringBuilder text = new StringBuilder();
        text.append(kindOf(type).name().toLowerCase()).append(' ').append(fullName);
        if (type instanceof ClassOrInterfaceDeclaration c) {
            appendTypes(text, " extends ", c.getExtendedTypes());
            appendTypes(text, " implements ", c.getImplementedTypes());
        } else if (type instanceof NodeWithImplements<?> n) {
            appendTypes(text, " implements ", n.getImplementedTypes());
        }
        text.append('\n');
        type.getJavadoc().ifPresent(j -> text.append(truncate(j.getDescription().toText().strip(), 500)).append('\n'));
        if (!members.isEmpty()) {
            text.append("members: ").append(String.join("; ", members.subList(0, Math.min(members.size(), MAX_LISTED_MEMBERS))));
        }
        return truncate(text.toString(), MAX_SOURCE_CHARS);
    }

    private static void appendTypes(StringBuilder text, String keyword, NodeList<ClassOrInterfaceType> types) {
        if (types.isNonEmpty()) {
            text.append(keyword).append(String.join(", ", types.stream().map(ClassOrInterfaceType::asString).toList()));
        }
    }

    private static List<String> annotationNames(NodeList<AnnotationExpr> annotations) {
        return annotations.stream().map(AnnotationExpr::getNameAsString).toList();
    }

    private static int beginLine(Node node) {
        return node.getBegin().map(p -> p.line).orElse(1);
    }

    private static int endLine(Node node) {
        return node.getEnd().map(p -> p.line).orElse(beginLine(node));
    }

    static String normalize(String signature) {
        return signature.replaceAll("\\s+", "");
    }

    private static String qualifier(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? name : name.substring(0, dot);
    }

    static String firstSentence(String text) {
        String flat = text.strip().replaceAll("\\s+", " ");
        int end = flat.indexOf(". ");
        String sentence = end >= 0 ? flat.substring(0, end + 1) : flat;
        return truncate(sentence, 200);
    }

    private static String firstLine(String text) {
        String value = text == null ? "unknown error" : text.strip();
        int newline = value.indexOf('\n');
        return truncate(newline >= 0 ? value.substring(0, newline) : value, 300);
    }

    private static String truncate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }

    static String sha256(String text) {
        return sha256(text.getBytes(StandardCharsets.UTF_8));
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    // ---------------------------------------------------------------- working state

    private record TypeRef(TypeDeclaration<?> declaration, String id, String fullName) {
    }

    private record CallableRef(CallableDeclaration<?> declaration, String methodId, String typeId) {
    }

    private static final class Unit {
        final String path;
        final String fileId;
        final String packageName;
        final CompilationUnit cu;
        final List<TypeRef> types = new ArrayList<>();
        final List<CallableRef> callables = new ArrayList<>();

        Unit(String path, String fileId, String packageName, CompilationUnit cu) {
            this.path = path;
            this.fileId = fileId;
            this.packageName = packageName;
            this.cu = cu;
        }
    }

    private static final class Index {
        final String repoId;
        final List<Unit> units = new ArrayList<>();
        final List<ParsedFile> files = new ArrayList<>();
        final List<ParsedType> types = new ArrayList<>();
        final List<ParsedMethod> methods = new ArrayList<>();
        final List<SkippedFile> skipped = new ArrayList<>();
        final Map<String, String> typeIdByFullName = new HashMap<>();
        final Map<String, String> fileIdByTypeName = new HashMap<>();
        final Map<String, List<String>> typeIdsBySimpleName = new HashMap<>();
        final Map<String, List<String>> filesByPackage = new HashMap<>();
        final Map<String, ParsedMethod> methodIds = new HashMap<>();
        final Map<String, String> methodIdBySignature = new HashMap<>();
        final Map<String, List<String>> methodsByTypeNameArity = new HashMap<>();
        final Map<String, List<ParsedMethod>> methodsByNameArity = new HashMap<>();
        final Map<String, ParsedCall> calls = new LinkedHashMap<>();
        final Map<String, ParsedTypeEdge> typeEdges = new LinkedHashMap<>();
        final Map<String, ParsedImport> imports = new LinkedHashMap<>();

        Index(String repoId) {
            this.repoId = repoId;
        }

        void addCall(String from, String to, boolean resolved) {
            calls.merge(from + "->" + to, new ParsedCall(from, to, resolved),
                    (existing, incoming) -> existing.resolved() ? existing : incoming);
        }

        ParsedRepository toResult() {
            return new ParsedRepository(
                    List.copyOf(files),
                    types.stream().sorted(Comparator.comparing(ParsedType::id)).toList(),
                    methods.stream().sorted(Comparator.comparing(ParsedMethod::id)).toList(),
                    List.copyOf(calls.values()),
                    List.copyOf(typeEdges.values()),
                    List.copyOf(imports.values()),
                    List.copyOf(skipped));
        }
    }
}
