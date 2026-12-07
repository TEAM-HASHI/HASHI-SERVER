import unittest

from flyway_migration_order import find_violations, normalize_version

ROOT = "src/main/resources/db/migration"


def tree(*names, blob="a"):
    return {f"{ROOT}/{name}": blob for name in names}


class FindViolationsTest(unittest.TestCase):
    def test_new_version_above_base_max_passes(self):
        base = tree("V56__a.sql", "V57__b.sql")
        head = tree("V56__a.sql", "V58__c.sql")  # base보다 뒤처진 PR도 새 번호만 크면 통과
        self.assertEqual(find_violations(base, head, True), [])

    def test_new_version_at_or_below_base_max_fails(self):
        base = tree("V56__a.sql", "V61__late.sql")
        head = tree("V56__a.sql", "V57__early.sql")
        errors = find_violations(base, head, True)
        self.assertEqual(len(errors), 1)
        self.assertIn("V57", errors[0])
        self.assertIn("V62", errors[0])

    def test_modified_existing_migration_fails_only_when_protected(self):
        base = tree("V56__a.sql")
        head = tree("V56__a.sql", blob="b")
        self.assertEqual(len(find_violations(base, head, True)), 1)
        self.assertEqual(find_violations(base, head, False), [])

    def test_renamed_existing_migration_fails_when_protected(self):
        base = tree("V56__a.sql")
        head = tree("V56__renamed.sql")
        self.assertEqual(len(find_violations(base, head, True)), 1)

    def test_dotted_versions_are_compared_numerically(self):
        base = tree("V1_10__a.sql")
        self.assertEqual(find_violations(base, tree("V1_10__a.sql", "V1_11__b.sql"), True), [])
        self.assertEqual(len(find_violations(base, tree("V1_10__a.sql", "V1_9__b.sql"), True)), 1)

    def test_repeatable_and_other_files_are_ignored(self):
        base = tree("V2__a.sql")
        head = tree("V2__a.sql", "R__view.sql", "README.md")
        self.assertEqual(find_violations(base, head, True), [])

    def test_normalize_version(self):
        self.assertEqual(normalize_version("1"), normalize_version("1.0"))
        self.assertEqual(normalize_version("1.1"), normalize_version("1_1"))


if __name__ == "__main__":
    unittest.main()
