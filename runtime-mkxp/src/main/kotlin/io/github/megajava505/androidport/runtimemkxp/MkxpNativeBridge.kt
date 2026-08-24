package io.github.megajava505.androidport.runtimemkxp

internal data class MkxpNativeCapability(
    val bootstrapProtocol: Int,
    val runtimeVersion: String,
    val abi: String,
    val engineLinked: Boolean,
    val engineApiVersion: Int,
)

internal data class MkxpNativeExpectation(
    val runtimeVersion: String,
    val supportedAbis: Set<String>,
    val bootstrapProtocol: Int = 1,
    val engineApiVersion: Int = 1,
)

internal data class MkxpNativeValidation(val launchable: Boolean, val code: String)

internal fun validateMkxpNativeContract(
    loaded: Boolean,
    capability: MkxpNativeCapability?,
    expectation: MkxpNativeExpectation,
): MkxpNativeValidation = when {
    !loaded || capability == null -> MkxpNativeValidation(false, "native-bootstrap-unavailable")
    capability.bootstrapProtocol != expectation.bootstrapProtocol -> MkxpNativeValidation(false, "native-protocol-mismatch")
    capability.runtimeVersion != expectation.runtimeVersion -> MkxpNativeValidation(false, "native-version-mismatch")
    capability.abi !in expectation.supportedAbis -> MkxpNativeValidation(false, "native-abi-unsupported")
    !capability.engineLinked -> MkxpNativeValidation(false, "native-engine-unavailable")
    capability.engineApiVersion != expectation.engineApiVersion -> MkxpNativeValidation(false, "native-engine-api-mismatch")
    else -> MkxpNativeValidation(true, "native-engine-ready")
}

internal object MkxpNativeBridge {
    private val loaded = runCatching { System.loadLibrary("mkxp_runtime") }.isSuccess
    private val expectation = MkxpNativeExpectation(
        runtimeVersion = BuildConfig.RUNTIME_VERSION,
        supportedAbis = setOf("arm64-v8a", "x86_64"),
    )
    val capability: MkxpNativeCapability? = if (loaded) runCatching {
        MkxpNativeCapability(
            nativeBootstrapProtocol(),
            nativeRuntimeVersion(),
            nativeAbi(),
            nativeEngineLinked(),
            nativeEngineApiVersion(),
        )
    }.getOrNull() else null
    val validation: MkxpNativeValidation = validateMkxpNativeContract(loaded, capability, expectation)
    val available: Boolean get() = validation.launchable

    fun run(gameRoot: String, generation: Int, encoding: String, arguments: Array<String>): Int {
        check(validation.launchable) { validation.code }
        require(generation in 1..3) { "unsupported RGSS generation" }
        return nativeRun(gameRoot, generation, encoding, arguments)
    }

    fun consumeSdlExitCode(): Int? = nativeConsumeSdlExitCode().takeUnless { it == SDL_ENGINE_NOT_RUN }

    @JvmStatic private external fun nativeBootstrapProtocol(): Int
    @JvmStatic private external fun nativeRuntimeVersion(): String
    @JvmStatic private external fun nativeAbi(): String
    @JvmStatic private external fun nativeEngineLinked(): Boolean
    @JvmStatic private external fun nativeEngineApiVersion(): Int
    @JvmStatic private external fun nativeRun(gameRoot: String, generation: Int, encoding: String, arguments: Array<String>): Int
    @JvmStatic private external fun nativeConsumeSdlExitCode(): Int

    private const val SDL_ENGINE_NOT_RUN = -2147483647
}
