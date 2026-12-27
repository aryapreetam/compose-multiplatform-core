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
import androidx.compose.ui.autofill.toHtmlAutocompleteToken
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputEvent
import androidx.compose.ui.input.pointer.PointerInputEventData
import androidx.compose.ui.input.pointer.PointerInputEventProcessor
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.PositionCalculator
import androidx.compose.ui.input.pointer.composeButton
import androidx.compose.ui.input.pointer.composeButtons
import androidx.compose.ui.node.LayoutNode
import androidx.compose.ui.node.Nodes
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.browser.window
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.events.MouseEvent

internal fun attachDomPointerEvents(
    rootContainer: HTMLElement,
    domTextInputService: DomTextInputService,
    pointerInputEventProcessor: PointerInputEventProcessor,
    activeEditableRootNode: () -> LayoutNode?,
    nodeDomMap: Map<LayoutNode, HTMLElement>,
    onPointerUpTimestamp: (Double) -> Unit,
    onRequestLayoutPass: () -> Unit,
): () -> Unit {
    var isPointerDown = false

    fun sendPointer(e: MouseEvent, eventType: PointerEventType) {
        val rect = rootContainer.getBoundingClientRect()
        val x = (e.clientX - rect.left).toFloat()
        val y = (e.clientY - rect.top).toFloat()
        val isDown = eventType == PointerEventType.Press ||
            (eventType == PointerEventType.Move && (isPointerDown || e.buttons.toInt() > 0))
        val pointerData = PointerInputEventData(
            id = PointerId(0),
            uptime = window.performance.now().toLong(),
            positionOnScreen = Offset(x, y),
            position = Offset(x, y),
            down = isDown,
            pressure = if (isDown) 1f else 0f,
            type = PointerType.Mouse,
            panGestureOffset = Offset.Zero,
            scaleGestureFactor = 1f,
        )
        val pointerInputEvent = PointerInputEvent(
            eventType = eventType,
            uptime = window.performance.now().toLong(),
            pointers = listOf(pointerData),
            buttons = e.composeButtons,
            keyboardModifiers = PointerKeyboardModifiers(
                isCtrlPressed = e.ctrlKey,
                isMetaPressed = e.metaKey,
                isAltPressed = e.altKey,
                isShiftPressed = e.shiftKey,
            ),
            nativeEvent = e,
            button = e.composeButton,
        )
        val result = pointerInputEventProcessor.process(pointerInputEvent, IdentityPositionCalculator)
        Snapshot.sendApplyNotifications()
        if (eventType != PointerEventType.Move || result.anyMovementConsumed || isDown) {
            onRequestLayoutPass()
        }
    }

    val pDown: (Event) -> Unit = { e ->
        val targetEl = e.target as? Element
        if (!domTextInputService.isImeElement(targetEl)) {
            if (targetEl?.closest("span[data-luta-text]") == null && hasStaticDomTextSelection(rootContainer)) {
                clearStaticDomTextSelection()
            }
            isPointerDown = true
            domTextInputService.setComposePointerSequenceActive(true)
            sendPointer(e as MouseEvent, PointerEventType.Press)
        }
    }
    val pMove: (Event) -> Unit = { e ->
        val me = e as? MouseEvent
        if (me != null && (isPointerDown || !domTextInputService.isImeElement(e.target as? Element))) {
            sendPointer(me, PointerEventType.Move)
        }
    }
    val pUp: (Event) -> Unit = { e ->
        if (isPointerDown) {
            isPointerDown = false
            onPointerUpTimestamp(window.performance.now())
            sendPointer(e as MouseEvent, PointerEventType.Release)
            domTextInputService.setComposePointerSequenceActive(false)
            domTextInputService.restoreFocusIfActiveOrPending(false)
        }
    }
    val pCancel: (Event) -> Unit = {
        if (isPointerDown) {
            isPointerDown = false
            domTextInputService.setComposePointerSequenceActive(false)
            domTextInputService.restoreFocusIfActiveOrPending(false)
        }
    }
    val onMouseDown: (Event) -> Unit = { e ->
        if (domTextInputService.hasActiveElement()) {
            val targetEl = e.target as? Element
            val activeRootEl = activeEditableRootNode()?.let { nodeDomMap[it] }
            val isInsideActiveTextbox = activeRootEl != null && targetEl != null && activeRootEl.contains(targetEl)
            val clickableInside = targetEl?.closest("button, [data-luta-clickable='true']")
            val isSeparateClickable = clickableInside != null &&
                clickableInside !== activeRootEl &&
                (activeRootEl == null || activeRootEl.contains(clickableInside))
            if (
                !domTextInputService.isImeElement(targetEl) &&
                isInsideActiveTextbox &&
                !isSeparateClickable
            ) {
                e.preventDefault()
            }
        }
    }
    val pWheel: (Event) -> Unit = { e ->
        val me = e as? MouseEvent
        if (me != null) {
            val rect = rootContainer.getBoundingClientRect()
            val x = (me.clientX - rect.left).toFloat()
            val y = (me.clientY - rect.top).toFloat()
            val rawDx = readWheelDeltaX(e).toFloat()
            val rawDy = readWheelDeltaY(e).toFloat()
            val isShifting = me.shiftKey
            val dx = if (isShifting && rawDx == 0f) rawDy else rawDx
            val dy = if (isShifting && rawDx == 0f) 0f else rawDy
            val pointerData = PointerInputEventData(
                id = PointerId(0),
                uptime = window.performance.now().toLong(),
                positionOnScreen = Offset(x, y),
                position = Offset(x, y),
                down = isPointerDown,
                pressure = 0f,
                type = PointerType.Mouse,
                scrollDelta = Offset(dx, dy),
                panGestureOffset = Offset.Zero,
                scaleGestureFactor = 1f,
            )
            val pointerInputEvent = PointerInputEvent(
                eventType = PointerEventType.Scroll,
                uptime = window.performance.now().toLong(),
                pointers = listOf(pointerData),
                buttons = me.composeButtons,
                keyboardModifiers = PointerKeyboardModifiers(
                    isCtrlPressed = me.ctrlKey,
                    isMetaPressed = me.metaKey,
                    isAltPressed = me.altKey,
                    isShiftPressed = me.shiftKey,
                ),
                nativeEvent = e,
                button = null,
            )
            val result = pointerInputEventProcessor.process(pointerInputEvent, IdentityPositionCalculator)
            if (result.anyMovementConsumed || result.anyChangeConsumed) {
                e.preventDefault()
            }
            Snapshot.sendApplyNotifications()
            onRequestLayoutPass()
        }
    }

    rootContainer.addEventListener("pointerdown", pDown)
    rootContainer.addEventListener("mousedown", onMouseDown)
    window.addEventListener("pointermove", pMove)
    window.addEventListener("pointerup", pUp)
    window.addEventListener("pointercancel", pCancel)
    addNonPassiveWheelListener(rootContainer, pWheel)

    return {
        rootContainer.removeEventListener("pointerdown", pDown)
        rootContainer.removeEventListener("mousedown", onMouseDown)
        window.removeEventListener("pointermove", pMove)
        window.removeEventListener("pointerup", pUp)
        window.removeEventListener("pointercancel", pCancel)
        rootContainer.removeEventListener("wheel", pWheel)
    }
}

