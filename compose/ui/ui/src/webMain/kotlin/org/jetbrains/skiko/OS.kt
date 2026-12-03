/*
 * Copyright JetBrains s.r.o. and respective authors and developers.
 * Modified 2026 by Project Luta: single-file webMain port of Skiko's
 * `OsArch.kt` / `OsArch.js.kt` `OS` + `hostOs` surface, without Skiko runtime types.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.jetbrains.skiko

/**
 * Pure-Kotlin compatibility enum matching upstream Skiko's `OS` surface so
 * upstream `compose:foundation` web artifacts (`KeyMapping.web.kt`,
 * `SelectionManager.web.kt`) link cleanly on `wasmJs` and `js` without Skiko.
 */
enum class OS(val id: String) {
    Android("android"),
    Linux("linux"),
    Windows("windows"),
    MacOS("macos"),
    Ios("ios"),
    Tvos("tvos"),

    @Deprecated("JS is invalid host OS name. Consider using enum KotlinBackend to detect JS.")
    JS("js"),
    Unknown("unknown");

    val isLinux: Boolean
        get() = this == Linux

    val isWindows: Boolean
        get() = this == Windows

    val isMacOS: Boolean
        get() = this == MacOS
}

/**
 * Host operating system resolved from browser `navigator` metadata,
 * falling back to [OS.Unknown] when `navigator` is unavailable.
 */
val hostOs: OS by lazy {
    detectHostOs()
}

private fun detectHostOs(): OS {
    val platformInfo = try {
        readBrowserPlatformInfo()
    } catch (_: Throwable) {
        ""
    }
    return when {
        platformInfo.contains("Android", ignoreCase = true) -> OS.Android
        platformInfo.contains("iPhone", ignoreCase = true) -> OS.Ios
        platformInfo.contains("iOS", ignoreCase = true) -> OS.Ios
        platformInfo.contains("iPad", ignoreCase = true) -> OS.Ios
        platformInfo.contains("Linux", ignoreCase = true) -> OS.Linux
        platformInfo.contains("Mac", ignoreCase = true) -> OS.MacOS
        platformInfo.contains("Win", ignoreCase = true) -> OS.Windows
        else -> OS.Unknown
    }
}

@Suppress("OPT_IN_USAGE")
private fun readBrowserPlatformInfo(): String =
    js("(typeof navigator !== 'undefined' && navigator) ? ((navigator.userAgentData && navigator.userAgentData.platform) || navigator.platform || navigator.userAgent || '') : ''")
