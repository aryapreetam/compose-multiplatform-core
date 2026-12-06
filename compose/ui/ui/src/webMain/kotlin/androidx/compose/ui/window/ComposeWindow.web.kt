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
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.DomComposeOwner
import kotlinx.browser.document
import org.w3c.dom.DocumentReadyState
import org.w3c.dom.HTMLDivElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.LOADING

@ExperimentalComposeUiApi
fun ComposeViewport(
    viewportContainerId: String? = null,
    configure: ComposeViewportConfiguration.() -> Unit = {},
    content: @Composable () -> Unit = { }
) {
    InternalComposeViewport(
        viewportContainerId = viewportContainerId,
        configure = configure,
        content = content
    )
}

private data class ActiveViewportEntry(
    val owner: DomComposeOwner,
    val hostViewport: HTMLElement,
)

private val activeContainerOwners = mutableMapOf<HTMLElement, ActiveViewportEntry>()

private fun remountViewportFresh(
    viewportContainer: HTMLElement,
    content: @Composable () -> Unit,
) {
    val existing = activeContainerOwners.remove(viewportContainer)
    val restoredState = existing?.owner?.saveState()
    existing?.owner?.dispose()
    existing?.hostViewport?.remove()

    // Non-destructive mount: never wipe `viewportContainer.innerHTML`, preserving host HTML
    // elements (splash screens, overlay containers, scripts, MutationObservers) just like Skiko.
    val isBodyMount = viewportContainer === document.body
    val hostViewport = (document.createElement("div") as HTMLDivElement).also { el ->
        el.setAttribute("data-luta-viewport", "true")
        if (isBodyMount) {
            el.style.position = "fixed"
            el.style.left = "0px"
            el.style.top = "0px"
            el.style.width = "100vw"
            el.style.height = "100vh"
        } else {
            el.style.position = "relative"
            el.style.width = "100%"
            el.style.height = "100%"
        }
        el.style.setProperty("overflow", "clip")
        viewportContainer.appendChild(el)
    }

    val owner = DomComposeOwner(
        rootContainer = hostViewport,
        initialSavedState = restoredState
    )
    activeContainerOwners[viewportContainer] = ActiveViewportEntry(owner, hostViewport)
    owner.setContent(content)
}

@ExperimentalComposeUiApi
fun ComposeViewport(
    viewportContainer: HTMLElement,
    configure: ComposeViewportConfiguration.() -> Unit = {},
    content: @Composable () -> Unit = { }
) {
    val existing = activeContainerOwners[viewportContainer]
    if (existing != null && !existing.owner.isDisposed) {
        // Tier-1 HMR: keep Composition + SlotTable alive to preserve plain `remember` and
        // `rememberSaveable` state without tearing down the viewport DOM.
        // Tier-2 fallback: if recomposition throws (e.g. edited user class prototype mismatch),
        // fall back once to SaveableStateRegistry remount.
        existing.owner.onHmrRecompositionFailure = {
            remountViewportFresh(viewportContainer, content)
        }
        try {
            existing.owner.updateContent(content)
            return
        } catch (_: Throwable) {
            // Fall through cleanly to Tier-2 fresh remount preserving rememberSaveable
        }
    }
    remountViewportFresh(viewportContainer, content)
}

internal fun InternalComposeViewport(
    viewportContainerId: String? = null,
    configure: ComposeViewportConfiguration.() -> Unit = {},
    content: @Composable () -> Unit = { }
) {
    onDomReady {
        val container = if (viewportContainerId != null) {
            document.getElementById(viewportContainerId) as? HTMLElement
                ?: error("failed to find element by viewportContainerId: '$viewportContainerId'")
        } else {
            document.body ?: error("failed to find <body> element")
        }
        ComposeViewport(container, configure, content)
    }
}

internal fun onSkikoReady(block: () -> Unit) {
    onDomReady(block)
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
