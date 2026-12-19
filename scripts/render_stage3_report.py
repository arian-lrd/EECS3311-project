"""Render the Stage 3 Markdown report as a paginated, linked PDF.

From the repository root:

    python3 -m venv /private/tmp/huntassist-stage3-report-venv
    /private/tmp/huntassist-stage3-report-venv/bin/python -m pip install \
        'reportlab==4.4.9' 'mistune==3.2.0'
    /private/tmp/huntassist-stage3-report-venv/bin/python scripts/render_stage3_report.py

Use ``--final`` after the ten official Case reviews and all other pending facts
are filled. That mode refuses a report containing the literal PENDING marker.
The output is docs/stage-3/stage3-report.pdf.
"""

from __future__ import annotations

import argparse
import math
import re
from html import escape
from pathlib import Path
from urllib.parse import quote

try:
    import mistune
    from reportlab.lib import colors
    from reportlab.lib.enums import TA_CENTER, TA_LEFT
    from reportlab.lib.pagesizes import letter
    from reportlab.lib.styles import ParagraphStyle
    from reportlab.pdfbase import pdfmetrics
    from reportlab.pdfbase.ttfonts import TTFont
    from reportlab.platypus import (
        HRFlowable,
        KeepTogether,
        LongTable,
        PageBreak,
        Paragraph,
        Preformatted,
        SimpleDocTemplate,
        Spacer,
        Table,
        TableStyle,
    )
except ImportError as exc:
    raise SystemExit(
        "Missing PDF dependencies. Install reportlab==4.4.9 and "
        "mistune==3.2.0 as shown in this script's docstring."
    ) from exc


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "docs/stage-3/final-report.md"
OUTPUT = ROOT / "docs/stage-3/stage3-report.pdf"
PAGE_W, PAGE_H = letter
MARGIN_X = 45
CONTENT_W = PAGE_W - 2 * MARGIN_X
INK = colors.HexColor("#153045")
ACCENT = colors.HexColor("#116c6a")
MUTED = colors.HexColor("#506474")
PALE = colors.HexColor("#edf5f5")
RULE = colors.HexColor("#cbd9dc")
FONT = "Stage3Sans"


def register_fonts() -> None:
    """Use a Unicode face when available, with portable ReportLab fallback."""
    global FONT
    candidates = [
        Path("/System/Library/Fonts/Supplemental/Arial Unicode.ttf"),
        Path("/Library/Fonts/Arial Unicode.ttf"),
        Path("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"),
        Path("/usr/share/fonts/truetype/liberation2/LiberationSans-Regular.ttf"),
    ]
    for path in candidates:
        if path.exists():
            pdfmetrics.registerFont(TTFont("Stage3Sans", str(path)))
            break
    else:
        # The built-in font still renders ordinary English on other systems.
        FONT = "Helvetica"
        return
    pdfmetrics.registerFontFamily("Stage3Sans", normal="Stage3Sans", bold="Stage3Sans",
                                  italic="Stage3Sans", boldItalic="Stage3Sans")


def styles() -> dict[str, ParagraphStyle]:
    base = ParagraphStyle(
        "Body", fontName=FONT, fontSize=9.1, leading=13.1,
        textColor=INK, spaceAfter=6.5, allowWidows=0, allowOrphans=0,
    )
    return {
        "body": base,
        "title": ParagraphStyle(
            "Title", parent=base, fontSize=19, leading=23, textColor=INK,
            spaceBefore=0, spaceAfter=14, keepWithNext=True,
        ),
        "h2": ParagraphStyle(
            "Section", parent=base, fontSize=13, leading=17, textColor=ACCENT,
            spaceBefore=16, spaceAfter=8, keepWithNext=True,
        ),
        "h3": ParagraphStyle(
            "Subsection", parent=base, fontSize=10.5, leading=14.5, textColor=INK,
            spaceBefore=10, spaceAfter=6, keepWithNext=True,
        ),
        "h4": ParagraphStyle(
            "Case", parent=base, fontSize=9.8, leading=13.5, textColor=ACCENT,
            spaceBefore=8, spaceAfter=4, keepWithNext=True,
        ),
        "quote": ParagraphStyle(
            "Quote", parent=base, fontSize=8.7, leading=12.6,
            leftIndent=12, rightIndent=10, spaceBefore=4, spaceAfter=4,
        ),
        "bullet": ParagraphStyle(
            "Bullet", parent=base, leftIndent=15, firstLineIndent=0,
            bulletIndent=4, spaceAfter=3.5,
        ),
        "table_head": ParagraphStyle(
            "TableHead", parent=base, fontSize=7.5, leading=10.3,
            textColor=colors.white, spaceAfter=0,
        ),
        "table_body": ParagraphStyle(
            "TableBody", parent=base, fontSize=7.45, leading=10.35,
            spaceAfter=0, wordWrap="CJK",
        ),
        "code": ParagraphStyle(
            "Code", parent=base, fontName="Courier", fontSize=7.6,
            leading=10.3, leftIndent=7, rightIndent=7, spaceAfter=0,
        ),
        "caption": ParagraphStyle(
            "Caption", parent=base, fontSize=8.3, leading=11.2,
            textColor=MUTED, alignment=TA_LEFT,
        ),
    }


