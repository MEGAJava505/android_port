package io.github.megajava505.androidport.runtimemkxp

import io.github.megajava505.androidport.runtimeapi.RuntimeSessionState

internal fun publishedMkxpExitCode(state: RuntimeSessionState, pendingExitCode: Int?): Int? =
    pendingExitCode.takeIf { state == RuntimeSessionState.STOPPED || state == RuntimeSessionState.FAILED }

internal fun mkxpActivityPauseTransition(state: RuntimeSessionState): RuntimeSessionState? =
    RuntimeSessionState.PAUSED.takeIf { state == RuntimeSessionState.RUNNING }

internal fun mkxpActivityResumeTransition(state: RuntimeSessionState): RuntimeSessionState? =
    RuntimeSessionState.RUNNING.takeIf { state == RuntimeSessionState.PAUSED }
