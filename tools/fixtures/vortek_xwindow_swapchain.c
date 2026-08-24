#include "xwindow_swapchain.h"
#include "vulkan_helper.h"

#include <stdint.h>

#define ANDROID_PORT_MAX_SWAPCHAIN_IMAGES 2
#define ANDROID_PORT_MAX_WINDOW_DIMENSION 8192U
#define ANDROID_PORT_MAX_WINDOW_PIXELS (16ULL * 1024ULL * 1024ULL)
#define ANDROID_PORT_BGRA_8888 5U

void getWindowExtent(JMethods* jmethods, int windowId, VkExtent2D* extent) {
    if (!extent) return;
    extent->width = 0;
    extent->height = 0;
    if (!jmethods || !jmethods->env || !jmethods->obj ||
        !jmethods->getWindowWidth || !jmethods->getWindowHeight || windowId <= 0) {
        return;
    }
    jint width = (*jmethods->env)->CallIntMethod(
        jmethods->env, jmethods->obj, jmethods->getWindowWidth, windowId);
    if ((*jmethods->env)->ExceptionCheck(jmethods->env)) {
        (*jmethods->env)->ExceptionClear(jmethods->env);
        return;
    }
    jint height = (*jmethods->env)->CallIntMethod(
        jmethods->env, jmethods->obj, jmethods->getWindowHeight, windowId);
    if ((*jmethods->env)->ExceptionCheck(jmethods->env)) {
        (*jmethods->env)->ExceptionClear(jmethods->env);
        return;
    }
    if (width <= 0 || height <= 0 ||
        (uint32_t)width > ANDROID_PORT_MAX_WINDOW_DIMENSION ||
        (uint32_t)height > ANDROID_PORT_MAX_WINDOW_DIMENSION ||
        (uint64_t)(uint32_t)width * (uint32_t)height > ANDROID_PORT_MAX_WINDOW_PIXELS) {
        return;
    }
    extent->width = (uint32_t)width;
    extent->height = (uint32_t)height;
}

static AHardwareBuffer* getWindowHardwareBuffer(
        JMethods* jmethods, int windowId, jboolean useBgra8888) {
    if (!jmethods || !jmethods->env || !jmethods->obj ||
        !jmethods->getWindowHardwareBuffer || windowId <= 0) {
        return NULL;
    }
    jlong pointer = (*jmethods->env)->CallLongMethod(
        jmethods->env,
        jmethods->obj,
        jmethods->getWindowHardwareBuffer,
        windowId,
        useBgra8888);
    if ((*jmethods->env)->ExceptionCheck(jmethods->env)) {
        (*jmethods->env)->ExceptionClear(jmethods->env);
        return NULL;
    }
    return pointer != 0 ? (AHardwareBuffer*)(uintptr_t)pointer : NULL;
}

static bool selectMemoryType(uint32_t bits, uint32_t* index) {
    if (!index) return false;
    for (uint32_t candidate = 0; candidate < 32; ++candidate) {
        if ((bits & (1U << candidate)) != 0) {
            *index = candidate;
            return true;
        }
    }
    return false;
}

static VkResult createImageMemory(
        VkDevice device,
        VkImage image,
        AHardwareBuffer* hardwareBuffer,
        VkDeviceMemory* outputMemory) {
    if (!device || !image || !hardwareBuffer || !outputMemory ||
        !vulkanWrapper.vkGetAndroidHardwareBufferPropertiesANDROID ||
        !vulkanWrapper.vkAllocateMemory || !vulkanWrapper.vkBindImageMemory ||
        !vulkanWrapper.vkFreeMemory) {
        return VK_ERROR_INITIALIZATION_FAILED;
    }
    VkAndroidHardwareBufferPropertiesANDROID properties = {0};
    properties.sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID;
    VkResult result = vulkanWrapper.vkGetAndroidHardwareBufferPropertiesANDROID(
        device, hardwareBuffer, &properties);
    uint32_t memoryTypeIndex = 0;
    if (result != VK_SUCCESS || properties.allocationSize == 0 ||
        !selectMemoryType(properties.memoryTypeBits, &memoryTypeIndex)) {
        return result == VK_SUCCESS ? VK_ERROR_FEATURE_NOT_PRESENT : result;
    }

    VkImportAndroidHardwareBufferInfoANDROID importInfo = {0};
    importInfo.sType = VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID;
    importInfo.buffer = hardwareBuffer;
    VkMemoryDedicatedAllocateInfo dedicatedInfo = {0};
    dedicatedInfo.sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO;
    dedicatedInfo.pNext = &importInfo;
    dedicatedInfo.image = image;
    VkMemoryAllocateInfo memoryInfo = {0};
    memoryInfo.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
    memoryInfo.pNext = &dedicatedInfo;
    memoryInfo.allocationSize = properties.allocationSize;
    memoryInfo.memoryTypeIndex = memoryTypeIndex;

    VkDeviceMemory memory = VK_NULL_HANDLE;
    result = vulkanWrapper.vkAllocateMemory(device, &memoryInfo, NULL, &memory);
    if (result != VK_SUCCESS || !memory) return result;
    result = vulkanWrapper.vkBindImageMemory(device, image, memory, 0);
    if (result != VK_SUCCESS) {
        vulkanWrapper.vkFreeMemory(device, memory, NULL);
        return result;
    }
    *outputMemory = memory;
    return VK_SUCCESS;
}

