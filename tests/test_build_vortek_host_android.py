import shutil
import tempfile
import unittest
from pathlib import Path

from tools.build_vortek_host_android import APP_CACHE_DIR, patch_host_source


ROOT = Path(__file__).resolve().parents[1]


class VortekHostBuildAdaptationTest(unittest.TestCase):
    def test_exact_host_export_gets_diagnostic_system_vulkan_adaptation(self):
        upstream = ROOT / "third_party/src/winlator-app-reference"
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory) / "source"
            shutil.copytree(upstream, source, ignore=shutil.ignore_patterns(".git"))
            hashes = patch_host_source(source)
            bridge = (source / "android-port-vortek-host/host_bridge.c").read_text()
            server = (source / "android-port-vortek-host/host_server.c").read_text()
            cmake = (source / "android-port-vortek-host/CMakeLists.txt").read_text()
            sockets = (
                source / "app/src/main/cpp/winlator/include/socket_utils.h"
            ).read_text()
            vortek = (
                source / "app/src/main/cpp/vortekrenderer/include/vortek.h"
            ).read_text()
            rings = (source / "app/src/main/cpp/winlator/src/ring_buffer.c").read_text()
            context = (
                source / "app/src/main/cpp/vortekrenderer/src/vk_context.c"
            ).read_text()
            requests = (
                source / "app/src/main/cpp/vortekrenderer/src/request_handler.c"
            ).read_text()
            xwindow = (
                source / "app/src/main/cpp/vortekrenderer/src/xwindow_swapchain.c"
            ).read_text()
            core = (source / "app/src/main/cpp/winlator/include/winlator.h").read_text()

            self.assertIn('dlopen("libvulkan.so"', bridge)
            self.assertIn("nativeInitializeSystemVulkan", bridge)
            self.assertNotIn("nativeCreateContext", bridge)
            self.assertIn("SO_PEERCRED", server)
            self.assertIn("credentials.uid != getuid()", server)
            self.assertIn("MAX_EXTRA_DATA_SIZE", server)
            self.assertIn("WineVortekDiagnosticServer_nativeStart", server)
            self.assertIn("host_server.c", cmake)
            self.assertNotIn("adrenotools", cmake)
            self.assertIn("MSG_CMSG_CLOEXEC", sockets)
            self.assertIn("size < 0", vortek)
            self.assertIn("ring->sharedData = sharedData", rings)
            self.assertIn("enqueueExtraDataRequest", context)
            self.assertIn("extraDataRequests.size >= MAX_FDS", context)
            self.assertIn("requestCode == REQUEST_CODE_VK_END_COMMAND_BUFFER", requests)
            self.assertIn("memcpy(&requestCode", requests)
            self.assertIn("requestedCount < availableCount", requests)
            self.assertIn("ANDROID_PORT_MAX_WINDOW_PIXELS", xwindow)
            self.assertIn("vkGetAndroidHardwareBufferPropertiesANDROID", xwindow)
            self.assertIn(APP_CACHE_DIR, core)
            self.assertNotIn("/data/data/com.winlator/cache", core)
            self.assertEqual(13, len(hashes))

    def test_second_adaptation_fails_closed(self):
        upstream = ROOT / "third_party/src/winlator-app-reference"
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory) / "source"
            shutil.copytree(upstream, source, ignore=shutil.ignore_patterns(".git"))
            patch_host_source(source)
            with self.assertRaises(RuntimeError):
                patch_host_source(source)


if __name__ == "__main__":
    unittest.main()
