#!/usr/bin/env python3
"""Turns the Markdown changelog into a message for Telegram's parse_mode=HTML.

Telegram knows only a few tags and has no headings or lists, so raw Markdown would be shown as it is.
"""
import html
import os
import re
import sys

LIMIT = 4096  # Telegram counts UTF-16 units after the tags are parsed.
INLINE = re.compile(r"`([^`]+)`|\*\*(.+?)\*\*|\[([^\]]+)\]\((https?://[^)\s]+)\)")


def inline(text):
    out, end = [], 0
    for match in INLINE.finditer(text):
        out.append(html.escape(text[end:match.start()], quote=False))
        code, bold, label, url = match.groups()
        if code:
            out.append(f"<code>{html.escape(code, quote=False)}</code>")
        elif bold:
            out.append(f"<b>{inline(bold)}</b>")
        else:
            out.append(f'<a href="{html.escape(url)}">{html.escape(label, quote=False)}</a>')
        end = match.end()
    return "".join(out) + html.escape(text[end:], quote=False)


def convert(markdown):
    """One item per line, so that a long changelog can be cut without breaking a tag."""
    lines = []
    for raw in markdown.splitlines():
        line = raw.strip()
        if not line or line.startswith("## "):  # The version is already in the message header.
            continue
        if line.startswith("#"):
            if lines:
                lines.append("")
            lines.append(f"<b>{html.escape(line.lstrip('# ').replace('**', ''), quote=False)}</b>")
        elif line.startswith("> "):
            lines += ["", f"<blockquote>{inline(line[2:])}</blockquote>"]
        elif line[:2] in ("- ", "* "):
            lines.append("• " + inline(line[2:]))
        else:
            lines.append(inline(line))
    return lines


def length(text):
    visible = html.unescape(re.sub(r"<[^>]+>", "", text))
    return len(visible.encode("utf-16-le")) // 2


def message(markdown, version, status, url):
    head = f"<b>New CraftForge Release ({html.escape(status)})</b>\n\n<b>Version:</b> <code>{html.escape(version)}</code>"
    foot = f'<a href="{html.escape(url)}">🔗 View on GitHub</a>'
    lines = convert(markdown)

    def build(shown):
        body = "\n".join(shown).strip()
        return "\n\n".join(part for part in (head, body, foot) if part)

    if length(build(lines)) <= LIMIT:
        return build(lines)
    while lines and length(build(lines + ["…"])) > LIMIT:
        lines.pop()
    return build(lines + ["…"])


if __name__ == "__main__":
    with open(sys.argv[1], encoding="utf-8") as file:
        text = message(file.read(), os.environ["VERSION_NAME"], os.environ["STATUS"], os.environ["RELEASE_URL"])
    sys.stdout.buffer.write(text.encode("utf-8"))