def resolve_link(url: str) -> str:
    """Make local Markdown links useful in the published PDF."""
    if re.match(r"^(https?://|mailto:|#)", url):
        return url
    path = (SOURCE.parent / url.split("#", 1)[0]).resolve()
    try:
        relative = path.relative_to(ROOT).as_posix()
    except ValueError:
        return url
    kind = "tree" if path.is_dir() or url.endswith("/") else "blob"
    remote = f"https://github.com/arian-lrd/EECS3311-project/{kind}/main/{quote(relative)}"
    if "#" in url:
        remote += "#" + url.split("#", 1)[1]
    return remote


def inline(nodes: list[dict]) -> str:
    """Convert Mistune inline AST to the safe subset accepted by ReportLab."""
    parts: list[str] = []
    for node in nodes:
        kind = node["type"]
        if kind in {"text", "codespan"}:
            value = escape(node.get("raw", ""), quote=False)
            if kind == "codespan":
                value = f'<font name="Courier" color="#116c6a">{value}</font>'
            parts.append(value)
        elif kind in {"strong", "emphasis", "strikethrough"}:
            tag = {"strong": "b", "emphasis": "i", "strikethrough": "strike"}[kind]
            parts.append(f"<{tag}>{inline(node.get('children', []))}</{tag}>")
        elif kind == "link":
            href = escape(resolve_link(node["attrs"]["url"]), quote=True)
            label = inline(node.get("children", []))
            parts.append(f'<link href="{href}" color="#116c6a"><u>{label}</u></link>')
        elif kind == "softbreak":
            parts.append(" ")
        elif kind == "linebreak":
            parts.append("<br/>")
        elif kind == "image":
            parts.append(inline(node.get("children", [])))
        elif node.get("children"):
            parts.append(inline(node["children"]))
        elif node.get("raw"):
            parts.append(escape(node["raw"], quote=False))
    return "".join(parts)


def plain(nodes: list[dict]) -> str:
    return "".join(
        node.get("raw", "") if not node.get("children") else plain(node["children"])
        for node in nodes
    )


def table_widths(rows: list[list[dict]]) -> list[float]:
    count = max(len(row) for row in rows)
    scores = []
    for col in range(count):
        lengths = [len(plain(row[col].get("children", []))) for row in rows if col < len(row)]
        representative = sorted(lengths)[min(len(lengths) - 1, max(0, math.ceil(.7 * len(lengths)) - 1))]
        scores.append(max(7.0, math.sqrt(min(representative, 250)) * 1.9))
    minimum = 58 if count <= 5 else 45
    remaining = CONTENT_W - count * minimum
    total = sum(scores)
    return [minimum + remaining * score / total for score in scores]


def make_table(node: dict, css: dict[str, ParagraphStyle]):
    head = next(child for child in node["children"] if child["type"] == "table_head")
    body = next((child for child in node["children"] if child["type"] == "table_body"), None)
    rows = [head.get("children", [])]
    if body:
        rows.extend(row.get("children", []) for row in body.get("children", []))
    widths = table_widths(rows)
    data = []
    for row_index, row in enumerate(rows):
        style = css["table_head"] if row_index == 0 else css["table_body"]
        cells = [Paragraph(inline(cell.get("children", [])) or " ", style) for cell in row]
        cells.extend(Paragraph(" ", style) for _ in range(len(widths) - len(cells)))
        data.append(cells)
    table = LongTable(data, colWidths=widths, repeatRows=1, hAlign="LEFT", splitByRow=1)
    table.setStyle(TableStyle([
        ("BACKGROUND", (0, 0), (-1, 0), ACCENT),
        ("ROWBACKGROUNDS", (0, 1), (-1, -1), [colors.white, PALE]),
        ("VALIGN", (0, 0), (-1, -1), "TOP"),
        ("LEFTPADDING", (0, 0), (-1, -1), 6),
        ("RIGHTPADDING", (0, 0), (-1, -1), 6),
        ("TOPPADDING", (0, 0), (-1, -1), 4),
        ("BOTTOMPADDING", (0, 0), (-1, -1), 4),
        ("LINEBELOW", (0, 0), (-1, 0), .5, ACCENT),
        ("LINEBELOW", (0, 1), (-1, -1), .22, RULE),
    ]))
    return table


