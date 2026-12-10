"""Автоматическая нормализация мишени по прямоугольному листу и кольцам.

Запуск: python -m rifle_hit_detection.normalize data/raw
"""

from __future__ import annotations

import argparse
import csv
import json
import math
from pathlib import Path
import time

import cv2
import numpy as np


ROOT = Path(__file__).resolve().parents[1]
PROFILE = ROOT / "config/target_10m_air_rifle.json"
PAPER_SIDE = 1200
IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".bmp", ".webp", ".tif", ".tiff"}


class NormalizationError(ValueError):
    """На снимке не удалось надёжно восстановить геометрию мишени."""


def load_image(path: Path, max_side: int) -> np.ndarray:
    # Reduced JPEG decoding keeps 200 MP originals out of the working arrays.
    for flag in (
        cv2.IMREAD_REDUCED_COLOR_8,
        cv2.IMREAD_REDUCED_COLOR_4,
        cv2.IMREAD_REDUCED_COLOR_2,
        cv2.IMREAD_COLOR,
    ):
        image = cv2.imread(str(path), flag)
        if image is None:
            raise NormalizationError("Не удалось прочитать изображение")
        if max(image.shape[:2]) >= max_side or flag == cv2.IMREAD_COLOR:
            break
    scale = min(1.0, max_side / max(image.shape[:2]))
    if scale < 1:
        image = cv2.resize(image, None, fx=scale, fy=scale, interpolation=cv2.INTER_AREA)
    return image


def transform_points(points: np.ndarray, matrix: np.ndarray) -> np.ndarray:
    points = np.asarray(points, dtype=np.float64).reshape(-1, 1, 2)
    return cv2.perspectiveTransform(points, matrix).reshape(-1, 2)


def find_paper(image: np.ndarray) -> np.ndarray:
    hsv = cv2.cvtColor(image, cv2.COLOR_BGR2HSV)
    blue = image[:, :, 0].astype(np.int16)
    red = image[:, :, 2].astype(np.int16)
    mask = np.uint8((hsv[:, :, 1] < 80) & (hsv[:, :, 2] > 120) & (blue > red - 8)) * 255
    kernel_size = max(3, round(min(image.shape[:2]) / 220) | 1)
    mask = cv2.morphologyEx(mask, cv2.MORPH_CLOSE, np.ones((kernel_size, kernel_size), np.uint8))
    contours, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    candidates = []
    for contour in contours:
        if cv2.contourArea(contour) < image.shape[0] * image.shape[1] * 0.02:
            continue
        perimeter = cv2.arcLength(contour, True)
        for fraction in (0.01, 0.02, 0.03, 0.04):
            polygon = cv2.approxPolyDP(contour, fraction * perimeter, True)
            if len(polygon) == 4 and cv2.isContourConvex(polygon):
                candidates.append(polygon.reshape(4, 2))
                break
    if not candidates:
        raise NormalizationError("Не найден светлый лист с четырьмя видимыми углами")
    corners = max(candidates, key=cv2.contourArea).astype(np.float32)
    center = corners.mean(axis=0)
    corners = corners[np.argsort(np.arctan2(corners[:, 1] - center[1], corners[:, 0] - center[0]))]
    return np.roll(corners, -np.argmin(corners.sum(axis=1)), axis=0)


def ellipse_coordinates(ellipse: tuple, points: np.ndarray) -> np.ndarray:
    center, axes, angle = ellipse
    theta = np.deg2rad(angle)
    rotation = np.array([[np.cos(theta), -np.sin(theta)], [np.sin(theta), np.cos(theta)]])
    return (points - center) @ rotation / (np.asarray(axes) / 2)


def ellipse_to_unit_circle(ellipse: tuple) -> np.ndarray:
    center, axes, angle = ellipse
    theta = np.deg2rad(angle)
    rotation = np.array([[np.cos(theta), -np.sin(theta)], [np.sin(theta), np.cos(theta)]])
    linear = rotation @ np.diag(2 / np.asarray(axes)) @ rotation.T
    matrix = np.eye(3)
    matrix[:2, :2] = linear
    matrix[:2, 2] = -linear @ center
    return matrix