internal fun Rect?.takeIfValid(): Rect? =
    if (this != null && width > 0f && height > 0f) this else null

internal fun resolveEditableRect(request: PlatformTextInputMethodRequest): Rect? =
    request.textClippingRectInRoot().takeIfValid()
        ?: request.textFieldRectInRoot().takeIfValid()
        ?: request.focusedRectInRoot().takeIfValid()

internal fun LayoutNode.hasPlainTextSemanticsOrDescendant(): Boolean {
    if (!isAttached || !isPlaced) return false
    if (semanticsConfiguration?.contains(SemanticsProperties.Text) == true) return true
    val children = zSortedChildren
    for (i in 0 until children.size) {
        if (children[i].hasPlainTextSemanticsOrDescendant()) return true
    }
    return false
}

internal fun resolveEditableAutofillMeta(rootNode: LayoutNode?): Pair<String?, String?> {
    if (rootNode == null) return null to null
    val config = rootNode.semanticsConfiguration
    val mergedConfig = if (rootNode.nodes.has(Nodes.Semantics)) {
        SemanticsNode(rootNode, mergingEnabled = true).config
    } else config
    val contentType = config?.getOrNull(SemanticsProperties.ContentType)
        ?: mergedConfig?.getOrNull(SemanticsProperties.ContentType)
    val testTag = config?.getOrNull(SemanticsProperties.TestTag)
        ?: mergedConfig?.getOrNull(SemanticsProperties.TestTag)
    return contentType?.toHtmlAutocompleteToken() to testTag
}

internal fun isEditablePassword(
    request: PlatformTextInputMethodRequest,
    rootNode: LayoutNode?,
): Boolean {
    val kt = request.imeOptions.keyboardType
    if (kt == KeyboardType.Password || kt == KeyboardType.NumberPassword) return true
    return rootNode?.semanticsConfiguration?.contains(SemanticsProperties.Password) == true
}

@Suppress("OPT_IN_USAGE")
private fun addNonPassiveWheelListener(
    target: HTMLElement,
    handler: (Event) -> Unit,
): Unit = js("target.addEventListener('wheel', handler, { passive: false })")

@Suppress("OPT_IN_USAGE")
private fun readWheelDeltaX(event: Event): Double =
    js("Number(event.deltaX) || 0")

@Suppress("OPT_IN_USAGE")
private fun readWheelDeltaY(event: Event): Double =
    js("Number(event.deltaY) || 0")

@Suppress("OPT_IN_USAGE")
internal fun isImeComposingKey(ke: KeyboardEvent): Boolean =
    js("Boolean(ke.isComposing || ke.keyCode === 229 || ke.key === 'Process')")

@Suppress("OPT_IN_USAGE")
internal fun clearStaticDomTextSelection(): Unit =
    js(
        """(function() {
        var sel = window.getSelection();
        if (sel && !sel.isCollapsed) {
            sel.removeAllRanges();
        }
    })()"""
    )

@Suppress("OPT_IN_USAGE")
internal fun hasStaticDomTextSelection(rootContainer: HTMLElement): Boolean =
    js(
        """(function() {
        var sel = window.getSelection();
        if (!sel || sel.isCollapsed || sel.rangeCount === 0 || !sel.toString()) return false;
        var anchor = sel.anchorNode;
        if (!anchor) return false;
        var el = anchor.nodeType === 1 ? anchor : anchor.parentElement;
        if (!el || !rootContainer.contains(el)) return false;
        return !el.closest('[data-luta-ime="true"], [role="textbox"]');
    })()"""
    )

internal object IdentityPositionCalculator : PositionCalculator {
    override fun screenToLocal(positionOnScreen: Offset): Offset = positionOnScreen
    override fun localToScreen(localPosition: Offset): Offset = localPosition
}
