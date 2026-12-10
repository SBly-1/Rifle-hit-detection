"""Geometric checks with known physical coordinates, independent of real-photo labels."""

import contextlib
import io
import json
from pathlib import Path
import tempfile
import unittest

import cv2
import numpy as np

from rifle_hit_detection.normalize import (
    NormalizationError,
    PROFILE,
    main,
    normalize_image,
    transform_points,
)


def synthetic_photo(width_mm=80, height_mm=90, rotated=False):
    profile = json.loads(PROFILE.read_text())
    ppm = 10
    width, height = width_mm * ppm, height_mm * ppm
    paper = np.full((height, width, 3), 245, np.uint8)
    center = np.array([round(width * .46), round(height * .53)])
    cv2.circle(paper, tuple(center), round(30.5 * ppm / 2), (50, 50, 50), -1, cv2.LINE_AA)
    for number, diameter in profile["ring_diameters_mm"].items():
        if number in ("4", "10"):
            continue
        color = (30, 30, 30) if int(number) <= 3 else (245, 245, 245)
        cv2.circle(paper, tuple(center), round(diameter * ppm / 2), color, 2, cv2.LINE_AA)
    cv2.circle(paper, tuple(center), 3, (245, 245, 245), -1)
    source = np.float32([[0, 0], [width-1, 0], [width-1, height-1], [0, height-1]])
    destination = np.float32([[320, 160], [1250, 300], [1370, 1430], [150, 1260]])
    matrix = cv2.getPerspectiveTransform(source, destination)
    photo = cv2.warpPerspective(paper, matrix, (1550, 1600), borderValue=(60, 95, 130))
    physical_points = np.array([center, center + [100, 0], center + [0, -100], center + [-70, 60]])
    photo_points = transform_points(physical_points, matrix)
    if rotated:
        photo = cv2.rotate(photo, cv2.ROTATE_180)
        photo_points = np.array([photo.shape[1]-1, photo.shape[0]-1]) - photo_points
    return photo, photo_points, np.array([0, 10, 10, np.hypot(7, 6)])


class NormalizationTests(unittest.TestCase):
    def setUp(self):
        self.profile = json.loads(PROFILE.read_text())

    def test_physical_scale_center_and_perspective(self):
        for width, height, rotated in ((80, 90, False), (100, 75, False), (80, 90, True)):
            with self.subTest(width=width, height=height, rotated=rotated):
                photo, points, expected_distances = synthetic_photo(width, height, rotated)
                normalized, _, _, report = normalize_image(photo, self.profile)
                mapped = transform_points(points, np.array(report["homography_working_to_normalized"]))
                offset_mm = (mapped - report["center_px"]) / report["pixels_per_mm"]
                distances = np.linalg.norm(offset_mm, axis=1)
                np.testing.assert_allclose(distances, expected_distances, atol=.3)
                self.assertGreaterEqual(len(report["matched_rings"]), 4)
                self.assertEqual(normalized.shape[0], report["normalized_image_size_px"][1])

    def test_blank_image_is_rejected(self):
        with self.assertRaises(NormalizationError):
            normalize_image(np.full((1000, 1000, 3), 245, np.uint8), self.profile)

    def test_glare_at_a_paper_corner_does_not_leave_residual_tilt(self):
        photo, points, expected_distances = synthetic_photo()
        true_corners = np.float64([[320, 160], [1250, 300], [1370, 1430], [150, 1260]])
        glare_triangles = (
            [[320, 160], [550, 195], [380, 70]],
            [[1250, 300], [1000, 262], [1330, 240]],
            [[1370, 1430], [1340, 1150], [1490, 1330]],
            [[150, 1260], [190, 1000], [50, 1100]],
        )
        for triangle in glare_triangles:
            with self.subTest(triangle=triangle):
                glared = photo.copy()
                cv2.fillConvexPoly(glared, np.array(triangle, np.int32), (245, 245, 245))
                _, _, _, report = normalize_image(glared, self.profile)
                matrix = np.array(report["homography_working_to_normalized"])
                mapped_corners = transform_points(true_corners, matrix)
                edges = np.roll(mapped_corners, -1, axis=0) - mapped_corners
                angles = (np.degrees(np.arctan2(edges[:, 1], edges[:, 0])) + 45) % 90 - 45
                self.assertLess(float(np.max(np.abs(angles))), .5)
                mapped = transform_points(points, matrix)
                distances = np.linalg.norm((mapped - report["center_px"]) / report["pixels_per_mm"], axis=1)
                np.testing.assert_allclose(distances, expected_distances, atol=.3)

    def test_cli_reports_failure_and_removes_stale_artifacts(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            source = root / "photo.jpg"
            output = root / "output"
            photo, _, _ = synthetic_photo()
            cv2.imwrite(str(source), photo)
            with contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(main([str(source), "--output", str(output)]), 0)
            artifact = output / source.name / "normalized.png"
            self.assertTrue(artifact.is_file())
            cv2.imwrite(str(source), np.full_like(photo, 245))
            with contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(main([str(source), "--output", str(output)]), 1)
            result = json.loads((output / source.name / "result.json").read_text())
            self.assertEqual(result["status"], "normalization_failed")
            self.assertFalse(artifact.exists())

    def test_missing_input_returns_usage_error(self):
        with tempfile.TemporaryDirectory() as temporary:
            with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as error:
                main([str(Path(temporary) / "missing")])
            self.assertEqual(error.exception.code, 2)


if __name__ == "__main__":
    unittest.main()
