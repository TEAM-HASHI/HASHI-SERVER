import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import javax.tools.Diagnostic;
import javax.tools.ToolProvider;

/** Counts declared JUnit scenarios with the JDK parser. No project compilation or test execution. */
class TestPyramid {
    private static final Set<String> TESTS = Set.of(
            "Test", "ParameterizedTest", "RepeatedTest", "TestFactory", "TestTemplate");
    private static final Set<String> INTEGRATION_ANNOTATIONS = Set.of(
            "SpringBootTest", "ApplicationModuleTest", "DataJpaTest", "WebMvcTest", "JdbcTest",
            "DataJdbcTest", "DataRedisTest", "JsonTest", "SpringJUnitConfig", "SpringJUnitWebConfig",
            "ContextConfiguration", "SpringBootApplication", "Testcontainers", "SharedMySql", "MySqlSchema");
    private static final Set<String> INTEGRATION_FIXTURES = Set.of(
            "org.springframework.boot.test.context.runner.ApplicationContextRunner",
            "org.springframework.boot.test.context.runner.WebApplicationContextRunner",
            "org.springframework.context.annotation.AnnotationConfigApplicationContext",
            "org.springframework.modulith.core.ApplicationModules", "com.tngtech.archunit.core.importer.ClassFileImporter",
            "org.springframework.test.context.junit.jupiter.SpringExtension",
            "org.springframework.test.web.client.MockRestServiceServer",
            "org.sopt.testsupport.MySqlSchema", "com.sun.net.httpserver.HttpServer");
    private static final Set<String> OPT_IN = Set.of("map-live", "map-load", "push-live");

    private static String simpleName(Tree type) {
        String name = type.toString();
        return name.substring(name.lastIndexOf('.') + 1);
    }

    private static String qualify(CompilationUnitTree source, String name) {
        return source.getPackageName() == null ? name : source.getPackageName() + "." + name;
    }

    private static boolean annotated(ModifiersTree modifiers, Set<String> names) {
        return modifiers.getAnnotations().stream().anyMatch(a -> names.contains(simpleName(a.getAnnotationType())));
    }

    private static boolean tagged(ModifiersTree modifiers, Set<String> tags) {
        return modifiers.getAnnotations().stream()
                .filter(a -> simpleName(a.getAnnotationType()).equals("Tag"))
                .flatMap(a -> a.getArguments().stream())
                .map(arg -> arg instanceof AssignmentTree assignment ? assignment.getExpression() : arg)
                .anyMatch(arg -> arg instanceof LiteralTree literal && tags.contains(literal.getValue()));
    }

    private static boolean excluded(ModifiersTree modifiers) {
        return annotated(modifiers, Set.of("Disabled")) || tagged(modifiers, OPT_IN);
    }

    private static boolean integration(ModifiersTree modifiers) {
        return annotated(modifiers, INTEGRATION_ANNOTATIONS) || tagged(modifiers, Set.of("integration"));
    }

    // A subclass may inherit its Spring/MySQL fixture without repeating an annotation.
    private record Suite(CompilationUnitTree source, ClassTree type, boolean manualFixture) {
        Suite parent(Map<String, Suite> suites) {
            if (type.getExtendsClause() == null) {
                return null;
            }
            String name = type.getExtendsClause().toString().replaceFirst("<.*", "");
            if (suites.containsKey(name)) {
                return suites.get(name);
            }
            for (var imported : source.getImports()) {
                String candidate = imported.getQualifiedIdentifier().toString();
                if (candidate.endsWith("." + name) && suites.containsKey(candidate)) {
                    return suites.get(candidate);
                }
            }
            return suites.get(qualify(source, name));
        }

        Scope scope(Map<String, Suite> suites) {
            var visited = new HashSet<Suite>();
            boolean integrated = false;
            boolean shared = false;
            boolean optIn = false;
            for (Suite suite = this; suite != null; suite = suite.parent(suites)) {
                if (!visited.add(suite)) {
                    throw new IllegalArgumentException("Cyclic test superclass: " + type.getSimpleName());
                }
                var modifiers = suite.type.getModifiers();
                integrated |= suite.manualFixture || integration(modifiers);
                shared |= annotated(modifiers, Set.of("SharedMySql"));
                optIn |= tagged(modifiers, OPT_IN);
            }
            return new Scope(integrated, shared, optIn);
        }
    }

    private record Scope(boolean integrated, boolean shared, boolean optIn) {}

    private record Total(int unit, int integrated) {
        static final Total ZERO = new Total(0, 0);
    }

    private static class Counts extends TreeScanner<Void, Boolean> {
        final Map<String, Total> classes = new TreeMap<>();
        int unit;
        int integrated;

        @Override
        public Void visitClass(ClassTree type, Boolean enclosingIntegration) {
            if (excluded(type.getModifiers())) {
                return null;
            }
            return super.visitClass(type, enclosingIntegration || integration(type.getModifiers()));
        }

        @Override
        public Void visitMethod(MethodTree method, Boolean classIntegration) {
            var modifiers = method.getModifiers();
            if (annotated(modifiers, TESTS) && !excluded(modifiers)) {
                boolean schemaParameter = method.getParameters().stream()
                        .anyMatch(parameter -> annotated(parameter.getModifiers(), Set.of("MySqlSchema")));
                if (classIntegration || integration(modifiers) || schemaParameter) {
                    integrated++;
                } else {
                    unit++;
                }
            }
            return null;
        }

        // 70% unit scenarios means 3 * unit >= 7 * integration.
        int deficit() {
            return Math.max(0, 7 * integrated - 3 * unit);
        }

