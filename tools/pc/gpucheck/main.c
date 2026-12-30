// SPDX-License-Identifier: GPL-3.0-or-later
// Lists this PC's GPUs and whether each driver has what the GPU path needs: the Vulkan version,
// extensions, features, limits, queue family and memory types metal2vulkan's runtime requires
// (its floor.rs at the commit in gpu/sources.lock). Reads only; changes and sends nothing.
// A pass says the driver offers them, not that iOS was drawn with it.
#define VK_NO_PROTOTYPES
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <vulkan/vulkan.h>
#ifdef _WIN32
#include <windows.h>
#else
#include <dlfcn.h>
#endif

static PFN_vkGetInstanceProcAddr gipa;
static int missing;
static void miss(const char* what) { printf("   MISSING: %s\n", what); missing++; }
#define NEED(x) if (!(x)) miss(#x);
#define LIMIT(x, n) if ((x) < (n)) { char b[200]; snprintf(b, sizeof b, "%s is %u, needs %u", #x, (unsigned)(x), (unsigned)(n)); miss(b); }
#define LOAD(i, n) PFN_##n n = (PFN_##n)gipa(i, #n)

static int check(VkInstance in, VkPhysicalDevice d) {
    LOAD(in, vkGetPhysicalDeviceProperties); LOAD(in, vkGetPhysicalDeviceProperties2);
    LOAD(in, vkGetPhysicalDeviceFeatures2); LOAD(in, vkEnumerateDeviceExtensionProperties);
    LOAD(in, vkGetPhysicalDeviceQueueFamilyProperties); LOAD(in, vkGetPhysicalDeviceMemoryProperties);
    missing = 0;
    VkPhysicalDeviceProperties base; vkGetPhysicalDeviceProperties(d, &base);
    printf("GPU: %s\n   Vulkan %u.%u.%u, ids %04x:%04x, driver %08x\n", base.deviceName, VK_API_VERSION_MAJOR(base.apiVersion),
           VK_API_VERSION_MINOR(base.apiVersion), VK_API_VERSION_PATCH(base.apiVersion), base.vendorID, base.deviceID, base.driverVersion);
    if (base.apiVersion < VK_API_VERSION_1_3) { miss("Vulkan 1.3"); return 0; }
    uint32_t n = 0; vkEnumerateDeviceExtensionProperties(d, NULL, &n, NULL);
    VkExtensionProperties* e = calloc(n + 1, sizeof *e); vkEnumerateDeviceExtensionProperties(d, NULL, &n, e);
    int swap = 0, lines = 0, host = 0;
    for (uint32_t i = 0; i < n; i++) {
        swap |= !strcmp(e[i].extensionName, "VK_KHR_swapchain"); lines |= !strcmp(e[i].extensionName, "VK_EXT_line_rasterization");
        host |= !strcmp(e[i].extensionName, "VK_EXT_external_memory_host");
    }
    free(e);
    if (!swap) miss("VK_KHR_swapchain");
    if (!lines) miss("VK_EXT_line_rasterization");
    printf("   shares memory with the emulator (VK_EXT_external_memory_host): %s\n", host ? "yes" : "no");
    VkPhysicalDeviceLineRasterizationFeaturesEXT line = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_LINE_RASTERIZATION_FEATURES_EXT};
    VkPhysicalDeviceVulkan13Features v13 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES, lines ? &line : NULL};
    VkPhysicalDeviceVulkan12Features v12 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES, &v13};
    VkPhysicalDeviceVulkan11Features v11 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_1_FEATURES, &v12};
    VkPhysicalDeviceFeatures2 core = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2, &v11};
    vkGetPhysicalDeviceFeatures2(d, &core);
    NEED(v12.bufferDeviceAddress)
    NEED(core.features.shaderInt64)
    NEED(v12.runtimeDescriptorArray)
    NEED(v12.descriptorBindingPartiallyBound)
    NEED(v12.descriptorBindingUpdateUnusedWhilePending)
    NEED(v12.descriptorBindingSampledImageUpdateAfterBind)
    NEED(v12.descriptorBindingStorageImageUpdateAfterBind)
    NEED(core.features.shaderSampledImageArrayDynamicIndexing)
    NEED(core.features.shaderStorageImageArrayDynamicIndexing)
    NEED(v12.shaderSampledImageArrayNonUniformIndexing)
    NEED(v12.shaderStorageImageArrayNonUniformIndexing)
    NEED(v12.descriptorBindingUniformTexelBufferUpdateAfterBind)
    NEED(v12.descriptorBindingStorageTexelBufferUpdateAfterBind)
    NEED(v12.shaderUniformTexelBufferArrayDynamicIndexing)
    NEED(v12.shaderStorageTexelBufferArrayDynamicIndexing)
    NEED(v12.shaderUniformTexelBufferArrayNonUniformIndexing)
    NEED(v12.shaderStorageTexelBufferArrayNonUniformIndexing)
    NEED(core.features.shaderStorageImageWriteWithoutFormat)
    NEED(core.features.shaderStorageImageExtendedFormats)
    NEED(core.features.samplerAnisotropy)
    NEED(v12.samplerMirrorClampToEdge)
    NEED(core.features.shaderImageGatherExtended)
    NEED(core.features.shaderInt16)
    NEED(v12.shaderInt8)
    NEED(v12.scalarBlockLayout)
    NEED(v12.uniformBufferStandardLayout)
    NEED(v12.vulkanMemoryModel)
    NEED(v12.vulkanMemoryModelDeviceScope)
    NEED(v13.subgroupSizeControl)
    NEED(v13.computeFullSubgroups)
    NEED(v13.robustImageAccess)
    NEED(core.features.independentBlend)
    NEED(core.features.fragmentStoresAndAtomics)
    NEED(line.bresenhamLines)
    NEED(core.features.fullDrawIndexUint32)
    NEED(core.features.imageCubeArray)
    NEED(core.features.depthBiasClamp)
    NEED(core.features.drawIndirectFirstInstance)
    NEED(core.features.depthClamp)
    NEED(core.features.tessellationShader)
    NEED(v12.shaderOutputLayer)
    NEED(core.features.largePoints)
    NEED(core.features.sampleRateShading)
    NEED(core.features.occlusionQueryPrecise)
    NEED(v11.multiview)
    NEED(v11.shaderDrawParameters)
    NEED(v12.shaderSubgroupExtendedTypes)
    NEED(v13.shaderDemoteToHelperInvocation)
    NEED(v13.shaderTerminateInvocation)
    NEED(v13.shaderZeroInitializeWorkgroupMemory)
    NEED(v12.timelineSemaphore)
    NEED(v12.hostQueryReset)
    NEED(v13.synchronization2)
    NEED(v13.maintenance4)
    NEED(v13.dynamicRendering)
    NEED(v13.pipelineCreationCacheControl)
    VkPhysicalDeviceVulkan12Properties p12 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_PROPERTIES};
    VkPhysicalDeviceProperties2 p = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2, &p12};
    vkGetPhysicalDeviceProperties2(d, &p);
    VkPhysicalDeviceLimits lim = p.properties.limits;
    LIMIT(p12.maxPerStageDescriptorUpdateAfterBindSampledImages, 196608u)
    LIMIT(p12.maxDescriptorSetUpdateAfterBindSampledImages, 196608u)
    LIMIT(p12.maxPerStageDescriptorUpdateAfterBindStorageImages, 196608u)
    LIMIT(p12.maxDescriptorSetUpdateAfterBindStorageImages, 196608u)
    LIMIT(p12.maxPerStageDescriptorUpdateAfterBindSamplers, 24000u)
    LIMIT(p12.maxDescriptorSetUpdateAfterBindSamplers, 24000u)
    LIMIT(lim.maxSamplerAllocationCount, 4000u)
    LIMIT(p12.maxPerStageUpdateAfterBindResources, 393224u)
    LIMIT(p12.maxUpdateAfterBindDescriptorsInAllPools, 417216u)
    LIMIT(lim.maxComputeWorkGroupInvocations, 1024u)
    LIMIT(lim.maxComputeWorkGroupSize[0], 1024u)
    LIMIT(lim.maxComputeWorkGroupSize[1], 1024u)
    LIMIT(lim.maxComputeWorkGroupSize[2], 64u)
    LIMIT(lim.timestampComputeAndGraphics, 1u)
    LIMIT(lim.standardSampleLocations, 1u)
    LIMIT(lim.maxColorAttachments, 8u)
    LIMIT(lim.maxFragmentOutputAttachments, 8u)
    VkQueueFamilyProperties q[32]; uint32_t qn = 32; vkGetPhysicalDeviceQueueFamilyProperties(d, &qn, q);
    int family = -1;
    for (uint32_t i = 0; i < qn && family < 0; i++)
        if ((q[i].queueFlags & (VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_COMPUTE_BIT)) == (VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_COMPUTE_BIT)) family = (int)i;
    if (family < 0) miss("a queue for graphics and compute"); else LIMIT(q[family].timestampValidBits, 36u)
    VkPhysicalDeviceMemoryProperties mem; vkGetPhysicalDeviceMemoryProperties(d, &mem);
    VkMemoryPropertyFlags kinds[2] = {VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_CACHED_BIT,
        VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT | VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT};
    for (int k = 0; k < 2; k++) {
        int found = 0;
        for (uint32_t i = 0; i < mem.memoryTypeCount; i++) found |= (mem.memoryTypes[i].propertyFlags & kinds[k]) == kinds[k];
        if (!found) miss(k ? "GPU memory the CPU can write" : "cached shared memory");
    }
    return !missing;
}

