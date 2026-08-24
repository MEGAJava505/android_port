cmake_minimum_required(VERSION 3.22.1)

project(android_port_mkxp_runtime LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

set(ANDROID_PORT_SOURCE_CACHE "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/src" CACHE PATH
    "Ignored cache containing pinned upstream source checkouts")
set(ANDROID_PORT_SDL2_SOURCE_DIR "${ANDROID_PORT_SOURCE_CACHE}/SDL2" CACHE PATH "Pinned SDL2 checkout")
set(ANDROID_PORT_SDL2_IMAGE_SOURCE_DIR "${ANDROID_PORT_SOURCE_CACHE}/SDL2_image" CACHE PATH "Pinned SDL2_image checkout")
set(ANDROID_PORT_PHYSFS_SOURCE_DIR "${ANDROID_PORT_SOURCE_CACHE}/PhysicsFS" CACHE PATH "Pinned PhysicsFS checkout")
set(ANDROID_PORT_FREETYPE_SOURCE_DIR "${ANDROID_PORT_SOURCE_CACHE}/FreeType" CACHE PATH "Pinned FreeType checkout")
set(ANDROID_PORT_HARFBUZZ_SOURCE_DIR "${ANDROID_PORT_SOURCE_CACHE}/HarfBuzz" CACHE PATH "Pinned HarfBuzz checkout")
set(ANDROID_PORT_SDL2_TTF_SOURCE_DIR "${ANDROID_PORT_SOURCE_CACHE}/SDL2_ttf" CACHE PATH "Pinned SDL2_ttf checkout")
set(ANDROID_PORT_OGG_SOURCE_DIR "${ANDROID_PORT_SOURCE_CACHE}/libogg" CACHE PATH "Pinned libogg checkout")
set(ANDROID_PORT_VORBIS_SOURCE_DIR "${ANDROID_PORT_SOURCE_CACHE}/libvorbis" CACHE PATH "Pinned libvorbis checkout")
set(ANDROID_PORT_THEORA_SOURCE_DIR "${ANDROID_PORT_SOURCE_CACHE}/libtheora" CACHE PATH "Pinned libtheora checkout")
set(ANDROID_PORT_SDL_SOUND_SOURCE_DIR "${ANDROID_PORT_SOURCE_CACHE}/SDL_sound" CACHE PATH "Pinned SDL_sound checkout")
set(ANDROID_PORT_OPENAL_SOURCE_DIR "${ANDROID_PORT_SOURCE_CACHE}/OpenAL-Soft" CACHE PATH "Pinned OpenAL Soft checkout")
set(ANDROID_PORT_PIXMAN_SOURCE_DIR "${ANDROID_PORT_SOURCE_CACHE}/pixman" CACHE PATH "Pinned pixman checkout")
set(ANDROID_PORT_UCHARDET_SOURCE_DIR "${ANDROID_PORT_SOURCE_CACHE}/uchardet" CACHE PATH "Pinned uchardet checkout")
set(ANDROID_PORT_LIBICONV_SOURCE_DIR "${ANDROID_PORT_SOURCE_CACHE}/libiconv" CACHE PATH "Pinned GNU libiconv checkout")
set(ANDROID_PORT_GNULIB_SOURCE_DIR "${ANDROID_PORT_SOURCE_CACHE}/gnulib" CACHE PATH "Pinned GNU gnulib checkout")
set(ANDROID_PORT_MKXP_ENGINE_SOURCE_DIR "${ANDROID_PORT_SOURCE_CACHE}/mkxp-z" CACHE PATH "Pinned mkxp-z checkout")
set(ANDROID_PORT_LIBICONV_STAGE_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/staged/libiconv" CACHE PATH
    "Ignored staging root produced by tools/build_libiconv_android.py")
set(ANDROID_PORT_RUBY_STAGE_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/staged/Ruby" CACHE PATH
    "Ignored staging root produced by tools/build_ruby_android.py")

if(NOT ANDROID_ABI MATCHES "^(arm64-v8a|x86_64)$")
    message(FATAL_ERROR "Native staging is only defined for supported Android ABI, got: ${ANDROID_ABI}")
endif()
set(ANDROID_PORT_RUBY_ABI_ROOT "${ANDROID_PORT_RUBY_STAGE_ROOT}/${ANDROID_ABI}")
set(ANDROID_PORT_RUBY_LIBRARY "${ANDROID_PORT_RUBY_ABI_ROOT}/libruby-static.a")
set(ANDROID_PORT_RUBY_EXTENSIONS_LIBRARY "${ANDROID_PORT_RUBY_ABI_ROOT}/libruby-extensions.a")
set(ANDROID_PORT_RUBY_MANIFEST "${ANDROID_PORT_RUBY_ABI_ROOT}/build-manifest.json")
set(ANDROID_PORT_RUBY_INCLUDE "${ANDROID_PORT_RUBY_ABI_ROOT}/include")
foreach(required_ruby_file
    "${ANDROID_PORT_RUBY_LIBRARY}"
    "${ANDROID_PORT_RUBY_EXTENSIONS_LIBRARY}"
    "${ANDROID_PORT_RUBY_MANIFEST}"
    "${ANDROID_PORT_RUBY_ABI_ROOT}/COPYING"
    "${ANDROID_PORT_RUBY_INCLUDE}/ruby.h"
    "${ANDROID_PORT_RUBY_INCLUDE}/ruby/config.h")
    if(NOT EXISTS "${required_ruby_file}")
        message(FATAL_ERROR
            "Verified Ruby Android staging is incomplete: ${required_ruby_file}. "
            "Run tools/build_ruby_android.py and tools/verify_ruby_android.py in a POSIX environment.")
    endif()
endforeach()

file(READ "${ANDROID_PORT_RUBY_MANIFEST}" ANDROID_PORT_RUBY_MANIFEST_JSON)
string(JSON ANDROID_PORT_RUBY_COMPONENT GET "${ANDROID_PORT_RUBY_MANIFEST_JSON}" component)
string(JSON ANDROID_PORT_RUBY_REVISION GET "${ANDROID_PORT_RUBY_MANIFEST_JSON}" revision)
string(JSON ANDROID_PORT_RUBY_MANIFEST_ABI GET "${ANDROID_PORT_RUBY_MANIFEST_JSON}" abi)
string(JSON ANDROID_PORT_RUBY_NDK GET "${ANDROID_PORT_RUBY_MANIFEST_JSON}" ndkRevision)
string(JSON ANDROID_PORT_RUBY_API GET "${ANDROID_PORT_RUBY_MANIFEST_JSON}" api)
string(JSON ANDROID_PORT_RUBY_LIBRARY_NAME GET "${ANDROID_PORT_RUBY_MANIFEST_JSON}" library)
string(JSON ANDROID_PORT_RUBY_EXTENSIONS_LIBRARY_NAME GET "${ANDROID_PORT_RUBY_MANIFEST_JSON}" extensionsLibrary)
string(JSON ANDROID_PORT_RUBY_HEADERS_ROOT GET "${ANDROID_PORT_RUBY_MANIFEST_JSON}" headersRoot)
string(JSON ANDROID_PORT_RUBY_EXPECTED_SHA256 GET "${ANDROID_PORT_RUBY_MANIFEST_JSON}" sha256)
string(JSON ANDROID_PORT_RUBY_EXTENSIONS_EXPECTED_SHA256 GET "${ANDROID_PORT_RUBY_MANIFEST_JSON}" extensionsSha256)
if(NOT ANDROID_PORT_RUBY_COMPONENT STREQUAL "Ruby MRI" OR
   NOT ANDROID_PORT_RUBY_REVISION STREQUAL "0a3704f218f0aec7f92f3a46a2293175b0a7d2b3" OR
   NOT ANDROID_PORT_RUBY_MANIFEST_ABI STREQUAL "${ANDROID_ABI}" OR
   NOT ANDROID_PORT_RUBY_NDK STREQUAL "28.2.13676358" OR
   NOT ANDROID_PORT_RUBY_API EQUAL 29 OR
   NOT ANDROID_PORT_RUBY_LIBRARY_NAME STREQUAL "libruby-static.a" OR
   NOT ANDROID_PORT_RUBY_EXTENSIONS_LIBRARY_NAME STREQUAL "libruby-extensions.a" OR
   NOT ANDROID_PORT_RUBY_HEADERS_ROOT STREQUAL "include")
    message(FATAL_ERROR "Ruby Android staging provenance does not match the pinned build contract")
endif()
file(SHA256 "${ANDROID_PORT_RUBY_LIBRARY}" ANDROID_PORT_RUBY_ACTUAL_SHA256)
if(NOT ANDROID_PORT_RUBY_ACTUAL_SHA256 STREQUAL ANDROID_PORT_RUBY_EXPECTED_SHA256)
    message(FATAL_ERROR "Ruby Android static archive SHA-256 does not match its build manifest")
endif()
file(SHA256 "${ANDROID_PORT_RUBY_EXTENSIONS_LIBRARY}" ANDROID_PORT_RUBY_EXTENSIONS_ACTUAL_SHA256)
if(NOT ANDROID_PORT_RUBY_EXTENSIONS_ACTUAL_SHA256 STREQUAL ANDROID_PORT_RUBY_EXTENSIONS_EXPECTED_SHA256)
    message(FATAL_ERROR "Ruby Android static-extension archive SHA-256 does not match its build manifest")
endif()
add_library(ruby_mri STATIC IMPORTED GLOBAL)
set_target_properties(ruby_mri PROPERTIES
    IMPORTED_LOCATION "${ANDROID_PORT_RUBY_LIBRARY}"
    INTERFACE_INCLUDE_DIRECTORIES "${ANDROID_PORT_RUBY_INCLUDE}"
    INTERFACE_SYSTEM_INCLUDE_DIRECTORIES "${ANDROID_PORT_RUBY_INCLUDE}")

set(ANDROID_PORT_LIBICONV_ABI_ROOT "${ANDROID_PORT_LIBICONV_STAGE_ROOT}/${ANDROID_ABI}")
set(ANDROID_PORT_LIBICONV_LIBRARY "${ANDROID_PORT_LIBICONV_ABI_ROOT}/libiconv.a")
set(ANDROID_PORT_LIBCHARSET_LIBRARY "${ANDROID_PORT_LIBICONV_ABI_ROOT}/libcharset.a")
set(ANDROID_PORT_LIBICONV_MANIFEST "${ANDROID_PORT_LIBICONV_ABI_ROOT}/build-manifest.json")
set(ANDROID_PORT_LIBICONV_INCLUDE "${ANDROID_PORT_LIBICONV_ABI_ROOT}/include")
foreach(required_libiconv_file
    "${ANDROID_PORT_LIBICONV_LIBRARY}"
    "${ANDROID_PORT_LIBCHARSET_LIBRARY}"
    "${ANDROID_PORT_LIBICONV_MANIFEST}"
    "${ANDROID_PORT_LIBICONV_ABI_ROOT}/COPYING.LIB"
    "${ANDROID_PORT_LIBICONV_INCLUDE}/iconv.h"
    "${ANDROID_PORT_LIBICONV_INCLUDE}/libcharset.h"
    "${ANDROID_PORT_LIBICONV_INCLUDE}/localcharset.h")
    if(NOT EXISTS "${required_libiconv_file}")
        message(FATAL_ERROR
            "Verified GNU libiconv Android staging is incomplete: ${required_libiconv_file}. "
            "Run tools/build_libiconv_android.py and tools/verify_libiconv_android.py in a POSIX environment.")
    endif()
endforeach()

file(READ "${ANDROID_PORT_LIBICONV_MANIFEST}" ANDROID_PORT_LIBICONV_MANIFEST_JSON)
string(JSON ANDROID_PORT_LIBICONV_COMPONENT GET "${ANDROID_PORT_LIBICONV_MANIFEST_JSON}" component)
string(JSON ANDROID_PORT_LIBICONV_REVISION GET "${ANDROID_PORT_LIBICONV_MANIFEST_JSON}" revision)
string(JSON ANDROID_PORT_GNULIB_REVISION GET "${ANDROID_PORT_LIBICONV_MANIFEST_JSON}" gnulibRevision)
string(JSON ANDROID_PORT_LIBICONV_MANIFEST_ABI GET "${ANDROID_PORT_LIBICONV_MANIFEST_JSON}" abi)
string(JSON ANDROID_PORT_LIBICONV_NDK GET "${ANDROID_PORT_LIBICONV_MANIFEST_JSON}" ndkRevision)
string(JSON ANDROID_PORT_LIBICONV_API GET "${ANDROID_PORT_LIBICONV_MANIFEST_JSON}" api)
string(JSON ANDROID_PORT_LIBICONV_HEADERS_ROOT GET "${ANDROID_PORT_LIBICONV_MANIFEST_JSON}" headersRoot)
string(JSON ANDROID_PORT_LIBICONV_EXPECTED_SHA256 GET "${ANDROID_PORT_LIBICONV_MANIFEST_JSON}" libraries "libiconv.a")
string(JSON ANDROID_PORT_LIBCHARSET_EXPECTED_SHA256 GET "${ANDROID_PORT_LIBICONV_MANIFEST_JSON}" libraries "libcharset.a")
string(JSON ANDROID_PORT_ICONV_H_EXPECTED_SHA256 GET "${ANDROID_PORT_LIBICONV_MANIFEST_JSON}" headers "iconv.h")
string(JSON ANDROID_PORT_LIBCHARSET_H_EXPECTED_SHA256 GET "${ANDROID_PORT_LIBICONV_MANIFEST_JSON}" headers "libcharset.h")
string(JSON ANDROID_PORT_LOCALCHARSET_H_EXPECTED_SHA256 GET "${ANDROID_PORT_LIBICONV_MANIFEST_JSON}" headers "localcharset.h")
if(NOT ANDROID_PORT_LIBICONV_COMPONENT STREQUAL "GNU libiconv" OR
   NOT ANDROID_PORT_LIBICONV_REVISION STREQUAL "a8850dc314a906b7bbe49a7c60424c7b10f57236" OR
   NOT ANDROID_PORT_GNULIB_REVISION STREQUAL "e58caabb1f4aa9fde7cce13704f994e5848c1883" OR
   NOT ANDROID_PORT_LIBICONV_MANIFEST_ABI STREQUAL "${ANDROID_ABI}" OR
   NOT ANDROID_PORT_LIBICONV_NDK STREQUAL "28.2.13676358" OR
   NOT ANDROID_PORT_LIBICONV_API EQUAL 29 OR
   NOT ANDROID_PORT_LIBICONV_HEADERS_ROOT STREQUAL "include")
    message(FATAL_ERROR "GNU libiconv Android staging provenance does not match the pinned build contract")
endif()
foreach(libiconv_digest_pair
    "${ANDROID_PORT_LIBICONV_LIBRARY}|${ANDROID_PORT_LIBICONV_EXPECTED_SHA256}"
    "${ANDROID_PORT_LIBCHARSET_LIBRARY}|${ANDROID_PORT_LIBCHARSET_EXPECTED_SHA256}"
    "${ANDROID_PORT_LIBICONV_INCLUDE}/iconv.h|${ANDROID_PORT_ICONV_H_EXPECTED_SHA256}"
    "${ANDROID_PORT_LIBICONV_INCLUDE}/libcharset.h|${ANDROID_PORT_LIBCHARSET_H_EXPECTED_SHA256}"
    "${ANDROID_PORT_LIBICONV_INCLUDE}/localcharset.h|${ANDROID_PORT_LOCALCHARSET_H_EXPECTED_SHA256}")
    string(REPLACE "|" ";" libiconv_digest_parts "${libiconv_digest_pair}")
    list(GET libiconv_digest_parts 0 libiconv_digest_path)
    list(GET libiconv_digest_parts 1 libiconv_digest_expected)
    file(SHA256 "${libiconv_digest_path}" libiconv_digest_actual)
    if(NOT libiconv_digest_actual STREQUAL libiconv_digest_expected)
        message(FATAL_ERROR "GNU libiconv staged file SHA-256 mismatch: ${libiconv_digest_path}")
    endif()
endforeach()
add_library(libiconv_static STATIC IMPORTED GLOBAL)
set_target_properties(libiconv_static PROPERTIES
    IMPORTED_LOCATION "${ANDROID_PORT_LIBICONV_LIBRARY}"
    INTERFACE_INCLUDE_DIRECTORIES "${ANDROID_PORT_LIBICONV_INCLUDE}"
    INTERFACE_SYSTEM_INCLUDE_DIRECTORIES "${ANDROID_PORT_LIBICONV_INCLUDE}")
add_library(libcharset_static STATIC IMPORTED GLOBAL)
set_target_properties(libcharset_static PROPERTIES
    IMPORTED_LOCATION "${ANDROID_PORT_LIBCHARSET_LIBRARY}"
    INTERFACE_INCLUDE_DIRECTORIES "${ANDROID_PORT_LIBICONV_INCLUDE}"
    INTERFACE_SYSTEM_INCLUDE_DIRECTORIES "${ANDROID_PORT_LIBICONV_INCLUDE}")

foreach(required_file
    "${ANDROID_PORT_SDL2_SOURCE_DIR}/CMakeLists.txt"
    "${ANDROID_PORT_SDL2_SOURCE_DIR}/LICENSE.txt"
    "${ANDROID_PORT_SDL2_IMAGE_SOURCE_DIR}/CMakeLists.txt"
    "${ANDROID_PORT_SDL2_IMAGE_SOURCE_DIR}/LICENSE.txt"
    "${ANDROID_PORT_PHYSFS_SOURCE_DIR}/CMakeLists.txt"
    "${ANDROID_PORT_PHYSFS_SOURCE_DIR}/LICENSE.txt"
    "${ANDROID_PORT_FREETYPE_SOURCE_DIR}/CMakeLists.txt"
    "${ANDROID_PORT_FREETYPE_SOURCE_DIR}/LICENSE.TXT"
    "${ANDROID_PORT_HARFBUZZ_SOURCE_DIR}/CMakeLists.txt"
    "${ANDROID_PORT_HARFBUZZ_SOURCE_DIR}/COPYING"
    "${ANDROID_PORT_SDL2_TTF_SOURCE_DIR}/SDL_ttf.c"
    "${ANDROID_PORT_SDL2_TTF_SOURCE_DIR}/SDL_ttf.h"
    "${ANDROID_PORT_SDL2_TTF_SOURCE_DIR}/LICENSE.txt"
    "${ANDROID_PORT_OGG_SOURCE_DIR}/CMakeLists.txt"
    "${ANDROID_PORT_OGG_SOURCE_DIR}/COPYING"
    "${ANDROID_PORT_VORBIS_SOURCE_DIR}/CMakeLists.txt"
    "${ANDROID_PORT_VORBIS_SOURCE_DIR}/COPYING"
    "${ANDROID_PORT_THEORA_SOURCE_DIR}/lib/decode.c"
    "${ANDROID_PORT_THEORA_SOURCE_DIR}/include/theora/theoradec.h"
    "${ANDROID_PORT_THEORA_SOURCE_DIR}/COPYING"
    "${ANDROID_PORT_SDL_SOUND_SOURCE_DIR}/CMakeLists.txt"
    "${ANDROID_PORT_SDL_SOUND_SOURCE_DIR}/LICENSE.txt"
    "${ANDROID_PORT_OPENAL_SOURCE_DIR}/CMakeLists.txt"
    "${ANDROID_PORT_OPENAL_SOURCE_DIR}/COPYING"
    "${ANDROID_PORT_PIXMAN_SOURCE_DIR}/meson.build"
    "${ANDROID_PORT_PIXMAN_SOURCE_DIR}/COPYING"
    "${ANDROID_PORT_UCHARDET_SOURCE_DIR}/CMakeLists.txt"
    "${ANDROID_PORT_UCHARDET_SOURCE_DIR}/COPYING"
    "${ANDROID_PORT_LIBICONV_SOURCE_DIR}/configure.ac"
    "${ANDROID_PORT_LIBICONV_SOURCE_DIR}/COPYING.LIB"
    "${ANDROID_PORT_GNULIB_SOURCE_DIR}/gnulib-tool"
    "${ANDROID_PORT_GNULIB_SOURCE_DIR}/COPYING"
    "${ANDROID_PORT_MKXP_ENGINE_SOURCE_DIR}/meson.build"
    "${ANDROID_PORT_MKXP_ENGINE_SOURCE_DIR}/src/main.cpp"
    "${ANDROID_PORT_MKXP_ENGINE_SOURCE_DIR}/binding/binding-mri.cpp"
    "${ANDROID_PORT_MKXP_ENGINE_SOURCE_DIR}/COPYING")
    if(NOT EXISTS "${required_file}")
        message(FATAL_ERROR
            "Required pinned dependency source is absent: ${required_file}. "
            "Acquire it with tools/acquire_mkxp_sources.py; prebuilts are not accepted.")
    endif()
endforeach()

set(SDL_SHARED OFF CACHE BOOL "" FORCE)
set(SDL_STATIC ON CACHE BOOL "" FORCE)
set(SDL_STATIC_PIC ON CACHE BOOL "" FORCE)
set(SDL_TEST OFF CACHE BOOL "" FORCE)
set(SDL_TESTS OFF CACHE BOOL "" FORCE)
set(SDL_INSTALL OFF CACHE BOOL "" FORCE)
set(SDL2_DISABLE_INSTALL ON CACHE BOOL "" FORCE)
set(SDL2_DISABLE_UNINSTALL ON CACHE BOOL "" FORCE)
add_subdirectory("${ANDROID_PORT_SDL2_SOURCE_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/third_party/SDL2" EXCLUDE_FROM_ALL)

# MKXP initializes PNG and JPEG unconditionally and also consumes animated GIF.
# SDL2_image's pinned STB/miniz/tinyjpeg path supplies exactly that source-only
# subset without pulling unreviewed AVIF/JXL/TIFF/WebP dependency graphs.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_INSTALL OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_DEPS_SHARED OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_VENDORED OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_STRICT ON CACHE BOOL "" FORCE)
set(SDL2IMAGE_SAMPLES OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_TESTS OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_BACKEND_STB ON CACHE BOOL "" FORCE)
set(SDL2IMAGE_BACKEND_WIC OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_BACKEND_IMAGEIO OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_AVIF OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_BMP OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_GIF ON CACHE BOOL "" FORCE)
set(SDL2IMAGE_JPG ON CACHE BOOL "" FORCE)
set(SDL2IMAGE_JXL OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_LBM OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_PCX OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_PNG ON CACHE BOOL "" FORCE)
set(SDL2IMAGE_PNM OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_QOI OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_SVG OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_TGA OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_TIF OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_WEBP OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_XCF OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_XPM OFF CACHE BOOL "" FORCE)
set(SDL2IMAGE_XV OFF CACHE BOOL "" FORCE)
add_subdirectory("${ANDROID_PORT_SDL2_IMAGE_SOURCE_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/third_party/SDL2_image" EXCLUDE_FROM_ALL)

set(PHYSFS_BUILD_SHARED OFF CACHE BOOL "" FORCE)
set(PHYSFS_BUILD_STATIC ON CACHE BOOL "" FORCE)
set(PHYSFS_BUILD_TEST OFF CACHE BOOL "" FORCE)
set(PHYSFS_BUILD_DOCS OFF CACHE BOOL "" FORCE)
set(PHYSFS_DISABLE_INSTALL ON CACHE BOOL "" FORCE)
add_subdirectory("${ANDROID_PORT_PHYSFS_SOURCE_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/third_party/PhysicsFS" EXCLUDE_FROM_ALL)

# Pixman currently ships Meson only. Mirror its generic source list and generated
# feature contract, deliberately omitting optional architecture assembly paths.
set(PIXMAN_SOURCE_DIR "${ANDROID_PORT_PIXMAN_SOURCE_DIR}/pixman")
set(PIXMAN_GENERATED_DIR "${CMAKE_CURRENT_BINARY_DIR}/third_party/pixman-generated")
file(MAKE_DIRECTORY "${PIXMAN_GENERATED_DIR}")
set(PIXMAN_VERSION_MAJOR 0)
set(PIXMAN_VERSION_MINOR 46)
set(PIXMAN_VERSION_MICRO 4)
configure_file(
    "${PIXMAN_SOURCE_DIR}/pixman-version.h.in"
    "${PIXMAN_GENERATED_DIR}/pixman-version.h"
    @ONLY)
configure_file(
    "${CMAKE_CURRENT_SOURCE_DIR}/cmake/pixman-config.h"
    "${PIXMAN_GENERATED_DIR}/pixman-config.h"
    COPYONLY)
set(PIXMAN_GENERIC_SOURCES
    pixman.c pixman-access.c pixman-access-accessors.c pixman-arm.c
    pixman-bits-image.c pixman-combine32.c pixman-combine-float.c
    pixman-conical-gradient.c pixman-edge.c pixman-edge-accessors.c
    pixman-fast-path.c pixman-filter.c pixman-glyph.c pixman-general.c
    pixman-gradient-walker.c pixman-image.c pixman-implementation.c
    pixman-linear-gradient.c pixman-matrix.c pixman-mips.c pixman-noop.c
    pixman-ppc.c pixman-radial-gradient.c pixman-region16.c
    pixman-region32.c pixman-region64f.c pixman-riscv.c pixman-solid-fill.c
    pixman-timer.c pixman-trap.c pixman-utils.c pixman-x86.c)
list(TRANSFORM PIXMAN_GENERIC_SOURCES PREPEND "${PIXMAN_SOURCE_DIR}/")
add_library(pixman_android STATIC ${PIXMAN_GENERIC_SOURCES})
target_compile_definitions(pixman_android PRIVATE HAVE_CONFIG_H)
target_include_directories(pixman_android PUBLIC "${PIXMAN_SOURCE_DIR}" "${PIXMAN_GENERATED_DIR}")
target_link_libraries(pixman_android PRIVATE m)

set(BUILD_BINARY OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(CHECK_SSE2 OFF CACHE BOOL "" FORCE)
set(PACKAGE_NAME uchardet)
set(UCHARDET_VERSION 0.0.8)
set(UCHARDET_VERSION_MAJOR 0)
add_subdirectory(
    "${ANDROID_PORT_UCHARDET_SOURCE_DIR}/src"
    "${CMAKE_CURRENT_BINARY_DIR}/third_party/uchardet"
    EXCLUDE_FROM_ALL)

# mkxp-z requires SDL2_ttf and FreeType directly; HarfBuzz is the next layer
# used by SDL2_ttf for shaping. Build the cycle-safe order FreeType (without
# HarfBuzz) -> HarfBuzz (with FreeType helpers) -> SDL2_ttf.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(SKIP_INSTALL_ALL ON CACHE BOOL "" FORCE)
set(FT_DISABLE_ZLIB ON CACHE BOOL "" FORCE)
set(FT_DISABLE_BZIP2 ON CACHE BOOL "" FORCE)
set(FT_DISABLE_PNG ON CACHE BOOL "" FORCE)
set(FT_DISABLE_BROTLI ON CACHE BOOL "" FORCE)
set(FT_DISABLE_HARFBUZZ ON CACHE BOOL "" FORCE)
set(FT_REQUIRE_HARFBUZZ OFF CACHE BOOL "" FORCE)
add_subdirectory("${ANDROID_PORT_FREETYPE_SOURCE_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/third_party/FreeType" EXCLUDE_FROM_ALL)

set(HB_BUILD_UTILS OFF CACHE BOOL "" FORCE)
set(HB_BUILD_SUBSET OFF CACHE BOOL "" FORCE)
set(HB_HAVE_FREETYPE ON CACHE BOOL "" FORCE)
set(HB_HAVE_CAIRO OFF CACHE BOOL "" FORCE)
set(HB_HAVE_GLIB OFF CACHE BOOL "" FORCE)
set(HB_HAVE_GOBJECT OFF CACHE BOOL "" FORCE)
set(HB_HAVE_ICU OFF CACHE BOOL "" FORCE)
set(HB_HAVE_GRAPHITE2 OFF CACHE BOOL "" FORCE)
add_subdirectory("${ANDROID_PORT_HARFBUZZ_SOURCE_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/third_party/HarfBuzz" EXCLUDE_FROM_ALL)
if(NOT TARGET harfbuzz::harfbuzz)
    add_library(harfbuzz::harfbuzz ALIAS harfbuzz)
endif()
if(NOT TARGET Freetype::Freetype)
    add_library(Freetype::Freetype ALIAS freetype)
endif()

add_library(SDL2_ttf STATIC
    "${ANDROID_PORT_SDL2_TTF_SOURCE_DIR}/SDL_ttf.c"
    "${ANDROID_PORT_SDL2_TTF_SOURCE_DIR}/SDL_ttf.h")
target_include_directories(SDL2_ttf PUBLIC "${ANDROID_PORT_SDL2_TTF_SOURCE_DIR}")
target_compile_definitions(SDL2_ttf PRIVATE
    BUILD_SDL
    TTF_USE_HARFBUZZ=1
    SDL_BUILD_MAJOR_VERSION=2
    SDL_BUILD_MINOR_VERSION=24
    SDL_BUILD_MICRO_VERSION=0)
target_link_libraries(SDL2_ttf PRIVATE SDL2::SDL2-static Freetype::Freetype harfbuzz::harfbuzz)
add_library(SDL2_ttf::SDL2_ttf-static ALIAS SDL2_ttf)

# Actual mkxp-z graph: Ogg is the container base; Vorbis/Vorbisfile and Theora
# consume it; SDL_sound is a separate decoder facade; OpenAL Soft is the output
# API. Keep OpenAL replaceable as a shared LGPL library, while permissively
# licensed codecs are PIC static archives. HTTPS/OpenSSL is not part of this graph.
set(INSTALL_DOCS OFF CACHE BOOL "" FORCE)
set(INSTALL_PKG_CONFIG_MODULE OFF CACHE BOOL "" FORCE)
set(INSTALL_CMAKE_PACKAGE_MODULE OFF CACHE BOOL "" FORCE)
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
add_subdirectory("${ANDROID_PORT_OGG_SOURCE_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/third_party/Ogg" EXCLUDE_FROM_ALL)

set(VORBIS_COMMON_SOURCES
    mdct.c smallft.c block.c envelope.c window.c lsp.c lpc.c analysis.c synthesis.c
    psy.c info.c floor1.c floor0.c res0.c mapping0.c registry.c codebook.c sharedbook.c
    lookup.c bitrate.c)
list(TRANSFORM VORBIS_COMMON_SOURCES PREPEND "${ANDROID_PORT_VORBIS_SOURCE_DIR}/lib/")
add_library(vorbis_audio STATIC ${VORBIS_COMMON_SOURCES})
target_include_directories(vorbis_audio PUBLIC "${ANDROID_PORT_VORBIS_SOURCE_DIR}/include")
target_include_directories(vorbis_audio PRIVATE "${ANDROID_PORT_VORBIS_SOURCE_DIR}/lib")
target_link_libraries(vorbis_audio PUBLIC Ogg::ogg PRIVATE m)
add_library(vorbisfile_audio STATIC "${ANDROID_PORT_VORBIS_SOURCE_DIR}/lib/vorbisfile.c")
target_include_directories(vorbisfile_audio PUBLIC "${ANDROID_PORT_VORBIS_SOURCE_DIR}/include")
target_link_libraries(vorbisfile_audio PUBLIC vorbis_audio Ogg::ogg)

set(THEORA_DECODER_SOURCES
    apiwrapper.c bitpack.c decapiwrapper.c decinfo.c decode.c dequant.c fragment.c
    huffdec.c idct.c info.c internal.c quant.c state.c)
list(TRANSFORM THEORA_DECODER_SOURCES PREPEND "${ANDROID_PORT_THEORA_SOURCE_DIR}/lib/")
add_library(theoradec_audio STATIC ${THEORA_DECODER_SOURCES})
target_include_directories(theoradec_audio PUBLIC "${ANDROID_PORT_THEORA_SOURCE_DIR}/include")
target_include_directories(theoradec_audio PRIVATE "${ANDROID_PORT_THEORA_SOURCE_DIR}/lib")
target_link_libraries(theoradec_audio PUBLIC Ogg::ogg)

set(SDLSOUND_BUILD_STATIC ON CACHE BOOL "" FORCE)
set(SDLSOUND_BUILD_SHARED OFF CACHE BOOL "" FORCE)
set(SDLSOUND_BUILD_TEST OFF CACHE BOOL "" FORCE)
set(SDLSOUND_BUILD_DOCS OFF CACHE BOOL "" FORCE)
set(SDLSOUND_DECODER_WAV ON CACHE BOOL "" FORCE)
set(SDLSOUND_DECODER_VORBIS ON CACHE BOOL "" FORCE)
set(SDLSOUND_DECODER_AIFF OFF CACHE BOOL "" FORCE)
set(SDLSOUND_DECODER_AU OFF CACHE BOOL "" FORCE)
set(SDLSOUND_DECODER_VOC OFF CACHE BOOL "" FORCE)
set(SDLSOUND_DECODER_FLAC OFF CACHE BOOL "" FORCE)
set(SDLSOUND_DECODER_RAW OFF CACHE BOOL "" FORCE)
set(SDLSOUND_DECODER_SHN OFF CACHE BOOL "" FORCE)
set(SDLSOUND_DECODER_MODPLUG OFF CACHE BOOL "" FORCE)
set(SDLSOUND_DECODER_MP3 OFF CACHE BOOL "" FORCE)
set(SDLSOUND_DECODER_MIDI OFF CACHE BOOL "" FORCE)
# SDL_sound 2.0.4 unconditionally uses find_package(SDL2). Point that lookup at
# a checked-in build-tree package bridge backed by the existing static target.
set(SDL2_DIR "${CMAKE_CURRENT_SOURCE_DIR}/cmake" CACHE PATH "Local SDL2 target package bridge" FORCE)
add_subdirectory("${ANDROID_PORT_SDL_SOUND_SOURCE_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/third_party/SDL_sound" EXCLUDE_FROM_ALL)

set(LIBTYPE SHARED CACHE STRING "" FORCE)
set(ALSOFT_UTILS OFF CACHE BOOL "" FORCE)
set(ALSOFT_EXAMPLES OFF CACHE BOOL "" FORCE)
set(ALSOFT_TESTS OFF CACHE BOOL "" FORCE)
set(ALSOFT_INSTALL OFF CACHE BOOL "" FORCE)
set(ALSOFT_DLOPEN OFF CACHE BOOL "" FORCE)
set(ALSOFT_EAX OFF CACHE BOOL "" FORCE)
set(ALSOFT_EMBED_HRTF_DATA OFF CACHE BOOL "" FORCE)
set(ALSOFT_BACKEND_OBOE OFF CACHE BOOL "" FORCE)
set(ALSOFT_BACKEND_OPENSL ON CACHE BOOL "" FORCE)
set(ALSOFT_REQUIRE_OPENSL ON CACHE BOOL "" FORCE)
set(ALSOFT_BACKEND_WAVE OFF CACHE BOOL "" FORCE)
add_subdirectory("${ANDROID_PORT_OPENAL_SOURCE_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/third_party/OpenAL" EXCLUDE_FROM_ALL)

include("${CMAKE_CURRENT_SOURCE_DIR}/cmake/mkxp-z.cmake")

add_library(mkxp_engine_adapter STATIC
    mkxp_engine_adapter.cpp
    native_dependency_probe.cpp
    native_ruby_probe.cpp
    native_sdl_android_probe.cpp
)
target_include_directories(mkxp_engine_adapter PUBLIC "${CMAKE_CURRENT_SOURCE_DIR}")
target_link_libraries(mkxp_engine_adapter PRIVATE
    mkxpz_engine
    SDL2::SDL2-static
    SDL2_image
    physfs-static
    SDL2_ttf::SDL2_ttf-static
    Freetype::Freetype
    harfbuzz::harfbuzz
    Ogg::ogg
    vorbis_audio
    vorbisfile_audio
    theoradec_audio
    SDL2_sound::SDL2_sound-static
    OpenAL
    ruby_mri
    pixman_android
    libuchardet
    libiconv_static
    libcharset_static
    dl
    m)
target_compile_options(mkxp_engine_adapter PRIVATE -Wall -Wextra -Werror)
target_compile_definitions(mkxp_engine_adapter PRIVATE ANDROID_PORT_MKXP_ENGINE_LINKED)

add_library(mkxp_runtime SHARED
    mkxp_runtime_jni.cpp
    sdl_runtime_entry.cpp
)
target_link_libraries(mkxp_runtime PRIVATE
    "-Wl,--whole-archive"
    "${ANDROID_PORT_RUBY_EXTENSIONS_LIBRARY}"
    "-Wl,--no-whole-archive"
    mkxp_engine_adapter
    SDL2-static
    physfs-static)

target_compile_definitions(mkxp_runtime PRIVATE
    MKXP_RUNTIME_VERSION="${MKXP_RUNTIME_VERSION}"
)

target_compile_options(mkxp_runtime PRIVATE
    -Wall
    -Wextra
    -Werror
    -fvisibility=hidden
)

target_link_options(mkxp_runtime PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
)

