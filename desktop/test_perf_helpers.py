"""
Kiểm thử logic hiệu năng (mirror PowerMode / search limit / path) không cần Android SDK.
Không đo frame time thiết bị thật — chỉ bảo vệ giới hạn và hành vi low-end.
"""
from __future__ import annotations

import os
import tempfile
import time
import unittest


def search_recursive(root: str, q: str, limit: int = 300, max_depth: int = 12):
    needle = q.strip().lower()
    if not needle:
        return []
    out = []

    def walk(dir_path: str, depth: int):
        if len(out) >= limit or depth > max_depth:
            return
        try:
            names = os.listdir(dir_path)
        except OSError:
            return
        for name in names:
            if len(out) >= limit:
                return
            full = os.path.join(dir_path, name)
            if needle in name.lower():
                out.append(full)
            if os.path.isdir(full) and not name.startswith("."):
                walk(full, depth + 1)

    walk(root, 0)
    return out


def detect_low_end(total_mb: int, cores: int, is_low_ram: bool) -> bool:
    if is_low_ram:
        return True
    return (total_mb > 0 and total_mb < 4600) or (1 <= cores <= 4)


class PerfHelperTests(unittest.TestCase):
    def test_detect_a12_like(self):
        # Galaxy A12 ~3–4 GB, 8 lõi → vẫn low-end vì RAM
        self.assertTrue(detect_low_end(3072, 8, False))
        self.assertTrue(detect_low_end(4096, 8, False))
        self.assertFalse(detect_low_end(6144, 8, False))
        self.assertTrue(detect_low_end(8192, 4, False))
        self.assertTrue(detect_low_end(8192, 8, True))

    def test_search_respects_limit(self):
        with tempfile.TemporaryDirectory() as d:
            for i in range(250):
                open(os.path.join(d, f"file_{i:04d}.txt"), "w").write("x")
            hits = search_recursive(d, "file_", limit=50)
            self.assertEqual(len(hits), 50)

    def test_search_depth_limit(self):
        with tempfile.TemporaryDirectory() as d:
            cur = d
            for i in range(10):
                cur = os.path.join(cur, f"lvl{i}")
                os.makedirs(cur)
            deep = os.path.join(cur, "target_hit.txt")
            open(deep, "w").write("1")
            shallow = search_recursive(d, "target_hit", limit=10, max_depth=3)
            self.assertEqual(shallow, [])
            found = search_recursive(d, "target_hit", limit=10, max_depth=12)
            self.assertEqual(len(found), 1)

    def test_list_1000_files_time_budget(self):
        with tempfile.TemporaryDirectory() as d:
            for i in range(1000):
                open(os.path.join(d, f"n{i}.bin"), "wb").write(b"0")
            t0 = time.perf_counter()
            names = os.listdir(d)
            elapsed = time.perf_counter() - t0
            self.assertEqual(len(names), 1000)
            # Môi trường sandbox: chỉ kiểm tra không quá chậm bất thường
            self.assertLess(elapsed, 2.0, f"listdir 1000 files took {elapsed:.3f}s")


if __name__ == "__main__":
    unittest.main(verbosity=2)
