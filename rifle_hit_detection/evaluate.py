"""One-to-one evaluation of frozen predictions against reviewed development labels."""

from __future__ import annotations

import argparse
import csv
import hashlib
from html import escape
import json
import math
from pathlib import Path

import cv2
import numpy as np

from .detect import draw_detections
from .normalize import ROOT


def html_page(title: str, body: str) -> str:
    return f'''<!doctype html><html lang="ru"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>{escape(title)}</title><style>
*{{box-sizing:border-box}}body{{margin:0;background:#f2f5f8;color:#172534;font:16px/1.55 system-ui,sans-serif}}
main{{max-width:1400px;margin:auto;padding:28px}}h1{{font-size:28px;margin:0 0 12px}}h2{{font-size:20px}}
a{{color:#0768ae}}.intro,.card{{background:white;border:1px solid #dce3ea;border-radius:10px;padding:18px;margin:14px 0}}
.grid{{display:grid;grid-template-columns:repeat(auto-fit,minmax(330px,1fr));gap:18px}}.card{{margin:0}}
img{{width:100%;height:auto;display:block;border-radius:5px}}.ok{{color:#227535}}.review{{color:#975900}}
.bad{{color:#b02222}}.muted{{color:#566675}}table{{border-collapse:collapse;width:100%;background:white}}
th,td{{border-bottom:1px solid #e0e6eb;padding:10px;text-align:left}}code{{font-size:14px;overflow-wrap:anywhere}}
.table{{overflow-x:auto}}.metrics{{display:flex;flex-wrap:wrap;gap:12px}}.metric{{padding:12px 20px;border-radius:7px;background:#edf5ff}}
</style><main><h1>{escape(title)}</h1>{body}</main></html>'''


def match_centers(predicted: np.ndarray, reference: np.ndarray, tolerance_mm: float) -> list[tuple[int, int, float]]:
    """Maximum-cardinality, minimum-distance matching through unit-capacity flow."""
    predicted = np.asarray(predicted, np.float64).reshape(-1, 2)
    reference = np.asarray(reference, np.float64).reshape(-1, 2)
    if not math.isfinite(tolerance_mm) or tolerance_mm <= 0:
        raise ValueError("Допуск сопоставления должен быть положительным")
    if not np.isfinite(predicted).all() or not np.isfinite(reference).all():
        raise ValueError("Координаты должны быть конечными числами")
    npred, nref = len(predicted), len(reference)
    source, sink = npred + nref, npred + nref + 1
    graph = [[] for _ in range(sink + 1)]

    def add_edge(start: int, end: int, cost: float) -> int:
        index = len(graph[start])
        graph[start].append([end, len(graph[end]), 1, cost])
        graph[end].append([start, index, 0, -cost])
        return index

    for i in range(npred):
        add_edge(source, i, 0)
    for j in range(nref):
        add_edge(npred + j, sink, 0)
    candidates = []
    for i, point in enumerate(predicted):
        for j, truth in enumerate(reference):
            distance = float(np.linalg.norm(point - truth))
            if distance <= tolerance_mm:
                index = add_edge(i, npred + j, distance)
                candidates.append((i, j, distance, index))
    while True:
        distance = [math.inf] * len(graph)
        previous = [None] * len(graph)
        distance[source] = 0
        for _ in range(len(graph) - 1):
            changed = False
            for start, edges in enumerate(graph):
                if not math.isfinite(distance[start]):
                    continue
                for index, (end, _, capacity, cost) in enumerate(edges):
                    if capacity and distance[start] + cost < distance[end] - 1e-12:
                        distance[end] = distance[start] + cost
                        previous[end] = (start, index)
                        changed = True
            if not changed:
                break
        if previous[sink] is None:
            break
        node = sink
        while node != source:
            start, index = previous[node]
            edge = graph[start][index]
            edge[2] -= 1
            graph[node][edge[1]][2] += 1
            node = start
    return [(i, j, distance) for i, j, distance, index in candidates if graph[i][index][2] == 0]


def metric_summary(tp: int, fp: int, fn: int, errors: list[float]) -> dict:
    precision = tp / (tp + fp) if tp + fp else 0.0
    recall = tp / (tp + fn) if tp + fn else 0.0
    return {"true_positive": tp, "false_positive": fp, "false_negative": fn,
            "precision": precision, "recall": recall,
            "f1": 2 * precision * recall / (precision + recall) if precision + recall else 0.0,
            "mean_error_mm": float(np.mean(errors)) if errors else None,
            "median_error_mm": float(np.median(errors)) if errors else None,
            "p95_error_mm": float(np.quantile(errors, .95)) if errors else None,
            "max_error_mm": max(errors) if errors else None}


