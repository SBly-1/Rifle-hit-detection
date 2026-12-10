"""Raw photo -> automatic normalization -> OpenCV impact coordinates and reports."""

from __future__ import annotations

import argparse
import csv
import hashlib
from html import escape
import json
import math
from pathlib import Path
import time
from urllib.parse import quote

import cv2
import numpy as np

from .detect import detect_impacts, draw_detections
from .evaluate import evaluate_run, html_page
from .normalize import IMAGE_EXTENSIONS, PROFILE, ROOT, load_image, normalize_image


ISSUES = {"shot_count_mismatch": "Число найденных центров отличается от числа выстрелов",
          "split_centers_need_review": "Центры разделённого повреждения требуют проверки",
          "unresolved_damage": "Есть неразрешённые разрывы или перекрытия",
          "paper_orientation_uncertain": "Ориентация осей листа определена неуверенно"}


def read_metadata(path: Path | None) -> dict:
    if path is None or not path.is_file():
        return {}
    records = {}
    with path.open(encoding="utf-8", newline="") as stream:
        for row in csv.DictReader(stream):
            source = str((path.parent / row["image_path"]).resolve())
            if source in records:
                raise ValueError("Повторное изображение в таблице метаданных")
            count = int(row["shot_count"]) if row.get("shot_count", "").strip() else None
            if count is not None and count < 0:
                raise ValueError("Число выстрелов в метаданных должно быть неотрицательным")
            records[source] = {"target_id": row.get("target_id", ""), "shot_count": count}
    return records


def save_image(path: Path, image: np.ndarray) -> None:
    if not cv2.imwrite(str(path), image):
        raise OSError(f"Не удалось сохранить {path}")


