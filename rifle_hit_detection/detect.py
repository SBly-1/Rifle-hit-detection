"""Classical OpenCV impact detection. Inference never loads reference annotations."""

from __future__ import annotations

from collections import Counter
import math

import cv2
import numpy as np

from .normalize import transform_points


def physical_kernel(radius_mm: float, ppm: float) -> np.ndarray:
    radius = max(1, round(radius_mm * ppm))
    return cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (2 * radius + 1, 2 * radius + 1))


def distance_peaks(component: np.ndarray, ppm: float, config: dict) -> list[dict]:
    padded = cv2.copyMakeBorder(component, 1, 1, 1, 1, cv2.BORDER_CONSTANT, value=0)
    distance = cv2.distanceTransform(padded, cv2.DIST_L2, cv2.DIST_MASK_PRECISE)[1:-1, 1:-1]
    neighborhood = physical_kernel(config["peak_neighborhood_mm"] / 2, ppm)
    local = (distance >= cv2.dilate(distance, neighborhood) - .01) & (distance >= config["min_peak_radius_mm"] * ppm)
    count, labels, _, centers = cv2.connectedComponentsWithStats(np.uint8(local) * 255)
    candidates = []
    diameter = config["pellet_diameter_mm"]
    for label in range(1, count):
        radius = float(np.max(distance[labels == label])) / ppm
        if radius <= config["max_peak_radius_diameters"] * diameter:
            candidates.append({"x": float(centers[label, 0]), "y": float(centers[label, 1]), "radius_mm": radius})
    selected = []
    for peak in sorted(candidates, key=lambda point: point["radius_mm"], reverse=True):
        if all(math.hypot(peak["x"] - other["x"], peak["y"] - other["y"]) >= config["peak_separation_diameters"] * diameter * ppm for other in selected):
            selected.append(peak)
    return selected


def detect_impacts(image: np.ndarray, geometry: dict, target: dict, config: dict, expected_shots: int | None = None) -> tuple[dict, np.ndarray]:
    """Return supported centers, unresolved regions, and the filtered damage mask.

    Shot count affects diagnostics only. It neither seeds nor limits centers.
    Regions split from multiple distance maxima remain explicitly uncertain.
    """
    if expected_shots is not None and (isinstance(expected_shots, bool) or not isinstance(expected_shots, int) or expected_shots < 0):
        raise ValueError("Число выстрелов должно быть неотрицательным целым числом")
    ppm = float(geometry["pixels_per_mm"])
    if not math.isfinite(ppm) or ppm <= 0:
        raise ValueError("Некорректный масштаб нормализации")
    cx, cy = geometry["center_px"]
    diameter = float(config["pellet_diameter_mm"])
    if not math.isfinite(diameter) or diameter <= 0:
        raise ValueError("Некорректный диаметр пули")
    gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
    lab = cv2.cvtColor(image, cv2.COLOR_BGR2LAB)
    yy, xx = np.indices(gray.shape, dtype=np.float32)
    radius_mm = np.hypot(xx - cx, yy - cy) / ppm
    black_radius = float(target["black_diameter_mm"]) / 2
    outer_radius = float(target["ring_diameters_mm"]["1"]) / 2

    paper = np.full(gray.shape, 255, np.uint8)
    if "coarse_paper_corners_working_px" in geometry:
        corners = transform_points(geometry["coarse_paper_corners_working_px"], np.array(geometry["homography_working_to_normalized"]))
        paper[:] = 0
        cv2.fillConvexPoly(paper, np.rint(corners).astype(np.int32), 255)
    paper = cv2.erode(paper, physical_kernel(config["paper_margin_mm"], ppm), borderType=cv2.BORDER_CONSTANT, borderValue=0)
    black_samples = (radius_mm > black_radius * .4) & (radius_mm < black_radius - 1.2) & (paper > 0)
    white_samples = (radius_mm > outer_radius + 2) & (radius_mm < outer_radius + 12) & (paper > 0)
    if np.count_nonzero(black_samples) < 100 or np.count_nonzero(white_samples) < 100:
        raise ValueError("Недостаточно бумаги для оценки фона чёрной и белой зон")
    chroma = lab[:, :, 2].astype(np.float32)
    base_chroma = float(np.median(chroma[black_samples]))
    base_black = float(np.median(gray[black_samples]))
    base_white = float(np.median(gray[white_samples]))
    yellow = chroma > base_chroma + config["chroma_delta"]
    light = (gray > base_black + config["brightness_delta"]) & (radius_mm < black_radius - config["black_boundary_guard_mm"])
    dark = (gray < base_white - config["brightness_delta"]) & (radius_mm > black_radius + config["black_boundary_guard_mm"]) & (chroma >= base_chroma - config["neutral_chroma_margin"])
    mask = np.uint8((yellow | light | dark) & (paper > 0)) * 255
    mask = cv2.morphologyEx(mask, cv2.MORPH_OPEN, physical_kernel(config["opening_radius_mm"], ppm))
    mask = cv2.morphologyEx(mask, cv2.MORPH_CLOSE, physical_kernel(config["closing_radius_mm"], ppm))
    mask = cv2.bitwise_and(mask, paper)
    border_distance = cv2.distanceTransform(paper, cv2.DIST_L2, 5)
    count, labels, stats, centers = cv2.connectedComponentsWithStats(mask)
    kept_mask = np.zeros_like(mask)
    hits, unresolved, discarded = [], [], Counter()
    nominal_area = math.pi * (diameter / 2) ** 2

    def hit_at(x: float, y: float, region_id: int, quality: str, method: str) -> dict:
        return {"x_px": x, "y_px": y, "x_mm": (x - cx) / ppm, "y_mm": (cy - y) / ppm,
                "diameter_mm": diameter, "region_id": region_id, "quality": quality,
                "uncertain": quality != "isolated", "center_method": method}

    for label in range(1, count):
        x, y, width, height, area_px = (int(value) for value in stats[label])
        area_mm2 = area_px / ppm ** 2
        if area_mm2 < config["min_component_area_mm2"]:
            discarded["small_component"] += 1
            continue
        component = np.uint8(labels[y:y+height, x:x+width] == label) * 255
        margin = float(np.min(border_distance[y:y+height, x:x+width][component > 0])) / ppm
        if margin <= config["component_border_guard_mm"]:
            discarded["touches_paper_boundary"] += 1
            continue
        if area_mm2 > config["max_region_area_mm2"]:
            unresolved.append({"region_id": label, "reason": "large_damage", "area_mm2": area_mm2,
                               "bbox_px": [x, y, width, height], "candidates": []})
            kept_mask[y:y+height, x:x+width][component > 0] = 255
            continue
        peaks = distance_peaks(component, ppm, config)
        if not peaks:
            discarded["no_solid_hole_core"] += 1
            continue
        kept_mask[y:y+height, x:x+width][component > 0] = 255
        extended = area_mm2 > nominal_area * config["single_region_area_factor"] or max(width, height) / ppm > diameter * config["single_region_extent_diameters"]
        if len(peaks) == 1 and not extended:
            hits.append(hit_at(float(centers[label, 0]), float(centers[label, 1]), label, "isolated", "component_centroid"))
        elif len(peaks) >= 2:
            for peak in peaks:
                hit = hit_at(peak["x"] + x, peak["y"] + y, label, "split_candidate", "distance_transform_peak")
                hit["inscribed_radius_mm"] = peak["radius_mm"]
                hits.append(hit)
        else:
            candidates = [hit_at(peak["x"] + x, peak["y"] + y, label, "unresolved_candidate", "distance_transform_peak") for peak in peaks]
            unresolved.append({"region_id": label, "reason": "merged_or_torn_damage", "area_mm2": area_mm2,
                               "bbox_px": [x, y, width, height], "candidates": candidates})
    hits.sort(key=lambda hit: (hit["y_px"], hit["x_px"]))
    for index, hit in enumerate(hits, 1):
        hit["id"] = f"H{index:03d}"
    issues = []
    if expected_shots is not None and len(hits) != expected_shots:
        issues.append("shot_count_mismatch")
    if any(hit["uncertain"] for hit in hits):
        issues.append("split_centers_need_review")
    if unresolved:
        issues.append("unresolved_damage")
    if geometry.get("paper_deskew", {}).get("status") == "uncertain":
        issues.append("paper_orientation_uncertain")
    report = {"status": "needs_review" if issues else "ok", "method": config["method"],
              "expected_shots": expected_shots, "detected_centers": len(hits),
              "reliable_centers": sum(not hit["uncertain"] for hit in hits), "hits": hits,
              "unresolved_regions": unresolved, "issues": issues, "discarded_regions": dict(discarded),
              "background": {"lab_b": base_chroma, "black_gray": base_black, "white_gray": base_white},
              "count_is_not_a_position_prior": True}
    return report, kept_mask


