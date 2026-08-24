#include <jni.h>

extern "C" jint JNI_OnLoad(JavaVM*, void*);

namespace android_port::mkxp {
namespace {

jint (*volatile kSdlJniOnLoadSymbol)(JavaVM*, void*) = &JNI_OnLoad;

}  // namespace

int SdlAndroidLifecycleLinkAnchor() noexcept {
    // SDL's Android JNI bridge and all SDLActivity native callbacks live in the
    // same archive object as JNI_OnLoad. Keeping this relocation pulls that
    // object into libmkxp_runtime without whole-archiving unrelated SDL code.
    return kSdlJniOnLoadSymbol != nullptr ? 1 : 0;
}

}  // namespace android_port::mkxp
