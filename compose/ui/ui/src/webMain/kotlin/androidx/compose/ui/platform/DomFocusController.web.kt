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

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusOwner
import androidx.compose.ui.focus.PlatformFocusOwner
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.toComposeEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.node.requireLayoutNode
import androidx.compose.ui.viewinterop.DomWebInteropViewHolder
import kotlinx.browser.document
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.KeyboardEvent

private const val FOCUSABLE_INTEROP_SELECTOR =
    "button:not([disabled]), [href], input:not([disabled]):not([type=\"hidden\"]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex=\"-1\"]), video[controls], audio[controls], iframe"

/**
 * Bridges Compose's [PlatformFocusOwner] and `Tab` / `Shift+Tab` / `Escape` keyboard traversal
 * across Compose focusables, IME inputs, and embedded `HtmlElementView` / `WebElementView` nodes.
 */
internal class DomFocusController(
    private val rootContainer: HTMLElement,
    private val domTextInputService: DomTextInputService,
    private val inputModeManager: InputModeManager,
    private val focusOwnerProvider: () -> FocusOwner,
    private val activeEditableRootProvider: () -> Any?,
    private val drainEndApplyChanges: () -> Unit,
    private val onRequestLayoutPass: () -> Unit,
    private val onEscapeBack: () -> Boolean,
) : PlatformFocusOwner {

    override fun requestOwnerFocus(focusDirection: FocusDirection?, previouslyFocusedRect: Rect?): Boolean = true

    override fun clearOwnerFocus() {
        domTextInputService.blurIme()
        val active = document.activeElement as? HTMLElement ?: return
        if (rootContainer.contains(active)) {
            active.blur()
        }
    }

    override fun moveFocusInChildren(focusDirection: FocusDirection): Boolean {
        val forward = when (focusDirection) {
            FocusDirection.Next, FocusDirection.Right, FocusDirection.Down, FocusDirection.Enter -> true
            FocusDirection.Previous, FocusDirection.Left, FocusDirection.Up, FocusDirection.Exit -> false
            else -> return false
        }
        val activeEl = document.activeElement as? HTMLElement
        val wrapper = if (activeEl != null && rootContainer.contains(activeEl)) {
            activeEl.closest("[data-luta-interop='true']") as? HTMLElement
        } else {
            val holder = runCatching {
                focusOwnerProvider().activeFocusTargetNode?.requireLayoutNode()?.interopViewFactoryHolder
            }.getOrNull() as? DomWebInteropViewHolder<*>
            holder?.wrapperElement
        } ?: return false

        val focusables = queryVisibleFocusables(wrapper)
        if (focusables.isEmpty()) return false

        val currentIdx = if (activeEl != null) focusables.indexOfFirst { it === activeEl } else -1
        val nextIdx = when {
            currentIdx < 0 -> if (forward) 0 else focusables.lastIndex
            forward -> if (currentIdx + 1 < focusables.size) currentIdx + 1 else return false
            else -> if (currentIdx - 1 >= 0) currentIdx - 1 else return false
        }
        focusables[nextIdx].focus()
        return true
    }

    override fun getEmbeddedViewFocusRect(): Rect? {
        val activeEl = document.activeElement as? HTMLElement ?: return null
        if (!rootContainer.contains(activeEl)) return null
        if (activeEl.closest("[data-luta-interop='true']") == null) return null
        val rootRect = rootContainer.getBoundingClientRect()
        val elRect = activeEl.getBoundingClientRect()
        return Rect(
            left = (elRect.left - rootRect.left).toFloat(),
            top = (elRect.top - rootRect.top).toFloat(),
            right = (elRect.right - rootRect.left).toFloat(),
            bottom = (elRect.bottom - rootRect.top).toFloat(),
        )
    }

    fun clearFocusFromNativeBlur() {
        val focusOwner = focusOwnerProvider()
        val activeFocus = focusOwner.activeFocusTargetNode
        val currentFocusedRoot = if (activeFocus != null && activeFocus.node.isAttached) {
            activeFocus.requireLayoutNode()
        } else null
        if (currentFocusedRoot != null && currentFocusedRoot === activeEditableRootProvider()) {
            focusOwner.clearFocus(force = false)
            Snapshot.sendApplyNotifications()
            drainEndApplyChanges()
            onRequestLayoutPass()
        }
    }

    fun handleKeyEvent(ke: KeyboardEvent): Boolean {
        return try {
            drainEndApplyChanges()
            val focusOwner = focusOwnerProvider()
            val composeEvent = ke.toComposeEvent()
            var consumed = focusOwner.dispatchKeyEvent(composeEvent)
            if (!consumed && composeEvent.type == KeyEventType.KeyDown) {
                consumed = when (composeEvent.key) {
                    Key.Tab -> handleTabTraversal(focusOwner, reverse = composeEvent.isShiftPressed)
                    Key.Escape -> onEscapeBack()
                    else -> false
                }
            }
            Snapshot.sendApplyNotifications()
            drainEndApplyChanges()
            onRequestLayoutPass()
            consumed
        } catch (_: Throwable) {
            false
        }
    }

    private fun handleTabTraversal(focusOwner: FocusOwner, reverse: Boolean): Boolean {
        val direction = if (reverse) FocusDirection.Previous else FocusDirection.Next
        inputModeManager.requestInputMode(InputMode.Keyboard)

        val activeEl = document.activeElement as? HTMLElement
        val insideInterop = activeEl != null &&
            rootContainer.contains(activeEl) &&
            activeEl.closest("[data-luta-interop='true']") != null
        if (insideInterop && moveFocusInChildren(direction)) {
            return true
        }

        val prevFocusNode = focusOwner.activeFocusTargetNode
        val moved = focusOwner.moveFocus(direction)
        val nextFocusNode = focusOwner.activeFocusTargetNode
        if (nextFocusNode !== prevFocusNode) {
            val nextLayoutNode = if (nextFocusNode != null && nextFocusNode.node.isAttached) {
                nextFocusNode.requireLayoutNode()
            } else null
            val nextInterop = nextLayoutNode?.interopViewFactoryHolder as? DomWebInteropViewHolder<*>
            if (nextInterop != null) {
                val focusables = queryVisibleFocusables(nextInterop.wrapperElement)
                val target = if (reverse) focusables.lastOrNull() else focusables.firstOrNull()
                if (target != null) {
                    domTextInputService.blurIme()
                    target.focus()
                }
            } else if (domTextInputService.isImeElement(document.activeElement)) {
                domTextInputService.blurIme()
            }
        }
        return moved || nextFocusNode !== prevFocusNode
    }

    private fun queryVisibleFocusables(container: HTMLElement): List<HTMLElement> {
        val nodeList = container.querySelectorAll(FOCUSABLE_INTEROP_SELECTOR)
        val out = ArrayList<HTMLElement>(nodeList.length)
        for (i in 0 until nodeList.length) {
            val el = nodeList.item(i) as? HTMLElement ?: continue
            if (isElementVisibleJs(el)) {
                out.add(el)
            }
        }
        return out
    }
}

@Suppress("OPT_IN_USAGE")
private fun isElementVisibleJs(el: HTMLElement): Boolean = js(
    """(function() {
        var st = getComputedStyle(el);
        if (st.display === 'none' || st.visibility === 'hidden') return false;
        return el.getClientRects().length > 0;
    })()"""
)

@Suppress("OPT_IN_USAGE")
internal fun isElementInsideInteropJs(el: org.w3c.dom.Element?, rootContainer: HTMLElement): Boolean =
    js("Boolean(el && rootContainer.contains(el) && el.closest('[data-luta-interop=\"true\"]'))")
