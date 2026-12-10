"""Revise a supplied PPTX in place at the XML-part level, preserving its theme/assets."""

from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
from xml.dom import minidom as D
from zipfile import ZipFile, ZIP_DEFLATED

import cv2
import numpy as np

from export_paper import paragraphs, word_paragraph


ROOT = Path(__file__).resolve().parents[1]
DEST = ROOT / "docs/presentation"
OUTPUT = DEST / "Распознавание_попаданий_доработанная.pptx"
DRAW = "http://schemas.openxmlformats.org/drawingml/2006/main"
PRES = "http://schemas.openxmlformats.org/presentationml/2006/main"
RELS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
PKG = "http://schemas.openxmlformats.org/package/2006/relationships"
EMU = 914400


def elements(node, tag):
    return list(node.getElementsByTagName(tag))


def child(node, tag):
    return next((c for c in node.childNodes if c.nodeType == c.ELEMENT_NODE and c.tagName == tag), None)


def make(doc, tag, attrs=None):
    ns = DRAW if tag.startswith("a:") else PRES if tag.startswith("p:") else None
    item = doc.createElementNS(ns, tag)
    for key, value in (attrs or {}).items():
        item.setAttribute(key, str(value))
    return item


def shape(doc, identifier):
    for item in elements(doc, "p:sp"):
        desc = elements(item, "p:cNvPr")[0]
        if desc.getAttribute("id") == str(identifier):
            return item
    raise ValueError(f"Missing shape {identifier}")


def set_text(item, lines, *, size=18, font="Montserrat", bullet=False, align=None, spacing=10):
    doc = item.ownerDocument
    body = elements(item, "p:txBody")[0]
    props = child(body, "a:bodyPr")
    for attr in ("lIns", "rIns", "tIns", "bIns"):
        props.setAttribute(attr, "45720")
    for old in list(props.childNodes):
        props.removeChild(old)
    props.appendChild(make(doc, "a:normAutofit"))
    old_paras = [p for p in body.childNodes if p.nodeType == p.ELEMENT_NODE and p.tagName == "a:p"]
    first = old_paras[0] if old_paras else None
    old_props = child(first, "a:pPr") if first else None
    inherited_align = old_props.getAttribute("algn") if old_props else "l"
    for para in old_paras:
        body.removeChild(para)
    for index, line in enumerate(lines):
        para = make(doc, "a:p")
        ppr = make(doc, "a:pPr", {"algn": align or inherited_align or "l", "lvl": 0,
                                  "marL": 300000 if bullet else 0, "indent": -220000 if bullet else 0})
        ln = make(doc, "a:lnSpc"); ln.appendChild(make(doc, "a:spcPct", {"val": 108000})); ppr.appendChild(ln)
        if index:
            before = make(doc, "a:spcBef"); before.appendChild(make(doc, "a:spcPts", {"val": round(spacing * 100)})); ppr.appendChild(before)
        if bullet:
            ppr.appendChild(make(doc, "a:buFont", {"typeface": font}))
            ppr.appendChild(make(doc, "a:buChar", {"char": "●"}))
        else:
            ppr.appendChild(make(doc, "a:buNone"))
        para.appendChild(ppr)
        run = make(doc, "a:r")
        rpr = make(doc, "a:rPr", {"lang": "ru-RU", "sz": round(size * 100)})
        fill = make(doc, "a:solidFill"); fill.appendChild(make(doc, "a:srgbClr", {"val": "000000"})); rpr.appendChild(fill)
        for tag in ("a:latin", "a:ea", "a:cs", "a:sym"):
            rpr.appendChild(make(doc, tag, {"typeface": font}))
        run.appendChild(rpr)
        text = make(doc, "a:t"); text.appendChild(doc.createTextNode(line)); run.appendChild(text)
        para.appendChild(run); para.appendChild(make(doc, "a:endParaRPr", {"sz": round(size * 100)})); body.appendChild(para)


def move(item, x, y, width, height):
    transform = elements(item, "a:xfrm")[0]
    off, extent = child(transform, "a:off"), child(transform, "a:ext")
    off.setAttribute("x", str(round(x * EMU))); off.setAttribute("y", str(round(y * EMU)))
    extent.setAttribute("cx", str(round(width * EMU))); extent.setAttribute("cy", str(round(height * EMU)))


