#define VK_NO_PROTOTYPES 1

#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

#include "vulkan/vulkan.h"

typedef VkResult (*NegotiateInterface)(uint32_t* supportedVersion);
typedef PFN_vkVoidFunction (*GetInstanceProcAddr)(VkInstance instance, const char* name);

enum {
    MAX_PHYSICAL_DEVICES = 8,
    MAX_QUEUE_FAMILIES = 64,
    MAX_DEVICE_EXTENSIONS = 128,
    MAX_SURFACE_FORMATS = 16,
    MAX_PRESENT_MODES = 16,
    MAX_SWAPCHAIN_IMAGES = 4,
    DIAGNOSTIC_WINDOW_ID = 1,
};

typedef struct Api {
    PFN_vkDestroyInstance destroyInstance;
    PFN_vkEnumeratePhysicalDevices enumeratePhysicalDevices;
    PFN_vkGetPhysicalDeviceProperties getPhysicalDeviceProperties;
    PFN_vkGetPhysicalDeviceQueueFamilyProperties getQueueFamilyProperties;
    PFN_vkGetPhysicalDeviceSurfaceSupportKHR getSurfaceSupport;
    PFN_vkEnumerateDeviceExtensionProperties enumerateDeviceExtensions;
    PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR getSurfaceCapabilities;
    PFN_vkGetPhysicalDeviceSurfaceFormatsKHR getSurfaceFormats;
    PFN_vkGetPhysicalDeviceSurfacePresentModesKHR getPresentModes;
    PFN_vkCreateXlibSurfaceKHR createXlibSurface;
    PFN_vkDestroySurfaceKHR destroySurface;
    PFN_vkCreateDevice createDevice;
    PFN_vkGetDeviceProcAddr getDeviceProcAddr;
    PFN_vkDestroyDevice destroyDevice;
    PFN_vkGetDeviceQueue getDeviceQueue;
    PFN_vkCreateSwapchainKHR createSwapchain;
    PFN_vkDestroySwapchainKHR destroySwapchain;
    PFN_vkGetSwapchainImagesKHR getSwapchainImages;
    PFN_vkAcquireNextImageKHR acquireNextImage;
    PFN_vkCreateCommandPool createCommandPool;
    PFN_vkDestroyCommandPool destroyCommandPool;
    PFN_vkAllocateCommandBuffers allocateCommandBuffers;
    PFN_vkBeginCommandBuffer beginCommandBuffer;
    PFN_vkEndCommandBuffer endCommandBuffer;
    PFN_vkCmdPipelineBarrier cmdPipelineBarrier;
    PFN_vkCmdClearColorImage cmdClearColorImage;
    PFN_vkQueueSubmit queueSubmit;
    PFN_vkQueueWaitIdle queueWaitIdle;
    PFN_vkDeviceWaitIdle deviceWaitIdle;
    PFN_vkQueuePresentKHR queuePresent;
} Api;

static int fail(int code, const char* detail) {
    fprintf(stderr, "ANDROID_PORT_VORTEK_CONTEXT_ERROR code=%d detail=%s\n", code, detail);
    return code;
}

static int has_extension(
    const VkExtensionProperties* extensions,
    uint32_t count,
    const char* required
) {
    for (uint32_t index = 0; index < count; ++index) {
        if (strcmp(extensions[index].extensionName, required) == 0) return 1;
    }
    return 0;
}

