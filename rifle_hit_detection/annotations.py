"""Render visually placed centers and a local review editor; no hit detection."""

from __future__ import annotations

import argparse
import base64
import csv
import hashlib
import json
import math
from pathlib import Path
import re

import cv2
import numpy as np

from .normalize import ROOT


def load_annotations(path: Path) -> tuple[dict, dict[str, np.ndarray]]:
    data = json.loads(path.read_text(encoding="utf-8"))
    if data.get("schema_version") != 1 or not data.get("images"):
        raise ValueError("Ожидается разметка schema_version=1 с непустым списком images")
    images, ids = {}, set()
    for entry in data["images"]:
        target = entry["target_id"]
        if not re.fullmatch(r"[A-Za-z0-9_-]+", target) or target in images:
            raise ValueError(f"Неверный или повторный target_id: {target}")
        source = (ROOT / entry["normalized_image"]).resolve()
        if not source.is_relative_to(ROOT):
            raise ValueError("Изображение должно находиться в папке проекта")
        digest = hashlib.sha256(source.read_bytes()).hexdigest()
        if digest != entry["normalized_image_sha256"]:
            raise ValueError(f"Нормализованное фото {target} изменилось: разметку нужно перепроверить")
        image = cv2.imread(str(source))
        if image is None or [image.shape[1], image.shape[0]] != entry["normalized_size_px"]:
            raise ValueError(f"Не удалось прочитать изображение правильного размера: {target}")
        ppm = float(entry["pixels_per_mm"])
        if not math.isfinite(ppm) or ppm <= 0:
            raise ValueError(f"Неверный масштаб: {target}")
        missing = entry.get("unlocalized_shots", 0)
        misses = entry.get("confirmed_misses", 0)
        if any(isinstance(value, bool) or not isinstance(value, int) or value < 0 for value in (missing, misses)):
            raise ValueError(f"Неверный учёт неопределённых выстрелов или промахов: {target}")
        expected = entry.get("expected_shot_count")
        if entry.get("review_status") == "user_reviewed" and expected is not None and len(entry["hits"]) + missing + misses != expected:
            raise ValueError(f"Для проверенной мишени {target} нужно учесть все выстрелы")
        tags = entry.get("tags", [])
        if not isinstance(entry.get("notes", ""), str) or not isinstance(tags, list) or not all(isinstance(tag, str) for tag in tags):
            raise ValueError(f"Некорректные заметки или признаки: {target}")
        for hit in entry["hits"]:
            x, y, diameter = float(hit["x_px"]), float(hit["y_px"]), float(hit["diameter_mm"])
            if not all(math.isfinite(value) for value in (x, y, diameter)):
                raise ValueError(f"Нечисловые координаты: {target}")
            if not (0 <= x < image.shape[1] and 0 <= y < image.shape[0] and 0 < diameter <= 50):
                raise ValueError(f"Точка вне изображения или неверный диаметр: {target}")
            if hit["id"] in ids:
                raise ValueError(f'Повторный идентификатор точки: {hit["id"]}')
            if not isinstance(hit.get("uncertain", False), bool):
                raise ValueError(f'Некорректная отметка приблизительного центра: {hit["id"]}')
            ids.add(hit["id"])
        images[target] = image
    return data, images


def draw_hits(image: np.ndarray, entry: dict) -> np.ndarray:
    annotated = image.copy()
    tint = image.copy()
    for hit in entry["hits"]:
        color = (0, 165, 255) if hit.get("uncertain", False) else (255, 165, 0)
        center = (round(hit["x_px"]), round(hit["y_px"]))
        radius = round(hit["diameter_mm"] * entry["pixels_per_mm"] / 2)
        cv2.circle(tint, center, radius, color, -1, cv2.LINE_AA)
    annotated = cv2.addWeighted(tint, .18, annotated, .82, 0)
    for index, hit in enumerate(entry["hits"], 1):
        color = (0, 165, 255) if hit.get("uncertain", False) else (255, 165, 0)
        center = (round(hit["x_px"]), round(hit["y_px"]))
        radius = round(hit["diameter_mm"] * entry["pixels_per_mm"] / 2)
        cv2.circle(annotated, center, radius, color, 2, cv2.LINE_AA)
        cv2.circle(annotated, center, 4, (255, 255, 255), -1, cv2.LINE_AA)
        cv2.circle(annotated, center, 2, (0, 0, 235), -1, cv2.LINE_AA)
        label = (center[0] + radius + 6, center[1] - 5)
        cv2.putText(annotated, str(index), label, cv2.FONT_HERSHEY_SIMPLEX, .65, (255, 255, 255), 4, cv2.LINE_AA)
        cv2.putText(annotated, str(index), label, cv2.FONT_HERSHEY_SIMPLEX, .65, color, 2, cv2.LINE_AA)
    return annotated


def crop_bounds(image: np.ndarray, entry: dict) -> tuple[int, int, int, int]:
    cx, cy = entry["target_center_px"]
    half = round(20 * entry["pixels_per_mm"])
    return max(0, round(cx) - half), max(0, round(cy) - half), min(image.shape[1], round(cx) + half), min(image.shape[0], round(cy) + half)


def save_image(path: Path, image: np.ndarray) -> None:
    if not cv2.imwrite(str(path), image):
        raise OSError(f"Не удалось сохранить {path}")


