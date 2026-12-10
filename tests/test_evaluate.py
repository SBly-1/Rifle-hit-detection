"""Check one-to-one assignments, missed/extra points, and coordinate-frame safety."""

import json
from pathlib import Path
import tempfile
import unittest

import cv2
import numpy as np

from rifle_hit_detection.evaluate import evaluate_run, match_centers, metric_summary
from rifle_hit_detection.normalize import ROOT


class EvaluationTests(unittest.TestCase):
    def test_matching_maximizes_pairs_before_minimizing_distance(self):
        predicted = np.array([[.9,0],[0,0]])
        reference = np.array([[0,0],[2,0]])
        matches = match_centers(predicted, reference, 1.2)
        self.assertEqual({(p,r) for p,r,_ in matches}, {(0,1),(1,0)})
        self.assertAlmostEqual(sum(error for _,_,error in matches), 1.1)

    def test_unmatched_points_and_localization_error(self):
        matches = match_centers([[0,0],[10,0]], [[.2,0],[20,0]], 1)
        self.assertEqual(len(matches), 1)
        result = metric_summary(1,1,1,[matches[0][2]])
        self.assertEqual(result["precision"], .5)
        self.assertEqual(result["recall"], .5)
        self.assertEqual(result["f1"], .5)
        self.assertAlmostEqual(result["mean_error_mm"], .2)
        self.assertEqual(match_centers([], [[0,0]], 1), [])
        self.assertIsNone(metric_summary(0,0,1,[])["mean_error_mm"])

    def test_evaluation_rejects_changed_normalized_image(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            run = root / "run"
            folder = run / "fixture.jpg"
            folder.mkdir(parents=True)
            source = "data/raw/fixture.jpg"
            (run / "run.json").write_text(json.dumps({"images": [{"source": str((ROOT/source).resolve()), "output_folder": "fixture.jpg"}]}))
            (folder / "result.json").write_text(json.dumps({"status": "ok", "detection": {"hits": []}}))
            cv2.imwrite(str(folder / "normalized.png"), np.zeros((8,8,3), np.uint8))
            annotation = {"schema_version": 1, "review_status": "user_reviewed", "images": [{
                "target_id": "T001", "source_image": source, "review_status": "user_reviewed",
                "pixels_per_mm": 20, "target_center_px": [4,4], "hits": [], "normalized_image_sha256": "0"*64}]}
            labels = root / "labels.json"
            labels.write_text(json.dumps(annotation))
            with self.assertRaisesRegex(ValueError, "Геометрия"):
                evaluate_run(labels, run, root / "evaluation")


if __name__ == "__main__":
    unittest.main()
