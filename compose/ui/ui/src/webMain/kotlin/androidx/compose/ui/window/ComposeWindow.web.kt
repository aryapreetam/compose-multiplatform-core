/*
 * Copyright 2025 The Android Open Source Project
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

package androidx.compose.ui.window

import androidx.compose.runtime.Composable
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.DomComposeOwner
import androidx.compose.ui.platform.registerDomComposeImplementation
import kotlinx.browser.document
import org.w3c.dom.DocumentReadyState
import org.w3c.dom.Element
import org.w3c.dom.HTMLDivElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.LOADING

/**
 * Mounts a Compose UI hierarchy inside [viewportContainerId] (or `<body>` when null) using
 * Luta's zero-Skiko light-DOM renderer.
 */
fun ComposeViewport(
    viewportContainerId: String? = null,
    configure: ComposeViewportConfiguration.() -> Unit = {},
    content: @Composable () -> Unit = { },
) {
    onDomReady {
        val providedContainer = if (viewportContainerId != null) {
            document.getElementById(viewportContainerId)
                ?: error("failed to find element by viewportContainerId: '$viewportContainerId'")
        } else {
            document.body ?: error("failed to find <body> element")
        }
        ComposeViewport(providedContainer, configure, content)
    }
}

private data class ActiveViewportEntry(
    val owner: DomComposeOwner,
    val hostViewport: HTMLElement,
)

private val activeContainerOwners = mutableMapOf<Element, ActiveViewportEntry>()

@OptIn(InternalComposeUiApi::class)
private fun remountViewportFresh(
    viewportContainer: Element,
    configuration: ComposeViewportConfiguration,
    content: @Composable () -> Unit,
) {
    registerDomComposeImplementation()
    val existing = activeContainerOwners.remove(viewportContainer)
    val restoredState = existing?.owner?.saveState()
    existing?.owner?.dispose()
    existing?.hostViewport?.remove()

    val isBodyMount = viewportContainer === document.body
    val hostViewport = (document.createElement("div") as HTMLDivElement).also { el ->
        el.setAttribute("data-luta-viewport", "true")
        if (isBodyMount) {
            el.style.position = "fixed"
            el.style.top = "0px"
            el.style.right = "0px"
            el.style.bottom = "0px"
            el.style.left = "0px"
            el.style.setProperty("overscroll-behavior", "none")
            el.style.setProperty("touch-action", "none")
        } else {
            el.style.position = "relative"
            el.style.width = "100%"
            el.style.height = "100%"
            if (isFullViewportNonScrollableHost(viewportContainer)) {
                el.style.setProperty("overscroll-behavior", "none")
                el.style.setProperty("touch-action", "none")
            } else {
                // Embedded inside a scrollable HTML page: allow vertical handoff when Compose doesn't consume.
                el.style.setProperty("touch-action", "pan-y")
            }
        }
        el.style.setProperty("overflow", "clip")
        el.style.setProperty("-webkit-tap-highlight-color", "transparent")
        el.style.setProperty("-webkit-touch-callout", "none")
        viewportContainer.appendChild(el)
    }

    val owner = DomComposeOwner(
        rootContainer = hostViewport,
        initialSavedState = restoredState,
        configuration = configuration,
        isBodyMount = isBodyMount,
    )
    activeContainerOwners[viewportContainer] = ActiveViewportEntry(owner, hostViewport)
    owner.setContent(content)
}

/**
 * Mounts a Compose UI hierarchy inside [viewportContainer] using Luta's zero-Skiko light-DOM
 * renderer. Preserves sibling host HTML elements and supports in-place HMR state preservation.
 */
@OptIn(InternalComposeUiApi::class)
fun ComposeViewport(
    viewportContainer: Element,
    configure: ComposeViewportConfiguration.() -> Unit = {},
    content: @Composable () -> Unit = { },
) {
    registerDomComposeImplementation()
    val configuration = ComposeViewportConfiguration().apply(configure)
    val existing = activeContainerOwners[viewportContainer]
    if (existing != null && !existing.owner.isDisposed) {
        // Tier-1 HMR: preserve Composition + SlotTable (`remember` and `rememberSaveable`).
        // Tier-2 fallback: if recomposition throws, remount cleanly with SaveableStateRegistry.
        existing.owner.onHmrRecompositionFailure = {
            remountViewportFresh(viewportContainer, configuration, content)
        }
        try {
            existing.owner.updateContent(content)
            return
        } catch (_: Throwable) {
            // Fall through to Tier-2 remount.
        }
    }
    remountViewportFresh(viewportContainer, configuration, content)
}

internal fun onDomReady(block: () -> Unit) {
    if (document.readyState == DocumentReadyState.Companion.LOADING) {
        document.addEventListener("DOMContentLoaded", {
            block()
        })
    } else {
        block()
    }
}

@Suppress("OPT_IN_USAGE")
private fun isFullViewportNonScrollableHost(container: Element): Boolean = kotlin.js.js(
    """(function() {
        try {
            var docEl = document.documentElement;
            if (!docEl) return true;
            var docScrollable = docEl.scrollHeight > window.innerHeight + 2;
            if (docScrollable) return false;
            var r = container.getBoundingClientRect();
            return r.width >= window.innerWidth - 4 && r.height >= window.innerHeight - 4;
        } catch (_) {
            return true;
        }
    })()"""
)