def draw_detections(image: np.ndarray, result: dict, geometry: dict, to_source: np.ndarray | None = None) -> np.ndarray:
    drawn = image.copy()
    tint = image.copy()
    ppm = geometry["pixels_per_mm"]
    circles = [(hit, str(index)) for index, hit in enumerate(result["hits"], 1)]
    for region in result["unresolved_regions"]:
        circles.extend((hit, "?") for hit in region["candidates"])
    outlines = []
    theta = np.linspace(0, 2 * np.pi, 100)
    for hit, label in circles:
        center = np.array([hit["x_px"], hit["y_px"]])
        curve = center + np.column_stack((np.cos(theta), np.sin(theta))) * hit["diameter_mm"] * ppm / 2
        if to_source is not None:
            curve = transform_points(curve, to_source)
            center = transform_points([center], to_source)[0]
        color = (0, 165, 255) if hit["uncertain"] else (40, 200, 40)
        curve = np.rint(curve).astype(np.int32)
        cv2.fillPoly(tint, [curve], color, cv2.LINE_AA)
        outlines.append((curve, tuple(np.rint(center).astype(int)), color, label))
    drawn = cv2.addWeighted(tint, .15, drawn, .85, 0)
    for curve, center, color, label in outlines:
        cv2.polylines(drawn, [curve], True, color, 2, cv2.LINE_AA)
        cv2.circle(drawn, center, 4, (255, 255, 255), -1, cv2.LINE_AA)
        cv2.circle(drawn, center, 2, (0, 0, 220), -1, cv2.LINE_AA)
        origin = (int(curve[:, 0].max()) + 5, center[1])
        cv2.putText(drawn, label, origin, cv2.FONT_HERSHEY_SIMPLEX, .65, (255, 255, 255), 4, cv2.LINE_AA)
        cv2.putText(drawn, label, origin, cv2.FONT_HERSHEY_SIMPLEX, .65, color, 2, cv2.LINE_AA)
    text = f'{result["status"]}: centers={len(result["hits"])}; expected={result["expected_shots"] if result["expected_shots"] is not None else "unknown"}'
    cv2.putText(drawn, text, (20, 35), cv2.FONT_HERSHEY_SIMPLEX, .8, (255, 255, 255), 4, cv2.LINE_AA)
    cv2.putText(drawn, text, (20, 35), cv2.FONT_HERSHEY_SIMPLEX, .8, (0, 0, 180), 2, cv2.LINE_AA)
    return drawn