static VkResult createImage(
        VkDevice device,
        XWindowSwapchain* swapchain,
        XWindowSwapchain_Image* swapchainImage) {
    if (!device || !swapchain || !swapchainImage || !vulkanWrapper.vkCreateImage ||
        !vulkanWrapper.vkDestroyImage) {
        return VK_ERROR_INITIALIZATION_FAILED;
    }
    const jboolean useBgra8888 =
        swapchain->imageFormat == VK_FORMAT_B8G8R8A8_UNORM ||
        swapchain->imageFormat == VK_FORMAT_B8G8R8A8_SRGB;
    AHardwareBuffer* hardwareBuffer = getWindowHardwareBuffer(
        swapchain->jmethods, swapchain->windowId, useBgra8888);
    if (!hardwareBuffer) return VK_ERROR_INITIALIZATION_FAILED;

    AHardwareBuffer_Desc descriptor = {0};
    AHardwareBuffer_describe(hardwareBuffer, &descriptor);
    const uint32_t expectedFormat = useBgra8888
        ? ANDROID_PORT_BGRA_8888
        : AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
    if (descriptor.width != swapchain->imageExtent.width ||
        descriptor.height != swapchain->imageExtent.height || descriptor.layers != 1 ||
        descriptor.format != expectedFormat ||
        (descriptor.usage & AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT) == 0) {
        return VK_ERROR_FORMAT_NOT_SUPPORTED;
    }

    VkExternalMemoryImageCreateInfo externalMemoryInfo = {0};
    externalMemoryInfo.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO;
    externalMemoryInfo.handleTypes =
        VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID;
    VkImageCreateInfo imageInfo = {0};
    imageInfo.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
    imageInfo.pNext = &externalMemoryInfo;
    imageInfo.flags = VK_IMAGE_CREATE_ALIAS_BIT;
    imageInfo.imageType = VK_IMAGE_TYPE_2D;
    imageInfo.format = swapchain->imageFormat;
    imageInfo.extent.width = descriptor.width;
    imageInfo.extent.height = descriptor.height;
    imageInfo.extent.depth = 1;
    imageInfo.mipLevels = 1;
    imageInfo.arrayLayers = 1;
    imageInfo.samples = VK_SAMPLE_COUNT_1_BIT;
    imageInfo.tiling = VK_IMAGE_TILING_OPTIMAL;
    imageInfo.usage = swapchain->imageUsage;
    imageInfo.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    imageInfo.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;

    VkImage image = VK_NULL_HANDLE;
    VkResult result = vulkanWrapper.vkCreateImage(device, &imageInfo, NULL, &image);
    if (result != VK_SUCCESS || !image) return result;
    VkDeviceMemory memory = VK_NULL_HANDLE;
    result = createImageMemory(device, image, hardwareBuffer, &memory);
    if (result != VK_SUCCESS) {
        vulkanWrapper.vkDestroyImage(device, image, NULL);
        return result;
    }
    swapchainImage->image = image;
    swapchainImage->memory = memory;
    return VK_SUCCESS;
}

int getSurfaceMinImageCount() {
    return 1;
}

VkSurfaceFormatKHR* getSurfaceFormats(uint32_t* formatCount) {
    static const VkFormat supportedFormats[] = {
        VK_FORMAT_B8G8R8A8_UNORM,
        VK_FORMAT_B8G8R8A8_SRGB,
        VK_FORMAT_R8G8B8A8_UNORM,
        VK_FORMAT_R8G8B8A8_SRGB,
    };
    const uint32_t count = ARRAY_SIZE(supportedFormats);
    VkSurfaceFormatKHR* formats = calloc(count, sizeof(VkSurfaceFormatKHR));
    if (!formats) {
        if (formatCount) *formatCount = 0;
        return NULL;
    }
    if (formatCount) *formatCount = count;
    for (uint32_t index = 0; index < count; ++index) {
        formats[index].format = supportedFormats[index];
        formats[index].colorSpace = VK_COLOR_SPACE_SRGB_NONLINEAR_KHR;
    }
    return formats;
}

