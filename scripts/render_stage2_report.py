"""Render the submitted implementation report from its Markdown source."""

import re
import sys
from html import escape
from pathlib import Path

from reportlab.graphics.shapes import Circle, Drawing, Ellipse, Line, Polygon, Rect, String
from reportlab.lib import colors
from reportlab.lib.enums import TA_LEFT
from reportlab.lib.pagesizes import letter
from reportlab.lib.styles import ParagraphStyle, getSampleStyleSheet
from reportlab.platypus import KeepTogether, PageBreak, Paragraph, SimpleDocTemplate


ROOT = Path(__file__).resolve().parents[1]
REPORT = ROOT / "docs" / "stage-2"
INK = colors.HexColor("#132c3c")
TEAL = colors.HexColor("#13695c")
MUTED = colors.HexColor("#4f606d")
PALE = colors.HexColor("#eaf3f5")


def inline(markdown):
    markdown = markdown.replace("‑", "-").replace("–", "-").replace("—", "-")
    markup = escape(markdown, quote=False)
    markup = re.sub(r"`([^`]+)`", r'<font name="Courier" color="#134b58">\1</font>', markup)
    markup = re.sub(r"\*\*([^*]+)\*\*", r"<b>\1</b>", markup)
    return re.sub(r"\[([^]]+)\]\(([^)]+)\)",
                  lambda m: '<link color="#13695c" href="' + escape(m[2], quote=True) + '">' + m[1] + '</link>',
                  markup)


def node(canvas, x, y, width, title, subtitle):
    canvas.add(Rect(x, y, width, 42, rx=6, ry=6, fillColor=PALE, strokeColor=TEAL, strokeWidth=0.7))
    canvas.add(String(x + width / 2, y + 25, title, textAnchor="middle",
                      fontName="Helvetica-Bold", fontSize=9.5, fillColor=INK))
    canvas.add(String(x + width / 2, y + 11, subtitle, textAnchor="middle",
                      fontName="Helvetica", fontSize=8, fillColor=MUTED))


def arrow(canvas, x1, y1, x2, y2):
    from math import atan2, cos, sin
    angle = atan2(y2 - y1, x2 - x1)
    canvas.add(Line(x1, y1, x2, y2, strokeColor=TEAL, strokeWidth=0.9))
    points = [x2, y2, x2 - 6 * cos(angle - .42), y2 - 6 * sin(angle - .42),
              x2 - 6 * cos(angle + .42), y2 - 6 * sin(angle + .42)]
    canvas.add(Polygon(points, fillColor=TEAL, strokeColor=TEAL, strokeWidth=.5))


def class_view():
    """Current component/class view, grouped by architectural layer."""
    canvas = Drawing(500, 354)
    rows = [
        (304, "PRESENTATION", [
            (9, 150, "Web controllers", "workbench / memory / test"),
            (175, 150, "HuntAssistCommand", "typed Picocli commands"),
            (341, 150, "ChatSession", "conversational adapter"),
        ]),
        (224, "APPLICATION", [
            (9, 150, "Project / Evidence", "scope and observations"),
            (175, 150, "Memory / Playbook", "methods and review"),
            (341, 150, "Testing / AutoScan", "plan, crawl, execute"),
        ]),
        (144, "POLICY + EXTENSIONS", [
            (9, 150, "Scope / FormPolicy", "deterministic rules"),
            (175, 150, "TestingModule", "XssTestingModule"),
            (341, 150, "TestingExecutor", "XssProbeExecutor"),
        ]),
        (64, "INFRASTRUCTURE", [
            (9, 150, "Repositories", "JDBC / H2 / file memory"),
            (175, 150, "Ollama adapters", "rank / interpret / recipe"),
            (341, 150, "Browser adapters", "Playwright / Chrome"),
        ]),
    ]
    for y, label, entries in rows:
        canvas.add(String(9, y + 48, label, fontName="Helvetica-Bold", fontSize=7.4, fillColor=MUTED))
        for x, width, title, subtitle in entries:
            node(canvas, x, y, width, title, subtitle)

    for x in (84, 250, 416):
        arrow(canvas, x, 304, x, 266)
        arrow(canvas, x, 224, x, 186)
        arrow(canvas, x, 144, x, 106)
    arrow(canvas, 159, 245, 341, 245)
    arrow(canvas, 325, 165, 341, 165)
    arrow(canvas, 250, 144, 250, 106)
    return canvas


def use_case(canvas, x, y, width, label, second_line=None):
    canvas.add(Ellipse(x + width / 2, y + 20, width / 2, 20,
                       fillColor=colors.white, strokeColor=TEAL, strokeWidth=.75))
    if second_line:
        canvas.add(String(x + width / 2, y + 23, label, textAnchor="middle",
                          fontName="Helvetica-Bold", fontSize=7.6, fillColor=INK))
        canvas.add(String(x + width / 2, y + 12, second_line, textAnchor="middle",
                          fontName="Helvetica", fontSize=7.2, fillColor=MUTED))
    else:
        canvas.add(String(x + width / 2, y + 17, label, textAnchor="middle",
                          fontName="Helvetica-Bold", fontSize=7.6, fillColor=INK))


