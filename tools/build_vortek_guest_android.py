#!/usr/bin/env python3
"""Build the pinned Vortek x86_64/Bionic guest ICD from source.

The upstream checkout is never modified. A clean Git export receives a
fail-closed Android Port adaptation for a dynamic app-private socket path and
bounded close-on-exec SCM_RIGHTS handling, then is cross-built with NDK r28c.
"""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import os
import shutil
import subprocess
import tarfile
import tempfile
from pathlib import Path

try:
    from vortek_profile_contract import (
        VORTEK_REVISION,
        VULKAN_HEADERS_REVISION,
        VULKAN_HEADER_VERSION,
        audit as audit_profile,
    )
except ModuleNotFoundError:
    from tools.vortek_profile_contract import (
        VORTEK_REVISION,
        VULKAN_HEADERS_REVISION,
        VULKAN_HEADER_VERSION,
        audit as audit_profile,
    )


EXPECTED_NDK = "28.2.13676358"
EXPECTED_API = 29
EXPECTED_ABI = "x86_64"
SOCKET_UTILS_SHA256 = "7f1627f10a9f922b713e19d96fb175871f1584b5c830cc0005708569e76a0168"
MAIN_SHA256 = "763b152ea3dfcd1e5c5076957e9f4a07d665a7f01a7e6ef00a3828e53053d574"
RING_BUFFER_SHA256 = "b957fd488034d364447f5cc274a778e54d808a2a25a3c3ca649c2e315538be18"
FRAME_FIXTURE_SHA256 = "10ea534edff7542d1c35066fad1c255fca412baff783d3003e826a963a464a44"
XLIB_COMPAT = """#ifndef ANDROID_PORT_MINIMAL_X11_XLIB_H
#define ANDROID_PORT_MINIMAL_X11_XLIB_H

/* Types required by vulkan_xlib.h; no libX11 API is linked by this guest ICD. */
typedef struct _XDisplay Display;
typedef unsigned long XID;
typedef XID Window;
typedef unsigned long VisualID;

#endif
"""

CONTEXT_FIXTURE = r'''#define VK_NO_PROTOTYPES 1
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

#include "vulkan/vulkan.h"

typedef VkResult (*NegotiateInterface)(uint32_t* supportedVersion);
typedef PFN_vkVoidFunction (*GetInstanceProcAddr)(VkInstance instance, const char* name);

static int fail(int code, const char* detail) {
    fprintf(stderr, "ANDROID_PORT_VORTEK_CONTEXT_ERROR code=%d detail=%s\n", code, detail);
    return code;
}

int main(int argc, char** argv) {
    if (argc != 2 || argv[1] == NULL || argv[1][0] != '/' || strlen(argv[1]) >= 4096) {
        return fail(2, "invalid-icd-path");
    }
    void* library = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
    if (library == NULL) return fail(3, "dlopen-failed");

    NegotiateInterface negotiate = (NegotiateInterface)dlsym(
        library, "vk_icdNegotiateLoaderICDInterfaceVersion");
    GetInstanceProcAddr getProc = (GetInstanceProcAddr)dlsym(
        library, "vk_icdGetInstanceProcAddr");
    if (negotiate == NULL || getProc == NULL) return fail(4, "icd-exports-missing");

    uint32_t interfaceVersion = 5;
    if (negotiate(&interfaceVersion) != VK_SUCCESS || interfaceVersion != 3) {
        return fail(5, "icd-negotiation-failed");
    }
    PFN_vkEnumerateInstanceVersion enumerateVersion =
        (PFN_vkEnumerateInstanceVersion)getProc(VK_NULL_HANDLE, "vkEnumerateInstanceVersion");
    PFN_vkCreateInstance createInstance =
        (PFN_vkCreateInstance)getProc(VK_NULL_HANDLE, "vkCreateInstance");
    PFN_vkDestroyInstance destroyInstance =
        (PFN_vkDestroyInstance)getProc(VK_NULL_HANDLE, "vkDestroyInstance");
    if (enumerateVersion == NULL || createInstance == NULL || destroyInstance == NULL) {
        return fail(6, "vulkan-entry-points-missing");
    }

    uint32_t apiVersion = 0;
    if (enumerateVersion(&apiVersion) != VK_SUCCESS || apiVersion < VK_API_VERSION_1_3) {
        return fail(7, "vulkan-version-failed");
    }
    const VkApplicationInfo applicationInfo = {
        .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO,
        .pApplicationName = "android-port-vortek-context-fixture",
        .applicationVersion = 1,
        .pEngineName = "android-port-diagnostic",
        .engineVersion = 1,
        .apiVersion = VK_API_VERSION_1_1,
    };
    const VkInstanceCreateInfo createInfo = {
        .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO,
        .pApplicationInfo = &applicationInfo,
    };
    VkInstance instance = VK_NULL_HANDLE;
    VkResult createResult = createInstance(&createInfo, NULL, &instance);
    if (createResult != VK_SUCCESS || instance == VK_NULL_HANDLE) {
        return fail(8, "vk-create-instance-failed");
    }
    destroyInstance(instance, NULL);

    uint32_t completionVersion = 0;
    if (enumerateVersion(&completionVersion) != VK_SUCCESS || completionVersion != apiVersion) {
        return fail(9, "completion-barrier-failed");
    }
    printf(
        "ANDROID_PORT_VORTEK_CONTEXT_OK interface=%u api=0x%08x\n",
        interfaceVersion,
        apiVersion);
    fflush(stdout);
    return 0;
}
'''

