/*
 * Copyright 2026 Project Luta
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

package androidx.compose.ui.graphics

import androidx.compose.ui.InternalComposeUiApi

/**
 * One-time development-mode console diagnostics for Canvas-only APIs not executed natively
 * on Luta's DOM engine. Never allocates or logs unless an unsupported entrypoint is invoked.
 */
@InternalComposeUiApi
object DomDevDiagnostics {
    private val emittedKeys = mutableSetOf<String>()

    private val isDevMode: Boolean by lazy {
        try {
            isLutaDevEnvironmentJs()
        } catch (_: Throwable) {
            false
        }
    }

    fun warnUnsupportedOnce(apiKey: String, message: String) {
        if (!isDevMode) return
        if (!emittedKeys.add(apiKey)) return
        try {
            emitConsoleWarnJs("[luta] $apiKey: $message")
        } catch (_: Throwable) {
        }
    }
}

@Suppress("OPT_IN_USAGE")
private fun isLutaDevEnvironmentJs(): Boolean = js(
    """(function() {
        if (typeof globalThis !== 'undefined') {
            if (globalThis.__LUTA_DEV__ === true) return true;
            if (globalThis.__LUTA_DEV__ === false) return false;
        }
        if (typeof location === 'undefined' || !location) return false;
        var host = String(location.hostname || '').toLowerCase();
        return host === 'localhost' || host === '127.0.0.1' || host === '[::1]' || host === '0.0.0.0';
    })()"""
)

@Suppress("OPT_IN_USAGE")
private fun emitConsoleWarnJs(message: String): Unit =
    js("(typeof console !== 'undefined' && console.warn) && console.warn(message)")
