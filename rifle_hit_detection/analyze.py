"""Analyze frozen OpenCV predictions without rerunning or tuning the detector."""

from __future__ import annotations

import argparse
import csv
import hashlib
from html import escape
import json
from pathlib import Path
import shutil

import cv2
import numpy as np

from .annotations import load_annotations
from .detect import distance_peaks, physical_kernel
from .evaluate import evaluate_run, html_page, match_centers, metric_summary
from .normalize import ROOT


def write_csv(path: Path, rows: list[dict], fields: list[str] | None = None) -> None:
    with path.open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=fields or list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)


def centers_mm(entry: dict) -> np.ndarray:
    cx, cy = entry["target_center_px"]
    return np.array([[(hit["x_px"] - cx) / entry["pixels_per_mm"],
                      (cy - hit["y_px"]) / entry["pixels_per_mm"]] for hit in entry["hits"]]).reshape(-1, 2)


def score_cases(cases: list[dict], tolerance: float, reliable_only: bool = False) -> dict:
    totals = np.zeros(3, dtype=int)
    errors = []
    for case in cases:
        hits = [hit for hit in case["detection"]["hits"] if not reliable_only or not hit["uncertain"]]
        predicted = np.array([[hit["x_mm"], hit["y_mm"]] for hit in hits]).reshape(-1, 2)
        truth = centers_mm(case["annotation"])
        pairs = match_centers(predicted, truth, tolerance)
        totals += [len(pairs), len(predicted) - len(pairs), len(truth) - len(pairs)]
        errors.extend(distance for _, _, distance in pairs)
    return {"targets": len(cases), "reference_centers": sum(len(case["annotation"]["hits"]) for case in cases),
            **metric_summary(*(int(value) for value in totals), errors)}


def inspect_components(mask: np.ndarray, ppm: float, config: dict, target: str) -> list[dict]:
    """Expose maxima before the detector's distance suppression, using frozen masks."""
    count, labels, stats, _ = cv2.connectedComponentsWithStats(mask)
    rows = []
    for label in range(1, count):
        x, y, width, height, area = [int(value) for value in stats[label]]
        component = np.uint8(labels[y:y+height, x:x+width] == label) * 255
        padded = cv2.copyMakeBorder(component, 1, 1, 1, 1, cv2.BORDER_CONSTANT, value=0)
        distance = cv2.distanceTransform(padded, cv2.DIST_L2, cv2.DIST_MASK_PRECISE)[1:-1, 1:-1]
        neighborhood = physical_kernel(config["peak_neighborhood_mm"] / 2, ppm)
        local = (distance >= cv2.dilate(distance, neighborhood) - .01) & (distance >= config["min_peak_radius_mm"] * ppm)
        nlocal, local_labels, _, points = cv2.connectedComponentsWithStats(np.uint8(local) * 255)
        peaks = []
        for index in range(1, nlocal):
            radius = float(distance[local_labels == index].max()) / ppm
            if radius <= config["max_peak_radius_diameters"] * config["pellet_diameter_mm"]:
                peaks.append({"x_px": float(points[index, 0] + x), "y_px": float(points[index, 1] + y),
                              "radius_mm": radius})
        kept = distance_peaks(component, ppm, config)
        rows.append({"target_id": target, "mask_component_id": label, "area_mm2": area / ppm ** 2,
                     "max_extent_mm": max(width, height) / ppm, "raw_maxima": len(peaks),
                     "retained_maxima": len(kept), "raw_peaks": peaks,
                     "retained_peaks": [{"x_px": point["x"] + x, "y_px": point["y"] + y,
                                         "radius_mm": point["radius_mm"]} for point in kept]})
    return rows