def find_ring_contours(square: np.ndarray) -> list[dict]:
    gray = cv2.cvtColor(square, cv2.COLOR_BGR2GRAY)
    contours = []
    # Fine edges retain thin rings; smoothing reconnects the grainy black boundary.
    for filtered in (gray, cv2.GaussianBlur(gray, (5, 5), 0)):
        edges = cv2.Canny(filtered, 40, 100)
        detected, _ = cv2.findContours(edges, cv2.RETR_LIST, cv2.CHAIN_APPROX_NONE)
        contours.extend(detected)
    rings = []
    for contour in contours:
        if len(contour) < 80:
            continue
        _, _, width, height = cv2.boundingRect(contour)
        if min(width, height) < PAPER_SIDE * 0.12 or max(width, height) > PAPER_SIDE * 0.88:
            continue
        ellipse = cv2.fitEllipse(contour)
        center, axes, _ = ellipse
        if min(axes) <= 0 or max(axes) / min(axes) > 1.8:
            continue
        if not all(PAPER_SIDE * 0.12 < coordinate < PAPER_SIDE * 0.88 for coordinate in center):
            continue
        points = contour[:, 0, :].astype(np.float64)
        local = ellipse_coordinates(ellipse, points)
        residual = np.abs(np.linalg.norm(local, axis=1) - 1)
        angles = np.arctan2(local[:, 1], local[:, 0])
        coverage = len(np.unique(((angles + np.pi) * 72 / (2 * np.pi)).astype(int))) / 72
        if np.median(residual) > 0.012 or np.quantile(residual, 0.9) > 0.04 or coverage < 0.86:
            continue
        rings.append({"ellipse": ellipse, "points": points, "diameter": math.sqrt(axes[0] * axes[1])})
    # Canny can see both edges of the same printed line. Keep its outer edge.
    groups: list[dict] = []
    for ring in sorted(rings, key=lambda item: item["diameter"], reverse=True):
        if any(
            abs(ring["diameter"] - other["diameter"]) < PAPER_SIDE * 0.008
            and np.linalg.norm(np.array(ring["ellipse"][0]) - other["ellipse"][0]) < PAPER_SIDE * 0.012
            for other in groups
        ):
            continue
        groups.append(ring)
    return groups


def match_rings(rings: list[dict], diameters: dict[str, float]) -> tuple[dict, list[tuple[str, dict]]]:
    outer_diameter = diameters["1"]
    choices = []
    for outer in rings:
        matched = [("1", outer)]
        cost = 0.0
        for number, diameter in diameters.items():
            if number == "1":
                continue
            expected_ratio = diameter / outer_diameter
            candidates = []
            for ring in rings:
                center_error = np.linalg.norm(np.array(ring["ellipse"][0]) - outer["ellipse"][0])
                ratio_error = abs(ring["diameter"] / outer["diameter"] - expected_ratio)
                if ratio_error < 0.025 and center_error < outer["diameter"] * 0.04:
                    candidates.append((ratio_error + center_error / outer["diameter"], ring))
            if candidates:
                error, ring = min(candidates, key=lambda item: item[0])
                matched.append((number, ring))
                cost += error
        choices.append((len(matched), -cost, outer, matched))
    if not choices:
        raise NormalizationError("Не найдены замкнутые кольца мишени")
    _, _, outer, matched = max(choices, key=lambda item: (item[0], item[1]))
    if len(matched) < 4:
        raise NormalizationError("Для проверки геометрии нужно различить минимум четыре кольца")
    return outer, matched