FRAME_FIXTURE_PATH = Path(__file__).resolve().parent / "fixtures/vortek_context_fixture.c"

HARDENED_SOCKET_UTILS = """#ifndef WINLATOR_SOCKET_UTILS_H
#define WINLATOR_SOCKET_UTILS_H

#include <errno.h>
#include <sys/socket.h>

#define MAX_FDS 32

static inline int send_fds(int sockFd, int* fds, int numFds, void* data, int size) {
    if (numFds < 0 || numFds > MAX_FDS || (numFds > 0 && !fds) || size < 0) return -EINVAL;
    if (!data) size = 1;
    char zero = 0;
    struct iovec iovmsg = {.iov_base = data ? data : &zero, .iov_len = (size_t)size};
    union {
        struct cmsghdr align;
        char data[CMSG_SPACE(MAX_FDS * sizeof(int))];
    } ctrlmsg = {0};

    struct msghdr msg = {
        .msg_name = NULL,
        .msg_namelen = 0,
        .msg_iov = &iovmsg,
        .msg_iovlen = 1,
        .msg_flags = 0,
        .msg_control = numFds > 0 ? ctrlmsg.data : NULL,
        .msg_controllen = numFds > 0 ? CMSG_SPACE((size_t)numFds * sizeof(int)) : 0
    };

    if (numFds > 0) {
        struct cmsghdr* cmsg = CMSG_FIRSTHDR(&msg);
        cmsg->cmsg_level = SOL_SOCKET;
        cmsg->cmsg_type = SCM_RIGHTS;
        cmsg->cmsg_len = CMSG_LEN((size_t)numFds * sizeof(int));
        memcpy(CMSG_DATA(cmsg), fds, (size_t)numFds * sizeof(int));
    }
    return sendmsg(sockFd, &msg, MSG_NOSIGNAL);
}

static inline int recv_fds(
    int sockFd,
    int* outFds,
    int outCapacity,
    int* outNumFds,
    void* outData,
    int size
) {
    if (!outFds || !outNumFds || outCapacity < 0 || outCapacity > MAX_FDS || size < 0) {
        return -EINVAL;
    }
    if (!outData) size = 1;
    char zero = 0;
    struct iovec iovmsg = {.iov_base = outData ? outData : &zero, .iov_len = (size_t)size};
    union {
        struct cmsghdr align;
        char data[CMSG_SPACE(MAX_FDS * sizeof(int))];
    } ctrlmsg = {0};
    struct msghdr msg = {
        .msg_name = NULL,
        .msg_namelen = 0,
        .msg_iov = &iovmsg,
        .msg_iovlen = 1,
        .msg_flags = 0,
        .msg_control = ctrlmsg.data,
        .msg_controllen = sizeof(ctrlmsg.data)
    };

    *outNumFds = 0;
    int result = recvmsg(sockFd, &msg, MSG_CMSG_CLOEXEC);
    if (result <= 0) return result;
    if ((msg.msg_flags & (MSG_CTRUNC | MSG_TRUNC)) != 0) return -EMSGSIZE;

    for (struct cmsghdr* cmsg = CMSG_FIRSTHDR(&msg); cmsg; cmsg = CMSG_NXTHDR(&msg, cmsg)) {
        if (cmsg->cmsg_level != SOL_SOCKET || cmsg->cmsg_type != SCM_RIGHTS) continue;
        if (cmsg->cmsg_len < CMSG_LEN(0)) return -EBADMSG;
        size_t payloadSize = cmsg->cmsg_len - CMSG_LEN(0);
        if (payloadSize % sizeof(int) != 0) return -EBADMSG;
        int count = (int)(payloadSize / sizeof(int));
        int* received = (int*)CMSG_DATA(cmsg);
        if (count > outCapacity - *outNumFds) {
            for (int index = 0; index < count; ++index) close(received[index]);
            for (int index = 0; index < *outNumFds; ++index) close(outFds[index]);
            *outNumFds = 0;
            return -EMSGSIZE;
        }
        memcpy(outFds + *outNumFds, received, (size_t)count * sizeof(int));
        *outNumFds += count;
    }
    return result;
}

static inline int sock_read(int fd, char* buffer, int size) {
    char* ptr = buffer;
    int left = size;
    while (left > 0) {
        int result = read(fd, ptr, (size_t)left);
        if (result <= 0) return result == -1 ? -1 : 0;
        left -= result;
        ptr += result;
    }
    return size;
}

static inline int sock_write(int fd, char* buffer, int size) {
    char* ptr = buffer;
    int left = size;
    while (left > 0) {
        int result = write(fd, ptr, (size_t)left);
        if (result <= 0) return -1;
        left -= result;
        ptr += result;
    }
    return size;
}

#endif
"""


