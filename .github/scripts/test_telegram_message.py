import unittest
from html.parser import HTMLParser

from telegram_message import LIMIT, convert, length, message

URL = "https://example.com/tag/v1?a=1&b=2"


class Tags(HTMLParser):
    def __init__(self):
        super().__init__()
        self.open = []

    def handle_starttag(self, tag, attrs):
        assert tag in {"b", "code", "a", "blockquote"}, tag
        self.open.append(tag)

    def handle_endtag(self, tag):
        assert self.open.pop() == tag


def check(text):
    tags = Tags()
    tags.feed(text)
    assert not tags.open
    assert length(text) <= LIMIT


class TelegramMessage(unittest.TestCase):
    def test_changelog(self):
        text = message(
            "## [0.2.1] - 2026-12-24\n\n### 🚀 New Features\n\n- **[⚠️ Breaking]** Add `a<b>` & more\n\n- Second\n\n### 🐛 Bug Fixes\n\n- Third\n\n> **Note:** temporary\n",
            "v0.2.1-build3", "Stable Release", URL,
        )
        check(text)
        self.assertEqual(
            text,
            "<b>New CraftForge Release (Stable Release)</b>\n\n<b>Version:</b> <code>v0.2.1-build3</code>\n\n"
            "<b>🚀 New Features</b>\n• <b>[⚠️ Breaking]</b> Add <code>a&lt;b&gt;</code> &amp; more\n• Second\n\n"
            "<b>🐛 Bug Fixes</b>\n• Third\n\n<blockquote><b>Note:</b> temporary</blockquote>\n\n"
            '<a href="https://example.com/tag/v1?a=1&amp;b=2">🔗 View on GitHub</a>',
        )

    def test_long_changelog_is_cut_between_lines(self):
        text = message("### 🚀 New\n" + "- **bold** 🚀 & `code`\n" * 1000, "v1", "Stable Release", URL)
        check(text)
        self.assertGreater(length(text), LIMIT - 100)
        self.assertIn("\n…\n\n<a href=", text)

    def test_unusual_text_stays_text(self):
        for line in ("- a ** b", "- `open", "- <script>", "- [x](javascript:1)", "- **a `b** c`", "- a_b_c * d", "- &amp;"):
            check("\n".join(convert(line)))
        self.assertEqual(convert('- [say "hi"](https://a.b/?q=1&r=2)'), ['• <a href="https://a.b/?q=1&amp;r=2">say "hi"</a>'])

    def test_empty_changelog(self):
        check(message("", "v1", "Pre-release", URL))


if __name__ == "__main__":
    unittest.main()
