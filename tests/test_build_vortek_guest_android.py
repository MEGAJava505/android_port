import shutil
import tempfile
import unittest
from pathlib import Path

from tools.build_vortek_guest_android import patch_guest_source


ROOT = Path(__file__).resolve().parents[1]


class VortekGuestBuildAdaptationTest(unittest.TestCase):
    def test_exact_source_export_gets_bounded_dynamic_socket_adaptation(self):
        upstream = ROOT / "third_party/src/vortek-reference"
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory) / "source"
            shutil.copytree(upstream, source, ignore=shutil.ignore_patterns(".git"))
            hashes = patch_guest_source(source)
            main = (source / "src/main.c").read_text(encoding="utf-8")
            sockets = (source / "include/socket_utils.h").read_text(encoding="utf-8")
            calls = (source / "src/vulkan_calls.c").read_text(encoding="utf-8")
            rings = (source / "src/ring_buffer.c").read_text(encoding="utf-8")
            fixture = (source / "android-port-context-fixture.c").read_text(encoding="utf-8")
            cmake = (source / "CMakeLists.txt").read_text(encoding="utf-8")
            self.assertIn("ANDROID_PORT_VORTEK_SOCKET", (source / "include/vortek.h").read_text())
            self.assertIn("ANDROID_PORT_VORTEK_GUEST", (source / "include/vortek.h").read_text())
            self.assertIn("SOCK_CLOEXEC", main)
            self.assertIn("int shmFds[2] = {-1, -1}", main)
            self.assertIn("terminationCallback();", main)
            self.assertNotIn("/data/data/com.winlator", main)
            self.assertIn("MSG_CMSG_CLOEXEC", sockets)
            self.assertIn("count > outCapacity", sockets)
            self.assertIn("fenceCount > MAX_FDS", calls)
            self.assertIn("ring->sharedData = sharedData", rings)
            self.assertIn("ANDROID_PORT_VORTEK_CONTEXT_OK", fixture)
            self.assertIn("ANDROID_PORT_VORTEK_FRAME_OK", fixture)
            self.assertIn("vkCreateInstance", fixture)
            self.assertIn("vkCreateXlibSurfaceKHR", fixture)
            self.assertIn("vkQueuePresentKHR", fixture)
            self.assertIn("completion-barrier-failed", fixture)
            self.assertIn("add_executable(vortek_context_fixture", cmake)
            self.assertIn(
                "target_link_libraries(vulkan_vortek PRIVATE dl log)",
                cmake,
            )
            self.assertEqual(8, len(hashes))

    def test_second_adaptation_fails_closed(self):
        upstream = ROOT / "third_party/src/vortek-reference"
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory) / "source"
            shutil.copytree(upstream, source, ignore=shutil.ignore_patterns(".git"))
            patch_guest_source(source)
            with self.assertRaises(RuntimeError):
                patch_guest_source(source)


if __name__ == "__main__":
    unittest.main()