def run(*args: str | Path, cwd: Path | None = None) -> str:
    return subprocess.check_output(
        [str(item) for item in args],
        cwd=cwd,
        text=True,
        stderr=subprocess.STDOUT,
    ).strip()


def digest(path: Path) -> str:
    value = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            value.update(chunk)
    return value.hexdigest()


def replace_exact(path: Path, old: str, new: str, expected_count: int = 1) -> None:
    value = path.read_text(encoding="utf-8")
    count = value.count(old)
    if count != expected_count:
        raise RuntimeError(f"source adaptation drift in {path}: expected {expected_count}, got {count}")
    path.write_text(value.replace(old, new), encoding="utf-8", newline="\n")


def safe_export(repository: Path, revision: str, destination: Path) -> str:
    archive = subprocess.check_output(
        ["git", "-C", str(repository), "archive", "--format=tar", revision],
        stderr=subprocess.STDOUT,
    )
    archive_digest = hashlib.sha256(archive).hexdigest()
    with tarfile.open(fileobj=io.BytesIO(archive), mode="r:") as source:
        for member in source.getmembers():
            parts = Path(member.name).parts
            if member.name.startswith(("/", "\\")) or ".." in parts or not (member.isdir() or member.isfile()):
                raise RuntimeError(f"unsafe Git archive member: {member.name}")
        source.extractall(destination, filter="data")
    return archive_digest


