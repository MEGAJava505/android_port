#include <jni.h>

#include <android/native_window_jni.h>
#include <dlfcn.h>
#include <vulkan/vulkan.h>

#include <array>
#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

namespace {

constexpr jint kProtocol = 1;
constexpr size_t kValueCount = 12;
constexpr uint32_t kMaxInstanceExtensions = 4096;
constexpr uint32_t kMaxPhysicalDevices = 64;
constexpr uint32_t kMaxDeviceExtensions = 4096;
constexpr uint32_t kMaxQueueFamilies = 256;

enum Status : jint {
    kReady = 0,
    kInvalidSurface = -1,
    kLoaderMissing = -2,
    kLoaderApiTooOld = -3,
    kInstanceExtensionMissing = -4,
    kInstanceCreateFailed = -5,
    kAndroidSurfaceCreateFailed = -6,
    kNoPhysicalDevice = -7,
    kNoVulkan13Device = -8,
    kNoSwapchainExtension = -9,
    kNoPresentQueue = -10,
    kSurfaceQueryFailed = -11,
    kNoSurfaceFormats = -12,
    kNoPresentModes = -13,
    kInternalError = -14,
};

struct ProbeValues {
    std::array<jint, kValueCount> values{};

    ProbeValues() {
        values.fill(0);
        values[0] = kProtocol;
        values[1] = kInternalError;
        values[8] = -1;
    }

    void status(Status value) { values[1] = value; }
};

struct ProbeContext {
    void* loader = nullptr;
    ANativeWindow* window = nullptr;
    VkInstance instance = VK_NULL_HANDLE;
    VkSurfaceKHR surface = VK_NULL_HANDLE;
    PFN_vkDestroyInstance destroyInstance = nullptr;
    PFN_vkDestroySurfaceKHR destroySurface = nullptr;

