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

package androidx.compose.ui.navigationevent

import androidx.navigationevent.NavigationEventInput
import kotlinx.browser.window
import org.w3c.dom.events.Event

private var nextBackInputOwnerId: Int = 1

/**
 * Bridges browser History API `popstate` events (and `Escape` fallback presses) into Compose's
 * [androidx.navigationevent.NavigationEventDispatcher] using a single sentinel entry per active
 * handler stack so multi-level back stacks pop one entry at a time without double-popping.
 */
internal class WebBackNavigationEventInput(
    private val onAfterBackDispatched: () -> Unit = {},
) : NavigationEventInput() {
    private val ownerId: Int = nextBackInputOwnerId++
    private var hasEnabledHandlers: Boolean = false
    private var pendingSelfBackCount: Int = 0
    private var disposed: Boolean = false

    private val onPopStateListener: (Event) -> Unit = {
        handlePopState()
    }

    init {
        try {
            window.addEventListener("popstate", onPopStateListener)
        } catch (_: Throwable) {
        }
    }

    override fun onHasEnabledHandlersChanged(hasEnabledHandlers: Boolean) {
        if (disposed) return
        this.hasEnabledHandlers = hasEnabledHandlers
        if (hasEnabledHandlers) {
            if (!isCurrentHistoryStateLutaSentinel(ownerId)) {
                pushLutaBackSentinel(ownerId)
            }
        } else {
            if (isCurrentHistoryStateLutaSentinel(ownerId)) {
                pendingSelfBackCount++
                historyBackSafe()
            }
        }
    }

    private fun handlePopState() {
        if (disposed) return
        if (pendingSelfBackCount > 0) {
            pendingSelfBackCount--
            if (hasEnabledHandlers && !isCurrentHistoryStateLutaSentinel(ownerId)) {
                pushLutaBackSentinel(ownerId)
            }
            return
        }
        if (hasEnabledHandlers) {
            dispatchOnBackCompleted()
            onAfterBackDispatched()
            if (hasEnabledHandlers && !isCurrentHistoryStateLutaSentinel(ownerId)) {
                pushLutaBackSentinel(ownerId)
            }
        }
    }

    fun dispatchEscapeBack(): Boolean {
        if (disposed || !hasEnabledHandlers) return false
        dispatchOnBackCompleted()
        onAfterBackDispatched()
        return true
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        try {
            window.removeEventListener("popstate", onPopStateListener)
        } catch (_: Throwable) {
        }
    }
}

@Suppress("OPT_IN_USAGE")
private fun isCurrentHistoryStateLutaSentinel(ownerId: Int): Boolean = js(
    """(function() {
        try {
            var st = window.history.state;
            return Boolean(st && typeof st === 'object' && st.__lutaBackSentinel === ownerId);
        } catch (_) {
            return false;
        }
    })()"""
)

@Suppress("OPT_IN_USAGE")
private fun pushLutaBackSentinel(ownerId: Int): Unit = js(
    """(function() {
        try {
            var prev = window.history.state;
            var next = (prev && typeof prev === 'object') ? Object.assign({}, prev) : {};
            next.__lutaBackSentinel = ownerId;
            window.history.pushState(next, '', window.location.href);
        } catch (_) {}
    })()"""
)

@Suppress("OPT_IN_USAGE")
private fun historyBackSafe(): Unit = js(
    """(function() {
        try {
            window.history.back();
        } catch (_) {}
    })()"""
)
