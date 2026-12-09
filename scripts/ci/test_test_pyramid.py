"""Regression tests for the repository's source-only test policy."""

from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


COUNTER = Path(__file__).with_name("TestPyramid.java").resolve()


class TestPyramidPolicy(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.classes = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.classes.cleanup)
        subprocess.run(["javac", "-d", cls.classes.name, str(COUNTER)], check=True)

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.sources = self.root / "src/test/java"
        self.sources.mkdir(parents=True)

    def run_counter(self, source, *args):
        (self.sources / "Cases.java").write_text(source)
        return subprocess.run(
            ["java", "-cp", self.classes.name, "TestPyramid", *args],
            cwd=self.root, capture_output=True, text=True,
        )

    def test_nested_repeat_opt_in_and_method_scope(self):
        result = self.run_counter('''
            class Cases {
                String text = "@Test void notATest() {}";
                // @Test void notATestEither() {}
                @ParameterizedTest void inputs(int input) {}
                @RepeatedTest(20) void race() {}
                @Disabled @Test void disabled() {}
                @Tag(value = "map-live") @Test void live() {}
                @Tag("integration") @Test void wire() {}
                @SharedMySql @Nested class Database {
                    @Test void stores() {}
                    @Nested class More { @Test void reads() {} }
                }
            }
        ''')
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("unit 2 (40.0%), integration 3 (60.0%), total 5", result.stdout)

    def test_subclass_inherits_database_boundary_and_declared_methods_count_once(self):
        result = self.run_counter("""
            package example;
            @SharedMySql @DataJpaTest abstract class Base { @Test void common() {} }
            class Concrete extends Base { @Test void query() {} }
        """)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("unit 0 (0.0%), integration 2 (100.0%), total 2", result.stdout)

    def test_database_slice_requires_shared_fixture(self):
        result = self.run_counter("@DataJpaTest class RepositoryTest { @Test void stores() {} }")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("database slices must use @SharedMySql", result.stderr)

    def test_dedicated_container_and_embedded_url_are_rejected(self):
        for declaration in ['Object db = new MySQLContainer<>("8.4");',
                            'String url = "spring.datasource.url=jdbc:h2:mem:test";',
                            'String url = "jdbc:tc:mysql:8.4:///test";']:
            with self.subTest(declaration=declaration):
                result = self.run_counter("class Cases { @Test void test() {} " + declaration + "}")
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("use @SharedMySql or @MySqlSchema", result.stderr)

    def test_author_command_reports_an_untracked_test_against_head(self):
        def git(*args):
            subprocess.run(["git", *args], cwd=self.root, check=True, capture_output=True)

        git("init", "-q")
        ci = self.root / "scripts/ci"
        ci.mkdir(parents=True)
        shutil.copy2(COUNTER, ci)
        command = ci / "test-pyramid"
        shutil.copy2(COUNTER.with_name("test-pyramid"), command)
        (self.sources / "Existing.java").write_text("class Existing { @Test void rule() {} }")
        git("add", ".")
        git("-c", "user.name=Test", "-c", "user.email=test@example.invalid", "commit", "-qm", "baseline")
        (self.sources / "NewTest.java").write_text(
            'package example; @Tag("integration") class NewTest { @Test void store() {} }')
        result = subprocess.run([command], cwd=self.root, capture_output=True, text=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("example.NewTest: unit +0, integration +1", result.stdout)
        self.assertIn("gap to 70%", result.stderr)

    def test_existing_gap_cannot_grow_and_target_is_a_floor(self):
        def cases(unit, integrated):
            units = [f"@Test void unit{i}() {{}}" for i in range(unit)]
            integrations = [f'@Tag("integration") @Test void db{i}() {{}}' for i in range(integrated)]
            return "class Cases {" + "\n".join(units + integrations) + "}"

        base = self.root / "base"
        base.mkdir()
        for before, after, expected in [
                ((5, 5), (6, 6), False), ((5, 5), (5, 5), True),
                ((5, 5), (12, 8), True), ((8, 2), (7, 3), True), ((7, 3), (6, 4), False)]:
            with self.subTest(before=before, after=after):
                (base / "Cases.java").write_text(cases(*before))
                result = self.run_counter(cases(*after), str(base))
                self.assertEqual(result.returncode == 0, expected, result.stdout + result.stderr)