XWindowSwapchain* XWindowSwapchain_create(
        VkDevice device,
        uint32_t graphicsQueueIndex,
        VkSwapchainCreateInfoKHR* swapchainInfo,
        JMethods* jmethods,
        int windowId) {
    const VkImageUsageFlags allowedUsage = VK_IMAGE_USAGE_TRANSFER_SRC_BIT |
        VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT |
        VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT |
        VK_IMAGE_USAGE_INPUT_ATTACHMENT_BIT;
    if (!device || !swapchainInfo || !jmethods || windowId <= 0 ||
        swapchainInfo->minImageCount != 1 || swapchainInfo->imageArrayLayers != 1 ||
        swapchainInfo->imageExtent.width == 0 || swapchainInfo->imageExtent.height == 0 ||
        swapchainInfo->imageExtent.width > ANDROID_PORT_MAX_WINDOW_DIMENSION ||
        swapchainInfo->imageExtent.height > ANDROID_PORT_MAX_WINDOW_DIMENSION ||
        (uint64_t)swapchainInfo->imageExtent.width * swapchainInfo->imageExtent.height >
            ANDROID_PORT_MAX_WINDOW_PIXELS ||
        swapchainInfo->imageUsage == 0 || (swapchainInfo->imageUsage & ~allowedUsage) != 0 ||
        (swapchainInfo->imageFormat != VK_FORMAT_B8G8R8A8_UNORM &&
         swapchainInfo->imageFormat != VK_FORMAT_B8G8R8A8_SRGB &&
         swapchainInfo->imageFormat != VK_FORMAT_R8G8B8A8_UNORM &&
         swapchainInfo->imageFormat != VK_FORMAT_R8G8B8A8_SRGB)) {
        return NULL;
    }
    XWindowSwapchain* swapchain = calloc(1, sizeof(XWindowSwapchain));
    if (!swapchain) return NULL;
    swapchain->windowId = windowId;
    swapchain->imageCount = 1;
    swapchain->images = calloc(1, sizeof(XWindowSwapchain_Image));
    swapchain->imageFormat = swapchainInfo->imageFormat;
    swapchain->imageUsage = swapchainInfo->imageUsage;
    swapchain->imageExtent = swapchainInfo->imageExtent;
    swapchain->jmethods = jmethods;
    if (!swapchain->images ||
        createImage(device, swapchain, &swapchain->images[0]) != VK_SUCCESS) {
        XWindowSwapchain_destroy(device, swapchain);
        return NULL;
    }
    if (!vulkanWrapper.vkGetDeviceQueue) {
        XWindowSwapchain_destroy(device, swapchain);
        return NULL;
    }
    vulkanWrapper.vkGetDeviceQueue(device, graphicsQueueIndex, 0, &swapchain->queue);
    if (!swapchain->queue) {
        XWindowSwapchain_destroy(device, swapchain);
        return NULL;
    }
    return swapchain;
}

void XWindowSwapchain_destroy(VkDevice device, XWindowSwapchain* swapchain) {
    if (!swapchain) return;
    if (swapchain->images) {
        for (int index = 0;
             index < swapchain->imageCount && index < ANDROID_PORT_MAX_SWAPCHAIN_IMAGES;
             ++index) {
            if (device && swapchain->images[index].image && vulkanWrapper.vkDestroyImage) {
                vulkanWrapper.vkDestroyImage(device, swapchain->images[index].image, NULL);
            }
            if (device && swapchain->images[index].memory && vulkanWrapper.vkFreeMemory) {
                vulkanWrapper.vkFreeMemory(device, swapchain->images[index].memory, NULL);
            }
        }
    }
    MEMFREE(swapchain->images);
    MEMFREE(swapchain);
}

VkResult XWindowSwapchain_acquireNextImage(
        XWindowSwapchain* swapchain,
        uint64_t timeout,
        VkSemaphore signalSemaphore,
        VkFence fence,
        uint32_t* imageIndex) {
    (void)timeout;
    if (!swapchain || !swapchain->queue || !imageIndex) return VK_ERROR_INITIALIZATION_FAILED;
    if (signalSemaphore || fence) {
        if (!vulkanWrapper.vkQueueSubmit) return VK_ERROR_INITIALIZATION_FAILED;
        VkSubmitInfo submitInfo = {0};
        submitInfo.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
        if (signalSemaphore) {
            submitInfo.pSignalSemaphores = &signalSemaphore;
            submitInfo.signalSemaphoreCount = 1;
        }
        VkResult result = vulkanWrapper.vkQueueSubmit(
            swapchain->queue, 1, &submitInfo, fence);
        if (result != VK_SUCCESS) return result;
    }
    VkExtent2D windowSize = {0};
    getWindowExtent(swapchain->jmethods, swapchain->windowId, &windowSize);
    if (swapchain->imageExtent.width != windowSize.width ||
        swapchain->imageExtent.height != windowSize.height) {
        return VK_ERROR_SURFACE_LOST_KHR;
    }
    *imageIndex = 0;
    return VK_SUCCESS;
}

void XWindowSwapchain_presentImage(XWindowSwapchain* swapchain) {
    if (!swapchain || !swapchain->jmethods || !swapchain->jmethods->env ||
        !swapchain->jmethods->obj || !swapchain->jmethods->updateWindowContent) {
        return;
    }
    (*swapchain->jmethods->env)->CallVoidMethod(
        swapchain->jmethods->env,
        swapchain->jmethods->obj,
        swapchain->jmethods->updateWindowContent,
        swapchain->windowId);
    if ((*swapchain->jmethods->env)->ExceptionCheck(swapchain->jmethods->env)) {
        (*swapchain->jmethods->env)->ExceptionClear(swapchain->jmethods->env);
    }
}
