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

import androidx.collection.IntObjectMap
import androidx.collection.MutableIntObjectMap
import androidx.collection.mutableIntObjectMapOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.retain.ForgetfulRetainedValuesStore
import androidx.compose.runtime.retain.RetainedValuesStore
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.SystemTheme
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.layout.RootMeasurePolicy
import androidx.compose.ui.autofill.Autofill
import androidx.compose.ui.autofill.AutofillManager
import androidx.compose.ui.autofill.AutofillTree
import androidx.compose.ui.draganddrop.DragAndDropManager
import androidx.compose.ui.draganddrop.DragAndDropNode
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusOwner
import androidx.compose.ui.focus.FocusOwnerImpl
import androidx.compose.ui.focus.PlatformFocusOwner
import androidx.compose.ui.geometry.MutableRect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.DomCanvas
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.OffsetEffect
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.ReusableGraphicsLayerScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.pointer.BrowserCursor
import androidx.compose.ui.input.pointer.EmptyPointerKeyboardModifiers
import androidx.compose.ui.input.pointer.InternalPointerEvent
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerIconService
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputEvent
import androidx.compose.ui.input.pointer.PointerInputEventData
import androidx.compose.ui.input.pointer.PointerInputEventProcessor
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.PositionCalculator
import androidx.compose.ui.input.pointer.composeButtons
import androidx.compose.ui.input.pointer.composeButton
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.modifier.ModifierLocalManager
import androidx.compose.ui.node.LayoutNode
import androidx.compose.ui.node.LayoutNodeDrawScope
import androidx.compose.ui.node.MeasureAndLayoutDelegate
import androidx.compose.ui.node.Nodes
import androidx.compose.ui.node.NodeCoordinator
import androidx.compose.ui.node.OwnedLayer
import androidx.compose.ui.node.Owner
import androidx.compose.ui.node.OwnerSnapshotObserver
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.EmptySemanticsModifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.DomFontRegistry
import androidx.compose.ui.viewinterop.DomWebInteropViewHolder
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.input.pointer.DomPointerBridge
import androidx.compose.ui.spatial.RectManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.input.TextInputService
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.InteropView
import kotlin.coroutines.CoroutineContext
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import androidx.compose.ui.SessionMutex
import androidx.compose.runtime.snapshots.Snapshot
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.MouseEvent
import org.w3c.dom.events.KeyboardEvent
import androidx.compose.ui.input.key.toComposeEvent

@OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
internal class DomComposeOwner(
    val rootContainer: HTMLElement,
    override val density: Density = Density(1f),
    val isPopup: Boolean = false,
    val initialSavedState: Map<String, List<Any?>>? = null
) : Owner {
    val saveableStateRegistry: SaveableStateRegistry = SaveableStateRegistry(
        restoredValues = initialSavedState,
        canBeSaved = { true }
    )
    var onPopupLayoutChange: ((width: Int, height: Int) -> Unit)? = null
    override val root: LayoutNode = LayoutNode().apply { measurePolicy = RootMeasurePolicy }
    private val _layoutNodes: MutableIntObjectMap<LayoutNode> = mutableIntObjectMapOf()
    override val layoutNodes: IntObjectMap<LayoutNode> get() = _layoutNodes

    override val sharedDrawScope: LayoutNodeDrawScope = LayoutNodeDrawScope()
    override val rootForTest: RootForTest
        get() = error("RootForTest is not supported in DomComposeOwner")

    override val hapticFeedBack: HapticFeedback = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {}
    }

    override val inputModeManager: InputModeManager = object : InputModeManager {
        override val inputMode: InputMode = InputMode.Touch
        override fun requestInputMode(inputMode: InputMode): Boolean = true
    }

    @Suppress("DEPRECATION")
    override val clipboardManager: ClipboardManager = object : ClipboardManager {
        override fun getText(): AnnotatedString? = null
        override fun setText(annotatedString: AnnotatedString) {}
        override fun hasText(): Boolean = false
        override fun getClip(): ClipEntry? = null
        override fun setClip(clipEntry: ClipEntry?) {}
    }

    override val clipboard: Clipboard = object : Clipboard {
        override suspend fun getClipEntry(): ClipEntry? = null
        override suspend fun setClipEntry(clipEntry: ClipEntry?) {}
        override val nativeClipboard: NativeClipboard get() = error("No native clipboard")
    }

    override val accessibilityManager: AccessibilityManager = object : AccessibilityManager {
        override fun calculateRecommendedTimeoutMillis(
            originalTimeoutMillis: Long,
            containsIcons: Boolean,
            containsText: Boolean,
            containsControls: Boolean
        ): Long = originalTimeoutMillis
    }

    override val graphicsContext: GraphicsContext = object : GraphicsContext {
        override fun createGraphicsLayer(): GraphicsLayer = GraphicsLayer()
        override fun releaseGraphicsLayer(layer: GraphicsLayer) {}
    }

    override val textToolbar: TextToolbar = WebTextToolbar()

    @Suppress("DEPRECATION")
    override val autofillTree: AutofillTree = AutofillTree()
    @Suppress("DEPRECATION")
    override val autofill: Autofill? = null
    override val autofillManager: AutofillManager? = null

    private val domTextInputService = DomTextInputService(rootContainer) {
        Snapshot.sendApplyNotifications()
        requestLayoutPass()
    }
    @Suppress("DEPRECATION")
    override val textInputService: TextInputService = TextInputService(domTextInputService)

    override val softwareKeyboardController: SoftwareKeyboardController =
        DelegatingSoftwareKeyboardController(textInputService)

    override val pointerIconService: PointerIconService = object : PointerIconService {
        private var currentIcon: PointerIcon = PointerIcon.Default

        override fun getIcon(): PointerIcon = currentIcon

        override fun setIcon(value: PointerIcon?) {
            val icon = value ?: PointerIcon.Default
            currentIcon = icon
            rootContainer.style.cursor = when (icon) {
                is BrowserCursor -> icon.id
                PointerIcon.Hand -> "pointer"
                PointerIcon.Text -> "text"
                PointerIcon.Crosshair -> "crosshair"
                else -> "default"
            }
        }

        override fun getStylusHoverIcon(): PointerIcon? = null
        override fun setStylusHoverIcon(value: PointerIcon?) {}
    }

    override val semanticsOwner: SemanticsOwner =
        SemanticsOwner(root, EmptySemanticsModifier(), _layoutNodes)

    private val platformFocusOwner = object : PlatformFocusOwner {
        override fun requestOwnerFocus(focusDirection: FocusDirection?, previouslyFocusedRect: Rect?): Boolean = true
        override fun clearOwnerFocus() {}
        override fun moveFocusInChildren(focusDirection: FocusDirection): Boolean = false
        override fun getEmbeddedViewFocusRect(): Rect? = null
    }

    override val focusOwner: FocusOwner = FocusOwnerImpl(platformFocusOwner, this)

    private val windowInfoImpl = WindowInfoImpl().apply {
        isWindowFocused = true
    }

    override val windowInfo: WindowInfo get() = windowInfoImpl

    private fun syncWindowInfoSize(): Pair<Int, Int> {
        val w = (if (!isPopup && rootContainer.clientWidth > 0) rootContainer.clientWidth else window.innerWidth).coerceAtLeast(0)
        val h = (if (!isPopup && rootContainer.clientHeight > 0) rootContainer.clientHeight else window.innerHeight).coerceAtLeast(0)
        val nextSize = IntSize(w, h)
        if (windowInfoImpl.containerSize != nextSize) {
            windowInfoImpl.containerSize = nextSize
            windowInfoImpl.containerDpSize = with(density) {
                DpSize(w.toDp(), h.toDp())
            }
        }
        return w to h
    }

    override val retainedValuesStore: RetainedValuesStore = ForgetfulRetainedValuesStore
    override val rectManager: RectManager = RectManager()

    @Suppress("DEPRECATION")
    override val fontLoader: Font.ResourceLoader = object : Font.ResourceLoader {
        override fun load(font: Font): Any = font
    }

    override val fontFamilyResolver: FontFamily.Resolver = createFontFamilyResolver()
    override val layoutDirection: LayoutDirection = LayoutDirection.Ltr
    override var showLayoutBounds: Boolean = false
    override val snapshotObserver: OwnerSnapshotObserver = OwnerSnapshotObserver { it.invoke() }
    override val modifierLocalManager: ModifierLocalManager = ModifierLocalManager(this)

    private val coroutineJob = Job()
    override val coroutineContext: CoroutineContext = Dispatchers.Main + coroutineJob + DomFrameClock
    private val coroutineScope = CoroutineScope(coroutineContext)

    override val dragAndDropManager: DragAndDropManager = object : DragAndDropManager {
        override val modifier: Modifier = Modifier
        override val isRequestDragAndDropTransferRequired: Boolean = false
        override fun requestDragAndDropTransfer(node: DragAndDropNode, offset: Offset) {}
        override fun registerTargetInterest(target: DragAndDropTarget) {}
        override fun isInterestedTarget(target: DragAndDropTarget): Boolean = false
    }

    override val measureIteration: Long get() = 1L

    override val viewConfiguration: ViewConfiguration = object : ViewConfiguration {
        override val longPressTimeoutMillis: Long get() = 500L
        override val doubleTapTimeoutMillis: Long get() = 300L
        override val doubleTapMinTimeMillis: Long get() = 40L
        override val touchSlop: Float get() = 18f
        override val minimumTouchTargetSize: DpSize get() = DpSize(48.dp, 48.dp)
    }

    // Maps each LayoutNode to its persistent DOM container and optional decoupled shadow sibling
    private val nodeDomMap = mutableMapOf<LayoutNode, HTMLElement>()
    private class NodeDomState(
        var initialized: Boolean = false,
        var drawDirty: Boolean = true,
        var layerInvalidated: Boolean = false,
        var hasOwnLayer: Boolean = false,
        var hasLayerTransform: Boolean = false,
        var lastLocalX: Int = Int.MIN_VALUE,
        var lastLocalY: Int = Int.MIN_VALUE,
        var lastWidth: Int = -1,
        var lastHeight: Int = -1,
        var lastHidden: Boolean = false,
        var lastModifier: Modifier? = null,
        var lastSemanticsGen: Int = -1,
        var isButton: Boolean = false,
        var isCheckbox: Boolean = false,
        var isRadioButton: Boolean = false,
        var isSwitch: Boolean = false,
        var lastXorCircles: List<androidx.compose.ui.graphics.XorDstOverCircle>? = null,
    )

    private val nodeStateMap = mutableMapOf<LayoutNode, NodeDomState>()
    private val shadowDomMap = mutableMapOf<LayoutNode, HTMLElement>()
    internal var windowOffset: IntOffset = IntOffset.Zero
    private var semanticsGeneration: Int = 0
    private var currentDrawingElement: HTMLElement? = null
    private var currentDrawingNode: LayoutNode? = null
    private var currentDrawingTargetContainer: HTMLElement? = null
    private var currentDrawingLocalOffset: IntOffset = IntOffset.Zero
    private var currentDrawingUsedDecoupledShadow: Boolean = false
    private var currentDrawingNodeHasShadow: Boolean = false
    private var currentDrawingHasOuterClip: Boolean = false
    private var currentDrawingHasLayerTransform: Boolean = false
    private var currentDrawingAccumAlpha: Float = 1f

    private fun computeLayoutOffsetRelativeToParentOuter(node: LayoutNode): IntOffset {
        val parent = node.parent ?: return node.outerCoordinator.position
        val parentOuter = parent.outerCoordinator
        var x = node.outerCoordinator.position.x
        var y = node.outerCoordinator.position.y
        var curr: NodeCoordinator? = node.outerCoordinator.wrappedBy
        while (curr != null && curr !== parentOuter) {
            x += curr.position.x
            y += curr.position.y
            curr = curr.wrappedBy
        }
        return IntOffset(x, y)
    }
    private val measureAndLayoutDelegate = MeasureAndLayoutDelegate(root)
    private val pointerInputEventProcessor = PointerInputEventProcessor(root)
    private val endApplyChangesListeners = mutableListOf<() -> Unit>()

    private val domLifecycleOwner = object : LifecycleOwner {
        val registry: LifecycleRegistry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }
    private val domViewModelStoreOwner = object : ViewModelStoreOwner {
        override val viewModelStore: ViewModelStore = ViewModelStore()
    }
    private val domNavigationEventDispatcherOwner = object : NavigationEventDispatcherOwner {
        override val navigationEventDispatcher: NavigationEventDispatcher = NavigationEventDispatcher()
    }

    private val recomposer = Recomposer(coroutineContext)
    private val composition = Composition(DefaultUiApplier(root), recomposer)
    private var isLayoutPassScheduled = false
    private var isSyncingDom = false
    private var unregisterFontLoadedListener: (() -> Unit)? = null
    private var lastPointerUpTimestamp: Double = 0.0
    private val onCommitAffectingDraw: (LayoutNode) -> Unit = { node ->
        nodeStateMap[node]?.drawDirty = true
        requestLayoutPass()
    }

    private var onResizeListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private var onKeyListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private var onPointerDownListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private var onPointerMoveListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private var onPointerUpListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private var onWheelListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private var darkModeMediaQuery: org.w3c.dom.MediaQueryList? = null
    private var onDarkModeChangeListener: ((org.w3c.dom.events.Event) -> Unit)? = null
    private val systemThemeState = mutableStateOf(detectSystemTheme())

    init {
        ensureBaseDomStyles()
        snapshotObserver.startObserving()
        root.layoutDirection = layoutDirection
        root.modifier = Modifier
            .then(focusOwner.modifier)
            .then(dragAndDropManager.modifier)
        root.attach(this)
        _layoutNodes[root.semanticsId] = root
        if (!isPopup) {
            if (rootContainer.style.position.isEmpty()) {
                rootContainer.style.position = "relative"
            }
            rootContainer.style.setProperty("overflow", "clip")
            rootContainer.style.setProperty("user-select", "none")
            rootContainer.style.setProperty("-webkit-user-select", "none")
        }

        syncWindowInfoSize()
        val onResize: (org.w3c.dom.events.Event) -> Unit = {
            syncWindowInfoSize()
            Snapshot.sendApplyNotifications()
            requestLayoutPass()
        }
        onResizeListener = onResize
        window.addEventListener("resize", onResize)

        setupSystemThemeObserver()
        setupPointerEvents()
        setupKeyboardEvents()

        domLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        unregisterFontLoadedListener = DomFontRegistry.addOnFontLoadedListener {
            invalidateTreeForFontLoad(root)
            requestLayoutPass()
        }
    }

    private fun invalidateTreeForFontLoad(node: LayoutNode) {
        nodeStateMap[node]?.drawDirty = true
        node.invalidateMeasurements()
        val children = node.children
        for (i in 0 until children.size) {
            invalidateTreeForFontLoad(children[i])
        }
    }

    private fun detectSystemTheme(): SystemTheme {
        return try {
            if (window.matchMedia("(prefers-color-scheme: dark)").matches) {
                SystemTheme.Dark
            } else {
                SystemTheme.Light
            }
        } catch (_: Throwable) {
            SystemTheme.Light
        }
    }

    private fun setupSystemThemeObserver() {
        try {
            val mq = window.matchMedia("(prefers-color-scheme: dark)")
            darkModeMediaQuery = mq
            val listener: (org.w3c.dom.events.Event) -> Unit = {
                systemThemeState.value = if (mq.matches) SystemTheme.Dark else SystemTheme.Light
                Snapshot.sendApplyNotifications()
                requestLayoutPass()
            }
            onDarkModeChangeListener = listener
            mq.addEventListener("change", listener)
        } catch (_: Throwable) {
            // Headless or restricted environment without matchMedia
        }
    }

    private fun setupKeyboardEvents() {
        val onKey: (org.w3c.dom.events.Event) -> Unit = { e ->
            val ke = e as? KeyboardEvent
            if (ke != null && !domTextInputService.isComposing) {
                val activeEl = document.activeElement
                val activeTag = activeEl?.tagName?.lowercase()
                val isExternalTextInput = (activeTag == "input" || activeTag == "textarea") &&
                    !domTextInputService.isImeElement(activeEl)
                if (!isExternalTextInput) {
                    try {
                        drainEndApplyChangesListeners()
                        val composeEvent = ke.toComposeEvent()
                        val consumed = focusOwner.dispatchKeyEvent(composeEvent)
                        if (consumed) {
                            ke.preventDefault()
                        }
                        Snapshot.sendApplyNotifications()
                        drainEndApplyChangesListeners()
                        requestLayoutPass()
                    } catch (t: Throwable) {
                        // Prevent unattached virtual key nodes from interrupting the runtime
                    }
                }
            }
        }
        onKeyListener = onKey
        window.addEventListener("keydown", onKey)
        window.addEventListener("keyup", onKey)
    }

    private fun setupPointerEvents() {
        var isPointerDown = false

        fun sendPointer(e: MouseEvent, eventType: PointerEventType) {
            val rect = rootContainer.getBoundingClientRect()
            val x = (e.clientX - rect.left).toFloat()
            val y = (e.clientY - rect.top).toFloat()
            val isDown = eventType == PointerEventType.Press || (eventType == PointerEventType.Move && (isPointerDown || e.buttons.toInt() > 0))
            val pointerData = PointerInputEventData(
                id = PointerId(0),
                uptime = window.performance.now().toLong(),
                positionOnScreen = Offset(x, y),
                position = Offset(x, y),
                down = isDown,
                pressure = if (isDown) 1f else 0f,
                type = PointerType.Mouse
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
                    isShiftPressed = e.shiftKey
                ),
                nativeEvent = e,
                button = e.composeButton
            )
            val result = pointerInputEventProcessor.process(pointerInputEvent, IdentityPositionCalculator)
            Snapshot.sendApplyNotifications()
            if (eventType != PointerEventType.Move || result.anyMovementConsumed || isDown) {
                requestLayoutPass()
            }
        }

        val pDown: (org.w3c.dom.events.Event) -> Unit = { e ->
            isPointerDown = true
            sendPointer(e as MouseEvent, PointerEventType.Press)
        }
        val pMove: (org.w3c.dom.events.Event) -> Unit = { e ->
            val me = e as? MouseEvent
            if (me != null) sendPointer(me, PointerEventType.Move)
        }
        val pUp: (org.w3c.dom.events.Event) -> Unit = { e ->
            if (isPointerDown) {
                isPointerDown = false
                lastPointerUpTimestamp = window.performance.now()
                sendPointer(e as MouseEvent, PointerEventType.Release)
            }
        }
        val pWheel: (org.w3c.dom.events.Event) -> Unit = { e ->
            val me = e as? MouseEvent
            if (me != null) {
                val rect = rootContainer.getBoundingClientRect()
                val x = (me.clientX - rect.left).toFloat()
                val y = (me.clientY - rect.top).toFloat()
                val mode = readWheelDeltaMode(e)
                val rawDx = readWheelDeltaX(e).toFloat()
                val rawDy = readWheelDeltaY(e).toFloat()
                val (dx, dy) = when (mode) {
                    1 -> Pair(rawDx * 20f, rawDy * 20f)
                    2 -> {
                        val pageH = (if (rect.height > 0.0) rect.height else window.innerHeight.toDouble()).toFloat()
                        val pageW = (if (rect.width > 0.0) rect.width else window.innerWidth.toDouble()).toFloat()
                        Pair(rawDx * pageW, rawDy * pageH)
                    }
                    else -> Pair(rawDx, rawDy)
                }
                val pointerData = PointerInputEventData(
                    id = PointerId(0),
                    uptime = window.performance.now().toLong(),
                    positionOnScreen = Offset(x, y),
                    position = Offset(x, y),
                    down = isPointerDown,
                    pressure = 0f,
                    type = PointerType.Mouse,
                    scrollDelta = Offset(dx, dy)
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
                        isShiftPressed = me.shiftKey
                    ),
                    nativeEvent = e,
                    button = null
                )
                val result = pointerInputEventProcessor.process(pointerInputEvent, IdentityPositionCalculator)
                if (result.anyMovementConsumed) {
                    e.preventDefault()
                }
                Snapshot.sendApplyNotifications()
                requestLayoutPass()
            }
        }

        onPointerDownListener = pDown
        onPointerMoveListener = pMove
        onPointerUpListener = pUp
        onWheelListener = pWheel

        rootContainer.addEventListener("pointerdown", pDown)
        window.addEventListener("pointermove", pMove)
        window.addEventListener("pointerup", pUp)
        addNonPassiveWheelListener(rootContainer, pWheel)
    }

    fun setContent(content: @Composable () -> Unit) {
        GlobalSnapshotManager.ensureStarted()
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            recomposer.runRecomposeAndApplyChanges()
        }
        composition.setContent {
            ProvideCommonCompositionLocals(
                owner = this,
                uriHandler = DomUriHandler,
                content = {
                    CompositionLocalProvider(
                        androidx.compose.ui.window.LocalActiveClipEventsTarget provides { null },
                        androidx.compose.ui.window.LocalDomRootContainer provides rootContainer,
                        LocalPlatformWindowInsets provides EmptyPlatformWindowInsets,
                        LocalSystemTheme provides systemThemeState.value,
                        LocalSaveableStateRegistry provides saveableStateRegistry,
                        androidx.lifecycle.compose.LocalLifecycleOwner provides domLifecycleOwner,
                        LocalInternalViewModelStoreOwner provides domViewModelStoreOwner,
                        LocalInternalNavigationEventDispatcherOwner provides domNavigationEventDispatcherOwner,
                        content = content
                    )
                }
            )
        }
        requestLayoutPass()
    }

    fun saveState(): Map<String, List<Any?>> = saveableStateRegistry.performSave()

    fun requestLayoutPass() {
        if (isLayoutPassScheduled) return
        isLayoutPassScheduled = true
        window.requestAnimationFrame {
            isLayoutPassScheduled = false
            measureAndLayout(sendPointerUpdate = true)
        }
    }

    override fun measureAndLayout(sendPointerUpdate: Boolean) {
        val rootNode = root
        if (!rootNode.isAttached) return
        drainEndApplyChangesListeners()

        val (w, h) = syncWindowInfoSize()

        if (w > 0 && h > 0) {
            val constraints = if (isPopup) {
                Constraints(minWidth = 0, maxWidth = w, minHeight = 0, maxHeight = h)
            } else {
                Constraints.fixed(w, h)
            }
            measureAndLayoutDelegate.updateRootConstraints(constraints)
        }
        measureAndLayoutDelegate.measureAndLayout()
        measureAndLayoutDelegate.dispatchOnPositionedCallbacks()
        isSyncingDom = true
        try {
            syncNodeTreeToDom(rootNode)
        } finally {
            isSyncingDom = false
        }

        if (isPopup) {
            onPopupLayoutChange?.invoke(rootNode.width, rootNode.height)
        }
    }

    override fun measureAndLayout(layoutNode: LayoutNode, constraints: Constraints) {
        measureAndLayoutDelegate.measureAndLayout(layoutNode, constraints)
        measureAndLayoutDelegate.dispatchOnPositionedCallbacks()
        isSyncingDom = true
        try {
            syncNodeTreeToDom(layoutNode)
        } finally {
            isSyncingDom = false
        }
    }

    override fun forceMeasureTheSubtree(layoutNode: LayoutNode, affectsLookahead: Boolean) {
        measureAndLayoutDelegate.forceMeasureTheSubtree(layoutNode, affectsLookahead)
    }

    private fun syncNodeTreeToDom(node: LayoutNode, ancestorLayerInvalidated: Boolean = false): Boolean {
        val state = nodeStateMap.getOrPut(node) { NodeDomState() }
        if (!node.isAttached || !node.isPlaced) {
            if (!state.lastHidden) {
                nodeDomMap[node]?.style?.display = "none"
                shadowDomMap[node]?.style?.display = "none"
                state.lastHidden = true
            }
            return false
        }

        val modifierChanged = node.modifier !== state.lastModifier
        val needsSemanticsSync = !state.initialized || modifierChanged || state.lastSemanticsGen != semanticsGeneration
        if (modifierChanged) {
            state.lastModifier = node.modifier
            state.drawDirty = true
        }

        var element = nodeDomMap[node]
        if (element == null || needsSemanticsSync) {
            val config = node.semanticsConfiguration
            val semanticsNode = if (node.nodes.has(Nodes.Semantics)) {
                SemanticsNode(node, mergingEnabled = true)
            } else null
            val mergedConfig = semanticsNode?.config ?: config

            val role = mergedConfig?.getOrNull(SemanticsProperties.Role) ?: config?.getOrNull(SemanticsProperties.Role)
            val isButton = role == Role.Button
            val isCheckbox = role == Role.Checkbox
            val isRadioButton = role == Role.RadioButton
            val isSwitch = role == Role.Switch
            val isTab = role == Role.Tab
            val hasSetProgress = mergedConfig?.contains(SemanticsActions.SetProgress) == true || config?.contains(SemanticsActions.SetProgress) == true
            val isSlider = hasSetProgress
            val isClickable = isCheckbox || isRadioButton || isSwitch || isTab || mergedConfig?.contains(SemanticsActions.OnClick) == true || config?.contains(SemanticsActions.OnClick) == true
            val isInput = config?.contains(SemanticsProperties.EditableText) == true ||
                config?.contains(SemanticsActions.SetText) == true
            val isDisabled = mergedConfig?.contains(SemanticsProperties.Disabled) == true ||
                config?.contains(SemanticsProperties.Disabled) == true

            state.isButton = isButton
            state.isCheckbox = isCheckbox
            state.isRadioButton = isRadioButton
            state.isSwitch = isSwitch
            state.lastSemanticsGen = semanticsGeneration

            if (element == null) {
                val tagName = if (isButton) "button" else "div"
                val el = document.createElement(tagName) as HTMLElement
                el.setAttribute("data-luta-node", node.semanticsId.toString())
                el.style.position = "absolute"
                el.style.left = "0px"
                el.style.top = "0px"
                el.style.boxSizing = "border-box"
                el.style.padding = "0px"
                if (isInput) {
                    el.setAttribute("role", "textbox")
                    el.style.cursor = if (isDisabled) "default" else "text"
                    el.style.setProperty("pointer-events", "auto")
                } else if (isButton) {
                    el.setAttribute("type", "button")
                    el.style.border = "none"
                    el.style.outline = "none"
                    el.style.background = "transparent"
                    el.style.padding = "0px"
                    el.style.cursor = if (isDisabled) "default" else "pointer"
                    el.style.setProperty("pointer-events", "auto")
                    DomPointerBridge.bindNodeClick(el) {
                        if (window.performance.now() - lastPointerUpTimestamp < 250.0) {
                            return@bindNodeClick
                        }
                        val liveConfig = node.semanticsConfiguration
                        val liveMerged = if (node.nodes.has(Nodes.Semantics)) {
                            SemanticsNode(node, mergingEnabled = true).config
                        } else liveConfig
                        if (liveConfig?.contains(SemanticsProperties.Disabled) == true ||
                            liveMerged?.contains(SemanticsProperties.Disabled) == true
                        ) {
                            return@bindNodeClick
                        }
                        liveConfig?.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
                            ?: liveMerged?.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
                        requestLayoutPass()
                    }
                } else if (isSlider) {
                    el.setAttribute("role", "slider")
                    el.style.cursor = if (isDisabled) "default" else "pointer"
                    el.style.setProperty("pointer-events", "auto")
                } else if (isClickable) {
                    el.style.cursor = if (isDisabled) "default" else "pointer"
                    el.style.setProperty("pointer-events", "auto")
                    if (isCheckbox) {
                        el.setAttribute("role", "checkbox")
                    } else if (isRadioButton) {
                        el.setAttribute("role", "radio")
                    } else if (isSwitch) {
                        el.setAttribute("role", "switch")
                    } else if (isTab) {
                        el.setAttribute("role", "tab")
                    }
                    DomPointerBridge.bindNodeClick(el) {
                        if (window.performance.now() - lastPointerUpTimestamp < 250.0) {
                            return@bindNodeClick
                        }
                        val liveConfig = node.semanticsConfiguration
                        val liveMerged = if (node.nodes.has(Nodes.Semantics)) {
                            SemanticsNode(node, mergingEnabled = true).config
                        } else liveConfig
                        if (liveConfig?.contains(SemanticsProperties.Disabled) == true ||
                            liveMerged?.contains(SemanticsProperties.Disabled) == true
                        ) {
                            return@bindNodeClick
                        }
                        liveConfig?.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
                            ?: liveMerged?.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
                        requestLayoutPass()
                    }
                } else {
                    el.style.setProperty("pointer-events", "none")
                }
                nodeDomMap[node] = el
                element = el
            }

            val testTag = config?.getOrNull(SemanticsProperties.TestTag) ?: mergedConfig?.getOrNull(SemanticsProperties.TestTag)
            if (!testTag.isNullOrEmpty()) {
                element.setAttribute("data-testid", testTag)
            } else {
                element.removeAttribute("data-testid")
            }

            // Full W3C ARIA semantics projection from Compose SemanticsConfiguration
            val contentDescList = config?.getOrNull(SemanticsProperties.ContentDescription)
                ?: mergedConfig?.getOrNull(SemanticsProperties.ContentDescription)
            val contentDesc = contentDescList?.filter { it.isNotEmpty() }?.joinToString(", ")
            if (!contentDesc.isNullOrEmpty()) {
                element.setAttribute("aria-label", contentDesc)
            } else {
                element.removeAttribute("aria-label")
            }

            val stateDesc = config?.getOrNull(SemanticsProperties.StateDescription)
                ?: mergedConfig?.getOrNull(SemanticsProperties.StateDescription)
            if (!stateDesc.isNullOrEmpty()) {
                element.setAttribute("aria-description", stateDesc)
            } else {
                element.removeAttribute("aria-description")
            }

            val hasError = config?.contains(SemanticsProperties.Error) == true ||
                mergedConfig?.contains(SemanticsProperties.Error) == true
            if (hasError) {
                element.setAttribute("aria-invalid", "true")
            } else {
                element.removeAttribute("aria-invalid")
            }

            val liveRegion = config?.getOrNull(SemanticsProperties.LiveRegion)
                ?: mergedConfig?.getOrNull(SemanticsProperties.LiveRegion)
            when (liveRegion) {
                LiveRegionMode.Assertive -> element.setAttribute("aria-live", "assertive")
                LiveRegionMode.Polite -> element.setAttribute("aria-live", "polite")
                else -> element.removeAttribute("aria-live")
            }

            @Suppress("DEPRECATION")
            val isHiddenFromA11y = config?.contains(SemanticsProperties.HideFromAccessibility) == true ||
                config?.contains(SemanticsProperties.InvisibleToUser) == true
            if (isHiddenFromA11y) {
                element.setAttribute("aria-hidden", "true")
            } else {
                element.removeAttribute("aria-hidden")
            }

            val isHeading = config?.contains(SemanticsProperties.Heading) == true ||
                mergedConfig?.contains(SemanticsProperties.Heading) == true

            if (isCheckbox) {
                element.setAttribute("role", "checkbox")
                val toggleState = mergedConfig?.getOrNull(SemanticsProperties.ToggleableState)
                    ?: config?.getOrNull(SemanticsProperties.ToggleableState)
                val isSelected = mergedConfig?.getOrNull(SemanticsProperties.Selected)
                    ?: config?.getOrNull(SemanticsProperties.Selected)
                val isChecked = if (toggleState != null) {
                    toggleState == androidx.compose.ui.state.ToggleableState.On
                } else {
                    isSelected == true
                }
                element.setAttribute("aria-checked", isChecked.toString())
                element.setAttribute("data-luta-checked", isChecked.toString())
                element.style.border = "none"
                element.style.outline = "none"
                element.style.background = "transparent"
            } else if (isRadioButton) {
                element.setAttribute("role", "radio")
                val selected = mergedConfig?.getOrNull(SemanticsProperties.Selected)
                    ?: config?.getOrNull(SemanticsProperties.Selected) ?: false
                element.setAttribute("aria-checked", selected.toString())
                element.setAttribute("data-luta-checked", selected.toString())
                element.style.border = "none"
                element.style.outline = "none"
                element.style.background = "transparent"
            } else if (isSwitch) {
                element.setAttribute("role", "switch")
                val toggleState = mergedConfig?.getOrNull(SemanticsProperties.ToggleableState)
                    ?: config?.getOrNull(SemanticsProperties.ToggleableState)
                val isChecked = toggleState == androidx.compose.ui.state.ToggleableState.On
                element.setAttribute("aria-checked", isChecked.toString())
                element.setAttribute("data-luta-checked", isChecked.toString())
                element.style.border = "none"
                element.style.outline = "none"
                element.style.background = "transparent"
            } else if (isTab) {
                element.setAttribute("role", "tab")
                val selected = mergedConfig?.getOrNull(SemanticsProperties.Selected)
                    ?: config?.getOrNull(SemanticsProperties.Selected) ?: false
                element.setAttribute("aria-selected", selected.toString())
            } else if (isButton) {
                element.setAttribute("role", "button")
            } else if (role == Role.Image) {
                element.setAttribute("role", "img")
            } else if (role == Role.DropdownList) {
                element.setAttribute("role", "combobox")
            } else if (role == Role.ValuePicker) {
                element.setAttribute("role", "spinbutton")
            } else if (role == Role.Carousel) {
                element.setAttribute("role", "region")
            } else if (isHeading) {
                element.setAttribute("role", "heading")
            }

            if (!isTab && !isCheckbox && !isRadioButton && !isSwitch) {
                val selectedAttr = config?.getOrNull(SemanticsProperties.Selected)
                    ?: mergedConfig?.getOrNull(SemanticsProperties.Selected)
                if (selectedAttr != null) {
                    element.setAttribute("aria-selected", selectedAttr.toString())
                } else {
                    element.removeAttribute("aria-selected")
                }
            }

            if (isSlider) {
                element.setAttribute("role", "slider")
                val rangeInfo = mergedConfig?.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
                    ?: config?.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
                if (rangeInfo != null && rangeInfo != androidx.compose.ui.semantics.ProgressBarRangeInfo.Indeterminate) {
                    element.setAttribute("aria-valuemin", rangeInfo.range.start.toString())
                    element.setAttribute("aria-valuemax", rangeInfo.range.endInclusive.toString())
                    element.setAttribute("aria-valuenow", rangeInfo.current.toString())
                }
            } else if (mergedConfig?.contains(SemanticsProperties.ProgressBarRangeInfo) == true || config?.contains(SemanticsProperties.ProgressBarRangeInfo) == true) {
                element.setAttribute("role", "progressbar")
                val rangeInfo = mergedConfig?.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
                    ?: config?.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
                if (rangeInfo != null && rangeInfo != androidx.compose.ui.semantics.ProgressBarRangeInfo.Indeterminate) {
                    element.setAttribute("aria-valuemin", rangeInfo.range.start.toString())
                    element.setAttribute("aria-valuemax", rangeInfo.range.endInclusive.toString())
                    element.setAttribute("aria-valuenow", rangeInfo.current.toString())
                }
            }

            if (isDisabled) {
                element.setAttribute("aria-disabled", "true")
            } else {
                element.removeAttribute("aria-disabled")
            }
            if (isInput) {
                element.setAttribute("role", "textbox")
                element.style.cursor = if (isDisabled) "default" else "text"
                element.style.setProperty("pointer-events", "auto")
            } else if (isButton || isSlider || isClickable) {
                element.style.cursor = if (isDisabled) "default" else "pointer"
            }
        }

        val hostEl = element!!

        // Hierarchical scene-graph mounting: mount to parent LayoutNode DOM element
        var p = node.parent
        var parentEl: HTMLElement? = null
        while (p != null) {
            val candidate = nodeDomMap[p]
            if (candidate != null && candidate != rootContainer) {
                parentEl = candidate
                break
            }
            p = p.parent
        }
        val targetContainer = parentEl ?: rootContainer
        val reparented = hostEl.parentElement != targetContainer
        if (reparented) {
            targetContainer.appendChild(hostEl)
        }
        val becameVisible = state.lastHidden
        if (becameVisible) {
            hostEl.style.display = ""
            shadowDomMap[node]?.style?.display = ""
            state.lastHidden = false
        }

        val localOffset = if (targetContainer === rootContainer || p == null) {
            val pos = node.outerCoordinator.positionInRoot()
            IntOffset(pos.x.toInt(), pos.y.toInt())
        } else {
            computeLayoutOffsetRelativeToParentOuter(node)
        }

        val nodeW = node.width
        val nodeH = node.height
        val offsetChanged = localOffset.x != state.lastLocalX || localOffset.y != state.lastLocalY
        val sizeChanged = nodeW != state.lastWidth || nodeH != state.lastHeight

        val ownLayerInvalidated = state.layerInvalidated
        val inheritedDrawDirty = ancestorLayerInvalidated && !state.hasOwnLayer
        val needsDraw = !state.initialized || state.drawDirty || ownLayerInvalidated || inheritedDrawDirty ||
            sizeChanged || becameVisible || reparented ||
            (offsetChanged && (state.hasLayerTransform || shadowDomMap.containsKey(node)))

        if (offsetChanged || needsDraw) {
            hostEl.style.transform = "translate3d(${localOffset.x}px, ${localOffset.y}px, 0px)"
            state.lastLocalX = localOffset.x
            state.lastLocalY = localOffset.y
        }
        if (sizeChanged || !state.initialized) {
            hostEl.style.width = "${nodeW}px"
            hostEl.style.height = "${nodeH}px"
            state.lastWidth = nodeW
            state.lastHeight = nodeH
        }

        // Mount native WebElementView interop host directly inside its LayoutNode DOM element
        val interopHolder = node.interopViewFactoryHolder as? DomWebInteropViewHolder<*>
        if (interopHolder != null) {
            if (interopHolder.wrapperElement.parentElement !== hostEl) {
                hostEl.appendChild(interopHolder.wrapperElement)
            }
            hostEl.style.setProperty("pointer-events", "auto")
        }

        var redrewSelf = false
        var xorCirclesForNode: List<androidx.compose.ui.graphics.XorDstOverCircle>? = null

        if (needsDraw) {
            redrewSelf = true
            hostEl.style.setProperty("transform-origin", "")

            // Clear previous frame decorations via a single direct-child pass
            var textSpanToCheck: HTMLElement? = null
            var childScan = hostEl.firstElementChild
            while (childScan != null) {
                val next = childScan.nextElementSibling
                val tag = childScan.tagName.lowercase()
                when {
                    tag == "svg" && childScan.hasAttribute("data-luta-svg") -> {
                        childScan.innerHTML = ""
                    }
                    tag == "span" && childScan.hasAttribute("data-luta-text") -> {
                        (childScan as? HTMLElement)?.let {
                            it.setAttribute("data-luta-text-stale", "true")
                            textSpanToCheck = it
                        }
                    }
                    childScan.hasAttribute("data-luta-gradient") ||
                        childScan.hasAttribute("data-luta-img") ||
                        childScan.hasAttribute("data-luta-shadow") -> {
                        hostEl.removeChild(childScan)
                    }
                }
                childScan = next
            }

            // Execute drawing operations into the node's element
            currentDrawingElement = hostEl
            currentDrawingNode = node
            currentDrawingTargetContainer = targetContainer
            currentDrawingLocalOffset = localOffset
            currentDrawingUsedDecoupledShadow = false
            currentDrawingNodeHasShadow = false
            currentDrawingHasOuterClip = false
            currentDrawingHasLayerTransform = false
            currentDrawingAccumAlpha = 1f
            hostEl.style.boxShadow = ""
            hostEl.style.border = if (state.isButton) "none" else ""
            hostEl.style.borderRadius = ""
            hostEl.style.setProperty("overflow", "visible")
            hostEl.style.setProperty("clip-path", "")
            hostEl.style.setProperty("filter", "")
            hostEl.style.opacity = "1"
            hostEl.style.background = ""
            hostEl.removeAttribute("data-luta-gradient")
            hostEl.style.backgroundColor = if (state.isButton) "transparent" else ""

            try {
                val domCanvas = DomCanvas(hostEl)
                val outerPos = node.outerCoordinator.position
                domCanvas.translate(-outerPos.x.toFloat(), -outerPos.y.toFloat())
                snapshotObserver.observeReads(node, onCommitAffectingDraw) {
                    node.draw(domCanvas, null)
                }
                if (domCanvas.xorDstOverCircles.isNotEmpty()) {
                    xorCirclesForNode = domCanvas.xorDstOverCircles.toList()
                }
            } catch (t: Throwable) {
                // Draw will catch up once layout pass finalizes
            } finally {
                if (!currentDrawingUsedDecoupledShadow) {
                    shadowDomMap.remove(node)?.remove()
                }
                // Remove text span if this node did not paint text in this frame
                textSpanToCheck?.let { span ->
                    if (span.getAttribute("data-luta-text-stale") == "true" && span.parentElement === hostEl) {
                        hostEl.removeChild(span)
                    }
                }
                state.hasLayerTransform = currentDrawingHasLayerTransform
                state.lastXorCircles = xorCirclesForNode
                state.drawDirty = false
                state.layerInvalidated = false
                state.initialized = true
                currentDrawingNode = null
                currentDrawingElement = null
                currentDrawingTargetContainer = null
            }

            if (state.isCheckbox || state.isSwitch || state.isRadioButton) {
                hostEl.style.border = "none"
                hostEl.style.outline = "none"
                hostEl.style.background = "transparent"
                hostEl.style.setProperty("overflow", "visible")
            }
        }

        // Recurse children in Compose paint/zIndex order and keep DOM sibling order synchronized
        val childInheritInvalidation = ownLayerInvalidated || inheritedDrawDirty
        var prevNode: org.w3c.dom.Node? = null
        var scan = hostEl.firstChild
        while (scan != null) {
            val isChildNode = (scan as? HTMLElement)?.let {
                it.hasAttribute("data-luta-node") || it.hasAttribute("data-luta-shadow-for")
            } == true
            if (isChildNode) break
            prevNode = scan
            scan = scan.nextSibling
        }
        fun placeAfterCursor(target: HTMLElement) {
            val expectedNext = if (prevNode == null) hostEl.firstChild else prevNode!!.nextSibling
            if (target !== expectedNext) {
                hostEl.insertBefore(target, expectedNext)
            }
            prevNode = target
        }

        var anyDescendantRedrew = false
        val zChildren = node.zSortedChildren
        for (i in 0 until zChildren.size) {
            val child = zChildren[i]
            if (syncNodeTreeToDom(child, childInheritInvalidation)) {
                anyDescendantRedrew = true
            }
            if (child.isAttached && child.isPlaced) {
                shadowDomMap[child]?.let { shadowEl ->
                    if (shadowEl.parentElement == hostEl) placeAfterCursor(shadowEl)
                }
                nodeDomMap[child]?.let { childEl ->
                    if (childEl.parentElement == hostEl) placeAfterCursor(childEl)
                }
            }
        }

        val activeXorCircles = xorCirclesForNode ?: if (anyDescendantRedrew) state.lastXorCircles else null
        if (activeXorCircles != null) {
            val hostRootPos = node.outerCoordinator.positionInRoot()
            applyXorDstOverRecolor(node, hostRootPos, activeXorCircles)
        }
        return redrewSelf || anyDescendantRedrew
    }

    private fun applyXorDstOverRecolor(
        rootNode: LayoutNode,
        hostRootPos: Offset,
        circles: List<androidx.compose.ui.graphics.XorDstOverCircle>
    ) {
        fun visit(curr: LayoutNode) {
            if (!curr.isAttached || !curr.isPlaced) return
            val el = nodeDomMap[curr]
            if (el != null && curr !== rootNode) {
                val span = el.querySelector(":scope > span[data-luta-text]") as? HTMLElement
                if (span != null) {
                    val p = curr.outerCoordinator.positionInRoot()
                    val cx = p.x + curr.width / 2f - hostRootPos.x
                    val cy = p.y + curr.height / 2f - hostRootPos.y
                    for (c in circles) {
                        val dx = cx - c.cx
                        val dy = cy - c.cy
                        if (dx * dx + dy * dy <= c.radius * c.radius) {
                            span.style.color = c.colorCss
                            break
                        }
                    }
                }
            }
            val children = curr.zSortedChildren
            for (i in 0 until children.size) {
                visit(children[i])
            }
        }
        visit(rootNode)
    }

    override fun onRequestMeasure(
        layoutNode: LayoutNode,
        affectsLookahead: Boolean,
        forceRequest: Boolean,
        scheduleMeasureAndLayout: Boolean
    ) {
        nodeStateMap[layoutNode]?.drawDirty = true
        if (affectsLookahead) {
            if (measureAndLayoutDelegate.requestLookaheadRemeasure(layoutNode, forceRequest) &&
                scheduleMeasureAndLayout
            ) {
                requestLayoutPass()
            }
        } else if (measureAndLayoutDelegate.requestRemeasure(layoutNode, forceRequest) &&
            scheduleMeasureAndLayout
        ) {
            requestLayoutPass()
        }
    }

    override fun onRequestRelayout(
        layoutNode: LayoutNode,
        affectsLookahead: Boolean,
        forceRequest: Boolean
    ) {
        if (affectsLookahead) {
            if (measureAndLayoutDelegate.requestLookaheadRelayout(layoutNode, forceRequest)) {
                requestLayoutPass()
            }
        } else if (measureAndLayoutDelegate.requestRelayout(layoutNode, forceRequest)) {
            requestLayoutPass()
        }
    }

    override fun requestOnPositionedCallback(layoutNode: LayoutNode) {
        measureAndLayoutDelegate.requestOnPositionedCallback(layoutNode)
    }

    override fun onPreAttach(node: LayoutNode) {
        _layoutNodes[node.semanticsId] = node
    }

    override fun onPostAttach(node: LayoutNode) {}

    override fun onDetach(node: LayoutNode) {
        _layoutNodes.remove(node.semanticsId)
        measureAndLayoutDelegate.onNodeDetached(node)
        snapshotObserver.clear(node)
        rectManager.remove(node)
        val el = nodeDomMap.remove(node)
        (node.interopViewFactoryHolder as? DomWebInteropViewHolder<*>)?.wrapperElement?.remove()
        el?.remove()
        shadowDomMap.remove(node)?.remove()
        nodeStateMap.remove(node)
    }

    override fun calculatePositionInWindow(localPosition: Offset): Offset =
        Offset(localPosition.x + windowOffset.x, localPosition.y + windowOffset.y)

    override fun calculateLocalPosition(positionInWindow: Offset): Offset =
        Offset(positionInWindow.x - windowOffset.x, positionInWindow.y - windowOffset.y)

    override fun requestAutofill(node: LayoutNode) {}

    override fun createLayer(
        drawBlock: (canvas: Canvas, parentLayer: GraphicsLayer?) -> Unit,
        invalidateParentLayer: () -> Unit,
        explicitLayer: GraphicsLayer?
    ): OwnedLayer {
        val transform = Matrix()
        val inverseTransform = Matrix()
        var ownerNode: LayoutNode? = null
        var currentElevation: Float = explicitLayer?.shadowElevation ?: 0f
        var currentAmbientShadowColor: Color = explicitLayer?.ambientShadowColor ?: Color.Black
        var currentSpotShadowColor: Color = explicitLayer?.spotShadowColor ?: Color.Black
        var currentClip: Boolean = false
        var currentAlpha: Float = 1f
        var currentShape: Shape? = null
        var currentRenderEffect: RenderEffect? = explicitLayer?.renderEffect
        var layerSize: IntSize = IntSize.Zero
        var layerPosition: IntOffset = IntOffset.Zero
        var layerScaleX: Float = 1f
        var layerScaleY: Float = 1f
        var layerRotationZ: Float = 0f
        var layerTranslationX: Float = 0f
        var layerTranslationY: Float = 0f
        var layerPivotX: Float = 0.5f
        var layerPivotY: Float = 0.5f

        fun renderEffectToCssFilter(effect: RenderEffect?): String {
            if (effect == null) return ""
            val parts = mutableListOf<String>()
            var curr: RenderEffect? = effect
            while (curr != null) {
                when (curr) {
                    is BlurEffect -> {
                        val radiusPx = ((curr.radiusX + curr.radiusY) * 0.5f).coerceAtLeast(0f)
                        if (radiusPx > 0f) parts.add("blur(${radiusPx}px)")
                        curr = curr.renderEffect
                    }
                    is OffsetEffect -> {
                        curr = curr.renderEffect
                    }
                    else -> curr = null
                }
            }
            return parts.joinToString(" ")
        }

        fun markLayerDirty() {
            ownerNode?.let { node ->
                nodeStateMap[node]?.let {
                    it.drawDirty = true
                    it.layerInvalidated = true
                }
            }
        }

        return object : OwnedLayer {
            override fun updateLayerProperties(scope: ReusableGraphicsLayerScope) {
                val nextElevation = if (explicitLayer != null) {
                    explicitLayer.shadowElevation
                } else {
                    scope.shadowElevation
                }
                val nextAmbientColor = explicitLayer?.ambientShadowColor ?: scope.ambientShadowColor
                val nextSpotColor = explicitLayer?.spotShadowColor ?: scope.spotShadowColor
                val nextRenderEffect = explicitLayer?.renderEffect ?: scope.renderEffect

                val changed = layerScaleX != scope.scaleX ||
                    layerScaleY != scope.scaleY ||
                    layerRotationZ != scope.rotationZ ||
                    layerTranslationX != scope.translationX ||
                    layerTranslationY != scope.translationY ||
                    layerPivotX != scope.transformOrigin.pivotFractionX ||
                    layerPivotY != scope.transformOrigin.pivotFractionY ||
                    currentElevation != nextElevation ||
                    currentAmbientShadowColor != nextAmbientColor ||
                    currentSpotShadowColor != nextSpotColor ||
                    currentClip != scope.clip ||
                    currentAlpha != scope.alpha ||
                    currentShape != scope.shape ||
                    currentRenderEffect != nextRenderEffect

                layerScaleX = scope.scaleX
                layerScaleY = scope.scaleY
                layerRotationZ = scope.rotationZ
                layerTranslationX = scope.translationX
                layerTranslationY = scope.translationY
                layerPivotX = scope.transformOrigin.pivotFractionX
                layerPivotY = scope.transformOrigin.pivotFractionY

                transform.reset()
                val px = layerPivotX * layerSize.width
                val py = layerPivotY * layerSize.height
                transform.translate(layerTranslationX, layerTranslationY)
                transform.translate(px, py)
                transform.scale(layerScaleX, layerScaleY)
                transform.rotateZ(layerRotationZ)
                transform.translate(-px, -py)
                if (!transform.invertTo(inverseTransform)) {
                    inverseTransform.reset()
                }

                currentElevation = nextElevation
                currentAmbientShadowColor = nextAmbientColor
                currentSpotShadowColor = nextSpotColor
                currentClip = scope.clip
                currentAlpha = scope.alpha
                currentShape = scope.shape
                currentRenderEffect = nextRenderEffect
                markLayerDirty()
                if (changed && !isSyncingDom) {
                    requestLayoutPass()
                }
            }

            override fun isInLayer(position: Offset): Boolean = true

            override fun move(position: IntOffset) {
                if (layerPosition != position) {
                    layerPosition = position
                    invalidate()
                }
            }

            override fun resize(size: IntSize) {
                if (layerSize != size) {
                    layerSize = size
                    markLayerDirty()
                }
            }

            override fun drawLayer(canvas: Canvas, parentLayer: GraphicsLayer?) {
                val domCanvas = canvas as? DomCanvas
                val host = domCanvas?.hostElement ?: currentDrawingElement
                val drawingNode = currentDrawingNode
                if (drawingNode != null) {
                    ownerNode = drawingNode
                    nodeStateMap[drawingNode]?.hasOwnLayer = true
                }
                val hostW = drawingNode?.width ?: 0
                val hostH = drawingNode?.height ?: 0
                val layerW = layerSize.width
                val layerH = layerSize.height

                val tx = (domCanvas?.translationX ?: 0f) + layerPosition.x.toFloat()
                val ty = (domCanvas?.translationY ?: 0f) + layerPosition.y.toFloat()

                val isDecoupledLayer = tx != 0f || ty != 0f || layerW != hostW || layerH != hostH

                val currentOutline = if (currentShape != null && layerW > 0 && layerH > 0) {
                    currentShape?.createOutline(layerSize.toSize(), layoutDirection, density)
                } else null

                val radiusCss = when (currentOutline) {
                    is Outline.Rounded -> {
                        val rr = currentOutline.roundRect
                        "${rr.topLeftCornerRadius.x}px ${rr.topRightCornerRadius.x}px ${rr.bottomRightCornerRadius.x}px ${rr.bottomLeftCornerRadius.x}px"
                    }
                    else -> "0px"
                }

                if (host != null) {
                    currentDrawingAccumAlpha *= currentAlpha
                    host.style.opacity = currentDrawingAccumAlpha.toString()

                    val cssFilter = renderEffectToCssFilter(currentRenderEffect)
                    if (cssFilter.isNotEmpty()) {
                        val existingFilter = host.style.getPropertyValue("filter")
                        host.style.setProperty(
                            "filter",
                            if (existingFilter.isNotEmpty()) "$existingFilter $cssFilter" else cssFilter
                        )
                    }

                    val hasLayerTransform = layerScaleX != 1f || layerScaleY != 1f ||
                        layerRotationZ != 0f || layerTranslationX != 0f || layerTranslationY != 0f
                    if (hasLayerTransform) {
                        currentDrawingHasLayerTransform = true
                        val base = currentDrawingLocalOffset
                        host.style.setProperty("transform-origin", "${layerPivotX * 100f}% ${layerPivotY * 100f}%")
                        val txCss = base.x.toFloat() + layerTranslationX
                        val tyCss = base.y.toFloat() + layerTranslationY
                        val sb = StringBuilder("translate3d(${txCss}px, ${tyCss}px, 0px)")
                        if (layerRotationZ != 0f) sb.append(" rotate(${layerRotationZ}deg)")
                        if (layerScaleX != 1f || layerScaleY != 1f) sb.append(" scale($layerScaleX, $layerScaleY)")
                        host.style.transform = sb.toString()
                    }

                    if (currentElevation > 0f) {
                        currentDrawingNodeHasShadow = true
                        val dp = if (density.density > 0f) currentElevation / density.density else currentElevation
                        // Calibrated to Skia ShadowUtils (LegacyRenderNodeLayer.skiko.kt):
                        // light at (0, -300dp, 600dp), ambientAlpha=0.039..0.06, spotAlpha=0.19
                        val zRatio = dp / (600f - dp).coerceAtLeast(100f)
                        val maxSpotX = (dp * 0.35f).coerceAtLeast(0f)
                        val maxSpotY = (dp * 0.75f).coerceAtLeast(0f)
                        val spotX = ((layerW / 2f) * zRatio).coerceIn(0f, maxSpotX)
                        val spotY = (dp * 0.45f + (layerH / 2f) * zRatio * 0.25f).coerceIn(minOf(1f, maxSpotY), maxSpotY)
                        val spotBlur = (dp * 1.35f).coerceAtLeast(2f)
                        val ambientBlur = (dp * 0.75f).coerceAtLeast(1.5f)
                        fun shadowRgba(c: Color, factor: Float): String {
                            val r = (c.red * 255f).toInt().coerceIn(0, 255)
                            val g = (c.green * 255f).toInt().coerceIn(0, 255)
                            val b = (c.blue * 255f).toInt().coerceIn(0, 255)
                            val a = (c.alpha * factor).coerceIn(0f, 1f)
                            return "rgba($r, $g, $b, $a)"
                        }
                        val spotCss = shadowRgba(currentSpotShadowColor, 0.19f)
                        val ambientCss = shadowRgba(currentAmbientShadowColor, 0.06f)
                        val shadowCss = "${spotX}px ${spotY}px ${spotBlur}px $spotCss, 0px 0px ${ambientBlur}px $ambientCss"

                        val targetParent = currentDrawingTargetContainer
                        if (drawingNode != null && targetParent != null) {
                            // Always render elevation shadows on a sibling behind `host` so inner clip-path
                            // or overflow:hidden layers on the same node never slice off outer shadows.
                            currentDrawingUsedDecoupledShadow = true
                            val shadowDiv = shadowDomMap.getOrPut(drawingNode) {
                                (document.createElement("div") as HTMLElement).also {
                                    it.setAttribute("data-luta-shadow-for", drawingNode.semanticsId.toString())
                                    it.style.position = "absolute"
                                    it.style.left = "0px"
                                    it.style.top = "0px"
                                    it.style.setProperty("pointer-events", "none")
                                }
                            }
                            if (shadowDiv.style.display == "none") shadowDiv.style.display = ""
                            val sx = currentDrawingLocalOffset.x.toFloat() + tx + layerTranslationX
                            val sy = currentDrawingLocalOffset.y.toFloat() + ty + layerTranslationY
                            shadowDiv.style.setProperty("transform-origin", "${layerPivotX * 100f}% ${layerPivotY * 100f}%")
                            val shadowTransform = StringBuilder("translate3d(${sx}px, ${sy}px, 0px)")
                            if (layerRotationZ != 0f) shadowTransform.append(" rotate(${layerRotationZ}deg)")
                            if (layerScaleX != 1f || layerScaleY != 1f) shadowTransform.append(" scale($layerScaleX, $layerScaleY)")
                            shadowDiv.style.transform = shadowTransform.toString()
                            shadowDiv.style.width = "${layerW}px"
                            shadowDiv.style.height = "${layerH}px"
                            shadowDiv.style.borderRadius = radiusCss
                            shadowDiv.style.boxShadow = shadowCss
                            shadowDiv.style.opacity = currentDrawingAccumAlpha.toString()
                            if (shadowDiv.parentElement != targetParent || shadowDiv.nextSibling !== host) {
                                targetParent.insertBefore(shadowDiv, host)
                            }
                            host.style.boxShadow = ""
                        } else {
                            host.style.boxShadow = shadowCss
                            host.style.borderRadius = radiusCss
                        }
                    }
                }

                canvas.save()
                canvas.translate(layerPosition.x.toFloat(), layerPosition.y.toFloat())

                if (currentClip) {
                    domCanvas?.pushLayerClipOutline(currentOutline, layerSize)
                    if (host != null) {
                        if (!isDecoupledLayer) {
                            val preserveOuterRadius = currentDrawingHasOuterClip && currentOutline !is Outline.Rounded
                            currentDrawingHasOuterClip = true
                            host.style.setProperty("overflow", "hidden")
                            if (!preserveOuterRadius) {
                                host.style.borderRadius = radiusCss
                            }
                            host.style.setProperty("clip-path", "")
                        } else if (!currentDrawingHasOuterClip) {
                            val top = ty
                            val left = tx
                            val right = hostW - (tx + layerW)
                            val bottom = hostH - (ty + layerH)
                            host.style.setProperty("overflow", "visible")
                            host.style.setProperty("clip-path", "inset(${top}px ${right}px ${bottom}px ${left}px round ${radiusCss})")
                        }
                    }
                }

                drawBlock(canvas, parentLayer)
                canvas.restore()
            }

            override fun updateDisplayList() {}
            override fun invalidate() {
                markLayerDirty()
                invalidateParentLayer()
                requestLayoutPass()
            }
            override fun destroy() {}

            override fun mapOffset(point: Offset, inverse: Boolean): Offset {
                return if (inverse) inverseTransform.map(point) else transform.map(point)
            }

            override fun mapBounds(rect: MutableRect, inverse: Boolean) {
                if (inverse) inverseTransform.map(rect) else transform.map(rect)
            }

            override fun reuseLayer(drawBlock: (Canvas, GraphicsLayer?) -> Unit, invalidateParentLayer: () -> Unit) {}

            override fun transform(matrix: Matrix) {
                matrix.timesAssign(transform)
            }

            override val underlyingMatrix: Matrix get() = transform
            override var frameRate: Float = 0f
            override var isFrameRateFromParent: Boolean = false

            override fun inverseTransform(matrix: Matrix) {
                matrix.timesAssign(inverseTransform)
            }
        }
    }

    override fun onSemanticsChange() {
        semanticsGeneration++
    }
    override fun onLayoutChange(layoutNode: LayoutNode) {
        requestLayoutPass()
    }
    override fun onLayoutNodeDeactivated(layoutNode: LayoutNode) {
        nodeStateMap[layoutNode]?.drawDirty = true
    }
    override fun onInteropViewLayoutChange(view: InteropView) {}

    override fun registerOnEndApplyChangesListener(listener: () -> Unit) {
        if (listener !in endApplyChangesListeners) {
            endApplyChangesListeners.add(listener)
        }
        requestLayoutPass()
    }

    private fun drainEndApplyChangesListeners() {
        while (endApplyChangesListeners.isNotEmpty()) {
            val listeners = endApplyChangesListeners.toList()
            endApplyChangesListeners.clear()
            listeners.forEach { it() }
        }
    }

    override fun onEndApplyChanges() {
        drainEndApplyChangesListeners()
        requestLayoutPass()
    }

    override fun registerOnLayoutCompletedListener(listener: Owner.OnLayoutCompletedListener) {
        measureAndLayoutDelegate.registerOnLayoutCompletedListener(listener)
    }

    private val textInputSessionMutex = SessionMutex<TextInputSession>()
    internal var activeInputMethodRequest: PlatformTextInputMethodRequest? = null

    private inner class TextInputSession(
        coroutineScope: CoroutineScope,
    ) : PlatformTextInputSessionScope, CoroutineScope by coroutineScope {
        private val innerSessionMutex = SessionMutex<Nothing?>()

        override suspend fun startInputMethod(request: PlatformTextInputMethodRequest): Nothing {
            innerSessionMutex.withSessionCancellingPrevious<Nothing>(
                sessionInitializer = { null }
            ) {
                try {
                    activeInputMethodRequest = request
                    domTextInputService.onExternalEditCommand = request.onEditCommand
                    domTextInputService.focusIme()
                    awaitCancellation()
                } finally {
                    if (activeInputMethodRequest === request) {
                        activeInputMethodRequest = null
                        domTextInputService.onExternalEditCommand = null
                        domTextInputService.blurIme()
                    }
                }
            }
        }
    }

    override suspend fun textInputSession(
        session: suspend PlatformTextInputSessionScope.() -> Nothing
    ): Nothing {
        textInputSessionMutex.withSessionCancellingPrevious<Nothing>(
            sessionInitializer = ::TextInputSession,
            session = session
        )
    }

    override fun screenToLocal(positionOnScreen: Offset): Offset =
        Offset(positionOnScreen.x - windowOffset.x, positionOnScreen.y - windowOffset.y)

    override fun localToScreen(localPosition: Offset): Offset =
        Offset(localPosition.x + windowOffset.x, localPosition.y + windowOffset.y)

    fun dispose() {
        domLifecycleOwner.registry.currentState = Lifecycle.State.DESTROYED
        domNavigationEventDispatcherOwner.navigationEventDispatcher.dispose()
        domViewModelStoreOwner.viewModelStore.clear()
        unregisterFontLoadedListener?.invoke()
        unregisterFontLoadedListener = null
        domTextInputService.dispose()
        snapshotObserver.stopObserving()
        composition.dispose()
        recomposer.cancel()
        coroutineJob.cancel()
        onResizeListener?.let { window.removeEventListener("resize", it) }
        onKeyListener?.let {
            window.removeEventListener("keydown", it)
            window.removeEventListener("keyup", it)
        }
        onPointerDownListener?.let { rootContainer.removeEventListener("pointerdown", it) }
        onPointerMoveListener?.let { window.removeEventListener("pointermove", it) }
        onPointerUpListener?.let { window.removeEventListener("pointerup", it) }
        onWheelListener?.let { rootContainer.removeEventListener("wheel", it) }
        onDarkModeChangeListener?.let { darkModeMediaQuery?.removeEventListener("change", it) }
        shadowDomMap.values.forEach { it.remove() }
        shadowDomMap.clear()
        nodeDomMap.values.forEach { it.remove() }
        nodeDomMap.clear()
        nodeStateMap.clear()
        _layoutNodes.clear()
    }
}

