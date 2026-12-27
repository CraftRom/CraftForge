import tempfile
import unittest
from pathlib import Path

from build_summary import summary


class BuildSummaryTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.build = Path(folder.name)

    def write(self, path, text):
        file = self.build / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(text, encoding="utf-8")

    def test_missing_results_are_named(self):
        text = summary(self.build)
        for line in ("Tests: no results", "Lint: no report", "Work per refresh: no results", "Debug APK: not built"):
            self.assertIn(line, text)

    def test_results_are_added_up(self):
        self.write("test-results/testDebugUnitTest/a.xml", '<testsuite tests="3" failures="1" errors="1" skipped="0" time="1.6"/>')
        self.write("test-results/testDebugUnitTest/b.xml", '<testsuite tests="2" failures="0" errors="0" skipped="1" time="2.6"/>')
        self.write("outputs/apk/debug/app-debug.apk", "x" * 1_500_000)
        text = summary(self.build)
        self.assertIn("Tests: 5, failed: 2, skipped: 1, 4 s in total", text)
        self.assertIn("Debug APK: 1.50 MB", text)

    def test_work_rows_are_taken_from_the_test_output(self):
        self.write("test-results/testDebugUnitTest/a.xml", '<testsuite tests="1"><system-out><![CDATA[work|CPU tab|1|2\nother|line\nwork|broken]]></system-out></testsuite>')
        text = summary(self.build)
        self.assertIn("| CPU tab | 1 | 2 |", text)
        self.assertNotIn("other", text)
        self.assertNotIn("broken", text)

    def test_only_new_findings_get_a_row(self):
        self.write("reports/lint-results-debug.xml", """<issues>
            <issue id="LintBaseline" severity="Information" message="filtered"/>
            <issue id="GradleDependency" severity="Information" message="newer version"/>
            <issue id="Unsafe" severity="Error" message="a | b &lt;img&gt;"><location file="/x/Main.kt" line="7"/></issue>
        </issues>""")
        text = summary(self.build)
        self.assertIn("Lint: 1 new findings, 1 notes", text)
        self.assertIn("| Unsafe | Main.kt:7 | a \\| b &lt;img> |", text)
        self.assertNotIn("newer version", text)


if __name__ == "__main__":
    unittest.main()