def patch_guest_source(source: Path) -> dict[str, str]:
    socket_header = source / "include/socket_utils.h"
    main = source / "src/main.c"
    ring_buffer = source / "src/ring_buffer.c"
    if digest(socket_header) != SOCKET_UTILS_SHA256:
        raise RuntimeError("Vortek socket_utils.h drifted from the audited guest/host boundary")
    if digest(main) != MAIN_SHA256:
        raise RuntimeError("Vortek guest connection boundary drifted")
    if digest(ring_buffer) != RING_BUFFER_SHA256:
        raise RuntimeError("Vortek guest ring-buffer boundary drifted")
    socket_header.write_text(HARDENED_SOCKET_UTILS, encoding="utf-8", newline="\n")

    replace_exact(main, "socket(AF_UNIX, SOCK_STREAM, 0)", "socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0)")
    replace_exact(
        main,
        "    strncpy(server_addr.sun_path, VORTEK_SERVER_PATH, sizeof(server_addr.sun_path) - 1);",
        """    const char* serverPath = getenv(VORTEK_SERVER_ENV);
    if (!serverPath || serverPath[0] != '/' || strlen(serverPath) >= sizeof(server_addr.sun_path)) {
        close(fd);
        return -1;
    }
    memcpy(server_addr.sun_path, serverPath, strlen(serverPath) + 1);""",
    )
    replace_exact(
        main,
        '''static bool createVkContext() {
    char header[HEADER_SIZE];
    *(int*)(header + 0) = REQUEST_CODE_CREATE_CONTEXT;
    *(int*)(header + 4) = 0;
    
    int res = write(serverFd, header, HEADER_SIZE);
    if (res < 0) return false;
    
    int shmFds[2];
    int numFds;
    recv_fds(serverFd, shmFds, &numFds, NULL, 0);
    if (numFds != 2) return false;
    
    serverRing = RingBuffer_create(shmFds[0], SERVER_RING_BUFFER_SIZE);
    if (!serverRing) return false;
    
    clientRing = RingBuffer_create(shmFds[1], CLIENT_RING_BUFFER_SIZE);
    if (!clientRing) return false;
    
    close(shmFds[0]);
    close(shmFds[1]);
    
    if (!globalMemoryPool.data) {
        globalMemoryPool.data = malloc(MEMORY_POOL_MAX_SIZE);
        memset(globalMemoryPool.data, 0, MEMORY_POOL_MAX_SIZE);        
    }
    return true;
}''',
        '''static bool createVkContext() {
    char header[HEADER_SIZE] = {0};
    int requestCode = REQUEST_CODE_CREATE_CONTEXT;
    int requestLength = 0;
    memcpy(header, &requestCode, sizeof(requestCode));
    memcpy(header + sizeof(requestCode), &requestLength, sizeof(requestLength));
    if (sock_write(serverFd, header, HEADER_SIZE) != HEADER_SIZE) return false;

    int shmFds[2] = {-1, -1};
    int numFds = 0;
    int received = recv_fds(serverFd, shmFds, 2, &numFds, NULL, 0);
    if (received <= 0 || numFds != 2) goto failed;

    serverRing = RingBuffer_create(shmFds[0], SERVER_RING_BUFFER_SIZE);
    if (!serverRing) goto failed;
    clientRing = RingBuffer_create(shmFds[1], CLIENT_RING_BUFFER_SIZE);
    if (!clientRing) goto failed;

    close(shmFds[0]);
    close(shmFds[1]);
    shmFds[0] = -1;
    shmFds[1] = -1;

    if (!globalMemoryPool.data) globalMemoryPool.data = calloc(MEMORY_POOL_MAX_SIZE, 1);
    if (!globalMemoryPool.data) goto failed;
    return true;

failed:
    if (shmFds[0] >= 0) close(shmFds[0]);
    if (shmFds[1] >= 0) close(shmFds[1]);
    if (serverRing) {
        RingBuffer_free(serverRing);
        serverRing = NULL;
    }
    if (clientRing) {
        RingBuffer_free(clientRing);
        clientRing = NULL;
    }
    return false;
}''',
    )
    replace_exact(
        main,
        '''static void terminationCallback() {
    CLOSEFD(serverFd);
    if (serverRing) RingBuffer_free(serverRing);
    if (clientRing) RingBuffer_free(clientRing);
    
    vt_free(&globalMemoryPool);
    MEMFREE(globalMemoryPool.data);
}

bool vortekInitOnce() {
    if (serverFd == -1) {
        serverFd = vortekServerConnect();
        
        if (serverFd > 0) {
            if (!createVkContext()) return false;
#if DEBUG_MODE
            println("vortek: connected serverFd=%d pid=%d\\n", serverFd, getpid());
#endif
        }
        
        atexit(terminationCallback);
    }
    
    return serverFd > 0;
}''',
        '''static void terminationCallback() {
    if (serverFd >= 0) {
        close(serverFd);
        serverFd = -1;
    }
    if (serverRing) {
        RingBuffer_free(serverRing);
        serverRing = NULL;
    }
    if (clientRing) {
        RingBuffer_free(clientRing);
        clientRing = NULL;
    }

    vt_free(&globalMemoryPool);
    MEMFREE(globalMemoryPool.data);
}

bool vortekInitOnce() {
    if (serverFd == -1) {
        serverFd = vortekServerConnect();
        if (serverFd >= 0 && !createVkContext()) {
            terminationCallback();
            return false;
        }
        if (serverFd >= 0) {
#if DEBUG_MODE
            println("vortek: connected serverFd=%d pid=%d\\n", serverFd, getpid());
#endif
            atexit(terminationCallback);
        }
    }

    return serverFd >= 0;
}''',
    )
    replace_exact(
        ring_buffer,
        "    if (sharedData == MAP_FAILED) return NULL;\n    memset(sharedData, 0, shmSize);",
        "    if (sharedData == MAP_FAILED) {\n"
        "        free(ring);\n"
        "        return NULL;\n"
        "    }\n"
        "    memset(sharedData, 0, shmSize);\n"
        "    ring->sharedData = sharedData;",
    )

    vortek_header = source / "include/vortek.h"
    replace_exact(
        vortek_header,
        '#define VORTEK_SERVER_PATH "/data/data/com.winlator/files/rootfs/tmp/.vortek/V0"',
        '#define VORTEK_SERVER_ENV "ANDROID_PORT_VORTEK_SOCKET"',
    )
    replace_exact(
        vortek_header,
        """#ifdef __ANDROID__
#define VT_SERVER 1
#define VK_NO_PROTOTYPES 1
#endif""",
        """#if defined(__ANDROID__) && !defined(ANDROID_PORT_VORTEK_GUEST)
#define VT_SERVER 1
#endif
#define VK_NO_PROTOTYPES 1""",
    )

    calls = source / "src/vulkan_calls.c"
    value = calls.read_text(encoding="utf-8")
    scalar_replacements = (
        ("recv_fds(serverFd, &fd, &numFds,", "recv_fds(serverFd, &fd, 1, &numFds,", 4),
        ("recv_fds(serverFd, pFd, &numFds,", "recv_fds(serverFd, pFd, 1, &numFds,", 3),
        ("recv_fds(serverFd, fds, &numFds,", "recv_fds(serverFd, fds, fenceCount, &numFds,", 1),
    )
    for old, new, expected in scalar_replacements:
        count = value.count(old)
        if count != expected:
            raise RuntimeError(f"Vortek recv_fds call graph drifted for {old}: {count}")
        value = value.replace(old, new)
    fence_marker = """VkResult vt_call_vkWaitForFences(VkDevice device, uint32_t fenceCount, const VkFence* pFences, VkBool32 waitAll, uint64_t timeout) {
    VT_CALL_LOCK();"""
    fence_hardened = """VkResult vt_call_vkWaitForFences(VkDevice device, uint32_t fenceCount, const VkFence* pFences, VkBool32 waitAll, uint64_t timeout) {
    if (fenceCount > MAX_FDS) return VK_ERROR_OUT_OF_HOST_MEMORY;
    VT_CALL_LOCK();"""
    if value.count(fence_marker) != 1:
        raise RuntimeError("Vortek fence FD bound marker drifted")
    calls.write_text(value.replace(fence_marker, fence_hardened), encoding="utf-8", newline="\n")

    cmake = source / "CMakeLists.txt"
    replace_exact(
        cmake,
        'set(WARNS "-Wall -Wno-discarded-qualifiers")',
        'set(WARNS "-Wall -Wextra -Wno-unused-parameter -Wno-sign-compare -Wno-missing-field-initializers -Wno-incompatible-pointer-types-discards-qualifiers")',
    )
    with cmake.open("a", encoding="utf-8", newline="\n") as output:
        output.write("""

target_link_libraries(vulkan_vortek PRIVATE dl log)
target_compile_definitions(vulkan_vortek PRIVATE ANDROID_PORT_VORTEK_GUEST=1)
target_link_options(vulkan_vortek PRIVATE
    "-Wl,--no-undefined"
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384")
""")

    xlib = source / "include/X11/Xlib.h"
    xlib.parent.mkdir(parents=True, exist_ok=True)
    xlib.write_text(XLIB_COMPAT, encoding="utf-8", newline="\n")
    fixture = source / "android-port-context-fixture.c"
    if digest(FRAME_FIXTURE_PATH) != FRAME_FIXTURE_SHA256:
        raise RuntimeError("project-owned Vortek frame fixture drifted")
    fixture.write_text(
        FRAME_FIXTURE_PATH.read_text(encoding="utf-8"),
        encoding="utf-8",
        newline="\n",
    )
    with cmake.open("a", encoding="utf-8", newline="\n") as output:
        output.write("""

add_executable(vortek_context_fixture android-port-context-fixture.c)
target_include_directories(vortek_context_fixture PRIVATE include)
target_compile_options(vortek_context_fixture PRIVATE
    -O2 -fstack-protector-strong -Wall -Wextra -Werror)
target_link_libraries(vortek_context_fixture PRIVATE dl)
target_link_options(vortek_context_fixture PRIVATE
    "-Wl,--no-undefined"
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384")
""")
    return {
        relative: digest(source / relative)
        for relative in (
            "CMakeLists.txt",
            "android-port-context-fixture.c",
            "include/socket_utils.h",
            "include/vortek.h",
            "include/X11/Xlib.h",
            "src/main.c",
            "src/ring_buffer.c",
            "src/vulkan_calls.c",
        )
    }