def use_case_view():
    """Updated hunter-facing use cases and local supporting actors."""
    canvas = Drawing(500, 286)
    canvas.add(Rect(112, 8, 378, 268, rx=8, ry=8, fillColor=colors.white,
                    strokeColor=colors.HexColor("#9ab2bd"), strokeWidth=.8))
    canvas.add(String(126, 260, "HuntAssist system boundary", fontName="Helvetica-Bold",
                      fontSize=8.5, fillColor=MUTED))

    canvas.add(Circle(45, 205, 9, fillColor=colors.white, strokeColor=TEAL))
    canvas.add(Line(45, 196, 45, 164, strokeColor=TEAL))
    canvas.add(Line(25, 184, 65, 184, strokeColor=TEAL))
    canvas.add(Line(45, 164, 29, 143, strokeColor=TEAL))
    canvas.add(Line(45, 164, 61, 143, strokeColor=TEAL))
    canvas.add(String(45, 128, "Authorized hunter", textAnchor="middle",
                      fontName="Helvetica-Bold", fontSize=8.2, fillColor=INK))

    cases = [
        (132, 204, 150, "Define workspace", "and scope"),
        (310, 204, 150, "Import captures", "and notes"),
        (132, 146, 150, "Review evidence", "and compare profiles"),
        (310, 146, 150, "Curate memory", "and playbooks"),
        (132, 88, 150, "Scan one URL", "for XSS"),
        (310, 88, 150, "Inspect plan", "payload and proof"),
        (132, 30, 150, "Capture session", "ephemerally"),
        (310, 30, 150, "Approve lesson", "or retire it"),
    ]
    for entry in cases:
        use_case(canvas, *entry)
    for y in (224, 166, 108, 50):
        arrow(canvas, 72, 185, 132, y)

    canvas.add(String(45, 78, "Local Ollama", textAnchor="middle",
                      fontName="Helvetica-Bold", fontSize=8, fillColor=INK))
    canvas.add(String(45, 67, "bounded proposals", textAnchor="middle",
                      fontName="Helvetica", fontSize=7.2, fillColor=MUTED))
    arrow(canvas, 76, 73, 310, 108)
    canvas.add(String(45, 35, "Harbor Desk", textAnchor="middle",
                      fontName="Helvetica-Bold", fontSize=8, fillColor=INK))
    canvas.add(String(45, 24, "loopback target", textAnchor="middle",
                      fontName="Helvetica", fontSize=7.2, fillColor=MUTED))
    arrow(canvas, 76, 35, 132, 96)
    return canvas


def sequence_view():
    """One-URL active XSS scan sequence with the model trust boundary shown."""
    canvas = Drawing(500, 330)
    participants = [
        (35, "Hunter/UI"),
        (120, "AutoScan"),
        (205, "Inspector"),
        (290, "TestingService"),
        (375, "Memory + LLM"),
        (460, "Browser + DB"),
    ]
    for x, label in participants:
        canvas.add(Rect(x - 35, 298, 70, 24, rx=4, ry=4, fillColor=PALE,
                        strokeColor=TEAL, strokeWidth=.7))
        canvas.add(String(x, 307, label, textAnchor="middle", fontName="Helvetica-Bold",
                          fontSize=7.2, fillColor=INK))
        canvas.add(Line(x, 298, x, 15, strokeColor=colors.HexColor("#b5c5cc"),
                        strokeWidth=.6, strokeDashArray=[2, 2]))

    events = [
        (278, 35, 120, "1  scan authorized URL"),
        (250, 120, 205, "2  crawl exact origin + discover inputs"),
        (222, 205, 460, "3  marker-first browser inspection"),
        (194, 120, 290, "4  request plan for reflected input"),
        (166, 290, 375, "5  retrieve cited methods"),
        (138, 375, 290, "6  constrained recipe data"),
        (110, 290, 460, "7  Java validates, compiles, executes"),
        (82, 460, 290, "8  reflection / execution proof / limits"),
        (54, 290, 460, "9  persist plan, run, evidence, draft lesson"),
        (26, 120, 35, "10 qualified result + approval gate"),
    ]
    for y, x1, x2, label in events:
        direction = 1 if x2 > x1 else -1
        arrow(canvas, x1, y, x2 - direction * 4, y)
        canvas.add(String((x1 + x2) / 2, y + 5, label, textAnchor="middle",
                          fontName="Helvetica", fontSize=6.7, fillColor=INK))
    canvas.add(Rect(0, 123, 82, 70, rx=5, ry=5, fillColor=colors.HexColor("#fff7df"),
                    strokeColor=colors.HexColor("#c99d32"), strokeWidth=.7))
    canvas.add(String(41, 182, "MODEL BOUNDARY", textAnchor="middle",
                      fontName="Helvetica-Bold", fontSize=6.8, fillColor=colors.HexColor("#755616")))
    canvas.add(String(41, 171, "No target, credentials,", textAnchor="middle",
                      fontName="Helvetica", fontSize=6.3, fillColor=colors.HexColor("#755616")))
    canvas.add(String(41, 161, "arbitrary JS or tools", textAnchor="middle",
                      fontName="Helvetica", fontSize=6.3, fillColor=colors.HexColor("#755616")))
    return canvas


