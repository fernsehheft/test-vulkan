package io.github.fernsehheft.pyroclast.core;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.vulkan.VK13.*;

import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.lwjgl.PointerBuffer;
import org.lwjgl.glfw.GLFWVulkan;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocatorCreateInfo;
import org.lwjgl.util.vma.VmaVulkanFunctions;
import org.lwjgl.vulkan.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Owns the Vulkan instance, surface, device, graphics queue and memory allocator. */
public final class VulkanContext implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");
    private static final String VALIDATION_LAYER = "VK_LAYER_KHRONOS_validation";
    private static final int MAX_DEBUG_MESSAGES = 10;

    public final VkInstance instance;
    public final long surface;
    public final VkPhysicalDevice physicalDevice;
    public final VkDevice device;
    public final VkQueue queue;
    /** Held while something is given to {@link #queue}, because a second thread presents. */
    final Object queueLock = new Object();
    public final int queueFamily;
    public final long allocator;

    public final String deviceName;
    public final String vendorName;
    public final String driverVersion;
    public final String apiVersion;
    public final int maxTextureSize;
    public final int uniformAlignment;
    public final int maxColorAttachments;
    public final int storageAlignment;
    public final int texelBufferAlignment;
    public final long maxTexelBufferElements;
    public final float maxAnisotropy;
    public final float timestampPeriod;
    public final boolean debug;
    /** True when one indirect draw call can draw many meshes with their own instance index. */
    public boolean multiDrawIndirect;
    /** True when vertex shader outputs can be written to buffers. */
    public boolean transformFeedback;
    /** True when the color attachments of a draw may be blended in different ways. */
    public boolean independentBlend;
    public boolean geometryShader;

    private final long debugMessenger;
    private final VkDebugUtilsMessengerCallbackEXT debugCallback;
    private final List<String> debugMessages = new ArrayList<>();

    public VulkanContext(long window, boolean requestDebug) {
        if (!GLFWVulkan.glfwVulkanSupported()) {
            throw new VulkanException("No Vulkan driver was found. Pyroclast needs a GPU and driver with Vulkan 1.3.");
        }
        try (MemoryStack stack = stackPush()) {
            this.debug = requestDebug && hasValidationLayer(stack);
            if (requestDebug && !debug) {
                LOGGER.warn("Vulkan validation was requested but {} is not installed", VALIDATION_LAYER);
            }
            this.debugCallback = debug ? VkDebugUtilsMessengerCallbackEXT.create(this::onDebugMessage) : null;
            this.instance = createInstance(stack);
            this.debugMessenger = debug ? createMessenger(stack) : NULL;

            LongBuffer handle = stack.mallocLong(1);
            VulkanException.check(GLFWVulkan.glfwCreateWindowSurface(instance, window, null, handle), "glfwCreateWindowSurface");
            this.surface = handle.get(0);

            Candidate chosen = chooseDevice(stack);
            this.physicalDevice = chosen.device;
            this.queueFamily = chosen.queueFamily;

            VkPhysicalDeviceProperties props = VkPhysicalDeviceProperties.malloc(stack);
            vkGetPhysicalDeviceProperties(physicalDevice, props);
            this.deviceName = props.deviceNameString();
            this.vendorName = vendorName(props.vendorID());
            this.driverVersion = driverVersion(props.vendorID(), props.driverVersion());
            this.apiVersion = VK_API_VERSION_MAJOR(props.apiVersion()) + "." + VK_API_VERSION_MINOR(props.apiVersion())
                    + "." + VK_API_VERSION_PATCH(props.apiVersion());
            this.maxTextureSize = props.limits().maxImageDimension2D();
            this.uniformAlignment = (int) props.limits().minUniformBufferOffsetAlignment();
            this.maxColorAttachments = props.limits().maxColorAttachments();
            this.storageAlignment = (int) props.limits().minStorageBufferOffsetAlignment();
            this.texelBufferAlignment = (int) props.limits().minTexelBufferOffsetAlignment();
            this.maxTexelBufferElements = Integer.toUnsignedLong(props.limits().maxTexelBufferElements());
            this.maxAnisotropy = props.limits().maxSamplerAnisotropy();
            this.timestampPeriod = props.limits().timestampPeriod();

            this.device = createDevice(stack);
            PointerBuffer queueHandle = stack.mallocPointer(1);
            vkGetDeviceQueue(device, queueFamily, 0, queueHandle);
            this.queue = new VkQueue(queueHandle.get(0), device);

            VmaAllocatorCreateInfo info = VmaAllocatorCreateInfo.calloc(stack)
                    .physicalDevice(physicalDevice)
                    .device(device)
                    .instance(instance)
                    .vulkanApiVersion(VK_API_VERSION_1_3)
                    .pVulkanFunctions(VmaVulkanFunctions.calloc(stack).set(instance, device));
            PointerBuffer allocatorHandle = stack.mallocPointer(1);
            VulkanException.check(Vma.vmaCreateAllocator(info, allocatorHandle), "vmaCreateAllocator");
            this.allocator = allocatorHandle.get(0);
        }
        LOGGER.info("Vulkan {} on {} (driver {})", apiVersion, deviceName, driverVersion);
    }

    private static boolean hasValidationLayer(MemoryStack stack) {
        IntBuffer count = stack.mallocInt(1);
        vkEnumerateInstanceLayerProperties(count, null);
        VkLayerProperties.Buffer layers = VkLayerProperties.malloc(count.get(0));
        try {
            vkEnumerateInstanceLayerProperties(count, layers);
            return layers.stream().anyMatch(l -> l.layerNameString().equals(VALIDATION_LAYER));
        } finally {
            layers.free();
        }
    }

    private VkInstance createInstance(MemoryStack stack) {
        VkApplicationInfo app = VkApplicationInfo.calloc(stack).sType$Default()
                .pApplicationName(stack.UTF8("Minecraft"))
                .pEngineName(stack.UTF8("Pyroclast"))
                .apiVersion(VK_API_VERSION_1_3);
        PointerBuffer required = GLFWVulkan.glfwGetRequiredInstanceExtensions();
        if (required == null) {
            throw new VulkanException("This system cannot present Vulkan images to a window");
        }
        PointerBuffer extensions = stack.mallocPointer(required.remaining() + 1);
        extensions.put(required);
        VkInstanceCreateInfo info = VkInstanceCreateInfo.calloc(stack).sType$Default().pApplicationInfo(app);
        if (debug) {
            extensions.put(stack.UTF8(EXTDebugUtils.VK_EXT_DEBUG_UTILS_EXTENSION_NAME));
            info.ppEnabledLayerNames(stack.pointers(stack.UTF8(VALIDATION_LAYER)));
            info.pNext(messengerInfo(stack).address());
        }
        info.ppEnabledExtensionNames(extensions.flip());
        PointerBuffer handle = stack.mallocPointer(1);
        int result = vkCreateInstance(info, null, handle);
        if (result == VK_ERROR_INCOMPATIBLE_DRIVER) {
            throw new VulkanException("The graphics driver does not support Vulkan 1.3. Please update it.", result);
        }
        VulkanException.check(result, "vkCreateInstance");
        return new VkInstance(handle.get(0), info);
    }

    private VkDebugUtilsMessengerCreateInfoEXT messengerInfo(MemoryStack stack) {
        return VkDebugUtilsMessengerCreateInfoEXT.calloc(stack).sType$Default()
                .messageSeverity(EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT
                        | EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_SEVERITY_WARNING_BIT_EXT)
                .messageType(EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_TYPE_VALIDATION_BIT_EXT
                        | EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_TYPE_GENERAL_BIT_EXT)
                .pfnUserCallback(debugCallback);
    }

    private long createMessenger(MemoryStack stack) {
        LongBuffer handle = stack.mallocLong(1);
        VulkanException.check(EXTDebugUtils.vkCreateDebugUtilsMessengerEXT(instance, messengerInfo(stack), null, handle),
                "vkCreateDebugUtilsMessengerEXT");
        return handle.get(0);
    }

    private int onDebugMessage(int severity, int type, long data, long user) {
        String message = VkDebugUtilsMessengerCallbackDataEXT.create(data).pMessageString();
        boolean error = (severity & EXTDebugUtils.VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT) != 0;
        if (error) LOGGER.error("[validation] {}", message);
        else LOGGER.warn("[validation] {}", message);
        synchronized (debugMessages) {
            if (debugMessages.size() == MAX_DEBUG_MESSAGES) debugMessages.remove(0);
            debugMessages.add(message);
        }
        return VK_FALSE;
    }

    public List<String> lastDebugMessages() {
        synchronized (debugMessages) {
            return List.copyOf(debugMessages);
        }
    }

    private record Candidate(VkPhysicalDevice device, int queueFamily, int score) {}

    private Candidate chooseDevice(MemoryStack stack) {
        IntBuffer count = stack.mallocInt(1);
        VulkanException.check(vkEnumeratePhysicalDevices(instance, count, null), "vkEnumeratePhysicalDevices");
        PointerBuffer handles = stack.mallocPointer(count.get(0));
        VulkanException.check(vkEnumeratePhysicalDevices(instance, count, handles), "vkEnumeratePhysicalDevices");

        Candidate best = null;
        List<String> rejected = new ArrayList<>();
        for (int i = 0; i < handles.capacity(); i++) {
            VkPhysicalDevice candidate = new VkPhysicalDevice(handles.get(i), instance);
            try (MemoryStack frame = stack.push()) {
                VkPhysicalDeviceProperties props = VkPhysicalDeviceProperties.malloc(frame);
                vkGetPhysicalDeviceProperties(candidate, props);
                String problem = null;
                int family = findQueueFamily(candidate, frame);
                if (props.apiVersion() < VK_API_VERSION_1_3) problem = "no Vulkan 1.3";
                else if (family < 0) problem = "cannot present to the window";
                else {
                    Set<String> missing = new HashSet<>(requiredDeviceExtensions());
                    missing.removeAll(deviceExtensions(candidate, frame));
                    if (!missing.isEmpty()) problem = "missing " + missing;
                }
                if (problem != null) {
                    rejected.add(props.deviceNameString() + ": " + problem);
                    continue;
                }
                int score = switch (props.deviceType()) {
                    case VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU -> 3;
                    case VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU -> 2;
                    case VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU -> 1;
                    default -> 0;
                };
                if (best == null || score > best.score) best = new Candidate(candidate, family, score);
            }
        }
        if (best == null) {
            throw new VulkanException("No usable GPU was found for Pyroclast. Checked: " + rejected);
        }
        return best;
    }

    private int findQueueFamily(VkPhysicalDevice candidate, MemoryStack stack) {
        IntBuffer count = stack.mallocInt(1);
        vkGetPhysicalDeviceQueueFamilyProperties(candidate, count, null);
        VkQueueFamilyProperties.Buffer families = VkQueueFamilyProperties.malloc(count.get(0), stack);
        vkGetPhysicalDeviceQueueFamilyProperties(candidate, count, families);
        IntBuffer supported = stack.mallocInt(1);
        for (int i = 0; i < families.capacity(); i++) {
            if ((families.get(i).queueFlags() & VK_QUEUE_GRAPHICS_BIT) == 0) continue;
            KHRSurface.vkGetPhysicalDeviceSurfaceSupportKHR(candidate, i, surface, supported);
            if (supported.get(0) == VK_TRUE) return i;
        }
        return -1;
    }

    private static List<String> requiredDeviceExtensions() {
        return List.of(KHRSwapchain.VK_KHR_SWAPCHAIN_EXTENSION_NAME, KHRPushDescriptor.VK_KHR_PUSH_DESCRIPTOR_EXTENSION_NAME);
    }

    private static Set<String> deviceExtensions(VkPhysicalDevice candidate, MemoryStack stack) {
        IntBuffer count = stack.mallocInt(1);
        vkEnumerateDeviceExtensionProperties(candidate, (String) null, count, null);
        VkExtensionProperties.Buffer buffer = VkExtensionProperties.malloc(count.get(0));
        try {
            vkEnumerateDeviceExtensionProperties(candidate, (String) null, count, buffer);
            Set<String> names = new HashSet<>();
            buffer.forEach(e -> names.add(e.extensionNameString()));
            return names;
        } finally {
            buffer.free();
        }
    }

    private VkDevice createDevice(MemoryStack stack) {
        VkPhysicalDeviceFeatures available = VkPhysicalDeviceFeatures.malloc(stack);
        vkGetPhysicalDeviceFeatures(physicalDevice, available);

        // Optional features are passed through, so weaker GPUs still start.
        VkPhysicalDeviceVulkan13Features v13 = VkPhysicalDeviceVulkan13Features.calloc(stack).sType$Default()
                .dynamicRendering(true)
                .synchronization2(true);
        VkPhysicalDeviceVulkan12Features v12 = VkPhysicalDeviceVulkan12Features.calloc(stack).sType$Default()
                .timelineSemaphore(true)
                .pNext(v13.address());
        // Part of every Vulkan 1.3 desktop driver; gives shaders gl_DrawID and gl_BaseInstance.
        VkPhysicalDeviceVulkan11Features v11 = VkPhysicalDeviceVulkan11Features.calloc(stack).sType$Default()
                .shaderDrawParameters(true)
                .pNext(v12.address());
        VkPhysicalDeviceFeatures2 features = VkPhysicalDeviceFeatures2.calloc(stack).sType$Default().pNext(v11.address());
        features.features()
                .samplerAnisotropy(available.samplerAnisotropy())
                .logicOp(available.logicOp())
                .fillModeNonSolid(available.fillModeNonSolid())
                .wideLines(available.wideLines())
                .largePoints(available.largePoints())
                .multiDrawIndirect(available.multiDrawIndirect())
                // For shader packs.
                .independentBlend(available.independentBlend())
                .geometryShader(available.geometryShader())
                .fragmentStoresAndAtomics(available.fragmentStoresAndAtomics())
                .vertexPipelineStoresAndAtomics(available.vertexPipelineStoresAndAtomics())
                .shaderImageGatherExtended(available.shaderImageGatherExtended())
                .shaderStorageImageExtendedFormats(available.shaderStorageImageExtendedFormats())
                .shaderStorageImageReadWithoutFormat(available.shaderStorageImageReadWithoutFormat())
                .shaderStorageImageWriteWithoutFormat(available.shaderStorageImageWriteWithoutFormat())
                .drawIndirectFirstInstance(available.drawIndirectFirstInstance());

        independentBlend = available.independentBlend();
        geometryShader = available.geometryShader();
        multiDrawIndirect = available.multiDrawIndirect() && available.drawIndirectFirstInstance();

        Set<String> present = deviceExtensions(physicalDevice, stack);
        VkPhysicalDeviceTransformFeedbackFeaturesEXT feedback = VkPhysicalDeviceTransformFeedbackFeaturesEXT.calloc(stack).sType$Default();
        if (present.contains(EXTTransformFeedback.VK_EXT_TRANSFORM_FEEDBACK_EXTENSION_NAME)) {
            vkGetPhysicalDeviceFeatures2(physicalDevice, VkPhysicalDeviceFeatures2.calloc(stack).sType$Default().pNext(feedback.address()));
            transformFeedback = feedback.transformFeedback();
            feedback.geometryStreams(false);
            if (transformFeedback) v13.pNext(feedback.address());
        }

        PointerBuffer extensions = stack.mallocPointer(requiredDeviceExtensions().size() + 1);
        if (transformFeedback) extensions.put(stack.UTF8(EXTTransformFeedback.VK_EXT_TRANSFORM_FEEDBACK_EXTENSION_NAME));
        requiredDeviceExtensions().forEach(name -> extensions.put(stack.UTF8(name)));
        VkDeviceQueueCreateInfo.Buffer queues = VkDeviceQueueCreateInfo.calloc(1, stack).sType$Default()
                .queueFamilyIndex(queueFamily)
                .pQueuePriorities(stack.floats(1f));
        VkDeviceCreateInfo info = VkDeviceCreateInfo.calloc(stack).sType$Default()
                .pNext(features.address())
                .pQueueCreateInfos(queues)
                .ppEnabledExtensionNames(extensions.flip());
        PointerBuffer handle = stack.mallocPointer(1);
        VulkanException.check(vkCreateDevice(physicalDevice, info, null, handle), "vkCreateDevice");
        return new VkDevice(handle.get(0), physicalDevice, info, VK_API_VERSION_1_3);
    }

    private static String vendorName(int id) {
        return switch (id) {
            case 0x10DE -> "NVIDIA Corporation";
            case 0x1002 -> "AMD";
            case 0x8086 -> "Intel";
            case 0x106B -> "Apple";
            case 0x10005 -> "Mesa";
            default -> String.format("0x%04X", id);
        };
    }

    private static String driverVersion(int vendor, int v) {
        if (vendor == 0x10DE) {
            return (v >>> 22) + "." + String.format("%02d", (v >>> 14) & 0xFF);
        }
        return VK_VERSION_MAJOR(v) + "." + VK_VERSION_MINOR(v) + "." + VK_VERSION_PATCH(v);
    }

    public void waitIdle() {
        synchronized (queueLock) {
            vkDeviceWaitIdle(device);
        }
    }

    /**
     * For the end of the program: detaches from the window and leaves everything else to the driver, which frees it
     * together with the process. Destroying the device would require that no object of it is left.
     */
    public void abandon() {
        waitIdle();
        KHRSurface.vkDestroySurfaceKHR(instance, surface, null);
    }

    @Override
    public void close() {
        Vma.vmaDestroyAllocator(allocator);
        vkDestroyDevice(device, null);
        KHRSurface.vkDestroySurfaceKHR(instance, surface, null);
        if (debugMessenger != NULL) EXTDebugUtils.vkDestroyDebugUtilsMessengerEXT(instance, debugMessenger, null);
        vkDestroyInstance(instance, null);
        if (debugCallback != null) debugCallback.free();
    }
}
