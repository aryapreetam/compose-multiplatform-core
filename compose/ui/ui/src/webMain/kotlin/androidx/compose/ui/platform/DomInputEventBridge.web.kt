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
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.pointer.PointerButtons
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
import androidx.compose.ui.window.RootScrollObserver
import kotlinx.browser.window
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.events.MouseEvent

internal interface DomPointerEventController {
    fun dispatchHoverRefresh()
    fun dispose()
}

private data class ActiveNonMousePointer(
    val id: PointerId,
    val type: PointerType,
    var position: Offset,
    var pressure: Float,
    var uptime: Long,
    val containerOffset: Offset,
)

internal fun attachDomPointerEvents(
    rootContainer: HTMLElement,
    domTextInputService: DomTextInputService,
    pointerInputEventProcessor: PointerInputEventProcessor,
    inputModeManager: InputModeManager,
    rootScrollObserver: RootScrollObserver,
    isBlockedByTopModal: () -> Boolean,
    isClearFocusOnMouseDownEnabled: () -> Boolean,
    onClearFocusOnOutsidePress: (Element?) -> Unit,
    activeEditableRootNode: () -> LayoutNode?,
    nodeDomMap: Map<LayoutNode, HTMLElement>,
    onTouchLifecycleResume: () -> Unit,
    onPointerUpTimestamp: (Double) -> Unit,
    onRequestLayoutPass: () -> Unit,
): DomPointerEventController {
    var isMouseDown = false
    var activeMouseButtons = PointerButtons(0)
    var lastMousePointerId = PointerId(1L)
    var lastMouseClientX = Double.NaN
    var lastMouseClientY = Double.NaN
    var isMouseInsideRoot = false
    var isDispatching = false

    // Active non-mouse pointers (touch fingers + stylus) keyed by W3C PointerEvent.pointerId.
    val activeNonMousePointers = LinkedHashMap<Long, ActiveNonMousePointer>()
    val consumedMovePointerIds = HashSet<Long>()
    var lastTouchReleaseConsumed = false

    fun computeLocalPosition(clientX: Double, clientY: Double, cachedOrigin: Offset? = null): Offset {
        val origin = cachedOrigin ?: rootContainer.getBoundingClientRect().let {
            Offset(it.left.toFloat(), it.top.toFloat())
        }
        return Offset((clientX - origin.x).toFloat(), (clientY - origin.y).toFloat())
    }

    fun buildKeyboardModifiers(e: MouseEvent): PointerKeyboardModifiers = PointerKeyboardModifiers(
        isCtrlPressed = e.ctrlKey,
        isMetaPressed = e.metaKey,
        isAltPressed = e.altKey,
        isShiftPressed = e.shiftKey,
    )

    fun processMousePointer(e: MouseEvent, eventType: PointerEventType) {
        if (isDispatching) return
        val clientX = readEventClientX(e)
        val clientY = readEventClientY(e)
        lastMouseClientX = clientX
        lastMouseClientY = clientY
        val pos = computeLocalPosition(clientX, clientY)
        val pid = PointerId(readEventPointerId(e))
        lastMousePointerId = pid
        val buttons = e.composeButtons
        when (eventType) {
            PointerEventType.Press -> {
                isMouseDown = true
                activeMouseButtons = buttons
                isMouseInsideRoot = true
            }
            PointerEventType.Release -> {
                isMouseDown = false
                activeMouseButtons = PointerButtons(0)
            }
            PointerEventType.Enter -> isMouseInsideRoot = true
            PointerEventType.Exit -> isMouseInsideRoot = false
            else -> Unit
        }
        val down = eventType == PointerEventType.Press ||
            (eventType == PointerEventType.Move && (isMouseDown || e.buttons.toInt() > 0))
        val isHover = !down && eventType != PointerEventType.Exit
        val now = readEventTimestampMs(e)
        val pointerData = PointerInputEventData(
            id = pid,
            uptime = now,
            positionOnScreen = pos,
            position = pos,
            down = down,
            pressure = if (down) readEventPressure(e, defaultValue = 1f) else 0f,
            type = PointerType.Mouse,
            activeHover = isHover,
            panGestureOffset = Offset.Zero,
            scaleGestureFactor = 1f,
            originalEventPosition = pos,
        )
        val pointerInputEvent = PointerInputEvent(
            eventType = eventType,
            uptime = now,
            pointers = listOf(pointerData),
            buttons = buttons,
            keyboardModifiers = buildKeyboardModifiers(e),
            nativeEvent = e,
            button = e.composeButton,
        )
        isDispatching = true
        try {
            val result = pointerInputEventProcessor.process(
                pointerEvent = pointerInputEvent,
                positionCalculator = IdentityPositionCalculator,
                isInBounds = eventType != PointerEventType.Exit,
            )
            Snapshot.sendApplyNotifications()
            if (eventType != PointerEventType.Move || result.anyMovementConsumed || result.anyChangeConsumed || down) {
                onRequestLayoutPass()
            }
        } finally {
            isDispatching = false
        }
    }

    fun dispatchActiveNonMouseEvent(
        e: MouseEvent,
        eventType: PointerEventType,
        releasingId: Long? = null,
    ): Boolean {
        if (isDispatching || activeNonMousePointers.isEmpty()) return false
        val now = readEventTimestampMs(e)
        val pointers = ArrayList<PointerInputEventData>(activeNonMousePointers.size)
        for ((idLong, rec) in activeNonMousePointers) {
            val isPressed = idLong != releasingId
            pointers.add(
                PointerInputEventData(
                    id = rec.id,
                    uptime = rec.uptime,
                    positionOnScreen = rec.position,
                    position = rec.position,
                    down = isPressed,
                    pressure = if (isPressed) rec.pressure else 0f,
                    type = rec.type,
                    activeHover = false,
                    panGestureOffset = Offset.Zero,
                    scaleGestureFactor = 1f,
                    originalEventPosition = rec.position,
                )
            )
        }
        val pointerInputEvent = PointerInputEvent(
            eventType = eventType,
            uptime = now,
            pointers = pointers,
            buttons = PointerButtons(0),
            keyboardModifiers = PointerKeyboardModifiers(),
            nativeEvent = e,
            button = null,
        )
        isDispatching = true
        return try {
            val result = pointerInputEventProcessor.process(
                pointerEvent = pointerInputEvent,
                positionCalculator = IdentityPositionCalculator,
                isInBounds = true,
            )
            Snapshot.sendApplyNotifications()
            if (eventType != PointerEventType.Move || result.anyMovementConsumed || result.anyChangeConsumed) {
                onRequestLayoutPass()
            }
            result.anyChangeConsumed || result.anyMovementConsumed
        } finally {
            isDispatching = false
        }
    }

    fun clearAllActivePointersAndCancel() {
        val hadActive = isMouseDown || activeNonMousePointers.isNotEmpty()
        isMouseDown = false
        activeMouseButtons = PointerButtons(0)
        activeNonMousePointers.clear()
        consumedMovePointerIds.clear()
        lastTouchReleaseConsumed = false
        if (hadActive) {
            isDispatching = true
            try {
                pointerInputEventProcessor.processCancel()
                Snapshot.sendApplyNotifications()
            } finally {
                isDispatching = false
            }
            domTextInputService.setComposePointerSequenceActive(false)
            domTextInputService.restoreFocusIfActiveOrPending(false)
            onRequestLayoutPass()
        }
    }

    val pDown: (Event) -> Unit = { e ->
        val me = e as? MouseEvent
        val targetEl = e.target as? Element
        if (me != null && !isBlockedByTopModal() && !domTextInputService.isImeElement(targetEl)) {
            if (targetEl?.closest("span[data-luta-text]") == null && hasStaticDomTextSelection(rootContainer)) {
                clearStaticDomTextSelection()
            }
            val pointerKind = readEventPointerType(e)
            if (pointerKind == PointerType.Mouse) {
                if (isClearFocusOnMouseDownEnabled()) {
                    onClearFocusOnOutsidePress(targetEl)
                }
                inputModeManager.requestInputMode(InputMode.Touch)
                domTextInputService.setComposePointerSequenceActive(true)
                processMousePointer(me, PointerEventType.Press)
            } else {
                // Touch / Stylus press
                onTouchLifecycleResume()
                if (activeNonMousePointers.isEmpty()) {
                    consumedMovePointerIds.clear()
                    rootScrollObserver.reset()
                    // Clear any leftover desktop hover when switching to touch on a hybrid device.
                    if (isMouseInsideRoot) {
                        isMouseInsideRoot = false
                    }
                }
                if (inputModeManager.inputMode != InputMode.Touch) {
                    inputModeManager.requestInputMode(InputMode.Touch)
                }
                if (isClearFocusOnMouseDownEnabled()) {
                    onClearFocusOnOutsidePress(targetEl)
                }
                domTextInputService.setComposePointerSequenceActive(true)
                val pidLong = readEventPointerId(e)
                val origin = rootContainer.getBoundingClientRect().let {
                    Offset(it.left.toFloat(), it.top.toFloat())
                }
                val pos = computeLocalPosition(readEventClientX(e), readEventClientY(e), origin)
                val rec = ActiveNonMousePointer(
                    id = PointerId(pidLong),
                    type = pointerKind,
                    position = pos,
                    pressure = readEventPressure(e, defaultValue = 1f),
                    uptime = readEventTimestampMs(e),
                    containerOffset = origin,
                )
                activeNonMousePointers[pidLong] = rec
                dispatchActiveNonMouseEvent(me, PointerEventType.Press)
            }
        }
    }

    val pMove: (Event) -> Unit = { e ->
        val me = e as? MouseEvent
        if (me != null) {
            val pointerKind = readEventPointerType(e)
            if (pointerKind == PointerType.Mouse) {
                // Recover cleanly if a browser contextmenu or window-exit swallowed pointerup.
                if (isMouseDown && me.buttons.toInt() == 0) {
                    processMousePointer(me, PointerEventType.Release)
                    domTextInputService.setComposePointerSequenceActive(false)
                    domTextInputService.restoreFocusIfActiveOrPending(false)
                }
                if (isMouseDown || (!isBlockedByTopModal() && !domTextInputService.isImeElement(e.target as? Element))) {
                    val targetNode = e.target as? org.w3c.dom.Node
                    if (isMouseDown || (targetNode != null && rootContainer.contains(targetNode))) {
                        processMousePointer(me, PointerEventType.Move)
                    }
                }
            } else {
                val pidLong = readEventPointerId(e)
                val active = activeNonMousePointers[pidLong]
                if (active != null) {
                    val coalescedCount = readCoalescedCount(e)
                    var anyConsumed = false
                    if (coalescedCount > 1) {
                        for (idx in 0 until coalescedCount) {
                            val sub = readCoalescedAt(e, idx) ?: continue
                            active.position = computeLocalPosition(
                                readEventClientX(sub),
                                readEventClientY(sub),
                                active.containerOffset,
                            )
                            active.pressure = readEventPressure(sub, defaultValue = 1f)
                            active.uptime = readEventTimestampMs(sub)
                            val subConsumed = dispatchActiveNonMouseEvent(sub as? MouseEvent ?: me, PointerEventType.Move)
                            anyConsumed = anyConsumed || subConsumed
                        }
                    } else {
                        active.position = computeLocalPosition(
                            readEventClientX(e),
                            readEventClientY(e),
                            active.containerOffset,
                        )
                        active.pressure = readEventPressure(e, defaultValue = 1f)
                        active.uptime = readEventTimestampMs(e)
                        anyConsumed = dispatchActiveNonMouseEvent(me, PointerEventType.Move)
                    }
                    if (anyConsumed) {
                        consumedMovePointerIds.add(pidLong)
                    }
                } else if (pointerKind == PointerType.Stylus && !isBlockedByTopModal()) {
                    // Hovering stylus without contact
                    val targetNode = e.target as? org.w3c.dom.Node
                    if (targetNode != null && rootContainer.contains(targetNode)) {
                        val pos = computeLocalPosition(readEventClientX(e), readEventClientY(e))
                        val now = readEventTimestampMs(e)
                        val pointerData = PointerInputEventData(
                            id = PointerId(pidLong),
                            uptime = now,
                            positionOnScreen = pos,
                            position = pos,
                            down = false,
                            pressure = 0f,
                            type = PointerType.Stylus,
                            activeHover = true,
                            panGestureOffset = Offset.Zero,
                            scaleGestureFactor = 1f,
                            originalEventPosition = pos,
                        )
                        val ev = PointerInputEvent(
                            eventType = PointerEventType.Move,
                            uptime = now,
                            pointers = listOf(pointerData),
                            buttons = PointerButtons(0),
                            keyboardModifiers = buildKeyboardModifiers(me),
                            nativeEvent = e,
                            button = null,
                        )
                        isDispatching = true
                        try {
                            pointerInputEventProcessor.process(ev, IdentityPositionCalculator)
                            Snapshot.sendApplyNotifications()
                        } finally {
                            isDispatching = false
                        }
                    }
                }
            }
        }
    }

    val pUp: (Event) -> Unit = { e ->
        val me = e as? MouseEvent
        if (me != null) {
            val pointerKind = readEventPointerType(e)
            if (pointerKind == PointerType.Mouse) {
                if (isMouseDown) {
                    onPointerUpTimestamp(window.performance.now())
                    processMousePointer(me, PointerEventType.Release)
                    domTextInputService.setComposePointerSequenceActive(false)
                    domTextInputService.restoreFocusIfActiveOrPending(false)
                }
            } else {
                val pidLong = readEventPointerId(e)
                val active = activeNonMousePointers[pidLong]
                if (active != null) {
                    active.position = computeLocalPosition(
                        readEventClientX(e),
                        readEventClientY(e),
                        active.containerOffset,
                    )
                    active.pressure = 0f
                    active.uptime = readEventTimestampMs(e)
                    onPointerUpTimestamp(window.performance.now())
                    val consumed = dispatchActiveNonMouseEvent(me, PointerEventType.Release, releasingId = pidLong)
                    lastTouchReleaseConsumed = consumed
                    activeNonMousePointers.remove(pidLong)
                    consumedMovePointerIds.remove(pidLong)
                    if (activeNonMousePointers.isEmpty()) {
                        domTextInputService.setComposePointerSequenceActive(false)
                        // Attempt synchronous user-gesture focus for iOS Safari virtual keyboard.
                        domTextInputService.restoreFocusIfActiveOrPending(false)
                    }
                }
            }
        }
    }

    val pCancel: (Event) -> Unit = { e ->
        val pointerKind = readEventPointerType(e)
        if (pointerKind == PointerType.Mouse) {
            if (isMouseDown) {
                clearAllActivePointersAndCancel()
            }
        } else if (activeNonMousePointers.isNotEmpty()) {
            clearAllActivePointersAndCancel()
        }
    }

    val pEnter: (Event) -> Unit = { e ->
        val me = e as? MouseEvent
        if (me != null && !isBlockedByTopModal() && readEventPointerType(e) == PointerType.Mouse) {
            processMousePointer(me, PointerEventType.Enter)
        }
    }

    val pLeave: (Event) -> Unit = { e ->
        val me = e as? MouseEvent
        if (me != null && readEventPointerType(e) == PointerType.Mouse && !isMouseDown) {
            processMousePointer(me, PointerEventType.Exit)
        }
    }

    val onTouchMove: (Event) -> Unit = { e ->
        val targetEl = e.target as? Element
        if (!isBlockedByTopModal() && !domTextInputService.isImeElement(targetEl)) {
            val shouldPrevent = when {
                rootScrollObserver.consumedAnyScroll() -> true
                !rootScrollObserver.hadAnyScroll() && consumedMovePointerIds.isNotEmpty() -> true
                activeNonMousePointers.size >= 2 && consumedMovePointerIds.isNotEmpty() -> true
                else -> false
            }
            if (shouldPrevent && isEventCancelable(e)) {
                e.preventDefault()
            }
        }
    }

    val onTouchEnd: (Event) -> Unit = { e ->
        val targetEl = e.target as? Element
        if (!isBlockedByTopModal() && !domTextInputService.isImeElement(targetEl)) {
            // Ensure iOS Safari receives synchronous .focus() inside touchend user activation.
            domTextInputService.restoreFocusIfActiveOrPending(false)
            // Suppress synthetic compatibility mouse/click events after Compose handled the tap.
            if (lastTouchReleaseConsumed && isEventCancelable(e)) {
                e.preventDefault()
            }
        }
        lastTouchReleaseConsumed = false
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
        if (me != null && !isBlockedByTopModal()) {
            // Preserve browser pinch-to-zoom on trackpads (wheel with ctrlKey) unless Compose consumes it.
            val deltaMode = readWheelDeltaMode(e)
            val scaleFactor = when (deltaMode) {
                1 -> 40.0 // DOM_DELTA_LINE (Firefox discrete mouse wheel)
                2 -> window.innerHeight.toDouble().coerceAtLeast(400.0) // DOM_DELTA_PAGE
                else -> 1.0 // DOM_DELTA_PIXEL
            }
            val pos = computeLocalPosition(readEventClientX(e), readEventClientY(e))
            val rawDx = (readWheelDeltaX(e) * scaleFactor).toFloat()
            val rawDy = (readWheelDeltaY(e) * scaleFactor).toFloat()
            val isShifting = me.shiftKey
            val dx = if (isShifting && rawDx == 0f) rawDy else rawDx
            val dy = if (isShifting && rawDx == 0f) 0f else rawDy
            val now = readEventTimestampMs(e)
            val effectiveButtons = if (activeMouseButtons != PointerButtons(0)) activeMouseButtons else me.composeButtons
            val pointerData = PointerInputEventData(
                id = lastMousePointerId,
                uptime = now,
                positionOnScreen = pos,
                position = pos,
                down = isMouseDown,
                pressure = 0f,
                type = PointerType.Mouse,
                activeHover = !isMouseDown,
                scrollDelta = Offset(dx, dy),
                panGestureOffset = Offset.Zero,
                scaleGestureFactor = 1f,
                originalEventPosition = pos,
            )
            val pointerInputEvent = PointerInputEvent(
                eventType = PointerEventType.Scroll,
                uptime = now,
                pointers = listOf(pointerData),
                buttons = effectiveButtons,
                keyboardModifiers = buildKeyboardModifiers(me),
                nativeEvent = e,
                button = null,
            )
            isDispatching = true
            try {
                val result = pointerInputEventProcessor.process(pointerInputEvent, IdentityPositionCalculator)
                if ((result.anyMovementConsumed || result.anyChangeConsumed) && !me.ctrlKey && isEventCancelable(e)) {
                    e.preventDefault()
                }
                Snapshot.sendApplyNotifications()
                onRequestLayoutPass()
            } finally {
                isDispatching = false
            }
        }
    }

    val onContextMenu: (Event) -> Unit = {
        // Safari/WebKit and some desktop browsers open a native context menu on right-click
        // without delivering a matching pointerup. Release pressed pointer state cleanly while
        // keeping the native browser context menu unblocked.
        if (isMouseDown) {
            clearAllActivePointersAndCancel()
        }
    }

    rootContainer.addEventListener("pointerdown", pDown)
    rootContainer.addEventListener("pointerenter", pEnter)
    rootContainer.addEventListener("pointerleave", pLeave)
    rootContainer.addEventListener("mousedown", onMouseDown)
    rootContainer.addEventListener("contextmenu", onContextMenu)
    window.addEventListener("pointermove", pMove)
    window.addEventListener("pointerup", pUp)
    window.addEventListener("pointercancel", pCancel)
    addNonPassiveEventListener(rootContainer, "touchmove", onTouchMove)
    addNonPassiveEventListener(rootContainer, "touchend", onTouchEnd)
    addNonPassiveEventListener(rootContainer, "wheel", pWheel)

    return object : DomPointerEventController {
        override fun dispatchHoverRefresh() {
            if (isDispatching || isBlockedByTopModal() || isMouseDown || activeNonMousePointers.isNotEmpty()) return
            if (!isMouseInsideRoot || lastMouseClientX.isNaN() || lastMouseClientY.isNaN()) return
            val pos = computeLocalPosition(lastMouseClientX, lastMouseClientY)
            val now = window.performance.now().toLong()
            val pointerData = PointerInputEventData(
                id = lastMousePointerId,
                uptime = now,
                positionOnScreen = pos,
                position = pos,
                down = false,
                pressure = 0f,
                type = PointerType.Mouse,
                activeHover = true,
                panGestureOffset = Offset.Zero,
                scaleGestureFactor = 1f,
                originalEventPosition = pos,
            )
            val ev = PointerInputEvent(
                eventType = PointerEventType.Move,
                uptime = now,
                pointers = listOf(pointerData),
                buttons = PointerButtons(0),
                keyboardModifiers = PointerKeyboardModifiers(),
                nativeEvent = null,
                button = null,
            )
            isDispatching = true
            try {
                pointerInputEventProcessor.process(ev, IdentityPositionCalculator)
                Snapshot.sendApplyNotifications()
            } finally {
                isDispatching = false
            }
        }

        override fun dispose() {
            rootContainer.removeEventListener("pointerdown", pDown)
            rootContainer.removeEventListener("pointerenter", pEnter)
            rootContainer.removeEventListener("pointerleave", pLeave)
            rootContainer.removeEventListener("mousedown", onMouseDown)
            rootContainer.removeEventListener("contextmenu", onContextMenu)
            window.removeEventListener("pointermove", pMove)
            window.removeEventListener("pointerup", pUp)
            window.removeEventListener("pointercancel", pCancel)
            rootContainer.removeEventListener("touchmove", onTouchMove)
            rootContainer.removeEventListener("touchend", onTouchEnd)
            rootContainer.removeEventListener("wheel", pWheel)
        }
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
private fun addNonPassiveEventListener(
    target: HTMLElement,
    type: String,
    handler: (Event) -> Unit,
): Unit = js("target.addEventListener(type, handler, { passive: false })")

@Suppress("OPT_IN_USAGE")
private fun isEventCancelable(event: Event): Boolean =
    js("Boolean(event && event.cancelable)")

@Suppress("OPT_IN_USAGE")
private fun readEventClientX(event: Event): Double =
    js("Number(event.clientX) || 0")

@Suppress("OPT_IN_USAGE")
private fun readEventClientY(event: Event): Double =
    js("Number(event.clientY) || 0")

@Suppress("OPT_IN_USAGE")
private fun readEventPointerId(event: Event): Long =
    readEventPointerIdInt(event).toLong()

@Suppress("OPT_IN_USAGE")
private fun readEventPointerIdInt(event: Event): Int =
    js("(typeof event.pointerId === 'number' ? event.pointerId : 0) | 0")

@Suppress("OPT_IN_USAGE")
private fun readEventPointerTypeCode(event: Event): Int = js(
    """(function() {
        var t = event && event.pointerType;
        if (t === 'touch') return 1;
        if (t === 'pen') return 2;
        return 0;
    })()"""
)

private fun readEventPointerType(event: Event): PointerType = when (readEventPointerTypeCode(event)) {
    1 -> PointerType.Touch
    2 -> PointerType.Stylus
    else -> PointerType.Mouse
}

@Suppress("OPT_IN_USAGE")
private fun readEventPressure(event: Event, defaultValue: Float): Float =
    readEventPressureDouble(event, defaultValue.toDouble()).toFloat()

@Suppress("OPT_IN_USAGE")
private fun readEventPressureDouble(event: Event, defaultValue: Double): Double =
    js("(typeof event.pressure === 'number' && event.pressure > 0 ? event.pressure : defaultValue)")

@Suppress("OPT_IN_USAGE")
private fun readEventTimestampMs(event: Event): Long =
    readEventTimestampDouble(event).toLong()

@Suppress("OPT_IN_USAGE")
private fun readEventTimestampDouble(event: Event): Double =
    js("(typeof event.timeStamp === 'number' && event.timeStamp > 0 ? event.timeStamp : performance.now())")

@Suppress("OPT_IN_USAGE")
private fun readCoalescedCount(event: Event): Int =
    js("(event && typeof event.getCoalescedEvents === 'function' ? event.getCoalescedEvents().length : 0) | 0")

@Suppress("OPT_IN_USAGE")
private fun readCoalescedAt(event: Event, index: Int): Event? =
    js("(event && typeof event.getCoalescedEvents === 'function' ? (event.getCoalescedEvents()[index] || null) : null)")

@Suppress("OPT_IN_USAGE")
private fun readWheelDeltaX(event: Event): Double =
    js("Number(event.deltaX) || 0")

@Suppress("OPT_IN_USAGE")
private fun readWheelDeltaY(event: Event): Double =
    js("Number(event.deltaY) || 0")

@Suppress("OPT_IN_USAGE")
private fun readWheelDeltaMode(event: Event): Int =
    js("(typeof event.deltaMode === 'number' ? event.deltaMode : 0) | 0")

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