def render_annotations(source: Path, output: Path) -> dict:
    data, images = load_annotations(source)
    output.mkdir(parents=True, exist_ok=True)
    views, rows, tiles, target_rows = {}, [], [], []
    for entry in data["images"]:
        target = entry["target_id"]
        image = images[target]
        folder = output / target
        folder.mkdir(exist_ok=True)
        annotated = draw_hits(image, entry)
        save_image(folder / "annotated.png", annotated)
        x0, y0, x1, y1 = crop_bounds(image, entry)
        detail = annotated[y0:y1, x0:x1]
        save_image(folder / "detail.png", detail)
        success, png = cv2.imencode(".png", image[y0:y1, x0:x1])
        if not success:
            raise OSError(f"Не удалось подготовить изображение редактора: {target}")
        full_ok, full = cv2.imencode(".jpg", image, [cv2.IMWRITE_JPEG_QUALITY, 94])
        if not full_ok:
            raise OSError(f"Не удалось подготовить полный кадр: {target}")
        views[target] = {"origin_px": [x0, y0], "width": x1-x0, "height": y1-y0,
                         "url": "data:image/png;base64," + base64.b64encode(png).decode("ascii"),
                         "full_width": image.shape[1], "full_height": image.shape[0],
                         "full_url": "data:image/jpeg;base64," + base64.b64encode(full).decode("ascii")}
        tile = np.full((550, 500, 3), 255, np.uint8)
        tile[:500] = cv2.resize(detail, (500, 500), interpolation=cv2.INTER_AREA)
        cv2.putText(tile, f'{target} / {Path(entry["source_image"]).name}', (10, 521), cv2.FONT_HERSHEY_SIMPLEX, .5, (0, 0, 0), 1)
        label = "USER REVIEWED" if entry["review_status"] == "user_reviewed" else ("NO MANUAL POINTS" if not entry["hits"] else "PROVISIONAL")
        cv2.putText(tile, f'{label} / diameter 4.50 mm', (10, 543), cv2.FONT_HERSHEY_SIMPLEX, .5, (0, 0, 0), 1)
        tiles.append(tile)
        cx, cy = entry["target_center_px"]
        ppm = entry["pixels_per_mm"]
        target_rows.append({"target_id": target, "expected_shots": entry.get("expected_shot_count"),
                            "localized_centers": len(entry["hits"]), "unlocalized_shots": entry.get("unlocalized_shots", 0),
                            "confirmed_misses": entry.get("confirmed_misses", 0), "review_status": entry["review_status"],
                            "tags": ";".join(entry.get("tags", [])), "notes": entry.get("notes", "")})
        for hit in entry["hits"]:
            rows.append({
                "target_id": target, "hit_id": hit["id"], "normalized_image": entry["normalized_image"],
                "x_px": hit["x_px"], "y_px": hit["y_px"],
                "x_mm": round((hit["x_px"]-cx)/ppm, 4), "y_mm": round((cy-hit["y_px"])/ppm, 4),
                "diameter_mm": hit["diameter_mm"], "radius_px": hit["diameter_mm"]*ppm/2,
                "review_status": entry["review_status"],
                "uncertain": hit.get("uncertain", False),
            })
    columns = min(2, len(tiles))
    while len(tiles) % columns:
        tiles.append(np.full_like(tiles[0], 255))
    sheet = np.vstack([np.hstack(tiles[index:index+columns]) for index in range(0, len(tiles), columns)])
    save_image(output / "contact_sheet.png", sheet)
    with (output / "centers.csv").open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=["target_id", "hit_id", "normalized_image", "x_px", "y_px", "x_mm", "y_mm", "diameter_mm", "radius_px", "review_status", "uncertain"])
        writer.writeheader()
        writer.writerows(rows)
    with (output / "targets.csv").open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(target_rows[0])); writer.writeheader(); writer.writerows(target_rows)
    template = Path(__file__).with_name("annotation_review.html").read_text(encoding="utf-8")
    document = template.replace("__ANNOTATION_DATA__", json.dumps(data, ensure_ascii=False).replace("</", "<\\/"))
    document = document.replace("__ANNOTATION_VIEWS__", json.dumps(views))
    (output / "review.html").write_text(document, encoding="utf-8")
    (output / "annotations.json").write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return {"targets": len(data["images"]), "centers": len(rows), "review_status": data["review_status"]}


def main() -> int:
    reviewed = ROOT / "data/annotations/pilot_centers.reviewed.json"
    default_input = reviewed if reviewed.is_file() else ROOT / "data/annotations/pilot_centers.json"
    parser = argparse.ArgumentParser(description="Визуализация и проверка разметки центров")
    parser.add_argument("input", type=Path, nargs="?", default=default_input)
    parser.add_argument("--output", type=Path, default=ROOT / "outputs/annotations")
    args = parser.parse_args()
    try:
        result = render_annotations(args.input, args.output)
    except (OSError, ValueError, KeyError) as error:
        parser.exit(1, f"Ошибка разметки: {error}\n")
    print(f'Мишеней: {result["targets"]}; центров: {result["centers"]}; статус: {result["review_status"]}')
    print(f'Разметка: {args.input}')
    print(f'Редактор: {args.output / "review.html"}')
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
