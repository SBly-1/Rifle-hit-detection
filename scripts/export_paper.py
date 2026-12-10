"""Export the paper body to an editable DOCX and a printable HTML, using stdlib."""

from html import escape
from pathlib import Path
import re
from xml.sax.saxutils import escape as xml_escape
from zipfile import ZipFile, ZIP_DEFLATED


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "docs/article_opencv.md"


def paragraphs(text):
    blocks = []
    for part in text.strip().split("\n\n"):
        lines = part.splitlines()
        if part.startswith("# "):
            blocks.append(("title", part[2:]))
        elif part.startswith("## "):
            blocks.append(("heading", part[3:]))
        elif part.startswith("|"):
            blocks.append(("table", [[cell.strip() for cell in line.strip("|").split("|")] for line in lines if not re.fullmatch(r"[|\s:\-]+", line)]))
        elif re.match(r"\d+\. ", part):
            blocks.extend(("reference", line) for line in lines)
        else:
            blocks.append(("paragraph", " ".join(lines)))
    return blocks


def word_paragraph(text, kind="paragraph"):
    style = {"title": "Title", "heading": "Heading1", "reference": "Reference"}.get(kind, "Normal")
    return f'<w:p><w:pPr><w:pStyle w:val="{style}"/></w:pPr><w:r><w:t xml:space="preserve">{xml_escape(text)}</w:t></w:r></w:p>'


def export():
    blocks = paragraphs(SOURCE.read_text(encoding="utf-8"))
    body, html = [], []
    for kind, content in blocks:
        if kind == "table":
            rows = []
            for index, cells in enumerate(content):
                cells_xml = []
                for cell in cells:
                    cells_xml.append('<w:tc><w:tcPr><w:tcW w:w="4800" w:type="dxa"/></w:tcPr>' + word_paragraph(cell, "reference") + '</w:tc>')
                rows.append('<w:tr>' + ('<w:trPr><w:tblHeader/></w:trPr>' if index == 0 else '') + ''.join(cells_xml) + '</w:tr>')
            body.append('<w:tbl><w:tblPr><w:tblW w:w="0" w:type="auto"/><w:tblBorders>' + ''.join(f'<w:{edge} w:val="single" w:sz="4" w:color="808080"/>' for edge in ("top", "left", "bottom", "right", "insideH", "insideV")) + '</w:tblBorders></w:tblPr>' + ''.join(rows) + '</w:tbl>')
            html.append('<table>' + ''.join('<tr>' + ''.join(f'<{"th" if index == 0 else "td"}>{escape(cell)}</{"th" if index == 0 else "td"}>' for cell in cells) + '</tr>' for index, cells in enumerate(content)) + '</table>')
        else:
            body.append(word_paragraph(content, kind))
            tag = {"title": "h1", "heading": "h2"}.get(kind, "p")
            html.append(f'<{tag} class="{kind}">{escape(content)}</{tag}>')
    styles = '''<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Times New Roman" w:hAnsi="Times New Roman" w:cs="Times New Roman"/><w:sz w:val="28"/><w:lang w:val="ru-RU"/></w:rPr></w:rPrDefault>
<w:pPrDefault><w:pPr><w:spacing w:after="80" w:line="276" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults>
<w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/><w:pPr><w:jc w:val="both"/><w:ind w:firstLine="709"/></w:pPr></w:style>
<w:style w:type="paragraph" w:styleId="Title"><w:name w:val="Title"/><w:basedOn w:val="Normal"/><w:pPr><w:keepNext/><w:jc w:val="center"/><w:ind w:firstLine="0"/><w:spacing w:after="180"/></w:pPr><w:rPr><w:b/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/><w:pPr><w:keepNext/><w:ind w:firstLine="0"/><w:spacing w:before="140" w:after="60"/></w:pPr><w:rPr><w:b/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="Reference"><w:name w:val="Reference"/><w:basedOn w:val="Normal"/><w:pPr><w:jc w:val="left"/><w:ind w:firstLine="0"/></w:pPr><w:rPr><w:sz w:val="24"/></w:rPr></w:style>
</w:styles>'''
    document = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>' + ''.join(body) + '<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1134" w:bottom="1134" w:left="1134" w:right="1134"/></w:sectPr></w:body></w:document>'
    destination = SOURCE.with_suffix(".docx")
    with ZipFile(destination, "w", ZIP_DEFLATED) as archive:
        archive.writestr("[Content_Types].xml", '<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/></Types>')
        archive.writestr("_rels/.rels", '<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>')
        archive.writestr("word/_rels/document.xml.rels", '<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>')
        archive.writestr("word/document.xml", document)
        archive.writestr("word/styles.xml", styles)
    preview = ROOT / "outputs/analysis/article.html"
    preview.parent.mkdir(parents=True, exist_ok=True)
    preview.write_text('''<!doctype html><html lang="ru"><meta charset="utf-8"><title>Распознавание попаданий — текст статьи</title>
<style>@page{size:A4;margin:2cm}*{box-sizing:border-box}body{max-width:17cm;margin:30px auto;color:#000;background:white;font:14pt/1.15 "Times New Roman",serif}h1,h2{font-size:14pt}h1{text-align:center;margin:0 0 12pt}h2{margin:12pt 0 5pt;break-after:avoid}p{margin:0 0 5pt;text-align:justify;text-indent:1.25cm;orphans:2;widows:2}p.reference{font-size:12pt;text-align:left;text-indent:0;overflow-wrap:anywhere}table{width:100%;border-collapse:collapse;font-size:12pt;margin:8pt 0}td,th{border:1px solid #888;padding:4pt;text-align:left}tr{break-inside:avoid}@media print{body{margin:0;max-width:none}}</style>
''' + '\n'.join(html) + '</html>\n', encoding="utf-8")
    print(destination)
    print(preview)


if __name__ == "__main__":
    export()