def as_flowables(tokens: list[dict], css: dict[str, ParagraphStyle]) -> list:
    story = []
    for token in tokens:
        kind = token["type"]
        if kind == "blank_line" or kind in {"block_html", "inline_html"}:
            continue
        if kind == "heading":
            level = token["attrs"]["level"]
            style = {1: "title", 2: "h2", 3: "h3"}.get(level, "h4")
            story.append(Paragraph(inline(token.get("children", [])), css[style]))
        elif kind in {"paragraph", "block_text"}:
            story.append(Paragraph(inline(token.get("children", [])), css["body"]))
        elif kind == "block_quote":
            paragraphs = [Paragraph(inline(child.get("children", [])), css["quote"])
                          for child in token.get("children", []) if child["type"] == "paragraph"]
            box = Table([[paragraphs]], colWidths=[CONTENT_W], hAlign="LEFT")
            box.setStyle(TableStyle([
                ("BACKGROUND", (0, 0), (-1, -1), PALE),
                ("LINEBEFORE", (0, 0), (0, -1), 2, ACCENT),
                ("LEFTPADDING", (0, 0), (-1, -1), 7),
                ("RIGHTPADDING", (0, 0), (-1, -1), 7),
                ("TOPPADDING", (0, 0), (-1, -1), 7),
                ("BOTTOMPADDING", (0, 0), (-1, -1), 5),
            ]))
            story.extend([box, Spacer(1, 8)])
        elif kind == "table":
            story.extend([make_table(token, css), Spacer(1, 9)])
        elif kind == "list":
            ordered = token.get("attrs", {}).get("ordered", False)
            for index, item in enumerate(token.get("children", []), 1):
                content = " ".join(inline(child.get("children", []))
                                   for child in item.get("children", [])
                                   if child["type"] in {"paragraph", "block_text"})
                bullet = f"{index}." if ordered else "•"
                story.append(Paragraph(content or " ", css["bullet"], bulletText=bullet))
            story.append(Spacer(1, 3))
        elif kind == "block_code":
            raw = token.get("raw", "").rstrip("\n")
            pre = Preformatted(raw, css["code"], maxLineLength=94, splitChars=" /\\")
            box = Table([[pre]], colWidths=[CONTENT_W], hAlign="LEFT")
            box.setStyle(TableStyle([
                ("BACKGROUND", (0, 0), (-1, -1), colors.HexColor("#f1f4f5")),
                ("BOX", (0, 0), (-1, -1), .4, RULE),
                ("LEFTPADDING", (0, 0), (-1, -1), 7),
                ("RIGHTPADDING", (0, 0), (-1, -1), 7),
                ("TOPPADDING", (0, 0), (-1, -1), 7),
                ("BOTTOMPADDING", (0, 0), (-1, -1), 7),
            ]))
            story.extend([box, Spacer(1, 7)])
        elif kind == "thematic_break":
            story.extend([HRFlowable(width="100%", color=RULE, thickness=.6), Spacer(1, 7)])
        else:
            raise ValueError(f"Unsupported Markdown block type: {kind}")
    # Each numbered Case review is one assessment. Keep its heading and six
    # evidence lines together so a page break does not detach the run ID or
    # the author's judgment from the rest of that Case.
    grouped = []
    index = 0
    while index < len(story):
        item = story[index]
        if isinstance(item, Paragraph) and item.style.name == "Case" and item.getPlainText().startswith("Case "):
            block = [item]
            index += 1
            while index < len(story):
                following = story[index]
                if isinstance(following, Paragraph) and following.style.name == "Bullet":
                    block.append(following)
                    index += 1
                elif isinstance(following, Spacer):
                    block.append(following)
                    index += 1
                    break
                else:
                    break
            grouped.append(KeepTogether(block))
        else:
            grouped.append(item)
            index += 1
    return grouped


def header_footer(canvas, document) -> None:
    canvas.saveState()
    canvas.setStrokeColor(RULE)
    canvas.setLineWidth(.5)
    canvas.line(MARGIN_X, PAGE_H - 34, PAGE_W - MARGIN_X, PAGE_H - 34)
    canvas.setFillColor(MUTED)
    canvas.setFont(FONT, 7.8)
    canvas.drawString(MARGIN_X, PAGE_H - 28, "EECS 3311 · HuntAssist · Stage 3")
    canvas.drawRightString(PAGE_W - MARGIN_X, 28, f"Page {document.page}")
    canvas.restoreState()


def render(final: bool) -> None:
    content = SOURCE.read_text(encoding="utf-8")
    if final and "PENDING" in content:
        raise SystemExit("Report contains PENDING facts or judgments; refusing --final export.")
    register_fonts()
    ast = mistune.create_markdown(renderer="ast", plugins=["table", "strikethrough", "url"])(content)
    css = styles()
    story = as_flowables(ast, css)
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    doc = SimpleDocTemplate(
        str(OUTPUT), pagesize=letter,
        leftMargin=MARGIN_X, rightMargin=MARGIN_X,
        topMargin=48, bottomMargin=48,
        title="HuntAssist Stage 3 Testing and Validation Report",
        author="EECS 3311 project team",
        subject="Testing, agent validation, and KUMA Case analysis",
    )
    doc.build(story, onFirstPage=header_footer, onLaterPages=header_footer)
    print(OUTPUT)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--final", action="store_true", help="refuse unresolved PENDING content")
    render(parser.parse_args().final)
