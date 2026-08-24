# Pinned mkxp-z 2.4.2 source target for the Android runtime. Upstream ships a
# Meson executable, so this file mirrors its reviewed source/dependency graph
# without modifying the ignored upstream checkout.

set(ANDROID_PORT_MKXP_EMBED_SCRIPT
    "${CMAKE_CURRENT_SOURCE_DIR}/cmake/embed-mkxp-file.cmake")
if(NOT EXISTS "${ANDROID_PORT_MKXP_EMBED_SCRIPT}")
    message(FATAL_ERROR "mkxp-z asset generator is missing: ${ANDROID_PORT_MKXP_EMBED_SCRIPT}")
endif()

set(ANDROID_PORT_MKXP_GENERATED_ROOT "${CMAKE_CURRENT_BINARY_DIR}/generated/mkxp-z")
set(ANDROID_PORT_MKXP_GENERATED_HEADERS)

function(android_port_embed_mkxp_file input_path output_directory symbol_name)
    get_filename_component(input_name "${input_path}" NAME)
    set(output_path "${ANDROID_PORT_MKXP_GENERATED_ROOT}/${output_directory}/${input_name}.xxd")
    add_custom_command(
        OUTPUT "${output_path}"
        COMMAND "${CMAKE_COMMAND}"
            "-DINPUT=${input_path}"
            "-DOUTPUT=${output_path}"
            "-DSYMBOL=${symbol_name}"
            -P "${ANDROID_PORT_MKXP_EMBED_SCRIPT}"
        DEPENDS "${input_path}" "${ANDROID_PORT_MKXP_EMBED_SCRIPT}"
        VERBATIM)
    set(ANDROID_PORT_MKXP_GENERATED_HEADERS
        ${ANDROID_PORT_MKXP_GENERATED_HEADERS} "${output_path}" PARENT_SCOPE)
endfunction()

android_port_embed_mkxp_file(
    "${ANDROID_PORT_MKXP_ENGINE_SOURCE_DIR}/assets/icon.png" assets ___assets_icon_png)
android_port_embed_mkxp_file(
    "${ANDROID_PORT_MKXP_ENGINE_SOURCE_DIR}/assets/gamecontrollerdb.txt" assets
    ___assets_gamecontrollerdb_txt)
android_port_embed_mkxp_file(
    "${ANDROID_PORT_MKXP_ENGINE_SOURCE_DIR}/assets/liberation.ttf" assets
    ___assets_liberation_ttf)

set(ANDROID_PORT_MKXP_SHADER_FILES
    common.h
    transSimple.frag
    trans.frag
    hue.frag
    sprite.frag
    plane.frag
    gray.frag
    bitmapBlit.frag
    flatColor.frag
    simple.frag
    simpleColor.frag
    simpleAlpha.frag
    simpleAlphaUni.frag
    tilemap.frag
    flashMap.frag
    bicubic.frag
    lanczos3.frag
    minimal.vert
    simple.vert
    simpleColor.vert
    sprite.vert
    tilemap.vert
    tilemapvx.vert
    blur.frag
    blurH.vert
    blurV.vert
    simpleMatrix.vert
    kglInvert.frag
    kglCompressAlpha.frag
    kglSubtract.frag
    kglShadowH.frag
    kglShadowV.frag)
foreach(shader_name IN LISTS ANDROID_PORT_MKXP_SHADER_FILES)
    string(REPLACE "." "_" shader_symbol "${shader_name}")
    android_port_embed_mkxp_file(
        "${ANDROID_PORT_MKXP_ENGINE_SOURCE_DIR}/shader/${shader_name}"
        shader
        "___shader_${shader_symbol}")
endforeach()

set(ANDROID_PORT_MKXP_SOURCE_ROOT "${ANDROID_PORT_MKXP_ENGINE_SOURCE_DIR}/src")
set(ANDROID_PORT_MKXP_BINDING_ROOT "${ANDROID_PORT_MKXP_ENGINE_SOURCE_DIR}/binding")
set(ANDROID_PORT_MKXP_CONFIG_SOURCE "${CMAKE_CURRENT_BINARY_DIR}/generated/mkxp-z/config.cpp")
add_custom_command(
    OUTPUT "${ANDROID_PORT_MKXP_CONFIG_SOURCE}"
    COMMAND "${CMAKE_COMMAND}"
        "-DINPUT=${ANDROID_PORT_MKXP_SOURCE_ROOT}/config.cpp"
        "-DOUTPUT=${ANDROID_PORT_MKXP_CONFIG_SOURCE}"
        -P "${CMAKE_CURRENT_SOURCE_DIR}/cmake/patch-mkxp-config.cmake"
    DEPENDS
        "${ANDROID_PORT_MKXP_SOURCE_ROOT}/config.cpp"
        "${CMAKE_CURRENT_SOURCE_DIR}/cmake/patch-mkxp-config.cmake"
    VERBATIM)
