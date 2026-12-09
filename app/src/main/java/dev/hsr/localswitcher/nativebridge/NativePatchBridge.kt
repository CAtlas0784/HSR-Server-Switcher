package dev.hsr.localswitcher.nativebridge

/**
 * JNI bridge to libhsrswitcher.so for locating mapped .so modules and applying user-supplied RVA patches.
 */
object NativePatchBridge {
    val isLoaded: Boolean by lazy {
        try {
            System.loadLibrary("hsrswitcher")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    @JvmStatic
    external fun nativeFindModuleBase(moduleName: String): Long

    @JvmStatic
    external fun nativeApplyHexPatch(moduleName: String, rva: Long, hexBytes: String): Boolean
}