    ~ProbeContext() {
        if (surface != VK_NULL_HANDLE && destroySurface != nullptr) {
            destroySurface(instance, surface, nullptr);
        }
        if (instance != VK_NULL_HANDLE && destroyInstance != nullptr) {
            destroyInstance(instance, nullptr);
        }
        if (window != nullptr) ANativeWindow_release(window);
        if (loader != nullptr) dlclose(loader);
    }
};

template <typename Function>
Function loadGlobal(PFN_vkGetInstanceProcAddr getInstanceProcAddr, const char* name) {
    return reinterpret_cast<Function>(getInstanceProcAddr(VK_NULL_HANDLE, name));
}

template <typename Function>
Function loadInstance(
    PFN_vkGetInstanceProcAddr getInstanceProcAddr,
    VkInstance instance,
    const char* name
) {
    return reinterpret_cast<Function>(getInstanceProcAddr(instance, name));
}

bool containsExtension(
    const std::vector<VkExtensionProperties>& extensions,
    const char* required
) {
    for (const auto& extension : extensions) {
        if (std::strcmp(extension.extensionName, required) == 0) return true;
    }
    return false;
}

std::string probe(JNIEnv* env, jobject javaSurface, ProbeValues& output) {
    if (javaSurface == nullptr) {
        output.status(kInvalidSurface);
        return "surface-null";
    }

    ProbeContext context;
    context.window = ANativeWindow_fromSurface(env, javaSurface);
    if (context.window == nullptr) {
        output.status(kInvalidSurface);
        return "native-window-unavailable";
    }
    output.values[2] = ANativeWindow_getWidth(context.window);
    output.values[3] = ANativeWindow_getHeight(context.window);
    output.values[4] = ANativeWindow_getFormat(context.window);
    if (output.values[2] <= 0 || output.values[3] <= 0) {
        output.status(kInvalidSurface);
        return "native-window-has-no-extent";
    }

    context.loader = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (context.loader == nullptr) {
        output.status(kLoaderMissing);
        return "vulkan-loader-unavailable";
    }
    auto getInstanceProcAddr = reinterpret_cast<PFN_vkGetInstanceProcAddr>(
        dlsym(context.loader, "vkGetInstanceProcAddr")
    );
    if (getInstanceProcAddr == nullptr) {
        output.status(kLoaderMissing);
        return "vkGetInstanceProcAddr-unavailable";
    }

    uint32_t loaderApiVersion = VK_API_VERSION_1_0;
    const auto enumerateInstanceVersion = loadGlobal<PFN_vkEnumerateInstanceVersion>(
        getInstanceProcAddr,
        "vkEnumerateInstanceVersion"
    );
    if (enumerateInstanceVersion != nullptr &&
        enumerateInstanceVersion(&loaderApiVersion) != VK_SUCCESS) {
        output.status(kInternalError);
        return "vkEnumerateInstanceVersion-failed";
    }
    output.values[5] = static_cast<jint>(loaderApiVersion);
    if (loaderApiVersion < VK_API_VERSION_1_3) {
        output.status(kLoaderApiTooOld);
        return "vulkan-loader-below-1.3";
    }

    const auto enumerateInstanceExtensions =
        loadGlobal<PFN_vkEnumerateInstanceExtensionProperties>(
            getInstanceProcAddr,
            "vkEnumerateInstanceExtensionProperties"
        );
    const auto createInstance = loadGlobal<PFN_vkCreateInstance>(
        getInstanceProcAddr,
        "vkCreateInstance"
    );
    if (enumerateInstanceExtensions == nullptr || createInstance == nullptr) {
        output.status(kInternalError);
        return "required-global-vulkan-entrypoint-unavailable";
    }

    uint32_t instanceExtensionCount = 0;
    if (enumerateInstanceExtensions(nullptr, &instanceExtensionCount, nullptr) != VK_SUCCESS) {
        output.status(kInternalError);
        return "instance-extension-count-failed";
    }
    if (instanceExtensionCount > kMaxInstanceExtensions) {
        output.status(kInternalError);
        return "instance-extension-count-out-of-bounds";
    }
    std::vector<VkExtensionProperties> instanceExtensions(instanceExtensionCount);
    if (instanceExtensionCount > 0 &&
        enumerateInstanceExtensions(
            nullptr,
            &instanceExtensionCount,
            instanceExtensions.data()
        ) != VK_SUCCESS) {
        output.status(kInternalError);
        return "instance-extension-enumeration-failed";
    }
    if (!containsExtension(instanceExtensions, VK_KHR_SURFACE_EXTENSION_NAME) ||
        !containsExtension(instanceExtensions, VK_KHR_ANDROID_SURFACE_EXTENSION_NAME)) {
        output.status(kInstanceExtensionMissing);
        return "required-android-surface-extension-missing";
    }

    const std::array<const char*, 2> enabledExtensions = {
        VK_KHR_SURFACE_EXTENSION_NAME,
        VK_KHR_ANDROID_SURFACE_EXTENSION_NAME,
    };
    VkApplicationInfo applicationInfo{};
    applicationInfo.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    applicationInfo.pApplicationName = "Android Port Wine display probe";
    applicationInfo.applicationVersion = 1;
    applicationInfo.pEngineName = "none";
    applicationInfo.engineVersion = 1;
    applicationInfo.apiVersion = VK_API_VERSION_1_3;
    VkInstanceCreateInfo instanceInfo{};
    instanceInfo.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    instanceInfo.pApplicationInfo = &applicationInfo;
    instanceInfo.enabledExtensionCount = static_cast<uint32_t>(enabledExtensions.size());
    instanceInfo.ppEnabledExtensionNames = enabledExtensions.data();
    if (createInstance(&instanceInfo, nullptr, &context.instance) != VK_SUCCESS) {
        output.status(kInstanceCreateFailed);
        return "vulkan-1.3-instance-create-failed";
    }

    context.destroyInstance = loadInstance<PFN_vkDestroyInstance>(
        getInstanceProcAddr,
        context.instance,
        "vkDestroyInstance"
    );
    context.destroySurface = loadInstance<PFN_vkDestroySurfaceKHR>(
        getInstanceProcAddr,
        context.instance,
        "vkDestroySurfaceKHR"
    );
    const auto createAndroidSurface = loadInstance<PFN_vkCreateAndroidSurfaceKHR>(
        getInstanceProcAddr,
        context.instance,
        "vkCreateAndroidSurfaceKHR"
    );
    const auto enumeratePhysicalDevices = loadInstance<PFN_vkEnumeratePhysicalDevices>(
        getInstanceProcAddr,
        context.instance,
        "vkEnumeratePhysicalDevices"
    );
    const auto getPhysicalDeviceProperties = loadInstance<PFN_vkGetPhysicalDeviceProperties>(
        getInstanceProcAddr,
        context.instance,
        "vkGetPhysicalDeviceProperties"
    );
    const auto getQueueFamilyProperties = loadInstance<PFN_vkGetPhysicalDeviceQueueFamilyProperties>(
        getInstanceProcAddr,
        context.instance,
        "vkGetPhysicalDeviceQueueFamilyProperties"
    );
    const auto enumerateDeviceExtensions = loadInstance<PFN_vkEnumerateDeviceExtensionProperties>(
        getInstanceProcAddr,
        context.instance,
        "vkEnumerateDeviceExtensionProperties"
    );
    const auto getSurfaceSupport = loadInstance<PFN_vkGetPhysicalDeviceSurfaceSupportKHR>(
        getInstanceProcAddr,
        context.instance,
        "vkGetPhysicalDeviceSurfaceSupportKHR"
    );
    const auto getSurfaceCapabilities = loadInstance<PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR>(
        getInstanceProcAddr,
        context.instance,
        "vkGetPhysicalDeviceSurfaceCapabilitiesKHR"
    );
    const auto getSurfaceFormats = loadInstance<PFN_vkGetPhysicalDeviceSurfaceFormatsKHR>(
        getInstanceProcAddr,
        context.instance,
        "vkGetPhysicalDeviceSurfaceFormatsKHR"
    );
    const auto getPresentModes = loadInstance<PFN_vkGetPhysicalDeviceSurfacePresentModesKHR>(
        getInstanceProcAddr,
        context.instance,
        "vkGetPhysicalDeviceSurfacePresentModesKHR"
    );
    if (context.destroyInstance == nullptr || context.destroySurface == nullptr ||
        createAndroidSurface == nullptr || enumeratePhysicalDevices == nullptr ||
        getPhysicalDeviceProperties == nullptr || getQueueFamilyProperties == nullptr ||
        enumerateDeviceExtensions == nullptr || getSurfaceSupport == nullptr ||
        getSurfaceCapabilities == nullptr || getSurfaceFormats == nullptr ||
        getPresentModes == nullptr) {
        output.status(kInternalError);
        return "required-instance-vulkan-entrypoint-unavailable";
    }

    VkAndroidSurfaceCreateInfoKHR surfaceInfo{};
    surfaceInfo.sType = VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR;
    surfaceInfo.window = context.window;
    if (createAndroidSurface(
            context.instance,
            &surfaceInfo,
            nullptr,
            &context.surface
        ) != VK_SUCCESS) {
        output.status(kAndroidSurfaceCreateFailed);
        return "android-vulkan-surface-create-failed";
    }

    uint32_t physicalDeviceCount = 0;
    if (enumeratePhysicalDevices(
            context.instance,
            &physicalDeviceCount,
            nullptr
        ) != VK_SUCCESS) {
        output.status(kInternalError);
        return "physical-device-count-failed";
    }
    output.values[7] = static_cast<jint>(physicalDeviceCount);
    if (physicalDeviceCount == 0) {
        output.status(kNoPhysicalDevice);
        return "no-vulkan-physical-device";
    }
    if (physicalDeviceCount > kMaxPhysicalDevices) {
        output.status(kInternalError);
        return "physical-device-count-out-of-bounds";
    }
    std::vector<VkPhysicalDevice> physicalDevices(physicalDeviceCount);
    if (enumeratePhysicalDevices(
            context.instance,
            &physicalDeviceCount,
            physicalDevices.data()
        ) != VK_SUCCESS) {
        output.status(kInternalError);
        return "physical-device-enumeration-failed";
    }

    bool sawVulkan13 = false;
    bool sawSwapchain = false;
    bool sawPresentQueue = false;
    bool sawSurfaceQueryFailure = false;
    bool sawSurfaceFormats = false;
    for (const VkPhysicalDevice device : physicalDevices) {
        VkPhysicalDeviceProperties properties{};
        getPhysicalDeviceProperties(device, &properties);
        if (properties.apiVersion < VK_API_VERSION_1_3) continue;
        sawVulkan13 = true;

        uint32_t deviceExtensionCount = 0;
        if (enumerateDeviceExtensions(
                device,
                nullptr,
                &deviceExtensionCount,
                nullptr
            ) != VK_SUCCESS) {
            continue;
        }
        if (deviceExtensionCount > kMaxDeviceExtensions) {
            output.status(kInternalError);
            return "device-extension-count-out-of-bounds";
        }
        std::vector<VkExtensionProperties> deviceExtensions(deviceExtensionCount);
        if (deviceExtensionCount > 0 &&
            enumerateDeviceExtensions(
                device,
                nullptr,
                &deviceExtensionCount,
                deviceExtensions.data()
            ) != VK_SUCCESS) {
            continue;
        }
        if (!containsExtension(deviceExtensions, VK_KHR_SWAPCHAIN_EXTENSION_NAME)) continue;
        sawSwapchain = true;

        uint32_t queueFamilyCount = 0;
        getQueueFamilyProperties(device, &queueFamilyCount, nullptr);
        if (queueFamilyCount > kMaxQueueFamilies) {
            output.status(kInternalError);
            return "queue-family-count-out-of-bounds";
        }
        std::vector<VkQueueFamilyProperties> queueFamilies(queueFamilyCount);
        if (queueFamilyCount > 0) {
            getQueueFamilyProperties(device, &queueFamilyCount, queueFamilies.data());
        }
        int selectedQueue = -1;
        for (uint32_t index = 0; index < queueFamilyCount; ++index) {
            VkBool32 presentSupported = VK_FALSE;
            if ((queueFamilies[index].queueFlags & VK_QUEUE_GRAPHICS_BIT) != 0 &&
                getSurfaceSupport(
                    device,
                    index,
                    context.surface,
                    &presentSupported
                ) == VK_SUCCESS && presentSupported == VK_TRUE) {
                selectedQueue = static_cast<int>(index);
                break;
            }
        }
        if (selectedQueue < 0) continue;
        sawPresentQueue = true;

        VkSurfaceCapabilitiesKHR capabilities{};
        uint32_t surfaceFormatCount = 0;
        uint32_t presentModeCount = 0;
        if (getSurfaceCapabilities(device, context.surface, &capabilities) != VK_SUCCESS ||
            getSurfaceFormats(device, context.surface, &surfaceFormatCount, nullptr) != VK_SUCCESS ||
            getPresentModes(device, context.surface, &presentModeCount, nullptr) != VK_SUCCESS) {
            sawSurfaceQueryFailure = true;
            continue;
        }
        if (surfaceFormatCount == 0) continue;
        sawSurfaceFormats = true;
        if (presentModeCount == 0) continue;

        output.values[6] = static_cast<jint>(properties.apiVersion);
        output.values[8] = selectedQueue;
        output.values[9] = static_cast<jint>(surfaceFormatCount);
        output.values[10] = static_cast<jint>(presentModeCount);
        output.values[11] = static_cast<jint>(properties.deviceType);
        output.status(kReady);
        return properties.deviceName;
    }

    if (!sawVulkan13) {
        output.status(kNoVulkan13Device);
        return "no-vulkan-1.3-device";
    }
    if (!sawSwapchain) {
        output.status(kNoSwapchainExtension);
        return "no-vk-khr-swapchain-device";
    }
    if (!sawPresentQueue) {
        output.status(kNoPresentQueue);
        return "no-graphics-present-queue";
    }
    if (sawSurfaceQueryFailure) {
        output.status(kSurfaceQueryFailed);
        return "surface-capability-query-failed";
    }
    if (!sawSurfaceFormats) {
        output.status(kNoSurfaceFormats);
        return "surface-has-no-formats";
    }
    output.status(kNoPresentModes);
    return "surface-has-no-present-modes";
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_io_github_megajava505_androidport_runtimewine_WineDisplayProbeBridge_nativeProbe(
    JNIEnv* env,
    jclass,
    jobject surface,
    jintArray javaValues
) {
    if (javaValues == nullptr ||
        env->GetArrayLength(javaValues) < static_cast<jsize>(kValueCount)) {
        return env->NewStringUTF("probe-output-too-small");
    }
    ProbeValues output;
    const std::string detail = probe(env, surface, output);
    env->SetIntArrayRegion(
        javaValues,
        0,
        static_cast<jsize>(output.values.size()),
        output.values.data()
    );
    return env->NewStringUTF(detail.c_str());
}