def textbox(doc, template, identifier, text, x, y, width, height, *, size=15, font="Montserrat", align="l", bullet=False, spacing=8):
    item = template.cloneNode(True)
    desc = elements(item, "p:cNvPr")[0]
    desc.setAttribute("id", str(identifier)); desc.setAttribute("name", f"Project annotation {identifier}")
    for placeholder in elements(item, "p:ph"):
        placeholder.parentNode.removeChild(placeholder)
    move(item, x, y, width, height)
    set_text(item, text if isinstance(text, list) else [text], size=size, font=font, align=align, bullet=bullet, spacing=spacing)
    elements(doc, "p:spTree")[0].appendChild(item)
    return item


def caption(doc, template, identifier, text, x, y, width, *, size=12):
    return textbox(doc, template, identifier, text, x, y, width, .34, size=size, align="c")


def picture(doc, identifier):
    for item in elements(doc, "p:pic"):
        if elements(item, "p:cNvPr")[0].getAttribute("id") == str(identifier):
            return item
    raise ValueError(identifier)


def fit_picture(doc, identifier, width_px, height_px, x, y, width, height):
    scale = min(width / width_px, height / height_px)
    w, h = width_px * scale, height_px * scale
    move(picture(doc, identifier), x + (width-w)/2, y + (height-h)/2, w, h)


def replace_note(raw, text):
    doc = D.parseString(raw)
    for sp in elements(doc, "p:sp"):
        ph = elements(sp, "p:ph")
        if ph and ph[0].getAttribute("type") == "body":
            set_text(sp, text.split("\n\n"), size=12, spacing=5)
            return doc.toxml(encoding="utf-8")
    raise ValueError("No notes body")


def export_handout():
    speech = (DEST / "speech.md").read_text(encoding="utf-8")
    questions = (DEST / "questions.md").read_text(encoding="utf-8")
    content = []
    for kind, value in paragraphs(speech + "\n\n" + questions):
        if kind == "table":
            raise ValueError("Unexpected table")
        content.append(word_paragraph(value, kind))
    document = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>' + ''.join(content) + '<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1134" w:bottom="1134" w:left="1134" w:right="1134"/></w:sectPr></w:body></w:document>'
    path = DEST / "Выступление_и_ответы.docx"
    with ZipFile(ROOT / "docs/article_opencv.docx") as template, ZipFile(path, "w", ZIP_DEFLATED) as out:
        for info in template.infolist():
            out.writestr(info, document.encode() if info.filename == "word/document.xml" else template.read(info.filename))
    return path