private var baseDomStylesInjected = false

private fun ensureBaseDomStyles() {
    if (baseDomStylesInjected) return
    val head = document.head ?: return
    baseDomStylesInjected = true
    val style = document.createElement("style")
    style.setAttribute("data-luta-base-reset", "true")
    style.textContent = """
        button[data-luta-node] {
            appearance: none;
            -webkit-appearance: none;
            background: transparent;
            border: none;
            padding: 0;
            margin: 0;
            font: inherit;
            color: inherit;
            text-align: inherit;
        }
    """.trimIndent()
    head.appendChild(style)
}

@Suppress("OPT_IN_USAGE")
private fun addNonPassiveWheelListener(
    target: HTMLElement,
    handler: (org.w3c.dom.events.Event) -> Unit
): Unit = js("target.addEventListener('wheel', handler, { passive: false })")

@Suppress("OPT_IN_USAGE")
private fun readWheelDeltaX(event: org.w3c.dom.events.Event): Double =
    js("Number(event.deltaX) || 0")

@Suppress("OPT_IN_USAGE")
private fun readWheelDeltaY(event: org.w3c.dom.events.Event): Double =
    js("Number(event.deltaY) || 0")

@Suppress("OPT_IN_USAGE")
private fun readWheelDeltaMode(event: org.w3c.dom.events.Event): Int =
    js("Number(event.deltaMode) || 0")

internal object DomFrameClock : MonotonicFrameClock {
    override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R =
        suspendCancellableCoroutine { continuation ->
            val id = window.requestAnimationFrame { time ->
                val nanos = (time * 1_000_000.0).toLong()
                val result = runCatching { onFrame(nanos) }
                Snapshot.sendApplyNotifications()
                continuation.resumeWith(result)
            }
            continuation.invokeOnCancellation {
                window.cancelAnimationFrame(id)
            }
        }
}

internal object DomUriHandler : UriHandler {
    override fun openUri(uri: String) {
        window.open(uri, "_blank")
    }
}

private object IdentityPositionCalculator : PositionCalculator {
    override fun screenToLocal(positionOnScreen: Offset): Offset = positionOnScreen
    override fun localToScreen(localPosition: Offset): Offset = localPosition
}
