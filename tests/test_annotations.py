"""Check empty manual drafts and explicit accounting for unlocalized shots."""

import csv
import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import cv2
import numpy as np

from rifle_hit_detection.annotations import load_annotations, render_annotations
from rifle_hit_detection.evaluate import evaluate_run


class AnnotationTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name).resolve()
        image = self.root / "normalized.png"
        cv2.imwrite(str(image), np.full((120, 120, 3), 210, np.uint8))
        self.labels = self.root / "labels.json"
        self.entry = {"target_id": "T001", "source_image": "raw.jpg",
                      "normalized_image": "normalized.png",
                      "normalized_image_sha256": hashlib.sha256(image.read_bytes()).hexdigest(),
                      "normalized_size_px": [120, 120], "target_center_px": [60, 60],
                      "pixels_per_mm": 2, "expected_shot_count": 2,
                      "review_status": "pending_user_review", "hits": []}
        self.data = {"schema_version": 1, "review_status": "pending_user_review", "images": [self.entry]}
        root_patch = patch("rifle_hit_detection.annotations.ROOT", self.root)
        root_patch.start()
        self.addCleanup(root_patch.stop)

    def save(self):
        self.labels.write_text(json.dumps(self.data), encoding="utf-8")

    def test_empty_draft_renders_without_creating_centers(self):
        self.save()
        output = self.root / "review"
        result = render_annotations(self.labels, output)
        self.assertEqual(result["centers"], 0)
        with (output / "centers.csv").open() as stream:
            self.assertEqual(list(csv.DictReader(stream)), [])
        document = (output / "review.html").read_text()
        self.assertNotIn("__ANNOTATION_DATA__", document)
        self.assertIn('"hits": []', document)

    def test_review_requires_accounting_but_never_invents_centers(self):
        self.entry["review_status"] = "user_reviewed"
        self.save()
        with self.assertRaisesRegex(ValueError, "учесть все выстрелы"):
            load_annotations(self.labels)
        self.entry.update(unlocalized_shots=1, confirmed_misses=1)
        self.save()
        loaded, _ = load_annotations(self.labels)
        self.assertEqual(loaded["images"][0]["hits"], [])
        self.entry["unlocalized_shots"] = True
        self.save()
        with self.assertRaisesRegex(ValueError, "учёт"):
            load_annotations(self.labels)

    def test_uncertainty_never_enters_precise_localization_metrics(self):
        self.data["review_status"] = self.entry["review_status"] = "user_reviewed"
        for values in ({"unlocalized_shots": 2}, {"unlocalized_shots": 1, "hits": [
                {"id": "T001-H01", "x_px": 60, "y_px": 60, "diameter_mm": 4.5, "uncertain": True}]}):
            self.entry.update(values)
            self.save()
            load_annotations(self.labels)
            with self.assertRaisesRegex(ValueError, "неопределённые центры"):
                evaluate_run(self.labels, self.root / "absent_run", self.root / "metrics")


if __name__ == "__main__":
    unittest.main()