def page_decoration(canvas, doc):
    width, height = letter
    canvas.setStrokeColor(colors.HexColor("#b3c3cd"))
    canvas.line(54, height - 44, width - 54, height - 44)
    canvas.setFillColor(MUTED)
    canvas.setFont("Helvetica-Bold", 8)
    canvas.drawString(54, height - 36, "EECS 3311  /  HUNTASSIST")
    canvas.setFont("Helvetica", 8)
    canvas.drawString(54, 32, "Stage 2 Implementation Report")
    canvas.drawRightString(width - 54, 32, str(doc.page))


def main():
    styles = getSampleStyleSheet()
    styles.add(ParagraphStyle(name="ReportTitle", fontName="Helvetica-Bold", fontSize=25,
                              leading=29, textColor=INK, spaceAfter=10, keepWithNext=True))
    styles.add(ParagraphStyle(name="ReportHeading", fontName="Helvetica-Bold", fontSize=15,
                              leading=18, textColor=INK, spaceBefore=11, spaceAfter=7, keepWithNext=True))
    styles.add(ParagraphStyle(name="FeatureHeading", fontName="Helvetica-Bold", fontSize=10.7,
                              leading=14, textColor=TEAL, spaceBefore=9, spaceAfter=4, keepWithNext=True))
    styles.add(ParagraphStyle(name="ReportBody", fontName="Helvetica", fontSize=10.2, leading=14.4,
                              textColor=INK, spaceAfter=7, alignment=TA_LEFT))
    styles.add(ParagraphStyle(name="ReportBullet", parent=styles["ReportBody"], leftIndent=12, firstLineIndent=-10))
    styles.add(ParagraphStyle(name="ReportCaption", fontName="Helvetica-Oblique", fontSize=8.5,
                              leading=11, textColor=MUTED, spaceBefore=4, spaceAfter=9))
    styles.add(ParagraphStyle(name="ReportCode", fontName="Courier", fontSize=8.2, leading=11,
                              textColor=INK, leftIndent=10, rightIndent=10, spaceAfter=3))

    source = (REPORT / "report.md").read_text(encoding="utf-8")
    if "--final" in sys.argv:
        blockers = (
            "Supplemental recordings are still required",
            "Supplemental segment",
            "This recording is required before submission",
            "must replace this planning text",
            "direct URL and actual timestamp pending",
        )
        unresolved = [blocker for blocker in blockers if blocker.lower() in source.lower()]
        if unresolved:
            raise ValueError("Final report still contains submission blockers: " + "; ".join(unresolved))

    story = []
    in_code = False
    for line in source.splitlines():
        if line.startswith("```"):
            in_code = not in_code
            continue
        if in_code:
            story.append(Paragraph(escape(line) or "&#160;", styles["ReportCode"]))
            continue
        if not line.strip():
            continue
        if line.startswith(("## 3. ", "## 7. ")):
            story.append(PageBreak())
        if line == "{{DIAGRAM:CLASS}}":
            heading = story.pop()
            story.append(KeepTogether([
                heading,
                class_view(),
                Paragraph("Figure 1. Current presentation, application, policy/extension, and infrastructure dependencies.",
                          styles["ReportCaption"]),
            ]))
            continue
        if line == "{{DIAGRAM:USE_CASE}}":
            heading = story.pop()
            story.append(KeepTogether([
                heading,
                use_case_view(),
                Paragraph("Figure 2. The authorized hunter controls scope, execution, sessions, and memory approval; supporting actors remain local.",
                          styles["ReportCaption"]),
            ]))
            continue
        if line == "{{DIAGRAM:SCAN_SEQUENCE}}":
            heading = story.pop()
            story.append(KeepTogether([
                heading,
                sequence_view(),
                Paragraph("Figure 3. One-URL active-XSS workflow. Java owns every safety-relevant decision around the bounded model proposal.",
                          styles["ReportCaption"]),
            ]))
            continue
        if line.startswith("# "):
            text, style = line[2:], "ReportTitle"
        elif line.startswith("## "):
            text, style = line[3:], "ReportHeading"
        elif line.startswith("### "):
            text, style = line[4:], "FeatureHeading"
        elif line.startswith("- "):
            text, style = "• " + line[2:], "ReportBullet"
        else:
            text, style = line, "ReportBody"
        if text.startswith("{{") and text.endswith("}}"):
            raise ValueError(f"Unresolved report marker: {text}")
        paragraph = Paragraph(inline(text), styles[style])
        story.append(KeepTogether([paragraph]) if style == "ReportBullet" else paragraph)
    document = SimpleDocTemplate(str(REPORT / "stage2-report.pdf"), pagesize=letter,
                                 leftMargin=54, rightMargin=54, topMargin=62, bottomMargin=48,
                                 title="HuntAssist Stage 2 Implementation Report", subject="EECS 3311 Software Design")
    document.build(story, onFirstPage=page_decoration, onLaterPages=page_decoration)


if __name__ == "__main__":
    main()