def comparison_image(case: dict, output: Path) -> None:
    entry, result, folder = case["annotation"], case["result"], case["folder"]
    photo = cv2.imread(str(folder / "normalized.png"))
    mask = cv2.imread(str(folder / "damage_mask.png"), cv2.IMREAD_GRAYSCALE)
    panels = [photo.copy(), cv2.cvtColor(mask, cv2.COLOR_GRAY2BGR)]
    ppm = entry["pixels_per_mm"]
    pairs = match_centers([[hit["x_mm"], hit["y_mm"]] for hit in result["detection"]["hits"]], centers_mm(entry), 1.0)
    matched = {index for _, index, _ in pairs}
    for panel in panels:
        for index, hit in enumerate(entry["hits"]):
            center = (round(hit["x_px"]), round(hit["y_px"]))
            radius = round(hit["diameter_mm"] * ppm / 2)
            cv2.circle(panel, center, radius, (255, 145, 0), 2, cv2.LINE_AA)
            cv2.circle(panel, center, 3, (255, 145, 0), -1, cv2.LINE_AA)
            if index not in matched:
                cv2.drawMarker(panel, center, (0, 0, 240), cv2.MARKER_TILTED_CROSS, 16, 2)
            text = f'R{index+1}' + (' FN' if index not in matched else '')
            at = (center[0] - radius - 35, center[1] - radius - 9)
            cv2.putText(panel, text, at, cv2.FONT_HERSHEY_SIMPLEX, .45, (255, 255, 255), 3, cv2.LINE_AA)
            cv2.putText(panel, text, at, cv2.FONT_HERSHEY_SIMPLEX, .45, (180, 80, 0), 1, cv2.LINE_AA)
        for index, hit in enumerate(result["detection"]["hits"], 1):
            center = (round(hit["x_px"]), round(hit["y_px"]))
            color = (0, 150, 255) if hit["uncertain"] else (40, 200, 40)
            cv2.circle(panel, center, 5, color, -1, cv2.LINE_AA)
            cv2.putText(panel, f'D{index}', (center[0]+8, center[1]+15), cv2.FONT_HERSHEY_SIMPLEX, .45, color, 1, cv2.LINE_AA)
        for region in result["detection"]["unresolved_regions"]:
            for hit in region["candidates"]:
                center = (round(hit["x_px"]), round(hit["y_px"]))
                cv2.drawMarker(panel, center, (255, 0, 255), cv2.MARKER_DIAMOND, 14, 2)
    cx, cy = np.rint([[hit["x_px"], hit["y_px"]] for hit in entry["hits"]]).mean(axis=0).astype(int)
    half = round(10 * ppm)
    x0, x1 = max(0, cx-half), min(photo.shape[1], cx+half)
    y0, y1 = max(0, cy-half), min(photo.shape[0], cy+half)
    crops = []
    for panel, label in zip(panels, ("NORMALIZED PHOTO", "FROZEN DAMAGE MASK")):
        crop = cv2.resize(panel[y0:y1, x0:x1], (500, 500))
        tile = np.full((535, 500, 3), 255, np.uint8)
        tile[:500] = crop
        cv2.putText(tile, f'{entry["target_id"]}: {label}', (12, 524), cv2.FONT_HERSHEY_SIMPLEX, .5, (0, 0, 0), 1)
        crops.append(tile)
    if not cv2.imwrite(str(output), np.hstack(crops)):
        raise OSError(f"Не удалось сохранить {output}")