def build(source):
    DEST.mkdir(parents=True, exist_ok=True)
    stats = json.loads((ROOT / "outputs/analysis/statistics.json").read_text())
    assert (stats["total"]["true_positive"], stats["total"]["false_positive"], stats["total"]["false_negative"]) == (15, 0, 5)
    assert round(stats["total"]["mean_error_mm"], 3) == .210
    with ZipFile(source) as original:
        parts = {info.filename: original.read(info.filename) for info in original.infolist()}
        info_by_name = {info.filename: info for info in original.infolist()}
    slides = {i: D.parseString(parts[f"ppt/slides/slide{i}.xml"]) for i in range(2, 12)}
    title_ids = {2:67, 3:77, 4:99, 5:107, 6:115, 7:124, 8:134, 9:143, 10:152, 11:161}
    template = shape(slides[11], 163)
    titles = {2:"Для чего это нужно?", 3:"Как работает программа", 4:"Пример: мишень T001",
              5:"Центр, перспектива и масштаб", 6:"От маски повреждений к центрам",
              8:"Два выстрела — одна область", 9:"Разрыв бумаги: центры не разделены",
              10:"Два разных типа результата", 11:"Выводы и дальнейшая работа"}
    for i, text in titles.items():
        set_text(shape(slides[i], title_ids[i]), [text], size=27 if i != 9 else 25, font="Montserrat Medium", align="c" if i not in (2,11) else "l")
    set_text(shape(slides[2], 68), [
        "Получать координаты попаданий из фотографии бумажной мишени.",
        "Использовать их для сравнения серий и анализа тренировок.",
        "Следующий прикладной этап — интеграция в журнал тренировок."], size=16, bullet=True, spacing=13)
    stages = {78:"Фото и число выстрелов", 79:"Границы листа", 80:"Исправление перспективы",
              81:"Кольца, центр и масштаб", 82:"Нормализация: 20 пикселей/мм",
              83:"Маска повреждений", 84:"Очистка и связные области", 85:"Центры и неопределённость",
              86:"Координаты в мм, изображения и отчёт"}
    for identifier, text in stages.items():
        set_text(shape(slides[3], identifier), [text], size=14, align="c", spacing=0)
    textbox(slides[3], template, 2001, "Python · OpenCV · NumPy", .55, 5.13, 5.5, .28, size=12)
    set_text(shape(slides[4], 100), ["Два выстрела, пули 4,50 мм.", "Видны границы листа; есть наклон и тень.",
                                    "Две доли повреждения соединены разрывом бумаги.",
                                    "Задача: восстановить геометрию и найти оба центра."], size=17, bullet=True, spacing=12)
    set_text(shape(slides[7], 124), ["Когда начинаются", "проблемы?"], size=32, font="Montserrat Medium", spacing=0)
    move(shape(slides[7], 124), .35, 1.1, 4.45, 1.35)
    textbox(slides[7], template, 2002, ["Близкие попадания", "Соединённые повреждения", "Фрагменты бумаги закрывают отверстие"], .45, 2.72, 4.25, 1.45, size=17, bullet=True, spacing=9)
    set_text(shape(slides[11], 163), [
        "Работает полный конвейер: фото → нормализация → координаты и статусы.",
        "Основное ограничение — разделение близких попаданий; сложные случаи требуют проверки.",
        "Далее: расширение данных, доработка OpenCV и сравнение с нейросетью на новых мишенях."], size=18, bullet=True, spacing=17)
    # Preserve the original visual examples, repositioning only to make room for captions.
    picture_pairs = {5:[(108,"image3.png"),(109,"image5.png")], 6:[(117,"image4.png"),(118,"image12.png")],
                     8:[(136,"image11.png"),(137,"image14.png")], 9:[(145,"image9.png"),(146,"image13.png")],
                     10:[(154,"image10.png"),(155,"image8.png")]}
    for i, pair in picture_pairs.items():
        for column, (identifier, filename) in enumerate(pair):
            image = cv2.imdecode(np.frombuffer(parts['ppt/media/'+filename], dtype=np.uint8), cv2.IMREAD_UNCHANGED)
            fit_picture(slides[i], identifier, image.shape[1], image.shape[0], .70 + column*4.35, 1.52, 3.72, 3.42)
    caption(slides[5], template, 2101, "Поиск стандартных колец", .68, 1.13, 3.78)
    caption(slides[5], template, 2102, "Нормализация: 20 пикселей/мм", 5.03, 1.13, 3.78)
    textbox(slides[5], template, 2103, "Координаты: X вправо, Y вверх относительно центра мишени.", .70, 5.12, 7.9, .27, size=11)
    caption(slides[6], template, 2201, "Маска: цвет, яркость и морфология", .68, 1.13, 3.78, size=11.5)
    caption(slides[6], template, 2202, "Два кандидата разделения", 5.03, 1.13, 3.78)
    textbox(slides[6], template, 2203, "Оранжевый: центр предложен автоматически и требует проверки.", .70, 5.12, 7.9, .27, size=11)
    for i, identifiers, left, right, footer in [
        (8,(2301,2302,2303),"OpenCV: один центр","Ручная разметка: два центра","T003 · Расстояние ручных центров: 0,955 мм · Один пропуск"),
        (9,(2401,2402,2403),"Диагностический кандидат","Ручная разметка: два центра","T006 · В итоговом списке 0 центров; повреждение требует проверки"),
        (10,(2501,2502,2503),"T005: два кандидата разделения","T009: две отдельные пробоины","Оранжевый — нужна проверка; зелёный — отдельная компактная пробоина")]:
        caption(slides[i], template, identifiers[0], left, .68, 1.13, 3.78, size=11.5)
        caption(slides[i], template, identifiers[1], right, 5.03, 1.13, 3.78, size=11.5)
        textbox(slides[i], template, identifiers[2], footer, .70, 5.12, 7.9, .27, size=10.5)
    # Clone a source slide, retaining its background, layout, logo and slide-number field.
    data_slide = D.parseString(parts['ppt/slides/slide11.xml'])
    result_slide = D.parseString(parts['ppt/slides/slide11.xml'])
    for doc, title in [(data_slide,"Данные и проверка качества"),(result_slide,"Результаты на 10 мишенях")]:
        set_text(shape(doc, 161), [title], size=27, font="Montserrat Medium", align="c")
        body = shape(doc, 163); body.parentNode.removeChild(body)
    textbox(data_slide, template, 3001, ["Мишень для пневматической винтовки, 10 м.", "Пули H&N Finale Match Light, 4,50 мм.",
                "По два выстрела на каждой мишени.", "Центры проверены вручную.",
                "Сопоставление один к одному, допуск 1 мм."], .48, 1.37, 5.65, 3.65, size=17, bullet=True, spacing=12)
    textbox(data_slide, template, 3002, "10", 6.35, 1.55, 2.3, .90, size=52, font="Montserrat Medium", align="c")
    caption(data_slide, template, 3003, "разных мишеней", 6.15, 2.46, 2.7, size=15)
    textbox(data_slide, template, 3004, "20", 6.35, 3.00, 2.3, .90, size=52, font="Montserrat Medium", align="c")
    caption(data_slide, template, 3005, "ручных центров", 6.15, 3.91, 2.7, size=15)
    textbox(data_slide, template, 3006, "Первичная выборка разработки; независимый тест ещё предстоит.", .55, 5.13, 8.0, .28, size=11)
    textbox(result_slide, template, 3101, "15 / 20", .65, 1.33, 4.05, .85, size=44, font="Montserrat Medium", align="c")
    caption(result_slide, template, 3102, "центров совпали с разметкой", .65, 2.20, 4.05, size=14)
    textbox(result_slide, template, 3103, "0,210 мм", 5.02, 1.33, 4.05, .85, size=40, font="Montserrat Medium", align="c")
    caption(result_slide, template, 3104, "среднее расхождение с ручной разметкой", 4.90, 2.20, 4.20, size=12.5)
    textbox(result_slide, template, 3105, ["Пропусков: 5     ·     Лишних точек: 0",
                "Precision: 100 %     Recall: 75 %     F1: 85,7 %"], .65, 2.95, 8.1, 1.04, size=18, align="c", spacing=12)
    textbox(result_slide, template, 3106, ["В 15 найденных входят 6 кандидатов разделения.",
                "Без отметки неопределённости: 9/20, полнота 45 %."], .65, 4.12, 7.9, .64, size=13, align="c", spacing=3)
    textbox(result_slide, template, 3107, "Допуск 1 мм · 10 мишеней · Среднее рассчитано по 15 совпавшим парам", .55, 5.13, 8.0, .28, size=10.5)
    slides[12], slides[13] = data_slide, result_slide
    for i, doc in slides.items():
        parts[f'ppt/slides/slide{i}.xml'] = doc.toxml(encoding='utf-8')
    order = [1,2,12,3,4,5,6,7,8,9,10,13,11]
    speech = (DEST / 'speech.md').read_text(encoding='utf-8')
    sections = re.split(r'^## Слайд \d+\. .*\n', speech, flags=re.M)[1:]
    assert len(sections) == len(order)
    source_note = parts['ppt/notesSlides/notesSlide11.xml']
    for visible_number, (part_number, content) in enumerate(zip(order, sections), 1):
        note_path = f'ppt/notesSlides/notesSlide{part_number}.xml'
        parts[note_path] = replace_note(parts.get(note_path, source_note), content.strip())
        if part_number >= 12:
            rel_path = f'ppt/slides/_rels/slide{part_number}.xml.rels'
            rel = D.parseString(parts['ppt/slides/_rels/slide11.xml.rels'])
            for element in elements(rel,'Relationship'):
                if element.getAttribute('Type').endswith('/notesSlide'):
                    element.setAttribute('Target', f'../notesSlides/notesSlide{part_number}.xml')
            parts[rel_path] = rel.toxml(encoding='utf-8')
            note_rels = D.parseString(parts['ppt/notesSlides/_rels/notesSlide11.xml.rels'])
            for element in elements(note_rels,'Relationship'):
                if element.getAttribute('Type').endswith('/slide'):
                    element.setAttribute('Target', f'../slides/slide{part_number}.xml')
            parts[f'ppt/notesSlides/_rels/notesSlide{part_number}.xml.rels'] = note_rels.toxml(encoding='utf-8')
    pres = D.parseString(parts['ppt/presentation.xml'])
    rel = D.parseString(parts['ppt/_rels/presentation.xml.rels'])
    max_rid = max(int(el.getAttribute('Id')[3:]) for el in elements(rel,'Relationship'))
    slide_list = elements(pres,'p:sldIdLst')[0]
    old_nodes = list(elements(slide_list,'p:sldId'))
    nodes = {i+1:node for i,node in enumerate(old_nodes)}
    max_id = max(int(node.getAttribute('id')) for node in old_nodes)
    for offset, i in enumerate([12,13],1):
        rid = f'rId{max_rid+offset}'
        node = pres.createElementNS(PRES,'p:sldId'); node.setAttribute('id',str(max_id+offset));node.setAttributeNS(RELS,'r:id',rid);nodes[i]=node
        relationship = rel.createElementNS(PKG,'Relationship')
        for k,v in {'Id':rid,'Type':RELS+'/slide','Target':f'slides/slide{i}.xml'}.items():relationship.setAttribute(k,v)
        rel.documentElement.appendChild(relationship)
    for node in list(slide_list.childNodes):slide_list.removeChild(node)
    for i in order:slide_list.appendChild(nodes[i])
    parts['ppt/presentation.xml'] = pres.toxml(encoding='utf-8');parts['ppt/_rels/presentation.xml.rels'] = rel.toxml(encoding='utf-8')
    types = D.parseString(parts['[Content_Types].xml'])
    for i in [12,13]:
        for name, content_type in [(f'/ppt/slides/slide{i}.xml','application/vnd.openxmlformats-officedocument.presentationml.slide+xml'),
                                   (f'/ppt/notesSlides/notesSlide{i}.xml','application/vnd.openxmlformats-officedocument.presentationml.notesSlide+xml')]:
            node=types.createElement('Override');node.setAttribute('PartName',name);node.setAttribute('ContentType',content_type);types.documentElement.appendChild(node)
    parts['[Content_Types].xml'] = types.toxml(encoding='utf-8')
    if 'docProps/app.xml' in parts:
        app = D.parseString(parts['docProps/app.xml'])
        for tag in ['Slides','Notes']:
            for node in elements(app,tag):
                for old in list(node.childNodes):node.removeChild(old)
                node.appendChild(app.createTextNode('13'))
        parts['docProps/app.xml'] = app.toxml(encoding='utf-8')
    with ZipFile(OUTPUT,'w',ZIP_DEFLATED) as out:
        for name, raw in parts.items():
            out.writestr(info_by_name.get(name,name),raw)
    with ZipFile(source) as archive:
        title_unchanged = parts['ppt/slides/slide1.xml'] == archive.read('ppt/slides/slide1.xml')
    manifest = {'source':str(source),'source_sha256':hashlib.sha256(source.read_bytes()).hexdigest(),
                'output_sha256':hashlib.sha256(OUTPUT.read_bytes()).hexdigest(),'slide_count':13,
                'visible_slide_part_order':order,'source_title_slide_unchanged':title_unchanged,
                'notes_embedded':13,'statistics_sha256':hashlib.sha256((ROOT/'outputs/analysis/statistics.json').read_bytes()).hexdigest()}
    (DEST/'revision.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    handout=export_handout()
    print(OUTPUT);print(handout)


if __name__ == '__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('source',type=Path)
    build(parser.parse_args().source)