def evaluate_run(annotations: Path, run: Path, output: Path, tolerance_mm: float = 1.0) -> dict:
    labels = json.loads(annotations.read_text(encoding="utf-8"))
    if labels.get("schema_version") != 1 or labels.get("review_status") != "user_reviewed" or not labels.get("images"):
        raise ValueError("Для оценки нужна подтверждённая пользователем разметка")
    if any(entry.get("unlocalized_shots", 0) or any(hit.get("uncertain", False) for hit in entry["hits"]) for entry in labels["images"]):
        raise ValueError("Разметка содержит неопределённые центры. Их нужно разобрать отдельно; обычная оценка требует точных эталонных координат")
    manifest = json.loads((run / "run.json").read_text(encoding="utf-8"))
    predictions = {item["source"]: item for item in manifest["images"]}
    output.mkdir(parents=True, exist_ok=True)
    cases, matches_rows, tiles, cards = [], [], [], []
    all_errors = []
    totals = [0, 0, 0]
    seen = set()
    for entry in labels["images"]:
        target = entry["target_id"]
        if entry.get("review_status") != "user_reviewed" or target in seen or not target.replace("_", "").replace("-", "").isalnum():
            raise ValueError("Повторная или непроверенная мишень в разметке")
        seen.add(target)
        source = str((ROOT / entry["source_image"]).resolve())
        if source not in predictions:
            raise ValueError(f"Для {target} нет результата в указанном прогоне")
        record = predictions[source]
        result_folder = run / record["output_folder"]
        result = json.loads((result_folder / "result.json").read_text(encoding="utf-8"))
        truth = np.array([[(hit["x_px"] - entry["target_center_px"][0]) / entry["pixels_per_mm"],
                           (entry["target_center_px"][1] - hit["y_px"]) / entry["pixels_per_mm"]] for hit in entry["hits"]])
        detected = result.get("detection", {}).get("hits", [])
        predicted = np.array([[hit["x_mm"], hit["y_mm"]] for hit in detected]).reshape(-1, 2)
        if result["status"] in ("ok", "needs_review"):
            normalized_path = result_folder / "normalized.png"
            digest = hashlib.sha256(normalized_path.read_bytes()).hexdigest()
            if digest != entry["normalized_image_sha256"]:
                raise ValueError(f"Геометрия {target} изменилась: координаты разметки требуют переноса")
        matches = match_centers(predicted, truth, tolerance_mm)
        errors = [distance for _, _, distance in matches]
        tp, fp, fn = len(matches), len(predicted) - len(matches), len(truth) - len(matches)
        totals = [a + b for a, b in zip(totals, (tp, fp, fn))]
        all_errors.extend(errors)
        case = {"target_id": target, "image": Path(source).name, "status": result["status"],
                "reference_centers": len(truth), "predicted_centers": len(predicted),
                **metric_summary(tp, fp, fn, errors)}
        cases.append(case)
        for pred_index, ref_index, distance in matches:
            matches_rows.append({"target_id": target, "predicted_id": detected[pred_index]["id"],
                                 "reference_id": entry["hits"][ref_index]["id"], "error_mm": distance,
                                 "predicted_x_mm": float(predicted[pred_index, 0]), "predicted_y_mm": float(predicted[pred_index, 1]),
                                 "reference_x_mm": float(truth[ref_index, 0]), "reference_y_mm": float(truth[ref_index, 1])})
        if result["status"] in ("ok", "needs_review"):
            image = cv2.imread(str(result_folder / "normalized.png"))
            geometry = result["normalization"]
            image = draw_detections(image, result["detection"], geometry)
            for index, hit in enumerate(entry["hits"]):
                center = (round(hit["x_px"]), round(hit["y_px"]))
                radius = round(hit["diameter_mm"] * entry["pixels_per_mm"] / 2)
                cv2.circle(image, center, radius, (255, 160, 0), 2, cv2.LINE_AA)
                cv2.circle(image, center, 3, (255, 160, 0), -1, cv2.LINE_AA)
                matched = next(((p, error) for p, r, error in matches if r == index), None)
                text = f'R{index+1}: {matched[1]:.2f} mm' if matched else f'R{index+1}: missed'
                if matched:
                    point = detected[matched[0]]
                    cv2.line(image, center, (round(point["x_px"]), round(point["y_px"])), (0, 0, 220), 1)
                cv2.putText(image, text, (center[0] + radius + 8, center[1] - 15), cv2.FONT_HERSHEY_SIMPLEX, .55, (255, 255, 255), 3, cv2.LINE_AA)
                cv2.putText(image, text, (center[0] + radius + 8, center[1] - 15), cv2.FONT_HERSHEY_SIMPLEX, .55, (160, 60, 0), 1, cv2.LINE_AA)
            folder = output / target
            folder.mkdir(exist_ok=True)
            cv2.imwrite(str(folder / "comparison.png"), image)
            cx, cy = np.rint(geometry["center_px"]).astype(int)
            half = round(20 * geometry["pixels_per_mm"])
            detail = image[cy-half:cy+half, cx-half:cx+half]
            cv2.imwrite(str(folder / "detail.png"), detail)
            tile = np.full((540, 500, 3), 255, np.uint8)
            tile[:500] = cv2.resize(detail, (500, 500), interpolation=cv2.INTER_AREA)
            cv2.putText(tile, f'{target}: TP={tp}, FP={fp}, FN={fn}', (10, 525), cv2.FONT_HERSHEY_SIMPLEX, .55, (0, 0, 0), 1)
            tiles.append(tile)
            cards.append(f'<article class="card"><h2>{escape(target)} · {escape(Path(source).name)}</h2><a href="{escape(target)}/comparison.png"><img src="{escape(target)}/detail.png" alt="Сравнение центров"></a><p>TP={tp}, FP={fp}, FN={fn}. Ошибка центра, средняя: {case["mean_error_mm"]:.3f} мм.</p></article>' if errors else f'<article class="card">{escape(target)}: сопоставленных центров нет.</article>')
    summary = {"dataset_role": "development_pilot_not_independent_test", "target_count": len(cases),
               "reference_center_count": sum(case["reference_centers"] for case in cases),
               "matching_tolerance_mm": tolerance_mm, **metric_summary(*totals, all_errors),
               "normalization_failures": sum(case["status"] == "normalization_failed" for case in cases),
               "needs_review_targets": sum(case["status"] == "needs_review" for case in cases),
               "annotations": str(annotations.resolve()), "per_target": cases}
    (output / "metrics.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    with (output / "per_target.csv").open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(cases[0])); writer.writeheader(); writer.writerows(cases)
    fields = ["target_id", "predicted_id", "reference_id", "error_mm", "predicted_x_mm", "predicted_y_mm", "reference_x_mm", "reference_y_mm"]
    with (output / "matches.csv").open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=fields); writer.writeheader(); writer.writerows(matches_rows)
    if tiles:
        if len(tiles) % 2: tiles.append(np.full_like(tiles[0], 255))
        cv2.imwrite(str(output / "contact_sheet.png"), np.vstack([np.hstack(tiles[index:index+2]) for index in range(0, len(tiles), 2)]))
    error_text = f'{summary["mean_error_mm"]:.3f} мм' if all_errors else 'нет сопоставленных точек'
    intro = f'<section class="intro"><p>Проверка по подтверждённой разметке: {len(cases)} мишени, {summary["reference_center_count"]} центров. Допуск — {tolerance_mm:g} мм; сопоставление один к одному с максимальным числом пар и минимальной суммарной ошибкой.</p><div class="metrics"><span class="metric">Precision: {summary["precision"]:.3f}</span><span class="metric">Recall: {summary["recall"]:.3f}</span><span class="metric">F1: {summary["f1"]:.3f}</span><span class="metric">Средняя ошибка: {error_text}</span></div><p>Зелёные круги — детектор; голубые — проверенная разметка. Это пилот разработки: изображения использовались при создании метода. Результат не является независимой оценкой качества на новых данных. Ошибка измерена в общей нормализованной системе; точность геометрии отдельно по этим меткам не оценивается.</p><p><a href="metrics.json">Метрики JSON</a> · <a href="matches.csv">Все сопоставленные точки CSV</a> · <a href="per_target.csv">По мишеням CSV</a></p></section>'
    (output / "index.html").write_text(html_page("Сравнение OpenCV с проверенной разметкой", intro + '<div class="grid">' + ''.join(cards) + '</div>'), encoding="utf-8")
    markdown = ["# Оценка первого метода OpenCV", "", f"Пилот разработки: {len(cases)} мишени; {summary['reference_center_count']} центров; допуск {tolerance_mm:g} мм.", "", f"TP={totals[0]}, FP={totals[1]}, FN={totals[2]}; Precision={summary['precision']:.3f}, Recall={summary['recall']:.3f}, F1={summary['f1']:.3f}.", f"Средняя ошибка сопоставленных центров: {error_text}.", "", "Эти изображения использовались при разработке. Для независимого теста нужны новые мишени. Ошибки вычислены в нормализованной системе координат; отдельная ошибка нормализации не измерена.", "", "Подробности: index.html, metrics.json, matches.csv, per_target.csv."]
    (output / "report.md").write_text('\n'.join(markdown) + '\n', encoding="utf-8")
    return summary


def main() -> int:
    parser = argparse.ArgumentParser(description="Оценить готовые результаты OpenCV по проверенной разметке")
    parser.add_argument("--run", type=Path, default=ROOT / "outputs/detection")
    parser.add_argument("--annotations", type=Path, default=ROOT / "data/annotations/pilot_centers.reviewed.json")
    parser.add_argument("--output", type=Path)
    parser.add_argument("--tolerance-mm", type=float, default=1.0)
    args = parser.parse_args()
    try:
        result = evaluate_run(args.annotations, args.run, args.output or args.run / "evaluation", args.tolerance_mm)
    except (OSError, ValueError, KeyError) as error:
        parser.exit(1, f"Ошибка оценки: {error}\n")
    print(f'Центров: {result["reference_center_count"]}; TP={result["true_positive"]}, FP={result["false_positive"]}, FN={result["false_negative"]}; F1={result["f1"]:.3f}')
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
