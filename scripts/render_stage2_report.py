"""Render the implementation report from its Markdown source.

From the repository root, install the reproducible rendering dependencies with:
    python3 -m venv .venv
    .venv/bin/python -m pip install -r scripts/requirements-report.txt

Then run `.venv/bin/python scripts/render_stage2_report.py`. Add `--final` to
reject unresolved demonstration placeholders before publishing a complete report.
The output is `docs/stage-2/stage2-report.pdf`.
"""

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
    """Selected implemented classes, fields, operations, and extension contracts.

Solid navigable associations follow stored collaborators in the Java source.
Dashed hollow-triangle arrows are Java interface realizations. Parameter lists
are shortened to keep the core collaboration readable on one report page.
"""
    canvas = Drawing(500, 570)

    def uml_class(x, y, width, height, name, fields, operations, *, interface=False):
        header_height = 31 if interface else 23
        field_height = len(fields) * 11 + 9 if fields else 0
        header_bottom = y + height - header_height
        canvas.add(Rect(x, y, width, height, fillColor=colors.white,
                        strokeColor=TEAL, strokeWidth=.8))
        canvas.add(Rect(x, header_bottom, width, header_height, fillColor=PALE,
                        strokeColor=TEAL, strokeWidth=.8))
        if interface:
            canvas.add(String(x + width / 2, y + height - 11, "<<interface>>",
                              textAnchor="middle", fontName="Helvetica", fontSize=7, fillColor=MUTED))
        canvas.add(String(x + width / 2, header_bottom + 8, name, textAnchor="middle",
                          fontName="Helvetica-Bold", fontSize=8.4, fillColor=INK))
        cursor = header_bottom - 12
        for field in fields:
            canvas.add(String(x + 6, cursor, field, fontName="Courier", fontSize=7.1, fillColor=MUTED))
            cursor -= 11
        if fields:
            divider = header_bottom - field_height
            canvas.add(Line(x, divider, x + width, divider, strokeColor=TEAL, strokeWidth=.6))
            cursor = divider - 12
        for operation in operations:
            canvas.add(String(x + 6, cursor, operation, fontName="Courier", fontSize=7.1, fillColor=INK))
            cursor -= 11

    def relation(points, label=None, label_at=None, *, realization=False):
        from math import atan2, cos, sin
        for (x1, y1), (x2, y2) in zip(points, points[1:]):
            canvas.add(Line(x1, y1, x2, y2, strokeColor=TEAL, strokeWidth=.8,
                            strokeDashArray=[3, 2] if realization else None))
        (x1, y1), (x2, y2) = points[-2:]
        angle = atan2(y2 - y1, x2 - x1)
        size = 8 if realization else 5
        left = (x2 - size * cos(angle - .48), y2 - size * sin(angle - .48))
        right = (x2 - size * cos(angle + .48), y2 - size * sin(angle + .48))
        if realization:
            canvas.add(Polygon([x2, y2, *left, *right], fillColor=colors.white,
                               strokeColor=TEAL, strokeWidth=.8))
        else:
            canvas.add(Line(*left, x2, y2, strokeColor=TEAL, strokeWidth=.8))
            canvas.add(Line(*right, x2, y2, strokeColor=TEAL, strokeWidth=.8))
        if label:
            canvas.add(String(*label_at, label, fontName="Helvetica", fontSize=7, fillColor=MUTED))

    uml_class(10, 489, 180, 68, "TestingController", [],
              ["~ scan(...): String", "~ show(...): String"])
    uml_class(310, 489, 180, 68, "ChatSession", [],
              ["~ run(): int", "- handle(...): boolean"])
    uml_class(164, 380, 172, 84, "XssAutoScanService", [],
              ["+ start(...): Scan", "+ scan(...): Scan", "+ show(...): Scan", "+ history(...): List<Scan>"])
    uml_class(10, 267, 180, 80, "BrowserPageInspector", ["- executable: String"],
              ["+ discover(...): Discovery"])
    uml_class(284, 252, 206, 110, "TestingService",
              ["- modules: Map<String,TestingModule>", "- executors: Map<String,TestingExecutor>"],
              ["+ inspect(...): Inspection", "+ plan(...): Plan", "+ run(...): Run"])
    uml_class(10, 142, 190, 80, "TestingModule", [],
              ["+ info(): ModuleInfo", "+ baseline(): Probe", "+ propose(input): Proposal"], interface=True)
    uml_class(300, 142, 190, 80, "TestingExecutor", [],
              ["+ moduleId(): String", "+ validate(plan, probe): void", "+ execute(...): ProbeOutcome"], interface=True)
    uml_class(10, 27, 150, 92, "XssTestingModule",
              ["- memory: MemoryService", "- compiler: XssRecipeCompiler"],
              ["+ propose(input): Proposal", "+ baseline(): Probe"])
    uml_class(180, 27, 140, 92, "XssRecipeCompiler", [],
              ["+ compileResponse(...)", "    : Compilation", "+ compile(...): CompiledRecipe", "+ recompile(...)", "    : RecompiledRecipe"])
    uml_class(340, 27, 150, 92, "XssProbeExecutor",
              ["- browser: BrowserProbeExecutor", "- compiler: XssRecipeCompiler"],
              ["+ validate(...): void", "+ execute(...): ProbeOutcome"])

    relation([(100, 489), (100, 475), (210, 475), (210, 464)], "scans.start (background)", (107, 478))
    relation([(400, 489), (400, 475), (290, 475), (290, 464)], "scans.scan (synchronous)", (311, 478))
    relation([(164, 404), (100, 404), (100, 347)], "inspector", (108, 390))
    relation([(310, 380), (310, 372), (385, 372), (385, 362)], "testing", (405, 376))
    relation([(310, 252), (310, 235), (105, 235), (105, 222)], "modules [0..*]", (166, 239))
    relation([(410, 252), (410, 222)], "executors [0..*]", (416, 235))
    relation([(85, 119), (85, 142)], realization=True)
    relation([(415, 119), (415, 142)], realization=True)
    relation([(160, 73), (180, 73)])
    relation([(340, 73), (320, 73)])
    canvas.add(String(10, 12, "+ public   ~ package   - private    |    Solid arrow: stored collaborator    Dashed triangle: implements",
                      fontName="Helvetica", fontSize=6.8, fillColor=MUTED))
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
    """GUI background scan lifecycle and model trust boundary; CLI is synchronous."""
    canvas = Drawing(500, 438)
    participants = [
        (35, "Hunter / GUI"),
        (120, "AutoScan"),
        (205, "Scan worker"),
        (290, "TestingService"),
        (375, "Memory + LLM"),
        (460, "Browser / IO"),
    ]
    for x, label in participants:
        canvas.add(Rect(x - 35, 406, 70, 24, rx=4, ry=4, fillColor=PALE,
                        strokeColor=TEAL, strokeWidth=.7))
        canvas.add(String(x, 415, label, textAnchor="middle", fontName="Helvetica-Bold",
                          fontSize=7.2, fillColor=INK))
        canvas.add(Line(x, 406, x, 34, strokeColor=colors.HexColor("#b5c5cc"),
                        strokeWidth=.6, strokeDashArray=[2, 2]))

    events = [
        (386, 35, 120, "1  start: scope + slot"),
        (358, 120, 205, "2  launch one worker"),
        (330, 120, 35, "3  saved RUNNING + redirect"),
        (302, 205, 460, "4  bounded discovery + marker inspection"),
        (274, 205, 290, "5  plan reflected input"),
        (246, 290, 375, "6  retrieve cited methods"),
        (218, 375, 290, "7  constrained recipe data"),
        (190, 290, 460, "8  Java validates, compiles, executes"),
        (162, 460, 290, "9  reflection / execution proof / limits"),
        (134, 290, 460, "10  persist plan, run, evidence, draft lesson"),
        (106, 205, 120, "11  save progress / terminal state"),
        (78, 35, 120, "12  GET refresh: show"),
        (50, 120, 35, "13  saved result + limits"),
    ]
    for y, x1, x2, label in events:
        direction = 1 if x2 > x1 else -1
        arrow(canvas, x1, y, x2 - direction * 4, y)
        canvas.add(String((x1 + x2) / 2, y + 5, label, textAnchor="middle",
                          fontName="Helvetica", fontSize=6.7, fillColor=INK))
    canvas.add(Rect(0, 194, 82, 70, rx=5, ry=5, fillColor=colors.HexColor("#fff7df"),
                    strokeColor=colors.HexColor("#c99d32"), strokeWidth=.7))
    canvas.add(String(41, 253, "MODEL BOUNDARY", textAnchor="middle",
                      fontName="Helvetica-Bold", fontSize=6.8, fillColor=colors.HexColor("#755616")))
    canvas.add(String(41, 242, "No target, credentials,", textAnchor="middle",
                      fontName="Helvetica", fontSize=6.3, fillColor=colors.HexColor("#755616")))
    canvas.add(String(41, 232, "arbitrary JS or tools", textAnchor="middle",
                      fontName="Helvetica", fontSize=6.3, fillColor=colors.HexColor("#755616")))
    canvas.add(String(0, 13, "GUI start returns immediately; refresh reads saved progress. CLI scan executes synchronously.",
                      fontName="Helvetica", fontSize=7.2, fillColor=MUTED))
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
                              textColor=INK, spaceAfter=7, alignment=TA_LEFT,
                              allowWidows=0, allowOrphans=0))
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
        feature_section = source.split("## 2. Feature-to-implementation mapping", 1)[1].split("## 3.", 1)[0]
        feature_blocks = re.split(r"(?m)^### (F\d{2})[^\n]*\n", feature_section)
        mapped = dict(zip(feature_blocks[1::2], feature_blocks[2::2]))
        for number in range(1, 19):
            feature = f"F{number:02d}"
            body = mapped.get(feature, "")
            video = re.search(r"\*\*Video link/timestamp:\*\*([^\n]+)", body)
            if not video or not re.search(r"https://[^)\s]+#t=\d+(?:\.\d+)?", video[1]):
                raise ValueError(f"{feature} needs a direct demonstration link with an actual timestamp")
        prefix = "https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/"
        for link in re.findall(r"\]\((https://[^)]+)\)", source):
            if link.startswith(prefix):
                relative = link[len(prefix):].split("#", 1)[0]
                if relative.endswith((".mp4", ".webm")) and not (ROOT / relative).is_file():
                    raise ValueError("Demonstration file is missing locally: " + relative)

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
                Paragraph("Figure 1. Selected active-testing UML classes and extension contracts. Fields and operations are source-verified; parameter lists and unrelated collaborators are omitted for readability.",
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
                Paragraph("Figure 3. GUI background scan and saved-progress workflow. Browser / IO combines the inspector, browser executor, and storage collaborators; refresh can occur while work is still running. Java owns every safety-relevant decision around the model proposal.",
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
        # A separately wrapped bullet can defeat a preceding heading's
        # keepWithNext. Group consecutive headings with their first paragraph.
        heading_styles = {"ReportTitle", "ReportHeading", "FeatureHeading"}
        headings = []
        if style not in heading_styles:
            while (story and isinstance(story[-1], Paragraph)
                   and story[-1].style.name in heading_styles):
                headings.insert(0, story.pop())
        if headings:
            story.append(KeepTogether([*headings, paragraph]))
        else:
            story.append(KeepTogether([paragraph]) if style == "ReportBullet" else paragraph)
    document = SimpleDocTemplate(str(REPORT / "stage2-report.pdf"), pagesize=letter,
                                 leftMargin=54, rightMargin=54, topMargin=62, bottomMargin=48,
                                 title="HuntAssist Stage 2 Implementation Report", subject="EECS 3311 Software Design")
    document.build(story, onFirstPage=page_decoration, onLaterPages=page_decoration)


if __name__ == "__main__":
    main()