def make_report(output: Path, manifest: dict, summary: list[dict]) -> None:
    columns = ["image", "target_id", "status", "expected_shots", "detected_centers", "reliable_centers", "unresolved_regions", "elapsed_seconds", "issues", "error"]
    with (output / "summary.csv").open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=columns); writer.writeheader(); writer.writerows(summary)
    coordinates = []
    for entry in manifest["images"]:
        result = json.loads((output / entry["output_folder"] / "result.json").read_text())
        for hit in result.get("detection", {}).get("hits", []):
            coordinates.append({"image": entry["image"], "target_id": entry["target_id"], "id": hit["id"],
                                "x_px": hit["x_px"], "y_px": hit["y_px"], "x_mm": hit["x_mm"], "y_mm": hit["y_mm"],
                                "diameter_mm": hit["diameter_mm"], "quality": hit["quality"], "uncertain": hit["uncertain"]})
    fields = ["image", "target_id", "id", "x_px", "y_px", "x_mm", "y_mm", "diameter_mm", "quality", "uncertain"]
    with (output / "coordinates.csv").open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=fields); writer.writeheader(); writer.writerows(coordinates)
    cards = []
    for row, entry in zip(summary, manifest["images"]):
        folder = quote(entry["output_folder"])
        status = "Обработано" if row["status"] == "ok" else ("Требует проверки" if row["status"] == "needs_review" else "Сбой обработки")
        css = "ok" if row["status"] == "ok" else ("review" if row["status"] == "needs_review" else "bad")
        image = f'<a href="{folder}/detected.png"><img src="{folder}/detail.png" alt="Найденные пробоины"></a>' if row["status"] in ("ok", "needs_review") else ''
        description = escape(row["issues"] or row["error"] or "Найдены раздельные пробоины")
        expected = row["expected_shots"] if row["expected_shots"] is not None else "не задано"
        cards.append(f'<article class="card"><h2>{escape(row["target_id"] or row["image"])}</h2><p><code>{escape(row["image"])}</code></p>{image}<p class="{css}"><strong>{status}</strong></p><p>Выстрелов: {expected}; центров: {row["detected_centers"]}; из них без признака неопределённости: {row["reliable_centers"]}.</p><p>{description}</p><p><a href="{folder}/result.json">Координаты и диагностика JSON</a>' + (f' · <a href="{folder}/source_detected.jpg">На исходном фото</a> · <a href="{folder}/damage_mask.png">Маска повреждений</a>' if image else '') + '</p></article>')
    complete = sum(row["status"] == "ok" for row in summary)
    review = sum(row["status"] == "needs_review" for row in summary)
    failed = len(summary) - complete - review
    evaluation = manifest.get("evaluation", {})
    evaluation_link = '<p><a href="evaluation/index.html">Сравнение с проверенной разметкой: метрики и картинки</a></p>' if evaluation.get("status") == "completed" else ''
    intro = f'<section class="intro"><p>Полный запуск: исходные фотографии → автоматическая нормализация → OpenCV → координаты в миллиметрах.</p><div class="metrics"><span class="metric">Фото: {len(summary)}</span><span class="metric">Без замечаний: {complete}</span><span class="metric">Требуют проверки: {review}</span><span class="metric">Сбои: {failed}</span></div><p>Зелёные круги — центры раздельных пробоин. Оранжевые — предположительно разделённые попадания; знак «?» — кандидат в неразрешённом повреждении. Диаметр кругов — номинальные 4,50 мм. Число выстрелов используется для диагностики несоответствий.</p><p>Текущая версия рассчитана на светлый лист с видимыми границами и стандартными кольцами. Пилот проверен на бежевой подложке и попаданиях в чёрную область; другие условия ещё требуют данных. Оси X вправо, Y вверх относительно нормализованного фото; поворот печатных цифр на 180° пока сохраняется.</p><p><a href="coordinates.csv">Координаты CSV</a> · <a href="summary.csv">Сводка CSV</a> · <a href="contact_sheet.png">Обзор всех фото</a> · <a href="run.json">Параметры прогона</a></p>{evaluation_link}</section>'
    if manifest.get("evaluation_error"):
        intro += f'<p class="bad">Оценка не выполнена: {escape(manifest["evaluation_error"])}</p>'
    (output / "index.html").write_text(html_page("Распознавание попаданий OpenCV", intro + '<div class="grid">' + ''.join(cards) + '</div>'), encoding="utf-8")
    report = ["# Первый полный прототип OpenCV", "", f"Фотографий: {len(summary)}; без замечаний: {complete}; требуют проверки: {review}; сбоев: {failed}.", "", "Запуск включает чтение исходного фото, автоматическую нормализацию и поиск повреждений. Параметры едины для всех файлов. Разметка используется только отдельным этапом оценки.", "", "| Фото | Статус | Выстрелов | Найдено центров | Надёжных по геометрии | Неразрешённых областей |", "| --- | --- | ---: | ---: | ---: | ---: |"]
    for row in summary:
        report.append(f'| {row["image"]} | {row["status"]} | {row["expected_shots"]} | {row["detected_centers"]} | {row["reliable_centers"]} | {row["unresolved_regions"]} |')
    report += ["", "Оранжевые центры и неразрешённые повреждения требуют проверки. Известное число выстрелов не создаёт отсутствующие центры. Набор из 10 мишеней является пилотом разработки; независимый тест ещё предстоит.", "", "Где смотреть: index.html, contact_sheet.png, coordinates.csv, summary.csv и подпапки по именам исходных файлов."]
    if evaluation.get("status") == "completed":
        report += ["", f'Оценка по {evaluation["target_count"]} размеченным мишеням: TP={evaluation["true_positive"]}, FP={evaluation["false_positive"]}, FN={evaluation["false_negative"]}; F1={evaluation["f1"]:.3f}. Подробности: evaluation/index.html и evaluation/metrics.json.']
    (output / "report.md").write_text('\n'.join(report) + '\n', encoding="utf-8")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Полный классический конвейер: фото -> нормализация -> попадания OpenCV")
    parser.add_argument("input", type=Path, help="Исходное фото или папка")
    parser.add_argument("--output", type=Path, default=ROOT / "outputs/detection")
    parser.add_argument("--target-config", type=Path, default=PROFILE)
    parser.add_argument("--detector-config", type=Path, default=ROOT / "config/opencv_detector.json")
    parser.add_argument("--metadata", type=Path, default=ROOT / "data/metadata.csv")
    parser.add_argument("--shot-count", type=int, help="Число выстрелов для всех входных фото; приоритет над метаданными")
    parser.add_argument("--max-side", type=int, default=3000)
    parser.add_argument("--pixels-per-mm", type=float, default=20)
    parser.add_argument("--evaluate", action="store_true", help="После сохранения прогнозов сравнить их с размеченным пилотом")
    parser.add_argument("--annotations", type=Path, default=ROOT / "data/annotations/pilot_centers.reviewed.json")
    args = parser.parse_args(argv)
    if args.shot_count is not None and args.shot_count < 0:
        parser.error("Число выстрелов должно быть неотрицательным")
    if not 800 <= args.max_side <= 6000 or not math.isfinite(args.pixels_per_mm) or not 2 <= args.pixels_per_mm <= 50:
        parser.error("--max-side: 800–6000; --pixels-per-mm: 2–50")
    try:
        target = json.loads(args.target_config.read_text(encoding="utf-8"))
        config = json.loads(args.detector_config.read_text(encoding="utf-8"))
        metadata = read_metadata(args.metadata)
    except (OSError, ValueError, KeyError) as error:
        parser.error(str(error))
    if args.input.is_file():
        paths = [args.input]
    elif args.input.is_dir():
        paths = sorted(path for path in args.input.iterdir() if path.is_file() and path.suffix.lower() in IMAGE_EXTENSIONS)
    else:
        parser.error("Входной файл или папка не существуют")
    if not paths:
        parser.error("Нет поддерживаемых фотографий")
    args.output.mkdir(parents=True, exist_ok=True)
    manifest = {"schema_version": 1, "target_profile": target, "detector_config": config,
                "normalization_parameters": {"max_side": args.max_side, "pixels_per_mm": args.pixels_per_mm}, "images": []}
    summary, tiles = [], []
    for path in paths:
        started = time.perf_counter()
        source = str(path.resolve())
        meta = metadata.get(source, {})
        target_id = meta.get("target_id", "")
        count = args.shot_count if args.shot_count is not None else meta.get("shot_count")
        folder = args.output / path.name
        folder.mkdir(exist_ok=True)
        result = {"source": source, "target_id": target_id, "expected_shots": count}
        stage = "normalization"
        try:
            working = load_image(path, args.max_side)
            normalized, _, _, geometry = normalize_image(working, target, args.pixels_per_mm)
            result["normalization"] = geometry
            save_image(folder / "normalized.png", normalized)
            result["normalized_image_sha256"] = hashlib.sha256((folder / "normalized.png").read_bytes()).hexdigest()
            stage = "detection"
            detection, mask = detect_impacts(normalized, geometry, target, config, count)
            result["detection"] = detection
            result["status"] = detection["status"]
            annotated = draw_detections(normalized, detection, geometry)
            original = draw_detections(working, detection, geometry, np.linalg.inv(np.array(geometry["homography_working_to_normalized"])))
            save_image(folder / "detected.png", annotated)
            save_image(folder / "source_detected.jpg", original)
            save_image(folder / "damage_mask.png", mask)
            cx, cy = np.rint(geometry["center_px"]).astype(int)
            half = round(27 * geometry["pixels_per_mm"])
            detail = annotated[cy-half:cy+half, cx-half:cx+half]
            save_image(folder / "detail.png", detail)
            tile = np.full((470, 400, 3), 255, np.uint8)
            tile[:400] = cv2.resize(detail, (400, 400), interpolation=cv2.INTER_AREA)
        except (ValueError, KeyError, cv2.error, OSError, np.linalg.LinAlgError) as error:
            result["status"] = f"{stage}_failed"
            result["error"] = str(error)
            for name in ("detected.png", "source_detected.jpg", "damage_mask.png", "detail.png"):
                (folder / name).unlink(missing_ok=True)
            if stage == "normalization":
                (folder / "normalized.png").unlink(missing_ok=True)
            tile = np.full((470, 400, 3), 255, np.uint8)
        result["elapsed_seconds"] = round(time.perf_counter() - started, 3)
        (folder / "result.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        detection = result.get("detection", {})
        row = {"image": path.name, "target_id": target_id, "status": result["status"], "expected_shots": count,
               "detected_centers": len(detection.get("hits", [])), "reliable_centers": detection.get("reliable_centers", 0),
               "unresolved_regions": len(detection.get("unresolved_regions", [])), "elapsed_seconds": result["elapsed_seconds"],
               "issues": "; ".join(ISSUES.get(issue, issue) for issue in detection.get("issues", [])), "error": result.get("error", "")}
        summary.append(row)
        manifest["images"].append({"source": source, "image": path.name, "target_id": target_id, "status": result["status"], "output_folder": path.name})
        cv2.putText(tile, path.name, (8, 420), cv2.FONT_HERSHEY_SIMPLEX, .5, (0, 0, 0), 1)
        color = (30, 140, 30) if row["status"] == "ok" else (0, 100, 220)
        cv2.putText(tile, f'{row["status"]}; centers={row["detected_centers"]}/{count if count is not None else "?"}', (8, 444), cv2.FONT_HERSHEY_SIMPLEX, .52, color, 1)
        tiles.append(tile)
        print(f'{path.name}: {row["status"]}; centers={row["detected_centers"]}; expected={count}', flush=True)
    columns = min(5, len(tiles))
    while len(tiles) % columns:
        tiles.append(np.full_like(tiles[0], 255))
    save_image(args.output / "contact_sheet.png", np.vstack([np.hstack(tiles[index:index+columns]) for index in range(0, len(tiles), columns)]))
    (args.output / "run.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    evaluation_failed = False
    if args.evaluate:
        try:
            evaluation = evaluate_run(args.annotations, args.output, args.output / "evaluation", config["evaluation_tolerance_mm"])
            manifest["evaluation"] = {"status": "completed", **{key: evaluation[key] for key in ("target_count", "true_positive", "false_positive", "false_negative", "f1", "mean_error_mm")}}
        except (OSError, ValueError, KeyError, cv2.error) as error:
            manifest["evaluation_error"] = str(error)
            evaluation_failed = True
        (args.output / "run.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    make_report(args.output, manifest, summary)
    print(f'Отчёт: {args.output / "index.html"}')
    print(f'Без замечаний: {sum(row["status"] == "ok" for row in summary)}/{len(paths)}; требуют проверки: {sum(row["status"] == "needs_review" for row in summary)}')
    return 1 if evaluation_failed or any(row["status"].endswith("_failed") for row in summary) else 0


if __name__ == "__main__":
    raise SystemExit(main())
