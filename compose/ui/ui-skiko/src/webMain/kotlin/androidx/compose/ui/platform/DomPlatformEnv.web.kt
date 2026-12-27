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

package androidx.compose.ui.platform

@Suppress("OPT_IN_USAGE")
internal fun readLutaBrowserPlatformInfo(): String =
    js("(typeof navigator !== 'undefined' && navigator) ? ((navigator.userAgentData && navigator.userAgentData.platform) || navigator.platform || navigator.userAgent || '') : ''")

@Suppress("OPT_IN_USAGE")
internal fun isLutaBrowserPrefersDark(): Boolean =
    js("(typeof window !== 'undefined' && window.matchMedia) ? window.matchMedia('(prefers-color-scheme: dark)').matches : false")

@Suppress("OPT_IN_USAGE")
internal fun readLutaPerformanceNowMs(): Double =
    js("(typeof performance !== 'undefined' && performance.now) ? performance.now() : Date.now()")