def write_report(summary: dict, output: Path) -> None:
    total = summary["total"]
    def number(value, digits=3):
        return '—' if value is None else f'{value:.{digits}f}'.replace('.', ',')
    def table(headers, rows):
        return '<div class="table"><table><thead><tr>' + ''.join(f'<th>{escape(str(cell))}</th>' for cell in headers) + '</tr></thead><tbody>' + ''.join('<tr>' + ''.join(f'<td>{escape(str(cell))}</td>' for cell in row) + '</tr>' for row in rows) + '</tbody></table></div>'
    explanation = (f'Проверено {total["targets"]} фотографий и {total["reference_centers"]} ручных центров. '
                   'Прогноз сохранён до полной ручной проверки и не пересчитывался. '
                   'Допуск совпадения — 1 мм; сопоставление один к одному. '
                   'Синие круги — ручная разметка; зелёные точки — центры отдельных компонентов, '
                   'оранжевые — кандидаты разделения; красный крест — пропуск. '
                   'Фиолетовый ромб — кандидат внутри неразрешённой области, он не входит в число найденных центров.')
    intro = f'<section class="intro"><p>{explanation}</p><div class="metrics">' + ''.join(f'<span class="metric">{label}: {value}</span>' for label, value in (
        ('Найдено', f'{total["true_positive"]}/{total["reference_centers"]}'), ('Лишних', total["false_positive"]),
        ('Precision', number(total['precision']*100, 1)+' %'), ('Recall', number(total['recall']*100, 1)+' %'),
        ('F1', number(total['f1']*100, 1)+' %'), ('Среднее расхождение', number(total['mean_error_mm'])+' мм'))) + '</div>'
    tentative = sum(row['tentative_predictions'] for row in summary['per_target'])
    intro += f'<p>В оценку входят кандидаты разделённых повреждений: {tentative}. Только центры без признака неопределённости: {summary["reliable_only"]["true_positive"]}/{total["reference_centers"]}, полнота {number(summary["reliable_only"]["recall"]*100, 1)} %. Все центры найдены на {summary["fully_matched_targets"]}/{total["targets"]} мишенях; без замечаний программа приняла {summary["auto_accepted_targets"]}/{total["targets"]}. Сбоев нормализации: {summary["normalization_failures"]}.</p>'
    intro += '<p><a href="../../docs/article_opencv.docx">Текст статьи DOCX</a> · <a href="article.html">Читать текст статьи</a> · <a href="report.md">Разбор ошибок</a> · <a href="statistics.json">Полная статистика JSON</a> · <a href="per_target.csv">По мишеням CSV</a> · <a href="evaluation/matches.csv">Ошибки центров CSV</a></p></section>'
    target_rows = []
    for row in summary['per_target']:
        target_rows.append([row['target_id'], row['reference_centers'], row['predicted_centers'], row['false_negative'],
                            number(row['center_separation_mm']), number(row['mean_error_mm']), row['status']])
    targets = '<section class="intro"><h2>По мишеням</h2>' + table(['Мишень', 'Разметка', 'Найдено', 'Пропуски', 'Между ручными центрами, мм', 'Среднее расхождение, мм', 'Статус программы'], target_rows) + '</section>'
    groups = '<section class="intro"><h2>Наблюдаемая закономерность</h2>' + table(['Группа', 'Мишеней', 'Совпадений', 'Пропусков', 'Recall'], [[row['group'], row['targets'], row['true_positive'], row['false_negative'], number(row['recall']*100, 1)+' %'] for row in summary['groups']])
    groups += f'<p>Порог подавления близких максимумов задан в исходной конфигурации: 0,65 диаметра пули = {number(summary["peak_separation_mm"])} мм. Это параметр алгоритма, не требование ISSF. Группы пересекаются; их строки нельзя суммировать.</p></section>'
    sensitivity = '<section class="intro"><details><summary>Зависимость результата от допуска сопоставления</summary>' + table(['Допуск, мм', 'TP', 'FP', 'FN', 'F1'], [[number(row['tolerance_mm'], 2), row['true_positive'], row['false_positive'], row['false_negative'], number(row['f1'])] for row in summary['sensitivity']]) + '<p>При строгом допуске несовпавшая пара даёт одновременно FP и FN. Это не обязательно новое ложное повреждение. Допуск 1 мм выбран до этого анализа.</p></details></section>'
    findings = []
    for row in summary['per_target']:
        if not row['false_negative']:
            continue
        diagnostics = [component for component in summary['components'] if component['target_id'] == row['target_id']]
        raw = sum(component['raw_maxima'] for component in diagnostics)
        kept = sum(component['retained_maxima'] for component in diagnostics)
        findings.append(f'{row["target_id"]}: между ручными центрами {number(row["center_separation_mm"])} мм; максимумов до подавления — {raw}, после — {kept}; в итоговом списке — {row["predicted_centers"]} из {row["reference_centers"]} центров.')
    diagnosis = '<section class="intro"><h2>Где возникают пропуски</h2><ul>' + ''.join(f'<li>{escape(line)}</li>' for line in findings) + '</ul><p>Подробный разбор механизма пропусков и влияния порога приведён в <a href="report.md">текстовом отчёте</a>. Числа максимумов и их координаты сохранены в <a href="components.csv">components.csv</a>.</p></section>'
    cards = []
    for row in summary['per_target']:
        target = row['target_id']
        cards.append(f'<article class="card"><details{" open" if row["false_negative"] else ""}><summary><strong>{target}</strong> · TP={row["true_positive"]}, FP={row["false_positive"]}, FN={row["false_negative"]}</summary><a href="{target}.png"><img src="{target}.png" alt="{target}: фото и зафиксированная маска с ручными центрами"></a></details></article>')
    limits = f'<section class="intro"><h2>Границы выводов</h2><p>Это пилот разработки. Ошибка центров измерена относительно ручной разметки в общей нормализованной системе координат и не определяет независимую физическую точность нормализации. Среднее и максимум рассчитаны по {total["true_positive"]} совпавшим парам; пропуски входят в Recall и F1. Нулевое число FP относится только к этой партии и допуску. Условия пилота и ограничения данных описаны в <a href="report.md">отчёте</a>.</p><p>Следующий эксперимент: сравнить способы разделения общей области; итоговую оценку проводить на новых мишенях и последовательностях отдельных выстрелов. Параметры детектора при текущем анализе не менялись.</p></section>'
    (output / 'index.html').write_text(html_page('OpenCV: анализ по разметке всех мишеней', intro + targets + groups + diagnosis + sensitivity + '<section class="intro"><h2>Фото и маски</h2><p>Слева — нормализованное фото, справа — сохранённая маска повреждения. Клик по изображению открывает его полностью.</p></section><div class="grid">' + ''.join(cards) + '</div>' + limits), encoding='utf-8')