static int load_instance_api(GetInstanceProcAddr get_proc, VkInstance instance, Api* api) {
#define LOAD_INSTANCE(member, name) \
    api->member = (PFN_##name)get_proc(instance, #name)
    LOAD_INSTANCE(destroyInstance, vkDestroyInstance);
    LOAD_INSTANCE(enumeratePhysicalDevices, vkEnumeratePhysicalDevices);
    LOAD_INSTANCE(getPhysicalDeviceProperties, vkGetPhysicalDeviceProperties);
    LOAD_INSTANCE(getQueueFamilyProperties, vkGetPhysicalDeviceQueueFamilyProperties);
    LOAD_INSTANCE(getSurfaceSupport, vkGetPhysicalDeviceSurfaceSupportKHR);
    LOAD_INSTANCE(enumerateDeviceExtensions, vkEnumerateDeviceExtensionProperties);
    LOAD_INSTANCE(getSurfaceCapabilities, vkGetPhysicalDeviceSurfaceCapabilitiesKHR);
    LOAD_INSTANCE(getSurfaceFormats, vkGetPhysicalDeviceSurfaceFormatsKHR);
    LOAD_INSTANCE(getPresentModes, vkGetPhysicalDeviceSurfacePresentModesKHR);
    LOAD_INSTANCE(createXlibSurface, vkCreateXlibSurfaceKHR);
    LOAD_INSTANCE(destroySurface, vkDestroySurfaceKHR);
    LOAD_INSTANCE(createDevice, vkCreateDevice);
    LOAD_INSTANCE(getDeviceProcAddr, vkGetDeviceProcAddr);
#undef LOAD_INSTANCE
    return api->destroyInstance != NULL &&
        api->enumeratePhysicalDevices != NULL &&
        api->getPhysicalDeviceProperties != NULL &&
        api->getQueueFamilyProperties != NULL &&
        api->getSurfaceSupport != NULL &&
        api->enumerateDeviceExtensions != NULL &&
        api->getSurfaceCapabilities != NULL &&
        api->getSurfaceFormats != NULL &&
        api->getPresentModes != NULL &&
        api->createXlibSurface != NULL &&
        api->destroySurface != NULL &&
        api->createDevice != NULL &&
        api->getDeviceProcAddr != NULL;
}

static int load_device_api(VkDevice device, Api* api) {
#define LOAD_DEVICE(member, name) \
    api->member = (PFN_##name)api->getDeviceProcAddr(device, #name)
    LOAD_DEVICE(destroyDevice, vkDestroyDevice);
    LOAD_DEVICE(getDeviceQueue, vkGetDeviceQueue);
    LOAD_DEVICE(createSwapchain, vkCreateSwapchainKHR);
    LOAD_DEVICE(destroySwapchain, vkDestroySwapchainKHR);
    LOAD_DEVICE(getSwapchainImages, vkGetSwapchainImagesKHR);
    LOAD_DEVICE(acquireNextImage, vkAcquireNextImageKHR);
    LOAD_DEVICE(createCommandPool, vkCreateCommandPool);
    LOAD_DEVICE(destroyCommandPool, vkDestroyCommandPool);
    LOAD_DEVICE(allocateCommandBuffers, vkAllocateCommandBuffers);
    LOAD_DEVICE(beginCommandBuffer, vkBeginCommandBuffer);
    LOAD_DEVICE(endCommandBuffer, vkEndCommandBuffer);
    LOAD_DEVICE(cmdPipelineBarrier, vkCmdPipelineBarrier);
    LOAD_DEVICE(cmdClearColorImage, vkCmdClearColorImage);
    LOAD_DEVICE(queueSubmit, vkQueueSubmit);
    LOAD_DEVICE(queueWaitIdle, vkQueueWaitIdle);
    LOAD_DEVICE(deviceWaitIdle, vkDeviceWaitIdle);
    LOAD_DEVICE(queuePresent, vkQueuePresentKHR);
#undef LOAD_DEVICE
    return api->destroyDevice != NULL &&
        api->getDeviceQueue != NULL &&
        api->createSwapchain != NULL &&
        api->destroySwapchain != NULL &&
        api->getSwapchainImages != NULL &&
        api->acquireNextImage != NULL &&
        api->createCommandPool != NULL &&
        api->destroyCommandPool != NULL &&
        api->allocateCommandBuffers != NULL &&
        api->beginCommandBuffer != NULL &&
        api->endCommandBuffer != NULL &&
        api->cmdPipelineBarrier != NULL &&
        api->cmdClearColorImage != NULL &&
        api->queueSubmit != NULL &&
        api->queueWaitIdle != NULL &&
        api->deviceWaitIdle != NULL &&
        api->queuePresent != NULL;
}

int main(int argc, char** argv) {
    if (argc != 2 || argv[1] == NULL || argv[1][0] != '/' || strlen(argv[1]) >= 4096) {
        return fail(2, "invalid-icd-path");
    }
    void* library = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
    if (library == NULL) return fail(3, "dlopen-failed");

    NegotiateInterface negotiate = (NegotiateInterface)dlsym(
        library, "vk_icdNegotiateLoaderICDInterfaceVersion");
    GetInstanceProcAddr get_proc = (GetInstanceProcAddr)dlsym(
        library, "vk_icdGetInstanceProcAddr");
    if (negotiate == NULL || get_proc == NULL) return fail(4, "icd-exports-missing");

    uint32_t interface_version = 5;
    if (negotiate(&interface_version) != VK_SUCCESS || interface_version != 3) {
        return fail(5, "icd-negotiation-failed");
    }
    PFN_vkEnumerateInstanceVersion enumerate_version =
        (PFN_vkEnumerateInstanceVersion)get_proc(VK_NULL_HANDLE, "vkEnumerateInstanceVersion");
    PFN_vkCreateInstance create_instance =
        (PFN_vkCreateInstance)get_proc(VK_NULL_HANDLE, "vkCreateInstance");
    if (enumerate_version == NULL || create_instance == NULL) {
        return fail(6, "global-vulkan-entry-points-missing");
    }

    uint32_t api_version = 0;
    if (enumerate_version(&api_version) != VK_SUCCESS || api_version < VK_API_VERSION_1_3) {
        return fail(7, "vulkan-version-failed");
    }

    int exit_code = 8;
    const char* error_detail = "vk-create-instance-failed";
    Api api = {0};
    VkInstance instance = VK_NULL_HANDLE;
    VkSurfaceKHR surface = VK_NULL_HANDLE;
    VkPhysicalDevice physical_device = VK_NULL_HANDLE;
    VkDevice device = VK_NULL_HANDLE;
    VkQueue queue = VK_NULL_HANDLE;
    VkSwapchainKHR swapchain = VK_NULL_HANDLE;
    VkCommandPool command_pool = VK_NULL_HANDLE;
    uint32_t queue_family_index = UINT32_MAX;
    uint32_t frame_width = 0;
    uint32_t frame_height = 0;

    const char* instance_extensions[] = {
        VK_KHR_SURFACE_EXTENSION_NAME,
        VK_KHR_XLIB_SURFACE_EXTENSION_NAME,
    };
    const VkApplicationInfo application_info = {
        .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO,
        .pApplicationName = "android-port-vortek-frame-fixture",
        .applicationVersion = 1,
        .pEngineName = "android-port-diagnostic",
        .engineVersion = 1,
        .apiVersion = VK_API_VERSION_1_1,
    };
    const VkInstanceCreateInfo instance_info = {
        .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO,
        .pApplicationInfo = &application_info,
        .enabledExtensionCount = 2,
        .ppEnabledExtensionNames = instance_extensions,
    };
    if (create_instance(&instance_info, NULL, &instance) != VK_SUCCESS ||
        instance == VK_NULL_HANDLE) {
        goto cleanup;
    }
    if (!load_instance_api(get_proc, instance, &api)) {
        exit_code = 9;
        error_detail = "instance-entry-points-missing";
        goto cleanup;
    }

    const VkXlibSurfaceCreateInfoKHR surface_info = {
        .sType = VK_STRUCTURE_TYPE_XLIB_SURFACE_CREATE_INFO_KHR,
        .dpy = NULL,
        .window = DIAGNOSTIC_WINDOW_ID,
    };
    if (api.createXlibSurface(instance, &surface_info, NULL, &surface) != VK_SUCCESS ||
        surface == VK_NULL_HANDLE) {
        exit_code = 10;
        error_detail = "xlib-surface-create-failed";
        goto cleanup;
    }

    uint32_t physical_device_count = 0;
    if (api.enumeratePhysicalDevices(instance, &physical_device_count, NULL) != VK_SUCCESS ||
        physical_device_count == 0 || physical_device_count > MAX_PHYSICAL_DEVICES) {
        exit_code = 11;
        error_detail = "physical-device-count-invalid";
        goto cleanup;
    }
    VkPhysicalDevice physical_devices[MAX_PHYSICAL_DEVICES] = {0};
    if (api.enumeratePhysicalDevices(
            instance, &physical_device_count, physical_devices) != VK_SUCCESS) {
        exit_code = 12;
        error_detail = "physical-device-enumeration-failed";
        goto cleanup;
    }
    for (uint32_t device_index = 0;
         device_index < physical_device_count && physical_device == VK_NULL_HANDLE;
         ++device_index) {
        VkPhysicalDeviceProperties properties = {0};
        api.getPhysicalDeviceProperties(physical_devices[device_index], &properties);
        if (properties.apiVersion < VK_API_VERSION_1_3) continue;
        uint32_t queue_family_count = 0;
        api.getQueueFamilyProperties(physical_devices[device_index], &queue_family_count, NULL);
        if (queue_family_count == 0 || queue_family_count > MAX_QUEUE_FAMILIES) continue;
        VkQueueFamilyProperties queue_families[MAX_QUEUE_FAMILIES] = {0};
        api.getQueueFamilyProperties(
            physical_devices[device_index], &queue_family_count, queue_families);
        for (uint32_t queue_index = 0; queue_index < queue_family_count; ++queue_index) {
            VkBool32 present_supported = VK_FALSE;
            if ((queue_families[queue_index].queueFlags & VK_QUEUE_GRAPHICS_BIT) != 0 &&
                api.getSurfaceSupport(
                    physical_devices[device_index],
                    queue_index,
                    surface,
                    &present_supported) == VK_SUCCESS &&
                present_supported == VK_TRUE) {
                physical_device = physical_devices[device_index];
                queue_family_index = queue_index;
                break;
            }
        }
    }
    if (physical_device == VK_NULL_HANDLE || queue_family_index == UINT32_MAX) {
        exit_code = 13;
        error_detail = "graphics-present-device-missing";
        goto cleanup;
    }

    uint32_t extension_count = 0;
    if (api.enumerateDeviceExtensions(
            physical_device, NULL, &extension_count, NULL) != VK_SUCCESS ||
        extension_count == 0 || extension_count > MAX_DEVICE_EXTENSIONS) {
        exit_code = 14;
        error_detail = "device-extension-count-invalid";
        goto cleanup;
    }
    VkExtensionProperties extensions[MAX_DEVICE_EXTENSIONS] = {0};
    if (api.enumerateDeviceExtensions(
            physical_device, NULL, &extension_count, extensions) != VK_SUCCESS ||
        !has_extension(extensions, extension_count, VK_KHR_SWAPCHAIN_EXTENSION_NAME)) {
        exit_code = 15;
        error_detail = "swapchain-extension-missing";
        goto cleanup;
    }

    const float queue_priority = 1.0f;
    const VkDeviceQueueCreateInfo queue_info = {
        .sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO,
        .queueFamilyIndex = queue_family_index,
        .queueCount = 1,
        .pQueuePriorities = &queue_priority,
    };
    const char* device_extensions[] = {VK_KHR_SWAPCHAIN_EXTENSION_NAME};
    const VkDeviceCreateInfo device_info = {
        .sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO,
        .queueCreateInfoCount = 1,
        .pQueueCreateInfos = &queue_info,
        .enabledExtensionCount = 1,
        .ppEnabledExtensionNames = device_extensions,
    };
    if (api.createDevice(physical_device, &device_info, NULL, &device) != VK_SUCCESS ||
        device == VK_NULL_HANDLE || !load_device_api(device, &api)) {
        exit_code = 16;
        error_detail = "device-create-or-entry-points-failed";
        goto cleanup;
    }
    api.getDeviceQueue(device, queue_family_index, 0, &queue);
    if (queue == VK_NULL_HANDLE) {
        exit_code = 17;
        error_detail = "device-queue-missing";
        goto cleanup;
    }

    VkSurfaceCapabilitiesKHR capabilities = {0};
    if (api.getSurfaceCapabilities(physical_device, surface, &capabilities) != VK_SUCCESS ||
        capabilities.currentExtent.width == 0 || capabilities.currentExtent.height == 0 ||
        capabilities.currentExtent.width > 8192 || capabilities.currentExtent.height > 8192 ||
        (uint64_t)capabilities.currentExtent.width * capabilities.currentExtent.height >
            16ULL * 1024ULL * 1024ULL ||
        (capabilities.supportedUsageFlags & VK_IMAGE_USAGE_TRANSFER_DST_BIT) == 0) {
        exit_code = 18;
        error_detail = "surface-capabilities-invalid";
        goto cleanup;
    }
    frame_width = capabilities.currentExtent.width;
    frame_height = capabilities.currentExtent.height;

    uint32_t format_count = 0;
    if (api.getSurfaceFormats(physical_device, surface, &format_count, NULL) != VK_SUCCESS ||
        format_count == 0 || format_count > MAX_SURFACE_FORMATS) {
        exit_code = 19;
        error_detail = "surface-format-count-invalid";
        goto cleanup;
    }
    VkSurfaceFormatKHR formats[MAX_SURFACE_FORMATS] = {0};
    if (api.getSurfaceFormats(physical_device, surface, &format_count, formats) != VK_SUCCESS) {
        exit_code = 20;
        error_detail = "surface-format-enumeration-failed";
        goto cleanup;
    }
    VkSurfaceFormatKHR selected_format = {0};
    for (uint32_t index = 0; index < format_count; ++index) {
        if (formats[index].format == VK_FORMAT_R8G8B8A8_UNORM &&
            formats[index].colorSpace == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR) {
            selected_format = formats[index];
            break;
        }
    }
    if (selected_format.format != VK_FORMAT_R8G8B8A8_UNORM) {
        exit_code = 21;
        error_detail = "rgba8-surface-format-missing";
        goto cleanup;
    }

    uint32_t present_mode_count = 0;
    if (api.getPresentModes(
            physical_device, surface, &present_mode_count, NULL) != VK_SUCCESS ||
        present_mode_count == 0 || present_mode_count > MAX_PRESENT_MODES) {
        exit_code = 22;
        error_detail = "present-mode-count-invalid";
        goto cleanup;
    }
    VkPresentModeKHR present_modes[MAX_PRESENT_MODES] = {0};
    if (api.getPresentModes(
            physical_device, surface, &present_mode_count, present_modes) != VK_SUCCESS) {
        exit_code = 23;
        error_detail = "present-mode-enumeration-failed";
        goto cleanup;
    }
    int fifo_supported = 0;
    for (uint32_t index = 0; index < present_mode_count; ++index) {
        if (present_modes[index] == VK_PRESENT_MODE_FIFO_KHR) fifo_supported = 1;
    }
    if (!fifo_supported) {
        exit_code = 24;
        error_detail = "fifo-present-mode-missing";
        goto cleanup;
    }

    VkCompositeAlphaFlagBitsKHR composite_alpha = VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR;
    if ((capabilities.supportedCompositeAlpha & composite_alpha) == 0) {
        composite_alpha = VK_COMPOSITE_ALPHA_PRE_MULTIPLIED_BIT_KHR;
    }
    if ((capabilities.supportedCompositeAlpha & composite_alpha) == 0) {
        exit_code = 25;
        error_detail = "composite-alpha-missing";
        goto cleanup;
    }
    const VkSwapchainCreateInfoKHR swapchain_info = {
        .sType = VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR,
        .surface = surface,
        .minImageCount = 1,
        .imageFormat = selected_format.format,
        .imageColorSpace = selected_format.colorSpace,
        .imageExtent = capabilities.currentExtent,
        .imageArrayLayers = 1,
        .imageUsage = VK_IMAGE_USAGE_TRANSFER_DST_BIT,
        .imageSharingMode = VK_SHARING_MODE_EXCLUSIVE,
        .preTransform = capabilities.currentTransform,
        .compositeAlpha = composite_alpha,
        .presentMode = VK_PRESENT_MODE_FIFO_KHR,
        .clipped = VK_TRUE,
    };
    if (api.createSwapchain(device, &swapchain_info, NULL, &swapchain) != VK_SUCCESS ||
        swapchain == VK_NULL_HANDLE) {
        exit_code = 26;
        error_detail = "swapchain-create-failed";
        goto cleanup;
    }

    uint32_t image_count = 0;
    if (api.getSwapchainImages(device, swapchain, &image_count, NULL) != VK_SUCCESS ||
        image_count == 0 || image_count > MAX_SWAPCHAIN_IMAGES) {
        exit_code = 27;
        error_detail = "swapchain-image-count-invalid";
        goto cleanup;
    }
    VkImage images[MAX_SWAPCHAIN_IMAGES] = {0};
    if (api.getSwapchainImages(device, swapchain, &image_count, images) != VK_SUCCESS) {
        exit_code = 28;
        error_detail = "swapchain-image-enumeration-failed";
        goto cleanup;
    }
    uint32_t image_index = 0;
    if (api.acquireNextImage(
            device,
            swapchain,
            UINT64_MAX,
            VK_NULL_HANDLE,
            VK_NULL_HANDLE,
            &image_index) != VK_SUCCESS || image_index >= image_count) {
        exit_code = 29;
        error_detail = "swapchain-acquire-failed";
        goto cleanup;
    }

    const VkCommandPoolCreateInfo pool_info = {
        .sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,
        .flags = VK_COMMAND_POOL_CREATE_TRANSIENT_BIT,
        .queueFamilyIndex = queue_family_index,
    };
    if (api.createCommandPool(device, &pool_info, NULL, &command_pool) != VK_SUCCESS ||
        command_pool == VK_NULL_HANDLE) {
        exit_code = 30;
        error_detail = "command-pool-create-failed";
        goto cleanup;
    }
    VkCommandBuffer command_buffer = VK_NULL_HANDLE;
    const VkCommandBufferAllocateInfo command_allocate_info = {
        .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
        .commandPool = command_pool,
        .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY,
        .commandBufferCount = 1,
    };
    if (api.allocateCommandBuffers(device, &command_allocate_info, &command_buffer) != VK_SUCCESS ||
        command_buffer == VK_NULL_HANDLE) {
        exit_code = 31;
        error_detail = "command-buffer-allocate-failed";
        goto cleanup;
    }
    const VkCommandBufferBeginInfo begin_info = {
        .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,
        .flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT,
    };
    if (api.beginCommandBuffer(command_buffer, &begin_info) != VK_SUCCESS) {
        exit_code = 32;
        error_detail = "command-buffer-begin-failed";
        goto cleanup;
    }
    const VkImageSubresourceRange image_range = {
        .aspectMask = VK_IMAGE_ASPECT_COLOR_BIT,
        .baseMipLevel = 0,
        .levelCount = 1,
        .baseArrayLayer = 0,
        .layerCount = 1,
    };
    const VkImageMemoryBarrier to_transfer = {
        .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
        .srcAccessMask = 0,
        .dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT,
        .oldLayout = VK_IMAGE_LAYOUT_UNDEFINED,
        .newLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
        .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
        .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
        .image = images[image_index],
        .subresourceRange = image_range,
    };
    api.cmdPipelineBarrier(
        command_buffer,
        VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
        VK_PIPELINE_STAGE_TRANSFER_BIT,
        0,
        0,
        NULL,
        0,
        NULL,
        1,
        &to_transfer);
    const VkClearColorValue clear_color = {.float32 = {0.2f, 0.4f, 0.8f, 1.0f}};
    api.cmdClearColorImage(
        command_buffer,
        images[image_index],
        VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
        &clear_color,
        1,
        &image_range);
    const VkImageMemoryBarrier to_present = {
        .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
        .srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT,
        .dstAccessMask = 0,
        .oldLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
        .newLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR,
        .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
        .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
        .image = images[image_index],
        .subresourceRange = image_range,
    };
    api.cmdPipelineBarrier(
        command_buffer,
        VK_PIPELINE_STAGE_TRANSFER_BIT,
        VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
        0,
        0,
        NULL,
        0,
        NULL,
        1,
        &to_present);
    if (api.endCommandBuffer(command_buffer) != VK_SUCCESS) {
        exit_code = 33;
        error_detail = "command-buffer-end-failed";
        goto cleanup;
    }
    const VkSubmitInfo submit_info = {
        .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO,
        .commandBufferCount = 1,
        .pCommandBuffers = &command_buffer,
    };
    if (api.queueSubmit(queue, 1, &submit_info, VK_NULL_HANDLE) != VK_SUCCESS ||
        api.queueWaitIdle(queue) != VK_SUCCESS) {
        exit_code = 34;
        error_detail = "frame-submit-failed";
        goto cleanup;
    }
    const VkPresentInfoKHR present_info = {
        .sType = VK_STRUCTURE_TYPE_PRESENT_INFO_KHR,
        .swapchainCount = 1,
        .pSwapchains = &swapchain,
        .pImageIndices = &image_index,
    };
    if (api.queuePresent(queue, &present_info) != VK_SUCCESS ||
        api.deviceWaitIdle(device) != VK_SUCCESS) {
        exit_code = 35;
        error_detail = "frame-present-failed";
        goto cleanup;
    }
    exit_code = 0;
    error_detail = NULL;

cleanup:
    if (device != VK_NULL_HANDLE && api.deviceWaitIdle != NULL) {
        api.deviceWaitIdle(device);
    }
    if (device != VK_NULL_HANDLE && command_pool != VK_NULL_HANDLE &&
        api.destroyCommandPool != NULL) {
        api.destroyCommandPool(device, command_pool, NULL);
    }
    if (device != VK_NULL_HANDLE && swapchain != VK_NULL_HANDLE &&
        api.destroySwapchain != NULL) {
        api.destroySwapchain(device, swapchain, NULL);
    }
    if (device != VK_NULL_HANDLE && api.deviceWaitIdle != NULL) {
        api.deviceWaitIdle(device);
    }
    if (device != VK_NULL_HANDLE && api.destroyDevice != NULL) {
        api.destroyDevice(device, NULL);
        if (instance != VK_NULL_HANDLE && api.enumeratePhysicalDevices != NULL) {
            uint32_t barrier_count = 0;
            api.enumeratePhysicalDevices(instance, &barrier_count, NULL);
        }
    }
    if (instance != VK_NULL_HANDLE && surface != VK_NULL_HANDLE && api.destroySurface != NULL) {
        api.destroySurface(instance, surface, NULL);
    }
    if (instance != VK_NULL_HANDLE && api.destroyInstance != NULL) {
        api.destroyInstance(instance, NULL);
    }
    if (exit_code != 0) return fail(exit_code, error_detail);

    uint32_t completion_version = 0;
    if (enumerate_version(&completion_version) != VK_SUCCESS ||
        completion_version != api_version) {
        return fail(36, "completion-barrier-failed");
    }
    printf(
        "ANDROID_PORT_VORTEK_CONTEXT_OK interface=%u api=0x%08x\n",
        interface_version,
        api_version);
    printf(
        "ANDROID_PORT_VORTEK_FRAME_OK window=%u size=%ux%u rgba=51,102,204,255\n",
        DIAGNOSTIC_WINDOW_ID,
        frame_width,
        frame_height);
    fflush(stdout);
    return 0;
}