def refine_geometry(points: np.ndarray, radii: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """Fit a metric homography to concentric circles; rotation is a free gauge.

    Symmetric 2x2 numerator fixes that gauge. Huber weights limit the influence
    of printed numbers, fibers, and interrupted contour segments.
    """
    x, y = points.T
    parameters = np.array([1.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0])

    def evaluate(p: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
        a, b, d, tx, ty, g, h = p
        denominator = g * x + h * y + 1
        if np.min(denominator) < 0.3:
            raise NormalizationError("Нестабильное перспективное преобразование")
        u = (a * x + b * y + tx) / denominator
        v = (b * x + d * y + ty) / denominator
        radius = np.maximum(np.hypot(u, v), 1e-9)
        jacobian = np.column_stack((
            u * x / radius, (u * y + v * x) / radius, v * y / radius,
            u / radius, v / radius, -radius * x, -radius * y,
        )) / denominator[:, None]
        return radius - radii, jacobian

    def cost(residual: np.ndarray) -> float:
        absolute = np.abs(residual)
        return float(np.mean(np.where(absolute <= 0.006, residual**2 / 2, 0.006 * (absolute - 0.003))))

    for _ in range(30):
        residual, jacobian = evaluate(parameters)
        weights = np.sqrt(np.minimum(1.0, 0.006 / np.maximum(np.abs(residual), 1e-12)))
        step, _, rank, _ = np.linalg.lstsq(jacobian * weights[:, None], -residual * weights, rcond=None)
        if rank < 7:
            raise NormalizationError("Недостаточно геометрических данных для нормализации")
        previous_cost = cost(residual)
        for fraction in (1.0, 0.5, 0.25, 0.125, 0.0625):
            proposed = parameters + fraction * step
            try:
                new_residual, _ = evaluate(proposed)
            except NormalizationError:
                continue
            if cost(new_residual) <= previous_cost:
                parameters = proposed
                break
        else:
            break
        if np.linalg.norm(fraction * step) < 1e-7:
            break
    a, b, d, tx, ty, g, h = parameters
    matrix = np.array([[a, b, tx], [b, d, ty], [g, h, 1.0]])
    residual, _ = evaluate(parameters)
    if np.linalg.det(matrix) <= 0 or np.quantile(np.abs(residual), 0.95) > 0.03:
        raise NormalizationError("Найденная геометрия не согласуется со стандартными кольцами")
    return matrix, residual


def align_paper_axes(metric: np.ndarray, corners: np.ndarray) -> tuple[np.ndarray, dict]:
    """Resolve residual roll using the most orthogonal pair of paper edges.

    A glare can displace one coarse corner. The two edges at the opposite
    corner still provide an orientation reference after metric rectification.
    Concentric circles themselves leave this rotation unconstrained.
    """
    corrected = transform_points(corners, metric)
    edges = np.roll(corrected, -1, axis=0) - corrected
    lengths = np.linalg.norm(edges, axis=1)
    if np.min(lengths) < 1e-8:
        raise NormalizationError("Вырожденные стороны листа при определении поворота")
    unit = edges / lengths[:, None]
    cosines = np.sum(-np.roll(unit, 1, axis=0) * unit, axis=1)
    corner_errors = np.abs(np.degrees(np.arccos(np.clip(cosines, -1, 1))) - 90)
    best = int(np.argmin(corner_errors))
    adjacent = np.array([(best - 1) % 4, best])
    angles = np.arctan2(edges[adjacent, 1], edges[adjacent, 0])
    # Fourfold circular mean treats horizontal and vertical edges identically.
    weights = lengths[adjacent]
    tilt = math.degrees(math.atan2(
        float(np.sum(weights * np.sin(4 * angles))),
        float(np.sum(weights * np.cos(4 * angles))),
    ) / 4)
    reliable = float(corner_errors[best]) <= 2.0
    applied = reliable and abs(tilt) >= 0.5
    rotation_deg = -tilt if applied else 0.0
    theta = math.radians(rotation_deg)
    rotation = np.array([
        [math.cos(theta), -math.sin(theta), 0],
        [math.sin(theta), math.cos(theta), 0],
        [0, 0, 1],
    ])
    report = {
        "status": "applied" if applied else ("already_aligned" if reliable else "uncertain"),
        "estimated_tilt_deg": tilt,
        "applied_rotation_deg": rotation_deg,
        "reference_corner_angle_error_deg": float(corner_errors[best]),
        "positive_rotation": "clockwise_in_image",
    }
    return rotation @ metric, report


def normalize_image(image: np.ndarray, profile: dict, pixels_per_mm: float = 20.0) -> tuple[np.ndarray, np.ndarray, np.ndarray, dict]:
    if not math.isfinite(pixels_per_mm) or not 2 <= pixels_per_mm <= 50:
        raise ValueError("Масштаб должен быть от 2 до 50 пикселей на мм")
    diameters = {str(key): float(value) for key, value in profile["ring_diameters_mm"].items()}
    if len(diameters) < 4 or "1" not in diameters or not all(math.isfinite(d) and d > 0 for d in diameters.values()):
        raise ValueError("В конфигурации нужны положительные диаметры минимум четырёх колец")
    corners = find_paper(image)
    destination = np.float32([[0, 0], [PAPER_SIDE - 1, 0], [PAPER_SIDE - 1, PAPER_SIDE - 1], [0, PAPER_SIDE - 1]])
    paper_matrix = cv2.getPerspectiveTransform(corners, destination)
    square = cv2.warpPerspective(image, paper_matrix, (PAPER_SIDE, PAPER_SIDE))
    outer, matched = match_rings(find_ring_contours(square), diameters)
    initial_metric = ellipse_to_unit_circle(outer["ellipse"])
    point_sets, radii = [], []
    for number, ring in matched:
        # Equal sample counts prevent longer Canny paths from overweighting a ring.
        points = ring["points"]
        points = points[np.linspace(0, len(points) - 1, min(200, len(points)), dtype=int)]
        point_sets.append(transform_points(points, initial_metric))
        radii.extend([diameters[number] / diameters["1"]] * len(points))
    correction, residual = refine_geometry(np.concatenate(point_sets), np.array(radii))
    metric = correction @ initial_metric @ paper_matrix
    metric, deskew = align_paper_axes(metric, corners)
    radius_mm = diameters["1"] / 2
    corrected_corners = transform_points(corners, metric) * radius_mm
    half_extent_mm = max(50.0, float(np.max(np.abs(corrected_corners))) + 3.0)
    side = math.ceil(2 * half_extent_mm * pixels_per_mm)
    if side > 8000:
        raise NormalizationError("Нестабильный размер нормализованного изображения")
    center = (side - 1) / 2
    canvas = np.array([[pixels_per_mm * radius_mm, 0, center], [0, pixels_per_mm * radius_mm, center], [0, 0, 1]])
    homography = canvas @ metric
    normalized = cv2.warpPerspective(image, homography, (side, side), flags=cv2.INTER_CUBIC, borderValue=(220, 220, 220))
    overlay = normalized.copy()
    center_point = (round(center), round(center))
    for diameter in diameters.values():
        cv2.circle(overlay, center_point, round(diameter / 2 * pixels_per_mm), (30, 210, 30), 1, cv2.LINE_AA)
    cv2.drawMarker(overlay, center_point, (0, 0, 255), cv2.MARKER_CROSS, 24, 2)
    axis_length = round(10 * pixels_per_mm)
    cv2.arrowedLine(overlay, center_point, (round(center) + axis_length, round(center)), (0, 0, 255), 2)
    cv2.arrowedLine(overlay, center_point, (round(center), round(center) - axis_length), (0, 0, 255), 2)
    cv2.putText(overlay, f'{pixels_per_mm:g} px/mm; +X right, +Y up', (20, 35), cv2.FONT_HERSHEY_SIMPLEX, .8, (0, 0, 255), 2)
    diagnostic = image.copy()
    theta = np.linspace(0, 2 * np.pi, 180)
    inverse = np.linalg.inv(metric)
    for number in ("1", "4"):
        if number not in diameters:
            continue
        ratio = diameters[number] / diameters["1"]
        circle = np.column_stack((np.cos(theta), np.sin(theta))) * ratio
        curve = transform_points(circle, inverse)
        cv2.polylines(diagnostic, [np.rint(curve).astype(np.int32)], True, (0, 255, 0), 2)
    source_center = transform_points([[0, 0]], inverse)[0]
    cv2.drawMarker(diagnostic, tuple(np.rint(source_center).astype(int)), (0, 0, 255), cv2.MARKER_CROSS, 24, 2)
    errors_mm = np.abs(residual) * radius_mm
    report = {
        "status": "normalized",
        "target": profile["name"],
        "working_image_size_px": [image.shape[1], image.shape[0]],
        "normalized_image_size_px": [side, side],
        "center_px": [center, center],
        "pixels_per_mm": pixels_per_mm,
        "coordinate_frame": {"origin": "target_center", "x": "right_in_normalized_image", "y": "up_in_normalized_image"},
        "printed_orientation_resolved": False,
        "paper_deskew": deskew,
        "matched_rings": [number for number, _ in matched],
        "ring_fit_median_residual_mm": float(np.median(errors_mm)),
        "ring_fit_p95_residual_mm": float(np.quantile(errors_mm, .95)),
        "homography_working_to_normalized": homography.tolist(),
        "coarse_paper_corners_working_px": corners.tolist(),
        "geometry_check": "internal_ring_fit; not independent localization accuracy",
    }
    return normalized, overlay, diagnostic, report


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Автоматическая нормализация мишени OpenCV по стандартным кольцам")
    parser.add_argument("input", type=Path, help="Фото или папка с фотографиями")
    parser.add_argument("--output", type=Path, default=ROOT / "outputs/normalized")
    parser.add_argument("--config", type=Path, default=PROFILE)
    parser.add_argument("--max-side", type=int, default=3000, help="Максимальная сторона рабочего снимка в пикселях")
    parser.add_argument("--pixels-per-mm", type=float, default=20)
    args = parser.parse_args(argv)
    if not 800 <= args.max_side <= 6000 or not math.isfinite(args.pixels_per_mm) or not 2 <= args.pixels_per_mm <= 50:
        parser.error("--max-side должен быть от 800 до 6000; --pixels-per-mm — от 2 до 50")
    try:
        profile = json.loads(args.config.read_text(encoding="utf-8"))
    except (OSError, ValueError) as error:
        parser.error(f"Не удалось прочитать конфигурацию: {error}")
    if args.input.is_file():
        paths = [args.input]
    elif args.input.is_dir():
        paths = sorted(path for path in args.input.iterdir() if path.is_file() and path.suffix.lower() in IMAGE_EXTENSIONS)
    else:
        parser.error("Входной файл или папка не существуют")
    if not paths:
        parser.error("В папке нет поддерживаемых изображений")
    # Full filenames keep same-stem JPG/PNG inputs in separate result folders.
    summary, tiles = [], []
    args.output.mkdir(parents=True, exist_ok=True)
    for path in paths:
        started = time.perf_counter()
        output = args.output / path.name
        output.mkdir(parents=True, exist_ok=True)
        try:
            image = load_image(path, args.max_side)
            normalized, overlay, diagnostic, report = normalize_image(image, profile, args.pixels_per_mm)
            for name, artifact in (("normalized.png", normalized), ("overlay.jpg", overlay), ("source_overlay.jpg", diagnostic)):
                if not cv2.imwrite(str(output / name), artifact):
                    raise OSError(f"Не удалось сохранить {output / name}")
        except (NormalizationError, cv2.error, OSError, ValueError, KeyError, np.linalg.LinAlgError) as error:
            report = {"status": "normalization_failed", "error": str(error)}
            for name in ("normalized.png", "overlay.jpg", "source_overlay.jpg"):
                (output / name).unlink(missing_ok=True)
        report["source"] = str(path.resolve())
        report["config"] = str(args.config.resolve())
        report["elapsed_seconds"] = round(time.perf_counter() - started, 3)
        (output / "result.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        tile = np.full((350, 320, 3), 255, np.uint8)
        if report["status"] == "normalized":
            cx, cy = np.rint(report["center_px"]).astype(int)
            radius = round(28 * report["pixels_per_mm"])
            crop = overlay[cy-radius:cy+radius, cx-radius:cx+radius]
            tile[:320] = cv2.resize(crop, (320, 320), interpolation=cv2.INTER_AREA)
        else:
            cv2.putText(tile, "normalization_failed", (10, 160), cv2.FONT_HERSHEY_SIMPLEX, .65, (0, 0, 220), 2)
        cv2.putText(tile, path.name, (7, 340), cv2.FONT_HERSHEY_SIMPLEX, .45, (0, 0, 0), 1)
        tiles.append(tile)
        row = {"image": path.name, "status": report["status"], "matched_rings": len(report.get("matched_rings", [])), "ring_fit_p95_residual_mm": report.get("ring_fit_p95_residual_mm", ""), "elapsed_seconds": report["elapsed_seconds"], "error": report.get("error", "")}
        summary.append(row)
        print(f'{path.name}: {report["status"]}; rings={row["matched_rings"]}; {row["elapsed_seconds"]} s', flush=True)
    with (args.output / "summary.csv").open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(summary[0]))
        writer.writeheader()
        writer.writerows(summary)
    columns = min(5, len(tiles))
    while len(tiles) % columns:
        tiles.append(np.full_like(tiles[0], 255))
    sheet = np.vstack([np.hstack(tiles[index:index+columns]) for index in range(0, len(tiles), columns)])
    if not cv2.imwrite(str(args.output / "contact_sheet.jpg"), sheet):
        raise OSError("Не удалось сохранить обзор нормализованных мишеней")
    successful = sum(row["status"] == "normalized" for row in summary)
    print(f"Нормализовано: {successful}/{len(paths)}. Результаты: {args.output}")
    return 0 if successful == len(paths) else 1


if __name__ == "__main__":
    raise SystemExit(main())
