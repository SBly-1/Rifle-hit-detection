"""Prepare all targets for manual error analysis, preserving the prediction snapshot."""

from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path

from .annotations import load_annotations, render_annotations
from .normalize import ROOT


def prepare_review(run: Path, seed: Path, destination: Path, output: Path) -> dict:
    manifest_bytes = (run / "run.json").read_bytes()
    manifest = json.loads(manifest_bytes)
    if seed.is_file():
        initial, _ = load_annotations(seed)
        approved = {str((ROOT / entry["source_image"]).resolve()): entry for entry in initial["images"] if entry.get("review_status") == "user_reviewed"}
    else:
        initial, approved = {}, {}
    data = {"schema_version": 1, "created_at_utc": datetime.now(timezone.utc).isoformat(),
            "method": "manual_user_review_all_targets", "review_status": "pending_user_review",
            "pellet_model": "H&N Sport Finale Match Light", "pellet_diameter_mm": 4.5,
            "circle_meaning": "Nominal pellet footprint; manual centers and uncertainty are user labels.",
            "coordinate_frame": "normalized image pixels: x right, y down",
            "export_filename": "all_targets.reviewed.json",
            "comparison_run": {"path": str(run.resolve()), "manifest_sha256": hashlib.sha256(manifest_bytes).hexdigest()},
            "images": []}
    snapshots = []
    ids = set()
    for index, item in enumerate(manifest["images"], 1):
        folder = run / item["output_folder"]
        result = json.loads((folder / "result.json").read_text(encoding="utf-8"))
        if result["status"] not in ("ok", "needs_review"):
            raise ValueError(f'Снимок {item["image"]} не нормализован')
        path = folder / "normalized.png"
        digest = hashlib.sha256(path.read_bytes()).hexdigest()
        geometry = result["normalization"]
        target_id = item.get("target_id") or f"T{index:03d}"
        if target_id in ids:
            raise ValueError("Повторный идентификатор мишени")
        ids.add(target_id)
        previous = approved.get(item["source"])
        if previous and previous["normalized_image_sha256"] != digest:
            raise ValueError(f"Геометрия {target_id} изменилась по отношению к проверенной разметке")
        entry = {"target_id": target_id, "source_image": str(Path(item["source"]).resolve().relative_to(ROOT)),
                 "normalized_image": str(path.resolve().relative_to(ROOT)), "normalized_image_sha256": digest,
                 "normalized_size_px": geometry["normalized_image_size_px"], "target_center_px": geometry["center_px"],
                 "pixels_per_mm": geometry["pixels_per_mm"], "nominal_diameter_mm": 4.5,
                 "expected_shot_count": result.get("expected_shots"),
                 "review_status": "user_reviewed" if previous else "pending_user_review",
                 "hits": json.loads(json.dumps(previous["hits"])) if previous else [],
                 "unlocalized_shots": previous.get("unlocalized_shots", 0) if previous else 0,
                 "confirmed_misses": previous.get("confirmed_misses", 0) if previous else 0,
                 "tags": previous.get("tags", []) if previous else [], "notes": previous.get("notes", "") if previous else "",
                 "prediction_snapshot": result["detection"]}
        for hit in entry["hits"]:
            hit.setdefault("uncertain", False)
        data["images"].append(entry)
        snapshots.append(result)
    count = sum(entry["review_status"] == "user_reviewed" for entry in data["images"])
    data["review_status"] = "user_reviewed" if count == len(data["images"]) else ("partially_reviewed" if count else "pending_user_review")
    seed_hash = hashlib.sha256(json.dumps(data["images"], sort_keys=True).encode()).hexdigest()
    data["review_session_id"] = hashlib.sha256((data["comparison_run"]["manifest_sha256"] + seed_hash).encode()).hexdigest()[:20]
    destination.parent.mkdir(parents=True, exist_ok=True)
    if destination.exists():
        raise ValueError(f"Файл {destination} уже существует. Для продолжения откройте текущий редактор или отрисуйте сохранённый JSON; для новой сессии укажите новый --data")
    destination.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    rendered = render_annotations(destination, output)
    (output / "predictions_snapshot.json").write_text(json.dumps({"run": manifest, "results": snapshots}, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return {**rendered, "already_reviewed": count}


def main() -> int:
    parser = argparse.ArgumentParser(description="Подготовить ручную разметку всей партии для разбора ошибок OpenCV")
    parser.add_argument("--run", type=Path, default=ROOT / "outputs/detection")
    parser.add_argument("--seed", type=Path, default=ROOT / "data/annotations/pilot_centers.reviewed.json")
    parser.add_argument("--data", type=Path, default=ROOT / "data/annotations/all_targets.json")
    parser.add_argument("--output", type=Path, default=ROOT / "outputs/manual_review")
    args = parser.parse_args()
    try:
        result = prepare_review(args.run, args.seed, args.data, args.output)
    except (OSError, ValueError, KeyError) as error:
        parser.exit(1, f"Ошибка подготовки: {error}\n")
    print(f'Мишеней: {result["targets"]}; проверено ранее: {result["already_reviewed"]}; ручных центров: {result["centers"]}')
    print(f'Открыть: {args.output / "review.html"}')
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