def validate_ndk(ndk: Path) -> None:
    properties = ndk / "source.properties"
    if not properties.is_file() or f"Pkg.Revision = {EXPECTED_NDK}" not in properties.read_text(
        encoding="utf-8",
    ):
        raise RuntimeError(f"Android NDK {EXPECTED_NDK} is required")


def tool(ndk: Path, name: str) -> Path:
    host = ndk / "toolchains/llvm/prebuilt/windows-x86_64/bin"
    suffix = ".exe" if os.name == "nt" else ""
    value = host / f"{name}{suffix}"
    if not value.is_file():
        raise RuntimeError(f"NDK tool is missing: {value}")
    return value


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source-root", type=Path, default=Path("third_party/src"))
    parser.add_argument("--stage", type=Path, default=Path("third_party/staged/wine-profile/vortek-guest/x86_64"))
    parser.add_argument("--ndk", type=Path, required=True)
    parser.add_argument("--cmake", type=Path, required=True)
    parser.add_argument("--ninja", type=Path, required=True)
    parser.add_argument("--build-root", type=Path, default=Path("third_party/build"))
    args = parser.parse_args()
    validate_ndk(args.ndk)
    errors, _ = audit_profile(args.source_root)
    if errors:
        raise RuntimeError("Vortek source boundary audit failed: " + "; ".join(errors))
    if args.stage.exists():
        raise RuntimeError(f"stage already exists; refusing to overwrite: {args.stage}")

    args.build_root.mkdir(parents=True, exist_ok=True)
    args.stage.parent.mkdir(parents=True, exist_ok=True)
    work = Path(tempfile.mkdtemp(prefix="vortek-guest-", dir=args.build_root))
    partial = Path(tempfile.mkdtemp(prefix=args.stage.name + ".partial-", dir=args.stage.parent))
    try:
        source = work / "source"
        source.mkdir()
        guest = args.source_root / "vortek-reference"
        headers = args.source_root / "Vulkan-Headers-1.3.302"
        archive_sha256 = safe_export(guest, VORTEK_REVISION, source)
        shutil.copytree(headers / "include/vulkan", source / "include/vulkan")
        shutil.copytree(headers / "include/vk_video", source / "include/vk_video")
        patched_files = patch_guest_source(source)

        build = work / "build"
        run(
            args.cmake,
            "-S", source,
            "-B", build,
            "-G", "Ninja",
            f"-DCMAKE_MAKE_PROGRAM={args.ninja}",
            f"-DCMAKE_TOOLCHAIN_FILE={args.ndk / 'build/cmake/android.toolchain.cmake'}",
            f"-DANDROID_ABI={EXPECTED_ABI}",
            f"-DANDROID_PLATFORM=android-{EXPECTED_API}",
            "-DANDROID_STL=c++_static",
            "-DCMAKE_BUILD_TYPE=Release",
        )
        run(
            args.cmake,
            "--build",
            build,
            "--target",
            "vulkan_vortek",
            "vortek_context_fixture",
            "--parallel",
            "8",
        )
        built = build / "libvulkan_vortek.so"
        built_fixture = build / "vortek_context_fixture"
        if not built.is_file() or not built_fixture.is_file():
            raise RuntimeError("Vortek guest build did not produce the ICD and context fixture")

        lib_dir = partial / "lib"
        bin_dir = partial / "bin"
        license_dir = partial / "licenses"
        icd_dir = partial / "share/vulkan/icd.d"
        lib_dir.mkdir(parents=True)
        bin_dir.mkdir(parents=True)
        license_dir.mkdir(parents=True)
        icd_dir.mkdir(parents=True)
        artifact = lib_dir / "libvulkan_vortek.so"
        fixture = bin_dir / "vortek_context_fixture"
        shutil.copy2(built, artifact)
        shutil.copy2(built_fixture, fixture)
        run(tool(args.ndk, "llvm-strip"), "--strip-unneeded", artifact)
        run(tool(args.ndk, "llvm-strip"), "--strip-unneeded", fixture)
        shutil.copy2(guest / "LICENSE", license_dir / "Vortek-LICENSE")
        shutil.copy2(headers / "LICENSE.md", license_dir / "Vulkan-Headers-LICENSE.md")
        icd = {
            "ICD": {
                "api_version": "1.1.128",
                "library_path": "../../../lib/libvulkan_vortek.so",
            },
            "file_format_version": "1.0.0",
        }
        (icd_dir / "android-port-vortek-x86_64.json").write_text(
            json.dumps(icd, indent=2, sort_keys=True) + "\n",
            encoding="utf-8",
            newline="\n",
        )
        modifications = (
            "Exact Vortek source export with Android Port build-only adaptation:\n"
            "- require ANDROID_PORT_VORTEK_SOCKET instead of the com.winlator path;\n"
            "- bound SCM_RIGHTS arrays, set CLOEXEC/NOSIGNAL and cap fence FDs;\n"
            "- fail closed and fully clean partial socket/ring/context setup;\n"
            "- use exact Vulkan-Headers 1.3.302 and a type-only Xlib shim;\n"
            "- build a project-owned direct-ICD context fixture for Box64 diagnostics;\n"
            "- link Android logging explicitly for the upstream guest diagnostics;\n"
            "- link no-undefined with 16 KiB ELF alignment.\n"
        )
        (partial / "MODIFICATIONS.md").write_text(modifications, encoding="utf-8", newline="\n")
        manifest = {
            "abi": EXPECTED_ABI,
            "androidApi": EXPECTED_API,
            "artifact": "lib/libvulkan_vortek.so",
            "artifactSha256": digest(artifact),
            "component": "Vortek guest ICD",
            "contextFixture": "bin/vortek_context_fixture",
            "contextFixtureSha256": digest(fixture),
            "diagnosticFixtureOnly": True,
            "icd": "share/vulkan/icd.d/android-port-vortek-x86_64.json",
            "ndkRevision": EXPECTED_NDK,
            "patchedFiles": patched_files,
            "sourceArchiveSha256": archive_sha256,
            "sourceRevision": VORTEK_REVISION,
            "stripped": True,
            "vulkanHeaderVersion": VULKAN_HEADER_VERSION,
            "vulkanHeadersRevision": VULKAN_HEADERS_REVISION,
        }
        (partial / "build-manifest.json").write_text(
            json.dumps(manifest, indent=2, sort_keys=True) + "\n",
            encoding="utf-8",
            newline="\n",
        )
        partial.replace(args.stage)
        print(f"Built Vortek guest ICD: {args.stage}")
        print(f"artifact_sha256={manifest['artifactSha256']}")
        return 0
    finally:
        if work.exists():
            shutil.rmtree(work)
        if partial.exists():
            shutil.rmtree(partial)


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except subprocess.CalledProcessError as error:
        if error.output:
            print(error.output)
        raise SystemExit(error.returncode)