set(ANDROID_PORT_MKXP_BINDING_MRI_SOURCE "${CMAKE_CURRENT_BINARY_DIR}/generated/mkxp-z/binding-mri.cpp")
add_custom_command(
    OUTPUT "${ANDROID_PORT_MKXP_BINDING_MRI_SOURCE}"
    COMMAND "${CMAKE_COMMAND}"
        "-DINPUT=${ANDROID_PORT_MKXP_BINDING_ROOT}/binding-mri.cpp"
        "-DOUTPUT=${ANDROID_PORT_MKXP_BINDING_MRI_SOURCE}"
        -P "${CMAKE_CURRENT_SOURCE_DIR}/cmake/patch-mkxp-binding-mri.cmake"
    DEPENDS
        "${ANDROID_PORT_MKXP_BINDING_ROOT}/binding-mri.cpp"
        "${CMAKE_CURRENT_SOURCE_DIR}/cmake/patch-mkxp-binding-mri.cmake"
    VERBATIM)
set(ANDROID_PORT_MKXP_SOURCES
    ${ANDROID_PORT_MKXP_GENERATED_HEADERS}
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/main.cpp"
    "${ANDROID_PORT_MKXP_CONFIG_SOURCE}"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/eventthread.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/settingsmenu.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/sharedstate.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/audio/alstream.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/audio/audio.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/audio/audiostream.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/audio/fluid-fun.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/audio/midisource.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/audio/sdlsoundsource.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/audio/soundemitter.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/audio/vorbissource.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/theoraplay/theoraplay.c"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/crypto/rgssad.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/autotiles.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/autotilesvx.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/bitmap.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/font.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/graphics.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/plane.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/sprite.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/tilemap.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/tilemapvx.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/viewport.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/window.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/windowvx.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/libnsgif/libnsgif.c"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/libnsgif/lzw.c"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/gl/gl-debug.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/gl/gl-fun.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/gl/gl-meta.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/gl/glstate.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/gl/scene.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/gl/shader.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/gl/texpool.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/gl/tileatlas.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/gl/tileatlasvx.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/gl/tilequad.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/gl/vertex.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/util/iniconfig.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/util/win-consoleutils.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/etc/etc.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/etc/table.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/filesystem/filesystem.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/filesystem/filesystemImpl.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/input/input.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/input/keybindings.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/net/LUrlParser.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/net/net.cpp"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/system/systemImpl.cpp"
    "${ANDROID_PORT_MKXP_BINDING_MRI_SOURCE}"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/binding-util.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/table-binding.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/etc-binding.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/bitmap-binding.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/font-binding.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/graphics-binding.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/input-binding.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/sprite-binding.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/viewport-binding.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/plane-binding.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/window-binding.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/tilemap-binding.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/audio-binding.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/module_rpg.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/filesystem-binding.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/windowvx-binding.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/tilemapvx-binding.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/http-binding.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/miniffi-binding.cpp"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}/miniffi.cpp")

add_library(mkxpz_engine STATIC ${ANDROID_PORT_MKXP_SOURCES})
set_target_properties(mkxpz_engine PROPERTIES
    CXX_STANDARD 14
    CXX_STANDARD_REQUIRED ON
    CXX_EXTENSIONS OFF
    POSITION_INDEPENDENT_CODE ON)
target_include_directories(mkxpz_engine PRIVATE
    "${ANDROID_PORT_MKXP_ENGINE_SOURCE_DIR}"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/audio"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/crypto"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/gl"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/libnsgif"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/display/libnsgif/utils"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/etc"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/filesystem"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/filesystem/ghc"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/input"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/net"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/system"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/util"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/util/sigslot"
    "${ANDROID_PORT_MKXP_SOURCE_ROOT}/util/sigslot/adapter"
    "${ANDROID_PORT_MKXP_BINDING_ROOT}"
    "${ANDROID_PORT_MKXP_GENERATED_ROOT}/assets"
    "${ANDROID_PORT_MKXP_GENERATED_ROOT}/shader")
target_compile_definitions(mkxpz_engine PRIVATE
    AL_LIBTYPE_STATIC
    GLES2_HEADER
    HAVE_NANOSLEEP
    MKXPZ_ALCDEVICE=ALCdevice
    MKXPZ_BUILD_MESON
    MKXPZ_GIT_HASH="826929e"
    MKXPZ_INIT_GL_LATER
    MKXPZ_MINIFFI
    MKXPZ_VERSION="2.4.2"
    _TTF_Font=TTF_Font
    __LINUX__)
target_compile_options(mkxpz_engine PRIVATE
    -fdeclspec
    -Wno-delete-non-abstract-non-virtual-dtor
    -Wno-non-virtual-dtor
    -Wno-reorder
    -Wno-undefined-var-template
    -Wno-uninitialized
    -Wno-unknown-pragmas)
target_link_libraries(mkxpz_engine PRIVATE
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
    android
    log
    z
    dl
    m)