int main(void) {
    puts("iDroid PC graphics check (reads only, sends nothing)\n");
#ifdef _WIN32
    HMODULE lib = LoadLibraryExA("vulkan-1.dll", NULL, LOAD_LIBRARY_SEARCH_SYSTEM32);
    if (lib) gipa = (PFN_vkGetInstanceProcAddr)(void*)GetProcAddress(lib, "vkGetInstanceProcAddr");
#else
    void* lib = dlopen("libvulkan.so.1", RTLD_NOW);
    if (lib) gipa = (PFN_vkGetInstanceProcAddr)dlsym(lib, "vkGetInstanceProcAddr");
#endif
    int good = 0;
    if (!gipa) puts("RESULT: NO, there is no Vulkan driver on this PC.");
    else {
        LOAD(NULL, vkCreateInstance);
        VkApplicationInfo app = {VK_STRUCTURE_TYPE_APPLICATION_INFO}; app.apiVersion = VK_API_VERSION_1_3;
        VkInstanceCreateInfo ci = {VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO}; ci.pApplicationInfo = &app;
        VkInstance in; VkResult r = vkCreateInstance(&ci, NULL, &in);
        if (r) printf("RESULT: NO, Vulkan did not start (%d).\n", r);
        else {
            LOAD(in, vkEnumeratePhysicalDevices);
            VkPhysicalDevice d[16]; uint32_t n = 16; vkEnumeratePhysicalDevices(in, &n, d);
            for (uint32_t i = 0; i < n; i++) { int ok = check(in, d[i]); printf("   => %s\n\n", ok ? "has everything needed" : "NOT enough"); good |= ok; }
            printf("RESULT: %s\n", good ? "YES, a GPU here has what is needed." : "NO, no GPU here has what is needed.");
        }
    }
#ifdef _WIN32
    puts("\nPress Enter to close."); getchar();
#endif
    return !good;
}
