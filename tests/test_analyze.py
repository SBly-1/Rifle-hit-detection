"""Check confidence scopes, suppressed maxima, and the frozen-run boundary."""

import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import cv2
import numpy as np

from rifle_hit_detection.analyze import analyze, inspect_components, score_cases
from rifle_hit_detection.normalize import ROOT


class AnalysisTests(unittest.TestCase):
    def test_tentative_centers_are_counted_only_in_explicit_all_hits_scope(self):
        annotation = {"pixels_per_mm": 20, "target_center_px": [100, 100], "hits": [
            {"x_px": 100, "y_px": 100}, {"x_px": 140, "y_px": 100}]}
        case = {"annotation": annotation, "detection": {"hits": [
            {"x_mm": 0, "y_mm": 0, "uncertain": False},
            {"x_mm": 2.1, "y_mm": 0, "uncertain": True}]}}
        all_hits = score_cases([case], 1)
        reliable = score_cases([case], 1, reliable_only=True)
        self.assertEqual((all_hits["true_positive"], all_hits["false_negative"]), (2, 0))
        self.assertEqual((reliable["true_positive"], reliable["false_negative"]), (1, 1))
        self.assertAlmostEqual(all_hits["mean_error_mm"], .05)

    def test_diagnostic_preserves_two_raw_maxima_when_one_is_suppressed(self):
        config = json.loads((ROOT / "config/opencv_detector.json").read_text())
        mask = np.zeros((150, 150), np.uint8)
        cv2.circle(mask, (45, 75), 35, 255, -1)
        cv2.circle(mask, (91, 75), 35, 255, -1)
        before = mask.copy()
        rows = inspect_components(mask, 20, config, "synthetic")
        self.assertEqual(len(rows), 1)
        self.assertEqual(rows[0]["raw_maxima"], 2)
        self.assertEqual(rows[0]["retained_maxima"], 1)
        np.testing.assert_array_equal(mask, before)

    def test_modified_run_is_rejected_before_creating_outputs(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            run = root / "run"
            run.mkdir()
            manifest = {"images": [], "changed": True}
            raw = json.dumps(manifest).encode()
            (run / "run.json").write_bytes(raw)
            snapshot = root / "snapshot.json"
            snapshot.write_text(json.dumps({"run": {"images": []}}))
            labels = {"comparison_run": {"manifest_sha256": hashlib.sha256(raw).hexdigest()}}
            output = root / "output"
            with patch("rifle_hit_detection.analyze.load_annotations", return_value=(labels, {})):
                with self.assertRaisesRegex(ValueError, "зафиксированного"):
                    analyze(root / "labels.json", run, snapshot, output)
            self.assertFalse(output.exists())
            self.assertEqual((run / "run.json").read_bytes(), raw)


if __name__ == "__main__":
    unittest.main()
