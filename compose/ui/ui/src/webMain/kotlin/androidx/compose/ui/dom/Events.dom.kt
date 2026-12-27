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

package androidx.compose.ui.dom

import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.internal
import androidx.compose.ui.input.pointer.PointerEvent
import org.w3c.dom.events.Event
import org.w3c.dom.events.KeyboardEvent

/**
 * The original raw native KeyboardEvent event.
 * Matches Compose Multiplatform webCommonW3C ABI expected by compose:foundation.
 */
val KeyEvent.domEventOrNull: KeyboardEvent?
    get() = internal.nativeEvent as? KeyboardEvent?

/**
 * The original raw native DOM event.
 * Matches Compose Multiplatform web ABI expected by compose:foundation (e.g. JsScrollable.web.kt).
 */
val PointerEvent.domEventOrNull: Event?
    get() = nativeEvent as? Event?