        void printChanges(Counts base) {
            var names = new TreeSet<>(base.classes.keySet());
            names.addAll(classes.keySet());
            for (String name : names) {
                var before = base.classes.getOrDefault(name, Total.ZERO);
                var after = classes.getOrDefault(name, Total.ZERO);
                if (!before.equals(after)) {
                    System.out.printf("%s: unit %+d, integration %+d%n", name,
                            after.unit - before.unit, after.integrated - before.integrated);
                }
            }
        }

        void print(String label) {
            System.out.printf(Locale.ROOT, "%s: unit %d (%.1f%%), integration %d (%.1f%%), total %d; unit target 70%%%n",
                    label, unit, 100.0 * unit / (unit + integrated),
                    integrated, 100.0 * integrated / (unit + integrated), unit + integrated);
        }
    }

    // Dedicated CI suites exercise global settings, startup options or a pinned engine.
    // The three opt-in live/load suites own their environment independently of ordinary CI.
    private static final Set<String> MYSQL_OWNERS = Set.of(
            "org.sopt.testsupport.MySqlTestDatabase",
            "org.sopt.hashi.auth.internal.admin.AdminAccountPortMySqlTest",
            "org.sopt.hashi.media.domain.ProductionTransitionMigrationTest",
            "org.sopt.hashi.restaurant.migration.LocationMaintenanceMySqlTest",
            "org.sopt.hashi.restaurant.service.LocationJobMySqlTest",
            "org.sopt.hashi.support.service.NoticeMySqlTest",
            "org.sopt.hashi.support.service.TermsMySqlTest",
            "org.sopt.hashi.restaurant.internal.map.google.MapGoogleLiveFlowTest",
            "org.sopt.hashi.restaurant.internal.map.places.MapPlacesLiveFlowTest",
            "org.sopt.hashi.restaurant.service.MapQueryLoadTest");

    private static void verifyDatabase(Suite suite, Scope scope) {
        var source = suite.source();
        String filename = Path.of(source.getSourceFile().toUri()).getFileName().toString();
        String owner = qualify(source, filename.substring(0, filename.length() - ".java".length()));
        if (MYSQL_OWNERS.contains(owner)) {
            return;
        }
        if (annotated(suite.type().getModifiers(), Set.of("DataJpaTest", "JdbcTest", "DataJdbcTest"))
                && !scope.shared()) {
            throw new IllegalArgumentException(filename + ": database slices must use @SharedMySql");
        }
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitNewClass(NewClassTree constructor, Void unused) {
                if (simpleName(constructor.getIdentifier()).replaceFirst("<.*>", "").equals("MySQLContainer")) {
                    reject();
                }
                return super.visitNewClass(constructor, unused);
            }

            @Override
            public Void visitLiteral(LiteralTree literal, Void unused) {
                if (literal.getValue() instanceof String value && (value.startsWith("mysql:")
                        || value.contains("jdbc:tc:mysql:") || value.contains("jdbc:h2:"))) {
                    reject();
                }
                return null;
            }

            private void reject() {
                throw new IllegalArgumentException(filename + ": use @SharedMySql or @MySqlSchema for database tests");
            }
        }.scan(suite.type(), null);
    }

    private static Counts count(Path root, boolean verifyPolicy) throws IOException {
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var files = compiler.getStandardFileManager(null, null, null); var paths = Files.walk(root)) {
            var sources = files.getJavaFileObjectsFromPaths(paths.filter(p -> p.toString().endsWith(".java")).toList());
            JavacTask task = (JavacTask) compiler.getTask(null, files, diagnostic -> {
                if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
                    throw new IllegalArgumentException(diagnostic.toString());
                }
            }, List.of("-proc:none"), null, sources);
            Map<String, Suite> suites = new HashMap<>();
            for (CompilationUnitTree source : task.parse()) {
                boolean fixture = source.getImports().stream()
                        .anyMatch(i -> INTEGRATION_FIXTURES.contains(i.getQualifiedIdentifier().toString()));
                for (Tree declaration : source.getTypeDecls()) {
                    if (declaration instanceof ClassTree type) {
                        var suite = new Suite(source, type, fixture);
                        suites.put(qualify(source, type.getSimpleName().toString()), suite);
                    }
                }
            }
            var counts = new Counts();
            for (var entry : suites.entrySet()) {
                var suite = entry.getValue();
                var scope = suite.scope(suites);
                if (verifyPolicy) {
                    verifyDatabase(suite, scope);
                }
                if (!scope.optIn()) {
                    int unitsBefore = counts.unit;
                    int integratedBefore = counts.integrated;
                    counts.scan(suite.type(), scope.integrated());
                    var declared = new Total(counts.unit - unitsBefore, counts.integrated - integratedBefore);
                    if (!declared.equals(Total.ZERO)) {
                        counts.classes.put(entry.getKey(), declared);
                    }
                }
            }
            if (counts.unit + counts.integrated == 0) {
                throw new IllegalArgumentException("No JUnit scenarios in " + root);
            }
            return counts;
        }
    }

    public static void main(String[] args) throws IOException {
        boolean bootstrap = args.length == 2 && "--initial-baseline".equals(args[1]);
        if (args.length > 1 && !bootstrap) {
            throw new IllegalArgumentException("Usage: java scripts/ci/TestPyramid.java [base-source-dir [--initial-baseline]]");
        }
        var current = count(Path.of("src/test/java"), true);
        current.print("Current");
        if (args.length > 0) {
            var base = count(Path.of(args[0]), false);
            base.print("Base");
            current.printChanges(base);
            if (bootstrap) {
                System.out.println("First adoption: recording the classified baseline.");
            } else if (current.deficit() > base.deficit()) {
                throw new IllegalStateException("The gap to 70% unit scenarios grew. Keep integration coverage for real boundaries "
                        + "and move independently testable rules to unit tests.");
            }
        }
    }
}
