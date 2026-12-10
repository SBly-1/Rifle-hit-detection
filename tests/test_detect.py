"""Behavioral checks on independent synthetic targets and known impact positions."""

import contextlib
import hashlib
import io
import json
from pathlib import Path
import tempfile
import unittest

import cv2
import numpy as np

from rifle_hit_detection.detect import detect_impacts
from rifle_hit_detection.normalize import PROFILE, ROOT
from rifle_hit_detection.process import main
from test_normalize import synthetic_photo


def target_image(holes=(), ppm=10):
    side = 80 * ppm
    center = np.array([(side-1)/2, (side-1)/2])
    image = np.full((side, side, 3), 245, np.uint8)
    target = json.loads(PROFILE.read_text())
    integer_center = tuple(np.rint(center).astype(int))
    cv2.circle(image, integer_center, round(15.25*ppm), (50, 50, 50), -1)
    for number, diameter in target["ring_diameters_mm"].items():
        if number in ("4", "10"):
            continue
        color = (20, 20, 20) if int(number) <= 3 else (245, 245, 245)
        cv2.circle(image, integer_center, round(diameter*ppm/2), color, 1)
    cv2.circle(image, integer_center, max(1, round(.25*ppm)), (245, 245, 245), -1)
    for x_mm, y_mm, color in holes:
        point = tuple(np.rint(center + [x_mm*ppm, -y_mm*ppm]).astype(int))
        cv2.circle(image, point, round(2.25*ppm), color, -1)
    geometry = {"pixels_per_mm": ppm, "center_px": center.tolist()}
    return image, geometry, target


class DetectorTests(unittest.TestCase):
    def setUp(self):
        self.config = json.loads((ROOT / "config/opencv_detector.json").read_text())

    def test_clean_printed_target_has_no_false_impacts(self):
        image, geometry, target = target_image()
        result, _ = detect_impacts(image, geometry, target, self.config, 0)
        self.assertEqual(result["status"], "ok")
        self.assertEqual(result["hits"], [])

    def test_impacts_on_black_and_white_fields(self):
        holes = [(-6, 3, (160, 190, 205)), (26, 0, (20, 20, 20))]
        image, geometry, target = target_image(holes)
        result, _ = detect_impacts(image, geometry, target, self.config, 2)
        self.assertEqual(result["status"], "ok")
        self.assertEqual(len(result["hits"]), 2)
        coordinates = np.array([[hit["x_mm"], hit["y_mm"]] for hit in result["hits"]])
        for x, y, _ in holes:
            self.assertLess(float(np.linalg.norm(coordinates-[x,y], axis=1).min()), .2)

    def test_partial_overlap_is_split_but_kept_uncertain(self):
        color = (160, 190, 205)
        image, geometry, target = target_image([(-1.8, 0, color), (1.8, 0, color)])
        result, _ = detect_impacts(image, geometry, target, self.config, 2)
        self.assertEqual(len(result["hits"]), 2)
        self.assertEqual(result["status"], "needs_review")
        self.assertTrue(all(hit["uncertain"] for hit in result["hits"]))

    def test_count_does_not_fabricate_or_move_centers(self):
        image, geometry, target = target_image([(0, 0, (160, 190, 205))])
        one, _ = detect_impacts(image, geometry, target, self.config, 1)
        two, _ = detect_impacts(image, geometry, target, self.config, 2)
        self.assertEqual(len(two["hits"]), 1)
        self.assertEqual(one["hits"], two["hits"])
        self.assertEqual(two["status"], "needs_review")
        self.assertIn("shot_count_mismatch", two["issues"])

    def test_invalid_shot_count_is_rejected(self):
        image, geometry, target = target_image()
        with self.assertRaises(ValueError):
            detect_impacts(image, geometry, target, self.config, -1)

    def test_full_cli_continues_after_a_bad_photo_and_preserves_sources(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            source = root / "source"
            source.mkdir()
            (source / "bad.jpg").write_bytes(b"not an image")
            photo, _, _ = synthetic_photo()
            cv2.imwrite(str(source / "valid.jpg"), photo)
            before = hashlib.sha256((source / "valid.jpg").read_bytes()).hexdigest()
            output = root / "results"
            with contextlib.redirect_stdout(io.StringIO()):
                code = main([str(source), "--output", str(output), "--metadata", str(root / "absent.csv"), "--shot-count", "0"])
            self.assertEqual(code, 1)
            valid = json.loads((output / "valid.jpg/result.json").read_text())
            bad = json.loads((output / "bad.jpg/result.json").read_text())
            self.assertEqual(valid["status"], "ok")
            self.assertEqual(valid["detection"]["hits"], [])
            self.assertEqual(bad["status"], "normalization_failed")
            self.assertTrue((output / "index.html").is_file())
            self.assertTrue((output / "coordinates.csv").is_file())
            self.assertEqual(before, hashlib.sha256((source / "valid.jpg").read_bytes()).hexdigest())


if __name__ == "__main__":
    unittest.main()
