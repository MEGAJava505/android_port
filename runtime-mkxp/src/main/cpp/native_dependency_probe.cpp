#include <SDL.h>
#include <SDL_image.h>
#include <SDL_ttf.h>
#include <ft2build.h>
#include FT_FREETYPE_H
#include <hb.h>
#include <ogg/ogg.h>
#include <vorbis/codec.h>
#include <vorbis/vorbisfile.h>
#include <theora/theoradec.h>
#include <SDL_sound.h>
#include <AL/al.h>
#include <AL/alc.h>
#include <physfs.h>
#include <pixman.h>
#include <uchardet.h>
#include <iconv.h>
#include <localcharset.h>

#include <cstdint>

namespace android_port::mkxp {

int RubyEmbeddingLinkAnchor() noexcept;
int SdlAndroidLifecycleLinkAnchor() noexcept;

struct NativeDependencyVersions {
    std::uint8_t sdl_major;
    std::uint8_t sdl_minor;
    std::uint8_t sdl_patch;
    std::uint8_t ttf_major;
    std::uint8_t ttf_minor;
    std::uint8_t ttf_patch;
    std::uint8_t freetype_major;
    std::uint8_t freetype_minor;
    std::uint8_t freetype_patch;
    std::uint8_t harfbuzz_major;
    std::uint8_t harfbuzz_minor;
    std::uint8_t harfbuzz_patch;
    std::uint8_t physfs_major;
    std::uint8_t physfs_minor;
    std::uint8_t physfs_patch;
};

[[maybe_unused]] NativeDependencyVersions LinkedDependencyVersions() noexcept {
    SDL_version sdl{};
    PHYSFS_Version physfs{};
    FT_Library freetype = nullptr;
    FT_Int freetype_major = 0;
    FT_Int freetype_minor = 0;
    FT_Int freetype_patch = 0;
    const SDL_version* ttf = TTF_Linked_Version();
    unsigned int harfbuzz_major = 0;
    unsigned int harfbuzz_minor = 0;
    unsigned int harfbuzz_patch = 0;
    hb_version(&harfbuzz_major, &harfbuzz_minor, &harfbuzz_patch);
    if (FT_Init_FreeType(&freetype) == 0) {
        FT_Library_Version(freetype, &freetype_major, &freetype_minor, &freetype_patch);
        FT_Done_FreeType(freetype);
    }
    SDL_GetVersion(&sdl);
    PHYSFS_getLinkedVersion(&physfs);
    return {
        sdl.major,
        sdl.minor,
        sdl.patch,
        ttf->major,
        ttf->minor,
        ttf->patch,
        static_cast<std::uint8_t>(freetype_major),
        static_cast<std::uint8_t>(freetype_minor),
        static_cast<std::uint8_t>(freetype_patch),
        static_cast<std::uint8_t>(harfbuzz_major),
        static_cast<std::uint8_t>(harfbuzz_minor),
        static_cast<std::uint8_t>(harfbuzz_patch),
        physfs.major,
        physfs.minor,
        physfs.patch,
    };
}

int NativeDependencyLinkAnchor() noexcept {
    const NativeDependencyVersions versions = LinkedDependencyVersions();
    const SDL_version* image = IMG_Linked_Version();
    ogg_sync_state ogg{};
    vorbis_info vorbis{};
    th_info theora{};
    ogg_sync_init(&ogg);
    vorbis_info_init(&vorbis);
    th_info_init(&theora);
    Sound_Version sound{};
    Sound_GetLinkedVersion(&sound);
    ALCint openal_major = 0;
    alcGetIntegerv(nullptr, ALC_MAJOR_VERSION, 1, &openal_major);
    const int openal_version = openal_major > 0 ? 1 : 0;
    th_info_clear(&theora);
    vorbis_info_clear(&vorbis);
    ogg_sync_clear(&ogg);
    uchardet_t detector = uchardet_new();
    const bool detector_available = detector != nullptr;
    if (detector_available) {
        uchardet_delete(detector);
    }
    const int pixman_major = pixman_version() / 10000;
    iconv_t converter = iconv_open("UTF-8", "UTF-8");
    int iconv_available = 0;
    if (converter != reinterpret_cast<iconv_t>(-1)) {
        const std::size_t reset_result = iconv(converter, nullptr, nullptr, nullptr, nullptr);
        iconv_available = reset_result != static_cast<std::size_t>(-1) ? 1 : 0;
        iconv_close(converter);
    }
    const char* charset = locale_charset();
    return versions.sdl_major + image->major + versions.ttf_major + versions.freetype_major +
           versions.harfbuzz_major + versions.physfs_major + sound.major + openal_version +
           pixman_major + (detector_available ? 1 : 0) + iconv_available +
           ((charset != nullptr && charset[0] != '\0') ? 1 : 0) + RubyEmbeddingLinkAnchor() +
           SdlAndroidLifecycleLinkAnchor();
}

}  // namespace android_port::mkxp