def analyze(annotations: Path, run: Path, snapshot: Path, output: Path) -> dict:
    labels, _ = load_annotations(annotations)
    manifest_bytes = (run / "run.json").read_bytes()
    manifest = json.loads(manifest_bytes)
    frozen = json.loads(snapshot.read_text(encoding="utf-8"))
    digest = hashlib.sha256(manifest_bytes).hexdigest()
    if labels["comparison_run"]["manifest_sha256"] != digest or manifest != frozen["run"]:
        raise ValueError("Прогон отличается от зафиксированного перед ручной проверкой")
    records = {item["source"]: item for item in manifest["images"]}
    saved = {result["source"]: result for result in frozen["results"]}
    if len(labels["images"]) != len(records):
        raise ValueError("Для анализа всей партии нужна разметка всех изображений")
    cases = []
    for entry in labels["images"]:
        source = str((ROOT / entry["source_image"]).resolve())
        folder = run / records[source]["output_folder"]
        result = json.loads((folder / "result.json").read_text(encoding="utf-8"))
        if result != saved[source] or entry["prediction_snapshot"] != result["detection"]:
            raise ValueError(f'Изменился прогноз для {entry["target_id"]}')
        cases.append({"annotation": entry, "result": result, "detection": result["detection"], "folder": folder})
    output.mkdir(parents=True, exist_ok=True)
    evaluation = evaluate_run(annotations, run, output / "evaluation")
    config = manifest["detector_config"]
    separation = config["peak_separation_diameters"] * config["pellet_diameter_mm"]
    per_target, missed, components = [], [], []
    for case, metrics in zip(cases, evaluation["per_target"]):
        entry, detection = case["annotation"], case["detection"]
        truth = centers_mm(entry)
        distances = [float(np.linalg.norm(a-b)) for i, a in enumerate(truth) for b in truth[i+1:]]
        closest = min(distances) if distances else None
        case["separation_mm"] = closest
        per_target.append({**metrics, "center_separation_mm": closest,
                           "reliable_predictions": sum(not hit["uncertain"] for hit in detection["hits"]),
                           "tentative_predictions": sum(hit["uncertain"] for hit in detection["hits"]),
                           "unresolved_regions": len(detection["unresolved_regions"])})
        pairs = match_centers([[hit["x_mm"], hit["y_mm"]] for hit in detection["hits"]], truth, 1)
        matched = {index for _, index, _ in pairs}
        for index, hit in enumerate(entry["hits"]):
            if index not in matched:
                missed.append({"target_id": entry["target_id"], "hit_id": hit["id"],
                               "x_px": hit["x_px"], "y_px": hit["y_px"],
                               "x_mm": float(truth[index, 0]), "y_mm": float(truth[index, 1]),
                               "center_separation_mm": closest})
        mask = cv2.imread(str(case["folder"] / "damage_mask.png"), cv2.IMREAD_GRAYSCALE)
        components.extend(inspect_components(mask, entry["pixels_per_mm"], config, entry["target_id"]))
        comparison_image(case, output / f'{entry["target_id"]}.png')
    grouping = [
        ("Две раздельные области по маске", lambda c: len({hit["region_id"] for hit in c["detection"]["hits"]}) == 2),
        ("Два кандидата из общей области", lambda c: len(c["detection"]["hits"]) == 2 and all(hit["uncertain"] for hit in c["detection"]["hits"])),
        (f"Расстояние центров меньше {separation:.3f} мм".replace('.', ','), lambda c: c["separation_mm"] is not None and c["separation_mm"] < separation),
        (f"Расстояние центров от {separation:.3f} мм".replace('.', ','), lambda c: c["separation_mm"] is not None and c["separation_mm"] >= separation),
        ("Расстояние центров меньше диаметра пули", lambda c: c["separation_mm"] is not None and c["separation_mm"] < config["pellet_diameter_mm"]),
        ("Расстояние центров от диаметра пули", lambda c: c["separation_mm"] is not None and c["separation_mm"] >= config["pellet_diameter_mm"]),
    ]
    groups = [{"group": title, **score_cases([case for case in cases if predicate(case)], 1)} for title, predicate in grouping]
    sensitivity = [{"tolerance_mm": tolerance, **score_cases(cases, tolerance)} for tolerance in (.1, .25, .5, 1, 1.5, 2)]
    summary = {"dataset_role": "development_pilot_not_independent_test",
               "annotations_sha256": hashlib.sha256(annotations.read_bytes()).hexdigest(),
               "run_manifest_sha256": digest, "snapshot_sha256": hashlib.sha256(snapshot.read_bytes()).hexdigest(),
               "scope": "All reported hits, including split candidates; unresolved candidates excluded.",
               "total": score_cases(cases, 1), "reliable_only": score_cases(cases, 1, reliable_only=True),
               "fully_matched_targets": sum(row["false_positive"] == 0 and row["false_negative"] == 0 for row in per_target),
               "auto_accepted_targets": sum(case["result"]["status"] == "ok" for case in cases),
               "normalization_failures": evaluation["normalization_failures"], "peak_separation_mm": separation,
               "groups": groups, "sensitivity": sensitivity, "per_target": per_target,
               "components": components, "missed_hits": missed}
    (output / "statistics.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    shutil.copyfile(annotations, output / "annotations.reviewed.json")
    write_csv(output / "per_target.csv", per_target)
    write_csv(output / "groups.csv", groups)
    write_csv(output / "sensitivity.csv", sensitivity)
    write_csv(output / "missed_hits.csv", missed, ["target_id", "hit_id", "x_px", "y_px", "x_mm", "y_mm", "center_separation_mm"])
    csv_components = [{**row, "raw_peaks": json.dumps(row["raw_peaks"]), "retained_peaks": json.dumps(row["retained_peaks"])} for row in components]
    write_csv(output / "components.csv", csv_components)
    write_report(summary, output)
    return summary


def main() -> int:
    parser = argparse.ArgumentParser(description="Разобрать зафиксированные прогнозы по полной проверенной разметке")
    parser.add_argument("--annotations", type=Path, default=ROOT / "data/annotations/all_targets.reviewed.json")
    parser.add_argument("--run", type=Path, default=ROOT / "outputs/detection")
    parser.add_argument("--snapshot", type=Path, default=ROOT / "outputs/manual_review/predictions_snapshot.json")
    parser.add_argument("--output", type=Path, default=ROOT / "outputs/analysis")
    args = parser.parse_args()
    try:
        summary = analyze(args.annotations, args.run, args.snapshot, args.output)
    except (OSError, KeyError, ValueError) as error:
        parser.exit(1, f"Ошибка анализа: {error}\n")
    total = summary["total"]
    print(f'TP={total["true_positive"]}; FP={total["false_positive"]}; FN={total["false_negative"]}; F1={total["f1"]:.3f}')
    print(f'Статистика: {args.output / "statistics.json"}')
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
